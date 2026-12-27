package com.aynuaio.www.ui

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aynuaio.www.api.UjingApi
import com.aynuaio.www.api.UjingApiException
import com.aynuaio.www.api.forEachObj
import com.aynuaio.www.api.optJsonArray
import com.aynuaio.www.data.UjingRepository
import com.aynuaio.www.model.LaundryDeviceLive
import com.aynuaio.www.model.LaundryUiStatus
import com.aynuaio.www.model.SavedWasher
import com.aynuaio.www.model.UjingAdditionOption
import com.aynuaio.www.model.UjingAdditionParam
import com.aynuaio.www.model.UjingBalanceInfo
import com.aynuaio.www.model.UjingCoupon
import com.aynuaio.www.model.UjingLiquidFeature
import com.aynuaio.www.model.UjingLiquidOption
import com.aynuaio.www.model.UjingModuleType
import com.aynuaio.www.model.UjingOrderActionPolicy
import com.aynuaio.www.model.UjingOrderBrief
import com.aynuaio.www.model.UjingOrderDetail
import com.aynuaio.www.model.UjingOrderPlanner
import com.aynuaio.www.model.UjingOrderSelection
import com.aynuaio.www.model.UjingOrderStatus
import com.aynuaio.www.model.UjingPaymentArguments
import com.aynuaio.www.model.UjingPaymentChannel
import com.aynuaio.www.model.UjingProgramInfo
import com.aynuaio.www.model.UjingScanInfo
import com.aynuaio.www.model.UjingStatusResolver
import com.aynuaio.www.model.UjingWashModel
import com.aynuaio.www.model.friendlyWasherName
import com.aynuaio.www.model.matchWasher
import com.aynuaio.www.utils.AlipayPayResult
import com.aynuaio.www.utils.AppLogger
import com.aynuaio.www.utils.PaymentUrlPolicy
import com.aynuaio.www.utils.UjingAlipayBridge
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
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

    // ── U净账号状态（通过 init -> Dispatchers.IO 异步加载，避免冷启动首帧主线程解密与 JSON 解析） ──
    var storageLoaded by mutableStateOf(false)
        private set
    var ujingLoggedIn by mutableStateOf(false)
        private set
    var ujingMobile by mutableStateOf("")
        private set

    // ── 常用洗衣机 ──
    var devices by mutableStateOf<List<SavedWasher>>(emptyList())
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

    // ── 下单 / 支付 / 启动全流程状态机 ──
    sealed interface OrderFlowState {
        data object Idle : OrderFlowState
        data class Loading(val title: String) : OrderFlowState
        data class SelectingProgram(
            val info: UjingProgramInfo,
            val selection: UjingOrderSelection,
            val submitting: Boolean = false,
            val error: String? = null
        ) : OrderFlowState

        data class Cashier(
            val detail: UjingOrderDetail,
            val channels: List<UjingPaymentChannel>,
            val selectedChannel: UjingPaymentChannel?,
            val balance: UjingBalanceInfo?,
            val redPacketCents: Int,
            val useRedPacket: Boolean,
            val coupons: List<UjingCoupon>,
            val selectedCoupon: UjingCoupon?,
            val deadlineMs: Long,
            val activeChannel: String? = null,
            val activeOrderNo: String? = null,
            val paying: Boolean = false,
            val polling: Boolean = false,
            val cancelling: Boolean = false,
            val error: String? = null
        ) : OrderFlowState

        data class ReadyToStart(
            val detail: UjingOrderDetail,
            val starting: Boolean = false,
            val cancelling: Boolean = false,
            val error: String? = null
        ) : OrderFlowState

        data class Running(
            val detail: UjingOrderDetail,
            val startingSinceMs: Long? = null,
            val autoPolling: Boolean = false,
            val busyAction: Boolean = false,
            val error: String? = null
        ) : OrderFlowState

        data class Failed(
            val title: String,
            val message: String
        ) : OrderFlowState
    }

    var orderFlow by mutableStateOf<OrderFlowState>(OrderFlowState.Idle)
        private set
    data class PayRedirectConfirmation(val targetHost: String, internal val decision: CompletableDeferred<Boolean>)
    var payRedirectConfirmation by mutableStateOf<PayRedirectConfirmation?>(null)
        private set
    private var orderFlowJob: Job? = null
    private var detailPollJob: Job? = null
    private var paymentPoller: UjingPaymentPoller? = null
    private var syncStorageJob: Job? = null
    private var saveDevicesJob: Job? = null
    private var devicesMutationVersion: Long = 0L
    var controllingOrderIds by mutableStateOf<Set<Long>>(emptySet())
        private set

    init {
        syncFromStorageAsync()
    }

    override fun onCleared() {
        super.onCleared()
        paymentPoller?.close()
        paymentPoller = null
        sessionJob.cancel()
    }

    /** 统一在主线程提交设备列表变更并串行异步落盘，避免主线程 AES 加密写盘与覆盖竞态。 */
    private fun commitDevices(updated: List<SavedWasher>) {
        devicesMutationVersion++
        devices = updated
        val snapshot = updated.toList()
        val previousSave = saveDevicesJob
        saveDevicesJob = viewModelScope.launch(Dispatchers.IO) {
            previousSave?.join()
            UjingRepository.saveDevices(snapshot)
        }
    }

    private fun resetOrderFlowJobs() {
        payRedirectConfirmation?.decision?.complete(false)
        payRedirectConfirmation = null
        orderFlowJob?.cancel()
        orderFlowJob = null
        paymentPoller?.close()
        paymentPoller = null
        detailPollJob?.cancel()
        detailPollJob = null
    }

    fun resolvePayRedirectConfirmation(confirmed: Boolean) {
        payRedirectConfirmation?.decision?.complete(confirmed)
    }

    private suspend fun confirmPayRedirect(targetHost: String): Boolean {
        val pending = PayRedirectConfirmation(targetHost, CompletableDeferred())
        payRedirectConfirmation = pending
        return try {
            pending.decision.await()
        } finally {
            if (payRedirectConfirmation === pending) payRedirectConfirmation = null
        }
    }

    /** 同步本地加密存储中的 U净登录态与常用设备（进入主界面或登录弹窗完成后调用）。 */
    fun syncFromStorage() {
        val session = UjingRepository.currentSession()
        val logged = session != null
        val mobile = session?.mobile.orEmpty()
        val loaded = UjingRepository.loadDevices()
        if (ujingLoggedIn != logged) ujingLoggedIn = logged
        if (ujingMobile != mobile) ujingMobile = mobile
        if (devices != loaded) devices = loaded
        storageLoaded = true
    }

    /** 后台线程同步本地加密存储，避免冷启动或切页时在主线程触发 AES 解密与 JSON 解析。 */
    fun syncFromStorageAsync() {
        val versionBefore = devicesMutationVersion
        syncStorageJob?.cancel()
        syncStorageJob = sessionScope().launch {
            saveDevicesJob?.join()
            val (session, loaded) = withContext(Dispatchers.IO) {
                UjingRepository.currentSession() to UjingRepository.loadDevices()
            }
            val logged = session != null
            val mobile = session?.mobile.orEmpty()
            if (ujingLoggedIn != logged) ujingLoggedIn = logged
            if (ujingMobile != mobile) ujingMobile = mobile
            if (devicesMutationVersion == versionBefore && devices != loaded) {
                devices = loaded
            }
            storageLoaded = true
        }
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
        syncStorageJob = null
        resetOrderFlowJobs()
        orderFlow = OrderFlowState.Idle
        controllingOrderIds = emptySet()
        syncFromStorageAsync()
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

            val own = myOrders.matchWasher(scan?.deviceId, scan?.storeName, scan?.deviceNo)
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
            commitDevices(updated)
            onMessage(if (added) "已加入常用洗衣机" else "已更新洗衣机状态")
            if (scan?.createOrderEnabled == true && program != null) {
                openProgramFromRaw(
                    rawProgram = program,
                    fallbackDeviceId = scan.deviceId.orEmpty(),
                    fallbackStoreId = scan.storeId.orEmpty()
                )
            }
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
        commitDevices(updated)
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
            val own = myOrders.matchWasher(
                deviceId = scan.deviceId ?: device.deviceId,
                storeName = scan.storeName ?: device.storeName,
                deviceNo = scan.deviceNo ?: device.deviceNo
            )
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
            moduleType = scan?.moduleType ?: old.moduleType,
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
        commitDevices(current)
    }

    fun renameDevice(deviceId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        val updated = devices.map { d ->
            if (d.id == deviceId) d.copy(name = trimmed, customName = true) else d
        }
        commitDevices(updated)
    }

    fun deleteDevice(deviceId: String) {
        val updated = devices.filterNot { it.id == deviceId }
        commitDevices(updated)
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
            val matched = orders.matchWasher(d.deviceId, d.storeName, d.deviceNo) ?: return@map d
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
            commitDevices(updated)
        }
    }

    // ── 下单 / 支付 / 启动全流程操作 ──

    fun dismissOrderFlow() {
        resetOrderFlowJobs()
        orderFlow = OrderFlowState.Idle
    }

    private fun openProgramFromRaw(
        rawProgram: JsonObject,
        fallbackDeviceId: String,
        fallbackStoreId: String
    ) {
        resetOrderFlowJobs()
        val info = UjingProgramInfo.from(rawProgram, fallbackDeviceId, fallbackStoreId)
        if (info.notification?.blocksOrder == true) {
            orderFlow = OrderFlowState.Failed(
                title = info.displayTitle(),
                message = info.notification.message ?: "当前设备暂不支持下单"
            )
            return
        }
        val initial = UjingOrderPlanner.initialSelection(info)
        if (initial == null) {
            orderFlow = OrderFlowState.Failed(
                title = info.displayTitle(),
                message = "未获取到可用的洗衣程序"
            )
            return
        }
        orderFlow = OrderFlowState.SelectingProgram(info = info, selection = initial)
    }

    /** 点击常用洗衣机卡片的「下单」按钮进入流程（先实时核验设备是否空闲并拉取最新程序配置）。 */
    fun openOrderFlowForDevice(device: SavedWasher, onMessage: (String) -> Unit) {
        val token = requireToken(onMessage) ?: return
        resetOrderFlowJobs()
        orderFlow = OrderFlowState.Loading("加载程序配置…")
        orderFlowJob = sessionScope().launch {
            try {
                val now = System.currentTimeMillis()
                val rawScan = withContext(Dispatchers.IO) { UjingApi.scanWasherCode(token, device.qrCode) }
                val scan = UjingScanInfo.from(rawScan)
                val live = UjingStatusResolver.resolve(
                    scan = scan,
                    scanError = null,
                    ownOrder = myOrders.matchWasher(
                        deviceId = scan.deviceId ?: device.deviceId,
                        storeName = scan.storeName ?: device.storeName,
                        deviceNo = scan.deviceNo ?: device.deviceNo
                    ),
                    detailOrder = null,
                    now = now
                )
                applyDeviceLive(device.id, live, scan)

                if (scan.createOrderEnabled != true) {
                    val reason = scan.reason?.takeIf { it.isNotBlank() } ?: live.label
                    orderFlow = OrderFlowState.Failed(device.displayName(), reason)
                    return@launch
                }
                val deviceId = scan.deviceId ?: device.deviceId
                if (deviceId.isNullOrBlank()) {
                    orderFlow = OrderFlowState.Failed(device.displayName(), "缺少设备 ID，请重新扫码")
                    return@launch
                }
                val rawProgram = withContext(Dispatchers.IO) { UjingApi.programInfoStrict(token, deviceId) }
                openProgramFromRaw(
                    rawProgram = rawProgram,
                    fallbackDeviceId = deviceId,
                    fallbackStoreId = scan.storeId ?: device.storeId.orEmpty()
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: UjingApiException) {
                if (e.code == 401) {
                    orderFlow = OrderFlowState.Idle
                    handleTokenExpired(onMessage)
                } else {
                    orderFlow = OrderFlowState.Failed(device.displayName(), e.message ?: "无法加载设备程序")
                }
            } catch (e: Exception) {
                orderFlow = OrderFlowState.Failed(device.displayName(), friendlyNetworkError(e))
            }
        }
    }

    /** 从「我的订单」进入待支付/待启动/运行中订单。 */
    fun openOrderFlowForExistingOrder(context: Context, orderId: Long, onMessage: (String) -> Unit) {
        if (orderId <= 0L) return
        val token = requireToken(onMessage) ?: return
        resetOrderFlowJobs()
        orderFlow = OrderFlowState.Loading("加载订单…")
        orderFlowJob = sessionScope().launch {
            try {
                val rawDetail = withContext(Dispatchers.IO) { UjingApi.orderDetailStrict(token, orderId) }
                val detail = UjingOrderDetail.from(rawDetail, fallbackOrderId = orderId)
                routeOrderDetail(context, token, detail, onMessage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UjingApiException) {
                if (e.code == 401) {
                    orderFlow = OrderFlowState.Idle
                    handleTokenExpired(onMessage)
                } else {
                    orderFlow = OrderFlowState.Failed("订单 #$orderId", e.message ?: "加载订单失败")
                }
            } catch (e: Exception) {
                orderFlow = OrderFlowState.Failed("订单 #$orderId", friendlyNetworkError(e))
            }
        }
    }

    fun selectWashModel(model: UjingWashModel) {
        val state = orderFlow as? OrderFlowState.SelectingProgram ?: return
        if (state.submitting) return
        orderFlow = state.copy(
            selection = UjingOrderPlanner.selectionForModel(state.info, model),
            error = null
        )
    }

    fun toggleLiquidOption(feature: UjingLiquidFeature, option: UjingLiquidOption?) {
        val state = orderFlow as? OrderFlowState.SelectingProgram ?: return
        if (state.submitting) return
        val model = UjingOrderPlanner.visibleModels(state.info)
            .firstOrNull { it.workModelId == state.selection.modelId } ?: return
        orderFlow = state.copy(
            selection = UjingOrderPlanner.toggleLiquidOption(state.info, model, state.selection, feature, option),
            error = null
        )
    }

    fun selectAdditionParam(param: UjingAdditionParam, option: UjingAdditionOption?) {
        val state = orderFlow as? OrderFlowState.SelectingProgram ?: return
        if (state.submitting) return
        orderFlow = state.copy(
            selection = UjingOrderPlanner.selectAdditionParam(state.selection, param, option),
            error = null
        )
    }

    fun selectDryMinutes(minutes: Int) {
        val state = orderFlow as? OrderFlowState.SelectingProgram ?: return
        if (state.submitting) return
        orderFlow = state.copy(
            selection = state.selection.copy(selectedDryMinutes = minutes),
            error = null
        )
    }

    fun submitOrder(context: Context, onMessage: (String) -> Unit) {
        val state = orderFlow as? OrderFlowState.SelectingProgram ?: return
        if (state.submitting) return
        val model = UjingOrderPlanner.visibleModels(state.info)
            .firstOrNull { it.workModelId == state.selection.modelId } ?: return
        val validationError = UjingOrderPlanner.validate(state.info, model, state.selection)
        if (validationError != null) {
            orderFlow = state.copy(error = validationError)
            return
        }
        val token = requireToken(onMessage) ?: return
        val body = UjingOrderPlanner.buildCreateOrderBody(state.info, model, state.selection)

        orderFlow = state.copy(submitting = true, error = null)
        orderFlowJob?.cancel()
        orderFlowJob = sessionScope().launch {
            try {
                val orderId = withContext(Dispatchers.IO) { UjingApi.createOrder(token, body) }
                val rawDetail = withContext(Dispatchers.IO) { UjingApi.orderDetailStrict(token, orderId) }
                val detail = UjingOrderDetail.from(rawDetail, fallbackOrderId = orderId)
                routeOrderDetail(context, token, detail, onMessage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UjingApiException) {
                if (e.code == 401) {
                    orderFlow = OrderFlowState.Idle
                    handleTokenExpired(onMessage)
                } else {
                    val cur = orderFlow as? OrderFlowState.SelectingProgram
                    if (cur != null) orderFlow = cur.copy(submitting = false, error = e.message ?: "下单失败")
                    else orderFlow = OrderFlowState.Failed(state.info.displayTitle(), e.message ?: "下单失败")
                }
            } catch (e: Exception) {
                val cur = orderFlow as? OrderFlowState.SelectingProgram
                if (cur != null) orderFlow = cur.copy(submitting = false, error = friendlyNetworkError(e))
                else orderFlow = OrderFlowState.Failed(state.info.displayTitle(), friendlyNetworkError(e))
            }
        }
    }

    private suspend fun routeOrderDetail(
        context: Context,
        token: String,
        detail: UjingOrderDetail,
        onMessage: (String) -> Unit
    ) {
        val st = detail.status ?: 10
        when {
            UjingOrderActionPolicy.isTerminal(st) -> {
                enterRunningState(token, detail, preserveStartingSinceMs = null, onMessage = onMessage)
            }
            st in setOf(21, 22, 24, 29, 30, 35, 40) -> {
                enterRunningState(token, detail, preserveStartingSinceMs = null, onMessage = onMessage)
            }
            st == 20 || detail.payFlag == 1 -> {
                detailPollJob?.cancel()
                detailPollJob = null
                syncOrderIntoList(detail)
                orderFlow = OrderFlowState.ReadyToStart(detail = detail)
            }
            else -> {
                detailPollJob?.cancel()
                detailPollJob = null
                loadCashier(context, token, detail)
            }
        }
    }

    private fun resolveStartingSinceMs(detail: UjingOrderDetail, existingSinceMs: Long?): Long? {
        if (detail.status != 21) return null
        if (existingSinceMs != null) return existingSinceMs
        return UjingOrderActionPolicy.parseIsoTimestampMs(detail.userClickWashStartTime)
            ?: UjingOrderActionPolicy.parseIsoTimestampMs(detail.startTime)
            ?: System.currentTimeMillis()
    }

    private fun syncOrderIntoList(detail: UjingOrderDetail) {
        if (myOrders.isEmpty()) return
        val idx = myOrders.indexOfFirst { it.orderId == detail.orderId }
        if (idx < 0) return
        val old = myOrders[idx]
        val updated = myOrders.toMutableList()
        updated[idx] = old.copy(
            status = detail.status ?: old.status,
            statusRemark = detail.statusRemark ?: old.statusRemark,
            remainTime = detail.remainTime,
            workTime = detail.workTime ?: old.workTime,
            isPauseStatus = detail.isPauseStatus,
            fetchedAt = detail.fetchedAt
        )
        myOrders = updated
    }

    /**
     * 进入运行/启动/终态详情视图，并按官方规则启动每 5 秒轮询：
     * - 21/22/24/29/30/35 每 5 秒轮询 detail；
     * - 到达 40(运行中) 或终态 50/51/52/53/54/60/61 自动停止轮询。
     */
    private fun enterRunningState(
        token: String,
        detail: UjingOrderDetail,
        preserveStartingSinceMs: Long?,
        onMessage: (String) -> Unit,
        initialError: String? = null
    ) {
        val startingSince = resolveStartingSinceMs(detail, preserveStartingSinceMs)
        val shouldPoll = UjingOrderActionPolicy.shouldPollDetail(detail.status)
        syncOrderIntoList(detail)
        orderFlow = OrderFlowState.Running(
            detail = detail,
            startingSinceMs = startingSince,
            autoPolling = shouldPoll,
            error = initialError
        )
        detailPollJob?.cancel()
        detailPollJob = null
        if (!shouldPoll) return

        val orderId = detail.orderId
        detailPollJob = sessionScope().launch {
            while (isActive) {
                delay(UjingOrderActionPolicy.DETAIL_POLL_INTERVAL_MS)
                val cur = orderFlow as? OrderFlowState.Running ?: break
                if (cur.detail.orderId != orderId) break
                if (cur.busyAction) continue
                try {
                    val raw = withContext(Dispatchers.IO) { UjingApi.orderDetailStrict(token, orderId) }
                    val fresh = UjingOrderDetail.from(raw, fallbackOrderId = orderId)
                    val latest = orderFlow as? OrderFlowState.Running ?: break
                    if (latest.detail.orderId != orderId) break
                    val nextStartingSince = resolveStartingSinceMs(fresh, latest.startingSinceMs)
                    val continuePolling = UjingOrderActionPolicy.shouldPollDetail(fresh.status)
                    syncOrderIntoList(fresh)
                    orderFlow = latest.copy(
                        detail = fresh,
                        startingSinceMs = nextStartingSince,
                        autoPolling = continuePolling,
                        error = null
                    )
                    if (!continuePolling) {
                        if (UjingOrderActionPolicy.isTerminal(fresh.status)) {
                            queryMyOrders(onMessage)
                        }
                        break
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: UjingApiException) {
                    if (e.code == 401) {
                        orderFlow = OrderFlowState.Idle
                        handleTokenExpired(onMessage)
                        break
                    }
                    // 轮询瞬时错误不打断用户界面，等待下轮或手动刷新
                } catch (_: Exception) {
                }
            }
        }
    }

    private suspend fun loadCashier(context: Context, token: String, detail: UjingOrderDetail) = coroutineScope {
        val include = if (UjingAlipayBridge.isAlipayInstalled(context)) "alipay,alipayF2F" else null
        val methodsDef = async(Dispatchers.IO) {
            UjingApi.paymentMethods(token, detail.orderId, detail.serviceSubjectId, detail.deviceId, include)
        }
        val balanceDef = async(Dispatchers.IO) {
            UjingApi.userBalance(token, detail.serviceSubjectId)?.let(UjingBalanceInfo::from)
        }
        val redPacketDef = async(Dispatchers.IO) {
            UjingApi.redPacketTotalAmountCents(token)
        }
        val wpProgs = detail.wpOrder?.programs.orEmpty()
        val hasDetergent = wpProgs.any { it.type == 1 && it.isSelected }
        val hasDisinfectant = wpProgs.any { (it.type == 2 || it.type == 3) && it.isSelected }
        val couponsDef = async(Dispatchers.IO) {
            UjingApi.couponInfo(
                token = token,
                serviceSubjectId = detail.serviceSubjectId,
                deviceTypeId = detail.deviceTypeId,
                isUsedDetergent = hasDetergent,
                isUsedDisinfectant = hasDisinfectant,
                wpServiceSubjectId = detail.wpOrder?.serviceSubjectId
            ).mapNotNull(UjingCoupon::from)
        }

        val methodsJson = methodsDef.await()
        val allChannels = buildList {
            methodsJson.optJsonArray("channels")?.forEachObj { UjingPaymentChannel.from(it)?.let(::add) }
        }
        val channels = allChannels.filter { it.isAlipay }
        val supported = channels.filter { it.isSupportedInClient }
        val defaultChannel = supported.firstOrNull { it.isDefault } ?: supported.firstOrNull()

        val balance = balanceDef.await()
        val redPacketCents = redPacketDef.await()
        val coupons = couponsDef.await()

        val channelSummary = allChannels.joinToString(",") {
            "${it.channel}(${if (it.isSupportedInClient) "ok" else "skip"},sign=${it.paymentSigned})"
        }
        AppLogger.i("UJING 收银台渠道: [$channelSummary] default=${defaultChannel?.channel}")

        orderFlow = OrderFlowState.Cashier(
            detail = detail,
            channels = channels,
            selectedChannel = defaultChannel,
            balance = balance,
            redPacketCents = redPacketCents,
            useRedPacket = redPacketCents > 0 && defaultChannel?.noSupportRedPacket != true,
            coupons = coupons,
            selectedCoupon = if (defaultChannel?.noSupportCoupon != true) coupons.maxByOrNull { it.discountCents } else null,
            deadlineMs = UjingOrderActionPolicy.resolveCashierDeadlineMs(detail)
        )
    }

    fun selectPaymentChannel(channel: UjingPaymentChannel) {
        val state = orderFlow as? OrderFlowState.Cashier ?: return
        if (state.paying || state.polling || state.cancelling || !channel.isSupportedInClient) return
        orderFlow = state.copy(
            selectedChannel = channel,
            selectedCoupon = if (channel.noSupportCoupon) null else state.selectedCoupon,
            useRedPacket = if (channel.noSupportRedPacket) false else state.useRedPacket,
            error = null
        )
    }

    fun selectCoupon(coupon: UjingCoupon?) {
        val state = orderFlow as? OrderFlowState.Cashier ?: return
        if (state.paying || state.polling || state.cancelling) return
        orderFlow = state.copy(selectedCoupon = coupon, error = null)
    }

    fun toggleUseRedPacket(enabled: Boolean) {
        val state = orderFlow as? OrderFlowState.Cashier ?: return
        if (state.paying || state.polling || state.cancelling) return
        orderFlow = state.copy(useRedPacket = enabled, error = null)
    }

    fun cancelCurrentOrder(onMessage: (String) -> Unit) {
        val state = orderFlow as? OrderFlowState.Cashier ?: return
        if (state.cancelling || state.paying) return
        val token = requireToken(onMessage) ?: return
        orderFlow = state.copy(cancelling = true, error = null)
        orderFlowJob?.cancel()
        orderFlowJob = sessionScope().launch {
            try {
                val serverMsg = withContext(Dispatchers.IO) { UjingApi.cancelOrder(token, state.detail.orderId) }
                detailPollJob?.cancel()
                detailPollJob = null
                orderFlow = OrderFlowState.Idle
                onMessage(serverMsg ?: "订单已取消")
                queryMyOrders(onMessage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UjingApiException) {
                if (e.code == 401) {
                    orderFlow = OrderFlowState.Idle
                    handleTokenExpired(onMessage)
                } else {
                    orderFlow = state.copy(cancelling = false, error = e.message ?: "取消订单失败")
                }
            } catch (e: Exception) {
                orderFlow = state.copy(cancelling = false, error = friendlyNetworkError(e))
            }
        }
    }

    fun payCurrentOrder(activity: Activity, onMessage: (String) -> Unit) {
        val state = orderFlow as? OrderFlowState.Cashier ?: return
        if (state.paying || state.polling || state.cancelling) return
        val channel = state.selectedChannel ?: run {
            orderFlow = state.copy(error = "暂无可用支付渠道")
            return
        }
        val token = requireToken(onMessage) ?: return
        orderFlow = state.copy(paying = true, error = null)
        orderFlowJob?.cancel()
        orderFlowJob = sessionScope().launch {
            try {
                val argsJson = withContext(Dispatchers.IO) {
                    UjingApi.paymentArguments(
                        token = token,
                        orderId = state.detail.orderId,
                        channel = channel.channel,
                        couponId = if (channel.noSupportCoupon) "" else state.selectedCoupon?.code.orEmpty(),
                        isUseRedPacket = !channel.noSupportRedPacket && state.useRedPacket,
                        redPacketId = "",
                        branchType = channel.branchType,
                        jumpToAliMini = channel.jumpToAliMini,
                        chooseSign = if (channel.isPaymentSignAgree || channel.paymentSigned == 1) 1 else null
                    )
                }
                val args = UjingPaymentArguments.from(argsJson, channel.channel)
                val pollOrderNo = args.orderNo ?: state.detail.orderNo
                val isF2F = args.channel.equals("alipayF2F", ignoreCase = true)
                AppLogger.i(
                    "UJING 支付参数: channel=${args.channel} skipPay=${args.skipPay} " +
                        "jumpToQuery=${args.jumpToQuery} hasOrderInfo=${!args.alipayOrderInfo.isNullOrBlank()} " +
                        "hasPayUrl=${!args.payUrl.isNullOrBlank()} hasTradeNo=${!args.tradeNo.isNullOrBlank()} " +
                        "structure=${args.payloadSummary}"
                )

                when {
                    args.skipPay -> {
                        onMessage("支付确认中…")
                        pollPaymentUntilConfirmed(token, state, args.channel, pollOrderNo, onMessage)
                    }
                    args.jumpToQuery -> {
                        onMessage("支付确认中…")
                        pollPaymentUntilConfirmed(token, state, args.channel, pollOrderNo, onMessage)
                    }
                    isF2F && !args.payUrl.isNullOrBlank() -> {
                        val target = PaymentUrlPolicy.resolveTrustedTarget(args.payUrl)
                        if (target == null) {
                            val msg = "支付目标不受信任，已阻止跳转"
                            orderFlow = state.copy(paying = false, polling = false, error = msg)
                            onMessage(msg)
                            return@launch
                        }
                        if (!confirmPayRedirect(target.displayHost)) {
                            orderFlow = state.copy(paying = false, polling = false, error = null)
                            onMessage("已取消支付")
                            return@launch
                        }
                        val opened = UjingAlipayBridge.openAlipayF2F(activity, target.rawUrl)
                        if (opened) {
                            pollPaymentUntilConfirmed(
                                token = token,
                                cashierState = state,
                                channel = args.channel,
                                orderNo = pollOrderNo,
                                onMessage = onMessage,
                                initialDelayMs = 1_500L
                            )
                        } else {
                            val msg = "无法拉起支付宝当面付"
                            orderFlow = state.copy(paying = false, polling = false, error = msg)
                            onMessage(msg)
                        }
                    }
                    !args.alipayOrderInfo.isNullOrBlank() -> {
                        val payResult = UjingAlipayBridge.pay(activity, args.alipayOrderInfo)
                        when (payResult) {
                            is AlipayPayResult.Success, is AlipayPayResult.Confirming -> {
                                withContext(Dispatchers.IO) {
                                    UjingApi.payStatus(token, state.detail.orderId, args.channel)
                                }
                                pollPaymentUntilConfirmed(token, state, args.channel, pollOrderNo, onMessage)
                            }
                            is AlipayPayResult.Cancelled -> {
                                orderFlow = state.copy(paying = false, polling = false, error = "已取消支付")
                                onMessage("已取消支付")
                            }
                            is AlipayPayResult.Failed -> {
                                orderFlow = state.copy(paying = false, polling = false, error = payResult.message)
                                onMessage(payResult.message)
                            }
                        }
                    }
                    !args.payUrl.isNullOrBlank() -> {
                        val target = PaymentUrlPolicy.resolveTrustedTarget(args.payUrl)
                        if (target == null) {
                            val msg = "支付目标不受信任，已阻止跳转"
                            orderFlow = state.copy(paying = false, polling = false, error = msg)
                            onMessage(msg)
                            return@launch
                        }
                        if (!confirmPayRedirect(target.displayHost)) {
                            orderFlow = state.copy(paying = false, polling = false, error = null)
                            onMessage("已取消支付")
                            return@launch
                        }
                        val opened = if (isF2F) {
                            UjingAlipayBridge.openAlipayF2F(activity, target.rawUrl)
                        } else {
                            UjingAlipayBridge.openExternalPayUrl(activity, target.rawUrl)
                        }
                        if (opened) {
                            pollPaymentUntilConfirmed(
                                token = token,
                                cashierState = state,
                                channel = args.channel,
                                orderNo = pollOrderNo,
                                onMessage = onMessage,
                                initialDelayMs = 1_500L
                            )
                        } else {
                            val msg = "无法打开支付页面"
                            orderFlow = state.copy(paying = false, polling = false, error = msg)
                            onMessage(msg)
                        }
                    }
                    else -> {
                        val msg = "服务端未返回可用的支付参数"
                        orderFlow = state.copy(paying = false, polling = false, error = msg)
                        onMessage(msg)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: UjingApiException) {
                if (e.code == 401) {
                    orderFlow = OrderFlowState.Idle
                    handleTokenExpired(onMessage)
                } else {
                    val msg = e.message ?: "获取支付参数失败"
                    orderFlow = state.copy(paying = false, polling = false, error = msg)
                    onMessage(msg)
                }
            } catch (e: Exception) {
                val msg = friendlyNetworkError(e)
                orderFlow = state.copy(paying = false, polling = false, error = msg)
                onMessage(msg)
            }
        }
    }

    /** 从外部支付（如支付宝当面付）返回前台时，唤醒单飞轮询协程立即核验一次，不再另起并发协程。 */
    fun checkCashierPaymentOnResume(@Suppress("UNUSED_PARAMETER") onMessage: (String) -> Unit) {
        val state = orderFlow as? OrderFlowState.Cashier ?: return
        if (!state.polling) return
        paymentPoller?.wakeNow()
    }

    private fun isCashierStillActive(orderId: Long): Boolean {
        val cur = orderFlow as? OrderFlowState.Cashier ?: return false
        return cur.detail.orderId == orderId
    }

    private suspend fun checkOrderPaidOnce(
        token: String,
        cashierState: OrderFlowState.Cashier,
        channel: String,
        orderNo: String?,
        onMessage: (String) -> Unit,
        checkDetailToo: Boolean = true
    ): Boolean {
        val orderId = cashierState.detail.orderId
        if (!isCashierStillActive(orderId)) return false
        val statusStr = try {
            withContext(Dispatchers.IO) { UjingApi.lastPayStatus(token, orderId, orderNo) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (!isCashierStillActive(orderId)) return false
        if (statusStr == "3") {
            if (channel.isNotBlank()) {
                withContext(Dispatchers.IO) { UjingApi.payStatus(token, orderId, channel) }
            }
            val updatedDetail = try {
                val raw = withContext(Dispatchers.IO) { UjingApi.orderDetailStrict(token, orderId) }
                UjingOrderDetail.from(raw, fallbackOrderId = orderId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                cashierState.detail.copy(status = 20, payFlag = 1)
            }
            if (!isCashierStillActive(orderId)) return false
            val st = updatedDetail.status ?: 20
            if (st in setOf(21, 22, 24, 29, 30, 35, 40) || UjingOrderActionPolicy.isTerminal(st)) {
                enterRunningState(token, updatedDetail, preserveStartingSinceMs = null, onMessage = onMessage)
            } else {
                orderFlow = OrderFlowState.ReadyToStart(detail = updatedDetail)
            }
            onMessage("支付成功")
            queryMyOrders(onMessage)
            return true
        }
        if (checkDetailToo) {
            val detail = try {
                val raw = withContext(Dispatchers.IO) { UjingApi.orderDetailStrict(token, orderId) }
                UjingOrderDetail.from(raw, fallbackOrderId = orderId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (!isCashierStillActive(orderId)) return false
            if (detail != null && (detail.payFlag == 1 || (detail.status ?: 0) >= 20)) {
                val st = detail.status ?: 20
                if (st in setOf(51, 53)) {
                    enterRunningState(token, detail, preserveStartingSinceMs = null, onMessage = onMessage)
                    return true
                }
                if (channel.isNotBlank()) {
                    withContext(Dispatchers.IO) { UjingApi.payStatus(token, orderId, channel) }
                }
                if (!isCashierStillActive(orderId)) return false
                if (st in setOf(21, 22, 24, 29, 30, 35, 40) || UjingOrderActionPolicy.isTerminal(st)) {
                    enterRunningState(token, detail, preserveStartingSinceMs = null, onMessage = onMessage)
                } else {
                    orderFlow = OrderFlowState.ReadyToStart(detail = detail)
                }
                onMessage("支付成功")
                queryMyOrders(onMessage)
                return true
            }
        }
        return false
    }

    private suspend fun pollPaymentUntilConfirmed(
        token: String,
        cashierState: OrderFlowState.Cashier,
        channel: String,
        orderNo: String?,
        onMessage: (String) -> Unit,
        initialDelayMs: Long = 0L
    ) {
        val orderId = cashierState.detail.orderId
        val activeState = cashierState.copy(
            activeChannel = channel,
            activeOrderNo = orderNo,
            paying = false,
            polling = true,
            error = null
        )
        orderFlow = activeState
        paymentPoller?.close()
        val poller = UjingPaymentPoller(initialDelayMs = initialDelayMs)
        paymentPoller = poller
        try {
            val outcome = poller.run(
                shouldContinue = { isCashierStillActive(orderId) },
                checkOnce = { checkDetailToo ->
                    checkOrderPaidOnce(
                        token = token,
                        cashierState = activeState,
                        channel = channel,
                        orderNo = orderNo,
                        onMessage = onMessage,
                        checkDetailToo = checkDetailToo
                    )
                }
            )
            if (outcome == UjingPaymentPoller.Outcome.TIMED_OUT && isCashierStillActive(orderId)) {
                val latest = orderFlow as? OrderFlowState.Cashier ?: activeState
                orderFlow = latest.copy(paying = false, polling = false, error = "支付结果确认超时，请刷新订单确认")
            }
        } finally {
            poller.close()
            if (paymentPoller === poller) {
                paymentPoller = null
            }
        }
    }

    /** 启动已支付订单（纯联网云端控制）。 */
    fun startWashing(selfClean: Boolean = false, onMessage: (String) -> Unit) {
        val state = orderFlow as? OrderFlowState.ReadyToStart ?: return
        if (state.starting || state.cancelling) return
        if (UjingModuleType.isPureBle(state.detail.moduleType)) {
            orderFlow = state.copy(error = "该设备为纯蓝牙机型，请前往 U净 App 或小程序点击启动")
            return
        }
        val token = requireToken(onMessage) ?: return
        orderFlow = state.copy(starting = true, error = null)
        orderFlowJob?.cancel()
        orderFlowJob = sessionScope().launch {
            try {
                val orderId = state.detail.orderId
                val prepared = withContext(Dispatchers.IO) {
                    UjingApi.prepareToStartForBLEAndCheckWP(token, orderId)
                }
                if (!prepared && !state.detail.wpOrder?.programs.isNullOrEmpty()) {
                    // 投放液子单复查
                    runCatching {
                        withContext(Dispatchers.IO) { UjingApi.orderDetailStrict(token, orderId) }
                    }
                }
                val action = if (selfClean) "selfClean" else "start"
                withContext(Dispatchers.IO) { UjingApi.controlOrder(token, orderId, action) }
                onMessage(if (selfClean) "已发送筒自洁指令" else "已发送启动指令")
                val clickStartAt = System.currentTimeMillis()
                delay(1_200L)
                val updated = try {
                    val raw = withContext(Dispatchers.IO) { UjingApi.orderDetailStrict(token, orderId) }
                    UjingOrderDetail.from(raw, fallbackOrderId = orderId)
                } catch (_: Exception) {
                    state.detail.copy(status = if (selfClean) 22 else 21)
                }
                enterRunningState(
                    token = token,
                    detail = updated,
                    preserveStartingSinceMs = if (updated.status == 21) clickStartAt else null,
                    onMessage = onMessage
                )
                queryMyOrders(onMessage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UjingApiException) {
                if (e.code == 401) {
                    orderFlow = OrderFlowState.Idle
                    handleTokenExpired(onMessage)
                } else {
                    orderFlow = state.copy(starting = false, error = e.message ?: "启动失败，请重试")
                }
            } catch (e: Exception) {
                orderFlow = state.copy(starting = false, error = friendlyNetworkError(e))
            }
        }
    }

    /** 支付后在允许取消的窗口内取消订单（20 已支付 / 21 启动中满 15s / 22 筒自洁启动中）。 */
    fun cancelActiveOrder(onMessage: (String) -> Unit) {
        val current = orderFlow
        val orderId = when (current) {
            is OrderFlowState.ReadyToStart -> {
                if (current.starting || current.cancelling) return
                current.detail.orderId
            }
            is OrderFlowState.Running -> {
                if (current.busyAction) return
                current.detail.orderId
            }
            else -> return
        }
        val token = requireToken(onMessage) ?: return
        detailPollJob?.cancel()
        detailPollJob = null
        orderFlow = when (current) {
            is OrderFlowState.ReadyToStart -> current.copy(cancelling = true, error = null)
            is OrderFlowState.Running -> current.copy(busyAction = true, autoPolling = false, error = null)
            else -> return
        }
        orderFlowJob?.cancel()
        orderFlowJob = sessionScope().launch {
            try {
                val serverMsg = withContext(Dispatchers.IO) { UjingApi.cancelOrder(token, orderId) }
                onMessage(serverMsg ?: "订单已取消")
                val updated = try {
                    val raw = withContext(Dispatchers.IO) { UjingApi.orderDetailStrict(token, orderId) }
                    UjingOrderDetail.from(raw, fallbackOrderId = orderId)
                } catch (_: Exception) {
                    val base = when (current) {
                        is OrderFlowState.ReadyToStart -> current.detail
                        is OrderFlowState.Running -> current.detail
                        else -> null
                    }
                    base?.copy(status = 53, statusRemark = "已取消")
                }
                if (updated != null) {
                    enterRunningState(token, updated, preserveStartingSinceMs = null, onMessage = onMessage)
                } else {
                    orderFlow = OrderFlowState.Idle
                }
                queryMyOrders(onMessage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UjingApiException) {
                if (e.code == 401) {
                    orderFlow = OrderFlowState.Idle
                    handleTokenExpired(onMessage)
                } else {
                    val err = e.message ?: "取消订单失败"
                    onMessage(err)
                    recoverAfterCancelFailure(token, current, err, onMessage)
                }
            } catch (e: Exception) {
                val err = friendlyNetworkError(e)
                onMessage(err)
                recoverAfterCancelFailure(token, current, err, onMessage)
            }
        }
    }

    /** 取消运行中订单失败后恢复状态：若仍需轮询则重启 detailPollJob，否则明确置 autoPolling = false，避免假轮询死锁。 */
    private fun recoverAfterCancelFailure(
        token: String,
        previous: OrderFlowState,
        errorMessage: String,
        onMessage: (String) -> Unit
    ) {
        when (previous) {
            is OrderFlowState.ReadyToStart -> {
                orderFlow = previous.copy(cancelling = false, error = errorMessage)
            }
            is OrderFlowState.Running -> {
                if (UjingOrderActionPolicy.shouldPollDetail(previous.detail.status)) {
                    enterRunningState(
                        token = token,
                        detail = previous.detail,
                        preserveStartingSinceMs = previous.startingSinceMs,
                        onMessage = onMessage,
                        initialError = errorMessage
                    )
                } else {
                    orderFlow = previous.copy(busyAction = false, autoPolling = false, error = errorMessage)
                }
            }
            else -> orderFlow = OrderFlowState.Idle
        }
    }

    /** 在弹窗内控制运行中的订单：refresh / stop / continue / restart。 */
    fun controlActiveOrder(action: String, onMessage: (String) -> Unit) {
        val state = orderFlow as? OrderFlowState.Running ?: return
        if (state.busyAction) return
        val token = requireToken(onMessage) ?: return
        orderFlow = state.copy(busyAction = true, error = null)
        orderFlowJob?.cancel()
        orderFlowJob = sessionScope().launch {
            try {
                val orderId = state.detail.orderId
                val restartAt = if (action == "restart") System.currentTimeMillis() else null
                if (action != "refresh") {
                    withContext(Dispatchers.IO) { UjingApi.controlOrder(token, orderId, action) }
                    if (action == "restart") onMessage("已重新发送启动指令")
                    delay(800L)
                }
                val raw = withContext(Dispatchers.IO) { UjingApi.orderDetailStrict(token, orderId) }
                val updated = UjingOrderDetail.from(raw, fallbackOrderId = orderId)
                enterRunningState(
                    token = token,
                    detail = updated,
                    preserveStartingSinceMs = restartAt ?: state.startingSinceMs,
                    onMessage = onMessage
                )
                if (action != "refresh") queryMyOrders(onMessage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UjingApiException) {
                if (e.code == 401) {
                    orderFlow = OrderFlowState.Idle
                    handleTokenExpired(onMessage)
                } else {
                    orderFlow = state.copy(busyAction = false, error = e.message ?: "操作失败")
                }
            } catch (e: Exception) {
                orderFlow = state.copy(busyAction = false, error = friendlyNetworkError(e))
            }
        }
    }

    /** 在「我的订单」卡片上直接执行启动/暂停/继续/取消。 */
    fun controlOrderCard(orderId: Long, action: String, onMessage: (String) -> Unit) {
        if (orderId <= 0L || orderId in controllingOrderIds) return
        val token = requireToken(onMessage) ?: return
        controllingOrderIds = controllingOrderIds + orderId
        sessionScope().launch {
            try {
                val serverMsg = withContext(Dispatchers.IO) {
                    if (action == "cancel") {
                        UjingApi.cancelOrder(token, orderId)
                    } else {
                        UjingApi.controlOrder(token, orderId, action)
                        null
                    }
                }
                onMessage(
                    when (action) {
                        "start" -> "已发送启动指令"
                        "stop" -> "已暂停"
                        "continue" -> "已继续运行"
                        "cancel" -> serverMsg ?: "订单已取消"
                        else -> "操作已发送"
                    }
                )
                queryMyOrders(onMessage)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UjingApiException) {
                if (e.code == 401) handleTokenExpired(onMessage)
                else onMessage(e.message ?: "操作失败")
            } catch (e: Exception) {
                onMessage(friendlyNetworkError(e))
            } finally {
                controllingOrderIds = controllingOrderIds - orderId
            }
        }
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
