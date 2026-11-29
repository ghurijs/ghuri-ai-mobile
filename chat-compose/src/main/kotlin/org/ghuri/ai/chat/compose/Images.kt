// Pictures: a sent photo's thumbnail (https from the product's host), a tool's picture (base64 from the core), and
// the full-screen view. No image library: a small cache and the platform's decoder.
package org.ghuri.ai.chat.compose

import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/**
 * Loading and decoding pictures whose bytes come from outside (a product's thumbnail URL, a tool's output): every
 * size is capped, and nothing is decoded at more than the size it is shown at.
 */
internal object Pictures {
    /** At most this many bytes are read from a thumbnail URL. */
    const val MAX_DOWNLOAD: Int = 8 * 1024 * 1024

    /** At most this many base64 characters are decoded (about 9 MB of image). */
    const val MAX_BASE64: Int = 12 * 1024 * 1024

    /** A picture claiming more pixels than this is not decoded at all (a decompression bomb). */
    const val MAX_PIXELS: Long = 50L * 1000 * 1000

    /** The longest edge a picture is decoded at: enough for the full-screen view on a phone. */
    const val MAX_EDGE: Int = 1280

    val cache = object : LruCache<String, ImageBitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    /** A thumbnail over https only (Ghuri AI accepts only the product's own hosts for it); null when it fails. */
    suspend fun load(url: String): ImageBitmap? {
        cache.get(url)?.let { return it }
        if (!url.startsWith("https://", ignoreCase = true)) return null
        return withContext(Dispatchers.IO) {
            try {
                val c = URL(url).openConnection() as HttpsURLConnection
                c.instanceFollowRedirects = false
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                try {
                    if (c.responseCode != 200) return@withContext null
                    if (c.contentLengthLong > MAX_DOWNLOAD) return@withContext null
                    val bytes = c.inputStream.use { readCapped(it, MAX_DOWNLOAD) } ?: return@withContext null
                    decodeBounded(bytes)?.also { cache.put(url, it) }
                } finally {
                    c.disconnect()
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    /** The whole stream, or null as soon as it passes [max] bytes. */
    fun readCapped(input: InputStream, max: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > max) return null
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    /** Decodes at most [maxEdge] on the longest side; null for an unreadable picture or one with too many pixels. */
    fun decodeBounded(bytes: ByteArray, maxEdge: Int = MAX_EDGE): ImageBitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0 || w.toLong() * h > MAX_PIXELS) {
            null
        } else {
            var sample = 1
            while (maxOf(w, h) / sample > maxEdge) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.asImageBitmap()
        }
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    }

    /** A tool's base64 picture, with the same caps. Call off the main thread. */
    fun decodeBase64(data: String): ImageBitmap? {
        if (data.length > MAX_BASE64) return null
        val bytes = try {
            Base64.decode(data, Base64.DEFAULT)
        } catch (_: Exception) {
            return null
        }
        return decodeBounded(bytes)
    }
}

/** A picture from [url] (https), with a placeholder while it loads or when it cannot. */
@Composable
internal fun UrlPicture(url: String?, description: String, modifier: Modifier, onOpen: ((ImageBitmap) -> Unit)? = null) {
    var bitmap by remember(url) { mutableStateOf(url?.let { Pictures.cache.get(it) }) }
    LaunchedEffect(url) { if (url != null && bitmap == null) bitmap = Pictures.load(url) }
    PictureBox(bitmap, description, modifier, onOpen)
}

/** A tool's picture (base64), decoded off the main thread. */
@Composable
internal fun Base64Picture(data: String, description: String, modifier: Modifier, onOpen: ((ImageBitmap) -> Unit)?) {
    var bitmap by remember(data) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(data) { bitmap = withContext(Dispatchers.Default) { Pictures.decodeBase64(data) } }
    PictureBox(bitmap, description, modifier, onOpen)
}

@Composable
internal fun PictureBox(bitmap: ImageBitmap?, description: String, modifier: Modifier, onOpen: ((ImageBitmap) -> Unit)?) {
    val colors = GhuriChatTheme.colors
    val shape = GhuriChatTheme.shapes.photo
    Box(
        modifier
            .clip(shape)
            .background(colors.composer)
            .then(
                if (bitmap != null && onOpen != null) {
                    Modifier.clickable { onOpen(bitmap) }.semantics { role = Role.Image }
                } else {
                    Modifier
                },
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(Icons.Outlined.Image, contentDescription = null, tint = colors.muted, modifier = Modifier.size(32.dp))
        }
    }
}

/** A picture over the whole screen, closed with the button or Back. */
@Composable
internal fun FullScreenPicture(bitmap: ImageBitmap, description: String, closeLabel: String, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Image(
                bitmap,
                contentDescription = description,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                Icon(Icons.Outlined.Close, contentDescription = closeLabel, tint = Color.White)
            }
        }
    }
}
