package com.aynuaio.www.pickup

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.io.IOException

/**
 * Short-lived QR handoff for the official Pinduoduo scan flow. The image is written
 * only after an explicit user tap/confirmation and is deleted on return, success,
 * logout, timeout or next app startup. Pending URIs are persisted in private storage
 * so process death or a failed delete cannot orphan an untracked image.
 */
class PddQrTempStore(private val appContext: Context) {
    private val prefs = appContext.getSharedPreferences("pdd_qr_temp", Context.MODE_PRIVATE)

    @Synchronized
    fun save(base64Png: String): Boolean {
        if (!PddQrPolicy.isValidBase64Length(base64Png.length)) return false
        var decoded: Bitmap? = null
        var framed: Bitmap? = null
        return try {
            val raw = Base64.decode(base64Png, Base64.DEFAULT)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
            if (bounds.outMimeType?.equals("image/png", ignoreCase = true) != true) return false
            if (!PddQrPolicy.isAcceptableDimensions(bounds.outWidth, bounds.outHeight)) return false
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = PddQrPolicy.sampleSizeFor(bounds.outWidth, bounds.outHeight)
            }
            decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, decodeOptions) ?: return false
            if (!containsQrCode(decoded)) return false
            framed = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(framed)
            canvas.drawColor(Color.WHITE)
            val paint = Paint().apply { isFilterBitmap = false }
            canvas.drawBitmap(decoded, null, android.graphics.Rect(64, 64, 576, 576), paint)

            val resolver = appContext.contentResolver
            delete()
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "${PddQrPolicy.FILE_NAME_PREFIX}${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/AynuAio")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            track(uri)
            try {
                val out = resolver.openOutputStream(uri)
                if (out == null || !framed.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    out?.close()
                    throw IOException("compress failed")
                }
                out.use { it.flush() }
                if (Build.VERSION.SDK_INT >= 29) {
                    val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                }
                true
            } catch (_: Exception) {
                val removed = runCatching { resolver.delete(uri, null, null) > 0 }.getOrDefault(false)
                if (removed) untrack(uri) else track(uri)
                false
            }
        } catch (_: Exception) {
            false
        } finally {
            decoded?.recycle()
            framed?.recycle()
        }
    }

    @Synchronized
    fun delete() {
        val resolver = appContext.contentResolver
        val remaining = mutableSetOf<String>()
        for (raw in trackedUris()) {
            try {
                val uri = Uri.parse(raw)
                // delete() 返回 0 表示已经不存在，同样无需继续跟踪。
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
                remaining.add(raw)
            }
        }
        persist(remaining)
    }

    /**
     * Called on application startup. Clears tracked URIs and removes any owned
     * `aynu_pickup_qr_*.png` rows left behind by a killed process. On older Android
     * versions a missing storage permission simply leaves the row for the next save.
     */
    @Synchronized
    fun cleanupStaleOnStartup() {
        delete()
        val resolver = appContext.contentResolver
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME)
        val selection = "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("${PddQrPolicy.FILE_NAME_PREFIX}%")
        runCatching {
            resolver.query(collection, projection, selection, args, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol)
                    if (!PddQrPolicy.isOwnedFileName(name)) continue
                    val id = cursor.getLong(idCol)
                    runCatching { resolver.delete(ContentUris.withAppendedId(collection, id), null, null) }
                }
            }
        }
    }

    private fun trackedUris(): Set<String> =
        prefs.getStringSet(KEY_PENDING_URIS, emptySet())?.toSet() ?: emptySet()

    private fun persist(uris: Set<String>) {
        runCatching {
            prefs.edit().putStringSet(KEY_PENDING_URIS, uris.toSet()).commit()
        }
    }

    private fun track(uri: Uri) {
        val uris = trackedUris().toMutableSet()
        uris.add(uri.toString())
        persist(uris)
    }

    private fun untrack(uri: Uri) {
        val uris = trackedUris().toMutableSet()
        uris.remove(uri.toString())
        persist(uris)
    }

    private fun containsQrCode(bitmap: Bitmap): Boolean {
        return try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
            val binary = BinaryBitmap(HybridBinarizer(source))
            val hints = mapOf(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)
            )
            QRCodeReader().decode(binary, hints)
            true
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val KEY_PENDING_URIS = "pendingUris"
    }
}
