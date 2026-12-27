package com.aynuaio.www.pickup

import android.app.Activity
import android.graphics.Color
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.max

/**
 * Native full-screen host for the PDD official WebView. It moves the exact same
 * PddIdentityWebView instance between the inline card container and this overlay,
 * so the live document (QR modal, verification inputs, identity page) is never
 * reloaded or recreated when entering, collapsing or reopening full-screen.
 *
 * The top bar is a shared Compose view supplied by the UI layer (same component as
 * Taobao's full-screen bar). No FLAG_SECURE is applied here; foreground screenshots
 * stay available. Recents preview protection is handled by the Activity separately.
 */
class PddFullscreenHost(private val activity: Activity) {
    private var root: LinearLayout? = null
    private var webContainer: FrameLayout? = null
    private var topBarSlot: FrameLayout? = null
    private var attachedTopBar: android.view.View? = null
    private var attachedWeb: PddIdentityWebView? = null
    private var originalSoftInputMode: Int? = null

    val isShowing: Boolean get() = root != null && root?.visibility == android.view.View.VISIBLE

    fun show(
        web: PddIdentityWebView,
        inlineContainer: FrameLayout,
        topBar: android.view.View? = null,
        title: String = "拼多多",
        onBack: () -> Unit = {}
    ) {
        if (root == null) {
            buildRoot()
            val content = activity.findViewById<FrameLayout>(android.R.id.content) ?: return
            originalSoftInputMode = activity.window.attributes.softInputMode
            runCatching {
                activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
            content.addView(
                root,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            )
        }
        root?.visibility = android.view.View.VISIBLE
        if (topBar != null && attachedTopBar !== topBar) {
            val slot = topBarSlot
            slot?.removeAllViews()
            (topBar.parent as? ViewGroup)?.removeView(topBar)
            slot?.addView(
                topBar,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            attachedTopBar = topBar
        }
        if (attachedWeb !== web) {
            val container = webContainer ?: return
            container.removeAllViews()
            (web.parent as? ViewGroup)?.removeView(web)
            container.addView(
                web,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            )
            attachedWeb = web
        }
        web.requestLayout()
        root?.let { ViewCompat.requestApplyInsets(it) }
    }

    /** Collapse back into the inline card container, preserving the same WebView document. */
    fun hideTo(inlineContainer: FrameLayout) {
        val web = attachedWeb
        if (web != null) {
            if (web.parent !== inlineContainer) {
                (web.parent as? ViewGroup)?.removeView(web)
                inlineContainer.addView(
                    web,
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )
            }
            attachedWeb = null
            web.requestLayout()
        }
        // Keep the root (and its Compose top bar) attached but hidden so the Compose
        // composition survives collapse/reopen without being disposed.
        root?.visibility = android.view.View.GONE
        originalSoftInputMode?.let { mode ->
            runCatching { activity.window.setSoftInputMode(mode) }
        }
        originalSoftInputMode = null
        ViewCompat.requestApplyInsets(inlineContainer)
    }

    /** Detach a WebView that is about to be destroyed while keeping the shared top bar alive. */
    fun releaseWeb() {
        attachedWeb?.let { web ->
            (web.parent as? ViewGroup)?.removeView(web)
        }
        attachedWeb = null
        root?.visibility = android.view.View.GONE
        originalSoftInputMode?.let { mode ->
            runCatching { activity.window.setSoftInputMode(mode) }
        }
        originalSoftInputMode = null
    }

    fun destroy() {
        attachedWeb = null
        attachedTopBar = null
        webContainer?.removeAllViews()
        topBarSlot?.removeAllViews()
        val r = root
        (r?.parent as? ViewGroup)?.removeView(r)
        root = null
        webContainer = null
        topBarSlot = null
        originalSoftInputMode?.let { mode ->
            runCatching { activity.window.setSoftInputMode(mode) }
        }
        originalSoftInputMode = null
    }

    /** Fallback used only if a caller did not provide a shared Compose top bar. */
    private fun fallbackTopBar(title: String, onBack: () -> Unit): android.view.View {
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density + 0.5f).toInt()
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE)
            minimumHeight = dp(52)
        }
        val back = android.widget.TextView(activity).apply {
            text = "返回"
            textSize = 15f
            setTextColor(Color.parseColor("#111827"))
            setPadding(dp(12), 0, dp(12), 0)
            minHeight = dp(52)
            isClickable = true
            contentDescription = "收起全屏"
            setOnClickListener { onBack() }
        }
        val titleView = android.widget.TextView(activity).apply {
            text = title
            textSize = 17f
            setTextColor(Color.parseColor("#111827"))
            setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
        }
        row.addView(back)
        row.addView(titleView)
        return row
    }

    private fun buildRoot() {
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density + 0.5f).toInt()

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            fitsSystemWindows = false
            isClickable = true
        }
        ViewCompat.setOnApplyWindowInsetsListener(container) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, max(bars.bottom, ime.bottom))
            insets
        }

        val topSlot = FrameLayout(activity).apply {
            setBackgroundColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val divider = android.view.View(activity).apply {
            setBackgroundColor(Color.parseColor("#E5E7EB"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        }
        val webHost = FrameLayout(activity).apply {
            setBackgroundColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }

        container.addView(topSlot)
        container.addView(divider)
        container.addView(webHost)

        root = container
        webContainer = webHost
        topBarSlot = topSlot
    }
}
