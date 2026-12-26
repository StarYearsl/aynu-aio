package com.aynuaio.www.ui

import com.aynuaio.www.ui.theme.PageAccent
import com.aynuaio.www.ui.theme.resolvePageAccent
import org.junit.Assert.assertEquals
import org.junit.Test

class PageAccentPolicyTest {

    @Test
    fun `laundry tab always uses green accent`() {
        assertEquals(PageAccent.GREEN, resolvePageAccent(currentTab = 0, lastServiceTab = 0))
        assertEquals(PageAccent.GREEN, resolvePageAccent(currentTab = 0, lastServiceTab = 1))
    }

    @Test
    fun `shower tab always uses blue accent`() {
        assertEquals(PageAccent.BLUE, resolvePageAccent(currentTab = 1, lastServiceTab = 0))
        assertEquals(PageAccent.BLUE, resolvePageAccent(currentTab = 1, lastServiceTab = 1))
    }

    @Test
    fun `profile tab follows previous service tab accent`() {
        assertEquals(PageAccent.GREEN, resolvePageAccent(currentTab = 2, lastServiceTab = 0))
        assertEquals(PageAccent.BLUE, resolvePageAccent(currentTab = 2, lastServiceTab = 1))
    }

    @Test fun electricityAndProfileUseYellow() {
        assertEquals(PageAccent.YELLOW, resolvePageAccent(3, 0))
        assertEquals(PageAccent.YELLOW, resolvePageAccent(2, 3))
    }
}
