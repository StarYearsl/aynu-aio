package com.aynuaio.www.model

import com.aynuaio.www.api.forEachObj
import com.aynuaio.www.api.optDoubleOrNull
import com.aynuaio.www.api.optFlexibleBool
import com.aynuaio.www.api.optIntOrNull
import com.aynuaio.www.api.optJsonArray
import com.aynuaio.www.api.optJsonObject
import com.aynuaio.www.api.optLongOrNull
import com.aynuaio.www.api.optStringOrNull
import com.google.gson.JsonObject
import java.net.URI
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 支付后订单取消窗口、重启解锁、详情轮询与倒计时格式化的纯规则策略。
 */
object UjingOrderActionPolicy {
    /** 21(启动中) 前 15 秒不显示取消/重新启动，满 15 秒后解锁 */
    const val STARTING_CANCEL_DELAY_MS = 15_000L

    /** 订单详情轮询间隔：5 秒 */
    const val DETAIL_POLL_INTERVAL_MS = 5_000L

    /** 待支付订单默认超时时长：3 分钟 */
    const val DEFAULT_PAY_TIMEOUT_MS = 180_000L

    private val LOCAL_DATE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

    private val LIST_CANCEL_STATUSES = setOf(10, 17, 20)
    private val POLLING_STATUSES = setOf(21, 22, 24, 29, 30, 35)
    private val TERMINAL_STATUSES = setOf(50, 51, 52, 53, 54, 60, 61)

    fun canCancelInList(status: Int?): Boolean = status in LIST_CANCEL_STATUSES

    fun canCancelInDetail(status: Int?, startingElapsedMs: Long): Boolean = when (status) {
        20, 22 -> true
        21 -> startingElapsedMs >= STARTING_CANCEL_DELAY_MS
        else -> false
    }

    fun canRestartInDetail(status: Int?, startingElapsedMs: Long): Boolean =
        status == 21 && startingElapsedMs >= STARTING_CANCEL_DELAY_MS

    /** 详情页在 21/22/24/29/30/35 每 5 秒轮询；到达 40(运行中) 或终态 50/51/52/53/54/60/61 停止轮询 */
    fun shouldPollDetail(status: Int?): Boolean = status in POLLING_STATUSES

    fun isTerminal(status: Int?): Boolean = status in TERMINAL_STATUSES

    fun parseIsoTimestampMs(raw: String?): Long? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        text.toLongOrNull()?.let { numeric ->
            return if (numeric in 1_000_000_000L..9_999_999_999L) numeric * 1000L else numeric
        }
        runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()?.let { return it }
        return runCatching {
            LocalDateTime.parse(text, LOCAL_DATE_TIME_FMT)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }.getOrNull()
    }

    /**
     * 计算收银台待支付截止时间戳（毫秒）：
     * 优先使用服务端下发的剩余秒数或过期时间；其次基于 `createTime + 3 分钟`；
     * 若字段缺失或存在明显时钟漂移则保守回退至 `nowMs + 180_000L`。
     */
    fun resolveCashierDeadlineMs(detail: UjingOrderDetail, nowMs: Long = System.currentTimeMillis()): Long {
        detail.payRemainSeconds?.takeIf { it >= 0 }?.let { sec ->
            return detail.fetchedAt + sec * 1000L
        }
        parseIsoTimestampMs(detail.expireTime)?.let { expireMs ->
            if (expireMs in (nowMs - 300_000L)..(nowMs + 3_600_000L)) {
                return expireMs
            }
        }
        parseIsoTimestampMs(detail.createTime)?.let { createMs ->
            val candidate = createMs + DEFAULT_PAY_TIMEOUT_MS
            if (candidate in (nowMs - 300_000L)..(nowMs + DEFAULT_PAY_TIMEOUT_MS + 60_000L)) {
                return candidate
            }
        }
        return nowMs + DEFAULT_PAY_TIMEOUT_MS
    }

    fun formatRemainingDuration(remainSec: Int): String {
        val safe = remainSec.coerceAtLeast(0)
        val hours = safe / 3600
        val mins = (safe % 3600) / 60
        val secs = safe % 60
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.US, "%d:%02d", mins, secs)
        }
    }
}

/**
 * U净通信模块类型：
 * 1=Nordic BLE, 2=NB, 3=2G+BLE, 4=NB+BLE, 5=Cypress BLE, 6=WiFi mesh, 7=4G
 */
object UjingModuleType {
    private val NETWORK_TYPES = setOf(2, 3, 4, 6, 7)
    private val PURE_BLE_TYPES = setOf(1, 5)

    fun isNetworkControllable(moduleType: Int?): Boolean = moduleType == null || moduleType in NETWORK_TYPES
    fun isPureBle(moduleType: Int?): Boolean = moduleType in PURE_BLE_TYPES
}

/** 格式化分（cents）为人民币显示文本（如 350 -> "3.50"） */
fun formatCents(cents: Int): String {
    val safe = cents.coerceAtLeast(0)
    return String.format(Locale.US, "%.2f", safe / 100.0)
}

data class UjingProgramNotification(
    val usageLimit: Int,
    val message: String?
) {
    val blocksOrder: Boolean get() = usageLimit == 1

    companion object {
        fun from(o: JsonObject): UjingProgramNotification = UjingProgramNotification(
            usageLimit = o.optIntOrNull("usageLimit") ?: 0,
            message = o.optStringOrNull("message")
                ?: o.optStringOrNull("content")
                ?: o.optStringOrNull("tip")
        )
    }
}

data class UjingLiquidOption(
    val id: Int,
    val name: String,
    val priceCents: Int,
    val promotionPriceCents: Int,
    val isPromotion: Boolean,
    val isDefaultChoose: Boolean
) {
    val effectivePriceCents: Int
        get() = if (isPromotion && promotionPriceCents > 0) promotionPriceCents else priceCents

    companion object {
        fun from(o: JsonObject): UjingLiquidOption? {
            val id = o.optIntOrNull("id") ?: return null
            val name = o.optStringOrNull("name") ?: "档位#$id"
            val price = o.optIntOrNull("price") ?: 0
            val promo = o.optIntOrNull("promotionPrice") ?: 0
            val isPromo = o.optFlexibleBool("isPromotion") ?: false
            val isDefault = o.optFlexibleBool("isDefaultChoose") ?: false
            return UjingLiquidOption(id, name, price, promo, isPromo, isDefault)
        }
    }
}

data class UjingLiquidFeature(
    val key: String, // wp_detergentGearId / wp_disinfectantGearId
    val name: String,
    val status: Int, // 1/2 正常，3 缺液，4 异常
    val tip: String?,
    val options: List<UjingLiquidOption>
) {
    val isUnavailable: Boolean get() = status == 3 || status == 4 || options.isEmpty()

    val unavailableReason: String?
        get() = when (status) {
            3 -> "已缺液"
            4 -> "异常"
            else -> if (options.isEmpty()) "不可用" else null
        }

    companion object {
        const val KEY_DETERGENT = "wp_detergentGearId"
        const val KEY_DISINFECTANT = "wp_disinfectantGearId"

        fun from(o: JsonObject): UjingLiquidFeature? {
            val key = o.optStringOrNull("key") ?: return null
            val name = o.optStringOrNull("name") ?: when (key) {
                KEY_DETERGENT -> "洗衣液"
                KEY_DISINFECTANT -> "除菌液"
                else -> key
            }
            val status = o.optIntOrNull("status") ?: 1
            val tip = o.optStringOrNull("tip")
            val opts = buildList {
                o.optJsonArray("options")?.forEachObj { UjingLiquidOption.from(it)?.let(::add) }
            }
            return UjingLiquidFeature(key, name, status, tip, opts)
        }
    }
}

data class UjingAdditionOption(
    val id: Int,
    val name: String,
    val priceCents: Int,
    val promotionPriceCents: Int,
    val isPromotion: Boolean,
    val isDefaultChoose: Boolean
) {
    val effectivePriceCents: Int
        get() = if (isPromotion && promotionPriceCents > 0) promotionPriceCents else priceCents

    companion object {
        fun from(o: JsonObject): UjingAdditionOption? {
            val id = o.optIntOrNull("id") ?: return null
            val name = o.optStringOrNull("name") ?: "选项#$id"
            val price = o.optIntOrNull("price") ?: 0
            val promo = o.optIntOrNull("promotionPrice") ?: 0
            val isPromo = o.optFlexibleBool("isPromotion") ?: (promo in 1 until price)
            val isDefault = o.optFlexibleBool("isDefaultChoose") ?: (o.optFlexibleBool("isDefault") ?: false)
            return UjingAdditionOption(id, name, price, promo, isPromo, isDefault)
        }
    }
}

data class UjingAdditionParam(
    val key: String, // washTemperatureId / selfCleanId / UVDisinfectId / autoLaunchGearId
    val title: String,
    val tip: String?,
    val options: List<UjingAdditionOption>
) {
    companion object {
        fun from(o: JsonObject): UjingAdditionParam? {
            val key = o.optStringOrNull("key") ?: return null
            val title = o.optStringOrNull("title") ?: o.optStringOrNull("name") ?: when (key) {
                "washTemperatureId" -> "水温"
                "selfCleanId" -> "筒自洁"
                "UVDisinfectId" -> "UV杀菌"
                "autoLaunchGearId" -> "自助投放"
                else -> key
            }
            val tip = o.optStringOrNull("tip")
            val opts = buildList {
                o.optJsonArray("options")?.forEachObj { UjingAdditionOption.from(it)?.let(::add) }
            }
            if (opts.isEmpty()) return null
            return UjingAdditionParam(key, title, tip, opts)
        }
    }
}

data class UjingDryTimeOption(
    val minutes: Int,
    val priceCents: Int? = null
) {
    val dryTimeParam: Int get() = (minutes / 10).coerceAtLeast(1)
}

data class UjingWashModel(
    val workModelId: Int,
    val workModelName: String,
    val timeMinutes: Int,
    val basePriceCents: Int,
    val promotionPriceCents: Int,
    val isPromotion: Boolean,
    val isDefault: Boolean,
    val hide: Boolean,
    val tags: List<String>,
    val liquidFeatures: List<UjingLiquidFeature>,
    val additionParams: List<UjingAdditionParam>,
    val dryTimeOptions: List<UjingDryTimeOption>
) {
    val effectivePriceCents: Int
        get() = if (isPromotion && promotionPriceCents > 0) promotionPriceCents else basePriceCents

    val isSpinOnly: Boolean get() = workModelName.contains("脱水")

    companion object {
        fun from(o: JsonObject): UjingWashModel? {
            val id = o.optIntOrNull("workModelId") ?: return null
            val name = o.optStringOrNull("workModelName") ?: o.optStringOrNull("name") ?: "程序#$id"
            val time = o.optIntOrNull("time") ?: 0
            val basePrice = o.optIntOrNull("basePrice") ?: 0
            val promoPrice = o.optIntOrNull("promotionPrice") ?: 0
            val isPromo = o.optFlexibleBool("isPromotion") ?: false
            val isDefault = o.optFlexibleBool("isDefault") ?: false
            val hide = o.optFlexibleBool("hide") ?: false
            val tags = buildList {
                o.optJsonArray("tags")?.forEach { el ->
                    if (el != null && el.isJsonPrimitive) {
                        runCatching { el.asString }.getOrNull()?.takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            val liquids = buildList {
                o.optJsonObject("additionDevices")
                    ?.optJsonArray("washingPartnerFeature")
                    ?.forEachObj { UjingLiquidFeature.from(it)?.let(::add) }
            }
            val params = buildList {
                o.optJsonArray("additionParams")?.forEachObj { UjingAdditionParam.from(it)?.let(::add) }
            }
            val dryOpts = buildList {
                val arr = o.optJsonObject("additionDryTime")?.optJsonArray("options")
                if (arr != null) {
                    for (el in arr) {
                        if (el == null || el.isJsonNull) continue
                        if (el.isJsonPrimitive) {
                            val m = runCatching { el.asInt }.getOrNull()
                            if (m != null && m > 0) add(UjingDryTimeOption(m))
                        } else if (el.isJsonObject) {
                            val obj = el.asJsonObject
                            val m = obj.optIntOrNull("time")
                                ?: obj.optIntOrNull("minutes")
                                ?: obj.optIntOrNull("value")
                                ?: obj.optIntOrNull("id")
                            val p = obj.optIntOrNull("promotionPrice")?.takeIf { it > 0 }
                                ?: obj.optIntOrNull("price")
                            if (m != null && m > 0) add(UjingDryTimeOption(m, p))
                        }
                    }
                }
            }
            return UjingWashModel(
                workModelId = id,
                workModelName = name,
                timeMinutes = time,
                basePriceCents = basePrice,
                promotionPriceCents = promoPrice,
                isPromotion = isPromo,
                isDefault = isDefault,
                hide = hide,
                tags = tags,
                liquidFeatures = liquids,
                additionParams = params,
                dryTimeOptions = dryOpts
            )
        }
    }
}

data class UjingProgramInfo(
    val deviceId: String,
    val deviceNo: String?,
    val deviceTypeId: Int,
    val deviceTypeName: String?,
    val type: Int,
    val moduleType: Int?,
    val storeId: String,
    val storeName: String?,
    val serviceSubjectId: String?,
    val serviceSubjectName: String?,
    val isForceDetergent: Boolean,
    val isForceDisinfectant: Boolean,
    val isOpenDoubleExposure: Boolean,
    val isWashTemperatureEnable: Boolean,
    val notification: UjingProgramNotification?,
    val models: List<UjingWashModel>
) {
    val isDryer: Boolean get() = UjingDeviceTypes.isDryer(deviceTypeId)

    fun displayTitle(): String =
        friendlyWasherName(storeName, deviceNo)
            ?: UjingDeviceTypes.name(deviceTypeId, deviceTypeName)
            ?: "洗衣机"

    companion object {
        fun from(o: JsonObject, fallbackDeviceId: String = "", fallbackStoreId: String = ""): UjingProgramInfo {
            val models = buildList {
                o.optJsonArray("deviceWashModel")?.forEachObj { UjingWashModel.from(it)?.let(::add) }
            }
            return UjingProgramInfo(
                deviceId = o.optStringOrNull("deviceId") ?: fallbackDeviceId,
                deviceNo = o.optStringOrNull("deviceNo"),
                deviceTypeId = o.optIntOrNull("deviceTypeId") ?: 2,
                deviceTypeName = o.optStringOrNull("deviceTypeName"),
                type = o.optIntOrNull("type") ?: 1,
                moduleType = o.optIntOrNull("moduleType"),
                storeId = o.optStringOrNull("storeId") ?: fallbackStoreId,
                storeName = o.optStringOrNull("storeName"),
                serviceSubjectId = o.optStringOrNull("serviceSubjectId"),
                serviceSubjectName = o.optStringOrNull("serviceSubjectName"),
                isForceDetergent = o.optFlexibleBool("isForceDetergent") ?: false,
                isForceDisinfectant = o.optFlexibleBool("isForceDisinfectant") ?: false,
                isOpenDoubleExposure = o.optFlexibleBool("isOpenDoubleExposure") ?: false,
                isWashTemperatureEnable = o.optFlexibleBool("isWashTemperatureEnable") ?: false,
                notification = o.optJsonObject("notification")?.let(UjingProgramNotification::from),
                models = models
            )
        }
    }
}

data class UjingWpProgram(
    val type: Int, // 1=洗衣液, 2/3=除菌液
    val name: String?,
    val isSelected: Boolean,
    val status: Int
) {
    companion object {
        fun from(o: JsonObject): UjingWpProgram = UjingWpProgram(
            type = o.optIntOrNull("type") ?: 0,
            name = o.optStringOrNull("name") ?: o.optStringOrNull("gearName"),
            isSelected = o.optFlexibleBool("isSelected") ?: true,
            status = o.optIntOrNull("status") ?: 0
        )
    }
}

data class UjingWpOrder(
    val totalPriceCents: Int, // 单位：分
    val orderNo: String?,
    val serviceSubjectId: String?,
    val programs: List<UjingWpProgram>
) {
    companion object {
        fun from(o: JsonObject): UjingWpOrder = UjingWpOrder(
            totalPriceCents = o.optIntOrNull("totalPrice") ?: 0,
            orderNo = o.optStringOrNull("orderNo"),
            serviceSubjectId = o.optStringOrNull("serviceSubjectId"),
            programs = buildList {
                o.optJsonArray("programs")?.forEachObj { add(UjingWpProgram.from(it)) }
            }
        )
    }
}

/** 订单详情（含元/分金额换算、投放液子单、状态与剩余时间） */
data class UjingOrderDetail(
    val orderId: Long,
    val orderNo: String?,
    val deviceId: String?,
    val deviceNo: String?,
    val deviceTypeId: Int?,
    val deviceTypeName: String?,
    val storeName: String?,
    val serviceSubjectId: String?,
    val macAddress: String?,
    val moduleType: Int?,
    val status: Int?,
    val statusRemark: String?,
    val payFlag: Int?,
    val payPriceYuan: Double, // 洗衣本体价格（单位：元）
    val wpOrder: UjingWpOrder?, // 投放液子订单（单位：分）
    val workTime: Int?,
    val remainTime: Int?,
    val isPauseStatus: Boolean?,
    val cycle: String?,
    val startTime: String? = null,
    val userClickWashStartTime: String? = null,
    val createTime: String? = null,
    val expireTime: String? = null,
    val payRemainSeconds: Int? = null,
    val fetchedAt: Long = System.currentTimeMillis()
) {
    val washPriceCents: Int get() = (payPriceYuan * 100.0).roundToInt().coerceAtLeast(0)
    val liquidPriceCents: Int get() = (wpOrder?.totalPriceCents ?: 0).coerceAtLeast(0)

    /** 收银台总价（分）= 洗衣（元 * 100）+ 投放液（分） */
    val totalPriceCents: Int get() = washPriceCents + liquidPriceCents

    fun title(): String =
        friendlyWasherName(storeName, deviceNo)
            ?: UjingDeviceTypes.name(deviceTypeId, deviceTypeName)
            ?: "订单 #$orderId"

    fun endAt(now: Long = fetchedAt): Long? =
        if (remainTime != null && remainTime > 0 && UjingOrderStatus.counting(status) && isPauseStatus != true) {
            now + remainTime * 1000L
        } else null

    companion object {
        fun from(o: JsonObject, fallbackOrderId: Long = 0L, fetchedAt: Long = System.currentTimeMillis()): UjingOrderDetail =
            UjingOrderDetail(
                orderId = o.optLongOrNull("orderId") ?: fallbackOrderId,
                orderNo = o.optStringOrNull("orderNo"),
                deviceId = o.optStringOrNull("deviceId"),
                deviceNo = o.optStringOrNull("deviceNo"),
                deviceTypeId = o.optIntOrNull("deviceTypeId"),
                deviceTypeName = o.optStringOrNull("deviceTypeName"),
                storeName = o.optStringOrNull("storeName"),
                serviceSubjectId = o.optStringOrNull("serviceSubjectId"),
                macAddress = o.optStringOrNull("macAddress"),
                moduleType = o.optIntOrNull("moduleType"),
                status = o.optIntOrNull("status"),
                statusRemark = o.optStringOrNull("statusRemark"),
                payFlag = o.optIntOrNull("payFlag"),
                payPriceYuan = o.optDoubleOrNull("payPrice") ?: 0.0,
                wpOrder = o.optJsonObject("wp_order")?.let(UjingWpOrder::from),
                workTime = o.optIntOrNull("workTime"),
                remainTime = o.optIntOrNull("remainTime"),
                isPauseStatus = o.optFlexibleBool("isPauseStatus"),
                cycle = o.optStringOrNull("cycle"),
                startTime = o.optStringOrNull("startTime") ?: o.optStringOrNull("washStartTime"),
                userClickWashStartTime = o.optStringOrNull("userClickWashStartTime"),
                createTime = o.optStringOrNull("createTime")
                    ?: o.optStringOrNull("createdAt")
                    ?: o.optStringOrNull("gmtCreate"),
                expireTime = o.optStringOrNull("payExpireTime")
                    ?: o.optStringOrNull("expireTime")
                    ?: o.optStringOrNull("payDeadline"),
                payRemainSeconds = o.optIntOrNull("payRemainTime") ?: o.optIntOrNull("remainPayTime"),
                fetchedAt = fetchedAt
            )
    }
}

data class UjingPaymentChannel(
    val channel: String,
    val name: String,
    val isDefault: Boolean,
    val isRecommended: Boolean,
    val needUpgrade: Boolean,
    val branchType: Int,
    val jumpUrl: String?,
    val noSupportCoupon: Boolean,
    val noSupportRedPacket: Boolean,
    val paymentSigned: Int,
    val isPaymentSignAgree: Boolean,
    val jumpToAliMini: Boolean
) {
    val isAlipay: Boolean get() = channel.equals("alipay", true) || channel.equals("alipayF2F", true)
    val isSupportedInClient: Boolean get() = !needUpgrade && isAlipay

    companion object {
        fun from(o: JsonObject): UjingPaymentChannel? {
            val ch = o.optStringOrNull("channel") ?: return null
            val name = o.optStringOrNull("name") ?: ch
            return UjingPaymentChannel(
                channel = ch,
                name = name,
                isDefault = o.optFlexibleBool("isDefault") ?: false,
                isRecommended = o.optFlexibleBool("isRecommended") ?: false,
                needUpgrade = o.optFlexibleBool("needUpgrade") ?: false,
                branchType = o.optIntOrNull("branchType") ?: 0,
                jumpUrl = o.optStringOrNull("jumpURL"),
                noSupportCoupon = o.optFlexibleBool("noSupportCoupon") ?: false,
                noSupportRedPacket = o.optFlexibleBool("noSupportRedPacket") ?: false,
                paymentSigned = o.optIntOrNull("paymentSigned") ?: 0,
                isPaymentSignAgree = o.optFlexibleBool("isPaymentSignAgreen") ?: false,
                jumpToAliMini = o.optFlexibleBool("jumpToAliMini") ?: false
            )
        }
    }
}

data class UjingPaymentArguments(
    val channel: String,
    val orderNo: String?,
    val skipPay: Boolean,
    val jumpToQuery: Boolean,
    val alipayOrderInfo: String?,
    val payUrl: String?,
    val tradeNo: String? = null,
    val payloadSummary: String = ""
) {
    companion object {
        private val PREFERRED_URL_KEYS = listOf(
            "jumpURL", "jumpUrl", "payUrl", "payURL",
            "h5Url", "h5_url", "url",
            "qrCode", "qr_code", "codeUrl", "code_url",
            "cashierUrl", "redirectUrl", "alipayUrl", "mwebUrl", "link"
        )

        private fun String.isSchemeOrHttpUrl(): Boolean =
            startsWith("alipays://", ignoreCase = true) ||
                startsWith("intent://", ignoreCase = true) ||
                startsWith("http://", ignoreCase = true) ||
                startsWith("https://", ignoreCase = true)

        private fun findPreferredUrl(obj: JsonObject?): String? {
            if (obj == null) return null
            for (k in PREFERRED_URL_KEYS) {
                val v = obj.optStringOrNull(k)?.trim()
                if (!v.isNullOrEmpty() && v.isSchemeOrHttpUrl()) return v
            }
            return null
        }

        private val TRUSTED_PAY_HOSTS = listOf(
            "alipay.com",
            "alipaydev.com",
            "ujing.online",
            "ujing.com.cn"
        )

        private fun String.isTrustedHttpsPayUrl(): Boolean {
            val uri = runCatching { URI(this) }.getOrNull() ?: return false
            if (!uri.scheme.equals("https", ignoreCase = true)) return false
            val host = uri.host?.lowercase(Locale.ROOT) ?: return false
            return TRUSTED_PAY_HOSTS.any { allowed -> host == allowed || host.endsWith(".$allowed") }
        }

        /**
         * 仅在 `payInfo` 对象内部做兜底扫描（不盲扫顶层 `data`，避免误抓帮助文档/图标/广告链接），
         * 且只接受 `alipays://`、`intent://` 或受信任支付域名的 `https://` 地址。
         */
        private fun scanSafePayInfoUrl(obj: JsonObject?, depth: Int = 0): String? {
            if (obj == null || depth > 2) return null
            var httpsFallback: String? = null
            for ((_, el) in obj.entrySet()) {
                if (el == null || el.isJsonNull) continue
                if (el.isJsonPrimitive && el.asJsonPrimitive.isString) {
                    val s = el.asString.trim()
                    if (s.startsWith("alipays://", true) || s.startsWith("intent://", true)) return s
                    if (httpsFallback == null && s.isTrustedHttpsPayUrl()) {
                        httpsFallback = s
                    }
                } else if (el.isJsonObject) {
                    val nested = scanSafePayInfoUrl(el.asJsonObject, depth + 1)
                    if (nested != null) {
                        if (nested.startsWith("alipays://", true) || nested.startsWith("intent://", true)) return nested
                        if (httpsFallback == null) httpsFallback = nested
                    }
                }
            }
            return httpsFallback
        }

        private fun summarizeElement(obj: JsonObject?): String {
            if (obj == null) return "null"
            return obj.entrySet().joinToString(",", "{", "}") { (k, el) ->
                val desc = when {
                    el == null || el.isJsonNull -> "null"
                    el.isJsonObject -> "obj(${el.asJsonObject.keySet().joinToString("|")})"
                    el.isJsonArray -> "arr(${el.asJsonArray.size()})"
                    el.isJsonPrimitive && el.asJsonPrimitive.isString -> {
                        val s = el.asString.trim()
                        if (s.isSchemeOrHttpUrl()) {
                            val hostPart = s.substringBefore('?').take(48)
                            "url($hostPart)"
                        } else {
                            "str(len=${s.length})"
                        }
                    }
                    else -> el.toString().take(16)
                }
                "$k:$desc"
            }
        }

        fun from(data: JsonObject, fallbackChannel: String): UjingPaymentArguments {
            val payInfoObj = data.optJsonObject("payInfo")
            val payInfoStr = data.optStringOrNull("payInfo")?.trim()
            val payload = payInfoObj ?: data

            val urlFromPayInfoStr = payInfoStr?.takeIf { it.isSchemeOrHttpUrl() }
            val payUrl = urlFromPayInfoStr
                ?: findPreferredUrl(payInfoObj)
                ?: findPreferredUrl(data)
                ?: scanSafePayInfoUrl(payInfoObj)

            val orderInfo = payInfoObj?.optStringOrNull("orderInfo")
                ?: data.optStringOrNull("orderInfo")
                ?: payInfoStr?.takeIf { !it.isSchemeOrHttpUrl() && it.contains("=") }

            val tradeNo = payload.optStringOrNull("trade_no")
                ?: payload.optStringOrNull("tradeNo")
                ?: data.optStringOrNull("trade_no")
                ?: data.optStringOrNull("tradeNo")

            return UjingPaymentArguments(
                channel = data.optStringOrNull("channel") ?: fallbackChannel,
                orderNo = data.optStringOrNull("orderNo"),
                skipPay = data.optFlexibleBool("skipPay") ?: false,
                jumpToQuery = data.optFlexibleBool("jumpToQuery") ?: false,
                alipayOrderInfo = orderInfo,
                payUrl = payUrl,
                tradeNo = tradeNo,
                payloadSummary = summarizeElement(data)
            )
        }
    }
}

data class UjingBalanceInfo(
    val giftBalanceCents: Int,
    val rechargeBalanceCents: Int
) {
    val totalCents: Int get() = (giftBalanceCents + rechargeBalanceCents).coerceAtLeast(0)

    companion object {
        fun from(o: JsonObject): UjingBalanceInfo = UjingBalanceInfo(
            giftBalanceCents = o.optIntOrNull("giftBalance") ?: 0,
            rechargeBalanceCents = o.optIntOrNull("rechargeBalance") ?: 0
        )
    }
}

data class UjingCoupon(
    val code: String,
    val name: String,
    val discountCents: Int
) {
    companion object {
        fun from(o: JsonObject): UjingCoupon? {
            val code = o.optStringOrNull("code") ?: o.optStringOrNull("couponId") ?: return null
            val name = o.optStringOrNull("name") ?: o.optStringOrNull("title") ?: "优惠券"
            val amount = o.optIntOrNull("amount")
                ?: o.optIntOrNull("discountAmount")
                ?: o.optDoubleOrNull("price")?.let { (it * 100.0).roundToInt() }
                ?: 0
            return UjingCoupon(code, name, amount.coerceAtLeast(0))
        }
    }
}
