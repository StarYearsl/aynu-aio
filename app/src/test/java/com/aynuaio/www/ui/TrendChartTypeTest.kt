package com.aynuaio.www.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TrendChartTypeTest {
    @Test
    fun `exposes only bar and line chart types`() {
        assertEquals(
            listOf(TrendChartType.BAR, TrendChartType.LINE),
            TrendChartType.entries.toList()
        )
    }

    @Test
    fun `toggle switches between bar and line`() {
        assertEquals(TrendChartType.LINE, TrendChartType.BAR.toggle())
        assertEquals(TrendChartType.BAR, TrendChartType.LINE.toggle())
    }
}
