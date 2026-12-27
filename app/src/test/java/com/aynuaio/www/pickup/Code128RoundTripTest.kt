package com.aynuaio.www.pickup

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.oned.Code128Writer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Code128RoundTripTest {
    @Test fun rawSyntheticCs10RoundTripsThroughCode128WithQuietZone() {
        val code = "CS101234567890ABCDEF"
        val matrix = Code128Writer().encode(code, BarcodeFormat.CODE_128, 0, 1)
        assertTrue("quiet zone present", matrix.width > 189)
        val height = 80
        val pixels = IntArray(matrix.width * height)
        for (y in 0 until height) {
            for (x in 0 until matrix.width) {
                pixels[y * matrix.width + x] = if (matrix.get(x, 0)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            }
        }
        val source = RGBLuminanceSource(matrix.width, height, pixels)
        val decoded = MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source))).text
        assertEquals(code, decoded)
    }
}
