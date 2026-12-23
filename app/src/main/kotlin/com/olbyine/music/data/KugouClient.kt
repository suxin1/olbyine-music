package com.olbyine.music.data

import com.olbyine.music.diagnostics.VerboseLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 酷狗在线音源客户端：所有请求都打到进程内的本地 API 服务
 * （[KugouServerManager] 管理的 `libkugou_server.so`，`127.0.0.1:<随机端口>`）。
 *
 * 约定：
 * - 每次请求前先 [KugouServerManager.awaitReady]，未就绪快速失败，绝不打到旧端口；
 * - 连接类错误（服务不可达）会通知服务管理器触发退避重连；4xx/5xx 属于业务错误，不触发；
 * - 已登录时带 `Authorization: token=..;userid=..[;vip_token=..]` 并强制绕过服务端 2 分钟
 *   apicache（缓存 key 不含 token，否则跨账号串号）；`/images` 不带鉴权也不带 dfid；
 * - 登录失效（20017 / 20018 / status=2）会标记 [KugouAuth] 过期，由 UI 提示重新登录。
 */
class KugouClient(
    private val server: KugouServerManager,
    private val auth: KugouAuth,
) {
    companion object {
        private const val TAG = "KugouClient"
        /** 播放地址解析总预算：超时抛 IOException，避免 ExoPlayer 长时间挂起。 */
        private const val PLAY_BUDGET_MS = 45_000L
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** 设备指纹（`/register/dev` 下发），写操作与部分接口依赖它保持稳定。 */
    @Volatile
    private var dfid: String? = null
    private val deviceMutex = Mutex()

    // ==================== 搜索 ====================

    /** 搜索歌曲。 */
    suspend fun search(query: String, page: Int = 1, pageSize: Int = 30): List<KugouSong> {
        if (query.isBlank()) return emptyList()
        ensureDevice()
        val json = get(
            "/search",
            mapOf(
                "keywords" to query,
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "type" to "song",
            ),
        ) ?: return emptyList()
        return KugouSong.parseSearch(json)
    }

    // ==================== 歌词（本地服务优先） ====================

    /**
     * 搜索歌词候选（`/search/lyric`）。本地服务端会转发到 `lyrics.kugou.com/v1/search`，
     * 参数与 md3Music 对齐：`man=yes` 才会返回含翻译 / 罗马音的完整候选。
     */
    suspend fun searchLyrics(
        hash: String? = null,
        keywords: String? = null,
        durationMs: Long? = null,
        albumAudioId: String? = null,
    ): List<KugouLyricCandidate> {
        if (hash.isNullOrBlank() && keywords.isNullOrBlank()) return emptyList()
        val params = buildMap {
            put("man", "yes")
            hash?.takeIf(String::isNotBlank)?.let { put("hash", it.lowercase()) }
            keywords?.takeIf(String::isNotBlank)?.let { put("keywords", it) }
            durationMs?.takeIf { it > 0 }?.let { put("duration", it.toString()) }
            albumAudioId?.takeIf(String::isNotBlank)?.let { put("album_audio_id", it) }
        }
        val json = get("/search/lyric", params, allowNonOk = true) ?: return emptyList()
        return KugouLyricCandidate.parseList(json)
    }

    /**
     * 取歌词正文（`/lyric?fmt=krc&decode=1`）。本地服务端已把 KRC 解密并写入
     * `decodeContent`；`content` 作为密文兜底由调用方自行解密。
     */
    suspend fun fetchLyric(
        lyricId: String,
        accesskey: String? = null,
        fmt: String = "krc",
    ): KugouLyricPayload? {
        if (lyricId.isBlank()) return null
        val params = buildMap {
            put("id", lyricId)
            put("fmt", fmt)
            put("decode", "1")
            accesskey?.takeIf(String::isNotBlank)?.let { put("accesskey", it) }
        }
        return get("/lyric", params, allowNonOk = true)?.let(KugouLyricPayload::fromJson)
    }

    // ==================== 播放地址 ====================

    /**
     * 取播放地址：按 [KugouQuality.downgradeChain] 逐级尝试，跳过空地址与试听片段；
     * 有 `vip_token` 时每一级优先走 `/song/url/new`（读取 VIP 凭证拿完整音质），失败回落 `/song/url`；
     * 全部拿不到完整地址时才退回试听片段（未登录时用 `free_part=1` 兜底）。
     *
     * 整体有 45s 预算；`errcode=20028` 会重新注册设备后重试一次，仍失败抛「需要二次验证」；
     * 登录失效（20018）时会标记账号过期。
     *
     * @throws IOException 服务未就绪、超时或所有档位都没有可用地址。
     */
    suspend fun playUrl(
        hash: String,
        quality: String = KugouQuality.STANDARD,
        albumId: String? = null,
        albumAudioId: String? = null,
    ): KugouPlayUrl {
        if (hash.isBlank()) throw IOException("无效的酷狗歌曲")
        ensureDevice()
        ensureAuthLoaded()
        val verifyRequired = AtomicBoolean(false)
        val result = withTimeoutOrNull(PLAY_BUDGET_MS) {
            resolvePlayUrl(hash, quality, albumId, albumAudioId, verifyRequired)
        }
        if (result != null) return result
        if (verifyRequired.get()) throw IOException("酷狗要求二次验证，请稍后重试")
        throw IOException("酷狗解析播放地址超时，请检查网络后重试")
    }

    private suspend fun resolvePlayUrl(
        hash: String,
        quality: String,
        albumId: String?,
        albumAudioId: String?,
        verifyRequired: AtomicBoolean,
    ): KugouPlayUrl? {
        var trial: KugouPlayUrl? = null
        val vipTokenPresent = !auth.state.value.vipToken.isNullOrBlank()
        for (level in KugouQuality.downgradeChain(quality)) {
            var result: KugouPlayUrl? = null
            if (vipTokenPresent) {
                result = requestUrlNew(hash, level, albumId, albumAudioId)
            }
            if (result == null) {
                result = requestPlayUrl(hash, level, albumId, albumAudioId, retryOnVerify = true, verifyRequired = verifyRequired)
            }
            if (result == null || result.url.isBlank()) continue
            if (result.isTrial) {
                if (trial == null) trial = result
                continue
            }
            return result
        }
        if (trial == null) {
            // 已收藏无版权歌曲兜底：ppage_id=356753938（收藏页）可解锁已收藏歌曲的完整音源。
            // 与 md3Music getSongUrlWithFallback 对齐，必须放在 free_part 试听之前，
            // 否则试听 URL 会抢先返回 30s 片段。
            val unlocked = requestPlayUrl(
                hash, KugouQuality.STANDARD, albumId, albumAudioId,
                retryOnVerify = true, ppageId = "356753938", verifyRequired = verifyRequired,
            )
            if (unlocked != null && unlocked.url.isNotBlank() &&
                (unlocked.fileSize == 0L || unlocked.fileSize >= TRIAL_FILE_SIZE)
            ) {
                return unlocked.copy(isTrial = false)
            }
        }
        if (trial == null && !vipTokenPresent) {
            // 未登录 / 无 VIP 凭证：最后才主动要 free_part=1 的试听片段
            val free = requestPlayUrl(
                hash, KugouQuality.STANDARD, albumId, albumAudioId,
                retryOnVerify = true, freePart = true, verifyRequired = verifyRequired,
            )
            if (free != null && free.url.isNotBlank()) {
                trial = free.copy(isTrial = true)
            }
        }
        if (trial != null) {
            VerboseLog.w(TAG, "$hash 只有试听片段可播")
            return trial
        }
        if (verifyRequired.get()) throw IOException("酷狗要求二次验证，请稍后重试")
        throw IOException("酷狗没有返回可用的播放地址")
    }

    /** `/song/url/new`（v6/priv_url）：读取 Authorization 里的 vip_token；不满足 VIP 条件时返回 null 回落 `/song/url`。 */
    private suspend fun requestUrlNew(
        hash: String,
        quality: String,
        albumId: String?,
        albumAudioId: String?,
    ): KugouPlayUrl? {
        val params = buildMap {
            put("hash", hash.lowercase())
            put("quality", quality)
            albumId?.takeIf(String::isNotBlank)?.let { put("album_id", it) }
            albumAudioId?.takeIf(String::isNotBlank)?.let { put("album_audio_id", it) }
        }
        val json = get("/song/url/new", params, noCache = true, allowNonOk = true) ?: return null
        val data = extractData(json) ?: return null
        checkExpired(data)
        val result = KugouPlayUrl.fromJson(data, quality)
        if (result.url.isBlank()) return null
        // priv_status 0 表示酷狗没认 VIP，返回的是试听/包月片段；字段缺失按 0 处理（与上游客户端一致）
        if (data.longOf("priv_status") == 0L) return null
        val failProcess = data.optJSONArray("fail_process")
        if (failProcess != null && failProcess.length() > 0) return null
        if (result.isTrial || (result.fileSize in 1 until TRIAL_FILE_SIZE)) return null
        return result
    }

    /** `/song/url`：普通播放地址接口。 */
    private suspend fun requestPlayUrl(
        hash: String,
        quality: String,
        albumId: String?,
        albumAudioId: String?,
        retryOnVerify: Boolean,
        freePart: Boolean = false,
        ppageId: String? = null,
        verifyRequired: AtomicBoolean,
    ): KugouPlayUrl? {
        val params = buildMap {
            put("hash", hash.lowercase())
            put("quality", quality)
            albumId?.takeIf(String::isNotBlank)?.let { put("album_id", it) }
            albumAudioId?.takeIf(String::isNotBlank)?.let { put("album_audio_id", it) }
            if (freePart) put("free_part", "1")
            ppageId?.takeIf(String::isNotBlank)?.let { put("ppage_id", it) }
        }
        val json = get("/song/url", params, allowNonOk = true) ?: return null
        val data = extractData(json) ?: return null
        checkExpired(data)
        if (data.longOf("errcode") == 20028L) {
            verifyRequired.set(true)
            // 设备指纹失效：重新注册后只重试一次，避免死循环
            if (!retryOnVerify) return null
            registerDevice()
            return requestPlayUrl(
                hash, quality, albumId, albumAudioId,
                retryOnVerify = false, freePart = freePart, ppageId = ppageId,
                verifyRequired = verifyRequired,
            )
        }
        return KugouPlayUrl.fromJson(data, quality)
    }

    // ==================== 歌手 ====================

    /** 按名字搜索歌手（`/search/artist`）：给播放页歌手入口补齐 artistId。 */
    suspend fun searchArtists(keyword: String): List<KugouArtistBrief> {
        if (keyword.isBlank()) return emptyList()
        ensureDevice()
        val json = get(
            "/search/artist",
            mapOf("keyword" to keyword, "page" to "1", "pagesize" to "10"),
            allowNonOk = true,
        ) ?: return emptyList()
        return KugouArtistBrief.parseList(json)
    }

    /** 歌手详情（`/artist/detail`）。 */
    suspend fun artistDetail(artistId: String): KugouArtistDetail? {
        if (artistId.isBlank()) return null
        val json = get("/artist/detail", mapOf("id" to artistId), allowNonOk = true) ?: return null
        val detail = KugouArtistDetail.fromJson(json)
        return detail.takeIf { it.name.isNotBlank() || it.id.isNotBlank() }
    }

    /** 歌手单曲（`/artist/audios`，`sort` 为 hot / time）。 */
    suspend fun artistAudios(
        artistId: String,
        page: Int = 1,
        pagesize: Int = 30,
        sort: String = "hot",
    ): KugouArtistAudios {
        if (artistId.isBlank()) return KugouArtistAudios()
        val json = get(
            "/artist/audios",
            mapOf("id" to artistId, "page" to page.toString(), "pagesize" to pagesize.toString(), "sort" to sort),
            allowNonOk = true,
        ) ?: return KugouArtistAudios()
        return KugouArtistAudios.fromJson(json)
    }

    /** 接口返回登录失效（status=2 且 error_code=20018）时标记账号过期。 */
    private fun checkExpired(data: JSONObject) {
        if (data.longOf("status") == 2L && data.longOf("error_code") == 20018L) {
            VerboseLog.w(TAG, "酷狗登录态已过期（/song/url 20018）")
            auth.markExpired()
        }
    }

    // ==================== 设备 ====================

    /** 注册设备，拿到 dfid（幂等；失败不影响后续请求，服务端会自行兜底）。 */
    suspend fun registerDevice(): String? {
        val json = get("/register/dev") ?: return null
        val id = json.optJSONObject("data")?.optString("dfid")?.takeIf { it.isNotBlank() && it != "null" }
        if (id != null) dfid = id
        return id
    }

    private suspend fun ensureDevice() {
        if (dfid != null) return
        deviceMutex.withLock {
            if (dfid == null) runCatching { registerDevice() }
                .onFailure { VerboseLog.w(TAG, "注册设备失败", it) }
        }
    }

    // ==================== 登录 ====================

    /** 生成二维码 key（`/login/qr/key`）。 */
    suspend fun qrKey(): String? {
        val timestamp = System.currentTimeMillis().toString()
        val json = get("/login/qr/key", mapOf("timestamp" to timestamp), noCache = true, allowNonOk = true) ?: return null
        val data = json.optJSONObject("data") ?: json
        return data.str("qrcode")
    }

    /** 用 key 生成二维码（`/login/qr/create`）：返回内容 URL 与 base64 PNG。 */
    suspend fun qrCreate(key: String): KugouQrCreate? {
        if (key.isBlank()) return null
        val json = get(
            "/login/qr/create",
            mapOf("key" to key, "qrimg" to "true", "timestamp" to System.currentTimeMillis().toString()),
            noCache = true,
            allowNonOk = true,
        ) ?: return null
        val data = json.optJSONObject("data") ?: json
        val url = data.str("url")
        val base64 = data.str("base64")
        if (url == null && base64 == null) return null
        return KugouQrCreate(url = url, base64 = base64)
    }

    /** 轮询扫码状态（`/login/qr/check`）。 */
    suspend fun qrCheck(key: String): KugouQrCheck? {
        if (key.isBlank()) return null
        val json = get(
            "/login/qr/check",
            mapOf("key" to key, "timestamp" to System.currentTimeMillis().toString()),
            noCache = true,
            allowNonOk = true,
        ) ?: return null
        return KugouQrCheck.fromJson(json)
    }

    // ==================== 手机号验证码登录 ====================

    /**
     * 发送手机验证码（`/captcha/sent`）。成功返回；失败抛 [IOException]，message 取服务端提示
     * （如手机号格式错误、发送过于频繁）。
     */
    suspend fun sendCaptcha(mobile: String) {
        if (mobile.isBlank()) throw IOException("请输入手机号")
        ensureDevice()
        val json = get("/captcha/sent", mapOf("mobile" to mobile), noCache = true, allowNonOk = true)
            ?: throw IOException("发送验证码失败，请稍后重试")
        if (json.longOf("status") == 1L) return
        throw IOException(KugouPhoneLoginResult.errorMessage(json) ?: "发送验证码失败")
    }

    /**
     * 手机号 + 验证码登录（`/login/cellphone`）。
     *
     * 用 `allowNonOk` 读取响应：一个手机号绑定多个账号时服务端把 `error_code=34175` 包装成
     * HTTP 502，但 body 的 `data.info_list` 带候选账号，需要调用方选择后带上 [userid] 再请求一次。
     * 本方法只解析结果，不写入 [KugouAuth]（由调用方统一收尾）。
     */
    suspend fun loginByPhone(mobile: String, code: String, userid: String? = null): KugouPhoneLoginResult {
        if (mobile.isBlank() || code.isBlank()) return KugouPhoneLoginResult.failure("请输入手机号和验证码")
        ensureDevice()
        val params = buildMap {
            put("mobile", mobile)
            put("code", code)
            if (!userid.isNullOrBlank()) put("userid", userid)
        }
        val json = get("/login/cellphone", params, noCache = true, allowNonOk = true)
            ?: return KugouPhoneLoginResult.failure("登录失败，请检查网络后重试")
        return KugouPhoneLoginResult.fromJson(json)
    }

    // ==================== 用户 / 登录态 ====================

    /**
     * 拉取当前账号资料（`/user/detail`）。会先补齐本地登录态；业务失败或过期时返回 null，
     * 明确过期（20017/20018/status=2）会标记 [KugouAuth] 过期；成功时回填昵称头像。
     */
    suspend fun userDetail(): KugouUserDetail? {
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) return null
        val json = get("/user/detail", noCache = true, allowNonOk = true) ?: return null
        when (KugouUserDetail.classifyTokenExpiry(json)) {
            true -> {
                VerboseLog.w(TAG, "酷狗登录态已过期（/user/detail）")
                auth.markExpired()
                return null
            }
            null -> if (!KugouUserDetail.isBizOk(json)) return null
            false -> Unit
        }
        val detail = KugouUserDetail.fromJson(json) ?: return null
        auth.updateProfile(
            userid = detail.userid,
            nickname = detail.nickname,
            avatarUrl = detail.avatarUrl,
            vip = detail.isVip || auth.state.value.hasVipToken,
        )
        return detail
    }

    // ==================== 我的歌单 / 推荐 / 排行 ====================

    /** 当前账号的歌单列表（`/user/playlist`），已过滤收藏专辑与无名称条目。 */
    suspend fun userPlaylists(page: Int = 1, pageSize: Int = 50): List<KugouPlaylistBrief> =
        userPlaylistsPage(page, pageSize).playlists

    /**
     * 当前账号的歌单列表 + 列表级 `total_ver`（改名 / 删除 / 排序写接口的乐观锁）。
     * 写操作成功后应重新调用本接口刷新版本号，避免下一次写带了过期 total_ver 被拒。
     */
    suspend fun userPlaylistsPage(page: Int = 1, pageSize: Int = 50): KugouUserPlaylistPage {
        ensureAuthLoaded()
        val session = auth.state.value
        if (!session.loggedIn) throw IOException("请先登录酷狗音乐")
        ensureDevice()
        val params = buildMap {
            put("page", page.toString())
            put("pagesize", pageSize.toString())
            session.userid?.takeIf(String::isNotBlank)?.let { put("userid", it) }
        }
        val json = get("/user/playlist", params, noCache = true, allowNonOk = true)
        if (json != null) checkAuthBiz(json)
        return if (json == null) KugouUserPlaylistPage(emptyList()) else KugouUserPlaylistPage.parse(json)
    }

    /** 每日推荐（`/recommend/songs`，失败时回落 `/everyday/recommend`）。 */
    suspend fun dailyRecommend(): List<KugouSong> {
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) throw IOException("请先登录酷狗音乐")
        ensureDevice()
        val json = get("/recommend/songs", noCache = true, allowNonOk = true)
        json?.let(::checkAuthBiz)
        val songs = json?.let { KugouSong.parseList(it, "song_list", "songs", "list", "info") }.orEmpty()
        if (songs.isNotEmpty()) return songs
        val fallback = get("/everyday/recommend", noCache = true, allowNonOk = true) ?: return emptyList()
        return KugouSong.parseList(fallback, "song_list", "songs", "list", "info")
    }

    /** 排行榜列表（`/rank/list`）。 */
    suspend fun rankList(): List<KugouRank> {
        ensureDevice()
        val json = get("/rank/list", mapOf("withsong" to "1"), allowNonOk = true) ?: return emptyList()
        return KugouRank.parseList(json)
    }

    /** 榜单歌曲（`/rank/audio`）。 */
    suspend fun rankSongs(rankId: String, page: Int = 1, pageSize: Int = 100): List<KugouSong> {
        if (rankId.isBlank()) return emptyList()
        ensureDevice()
        val json = get(
            "/rank/audio",
            mapOf(
                "rankid" to rankId,
                "rank_cid" to "0",
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
            ),
            noCache = true,
            allowNonOk = true,
        ) ?: return emptyList()
        return KugouSong.parseList(json, "songlist", "list", "songs", "info")
    }

    // ==================== 歌单发现（分类广场 / 搜索 / 相似） ====================

    /** 歌单分类（`/playlist/tags`），用于广场筛选栏。 */
    suspend fun playlistTags(): List<KugouPlaylistCategory> {
        ensureDevice()
        val json = get("/playlist/tags", allowNonOk = true) ?: return emptyList()
        return KugouPlaylistBrief.parseTags(json)
    }

    /**
     * 歌单广场（`/top/playlist`）：`category_id` 为空取「全部」，`page` 从 1 起。
     * 上游响应同时带歌单列表与 `has_next`，一并返回用于触底分页。
     */
    suspend fun playlistSquare(categoryId: String?, page: Int = 1, pageSize: Int = 30): KugouPlaylistSquarePage {
        ensureDevice()
        val params = buildMap {
            put("page", page.toString())
            put("pagesize", pageSize.toString())
            categoryId?.takeIf(String::isNotBlank)?.let { put("category_id", it) }
        }
        val json = get("/top/playlist", params, allowNonOk = true) ?: return KugouPlaylistSquarePage(emptyList(), false)
        val data = json.optJSONObject("data") ?: json
        val hasNext = data.longOf("has_next") == 1L || json.longOf("has_next") == 1L
        return KugouPlaylistSquarePage(KugouPlaylistBrief.parseSquare(json), hasNext)
    }

    /** 搜索歌单（`/search/special`），失败返回空列表。 */
    suspend fun searchPlaylists(keyword: String, page: Int = 1, pageSize: Int = 30): List<KugouPlaylistBrief> {
        if (keyword.isBlank()) return emptyList()
        ensureDevice()
        val json = get(
            "/search/special",
            mapOf("keywords" to keyword, "page" to page.toString(), "pagesize" to pageSize.toString()),
            allowNonOk = true,
        ) ?: return emptyList()
        return KugouPlaylistBrief.parseSquare(json)
    }

    /** 相似歌单（`/playlist/similar`），用歌单 brief 的 gid 反查。 */
    suspend fun similarPlaylists(playlist: KugouPlaylistBrief): List<KugouPlaylistBrief> {
        val gid = playlist.listCreateGid?.takeIf(String::isNotBlank)
            ?: playlist.globalCollectionId?.takeIf(String::isNotBlank)
            ?: playlist.id
        return similarPlaylists(gid)
    }

    /**
     * 相似歌单（`/playlist/similar`），`gid` 为 `global_collection_id` / `list_create_gid`。
     * 本地服务按 `ids` 逗号分隔透传给上游 `kmr_get_similar_lists`。
     */
    suspend fun similarPlaylists(gid: String): List<KugouPlaylistBrief> {
        if (gid.isBlank()) return emptyList()
        ensureDevice()
        val json = get("/playlist/similar", mapOf("ids" to gid), noCache = true, allowNonOk = true) ?: return emptyList()
        return KugouPlaylistBrief.parseSimilar(json)
    }

    // ==================== 歌单订阅 / 管理 ====================

    /**
     * 订阅他人歌单（`/playlist/add`，`type=1` + `list_create_gid`）。
     * 与 md3Music `createPlaylist(globalCollectionId:)` 同口径：gid 形如 `..._userid_listid`
     * 时拆出 creator / listid 一起带上；订阅即创建一条 type=1 的收藏记录。
     */
    suspend fun subscribePlaylist(playlist: KugouPlaylistBrief) {
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) throw IOException("请先登录酷狗音乐")
        ensureDevice()
        val gid = playlist.listCreateGid?.takeIf(String::isNotBlank)
            ?: playlist.globalCollectionId?.takeIf(String::isNotBlank)
            ?: playlist.id
        if (gid.isBlank()) throw IOException("这个歌单暂时无法收藏")
        val parts = gid.split("_")
        val creator = playlist.creator?.takeIf(String::isNotBlank)
            ?: if (parts.size >= 3) parts[2] else "0"
        val listid = if (parts.size >= 4) parts[3] else "0"
        val params = buildMap {
            put("name", playlist.name)
            put("type", "1")
            put("source", "1")
            put("is_pri", "0")
            put("list_create_userid", creator)
            put("list_create_listid", listid)
            put("list_create_gid", gid)
        }
        val json = get("/playlist/add", params, noCache = true, allowNonOk = true)
        json?.let(::checkAuthBiz)
        if (!isWriteOk(json)) {
            throw IOException(KugouPhoneLoginResult.errorMessage(json ?: JSONObject()) ?: "收藏歌单失败，请稍后重试")
        }
    }

    /**
     * 取消订阅歌单（`/playlist/del`，`type=0` = 收藏；注意删除接口 type 语义与写接口相反）。
     */
    suspend fun unsubscribePlaylist(listId: String) {
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) throw IOException("请先登录酷狗音乐")
        if (listId.isBlank()) throw IOException("找不到要取消收藏的歌单")
        ensureDevice()
        val json = get(
            "/playlist/del",
            mapOf("listid" to listId, "type" to "0"),
            noCache = true,
            allowNonOk = true,
        )
        json?.let(::checkAuthBiz)
        if (!isWriteOk(json)) {
            throw IOException(KugouPhoneLoginResult.errorMessage(json ?: JSONObject()) ?: "取消收藏失败，请稍后重试")
        }
    }

    /**
     * 订阅成功后按上游建议用 `/playlist/tracks/add` 把歌曲搬进新收藏的歌单。
     * 失败静默（收藏本身已成功），由调用方决定是否刷新。
     */
    suspend fun addTracksToSubscribed(listId: String, songs: List<KugouSong>) {
        if (listId.isBlank() || songs.isEmpty()) return
        runCatching { addSongsToPlaylist(listId, songs) }
    }

    /**
     * 新建自建歌单（`/playlist/add`，`type=0`），成功返回新歌单 listid（解析不到为 null，
     * 调用方可刷新 `/user/playlist` 兜底），失败抛 [IOException] 带服务端提示。
     */
    suspend fun createPlaylist(name: String, isPrivate: Boolean = false): String? {
        val trimmed = name.trim()
        if (trimmed.isBlank()) throw IOException("请输入歌单名称")
        ensureAuthLoaded()
        val session = auth.state.value
        if (!session.loggedIn) throw IOException("请先登录酷狗音乐")
        ensureDevice()
        val params = buildMap {
            put("name", trimmed)
            put("type", "0")
            put("source", "1")
            put("is_pri", if (isPrivate) "1" else "0")
            put("list_create_userid", session.userid?.takeIf(String::isNotBlank) ?: "0")
            // 新建自有歌单固定传 0，由上游自分配 listid（gid 内嵌序号只对收藏场景有效）
            put("list_create_listid", "0")
        }
        val json = get("/playlist/add", params, noCache = true, allowNonOk = true)
        json?.let(::checkAuthBiz)
        if (!isWriteOk(json)) {
            throw IOException(KugouPhoneLoginResult.errorMessage(json ?: JSONObject()) ?: "创建歌单失败，请稍后重试")
        }
        return parseKugouCreatedListId(json)
    }

    /**
     * 修改歌单信息（`/playlist/update`，v4 `modify_list`）：改名 / 简介 / 标签 / 自定义封面。
     * `type` 0 = 自建/我喜欢、1 = 收藏；`name` 为 null 表示不改名；`totalVer` 是列表级乐观锁。
     * 成功返回响应里的新 `total_ver`（缺失返回 null），失败抛 [IOException]。
     */
    suspend fun updatePlaylist(
        listId: String,
        totalVer: Long,
        name: String? = null,
        intro: String? = null,
        tags: String? = null,
        sort: Int = 0,
        type: Int = 0,
        isPrivate: Boolean? = null,
    ): Long? {
        if (listId.isBlank()) throw IOException("找不到要修改的歌单")
        if (name != null && name.isBlank()) throw IOException("歌单名称不能为空")
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) throw IOException("请先登录酷狗音乐")
        ensureDevice()
        val params = buildMap {
            put("listid", listId)
            put("total_ver", totalVer.toString())
            put("type", type.toString())
            put("sort", sort.toString())
            put("tags", tags ?: "")
            put("intro", intro ?: "")
            // 缺省不下发 name：上游把空 name 当成「改名成空」，是不可逆的静默损坏
            name?.takeIf(String::isNotBlank)?.let { put("name", it) }
            isPrivate?.let { put("is_pri", if (it) "1" else "0") }
        }
        val json = get("/playlist/update", params, noCache = true, allowNonOk = true)
        json?.let(::checkAuthBiz)
        if (!isWriteOk(json)) {
            throw IOException(KugouPhoneLoginResult.errorMessage(json ?: JSONObject()) ?: "保存歌单失败，请稍后重试")
        }
        return KugouUserPlaylistPage.parseTotalVer(json).takeIf { it > 0L }
    }

    /**
     * 删除自建歌单 / 取消收藏歌单（`/playlist/del`）。
     * `type` 语义与 update 相反：1 = 自建（默认）、0 = 收藏。
     */
    suspend fun deletePlaylist(listId: String, type: Int = 1) {
        if (listId.isBlank()) throw IOException("找不到要删除的歌单")
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) throw IOException("请先登录酷狗音乐")
        ensureDevice()
        val json = get("/playlist/del", mapOf("listid" to listId, "type" to type.toString()), noCache = true, allowNonOk = true)
        json?.let(::checkAuthBiz)
        if (!isWriteOk(json)) {
            throw IOException(KugouPhoneLoginResult.errorMessage(json ?: JSONObject()) ?: "删除歌单失败，请稍后重试")
        }
    }

    /**
     * 「我的歌单」列表排序（`/playlist/sort`）：`data` 形如 `listid|type|sort,...`，
     * `totalVer` 来自 [userPlaylistsPage]。成功返回新的 `total_ver`（缺失返回 null）。
     */
    suspend fun sortPlaylists(data: String, totalVer: Long): Long? {
        if (data.isBlank()) return null
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) throw IOException("请先登录酷狗音乐")
        ensureDevice()
        val json = get(
            "/playlist/sort",
            mapOf("total_ver" to totalVer.toString(), "data" to data),
            noCache = true,
            allowNonOk = true,
        )
        json?.let(::checkAuthBiz)
        if (!isWriteOk(json)) {
            throw IOException(KugouPhoneLoginResult.errorMessage(json ?: JSONObject()) ?: "保存歌单顺序失败，请稍后重试")
        }
        return KugouUserPlaylistPage.parseTotalVer(json).takeIf { it > 0L }
    }

    /** 向任意歌单批量添加歌曲（`/playlist/tracks/add`，按 50 首分批，data 用 `,` 分隔）。 */
    suspend fun addSongsToPlaylist(listId: String, songs: List<KugouSong>) {
        if (listId.isBlank()) throw IOException("找不到要添加的歌单")
        if (songs.isEmpty()) return
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) throw IOException("请先登录酷狗音乐")
        ensureDevice()
        for (batch in buildKugouTrackAddBatches(songs)) {
            val json = get(
                "/playlist/tracks/add",
                mapOf("listid" to listId, "data" to batch),
                noCache = true,
                allowNonOk = true,
            )
            json?.let(::checkAuthBiz)
            if (!isWriteOk(json)) {
                throw IOException(KugouPhoneLoginResult.errorMessage(json ?: JSONObject()) ?: "添加歌曲失败，请稍后重试")
            }
        }
    }

    /**
     * 从任意歌单移除歌曲（`/playlist/tracks/del`）：`fileids` 取歌单接口返回的 `fileid`
     * （缺失时传 hash 兜底，上游按 hash 删除）。
     */
    suspend fun removeSongsFromPlaylist(listId: String, fileIds: List<String>) {
        if (listId.isBlank()) throw IOException("找不到要修改的歌单")
        val ids = fileIds.map { it.trim() }.filter { it.isNotBlank() }
        if (ids.isEmpty()) throw IOException("请选择要移除的歌曲")
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) throw IOException("请先登录酷狗音乐")
        ensureDevice()
        for (batch in ids.chunked(50)) {
            val json = get(
                "/playlist/tracks/del",
                mapOf("listid" to listId, "fileids" to batch.joinToString(",")),
                noCache = true,
                allowNonOk = true,
            )
            json?.let(::checkAuthBiz)
            if (!isWriteOk(json)) {
                throw IOException(KugouPhoneLoginResult.errorMessage(json ?: JSONObject()) ?: "移除歌曲失败，请稍后重试")
            }
        }
    }

    /**
     * 歌单内歌曲排序（`/playlist/tracks/sort`）：`data` 形如 `fileid|sort,...`（全量歌曲），
     * `listVer` 为该歌单的 `list_ver`（乐观锁，来自 `/user/playlist` 逐条字段）。
     */
    suspend fun sortPlaylistTracks(listId: String, listVer: String?, data: String, type: Int = 0) {
        if (listId.isBlank()) throw IOException("找不到要排序的歌单")
        if (data.isBlank()) throw IOException("歌单没有可排序的歌曲")
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) throw IOException("请先登录酷狗音乐")
        ensureDevice()
        val params = buildMap {
            put("listid", listId)
            put("list_ver", listVer?.takeIf(String::isNotBlank) ?: "0")
            put("type", type.toString())
            put("data", data)
        }
        val json = get("/playlist/tracks/sort", params, noCache = true, allowNonOk = true)
        json?.let(::checkAuthBiz)
        if (!isKugouTrackOrderWriteOk(json)) {
            throw IOException(KugouPhoneLoginResult.errorMessage(json ?: JSONObject()) ?: "保存歌单顺序失败，请稍后重试")
        }
    }

    /**
     * 歌单歌曲：优先用 `listid` 走 `/playlist/track/all/new`（用户私有歌单
     * `global_collection_id` 可能为空，且订阅版本以 listid 为准），失败或为空时
     * 回落 `/playlist/track/all`。回退 gid 优先用 `list_create_gid`：收藏的歌单
     * 其 `global_collection_id` 是订阅后的虚拟集合，按它查询歌曲数为 0，必须用原歌单 gid。
     */
    suspend fun playlistSongs(playlist: KugouPlaylistBrief, page: Int = 1, pageSize: Int = 100): List<KugouSong> {
        ensureDevice()
        if (playlist.listId.isNotBlank()) {
            val songs = playlistSongsByListid(playlist.listId, page, pageSize)
            if (songs.isNotEmpty()) return songs
        }
        val gid = playlist.listCreateGid?.takeIf(String::isNotBlank)
            ?: playlist.globalCollectionId?.takeIf(String::isNotBlank)
            ?: playlist.id
        if (gid.isBlank()) return emptyList()
        return playlistSongsByGlobalId(gid, page, pageSize)
    }

    suspend fun playlistSongsByListid(listId: String, page: Int = 1, pageSize: Int = 100): List<KugouSong> =
        fetchPlaylistSongsByListid(listId, page, pageSize).first

    /** `/playlist/track/all/new`：返回（歌曲列表, 总数），总数用于反查末页。 */
    private suspend fun fetchPlaylistSongsByListid(listId: String, page: Int, pageSize: Int): Pair<List<KugouSong>, Int> {
        if (listId.isBlank()) return emptyList<KugouSong>() to 0
        val json = get(
            "/playlist/track/all/new",
            mapOf("listid" to listId, "page" to page.toString(), "pagesize" to pageSize.toString()),
            noCache = true,
            allowNonOk = true,
        ) ?: return emptyList<KugouSong>() to 0
        val data = json.optJSONObject("data")
        val total = listOf("total", "total_count", "count")
            .firstNotNullOfOrNull { key -> data?.longOf(key)?.takeIf { it > 0 } }
            ?: json.longOf("total").takeIf { it > 0 }
            ?: 0L
        return KugouSong.parseList(json, "info", "songs", "list", "tracks") to total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    suspend fun playlistSongsByGlobalId(globalCollectionId: String, page: Int = 1, pageSize: Int = 100): List<KugouSong> {
        if (globalCollectionId.isBlank()) return emptyList()
        val json = get(
            "/playlist/track/all",
            mapOf(
                "global_collection_id" to globalCollectionId,
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
            ),
            noCache = true,
            allowNonOk = true,
        ) ?: return emptyList()
        return KugouSong.parseList(json, "info", "songs", "list", "tracks")
    }

    // ==================== 「我喜欢」收藏 ====================

    /**
     * 当前账号的「我喜欢」歌单（`/user/playlist` 里按名称或 `is_def == 2` 识别）。
     * 未登录或找不到时返回 null。
     */
    suspend fun favoritePlaylist(): KugouPlaylistBrief? {
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) return null
        return userPlaylists(page = 1, pageSize = 50).firstOrNull { it.isFavorites }
    }

    /**
     * 拉取「我喜欢」歌单的全部歌曲（最多 [maxSongs] 首）。返回的 [KugouSong.fileId] 是歌单记录 id，
     * 取消收藏时要用；优先按 listid 分页，缺失时回落 global_collection_id。
     */
    suspend fun favoriteSongs(playlist: KugouPlaylistBrief? = null, maxSongs: Int = 1000): List<KugouSong> {
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) throw IOException("请先登录酷狗音乐")
        val target = playlist ?: favoritePlaylist() ?: return emptyList()
        val out = ArrayList<KugouSong>()
        if (target.listId.isNotBlank()) {
            val pageSize = 200
            val maxPages = ((maxSongs + pageSize - 1) / pageSize).coerceAtLeast(1)
            for (page in 1..maxPages) {
                val songs = playlistSongsByListid(target.listId, page, pageSize)
                if (songs.isEmpty()) break
                out += songs
                if (out.size >= maxSongs) break
                if (songs.size < pageSize) break
            }
        } else {
            val gid = target.globalCollectionId?.takeIf(String::isNotBlank) ?: target.id
            if (gid.isNotBlank()) out += playlistSongsByGlobalId(gid, page = 1, pageSize = maxSongs)
        }
        return out.take(maxSongs)
    }

    /**
     * 收藏歌曲到「我喜欢」：`/playlist/tracks/add`，`data = 歌名|hash|专辑id|album_audio_id`。
     * 失败抛 [IOException]（带服务端提示）。
     */
    suspend fun addFavoriteSong(listId: String, song: KugouSong, playlist: KugouPlaylistBrief? = null) {
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) throw IOException("请先登录酷狗音乐")
        if (song.hash.isBlank()) throw IOException("无效的酷狗歌曲")
        val targetListId = resolveFavoriteListId(listId, playlist)
        val json = get(
            "/playlist/tracks/add",
            mapOf("listid" to targetListId, "data" to buildKugouTrackAddData(song)),
            noCache = true,
            allowNonOk = true,
        )
        json?.let(::checkAuthBiz)
        if (!isWriteOk(json)) throw IOException(KugouPhoneLoginResult.errorMessage(json ?: JSONObject()) ?: "收藏失败，请稍后重试")
    }

    /**
     * 从「我喜欢」移除歌曲：`/playlist/tracks/del`。删除接口只认歌单记录 `fileid`
     * （从歌单接口拿到的 [KugouSong.fileId]），传 hash 不会真正删除；拿不到时调用方可传 hash 兜底。
     */
    suspend fun removeFavoriteSong(listId: String, fileIdOrHash: String, playlist: KugouPlaylistBrief? = null) {
        ensureAuthLoaded()
        if (!auth.state.value.loggedIn) throw IOException("请先登录酷狗音乐")
        if (fileIdOrHash.isBlank()) throw IOException("无效的酷狗歌曲")
        val targetListId = resolveFavoriteListId(listId, playlist)
        val json = get(
            "/playlist/tracks/del",
            mapOf("listid" to targetListId, "fileids" to fileIdOrHash),
            noCache = true,
            allowNonOk = true,
        )
        json?.let(::checkAuthBiz)
        if (!isWriteOk(json)) throw IOException(KugouPhoneLoginResult.errorMessage(json ?: JSONObject()) ?: "取消收藏失败，请稍后重试")
    }

    /**
     * 反查某首歌在「我喜欢」歌单里的记录 `fileid`：先查首页，未命中且总数超过一页时再查末页
     * （新收藏的歌在末页）。查不到返回 null，由调用方决定是否回退 hash。必须绕过缓存。
     */
    suspend fun lookupFavoriteFileId(listId: String, hash: String): String? {
        if (listId.isBlank() || hash.isBlank()) return null
        ensureDevice()
        val pageSize = 200
        val (first, total) = fetchPlaylistSongsByListid(listId, page = 1, pageSize = pageSize)
        first.firstOrNull { it.hash.equals(hash, ignoreCase = true) }?.fileId?.takeIf(String::isNotBlank)?.let { return it }
        val lastPage = if (total > pageSize) (total + pageSize - 1) / pageSize else 1
        if (lastPage > 1) {
            val (last, _) = fetchPlaylistSongsByListid(listId, page = lastPage, pageSize = pageSize)
            last.firstOrNull { it.hash.equals(hash, ignoreCase = true) }?.fileId?.takeIf(String::isNotBlank)?.let { return it }
        }
        return null
    }

    private fun resolveFavoriteListId(listId: String, playlist: KugouPlaylistBrief?): String =
        listId.takeIf(String::isNotBlank)
            ?: playlist?.listId?.takeIf(String::isNotBlank)
            ?: "2"

    /** 歌单写接口成功判定（与 md3Music 同口径）：`status == 1` 或 `error_code == 0`。 */
    private fun isWriteOk(json: JSONObject?): Boolean {
        if (json == null) return false
        val statusPresent = json.has("status") && !json.isNull("status")
        if (statusPresent) return json.longOf("status") == 1L
        val errorPresent = json.has("error_code") && !json.isNull("error_code")
        if (errorPresent) return json.longOf("error_code") == 0L
        return json.has("data") && !json.isNull("data")
    }

    /** 账号类接口的通用业务失败检测：明确过期时标记过期（不在这里抛出，由调用方决定提示）。 */
    private fun checkAuthBiz(json: JSONObject) {
        if (KugouUserDetail.classifyTokenExpiry(json) == true) {
            VerboseLog.w(TAG, "酷狗登录态已过期（账号接口）")
            auth.markExpired()
        }
    }

    // ==================== 请求核心 ====================

    /** 补齐登录态（首次会访问 Keystore 安全存储），始终切到 IO 线程。 */
    private suspend fun ensureAuthLoaded() = withContext(Dispatchers.IO) { auth.ensureLoaded() }

    /** 歌曲评论列表（本地服务 `/comment/music`）。 */
    suspend fun comments(mixsongid: String, page: Int = 1, pageSize: Int = 30): KugouCommentList? {
        if (mixsongid.isBlank()) return null
        val json = get(
            "/comment/music",
            mapOf("mixsongid" to mixsongid, "page" to page.toString(), "pagesize" to pageSize.toString()),
            noCache = true,
            allowNonOk = true,
        ) ?: return null
        return runCatching { KugouCommentList.fromJson(json) }
            .onFailure { VerboseLog.w(TAG, "评论解析失败", it) }
            .getOrNull()
    }

    /**
     * 发送歌曲评论（`/comment/music/send`）。
     * 服务端只传 `mixsongid` + `content` 即可自动反查 special_id 与歌名；不做重试。
     */
    suspend fun sendComment(mixsongid: String, content: String) {
        if (mixsongid.isBlank()) throw IOException("这首歌暂时不能评论")
        if (content.isBlank()) throw IOException("评论内容不能为空")
        val json = get(
            "/comment/music/send",
            mapOf("mixsongid" to mixsongid, "content" to content),
            noCache = true,
            allowNonOk = true,
        ) ?: throw IOException("评论发送失败，请稍后重试")
        ensureCommentSendOk(json)
    }

    /** 歌单评论列表（本地服务 `/comment/playlist`），`id` 为歌单 gid（`listCreateGid` → gid → id）。 */
    suspend fun playlistComments(playlistId: String, page: Int = 1, pageSize: Int = 30): KugouCommentList? {
        if (playlistId.isBlank()) return null
        val json = get(
            "/comment/playlist",
            mapOf("id" to playlistId, "page" to page.toString(), "pagesize" to pageSize.toString()),
            noCache = true,
            allowNonOk = true,
        ) ?: return null
        return runCatching { KugouCommentList.fromJson(json) }
            .onFailure { VerboseLog.w(TAG, "歌单评论解析失败", it) }
            .getOrNull()
    }

    /** 发送歌单评论（`/comment/playlist/send`），`id` 为歌单 gid；`name` 用于服务端反查缺失时兜底。 */
    suspend fun sendPlaylistComment(playlistId: String, content: String, name: String? = null) {
        if (playlistId.isBlank()) throw IOException("这个歌单暂时不能评论")
        if (content.isBlank()) throw IOException("评论内容不能为空")
        val params = buildMap {
            put("id", playlistId)
            put("content", content)
            name?.takeIf(String::isNotBlank)?.let { put("name", it) }
        }
        val json = get("/comment/playlist/send", params, noCache = true, allowNonOk = true)
            ?: throw IOException("评论发送失败，请稍后重试")
        ensureCommentSendOk(json)
    }

    /** 楼层回复列表（`/comment/floor`），`resourceType` 为 `song` 或 `playlist`，`tid` 为顶层评论 id。 */
    suspend fun floorComments(
        specialId: String,
        tid: String,
        mixsongid: String? = null,
        resourceType: String = "song",
        page: Int = 1,
        pageSize: Int = 50,
    ): KugouCommentList? {
        if (specialId.isBlank() || tid.isBlank()) return null
        val params = buildMap {
            put("special_id", specialId)
            put("tid", tid)
            put("page", page.toString())
            put("pagesize", pageSize.toString())
            put("resource_type", resourceType)
            mixsongid?.takeIf(String::isNotBlank)?.let { put("mixsongid", it) }
        }
        val json = get("/comment/floor", params, noCache = true, allowNonOk = true) ?: return null
        return runCatching { KugouCommentList.fromJson(json) }
            .onFailure { VerboseLog.w(TAG, "楼层评论解析失败", it) }
            .getOrNull()
    }

    /**
     * 发送楼层回复（`/comment/floor/send`）：`tid` 为楼层根评论 id，`pid` 为空表示回复楼主；
     * `replyUserName` / `replyContent` 会被服务端拼成 `//@某人:内容` 引用后缀。
     */
    suspend fun sendFloorReply(
        specialId: String,
        tid: String,
        content: String,
        resourceType: String = "song",
        pid: String? = null,
        mixsongid: String? = null,
        name: String? = null,
        replyUserName: String? = null,
        replyContent: String? = null,
    ) {
        if (specialId.isBlank() || tid.isBlank()) throw IOException("这条评论暂时不能回复")
        if (content.isBlank()) throw IOException("回复内容不能为空")
        val params = buildMap {
            put("special_id", specialId)
            put("tid", tid)
            put("content", content)
            put("resource_type", resourceType)
            pid?.takeIf(String::isNotBlank)?.let { put("pid", it) }
            mixsongid?.takeIf(String::isNotBlank)?.let { put("mixsongid", it) }
            name?.takeIf(String::isNotBlank)?.let { put("name", it) }
            replyUserName?.takeIf(String::isNotBlank)?.let { put("reply_user_name", it) }
            replyContent?.takeIf(String::isNotBlank)?.let { put("reply_content", it) }
        }
        val json = get("/comment/floor/send", params, noCache = true, allowNonOk = true)
            ?: throw IOException("回复发送失败，请稍后重试")
        ensureCommentSendOk(json)
    }

    private fun ensureCommentSendOk(json: JSONObject) {
        val ok = json.optInt("status", -1) == 1 || json.optInt("errcode", -1) == 0 || json.optInt("error_code", -1) == 0
        if (!ok) {
            val reason = json.str("error_msg", "msg", "message")?.takeIf { it.isNotBlank() }
            throw IOException(reason ?: "评论发送失败，请稍后重试")
        }
    }

    /**
     * 酷狗真实播放事件上报（`/user/listen/report`）。
     *
     * 对齐 md3Music：不做重试（上游超时也可能已经记账，重试会重复上报）；
     * `timestamp` + `noCache` 绕过服务端 apicache。失败静默，由调用方决定是否记日志。
     */
    suspend fun reportListenEvent(
        event: String,
        mixsongid: String,
        durationMs: Long? = null,
        state: String? = null,
    ) {
        if (mixsongid.isBlank() || (event != "start" && event != "end")) return
        val params = mutableMapOf(
            "event" to event,
            "mixsongid" to mixsongid,
            "timestamp" to System.currentTimeMillis().toString(),
        )
        if (durationMs != null && durationMs >= 0) params["duration"] = durationMs.toString()
        if (!state.isNullOrBlank()) params["state"] = state
        runCatching { get("/user/listen/report", params, noCache = true, allowNonOk = true) }
    }

    // ==================== 签到 / 会员（移植自 MD3Music） ====================

    /** 服务器时间戳（秒）；失败返回 null，调用方降级用本地时间。 */
    suspend fun serverNow(): Long? {
        val json = get("/server/now", noCache = true) ?: return null
        val fromData = json.optJSONObject("data")?.optLong("timestamp", 0L) ?: 0L
        return fromData.takeIf { it > 0L } ?: json.optLong("timestamp", 0L).takeIf { it > 0L }
    }

    /** 领取每日畅听会员（`/youth/day/vip`，必传 `receive_day=yyyy-MM-dd`）。原始响应交给调用方判定。 */
    suspend fun claimDayVip(receiveDay: String): JSONObject? = get(
        "/youth/day/vip",
        mapOf("receive_day" to receiveDay),
        noCache = true,
        allowNonOk = true,
    ).also { it?.let(::checkAuthBiz) }

    /** 升级每日概念版会员（`/youth/day/vip/upgrade`，概念版双签到第二步）。 */
    suspend fun upgradeDayVip(): JSONObject? = get(
        "/youth/day/vip/upgrade",
        noCache = true,
        allowNonOk = true,
    ).also { it?.let(::checkAuthBiz) }

    /** 当月签到记录（`/youth/month/vip/record`）；传入 yyyy-MM 避免服务端默认返回最早月份。 */
    suspend fun monthVipRecord(month: String): JSONObject? = get(
        "/youth/month/vip/record",
        mapOf("month" to month),
        noCache = true,
        allowNonOk = true,
    )

    /** 会员到期详情（`/user/vip/detail`，`data.busi_vip[]` 含畅听 tvip / 概念 svip 的到期时间）。 */
    suspend fun vipDetail(): KugouVipDetail? {
        val json = get("/user/vip/detail", noCache = true, allowNonOk = true) ?: return null
        checkAuthBiz(json)
        return KugouVipDetail.fromJson(json)
    }

    /** 听歌上报领取 VIP（`/youth/listen/song`）；`error_code=130012` 表示今日已领取。 */
    suspend fun listenSongClaim(): JSONObject? = get(
        "/youth/listen/song",
        noCache = true,
        allowNonOk = true,
    ).also { it?.let(::checkAuthBiz) }

    /** 广告播放上报领取 VIP（`/youth/vip`）；`error_code=30002` 表示今日次数已用光。 */
    suspend fun claimAdVip(): JSONObject? = get(
        "/youth/vip",
        noCache = true,
        allowNonOk = true,
    ).also { it?.let(::checkAuthBiz) }

    private suspend fun get(
        path: String,
        params: Map<String, String> = emptyMap(),
        noCache: Boolean = false,
        allowNonOk: Boolean = false,
    ): JSONObject? = withContext(Dispatchers.IO) {
        val port = server.awaitReady()
        if (port <= 0) throw IOException("本地音乐服务尚未就绪")
        auth.ensureLoaded()
        val skipAuth = path.contains("/images")
        val url = HttpUrl.Builder()
            .scheme("http")
            .host("127.0.0.1")
            .port(port)
            .addPathSegments(path.trimStart('/'))
            .apply {
                params.forEach { (key, value) -> addQueryParameter(key, value) }
                // /images 不注入 dfid：上游会按 dfid 返回不同响应
                if (!skipAuth) dfid?.let { addQueryParameter("dfid", it) }
                if (noCache) addQueryParameter("t", System.currentTimeMillis().toString())
            }
            .build()
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        if (!skipAuth) {
            auth.state.value.authorization?.let { header ->
                builder.header("Authorization", header)
                // 已登录请求统一绕过服务端 apicache（缓存 key 不含 token，会跨账号串号）
                builder.header("x-apicache-bypass", "1")
                builder.header("Cache-Control", "no-cache")
            }
        }
        val response = try {
            http.newCall(builder.build()).execute()
        } catch (error: IOException) {
            // 只有连接类错误才算「服务不可达」，触发退避重连
            server.onUnavailable()
            throw IOException("无法连接本地音乐服务，请稍后重试", error)
        }
        response.use {
            val body = it.body?.string().orEmpty()
            if (!it.isSuccessful) {
                VerboseLog.w(TAG, "$path -> HTTP ${it.code}")
                if (!allowNonOk) return@withContext null
            }
            if (body.isBlank()) return@withContext null
            runCatching { JSONObject(body) }
                .onFailure { error -> VerboseLog.w(TAG, "$path 响应不是 JSON", error) }
                .getOrNull()
        }
    }

    /** 与 md3Music `_extractData` 对齐：`data` 是对象取对象，是数组取首项。 */
    private fun extractData(json: JSONObject): JSONObject? {
        if (!json.has("data")) return json
        return when (val data = json.opt("data")) {
            is JSONObject -> data
            is JSONArray -> data.optJSONObject(0)
            else -> null
        }
    }
}

private const val TRIAL_FILE_SIZE = 200L * 1024
