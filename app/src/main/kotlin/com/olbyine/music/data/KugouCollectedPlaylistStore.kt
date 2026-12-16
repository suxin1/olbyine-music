package com.olbyine.music.data

import android.content.Context
import org.json.JSONArray

/**
 * 酷狗「已订阅歌单」的本地状态缓存。
 *
 * 酷狗服务端 apicache 约 2 分钟，订阅 / 取消后 `/user/playlist` 不会立刻反映，
 * 导致点了收藏 UI 没变化。这里把订阅状态即时写到本地，UI 优先读它并做乐观更新，
 * 下次成功拉取 `/user/playlist` 时再用真实数据校正。
 *
 * 按 userid 隔离，切号 / 登出不会串号。非敏感数据，用普通 SharedPreferences，
 * 不进备份白名单（登录后可从服务端重建）。
 */
class KugouCollectedPlaylistStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 读取当前账号的订阅集合（存的是歌单稳定标识：gid / listid / id）。 */
    fun collected(userid: String?): Set<String> {
        val key = keyOf(userid) ?: return emptySet()
        val raw = prefs.getString(key, null) ?: return emptySet()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapTo(HashSet()) { array.optString(it) }
        }.getOrDefault(emptySet()).filter { it.isNotBlank() }.toSet()
    }

    /** 即时标记订阅（true）或取消（false）。 */
    fun set(userid: String?, playlistKey: String, collected: Boolean) {
        val key = keyOf(userid) ?: return
        if (playlistKey.isBlank()) return
        val current = collected(userid).toMutableSet()
        if (collected) current += playlistKey else current -= playlistKey
        prefs.edit().putString(key, JSONArray(current).toString()).apply()
    }

    /** 用服务端真实列表校正：完全替换当前账号的缓存。 */
    fun replaceAll(userid: String?, keys: Collection<String>) {
        val key = keyOf(userid) ?: return
        val clean = keys.filter { it.isNotBlank() }.toSet()
        prefs.edit().putString(key, JSONArray(clean).toString()).apply()
    }

    /** 切号 / 登出时清空（传 null 清未登录桶；按 userid 清指定账号）。 */
    fun clear(userid: String?) {
        val key = keyOf(userid) ?: return
        prefs.edit().remove(key).apply()
    }

    private fun keyOf(userid: String?): String? =
        if (userid.isNullOrBlank()) null else "$KEY_PREFIX$userid"

    companion object {
        private const val PREFS = "kugou_collected_playlists"
        private const val KEY_PREFIX = "uid_"

        /** 歌单的稳定标识，供客户端与 UI 共用，保证写入与读取口径一致。 */
        fun keyOf(playlist: KugouPlaylistBrief): String =
            playlist.listCreateGid?.takeIf(String::isNotBlank)
                ?: playlist.globalCollectionId?.takeIf(String::isNotBlank)
                ?: playlist.listId.takeIf(String::isNotBlank)
                ?: playlist.id
    }
}
