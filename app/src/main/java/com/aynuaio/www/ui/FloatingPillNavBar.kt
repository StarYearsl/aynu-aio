package com.aynuaio.www.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aynuaio.www.ui.theme.AppColors
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.ShowerHead
import com.composables.icons.lucide.Zap
import com.composables.icons.lucide.User
import com.composables.icons.lucide.WashingMachine

/**
 * 悬浮胶囊底栏：保持原页面 ID，按可见顺序布局，单一高亮滑块跟随选中项并随主题色平滑过渡。
 */
@Composable
fun FloatingPillNavBar(
    currentTab: Int,
    showElectricity: Boolean,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val isDark = AppColors.isDark
    val tabs = if (showElectricity) listOf(0, 1, 3, 2) else listOf(0, 1, 2)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 22.dp, start = 24.dp, end = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = if (isDark) Color(0xB81A202C) else Color(0xD8FFFFFF),
            border = BorderStroke(1.dp, if (isDark) Color(0x28FFFFFF) else Color(0x18000000)),
            shadowElevation = 10.dp,
            tonalElevation = 0.dp,
            modifier = Modifier.width(if (showElectricity) 336.dp else 276.dp)
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(4.dp)) {
                val itemWidth = maxWidth / tabs.size

                val animatedOffset by animateDpAsState(
                    targetValue = itemWidth * tabs.indexOf(currentTab).coerceAtLeast(0),
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 380f),
                    label = "SpringPillOffset"
                )
                val pillAccent by animateColorAsState(
                    targetValue = AppColors.Accent,
                    animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
                    label = "PillAccentColor"
                )

                Surface(
                    modifier = Modifier
                        .offset { IntOffset(animatedOffset.roundToPx(), 0) }
                        .width(itemWidth).height(42.dp),
                    shape = RoundedCornerShape(22.dp),
                    color = pillAccent,
                    shadowElevation = 2.dp
                ) {}

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    tabs.forEach { id ->
                        val (label, icon) = when (id) {
                            0 -> "洗衣" to Lucide.WashingMachine
                            1 -> "洗澡" to Lucide.ShowerHead
                            3 -> "电费" to Lucide.Zap
                            else -> "我的" to Lucide.User
                        }
                        NavBarTabItem(Modifier.weight(1f), label, icon, currentTab == id, isDark) {
                            if (currentTab != id) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onTabSelected(id)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavBarTabItem(
    modifier: Modifier = Modifier,
    label: String,
    icon: ImageVector,
    isSelected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit
) {
    val activeColor = if (AppColors.Accent.luminance() > 0.5f) Color(0xFF0F172A) else Color.White
    val inactiveColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
    val contentColor by animateColorAsState(
        targetValue = if (isSelected) activeColor else inactiveColor,
        animationSpec = tween(200),
        label = "TabContentColor"
    )
    val scale by animateFloatAsState(
        targetValue = if (isSelected) 1.04f else 1.0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 400f),
        label = "TabScale"
    )
    Box(
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(22.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .scale(scale),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(icon, null, tint = contentColor, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, color = contentColor, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
    }
}
