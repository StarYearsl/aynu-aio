package com.aynuaio.www

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aynuaio.www.api.NetworkModule
import com.aynuaio.www.data.InstalledPlugins
import com.aynuaio.www.data.UjingRepository
import com.aynuaio.www.ui.FloatingPillNavBar
import com.aynuaio.www.ui.LaundryScreen
import com.aynuaio.www.ui.LaundryViewModel
import com.aynuaio.www.ui.LinYuToast
import com.aynuaio.www.ui.LocalToastPageTitleCenter
import com.aynuaio.www.ui.LoginScreen
import com.aynuaio.www.ui.LoginStep
import com.aynuaio.www.ui.MainViewModel
import com.aynuaio.www.ui.PluginManagementScreen
import com.aynuaio.www.ui.ScreenCenteredAlertDialog
import com.aynuaio.www.ui.UserScreen
import com.aynuaio.www.ui.WalletScreen
import com.aynuaio.www.ui.theme.CircularRevealThemeHost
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
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        PrefsHelper.init(this)
        AppLogger.init(this)
        AppLogger.installCrashHandler(this)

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
            var showPluginMarket by rememberSaveable { mutableStateOf(false) }
            val tabTitleCenters = remember { mutableStateMapOf<Int, Float>() }
            val pluginTitleCenter = remember { mutableStateOf<Float?>(null) }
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
                showPluginMarket = false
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
                        Box(
                            modifier = if (showPluginMarket) {
                                Modifier.fillMaxSize().clearAndSetSemantics {}
                            } else Modifier.fillMaxSize()
                        ) {
                            AnimatedContent(
                                targetState = currentTab.coerceIn(0, 2),
                                transitionSpec = {
                                    val forward = targetState > initialState
                                    val springSpec = spring<IntOffset>(dampingRatio = 0.78f, stiffness = 420f)
                                    val fadeSpec = spring<Float>(stiffness = 420f)
                                    (slideInHorizontally(
                                        animationSpec = springSpec,
                                        initialOffsetX = { fullWidth -> if (forward) fullWidth else -fullWidth }
                                    ) + fadeIn(animationSpec = fadeSpec))
                                        .togetherWith(
                                            slideOutHorizontally(
                                                animationSpec = springSpec,
                                                targetOffsetX = { fullWidth -> if (forward) -fullWidth else fullWidth }
                                            ) + fadeOut(animationSpec = fadeSpec)
                                        )
                                },
                                label = "PageSpringTransition"
                            ) { tab ->
                                CompositionLocalProvider(LocalToastPageTitleCenter provides { center ->
                                    tabTitleCenters[tab] = center
                                }) {
                                    when (tab) {
                                        0 -> LaundryScreen(
                                            viewModel = laundryViewModel,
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
                                            onOpenPluginMarket = { showPluginMarket = true }
                                        )
                                    }
                                }
                            }
                            if (!userSettingsVisible) {
                                FloatingPillNavBar(
                                    currentTab = currentTab.coerceIn(0, 2),
                                    onTabSelected = { selectTab(it) },
                                    modifier = Modifier.align(Alignment.BottomCenter)
                                )
                            }
                        }
                    }

                    if (isReadyForMain && showPluginMarket) {
                        val pluginRevision by InstalledPlugins.changes.collectAsState()
                        val installedPlugins = remember(pluginRevision) { InstalledPlugins.all }
                        Box(Modifier.matchParentSize().pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) awaitPointerEvent()
                            }
                        }) {
                            CompositionLocalProvider(LocalToastPageTitleCenter provides { center ->
                                pluginTitleCenter.value = center
                            }) {
                                PluginManagementScreen(
                                    installed = mainViewModel.orderedPlugins(installedPlugins),
                                    onMove = mainViewModel::moveInstalledPlugin,
                                    onInstall = { mainViewModel.installPlugin(it) },
                                    onUninstall = { id -> mainViewModel.uninstallPlugin(id) },
                                    onMessage = { mainViewModel.toastMessage = it },
                                    onDismiss = { showPluginMarket = false }
                                )
                            }
                        }
                    }

                    LinYuToast(
                        message = mainViewModel.toastMessage,
                        titleCenterY = {
                            when {
                                showPluginMarket -> pluginTitleCenter.value
                                isReadyForMain -> tabTitleCenters[currentTab.coerceIn(0, 2)]
                                else -> null
                            }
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
                                        mainViewModel.logout()
                                        laundryViewModel.onAppLogout()
                                        editingCards = false
                                        showPluginMarket = false
                                        hasQzxyLogin = false
                                        ujingOnboardingDone = false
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
                                    showPluginMarket = false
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
        window.statusBarColor = when {
            isDarkMode -> android.graphics.Color.parseColor("#0E131D")
            else -> android.graphics.Color.parseColor("#F1F5F9")
        }
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isDarkMode
        }
    }
}
