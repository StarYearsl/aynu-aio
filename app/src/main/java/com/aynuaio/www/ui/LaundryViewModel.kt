package com.aynuaio.www.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aynuaio.www.api.UjingApi
import com.aynuaio.www.api.UjingApiException
import com.aynuaio.www.data.UjingRepository
import com.aynuaio.www.model.LaundryDeviceLive
import com.aynuaio.www.model.LaundryUiStatus
import com.aynuaio.www.model.SavedWasher
import com.aynuaio.www.model.UjingOrderBrief
import com.aynuaio.www.model.UjingScanInfo
import com.aynuaio.www.model.UjingStatusResolver
import com.aynuaio.www.model.friendlyWasherName
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「洗衣」页状态管理。
 *
 * 设计约束：
 * - 常用洗衣机默认加载上次缓存，不自动轮询；支持下拉/全部/单台手动刷新，扫码一次自动入库。
 * - 「我的订单」打开 APP 默认不查询（ordersQueried = false），仅用户手动点击查询后才请求接口。
 */
class LaundryViewModel : ViewModel() {

    private var sessionJob = SupervisorJob(viewModelScope.coroutineContext[Job])
    private fun sessionScope() = CoroutineScope(viewModelScope.coroutineContext + sessionJob)

    // ── U净账号状态 ──
    var ujingLoggedIn by mutableStateOf(UjingRepository.hasValidSession())
        private set
    var ujingMobile by mutableStateOf(UjingRepository.currentSession()?.mobile.orEmpty())
        private set

    // ── 常用洗衣机 ──
    var devices by mutableStateOf(UjingRepository.loadDevices())
        private set
    var refreshingAll by mutableStateOf(false)
        private set
    var refreshingIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var isScanningDevice by mutableStateOf(false)
        private set

    /** 扫码遇到服务端业务报错（如非营业时间）时，暂存待用户决定是否仍然加入常用 */
    var pendingErrorSave by mutableStateOf<Pair<String, String>?>(null)
        private set

    /** 扫到非 U净二维码时的提示内容 */
    var invalidQrContent by mutableStateOf<String?>(null)
        private set

    /** 未登录时触发扫码，暂存扫码内容，登录成功后自动继续 */
    private var pendingQrAfterLogin: String? = null
    var requestLoginPrompt by mutableStateOf(false)
        private set

    // ── 我的订单（默认不自动查询） ──
    var ordersQueried by mutableStateOf(false)
        private set
    var isLoadingOrders by mutableStateOf(false)
        private set
    var myOrders by mutableStateOf<List<UjingOrderBrief>>(emptyList())
        private set
    var ordersFetchedAt by mutableStateOf<Long?>(null)
        private set
    var ordersError by mutableStateOf<String?>(null)
        private set

    override fun onCleared() {
        super.onCleared()
        sessionJob.cancel()
    }

    /** 同步本地加密存储中的 U净登录态与常用设备（进入主界面或登录弹窗完成后调用）。 */
    fun syncFromStorage() {
        val session = UjingRepository.currentSession()
        ujingLoggedIn = session != null
        ujingMobile = session?.mobile.orEmpty()
        devices = UjingRepository.loadDevices()
    }

    fun onUjingLoginSuccess(onMessage: (String) -> Unit) {
        requestLoginPrompt = false
        syncFromStorage()
        ordersError = null
        val pending = pendingQrAfterLogin
        pendingQrAfterLogin = null
        if (!pending.isNullOrBlank()) {
            handleScannedQr(pending, onMessage)
        }
    }

    fun consumeLoginPrompt() {
        requestLoginPrompt = false
    }

    fun dismissInvalidQr() {
        invalidQrContent = null
    }

    fun dismissPendingErrorSave() {
        pendingErrorSave = null
    }

    /** 退出整个 APP 登录时调用：清理 U净会话与订单内存态，但保留常用洗衣机列表。 */
    fun onAppLogout() {
        sessionJob.cancel()
        sessionJob = SupervisorJob(viewModelScope.coroutineContext[Job])
        ujingLoggedIn = false
        ujingMobile = ""
        refreshingAll = false
        refreshingIds = emptySet()
        isScanningDevice = false
        pendingErrorSave = null
        invalidQrContent = null
        pendingQrAfterLogin = null
        requestLoginPrompt = false
        ordersQueried = false
        isLoadingOrders = false
        myOrders = emptyList()
        ordersFetchedAt = null
        ordersError = null
        devices = UjingRepository.loadDevices()
    }

    private fun handleTokenExpired(onMessage: (String) -> Unit) {
        UjingRepository.clearSession()
        ujingLoggedIn = false
        ujingMobile = ""
        requestLoginPrompt = true
        onMessage("U净登录已过期，请重新登录")
    }

    private fun requireToken(onMessage: (String) -> Unit, pendingQr: String? = null): String? {
        val session = UjingRepository.currentSession()
        if (session == null) {
            ujingLoggedIn = false
            ujingMobile = ""
            if (pendingQr != null) pendingQrAfterLogin = pendingQr
            requestLoginPrompt = true
            onMessage("请先登录 U净账号")
            return null
        }
        ujingLoggedIn = true
        ujingMobile = session.mobile
        return session.token
    }

    // ── 扫码与自动加入常用洗衣机 ──

    fun handleScannedQr(rawContent: String, onMessage: (String) -> Unit) {
        val qrCode = rawContent.trim()
        if (qrCode.isBlank()) return
        if (!UjingApi.isUjingQrCode(qrCode)) {
            invalidQrContent = qrCode
            return
        }
        val token = requireToken(onMessage, pendingQr = qrCode) ?: return
        if (isScanningDevice) return
        isScanningDevice = true

        sessionScope().launch {
            val now = System.currentTimeMillis()
            var scan: UjingScanInfo? = null
            var program: JsonObject? = null
            var detail: UjingOrderBrief? = null
            var apiError: UjingApiException? = null
            try {
                val raw = withContext(Dispatchers.IO) { UjingApi.scanWasherCode(token, qrCode) }
                scan = UjingScanInfo.from(raw)
                scan.deviceId?.let { did ->
                    program = withContext(Dispatchers.IO) { UjingApi.programInfo(token, did) }
                }
                val oid = scan.orderId ?: 0L
                if (scan.createOrderEnabled != true && oid > 0L) {
                    detail = withContext(Dispatchers.IO) {
                        UjingApi.orderDetail(token, oid)?.let { UjingOrderBrief.from(it, now) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: UjingApiException) {
                apiError = e
            } catch (e: Exception) {
                apiError = UjingApiException(0, friendlyNetworkError(e))
            } finally {
                isScanningDevice = false
            }

            if (apiError?.code == 401) {
                handleTokenExpired(onMessage)
                return@launch
            }
            if (apiError != null) {
                pendingErrorSave = qrCode to (apiError.message ?: "查询失败")
                return@launch
            }

            val own = myOrders.matchWasher(scan?.deviceId, scan?.deviceNo)
            val live = UjingStatusResolver.resolve(scan, null, own, detail, now)
            val (updated, added) = UjingRepository.mergeScannedDevice(
                existing = devices,
                qrCode = qrCode,
                scan = scan,
                program = program,
                live = live,
                errMsg = null,
                now = now
            )
            devices = updated
            UjingRepository.saveDevices(updated)
            onMessage(if (added) "已加入常用洗衣机" else "已更新洗衣机状态")
        }
    }

    /** 扫码返回业务异常时，用户选择「仍然加入常用」 */
    fun confirmSaveErrorDevice(onMessage: (String) -> Unit) {
        val (qrCode, errMsg) = pendingErrorSave ?: return
        pendingErrorSave = null
        val (updated, added) = UjingRepository.mergeScannedDevice(
            existing = devices,
            qrCode = qrCode,
            scan = null,
            program = null,
            live = null,
            errMsg = errMsg
        )
        devices = updated
        UjingRepository.saveDevices(updated)
        onMessage(if (added) "已加入常用洗衣机" else "已更新常用洗衣机")
    }

    // ── 常用洗衣机刷新 / 重命名 / 删除 ──

    fun refreshAllDevices(onMessage: (String) -> Unit) {
        if (refreshingAll) return
        if (devices.isEmpty()) return
        val token = requireToken(onMessage) ?: return

        refreshingAll = true
        sessionScope().launch {
            try {
                // 逐台串行刷新，避免并发轰炸 U净接口；不触发「我的订单」刷新
                for (device in devices.toList()) {
                    val expired = refreshOneInternal(token, device, onMessage)
                    if (expired) break
                }
            } finally {
                refreshingAll = false
            }
        }
    }

    fun refreshSingleDevice(deviceId: String, onMessage: (String) -> Unit) {
        if (deviceId in refreshingIds) return
        val target = devices.firstOrNull { it.id == deviceId } ?: return
        val token = requireToken(onMessage) ?: return

        sessionScope().launch {
            refreshOneInternal(token, target, onMessage)
        }
    }

    /** 返回 true 表示遇到 401 登录过期 */
    private suspend fun refreshOneInternal(
        token: String,
        device: SavedWasher,
        onMessage: (String) -> Unit
    ): Boolean {
        refreshingIds = refreshingIds + device.id
        val now = System.currentTimeMillis()
        try {
            val raw = withContext(Dispatchers.IO) { UjingApi.scanWasherCode(token, device.qrCode) }
            val scan = UjingScanInfo.from(raw)
            val own = myOrders.matchWasher(scan.deviceId ?: device.deviceId, scan.deviceNo ?: device.deviceNo)
            val oid = scan.orderId ?: 0L
            val detail = if (scan.createOrderEnabled != true && oid > 0L) {
                withContext(Dispatchers.IO) {
                    UjingApi.orderDetail(token, oid)?.let { UjingOrderBrief.from(it, now) }
                }
            } else null
            val live = UjingStatusResolver.resolve(scan, null, own, detail, now)
            applyDeviceLive(device.id, live, scan)
            return false
        } catch (e: CancellationException) {
            throw e
        } catch (e: UjingApiException) {
            if (e.code == 401) {
                handleTokenExpired(onMessage)
                return true
            }
            applyDeviceLive(device.id, UjingStatusResolver.resolve(null, e, null, null, now), null)
            return false
        } catch (e: Exception) {
            applyDeviceLive(
                device.id,
                LaundryDeviceLive(
                    status = LaundryUiStatus.ERROR,
                    label = friendlyNetworkError(e),
                    detail = null,
                    remainSec = null,
                    endAt = null,
                    checkedAt = now,
                    scanInfo = null
                ),
                null
            )
            return false
        } finally {
            refreshingIds = refreshingIds - device.id
        }
    }

    private fun applyDeviceLive(id: String, live: LaundryDeviceLive, scan: UjingScanInfo?) {
        val current = devices.toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return
        val old = current[idx]
        val storeName = scan?.storeName ?: old.storeName
        val deviceNo = scan?.deviceNo ?: old.deviceNo
        val autoName = friendlyWasherName(storeName, deviceNo)
        current[idx] = old.copy(
            deviceId = scan?.deviceId ?: old.deviceId,
            storeId = scan?.storeId ?: old.storeId,
            storeName = storeName,
            deviceNo = deviceNo,
            deviceTypeId = scan?.deviceTypeId ?: old.deviceTypeId,
            deviceTypeName = scan?.deviceTypeName ?: old.deviceTypeName,
            macAddress = scan?.macAddress ?: old.macAddress,
            name = when {
                old.customName -> old.name
                autoName != null -> autoName
                else -> old.name
            },
            lastStatus = live.status.name,
            lastLabel = live.label,
            lastDetail = live.detail,
            lastRemainSec = live.remainSec,
            lastEndAt = live.endAt,
            lastCheckedAt = live.checkedAt,
            lastOrderId = scan?.orderId ?: old.lastOrderId
        )
        devices = current
        UjingRepository.saveDevices(current)
    }

    fun renameDevice(deviceId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        val updated = devices.map { d ->
            if (d.id == deviceId) d.copy(name = trimmed, customName = true) else d
        }
        devices = updated
        UjingRepository.saveDevices(updated)
    }

    fun deleteDevice(deviceId: String) {
        val updated = devices.filterNot { it.id == deviceId }
        devices = updated
        UjingRepository.saveDevices(updated)
    }

    // ── 我的订单（严格手动点击触发查询） ──

    fun queryMyOrders(onMessage: (String) -> Unit) {
        if (isLoadingOrders) return
        val token = requireToken(onMessage) ?: return

        isLoadingOrders = true
        ordersError = null
        sessionScope().launch {
            try {
                val now = System.currentTimeMillis()
                val list = withContext(Dispatchers.IO) {
                    UjingApi.runningOrders(token).map { UjingOrderBrief.from(it, now) }
                }
                myOrders = list
                ordersFetchedAt = now
                ordersQueried = true
                ordersError = null
                enrichMatchingDevicesWithOrders(list, now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UjingApiException) {
                if (e.code == 401) {
                    handleTokenExpired(onMessage)
                } else {
                    ordersQueried = true
                    ordersError = e.message ?: "订单查询失败，请重试"
                }
            } catch (e: Exception) {
                ordersQueried = true
                ordersError = friendlyNetworkError(e)
            } finally {
                isLoadingOrders = false
            }
        }
    }

    /** 若手动查询到的进行中订单命中常用洗衣机，顺带同步其权威剩余时间缓存（不发额外网络请求）。 */
    private fun enrichMatchingDevicesWithOrders(orders: List<UjingOrderBrief>, now: Long) {
        if (orders.isEmpty() || devices.isEmpty()) return
        var changed = false
        val updated = devices.map { d ->
            val matched = orders.matchWasher(d.deviceId, d.deviceNo) ?: return@map d
            val endAt = matched.endAt(now)
            changed = true
            d.copy(
                lastStatus = LaundryUiStatus.BUSY.name,
                lastLabel = when {
                    matched.isPauseStatus == true -> "已暂停"
                    !matched.statusRemark.isNullOrBlank() -> matched.statusRemark
                    else -> "运行中"
                },
                lastRemainSec = matched.remainTime,
                lastEndAt = endAt,
                lastCheckedAt = now,
                lastOrderId = matched.orderId
            )
        }
        if (changed) {
            devices = updated
            UjingRepository.saveDevices(updated)
        }
    }

    private fun List<UjingOrderBrief>.matchWasher(deviceId: String?, deviceNo: String?): UjingOrderBrief? =
        firstOrNull {
            (!deviceId.isNullOrBlank() && it.deviceId == deviceId) ||
                (!deviceNo.isNullOrBlank() && it.deviceNo == deviceNo)
        }

    private fun friendlyNetworkError(e: Exception): String {
        val msg = e.message.orEmpty()
        return when {
            msg.contains("Unable to resolve host", ignoreCase = true) ||
                msg.contains("No address associated", ignoreCase = true) ||
                msg.contains("Network is unreachable", ignoreCase = true) ||
                msg.contains("Failed to connect", ignoreCase = true) -> "网络连接失败，请检查网络"
            msg.contains("timeout", ignoreCase = true) ||
                msg.contains("timed out", ignoreCase = true) -> "连接超时，请重试"
            msg.isNotBlank() -> msg
            else -> "请求失败，请稍后重试"
        }
    }
}
