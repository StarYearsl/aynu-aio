package com.aynuaio.www.pickup

import org.junit.Assert.*
import org.junit.Test

class IdentityCodePolicyTest {
    private val now = 1_800_000_000_000L

    @Test fun acceptsOnlyStrictCs10WithPrototypeTotalLength20() {
        // Prototype CodePolicy accepts CS + 18 alphanumeric chars (20 total);
        // strict CS10 keeps that 20-char length: "CS10" + 16 chars.
        assertEquals(20, "CS101234567890ABCDEF".length)
        assertEquals(20, "CS10ABCDEFGHIJKLMNOP".length)
        assertTrue(IdentityCodePolicy.isTaobaoCs10("CS101234567890ABCDEF"))
        assertTrue(IdentityCodePolicy.isTaobaoCs10("CS10ABCDEFGHIJKLMNOP"))
        assertTrue(IdentityCodePolicy.isTaobaoCs10("CS101234567890abcdef"))
        // Old 18-char test assumption (CS10 + 14) must be rejected.
        assertEquals(18, "CS101234567890ABCD".length)
        assertFalse(IdentityCodePolicy.isTaobaoCs10("CS101234567890ABCD"))
        assertFalse(IdentityCodePolicy.isTaobaoCs10("CS801234567890ABCDEF"))
        assertFalse(IdentityCodePolicy.isTaobaoCs10("CS201234567890ABCDEF"))
        assertFalse(IdentityCodePolicy.isTaobaoCs10("cs101234567890ABCDEF"))
        assertFalse(IdentityCodePolicy.isTaobaoCs10("CS101234567890ABCDE"))
        assertFalse(IdentityCodePolicy.isTaobaoCs10("CS101234567890ABCDEFG"))
        assertFalse(IdentityCodePolicy.isTaobaoCs10("CS101234567890ABCDE-"))
        assertFalse(IdentityCodePolicy.isTaobaoCs10(null))
    }

    @Test fun parsesSecondsMillisAndUnixTimestampsLikePrototype() {
        assertEquals(now + 600_000L, IdentityCodePolicy.taobaoExpiry(600, now))
        assertEquals(now + 600_000L, IdentityCodePolicy.taobaoExpiry(600_000, now))
        assertEquals(now + 600_001L, IdentityCodePolicy.taobaoExpiry(600_001, now))
        assertEquals(now + 1_800_000L, IdentityCodePolicy.taobaoExpiry(now + 3_600_000L, now))
        val futureSeconds = now / 1000 + 300
        assertEquals(now + 300_000L, IdentityCodePolicy.taobaoExpiry(futureSeconds, now))
        assertEquals(now + 300_000L, IdentityCodePolicy.taobaoExpiry(now + 300_000L, now))
    }

    @Test fun rejectsUnknownOrExpiredExpiry() {
        assertEquals(0L, IdentityCodePolicy.taobaoExpiry(0, now))
        assertEquals(0L, IdentityCodePolicy.taobaoExpiry(-1, now))
        assertEquals(0L, IdentityCodePolicy.taobaoExpiry(now - 1, now))
        assertEquals(0L, IdentityCodePolicy.taobaoExpiry(3_600_001, now))
        assertEquals(0L, IdentityCodePolicy.taobaoExpiry(10_000_000_000L, now))
        assertEquals(0L, IdentityCodePolicy.taobaoExpiry(9_999_999_999_999 + 1, now))
    }

    @Test fun sanitizesRetCodes() {
        assertEquals("SUCCESS", IdentityCodePolicy.safeRet("SUCCESS::调用成功"))
        assertEquals("SUCCESS", IdentityCodePolicy.safeRet("SUCCESS::<script>alert(1)</script>"))
        assertEquals("OTHER", IdentityCodePolicy.safeRet("SUCCESS<script>"))
        assertEquals("OTHER", IdentityCodePolicy.safeRet("SUCCESS CALL"))
        assertEquals("FAIL_SYS_TOKEN_EXPIRED", IdentityCodePolicy.safeRet("FAIL_SYS_TOKEN_EXPIRED::x"))
        assertEquals("UNKNOWN", IdentityCodePolicy.safeRet(null))
        assertEquals("UNKNOWN", IdentityCodePolicy.safeRet(""))
        assertTrue(IdentityCodePolicy.isSuccessRet("SUCCESS::ok"))
        assertFalse(IdentityCodePolicy.isSuccessRet("FAIL_SYS_TOKEN_EXPIRED::x"))
    }

    @Test fun formatsRemainingTime() {
        assertEquals("00:00", IdentityCodePolicy.formatRemaining(0))
        assertEquals("00:00", IdentityCodePolicy.formatRemaining(-50))
        assertEquals("00:01", IdentityCodePolicy.formatRemaining(1))
        assertEquals("00:01", IdentityCodePolicy.formatRemaining(999))
        assertEquals("01:01", IdentityCodePolicy.formatRemaining(60_500))
        assertEquals("10:00", IdentityCodePolicy.formatRemaining(600_000))
    }

    @Test fun logLineContainsNoCredentialsOrCode() {
        val line = IdentityCodePolicy.logLine("TAOBAO", "READY", 200, "SUCCESS", 153, true)
        assertEquals("pickup platform=TAOBAO stage=READY http=200 ret=SUCCESS elapsed=153ms session=true", line)
        val hostile = IdentityCodePolicy.logLine(
            "TAOBAO;cookie2=secret", "UNSUPPORTED_FORMAT?token=abc", 200,
            "SUCCESS CS101234567890ABCDEF Cookie=secret", 10, false
        )
        assertFalse(hostile.contains("secret"))
        assertFalse(hostile.contains("CS10"))
        assertFalse(hostile.contains("cookie2"))
        assertTrue(hostile.contains("platform=OTHER"))
        assertTrue(hostile.contains("stage=OTHER"))
        assertTrue(hostile.contains("ret=OTHER"))
        val rejected = IdentityCodePolicy.logLine("TAOBAO", "UNSUPPORTED_FORMAT", 200, "SUCCESS", 321, false)
        assertEquals("pickup platform=TAOBAO stage=UNSUPPORTED_FORMAT http=200 ret=SUCCESS elapsed=321ms session=false", rejected)
        assertFalse(rejected.contains("CS10"))
    }
}
