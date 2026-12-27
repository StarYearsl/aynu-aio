package com.aynuaio.www.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aynuaio.www.ui.theme.AppColors

/** A native secondary/primary action inside the shared pickup identity card. */
internal data class PickupAction(val label: String, val onClick: () -> Unit)

/** Shared native card status line (same layout for Taobao and Pinduoduo). */
@Composable
internal fun PickupStatusRow(
    text: String?,
    modifier: Modifier = Modifier,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (text != null) {
            Text(
                text,
                Modifier.weight(1f),
                color = AppColors.TextSecondary,
                fontSize = 13.sp
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        trailing?.invoke(this)
    }
}

/** Shared native loading row used while either platform is fetching/refreshing. */
@Composable
internal fun PickupLoadingRow(text: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 18.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(Modifier.size(18.dp), color = AppColors.Accent, strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, color = AppColors.TextSecondary, fontSize = 13.sp)
    }
}

/**
 * Shared action bar: one primary Button, optional TextButton secondary actions,
 * low-key text actions near the trailing edge and a consistent logout action.
 */
@Composable
internal fun PickupActionBar(
    primary: PickupAction? = null,
    secondary: List<PickupAction> = emptyList(),
    lowKey: List<PickupAction> = emptyList(),
    onLogout: (() -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (primary != null) {
            Button(
                onClick = primary.onClick,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) { Text(primary.label, fontSize = 14.sp) }
        }
        secondary.forEach { action ->
            TextButton(
                onClick = action.onClick,
                colors = ButtonDefaults.textButtonColors(contentColor = AppColors.TextPrimary),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) { Text(action.label, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
        }
        Spacer(Modifier.weight(1f))
        lowKey.forEach { action ->
            TextButton(
                onClick = action.onClick,
                colors = ButtonDefaults.textButtonColors(contentColor = AppColors.TextPrimary),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
            ) { Text(action.label, fontSize = 12.sp, fontWeight = FontWeight.Normal) }
        }
        if (onLogout != null) {
            TextButton(
                onClick = onLogout,
                colors = ButtonDefaults.textButtonColors(contentColor = AppColors.TextPrimary),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) { Text("退出登录", fontSize = 13.sp, fontWeight = FontWeight.Medium) }
        }
    }
}

/** Shared white rounded barcode quiet-zone frame for both Taobao and Pinduoduo. */
@Composable
internal fun PickupBarcodeFrame(
    visible: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier.fillMaxWidth().then(
            if (visible) {
                Modifier.background(Color.White, RoundedCornerShape(12.dp)).padding(vertical = 8.dp, horizontal = 4.dp)
            } else Modifier
        ),
        contentAlignment = Alignment.Center,
        content = content
    )
}

/**
 * Shared full-screen top return bar used by Taobao login, Taobao barcode zoom and
 * Pinduoduo's full-screen official WebView.
 */
@Composable
internal fun PickupFullscreenTopBar(
    title: String,
    onBack: () -> Unit,
    backLabel: String = "返回",
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    contentColor: Color = AppColors.TextPrimary,
    containerColor: Color = Color.Transparent,
    modifier: Modifier = Modifier
) {
    Row(
        modifier.fillMaxWidth().background(containerColor).height(52.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(
            onClick = onBack,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
        ) { Text(backLabel, color = contentColor, fontSize = 15.sp) }
        Text(
            title,
            Modifier.weight(1f).padding(horizontal = 4.dp),
            color = contentColor,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
        if (actionLabel != null && onAction != null) {
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}
