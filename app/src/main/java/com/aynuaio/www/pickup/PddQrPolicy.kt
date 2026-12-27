package com.aynuaio.www.pickup

/** Pure size/pixel limits applied before decoding a Pinduoduo login QR image. */
object PddQrPolicy {
    const val FILE_NAME_PREFIX = "aynu_pickup_qr_"
    const val MIN_BASE64_LENGTH = 64
    const val MAX_BASE64_LENGTH = 512_000
    const val MIN_DIMENSION = 64
    const val MAX_DIMENSION = 2048
    const val MAX_DECODE_PIXELS = 1_500_000L

    fun isValidBase64Length(length: Int): Boolean = length in MIN_BASE64_LENGTH until MAX_BASE64_LENGTH

    fun isAcceptableDimensions(width: Int, height: Int): Boolean =
        width in MIN_DIMENSION..MAX_DIMENSION &&
            height in MIN_DIMENSION..MAX_DIMENSION &&
            width.toLong() * height.toLong() <= MAX_DIMENSION.toLong() * MAX_DIMENSION

    fun isOwnedFileName(name: String?): Boolean =
        name != null && name.startsWith(FILE_NAME_PREFIX) && name.endsWith(".png")

    fun sampleSizeFor(width: Int, height: Int): Int {
        var sample = 1
        while (width.toLong() * height.toLong() / (sample.toLong() * sample.toLong()) > MAX_DECODE_PIXELS) {
            sample *= 2
        }
        return sample
    }
}
