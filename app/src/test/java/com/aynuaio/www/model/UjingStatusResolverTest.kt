package com.aynuaio.www.model

import com.aynuaio.www.api.UjingApi
import com.aynuaio.www.api.UjingApiException
import com.aynuaio.www.data.UjingRepository
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UjingStatusResolverTest {

    @Test
    fun `scan free device resolves to FREE`() {
        val raw = JsonParser.parseString(
            """
            {
              "deviceId": "dev-1",
              "deviceTypeId": 2,
              "deviceTypeName": "滚筒洗衣机",
              "deviceNo": "12",
              "storeName": "西区1号楼",
              "createOrderEnabled": 1,
              "orderId": 0
            }
            """.trimIndent()
        ).asJsonObject

        val scan = UjingScanInfo.from(raw)
        val live = UjingStatusResolver.resolve(scan, null, null, null, now = 10_000L)

        assertEquals(LaundryUiStatus.FREE, live.status)
        assertEquals("空闲可用", live.label)
        assertNull(live.endAt)
    }

    @Test
    fun `own running order provides authoritative countdown`() {
        val scan = UjingScanInfo(
            deviceId = "dev-1",
            macAddress = null,
            deviceTypeId = 2,
            deviceTypeName = "滚筒洗衣机",
            storeId = "s1",
            storeName = "东区2舍",
            deviceNo = "3",
            online = 1,
            createOrderEnabled = false,
            reason = "设备使用中",
            status = 40,
            orderId = 999L
        )
        val ownOrder = UjingOrderBrief(
            orderId = 999L,
            deviceId = "dev-1",
            deviceNo = "3",
            deviceTypeId = 2,
            deviceTypeName = "滚筒洗衣机",
            storeName = "东区2舍",
            status = 40,
            statusRemark = "运行中",
            remainTime = 900,
            workTime = 35,
            isPauseStatus = false,
            fetchedAt = 10_000L
        )

        val live = UjingStatusResolver.resolve(scan, null, ownOrder, null, now = 10_000L)

        assertEquals(LaundryUiStatus.BUSY, live.status)
        assertEquals("运行中", live.label)
        assertEquals(900, live.remainSec)
        assertEquals(10_000L + 900_000L, live.endAt)
    }

    @Test
    fun `paused running order does not emit countdown`() {
        val order = UjingOrderBrief(
            orderId = 100L,
            deviceId = "dev-2",
            deviceNo = "5",
            deviceTypeId = 1,
            deviceTypeName = "波轮洗衣机",
            storeName = "北苑",
            status = 40,
            statusRemark = "运行中",
            remainTime = 600,
            workTime = 30,
            isPauseStatus = true,
            fetchedAt = 5_000L
        )

        assertNull(order.endAt(5_000L))
    }

    @Test
    fun `non business hour api exception preserves server message`() {
        val err = UjingApiException(1002, "当前不在服务时间段内")
        val live = UjingStatusResolver.resolve(null, err, null, null, now = 1_000L)

        assertEquals(LaundryUiStatus.ERROR, live.status)
        assertEquals("当前不在服务时间段内", live.label)
    }

    @Test
    fun `unavailable reason without busy keywords resolves to UNAVAILABLE`() {
        val scan = UjingScanInfo(
            deviceId = "dev-3",
            macAddress = null,
            deviceTypeId = 2,
            deviceTypeName = null,
            storeId = null,
            storeName = null,
            deviceNo = "8",
            online = 0,
            createOrderEnabled = false,
            reason = "设备离线维护中",
            status = null,
            orderId = 0L
        )

        val live = UjingStatusResolver.resolve(scan, null, null, null, now = 1_000L)

        assertEquals(LaundryUiStatus.UNAVAILABLE, live.status)
        assertEquals("设备离线维护中", live.label)
    }

    @Test
    fun `qr validation accepts known Ujing formats and rejects unrelated urls`() {
        assertTrue(UjingApi.isUjingQrCode("https://q.ujing.com.cn/ucqrc/index.html?cd=755501240130321074"))
        assertTrue(UjingApi.isUjingQrCode("http://app.littleswan.com/u_download.html?type=Ujing&uuid=abc"))
        assertFalse(UjingApi.isUjingQrCode("https://example.com/pay?id=123"))
        assertFalse(UjingApi.isUjingQrCode("random-text"))
    }

    @Test
    fun `merge scanned device adds on first scan deduplicates and preserves custom name`() {
        val qr = "https://q.ujing.com.cn/ucqrc/index.html?cd=755501240130321074"
        val scan1 = UjingScanInfo(
            deviceId = "d1",
            macAddress = "AABBCC",
            deviceTypeId = 2,
            deviceTypeName = "滚筒洗衣机",
            storeId = "s1",
            storeName = "文鼎楼3层",
            deviceNo = "2",
            online = 1,
            createOrderEnabled = true,
            reason = null,
            status = null,
            orderId = 0L
        )
        val live1 = UjingStatusResolver.resolve(scan1, null, null, null, now = 100L)

        val (afterFirst, added1) = UjingRepository.mergeScannedDevice(
            existing = emptyList(),
            qrCode = qr,
            scan = scan1,
            program = null,
            live = live1,
            errMsg = null,
            now = 100L
        )
        assertTrue(added1)
        assertEquals(1, afterFirst.size)
        assertEquals("文鼎楼3层 #2", afterFirst.first().displayName())

        val renamed = listOf(afterFirst.first().copy(name = "宿舍门口滚筒", customName = true))
        val (afterSecond, added2) = UjingRepository.mergeScannedDevice(
            existing = renamed,
            qrCode = qr,
            scan = scan1,
            program = null,
            live = live1,
            errMsg = null,
            now = 200L
        )
        assertFalse(added2)
        assertEquals(1, afterSecond.size)
        assertEquals("宿舍门口滚筒", afterSecond.first().displayName())

        val roundTripped = UjingRepository.decodeDevices(UjingRepository.encodeDevices(afterSecond))
        assertEquals(afterSecond, roundTripped)
    }
}
