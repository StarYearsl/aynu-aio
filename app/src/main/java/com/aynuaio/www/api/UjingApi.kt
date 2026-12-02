package com.aynuaio.www.api

import com.aynuaio.www.utils.AppLogger
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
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

    private val client: OkHttpClient = SharedHttpClient.base.newBuilder()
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
        "x-app-version" to "2.4.18",
        "weex-version" to "1.1.79",
        "User-Agent" to UA_PHONE,
        "x-mobile-brand" to "apple",
        "x-mobile-model" to "iPhone14,5",
        "Authorization" to "Bearer $token"
    )

    private val SENSITIVE_QUERY_KEYS = setOf(
        "mobile", "captcha", "token", "signature", "sig", "sign",
        "sessionid", "authorization", "orderinfo", "payinfo"
    )
    private val REDACTED_BODY_PATHS = setOf("/api/v1/payment/arguments", "/api/v1/login")

    internal fun formatSafeQuery(query: Map<String, String>?): String {
        if (query.isNullOrEmpty()) return ""
        val joined = query.entries.joinToString("&") { (k, v) ->
            if (k.lowercase(Locale.ROOT) in SENSITIVE_QUERY_KEYS) "$k=***" else "$k=$v"
        }
        return " ?$joined"
    }

    private fun safeErrorBodySnippet(path: String, text: String): String =
        if (path in REDACTED_BODY_PATHS) "(redacted)" else text.take(400)

    private suspend fun request(
        method: String,
        path: String,
        headers: Map<String, String>,
        query: Map<String, String>? = null,
        body: JsonObject? = null
    ): JsonObject = withContext(Dispatchers.IO) {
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
                builder.header("Content-Type", "application/json; charset=utf-8")
            }
        }

        when (method.uppercase()) {
            "GET" -> builder.get()
            "POST" -> builder.post((bodyStr ?: "{}").toRequestBody(JSON_MEDIA))
            else -> builder.method(method, bodyStr?.toRequestBody(JSON_MEDIA))
        }

        val start = System.currentTimeMillis()
        try {
            client.newCall(builder.build()).executeCancellable { resp ->
                val took = System.currentTimeMillis() - start
                val text = resp.body?.string().orEmpty()
                AppLogger.i("UJING HTTP ${resp.code} $method $path (${took}ms)")

                val parsed = runCatching { JsonParser.parseString(text) }.getOrNull()
                val json = if (parsed != null && parsed.isJsonObject) parsed.asJsonObject else null
                if (resp.code == 401) {
                    val msg = json?.optStringOrNull("message")
                        ?: json?.optStringOrNull("msg")
                        ?: "U净登录已过期，请重新登录"
                    AppLogger.w("UJING ERR HTTP 401 $method $path body=${safeErrorBodySnippet(path, text)}")
                    throw UjingApiException(401, msg)
                }
                if (json == null) {
                    AppLogger.w("UJING ERR HTTP ${resp.code} $method $path${formatSafeQuery(query)} body=${safeErrorBodySnippet(path, text)}")
                    throw UjingApiException(resp.code, "U净服务返回了无法解析的响应 (HTTP ${resp.code})")
                }
                val code = json.optIntOrNull("code") ?: if (resp.code in 200..299) -1 else resp.code
                if (resp.code !in 200..299 || (code != 0 && code != 200)) {
                    val msg = json.optStringOrNull("message")
                        ?: json.optStringOrNull("msg")
                        ?: json.optStringOrNull("error")
                        ?: json.optStringOrNull("reason")
                        ?: "U净接口错误 (HTTP ${resp.code}, code=$code)"
                    AppLogger.w("UJING ERR HTTP ${resp.code} $method $path${formatSafeQuery(query)} body=${safeErrorBodySnippet(path, text)}")
                    throw UjingApiException(if (resp.code !in 200..299) resp.code else code, msg)
                }
                json
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UjingApiException) {
            throw e
        } catch (e: Exception) {
            AppLogger.e("UJING FAIL $method $path", e)
            throw e
        }
    }

    private fun urlEncode(v: String): String = URLEncoder.encode(v, "UTF-8")

    /**
     * 判断新版签名验证码接口失败后是否应降级旧版 `/api/v1/captcha`：
     * 仅当新版端点不存在、服务端 5xx 或明确签名/协议失效时降级；
     * 遇到限流、手机号格式错误等明确业务异常或本地网络异常时直接透传真实错误。
     */
    internal fun shouldFallbackLegacyCaptcha(error: Throwable): Boolean {
        if (error !is UjingApiException) return false
        if (error.code in setOf(404, 405, 410) || error.code in 500..599) return true
        val msg = error.message.orEmpty()
        return msg.contains("签名", ignoreCase = true) ||
            msg.contains("signature", ignoreCase = true) ||
            msg.contains("无法解析", ignoreCase = true) ||
            msg.contains("not found", ignoreCase = true)
    }

    /** 发送短信验证码：新版 HMAC 签名端点优先，仅在端点/签名失效时降级旧版。 */
    suspend fun sendCaptcha(mobile: String) {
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
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!shouldFallbackLegacyCaptcha(e)) throw e
            AppLogger.w("UJING 新版验证码接口不可用，降级旧版接口: ${e.message}")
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
    suspend fun login(mobile: String, captcha: String): String {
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
    suspend fun scanWasherCode(token: String, qrCode: String): JsonObject {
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

    /** 设备程序详情（用于下单选程序/投放液），失败抛出异常。 */
    suspend fun programInfoStrict(token: String, deviceId: String): JsonObject =
        request(
            method = "GET",
            path = "/api/v1/app/washer/devices/program/info",
            headers = bizHeaders(token),
            query = mapOf("deviceId" to deviceId)
        ).optJsonObject("data")
            ?: throw UjingApiException(0, "未获取到设备程序信息")

    /** 设备程序详情（用于补全门店名/机号/机型），辅助接口失败返回 null。 */
    suspend fun programInfo(token: String, deviceId: String): JsonObject? = try {
        programInfoStrict(token, deviceId)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** 创建洗衣订单，返回 orderId。 */
    suspend fun createOrder(token: String, body: JsonObject): Long {
        val data = request(
            method = "POST",
            path = "/api/v1/orders/create",
            headers = bizHeaders(token),
            body = body
        ).optJsonObject("data")
        val orderId = data?.optLongOrNull("orderId") ?: 0L
        if (orderId <= 0L) throw UjingApiException(0, "下单成功但缺少订单号")
        return orderId
    }

    /** 取消订单（支持待支付/已支付未启动/启动中窗口），返回服务端提示文案（若有）。 */
    suspend fun cancelOrder(token: String, orderId: Long): String? {
        val body = JsonObject().apply { addProperty("orderId", orderId.toString()) }
        val json = request(
            method = "POST",
            path = "/api/v1/orders/$orderId/cancel",
            headers = bizHeaders(token),
            body = body
        )
        val data = json.optJsonObject("data")
        val rawMsg = data?.optStringOrNull("errorMessage")
            ?: data?.optStringOrNull("message")
            ?: json.optStringOrNull("errorMessage")
            ?: json.optStringOrNull("message")
        return rawMsg?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("ok", ignoreCase = true) && it != "请求成功" && it != "成功"
        }
    }

    /** 订单详情（含金额与投放液子单），失败抛出异常。 */
    suspend fun orderDetailStrict(token: String, orderId: Long): JsonObject =
        request(
            method = "GET",
            path = "/api/v1/orders/$orderId/detail",
            headers = bizHeaders(token),
            query = mapOf("additional" to "price")
        ).optJsonObject("data")
            ?: throw UjingApiException(0, "未获取到订单详情")

    /** 查询可用支付渠道列表。 */
    suspend fun paymentMethods(
        token: String,
        orderId: Long,
        serviceSubjectId: String?,
        deviceId: String?,
        include: String? = null
    ): JsonObject {
        val query = linkedMapOf(
            "orderId" to orderId.toString(),
            "supportVersion" to "1"
        )
        if (!include.isNullOrBlank()) query["include"] = include
        if (!serviceSubjectId.isNullOrBlank()) query["serviceSubjectId"] = serviceSubjectId
        if (!deviceId.isNullOrBlank()) query["deviceId"] = deviceId
        return request(
            method = "GET",
            path = "/api/v1/payment/methods",
            headers = bizHeaders(token),
            query = query
        ).optJsonObject("data")
            ?: throw UjingApiException(0, "未获取到支付渠道")
    }

    internal fun buildPaymentArgumentsQuery(
        orderId: Long,
        channel: String,
        couponId: String = "",
        isUseRedPacket: Boolean = false,
        redPacketId: String = "",
        branchType: Int = 0,
        jumpToAliMini: Boolean = false,
        chooseSign: Int? = null
    ): LinkedHashMap<String, String> {
        val query = linkedMapOf(
            "channel" to channel,
            "orderId" to orderId.toString(),
            "payVersion" to "1"
        )
        if (couponId.isNotBlank()) query["couponId"] = couponId
        if (isUseRedPacket) {
            query["isUseRedPacket"] = "true"
            if (redPacketId.isNotBlank()) query["redPacketId"] = redPacketId
        }
        if (channel.equals("alipayF2F", ignoreCase = true)) {
            query["alipayF2FNoAds"] = "true"
        }
        if (branchType > 0) query["branchType"] = branchType.toString()
        if (jumpToAliMini) query["jumpToAliMini"] = "true"
        if (chooseSign != null) query["chooseSign"] = chooseSign.toString()
        return query
    }

    internal fun buildMinimalPaymentArgumentsQuery(
        orderId: Long,
        channel: String,
        couponId: String = "",
        isUseRedPacket: Boolean = false,
        redPacketId: String = ""
    ): LinkedHashMap<String, String> {
        val query = linkedMapOf(
            "channel" to channel,
            "orderId" to orderId.toString(),
            "payVersion" to "1"
        )
        if (couponId.isNotBlank()) query["couponId"] = couponId
        if (isUseRedPacket) {
            query["isUseRedPacket"] = "1"
            if (redPacketId.isNotBlank()) query["redPacketId"] = redPacketId
        }
        return query
    }

    /**
     * 获取洗衣支付参数（washer 严格走 GET，参数全拼 query）。
     * 省略空字符串与无关可选参数；若遇 HTTP 500 则用精简核心参数集降级重试一次。
     */
    suspend fun paymentArguments(
        token: String,
        orderId: Long,
        channel: String,
        couponId: String = "",
        isUseRedPacket: Boolean = false,
        redPacketId: String = "",
        branchType: Int = 0,
        jumpToAliMini: Boolean = false,
        chooseSign: Int? = null
    ): JsonObject {
        val primaryQuery = buildPaymentArgumentsQuery(
            orderId = orderId,
            channel = channel,
            couponId = couponId,
            isUseRedPacket = isUseRedPacket,
            redPacketId = redPacketId,
            branchType = branchType,
            jumpToAliMini = jumpToAliMini,
            chooseSign = chooseSign
        )
        return try {
            request(
                method = "GET",
                path = "/api/v1/payment/arguments",
                headers = bizHeaders(token),
                query = primaryQuery
            ).optJsonObject("data")
                ?: throw UjingApiException(0, "未获取到支付参数")
        } catch (e: UjingApiException) {
            val minimalQuery = buildMinimalPaymentArgumentsQuery(
                orderId = orderId,
                channel = channel,
                couponId = couponId,
                isUseRedPacket = isUseRedPacket,
                redPacketId = redPacketId
            )
            if (e.code != 500 || minimalQuery == primaryQuery) throw e
            AppLogger.w("UJING payment/arguments 返回 500，降级精简参数重试")
            request(
                method = "GET",
                path = "/api/v1/payment/arguments",
                headers = bizHeaders(token),
                query = minimalQuery
            ).optJsonObject("data")
                ?: throw UjingApiException(0, "未获取到支付参数")
        }
    }

    /** 支付回执通知（SDK 返回后立即调用）。 */
    suspend fun payStatus(token: String, orderId: Long, channel: String): JsonObject? = try {
        request(
            method = "GET",
            path = "/api/v1/payment/$orderId/payStatus",
            headers = bizHeaders(token),
            query = mapOf("channel" to channel)
        ).optJsonObject("data")
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** 轮询支付结果，返回状态字符串（"3" 表示成功）。 */
    suspend fun lastPayStatus(token: String, orderId: Long, orderNo: String?): String? {
        val path = if (!orderNo.isNullOrBlank()) {
            "/api/v1/app/payment/0/lastPayStatus"
        } else {
            "/api/v1/app/payment/$orderId/lastPayStatus"
        }
        val query = if (!orderNo.isNullOrBlank()) {
            mapOf("category" to "102", "orderNo" to orderNo)
        } else {
            null
        }
        val data = request(
            method = "GET",
            path = path,
            headers = bizHeaders(token),
            query = query
        ).optJsonObject("data")
        return data?.optStringOrNull("status") ?: data?.optIntOrNull("status")?.toString()
    }

    /** 子账户余额（giftBalance + rechargeBalance，单位分），失败静默返回 null。 */
    suspend fun userBalance(token: String, serviceSubjectId: String?): JsonObject? {
        if (serviceSubjectId.isNullOrBlank()) return null
        return try {
            request(
                method = "GET",
                path = "/api/v1/bill/user/balance",
                headers = bizHeaders(token),
                query = mapOf("serviceSubjectId" to serviceSubjectId)
            ).optJsonObject("data")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** 平台红包额度（type=1 washer），失败静默返回 0。 */
    suspend fun redPacketTotalAmountCents(token: String): Int = try {
        val data = request(
            method = "GET",
            path = "/api/v1/redpackets/totalAmount",
            headers = bizHeaders(token),
            query = mapOf("type" to "1")
        ).optJsonObject("data")
        data?.optIntOrNull("totalAmount")
            ?: data?.optIntOrNull("amount")
            ?: 0
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        0
    }

    /** 商家可用优惠券列表，失败静默返回空列表。 */
    suspend fun couponInfo(
        token: String,
        serviceSubjectId: String?,
        deviceTypeId: Int?,
        isUsedDetergent: Boolean,
        isUsedDisinfectant: Boolean,
        wpServiceSubjectId: String?
    ): List<JsonObject> {
        if (serviceSubjectId.isNullOrBlank()) return emptyList()
        return try {
            val query = linkedMapOf(
                "serviceSubjectId" to serviceSubjectId,
                "couponType" to "4",
                "page" to "1",
                "size" to "20",
                "isUsedDetergent" to if (isUsedDetergent) "1" else "0",
                "isUsedDisinfectant" to if (isUsedDisinfectant) "1" else "0"
            )
            if (deviceTypeId != null) query["deviceTypeId"] = deviceTypeId.toString()
            if (!wpServiceSubjectId.isNullOrBlank()) query["wpServiceSubjectId"] = wpServiceSubjectId
            val json = request(
                method = "GET",
                path = "/api/v1/coupons/getCouponInfo",
                headers = bizHeaders(token),
                query = query
            )
            val arr = json.optJsonArray("data")
                ?: json.optJsonObject("data")?.optJsonArray("list")
                ?: json.optJsonObject("data")?.optJsonArray("coupons")
                ?: JsonArray()
            buildList { arr.forEachObj { add(it) } }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** 启动前检查（核验投放液与设备准备状态）。 */
    suspend fun prepareToStartForBLEAndCheckWP(token: String, orderId: Long): Boolean = try {
        val json = request(
            method = "GET",
            path = "/api/v1/app/orders/$orderId/prepareToStartForBLEAndCheckWP",
            headers = bizHeaders(token)
        )
        json.optFlexibleBool("data")
            ?: json.optJsonObject("data")?.optFlexibleBool("ready")
            ?: true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    /** 联网机型云端控制：start / selfClean / stop / continue / restart。 */
    suspend fun controlOrder(token: String, orderId: Long, action: String) {
        request(
            method = "GET",
            path = "/api/v1/orders/$orderId/control/$action",
            headers = bizHeaders(token)
        )
    }

    /** 查询自己当前进行中的订单列表。 */
    suspend fun runningOrders(token: String): List<JsonObject> {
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
    suspend fun orderDetail(token: String, orderId: Long): JsonObject? = try {
        request(
            method = "GET",
            path = "/api/v1/orders/$orderId/detail",
            headers = bizHeaders(token),
            query = mapOf("additional" to "price")
        ).optJsonObject("data")
    } catch (e: CancellationException) {
        throw e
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
