package com.aynuaio.www.utils

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.aynuaio.www.data.BillHistoryCache
import com.aynuaio.www.data.UseCodeQuota
import com.aynuaio.www.data.PowerSnapshot
import com.aynuaio.www.model.BillItem
import org.json.JSONObject
import java.security.SecureRandom

object PrefsHelper {
    /** 加密存储的文件名 */
    private const val FILE_ENCRYPTED = "linyu_prefs"
    /** 旧版明文回退文件：只用于一次性迁移并立即删除，绝不再写入敏感数据。 */
    private const val FILE_PLAIN = "linyu_prefs_plain"
    /** 主题、卡片布局等非敏感界面偏好，始终放在独立明文文件。 */
    private const val FILE_UI_PREFS = "linyu_prefs_ui"
    private const val SAVED_PASSWORD_LOGIN = "savedPasswordLogin"
    private const val BUNDLE_CACHE_HMAC_KEY = "pddBundleCacheHmacKey"

    private val SENSITIVE_KEYS = setOf(
        "loginCode", "userId", "accountId", "projectId", "telephone", "userName",
        "userStudentId", "walletBalance", "schoolName", "projectRoutingJson",
        "ujingToken", "ujingMobile", "ujingTokenSavedAt", "ujingSavedDevicesJson",
        "verifiedStudent", "powerSnapshot", SAVED_PASSWORD_LOGIN
    )
    private val UI_KEYS = setOf(
        "ujingOnboardingSkipped", "userCardOrder", "userHiddenCards",
        "userProfileCardOrder", "userProfileHiddenCards", "userSettingsCardOrder",
        "userSettingsHiddenCards", "userFeatureCardOrder", "themeMode",
        "electricityEnabled", "pickupPlatform", "pddPickupEverReady",
        "pickupLogoutCleanupPending", "trendRange", "trendChartType", "trendCollapsed"
    )

    @Volatile private lateinit var prefs: SharedPreferences
    @Volatile private lateinit var uiPrefs: SharedPreferences
    @Volatile private var encryptedPrefs: SharedPreferences? = null
    @Volatile private var appContextRef: Context? = null

    /** 本次运行是否因加密存储不可用而禁用了敏感偏好读写。给诊断位置留的观察口 */
    @Volatile var usingPlaintextFallback: Boolean = false
        private set

    private val gson = Gson()
    private val secureRandom = SecureRandom()

    /** 是否已经 init 过。 */
    val isInitialized: Boolean get() = ::prefs.isInitialized

    internal data class InitOutcome(
        val encryptedActive: Boolean,
        val legacyPlainDestroyed: Boolean
    )

    @Synchronized
    fun init(context: Context) {
        if (isInitialized) return
        val appContext = context.applicationContext
        appContextRef = appContext
        val legacyPlain = runCatching {
            appContext.getSharedPreferences(FILE_PLAIN, Context.MODE_PRIVATE)
        }.getOrNull()
        val ui = appContext.getSharedPreferences(FILE_UI_PREFS, Context.MODE_PRIVATE)

        val encrypted = try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                FILE_ENCRYPTED,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            null
        }

        initializeStores(legacyPlain, encrypted, ui) { destroyLegacyPlain(appContext, legacyPlain) }
    }

    /**
     * Full initialization/migration decision shared by production [init] and unit tests.
     * UI migration must succeed before its legacy plaintext source can be retired; a
     * corrupted encrypted store is handled without throwing and leaves sensitive access
     * fail-closed.
     */
    @Synchronized
    internal fun initializeStores(
        legacyPlain: SharedPreferences?,
        encrypted: SharedPreferences?,
        ui: SharedPreferences,
        destroyPlain: () -> Boolean
    ): InitOutcome {
        val encryptedAll = encrypted?.let { runCatching { it.all }.getOrNull() }
        val secureUsable = encrypted != null && encryptedAll != null
        val legacyAll = legacyPlain?.let { runCatching { it.all }.getOrNull() }
        uiPrefs = ui
        encryptedPrefs = if (secureUsable) encrypted else null

        if (secureUsable) {
            prefs = encrypted!!
            usingPlaintextFallback = false
            if (!migrateUiPrefs(encrypted!!, ui, uiEntriesForMigration(encryptedAll!!))) {
                AppLogger.w("旧版界面偏好从加密文件迁移失败，保留原值以便下次重试")
            }
            if (legacyPlain == null) return InitOutcome(encryptedActive = true, legacyPlainDestroyed = false)
            val legacyUiOk = legacyAll != null &&
                migrateUiPrefs(legacyPlain, ui, uiEntriesForMigration(legacyAll))
            val sensitiveOk = legacyAll != null && migrateSensitiveEntries(legacyAll, encrypted!!)
            if (!legacyUiOk) AppLogger.w("旧版界面偏好从明文文件迁移失败，保留原文件以便下次重试")
            if (!sensitiveOk) AppLogger.w("旧明文敏感偏好迁移提交失败，保留原文件以便下次重试")
            // 只有 UI 与敏感键全部迁移成功后才退役旧明文文件。
            val shouldDestroy = legacyUiOk && sensitiveOk
            val destroyed = if (shouldDestroy) runCatching { destroyPlain() }.getOrDefault(false) else false
            if (shouldDestroy && !destroyed) AppLogger.w("旧明文偏好清理失败，将在下次启动重试")
            return InitOutcome(encryptedActive = true, legacyPlainDestroyed = destroyed)
        }

        // 失败即关闭：敏感读写全部禁用；prefs 指向独立 UI 文件，绝不写入敏感数据。
        prefs = ui
        usingPlaintextFallback = true
        if (encrypted != null) {
            AppLogger.w("加密偏好读取失败，已禁用敏感偏好读写并保留旧明文界面数据以便恢复")
        } else {
            AppLogger.w("加密存储初始化失败，已禁用敏感偏好读写，请清除应用数据后重试")
        }
        if (legacyPlain == null) return InitOutcome(encryptedActive = false, legacyPlainDestroyed = false)
        val legacyUiOk = legacyAll != null &&
            migrateUiPrefs(legacyPlain, ui, uiEntriesForMigration(legacyAll))
        // 即使 UI 迁移失败也先尝试清除旧明文中的敏感键，维持敏感数据失败关闭并保留 UI 供重试。
        val sensitiveCleared = legacyAll != null && clearSensitiveKeys(legacyPlain, legacyAll)
        if (!legacyUiOk) AppLogger.w("旧版界面偏好从明文文件迁移失败，保留原文件以便下次重试")
        if (!sensitiveCleared) AppLogger.w("旧明文敏感偏好清理失败，将在下次启动重试")
        val shouldDestroy = legacyUiOk && sensitiveCleared
        val destroyed = if (shouldDestroy) runCatching { destroyPlain() }.getOrDefault(false) else false
        if (shouldDestroy && !destroyed) AppLogger.w("旧明文偏好清理失败，将在下次启动重试")
        return InitOutcome(encryptedActive = false, legacyPlainDestroyed = destroyed)
    }

    @Synchronized
    internal fun migrateLegacyPlain(legacy: SharedPreferences, secure: SharedPreferences): Boolean {
        val all = runCatching { legacy.all }.getOrNull() ?: return false
        return migrateSensitiveEntries(all, secure)
    }

    internal fun migrateSensitiveEntries(legacyAll: Map<String, *>, secure: SharedPreferences): Boolean {
        val entries = sensitiveEntriesForMigration(legacyAll)
        if (entries.isEmpty()) return true
        return try {
            val editor = secure.edit()
            for ((key, value) in entries) {
                if (secure.contains(key)) continue
                putPreference(editor, key, value)
            }
            editor.commit()
        } catch (_: Exception) {
            false
        }
    }

    internal fun clearSensitiveKeys(legacy: SharedPreferences, legacyAll: Map<String, *>): Boolean {
        val sensitiveKeys = legacyAll.keys.filter { isSensitivePrefsKey(it) }
        if (sensitiveKeys.isEmpty()) return true
        return try {
            val editor = legacy.edit()
            sensitiveKeys.forEach { editor.remove(it) }
            editor.commit()
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    internal fun migrateUiPrefs(source: SharedPreferences, target: SharedPreferences, entries: Map<String, Any>): Boolean {
        if (entries.isEmpty()) return true
        return try {
            val editor = target.edit()
            var changed = false
            for ((key, value) in entries) {
                if (target.contains(key)) continue
                putPreference(editor, key, value)
                changed = true
            }
            if (!changed) true else editor.commit()
        } catch (_: Exception) {
            false
        }
    }

    private fun putPreference(editor: SharedPreferences.Editor, key: String, value: Any) {
        when (value) {
            is String -> editor.putString(key, value)
            is Long -> editor.putLong(key, value)
            is Int -> editor.putInt(key, value)
            is Float -> editor.putFloat(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
        }
    }

    private fun destroyLegacyPlain(appContext: Context, legacy: SharedPreferences?): Boolean {
        if (legacy == null) return true
        // 覆盖清除并删除整个文件，避免旧版本留下的明文副本继续可读；两者都成功才算清理完成。
        val cleared = runCatching { legacy.edit().clear().commit() }.getOrDefault(false)
        val deleted = runCatching { appContext.deleteSharedPreferences(FILE_PLAIN) }.getOrDefault(false)
        return cleared && deleted
    }

    internal fun isSensitivePrefsKey(key: String): Boolean =
        key in SENSITIVE_KEYS ||
            key.startsWith("billCache_") ||
            key.startsWith("useCodeQuota_")

    internal fun sensitiveEntriesForMigration(all: Map<String, *>): Map<String, Any> =
        all.entries.mapNotNull { (key, value) ->
            if (value != null && isSensitivePrefsKey(key)) key to value else null
        }.toMap()

    internal fun uiEntriesForMigration(all: Map<String, *>): Map<String, Any> =
        all.entries.mapNotNull { (key, value) ->
            if (value != null && key in UI_KEYS) key to value else null
        }.toMap()

    private fun uiString(key: String, default: String = ""): String {
        if (uiPrefs.contains(key)) return uiPrefs.getString(key, default) ?: default
        val secure = encryptedPrefs
        if (secure != null && secure.contains(key)) return secure.getString(key, default) ?: default
        return default
    }

    private fun uiStringOrNull(key: String): String? {
        if (uiPrefs.contains(key)) return uiPrefs.getString(key, null)
        val secure = encryptedPrefs
        if (secure != null && secure.contains(key)) return secure.getString(key, null)
        return null
    }

    private fun uiBoolean(key: String, default: Boolean): Boolean {
        if (uiPrefs.contains(key)) return uiPrefs.getBoolean(key, default)
        val secure = encryptedPrefs
        if (secure != null && secure.contains(key)) return secure.getBoolean(key, default)
        return default
    }

    private fun sensitiveString(key: String, default: String = ""): String =
        if (usingPlaintextFallback) default else prefs.getString(key, default) ?: default

    private fun setSensitiveString(key: String, value: String) {
        if (usingPlaintextFallback) return
        prefs.edit().putString(key, value).apply()
    }

    // ── Auth ──
    internal class SavedPasswordLogin(val phone: String, val password: String)

    internal fun loadSavedPasswordLogin(): SavedPasswordLogin? {
        val secure = encryptedPrefs ?: return null
        return try { readSavedPasswordLogin(secure) } catch (_: Exception) { null }
    }

    internal fun savePasswordLogin(phone: String, password: String): Boolean {
        val secure = encryptedPrefs ?: return false
        if (phone.length != 11 || password.isEmpty()) return false
        return try {
            val entry = JSONObject().put("phone", phone).put("password", password)
            secure.edit().putString(SAVED_PASSWORD_LOGIN, entry.toString()).commit()
        } catch (_: Exception) {
            false
        }
    }

    internal fun clearSavedPasswordLogin(phone: String): Boolean {
        val secure = encryptedPrefs ?: return false
        return try {
            if (readSavedPasswordLogin(secure)?.phone != phone) true
            else secure.edit().remove(SAVED_PASSWORD_LOGIN).commit()
        } catch (_: Exception) {
            false
        }
    }

    private fun readSavedPasswordLogin(secure: SharedPreferences): SavedPasswordLogin? {
        val entry = JSONObject(secure.getString(SAVED_PASSWORD_LOGIN, null) ?: return null)
        val phone = entry.getString("phone")
        val password = entry.getString("password")
        return if (phone.length == 11 && password.isNotEmpty()) SavedPasswordLogin(phone, password) else null
    }

    var loginCode: String get() = sensitiveString("loginCode"); set(v) = setSensitiveString("loginCode", v)
    var userId: String get() = sensitiveString("userId"); set(v) = setSensitiveString("userId", v)
    var accountId: String get() = sensitiveString("accountId"); set(v) = setSensitiveString("accountId", v)
    var projectId: String get() = sensitiveString("projectId"); set(v) = setSensitiveString("projectId", v)
    var telephone: String get() = sensitiveString("telephone"); set(v) = setSensitiveString("telephone", v)
    var userName: String get() = sensitiveString("userName"); set(v) = setSensitiveString("userName", v)

    /**
     * 学号（`/account/info` 的 idCardNumber）。
     *
     * 登录响应里其实也有（`userAccount.idCardNumber`），但我们的模型以前没解析，
     * 所以老用户的 Prefs 里是空的——拉一次 /account/info 就会补上。
     */
    var userStudentId: String get() = sensitiveString("userStudentId")
        set(v) = setSensitiveString("userStudentId", v)

    /** 趣智校园钱包余额（`/account/wallet` 的 `money`，单位为元）。 */
    var walletBalance: String get() = sensitiveString("walletBalance")
        set(v) = setSensitiveString("walletBalance", v)
    var schoolName: String get() = sensitiveString("schoolName"); set(v) = setSensitiveString("schoolName", v)
    val isLoggedIn: Boolean get() = loginCode.isNotEmpty()
    var projectRoutingJson: String get() = sensitiveString("projectRoutingJson")
        set(value) = setSensitiveString("projectRoutingJson", value)
    fun saveAuth(lc: String, uid: String, aid: String, pid: String, phone: String, name: String?): Boolean {
        if (usingPlaintextFallback) return false
        return try {
            if (userId != uid || accountId != aid || projectId != pid) {
                projectRoutingJson = ""
                com.aynuaio.www.data.ProjectAuthRepository.clear()
            }
            prefs.edit().putString("loginCode", lc).putString("userId", uid)
                .putString("accountId", aid).putString("projectId", pid)
                .putString("telephone", phone).putString("userName", name ?: "").commit()
        } catch (_: Exception) {
            false
        }
    }
    // ── U净洗衣会话（加密存储）与常用洗衣机 ──
    var ujingToken: String get() = sensitiveString("ujingToken")
        set(v) = setSensitiveString("ujingToken", v)
    var ujingMobile: String get() = sensitiveString("ujingMobile")
        set(v) = setSensitiveString("ujingMobile", v)
    var ujingTokenSavedAt: Long
        get() = if (usingPlaintextFallback) 0L else prefs.getLong("ujingTokenSavedAt", 0L)
        set(v) { if (!usingPlaintextFallback) prefs.edit().putLong("ujingTokenSavedAt", v).apply() }
    var ujingOnboardingSkipped: Boolean
        get() = uiBoolean("ujingOnboardingSkipped", false)
        set(v) = uiPrefs.edit().putBoolean("ujingOnboardingSkipped", v).apply()
    /** 常用洗衣机 JSON 列表：退出登录时保留，避免用户丢失收藏的机器。 */
    var ujingSavedDevicesJson: String get() = sensitiveString("ujingSavedDevicesJson")
        set(v) = setSensitiveString("ujingSavedDevicesJson", v)

    fun saveUjingSession(mobile: String, token: String, savedAt: Long = System.currentTimeMillis()): Boolean {
        if (usingPlaintextFallback) return false
        return try {
            prefs.edit()
                .putString("ujingMobile", mobile)
                .putString("ujingToken", token)
                .putLong("ujingTokenSavedAt", savedAt)
                .commit()
        } catch (_: Exception) {
            false
        }
    }

    fun clearUjingSession() {
        if (usingPlaintextFallback) return
        try {
            prefs.edit()
                .remove("ujingToken")
                .remove("ujingMobile")
                .remove("ujingTokenSavedAt")
                .apply()
        } catch (_: Exception) {
        }
    }

    fun clear(clearUjing: Boolean = true) {
        com.aynuaio.www.api.NetworkModule.updateAuth("", "", "", "", "")
        com.aynuaio.www.data.ProjectAuthRepository.clear()
        try {
            val editor = prefs.edit()
            editor.remove("loginCode").remove("userId").remove("accountId")
                .remove("projectId").remove("telephone").remove("userName")
                .remove("projectRoutingJson")
                .remove("userStudentId")
                .remove("walletBalance")
            if (clearUjing) {
                editor.remove("ujingToken")
                    .remove("ujingMobile")
                    .remove("ujingTokenSavedAt")
                    .remove("ujingOnboardingSkipped")
            }
            prefs.all.keys
                .filter { it.startsWith("billCache_") }
                .forEach { editor.remove(it) }
            editor.apply()
            runCatching { encryptedPrefs?.edit()?.remove(SAVED_PASSWORD_LOGIN)?.commit() }
            runCatching { uiPrefs.edit().remove("pddPickupEverReady").apply() }
        } catch (_: Exception) {
            // 兜底：即使加密存储清理异常也不崩溃，登录态由内存态管理
        }
        appContextRef?.let { ctx ->
            val destroyed = destroyLegacyPlain(ctx, runCatching {
                ctx.getSharedPreferences(FILE_PLAIN, Context.MODE_PRIVATE)
            }.getOrNull())
            if (!destroyed) AppLogger.w("旧明文偏好清理失败，将在下次启动重试")
        }
    }

    // ── 「我的」页面卡片顺序 / 已隐藏卡片（逗号分隔的枚举名） ──
    var userCardOrder: String get() = uiString("userCardOrder"); set(v) = uiPrefs.edit().putString("userCardOrder", v).apply()
    var userHiddenCards: String get() = uiString("userHiddenCards"); set(v) = uiPrefs.edit().putString("userHiddenCards", v).apply()
    var userProfileCardOrder: String get() = uiString("userProfileCardOrder"); set(v) = uiPrefs.edit().putString("userProfileCardOrder", v).apply()
    var userProfileHiddenCards: String get() = uiString("userProfileHiddenCards"); set(v) = uiPrefs.edit().putString("userProfileHiddenCards", v).apply()
    var userSettingsCardOrder: String get() = uiString("userSettingsCardOrder"); set(v) = uiPrefs.edit().putString("userSettingsCardOrder", v).apply()
    var userSettingsHiddenCards: String get() = uiString("userSettingsHiddenCards"); set(v) = uiPrefs.edit().putString("userSettingsHiddenCards", v).apply()

    val userFeatureCardOrder: String? get() = uiStringOrNull("userFeatureCardOrder")

    fun saveUserCardLayout(
        profileOrder: String,
        settingsOrder: String,
        featureOrder: String,
        profileHidden: String,
        settingsHidden: String
    ) {
        uiPrefs.edit()
            .putString("userProfileCardOrder", profileOrder)
            .putString("userSettingsCardOrder", settingsOrder)
            .putString("userFeatureCardOrder", featureOrder)
            .putString("userProfileHiddenCards", profileHidden)
            .putString("userSettingsHiddenCards", settingsHidden)
            .apply()
    }

    fun getCachedBills(accountKey: String): List<BillItem> =
        BillHistoryCache.decode(sensitiveString(BillHistoryCache.keyFor(accountKey)))

    fun saveCachedBills(accountKey: String, bills: List<BillItem>) {
        if (usingPlaintextFallback) return
        prefs.edit().putString(BillHistoryCache.keyFor(accountKey), BillHistoryCache.encode(bills)).apply()
    }

    var themeMode: String
        get() = uiString("themeMode", "SYSTEM")
        set(value) = uiPrefs.edit().putString("themeMode", value).apply()

    // 教务绑定不允许降级写入明文存储。
    val verifiedStudent: String?
        get() = encryptedPrefs?.getString("verifiedStudent", null)?.takeIf { it.matches(Regex("[0-9]{8,14}")) }

    internal fun saveVerifiedStudent(id: String?): Boolean {
        val secure = encryptedPrefs ?: return false
        secure.edit().remove("powerSnapshot").putString("verifiedStudent", id).apply()
        return true
    }

    internal var powerSnapshot: PowerSnapshot?
        get() = runCatching {
            val json = encryptedPrefs?.getString("powerSnapshot", null) ?: return null
            gson.fromJson(json, PowerSnapshot::class.java)
        }.getOrNull()
        set(value) {
            encryptedPrefs?.edit()?.putString("powerSnapshot", value?.let { gson.toJson(it) })?.apply()
        }

    var electricityEnabled: Boolean get() = uiBoolean("electricityEnabled", true)
        set(v) = uiPrefs.edit().putBoolean("electricityEnabled", v).apply()

    /** 取件身份码上次停留的平台：pdd（默认）/ taobao。 */
    var pickupPlatform: String get() = uiString("pickupPlatform", "pdd")
        set(v) = uiPrefs.edit().putString("pickupPlatform", v).apply()

    /**
     * 拼多多「曾出码」非敏感提示（仅布尔值，不含码值/账号/凭据）。
     * 只用于重进活跃卡片时在后台尝试加载一次官方入口，绝不代表已登录。
     */
    var pddPickupEverReady: Boolean get() = uiBoolean("pddPickupEverReady", false)
        set(v) = uiPrefs.edit().putBoolean("pddPickupEverReady", v).apply()

    /** 应用级注销后取件 WebView 清理尚未确认完成时持久化，阻止跨进程复用旧会话。 */
    val pickupLogoutCleanupPending: Boolean get() = uiBoolean("pickupLogoutCleanupPending", false)

    /** 同步落盘门禁标记并返回 commit 结果；应用退出前必须先确认写入成功。 */
    fun setPickupLogoutCleanupPending(pending: Boolean): Boolean = try {
        uiPrefs.edit().putBoolean("pickupLogoutCleanupPending", pending).commit()
    } catch (_: Exception) {
        false
    }

    /**
     * 消费趋势卡片的视图状态（跨会话保留）。
     */
    var trendRange: String get() = uiString("trendRange", "LAST_7_DAYS")
        set(v) = uiPrefs.edit().putString("trendRange", v).apply()

    var trendChartType: String get() = uiString("trendChartType", "LINE")
        set(v) = uiPrefs.edit().putString("trendChartType", v).apply()

    var trendCollapsed: Boolean get() = uiBoolean("trendCollapsed", true)
        set(v) = uiPrefs.edit().putBoolean("trendCollapsed", v).apply()

    // 退出后保留当日额度，重新登录不能重新获得已耗尽的次数；不同账户不会共享额度。
    fun useCodeOwner(): String = if (accountId.isBlank() || projectId.isBlank()) "" else "$projectId:$accountId"

    fun useCodeQuota(owner: String = useCodeOwner()): UseCodeQuota? = runCatching {
        if (owner.isEmpty()) null else gson.fromJson(sensitiveString("useCodeQuota_$owner"), UseCodeQuota::class.java)
    }.getOrNull()

    fun saveUseCodeQuota(owner: String, quota: UseCodeQuota) {
        if (owner.isEmpty() || usingPlaintextFallback) return
        prefs.edit().putString("useCodeQuota_$owner", gson.toJson(quota)).apply()
    }

    /**
     * 远程 JS 磁盘缓存的完整性密钥。只保存在加密偏好中；加密不可用时返回 null，
     * 调用方应禁用磁盘缓存而不是退回到可被本地篡改的缓存文件。
     */
    @Synchronized
    fun bundleCacheHmacKey(): ByteArray? {
        val secure = encryptedPrefs ?: return null
        return try {
            val stored = secure.getString(BUNDLE_CACHE_HMAC_KEY, null)
            if (!stored.isNullOrBlank()) {
                android.util.Base64.decode(stored, android.util.Base64.NO_WRAP)
            } else {
                val raw = ByteArray(32).also(secureRandom::nextBytes)
                val encoded = android.util.Base64.encodeToString(raw, android.util.Base64.NO_WRAP)
                if (!secure.edit().putString(BUNDLE_CACHE_HMAC_KEY, encoded).commit()) return null
                raw
            }
        } catch (_: Exception) {
            null
        }
    }
}
