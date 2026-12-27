package com.aynuaio.www.utils

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** Strict allowlist for payment targets the client is allowed to open. */
object PaymentUrlPolicy {
    const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"
    const val ALIPAY_F2F_APP_ID = "20000067"

    private val TRUSTED_PAY_HOSTS = listOf(
        "alipay.com",
        "alipaydev.com",
        "ujing.online",
        "ujing.com.cn"
    )

    private fun clean(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 8192) return null
        if (trimmed.any { it.isISOControl() || it.isWhitespace() }) return null
        return trimmed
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
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        return isTrustedAlipaysUri(uri)
    }

    private fun isTrustedAlipaysUri(uri: URI): Boolean {
        if (!uri.scheme.equals("alipays", ignoreCase = true)) return false
        if (uri.rawUserInfo != null) return false
        if (uri.port != -1) return false
        if (!uri.host.equals("platformapi", ignoreCase = true)) return false
        if (uri.path != "/startapp") return false
        val params = parseQuery(uri.rawQuery) ?: return false
        if (params["appid"] != ALIPAY_F2F_APP_ID) return false
        for ((key, value) in params) {
            if (key.equals("url", ignoreCase = true) && !isTrustedHttpsPayUrl(value)) return false
        }
        return true
    }

    fun isTrustedAlipayIntentUri(raw: String): Boolean {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("intent://", ignoreCase = true)) return false
        if (trimmed.length > 8192 || trimmed.any { it.isISOControl() || it.isWhitespace() }) return false
        val markerIdx = trimmed.indexOf("#Intent;")
        val endIdx = if (markerIdx >= 0) trimmed.indexOf(";end", markerIdx) else -1
        if (markerIdx < 0 || endIdx < 0) return false
        val data = trimmed.substring("intent://".length, markerIdx)
        if (data.isEmpty() || data.any { it.isISOControl() || it.isWhitespace() }) return false
        val fragment = trimmed.substring(markerIdx + "#Intent;".length, endIdx)
        val tokens = fragment.split(';').filter { it.isNotEmpty() }

        var pkg: String? = null
        var scheme: String? = null
        for (token in tokens) {
            when {
                token.equals("SEL", ignoreCase = true) -> return false
                token.startsWith("package=", ignoreCase = true) -> {
                    pkg = token.substringAfter('=').trim()
                }
                token.startsWith("scheme=", ignoreCase = true) -> {
                    scheme = token.substringAfter('=').trim().lowercase(Locale.ROOT)
                }
                token.startsWith("component=", ignoreCase = true) -> return false
                token.startsWith("action=", ignoreCase = true) -> {
                    if (token.substringAfter('=').trim() != "android.intent.action.VIEW") return false
                }
                token.startsWith("launchFlags=", ignoreCase = true) -> return false
            }
        }

        if (!pkg.isNullOrEmpty() && pkg != ALIPAY_PACKAGE) return false
        return when (scheme) {
            "https" -> {
                if (pkg.isNullOrEmpty()) return false
                isTrustedHttpsPayUrl("https://$data")
            }
            "alipays" -> {
                val target = "alipays://$data"
                isTrustedAlipaysUri(target)
            }
            "http", null -> false
            else -> false
        }
    }

    fun isTrustedPaymentUrl(raw: String): Boolean =
        isTrustedHttpsPayUrl(raw) || isTrustedAlipaysUri(raw) || isTrustedAlipayIntentUri(raw)

    fun displayHost(raw: String): String {
        val trimmed = raw.trim()
        runCatching { URI(trimmed) }.getOrNull()?.let { uri ->
            if (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) {
                uri.host?.takeIf { it.isNotBlank() }?.let { return it.lowercase(Locale.ROOT) }
            }
            if (uri.scheme.equals("alipays", true)) {
                val nested = parseQuery(uri.rawQuery)?.entries
                    ?.firstOrNull { it.key.equals("url", true) }?.value
                    ?.let { runCatching { URI(it).host }.getOrNull() }
                if (!nested.isNullOrBlank()) return nested.lowercase(Locale.ROOT)
                return "支付宝"
            }
            if (uri.scheme.equals("intent", true)) {
                val text = trimmed
                val marker = text.indexOf("#Intent;")
                val end = if (marker >= 0) text.indexOf(";end", marker) else -1
                if (marker > 0 && end > marker) {
                    val data = text.substring("intent://".length, marker)
                    val scheme = Regex("(?i)(?:^|;)scheme=([^;]+)").find(text.substring(marker))?.groupValues?.get(1)
                        ?.trim()?.lowercase(Locale.ROOT)
                    val target = if (scheme == "https") "https://$data" else "$scheme://$data"
                    runCatching { URI(target).host }.getOrNull()?.takeIf { it.isNotBlank() }
                        ?.let { return it.lowercase(Locale.ROOT) }
                    if (scheme == "alipays") return "支付宝"
                }
            }
        }
        return "未知目标"
    }

    private fun parseQuery(rawQuery: String?): Map<String, String>? {
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val rawKey = if (idx >= 0) pair.substring(0, idx) else pair
            val rawValue = if (idx >= 0) pair.substring(idx + 1) else ""
            val key = runCatching { URLDecoder.decode(rawKey, "UTF-8") }.getOrNull() ?: return null
            val value = runCatching { URLDecoder.decode(rawValue, "UTF-8") }.getOrNull() ?: return null
            result[key.lowercase(Locale.ROOT)] = value
        }
        return result
    }
}
