package com.aynuaio.www.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Lucide
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.aynuaio.www.data.BalanceEstimator
import com.aynuaio.www.model.BillDTO
import com.aynuaio.www.model.BillItem
import com.aynuaio.www.ui.theme.AppColors
import com.aynuaio.www.utils.MoneyFormat
import com.aynuaio.www.utils.PrefsHelper
import com.aynuaio.www.utils.UserFeedback
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun WalletScreen(
    viewModel: MainViewModel,
    isLoggedIn: Boolean = true,
    onRequestLogin: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(isLoggedIn) {
        if (isLoggedIn) {
            viewModel.refreshWallet()
            viewModel.loadUseCode()
            viewModel.loadBills()
            viewModel.loadSchoolName()
            viewModel.loadUnpaidBills()
        }
    }
    var detailBill by remember { mutableStateOf<BillDTO?>(null) }
    // 待确认的代扣：(consumeDate, 金额)
    var pendingDeduct by remember { mutableStateOf<Pair<String, String>?>(null) }


    var pullRefreshing by remember { mutableStateOf(false) }
    val pullState = rememberPullRefreshState(
        refreshing = pullRefreshing,
        onRefresh = {
            if (!isLoggedIn) return@rememberPullRefreshState
            pullRefreshing = true
            viewModel.pullRefresh()
            scope.launch {
                kotlinx.coroutines.delay(1000)
                pullRefreshing = false
            }
        }
    )

    val displayBalance = viewModel.walletBalance

    Box(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .pullRefresh(pullState)
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            Box(
                modifier = Modifier.heightIn(min = 48.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    "洗澡",
                    modifier = Modifier.reportToastPageTitleCenter(),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.TextPrimary
                )
            }
            Spacer(Modifier.height(16.dp))

            if (!isLoggedIn) {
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
                                "尚未登录趣智校园账号",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AppColors.TextPrimary
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "登录后可查看余额、使用码与消费账单",
                                fontSize = 12.sp,
                                color = AppColors.TextSecondary
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Button(
                            onClick = onRequestLogin,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
                        ) {
                            Text("去登录", fontSize = 13.sp)
                        }
                    }
                }
                Spacer(Modifier.height(100.dp))
            } else {
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = AppColors.Card),
                border = BorderStroke(0.8.dp, AppColors.Border),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(Modifier.padding(24.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "账户余额 (元)",
                            modifier = Modifier.weight(1f),
                            color = AppColors.TextSecondary,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        AlipayRechargeButton(viewModel)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        displayBalance?.let { "¥ ${BalanceEstimator.formatMoney(it)}" } ?: "¥ —",
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppColors.TextPrimary
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (displayBalance != null) "来自趣智校园账户的实时余额" else "暂未获取到趣智校园余额",
                        color = AppColors.TextSecondary,
                        fontSize = 11.sp
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            SpendingTrendCard(
                bills = viewModel.billHistory,
                loading = viewModel.isLoadingBills && viewModel.billHistory.isEmpty()
            )
            Spacer(Modifier.height(24.dp))

            UseCodeCard(useCode = viewModel.useCodeData, viewModel = viewModel)
            Spacer(Modifier.height(24.dp))

            Text("账单", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AppColors.TextPrimary)
            Text("最近20次消费记录", fontSize = 12.sp, color = AppColors.TextSecondary)
            Spacer(Modifier.height(12.dp))

            if (viewModel.isLoadingBills && viewModel.billList.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = AppColors.Accent, strokeWidth = 2.dp)
                }
            } else if (viewModel.billList.isEmpty()) {
                Text(
                    if (viewModel.billRefreshFailed) "账单加载失败，请下拉重试" else "暂无账单数据",
                    color = AppColors.TextSecondary,
                    modifier = Modifier.padding(top = 8.dp)
                )
            } else {
                if (viewModel.billRefreshFailed && !viewModel.isLoadingBills) {
                    Text("部分账单暂未更新", color = AppColors.TextSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(8.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val unpaidDates = viewModel.unpaidConsumeDates
                    viewModel.billList.forEach { bill ->
                        val dto = bill.consumeBillDTO
                        key(dto.orderId.ifBlank { dto.consumeDate }) {
                            BillCard(
                                bill = bill,
                                unpaid = viewModel.isDefaultProjectBill(bill) && dto.consumeDate in unpaidDates,
                                deducting = viewModel.deductingConsumeDate == dto.consumeDate,
                                onDeduct = { pendingDeduct = dto.consumeDate to dto.consumeMoney },
                                onClick = { detailBill = dto }
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(100.dp)) // 底部留出悬浮导航栏空间
            }
        }

        PullRefreshIndicator(
            refreshing = pullRefreshing,
            state = pullState,
            modifier = Modifier.align(Alignment.TopCenter),
            backgroundColor = AppColors.SolidSurface,
            contentColor = AppColors.Accent
        )
    }

    // 请求代扣确认弹窗
    pendingDeduct?.let { (date, money) ->
        DeductConfirmDialog(
            amount = money.toDoubleOrNull(),
            detail = date,
            onConfirm = {
                pendingDeduct = null
                viewModel.requestDeduct(date) { r ->
                    viewModel.toastMessage = when (r) {
                        is MainViewModel.DeductResult.Ok -> "代扣成功"
                        is MainViewModel.DeductResult.Failed -> UserFeedback.message(r.reason, "代扣失败，请重试")
                        is MainViewModel.DeductResult.Unknown -> "结果未知，请下拉刷新确认后再操作"
                    }
                }
            },
            onDismiss = { pendingDeduct = null }
        )
    }

    // 账单详情弹窗
    if (detailBill != null) {
        val dto = detailBill!!
        ScreenCenteredAlertDialog(
            onDismissRequest = { detailBill = null },
            title = { Text("账单详情", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    WDetailRow("设备名", dto.displayDesc)
                    WDetailRow("设备类型", dto.deviceTypeLabel)
                    WDetailRow("消费金额", MoneyFormat.billAmount(dto.consumeMoney))
                    WDetailRow("消费时间", dto.consumeDate.take(19))
                    WDetailRow("订单号", dto.orderId)
                }
            },
            confirmButton = { Button(onClick = { detailBill = null }) { Text("确定") } }
        )
    }
}

// 只保留小程序 ID 和充值页路由。分享链接可能携带分享者的会话信息。
private const val QZXY_ALIPAY_RECHARGE =
    "alipays://platformapi/startapp?appId=2018090661238647&page=pages%2Frecharge%2Frecharge"

@Composable
private fun AlipayRechargeButton(viewModel: MainViewModel) {
    val context = LocalContext.current
    var refreshOnReturn by rememberSaveable { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (refreshOnReturn) {
            refreshOnReturn = false
            viewModel.refreshWallet()
        }
    }

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(AppColors.Accent.copy(alpha = 0.10f))
            .clickable(role = Role.Button) {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(QZXY_ALIPAY_RECHARGE))
                    .setPackage("com.eg.android.AlipayGphone")
                val opened = runCatching { context.startActivity(intent) }.isSuccess
                if (opened) refreshOnReturn = true
                else viewModel.toastMessage = "无法打开小程序，请在支付宝搜索「趣智校园」"
            }
            .padding(start = 8.dp, end = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "支付宝充值",
            color = AppColors.Accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
        Icon(Lucide.ChevronRight, null, Modifier.size(14.dp), tint = AppColors.Accent)
    }
}

@Composable
private fun BillCard(
    bill: BillItem,
    unpaid: Boolean,
    deducting: Boolean,
    onDeduct: () -> Unit,
    onClick: () -> Unit
) {
    val dto = bill.consumeBillDTO
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = AppColors.Card),
        border = BorderStroke(0.8.dp, AppColors.Border),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${dto.deviceEmoji} ${dto.displayDesc}", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = AppColors.TextPrimary)
                Spacer(Modifier.height(2.dp))
                val tc = when {
                    dto.deviceTypeLabel.contains("洗手台") -> Color(0xFFFF9800)
                    else -> AppColors.Accent
                }
                Text(dto.deviceTypeLabel, fontSize = 12.sp, color = tc)
                Spacer(Modifier.height(2.dp))
                Text(dto.consumeDate.take(16), fontSize = 12.sp, color = AppColors.TextSecondary)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    MoneyFormat.billAmount(dto.consumeMoney),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.Danger
                )
                if (unpaid) {
                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = onDeduct,
                        enabled = !deducting,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier.height(30.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AppColors.Warning,
                            disabledContainerColor = AppColors.TextSecondary.copy(alpha = 0.4f)
                        )
                    ) {
                        Text(if (deducting) "扣款中…" else "请求代扣", fontSize = 12.sp, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun WDetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = AppColors.TextSecondary, fontSize = 14.sp)
        Text(value, fontWeight = FontWeight.Medium, color = AppColors.TextPrimary, fontSize = 14.sp)
    }
}
