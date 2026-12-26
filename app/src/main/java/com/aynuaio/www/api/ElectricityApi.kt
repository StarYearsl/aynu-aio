package com.aynuaio.www.api

import com.aynuaio.www.data.PowerDay
import com.aynuaio.www.data.PowerReading
import com.aynuaio.www.data.PowerSource
import com.aynuaio.www.utils.PrefsHelper
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private fun JsonObject.text(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
private fun JsonObject.number(key: String) = text(key).toDoubleOrNull()?.takeIf { it.isFinite() }
private fun JsonObject.rows(key: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray
    ?.filter { it.isJsonObject }?.map { it.asJsonObject }.orEmpty()

/** 仅本次响应里的房间能发起明细查询。房间凭证不会传到界面或持久化。 */
internal suspend fun readBoundRooms(
    body: JsonObject, fetchDetail: suspend (String) -> JsonObject
): List<PowerReading> {
    val rooms = body.rows("roomlist").ifEmpty { listOf(body).filter { it.text("roomfullname").isNotBlank() } }
    return rooms.map { room ->
        currentCoroutineContext().ensureActive()
        val token = room.text("roomverify")
        val summary = room.rows("detaillist").firstOrNull()
        val detail = if (token.isBlank()) null else try {
            fetchDetail(token).also {
                check(it.text("roomverify").let { returned -> returned.isBlank() || returned == token })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null // 保留同一房间的摘要，单个电表失败不影响其他房间。
        }
        val meters = detail?.rows("modlist").orEmpty()
        val meter = meters.firstOrNull()
        val week = meter?.rows("weekuselist").orEmpty().takeLast(7).map {
            val date = it.text("daydate").ifBlank { it.text("date") }
            PowerDay(date.takeLast(5).ifBlank { it.text("weekday").ifBlank { "—" } }, it.number("dayuse"))
        }
        PowerReading(
            room = room.text("roomfullname").ifBlank { detail?.text("roomfullname").orEmpty().ifBlank { "宿舍用电" } },
            remaining = meter?.number("odd") ?: summary?.number("odd"),
            used = summary?.number("use") ?: meter?.number("use"),
            price = meter?.number("price") ?: summary?.number("price"),
            week = week, partial = meters.size > 1, detailsUnavailable = meter == null
        )
    }
}

/** 完美校园小程序的既有报文格式。所有请求仍限于固定 HTTPS 站点。 */
internal object PowerEnvelope {
    private val random = SecureRandom()
    private val gson = Gson()

    private fun cipher(mode: Int, ts: String, nonce: String): Cipher {
        require(ts.length >= 6 && nonce.length == 10)
        val part = if (ts.last().digitToInt() % 2 == 1) ts.take(6) else ts.takeLast(6)
        return Cipher.getInstance("AES/ECB/PKCS5Padding").apply {
            init(mode, SecretKeySpec((part + nonce).toByteArray(), "AES"))
        }
    }

    fun encode(owner: String, room: String?): FormBody {
        val method = if (room == null) "getbindroom" else "h5_getstuindexpage"
        val ts = System.currentTimeMillis().toString()
        val nonce = CharArray(10) { "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"[random.nextInt(36)] }.concatToString()
        val params = mutableMapOf("cmd" to method, "account" to owner, "timestamp" to ts)
        if (room != null) params["roomverify"] = room
        val payload = gson.toJson(mapOf("param" to gson.toJson(params), "customercode" to "2000793",
            "method" to method, "command" to "OWNWaterElecService", "isMini" to "1"))
        val encrypted = cipher(Cipher.ENCRYPT_MODE, ts, nonce).doFinal(payload.toByteArray())
        return FormBody.Builder().add("jmData", Base64.getEncoder().encodeToString(encrypted))
            .add("randomStr", nonce).add("timestamp", ts).add("method", method).build()
    }

    fun decode(json: String): JsonObject {
        val outer = JsonParser.parseString(json).asJsonObject
        val decoder = cipher(Cipher.DECRYPT_MODE, outer.text("timestamp"), outer.text("randomStr"))
        val decoded = decoder.doFinal(Base64.getDecoder().decode(outer.text("jmData")))
        val envelope = JsonParser.parseString(decoded.decodeToString()).asJsonObject
        check(envelope.text("result_") == "true")
        val body = envelope.get("body")
        val data = if (body.isJsonObject) body.asJsonObject else JsonParser.parseString(body.asString).asJsonObject
        if (data.has("result")) check(data.text("result") == "0")
        else check(data.text("result_") == "true" && data.text("message_").isEmpty() && data.text("_message").isEmpty())
        return data
    }
}

internal object ElectricityApi : PowerSource {
    private const val URL = "https://xqh5.17wanxiao.com/smartWaterAndElectricityService/SWAEEncryptServlet"
    private val client = SharedHttpClient.base.newBuilder().followRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(20, TimeUnit.SECONDS).build()
    private val lock = Mutex()
    private var lastRequest: Long? = null

    override suspend fun load(): List<PowerReading> = withContext(Dispatchers.IO) {
        val owner = checkNotNull(PrefsHelper.verifiedStudent)
        suspend fun request(room: String? = null): JsonObject = lock.withLock {
            lastRequest?.let { delay(600L - (System.nanoTime() - it) / 1_000_000) }
            currentCoroutineContext().ensureActive()
            if (!PrefsHelper.electricityEnabled || owner != PrefsHelper.verifiedStudent) {
                throw CancellationException("绑定状态已变更")
            }
            val request = Request.Builder().url(URL).post(PowerEnvelope.encode(owner, room)).build()
            lastRequest = System.nanoTime()
            PowerEnvelope.decode(execute(request))
        }
        readBoundRooms(request()) { token -> request(token) }
    }

    private suspend fun execute(request: Request): String = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!it.isSuccessful) {
                        continuation.resumeWithException(IOException("HTTP ${it.code}"))
                        return
                    }
                    continuation.resumeWith(runCatching { checkNotNull(it.body).string() })
                }
            }
        })
    }
}
