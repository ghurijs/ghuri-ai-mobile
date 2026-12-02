// The SSE parser's cases from the widget's test/sse.test.ts that need no fixture file (they run on every target,
// iOS included); the recorded streams are in jvmTest/SseFixturesTest.kt.
package org.ghuri.ai.chat

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SseTest {
    private fun obj(s: String) = Json.parseToJsonElement(s)

    @Test
    fun aCrlfSplitAcrossTwoReadsIsOneLineBreakNotAnEventBoundary() {
        val parser = SseParser()
        val out = parser.push("data: {\"type\":\"a\",\r") +
            parser.push("\ndata: \"n\":1}\r\n\r\n") +
            parser.push("data: {\"type\":\"b\"}\r") +
            parser.push("\n\r\n")
        assertEquals(listOf(obj("""{"type":"a","n":1}"""), obj("""{"type":"b"}""")), out)
    }

    @Test
    fun handlesCrlfCommentsSeveralDataLinesAndALastEventWithoutItsBlankLine() {
        val text = ": keep-alive\r\n\r\ndata: {\"type\":\"a\",\r\ndata: \"n\":1}\r\n\r\ndata: not json\n\ndata: {\"type\":\"b\"}"
        assertEquals(listOf(obj("""{"type":"a","n":1}"""), obj("""{"type":"b"}""")), parseSse(text))
    }

    @Test
    fun keepAliveCommentsAreSkippedWhereverTheyFall() {
        // Ghuri AI sends `: keep-alive` after 15 s of silence: before, between and after events, in any line ending,
        // split across reads. Never a chunk, and never the end of the stream.
        val events = listOf("""{"type":"start"}""", """{"type":"text-delta","id":"1","delta":"ক"}""", """{"type":"finish"}""")
        val plain = events.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n"
        for (nl in listOf("\n", "\r\n")) {
            val keep = ": keep-alive$nl$nl"
            val kept = keep + keep + events.joinToString("") { "data: $it$nl$nl$keep" } + "data: [DONE]$nl$nl$keep"
            assertEquals(events.map { obj(it) }, parseSse(kept))
            for (piece in 1..9) {
                val parser = SseParser()
                val out = kept.chunked(piece).flatMap { parser.push(it) } + parser.end()
                assertEquals(parseSse(plain), out, "pieces of $piece characters")
                assertTrue(parser.done)
            }
        }
        // A stream of nothing but keep-alives (the model is thinking) gives no chunk and is not done.
        val waiting = SseParser()
        assertEquals(emptyList(), waiting.push(": keep-alive\n\n: keep-alive\n\n") + waiting.end())
        assertFalse(waiting.done)
        // A comment inside an event does not hide its data.
        assertEquals(listOf(obj("""{"type":"a"}""")), parseSse(": keep-alive\ndata: {\"type\":\"a\"}\n\n"))
    }

    @Test
    fun doneEndsTheStreamAndChunksWithoutAStringTypeAreSkipped() {
        val parser = SseParser()
        val out = parser.push("data: {\"type\":1}\n\ndata: [1,2]\n\ndata:{\"type\":\"x\"}\n\ndata: [DONE]\n\n")
        assertEquals(listOf(obj("""{"type":"x"}""")), out)
        assertTrue(parser.done)
        assertFalse(SseParser().done)
    }

    @Test
    fun utf8SplitInsideACharacterIsHeldUntilItsLastByte() {
        val bytes = "আপনার স্টোরে ২টি".encodeToByteArray()
        for (piece in 1..5) {
            val d = Utf8Decoder()
            val sb = StringBuilder()
            var i = 0
            while (i < bytes.size) {
                val part = bytes.copyOfRange(i, minOf(bytes.size, i + piece))
                sb.append(d.decode(part))
                i += piece
            }
            sb.append(d.end())
            assertEquals("আপনার স্টোরে ২টি", sb.toString(), "pieces of $piece bytes")
        }
    }
}
