package com.aynuaio.www.pickup

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

enum class TaobaoFailure {
    AUTH_REQUIRED,
    VERIFICATION_REQUIRED,
    NEED_BIND,
    UNSUPPORTED_FORMAT,
    INVALID_EXPIRY,
    NETWORK_ERROR,
    SERVICE_UNAVAILABLE
}

sealed interface TaobaoFetchOutcome {
    data class Success(
        val code: String,
        val expiresAt: Long,
        val httpStatus: Int,
        val ret: String,
        val elapsedMs: Long
    ) : TaobaoFetchOutcome

    data class Failure(
        val kind: TaobaoFailure,
        val httpStatus: Int,
        val ret: String?,
        val elapsedMs: Long
    ) : TaobaoFetchOutcome
}

data class HttpResult(val status: Int, val body: String?, val setCookies: List<String>)

fun interface HttpTransport {
    fun get(url: String, headers: Map<String, String>): HttpResult
}

interface CookieAccess {
    fun read(url: String): String?
    fun write(url: String, setCookieLine: String)
}

/**
 * Independent implementation of IdentityCodeTest v1.2 route 2
 * (mtop.cainiao.nbpickup.identity.code.mini.app, version 1.0, H5 GET).
 *
 * GPL-3.0 test-app code was not copied. Only the externally observed request
 * shape and acceptance rules are implemented here; strict CS10 is required.
 */
class TaobaoIdentityProvider(
    private val cookies: CookieAccess,
    private val transport: HttpTransport,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val userAgent: () -> String = { DEFAULT_USER_AGENT }
) {
    fun fetch(): TaobaoFetchOutcome {
        val started = now()
        val root = "https://h5api.m.taobao.com/h5/$API/1.0/"
        val jar = parseCookieHeader(cookies.read(root))
        if (jar["cookie2"].isNullOrEmpty() || jar["unb"].isNullOrEmpty()) {
            return TaobaoFetchOutcome.Failure(TaobaoFailure.AUTH_REQUIRED, 0, null, elapsed(started))
        }

        var lastStatus = 0
        var lastRet: String? = null
        for (attempt in 0 until 2) {
            val t = now()
            val oldToken = jar["_m_h5_tk"]
            val token = oldToken?.substringBefore('_') ?: ""
            val sign = md5("$token&$t&$APP_KEY&$DATA")
            val url = root + "?appKey=$APP_KEY&t=$t&sign=$sign&data=" +
                enc(DATA) + "&api=" + enc(API) + "&v=1.0&type=originaljson&dataType=json"
            val headers = LinkedHashMap<String, String>().apply {
                put("Accept", "application/json, text/plain, */*")
                put("User-Agent", userAgent())
                val cookieHeader = cookieHeader(jar)
                if (cookieHeader.isNotEmpty()) put("Cookie", cookieHeader)
                put("Origin", "https://h5.m.taobao.com")
                put("Referer", "https://h5.m.taobao.com/")
            }
            val response = try {
                transport.get(url, headers)
            } catch (_: Exception) {
                return TaobaoFetchOutcome.Failure(TaobaoFailure.NETWORK_ERROR, 0, null, elapsed(started))
            }
            lastStatus = response.status
            for (line in response.setCookies) applySetCookie(jar, line, url)

            val parsed = try {
                response.body?.let { JsonParser.parseString(it).asJsonObject }
            } catch (_: Exception) {
                null
            }
            val retArray = parsed?.getAsJsonArray("ret")
            val rawRet = retArray?.takeIf { it.size() > 0 }?.get(0)?.takeIf { !it.isJsonNull }?.asString
            val ret = IdentityCodePolicy.safeRet(rawRet)
            lastRet = ret

            if (response.status == 200 && IdentityCodePolicy.isSuccessRet(rawRet)) {
                val model = parsed?.getAsJsonObject("data")?.getAsJsonObject("model")
                    ?: return TaobaoFetchOutcome.Failure(
                        TaobaoFailure.SERVICE_UNAVAILABLE, response.status, ret, elapsed(started)
                    )
                if (!mobileExists(model)) {
                    return TaobaoFetchOutcome.Failure(
                        TaobaoFailure.NEED_BIND, response.status, ret, elapsed(started)
                    )
                }
                val code = stringValue(model, "identityCode")
                if (!IdentityCodePolicy.isTaobaoCs10(code)) {
                    return TaobaoFetchOutcome.Failure(
                        TaobaoFailure.UNSUPPORTED_FORMAT, response.status, ret, elapsed(started)
                    )
                }
                val expireRaw = longValue(model, "expireTime")
                val expiresAt = IdentityCodePolicy.taobaoExpiry(expireRaw, now())
                if (expiresAt <= 0L) {
                    return TaobaoFetchOutcome.Failure(
                        TaobaoFailure.INVALID_EXPIRY, response.status, ret, elapsed(started)
                    )
                }
                return TaobaoFetchOutcome.Success(code!!, expiresAt, response.status, ret, elapsed(started))
            }

            val newToken = jar["_m_h5_tk"]
            val changed = !newToken.isNullOrEmpty() && newToken != oldToken
            if (attempt == 0 && response.status == 200 &&
                ret in TOKEN_RETRIES && changed
            ) {
                continue
            }
            return TaobaoFetchOutcome.Failure(
                classifyFailure(response.status, rawRet), response.status, ret, elapsed(started)
            )
        }
        return TaobaoFetchOutcome.Failure(
            TaobaoFailure.AUTH_REQUIRED, lastStatus, lastRet, elapsed(started)
        )
    }

    private fun elapsed(started: Long): Long = (now() - started).coerceAtLeast(0L)

    private fun mobileExists(model: JsonObject): Boolean {
        val element = model.get("mobileExists") ?: return true
        if (element.isJsonNull) return true
        return try {
            element.asBoolean
        } catch (_: Exception) {
            true
        }
    }

    private fun stringValue(obj: JsonObject, key: String): String? {
        val element = obj.get(key) ?: return null
        if (element.isJsonNull) return null
        return try {
            element.asString
        } catch (_: Exception) {
            null
        }
    }

    private fun longValue(obj: JsonObject, key: String): Long {
        val element = obj.get(key) ?: return 0L
        if (element.isJsonNull) return 0L
        return try {
            element.asLong
        } catch (_: Exception) {
            0L
        }
    }

    private fun applySetCookie(jar: MutableMap<String, String>, line: String, url: String) {
        val head = line.substringBefore(';')
        val index = head.indexOf('=')
        if (index <= 0) return
        val name = head.substring(0, index).trim()
        val value = head.substring(index + 1).trim()
        if (name.isEmpty()) return
        if (value.isEmpty()) jar.remove(name) else jar[name] = value
        try {
            cookies.write(url, line)
        } catch (_: Exception) {
            // WebView cookie updates are best effort; the local jar still drives this request.
        }
    }

    companion object {
        const val API = "mtop.cainiao.nbpickup.identity.code.mini.app"
        const val APP_KEY = "12574478"
        const val DATA = "{\"appName\":\"TAOBAO\",\"positionName\":\"GUOGUO\"}"
        const val MAX_BODY_BYTES = 262_144
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0.0.0 Mobile Safari/537.36"

        private val TOKEN_RETRIES = setOf(
            "FAIL_SYS_TOKEN_EMPTY",
            "FAIL_SYS_TOKEN_EXPIRED",
            "FAIL_SYS_TOKEN_EXOIRED",
            "FAIL_SYS_TOKEN_ILLEGAL"
        )

        fun parseCookieHeader(raw: String?): LinkedHashMap<String, String> {
            val map = LinkedHashMap<String, String>()
            if (raw.isNullOrEmpty()) return map
            for (part in raw.split(';')) {
                val index = part.indexOf('=')
                if (index > 0) {
                    map[part.substring(0, index).trim()] = part.substring(index + 1).trim()
                }
            }
            return map
        }

        fun cookieHeader(jar: Map<String, String>): String =
            jar.entries.joinToString("; ") { "${it.key}=${it.value}" }

        fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

        fun md5(value: String): String {
            val digest = MessageDigest.getInstance("MD5").digest(value.toByteArray(StandardCharsets.UTF_8))
            val builder = StringBuilder(digest.size * 2)
            for (b in digest) builder.append(String.format(Locale.ROOT, "%02x", b.toInt() and 0xff))
            return builder.toString()
        }

        fun classifyFailure(status: Int, rawRet: String?): TaobaoFailure {
            if (status != 200) return TaobaoFailure.SERVICE_UNAVAILABLE
            val statusCode = rawRet?.substringBefore("::")?.uppercase(Locale.ROOT).orEmpty()
            if (statusCode in TOKEN_RETRIES ||
                statusCode.startsWith("FAIL_SYS_SESSION") ||
                statusCode.startsWith("FAIL_SYS_LOGIN") ||
                statusCode.startsWith("FAIL_SYS_SID")
            ) return TaobaoFailure.AUTH_REQUIRED
            if (statusCode.contains("VALIDATE") || statusCode.contains("CAPTCHA") ||
                statusCode.contains("RISK") || statusCode.contains("RGV587") ||
                statusCode.contains("ILLEGAL_ACCESS")
            ) return TaobaoFailure.VERIFICATION_REQUIRED
            return TaobaoFailure.SERVICE_UNAVAILABLE
        }
    }
}

/** Strict HTTPS transport: no redirects, bounded body, system TLS validation. */
object HttpsHttpTransport : HttpTransport {
    override fun get(url: String, headers: Map<String, String>): HttpResult {
        val parsed = URL(url)
        require(parsed.protocol == "https") { "https required" }
        require(parsed.host == "h5api.m.taobao.com") { "unexpected host" }
        val connection = (parsed.openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 15_000
            instanceFollowRedirects = false
            requestMethod = "GET"
            for ((key, value) in headers) setRequestProperty(key, value)
        }
        try {
            val status = connection.responseCode
            val setCookies = ArrayList<String>()
            for ((key, values) in connection.headerFields) {
                if (key != null && key.equals("Set-Cookie", ignoreCase = true) && values != null) {
                    setCookies.addAll(values)
                }
            }
            val stream: InputStream? = if (status >= 400) connection.errorStream else connection.inputStream
            val body = stream?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > TaobaoIdentityProvider.MAX_BODY_BYTES) {
                        throw java.io.IOException("response too large")
                    }
                    out.write(buffer, 0, count)
                }
                out.toString("UTF-8")
            }
            return HttpResult(status, body, setCookies)
        } finally {
            connection.disconnect()
        }
    }
}
