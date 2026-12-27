package com.aynuaio.www.data

import android.content.SharedPreferences
import com.aynuaio.www.utils.PrefsHelper
import java.lang.reflect.Proxy
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 运行真实 PrefsHelper，验证使用码额度持久化与加密不可用时失败关闭。 */
class ParityPrefsTest {
    private val values = mutableMapOf<String, Any?>()
    private val field = PrefsHelper.javaClass.getDeclaredField("prefs").apply { isAccessible = true }
    private val uiField = PrefsHelper.javaClass.getDeclaredField("uiPrefs").apply { isAccessible = true }
    private val encryptedField = PrefsHelper.javaClass.getDeclaredField("encryptedPrefs").apply { isAccessible = true }
    private val fallbackField = PrefsHelper.javaClass.getDeclaredField("usingPlaintextFallback").apply { isAccessible = true }
    private var previous: Any? = null
    private var previousUi: Any? = null
    private var previousEncrypted: Any? = null
    private var previousFallback: Boolean = false

    @Before fun setUp() {
        previous = field.get(PrefsHelper)
        previousUi = uiField.get(PrefsHelper)
        previousEncrypted = encryptedField.get(PrefsHelper)
        previousFallback = fallbackField.getBoolean(PrefsHelper)
        values.clear()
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
        uiField.set(PrefsHelper, prefs)
        encryptedField.set(PrefsHelper, prefs)
    }

    @After fun tearDown() {
        field.set(PrefsHelper, previous)
        uiField.set(PrefsHelper, previousUi)
        encryptedField.set(PrefsHelper, previousEncrypted)
        fallbackField.setBoolean(PrefsHelper, previousFallback)
    }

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

    @Test fun `fallback mode rejects sensitive writes and login persistence`() {
        fallbackField.setBoolean(PrefsHelper, true)
        PrefsHelper.loginCode = "secret-login"
        PrefsHelper.telephone = "13800138000"
        PrefsHelper.ujingToken = "jwt-token"
        PrefsHelper.ujingSavedDevicesJson = "[]"
        PrefsHelper.saveCachedBills("owner", emptyList())
        PrefsHelper.saveUseCodeQuota("school:account", UseCodeQuota(0, "2026-12-28"))
        assertFalse(PrefsHelper.saveAuth("lc", "1", "2", "3", "13800138000", "name"))
        assertFalse(PrefsHelper.saveUjingSession("13800138000", "jwt"))

        assertTrue(values.isEmpty())
        assertEquals("", PrefsHelper.loginCode)
        assertEquals("", PrefsHelper.telephone)
        assertEquals("", PrefsHelper.ujingToken)
        assertEquals("", PrefsHelper.ujingSavedDevicesJson)
        assertNull(PrefsHelper.useCodeQuota("school:account"))
    }

    @Test fun `legacy plaintext migration only copies sensitive keys`() {
        val migrated = PrefsHelper.sensitiveEntriesForMigration(
            mapOf(
                "loginCode" to "lc",
                "telephone" to "13800138000",
                "billCache_1" to "[]",
                "useCodeQuota_school:account" to "{}",
                "savedPasswordLogin" to "{}",
                "themeMode" to "DARK",
                "pddPickupEverReady" to true
            )
        )
        assertEquals(
            setOf("loginCode", "telephone", "billCache_1", "useCodeQuota_school:account", "savedPasswordLogin"),
            migrated.keys
        )
        assertFalse(migrated.containsKey("themeMode"))
        assertFalse(migrated.containsKey("pddPickupEverReady"))
    }

    @Test fun `logout clears remembered password and pickup hint but keeps saved devices and quota`() {
        values["loginCode"] = "lc"
        values["savedPasswordLogin"] = "{\"phone\":\"13800138000\",\"password\":\"pw\"}"
        PrefsHelper.pddPickupEverReady = true
        PrefsHelper.ujingSavedDevicesJson = "[{\"name\":\"washer\"}]"
        PrefsHelper.accountId = "account-a"
        PrefsHelper.projectId = "school-a"
        PrefsHelper.saveUseCodeQuota("school-a:account-a", UseCodeQuota(0, "2026-12-28"))

        PrefsHelper.clear()

        assertFalse(values.containsKey("loginCode"))
        assertFalse(values.containsKey("savedPasswordLogin"))
        assertFalse(values.containsKey("pddPickupEverReady"))
        assertEquals("[{\"name\":\"washer\"}]", values["ujingSavedDevicesJson"])
        assertTrue(values.keys.any { it.startsWith("useCodeQuota_") })
    }
}
