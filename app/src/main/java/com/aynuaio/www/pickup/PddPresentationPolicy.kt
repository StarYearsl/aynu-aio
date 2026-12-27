package com.aynuaio.www.pickup

/**
 * Pure presentation rules for the PDD WebView full-screen host.
 * Full-screen transitions only re-parent the same WebView; they never reload it.
 */
object PddPresentationPolicy {
    fun onStageChanged(previous: PddStage, next: PddStage, currentFullscreen: Boolean): Boolean = when {
        previous == next -> currentFullscreen
        next == PddStage.VERIFICATION -> true
        next == PddStage.READY -> false
        else -> currentFullscreen
    }

    fun onQrEntryRequested(selectedPlatform: PickupPlatform, loggingOut: Boolean): Boolean =
        selectedPlatform == PickupPlatform.PDD && !loggingOut

    fun onManualRequested(selectedPlatform: PickupPlatform, loggingOut: Boolean): Boolean =
        selectedPlatform == PickupPlatform.PDD && !loggingOut

    fun onCollapsed(): Boolean = false

    fun onPlatformLeft(): Boolean = false

    /**
     * Logged-out/verification cards never expose the inline webpage; the same WebView
     * only shows inline inside the shared card once the official identity code is ready.
     */
    fun showInlineWeb(stage: PddStage, fullscreen: Boolean, loggingOut: Boolean): Boolean =
        !fullscreen && !loggingOut && stage == PddStage.READY

    /** Compact card mode crops the official page to the barcode visible area only in the READY card. */
    fun compactCardMode(stage: PddStage, fullscreen: Boolean): Boolean =
        stage == PddStage.READY && !fullscreen

    /**
     * Keep the last successfully measured card height while entering fullscreen or during a
     * transient re-isolation failure, so returning to the card never collapses to zero height
     * or replays the "正在整理官方条码" loading state.
     */
    fun compactHeightAfterMetric(previous: Int, isolated: Boolean, measured: Int): Int =
        if (isolated && measured > 0) measured else previous

    /** The shared 扫码登录 action always opens the full-screen official page directly. */
    fun loginActionOpensFullscreen(): Boolean = true

    /** Presentation changes must never trigger a WebView load or lost verification state. */
    fun presentationChangeReloadsWebView(): Boolean = false
}
