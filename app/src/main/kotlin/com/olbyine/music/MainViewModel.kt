package com.olbyine.music

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.olbyine.music.data.AlbumInfo
import com.olbyine.music.data.AppleMusicSettings
import com.olbyine.music.data.MotionArtwork
import com.olbyine.music.data.MotionArtworkRepository
import com.olbyine.music.data.UiStyle
import com.olbyine.music.data.ArtistInfo
import com.olbyine.music.data.ArtworkPaletteRepository
import com.olbyine.music.data.MetadataCandidate
import com.olbyine.music.data.MetadataSource
import com.olbyine.music.data.OnlineMetadataRepository
import com.olbyine.music.data.RemotePlaylist
import com.olbyine.music.data.RemoteSong
import com.olbyine.music.data.SpotifyPlaylistSummary
import com.olbyine.music.data.LyricsDocument
import com.olbyine.music.data.LyricsCandidate
import com.olbyine.music.data.LyricsMatchStatus
import com.olbyine.music.data.LyricsMatcher
import com.olbyine.music.data.LyricsSearchSource
import com.olbyine.music.data.LyricsParser
import com.olbyine.music.data.Playlist
import com.olbyine.music.data.ThemeMode
import com.olbyine.music.data.Track
import com.olbyine.music.data.UserSettings
import com.olbyine.music.playback.ExternalMediaMonitor
import com.olbyine.music.playback.ExternalNowPlaying
import com.olbyine.music.playback.PlaybackState
import com.olbyine.music.playback.UsbBitPerfectState
import com.olbyine.music.playback.UsbBitPerfectStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.io.DataInputStream
import java.io.FileInputStream
import java.util.UUID
import kotlin.math.abs

enum class AppDestination { NOW_PLAYING, LIBRARY, ONLINE, SETTINGS }

enum class OutputMode(val label: String, val description: String) {
    STANDARD("标准", "16 位，经系统混音器输出，兼容性最好"),
    HI_RES("高解析", "32 位浮点输出，24 位音源不会被截成 16 位"),
    USB_DRIVER("USB 独占", "Olbyine 自带驱动直连 USB DAC，绕过系统音频"),
}

fun com.olbyine.music.data.UserSettings.outputMode(): OutputMode = when {
    usbDirectDriver -> OutputMode.USB_DRIVER
    floatOutput -> OutputMode.HI_RES
    else -> OutputMode.STANDARD
}
enum class LibraryFilter { ALL, FAVORITES }
enum class LibraryViewMode { LIST, GRID, TILES }
enum class LibrarySortMode(val label: String, val defaultDescending: Boolean = false) {
    TITLE("歌曲名"),
    ARTIST("艺术家"),
    ALBUM("专辑"),
    RECENT("最近导入", true),
    EDITED("修改时间", true),
    PLAYS("播放次数", true),
    TRACK_NUMBER("曲目编号"),
}

val AlbumOrder: Comparator<Track> = compareBy<Track> { if (it.discNumber > 0) it.discNumber else 1 }
    .thenBy { if (it.trackNumber > 0) it.trackNumber else Int.MAX_VALUE }
    .thenBy { it.displayName.lowercase() }

data class OnlineLyricsUiState(
    val trackId: String? = null,
    val visible: Boolean = false,
    val selectedSource: LyricsSearchSource = LyricsSearchSource.ALL,
    val queryTitle: String = "",
    val queryArtist: String = "",
    val searching: Boolean = false,
    val downloading: Boolean = false,
    val candidates: List<LyricsCandidate> = emptyList(),
    val message: String? = null,
)

enum class PlaylistSource(val label: String) { NETEASE("网易云"), SPOTIFY("Spotify") }

enum class StreamedSource(val label: String) { NETEASE("网易云"), LX("洛雪"), SOUNDCLOUD("SoundCloud") }

data class StreamedPlaylistItem(
    val key: String,
    val name: String,
    val count: Int,
    val cover: String?,
    val source: StreamedSource,
)

data class StreamedPlaylistUiState(
    val open: Boolean = false,
    val target: String? = null,
    val source: StreamedSource = StreamedSource.NETEASE,
    val loading: Boolean = false,
    val items: List<StreamedPlaylistItem> = emptyList(),
    val importing: String? = null,
    val message: String? = null,
)

data class PlaylistImportUiState(
    val visible: Boolean = false,
    val source: PlaylistSource = PlaylistSource.NETEASE,
    val spotifyConnected: Boolean = false,
    val spotifyClientId: String = "",
    val spotifyPlaylists: List<SpotifyPlaylistSummary> = emptyList(),
    val loading: Boolean = false,
    val playlist: RemotePlaylist? = null,
    val matches: Map<String, String> = emptyMap(),
    val message: String? = null,
)

data class ExternalLyricsUiState(
    val visible: Boolean = false,
    val access: Boolean = false,
    val nowPlaying: ExternalNowPlaying? = null,
    val document: LyricsDocument = LyricsDocument.Empty,
    val searching: Boolean = false,
    val message: String? = null,
    val fallbackArtworkPath: String? = null,
    val fallbackKey: String? = null,
) {
    val artworkPath: String?
        get() = nowPlaying?.artworkPath ?: fallbackArtworkPath?.takeIf { fallbackKey == nowPlaying?.key }
}

data class NeteaseLoginUiState(
    val qrContent: String? = null,
    val status: com.olbyine.music.data.QrLoginStatus? = null,
    val busy: Boolean = false,
    val error: String? = null,
)

data class NeteaseUiState(
    val account: com.olbyine.music.data.NeteaseAccount? = null,
    val playlists: List<com.olbyine.music.data.NeteasePlaylistSummary> = emptyList(),
    val loading: Boolean = false,
    val message: String? = null,
    val openPlaylist: com.olbyine.music.data.NeteasePlaylistSummary? = null,
    val songs: List<com.olbyine.music.data.NeteaseSong> = emptyList(),
    val songsLoading: Boolean = false,
    val songsPartial: Boolean = false,
    val liked: Set<Long> = emptySet(),
    val localMatches: Map<Long, String> = emptyMap(),
    val login: NeteaseLoginUiState? = null,
)

data class MetadataMatchUiState(
    val visible: Boolean = false,
    val trackId: String? = null,
    val queryTitle: String = "",
    val queryArtist: String = "",
    val searching: Boolean = false,
    val applying: Boolean = false,
    val candidates: List<MetadataCandidate> = emptyList(),
    val message: String? = null,
)

data class MainUiState(
    val tracks: List<Track> = emptyList(),
    val streamedTracks: List<Track> = emptyList(),
    val visibleTracks: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val currentTrack: Track? = null,
    val lxFavorites: Set<Long> = emptySet(),
    val queue: List<Track> = emptyList(),
    val playback: PlaybackState = PlaybackState(),
    val usbBitPerfectState: UsbBitPerfectState = UsbBitPerfectState(UsbBitPerfectStatus.NO_DEVICE),
    val settings: UserSettings = UserSettings(),
    val artworkColors: List<Int> = ArtworkPaletteRepository.DefaultColors,
    val destination: AppDestination = AppDestination.LIBRARY,
    val libraryFilter: LibraryFilter = LibraryFilter.ALL,
    val libraryViewMode: LibraryViewMode = LibraryViewMode.LIST,
    val librarySortMode: LibrarySortMode = LibrarySortMode.TITLE,
    val librarySortDescending: Boolean = false,
    /** 全部歌曲 / 收藏按自定义顺序排列（长按菜单按钮拖动调整） */
    val libraryCustomOrder: Boolean = false,
    val libraryFolderId: String? = null,
    val activePlaylistId: String? = null,
    val search: String = "",
    val lyricsVisible: Boolean = false,
    val importing: Boolean = false,
    val onlineLyrics: OnlineLyricsUiState = OnlineLyricsUiState(),
    val message: String? = null,
    val trackKeys: Map<String, TrackSortKeys> = emptyMap(),
    val libraryLoaded: Boolean = false,
)

data class PlayOrigin(
    val kind: String,
    val id: String,
    val title: String = "",
    val cover: String? = null,
    val scPlaylist: com.olbyine.music.data.ScPlaylist? = null,
    val ndAlbum: com.olbyine.music.data.NdAlbum? = null,
    val ndPlaylist: com.olbyine.music.data.NdPlaylist? = null,
)

private fun PlayOrigin.scStubPlaylist(): com.olbyine.music.data.ScPlaylist? {
    if (kind != "sc:playlist") return null
    val playlistId = id.substringAfterLast(':').toLongOrNull() ?: return null
    return com.olbyine.music.data.ScPlaylist(
        id = playlistId,
        title = title.ifBlank { "歌单" },
        user = com.olbyine.music.data.ScUser(0, "", null),
        artworkUrl = cover,
        trackCount = 0,
        album = false,
    )
}

private fun PlayOrigin.ndStubAlbum(): com.olbyine.music.data.NdAlbum? {
    if (kind != "nd:album" || id.isBlank()) return null
    return com.olbyine.music.data.NdAlbum(
        id = id,
        name = title.ifBlank { "专辑" },
        artist = "",
        artistId = null,
        coverArt = cover,
        songCount = 0,
        year = 0,
        durationSec = 0L,
        starred = false,
    )
}

private fun PlayOrigin.ndStubPlaylist(): com.olbyine.music.data.NdPlaylist? {
    if (kind != "nd:playlist" || id.isBlank()) return null
    return com.olbyine.music.data.NdPlaylist(id = id, name = title.ifBlank { "歌单" }, songCount = 0, coverArt = cover, owner = "")
}

data class LibraryReveal(
    val trackId: String,
    val kind: String,
    val id: String,
)

data class OnlineReveal(
    val provider: String,
    val trackId: String,
    val title: String = "",
    val artist: String = "",
    val songId: Long = 0,
    val scTrackId: Long = 0,
    val scPlaylist: com.olbyine.music.data.ScPlaylist? = null,
    val ndAlbum: com.olbyine.music.data.NdAlbum? = null,
    val ndPlaylist: com.olbyine.music.data.NdPlaylist? = null,
)

data class KuwoUiState(
    val query: String = "",
    val searching: Boolean = false,
    val hot: List<String> = emptyList(),
    val results: List<com.olbyine.music.data.KuwoSong> = emptyList(),
    val playlists: List<com.olbyine.music.data.KuwoPlaylist> = emptyList(),
    val searchingPlaylists: Boolean = false,
    val recommend: List<com.olbyine.music.data.KuwoPlaylist> = emptyList(),
    val recommendSort: String = "hot",
    val loadingRecommend: Boolean = false,
    val boards: List<com.olbyine.music.data.KuwoBoard> = emptyList(),
    val loadingBoards: Boolean = false,
    val mine: List<com.olbyine.music.data.LxPlaylist> = emptyList(),
    val mineOpen: Boolean = false,
    val importing: String? = null,
    val collection: com.olbyine.music.data.KuwoCollection? = null,
    val collectionId: String = "",
    val loadingCollection: Boolean = false,
    val message: String? = null,
)

enum class KugouTab(val label: String) {
    RECOMMEND("推荐"),
    RANK("排行"),
    SEARCH("搜索"),
    MINE("我的"),
}

enum class KugouLoginMode(val label: String) {
    QR("扫码登录"),
    PHONE("手机号登录"),
}

data class KugouCollection(
    val title: String,
    val subtitle: String? = null,
    val coverUrl: String? = null,
    val songs: List<com.olbyine.music.data.KugouSong> = emptyList(),
    val loading: Boolean = false,
    val fromMine: Boolean = false,
    /** 是否是「我喜欢」歌单（收藏 / 取消收藏时同步增删当前列表里的歌）。 */
    val isFavorites: Boolean = false,
    /** 歌单创建者昵称（详情 hero 用）。 */
    val creator: String? = null,
    /** 播放次数（详情 hero 用）。 */
    val playCount: Long = 0L,
    /** 是否已订阅该歌单（含本地即时缓存）。 */
    val collected: Boolean = false,
    /** 订阅歌单的稳定标识，取消订阅时传给服务端。 */
    val collectKey: String? = null,
    /** 当前歌单的 listid（写操作 / 取消订阅用）。 */
    val listId: String? = null,
    /** 是否是可编辑的自建歌单（改名 / 删除 / 加歌 / 移歌 / 保存歌曲顺序）。 */
    val isOwn: Boolean = false,
    /** `/user/playlist` 逐条 `list_ver`，保存歌单内歌曲顺序的乐观锁。 */
    val listVer: String? = null,
    /** 歌单评论目标 id（gid）；为空表示该歌单不支持评论。 */
    val commentId: String? = null,
    /** 歌单歌曲总数（brief 里的 songCount；详情只加载前 100 首，用于判断能否整体排序）。 */
    val totalCount: Int = 0,
    /** 歌单简介（编辑歌单时回填，保存时原样回传避免误清空）。 */
    val intro: String? = null,
)

/** 歌单内「添加歌曲」选择器状态。 */
data class KugouSongPickerState(
    val playlistId: String,
    val playlistName: String,
    val query: String = "",
    val results: List<com.olbyine.music.data.KugouSong> = emptyList(),
    val searching: Boolean = false,
    val adding: Boolean = false,
    val addedHashes: Set<String> = emptySet(),
    val message: String? = null,
)

/** 播放页「加入歌单」/ 歌单多选「收藏歌单」的酷狗自建歌单选择器状态（选中后加入酷狗云端歌单或音乐库歌单）。 */
data class KugouPlaylistPickerState(
    val track: com.olbyine.music.data.Track? = null,
    val songs: List<com.olbyine.music.data.KugouSong> = emptyList(),
    val adding: Boolean = false,
    val message: String? = null,
) {
    /** 本次要加入酷狗云歌单的歌曲（单曲模式从 [track] 还原）。 */
    val sourceSongs: List<com.olbyine.music.data.KugouSong>
        get() = if (songs.isNotEmpty()) songs else track?.let { listOf(com.olbyine.music.data.KugouSong.fromTrack(it)) }.orEmpty()

    /** 本次要加入音乐库歌单的曲目（多选模式从 [songs] 还原）。 */
    val sourceTracks: List<com.olbyine.music.data.Track>
        get() = if (track != null) listOf(track) else songs.map { it.toTrack() }

    /** 选择器副标题：单曲显示「曲名 · 艺人」，多选显示首数。 */
    val summary: String
        get() = if (songs.isNotEmpty()) "已选 ${songs.size} 首" else track?.let { "${it.title} · ${it.artist}" } ?: ""

    /** 用于新建歌单文案的歌曲指代（单曲 / 多首）。 */
    val trackNoun: String get() = if (songs.size > 1) "这些歌" else "这首歌"
}

/** 酷狗歌单详情「相似歌单」弹层状态（`/playlist/similar`）。 */
data class KugouSimilarState(
    val sourceId: String,
    val sourceTitle: String? = null,
    val items: List<com.olbyine.music.data.KugouPlaylistBrief> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
)

/** 酷狗歌手详情页状态（`/artist/detail` + `/artist/audios`）。 */
data class KugouArtistUiState(
    val name: String,
    val artistId: String? = null,
    val detail: com.olbyine.music.data.KugouArtistDetail? = null,
    val songs: List<com.olbyine.music.data.KugouSong> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    val loading: Boolean = false,
    val moreLoading: Boolean = false,
    val end: Boolean = false,
    val error: String? = null,
)

data class KugouUiState(
    val tab: KugouTab = KugouTab.RECOMMEND,
    val query: String = "",
    val searching: Boolean = false,
    val results: List<com.olbyine.music.data.KugouSong> = emptyList(),
    val message: String? = null,
    // 登录态
    val loggedIn: Boolean = false,
    val loginExpired: Boolean = false,
    val userid: String? = null,
    val nickname: String? = null,
    val avatarUrl: String? = null,
    val vip: Boolean = false,
    // 收藏（「我喜欢」歌单，存的是小写 hash）
    val favoriteHashes: Set<String> = emptySet(),
    val favoritesLoading: Boolean = false,
    val favoritesLoaded: Boolean = false,
    // 登录对话框（扫码 / 手机号）
    val loginDialog: Boolean = false,
    val loginMode: KugouLoginMode = KugouLoginMode.QR,
    val qrKey: String? = null,
    val qrUrl: String? = null,
    val qrBase64: String? = null,
    val qrStatus: Int? = null,
    val qrLoading: Boolean = false,
    val qrError: String? = null,
    val phoneSending: Boolean = false,
    val phoneLoggingIn: Boolean = false,
    val phoneCountdown: Int = 0,
    val phoneError: String? = null,
    val phoneInfo: String? = null,
    val phoneAccounts: List<com.olbyine.music.data.KugouLoginAccount> = emptyList(),
    // 歌单发现（并入推荐 tab）
    val categories: List<com.olbyine.music.data.KugouPlaylistCategory> = emptyList(),
    val discoverCategory: String = "",
    val discoverPlaylists: List<com.olbyine.music.data.KugouPlaylistBrief> = emptyList(),
    val discoverPage: Int = 1,
    val discoverEnd: Boolean = false,
    val discoverLoading: Boolean = false,
    val discoverLoaded: Boolean = false,
    /** 已订阅歌单标识集合（本地即时状态，服务端拉取后校正）。 */
    val collectedIds: Set<String> = emptySet(),
    // 搜索：歌单结果
    val playlistResults: List<com.olbyine.music.data.KugouPlaylistBrief> = emptyList(),
    val playlistSearching: Boolean = false,
    // 推荐 / 排行 / 我的
    val daily: List<com.olbyine.music.data.KugouSong> = emptyList(),
    val dailyLoading: Boolean = false,
    val ranks: List<com.olbyine.music.data.KugouRank> = emptyList(),
    val ranksLoading: Boolean = false,
    val myPlaylists: List<com.olbyine.music.data.KugouPlaylistBrief> = emptyList(),
    /** 我的歌单封面兜底：列表接口缺封面时用第一首歌的封面（key 同 [com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf]）。 */
    val myPlaylistCovers: Map<String, String> = emptyMap(),
    val mineLoading: Boolean = false,
    val mineLoaded: Boolean = false,
    // 歌单 / 榜单详情页
    val collection: KugouCollection? = null,
    /** `/user/playlist` 列表级 `total_ver`（歌单改名 / 删除 / 排序的乐观锁）。 */
    val totalVer: Long = 0L,
    /** 歌单内「添加歌曲」选择器（非空时展示弹层）。 */
    val songPicker: KugouSongPickerState? = null,
    /** 播放页「加入歌单」的酷狗自建歌单选择器（非空时展示弹层）。 */
    val playlistPicker: KugouPlaylistPickerState? = null,
    /** 歌单详情「相似歌单」弹层（非空时展示弹层）。 */
    val similar: KugouSimilarState? = null,
    /** 歌手详情页（非空时展示，酷狗曲目点歌手名进入）。 */
    val artistPage: KugouArtistUiState? = null,
    // 签到日历 / 会员状态（移植自 MD3Music）
    val vipDetail: com.olbyine.music.data.KugouVipDetail? = null,
    /** 当月签到记录（原始月份，UI 负责按当前年月与 svip 过滤）。 */
    val signInRecords: List<com.olbyine.music.data.KugouVipDayRecord> = emptyList(),
    val signInRecordsLoading: Boolean = false,
    /** 本地打卡兜底日期（yyyy-MM-dd 集合），服务端记录不及时时保证今天立即打勾。 */
    val localSignedDays: Set<String> = emptySet(),
    val autoSignInEnabled: Boolean = true,
    val manualSignInRunning: Boolean = false,
    val listenClaimRunning: Boolean = false,
    val adClaimRunning: Boolean = false,
    /** 签到 / 领取操作的结果提示（显示在签到日历页）。 */
    val signInMessage: String? = null,
)

data class BackupUiState(
    val busy: Boolean = false,
    val message: String? = null,
    val lastBackupAt: Long = 0L,
    val lastRestoreAt: Long = 0L,
)

data class NeteaseDownloadState(
    val songId: Long,
    val title: String,
    val level: String,
    val progress: Float = 0f,
    val done: Boolean = false,
    val failed: Boolean = false,
    val paused: Boolean = false,
    val fileName: String = "",
    val bytes: Long = 0L,
    val totalBytes: Long = 0L,
)

data class KugouDownloadState(
    val hash: String,
    val title: String,
    val level: String,
    val progress: Float = 0f,
    val done: Boolean = false,
    val failed: Boolean = false,
    val paused: Boolean = false,
    val fileName: String = "",
    val bytes: Long = 0L,
    val totalBytes: Long = 0L,
)

enum class KugouCommentKind { SONG, PLAYLIST }

data class KugouCommentUiState(
    val kind: KugouCommentKind = KugouCommentKind.SONG,
    val song: com.olbyine.music.data.KugouSong? = null,
    /** 歌单评论目标 id（gid）与标题（`kind == PLAYLIST` 时有效）。 */
    val playlistId: String? = null,
    val playlistTitle: String? = null,
    val comments: List<com.olbyine.music.data.KugouComment> = emptyList(),
    val hotComments: List<com.olbyine.music.data.KugouComment> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    /** 评论区 id（`/comment/music` 顶层 childrenid），楼层接口 special_id 兜底。 */
    val childrenId: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val sending: Boolean = false,
    val input: String = "",
    val message: String? = null,
    /** 楼中楼线程：当前打开的顶层评论（null = 主列表）。 */
    val thread: com.olbyine.music.data.KugouComment? = null,
    val replies: List<com.olbyine.music.data.KugouComment> = emptyList(),
    val repliesPage: Int = 1,
    val repliesLoading: Boolean = false,
    val repliesMore: Boolean = true,
    /** 正在回复的目标评论（主列表里的顶层评论，或楼层内的某条回复）。 */
    val replyTarget: com.olbyine.music.data.KugouComment? = null,
) {
    val active: Boolean
        get() = if (kind == KugouCommentKind.PLAYLIST) !playlistId.isNullOrBlank() else song != null

    val targetTitle: String
        get() = if (kind == KugouCommentKind.PLAYLIST) playlistTitle.orEmpty() else song?.title.orEmpty()
}

/** 下载过的歌又要下载时，等用户决定跳过还是重新下载 */
data class DuplicateDownloadPrompt(
    val songs: List<com.olbyine.music.data.NeteaseSong>,
    val level: String,
)

data class CollectionResumePoint(
    val songId: Long,
    val title: String,
    val positionMs: Long,
    val at: Long,
)

data class TrackSortKeys(val title: String, val artist: String, val album: String) {
    fun forMode(mode: LibrarySortMode): String = when (mode) {
        LibrarySortMode.ARTIST -> artist
        LibrarySortMode.ALBUM -> album
        else -> title
    }
}

object SortKeys {
    private val memo = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val transliterator by lazy { android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII") }

    fun of(value: String): String = memo[value] ?: synchronized(this) {
        memo.getOrPut(value) { transliterator.transliterate(value.trim()).lowercase(java.util.Locale.ROOT) }
    }

    fun cachedOrPlain(value: String): String = memo[value] ?: value.trim().lowercase(java.util.Locale.ROOT)

    fun letter(key: String): String = key.firstOrNull()?.uppercaseChar()?.takeIf { it in 'A'..'Z' }?.toString() ?: "#"
}

private val PAREN_SUFFIX_RE = Regex("[(（\\[【].*?[)）\\]】]")

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as OlbyineApplication
    val listenTogether: com.olbyine.music.data.ListenTogetherController get() = app.listenTogether
    private val library = app.musicLibrary
    private val playback = app.playback
    private val settingsRepository = app.settings
    private val onlineLyricsRepository = app.onlineLyrics
    private val artworkPaletteRepository = ArtworkPaletteRepository(application.applicationContext)
    private val savedPlayback = application.getSharedPreferences("native_playback", Application.MODE_PRIVATE)
    private val libraryPreferences = application.getSharedPreferences("native_library_view", Application.MODE_PRIVATE)

    private val _trackReveal = MutableStateFlow<LibraryReveal?>(null)
    val trackReveal: StateFlow<LibraryReveal?> = _trackReveal
    private val _playOrigin = MutableStateFlow<PlayOrigin?>(null)
    val playOrigin: StateFlow<PlayOrigin?> = _playOrigin
    private val _downloadRecords = MutableStateFlow(app.downloadRecords.all())
    val downloadRecords: StateFlow<List<com.olbyine.music.data.DownloadRecord>> = _downloadRecords
    private val _neteaseDownloads = MutableStateFlow<Map<Long, NeteaseDownloadState>>(emptyMap())
    val neteaseDownloads: StateFlow<Map<Long, NeteaseDownloadState>> = _neteaseDownloads
    private val _kugouDownloads = MutableStateFlow<Map<String, KugouDownloadState>>(emptyMap())
    val kugouDownloads: StateFlow<Map<String, KugouDownloadState>> = _kugouDownloads
    private val _kugouComments = MutableStateFlow(KugouCommentUiState())
    val kugouComments: StateFlow<KugouCommentUiState> = _kugouComments
    private val _duplicateDownloads = MutableStateFlow<List<DuplicateDownloadPrompt>>(emptyList())
    val duplicateDownloads: StateFlow<List<DuplicateDownloadPrompt>> = _duplicateDownloads
    private val _netease = MutableStateFlow(NeteaseUiState(account = app.netease.account.value))
    val neteaseState: StateFlow<NeteaseUiState> = _netease
    private val _kuwo = MutableStateFlow(KuwoUiState())
    val kuwoState: StateFlow<KuwoUiState> = _kuwo
    private var kuwoJob: Job? = null
    private val _kugou = MutableStateFlow(KugouUiState(autoSignInEnabled = app.kugouSignInStore.autoSignIn))
    val kugouState: StateFlow<KugouUiState> = _kugou
    private var kugouJob: Job? = null
    private var kugouDailyJob: Job? = null
    private var kugouCategoriesJob: Job? = null
    private var kugouDiscoverJob: Job? = null
    private var kugouPlaylistSearchJob: Job? = null
    private var kugouCollectJob: Job? = null
    private var kugouRanksJob: Job? = null
    private var kugouMineJob: Job? = null
    private var kugouPlaylistCoverJob: Job? = null
    private var kugouCollectionJob: Job? = null
    private var kugouLoginJob: Job? = null
    private var kugouCaptchaJob: Job? = null
    private var kugouPhoneLoginJob: Job? = null
    private var kugouCountdownJob: Job? = null
    private var kugouFavoritesJob: Job? = null
    private var kugouMutateJob: Job? = null
    private var kugouPickerJob: Job? = null
    private var kugouPlaylistPickerJob: Job? = null
    private var kugouSimilarJob: Job? = null
    private var kugouArtistJob: Job? = null
    private var kugouAutoSignInJob: Job? = null
    private var kugouSignInLoadJob: Job? = null
    private var kugouListenClaimJob: Job? = null
    private var kugouAdClaimJob: Job? = null
    /** 当前账号「我喜欢」歌单的 listid（写接口用）与歌曲记录 fileid（取消收藏删除用）。 */
    private var kugouFavoriteListId: String? = null
    private var kugouFavoriteFileIds: Map<String, String> = emptyMap()
    /** 正在与服务器同步的红心 hash，避免同一首歌连点造成竞态。 */
    private val kugouFavoriteBusy = java.util.Collections.synchronizedSet(HashSet<String>())
    /** 多账号选择二次登录时复用的手机号与验证码（不进入 UI 状态）。 */
    private var pendingKugouPhone: Pair<String, String>? = null
    /** 设置页读取本地服务状态 / 重启服务用。 */
    val kugouServer get() = app.kugouServer
    private val _backupState = MutableStateFlow(BackupUiState())
    val backupState: StateFlow<BackupUiState> = _backupState
    private val _appUpdate = MutableStateFlow<com.olbyine.music.data.AppUpdate?>(null)
    val appUpdate: StateFlow<com.olbyine.music.data.AppUpdate?> = _appUpdate
    private val _updateChecking = MutableStateFlow(false)
    val updateChecking: StateFlow<Boolean> = _updateChecking
    private val _onlineReveal = MutableStateFlow<OnlineReveal?>(null)
    val onlineReveal: StateFlow<OnlineReveal?> = _onlineReveal
    private val _collectionResume = MutableStateFlow<Map<String, CollectionResumePoint>>(emptyMap())
    val collectionResume: StateFlow<Map<String, CollectionResumePoint>> = _collectionResume
    private val _activeCollection = MutableStateFlow<String?>(null)
    val activeCollection: StateFlow<String?> = _activeCollection
    private var activeQueueIds: Set<String> = emptySet()
    private var activeSongByTrack: Map<String, Long> = emptyMap()
    private var activeCollectionAt = 0L
    private var resumeWriteAt = 0L

    private val destination = MutableStateFlow(startDestination())
    private var returnDestination = startDestination()

    private fun startDestination(): AppDestination =
        if (settingsRepository.settings.value.startPage == "streaming") AppDestination.ONLINE else AppDestination.LIBRARY
    private val filter = MutableStateFlow(LibraryFilter.ALL)
    private val search = MutableStateFlow("")
    private val viewMode = MutableStateFlow(enumPreference(KEY_VIEW_MODE, LibraryViewMode.LIST))
    private val sortMode = MutableStateFlow(enumPreference(KEY_SORT_MODE, LibrarySortMode.TITLE))
    private val sortDescending = MutableStateFlow(libraryPreferences.getBoolean(KEY_SORT_DESC, false))
    private val customOrder = MutableStateFlow(libraryPreferences.getBoolean(KEY_SORT_CUSTOM, false))
    // 曲库可能有几千首，顺序单独存成文件，不塞进偏好设置
    private val customOrderFile get() = java.io.File(app.filesDir, "library_custom_order.txt")
    private val customTrackOrder = MutableStateFlow(
        runCatching { customOrderFile.takeIf { it.exists() }?.readLines()?.filter(String::isNotBlank) }.getOrNull().orEmpty(),
    )
    private val folderId = MutableStateFlow<String?>(null)
    private val playlistId = MutableStateFlow<String?>(null)
    private val lyricsVisible = MutableStateFlow(false)
    private val importing = MutableStateFlow(false)
    private val onlineLyrics = MutableStateFlow(OnlineLyricsUiState())
    private val artworkColors = MutableStateFlow(ArtworkPaletteRepository.DefaultColors)
    private val message = MutableStateFlow<String?>(null)
    private val _externalLyrics = MutableStateFlow(ExternalLyricsUiState())
    val externalLyrics: StateFlow<ExternalLyricsUiState> = _externalLyrics
    private val automaticAttempts = mutableSetOf<String>()
    private val lyricsRepair = mutableSetOf<String>()
    private val automaticLyricsQueue = Channel<String>(Channel.BUFFERED)
    private var manualLyricsJob: Job? = null
    private var manualDownloadJob: Job? = null
    private var manualLyricsRequest = 0L
    private var fontImportJob: Job? = null
    private val onlineTracks = MutableStateFlow<Map<String, Track>>(emptyMap())

    private val _lxFavorites = MutableStateFlow(runCatching { app.lxPlaylists.favoriteIds() }.getOrDefault(emptySet()))

    val lxFavorites: StateFlow<Set<Long>> = _lxFavorites
    val lxPlaylists: com.olbyine.music.data.LxPlaylistStore get() = app.lxPlaylists

    /** 启用了洛雪自定义源且它没声明不支持网易云（wy）：网易云无版权/未开在线播放的歌可以交给洛雪取地址。 */
    fun lxCanPlayNetease(): Boolean = runCatching {
        app.lxScripts.enabled().any { script -> !script.initialized || script.sources.isEmpty() || script.sources.any { it.key == "wy" } }
    }.getOrDefault(false)

    private fun com.olbyine.music.data.NeteaseSong.lxTrack(): Track = toTrack().copy(uri = "ncm://song/$id?lx=1")

    private val indexedTracks = combine(library.tracks, library.loaded, library.streamedTracks, onlineTracks) { tracks, loaded, streamed, online ->
        val all = tracks + streamed
        IndexedTracks(
            tracks = tracks,
            streamed = streamed,
            byId = online + all.associateBy(Track::id),
            keys = all.associate { track ->
                track.id to TrackSortKeys(SortKeys.of(track.title), SortKeys.of(track.artist), SortKeys.of(track.album))
            },
            loaded = loaded,
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), IndexedTracks(emptyList(), emptyList(), emptyMap(), emptyMap(), false))

    private val visibleTracks = combine(
        library.tracks,
        library.playlists,
        combine(filter, search) { selectedFilter, query -> selectedFilter to query.trim() },
        combine(sortMode, folderId, playlistId, sortDescending) { sort, folder, playlist, desc ->
            SortSelection(sort, folder, playlist, desc)
        },
        combine(customOrder, customTrackOrder) { custom, order -> if (custom) order else null },
    ) { tracks, playlists, query, selection, custom ->
        val (selectedFilter, normalizedQuery) = query
        val (sort, folder, playlist, desc) = selection
        val chosen = playlists.firstOrNull { it.id == playlist }
        val positions = chosen?.trackIds?.withIndex()?.associate { it.value to it.index }.orEmpty()
        tracks.filter { track ->
            (selectedFilter != LibraryFilter.FAVORITES || track.favorite) &&
                (folder == null || track.folderId == folder) &&
                (chosen == null || track.id in positions) &&
                (normalizedQuery.isEmpty() || listOf(track.title, track.artist, track.album)
                    .any { it.contains(normalizedQuery, ignoreCase = true) })
        }.let { filtered ->
            if (chosen != null) filtered.sortedBy { positions[it.id] ?: Int.MAX_VALUE }
            else if (custom != null && folder == null) customSorted(filtered, custom)
            else sortTracks(filtered, sort, desc)
        }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val albums: StateFlow<List<com.olbyine.music.data.Album>> = library.tracks
        .map { tracks -> buildAlbums(tracks) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    val importProgress: StateFlow<com.olbyine.music.data.ImportProgress?> = library.importProgress

    val uiState: StateFlow<MainUiState> = combine(
        combine(indexedTracks, library.playlists, playback.state, playback.usbBitPerfectState, settingsRepository.settings) { tracks, playlists, player, usb, settings ->
            LibraryCore(tracks.tracks, tracks.streamed, tracks.byId, tracks.keys, tracks.loaded, playlists, player, usb, settings)
        },
        combine(destination, filter, search) { destination, filter, search ->
            Triple(destination, filter, search)
        },
        combine(viewMode, sortMode, folderId, playlistId, sortDescending) { view, sort, folder, playlist, desc ->
            LibrarySelection(view, sort, folder, playlist, desc)
        }.combine(customOrder) { selection, custom -> selection.copy(custom = custom) },
        combine(lyricsVisible, importing, onlineLyrics, message, artworkColors) { lyrics, importing, online, message, colors ->
            TransientState(lyrics, importing, online, message, colors)
        },
        visibleTracks,
    ) { core, navigation, selection, transient, visible ->
        val tracks = core.tracks
        val player = core.player
        val settings = core.settings
        val (currentDestination, currentFilter, query) = navigation
        val tracksById = core.tracksById
        MainUiState(
            tracks = tracks,
            streamedTracks = core.streamed,
            visibleTracks = visible,
            playlists = core.playlists,
            currentTrack = player.currentMediaId?.let { id ->
                val track = tracksById[id] ?: playerTrack(id, player)
                if (id.startsWith("ncm:") && !player.currentUri.isNullOrBlank()) track?.copy(uri = player.currentUri) else track
            },
            // 曲库里查不到的歌用播放器记的元数据补上，保证队列和播放器下标一一对应（拖动、移除、插播都按下标走）
            queue = player.queueIds.mapIndexed { i, id -> tracksById[id] ?: queueTrack(id, player.queueMeta.getOrNull(i)) },
            playback = player,
            usbBitPerfectState = core.usb,
            settings = settings,
            artworkColors = transient.artworkColors,
            destination = currentDestination,
            libraryFilter = currentFilter,
            libraryViewMode = selection.view,
            librarySortMode = selection.sort,
            librarySortDescending = selection.desc,
            libraryCustomOrder = selection.custom,
            libraryFolderId = selection.folder,
            activePlaylistId = selection.playlist,
            search = query,
            lyricsVisible = transient.lyricsVisible,
            importing = transient.importing,
            onlineLyrics = transient.onlineLyrics,
            message = transient.message,
            trackKeys = core.keys,
            libraryLoaded = core.loaded,
        )
    }.flowOn(Dispatchers.Default)
        .combine(_lxFavorites) { snapshot, favorites ->
            if (snapshot.lxFavorites == favorites) snapshot else snapshot.copy(lxFavorites = favorites)
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000L),
            MainUiState(
                settings = settingsRepository.settings.value,
                destination = destination.value,
                libraryViewMode = viewMode.value,
                librarySortMode = sortMode.value,
                librarySortDescending = sortDescending.value,
            ),
        )

    val parsedLyrics: StateFlow<LyricsDocument> = app.lyricsHub.document

    init {
        _collectionResume.value = readResumePoints()
        viewModelScope.launch {
            runCatching { app.kugouAuth.refresh() }
            app.kugouAuth.state.collect { syncKugouAuth(it) }
        }
        viewModelScope.launch { app.neteaseDownloader.clearPending() }
        readActiveCollection()
        if (settingsRepository.settings.value.autoUpdateCheck) checkForUpdates()
        restorePlaybackQueue()
        persistPlaybackPosition()
        processAutomaticLyricsQueue()
        observeArtworkColors()
        viewModelScope.launch {
            playback.state.map { it.currentMediaId }.distinctUntilChanged().collect { mediaId ->
                app.lyricsHub.setCurrent(mediaId)
                val trackId = mediaId ?: return@collect
                val track = library.tracks.value.firstOrNull { it.id == trackId } ?: return@collect
                val repair = track.jsonOnlyLyrics()
                if (!repair && !settingsRepository.settings.value.automaticLyricsEnabled) return@collect
                if ((repair || needsAutomaticLyrics(track)) && automaticAttempts.add(track.id)) {
                    if (repair) lyricsRepair.add(track.id)
                    automaticLyricsQueue.send(track.id)
                }
            }
        }
        viewModelScope.launch {
            library.loaded.first { it }
            val broken = library.tracks.value.filter { track -> track.jsonOnlyLyrics() }
            broken.forEach { track ->
                if (automaticAttempts.add(track.id)) {
                    lyricsRepair.add(track.id)
                    automaticLyricsQueue.send(track.id)
                }
            }
        }
        viewModelScope.launch {
            playback.state.collect { state ->
                val key = _activeCollection.value ?: return@collect
                val ids = activeQueueIds
                if (ids.isNotEmpty() && state.queueIds.isNotEmpty() && ids.none { it in state.queueIds } &&
                    System.currentTimeMillis() - activeCollectionAt > 2_500L
                ) {
                    _activeCollection.value = null
                    activeQueueIds = emptySet()
                    activeSongByTrack = emptyMap()
                    persistActiveCollection()
                    return@collect
                }
                val mediaId = state.currentMediaId ?: return@collect
                val songId = activeSongByTrack[mediaId] ?: return@collect
                val previous = _collectionResume.value[key]
                val changed = previous?.songId != songId
                val now = System.currentTimeMillis()
                if (!changed && now - resumeWriteAt < 3_000L) return@collect
                resumeWriteAt = now
                _collectionResume.value = _collectionResume.value + (key to CollectionResumePoint(
                    songId = songId,
                    title = state.currentTitle ?: previous?.title.orEmpty(),
                    positionMs = state.positionMs.coerceAtLeast(0L),
                    at = now,
                ))
                persistResumePoints()
            }
        }
    }

    fun navigateTo(value: AppDestination) {
        if (value == AppDestination.NOW_PLAYING && destination.value != AppDestination.NOW_PLAYING) {
            returnDestination = destination.value
        } else if (value != AppDestination.NOW_PLAYING) {
            returnDestination = value
        }
        destination.value = value
        if (value != AppDestination.NOW_PLAYING) lyricsVisible.value = false
    }

    fun collapseNowPlaying() {
        val target = returnDestination.takeIf { it != AppDestination.NOW_PLAYING } ?: AppDestination.LIBRARY
        destination.value = target
        lyricsVisible.value = false
    }

    fun setSearch(value: String) {
        search.value = value
    }

    fun setLibraryFilter(value: LibraryFilter) {
        filter.value = value
    }

    fun setLibraryViewMode(value: LibraryViewMode) {
        viewMode.value = value
        libraryPreferences.edit().putString(KEY_VIEW_MODE, value.name).apply()
    }

    /** 自定义顺序：没排过的歌（新导入的）按导入时间接在最后。 */
    private fun customSorted(tracks: List<Track>, order: List<String>): List<Track> {
        val position = HashMap<String, Int>(order.size * 2)
        order.forEachIndexed { index, id -> position.putIfAbsent(id, index) }
        return tracks.sortedWith(compareBy<Track> { position[it.id] ?: Int.MAX_VALUE }.thenBy { it.addedAt }.thenBy { it.id })
    }

    fun setLibraryCustomOrder() {
        if (customOrder.value) return
        // 第一次切到自定义顺序时，以当前看到的排序作为起点
        if (customTrackOrder.value.isEmpty()) {
            saveCustomTrackOrder(sortTracks(library.tracks.value, sortMode.value, sortDescending.value).map(Track::id))
        }
        customOrder.value = true
        libraryPreferences.edit().putBoolean(KEY_SORT_CUSTOM, true).apply()
    }

    /**
     * 拖动后保存。moved 可能只是收藏或搜索结果里的那几首：只在它们原来占的位置之间重排，其他歌曲不动。
     */
    fun reorderLibraryTracks(moved: List<String>) {
        val full = customSorted(library.tracks.value, customTrackOrder.value).map(Track::id)
        val subset = moved.toHashSet()
        val next = moved.iterator()
        val merged = full.map { id -> if (id in subset && next.hasNext()) next.next() else id }
        saveCustomTrackOrder(merged)
    }

    private fun saveCustomTrackOrder(ids: List<String>) {
        customTrackOrder.value = ids
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val tmp = java.io.File(app.filesDir, "library_custom_order.txt.tmp")
                tmp.writeText(ids.joinToString("\n"))
                tmp.renameTo(customOrderFile)
            }
        }
    }

    fun setLibrarySortMode(value: LibrarySortMode) {
        if (customOrder.value) {
            customOrder.value = false
            libraryPreferences.edit().putBoolean(KEY_SORT_CUSTOM, false).apply()
            if (sortMode.value == value) return
        }
        if (sortMode.value == value) {
            setLibrarySortDescending(!sortDescending.value)
            return
        }
        sortMode.value = value
        libraryPreferences.edit().putString(KEY_SORT_MODE, value.name).apply()
        setLibrarySortDescending(value.defaultDescending)
    }

    fun setLibrarySortDescending(value: Boolean) {
        sortDescending.value = value
        libraryPreferences.edit().putBoolean(KEY_SORT_DESC, value).apply()
    }

    fun setPlayOrigin(origin: PlayOrigin?) {
        _playOrigin.value = origin
        persistPlayOrigin(origin)
    }

    private fun persistPlayOrigin(origin: PlayOrigin?) {
        val editor = savedPlayback.edit()
        if (origin == null) {
            editor.remove(KEY_ORIGIN_KIND).remove(KEY_ORIGIN_ID).remove(KEY_ORIGIN_TITLE).remove(KEY_ORIGIN_COVER).apply()
            return
        }
        editor.putString(KEY_ORIGIN_KIND, origin.kind)
            .putString(KEY_ORIGIN_ID, origin.id)
            .putString(KEY_ORIGIN_TITLE, origin.title)
            .putString(KEY_ORIGIN_COVER, origin.cover)
            .apply()
    }

    private fun readPersistedOrigin(): PlayOrigin? {
        val kind = savedPlayback.getString(KEY_ORIGIN_KIND, null)?.takeIf(String::isNotBlank) ?: return null
        val id = savedPlayback.getString(KEY_ORIGIN_ID, null).orEmpty()
        return PlayOrigin(
            kind = kind,
            id = id,
            title = savedPlayback.getString(KEY_ORIGIN_TITLE, null).orEmpty(),
            cover = savedPlayback.getString(KEY_ORIGIN_COVER, null),
        )
    }

    fun revealInLibrary(track: Track) {
        val origin = _playOrigin.value
        if (!track.isOnline) {
            val kind = origin?.kind?.takeIf { it == "folder" || it == "playlist" || it == "album" }
            val id = origin?.id.orEmpty()
            _trackReveal.value = LibraryReveal(track.id, kind ?: "folder", if (kind == null) "" else id)
            navigateTo(AppDestination.LIBRARY)
            return
        }
        when {
            track.id.startsWith("ncm:") -> {
                val songId = track.id.removePrefix("ncm:").toLongOrNull() ?: return
                _onlineReveal.value = OnlineReveal(provider = "netease", trackId = track.id, songId = songId, title = track.title)
                val originKind = origin?.kind
                val originId = origin?.id?.toLongOrNull()
                if ((originKind == "ncm:PLAYLIST" || originKind == "ncm:ALBUM" || originKind == "ncm:CHART" || originKind == "ncm:DAILY") && originId != null) {
                    openNeteasePlaylist(
                        com.olbyine.music.data.NeteasePlaylistSummary(
                            originId,
                            origin.title.orEmpty(),
                            origin.cover,
                            0,
                            "",
                            liked = false,
                            own = false,
                            kind = runCatching { com.olbyine.music.data.NeteaseCollectionKind.valueOf(originKind.removePrefix("ncm:")) }
                                .getOrDefault(com.olbyine.music.data.NeteaseCollectionKind.PLAYLIST),
                        ),
                    )
                    return
                }
                viewModelScope.launch {
                    val albumId = runCatching { netease.song(songId)?.albumId?.takeIf { it > 0 } }.getOrNull()
                    if (albumId == null) {
                        _onlineReveal.value = null
                        message.value = "这首歌没有可打开的专辑页"
                    }
                    if (albumId != null) {
                        openNeteasePlaylist(
                            com.olbyine.music.data.NeteasePlaylistSummary(
                                albumId,
                                "专辑",
                                null,
                                0,
                                "",
                                liked = false,
                                own = false,
                                kind = com.olbyine.music.data.NeteaseCollectionKind.ALBUM,
                            ),
                        )
                    }
                }
            }
            track.id.startsWith("kw:") -> {
                _onlineReveal.value = OnlineReveal(
                    provider = "kuwo",
                    trackId = track.id,
                    title = track.title,
                    artist = track.artist,
                )
                when (origin?.kind) {
                    "kw:BOARD" -> openKuwoBoard(origin.id)
                    "kw:PLAYLIST" -> origin.id.toLongOrNull()?.let { openKuwoPlaylist(it) }
                    "kw:LX" -> openLxPlaylist(origin.id)
                    else -> Unit
                }
            }
            track.id.startsWith("sc:") -> {
                val scId = track.id.removePrefix("sc:").toLongOrNull() ?: return
                _onlineReveal.value = OnlineReveal(
                    provider = "soundcloud",
                    trackId = track.id,
                    scTrackId = scId,
                    title = track.title,
                    scPlaylist = origin?.scPlaylist ?: origin?.scStubPlaylist(),
                )
            }
            else -> _onlineReveal.value = OnlineReveal(
                provider = "navidrome",
                trackId = track.id,
                title = track.title,
                artist = track.artist,
                ndAlbum = origin?.ndAlbum ?: origin?.ndStubAlbum(),
                ndPlaylist = origin?.ndPlaylist ?: origin?.ndStubPlaylist(),
            )
        }
    }

    fun clearOnlineReveal() {
        _onlineReveal.value = null
    }

    fun clearTrackReveal() {
        _trackReveal.value = null
    }

    fun setLibraryFolderId(value: String?) {
        folderId.value = value
        if (value != null) playlistId.value = null
    }

    fun setActivePlaylistId(value: String?) {
        playlistId.value = value
        if (value != null) folderId.value = null
    }

    fun createPlaylist(name: String) = libraryAction {
        playlistId.value = library.createPlaylist(name).id
        folderId.value = null
    }

    fun renamePlaylist(id: String, name: String) = libraryAction { library.renamePlaylist(id, name) }

    fun deletePlaylist(id: String) = libraryAction {
        library.deletePlaylist(id)
        if (playlistId.value == id) playlistId.value = null
    }

    fun addToPlaylist(id: String, trackId: String) = libraryAction {
        library.addToPlaylist(id, trackId)
    }

    fun removeFromPlaylist(id: String, trackId: String) = libraryAction {
        library.removeFromPlaylist(id, trackId)
    }

    fun reorderPlaylistTracks(id: String, orderedTrackIds: List<String>) = libraryAction {
        library.reorderPlaylistTracks(id, orderedTrackIds)
    }

    private val _streamedPicker = MutableStateFlow(StreamedPlaylistUiState())
    val streamedPicker: StateFlow<StreamedPlaylistUiState> = _streamedPicker
    private var streamedPickerJob: Job? = null

    fun openStreamedPlaylistPicker(playlistId: String) {
        _streamedPicker.value = StreamedPlaylistUiState(open = true, target = playlistId)
        loadStreamedPlaylists(StreamedSource.NETEASE)
    }

    fun dismissStreamedPlaylistPicker() {
        streamedPickerJob?.cancel()
        streamedPickerJob = null
        _streamedPicker.value = StreamedPlaylistUiState()
    }

    fun selectStreamedSource(source: StreamedSource) {
        if (_streamedPicker.value.source == source && _streamedPicker.value.items.isNotEmpty()) return
        loadStreamedPlaylists(source)
    }

    private fun loadStreamedPlaylists(source: StreamedSource) {
        streamedPickerJob?.cancel()
        _streamedPicker.value = _streamedPicker.value.copy(source = source, loading = true, items = emptyList(), message = null)
        streamedPickerJob = viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    when (source) {
                        StreamedSource.NETEASE -> app.netease.playlists().map { playlist ->
                            StreamedPlaylistItem(
                                key = "ncm:${playlist.id}",
                                name = playlist.name,
                                count = playlist.trackCount,
                                cover = playlist.coverUrl,
                                source = source,
                            )
                        }
                        StreamedSource.LX -> app.lxPlaylists.all().map { playlist ->
                            StreamedPlaylistItem(
                                key = "lx:${playlist.id}",
                                name = playlist.name.ifBlank { "未命名歌单" },
                                count = playlist.songs.size,
                                cover = playlist.songs.firstOrNull()?.coverUrl,
                                source = source,
                            )
                        }
                        StreamedSource.SOUNDCLOUD -> app.soundCloud.myPlaylists().map { playlist ->
                            StreamedPlaylistItem(
                                key = "sc:${playlist.id}",
                                name = playlist.title,
                                count = playlist.trackCount,
                                cover = playlist.artworkUrl,
                                source = source,
                            )
                        }
                    }
                }
            }
            _streamedPicker.value = result.fold(
                onSuccess = { items ->
                    _streamedPicker.value.copy(
                        loading = false,
                        items = items,
                        message = if (items.isEmpty()) "${source.label}没有可用的歌单" else null,
                    )
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    _streamedPicker.value.copy(
                        loading = false,
                        items = emptyList(),
                        message = error.message?.takeIf { it.isNotBlank() && !it.startsWith("HTTP") } ?: "读取${source.label}歌单失败",
                    )
                },
            )
        }
    }

    fun importStreamedPlaylist(item: StreamedPlaylistItem) {
        val target = _streamedPicker.value.target ?: return
        if (_streamedPicker.value.importing != null) return
        _streamedPicker.value = _streamedPicker.value.copy(importing = item.key, message = null)
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val tracks = when (item.source) {
                        StreamedSource.NETEASE -> app.netease.playlistSongs(item.key.removePrefix("ncm:").toLong())
                            .map { it.toTrack() }
                        StreamedSource.LX -> app.lxPlaylists.find(item.key.removePrefix("lx:"))
                            ?.songs?.filter { it.isMatched }?.map { it.toTrack() }.orEmpty()
                        StreamedSource.SOUNDCLOUD -> {
                            val id = item.key.removePrefix("sc:").toLong()
                            app.soundCloud.playlist(
                                com.olbyine.music.data.ScPlaylist(
                                    id = id,
                                    title = item.name,
                                    user = com.olbyine.music.data.ScUser(0, "", null),
                                    artworkUrl = item.cover,
                                    trackCount = item.count,
                                    album = false,
                                ),
                            ).tracks.map { it.toTrack() }
                        }
                    }
                    library.addStreamedToPlaylist(target, tracks)
                }
            }
            _streamedPicker.value = result.fold(
                onSuccess = { added ->
                    _streamedPicker.value.copy(
                        importing = null,
                        message = if (added > 0) "已加入 $added 首到「${library.playlists.value.firstOrNull { it.id == target }?.name ?: "歌单"}」" else "这些歌曲已经在歌单里了",
                    )
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    _streamedPicker.value.copy(
                        importing = null,
                        message = error.message?.takeIf { it.isNotBlank() && !it.startsWith("HTTP") } ?: "加入歌单失败",
                    )
                },
            )
        }
    }

    fun reorderPlaylists(orderedIds: List<String>) = libraryAction {
        library.reorderPlaylists(orderedIds)
    }

    fun addStreamedTrackToLibraryPlaylist(playlistId: String, track: Track) {
        viewModelScope.launch {
            runCatching { library.addStreamedToPlaylist(playlistId, listOf(track)) }
                .onSuccess { message.value = "已加入音乐库歌单" }
                .onFailure { message.value = "加入歌单失败：${it.message ?: "未知错误"}" }
        }
    }

    fun createLibraryPlaylistWithStreamedTrack(name: String, track: Track) {
        viewModelScope.launch {
            runCatching {
                val playlist = library.createPlaylist(name)
                library.addStreamedToPlaylist(playlist.id, listOf(track))
            }.onSuccess { message.value = "已新建歌单「$name」" }
                .onFailure { message.value = "新建歌单失败：${it.message ?: "未知错误"}" }
        }
    }

    fun addStreamedTracksToLibraryPlaylist(playlistId: String, tracks: List<Track>) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            runCatching { library.addStreamedToPlaylist(playlistId, tracks) }
                .onSuccess { message.value = "已加入音乐库歌单" }
                .onFailure { message.value = "加入歌单失败：${it.message ?: "未知错误"}" }
        }
    }

    fun createLibraryPlaylistWithStreamedTracks(name: String, tracks: List<Track>) {
        if (tracks.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                val playlist = library.createPlaylist(name)
                library.addStreamedToPlaylist(playlist.id, tracks)
            }.onSuccess { message.value = "已新建歌单「$name」" }
                .onFailure { message.value = "新建歌单失败：${it.message ?: "未知错误"}" }
        }
    }

    private fun libraryAction(action: suspend () -> Unit) {
        viewModelScope.launch {
            try { action() }
            catch (error: Throwable) {
                if (error is CancellationException) throw error
                message.value = "歌单操作失败：${error.message ?: "请重试"}"
            }
        }
    }

    private inline fun <reified T : Enum<T>> enumPreference(key: String, default: T): T =
        runCatching { enumValueOf<T>(libraryPreferences.getString(key, null) ?: default.name) }
            .getOrDefault(default)

    fun setLyricPreviewEnabled(value: Boolean) = settingsRepository.setLyricPreviewEnabled(value)
    fun setFullScreenCover(value: Boolean) = settingsRepository.setFullScreenCover(value)
    fun setFullCoverTopFade(value: Float) = settingsRepository.setFullCoverTopFade(value)
    fun setFullCoverBottomFade(value: Float) = settingsRepository.setFullCoverBottomFade(value)

    fun setLyricFontWeight(value: Int) = settingsRepository.setLyricFontWeight(value)

    fun setLiquidGlassEnabled(value: Boolean) = settingsRepository.setLiquidGlassEnabled(value)

    fun setDynamicAccentEnabled(value: Boolean) = settingsRepository.setDynamicAccentEnabled(value)

    fun setUsbBitPerfectEnabled(value: Boolean) = settingsRepository.setUsbBitPerfectEnabled(value)

    fun setPlayerGlassButtons(value: Boolean) = settingsRepository.setPlayerGlassButtons(value)

    fun setGlassPopups(value: Boolean) = settingsRepository.setGlassPopups(value)

    fun setGlassTuning(highlight: Float, blur: Float, opacity: Float, refraction: Float, gyro: Boolean) =
        settingsRepository.setGlassTuning(highlight, blur, opacity, refraction, gyro)

    fun setGlassBlur(value: Float) {
        val current = settingsRepository.settings.value
        settingsRepository.setGlassTuning(current.glassHighlight, value, current.glassOpacity, current.glassRefraction, current.glassGyro)
    }

    fun setCustomBackgroundBlur(value: Float) = settingsRepository.setCustomBackgroundBlur(value)

    fun setCustomBackgroundDim(value: Float) = settingsRepository.setCustomBackgroundDim(value)
    fun setAnimeTheme(value: String) = settingsRepository.setAnimeTheme(value)
    fun setExpressiveBeta(value: Boolean) = settingsRepository.setExpressiveBeta(value)
    fun setPlayerDesign(id: String) = settingsRepository.setPlayerDesign(id)
    fun setThemeDesign(id: String, accent: Long) = settingsRepository.setThemeDesign(id, accent)

    fun setCustomBackgroundOnPlayer(value: Boolean) = settingsRepository.setCustomBackgroundOnPlayer(value)

    fun importCustomBackground(uri: Uri) {
        viewModelScope.launch {
            try {
                val file = withContext(Dispatchers.IO) { copyBackground(uri) }
                val previous = settingsRepository.settings.value.customBackgroundPath
                settingsRepository.setCustomBackground(file.absolutePath)
                if (previous != null && previous != file.absolutePath) {
                    withContext(Dispatchers.IO) { privateBackground(previous)?.delete() }
                }
                message.value = "已设置自定义背景"
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                message.value = "背景导入失败：图片无效或无法读取"
            }
        }
    }

    fun clearCustomBackground() {
        val previous = settingsRepository.settings.value.customBackgroundPath ?: return
        settingsRepository.setCustomBackground(null)
        viewModelScope.launch(Dispatchers.IO) { privateBackground(previous)?.delete() }
    }

    private fun privateBackground(path: String): File? {
        val directory = File(getApplication<Application>().filesDir, "backgrounds").canonicalFile
        return File(path).canonicalFile.takeIf { it.parentFile == directory }
    }

    private fun copyBackground(uri: Uri): File {
        val resolver = getApplication<Application>().contentResolver
        val source = android.graphics.ImageDecoder.createSource(resolver, uri)
        val bitmap = android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height).coerceAtLeast(1)
            val scale = (2160f / longest).coerceAtMost(1f)
            decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val directory = File(getApplication<Application>().filesDir, "backgrounds").apply { mkdirs() }
        val file = File(directory, "bg-${System.currentTimeMillis()}.jpg")
        file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
        return file
    }

    fun setPlayMode(shuffle: Boolean, repeatMode: Int) = playback.setPlayMode(shuffle, repeatMode)

    fun setMotionCover(value: Boolean) = settingsRepository.setMotionCover(value)
    fun setMotionBackground(value: Boolean) = settingsRepository.setMotionBackground(value)
    fun setBeatPulse(value: Boolean) = settingsRepository.setBeatPulse(value)

    fun setLyricBlur(value: Boolean) = settingsRepository.setLyricBlur(value)
    fun setLyricPlayedOpacity(value: Float) = settingsRepository.setLyricPlayedOpacity(value)
    fun setLyricWordByWord(value: Boolean) = settingsRepository.setLyricWordByWord(value)
    fun setLyricTranslation(value: Boolean) = settingsRepository.setLyricTranslation(value)
    fun setLyricRomanization(value: Boolean) = settingsRepository.setLyricRomanization(value)
    fun setLyricSubScale(value: Float) = settingsRepository.setLyricSubScale(value)
    fun setFloatingLyrics(value: Boolean) = settingsRepository.setFloatingLyrics(value)
    fun setLockScreenPlayer(value: Boolean) = settingsRepository.setLockScreenPlayer(value)
    fun setAodPlayer(value: Boolean) = settingsRepository.setAodPlayer(value)
    fun setAodOverSystem(value: Boolean) = settingsRepository.setAodOverSystem(value)
    fun setLockScreenStyle(value: String) = settingsRepository.setLockScreenStyle(value)
    fun setResumeAfterOtherApp(value: Boolean) = settingsRepository.setResumeAfterOtherApp(value)
    fun setFloatingLyricsMode(value: String) = settingsRepository.setFloatingLyricsMode(value)
    fun setFloatingLyricsLocked(value: Boolean) = settingsRepository.setFloatingLyricsLocked(value)
    fun setFloatingLyricsColor(value: Int) = settingsRepository.setFloatingLyricsColor(value)
    fun setWidgetStyle(value: Int) = settingsRepository.setWidgetStyle(value)
    fun setWidgetFps(value: Float) = settingsRepository.setWidgetFps(value)
    fun setLyricDoubleTapSeek(value: Boolean) = settingsRepository.setLyricDoubleTapSeek(value)
    fun setLyricMvStyle(value: String) = settingsRepository.setLyricMvStyle(value)
    fun setShowSourceSwitch(value: Boolean) = settingsRepository.setShowSourceSwitch(value)


    fun setBackgroundStyle(value: String) = settingsRepository.setBackgroundStyle(value)
    fun setLayoutMode(value: String) = settingsRepository.setLayoutMode(value)
    fun setAlbumStyle(value: String) = settingsRepository.setAlbumStyle(value)
    fun setAlbumSort(value: String, descending: Boolean) = settingsRepository.setAlbumSort(value, descending)
    fun setAlbumOrder(keys: List<String>) = settingsRepository.setAlbumOrder(keys)
    fun setUiStyle(value: UiStyle) = settingsRepository.setUiStyle(value)

    val usbDriverState: StateFlow<com.olbyine.music.playback.usb.UsbDriverState> =
        com.olbyine.music.playback.usb.UsbAudioDriver.state

    fun setUsbDirectDriver(value: Boolean) = settingsRepository.setUsbDirectDriver(value)
    fun setImportMinDuration(seconds: Int) = settingsRepository.setImportMinDuration(seconds)
    fun setImportSkipDuplicates(value: Boolean) = settingsRepository.setImportSkipDuplicates(value)
    fun setAutoCompleteMetadata(value: Boolean) = settingsRepository.setAutoCompleteMetadata(value)
    fun setHapticArea(area: Int, enabled: Boolean) = settingsRepository.setHapticArea(area, enabled)
    fun setArtworkBackdrop(value: Boolean) = settingsRepository.setArtworkBackdrop(value)
    fun setPlayerFx(bit: Int, enabled: Boolean) = settingsRepository.setPlayerFx(bit, enabled)
    fun setNotificationLyrics(value: Boolean) = settingsRepository.setNotificationLyrics(value)
    fun setBluetoothLyrics(value: Boolean) = settingsRepository.setBluetoothLyrics(value)
    fun setTransitionMode(value: com.olbyine.music.data.TransitionMode) = settingsRepository.setTransitionMode(value)
    fun setCrossfadeSeconds(value: Float) = settingsRepository.setCrossfadeSeconds(value)
    fun setFloatOutput(value: Boolean) = settingsRepository.setFloatOutput(value)
    fun setEqEnabled(value: Boolean) = settingsRepository.setEqEnabled(value)
    fun setEqPreset(value: String) = settingsRepository.setEqPreset(value)
    fun setEqBand(index: Int, gain: Float) = settingsRepository.setEqBand(index, gain)
    fun setEqPreamp(value: Float) = settingsRepository.setEqPreamp(value)
    fun setBalance(value: Float) = settingsRepository.setBalance(value)
    fun setMonoAudio(value: Boolean) = settingsRepository.setMonoAudio(value)
    fun setUsbBitDepth(value: Int) = settingsRepository.setUsbBitDepth(value)
    fun setUsbDither(value: Boolean) = settingsRepository.setUsbDither(value)
    fun setUsbBufferMs(value: Int) = settingsRepository.setUsbBufferMs(value)
    fun setUsbVolumeMode(value: com.olbyine.music.data.UsbVolumeMode) = settingsRepository.setUsbVolumeMode(value)
    fun setUsbMaxVolume(value: Int) = settingsRepository.setUsbMaxVolume(value)
    fun setNeteaseOnline(value: Boolean) = settingsRepository.setNeteaseOnline(value)
    fun setNeteaseQualityWifi(value: String) = settingsRepository.setNeteaseQualityWifi(value)

    fun setNeteaseQualityMobile(value: String) = settingsRepository.setNeteaseQualityMobile(value)

    fun setPlayerFullscreen(value: String) = settingsRepository.setPlayerFullscreen(value)

    fun setKeepScreenOn(value: Boolean) = settingsRepository.setKeepScreenOn(value)

    fun setMultiAppPlayback(value: Boolean) = settingsRepository.setMultiAppPlayback(value)

    fun setPlayerButton(bit: Int, enabled: Boolean) = settingsRepository.setPlayerButton(bit, enabled)

    fun setStartPage(value: String) = settingsRepository.setStartPage(value)

    fun setStartLibrarySection(value: String) = settingsRepository.setStartLibrarySection(value)

    fun setStartStreamingProvider(value: String) = settingsRepository.setStartStreamingProvider(value)

    fun setNeteaseDownloadQuality(value: String) = settingsRepository.setNeteaseDownloadQuality(value)
    fun setNeteaseDownloadLyrics(value: Boolean) = settingsRepository.setNeteaseDownloadLyrics(value)

    fun setNeteaseDownloadCover(value: Boolean) = settingsRepository.setNeteaseDownloadCover(value)

    fun setDownloadSkipDuplicates(value: Boolean) = settingsRepository.setDownloadSkipDuplicates(value)

    fun setDownloadAskDuplicates(value: Boolean) = settingsRepository.setDownloadAskDuplicates(value)

    fun backupJson(): String = app.backup.exportJson()

    fun summaryOf(json: String): com.olbyine.music.data.BackupSummary? = app.backup.summarize(json)

    fun uploadBackup(server: com.olbyine.music.data.WebDavServer, password: String) {
        if (_backupState.value.busy) return
        _backupState.value = _backupState.value.copy(busy = true, message = null)
        viewModelScope.launch {
            try {
                val url = app.backup.upload(server, password)
                _backupState.value = BackupUiState(
                    busy = false,
                    message = "已备份到 $url",
                    lastBackupAt = System.currentTimeMillis(),
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _backupState.value = _backupState.value.copy(busy = false, message = error.message ?: "备份失败")
            }
        }
    }

    fun restoreBackup(json: String, reload: () -> Unit) {
        if (_backupState.value.busy) return
        _backupState.value = _backupState.value.copy(busy = true, message = null)
        viewModelScope.launch {
            try {
                val summary = app.backup.restore(json)
                _backupState.value = BackupUiState(
                    busy = false,
                    message = "已恢复 ${summary.entries} 项（${summary.keys.size} 组）",
                    lastRestoreAt = System.currentTimeMillis(),
                )
                reload()
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _backupState.value = _backupState.value.copy(busy = false, message = error.message ?: "恢复失败")
            }
        }
    }

    fun restoreBackupFromCloud(server: com.olbyine.music.data.WebDavServer, password: String, reload: () -> Unit) {
        if (_backupState.value.busy) return
        _backupState.value = _backupState.value.copy(busy = true, message = null)
        viewModelScope.launch {
            try {
                val json = app.backup.download(server, password)
                val summary = app.backup.restore(json)
                _backupState.value = BackupUiState(
                    busy = false,
                    message = "已从云端恢复 ${summary.entries} 项（${summary.keys.size} 组）",
                    lastRestoreAt = System.currentTimeMillis(),
                )
                reload()
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _backupState.value = _backupState.value.copy(busy = false, message = error.message ?: "恢复失败")
            }
        }
    }

    fun clearBackupMessage() {
        _backupState.value = _backupState.value.copy(message = null)
    }

    fun reloadSettings() {
        settingsRepository.reload()
    }

    fun deleteDownload(record: com.olbyine.music.data.DownloadRecord, removeFile: Boolean) {
        if (!removeFile) {
            app.downloadRecords.remove(record.songId)
            _downloadRecords.value = app.downloadRecords.all()
            _neteaseDownloads.value = _neteaseDownloads.value - record.songId
            message.value = "已移除「${record.title}」的下载记录"
            return
        }
        viewModelScope.launch {
            val folderGone = withContext(Dispatchers.IO) {
                listOfNotNull(record.audioUri.takeIf(String::isNotBlank), record.lyricsUri, record.coverUri).forEach { uri ->
                    runCatching { app.contentResolver.delete(android.net.Uri.parse(uri), null, null) }
                }
                purgeDownloadFolder(record.folder)
            }
            app.downloadRecords.remove(record.songId)
            _downloadRecords.value = app.downloadRecords.all()
            _neteaseDownloads.value = _neteaseDownloads.value - record.songId
            message.value = if (folderGone) {
                "已删除「${record.title}」及其文件夹"
            } else {
                "已删除文件，但文件夹需要「所有文件访问权限」才能移除，可在设置 → 下载里授权"
            }
        }
    }

    fun clearDownloadRecords(removeFiles: Boolean) {
        val records = app.downloadRecords.all()
        viewModelScope.launch {
            var foldersLeft = 0
            if (removeFiles) {
                withContext(Dispatchers.IO) {
                    records.forEach { record ->
                        listOfNotNull(record.audioUri.takeIf(String::isNotBlank), record.lyricsUri, record.coverUri).forEach { uri ->
                            runCatching { app.contentResolver.delete(android.net.Uri.parse(uri), null, null) }
                        }
                        if (!purgeDownloadFolder(record.folder)) foldersLeft++
                    }
                }
            }
            app.downloadRecords.clear()
            _downloadRecords.value = emptyList()
            _neteaseDownloads.value = emptyMap()
            message.value = when {
                !removeFiles -> "已清空下载记录（文件保留）"
                foldersLeft > 0 -> "已删除 ${records.size} 个文件，$foldersLeft 个空文件夹需要「所有文件访问权限」才能移除"
                else -> "已清空下载记录并删除 ${records.size} 个文件"
            }
        }
    }

    fun refreshDownloadRecords() {
        _downloadRecords.value = app.downloadRecords.all()
    }

    private fun purgeDownloadFolder(folder: String): Boolean {
        if (folder.isBlank()) return true
        val path = if (folder.endsWith("/")) folder else "$folder/"
        val collections = listOf(
            android.provider.MediaStore.Files.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY),
            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
        )
        collections.forEach { collection ->
            runCatching {
                app.contentResolver.delete(
                    collection,
                    "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                    arrayOf(path),
                )
            }
        }
        runCatching {
            val cursor = app.contentResolver.query(
                android.provider.MediaStore.Files.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY),
                arrayOf(android.provider.MediaStore.MediaColumns._ID),
                "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("$path%"),
                null,
            )
            cursor?.use { rows ->
                val ids = ArrayList<Long>()
                while (rows.moveToNext()) ids += rows.getLong(0)
                ids.forEach { id ->
                    runCatching {
                        app.contentResolver.delete(
                            android.provider.MediaStore.Files.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY, id),
                            null,
                            null,
                        )
                    }
                }
            }
        }
        return deleteDirectoryOnDisk(folder)
    }

    private fun deleteDirectoryOnDisk(folder: String): Boolean {
        if (!canManageAllFiles()) return false
        val root = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
        val target = java.io.File(root, folder.removePrefix("Download/").trim('/'))
        if (!target.exists()) return true
        return runCatching { target.deleteRecursively() }.getOrDefault(false)
    }

    fun canManageAllFiles(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return true
        return android.os.Environment.isExternalStorageManager()
    }

    fun hasFolderPermission(): Boolean = canManageAllFiles()

    private val downloadJobs = java.util.concurrent.ConcurrentHashMap<Long, kotlinx.coroutines.Job>()
    private val downloadSongs = java.util.concurrent.ConcurrentHashMap<Long, com.olbyine.music.data.NeteaseSong>()

    fun pauseDownload(songId: Long) {
        downloadJobs.remove(songId)?.cancel()
        _neteaseDownloads.update { map ->
            val current = map[songId] ?: return@update map
            if (current.done || current.failed) return@update map
            map + (songId to current.copy(paused = true))
        }
        val state = _neteaseDownloads.value[songId] ?: return
        app.downloadNotifier.paused(songId, state.title, state.bytes)
        message.value = "已暂停「${state.title}」"
    }

    fun resumeDownload(songId: Long) {
        val state = _neteaseDownloads.value[songId] ?: return
        if (state.done || state.failed || !state.paused) return
        val song = downloadSongs[songId] ?: return
        startNeteaseDownload(song, state.level)
        message.value = "继续下载「${state.title}」"
    }

    fun cancelDownload(songId: Long) {
        val job = downloadJobs.remove(songId)
        downloadSongs.remove(songId)
        val state = _neteaseDownloads.value[songId]
        _neteaseDownloads.update { it - songId }
        app.downloadNotifier.cancel(songId)
        viewModelScope.launch {
            runCatching { job?.cancelAndJoin() }
            app.neteaseDownloader.discard(songId)
        }
        if (state != null) message.value = "已取消「${state.title}」"
    }

    fun pauseAllDownloads() {
        val running = _neteaseDownloads.value.values.filter { !it.done && !it.failed && !it.paused }
        running.forEach { pauseDownload(it.songId) }
        if (running.isNotEmpty()) message.value = "已暂停 ${running.size} 个下载"
    }

    fun resumeAllDownloads() {
        val paused = _neteaseDownloads.value.values.filter { it.paused && !it.done && !it.failed }
        paused.forEach { resumeDownload(it.songId) }
        if (paused.isNotEmpty()) message.value = "继续 ${paused.size} 个下载"
    }

    fun downloadNeteaseSong(song: com.olbyine.music.data.NeteaseSong, level: String) = downloadNeteaseSongs(listOf(song), level)

    private fun isDownloading(songId: Long): Boolean =
        _neteaseDownloads.value[songId]?.let { !it.done && !it.failed && !it.paused } == true

    fun downloadNeteaseSongs(songs: List<com.olbyine.music.data.NeteaseSong>, level: String) {
        val wanted = songs.distinctBy { it.id }.filterNot { isDownloading(it.id) }
        if (wanted.isEmpty()) return
        val settings = settingsRepository.settings.value
        if (!settings.downloadSkipDuplicates && !settings.downloadAskDuplicates) {
            wanted.forEach { startNeteaseDownload(it, level) }
            return
        }
        viewModelScope.launch {
            // 暂停着的是还没下完的，接着下就行，不算重复
            val paused = _neteaseDownloads.value.filterValues { it.paused }.keys
            val existing = app.neteaseDownloader.alreadyDownloaded(wanted.filter { it.id !in paused }, app.downloadRecords.all())
            val (duplicates, fresh) = wanted.partition { it.id in existing }
            fresh.filterNot { isDownloading(it.id) }.forEach { startNeteaseDownload(it, level) }
            if (duplicates.isEmpty()) return@launch
            if (settings.downloadSkipDuplicates) {
                message.value = when {
                    wanted.size == 1 -> "「${duplicates.first().title}」已经下载过，已跳过"
                    fresh.isEmpty() -> "这 ${duplicates.size} 首都已经下载过，已跳过"
                    else -> "已跳过 ${duplicates.size} 首下载过的歌曲，开始下载 ${fresh.size} 首"
                }
                return@launch
            }
            _duplicateDownloads.update { waiting ->
                val asked = waiting.flatMap { it.songs }.mapTo(HashSet()) { it.id }
                val asking = duplicates.filter { it.id !in asked }
                if (asking.isEmpty()) waiting else waiting + DuplicateDownloadPrompt(asking, level)
            }
        }
    }

    fun resolveDuplicateDownload(prompt: DuplicateDownloadPrompt, downloadAgain: Boolean) {
        if (prompt !in _duplicateDownloads.value) return
        _duplicateDownloads.update { it - prompt }
        if (downloadAgain) prompt.songs.filterNot { isDownloading(it.id) }.forEach { startNeteaseDownload(it, prompt.level) }
    }

    private fun startNeteaseDownload(song: com.olbyine.music.data.NeteaseSong, level: String) {
        downloadSongs[song.id] = song
        val settings = settingsRepository.settings.value
        val saveLyrics = settings.neteaseDownloadLyrics
        val saveCover = settings.neteaseDownloadCover
        val existing = _neteaseDownloads.value[song.id]
        val resumeBytes = if (existing?.paused == true) existing.bytes else 0L
        _neteaseDownloads.update {
            it + (song.id to NeteaseDownloadState(
                songId = song.id,
                title = song.title,
                level = level,
                bytes = resumeBytes,
            ))
        }
        app.downloadNotifier.progress(song.id, song.title, resumeBytes, 0L)
        val job = viewModelScope.launch {
            try {
                val info = netease.downloadInfo(song.id, level)
                val lyrics = if (saveLyrics) runCatching { netease.lyrics(song.id) }.getOrNull() else null
                var lastReport = 0L
                val result = app.neteaseDownloader.download(song, info, lyrics, saveLyrics, saveCover) { written, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastReport < 350L && (total <= 0L || written < total)) return@download
                    lastReport = now
                    val fraction = if (total > 0L) (written.toFloat() / total).coerceIn(0f, 1f) else 0f
                    _neteaseDownloads.update { map ->
                        val current = map[song.id] ?: return@update map
                        map + (song.id to current.copy(progress = fraction, bytes = written, totalBytes = total, paused = false))
                    }
                    app.downloadNotifier.progress(song.id, song.title, written, total)
                }
                app.downloadRecords.add(
                    com.olbyine.music.data.DownloadRecord(
                        songId = song.id,
                        title = song.title,
                        artist = song.artist,
                        album = song.album,
                        fileName = result.fileName,
                        folder = result.folder,
                        bytes = result.bytes,
                        level = result.level,
                        audioUri = result.audioUri,
                        lyricsUri = result.lyricsUri,
                        coverUri = result.coverUri,
                        at = System.currentTimeMillis(),
                        tagged = result.tagged,
                        coverEmbedded = result.coverEmbedded,
                    ),
                )
                _downloadRecords.value = app.downloadRecords.all()
                _neteaseDownloads.update { map ->
                    val current = map[song.id] ?: NeteaseDownloadState(song.id, song.title, level)
                    map + (song.id to current.copy(progress = 1f, done = true, fileName = result.fileName, bytes = result.bytes))
                }
                val summary = buildString {
                    append(com.olbyine.music.data.NeteaseClient.qualityBadge(result.level))
                    if (result.tagged) append(" · 已写入标签")
                    if (result.coverEmbedded) append("和封面")
                    if (result.coverUri != null) append(" · 封面已单独保存")
                    if (result.lyricsSaved) append(" · 含歌词")
                }
                app.downloadNotifier.done(song.id, song.title, summary)
                message.value = "已下载「${song.title}」· $summary · ${result.folder}"
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _neteaseDownloads.update { map ->
                    val current = map[song.id] ?: NeteaseDownloadState(song.id, song.title, level)
                    map + (song.id to current.copy(failed = true))
                }
                val reason = error.message ?: "下载失败"
                app.downloadNotifier.failed(song.id, song.title, reason)
                message.value = reason
            } finally {
                downloadJobs.remove(song.id)
            }
        }
        downloadJobs[song.id] = job
    }

    // ==================== 酷狗下载 ====================

    private val kugouDownloadJobs = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Job>()
    private val kugouDownloadSongs = java.util.concurrent.ConcurrentHashMap<String, com.olbyine.music.data.KugouSong>()

    fun pauseKugouDownload(hash: String) {
        kugouDownloadJobs.remove(hash)?.cancel()
        _kugouDownloads.update { map ->
            val current = map[hash] ?: return@update map
            if (current.done || current.failed) map else map + (hash to current.copy(paused = true))
        }
        val state = _kugouDownloads.value[hash] ?: return
        app.downloadNotifier.paused(hash.hashCode().toLong(), state.title, state.bytes)
        message.value = "已暂停「${state.title}」"
    }

    fun resumeKugouDownload(hash: String) {
        val state = _kugouDownloads.value[hash] ?: return
        if (state.done || state.failed || !state.paused) return
        val song = kugouDownloadSongs[hash] ?: return
        startKugouDownload(song, state.level)
        message.value = "继续下载「${state.title}」"
    }

    fun cancelKugouDownload(hash: String) {
        val job = kugouDownloadJobs.remove(hash)
        kugouDownloadSongs.remove(hash)
        val state = _kugouDownloads.value[hash]
        _kugouDownloads.update { it - hash }
        app.downloadNotifier.cancel(hash.hashCode().toLong())
        viewModelScope.launch {
            runCatching { job?.cancelAndJoin() }
            app.neteaseDownloader.discard(hash)
        }
        if (state != null) message.value = "已取消「${state.title}」"
    }

    fun downloadKugouSong(song: com.olbyine.music.data.KugouSong, level: String) {
        if (_kugouDownloads.value[song.hash]?.let { !it.done && !it.failed && !it.paused } == true) return
        startKugouDownload(song, level)
    }

    private fun startKugouDownload(song: com.olbyine.music.data.KugouSong, level: String) {
        val hash = song.hash
        kugouDownloadSongs[hash] = song
        val saveCover = settingsRepository.settings.value.neteaseDownloadCover
        val existing = _kugouDownloads.value[hash]
        val resumeBytes = if (existing?.paused == true) existing.bytes else 0L
        _kugouDownloads.update {
            it + (hash to KugouDownloadState(hash, song.title, level, bytes = resumeBytes))
        }
        val notifyId = hash.hashCode().toLong()
        app.downloadNotifier.progress(notifyId, song.title, resumeBytes, 0L)
        val job = viewModelScope.launch {
            try {
                var lastReport = 0L
                val result = app.kugouDownloader.download(song, level, saveCover) { written, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastReport < 350L && (total <= 0L || written < total)) return@download
                    lastReport = now
                    val fraction = if (total > 0L) (written.toFloat() / total).coerceIn(0f, 1f) else 0f
                    _kugouDownloads.update { map ->
                        val current = map[hash] ?: return@update map
                        map + (hash to current.copy(progress = fraction, bytes = written, totalBytes = total, paused = false))
                    }
                    app.downloadNotifier.progress(notifyId, song.title, written, total)
                }
                app.downloadRecords.add(
                    com.olbyine.music.data.DownloadRecord(
                        songId = notifyId,
                        title = result.fileName.substringBeforeLast('.'),
                        artist = song.artist,
                        album = song.album,
                        fileName = result.fileName,
                        folder = result.folder,
                        bytes = result.bytes,
                        level = level,
                        audioUri = result.audioUri,
                        lyricsUri = result.lyricsUri,
                        coverUri = result.coverUri,
                        at = System.currentTimeMillis(),
                        tagged = result.tagged,
                        coverEmbedded = result.coverEmbedded,
                    ),
                )
                _downloadRecords.value = app.downloadRecords.all()
                _kugouDownloads.update { map ->
                    val current = map[hash] ?: KugouDownloadState(hash, song.title, level)
                    map + (hash to current.copy(progress = 1f, done = true, fileName = result.fileName, bytes = result.bytes))
                }
                app.downloadNotifier.done(notifyId, song.title, "酷狗 · ${com.olbyine.music.data.KugouQuality.labels[level] ?: level}")
                message.value = "已下载「${song.title}」· ${result.folder}"
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugouDownloads.update { map ->
                    val current = map[hash] ?: KugouDownloadState(hash, song.title, level)
                    map + (hash to current.copy(failed = true))
                }
                val reason = error.message ?: "下载失败"
                app.downloadNotifier.failed(notifyId, song.title, reason)
                message.value = reason
            } finally {
                kugouDownloadJobs.remove(hash)
            }
        }
        kugouDownloadJobs[hash] = job
    }

    // ==================== 酷狗评论 ====================

    private var kugouCommentsJob: Job? = null
    private var kugouRepliesJob: Job? = null
    private var kugouSendJob: Job? = null

    fun openKugouComments(song: com.olbyine.music.data.KugouSong) {
        if (song.albumAudioId.isNullOrBlank()) {
            message.value = "这首歌暂时不能评论"
            return
        }
        kugouCommentsJob?.cancel()
        kugouRepliesJob?.cancel()
        kugouSendJob?.cancel()
        _kugouComments.value = KugouCommentUiState(kind = KugouCommentKind.SONG, song = song)
        loadKugouComments(1)
    }

    /** 打开当前歌单详情的歌单评论（目标 id 取 gid：`listCreateGid` → gid → id）。 */
    fun openKugouPlaylistComments() {
        val collection = _kugou.value.collection ?: return
        val id = collection.commentId?.takeIf(String::isNotBlank)
        if (id == null) {
            _kugou.value = _kugou.value.copy(message = "这个歌单暂时不能评论")
            return
        }
        kugouCommentsJob?.cancel()
        kugouRepliesJob?.cancel()
        kugouSendJob?.cancel()
        _kugouComments.value = KugouCommentUiState(
            kind = KugouCommentKind.PLAYLIST,
            playlistId = id,
            playlistTitle = collection.title,
        )
        loadKugouComments(1)
    }

    fun closeKugouComments() {
        kugouCommentsJob?.cancel()
        kugouRepliesJob?.cancel()
        kugouSendJob?.cancel()
        _kugouComments.value = KugouCommentUiState()
    }

    fun loadKugouComments(page: Int) {
        val current = _kugouComments.value
        val playlistTarget = current.kind == KugouCommentKind.PLAYLIST
        val targetId = if (playlistTarget) {
            current.playlistId?.takeIf(String::isNotBlank)
        } else {
            current.song?.albumAudioId?.takeIf(String::isNotBlank)
        } ?: return
        if (current.loading) return
        kugouCommentsJob?.cancel()
        kugouCommentsJob = viewModelScope.launch {
            _kugouComments.value = current.copy(loading = true, error = null, message = null)
            try {
                val list = if (playlistTarget) {
                    app.kugou.playlistComments(targetId, page, 30)
                } else {
                    app.kugou.comments(targetId, page, 30)
                }
                val now = _kugouComments.value
                if (list == null) {
                    _kugouComments.value = now.copy(loading = false, error = "评论加载失败")
                    return@launch
                }
                _kugouComments.value = now.copy(
                    comments = if (page <= 1) {
                        list.comments
                    } else {
                        now.comments + list.comments.filter { item -> now.comments.none { it.id == item.id } }
                    },
                    hotComments = if (page <= 1) list.hotComments else now.hotComments,
                    total = if (page <= 1) list.total else maxOf(now.total, list.total),
                    childrenId = list.childrenId.takeIf { it.isNotBlank() } ?: now.childrenId,
                    page = page,
                    loading = false,
                    error = null,
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugouComments.value = _kugouComments.value.copy(
                    loading = false,
                    error = error.message ?: "评论加载失败",
                )
            }
        }
    }

    /** 楼层接口 special_id：优先评论自带的 `special_child_id`，其次评论区 childrenid / 歌单 id / 歌曲 albumAudioId。 */
    private fun kugouFloorSpecialId(state: KugouCommentUiState, comment: com.olbyine.music.data.KugouComment): String? =
        comment.specialId?.takeIf(String::isNotBlank)
            ?: state.childrenId.takeIf(String::isNotBlank)
            ?: if (state.kind == KugouCommentKind.PLAYLIST) state.playlistId else state.song?.albumAudioId

    /** 打开某条顶层评论的楼层回复页（对齐网易云「查看 N 条回复」）。 */
    fun openKugouCommentThread(comment: com.olbyine.music.data.KugouComment) {
        val cur = _kugouComments.value
        if (comment.id.isBlank()) return
        kugouRepliesJob?.cancel()
        _kugouComments.value = cur.copy(
            thread = comment,
            replies = emptyList(),
            repliesPage = 1,
            repliesLoading = false,
            repliesMore = true,
            replyTarget = null,
            error = null,
        )
        loadKugouReplies(1)
    }

    fun closeKugouCommentThread() {
        kugouRepliesJob?.cancel()
        val cur = _kugouComments.value
        _kugouComments.value = cur.copy(
            thread = null,
            replies = emptyList(),
            repliesPage = 1,
            repliesLoading = false,
            repliesMore = true,
            replyTarget = null,
            error = null,
        )
    }

    fun loadKugouReplies(page: Int) {
        val cur = _kugouComments.value
        val thread = cur.thread ?: return
        if (cur.repliesLoading) return
        val playlist = cur.kind == KugouCommentKind.PLAYLIST
        val specialId = kugouFloorSpecialId(cur, thread)?.takeIf(String::isNotBlank) ?: return
        kugouRepliesJob?.cancel()
        kugouRepliesJob = viewModelScope.launch {
            _kugouComments.value = cur.copy(repliesLoading = true, error = null)
            try {
                val list = app.kugou.floorComments(
                    specialId = specialId,
                    tid = thread.id,
                    mixsongid = if (playlist) null else cur.song?.albumAudioId,
                    resourceType = if (playlist) "playlist" else "song",
                    page = page,
                    pageSize = 50,
                )
                val now = _kugouComments.value
                if (now.thread?.id != thread.id) return@launch
                if (list == null) {
                    _kugouComments.value = now.copy(repliesLoading = false, error = "回复加载失败")
                    return@launch
                }
                val merged = if (page <= 1) {
                    list.comments
                } else {
                    now.replies + list.comments.filter { item -> now.replies.none { it.id == item.id } }
                }
                _kugouComments.value = now.copy(
                    replies = merged,
                    repliesPage = page,
                    repliesLoading = false,
                    repliesMore = list.comments.size >= 50 && (list.total <= 0 || merged.size < list.total),
                    error = null,
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugouComments.value = _kugouComments.value.copy(
                    repliesLoading = false,
                    error = error.message ?: "回复加载失败",
                )
            }
        }
    }

    fun setKugouReplyTarget(comment: com.olbyine.music.data.KugouComment) {
        _kugouComments.value = _kugouComments.value.copy(replyTarget = comment, message = null)
    }

    fun clearKugouReplyTarget() {
        _kugouComments.value = _kugouComments.value.copy(replyTarget = null)
    }

    fun setKugouCommentInput(value: String) {
        _kugouComments.value = _kugouComments.value.copy(input = value, message = null)
    }

    fun sendKugouComment() {
        val current = _kugouComments.value
        if (current.sending) return
        val playlistTarget = current.kind == KugouCommentKind.PLAYLIST
        val content = current.input.trim()
        if (content.isBlank()) {
            _kugouComments.value = current.copy(message = "请输入评论内容")
            return
        }
        if (!_kugou.value.loggedIn || _kugou.value.loginExpired) {
            _kugouComments.value = current.copy(message = "请先登录酷狗音乐")
            return
        }
        val thread = current.thread
        // 楼层回复页里不点具体回复时，默认回复楼主；主列表里点某条评论则是回复该楼
        val replyTarget = current.replyTarget ?: thread
        if (replyTarget == null) {
            val targetId = if (playlistTarget) {
                current.playlistId?.takeIf(String::isNotBlank)
            } else {
                current.song?.albumAudioId?.takeIf(String::isNotBlank)
            } ?: return
            kugouSendJob?.cancel()
            kugouSendJob = viewModelScope.launch {
                _kugouComments.value = _kugouComments.value.copy(sending = true, message = null)
                try {
                    if (playlistTarget) {
                        app.kugou.sendPlaylistComment(targetId, content, current.playlistTitle)
                    } else {
                        app.kugou.sendComment(targetId, content)
                    }
                    _kugouComments.value = _kugouComments.value.copy(sending = false, input = "", message = null)
                    loadKugouComments(1)
                } catch (error: Throwable) {
                    if (error is CancellationException) throw error
                    _kugouComments.value = _kugouComments.value.copy(
                        sending = false,
                        message = error.message ?: "评论发送失败",
                    )
                }
            }
            return
        }
        // 楼层回复（`/comment/floor/send`）：tid 恒为楼层根评论
        val root = thread ?: replyTarget
        val specialId = kugouFloorSpecialId(current, root)?.takeIf(String::isNotBlank) ?: return
        val pid = if (thread != null && replyTarget.id != thread.id) replyTarget.id else null
        val name = if (playlistTarget) current.playlistTitle else current.song?.title
        kugouSendJob?.cancel()
        kugouSendJob = viewModelScope.launch {
            _kugouComments.value = _kugouComments.value.copy(sending = true, message = null)
            try {
                app.kugou.sendFloorReply(
                    specialId = specialId,
                    tid = root.id,
                    content = content,
                    resourceType = if (playlistTarget) "playlist" else "song",
                    pid = pid,
                    mixsongid = if (playlistTarget) null else current.song?.albumAudioId,
                    name = name,
                    replyUserName = replyTarget.nickname,
                    replyContent = com.olbyine.music.data.stripKugouReplyQuote(replyTarget.content),
                )
                val now = _kugouComments.value
                fun bump(item: com.olbyine.music.data.KugouComment) =
                    if (item.id == root.id) item.copy(replyCount = item.replyCount + 1) else item
                _kugouComments.value = now.copy(
                    sending = false,
                    input = "",
                    replyTarget = null,
                    message = null,
                    comments = now.comments.map(::bump),
                    hotComments = now.hotComments.map(::bump),
                    thread = now.thread?.let(::bump),
                )
                if (now.thread != null) {
                    val after = _kugouComments.value
                    _kugouComments.value = after.copy(replies = emptyList(), repliesPage = 1, repliesMore = true, repliesLoading = false)
                    loadKugouReplies(1)
                } else {
                    loadKugouComments(1)
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugouComments.value = _kugouComments.value.copy(
                    sending = false,
                    message = error.message ?: "回复发送失败",
                )
            }
        }
    }

    fun searchKuwo(query: String) {
        _kuwo.value = _kuwo.value.copy(query = query, searching = true, message = null)
        kuwoJob?.cancel()
        if (query.isBlank()) {
            _kuwo.value = _kuwo.value.copy(searching = false, results = emptyList())
            return
        }
        kuwoJob = viewModelScope.launch {
            try {
                val results = app.kuwo.search(query)
                _kuwo.value = _kuwo.value.copy(searching = false, results = results)
                if (results.isEmpty()) _kuwo.value = _kuwo.value.copy(message = "没有找到相关歌曲")
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kuwo.value = _kuwo.value.copy(searching = false, message = error.message ?: "搜索失败")
            }
        }
    }

    fun searchKugou(query: String) {
        _kugou.value = _kugou.value.copy(query = query, searching = true, message = null)
        kugouJob?.cancel()
        searchKugouPlaylistsInternal(query)
        if (query.isBlank()) {
            _kugou.value = _kugou.value.copy(searching = false, results = emptyList())
            return
        }
        kugouJob = viewModelScope.launch {
            try {
                val results = app.kugou.search(query)
                _kugou.value = _kugou.value.copy(searching = false, results = results)
                if (results.isEmpty()) _kugou.value = _kugou.value.copy(message = "没有找到相关歌曲")
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(searching = false, message = error.message ?: "搜索失败")
            }
        }
    }

    fun clearKugouMessage() {
        _kugou.value = _kugou.value.copy(message = null)
    }

    fun playKugou(songs: List<com.olbyine.music.data.KugouSong>, index: Int, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        val playable = songs.filter { it.isPlayable }
        if (playable.isEmpty()) {
            message.value = "没有可播放的歌曲"
            return
        }
        loadKugouFavorites()
        val favorites = _kugou.value.favoriteHashes
        val queue = playable.map { song -> song.toTrack().copy(favorite = song.hash.lowercase() in favorites) }
        onlineTracks.value = onlineTracks.value + queue.associateBy(Track::id)
        val selected = index.coerceIn(0, songs.lastIndex)
        val start = songs.take(selected).count { it.isPlayable }.coerceIn(0, queue.lastIndex)
        if (!shuffle && openPlayerIfCurrent(queue[start])) return
        if (shuffle && !uiState.value.playback.shuffleEnabled) playback.toggleShuffle()
        setPlayOrigin(null)
        playback.playQueue(queue, if (shuffle) queue.indices.random() else start)
        openPlayerForPlayback()
    }

    private fun syncKugouAuth(session: com.olbyine.music.data.KugouSession) {
        val current = _kugou.value
        if (current.loggedIn == session.loggedIn && current.loginExpired == session.expired &&
            current.userid == session.userid && current.nickname == session.nickname &&
            current.avatarUrl == session.avatarUrl && current.vip == session.vip
        ) return
        val accountChanged = current.userid != session.userid
        val wasSignedIn = current.loggedIn && !current.loginExpired
        val nowSignedIn = session.loggedIn && !session.expired
        var next = current.copy(
            loggedIn = session.loggedIn,
            loginExpired = session.expired,
            userid = session.userid,
            nickname = session.nickname,
            avatarUrl = session.avatarUrl,
            vip = session.vip,
        )
        if (!nowSignedIn) {
            // 登出 / 过期：丢弃未上报的播放段，避免用失效凭据补发
            app.kugouListenReporter.discard()
            next = next.copy(
                myPlaylists = emptyList(),
                myPlaylistCovers = emptyMap(),
                mineLoaded = false,
                mineLoading = false,
                daily = emptyList(),
                dailyLoading = false,
                favoriteHashes = emptySet(),
                favoritesLoaded = false,
                favoritesLoading = false,
                categories = emptyList(),
                discoverPlaylists = emptyList(),
                discoverLoaded = false,
                collectedIds = emptySet(),
                totalVer = 0L,
                songPicker = null,
                playlistPicker = null,
                similar = null,
                artistPage = null,
                playlistResults = emptyList(),
                collection = next.collection?.takeIf { !it.fromMine },
                // 签到 / 会员状态属于账号数据，登出或过期后清空
                vipDetail = null,
                signInRecords = emptyList(),
                signInRecordsLoading = false,
                localSignedDays = emptySet(),
                manualSignInRunning = false,
                listenClaimRunning = false,
                adClaimRunning = false,
                signInMessage = null,
            )
            kugouMineJob?.cancel()
            kugouPlaylistCoverJob?.cancel()
            kugouDailyJob?.cancel()
            kugouCategoriesJob?.cancel()
            kugouDiscoverJob?.cancel()
            kugouPlaylistSearchJob?.cancel()
            kugouCollectJob?.cancel()
            kugouFavoritesJob?.cancel()
            kugouMutateJob?.cancel()
            kugouPickerJob?.cancel()
            kugouPlaylistPickerJob?.cancel()
            kugouSimilarJob?.cancel()
            kugouArtistJob?.cancel()
            cancelKugouSignInJobs()
            kugouFavoriteListId = null
            kugouFavoriteFileIds = emptyMap()
        } else if (accountChanged) {
            // 切换账号：清掉上一个账号的歌单 / 推荐 / 收藏，避免串号展示
            // 播放段也属于旧账号，同样丢弃，防止听歌时长记到新账号
            app.kugouListenReporter.discard()
            next = next.copy(
                myPlaylists = emptyList(),
                myPlaylistCovers = emptyMap(),
                mineLoaded = false,
                daily = emptyList(),
                favoriteHashes = emptySet(),
                favoritesLoaded = false,
                categories = emptyList(),
                discoverPlaylists = emptyList(),
                discoverLoaded = false,
                collectedIds = emptySet(),
                totalVer = 0L,
                songPicker = null,
                playlistPicker = null,
                similar = null,
                artistPage = null,
                playlistResults = emptyList(),
                collection = next.collection?.takeIf { !it.fromMine },
                // 切号：清掉上一个账号的签到 / 会员状态，避免串号
                vipDetail = null,
                signInRecords = emptyList(),
                signInRecordsLoading = false,
                localSignedDays = emptySet(),
                manualSignInRunning = false,
                listenClaimRunning = false,
                adClaimRunning = false,
                signInMessage = null,
            )
            kugouMineJob?.cancel()
            kugouPlaylistCoverJob?.cancel()
            kugouDailyJob?.cancel()
            kugouCategoriesJob?.cancel()
            kugouDiscoverJob?.cancel()
            kugouPlaylistSearchJob?.cancel()
            kugouCollectJob?.cancel()
            kugouFavoritesJob?.cancel()
            kugouMutateJob?.cancel()
            kugouPickerJob?.cancel()
            kugouPlaylistPickerJob?.cancel()
            kugouSimilarJob?.cancel()
            kugouArtistJob?.cancel()
            cancelKugouSignInJobs()
            kugouFavoriteListId = null
            kugouFavoriteFileIds = emptyMap()
        }
        // 订阅状态 / 本地打卡兜底按账号从本地缓存恢复，切号后立即得到该账号的正确状态
        next = next.copy(
            collectedIds = app.kugouCollectedStore.collected(session.userid),
            localSignedDays = if (nowSignedIn) app.kugouSignInStore.signedDays(session.userid) else emptySet(),
            autoSignInEnabled = app.kugouSignInStore.autoSignIn,
        )
        _kugou.value = next
        applyKugouFavoritesToOnlineTracks()
        // 登录 / 切号 / 冷启动进入已登录账号：延迟自动签到一次（对齐 MD3Music）
        if (nowSignedIn && (accountChanged || !wasSignedIn)) {
            scheduleKugouAutoSignIn()
        }
    }

    /** 取消所有签到相关任务（登出 / 切号时调用，避免给旧账号补签或继续刷广告领取）。 */
    private fun cancelKugouSignInJobs() {
        kugouAutoSignInJob?.cancel()
        kugouAutoSignInJob = null
        kugouSignInLoadJob?.cancel()
        kugouSignInLoadJob = null
        kugouListenClaimJob?.cancel()
        kugouListenClaimJob = null
        kugouAdClaimJob?.cancel()
        kugouAdClaimJob = null
    }

    fun selectKugouTab(tab: KugouTab) {
        if (_kugou.value.tab == tab) return
        _kugou.value = _kugou.value.copy(tab = tab, message = null)
    }

    fun loadKugouDaily(force: Boolean = false) {
        val current = _kugou.value
        if (!current.loggedIn || current.loginExpired) return
        if (!force && (current.dailyLoading || current.daily.isNotEmpty())) return
        _kugou.value = current.copy(dailyLoading = true, message = null)
        kugouDailyJob?.cancel()
        kugouDailyJob = viewModelScope.launch {
            try {
                val songs = app.kugou.dailyRecommend()
                _kugou.value = _kugou.value.copy(
                    daily = songs,
                    dailyLoading = false,
                    message = if (songs.isEmpty()) "每日推荐暂时没有歌曲" else _kugou.value.message,
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(dailyLoading = false, message = error.message ?: "读取每日推荐失败")
            }
        }
    }

    fun loadKugouRanks(force: Boolean = false) {
        val current = _kugou.value
        if (!force && (current.ranksLoading || current.ranks.isNotEmpty())) return
        _kugou.value = current.copy(ranksLoading = true)
        kugouRanksJob?.cancel()
        kugouRanksJob = viewModelScope.launch {
            try {
                val ranks = app.kugou.rankList()
                _kugou.value = _kugou.value.copy(
                    ranks = ranks,
                    ranksLoading = false,
                    message = if (ranks.isEmpty()) "暂时没有获取到排行榜" else _kugou.value.message,
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(ranksLoading = false, message = error.message ?: "读取排行榜失败")
            }
        }
    }

    /** 歌单分类（广场筛选栏），匿名可用，加载一次即可。 */
    fun loadKugouCategories(force: Boolean = false) {
        val current = _kugou.value
        if (!force && current.categories.isNotEmpty()) return
        _kugou.value = current.copy(discoverLoading = true)
        kugouCategoriesJob?.cancel()
        kugouCategoriesJob = viewModelScope.launch {
            try {
                val tags = app.kugou.playlistTags()
                _kugou.value = _kugou.value.copy(categories = tags, discoverLoading = false)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(discoverLoading = false)
            }
        }
    }

    /** 歌单广场（并入推荐 tab）：category 为空取全部；append=true 触底翻页。 */
    fun loadKugouDiscover(category: String? = null, append: Boolean = false, force: Boolean = false) {
        val current = _kugou.value
        val target = category ?: current.discoverCategory
        // 列表为空时即使 append=true（UI 触底首次触发）也按第一页加载，避免跳过首页
        val effectiveAppend = append && current.discoverPlaylists.isNotEmpty()
        if (effectiveAppend && (current.discoverLoading || current.discoverEnd)) return
        if (!effectiveAppend && !force && current.discoverLoaded && target == current.discoverCategory) return
        val page = if (effectiveAppend) current.discoverPage + 1 else 1
        _kugou.value = current.copy(
            discoverCategory = target,
            discoverLoading = true,
            discoverPlaylists = if (effectiveAppend) current.discoverPlaylists else emptyList(),
            discoverPage = page,
            discoverLoaded = current.discoverLoaded,
            message = null,
        )
        kugouDiscoverJob?.cancel()
        kugouDiscoverJob = viewModelScope.launch {
            try {
                val result = app.kugou.playlistSquare(target.ifBlank { null }, page)
                val now = _kugou.value
                val merged = if (effectiveAppend) {
                    (now.discoverPlaylists + result.items).distinctBy {
                        com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(it)
                    }
                } else result.items
                _kugou.value = now.copy(
                    discoverPlaylists = merged,
                    discoverEnd = result.items.isEmpty() || !result.hasNext,
                    discoverLoading = false,
                    discoverLoaded = true,
                    message = if (!effectiveAppend && merged.isEmpty()) "暂时没有获取到歌单" else now.message,
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(
                    discoverLoading = false,
                    discoverPage = if (effectiveAppend) (_kugou.value.discoverPage - 1).coerceAtLeast(1) else 1,
                    message = error.message ?: "读取歌单广场失败",
                )
            }
        }
    }

    fun selectKugouDiscoverCategory(category: String) {
        if (_kugou.value.discoverCategory == category && _kugou.value.discoverLoaded) return
        loadKugouDiscover(category = category, force = true)
    }

    /** 搜索 tab：歌单结果（与歌曲搜索并行，互不取消）。 */
    private fun searchKugouPlaylistsInternal(query: String) {
        kugouPlaylistSearchJob?.cancel()
        if (query.isBlank()) {
            _kugou.value = _kugou.value.copy(playlistResults = emptyList(), playlistSearching = false)
            return
        }
        _kugou.value = _kugou.value.copy(playlistSearching = true)
        kugouPlaylistSearchJob = viewModelScope.launch {
            try {
                val lists = app.kugou.searchPlaylists(query)
                _kugou.value = _kugou.value.copy(playlistResults = lists, playlistSearching = false)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(playlistResults = emptyList(), playlistSearching = false)
            }
        }
    }

    /** 是否是自己创建的歌单（含「我喜欢」）：按「我的歌单」里的 type=0 判定，不依赖临时构造的 brief。 */
    private fun isOwnKugouPlaylist(key: String): Boolean {
        val state = _kugou.value
        if (state.myPlaylists.any { !it.isCollected && com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(it) == key }) return true
        return state.collection?.let { it.isOwn && it.collectKey == key } == true
    }

    /**
     * 用 `/user/playlist` 校正收藏集合：只有 `type == 1` 的才是收藏，
     * 自建歌单（含「我喜欢」）一律从收藏集合与本地缓存中剔除；保留刚收藏但服务端缓存尚未刷新的本地项。
     */
    private fun reconcileKugouCollectedKeys(
        userid: String?,
        playlists: List<com.olbyine.music.data.KugouPlaylistBrief>,
    ): Set<String> {
        val ownKeys = playlists.asSequence().filter { !it.isCollected }
            .map { com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(it) }.toSet()
        val serverCollected = playlists.asSequence().filter { it.isCollected }
            .map { com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(it) }.toSet()
        val merged = (app.kugouCollectedStore.collected(userid) + serverCollected) - ownKeys
        app.kugouCollectedStore.replaceAll(userid, merged)
        return merged
    }

    /** 订阅 / 取消订阅歌单（乐观更新 + 失败回滚，本地缓存即时写）。 */
    fun toggleKugouCollect(playlist: com.olbyine.music.data.KugouPlaylistBrief) {
        if (!_kugou.value.loggedIn || _kugou.value.loginExpired) {
            _kugou.value = _kugou.value.copy(message = "请先登录酷狗音乐")
            return
        }
        val key = com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(playlist)
        // 自己创建的歌单（含「我喜欢」）不属于收藏，不能走订阅 / 取消收藏
        if (isOwnKugouPlaylist(key)) {
            _kugou.value = _kugou.value.copy(message = "自己创建的歌单不能取消收藏")
            return
        }
        val wasCollected = _kugou.value.collectedIds.contains(key)
        val userid = _kugou.value.userid
        // 即时乐观更新 + 本地缓存
        app.kugouCollectedStore.set(userid, key, !wasCollected)
        _kugou.value = _kugou.value.copy(
            collectedIds = app.kugouCollectedStore.collected(userid),
            collection = _kugou.value.collection?.let { current ->
                if (current.collectKey == key) current.copy(collected = !wasCollected) else current
            },
            message = null,
        )
        kugouCollectJob?.cancel()
        kugouCollectJob = viewModelScope.launch {
            try {
                if (!wasCollected) {
                    app.kugou.subscribePlaylist(playlist)
                    // 订阅成功后把已加载的歌曲搬进新收藏歌单（失败静默，不阻塞收藏成功）
                    val newListId = app.kugou.userPlaylists(page = 1, pageSize = 50)
                        .firstOrNull { com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(it) == key }?.listId
                    val songs = _kugou.value.collection?.songs?.takeIf { it.isNotEmpty() }
                    if (newListId != null && songs != null) app.kugou.addTracksToSubscribed(newListId, songs)
                } else {
                    val listId = _kugou.value.collection?.listId?.takeIf(String::isNotBlank)
                        ?: playlist.listId.takeIf(String::isNotBlank)
                        ?: throw java.io.IOException("找不到要取消收藏的歌单")
                    app.kugou.unsubscribePlaylist(listId)
                }
                // 服务端确认后刷新我的歌单，校正本地缓存
                val freshPage = runCatching { app.kugou.userPlaylistsPage(page = 1, pageSize = 50) }.getOrNull()
                val fresh = freshPage?.playlists.orEmpty()
                if (fresh.isNotEmpty()) {
                    app.kugouCollectedStore.replaceAll(
                        userid,
                        fresh.filter { it.isCollected }.map { com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(it) },
                    )
                    _kugou.value = _kugou.value.copy(
                        collectedIds = app.kugouCollectedStore.collected(userid),
                        myPlaylists = fresh,
                        totalVer = freshPage?.totalVer?.takeIf { it > 0L } ?: _kugou.value.totalVer,
                    )
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                // 回滚乐观更新
                app.kugouCollectedStore.set(userid, key, wasCollected)
                _kugou.value = _kugou.value.copy(
                    collectedIds = app.kugouCollectedStore.collected(userid),
                    collection = _kugou.value.collection?.let { current ->
                        if (current.collectKey == key) current.copy(collected = wasCollected) else current
                    },
                    message = error.message ?: if (wasCollected) "取消收藏失败" else "收藏歌单失败",
                )
            }
        }
    }

    /** 详情页「收藏歌单」按钮：从当前 collection 还原 brief 后走统一订阅逻辑。 */
    fun toggleKugouCollectCurrent() {
        val collection = _kugou.value.collection ?: return
        if (collection.isOwn || collection.isFavorites) return
        val brief = com.olbyine.music.data.KugouPlaylistBrief(
            id = collection.collectKey.orEmpty(),
            name = collection.title,
            coverUrl = collection.coverUrl,
            songCount = _kugou.value.collection?.songs?.size ?: 0,
            globalCollectionId = collection.collectKey,
            listId = collection.listId.orEmpty(),
            creator = collection.creator,
            playCount = collection.playCount,
            listCreateGid = collection.collectKey,
        )
        toggleKugouCollect(brief)
    }

    fun loadKugouMine(force: Boolean = false) {
        val current = _kugou.value
        if (!current.loggedIn || current.loginExpired) return
        loadKugouFavorites(force)
        if (!force && (current.mineLoading || current.mineLoaded)) return
        _kugou.value = current.copy(mineLoading = true, message = null)
        kugouMineJob?.cancel()
        kugouMineJob = viewModelScope.launch {
            try {
                val page = app.kugou.userPlaylistsPage(page = 1, pageSize = 50)
                val playlists = page.playlists
                // 用服务端真实列表校正订阅缓存（本地乐观态在 2 分钟 apicache 窗口内更及时，
                // 这里只补充服务端已确认的项，不删除本地刚收藏但服务端尚未同步的项）
                val merged = reconcileKugouCollectedKeys(_kugou.value.userid, playlists)
                _kugou.value = _kugou.value.copy(
                    myPlaylists = playlists,
                    mineLoading = false,
                    mineLoaded = true,
                    totalVer = if (page.totalVer > 0L) page.totalVer else _kugou.value.totalVer,
                    collectedIds = merged,
                )
                loadKugouPlaylistCoverFallbacks(playlists)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(mineLoading = false, mineLoaded = true, message = error.message ?: "读取我的歌单失败")
            }
        }
    }

    fun refreshKugouProfile() {
        if (!_kugou.value.loggedIn) return
        viewModelScope.launch {
            runCatching { app.kugou.userDetail() }
            val session = app.kugouAuth.state.value
            syncKugouAuth(session)
            if (session.expired) {
                _kugou.value = _kugou.value.copy(message = "酷狗登录已过期，请重新登录")
            }
        }
    }

    // ==================== 酷狗签到 / 会员（移植自 MD3Music） ====================

    /** 调度一次登录后自动签到：延迟 10s 避开首屏请求高峰（对齐 MD3Music 的 kPostLoginSignInDelay）。 */
    private fun scheduleKugouAutoSignIn() {
        kugouAutoSignInJob?.cancel()
        kugouAutoSignInJob = viewModelScope.launch {
            delay(10_000L)
            kugouAutoSignInJob = null
            // 延时期间可能已登出 / 切号：只对仍在登录态执行，避免给已注销账号签到
            val current = _kugou.value
            if (!current.loggedIn || current.loginExpired) return@launch
            autoKugouSignInIfNeeded()
        }
    }

    /** 领取日期：优先服务器时间（失败降级本地时间），格式 yyyy-MM-dd。 */
    private suspend fun kugouReceiveDay(): String {
        val ts = runCatching { app.kugou.serverNow() }.getOrNull()?.takeIf { it > 0L }
            ?: (System.currentTimeMillis() / 1000L)
        return java.time.Instant.ofEpochSecond(ts).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
    }

    /** 本地打卡兜底：签到成功后立刻标记今天并持久化，日历立即打勾且跨重启保留。 */
    private fun markKugouSignedToday() {
        val userid = _kugou.value.userid
        val day = java.time.LocalDate.now().toString()
        app.kugouSignInStore.markSigned(userid, day)
        _kugou.value = _kugou.value.copy(localSignedDays = _kugou.value.localSignedDays + day)
    }

    /**
     * 自动签到（含概念版双签到）：登录后自动调用，若今天已签到则跳过；
     * 受「每日自动签到」开关控制，失败静默不打扰用户（对齐 MD3Music autoReceiveVipIfNeeded）。
     */
    private suspend fun autoKugouSignInIfNeeded() {
        if (!_kugou.value.loggedIn || _kugou.value.loginExpired) return
        if (!app.kugouSignInStore.autoSignIn) return
        try {
            val receiveDay = kugouReceiveDay()
            // 1. 领取畅听 VIP
            val claim = runCatching { app.kugou.claimDayVip(receiveDay) }.getOrNull() ?: return
            val claimCode = claim.longOrNull("error_code")
            val claimOk = claim.longOrNull("status") == 1L || claimCode == 0L
            // 131001 = 今日已领取，也视为成功
            if (!claimOk && claimCode != 131001L) return
            // 2. 升级概念版 VIP（今日已升级过时返回 297002 等包装体，视为已成立）
            runCatching { app.kugou.upgradeDayVip() }
            // 走到这里说明本次签到在业务上成立（含今日已领取/已升级）：标记今日已签并刷新资料与打卡记录
            markKugouSignedToday()
            runCatching { app.kugou.userDetail() }
            refreshKugouSignInData()
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
        }
    }

    /** 刷新签到月记录与会员到期信息（失败保留旧值）。 */
    private suspend fun refreshKugouSignInData() {
        val month = java.time.YearMonth.now().toString()
        val records = runCatching { app.kugou.monthVipRecord(month) }.getOrNull()
            ?.let { com.olbyine.music.data.KugouVipDayRecord.parseList(it) }
        val detail = runCatching { app.kugou.vipDetail() }.getOrNull()
        if (!_kugou.value.loggedIn || _kugou.value.loginExpired) return
        _kugou.value = _kugou.value.copy(
            signInRecords = records ?: _kugou.value.signInRecords,
            vipDetail = detail ?: _kugou.value.vipDetail,
        )
    }

    /** 打开签到日历 / 刷新：拉取当月签到记录与会员到期信息。 */
    fun loadKugouSignIn() {
        val current = _kugou.value
        if (!current.loggedIn || current.loginExpired) return
        if (current.signInRecordsLoading) return
        _kugou.value = current.copy(signInRecordsLoading = true)
        kugouSignInLoadJob?.cancel()
        kugouSignInLoadJob = viewModelScope.launch {
            try {
                refreshKugouSignInData()
                _kugou.value = _kugou.value.copy(signInRecordsLoading = false)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(signInRecordsLoading = false, signInMessage = "读取签到记录失败，请稍后重试")
            }
        }
    }

    /** 开关「每日自动签到」：开启后若已登录会立刻补一次调度。 */
    fun setKugouAutoSignIn(enabled: Boolean) {
        app.kugouSignInStore.autoSignIn = enabled
        _kugou.value = _kugou.value.copy(
            autoSignInEnabled = enabled,
            signInMessage = if (enabled) "已开启每日自动签到" else "已关闭每日自动签到",
        )
        if (enabled) {
            val current = _kugou.value
            if (current.loggedIn && !current.loginExpired) scheduleKugouAutoSignIn()
        } else {
            kugouAutoSignInJob?.cancel()
            kugouAutoSignInJob = null
        }
    }

    private data class KugouSignInResult(val ok: Boolean, val message: String)

    /** 手动签到：不依赖自动签到开关与本地已签拦截，始终请求；结果写入 signInMessage。 */
    fun manualKugouSignIn() {
        val current = _kugou.value
        if (current.manualSignInRunning) return
        if (!current.loggedIn || current.loginExpired) {
            _kugou.value = current.copy(signInMessage = "请先登录酷狗音乐")
            return
        }
        _kugou.value = current.copy(manualSignInRunning = true, signInMessage = null)
        viewModelScope.launch {
            try {
                val receiveDay = kugouReceiveDay()
                val result = kugouSignInOnce(receiveDay)
                if (result.ok) {
                    markKugouSignedToday()
                    runCatching { app.kugou.userDetail() }
                    refreshKugouSignInData()
                }
                _kugou.value = _kugou.value.copy(manualSignInRunning = false, signInMessage = result.message)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(manualSignInRunning = false, signInMessage = "签到失败，请稍后重试")
            }
        }
    }

    /**
     * 单次签到流程：领取畅听 VIP（claim）→ 升级概念版（upgrade）。
     * 只有两步都明确成功（或返回「今日已领取 / 已升级」）才算签到成功（对齐 MD3Music `_signInOnce`）。
     */
    private suspend fun kugouSignInOnce(receiveDay: String): KugouSignInResult {
        // 1. 领取畅听 VIP（基础签到）
        val claim = app.kugou.claimDayVip(receiveDay)
            ?: return KugouSignInResult(false, "签到请求无响应，请稍后重试")
        val claimStatus = claim.longOrNull("status")
        val claimCode = claim.longOrNull("error_code")
        val claimMsg = claim.optString("error_msg").ifBlank { claim.optString("msg") }
        val claimSsaCode = claim.optString("ssaCode").ifBlank { claim.optString("eventid") }
        val claimOk = claimStatus == 1L || claimCode == 0L
        val claimAlreadyDone = claimCode == 131001L
        if (!claimOk && !claimAlreadyDone) {
            if (claimCode == 20028L && claimSsaCode.isNotBlank()) {
                return KugouSignInResult(false, "签到需要安全验证，请稍后重试")
            }
            return KugouSignInResult(false, kugouSignInErrorMessage(claimMsg, claimCode))
        }
        // 2. 升级为概念版（完整）会员 —— 概念版双签到第二步，失败不能静默吞掉
        val upgrade = runCatching { app.kugou.upgradeDayVip() }.getOrNull()
        val upgradeStatus = upgrade?.longOrNull("status")
        val upgradeCode = upgrade?.longOrNull("error_code")
        val upgradeMsg = upgrade?.optString("error_msg")?.takeIf(String::isNotBlank)
            ?: upgrade?.optString("msg").orEmpty()
        val upgradeSsaCode = upgrade?.optString("ssaCode").orEmpty().ifBlank { upgrade?.optString("eventid").orEmpty() }
        // 已升级过（20030 / 131001 / 297002，或提示包含「已升级 / 已领取 / 已签到」等）视为本次签到仍成功
        val upgradeAlreadyDone = upgradeCode == 20030L || upgradeCode == 131001L || upgradeCode == 297002L ||
            kugouSignInDoneHint(upgradeMsg)
        val upgradeOk = upgrade != null && (upgradeStatus == 1L || upgradeCode == 0L || upgradeAlreadyDone)
        if (!upgradeOk) {
            if (upgradeCode == 20028L && upgradeSsaCode.isNotBlank()) {
                return KugouSignInResult(false, "畅听VIP已领取，签到需要安全验证，请稍后重试")
            }
            val tail = if (kugouContainsChinese(upgradeMsg)) upgradeMsg else kugouMapYouthVipError(upgradeCode)
            return KugouSignInResult(false, "畅听VIP已领取，但升级概念版失败：$tail")
        }
        return KugouSignInResult(true, "签到成功（概念版会员）")
    }

    private fun kugouSignInDoneHint(message: String?): Boolean {
        val msg = message.orEmpty()
        return msg.contains("已升级") || msg.contains("已领取") || msg.contains("已签到") ||
            msg.contains("升级过") || msg.contains("已领取过") || msg.contains("已是") ||
            msg.lowercase().contains("already")
    }

    private fun kugouContainsChinese(text: String?): Boolean =
        text?.any { it in '\u4e00'..'\u9fa5' } == true

    /** 优先返回服务端中文提示；无中文时用错误码映射兜底。 */
    private fun kugouSignInErrorMessage(rawMessage: String?, code: Long?): String {
        val trimmed = rawMessage?.trim().orEmpty()
        return if (kugouContainsChinese(trimmed)) trimmed else kugouMapYouthVipError(code)
    }

    private fun kugouMapYouthVipError(code: Long?): String = when (code) {
        20006L -> "签名错误，请重新登录后重试"
        20010L -> "参数错误（领取日期格式有误）"
        20018L -> "登录已过期，请重新登录"
        20028L -> "酷狗拒绝领取：账号可能不符合资格，或该功能已停用"
        20030L -> "已升级过概念版，无需重复领取"
        20033L -> "今日已签到，无需重复领取"
        20034L -> "领取失败：领取次数已达上限"
        131001L -> "今日已签到，无需重复领取"
        else -> "签到失败，请稍后重试（错误码：${code ?: "未知"}）"
    }

    private fun kugouMapListenAdError(code: Long?): String = when (code) {
        130012L -> "今日已领取"
        30002L -> "今日广告次数已用光"
        20006L -> "签名错误，请重新登录后重试"
        20010L -> "参数错误"
        20018L -> "登录已过期，请重新登录"
        20028L -> "酷狗拒绝领取：账号可能不符合资格，或该功能已停用"
        else -> "领取失败，请稍后重试（错误码：${code ?: "未知"}）"
    }

    /** 听歌上报领取 VIP（`/youth/listen/song`）；130012 今日已领取视为成功。 */
    fun kugouListenSongClaim() {
        val current = _kugou.value
        if (current.listenClaimRunning) return
        if (!current.loggedIn || current.loginExpired) {
            _kugou.value = current.copy(signInMessage = "请先登录酷狗音乐")
            return
        }
        _kugou.value = current.copy(listenClaimRunning = true, signInMessage = null)
        kugouListenClaimJob?.cancel()
        kugouListenClaimJob = viewModelScope.launch {
            try {
                val resp = app.kugou.listenSongClaim()
                val message = when {
                    resp == null -> "请求无响应，请稍后重试"
                    resp.longOrNull("status") == 1L -> "听歌领取成功"
                    resp.longOrNull("error_code") == 130012L -> "今日已领取"
                    else -> kugouMapListenAdError(resp.longOrNull("error_code"))
                }
                _kugou.value = _kugou.value.copy(listenClaimRunning = false, signInMessage = message)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(listenClaimRunning = false, signInMessage = "领取失败，请稍后重试")
            }
        }
    }

    /**
     * 广告播放上报领取 VIP（`/youth/vip`）：最多 8 次，成功且非最后一次间隔 30s；
     * `error_code=30002`（次数已用光）提前正常停止（对齐 MD3Music / kgcheckin）。
     */
    fun kugouClaimAdVip() {
        val current = _kugou.value
        if (current.adClaimRunning) return
        if (!current.loggedIn || current.loginExpired) {
            _kugou.value = current.copy(signInMessage = "请先登录酷狗音乐")
            return
        }
        _kugou.value = current.copy(adClaimRunning = true, signInMessage = null)
        kugouAdClaimJob?.cancel()
        kugouAdClaimJob = viewModelScope.launch {
            var success = 0
            try {
                for (i in 1..8) {
                    val resp = app.kugou.claimAdVip()
                    val status = resp?.longOrNull("status")
                    val code = resp?.longOrNull("error_code")
                    if (status == 1L) {
                        success++
                        if (i != 8) delay(30_000L)
                    } else if (code == 30002L) {
                        val message = if (success > 0) "广告领取 $success/8 次，今日次数已用光" else "今日广告次数已用光"
                        _kugou.value = _kugou.value.copy(adClaimRunning = false, signInMessage = message)
                        return@launch
                    } else {
                        val prefix = if (success > 0) "领取 $success/8 次后失败：" else "领取失败："
                        _kugou.value = _kugou.value.copy(adClaimRunning = false, signInMessage = prefix + kugouMapListenAdError(code))
                        return@launch
                    }
                }
                _kugou.value = _kugou.value.copy(adClaimRunning = false, signInMessage = "广告领取 $success/8 次")
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                val message = if (success > 0) "领取 $success/8 次后中断，请稍后重试" else "领取失败，请稍后重试"
                _kugou.value = _kugou.value.copy(adClaimRunning = false, signInMessage = message)
            }
        }
    }

    fun openKugouPlaylist(playlist: com.olbyine.music.data.KugouPlaylistBrief) {
        val key = com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(playlist)
        val canManage = playlist.type == 0 && !playlist.isFavorites && playlist.listId.isNotBlank()
        _kugou.value = _kugou.value.copy(
            collection = KugouCollection(
                title = playlist.name,
                subtitle = if (playlist.songCount > 0) "${playlist.songCount} 首" else null,
                coverUrl = playlist.coverUrl ?: _kugou.value.myPlaylistCovers[key],
                loading = true,
                fromMine = true,
                isFavorites = playlist.isFavorites,
                creator = playlist.creator,
                playCount = playlist.playCount,
                collected = !canManage && !playlist.isFavorites && _kugou.value.collectedIds.contains(key),
                collectKey = key,
                listId = playlist.listId.ifBlank { null },
                isOwn = canManage,
                listVer = playlist.listVer,
                commentId = playlist.listCreateGid?.takeIf(String::isNotBlank)
                    ?: playlist.globalCollectionId?.takeIf(String::isNotBlank)
                    ?: playlist.id.takeIf(String::isNotBlank),
                totalCount = playlist.songCount,
                intro = playlist.description,
            ),
            similar = null,
            message = null,
        )
        kugouSimilarJob?.cancel()
        kugouCollectionJob?.cancel()
        kugouCollectionJob = viewModelScope.launch {
            try {
                val songs = app.kugou.playlistSongs(playlist)
                val current = _kugou.value.collection ?: return@launch
                // 封面兜底：歌单自身封面缺失时用第一首歌的封面（与网易云 NeteasePlaylistPage 同口径）
                val cover = current.coverUrl ?: songs.firstOrNull()?.coverUrl
                _kugou.value = _kugou.value.copy(
                    collection = current.copy(
                        songs = songs,
                        loading = false,
                        subtitle = "${songs.size} 首",
                        coverUrl = cover,
                    ),
                    message = if (songs.isEmpty()) "这个歌单里没有可播放的歌曲" else null,
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                val current = _kugou.value.collection ?: return@launch
                _kugou.value = _kugou.value.copy(
                    collection = current.copy(loading = false),
                    message = error.message ?: "读取歌单失败",
                )
            }
        }
    }

    fun openKugouRank(rank: com.olbyine.music.data.KugouRank) {
        _kugou.value = _kugou.value.copy(
            collection = KugouCollection(
                title = rank.name,
                subtitle = if (rank.songCount > 0) "${rank.songCount} 首" else null,
                coverUrl = rank.coverUrl,
                loading = true,
            ),
            similar = null,
            message = null,
        )
        kugouSimilarJob?.cancel()
        kugouCollectionJob?.cancel()
        kugouCollectionJob = viewModelScope.launch {
            try {
                val songs = app.kugou.rankSongs(rank.id)
                val current = _kugou.value.collection ?: return@launch
                val cover = current.coverUrl ?: songs.firstOrNull()?.coverUrl
                _kugou.value = _kugou.value.copy(
                    collection = current.copy(songs = songs, loading = false, subtitle = "${songs.size} 首", coverUrl = cover),
                    message = if (songs.isEmpty()) "这个榜单暂时没有歌曲" else null,
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                val current = _kugou.value.collection ?: return@launch
                _kugou.value = _kugou.value.copy(
                    collection = current.copy(loading = false),
                    message = error.message ?: "读取榜单失败",
                )
            }
        }
    }

    fun closeKugouCollection() {
        kugouCollectionJob?.cancel()
        kugouSimilarJob?.cancel()
        _kugou.value = _kugou.value.copy(collection = null, similar = null)
    }

    // ==================== 酷狗歌单「相似歌单」 ====================

    /**
     * 打开当前歌单详情的「相似歌单」弹层并加载 `/playlist/similar`。
     * 歌单 id 与歌单评论同口径（gid：`listCreateGid` → `globalCollectionId` → `id`）。
     */
    fun openKugouSimilarPlaylists() {
        val collection = _kugou.value.collection ?: return
        if (collection.isFavorites) {
            _kugou.value = _kugou.value.copy(message = "我喜欢歌单暂时没有相似推荐")
            return
        }
        val gid = collection.commentId?.takeIf(String::isNotBlank)
        if (gid == null) {
            _kugou.value = _kugou.value.copy(message = "这个歌单暂时没有相似推荐")
            return
        }
        val existing = _kugou.value.similar
        if (existing != null && existing.sourceId == gid && existing.loaded && existing.error == null) return
        _kugou.value = _kugou.value.copy(
            similar = KugouSimilarState(sourceId = gid, sourceTitle = collection.title, loading = true),
            message = null,
        )
        loadKugouSimilar(gid)
    }

    /** 相似歌单弹层加载失败后的重试。 */
    fun reloadKugouSimilarPlaylists() {
        val current = _kugou.value.similar ?: return
        if (current.loading) return
        _kugou.value = _kugou.value.copy(
            similar = current.copy(loading = true, loaded = false, error = null),
        )
        loadKugouSimilar(current.sourceId)
    }

    fun closeKugouSimilarPlaylists() {
        kugouSimilarJob?.cancel()
        _kugou.value = _kugou.value.copy(similar = null)
    }

    private fun loadKugouSimilar(gid: String) {
        kugouSimilarJob?.cancel()
        kugouSimilarJob = viewModelScope.launch {
            try {
                val lists = app.kugou.similarPlaylists(gid)
                val now = _kugou.value.similar
                if (now == null || now.sourceId != gid) return@launch
                _kugou.value = _kugou.value.copy(
                    similar = now.copy(items = lists, loading = false, loaded = true, error = null),
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                val now = _kugou.value.similar
                if (now == null || now.sourceId != gid) return@launch
                _kugou.value = _kugou.value.copy(
                    similar = now.copy(loading = false, loaded = true, error = error.message ?: "相似歌单加载失败"),
                )
            }
        }
    }

    // ==================== 酷狗歌单管理 / 歌单内歌曲管理 ====================

    private fun requireKugouLogin(): Boolean {
        val state = _kugou.value
        if (!state.loggedIn || state.loginExpired) {
            _kugou.value = state.copy(message = "请先登录酷狗音乐")
            return false
        }
        return true
    }

    /** 重新拉取「我的歌单」并用服务端结果校正本地状态（含 list `total_ver` 乐观锁）。 */
    private suspend fun refreshKugouPlaylists(): List<com.olbyine.music.data.KugouPlaylistBrief> {
        val page = app.kugou.userPlaylistsPage(page = 1, pageSize = 50)
        val now = _kugou.value
        val merged = reconcileKugouCollectedKeys(now.userid, page.playlists)
        _kugou.value = now.copy(
            myPlaylists = page.playlists,
            mineLoading = false,
            mineLoaded = true,
            totalVer = if (page.totalVer > 0L) page.totalVer else now.totalVer,
            collectedIds = merged,
        )
        loadKugouPlaylistCoverFallbacks(page.playlists)
        return page.playlists
    }

    /**
     * 「我的歌单」封面兜底：`/user/playlist` 对自建歌单一律不给封面，
     * 这里对有歌曲但缺封面的歌单拉取第一首歌的封面，结果写入 `myPlaylistCovers`。
     * 并发上限 4，单个歌单失败静默跳过；登出 / 切号会取消本任务并清空缓存。
     */
    private fun loadKugouPlaylistCoverFallbacks(playlists: List<com.olbyine.music.data.KugouPlaylistBrief>) {
        val now = _kugou.value
        if (!now.loggedIn || now.loginExpired) return
        val startUser = now.userid
        val pending = playlists.filter { playlist ->
            playlist.coverUrl.isNullOrBlank() && playlist.songCount > 0 &&
                now.myPlaylistCovers[com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(playlist)] == null
        }
        if (pending.isEmpty()) return
        kugouPlaylistCoverJob?.cancel()
        kugouPlaylistCoverJob = viewModelScope.launch {
            val semaphore = kotlinx.coroutines.sync.Semaphore(4)
            coroutineScope {
                pending.forEach { playlist ->
                    val key = com.olbyine.music.data.KugouCollectedPlaylistStore.keyOf(playlist)
                    launch {
                        semaphore.withPermit {
                            val cover = try {
                                app.kugou.playlistSongs(playlist, page = 1, pageSize = 1)
                                    .firstOrNull()?.coverUrl?.takeIf { it.isNotBlank() }
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Throwable) {
                                null
                            } ?: return@withPermit
                            val cur = _kugou.value
                            if (cur.userid != startUser || !cur.loggedIn || cur.loginExpired) return@withPermit
                            _kugou.value = cur.copy(myPlaylistCovers = cur.myPlaylistCovers + (key to cover))
                        }
                    }
                }
            }
        }
    }

    private suspend fun ensureKugouTotalVer(): Long {
        if (_kugou.value.totalVer > 0L) return _kugou.value.totalVer
        refreshKugouPlaylists()
        return _kugou.value.totalVer
    }

    /** 歌单写操作统一入口：校验登录、串行取消上一次写任务、成功/失败都回写提示。 */
    private fun launchKugouMutate(successMessage: String, block: suspend () -> Unit) {
        if (!requireKugouLogin()) return
        kugouMutateJob?.cancel()
        kugouMutateJob = viewModelScope.launch {
            try {
                block()
                _kugou.value = _kugou.value.copy(message = successMessage)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(message = error.message ?: "操作失败，请稍后重试")
            }
        }
    }

    /** 新建自建歌单（`/playlist/add` type=0），成功后刷新我的歌单。 */
    fun createKugouPlaylist(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) {
            _kugou.value = _kugou.value.copy(message = "请输入歌单名称")
            return
        }
        launchKugouMutate("已创建歌单「$trimmed」") {
            app.kugou.createPlaylist(trimmed)
            runCatching { refreshKugouPlaylists() }
        }
    }

    /** 修改自建歌单的名称 / 简介（`/playlist/update`，带列表级 total_ver 乐观锁）。 */
    fun updateKugouPlaylistInfo(listId: String, name: String, intro: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) {
            _kugou.value = _kugou.value.copy(message = "请输入歌单名称")
            return
        }
        launchKugouMutate("歌单信息已保存") {
            val existing = _kugou.value.myPlaylists.firstOrNull { it.listId == listId }
            val totalVer = ensureKugouTotalVer()
            val newVer = app.kugou.updatePlaylist(
                listId = listId,
                totalVer = totalVer,
                name = trimmed,
                intro = intro.trim(),
                sort = existing?.sortId ?: 0,
                type = 0,
                isPrivate = existing?.isPri,
            )
            if (newVer != null) _kugou.value = _kugou.value.copy(totalVer = newVer)
            val fresh = runCatching { refreshKugouPlaylists() }.getOrNull()
            val ver = fresh?.firstOrNull { it.listId == listId }?.listVer
            val introText = intro.trim().takeIf(String::isNotBlank)
            _kugou.value = _kugou.value.copy(
                collection = _kugou.value.collection?.let { c ->
                    if (c.listId == listId) {
                        c.copy(title = trimmed, intro = introText, listVer = ver ?: c.listVer)
                    } else {
                        c
                    }
                },
            )
        }
    }

    /** 删除自建歌单（`/playlist/del` type=1），若正在看该歌单则同时关闭详情。 */
    fun deleteKugouPlaylist(listId: String) {
        launchKugouMutate("歌单已删除") {
            app.kugou.deletePlaylist(listId, type = 1)
            val cur = _kugou.value
            _kugou.value = cur.copy(
                myPlaylists = cur.myPlaylists.filterNot { it.listId == listId },
                collection = cur.collection?.takeIf { it.listId != listId },
            )
            runCatching { refreshKugouPlaylists() }
        }
    }

    /** 「我的歌单」自建分组排序（`/playlist/sort`，data 形如 `listid|0|sort,...`）。 */
    fun reorderKugouPlaylists(ordered: List<com.olbyine.music.data.KugouPlaylistBrief>) {
        val data = com.olbyine.music.data.buildKugouPlaylistSortData(ordered, 0)
        if (data.isBlank()) return
        launchKugouMutate("歌单顺序已保存") {
            val totalVer = ensureKugouTotalVer()
            val newVer = app.kugou.sortPlaylists(data, totalVer)
            if (newVer != null) _kugou.value = _kugou.value.copy(totalVer = newVer)
            runCatching { refreshKugouPlaylists() }
        }
    }

    /** 打开当前自建歌单的「添加歌曲」选择器。 */
    fun openKugouSongPicker() {
        if (!requireKugouLogin()) return
        val collection = _kugou.value.collection ?: return
        val listId = collection.listId?.takeIf(String::isNotBlank)
        if (!collection.isOwn || listId == null) {
            _kugou.value = _kugou.value.copy(message = "只有自建歌单可以添加歌曲")
            return
        }
        _kugou.value = _kugou.value.copy(songPicker = KugouSongPickerState(playlistId = listId, playlistName = collection.title))
    }

    fun closeKugouSongPicker() {
        kugouPickerJob?.cancel()
        _kugou.value = _kugou.value.copy(songPicker = null)
    }

    fun setKugouSongPickerQuery(value: String) {
        val picker = _kugou.value.songPicker ?: return
        _kugou.value = _kugou.value.copy(
            songPicker = picker.copy(
                query = value,
                message = null,
                results = if (value.isBlank()) emptyList() else picker.results,
                searching = value.isNotBlank() && picker.searching,
            ),
        )
        kugouPickerJob?.cancel()
        if (value.isBlank()) return
        kugouPickerJob = viewModelScope.launch {
            delay(250)
            val now = _kugou.value.songPicker ?: return@launch
            if (now.query != value) return@launch
            _kugou.value = _kugou.value.copy(songPicker = now.copy(searching = true, message = null))
            try {
                val results = app.kugou.search(value)
                val cur = _kugou.value.songPicker ?: return@launch
                if (cur.query != value) return@launch
                _kugou.value = _kugou.value.copy(
                    songPicker = cur.copy(
                        results = results,
                        searching = false,
                        message = if (results.isEmpty()) "没有找到相关歌曲" else null,
                    ),
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                val cur = _kugou.value.songPicker ?: return@launch
                _kugou.value = _kugou.value.copy(songPicker = cur.copy(searching = false, message = error.message ?: "搜索失败"))
            }
        }
    }

    /** 选择器里点一首歌：`/playlist/tracks/add` 加入当前自建歌单，并同步详情列表。 */
    fun addKugouSongFromPicker(song: com.olbyine.music.data.KugouSong) {
        val picker = _kugou.value.songPicker ?: return
        if (picker.adding) return
        val hash = song.hash.lowercase()
        if (hash in picker.addedHashes) return
        _kugou.value = _kugou.value.copy(songPicker = picker.copy(adding = true, message = null))
        viewModelScope.launch {
            try {
                app.kugou.addSongsToPlaylist(picker.playlistId, listOf(song))
                val cur = _kugou.value
                val p = cur.songPicker
                if (p != null && p.playlistId == picker.playlistId) {
                    _kugou.value = cur.copy(
                        songPicker = p.copy(adding = false, addedHashes = p.addedHashes + hash, message = "已添加「${song.title}」"),
                    )
                }
                val collection = _kugou.value.collection
                if (collection != null && collection.listId == picker.playlistId) {
                    val already = collection.songs.any { it.hash.equals(song.hash, ignoreCase = true) }
                    val songs = if (already) collection.songs else collection.songs + song
                    _kugou.value = _kugou.value.copy(
                        collection = collection.copy(
                            songs = songs,
                            subtitle = "${songs.size} 首",
                            totalCount = if (already) collection.totalCount else collection.totalCount + 1,
                        ),
                        // 清掉「这个歌单里没有可播放的歌曲」之类的旧提示
                        message = null,
                    )
                }
                // 加歌会改变该歌单 list_ver，刷新后回写，避免随后保存歌曲顺序被旧版本拒绝
                val fresh = runCatching { refreshKugouPlaylists() }.getOrNull()
                val ver = fresh?.firstOrNull { it.listId == picker.playlistId }?.listVer
                if (ver != null) {
                    _kugou.value = _kugou.value.copy(
                        collection = _kugou.value.collection?.let { c -> if (c.listId == picker.playlistId) c.copy(listVer = ver) else c },
                    )
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                val cur = _kugou.value
                _kugou.value = cur.copy(songPicker = cur.songPicker?.copy(adding = false, message = error.message ?: "添加歌曲失败"))
            }
        }
    }

    // ==================== 酷狗歌手详情 ====================

    /** 从播放页歌手名打开酷狗歌手页：优先用 URI 里的 artistId，缺失时按名字搜索。 */
    fun openKugouArtist(name: String, artistId: String? = null) {
        val cleanName = name.trim().split(Regex("[、,，/]")).first().trim()
        if (cleanName.isBlank()) return
        kugouArtistJob?.cancel()
        _kugou.value = _kugou.value.copy(
            artistPage = KugouArtistUiState(name = cleanName, artistId = artistId, loading = true),
        )
        kugouArtistJob = viewModelScope.launch {
            try {
                val id = artistId ?: app.kugou.searchArtists(cleanName).firstOrNull()?.id
                if (id.isNullOrBlank()) {
                    _kugou.value = _kugou.value.copy(
                        artistPage = KugouArtistUiState(name = cleanName, loading = false, error = "没有在酷狗找到「$cleanName」"),
                    )
                    return@launch
                }
                val detail = runCatching { app.kugou.artistDetail(id) }.getOrNull()
                val audios = app.kugou.artistAudios(id, page = 1)
                val current = _kugou.value.artistPage ?: return@launch
                _kugou.value = _kugou.value.copy(
                    artistPage = current.copy(
                        artistId = id,
                        name = detail?.name?.takeIf(String::isNotBlank) ?: current.name,
                        detail = detail,
                        songs = audios.songs,
                        total = audios.total,
                        page = 1,
                        loading = false,
                        end = audios.songs.isEmpty() || audios.songs.size < 30,
                        error = null,
                    ),
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                val current = _kugou.value.artistPage
                if (current != null) {
                    _kugou.value = _kugou.value.copy(
                        artistPage = current.copy(loading = false, error = error.message ?: "加载歌手歌曲失败"),
                    )
                }
            }
        }
    }

    fun closeKugouArtist() {
        kugouArtistJob?.cancel()
        _kugou.value = _kugou.value.copy(artistPage = null)
    }

    fun loadMoreKugouArtistSongs() {
        val page = _kugou.value.artistPage ?: return
        val id = page.artistId ?: return
        if (page.loading || page.moreLoading || page.end) return
        val next = page.page + 1
        _kugou.value = _kugou.value.copy(artistPage = page.copy(moreLoading = true))
        kugouArtistJob = viewModelScope.launch {
            try {
                val audios = app.kugou.artistAudios(id, page = next)
                val current = _kugou.value.artistPage ?: return@launch
                val seen = current.songs.map { it.hash.lowercase() }.toSet()
                val merged = current.songs + audios.songs.filter { it.hash.lowercase() !in seen }
                _kugou.value = _kugou.value.copy(
                    artistPage = current.copy(
                        songs = merged,
                        total = audios.total.takeIf { it > 0 } ?: current.total,
                        page = next,
                        moreLoading = false,
                        end = audios.songs.isEmpty() || audios.songs.size < 30,
                    ),
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                val current = _kugou.value.artistPage
                if (current != null) _kugou.value = _kugou.value.copy(artistPage = current.copy(moreLoading = false))
            }
        }
    }

    /** 打开播放页「加入歌单」选择器：只列酷狗自建歌单，选中后加入酷狗云端歌单。 */
    fun openKugouPlaylistPicker(track: com.olbyine.music.data.Track) {
        openKugouPlaylistPickerInternal(KugouPlaylistPickerState(track = track))
    }

    /** 歌单详情多选「收藏歌单」：把选中的多首歌曲加入酷狗自建歌单（或音乐库歌单）。返回是否真的打开了选择器（未登录时只提示不打开）。 */
    fun openKugouPlaylistPickerForSongs(songs: List<com.olbyine.music.data.KugouSong>): Boolean {
        val picked = songs.distinctBy { it.hash.lowercase() }
        if (picked.isEmpty()) return false
        return openKugouPlaylistPickerInternal(KugouPlaylistPickerState(songs = picked))
    }

    private fun openKugouPlaylistPickerInternal(state: KugouPlaylistPickerState): Boolean {
        val current = _kugou.value
        if (!current.loggedIn || current.loginExpired) {
            showMessage("请先登录酷狗音乐")
            return false
        }
        _kugou.value = current.copy(
            playlistPicker = state,
            mineLoading = current.myPlaylists.isEmpty(),
        )
        kugouPlaylistPickerJob?.cancel()
        kugouPlaylistPickerJob = viewModelScope.launch {
            try {
                refreshKugouPlaylists()
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                val cur = _kugou.value
                _kugou.value = cur.copy(
                    mineLoading = false,
                    playlistPicker = cur.playlistPicker?.copy(message = error.message ?: "读取我的歌单失败"),
                )
            }
        }
        return true
    }

    fun closeKugouPlaylistPicker() {
        kugouPlaylistPickerJob?.cancel()
        _kugou.value = _kugou.value.copy(playlistPicker = null)
    }

    /** 选择器里点一个自建歌单：`/playlist/tracks/add` 把当前酷狗歌曲（单曲或多选）加入该歌单。 */
    fun addKugouTrackToPlaylist(playlist: com.olbyine.music.data.KugouPlaylistBrief) {
        val picker = _kugou.value.playlistPicker ?: return
        if (picker.adding || playlist.listId.isBlank()) return
        val songs = picker.sourceSongs
        if (songs.isEmpty()) return
        _kugou.value = _kugou.value.copy(playlistPicker = picker.copy(adding = true, message = null))
        viewModelScope.launch {
            try {
                app.kugou.addSongsToPlaylist(playlist.listId, songs)
                val fresh = runCatching { refreshKugouPlaylists() }.getOrNull()
                applyKugouSongsIntoCollection(playlist.listId, songs, fresh?.firstOrNull { it.listId == playlist.listId }?.listVer)
                _kugou.value = _kugou.value.copy(playlistPicker = null)
                showMessage(if (songs.size > 1) "已添加 ${songs.size} 首到「${playlist.name}」" else "已添加到「${playlist.name}」")
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                val cur = _kugou.value
                _kugou.value = cur.copy(
                    playlistPicker = cur.playlistPicker?.copy(adding = false, message = error.message ?: "添加歌曲失败"),
                )
            }
        }
    }

    /** 选择器里「新建歌单」：先建酷狗自建歌单，再把当前歌曲（单曲或多选）放进去。 */
    fun createKugouPlaylistWithTrack(name: String) {
        val picker = _kugou.value.playlistPicker ?: return
        val trimmed = name.trim()
        if (trimmed.isBlank() || picker.adding) return
        val songs = picker.sourceSongs
        if (songs.isEmpty()) return
        _kugou.value = _kugou.value.copy(playlistPicker = picker.copy(adding = true, message = null))
        viewModelScope.launch {
            try {
                val created = app.kugou.createPlaylist(trimmed)
                val lists = runCatching { refreshKugouPlaylists() }.getOrNull().orEmpty()
                val target = lists.firstOrNull { it.listId.isNotBlank() && it.listId == created }
                    ?: lists.firstOrNull { it.name == trimmed && it.canEdit }
                    ?: throw java.io.IOException("歌单创建成功但未找到，请稍后重试")
                app.kugou.addSongsToPlaylist(target.listId, songs)
                val fresh = runCatching { refreshKugouPlaylists() }.getOrNull()
                applyKugouSongsIntoCollection(target.listId, songs, fresh?.firstOrNull { it.listId == target.listId }?.listVer)
                _kugou.value = _kugou.value.copy(playlistPicker = null)
                showMessage(if (songs.size > 1) "已创建「${target.name}」并添加 ${songs.size} 首" else "已创建「${target.name}」并添加歌曲")
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                val cur = _kugou.value
                _kugou.value = cur.copy(
                    playlistPicker = cur.playlistPicker?.copy(adding = false, message = error.message ?: "新建歌单失败"),
                )
            }
        }
    }

    /** 加歌成功后同步当前打开的歌单详情（若正是目标歌单）以及其 list_ver。 */
    private fun applyKugouSongsIntoCollection(listId: String, added: List<com.olbyine.music.data.KugouSong>, listVer: String?) {
        val collection = _kugou.value.collection ?: return
        if (collection.listId != listId || added.isEmpty()) return
        val existing = collection.songs.map { it.hash.lowercase() }.toSet()
        val merged = collection.songs + added.filter { it.hash.lowercase() !in existing }
        _kugou.value = _kugou.value.copy(
            collection = collection.copy(
                songs = merged,
                subtitle = "${merged.size} 首",
                totalCount = (collection.totalCount + (merged.size - collection.songs.size)).coerceAtLeast(merged.size),
                listVer = listVer ?: collection.listVer,
            ),
        )
    }

    /** 从当前自建歌单移除歌曲（多选）：`fileids` 为歌单记录 fileid（缺失时传 hash 兜底）。 */
    fun removeKugouSongsFromCollection(fileIds: List<String>) {
        val collection = _kugou.value.collection ?: return
        val listId = collection.listId?.takeIf(String::isNotBlank) ?: return
        val ids = fileIds.map { it.trim() }.filter { it.isNotBlank() }
        if (ids.isEmpty()) return
        launchKugouMutate("已移除 ${ids.size} 首歌曲") {
            app.kugou.removeSongsFromPlaylist(listId, ids)
            val idSet = ids.toSet()
            val cur = _kugou.value
            val target = cur.collection
            if (target != null && target.listId == listId) {
                val songs = target.songs.filter { (it.fileId?.takeIf(String::isNotBlank) ?: it.hash) !in idSet }
                val removed = target.songs.size - songs.size
                _kugou.value = cur.copy(
                    collection = target.copy(
                        songs = songs,
                        subtitle = "${songs.size} 首",
                        totalCount = (target.totalCount - removed).coerceAtLeast(songs.size),
                    ),
                )
            }
            val fresh = runCatching { refreshKugouPlaylists() }.getOrNull()
            val ver = fresh?.firstOrNull { it.listId == listId }?.listVer
            if (ver != null) {
                _kugou.value = _kugou.value.copy(
                    collection = _kugou.value.collection?.let { c -> if (c.listId == listId) c.copy(listVer = ver) else c },
                )
            }
        }
    }

    /** 把当前排序后的歌曲顺序保存到云端（`/playlist/tracks/sort`，要求整个歌单已完整加载）。 */
    fun saveKugouTrackOrder(ordered: List<com.olbyine.music.data.KugouSong>) {
        val collection = _kugou.value.collection ?: return
        val listId = collection.listId?.takeIf(String::isNotBlank) ?: return
        if (!collection.isOwn) {
            _kugou.value = _kugou.value.copy(message = "只有自建歌单可以调整歌曲顺序")
            return
        }
        if (collection.totalCount > 0 && collection.songs.size < collection.totalCount) {
            _kugou.value = _kugou.value.copy(message = "歌单歌曲较多，暂不支持整体调整顺序")
            return
        }
        if (ordered.size != collection.songs.size) {
            _kugou.value = _kugou.value.copy(message = "请先清除搜索或筛选，再保存排序")
            return
        }
        val data = com.olbyine.music.data.buildKugouPlaylistTrackSortData(ordered)
        if (data == null) {
            _kugou.value = _kugou.value.copy(message = "歌曲缺少排序标识，请刷新歌单后重试")
            return
        }
        launchKugouMutate("歌单顺序已保存") {
            app.kugou.sortPlaylistTracks(listId, collection.listVer, data)
            val fresh = runCatching { refreshKugouPlaylists() }.getOrNull()
            val ver = fresh?.firstOrNull { it.listId == listId }?.listVer
            _kugou.value = _kugou.value.copy(
                collection = _kugou.value.collection?.let { c ->
                    if (c.listId == listId) c.copy(songs = ordered, listVer = ver ?: c.listVer) else c
                },
            )
        }
    }

    fun startKugouLogin() {
        kugouPhoneLoginJob?.cancel()
        kugouCaptchaJob?.cancel()
        kugouCountdownJob?.cancel()
        pendingKugouPhone = null
        _kugou.value = _kugou.value.copy(
            loginDialog = true,
            loginMode = KugouLoginMode.QR,
            phoneSending = false,
            phoneLoggingIn = false,
            phoneCountdown = 0,
            phoneError = null,
            phoneInfo = null,
            phoneAccounts = emptyList(),
        )
        refreshKugouQr()
    }

    /** 重新生成扫码登录二维码（同时把对话框切回扫码模式）。 */
    fun refreshKugouQr() {
        kugouLoginJob?.cancel()
        _kugou.value = _kugou.value.copy(
            loginMode = KugouLoginMode.QR,
            qrLoading = true,
            qrError = null,
            qrStatus = null,
            qrKey = null,
            qrUrl = null,
            qrBase64 = null,
        )
        kugouLoginJob = viewModelScope.launch {
            try {
                val key = app.kugou.qrKey()
                if (key.isNullOrBlank()) {
                    _kugou.value = _kugou.value.copy(qrLoading = false, qrError = "生成登录二维码失败，请重试")
                    return@launch
                }
                _kugou.value = _kugou.value.copy(qrKey = key)
                val qr = app.kugou.qrCreate(key)
                if (qr == null || (qr.url.isNullOrBlank() && qr.base64.isNullOrBlank())) {
                    _kugou.value = _kugou.value.copy(qrLoading = false, qrError = "生成登录二维码失败，请重试")
                    return@launch
                }
                _kugou.value = _kugou.value.copy(
                    qrUrl = qr.url,
                    qrBase64 = qr.base64,
                    qrLoading = false,
                    qrStatus = com.olbyine.music.data.KugouQrCheck.STATUS_WAITING,
                )
                pollKugouLogin(key)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(qrLoading = false, qrError = error.message ?: "生成登录二维码失败")
            }
        }
    }

    /** 切换登录方式：扫码 ↔ 手机号验证码。 */
    fun selectKugouLoginMode(mode: KugouLoginMode) {
        if (_kugou.value.loginMode == mode) return
        if (mode == KugouLoginMode.PHONE) {
            kugouLoginJob?.cancel()
            kugouLoginJob = null
            _kugou.value = _kugou.value.copy(
                loginMode = mode,
                qrLoading = false,
                qrError = null,
                qrStatus = null,
                qrKey = null,
                qrUrl = null,
                qrBase64 = null,
                phoneError = null,
                phoneInfo = null,
                phoneAccounts = emptyList(),
            )
        } else {
            kugouCaptchaJob?.cancel()
            kugouCaptchaJob = null
            kugouPhoneLoginJob?.cancel()
            kugouPhoneLoginJob = null
            kugouCountdownJob?.cancel()
            kugouCountdownJob = null
            pendingKugouPhone = null
            _kugou.value = _kugou.value.copy(
                loginMode = mode,
                phoneSending = false,
                phoneLoggingIn = false,
                phoneCountdown = 0,
                phoneError = null,
                phoneInfo = null,
                phoneAccounts = emptyList(),
            )
            refreshKugouQr()
        }
    }

    /** 发送手机验证码（`/captcha/sent`），成功后开始 60s 倒计时。 */
    fun sendKugouCaptcha(mobile: String) {
        val current = _kugou.value
        if (current.phoneSending || current.phoneLoggingIn || current.phoneCountdown > 0) return
        if (mobile.length != 11 || mobile.any { !it.isDigit() }) {
            _kugou.value = current.copy(phoneError = "请输入 11 位手机号", phoneInfo = null)
            return
        }
        _kugou.value = current.copy(phoneSending = true, phoneError = null, phoneInfo = null)
        kugouCaptchaJob?.cancel()
        kugouCaptchaJob = viewModelScope.launch {
            try {
                app.kugou.sendCaptcha(mobile)
                _kugou.value = _kugou.value.copy(phoneSending = false, phoneInfo = "验证码已发送", phoneCountdown = 60)
                kugouCountdownJob?.cancel()
                kugouCountdownJob = viewModelScope.launch {
                    while (_kugou.value.phoneCountdown > 0) {
                        delay(1_000L)
                        _kugou.value = _kugou.value.copy(phoneCountdown = (_kugou.value.phoneCountdown - 1).coerceAtLeast(0))
                    }
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(phoneSending = false, phoneError = error.message ?: "发送验证码失败")
            }
        }
    }

    /** 手机号 + 验证码登录；一个手机号绑定多个账号时进入账号选择。 */
    fun loginKugouByPhone(mobile: String, code: String) {
        val current = _kugou.value
        if (current.phoneLoggingIn) return
        if (mobile.length != 11 || mobile.any { !it.isDigit() }) {
            _kugou.value = current.copy(phoneError = "请输入 11 位手机号", phoneInfo = null)
            return
        }
        if (code.isBlank()) {
            _kugou.value = current.copy(phoneError = "请输入验证码", phoneInfo = null)
            return
        }
        submitKugouPhoneLogin(mobile, code, null)
    }

    /** 多账号候选选择：携带选中账号的 userid 二次登录。 */
    fun chooseKugouPhoneAccount(account: com.olbyine.music.data.KugouLoginAccount) {
        val pending = pendingKugouPhone ?: return
        submitKugouPhoneLogin(pending.first, pending.second, account.userid)
    }

    private fun submitKugouPhoneLogin(mobile: String, code: String, userid: String?) {
        if (_kugou.value.phoneLoggingIn) return
        _kugou.value = _kugou.value.copy(phoneLoggingIn = true, phoneError = null, phoneInfo = null)
        kugouPhoneLoginJob?.cancel()
        kugouPhoneLoginJob = viewModelScope.launch {
            try {
                val result = app.kugou.loginByPhone(mobile, code, userid)
                when (result.outcome) {
                    com.olbyine.music.data.KugouPhoneLoginResult.Outcome.SUCCESS -> {
                        completeKugouLogin(result.token.orEmpty(), result.userid.orEmpty(), result.vipToken)
                    }
                    com.olbyine.music.data.KugouPhoneLoginResult.Outcome.NEED_CHOOSE -> {
                        pendingKugouPhone = mobile to code
                        _kugou.value = _kugou.value.copy(
                            phoneLoggingIn = false,
                            phoneAccounts = result.accounts,
                            phoneInfo = "该手机号绑定了多个酷狗账号，请选择要登录的账号",
                        )
                    }
                    com.olbyine.music.data.KugouPhoneLoginResult.Outcome.FAILED -> {
                        pendingKugouPhone = null
                        _kugou.value = _kugou.value.copy(
                            phoneLoggingIn = false,
                            phoneAccounts = emptyList(),
                            phoneError = result.errorMessage ?: "登录失败",
                        )
                    }
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(phoneLoggingIn = false, phoneError = error.message ?: "登录失败")
            }
        }
    }

    /** 扫码 / 手机号登录成功后的统一收尾：保存凭据、关对话框、拉资料、刷歌单与每日推荐。 */
    private suspend fun completeKugouLogin(token: String, userid: String, vipToken: String?) {
        app.kugouAuth.login(token, userid, vipToken)
        syncKugouAuth(app.kugouAuth.state.value)
        kugouCountdownJob?.cancel()
        kugouCountdownJob = null
        pendingKugouPhone = null
        _kugou.value = _kugou.value.copy(
            loginDialog = false,
            loginMode = KugouLoginMode.QR,
            qrLoading = false,
            qrError = null,
            qrStatus = null,
            qrKey = null,
            qrUrl = null,
            qrBase64 = null,
            phoneSending = false,
            phoneLoggingIn = false,
            phoneCountdown = 0,
            phoneError = null,
            phoneInfo = null,
            phoneAccounts = emptyList(),
        )
        runCatching { app.kugou.userDetail() }
        syncKugouAuth(app.kugouAuth.state.value)
        // 换账号 / 重新登录：上一账号的收藏缓存作废，重新拉「我喜欢」
        kugouFavoriteListId = null
        kugouFavoriteFileIds = emptyMap()
        _kugou.value = _kugou.value.copy(message = "已登录酷狗音乐", favoritesLoaded = false, favoritesLoading = false)
        loadKugouMine(force = true)
        loadKugouDaily(force = true)
    }

    /**
     * 收藏 / 取消收藏一首酷狗歌曲（「我喜欢」歌单）。会先乐观更新红心状态（播放页、列表、歌单详情同步），
     * 请求失败时回滚并提示。
     */
    fun toggleKugouFavorite(song: com.olbyine.music.data.KugouSong) {
        val current = _kugou.value
        val hash = song.hash.lowercase()
        if (hash.isBlank()) return
        if (!current.loggedIn || current.loginExpired) {
            message.value = "请先登录酷狗音乐"
            return
        }
        if (!kugouFavoriteBusy.add(hash)) return
        if (hash in current.favoriteHashes) {
            setKugouFavoriteSong(hash, favorite = false)
            viewModelScope.launch {
                try {
                    val listId = ensureKugouFavoriteListId()
                    val fileId = kugouFavoriteFileIds[hash]?.takeIf(String::isNotBlank)
                        ?: app.kugou.lookupFavoriteFileId(listId, hash)
                        ?: hash
                    app.kugou.removeFavoriteSong(listId, fileId)
                    kugouFavoriteFileIds = kugouFavoriteFileIds - hash
                    message.value = "已从酷狗「我喜欢」移除"
                } catch (error: Throwable) {
                    if (error is CancellationException) throw error
                    if (hash !in _kugou.value.favoriteHashes) setKugouFavoriteSong(hash, favorite = true, song = song)
                    message.value = error.message ?: "取消收藏失败"
                } finally {
                    kugouFavoriteBusy.remove(hash)
                }
            }
        } else {
            setKugouFavoriteSong(hash, favorite = true, song = song)
            viewModelScope.launch {
                try {
                    val listId = ensureKugouFavoriteListId()
                    app.kugou.addFavoriteSong(listId, song)
                    message.value = "已收藏到酷狗「我喜欢」"
                } catch (error: Throwable) {
                    if (error is CancellationException) throw error
                    if (hash in _kugou.value.favoriteHashes) setKugouFavoriteSong(hash, favorite = false)
                    message.value = error.message ?: "收藏失败"
                } finally {
                    kugouFavoriteBusy.remove(hash)
                }
            }
        }
    }

    private fun toggleKugouFavoriteTrack(track: Track) {
        val hash = track.id.removePrefix("kg:").takeIf(String::isNotBlank)
            ?: runCatching { android.net.Uri.parse(track.uri).lastPathSegment }.getOrNull()
            ?: return
        toggleKugouFavorite(com.olbyine.music.data.KugouSong.fromTrack(track).copy(hash = hash))
    }

    private suspend fun ensureKugouFavoriteListId(): String {
        kugouFavoriteListId?.takeIf(String::isNotBlank)?.let { return it }
        val playlist = app.kugou.favoritePlaylist() ?: throw java.io.IOException("未找到酷狗「我喜欢」歌单")
        val listId = playlist.listId.ifBlank { "2" }
        kugouFavoriteListId = listId
        return listId
    }

    /** 更新收藏状态并同步到播放页（onlineTracks）、歌单详情与「我喜欢」的歌单计数。 */
    private fun setKugouFavoriteSong(hash: String, favorite: Boolean, song: com.olbyine.music.data.KugouSong? = null) {
        val current = _kugou.value
        val hashes = if (favorite) current.favoriteHashes + hash else current.favoriteHashes - hash
        if (hashes == current.favoriteHashes) return
        var collection = current.collection
        if (collection != null && collection.isFavorites) {
            val songs = if (favorite) {
                val item = song ?: collection.songs.firstOrNull { it.hash.equals(hash, ignoreCase = true) }
                if (item != null && collection.songs.none { it.hash.equals(hash, ignoreCase = true) }) {
                    listOf(item) + collection.songs
                } else collection.songs
            } else {
                collection.songs.filterNot { it.hash.equals(hash, ignoreCase = true) }
            }
            collection = collection.copy(songs = songs, subtitle = "${songs.size} 首")
        }
        val playlists = if (current.myPlaylists.isEmpty()) {
            current.myPlaylists
        } else {
            current.myPlaylists.map { playlist ->
                if (playlist.isFavorites) playlist.copy(songCount = hashes.size) else playlist
            }
        }
        _kugou.value = current.copy(
            favoriteHashes = hashes,
            collection = collection,
            myPlaylists = playlists,
            favoritesLoaded = true,
        )
        applyKugouFavoritesToOnlineTracks()
    }

    /** 把红心状态刷到在线队列里的 `kg:` 曲目上，播放页与队列的红心会跟着变。 */
    private fun applyKugouFavoritesToOnlineTracks() {
        val favorites = _kugou.value.favoriteHashes
        val current = onlineTracks.value
        var changed = false
        val next = current.mapValues { (id, track) ->
            if (!id.startsWith("kg:")) return@mapValues track
            val favorite = id.removePrefix("kg:").lowercase() in favorites
            if (track.favorite != favorite) {
                changed = true
                track.copy(favorite = favorite)
            } else {
                track
            }
        }
        if (changed) onlineTracks.value = next
    }

    /** 拉取「我喜欢」歌单的歌曲 hash 与记录 fileid（登录或进入「我的」时调用，结果供红心与删除用）。 */
    private fun loadKugouFavorites(force: Boolean = false) {
        val current = _kugou.value
        if (!current.loggedIn || current.loginExpired) return
        if (!force && (current.favoritesLoading || current.favoritesLoaded)) return
        _kugou.value = current.copy(favoritesLoading = true)
        kugouFavoritesJob?.cancel()
        kugouFavoritesJob = viewModelScope.launch {
            try {
                val playlist = app.kugou.favoritePlaylist()
                if (playlist == null) {
                    _kugou.value = _kugou.value.copy(favoritesLoading = false, favoritesLoaded = true)
                    return@launch
                }
                kugouFavoriteListId = playlist.listId.ifBlank { "2" }
                val songs = app.kugou.favoriteSongs(playlist)
                kugouFavoriteFileIds = songs.mapNotNull { song ->
                    song.fileId?.takeIf(String::isNotBlank)?.let { song.hash.lowercase() to it }
                }.toMap()
                _kugou.value = _kugou.value.copy(
                    favoriteHashes = songs.map { it.hash.lowercase() }.toSet(),
                    favoritesLoading = false,
                    favoritesLoaded = true,
                )
                applyKugouFavoritesToOnlineTracks()
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kugou.value = _kugou.value.copy(favoritesLoading = false, favoritesLoaded = true)
            }
        }
    }

    private suspend fun pollKugouLogin(key: String) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 120_000L
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            delay(2_000L)
            val check = runCatching { app.kugou.qrCheck(key) }.getOrNull() ?: continue
            if (check.isLoggedIn) {
                completeKugouLogin(check.token.orEmpty(), check.userid.orEmpty(), check.vipToken)
                return
            }
            if (check.isScanned) {
                if (_kugou.value.qrStatus != check.status) _kugou.value = _kugou.value.copy(qrStatus = check.status)
                continue
            }
            if (check.isExpired) {
                _kugou.value = _kugou.value.copy(qrStatus = 0)
                return
            }
        }
        _kugou.value = _kugou.value.copy(qrStatus = 0)
    }

    fun cancelKugouLogin() {
        kugouLoginJob?.cancel()
        kugouLoginJob = null
        kugouCaptchaJob?.cancel()
        kugouCaptchaJob = null
        kugouPhoneLoginJob?.cancel()
        kugouPhoneLoginJob = null
        kugouCountdownJob?.cancel()
        kugouCountdownJob = null
        pendingKugouPhone = null
        _kugou.value = _kugou.value.copy(
            loginDialog = false,
            loginMode = KugouLoginMode.QR,
            qrLoading = false,
            qrError = null,
            qrStatus = null,
            qrKey = null,
            qrUrl = null,
            qrBase64 = null,
            phoneSending = false,
            phoneLoggingIn = false,
            phoneCountdown = 0,
            phoneError = null,
            phoneInfo = null,
            phoneAccounts = emptyList(),
        )
    }

    fun logoutKugou() {
        cancelKugouLogin()
        viewModelScope.launch {
            app.kugouAuth.logout()
            syncKugouAuth(app.kugouAuth.state.value)
            message.value = "已退出酷狗音乐"
        }
    }

    fun restartKugouService() {
        viewModelScope.launch {
            message.value = "正在重启酷狗本地服务…"
            val ok = app.kugouServer.restart()
            message.value = if (ok) "酷狗本地服务已重启" else "酷狗本地服务启动失败"
        }
    }

    fun setKugouQualityWifi(value: String) = settingsRepository.setKugouQualityWifi(value)

    fun setKugouQualityMobile(value: String) = settingsRepository.setKugouQualityMobile(value)

    fun setKugouListenReport(value: Boolean) {
        settingsRepository.setKugouListenReport(value)
        if (!value) app.kugouListenReporter.discard()
    }

    fun loadKuwoHot() {
        if (_kuwo.value.hot.isNotEmpty()) return
        viewModelScope.launch {
            val hot = runCatching { app.kuwo.hotSearch() }.getOrDefault(emptyList())
            _kuwo.value = _kuwo.value.copy(hot = hot)
        }
    }

    fun openKuwoBoard(id: String) {
        _kuwo.value = _kuwo.value.copy(loadingCollection = true, message = null)
        kuwoJob?.cancel()
        kuwoJob = viewModelScope.launch {
            try {
                val collection = app.kuwo.board(id)
                _kuwo.value = _kuwo.value.copy(collection = collection, collectionId = "kw:BOARD:$id", loadingCollection = false)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kuwo.value = _kuwo.value.copy(loadingCollection = false, message = error.message ?: "读取榜单失败")
            }
        }
    }

    fun openKuwoPlaylist(id: Long) {
        _kuwo.value = _kuwo.value.copy(loadingCollection = true, message = null)
        kuwoJob?.cancel()
        kuwoJob = viewModelScope.launch {
            try {
                val collection = app.kuwo.playlist(id)
                _kuwo.value = _kuwo.value.copy(collection = collection, collectionId = "kw:PLAYLIST:$id", loadingCollection = false)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kuwo.value = _kuwo.value.copy(loadingCollection = false, message = error.message ?: "读取歌单失败")
            }
        }
    }

    fun closeKuwoCollection() {
        _kuwo.value = _kuwo.value.copy(collection = null, collectionId = "")
    }

    fun searchKuwoPlaylists(query: String) {
        _kuwo.value = _kuwo.value.copy(query = query, searchingPlaylists = true, message = null)
        kuwoJob?.cancel()
        if (query.isBlank()) {
            _kuwo.value = _kuwo.value.copy(searchingPlaylists = false, playlists = emptyList())
            return
        }
        kuwoJob = viewModelScope.launch {
            try {
                val playlists = app.kuwo.searchPlaylists(query)
                _kuwo.value = _kuwo.value.copy(searchingPlaylists = false, playlists = playlists)
                if (playlists.isEmpty()) _kuwo.value = _kuwo.value.copy(message = "没有找到相关歌单")
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kuwo.value = _kuwo.value.copy(searchingPlaylists = false, message = error.message ?: "搜索歌单失败")
            }
        }
    }

    fun loadKuwoExplore() {
        if (_kuwo.value.loadingRecommend || _kuwo.value.loadingBoards) return
        if (_kuwo.value.recommend.isEmpty()) loadKuwoRecommend(_kuwo.value.recommendSort)
        if (_kuwo.value.boards.isEmpty()) loadKuwoBoards()
    }

    fun setKuwoRecommendSort(sort: String) {
        if (_kuwo.value.recommendSort == sort && _kuwo.value.recommend.isNotEmpty()) return
        _kuwo.value = _kuwo.value.copy(recommendSort = sort)
        loadKuwoRecommend(sort)
    }

    private fun loadKuwoRecommend(sort: String) {
        _kuwo.value = _kuwo.value.copy(loadingRecommend = true)
        viewModelScope.launch {
            val list = runCatching { app.kuwo.recommendPlaylists(sort) }.getOrDefault(emptyList())
            if (_kuwo.value.recommendSort != sort) return@launch
            _kuwo.value = _kuwo.value.copy(recommend = list, loadingRecommend = false)
        }
    }

    private fun loadKuwoBoards() {
        _kuwo.value = _kuwo.value.copy(loadingBoards = true)
        viewModelScope.launch {
            val list = runCatching { app.kuwo.leaderboards() }.getOrDefault(com.olbyine.music.data.KuwoClient.BOARDS)
            _kuwo.value = _kuwo.value.copy(boards = list, loadingBoards = false)
        }
    }

    private fun refreshLxFavorites() {
        _lxFavorites.value = runCatching { app.lxPlaylists.favoriteIds() }.getOrDefault(emptySet())
    }

    private val kuwoCoverCache = HashMap<Long, String?>()

    init {
        viewModelScope.launch {
            app.lxPlaylists.revision.drop(1).collect {                refreshLxFavorites()
                loadLxPlaylists()
            }
        }
    }

    suspend fun kuwoCover(songId: Long, title: String, artist: String): String? {
        if (songId <= 0L) return null
        kuwoCoverCache[songId]?.let { return it.ifBlank { null } }
        val url = runCatching { app.kuwo.coverFor(songId, title, artist) }.getOrNull()
        kuwoCoverCache[songId] = url.orEmpty()
        return url
    }

    fun toggleLxFavorite(song: com.olbyine.music.data.KuwoSong) {
        if (song.id <= 0L) return
        viewModelScope.launch {
            val enriched = if (song.source == "kw" && song.coverUrl.isNullOrBlank()) {
                val url = kuwoCover(song.id, song.title, song.artist)
                if (url.isNullOrBlank()) song else song.copy(coverUrl = url)
            } else {
                song
            }
            val added = runCatching { app.lxPlaylists.toggleFavorite(enriched) }.getOrNull() ?: return@launch
            message.value = if (added) "已加入「我的收藏」" else "已从「我的收藏」移除"
        }
    }

    fun loadLxPlaylists() {
        runCatching { app.lxPlaylists.ensureFavorites() }
        val playlists = app.lxPlaylists.all().sortedWith(
            compareByDescending<com.olbyine.music.data.LxPlaylist> { it.id == com.olbyine.music.data.LxPlaylistStore.FAVORITES_ID }
                .thenByDescending { it.createdAt },
        )
        _kuwo.value = _kuwo.value.copy(mine = playlists)
        refreshLxFavorites()
    }

    fun openLxMinePage() {
        _kuwo.value = _kuwo.value.copy(mineOpen = true)
        loadLxPlaylists()
    }

    fun closeLxMinePage() {
        _kuwo.value = _kuwo.value.copy(mineOpen = false)
    }

    fun openLxPlaylist(id: String) {
        val playlist = app.lxPlaylists.find(id) ?: return
        _kuwo.value = _kuwo.value.copy(collection = playlist.toCollection(), collectionId = "lx:$id")
        backfillLxCovers(id)
    }

    private fun backfillLxCovers(id: String) {
        val playlist = app.lxPlaylists.find(id) ?: return
        val missing = playlist.songs.count { it.coverUrl.isNullOrBlank() }
        if (missing == 0 || missing > 40) return
        viewModelScope.launch {
            var changed = false
            val patched = playlist.songs.map { song ->
                if (!song.isMatched || song.source != "kw" || !song.coverUrl.isNullOrBlank()) return@map song
                kotlinx.coroutines.delay(120L)
                val url = kuwoCover(song.id, song.title, song.artist)
                if (url.isNullOrBlank()) song else {
                    changed = true
                    song.copy(coverUrl = url)
                }
            }
            if (!changed) return@launch
            val covers = patched.filter { it.isMatched && !it.coverUrl.isNullOrBlank() }.associate { it.mediaId to it.coverUrl }
            val current = app.lxPlaylists.find(id) ?: return@launch
            app.lxPlaylists.add(current.copy(songs = current.songs.map { song ->
                if (song.coverUrl.isNullOrBlank()) song.copy(coverUrl = covers[song.mediaId]) else song
            }))
            loadLxPlaylists()
            if (_kuwo.value.collectionId == "lx:$id") {
                app.lxPlaylists.find(id)?.let { fresh -> _kuwo.value = _kuwo.value.copy(collection = fresh.toCollection()) }
            }
        }
    }

    fun deleteLxPlaylist(id: String) {
        if (id == com.olbyine.music.data.LxPlaylistStore.FAVORITES_ID) {
            message.value = "「我的收藏」不能删除"
            return
        }
        app.lxPlaylists.remove(id)
        loadLxPlaylists()
        if (_kuwo.value.collectionId == "lx:$id") {
            _kuwo.value = _kuwo.value.copy(collection = null, collectionId = "")
        }
        message.value = "已删除歌单"
    }

    /** 导入 .lxmc / .json 歌单文件；非酷我曲目按「歌名 + 歌手」在酷我匹配。 */
    fun importLxPlaylistFile(bytes: ByteArray, fallbackName: String = "导入的歌单") {
        val text = runCatching { com.olbyine.music.data.LxCodec.decode(bytes) }.getOrElse {
            message.value = "导入失败：${it.message ?: "文件无法读取"}"
            return
        }
        importLxPlaylist(text, fallbackName)
    }

    fun createLxPlaylist(name: String) {
        val playlist = app.lxPlaylists.create(name)
        loadLxPlaylists()
        message.value = "已新建歌单「${playlist.name}」"
    }

    fun renameLxPlaylist(id: String, name: String) {
        app.lxPlaylists.rename(id, name)
        loadLxPlaylists()
    }

    fun createLxPlaylistWithSongs(name: String, songs: List<com.olbyine.music.data.KuwoSong>) {
        val playlist = app.lxPlaylists.create(name)
        val added = app.lxPlaylists.addSongs(playlist.id, songs)
        loadLxPlaylists()
        message.value = if (added == 0) "已新建「${playlist.name}」" else "已新建「${playlist.name}」并添加 $added 首"
    }

    /** 播放页「加入歌单」对洛雪曲目走这里：把 Track 还原成 KuwoSong 再入库。 */
    fun addTrackToLxPlaylist(playlistId: String, track: Track) {
        val identity = com.olbyine.music.data.LxTrackRouting.favoriteId(track.id, track.uri) ?: return
        val songId = if (identity < 0L) -identity else identity
        val song = app.lxPlaylists.all().asSequence().flatMap { it.songs.asSequence() }.firstOrNull { it.mediaId == track.id }
            ?: (if (identity > 0L) app.kuwo.song(songId) else null) ?: com.olbyine.music.data.KuwoSong(
            id = songId,
            title = track.title,
            artist = track.artist,
            album = track.album,
            durationMs = track.durationMs,
            coverUrl = track.artworkUrl,
            source = if (identity < 0L) "wy" else "kw",
        )
        addSongsToLxPlaylist(playlistId, listOf(song))
    }

    fun createLxPlaylistWithTrack(name: String, track: Track) {
        val identity = com.olbyine.music.data.LxTrackRouting.favoriteId(track.id, track.uri) ?: return
        val songId = if (identity < 0L) -identity else identity
        val song = app.lxPlaylists.all().asSequence().flatMap { it.songs.asSequence() }.firstOrNull { it.mediaId == track.id }
            ?: (if (identity > 0L) app.kuwo.song(songId) else null) ?: com.olbyine.music.data.KuwoSong(
            id = songId,
            title = track.title,
            artist = track.artist,
            album = track.album,
            durationMs = track.durationMs,
            coverUrl = track.artworkUrl,
            source = if (identity < 0L) "wy" else "kw",
        )
        createLxPlaylistWithSongs(name, listOf(song))
    }

    fun addSongsToLxPlaylist(id: String, songs: List<com.olbyine.music.data.KuwoSong>) {
        if (songs.isEmpty()) return
        val added = app.lxPlaylists.addSongs(id, songs)
        loadLxPlaylists()
        val name = app.lxPlaylists.find(id)?.name.orEmpty()
        message.value = if (added == 0) "这些歌已经在「$name」里了" else "已添加 $added 首到「$name」"
    }

    fun removeSongFromLxPlaylistAt(id: String, index: Int) {
        val removed = app.lxPlaylists.removeSongAt(id, index)
        val playlist = app.lxPlaylists.find(id)
        loadLxPlaylists()
        if (playlist != null && _kuwo.value.collectionId == "lx:$id") {
            _kuwo.value = _kuwo.value.copy(collection = playlist.toCollection())
        }
        message.value = if (removed != null) "已从歌单移除「${removed.title}」" else "移除失败"
    }

    fun removeSongsFromLxPlaylistAt(id: String, indices: Collection<Int>) {
        val removed = app.lxPlaylists.removeSongsAt(id, indices)
        val playlist = app.lxPlaylists.find(id)
        loadLxPlaylists()
        if (playlist != null && _kuwo.value.collectionId == "lx:$id") {
            _kuwo.value = _kuwo.value.copy(collection = playlist.toCollection())
        }
        message.value = if (removed > 0) "已从歌单移除 $removed 首" else "移除失败"
    }

    fun removeSongFromLxPlaylist(id: String, songId: Long) {
        val title = app.lxPlaylists.find(id)?.songs?.firstOrNull { it.id == songId }?.title
        app.lxPlaylists.removeSong(id, songId)
        val playlist = app.lxPlaylists.find(id)
        loadLxPlaylists()
        if (playlist != null && _kuwo.value.collectionId == "lx:$id") {
            _kuwo.value = _kuwo.value.copy(collection = playlist.toCollection())
        }
        message.value = if (title != null) "已从歌单移除「$title」" else "已从歌单移除"
    }

    /** 导出成洛雪音乐可直接导入的 .lxmc 字节。 */
    fun exportLxPlaylist(id: String): ByteArray? {
        val playlist = app.lxPlaylists.find(id) ?: return null
        return runCatching { com.olbyine.music.data.LxCodec.encode(playlist) }.getOrElse {
            message.value = "导出失败：${it.message ?: "无法生成文件"}"
            null
        }
    }

    fun importLxPlaylist(text: String, fallbackName: String = "导入的歌单") {
        if (_kuwo.value.importing != null) return
        viewModelScope.launch {
            _kuwo.value = _kuwo.value.copy(importing = "正在解析…", message = null)
            try {
                val parsed = com.olbyine.music.data.LxPlaylistParser.parse(text, fallbackName)
                var total = 0
                var imported = 0
                var matched = 0
                parsed.forEach { playlist ->
                    val entries = playlist.entries
                    val songs = app.kuwo.matchEntries(entries) { completed, count ->
                        _kuwo.update { it.copy(importing = "正在匹配曲目 $completed/$count") }
                    }
                    if (songs.isNotEmpty()) {
                        app.lxPlaylists.add(
                            com.olbyine.music.data.LxPlaylist(
                                id = com.olbyine.music.data.LxPlaylistStore.newId(),
                                name = playlist.name,
                                songs = songs,
                                createdAt = System.currentTimeMillis(),
                                origin = "洛雪 lxmc",
                                rawName = playlist.rawName,
                                locationUpdateTime = playlist.locationUpdateTime,
                            ),
                        )
                        imported++
                    }
                    total += songs.size
                    matched += songs.count { it.isMatched }
                }
                loadLxPlaylists()
                _kuwo.value = _kuwo.value.copy(importing = null)
                message.value = if (imported == 0) {
                    "没有可播放的曲目（非酷我音源需要在酷我搜到同名歌曲）"
                } else {
                    "已导入 $imported 个歌单，共 $total 首 · 已匹配 $matched 首 · 待匹配 ${total - matched} 首"
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _kuwo.value = _kuwo.value.copy(importing = null)
                message.value = "导入失败：${error.message ?: "JSON 格式不正确"}"
            }
        }
    }

    fun retryLxMatches(id: String) {
        if (_kuwo.value.importing != null) return
        val playlist = app.lxPlaylists.find(id) ?: return
        val pending = playlist.songs.filter { !it.isMatched && it.original != null }
        if (pending.isEmpty()) return
        _kuwo.update { it.copy(importing = "正在重新匹配 0/${pending.size}") }
        viewModelScope.launch {
            try {
                val results = app.kuwo.matchEntries(pending.mapNotNull { it.original }) { completed, count ->
                    _kuwo.update { it.copy(importing = "正在重新匹配 $completed/$count") }
                }
                val current = app.lxPlaylists.find(id) ?: return@launch
                app.lxPlaylists.add(current.copy(songs = com.olbyine.music.data.LxPlaylistUpdates.applyMatches(current.songs, pending, results)))
                loadLxPlaylists()
                if (_kuwo.value.collectionId == "lx:$id") {
                    app.lxPlaylists.find(id)?.let { fresh -> _kuwo.update { it.copy(collection = fresh.toCollection()) } }
                }
                val matched = results.count { it.isMatched }
                message.value = "本次匹配 $matched 首 · 仍待匹配 ${results.size - matched} 首"
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                message.value = "重新匹配失败，原曲目已保留"
            } finally {
                _kuwo.update { it.copy(importing = null) }
            }
        }
    }

    fun playKuwo(songs: List<com.olbyine.music.data.KuwoSong>, index: Int, shuffle: Boolean = false) {
        if (songs.isEmpty()) return
        val selected = index.coerceIn(0, songs.lastIndex)
        if (!shuffle && !songs[selected].isMatched) {
            message.value = "这首歌尚未匹配，点击「重新匹配」重试"
            return
        }
        val playable = songs.filter { it.isMatched }
        if (playable.isEmpty()) {
            message.value = "暂无已匹配曲目，请先重新匹配"
            return
        }
        val queue = playable.map { it.toTrack() }
        onlineTracks.value = onlineTracks.value + queue.associateBy(Track::id)
        val start = songs.take(selected).count { it.isMatched }.coerceIn(0, queue.lastIndex)
        if (!shuffle && openPlayerIfCurrent(queue[start])) return
        if (shuffle && !uiState.value.playback.shuffleEnabled) playback.toggleShuffle()
        val key = _kuwo.value.collectionId
        setPlayOrigin(
            if (key.isBlank()) {
                null
            } else {
                val parts = key.split(":")
                PlayOrigin(
                    kind = parts.getOrNull(0) + ":" + parts.getOrNull(1),
                    id = parts.drop(2).joinToString(":"),
                    title = _kuwo.value.collection?.title.orEmpty(),
                    cover = _kuwo.value.collection?.coverUrl,
                )
            },
        )
        playback.playQueue(queue, if (shuffle) queue.indices.random() else start)
        openPlayerForPlayback()
    }

    fun setKuwoQualityWifi(value: String) = settingsRepository.setKuwoQualityWifi(value)

    fun setKuwoQualityMobile(value: String) = settingsRepository.setKuwoQualityMobile(value)

    fun setAutoUpdateCheck(value: Boolean) {
        settingsRepository.setAutoUpdateCheck(value)
        if (value) checkForUpdates()
    }

    fun dismissAppUpdate() {
        _appUpdate.value = null
    }

    fun checkForUpdates(manual: Boolean = false) {
        if (_updateChecking.value) return
        viewModelScope.launch {
            _updateChecking.value = true
            val result = runCatching { app.updateChecker.check() }
            _updateChecking.value = false
            result.onSuccess { update ->
                _appUpdate.value = update
                if (manual) message.value = if (update == null) "已是最新版本" else "发现新版本 ${update.version}"
            }.onFailure { error ->
                if (error is CancellationException) throw error
                if (manual) message.value = "检查更新失败：${error.message ?: "网络不可用"}"
            }
        }
    }

    fun switchNeteaseQuality(value: String) {
        if (com.olbyine.music.data.NetworkState.onCellular()) settingsRepository.setNeteaseQualityMobile(value)
        else settingsRepository.setNeteaseQualityWifi(value)
        if (uiState.value.currentTrack?.id?.startsWith("ncm:") == true) playback.reloadCurrent(value)
        message.value = "已切换为${com.olbyine.music.data.NeteaseClient.QUALITIES.firstOrNull { it.first == value }?.second ?: value}"
    }

    fun switchKuwoQuality(value: String) {
        if (com.olbyine.music.data.NetworkState.onCellular()) settingsRepository.setKuwoQualityMobile(value)
        else settingsRepository.setKuwoQualityWifi(value)
        if (uiState.value.currentTrack?.id?.startsWith("kw:") == true) playback.reloadCurrent(value)
        message.value = "洛雪音质已切换为" + (com.olbyine.music.data.KuwoClient.QUALITIES.firstOrNull { it.first == value }?.second ?: value)
    }

    fun switchKugouQuality(value: String) {
        if (com.olbyine.music.data.NetworkState.onCellular()) settingsRepository.setKugouQualityMobile(value)
        else settingsRepository.setKugouQualityWifi(value)
        if (uiState.value.currentTrack?.id?.startsWith("kg:") == true) playback.reloadCurrent(value)
        message.value = "酷狗音质已切换为" + (com.olbyine.music.data.KugouQuality.labels[value] ?: value)
    }

    fun setOutputMode(mode: OutputMode) {
        settingsRepository.setUsbDirectDriver(mode == OutputMode.USB_DRIVER)
        settingsRepository.setFloatOutput(mode == OutputMode.HI_RES)
    }

    fun setUsbVolume(value: Int) = com.olbyine.music.playback.usb.UsbAudioDriver.setVolume(value)

    fun retryUsbDriver() = com.olbyine.music.playback.usb.UsbAudioDriver.retry()

    val appleMusicSettings: StateFlow<AppleMusicSettings> = app.appleMusic.settings

    fun setAppleStorefront(value: String) = app.appleMusic.setStorefront(value)

    suspend fun verifyAppleToken(): String = app.appleMusic.verifyToken().fold(
        onSuccess = { "令牌有效 · 账号地区 ${it.storefront.uppercase()} · 语言 ${it.language}" },
        onFailure = { it.message ?: "验证失败" },
    )

    fun setAppleUserToken(value: String?) {
        app.appleMusic.setUserToken(value)
        message.value = if (value.isNullOrBlank()) "已移除 Apple Music 令牌" else "已保存 Apple Music 令牌"
    }

    private val motionRepository by lazy { MotionArtworkRepository(getApplication(), app.appleMusic) }

    private data class MotionQuery(val title: String, val artist: String, val album: String, val durationMs: Long)

    private data class MotionNow(val mediaId: String?, val title: String, val artist: String, val album: String, val durationMs: Long)

    @OptIn(ExperimentalCoroutinesApi::class)
    val motionArtwork: StateFlow<MotionArtwork?> = combine(
        library.tracks,
        playback.state
            .map { state ->
                // 切歌瞬间播放器里的时长可能还是上一首的，拿去匹配会把对的结果筛掉，所以这里不用（曲库里的歌仍用曲库时长）
                MotionNow(state.currentMediaId, state.currentTitle.orEmpty(), state.currentArtist.orEmpty(), state.currentAlbum.orEmpty(), 0L)
            }
            .distinctUntilChanged(),
        _externalLyrics,
        settingsRepository.settings,
    ) { tracks, now, external, settings ->
        if (!settings.motionCover && !settings.motionBackground) return@combine null
        if (external.visible) {
            external.nowPlaying?.let { MotionQuery(it.title, it.artist, it.album, it.durationMs) }
        } else {
            val fromLibrary = tracks.firstOrNull { it.id == now.mediaId }
            when {
                fromLibrary != null -> MotionQuery(
                    fromLibrary.title,
                    fromLibrary.artist.takeUnless { a -> a == "未知艺术家" }.orEmpty(),
                    fromLibrary.album.takeUnless { a -> a == "未知专辑" }.orEmpty(),
                    fromLibrary.durationMs,
                )
                now.title.isNotBlank() -> MotionQuery(
                    now.title,
                    now.artist.takeUnless { a -> a == "未知艺术家" }.orEmpty(),
                    now.album.takeUnless { a -> a == "未知专辑" }.orEmpty(),
                    now.durationMs,
                )
                else -> null
            }
        }
    }
        .distinctUntilChanged()
        .transformLatest { query ->
            emit(null)
            if (query != null) emit(runCatching { motionRepository.forTrack(query.title, query.artist, query.album, query.durationMs) }.getOrNull())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), null)

    private val _playlistImport = MutableStateFlow(PlaylistImportUiState())
    val playlistImport: StateFlow<PlaylistImportUiState> = _playlistImport
    private var playlistImportJob: Job? = null

    private val spotify get() = app.spotify

    fun openPlaylistImport(source: PlaylistSource = PlaylistSource.NETEASE) {
        _playlistImport.value = PlaylistImportUiState(
            visible = true,
            source = source,
            spotifyConnected = spotify.connected.value,
            spotifyClientId = spotify.clientId,
        )
        if (source == PlaylistSource.SPOTIFY && spotify.connected.value) loadSpotifyPlaylists()
    }

    fun selectPlaylistSource(source: PlaylistSource) {
        playlistImportJob?.cancel()
        _playlistImport.value = _playlistImport.value.copy(source = source, playlist = null, matches = emptyMap(), message = null, loading = false)
        if (source == PlaylistSource.SPOTIFY && spotify.connected.value && _playlistImport.value.spotifyPlaylists.isEmpty()) loadSpotifyPlaylists()
    }

    fun spotifyLoginUrl(clientId: String): Uri? = try {
        spotify.authorizeUrl(clientId).also { _playlistImport.value = _playlistImport.value.copy(spotifyClientId = clientId.trim(), message = null) }
    } catch (error: IllegalArgumentException) {
        _playlistImport.value = _playlistImport.value.copy(message = error.message)
        null
    }

    fun completeSpotifyLogin(redirect: Uri) {
        viewModelScope.launch {
            try {
                spotify.completeLogin(redirect)
                message.value = "已连接 Spotify"
                openPlaylistImport(PlaylistSource.SPOTIFY)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                message.value = error.message ?: "Spotify 连接失败"
            }
        }
    }

    fun logoutSpotify() {
        spotify.logout()
        _playlistImport.value = _playlistImport.value.copy(spotifyConnected = false, spotifyPlaylists = emptyList(), playlist = null, matches = emptyMap())
    }

    private fun loadSpotifyPlaylists() {
        playlistImportJob?.cancel()
        _playlistImport.value = _playlistImport.value.copy(loading = true, message = null)
        playlistImportJob = viewModelScope.launch {
            try {
                val lists = spotify.myPlaylists()
                _playlistImport.value = _playlistImport.value.copy(loading = false, spotifyPlaylists = lists, spotifyConnected = true)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _playlistImport.value = _playlistImport.value.copy(
                    loading = false,
                    spotifyConnected = spotify.connected.value,
                    message = error.message ?: "读取 Spotify 歌单失败",
                )
            }
        }
    }

    fun fetchNeteasePlaylist(input: String) {
        playlistImportJob?.cancel()
        _playlistImport.value = _playlistImport.value.copy(loading = true, message = null, playlist = null, matches = emptyMap())
        playlistImportJob = viewModelScope.launch {
            try {
                val playlist = when (_playlistImport.value.source) {
                    PlaylistSource.NETEASE -> metadataRepository.neteasePlaylist(input)
                    PlaylistSource.SPOTIFY -> spotify.playlist(input)
                }
                val matches = withContext(Dispatchers.Default) { matchSongs(playlist.songs, uiState.value.tracks) }
                _playlistImport.value = _playlistImport.value.copy(loading = false, playlist = playlist, matches = matches)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _playlistImport.value = _playlistImport.value.copy(
                    loading = false,
                    message = error.message?.takeIf { it.isNotBlank() && !it.startsWith("HTTP") } ?: "获取歌单失败，请检查链接与网络",
                )
            }
        }
    }

    fun confirmPlaylistImport() {
        val current = _playlistImport.value
        val playlist = current.playlist ?: return
        val ids = playlist.songs.mapNotNull { current.matches[it.id] }
        if (ids.isEmpty()) {
            _playlistImport.value = current.copy(message = "本地曲库里没有这个歌单的歌曲")
            return
        }
        viewModelScope.launch {
            try {
                library.createPlaylistWithTracks("${current.source.label} · ${playlist.name}".take(80), ids)
                _playlistImport.value = PlaylistImportUiState()
                message.value = "已导入歌单：${ids.distinct().size}/${playlist.songs.size} 首在本地找到"
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _playlistImport.value = current.copy(message = "创建歌单失败：${error.message ?: "未知错误"}")
            }
        }
    }

    fun dismissPlaylistImport() {
        playlistImportJob?.cancel()
        _playlistImport.value = PlaylistImportUiState()
    }

    private fun matchSongs(songs: List<RemoteSong>, tracks: List<Track>): Map<String, String> {
        fun key(value: String) = OnlineMetadataRepository.normalize(value)
        val version = com.olbyine.music.data.SongVersion
        val byTitle = tracks.groupBy { version.bare(it.title) }
        val result = HashMap<String, String>()
        for (song in songs) {
            val artists = song.artists.map(::key).filter(String::isNotBlank)
            fun artistMatches(track: Track): Boolean {
                val local = key(track.artist)
                return local.isNotBlank() && artists.any { local.contains(it) || it.contains(local) }
            }
            // 先排除不是同一首的（版本不同、时长差太多、歌手不对），再从剩下的里挑最像的
            val best = byTitle[version.bare(song.title)].orEmpty()
                .filter { track ->
                    version.sameRecording(song.title, song.durationMs, track.title, track.durationMs) &&
                        (artists.isEmpty() || track.artist.isBlank() || track.artist == "未知艺术家" || artistMatches(track))
                }
                .maxByOrNull { track ->
                    var score = 0
                    if (key(track.title) == key(song.title)) score += 2
                    if (artistMatches(track)) score += 4
                    if (song.durationMs > 0 && abs(track.durationMs - song.durationMs) < 4_000) score += 1
                    score
                } ?: continue
            result[song.id] = best.id
        }
        return result
    }

    private val externalMonitor by lazy { ExternalMediaMonitor(getApplication()) }
    private var externalJob: Job? = null
    private var externalLyricsJob: Job? = null

    fun openExternalLyrics() {
        val access = externalMonitor.hasAccess()
        _externalLyrics.value = _externalLyrics.value.copy(visible = true, access = access)
        if (!access || externalJob?.isActive == true) return
        if (!externalMonitor.start()) {
            _externalLyrics.value = _externalLyrics.value.copy(access = false)
            return
        }
        externalJob = viewModelScope.launch {
            var lastKey: String? = null
            externalMonitor.state.collect { playing ->
                _externalLyrics.value = _externalLyrics.value.copy(nowPlaying = playing)
                val key = playing?.key
                if (key != lastKey) {
                    lastKey = key
                    loadExternalLyrics(playing)
                    findExternalCover(playing)
                }
            }
        }
    }

    fun refreshExternalAccess() {
        if (!_externalLyrics.value.visible) return
        if (externalMonitor.hasAccess() && externalJob?.isActive != true) openExternalLyrics()
        else _externalLyrics.value = _externalLyrics.value.copy(access = externalMonitor.hasAccess())
    }

    private var externalCoverJob: Job? = null

    private fun findExternalCover(playing: ExternalNowPlaying?) {
        externalCoverJob?.cancel()
        if (playing == null || playing.title.isBlank()) return
        externalCoverJob = viewModelScope.launch {
            delay(1_500)
            val current = _externalLyrics.value
            if (current.nowPlaying?.key != playing.key || current.artworkPath != null) return@launch
            val path = runCatching {
                withContext(Dispatchers.IO) {
                    val candidates = metadataRepository.search(playing.title, playing.artist, playing.album)
                    val best = candidates.firstOrNull { candidate ->
                        candidate.coverUrl != null &&
                            OnlineMetadataRepository.normalize(candidate.title) == OnlineMetadataRepository.normalize(playing.title)
                    } ?: candidates.firstOrNull { it.coverUrl != null } ?: return@withContext null
                    val bytes = metadataRepository.downloadCover(best)
                    val directory = File(getApplication<Application>().cacheDir, "external-covers").apply { mkdirs() }
                    directory.listFiles()?.sortedBy { it.lastModified() }?.dropLast(20)?.forEach { it.delete() }
                    File(directory, "cover-${OnlineMetadataRepository.hash(playing.key)}.jpg").apply { writeBytes(bytes) }.absolutePath
                }
            }.getOrNull() ?: return@launch
            if (_externalLyrics.value.nowPlaying?.key == playing.key) {
                _externalLyrics.value = _externalLyrics.value.copy(fallbackArtworkPath = path, fallbackKey = playing.key)
            }
        }
    }

    fun closeExternalLyrics() {
        externalJob?.cancel()
        externalLyricsJob?.cancel()
        externalCoverJob?.cancel()
        externalMonitor.stop()
        _externalLyrics.value = ExternalLyricsUiState()
    }

    override fun onCleared() {
        if (externalJob != null) externalMonitor.stop()
        // 倒计时跑在这个 ViewModel 里，它没了倒计时也就停了，通知不能留着
        sleepNotifier.release()
        super.onCleared()
    }

    fun externalTogglePlay() = externalMonitor.togglePlay()
    fun externalNext() { externalMonitor.next() }
    fun externalPrevious() { externalMonitor.previous() }
    fun externalSeek(positionMs: Long) { externalMonitor.seekTo(positionMs) }

    private fun loadExternalLyrics(playing: ExternalNowPlaying?) {
        externalLyricsJob?.cancel()
        if (playing == null || playing.title.isBlank()) {
            _externalLyrics.value = _externalLyrics.value.copy(document = LyricsDocument.Empty, searching = false, message = null)
            return
        }
        _externalLyrics.value = _externalLyrics.value.copy(document = LyricsDocument.Empty, searching = true, message = null)
        externalLyricsJob = viewModelScope.launch {
            try {
                val local = uiState.value.tracks.firstOrNull {
                    it.hasLyrics && it.title.equals(playing.title, ignoreCase = true) &&
                        (playing.artist.isBlank() || it.artist.contains(playing.artist.substringBefore('/').trim(), ignoreCase = true))
                }
                val document = if (local != null) {
                    val text = library.lyricsText(local.id)
                    text?.let {
                        withContext(Dispatchers.Default) {
                            LyricsParser.parseBundle(it.lines, it.words, it.translation, it.romanization)
                                .copy(rawTtml = listOfNotNull(it.words, it.lines).firstOrNull { raw -> TTML_ROOT.containsMatchIn(raw) })
                        }
                    }
                } else null
                val resolved = document ?: run {
                    val probe = externalProbeTrack(playing)
                    val candidate = onlineLyricsRepository.quickMatch(probe) ?: return@run null
                    val full = if (candidate.source == "amll-ttml" && candidate.wordLyrics.isBlank()) {
                        onlineLyricsRepository.downloadAmllCandidate(candidate)
                    } else candidate
                    withContext(Dispatchers.Default) {
                        LyricsParser.parseBundle(full.lyrics, full.wordLyrics, full.translationLyrics, full.romanLyrics)
                            .copy(rawTtml = listOf(full.wordLyrics, full.lyrics).firstOrNull { raw -> TTML_ROOT.containsMatchIn(raw) })
                    }
                }
                _externalLyrics.value = _externalLyrics.value.copy(
                    document = resolved?.copy(trackId = playing.key) ?: LyricsDocument.Empty,
                    searching = false,
                    message = if (resolved == null || resolved.lines.isEmpty()) "没有找到这首歌的歌词" else null,
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _externalLyrics.value = _externalLyrics.value.copy(searching = false, message = "歌词获取失败，请检查网络")
            }
        }
    }

    private fun externalProbeTrack(playing: ExternalNowPlaying) = Track(
        id = "external:${playing.key.hashCode()}",
        uri = "",
        title = playing.title,
        artist = playing.artist,
        album = playing.album,
        durationMs = playing.durationMs,
        displayName = playing.title,
        mimeType = null,
        sizeBytes = 0L,
        coverPath = null,
        lyrics = null,
        wordLyrics = null,
        translationLyrics = null,
        romanLyrics = null,
        lyricsSource = null,
        lyricsFormat = null,
        lyricsConfidence = null,
        lyricsInstrumental = false,
        lyricsLookupAt = 0L,
        lyricsLookupStatus = null,
        favorite = false,
        addedAt = 0L,
    )

    private val metadataRepository = app.onlineMetadata
    private val _metadataMatch = MutableStateFlow(MetadataMatchUiState())
    val metadataMatch: StateFlow<MetadataMatchUiState> = _metadataMatch
    val metadataRevision: StateFlow<Int> = metadataRepository.revision
    private var metadataJob: Job? = null

    private var metadataTarget: Track? = null

    fun matchMetadata(track: Track?, title: String? = null, artist: String? = null) {
        track ?: return
        metadataTarget = track
        metadataJob?.cancel()
        val queryTitle = title ?: track.title
        val queryArtist = artist ?: track.artist.takeUnless { it == "未知艺术家" }.orEmpty()
        _metadataMatch.value = MetadataMatchUiState(
            visible = true,
            trackId = track.id,
            queryTitle = queryTitle,
            queryArtist = queryArtist,
            searching = true,
        )
        metadataJob = viewModelScope.launch {
            val results = runCatching { metadataRepository.search(queryTitle, queryArtist, track.album) }
            _metadataMatch.value = _metadataMatch.value.copy(
                searching = false,
                candidates = results.getOrDefault(emptyList()),
                message = when {
                    results.isFailure -> "网络不可用，请稍后重试"
                    results.getOrThrow().isEmpty() -> "三个平台都没有找到匹配结果，试试修改关键词"
                    else -> null
                },
            )
        }
    }

    fun applyMetadata(candidate: MetadataCandidate, cover: Boolean, text: Boolean, details: Boolean) {
        val state = _metadataMatch.value
        val libraryTrack = uiState.value.tracks.firstOrNull { it.id == state.trackId }
        val track = libraryTrack ?: metadataTarget?.takeIf { it.id == state.trackId } ?: return
        @Suppress("NAME_SHADOWING") val text = text && libraryTrack != null
        @Suppress("NAME_SHADOWING") val cover = cover && libraryTrack != null
        metadataJob?.cancel()
        _metadataMatch.value = state.copy(applying = true, message = null)
        metadataJob = viewModelScope.launch {
            val errors = mutableListOf<String>()
            if (text) {
                runCatching { library.updateMetadata(track.id, candidate.title, candidate.artist, candidate.album, edited = true) }
                    .onFailure { errors += "信息" }
            }
            if (cover) {
                try {
                    library.setCover(track.id, metadataRepository.downloadCover(candidate), edited = true)
                } catch (error: Throwable) {
                    if (error is CancellationException) throw error
                    errors += "封面"
                }
            }
            if (details) {
                try {
                    metadataRepository.applyDetails(
                        candidate,
                        localArtist = if (text) candidate.artist else track.artist,
                        localAlbum = if (text) candidate.album else track.album,
                    )
                } catch (error: Throwable) {
                    if (error is CancellationException) throw error
                    errors += "歌手/专辑资料"
                }
            }
            _metadataMatch.value = MetadataMatchUiState()
            message.value = if (errors.isEmpty()) "已从${candidate.source.label}更新" else "部分内容更新失败：${errors.joinToString("、")}"
        }
    }

    fun dismissMetadataMatch() {
        metadataJob?.cancel()
        _metadataMatch.value = MetadataMatchUiState()
    }

    suspend fun artistInfo(name: String): ArtistInfo? = withContext(Dispatchers.IO) { metadataRepository.artist(name) }

    suspend fun ensureArtistInfo(name: String): ArtistInfo? = withContext(Dispatchers.IO) { metadataRepository.ensureArtist(name) }

    suspend fun neteaseArtistIdFor(track: Track, name: String): Long? {
        val songId = track.id.removePrefix("ncm:").toLongOrNull()?.takeIf { track.id.startsWith("ncm:") } ?: return null
        val song = runCatching { netease.song(songId) }.getOrNull() ?: return null
        val index = song.artists.indexOfFirst { it.trim().equals(name.trim(), ignoreCase = true) }
        return if (index >= 0) song.artistIds.getOrNull(index) else song.artistIds.firstOrNull()
    }

    suspend fun albumInfo(title: String, artist: String): AlbumInfo? =
        withContext(Dispatchers.IO) { metadataRepository.album(title, artist) }

    fun saveArtistInfo(name: String, bio: String, image: Uri?) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val current = metadataRepository.artist(name)
                    val path = image?.let { metadataRepository.saveImage("artist", name, readImage(it)) } ?: current?.imagePath
                    metadataRepository.saveArtist(ArtistInfo(name, path, bio.trim(), MetadataSource.LOCAL, edited = true))
                }
                message.value = "已保存歌手资料"
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                message.value = "保存失败：图片无效或无法读取"
            }
        }
    }

    fun saveAlbumInfo(title: String, artist: String, description: String, releaseDate: String, image: Uri?) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val current = metadataRepository.album(title, artist)
                    val path = image?.let { metadataRepository.saveImage("album", "$artist\u0000$title", readImage(it)) } ?: current?.coverPath
                    metadataRepository.saveAlbum(
                        AlbumInfo(
                            title = title,
                            artist = artist,
                            coverPath = path,
                            description = description.trim(),
                            releaseDate = releaseDate.trim(),
                            genre = current?.genre.orEmpty(),
                            source = MetadataSource.LOCAL,
                            edited = true,
                        ),
                    )
                }
                message.value = "已保存专辑资料"
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                message.value = "保存失败：图片无效或无法读取"
            }
        }
    }

    private fun readImage(uri: Uri): ByteArray {
        val resolver = getApplication<Application>().contentResolver
        val source = android.graphics.ImageDecoder.createSource(resolver, uri)
        val bitmap = android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height).coerceAtLeast(1)
            val scale = (1400f / longest).coerceAtMost(1f)
            decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }
        return java.io.ByteArrayOutputStream().use { out ->
            bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }

    fun retryPlayback() = playback.retryCurrent()

    fun importCustomFont(uri: Uri) {
        if (fontImportJob?.isActive == true) return
        fontImportJob = viewModelScope.launch {
            try {
                val font = withContext(Dispatchers.IO) { copyFont(uri) }
                val previous = settingsRepository.settings.value.lyricFontPath
                settingsRepository.setLyricFontPath(font.absolutePath)
                if (previous != null && previous != font.absolutePath) {
                    withContext(Dispatchers.IO) { privateFont(previous)?.delete() }
                }
                message.value = "已导入字体"
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                message.value = when {
                    error.message?.contains("256 MB", ignoreCase = true) == true -> "字体文件超过 256 MB"
                    error.message?.contains("Android 版本", ignoreCase = true) == true -> "当前系统不支持该字体格式"
                    else -> "字体导入失败：字体文件无效或无法读取"
                }
            }
        }
    }

    fun clearCustomFont() {
        val previous = settingsRepository.settings.value.lyricFontPath ?: return
        settingsRepository.setLyricFontPath(null)
        viewModelScope.launch(Dispatchers.IO) { privateFont(previous)?.delete() }
        message.value = "已恢复默认字体"
    }

    private fun privateFont(path: String): File? {
        val directory = File(getApplication<Application>().filesDir, "fonts").canonicalFile
        return File(path).canonicalFile.takeIf { it.parentFile == directory }
    }

    private fun copyFont(uri: Uri): File {
        val context = getApplication<Application>()
        val directory = File(context.filesDir, "fonts").apply { mkdirs() }
        val temporary = File.createTempFile("import-", ".tmp", directory)
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("无法打开字体文件")
            input.use { source -> temporary.outputStream().use { target ->
                val buffer = ByteArray(8 * 1024)
                var count = 0L
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    count += read
                    require(count <= MAX_FONT_BYTES) { "字体文件超过 256 MB" }
                    target.write(buffer, 0, read)
                }
                require(count >= 4) { "字体文件为空" }
            } }
            val header = ByteArray(4)
            DataInputStream(FileInputStream(temporary)).use { it.readFully(header) }
            val type = when {
                header.contentEquals(byteArrayOf(0, 1, 0, 0)) -> "ttf"
                header.decodeToString() == "OTTO" -> "otf"
                header.decodeToString() == "wOFF" -> "woff"
                header.decodeToString() == "wOF2" -> "woff2"
                header.decodeToString() == "ttcf" -> "ttc"
                else -> error("字体文件无效")
            }
            if (type == "ttc" && android.os.Build.VERSION.SDK_INT < 26) {
                error("当前 Android 版本无法读取 TTC 字体")
            }
            if (type in setOf("ttf", "otf", "ttc")) {
                if (android.os.Build.VERSION.SDK_INT >= 26) {
                    android.graphics.Typeface.Builder(temporary)
                        .setTtcIndex(0)
                        .build()
                } else {
                    android.graphics.Typeface.createFromFile(temporary)
                }
            }
            val destination = File(directory, "custom-${UUID.randomUUID()}.$type")
            check(temporary.renameTo(destination)) { "无法保存字体文件" }
            return destination
        } finally {
            temporary.delete()
        }
    }

    fun showLyrics(show: Boolean) {
        lyricsVisible.value = show
        if (show && destination.value != AppDestination.NOW_PLAYING) navigateTo(AppDestination.NOW_PLAYING)
    }


    private fun openPlayerIfCurrent(track: Track): Boolean {
        if (listenTogether.state.value.room != null) return false
        val current = playback.state.value
        if (!com.olbyine.music.data.LxTrackRouting.sameRoute(track.id, track.uri, current.currentMediaId, current.currentUri)) return false
        if (settingsRepository.settings.value.openPlayerOnPlay) navigateTo(AppDestination.NOW_PLAYING)
        return true
    }

    private fun openPlayerForPlayback() {
        if (settingsRepository.settings.value.openPlayerOnPlay) navigateTo(AppDestination.NOW_PLAYING)
    }

    fun setOpenPlayerOnPlay(value: Boolean) = settingsRepository.setOpenPlayerOnPlay(value)

    fun playTrack(track: Track) {
        if (listenTogether.state.value.room != null) {
            val visible = uiState.value.visibleTracks.ifEmpty { uiState.value.tracks }.toList()
            val queue = visible.takeIf { items -> items.any { it.id == track.id && it.uri == track.uri } } ?: listOf(track)
            val index = queue.indexOfFirst { it.id == track.id && it.uri == track.uri }
            val origin = _playOrigin.value
            if (listenTogether.requestPlayback(track) { playTracksUnchecked(queue, index, origin) }) return
        }
        if (openPlayerIfCurrent(track)) return
        playTrackUnchecked(track)
    }

    private fun playTrackUnchecked(track: Track) {
        val queue = uiState.value.visibleTracks.ifEmpty { uiState.value.tracks }
        val index = queue.indexOfFirst { it.id == track.id }.takeIf { it >= 0 } ?: 0
        playback.playQueue(queue, index)
        openPlayerForPlayback()
    }

    fun playTracks(tracks: List<Track>, index: Int, origin: PlayOrigin? = null) {
        if (tracks.isEmpty() || index !in tracks.indices) return
        val snapshot = tracks.toList()
        if (listenTogether.requestPlayback(snapshot[index]) { playTracksUnchecked(snapshot, index, origin) }) return
        if (openPlayerIfCurrent(tracks[index])) return
        playTracksUnchecked(tracks, index, origin)
    }

    private fun playTracksUnchecked(tracks: List<Track>, index: Int, origin: PlayOrigin?) {
        val currentKind = _playOrigin.value?.kind
        if (origin != null || currentKind == "folder" || currentKind == "playlist" || currentKind == "album") {
            setPlayOrigin(origin)
        }
        playback.playQueue(tracks, index)
        openPlayerForPlayback()
    }

    fun togglePlayPause() = playback.togglePlayPause()
    fun skipNext() = playback.skipNext()
    fun skipPrevious() = playback.skipPrevious()
    fun playQueueIndex(index: Int) = playback.playQueueIndex(index)
    fun removeQueueIndex(index: Int) = playback.removeQueueIndex(index)
    fun moveQueueItem(from: Int, to: Int) = playback.moveQueueItem(from, to)

    /** 队列面板拖动排序：位置按「播放顺序」计（随机模式下只改随机顺序）。 */
    fun moveQueueInPlayOrder(from: Int, to: Int) = playback.moveInPlayOrder(from, to)

    fun playNext(tracks: List<Track>) {
        if (listenTogether.state.value.room != null && tracks.firstOrNull()?.let { selected -> listenTogether.requestPlayback(selected) { playNext(tracks) } } == true) return
        onlineTracks.value = onlineTracks.value + tracks.filter(Track::isOnline).associateBy(Track::id)
        playback.insertNext(tracks)
        showMessage(if (tracks.size == 1) "将在下一首播放" else "${tracks.size} 首将在接下来播放")
    }

    fun enqueue(tracks: List<Track>) {
        if (listenTogether.state.value.room != null && tracks.firstOrNull()?.let { selected -> listenTogether.requestPlayback(selected) { enqueue(tracks) } } == true) return
        onlineTracks.value = onlineTracks.value + tracks.filter(Track::isOnline).associateBy(Track::id)
        playback.enqueue(tracks)
        showMessage(if (tracks.size == 1) "已加入播放列表" else "已加入 ${tracks.size} 首")
    }
    fun seekTo(positionMs: Long) = playback.seekTo(positionMs)
    fun cycleRepeatMode() = playback.cycleRepeatMode()
    fun toggleShuffle() = playback.toggleShuffle()
    fun setPlaybackSpeed(speed: Float) = playback.setPlaybackSpeed(speed)

    private fun importOptions(): com.olbyine.music.data.ImportOptions {
        val settings = settingsRepository.settings.value
        return com.olbyine.music.data.ImportOptions(
            minDurationMs = settings.importMinDurationSec * 1_000L,
            skipDuplicates = settings.importSkipDuplicates,
        )
    }

    fun importAudio(uris: List<Uri>) {
        if (uris.isEmpty() || importing.value) return
        viewModelScope.launch {
            importing.value = true
            library.loaded.first { it }
            val existingTrackIds = library.tracks.value.mapTo(mutableSetOf()) { it.id }
            val app = getApplication<Application>()
            val names = uris.associateWith { displayNameOf(it) }
            val ncm = uris.filter { names[it].orEmpty().endsWith(".ncm", ignoreCase = true) }
            val plain = uris.filterNot { names[it].orEmpty().endsWith(".ncm", ignoreCase = true) }
            val converted = mutableListOf<Uri>()
            var failed = 0
            ncm.forEachIndexed { index, uri ->
                message.value = "正在转换 NCM ${index + 1}/${ncm.size}"
                val produced = withContext(Dispatchers.IO) { convertNcm(app, uri) }
                if (produced == null) failed += 1 else converted += produced
            }
            val report = library.importAudio(plain + converted, importOptions())
            importing.value = false
            message.value = when {
                ncm.isEmpty() -> report.message + report.errors.firstOrNull()?.let { "：$it" }.orEmpty()
                failed > 0 -> "已转换 ${converted.size} 首 NCM（$failed 首失败）· ${report.message}"
                else -> "已转换 ${converted.size} 首 NCM 到 Download/Olbyine · ${report.message}"
            }
            viewModelScope.launch { enqueueAutomaticLyrics(existingTrackIds) }
            completeMetadata(report.importedIds)
        }
    }

    private fun displayNameOf(uri: Uri): String = runCatching {
        getApplication<Application>().contentResolver
            .query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull().orEmpty()

    fun importFolder(uri: Uri?) {
        if (uri == null || importing.value) return
        viewModelScope.launch {
            importing.value = true
            library.loaded.first { it }
            val existingTrackIds = library.tracks.value.mapTo(mutableSetOf()) { it.id }
            val report = library.importFolder(uri, importOptions())
            importing.value = false
            message.value = report.message + report.errors.firstOrNull()?.let { "：$it" }.orEmpty()
            viewModelScope.launch { enqueueAutomaticLyrics(existingTrackIds) }
            completeMetadata(report.importedIds)
        }
    }

    private val _scanFolders = MutableStateFlow<List<com.olbyine.music.data.MusicLibraryRepository.ScanFolder>>(emptyList())

    val scanFolders: StateFlow<List<com.olbyine.music.data.MusicLibraryRepository.ScanFolder>> = _scanFolders

    fun refreshScanFolders() {
        viewModelScope.launch(Dispatchers.IO) { _scanFolders.value = library.grantedFolders() }
    }

    fun addScanFolder(uri: Uri?) {
        uri ?: return
        viewModelScope.launch(Dispatchers.IO) {
            library.grantFolder(uri)
            _scanFolders.value = library.grantedFolders()
        }
    }

    fun removeScanFolder(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            library.removeFolder(uri)
            _scanFolders.value = library.grantedFolders()
        }
    }

    suspend fun subfolders(treeUri: Uri, documentId: String?) = library.subfolders(treeUri, documentId)

    fun importFolders(targets: List<com.olbyine.music.data.MusicLibraryRepository.ScanTarget>) {
        if (targets.isEmpty() || importing.value) return
        viewModelScope.launch {
            importing.value = true
            library.loaded.first { it }
            val existingTrackIds = library.tracks.value.mapTo(mutableSetOf()) { it.id }
            val report = library.importFolders(targets, importOptions())
            importing.value = false
            message.value = report.message.ifBlank { "没有导入新歌曲" } + report.errors.firstOrNull()?.let { "：$it" }.orEmpty()
            viewModelScope.launch { enqueueAutomaticLyrics(existingTrackIds) }
            completeMetadata(report.importedIds)
        }
    }

    val webDav: com.olbyine.music.data.WebDavRepository get() = app.webDav

    fun importWebDav(server: com.olbyine.music.data.WebDavServer, folderUrl: String) {
        if (importing.value) return
        viewModelScope.launch {
            importing.value = true
            library.loaded.first { it }
            val existingTrackIds = library.tracks.value.mapTo(mutableSetOf()) { it.id }
            val report = library.importWebDav({ onFound -> app.webDav.collectAudio(server, folderUrl, onFound = onFound) }, importOptions())
            importing.value = false
            message.value = report.message.ifBlank { "没有导入新歌曲" } + report.errors.firstOrNull()?.let { "：$it" }.orEmpty()
            viewModelScope.launch { enqueueAutomaticLyrics(existingTrackIds) }
            completeMetadata(report.importedIds)
        }
    }

    fun playWebDav(server: com.olbyine.music.data.WebDavServer, entries: List<com.olbyine.music.data.WebDavEntry>, index: Int) {
        val known = library.tracks.value.associateBy(Track::uri)
        val tracks = entries.map { entry ->
            known[entry.url] ?: run {
                val base = entry.name.substringBeforeLast('.')
                val parts = base.split(Regex("\\s+[-–—]\\s+"), limit = 2)
                Track(
                    id = "dav:" + entry.url.hashCode().toUInt().toString(16) + entry.size.toString(16),
                    uri = entry.url,
                    title = if (parts.size == 2) parts[1].trim() else base,
                    artist = if (parts.size == 2) parts[0].trim() else server.name,
                    album = "WebDAV",
                    durationMs = 0L,
                    displayName = entry.name,
                    mimeType = entry.contentType,
                    sizeBytes = entry.size,
                    coverPath = null,
                    lyrics = null,
                    wordLyrics = null,
                    translationLyrics = null,
                    romanLyrics = null,
                    lyricsSource = null,
                    lyricsFormat = null,
                    lyricsConfidence = null,
                    lyricsInstrumental = false,
                    lyricsLookupAt = 0L,
                    lyricsLookupStatus = null,
                    favorite = false,
                    addedAt = 0L,
                )
            }
        }
        onlineTracks.value = onlineTracks.value + tracks.filter { it.id.startsWith("dav:") }.associateBy(Track::id)
        playTracks(tracks, index)
    }

    private fun cacheDirectories(): List<File> {
        val app = getApplication<Application>()
        return listOf(
            File(app.cacheDir, "external-covers"),
            File(app.cacheDir, "remote-art"),
            File(app.cacheDir, "ncm-lists"),
            File(app.filesDir, "meta"),
            File(app.filesDir, "nim"),
        )
    }

    private fun readableSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = listOf("KB", "MB", "GB")
        var value = bytes / 1024.0
        var index = 0
        while (value >= 1024 && index < units.lastIndex) {
            value /= 1024
            index++
        }
        return "%.1f %s".format(value, units[index])
    }

    suspend fun storedCoverBytes(): Long = withContext(Dispatchers.IO) {
        (getApplication<Application>() as OlbyineApplication).musicLibrary.storedCoverBytes()
    }

    fun clearCopiedCovers(onFreed: (Long) -> Unit) {
        viewModelScope.launch {
            val freed = (getApplication<Application>() as OlbyineApplication).musicLibrary.dropStoredCovers()
            onFreed(freed)
        }
    }

    suspend fun cacheUsageBytes(): Long = withContext(Dispatchers.IO) {
        val motion = runCatching { (getApplication<Application>() as OlbyineApplication).motionCache.cacheSpace }.getOrDefault(0L)
        motion + cacheDirectories().sumOf { dir -> dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
    }

    fun clearCaches() {
        viewModelScope.launch(Dispatchers.IO) {
            val motionFreed = runCatching {
                val cache = (getApplication<Application>() as OlbyineApplication).motionCache
                val before = cache.cacheSpace
                cache.keys.toList().forEach { key -> runCatching { cache.removeResource(key) } }
                (before - cache.cacheSpace).coerceAtLeast(0L)
            }.getOrDefault(0L)
            var freed = motionFreed
            cacheDirectories().forEach { dir ->
                freed += dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                runCatching { dir.deleteRecursively() }
            }
            val text = if (freed > 0L) "已清理 ${readableSize(freed)} 缓存" else "没有需要清理的缓存"
            withContext(Dispatchers.Main) { message.value = text }
        }
    }

    fun rescanLibraryTags() {
        if (importing.value) return
        viewModelScope.launch {
            importing.value = true
            val count = runCatching { library.rescanTags(onlyMissing = false) }.getOrDefault(0)
            runCatching { library.repairMisreadTags() }
            importing.value = false
            message.value = "已重新扫描 $count 首歌曲的曲目信息"
        }
    }

    private var completionJob: Job? = null
    private val completionQueue = java.util.concurrent.ConcurrentLinkedDeque<String>()

    private fun completeMetadata(ids: List<String>, force: Boolean = false) {
        if (ids.isEmpty() || (!force && !settingsRepository.settings.value.autoCompleteMetadata)) return
        completionQueue.addAll(ids)
        if (completionJob?.isActive == true) return
        completionJob = viewModelScope.launch(Dispatchers.IO) {
            val seenArtists = HashSet<String>()
            while (true) {
                val id = completionQueue.pollFirst() ?: break
                val track = library.tracks.value.firstOrNull { it.id == id } ?: continue
                runCatching { completeOne(track, seenArtists) }
                delay(600)
            }
        }
    }

    private suspend fun completeOne(track: Track, seenArtists: MutableSet<String>) {
        val unknownArtist = track.artist.isBlank() || track.artist == "未知艺术家"
        val unknownAlbum = track.album.isBlank() || track.album == "未知专辑"
        val artistKey = track.artist.split(" / ", "/", "、", ";", "&").first().trim()
        val needsArtistInfo = !unknownArtist && artistKey !in seenArtists && metadataRepository.artist(artistKey) == null
        if (track.coverPath != null && !unknownArtist && !unknownAlbum && !needsArtistInfo) return
        val candidates = metadataRepository.search(track.title, track.artist.takeUnless { unknownArtist }.orEmpty(), track.album.takeUnless { unknownAlbum }.orEmpty())
        fun agrees(candidate: MetadataCandidate) = candidateAgrees(track, candidate)
        val best = listOf(MetadataSource.NETEASE, MetadataSource.APPLE, MetadataSource.QQ)
            .firstNotNullOfOrNull { source -> candidates.firstOrNull { it.source == source && agrees(it) } } ?: return
        if (track.coverPath == null && best.coverUrl != null) {
            runCatching { library.setCover(track.id, metadataRepository.downloadCover(best)) }
        }
        if (unknownArtist || unknownAlbum) {
            library.updateMetadata(
                track.id,
                track.title,
                if (unknownArtist) best.artist.ifBlank { track.artist } else track.artist,
                if (unknownAlbum) best.album.ifBlank { track.album } else track.album,
            )
        }
        if (needsArtistInfo || unknownArtist) {
            seenArtists += artistKey
            runCatching {
                metadataRepository.applyDetails(
                    best,
                    localArtist = if (unknownArtist) best.artist else track.artist,
                    localAlbum = if (unknownAlbum) best.album else track.album,
                )
            }
        }
    }

    private fun candidateAgrees(track: Track, candidate: MetadataCandidate): Boolean {
        val n = OnlineMetadataRepository::normalize
        val unknownArtist = track.artist.isBlank() || track.artist == "未知艺术家"
        if (n(candidate.title) != n(track.title) &&
            n(candidate.title.replace(PAREN_SUFFIX_RE, "")) != n(track.title.replace(PAREN_SUFFIX_RE, ""))
        ) return false
        if (!unknownArtist) {
            val local = n(track.artist)
            val remote = n(candidate.artist)
            if (local.isNotBlank() && remote.isNotBlank() && !local.contains(remote) && !remote.contains(local) &&
                candidate.artist.split(" / ", "/", "、", ",").none { local.contains(n(it)) && n(it).length >= 2 }
            ) return false
        }
        val duration = candidate.durationMs
        return duration == null || track.durationMs <= 0 || abs(duration - track.durationMs) <= 8_000
    }

    private val autoDetailsTried = HashSet<String>()

    fun autoDetails(track: Track) {
        if (!autoDetailsTried.add(track.id)) return
        viewModelScope.launch(Dispatchers.IO) {
            val songId = track.id.removePrefix("ncm:").toLongOrNull()?.takeIf { track.id.startsWith("ncm:") }
            if (songId != null) {
                runCatching {
                    val song = netease.song(songId) ?: return@runCatching
                    val candidate = MetadataCandidate(
                        source = MetadataSource.NETEASE,
                        title = song.title,
                        artist = song.artist,
                        album = song.album,
                        coverUrl = song.coverUrl,
                        artistId = song.artistIds.firstOrNull()?.toString(),
                        albumId = song.albumId.takeIf { it > 0 }?.toString(),
                        durationMs = song.durationMs,
                    )
                    metadataRepository.applyDetails(candidate, localArtist = track.artist, localAlbum = track.album)
                }
                return@launch
            }
            runCatching {
                val unknownArtist = track.artist.isBlank() || track.artist == "未知艺术家"
                val unknownAlbum = track.album.isBlank() || track.album == "未知专辑"
                val artistKey = track.artist.split(" / ", "/", "、", ";", "&").first().trim()
                val needArtist = !unknownArtist && metadataRepository.artist(artistKey) == null
                val needAlbum = !unknownAlbum && metadataRepository.album(track.album, track.artist).let { it == null || (it.coverPath == null && it.description.isBlank()) }
                val needCover = !track.isOnline && track.uri.isNotBlank() && track.coverPath == null
                if (!needArtist && !needAlbum && !needCover) return@runCatching
                val candidates = metadataRepository.search(track.title, track.artist.takeUnless { unknownArtist }.orEmpty(), track.album.takeUnless { unknownAlbum }.orEmpty())
                val best = listOf(MetadataSource.NETEASE, MetadataSource.APPLE, MetadataSource.QQ)
                    .firstNotNullOfOrNull { source -> candidates.firstOrNull { it.source == source && candidateAgrees(track, it) } } ?: return@runCatching
                if (needCover && best.coverUrl != null) runCatching { library.setCover(track.id, metadataRepository.downloadCover(best)) }
                if (needArtist || needAlbum) metadataRepository.applyDetails(best, localArtist = track.artist, localAlbum = track.album)
            }
        }
    }
    fun completeLibraryMetadata() {
        val ids = library.tracks.value.filter {
            it.coverPath == null || it.artist == "未知艺术家" || it.album == "未知专辑"
        }.map { it.id }
        if (ids.isEmpty()) {
            message.value = "所有歌曲都有封面和信息"
            return
        }
        message.value = "正在为 ${ids.size} 首歌曲补全封面与信息…"
        completeMetadata(ids, force = true)
    }

    private val _albumRequest = MutableStateFlow<String?>(null)
    val albumRequest: StateFlow<String?> = _albumRequest

    fun openAlbumOf(track: Track) {
        // 专辑会按专辑名合并，key 不一定等于这首歌自己的「专辑名 + 专辑艺术家」，直接找它所在的那张
        _albumRequest.value = buildAlbums(library.tracks.value).firstOrNull { album -> album.tracks.any { it.id == track.id } }?.key
            ?: (OnlineMetadataRepository.normalize(track.album) + "\u0000" + OnlineMetadataRepository.normalize(track.albumOwner))
        collapseNowPlaying()
        navigateTo(AppDestination.LIBRARY)
    }

    fun consumeAlbumRequest() {
        _albumRequest.value = null
    }

    private val _composerRequest = MutableStateFlow<String?>(null)
    val composerRequest: StateFlow<String?> = _composerRequest

    fun openComposerOf(track: Track) {
        openComposerNamed(com.olbyine.music.data.ComposerTags.split(track.composer).firstOrNull().orEmpty())
    }

    fun openComposerNamed(name: String) {
        val composer = name.trim()
        if (composer.isEmpty()) {
            message.value = "这首歌没有作曲人信息"
            return
        }
        _composerRequest.value = composer
        collapseNowPlaying()
        navigateTo(AppDestination.LIBRARY)
    }

    fun consumeComposerRequest() {
        _composerRequest.value = null
    }

    fun deleteTracks(ids: Collection<String>) {
        if (ids.isEmpty()) return
        viewModelScope.launch {
            ids.forEach { playback.removeTrack(it) }
            library.deleteMany(ids)
            message.value = "已从音乐库移除 ${ids.size} 首歌曲"
        }
    }

    fun addTracksToPlaylist(playlistId: String, ids: List<String>) = libraryAction {
        ids.forEach { library.addToPlaylist(playlistId, it) }
        message.value = "已加入歌单（${ids.size} 首）"
    }

    fun importLyrics(uris: List<Uri>, trackId: String? = null) {
        if (uris.isEmpty() || importing.value) return
        viewModelScope.launch {
            importing.value = true
            val report = library.importLyrics(uris, trackId)
            importing.value = false
            message.value = report.message + report.errors.firstOrNull()?.let { "：$it" }.orEmpty()
        }
    }

    fun searchOnlineLyrics(track: Track?) = searchOnlineLyrics(track, LyricsSearchSource.ALL)

    fun searchOnlineLyrics(track: Track?, source: LyricsSearchSource) {
        if (track == null) return
        val query = LyricsMatcher.prepare(track)
        startManualLyricsSearch(track, source, query.title, query.artist)
    }

    fun updateOnlineLyricsQuery(title: String, artist: String) {
        val current = onlineLyrics.value
        if (!current.visible) return
        cancelManualLyricsSearch()
        onlineLyrics.value = current.copy(
            queryTitle = title,
            queryArtist = artist,
            searching = false,
            downloading = false,
            candidates = emptyList(),
            message = null,
        )
    }

    private var lyricsSearchTrack: Track? = null

    private fun lyricsTrack(id: String?): Track? =
        library.tracks.value.firstOrNull { it.id == id } ?: lyricsSearchTrack?.takeIf { it.id == id }

    private fun startManualLyricsSearch(track: Track, source: LyricsSearchSource, title: String, artist: String) {
        cancelManualLyricsSearch()
        lyricsSearchTrack = track
        val request = manualLyricsRequest
        onlineLyrics.value = OnlineLyricsUiState(
            trackId = track.id,
            visible = true,
            selectedSource = source,
            queryTitle = title,
            queryArtist = artist,
            searching = title.trim().isNotBlank(),
            message = if (title.trim().isBlank()) "请输入歌曲名后搜索" else null,
        )
        if (title.trim().isBlank()) return
        manualLyricsJob = viewModelScope.launch {
            try {
                val result = onlineLyricsRepository.match(
                    track = track,
                    includeCandidates = true,
                    forceSearch = true,
                    source = source,
                    searchTitle = title,
                    searchArtist = artist,
                )
                if (!isCurrentManualLyricsRequest(request, track.id, source)) return@launch
                if (source == LyricsSearchSource.ALL && library.tracks.value.any { it.id == track.id }) {
                    library.markLyricsLookup(track.id, result.status.storageValue)
                    if (!isCurrentManualLyricsRequest(request, track.id, source)) return@launch
                }
                val choices = (listOfNotNull(result.selected) + result.candidates)
                    .distinctBy(LyricsCandidate::id)
                val statusMessage = when {
                    choices.isNotEmpty() -> null
                    result.status == LyricsMatchStatus.UPSTREAM_ERROR && source == LyricsSearchSource.AMLL ->
                        "AMLL 歌词库暂时不可用，请稍后重试"
                    result.status == LyricsMatchStatus.UPSTREAM_ERROR && source == LyricsSearchSource.UNILYRIC ->
                        "UniLyric 歌词源暂时不可用，请检查网络后重试"
                    result.status == LyricsMatchStatus.UPSTREAM_ERROR ->
                        "歌词服务暂时不可用，请检查网络后重试"
                    source == LyricsSearchSource.AMLL -> "AMLL 歌词库没有找到结果，可修改歌曲名重试"
                    source == LyricsSearchSource.UNILYRIC -> "UniLyric 支持的歌词源没有找到结果，可修改歌曲名重试"
                    source == LyricsSearchSource.APPLE_MUSIC && !app.appleMusic.settings.value.hasUserToken ->
                        "需要先在 设置 → Apple Music 里填写 media-user-token（需要有效订阅）"
                    source == LyricsSearchSource.APPLE_MUSIC -> "Apple Music 没有这首歌的歌词"
                    source == LyricsSearchSource.QQ_MUSIC -> "QQ 音乐没有找到这首歌的歌词，可修改歌曲名重试"
                    source == LyricsSearchSource.NETEASE -> "网易云没有找到这首歌的歌词，可修改歌曲名重试"
                    source == LyricsSearchSource.KUGOU -> "酷狗没有找到这首歌的歌词，可修改歌曲名重试"
                    else -> "没有找到匹配度足够的歌词"
                }
                onlineLyrics.value = onlineLyrics.value.copy(
                    searching = false,
                    candidates = choices,
                    message = statusMessage,
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                if (!isCurrentManualLyricsRequest(request, track.id, source)) return@launch
                onlineLyrics.value = onlineLyrics.value.copy(
                    searching = false,
                    candidates = emptyList(),
                    message = when (source) {
                        LyricsSearchSource.AMLL -> "AMLL 歌词库搜索失败：${error.message ?: "网络错误"}"
                        LyricsSearchSource.UNILYRIC -> "UniLyric 搜索失败：${error.message ?: "网络错误"}"
                        LyricsSearchSource.ALL -> "在线歌词搜索失败：${error.message ?: "网络错误"}"
                        LyricsSearchSource.APPLE_MUSIC -> "Apple Music 歌词获取失败：${error.message ?: "网络错误"}"
                        LyricsSearchSource.QQ_MUSIC -> "QQ 音乐搜索失败：${error.message ?: "网络错误"}"
                        LyricsSearchSource.NETEASE -> "网易云搜索失败：${error.message ?: "网络错误"}"
                        LyricsSearchSource.KUGOU -> "酷狗搜索失败：${error.message ?: "网络错误"}"
                    },
                )
            }
        }
    }

    fun selectOnlineLyricsSource(source: LyricsSearchSource) {
        val current = onlineLyrics.value
        if (!current.visible || current.selectedSource == source) return
        val track = lyricsTrack(current.trackId)
        if (track != null) startManualLyricsSearch(track, source, current.queryTitle, current.queryArtist)
        else {
            cancelManualLyricsSearch()
            onlineLyrics.value = current.copy(
                selectedSource = source,
                searching = false,
                candidates = emptyList(),
                message = "歌曲已从音乐库移除",
            )
        }
    }

    fun retryOnlineLyrics() {
        val current = onlineLyrics.value
        val track = lyricsTrack(current.trackId)
        if (track != null) startManualLyricsSearch(track, current.selectedSource, current.queryTitle, current.queryArtist)
        else if (current.visible) onlineLyrics.value = current.copy(
            searching = false,
            candidates = emptyList(),
            message = "歌曲已从音乐库移除",
        )
    }

    fun applyOnlineLyrics(candidate: LyricsCandidate) {
        val current = onlineLyrics.value
        val trackId = current.trackId ?: return
        if (!current.visible || current.searching || current.downloading ||
            current.candidates.none { it.id == candidate.id }
        ) return
        cancelManualLyricsSearch()
        val request = manualLyricsRequest
        onlineLyrics.value = current.copy(downloading = true, message = "正在下载歌词…")
        manualDownloadJob = viewModelScope.launch {
            try {
                val resolved = if (candidate.source == "amll-ttml" && candidate.wordLyrics.isBlank()) {
                    onlineLyricsRepository.downloadAmllCandidate(candidate)
                } else candidate
                if (!isCurrentManualLyricsRequest(request, trackId, current.selectedSource)) return@launch
                if (library.tracks.value.any { it.id == trackId }) {
                    library.storeLyrics(trackId, resolved.toStoredLyrics())
                } else if (_externalLyrics.value.nowPlaying?.key == trackId) {
                    val document = withContext(Dispatchers.Default) {
                        LyricsParser.parseBundle(resolved.lyrics, resolved.wordLyrics, resolved.translationLyrics, resolved.romanLyrics)
                            .copy(rawTtml = listOf(resolved.wordLyrics, resolved.lyrics).firstOrNull { TTML_ROOT.containsMatchIn(it) }, trackId = trackId)
                    }
                    _externalLyrics.value = _externalLyrics.value.copy(document = document, searching = false, message = null)
                } else {
                    app.lyricsHub.setOverride(trackId, resolved.toStoredLyrics())
                }
                if (!isCurrentManualLyricsRequest(request, trackId, current.selectedSource)) return@launch
                onlineLyrics.value = OnlineLyricsUiState()
                message.value = "已使用${candidate.source.displaySource()}歌词"
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                if (!isCurrentManualLyricsRequest(request, trackId, current.selectedSource)) return@launch
                onlineLyrics.value = onlineLyrics.value.copy(
                    downloading = false,
                    message = "歌词下载或保存失败：${error.message ?: "网络错误"}，可重试或选择其他结果",
                )
            }
        }
    }

    fun dismissOnlineLyricsCandidates() {
        cancelManualLyricsSearch()
        onlineLyrics.value = OnlineLyricsUiState()
    }

    private fun cancelManualLyricsSearch() {
        manualLyricsRequest++
        manualLyricsJob?.cancel()
        manualLyricsJob = null
        manualDownloadJob?.cancel()
        manualDownloadJob = null
    }

    private fun isCurrentManualLyricsRequest(request: Long, trackId: String, source: LyricsSearchSource): Boolean {
        val current = onlineLyrics.value
        return request == manualLyricsRequest && current.visible && current.trackId == trackId &&
            current.selectedSource == source
    }

    val navidrome: com.olbyine.music.data.NavidromeClient get() = app.navidrome

    fun playNavidrome(
        songs: List<com.olbyine.music.data.NdSong>,
        index: Int,
        shuffle: Boolean,
        origin: PlayOrigin? = null,
    ) {
        if (songs.isEmpty()) return
        setPlayOrigin(origin)
        val tracks = runCatching { songs.map(app.navidrome::toTrack) }.getOrElse {
            showMessage(it.message ?: "无法播放")
            return
        }
        onlineTracks.value = onlineTracks.value + tracks.associateBy(Track::id)
        if (!shuffle && tracks.getOrNull(index)?.let { openPlayerIfCurrent(it) } == true) return
        if (shuffle) playback.setPlayMode(true, playback.state.value.repeatMode)
        playback.playQueue(tracks, if (shuffle) tracks.indices.random() else index)
    }

    fun toggleFavorite(track: Track) {
        val lxFavoriteId = com.olbyine.music.data.LxTrackRouting.favoriteId(track.id, track.uri)
        if (lxFavoriteId != null) {
            val source = if (lxFavoriteId < 0L) "wy" else "kw"
            val songId = if (lxFavoriteId < 0L) -lxFavoriteId else lxFavoriteId
            val known = _kuwo.value.results.firstOrNull { it.mediaId == track.id }
                ?: _kuwo.value.collection?.songs?.firstOrNull { it.mediaId == track.id }
                ?: _kuwo.value.mine.asSequence().flatMap { it.songs.asSequence() }.firstOrNull { it.mediaId == track.id }
            val song = known ?: com.olbyine.music.data.KuwoSong(
                id = songId,
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.durationMs,
                coverUrl = track.artworkUrl ?: track.coverPath,
                albumId = 0L,
                source = source,
            )
            toggleLxFavorite(song)
            return
        }
        if (track.id.startsWith("nd:")) {
            val flipped = track.copy(favorite = !track.favorite)
            onlineTracks.value = onlineTracks.value + (track.id to flipped)
            viewModelScope.launch {
                runCatching { app.navidrome.setStarred(track.id.removePrefix("nd:"), flipped.favorite) }.onFailure {
                    onlineTracks.value = onlineTracks.value + (track.id to track)
                    showMessage(it.message ?: "收藏失败")
                }
            }
            return
        }
        if (track.id.startsWith("sc:")) {
            track.id.removePrefix("sc:").toLongOrNull()?.let { id -> toggleSoundCloudLike(id) }
            return
        }
        if (track.id.startsWith("kg:")) {
            toggleKugouFavoriteTrack(track)
            return
        }
        if (track.isOnline) {
            track.id.removePrefix("ncm:").toLongOrNull()?.let { id -> toggleNeteaseLike(id) }
            return
        }
        viewModelScope.launch { library.setFavorite(track.id, !track.favorite) }
    }

    private val netease get() = app.netease
    private var neteaseJob: Job? = null
    private var loginJob: Job? = null

    init {
        viewModelScope.launch {
            netease.account.collect { account -> _netease.value = _netease.value.copy(account = account) }
        }
        viewModelScope.launch {
            netease.liked.collect { liked -> _netease.value = _netease.value.copy(liked = liked) }
        }
        if (netease.signedIn) viewModelScope.launch {
            runCatching { netease.refreshAccount() }
            loadNeteasePlaylists()
        }
    }

    fun loadNeteasePlaylists() {
        if (!netease.signedIn) return
        neteaseJob?.cancel()
        _netease.value = _netease.value.copy(loading = true, message = null)
        neteaseJob = viewModelScope.launch {
            try {
                val lists = netease.playlists()
                val liked = runCatching { netease.likedIds() }.getOrDefault(_netease.value.liked)
                _netease.value = _netease.value.copy(loading = false, playlists = lists, liked = liked)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _netease.value = _netease.value.copy(loading = false, message = error.message ?: "读取歌单失败，请检查网络")
            }
        }
    }

    val soundCloud: com.olbyine.music.data.SoundCloudClient get() = app.soundCloud

    fun playSoundCloud(
        tracks: List<com.olbyine.music.data.ScTrack>,
        index: Int,
        shuffle: Boolean = false,
        origin: PlayOrigin? = null,
    ) {
        setPlayOrigin(origin)
        val chosen = tracks.getOrNull(index)
        val playable = tracks.filter { it.streamable }
        if (playable.isEmpty()) {
            message.value = "这些曲目在 SoundCloud 上不能播放"
            return
        }
        val ordered = if (shuffle) playable.shuffled() else playable
        val queue = ordered.map { it.toTrack() }
        onlineTracks.value = onlineTracks.value + queue.associateBy(Track::id)
        val start = if (shuffle) 0 else chosen?.let { pick -> ordered.indexOfFirst { it.id == pick.id } }?.coerceAtLeast(0) ?: 0
        playTracks(queue, start)
    }
    val neteaseClient: com.olbyine.music.data.NeteaseClient get() = app.netease

    fun openNeteasePlaylist(playlist: com.olbyine.music.data.NeteasePlaylistSummary) {
        val cached = playlist.kind == com.olbyine.music.data.NeteaseCollectionKind.PLAYLIST ||
            playlist.kind == com.olbyine.music.data.NeteaseCollectionKind.CHART
        openNeteaseCollection(playlist, cached)
    }

    fun openNeteaseCollection(
        playlist: com.olbyine.music.data.NeteasePlaylistSummary,
        cached: Boolean = false,
    ) {
        _netease.value = _netease.value.copy(openPlaylist = playlist, songs = emptyList(), songsLoading = true, songsPartial = false, message = null, localMatches = emptyMap())
        neteaseJob?.cancel()
        neteaseJob = viewModelScope.launch {
            neteasePlaylistPage(playlist, cached).collect { page ->
                val now = _netease.value
                if (now.openPlaylist?.id != playlist.id) return@collect
                _netease.value = now.copy(
                    openPlaylist = page.openPlaylist,
                    songs = page.songs,
                    songsLoading = page.songsLoading,
                    songsPartial = page.songsPartial,
                    localMatches = page.localMatches,
                    message = page.message ?: now.message,
                )
            }
        }
    }

    /** 歌单内容：先出缓存，再逐批读在线的，同时匹配本地已有的歌。流媒体主页和「歌单管理」打开的歌单共用这一份 */
    fun neteasePlaylistPage(
        playlist: com.olbyine.music.data.NeteasePlaylistSummary,
        cached: Boolean = true,
    ): kotlinx.coroutines.flow.Flow<NeteaseUiState> {
        var page = NeteaseUiState(openPlaylist = playlist, songsLoading = true)
        return kotlinx.coroutines.flow.flow {
            page = NeteaseUiState(openPlaylist = playlist, songsLoading = true)
            emit(page)
            val matched = HashMap<Long, String>()
            suspend fun match(songs: List<com.olbyine.music.data.NeteaseSong>): Map<Long, String> {
                val fresh = songs.filter { it.id !in matched }
                if (fresh.isNotEmpty()) {
                    val more = withContext(Dispatchers.Default) {
                        matchSongs(fresh.map { RemoteSong(it.id.toString(), it.title, it.artists, it.album, it.durationMs, it.coverUrl) }, library.tracks.value)
                            .mapKeys { it.key.toLong() }
                    }
                    matched.putAll(more)
                }
                return songs.mapNotNull { song -> matched[song.id]?.let { song.id to it } }.toMap()
            }
            val saved = if (cached) netease.cachedSongs(playlist.id) else null
            if (!saved.isNullOrEmpty()) {
                page = page.copy(songs = saved, songsLoading = false, localMatches = match(saved))
                emit(page)
            }
            var best = saved.orEmpty()
            netease.collectionStream(playlist).collect { batch ->
                if (!batch.complete && batch.songs.size < best.size) return@collect
                best = batch.songs
                val summary = batch.summary.copy(
                    kind = playlist.kind,
                    liked = playlist.liked || batch.summary.liked,
                    own = playlist.own,
                    name = batch.summary.name.ifBlank { playlist.name },
                    coverUrl = batch.summary.coverUrl ?: playlist.coverUrl,
                )
                page = page.copy(
                    openPlaylist = summary,
                    songs = batch.songs,
                    songsLoading = false,
                    songsPartial = batch.songs.size < summary.trackCount,
                    localMatches = match(batch.songs),
                )
                emit(page)
            }
            page = page.copy(songsPartial = false)
            emit(page)
        }.catch { error ->
            emit(page.copy(songsLoading = false, songsPartial = false, message = error.message ?: "读取歌单失败"))
        }
    }

    /** 从歌单移出后，当前打开的列表里也跟着去掉 */
    fun dropNeteaseSongs(ids: List<Long>) {
        val gone = ids.toHashSet()
        _netease.value = _netease.value.let { now -> now.copy(songs = now.songs.filter { it.id !in gone }) }
    }

    fun pausePlayback() = playback.pause()

    private fun convertNcm(app: Application, source: Uri): Uri? {
        val resolver = app.contentResolver
        val temp = File(app.cacheDir, "ncm-${UUID.randomUUID()}.tmp")
        val display = runCatching {
            resolver.query(source, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull().orEmpty()
        return try {
            val result = temp.outputStream().use { out ->
                resolver.openInputStream(source)?.use { input -> com.olbyine.music.data.NcmDecoder.decode(input, out) }
                    ?: return null
            }
            val extension = if (result.format == "mp3") "mp3" else "flac"
            val mime = if (extension == "mp3") "audio/mpeg" else "audio/flac"
            com.olbyine.music.data.AudioTagWriter.write(
                temp,
                extension,
                com.olbyine.music.data.AudioTags(
                    title = result.title,
                    artist = result.artist,
                    album = result.album,
                    albumArtist = result.albumArtist,
                    trackNumber = result.trackNumber,
                    year = result.year,
                    cover = result.cover,
                ),
            )
            val baseName = buildString {
                val title = result.title.trim()
                val artist = result.artist.trim()
                if (title.isNotEmpty()) {
                    append(title)
                    if (artist.isNotEmpty()) append(" - ").append(artist)
                } else {
                    append(display.removeSuffix(".ncm").ifBlank { "Olbyine" })
                }
            }.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120).ifBlank { "Olbyine" }
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, "$baseName.$extension")
                put(android.provider.MediaStore.Downloads.MIME_TYPE, mime)
                put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "Download/Olbyine")
                put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
            }
            val expectedBytes = temp.length()
            val target = resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            val written = runCatching {
                resolver.openOutputStream(target)?.use { out -> temp.inputStream().use { it.copyTo(out, 128 * 1024) } } ?: 0L
            }.getOrDefault(0L)
            values.clear()
            values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(target, values, null, null)
            if (written <= 0L || written != expectedBytes) {
                runCatching { resolver.delete(target, null, null) }
                null
            } else {
                target
            }
        } catch (error: Throwable) {
            null
        } finally {
            temp.delete()
        }
    }

    data class SleepTimerUiState(
        val open: Boolean = false,
        val remainingMs: Long = 0L,
        val minutes: Int = 0,
        val customSeconds: Long = 0L,
        val endOfTrack: Boolean = false,
    ) {
        val active: Boolean get() = remainingMs > 0L || endOfTrack
    }

    private val _sleepTimer = MutableStateFlow(SleepTimerUiState())
    val sleepTimer: StateFlow<SleepTimerUiState> = _sleepTimer
    private var sleepJob: Job? = null
    private val sleepNotifier = com.olbyine.music.playback.SleepTimerNotifier(application.applicationContext).also {
        it.onCancel { if (_sleepTimer.value.active) clearSleepTimer() }
    }

    fun openSleepTimer() {
        _sleepTimer.value = _sleepTimer.value.copy(open = true)
    }

    fun closeSleepTimer() {
        _sleepTimer.value = _sleepTimer.value.copy(open = false)
    }

    fun setSleepTimer(minutes: Int) = setSleepTimer(minutes * 60L)

    fun setSleepTimer(totalSeconds: Long) {
        val seconds = totalSeconds.coerceAtLeast(1L)
        sleepJob?.cancel()
        val total = seconds * 1000L
        val endsAt = System.currentTimeMillis() + total
        val preset = if (seconds % 60L == 0L) (seconds / 60L).toInt() else 0
        _sleepTimer.value = SleepTimerUiState(
            open = true,
            remainingMs = total,
            minutes = preset.takeIf { it in listOf(15, 30, 45, 60, 90) } ?: 0,
            customSeconds = if (preset == 0) seconds else 0L,
        )
        sleepJob = viewModelScope.launch {
            while (true) {
                val left = endsAt - System.currentTimeMillis()
                if (left <= 0L) break
                _sleepTimer.value = _sleepTimer.value.copy(remainingMs = left)
                delay(1000L)
            }
            _sleepTimer.value = SleepTimerUiState()
            sleepNotifier.hide()
            playback.pause()
            message.value = "定时关闭：已暂停播放"
        }
        sleepNotifier.showCountdown(endsAt)
        message.value = "将在 ${sleepLabel(seconds)} 后暂停播放"
    }

    private fun sleepLabel(seconds: Long): String {
        val h = seconds / 3600L
        val m = seconds % 3600L / 60L
        val s = seconds % 60L
        return buildList {
            if (h > 0L) add("$h 小时")
            if (m > 0L) add("$m 分钟")
            if (s > 0L) add("$s 秒")
        }.joinToString(" ")
    }

    fun setSleepTimerEndOfTrack() {
        sleepJob?.cancel()
        val startId = uiState.value.currentTrack?.id
        _sleepTimer.value = SleepTimerUiState(open = true, endOfTrack = true)
        sleepNotifier.showEndOfTrack(uiState.value.currentTrack?.title)
        message.value = "本曲结束后暂停播放"
        sleepJob = viewModelScope.launch {
            playback.state.map { it.currentMediaId }.distinctUntilChanged().collect { mediaId ->
                if (mediaId != null && mediaId != startId) {
                    playback.pause()
                    _sleepTimer.value = SleepTimerUiState()
                    sleepNotifier.hide()
                    message.value = "定时关闭：本曲已结束，已暂停播放"
                    sleepJob?.cancel()
                }
            }
        }
    }

    fun clearSleepTimer() {
        sleepJob?.cancel()
        sleepJob = null
        _sleepTimer.value = SleepTimerUiState()
        sleepNotifier.hide()
        message.value = "已关闭定时关闭"
    }

    fun addNeteaseSongToPlaylist(playlist: com.olbyine.music.data.NeteasePlaylistSummary, songId: Long) {
        viewModelScope.launch {
            try {
                val added = netease.addToPlaylist(playlist.id, listOf(songId))
                message.value = if (added) "已收藏到「${playlist.name}」" else "这首歌已经在「${playlist.name}」里了"
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                message.value = error.message ?: "收藏失败"
            }
        }
    }

    /** 歌单多选「收藏歌单」：把选中的多首歌一起加入网易云歌单（与播放页长按喜欢 →「收藏到歌单」同一条通路）。 */
    fun addNeteaseSongsToPlaylist(playlist: com.olbyine.music.data.NeteasePlaylistSummary, songIds: List<Long>) {
        val ids = songIds.distinct()
        if (ids.isEmpty()) return
        viewModelScope.launch {
            try {
                val added = netease.addToPlaylist(playlist.id, ids)
                message.value = when {
                    added -> "已收藏 ${ids.size} 首到「${playlist.name}」"
                    ids.size == 1 -> "这首歌已经在「${playlist.name}」里了"
                    else -> "这些歌已经在「${playlist.name}」里了"
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                message.value = error.message ?: "收藏失败"
            }
        }
    }

    private val likeCounts = java.util.concurrent.ConcurrentHashMap<String, Long>()

    suspend fun streamLikeCount(track: Track): Long? {
        likeCounts[track.id]?.let { return it }
        val count = when {
            track.id.startsWith("ncm:") -> track.id.removePrefix("ncm:").toLongOrNull()?.let { netease.redCount(it) }
            track.id.startsWith("sc:") -> track.id.removePrefix("sc:").toLongOrNull()?.let { id ->
                runCatching { app.soundCloud.trackInfo(id).first.track.likeCount }.getOrNull()
            }
            else -> null
        } ?: return null
        likeCounts[track.id] = count
        return count
    }

    suspend fun neteaseAlbumIdOf(track: Track): Long? {
        val songId = track.id.removePrefix("ncm:").toLongOrNull()?.takeIf { track.id.startsWith("ncm:") } ?: return null
        return runCatching { netease.song(songId)?.albumId?.takeIf { it > 0 } }.getOrNull()
    }

    suspend fun neteaseMvOf(track: Track): Long {
        val songId = track.id.removePrefix("ncm:").toLongOrNull()?.takeIf { track.id.startsWith("ncm:") } ?: return 0
        return runCatching { netease.song(songId)?.mvId ?: 0 }.getOrDefault(0)
    }

    suspend fun neteaseArtistIdsOf(track: Track): List<Long> {
        val songId = track.id.removePrefix("ncm:").toLongOrNull()?.takeIf { track.id.startsWith("ncm:") } ?: return emptyList()
        return runCatching { netease.song(songId)?.artistIds.orEmpty() }.getOrDefault(emptyList())
    }

    fun closeNeteasePlaylist() {
        neteaseJob?.cancel()
        _netease.value = _netease.value.copy(openPlaylist = null, songs = emptyList(), songsLoading = false)
    }

    fun playNeteaseSongs(
        songs: List<com.olbyine.music.data.NeteaseSong>,
        index: Int,
        shuffle: Boolean = false,
        source: String? = null,
        startMs: Long = 0L,
        page: NeteaseUiState = _netease.value,
    ) = playNeteaseQueue(songs, index, shuffle, source, startMs, openPlayer = true, guardCurrent = true, page = page)


    private fun playNeteaseQueue(
        songs: List<com.olbyine.music.data.NeteaseSong>,
        index: Int,
        shuffle: Boolean,
        source: String?,
        startMs: Long,
        openPlayer: Boolean,
        guardCurrent: Boolean,
        page: NeteaseUiState = _netease.value,
    ) {

        val state = page
        val online = settingsRepository.settings.value.neteaseOnline
        val local = library.tracks.value.associateBy(Track::id)
        val chosen = songs.getOrNull(index) ?: return
        val lx = lxCanPlayNetease()
        fun route(song: com.olbyine.music.data.NeteaseSong): Track? =
            state.localMatches[song.id]?.let(local::get)
                ?: song.takeIf { online && !it.unavailable }?.toTrack()
                ?: song.takeIf { lx }?.lxTrack()
        val selectedRoute = route(chosen)
        if (selectedRoute == null) {
            message.value = "这首歌曲暂时无法播放"
            return
        }
        val queue = songs.mapNotNull(::route)
        if (queue.isEmpty()) {
            message.value = if (online) "这些歌曲都无法播放" else "在线播放已关闭，本地曲库里也没有这些歌曲"
            return
        }
        val start = queue.indexOfFirst { it.id == selectedRoute.id }.takeIf { it >= 0 } ?: return
        fun playResolved() {
            onlineTracks.value = onlineTracks.value + queue.filter(Track::isOnline).associateBy(Track::id)
            if (guardCurrent && !shuffle && openPlayerIfCurrent(queue[start])) return
            if (shuffle && !uiState.value.playback.shuffleEnabled) playback.toggleShuffle()
            _activeCollection.value = source
            setPlayOrigin(
                source?.let { key ->
                    val parts = key.split(":")
                    if (parts.size >= 3) {
                        val open = state.openPlaylist
                        PlayOrigin(
                            kind = parts[0] + ":" + parts[1],
                            id = parts[2],
                            title = open?.name.orEmpty(),
                            cover = open?.coverUrl,
                        )
                    } else null
                },
            )
            activeQueueIds = if (source == null) emptySet() else queue.map(Track::id).toSet()
            activeSongByTrack = if (source == null) emptyMap() else songs.mapNotNull { song ->
                (state.localMatches[song.id] ?: com.olbyine.music.data.NeteaseSong.trackId(song.id)).let { it to song.id }
            }.toMap()
            activeCollectionAt = System.currentTimeMillis()
            persistActiveCollection()
            playback.playQueue(queue, if (shuffle) queue.indices.random() else start)
            if (startMs > 1_000L) viewModelScope.launch {
                delay(700)
                playback.seekTo(startMs)
            }
            if (openPlayer) openPlayerForPlayback()
        }
        val push = queue[start].takeIf { com.olbyine.music.data.ListenTogetherProtocol.isNeteaseStream(it.id, it.uri) }
            ?: chosen.takeIf { !it.unavailable }?.toTrack()
        if (listenTogether.requestPlayback(push ?: queue[start], ::playResolved)) return
        playResolved()
    }

    fun resumeNeteaseCollection(
        key: String,
        songs: List<com.olbyine.music.data.NeteaseSong>,
        page: NeteaseUiState = _netease.value,
    ) {
        val point = _collectionResume.value[key] ?: return
        if (songs.isEmpty()) return
        val index = songs.indexOfFirst { it.id == point.songId }
        if (index < 0) playNeteaseSongs(songs, 0, source = key, page = page)
        else playNeteaseSongs(songs, index, source = key, startMs = point.positionMs, page = page)
    }

    fun toggleNeteaseLike(id: Long) {
        val liked = id in _netease.value.liked
        _netease.value = _netease.value.copy(liked = if (liked) _netease.value.liked - id else _netease.value.liked + id)
        viewModelScope.launch {
            try {
                netease.setLiked(id, !liked)
                message.value = if (liked) "已从「我喜欢的音乐」移除" else "已添加到「我喜欢的音乐」"
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _netease.value = _netease.value.copy(liked = if (liked) _netease.value.liked + id else _netease.value.liked - id)
                message.value = error.message ?: "操作失败"
            }
        }
    }

    private val _soundCloudLiked = MutableStateFlow<Set<Long>>(emptySet())
    val soundCloudLiked: StateFlow<Set<Long>> = _soundCloudLiked
    private var soundCloudLikedLoaded = false

    fun loadSoundCloudLiked() {
        if (soundCloudLikedLoaded || !app.soundCloud.signedIn) return
        soundCloudLikedLoaded = true
        viewModelScope.launch {
            runCatching { app.soundCloud.likedIds() }
                .onSuccess { _soundCloudLiked.value = it }
                .onFailure { soundCloudLikedLoaded = false }
        }
    }

    fun toggleSoundCloudLike(id: Long) {
        if (!app.soundCloud.signedIn) {
            message.value = "请先登录 SoundCloud"
            return
        }
        val liked = id in _soundCloudLiked.value
        _soundCloudLiked.value = if (liked) _soundCloudLiked.value - id else _soundCloudLiked.value + id
        viewModelScope.launch {
            try {
                app.soundCloud.setLiked(id, !liked)
                message.value = if (liked) "已取消 SoundCloud 喜欢" else "已添加到 SoundCloud 喜欢"
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _soundCloudLiked.value = if (liked) _soundCloudLiked.value + id else _soundCloudLiked.value - id
                message.value = error.message ?: "操作失败"
            }
        }
    }

    fun playNeteaseSong(id: Long, startMs: Long = 0L) {
        viewModelScope.launch {
            try {
                val songs = netease.songDetails(listOf(id))
                if (songs.isEmpty()) error("找不到这首歌")
                playNeteaseSongs(songs, 0)
                if (startMs > 1_000 && listenTogether.state.value.room == null) {
                    delay(600)
                    playback.seekTo(startMs)
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                message.value = error.message ?: "无法播放"
            }
        }
    }

    fun openNeteaseTarget(target: com.olbyine.music.data.NeteaseTarget) {
        when (target) {
            is com.olbyine.music.data.NeteaseTarget.Song -> playNeteaseSong(target.id)
            is com.olbyine.music.data.NeteaseTarget.Playlist -> openNeteasePlaylist(
                com.olbyine.music.data.NeteasePlaylistSummary(target.id, "歌单", null, 0, "", liked = false, own = false),
            )
            is com.olbyine.music.data.NeteaseTarget.Album -> openNeteasePlaylist(
                com.olbyine.music.data.NeteasePlaylistSummary(target.id, "专辑", null, 0, "", liked = false, own = false, kind = com.olbyine.music.data.NeteaseCollectionKind.ALBUM),
            )
            else -> Unit
        }
    }

    suspend fun neteaseSongIdOf(track: Track): Long? {
        if (track.id.startsWith("ncm:")) return track.id.removePrefix("ncm:").toLongOrNull()
        neteaseIdCache[track.id]?.let { return it.takeIf { id -> id > 0 } }
        val found = runCatching {
            val n = OnlineMetadataRepository::normalize
            fun bare(value: String) = n(value.replace(PAREN_SUFFIX_RE, ""))
            val unknownArtist = track.artist.isBlank() || track.artist == "未知艺术家"
            val firstArtist = track.artist.split(" / ", "/", "、", ";", "&", ",").first().trim()
            val queries = listOfNotNull(if (unknownArtist) null else "${track.title} $firstArtist", track.title, track.album.takeIf { it.isNotBlank() && it != "未知专辑" }?.let { "${track.title} $it" })
            for (query in queries) {
                val songs = runCatching { netease.search(query, 1).songs }.getOrDefault(emptyList())
                val match = songs.firstOrNull { song ->
                    if (bare(song.title) != bare(track.title) && n(song.title) != n(track.title)) return@firstOrNull false
                    if (!com.olbyine.music.data.SongVersion.sameVersion(song.title, track.title)) return@firstOrNull false
                    val artistOk = unknownArtist || song.artists.any { a -> n(a).isNotBlank() && (n(track.artist).contains(n(a)) || n(a).contains(n(firstArtist))) }
                    val durationOk = track.durationMs > 0 && song.durationMs > 0 && kotlin.math.abs(song.durationMs - track.durationMs) <= 3_000
                    val albumOk = track.album.isNotBlank() && n(song.album) == n(track.album)
                    artistOk || durationOk || albumOk
                }
                if (match != null) return@runCatching match.id
            }
            null
        }.getOrNull()
        neteaseIdCache[track.id] = found ?: 0L
        return found
    }

    private val neteaseIdCache = java.util.concurrent.ConcurrentHashMap<String, Long>()


    fun saveNeteasePlaylistLocally(state: NeteaseUiState = _netease.value) {
        val playlist = state.openPlaylist ?: return
        val ids = state.songs.mapNotNull { state.localMatches[it.id] }.distinct()
        if (ids.isEmpty()) {
            message.value = "本地曲库里没有这个歌单的歌曲"
            return
        }
        viewModelScope.launch {
            runCatching { library.createPlaylistWithTracks("网易云 · ${playlist.name}".take(80), ids) }
                .onSuccess { message.value = "已创建本地歌单（${ids.size}/${state.songs.size} 首）" }
                .onFailure { message.value = "创建歌单失败：${it.message ?: "未知错误"}" }
        }
    }

    fun openNeteaseLogin() {
        _netease.value = _netease.value.copy(login = NeteaseLoginUiState(busy = true))
        startQrLogin()
    }

    fun refreshNeteaseQr() = startQrLogin()

    private fun startQrLogin() {
        loginJob?.cancel()
        loginJob = viewModelScope.launch {
            try {
                val key = netease.qrKey()
                updateLogin { NeteaseLoginUiState(qrContent = netease.qrContent(key), status = com.olbyine.music.data.QrLoginStatus(com.olbyine.music.data.QrLoginState.WAITING)) }
                while (true) {
                    delay(2_000)
                    val status = netease.qrStatus(key)
                    updateLogin { it.copy(status = status) }
                    when (status.state) {
                        com.olbyine.music.data.QrLoginState.CONFIRMED -> {
                            finishLogin()
                            return@launch
                        }
                        com.olbyine.music.data.QrLoginState.EXPIRED, com.olbyine.music.data.QrLoginState.ERROR -> return@launch
                        else -> Unit
                    }
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                updateLogin { it.copy(busy = false, error = error.message ?: "网络错误") }
            }
        }
    }

    private fun updateLogin(transform: (NeteaseLoginUiState) -> NeteaseLoginUiState) {
        val current = _netease.value.login ?: return
        _netease.value = _netease.value.copy(login = transform(current))
    }

    fun signInNeteaseWithCookie(raw: String) {
        loginJob?.cancel()
        updateLogin { it.copy(busy = true, error = null) }
        loginJob = viewModelScope.launch {
            try {
                netease.signInWithCookie(raw)
                finishLogin()
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                updateLogin { it.copy(busy = false, error = error.message ?: "登录失败") }
            }
        }
    }

    private fun finishLogin() {
        _netease.value = _netease.value.copy(login = null)
        message.value = "已登录网易云音乐" + (netease.account.value?.nickname?.let { "：$it" } ?: "")
        loadNeteasePlaylists()
    }

    fun closeNeteaseLogin() {
        loginJob?.cancel()
        _netease.value = _netease.value.copy(login = null)
    }

    fun signOutNetease() {
        netease.signOut()
        android.webkit.CookieManager.getInstance().removeAllCookies(null)
        _netease.value = NeteaseUiState()
        message.value = "已退出网易云音乐"
    }

    fun updateMetadata(track: Track, title: String, artist: String, album: String) {
        viewModelScope.launch { library.updateMetadata(track.id, title, artist, album, edited = true) }
    }

    private var composerJob: Job? = null

    fun startComposerEnrichment() {
        if (composerJob?.isActive == true) return
        composerJob = viewModelScope.launch {
            library.composerScanDone.first { it }
            val buffer = LinkedHashMap<String, Pair<String, String?>>()
            val deferred = HashSet<String>()
            while (isActive) {
                if (!netease.signedIn) {
                    delay(20_000)
                    continue
                }
                val pending = library.tracks.value.filter { track -> track.composer == null && !track.isOnline }
                if (pending.isEmpty()) {
                    if (buffer.isNotEmpty()) {
                        library.setComposers(buffer.toMap())
                        buffer.clear()
                    }
                    delay(20_000)
                    continue
                }
                var looked = 0
                for (track in pending) {
                    if (!netease.signedIn || !isActive) break
                    if (track.id in deferred) continue
                    val songId = runCatching { neteaseSongIdOf(track) }.getOrNull()
                    val facts = if (songId != null && songId > 0) {
                        withContext(Dispatchers.IO) { runCatching { netease.songFacts(songId) }.getOrNull() }.orEmpty()
                    } else emptyList()
                    if (songId != null && songId > 0 && facts.isEmpty()) {
                        deferred += track.id
                        continue
                    }
                    val credit = facts.firstOrNull { it.first == "作曲" }?.second?.takeIf(String::isNotBlank)?.trim().orEmpty()
                    val label = facts.firstOrNull { it.first == "歌手" }?.second?.takeIf(String::isNotBlank)
                        ?.substringBefore(" / ")?.trim()?.takeIf(String::isNotEmpty)
                        ?: track.artist
                    buffer[track.id] = label to credit
                    looked++
                    if (buffer.size >= 12) {
                        library.setComposers(buffer.toMap())
                        buffer.clear()
                        delay(240)
                    } else {
                        delay(140)
                    }
                    if (looked % 60 == 0) delay(1_200)
                }
                if (buffer.isNotEmpty()) {
                    library.setComposers(buffer.toMap())
                    buffer.clear()
                }
                delay(5_000)
            }
        }
    }

    fun deleteTrack(track: Track) {
        viewModelScope.launch {
            playback.removeTrack(track.id)
            library.delete(track.id)
            message.value = "已从音乐库移除「${track.title}」"
        }
    }

    fun setThemeMode(mode: ThemeMode) = settingsRepository.setThemeMode(mode)
    fun setLyricFontSize(value: Float) = settingsRepository.setLyricFontSize(value)
    fun setLyricLineGap(value: Float) = settingsRepository.setLyricLineGap(value)
    fun setLyricOpacity(value: Float) = settingsRepository.setLyricInactiveOpacity(value)
    fun setLyricOffset(value: Long) = settingsRepository.setLyricOffsetMs(value)

    fun setLyricAlignPosition(value: Float) = settingsRepository.setLyricAlignPosition(value)
    fun setHapticsEnabled(value: Boolean) = settingsRepository.setHapticsEnabled(value)
    fun setStatusBarLyricsEnabled(value: Boolean) = settingsRepository.setStatusBarLyricsEnabled(value)
    fun setAutomaticLyricsEnabled(value: Boolean) = settingsRepository.setAutomaticLyricsEnabled(value)

    fun showMessage(text: String) {
        message.value = text
    }

    fun consumeMessage() {
        message.value = null
    }

    private fun persistResumePoints() {
        val rows = org.json.JSONObject()
        _collectionResume.value.forEach { (key, point) ->
            rows.put(
                key,
                org.json.JSONObject()
                    .put("songId", point.songId)
                    .put("title", point.title)
                    .put("positionMs", point.positionMs)
                    .put("at", point.at),
            )
        }
        savedPlayback.edit().putString(KEY_RESUME_POINTS, rows.toString()).apply()
    }

    private fun readResumePoints(): Map<String, CollectionResumePoint> {
        val raw = savedPlayback.getString(KEY_RESUME_POINTS, null)?.takeIf(String::isNotBlank) ?: return emptyMap()
        return runCatching {
            val rows = org.json.JSONObject(raw)
            rows.keys().asSequence().mapNotNull { key ->
                val row = rows.optJSONObject(key) ?: return@mapNotNull null
                val songId = row.optLong("songId", 0L)
                if (songId <= 0L) return@mapNotNull null
                key to CollectionResumePoint(
                    songId = songId,
                    title = row.optString("title"),
                    positionMs = row.optLong("positionMs", 0L),
                    at = row.optLong("at", 0L),
                )
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun persistActiveCollection() {
        val key = _activeCollection.value
        val editor = savedPlayback.edit()
        if (key == null) {
            editor.remove(KEY_ACTIVE_COLLECTION).remove(KEY_ACTIVE_QUEUE).remove(KEY_ACTIVE_SONG_MAP).apply()
            return
        }
        val map = org.json.JSONObject()
        activeSongByTrack.forEach { (track, song) -> map.put(track, song) }
        editor.putString(KEY_ACTIVE_COLLECTION, key)
            .putString(KEY_ACTIVE_QUEUE, activeQueueIds.joinToString(","))
            .putString(KEY_ACTIVE_SONG_MAP, map.toString())
            .apply()
    }

    private fun readActiveCollection() {
        val key = savedPlayback.getString(KEY_ACTIVE_COLLECTION, null)?.takeIf(String::isNotBlank) ?: return
        _activeCollection.value = key
        activeQueueIds = savedPlayback.getString(KEY_ACTIVE_QUEUE, null)
            ?.split(',')
            ?.filter(String::isNotBlank)
            ?.toSet()
            .orEmpty()
        activeSongByTrack = runCatching {
            val raw = savedPlayback.getString(KEY_ACTIVE_SONG_MAP, null)?.takeIf(String::isNotBlank) ?: return@runCatching emptyMap()
            val rows = org.json.JSONObject(raw)
            rows.keys().asSequence().mapNotNull { track -> rows.optLong(track, 0L).takeIf { it > 0L }?.let { track to it } }.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun restorePlaybackQueue() {
        _playOrigin.value = readPersistedOrigin()
        viewModelScope.launch {
            playback.state.filter { it.connected }.first()
            if (playback.state.value.mediaItemCount != 0) return@launch
            val savedId = savedPlayback.getString(KEY_MEDIA_ID, null) ?: return@launch
            val stored = decodeQueue(savedPlayback.getString(KEY_QUEUE_JSON, null))
            val byId = library.tracks.value.associateBy(Track::id)
            val restored = stored.map { byId[it.id] ?: it }
            if (restored.isEmpty()) return@launch
            onlineTracks.value = onlineTracks.value + restored.filter(Track::isOnline).associateBy(Track::id)
            val index = restored.indexOfFirst { it.id == savedId }
            if (index < 0) return@launch
            playback.restoreQueue(restored, index, savedPlayback.getLong(KEY_POSITION, 0L))
        }
    }

    private fun persistPlaybackPosition() {
        viewModelScope.launch {
            var lastQueueSignature = ""
            playback.state.collect { state ->
                val id = state.currentMediaId ?: return@collect
                val editor = savedPlayback.edit().putString(KEY_MEDIA_ID, id)
                val signature = state.queueIds.joinToString(",")
                if (signature != lastQueueSignature) {
                    val known = onlineTracks.value + library.tracks.value.associateBy(Track::id)
                    val queue = state.queueIds.mapNotNull(known::get)
                    if (queue.isNotEmpty()) {
                        editor.putString(KEY_QUEUE_JSON, encodeQueue(queue))
                        lastQueueSignature = signature
                    }
                }
                if (state.positionMs > 0L) editor.putLong(KEY_POSITION, state.positionMs)
                editor.apply()
            }
        }
        viewModelScope.launch {
            playback.positionUpdates(2_000L).collect { position ->
                savedPlayback.edit().putLong(KEY_POSITION, position).apply()
            }
        }
    }

    private fun encodeQueue(tracks: List<Track>): String {
        val rows = org.json.JSONArray()
        tracks.forEach { track ->
            rows.put(
                org.json.JSONObject()
                    .put("id", track.id)
                    .put("uri", track.uri)
                    .put("title", track.title)
                    .put("artist", track.artist)
                    .put("album", track.album)
                    .put("durationMs", track.durationMs)
                    .put("displayName", track.displayName)
                    .put("mimeType", track.mimeType)
                    .put("sizeBytes", track.sizeBytes)
                    .put("coverPath", track.coverPath)
                    .put("favorite", track.favorite)
                    .put("addedAt", track.addedAt)
                    .put("folderId", track.folderId)
                    .put("folderPath", track.folderPath)
                    .put("trackNumber", track.trackNumber)
                    .put("discNumber", track.discNumber)
                    .put("year", track.year)
                    .put("albumArtist", track.albumArtist)
                    .put("sampleRate", track.sampleRate)
                    .put("bitsPerSample", track.bitsPerSample)
                    .put("bitrate", track.bitrate)
                    .put("artworkUrl", track.artworkUrl),
            )
        }
        return rows.toString()
    }

    private fun decodeQueue(raw: String?): List<Track> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val rows = org.json.JSONArray(raw)
            (0 until rows.length()).mapNotNull { index ->
                val row = rows.optJSONObject(index) ?: return@mapNotNull null
                val id = row.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
                val uri = row.optString("uri").takeIf(String::isNotBlank) ?: return@mapNotNull null
                Track(
                    id = id,
                    uri = uri,
                    title = row.optString("title"),
                    artist = row.optString("artist"),
                    album = row.optString("album"),
                    durationMs = row.optLong("durationMs"),
                    displayName = row.optString("displayName"),
                    mimeType = row.optString("mimeType").takeIf(String::isNotBlank),
                    sizeBytes = row.optLong("sizeBytes"),
                    coverPath = row.optString("coverPath").takeIf(String::isNotBlank),
                    lyrics = null,
                    wordLyrics = null,
                    translationLyrics = null,
                    romanLyrics = null,
                    lyricsSource = null,
                    lyricsFormat = null,
                    lyricsConfidence = null,
                    lyricsInstrumental = false,
                    lyricsLookupAt = 0L,
                    lyricsLookupStatus = null,
                    favorite = row.optBoolean("favorite"),
                    addedAt = row.optLong("addedAt"),
                    folderId = row.optString("folderId").takeIf(String::isNotBlank),
                    folderPath = row.optString("folderPath").takeIf(String::isNotBlank),
                    trackNumber = row.optInt("trackNumber"),
                    discNumber = row.optInt("discNumber"),
                    year = row.optInt("year"),
                    albumArtist = row.optString("albumArtist").takeIf(String::isNotBlank),
                    sampleRate = row.optInt("sampleRate"),
                    bitsPerSample = row.optInt("bitsPerSample"),
                    bitrate = row.optInt("bitrate"),
                    artworkUrl = row.optString("artworkUrl").takeIf(String::isNotBlank),
                )
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun enqueueAutomaticLyrics(existingTrackIds: Set<String>) {
        if (!settingsRepository.settings.value.automaticLyricsEnabled) return
        val newTracks = library.tracks.value.filter { it.id !in existingTrackIds && needsAutomaticLyrics(it) }
        newTracks.forEach { track ->
            if (automaticAttempts.add(track.id)) automaticLyricsQueue.send(track.id)
        }
    }

    private fun processAutomaticLyricsQueue() {
        viewModelScope.launch {
            for (trackId in automaticLyricsQueue) {
                val repair = trackId in lyricsRepair
                if (repair) {
                    delay(AUTOMATIC_LYRICS_START_DELAY_MS)
                } else {
                    settingsRepository.settings.first { it.automaticLyricsEnabled }
                    delay(AUTOMATIC_LYRICS_START_DELAY_MS)
                    if (!settingsRepository.settings.value.automaticLyricsEnabled) {
                        automaticAttempts.remove(trackId)
                        continue
                    }
                }
                val track = library.tracks.value.firstOrNull { it.id == trackId } ?: continue
                if (track.id in lyricsRepair || needsAutomaticLyrics(track, ignoreQueued = true)) {
                    lyricsRepair.remove(trackId)
                    automaticMatch(track)
                }
                delay(AUTOMATIC_LYRICS_INTERVAL_MS)
            }
        }
    }

    private fun observeArtworkColors() {
        viewModelScope.launch {
            combine(library.tracks, playback.state, _externalLyrics, onlineTracks) { tracks, player, external, online ->
                val listening = external.visible && external.nowPlaying != null
                if (listening) {
                    external.nowPlaying.let { ArtworkRequest(it.key, external.artworkPath) }
                } else {
                    val mediaId = player.currentMediaId ?: return@combine null
                    val local = tracks.firstOrNull { it.id == mediaId }
                    val onlineTrack = online[mediaId]
                    val fullCover = player.currentArtwork?.takeIf { it.startsWith("file://") }?.let { Uri.parse(it).path }
                    val embedded = local?.uri?.substringBefore("#cue=")?.let {
                        if (it.startsWith("content://") || it.startsWith("file://")) "embedded:$it" else null
                    }
                    val path = local?.coverPath ?: onlineTrack?.coverPath?.takeIf(String::isNotBlank) ?: fullCover ?: embedded
                    val url = path?.takeIf { it.startsWith("http", true) } ?: currentOnlineCoverUrl(mediaId)
                    ArtworkRequest(mediaId, path ?: url)
                }
            }.distinctUntilChanged().collectLatest { artwork ->
                artworkColors.value = artworkPaletteRepository.colorsFor(
                    seed = artwork?.trackId,
                    coverPath = artwork?.coverPath,
                )
            }
        }
    }

    private fun currentOnlineCoverUrl(mediaId: String): String? {
        val id = mediaId.substringAfter(':', "")
        if (id.isBlank()) return null
        return when {
            mediaId.startsWith("ncm:") -> _netease.value.songs.firstOrNull { it.id.toString() == id }?.coverUrl
            mediaId.startsWith("kw:") -> _kuwo.value.results.firstOrNull { it.id.toString() == id }?.coverUrl
            else -> onlineTracks.value[mediaId]?.coverPath
        }
    }

    private fun Track.jsonOnlyLyrics(): Boolean {
        if (hasLyrics) return false
        return listOfNotNull(lyrics, wordLyrics).any { text ->
            val raw = text.trim()
            raw.isNotEmpty() && (raw.first() == '{' || raw.first() == '[')
        }
    }

    private fun needsAutomaticLyrics(track: Track, ignoreQueued: Boolean = false): Boolean {
        if (track.hasLyrics) return false
        if (!ignoreQueued && track.id in automaticAttempts) return false
        if (track.lyricsLookupAt == 0L) return true
        val retryAfter = when (track.lyricsLookupStatus) {
            LyricsMatchStatus.NOT_FOUND.storageValue -> NOT_FOUND_RETRY_MS
            LyricsMatchStatus.UPSTREAM_ERROR.storageValue -> UPSTREAM_RETRY_MS
            else -> Long.MAX_VALUE
        }
        return System.currentTimeMillis() - track.lyricsLookupAt >= retryAfter
    }

    private suspend fun automaticMatch(track: Track) {
        try {
            val result = onlineLyricsRepository.match(track, includeCandidates = false)
            val selected = result.selected
            if (result.status == LyricsMatchStatus.MATCHED && selected != null) {
                library.storeLyrics(track.id, selected.toStoredLyrics())
            } else {
                library.markLyricsLookup(track.id, result.status.storageValue)
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            library.markLyricsLookup(track.id, LyricsMatchStatus.UPSTREAM_ERROR.storageValue)
        }
    }

    private fun queueTrack(id: String, meta: com.olbyine.music.playback.QueueMeta?): Track {
        val title = meta?.title?.takeIf(String::isNotBlank) ?: id.substringAfterLast(':')
        val artwork = meta?.artwork
        return Track(
            id = id,
            uri = meta?.uri.orEmpty(),
            title = title,
            artist = meta?.artist?.takeIf(String::isNotBlank) ?: "未知艺术家",
            album = meta?.album?.takeIf(String::isNotBlank) ?: "未知专辑",
            durationMs = meta?.durationMs ?: 0L,
            displayName = title,
            mimeType = null,
            sizeBytes = 0L,
            coverPath = artwork?.takeIf { it.startsWith("file://") }?.let { Uri.parse(it).path },
            lyrics = null,
            wordLyrics = null,
            translationLyrics = null,
            romanLyrics = null,
            lyricsSource = null,
            lyricsFormat = null,
            lyricsConfidence = null,
            lyricsInstrumental = false,
            lyricsLookupAt = 0L,
            lyricsLookupStatus = null,
            favorite = false,
            addedAt = 0L,
            artworkUrl = artwork?.takeIf { it.startsWith("http") },
        )
    }

    private fun playerTrack(id: String, player: PlaybackState): Track? {
        val title = player.currentTitle?.takeIf(String::isNotBlank) ?: return null
        val artwork = player.currentArtwork
        return Track(
            id = id,
            uri = player.currentUri.orEmpty(),
            title = title,
            artist = player.currentArtist?.takeIf(String::isNotBlank) ?: "未知艺术家",
            album = player.currentAlbum?.takeIf(String::isNotBlank) ?: "未知专辑",
            durationMs = player.durationMs,
            displayName = title,
            mimeType = null,
            sizeBytes = 0L,
            coverPath = artwork?.takeIf { it.startsWith("file://") }?.let { Uri.parse(it).path },
            lyrics = null,
            wordLyrics = null,
            translationLyrics = null,
            romanLyrics = null,
            lyricsSource = null,
            lyricsFormat = null,
            lyricsConfidence = null,
            lyricsInstrumental = false,
            lyricsLookupAt = 0L,
            lyricsLookupStatus = null,
            favorite = false,
            addedAt = 0L,
            artworkUrl = artwork?.takeIf { it.startsWith("http") },
        )
    }

    private fun sortTracks(tracks: List<Track>, sort: LibrarySortMode, descending: Boolean = sort.defaultDescending): List<Track> {
        val comparator: Comparator<Track> = when (sort) {
            LibrarySortMode.TITLE -> compareBy<Track> { SortKeys.of(it.title) }.thenBy { it.id }
            LibrarySortMode.ARTIST -> compareBy<Track> { SortKeys.of(it.artist) }.thenBy { SortKeys.of(it.title) }
            LibrarySortMode.ALBUM -> compareBy<Track> { SortKeys.of(it.album) }.then(AlbumOrder)
            LibrarySortMode.RECENT -> compareBy<Track> { it.addedAt }.thenBy { it.id }
            // 改过信息的排前面（越近改的越靠前），没改过的按导入时间
            LibrarySortMode.EDITED -> compareBy<Track> { it.editedAt }.thenBy { it.addedAt }.thenBy { it.id }
            LibrarySortMode.PLAYS -> compareBy<Track> { it.playCount }.thenBy { it.lastPlayedAt }.thenBy { SortKeys.of(it.title) }
            LibrarySortMode.TRACK_NUMBER -> compareBy<Track> { SortKeys.of(it.albumOwner) }.thenBy { SortKeys.of(it.album) }.then(AlbumOrder)
        }
        return tracks.sortedWith(if (descending) comparator.reversed() else comparator)
    }

    private fun buildAlbums(tracks: List<Track>): List<com.olbyine.music.data.Album> =
        tracks.filterNot { it.isOnline }
            .groupBy { OnlineMetadataRepository.normalize(it.album) }
            .flatMap { (title, songs) ->
                val unknown = title.isEmpty() || songs.first().album == "未知专辑"
                // 没有专辑名的歌仍按歌手分开，免得所有「未知专辑」挤成一张
                if (unknown) songs.groupBy { OnlineMetadataRepository.normalize(it.albumOwner) }.values.toList()
                else splitSameTitle(songs)
            }
            .map { songs ->
                val ordered = songs.sortedWith(AlbumOrder)
                val head = ordered.first()
                val owners = ordered.map { it.albumOwner }.filter(String::isNotBlank)
                val explicit = ordered.mapNotNull { it.albumArtist?.takeIf(String::isNotBlank) }
                val artist = when {
                    owners.distinctBy(OnlineMetadataRepository::normalize).size <= 1 -> owners.firstOrNull() ?: head.albumOwner
                    explicit.isNotEmpty() -> explicit.groupingBy { it }.eachCount().maxBy { it.value }.key
                    else -> owners.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.let { counts ->
                        if (counts.size > 1 && counts[0].value == counts[1].value) "群星" else counts[0].key
                    }
                }
                com.olbyine.music.data.Album(
                    key = OnlineMetadataRepository.normalize(head.album) + "\u0000" + OnlineMetadataRepository.normalize(artist),
                    title = head.album,
                    artist = artist,
                    year = ordered.firstNotNullOfOrNull { it.year.takeIf { year -> year > 0 } } ?: 0,
                    tracks = ordered,
                )
            }
            .groupBy { it.key }.map { (_, same) ->
                if (same.size == 1) same[0] else same[0].copy(tracks = same.flatMap { it.tracks }.sortedWith(AlbumOrder))
            }
            .sortedWith(compareBy<com.olbyine.music.data.Album> { it.title == "未知专辑" }.thenBy { SortKeys.of(it.title) })

    /**
     * 同名专辑的歌默认合并成一张；只有每首歌都明确写了专辑艺术家、且彼此既不同名又没有共同歌手时才分开
     * （例如两张不同歌手的《Greatest Hits》）。合辑、feat. 歌曲、没填专辑艺术家的歌都会并到一起。
     */
    private fun splitSameTitle(songs: List<Track>): List<List<Track>> {
        if (songs.size <= 1) return listOf(songs)
        val norm = OnlineMetadataRepository::normalize
        fun artists(track: Track) = track.artist.split(" / ", "/", "、", ";", " & ", ",", " feat. ", " ft. ").map { norm(it) }.filter(String::isNotEmpty).toSet()
        val explicit = songs.map { it.albumArtist?.takeIf(String::isNotBlank)?.let(norm) }
        if (explicit.any { it == null } || explicit.distinct().size <= 1) return listOf(songs)
        val parent = IntArray(songs.size) { it }
        fun find(i: Int): Int { var x = i; while (parent[x] != x) { parent[x] = parent[parent[x]]; x = parent[x] }; return x }
        val names = songs.map(::artists)
        for (i in songs.indices) for (j in i + 1 until songs.size) {
            if (explicit[i] == explicit[j] || names[i].any(names[j]::contains)) parent[find(i)] = find(j)
        }
        return songs.indices.groupBy(::find).values.map { group -> group.map(songs::get) }
    }

    private data class TransientState(
        val lyricsVisible: Boolean,
        val importing: Boolean,
        val onlineLyrics: OnlineLyricsUiState,
        val message: String?,
        val artworkColors: List<Int>,
    )

    private data class LibraryCore(
        val tracks: List<Track>,
        val streamed: List<Track>,
        val tracksById: Map<String, Track>,
        val keys: Map<String, TrackSortKeys>,
        val loaded: Boolean,
        val playlists: List<Playlist>,
        val player: PlaybackState,
        val usb: UsbBitPerfectState,
        val settings: UserSettings,
    )

    private data class IndexedTracks(
        val tracks: List<Track>,
        val streamed: List<Track>,
        val byId: Map<String, Track>,
        val keys: Map<String, TrackSortKeys>,
        val loaded: Boolean,
    )

    private data class LibrarySelection(
        val view: LibraryViewMode,
        val sort: LibrarySortMode,
        val folder: String?,
        val playlist: String?,
        val desc: Boolean,
        val custom: Boolean = false,
    )

    private data class SortSelection(
        val sort: LibrarySortMode,
        val folder: String?,
        val playlist: String?,
        val desc: Boolean,
    )

    private data class ArtworkRequest(
        val trackId: String,
        val coverPath: String?,
    )

    private fun String.displaySource(): String = when (this) {
        "lrclib" -> "LRCLIB"
        "netease" -> "网易云"
        "qqmusic" -> "QQ 音乐"
        "kugou" -> "酷狗"
        "amll-ttml" -> "AMLL"
        "applemusic" -> "Apple Music"
        "meting" -> "Meting"
        "wwoyun" -> "Wwoyun"
        "lrcapi" -> "LrcApi"
        else -> this
    }

    private companion object {
        const val KEY_MEDIA_ID = "media_id"
        const val KEY_POSITION = "position"
        const val KEY_QUEUE = "queue"
    const val KEY_QUEUE_JSON = "queue_json"
    const val KEY_ORIGIN_KIND = "origin_kind"
    const val KEY_ORIGIN_ID = "origin_id"
    const val KEY_ORIGIN_TITLE = "origin_title"
    const val KEY_ORIGIN_COVER = "origin_cover"
    const val KEY_RESUME_POINTS = "resume_points"
    const val KEY_ACTIVE_COLLECTION = "active_collection"
    const val KEY_ACTIVE_QUEUE = "active_queue_ids"
    const val KEY_ACTIVE_SONG_MAP = "active_song_map"
        const val KEY_VIEW_MODE = "view_mode"
        const val KEY_SORT_MODE = "sort_mode"
        const val KEY_SORT_DESC = "sort_desc"
        const val KEY_SORT_CUSTOM = "sort_custom"
        const val NOT_FOUND_RETRY_MS = 6 * 60 * 60_000L
        const val UPSTREAM_RETRY_MS = 30 * 60_000L
        const val AUTOMATIC_LYRICS_START_DELAY_MS = 2_000L
        const val AUTOMATIC_LYRICS_INTERVAL_MS = 1_500L
        const val MAX_FONT_BYTES = 256L * 1024 * 1024
        val TTML_ROOT = Regex("<(?:\\w+:)?tt(?:\\s|>)", RegexOption.IGNORE_CASE)
    }
}

/** 仅在字段存在且非 null 时返回长整型值（区分 0 与缺失）。 */
private fun org.json.JSONObject.longOrNull(key: String): Long? =
    if (has(key) && !isNull(key)) runCatching { optLong(key) }.getOrNull() else null

