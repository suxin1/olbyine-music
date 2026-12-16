package com.olbyine.music.data

/**
 * 酷狗本地 API 服务（`libkugou_server.so`）的 JNI 入口。
 *
 * 桥接实现见 `app/src/main/cpp/kugou_bridge.c`：用 dlopen + dlsym 调用 Rust 侧导出的
 * 纯 C 符号（`start_server` / `stop_server` / `is_server_running`），再以本项目包名导出 JNI。
 * 这样不需要修改任何 Rust 源码，上游（md3Music）升级时直接替换 .so 即可。
 *
 * 注意：
 * - [nativeStart] / [nativeStop] 都会阻塞（`stop_server` 会 join 监听线程），必须在工作线程调用；
 * - 桥接库加载失败时 [available] 为 false，所有调用方必须先判断，不要让类加载崩溃。
 */
object KugouNative {
    @Volatile
    var loadError: String? = null
        private set

    private val loaded: Boolean = try {
        System.loadLibrary("kugoubridge")
        true
    } catch (error: UnsatisfiedLinkError) {
        loadError = error.message ?: "UnsatisfiedLinkError"
        false
    }

    /** 桥接库是否可用（`libkugoubridge.so` 已加载）。 */
    val available: Boolean get() = loaded

    /**
     * 启动本地服务。`port` 传 0 表示由 Rust 侧随机选端口（被占用则换下一个，最多 10 次）。
     * @return 实际监听端口，0 表示失败。
     */
    @JvmStatic
    external fun nativeStart(libraryPath: String, port: Int, dataDir: String): Int

    /** 服务是否在运行（未加载过库时恒为 false）。 */
    @JvmStatic
    external fun nativeIsRunning(): Boolean

    /** 停止本地服务并释放端口（会 join 监听线程，阻塞调用）。 */
    @JvmStatic
    external fun nativeStop()
}
