package com.olbyine.music.data

import android.content.Context
import org.json.JSONArray

/**
 * 酷狗签到本地状态（移植自 MD3Music）：
 * - 本地打卡日期兜底：服务端 `/youth/month/vip/record` 有时不及时返回当天记录，
 *   用本地集合保证「今天签到后日历立即打勾」并跨重启保留；按 userid 隔离，切号/登出不串号；
 * - 「每日自动签到」开关：默认开启（对齐 MD3Music 的 autoReceiveVip）。
 * 非敏感数据，使用普通 SharedPreferences。
 */
class KugouSignInStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 指定账号本地已签到的日期集合（元素形如 `2026-12-17`）。 */
    fun signedDays(userid: String?): Set<String> {
        val key = keyOf(userid) ?: return emptySet()
        val raw = prefs.getString(key, null) ?: return emptySet()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }.toSet()
        }.getOrDefault(emptySet())
    }

    /** 标记某天已签到（幂等）。 */
    fun markSigned(userid: String?, day: String) {
        val key = keyOf(userid) ?: return
        if (day.isBlank()) return
        val current = signedDays(userid).toMutableSet()
        if (current.add(day)) {
            prefs.edit().putString(key, JSONArray(current).toString()).apply()
        }
    }

    /** 清除指定账号的本地打卡记录。 */
    fun clearSignedDays(userid: String?) {
        val key = keyOf(userid) ?: return
        prefs.edit().remove(key).apply()
    }

    /** 每日自动签到开关（全局设置，默认开启）。 */
    var autoSignIn: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SIGN_IN, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_SIGN_IN, value).apply()
        }

    private fun keyOf(userid: String?): String? =
        if (userid.isNullOrBlank()) null else "$KEY_PREFIX$userid"

    companion object {
        private const val PREFS = "kugou_sign_in"
        private const val KEY_PREFIX = "signed_uid_"
        private const val KEY_AUTO_SIGN_IN = "auto_sign_in"
    }
}
