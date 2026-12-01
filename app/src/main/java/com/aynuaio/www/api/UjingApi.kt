package com.aynuaio.www.api

import com.aynuaio.www.utils.AppLogger
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** U净业务异常：code 为服务端 envelope code 或 HTTP 状态码，message 保留服务端原文。 */
class UjingApiException(val code: Int, message: String) : Exception(message)

/**
 * U净（Ujing）云端 API 客户端。
 *
 * 接口协议依据 43aquarius/DUT-Ujing 整理：
 * - 验证码：wechat/captcha/create（HMAC-SHA256 签名）优先，失败降级 /api/v1/captcha
 * - 登录：POST /api/v1/login -> JWT Bearer token
 * - 扫码查状态：POST /api/v1/devices/scanWasherCode
 * - 设备程序详情：GET /api/v1/app/washer/devices/program/info
 * - 运行中订单：GET /api/v1/orders/running
 * - 订单详情：GET /api/v1/orders/{orderId}/detail?additional=price
 */
object UjingApi {

    const val BASE = "https://phoenix.ujing.online"

    private const val CAPTCHA_HMAC_KEY = "T3pAWrBqKzS2GC7LKQbIDN2xkWEYzTS/nrHdYfbTkHU="
    private const val UA_PHONE = "U jing/2.4.3 (iPhone; iOS 17.3; Scale/3.00)"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val secureRandom = SecureRandom()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    private fun captchaHeaders(): Map<String, String> = mapOf(
        "x-app-code" to "BO",
        "x-app-version" to "1.1.0",
        "User-Agent" to UA_PHONE,
        "x-mobile-brand" to "apple",
        "x-mobile-model" to "iPhone14,5",
        "x-user-geo" to "-180.000000,-180.000000"
    )

    private fun bizHeaders(token: String): Map<String, String> = mapOf(
        "x-app-code" to "BA",
        "x-app-version" to "2.4.8",
        "weex-version" to "1.1.68",
        "User-Agent" to UA_PHONE,
        "x-mobile-brand" to "apple",
        "x-mobile-model" to "iPhone14,5",
        "Content-Type" to "application/json; charset=utf-8",
        "Authorization" to "Bearer $token"
    )

    private fun request(
        method: String,
        path: String,
        headers: Map<String, String>,
        query: Map<String, String>? = null,
        body: JsonObject? = null
    ): JsonObject {
        val url = buildString {
            append(BASE).append(path)
            if (!query.isNullOrEmpty()) {
                append('?')
                append(query.entries.joinToString("&") {
                    "${urlEncode(it.key)}=${urlEncode(it.value)}"
                })
            }
        }

        val builder = Request.Builder().url(url)
        for ((k, v) in headers) builder.header(k, v)

        var bodyStr: String? = null
        if (body != null) {
            bodyStr = body.toString()
            if (headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                builder.header("Content-Type", "application/json")
            }
        }

        when (method.uppercase()) {
            "GET" -> builder.get()
            "POST" -> builder.post((bodyStr ?: "{}").toRequestBody(JSON_MEDIA))
            else -> builder.method(method, bodyStr?.toRequestBody(JSON_MEDIA))
        }

        val start = System.currentTimeMillis()
        try {
            client.newCall(builder.build()).execute().use { resp ->
                val took = System.currentTimeMillis() - start
                val text = resp.body?.string().orEmpty()
                AppLogger.i("UJING HTTP ${resp.code} $method $path (${took}ms)")

                val parsed = runCatching { JsonParser.parseString(text) }.getOrNull()
                val json = if (parsed != null && parsed.isJsonObject) parsed.asJsonObject else null
                if (resp.code == 401) {
                    val msg = json?.optStringOrNull("message")
                        ?: json?.optStringOrNull("msg")
                        ?: "U净登录已过期，请重新登录"
                    throw UjingApiException(401, msg)
                }
                if (json == null) {
                    throw UjingApiException(resp.code, "U净服务返回了无法解析的响应 (HTTP ${resp.code})")
                }
                val code = json.optIntOrNull("code") ?: -1
                if (code != 0 && code != 200) {
                    val msg = json.optStringOrNull("message")
                        ?: json.optStringOrNull("msg")
                        ?: "U净接口错误 (code=$code)"
                    throw UjingApiException(code, msg)
                }
                return json
            }
        } catch (e: UjingApiException) {
            throw e
        } catch (e: Exception) {
            AppLogger.e("UJING FAIL $method $path", e)
            throw e
        }
    }

    private fun urlEncode(v: String): String = URLEncoder.encode(v, "UTF-8")

    /** 发送短信验证码：新版 HMAC 签名端点优先，失败自动降级旧版。 */
    fun sendCaptcha(mobile: String) {
        try {
            val nonce = randomNonce()
            val timestamp = System.currentTimeMillis() / 1000
            val signature = hmacSha256Base64(CAPTCHA_HMAC_KEY, "$nonce$timestamp")
            request(
                method = "GET",
                path = "/api/v1/wechat/captcha/create",
                headers = captchaHeaders(),
                query = mapOf(
                    "mobile" to mobile,
                    "type" to "1",
                    "nonce" to nonce,
                    "timestamp" to timestamp.toString(),
                    "signature" to signature
                )
            )
            return
        } catch (_: Exception) {
            // 新版失败时自动降级旧版无签名接口
        }
        request(
            method = "GET",
            path = "/api/v1/captcha",
            headers = captchaHeaders(),
            query = mapOf(
                "mobile" to mobile,
                "type" to "1",
                "sessionId" to "AFS_SWITCH_OFF",
                "sig" to "AFS_SWITCH_OFF",
                "token" to "AFS_SWITCH_OFF"
            )
        )
    }

    /** 短信验证码登录，返回 JWT token。 */
    fun login(mobile: String, captcha: String): String {
        val body = JsonObject().apply {
            addProperty("mobile", mobile)
            addProperty("captcha", captcha)
        }
        val json = request(
            method = "POST",
            path = "/api/v1/login",
            headers = captchaHeaders() + ("Content-Type" to "application/json"),
            body = body
        )
        val token = json.optJsonObject("data")?.optStringOrNull("token")
        if (token.isNullOrBlank()) throw UjingApiException(0, "登录成功但响应缺少 token")
        return token
    }

    /** 扫码查询洗衣机状态（核心接口），返回 data.result 原始 JSON。 */
    fun scanWasherCode(token: String, qrCode: String): JsonObject {
        val body = JsonObject().apply { addProperty("qrCode", qrCode) }
        val json = request(
            method = "POST",
            path = "/api/v1/devices/scanWasherCode",
            headers = bizHeaders(token),
            body = body
        )
        return json.optJsonObject("data")?.optJsonObject("result")
            ?: throw UjingApiException(0, "扫码响应缺少设备结果")
    }

    /** 设备程序详情（用于补全门店名/机号/机型），辅助接口失败返回 null。 */
    fun programInfo(token: String, deviceId: String): JsonObject? = try {
        request(
            method = "GET",
            path = "/api/v1/app/washer/devices/program/info",
            headers = bizHeaders(token),
            query = mapOf("deviceId" to deviceId)
        ).optJsonObject("data")
    } catch (_: Exception) {
        null
    }

    /** 查询自己当前进行中的订单列表。 */
    fun runningOrders(token: String): List<JsonObject> {
        val json = request(
            method = "GET",
            path = "/api/v1/orders/running",
            headers = bizHeaders(token)
        )
        val arr = json.optJsonArray("data")
            ?: json.optJsonObject("data")?.optJsonArray("orders")
            ?: JsonArray()
        return buildList {
            arr.forEachObj { add(it) }
        }
    }

    /**
     * 订单详情（含 status / statusRemark / remainTime 秒 / workTime 分钟）。
     * 扫到他人占用中的 orderId 可能被服务端拒绝，失败静默返回 null。
     */
    fun orderDetail(token: String, orderId: Long): JsonObject? = try {
        request(
            method = "GET",
            path = "/api/v1/orders/$orderId/detail",
            headers = bizHeaders(token),
            query = mapOf("additional" to "price")
        ).optJsonObject("data")
    } catch (_: Exception) {
        null
    }

    internal fun hmacSha256Base64(keyStr: String, data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(keyStr.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return Base64.getEncoder().encodeToString(mac.doFinal(data.toByteArray(Charsets.UTF_8)))
    }

    private fun randomNonce(): String {
        val chars = "0123456789abcdef"
        val sb = StringBuilder(32)
        repeat(32) { sb.append(chars[secureRandom.nextInt(16)]) }
        return sb.toString()
    }

    /** 校验二维码是否为已知的 U净洗衣机设备码（主流 q.ujing.com.cn 或小天鹅机型）。 */
    fun isUjingQrCode(text: String): Boolean {
        val t = text.trim()
        return Regex("^https?://q\\.ujing\\.com\\.cn/ucqrc/index\\.html\\?cd=\\d+", RegexOption.IGNORE_CASE)
            .containsMatchIn(t) ||
            Regex("^https?://app\\.littleswan\\.com/u_download\\.html\\?", RegexOption.IGNORE_CASE)
                .containsMatchIn(t)
    }
}
