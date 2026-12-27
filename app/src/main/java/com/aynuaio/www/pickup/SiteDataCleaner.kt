package com.aynuaio.www.pickup

import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.webkit.WebViewFeature
import androidx.webkit.WebStorageCompat
import java.util.concurrent.Executor

/**
 * Logout helpers via AndroidX WebKit. Prefers per-site deletion; [clearAll] is the
 * explicit app-level fallback used when per-site deletion is unsupported or fails
 * during full logout (both pickup platforms are being cleared).
 */
object SiteDataCleaner {
    private val main = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command -> main.post(command) }

    fun isSupported(): Boolean = try {
        WebViewFeature.isFeatureSupported("DELETE_BROWSING_DATA")
    } catch (_: RuntimeException) {
        false
    } catch (_: LinkageError) {
        false
    }

    fun clearSites(
        sites: List<String>,
        onDone: (Boolean) -> Unit
    ) {
        if (sites.isEmpty()) {
            onDone(true)
            return
        }
        if (!isSupported()) {
            onDone(false)
            return
        }
        val unique = sites.distinct()
        clearNext(unique, 0, onDone)
    }

    private fun clearNext(sites: List<String>, index: Int, onDone: (Boolean) -> Unit) {
        if (index >= sites.size) {
            try {
                CookieManager.getInstance().flush()
            } catch (_: Exception) {
                // Flush is best effort; site deletion has already completed.
            }
            onDone(true)
            return
        }
        val site = sites[index]
        var finished = false
        val complete = Runnable {
            if (finished) return@Runnable
            finished = true
            clearNext(sites, index + 1, onDone)
        }
        try {
            WebStorageCompat.deleteBrowsingDataForSite(
                WebStorage.getInstance(), site, mainExecutor, complete
            )
        } catch (_: RuntimeException) {
            if (!finished) {
                finished = true
                onDone(false)
            }
        } catch (_: LinkageError) {
            if (!finished) {
                finished = true
                onDone(false)
            }
        }
    }

    /** App-level full WebView data clear fallback. Never used for single-platform logout. */
    fun clearAll(onDone: (Boolean) -> Unit) {
        try {
            val cookies = CookieManager.getInstance()
            cookies.removeAllCookies { removedAnyCookie ->
                var webStorageCleared = true
                try {
                    WebStorage.getInstance().deleteAllData()
                } catch (_: Exception) {
                    webStorageCleared = false
                } catch (_: LinkageError) {
                    webStorageCleared = false
                }
                var flushOk = true
                try {
                    cookies.flush()
                } catch (_: Exception) {
                    flushOk = false
                } catch (_: LinkageError) {
                    flushOk = false
                }
                var hasCookiesAfter = true
                try {
                    hasCookiesAfter = cookies.hasCookies()
                } catch (_: Exception) {
                    flushOk = false
                } catch (_: LinkageError) {
                    flushOk = false
                }
                val ok = SiteDataCleanerPolicy.isClearAllSuccessful(
                    removedAnyCookie = removedAnyCookie,
                    hasCookiesAfter = hasCookiesAfter,
                    webStorageCleared = webStorageCleared,
                    flushSucceeded = flushOk
                )
                main.post { onDone(ok) }
            }
        } catch (_: Exception) {
            main.post { onDone(false) }
        } catch (_: LinkageError) {
            main.post { onDone(false) }
        }
    }
}
