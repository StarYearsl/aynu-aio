package com.aynuaio.www.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aynuaio.www.ui.theme.AppColors
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.SquarePen

@Composable
internal fun EditModeButton(
    editing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    IconButton(onClick = onClick, modifier = modifier) {
        if (editing) {
            Icon(Lucide.Check, "完成编辑", tint = AppColors.Accent, modifier = Modifier.size(20.dp))
        } else {
            Icon(
                Lucide.SquarePen,
                "编辑",
                tint = AppColors.TextPrimary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
