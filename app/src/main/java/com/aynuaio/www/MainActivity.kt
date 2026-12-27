package com.aynuaio.www

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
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
import com.aynuaio.www.ui.FloatingPillNavBar
import com.aynuaio.www.ui.OtherScreen
import com.aynuaio.www.ui.LaundryScreen
import com.aynuaio.www.ui.LaundryViewModel
import com.aynuaio.www.ui.LinYuToast
import com.aynuaio.www.ui.LocalToastPageTitleCenter
import com.aynuaio.www.ui.MainViewModel
import com.aynuaio.www.ui.QzxyLoginDialog
import com.aynuaio.www.ui.ScreenCenteredAlertDialog
import com.aynuaio.www.ui.SensitiveScreenPolicy
import com.aynuaio.www.ui.UserScreen
import com.aynuaio.www.ui.WalletScreen
import com.aynuaio.www.ui.theme.CircularRevealThemeHost
import com.aynuaio.www.ui.theme.PageAccent
import com.aynuaio.www.ui.theme.PageAccentTheme
import com.aynuaio.www.ui.theme.ThemeMode
import com.aynuaio.www.ui.theme.isSystemDarkMode
import com.aynuaio.www.ui.theme.parseThemePreference
import com.aynuaio.www.ui.theme.resolve
import com.aynuaio.www.ui.theme.resolvePageAccent
import com.aynuaio.www.utils.AppLogger
import com.aynuaio.www.utils.PrefsHelper

/** 一次「从外部跳进来」的请求：落到哪个 tab（0 洗衣 / 1 洗澡 / 3 其他 / 2 我的） */
data class NavRequest(val tab: Int)

class MainActivity : ComponentActivity() {
    companion object {
        /** 从外部跳进来时要打开哪个底部 tab（0 洗衣 / 1 洗澡 / 3 其他 / 2 我的） */
        const val EXTRA_TAB = "linyu_tab"
    }

    private val navRequest = mutableStateOf<NavRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null) navRequest.value = intent.toNavRequest()
        AppLogger.init(this)
        PrefsHelper.init(this)

        val initialPreference = parseThemePreference(PrefsHelper.themeMode)
        updateStatusBarColor(initialPreference.resolve(isSystemDarkMode()))

        val hasToken = PrefsHelper.isLoggedIn
        if (hasToken) NetworkModule.restoreFromPrefs()

        setContent {
            val themePreferenceState = remember {
                mutableStateOf(parseThemePreference(PrefsHelper.themeMode))
            }
            val isSystemDark = isSystemInDarkTheme()

            var hasQzxyLogin by rememberSaveable { mutableStateOf(hasToken) }
            var showQzxyLoginDialog by remember { mutableStateOf(false) }

            val initialTab = (navRequest.value?.tab ?: 0).coerceIn(0, 3)
            var currentTab by rememberSaveable { mutableStateOf(initialTab) }
            var visibleTabs by remember { mutableStateOf(setOf(initialTab)) }
            // 记录上一次停留的功能页（0 洗衣 / 1 洗澡 / 3 其他），供「我的」页跟随主题色使用
            var lastServiceTab by rememberSaveable {
                mutableStateOf(if (initialTab == 2) 0 else initialTab)
            }
            var showKickedDialog by remember { mutableStateOf(false) }
            var showLogoutConfirm by remember { mutableStateOf(false) }
            var userSettingsVisible by rememberSaveable { mutableStateOf(false) }
            var editingCards by rememberSaveable { mutableStateOf(false) }
            val tabTitleCenters = remember { mutableStateMapOf<Int, Float>() }
            val mainViewModel: MainViewModel = viewModel()
            val laundryViewModel: LaundryViewModel = viewModel()

            val electricity = mainViewModel.electricity

            fun selectTab(tab: Int) {
                val target = tab.coerceIn(0, 3)
                if (target != 2) lastServiceTab = target
                currentTab = target
            }

            LaunchedEffect(navRequest.value) {
                val nav = navRequest.value ?: return@LaunchedEffect
                selectTab(nav.tab)
                navRequest.value = null
            }

            val pageAccent = resolvePageAccent(currentTab, lastServiceTab)

            // 使用码（洗澡页）与取件码/取件登录（其他页）界面禁止截屏与最近任务预览；
            // 离场标签在过渡动画结束前仍可见，期间继续保留 FLAG_SECURE。
            val secureScreen = SensitiveScreenPolicy.shouldProtect(visibleTabs, currentTab)
            DisposableEffect(secureScreen) {
                if (secureScreen) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                onDispose {
                    if (secureScreen) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            CircularRevealThemeHost(
                themePreferenceState = themePreferenceState,
                isSystemDark = isSystemDark,
                onPreferenceChanged = { pref ->
                    PrefsHelper.themeMode = pref.name
                },
                onEffectiveModeChanged = { mode ->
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
                DisposableEffect(lifecycleOwner, hasQzxyLogin) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_RESUME -> {
                                if (hasQzxyLogin) mainViewModel.startKickWatch()
                            }
                            Lifecycle.Event.ON_PAUSE -> mainViewModel.stopKickWatch()
                            else -> {}
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    if (hasQzxyLogin &&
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
                    Box(modifier = Modifier.fillMaxSize()) {
                        val activeTab = currentTab.coerceIn(0, 3)
                        KeepAliveTabHost(
                            currentTab = activeTab,
                            lastServiceTab = lastServiceTab,
                            tabTitleCenters = tabTitleCenters,
                            onVisibleTabsChanged = { tabs -> if (visibleTabs != tabs) visibleTabs = tabs }
                        ) { tab ->
                            when (tab) {
                                0 -> LaundryScreen(
                                    viewModel = laundryViewModel,
                                    isActive = (activeTab == 0),
                                    onToast = { mainViewModel.toastMessage = it }
                                )
                                1 -> WalletScreen(
                                    viewModel = mainViewModel,
                                    isLoggedIn = hasQzxyLogin,
                                    onRequestLogin = { showQzxyLoginDialog = true }
                                )
                                3 -> OtherScreen(
                                    electricity = electricity,
                                    pickup = mainViewModel.pickupIdentity(applicationContext),
                                    active = (activeTab == 3)
                                )
                                else -> UserScreen(
                                    phone = mainViewModel.phone,
                                    isLoggedIn = hasQzxyLogin,
                                    onRequestLogin = { showQzxyLoginDialog = true },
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

                    LinYuToast(
                        message = mainViewModel.toastMessage,
                        titleCenterY = {
                            tabTitleCenters[currentTab.coerceIn(0, 3)]
                        },
                        onDismiss = { mainViewModel.toastMessage = null }
                    )

                    if (showQzxyLoginDialog) {
                        QzxyLoginDialog(
                            onDismiss = { showQzxyLoginDialog = false },
                            onLoginSuccess = { loggedPhone ->
                                mainViewModel.beginSession()
                                mainViewModel.phone = loggedPhone
                                hasQzxyLogin = true
                                showQzxyLoginDialog = false
                                mainViewModel.toastMessage = "趣智校园账号已登录"
                            }
                        )
                    }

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
                            text = { Text("确定退出登录？将清除记住的密码与取件平台登录状态（常用洗衣机列表将被保留）") },
                            confirmButton = {
                                TextButton(onClick = {
                                    showLogoutConfirm = false
                                    if (mainViewModel.logout(context = this@MainActivity)) {
                                        laundryViewModel.onAppLogout()
                                        editingCards = false
                                        hasQzxyLogin = false
                                        userSettingsVisible = false
                                    }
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
        return NavRequest(tab = tab.coerceIn(0, 3))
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
 * 懒挂载 + 常驻保活的页面容器：
 * - 首次访问某个 Tab 才挂载，之后常驻内存，切换时不销毁重建、不重跑 LaunchedEffect；
 * - 切换动画纯 GPU `graphicsLayer` 驱动，动画全程不触发子页面重组；
 * - 每个页面绑定独立静态 [PageAccentTheme]，消除主题切换引起的全树每帧重组。
 */
@Composable
private fun KeepAliveTabHost(
    currentTab: Int,
    lastServiceTab: Int,
    tabTitleCenters: MutableMap<Int, Float>,
    onVisibleTabsChanged: (Set<Int>) -> Unit,
    content: @Composable (Int) -> Unit
) {
    val mountedTabs = remember { mutableStateMapOf<Int, Boolean>() }

    var settledTab by remember { mutableIntStateOf(currentTab) }
    var leavingTab by remember { mutableIntStateOf(-1) }
    val progress = remember { Animatable(1f) }

    val visibleTabs = remember(settledTab, leavingTab) {
        buildSet {
            add(settledTab)
            if (leavingTab >= 0) add(leavingTab)
        }
    }
    LaunchedEffect(visibleTabs) { onVisibleTabsChanged(visibleTabs) }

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

    val forward = if (leavingTab >= 0) tabPosition(settledTab) > tabPosition(leavingTab) else true

    Box(modifier = Modifier.fillMaxSize()) {
        for (tab in 0..3) {
            if (tab != currentTab && mountedTabs[tab] != true) continue
            key(tab) {
                val isEntering = tab == settledTab
                val isLeaving = tab == leavingTab && leavingTab != settledTab
                val visible = isEntering || isLeaving
                val pageAccent = resolvePageAccent(tab, lastServiceTab)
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

private fun tabPosition(id: Int) = when (id) {
    3 -> 2
    2 -> 3
    else -> id
}
