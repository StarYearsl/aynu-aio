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
import com.aynuaio.www.data.canLogoutVoluntarily
import com.aynuaio.www.ui.FloatingPillNavBar
import com.aynuaio.www.ui.LinYuToast
import com.aynuaio.www.ui.LocalToastPageTitleCenter
import com.aynuaio.www.ui.LoginScreen
import com.aynuaio.www.ui.MainViewModel
import com.aynuaio.www.ui.PluginManagementScreen
import com.aynuaio.www.ui.ScreenCenteredAlertDialog
import com.aynuaio.www.ui.UserScreen
import com.aynuaio.www.ui.WalletScreen
import com.aynuaio.www.ui.theme.CircularRevealThemeHost
import com.aynuaio.www.ui.theme.ThemeMode
import com.aynuaio.www.utils.AppLogger
import com.aynuaio.www.utils.Notifier
import com.aynuaio.www.utils.PrefsHelper

/** 一次「从外部跳进来」的请求：落到哪个 tab（0 账单 / 1 我的） */
data class NavRequest(val tab: Int)

class MainActivity : ComponentActivity() {
    companion object {
        /** 从外部跳进来时要打开哪个底部 tab（0 账单 / 1 我的） */
        const val EXTRA_TAB = "linyu_tab"

        /** 兼容通知历史 extra 字段名 */
        const val EXTRA_SHOW_SHOWER = "linyu_show_shower"
    }

    private val navRequest = mutableStateOf<NavRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null) navRequest.value = intent.toNavRequest()
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        PrefsHelper.init(this)
        Notifier.ensureChannels(this)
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

        setContent {
            val themeModeState = remember {
                mutableStateOf(
                    try { ThemeMode.valueOf(PrefsHelper.themeMode) }
                    catch (_: Exception) { ThemeMode.LIGHT }
                )
            }

            var isLoggedIn by rememberSaveable { mutableStateOf(hasToken) }
            var currentTab by rememberSaveable { mutableStateOf((navRequest.value?.tab ?: 0).coerceIn(0, 1)) }
            var showKickedDialog by remember { mutableStateOf(false) }
            var showLogoutConfirm by remember { mutableStateOf(false) }
            var userSettingsVisible by rememberSaveable { mutableStateOf(false) }
            var editingCards by rememberSaveable { mutableStateOf(false) }
            var showPluginMarket by rememberSaveable { mutableStateOf(false) }
            val tabTitleCenters = remember { mutableStateMapOf<Int, Float>() }
            val pluginTitleCenter = remember { mutableStateOf<Float?>(null) }
            val mainViewModel: MainViewModel = viewModel()

            LaunchedEffect(navRequest.value, isLoggedIn) {
                val nav = navRequest.value ?: return@LaunchedEffect
                if (!isLoggedIn) return@LaunchedEffect
                showPluginMarket = false
                currentTab = nav.tab.coerceIn(0, 1)
                navRequest.value = null
            }

            CircularRevealThemeHost(
                themeModeState = themeModeState,
                onThemeChanged = { mode ->
                    PrefsHelper.themeMode = mode.name
                },
                onThemePreview = { mode ->
                    updateStatusBarColor(mode)
                }
            ) {
                LaunchedEffect(mainViewModel.kickedOut, isLoggedIn) {
                    if (mainViewModel.kickedOut && !showKickedDialog && isLoggedIn) {
                        showKickedDialog = true
                    }
                }

                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner, isLoggedIn) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_RESUME -> {
                                if (isLoggedIn) mainViewModel.startKickWatch()
                            }
                            Lifecycle.Event.ON_PAUSE -> mainViewModel.stopKickWatch()
                            else -> {}
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    if (isLoggedIn &&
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
                    if (!isLoggedIn) {
                        LoginScreen(onLoginSuccess = { phone ->
                            mainViewModel.beginSession()
                            mainViewModel.phone = phone
                            isLoggedIn = true
                            currentTab = 0
                        })
                    } else {
                        Box(
                            modifier = if (showPluginMarket) {
                                Modifier.fillMaxSize().clearAndSetSemantics {}
                            } else Modifier.fillMaxSize()
                        ) {
                            AnimatedContent(
                                targetState = currentTab.coerceIn(0, 1),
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
                                        0 -> WalletScreen(viewModel = mainViewModel)
                                        else -> UserScreen(
                                            phone = mainViewModel.phone,
                                            viewModel = mainViewModel,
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
                                    currentTab = currentTab.coerceIn(0, 1),
                                    onTabSelected = { currentTab = it },
                                    modifier = Modifier.align(Alignment.BottomCenter)
                                )
                            }
                        }
                    }

                    if (isLoggedIn && showPluginMarket) {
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
                                    onInstall = { mainViewModel.installPlugin(this@MainActivity, it) },
                                    onUninstall = { id ->
                                        mainViewModel.uninstallPlugin(this@MainActivity, id)
                                    },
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
                                isLoggedIn -> tabTitleCenters[currentTab.coerceIn(0, 1)]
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
                                        mainViewModel.logout(preserveActiveRecovery = true)
                                        editingCards = false
                                        showPluginMarket = false
                                        isLoggedIn = false
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("确定") }
                            }
                        )
                    }

                    if (showLogoutConfirm) {
                        val canLogout = canLogoutVoluntarily(PrefsHelper.getActiveOrders())
                        ScreenCenteredAlertDialog(
                            onDismissRequest = { showLogoutConfirm = false },
                            title = { Text(if (canLogout) "确认退出" else "无法退出") },
                            text = {
                                Text(if (canLogout) "确定退出登录？" else "设备使用中，无法退出")
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    showLogoutConfirm = false
                                    if (canLogout) {
                                        mainViewModel.logout()
                                        editingCards = false
                                        showPluginMarket = false
                                        isLoggedIn = false
                                        userSettingsVisible = false
                                    }
                                }) {
                                    Text(
                                        if (canLogout) "退出" else "返回",
                                        color = if (canLogout) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.primary
                                    )
                                }
                            },
                            dismissButton = if (canLogout) {
                                { TextButton(onClick = { showLogoutConfirm = false }) { Text("取消") } }
                            } else null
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
        val showShower = getBooleanExtra(EXTRA_SHOW_SHOWER, false)
        if (tab < 0 && !showShower) return null
        return NavRequest(tab = if (tab >= 0) tab.coerceIn(0, 1) else 0)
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
