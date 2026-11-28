// Getting a photo ready to upload on Android, as the widget's prepare.ts does in the browser: decode, turn it upright
// from its EXIF orientation, scale the longest edge to at most maxEdge (never enlarged), re-encode. Re-encoding drops
// all metadata, the phone's location included. A GIF is kept as it is. With targetBytes, a picture still larger is
// re-encoded smaller: as JPEG when it is opaque, as WebP when it has transparent pixels. HEIC becomes JPEG.
package org.ghuri.ai.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

internal object AndroidImagePreparer : ImagePreparer {
    private const val QUALITY = 85
    private const val LOWER_QUALITY = 70

    override suspend fun prepare(bytes: ByteArray, contentType: String, maxEdge: Int, targetBytes: Long?): PreparedImage =
        withContext(Dispatchers.Default) { prepareNow(bytes, contentType, maxEdge, targetBytes) }

    internal fun prepareNow(bytes: ByteArray, contentType: String, maxEdge: Int, targetBytes: Long?): PreparedImage {
        if (contentType == "image/gif") return PreparedImage(bytes, contentType)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return PreparedImage(bytes, contentType)
        val orientation = try {
            ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val swaps = orientation in setOf(
            ExifInterface.ORIENTATION_TRANSPOSE,
            ExifInterface.ORIENTATION_ROTATE_90,
            ExifInterface.ORIENTATION_TRANSVERSE,
            ExifInterface.ORIENTATION_ROTATE_270,
        )
        val uprightW = if (swaps) bounds.outHeight else bounds.outWidth
        val uprightH = if (swaps) bounds.outWidth else bounds.outHeight
        val (w, h) = scaledSize(uprightW, uprightH, maxEdge)
        // Decode at the smallest power-of-two sample that is still at least the target size (saves memory).
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= (if (swaps) h else w) && bounds.outHeight / (sample * 2) >= (if (swaps) w else h)) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return PreparedImage(bytes, contentType, uprightW, uprightH)
        val bitmap = upright(decoded, orientation, w, h)
        try {
            val type = encodableType(contentType, bitmap)
            val first = encode(bitmap, type, QUALITY) ?: return PreparedImage(bytes, contentType, uprightW, uprightH)
            var best = first
            var bestType = type
            if (targetBytes != null && first.size > targetBytes) {
                val smallerType = if (isOpaque(bitmap)) "image/jpeg" else "image/webp"
                var smaller = encode(bitmap, smallerType, QUALITY)
                if (smaller != null && smaller.size > targetBytes) {
                    val lower = encode(bitmap, smallerType, LOWER_QUALITY)
                    if (lower != null && lower.size < smaller.size) smaller = lower
                }
                if (smaller != null && smaller.size < best.size) {
                    best = smaller
                    bestType = smallerType
                }
            }
            return PreparedImage(best, bestType, bitmap.width, bitmap.height)
        } finally {
            bitmap.recycle()
            if (decoded !== bitmap) decoded.recycle()
        }
    }

    /** JPEG, PNG and WebP are written in their own type; anything else (HEIC, …) as JPEG, or PNG when transparent. */
    private fun encodableType(contentType: String, bitmap: Bitmap): String = when (contentType) {
        "image/jpeg", "image/png", "image/webp" -> contentType
        else -> if (isOpaque(bitmap)) "image/jpeg" else "image/png"
    }

    private fun upright(src: Bitmap, orientation: Int, w: Int, h: Int): Bitmap {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.setRotate(90f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> m.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.setRotate(-90f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> m.setRotate(-90f)
        }
        val turned = if (m.isIdentity) src else Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        if (turned.width == w && turned.height == h) return turned
        val scaled = Bitmap.createScaledBitmap(turned, w, h, true)
        if (turned !== src && turned !== scaled) turned.recycle()
        return scaled
    }

    /** No transparent pixel. Unknown counts as transparent (keeps it safe). */
    internal fun isOpaque(bitmap: Bitmap): Boolean {
        if (!bitmap.hasAlpha()) return true
        val row = IntArray(bitmap.width)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            for (p in row) if (p ushr 24 != 0xFF) return false
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun encode(bitmap: Bitmap, type: String, quality: Int): ByteArray? {
        val format = when (type) {
            "image/jpeg" -> Bitmap.CompressFormat.JPEG
            "image/png" -> Bitmap.CompressFormat.PNG
            "image/webp" -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
            else -> return null
        }
        val out = ByteArrayOutputStream()
        // JPEG has no transparency: draw a transparent picture on white rather than black.
        val src = if (format == Bitmap.CompressFormat.JPEG && bitmap.hasAlpha()) onWhite(bitmap) else bitmap
        return try {
            if (src.compress(format, quality, out)) out.toByteArray() else null
        } finally {
            if (src !== bitmap) src.recycle()
        }
    }

    private fun onWhite(bitmap: Bitmap): Bitmap {
        val copy = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(copy)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(bitmap, 0f, 0f, null)
        return copy
    }
}
