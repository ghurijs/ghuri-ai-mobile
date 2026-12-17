// A reply that would leave "Working…" on screen: a stream that stays open but never ends (keep-alives and nothing
// else), and a connection that died while the app was away for a moment. The chat gives such a stream up and reads the
// conversation as Ghuri AI has it (recover()), as for any lost connection. Nothing is sent again.
package org.ghuri.ai.chat

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ID = "conversationId-1"
private const val DETAIL = "/v1/conversations/$ID"
private val DELAYS = listOf(1L, 1L, 1L, 1L, 1L, 1L)

class StuckReplyTest {
    private fun saved(): JsonObject = parse(fixture("conversation.json")).jsonObject

    private fun JsonObject.with(vararg fields: Pair<String, JsonElement?>): JsonObject {
        val map = toMutableMap()
        for ((k, v) in fields) if (v == null) map.remove(k) else map[k] = v
        return JsonObject(map)
    }

    private fun lastTurn(status: String, turnId: Int = 1) = buildJsonObject {
        put("turnId", turnId)
        put("status", status)
    }

    private fun finished(status: String = "ok") = jsonReply(saved().with("lastTurn" to lastTurn(status)).toString())

    private fun running() = jsonReply(
        saved().with("turnInProgress" to JsonPrimitive(true), "lastTurn" to lastTurn("running")).toString(),
    )

    private suspend fun streaming(chat: GhuriChat) {
        for (i in 1..200) {
            if (chat.state.value.status == ChatStatus.Streaming && chat.state.value.conversationId == ID) return
            delay(10)
        }
        error("the reply never started")
    }

    private fun FakeApi.count(method: String): Int = requests.count { it.method == method }

    private fun answered(s: ChatState) = (s.messages.last().parts.last() as TextPart).text.contains("Done")

    // --- a reply that never ends -------------------------------------------------------------------------------------

    @Test
    fun `a reply that only sends keep-alives is given up at the time limit, and the saved turn is shown`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", heldReply(fixture("read-answer.sse"), 3, heartbeat = 20))
            .on("GET", DETAIL, finished("error"))
        val chat = makeChat(api, recoverDelays = DELAYS, replyLimitMs = 300)
        withTimeout(5_000) { chat.send("lal saree koto?") }
        val s = chat.state.value
        assertEquals(ChatStatus.Idle, s.status)
        // Ghuri AI recorded the turn as failed: what it saved is shown, marked as cut off. Never sent again.
        assertEquals(Problem(ProblemCode.CutOff), s.problem)
        assertEquals(1, api.count("POST"))
        assertEquals(1, api.count("GET"))
        chat.close()
    }

    @Test
    fun `the reply time limit is longer than Ghuri AI's five-minute turn limit`() {
        assertTrue(Timeouts.REPLY_MS > 5 * 60_000L)
        assertTrue(Timeouts.FOREGROUND_SILENCE_MS > 15_000L)
        assertTrue(Timeouts.FOREGROUND_SILENCE_MS < Timeouts.IDLE_READ_MS)
    }

    // --- back from a short trip away ---------------------------------------------------------------------------------

    @Test
    fun `back on screen - the turn already ended on Ghuri AI, the dead stream is given up at once`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", heldReply(fixture("read-answer.sse"), 3))
            .on("GET", DETAIL, finished())
            .on("GET", DETAIL, finished())
        // Silence alone would take a minute here: only Ghuri AI's answer can end the wait.
        val chat = makeChat(api, recoverDelays = DELAYS, foregroundSilenceMs = 60_000, endedGraceMs = 10)
        val sending = async { chat.send("lal saree koto?") }
        streaming(chat)
        chat.appBackground()
        chat.appForeground()
        withTimeout(5_000) { sending.await() }
        val s = chat.state.value
        assertEquals(ChatStatus.Idle, s.status)
        assertNull(s.problem)
        assertTrue(answered(s))
        assertEquals(1, api.count("POST"))
        chat.close()
    }

    @Test
    fun `back on screen - a stream silent since then is given up, and the chat waits for the running turn`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", heldReply(fixture("read-answer.sse"), 3))
            .on("GET", DETAIL, running()) // the check on coming back
            .on("GET", DETAIL, running()) // recover(): still running
            .on("GET", DETAIL, finished())
        val chat = makeChat(api, recoverDelays = DELAYS, foregroundSilenceMs = 150)
        val sending = async { chat.send("lal saree koto?") }
        streaming(chat)
        chat.appBackground()
        chat.appForeground()
        withTimeout(5_000) { sending.await() }
        val s = chat.state.value
        assertEquals(ChatStatus.Idle, s.status)
        assertNull(s.problem)
        assertTrue(answered(s))
        assertEquals(3, api.count("GET"))
        assertEquals(1, api.count("POST"))
        chat.close()
    }

    @Test
    fun `back on screen - a live stream (keep-alives arriving) is left alone`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", heldReply(fixture("read-answer.sse"), 3, heartbeat = 30))
            .on("GET", DETAIL, running())
        val chat = makeChat(api, recoverDelays = DELAYS, foregroundSilenceMs = 150)
        val sending = async { chat.send("lal saree koto?") }
        streaming(chat)
        chat.appBackground()
        chat.appForeground()
        delay(600)
        assertEquals(ChatStatus.Streaming, chat.state.value.status)
        assertEquals(1, api.count("GET"))
        chat.stop()
        sending.await()
        assertEquals(ChatStatus.Idle, chat.state.value.status)
        chat.close()
    }

    @Test
    fun `back on screen - no turn id from Ghuri AI, silence alone decides`() = runBlocking {
        val held = heldReply(fixture("read-answer.sse"), 3)
        val api = FakeApi()
            .on("POST", "/v1/chat", Reply(body = held.body, contentType = held.contentType, hold = true))
            .on("GET", DETAIL, finished())
        val chat = makeChat(api, recoverDelays = DELAYS, foregroundSilenceMs = 150)
        val sending = async { chat.send("lal saree koto?") }
        streaming(chat)
        chat.appForeground()
        withTimeout(5_000) { sending.await() }
        assertEquals(ChatStatus.Idle, chat.state.value.status)
        assertTrue(answered(chat.state.value))
        // No check read (no turn id to compare): only recover()'s read.
        assertEquals(1, api.count("GET"))
        chat.close()
    }
}
