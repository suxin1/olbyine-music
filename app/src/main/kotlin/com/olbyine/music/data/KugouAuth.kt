package com.olbyine.music.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.olbyine.music.diagnostics.VerboseLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** 当前酷狗登录态（只有登录相关字段，UI 与客户端共用）。 */
data class KugouSession(
    val userid: String? = null,
    val token: String? = null,
    val vipToken: String? = null,
    val nickname: String? = null,
    val avatarUrl: String? = null,
    val vip: Boolean = false,
    val expired: Boolean = false,
) {
    /** 是否已登录（`token` 为空串只表示轻量状态尚未读到安全存储，仍视为已登录）。 */
    val loggedIn: Boolean get() = !userid.isNullOrBlank() && token != null

    /** 请求头 `Authorization` 的值；还没有凭据时返回 null，不带鉴权头。 */
    val authorization: String?
        get() {
            if (!loggedIn) return null
            val realToken = token?.takeIf(String::isNotBlank) ?: return null
            val uid = userid?.takeIf(String::isNotBlank) ?: return null
            return buildString {
                append("token=").append(realToken)
                append(";userid=").append(uid)
                vipToken?.takeIf(String::isNotBlank)?.let { append(";vip_token=").append(it) }
            }
        }

    val hasVipToken: Boolean get() = !vipToken.isNullOrBlank()
}

private data class KugouAccountRecord(
    val userid: String,
    val nickname: String? = null,
    val avatarUrl: String? = null,
    val vip: Boolean = false,
    val loginAt: Long = 0L,
    val expired: Boolean = false,
)

/**
 * 酷狗账号与凭据存储。
 *
 * - `token` / `vip_token` 存 [EncryptedSharedPreferences]（Android Keystore 主密钥）；
 *   部分设备主密钥创建失败时自动降级为普通 `SharedPreferences` 并记一条诊断日志，不崩溃、登录照常可用。
 * - `userid`、账号列表、昵称头像等非机密信息存普通 `SharedPreferences("kugou_account")`。
 * - 存储键名与 md3Music 对齐（`kugou_current_userid` / `kugou_userid_<uid>` / `kugou_token_<uid>`），
 *   便于将来迁移或在两个项目之间对照字段。
 * - 备份：[com.olbyine.music.data.BackupRepository] 的 stores 白名单不含 `kugou_account*`，凭据不会导出。
 */
class KugouAuth(context: Context) {
    companion object {
        private const val TAG = "KugouAuth"
        private const val PREFS = "kugou_account"
        private const val SECURE_PREFS = "kugou_account_secure"
        private const val SECURE_FALLBACK_PREFS = "kugou_account_secure_fallback"
        private const val KEY_CURRENT_USERID = "kugou_current_userid"
        private const val KEY_ACCOUNTS = "kugou_accounts"
        private fun userKey(userid: String) = "kugou_userid_$userid"
        private fun tokenKey(userid: String) = "kugou_token_$userid"
        private fun vipKey(userid: String) = "kugou_vip_token_$userid"
    }

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(KugouSession())
    val state: StateFlow<KugouSession> = _state.asStateFlow()

    @Volatile
    private var loaded = false

    @Volatile
    private var secureFallback = false

    /** 加密存储（或降级后的普通存储）；首次访问时创建，可能触发 Keystore 操作，请在 IO 线程调用。 */
    private val secure: SharedPreferences by lazy { openSecurePrefs() }

    init {
        // 只用普通 prefs 建立轻量状态，避免在构造时（可能在主线程）访问 Keystore。
        _state.value = lightSession()
    }

    private fun openSecurePrefs(): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                SECURE_PREFS,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        } catch (error: Throwable) {
            secureFallback = true
            VerboseLog.w(TAG, "加密存储不可用，酷狗凭据降级为普通存储", error)
            appContext.getSharedPreferences(SECURE_FALLBACK_PREFS, Context.MODE_PRIVATE)
        }
    }

    /** 是否已降级为普通存储（设置页可用于提示）。 */
    val usingFallbackStorage: Boolean get() = secureFallback

    /** 同步补齐 token（首次访问安全存储）；应在 IO 线程调用。 */
    fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (!loaded) loadLocked()
        }
    }

    /** 从磁盘重新读取登录态（应用启动、登录后刷新 UI 用）。 */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        synchronized(this) {
            loaded = false
            loadLocked()
        }
    }

    private fun loadLocked() {
        loaded = true
        try {
            val currentUid = prefs.getString(KEY_CURRENT_USERID, null)?.takeIf(String::isNotBlank)
            if (currentUid == null) {
                _state.value = KugouSession()
                return
            }
            val uid = prefs.getString(userKey(currentUid), currentUid)?.takeIf(String::isNotBlank) ?: currentUid
            var token = secure.getString(tokenKey(uid), null)
            var vipToken = secure.getString(vipKey(uid), null)

            // 兼容旧版明文键：迁入安全存储并删掉明文
            if (token.isNullOrBlank()) {
                val legacy = prefs.getString(tokenKey(uid), null)
                if (!legacy.isNullOrBlank()) {
                    secure.edit().putString(tokenKey(uid), legacy).commit()
                    prefs.edit().remove(tokenKey(uid)).apply()
                    token = legacy
                }
            }
            if (vipToken.isNullOrBlank()) {
                val legacyVip = prefs.getString(vipKey(uid), null)
                if (!legacyVip.isNullOrBlank()) {
                    secure.edit().putString(vipKey(uid), legacyVip).commit()
                    prefs.edit().remove(vipKey(uid)).apply()
                    vipToken = legacyVip
                }
            }

            if (token.isNullOrBlank()) {
                // 凭据不完整：清除残留状态，避免 UI 显示已登录但请求全 401
                prefs.edit().remove(KEY_CURRENT_USERID).remove(userKey(uid)).apply()
                _state.value = KugouSession()
                return
            }

            val record = parseAccounts().firstOrNull { it.userid == uid }
            _state.value = KugouSession(
                userid = uid,
                token = token,
                vipToken = vipToken?.takeIf(String::isNotBlank),
                nickname = record?.nickname,
                avatarUrl = record?.avatarUrl,
                vip = record?.vip ?: !vipToken.isNullOrBlank(),
                expired = record?.expired ?: false,
            )
        } catch (error: Throwable) {
            VerboseLog.w(TAG, "读取酷狗登录态失败", error)
            _state.value = lightSession()
        }
    }

    /** 仅从普通 prefs 构造的状态：有当前账号就视为已登录占位，`token=""` 表示待补齐。 */
    private fun lightSession(): KugouSession = runCatching {
        val currentUid = prefs.getString(KEY_CURRENT_USERID, null)?.takeIf(String::isNotBlank)
            ?: return@runCatching KugouSession()
        val record = parseAccounts().firstOrNull { it.userid == currentUid }
        KugouSession(
            userid = currentUid,
            token = "",
            nickname = record?.nickname,
            avatarUrl = record?.avatarUrl,
            vip = record?.vip ?: false,
            expired = record?.expired ?: false,
        )
    }.getOrDefault(KugouSession())

    /** 登录成功后保存凭据（多账号列表仍维护，但 P1 只切换当前账号）。 */
    suspend fun login(token: String, userid: String, vipToken: String?) = withContext(Dispatchers.IO) {
        ensureLoaded()
        val oldUid = _state.value.userid
        if (!oldUid.isNullOrBlank() && oldUid != userid) clearTokens(oldUid)

        val editor = secure.edit().putString(tokenKey(userid), token)
        if (!vipToken.isNullOrBlank()) editor.putString(vipKey(userid), vipToken) else editor.remove(vipKey(userid))
        editor.commit()

        prefs.edit()
            .putString(userKey(userid), userid)
            .putString(KEY_CURRENT_USERID, userid)
            .remove(tokenKey(userid))
            .remove(vipKey(userid))
            .apply()

        val records = parseAccounts().toMutableList()
        val index = records.indexOfFirst { it.userid == userid }
        val previous = records.getOrNull(index)
        val record = KugouAccountRecord(
            userid = userid,
            nickname = previous?.nickname,
            avatarUrl = previous?.avatarUrl,
            vip = previous?.vip ?: false,
            loginAt = System.currentTimeMillis() / 1000,
            expired = false,
        )
        if (index >= 0) records[index] = record else records += record
        saveAccounts(records)

        _state.value = KugouSession(
            userid = userid,
            token = token,
            vipToken = vipToken?.takeIf(String::isNotBlank),
            nickname = record.nickname,
            avatarUrl = record.avatarUrl,
            vip = record.vip,
            expired = false,
        )
    }

    /** 回填昵称 / 头像 / VIP 标记。 */
    suspend fun updateProfile(userid: String?, nickname: String?, avatarUrl: String?, vip: Boolean) = withContext(Dispatchers.IO) {
        ensureLoaded()
        val uid = userid?.takeIf(String::isNotBlank) ?: _state.value.userid?.takeIf(String::isNotBlank) ?: return@withContext
        val records = parseAccounts().toMutableList()
        val index = records.indexOfFirst { it.userid == uid }
        val previous = records.getOrNull(index)
        val updated = KugouAccountRecord(
            userid = uid,
            nickname = nickname?.takeIf(String::isNotBlank) ?: previous?.nickname,
            avatarUrl = avatarUrl?.takeIf(String::isNotBlank) ?: previous?.avatarUrl,
            vip = vip || (previous?.vip ?: false),
            loginAt = previous?.loginAt ?: 0L,
            expired = previous?.expired ?: false,
        )
        if (index >= 0) records[index] = updated else records += updated
        saveAccounts(records)
        val current = _state.value
        if (current.userid == uid) {
            _state.value = current.copy(
                nickname = updated.nickname,
                avatarUrl = updated.avatarUrl,
                vip = updated.vip,
            )
        }
    }

    /** 接口返回登录失效（20017 / 20018 / status=2）时标记过期，UI 据此提示重新登录。 */
    @Synchronized
    fun markExpired() {
        val current = _state.value
        val uid = current.userid?.takeIf(String::isNotBlank) ?: return
        if (!current.expired) _state.value = current.copy(expired = true)
        val records = parseAccounts().toMutableList()
        val index = records.indexOfFirst { it.userid == uid }
        if (index >= 0 && !records[index].expired) {
            records[index] = records[index].copy(expired = true)
            saveAccounts(records)
        }
    }

    /** 退出登录：清掉当前账号的 token / 文件键与账号列表条目（P2 多账号之前直接移除）。 */
    suspend fun logout() = withContext(Dispatchers.IO) {
        ensureLoaded()
        val uid = _state.value.userid?.takeIf(String::isNotBlank)
            ?: prefs.getString(KEY_CURRENT_USERID, null)?.takeIf(String::isNotBlank)
        if (uid != null) {
            clearTokens(uid)
            prefs.edit()
                .remove(KEY_CURRENT_USERID)
                .remove(userKey(uid))
                .remove(tokenKey(uid))
                .remove(vipKey(uid))
                .commit()
            saveAccounts(parseAccounts().filterNot { it.userid == uid })
        }
        _state.value = KugouSession()
    }

    private fun clearTokens(uid: String) {
        secure.edit().remove(tokenKey(uid)).remove(vipKey(uid)).apply()
    }

    private fun parseAccounts(): List<KugouAccountRecord> = runCatching {
        val raw = prefs.getString(KEY_ACCOUNTS, null) ?: return@runCatching emptyList()
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            val row = array.optJSONObject(index) ?: return@mapNotNull null
            val uid = row.optString("userid").takeIf(String::isNotBlank) ?: return@mapNotNull null
            KugouAccountRecord(
                userid = uid,
                nickname = row.optString("nickname").takeIf(String::isNotBlank),
                avatarUrl = row.optString("avatarUrl").takeIf(String::isNotBlank),
                vip = row.optBoolean("vip", false),
                loginAt = row.optLong("loginAt", 0L),
                expired = row.optBoolean("expired", false),
            )
        }
    }.getOrDefault(emptyList())

    private fun saveAccounts(records: List<KugouAccountRecord>) {
        val array = JSONArray()
        records.forEach { record ->
            array.put(
                JSONObject()
                    .put("userid", record.userid)
                    .put("nickname", record.nickname ?: "")
                    .put("avatarUrl", record.avatarUrl ?: "")
                    .put("vip", record.vip)
                    .put("loginAt", record.loginAt)
                    .put("expired", record.expired),
            )
        }
        prefs.edit().putString(KEY_ACCOUNTS, array.toString()).apply()
    }
}
