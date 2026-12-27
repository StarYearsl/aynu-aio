package com.aynuaio.www.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UjingAlipayBridgeSecurityTest {

    @Test
    fun `allows safe alipay intent uris`() {
        val withAlipayPkg =
            "intent://platformapi/startapp?appId=20000067&url=https%3A%2F%2Fqr.alipay.com%2Fpay#Intent;scheme=alipays;package=com.eg.android.AlipayGphone;end"
        val withAlipaySchemeOnly =
            "intent://platformapi/startapp?appId=20000067&url=https%3A%2F%2Fqr.alipay.com%2Fpay#Intent;scheme=alipays;end"

        assertTrue(UjingAlipayBridge.isSafeAlipayIntentUri(withAlipayPkg))
        assertTrue(UjingAlipayBridge.isSafeAlipayIntentUri(withAlipaySchemeOnly))
    }

    @Test
    fun `blocks intent redirection to arbitrary packages, components, selectors, or dangerous schemes`() {
        val otherPackage =
            "intent://evil#Intent;scheme=https;package=com.evil.app;end"
        val explicitComponent =
            "intent://internal#Intent;scheme=alipays;package=com.eg.android.AlipayGphone;component=com.aynuaio.www/.MainActivity;end"
        val withSelector =
            "intent://x#Intent;scheme=alipays;package=com.eg.android.AlipayGphone;SEL;action=android.intent.action.VIEW;end"
        val fileScheme =
            "intent:///etc/passwd#Intent;scheme=file;package=com.eg.android.AlipayGphone;end"
        val contentScheme =
            "intent://com.aynuaio.www.fileprovider/logs/a.txt#Intent;scheme=content;package=com.eg.android.AlipayGphone;end"
        val httpsWithoutPackage =
            "intent://example.com#Intent;scheme=https;end"

        assertFalse(UjingAlipayBridge.isSafeAlipayIntentUri(otherPackage))
        assertFalse(UjingAlipayBridge.isSafeAlipayIntentUri(explicitComponent))
        assertFalse(UjingAlipayBridge.isSafeAlipayIntentUri(withSelector))
        assertFalse(UjingAlipayBridge.isSafeAlipayIntentUri(fileScheme))
        assertFalse(UjingAlipayBridge.isSafeAlipayIntentUri(contentScheme))
        assertFalse(UjingAlipayBridge.isSafeAlipayIntentUri(httpsWithoutPackage))
    }

    @Test
    fun `blocks dangerous actions and launchFlags in intent uris`() {
        val viewAction =
            "intent://platformapi/startapp?appId=20000067&url=https%3A%2F%2Fqr.alipay.com%2Fpay#Intent;scheme=alipays;action=android.intent.action.VIEW;package=com.eg.android.AlipayGphone;end"
        val evilAction =
            "intent://platformapi/startapp#Intent;scheme=alipays;action=android.intent.action.DELETE;package=com.eg.android.AlipayGphone;end"
        val customFlags =
            "intent://platformapi/startapp#Intent;scheme=alipays;launchFlags=0x10000000;package=com.eg.android.AlipayGphone;end"

        assertTrue(UjingAlipayBridge.isSafeAlipayIntentUri(viewAction))
        assertFalse(UjingAlipayBridge.isSafeAlipayIntentUri(evilAction))
        assertFalse(UjingAlipayBridge.isSafeAlipayIntentUri(customFlags))
    }

    @Test
    fun `external pay url only allows trusted https payment hosts`() {
        assertTrue(UjingAlipayBridge.isSafeExternalHttpUrl("https://cashier.ujing.online/h5/pay?id=1"))
        assertTrue(UjingAlipayBridge.isSafeExternalHttpUrl("https://qr.alipay.com/bax123"))
        assertTrue(UjingAlipayBridge.isSafeExternalHttpUrl("https://pay.ujing.com.cn/cashier"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("http://cashier.ujing.online/pay"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("https://example.com/pay"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("https://evil-ujing.online/pay"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("https://ujing.online.evil.example/pay"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("https://user:pass@cashier.ujing.online/pay"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("https://cashier.ujing.online:8443/pay"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("alipays://platformapi/startapp?appId=20000067"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("intent://evil#Intent;end"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("file:///etc/passwd"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("javascript:alert(1)"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("https:///no-host"))
    }

    @Test
    fun `intent https target is restricted to trusted payment hosts`() {
        val trusted = "intent://qr.alipay.com/bax123#Intent;scheme=https;package=com.eg.android.AlipayGphone;end"
        val evil = "intent://evil.example/pay#Intent;scheme=https;package=com.eg.android.AlipayGphone;end"
        val plainHttp = "intent://qr.alipay.com/pay#Intent;scheme=http;package=com.eg.android.AlipayGphone;end"
        val withExtra = "intent://qr.alipay.com/bax123#Intent;scheme=https;package=com.eg.android.AlipayGphone;S.browser_fallback_url=https%3A%2F%2Fevil.example;end"
        assertTrue(UjingAlipayBridge.isSafeAlipayIntentUri(trusted))
        assertFalse(UjingAlipayBridge.isSafeAlipayIntentUri(evil))
        assertFalse(UjingAlipayBridge.isSafeAlipayIntentUri(plainHttp))
        assertFalse(UjingAlipayBridge.isSafeAlipayIntentUri(withExtra))
    }

    @Test
    fun `alipays scheme rejects duplicates unknown params and missing nested url`() {
        assertTrue(PaymentUrlPolicy.isTrustedAlipaysUri(
            "alipays://platformapi/startapp?appId=20000067&url=https%3A%2F%2Fqr.alipay.com%2Fpay"
        ))
        assertFalse(PaymentUrlPolicy.isTrustedAlipaysUri(
            "alipays://platformapi/startapp?appId=20000067&url=https%3A%2F%2Fevil.example%2Fpay"
        ))
        assertFalse(PaymentUrlPolicy.isTrustedAlipaysUri(
            "alipays://platformapi/startapp?appId=99999999&url=https%3A%2F%2Fqr.alipay.com%2Fpay"
        ))
        assertFalse(PaymentUrlPolicy.isTrustedAlipaysUri("alipays://platformapi/startapp?appId=20000067"))
        assertFalse(PaymentUrlPolicy.isTrustedAlipaysUri(
            "alipays://platformapi/startapp?appId=20000067&appId=20000067&url=https%3A%2F%2Fqr.alipay.com%2Fpay"
        ))
        assertFalse(PaymentUrlPolicy.isTrustedAlipaysUri(
            "alipays://platformapi/startapp?appId=20000067&url=https%3A%2F%2Fqr.alipay.com%2Fa&url=https%3A%2F%2Fqr.alipay.com%2Fb"
        ))
        assertFalse(PaymentUrlPolicy.isTrustedAlipaysUri(
            "alipays://platformapi/startapp?appId=20000067&url=https%3A%2F%2Fqr.alipay.com%2Fpay&extra=1"
        ))
        assertFalse(PaymentUrlPolicy.isTrustedAlipaysUri("alipays://evil/startapp?appId=20000067"))
    }

    @Test
    fun `launch spec uses canonical target and drops original intent extras`() {
        val spec = UjingAlipayBridge.buildAlipayLaunchSpec(
            "intent://platformapi/startapp?appId=20000067&url=https%3A%2F%2Fqr.alipay.com%2Fpay#Intent;scheme=alipays;package=com.eg.android.AlipayGphone;action=android.intent.action.VIEW;end"
        )!!
        assertTrue(spec.dataUri.startsWith("alipays://platformapi/startapp?appId=20000067&url="))
        assertTrue(spec.dataUri.contains("https%3A%2F%2Fqr.alipay.com%2Fpay"))
        assertEquals(PaymentUrlPolicy.ALIPAY_PACKAGE, spec.packageName)
        assertFalse(spec.dataUri.contains("browser_fallback"))

        val httpsSpec = UjingAlipayBridge.buildAlipayLaunchSpec(
            "intent://qr.alipay.com/bax123#Intent;scheme=https;package=com.eg.android.AlipayGphone;end"
        )!!
        assertEquals("https://qr.alipay.com/bax123", httpsSpec.dataUri)
        val resolved = PaymentUrlPolicy.resolveTrustedTarget(
            "alipays://platformapi/startapp?appId=20000067&url=https%3A%2F%2Fqr.alipay.com%2Fpay"
        )!!
        assertEquals("qr.alipay.com", resolved.displayHost)
    }
}
