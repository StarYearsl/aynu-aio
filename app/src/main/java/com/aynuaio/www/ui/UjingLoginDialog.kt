package com.aynuaio.www.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aynuaio.www.api.UjingApi
import com.aynuaio.www.data.UjingRepository
import com.aynuaio.www.ui.theme.AppColors
import com.aynuaio.www.utils.PrefsHelper
import com.aynuaio.www.utils.UserFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * U净短信验证码登录弹窗（供洗衣页补登/过期重登，以及「我的」页绑定/切换 U净账号使用）。
 */
@Composable
fun UjingLoginDialog(
    initialPhone: String = PrefsHelper.ujingMobile.ifBlank { PrefsHelper.telephone },
    onDismiss: () -> Unit,
    onLoginSuccess: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var phone by remember(initialPhone) { mutableStateOf(initialPhone) }
    var captcha by remember { mutableStateOf("") }
    var countdown by remember { mutableStateOf(0) }
    var isSending by remember { mutableStateOf(false) }
    var isLoggingIn by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1_000)
            countdown -= 1
        }
    }

    ScreenCenteredAlertDialog(
        onDismissRequest = { if (!isLoggingIn) onDismiss() },
        title = {
            Text(
                "登录 U净洗衣账号",
                fontWeight = FontWeight.Bold,
                color = AppColors.TextPrimary
            )
        },
        text = {
            Column {
                Text(
                    "使用 U净手机号短信验证登录，仅用于查询洗衣机状态与个人订单。",
                    fontSize = 12.sp,
                    color = AppColors.TextSecondary,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(14.dp))
                StableOutlinedTextField(
                    value = phone,
                    onValueChange = { value ->
                        val digits = value.filter(Char::isDigit).take(11)
                        if (digits != phone) {
                            phone = digits
                            captcha = ""
                            errorMsg = null
                        }
                    },
                    label = { Text("手机号") },
                    enabled = !isLoggingIn && !isSending,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                VerificationCodeRow(
                    spacing = 8.dp,
                    field = { fieldModifier ->
                        StableOutlinedTextField(
                            value = captcha,
                            onValueChange = {
                                captcha = it.filter(Char::isDigit).take(6)
                                errorMsg = null
                            },
                            label = { Text("验证码") },
                            enabled = !isLoggingIn,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp),
                            modifier = fieldModifier
                        )
                    },
                    send = { buttonModifier ->
                        Button(
                            onClick = {
                                if (phone.length != 11) {
                                    errorMsg = "请输入 11 位手机号"
                                    return@Button
                                }
                                if (isSending || countdown > 0) return@Button
                                val targetPhone = phone
                                isSending = true
                                errorMsg = null
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { UjingApi.sendCaptcha(targetPhone) }
                                        if (phone == targetPhone) {
                                            countdown = 60
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        errorMsg = UserFeedback.message(e.message, "验证码发送失败，请稍后重试")
                                    } finally {
                                        isSending = false
                                    }
                                }
                            },
                            enabled = !isLoggingIn && !isSending && countdown == 0,
                            shape = RoundedCornerShape(14.dp),
                            modifier = buttonModifier.width(82.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
                        ) {
                            if (isSending) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Text(
                                    if (countdown > 0) "${countdown}s" else "发送",
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                )
                errorMsg?.let { msg ->
                    Spacer(Modifier.height(10.dp))
                    Text(msg, color = AppColors.Danger, fontSize = 12.sp, lineHeight = 16.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (phone.length != 11) {
                        errorMsg = "请输入 11 位手机号"
                        return@Button
                    }
                    if (captcha.length < 4) {
                        errorMsg = "请输入短信验证码"
                        return@Button
                    }
                    if (isLoggingIn) return@Button
                    val targetPhone = phone
                    val targetCaptcha = captcha
                    isLoggingIn = true
                    errorMsg = null
                    scope.launch {
                        try {
                            val token = withContext(Dispatchers.IO) { UjingApi.login(targetPhone, targetCaptcha) }
                            UjingRepository.saveSession(targetPhone, token)
                            onLoginSuccess(targetPhone)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            errorMsg = UserFeedback.message(e.message, "登录失败，请检查验证码后重试")
                        } finally {
                            captcha = LoginSecretPolicy.clearSmsCode(captcha)
                            isLoggingIn = false
                        }
                    }
                },
                enabled = !isLoggingIn,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
            ) {
                if (isLoggingIn) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text("登录")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isLoggingIn) {
                Text("取消")
            }
        }
    )
}
