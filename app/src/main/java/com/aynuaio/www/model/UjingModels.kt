package com.aynuaio.www.model

import com.aynuaio.www.api.UjingApiException
import com.aynuaio.www.api.optBooleanOrNull
import com.aynuaio.www.api.optFlexibleBool
import com.aynuaio.www.api.optIntOrNull
import com.aynuaio.www.api.optLongOrNull
import com.aynuaio.www.api.optStringOrNull
import com.google.gson.JsonObject

/** U净会话信息（与 DUT-Ujing 一致，本地默认 7 天有效期） */
data class UjingSession(
    val mobile: String,
    val token: String,
    val savedAt: Long
) {
    fun isExpired(now: Long = System.currentTimeMillis()): Boolean =
        token.isBlank() || (now - savedAt) > SESSION_TTL_MS

    companion object {
        const val SESSION_TTL_MS = 7L * 24 * 3600 * 1000L
    }
}

/** U净设备类型枚举 */
object UjingDeviceTypes {
    private val DRYER_TYPE_IDS = setOf(3, 6, 10, 13, 15)

    fun isDryer(typeId: Int?): Boolean = typeId in DRYER_TYPE_IDS

    fun name(typeId: Int?, fallback: String? = null): String? {
        if (!fallback.isNullOrBlank()) return fallback
        return when (typeId) {
            1 -> "波轮洗衣机"
            2 -> "滚筒洗衣机"
            3 -> "烘干机"
            4 -> "洗鞋机"
            6 -> "大烘干机"
            8 -> "OTT 波轮洗衣机"
            9 -> "滚筒洗衣机 10KG"
            10 -> "烘干机 9KG"
            11 -> "波轮洗衣机 6.5KG"
            12 -> "滚筒洗衣机 10KG"
            13 -> "干衣护理 10KG"
            14 -> "滚筒洗衣机 13KG"
            15 -> "烘干机 13KG"
            else -> null
        }
    }
}

/** U净订单状态码枚举 */
object UjingOrderStatus {
    fun name(status: Int?): String = when (status) {
        10 -> "已预约"
        17 -> "支付中"
        20 -> "已支付"
        21 -> "启动中"
        22 -> "筒自洁启动中"
        24 -> "投放洗涤剂中"
        29 -> "订单保护中"
        30 -> "筒自洁中"
        35 -> "筒自洁完成"
        40 -> "运行中"
        50 -> "已完成"
        51 -> "支付超时"
        52 -> "启动失败"
        53 -> "已取消"
        54 -> "超时未启动"
        60, 61 -> "故障中"
        else -> status?.let { "状态#$it" } ?: ""
    }

    /** 仅 30(筒自洁中) / 40(运行中) 且未暂停时 remainTime 才有效 */
    fun counting(status: Int?): Boolean = status == 30 || status == 40
}

/** 友好设备显示名：「门店名 #机号」优先，缺省时按可用字段降级。 */
fun friendlyWasherName(storeName: String?, deviceNo: String?, fallback: String? = null): String? {
    val s = storeName?.trim()?.takeIf { it.isNotBlank() }
    val n = deviceNo?.trim()?.takeIf { it.isNotBlank() }
    return when {
        s != null && n != null -> "$s #$n"
        s != null -> s
        n != null -> "洗衣机 #$n"
        else -> fallback
    }
}

/** 扫码结果视图 */
data class UjingScanInfo(
    val deviceId: String?,
    val macAddress: String?,
    val deviceTypeId: Int?,
    val deviceTypeName: String?,
    val storeId: String?,
    val storeName: String?,
    val deviceNo: String?,
    val online: Int?,
    val moduleType: Int? = null,
    val createOrderEnabled: Boolean?,
    val reason: String?,
    val status: Int?,
    val orderId: Long?,
    val rawJson: String? = null
) {
    companion object {
        fun from(result: JsonObject) = UjingScanInfo(
            deviceId = result.optStringOrNull("deviceId"),
            macAddress = result.optStringOrNull("macAddress"),
            deviceTypeId = result.optIntOrNull("deviceTypeId"),
            deviceTypeName = result.optStringOrNull("deviceTypeName"),
            storeId = result.optStringOrNull("storeId"),
            storeName = result.optStringOrNull("storeName"),
            deviceNo = result.optStringOrNull("deviceNo"),
            online = result.optIntOrNull("online"),
            moduleType = result.optIntOrNull("moduleType"),
            createOrderEnabled = result.optFlexibleBool("createOrderEnabled"),
            reason = result.optStringOrNull("reason"),
            status = result.optIntOrNull("status"),
            orderId = result.optLongOrNull("orderId"),
            rawJson = result.toString()
        )
    }
}

/** 订单信息（orders/running 列表项与 orders/{id}/detail 共用） */
data class UjingOrderBrief(
    val orderId: Long,
    val deviceId: String?,
    val deviceNo: String?,
    val deviceTypeId: Int?,
    val deviceTypeName: String?,
    val storeName: String?,
    val status: Int?,
    val statusRemark: String?,
    val remainTime: Int?,   // 秒
    val workTime: Int?,     // 分钟
    val isPauseStatus: Boolean?,
    val fetchedAt: Long = System.currentTimeMillis()
) {
    companion object {
        fun from(o: JsonObject, fetchedAt: Long = System.currentTimeMillis()) = UjingOrderBrief(
            orderId = o.optLongOrNull("orderId") ?: 0L,
            deviceId = o.optStringOrNull("deviceId"),
            deviceNo = o.optStringOrNull("deviceNo"),
            deviceTypeId = o.optIntOrNull("deviceTypeId"),
            deviceTypeName = o.optStringOrNull("deviceTypeName"),
            storeName = o.optStringOrNull("storeName"),
            status = o.optIntOrNull("status"),
            statusRemark = o.optStringOrNull("statusRemark"),
            remainTime = o.optIntOrNull("remainTime"),
            workTime = o.optIntOrNull("workTime"),
            isPauseStatus = o.optFlexibleBool("isPauseStatus"),
            fetchedAt = fetchedAt
        )
    }

    /** 预计结束时刻（epoch ms）；仅倒计时状态、未暂停且 remainTime > 0 时有效 */
    fun endAt(now: Long = fetchedAt): Long? =
        if (remainTime != null && remainTime > 0 && UjingOrderStatus.counting(status) && isPauseStatus != true) {
            now + remainTime * 1000L
        } else {
            null
        }

    fun title(): String =
        friendlyWasherName(storeName, deviceNo)
            ?: UjingDeviceTypes.name(deviceTypeId, deviceTypeName)
            ?: "订单 #$orderId"
}

/** 洗衣机卡片状态 */
enum class LaundryUiStatus { CHECKING, FREE, BUSY, UNAVAILABLE, ERROR, UNKNOWN }

/** 单台洗衣机的实时解析状态 */
data class LaundryDeviceLive(
    val status: LaundryUiStatus,
    val label: String,
    val detail: String?,
    val remainSec: Int?,
    val endAt: Long?,
    val checkedAt: Long,
    val scanInfo: UjingScanInfo?
)

/**
 * 洗衣机状态判定核心：
 * 1. 接口异常 -> ERROR，透出服务端原文
 * 2. createOrderEnabled == true -> FREE（空闲可用）
 * 3. createOrderEnabled == false -> 结合订单信息与 reason 区分 BUSY（占用中）与 UNAVAILABLE（不可用）
 */
object UjingStatusResolver {
    private val BUSY_KEYWORDS = listOf("使用", "占用", "运行", "工作", "自洁", "清洗", "洗涤", "他人", "有人")
    private val ACTIVE_ORDER_STATUSES = setOf(21, 22, 24, 30, 40)

    fun resolve(
        scan: UjingScanInfo?,
        scanError: UjingApiException?,
        ownOrder: UjingOrderBrief?,
        detailOrder: UjingOrderBrief?,
        now: Long
    ): LaundryDeviceLive {
        if (scanError != null) {
            val msg = scanError.message?.takeIf { it.isNotBlank() } ?: "查询失败"
            return LaundryDeviceLive(
                status = LaundryUiStatus.ERROR,
                label = msg,
                detail = if (scanError.code != 0) "错误码 ${scanError.code}" else null,
                remainSec = null,
                endAt = null,
                checkedAt = now,
                scanInfo = null
            )
        }
        val s = scan ?: return LaundryDeviceLive(
            status = LaundryUiStatus.UNKNOWN,
            label = "未知状态",
            detail = null,
            remainSec = null,
            endAt = null,
            checkedAt = now,
            scanInfo = null
        )

        if (s.createOrderEnabled == true) {
            return LaundryDeviceLive(
                status = LaundryUiStatus.FREE,
                label = "空闲可用",
                detail = UjingDeviceTypes.name(s.deviceTypeId, s.deviceTypeName)?.let { "机型：$it" },
                remainSec = null,
                endAt = null,
                checkedAt = now,
                scanInfo = s
            )
        }

        val order = ownOrder ?: detailOrder
        val reason = s.reason?.takeIf { it.isNotBlank() }
        val countingActive = order != null &&
            order.remainTime != null &&
            order.remainTime > 0 &&
            UjingOrderStatus.counting(order.status) &&
            order.isPauseStatus != true
        val remain = if (countingActive) order?.remainTime else null
        val endAt = if (countingActive) order?.endAt(now) else null

        val hasActiveOrder = order != null && order.status in ACTIVE_ORDER_STATUSES
        val busyLike = hasActiveOrder ||
            (s.orderId ?: 0L) > 0L ||
            reason?.let { r -> BUSY_KEYWORDS.any { r.contains(it) } } == true

        return if (busyLike) {
            val label = when {
                order?.isPauseStatus == true -> "已暂停"
                !order?.statusRemark.isNullOrBlank() -> order!!.statusRemark!!
                reason != null -> reason
                else -> "使用中"
            }
            LaundryDeviceLive(
                status = LaundryUiStatus.BUSY,
                label = label,
                detail = detailOf(s, order),
                remainSec = remain,
                endAt = endAt,
                checkedAt = now,
                scanInfo = s
            )
        } else {
            LaundryDeviceLive(
                status = LaundryUiStatus.UNAVAILABLE,
                label = reason ?: "当前不可用",
                detail = detailOf(s, order),
                remainSec = remain,
                endAt = endAt,
                checkedAt = now,
                scanInfo = s
            )
        }
    }

    private fun detailOf(scan: UjingScanInfo, order: UjingOrderBrief?): String? {
        val parts = mutableListOf<String>()
        UjingDeviceTypes.name(scan.deviceTypeId, scan.deviceTypeName)?.let { parts.add(it) }
        order?.status?.let { st ->
            if (order.statusRemark.isNullOrBlank()) {
                UjingOrderStatus.name(st).takeIf { it.isNotBlank() }?.let { parts.add(it) }
            }
        }
        order?.workTime?.takeIf { it > 0 }?.let { parts.add("整程约${it}分钟") }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}

/** 本地持久化的常用洗衣机条目 */
data class SavedWasher(
    val id: String,
    val name: String,
    val qrCode: String,
    val deviceId: String? = null,
    val deviceNo: String? = null,
    val storeId: String? = null,
    val storeName: String? = null,
    val deviceTypeId: Int? = null,
    val deviceTypeName: String? = null,
    val macAddress: String? = null,
    val moduleType: Int? = null,
    val customName: Boolean = false,
    val lastStatus: String? = null,
    val lastLabel: String? = null,
    val lastDetail: String? = null,
    val lastRemainSec: Int? = null,
    val lastEndAt: Long? = null,
    val lastCheckedAt: Long? = null,
    val lastOrderId: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun displayName(): String =
        if (customName) name else friendlyWasherName(storeName, deviceNo) ?: name

    fun parsedStatus(): LaundryUiStatus = runCatching {
        lastStatus?.let { LaundryUiStatus.valueOf(it) } ?: LaundryUiStatus.UNKNOWN
    }.getOrDefault(LaundryUiStatus.UNKNOWN)

    fun toJson(): JsonObject = JsonObject().apply {
        addProperty("id", id)
        addProperty("name", name)
        addProperty("qrCode", qrCode)
        deviceId?.let { addProperty("deviceId", it) }
        deviceNo?.let { addProperty("deviceNo", it) }
        storeId?.let { addProperty("storeId", it) }
        storeName?.let { addProperty("storeName", it) }
        deviceTypeId?.let { addProperty("deviceTypeId", it) }
        deviceTypeName?.let { addProperty("deviceTypeName", it) }
        macAddress?.let { addProperty("macAddress", it) }
        moduleType?.let { addProperty("moduleType", it) }
        addProperty("customName", customName)
        lastStatus?.let { addProperty("lastStatus", it) }
        lastLabel?.let { addProperty("lastLabel", it) }
        lastDetail?.let { addProperty("lastDetail", it) }
        lastRemainSec?.let { addProperty("lastRemainSec", it) }
        lastEndAt?.let { addProperty("lastEndAt", it) }
        lastCheckedAt?.let { addProperty("lastCheckedAt", it) }
        lastOrderId?.let { addProperty("lastOrderId", it) }
        addProperty("createdAt", createdAt)
    }

    companion object {
        fun fromJson(o: JsonObject): SavedWasher? {
            val id = o.optStringOrNull("id") ?: return null
            val qr = o.optStringOrNull("qrCode") ?: return null
            return SavedWasher(
                id = id,
                name = o.optStringOrNull("name") ?: "洗衣机",
                qrCode = qr,
                deviceId = o.optStringOrNull("deviceId"),
                deviceNo = o.optStringOrNull("deviceNo"),
                storeId = o.optStringOrNull("storeId"),
                storeName = o.optStringOrNull("storeName"),
                deviceTypeId = o.optIntOrNull("deviceTypeId"),
                deviceTypeName = o.optStringOrNull("deviceTypeName"),
                macAddress = o.optStringOrNull("macAddress"),
                moduleType = o.optIntOrNull("moduleType"),
                customName = o.optBooleanOrNull("customName") ?: false,
                lastStatus = o.optStringOrNull("lastStatus"),
                lastLabel = o.optStringOrNull("lastLabel"),
                lastDetail = o.optStringOrNull("lastDetail"),
                lastRemainSec = o.optIntOrNull("lastRemainSec"),
                lastEndAt = o.optLongOrNull("lastEndAt"),
                lastCheckedAt = o.optLongOrNull("lastCheckedAt"),
                lastOrderId = o.optLongOrNull("lastOrderId"),
                createdAt = o.optLongOrNull("createdAt") ?: System.currentTimeMillis()
            )
        }
    }
}
