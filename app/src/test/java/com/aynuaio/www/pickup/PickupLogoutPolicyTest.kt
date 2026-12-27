package com.aynuaio.www.pickup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PickupLogoutPolicyTest {
    @Test
    fun `successful per-site clear finishes cleanup`() {
        assertEquals(PickupLogoutPolicy.Stage.DONE, PickupLogoutPolicy.afterSiteClear(true))
        assertEquals(PickupLogoutPolicy.Stage.DONE, PickupLogoutPolicy.afterClearAll(true))
    }

    @Test
    fun `unsupported or failed site clear falls back to full clear`() {
        assertEquals(PickupLogoutPolicy.Stage.FALLBACK_CLEAR_ALL, PickupLogoutPolicy.afterSiteClear(false))
    }

    @Test
    fun `failed full clear stays blocked for retry`() {
        assertEquals(PickupLogoutPolicy.Stage.BLOCKED, PickupLogoutPolicy.afterClearAll(false))
        assertTrue(PickupLogoutPolicy.blocksPickupAccess(cleanupPending = true, cleanupFailed = false))
        assertTrue(PickupLogoutPolicy.blocksPickupAccess(cleanupPending = true, cleanupFailed = true))
        assertTrue(PickupLogoutPolicy.blocksPickupAccess(cleanupPending = false, cleanupFailed = true))
        assertFalse(PickupLogoutPolicy.blocksPickupAccess(cleanupPending = false, cleanupFailed = false))
    }

    @Test
    fun `app logout requires persisted gate or confirmed session clear`() {
        assertTrue(PickupLogoutPolicy.canCompleteAppLogout(gatePersisted = true, pickupSessionCleared = false))
        assertTrue(PickupLogoutPolicy.canCompleteAppLogout(gatePersisted = false, pickupSessionCleared = true))
        assertFalse(PickupLogoutPolicy.canCompleteAppLogout(gatePersisted = false, pickupSessionCleared = false))
    }
}
