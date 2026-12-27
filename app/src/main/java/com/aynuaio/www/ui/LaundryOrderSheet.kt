package com.aynuaio.www.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.X
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.aynuaio.www.model.UjingModuleType
import com.aynuaio.www.model.UjingOrderActionPolicy
import com.aynuaio.www.model.UjingOrderDetail
import com.aynuaio.www.model.UjingOrderPlanner
import com.aynuaio.www.model.UjingOrderStatus
import com.aynuaio.www.model.formatCents
import com.aynuaio.www.ui.theme.AppColors
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SHEET_TIME_HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

private fun formatSheetTimeHm(ts: Long): String =
    Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()).format(SHEET_TIME_HM)

private fun Context.findActivity(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/**
 * 洗衣全流程弹窗面板：选程序/投放液 → 收银台支付 → 云端启动与运行控制。
 */
@Composable
internal fun LaundryOrderFlowDialog(
    viewModel: LaundryViewModel,
    nowMsProvider: () -> Long,
    onToast: (String) -> Unit
) {
    val state = viewModel.orderFlow
    if (state is LaundryViewModel.OrderFlowState.Idle) return

    val context = LocalContext.current
    var confirmCancelAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val canDismiss = when (state) {
        is LaundryViewModel.OrderFlowState.SelectingProgram -> !state.submitting
        is LaundryViewModel.OrderFlowState.Cashier -> !state.paying && !state.cancelling
        is LaundryViewModel.OrderFlowState.ReadyToStart -> !state.starting && !state.cancelling
        is LaundryViewModel.OrderFlowState.Running -> !state.busyAction
        else -> true
    }

    Dialog(
        onDismissRequest = { if (canDismiss) viewModel.dismissOrderFlow() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .heightIn(max = 680.dp),
            shape = RoundedCornerShape(24.dp),
            color = AppColors.SolidSurface,
            border = BorderStroke(0.8.dp, AppColors.Border),
            shadowElevation = 12.dp
        ) {
            when (state) {
                is LaundryViewModel.OrderFlowState.Loading -> {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            color = AppColors.Accent,
                            strokeWidth = 2.4.dp
                        )
                        Spacer(Modifier.height(14.dp))
                        Text(state.title, fontSize = 14.sp, color = AppColors.TextSecondary)
                    }
                }

                is LaundryViewModel.OrderFlowState.Failed -> {
                    Column(modifier = Modifier.fillMaxWidth().padding(22.dp)) {
                        SheetHeader(title = state.title, onClose = { viewModel.dismissOrderFlow() })
                        Spacer(Modifier.height(14.dp))
                        Text(state.message, fontSize = 14.sp, color = AppColors.TextSecondary)
                        Spacer(Modifier.height(20.dp))
                        Button(
                            onClick = { viewModel.dismissOrderFlow() },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
                        ) { Text("知道了") }
                    }
                }

                is LaundryViewModel.OrderFlowState.SelectingProgram -> {
                    SelectingProgramContent(
                        state = state,
                        onClose = { if (!state.submitting) viewModel.dismissOrderFlow() },
                        onSelectModel = { viewModel.selectWashModel(it) },
                        onToggleLiquid = { f, opt -> viewModel.toggleLiquidOption(f, opt) },
                        onSelectParam = { param, opt -> viewModel.selectAdditionParam(param, opt) },
                        onSelectDryMinutes = { viewModel.selectDryMinutes(it) },
                        onSubmit = { viewModel.submitOrder(context, onToast) }
                    )
                }

                is LaundryViewModel.OrderFlowState.Cashier -> {
                    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                        if (state.polling) viewModel.checkCashierPaymentOnResume(onToast)
                    }
                    CashierContent(
                        state = state,
                        onClose = { if (!state.paying && !state.cancelling) viewModel.dismissOrderFlow() },
                        onSelectChannel = { viewModel.selectPaymentChannel(it) },
                        onSelectCoupon = { viewModel.selectCoupon(it) },
                        onToggleRedPacket = { viewModel.toggleUseRedPacket(it) },
                        onPay = {
                            val act = context.findActivity()
                            if (act == null) onToast("无法获取当前界面")
                            else viewModel.payCurrentOrder(act, onToast)
                        },
                        onCancelOrder = {
                            confirmCancelAction = { viewModel.cancelCurrentOrder(onToast) }
                        }
                    )
                }

                is LaundryViewModel.OrderFlowState.ReadyToStart -> {
                    ReadyToStartContent(
                        state = state,
                        onClose = { if (!state.starting && !state.cancelling) viewModel.dismissOrderFlow() },
                        onStart = { viewModel.startWashing(selfClean = false, onMessage = onToast) },
                        onSelfClean = { viewModel.startWashing(selfClean = true, onMessage = onToast) },
                        onCancelOrder = {
                            confirmCancelAction = { viewModel.cancelActiveOrder(onToast) }
                        }
                    )
                }

                is LaundryViewModel.OrderFlowState.Running -> {
                    RunningContent(
                        state = state,
                        nowMsProvider = nowMsProvider,
                        onClose = { if (!state.busyAction) viewModel.dismissOrderFlow() },
                        onRefresh = { viewModel.controlActiveOrder("refresh", onToast) },
                        onTogglePause = {
                            val action = if (state.detail.isPauseStatus == true) "continue" else "stop"
                            viewModel.controlActiveOrder(action, onToast)
                        },
                        onRestart = { viewModel.controlActiveOrder("restart", onToast) },
                        onCancelOrder = {
                            confirmCancelAction = { viewModel.cancelActiveOrder(onToast) }
                        }
                    )
                }

                LaundryViewModel.OrderFlowState.Idle -> Unit
            }
        }
    }

    confirmCancelAction?.let { action ->
        ScreenCenteredAlertDialog(
            onDismissRequest = { confirmCancelAction = null },
            title = { Text("取消订单", fontWeight = FontWeight.Bold) },
            text = { Text("确定要取消该订单吗？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmCancelAction = null
                    action()
                }) {
                    Text("确定取消", color = AppColors.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancelAction = null }) { Text("取消") }
            }
        )
    }

    viewModel.payRedirectConfirmation?.let { pending ->
        ScreenCenteredAlertDialog(
            onDismissRequest = { viewModel.resolvePayRedirectConfirmation(false) },
            title = { Text("确认支付跳转", fontWeight = FontWeight.Bold) },
            text = { Text("即将跳转到 ${pending.targetHost} 完成支付，请确认目标可信后再继续。") },
            confirmButton = {
                TextButton(onClick = { viewModel.resolvePayRedirectConfirmation(true) }) {
                    Text("继续支付")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.resolvePayRedirectConfirmation(false) }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun SheetHeader(
    title: String,
    badge: String? = null,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = AppColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (!badge.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(AppColors.Accent.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(badge, fontSize = 11.sp, color = AppColors.Accent, fontWeight = FontWeight.SemiBold)
            }
        }
        IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
            Icon(Lucide.X, contentDescription = "关闭", tint = AppColors.TextSecondary, modifier = Modifier.size(18.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectingProgramContent(
    state: LaundryViewModel.OrderFlowState.SelectingProgram,
    onClose: () -> Unit,
    onSelectModel: (com.aynuaio.www.model.UjingWashModel) -> Unit,
    onToggleLiquid: (com.aynuaio.www.model.UjingLiquidFeature, com.aynuaio.www.model.UjingLiquidOption?) -> Unit,
    onSelectParam: (com.aynuaio.www.model.UjingAdditionParam, com.aynuaio.www.model.UjingAdditionOption?) -> Unit,
    onSelectDryMinutes: (Int) -> Unit,
    onSubmit: () -> Unit
) {
    val models = remember(state.info) { UjingOrderPlanner.visibleModels(state.info) }
    val selectedModel = models.firstOrNull { it.workModelId == state.selection.modelId } ?: models.first()
    val totalCents = UjingOrderPlanner.estimateTotalCents(selectedModel, state.selection)

    Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
        SheetHeader(title = state.info.displayTitle(), onClose = onClose)
        Spacer(Modifier.height(14.dp))

        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // ── 洗衣程序列表 ──
            SectionTitle("选择程序")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                models.forEach { model ->
                    val active = model.workModelId == selectedModel.workModelId
                    val approx = state.info.deviceTypeId == 2 && !state.info.isWashTemperatureEnable
                    val timeText = if (model.timeMinutes > 0) {
                        if (approx) "约${model.timeMinutes}分钟" else "${model.timeMinutes}分钟"
                    } else ""
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(enabled = !state.submitting) { onSelectModel(model) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (active) AppColors.Accent.copy(alpha = 0.10f) else AppColors.Card,
                        border = BorderStroke(
                            width = if (active) 1.4.dp else 0.8.dp,
                            color = if (active) AppColors.Accent else AppColors.Border
                        )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        model.workModelName,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = AppColors.TextPrimary
                                    )
                                    if (timeText.isNotEmpty()) {
                                        Text(timeText, fontSize = 12.sp, color = AppColors.TextSecondary)
                                    }
                                }
                                if (model.tags.isNotEmpty()) {
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        model.tags.joinToString(" · "),
                                        fontSize = 11.sp,
                                        color = AppColors.TextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (model.isPromotion && model.promotionPriceCents > 0 && model.basePriceCents > model.promotionPriceCents) {
                                    Text(
                                        "¥${formatCents(model.basePriceCents)}",
                                        fontSize = 11.sp,
                                        color = AppColors.TextSecondary,
                                        textDecoration = TextDecoration.LineThrough
                                    )
                                }
                                Text(
                                    "¥${formatCents(model.effectivePriceCents)}",
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (active) AppColors.Accent else AppColors.TextPrimary
                                )
                            }
                        }
                    }
                }
            }

            // ── 干衣机时长档位 ──
            if (state.info.isDryer && selectedModel.dryTimeOptions.isNotEmpty()) {
                SectionTitle("干衣时长")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    selectedModel.dryTimeOptions.forEach { opt ->
                        val active = state.selection.selectedDryMinutes == opt.minutes
                        val label = buildString {
                            append("${opt.minutes}分钟")
                            opt.priceCents?.let { append(" ¥${formatCents(it)}") }
                        }
                        SelectableChip(
                            label = label,
                            selected = active,
                            enabled = !state.submitting,
                            onClick = { onSelectDryMinutes(opt.minutes) }
                        )
                    }
                }
            }

            // ── 投放液（洗衣液 / 除菌液）──
            if (!selectedModel.isSpinOnly && selectedModel.liquidFeatures.any { !it.isUnavailable }) {
                selectedModel.liquidFeatures.forEach { feature ->
                    val forced = UjingOrderPlanner.isFeatureForced(state.info, feature.key)
                    val title = buildString {
                        append(feature.name)
                        if (feature.isUnavailable) append("（${feature.unavailableReason}）")
                        else if (forced) append("（必选）")
                    }
                    SectionTitle(title)
                    if (!feature.isUnavailable) {
                        val currentOpt = state.selection.selectedLiquids[feature.key]
                        val hasBuiltinNone = UjingOrderPlanner.findNoneLiquidOption(feature) != null
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (!forced && !hasBuiltinNone) {
                                SelectableChip(
                                    label = "不添加",
                                    selected = currentOpt == null,
                                    enabled = !state.submitting,
                                    onClick = { onToggleLiquid(feature, null) }
                                )
                            }
                            feature.options.forEach { opt ->
                                val active = currentOpt?.id == opt.id
                                val priceStr = if (opt.effectivePriceCents > 0) " +¥${formatCents(opt.effectivePriceCents)}" else ""
                                SelectableChip(
                                    label = "${opt.name}$priceStr",
                                    selected = active,
                                    enabled = !state.submitting && (!forced || active),
                                    onClick = { onToggleLiquid(feature, opt) }
                                )
                            }
                        }
                    }
                }
            }

            // ── 附加参数（水温 / 筒自洁 / UV / 自助投放）──
            selectedModel.additionParams.forEach { param ->
                SectionTitle(param.title)
                val currentOpt = state.selection.selectedParams[param.key]
                val isSelfClean = UjingOrderPlanner.isSelfCleanParam(param)
                val hasBuiltinNone = isSelfClean && UjingOrderPlanner.findNoneAdditionOption(param) != null
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isSelfClean && !hasBuiltinNone) {
                        SelectableChip(
                            label = "不筒自洁",
                            selected = currentOpt == null,
                            enabled = !state.submitting,
                            onClick = { onSelectParam(param, null) }
                        )
                    }
                    param.options.forEach { opt ->
                        val active = currentOpt?.id == opt.id
                        val priceStr = if (opt.effectivePriceCents > 0) " +¥${formatCents(opt.effectivePriceCents)}" else ""
                        SelectableChip(
                            label = "${opt.name}$priceStr",
                            selected = active,
                            enabled = !state.submitting,
                            onClick = { onSelectParam(param, opt) }
                        )
                    }
                }
            }
        }

        state.error?.let { err ->
            Spacer(Modifier.height(10.dp))
            Text(err, fontSize = 12.sp, color = AppColors.Danger)
        }

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = AppColors.Border)
        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("预计合计", fontSize = 11.sp, color = AppColors.TextSecondary)
                Text(
                    "¥${formatCents(totalCents)}",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppColors.TextPrimary
                )
            }
            Button(
                onClick = onSubmit,
                enabled = !state.submitting,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
            ) {
                if (state.submitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("下单中…", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                } else {
                    Text("提交订单", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun CashierContent(
    state: LaundryViewModel.OrderFlowState.Cashier,
    onClose: () -> Unit,
    onSelectChannel: (com.aynuaio.www.model.UjingPaymentChannel) -> Unit,
    onSelectCoupon: (com.aynuaio.www.model.UjingCoupon?) -> Unit,
    onToggleRedPacket: (Boolean) -> Unit,
    onPay: () -> Unit,
    onCancelOrder: () -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var leftSec by remember(state.deadlineMs) {
        mutableIntStateOf(((state.deadlineMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0))
    }
    LaunchedEffect(state.deadlineMs, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val next = ((state.deadlineMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
                leftSec = next
                if (next <= 0) break
                delay(1_000L)
            }
        }
    }
    val countdownBadge = String.format(Locale.getDefault(), "%d:%02d", leftSec / 60, leftSec % 60)
    val detail = state.detail
    val busy = state.paying || state.polling || state.cancelling

    Column(modifier = Modifier.fillMaxWidth().padding(20.dp)) {
        SheetHeader(title = "收银台", badge = countdownBadge, onClose = onClose)
        Spacer(Modifier.height(14.dp))

        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ── 订单金额明细 ──
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = AppColors.Card,
                border = BorderStroke(0.8.dp, AppColors.Border)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(detail.title(), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = AppColors.TextPrimary)
                    detail.cycle?.let {
                        Text(it, fontSize = 12.sp, color = AppColors.TextSecondary)
                    }
                    HorizontalDivider(color = AppColors.Border)
                    PriceRow("洗衣费用", "¥${formatCents(detail.washPriceCents)}")
                    if (detail.liquidPriceCents > 0) {
                        PriceRow("投放液费用", "¥${formatCents(detail.liquidPriceCents)}")
                    }
                    state.balance?.takeIf { it.totalCents > 0 }?.let { bal ->
                        PriceRow("子账户余额", "¥${formatCents(bal.totalCents)}", AppColors.Accent)
                    }
                    if (state.redPacketCents > 0 && state.selectedChannel?.noSupportRedPacket != true) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("平台红包（可用 ¥${formatCents(state.redPacketCents)}）", fontSize = 13.sp, color = AppColors.TextSecondary)
                            Switch(
                                checked = state.useRedPacket,
                                enabled = !busy,
                                onCheckedChange = onToggleRedPacket,
                                colors = SwitchDefaults.colors(checkedTrackColor = AppColors.Accent)
                            )
                        }
                    }
                    if (state.coupons.isNotEmpty() && state.selectedChannel?.noSupportCoupon != true) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("商家券", fontSize = 13.sp, color = AppColors.TextSecondary)
                            TextButton(
                                enabled = !busy,
                                onClick = {
                                    val next = if (state.selectedCoupon == null) state.coupons.first() else null
                                    onSelectCoupon(next)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    state.selectedCoupon?.let { "${it.name} (-¥${formatCents(it.discountCents)})" } ?: "不使用",
                                    fontSize = 12.sp,
                                    color = AppColors.Accent
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = AppColors.Border)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("订单总额", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppColors.TextPrimary)
                        Text(
                            "¥${formatCents(detail.totalPriceCents)}",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.Accent
                        )
                    }
                }
            }

            // ── 支付渠道 ──
            SectionTitle("支付方式")
            val sortedChannels = remember(state.channels) {
                state.channels.sortedByDescending { it.isSupportedInClient }
            }
            if (sortedChannels.isEmpty()) {
                Text("暂无可用支付渠道", fontSize = 13.sp, color = AppColors.TextSecondary)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    sortedChannels.forEach { ch ->
                        val supported = ch.isSupportedInClient
                        val active = state.selectedChannel?.channel == ch.channel
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(enabled = supported && !busy) { onSelectChannel(ch) },
                            shape = RoundedCornerShape(14.dp),
                            color = if (active) AppColors.Accent.copy(alpha = 0.10f) else AppColors.Card,
                            border = BorderStroke(
                                width = if (active) 1.4.dp else 0.8.dp,
                                color = if (active) AppColors.Accent else AppColors.Border
                            )
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    ch.name,
                                    fontSize = 14.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (supported) AppColors.TextPrimary else AppColors.TextSecondary.copy(alpha = 0.55f)
                                )
                                when {
                                    !supported -> Text("暂不支持", fontSize = 11.sp, color = AppColors.TextSecondary.copy(alpha = 0.6f))
                                    ch.paymentSigned == 1 -> Text("免密", fontSize = 11.sp, color = AppColors.Accent, fontWeight = FontWeight.Medium)
                                    active -> Text("已选", fontSize = 11.sp, color = AppColors.Accent, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.polling) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), color = AppColors.Accent, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("正在确认支付结果…", fontSize = 13.sp, color = AppColors.Accent)
            }
        }

        state.error?.let { err ->
            Spacer(Modifier.height(10.dp))
            Text(err, fontSize = 12.sp, color = AppColors.Danger)
        }

        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onCancelOrder,
                enabled = !busy,
                modifier = Modifier.weight(0.9f),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Danger)
            ) {
                Text(if (state.cancelling) "取消中…" else "取消订单", fontSize = 14.sp)
            }
            Button(
                onClick = onPay,
                enabled = !busy && state.selectedChannel != null && leftSec > 0,
                modifier = Modifier.weight(1.3f),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
            ) {
                if (state.paying) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    when {
                        state.paying -> "拉起支付…"
                        state.polling -> "确认中…"
                        leftSec <= 0 -> "已超时"
                        else -> "立即支付"
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun ReadyToStartContent(
    state: LaundryViewModel.OrderFlowState.ReadyToStart,
    onClose: () -> Unit,
    onStart: () -> Unit,
    onSelfClean: () -> Unit,
    onCancelOrder: () -> Unit
) {
    val detail = state.detail
    val isPureBle = UjingModuleType.isPureBle(detail.moduleType)
    val busy = state.starting || state.cancelling

    Column(modifier = Modifier.fillMaxWidth().padding(22.dp)) {
        SheetHeader(title = detail.title(), badge = "已支付", onClose = onClose)
        Spacer(Modifier.height(14.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = AppColors.Card,
            border = BorderStroke(0.8.dp, AppColors.Border)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PriceRow("订单号", "#${detail.orderId}")
                detail.cycle?.let { PriceRow("模式", it) }
                detail.workTime?.takeIf { it > 0 }?.let { PriceRow("预计时长", "${it}分钟") }
                PriceRow("实付金额", "¥${formatCents(detail.totalPriceCents)}", AppColors.Accent)
            }
        }

        if (isPureBle) {
            Spacer(Modifier.height(12.dp))
            Text(
                "该设备为纯蓝牙机型，请前往 U净 App 或小程序点击启动",
                fontSize = 13.sp,
                color = AppColors.Warning
            )
        }

        state.error?.let { err ->
            Spacer(Modifier.height(10.dp))
            Text(err, fontSize = 12.sp, color = AppColors.Danger)
        }

        Spacer(Modifier.height(18.dp))
        if (!isPureBle) {
            Button(
                onClick = onStart,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
            ) {
                Text(if (state.starting) "启动中…" else "立即启动洗衣", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onSelfClean,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("先筒自洁再洗", fontSize = 13.sp, color = AppColors.TextPrimary)
                }
                OutlinedButton(
                    onClick = onCancelOrder,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Danger)
                ) {
                    Text(if (state.cancelling) "取消中…" else "取消订单", fontSize = 13.sp)
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onCancelOrder,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Danger)
                ) {
                    Text(if (state.cancelling) "取消中…" else "取消订单", fontSize = 14.sp)
                }
                Button(
                    onClick = onClose,
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
                ) { Text("知道了") }
            }
        }
    }
}

@Composable
private fun RunningContent(
    state: LaundryViewModel.OrderFlowState.Running,
    nowMsProvider: () -> Long,
    onClose: () -> Unit,
    onRefresh: () -> Unit,
    onTogglePause: () -> Unit,
    onRestart: () -> Unit,
    onCancelOrder: () -> Unit
) {
    val detail = state.detail
    val statusLabel = when {
        detail.isPauseStatus == true -> "已暂停"
        !detail.statusRemark.isNullOrBlank() -> detail.statusRemark
        else -> UjingOrderStatus.name(detail.status).ifBlank { "运行中" }
    }
    val endAt = detail.endAt()
    val isPureBle = UjingModuleType.isPureBle(detail.moduleType)
    val isTerminal = UjingOrderActionPolicy.isTerminal(detail.status)

    Column(modifier = Modifier.fillMaxWidth().padding(22.dp)) {
        SheetHeader(title = detail.title(), badge = statusLabel, onClose = onClose)
        Spacer(Modifier.height(14.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = AppColors.Card,
            border = BorderStroke(0.8.dp, AppColors.Border)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PriceRow("订单号", "#${detail.orderId}")
                detail.cycle?.let { PriceRow("模式", it) }
                when {
                    endAt != null -> {
                        RunningCountdownRow(endAt = endAt, nowMsProvider = nowMsProvider)
                    }
                    detail.isPauseStatus == true -> {
                        PriceRow("当前状态", "已暂停", AppColors.Warning)
                    }
                    else -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("当前状态", fontSize = 13.sp, color = AppColors.TextSecondary)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (state.autoPolling && !isTerminal) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        color = AppColors.Accent,
                                        strokeWidth = 1.6.dp
                                    )
                                }
                                Text(statusLabel, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = AppColors.TextPrimary)
                            }
                        }
                    }
                }
            }
        }

        state.error?.let { err ->
            Spacer(Modifier.height(10.dp))
            Text(err, fontSize = 12.sp, color = AppColors.Danger)
        }

        Spacer(Modifier.height(18.dp))
        if (isTerminal) {
            Button(
                onClick = onClose,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
            ) { Text("关闭", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        } else {
            RunningActionButtons(
                detail = detail,
                startingSinceMs = state.startingSinceMs,
                busyAction = state.busyAction,
                isPureBle = isPureBle,
                nowMsProvider = nowMsProvider,
                onRefresh = onRefresh,
                onTogglePause = onTogglePause,
                onRestart = onRestart,
                onCancelOrder = onCancelOrder
            )
        }
    }
}

@Composable
private fun RunningCountdownRow(
    endAt: Long,
    nowMsProvider: () -> Long
) {
    val nowMs = nowMsProvider()
    val remainSec = ((endAt - nowMs) / 1000L).toInt().coerceAtLeast(0)
    val countdown = if (remainSec <= 0) {
        "可能已洗完"
    } else {
        "${UjingOrderActionPolicy.formatRemainingDuration(remainSec)} · 预计 ${formatSheetTimeHm(endAt)}"
    }
    PriceRow("剩余时间", countdown, AppColors.Accent)
}

@Composable
private fun RunningActionButtons(
    detail: UjingOrderDetail,
    startingSinceMs: Long?,
    busyAction: Boolean,
    isPureBle: Boolean,
    nowMsProvider: () -> Long,
    onRefresh: () -> Unit,
    onTogglePause: () -> Unit,
    onRestart: () -> Unit,
    onCancelOrder: () -> Unit
) {
    // 仅 21(启动中) 需要监听 15 秒解锁倒计时，其余状态不订阅 nowMsProvider 避免每秒无效重组
    val startingElapsedMs = if (detail.status == 21 && startingSinceMs != null) {
        (nowMsProvider() - startingSinceMs).coerceAtLeast(0L)
    } else 0L
    val canPauseResume = detail.status in setOf(30, 40) && !isPureBle
    val canRestart = UjingOrderActionPolicy.canRestartInDetail(detail.status, startingElapsedMs) && !isPureBle
    val canCancel = UjingOrderActionPolicy.canCancelInDetail(detail.status, startingElapsedMs)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedButton(
            onClick = onRefresh,
            enabled = !busyAction,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text("刷新状态", fontSize = 14.sp, color = AppColors.Accent)
        }
        if (canPauseResume) {
            Button(
                onClick = onTogglePause,
                enabled = !busyAction,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
            ) {
                Text(
                    if (detail.isPauseStatus == true) "继续运行" else "暂停",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        } else if (canRestart) {
            Button(
                onClick = onRestart,
                enabled = !busyAction,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
            ) {
                Text("重新启动", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    if (canCancel) {
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onCancelOrder,
            enabled = !busyAction,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Danger)
        ) {
            Text(if (busyAction) "处理中…" else "取消订单", fontSize = 14.sp)
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = AppColors.TextSecondary
    )
}

@Composable
private fun SelectableChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) AppColors.Accent.copy(alpha = 0.14f) else AppColors.Card,
        border = BorderStroke(
            width = if (selected) 1.2.dp else 0.8.dp,
            color = if (selected) AppColors.Accent else AppColors.Border
        )
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = when {
                selected -> AppColors.Accent
                enabled -> AppColors.TextPrimary
                else -> AppColors.TextSecondary.copy(alpha = 0.5f)
            }
        )
    }
}

@Composable
private fun PriceRow(
    label: String,
    value: String,
    valueColor: Color = AppColors.TextPrimary
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, color = AppColors.TextSecondary)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = valueColor)
    }
}
