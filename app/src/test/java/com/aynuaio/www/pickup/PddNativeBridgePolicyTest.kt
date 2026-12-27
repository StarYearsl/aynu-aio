package com.aynuaio.www.pickup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PddNativeBridgePolicyTest {
    private val loginUrl = "https://m.pinduoduo.net/login.html"
    private val identityUrl = "https://m.pinduoduo.net/mdkd/package?tab=ID_CODE"
    private val nonce = "test-nonce-123"

    @Test
    fun `accepts wrapped main-frame bridge messages with matching nonce`() {
        val raw = PddNativeBridgePolicy.wrap(nonce, PddNativeBridgePolicy.PREFIX_MODAL + "open")
        val parsed = PddNativeBridgePolicy.parse(
            raw = raw,
            expectedNonce = nonce,
            currentUrl = loginUrl,
            sourceOrigin = "https://m.pinduoduo.net",
            isMainFrame = true
        )
        assertEquals(PddNativeBridgePolicy.Event.LOGIN_MODAL_OPEN, parsed?.event)
    }

    @Test
    fun `rejects missing origin, missing or wrong nonce and unwrapped legacy console messages`() {
        val body = PddNativeBridgePolicy.PREFIX_QR + "A".repeat(100)
        assertNull(PddNativeBridgePolicy.parse(body, nonce, loginUrl, "https://m.pinduoduo.net"))
        assertNull(PddNativeBridgePolicy.parse(PddNativeBridgePolicy.wrap("wrong", body), nonce, loginUrl, "https://m.pinduoduo.net"))
        assertNull(PddNativeBridgePolicy.parse(PddNativeBridgePolicy.wrap("", body), nonce, loginUrl, "https://m.pinduoduo.net"))
        assertNull(PddNativeBridgePolicy.parse(PddNativeBridgePolicy.wrap(nonce, body), nonce, loginUrl, null))
        assertNull(PddNativeBridgePolicy.parse(PddNativeBridgePolicy.wrap(nonce, body), nonce, loginUrl, ""))
    }

    @Test
    fun `rejects subframes, foreign origins, foreign source documents and wrong pages`() {
        val qr = PddNativeBridgePolicy.wrap(nonce, PddNativeBridgePolicy.PREFIX_QR + "A".repeat(100))
        assertNull(PddNativeBridgePolicy.parse(qr, nonce, loginUrl, "https://m.pinduoduo.net", isMainFrame = false))
        assertNull(PddNativeBridgePolicy.parse(qr, nonce, loginUrl, "https://evil.example"))
        assertNull(PddNativeBridgePolicy.parse(qr, nonce, loginUrl, "https://m.pinduoduo.net", sourceId = "https://evil.example/frame.html"))
        assertNull(PddNativeBridgePolicy.parse(qr, nonce, identityUrl, "https://m.pinduoduo.net"))
        val settled = PddNativeBridgePolicy.wrap(nonce, PddNativeBridgePolicy.PREFIX_AUTH_SETTLED)
        assertNull(PddNativeBridgePolicy.parse(settled, nonce, identityUrl, "https://m.pinduoduo.net"))
    }

    @Test
    fun `accepts identity-page events only on the identity page`() {
        val signedIn = PddNativeBridgePolicy.wrap(nonce, PddNativeBridgePolicy.AUTH_SIGNED_IN)
        assertEquals(
            PddNativeBridgePolicy.Event.SIGNED_IN,
            PddNativeBridgePolicy.parse(signedIn, nonce, identityUrl, "https://m.pinduoduo.net")?.event
        )
        assertNull(PddNativeBridgePolicy.parse(signedIn, nonce, loginUrl, "https://m.pinduoduo.net"))
        val layout = PddNativeBridgePolicy.wrap(nonce, PddNativeBridgePolicy.PREFIX_LAYOUT + "cards")
        assertEquals("cards", PddNativeBridgePolicy.parse(layout, nonce, identityUrl, "https://m.pinduoduo.net")?.payload)
    }

    @Test
    fun `qr payload length is bounded`() {
        val tooSmall = PddNativeBridgePolicy.wrap(nonce, PddNativeBridgePolicy.PREFIX_QR + "A".repeat(10))
        val tooLarge = PddNativeBridgePolicy.wrap(nonce, PddNativeBridgePolicy.PREFIX_QR + "A".repeat(512_100))
        val ok = PddNativeBridgePolicy.wrap(nonce, PddNativeBridgePolicy.PREFIX_QR + "A".repeat(100))
        assertNull(PddNativeBridgePolicy.parse(tooSmall, nonce, loginUrl, "https://m.pinduoduo.net"))
        assertNull(PddNativeBridgePolicy.parse(tooLarge, nonce, loginUrl, "https://m.pinduoduo.net"))
        assertEquals(PddNativeBridgePolicy.Event.QR_PAYLOAD, PddNativeBridgePolicy.parse(ok, nonce, loginUrl, "https://m.pinduoduo.net")?.event)
    }

    @Test
    fun `qr handoff requires both secure bridge and explicit native confirmation`() {
        assertTrue(PddNativeBridgePolicy.canDeliverQrPayload(true, true))
        assertFalse(PddNativeBridgePolicy.canDeliverQrPayload(false, true))
        assertFalse(PddNativeBridgePolicy.canDeliverQrPayload(true, false))
        assertFalse(PddNativeBridgePolicy.canDeliverQrPayload(false, false))
    }
}
