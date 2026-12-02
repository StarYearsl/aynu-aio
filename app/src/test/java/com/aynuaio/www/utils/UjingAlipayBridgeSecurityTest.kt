package com.aynuaio.www.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UjingAlipayBridgeSecurityTest {

    @Test
    fun `allows safe alipay intent uris`() {
        val withAlipayPkg =
            "intent://platformapi/startapp?appId=20000067#Intent;scheme=alipays;package=com.eg.android.AlipayGphone;end"
        val withAlipaySchemeOnly =
            "intent://platformapi/startapp?appId=20000067#Intent;scheme=alipays;end"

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
            "intent://platformapi/startapp?appId=20000067#Intent;scheme=alipays;action=android.intent.action.VIEW;package=com.eg.android.AlipayGphone;end"
        val evilAction =
            "intent://platformapi/startapp#Intent;scheme=alipays;action=android.intent.action.DELETE;package=com.eg.android.AlipayGphone;end"
        val customFlags =
            "intent://platformapi/startapp#Intent;scheme=alipays;launchFlags=0x10000000;package=com.eg.android.AlipayGphone;end"

        assertTrue(UjingAlipayBridge.isSafeAlipayIntentUri(viewAction))
        assertFalse(UjingAlipayBridge.isSafeAlipayIntentUri(evilAction))
        assertFalse(UjingAlipayBridge.isSafeAlipayIntentUri(customFlags))
    }

    @Test
    fun `external pay url only allows http and https with valid host`() {
        assertTrue(UjingAlipayBridge.isSafeExternalHttpUrl("https://cashier.ujing.online/h5/pay?id=1"))
        assertTrue(UjingAlipayBridge.isSafeExternalHttpUrl("http://example.com/pay"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("alipays://platformapi/startapp?appId=20000067"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("intent://evil#Intent;end"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("file:///etc/passwd"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("javascript:alert(1)"))
        assertFalse(UjingAlipayBridge.isSafeExternalHttpUrl("https:///no-host"))
    }
}
