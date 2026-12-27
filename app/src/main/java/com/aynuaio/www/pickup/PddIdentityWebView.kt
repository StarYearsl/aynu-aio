package com.aynuaio.www.pickup

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.aynuaio.www.utils.PrefsHelper
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream
import org.json.JSONObject

/**
 * Pinduoduo official-page WebView, adapted from HandyCode v0.8.8 PddPage.
 * It never reads cookies/tokens, never runs SMS or password login, never persists
 * codes, and fails closed on SSL/origin/bundle errors. The official scan-login
 * QR script is emitted only after an explicit tap.
 */
class PddIdentityWebView(
    context: Context,
    private val generation: Long,
    private val listener: Listener
) : WebView(context) {
    interface Listener {
        fun onStage(generation: Long, stage: PddStage, message: String?)
        fun onQrPayload(generation: Long, base64Png: String)
        fun onRequestFullscreen(generation: Long)
        fun onCompactMetrics(generation: Long, isolated: Boolean, heightDp: Int)
        fun onExternalAppLink(generation: Long, link: String)
        fun onNotice(message: String)
        fun onWebGone(generation: Long)
    }

    private var destroyed = false
    private var active = true
    private var pageCommitted = false
    private var packageNavigation = false
    private var homeRedirectUsed = false
    private var signedIn = false
    private var lastCodeVisible = false
    private var lastPhase = ""
    private var layoutSourceMode = false
    private var lastQrEmitAt = 0L
    private var loginModalOpen = false
    private var initialStarted = false
    private var authSettledHandled = false
    private var pendingAuthNavigate = false
    private var compactCardMode = false
    private var compactRetryAttempts = 0
    private var hiddenForRecovery = false
    private var autoOpenQrPending = false
    private var qrOpenAttempts = 0
    private var awaitingValidation = false
    private val handler = Handler(Looper.getMainLooper())
    private val autoOpenQrRunnable = object : Runnable {
        override fun run() {
            tryOpenLoginQr()
        }
    }
    private val compactRetryRunnable = object : Runnable {
        override fun run() {
            if (!destroyed && compactCardMode) evaluateCompactCardMode()
        }
    }
    private val validateRunnable = object : Runnable {
        override fun run() {
            if (destroyed || !active || !isPddIdentityUrl(url) || !awaitingValidation) return
            startVisibilityWatch()
            validateOfficialCurrentCode()
        }
    }
    private val cachedAssets = ConcurrentHashMap<String, ByteArray>()
    private val bridgeToken: String = run {
        val bytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
    private val bundleCacheKey: ByteArray? by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        if (PrefsHelper.isInitialized) runCatching { PrefsHelper.bundleCacheHmacKey() }.getOrNull() else null
    }

    private val compatibilityScript: String
    private val loginScript: String
    private val authObserverScript: String

    private val authNavigateRunnable = Runnable {
        if (destroyed) return@Runnable
        if (!active) {
            pendingAuthNavigate = true
            return@Runnable
        }
        navigateAfterOfficialTicket()
    }

    private val visibilityWatch = object : Runnable {
        override fun run() {
            if (destroyed || !active || !isPddIdentityUrl(url)) return
            checkCodeVisible()
            if (compactCardMode) evaluateCompactCardMode()
            handler.postDelayed(this, PickupIdentityPolicy.PDD_VISIBILITY_POLL_MS)
        }
    }

    private val identityTimeout = object : Runnable {
        override fun run() {
            if (destroyed || !active || !isPddIdentityUrl(url) || lastCodeVisible) return
            listener.onStage(
                generation,
                PddStage.DEGRADED,
                PddAuthRecoveryPolicy.failureMessage(PddFailureReason.CODE_TIMEOUT, url)
            )
        }
    }

    init {
        setBackgroundColor(Color.WHITE)
        overScrollMode = OVER_SCROLL_NEVER
        compatibilityScript = try {
            val assets = context.assets
            earlyScript() + "\n" +
                readBridgeAsset(assets, "pickup/pdd-same-origin.js") + "\n" +
                readBridgeAsset(assets, "pickup/pdd-section-refresh.js") + "\n" +
                readBridgeAsset(assets, "pickup/pickup-motion.js") + "\n" +
                readBridgeAsset(assets, "pickup/pdd-layout.js") + "\n" +
                readBridgeAsset(assets, "pickup/pdd-card-isolation.js")
        } catch (_: Exception) {
            listener.onStage(generation, PddStage.DEGRADED, "无法读取网页兼容资源，请重新安装")
            ""
        }
        loginScript = try {
            readBridgeAsset(context.assets, "pickup/pdd-qr-login.js")
        } catch (_: Exception) {
            ""
        }
        authObserverScript = try {
            readBridgeAsset(context.assets, "pickup/pdd-auth-observer.js")
        } catch (_: Exception) {
            ""
        }
        configure()
    }

    private fun earlyScript(): String =
        "(function(){try{window.__HC_DARK__=false;document.documentElement.setAttribute('data-hc-theme','light');" +
            "var st=document.createElement('style');st.id='aynu-pdd-scope';" +
            "st.textContent='" +
            // Focus only on identity code: never show parcels/logout/account management chrome.
            "#hc-pdd-shell .hc-pdd-card:nth-of-type(2){display:none!important}" +
            "#hc-logout{display:none!important}.hc-pdd-add-package,.hc-pdd-phone-manage{display:none!important}';" +
            "(document.head||document.documentElement).appendChild(st);}catch(e){}})();"

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure() {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            textZoom = 100
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSafeBrowsingEnabled(true)
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        setDownloadListener { _, _, _, _, _ ->
            listener.onNotice("已取消网页下载")
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val raw = request.url.toString()
                return handleNavigation(view, raw, request.hasGesture())
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                handleNavigation(view, url, false)

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (destroyed || request.method != "GET") return null
                val address = request.url.toString()
                val appBundle = IdentityUrlPolicy.isPddAppBundleUrl(address)
                val numericChunk = !appBundle && IdentityUrlPolicy.isPddNumericChunkUrl(address)
                val immutableAsset = !appBundle && !numericChunk && IdentityUrlPolicy.isPddImmutableStaticAssetUrl(address)
                if (!appBundle && !numericChunk && !immutableAsset) return null
                val result = loadBundle(address, appBundle, numericChunk)
                if (result == null) {
                    if (appBundle) post {
                        if (!destroyed) {
                            listener.onStage(
                                generation,
                                PddStage.DEGRADED,
                                PddAuthRecoveryPolicy.failureMessage(PddFailureReason.COMPAT_BUNDLE, this@PddIdentityWebView.url)
                            )
                        }
                    }
                    return null
                }
                val headers = HashMap<String, String>()
                headers["Cache-Control"] = if (result.immutable) "public, max-age=31536000, immutable" else "no-store"
                headers["Access-Control-Allow-Origin"] = "https://m.pinduoduo.net"
                val stream: InputStream = if (appBundle) {
                    val prefix = earlyScript() + "\n" + compatibilityScript + "\n"
                    java.io.SequenceInputStream(ByteArrayInputStream(prefix.toByteArray(StandardCharsets.UTF_8)), ByteArrayInputStream(result.bytes))
                } else {
                    ByteArrayInputStream(result.bytes)
                }
                val mime = if (immutableAsset && IdentityUrlPolicy.isCssAsset(address)) "text/css" else "application/javascript"
                return WebResourceResponse(mime, "UTF-8", 200, "OK", headers, stream)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (destroyed || view !== this@PddIdentityWebView) return
                pageCommitted = false
                layoutSourceMode = false
                cancelAuthNavigate()
                cancelValidation()
                authSettledHandled = false
                if (url == "about:blank") return
                if (!IdentityUrlPolicy.isPddHost(url)) {
                    view.stopLoading()
                    listener.onStage(generation, PddStage.DEGRADED, "页面来源不受信任，已停止加载")
                    return
                }
                if (handleHomeRedirect(view, url)) return
                if (IdentityUrlPolicy.isPddLoginUrl(url)) {
                    signedIn = false
                    loginModalOpen = false
                    applyViewport(false)
                    listener.onStage(generation, PddStage.NEED_LOGIN, "使用拼多多扫一扫登录")
                } else if (IdentityUrlPolicy.isPddVerificationUrl(url)) {
                    applyViewport(false)
                    listener.onStage(generation, PddStage.VERIFICATION, "请在官方页面完成验证")
                } else if (IdentityUrlPolicy.isPddIdentityUrl(url)) {
                    signedIn = false
                    lastCodeVisible = false
                    applyViewport(true)
                    listener.onStage(generation, PddStage.LOADING_IDENTITY, "正在加载官方身份码…")
                } else {
                    applyViewport(false)
                }
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                if (destroyed || view !== this@PddIdentityWebView) return
                if (!IdentityUrlPolicy.isPddHost(url)) return
                pageCommitted = true
                packageNavigation = IdentityUrlPolicy.isPddIdentityUrl(url)
                if (IdentityUrlPolicy.isPddLoginUrl(url)) {
                    injectLoginScript()
                    injectAuthObserver()
                } else if (IdentityUrlPolicy.isPddVerificationUrl(url)) {
                    injectAuthObserver()
                } else if (IdentityUrlPolicy.isPddIdentityUrl(url)) {
                    if (compactCardMode) evaluateCompactCardMode()
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (destroyed || view !== this@PddIdentityWebView) return
                if (!IdentityUrlPolicy.isPddHost(url) || url != view.url) return
                CookieManager.getInstance().flush()
                pageCommitted = true
                packageNavigation = IdentityUrlPolicy.isPddIdentityUrl(url)
                if (handleHomeRedirect(view, url)) return
                if (IdentityUrlPolicy.isPddLoginUrl(url)) {
                    injectLoginScript()
                    injectAuthObserver()
                    if (autoOpenQrPending) {
                        qrOpenAttempts = 0
                        handler.removeCallbacks(autoOpenQrRunnable)
                        handler.postDelayed(autoOpenQrRunnable, 250L)
                    }
                } else if (IdentityUrlPolicy.isPddVerificationUrl(url)) {
                    // Official verification stays on its own page; only observe its own ticket completion.
                    // No ticket/anti-content request is synthesized or replayed.
                    injectAuthObserver()
                } else if (IdentityUrlPolicy.isPddIdentityUrl(url)) {
                    if (compactCardMode) evaluateCompactCardMode()
                    startVisibilityWatch()
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (destroyed || !request.isForMainFrame) return
                stopWatches()
                listener.onStage(
                    generation,
                    PddStage.NETWORK_ERROR,
                    PddAuthRecoveryPolicy.failureMessage(PddFailureReason.LOAD_ERROR, request.url.toString())
                )
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (destroyed || !request.isForMainFrame) return
                stopWatches()
                listener.onStage(
                    generation,
                    PddStage.SERVICE_UNAVAILABLE,
                    PddAuthRecoveryPolicy.failureMessage(PddFailureReason.HTTP_ERROR, request.url.toString())
                )
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                stopWatches()
                listener.onStage(
                    generation,
                    PddStage.SSL_ERROR,
                    PddAuthRecoveryPolicy.failureMessage(PddFailureReason.SSL_ERROR, this@PddIdentityWebView.url)
                )
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (destroyed) return true
                destroyed = true
                stopWatches()
                listener.onWebGone(generation)
                listener.onStage(generation, PddStage.DEGRADED, "网页组件已停止，请点重试")
                return true
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                val value = message.message() ?: return false
                if (destroyed) return true
                // Only accept nonce-wrapped native protocol messages from the official host document.
                val parsed = PddNativeBridgePolicy.parse(
                    raw = value,
                    expectedNonce = bridgeToken,
                    currentUrl = url,
                    sourceId = message.sourceId()
                )
                if (parsed != null) handleBridgeMessage(parsed)
                // Swallow all page console output; official console messages are never copied to logs.
                return true
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                request.deny()
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            runCatching {
                WebViewCompat.addWebMessageListener(
                    this,
                    PddNativeBridgePolicy.BRIDGE_NAME,
                    setOf(PddNativeBridgePolicy.ALLOWED_ORIGIN)
                ) { _, message, sourceOrigin, isMainFrame, _ ->
                    if (destroyed) return@addWebMessageListener
                    val parsed = PddNativeBridgePolicy.parse(
                        raw = message.data,
                        expectedNonce = bridgeToken,
                        currentUrl = url,
                        sourceOrigin = sourceOrigin?.toString(),
                        isMainFrame = isMainFrame
                    )
                    if (parsed != null) handleBridgeMessage(parsed)
                }
            }
        }
    }

    private fun handleBridgeMessage(message: PddNativeBridgePolicy.Message) {
        if (destroyed) return
        when (message.event) {
            PddNativeBridgePolicy.Event.QR_PAYLOAD -> {
                if (!IdentityUrlPolicy.isPddLoginUrl(url)) return
                val now = SystemClock.elapsedRealtime()
                if (now - lastQrEmitAt >= 1200L) {
                    lastQrEmitAt = now
                    listener.onQrPayload(generation, message.payload)
                }
            }
            PddNativeBridgePolicy.Event.QR_ENTRY -> {
                // Native full-screen is requested only by the native login action, never page script.
            }
            PddNativeBridgePolicy.Event.LOGIN_MODAL_OPEN,
            PddNativeBridgePolicy.Event.LOGIN_MODAL_CLOSED -> {
                if (!IdentityUrlPolicy.isPddLoginUrl(url)) return
                loginModalOpen = message.event == PddNativeBridgePolicy.Event.LOGIN_MODAL_OPEN
                if (loginModalOpen) homeRedirectUsed = false
                listener.onStage(
                    generation,
                    if (loginModalOpen) PddStage.WAITING_CONFIRMATION else PddStage.NEED_LOGIN,
                    if (loginModalOpen) "请使用拼多多扫一扫确认" else "使用拼多多扫一扫登录"
                )
            }
            PddNativeBridgePolicy.Event.QR_CONFIRMED -> {
                if (IdentityUrlPolicy.isPddLoginUrl(url)) {
                    listener.onStage(generation, PddStage.WAITING_CONFIRMATION, "已扫码，等待官方完成登录…")
                }
            }
            PddNativeBridgePolicy.Event.AUTH_SETTLED -> {
                if (PddAuthRecoveryPolicy.shouldEnterIdentityAfterOfficialTicket(url, authSettledHandled)) {
                    authSettledHandled = true
                    cancelAuthNavigate()
                    handler.postDelayed(authNavigateRunnable, 150L)
                }
            }
            PddNativeBridgePolicy.Event.SIGNED_IN -> {
                if (IdentityUrlPolicy.isPddIdentityUrl(url)) {
                    signedIn = true
                    listener.onStage(generation, PddStage.LOADING_IDENTITY, "正在加载官方身份码…")
                }
            }
            PddNativeBridgePolicy.Event.LAYOUT -> {
                if (!IdentityUrlPolicy.isPddIdentityUrl(url)) return
                val phase = message.payload
                lastPhase = phase
                layoutSourceMode = phase == "source"
                applyViewport(!layoutSourceMode)
                if (phase == "unavailable" && !lastCodeVisible) {
                    listener.onStage(generation, PddStage.DEGRADED, "官方身份码页面暂未就绪，请重试")
                } else if (phase == "cards" || phase == "loading") {
                    startVisibilityWatch()
                }
            }
        }
    }

    /** First foreground load; idempotent so lifecycle/effect ordering cannot double-load. */
    fun startInitial() {
        if (destroyed || initialStarted) return
        initialStarted = true
        listener.onStage(generation, PddStage.LOADING_IDENTITY, "正在打开官方网页…")
        loadEntry()
    }

    /**
     * Background recovery attempt for a device that previously produced an official code.
     * It only loads the official entry page once in the existing hidden WebView; it never
     * opens the QR popup, never enters full-screen and never treats the hint as login.
     */
    fun autoRecoverOfficialPage() {
        if (destroyed) return
        if (!initialStarted) startInitial() else reloadEntry()
    }

    private fun handleNavigation(view: WebView, raw: String, gesture: Boolean): Boolean {
        if (raw == "https://handycode.invalid/actions/logout") return true
        if (IdentityUrlPolicy.isOfficialPddAppLink(raw)) {
            if (gesture) {
                post {
                    if (!destroyed) {
                        listener.onExternalAppLink(generation, raw)
                    }
                }
            }
            return true
        }
        return when (IdentityUrlPolicy.pddAction(raw)) {
            IdentityUrlPolicy.Action.ALLOW -> false
            IdentityUrlPolicy.Action.HTTPS_UPGRADE -> {
                view.loadUrl("https" + raw.substring(raw.indexOf(':')))
                true
            }
            IdentityUrlPolicy.Action.IGNORE_SCHEME -> true
            IdentityUrlPolicy.Action.BLOCK -> {
                if (raw != "about:blank") listener.onNotice("已阻止网页跳转到其他地址")
                true
            }
        }
    }

    private fun applyViewport(cards: Boolean) {
        settings.useWideViewPort = !cards
        settings.loadWithOverviewMode = !cards
    }

    private fun injectLoginScript() {
        if (loginScript.isEmpty() || destroyed) return
        evaluateJavascript(loginScript, null)
    }

    /**
     * When the same WebView is hidden at height 0 for background recovery/refresh, check the
     * official DOM/barcode directly (no viewport size requirement) to avoid a 0-height deadlock.
     */
    fun setHiddenForRecovery(hidden: Boolean) {
        hiddenForRecovery = hidden
    }

    /**
     * Toggle card isolation of the official barcode element and report its live measured
     * height. Never crops a fixed height: the JS hides every non-barcode node/text and
     * returns the actual document height; failures degrade to full-screen official page.
     */
    fun setCompactCardMode(enabled: Boolean) {
        if (compactCardMode == enabled) return
        compactCardMode = enabled
        compactRetryAttempts = 0
        handler.removeCallbacks(compactRetryRunnable)
        evaluateCompactCardMode()
    }

    private fun evaluateCompactCardMode() {
        if (destroyed || !isPddIdentityUrl(url)) return
        val on = compactCardMode
        val js = "(function(){try{return (window.AynuPddCard&&window.AynuPddCard.apply)?window.AynuPddCard.apply($on):{ok:false,height:0,loading:false};}catch(e){return {ok:false,height:0,loading:false};}})()"
        evaluateJavascript(js) { raw ->
            if (destroyed) return@evaluateJavascript
            val parsed = runCatching { JSONObject(raw ?: "") }.getOrNull()
            val ok = parsed?.optBoolean("ok", false) == true
            val height = parsed?.optInt("height", 0) ?: 0
            val loading = parsed?.optBoolean("loading", false) == true
            if (!on || !compactCardMode) {
                listener.onCompactMetrics(generation, false, 0)
                return@evaluateJavascript
            }
            if (ok && height in 60..360) {
                compactRetryAttempts = 0
                listener.onCompactMetrics(generation, true, height)
            } else {
                listener.onCompactMetrics(generation, false, 0)
                if (compactRetryAttempts < 10) {
                    compactRetryAttempts++
                    handler.removeCallbacks(compactRetryRunnable)
                    handler.postDelayed(compactRetryRunnable, 300L)
                } else {
                    handler.removeCallbacks(compactRetryRunnable)
                    listener.onStage(
                        generation,
                        PddStage.DEGRADED,
                        PddAuthRecoveryPolicy.failureMessage(PddFailureReason.ADAPT_FAILED, url)
                    )
                }
            }
        }
    }

    /** Open the official login page's own QR popup after the user taps our shared 扫码登录 button. */
    fun openLoginQr() {
        if (destroyed) return
        autoOpenQrPending = true
        qrOpenAttempts = 0
        handler.removeCallbacks(autoOpenQrRunnable)
        tryOpenLoginQr()
    }

    private fun tryOpenLoginQr() {
        if (destroyed || !autoOpenQrPending || !isPddLoginUrl(url)) return
        evaluateJavascript(
            "(function(){try{return !!(window.AynuPddQrLogin&&typeof AynuPddQrLogin.open==='function'&&AynuPddQrLogin.open());}catch(e){return false;}})()"
        ) { raw ->
            if (raw == "true") {
                autoOpenQrPending = false
                handler.removeCallbacks(autoOpenQrRunnable)
                return@evaluateJavascript
            }
            if (!destroyed && autoOpenQrPending && active && isPddLoginUrl(url) && qrOpenAttempts < 8) {
                qrOpenAttempts++
                handler.postDelayed(autoOpenQrRunnable, 300L)
            }
        }
    }

    private fun injectAuthObserver() {
        if (authObserverScript.isEmpty() || destroyed) return
        if (isPddLoginUrl(url) || isPddVerificationUrl(url)) {
            evaluateJavascript(authObserverScript, null)
        }
    }

    private fun cancelAuthNavigate() {
        handler.removeCallbacks(authNavigateRunnable)
        pendingAuthNavigate = false
    }

    private fun cancelValidation() {
        handler.removeCallbacks(validateRunnable)
        awaitingValidation = false
    }

    /** Official ticket succeeded on the current login/verification page: enter the identity entry once. */
    private fun navigateAfterOfficialTicket() {
        if (destroyed) return
        val current = url
        if (!PddAuthRecoveryPolicy.shouldEnterIdentityAfterOfficialTicket(current, false)) return
        listener.onStage(generation, PddStage.LOADING_IDENTITY, "官方登录已完成，正在进入身份码页…")
        pendingAuthNavigate = false
        loadEntry(resetHomeGuard = true)
    }

    private fun handleHomeRedirect(view: WebView, raw: String): Boolean {
        return when (PddAuthRecoveryPolicy.homeRedirectAction(raw, homeRedirectUsed)) {
            PddHomeRedirectAction.ALLOW -> false
            PddHomeRedirectAction.REDIRECT_ENTRY_ONCE -> {
                homeRedirectUsed = true
                view.stopLoading()
                post { if (!destroyed) loadEntry(resetHomeGuard = false) }
                true
            }
            PddHomeRedirectAction.STOP_LOOP -> {
                view.stopLoading()
                listener.onStage(
                    generation,
                    PddStage.DEGRADED,
                    PddAuthRecoveryPolicy.failureMessage(PddFailureReason.HOME_LOOP, null)
                )
                true
            }
        }
    }

    private fun loadEntry(resetHomeGuard: Boolean = true) {
        if (destroyed) return
        cancelAuthNavigate()
        initialStarted = true
        if (resetHomeGuard) homeRedirectUsed = false
        signedIn = false
        lastCodeVisible = false
        loadUrl(IdentityUrlPolicy.PDD_ENTRY_URL)
    }

    fun reloadEntry() {
        if (destroyed) return
        listener.onStage(generation, PddStage.LOADING_IDENTITY, "正在加载官方网页…")
        loadEntry()
    }

    fun refreshFromNative() {
        if (destroyed) return
        val current = url ?: return reloadEntry()
        when {
            IdentityUrlPolicy.isPddLoginUrl(current) -> {
                evaluateJavascript("window.AynuPddQrLogin&&window.AynuPddQrLogin.onResume()", null)
                if (autoOpenQrPending) tryOpenLoginQr()
            }
            // Reload the official entry once instead of reading/forwarding any code value.
            // A valid session lets the official page issue its current code; an invalid
            // session redirects to login (clearing the previously-ready hint); a failed
            // load shows the retryable redacted error stage.
            else -> reloadEntry()
        }
    }

    private fun startVisibilityWatch() {
        handler.removeCallbacks(visibilityWatch)
        if (!destroyed && active && isPddIdentityUrl(url)) {
            handler.post(visibilityWatch)
            handler.removeCallbacks(identityTimeout)
            handler.postDelayed(identityTimeout, 12_000L)
        }
    }

    private fun stopWatches() {
        handler.removeCallbacks(visibilityWatch)
        handler.removeCallbacks(identityTimeout)
        cancelValidation()
        handler.removeCallbacks(compactRetryRunnable)
        compactRetryAttempts = 0
    }

    private fun checkCodeVisible() {
        if (destroyed || !isPddIdentityUrl(url)) return
        val strict = if (hiddenForRecovery) "false" else "true"
        evaluateJavascript("(function(){try{return (" + VISIBILITY_SCRIPT + ")(" + strict + ");}catch(e){return false;}})()") { raw ->
            if (destroyed || !isPddIdentityUrl(url)) return@evaluateJavascript
            val visible = raw == "true"
            handleCodeVisibility(visible)
        }
    }

    /**
     * On foreground/platform return to the live identity page: first validate the official
     * current barcode. Valid -> show directly; expired/invalid -> hide and refresh once.
     */
    private fun validateOfficialCurrentCode() {
        if (destroyed || !isPddIdentityUrl(url)) return
        val strict = if (hiddenForRecovery) "false" else "true"
        evaluateJavascript("(function(){try{return (" + VISIBILITY_SCRIPT + ")(" + strict + ");}catch(e){return false;}})()") { raw ->
            if (destroyed || !active || !isPddIdentityUrl(url) || !awaitingValidation) return@evaluateJavascript
            awaitingValidation = false
            val visible = raw == "true"
            when (PickupRecoveryPolicy.onReturnToIdentity(visible)) {
                PickupRecoveryPolicy.ReturnValidation.SHOW_DIRECT -> {
                    handler.removeCallbacks(identityTimeout)
                    autoOpenQrPending = false
                    handler.removeCallbacks(autoOpenQrRunnable)
                    signedIn = true
                    lastCodeVisible = true
                    listener.onStage(generation, PddStage.READY, null)
                }
                PickupRecoveryPolicy.ReturnValidation.HIDE_AND_REFRESH -> {
                    lastCodeVisible = false
                    signedIn = true
                    // Restore the official DOM before refreshing so official controls work normally.
                    setCompactCardMode(false)
                    listener.onStage(generation, PddStage.EXPIRED, "身份码已失效，请刷新")
                    // Hide the stale code first, then let the official page refresh itself once.
                    refreshFromNative()
                }
            }
        }
    }

    private fun handleCodeVisibility(visible: Boolean) {
        if (visible == lastCodeVisible) return
        lastCodeVisible = visible
        if (visible) {
            handler.removeCallbacks(identityTimeout)
            autoOpenQrPending = false
            handler.removeCallbacks(autoOpenQrRunnable)
            signedIn = true
            listener.onStage(generation, PddStage.READY, null)
        } else if (signedIn) {
            listener.onStage(generation, PddStage.EXPIRED, "身份码已失效，请刷新")
        }
    }

    /**
     * Called when the card/page returns to the foreground.
     * Keeps the same official login/verification document alive (like HandyCode 0.8.8):
     * reloading ENTRY here races the official QR ticket completion and sends the user
     * back to the login page. Only non-auth/error pages are reloaded.
     */
    fun onForegroundResumed() {
        if (destroyed) return
        active = true
        onResume()
        evaluateJavascript("window.HandyPddLayout&&window.HandyPddLayout.setActive(true)", null)
        if (pendingAuthNavigate) {
            pendingAuthNavigate = false
            if (PddAuthRecoveryPolicy.shouldEnterIdentityAfterOfficialTicket(url, false)) {
                listener.onStage(generation, PddStage.LOADING_IDENTITY, "官方登录已完成，正在进入身份码页…")
                loadEntry(resetHomeGuard = true)
                return
            }
        }
        when (PddAuthRecoveryPolicy.resumeAction(url)) {
            PddResumeAction.KEEP_AUTH_PAGE -> {
                if (isPddLoginUrl(url)) {
                    injectLoginScript()
                    evaluateJavascript("window.AynuPddQrLogin&&window.AynuPddQrLogin.onResume()", null)
                    if (autoOpenQrPending) tryOpenLoginQr()
                }
                injectAuthObserver()
            }
            PddResumeAction.RECHECK_IDENTITY -> {
                // Validate after the re-shown WebView has its real size again.
                awaitingValidation = true
                handler.removeCallbacks(validateRunnable)
                handler.postDelayed(validateRunnable, 160L)
            }
            PddResumeAction.LOAD_ENTRY -> reloadEntry()
        }
    }

    fun onBackgroundPaused() {
        active = false
        stopWatches()
        handler.removeCallbacks(autoOpenQrRunnable)
        evaluateJavascript("window.HandyPddLayout&&window.HandyPddLayout.setActive(false)", null)
        onPause()
        CookieManager.getInstance().flush()
    }

    fun destroyPage() {
        if (destroyed) return
        destroyed = true
        active = false
        cancelAuthNavigate()
        stopWatches()
        autoOpenQrPending = false
        handler.removeCallbacks(autoOpenQrRunnable)
        stopLoading()
        webChromeClient = null
        webViewClient = WebViewClient()
        removeAllViews()
        destroy()
        cachedAssets.clear()
    }

    private fun isPddLoginUrl(url: String?) = IdentityUrlPolicy.isPddLoginUrl(url)
    private fun isPddVerificationUrl(url: String?) = IdentityUrlPolicy.isPddVerificationUrl(url)
    private fun isPddIdentityUrl(url: String?) = IdentityUrlPolicy.isPddIdentityUrl(url)

    private data class BundleResult(val bytes: ByteArray, val immutable: Boolean)

    private fun loadBundle(address: String, appBundle: Boolean, numericChunk: Boolean): BundleResult? {
        val ext = if (!appBundle && !numericChunk && IdentityUrlPolicy.isCssAsset(address)) ".css" else ".js"
        if (appBundle) {
            val key = "app|" + compatibilityScript.hashCode() + "|" + address
            val cached = cachedAssets[key] ?: readDiskBundle(key, ext)
            if (cached != null) {
                putMemoryCache(key, cached)
                return BundleResult(cached, false)
            }
        } else if (numericChunk) {
            val patchedKey = "patched|" + PddBundleAdapter.VERSION + "|" + address
            val patched = cachedAssets[patchedKey] ?: readDiskBundle(patchedKey, ext)
            if (patched != null) {
                putMemoryCache(patchedKey, patched)
                return BundleResult(patched, false)
            }
            val rawKey = "raw|" + address
            val raw = cachedAssets[rawKey] ?: readDiskBundle(rawKey, ext)
            if (raw != null) {
                putMemoryCache(rawKey, raw)
                return BundleResult(raw, true)
            }
        } else {
            val rawKey = "raw|" + address
            val cached = cachedAssets[rawKey] ?: readDiskBundle(rawKey, ext)
            if (cached != null) {
                putMemoryCache(rawKey, cached)
                return BundleResult(cached, true)
            }
        }

        var connection: HttpURLConnection? = null
        try {
            val parsed = URL(address)
            if (parsed.protocol != "https" || parsed.host != "pfile.pddpic.com") return null
            connection = parsed.openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 12_000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Accept-Encoding", "gzip")
            if (connection.responseCode != 200) return null
            val type = connection.contentType
            val expectCss = ext == ".css"
            if (type == null || (if (expectCss) !type.contains("css") else !(type.contains("javascript") || type.contains("ecmascript")))) return null
            var rawStream: InputStream = connection.inputStream
            if ("gzip".equals(connection.contentEncoding, ignoreCase = true)) rawStream = GZIPInputStream(rawStream)
            rawStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > 6 * 1024 * 1024) return null
                    output.write(buffer, 0, count)
                }
                val bytes = output.toByteArray()
                if (appBundle) {
                    val key = "app|" + compatibilityScript.hashCode() + "|" + address
                    putMemoryCache(key, bytes)
                    writeDiskBundle(key, ext, bytes)
                    return BundleResult(bytes, false)
                }
                if (numericChunk) {
                    val source = String(bytes, StandardCharsets.UTF_8)
                    val patchedSource = PddBundleAdapter.patchNumericChunk(source)
                    if (patchedSource != null) {
                        val patchedBytes = patchedSource.toByteArray(StandardCharsets.UTF_8)
                        val patchedKey = "patched|" + PddBundleAdapter.VERSION + "|" + address
                        putMemoryCache(patchedKey, patchedBytes)
                        writeDiskBundle(patchedKey, ext, patchedBytes)
                        return BundleResult(patchedBytes, false)
                    }
                    if (IdentityUrlPolicy.pddRefreshPart(address) != null) return null
                }
                val rawKey = "raw|" + address
                putMemoryCache(rawKey, bytes)
                writeDiskBundle(rawKey, ext, bytes)
                return BundleResult(bytes, true)
            }
        } catch (_: Exception) {
            return null
        } finally {
            connection?.disconnect()
        }
    }

    private fun bundleCacheFile(cacheKey: String, ext: String): java.io.File? {
        return try {
            val dir = java.io.File(context.cacheDir, "pdd_bundles_v3")
            if (!dir.exists() && !dir.mkdirs()) return null
            val hash = MessageDigest.getInstance("SHA-256").digest(cacheKey.toByteArray(StandardCharsets.UTF_8))
            val hex = StringBuilder(64)
            for (b in hash) hex.append(String.format(Locale.ROOT, "%02x", b))
            java.io.File(dir, "$hex$ext")
        } catch (_: Exception) {
            null
        }
    }

    private fun readDiskBundle(cacheKey: String, ext: String): ByteArray? {
        val file = bundleCacheFile(cacheKey, ext) ?: return null
        if (!file.isFile || file.length() <= 32 || file.length() > (6L * 1024 * 1024) + 32) return null
        val key = bundleCacheKey ?: return null
        val sealed = try {
            file.readBytes()
        } catch (_: Exception) {
            null
        } ?: return null
        val bytes = PddBundleCacheIntegrity.open(key, cacheKey, sealed, 6 * 1024 * 1024)
        if (bytes == null) {
            runCatching { file.delete() }
            return null
        }
        return bytes
    }

    private fun writeDiskBundle(cacheKey: String, ext: String, bytes: ByteArray) {
        val file = bundleCacheFile(cacheKey, ext) ?: return
        if (bytes.isEmpty() || bytes.size > 6 * 1024 * 1024) return
        val key = bundleCacheKey ?: return
        try {
            val sealed = PddBundleCacheIntegrity.seal(key, cacheKey, bytes)
            val dir = file.parentFile
            val existing = dir?.listFiles()
            if (existing != null && existing.size >= 64) existing.forEach { it.delete() }
            val tmp = java.io.File(dir, file.name + ".tmp")
            tmp.writeBytes(sealed)
            if (!tmp.renameTo(file)) tmp.delete()
        } catch (_: Exception) {
        }
    }

    private fun putMemoryCache(key: String, bytes: ByteArray) {
        if (cachedAssets.size >= 32) cachedAssets.clear()
        cachedAssets[key] = bytes
    }

    private fun readAsset(assets: android.content.res.AssetManager, name: String): String =
        assets.open(name).bufferedReader(StandardCharsets.UTF_8).use { it.readText() }

    private fun readBridgeAsset(assets: android.content.res.AssetManager, name: String): String =
        readAsset(assets, name).replace(PddNativeBridgePolicy.TOKEN_PLACEHOLDER, bridgeToken)

    companion object {

        /**
         * Boolean-only visibility check of the official projected barcode/QR image.
         * No code value, image data or page content crosses into native code.
         * strict=true checks viewport hit-testing (visible WebView); strict=false is used only
         * while the same WebView is hidden at height 0 for background recovery/refresh.
         */
        const val VISIBILITY_SCRIPT =
            "function(strict){var root=document.getElementById('hc-pdd-identity');if(!root)return false;" +
                "var codes=root.querySelectorAll('.hc-pdd-barcode,.hc-pdd-qr');" +
                "return Array.prototype.some.call(codes,function(n){" +
                "if(n.tagName==='IMG'&&(!n.complete||!n.naturalWidth))return false;" +
                "for(var p=n;p;p=p.parentElement){var s=getComputedStyle(p);" +
                "if(s.display==='none'||s.visibility!=='visible'||Number(s.opacity)===0)return false;}" +
                "if(!strict)return true;" +
                "var r=n.getBoundingClientRect();if(r.width<=40||r.height<=20)return false;" +
                "if(r.bottom<=0||r.top>=innerHeight)return false;" +
                "var cx=Math.max(0,Math.min(innerWidth-1,r.left+r.width/2));" +
                "var cy=Math.max(0,Math.min(innerHeight-1,r.top+r.height/2));" +
                "var top=document.elementFromPoint(cx,cy);" +
                "return !!(top&&(top===n||n.contains(top)||root.contains(top)));});}"
    }
}
