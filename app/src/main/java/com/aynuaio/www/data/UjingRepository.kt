package com.aynuaio.www.data

import com.aynuaio.www.api.forEachObj
import com.aynuaio.www.api.optIntOrNull
import com.aynuaio.www.api.optStringOrNull
import com.aynuaio.www.model.LaundryDeviceLive
import com.aynuaio.www.model.LaundryUiStatus
import com.aynuaio.www.model.SavedWasher
import com.aynuaio.www.model.UjingDeviceTypes
import com.aynuaio.www.model.UjingScanInfo
import com.aynuaio.www.model.UjingSession
import com.aynuaio.www.model.friendlyWasherName
import com.aynuaio.www.utils.PrefsHelper
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.UUID

/**
 * U净会话与常用洗衣机仓库。
 *
 * 会话凭证存入 [PrefsHelper]（复用 EncryptedSharedPreferences），
 * 常用洗衣机列表在退出登录时保留。
 */
object UjingRepository {

    fun currentSession(now: Long = System.currentTimeMillis()): UjingSession? {
        if (!PrefsHelper.isInitialized) return null
        val token = PrefsHelper.ujingToken
        if (token.isBlank()) return null
        val session = UjingSession(
            mobile = PrefsHelper.ujingMobile,
            token = token,
            savedAt = PrefsHelper.ujingTokenSavedAt
        )
        return if (session.isExpired(now)) null else session
    }

    fun hasValidSession(now: Long = System.currentTimeMillis()): Boolean =
        currentSession(now) != null

    fun saveSession(mobile: String, token: String, now: Long = System.currentTimeMillis()): Boolean {
        if (!PrefsHelper.saveUjingSession(mobile, token, now)) return false
        PrefsHelper.ujingOnboardingSkipped = false
        return true
    }

    fun clearSession() {
        if (PrefsHelper.isInitialized) {
            PrefsHelper.clearUjingSession()
        }
    }

    fun loadDevices(): List<SavedWasher> {
        if (!PrefsHelper.isInitialized) return emptyList()
        return decodeDevices(PrefsHelper.ujingSavedDevicesJson)
    }

    fun saveDevices(devices: List<SavedWasher>) {
        if (!PrefsHelper.isInitialized) return
        PrefsHelper.ujingSavedDevicesJson = encodeDevices(devices)
    }

    internal fun encodeDevices(devices: List<SavedWasher>): String {
        val arr = JsonArray()
        devices.forEach { arr.add(it.toJson()) }
        return arr.toString()
    }

    internal fun decodeDevices(raw: String): List<SavedWasher> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val el = JsonParser.parseString(raw)
            if (!el.isJsonArray) return emptyList()
            buildList {
                el.asJsonArray.forEachObj { obj ->
                    SavedWasher.fromJson(obj)?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * 扫码后自动合并入常用洗衣机列表：
     * - 按 qrCode 去重；已存在时更新最新状态与缺失的设备元数据，保留用户自定义名称。
     * - 首次扫码自动添加并置于列表前部（便于下次查看）。
     */
    internal fun mergeScannedDevice(
        existing: List<SavedWasher>,
        qrCode: String,
        scan: UjingScanInfo?,
        program: JsonObject?,
        live: LaundryDeviceLive?,
        errMsg: String?,
        now: Long = System.currentTimeMillis()
    ): Pair<List<SavedWasher>, Boolean> {
        val list = existing.toMutableList()
        val idx = list.indexOfFirst { it.qrCode == qrCode }

        val pStoreName = program?.optStringOrNull("storeName")
        val pDeviceNo = program?.optStringOrNull("deviceNo")
        val pStoreId = program?.optStringOrNull("storeId")
        val pDeviceId = program?.optStringOrNull("deviceId")
        val pTypeName = program?.optStringOrNull("deviceTypeName")
        val pModuleType = program?.optIntOrNull("moduleType")

        val fStoreName = scan?.storeName ?: pStoreName
        val fDeviceNo = scan?.deviceNo ?: pDeviceNo
        val fTypeName = UjingDeviceTypes.name(scan?.deviceTypeId, scan?.deviceTypeName ?: pTypeName)

        val status = live?.status ?: when {
            scan?.createOrderEnabled == true -> LaundryUiStatus.FREE
            scan != null -> if ((scan.orderId ?: 0L) > 0L) LaundryUiStatus.BUSY else LaundryUiStatus.UNAVAILABLE
            errMsg != null -> LaundryUiStatus.ERROR
            else -> LaundryUiStatus.UNKNOWN
        }
        val label = live?.label ?: when {
            scan?.createOrderEnabled == true -> "空闲可用"
            scan != null -> scan.reason?.takeIf { it.isNotBlank() }
                ?: if ((scan.orderId ?: 0L) > 0L) "使用中" else "当前不可用"
            errMsg != null -> errMsg
            else -> "未知状态"
        }
        val detail = live?.detail ?: fTypeName?.let { "机型：$it" }

        return if (idx >= 0) {
            val old = list[idx]
            val storeName = fStoreName ?: old.storeName
            val deviceNo = fDeviceNo ?: old.deviceNo
            val autoName = friendlyWasherName(storeName, deviceNo)
            list[idx] = old.copy(
                deviceId = scan?.deviceId ?: pDeviceId ?: old.deviceId,
                deviceNo = deviceNo,
                storeId = scan?.storeId ?: pStoreId ?: old.storeId,
                storeName = storeName,
                deviceTypeId = scan?.deviceTypeId ?: old.deviceTypeId,
                deviceTypeName = fTypeName ?: old.deviceTypeName,
                macAddress = scan?.macAddress ?: old.macAddress,
                moduleType = scan?.moduleType ?: pModuleType ?: old.moduleType,
                name = when {
                    old.customName -> old.name
                    autoName != null -> autoName
                    else -> old.name
                },
                lastStatus = status.name,
                lastLabel = label,
                lastDetail = detail,
                lastRemainSec = live?.remainSec,
                lastEndAt = live?.endAt,
                lastCheckedAt = now,
                lastOrderId = scan?.orderId ?: old.lastOrderId
            )
            list to false
        } else {
            val defaultName = friendlyWasherName(fStoreName, fDeviceNo) ?: "洗衣机 ${qrCode.takeLast(6)}"
            list.add(
                0,
                SavedWasher(
                    id = UUID.randomUUID().toString().substring(0, 8),
                    name = defaultName,
                    qrCode = qrCode,
                    deviceId = scan?.deviceId ?: pDeviceId,
                    deviceNo = fDeviceNo,
                    storeId = scan?.storeId ?: pStoreId,
                    storeName = fStoreName,
                    deviceTypeId = scan?.deviceTypeId,
                    deviceTypeName = fTypeName,
                    macAddress = scan?.macAddress,
                    moduleType = scan?.moduleType ?: pModuleType,
                    customName = false,
                    lastStatus = status.name,
                    lastLabel = label,
                    lastDetail = detail,
                    lastRemainSec = live?.remainSec,
                    lastEndAt = live?.endAt,
                    lastCheckedAt = now,
                    lastOrderId = scan?.orderId,
                    createdAt = now
                )
            )
            list to true
        }
    }
}
