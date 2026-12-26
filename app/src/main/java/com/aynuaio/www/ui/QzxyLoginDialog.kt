package com.aynuaio.www.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aynuaio.www.ui.theme.AppColors
import com.composables.icons.lucide.Lock
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Phone
import com.composables.icons.lucide.X

/**
 * 趣智校园登录弹窗（支持验证码登录与密码登录，供洗澡页与「我的」页按需登录使用）。
 */
@Composable
fun QzxyLoginDialog(
    viewModel: LoginViewModel = viewModel(),
    onDismiss: () -> Unit,
    onLoginSuccess: (String) -> Unit
) {
    val autofillManager = LocalAutofillManager.current

    LaunchedEffect(Unit) {
        viewModel.resetResult()
        viewModel.restorePasswordLogin()
    }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.resetResult()
        }
    }

    LaunchedEffect(viewModel.loginResult) {
        viewModel.loginResult?.onSuccess {
            autofillManager?.commit()
            val loggedPhone = viewModel.phone
            viewModel.resetResult()
            onLoginSuccess(loggedPhone)
        }
    }

    ScreenCenteredAlertDialog(
        onDismissRequest = { if (!viewModel.isLoading) onDismiss() },
        title = {
            Text(
                "登录趣智校园",
                fontWeight = FontWeight.Bold,
                color = AppColors.TextPrimary
            )
        },
        text = {
            Column {
                // 验证码 / 密码切换
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ModeChip(
                        label = "验证码登录",
                        selected = viewModel.isSmsMode,
                        enabled = viewModel.canEditFields,
                        modifier = Modifier.weight(1f),
                        onClick = { if (!viewModel.isSmsMode) viewModel.switchMode() }
                    )
                    ModeChip(
                        label = "密码登录",
                        selected = !viewModel.isSmsMode,
                        enabled = viewModel.canEditFields,
                        modifier = Modifier.weight(1f),
                        onClick = { if (viewModel.isSmsMode) viewModel.switchMode() }
                    )
                }

                Spacer(Modifier.height(14.dp))

                StableOutlinedTextField(
                    value = viewModel.phone,
                    onValueChange = viewModel::updatePhone,
                    label = { Text("手机号") },
                    enabled = viewModel.canEditFields,
                    leadingIcon = {
                        Icon(Lucide.Phone, null, tint = AppColors.Accent, modifier = Modifier.size(18.dp))
                    },
                    trailingIcon = {
                        if (viewModel.phone.isNotEmpty() && viewModel.canEditFields) {
                            IconButton(onClick = { viewModel.updatePhone("") }) {
                                Icon(Lucide.X, "清除", tint = AppColors.TextSecondary, modifier = Modifier.size(16.dp))
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().semantics {
                        contentType = if (viewModel.isSmsMode) ContentType.PhoneNumber else ContentType.Username
                    }
                )

                Spacer(Modifier.height(10.dp))

                if (viewModel.isSmsMode) {
                    VerificationCodeRow(
                        spacing = 8.dp,
                        field = { fieldModifier ->
                            StableOutlinedTextField(
                                value = viewModel.smsCode,
                                onValueChange = { viewModel.smsCode = it },
                                label = { Text("验证码") },
                                enabled = viewModel.canEditFields,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(14.dp),
                                modifier = fieldModifier.semantics { contentType = ContentType.SmsOtpCode }
                            )
                        },
                        send = { buttonModifier ->
                            Button(
                                onClick = { viewModel.sendSmsCode() },
                                enabled = viewModel.canEditFields && !viewModel.isSendingCode && viewModel.countdown == 0,
                                shape = RoundedCornerShape(14.dp),
                                modifier = buttonModifier.width(84.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
                            ) {
                                Text(
                                    if (viewModel.countdown > 0) "${viewModel.countdown}s" else "发送",
                                    fontSize = 13.sp,
                                    color = Color.White,
                                    maxLines = 1,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    )
                } else {
                    StableOutlinedTextField(
                        value = viewModel.password,
                        onValueChange = { if (viewModel.canEditFields) viewModel.password = it },
                        label = { Text("密码") },
                        enabled = viewModel.canEditFields,
                        leadingIcon = {
                            Icon(Lucide.Lock, null, tint = AppColors.Accent, modifier = Modifier.size(18.dp))
                        },
                        trailingIcon = {
                            if (viewModel.password.isNotEmpty() && viewModel.canEditFields) {
                                IconButton(onClick = { viewModel.password = "" }) {
                                    Icon(Lucide.X, "清除", tint = AppColors.TextSecondary, modifier = Modifier.size(16.dp))
                                }
                            }
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password }
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .clickable(
                                enabled = viewModel.canEditFields,
                                role = Role.Switch
                            ) { viewModel.setRememberedPasswordEnabled(!viewModel.rememberPassword) },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "记住密码",
                            modifier = Modifier.clearAndSetSemantics {},
                            color = AppColors.TextPrimary,
                            fontSize = 13.sp
                        )
                        Switch(
                            checked = viewModel.rememberPassword,
                            onCheckedChange = viewModel::setRememberedPasswordEnabled,
                            enabled = viewModel.canEditFields
                        )
                    }
                }

                if (!viewModel.errorMessage.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        viewModel.errorMessage!!,
                        color = AppColors.Danger,
                        fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { viewModel.login() },
                enabled = !viewModel.isLoading &&
                    viewModel.phone.length == 11 &&
                    if (viewModel.isSmsMode) viewModel.smsCode.isNotBlank() else viewModel.password.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
            ) {
                if (viewModel.isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                } else {
                    Text("登录")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !viewModel.isLoading
            ) {
                Text("取消", color = AppColors.TextSecondary)
            }
        }
    )
}

@Composable
private fun ModeChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(36.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) AppColors.Accent.copy(alpha = 0.14f) else Color.Transparent,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (selected) AppColors.Accent else AppColors.Border
        )
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                label,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) AppColors.Accent else AppColors.TextSecondary
            )
        }
    }
}
