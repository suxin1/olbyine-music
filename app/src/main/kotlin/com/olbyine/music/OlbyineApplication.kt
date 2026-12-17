package com.olbyine.music

import android.app.Application
import com.olbyine.music.data.AppleMusicClient
import com.olbyine.music.data.MusicLibraryRepository
import com.olbyine.music.data.OnlineLyricsRepository
import com.olbyine.music.data.OnlineMetadataRepository
import com.olbyine.music.data.SettingsRepository
import com.olbyine.music.data.SpotifyRepository
import com.olbyine.music.playback.PlaybackConnection
import com.olbyine.music.diagnostics.DiagnosticEvent
import com.olbyine.music.diagnostics.DiagnosticLogs
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class OlbyineApplication : Application() {
    companion object {
        var artworkCacheDir: java.io.File? = null
            private set
        @Volatile
        var instance: OlbyineApplication? = null
            private set
    }

    lateinit var musicLibrary: MusicLibraryRepository
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var appleMusic: AppleMusicClient
        private set
    /** 艺人 logo（Apple Music / TheAudioDB），艺人主页用。 */
    val artistBrands by lazy { com.olbyine.music.data.ArtistBrandRepository(this, appleMusic) }
    lateinit var onlineLyrics: OnlineLyricsRepository
        private set
    lateinit var playback: PlaybackConnection
        private set
    lateinit var onlineMetadata: OnlineMetadataRepository
        private set
    lateinit var netease: com.olbyine.music.data.NeteaseClient
        private set
    lateinit var lyricsHub: com.olbyine.music.data.LyricsHub
        private set
    val soundCloud: com.olbyine.music.data.SoundCloudClient by lazy { com.olbyine.music.data.SoundCloudClient(this) }
    val navidrome: com.olbyine.music.data.NavidromeClient by lazy { com.olbyine.music.data.NavidromeClient(this) }
    lateinit var webDav: com.olbyine.music.data.WebDavRepository
        private set
    val appScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
    val spotify: SpotifyRepository by lazy { SpotifyRepository(this) }
    val updateChecker by lazy { com.olbyine.music.data.UpdateChecker() }
    val neteaseDownloader by lazy { com.olbyine.music.data.NeteaseDownloader(this) }
    val downloadRecords by lazy { com.olbyine.music.data.DownloadRecords(this) }
    val downloadNotifier by lazy { com.olbyine.music.data.DownloadNotifier(this) }
    val backup by lazy { com.olbyine.music.data.BackupRepository(this) }
    val kuwo: com.olbyine.music.data.KuwoClient by lazy { com.olbyine.music.data.KuwoClient(this) }
    /** 嵌入式酷狗本地 API 服务（懒启动：第一次搜索 / 播放解析时才拉起）。 */
    val kugouServer by lazy { com.olbyine.music.data.KugouServerManager(this) }
    /** 酷狗账号与凭据（token/vip_token 走加密存储，失败降级普通 prefs）。 */
    val kugouAuth by lazy { com.olbyine.music.data.KugouAuth(this) }
    /** 酷狗下载：复用通用 MediaStore / 标签写入链路。 */
    val kugouDownloader by lazy { com.olbyine.music.data.KugouDownloader(kugou, neteaseDownloader) }
    val kugou: com.olbyine.music.data.KugouClient by lazy { com.olbyine.music.data.KugouClient(kugouServer, kugouAuth) }
    /** 酷狗已订阅歌单的本地状态缓存（规避服务端 2 分钟 apicache）。 */
    val kugouCollectedStore by lazy { com.olbyine.music.data.KugouCollectedPlaylistStore(this) }
    /** 酷狗签到本地状态：本地打卡日期兜底 + 每日自动签到开关。 */
    val kugouSignInStore by lazy { com.olbyine.music.data.KugouSignInStore(this) }
    /** 酷狗真实播放事件上报（听歌记录 / 等级）。懒创建，依赖全部延迟读取。 */
    val kugouListenReporter by lazy {
        com.olbyine.music.data.KugouListenReporter(
            client = { kugou },
            enabled = { settings.settings.value.kugouListenReport },
            loggedIn = { kugouAuth.state.value.let { it.loggedIn && !it.expired } },
            currentUserid = { kugouAuth.state.value.userid },
        )
    }
    val listenTogether: com.olbyine.music.data.ListenTogetherController by lazy { com.olbyine.music.data.ListenTogetherController(this, netease, playback, appScope) }
    val tvLink: com.olbyine.music.link.TvLinkController by lazy { com.olbyine.music.link.TvLinkController(this, playback, musicLibrary, lyricsHub, appScope) }
    val tvReceiver: com.olbyine.music.link.TvReceiver by lazy { com.olbyine.music.link.TvReceiver(this, playback, appScope) }
    val lxScripts by lazy { com.olbyine.music.data.LxScriptStore(this) }
    val lxPlaylists by lazy { com.olbyine.music.data.LxPlaylistStore(this) }
    val lxHttp by lazy { com.olbyine.music.data.LxHttp(this) }
    val lxRunner by lazy { com.olbyine.music.data.LxScriptRunner(this) }

    @get:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    val motionCache: androidx.media3.datasource.cache.SimpleCache by lazy {
        androidx.media3.datasource.cache.SimpleCache(
            java.io.File(cacheDir, "motion"),
            androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor(200L * 1024 * 1024),
            androidx.media3.database.StandaloneDatabaseProvider(this),
        )
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        artworkCacheDir = java.io.File(cacheDir, "remote-art").apply { mkdirs() }
        if (Application.getProcessName() != packageName) return
        musicLibrary = MusicLibraryRepository(this)
        settings = SettingsRepository(this)
        com.olbyine.music.data.NetworkState.start(this)
        appleMusic = AppleMusicClient(this)
        onlineLyrics = OnlineLyricsRepository(appleMusic, localKugou = { kugou })
        playback = PlaybackConnection(this)
        onlineMetadata = OnlineMetadataRepository(this, appleMusic)
        netease = com.olbyine.music.data.NeteaseClient(this)
        lyricsHub = com.olbyine.music.data.LyricsHub(musicLibrary, netease, kuwo, onlineLyrics, appScope)
        webDav = com.olbyine.music.data.WebDavRepository(this)
        listenTogether
        musicLibrary.remoteHeaders = webDav::headersFor
        appScope.launch { runCatching { musicLibrary.dropStoredCovers() } }
        // Root 加过 ColorOS 媒体白名单的：云控覆盖掉了就补回去
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { com.olbyine.music.playback.ColorOsMediaWhitelist.keepAlive(this@OlbyineApplication) } }
        com.olbyine.music.playback.usb.UsbAudioDriver.init(this)
        DiagnosticLogs.initialize(this)
        appScope.launch {
            playback.state.map { it.connected }.distinctUntilChanged().collect {
                DiagnosticLogs.record(DiagnosticEvent.PLAYBACK_CONNECTED, if (it) 1 else 0)
            }
        }
        appScope.launch {
            playback.state.map { it.playbackState to it.isPlaying }.distinctUntilChanged().collect { (state, playing) ->
                DiagnosticLogs.record(DiagnosticEvent.PLAYBACK_STATE, state, if (playing) 1 else 0)
            }
        }
        appScope.launch {
            com.olbyine.music.playback.usb.UsbAudioDriver.state.map { it.status }.distinctUntilChanged().collect {
                DiagnosticLogs.record(DiagnosticEvent.USB_DRIVER_STATE, it.ordinal)
            }
        }
        appScope.launch {
            playback.usbBitPerfectState.map { it.status }.distinctUntilChanged().collect {
                DiagnosticLogs.record(DiagnosticEvent.USB_SYSTEM_STATE, it.ordinal)
            }
        }
        // 酷狗本地服务状态变化（启动 / 就绪端口 / 失败）记进诊断日志
        appScope.launch {
            kugouServer.state.collect { state ->
                val code = when (state) {
                    is com.olbyine.music.data.KugouServerState.Stopped -> 0
                    is com.olbyine.music.data.KugouServerState.Starting -> 1
                    is com.olbyine.music.data.KugouServerState.Ready -> 2
                    is com.olbyine.music.data.KugouServerState.Failed -> 3
                }
                val detail = when (state) {
                    is com.olbyine.music.data.KugouServerState.Ready -> state.port
                    is com.olbyine.music.data.KugouServerState.Failed -> state.reason.hashCode()
                    else -> 0
                }
                DiagnosticLogs.record(DiagnosticEvent.KUGOU_SERVER_STATE, code, detail)
            }
        }
    }

    override fun onTerminate() {
        super.onTerminate()
        // 温和退出时确定性地关停本地酷狗服务，释放端口（进程被杀时线程随进程结束，无需处理）
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { kugouServer.stop() } }
    }
}
