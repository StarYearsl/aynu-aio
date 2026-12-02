package com.aynuaio.www

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aynuaio.www.api.NetworkModule
import com.aynuaio.www.data.UjingRepository
import com.aynuaio.www.ui.FloatingPillNavBar
import com.aynuaio.www.ui.LaundryScreen
import com.aynuaio.www.ui.LaundryViewModel
import com.aynuaio.www.ui.LinYuToast
import com.aynuaio.www.ui.LocalToastPageTitleCenter
import com.aynuaio.www.ui.LoginScreen
import com.aynuaio.www.ui.LoginStep
import com.aynuaio.www.ui.MainViewModel
import com.aynuaio.www.ui.ScreenCenteredAlertDialog
import com.aynuaio.www.ui.UserScreen
import com.aynuaio.www.ui.WalletScreen
import com.aynuaio.www.ui.theme.CircularRevealThemeHost
import com.aynuaio.www.ui.theme.PageAccent
import com.aynuaio.www.ui.theme.PageAccentTheme
import com.aynuaio.www.ui.theme.ThemeMode
import com.aynuaio.www.ui.theme.resolvePageAccent
import com.aynuaio.www.utils.AppLogger
import com.aynuaio.www.utils.PrefsHelper

/** 一次「从外部跳进来」的请求：落到哪个 tab（0 洗衣 / 1 洗澡 / 2 我的） */
data class NavRequest(val tab: Int)

class MainActivity : ComponentActivity() {
    companion object {
        /** 从外部跳进来时要打开哪个底部 tab（0 洗衣 / 1 洗澡 / 2 我的） */
        const val EXTRA_TAB = "linyu_tab"
    }

    private val navRequest = mutableStateOf<NavRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null) navRequest.value = intent.toNavRequest()
        AppLogger.init(this)
        PrefsHelper.init(this)

        val initialThemeMode = try {
            ThemeMode.valueOf(PrefsHelper.themeMode)
        } catch (_: Exception) {
            ThemeMode.LIGHT
        }
        updateStatusBarColor(initialThemeMode)

        val hasToken = PrefsHelper.isLoggedIn
        if (hasToken) NetworkModule.restoreFromPrefs()
        val initialUjingDone = UjingRepository.hasValidSession() || PrefsHelper.ujingOnboardingSkipped

        setContent {
            val themeModeState = remember {
                mutableStateOf(
                    try { ThemeMode.valueOf(PrefsHelper.themeMode) }
                    catch (_: Exception) { ThemeMode.LIGHT }
                )
            }

            var hasQzxyLogin by rememberSaveable { mutableStateOf(hasToken) }
            var ujingOnboardingDone by rememberSaveable { mutableStateOf(initialUjingDone) }
            val isReadyForMain = hasQzxyLogin && ujingOnboardingDone

            val initialTab = (navRequest.value?.tab ?: 0).coerceIn(0, 2)
            var currentTab by rememberSaveable { mutableStateOf(initialTab) }
            // 记录上一次停留的功能页（0 洗衣 / 1 洗澡），供「我的」页跟随主题色使用
            var lastServiceTab by rememberSaveable {
                mutableStateOf(if (initialTab == 1) 1 else 0)
            }
            var showKickedDialog by remember { mutableStateOf(false) }
            var showLogoutConfirm by remember { mutableStateOf(false) }
            var userSettingsVisible by rememberSaveable { mutableStateOf(false) }
            var editingCards by rememberSaveable { mutableStateOf(false) }
            val tabTitleCenters = remember { mutableStateMapOf<Int, Float>() }
            val mainViewModel: MainViewModel = viewModel()
            val laundryViewModel: LaundryViewModel = viewModel()

            fun selectTab(tab: Int) {
                val target = tab.coerceIn(0, 2)
                if (target == 0 || target == 1) lastServiceTab = target
                currentTab = target
            }

            LaunchedEffect(navRequest.value, isReadyForMain) {
                val nav = navRequest.value ?: return@LaunchedEffect
                if (!isReadyForMain) return@LaunchedEffect
                selectTab(nav.tab)
                navRequest.value = null
            }

            val pageAccent = resolvePageAccent(currentTab, lastServiceTab)

            CircularRevealThemeHost(
                themeModeState = themeModeState,
                onThemeChanged = { mode ->
                    PrefsHelper.themeMode = mode.name
                },
                onThemePreview = { mode ->
                    updateStatusBarColor(mode)
                },
                pageAccent = pageAccent
            ) {
                LaunchedEffect(mainViewModel.kickedOut, hasQzxyLogin) {
                    if (mainViewModel.kickedOut && !showKickedDialog && hasQzxyLogin) {
                        showKickedDialog = true
                    }
                }

                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner, isReadyForMain) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_RESUME -> {
                                if (isReadyForMain) mainViewModel.startKickWatch()
                            }
                            Lifecycle.Event.ON_PAUSE -> mainViewModel.stopKickWatch()
                            else -> {}
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    if (isReadyForMain &&
                        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    ) {
                        mainViewModel.startKickWatch()
                    }
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                        mainViewModel.stopKickWatch()
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    if (!isReadyForMain) {
                        LoginScreen(
                            initialStep = if (hasQzxyLogin) LoginStep.UJING else LoginStep.QZXY,
                            initialUjingPhone = PrefsHelper.telephone,
                            onQzxyLoginSuccess = { phone ->
                                mainViewModel.beginSession()
                                mainViewModel.phone = phone
                                hasQzxyLogin = true
                            },
                            onAllDone = {
                                ujingOnboardingDone = true
                                laundryViewModel.syncFromStorage()
                                selectTab(0)
                            }
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxSize()) {
                            val activeTab = currentTab.coerceIn(0, 2)
                            KeepAliveTabHost(
                                currentTab = activeTab,
                                lastServiceTab = lastServiceTab,
                                tabTitleCenters = tabTitleCenters
                            ) { tab ->
                                when (tab) {
                                    0 -> LaundryScreen(
                                        viewModel = laundryViewModel,
                                        isActive = (activeTab == 0),
                                        onToast = { mainViewModel.toastMessage = it }
                                    )
                                    1 -> WalletScreen(viewModel = mainViewModel)
                                    else -> UserScreen(
                                        phone = mainViewModel.phone,
                                        viewModel = mainViewModel,
                                        laundryViewModel = laundryViewModel,
                                        onLogout = { showLogoutConfirm = true },
                                        onSettingsVisibilityChanged = { userSettingsVisible = it },
                                        editMode = editingCards,
                                        onEditModeChange = { editingCards = it },
                                        isActive = (activeTab == 2)
                                    )
                                }
                            }
                            if (!(activeTab == 2 && userSettingsVisible)) {
                                FloatingPillNavBar(
                                    currentTab = activeTab,
                                    onTabSelected = { selectTab(it) },
                                    modifier = Modifier.align(Alignment.BottomCenter)
                                )
                            }
                        }
                    }

                    LinYuToast(
                        message = mainViewModel.toastMessage,
                        titleCenterY = {
                            if (isReadyForMain) tabTitleCenters[currentTab.coerceIn(0, 2)] else null
                        },
                        onDismiss = { mainViewModel.toastMessage = null }
                    )

                    if (showKickedDialog) {
                        ScreenCenteredAlertDialog(
                            onDismissRequest = {},
                            title = {
                                Text(
                                    "登录已失效",
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            },
                            text = {
                                Text(
                                    "账户已在别处登录，请重新登陆。",
                                    modifier = Modifier.fillMaxWidth(),
                                    textAlign = TextAlign.Center,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        showKickedDialog = false
                                        // 趣智校园被挤号仅清理趣智会话，保留独立的 U 净洗衣登录态
                                        mainViewModel.logout(clearUjing = false)
                                        editingCards = false
                                        userSettingsVisible = false
                                        hasQzxyLogin = false
                                        ujingOnboardingDone = UjingRepository.hasValidSession() || PrefsHelper.ujingOnboardingSkipped
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("确定") }
                            }
                        )
                    }

                    if (showLogoutConfirm) {
                        ScreenCenteredAlertDialog(
                            onDismissRequest = { showLogoutConfirm = false },
                            title = { Text("确认退出") },
                            text = { Text("确定退出登录？（常用洗衣机列表将被保留）") },
                            confirmButton = {
                                TextButton(onClick = {
                                    showLogoutConfirm = false
                                    mainViewModel.logout()
                                    laundryViewModel.onAppLogout()
                                    editingCards = false
                                    hasQzxyLogin = false
                                    ujingOnboardingDone = false
                                    userSettingsVisible = false
                                }) {
                                    Text("退出", color = MaterialTheme.colorScheme.error)
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { showLogoutConfirm = false }) { Text("取消") }
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.toNavRequest()?.let { navRequest.value = it }
    }

    private fun Intent?.toNavRequest(): NavRequest? {
        if (this == null) return null
        val tab = getIntExtra(EXTRA_TAB, -1)
        if (tab < 0) return null
        return NavRequest(tab = tab.coerceIn(0, 2))
    }

    private fun updateStatusBarColor(themeMode: ThemeMode) {
        val isDarkMode = themeMode == ThemeMode.DARK
        val barStyle = if (isDarkMode) {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        } else {
            SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        }
        enableEdgeToEdge(
            statusBarStyle = barStyle,
            navigationBarStyle = barStyle
        )
    }
}

/**
 * 懒挂载 + 常驻保活的三页容器：
 * - 首次访问某个 Tab 才挂载，之后常驻内存，切换时不销毁重建、不重跑 LaunchedEffect；
 * - 切换动画纯 GPU `graphicsLayer` 驱动，动画全程不触发子页面重组；
 * - 每个页面绑定独立静态 [PageAccentTheme]，消除绿/蓝主题切换引起的全树每帧重组。
 */
@Composable
private fun KeepAliveTabHost(
    currentTab: Int,
    lastServiceTab: Int,
    tabTitleCenters: MutableMap<Int, Float>,
    content: @Composable (Int) -> Unit
) {
    val mountedTabs = remember { mutableStateMapOf<Int, Boolean>() }

    var settledTab by remember { mutableIntStateOf(currentTab) }
    var leavingTab by remember { mutableIntStateOf(-1) }
    val progress = remember { Animatable(1f) }

    LaunchedEffect(currentTab) {
        if (mountedTabs[currentTab] != true) {
            mountedTabs[currentTab] = true
        }
        if (currentTab != settledTab) {
            leavingTab = settledTab
            settledTab = currentTab
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.84f, stiffness = 500f)
            )
            leavingTab = -1
        }
    }

    val forward = if (leavingTab >= 0) settledTab > leavingTab else true

    Box(modifier = Modifier.fillMaxSize()) {
        for (tab in 0..2) {
            if (tab != currentTab && mountedTabs[tab] != true) continue
            key(tab) {
                val isEntering = tab == settledTab
                val isLeaving = tab == leavingTab && leavingTab != settledTab
                val visible = isEntering || isLeaving
                val pageAccent = when (tab) {
                    0 -> PageAccent.GREEN
                    1 -> PageAccent.BLUE
                    else -> if (lastServiceTab == 1) PageAccent.BLUE else PageAccent.GREEN
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .layout { measurable, constraints ->
                            if (!visible) {
                                layout(0, 0) {}
                            } else {
                                val placeable = measurable.measure(constraints)
                                layout(placeable.width, placeable.height) {
                                    placeable.place(0, 0)
                                }
                            }
                        }
                        .graphicsLayer {
                            val p = progress.value
                            if (isEntering) {
                                translationX = (if (forward) 1f else -1f) * (1f - p) * size.width * 0.16f
                                alpha = p.coerceIn(0f, 1f)
                            } else if (isLeaving) {
                                translationX = (if (forward) -1f else 1f) * p * size.width * 0.16f
                                alpha = (1f - p).coerceIn(0f, 1f)
                            }
                        }
                ) {
                    PageAccentTheme(pageAccent = pageAccent) {
                        CompositionLocalProvider(
                            LocalToastPageTitleCenter provides { center ->
                                tabTitleCenters[tab] = center
                            }
                        ) {
                            content(tab)
                        }
                    }
                }
            }
        }
    }
}
