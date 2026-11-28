// The iOS photo preparer on real pictures drawn here (runs on the simulator).
@file:OptIn(ExperimentalForeignApi::class)

package org.ghuri.ai.chat

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.UIKit.UIColor
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIImageOrientation
import platform.UIKit.UIImagePNGRepresentation
import platform.UIKit.UIRectFill
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IosImagePreparerTest {
    /** A picture of [w] × [h] pixels: noise (so it does not compress to nothing), opaque or with a transparent half. */
    private fun picture(w: Int, h: Int, transparent: Boolean = false, step: Int = 16): UIImage {
        val format = UIGraphicsImageRendererFormat.preferredFormat().apply {
            scale = 1.0
            opaque = false
        }
        val random = Random(42)
        return UIGraphicsImageRenderer(size = CGSizeMake(w.toDouble(), h.toDouble()), format = format).imageWithActions { _ ->
            for (x in 0 until w step step) for (y in 0 until h step step) {
                if (transparent && x < w / 2) continue
                // Smooth colours with a little grain, like a photo (JPEG does well on it, PNG does not).
                val grain = random.nextDouble() * 0.15
                UIColor(red = x.toDouble() / w * 0.8 + grain, green = y.toDouble() / h * 0.8 + grain, blue = 0.5 + grain, alpha = 1.0).setFill()
                UIRectFill(CGRectMake(x.toDouble(), y.toDouble(), step.toDouble(), step.toDouble()))
            }
        }
    }

    private fun size(bytes: ByteArray): Pair<Int, Int> {
        val image = assertNotNull(UIImage.imageWithData(bytes.toNSData()))
        return image.size.useContents { width.toInt() to height.toInt() }
    }

    @Test
    fun scalesTheLongestEdgeAndKeepsAPngAPng() {
        val png = UIImagePNGRepresentation(picture(3000, 1000))!!.toByteArray()
        val out = IosImagePreparer.prepareNow(png, "image/png", 1568, null)
        assertEquals("image/png", out.contentType)
        assertEquals(1568 to 523, out.width to out.height)
        assertEquals(1568 to 523, size(out.bytes))
    }

    @Test
    fun neverEnlargesAndKeepsAGifAsItIs() {
        val jpeg = UIImageJPEGRepresentation(picture(300, 200), 0.9)!!.toByteArray()
        val out = IosImagePreparer.prepareNow(jpeg, "image/jpeg", 2048, null)
        assertEquals("image/jpeg", out.contentType)
        assertEquals(300 to 200, out.width to out.height)
        val gif = byteArrayOf(0x47, 0x49, 0x46, 0x38, 0x39, 0x61)
        assertTrue(IosImagePreparer.prepareNow(gif, "image/gif", 100, null).bytes.contentEquals(gif))
    }

    @Test
    fun anOpaquePictureOverTheTargetBecomesASmallerJpeg() {
        val png = UIImagePNGRepresentation(picture(1568, 1000, step = 2))!!.toByteArray()
        val out = IosImagePreparer.prepareNow(png, "image/png", 1568, 200_000)
        println("opaque PNG ${png.size} bytes -> ${out.contentType} ${out.bytes.size} bytes")
        assertEquals("image/jpeg", out.contentType)
        assertTrue(out.bytes.size < png.size)
    }

    @Test
    fun aTransparentPictureStaysPngTransparencyIsNeverLost() {
        val png = UIImagePNGRepresentation(picture(800, 400, transparent = true))!!.toByteArray()
        val out = IosImagePreparer.prepareNow(png, "image/png", 1568, 10_000)
        assertEquals("image/png", out.contentType)
        assertTrue(!IosImagePreparer.isOpaque(UIImage.imageWithData(out.bytes.toNSData())!!))
    }

    @Test
    fun turnsAPictureUprightFromItsOrientation() {
        // 400 × 200 pixels stored with "rotate right": upright it is 200 × 400.
        val cg = picture(400, 200).CGImage!!
        val turned = UIImage.imageWithCGImage(cg, 1.0, UIImageOrientation.UIImageOrientationRight)
        val jpeg = UIImageJPEGRepresentation(turned, 0.9)!!.toByteArray()
        val out = IosImagePreparer.prepareNow(jpeg, "image/jpeg", 2048, null)
        assertEquals(200 to 400, out.width to out.height)
        assertEquals(200 to 400, size(out.bytes))
    }

    @Test
    fun somethingThatIsNotAPictureIsSentUnchanged() {
        val bytes = "not a picture".encodeToByteArray()
        val out = IosImagePreparer.prepareNow(bytes, "image/heic", 2048, null)
        assertTrue(out.bytes.contentEquals(bytes))
        assertEquals("image/heic", out.contentType)
    }
}
