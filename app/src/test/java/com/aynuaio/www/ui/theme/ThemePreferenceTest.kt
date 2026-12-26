package com.aynuaio.www.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class ThemePreferenceTest {

    @Test
    fun `parse falls back to SYSTEM for null, blank, and unknown values`() {
        assertEquals(ThemePreference.SYSTEM, parseThemePreference(null))
        assertEquals(ThemePreference.SYSTEM, parseThemePreference(""))
        assertEquals(ThemePreference.SYSTEM, parseThemePreference("  "))
        assertEquals(ThemePreference.SYSTEM, parseThemePreference("AUTO"))
        assertEquals(ThemePreference.SYSTEM, parseThemePreference("SYSTEM"))
    }

    @Test
    fun `parse keeps legacy LIGHT and DARK values case-insensitively`() {
        assertEquals(ThemePreference.LIGHT, parseThemePreference("LIGHT"))
        assertEquals(ThemePreference.DARK, parseThemePreference("DARK"))
        assertEquals(ThemePreference.DARK, parseThemePreference(" dark "))
        assertEquals(ThemePreference.LIGHT, parseThemePreference("light"))
    }

    @Test
    fun `resolve combines preference with system dark state`() {
        assertEquals(ThemeMode.LIGHT, ThemePreference.SYSTEM.resolve(isSystemDark = false))
        assertEquals(ThemeMode.DARK, ThemePreference.SYSTEM.resolve(isSystemDark = true))
        assertEquals(ThemeMode.LIGHT, ThemePreference.LIGHT.resolve(isSystemDark = false))
        assertEquals(ThemeMode.LIGHT, ThemePreference.LIGHT.resolve(isSystemDark = true))
        assertEquals(ThemeMode.DARK, ThemePreference.DARK.resolve(isSystemDark = false))
        assertEquals(ThemeMode.DARK, ThemePreference.DARK.resolve(isSystemDark = true))
    }
}
