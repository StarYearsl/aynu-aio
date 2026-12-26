package com.aynuaio.www.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronUp
import com.composables.icons.lucide.Lucide
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aynuaio.www.data.SpendingAnalytics
import com.aynuaio.www.data.TrendRange
import com.aynuaio.www.model.BillItem
import com.aynuaio.www.ui.theme.AppColors
import com.aynuaio.www.utils.MoneyFormat
import com.aynuaio.www.utils.PrefsHelper
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

enum class TrendChartType(val label: String) {
    BAR("柱形图"),
    LINE("折线图");

    fun toggle(): TrendChartType = if (this == BAR) LINE else BAR
}

@Composable
fun SpendingTrendCard(
    bills: List<BillItem>,
    loading: Boolean,
    modifier: Modifier = Modifier
) {
    val ioScope = rememberCoroutineScope()
    var range by remember {
        mutableStateOf(
            runCatching { TrendRange.valueOf(PrefsHelper.trendRange) }
                .getOrDefault(TrendRange.LAST_7_DAYS)
        )
    }
    var chartType by remember {
        mutableStateOf(
            runCatching { TrendChartType.valueOf(PrefsHelper.trendChartType) }
                .getOrDefault(TrendChartType.LINE)
        )
    }
    var collapsed by remember { mutableStateOf(PrefsHelper.trendCollapsed) }
    var selectedIndex by remember(range) { mutableIntStateOf(-1) }
    val today = remember { LocalDate.now() }
    val summary = remember(bills, range, today) {
        SpendingAnalytics.summarize(bills, range, today)
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = AppColors.Card),
        border = BorderStroke(0.8.dp, AppColors.Border),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(Modifier.padding(18.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("消费趋势", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AppColors.TextPrimary)
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                val next = !collapsed
                                collapsed = next
                                ioScope.launch(Dispatchers.IO) { PrefsHelper.trendCollapsed = next }
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (collapsed) Lucide.ChevronDown else Lucide.ChevronUp,
                        contentDescription = if (collapsed) "展开消费趋势" else "折叠消费趋势",
                        tint = AppColors.TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (!collapsed) {
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TrendMetric("总消费", MoneyFormat.withSymbol(summary.total), Modifier.weight(1f))
                    TrendMetric("消费次数", "${summary.count} 次", Modifier.weight(1f))
                    TrendMetric("单次平均", MoneyFormat.withSymbol(summary.average), Modifier.weight(1f))
                }

                Spacer(Modifier.height(18.dp))
                if (loading) {
                    Box(Modifier.fillMaxWidth().height(190.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp), color = AppColors.Accent, strokeWidth = 2.dp)
                    }
                } else {
                    val selected = summary.points.getOrNull(selectedIndex)
                    Row(
                        Modifier.fillMaxWidth().height(32.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            selected?.let {
                                "${it.date.format(SHORT_DATE)}  ${MoneyFormat.withSymbol(it.amount)} · ${it.count}次"
                            } ?: "每日明细",
                            color = if (selected == null) AppColors.TextSecondary else AppColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (selected == null) FontWeight.Normal else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(6.dp))
                        TrendRangeControl(range) { next ->
                            range = next
                            ioScope.launch(Dispatchers.IO) { PrefsHelper.trendRange = next.name }
                        }
                        Spacer(Modifier.width(6.dp))
                        TrendChartTypeToggle(chartType) {
                            val next = chartType.toggle()
                            chartType = next
                            ioScope.launch(Dispatchers.IO) { PrefsHelper.trendChartType = next.name }
                        }
                    }
                    TrendChart(summary.points.map { it.amount }, chartType, selectedIndex) { selectedIndex = it }
                    TrendAxisLabels(summary.points.map { it.date.format(SHORT_DATE) })
                }
            }
        }
    }
}

@Composable
private fun TrendRangeControl(
    selected: TrendRange,
    modifier: Modifier = Modifier,
    onSelected: (TrendRange) -> Unit
) {
    Row(
        modifier = modifier.height(30.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TrendRange.entries.forEach { range ->
            val active = range == selected
            Box(
                modifier = Modifier
                    .height(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) AppColors.Accent.copy(alpha = 0.14f) else Color.Transparent)
                    .clickable(
                        interactionSource = remember(range) { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = { onSelected(range) }
                    )
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    when (range) {
                        TrendRange.LAST_7_DAYS -> "7天"
                        TrendRange.LAST_30_DAYS -> "30天"
                        TrendRange.THIS_MONTH -> "本月"
                    },
                    color = if (active) AppColors.Accent else AppColors.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

/** 单个可点击切换按钮：点击在柱形图与折线图之间切换，节省横向空间。 */
@Composable
private fun TrendChartTypeToggle(
    selected: TrendChartType,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit
) {
    Box(
        modifier = modifier
            .height(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(AppColors.Accent.copy(alpha = 0.14f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = if (selected == TrendChartType.BAR) "切换为折线图" else "切换为柱形图",
                onClick = onToggle
            )
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            if (selected == TrendChartType.BAR) "柱形" else "折线",
            color = AppColors.Accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun TrendMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.Start) {
        Text(label, fontSize = 11.sp, color = AppColors.TextSecondary)
        Spacer(Modifier.height(3.dp))
        Text(value, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = AppColors.TextPrimary)
    }
}

@Composable
internal fun TrendChart(
    points: List<Double?>,
    chartType: TrendChartType,
    selectedIndex: Int,
    onSelected: (Int) -> Unit
) {
    val accent = AppColors.Accent
    val pointFill = AppColors.Card
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(146.dp)
            .pointerInput(points) {
                detectTapGestures { tap ->
                    if (points.isNotEmpty()) {
                        val index = if (points.size == 1) 0 else
                            (tap.x / size.width * (points.size - 1)).roundToInt()
                                .coerceIn(points.indices)
                        onSelected(index)
                    }
                }
            }
    ) {
        if (points.isEmpty()) return@Canvas
        val top = 10.dp.toPx()
        val bottom = size.height - 10.dp.toPx()
        val usableHeight = bottom - top
        val maxAmount = points.filterNotNull().maxOrNull()?.takeIf { it > 0.0 } ?: 1.0
        val barWidth = (size.width / points.size) * 0.58f
        val horizontalInset = if (chartType == TrendChartType.BAR) {
            (barWidth / 2f).coerceAtLeast(5.dp.toPx())
        } else {
            5.dp.toPx()
        }
        fun position(index: Int): Offset? {
            val value = points[index] ?: return null
            val ratio = (value / maxAmount).toFloat().coerceIn(0f, 1f)
            return Offset(
                TrendDisplayPolicy.plotX(index, points.size, size.width, horizontalInset),
                bottom - usableHeight * ratio
            )
        }

        if (chartType == TrendChartType.BAR) {
            val corner = (barWidth / 2f).coerceAtMost(4.dp.toPx())
            points.indices.forEach { index ->
                val p = position(index) ?: return@forEach
                drawRoundRect(
                    color = accent.copy(alpha = 0.72f),
                    topLeft = Offset(p.x - barWidth / 2f, p.y),
                    size = Size(barWidth, bottom - p.y),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner, corner)
                )
            }
        }
        if (chartType == TrendChartType.LINE) {
            // 空读数留出断点，不把缺失日期画成零用量。
            val line = Path()
            val area = Path()
            var previous: Offset? = null
            for (index in points.indices) {
                val point = position(index)
                if (point != null) {
                    if (previous == null) {
                        line.moveTo(point.x, point.y)
                        area.moveTo(point.x, bottom)
                    } else {
                        line.lineTo(point.x, point.y)
                    }
                    area.lineTo(point.x, point.y)
                    if (points.getOrNull(index + 1) == null) {
                        area.lineTo(point.x, bottom)
                        area.close()
                    }
                }
                previous = point
            }
            drawPath(area, accent.copy(alpha = 0.10f))
            drawPath(line, accent, style = Stroke(width = 2.5.dp.toPx()))
        }
        val visiblePoints = TrendDisplayPolicy.visiblePointIndices(points.size)
        visiblePoints.forEach { index ->
            val p = position(index) ?: return@forEach
            val selected = index == selectedIndex
            drawCircle(accent, radius = if (selected) 5.dp.toPx() else 3.dp.toPx(), center = p)
            drawCircle(pointFill, radius = if (selected) 2.dp.toPx() else 1.dp.toPx(), center = p)
        }
    }
}

@Composable
internal fun TrendAxisLabels(points: List<String>) {
    if (points.isEmpty()) return
    val indices = TrendDisplayPolicy.axisIndices(points.size)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        indices.forEach { index ->
            Text(points[index], fontSize = 10.sp, color = AppColors.TextSecondary)
        }
    }
}

private val SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d")
