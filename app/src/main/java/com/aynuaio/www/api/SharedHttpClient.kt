package com.aynuaio.www.api

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * 全局共享基础 OkHttpClient，统一复用连接池与分发线程池。
 * 各业务模块通过 `SharedHttpClient.base.newBuilder()` 派生各自的超时与拦截器配置。
 */
object SharedHttpClient {
    val base: OkHttpClient = OkHttpClient.Builder().build()
}

/**
 * 在当前协程取消信号下执行 OkHttp Call：
 * 协程取消时立即触发 [Call.cancel] 打断底层建连与阻塞读流，并将因此抛出的 IOException
 * 还原为 [CancellationException]，避免上层误报网络错误。
 */
internal suspend inline fun <T> Call.executeCancellable(block: (Response) -> T): T {
    val handle = coroutineContext[Job]?.invokeOnCompletion { cause ->
        if (cause is CancellationException) {
            cancel()
        }
    }
    return try {
        execute().use(block)
    } catch (e: IOException) {
        if (!coroutineContext.isActive || isCanceled()) {
            throw CancellationException("HTTP call cancelled", e)
        }
        throw e
    } finally {
        handle?.dispose()
    }
}
