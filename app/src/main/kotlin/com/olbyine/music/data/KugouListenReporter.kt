package com.olbyine.music.data

import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 酷狗真实播放事件上报（`/user/listen/report`）。
 *
 * 对齐 md3Music 的 `ListenReportService` + `PlaybackDurationTracker`：
 * - 切歌时先结算上一首 `end`，再给新曲发 `start`；
 * - `duration` 只累计真正出声的墙钟时间，暂停与拖动不产生时长；
 * - 过短播放（< 15s）只发 start 不发 end，避免噪声；
 * - **不做重试**：上游超时也可能已经记账；
 * - 收听途中切换账号时丢弃当前段，避免把时长记到新账号上。
 *
 * 本类不主动读任何全局单例，依赖全部由 Application 注入，便于单测。
 */
class KugouListenReporter(
    private val client: () -> KugouClient,
    private val enabled: () -> Boolean,
    private val loggedIn: () -> Boolean,
    private val currentUserid: () -> String?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    nowMs: () -> Long = { SystemClock.elapsedRealtime() },
) {
    enum class EndReason(val state: String) {
        COMPLETED("完整播放"),
        SWITCHED("切换下一首"),
        STOPPED("手动停止"),
    }

    data class Segment(
        val mixsongid: String,
        val durationMs: Long,
        val reason: EndReason,
    )

    private val tracker = KugouPlaybackTracker(nowMs)
    /** 保证同一播放段的 end 先于下一段的 start 发出。 */
    private val sendMutex = Mutex()
    private var segmentUserid: String? = null
    private var lastTrackId: String? = null

    /**
     * 播放项变化。任何切歌都会结算上一段；只有酷狗曲目且带 `aid`（mixsongid）才开新段。
     *
     * [playing] 必须如实传当前是否出声：切歌瞬间往往仍在缓冲，传 true 会把等待时间
     * 算进 duration（md3Music 真机首测曾因此出现远超实际的时长）。
     */
    fun onTrackChanged(trackId: String?, mixsongid: String?, playing: Boolean) {
        if (trackId == lastTrackId) return
        val previous = tracker.end(EndReason.SWITCHED)
        lastTrackId = trackId
        val kgMixId = mixsongid?.takeIf { it.isNotBlank() }
            ?.takeIf { trackId?.startsWith("kg:") == true }
        if (trackId != null && kgMixId != null) {
            tracker.start(trackId, kgMixId, playing)
            segmentUserid = currentUserid()
        }
        scope.launch {
            sendMutex.withLock {
                previous?.let { sendEndLocked(it) }
                if (kgMixId != null && tracker.currentMixsongid == kgMixId) {
                    sendStartLocked(kgMixId)
                }
            }
        }
    }

    /** 播放 / 暂停状态变化。暂停只停表，不结束播放段。 */
    fun onPlayingChanged(playing: Boolean) {
        tracker.setPlaying(playing)
    }

    /** 拖动进度：先结算已播时间再起表，避免把 seek 的执行耗时计入 duration。 */
    fun onSeek() {
        tracker.onSeek()
    }

    /** 正常播放到结尾。之后若切到下一首，tracker 已空，不会重复结算。 */
    fun onPlaybackEnded() {
        val segment = tracker.end(EndReason.COMPLETED) ?: return
        scope.launch { sendMutex.withLock { sendEndLocked(segment) } }
    }

    /** 退出登录 / 切换账号 / 关闭开关时丢弃当前段，不上报。 */
    fun discard() {
        tracker.discard()
        segmentUserid = null
        lastTrackId = null
    }

    private suspend fun sendStartLocked(mixsongid: String) {
        if (!eligible()) return
        runCatching { client().reportListenEvent("start", mixsongid) }
    }

    private suspend fun sendEndLocked(segment: Segment) {
        if (!eligible()) return
        // 收听途中切号：这段时长属于旧账号，不能带新账号的 token 上报
        if (segmentUserid != null && segmentUserid != currentUserid()) return
        if (segment.durationMs < MIN_REPORTABLE_MS) return
        runCatching {
            client().reportListenEvent(
                event = "end",
                mixsongid = segment.mixsongid,
                durationMs = segment.durationMs,
                state = segment.reason.state,
            )
        }
    }

    private fun eligible(): Boolean = enabled() && loggedIn()

    companion object {
        const val MIN_REPORTABLE_MS = 15_000L
    }
}

/**
 * 真实播放时长累计器（纯逻辑，时间源可注入）。
 *
 * 只累计真正出声的墙钟时间；seek 先把已跑的一段并入累计再重新起表。
 */
internal class KugouPlaybackTracker(private val nowMs: () -> Long) {
    var currentTrackId: String? = null
        private set
    var currentMixsongid: String? = null
        private set

    private var accumulatedMs = 0L
    private var runningSinceMs: Long? = null

    fun start(trackId: String, mixsongid: String, playing: Boolean) {
        currentTrackId = trackId
        currentMixsongid = mixsongid
        accumulatedMs = 0L
        runningSinceMs = if (playing) nowMs() else null
    }

    fun setPlaying(playing: Boolean) {
        if (currentTrackId == null) return
        if (playing) {
            if (runningSinceMs == null) runningSinceMs = nowMs()
        } else {
            runningSinceMs?.let {
                accumulatedMs += nowMs() - it
                runningSinceMs = null
            }
        }
    }

    fun onSeek() {
        val running = runningSinceMs ?: return
        val now = nowMs()
        accumulatedMs += now - running
        runningSinceMs = now
    }

    fun end(reason: KugouListenReporter.EndReason): KugouListenReporter.Segment? {
        val trackId = currentTrackId ?: return null
        val mixsongid = currentMixsongid ?: return null
        runningSinceMs?.let {
            accumulatedMs += nowMs() - it
            runningSinceMs = null
        }
        val segment = KugouListenReporter.Segment(mixsongid, accumulatedMs, reason)
        currentTrackId = null
        currentMixsongid = null
        accumulatedMs = 0L
        return segment
    }

    fun discard() {
        currentTrackId = null
        currentMixsongid = null
        accumulatedMs = 0L
        runningSinceMs = null
    }
}
