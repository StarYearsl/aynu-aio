package com.aynuaio.www.pickup

import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PddBundleDiskCacheTest {
    private val key = ByteArray(32) { (it + 5).toByte() }
    private val cacheKey = "raw|https://pfile.pddpic.com/chunk.js"
    private val payload = "console.log('official');".toByteArray()

    private fun withTempDir(block: (java.io.File) -> Unit) {
        val dir = Files.createTempDirectory("pdd-bundle-cache").toFile()
        try { block(dir) } finally { dir.deleteRecursively() }
    }

    @Test
    fun `sealed cache write is readable and tampered entry is refused then refetched`() = withTempDir { dir ->
        val cache = PddBundleDiskCache(dir) { key }
        assertTrue(cache.write(cacheKey, ".js", payload))
        assertArrayEquals(payload, cache.read(cacheKey, ".js"))

        val file = cache.cacheFile(cacheKey, ".js")!!
        val corrupted = file.readBytes().also { it[it.lastIndex] = (it[it.lastIndex] + 1).toByte() }
        file.writeBytes(corrupted)
        assertNull(cache.read(cacheKey, ".js"))
        assertFalse("tampered entry must be deleted for refetch", file.exists())

        // Network refetch path writes a fresh authenticated entry that is accepted again.
        val refreshed = "console.log('refetched');".toByteArray()
        assertTrue(cache.write(cacheKey, ".js", refreshed))
        assertArrayEquals(refreshed, cache.read(cacheKey, ".js"))
    }

    @Test
    fun `legacy unsealed cache file is rejected and deleted`() = withTempDir { dir ->
        val cache = PddBundleDiskCache(dir) { key }
        val file = cache.cacheFile(cacheKey, ".js")
        assertNotNull(file)
        file!!.writeBytes(payload)
        assertNull(cache.read(cacheKey, ".js"))
        assertFalse(file.exists())
    }

    @Test
    fun `cache refuses writes and reads when key unavailable`() = withTempDir { dir ->
        val cache = PddBundleDiskCache(dir) { null }
        assertFalse(cache.write(cacheKey, ".js", payload))
        assertNull(cache.read(cacheKey, ".js"))
    }
}
