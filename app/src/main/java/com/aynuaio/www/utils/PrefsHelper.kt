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

object PrefsHelper {
    /** 加密存储的文件名 */
    private const val FILE_ENCRYPTED = "linyu_prefs"

    private const val FILE_PLAIN = "linyu_prefs_plain"
    private const val SAVED_PASSWORD_LOGIN = "savedPasswordLogin"

    @Volatile private lateinit var prefs: SharedPreferences
    @Volatile private var encryptedPrefs: SharedPreferences? = null

    /** 本次运行是否退到了明文存储。给诊断位置留的观察口 */
    @Volatile var usingPlaintextFallback: Boolean = false
        private set

    private val gson = Gson()

    /** 是否已经 init 过。 */
    val isInitialized: Boolean get() = ::prefs.isInitialized

    @Synchronized
    fun init(context: Context) {
        if (isInitialized) return
        val appContext = context.applicationContext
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

        encryptedPrefs = encrypted
        if (encrypted != null) {
            prefs = encrypted
            usingPlaintextFallback = false
        } else {
            prefs = appContext.getSharedPreferences(FILE_PLAIN, Context.MODE_PRIVATE)
            usingPlaintextFallback = true
            AppLogger.w("加密存储初始化失败，本次运行使用明文存储（$FILE_PLAIN）")
        }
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

    var loginCode: String get() = prefs.getString("loginCode", "") ?: ""; set(v) = prefs.edit().putString("loginCode", v).apply()
    var userId: String get() = prefs.getString("userId", "") ?: ""; set(v) = prefs.edit().putString("userId", v).apply()
    var accountId: String get() = prefs.getString("accountId", "") ?: ""; set(v) = prefs.edit().putString("accountId", v).apply()
    var projectId: String get() = prefs.getString("projectId", "") ?: ""; set(v) = prefs.edit().putString("projectId", v).apply()
    var telephone: String get() = prefs.getString("telephone", "") ?: ""; set(v) = prefs.edit().putString("telephone", v).apply()
    var userName: String get() = prefs.getString("userName", "") ?: ""; set(v) = prefs.edit().putString("userName", v).apply()

    /**
     * 学号（`/account/info` 的 idCardNumber）。
     *
     * 登录响应里其实也有（`userAccount.idCardNumber`），但我们的模型以前没解析，
     * 所以老用户的 Prefs 里是空的——拉一次 /account/info 就会补上。
     */
    var userStudentId: String get() = prefs.getString("userStudentId", "") ?: ""
        set(v) = prefs.edit().putString("userStudentId", v).apply()

    /** 趣智校园钱包余额（`/account/wallet` 的 `money`，单位为元）。 */
    var walletBalance: String get() = prefs.getString("walletBalance", "") ?: ""
        set(v) = prefs.edit().putString("walletBalance", v).apply()
    var schoolName: String get() = prefs.getString("schoolName", "") ?: ""; set(v) = prefs.edit().putString("schoolName", v).apply()
    val isLoggedIn: Boolean get() = loginCode.isNotEmpty()
    var projectRoutingJson: String get() = prefs.getString("projectRoutingJson", "") ?: ""
        set(value) = prefs.edit().putString("projectRoutingJson", value).apply()
    fun saveAuth(lc: String, uid: String, aid: String, pid: String, phone: String, name: String?) {
        if (userId != uid || accountId != aid || projectId != pid) {
            projectRoutingJson = ""
            com.aynuaio.www.data.ProjectAuthRepository.clear()
        }
        prefs.edit().putString("loginCode", lc).putString("userId", uid)
            .putString("accountId", aid).putString("projectId", pid)
            .putString("telephone", phone).putString("userName", name ?: "").apply()
    }
    // ── U净洗衣会话（加密存储）与常用洗衣机 ──
    var ujingToken: String get() = prefs.getString("ujingToken", "") ?: ""
        set(v) = prefs.edit().putString("ujingToken", v).apply()
    var ujingMobile: String get() = prefs.getString("ujingMobile", "") ?: ""
        set(v) = prefs.edit().putString("ujingMobile", v).apply()
    var ujingTokenSavedAt: Long get() = prefs.getLong("ujingTokenSavedAt", 0L)
        set(v) = prefs.edit().putLong("ujingTokenSavedAt", v).apply()
    var ujingOnboardingSkipped: Boolean get() = prefs.getBoolean("ujingOnboardingSkipped", false)
        set(v) = prefs.edit().putBoolean("ujingOnboardingSkipped", v).apply()
    /** 常用洗衣机 JSON 列表：退出登录时保留，避免用户丢失收藏的机器。 */
    var ujingSavedDevicesJson: String get() = prefs.getString("ujingSavedDevicesJson", "") ?: ""
        set(v) = prefs.edit().putString("ujingSavedDevicesJson", v).apply()

    fun saveUjingSession(mobile: String, token: String, savedAt: Long = System.currentTimeMillis()) {
        prefs.edit()
            .putString("ujingMobile", mobile)
            .putString("ujingToken", token)
            .putLong("ujingTokenSavedAt", savedAt)
            .apply()
    }

    fun clearUjingSession() {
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
        } catch (_: Exception) {
            // 兜底：即使加密存储清理异常也不崩溃，登录态由内存态管理
        }
    }

    // ── 「我的」页面卡片顺序 / 已隐藏卡片（逗号分隔的枚举名） ──
    var userCardOrder: String get() = prefs.getString("userCardOrder", "") ?: ""; set(v) = prefs.edit().putString("userCardOrder", v).apply()
    var userHiddenCards: String get() = prefs.getString("userHiddenCards", "") ?: ""; set(v) = prefs.edit().putString("userHiddenCards", v).apply()
    var userProfileCardOrder: String get() = prefs.getString("userProfileCardOrder", "") ?: ""; set(v) = prefs.edit().putString("userProfileCardOrder", v).apply()
    var userProfileHiddenCards: String get() = prefs.getString("userProfileHiddenCards", "") ?: ""; set(v) = prefs.edit().putString("userProfileHiddenCards", v).apply()
    var userSettingsCardOrder: String get() = prefs.getString("userSettingsCardOrder", "") ?: ""; set(v) = prefs.edit().putString("userSettingsCardOrder", v).apply()
    var userSettingsHiddenCards: String get() = prefs.getString("userSettingsHiddenCards", "") ?: ""; set(v) = prefs.edit().putString("userSettingsHiddenCards", v).apply()

    val userFeatureCardOrder: String? get() = prefs.getString("userFeatureCardOrder", null)

    fun saveUserCardLayout(
        profileOrder: String,
        settingsOrder: String,
        featureOrder: String,
        profileHidden: String,
        settingsHidden: String
    ) {
        prefs.edit()
            .putString("userProfileCardOrder", profileOrder)
            .putString("userSettingsCardOrder", settingsOrder)
            .putString("userFeatureCardOrder", featureOrder)
            .putString("userProfileHiddenCards", profileHidden)
            .putString("userSettingsHiddenCards", settingsHidden)
            .apply()
    }

    fun getCachedBills(accountKey: String): List<BillItem> =
        BillHistoryCache.decode(prefs.getString(BillHistoryCache.keyFor(accountKey), "") ?: "")

    fun saveCachedBills(accountKey: String, bills: List<BillItem>) {
        prefs.edit().putString(BillHistoryCache.keyFor(accountKey), BillHistoryCache.encode(bills)).apply()
    }

    var themeMode: String
        get() = prefs.getString("themeMode", "SYSTEM") ?: "SYSTEM"
        set(value) = prefs.edit().putString("themeMode", value).apply()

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

    var electricityEnabled: Boolean get() = prefs.getBoolean("electricityEnabled", true)
        set(v) = prefs.edit().putBoolean("electricityEnabled", v).apply()

    /** 取件身份码上次停留的平台：pdd（默认）/ taobao。 */
    var pickupPlatform: String get() = prefs.getString("pickupPlatform", "pdd") ?: "pdd"
        set(v) = prefs.edit().putString("pickupPlatform", v).apply()

    /**
     * 拼多多「曾出码」非敏感提示（仅布尔值，不含码值/账号/凭据）。
     * 只用于重进活跃卡片时在后台尝试加载一次官方入口，绝不代表已登录。
     */
    var pddPickupEverReady: Boolean get() = prefs.getBoolean("pddPickupEverReady", false)
        set(v) = prefs.edit().putBoolean("pddPickupEverReady", v).apply()

    /**
     * 消费趋势卡片的视图状态（跨会话保留）。
     */
    var trendRange: String get() = prefs.getString("trendRange", "LAST_7_DAYS") ?: "LAST_7_DAYS"
        set(v) = prefs.edit().putString("trendRange", v).apply()

    var trendChartType: String get() = prefs.getString("trendChartType", "LINE") ?: "LINE"
        set(v) = prefs.edit().putString("trendChartType", v).apply()

    var trendCollapsed: Boolean get() = prefs.getBoolean("trendCollapsed", true)
        set(v) = prefs.edit().putBoolean("trendCollapsed", v).apply()

    // 退出后保留当日额度，重新登录不能重新获得已耗尽的次数；不同账户不会共享额度。
    fun useCodeOwner(): String = if (accountId.isBlank() || projectId.isBlank()) "" else "$projectId:$accountId"

    fun useCodeQuota(owner: String = useCodeOwner()): UseCodeQuota? = runCatching {
        if (owner.isEmpty()) null else gson.fromJson(prefs.getString("useCodeQuota_$owner", ""), UseCodeQuota::class.java)
    }.getOrNull()

    fun saveUseCodeQuota(owner: String, quota: UseCodeQuota) {
        if (owner.isNotEmpty()) prefs.edit().putString("useCodeQuota_$owner", gson.toJson(quota)).apply()
    }
}
