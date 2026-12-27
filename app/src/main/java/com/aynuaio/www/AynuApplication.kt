package com.aynuaio.www

import android.app.Application
import com.aynuaio.www.api.NetworkModule
import com.aynuaio.www.pickup.PddQrTempStore
import com.aynuaio.www.utils.AppLogger
import com.aynuaio.www.utils.PrefsHelper

/**
 * 全局应用入口：确保进程被系统回收后从任意 Activity（如 QrScannerActivity）重建时，
 * AppLogger、PrefsHelper 与已登录会话均已完成初始化。
 */
class AynuApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLogger.init(this)
        AppLogger.installCrashHandler(this)
        PrefsHelper.init(this)
        if (PrefsHelper.isLoggedIn) {
            NetworkModule.restoreFromPrefs()
        }
        Thread {
            val cleaned = runCatching { PddQrTempStore(this).cleanupStaleOnStartup() }.getOrDefault(false)
            if (!cleaned) AppLogger.w("临时取件二维码清理未完成，将在下次保存或启动时重试")
        }.start()
    }
}
