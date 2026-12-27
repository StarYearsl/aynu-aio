package com.aynuaio.www.pickup

/** Pure identity-code format, expiry and redacted-log policy. */
object IdentityCodePolicy {
    // Prototype CodePolicy.cn accepted CS + 18 alphanumeric chars (20 total).
    // Strict CS10 therefore means the "CS10" prefix plus 16 more alphanumeric chars.
    private val TAOBAO_CS10 = Regex("^CS10[A-Za-z0-9]{16}$")
    private val SAFE_TOKEN = Regex("^[A-Z0-9_]{1,64}$")
    private const val MAX_DISPLAY_MS = 30 * 60 * 1000L

    /**
     * Route 2 is accepted only when the server returns the current CS10 format.
     * CS20 and other legacy formats are rejected explicitly instead of guessing.
     */
    fun isTaobaoCs10(code: String?): Boolean = code != null && TAOBAO_CS10.matches(code)

    /**
     * Mirrors IdentityCodeTest v1.2 CodePolicy.cnExpiry: seconds, milliseconds,
     * Unix seconds or Unix milliseconds, capped at 30 minutes from now.
     * Returns 0 for anything that cannot be trusted or is already expired.
     */
    fun taobaoExpiry(raw: Long, now: Long): Long {
        val expiresAt = when {
            raw in 1L..3600L -> now + raw * 1000L
            raw in 3601L..3_600_000L -> now + raw
            raw in 1_000_000_000L..9_999_999_999L -> raw * 1000L
            raw in 1_000_000_000_000L..9_999_999_999_999L -> raw
            else -> return 0L
        }
        if (expiresAt <= now) return 0L
        return minOf(expiresAt, now + MAX_DISPLAY_MS)
    }

    /** Whitelists the MTOP ret code before it is displayed or logged. */
    fun safeRet(raw: String?): String {
        if (raw.isNullOrEmpty()) return "UNKNOWN"
        val status = raw.substringBefore("::")
        return if (SAFE_TOKEN.matches(status)) status else "OTHER"
    }

    fun isSuccessRet(raw: String?): Boolean =
        raw != null && raw.substringBefore("::") == "SUCCESS"

    fun formatRemaining(remainingMs: Long): String {
        val totalSeconds = if (remainingMs <= 0L) 0L else (remainingMs + 999L) / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return "%02d:%02d".format(java.util.Locale.ROOT, minutes, seconds)
    }

    /**
     * Structured, redacted log line. Only whitelisted platform/stage/ret codes,
     * HTTP status, elapsed milliseconds and a boolean reach the log sink.
     */
    fun logLine(
        platform: String,
        stage: String,
        httpStatus: Int,
        ret: String?,
        elapsedMs: Long,
        sessionValid: Boolean
    ): String {
        val safePlatform = platform.takeIf { SAFE_TOKEN.matches(it) } ?: "OTHER"
        val safeStage = stage.takeIf { SAFE_TOKEN.matches(it) } ?: "OTHER"
        val safeRet = safeRet(ret)
        return "pickup platform=$safePlatform stage=$safeStage http=$httpStatus ret=$safeRet elapsed=${elapsedMs.coerceAtLeast(0)}ms session=$sessionValid"
    }
}
