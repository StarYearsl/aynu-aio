package com.aynuaio.www.ui

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 支付结果单飞轮询协调器：
 * - 全程仅在调用方的单条协程内顺序执行核验，杜绝与 ON_RESUME 并发竞态；
 * - 外部（如从支付宝切回前台）只需调用 [wakeNow] 即可立刻打断等待并触发深度核验；
 * - 若调用方协程被取消或 [shouldContinue] 返回 false，立即退出不再写回状态。
 */
internal class UjingPaymentPoller(
    private val maxAttempts: Int = 60,
    private val initialDelayMs: Long = 0L,
    private val intervalProvider: (attempt: Int) -> Long = { attempt -> if (attempt < 5) 2_000L else 3_000L }
) {
    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)

    enum class Outcome { CONFIRMED, STOPPED, TIMED_OUT }

    /** 立即唤醒正在等待下一次轮询的协程；若当前正在请求中，会在本轮结束后立刻再查一次。 */
    fun wakeNow() {
        wakeChannel.trySend(Unit)
    }

    fun close() {
        wakeChannel.close()
    }

    suspend fun run(
        shouldContinue: () -> Boolean,
        checkOnce: suspend (checkDetailToo: Boolean) -> Boolean
    ): Outcome {
        var wokenByResume = false
        if (initialDelayMs > 0L) {
            val wakeResult = withTimeoutOrNull(initialDelayMs) { wakeChannel.receiveCatching() }
            if (wakeResult != null) {
                if (wakeResult.isClosed) return Outcome.STOPPED
                wokenByResume = true
            }
        }
        for (attempt in 0 until maxAttempts) {
            if (!currentCoroutineContext().isActive || !shouldContinue()) return Outcome.STOPPED
            val checkDetailToo = wokenByResume || (attempt % 2 == 1)
            wokenByResume = false
            val confirmed = checkOnce(checkDetailToo)
            if (confirmed) return Outcome.CONFIRMED
            if (!currentCoroutineContext().isActive || !shouldContinue()) return Outcome.STOPPED
            if (attempt + 1 >= maxAttempts) break
            val waitMs = intervalProvider(attempt)
            if (waitMs > 0L) {
                val wakeResult = withTimeoutOrNull(waitMs) { wakeChannel.receiveCatching() }
                if (wakeResult != null) {
                    if (wakeResult.isClosed) return Outcome.STOPPED
                    wokenByResume = true
                }
            }
        }
        return if (shouldContinue()) Outcome.TIMED_OUT else Outcome.STOPPED
    }
}
