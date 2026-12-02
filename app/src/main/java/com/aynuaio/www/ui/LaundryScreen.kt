package com.aynuaio.www.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.aynuaio.www.R
import com.aynuaio.www.model.LaundryUiStatus
import com.aynuaio.www.model.SavedWasher
import com.aynuaio.www.model.UjingDeviceTypes
import com.aynuaio.www.model.UjingOrderActionPolicy
import com.aynuaio.www.model.UjingOrderBrief
import com.aynuaio.www.model.UjingOrderStatus
import com.aynuaio.www.model.matchesOrder
import com.aynuaio.www.ui.theme.AppColors
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun LaundryScreen(
    viewModel: LaundryViewModel,
    isActive: Boolean = true,
    onToast: (String) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showLoginDialog by remember { mutableStateOf(false) }
    var showManualInput by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<SavedWasher?>(null) }
    var renameTarget by remember { mutableStateOf<SavedWasher?>(null) }
    var deleteTarget by remember { mutableStateOf<SavedWasher?>(null) }
    var pendingCancelOrderId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(Unit) {
        viewModel.syncFromStorageAsync()
    }

    LaunchedEffect(viewModel.requestLoginPrompt) {
        if (viewModel.requestLoginPrompt) {
            showLoginDialog = true
            viewModel.consumeLoginPrompt()
        }
    }

    // 仅当当前 Tab 可见、App 处于前台（STARTED）且存在未到期倒计时时开启 1 秒时钟；
    // 通过 nowMsProvider 下沉读取，避免每秒触发整个 LaundryScreen 顶层重组。
    val nowMsState = remember { mutableLongStateOf(System.currentTimeMillis()) }
    fun hasRemainingCountdown(now: Long): Boolean {
        val runningFlow = viewModel.orderFlow as? LaundryViewModel.OrderFlowState.Running
        val startingNeedsTick = runningFlow?.detail?.status == 21 &&
            (runningFlow.startingSinceMs == null ||
                (now - runningFlow.startingSinceMs) < UjingOrderActionPolicy.STARTING_CANCEL_DELAY_MS)
        return viewModel.devices.any { (it.lastEndAt ?: 0L) > now } ||
            viewModel.myOrders.any { (it.endAt() ?: 0L) > now } ||
            runningFlow?.detail?.endAt()?.let { it > now } == true ||
            startingNeedsTick
    }
    LaunchedEffect(isActive, lifecycleOwner, viewModel.devices, viewModel.myOrders, viewModel.orderFlow) {
        if (!isActive) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val initialNow = System.currentTimeMillis()
            nowMsState.longValue = initialNow
            if (!hasRemainingCountdown(initialNow)) return@repeatOnLifecycle
            while (true) {
                delay(1_000)
                val now = System.currentTimeMillis()
                nowMsState.longValue = now
                if (!hasRemainingCountdown(now)) break
            }
        }
    }

    val scanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val data = result.data ?: return@rememberLauncherForActivityResult
        if (data.getBooleanExtra(QrScannerActivity.EXTRA_OPEN_MANUAL_INPUT, false)) {
            showManualInput = true
            return@rememberLauncherForActivityResult
        }
        val content = data.getStringExtra(QrScannerActivity.EXTRA_QR_CONTENT)?.trim()
        if (!content.isNullOrEmpty()) {
            viewModel.handleScannedQr(content, onToast)
        }
    }

    fun launchQrScanner() {
        scanLauncher.launch(Intent(context, QrScannerActivity::class.java))
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchQrScanner()
        } else {
            onToast("未授予相机权限，可使用手动输入二维码")
        }
    }

    fun startScan() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) launchQrScanner()
        else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    // 下拉刷新仅刷新常用洗衣机，不自动请求「我的订单」
    val pullState = rememberPullRefreshState(
        refreshing = viewModel.refreshingAll,
        onRefresh = {
            if (viewModel.devices.isEmpty()) {
                onToast("还没有使用过的洗衣机，请先扫码添加")
            } else {
                viewModel.refreshAllDevices(onToast)
            }
        }
    )

    Box(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .pullRefresh(pullState)
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            // ── 顶部标题栏 ──
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "洗衣",
                    modifier = Modifier.reportToastPageTitleCenter(),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.TextPrimary
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = { showManualInput = true },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "手动输入二维码",
                            tint = AppColors.TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    AccentCapsuleButton(
                        label = if (viewModel.isScanningDevice) "查询中…" else "扫码",
                        icon = {
                            if (viewModel.isScanningDevice) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 1.8.dp,
                                    color = AppColors.Accent
                                )
                            } else {
                                Icon(
                                    painterResource(R.drawable.ic_qr_code_scanner),
                                    contentDescription = null,
                                    tint = AppColors.Accent,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        },
                        enabled = !viewModel.isScanningDevice,
                        onClick = { startScan() }
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // ── U净未登录提示卡 ──
            if (viewModel.storageLoaded && !viewModel.ujingLoggedIn) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(22.dp),
                    colors = CardDefaults.cardColors(containerColor = AppColors.Card),
                    border = BorderStroke(0.8.dp, AppColors.Accent.copy(alpha = 0.35f)),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "尚未登录 U净账号",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppColors.TextPrimary
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "登录后可扫码查看洗衣机状态并查询个人订单",
                                fontSize = 12.sp,
                                color = AppColors.TextSecondary
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Button(
                            onClick = { showLoginDialog = true },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
                        ) {
                            Text("去登录", fontSize = 13.sp)
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }

            // ── 区块 1：常用洗衣机 ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "常用洗衣机",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.TextPrimary
                    )
                    val freeCount = viewModel.devices.count { it.parsedStatus() == LaundryUiStatus.FREE }
                    Text(
                        if (viewModel.devices.isEmpty()) "扫码一次后自动加入列表"
                        else "共 ${viewModel.devices.size} 台 · $freeCount 台空闲（下拉或点击刷新）",
                        fontSize = 12.sp,
                        color = AppColors.TextSecondary
                    )
                }
                if (viewModel.devices.isNotEmpty()) {
                    AccentCapsuleButton(
                        label = if (viewModel.refreshingAll) "刷新中…" else "全部刷新",
                        icon = {
                            if (viewModel.refreshingAll) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 1.8.dp,
                                    color = AppColors.Accent
                                )
                            } else {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = null,
                                    tint = AppColors.Accent,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        },
                        enabled = !viewModel.refreshingAll,
                        onClick = { viewModel.refreshAllDevices(onToast) }
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            if (viewModel.devices.isEmpty()) {
                if (viewModel.storageLoaded) {
                    EmptyWasherCard(
                        onScan = { startScan() },
                        onManual = { showManualInput = true }
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    viewModel.devices.forEach { device ->
                        key(device.id) {
                            WasherDeviceCard(
                                device = device,
                                nowMsProvider = { nowMsState.longValue },
                                refreshing = device.id in viewModel.refreshingIds,
                                onRefresh = { viewModel.refreshSingleDevice(device.id, onToast) },
                                onOrder = { viewModel.openOrderFlowForDevice(device, onToast) },
                                onOpenMenu = { actionTarget = device }
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))

            // ── 区块 2：我的订单（打开 APP 默认不更新，手动点击查询后更新） ──
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "我的订单",
                    modifier = Modifier.weight(1f),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.TextPrimary
                )
                AccentCapsuleButton(
                    label = if (viewModel.ordersQueried) "刷新" else "查询",
                    icon = {
                        if (viewModel.isLoadingOrders) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 1.8.dp,
                                color = AppColors.Accent
                            )
                        } else {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = null,
                                tint = AppColors.Accent,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    },
                    enabled = !viewModel.isLoadingOrders,
                    onClick = { viewModel.queryMyOrders(onToast) }
                )
            }

            Spacer(Modifier.height(12.dp))

            when {
                !viewModel.ordersQueried && !viewModel.isLoadingOrders -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = AppColors.Card),
                        border = BorderStroke(0.8.dp, AppColors.Border),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                "暂未查询实时订单",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppColors.TextPrimary
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "请手动点击查询最新订单进度",
                                fontSize = 12.sp,
                                color = AppColors.TextSecondary,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = { viewModel.queryMyOrders(onToast) },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
                            ) {
                                Text("立即查询", fontSize = 13.sp)
                            }
                        }
                    }
                }
                viewModel.isLoadingOrders && viewModel.myOrders.isEmpty() -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = AppColors.Card),
                        border = BorderStroke(0.8.dp, AppColors.Border),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = AppColors.Accent,
                                strokeWidth = 2.dp
                            )
                        }
                    }
                }
                viewModel.ordersError != null -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = AppColors.Card),
                        border = BorderStroke(0.8.dp, AppColors.Danger.copy(alpha = 0.4f)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                viewModel.ordersError.orEmpty(),
                                modifier = Modifier.weight(1f),
                                fontSize = 13.sp,
                                color = AppColors.Danger
                            )
                            TextButton(onClick = { viewModel.queryMyOrders(onToast) }) {
                                Text("重试", color = AppColors.Accent)
                            }
                        }
                    }
                }
                viewModel.myOrders.isEmpty() -> {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = AppColors.Card),
                        border = BorderStroke(0.8.dp, AppColors.Border),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                "当前没有进行中的洗衣订单",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = AppColors.TextPrimary
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "在 U净下单洗衣后，点击查询即可查看实时剩余时间",
                                fontSize = 12.sp,
                                color = AppColors.TextSecondary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        viewModel.myOrders.forEach { order ->
                            key(order.orderId) {
                                val isSaved = viewModel.devices.any { it.matchesOrder(order) }
                                LaundryOrderCard(
                                    order = order,
                                    isSaved = isSaved,
                                    nowMsProvider = { nowMsState.longValue },
                                    busy = order.orderId in viewModel.controllingOrderIds,
                                    onOpenFlow = { viewModel.openOrderFlowForExistingOrder(context, order.orderId, onToast) },
                                    onAction = { action ->
                                        if (action == "cancel") {
                                            pendingCancelOrderId = order.orderId
                                        } else {
                                            viewModel.controlOrderCard(order.orderId, action, onToast)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(100.dp)) // 底部留出悬浮导航栏空间
        }

        PullRefreshIndicator(
            refreshing = viewModel.refreshingAll,
            state = pullState,
            modifier = Modifier.align(Alignment.TopCenter),
            backgroundColor = AppColors.SolidSurface,
            contentColor = AppColors.Accent
        )
    }

    // ── 下单 / 支付 / 启动全流程面板 ──
    LaundryOrderFlowDialog(
        viewModel = viewModel,
        nowMsProvider = { nowMsState.longValue },
        onToast = onToast
    )

    // ── U净登录弹窗 ──
    if (showLoginDialog) {
        UjingLoginDialog(
            onDismiss = { showLoginDialog = false },
            onLoginSuccess = {
                showLoginDialog = false
                onToast("U净账号已登录")
                viewModel.onUjingLoginSuccess(onToast)
            }
        )
    }

    // ── 手动输入二维码弹窗 ──
    if (showManualInput) {
        ManualQrInputDialog(
            onDismiss = { showManualInput = false },
            onConfirm = { qr ->
                showManualInput = false
                viewModel.handleScannedQr(qr, onToast)
            }
        )
    }

    // ── 非 U净二维码提示 ──
    viewModel.invalidQrContent?.let { content ->
        ScreenCenteredAlertDialog(
            onDismissRequest = { viewModel.dismissInvalidQr() },
            title = { Text("不是 U净洗衣机二维码", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "识别到的内容：\n$content\n\n仅支持 q.ujing.com.cn 或 app.littleswan.com 的洗衣机设备码。",
                    fontSize = 13.sp,
                    color = AppColors.TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.dismissInvalidQr() },
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
                ) { Text("知道了") }
            }
        )
    }

    // ── 扫码业务报错（如非营业时间）仍可收藏 ──
    viewModel.pendingErrorSave?.let { (_, msg) ->
        ScreenCenteredAlertDialog(
            onDismissRequest = { viewModel.dismissPendingErrorSave() },
            title = { Text("暂时无法查询该设备", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "U净服务端返回：\n$msg\n\n是否先加入常用洗衣机列表，待恢复营业后再刷新状态？",
                    fontSize = 13.sp,
                    color = AppColors.TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.confirmSaveErrorDevice(onToast) },
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
                ) { Text("仍然加入") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissPendingErrorSave() }) { Text("取消") }
            }
        )
    }

    // ── 常用洗衣机操作弹窗 ──
    actionTarget?.let { target ->
        ScreenCenteredAlertDialog(
            onDismissRequest = { actionTarget = null },
            title = { Text(target.displayName(), fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    target.deviceTypeName?.let {
                        Text("机型：$it", fontSize = 13.sp, color = AppColors.TextSecondary)
                    }
                    target.storeName?.let {
                        Text("位置：$it", fontSize = 13.sp, color = AppColors.TextSecondary)
                    }
                    target.lastCheckedAt?.let {
                        Text("上次刷新：${formatTimeHms(it)}", fontSize = 12.sp, color = AppColors.TextSecondary)
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            actionTarget = null
                            viewModel.refreshSingleDevice(target.id, onToast)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("刷新状态", color = AppColors.Accent) }
                    OutlinedButton(
                        onClick = {
                            actionTarget = null
                            renameTarget = target
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) { Text("重命名", color = AppColors.TextPrimary) }
                    OutlinedButton(
                        onClick = {
                            actionTarget = null
                            deleteTarget = target
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Danger)
                    ) { Text("从常用中删除") }
                }
            },
            confirmButton = {
                TextButton(onClick = { actionTarget = null }) { Text("关闭") }
            }
        )
    }

    // ── 重命名弹窗 ──
    renameTarget?.let { target ->
        var text by remember(target.id) { mutableStateOf(target.displayName()) }
        ScreenCenteredAlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名洗衣机", fontWeight = FontWeight.Bold) },
            text = {
                StableOutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= 30) text = it },
                    label = { Text("备注名称") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.renameDevice(target.id, text)
                        renameTarget = null
                        onToast("已重命名")
                    },
                    enabled = text.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("取消") }
            }
        )
    }

    // ── 删除确认弹窗 ──
    deleteTarget?.let { target ->
        ScreenCenteredAlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("删除常用洗衣机", fontWeight = FontWeight.Bold) },
            text = { Text("确定要从常用列表中移除「${target.displayName()}」吗？") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteDevice(target.id)
                    deleteTarget = null
                    onToast("已移除")
                }) {
                    Text("删除", color = AppColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("取消") }
            }
        )
    }

    // ── 取消订单确认弹窗（订单列表卡片触发） ──
    pendingCancelOrderId?.let { orderId ->
        ScreenCenteredAlertDialog(
            onDismissRequest = { pendingCancelOrderId = null },
            title = { Text("取消订单", fontWeight = FontWeight.Bold) },
            text = { Text("确定要取消该订单吗？") },
            confirmButton = {
                TextButton(onClick = {
                    pendingCancelOrderId = null
                    viewModel.controlOrderCard(orderId, "cancel", onToast)
                }) {
                    Text("确定取消", color = AppColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingCancelOrderId = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun AccentCapsuleButton(
    label: String,
    icon: @Composable () -> Unit,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(AppColors.Accent.copy(alpha = if (enabled) 0.12f else 0.06f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon()
        Text(
            label,
            color = if (enabled) AppColors.Accent else AppColors.TextSecondary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun EmptyWasherCard(
    onScan: () -> Unit,
    onManual: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = AppColors.Card),
        border = BorderStroke(0.8.dp, AppColors.Border),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(AppColors.Accent.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_local_laundry_service),
                    contentDescription = null,
                    tint = AppColors.Accent,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                "还没有使用过的洗衣机",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppColors.TextPrimary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "扫描洗衣机机身上的二维码即可查询状态，并自动添加到常用洗衣机列表",
                fontSize = 12.sp,
                color = AppColors.TextSecondary,
                textAlign = TextAlign.Center,
                lineHeight = 18.sp
            )
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onScan,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
            ) {
                Icon(
                    painterResource(R.drawable.ic_qr_code_scanner),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("扫码添加洗衣机", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onManual) {
                Text("手动输入二维码链接", fontSize = 12.sp, color = AppColors.Accent)
            }
        }
    }
}

@Composable
private fun WasherDeviceCard(
    device: SavedWasher,
    nowMsProvider: () -> Long,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOrder: () -> Unit,
    onOpenMenu: () -> Unit
) {
    val status = if (refreshing) LaundryUiStatus.CHECKING else device.parsedStatus()
    val badgeColor = when (status) {
        LaundryUiStatus.FREE -> AppColors.Accent
        LaundryUiStatus.BUSY -> AppColors.Danger
        LaundryUiStatus.UNAVAILABLE -> AppColors.Warning
        LaundryUiStatus.ERROR -> AppColors.Danger
        LaundryUiStatus.CHECKING -> AppColors.Accent
        LaundryUiStatus.UNKNOWN -> AppColors.TextSecondary
    }
    val statusLabel = when {
        refreshing -> "查询中…"
        !device.lastLabel.isNullOrBlank() -> device.lastLabel
        else -> "未刷新"
    }

    Card(
        onClick = onOpenMenu,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = AppColors.Card),
        border = BorderStroke(0.8.dp, AppColors.Border),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    device.displayName(),
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(badgeColor.copy(alpha = 0.14f))
                        .padding(horizontal = 9.dp, vertical = 3.dp)
                ) {
                    Text(
                        statusLabel,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeColor,
                        maxLines = 1
                    )
                }
            }

            device.lastDetail?.takeIf { it.isNotBlank() }?.let { detail ->
                Spacer(Modifier.height(5.dp))
                Text(detail, fontSize = 12.sp, color = AppColors.TextSecondary)
            }

            device.lastEndAt?.let { endAt ->
                Spacer(Modifier.height(6.dp))
                CountdownText(
                    endAt = endAt,
                    nowMsProvider = nowMsProvider,
                    fontWeight = FontWeight.Medium,
                    activeColor = AppColors.Warning
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    device.lastCheckedAt?.let { "更新于 ${formatTimeHm(it)}" } ?: "点击右侧刷新实时状态",
                    fontSize = 11.sp,
                    color = AppColors.TextSecondary
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (status == LaundryUiStatus.FREE) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(AppColors.Accent)
                                .clickable(role = Role.Button, onClick = onOrder)
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Text(
                                "下单",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                    }
                    IconButton(
                        onClick = onRefresh,
                        enabled = !refreshing,
                        modifier = Modifier.size(32.dp)
                    ) {
                        if (refreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 1.8.dp,
                                color = AppColors.Accent
                            )
                        } else {
                            Icon(
                                Icons.Default.Refresh,
                                contentDescription = "刷新这台洗衣机",
                                tint = AppColors.Accent,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = onOpenMenu,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = "更多操作",
                            tint = AppColors.TextSecondary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LaundryOrderCard(
    order: UjingOrderBrief,
    isSaved: Boolean,
    nowMsProvider: () -> Long,
    busy: Boolean,
    onOpenFlow: () -> Unit,
    onAction: (String) -> Unit
) {
    val statusText = buildList {
        UjingDeviceTypes.name(order.deviceTypeId, order.deviceTypeName)?.let { add(it) }
        val remark = order.statusRemark?.takeIf { it.isNotBlank() }
            ?: UjingOrderStatus.name(order.status).ifBlank { "进行中" }
        add(remark)
        if (order.isPauseStatus == true) add("已暂停")
    }.joinToString(" · ")
    val endAt = order.endAt()
    val st = order.status

    Card(
        onClick = onOpenFlow,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = AppColors.Card),
        border = BorderStroke(0.8.dp, AppColors.Border),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    order.title(),
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isSaved) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(AppColors.Accent.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("常用设备", fontSize = 11.sp, color = AppColors.Accent, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(statusText, fontSize = 12.sp, color = AppColors.TextSecondary)
            if (endAt != null) {
                Spacer(Modifier.height(6.dp))
                CountdownText(
                    endAt = endAt,
                    nowMsProvider = nowMsProvider,
                    fontWeight = FontWeight.SemiBold,
                    activeColor = AppColors.TextPrimary
                )
            } else if (order.isPauseStatus == true) {
                Spacer(Modifier.height(6.dp))
                Text("机器暂停中，暂不倒计时", fontSize = 12.sp, color = AppColors.Warning)
            }

            if (st in setOf(10, 17, 20, 30, 40)) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (st) {
                        10, 17 -> {
                            TextButton(enabled = !busy, onClick = { onAction("cancel") }) {
                                Text("取消", fontSize = 12.sp, color = AppColors.Danger)
                            }
                            Spacer(Modifier.width(4.dp))
                            Button(
                                enabled = !busy,
                                onClick = onOpenFlow,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
                            ) { Text("去支付", fontSize = 12.sp) }
                        }
                        20 -> {
                            if (UjingOrderActionPolicy.canCancelInList(st)) {
                                TextButton(enabled = !busy, onClick = { onAction("cancel") }) {
                                    Text("取消", fontSize = 12.sp, color = AppColors.Danger)
                                }
                                Spacer(Modifier.width(4.dp))
                            }
                            Button(
                                enabled = !busy,
                                onClick = { onAction("start") },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
                            ) { Text(if (busy) "启动中…" else "立即启动", fontSize = 12.sp) }
                        }
                        30, 40 -> {
                            val nextAction = if (order.isPauseStatus == true) "continue" else "stop"
                            OutlinedButton(
                                enabled = !busy,
                                onClick = { onAction(nextAction) },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text(
                                    if (order.isPauseStatus == true) "继续" else "暂停",
                                    fontSize = 12.sp,
                                    color = AppColors.Accent
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManualQrInputDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var input by remember { mutableStateOf("https://q.ujing.com.cn/ucqrc/index.html?cd=") }
    ScreenCenteredAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手动输入二维码", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(
                    "无法扫码时，可粘贴洗衣机机身二维码的完整链接。",
                    fontSize = 12.sp,
                    color = AppColors.TextSecondary
                )
                Spacer(Modifier.height(10.dp))
                StableOutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("二维码链接") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(input.trim()) },
                enabled = input.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
            ) { Text("查询并加入") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

private val TIME_HM_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val TIME_HMS_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.getDefault())

private fun formatTimeHm(ts: Long): String =
    Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).format(TIME_HM_FORMATTER)

private fun formatTimeHms(ts: Long): String =
    Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).format(TIME_HMS_FORMATTER)

@Composable
private fun CountdownText(
    endAt: Long,
    nowMsProvider: () -> Long,
    fontWeight: FontWeight,
    activeColor: Color
) {
    val nowMs = nowMsProvider()
    val finished = endAt <= nowMs
    Text(
        text = formatCountdown(endAt, nowMs),
        fontSize = 13.sp,
        fontWeight = fontWeight,
        color = if (finished) AppColors.Accent else activeColor
    )
}

private fun formatCountdown(endAt: Long, nowMs: Long): String {
    if (endAt <= nowMs) return "可能已经洗完，请刷新确认"
    val remainSec = ((endAt - nowMs) / 1000L).toInt()
    val duration = UjingOrderActionPolicy.formatRemainingDuration(remainSec)
    val eta = formatTimeHm(endAt)
    return "剩余 $duration · 预计 $eta 洗完"
}
