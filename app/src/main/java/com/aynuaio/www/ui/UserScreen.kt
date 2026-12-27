package com.aynuaio.www.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import com.composables.icons.lucide.ArrowLeft
import com.composables.icons.lucide.ArrowRight
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronUp
import com.composables.icons.lucide.Eye
import com.composables.icons.lucide.EyeOff
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Moon
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Settings
import com.composables.icons.lucide.Sun
import com.composables.icons.lucide.SunMoon
import com.composables.icons.lucide.TriangleAlert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aynuaio.www.BuildConfig
import com.aynuaio.www.utils.MD5Utils
import com.aynuaio.www.api.GitLabApi
import com.aynuaio.www.api.GitLabRelease
import com.aynuaio.www.api.NetworkModule
import com.aynuaio.www.api.ProjectAuthContext
import com.aynuaio.www.data.AuthRepository
import com.aynuaio.www.data.UserReleaseNote
import com.aynuaio.www.data.UserReleaseNotesRepository
import com.aynuaio.www.api.forgetPasswordSafe
import com.aynuaio.www.api.updatePasswordSafe
import com.aynuaio.www.api.updatePhoneSafe
import com.aynuaio.www.ui.theme.AppColors
import com.aynuaio.www.ui.theme.LocalThemeReveal
import com.aynuaio.www.ui.theme.ThemePreference
import com.aynuaio.www.utils.ApkDownloadState
import com.aynuaio.www.utils.ApkInstallResult
import com.aynuaio.www.utils.ApkUpdater
import com.aynuaio.www.utils.PrefsHelper
import com.aynuaio.www.utils.UserFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** 「我的」页面中可编辑的卡片类型（声明顺序即默认顺序） */
enum class UserCardType(val title: String) {
    ACCOUNT("趣智校园账号"),
    UJING_ACCOUNT("U净账号"),
    ACADEMIC("教务账号"),
    ELECTRICITY("展示电费"),
    UPDATE("软件更新"),
    LOG("运行日志"),
    FEATURE_MANAGEMENT("开关管理")
}

private fun loadHiddenCards(value: String): Set<String> =
    value.split(',').map(String::trim).filter(String::isNotEmpty).toSet()

private object UserPageCache {
    var latestReleaseFetched: Boolean = false
    var latestRelease: GitLabRelease? = null
}

private fun themePreferenceIcon(pref: ThemePreference): ImageVector = when (pref) {
    ThemePreference.SYSTEM -> Lucide.SunMoon
    ThemePreference.LIGHT -> Lucide.Sun
    ThemePreference.DARK -> Lucide.Moon
}

private fun themePreferenceLabel(pref: ThemePreference): String = when (pref) {
    ThemePreference.SYSTEM -> "跟随系统"
    ThemePreference.LIGHT -> "浅色"
    ThemePreference.DARK -> "深色"
}

@Composable
fun UserScreen(
    phone: String,
    isLoggedIn: Boolean = true,
    onRequestLogin: () -> Unit = {},
    onLogout: () -> Unit,
    viewModel: MainViewModel? = null,
    laundryViewModel: LaundryViewModel? = null,
    onSettingsVisibilityChanged: (Boolean) -> Unit = {},
    editMode: Boolean,
    onEditModeChange: (Boolean) -> Unit,
    isActive: Boolean = true
) {
    LaunchedEffect(isLoggedIn) {
        if (isLoggedIn) viewModel?.loadAccountInfo()
    }
    LaunchedEffect(Unit) {
        laundryViewModel?.syncFromStorageAsync()
    }

    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showLogViewer by remember { mutableStateOf(false) }
    LaunchedEffect(isLoggedIn) {
        if (!isLoggedIn) showLogViewer = false
    }
    val migrateLegacyLayout = remember {
        PrefsHelper.userProfileCardOrder.isBlank() &&
            PrefsHelper.userSettingsCardOrder.isBlank() &&
            PrefsHelper.userCardOrder.isNotBlank()
    }
    var pages by remember {
        mutableStateOf(
            UserCardLayoutPolicy.restorePages(
                PrefsHelper.userProfileCardOrder,
                PrefsHelper.userSettingsCardOrder,
                PrefsHelper.userCardOrder,
                PrefsHelper.userFeatureCardOrder
            )
        )
    }
    val legacyHiddenCards = remember { loadHiddenCards(PrefsHelper.userHiddenCards) }
    var profileHiddenCards by remember {
        mutableStateOf(
            if (migrateLegacyLayout) legacyHiddenCards else loadHiddenCards(PrefsHelper.userProfileHiddenCards)
        )
    }
    var settingsHiddenCards by remember {
        mutableStateOf(
            if (migrateLegacyLayout) legacyHiddenCards else loadHiddenCards(PrefsHelper.userSettingsHiddenCards)
        )
    }
    val themeReveal = LocalThemeReveal.current
    val iconPreference = themeReveal.pendingPreference ?: themeReveal.currentPreference
    var themeButtonBounds by remember { mutableStateOf(Rect.Zero) }
    var showThemeMenu by remember { mutableStateOf(false) }

    // 电费关闭时，拖动其他卡片仍保留教务账号原来的位置。
    fun reordered(original: List<UserCardType>, visible: List<UserCardType>): List<UserCardType> {
        val index = original.indexOf(UserCardType.ACADEMIC)
        if (index < 0 || UserCardType.ACADEMIC in visible) return visible
        return visible.toMutableList().apply { add(index.coerceAtMost(size), UserCardType.ACADEMIC) }
    }

    fun saveLayout(updated: UserCardLayoutPolicy.CardPages = pages) {
        pages = updated
        PrefsHelper.saveUserCardLayout(
            updated.profile.joinToString(",") { it.name },
            updated.settings.joinToString(",") { it.name },
            updated.features.joinToString(",") { it.name },
            profileHiddenCards.joinToString(","),
            settingsHiddenCards.joinToString(",")
        )
    }

    LaunchedEffect(showSettings) { onSettingsVisibilityChanged(showSettings) }
    LaunchedEffect(migrateLegacyLayout) { if (migrateLegacyLayout) saveLayout() }
    DisposableEffect(Unit) { onDispose { onSettingsVisibilityChanged(false) } }

    if (showSettings) {
        SettingsScreen(
            phone = phone,
            isLoggedIn = isLoggedIn,
            onRequestLogin = onRequestLogin,
            viewModel = viewModel,
            laundryViewModel = laundryViewModel,
            editMode = editMode,
            onEditModeChange = onEditModeChange,
            cardOrder = pages.settings.filter { it != UserCardType.ACADEMIC || viewModel?.electricity?.enabled == true },
            featureOrder = pages.features,
            hiddenCards = settingsHiddenCards,
            onCardOrderChange = { saveLayout(pages.copy(settings = reordered(pages.settings, it))) },
            onFeatureOrderChange = { saveLayout(pages.copy(features = it)) },
            onHiddenCardsChange = {
                settingsHiddenCards = it
                saveLayout()
            },
            onMoveToProfile = { type ->
                profileHiddenCards = profileHiddenCards - type.name
                settingsHiddenCards = settingsHiddenCards - type.name
                saveLayout(UserCardLayoutPolicy.moveToProfile(type, pages))
            },
            onMoveIntoFeatures = { saveLayout(UserCardLayoutPolicy.moveToFeatures(it, pages)) },
            onMoveOutOfFeatures = { saveLayout(UserCardLayoutPolicy.moveToSettings(it, pages)) },
            onShowLog = { if (isLoggedIn) showLogViewer = true },
            onBack = { showSettings = false },
            onLogout = onLogout,
            isActive = isActive
        )
        if (showLogViewer) LogViewerDialog(onDismiss = { showLogViewer = false })
        return
    }

    Column(modifier = Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("我的账号", modifier = Modifier.reportToastPageTitleCenter(), fontSize = 22.sp,
                fontWeight = FontWeight.Bold, color = AppColors.TextPrimary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                EditModeButton(editMode, onClick = { onEditModeChange(!editMode) })
                Box {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .onGloballyPositioned { themeButtonBounds = it.boundsInRoot() }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClickLabel = "选择主题"
                            ) { showThemeMenu = true },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            themePreferenceIcon(iconPreference),
                            contentDescription = "选择主题",
                            tint = AppColors.TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showThemeMenu,
                        onDismissRequest = { showThemeMenu = false },
                        shape = RoundedCornerShape(14.dp),
                        containerColor = AppColors.SolidSurface
                    ) {
                        ThemePreference.values().forEach { pref ->
                            val selected = pref == iconPreference
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        themePreferenceIcon(pref),
                                        contentDescription = null,
                                        tint = if (selected) AppColors.Accent else AppColors.TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        themePreferenceLabel(pref),
                                        color = if (selected) AppColors.Accent else AppColors.TextPrimary
                                    )
                                },
                                trailingIcon = if (selected) {
                                    {
                                        Icon(
                                            Lucide.Check,
                                            contentDescription = null,
                                            tint = AppColors.Accent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                } else null,
                                onClick = {
                                    showThemeMenu = false
                                    themeReveal.select(pref, themeButtonBounds)
                                }
                            )
                        }
                    }
                }
                IconButton(onClick = { showSettings = true }) {
                    Icon(Lucide.Settings, contentDescription = "打开设置", tint = AppColors.TextSecondary, modifier = Modifier.size(20.dp))
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        if (PrefsHelper.usingPlaintextFallback) {
            PlaintextStorageWarning()
            Spacer(Modifier.height(16.dp))
        }
        EditableUserCardList(
            editMode = editMode,
            order = pages.profile.filter { it != UserCardType.ACADEMIC || viewModel?.electricity?.enabled == true },
            hiddenCards = profileHiddenCards,
            onOrderChange = { saveLayout(pages.copy(profile = reordered(pages.profile, it))) },
            onHiddenCardsChange = {
                profileHiddenCards = it
                saveLayout()
            },
            moveIcon = Lucide.ArrowRight,
            moveDescription = "移到设置页面",
            onMove = { type ->
                profileHiddenCards = profileHiddenCards - type.name
                settingsHiddenCards = settingsHiddenCards - type.name
                saveLayout(UserCardLayoutPolicy.moveToSettings(type, pages))
            }
        ) { type ->
            UserCardContent(type, phone, isLoggedIn, onRequestLogin, viewModel, laundryViewModel, { showLogViewer = true })
        }
        Spacer(Modifier.height(100.dp)) // 底部留出悬浮导航栏空间
    }
    if (showLogViewer) LogViewerDialog(onDismiss = { showLogViewer = false })
}

/**
 * 加密存储降级警告。
 *
 * `PrefsHelper` 在 `EncryptedSharedPreferences` 初始化失败（设备不支持 / Keystore 损坏）
 * 时会退回明文文件 `linyu_prefs_plain`。这个降级此前是**完全静默**的——只往日志里
 * 写一行，而 `usingPlaintextFallback` 这个观察口从来没有人读。
 *
 * 后果不只是「少了个提示」：用户的 `loginCode` / `userId` / 手机号以明文躺在本机，
 * 界面上却一切如常，看上去仍然「已加密」，因此必须显式提醒用户。
 *
 * ⚠️ 这条**故意不做可关闭、也不进卡片排序系统**：它是安全警告，
 * 一旦能被用户隐藏或排序到角落，就等于没有提示。
 */
@Composable
private fun PlaintextStorageWarning() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = AppColors.Card),
        border = BorderStroke(1.dp, AppColors.Danger)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                Lucide.TriangleAlert,
                contentDescription = null,
                tint = AppColors.Danger,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    "加密存储不可用",
                    color = AppColors.Danger,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "本机加密存储不可用，已停止保存登录凭证与敏感数据，登录将会失败。" +
                        "请退出登录并清除应用数据后重试；若仍然如此，说明该设备不支持加密存储。",
                    color = AppColors.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
        }
    }
}

@Composable
private fun SettingsScreen(
    phone: String,
    isLoggedIn: Boolean,
    onRequestLogin: () -> Unit,
    viewModel: MainViewModel?,
    laundryViewModel: LaundryViewModel?,
    editMode: Boolean,
    onEditModeChange: (Boolean) -> Unit,
    cardOrder: List<UserCardType>,
    featureOrder: List<UserCardType>,
    hiddenCards: Set<String>,
    onCardOrderChange: (List<UserCardType>) -> Unit,
    onFeatureOrderChange: (List<UserCardType>) -> Unit,
    onHiddenCardsChange: (Set<String>) -> Unit,
    onMoveToProfile: (UserCardType) -> Unit,
    onMoveIntoFeatures: (UserCardType) -> Unit,
    onMoveOutOfFeatures: (UserCardType) -> Unit,
    onShowLog: () -> Unit,
    onBack: () -> Unit,
    onLogout: () -> Unit,
    isActive: Boolean = true
) {
    BackHandler(enabled = isActive, onBack = onBack)
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
        SettingsPageHeader("设置", onBack, "返回我的页面") {
            EditModeButton(editMode, onClick = { onEditModeChange(!editMode) })
        }
        Spacer(Modifier.height(16.dp))
        EditableUserCardList(
            editMode = editMode,
            order = cardOrder,
            hiddenCards = hiddenCards,
            onOrderChange = onCardOrderChange,
            onHiddenCardsChange = onHiddenCardsChange,
            moveIcon = Lucide.ArrowLeft,
            moveDescription = "移到我的页面",
            onMove = onMoveToProfile,
            onMoveIntoFeatures = onMoveIntoFeatures
        ) { type ->
            if (type == UserCardType.FEATURE_MANAGEMENT) {
                BaseCard {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        var expanded by rememberSaveable { mutableStateOf(true) }
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(
                                    enabled = !editMode,
                                    interactionSource = null,
                                    indication = null,
                                    role = Role.Button
                                ) { expanded = !expanded }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                type.title, modifier = Modifier.weight(1f),
                                fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                                color = AppColors.TextPrimary
                            )
                            if (!editMode) {
                                Icon(
                                    if (expanded) Lucide.ChevronUp else Lucide.ChevronDown,
                                    contentDescription = if (expanded) "折叠开关管理" else "展开开关管理",
                                    tint = AppColors.TextSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        if (expanded || editMode) {
                            Spacer(Modifier.height(8.dp))
                            if (featureOrder.none { it.name !in hiddenCards } && !editMode) {
                                Text(
                                    "暂无显示的功能", modifier = Modifier.padding(8.dp),
                                    color = AppColors.TextSecondary, fontSize = 13.sp
                                )
                            }
                            EditableUserCardList(
                                editMode = editMode,
                                order = featureOrder,
                                hiddenCards = hiddenCards,
                                onOrderChange = onFeatureOrderChange,
                                onHiddenCardsChange = onHiddenCardsChange,
                                moveIcon = Lucide.ArrowRight,
                                moveDescription = "移出开关管理",
                                onMove = onMoveOutOfFeatures,
                                spacing = 8.dp
                            ) { feature ->
                                UserCardContent(feature, phone, isLoggedIn, onRequestLogin, viewModel, laundryViewModel, onShowLog)
                            }
                        }
                    }
                }
            } else {
                UserCardContent(type, phone, isLoggedIn, onRequestLogin, viewModel, laundryViewModel, onShowLog)
            }
        }
        if (isLoggedIn || laundryViewModel?.ujingLoggedIn == true) {
            OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Danger)) {
                Text("退出登录")
            }
            Spacer(Modifier.height(8.dp))
        }
        Text("安师大杂烩 v${BuildConfig.VERSION_NAME} · aynu-aio",
            color = AppColors.TextSecondary, fontSize = 12.sp)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
internal fun SettingsPageHeader(
    title: String,
    onBack: () -> Unit,
    backLabel: String = "返回",
    backIcon: ImageVector = Lucide.ArrowLeft,
    actions: @Composable RowScope.() -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(backIcon, backLabel, tint = AppColors.TextPrimary, modifier = Modifier.size(20.dp))
        }
        Text(title, Modifier.weight(1f).reportToastPageTitleCenter(), fontSize = 22.sp, fontWeight = FontWeight.Bold,
            color = AppColors.TextPrimary)
        actions()
    }
}

@Composable
private fun UserCardContent(
    type: UserCardType,
    phone: String,
    isLoggedIn: Boolean,
    onRequestLogin: () -> Unit,
    viewModel: MainViewModel?,
    laundryViewModel: LaundryViewModel?,
    onShowLog: () -> Unit
) {
    when (type) {
        UserCardType.ACCOUNT -> AccountCard(phone, isLoggedIn, onRequestLogin, viewModel)
        UserCardType.UJING_ACCOUNT -> UjingAccountCard(phone, viewModel, laundryViewModel)
        UserCardType.ELECTRICITY -> viewModel?.let { ElectricityToggleCard(it.electricity) }
        UserCardType.ACADEMIC -> viewModel?.let { AcademicCard(it.electricity) }
        UserCardType.LOG -> LogCard(isLoggedIn = isLoggedIn, onOpen = onShowLog)
        UserCardType.UPDATE -> UpdateCard()
        UserCardType.FEATURE_MANAGEMENT -> Unit
    }
}

/** 统一的卡片外观 */
@Composable
internal fun BaseCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = AppColors.Card),
        border = BorderStroke(0.8.dp, AppColors.Border),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        content = content
    )
}

@Composable
private fun EditableUserCardList(
    editMode: Boolean,
    order: List<UserCardType>,
    hiddenCards: Set<String>,
    onOrderChange: (List<UserCardType>) -> Unit,
    onHiddenCardsChange: (Set<String>) -> Unit,
    moveIcon: ImageVector,
    moveDescription: String,
    onMove: (UserCardType) -> Unit,
    onMoveIntoFeatures: ((UserCardType) -> Unit)? = null,
    spacing: Dp = 16.dp,
    afterItem: @Composable (UserCardType) -> Unit = {},
    content: @Composable (UserCardType) -> Unit
) {
    val visibleCards = order.filter { editMode || it.name !in hiddenCards }
    visibleCards.forEachIndexed { index, type ->
        key(type) {
            val above = visibleCards.getOrNull(index - 1)
            val below = visibleCards.getOrNull(index + 1)
            EditableCardSlot(
                editMode = editMode,
                title = type.title,
                isHidden = type.name in hiddenCards,
                canMoveUp = above != null,
                canMoveDown = below != null,
                onMoveUp = { above?.let { onOrderChange(UserCardLayoutPolicy.swapCards(order, type, it)) } },
                onMoveDown = { below?.let { onOrderChange(UserCardLayoutPolicy.swapCards(order, type, it)) } },
                onToggleHide = {
                    onHiddenCardsChange(
                        if (type.name in hiddenCards) hiddenCards - type.name else hiddenCards + type.name
                    )
                },
                moveToOtherPageIcon = moveIcon,
                moveToOtherPageDescription = moveDescription,
                onMoveToOtherPage = if (type == UserCardType.FEATURE_MANAGEMENT) null else ({ onMove(type) }),
                onMoveIntoFeatures = onMoveIntoFeatures
                    ?.takeIf { type in UserCardLayoutPolicy.featureDefaults }
                    ?.let { move -> { move(type) } }
            ) {
                content(type)
            }
            Spacer(Modifier.height(spacing))
            afterItem(type)
        }
    }
}

/** 编辑模式下在卡片上方显示的操作条；非编辑模式直接渲染卡片 */
@Composable
private fun EditableCardSlot(
    editMode: Boolean,
    title: String,
    isHidden: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onToggleHide: () -> Unit,
    moveToOtherPageIcon: ImageVector,
    moveToOtherPageDescription: String,
    onMoveToOtherPage: (() -> Unit)?,
    onMoveIntoFeatures: (() -> Unit)?,
    content: @Composable () -> Unit
) {
    Column {
        if (editMode) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (isHidden) "$title（已隐藏）" else title,
                    fontSize = 13.sp,
                    color = if (isHidden) AppColors.TextSecondary.copy(alpha = 0.6f) else AppColors.TextSecondary,
                    modifier = Modifier.weight(1f)
                )
                if (onMoveIntoFeatures != null) {
                    IconButton(onClick = onMoveIntoFeatures, modifier = Modifier.size(34.dp)) {
                        Icon(Lucide.Plus, "移入开关管理", tint = AppColors.Accent, modifier = Modifier.size(18.dp))
                    }
                }
                if (onMoveToOtherPage != null) {
                    IconButton(onClick = onMoveToOtherPage, modifier = Modifier.size(34.dp)) {
                        Icon(moveToOtherPageIcon, moveToOtherPageDescription, tint = AppColors.Accent, modifier = Modifier.size(18.dp))
                    }
                }
                IconButton(onClick = onMoveUp, enabled = canMoveUp, modifier = Modifier.size(34.dp)) {
                    Icon(Lucide.ChevronUp, "上移",
                        tint = if (canMoveUp) AppColors.Accent else AppColors.TextSecondary.copy(alpha = 0.3f),
                        modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onMoveDown, enabled = canMoveDown, modifier = Modifier.size(34.dp)) {
                    Icon(Lucide.ChevronDown, "下移",
                        tint = if (canMoveDown) AppColors.Accent else AppColors.TextSecondary.copy(alpha = 0.3f),
                        modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onToggleHide, modifier = Modifier.size(34.dp)) {
                    Icon(
                        if (isHidden) Lucide.Eye else Lucide.EyeOff,
                        if (isHidden) "显示" else "隐藏",
                        tint = if (isHidden) AppColors.Success else AppColors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        // 隐藏状态下，编辑模式中卡片半透明显示
        Box(modifier = if (editMode && isHidden) Modifier.alpha(0.45f) else Modifier) {
            content()
        }
    }
}

@Composable
private fun AccountCard(
    phone: String,
    isLoggedIn: Boolean,
    onRequestLogin: () -> Unit,
    viewModel: MainViewModel?
) {
    var showChangePhone by remember { mutableStateOf(false) }
    var showChangePassword by remember { mutableStateOf(false) }
    var manageExpanded by remember { mutableStateOf(false) }

    // ViewModel 的 State 优先（能触发重组），没有就退回 Prefs 里的持久化值
    val info = viewModel?.accountInfo
    val name = info?.name?.takeIf { it.isNotEmpty() }
        ?: PrefsHelper.userName.takeIf { it.isNotEmpty() }
    val studentId = info?.idCardNumber?.takeIf { it.isNotEmpty() }
        ?: PrefsHelper.userStudentId.takeIf { it.isNotEmpty() }
    // 学校名走 /project/info/triple 自动填，不再让用户手输——服务端本来就有
    val school = viewModel?.schoolName?.takeIf { it.isNotEmpty() } ?: PrefsHelper.schoolName

    BaseCard {
        Column(Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "趣智校园账号",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppColors.TextPrimary
                )
                if (!isLoggedIn) {
                    Button(onClick = onRequestLogin) {
                        Text("登录")
                    }
                }
            }
            Spacer(Modifier.height(if (isLoggedIn) 12.dp else 8.dp))
            if (!isLoggedIn) {
                InfoRow("账户", "未登录")
            } else {
            // 首次没有缓存时保留四行，避免先只显示账户、随后突然撑高卡片。
            if (viewModel?.accountInfoLoaded == false) {
                listOf("姓名", "账户", "学校", "学号").forEachIndexed { index, label ->
                    if (index > 0) Spacer(Modifier.height(10.dp))
                    InfoRow(label, "加载中...")
                }
            } else {
                // 服务端确实没有姓名/学号时不展示空行；已有缓存直接展示。
                if (name != null) {
                    InfoRow("姓名", name)
                    Spacer(Modifier.height(10.dp))
                }
                InfoRow("账户", phone)
                Spacer(Modifier.height(10.dp))
                InfoRow("学校", school)
                if (studentId != null) {
                    Spacer(Modifier.height(10.dp))
                    InfoRow("学号", studentId)
                }
            }
            viewModel?.accountInfoError?.let { message ->
                TextButton(onClick = { viewModel.loadAccountInfo() }) {
                    Text(message, fontSize = 12.sp, color = AppColors.Accent)
                }
            }

            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = AppColors.Border)
            CollapsibleHeader("账号管理", manageExpanded) { manageExpanded = !manageExpanded }
            if (manageExpanded) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    TextButton(onClick = { showChangePhone = true }) {
                        Text("更换手机号", fontSize = 13.sp, color = AppColors.Accent)
                    }
                    TextButton(onClick = { showChangePassword = true }) {
                        Text("修改密码", fontSize = 13.sp, color = AppColors.Accent)
                    }
                }
            }
            }
        }
    }

    if (showChangePhone) {
        ChangePhoneDialog(viewModel) { showChangePhone = false }
    }
    if (showChangePassword) {
        ChangePasswordDialog(viewModel) { showChangePassword = false }
    }
}

@Composable
private fun UjingAccountCard(
    phone: String,
    viewModel: MainViewModel?,
    laundryViewModel: LaundryViewModel?
) {
    var showUjingLogin by remember { mutableStateOf(false) }
    val ujingLoggedIn = laundryViewModel?.ujingLoggedIn == true
    val ujingMobile = laundryViewModel?.ujingMobile.orEmpty()
    val ujingDisplay = if (ujingLoggedIn && ujingMobile.length == 11) {
        "${ujingMobile.take(3)}****${ujingMobile.takeLast(4)}"
    } else if (ujingLoggedIn) {
        "已登录"
    } else {
        "未登录"
    }

    BaseCard {
        Column(Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "U净账号",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppColors.TextPrimary
                )
                Button(onClick = { showUjingLogin = true }) {
                    Text(if (ujingLoggedIn) "切换U净" else "登录U净")
                }
            }
            Spacer(Modifier.height(8.dp))
            InfoRow("账户", ujingDisplay)
        }
    }

    if (showUjingLogin) {
        UjingLoginDialog(
            initialPhone = ujingMobile.ifBlank { phone },
            onDismiss = { showUjingLogin = false },
            onLoginSuccess = {
                showUjingLogin = false
                laundryViewModel?.onUjingLoginSuccess { msg -> viewModel?.toastMessage = msg }
                viewModel?.toastMessage = "U净洗衣账号已登录"
            }
        )
    }
}

/**
 * 折叠区的标题行：一行字 + 右端箭头，整行可点。
 *
 * 「我的」页面的折叠区都走这一个，免得每处自己写一遍箭头方向，
 * 出现有的地方展开了箭头朝上、有的朝下。
 */
@Composable
internal fun CollapsibleHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onToggle() }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(title, fontSize = 13.sp, color = AppColors.Accent,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp), textAlign = TextAlign.Center)
        Icon(
            if (expanded) Lucide.ChevronUp else Lucide.ChevronDown,
            null, tint = AppColors.Accent, modifier = Modifier.size(18.dp).align(Alignment.CenterEnd)
        )
    }
}

@Composable
private fun LogCard(isLoggedIn: Boolean, onOpen: () -> Unit) {
    BaseCard {
        Row(Modifier.fillMaxWidth().padding(20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("运行日志", fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                    color = AppColors.TextPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (isLoggedIn) "查看/导出运行日志，便于排查问题" else "登录后可查看/导出运行日志",
                    color = AppColors.TextSecondary, fontSize = 12.sp
                )
            }
            Button(onClick = onOpen,
                enabled = isLoggedIn,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)) {
                Text("查看")
            }
        }
    }
}


/** 默认列出三个版本，其余历史按需展开。 */
private const val RECENT_RELEASE_COUNT = 3

// ── 应用信息 / 软件更新 ──
@Composable
private fun UpdateCard() {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // 用进程级缓存，避免每次切到「我的」都重新请求
    var latestRelease by remember { mutableStateOf(UserPageCache.latestRelease) }
    var releaseNotes by remember { mutableStateOf(UserReleaseNotesRepository.local(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var checking by remember { mutableStateOf(false) }
    var checkedOnce by remember { mutableStateOf(UserPageCache.latestReleaseFetched) }
    var expandedTag by remember { mutableStateOf<String?>(null) }
    // 更新日志默认只列最近几个版本，其余折叠（见 ③ 处）
    var showAllReleases by remember { mutableStateOf(false) }

    val currentVersion = ApkUpdater.currentVersion
    val latestTag = latestRelease?.tagName
    // 只有确实比当前新才提示更新——避免 tag 命名差异导致误报"有新版本"
    val hasUpdate = latestTag != null && ApkUpdater.isNewer(latestTag, currentVersion)
    val downloadState = ApkUpdater.state

    // 打开卡片即自动检测一次（已拉取过则跳过）；检查更新主逻辑只以 /releases/permalink/latest 为准
    fun doCheck(force: Boolean = false) {
        if (checking) return
        checking = true
        scope.launch {
            try {
                val notesTask = async { releaseNotes = UserReleaseNotesRepository.refresh(context.applicationContext, force) }
                val latest = GitLabApi.fetchLatestRelease()
                UserPageCache.latestRelease = latest
                UserPageCache.latestReleaseFetched = true
                latestRelease = latest
                checkedOnce = true
                notesTask.await()
            } finally { checking = false }
            // 不自动展开任何版本（由用户手动点击展开）
        }
    }
    LaunchedEffect(Unit) {
        if (!UserPageCache.latestReleaseFetched) doCheck()
        else releaseNotes = UserReleaseNotesRepository.refresh(context.applicationContext)
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) scope.launch {
                releaseNotes = UserReleaseNotesRepository.refresh(context.applicationContext)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BaseCard {
        Column(Modifier.padding(20.dp)) {
            // ① 应用信息 + 当前版本
            Text("应用信息", fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                color = AppColors.TextPrimary)
            Spacer(Modifier.height(4.dp))
            Text("当前版本 $currentVersion", color = AppColors.TextSecondary, fontSize = 13.sp)

            // ② 自动检测结果
            Spacer(Modifier.height(8.dp))
            val (statusText, statusColor) = when {
                checking -> "正在检测更新…" to AppColors.TextSecondary
                !checkedOnce -> "正在检测更新…" to AppColors.TextSecondary
                latestRelease == null -> "检查更新失败，请重试" to AppColors.Warning
                hasUpdate && latestRelease?.apkAsset == null -> "发现新版本 $latestTag，安装包暂未提供" to AppColors.Warning
                hasUpdate -> "发现新版本 $latestTag" to AppColors.Accent
                else -> "当前已是最新版本" to AppColors.Success
            }
            Text(statusText, color = statusColor, fontSize = 13.sp,
                fontWeight = FontWeight.Medium)

            // ③ 更新日志（点击版本号展开）
            val notes = latestRelease?.takeIf { entry ->
                entry.body.isNotBlank() && releaseNotes.none { it.version == entry.tagName }
            }?.let { listOf(UserReleaseNote(it.tagName, it.publishedAt, emptyList(), it.body)) + releaseNotes } ?: releaseNotes
            if (notes.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = AppColors.Border)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("更新日志", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        color = AppColors.TextPrimary)
                    if (notes.size > RECENT_RELEASE_COUNT) {
                        Text(
                            if (showAllReleases) "收起" else "展开全部",
                            modifier = Modifier.clip(RoundedCornerShape(8.dp))
                                .clickable(interactionSource = null, indication = null, role = Role.Button) {
                                    showAllReleases = !showAllReleases
                                }
                                .padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
                            color = AppColors.Accent, fontSize = 12.sp
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                // 默认只列最近几个版本。全部铺开会把卡片拉得很长，
                // 「检查更新」按钮被顶到屏幕外，想更新的人还得先划过一堆旧日志。
                val shown = if (showAllReleases) notes else notes.take(RECENT_RELEASE_COUNT)
                shown.forEach { r ->
                    ReleaseRow(
                        release = r,
                        isCurrent = r.version.removePrefix("v") == currentVersion.removePrefix("v"),
                        expanded = expandedTag == r.version,
                        onToggle = { expandedTag = if (expandedTag == r.version) null else r.version }
                    )
                }
            }

            // ④ 检查更新按钮
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = {
                    ApkUpdater.reset()
                    doCheck(force = true)
                },
                enabled = !checking,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
            ) { Text(if (checking) "检查中..." else "检查更新") }

            // ⑤ 下载区：放在「检查更新」下方，仍在本卡片内
            if (hasUpdate) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = AppColors.Border)
                Spacer(Modifier.height(12.dp))
                DownloadSection(
                    context = context,
                    release = latestRelease,
                    state = downloadState
                )
            }
        }
    }
}

/**
 * 下载更新的四种形态：可下载 / 下载中 / 已下载待安装 / 失败。
 *
 * 全部收在这张卡片里，不往外弹任何东西。
 */
@Composable
private fun DownloadSection(
    context: android.content.Context,
    release: GitLabRelease?,
    state: ApkDownloadState
) {
    var installError by remember { mutableStateOf<String?>(null) }

    val asset = release?.apkAsset
    val downloadUrl = asset?.downloadUrl

    val startDownload: () -> Unit = {
        installError = null
        if (downloadUrl != null) {
            ApkUpdater.start(
                context = context,
                url = downloadUrl,
                fileName = asset.name,
                expectedSize = asset.sizeBytes,
                expectedSha256 = asset.sha256
            )
        }
    }

    when (state) {
        is ApkDownloadState.Running -> {
            val pct = state.percent
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("正在下载更新包…", color = AppColors.TextSecondary, fontSize = 13.sp)
                Text(
                    if (state.total > 0) {
                        "${formatBytes(state.downloaded)} / ${formatBytes(state.total)}"
                    } else {
                        formatBytes(state.downloaded)
                    },
                    color = AppColors.Accent, fontSize = 13.sp, fontWeight = FontWeight.Medium
                )
            }
            Spacer(Modifier.height(8.dp))
            if (pct >= 0) {
                LinearProgressIndicator(
                    progress = { pct / 100f },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = AppColors.Accent,
                    trackColor = AppColors.Border
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = AppColors.Accent,
                    trackColor = AppColors.Border
                )
            }
            Spacer(Modifier.height(4.dp))
            TextButton(
                onClick = { ApkUpdater.cancel() },
                modifier = Modifier.fillMaxWidth()
            ) { Text("取消下载", color = AppColors.TextSecondary, fontSize = 13.sp) }
        }

        is ApkDownloadState.Done -> {
            Text("更新包已下载完成", color = AppColors.Success, fontSize = 13.sp,
                fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    installError = when (val r = ApkUpdater.installApk(context, state.file)) {
                        is ApkInstallResult.Error -> r.message
                        else -> null
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Success)
            ) { Text("立即安装") }
            Spacer(Modifier.height(6.dp))
            Text(
                "请在系统设置里允许「安装未知应用」",
                color = AppColors.TextSecondary, fontSize = 12.sp
            )
        }

        is ApkDownloadState.Failed -> {
            Surface(shape = RoundedCornerShape(10.dp),
                color = AppColors.Warning.copy(alpha = 0.12f)) {
                Text(com.aynuaio.www.utils.UserFeedback.message(state.message, "下载更新失败，请重试"), modifier = Modifier.padding(10.dp),
                    color = AppColors.Warning, fontSize = 12.sp)
            }
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = startDownload,
                enabled = downloadUrl != null,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
            ) { Text("重新下载") }
        }

        ApkDownloadState.Idle -> {
            Button(
                onClick = startDownload,
                enabled = downloadUrl != null,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Accent)
            ) { Text("下载更新") }
        }
    }

    installError?.let { msg ->
        Spacer(Modifier.height(8.dp))
        Surface(shape = RoundedCornerShape(10.dp),
            color = AppColors.Warning.copy(alpha = 0.12f)) {
            Text(com.aynuaio.www.utils.UserFeedback.message(msg, "安装失败，请重试"), modifier = Modifier.padding(10.dp),
                color = AppColors.Warning, fontSize = 12.sp)
        }
    }
}

/** 字节数转成人看的单位 */
private fun formatBytes(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
}

@Composable
private fun ReleaseRow(
    release: UserReleaseNote,
    isCurrent: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onToggle
                )
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(release.version, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                    color = AppColors.TextPrimary)
                if (isCurrent) {
                    Spacer(Modifier.width(6.dp))
                    Text("当前", fontSize = 10.sp, color = AppColors.Success,
                        modifier = Modifier.clip(RoundedCornerShape(4.dp))
                            .background(AppColors.Success.copy(alpha = 0.12f))
                            .padding(horizontal = 5.dp, vertical = 1.dp))
                }
            }
            Icon(
                if (expanded) Lucide.ChevronUp else Lucide.ChevronDown,
                contentDescription = if (expanded) "收起" else "展开",
                tint = AppColors.TextSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
        if (expanded) {
            ReleaseMarkdown(release.markdown)
            Text(
                release.date,
                fontSize = 11.sp, color = AppColors.TextSecondary.copy(alpha = 0.7f),
                modifier = Modifier.padding(bottom = 6.dp)
            )
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = InfoRowMinHeight),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = AppColors.TextSecondary)
        Text(value, fontWeight = FontWeight.Medium, color = AppColors.TextPrimary)
    }
}

// EditableInfoRow（带「修改」按钮的信息行）已移除：唯一的用处是「学校」，
// 而学校名现在由 /project/info/triple 自动填，不需要手改。
// 以后再加可编辑行时注意——**别用 TextButton**，它有 48dp 最小高度，
// 会把那一行顶得比别的行高一截，行距看着就散了。用 Text + clickable。


/** 信息行的最小高度。让「值 + 修改」那行和纯文字行一样高 */
private val InfoRowMinHeight = 26.dp

private fun accountDialogSessionError(account: ProjectAuthContext, viewModel: MainViewModel?): String? = when {
    viewModel?.kickedOut == true || !PrefsHelper.isLoggedIn -> "请重新登录"
    NetworkModule.session() != account -> "登录状态已变化，请重新打开"
    else -> null
}

/**
 * 更换手机号。
 *
 * 验证码发到新手机号。账号认证仍使用当前绑定的手机号。
 */
@Composable
private fun ChangePhoneDialog(viewModel: MainViewModel?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val account = remember { NetworkModule.session() }
    var newPhone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var issuedPhone by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var countdown by remember { mutableStateOf(0) }
    var countdownPhone by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val currentPhone = account.telephone

    LaunchedEffect(countdownPhone) {
        if (countdownPhone != null) {
            while (countdown > 0) { delay(1000); countdown-- }
            countdownPhone = null
        }
    }

    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        title = { Text("更换手机号", fontWeight = FontWeight.Bold) },
        text = {
            Column {
                // ⚠️ 验证码发到**新**手机号（typeId=5），不是当前绑定的那个——
                // 抓包实测：`telephone=新号&typeId=5`，旧号只作为认证参数 `telPhone` 出现。
                // 发到旧号用户根本收不到，会一直提示验证码错误。
                Text(
                    "当前手机号：${currentPhone}",
                    color = AppColors.TextSecondary, fontSize = 12.sp
                )
                Spacer(Modifier.height(12.dp))
                StableOutlinedTextField(
                    value = newPhone,
                    onValueChange = {
                        val updated = it.trim()
                        if (updated != newPhone) {
                            newPhone = updated
                            code = ""
                            issuedPhone = null
                            error = null
                        }
                    },
                    label = { Text("新手机号") }, enabled = !submitting,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                VerificationCodeRow(spacing = 10.dp, field = { fieldModifier ->
                    StableOutlinedTextField(
                        value = code, onValueChange = { code = it.trim() },
                        label = { Text("验证码") }, enabled = !submitting,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(12.dp),
                        modifier = fieldModifier
                    )
                }, send = { buttonModifier ->
                    Button(
                        onClick = {
                            val sessionError = accountDialogSessionError(account, viewModel)
                            if (sessionError != null) {
                                error = sessionError
                                return@Button
                            }
                            val destination = newPhone
                            sending = true; error = null
                            code = ""
                            issuedPhone = null
                            scope.launch {
                                try {
                                    val result = AuthRepository.sendSmsCode(destination, typeId = 5)
                                    ensureActive()
                                    val updatedSessionError = accountDialogSessionError(account, viewModel)
                                    if (updatedSessionError != null) {
                                        error = updatedSessionError
                                    } else if (result.isSuccess) {
                                        countdown = 60
                                        countdownPhone = destination
                                        if (destination == newPhone) issuedPhone = destination
                                    } else if (destination == newPhone) {
                                        error = UserFeedback.smsSendMessage(result.exceptionOrNull()?.message)
                                    }
                                } finally {
                                    sending = false
                                }
                            }
                        },
                        enabled = !submitting && !sending && countdown == 0 && newPhone.length == 11,
                        shape = RoundedCornerShape(12.dp),
                        modifier = buttonModifier.width(86.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        Text(if (countdown > 0) "${countdown}s" else "发送",
                            modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                            fontSize = 13.sp, maxLines = 1)
                    }
                })
                error?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(com.aynuaio.www.utils.UserFeedback.message(it), color = AppColors.Danger, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val sessionError = accountDialogSessionError(account, viewModel)
                    if (sessionError != null) {
                        error = sessionError
                        return@TextButton
                    }
                    val destination = newPhone
                    val verificationCode = code
                    submitting = true; error = null
                    scope.launch {
                        try {
                            val r = NetworkModule.apiService.updatePhoneSafe(
                                destination, verificationCode, account.fields()
                            )
                            val updatedSessionError = accountDialogSessionError(account, viewModel)
                            if (updatedSessionError != null) {
                                error = updatedSessionError
                            } else if (r.success) {
                                PrefsHelper.clearSavedPasswordLogin(currentPhone)
                                // 认证参数里的 telephone 也得跟着换，否则后续请求还在用旧号
                                PrefsHelper.telephone = destination
                                NetworkModule.restoreFromPrefs()
                                // 界面读的是 ViewModel 的 phone，不写它就还显示旧号，
                                // 得等下次重新登录才更新
                                viewModel?.phone = destination
                                viewModel?.toastMessage = "手机号已更换"
                                onDismiss()
                            } else {
                                error = r.displayMessage ?: "更换失败"
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = accountDialogSessionError(account, viewModel)
                                ?: UserFeedback.message(e.message, "更换手机号失败，请重试")
                        } finally {
                            submitting = false
                        }
                    }
                },
                enabled = !submitting && newPhone.length == 11 &&
                    issuedPhone == newPhone && code.isNotEmpty()
            ) { Text(if (submitting) "提交中…" else "确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting) { Text("取消") }
        }
    )
}

/**
 * 修改密码。两条路：
 *
 * - **知道当前密码**：`/user/password/update`，要 `oldPassword`。
 * - **不知道 / 从没设过**：`/user/password/forget`，只用手机验证码，不要旧密码。
 *   手机验证码登录注册的账号（我们 App 的默认注册方式）根本没有密码可填，
 *   只能走这条——否则「修改密码」对他们就是个死按钮。
 *
 * 两个密码都用和登录同一套加密（MD5 取后 10 位大写），抓包实测官方就这么传。
 */
@Composable
private fun ChangePasswordDialog(viewModel: MainViewModel?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val account = remember { NetworkModule.session() }
    val currentPhone = account.telephone
    val passwordMask = remember { PasswordVisualTransformation() }
    // false = 知道当前密码，true = 走短信验证码
    var smsMode by remember { mutableStateOf(false) }
    var oldPwd by remember { mutableStateOf("") }
    var newPwd by remember { mutableStateOf("") }
    var confirmPwd by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var issuedPhone by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var countdown by remember { mutableStateOf(0) }
    var submitting by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    PasswordChangeDialogFrame(
        onDismissRequest = { if (!submitting) onDismiss() },
        title = { Text("修改密码", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (smsMode) {
                    Text("当前手机号：$currentPhone", color = AppColors.TextSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(12.dp))
                }
                // 切换时保留同一个焦点节点，手机号本身不参与焦点和键盘交互。
                VerificationCodeRow(
                    spacing = 10.dp,
                    field = { fieldModifier ->
                        StableOutlinedTextField(
                            value = if (smsMode) code else oldPwd,
                            onValueChange = { if (smsMode) code = it.trim() else oldPwd = it },
                            label = { Text(if (smsMode) "验证码" else "当前密码") },
                            enabled = !submitting,
                            visualTransformation = if (smsMode) VisualTransformation.None else passwordMask,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = if (smsMode) KeyboardType.Number else KeyboardType.Password
                            ),
                            modifier = fieldModifier
                        )
                    },
                    send = { buttonModifier ->
                        if (smsMode) {
                            Button(
                                onClick = {
                                    val sessionError = accountDialogSessionError(account, viewModel)
                                    if (sessionError != null) {
                                        error = sessionError
                                        return@Button
                                    }
                                    sending = true
                                    error = null
                                    code = ""
                                    issuedPhone = null
                                    scope.launch {
                                        try {
                                            val result = AuthRepository.sendSmsCode(currentPhone, typeId = 2)
                                            ensureActive()
                                            val updatedSessionError = accountDialogSessionError(account, viewModel)
                                            if (updatedSessionError != null) {
                                                if (smsMode) error = updatedSessionError
                                            } else if (result.isSuccess) {
                                                issuedPhone = currentPhone
                                                countdown = 60
                                                while (countdown > 0) { delay(1000); countdown-- }
                                            } else if (smsMode) {
                                                error = UserFeedback.smsSendMessage(result.exceptionOrNull()?.message)
                                            }
                                        } finally {
                                            sending = false
                                        }
                                    }
                                },
                                enabled = !submitting && !sending && countdown == 0 && currentPhone.length == 11,
                                shape = RoundedCornerShape(12.dp),
                                modifier = buttonModifier.width(86.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp)
                            ) {
                                Text(
                                    if (countdown > 0) "${countdown}s" else "发送",
                                    modifier = Modifier.fillMaxWidth(),
                                    textAlign = TextAlign.Center,
                                    fontSize = 13.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                )

                Spacer(Modifier.height(10.dp))
                StableOutlinedTextField(
                    value = newPwd, onValueChange = { newPwd = it },
                    label = { Text("新密码") }, enabled = !submitting,
                    visualTransformation = passwordMask,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(10.dp))
                StableOutlinedTextField(
                    value = confirmPwd, onValueChange = { confirmPwd = it },
                    label = { Text("确认新密码") }, enabled = !submitting,
                    visualTransformation = passwordMask,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(10.dp))
                Text(
                    if (smsMode) "直接修改密码" else "短信验证修改密码",
                    fontSize = 12.sp, color = AppColors.Accent,
                    modifier = Modifier
                        .clickable(
                            interactionSource = null,
                            indication = null,
                            enabled = !submitting,
                            role = Role.Button
                        ) {
                            smsMode = !smsMode
                            error = null
                        }
                        .padding(vertical = 2.dp, horizontal = 3.dp)
                )

                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(com.aynuaio.www.utils.UserFeedback.message(it), color = AppColors.Danger, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val sessionError = accountDialogSessionError(account, viewModel)
                    if (sessionError != null) {
                        error = sessionError
                        return@TextButton
                    }
                    // 只在本地校验「两次输入一致」；密码规则交给服务端，免得自己定的规则
                    // 和服务端不一致，把合法密码拦下来
                    if (newPwd != confirmPwd) { error = "两次输入的新密码不一致"; return@TextButton }
                    submitting = true; error = null
                    scope.launch {
                        try {
                            val r = if (smsMode) {
                                NetworkModule.apiService.forgetPasswordSafe(
                                    MD5Utils.encryptPassword(newPwd), code,
                                    account.fields()
                                )
                            } else {
                                NetworkModule.apiService.updatePasswordSafe(
                                    MD5Utils.encryptPassword(oldPwd),
                                    MD5Utils.encryptPassword(newPwd),
                                    account.fields()
                                )
                            }
                            val updatedSessionError = accountDialogSessionError(account, viewModel)
                            if (updatedSessionError != null) {
                                error = updatedSessionError
                            } else if (r.success) {
                                PrefsHelper.clearSavedPasswordLogin(currentPhone)
                                viewModel?.toastMessage = "密码已修改"
                                onDismiss()
                            } else {
                                error = r.displayMessage ?: "修改失败"
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = accountDialogSessionError(account, viewModel)
                                ?: UserFeedback.message(e.message, "修改密码失败，请重试")
                        } finally {
                            submitting = false
                        }
                    }
                },
                enabled = !submitting && newPwd.isNotEmpty() && confirmPwd.isNotEmpty() &&
                    (if (smsMode) issuedPhone == currentPhone && code.isNotEmpty()
                    else oldPwd.isNotEmpty())
            ) { Text(if (submitting) "提交中…" else "确定") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting) { Text("取消") }
        }
    )
}
