package com.aynuaio.www.pickup

import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.webkit.WebViewFeature
import androidx.webkit.WebStorageCompat
import java.util.concurrent.Executor

/**
 * Per-site logout via AndroidX WebKit. Never calls global CookieManager.removeAllCookies()
 * and never reads cookie values. When the feature is unavailable the caller must report
 * the limitation instead of clearing another platform's session.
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
}
