package com.aynuaio.www.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aynuaio.www.R
import com.aynuaio.www.data.UjingRepository
import com.aynuaio.www.utils.PrefsHelper
import com.aynuaio.www.utils.UserFeedback

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    viewModel: LoginViewModel = viewModel(),
    initialStep: LoginStep = LoginStep.QZXY,
    initialUjingPhone: String = "",
    onQzxyLoginSuccess: (String) -> Unit,
    onAllDone: () -> Unit
) {
    var animated by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (animated) 1f else 0.8f, tween(400), label = "LoginScale")

    val autofillManager = LocalAutofillManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val isUjingStep = viewModel.step == LoginStep.UJING
    val colorSpec = tween<Color>(durationMillis = 420, easing = FastOutSlowInEasing)
    val bgTop by animateColorAsState(
        if (isUjingStep) Color(0xFF0E9F6E) else Color(0xFF1A73E8), colorSpec, label = "LoginBgTop"
    )
    val bgMid by animateColorAsState(
        if (isUjingStep) Color(0xFF047857) else Color(0xFF0D47A1), colorSpec, label = "LoginBgMid"
    )
    val bgBottom by animateColorAsState(
        if (isUjingStep) Color(0xFF022C22) else Color(0xFF051D40), colorSpec, label = "LoginBgBottom"
    )
    val primaryColor by animateColorAsState(
        if (isUjingStep) Color(0xFF0E9F6E) else Color(0xFF1A73E8), colorSpec, label = "LoginPrimary"
    )
    val disabledColor by animateColorAsState(
        if (isUjingStep) Color(0xFF86EFAC) else Color(0xFF90CAF9), colorSpec, label = "LoginDisabled"
    )

    LaunchedEffect(initialStep, initialUjingPhone) {
        if (initialStep == LoginStep.UJING) {
            viewModel.startUjingStep(initialUjingPhone)
        } else {
            viewModel.prepareQzxyStep()
        }
        animated = true
    }

    DisposableEffect(Unit) {
        onDispose { viewModel.clearTransientResults() }
    }

    LaunchedEffect(viewModel.loginResult) {
        val result = viewModel.loginResult ?: return@LaunchedEffect
        if (result.isSuccess) {
            // 密码登录通过后，在清理输入框和离开页面之前交给系统密码管理器。
            if (!viewModel.isSmsMode) autofillManager?.commit()
            else autofillManager?.cancel()
            val loggedPhone = viewModel.phone
            val skipUjingStep = UjingRepository.hasValidSession() || PrefsHelper.ujingOnboardingSkipped
            if (skipUjingStep) {
                viewModel.resetResult()
                onQzxyLoginSuccess(loggedPhone)
                onAllDone()
            } else {
                viewModel.startUjingStep(loggedPhone)
                onQzxyLoginSuccess(loggedPhone)
            }
        } else if (!viewModel.isSmsMode) {
            autofillManager?.cancel()
        }
    }

    LaunchedEffect(viewModel.ujingLoginSuccess) {
        if (viewModel.ujingLoginSuccess) {
            viewModel.resetResult()
            onAllDone()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(keyboardController) {
                awaitEachGesture {
                    // 保持输入焦点，让系统收起键盘时无需同时切换输入连接。
                    awaitFirstDown()
                    if (waitForUpOrCancellation() != null) keyboardController?.hide()
                }
            }
            .background(
                brush = Brush.verticalGradient(colors = listOf(bgTop, bgMid, bgBottom))
            )
    ) {
        // 装饰圆
        Box(
            modifier = Modifier
                .size(280.dp)
                .offset(x = (-120).dp, y = (-80).dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.04f))
        )
        Box(
            modifier = Modifier
                .size(180.dp)
                .align(Alignment.BottomEnd)
                .offset(x = 60.dp, y = 60.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.06f))
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .scale(scale)
                .offset(y = (-50).dp)
                .verticalScroll(rememberScrollState())
                .padding(start = 28.dp, end = 28.dp, top = 90.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Top
        ) {
            // Logo
            Image(
                painter = painterResource(R.drawable.app_logo),
                contentDescription = "logo",
                modifier = Modifier.size(80.dp).clip(RoundedCornerShape(18.dp))
            )
            Spacer(Modifier.height(16.dp))
            Text("安师大杂烩", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text("aynu-aio", fontSize = 13.sp, color = Color.White.copy(alpha = 0.55f))
            Spacer(Modifier.height(20.dp))

            // 登录卡片
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = Color.White,
                shadowElevation = 12.dp
            ) {
                Column(
                    modifier = Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // 双账号引导进度条
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LoginStepChip(
                            label = if (isUjingStep) "1 洗澡 ✓" else "1 洗澡账号",
                            active = !isUjingStep,
                            completed = isUjingStep,
                            accent = Color(0xFF1A73E8)
                        )
                        Text(
                            "  →  ",
                            fontSize = 12.sp,
                            color = Color(0xFF9CA3AF)
                        )
                        LoginStepChip(
                            label = "2 洗衣账号",
                            active = isUjingStep,
                            completed = false,
                            accent = Color(0xFF0E9F6E)
                        )
                    }

                    if (!isUjingStep) {
                        Text("欢迎回来", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A))
                        Text(
                            "第 1 步：请登录趣智校园账号（洗澡）",
                            fontSize = 13.sp,
                            color = Color.Gray,
                            modifier = Modifier.padding(bottom = 18.dp, top = 4.dp)
                        )

                        // 密码/验证码切换
                        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.Center) {
                            Box(
                                modifier = Modifier.heightIn(min = 48.dp)
                                    .clickable(
                                        interactionSource = null,
                                        indication = null,
                                        enabled = viewModel.canEditFields,
                                        role = Role.Button
                                    ) {
                                        autofillManager?.cancel()
                                        viewModel.switchMode()
                                    }
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    if (viewModel.isSmsMode) "密码登录" else "验证码登录",
                                    color = primaryColor,
                                    fontSize = 13.sp
                                )
                            }
                        }
                        Text(
                            if (viewModel.isSmsMode) "未注册的手机号将自动创建账号"
                            else "未设置密码？请使用手机号验证码登录",
                            fontSize = 12.sp,
                            color = Color.Gray,
                            minLines = 2,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(bottom = 12.dp)
                        )

                        StableOutlinedTextField(
                            value = viewModel.phone,
                            onValueChange = viewModel::updatePhone,
                            label = { Text("手机号") },
                            leadingIcon = { Icon(Icons.Default.Phone, null, tint = primaryColor) },
                            trailingIcon = {
                                if (viewModel.phone.isNotEmpty()) {
                                    TextButton(
                                        enabled = viewModel.canEditFields,
                                        onClick = { viewModel.updatePhone("") }
                                    ) { Text("✕", color = Color.Gray) }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().semantics {
                                contentType = if (viewModel.isSmsMode) ContentType.PhoneNumber else ContentType.Username
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp),
                            colors = loginFieldColors(primaryColor)
                        )
                        Spacer(Modifier.height(14.dp))

                        if (viewModel.isSmsMode) {
                            VerificationCodeRow(spacing = 12.dp, field = { fieldModifier ->
                                StableOutlinedTextField(
                                    value = viewModel.smsCode,
                                    onValueChange = { viewModel.smsCode = it },
                                    label = { Text("验证码") },
                                    modifier = fieldModifier.semantics { contentType = ContentType.SmsOtpCode },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = loginFieldColors(primaryColor)
                                )
                            }, send = { buttonModifier ->
                                Button(
                                    onClick = { viewModel.sendSmsCode() },
                                    enabled = viewModel.canEditFields && !viewModel.isSendingCode && viewModel.countdown == 0,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = buttonModifier.width(84.dp),
                                    contentPadding = PaddingValues(horizontal = 4.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = primaryColor,
                                        disabledContainerColor = disabledColor
                                    )
                                ) {
                                    Text(
                                        if (viewModel.countdown > 0) "${viewModel.countdown}s" else "发送",
                                        modifier = Modifier.fillMaxWidth(),
                                        textAlign = TextAlign.Center,
                                        fontSize = 13.sp,
                                        color = Color.White,
                                        maxLines = 1
                                    )
                                }
                            })
                            Spacer(Modifier.height(36.dp))
                        } else {
                            StableOutlinedTextField(
                                value = viewModel.password,
                                onValueChange = { if (viewModel.canEditFields) viewModel.password = it },
                                label = { Text("密码") },
                                leadingIcon = { Icon(Icons.Default.Lock, null, tint = primaryColor) },
                                trailingIcon = {
                                    if (viewModel.password.isNotEmpty()) {
                                        TextButton(
                                            enabled = viewModel.canEditFields,
                                            onClick = { viewModel.password = "" }
                                        ) { Text("✕", color = Color.Gray) }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                shape = RoundedCornerShape(14.dp),
                                colors = loginFieldColors(primaryColor)
                            )
                            Row(
                                Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 48.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val label = "记住密码"
                                Text(
                                    label,
                                    modifier = Modifier.clearAndSetSemantics {},
                                    color = Color(0xFF1A1A1A),
                                    fontSize = 13.sp
                                )
                                CompositionLocalProvider(LocalRippleConfiguration provides null) {
                                    Switch(
                                        checked = viewModel.rememberPassword,
                                        onCheckedChange = viewModel::setRememberedPasswordEnabled,
                                        modifier = Modifier.semantics { contentDescription = label },
                                        enabled = viewModel.canEditFields,
                                        colors = SwitchDefaults.colors(
                                            checkedTrackColor = primaryColor,
                                            checkedThumbColor = Color.White,
                                            uncheckedTrackColor = Color(0xFFF0F3F7),
                                            uncheckedThumbColor = Color(0xFF767D89),
                                            uncheckedBorderColor = Color(0xFFB2BAC5)
                                        )
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(20.dp))

                        Button(
                            onClick = { viewModel.login() },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            enabled = viewModel.canEditFields,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = primaryColor,
                                disabledContainerColor = disabledColor
                            ),
                            elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp)
                        ) {
                            if (viewModel.isLoading) {
                                CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                            } else {
                                Text("下一步", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        viewModel.errorMessage?.let { msg ->
                            Spacer(Modifier.height(16.dp))
                            Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFFFFEBEE)) {
                                Text(
                                    UserFeedback.message(msg, "登录失败，请重试"),
                                    modifier = Modifier.padding(12.dp),
                                    color = Color(0xFFC62828),
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    } else {
                        // ── 步骤 2：U净洗衣账号登录 ──
                        Text("绑定洗衣账号", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1A1A1A))
                        Text(
                            "第 2 步：使用 U净手机号短信验证登录",
                            fontSize = 13.sp,
                            color = Color.Gray,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(bottom = 16.dp, top = 4.dp)
                        )
                        Text(
                            "已自动填入你的手机号，也可修改为其他 U净账号",
                            fontSize = 12.sp,
                            color = Color.Gray,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(bottom = 14.dp)
                        )

                        StableOutlinedTextField(
                            value = viewModel.ujingPhone,
                            onValueChange = viewModel::updateUjingPhone,
                            label = { Text("U净手机号") },
                            leadingIcon = { Icon(Icons.Default.Phone, null, tint = primaryColor) },
                            trailingIcon = {
                                if (viewModel.ujingPhone.isNotEmpty()) {
                                    TextButton(
                                        enabled = viewModel.canEditUjingFields,
                                        onClick = { viewModel.updateUjingPhone("") }
                                    ) { Text("✕", color = Color.Gray) }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().semantics {
                                contentType = ContentType.PhoneNumber
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp),
                            colors = loginFieldColors(primaryColor)
                        )
                        Spacer(Modifier.height(14.dp))

                        VerificationCodeRow(spacing = 12.dp, field = { fieldModifier ->
                            StableOutlinedTextField(
                                value = viewModel.ujingCaptcha,
                                onValueChange = {
                                    if (viewModel.canEditUjingFields) {
                                        viewModel.ujingCaptcha = it.filter(Char::isDigit).take(6)
                                        viewModel.ujingErrorMessage = null
                                    }
                                },
                                label = { Text("U净验证码") },
                                modifier = fieldModifier.semantics { contentType = ContentType.SmsOtpCode },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(14.dp),
                                colors = loginFieldColors(primaryColor)
                            )
                        }, send = { buttonModifier ->
                            Button(
                                onClick = { viewModel.sendUjingCaptcha() },
                                enabled = viewModel.canEditUjingFields && !viewModel.isSendingUjingCode && viewModel.ujingCountdown == 0,
                                shape = RoundedCornerShape(14.dp),
                                modifier = buttonModifier.width(84.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = primaryColor,
                                    disabledContainerColor = disabledColor
                                )
                            ) {
                                if (viewModel.isSendingUjingCode) {
                                    CircularProgressIndicator(Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                                } else {
                                    Text(
                                        if (viewModel.ujingCountdown > 0) "${viewModel.ujingCountdown}s" else "发送",
                                        modifier = Modifier.fillMaxWidth(),
                                        textAlign = TextAlign.Center,
                                        fontSize = 13.sp,
                                        color = Color.White,
                                        maxLines = 1
                                    )
                                }
                            }
                        })

                        Spacer(Modifier.height(24.dp))

                        Button(
                            onClick = { viewModel.loginUjing() },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            enabled = viewModel.canEditUjingFields,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = primaryColor,
                                disabledContainerColor = disabledColor
                            ),
                            elevation = ButtonDefaults.buttonElevation(defaultElevation = 4.dp)
                        ) {
                            if (viewModel.isUjingLoading) {
                                CircularProgressIndicator(Modifier.size(22.dp), color = Color.White, strokeWidth = 2.dp)
                            } else {
                                Text("完成登录", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Spacer(Modifier.height(8.dp))
                        TextButton(
                            enabled = viewModel.canEditUjingFields,
                            onClick = {
                                PrefsHelper.ujingOnboardingSkipped = true
                                viewModel.resetResult()
                                onAllDone()
                            }
                        ) {
                            Text("暂不登录，稍后再说", fontSize = 13.sp, color = Color(0xFF6B7280))
                        }

                        viewModel.ujingErrorMessage?.let { msg ->
                            Spacer(Modifier.height(8.dp))
                            Surface(shape = RoundedCornerShape(8.dp), color = Color(0xFFFFEBEE)) {
                                Text(
                                    UserFeedback.message(msg, "U净登录失败，请重试"),
                                    modifier = Modifier.padding(12.dp),
                                    color = Color(0xFFC62828),
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center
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
private fun LoginStepChip(
    label: String,
    active: Boolean,
    completed: Boolean,
    accent: Color
) {
    val bg = when {
        active -> accent.copy(alpha = 0.14f)
        completed -> accent.copy(alpha = 0.08f)
        else -> Color(0xFFF3F4F6)
    }
    val fg = when {
        active || completed -> accent
        else -> Color(0xFF6B7280)
    }
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = fg
        )
    }
}

@Composable
internal fun VerificationCodeRow(
    spacing: Dp,
    field: @Composable (Modifier) -> Unit,
    send: @Composable (Modifier) -> Unit
) {
    val labelInset = outlinedLabelInset()
    val outlineHeight = outlinedBodyHeight()
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing)
    ) {
        field(Modifier.weight(1f))
        send(Modifier.padding(top = labelInset).height(outlineHeight))
    }
}

/**
 * 登录页输入框配色。
 *
 * ⚠️ 必须写死浅色字底，**不能用主题色**：登录页卡片固定白底，避免深色模式下出现浅色字压白底。
 */
@Composable
private fun loginFieldColors(accent: Color = Color(0xFF1A73E8)) = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = accent,
    unfocusedBorderColor = Color(0xFFBFC7D5),
    focusedLabelColor = accent,
    unfocusedLabelColor = Color(0xFF6B7280),
    focusedTextColor = Color(0xFF1A1A1A),
    unfocusedTextColor = Color(0xFF1A1A1A),
    cursorColor = accent
)
