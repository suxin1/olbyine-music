package com.olbyine.music.data

import org.json.JSONArray
import org.json.JSONObject

/** 酷狗歌手搜索结果（`/search/artist`）。 */
data class KugouArtistBrief(
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
) {
    companion object {
        fun parseList(json: JSONObject): List<KugouArtistBrief> {
            val data = json.opt("data")
            val array = when (data) {
                is JSONArray -> data
                is JSONObject -> data.optJSONArray("info") ?: data.optJSONArray("list") ?: data.optJSONArray("artists")
                else -> null
            } ?: return emptyList()
            return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.mapNotNull { row ->
                val id = row.str("singerid", "artist_id", "AuthorID", "id", "mix_singer_id")
                    ?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val name = row.str("singername", "artist_name", "SingerName", "author_name", "name")
                    ?.replace(Regex("<[^>]*>"), "")?.trim().orEmpty()
                if (name.isBlank()) return@mapNotNull null
                KugouArtistBrief(
                    id = id,
                    name = name.split(Regex("[、,，]")).first().trim().ifBlank { name },
                    avatarUrl = resolveArtworkUrl(row.str("sizable_avatar", "imgurl", "img", "pic", "avatar_url")),
                )
            }
        }
    }
}

/** 酷狗歌手详情（`/artist/detail`）。 */
data class KugouArtistDetail(
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
    val description: String? = null,
    val songCount: Int = 0,
    val albumCount: Int = 0,
) {
    companion object {
        fun fromJson(json: JSONObject): KugouArtistDetail {
            val data = json.optJSONObject("data") ?: json
            return KugouArtistDetail(
                id = data.str("singerid", "artist_id", "AuthorID", "id").orEmpty(),
                name = data.str("singername", "artist_name", "SingerName", "name").orEmpty(),
                avatarUrl = resolveArtworkUrl(data.str("sizable_avatar", "imgurl", "img", "pic", "ImgUrl", "avatar_url")),
                description = data.str("intro", "description", "desc")?.takeIf(String::isNotBlank),
                songCount = data.longOf("songcount", "song_count").toInt(),
                albumCount = data.longOf("albumcount", "album_count").toInt(),
            )
        }
    }
}

/** 酷狗歌手单曲列表（`/artist/audios`）。 */
data class KugouArtistAudios(
    val songs: List<KugouSong> = emptyList(),
    val total: Int = 0,
) {
    companion object {
        fun fromJson(json: JSONObject): KugouArtistAudios {
            val raw = json.opt("data")
            val array = when (raw) {
                is JSONArray -> raw
                is JSONObject -> raw.optJSONArray("list") ?: raw.optJSONArray("songs") ?: raw.optJSONArray("info")
                else -> null
            }
            val songs = array?.let(KugouSong::parseArray).orEmpty()
            val total = when {
                json.has("total") -> json.longOf("total").toInt()
                raw is JSONObject -> raw.longOf("total", "total_count").toInt()
                else -> 0
            }
            return KugouArtistAudios(songs, total)
        }
    }
}
