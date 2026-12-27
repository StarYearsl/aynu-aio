package com.aynuaio.www.pickup

/** What the PDD WebView should do when the app returns to the foreground. */
enum class PddResumeAction {
    /** Stay on the live official login/verification page; never reload it. */
    KEEP_AUTH_PAGE,
    /** Re-check the live official identity page without reloading or reading credentials. */
    RECHECK_IDENTITY,
    /** Previous page is blank/error/unknown; only then reload the official entry. */
    LOAD_ENTRY
}

enum class PddHomeRedirectAction { ALLOW, REDIRECT_ENTRY_ONCE, STOP_LOOP }

enum class PddFailureReason {
    LOAD_ERROR,
    HTTP_ERROR,
    SSL_ERROR,
    COMPAT_BUNDLE,
    CODE_TIMEOUT,
    HOME_LOOP,
    QR_SAVE,
    ADAPT_FAILED
}

/**
 * Pure navigation/state rules for the Pinduoduo official page flow.
 *
 * Safety invariants:
 * - Returning to the foreground while on the official login/verification page keeps
 *   the same WebView document alive. It does not reload ENTRY or restart the QR flow.
 * - Navigation to the identity page happens only after the official page reports a
 *   successful auth ticket (boolean signal) or after the official page itself redirects.
 * - No credentials are read, no ticket/verification request is synthesized or replayed.
 * - A home redirect is followed at most once per login cycle to avoid redirect loops.
 */
object PddAuthRecoveryPolicy {
    fun resumeAction(currentUrl: String?): PddResumeAction = when {
        IdentityUrlPolicy.isPddLoginUrl(currentUrl) || IdentityUrlPolicy.isPddVerificationUrl(currentUrl) ->
            PddResumeAction.KEEP_AUTH_PAGE
        IdentityUrlPolicy.isPddIdentityUrl(currentUrl) -> PddResumeAction.RECHECK_IDENTITY
        else -> PddResumeAction.LOAD_ENTRY
    }

    fun homeRedirectAction(currentUrl: String?, guardUsed: Boolean): PddHomeRedirectAction = when {
        !IdentityUrlPolicy.isPddHomeRedirect(currentUrl) -> PddHomeRedirectAction.ALLOW
        !guardUsed -> PddHomeRedirectAction.REDIRECT_ENTRY_ONCE
        else -> PddHomeRedirectAction.STOP_LOOP
    }

    /**
     * True only when the official page itself completed the ticket exchange on a
     * login/verification page and we have not handled that signal for this page yet.
     */
    fun shouldEnterIdentityAfterOfficialTicket(currentUrl: String?, alreadyHandled: Boolean): Boolean {
        if (alreadyHandled) return false
        return IdentityUrlPolicy.isPddLoginUrl(currentUrl) || IdentityUrlPolicy.isPddVerificationUrl(currentUrl)
    }

    /** Short, redacted failure hints with the official page stage for device-side triage. */
    fun failureMessage(reason: PddFailureReason, currentUrl: String?): String {
        val stage = pageLabel(currentUrl)
        return when (reason) {
            PddFailureReason.LOAD_ERROR -> "加载失败（阶段：$stage），请检查网络后重试"
            PddFailureReason.HTTP_ERROR -> "官方页面暂不可用（阶段：$stage），请稍后重试"
            PddFailureReason.SSL_ERROR -> "安全连接失败（阶段：$stage），请检查网络或手机日期"
            PddFailureReason.COMPAT_BUNDLE -> "兼容脚本加载失败（阶段：$stage），请点重试"
            PddFailureReason.CODE_TIMEOUT -> "未显示身份码（阶段：$stage），请重试或打开官方 App"
            PddFailureReason.HOME_LOOP -> "登录跳转异常（阶段：官方跳转），请重试或打开官方 App"
            PddFailureReason.QR_SAVE -> "二维码保存失败（阶段：登录二维码），请改用官方 App 身份码"
            PddFailureReason.ADAPT_FAILED -> "条码适配失败（阶段：官方身份码页），请全屏查看官方页面"
        }
    }

    /** Redacted page label only: no paths, queries, fragments or query values. */
    fun pageLabel(currentUrl: String?): String = when {
        IdentityUrlPolicy.isPddLoginUrl(currentUrl) -> "官方登录页"
        IdentityUrlPolicy.isPddVerificationUrl(currentUrl) -> "官方验证页"
        IdentityUrlPolicy.isPddIdentityUrl(currentUrl) -> "官方身份码页"
        IdentityUrlPolicy.isPddHomeRedirect(currentUrl) -> "官方跳转页"
        else -> "官方页面"
    }
}
