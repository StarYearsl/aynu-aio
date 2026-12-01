package com.aynuaio.www.data

import android.content.SharedPreferences
import com.aynuaio.www.utils.PrefsHelper
import java.lang.reflect.Proxy
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** 运行真实 PrefsHelper，验证使用码额度持久化。 */
class ParityPrefsTest {
    private val values = mutableMapOf<String, Any?>()
    private val field = PrefsHelper.javaClass.getDeclaredField("prefs").apply { isAccessible = true }
    private var previous: Any? = null

    @Before fun setUp() {
        previous = field.get(PrefsHelper)
        val editor = Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
            when {
                method.name.startsWith("put") -> { values[args!![0] as String] = args[1]; proxy }
                method.name == "remove" -> { values.remove(args!![0]); proxy }
                method.name == "apply" -> null
                method.name == "commit" -> true
                else -> error("Unexpected editor call: ${method.name}")
            }
        }
        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when {
                method.name == "edit" -> editor
                method.name == "getAll" -> values.toMap()
                method.name == "contains" -> values.containsKey(args!![0])
                method.name.startsWith("get") -> values[args!![0]] ?: args[1]
                else -> error("Unexpected prefs call: ${method.name}")
            }
        }
        field.set(PrefsHelper, prefs)
    }

    @After fun tearDown() { field.set(PrefsHelper, previous) }

    @Test fun `quota is isolated by account and project and survives same account relogin`() {
        PrefsHelper.accountId = "account-a"
        PrefsHelper.projectId = "school-a"
        val owner = PrefsHelper.useCodeOwner()
        val quota = UseCodeQuota(0, LocalDate.now().toString())
        PrefsHelper.saveUseCodeQuota(owner, quota)
        PrefsHelper.accountId = "account-b"
        assertNull(PrefsHelper.useCodeQuota())
        PrefsHelper.accountId = "account-a"
        PrefsHelper.projectId = "school-b"
        assertNull(PrefsHelper.useCodeQuota())
        PrefsHelper.clear()
        PrefsHelper.accountId = "account-a"
        PrefsHelper.projectId = "school-a"
        assertEquals(quota, PrefsHelper.useCodeQuota())
    }
}
