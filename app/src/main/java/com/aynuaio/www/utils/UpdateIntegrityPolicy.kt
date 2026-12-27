package com.aynuaio.www.utils

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

/** Validation policy for self-update downloads. */
object UpdateIntegrityPolicy {
    const val MAX_APK_BYTES = 200L * 1024 * 1024
    private val SHA256 = Regex("[a-f0-9]{64}")

    fun isTrustedUrl(raw: String): Boolean {
        val url = raw.toHttpUrlOrNull() ?: return false
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) return false
        if (url.port != 443) return false
        val host = url.host.lowercase(Locale.ROOT)
        return host == "gitlab.com" || host.endsWith(".gitlab.com")
    }

    fun normalizeSha256(raw: String?): String? {
        val value = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
        return value.removePrefix("sha256:").takeIf { SHA256.matches(it) }
    }

    fun isValidSize(size: Long): Boolean = size in 1..MAX_APK_BYTES

    fun validationError(url: String, size: Long, sha256: String?): String? = when {
        !isTrustedUrl(url) -> "更新包下载地址不受信任，已阻止下载"
        !isValidSize(size) -> "更新包大小信息无效，已阻止下载"
        normalizeSha256(sha256) == null -> "更新包缺少有效的 SHA-256 摘要，已阻止下载"
        else -> null
    }
}
