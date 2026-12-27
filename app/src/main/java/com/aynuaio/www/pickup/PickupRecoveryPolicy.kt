package com.aynuaio.www.pickup

/**
 * Pure rules for the non-sensitive "has produced an official PDD code before" hint.
 *
 * The hint only permits one background attempt to load the official entry page when the
 * active PDD card is entered. It never marks the user as logged in and never opens the QR
 * popup or full-screen login. Explicit logout or an official redirect to the login page
 * clears it; network/server failures keep it so retry can attempt again.
 */
object PickupRecoveryPolicy {
    private val AUTO_ATTEMPT_STAGES = setOf(
        PddStage.IDLE,
        PddStage.EXPIRED,
        PddStage.NETWORK_ERROR,
        PddStage.SERVICE_UNAVAILABLE,
        PddStage.SSL_ERROR,
        PddStage.DEGRADED
    )

    fun shouldAutoAttemptOnActiveEntry(
        hint: Boolean,
        stage: PddStage,
        fullscreen: Boolean,
        loggingOut: Boolean,
        attemptedThisEntry: Boolean
    ): Boolean = hint && !fullscreen && !loggingOut && !attemptedThisEntry && stage in AUTO_ATTEMPT_STAGES

    fun hintAfterStage(stage: PddStage, currentHint: Boolean): Boolean = when (stage) {
        PddStage.READY -> true
        // Explicit official login redirect means the previous session is no longer valid.
        PddStage.NEED_LOGIN -> false
        else -> currentHint
    }

    enum class ReturnValidation { SHOW_DIRECT, HIDE_AND_REFRESH }

    /** On return to the live identity page: valid -> show directly; invalid -> hide + refresh once. */
    fun onReturnToIdentity(visible: Boolean): ReturnValidation =
        if (visible) ReturnValidation.SHOW_DIRECT else ReturnValidation.HIDE_AND_REFRESH

    /** Platform/tab foreground switching preserves the same WebView instance (no destroy/reload). */
    fun platformSwitchPreservesWebView(): Boolean = true
    fun platformSwitchResetsState(): Boolean = false
    fun platformSwitchIncrementsGeneration(): Boolean = false

    fun hintAfterLogout(): Boolean = false

    /** The hint is never proof of login; READY must come from the official page itself. */
    fun hintMeansLoggedIn(): Boolean = false

    /** Automatic recovery never opens the QR popup, full-screen login or auto-scans. */
    fun autoRecoveryOpensQrOrFullscreen(): Boolean = false
}
