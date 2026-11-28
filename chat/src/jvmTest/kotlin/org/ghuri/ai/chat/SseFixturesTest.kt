// The SSE parser's cases of the widget's test/sse.test.ts that read recorded streams.
package org.ghuri.ai.chat

import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SseFixturesTest {
    private val fixtures = listOf(
        "read-answer.sse", "paused.sse", "approved.sse", "token-expired.sse", "too-long.sse", "answer-cut.sse",
        "step-limit.sse", "allowable.sse", "allow-granted.sse", "allowed.sse",
    )

    @Test
    fun `parses every recorded stream, ending with data-turn then finish`() {
        for (name in fixtures) {
            val chunks = parseSse(fixture(name))
            assertEquals("start", chunks.first().type, name)
            assertEquals("data-turn", chunks[chunks.size - 2].type, name)
            assertEquals("finish", chunks.last().type, name)
        }
    }

    @Test
    fun `gives the same chunks however the text is split`() {
        val text = fixture("read-answer.sse")
        val whole = parseSse(text)
        val parser = SseParser()
        val pieces = mutableListOf<StreamChunk>()
        for (ch in text) pieces.addAll(parser.push(ch.toString()))
        pieces.addAll(parser.end())
        assertEquals(whole, pieces)
        assertTrue(parser.done)
    }

    @Test
    fun `reads bytes as they arrive, including Bangla split inside a character`() {
        val bytes = fixture("read-answer.sse").encodeToByteArray()
        val parser = SseParser()
        val decoder = Utf8Decoder()
        val out = mutableListOf<StreamChunk>()
        var i = 0
        while (i < bytes.size) {
            val part = bytes.copyOfRange(i, minOf(bytes.size, i + 3))
            out.addAll(parser.push(decoder.decode(part)))
            i += 3
        }
        out.addAll(parser.push(decoder.end()))
        out.addAll(parser.end())
        assertEquals(parseSse(fixture("read-answer.sse")), out)
        val text = out.filter { it.type == "text-delta" }.joinToString("") { it["delta"]!!.jsonPrimitive.content }
        assertTrue(text.contains("আপনার স্টোরে ২টি লাল শাড়ি আছে।"))
    }
}
