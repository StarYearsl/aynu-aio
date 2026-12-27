package com.aynuaio.www.pickup

import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

/**
 * Authenticated on-disk cache for remote PDD JS/CSS bundles. Cache hits are verified
 * with [PddBundleCacheIntegrity]; any tampered/unreadable entry is deleted so the
 * caller refetches from the official CDN path.
 */
internal class PddBundleDiskCache(
    private val cacheDir: File,
    private val keyProvider: () -> ByteArray?
) {
    fun cacheFile(cacheKey: String, ext: String): File? {
        return try {
            if (!cacheDir.exists() && !cacheDir.mkdirs()) return null
            val hash = MessageDigest.getInstance("SHA-256")
                .digest(cacheKey.toByteArray(StandardCharsets.UTF_8))
            val hex = StringBuilder(64)
            for (b in hash) hex.append(String.format(Locale.ROOT, "%02x", b))
            File(cacheDir, "$hex$ext")
        } catch (_: Exception) {
            null
        }
    }

    fun read(cacheKey: String, ext: String, maxBytes: Int = MAX_BYTES): ByteArray? {
        val file = cacheFile(cacheKey, ext) ?: return null
        if (!file.isFile || file.length() <= TAG_OVERHEAD || file.length() > maxBytes + TAG_OVERHEAD) {
            if (file.isFile) runCatching { file.delete() }
            return null
        }
        val key = keyProvider() ?: return null
        val sealed = try {
            file.readBytes()
        } catch (_: Exception) {
            return null
        }
        val bytes = PddBundleCacheIntegrity.open(key, cacheKey, sealed, maxBytes)
        if (bytes == null) {
            runCatching { file.delete() }
            return null
        }
        return bytes
    }

    fun write(cacheKey: String, ext: String, bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_BYTES) return false
        val key = keyProvider() ?: return false
        val file = cacheFile(cacheKey, ext) ?: return false
        return try {
            val sealed = PddBundleCacheIntegrity.seal(key, cacheKey, bytes)
            val dir = file.parentFile
            val existing = dir?.listFiles()
            if (existing != null && existing.size >= MAX_FILES) existing.forEach { it.delete() }
            val tmp = File(dir, file.name + ".tmp")
            tmp.writeBytes(sealed)
            if (tmp.renameTo(file)) {
                true
            } else {
                tmp.delete()
                false
            }
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        const val MAX_BYTES = 6 * 1024 * 1024
        private const val TAG_OVERHEAD = 32
        private const val MAX_FILES = 64
    }
}
