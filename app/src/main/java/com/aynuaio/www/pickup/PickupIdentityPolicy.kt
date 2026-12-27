package com.aynuaio.www.pickup

/** Testable small policies for refresh throttling, expiry display and brightness restore. */
object PickupIdentityPolicy {
    const val MIN_REFRESH_INTERVAL_MS = 3_000L
    const val PDD_VISIBILITY_POLL_MS = 1_200L

    fun isDisplayable(stage: TaobaoStage, code: String?, expiresAt: Long, now: Long): Boolean =
        stage == TaobaoStage.READY && IdentityCodePolicy.isTaobaoCs10(code) && expiresAt > now

    fun isExpired(stage: TaobaoStage, expiresAt: Long, now: Long): Boolean =
        stage == TaobaoStage.READY && expiresAt <= now

    fun canStartRequest(active: Boolean, inFlight: Boolean, now: Long, lastAttemptAt: Long): Boolean =
        active && !inFlight && (lastAttemptAt <= 0L || now - lastAttemptAt >= MIN_REFRESH_INTERVAL_MS)

    /** Returns the brightness to apply to the window, or null to restore the system default. */
    fun brightnessForMagnified(magnified: Boolean, activeForeground: Boolean): Float? =
        if (magnified && activeForeground) 1f else null

    fun shouldUseTaobaoRoute2(): Boolean = true
}
