package com.olbyine.music.data

import android.content.Context
import android.os.SystemClock
import com.olbyine.music.diagnostics.VerboseLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

/** 本地酷狗 API 服务的状态。 */
sealed interface KugouServerState {
    data object Stopped : KugouServerState
    data object Starting : KugouServerState
    data class Ready(val port: Int) : KugouServerState
    data class Failed(val reason: String) : KugouServerState
}

/**
 * 嵌入式酷狗 API 服务（`libkugou_server.so`）的生命周期管理。
 *
 * - 懒启动：首次 [awaitReady]（搜索 / 播放解析）时才真正拉起服务，不进酷狗页就不占端口与线程；
 * - 随机端口：端口由 Rust 侧分配，这里只负责就绪探测与对外暴露 [baseUrl]；
 * - 幂等：并发 [start] 合并为同一个任务；[stop] / [restart] 与启动串行；
 * - 自愈：启动失败或请求发现服务不可达时，按 2s / 5s / 15s / 30s 退避重连。
 *
 * 线程约定：`nativeStart` / `nativeStop` 都会阻塞，方法内部已切到 IO 调度器。
 */
class KugouServerManager(private val context: Context) {
    companion object {
        private const val TAG = "KugouServer"
        private const val LIBRARY_NAME = "libkugou_server.so"
        private const val READY_TIMEOUT_MS = 30_000L
        private const val PROBE_INTERVAL_MS = 200L
        private const val PROBE_CONNECT_TIMEOUT_MS = 1_000
        const val AWAIT_TIMEOUT_MS = 8_000L
        private val RECONNECT_DELAYS_MS = longArrayOf(2_000L, 5_000L, 15_000L, 30_000L)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<KugouServerState>(KugouServerState.Stopped)
    val state: StateFlow<KugouServerState> = _state.asStateFlow()

    private var startJob: Deferred<Int>? = null
    private var reconnectJob: Job? = null
    private var reconnectAttempt = 0

    @Volatile
    private var autoReconnect = true

    /** 当前监听端口（未就绪时为 0）。 */
    val port: Int get() = (_state.value as? KugouServerState.Ready)?.port ?: 0

    /** 本地服务地址（未就绪时为 null）；请求层据此拼 URL，不要缓存。 */
    val baseUrl: String? get() = port.takeIf { it > 0 }?.let { "http://127.0.0.1:$it" }

    /** 预编译库的绝对路径（dlopen 用，避免 linker namespace 下按库名找不到）。 */
    private val libraryPath: String
        get() = File(context.applicationInfo.nativeLibraryDir, LIBRARY_NAME).absolutePath

    /** 服务是否已启动并监听。 */
    fun isRunning(): Boolean = KugouNative.available && runCatching { KugouNative.nativeIsRunning() }.getOrDefault(false)

    /**
     * 启动服务（幂等）。已就绪且仍在运行时直接返回当前端口。
     * @return 监听端口，0 表示失败（失败后会自动安排重连）。
     */
    suspend fun start(): Int {
        val current = _state.value
        if (current is KugouServerState.Ready && isRunning()) return current.port
        return ensureStartJob().await()
    }

    /**
     * 请求前置门禁：确保服务就绪，未就绪时最多等 [timeoutMs]。
     * @return 监听端口，0 表示超时或启动失败——调用方应快速失败，不要把请求打到旧端口。
     */
    suspend fun awaitReady(timeoutMs: Long = AWAIT_TIMEOUT_MS): Int {
        val current = _state.value
        if (current is KugouServerState.Ready && isRunning()) return current.port
        val job = ensureStartJob()
        return withTimeoutOrNull(timeoutMs) { job.await() } ?: 0
    }

    /** 停止服务并释放端口（温和退出场景使用；进程被杀时线程随进程结束）。 */
    suspend fun stop() {
        autoReconnect = false
        reconnectJob?.cancel()
        reconnectJob = null
        startJob?.cancel()
        startJob = null
        withContext(Dispatchers.IO) { runCatching { KugouNative.nativeStop() } }
        _state.value = KugouServerState.Stopped
        VerboseLog.i(TAG, "stopped")
    }

    /** 重启服务（设置页「重启服务」用），返回是否成功。 */
    suspend fun restart(): Boolean {
        stop()
        autoReconnect = true
        reconnectAttempt = 0
        return start() > 0
    }

    /** 请求层发现连接类错误时调用：标记不可用并安排退避重连。 */
    fun onUnavailable() {
        if (!autoReconnect) return
        if (_state.value is KugouServerState.Ready) {
            VerboseLog.w(TAG, "本地服务不可达，安排重连")
            _state.value = KugouServerState.Failed("本地服务不可达")
        }
        scheduleReconnect()
    }

    @Synchronized
    private fun ensureStartJob(): Deferred<Int> {
        startJob?.let { if (it.isActive) return it }
        val job = scope.async { doStart() }
        startJob = job
        job.invokeOnCompletion { if (startJob === job) startJob = null }
        return job
    }

    private suspend fun doStart(): Int {
        if (!KugouNative.available) {
            return fail("桥接库未加载：${KugouNative.loadError}")
        }
        _state.value = KugouServerState.Starting
        val dataDir = context.filesDir.absolutePath
        val port = withContext(Dispatchers.IO) {
            runCatching { KugouNative.nativeStart(libraryPath, 0, dataDir) }.getOrDefault(0)
        }
        if (port <= 0) return fail("本地服务启动失败（没有可用端口）")
        if (!awaitPortReady(port)) {
            withContext(Dispatchers.IO) { runCatching { KugouNative.nativeStop() } }
            return fail("本地服务端口 $port 未就绪")
        }
        _state.value = KugouServerState.Ready(port)
        reconnectAttempt = 0
        VerboseLog.i(TAG, "ready on port $port")
        return port
    }

    private fun fail(reason: String): Int {
        VerboseLog.w(TAG, reason)
        _state.value = KugouServerState.Failed(reason)
        scheduleReconnect()
        return 0
    }

    private suspend fun awaitPortReady(port: Int): Boolean {
        val deadline = SystemClock.elapsedRealtime() + READY_TIMEOUT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            val connected = withContext(Dispatchers.IO) {
                runCatching {
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress("127.0.0.1", port), PROBE_CONNECT_TIMEOUT_MS)
                        true
                    }
                }.getOrDefault(false)
            }
            if (connected) return true
            delay(PROBE_INTERVAL_MS)
        }
        return false
    }

    private fun scheduleReconnect() {
        if (!autoReconnect || reconnectJob?.isActive == true) return
        val index = reconnectAttempt.coerceAtMost(RECONNECT_DELAYS_MS.lastIndex)
        val wait = RECONNECT_DELAYS_MS[index]
        reconnectAttempt = (index + 1).coerceAtMost(RECONNECT_DELAYS_MS.lastIndex)
        reconnectJob = scope.launch {
            delay(wait)
            reconnectJob = null
            if (!autoReconnect || _state.value is KugouServerState.Ready) return@launch
            VerboseLog.i(TAG, "重连尝试（第 $reconnectAttempt 次退避后）")
            start()
        }
    }
}
