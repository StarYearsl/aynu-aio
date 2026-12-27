package com.aynuaio.www.pickup

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.max

/**
 * Native full-screen host for the PDD official WebView. It moves the exact same
 * PddIdentityWebView instance between the inline card container and this overlay,
 * so the live document (QR modal, verification inputs, identity page) is never
 * reloaded or recreated when entering, collapsing or reopening full-screen.
 *
 * No FLAG_SECURE is applied here; foreground screenshots stay available. Recents
 * preview protection is handled separately by the Activity on supported systems.
 */
class PddFullscreenHost(private val activity: Activity) {
    private var root: LinearLayout? = null
    private var webContainer: FrameLayout? = null
    private var titleView: TextView? = null
    private var onBack: (() -> Unit)? = null
    private var attachedWeb: PddIdentityWebView? = null
    private var originalSoftInputMode: Int? = null

    val isShowing: Boolean get() = root != null

    fun show(web: PddIdentityWebView, inlineContainer: FrameLayout, title: String, onBack: () -> Unit) {
        this.onBack = onBack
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
        titleView?.text = title
        if (attachedWeb !== web) {
            val container = webContainer ?: return
            container.removeAllViews()
            if (web.parent !== inlineContainer) {
                (web.parent as? ViewGroup)?.removeView(web)
            }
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
        detachRoot()
        ViewCompat.requestApplyInsets(inlineContainer)
    }

    fun destroy() {
        attachedWeb = null
        webContainer?.removeAllViews()
        detachRoot()
    }

    private fun detachRoot() {
        val r = root ?: return
        (r.parent as? ViewGroup)?.removeView(r)
        root = null
        webContainer = null
        titleView = null
        onBack = null
        originalSoftInputMode?.let { mode ->
            runCatching { activity.window.setSoftInputMode(mode) }
        }
        originalSoftInputMode = null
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

        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE)
            minimumHeight = dp(44)
        }
        val back = TextView(activity).apply {
            text = "‹ 返回"
            textSize = 15f
            setTextColor(Color.parseColor("#111827"))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(12), 0)
            minHeight = dp(44)
            minWidth = dp(64)
            isClickable = true
            isFocusable = true
            contentDescription = "收起全屏"
            setOnClickListener { onBack?.invoke() }
        }
        val title = TextView(activity).apply {
            text = "拼多多"
            textSize = 15f
            setTextColor(Color.parseColor("#111827"))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, dp(14), 0)
        }
        bar.addView(back)
        bar.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val divider = View(activity).apply { setBackgroundColor(Color.parseColor("#E5E7EB")) }
        val webHost = FrameLayout(activity).apply {
            setBackgroundColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }

        container.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))
        container.addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
        container.addView(webHost)

        root = container
        webContainer = webHost
        titleView = title
    }
}
