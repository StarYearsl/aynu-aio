package com.aynuaio.www.pickup

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Official Taobao login page inside the app's WebView data store.
 * Strict HTTPS/host policy, no file access, no mixed content, no downloads.
 * User enters credentials/verification only on the official page.
 */
class TaobaoLoginWebView(
    context: Context,
    private val listener: Listener
) : WebView(context) {
    interface Listener {
        fun onBlocked()
        fun onSslError()
        fun onLoadError()
    }

    init {
        @SuppressLint("SetJavaScriptEnabled")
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
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        setDownloadListener { _, _, _, _, _ -> listener.onBlocked() }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                return handle(view, request.url.toString())
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = handle(view, url)

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                when (IdentityUrlPolicy.taobaoAction(url)) {
                    IdentityUrlPolicy.Action.ALLOW -> {}
                    IdentityUrlPolicy.Action.HTTPS_UPGRADE -> {
                        view.stopLoading()
                        view.loadUrl("https" + url.substring(url.indexOf(':')))
                    }
                    IdentityUrlPolicy.Action.IGNORE_SCHEME -> {
                        view.stopLoading()
                        listener.onBlocked()
                    }
                    IdentityUrlPolicy.Action.BLOCK -> {
                        view.stopLoading()
                        if (url != "about:blank") listener.onBlocked()
                    }
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (IdentityUrlPolicy.taobaoAction(url) == IdentityUrlPolicy.Action.ALLOW) {
                    CookieManager.getInstance().flush()
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) listener.onLoadError()
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                listener.onSslError()
            }
        }
        webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                request.deny()
            }
        }
        loadUrl(IdentityUrlPolicy.TAOBAO_LOGIN_URL)
    }

    private fun handle(view: WebView, raw: String): Boolean {
        return when (IdentityUrlPolicy.taobaoAction(raw)) {
            IdentityUrlPolicy.Action.ALLOW -> false
            IdentityUrlPolicy.Action.HTTPS_UPGRADE -> {
                view.loadUrl("https" + raw.substring(raw.indexOf(':')))
                true
            }
            IdentityUrlPolicy.Action.IGNORE_SCHEME -> {
                listener.onBlocked()
                true
            }
            IdentityUrlPolicy.Action.BLOCK -> {
                if (raw != "about:blank") listener.onBlocked()
                true
            }
        }
    }

    fun destroyPage() {
        stopLoading()
        webChromeClient = null
        webViewClient = WebViewClient()
        removeAllViews()
        destroy()
    }
}
