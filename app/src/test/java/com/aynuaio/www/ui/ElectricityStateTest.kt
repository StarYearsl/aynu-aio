package com.aynuaio.www.ui

import com.aynuaio.www.data.PowerReading
import com.aynuaio.www.data.PowerSource
import com.aynuaio.www.data.PowerSnapshot
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ElectricityStateTest {
    private class Memory(override var verifiedStudent: String? = null) : AcademicStorage {
        override var visible = true
        override var snapshot: PowerSnapshot? = null
        override fun save(id: String?): Boolean {
            snapshot = null
            verifiedStudent = id
            return true
        }
    }

    @Test fun unboundNeverLoads() = runBlocking {
        var calls = 0
        ElectricityState(this, PowerSource { calls++; emptyList() }, Memory()).refresh()
        yield()
        assertEquals(0, calls)
    }

    @Test fun hiddenPageKeepsBindingAcrossRestartAndDropsLateResponse() = runBlocking {
        val store = Memory("example")
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val source = PowerSource {
            calls++
            withContext(NonCancellable) { gate.await() }
            listOf(PowerReading("room", 1.0, null, null, emptyList(), false))
        }
        val state = ElectricityState(this, source, store)
        state.refresh()
        yield()
        state.changeVisibility(false)
        gate.complete(Unit)
        yield()
        assertTrue(state.readings.isEmpty())
        val restored = ElectricityState(this, source, store)
        assertFalse(restored.enabled)
        assertEquals("example", restored.student)
        restored.refresh()
        yield()
        assertEquals(1, calls)
        restored.changeVisibility(true)
        restored.refresh()
        yield()
        assertEquals("room", restored.readings.single().room)
        restored.unbind()
        assertNull(store.verifiedStudent)
        assertTrue(restored.readings.isEmpty())
    }

    @Test fun refreshesOncePerLocalDayEvenAcrossRestartsAndAllowsManualRefresh() = runBlocking {
        val store = Memory("example")
        var day = 10L
        var calls = 0
        val source = PowerSource {
            calls++
            listOf(PowerReading("room", calls.toDouble(), null, null, emptyList(), false))
        }
        val first = ElectricityState(this, source, store) { day }
        first.onEnter()
        first.onEnter()
        yield()
        first.onEnter()
        val restored = ElectricityState(this, source, store) { day }
        restored.onEnter()
        yield()
        assertEquals(1, calls)
        assertEquals(first.readings, restored.readings)
        restored.refresh()
        yield()
        restored.onEnter()
        assertEquals(2, calls)
        day++
        restored.onEnter()
        yield()
        assertEquals(3, calls)
        restored.changeVisibility(false)
        restored.changeVisibility(true)
        restored.onEnter()
        yield()
        assertEquals(3, calls)
        restored.unbind()
        assertNull(store.snapshot)
    }

    @Test fun failedDailyRefreshRequiresManualRetryAndEmptyListIsCached() = runBlocking {
        val store = Memory("example")
        var calls = 0
        val state = ElectricityState(this, PowerSource {
            if (++calls == 1) error("offline")
            emptyList()
        }, store)
        state.onEnter()
        yield()
        state.onEnter()
        yield()
        assertEquals(1, calls)
        assertTrue(state.message.orEmpty().contains("重试"))
        state.refresh()
        yield()
        state.onEnter()
        yield()
        assertEquals(2, calls)
        assertTrue(state.message.orEmpty().contains("未关联"))
    }
}
