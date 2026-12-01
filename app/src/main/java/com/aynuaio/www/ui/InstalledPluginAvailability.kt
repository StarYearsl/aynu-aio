package com.aynuaio.www.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.aynuaio.www.data.InstalledPlugins

@Composable
internal fun installedPluginIds(): Set<String> {
    val revision by InstalledPlugins.changes.collectAsState()
    return remember(revision) { InstalledPlugins.all.map { it.id }.toSet() }
}
