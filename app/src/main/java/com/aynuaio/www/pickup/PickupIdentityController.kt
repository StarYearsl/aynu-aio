package com.aynuaio.www.pickup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebSettings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.aynuaio.www.utils.AppLogger
import com.aynuaio.www.utils.PrefsHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PickupPlatform(val key: String, val label: String) {
    PDD("pdd", "拼多多"),
    TAOBAO("taobao", "淘宝");

    companion object {
        fun fromKey(key: String?): PickupPlatform =
            entries.firstOrNull { it.key == key } ?: PDD
    }
}

enum class TaobaoStage {
    IDLE, LOADING, READY, EXPIRED, LOGIN_REQUIRED, NEED_VERIFY, NEED_BIND,
    UNSUPPORTED_FORMAT, INVALID_EXPIRY, NETWORK_ERROR, SERVICE_UNAVAILABLE
}

data class TaobaoUiState(
    val stage: TaobaoStage = TaobaoStage.IDLE,
    val code: String? = null,
    val expiresAt: Long = 0L,
    val message: String? = null,
    val lastAttemptAt: Long = 0L,
    val sessionGeneration: Long = 0L
)

enum class PddStage {
    IDLE, LOADING_LOGIN, NEED_LOGIN, WAITING_CONFIRMATION, VERIFICATION, LOADING_IDENTITY,
    READY, EXPIRED, NETWORK_ERROR, SERVICE_UNAVAILABLE, SSL_ERROR, DEGRADED
}

data class PddUiState(
    val stage: PddStage = PddStage.IDLE,
    val message: String? = null,
    val generation: Long = 0L
)

/**
 * Owns both independent platforms. Taobao fetches route 2 natively from the
 * WebView-owned cookie jar; Pinduoduo never exposes credentials to native code.
 * Each platform has its own session generation so logout/relogin invalidates
 * late async results without touching the other platform.
 */
class PickupIdentityController(
    context: Context,
    private val now: () -> Long = { System.currentTimeMillis() },
    taobaoProvider: TaobaoIdentityProvider? = null,
    launchApp: ((String) -> Boolean)? = null
) {
    private val appContext = context.applicationContext
    private val taobaoProvider: TaobaoIdentityProvider = taobaoProvider ?: TaobaoIdentityProvider(
        cookies = object : CookieAccess {
            override fun read(url: String): String? = CookieManager.getInstance().getCookie(url)
            override fun write(url: String, setCookieLine: String) {
                CookieManager.getInstance().setCookie(url, setCookieLine)
            }
        },
        transport = HttpsHttpTransport,
        userAgent = {
            runCatching { WebSettings.getDefaultUserAgent(appContext) }
                .getOrDefault(TaobaoIdentityProvider.DEFAULT_USER_AGENT)
        }
    )
    private val launchApp: (String) -> Boolean = launchApp ?: { link -> launchPddApp(appContext, link) }
    private val qrTempStore = PddQrTempStore(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var selectedPlatform by mutableStateOf(PickupPlatform.fromKey(PrefsHelper.pickupPlatform))
        private set
    var taobao by mutableStateOf(TaobaoUiState())
        private set
    var pdd by mutableStateOf(PddUiState())
        private set
    var taobaoLoginOpen by mutableStateOf(false)
        private set
    var pddLoggingOut by mutableStateOf(false)
        private set
    var pddGeneration = 0L
        private set
    var pddFullscreen by mutableStateOf(false)
        private set
    var pddEverReadyHint by mutableStateOf(PrefsHelper.pddPickupEverReady)
        private set
    var pddSecureBridgeAvailable by mutableStateOf(true)
        private set
    var appLogoutCleanupPending by mutableStateOf(PrefsHelper.pickupLogoutCleanupPending)
        private set
    var appLogoutCleanupFailed by mutableStateOf(false)
        private set
    var toast by mutableStateOf<String?>(null)

    private var taobaoActive = false
    private var taobaoJob: Job? = null
    private var taobaoRequestSeq = 0L
    private var taobaoSession = 0L
    private var taobaoAutoBlocked = false
    private var awaitingPddExternalReturn = false
    private var qrCleanupJob: Job? = null

    init {
        if (appLogoutCleanupPending) startAppLogoutCleanup()
    }

    private fun isPickupBlocked(): Boolean =
        PickupLogoutPolicy.blocksPickupAccess(appLogoutCleanupPending, appLogoutCleanupFailed)

    // ── Platform selection ──

    fun selectPlatform(platform: PickupPlatform) {
        if (isPickupBlocked() || platform == selectedPlatform) return
        if (selectedPlatform == PickupPlatform.TAOBAO) setTaobaoActive(false)
        if (selectedPlatform == PickupPlatform.PDD) qrTempStore.delete()
        selectedPlatform = platform
        PrefsHelper.pickupPlatform = platform.key
        // Foreground platform switch keeps the live PDD WebView and its state; only the
        // full-screen overlay is collapsed. Returning to PDD validates the official code.
        pddFullscreen = PddPresentationPolicy.onPlatformLeft()
    }

    fun consumeToast(): String? {
        val value = toast
        toast = null
        return value
    }

    // ── Taobao route 2 ──

    fun setTaobaoActive(active: Boolean) {
        if (active && isPickupBlocked()) return
        if (active == taobaoActive) return
        taobaoActive = active
        if (!active) {
            cancelTaobaoRequest()
            if (taobao.stage == TaobaoStage.LOADING) {
                taobao = taobao.copy(stage = TaobaoStage.IDLE, code = null, expiresAt = 0L, message = null)
            }
            return
        }
        val needsCode = taobao.stage != TaobaoStage.READY || taobao.code == null || taobao.expiresAt <= now()
        if (needsCode && !taobaoAutoBlocked) {
            fetchTaobao(manual = false)
        }
    }

    private fun cancelTaobaoRequest() {
        taobaoRequestSeq++
        taobaoJob?.cancel()
        taobaoJob = null
    }

    fun refreshTaobao() {
        if (isPickupBlocked()) return
        if (taobaoAutoBlocked) taobaoAutoBlocked = false
        val last = taobao.lastAttemptAt
        if (!taobaoActive) return
        if (last > 0L && now() - last < PickupIdentityPolicy.MIN_REFRESH_INTERVAL_MS) {
            toast = "操作过于频繁，请稍后再试"
            return
        }
        fetchTaobao(manual = true)
    }

    private fun fetchTaobao(manual: Boolean) {
        if (isPickupBlocked() || !taobaoActive) return
        if (taobaoJob?.isActive == true) return
        val startedAt = now()
        val last = taobao.lastAttemptAt
        if (!manual && last > 0L && startedAt - last < PickupIdentityPolicy.MIN_REFRESH_INTERVAL_MS) return
        if (manual && last > 0L && startedAt - last < PickupIdentityPolicy.MIN_REFRESH_INTERVAL_MS) return
        taobaoRequestSeq++
        val requestId = taobaoRequestSeq
        val session = taobaoSession
        taobao = taobao.copy(
            stage = TaobaoStage.LOADING,
            code = null,
            expiresAt = 0L,
            message = null,
            lastAttemptAt = startedAt,
            sessionGeneration = session
        )
        taobaoJob = scope.launch {
            val outcome = try {
                withContext(Dispatchers.IO) { taobaoProvider.fetch() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                TaobaoFetchOutcome.Failure(TaobaoFailure.NETWORK_ERROR, 0, null, now() - startedAt)
            }
            if (requestId != taobaoRequestSeq || session != taobaoSession) return@launch
            applyTaobaoOutcome(outcome)
        }
    }

    private fun applyTaobaoOutcome(outcome: TaobaoFetchOutcome) {
        val sessionValid = true
        when (outcome) {
            is TaobaoFetchOutcome.Success -> {
                if (!IdentityCodePolicy.isTaobaoCs10(outcome.code) || outcome.expiresAt <= now()) {
                    val stage = if (outcome.expiresAt <= now()) TaobaoStage.INVALID_EXPIRY else TaobaoStage.UNSUPPORTED_FORMAT
                    taobao = taobao.copy(
                        stage = stage,
                        code = null, expiresAt = 0L, message = "身份码无效或已过期"
                    )
                    log("TAOBAO", stage.name, outcome.httpStatus, outcome.ret, outcome.elapsedMs, false)
                } else {
                    taobao = taobao.copy(
                        stage = TaobaoStage.READY,
                        code = outcome.code,
                        expiresAt = outcome.expiresAt,
                        message = null
                    )
                    log("TAOBAO", "READY", outcome.httpStatus, outcome.ret, outcome.elapsedMs, sessionValid)
                }
            }
            is TaobaoFetchOutcome.Failure -> {
                val (stage, message) = when (outcome.kind) {
                    TaobaoFailure.AUTH_REQUIRED -> TaobaoStage.LOGIN_REQUIRED to "请先登录淘宝"
                    TaobaoFailure.VERIFICATION_REQUIRED -> TaobaoStage.NEED_VERIFY to "请在官方页面完成验证"
                    TaobaoFailure.NEED_BIND -> TaobaoStage.NEED_BIND to "请先在菜鸟绑定取件手机号"
                    TaobaoFailure.UNSUPPORTED_FORMAT -> TaobaoStage.UNSUPPORTED_FORMAT to "身份码格式不受支持"
                    TaobaoFailure.INVALID_EXPIRY -> TaobaoStage.INVALID_EXPIRY to "未获取到有效有效期"
                    TaobaoFailure.NETWORK_ERROR -> TaobaoStage.NETWORK_ERROR to "网络异常，请稍后重试"
                    TaobaoFailure.SERVICE_UNAVAILABLE -> TaobaoStage.SERVICE_UNAVAILABLE to "服务暂不可用，请稍后重试"
                }
                taobao = taobao.copy(stage = stage, code = null, expiresAt = 0L, message = message)
                log("TAOBAO", stage.name, outcome.httpStatus, outcome.ret, outcome.elapsedMs, false)
            }
        }
    }

    fun tickTaobao() {
        if (PickupIdentityPolicy.isExpired(taobao.stage, taobao.expiresAt, now())) {
            taobao = taobao.copy(stage = TaobaoStage.EXPIRED, code = null, expiresAt = 0L, message = "身份码已过期，请刷新")
            log("TAOBAO", "EXPIRED", 0, null, 0L, false)
        }
    }

    fun taobaoRemainingMs(): Long =
        if (taobao.stage == TaobaoStage.READY && taobao.code != null) (taobao.expiresAt - now()).coerceAtLeast(0L) else 0L

    fun requestTaobaoLogin() {
        if (isPickupBlocked()) return
        taobaoLoginOpen = true
    }

    fun cancelTaobaoLogin() {
        taobaoLoginOpen = false
    }

    fun onTaobaoLoginFinished() {
        taobaoLoginOpen = false
        if (isPickupBlocked()) return
        taobaoSession++
        cancelTaobaoRequest()
        taobaoAutoBlocked = false
        taobao = TaobaoUiState(sessionGeneration = taobaoSession)
        if (taobaoActive) fetchTaobao(manual = true)
    }

    fun logoutTaobao() {
        if (!SiteDataCleaner.isSupported()) {
            toast = "当前系统 WebView 不支持单站点退出，未清除登录态"
            return
        }
        taobaoSession++
        cancelTaobaoRequest()
        taobaoAutoBlocked = true
        taobao = TaobaoUiState(stage = TaobaoStage.IDLE, message = "正在退出…", sessionGeneration = taobaoSession)
        SiteDataCleaner.clearSites(IdentityUrlPolicy.taobaoLogoutSites()) { ok ->
            taobao = if (ok) {
                log("TAOBAO", "LOGOUT", 0, null, 0L, false)
                TaobaoUiState(stage = TaobaoStage.LOGIN_REQUIRED, message = null, sessionGeneration = taobaoSession)
            } else {
                TaobaoUiState(stage = TaobaoStage.SERVICE_UNAVAILABLE, message = "退出失败，请重试", sessionGeneration = taobaoSession)
            }
            if (ok) toast = "已退出淘宝"
        }
    }

    // ── Pinduoduo official page ──

    fun pddOnStage(generation: Long, stage: PddStage, message: String?) {
        if (isPickupBlocked() || generation != pddGeneration || selectedPlatform != PickupPlatform.PDD) return
        val previous = pdd.stage
        if (previous != stage) log("PDD", stage.name, 0, null, 0L, stage == PddStage.READY)
        pdd = PddUiState(stage = stage, message = message, generation = generation)
        pddFullscreen = PddPresentationPolicy.onStageChanged(previous, stage, pddFullscreen)
        val nextHint = PickupRecoveryPolicy.hintAfterStage(stage, pddEverReadyHint)
        if (nextHint != pddEverReadyHint) {
            pddEverReadyHint = nextHint
            PrefsHelper.pddPickupEverReady = nextHint
        }
    }

    fun requestPddFullscreen() {
        if (isPickupBlocked()) return
        val next = PddPresentationPolicy.onManualRequested(selectedPlatform, pddLoggingOut)
        if (next && selectedPlatform == PickupPlatform.PDD) pddFullscreen = true
    }

    fun pddRequestFullscreen(generation: Long) {
        if (isPickupBlocked() || generation != pddGeneration) return
        if (PddPresentationPolicy.onQrEntryRequested(selectedPlatform, pddLoggingOut)) {
            pddFullscreen = true
        }
    }

    fun collapsePddFullscreen() {
        pddFullscreen = PddPresentationPolicy.onCollapsed()
    }

    fun pddOnExternalReturnPending() {
        awaitingPddExternalReturn = true
    }

    fun consumePddExternalReturn(): Boolean {
        if (!awaitingPddExternalReturn) return false
        awaitingPddExternalReturn = false
        return true
    }

    fun handlePddQrPayload(generation: Long, base64Png: String, userConfirmed: Boolean = false) {
        if (isPickupBlocked() || generation != pddGeneration || selectedPlatform != PickupPlatform.PDD) return
        if (!PddNativeBridgePolicy.canDeliverQrPayload(pddSecureBridgeAvailable, userConfirmed)) return
        scope.launch {
            val saved = withContext(Dispatchers.IO) { qrTempStore.save(base64Png) }
            if (generation != pddGeneration || selectedPlatform != PickupPlatform.PDD) {
                withContext(Dispatchers.IO) { qrTempStore.delete() }
                return@launch
            }
            if (!saved) {
                toast = PddAuthRecoveryPolicy.failureMessage(PddFailureReason.QR_SAVE, null)
                return@launch
            }
            log("PDD", "QR_TEMP_SAVED", 0, null, 0L, false)
            qrCleanupJob?.cancel()
            qrCleanupJob = scope.launch {
                kotlinx.coroutines.delay(5 * 60_000L)
                withContext(Dispatchers.IO) { qrTempStore.delete() }
            }
            pddOnExternalReturnPending()
            if (!launchApp(IdentityUrlPolicy.PDD_QR_SCAN_APP_LINK)) {
                withContext(Dispatchers.IO) { qrTempStore.delete() }
                toast = "未安装拼多多，无法打开扫一扫"
            }
        }
    }

    fun onPddAuthReadyOrLeft() {
        qrCleanupJob?.cancel()
        qrCleanupJob = null
        scope.launch(Dispatchers.IO) { qrTempStore.delete() }
    }

    fun openPddScanApp() {
        if (isPickupBlocked()) return
        pddOnExternalReturnPending()
        if (!launchApp(IdentityUrlPolicy.PDD_QR_SCAN_APP_LINK)) {
            toast = "未安装拼多多"
        }
    }

    fun openPddIdentityApp() {
        if (isPickupBlocked()) return
        pddOnExternalReturnPending()
        if (!launchApp(IdentityUrlPolicy.PDD_IDENTITY_APP_LINK)) {
            toast = "未安装拼多多"
        }
    }

    fun openPddAppLinkFromWeb(generation: Long, link: String) {
        if (isPickupBlocked() || generation != pddGeneration || selectedPlatform != PickupPlatform.PDD) return
        if (!IdentityUrlPolicy.isOfficialPddAppLink(link)) return
        pddOnExternalReturnPending()
        if (!launchApp(link)) toast = "未安装拼多多"
    }

    fun refreshPddStateFromWeb(generation: Long, stage: PddStage, message: String?) {
        pddOnStage(generation, stage, message)
    }

    fun retryPdd() {
        if (isPickupBlocked() || selectedPlatform != PickupPlatform.PDD || pddLoggingOut) return
        pddGeneration++
        pddFullscreen = PddPresentationPolicy.onPlatformLeft()
        awaitingPddExternalReturn = false
        pddSecureBridgeAvailable = true
        pdd = PddUiState(stage = PddStage.IDLE, message = null, generation = pddGeneration)
    }

    fun pddOnWebGone(generation: Long) {
        if (generation != pddGeneration || selectedPlatform != PickupPlatform.PDD) return
        pddGeneration++
        pddFullscreen = PddPresentationPolicy.onPlatformLeft()
        pdd = PddUiState(stage = PddStage.DEGRADED, message = "网页组件已停止，请点重试", generation = pddGeneration)
    }

    fun pddOnSecureBridgeState(generation: Long, available: Boolean) {
        if (generation != pddGeneration) return
        pddSecureBridgeAvailable = available
    }

    fun logoutPdd() {
        if (!SiteDataCleaner.isSupported()) {
            toast = "当前系统 WebView 不支持单站点退出，未清除登录态"
            return
        }
        if (pddLoggingOut) return
        pddGeneration++
        pddFullscreen = PddPresentationPolicy.onPlatformLeft()
        pddEverReadyHint = PickupRecoveryPolicy.hintAfterLogout()
        PrefsHelper.pddPickupEverReady = pddEverReadyHint
        pddLoggingOut = true
        awaitingPddExternalReturn = false
        scope.launch(Dispatchers.IO) { qrTempStore.delete() }
        pdd = PddUiState(stage = PddStage.IDLE, message = "正在退出…", generation = pddGeneration)
        SiteDataCleaner.clearSites(IdentityUrlPolicy.pddLogoutSites()) { ok ->
            pddLoggingOut = false
            if (ok) {
                log("PDD", "LOGOUT", 0, null, 0L, false)
                pddGeneration++
                pdd = PddUiState(stage = PddStage.IDLE, message = null, generation = pddGeneration)
                toast = "已退出拼多多"
            } else {
                pdd = PddUiState(stage = PddStage.DEGRADED, message = "退出失败，请重试", generation = pddGeneration)
                toast = "退出失败，请重试"
            }
        }
    }

    /** Returns false when neither the restart gate nor the pickup session can be confirmed cleared. */
    fun onAppLogout(): Boolean {
        // 应用级退出必须先同步落盘门禁；失败时保持当前会话不变并阻止注销完成。
        val gatePersisted = PrefsHelper.setPickupLogoutCleanupPending(true)
        if (!PickupLogoutPolicy.canCompleteAppLogout(gatePersisted, pickupSessionCleared = false)) {
            return false
        }
        pddGeneration++
        pddLoggingOut = false
        pddFullscreen = false
        pddEverReadyHint = PickupRecoveryPolicy.hintAfterLogout()
        PrefsHelper.pddPickupEverReady = pddEverReadyHint
        awaitingPddExternalReturn = false
        pdd = PddUiState(stage = PddStage.IDLE, message = null, generation = pddGeneration)
        taobaoActive = false
        taobaoSession++
        cancelTaobaoRequest()
        taobaoLoginOpen = false
        taobaoAutoBlocked = true
        taobao = TaobaoUiState(stage = TaobaoStage.IDLE, message = null, sessionGeneration = taobaoSession)
        qrCleanupJob?.cancel()
        qrCleanupJob = null
        scope.launch(Dispatchers.IO) { qrTempStore.delete() }
        // 在清除确认前保持门禁，进程被杀后的下次启动也不会复用旧 Cookie。
        appLogoutCleanupPending = true
        appLogoutCleanupFailed = false
        startAppLogoutCleanup()
        return true
    }

    fun retryAppLogoutCleanup() {
        if (!appLogoutCleanupPending || !appLogoutCleanupFailed) return
        appLogoutCleanupFailed = false
        if (!PrefsHelper.setPickupLogoutCleanupPending(true)) {
            toast = "无法持久化取件清理状态，请尽快完成清理或清除应用数据"
        }
        startAppLogoutCleanup()
    }

    private fun startAppLogoutCleanup() {
        val sites = (IdentityUrlPolicy.pddLogoutSites() + IdentityUrlPolicy.taobaoLogoutSites()).distinct()
        SiteDataCleaner.clearSites(sites) { siteOk ->
            when (PickupLogoutPolicy.afterSiteClear(siteOk)) {
                PickupLogoutPolicy.Stage.DONE -> finishAppLogoutCleanup()
                PickupLogoutPolicy.Stage.FALLBACK_CLEAR_ALL,
                PickupLogoutPolicy.Stage.BLOCKED -> {
                    SiteDataCleaner.clearAll { allOk ->
                        when (PickupLogoutPolicy.afterClearAll(allOk)) {
                            PickupLogoutPolicy.Stage.DONE -> finishAppLogoutCleanup()
                            else -> {
                                appLogoutCleanupFailed = true
                                toast = "取件平台登录状态清除失败，已阻止继续使用，请重试或清除应用数据"
                            }
                        }
                    }
                }
            }
        }
    }

    private fun finishAppLogoutCleanup() {
        appLogoutCleanupPending = false
        appLogoutCleanupFailed = false
        if (!PrefsHelper.setPickupLogoutCleanupPending(false)) {
            runCatching { AppLogger.w("取件清理门禁标记清除失败，下次启动将重新确认清理") }
        }
    }

    fun cleanup() {
        pddFullscreen = false
        qrCleanupJob?.cancel()
        qrCleanupJob = null
        qrTempStore.delete()
        cancelTaobaoRequest()
        scope.coroutineContext[Job]?.cancel()
    }

    private fun log(platform: String, stage: String, httpStatus: Int, ret: String?, elapsedMs: Long, sessionValid: Boolean) {
        val line = IdentityCodePolicy.logLine(platform, stage, httpStatus, ret, elapsedMs, sessionValid)
        runCatching { AppLogger.i(line) }
            .onFailure { runCatching { android.util.Log.i("AynuPickup", line) } }
    }

    companion object {
        fun launchPddApp(context: Context, link: String): Boolean {
            if (!IdentityUrlPolicy.isOfficialPddAppLink(link)) return false
            val packageName = IdentityUrlPolicy.PDD_PACKAGE
            val direct = Intent(Intent.ACTION_VIEW, Uri.parse(link)).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                setPackage(packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(direct)
                return true
            } catch (_: Exception) {
            }
            val launch = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(launch)
                android.widget.Toast.makeText(context, "已打开拼多多，请在 App 内查看身份码", android.widget.Toast.LENGTH_LONG).show()
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}
