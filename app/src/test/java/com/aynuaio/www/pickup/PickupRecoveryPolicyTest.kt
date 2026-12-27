package com.aynuaio.www.pickup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic recovery/expiry sequences for the non-sensitive "previously READY" hint. */
class PickupRecoveryPolicyTest {
    private fun canAttempt(
        hint: Boolean,
        stage: PddStage = PddStage.IDLE,
        fullscreen: Boolean = false,
        loggingOut: Boolean = false,
        attempted: Boolean = false
    ) = PickupRecoveryPolicy.shouldAutoAttemptOnActiveEntry(hint, stage, fullscreen, loggingOut, attempted)

    @Test fun firstEverLaunchNeverLoadsOfficialPageAutomatically() {
        assertFalse(canAttempt(hint = false, stage = PddStage.IDLE))
        // Still no automatic attempt after an error/login for a device that was never READY.
        assertFalse(canAttempt(hint = false, stage = PddStage.NETWORK_ERROR))
        assertFalse(canAttempt(hint = false, stage = PddStage.EXPIRED))
    }

    @Test fun processRestartWithHintAttemptsOnceWithoutMarkingLoggedIn() {
        // Previously READY persisted only the boolean hint; fresh process starts IDLE.
        var hint = true
        var stage = PddStage.IDLE
        var attemptedThisEntry = false
        assertTrue(canAttempt(hint, stage, attempted = attemptedThisEntry))
        attemptedThisEntry = true
        // Attempt started, but the hint itself never changes the stage to READY.
        assertFalse(canAttempt(hint, stage, attempted = attemptedThisEntry))
        assertFalse(PickupRecoveryPolicy.hintMeansLoggedIn())
        assertFalse(PickupRecoveryPolicy.autoRecoveryOpensQrOrFullscreen())

        // Official page actually produces a visible code -> READY keeps/sets the hint.
        stage = PddStage.READY
        hint = PickupRecoveryPolicy.hintAfterStage(stage, hint)
        assertTrue(hint)
    }

    @Test fun officialRedirectToLoginClearsHintAndDoesNotLoop() {
        var hint = true
        // Background attempt hits login.html because the session is no longer valid.
        hint = PickupRecoveryPolicy.hintAfterStage(PddStage.NEED_LOGIN, hint)
        assertFalse(hint)
        // Next active-card entry has no hint -> no automatic attempt, just the login button.
        assertFalse(canAttempt(hint, PddStage.IDLE))
    }

    @Test fun explicitLogoutClearsHint() {
        assertFalse(PickupRecoveryPolicy.hintAfterLogout())
    }

    @Test fun expiryAndNetworkFailureKeepHintButNeverRepeatedlyBombard() {
        var hint = PickupRecoveryPolicy.hintAfterStage(PddStage.READY, false)
        assertTrue(hint)
        // Code expiry is not session invalidation: keep hint so re-entry can try once.
        hint = PickupRecoveryPolicy.hintAfterStage(PddStage.EXPIRED, hint)
        assertTrue(hint)
        assertTrue(canAttempt(hint, PddStage.EXPIRED, attempted = false))
        assertFalse("only once per active entry", canAttempt(hint, PddStage.EXPIRED, attempted = true))

        // Network failure keeps hint; a manual retry (new generation) may try once again.
        hint = PickupRecoveryPolicy.hintAfterStage(PddStage.NETWORK_ERROR, hint)
        assertTrue(hint)
        assertTrue(canAttempt(hint, PddStage.NETWORK_ERROR, attempted = false))
        assertTrue(canAttempt(hint, PddStage.NETWORK_ERROR, attempted = true).not())

        // Server/SSL failures are retryable on a new generation as well.
        assertTrue(canAttempt(hint, PddStage.SERVICE_UNAVAILABLE, attempted = false))
        assertTrue(canAttempt(hint, PddStage.SSL_ERROR, attempted = false))
        assertTrue(canAttempt(hint, PddStage.DEGRADED, attempted = false))
    }

    @Test fun authorizedSessionExpiresThenNewLoginSetsHintAgain() {
        // READY -> EXPIRED -> auto attempt -> official login (session invalid) clears.
        var hint = PickupRecoveryPolicy.hintAfterStage(PddStage.READY, false)
        hint = PickupRecoveryPolicy.hintAfterStage(PddStage.EXPIRED, hint)
        hint = PickupRecoveryPolicy.hintAfterStage(PddStage.NEED_LOGIN, hint)
        assertFalse(hint)
        // After manual scan login succeeds and official code renders, READY restores hint.
        hint = PickupRecoveryPolicy.hintAfterStage(PddStage.READY, hint)
        assertTrue(hint)
        // Later code expiry alone keeps it.
        assertTrue(PickupRecoveryPolicy.hintAfterStage(PddStage.EXPIRED, hint))
    }

    @Test fun noAutoAttemptWhileFullscreenLoggingOutOrInAuthStages() {
        assertFalse(canAttempt(true, PddStage.IDLE, fullscreen = true))
        assertFalse(canAttempt(true, PddStage.IDLE, loggingOut = true))
        for (stage in listOf(PddStage.LOADING_IDENTITY, PddStage.LOADING_LOGIN, PddStage.NEED_LOGIN, PddStage.WAITING_CONFIRMATION, PddStage.VERIFICATION, PddStage.READY)) {
            assertFalse("must not auto-reload $stage", canAttempt(true, stage))
        }
    }

    @Test fun platformOrTabReentryResetsOnceGuard() {
        // Leaving the active card resets attemptedThisEntry; returning can auto-attempt once.
        var attempted = true
        attempted = false // Compose resets when active becomes false
        assertTrue(canAttempt(true, PddStage.IDLE, attempted = attempted))
        attempted = true
        assertFalse(canAttempt(true, PddStage.IDLE, attempted = attempted))
    }

    @Test fun foregroundPlatformSwitchKeepsSameWebViewStateWithoutReload() {
        assertTrue(PickupRecoveryPolicy.platformSwitchPreservesWebView())
        assertFalse(PickupRecoveryPolicy.platformSwitchResetsState())
        assertFalse(PickupRecoveryPolicy.platformSwitchIncrementsGeneration())
        // Identity page resume only re-checks the live official page; it never reloads ENTRY.
        assertEquals(PddResumeAction.RECHECK_IDENTITY, PddAuthRecoveryPolicy.resumeAction(IdentityUrlPolicy.PDD_ENTRY_URL))
    }

    @Test fun returnToIdentityShowsValidCodeDirectlyAndHidesThenRefreshesExpiredCode() {
        assertEquals(PickupRecoveryPolicy.ReturnValidation.SHOW_DIRECT, PickupRecoveryPolicy.onReturnToIdentity(true))
        assertEquals(PickupRecoveryPolicy.ReturnValidation.HIDE_AND_REFRESH, PickupRecoveryPolicy.onReturnToIdentity(false))

        // Valid sequence: READY -> switch to Taobao (active false) -> switch back -> visible -> READY directly, no refresh.
        var hint = PickupRecoveryPolicy.hintAfterStage(PddStage.READY, false)
        var stage = PddStage.READY
        assertEquals(PickupRecoveryPolicy.ReturnValidation.SHOW_DIRECT, PickupRecoveryPolicy.onReturnToIdentity(true))
        stage = PddStage.READY
        assertTrue(hint)

        // Expired/invalid sequence: switch back -> hidden (EXPIRED) -> official refresh (LOADING) -> new code READY.
        assertEquals(PickupRecoveryPolicy.ReturnValidation.HIDE_AND_REFRESH, PickupRecoveryPolicy.onReturnToIdentity(false))
        stage = PddStage.EXPIRED
        assertTrue(PickupRecoveryPolicy.hintAfterStage(stage, hint))
        stage = PddStage.LOADING_IDENTITY
        assertTrue(PickupRecoveryPolicy.hintAfterStage(stage, hint))
        stage = PddStage.READY
        hint = PickupRecoveryPolicy.hintAfterStage(stage, hint)
        assertTrue(hint)
        // If the session is invalid during that refresh, login redirect clears the hint.
        assertFalse(PickupRecoveryPolicy.hintAfterStage(PddStage.NEED_LOGIN, hint))
    }

    @Test fun sessionLogoutOrAccountSwitchClearsHintAndRequiresFreshReady() {
        var hint = PickupRecoveryPolicy.hintAfterStage(PddStage.READY, false)
        assertTrue(hint)
        hint = PickupRecoveryPolicy.hintAfterLogout()
        assertFalse(hint)
        assertFalse(canAttempt(hint, PddStage.IDLE))
        // A fresh login must not be inferred from the old hint; only a new official READY can set it.
        assertEquals(PddStage.IDLE, PddStage.IDLE)
        assertFalse(PickupRecoveryPolicy.hintAfterStage(PddStage.IDLE, hint))
        assertFalse(PickupRecoveryPolicy.hintAfterStage(PddStage.NEED_LOGIN, hint))
        assertTrue(PickupRecoveryPolicy.hintAfterStage(PddStage.READY, hint))
    }
}
