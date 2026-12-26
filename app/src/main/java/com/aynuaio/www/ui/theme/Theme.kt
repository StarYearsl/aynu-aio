package com.aynuaio.www.ui.theme

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.LocalIndication
import androidx.compose.material.ripple
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color

enum class ThemeMode { LIGHT, DARK }

/** 用户选择的主题偏好：跟随系统 / 固定浅色 / 固定深色 */
enum class ThemePreference { SYSTEM, LIGHT, DARK }

fun parseThemePreference(raw: String?): ThemePreference = when (raw?.trim()?.uppercase()) {
    "LIGHT" -> ThemePreference.LIGHT
    "DARK" -> ThemePreference.DARK
    else -> ThemePreference.SYSTEM
}

fun ThemePreference.resolve(isSystemDark: Boolean): ThemeMode = when (this) {
    ThemePreference.SYSTEM -> if (isSystemDark) ThemeMode.DARK else ThemeMode.LIGHT
    ThemePreference.LIGHT -> ThemeMode.LIGHT
    ThemePreference.DARK -> ThemeMode.DARK
}

fun Context.isSystemDarkMode(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

/** 功能页主题色：洗衣（清新绿） / 洗澡（经典蓝） / 电费（浅黄） */
enum class PageAccent { GREEN, BLUE, YELLOW }

/**
 * 计算当前页面应使用的主题色：
 * - Tab 0（洗衣）-> 清新绿
 * - Tab 1（洗澡）-> 经典蓝
 * - Tab 3（电费）-> 浅黄，位于我的左侧
 * - Tab 2（我的）-> 跟随上一个停留的功能页主题色
 */
fun resolvePageAccent(currentTab: Int, lastServiceTab: Int): PageAccent = when (currentTab) {
    0 -> PageAccent.GREEN
    1 -> PageAccent.BLUE
    3 -> PageAccent.YELLOW
    else -> when (lastServiceTab) {
        3 -> PageAccent.YELLOW
        1 -> PageAccent.BLUE
        else -> PageAccent.GREEN
    }
}

// ── 页面主题强调色 ──
val LaundryLightAccent = Color(0xFF0E9F6E)
val LaundryDarkAccent = Color(0xFF34D399)
val LaundryDarkOnPrimary = Color(0xFF052E16)

val ShowerLightAccent = Color(0xFF2563EB)
val ShowerDarkAccent = Color(0xFF58A6FF)
val ShowerDarkOnPrimary = Color(0xFF062E6F)

// ── Light palette（液态玻璃：半透明卡片 + 微光描边） ──
val LightColors = AppColorSet(
    Background = Color(0xFFF1F5F9),
    Card = Color(0xB8FFFFFF),          // 72% 透白玻璃
    SolidSurface = Color(0xFFFFFFFF),  // 弹窗等需完全遮挡的场合用纯色
    Primary = Color(0xFF0D1117),
    Accent = ShowerLightAccent,
    TextPrimary = Color(0xFF111827),
    TextSecondary = Color(0xFF6B7280),
    Success = Color(0xFF22C55E), Warning = Color(0xFFF59E0B),
    Danger = Color(0xFFEF4444), ActiveBg = Color(0xFFFFF7ED),
    SurfaceVariant = Color(0xFFF0F0F0),
    Border = Color(0x14000000),        // 玻璃微光描边（极淡，仅提示圆角轮廓）
    isDark = false
)

// ── Dark palette（液态玻璃：半透明磨砂 + 微光描边） ──
val DarkColors = AppColorSet(
    Background = Color(0xFF0E131D),
    Card = Color(0xBF1D232E),          // 75% 磨砂玻璃
    SolidSurface = Color(0xFF161B22),
    Primary = Color(0xFFE6EDF3),
    Accent = ShowerDarkAccent,
    TextPrimary = Color(0xFFE6EDF3),
    TextSecondary = Color(0xFF8B949E),
    Success = Color(0xFF3FB950), Warning = Color(0xFFD29922),
    Danger = Color(0xFFF85149), ActiveBg = Color(0xFF1B1F23),
    SurfaceVariant = Color(0xFF21262D),
    Border = Color(0x14FFFFFF),
    isDark = true
)

data class AppColorSet(
    val Background: Color, val Card: Color,
    val SolidSurface: Color = Color.White,
    val Primary: Color, val Accent: Color,
    val TextPrimary: Color, val TextSecondary: Color,
    val Success: Color, val Warning: Color,
    val Danger: Color, val ActiveBg: Color,
    val SurfaceVariant: Color,
    val Border: Color = Color(0x18FFFFFF),
    val isDark: Boolean = false
)

// 使用 compositionLocalOf，以便页面切换时 Accent 平滑过渡仅重组读取颜色的节点。
val LocalAppColors = compositionLocalOf { LightColors }
val LocalThemeMode = compositionLocalOf { mutableStateOf(ThemeMode.LIGHT) }

/** Convenience: use AppColors.xxx in composable functions */
object AppColors {
    val Background: Color @Composable get() = LocalAppColors.current.Background
    val Card: Color @Composable get() = LocalAppColors.current.Card
    val SolidSurface: Color @Composable get() = LocalAppColors.current.SolidSurface
    val Primary: Color @Composable get() = LocalAppColors.current.Primary
    val Accent: Color @Composable get() = LocalAppColors.current.Accent
    val TextPrimary: Color @Composable get() = LocalAppColors.current.TextPrimary
    val TextSecondary: Color @Composable get() = LocalAppColors.current.TextSecondary
    val Success: Color @Composable get() = LocalAppColors.current.Success
    val Warning: Color @Composable get() = LocalAppColors.current.Warning
    val Danger: Color @Composable get() = LocalAppColors.current.Danger
    val ActiveBg: Color @Composable get() = LocalAppColors.current.ActiveBg
    val Border: Color @Composable get() = LocalAppColors.current.Border
    val isDark: Boolean @Composable get() = LocalAppColors.current.isDark
}

fun resolveAccentColor(dark: Boolean, pageAccent: PageAccent): Color = when (pageAccent) {
    PageAccent.GREEN -> if (dark) LaundryDarkAccent else LaundryLightAccent
    PageAccent.YELLOW -> if (dark) Color(0xFFFFDF81) else Color(0xFFFFE28A)
    PageAccent.BLUE -> if (dark) ShowerDarkAccent else ShowerLightAccent
}

fun resolveOnPrimaryColor(dark: Boolean, pageAccent: PageAccent): Color = when {
    pageAccent == PageAccent.YELLOW -> Color(0xFF422F00)
    !dark -> Color.White
    pageAccent == PageAccent.GREEN -> LaundryDarkOnPrimary
    else -> ShowerDarkOnPrimary
}

/**
 * 按「指定模式 + 页面主题色」渲染静态缓存主题。
 * 不在顶层做每帧颜色动画，避免切换页面时触发整棵 UI 树连续重组；
 * 局部颜色过渡由顶部环境微光与底部胶囊栏在各自节点内完成。
 */
@Composable
fun LinYuThemeSpecific(
    mode: ThemeMode,
    pageAccent: PageAccent = PageAccent.BLUE,
    content: @Composable () -> Unit
) {
    val dark = (mode == ThemeMode.DARK)
    val themeBundle = remember(dark, pageAccent) {
        val baseSet = if (dark) DarkColors else LightColors
        val accent = resolveAccentColor(dark, pageAccent)
        val onPrimary = resolveOnPrimaryColor(dark, pageAccent)
        val set = baseSet.copy(Accent = accent)
        val scheme = if (dark) darkColorScheme(
            primary = accent, background = set.Background, surface = set.SolidSurface,
            surfaceContainer = set.SolidSurface, surfaceContainerHigh = set.SolidSurface,
            surfaceContainerHighest = set.SolidSurface,
            onPrimary = onPrimary, secondary = set.TextSecondary,
            surfaceVariant = set.SurfaceVariant
        ) else lightColorScheme(
            primary = accent, background = set.Background, surface = set.SolidSurface,
            surfaceContainer = set.SolidSurface, surfaceContainerHigh = set.SolidSurface,
            surfaceContainerHighest = set.SolidSurface,
            onPrimary = onPrimary, secondary = set.TextSecondary,
            surfaceVariant = set.SurfaceVariant
        )
        Triple(set, scheme, ripple(color = accent.copy(alpha = 0.35f)))
    }
    val (set, scheme, indication) = themeBundle
    CompositionLocalProvider(
        LocalAppColors provides set,
        // 全局提供更明显的点击涟漪（默认涟漪太淡，感知不到）
        LocalIndication provides indication
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** 为常驻 Tab 页面绑定独立的静态页面主题色，切换 Tab 时不会引起页面内部主题重组。 */
@Composable
fun PageAccentTheme(
    pageAccent: PageAccent,
    content: @Composable () -> Unit
) {
    val dark = LocalAppColors.current.isDark
    LinYuThemeSpecific(
        mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT,
        pageAccent = pageAccent,
        content = content
    )
}

/** 跟随 [LocalThemeMode] 的常规入口 */
@Composable
fun LinYuTheme(
    pageAccent: PageAccent = PageAccent.BLUE,
    content: @Composable () -> Unit
) {
    val themeMode by LocalThemeMode.current
    LinYuThemeSpecific(themeMode, pageAccent, content)
}
