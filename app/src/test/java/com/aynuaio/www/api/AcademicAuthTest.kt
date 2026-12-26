package com.aynuaio.www.api

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AcademicAuthTest {
    @Test fun recognizesLoginForm() {
        val html = """<input value="one" name="execution"><input id='pwdEncryptSalt' value='two'>"""
        assertEquals("one", AcademicAuth.field(html, "execution"))
        assertEquals("two", AcademicAuth.field(html, "pwdEncryptSalt"))
        assertEquals("", AcademicAuth.field(html, "lt"))
    }

    @Test fun requiresTicketForExpectedService() {
        val service = "https://school.example/app?login=true".toHttpUrl()
        fun accepts(url: String) = AcademicAuth.issuedFor(url.toHttpUrl(), service)
        assertTrue(accepts("$service&ticket=ST-example"))
        assertFalse(accepts(service.toString()))
        assertFalse(accepts("https://school.example/app?ticket=ST-example"))
        assertFalse(accepts("https://other.example/app?login=true&ticket=ST-example"))
        assertFalse(accepts("https://school.example/other?login=true&ticket=ST-example"))
    }

    @Test fun gatewayAndAcademicLoginUseSeparateServices() {
        assertTrue(AcademicAuth.login.isHttps)
        assertEquals("https://nginx.aynu.edu.cn/wengine-auth/login?cas_login=true", AcademicAuth.login.queryParameter("service"))
        assertTrue(AcademicAuth.academicLogin.isHttps)
        assertEquals("http://jwglxt.aynu.edu.cn/caslogin", AcademicAuth.academicLogin.queryParameter("service"))
        assertTrue(AcademicAuth.issuedFor("http://jwglxt.aynu.edu.cn/caslogin?ticket=ST-example".toHttpUrl(), AcademicAuth.service))
        assertFalse(AcademicAuth.issuedFor(AcademicAuth.login, AcademicAuth.service))
    }

    @Test fun passwordFlowDoesNotMixFieldsFromQrForm() {
        val html = """<form><input name="execution" value="qr"></form>
            <form><input name="execution" value="password"><input name="cllt" value="userNameLogin">
            <input id="pwdEncryptSalt" value="salt"></form>"""
        assertEquals("password", AcademicAuth.field(AcademicAuth.passwordForm(html), "execution"))
    }

    @Test fun distinguishesVerificationFromWrongPassword() {
        assertTrue(AcademicAuth.loginError("""<span id="showErrorTip">需要验证码</span>""").contains("安全验证"))
        assertTrue(AcademicAuth.loginError("""<span id="showErrorTip">密码错误</span>""").contains("未接受学号或密码"))
    }

    @Test fun parses401WithoutEchoingPersonalInformation() {
        val html = """<img alt="验证码错误"><div id="formErrorTip">
            <span id="showErrorTip">用户 example 密码错误</span></div>"""
        val result = AcademicAuth.loginError(html, 401)
        assertTrue(result.contains("未接受学号或密码"))
        assertFalse(result.contains("example"))
        assertFalse(result.contains("安全验证"))
    }

    @Test fun handles401ChallengesAndUnknownErrors() {
        assertTrue(AcademicAuth.loginError("""<div id='captchaErrorTip'>请完成滑块验证</div>""", 401).contains("安全验证"))
        assertTrue(AcademicAuth.loginError("""<span id="pwdErrorTip">账号已锁定</span>""", 401).contains("暂停重试"))
        assertTrue(AcademicAuth.loginError("""<img alt="验证码错误">""", 401).contains("未说明具体原因"))
        assertTrue(AcademicAuth.loginError("", 429).contains("过于频繁"))
    }

    private fun simulateFlow(academicGranted: Boolean) = runBlocking {
        val gateway = "https://nginx.aynu.edu.cn/wengine-auth/login?cas_login=true&ticket=ST-gateway"
        val form = """<form><input id="pwdEncryptSalt" value="1234567890123456">
            <input name="cllt" value="userNameLogin"><input name="execution" value="example"></form>"""
        var step = 0
        val client = OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            val request = chain.request()
            assertTrue(request.url.isHttps)
            assertEquals(if (step == 1) "POST" else "GET", request.method)
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body("".toResponseBody())
            when (step++) {
                0 -> {
                    assertEquals(AcademicAuth.login, request.url)
                    response.body(form.toResponseBody())
                }
                1 -> {
                    assertEquals(AcademicAuth.login, request.url)
                    response.code(302).header("Location", gateway)
                }
                2 -> {
                    assertEquals(gateway, request.url.toString())
                    response.code(302).header("Location", "http://jwglxt.aynu.edu.cn/")
                }
                3 -> {
                    assertEquals(AcademicAuth.academicLogin, request.url)
                    if (academicGranted) response.code(302).header("Location", "http://jwglxt.aynu.edu.cn/caslogin?ticket=ST-academic")
                    else response.body(form.toResponseBody())
                }
                else -> error("Unexpected request")
            }
            response.build()
        }.build()
        val verified = AcademicAuth.authenticate(client, "synthetic", "fixture")
        assertEquals(4, step)
        verified
    }

    @Test fun onePasswordSubmissionThenAcademicTicket() {
        assertTrue(simulateFlow(true))
    }

    @Test(expected = AcademicAuth.Failure::class)
    fun gatewayAloneCannotBind() {
        simulateFlow(false)
    }

    @Test fun mobileCaptchaDependsOnServerFlagNotPlaceholder() {
        assertTrue(AcademicAuth.loginError("""var needCaptcha = "true";""", 401).contains("安全验证"))
        assertTrue(AcademicAuth.loginError("""var needCaptcha = ""; <div id="sliderCaptchaDiv"></div>""", 401).contains("未说明"))
        assertTrue(AcademicAuth.loginError("""<input id="pwdEncryptSalt">""", 401).contains("返回登录表单"))
    }
}
