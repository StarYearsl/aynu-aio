package com.aynuaio.www.ui

/** Keeps screenshot protection on while any sensitive tab (use code / pickup) is visibly drawn. */
object SensitiveScreenPolicy {
    fun isSensitiveTab(tab: Int): Boolean = tab == 1 || tab == 3

    fun shouldProtect(visibleTabs: Set<Int>, currentTab: Int): Boolean =
        isSensitiveTab(currentTab) || visibleTabs.any(::isSensitiveTab)
}
