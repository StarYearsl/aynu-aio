package com.aynuaio.www.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aynuaio.www.pickup.PickupIdentityController
import com.aynuaio.www.pickup.PickupPlatform
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

internal fun Context.findHostActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/**
 * 「其他」页：电费模块（可在设置中隐藏）在上，取件身份码区域固定在下。
 * 页面本身始终可用，不因电费开关而隐藏。
 */
@OptIn(ExperimentalMaterialApi::class)
@Composable
internal fun OtherScreen(
    electricity: ElectricityState,
    pickup: PickupIdentityController,
    active: Boolean
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val bound = electricity.student != null

    var resumed by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> resumed = false
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    DisposableEffect(active, electricity.enabled, electricity.student, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) electricity.onEnter()
        }
        val observeElectricity = active && electricity.enabled && bound
        if (observeElectricity) {
            lifecycle.addObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) electricity.onEnter()
        }
        onDispose { if (observeElectricity) lifecycle.removeObserver(observer) }
    }

    val pickupActive = active && resumed
    DisposableEffect(pickupActive, pickup.selectedPlatform, pickup) {
        val taobaoOn = pickupActive && pickup.selectedPlatform == PickupPlatform.TAOBAO
        pickup.setTaobaoActive(taobaoOn)
        onDispose { if (taobaoOn) pickup.setTaobaoActive(false) }
    }
    LaunchedEffect(pickupActive, pickup.selectedPlatform, pickup.taobao.code) {
        if (pickupActive && pickup.selectedPlatform == PickupPlatform.TAOBAO) {
            while (isActive) {
                pickup.tickTaobao()
                delay(500)
            }
        }
    }

    // 取件码/登录页属于敏感界面：停留在其他页时开启防截图与任务预览保护。
    DisposableEffect(active) {
        val window = context.findHostActivity()?.window
        if (active) window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (active) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }

    LaunchedEffect(pickup.toast) {
        val message = pickup.consumeToast() ?: return@LaunchedEffect
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    val pullActive = electricity.enabled && bound
    val pull = rememberPullRefreshState(
        refreshing = electricity.loading && pullActive,
        onRefresh = { if (pullActive) electricity.refresh() }
    )
    Box(Modifier.fillMaxSize().statusBarsPadding()) {
        Column(
            Modifier.fillMaxSize()
                .pullRefresh(pull, enabled = pullActive)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (electricity.enabled) {
                ElectricitySection(electricity)
            }
            PickupIdentitySection(controller = pickup, active = pickupActive)
            Spacer(Modifier.height(96.dp))
        }
        if (pullActive) {
            PullRefreshIndicator(electricity.loading, pull, Modifier.align(Alignment.TopCenter))
        }
    }
}
