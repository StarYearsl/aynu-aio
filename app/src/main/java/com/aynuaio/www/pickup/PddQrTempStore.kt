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
 * only after explicit user confirmation and is deleted on return, success, logout,
 * timeout or next app startup. Tracking is committed to private storage before the
 * MediaStore row is published, and all instances serialize handoff/startup cleanup.
 */
class PddQrTempStore(private val appContext: Context) {
    private val prefs = appContext.getSharedPreferences("pdd_qr_temp", Context.MODE_PRIVATE)
    private val tracker = PddQrPendingTracker(prefs)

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
            synchronized(globalLock) {
                deleteTrackedLocked()
                if (tracker.scanRetryNeeded()) {
                    if (scanOrphansLocked()) tracker.setScanRetryNeeded(false)
                }
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "${PddQrPolicy.FILE_NAME_PREFIX}${System.currentTimeMillis()}.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, PddQrMediaPolicy.RELATIVE_DIR)
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
                // 先确认持久化跟踪成功，再写入并发布，避免进程终止后留下无句柄的相册项。
                if (!tracker.track(uri.toString())) {
                    runCatching { resolver.delete(uri, null, null) }
                    return false
                }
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
                    val removed = runCatching { resolver.delete(uri, null, null) }.isSuccess
                    if (removed) tracker.untrack(uri.toString()) else tracker.track(uri.toString())
                    false
                }
            }
        } catch (_: Exception) {
            false
        } finally {
            decoded?.recycle()
            framed?.recycle()
        }
    }

    fun delete() {
        synchronized(globalLock) { deleteTrackedLocked() }
    }

    private fun deleteTrackedLocked() {
        val resolver = appContext.contentResolver
        val remaining = mutableSetOf<String>()
        for (raw in tracker.snapshot()) {
            try {
                val uri = Uri.parse(raw)
                // delete() 返回 0 表示已经不存在，同样无需继续跟踪。
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
                remaining.add(raw)
            }
        }
        tracker.replace(remaining)
    }

    /**
     * Called on application startup. Clears tracked URIs and, on Android 10+, removes
     * owned rows in Pictures/AynuAio verified by package ownership. Older versions only
     * delete tracked URIs. Failures persist a retry flag and remaining URI set.
     */
    fun cleanupStaleOnStartup(): Boolean {
        synchronized(globalLock) {
            deleteTrackedLocked()
            val trackedRemaining = tracker.snapshot().isNotEmpty()
            val scanOk = if (PddQrMediaPolicy.canScanUntracked(Build.VERSION.SDK_INT)) {
                scanOrphansLocked()
            } else {
                true
            }
            val ok = !trackedRemaining && scanOk
            tracker.setScanRetryNeeded(!ok)
            return ok
        }
    }

    private fun scanOrphansLocked(): Boolean {
        if (!PddQrMediaPolicy.canScanUntracked(Build.VERSION.SDK_INT)) return true
        val resolver = appContext.contentResolver
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME
        )
        val selection =
            "${MediaStore.MediaColumns.RELATIVE_PATH} IN (?, ?) AND " +
                "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ? AND " +
                "${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?"
        val args = arrayOf(
            PddQrMediaPolicy.RELATIVE_DIR,
            PddQrMediaPolicy.RELATIVE_PATH_SLASH,
            "${PddQrPolicy.FILE_NAME_PREFIX}%",
            appContext.packageName
        )
        return try {
            resolver.query(collection, projection, selection, args, null)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val ownerCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.OWNER_PACKAGE_NAME)
                val pathCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                var allOk = true
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol)
                    val owner = cursor.getString(ownerCol)
                    val path = cursor.getString(pathCol)
                    if (!PddQrMediaPolicy.isOwnedOrphan(
                            Build.VERSION.SDK_INT, appContext.packageName, owner, path, name
                        )
                    ) continue
                    val id = cursor.getLong(idCol)
                    val deleted = runCatching {
                        resolver.delete(ContentUris.withAppendedId(collection, id), null, null)
                    }.isSuccess
                    if (!deleted) allOk = false
                }
                allOk
            } ?: false
        } catch (_: Exception) {
            false
        } catch (_: LinkageError) {
            false
        }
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
        /** Shared across controller and startup instances so cleanup cannot race a QR handoff. */
        private val globalLock = Any()
    }
}
