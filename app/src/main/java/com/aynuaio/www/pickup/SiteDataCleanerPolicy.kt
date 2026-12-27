package com.aynuaio.www.pickup

/** Pure success semantics for app-level WebView data cleanup. */
object SiteDataCleanerPolicy {
    /**
     * CookieManager.removeAllCookies(ValueCallback<Boolean>) reports whether any cookie
     * was removed; an empty cookie jar legitimately passes false. Success therefore
     * depends on the verified post-clear state plus WebStorage/flush success.
     */
    @Suppress("UNUSED_PARAMETER")
    fun isClearAllSuccessful(
        removedAnyCookie: Boolean,
        hasCookiesAfter: Boolean,
        webStorageCleared: Boolean,
        flushSucceeded: Boolean
    ): Boolean = webStorageCleared && flushSucceeded && !hasCookiesAfter
}
