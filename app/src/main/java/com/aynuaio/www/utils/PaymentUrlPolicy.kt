package com.aynuaio.www.utils

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

/** Strict allowlist for payment targets the client is allowed to open. */
object PaymentUrlPolicy {
    const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"
    const val ALIPAY_F2F_APP_ID = "20000067"

    enum class TargetKind { HTTPS, ALIPAYS, ALIPAY_INTENT_HTTPS }

    data class TrustedTarget(
        val rawUrl: String,
        val displayHost: String,
        val kind: TargetKind
    )

    private val TRUSTED_PAY_HOSTS = listOf(
        "alipay.com",
        "alipaydev.com",
        "ujing.online",
        "ujing.com.cn"
    )
    private val ALIPAYS_ALLOWED_PARAMS = setOf("appid", "url")

    private fun clean(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 8192) return null
        if (trimmed.any { it.isISOControl() || it.isWhitespace() }) return null
        return trimmed
    }

    fun resolveTrustedTarget(raw: String): TrustedTarget? {
        val trimmed = clean(raw) ?: return null
        if (trimmed.startsWith("intent://", ignoreCase = true)) return resolveIntent(trimmed)
        if (trimmed.startsWith("alipays://", ignoreCase = true)) {
            val canonical = canonicalAlipays(trimmed) ?: return null
            return TrustedTarget(canonical, alipaysDisplayHost(canonical), TargetKind.ALIPAYS)
        }
        if (isTrustedHttpsPayUrl(trimmed)) {
            val host = httpsHost(trimmed) ?: return null
            return TrustedTarget(trimmed, host, TargetKind.HTTPS)
        }
        return null
    }

    fun isTrustedHttpsPayUrl(raw: String): Boolean {
        val trimmed = clean(raw) ?: return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        return isTrustedHttpsUri(uri)
    }

    private fun isTrustedHttpsUri(uri: URI): Boolean {
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.rawUserInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        return TRUSTED_PAY_HOSTS.any { allowed -> host == allowed || host.endsWith(".$allowed") }
    }

    fun isTrustedAlipaysUri(raw: String): Boolean {
        val trimmed = clean(raw) ?: return false
        return canonicalAlipays(trimmed) != null
    }

    private fun canonicalAlipays(trimmed: String): String? {
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (!uri.scheme.equals("alipays", ignoreCase = true)) return null
        if (uri.rawUserInfo != null) return null
        if (uri.port != -1) return null
        if (!uri.host.equals("platformapi", ignoreCase = true)) return null
        if (uri.path != "/startapp") return null
        val params = parseStrictQuery(uri.rawQuery) ?: return null
        if (params.keys != ALIPAYS_ALLOWED_PARAMS) return null
        if (params["appid"] != ALIPAY_F2F_APP_ID) return null
        val nestedUrl = params["url"] ?: return null
        if (!isTrustedHttpsPayUrl(nestedUrl)) return null
        val encoded = URLEncoder.encode(nestedUrl, "UTF-8").replace("+", "%20")
        return "alipays://platformapi/startapp?appId=$ALIPAY_F2F_APP_ID&url=$encoded"
    }

    fun isTrustedAlipayIntentUri(raw: String): Boolean = resolveIntent(raw.trim()) != null

    private fun resolveIntent(trimmed: String): TrustedTarget? {
        if (!trimmed.startsWith("intent://", ignoreCase = true)) return null
        if (trimmed.length > 8192 || trimmed.any { it.isISOControl() || it.isWhitespace() }) return null
        val markerIdx = trimmed.indexOf("#Intent;")
        if (markerIdx < 0) return null
        val endMarker = ";end"
        val endIdx = trimmed.indexOf(endMarker, markerIdx)
        if (endIdx < 0) return null
        // Reject trailing data after the intent fragment so no ambiguity can reach Intent.parseUri.
        if (endIdx + endMarker.length != trimmed.length) return null
        val data = trimmed.substring("intent://".length, markerIdx)
        if (data.isEmpty() || data.any { it.isISOControl() || it.isWhitespace() } || '#' in data) return null
        val fragment = trimmed.substring(markerIdx + "#Intent;".length, endIdx)
        val tokens = fragment.split(';').filter { it.isNotEmpty() }

        var pkg: String? = null
        var scheme: String? = null
        for (token in tokens) {
            when {
                token.equals("SEL", ignoreCase = true) -> return null
                token.startsWith("package=", ignoreCase = true) -> {
                    if (pkg != null) return null
                    pkg = token.substringAfter('=').trim()
                }
                token.startsWith("scheme=", ignoreCase = true) -> {
                    if (scheme != null) return null
                    scheme = token.substringAfter('=').trim().lowercase(Locale.ROOT)
                }
                token.startsWith("action=", ignoreCase = true) -> {
                    if (token.substringAfter('=').trim() != "android.intent.action.VIEW") return null
                }
                // Any component, selector, launch flag, extra or unsupported token is rejected.
                else -> return null
            }
        }

        if (pkg != null && pkg != ALIPAY_PACKAGE) return null
        return when (scheme) {
            "https" -> {
                if (pkg == null) return null
                val target = "https://$data"
                val host = httpsHost(target) ?: return null
                if (!isTrustedHttpsPayUrl(target)) return null
                TrustedTarget(target, host, TargetKind.ALIPAY_INTENT_HTTPS)
            }
            "alipays" -> {
                val canonical = canonicalAlipays("alipays://$data") ?: return null
                TrustedTarget(canonical, alipaysDisplayHost(canonical), TargetKind.ALIPAYS)
            }
            else -> null
        }
    }

    fun isTrustedPaymentUrl(raw: String): Boolean = resolveTrustedTarget(raw) != null

    fun displayHost(raw: String): String = resolveTrustedTarget(raw)?.displayHost ?: "未知目标"

    private fun httpsHost(raw: String): String? =
        runCatching { URI(raw).host }.getOrNull()?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() }

    private fun alipaysDisplayHost(canonical: String): String {
        val uri = runCatching { URI(canonical) }.getOrNull() ?: return "未知目标"
        val nested = parseStrictQuery(uri.rawQuery)?.get("url") ?: return "未知目标"
        return httpsHost(nested) ?: "未知目标"
    }

    private fun parseStrictQuery(rawQuery: String?): Map<String, String>? {
        if (rawQuery.isNullOrEmpty()) return null
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) return null
            val idx = pair.indexOf('=')
            if (idx <= 0 || idx == pair.length - 1) return null
            val rawKey = pair.substring(0, idx)
            val rawValue = pair.substring(idx + 1)
            val key = runCatching { URLDecoder.decode(rawKey, "UTF-8") }.getOrNull() ?: return null
            val value = runCatching { URLDecoder.decode(rawValue, "UTF-8") }.getOrNull() ?: return null
            val normalizedKey = key.lowercase(Locale.ROOT)
            if (normalizedKey.isEmpty() || result.containsKey(normalizedKey)) return null
            result[normalizedKey] = value
        }
        return result
    }
}
