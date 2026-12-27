package com.aynuaio.www.pickup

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
import java.io.IOException

/**
 * Short-lived QR handoff for the official Pinduoduo scan flow. The image is written
 * only after an explicit user tap and is deleted on return, success, logout or timeout.
 * Nothing is uploaded or kept in app storage.
 */
class PddQrTempStore(private val appContext: Context) {
    private var lastUri: Uri? = null

    fun save(base64Png: String): Boolean {
        if (base64Png.length < 64 || base64Png.length > 512_000) return false
        var decoded: Bitmap? = null
        var framed: Bitmap? = null
        return try {
            val raw = Base64.decode(base64Png, Base64.DEFAULT)
            decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return false
            if (decoded.width < 64 || decoded.height < 64 || decoded.width > 2048 || decoded.height > 2048) return false
            framed = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(framed)
            canvas.drawColor(Color.WHITE)
            val paint = Paint().apply { isFilterBitmap = false }
            canvas.drawBitmap(decoded, null, android.graphics.Rect(64, 64, 576, 576), paint)

            val resolver = appContext.contentResolver
            delete()
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "aynu_pickup_qr_${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/AynuAio")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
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
                lastUri = uri
                true
            } catch (_: Exception) {
                try {
                    resolver.delete(uri, null, null)
                } catch (_: Exception) {
                }
                false
            }
        } catch (_: Exception) {
            false
        } finally {
            decoded?.recycle()
            framed?.recycle()
        }
    }

    fun delete() {
        val uri = lastUri ?: return
        lastUri = null
        try {
            appContext.contentResolver.delete(uri, null, null)
        } catch (_: Exception) {
        }
    }
}
