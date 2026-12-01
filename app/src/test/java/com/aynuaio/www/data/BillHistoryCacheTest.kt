package com.aynuaio.www.data

import com.aynuaio.www.api.ProjectAuthContext
import com.aynuaio.www.model.BillDTO
import com.aynuaio.www.model.BillItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

class BillHistoryCacheTest {
    private val defaultAccount = ProjectAuthContext("session", "user", "11", "3717", "tel")
    private val secondaryAccount = defaultAccount.copy(projectId = "3745", accountId = "22")

    @Test
    fun `cache key is isolated by account`() {
        assertEquals("billCache_user-a", BillHistoryCache.keyFor("user-a"))
        assertEquals("billCache_user-b", BillHistoryCache.keyFor("user-b"))
    }

    @Test
    fun `round trips bill history`() {
        val bills = listOf(
            BillItem(BillDTO("1", "2026-09-22 10:00:00", "1.20", "热水器", "order-1"))
        )

        val decoded = BillHistoryCache.decode(BillHistoryCache.encode(bills))

        assertEquals(bills, decoded)
        assertTrue(BillHistoryCache.decode("not-json").isEmpty())
    }

    @Test
    fun `monthly cache is scoped by user project and account`() {
        val month = YearMonth.of(2026, 11)
        val key = BillHistoryCache.monthAccountKey(defaultAccount.owner, secondaryAccount, month)
        assertNotEquals(key, BillHistoryCache.monthAccountKey(defaultAccount.owner, defaultAccount, month))
        assertNotEquals(key, BillHistoryCache.monthAccountKey(defaultAccount.owner, secondaryAccount.copy(accountId = "23"), month))
        assertNotEquals(key, BillHistoryCache.monthAccountKey("other-user", secondaryAccount, month))
        assertNotEquals(key, BillHistoryCache.monthAccountKey(defaultAccount.owner, secondaryAccount, month.minusMonths(1)))
    }

    @Test
    fun `merged secondary project record remains associated with its account`() {
        val shower = BillItem(BillDTO("123", "2026-11-10 09:00:00", "1.20", "热水表"))
        val sink = BillItem(BillDTO("123", "2026-11-10 09:00:00", "0.12", "洗手台-2-3-1"))
        val newer = sink.copy(consumeBillDTO = sink.consumeBillDTO.copy(consumeDate = "2026-11-11 09:00:00"))
        val defaultBills = BillHistoryCache.fromProject(listOf(shower), defaultAccount)
        val secondaryBills = BillHistoryCache.fromProject(listOf(sink, newer, sink), secondaryAccount)
        val merged = BillHistoryCache.newestFirst(defaultBills + secondaryBills)

        assertEquals(3, merged.size)
        assertEquals(newer.consumeBillDTO, merged.first().consumeBillDTO)
        assertEquals("洗手台热水器", merged.first().consumeBillDTO.deviceTypeLabel)
        assertEquals("🪥", merged.first().consumeBillDTO.deviceEmoji)
        assertEquals(defaultBills, merged.filter { it.belongsTo(defaultAccount.projectId, defaultAccount.accountId) })
        assertEquals(merged, BillHistoryCache.decode(BillHistoryCache.encode(merged)))
    }

    @Test
    fun `duplicate order number returned by two projects appears once`() {
        val order = BillItem(BillDTO("123", "2026-11-10 09:00:00", "1.20", "热水表", "13200000000000000002"))
        val defaultBills = BillHistoryCache.fromProject(listOf(order), defaultAccount)
        val secondaryBills = BillHistoryCache.fromProject(listOf(order), secondaryAccount)
        assertEquals(defaultBills, BillHistoryCache.newestFirst(defaultBills + secondaryBills))
    }

    @Test
    fun `ignore non-consumption rows and preserve the fallback device description`() {
        val raw = BillHistoryCache.decode("""[
            {"rechargeBillDTO":{"consumeDate":"2026-11-10 09:00:00"}},
            {"consumeBillDTO":{"dealDate":"2026-11-10 09:00:00","consumeMoney":"0.00","thirdTradeMoney":"0.125",
                               "deviceDescription":"热水表-2号楼-3层-301","orderNo":"order-1"}}
        ]""")
        val rows = BillHistoryCache.fromProject(raw, secondaryAccount)
        assertEquals(listOf("热水表-2号楼-3层-301"), rows.map { it.consumeBillDTO.description })
        assertEquals("order-1", rows.single().consumeBillDTO.orderId)
        assertEquals("0.125", rows.single().consumeBillDTO.consumeMoney)
        assertEquals("2026-11-10 09:00:00", rows.single().consumeBillDTO.consumeDate)
        assertEquals("2号楼 301", rows.single().consumeBillDTO.displayDesc)
    }

    @Test
    fun `BillDTO formatDeviceName strips shower and sink prefixes cleanly`() {
        val formatted = BillDTO.formatDeviceName("热水变--1栋宿舍-11层-1001")
        assertFalse(formatted.startsWith("热水变"))
        assertTrue(formatted.contains("1001"))

        assertEquals("龙川北苑 3号楼南 320房", BillDTO.formatDeviceName("洗手台54-龙川北苑-3号楼南-3层-320洗手台"))
        assertEquals("龙川北苑 3号楼南 320房", BillDTO.formatDeviceName("热水表-龙川北苑-3号楼南-3层-320房"))
    }
}
