package com.aynuaio.www.pickup

import org.junit.Assert.*
import org.junit.Test

class TaobaoIdentityProviderTest {
    private val syntheticCode = "CS101234567890ABCDEF"
    private var clock = 1_800_000_000_000L
    private val now: () -> Long = { clock }

    private class FakeCookies(initial: Map<String, String>) : CookieAccess {
        val jar = LinkedHashMap<String, String>()
        val written = ArrayList<String>()
        init { jar.putAll(initial) }
        override fun read(url: String): String = jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
        override fun write(url: String, setCookieLine: String) {
            written.add(setCookieLine)
            val head = setCookieLine.substringBefore(';')
            val i = head.indexOf('=')
            if (i > 0) {
                val name = head.substring(0, i).trim()
                val value = head.substring(i + 1).trim()
                if (value.isEmpty()) jar.remove(name) else jar[name] = value
            }
        }
    }

    private class FakeTransport(private val responses: List<Any>) : HttpTransport {
        val requests = ArrayList<Pair<String, Map<String, String>>>()
        override fun get(url: String, headers: Map<String, String>): HttpResult {
            requests.add(url to headers)
            val next = responses.getOrElse(requests.size - 1) { responses.last() }
            if (next is Exception) throw next
            return next as HttpResult
        }
    }

    private fun successBody(code: String = syntheticCode, expire: Long = 600, mobile: Boolean = true): String =
        """{"ret":["SUCCESS::调用成功"],"data":{"model":{"identityCode":"$code","expireTime":$expire,"mobileExists":$mobile}}}"""

    private fun provider(cookies: FakeCookies, transport: FakeTransport) =
        TaobaoIdentityProvider(cookies, transport, now, { "TestUA/1.0" })

    @Test fun buildsVerifiedRoute2RequestAndAcceptsCs10() {
        val cookies = FakeCookies(mapOf("cookie2" to "c-value", "unb" to "12345", "_m_h5_tk" to "tok_999"))
        val transport = FakeTransport(listOf(HttpResult(200, successBody(), emptyList())))
        val outcome = provider(cookies, transport).fetch()
        assertTrue(outcome is TaobaoFetchOutcome.Success)
        outcome as TaobaoFetchOutcome.Success
        assertEquals(syntheticCode, outcome.code)
        assertEquals(clock + 600_000L, outcome.expiresAt)
        assertEquals(200, outcome.httpStatus)
        assertEquals("SUCCESS", outcome.ret)

        val (url, headers) = transport.requests.single()
        val expectedSign = TaobaoIdentityProvider.md5("tok&$clock&12574478&${TaobaoIdentityProvider.DATA}")
        assertTrue(url.startsWith("https://h5api.m.taobao.com/h5/${TaobaoIdentityProvider.API}/1.0/?"))
        assertTrue(url.contains("appKey=12574478"))
        assertTrue(url.contains("t=$clock"))
        assertTrue(url.contains("sign=$expectedSign"))
        assertTrue(url.contains("data=" + TaobaoIdentityProvider.enc(TaobaoIdentityProvider.DATA)))
        assertTrue(url.contains("api=" + TaobaoIdentityProvider.enc(TaobaoIdentityProvider.API)))
        assertTrue(url.contains("v=1.0"))
        assertTrue(url.contains("type=originaljson"))
        assertTrue(url.contains("dataType=json"))
        assertEquals("TestUA/1.0", headers["User-Agent"])
        assertEquals("https://h5.m.taobao.com", headers["Origin"])
        assertEquals("https://h5.m.taobao.com/", headers["Referer"])
        assertTrue(headers["Cookie"]!!.contains("cookie2=c-value"))
        assertTrue(headers["Cookie"]!!.contains("unb=12345"))
        assertTrue(headers["Cookie"]!!.contains("_m_h5_tk=tok_999"))
    }

    @Test fun retriesOnceOnlyWhenSessionTokenActuallyChanges() {
        val cookies = FakeCookies(mapOf("cookie2" to "c", "unb" to "1", "_m_h5_tk" to "old_1"))
        val transport = FakeTransport(listOf(
            HttpResult(200, """{"ret":["FAIL_SYS_TOKEN_EXPIRED::令牌过期"]}""", listOf("_m_h5_tk=new_2; Path=/; HttpOnly", "x5sec=abc; Path=/")),
            HttpResult(200, successBody(), emptyList())
        ))
        val outcome = provider(cookies, transport).fetch()
        assertTrue(outcome is TaobaoFetchOutcome.Success)
        assertEquals(2, transport.requests.size)
        val secondSign = TaobaoIdentityProvider.md5("new&$clock&12574478&${TaobaoIdentityProvider.DATA}")
        assertTrue(transport.requests[1].first.contains("sign=$secondSign"))
        assertTrue(transport.requests[1].second["Cookie"]!!.contains("_m_h5_tk=new_2"))
        assertTrue(transport.requests[1].second["Cookie"]!!.contains("x5sec=abc"))
        assertEquals(2, cookies.written.size)
    }

    @Test fun tokenFailureWithoutCookieChangeDoesNotRetry() {
        val cookies = FakeCookies(mapOf("cookie2" to "c", "unb" to "1", "_m_h5_tk" to "old_1"))
        val transport = FakeTransport(listOf(HttpResult(200, """{"ret":["FAIL_SYS_TOKEN_EMPTY::token"]}""", emptyList())))
        val outcome = provider(cookies, transport).fetch()
        assertEquals(TaobaoFetchOutcome.Failure(TaobaoFailure.AUTH_REQUIRED, 200, "FAIL_SYS_TOKEN_EMPTY", 0), outcome)
        assertEquals(1, transport.requests.size)
    }

    @Test fun neverRetriesMoreThanOnce() {
        val cookies = FakeCookies(mapOf("cookie2" to "c", "unb" to "1", "_m_h5_tk" to "old_1"))
        val transport = FakeTransport(listOf(
            HttpResult(200, """{"ret":["FAIL_SYS_TOKEN_EXOIRED::x"]}""", listOf("_m_h5_tk=mid_2; Path=/")),
            HttpResult(200, """{"ret":["FAIL_SYS_TOKEN_ILLEGAL::x"]}""", listOf("_m_h5_tk=end_3; Path=/"))
        ))
        val outcome = provider(cookies, transport).fetch()
        assertTrue(outcome is TaobaoFetchOutcome.Failure)
        assertEquals(TaobaoFailure.AUTH_REQUIRED, (outcome as TaobaoFetchOutcome.Failure).kind)
        assertEquals(2, transport.requests.size)
    }

    @Test fun missingSessionNeverSendsNetworkRequest() {
        val cookies = FakeCookies(mapOf("cookie2" to "c"))
        val transport = FakeTransport(emptyList())
        val outcome = provider(cookies, transport).fetch()
        assertEquals(TaobaoFetchOutcome.Failure(TaobaoFailure.AUTH_REQUIRED, 0, null, 0), outcome)
        assertTrue(transport.requests.isEmpty())
    }

    @Test fun rejectsNonCs10FormatsExplicitlyWithoutLoggingTheCode() {
        val cookies = FakeCookies(mapOf("cookie2" to "c", "unb" to "1"))
        val badCodes = listOf(
            "CS801234567890ABCDEF", // other prefix, 20 chars
            "CS201234567890ABCDEF", // excluded prefix, 20 chars
            "CS101234567890ABCD",   // old wrong 18-char assumption
            "CS101234567890ABCDEFG" // 21 chars
        )
        for (bad in badCodes) {
            val outcome = provider(cookies, FakeTransport(listOf(HttpResult(200, successBody(code = bad), emptyList())))).fetch()
            assertEquals("format must be rejected: ${bad.length}", TaobaoFailure.UNSUPPORTED_FORMAT, (outcome as TaobaoFetchOutcome.Failure).kind)
            val failure = outcome as TaobaoFetchOutcome.Failure
            assertEquals(200, failure.httpStatus)
            assertEquals("SUCCESS", failure.ret)
            assertFalse("failure outcome must not carry the rejected code", failure.toString().contains(bad))
            val log = IdentityCodePolicy.logLine("TAOBAO", "UNSUPPORTED_FORMAT", failure.httpStatus, failure.ret, failure.elapsedMs, false)
            assertFalse("log must not contain rejected code", log.contains(bad))
            assertFalse(log.contains("CS10"))
            assertTrue(log.contains("stage=UNSUPPORTED_FORMAT"))
        }
    }

    @Test fun rejectsMissingOrExpiredExpiryAndMissingPhoneBinding() {
        val cookies = FakeCookies(mapOf("cookie2" to "c", "unb" to "1"))
        val noExpiry = provider(cookies, FakeTransport(listOf(HttpResult(200, successBody(expire = 0), emptyList())))).fetch()
        assertEquals(TaobaoFailure.INVALID_EXPIRY, (noExpiry as TaobaoFetchOutcome.Failure).kind)
        val expired = provider(cookies, FakeTransport(listOf(HttpResult(200, successBody(expire = clock - 1000), emptyList())))).fetch()
        assertEquals(TaobaoFailure.INVALID_EXPIRY, (expired as TaobaoFetchOutcome.Failure).kind)
        val unbound = provider(cookies, FakeTransport(listOf(HttpResult(200, successBody(mobile = false), emptyList())))).fetch()
        assertEquals(TaobaoFailure.NEED_BIND, (unbound as TaobaoFetchOutcome.Failure).kind)
    }

    @Test fun classifiesVerificationNetworkAndServerFailures() {
        val cookies = FakeCookies(mapOf("cookie2" to "c", "unb" to "1"))
        val verify = provider(cookies, FakeTransport(listOf(HttpResult(200, """{"ret":["FAIL_SYS_USER_VALIDATE::需要验证"]}""", emptyList())))).fetch()
        assertEquals(TaobaoFailure.VERIFICATION_REQUIRED, (verify as TaobaoFetchOutcome.Failure).kind)
        val risk = provider(cookies, FakeTransport(listOf(HttpResult(200, """{"ret":["RGV587_ERROR::SM"]}""", emptyList())))).fetch()
        assertEquals(TaobaoFailure.VERIFICATION_REQUIRED, (risk as TaobaoFetchOutcome.Failure).kind)
        val server = provider(cookies, FakeTransport(listOf(HttpResult(503, null, emptyList())))).fetch()
        assertEquals(TaobaoFailure.SERVICE_UNAVAILABLE, (server as TaobaoFetchOutcome.Failure).kind)
        val network = provider(cookies, FakeTransport(listOf(java.io.IOException("offline")))).fetch()
        assertEquals(TaobaoFailure.NETWORK_ERROR, (network as TaobaoFetchOutcome.Failure).kind)
        val malformed = provider(cookies, FakeTransport(listOf(HttpResult(200, "<html>oops</html>", emptyList())))).fetch()
        assertEquals(TaobaoFailure.SERVICE_UNAVAILABLE, (malformed as TaobaoFetchOutcome.Failure).kind)
        val noModel = provider(cookies, FakeTransport(listOf(HttpResult(200, """{"ret":["SUCCESS::ok"],"data":{}}""", emptyList())))).fetch()
        assertEquals(TaobaoFailure.SERVICE_UNAVAILABLE, (noModel as TaobaoFetchOutcome.Failure).kind)
    }

    @Test fun cookieHelpersParseAndMerge() {
        val parsed = TaobaoIdentityProvider.parseCookieHeader(" a=1; b=two=2 ; bad; c= ")
        assertEquals(mapOf("a" to "1", "b" to "two=2", "c" to ""), parsed)
        assertEquals("a=1; b=2", TaobaoIdentityProvider.cookieHeader(linkedMapOf("a" to "1", "b" to "2")))
        assertEquals("900150983cd24fb0d6963f7d28e17f72", TaobaoIdentityProvider.md5("abc"))
    }
}
