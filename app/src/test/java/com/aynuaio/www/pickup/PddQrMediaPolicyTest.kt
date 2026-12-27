package com.aynuaio.www.pickup

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PddQrMediaPolicyTest {
    @Test
    fun `untracked scan only runs on android 10 and newer`() {
        assertFalse(PddQrMediaPolicy.canScanUntracked(28))
        assertTrue(PddQrMediaPolicy.canScanUntracked(29))
        assertTrue(PddQrMediaPolicy.canScanUntracked(34))
    }

    @Test
    fun `orphan cleanup requires own package and exact AynuAio directory`() {
        assertTrue(PddQrMediaPolicy.isOwnedOrphan(
            29, "com.aynuaio.www", "com.aynuaio.www",
            "Pictures/AynuAio/", "aynu_pickup_qr_1.png"
        ))
        assertFalse(PddQrMediaPolicy.isOwnedOrphan(
            28, "com.aynuaio.www", "com.aynuaio.www",
            "Pictures/AynuAio", "aynu_pickup_qr_1.png"
        ))
        assertFalse(PddQrMediaPolicy.isOwnedOrphan(
            29, "com.aynuaio.www", "com.other.app",
            "Pictures/AynuAio", "aynu_pickup_qr_1.png"
        ))
        assertFalse(PddQrMediaPolicy.isOwnedOrphan(
            29, "com.aynuaio.www", "com.aynuaio.www",
            "Pictures/Other", "aynu_pickup_qr_1.png"
        ))
        assertFalse(PddQrMediaPolicy.isOwnedOrphan(
            29, "com.aynuaio.www", "com.aynuaio.www",
            "Pictures/AynuAio", "other.png"
        ))
    }

    @Test
    fun `pending tracker reports failed commit and preserves prior snapshot`() {
        var commitOk = false
        val values = mutableMapOf<String, Any?>(
            "pendingUris" to setOf("content://existing"),
            "scanRetryNeeded" to true
        )
        val prefs = fakePrefs(values) { commitOk }
        val tracker = PddQrPendingTracker(prefs)

        assertFalse(tracker.track("content://new"))
        assertEquals(setOf("content://existing"), tracker.snapshot())
        assertTrue(tracker.scanRetryNeeded())

        commitOk = true
        assertTrue(tracker.track("content://new"))
        assertEquals(setOf("content://existing", "content://new"), tracker.snapshot())
        assertTrue(tracker.setScanRetryNeeded(false))
        assertFalse(tracker.scanRetryNeeded())
        assertTrue(tracker.untrack("content://existing"))
        assertEquals(setOf("content://new"), tracker.snapshot())
    }

    private fun fakePrefs(
        store: MutableMap<String, Any?>,
        commitResult: () -> Boolean
    ): SharedPreferences {
        val pending = mutableMapOf<String, Any?>()
        val editor = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)
        ) { proxy, method, args ->
            when (method.name) {
                "putStringSet", "putBoolean" -> {
                    pending[args!![0] as String] = args[1]
                    proxy
                }
                "apply", "remove", "clear" -> proxy
                "commit" -> {
                    if (commitResult()) {
                        store.putAll(pending)
                        pending.clear()
                        true
                    } else false
                }
                else -> error("Unexpected editor call: ${method.name}")
            }
        }
        return Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, args ->
            when {
                method.name == "edit" -> editor
                method.name == "contains" -> store.containsKey(args!![0])
                method.name.startsWith("get") -> store[args!![0]] ?: args[1]
                else -> error("Unexpected prefs call: ${method.name}")
            }
        } as SharedPreferences
    }
}
