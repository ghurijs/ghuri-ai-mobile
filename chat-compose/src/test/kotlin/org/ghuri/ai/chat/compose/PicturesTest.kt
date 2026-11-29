// Pictures from outside (a thumbnail URL, a tool's output) are capped: too many bytes, too many pixels, or too long a
// base64 string give no picture, and a large one is decoded at the size it is shown.
package org.ghuri.ai.chat.compose

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Base64
import java.util.zip.CRC32

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PicturesTest {
    private fun png(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.RED)
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** A PNG header claiming [width] × [height] pixels, with no image data behind it. */
    private fun pngHeader(width: Int, height: Int): ByteArray {
        val ihdr = ByteArrayOutputStream().also {
            DataOutputStream(it).apply {
                writeBytes("IHDR")
                writeInt(width)
                writeInt(height)
                writeByte(8) // bit depth
                writeByte(6) // RGBA
                writeByte(0)
                writeByte(0)
                writeByte(0)
            }
        }.toByteArray()
        val crc = CRC32().apply { update(ihdr) }.value.toInt()
        return ByteArrayOutputStream().also {
            DataOutputStream(it).apply {
                write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
                writeInt(13)
                write(ihdr)
                writeInt(crc)
            }
        }.toByteArray()
    }

    @Test
    fun aBodyOverTheCapIsNotRead() {
        val big = ByteArray(Pictures.MAX_DOWNLOAD + 1)
        assertNull(Pictures.readCapped(ByteArrayInputStream(big), Pictures.MAX_DOWNLOAD))
        val ok = ByteArray(1000) { it.toByte() }
        assertArrayEquals(ok, Pictures.readCapped(ByteArrayInputStream(ok), Pictures.MAX_DOWNLOAD))
    }

    @Test
    fun aPictureWithTooManyPixelsIsNotDecoded() {
        assertNull(Pictures.decodeBounded(pngHeader(30_000, 30_000)))
    }

    @Test
    fun aLargePictureIsDecodedAtTheSizeShown() {
        val decoded = Pictures.decodeBounded(png(4000, 3000), maxEdge = 1280)
        assertNotNull(decoded)
        assertTrue("width ${decoded!!.width}", decoded.width <= 1280)
        assertEquals(4000 / decoded.width, 3000 / decoded.height)
    }

    @Test
    fun base64IsCappedAndChecked() {
        assertNull(Pictures.decodeBase64("A".repeat(Pictures.MAX_BASE64 + 1)))
        assertNull(Pictures.decodeBase64("not base64 at all!"))
        assertNotNull(Pictures.decodeBase64(Base64.getEncoder().encodeToString(png(40, 30))))
    }
}
