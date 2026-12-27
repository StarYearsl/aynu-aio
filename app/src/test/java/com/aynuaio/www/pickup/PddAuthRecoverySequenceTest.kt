package com.aynuaio.www.pickup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic state-sequence regression tests for the real-device PDD failure:
 * WAITING_CONFIRMATION -> QR_TEMP_SAVED -> (11-13s) LOADING_IDENTITY -> (655-735ms) NEED_LOGIN.
 *
 * These tests drive the same pure policy used by PddIdentityWebView.
 */
class PddAuthRecoverySequenceTest {
    private val login = IdentityUrlPolicy.PDD_LOGIN_URL
    private val entry = IdentityUrlPolicy.PDD_ENTRY_URL
    private val home = "https://m.pinduoduo.net/index.html"
    private val verification = "https://m.pinduoduo.net/psnl_verification.html?from=qr_code_login"

    private class Flow {
        var page: String? = IdentityUrlPolicy.PDD_ENTRY_URL
        var stage: PddStage = PddStage.IDLE
        var homeGuard = false
        var ticketHandled = false
        val stages = ArrayList<PddStage>()

        private fun set(newStage: PddStage) {
            stage = newStage
            stages.add(newStage)
        }

        fun officialRedirectsToLogin() {
            page = IdentityUrlPolicy.PDD_LOGIN_URL
            set(PddStage.NEED_LOGIN)
        }

        fun openQrModal() {
            homeGuard = false
            set(PddStage.WAITING_CONFIRMATION)
        }

        fun scanConfirmed() {
            // Only UI state; login is not complete until the official ticket succeeds.
            set(PddStage.WAITING_CONFIRMATION)
        }

        /** Returns true if the resume action would reload ENTRY (which would be the bug on auth pages). */
        fun resumeFromExternalApp(): PddResumeAction {
            val action = PddAuthRecoveryPolicy.resumeAction(page)
            when (action) {
                PddResumeAction.KEEP_AUTH_PAGE -> Unit
                PddResumeAction.RECHECK_IDENTITY -> Unit
                PddResumeAction.LOAD_ENTRY -> {
                    page = IdentityUrlPolicy.PDD_ENTRY_URL
                    set(PddStage.LOADING_IDENTITY)
                }
            }
            return action
        }

        fun officialTicketSettled(): Boolean {
            if (!PddAuthRecoveryPolicy.shouldEnterIdentityAfterOfficialTicket(page, ticketHandled)) return false
            ticketHandled = true
            page = IdentityUrlPolicy.PDD_ENTRY_URL
            set(PddStage.LOADING_IDENTITY)
            return true
        }

        fun officialHomeRedirect(): Boolean {
            if (!PddAuthRecoveryPolicy.homeRedirectAction(page, homeGuard).let { it == PddHomeRedirectAction.REDIRECT_ENTRY_ONCE }) return false
            homeGuard = true
            page = IdentityUrlPolicy.PDD_ENTRY_URL
            set(PddStage.LOADING_IDENTITY)
            return true
        }

        fun identityPageLoaded() {
            page = IdentityUrlPolicy.PDD_ENTRY_URL
            ticketHandled = false
            set(PddStage.LOADING_IDENTITY)
        }

        fun officialBarcodeVisible(visible: Boolean) {
            if (visible && page == IdentityUrlPolicy.PDD_ENTRY_URL) set(PddStage.READY)
            else if (!visible && stage == PddStage.READY) set(PddStage.EXPIRED)
        }

    }

    @Test fun reportedTimingSequenceNeverReloadsOrBouncesBackToLogin() {
        val flow = Flow()
        flow.officialRedirectsToLogin()
        assertEquals(PddStage.NEED_LOGIN, flow.stage)

        flow.openQrModal()
        assertEquals(PddStage.WAITING_CONFIRMATION, flow.stage)
        // User switches to official PDD app; QR temp is saved. 11-13s later the user returns.
        val resumeAction = flow.resumeFromExternalApp()
        assertEquals(PddResumeAction.KEEP_AUTH_PAGE, resumeAction)
        assertEquals("resume must keep WAITING_CONFIRMATION, not LOADING_IDENTITY", PddStage.WAITING_CONFIRMATION, flow.stage)
        assertEquals("resume must not trigger a second NEED_LOGIN", 1, flow.stages.count { it == PddStage.NEED_LOGIN })

        // Even if the user backgrounds/foregrounds again while waiting, still no reload.
        assertEquals(PddResumeAction.KEEP_AUTH_PAGE, flow.resumeFromExternalApp())
        assertEquals(PddStage.WAITING_CONFIRMATION, flow.stage)

        flow.scanConfirmed()
        assertEquals(PddStage.WAITING_CONFIRMATION, flow.stage)

        // Official page reports ticket success once -> enter identity page once.
        assertTrue(flow.officialTicketSettled())
        assertFalse("duplicate ticket signal must be ignored", flow.officialTicketSettled())
        assertEquals(IdentityUrlPolicy.PDD_ENTRY_URL, flow.page)
        assertEquals(PddStage.LOADING_IDENTITY, flow.stage)

        flow.identityPageLoaded()
        flow.officialBarcodeVisible(true)
        assertEquals(PddStage.READY, flow.stage)
        assertFalse(flow.stages.any { it == PddStage.EXPIRED })

        // After READY, returning to foreground only re-checks the live identity page.
        assertEquals(PddResumeAction.RECHECK_IDENTITY, flow.resumeFromExternalApp())
        assertEquals(PddStage.READY, flow.stage)
    }

    @Test fun loginPageResumeWithoutTicketStaysOnLoginPage() {
        val flow = Flow()
        flow.officialRedirectsToLogin()
        flow.openQrModal()
        repeat(3) {
            assertEquals(PddResumeAction.KEEP_AUTH_PAGE, flow.resumeFromExternalApp())
            assertEquals(PddStage.WAITING_CONFIRMATION, flow.stage)
        }
        // Ticket never settled: no navigation to ENTRY, so no bounce back to login.
        assertEquals(login, flow.page)
        assertTrue(flow.stages.none { it == PddStage.LOADING_IDENTITY && flow.stages.indexOf(it) > 1 })
    }

    @Test fun officialTicketOnVerificationPageEntersIdentityOnceWithoutReplayEvents() {
        val flow = Flow()
        flow.page = verification
        flow.stage = PddStage.VERIFICATION
        assertEquals(PddResumeAction.KEEP_AUTH_PAGE, flow.resumeFromExternalApp())
        assertEquals(PddStage.VERIFICATION, flow.stage)
        assertTrue(flow.officialTicketSettled())
        assertFalse(flow.officialTicketSettled())
        assertEquals(IdentityUrlPolicy.PDD_ENTRY_URL, flow.page)
        flow.identityPageLoaded()
        flow.officialBarcodeVisible(true)
        assertEquals(PddStage.READY, flow.stage)
        // One LOADING_IDENTITY when entering after ticket, one when the identity page starts.
        assertEquals(2, flow.stages.count { it == PddStage.LOADING_IDENTITY })
    }

    @Test fun homeRedirectRedirectsEntryOnceAndStopsInsteadOfLooping() {
        assertEquals(PddHomeRedirectAction.REDIRECT_ENTRY_ONCE, PddAuthRecoveryPolicy.homeRedirectAction(home, false))
        assertEquals(PddHomeRedirectAction.STOP_LOOP, PddAuthRecoveryPolicy.homeRedirectAction(home, true))
        assertEquals(PddHomeRedirectAction.ALLOW, PddAuthRecoveryPolicy.homeRedirectAction(login, false))
        assertEquals(PddHomeRedirectAction.ALLOW, PddAuthRecoveryPolicy.homeRedirectAction(entry, true))

        val flow = Flow()
        flow.officialRedirectsToLogin()
        flow.openQrModal()
        // Official page itself navigates to /index.html after ticket success.
        flow.page = home
        flow.stage = PddStage.LOADING_IDENTITY
        assertTrue(flow.officialHomeRedirect())
        // If ENTRY itself redirects to home again, the guard must stop instead of looping.
        flow.page = home
        assertFalse("second home redirect must not loop", flow.officialHomeRedirect())
        assertEquals(PddHomeRedirectAction.STOP_LOOP, PddAuthRecoveryPolicy.homeRedirectAction(home, flow.homeGuard))
        flow.identityPageLoaded()
        flow.officialBarcodeVisible(true)
        assertEquals(PddStage.READY, flow.stage)
    }

    @Test fun resumePolicyOnlyReloadsNonAuthPages() {
        assertEquals(PddResumeAction.KEEP_AUTH_PAGE, PddAuthRecoveryPolicy.resumeAction(login))
        assertEquals(PddResumeAction.KEEP_AUTH_PAGE, PddAuthRecoveryPolicy.resumeAction("$login?redirect=secret"))
        assertEquals(PddResumeAction.KEEP_AUTH_PAGE, PddAuthRecoveryPolicy.resumeAction(verification))
        assertEquals(PddResumeAction.KEEP_AUTH_PAGE, PddAuthRecoveryPolicy.resumeAction("https://m.pinduoduo.net/login_verification.html"))
        assertEquals(PddResumeAction.RECHECK_IDENTITY, PddAuthRecoveryPolicy.resumeAction(entry))
        assertEquals(PddResumeAction.LOAD_ENTRY, PddAuthRecoveryPolicy.resumeAction("about:blank"))
        assertEquals(PddResumeAction.LOAD_ENTRY, PddAuthRecoveryPolicy.resumeAction(null))
        assertEquals(PddResumeAction.LOAD_ENTRY, PddAuthRecoveryPolicy.resumeAction("https://m.pinduoduo.net/unknown"))
    }

    @Test fun ticketSignalIgnoredOutsideAuthPagesOrWhenAlreadyHandled() {
        assertTrue(PddAuthRecoveryPolicy.shouldEnterIdentityAfterOfficialTicket(login, false))
        assertTrue(PddAuthRecoveryPolicy.shouldEnterIdentityAfterOfficialTicket(verification, false))
        assertFalse(PddAuthRecoveryPolicy.shouldEnterIdentityAfterOfficialTicket(login, true))
        assertFalse(PddAuthRecoveryPolicy.shouldEnterIdentityAfterOfficialTicket(verification, true))
        assertFalse(PddAuthRecoveryPolicy.shouldEnterIdentityAfterOfficialTicket(entry, false))
        assertFalse(PddAuthRecoveryPolicy.shouldEnterIdentityAfterOfficialTicket(home, false))
        assertFalse(PddAuthRecoveryPolicy.shouldEnterIdentityAfterOfficialTicket(null, false))
    }

    @Test fun failureHintsAreConciseStageScopedAndRedacted() {
        val secretUrl = "https://m.pinduoduo.net/login.html?VerifyAuthToken=secret123&ticket=tk_secret"
        val loginReason = PddAuthRecoveryPolicy.failureMessage(PddFailureReason.LOAD_ERROR, secretUrl)
        assertTrue(loginReason.contains("阶段：官方登录页"))
        assertTrue(PddAuthRecoveryPolicy.failureMessage(PddFailureReason.HTTP_ERROR, verification).contains("阶段：官方验证页"))
        assertTrue(PddAuthRecoveryPolicy.failureMessage(PddFailureReason.SSL_ERROR, entry).contains("阶段：官方身份码页"))
        assertTrue(PddAuthRecoveryPolicy.failureMessage(PddFailureReason.CODE_TIMEOUT, entry).contains("阶段：官方身份码页"))
        assertTrue(PddAuthRecoveryPolicy.failureMessage(PddFailureReason.HOME_LOOP, home).contains("阶段：官方跳转"))
        assertTrue(PddAuthRecoveryPolicy.failureMessage(PddFailureReason.COMPAT_BUNDLE, entry).contains("阶段：官方身份码页"))
        assertTrue(PddAuthRecoveryPolicy.failureMessage(PddFailureReason.QR_SAVE, null).contains("阶段：登录二维码"))
        assertTrue(PddAuthRecoveryPolicy.failureMessage(PddFailureReason.ADAPT_FAILED, entry).contains("条码适配失败"))
        assertTrue(PddAuthRecoveryPolicy.failureMessage(PddFailureReason.ADAPT_FAILED, entry).contains("全屏查看官方页面"))
        for (reason in PddFailureReason.entries) {
            val message = PddAuthRecoveryPolicy.failureMessage(reason, secretUrl)
            assertFalse(message.contains("secret123"))
            assertFalse(message.contains("tk_secret"))
            assertFalse(message.contains("VerifyAuthToken"))
            assertFalse(message.contains("?"))
            assertFalse(message.contains("CS10"))
        }
        assertEquals("官方页面", PddAuthRecoveryPolicy.pageLabel("https://m.pinduoduo.net/unknown?token=secret"))
    }
}
