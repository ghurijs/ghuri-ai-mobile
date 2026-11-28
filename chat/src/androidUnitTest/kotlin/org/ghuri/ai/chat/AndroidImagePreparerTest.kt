// The Android photo preparer on real bitmaps (Robolectric's native graphics: Android's own image code, on the JVM).
package org.ghuri.ai.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class AndroidImagePreparerTest {
    /** Smooth colours with a little grain, like a photo; a transparent left half when asked. */
    private fun picture(w: Int, h: Int, transparent: Boolean = false): Bitmap {
        val random = Random(42)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val row = IntArray(w)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val g = random.nextInt(30)
                row[x] = if (transparent && x < w / 2) Color.TRANSPARENT
                else Color.argb(255, (x * 200 / w) + g, (y * 200 / h) + g, 128 + g)
            }
            b.setPixels(row, 0, w, 0, y, w, 1)
        }
        return b
    }

    private fun encode(b: Bitmap, format: Bitmap.CompressFormat, quality: Int = 90): ByteArray =
        ByteArrayOutputStream().also { b.compress(format, quality, it) }.toByteArray()

    private fun size(bytes: ByteArray): Pair<Int, Int> {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        return o.outWidth to o.outHeight
    }

    @Test
    fun scalesTheLongestEdgeAndKeepsAPngAPng() {
        val png = encode(picture(3000, 1000), Bitmap.CompressFormat.PNG)
        val out = AndroidImagePreparer.prepareNow(png, "image/png", 1568, null)
        assertEquals("image/png", out.contentType)
        assertEquals(1568 to 523, out.width to out.height)
        assertEquals(1568 to 523, size(out.bytes))
    }

    @Test
    fun neverEnlargesAndKeepsAGifAsItIs() {
        val jpeg = encode(picture(300, 200), Bitmap.CompressFormat.JPEG)
        val out = AndroidImagePreparer.prepareNow(jpeg, "image/jpeg", 2048, null)
        assertEquals("image/jpeg", out.contentType)
        assertEquals(300 to 200, out.width to out.height)
        val gif = byteArrayOf(0x47, 0x49, 0x46, 0x38, 0x39, 0x61)
        assertArrayEquals(gif, AndroidImagePreparer.prepareNow(gif, "image/gif", 100, null).bytes)
    }

    @Test
    fun anOpaquePictureOverTheTargetBecomesASmallerJpeg() {
        val png = encode(picture(1568, 1000), Bitmap.CompressFormat.PNG)
        val out = AndroidImagePreparer.prepareNow(png, "image/png", 1568, 200_000)
        println("opaque PNG ${png.size} bytes -> ${out.contentType} ${out.bytes.size} bytes")
        assertEquals("image/jpeg", out.contentType)
        assertTrue(out.bytes.size < png.size)
    }

    @Test
    fun aTransparentPictureOverTheTargetBecomesWebpKeepingItsTransparency() {
        val png = encode(picture(800, 400, transparent = true), Bitmap.CompressFormat.PNG)
        val out = AndroidImagePreparer.prepareNow(png, "image/png", 1568, 10_000)
        assertTrue(out.contentType == "image/webp" || out.contentType == "image/png")
        val back = BitmapFactory.decodeByteArray(out.bytes, 0, out.bytes.size)
        assertEquals(0, Color.alpha(back.getPixel(10, 10)))
    }

    @Test
    fun turnsAPictureUprightFromItsExifOrientationAndDropsTheMetadata() {
        val file = File.createTempFile("photo", ".jpg")
        file.writeBytes(encode(picture(400, 200), Bitmap.CompressFormat.JPEG))
        ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setAttribute(ExifInterface.TAG_GPS_LATITUDE, "23/1,48/1,0/1")
            setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
            saveAttributes()
        }
        val jpeg = file.readBytes()
        file.delete()
        val out = AndroidImagePreparer.prepareNow(jpeg, "image/jpeg", 2048, null)
        assertEquals(200 to 400, out.width to out.height)
        assertEquals(200 to 400, size(out.bytes))
        val exif = ExifInterface(out.bytes.inputStream())
        assertEquals(null, exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
    }

    @Test
    fun somethingThatIsNotAPictureIsSentUnchanged() {
        val bytes = "not a picture".encodeToByteArray()
        val out = AndroidImagePreparer.prepareNow(bytes, "image/heic", 2048, null)
        assertArrayEquals(bytes, out.bytes)
        assertEquals("image/heic", out.contentType)
    }
}
