// Getting a photo ready to upload on iOS, as the widget's prepare.ts does in the browser: decode (HEIC included),
// turn it upright from its orientation, scale the longest edge to at most maxEdge (never enlarged), re-encode. The new
// picture carries no metadata, the phone's location included. A GIF is kept as it is. With targetBytes, a picture
// still larger is re-encoded as JPEG when it is opaque; iOS cannot write WebP, so a transparent one stays as it is
// (as in Safari): transparency is never lost.
@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package org.ghuri.ai.chat

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageGetAlphaInfo
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSData
import platform.Foundation.create
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIImagePNGRepresentation
import platform.posix.memcpy

internal object IosImagePreparer : ImagePreparer {
    private const val QUALITY = 0.85
    private const val LOWER_QUALITY = 0.7

    override suspend fun prepare(bytes: ByteArray, contentType: String, maxEdge: Int, targetBytes: Long?): PreparedImage =
        withContext(Dispatchers.Default) { prepareNow(bytes, contentType, maxEdge, targetBytes) }

    internal fun prepareNow(bytes: ByteArray, contentType: String, maxEdge: Int, targetBytes: Long?): PreparedImage {
        if (contentType == "image/gif" || bytes.isEmpty()) return PreparedImage(bytes, contentType)
        // A UIImage made from data has scale 1 and reports its upright size; drawing it applies the orientation.
        val image = UIImage.imageWithData(bytes.toNSData()) ?: return PreparedImage(bytes, contentType)
        val (uprightW, uprightH) = image.size.useContents { width.toInt() to height.toInt() }
        if (uprightW <= 0 || uprightH <= 0) return PreparedImage(bytes, contentType)
        val (w, h) = scaledSize(uprightW, uprightH, maxEdge)
        val format = UIGraphicsImageRendererFormat.preferredFormat().apply {
            scale = 1.0
            opaque = false
        }
        val renderer = UIGraphicsImageRenderer(size = CGSizeMake(w.toDouble(), h.toDouble()), format = format)
        val drawn = renderer.imageWithActions { _ -> image.drawInRect(CGRectMake(0.0, 0.0, w.toDouble(), h.toDouble())) }
        val opaque = contentType == "image/jpeg" || isOpaque(drawn)
        // JPEG and PNG are written in their own type; HEIC and anything else as JPEG, or PNG when transparent.
        // iOS cannot write WebP: a WebP becomes PNG, as Safari's canvas gives back.
        val type = when (contentType) {
            "image/jpeg" -> "image/jpeg"
            "image/png" -> "image/png"
            "image/webp" -> "image/png"
            else -> if (opaque) "image/jpeg" else "image/png"
        }
        val first = encode(drawn, type, QUALITY) ?: return PreparedImage(bytes, contentType, uprightW, uprightH)
        var best = first
        var bestType = type
        if (targetBytes != null && first.size > targetBytes && opaque) {
            var smaller = encode(drawn, "image/jpeg", QUALITY)
            if (smaller != null && smaller.size > targetBytes) {
                val lower = encode(drawn, "image/jpeg", LOWER_QUALITY)
                if (lower != null && lower.size < smaller.size) smaller = lower
            }
            if (smaller != null && smaller.size < best.size) {
                best = smaller
                bestType = "image/jpeg"
            }
        }
        return PreparedImage(best, bestType, w, h)
    }

    private fun encode(image: UIImage, type: String, quality: Double): ByteArray? {
        val data = when (type) {
            "image/jpeg" -> UIImageJPEGRepresentation(image, quality)
            "image/png" -> UIImagePNGRepresentation(image)
            else -> null
        }
        return data?.toByteArray()
    }

    /** No transparent pixel. Unknown counts as transparent (keeps it safe). */
    internal fun isOpaque(image: UIImage): Boolean {
        val cg = image.CGImage ?: return false
        val info = CGImageGetAlphaInfo(cg)
        if (info == CGImageAlphaInfo.kCGImageAlphaNone || info == CGImageAlphaInfo.kCGImageAlphaNoneSkipLast ||
            info == CGImageAlphaInfo.kCGImageAlphaNoneSkipFirst
        ) {
            return true
        }
        val (w, h) = image.size.useContents { width.toInt() to height.toInt() }
        if (w <= 0 || h <= 0) return false
        val pixels = ByteArray(w * h * 4)
        val space = CGColorSpaceCreateDeviceRGB()
        try {
            pixels.usePinned { pinned ->
                val ctx = CGBitmapContextCreate(
                    pinned.addressOf(0), w.toULong(), h.toULong(), 8u, (w * 4).toULong(), space,
                    CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value,
                ) ?: return false
                try {
                    CGContextDrawImage(ctx, CGRectMake(0.0, 0.0, w.toDouble(), h.toDouble()), cg)
                } finally {
                    CGContextRelease(ctx)
                }
            }
        } finally {
            CGColorSpaceRelease(space)
        }
        var i = 3
        while (i < pixels.size) {
            if (pixels[i] != 0xFF.toByte()) return false
            i += 4
        }
        return true
    }
}

internal fun ByteArray.toNSData(): NSData = usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

internal fun NSData.toByteArray(): ByteArray {
    val n = length.toInt()
    val out = ByteArray(n)
    if (n > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}
