package com.aynuaio.www.api

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class UjingApiFallbackTest {

    @Test
    fun `does not fallback on explicit business errors or network errors`() {
        assertFalse(UjingApi.shouldFallbackLegacyCaptcha(UjingApiException(429, "发送太频繁，请稍后再试")))
        assertFalse(UjingApi.shouldFallbackLegacyCaptcha(UjingApiException(400, "手机号格式不正确")))
        assertFalse(UjingApi.shouldFallbackLegacyCaptcha(UjingApiException(1001, "今日短信次数已达上限")))
        assertFalse(UjingApi.shouldFallbackLegacyCaptcha(IOException("timeout")))
    }

    @Test
    fun `falls back only on missing endpoint, server 5xx, or signature protocol failure`() {
        assertTrue(UjingApi.shouldFallbackLegacyCaptcha(UjingApiException(404, "Not Found")))
        assertTrue(UjingApi.shouldFallbackLegacyCaptcha(UjingApiException(502, "Bad Gateway")))
        assertTrue(UjingApi.shouldFallbackLegacyCaptcha(UjingApiException(403, "签名校验失败")))
        assertTrue(UjingApi.shouldFallbackLegacyCaptcha(UjingApiException(400, "invalid signature")))
    }

    @Test
    fun `formatSafeQuery masks sensitive keys case-insensitively`() {
        val safe = UjingApi.formatSafeQuery(
            linkedMapOf(
                "Mobile" to "13800138000",
                "SIGNATURE" to "abc123",
                "SessionId" to "sess-99",
                "orderId" to "12345"
            )
        )
        assertTrue(safe.contains("Mobile=***"))
        assertTrue(safe.contains("SIGNATURE=***"))
        assertTrue(safe.contains("SessionId=***"))
        assertTrue(safe.contains("orderId=12345"))
        assertFalse(safe.contains("13800138000"))
        assertFalse(safe.contains("abc123"))
        assertFalse(safe.contains("sess-99"))
    }
}
