package com.aynuaio.www.pickup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PddQrPolicyTest {
    @Test
    fun `rejects oversized dimensions before full decode`() {
        assertTrue(PddQrPolicy.isAcceptableDimensions(512, 512))
        assertFalse(PddQrPolicy.isAcceptableDimensions(63, 512))
        assertFalse(PddQrPolicy.isAcceptableDimensions(2049, 512))
        assertFalse(PddQrPolicy.isAcceptableDimensions(4096, 4096))
    }

    @Test
    fun `bounds base64 length`() {
        assertFalse(PddQrPolicy.isValidBase64Length(63))
        assertTrue(PddQrPolicy.isValidBase64Length(64))
        assertTrue(PddQrPolicy.isValidBase64Length(511_999))
        assertFalse(PddQrPolicy.isValidBase64Length(512_000))
    }

    @Test
    fun `downsamples large images into the pixel budget`() {
        assertEquals(1, PddQrPolicy.sampleSizeFor(512, 512))
        assertEquals(2, PddQrPolicy.sampleSizeFor(2048, 2048))
        assertTrue(PddQrPolicy.sampleSizeFor(2048, 2048) >= 2)
    }
}
