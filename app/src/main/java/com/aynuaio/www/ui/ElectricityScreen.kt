package com.aynuaio.www.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aynuaio.www.ui.theme.AppColors
import com.aynuaio.www.data.PowerReading
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Zap
import kotlinx.coroutines.launch

private val Ink = Color(0xFF422F00)

@Composable
internal fun AcademicCard(state: ElectricityState) {
    var login by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val student = state.student
    BaseCard {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("教务账号", color = AppColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(student?.let { "已绑定  ·  ${it.take(3)}****${it.takeLast(3)}" } ?: "绑定后可查询本人宿舍电费",
                color = AppColors.TextSecondary, fontSize = 13.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { login = true }) { Text(if (student == null) "绑定教务" else "更换账号") }
                if (student != null) {
                    Spacer(Modifier.width(12.dp))
                    TextButton(onClick = { confirm = true }) { Text("解绑", color = AppColors.Danger) }
                }
            }
        }
    }
    if (login) AcademicDialog(state) { login = false }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("解除教务绑定？") },
        text = { Text("将清除本机绑定和宿舍用电数据，其他账号不受影响。") },
        confirmButton = { TextButton(onClick = { state.unbind(); confirm = false }) { Text("解绑", color = AppColors.Danger) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消", color = AppColors.TextPrimary) } }
    )
}

@Composable
private fun AcademicDialog(state: ElectricityState, dismiss: () -> Unit) {
    var id by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    var openedSchool by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("绑定教务账号") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("通过学校统一身份认证后，本机加密保存学号，不保存密码。查询时将向完美校园发送已验证的学号，仅用于查询本人宿舍电费。", fontSize = 14.sp)
                OutlinedTextField(id, { id = it.filter { c -> c in '0'..'9' }.take(14) },
                    enabled = !busy, singleLine = true, label = { Text("学号") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(password, { password = it }, enabled = !busy, singleLine = true,
                    label = { Text("统一身份认证密码") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation())
                error?.let { Text(it, color = AppColors.Danger, fontSize = 13.sp) }
                if (openedSchool && error == null) {
                    Text("官网与应用的登录状态独立。在官网完成验证码并登录成功后，请返回这里重新输入密码绑定。",
                        fontSize = 13.sp, color = AppColors.TextSecondary)
                }
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    onClick = {
                        // 只打开学校公开入口，不在链接中携带学号、密码或会话信息。
                        password = ""
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW,
                                Uri.parse("https://authserver.aynu.edu.cn/authserver/login")))
                            error = null
                            openedSchool = true
                        } catch (_: ActivityNotFoundException) {
                            error = "未找到浏览器，请在学校官网进入统一身份认证平台完成验证"
                        }
                    }
                ) { Text("前往学校认证官网", color = AppColors.TextPrimary) }
            }
        },
        confirmButton = {
            Button(enabled = !busy && id.length >= 8 && password.isNotBlank(), onClick = {
                busy = true
                error = null
                scope.launch {
                    error = state.bind(context.applicationContext, id, password)
                    password = ""
                    busy = false
                    if (error == null) dismiss()
                }
            }) { Text(if (busy) "验证中…" else "验证并绑定") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("取消", color = AppColors.TextPrimary) } }
    )
}

@OptIn(ExperimentalMaterialApi::class)
@Composable
internal fun ElectricityScreen(state: ElectricityState, active: Boolean) {
    val bound = state.student != null
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(active, state.student, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) state.onEnter()
        }
        if (active && bound) lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val pull = rememberPullRefreshState(state.loading, state::refresh)
    Box(Modifier.fillMaxSize().statusBarsPadding()) {
        Column(Modifier.fillMaxSize().pullRefresh(pull, enabled = bound)
            .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 20.dp)
            .navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.heightIn(min = 48.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("电费", Modifier.reportToastPageTitleCenter().weight(1f),
                    color = AppColors.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                if (bound) Text("下拉刷新", color = AppColors.TextSecondary, fontSize = 12.sp)
            }
            if (!bound) {
                PowerHeader("宿舍用电", "绑定教务后查看剩余电量和近七天用电趋势")
                AcademicCard(state)
            } else {
                if (state.readings.isEmpty()) {
                    PowerHeader("宿舍用电", state.message ?: "正在获取宿舍电量…")
                } else {
                    state.message?.let { Text(it, color = AppColors.TextSecondary) }
                    state.readings.forEach { PowerDetails(it) }
                }
            }
            Spacer(Modifier.height(96.dp))
        }
        PullRefreshIndicator(state.loading, pull, Modifier.align(Alignment.TopCenter))
    }
}

@Composable
private fun PowerHeader(title: String, subtitle: String) {
    Row(Modifier.fillMaxWidth().background(AppColors.Accent, RoundedCornerShape(24.dp)).padding(22.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
        Icon(Lucide.Zap, null, tint = Ink, modifier = Modifier.size(32.dp))
    }
}

private fun Double?.display() = this?.toBigDecimal()?.stripTrailingZeros()?.toPlainString() ?: "—"

@Composable
private fun PowerDetails(data: PowerReading) {
    PowerHeader(data.room, "剩余 ${data.remaining.display()} 度")
    BaseCard {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("已用 ${data.used.display()} 度", color = AppColors.TextPrimary)
                Text("电价 ${data.price.display()} 元/度", color = AppColors.TextPrimary)
            }
            if (data.partial) Text("本房间有多块电表，仅展示第一块。", color = AppColors.TextSecondary, fontSize = 12.sp)
            HorizontalDivider(color = AppColors.Border)
            Text("近七天用电（度）", fontWeight = FontWeight.SemiBold, color = AppColors.TextPrimary)
            val week = data.week.takeLast(7)
            if (week.none { it.usage != null }) {
                Text(if (data.detailsUnavailable) "未能获取电表明细，请下拉重试" else "暂无每日用电记录", color = AppColors.TextSecondary)
            } else {
                var selected by remember(data.room, week) { mutableIntStateOf(-1) }
                val point = week.getOrNull(selected)
                Text(
                    point?.let { "${it.label}  ·  ${it.usage.display()} 度" } ?: "点击折线查看每日用电量",
                    color = if (point == null) AppColors.TextSecondary else AppColors.TextPrimary,
                    fontSize = 12.sp
                )
                Column {
                    TrendChart(week.map { it.usage }, TrendChartType.LINE, selected) { selected = it }
                    TrendAxisLabels(week.map { it.label })
                }
            }
        }
    }
}
