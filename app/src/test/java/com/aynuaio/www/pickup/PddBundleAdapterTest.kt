package com.aynuaio.www.pickup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PddBundleAdapterTest {
    // Synthetic excerpts modelled on the public 2026-11-22 official components.
    private val identity =
        """var _i=(0,c.useCallback)(fn,[]);entry_source:Z.idcode_entry_source||"APP"});case 2:null!==(e=i.sent)&&void 0!==e&&e.success?ok():bad();(0,b.p)((function(){_i()})),(0,F.jsxs)("div",{className:K()["identification-code-container"]});"""
    private val legacyIdentity =
        """var pi=(0,_.useCallback)(fn,[]);entry_source:O.idcode_entry_source||"APP"});case 2:null!==(e=i.sent)&&void 0!==e&&e.success?ok():bad();(0,w.p)((function(){pi()})),(0,R.jsxs)("div",{className:V()["identification-code-container"]});"""
    private val parcels =
        """queryStationPackageInfo({station_code:s});case 8:if(null===(d=e.sent)||void 0===d||!d.success){fail();}Q=function(){return{refreshing:i,refreshPage:(0,t.useCallback)(fn,[e])}}(),T=Q.refreshing,O=Q.refreshPage;return[4,3].includes(null===v||void 0===v?void 0:v.pick_up_mode)?yes():no();"""
    private val legacyParcels =
        """case 3:t=e.sent,rn(!1),null!==t&&void 0!==t&&t.success?ok():bad();return[4,3].includes(null===Y||void 0===Y?void 0:Y.pick_up_mode)?yes():no();"""

    @Test fun patchesExactSyntheticAnchorsAndFailsClosed() {
        val cases = listOf("identity" to identity, "identity" to legacyIdentity, "parcels" to parcels, "parcels" to legacyParcels)
        for ((part, original) in cases) {
            val result = PddBundleAdapter.patch(part, original)
            assertNotNull("Missing patch for $part", result)
            assertTrue(result!!.contains("register(\"$part\""))
            assertTrue(result.contains("report(\"$part\""))
            assertNull("Ambiguous anchors accepted", PddBundleAdapter.patch(part, original + original))
            assertNull("Changed upstream accepted", PddBundleAdapter.patch(part, "changed-component"))
            assertNull("Already-patched component accepted", PddBundleAdapter.patch(part, result))
            assertEquals("patchNumericChunk mismatch for $part", result, PddBundleAdapter.patchNumericChunk(original))
        }
        assertNull(PddBundleAdapter.patchNumericChunk("other-chunk-content"))
        assertNull(PddBundleAdapter.patch("other", identity))
    }
}
