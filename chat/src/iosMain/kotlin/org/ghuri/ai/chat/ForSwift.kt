// For Swift (ios/Adapter/GhuriChatAdapter.swift): what Swift cannot do well on its own.
// - Bytes cross between Foundation's Data and Kotlin's ByteArray in one copy, not one call per byte (a photo is
//   megabytes): picked photos, and an app's PhotoUploader.
// - A JSON value as its JSON text. A JsonObject or JsonArray reaches Swift as an NSDictionary or NSArray (they are a
//   Map and a List), which loses the key order and the numbers as written; the text keeps both.
package org.ghuri.ai.chat

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import platform.Foundation.NSData
import platform.Foundation.create
import platform.posix.memcpy

/** A picked photo from its bytes as Swift read them. */
@OptIn(ExperimentalForeignApi::class)
public fun photoSourceOf(data: NSData, name: String, contentType: String): PhotoSource =
    PhotoSource(byteArrayOf(data), name, contentType)

/** [data]'s bytes, copied. */
@OptIn(ExperimentalForeignApi::class)
public fun byteArrayOf(data: NSData): ByteArray {
    val size = data.length.toInt()
    val out = ByteArray(size)
    if (size > 0) out.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
    return out
}

/** [bytes] as Foundation's Data (copied), e.g. for an app's own PhotoUploader written in Swift. */
@OptIn(ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)
public fun nsDataOf(bytes: ByteArray): NSData =
    if (bytes.isEmpty()) NSData() else bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }

/** [element] as JSON text, exactly as the core holds it (keys in order, numbers as written). */
public fun jsonText(element: JsonElement): String = element.toString()

/** JSON text as the core's JSON value (for Swift code that builds core values, e.g. tests). Throws on bad JSON. */
@Throws(IllegalArgumentException::class)
public fun jsonElementOf(text: String): JsonElement = Json.parseToJsonElement(text)
