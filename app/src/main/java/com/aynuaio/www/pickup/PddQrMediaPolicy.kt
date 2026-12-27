package com.aynuaio.www.pickup

import android.content.SharedPreferences

/** Ownership and directory rules for cleanup of Pinduoduo login QR rows. */
object PddQrMediaPolicy {
    const val RELATIVE_DIR = "Pictures/AynuAio"
    const val RELATIVE_PATH_SLASH = "$RELATIVE_DIR/"
    private const val ANDROID_Q = 29

    /** Old Android versions lack verifiable ownership metadata; only tracked URIs may be deleted there. */
    fun canScanUntracked(sdkInt: Int): Boolean = sdkInt >= ANDROID_Q

    fun isOwnedOrphan(
        sdkInt: Int,
        appPackage: String,
        ownerPackage: String?,
        relativePath: String?,
        displayName: String?
    ): Boolean {
        if (!canScanUntracked(sdkInt)) return false
        if (!PddQrPolicy.isOwnedFileName(displayName)) return false
        if (ownerPackage != appPackage) return false
        val directory = relativePath?.trimEnd('/') ?: return false
        return directory == RELATIVE_DIR
    }
}

/** Small persisted tracker shared by startup cleanup and save; commit result is observable. */
internal class PddQrPendingTracker(private val prefs: SharedPreferences) {
    fun snapshot(): Set<String> =
        prefs.getStringSet(KEY_PENDING_URIS, emptySet())?.toSet() ?: emptySet()

    fun track(uri: String): Boolean {
        val next = snapshot().toMutableSet()
        next.add(uri)
        return write(next)
    }

    fun untrack(uri: String): Boolean {
        val next = snapshot().toMutableSet()
        next.remove(uri)
        return write(next)
    }

    fun replace(uris: Set<String>): Boolean = write(uris)

    fun scanRetryNeeded(): Boolean = try {
        prefs.getBoolean(KEY_SCAN_RETRY, false)
    } catch (_: Exception) {
        true
    }

    fun setScanRetryNeeded(needed: Boolean): Boolean = try {
        prefs.edit().putBoolean(KEY_SCAN_RETRY, needed).commit()
    } catch (_: Exception) {
        false
    }

    private fun write(uris: Set<String>): Boolean = try {
        prefs.edit().putStringSet(KEY_PENDING_URIS, uris.toSet()).commit()
    } catch (_: Exception) {
        false
    }

    companion object {
        const val KEY_PENDING_URIS = "pendingUris"
        const val KEY_SCAN_RETRY = "scanRetryNeeded"
    }
}
