package com.olbyine.music.data

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** 酷狗音质档位（与 md3Music `KugouQuality` 对齐）。 */
object KugouQuality {
    const val STANDARD = "128"
    const val HIGH = "320"
    const val LOSSLESS = "flac"
    const val HIRES = "high"
    const val MASTER = "hi-res"
    const val VIPER_TAPE = "viper_tape"

    val labels: Map<String, String> = mapOf(
        STANDARD to "标准音质",
        HIGH to "高音质",
        LOSSLESS to "无损音质",
        HIRES to "Hi-Res",
        MASTER to "Hi-Res",
        VIPER_TAPE to "蝰蛇母带",
    )

    /** 音质选择菜单（播放页徽标点开后用）。 */
    val QUALITIES: List<Pair<String, String>> = listOf(
        STANDARD to "标准 128k",
        HIGH to "高音质 320k",
        LOSSLESS to "无损 FLAC",
        HIRES to "Hi-Res",
        VIPER_TAPE to "蝰蛇母带",
    )

    fun labelOf(quality: String): String = labels[quality] ?: quality

    /**
     * 降级链：从请求音质逐级往下试。
     * 试听片段不会短路降级链——低音质往往能拿到完整播放地址。
     */
    fun downgradeChain(quality: String): List<String> = when (quality) {
        VIPER_TAPE -> listOf(VIPER_TAPE, HIRES, LOSSLESS, HIGH, STANDARD)
        HIRES, MASTER -> listOf(HIRES, LOSSLESS, HIGH, STANDARD)
        LOSSLESS -> listOf(LOSSLESS, HIGH, STANDARD)
        HIGH -> listOf(HIGH, STANDARD)
        else -> listOf(STANDARD)
    }
}

/**
 * 酷狗歌曲。
 *
 * 播放依赖 `hash`（`/song/url` 的必填参数），可选的 `albumAudioId` / `albumId` 用于
 * 解锁已收藏的无版权歌曲。**这些参数必须能落进 URI**：队列持久化只保存 `id` + `uri`，
 * 重启后要能凭 URI 还原播放。
 */
data class KugouSong(
    val hash: String,
    val songName: String,
    val artistName: String,
    val albumName: String,
    val durationMs: Long,
    val albumId: String? = null,
    val albumAudioId: String? = null,
    val coverUrl: String? = null,
    val privilege: Int = 0,
    /** 歌手 id（供「歌手详情」页走酷狗 `/artist/detail` + `/artist/audios`）。 */
    val artistId: String? = null,
    /** 歌单内的记录 id（`/playlist/track/all[/new]` 的 `fileid`），取消收藏时删除接口只认它。 */
    val fileId: String? = null,
) {
    val isPlayable: Boolean get() = hash.isNotBlank()

    val title: String get() = songName.ifBlank { "未知歌曲" }

    val artist: String get() = artistName.ifBlank { "未知艺术家" }

    val album: String get() = albumName.ifBlank { "未知专辑" }

    /** `kg://song/<hash>?aid=<albumAudioId>&alb=<albumId>&ar=<artistId>&q=<quality>` */
    fun uri(quality: String? = null): String {
        val builder = Uri.Builder().scheme("kg").authority("song").appendPath(hash)
        albumAudioId?.takeIf(String::isNotBlank)?.let { builder.appendQueryParameter("aid", it) }
        albumId?.takeIf(String::isNotBlank)?.let { builder.appendQueryParameter("alb", it) }
        artistId?.takeIf(String::isNotBlank)?.let { builder.appendQueryParameter("ar", it) }
        quality?.takeIf(String::isNotBlank)?.let { builder.appendQueryParameter("q", it) }
        return builder.build().toString()
    }

    fun toTrack(): Track = Track(
        id = trackId(hash),
        uri = uri(),
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        displayName = title,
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
        artworkUrl = coverUrl,
    )

    companion object {
        fun trackId(hash: String): String = "kg:$hash"

        /** 从播放队列里的 [Track] 还原酷狗歌曲（收藏 / 取消收藏只需要它的元数据与 URI 参数）。 */
        fun fromTrack(track: Track): KugouSong {
            val uri = runCatching { Uri.parse(track.uri) }.getOrNull()
            val hash = uri?.lastPathSegment?.takeIf(String::isNotBlank)
                ?: track.id.removePrefix("kg:")
            return KugouSong(
                hash = hash,
                songName = track.title,
                artistName = track.artist,
                albumName = track.album,
                durationMs = track.durationMs,
                albumId = uri?.getQueryParameter("alb"),
                albumAudioId = uri?.getQueryParameter("aid"),
                artistId = uri?.getQueryParameter("ar"),
                coverUrl = track.artworkUrl ?: track.coverPath,
            )
        }

        /** `/search` 响应：取 `data.lists` / `data.songs` / `data.info`。 */
        fun parseSearch(json: JSONObject): List<KugouSong> = parseList(json, "lists", "songs", "info")

        /**
         * 从任意酷狗列表响应里抽歌曲数组：`data` 可能是对象或数组，
         * 歌曲列表键按 [keys] 顺序取第一个非空数组（歌单 / 排行 / 每日推荐响应键各不相同）。
         */
        fun parseList(json: JSONObject, vararg keys: String): List<KugouSong> {
            when (val root = json.opt("data")) {
                is JSONArray -> return parseArray(root)
                is JSONObject -> {}
                else -> if (json.has("data")) return emptyList()
            }
            val data = json.optJSONObject("data") ?: json
            for (key in keys) {
                val array = data.optJSONArray(key) ?: continue
                if (array.length() > 0) return parseArray(array)
            }
            // 兜底：常见键都为空数组时，返回空列表而不是让调用方再写一套候选链
            return emptyList()
        }

        internal fun parseArray(array: JSONArray): List<KugouSong> =
            (0 until array.length())
                .mapNotNull { index -> array.optJSONObject(index)?.let(::fromJson) }
                .filter { it.hash.isNotBlank() }

        fun fromJson(raw: JSONObject): KugouSong {
            // /audio 等接口把封面、专辑、hash 家族藏在嵌套对象里：先浅展开作兜底，
            // 再用顶层字段覆盖（顶层优先，防止 album_info.name 盖掉歌名）。
            val json = JSONObject()
            NESTED_KEYS.forEach { key ->
                raw.optJSONObject(key)?.let { nested ->
                    nested.keys().forEach { nestedKey -> if (!json.has(nestedKey)) json.put(nestedKey, nested.get(nestedKey)) }
                }
            }
            raw.keys().forEach { key -> json.put(key, raw.get(key)) }

            var songName = raw.str("songname", "SongName", "name", "ori_audio_name", "FileName", "filename").orEmpty()
            var artist = artistOf(json)
            if (songName.isBlank()) {
                // 基础接口只给「歌手 - 歌名」合并格式
                val merged = json.str("audio_name").orEmpty()
                if (merged.isNotBlank()) {
                    val separator = merged.indexOf(" - ")
                    if (separator > 0) {
                        if (artist.isNullOrBlank()) artist = merged.substring(0, separator)
                        songName = merged.substring(separator + 3)
                    } else {
                        songName = merged
                    }
                }
            }
            // 去掉与歌手字段重复的前缀，保留歌名里的 " - "（版本后缀）
            if (!artist.isNullOrBlank() && songName.startsWith("$artist - ")) {
                val rest = songName.removePrefix("$artist - ")
                if (rest.isNotBlank()) songName = rest
            }

            val hash = json.str("hash", "FileHash", "Hash128", "SQFileHash", "HQFileHash", "sd_hash")
                ?: raw.optJSONObject("trans_param")?.str("ogg_128_hash")
                ?: raw.optJSONObject("audio_info")?.str("hash")
                ?: ""

            return KugouSong(
                hash = hash,
                songName = songName,
                artistName = artist.orEmpty(),
                albumName = json.str("album_name", "AlbumName", "albumname")
                    ?: raw.optJSONObject("albuminfo")?.str("name")
                    ?: raw.optJSONObject("album_info")?.str("album_name")
                    ?: "",
                durationMs = durationMsOf(raw, json),
                albumId = json.str("album_id", "AlbumID", "albumid", "ori_album_id")
                    ?: raw.optJSONObject("album_info")?.str("id")
                    ?: raw.optJSONObject("base")?.str("album_id"),
                // 候选链只收 MixSongID / album_audio_id 同域键：/audio 里的 audio_id 属于
                // 另一个 ID 域，误用会让 /song/url 的 album_audio_id 解析到无关音源。
                albumAudioId = json.str("album_audio_id", "AlbumAudioID", "MixSongID", "mixsongid", "add_mixsongid"),
                coverUrl = coverOf(raw, json),
                privilege = json.longOf("privilege").toInt(),
                artistId = artistIdOf(json),
                fileId = json.str("fileid", "file_id")
                    ?: raw.optJSONObject("file_info")?.str("fileid", "file_id"),
            )
        }

        private val NESTED_KEYS = listOf("album_info", "albuminfo", "audio", "audio_info", "song_info", "base", "rec_song_info")

        /** 与 md3Music `KugouSongDetail.fromJson` 同口径取第一个歌手 id。 */
        private fun artistIdOf(json: JSONObject): String? {
            listOf("singerinfo", "Singers", "singers").forEach { key ->
                val array = json.optJSONArray(key) ?: return@forEach
                val id = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
                    .firstNotNullOfOrNull { it.str("id", "singerid", "artist_id", "AuthorID", "singer_id") }
                if (!id.isNullOrBlank()) return id
            }
            return listOf("SingerId", "singerid", "SingerID", "AuthorID", "artist_id", "singer_id", "author_id")
                .firstNotNullOfOrNull { key ->
                    when (val value = json.opt(key)) {
                        is String -> value.takeIf(String::isNotBlank)
                        is Int -> value.takeIf { it > 0 }?.toString()
                        is Long -> value.takeIf { it > 0 }?.toString()
                        is JSONArray -> (0 until value.length()).mapNotNull { value.optStringOrNull(it) }.firstOrNull()
                        else -> null
                    }
                }
        }

        private fun JSONArray.optStringOrNull(index: Int): String? =
            opt(index)?.toString()?.takeIf { it.isNotBlank() && it != "null" }

        private fun artistOf(json: JSONObject): String? {
            listOf("singerinfo", "Singers", "singers").forEach { key ->
                val array = json.optJSONArray(key) ?: return@forEach
                val names = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.str("name") }
                if (names.isNotEmpty()) return names.joinToString("、")
            }
            json.optJSONArray("authors")?.let { authors ->
                val names = (0 until authors.length()).mapNotNull { authors.optJSONObject(it)?.str("author_name") }
                if (names.isNotEmpty()) return names.joinToString("、")
            }
            return json.str("author_name", "SingerName", "artist_name", "singername")
        }

        private fun durationMsOf(raw: JSONObject, json: JSONObject): Long {
            val candidates = ArrayList<Long>()
            // 主候选链：单位不统一（秒或毫秒），统一交给下面的归一化处理
            listOf("time_length", "HQDuration", "Duration", "duration", "SuperDuration", "timelength").forEach { key ->
                json.longOf(key).takeIf { it > 0 }?.let { candidates += it }
            }
            json.longOf("timelen").takeIf { it > 0 }?.let { candidates += it / 1000 }
            raw.optJSONObject("audio_info")?.let { info ->
                listOf("timelength", "timelength_128", "timelength_320", "timelength_flac").forEach { key ->
                    info.longOf(key).takeIf { it > 0 }?.let { candidates += it / 1000 }
                }
                listOf("duration_flac", "duration_320", "duration_high", "duration_128").forEach { key ->
                    info.longOf(key).takeIf { it > 0 }?.let { candidates += it / 1000 }
                }
            }
            val seconds = candidates.firstOrNull()?.let { if (it > 10_000) it / 1000 else it } ?: 0L
            return seconds * 1000
        }

        private fun coverOf(raw: JSONObject, json: JSONObject): String? {
            val value = json.str(
                "sizable_cover", "album_sizable_cover", "Image", "ImgUrl", "img", "pic", "cover",
                "image", "cover_pic", "union_cover",
            )
                ?: raw.optJSONObject("trans_param")?.str("union_cover")
                ?: raw.optJSONObject("audio_info")?.str("img")
                ?: raw.optJSONObject("album_info")?.str("sizable_cover", "cover")
            return value?.replace("{size}", "400")
        }
    }
}

/** `/song/url` 的解析结果。 */
data class KugouPlayUrl(
    val url: String,
    val fileSize: Long,
    val bitRate: Int,
    val quality: String,
    /** 是否为试听片段（`fail_process` 含 buy，或文件明显偏小）。 */
    val isTrial: Boolean,
) {
    companion object {
        private const val TRIAL_FILE_SIZE = 200L * 1024

        fun fromJson(data: JSONObject, requestedQuality: String): KugouPlayUrl {
            val url = when (val raw = data.opt("url") ?: data.opt("play_url")) {
                is JSONArray -> if (raw.length() > 0) raw.optString(0, "") else ""
                null -> ""
                else -> raw.toString()
            }
            val failProcess = data.optJSONArray("fail_process")
            val needsPurchase = failProcess != null && (0 until failProcess.length()).any { failProcess.optString(it) == "buy" }
            val fileSize = listOf("fileSize", "file_size", "FileSize", "filesize")
                .firstNotNullOfOrNull { data.longOf(it).takeIf { value -> value > 0 } } ?: 0L
            val bitRate = listOf("bitRate", "bit_rate", "BitRate", "bitrate")
                .firstNotNullOfOrNull { data.longOf(it).takeIf { value -> value > 0 } }?.toInt() ?: 0
            return KugouPlayUrl(
                url = url,
                fileSize = fileSize,
                bitRate = bitRate,
                quality = data.str("quality") ?: requestedQuality,
                isTrial = needsPurchase || (fileSize > 0 && fileSize < TRIAL_FILE_SIZE),
            )
        }
    }
}

/** 取第一个非空字符串候选（`null` / 空串 / 字符串 "null" 都跳过）。 */
internal fun JSONObject.str(vararg keys: String): String? {
    keys.forEach { key ->
        if (has(key) && !isNull(key)) {
            val value = opt(key)?.toString().orEmpty()
            if (value.isNotBlank() && value != "null") return value
        }
    }
    return null
}

/** 宽松取整数：数字、字符串数字都认，取不到返回 0。 */
internal fun JSONObject.longOf(key: String): Long {
    if (!has(key) || isNull(key)) return 0L
    return when (val value = get(key)) {
        is Number -> value.toLong()
        is String -> value.trim().toDoubleOrNull()?.toLong() ?: 0L
        else -> 0L
    }
}

/** 宽松取整数（多候选键）：依次尝试 [keys]，取第一个存在且能解析的值。 */
internal fun JSONObject.longOf(vararg keys: String): Long {
    for (key in keys) {
        if (!has(key) || isNull(key)) continue
        val parsed = when (val value = get(key)) {
            is Number -> value.toLong()
            is String -> value.trim().toDoubleOrNull()?.toLong()
            else -> null
        }
        if (parsed != null) return parsed
    }
    return 0L
}

/** `/login/qr/create` 结果：`url` 是二维码内容，`base64` 是 data URL 形式的 PNG。 */
data class KugouQrCreate(
    val url: String?,
    val base64: String?,
)

/** `/login/qr/check` 轮询结果：status 0/800 过期、1 等待、2/803 已扫码待确认、4 成功。 */
data class KugouQrCheck(
    val status: Int,
    val token: String?,
    val userid: String?,
    val vipToken: String?,
) {
    val isLoggedIn: Boolean get() = status == STATUS_CONFIRMED && !token.isNullOrBlank() && !userid.isNullOrBlank()
    val isScanned: Boolean get() = status == STATUS_SCANNED || status == STATUS_SCANNED_ALT
    val isExpired: Boolean get() = status == STATUS_EXPIRED || status == STATUS_EXPIRED_ALT

    companion object {
        const val STATUS_WAITING = 1
        const val STATUS_SCANNED = 2
        const val STATUS_SCANNED_ALT = 803
        const val STATUS_CONFIRMED = 4
        const val STATUS_EXPIRED = 0
        const val STATUS_EXPIRED_ALT = 800

        fun fromJson(json: JSONObject): KugouQrCheck {
            val data = json.optJSONObject("data") ?: json
            val status = if (data.has("status") && !data.isNull("status")) data.longOf("status").toInt() else -1
            return KugouQrCheck(
                status = status,
                token = data.str("token") ?: json.str("token"),
                userid = data.str("userid") ?: json.str("userid"),
                vipToken = data.str("vip_token") ?: json.str("vip_token"),
            )
        }
    }
}

/** 手机验证码登录的多账号候选（`data.info_list`，字段名兼容多套上游键）。 */
data class KugouLoginAccount(
    val userid: String,
    val nickname: String?,
    val avatarUrl: String?,
) {
    companion object {
        /** 从 `/login/cellphone` 响应里抽取账号列表；无候选或全无效时返回空列表。 */
        fun parseList(json: JSONObject): List<KugouLoginAccount> {
            val data = json.optJSONObject("data") ?: json
            val raw = ACCOUNT_LIST_KEYS.firstNotNullOfOrNull { key ->
                data.optJSONArray(key)?.takeIf { it.length() > 0 }
            } ?: return emptyList()
            val seen = HashSet<String>()
            return (0 until raw.length()).mapNotNull { index ->
                val row = raw.optJSONObject(index) ?: return@mapNotNull null
                val uid = row.str("userid", "userId", "id", "user_id") ?: return@mapNotNull null
                if (!seen.add(uid)) return@mapNotNull null
                KugouLoginAccount(
                    userid = uid,
                    nickname = row.str("nickname", "user_name", "name"),
                    avatarUrl = resolveArtworkUrl(row.str("avatar", "pic", "img", "imgurl")),
                )
            }
        }

        private val ACCOUNT_LIST_KEYS = listOf("info_list", "user_list", "userList", "lists", "list")
    }
}

/**
 * `/login/cellphone` 的解析结果：
 * - `status==1` 且带 `token` / `userid` → 登录成功；
 * - 一个手机号绑定多个账号时，服务端以 HTTP 502 + `error_code=34175` 包装，body 里 `data.info_list`
 *   带候选列表，需要用户选择后携带 `userid` 再请求一次；
 * - 其余为失败，提示取 `error_msg` / `msg`。
 */
data class KugouPhoneLoginResult(
    val outcome: Outcome,
    val token: String? = null,
    val userid: String? = null,
    val vipToken: String? = null,
    val accounts: List<KugouLoginAccount> = emptyList(),
    val errorMessage: String? = null,
) {
    enum class Outcome { SUCCESS, NEED_CHOOSE, FAILED }

    companion object {
        fun failure(message: String): KugouPhoneLoginResult =
            KugouPhoneLoginResult(Outcome.FAILED, errorMessage = message)

        fun fromJson(json: JSONObject): KugouPhoneLoginResult {
            val data = json.optJSONObject("data")
            val token = data?.str("token")
            val userid = data?.str("userid")
            if (json.longOf("status") == 1L && !token.isNullOrBlank() && !userid.isNullOrBlank()) {
                return KugouPhoneLoginResult(
                    outcome = Outcome.SUCCESS,
                    token = token,
                    userid = userid,
                    vipToken = data?.str("vip_token"),
                )
            }
            val accounts = KugouLoginAccount.parseList(json)
            if (accounts.isNotEmpty()) {
                return KugouPhoneLoginResult(Outcome.NEED_CHOOSE, accounts = accounts)
            }
            return failure(errorMessage(json) ?: "登录失败")
        }

        /** 抽取服务端错误提示：`error_msg` 优先，其次 `msg`（过滤 "success" / "ok"）。 */
        fun errorMessage(json: JSONObject): String? {
            json.str("error_msg", "errorMsg", "message")?.let { return it }
            json.optJSONObject("data")?.str("error_msg", "errorMsg")?.let { return it }
            return json.str("msg")?.takeUnless { it.equals("success", true) || it.equals("ok", true) }
        }
    }
}

/** 当前登录账号资料（`/user/detail`）。 */
data class KugouUserDetail(
    val userid: String?,
    val nickname: String,
    val avatarUrl: String?,
    val isVip: Boolean,
) {
    companion object {
        /**
         * 业务是否成功：`error_code` 为 0 或缺失，且 `status` 为 1 或缺失
         * （与 md3Music `isBizOk` 同口径）。
         */
        fun isBizOk(json: JSONObject): Boolean {
            if (json.has("error_code") && !json.isNull("error_code") && json.longOf("error_code") != 0L) return false
            if (json.has("status") && !json.isNull("status")) {
                val status = json.longOf("status")
                if (status != 1L) return false
            }
            return true
        }

        /**
         * 三态判定 token 是否「确定已过期」：true 明确过期（20017/20018 或 status=2）；
         * false 有效；null 响应缺失或未知业务错误（不误弹重新登录）。
         */
        fun classifyTokenExpiry(json: JSONObject?): Boolean? {
            if (json == null) return null
            val errorCode = json.longOf("error_code")
            if (errorCode == 20017L || errorCode == 20018L) return true
            if (json.longOf("status") == 2L) return true
            if (!isBizOk(json)) return null
            val data = json.optJSONObject("data")
            return if (data != null && data.length() > 0) false else null
        }

        fun fromJson(json: JSONObject): KugouUserDetail? {
            val data = json.optJSONObject("data") ?: json
            if (data.length() == 0) return null
            val nickname = data.str("nickname", "username", "name").orEmpty()
            val avatar = resolveArtworkUrl(data.str("avatar", "img", "pic", "pic_url", "headimg"))
            val uid = data.str("userid", "userId", "id")
            val vipType = data.longOf("vip_type") + data.longOf("vipType")
            val vip = data.longOf("is_vip") > 0 || data.longOf("isvip") > 0 || vipType > 0
            return KugouUserDetail(
                userid = uid,
                nickname = nickname.ifBlank { "酷狗用户" },
                avatarUrl = avatar,
                isVip = vip,
            )
        }
    }
}

/** 「我的歌单」/ 收藏歌单条目。 */
data class KugouPlaylistBrief(
    val id: String,
    val name: String,
    val coverUrl: String?,
    val songCount: Int,
    val globalCollectionId: String?,
    val listId: String,
    val type: Int = 0,
    val source: Int = 0,
    val description: String? = null,
    /** 是否酷狗的默认「我喜欢」歌单（`/user/playlist` 的 `is_def == 2`）。 */
    val isDefault: Boolean = false,
    /** 创建者昵称（广场 / 搜索 / 相似歌单里有值，我的歌单通常为空）。 */
    val creator: String? = null,
    /** 播放次数（广场 / 榜单里的 `playcount` / `play_count`）。 */
    val playCount: Long = 0L,
    /** 订阅 / 取消订阅时用的原始 gid（`list_create_gid` / `global_collection_id`）。 */
    val listCreateGid: String? = null,
    /** 歌单内展示排序号（我的歌单云端顺序）。 */
    val sortId: Int = 0,
    /** `/user/playlist` 的 `total_ver`，歌单排序等写接口的乐观锁版本号。 */
    val totalVer: String? = null,
    /** `/user/playlist` 逐条的 `list_ver`，歌单内歌曲排序（`/playlist/tracks/sort`）的乐观锁。 */
    val listVer: String? = null,
    /** 是否隐私歌单（`/user/playlist` 的 `is_pri`）：编辑保存时原样回传，避免擅自改成公开。 */
    val isPri: Boolean = false,
) {
    val isCollected: Boolean get() = type == 1
    val isPrivate: Boolean get() = isPri
    /** 是否是「我喜欢」歌单：按名称或 `is_def` 识别（与 md3Music 同口径）。 */
    val isFavorites: Boolean get() = isDefault || name == "我喜欢"

    /** 是否可以管理（改名 / 删除 / 加歌 / 移歌 / 排序歌曲）：仅自建且非「我喜欢」的歌单。 */
    val canEdit: Boolean get() = type == 0 && !isFavorites && listId.isNotBlank()

    companion object {
        fun parseUserPlaylists(json: JSONObject): List<KugouPlaylistBrief> {
            val data = json.optJSONObject("data") ?: json
            val list = data.optJSONArray("info")
                ?: data.optJSONArray("list")
                ?: data.optJSONArray("special_list")
                ?: return emptyList()
            val seen = HashSet<String>()
            return (0 until list.length())
                .mapNotNull { index -> list.optJSONObject(index)?.let(::fromJson) }
                .filter { it.name.isNotBlank() && (it.listId.isNotBlank() || it.globalCollectionId != null || it.id.isNotBlank()) }
                // 收藏的专辑（source=2）不在「我的歌单」里展示，取歌接口与歌单也不同
                .filter { it.source != 2 }
                .filter { seen.add(it.listId.ifBlank { it.globalCollectionId ?: it.id }) }
        }

        fun fromJson(raw: JSONObject): KugouPlaylistBrief {
            val listId = raw.str("listid").orEmpty()
            val gid = raw.str("global_collection_id", "gid")
            val isCollectedAlbum = raw.longOf("type") == 1L && raw.longOf("source") == 2L
            val id = raw.str("specialid", "id", "global_collection_id")
                ?: if (isCollectedAlbum) raw.str("musiclib_id", "albumid", "album_id", "list_create_listid").orEmpty() else gid.orEmpty()
            return KugouPlaylistBrief(
                id = id,
                name = cleanName(raw.str("specialname", "name")),
                coverUrl = resolveArtworkUrl(
                    raw.str("sizable_cover", "imgurl", "img", "pic", "cover_url", "cover")
                        ?: raw.optJSONObject("trans_param")?.str("union_cover"),
                ),
                songCount = raw.longOf("songcount").takeIf { it > 0 }?.toInt()
                    ?: raw.longOf("song_count").takeIf { it > 0 }?.toInt()
                    ?: raw.longOf("count").toInt(),
                globalCollectionId = gid,
                listId = listId,
                type = raw.longOf("type").toInt(),
                source = raw.longOf("source").toInt(),
                description = raw.str("intro", "description", "desc"),
                isDefault = raw.longOf("is_def") == 2L || raw.longOf("is_default") == 1L,
                creator = raw.str("nickname", "creator", "create_user_name", "author"),
                playCount = raw.longOf("playcount", "play_count", "playnum"),
                listCreateGid = raw.str("list_create_gid", "listCreateGid") ?: gid,
                sortId = raw.longOf("sort", "sort_id", "orderid", "sequence").toInt(),
                totalVer = raw.str("total_ver", "totalVer"),
                listVer = raw.str("list_ver", "listVer"),
                isPri = raw.longOf("is_pri", "isPri", "privacy") == 1L,
            )
        }

        /**
         * 歌单广场 / 搜索歌单共用的宽松解析：上游键名差异大，统一在这里归一。
         * 取 `special_list` / `plist` / `list` / `data`（数组）里的歌单对象。
         */
        fun parseSquare(json: JSONObject): List<KugouPlaylistBrief> {
            val data = json.optJSONObject("data") ?: json
            val array = listOfNotNull(
                data.optJSONArray("special_list"),
                data.optJSONArray("plist"),
                data.optJSONArray("lists"),
                data.optJSONArray("list"),
                data.optJSONArray("info"),
                json.optJSONArray("data"),
            ).firstOrNull { it.length() > 0 } ?: return emptyList()
            val seen = HashSet<String>()
            return (0 until array.length())
                .mapNotNull { index -> array.optJSONObject(index)?.let(::fromJson) }
                .filter { it.name.isNotBlank() }
                .filter { seen.add(it.listCreateGid ?: it.globalCollectionId ?: it.id) }
        }

        /**
         * 相似歌单（`/playlist/similar`）专用解析。
         * 实测结构：`data: [{ collection_list: [ { collection_name, flexible_cover,
         * global_collection_id, heat, songs: [...] } ] }]`；字段与广场卡不同，单独映射。
         */
        fun parseSimilar(json: JSONObject): List<KugouPlaylistBrief> {
            val items = ArrayList<JSONObject>()
            fun addList(array: JSONArray?) {
                if (array == null) return
                for (i in 0 until array.length()) array.optJSONObject(i)?.let(items::add)
            }
            fun collect(entry: JSONObject) {
                when (val cl = entry.opt("collection_list")) {
                    is JSONArray -> if (cl.length() > 0) addList(cl) else items.add(entry)
                    is JSONObject -> items.add(cl)
                    else -> items.add(entry)
                }
            }
            when (val data = json.opt("data")) {
                is JSONArray -> for (i in 0 until data.length()) data.optJSONObject(i)?.let(::collect)
                is JSONObject -> {
                    val list = data.optJSONArray("collection_list")
                        ?: data.optJSONArray("lists")
                        ?: data.optJSONArray("list")
                        ?: data.optJSONArray("info")
                    if (list != null) addList(list) else collect(data)
                }
                else -> Unit
            }
            val seen = HashSet<String>()
            return items.mapNotNull(::fromSimilarJson)
                .filter { it.name.isNotBlank() }
                .filter { seen.add(it.globalCollectionId ?: it.id) }
        }

        private fun fromSimilarJson(raw: JSONObject): KugouPlaylistBrief? {
            val gid = raw.str("global_collection_id", "gid", "list_create_gid", "listCreateGid")
                ?.takeIf(String::isNotBlank) ?: return null
            val name = cleanName(raw.str("collection_name", "collectionName", "name", "specialname"))
            if (name.isBlank()) return null
            val songCount = raw.optJSONArray("songs")?.length()?.takeIf { it > 0 }
                ?: raw.longOf("songcount", "song_count", "count").takeIf { it > 0 }?.toInt()
                ?: 0
            return KugouPlaylistBrief(
                id = gid,
                name = name,
                coverUrl = resolveArtworkUrl(
                    raw.str("flexible_cover", "sizable_cover", "cover", "cover_url", "imgurl", "pic", "img"),
                ),
                songCount = songCount,
                globalCollectionId = gid,
                listId = raw.str("listid").orEmpty(),
                description = raw.str("intro", "description", "desc"),
                creator = raw.str("nickname", "creator", "create_user_name", "author", "user_name"),
                playCount = raw.longOf("playcount", "play_count", "playnum", "heat"),
                listCreateGid = raw.str("list_create_gid", "listCreateGid") ?: gid,
            )
        }

        /** `/playlist/tags` 或广场内联的分类列表。 */
        fun parseTags(json: JSONObject): List<KugouPlaylistCategory> {
            val data = json.optJSONObject("data") ?: json
            val array = listOfNotNull(
                data.optJSONArray("tags"),
                data.optJSONArray("category_list"),
                data.optJSONArray("list"),
                json.optJSONArray("data"),
            ).firstOrNull { it.length() > 0 } ?: return emptyList()
            return (0 until array.length())
                .mapNotNull { index -> array.optJSONObject(index) }
                .mapNotNull { row ->
                    val id = row.str("category_id", "tag_id", "id")
                    val name = row.str("category_name", "tag_name", "name")
                    if (id.isNullOrBlank() && name.isNullOrBlank()) null
                    else KugouPlaylistCategory(id = id.orEmpty(), name = name ?: "全部")
                }
                .filter { it.name.isNotBlank() }
        }

        private fun cleanName(raw: String?): String = raw.orEmpty()
            .replace(Regex("<[^>]*>"), "")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("&#\\d+;"), "")
            .trim()
    }
}

/**
 * `/user/playlist` 一页结果：歌单列表 + 列表级 `total_ver`（改名 / 排序等写接口的乐观锁）。
 * `total_ver` 在响应的 `data` 段或顶层，取第一个 > 0 的 `total_ver` / `list_ver`。
 */
data class KugouUserPlaylistPage(
    val playlists: List<KugouPlaylistBrief>,
    val totalVer: Long = 0L,
) {
    companion object {
        fun parse(json: JSONObject): KugouUserPlaylistPage = KugouUserPlaylistPage(
            playlists = KugouPlaylistBrief.parseUserPlaylists(json),
            totalVer = parseTotalVer(json),
        )

        fun parseTotalVer(json: JSONObject?): Long {
            if (json == null) return 0L
            val data = json.optJSONObject("data")
            listOfNotNull(data, json).forEach { obj ->
                for (key in listOf("total_ver", "list_ver")) {
                    val value = obj.longOf(key)
                    if (value > 0L) return value
                }
            }
            return 0L
        }
    }
}

/**
 * `/playlist/sort` 的 `data`：`listid|type|sort,listid|type|sort`。
 * `type` 0 = 自建、1 = 收藏（两类各自独立编号）；非数字 listid 会被上游 Number() 成 NaN，
 * 直接跳过整条，避免整次请求被拒。
 */
internal fun buildKugouPlaylistSortData(playlists: List<KugouPlaylistBrief>, type: Int): String =
    playlists.mapIndexedNotNull { index, playlist ->
        val id = playlist.listId.takeIf { it.isNotBlank() && it.trim().toLongOrNull() != null } ?: return@mapIndexedNotNull null
        "$id|$type|$index"
    }.joinToString(",")

/**
 * `/playlist/tracks/sort` 的 `data`：`fileid|sort,fileid|sort`（按给定顺序从 0 编号）。
 * 任何一首歌缺有效 fileid 时返回 null，调用方应拒绝提交（避免静默写坏云端顺序）。
 */
internal fun buildKugouPlaylistTrackSortData(ordered: List<KugouSong>): String? {
    if (ordered.isEmpty()) return null
    return ordered.mapIndexed { index, song ->
        val fileId = song.fileId?.trim()?.toLongOrNull() ?: return null
        if (fileId <= 0L) return null
        "$fileId|$index"
    }.joinToString(",")
}

/** `/playlist/tracks/add` 批量分段：`data` 按 `,` 分批、每批 50 首，避免 URL 过长被网关截断。 */
internal fun buildKugouTrackAddBatches(songs: List<KugouSong>, batchSize: Int = 50): List<String> {
    if (songs.isEmpty()) return emptyList()
    val size = if (batchSize <= 0) 50 else batchSize
    return songs.chunked(size).map { chunk -> chunk.joinToString(",") { buildKugouTrackAddData(it) } }
}

/** 从 `/playlist/add` 响应里尽量多路径解析新建歌单的 listid（data / 顶层多个候选键）。 */
internal fun parseKugouCreatedListId(json: JSONObject?): String? {
    if (json == null) return null
    val data = json.optJSONObject("data")
    if (data != null) {
        listOf("listid", "list_id", "ListId", "id").forEach { key ->
            val value = data.str(key)?.takeIf { it.isNotBlank() && it != "0" }
            if (value != null) return value
        }
    }
    listOf("listid", "list_id", "id").forEach { key ->
        val value = json.str(key)?.takeIf { it.isNotBlank() && it != "0" }
        if (value != null) return value
    }
    return null
}

/**
 * `/playlist/tracks/sort` 成功判定：顶层 `status == 1`（或 `error_code == 0`），
 * 且响应里任何嵌套 `code` 必须为 1、`error_code` 必须为 0（与 md3Music 同口径）。
 */
internal fun isKugouTrackOrderWriteOk(json: JSONObject?): Boolean {
    if (json == null) return false
    val statusOk = (json.has("status") && json.longOf("status") == 1L) ||
        (json.has("error_code") && json.longOf("error_code") == 0L)
    if (!statusOk) return false
    fun failed(value: Any?): Boolean = when (value) {
        is JSONObject -> {
            if (value.has("code") && value.longOf("code") != 1L) return true
            if (value.has("error_code") && value.longOf("error_code") != 0L) return true
            value.keys().asSequence().any { failed(value.opt(it)) }
        }
        is JSONArray -> (0 until value.length()).any { failed(value.opt(it)) }
        else -> false
    }
    return !failed(json)
}

/** 歌单分类（广场筛选栏），id 为空表示「全部」。 */
data class KugouPlaylistCategory(
    val id: String,
    val name: String,
)

/** 歌单广场一页：`items` + 是否还有下一页（上游 `has_next == 1`）。 */
data class KugouPlaylistSquarePage(
    val items: List<KugouPlaylistBrief>,
    val hasNext: Boolean,
)

/** 排行榜条目（`/rank/list`）。 */
data class KugouRank(
    val id: String,
    val name: String,
    val coverUrl: String?,
    val songCount: Int,
) {
    companion object {
        fun parseList(json: JSONObject): List<KugouRank> {
            val data = json.optJSONObject("data") ?: json
            val list = data.optJSONArray("info")
                ?: data.optJSONArray("list")
                ?: data.optJSONArray("ranks")
                ?: return emptyList()
            return (0 until list.length()).mapNotNull { index ->
                val row = list.optJSONObject(index) ?: return@mapNotNull null
                val id = row.str("rankid", "id", "rank_id", "classify").orEmpty()
                val name = row.str("rankname", "name").orEmpty()
                if (id.isBlank() || name.isBlank()) return@mapNotNull null
                KugouRank(
                    id = id,
                    name = name,
                    coverUrl = resolveArtworkUrl(row.str("imgurl", "img_9", "banner_9", "bannerurl", "cover_url", "ImgUrl")),
                    songCount = row.longOf("songcount").takeIf { it > 0 }?.toInt()
                        ?: row.longOf("song_count").toInt(),
                )
            }
        }
    }
}

/** `/search/lyric` 的一条歌词候选（本地服务转发格式与上游一致）。 */
data class KugouLyricCandidate(
    val id: String,
    val accesskey: String? = null,
    val durationMs: Long = 0L,
) {
    companion object {
        internal fun parseList(json: JSONObject): List<KugouLyricCandidate> {
            val obj = json.optJSONObject("data") ?: json
            val list = obj.optJSONArray("candidates")
                ?: json.optJSONArray("candidates")
                ?: return emptyList()
            return (0 until list.length()).mapNotNull { index ->
                val row = list.optJSONObject(index) ?: return@mapNotNull null
                val id = row.str("id", "download_id", "lyric_id").orEmpty()
                if (id.isBlank()) return@mapNotNull null
                KugouLyricCandidate(
                    id = id,
                    accesskey = row.str("accesskey", "key"),
                    durationMs = row.longOf("duration"),
                )
            }
        }
    }
}

/** `/lyric?decode=1` 的响应；`decodeContent` 由本地服务端解密，`content` 保留原始密文供客户端兜底。 */
data class KugouLyricPayload(
    val decodeContent: String? = null,
    val content: String? = null,
) {
    companion object {
        fun fromJson(json: JSONObject): KugouLyricPayload {
            fun field(obj: JSONObject?, name: String): String? =
                obj?.optString(name)?.takeIf { it.isNotBlank() && it != "null" }
            val data = json.optJSONObject("data")
            return KugouLyricPayload(
                decodeContent = field(json, "decodeContent")
                    ?: field(json, "decodedContent")
                    ?: field(data, "decodeContent"),
                content = field(json, "content") ?: field(data, "content"),
            )
        }
    }
}

/**
 * `/playlist/tracks/add` 的 `data` 单曲段：`歌曲名称|hash|专辑id|album_audio_id`。
 *
 * 上游把 `data` 按 `,` 切批、每批再按 `|` 切成 4 段字段，裸字符串少一段/字段错位不会报错
 * 而是静默写错数据；歌名里的分隔符会破坏格式，这里统一替换成空格。
 * 专辑 / 音源 id 非数字时给 0（部分曲库缺后两段会被上游拒绝，所以始终给全四段）。
 */
internal fun buildKugouTrackAddData(song: KugouSong): String {
    val title = song.title.replace(Regex("[|,\\r\\n]"), " ").trim()
    val albumId = song.albumId?.trim()?.toLongOrNull() ?: 0L
    val albumAudioId = song.albumAudioId?.trim()?.toLongOrNull() ?: 0L
    return "$title|${song.hash}|$albumId|$albumAudioId"
}

/** 酷狗歌曲评论项（`/comment/music`）。 */
data class KugouComment(
    val id: String,
    val userid: String?,
    val nickname: String,
    val avatarUrl: String?,
    val content: String,
    val timeMs: Long,
    val likes: Int,
    val replyCount: Int,
    val isHot: Boolean = false,
    /** 楼中楼回复的父级回复 id（原始 `pid`）；null / "0" 表示直接回复楼主。 */
    val parentId: String? = null,
    /** 楼层接口所需的评论区 id（`special_child_id` / `special_id`）。 */
    val specialId: String? = null,
    /** 楼层接口的顶层评论 id（`tid`）。 */
    val tid: String? = null,
) {
    companion object {
        fun fromJson(raw: JSONObject, hot: Boolean = false): KugouComment {
            val user = raw.optJSONObject("user")
            val like = raw.optJSONObject("like")
            val nickname = listOf("user_name", "username", "nickname")
                .firstNotNullOfOrNull { raw.str(it)?.takeIf { value -> value.isNotBlank() } }
                ?: listOf("name", "nickname").firstNotNullOfOrNull { user?.str(it)?.takeIf { value -> value.isNotBlank() } }
                ?: "匿名用户"
            val avatar = listOf("user_pic", "user_img", "avatar")
                .firstNotNullOfOrNull { raw.str(it)?.takeIf { value -> value.isNotBlank() } }
                ?: listOf("avatar", "pic", "img").firstNotNullOfOrNull { user?.str(it)?.takeIf { value -> value.isNotBlank() } }
            val time = parseKugouCommentTimeMs(raw)
            return KugouComment(
                id = raw.str("commentid", "id").orEmpty(),
                userid = raw.str("user_id", "userid", "kugouid")?.takeIf { it.isNotBlank() },
                nickname = nickname,
                avatarUrl = avatar?.takeIf { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("//") }
                    ?.let { if (it.startsWith("//")) "https:$it" else it },
                content = raw.str("content", "comment_text").orEmpty(),
                timeMs = time,
                likes = listOfNotNull(
                    like?.longOf("count")?.takeIf { it > 0 },
                    raw.longOf("like_count").takeIf { it > 0 },
                    raw.longOf("likes").takeIf { it > 0 },
                    raw.longOf("like_num").takeIf { it > 0 },
                ).firstOrNull()?.toInt() ?: 0,
                replyCount = listOf("reply_num", "reply_count")
                    .firstNotNullOfOrNull { raw.longOf(it).takeIf { value -> value > 0 } }?.toInt() ?: 0,
                isHot = hot || raw.optBoolean("is_hot") || raw.optBoolean("isHot"),
                parentId = raw.str("pid", "parent_id")?.takeIf { it != "0" },
                specialId = raw.str("special_child_id", "special_id", "specialId", "childrenid"),
                tid = raw.str("tid"),
            )
        }

        internal fun parseItems(raw: Any?): List<KugouComment> {
            val array = raw as? org.json.JSONArray ?: return emptyList()
            return (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { fromJson(it) }
            }
        }
    }
}

/** 评论时间：兼容秒/毫秒时间戳与 `yyyy-MM-dd HH:mm:ss` 字符串（东八区）。 */
private fun parseKugouCommentTimeMs(raw: JSONObject): Long {
    for (key in listOf("createtime", "addtime", "time", "create_time")) {
        if (!raw.has(key) || raw.isNull(key)) continue
        val ms = when (val value = raw.opt(key)) {
            is Number -> value.toLong()
            is String -> {
                val text = value.trim()
                if (text.isEmpty()) 0L
                else text.toDoubleOrNull()?.toLong() ?: parseKugouDateTimeMs(text)
            }
            else -> 0L
        }
        if (ms > 0L) return if (ms > 1_000_000_000_000L) ms else ms * 1000L
    }
    return 0L
}

private fun parseKugouDateTimeMs(text: String): Long {
    val normalized = text.replace(' ', 'T')
    val iso = if (normalized.endsWith("Z") || Regex("[+-]\\d{2}:?\\d{2}$").containsMatchIn(normalized)) {
        normalized
    } else {
        "$normalized+08:00"
    }
    return runCatching { java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli() }
        .recoverCatching {
            java.time.LocalDateTime.parse(normalized.take(19)).atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        }
        .getOrDefault(0L)
}

/** 拆分楼中楼回复尾部的 `//@被回复者:被回复内容` 引用：正文 to 引用（无引用时第二项为 null）。 */
internal fun splitKugouReplyQuote(content: String): Pair<String, String?> {
    val idx = content.lastIndexOf("//@")
    if (idx <= 0) return content to null
    val ref = content.substring(idx + 3)
    if (ref.indexOf(':') <= 0) return content to null
    val body = content.substring(0, idx).trim()
    if (body.isEmpty()) return content to null
    return body to ref
}

/** 去掉楼中楼回复尾部的 `//@被回复者:被回复内容` 引用后缀（发送楼层回复时作为引用字段传入）。 */
internal fun stripKugouReplyQuote(content: String): String = splitKugouReplyQuote(content).first

/** 酷狗歌曲评论列表（`/comment/music`）。 */
data class KugouCommentList(
    val comments: List<KugouComment> = emptyList(),
    val hotComments: List<KugouComment> = emptyList(),
    val total: Int = 0,
    val childrenId: String = "",
) {
    companion object {
        fun fromJson(json: JSONObject): KugouCommentList {
            val data = json.optJSONObject("data") ?: json
            val hotRaw = data.optJSONObject("weight_list")?.opt("list")
                ?: data.optJSONObject("hot_list")?.opt("list")
                ?: data.opt("weight_list")
                ?: data.opt("hot_list")
            val hot = KugouComment.parseItems(hotRaw).map { it.copy(isHot = true) }
            val seen = hot.map { it.id }.toSet()
            return KugouCommentList(
                comments = KugouComment.parseItems(data.opt("list") ?: data.opt("comments"))
                    .filter { it.id !in seen },
                hotComments = hot,
                total = listOf("total", "count", "comment_count", "comments_num")
                    .firstNotNullOfOrNull { data.longOf(it).takeIf { value -> value > 0 } }?.toInt() ?: 0,
                childrenId = data.str("childrenid", "children_id").orEmpty(),
            )
        }
    }
}

/** 封面 URL 归一化：`{size}` 占位符替换成 400，与歌曲封面保持一致。 */
internal fun resolveArtworkUrl(raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
    return value.replace("{size}", "400").takeIf { it.startsWith("http://") || it.startsWith("https://") || it.startsWith("//") }
        ?.let { if (it.startsWith("//")) "https:$it" else it }
}

/** 酷狗会员详情（`/user/vip/detail`）里的单条业务线会员。 */
data class KugouBusiVip(
    /** `tvip` = 畅听会员，`svip` = 概念版会员。 */
    val productType: String,
    val isVip: Boolean,
    val vipBeginTime: String?,
    val vipEndTime: String?,
)

/** 酷狗会员详情：`data.busi_vip[]` 中的业务线会员列表（移植自 MD3Music 的会员状态区块）。 */
data class KugouVipDetail(
    val busiVipList: List<KugouBusiVip> = emptyList(),
) {
    /**
     * 某业务线当前生效的会员项：同一业务线可能存在多条已开通记录（签到领的 1 天与购买的长期会员各一条），
     * 取 `vip_end_time` 最晚的一条才是当前生效权益；找不到返回 null。
     */
    fun activeOf(productType: String): KugouBusiVip? {
        val candidates = busiVipList.filter { it.isVip && it.productType.equals(productType, ignoreCase = true) }
        if (candidates.isEmpty()) return null
        return candidates.maxByOrNull { parseVipEndMs(it.vipEndTime) ?: Long.MIN_VALUE } ?: candidates.first()
    }

    companion object {
        fun fromJson(json: JSONObject): KugouVipDetail? {
            val data = json.optJSONObject("data") ?: json
            val array = data.optJSONArray("busi_vip") ?: return null
            val list = buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val type = item.optString("product_type").takeIf { it.isNotBlank() } ?: continue
                    add(
                        KugouBusiVip(
                            productType = type,
                            isVip = item.optInt("is_vip", 0) == 1,
                            vipBeginTime = item.optString("vip_begin_time").takeIf { it.isNotBlank() && it != "null" },
                            vipEndTime = item.optString("vip_end_time").takeIf { it.isNotBlank() && it != "null" },
                        ),
                    )
                }
            }
            return KugouVipDetail(list)
        }

        private fun parseVipEndMs(value: String?): Long? =
            value?.takeIf(String::isNotBlank)?.let { parseKugouDateTimeMs(it).takeIf { ms -> ms > 0L } }
    }
}

/** 酷狗签到月记录里的单日记录（`day` 归一化为 `yyyy-MM-dd`，`vipType` 为 `svip` / `tvip`）。 */
data class KugouVipDayRecord(
    val day: String,
    val vipType: String,
) {
    companion object {
        fun parseList(json: JSONObject): List<KugouVipDayRecord> {
            val data = json.optJSONObject("data") ?: json
            val array = data.optJSONArray("list")
                ?: data.optJSONArray("record_list")
                ?: json.optJSONArray("list")
                ?: return emptyList()
            val out = ArrayList<KugouVipDayRecord>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val day = normalizeDay(item.opt("day")) ?: continue
                out += KugouVipDayRecord(day = day, vipType = item.optString("vip_type"))
            }
            return out
        }

        private fun normalizeDay(raw: Any?): String? = when (raw) {
            is String -> raw.trim().takeIf { it.isNotBlank() }
            is Number -> {
                val value = raw.toLong()
                val ms = if (value > 1_000_000_000_000L) value else value * 1000L
                runCatching {
                    java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
                }.getOrNull()
            }
            else -> null
        }
    }
}

/** 解析会员到期时间字符串为毫秒时间戳（失败返回 null）。 */
internal fun parseKugouVipEndMs(value: String?): Long? =
    value?.takeIf(String::isNotBlank)?.let { parseKugouDateTimeMs(it).takeIf { ms -> ms > 0L } }

/** 会员到期相对文案（如「5天后到期」）；无值或解析失败返回 null（移植自 MD3Music vip_status.dart）。 */
internal fun formatKugouVipExpireText(endTime: String?): String? {
    val expireMs = parseKugouVipEndMs(endTime) ?: return null
    val diffMs = expireMs - System.currentTimeMillis()
    if (diffMs < 0L) return "已过期"
    val totalMinutes = diffMs / 60_000L
    val totalHours = diffMs / 3_600_000L
    val days = diffMs / 86_400_000L
    return when {
        days > 365L -> "${days / 365L}年后到期"
        days > 30L -> "${days / 30L}个月后到期"
        days > 0L -> "${days}天后到期"
        totalHours > 0L -> "${totalHours}小时后到期"
        totalMinutes > 0L -> "${totalMinutes}分钟后到期"
        else -> "即将到期"
    }
}

/** 会员到期精确时间 `yyyy-MM-dd HH:mm`；空值返回 `--`，非法输入原样返回。 */
internal fun formatKugouVipDateTime(value: String?): String {
    val text = value?.trim().orEmpty()
    if (text.isEmpty()) return "--"
    val dateTime = runCatching { java.time.LocalDateTime.parse(text.replaceFirst(' ', 'T').take(19)) }.getOrNull()
        ?: return text
    return "%04d-%02d-%02d %02d:%02d".format(
        dateTime.year, dateTime.monthValue, dateTime.dayOfMonth, dateTime.hour, dateTime.minute,
    )
}
