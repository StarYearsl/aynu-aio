package com.aynuaio.www.ui

// 从 UserScreen.kt 拆出：设置页开关卡片（仅依赖 PrefsHelper）。

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aynuaio.www.ui.theme.AppColors
import com.aynuaio.www.utils.PrefsHelper

/**
 * 消费趋势开关。
 *
 * 控制账单页「消费趋势」统计卡片（`SpendingTrendCard`）的显隐，不影响账单数据本身。
 */
@Composable
internal fun TrendToggleCard(viewModel: MainViewModel? = null) {
    var localEnabled by remember { mutableStateOf(PrefsHelper.trendEnabled) }
    val enabled = viewModel?.trendEnabled ?: localEnabled
    BaseCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("消费趋势", fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    color = AppColors.TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (enabled) "在洗澡页显示消费统计图" else "已隐藏洗澡页的消费统计图",
                    color = AppColors.TextSecondary, fontSize = 13.sp
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = enabled,
                onCheckedChange = {
                    if (viewModel != null) {
                        viewModel.updateTrendEnabled(it)
                    } else {
                        localEnabled = it
                        PrefsHelper.trendEnabled = it
                    }
                },
                colors = SwitchDefaults.colors(checkedTrackColor = AppColors.Accent)
            )
        }
    }
}
