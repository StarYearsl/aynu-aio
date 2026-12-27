package com.aynuaio.www.pickup

import java.security.MessageDigest

/**
 * Native bridge protocol for the Pinduoduo official login/identity WebView.
 *
 * Page scripts must emit messages wrapped with a per-WebView random nonce and send them
 * either through the origin-restricted WebMessageListener (main frame only) or, on older
 * System WebViews, through console.info with a sourceId on the official host.
 */
object PddNativeBridgePolicy {
    const val BRIDGE_NAME = "AynuNativeBridge"
    const val ALLOWED_ORIGIN = "https://m.pinduoduo.net"
    const val MESSAGE_PREFIX = "__AYNU_PDD_BRIDGE__:"
    const val TOKEN_PLACEHOLDER = "__AYNU_PDD_TOKEN__"

    const val PREFIX_QR = "__AYNU_PDD_QR__:"
    const val PREFIX_MODAL = "__AYNU_PDD_LOGIN_MODAL__:"
    const val PREFIX_LAYOUT = "__HANDYCODE_PDD_LAYOUT__:"
    const val AUTH_SIGNED_IN = "__HANDYCODE_PDD_AUTH__:signed-in"
    const val PREFIX_QR_CONFIRMED = "__AYNU_PDD_QR_CONFIRMED__:1"
    const val PREFIX_AUTH_SETTLED = "__AYNU_PDD_AUTH_SETTLED__:1"
    const val PREFIX_QR_ENTRY = "__AYNU_PDD_QR_ENTRY__:1"

    private const val MIN_QR_BASE64 = 64
    private const val MAX_QR_BASE64 = 512_000

    enum class Event {
        QR_ENTRY, QR_PAYLOAD, LOGIN_MODAL_OPEN, LOGIN_MODAL_CLOSED,
        QR_CONFIRMED, AUTH_SETTLED, SIGNED_IN, LAYOUT
    }

    data class Message(val event: Event, val payload: String = "")

    fun wrap(nonce: String, message: String): String = MESSAGE_PREFIX + nonce + ":" + message

    /** Only the modern origin-restricted main-frame listener plus explicit native confirmation may hand off a QR. */
    fun canDeliverQrPayload(secureBridgeAvailable: Boolean, userConfirmed: Boolean): Boolean =
        secureBridgeAvailable && userConfirmed

    fun parse(
        raw: String?,
        expectedNonce: String,
        currentUrl: String?,
        sourceOrigin: String?,
        isMainFrame: Boolean = true,
        sourceId: String? = null
    ): Message? {
        if (raw == null || currentUrl == null || expectedNonce.isEmpty() || !isMainFrame) return null
        // 旧 console 路径没有可靠来源证明：必须由 WebMessageListener 提供官方 origin。
        if (sourceOrigin == null || !originMatches(sourceOrigin)) return null
        if (!sourceId.isNullOrBlank() && !IdentityUrlPolicy.isPddHost(sourceId)) return null
        if (!raw.startsWith(MESSAGE_PREFIX)) return null
        val rest = raw.substring(MESSAGE_PREFIX.length)
        val sep = rest.indexOf(':')
        if (sep <= 0) return null
        val token = rest.substring(0, sep)
        if (!MessageDigest.isEqual(token.toByteArray(Charsets.UTF_8), expectedNonce.toByteArray(Charsets.UTF_8))) {
            return null
        }
        return parseBody(rest.substring(sep + 1), currentUrl)
    }

    private fun originMatches(origin: String): Boolean =
        origin.trim().trimEnd('/').equals(ALLOWED_ORIGIN, ignoreCase = true)

    private fun parseBody(body: String, currentUrl: String): Message? = when {
        body == PREFIX_QR_ENTRY -> {
            if (IdentityUrlPolicy.isPddLoginUrl(currentUrl)) Message(Event.QR_ENTRY) else null
        }
        body.startsWith(PREFIX_QR) -> {
            val payload = body.substring(PREFIX_QR.length)
            if (!IdentityUrlPolicy.isPddLoginUrl(currentUrl)) null
            else if (payload.length in MIN_QR_BASE64 until MAX_QR_BASE64) Message(Event.QR_PAYLOAD, payload)
            else null
        }
        body.startsWith(PREFIX_MODAL) -> {
            if (!IdentityUrlPolicy.isPddLoginUrl(currentUrl)) null
            else when (body.substring(PREFIX_MODAL.length)) {
                "open" -> Message(Event.LOGIN_MODAL_OPEN)
                "closed" -> Message(Event.LOGIN_MODAL_CLOSED)
                else -> null
            }
        }
        body == PREFIX_QR_CONFIRMED -> {
            if (IdentityUrlPolicy.isPddLoginUrl(currentUrl)) Message(Event.QR_CONFIRMED) else null
        }
        body == PREFIX_AUTH_SETTLED -> {
            if (IdentityUrlPolicy.isPddLoginUrl(currentUrl) || IdentityUrlPolicy.isPddVerificationUrl(currentUrl)) {
                Message(Event.AUTH_SETTLED)
            } else null
        }
        body == AUTH_SIGNED_IN -> {
            if (IdentityUrlPolicy.isPddIdentityUrl(currentUrl)) Message(Event.SIGNED_IN) else null
        }
        body.startsWith(PREFIX_LAYOUT) -> {
            if (IdentityUrlPolicy.isPddIdentityUrl(currentUrl)) {
                Message(Event.LAYOUT, body.substring(PREFIX_LAYOUT.length))
            } else null
        }
        else -> null
    }
}
