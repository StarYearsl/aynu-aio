package com.aynuaio.www.pickup

import org.junit.Assert.*
import org.junit.Test

class PickupIdentityPolicyTest {
    private val code = "CS101234567890ABCDEF"

    @Test fun onlyReadyUnexpiredStrictCs10IsDisplayable() {
        val now = 10_000L
        assertTrue(PickupIdentityPolicy.isDisplayable(TaobaoStage.READY, code, now + 1, now))
        assertFalse(PickupIdentityPolicy.isDisplayable(TaobaoStage.READY, code, now, now))
        assertFalse(PickupIdentityPolicy.isDisplayable(TaobaoStage.READY, "CS801234567890ABCDEF", now + 1000, now))
        assertFalse(PickupIdentityPolicy.isDisplayable(TaobaoStage.READY, "CS101234567890ABCD", now + 1000, now))
        assertFalse(PickupIdentityPolicy.isDisplayable(TaobaoStage.LOADING, code, now + 1000, now))
        assertFalse(PickupIdentityPolicy.isDisplayable(TaobaoStage.EXPIRED, code, now + 1000, now))
        assertFalse(PickupIdentityPolicy.isDisplayable(TaobaoStage.NETWORK_ERROR, null, 0, now))
    }

    @Test fun expiryIsDetectedExactlyAtBoundary() {
        assertTrue(PickupIdentityPolicy.isExpired(TaobaoStage.READY, 100, 100))
        assertTrue(PickupIdentityPolicy.isExpired(TaobaoStage.READY, 99, 100))
        assertFalse(PickupIdentityPolicy.isExpired(TaobaoStage.READY, 101, 100))
        assertFalse(PickupIdentityPolicy.isExpired(TaobaoStage.LOADING, 0, 100))
    }

    @Test fun refreshIsSingleFlightForegroundAndRateLimited() {
        assertFalse(PickupIdentityPolicy.canStartRequest(active = false, inFlight = false, now = 10_000, lastAttemptAt = 0))
        assertFalse(PickupIdentityPolicy.canStartRequest(active = true, inFlight = true, now = 10_000, lastAttemptAt = 0))
        assertTrue(PickupIdentityPolicy.canStartRequest(active = true, inFlight = false, now = 10_000, lastAttemptAt = 0))
        assertFalse(PickupIdentityPolicy.canStartRequest(active = true, inFlight = false, now = 12_999, lastAttemptAt = 10_000))
        assertTrue(PickupIdentityPolicy.canStartRequest(active = true, inFlight = false, now = 13_000, lastAttemptAt = 10_000))
    }

    @Test fun brightnessOnlyBoostedWhileMagnifiedAndForeground() {
        assertEquals(1f, PickupIdentityPolicy.brightnessForMagnified(true, true))
        assertNull(PickupIdentityPolicy.brightnessForMagnified(true, false))
        assertNull(PickupIdentityPolicy.brightnessForMagnified(false, true))
        assertNull(PickupIdentityPolicy.brightnessForMagnified(false, false))
    }

    @Test fun platformDefaultsToPddAndParsesRememberedChoice() {
        assertEquals(PickupPlatform.PDD, PickupPlatform.fromKey(null))
        assertEquals(PickupPlatform.PDD, PickupPlatform.fromKey("bogus"))
        assertEquals(PickupPlatform.PDD, PickupPlatform.fromKey("pdd"))
        assertEquals(PickupPlatform.TAOBAO, PickupPlatform.fromKey("taobao"))
        assertEquals(listOf("pdd", "taobao"), PickupPlatform.entries.map { it.key })
    }
}
