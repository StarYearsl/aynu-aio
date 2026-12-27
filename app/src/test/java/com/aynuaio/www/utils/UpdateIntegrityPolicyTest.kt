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

    @Test
    fun `redirect resolution validates every hop and limits redirect count`() {
        val follow = UpdateIntegrityPolicy.resolveRedirect(
            "https://gitlab.com/api/v4/projects/1/releases/asset",
            "https://gitlab.com/group/project/-/releases/v1/downloads/app.apk",
            0
        )
        assertTrue(follow is UpdateIntegrityPolicy.RedirectDecision.Follow)
        assertEquals(
            "https://gitlab.com/group/project/-/releases/v1/downloads/app.apk",
            (follow as UpdateIntegrityPolicy.RedirectDecision.Follow).url
        )

        assertTrue(UpdateIntegrityPolicy.resolveRedirect(
            "https://gitlab.com/a", "https://evil.example/app.apk", 0
        ) is UpdateIntegrityPolicy.RedirectDecision.Reject)
        assertTrue(UpdateIntegrityPolicy.resolveRedirect(
            "https://gitlab.com/a", "http://gitlab.com/app.apk", 0
        ) is UpdateIntegrityPolicy.RedirectDecision.Reject)
        assertTrue(UpdateIntegrityPolicy.resolveRedirect(
            "https://gitlab.com/a", null, 0
        ) is UpdateIntegrityPolicy.RedirectDecision.Reject)
        assertTrue(UpdateIntegrityPolicy.resolveRedirect(
            "https://gitlab.com/a", "https://gitlab.com/b", UpdateIntegrityPolicy.MAX_REDIRECTS
        ) is UpdateIntegrityPolicy.RedirectDecision.Reject)
    }

    @Test
    fun `streaming chunk guard rejects oversized and overflowing reads`() {
        assertEquals(100L, UpdateIntegrityPolicy.addChunk(90L, 10, 100L))
        assertNull(UpdateIntegrityPolicy.addChunk(90L, 11, 100L))
        assertNull(UpdateIntegrityPolicy.addChunk(101L, 1, 100L))
        assertNull(UpdateIntegrityPolicy.addChunk(0L, -1, 100L))
        assertNull(UpdateIntegrityPolicy.addChunk(Long.MAX_VALUE, 1, 100L))
    }

    @Test
    fun `final download verifier catches truncation extra bytes and digest mismatch`() {
        assertNull(UpdateIntegrityPolicy.verifyDownloaded(100, 100, 100, sha, sha))
        assertNotNull(UpdateIntegrityPolicy.verifyDownloaded(0, 0, 100, "", sha))
        assertNotNull(UpdateIntegrityPolicy.verifyDownloaded(90, 100, 100, sha, sha))
        assertNotNull(UpdateIntegrityPolicy.verifyDownloaded(101, 0, 100, sha, sha))
        assertNotNull(UpdateIntegrityPolicy.verifyDownloaded(100, 100, 100, "b".repeat(64), sha))
    }
}
