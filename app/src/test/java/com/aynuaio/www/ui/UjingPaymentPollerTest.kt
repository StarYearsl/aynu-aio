package com.aynuaio.www.ui

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class UjingPaymentPollerTest {

    @Test
    fun `multiple wakeNow signals execute sequentially without concurrent checks or double confirm`() = runBlocking {
        val inFlight = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)
        val confirmCount = AtomicInteger(0)
        val sawDetailCheckAfterWake = AtomicBoolean(false)
        val attempts = AtomicInteger(0)

        val poller = UjingPaymentPoller(
            maxAttempts = 10,
            initialDelayMs = 0L,
            intervalProvider = { 5_000L }
        )

        val job = launch {
            val outcome = poller.run(
                shouldContinue = { true },
                checkOnce = { checkDetailToo ->
                    val current = inFlight.incrementAndGet()
                    maxConcurrent.updateAndGet { prev -> maxOf(prev, current) }
                    try {
                        val idx = attempts.incrementAndGet()
                        delay(40L)
                        if (idx >= 2) {
                            if (checkDetailToo) sawDetailCheckAfterWake.set(true)
                            confirmCount.incrementAndGet()
                            true
                        } else {
                            false
                        }
                    } finally {
                        inFlight.decrementAndGet()
                    }
                }
            )
            assertEquals(UjingPaymentPoller.Outcome.CONFIRMED, outcome)
        }

        // 在第一轮请求和等待期间连续触发多次 ON_RESUME 唤醒
        delay(20L)
        repeat(5) { poller.wakeNow() }
        job.join()

        assertEquals(1, maxConcurrent.get())
        assertEquals(1, confirmCount.get())
        assertTrue(sawDetailCheckAfterWake.get())
    }

    @Test
    fun `stops immediately without confirming when cashier is dismissed`() = runBlocking {
        val active = AtomicBoolean(true)
        val calls = AtomicInteger(0)
        val poller = UjingPaymentPoller(
            maxAttempts = 10,
            initialDelayMs = 0L,
            intervalProvider = { 5_000L }
        )

        val job = launch {
            val outcome = poller.run(
                shouldContinue = { active.get() },
                checkOnce = {
                    calls.incrementAndGet()
                    false
                }
            )
            assertEquals(UjingPaymentPoller.Outcome.STOPPED, outcome)
        }

        delay(30L)
        active.set(false)
        poller.close()
        job.join()

        assertEquals(1, calls.get())
    }
}
