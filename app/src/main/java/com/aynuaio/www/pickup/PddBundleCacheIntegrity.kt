package com.aynuaio.www.pickup

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * HMAC envelope for cached remote JS/CSS bundles. Each entry is bound to its cache key
 * and authenticated with an app-private key stored in encrypted preferences, so a
 * modified private cache file fails closed instead of executing in the official origin.
 */
object PddBundleCacheIntegrity {
    private const val TAG_SIZE = 32

    fun seal(key: ByteArray, cacheKey: String, bytes: ByteArray): ByteArray {
        val tag = hmac(key, cacheKey, bytes)
        val out = ByteArray(TAG_SIZE + bytes.size)
        System.arraycopy(tag, 0, out, 0, TAG_SIZE)
        System.arraycopy(bytes, 0, out, TAG_SIZE, bytes.size)
        return out
    }

    fun open(key: ByteArray, cacheKey: String, sealed: ByteArray, maxBytes: Int): ByteArray? {
        if (sealed.size <= TAG_SIZE) return null
        val dataSize = sealed.size - TAG_SIZE
        if (dataSize > maxBytes) return null
        val tag = sealed.copyOfRange(0, TAG_SIZE)
        val data = sealed.copyOfRange(TAG_SIZE, sealed.size)
        val expected = hmac(key, cacheKey, data)
        if (!MessageDigest.isEqual(tag, expected)) return null
        return data
    }

    private fun hmac(key: ByteArray, cacheKey: String, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        mac.update(cacheKey.toByteArray(StandardCharsets.UTF_8))
        mac.update(0.toByte())
        mac.update(data)
        return mac.doFinal()
    }
}
