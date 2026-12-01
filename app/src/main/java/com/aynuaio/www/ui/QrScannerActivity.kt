package com.aynuaio.www.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.aynuaio.www.R
import com.aynuaio.www.ui.theme.LaundryDarkAccent
import com.aynuaio.www.ui.theme.LinYuThemeSpecific
import com.aynuaio.www.ui.theme.PageAccent
import com.aynuaio.www.ui.theme.ThemeMode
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
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = AndroidColor.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = AndroidColor.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        val hasFlash = packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
        val themeMode = try {
            ThemeMode.valueOf(PrefsHelper.themeMode)
        } catch (_: Exception) {
            ThemeMode.LIGHT
        }

        setContent {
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
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scanBoxSize = 252.dp
    val scanFramePx = remember(density) { with(density) { (scanBoxSize * 1.35f).roundToPx() } }

    var torchOn by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var barcodeViewRef by remember { mutableStateOf<BarcodeView?>(null) }

    DisposableEffect(lifecycle, barcodeViewRef) {
        val view = barcodeViewRef ?: return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    cameraError = null
                    view.resume()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    if (torchOn) {
                        torchOn = false
                        runCatching { view.setTorch(false) }
                    }
                    view.pause()
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            view.resume()
        }
        onDispose {
            lifecycle.removeObserver(observer)
            runCatching { view.setTorch(false) }
            view.pause()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B111C))
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                BarcodeView(context).apply {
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
            }
        )

        if (cameraError == null) {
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
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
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
        if (cameraError == null) {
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

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val boxPx = with(density) { scanBoxSize.toPx() }
        val cornerPx = with(density) { 24.dp.toPx() }
        val bracketStrokePx = with(density) { 3.5.dp.toPx() }
        val bracketArmPx = with(density) { 26.dp.toPx() }
        val borderStrokePx = with(density) { 1.dp.toPx() }
        val beamHeightPx = with(density) { 44.dp.toPx() }
        val verticalBias = 0.44f

        val boxTopDp = with(density) {
            ((constraints.maxHeight - boxPx) * verticalBias).coerceAtLeast(0f).toDp()
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        ) {
            val left = (size.width - boxPx) / 2f
            val top = ((size.height - boxPx) * verticalBias).coerceAtLeast(0f)
            val right = left + boxPx
            val bottom = top + boxPx
            val boxRect = Rect(left, top, right, bottom)
            val roundRect = RoundRect(boxRect, CornerRadius(cornerPx, cornerPx))
            val cutoutPath = Path().apply { addRoundRect(roundRect) }

            // 1. 柔和暗色遮罩
            drawRect(color = Color(0x8F0B111C))

            // 2. 圆角透明取景镂空
            drawRoundRect(
                color = Color.Transparent,
                topLeft = Offset(left, top),
                size = Size(boxPx, boxPx),
                cornerRadius = CornerRadius(cornerPx, cornerPx),
                blendMode = BlendMode.Clear
            )

            // 3. 取景框内循环扫描光带
            clipPath(cutoutPath) {
                val beamTop = top - beamHeightPx + (boxPx + beamHeightPx) * beamProgress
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
                    topLeft = Offset(left, beamTop),
                    size = Size(boxPx, beamHeightPx)
                )
            }

            // 4. 极细玻璃边框
            drawRoundRect(
                color = Color.White.copy(alpha = 0.24f),
                topLeft = Offset(left, top),
                size = Size(boxPx, boxPx),
                cornerRadius = CornerRadius(cornerPx, cornerPx),
                style = Stroke(width = borderStrokePx)
            )

            // 5. 洗衣绿四角圆弧折角标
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
                    iconRes = R.drawable.ic_flashlight,
                    label = if (torchOn) "关闭照明" else "手电筒",
                    active = torchOn,
                    accentColor = accentColor,
                    onClick = onToggleTorch
                )
            }
            ScannerCapsuleAction(
                iconRes = R.drawable.ic_edit_square,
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
    iconRes: Int,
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
            painter = painterResource(iconRes),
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
