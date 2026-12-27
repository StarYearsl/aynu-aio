package com.aynuaio.www.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.view.MotionEvent
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner as ComposeLocalLifecycleOwner
import com.aynuaio.www.pickup.IdentityCodePolicy
import com.aynuaio.www.pickup.IdentityUrlPolicy
import com.aynuaio.www.pickup.PddFullscreenHost
import com.aynuaio.www.pickup.PddIdentityWebView
import com.aynuaio.www.pickup.PddPresentationPolicy
import com.aynuaio.www.pickup.PddStage
import com.aynuaio.www.pickup.PickupIdentityController
import com.aynuaio.www.pickup.PickupIdentityPolicy
import com.aynuaio.www.pickup.PickupRecoveryPolicy
import com.aynuaio.www.pickup.PickupPlatform
import com.aynuaio.www.pickup.TaobaoLoginWebView
import com.aynuaio.www.pickup.TaobaoStage
import com.aynuaio.www.ui.theme.AppColors
import com.aynuaio.www.ui.theme.LinYuThemeSpecific
import com.aynuaio.www.ui.theme.PageAccent
import com.aynuaio.www.ui.theme.ThemeMode
import com.google.zxing.BarcodeFormat
import com.google.zxing.oned.Code128Writer
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.max

@Composable
internal fun PickupIdentitySection(controller: PickupIdentityController, active: Boolean) {
    var magnifyCode by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(active, controller.selectedPlatform) {
        if (!active || controller.selectedPlatform != PickupPlatform.TAOBAO) {
            controller.cancelTaobaoLogin()
        }
        if (!active) magnifyCode = null
    }
    if (controller.appLogoutCleanupPending) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "取件码",
                color = AppColors.TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.heightIn(min = 36.dp).wrapContentHeight(Alignment.CenterVertically)
            )
            BaseCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PickupStatusRow(
                        if (controller.appLogoutCleanupFailed) {
                            "取件平台登录状态清除失败，已阻止继续使用原会话。请重试或清除应用数据。"
                        } else {
                            "正在清除取件平台登录状态，完成前无法使用取件码…"
                        }
                    )
                    if (controller.appLogoutCleanupFailed) {
                        Button(
                            onClick = controller::retryAppLogoutCleanup,
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("重试清理") }
                    }
                }
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "取件码",
            color = AppColors.TextPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.heightIn(min = 36.dp).wrapContentHeight(Alignment.CenterVertically)
        )
        BaseCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.fillMaxWidth()) {
                    if (controller.selectedPlatform == PickupPlatform.TAOBAO) {
                        TaobaoPlatformCard(
                            controller = controller,
                            active = active,
                            onMagnify = { code -> magnifyCode = code }
                        )
                    }
                    // Keep the same PDD WebView composed and alive while Taobao is selected;
                    // only its presentation is collapsed to zero size and paused.
                    Box(
                        Modifier.then(
                            if (controller.selectedPlatform == PickupPlatform.PDD) Modifier.fillMaxWidth()
                            else Modifier.size(0.dp)
                        )
                    ) {
                        PddPlatformCard(
                            controller = controller,
                            active = active && controller.selectedPlatform == PickupPlatform.PDD
                        )
                    }
                }
                PlatformSwitch(
                    selected = controller.selectedPlatform,
                    onSelect = controller::selectPlatform
                )
            }
        }
    }

    if (active && controller.selectedPlatform == PickupPlatform.TAOBAO && controller.taobaoLoginOpen) {
        TaobaoLoginDialog(
            onCancel = controller::cancelTaobaoLogin,
            onDone = controller::onTaobaoLoginFinished
        )
    }
    val code = magnifyCode
    if (active && code != null) {
        MagnifyDialog(code = code, remainingProvider = controller::taobaoRemainingMs, onClose = { magnifyCode = null })
    }
}

@Composable
private fun PlatformSwitch(selected: PickupPlatform, onSelect: (PickupPlatform) -> Unit) {
    val items = PickupPlatform.entries
    val isDark = AppColors.isDark
    val accent = AppColors.Accent
    val onAccent = if (accent.luminance() > 0.5f) Color(0xFF0F172A) else Color.White
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = if (isDark) Color(0xFF1A202C) else Color(0xFFF1F5F9),
        border = BorderStroke(1.dp, AppColors.Border),
        modifier = Modifier.fillMaxWidth()
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(4.dp)) {
            val itemWidth = maxWidth / items.size
            val index = items.indexOf(selected).coerceAtLeast(0)
            val offset by animateDpAsState(
                targetValue = itemWidth * index,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = 380f),
                label = "PickupPlatformOffset"
            )
            val pillColor by animateColorAsState(accent, tween(220), label = "PickupPillColor")
            Surface(
                modifier = Modifier.offset { IntOffset(offset.roundToPx(), 0) }.width(itemWidth).height(40.dp),
                shape = RoundedCornerShape(20.dp),
                color = pillColor,
                shadowElevation = 2.dp
            ) {}
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                items.forEach { platform ->
                    val isSelected = platform == selected
                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) onAccent else AppColors.TextSecondary,
                        animationSpec = tween(180),
                        label = "PickupPlatformText"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { if (!isSelected) onSelect(platform) }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(platform.label, color = contentColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

// ── Taobao / Cainiao ──

@Composable
private fun TaobaoPlatformCard(
    controller: PickupIdentityController,
    active: Boolean,
    onMagnify: (String) -> Unit
) {
    val state = controller.taobao
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.stage, active) {
        now = System.currentTimeMillis()
        if (active && state.stage == TaobaoStage.READY) {
            while (isActive) {
                now = System.currentTimeMillis()
                delay(250)
            }
        }
    }
    val remaining = (state.expiresAt - now).coerceAtLeast(0L)
    val displayable = PickupIdentityPolicy.isDisplayable(state.stage, state.code, state.expiresAt, now)
    var confirmLogout by remember { mutableStateOf(false) }
    val loggingOut = state.message == "正在退出…"

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            loggingOut || state.stage == TaobaoStage.LOADING -> {
                PickupLoadingRow(if (loggingOut) "正在退出…" else "正在获取身份码…")
            }
            displayable && state.code != null -> {
                PickupStatusRow("有效期 ${IdentityCodePolicy.formatRemaining(remaining)}")
                PickupBarcodeFrame {
                    Code128Barcode(
                        code = state.code,
                        modifier = Modifier.fillMaxWidth().height(104.dp)
                    )
                }
                Text(
                    state.code,
                    color = AppColors.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
                PickupActionBar(
                    secondary = listOf(
                        PickupAction("刷新", controller::refreshTaobao),
                        PickupAction("放大") { state.code?.let(onMagnify) }
                    ),
                    onLogout = { confirmLogout = true }
                )
            }
            else -> {
                PickupStatusRow(state.message ?: defaultTaobaoMessage(state.stage))
                val primary = when (state.stage) {
                    TaobaoStage.LOGIN_REQUIRED -> PickupAction("登录淘宝", controller::requestTaobaoLogin)
                    TaobaoStage.NEED_VERIFY -> PickupAction("前往官方验证", controller::requestTaobaoLogin)
                    else -> PickupAction("刷新", controller::refreshTaobao)
                }
                val secondary = if (state.stage != TaobaoStage.LOGIN_REQUIRED &&
                    state.stage != TaobaoStage.NEED_VERIFY &&
                    state.stage != TaobaoStage.NEED_BIND &&
                    state.stage != TaobaoStage.IDLE
                ) listOf(PickupAction("重新登录", controller::requestTaobaoLogin)) else emptyList()
                PickupActionBar(
                    primary = primary,
                    secondary = secondary,
                    onLogout = { confirmLogout = true }
                )
            }
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出淘宝登录？") },
            text = { Text("仅清除本功能中的淘宝 / 菜鸟登录状态，不影响拼多多。") },
            confirmButton = {
                TextButton(onClick = { confirmLogout = false; controller.logoutTaobao() }) {
                    Text("退出", color = AppColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) {
                    Text("取消", color = AppColors.TextPrimary)
                }
            }
        )
    }
}

private fun defaultTaobaoMessage(stage: TaobaoStage): String = when (stage) {
    TaobaoStage.IDLE -> "点击刷新获取身份码"
    TaobaoStage.LOADING -> "正在获取身份码…"
    TaobaoStage.READY -> "身份码加载中"
    TaobaoStage.EXPIRED -> "身份码已过期，请刷新"
    TaobaoStage.LOGIN_REQUIRED -> "请先登录淘宝"
    TaobaoStage.NEED_VERIFY -> "请在官方页面完成验证"
    TaobaoStage.NEED_BIND -> "请先在菜鸟绑定取件手机号"
    TaobaoStage.UNSUPPORTED_FORMAT -> "身份码格式不受支持"
    TaobaoStage.INVALID_EXPIRY -> "未获取到有效有效期"
    TaobaoStage.NETWORK_ERROR -> "网络异常，请稍后重试"
    TaobaoStage.SERVICE_UNAVAILABLE -> "服务暂不可用，请稍后重试"
}

@Composable
private fun Code128Barcode(code: String, modifier: Modifier = Modifier) {
    val matrix = remember(code) {
        runCatching {
            Code128Writer().encode(code, BarcodeFormat.CODE_128, 0, 1)
        }.getOrNull()
    }
    if (matrix == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("条码绘制失败", color = AppColors.Danger, fontSize = 13.sp)
        }
        return
    }
    Canvas(modifier.background(Color.White)) {
        drawRect(Color.White, size = size)
        val scale = max(1, (size.width.toInt() / matrix.width))
        val totalWidth = matrix.width * scale
        val left = ((size.width.toInt() - totalWidth) / 2).coerceAtLeast(0)
        val top = (8.dp.toPx()).toInt()
        val barHeight = (size.height.toInt() - top * 2).coerceAtLeast(1)
        var x = 0
        while (x < matrix.width) {
            if (matrix.get(x, 0)) {
                var end = x + 1
                while (end < matrix.width && matrix.get(end, 0)) end++
                drawRect(
                    Color.Black,
                    topLeft = Offset((left + x * scale).toFloat(), top.toFloat()),
                    size = Size(((end - x) * scale).toFloat(), barHeight.toFloat())
                )
                x = end
            } else {
                x++
            }
        }
    }
}

@Composable
private fun TaobaoLoginDialog(onCancel: () -> Unit, onDone: () -> Unit) {
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val view = LocalView.current
        val dialogWindow = remember(view) { (view.parent as? DialogWindowProvider)?.window }
        val lifecycle = ComposeLocalLifecycleOwner.current.lifecycle
        val holder = remember { arrayOfNulls<TaobaoLoginWebView>(1) }
        var loadMessage by remember { mutableStateOf<String?>(null) }

        DisposableEffect(lifecycle, dialogWindow) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> holder[0]?.onPause()
                    Lifecycle.Event.ON_RESUME -> holder[0]?.onResume()
                    else -> {}
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        DisposableEffect(Unit) {
            onDispose {
                holder[0]?.destroyPage()
                holder[0] = null
            }
        }

        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                PickupFullscreenTopBar(
                    title = "淘宝登录",
                    onBack = onCancel,
                    backLabel = "取消",
                    actionLabel = "完成登录",
                    onAction = onDone,
                    modifier = Modifier.statusBarsPadding()
                )
                loadMessage?.let {
                    Text(it, color = AppColors.Danger, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { ctx ->
                        TaobaoLoginWebView(
                            ctx,
                            object : TaobaoLoginWebView.Listener {
                                override fun onBlocked() {
                                    loadMessage = "已阻止未验证的跳转"
                                }
                                override fun onSslError() {
                                    loadMessage = "安全连接验证失败，请检查网络或手机日期"
                                }
                                override fun onLoadError() {
                                    loadMessage = "页面加载失败，请检查网络后重试"
                                }
                            }
                        ).also { holder[0] = it }
                    }
                )
            }
        }
    }
}

@Composable
private fun MagnifyDialog(code: String, remainingProvider: () -> Long, onClose: () -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val view = LocalView.current
        val dialogWindow = remember(view) { (view.parent as? DialogWindowProvider)?.window }
        val lifecycle = ComposeLocalLifecycleOwner.current.lifecycle
        var foreground by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
        var remainingMs by remember { mutableLongStateOf(remainingProvider()) }

        DisposableEffect(lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> foreground = true
                    Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> foreground = false
                    else -> {}
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        DisposableEffect(dialogWindow, foreground) {
            if (dialogWindow != null) {
                val attrs = dialogWindow.attributes
                attrs.screenBrightness = PickupIdentityPolicy.brightnessForMagnified(true, foreground)
                    ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                dialogWindow.attributes = attrs
            }
            onDispose {
                if (dialogWindow != null) {
                    val attrs = dialogWindow.attributes
                    attrs.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    dialogWindow.attributes = attrs
                }
            }
        }
        LaunchedEffect(Unit) {
            while (isActive) {
                remainingMs = remainingProvider()
                delay(500)
            }
        }

        Surface(color = Color.White, modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                PickupFullscreenTopBar(
                    title = "淘宝身份码",
                    onBack = onClose,
                    backLabel = "返回",
                    contentColor = Color.Black,
                    containerColor = Color.White,
                    modifier = Modifier.statusBarsPadding()
                )
                Column(
                    Modifier.fillMaxSize().weight(1f).navigationBarsPadding().padding(horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Code128Barcode(code = code, modifier = Modifier.fillMaxWidth().height(210.dp))
                    Spacer(Modifier.height(18.dp))
                    Text(
                        code,
                        color = Color.Black,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "有效期 ${IdentityCodePolicy.formatRemaining(remainingMs)}",
                        color = Color(0xFF4B5563),
                        fontSize = 14.sp
                    )
                }
            }
        }
    }
}

// ── Pinduoduo ──

private fun pddStatusMessage(stage: PddStage, message: String?): String? = when (stage) {
    PddStage.READY -> null
    PddStage.IDLE, PddStage.LOADING_LOGIN -> "使用拼多多扫一扫登录"
    PddStage.NEED_LOGIN -> message ?: "使用拼多多扫一扫登录"
    PddStage.WAITING_CONFIRMATION -> message ?: "请使用拼多多扫一扫确认"
    PddStage.VERIFICATION -> message ?: "请在官方页面完成验证"
    PddStage.LOADING_IDENTITY -> message ?: "正在加载官方身份码…"
    PddStage.EXPIRED -> message ?: "身份码已失效，请刷新"
    PddStage.NETWORK_ERROR -> message ?: "网络异常，请检查网络后重试"
    PddStage.SERVICE_UNAVAILABLE -> message ?: "官方网页暂时不可用，请稍后重试"
    PddStage.SSL_ERROR -> message ?: "安全连接验证失败，请检查网络或手机日期"
    PddStage.DEGRADED -> message ?: "官方页面暂不可用，请重试"
}

@Composable
private fun PddPlatformCard(controller: PickupIdentityController, active: Boolean) {
    val context = LocalContext.current
    val stage = controller.pdd.stage
    var confirmLogout by remember { mutableStateOf(false) }
    var pendingQr by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var pendingQrConfirm by remember { mutableStateOf<Pair<Long, String>?>(null) }
    val webHolder = remember { arrayOfNulls<PddIdentityWebView>(1) }
    val inlineHolder = remember { arrayOfNulls<FrameLayout>(1) }
    val compactHeight = remember(controller.pddGeneration) { mutableIntStateOf(0) }
    val compactIsolated = remember(controller.pddGeneration) { mutableStateOf(false) }
    val activity = remember(context) { context.findHostActivity() }
    val fullscreenHost = remember(activity) { activity?.let { PddFullscreenHost(it) } }
    val topBar = remember(activity) {
        activity?.let { act ->
            ComposeView(act).apply {
                setContent {
                    // Official PDD page is light; keep the shared return bar light and readable.
                    LinYuThemeSpecific(mode = ThemeMode.LIGHT, pageAccent = PageAccent.YELLOW) {
                        PickupFullscreenTopBar(
                            title = "拼多多",
                            onBack = { controller.collapsePddFullscreen() }
                        )
                    }
                }
            }
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val pending = pendingQr
        pendingQr = null
        if (granted && pending != null) {
            controller.handlePddQrPayload(pending.first, pending.second, userConfirmed = true)
        } else if (!granted && pending != null) {
            Toast.makeText(context, "需要存储权限才能临时保存登录二维码", Toast.LENGTH_SHORT).show()
        }
    }
    val loggingOut = controller.pddLoggingOut
    val fullscreen = controller.pddFullscreen && !loggingOut
    val showInlineWeb = PddPresentationPolicy.showInlineWeb(stage, fullscreen, loggingOut)
    val displayInlineWeb = showInlineWeb && compactHeight.intValue > 0
    val loadingText = when {
        loggingOut -> "正在退出…"
        stage == PddStage.LOADING_IDENTITY -> "正在加载官方身份码…"
        showInlineWeb && active && compactHeight.intValue <= 0 -> "正在整理官方条码…"
        else -> null
    }

    LaunchedEffect(controller.pddGeneration) {
        pendingQrConfirm = null
        pendingQr = null
    }
    DisposableEffect(fullscreenHost) {
        onDispose { fullscreenHost?.destroy() }
    }
    LaunchedEffect(fullscreen) {
        if (fullscreen) compactIsolated.value = false
    }
    if (fullscreen) {
        BackHandler { controller.collapsePddFullscreen() }
    }

    Column(Modifier.fillMaxWidth()) {
        val headerText = if (loadingText == null && !loggingOut) pddStatusMessage(stage, controller.pdd.message) else null
        val headerFullscreen = stage == PddStage.EXPIRED || stage == PddStage.NETWORK_ERROR ||
            stage == PddStage.SERVICE_UNAVAILABLE || stage == PddStage.SSL_ERROR
        if (loadingText != null) {
            PickupLoadingRow(loadingText)
        } else if (!loggingOut && (headerText != null || headerFullscreen)) {
            PickupStatusRow(headerText) {
                if (headerFullscreen) {
                    TextButton(
                        onClick = controller::requestPddFullscreen,
                        colors = ButtonDefaults.textButtonColors(contentColor = AppColors.TextPrimary),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) { Text("全屏", fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        if (!loggingOut && !controller.pddSecureBridgeAvailable) {
            PickupStatusRow("当前系统 WebView 不支持安全消息桥，已禁用页面二维码保存；请升级系统 WebView，或使用下方官方 App/扫一扫操作。")
            Spacer(Modifier.height(10.dp))
        }
        if (!loggingOut) {
            key(controller.pddGeneration) {
                val initialStarted = remember { booleanArrayOf(false) }
                val foregroundSeen = remember { booleanArrayOf(false) }
                val autoAttempted = remember { booleanArrayOf(false) }
                LaunchedEffect(active, controller.pddGeneration) {
                    if (!active) autoAttempted[0] = false
                }
                PickupBarcodeFrame(visible = displayInlineWeb) {
                AndroidView(
                    modifier = Modifier.fillMaxWidth()
                        .height(if (displayInlineWeb) (compactHeight.intValue + 1).dp else 0.dp),
                    factory = { ctx ->
                        val inline = FrameLayout(ctx)
                        inlineHolder[0] = inline
                        PddIdentityWebView(
                            ctx,
                            controller.pddGeneration,
                            object : PddIdentityWebView.Listener {
                                override fun onStage(generation: Long, stage: PddStage, message: String?) {
                                    controller.pddOnStage(generation, stage, message)
                                    if (stage == PddStage.READY) controller.onPddAuthReadyOrLeft()
                                }

                                override fun onQrPayload(generation: Long, base64Png: String) {
                                    // Page messages are untrusted hints: require explicit native confirmation.
                                    pendingQrConfirm = generation to base64Png
                                }

                                override fun onRequestFullscreen(generation: Long) {
                                    controller.pddRequestFullscreen(generation)
                                }

                                override fun onCompactMetrics(generation: Long, isolated: Boolean, heightDp: Int) {
                                    if (generation != controller.pddGeneration) return
                                    compactIsolated.value = isolated
                                    compactHeight.intValue = PddPresentationPolicy.compactHeightAfterMetric(
                                        previous = compactHeight.intValue,
                                        isolated = isolated,
                                        measured = heightDp
                                    )
                                }

                                override fun onExternalAppLink(generation: Long, link: String) {
                                    controller.openPddAppLinkFromWeb(generation, link)
                                }

                                override fun onNotice(message: String) {
                                    Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
                                }

                                override fun onWebGone(generation: Long) {
                                    controller.pddOnWebGone(generation)
                                }

                                override fun onSecureBridgeState(generation: Long, available: Boolean) {
                                    controller.pddOnSecureBridgeState(generation, available)
                                }
                            }
                        ).also { web ->
                            inline.addView(
                                web,
                                FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.MATCH_PARENT
                                )
                            )
                            webHolder[0] = web
                            web.setHiddenForRecovery(!fullscreen && !(displayInlineWeb && active))
                            web.setOnTouchListener { v, event ->
                                when (event.action) {
                                    MotionEvent.ACTION_DOWN -> v.parent?.requestDisallowInterceptTouchEvent(true)
                                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.parent?.requestDisallowInterceptTouchEvent(false)
                                }
                                false
                            }
                        }
                        inline
                    }
                )
                }
                DisposableEffect(controller.pddGeneration) {
                    onDispose {
                        fullscreenHost?.releaseWeb()
                        webHolder[0]?.destroyPage()
                        webHolder[0] = null
                        inlineHolder[0] = null
                    }
                }
                DisposableEffect(active, controller.pddGeneration) {
                    val web = webHolder[0]
                    if (active) {
                        val external = controller.consumePddExternalReturn()
                        if (external) controller.onPddAuthReadyOrLeft()
                        if (web != null && initialStarted[0] && foregroundSeen[0]) {
                            web.onForegroundResumed()
                        }
                        foregroundSeen[0] = true
                    } else {
                        web?.onBackgroundPaused()
                    }
                    onDispose {}
                }
                SideEffect {
                    val host = fullscreenHost ?: return@SideEffect
                    val web = webHolder[0] ?: return@SideEffect
                    val inline = inlineHolder[0] ?: return@SideEffect
                    if (fullscreen) {
                        host.show(web, inline, topBar, "拼多多") { controller.collapsePddFullscreen() }
                    } else {
                        host.hideTo(inline)
                    }
                    // Returning from fullscreen: keep the WebView hidden until card isolation
                    // has been re-applied so the full official page never flashes in the card.
                    web.alpha = if (fullscreen || compactIsolated.value) 1f else 0f
                    web.setHiddenForRecovery(!fullscreen && !(displayInlineWeb && active))
                    if ((fullscreen || showInlineWeb) && !initialStarted[0]) {
                        initialStarted[0] = true
                        web.startInitial()
                    }
                    web.setCompactCardMode(PddPresentationPolicy.compactCardMode(stage, fullscreen))
                    // Previously-ready device: try the official entry page once per active card
                    // entry (process restart / tab / platform switch). Never assumes login and
                    // never opens the QR popup or full-screen login automatically.
                    if (active && PickupRecoveryPolicy.shouldAutoAttemptOnActiveEntry(
                            hint = controller.pddEverReadyHint,
                            stage = stage,
                            fullscreen = fullscreen,
                            loggingOut = loggingOut,
                            attemptedThisEntry = autoAttempted[0]
                        )
                    ) {
                        autoAttempted[0] = true
                        web.autoRecoverOfficialPage()
                    }
                }
            }
            if (displayInlineWeb && loadingText == null) {
                Spacer(Modifier.height(10.dp))
            }
            if (loadingText == null) {
                PddActionBar(
                    stage = stage,
                    onLogin = {
                        controller.requestPddFullscreen()
                        webHolder[0]?.openLoginQr()
                    },
                    onFullscreen = controller::requestPddFullscreen,
                    onRefresh = {
                        val web = webHolder[0]
                        if (web == null) controller.retryPdd() else web.refreshFromNative()
                    },
                    onRetry = {
                        val hadAuthorizedHint = controller.pddEverReadyHint
                        controller.retryPdd()
                        if (controller.pddFullscreen) controller.collapsePddFullscreen()
                        // Previously-ready devices recover via the hidden one-shot official page
                        // attempt on the new generation; first-time users retry in full-screen
                        // without automatically opening the QR popup.
                        if (!hadAuthorizedHint) controller.requestPddFullscreen()
                    },
                    onOfficialApp = controller::openPddIdentityApp,
                    onOfficialScanApp = controller::openPddScanApp,
                    onLogout = { confirmLogout = true }
                )
            }
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出拼多多登录？") },
            text = { Text("仅清除本功能中的拼多多登录状态，不影响淘宝。") },
            confirmButton = {
                TextButton(onClick = { confirmLogout = false; controller.logoutPdd() }) {
                    Text("退出", color = AppColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) {
                    Text("取消", color = AppColors.TextPrimary)
                }
            }
        )
    }

    pendingQrConfirm?.let { (generation, base64Png) ->
        AlertDialog(
            onDismissRequest = { pendingQrConfirm = null },
            title = { Text("保存二维码并打开拼多多？") },
            text = { Text("确认后将临时保存刚生成的登录二维码并打开拼多多扫一扫。二维码仅保留约 5 分钟，请勿分享给他人。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingQrConfirm = null
                    if (Build.VERSION.SDK_INT < 29 &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                    ) {
                        pendingQr = generation to base64Png
                        permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    } else {
                        controller.handlePddQrPayload(generation, base64Png, userConfirmed = true)
                    }
                }) {
                    Text("继续")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingQrConfirm = null }) {
                    Text("取消", color = AppColors.TextPrimary)
                }
            }
        )
    }
}

@Composable
private fun PddActionBar(
    stage: PddStage,
    onLogin: () -> Unit,
    onFullscreen: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onOfficialApp: () -> Unit,
    onOfficialScanApp: () -> Unit,
    onLogout: () -> Unit
) {
    val lowKey = listOf(
        PickupAction("官方 App", onOfficialApp),
        PickupAction("扫一扫", onOfficialScanApp)
    )
    when (stage) {
        PddStage.READY -> PickupActionBar(
            secondary = listOf(PickupAction("刷新", onRefresh), PickupAction("放大", onFullscreen)),
            lowKey = lowKey,
            onLogout = onLogout
        )
        PddStage.IDLE, PddStage.NEED_LOGIN -> PickupActionBar(
            primary = PickupAction("扫码登录", onLogin),
            lowKey = lowKey,
            onLogout = onLogout
        )
        PddStage.WAITING_CONFIRMATION -> PickupActionBar(
            primary = PickupAction("继续扫码", onLogin),
            lowKey = lowKey,
            onLogout = onLogout
        )
        PddStage.VERIFICATION -> PickupActionBar(
            primary = PickupAction("继续验证", onFullscreen),
            lowKey = lowKey,
            onLogout = onLogout
        )
        PddStage.EXPIRED -> PickupActionBar(
            primary = PickupAction("刷新", onRefresh),
            lowKey = lowKey,
            onLogout = onLogout
        )
        PddStage.DEGRADED -> PickupActionBar(
            primary = PickupAction("全屏查看", onFullscreen),
            secondary = listOf(PickupAction("重试", onRetry)),
            lowKey = lowKey,
            onLogout = onLogout
        )
        else -> PickupActionBar(
            primary = PickupAction("重试", onRetry),
            lowKey = lowKey,
            onLogout = onLogout
        )
    }
}
