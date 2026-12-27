package com.aynuaio.www.utils

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

/** Validation policy for self-update downloads. */
object UpdateIntegrityPolicy {
    const val MAX_APK_BYTES = 200L * 1024 * 1024
    const val MAX_REDIRECTS = 5
    private val SHA256 = Regex("[a-f0-9]{64}")

    sealed interface RedirectDecision {
        data class Follow(val url: String) : RedirectDecision
        data class Reject(val reason: String) : RedirectDecision
    }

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

    /** Validate every redirect hop before issuing the next request. */
    fun resolveRedirect(currentUrl: String, location: String?, redirectsSoFar: Int): RedirectDecision {
        if (redirectsSoFar >= MAX_REDIRECTS) return RedirectDecision.Reject("更新包重定向次数过多，已阻止下载")
        if (location.isNullOrBlank()) return RedirectDecision.Reject("更新包重定向缺少地址")
        val current = currentUrl.toHttpUrlOrNull() ?: return RedirectDecision.Reject("更新包地址无效")
        val resolved = current.resolve(location)?.toString()
            ?: return RedirectDecision.Reject("更新包重定向地址无效")
        if (!isTrustedUrl(resolved)) return RedirectDecision.Reject("更新包重定向到不受信任地址")
        return RedirectDecision.Follow(resolved)
    }

    /** Returns the new byte count, or null when a chunk would exceed the declared maximum. */
    fun addChunk(done: Long, count: Int, limit: Long): Long? {
        if (count < 0 || done < 0 || done > limit) return null
        if (count.toLong() > limit - done) return null
        return done + count
    }

    /** Validates final download size and digest; null means valid. */
    fun verifyDownloaded(
        actualSize: Long,
        declaredLength: Long,
        expectedSize: Long,
        actualSha256: String,
        expectedSha256: String
    ): String? = when {
        actualSize <= 0 -> "更新包下载不完整，请重新下载"
        declaredLength > 0 && actualSize != declaredLength ->
            "更新包下载不完整（$actualSize/$declaredLength 字节），请重新下载"
        actualSize != expectedSize ->
            "更新包下载不完整（$actualSize/$expectedSize 字节），请重新下载"
        normalizeSha256(actualSha256) != normalizeSha256(expectedSha256) ->
            "更新包 SHA-256 校验失败，已阻止安装"
        else -> null
    }
}
