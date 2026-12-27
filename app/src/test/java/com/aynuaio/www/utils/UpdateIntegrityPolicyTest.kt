package com.aynuaio.www.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateIntegrityPolicyTest {
    private val sha = "a".repeat(64)

    @Test
    fun `only gitlab https hosts on default port without userinfo are trusted`() {
        assertTrue(UpdateIntegrityPolicy.isTrustedUrl("https://gitlab.com/group/project/-/releases/v1/downloads/app.apk"))
        assertTrue(UpdateIntegrityPolicy.isTrustedUrl("https://objects.gitlab.com/app.apk"))
        assertFalse(UpdateIntegrityPolicy.isTrustedUrl("http://gitlab.com/app.apk"))
        assertFalse(UpdateIntegrityPolicy.isTrustedUrl("https://gitlab.com.evil.example/app.apk"))
        assertFalse(UpdateIntegrityPolicy.isTrustedUrl("https://user:pass@gitlab.com/app.apk"))
        assertFalse(UpdateIntegrityPolicy.isTrustedUrl("https://gitlab.com:8443/app.apk"))
        assertFalse(UpdateIntegrityPolicy.isTrustedUrl("file:///sdcard/app.apk"))
    }

    @Test
    fun `requires positive bounded size and valid sha256`() {
        assertNull(UpdateIntegrityPolicy.validationError("https://gitlab.com/app.apk", 12_345L, sha))
        assertNull(UpdateIntegrityPolicy.validationError("https://gitlab.com/app.apk", 12_345L, "sha256:${sha.uppercase()}"))
        assertNotNull(UpdateIntegrityPolicy.validationError("https://gitlab.com/app.apk", 0L, sha))
        assertNotNull(UpdateIntegrityPolicy.validationError("https://gitlab.com/app.apk", 12_345L, null))
        assertNotNull(UpdateIntegrityPolicy.validationError("https://gitlab.com/app.apk", 12_345L, "abc"))
        assertNotNull(UpdateIntegrityPolicy.validationError("https://evil.example/app.apk", 12_345L, sha))
        assertNotNull(UpdateIntegrityPolicy.validationError("https://gitlab.com/app.apk", UpdateIntegrityPolicy.MAX_APK_BYTES + 1, sha))
    }

    @Test
    fun `normalizes sha digest`() {
        assertEquals(sha, UpdateIntegrityPolicy.normalizeSha256("SHA256:${sha.uppercase()}"))
        assertNull(UpdateIntegrityPolicy.normalizeSha256(null))
    }
}
