package com.aynuaio.www.pickup

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/** Strict HTTPS origin, redirect, deep-link and redaction policy for pickup identity. */
object IdentityUrlPolicy {
    enum class Action { ALLOW, HTTPS_UPGRADE, IGNORE_SCHEME, BLOCK }

    const val PDD_LOGIN_URL = "https://m.pinduoduo.net/login.html"
    const val PDD_ENTRY_URL = "https://m.pinduoduo.net/mdkd/package?tab=ID_CODE"
    const val PDD_IDENTITY_APP_LINK = "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE"
    const val PDD_QR_SCAN_APP_LINK = "pinduoduo://com.xunmeng.pinduoduo/qr_scan.html?show_album_button=true"
    const val PDD_PACKAGE = "com.xunmeng.pinduoduo"
    const val TAOBAO_LOGIN_URL = "https://login.m.taobao.com/login.htm"

    private val TAOBAO_HOSTS = listOf("taobao.com", "cainiao.com", "tmall.com", "alipay.com")
    private val TAOBAO_EXACT_HOSTS = setOf("pass.fliggy.com", "pass.alitrip.com")

    private val TAOBAO_LOGOUT_SITES = listOf(
        "taobao.com", "cainiao.com", "tmall.com", "alipay.com", "fliggy.com", "alitrip.com"
    )
    private val PDD_LOGOUT_SITES = listOf("pinduoduo.net", "pinduoduo.com", "yangkeduo.com")

    private val PDD_APP_BUNDLE = Regex("^/mdkd/mdkd/_next/static/chunks/pages/_app-[0-9a-f]+\\.js$")
    private val PDD_CHUNK = Regex("^/mdkd/mdkd/_next/static/chunks/[0-9]+-[0-9a-f]+\\.js$")
    private val PDD_IMMUTABLE_JS = Regex("^/mdkd/mdkd/_next/static/chunks/.+(?:[-.])[0-9a-f]+\\.js$")
    private val PDD_IMMUTABLE_CSS = Regex("^/mdkd/mdkd/_next/static/css/(?:.+[-.])?[0-9a-f]+\\.css$")
    private val PDD_REFRESH_CHUNK = Regex("^/mdkd/mdkd/_next/static/chunks/(?:1235|8173)-[0-9a-f]+\\.js$")

    fun taobaoLogoutSites(): List<String> = TAOBAO_LOGOUT_SITES
    fun pddLogoutSites(): List<String> = PDD_LOGOUT_SITES

    fun taobaoAction(raw: String?): Action {
        if (raw == "about:blank") return Action.ALLOW
        val uri = parse(raw) ?: return Action.BLOCK
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return Action.BLOCK
        if (scheme != "https" && scheme != "http") {
            return if (isDangerousScheme(scheme)) Action.BLOCK else Action.IGNORE_SCHEME
        }
        if (uri.rawUserInfo != null) return Action.BLOCK
        val host = uri.host?.lowercase(Locale.ROOT) ?: return Action.BLOCK
        if (!trustedTaobaoHost(host)) return Action.BLOCK
        val port = uri.port
        if (scheme == "https") {
            if (port != -1 && port != 443) return Action.BLOCK
            return Action.ALLOW
        }
        if (port != -1 && port != 80) return Action.BLOCK
        return Action.HTTPS_UPGRADE
    }

    fun pddAction(raw: String?): Action {
        if (raw == "about:blank") return Action.ALLOW
        val uri = parse(raw) ?: return Action.BLOCK
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return Action.BLOCK
        if (scheme != "https" && scheme != "http") {
            return if (isDangerousScheme(scheme)) Action.BLOCK else Action.IGNORE_SCHEME
        }
        if (scheme != "https") return Action.BLOCK
        if (uri.rawUserInfo != null) return Action.BLOCK
        if (uri.host?.lowercase(Locale.ROOT) != "m.pinduoduo.net") return Action.BLOCK
        if (uri.port != -1 && uri.port != 443) return Action.BLOCK
        return Action.ALLOW
    }

    fun isOfficialPddAppLink(raw: String?): Boolean =
        raw == PDD_IDENTITY_APP_LINK || raw == PDD_QR_SCAN_APP_LINK

    /** Scheme + host only; never path, query, fragment or user info. */
    fun safeLocation(raw: String?): String {
        return try {
            val uri = URI(raw ?: return "未知")
            val scheme = uri.scheme
            val host = uri.host
            if ((scheme.equals("https", true) || scheme.equals("http", true)) &&
                host != null && Regex("^[A-Za-z0-9.-]{1,253}$").matches(host)
            ) {
                "${scheme.lowercase(Locale.ROOT)}://${host.lowercase(Locale.ROOT)}"
            } else if (scheme != null && Regex("^[a-zA-Z][a-zA-Z0-9+.-]{0,24}$").matches(scheme)) {
                "${scheme.lowercase(Locale.ROOT)}:"
            } else "未知"
        } catch (_: Exception) {
            "未知"
        }
    }

    fun isPddHost(raw: String?): Boolean {
        val uri = parse(raw) ?: return false
        return uri.scheme.equals("https", true) && uri.rawUserInfo == null &&
            uri.host.equals("m.pinduoduo.net", true) && (uri.port == -1 || uri.port == 443)
    }

    fun isPddLoginUrl(raw: String?): Boolean = isPddHost(raw) && parse(raw)?.path == "/login.html"
    fun isPddVerificationUrl(raw: String?): Boolean {
        if (!isPddHost(raw)) return false
        return parse(raw)?.path in setOf("/psnl_verification.html", "/login_verification.html", "/login_verification_owner.html")
    }
    fun isPddHomeRedirect(raw: String?): Boolean {
        if (!isPddHost(raw)) return false
        return parse(raw)?.path in setOf("/", "/index.html")
    }
    fun isPddIdentityUrl(raw: String?): Boolean {
        if (!isPddHost(raw)) return false
        return parse(raw)?.path == "/mdkd/package"
    }

    fun isPddAppBundleUrl(raw: String?): Boolean = pddStaticAssetUri(raw)?.path?.let { PDD_APP_BUNDLE.matches(it) } == true
    fun pddRefreshPart(raw: String?): String? {
        val path = pddStaticAssetUri(raw)?.path ?: return null
        return if (PDD_REFRESH_CHUNK.matches(path)) "identity" else null
    }
    fun isPddNumericChunkUrl(raw: String?): Boolean = pddStaticAssetUri(raw)?.path?.let { PDD_CHUNK.matches(it) } == true
    fun isPddImmutableStaticAssetUrl(raw: String?): Boolean {
        val path = pddStaticAssetUri(raw)?.path ?: return false
        if (path.contains("..") || isPddAppBundleUrl(raw) || pddRefreshPart(raw) != null || isPddNumericChunkUrl(raw)) return false
        return PDD_IMMUTABLE_JS.matches(path) || PDD_IMMUTABLE_CSS.matches(path)
    }
    fun isCssAsset(raw: String?): Boolean = parse(raw)?.path?.endsWith(".css") == true

    private fun pddStaticAssetUri(raw: String?): URI? {
        val uri = parse(raw) ?: return null
        if (!uri.scheme.equals("https", true)) return null
        if (uri.rawUserInfo != null) return null
        if (uri.host?.lowercase(Locale.ROOT) != "pfile.pddpic.com") return null
        if (uri.port != -1 && uri.port != 443) return null
        return uri
    }

    private fun isDangerousScheme(scheme: String): Boolean =
        scheme in setOf("file", "content", "javascript", "data", "vbscript", "blob", "intent", "android-app")

    private fun trustedTaobaoHost(host: String): Boolean {
        if (host in TAOBAO_EXACT_HOSTS) return true
        return TAOBAO_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    private fun parse(raw: String?): URI? {
        if (raw.isNullOrEmpty() || raw.length > 8192) return null
        for (ch in raw) {
            if (ch.isISOControl() || ch.isWhitespace() || ch == '\\') return null
        }
        return try {
            URI(raw)
        } catch (_: URISyntaxException) {
            null
        }
    }
}
