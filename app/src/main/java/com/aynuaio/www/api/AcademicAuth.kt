package com.aynuaio.www.api

import android.content.Context
import android.webkit.WebSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 每次绑定都使用新的临时会话，只有统一认证为教务系统签发票据才允许绑定。 */
internal object AcademicAuth {
    private const val CAS = "https://authserver.aynu.edu.cn/authserver/login"
    // 学校注册的 service 标识使用 http，但不会跟随签发票据后的跳转。
    internal val service = "http://jwglxt.aynu.edu.cn/caslogin".toHttpUrl()
    private val gateway = "https://nginx.aynu.edu.cn/wengine-auth/login?cas_login=true".toHttpUrl()
    private fun loginFor(target: HttpUrl) =
        CAS.toHttpUrl().newBuilder().addQueryParameter("service", target.toString()).build()

    internal val login = loginFor(gateway)
    internal val academicLogin = loginFor(service)

    internal fun pageRequest(url: HttpUrl): Request.Builder = Request.Builder().url(url)
        .header("Accept-Language", "zh-CN,zh;q=0.9")
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")

    class Failure(val reason: String) : Exception(reason)

    private class Session : CookieJar {
        private val cookies = mutableListOf<Cookie>()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (!url.isHttps) return
            for (cookie in cookies) {
                this.cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
                this.cookies.add(cookie)
            }
        }
        override fun loadForRequest(url: HttpUrl) = cookies.filter {
            url.isHttps && it.matches(url) && it.expiresAt > System.currentTimeMillis()
        }
    }

    private fun encodePassword(password: String, salt: String): String {
        val random = SecureRandom()
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        fun randomText(size: Int) = CharArray(size) { alphabet[random.nextInt(alphabet.length)] }.concatToString()
        val prefix = randomText(64)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(salt.toByteArray(), "AES"),
            IvParameterSpec(randomText(16).toByteArray()))
        return Base64.getEncoder().encodeToString(cipher.doFinal((prefix + password).toByteArray()))
    }

    internal fun field(page: String, name: String): String {
        val tag = Regex("""<input\b[^>]*\b(?:name|id)\s*=\s*["']$name["'][^>]*>""", RegexOption.IGNORE_CASE)
            .find(page)?.value ?: return ""
        return Regex("""\bvalue\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
            .find(tag)?.groupValues?.get(1).orEmpty().replace("&amp;", "&")
    }

    internal fun issuedFor(url: HttpUrl, service: HttpUrl): Boolean =
        url.scheme == service.scheme && url.host == service.host && url.port == service.port &&
            url.encodedPath == service.encodedPath && !url.queryParameter("ticket").isNullOrBlank() &&
            service.queryParameterNames.all { url.queryParameter(it) == service.queryParameter(it) }

    // 学校按客户端类型分别下发桌面端和手机端登录页。整个临时会话保持一致。
    internal fun schoolClient(context: Context): OkHttpClient {
        val agent = runCatching { WebSettings.getDefaultUserAgent(context.applicationContext) }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: "aynu-aio (Android; Mobile)"
        return SharedHttpClient.base.newBuilder().cookieJar(Session()).followRedirects(false)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder().header("User-Agent", agent).build()
                chain.proceed(request)
            }
            .retryOnConnectionFailure(false).callTimeout(20, TimeUnit.SECONDS).build()
    }

    suspend fun verify(context: Context, id: String, password: String): Boolean = withContext(Dispatchers.IO) {
        if (!id.matches(Regex("[0-9]{8,14}")) || password.isBlank()) return@withContext false
        authenticate(schoolClient(context), id, password)
    }

    internal suspend fun authenticate(client: OkHttpClient, id: String, password: String): Boolean {
        require(!client.followRedirects)
        val html = client.newCall(pageRequest(login).build()).executeCancellable { response ->
            if (!response.isSuccessful) throw Failure("学校登录页无法打开（HTTP "+response.code+"）")
            response.body?.string().orEmpty()
        }
        if (needsChallenge(html)) throw Failure(CHALLENGE)
        val page = passwordForm(html)
        val salt = field(page, "pwdEncryptSalt").trim()
        val execution = field(page, "execution")
        if (salt.length != 16 || execution.isBlank()) throw Failure("未找到统一认证密码表单，请检查校园网连接")
        val form = FormBody.Builder().add("username", id).add("password", encodePassword(password, salt))
            .add("captcha", "").add("lt", field(page, "lt")).add("execution", execution)
            .add("_eventId", "submit").add("rmShown", "1").add("dllt", "generalLogin")
            .add("cllt", "userNameLogin").build()
        delay(200) // 避免紧接着获取表单提交认证。
        val request = pageRequest(login).post(form).header("Referer", login.toString())
            .header("Origin", "https://authserver.aynu.edu.cn").build()
        // 密码只提交一次。校方网关票据仅用于建立会话，不能据此直接绑定学号。
        val exchange = client.newCall(request).executeCancellable { response ->
            val target = response.header("Location")?.let(login::resolve)
            when {
                response.isRedirect && target != null && issuedFor(target, gateway) -> target
                response.isRedirect -> throw Failure("统一认证未签发学校网关票据")
                else -> throw Failure(loginError(response.body?.string().orEmpty(), response.code))
            }
        }
        client.newCall(pageRequest(exchange).build()).executeCancellable { response ->
            if (!response.isSuccessful && !response.isRedirect) {
                throw Failure("学校网关会话建立失败（HTTP ${response.code}）")
            }
        }

        // 沿用本次 CAS 会话向教务申请独立票据，不跟随明文回调或访问教务数据。
        return client.newCall(pageRequest(academicLogin).build()).executeCancellable { response ->
            val target = response.header("Location")?.let(academicLogin::resolve)
            if (!response.isRedirect || target == null || !issuedFor(target, service)) {
                throw Failure("学校网关已认证，但教务未签发登录票据（HTTP ${response.code}）")
            }
            true
        }
    }

    internal fun passwordForm(html: String): String =
        Regex("""<form\b[^>]*>.*?</form>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(html).map { it.value }
            .firstOrNull { field(it, "pwdEncryptSalt").isNotEmpty() && field(it, "cllt") == "userNameLogin" }
            ?: html

    // CAS 也会用 401 返回包含错误原因的完整登录页。只识别提示区域，不回显响应或用户输入。
    private val errorTag = Regex(
        """<(span|div|p)\b[^>]*\bid\s*=\s*["'](?:showErrorTip|formErrorTip|pwdErrorTip|nameErrorTip|captchaErrorTip|showWarnTip)["'][^>]*>(.*?)</\1\s*>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    private const val CHALLENGE = "学校要求安全验证，请先在学校统一认证平台完成验证，再回来绑定"

    private fun needsChallenge(html: String) =
        Regex("""\bneedCaptcha\s*=\s*["']?(?:true|1)["']?\s*[;,]""", RegexOption.IGNORE_CASE).containsMatchIn(html)

    internal fun loginError(html: String, code: Int = 200): String {
        if (code == 429) return "验证过于频繁，请稍后重试"
        if (code >= 500) return "学校统一认证服务异常（HTTP $code），请稍后重试"
        val hint = errorTag.findAll(html).map {
            it.groupValues[2].replace(Regex("<[^>]*>"), " ").replace("&nbsp;", " ")
                .replace(Regex("""\s+"""), " ").trim()
        }.filterNot { it in setOf("图形验证码 刷新", "短信验证码 获取验证码", "验证码 刷新") }
            .joinToString(" ")
        return when {
            "锁定" in hint || "冻结" in hint ->
                "学校账号已锁定，请暂停重试并在学校统一认证平台处理"
            "验证码" in hint || "滑块" in hint || "安全验证" in hint || "动态码" in hint -> CHALLENGE
            "过期" in hint || "restoring the flow execution" in html ->
                "登录页面已过期，请重新验证"
            "密码" in hint || "用户名" in hint || "账号错误" in hint ->
                "学校未接受学号或密码，请确认使用学校统一身份认证密码"
            needsChallenge(html) -> CHALLENGE
            code == 401 -> {
                val kind = when {
                    html.isBlank() -> "空响应"
                    hint.isNotBlank() -> "其他认证提示"
                    "pwdEncryptSalt" in html -> "返回登录表单"
                    html.trimStart().startsWith("{") -> "服务响应"
                    else -> "其他页面"
                }
                "认证未通过（401，$kind），学校未说明具体原因。可能需要验证码，请先到学校官网完成验证并登录。"
            }
            code == 403 -> "学校拒绝访问教务系统（403），请确认账号权限"
            code !in 200..299 -> "统一认证请求失败（HTTP $code）"
            else -> "学校未签发教务票据，请在统一认证平台检查账号或完成安全验证"
        }
    }
}
