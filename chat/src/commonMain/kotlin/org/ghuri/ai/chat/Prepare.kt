// Getting a photo ready to upload: the limits and naming of the widget's core/prepare.ts and client.ts. The pixels
// (decode, orient, scale, re-encode, which drops metadata such as the phone's location) are per platform.
package org.ghuri.ai.chat

import kotlin.math.max

/** Photo defaults (Ghuri AI takes at most 10 per message; Commerce's limit is 5 MB). */
public object AttachmentDefaults {
    public val accept: List<String> = listOf("image/jpeg", "image/png", "image/webp", "image/gif")
    public const val MAX_COUNT: Int = 10
    public const val MAX_BYTES: Long = 5L * 1024 * 1024
    public const val MAX_EDGE: Int = 2048
}

/**
 * When the app's assistant sees photos (`vision`): Ghuri AI shows the model pictures of at most 1,600 px and 1.5 MB,
 * so photos are scaled to 1,568 px and kept under 1 MB.
 */
public object VisionDefaults {
    public const val MAX_EDGE: Int = 1568
    public const val TARGET_BYTES: Long = 1_000_000
}

private val EXTENSIONS = mapOf(
    "image/jpeg" to "jpg",
    "image/png" to "png",
    "image/webp" to "webp",
    "image/gif" to "gif",
)

/** Extensions of picture types, replaced when the picture's type changes (any other dot stays part of the stem). */
private val PICTURE_EXTENSION = Regex("\\.(jpe?g|jfif|png|webp|gif|heic|heif|avif|bmp|tiff?)$", RegexOption.IGNORE_CASE)

/**
 * The file name for a picture of [contentType]: "homepage.png" re-encoded as JPEG becomes "homepage.jpg". A name whose
 * extension already fits is kept; one without a picture extension gets one added.
 */
public fun nameFor(name: String, contentType: String): String {
    val ext = EXTENSIONS[contentType] ?: return name
    val current = PICTURE_EXTENSION.find(name)?.groupValues?.get(1)?.lowercase()
    val fits = current == ext || (ext == "jpg" && (current == "jpeg" || current == "jfif"))
    if (fits) return name
    return "${if (current != null) name.dropLast(current.length + 1) else name}.$ext"
}

/** The size to draw at: the longest edge at most [maxEdge], never enlarged. */
public fun scaledSize(width: Int, height: Int, maxEdge: Int): Pair<Int, Int> {
    val longest = max(width, height)
    if (longest == 0 || longest <= maxEdge) return width to height
    val k = maxEdge.toDouble() / longest
    return max(1, jsRound(width * k)) to max(1, jsRound(height * k))
}

/** `Math.round`: halves go up (towards +∞), not to even. */
internal fun jsRound(x: Double): Int = kotlin.math.floor(x + 0.5).toInt()

/**
 * Scales a photo so its longest edge is at most `maxEdge`, turns it upright and re-encodes it (dropping its metadata).
 * A GIF is kept as it is. Where a picture cannot be decoded, it is returned unchanged and the product's checks decide.
 */
public fun interface ImagePreparer {
    public suspend fun prepare(
        bytes: ByteArray,
        contentType: String,
        maxEdge: Int,
        targetBytes: Long?,
    ): PreparedImage
}

/** The platform's own preparer (Android: BitmapFactory; iOS: ImageIO). */
internal expect fun platformImagePreparer(): ImagePreparer
