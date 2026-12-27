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

    /** Presentation changes must never trigger a WebView load or lost verification state. */
    fun presentationChangeReloadsWebView(): Boolean = false
}
