package com.aynuaio.www.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UjingWasherMatcherTest {

    private fun order(
        orderId: Long,
        deviceId: String?,
        storeName: String?,
        deviceNo: String?
    ) = UjingOrderBrief(
        orderId = orderId,
        deviceId = deviceId,
        deviceNo = deviceNo,
        deviceTypeId = 2,
        deviceTypeName = "滚筒洗衣机",
        storeName = storeName,
        status = 40,
        statusRemark = "运行中",
        remainTime = 600,
        workTime = 35,
        isPauseStatus = false
    )

    @Test
    fun `different deviceId never matches even with identical deviceNo and storeName`() {
        val orders = listOf(
            order(1001L, deviceId = "dev-east-1-01", storeName = "东区1号楼", deviceNo = "01")
        )
        // 另一栋楼的 #01（甚至同楼层不同 deviceId）都不能误命中
        assertNull(orders.matchWasher(deviceId = "dev-east-2-01", storeName = "东区2号楼", deviceNo = "01"))
        assertNull(orders.matchWasher(deviceId = "dev-east-1-99", storeName = "东区1号楼", deviceNo = "01"))
        assertEquals(1001L, orders.matchWasher(deviceId = "dev-east-1-01", storeName = "东区1号楼", deviceNo = "01")?.orderId)
    }

    @Test
    fun `missing deviceId falls back to storeName plus deviceNo and isolates buildings`() {
        val orders = listOf(
            order(2001L, deviceId = null, storeName = "东区1号楼", deviceNo = "01")
        )
        assertEquals(2001L, orders.matchWasher(deviceId = "dev-any", storeName = "东区1号楼", deviceNo = "01")?.orderId)
        assertNull(orders.matchWasher(deviceId = "dev-any", storeName = "东区2号楼", deviceNo = "01"))
        assertNull(orders.matchWasher(deviceId = null, storeName = null, deviceNo = "01"))
    }

    @Test
    fun `saved washer matchesOrder follows strict deviceId isolation`() {
        val building1 = SavedWasher(
            id = "w1",
            name = "东区1号楼 #01",
            qrCode = "https://q.ujing.com.cn/ucqrc/index.html?cd=1",
            deviceId = "dev-b1-01",
            deviceNo = "01",
            storeName = "东区1号楼"
        )
        val building2 = building1.copy(
            id = "w2",
            name = "东区2号楼 #01",
            deviceId = "dev-b2-01",
            storeName = "东区2号楼"
        )
        val ord = order(3001L, deviceId = "dev-b1-01", storeName = "东区1号楼", deviceNo = "01")

        assertTrue(building1.matchesOrder(ord))
        assertFalse(building2.matchesOrder(ord))
    }
}
