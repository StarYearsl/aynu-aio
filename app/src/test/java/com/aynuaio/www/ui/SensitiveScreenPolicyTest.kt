package com.aynuaio.www.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveScreenPolicyTest {
    @Test
    fun `protects current sensitive tabs`() {
        assertTrue(SensitiveScreenPolicy.shouldProtect(emptySet(), 1))
        assertTrue(SensitiveScreenPolicy.shouldProtect(emptySet(), 3))
        assertFalse(SensitiveScreenPolicy.shouldProtect(emptySet(), 0))
        assertFalse(SensitiveScreenPolicy.shouldProtect(emptySet(), 2))
    }

    @Test
    fun `keeps protection while a sensitive tab is still visible during transition`() {
        // Leaving tab 3 toward tab 0: leaving tab remains visible until animation settles.
        assertTrue(SensitiveScreenPolicy.shouldProtect(setOf(0, 3), 0))
        assertFalse(SensitiveScreenPolicy.shouldProtect(setOf(0), 0))
        assertTrue(SensitiveScreenPolicy.shouldProtect(setOf(1, 2), 2))
    }
}
