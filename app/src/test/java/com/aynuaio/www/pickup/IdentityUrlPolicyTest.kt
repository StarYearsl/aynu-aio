package com.aynuaio.www.pickup

import com.aynuaio.www.pickup.IdentityUrlPolicy.Action
import org.junit.Assert.*
import org.junit.Test

class IdentityUrlPolicyTest {
    @Test fun taobaoLoginNavigationPolicyMatchesPrototype() {
        assertEquals(Action.ALLOW, IdentityUrlPolicy.taobaoAction("https://login.m.taobao.com/login.htm"))
        assertEquals(Action.ALLOW, IdentityUrlPolicy.taobaoAction("https://login.m.taobao.com/havanaone/login/login.htm"))
        assertEquals(Action.ALLOW, IdentityUrlPolicy.taobaoAction("https://render.alipay.com/p/"))
        assertEquals(Action.ALLOW, IdentityUrlPolicy.taobaoAction("https://www.tmall.com"))
        assertEquals(Action.ALLOW, IdentityUrlPolicy.taobaoAction("https://pass.fliggy.com/add?t=private"))
        assertEquals(Action.ALLOW, IdentityUrlPolicy.taobaoAction("https://pass.alitrip.com/add"))
        assertEquals(Action.ALLOW, IdentityUrlPolicy.taobaoAction("https://h5.m.taobao.com/"))
        assertEquals(Action.HTTPS_UPGRADE, IdentityUrlPolicy.taobaoAction("http://login.taobao.com/member/login.jhtml"))
        assertEquals(Action.IGNORE_SCHEME, IdentityUrlPolicy.taobaoAction("tbopen://example"))
        assertEquals(Action.IGNORE_SCHEME, IdentityUrlPolicy.taobaoAction("alipays://platformapi/startapp"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.taobaoAction("https://login.taobao.com@fake.test"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.taobaoAction("https://fake.test"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.taobaoAction("https://taobao.com:8080"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.taobaoAction("http://taobao.com:8080"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.taobaoAction("https://taobao.com.evil.test"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.taobaoAction("https://evil-taobao.com"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.taobaoAction("https://m.pinduoduo.net/"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.taobaoAction("https://pass.fliggy.com.evil.test/add"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.taobaoAction("file:///sdcard/secret"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.taobaoAction("javascript:alert(1)"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.taobaoAction("https://taobao.com/path with space"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.taobaoAction("https://taobao.com\\@evil.test"))
        assertEquals(Action.ALLOW, IdentityUrlPolicy.taobaoAction("about:blank"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.taobaoAction(null))
    }

    @Test fun pddOnlyAllowsExactOfficialHttpsHost() {
        assertEquals(Action.ALLOW, IdentityUrlPolicy.pddAction("https://m.pinduoduo.net/login.html"))
        assertEquals(Action.ALLOW, IdentityUrlPolicy.pddAction("https://m.pinduoduo.net/mdkd/package?tab=ID_CODE"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.pddAction("http://m.pinduoduo.net/login.html"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.pddAction("https://mobile.yangkeduo.com/login.html"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.pddAction("https://m.pinduoduo.net@evil.test/login.html"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.pddAction("https://m.pinduoduo.net:8443/login.html"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.pddAction("https://m.pinduoduo.net.evil.test/"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.pddAction("https://pass.fliggy.com/add"))
        assertEquals(Action.IGNORE_SCHEME, IdentityUrlPolicy.pddAction("pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE"))
        assertEquals(Action.BLOCK, IdentityUrlPolicy.pddAction("intent://scan/#Intent;package=com.xunmeng.pinduoduo;end"))
        assertEquals(Action.ALLOW, IdentityUrlPolicy.pddAction("about:blank"))
        assertTrue(IdentityUrlPolicy.isPddLoginUrl("https://m.pinduoduo.net/login.html"))
        assertTrue(IdentityUrlPolicy.isPddVerificationUrl("https://m.pinduoduo.net/psnl_verification.html?x=1"))
        assertTrue(IdentityUrlPolicy.isPddVerificationUrl("https://m.pinduoduo.net/login_verification.html"))
        assertTrue(IdentityUrlPolicy.isPddVerificationUrl("https://m.pinduoduo.net/login_verification_owner.html"))
        assertTrue(IdentityUrlPolicy.isPddHomeRedirect("https://m.pinduoduo.net/index.html"))
        assertTrue(IdentityUrlPolicy.isPddIdentityUrl("https://m.pinduoduo.net/mdkd/package?tab=ID_CODE"))
        assertFalse(IdentityUrlPolicy.isPddIdentityUrl("https://m.pinduoduo.net/mdkd/other"))
    }

    @Test fun officialDeepLinksAreExactAndFixedPackage() {
        assertTrue(IdentityUrlPolicy.isOfficialPddAppLink("pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE"))
        assertTrue(IdentityUrlPolicy.isOfficialPddAppLink("pinduoduo://com.xunmeng.pinduoduo/qr_scan.html?show_album_button=true"))
        assertFalse(IdentityUrlPolicy.isOfficialPddAppLink("pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&evil=1"))
        assertFalse(IdentityUrlPolicy.isOfficialPddAppLink("pinduoduo://com.other.package/mdkd/package?tab=ID_CODE"))
        assertFalse(IdentityUrlPolicy.isOfficialPddAppLink("https://m.pinduoduo.net/mdkd/package?tab=ID_CODE"))
        assertEquals("com.xunmeng.pinduoduo", IdentityUrlPolicy.PDD_PACKAGE)
    }

    @Test fun onlyOfficialPublicCdnBundlesAreIntercepted() {
        assertTrue(IdentityUrlPolicy.isPddAppBundleUrl("https://pfile.pddpic.com/mdkd/mdkd/_next/static/chunks/pages/_app-abc123def.js"))
        assertFalse(IdentityUrlPolicy.isPddAppBundleUrl("http://pfile.pddpic.com/mdkd/mdkd/_next/static/chunks/pages/_app-abc123.js"))
        assertFalse(IdentityUrlPolicy.isPddAppBundleUrl("https://evil.test/mdkd/mdkd/_next/static/chunks/pages/_app-abc123.js"))
        assertFalse(IdentityUrlPolicy.isPddAppBundleUrl("https://pfile.pddpic.com/mdkd/mdkd/_next/static/chunks/pages/_app-xyz.js"))
        assertTrue(IdentityUrlPolicy.isPddNumericChunkUrl("https://pfile.pddpic.com/mdkd/mdkd/_next/static/chunks/8173-abc123.js"))
        assertFalse(IdentityUrlPolicy.isPddNumericChunkUrl("https://pfile.pddpic.com/mdkd/mdkd/_next/static/chunks/pages/_app-abc.js"))
        assertTrue(IdentityUrlPolicy.isPddImmutableStaticAssetUrl("https://pfile.pddpic.com/mdkd/mdkd/_next/static/chunks/framework-abc123.js"))
        assertFalse(IdentityUrlPolicy.isPddImmutableStaticAssetUrl("https://pfile.pddpic.com/mdkd/mdkd/_next/static/chunks/123-abc123.js"))
        assertFalse(IdentityUrlPolicy.isPddImmutableStaticAssetUrl("https://pfile.pddpic.com/mdkd/mdkd/_next/static/chunks/pages/_app-abc123.js"))
        assertFalse(IdentityUrlPolicy.isPddImmutableStaticAssetUrl("https://pfile.pddpic.com/mdkd/mdkd/_next/static/chunks/../secret-abc123.js"))
        assertTrue(IdentityUrlPolicy.isCssAsset("https://pfile.pddpic.com/mdkd/mdkd/_next/static/css/abc.css"))
    }

    @Test fun safeLocationKeepsOnlySchemeAndHost() {
        assertEquals("https://login.taobao.com", IdentityUrlPolicy.safeLocation("https://login.taobao.com/path?token=private"))
        assertEquals("https://h5api.m.taobao.com", IdentityUrlPolicy.safeLocation("https://user:pass@h5api.m.taobao.com/x"))
        assertEquals("pinduoduo:", IdentityUrlPolicy.safeLocation("pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&token=private"))
        assertEquals("未知", IdentityUrlPolicy.safeLocation("not a url with secret"))
    }

    @Test fun logoutSitesAreIndependentPerPlatform() {
        val taobao = IdentityUrlPolicy.taobaoLogoutSites()
        val pdd = IdentityUrlPolicy.pddLogoutSites()
        assertTrue(taobao.containsAll(listOf("taobao.com", "cainiao.com", "tmall.com", "alipay.com")))
        assertTrue(pdd.containsAll(listOf("pinduoduo.net", "pinduoduo.com", "yangkeduo.com")))
        assertTrue(taobao.intersect(pdd.toSet()).isEmpty())
        assertFalse(taobao.contains("pinduoduo.net"))
        assertFalse(pdd.contains("taobao.com"))
    }
}
