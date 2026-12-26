package com.aynuaio.www.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.Flashlight
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.SquarePen
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aynuaio.www.ui.theme.LaundryDarkAccent
import com.aynuaio.www.ui.theme.LinYuThemeSpecific
import com.aynuaio.www.ui.theme.PageAccent
import com.aynuaio.www.ui.theme.parseThemePreference
import com.aynuaio.www.ui.theme.resolve
import com.aynuaio.www.utils.PrefsHelper
import com.google.zxing.BarcodeFormat
import com.google.zxing.ResultPoint
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.journeyapps.barcodescanner.camera.CameraSettings
import java.util.concurrent.atomic.AtomicBoolean
import com.journeyapps.barcodescanner.Size as ZxingSize

/**
 * 竖屏二维码扫描页：复用 ZXing `BarcodeView` 进行底层预览与解码，
 * 上层采用与主界面统一的液态玻璃 + 洗衣清新绿 Compose UI。
 */
class QrScannerActivity : ComponentActivity() {
    companion object {
        const val EXTRA_QR_CONTENT = "extra_qr_content"
        const val EXTRA_OPEN_MANUAL_INPUT = "extra_open_manual_input"
    }

    private val resultDelivered = AtomicBoolean(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )

        val hasFlash = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
        val themePreference = parseThemePreference(PrefsHelper.themeMode)

        setContent {
            val themeMode = themePreference.resolve(isSystemInDarkTheme())
            LinYuThemeSpecific(mode = themeMode, pageAccent = PageAccent.GREEN) {
                QrScannerScreen(
                    lifecycle = lifecycle,
                    hasFlash = hasFlash,
                    onBack = { finish() },
                    onManualInput = {
                        if (resultDelivered.compareAndSet(false, true)) {
                            setResult(
                                RESULT_OK,
                                Intent().putExtra(EXTRA_OPEN_MANUAL_INPUT, true)
                            )
                            finish()
                        }
                    },
                    onScanned = { content ->
                        if (resultDelivered.compareAndSet(false, true)) {
                            setResult(
                                RESULT_OK,
                                Intent().putExtra(EXTRA_QR_CONTENT, content)
                            )
                            finish()
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun QrScannerScreen(
    lifecycle: Lifecycle,
    hasFlash: Boolean,
    onBack: () -> Unit,
    onManualInput: () -> Unit,
    onScanned: (String) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scanBoxSize = 252.dp
    val scanFramePx = remember(density) { with(density) { (scanBoxSize * 1.35f).roundToPx() } }

    fun checkCameraGranted(): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.CAMERA
    ) == PackageManager.PERMISSION_GRANTED

    var hasCameraPermission by remember { mutableStateOf(checkCameraGranted()) }
    var hasAttemptedRequest by remember { mutableStateOf(false) }
    var deniedAfterRequest by remember { mutableStateOf(false) }
    var torchOn by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var barcodeViewRef by remember { mutableStateOf<BarcodeView?>(null) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        deniedAfterRequest = !granted
        if (granted) cameraError = null
    }

    fun openAppSettings() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    // 首次进入无权限时主动触发一次系统授权请求（如进程重建或外部撤销后恢复）
    LaunchedEffect(Unit) {
        if (!hasCameraPermission && !hasAttemptedRequest) {
            hasAttemptedRequest = true
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    DisposableEffect(lifecycle, barcodeViewRef, hasCameraPermission) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    val granted = checkCameraGranted()
                    hasCameraPermission = granted
                    if (granted) {
                        cameraError = null
                        barcodeViewRef?.resume()
                    } else {
                        barcodeViewRef?.pause()
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    if (torchOn) {
                        torchOn = false
                        runCatching { barcodeViewRef?.setTorch(false) }
                    }
                    barcodeViewRef?.pause()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (hasCameraPermission && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            barcodeViewRef?.resume()
        }
        onDispose {
            lifecycle.removeObserver(observer)
            runCatching { barcodeViewRef?.setTorch(false) }
            barcodeViewRef?.pause()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B111C))
    ) {
        if (hasCameraPermission) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    BarcodeView(ctx).apply {
                        decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
                        cameraSettings = CameraSettings().apply {
                            isAutoFocusEnabled = true
                            focusMode = CameraSettings.FocusMode.CONTINUOUS
                        }
                        framingRectSize = ZxingSize(scanFramePx, scanFramePx)
                        addStateListener(object : CameraPreview.StateListener {
                            override fun previewSized() = Unit
                            override fun previewStarted() {
                                cameraError = null
                            }
                            override fun previewStopped() = Unit
                            override fun cameraError(error: Exception?) {
                                cameraError = "无法启动相机"
                            }
                            override fun cameraClosed() = Unit
                        })
                        decodeSingle(object : BarcodeCallback {
                            override fun barcodeResult(result: BarcodeResult?) {
                                val text = result?.text?.trim()
                                if (!text.isNullOrEmpty()) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onScanned(text)
                                }
                            }

                            override fun possibleResultPoints(resultPoints: List<ResultPoint>?) = Unit
                        })
                        barcodeViewRef = this
                    }
                },
                onRelease = { view ->
                    runCatching { view.setTorch(false) }
                    view.pause()
                    if (barcodeViewRef === view) {
                        barcodeViewRef = null
                    }
                }
            )
        }

        if (!hasCameraPermission) {
            val activity = context as? ComponentActivity
            val permanentlyDenied = deniedAfterRequest && activity != null &&
                !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
            CameraPermissionCard(
                permanentlyDenied = permanentlyDenied,
                onRequestPermission = {
                    if (permanentlyDenied) openAppSettings()
                    else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                },
                onManualInput = onManualInput,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp)
            )
        } else if (cameraError == null) {
            ScannerOverlay(
                scanBoxSize = scanBoxSize,
                accentColor = LaundryDarkAccent
            )
        } else {
            CameraErrorCard(
                message = cameraError.orEmpty(),
                onBack = onBack,
                onManualInput = onManualInput,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp)
            )
        }

        // 顶部栏：返回 + 标题
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .align(Alignment.TopCenter)
        ) {
            Surface(
                modifier = Modifier
                    .size(42.dp)
                    .align(Alignment.CenterStart)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onBack),
                shape = CircleShape,
                color = Color(0x80141B26),
                border = BorderStroke(0.8.dp, Color(0x2EFFFFFF))
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Lucide.ArrowLeft,
                        contentDescription = "返回",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Text(
                text = "扫码",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.Center)
            )
        }

        // 底部液态玻璃悬浮胶囊操作栏
        if (hasCameraPermission && cameraError == null) {
            ScannerBottomCapsule(
                hasFlash = hasFlash,
                torchOn = torchOn,
                accentColor = LaundryDarkAccent,
                onToggleTorch = {
                    val next = !torchOn
                    torchOn = next
                    runCatching { barcodeViewRef?.setTorch(next) }
                },
                onManualInput = onManualInput,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 28.dp, start = 24.dp, end = 24.dp)
            )
        }
    }
}

@Composable
private fun ScannerOverlay(
    scanBoxSize: Dp,
    accentColor: Color
) {
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val boxPx = with(density) { scanBoxSize.toPx() }
        val cornerDp = 24.dp
        val cornerPx = with(density) { cornerDp.toPx() }
        val bracketStrokePx = with(density) { 3.5.dp.toPx() }
        val bracketArmPx = with(density) { 26.dp.toPx() }
        val borderStrokePx = with(density) { 1.dp.toPx() }
        val verticalBias = 0.44f

        val boxTopDp = with(density) {
            ((constraints.maxHeight - boxPx) * verticalBias).coerceAtLeast(0f).toDp()
        }
        val boxLeftDp = with(density) {
            ((constraints.maxWidth - boxPx) / 2f).coerceAtLeast(0f).toDp()
        }

        // 静态遮罩与取景框：使用 ClipOp.Difference 直接裁切圆角镂空，无需 Offscreen 离屏缓冲，且不随扫描动画每帧重绘
        Canvas(modifier = Modifier.fillMaxSize()) {
            val left = (size.width - boxPx) / 2f
            val top = ((size.height - boxPx) * verticalBias).coerceAtLeast(0f)
            val right = left + boxPx
            val bottom = top + boxPx
            val boxRect = Rect(left, top, right, bottom)
            val roundRect = RoundRect(boxRect, CornerRadius(cornerPx, cornerPx))
            val cutoutPath = Path().apply { addRoundRect(roundRect) }

            // 1. 柔和暗色遮罩（排除圆角取景框）
            clipPath(cutoutPath, clipOp = ClipOp.Difference) {
                drawRect(color = Color(0x8F0B111C))
            }

            // 2. 极细玻璃边框
            drawRoundRect(
                color = Color.White.copy(alpha = 0.24f),
                topLeft = Offset(left, top),
                size = Size(boxPx, boxPx),
                cornerRadius = CornerRadius(cornerPx, cornerPx),
                style = Stroke(width = borderStrokePx)
            )

            // 3. 洗衣绿四角圆弧折角标
            val r = cornerPx
            val d = r * 2f
            val arm = bracketArmPx
            val stroke = Stroke(width = bracketStrokePx, cap = StrokeCap.Round)

            // 左上
            drawPath(
                Path().apply {
                    moveTo(left, top + arm)
                    lineTo(left, top + r)
                    arcTo(Rect(left, top, left + d, top + d), 180f, 90f, false)
                    lineTo(left + arm, top)
                },
                color = accentColor,
                style = stroke
            )
            // 右上
            drawPath(
                Path().apply {
                    moveTo(right - arm, top)
                    lineTo(right - r, top)
                    arcTo(Rect(right - d, top, right, top + d), 270f, 90f, false)
                    lineTo(right, top + arm)
                },
                color = accentColor,
                style = stroke
            )
            // 右下
            drawPath(
                Path().apply {
                    moveTo(right, bottom - arm)
                    lineTo(right, bottom - r)
                    arcTo(Rect(right - d, bottom - d, right, bottom), 0f, 90f, false)
                    lineTo(right - arm, bottom)
                },
                color = accentColor,
                style = stroke
            )
            // 左下
            drawPath(
                Path().apply {
                    moveTo(left + arm, bottom)
                    lineTo(left + r, bottom)
                    arcTo(Rect(left, bottom - d, left + d, bottom), 90f, 90f, false)
                    lineTo(left, bottom - arm)
                },
                color = accentColor,
                style = stroke
            )
        }

        // 动态扫描光带隔离在取景框大小的独立 Canvas 中，避免全屏每帧重绘
        ScannerBeamOverlay(
            accentColor = accentColor,
            modifier = Modifier
                .offset(x = boxLeftDp, y = boxTopDp)
                .size(scanBoxSize)
                .clip(RoundedCornerShape(cornerDp))
        )

        Text(
            text = "对准洗衣机二维码",
            color = Color.White.copy(alpha = 0.88f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = boxTopDp + scanBoxSize + 20.dp)
        )
    }
}

@Composable
private fun ScannerBeamOverlay(
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "QrScanBeam")
    val beamProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "QrScanBeamProgress"
    )
    val beamHeightPx = with(LocalDensity.current) { 44.dp.toPx() }
    Canvas(modifier = modifier) {
        val beamTop = -beamHeightPx + (size.height + beamHeightPx) * beamProgress
        drawRect(
            brush = Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to Color.Transparent,
                    0.72f to accentColor.copy(alpha = 0.24f),
                    0.94f to accentColor.copy(alpha = 0.72f),
                    1.0f to accentColor
                ),
                startY = beamTop,
                endY = beamTop + beamHeightPx
            ),
            topLeft = Offset(0f, beamTop),
            size = Size(size.width, beamHeightPx)
        )
    }
}

@Composable
private fun ScannerBottomCapsule(
    hasFlash: Boolean,
    torchOn: Boolean,
    accentColor: Color,
    onToggleTorch: () -> Unit,
    onManualInput: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = Color(0x9E141B26),
        border = BorderStroke(1.dp, Color(0x2EFFFFFF)),
        shadowElevation = 10.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (hasFlash) {
                ScannerCapsuleAction(
                    icon = Lucide.Flashlight,
                    label = if (torchOn) "关闭照明" else "手电筒",
                    active = torchOn,
                    accentColor = accentColor,
                    onClick = onToggleTorch
                )
            }
            ScannerCapsuleAction(
                icon = Lucide.SquarePen,
                label = "手动输入",
                active = false,
                accentColor = accentColor,
                onClick = onManualInput
            )
        }
    }
}

@Composable
private fun ScannerCapsuleAction(
    icon: ImageVector,
    label: String,
    active: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    val bgColor = if (active) accentColor.copy(alpha = 0.22f) else Color.Transparent
    val contentColor = if (active) accentColor else Color.White.copy(alpha = 0.92f)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(22.dp))
            .background(bgColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = label,
            color = contentColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun CameraPermissionCard(
    permanentlyDenied: Boolean,
    onRequestPermission: () -> Unit,
    onManualInput: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = Color(0xE6161B22),
        border = BorderStroke(0.8.dp, Color(0x28FFFFFF))
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "需要相机权限才能扫码",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (permanentlyDenied) "请在系统设置中开启相机权限，或直接手动输入二维码链接"
                else "请授予相机权限以扫描洗衣机二维码",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 13.sp,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onManualInput,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color(0x38FFFFFF))
                ) {
                    Text("手动输入", color = Color.White)
                }
                Button(
                    onClick = onRequestPermission,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LaundryDarkAccent)
                ) {
                    Text(
                        if (permanentlyDenied) "去设置" else "授予权限",
                        color = Color(0xFF052E16),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun CameraErrorCard(
    message: String,
    onBack: () -> Unit,
    onManualInput: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = Color(0xE6161B22),
        border = BorderStroke(0.8.dp, Color(0x28FFFFFF))
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = message,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color(0x38FFFFFF))
                ) {
                    Text("返回", color = Color.White)
                }
                Button(
                    onClick = onManualInput,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LaundryDarkAccent)
                ) {
                    Text("手动输入", color = Color(0xFF052E16), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
