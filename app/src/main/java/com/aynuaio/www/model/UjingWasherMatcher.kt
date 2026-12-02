package com.aynuaio.www.model

/**
 * 洗衣机设备与订单的匹配规则（纯函数）：
 * 1. 当双方均存在非空 deviceId 时，仅按 deviceId 严格匹配，不等直接返回 false（杜绝跨楼栋同机号串台）；
 * 2. 仅当任一方缺少 deviceId 时，降级为 storeName + deviceNo 联合精确匹配。
 */
object UjingWasherMatcher {

    fun matches(
        deviceIdA: String?,
        storeNameA: String?,
        deviceNoA: String?,
        deviceIdB: String?,
        storeNameB: String?,
        deviceNoB: String?
    ): Boolean {
        val idA = deviceIdA?.trim().orEmpty()
        val idB = deviceIdB?.trim().orEmpty()
        if (idA.isNotEmpty() && idB.isNotEmpty()) {
            return idA == idB
        }
        val storeA = storeNameA?.trim().orEmpty()
        val storeB = storeNameB?.trim().orEmpty()
        val noA = deviceNoA?.trim().orEmpty()
        val noB = deviceNoB?.trim().orEmpty()
        return storeA.isNotEmpty() && storeB.isNotEmpty() &&
            noA.isNotEmpty() && noB.isNotEmpty() &&
            storeA == storeB && noA == noB
    }
}

fun List<UjingOrderBrief>.matchWasher(
    deviceId: String?,
    storeName: String?,
    deviceNo: String?
): UjingOrderBrief? = firstOrNull { order ->
    UjingWasherMatcher.matches(
        deviceIdA = deviceId,
        storeNameA = storeName,
        deviceNoA = deviceNo,
        deviceIdB = order.deviceId,
        storeNameB = order.storeName,
        deviceNoB = order.deviceNo
    )
}

fun SavedWasher.matchesOrder(order: UjingOrderBrief): Boolean =
    UjingWasherMatcher.matches(
        deviceIdA = deviceId,
        storeNameA = storeName,
        deviceNoA = deviceNo,
        deviceIdB = order.deviceId,
        storeNameB = order.storeName,
        deviceNoB = order.deviceNo
    )
