package com.aynuaio.www.data

import android.content.SharedPreferences
import com.aynuaio.www.pickup.PickupLogoutPolicy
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

    private fun fakePrefs(
        store: MutableMap<String, Any?>,
        commitResult: Boolean = true,
        failReadAll: Boolean = false
    ): SharedPreferences {
        fun newEditor(): SharedPreferences.Editor {
            val pending = mutableMapOf<String, Any?>()
            val removed = mutableSetOf<String>()
            var clearAll = false
            fun applyChanges() {
                if (clearAll) store.clear()
                removed.forEach { store.remove(it) }
                pending.forEach { (key, value) -> store[key] = value }
            }
            return Proxy.newProxyInstance(
                SharedPreferences.Editor::class.java.classLoader,
                arrayOf(SharedPreferences.Editor::class.java)
            ) { proxy, method, args ->
                when (method.name) {
                    "putString", "putBoolean", "putInt", "putLong", "putFloat", "putStringSet" -> {
                        val key = args!![0] as String
                        pending[key] = args[1]
                        removed.remove(key)
                        proxy
                    }
                    "remove" -> {
                        val key = args!![0] as String
                        pending.remove(key)
                        removed.add(key)
                        proxy
                    }
                    "clear" -> {
                        clearAll = true
                        pending.clear()
                        removed.clear()
                        proxy
                    }
                    "apply" -> {
                        applyChanges()
                        null
                    }
                    "commit" -> {
                        if (commitResult) {
                            applyChanges()
                            true
                        } else false
                    }
                    else -> error("Unexpected editor call: ${method.name}")
                }
            } as SharedPreferences.Editor
        }
        return Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, args ->
            when {
                method.name == "edit" -> newEditor()
                method.name == "getAll" -> if (failReadAll) error("corrupted ciphertext") else store.toMap()
                method.name == "contains" -> store.containsKey(args!![0])
                method.name.startsWith("get") -> store[args!![0]] ?: args[1]
                else -> error("Unexpected prefs call: ${method.name}")
            }
        } as SharedPreferences
    }

    @Test fun `ui preference migration copies theme layout and pickup platform without overwriting target`() {
        val sourceValues = mutableMapOf<String, Any?>(
            "themeMode" to "DARK",
            "userCardOrder" to "ACCOUNT,LOG",
            "userProfileCardOrder" to "ACCOUNT",
            "pickupPlatform" to "taobao",
            "pddPickupEverReady" to true,
            "loginCode" to "secret"
        )
        val targetValues = mutableMapOf<String, Any?>("themeMode" to "LIGHT")
        val source = fakePrefs(sourceValues)
        val target = fakePrefs(targetValues)

        val entries = PrefsHelper.uiEntriesForMigration(sourceValues)
        assertTrue(PrefsHelper.migrateUiPrefs(source, target, entries))

        assertEquals("LIGHT", target.getString("themeMode", ""))
        assertEquals("ACCOUNT,LOG", target.getString("userCardOrder", ""))
        assertEquals("ACCOUNT", target.getString("userProfileCardOrder", ""))
        assertEquals("taobao", target.getString("pickupPlatform", ""))
        assertTrue(target.getBoolean("pddPickupEverReady", false))
        assertFalse(target.contains("loginCode"))
    }

    @Test fun `legacy plain migration reports commit failure and sensitive source remains available`() {
        val sourceValues = mutableMapOf<String, Any?>(
            "loginCode" to "lc",
            "telephone" to "13800138000",
            "themeMode" to "DARK"
        )
        val targetValues = mutableMapOf<String, Any?>()
        val source = fakePrefs(sourceValues)
        val target = fakePrefs(targetValues, commitResult = false)

        assertFalse(PrefsHelper.migrateLegacyPlain(source, target))
        assertEquals("lc", source.getString("loginCode", ""))
        assertEquals("13800138000", source.getString("telephone", ""))
        assertEquals("DARK", source.getString("themeMode", ""))

        val retryTarget = fakePrefs(mutableMapOf())
        assertTrue(PrefsHelper.migrateLegacyPlain(source, retryTarget))
        assertEquals("lc", retryTarget.getString("loginCode", ""))
        assertEquals("DARK", retryTarget.getString("themeMode", "DARK"))
    }

    @Test fun `init retains legacy plain when UI migration fails even if sensitive migration succeeds`() {
        val legacyValues = mutableMapOf<String, Any?>(
            "themeMode" to "DARK",
            "loginCode" to "lc"
        )
        val secureValues = mutableMapOf<String, Any?>()
        val uiValues = mutableMapOf<String, Any?>()
        val legacy = fakePrefs(legacyValues)
        val secure = fakePrefs(secureValues)
        val failingUi = fakePrefs(uiValues, commitResult = false)
        var destroyed = false

        val outcome = PrefsHelper.initializeStores(legacy, secure, failingUi) {
            destroyed = true
            legacyValues.clear()
            true
        }

        assertTrue(outcome.encryptedActive)
        assertFalse(outcome.legacyPlainDestroyed)
        assertFalse(destroyed)
        assertEquals("lc", secureValues["loginCode"])
        assertEquals("DARK", legacyValues["themeMode"])
        assertFalse(uiValues.containsKey("themeMode"))
    }

    @Test fun `init retains legacy plain when sensitive migration fails even if UI migration succeeds`() {
        val legacyValues = mutableMapOf<String, Any?>(
            "themeMode" to "DARK",
            "loginCode" to "lc"
        )
        val uiValues = mutableMapOf<String, Any?>()
        val legacy = fakePrefs(legacyValues)
        val failingSecure = fakePrefs(mutableMapOf(), commitResult = false)
        val ui = fakePrefs(uiValues)
        var destroyed = false

        val outcome = PrefsHelper.initializeStores(legacy, failingSecure, ui) {
            destroyed = true
            legacyValues.clear()
            true
        }

        assertTrue(outcome.encryptedActive)
        assertFalse(outcome.legacyPlainDestroyed)
        assertFalse(destroyed)
        assertEquals("DARK", uiValues["themeMode"])
        assertEquals("lc", legacyValues["loginCode"])
    }

    @Test fun `fallback init clears plaintext sensitive keys but keeps UI until migration succeeds`() {
        val legacyValues = mutableMapOf<String, Any?>(
            "themeMode" to "DARK",
            "loginCode" to "lc"
        )
        val uiValues = mutableMapOf<String, Any?>()
        val legacy = fakePrefs(legacyValues)
        val failingUi = fakePrefs(uiValues, commitResult = false)
        var destroyed = false

        val first = PrefsHelper.initializeStores(legacy, null, failingUi) {
            destroyed = true
            legacyValues.clear()
            true
        }

        assertFalse(first.encryptedActive)
        assertFalse(first.legacyPlainDestroyed)
        assertFalse(destroyed)
        assertTrue(PrefsHelper.usingPlaintextFallback)
        assertFalse(legacyValues.containsKey("loginCode"))
        assertEquals("DARK", legacyValues["themeMode"])
        assertFalse(uiValues.containsKey("themeMode"))

        val ui = fakePrefs(uiValues)
        val second = PrefsHelper.initializeStores(legacy, null, ui) {
            destroyed = true
            legacyValues.clear()
            true
        }

        assertFalse(second.encryptedActive)
        assertTrue(second.legacyPlainDestroyed)
        assertTrue(destroyed)
        assertEquals("DARK", uiValues["themeMode"])
        assertTrue(PrefsHelper.usingPlaintextFallback)
        assertFalse(legacyValues.containsKey("loginCode"))
    }

    @Test fun `init handles corrupted encrypted store without crashing and stays fail closed`() {
        val secure = fakePrefs(mutableMapOf("loginCode" to "bad"), failReadAll = true)
        val ui = fakePrefs(mutableMapOf())
        val outcome = PrefsHelper.initializeStores(null, secure, ui) { true }

        assertFalse(outcome.encryptedActive)
        assertTrue(PrefsHelper.usingPlaintextFallback)
        assertEquals("", PrefsHelper.loginCode)
        assertFalse(PrefsHelper.saveAuth("lc", "1", "2", "3", "13800138000", "name"))
    }

    @Test fun `pickup logout gate commits synchronously and survives simulated restart`() {
        val persisted = mutableMapOf<String, Any?>()
        uiField.set(PrefsHelper, fakePrefs(persisted))

        assertTrue(PrefsHelper.setPickupLogoutCleanupPending(true))
        assertEquals(true, persisted["pickupLogoutCleanupPending"])

        // New prefs instance over the same persisted file simulates process restart.
        uiField.set(PrefsHelper, fakePrefs(persisted))
        assertTrue(PrefsHelper.pickupLogoutCleanupPending)
        assertTrue(PickupLogoutPolicy.blocksPickupAccess(PrefsHelper.pickupLogoutCleanupPending, false))

        // Failed commit must report failure and leave the persisted gate in place.
        uiField.set(PrefsHelper, fakePrefs(persisted, commitResult = false))
        assertFalse(PrefsHelper.setPickupLogoutCleanupPending(false))
        assertEquals(true, persisted["pickupLogoutCleanupPending"])
        assertTrue(PrefsHelper.pickupLogoutCleanupPending)

        uiField.set(PrefsHelper, fakePrefs(persisted))
        assertTrue(PrefsHelper.setPickupLogoutCleanupPending(false))
        assertFalse(PrefsHelper.pickupLogoutCleanupPending)
    }

    @Test fun `first gate true commit failure cancels app logout instead of completing it`() {
        val persisted = mutableMapOf<String, Any?>()
        uiField.set(PrefsHelper, fakePrefs(persisted, commitResult = false))

        val gatePersisted = PrefsHelper.setPickupLogoutCleanupPending(true)

        assertFalse(gatePersisted)
        assertFalse(persisted.containsKey("pickupLogoutCleanupPending"))
        assertFalse(PrefsHelper.pickupLogoutCleanupPending)
        // Controller returns false from onAppLogout in this state, so MainViewModel aborts logout.
        assertFalse(PickupLogoutPolicy.canCompleteAppLogout(
            gatePersisted = gatePersisted,
            pickupSessionCleared = false
        ))
    }
}
