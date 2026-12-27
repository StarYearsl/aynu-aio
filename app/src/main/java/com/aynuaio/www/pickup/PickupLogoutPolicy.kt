package com.aynuaio.www.pickup

/** Pure state transitions for full-app pickup logout cleanup gating. */
object PickupLogoutPolicy {
    enum class Stage { DONE, FALLBACK_CLEAR_ALL, BLOCKED }

    fun afterSiteClear(siteOk: Boolean): Stage =
        if (siteOk) Stage.DONE else Stage.FALLBACK_CLEAR_ALL

    fun afterClearAll(allOk: Boolean): Stage =
        if (allOk) Stage.DONE else Stage.BLOCKED

    fun blocksPickupAccess(cleanupPending: Boolean, cleanupFailed: Boolean): Boolean =
        cleanupPending || cleanupFailed

    /** App logout may complete only after the restart gate is persisted or cleanup is confirmed. */
    fun canCompleteAppLogout(gatePersisted: Boolean, pickupSessionCleared: Boolean): Boolean =
        gatePersisted || pickupSessionCleared
}
