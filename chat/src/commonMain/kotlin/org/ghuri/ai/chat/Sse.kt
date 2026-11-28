// Reading Ghuri AI's reply stream: Server-Sent Events whose `data:` lines are AI SDK UI message chunks
// (`{"type":"text-delta",…}`), ending with `data: [DONE]`. Ported line by line from the widget's core/sse.ts; the
// recorded streams in contract/ test it.
package org.ghuri.ai.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One parsed chunk: a JSON object with a string `type`. Unknown types are passed through and ignored by the client. */
public typealias StreamChunk = JsonObject

/** The chunk's `type`. */
public val StreamChunk.type: String get() = (this["type"] as JsonPrimitive).content

private val sseJson = Json { ignoreUnknownKeys = true }

/** Parse a complete SSE text (tests, or a body read in one go). */
public fun parseSse(text: String): List<StreamChunk> {
    val parser = SseParser()
    val out = parser.push(text).toMutableList()
    out.addAll(parser.end())
    return out
}

/**
 * An incremental SSE parser: feed it text as it arrives, get back the chunks whose events are complete. Handles events
 * split across reads, `\r\n` line endings, comment lines and several `data:` lines per event (joined with `\n`).
 */
public class SseParser {
    private var buffer = StringBuilder()

    /** A `\r` that ended the last read: it may be the first half of a `\r\n` split across two reads. */
    private var carry = ""

    /** True once `data: [DONE]` was seen. */
    public var done: Boolean = false
        private set

    public fun push(text: String): List<StreamChunk> {
        var t = carry + text
        carry = ""
        if (t.endsWith('\r')) {
            carry = "\r"
            t = t.dropLast(1)
        }
        buffer.append(t.replace(CRLF, "\n"))
        val out = mutableListOf<StreamChunk>()
        var end = buffer.indexOf("\n\n")
        while (end != -1) {
            val event = buffer.substring(0, end)
            buffer = StringBuilder(buffer.substring(end + 2))
            parseEvent(event)?.let { out.add(it) }
            end = buffer.indexOf("\n\n")
        }
        return out
    }

    /** The stream ended: parse what is left (an event without its blank line). */
    public fun end(): List<StreamChunk> {
        carry = ""
        val rest = buffer.toString().trim()
        buffer = StringBuilder()
        if (rest.isEmpty()) return emptyList()
        return listOfNotNull(parseEvent(rest))
    }

    private fun parseEvent(event: String): StreamChunk? {
        val data = mutableListOf<String>()
        for (line in event.split('\n')) {
            if (line.startsWith("data:")) data.add(line.substring(if (line.startsWith("data: ")) 6 else 5))
        }
        if (data.isEmpty()) return null
        val payload = data.joinToString("\n")
        if (payload == "[DONE]") {
            done = true
            return null
        }
        return try {
            val value = sseJson.parseToJsonElement(payload)
            val type = (value as? JsonObject)?.get("type")
            if (value is JsonObject && type is JsonPrimitive && type.isString) value else null
        } catch (_: Exception) {
            null
        }
    }

    private companion object {
        val CRLF = Regex("\r\n?")
    }
}

/**
 * Decodes UTF-8 bytes as they arrive: a character split across two reads (Bangla is three bytes) is kept until its
 * last byte comes, as `TextDecoder` with `stream: true` does.
 */
internal class Utf8Decoder {
    private var pending = ByteArray(0)

    fun decode(bytes: ByteArray, count: Int = bytes.size): String {
        val all = if (pending.isEmpty()) bytes.copyOf(count) else pending + bytes.copyOf(count)
        val cut = completeLength(all)
        pending = all.copyOfRange(cut, all.size)
        return all.decodeToString(0, cut)
    }

    /** The stream ended: whatever is left (a broken character becomes U+FFFD). */
    fun end(): String {
        val rest = pending
        pending = ByteArray(0)
        return rest.decodeToString()
    }

    /** How many leading bytes form whole characters (an unfinished sequence at the end is held back). */
    private fun completeLength(b: ByteArray): Int {
        val n = b.size
        // Look back at most 3 bytes for the start of a multi-byte sequence.
        var i = n - 1
        var back = 0
        while (i >= 0 && back < 4) {
            val v = b[i].toInt() and 0xFF
            if (v and 0xC0 != 0x80) {
                val need = when {
                    v and 0x80 == 0 -> 1
                    v and 0xE0 == 0xC0 -> 2
                    v and 0xF0 == 0xE0 -> 3
                    v and 0xF8 == 0xF0 -> 4
                    else -> 1
                }
                return if (n - i < need) i else n
            }
            i--
            back++
        }
        return n
    }
}
