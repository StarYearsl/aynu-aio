package com.aynuaio.www.utils

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.alipay.sdk.app.PayTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URLEncoder

sealed interface AlipayPayResult {
    /** 9000：支付宝客户端返回支付成功（仍须以服务端查单为准） */
    data object Success : AlipayPayResult

    /** 8000 / 6004：结果确认中，需要轮询服务端 */
    data object Confirming : AlipayPayResult

    /** 6001：用户中途取消 */
    data object Cancelled : AlipayPayResult

    /** 其他错误 */
    data class Failed(val status: String, val message: String) : AlipayPayResult
}

/**
 * 支付宝原生 SDK 桥接封装。
 */
object UjingAlipayBridge {

    private const val ALIPAY_PACKAGE = PaymentUrlPolicy.ALIPAY_PACKAGE

    /**
     * 校验外部浏览器/H5 支付地址：仅允许受信任支付域的 `https://` 地址，
     * 拒绝明文 HTTP、任意域名/端口、userinfo 以及非 HTTP(S) scheme。
     */
    internal fun isSafeExternalHttpUrl(rawUrl: String): Boolean =
        PaymentUrlPolicy.isTrustedHttpsPayUrl(rawUrl)

    /**
     * 校验 `intent://` URI 是否仅指向支付宝且目标地址在支付白名单内（纯函数，可直接单测）。
     */
    internal fun isSafeAlipayIntentUri(rawUri: String): Boolean =
        PaymentUrlPolicy.isTrustedAlipayIntentUri(rawUri)

    fun isAlipayInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(ALIPAY_PACKAGE, 0)
        true
    }.getOrDefault(false)

    suspend fun pay(activity: Activity, orderInfo: String): AlipayPayResult = withContext(Dispatchers.IO) {
        try {
            val resultMap: Map<String, String> = PayTask(activity).payV2(orderInfo, true)
            val status = resultMap["resultStatus"].orEmpty()
            val memo = resultMap["memo"].orEmpty()
            AppLogger.i("ALIPAY payV2 resultStatus=$status")
            when (status) {
                "9000" -> AlipayPayResult.Success
                "8000", "6004" -> AlipayPayResult.Confirming
                "6001" -> AlipayPayResult.Cancelled
                else -> AlipayPayResult.Failed(
                    status = status,
                    message = memo.ifBlank { "支付宝支付未完成（状态码 $status）" }
                )
            }
        } catch (e: Exception) {
            AppLogger.e("ALIPAY payV2 异常", e)
            AlipayPayResult.Failed("EX", e.message ?: "无法调起支付宝")
        }
    }

    /**
     * 构造支付宝当面付客户端容器 scheme：
     * - 已通过白名单校验的 `alipays://` / `intent://` 才原样返回；
     * - 仅受信任 `https://` H5 收银台地址按官方 `appId=20000067` 包裹拉起支付宝内置浏览器。
     * 不合法目标返回 null，调用方必须拒绝打开。
     */
    internal fun buildAlipayF2FSchemeUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.startsWith("alipays://", ignoreCase = true)) {
            return trimmed.takeIf { PaymentUrlPolicy.isTrustedAlipaysUri(it) }
        }
        if (trimmed.startsWith("intent://", ignoreCase = true)) {
            return trimmed.takeIf { PaymentUrlPolicy.isTrustedAlipayIntentUri(it) }
        }
        if (!PaymentUrlPolicy.isTrustedHttpsPayUrl(trimmed)) return null
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        return "alipays://platformapi/startapp?appId=20000067&url=$encoded"
    }

    /**
     * 拉起支付宝当面付（`alipayF2F`）：优先通过 `alipays://platformapi/startapp?appId=20000067&url=...`
     * 打开支付宝客户端收银台，未安装或失败时降级系统浏览器打开 H5（`startAppOrH5`）。
     */
    fun openAlipayF2F(context: Context, rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false

        if (trimmed.startsWith("intent://", ignoreCase = true)) {
            if (!isSafeAlipayIntentUri(trimmed)) {
                AppLogger.w("ALIPAY_F2F 已拦截不安全的 intent:// URI")
                return false
            }
            val ok = runCatching {
                val intent = Intent.parseUri(trimmed, Intent.URI_INTENT_SCHEME).apply {
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    component = null
                    selector = null
                }
                if (intent.action != null && intent.action != Intent.ACTION_VIEW) {
                    return@runCatching false
                }
                val pkg = intent.`package`
                if (pkg != null && pkg != ALIPAY_PACKAGE) return@runCatching false
                if (!isSafeAlipayIntentUri(trimmed)) return@runCatching false
                intent.action = Intent.ACTION_VIEW
                intent.setPackage(ALIPAY_PACKAGE)
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (ok) {
                AppLogger.i("ALIPAY_F2F 已通过 intent:// 拉起")
                return true
            }
        }

        val schemeUrl = buildAlipayF2FSchemeUrl(trimmed)
        if (schemeUrl == null) {
            AppLogger.w("ALIPAY_F2F 已拦截不受信任的支付目标")
            return false
        }
        if (schemeUrl.startsWith("alipays://", ignoreCase = true)) {
            val openedByPackage = runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(schemeUrl))
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .setPackage(ALIPAY_PACKAGE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (openedByPackage) {
                AppLogger.i("ALIPAY_F2F 已拉起支付宝客户端 (20000067)")
                return true
            }
        }

        if (isSafeExternalHttpUrl(trimmed)) {
            val h5Ok = openExternalPayUrl(context, trimmed)
            AppLogger.i("ALIPAY_F2F 降级 H5 打开 result=$h5Ok")
            return h5Ok
        }
        return false
    }

    fun openExternalPayUrl(context: Context, url: String): Boolean {
        val trimmed = url.trim()
        if (!isSafeExternalHttpUrl(trimmed)) {
            AppLogger.w("ALIPAY 已拦截非 HTTP(S) 外部支付链接")
            return false
        }
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed))
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
