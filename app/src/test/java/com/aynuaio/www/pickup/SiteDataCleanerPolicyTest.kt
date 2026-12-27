package com.aynuaio.www.pickup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteDataCleanerPolicyTest {
    @Test
    fun `empty cookie jar returning false is still a successful clear`() {
        assertTrue(SiteDataCleanerPolicy.isClearAllSuccessful(
            removedAnyCookie = false,
            hasCookiesAfter = false,
            webStorageCleared = true,
            flushSucceeded = true
        ))
    }

    @Test
    fun `cookies present or failed storage or flush require retry`() {
        assertTrue(SiteDataCleanerPolicy.isClearAllSuccessful(
            removedAnyCookie = true,
            hasCookiesAfter = false,
            webStorageCleared = true,
            flushSucceeded = true
        ))
        assertFalse(SiteDataCleanerPolicy.isClearAllSuccessful(
            removedAnyCookie = false,
            hasCookiesAfter = true,
            webStorageCleared = true,
            flushSucceeded = true
        ))
        assertFalse(SiteDataCleanerPolicy.isClearAllSuccessful(
            removedAnyCookie = true,
            hasCookiesAfter = false,
            webStorageCleared = false,
            flushSucceeded = true
        ))
        assertFalse(SiteDataCleanerPolicy.isClearAllSuccessful(
            removedAnyCookie = true,
            hasCookiesAfter = false,
            webStorageCleared = true,
            flushSucceeded = false
        ))
    }
}
