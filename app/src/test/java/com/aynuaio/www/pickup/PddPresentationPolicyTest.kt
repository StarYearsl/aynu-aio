package com.aynuaio.www.pickup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PddPresentationPolicyTest {
    @Test fun verificationAutomaticallyOpensFullscreen() {
        assertTrue(PddPresentationPolicy.onStageChanged(PddStage.NEED_LOGIN, PddStage.VERIFICATION, false))
        assertTrue(PddPresentationPolicy.onStageChanged(PddStage.WAITING_CONFIRMATION, PddStage.VERIFICATION, false))
    }

    @Test fun readyAutomaticallyReturnsToCard() {
        assertFalse(PddPresentationPolicy.onStageChanged(PddStage.VERIFICATION, PddStage.READY, true))
        assertFalse(PddPresentationPolicy.onStageChanged(PddStage.LOADING_IDENTITY, PddStage.READY, true))
    }

    @Test fun duplicateVerificationStageKeepsManualCollapse() {
        // User pressed back from fullscreen verification; a repeated stage callback must not force it open again.
        assertFalse(PddPresentationPolicy.onStageChanged(PddStage.VERIFICATION, PddStage.VERIFICATION, false))
        assertFalse(PddPresentationPolicy.onStageChanged(PddStage.VERIFICATION, PddStage.LOADING_IDENTITY, false))
        // A new login cycle reaching verification again does auto-open.
        assertTrue(PddPresentationPolicy.onStageChanged(PddStage.LOADING_IDENTITY, PddStage.VERIFICATION, false))
    }

    @Test fun qrEntryClickOpensFullscreenOnlyForActivePdd() {
        assertTrue(PddPresentationPolicy.onQrEntryRequested(PickupPlatform.PDD, false))
        assertFalse(PddPresentationPolicy.onQrEntryRequested(PickupPlatform.PDD, true))
        assertFalse(PddPresentationPolicy.onQrEntryRequested(PickupPlatform.TAOBAO, false))
    }

    @Test fun manualFullscreenAndCollapsePreserveSameWebViewDocument() {
        var fullscreen = false
        fullscreen = PddPresentationPolicy.onManualRequested(PickupPlatform.PDD, false)
        assertTrue(fullscreen)
        // Collapse/reopen only changes presentation; the policy never asks for a reload.
        fullscreen = PddPresentationPolicy.onCollapsed()
        assertFalse(fullscreen)
        fullscreen = PddPresentationPolicy.onManualRequested(PickupPlatform.PDD, false)
        assertTrue(fullscreen)
        assertFalse(PddPresentationPolicy.onManualRequested(PickupPlatform.PDD, true))
        assertFalse(PddPresentationPolicy.presentationChangeReloadsWebView())
    }

    @Test fun leavingPlatformOrResettingClosesFullscreen() {
        assertFalse(PddPresentationPolicy.onPlatformLeft())
    }

    @Test fun loggedOutAndVerificationCardsHideWebPageAndLoginOpensFullscreen() {
        for (stage in listOf(PddStage.IDLE, PddStage.NEED_LOGIN, PddStage.WAITING_CONFIRMATION, PddStage.VERIFICATION, PddStage.LOADING_IDENTITY, PddStage.DEGRADED)) {
            assertFalse("card must not expose webpage in $stage", PddPresentationPolicy.showInlineWeb(stage, fullscreen = false, loggingOut = false))
        }
        assertTrue(PddPresentationPolicy.showInlineWeb(PddStage.READY, fullscreen = false, loggingOut = false))
        assertFalse(PddPresentationPolicy.showInlineWeb(PddStage.READY, fullscreen = true, loggingOut = false))
        assertFalse(PddPresentationPolicy.showInlineWeb(PddStage.READY, fullscreen = false, loggingOut = true))
        assertTrue(PddPresentationPolicy.loginActionOpensFullscreen())
    }

    @Test fun compactCardModeOnlyInReadyCardAndNeverInFullscreen() {
        assertTrue(PddPresentationPolicy.compactCardMode(PddStage.READY, fullscreen = false))
        assertFalse("fullscreen shows the original official page", PddPresentationPolicy.compactCardMode(PddStage.READY, fullscreen = true))
        for (stage in listOf(PddStage.IDLE, PddStage.NEED_LOGIN, PddStage.WAITING_CONFIRMATION, PddStage.VERIFICATION, PddStage.LOADING_IDENTITY, PddStage.EXPIRED)) {
            assertFalse(PddPresentationPolicy.compactCardMode(stage, fullscreen = false))
        }
    }

    @Test fun compactHeightIsCachedAcrossFullscreenAndTransientFailures() {
        // Entering fullscreen reports isolated=false/0; the last good card height must survive.
        assertTrue(PddPresentationPolicy.compactHeightAfterMetric(previous = 132, isolated = false, measured = 0) == 132)
        // A successful measurement updates the card height.
        assertTrue(PddPresentationPolicy.compactHeightAfterMetric(previous = 132, isolated = true, measured = 140) == 140)
        // Invalid zero measurements never overwrite the cached height.
        assertTrue(PddPresentationPolicy.compactHeightAfterMetric(previous = 140, isolated = true, measured = 0) == 140)
    }
}
