package com.aynuaio.www.pickup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PddBundleCacheIntegrityTest {
    private val key = ByteArray(32) { (it + 1).toByte() }
    private val otherKey = ByteArray(32) { (it + 2).toByte() }
    private val payload = "console.log('bundle');".toByteArray()

    @Test
    fun `sealed bundle opens with matching key and cache key`() {
        val sealed = PddBundleCacheIntegrity.seal(key, "raw|https://pfile.pddpic.com/a.js", payload)
        assertArrayEquals(payload, PddBundleCacheIntegrity.open(key, "raw|https://pfile.pddpic.com/a.js", sealed, 1024))
    }

    @Test
    fun `tampered content or tag is rejected`() {
        val sealed = PddBundleCacheIntegrity.seal(key, "k", payload)
        val tampered = sealed.copyOf().also { it[it.lastIndex] = (it[it.lastIndex] + 1).toByte() }
        assertNull(PddBundleCacheIntegrity.open(key, "k", tampered, 1024))
        val badTag = sealed.copyOf().also { it[0] = (it[0] + 1).toByte() }
        assertNull(PddBundleCacheIntegrity.open(key, "k", badTag, 1024))
    }

    @Test
    fun `wrong key, wrong cache key, truncated data and oversize are rejected`() {
        val sealed = PddBundleCacheIntegrity.seal(key, "k", payload)
        assertNull(PddBundleCacheIntegrity.open(otherKey, "k", sealed, 1024))
        assertNull(PddBundleCacheIntegrity.open(key, "other", sealed, 1024))
        assertNull(PddBundleCacheIntegrity.open(key, "k", sealed.copyOf(31), 1024))
        assertNull(PddBundleCacheIntegrity.open(key, "k", sealed, payload.size - 1))
    }
}
