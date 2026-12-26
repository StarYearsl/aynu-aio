package com.aynuaio.www

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.aynuaio.www.data.*
import com.aynuaio.www.ui.AcademicStorage
import com.aynuaio.www.ui.ReleaseMarkdown
import com.aynuaio.www.ui.ElectricityScreen
import com.aynuaio.www.ui.ElectricityState
import com.aynuaio.www.ui.theme.LinYuThemeSpecific
import com.aynuaio.www.ui.theme.PageAccent
import com.aynuaio.www.ui.theme.ThemeMode
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aynuaio.www.api.AcademicAuth
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AcademicEntryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun schoolFormIsAvailableOverHttps() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("schoolOnline") == "true")
        val client = AcademicAuth.schoolClient(instrumentation.targetContext)
        client.newCall(AcademicAuth.pageRequest(AcademicAuth.login).build()).execute().use {
            assertEquals(200, it.code)
            val html = it.body!!.string()
            assertTrue("学校未返回移动版登录页", html.contains("/mobile/js/login.js"))
            val form = AcademicAuth.passwordForm(html)
            assertEquals("userNameLogin", AcademicAuth.field(form, "cllt"))
            assertEquals(16, AcademicAuth.field(form, "pwdEncryptSalt").length)
            assertTrue(AcademicAuth.field(form, "execution").isNotBlank())
        }
    }

    @Test fun accountButtonsAndBindingDialog() {
        val context = instrumentation.targetContext
        assumeTrue(context.packageName.endsWith(".debug"))
        fun click(label: String) {
            var node = find(label)
            while (!node.isClickable) node = checkNotNull(node.parent)
            assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_TAB, 2)
        )
        try {
            find("登录")
            find("登录U净")
            click("电费")
            click("绑定教务")
            find("统一身份认证密码")
            find("前往学校认证官网")
            find("验证并绑定")
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private fun find(label: String): AccessibilityNodeInfo {
            val ui = instrumentation.uiAutomation
            repeat(60) {
                fun match(entry: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    if (entry.text?.toString() == label && entry.isVisibleToUser) return entry
                    for (index in 0 until entry.childCount) {
                        entry.getChild(index)?.let { child -> match(child)?.let { return it } }
                    }
                    return null
                }
                val node = ui.rootInActiveWindow?.let(::match)
                if (node != null) return node
                Thread.sleep(150)
            }
            error("未显示：" + label)
        }

    @Test fun electricityChartSelectsMiddleDay() {
        val context = instrumentation.targetContext
        assumeTrue(context.packageName.endsWith(".debug"))
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as MainActivity
        try {
            instrumentation.runOnMainSync {
                val source = PowerSource {
                    val week = (1..7).map { PowerDay("1/$it", if (it == 2) null else it.toDouble()) }
                    listOf(PowerReading("模拟宿舍", 20.0, 28.0, 0.5, week, false))
                }
                val memory = object : AcademicStorage {
                    override var visible = true
                    override val verifiedStudent = "fixture"
                    override var snapshot: PowerSnapshot? = null
                    override fun save(id: String?) = false
                }
                val state = ElectricityState(activity.lifecycleScope, source, memory)
                activity.setContent {
                    LinYuThemeSpecific(ThemeMode.LIGHT, PageAccent.YELLOW) {
                        ElectricityScreen(state, true)
                    }
                }
            }
            val hint = Rect().also { find("点击折线查看每日用电量").getBoundsInScreen(it) }
            val axis = Rect().also { find("1/1").getBoundsInScreen(it) }
            val x = context.resources.displayMetrics.widthPixels / 2f
            val y = (hint.bottom + axis.top) / 2f
            val time = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, x, y, 0)
                instrumentation.sendPointerSync(event)
                event.recycle()
            }
            find("1/4  ·  4 度")
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test fun markdownReleaseNotesShowFormattedText() {
        val context = instrumentation.targetContext
        assumeTrue(context.packageName.endsWith(".debug"))
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as MainActivity
        try {
            val sample = """
                ## 安师大杂烩 v26.12.30
                ### 安全与稳定性加固
                - **双账号登录状态机修复**：优化登录流程
                - 更新 `APK` 下载
                ---
                > 仅支持 Android 8.0+
            """.trimIndent()
            instrumentation.runOnMainSync {
                activity.setContent {
                    LinYuThemeSpecific(ThemeMode.DARK, PageAccent.BLUE) {
                        ReleaseMarkdown(sample)
                    }
                }
            }
            find("安师大杂烩 v26.12.30")
            find("安全与稳定性加固")
            find("双账号登录状态机修复：优化登录流程")
            find("更新 APK 下载")
            find("仅支持 Android 8.0+")
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
