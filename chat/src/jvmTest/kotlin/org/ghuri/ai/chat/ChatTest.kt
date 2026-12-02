// GhuriChat's behaviour beyond the recorded scenarios: sessions and tokens, stop, the mobile additions
// (appForeground / appBackground, signed-out, the automatic reload after a cut-off, the timeouts) and events.
package org.ghuri.ai.chat

import io.ktor.client.plugins.HttpTimeoutConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

suspend fun GhuriChat.waitFor(what: String = "state", ms: Long = 5_000, cond: (ChatState) -> Boolean): ChatState =
    try {
        withTimeout(ms) { state.first(cond) }
    } catch (e: Exception) {
        throw AssertionError("timed out waiting for $what; state: ${state.value}", e)
    }

class ChatTest {
    private val conversation = fixture("conversation.json")

    @Test
    fun `sends with the session token in the header, never in the URL, and reuses the session`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
            .on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
        val sessions = FakeSessions()
        val chat = makeChat(api, sessions)
        chat.send("lal saree koto?")
        chat.send("aro?")
        assertEquals(1, sessions.started)
        assertEquals(listOf("gas_token-1", "gas_token-1"), api.requests.map { it.token })
        assertTrue(api.requests.none { it.path.contains("gas_") })
        assertEquals("text/event-stream, application/json;q=0.9", api.requests[0].accept)
        val second = parse(api.requests[1].body!!).jsonObject
        assertEquals("conversationId-1", second["conversationId"]!!.jsonPrimitive.content)
        assertFalse("capabilities" in parse(api.requests[0].body!!).jsonObject, "no uploader: no photos asked for")
        chat.close()
    }

    @Test
    fun `a session about to expire is replaced before the request (30 s margin)`() = runBlocking {
        var now = NOW
        val api = FakeApi()
            .on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
            .on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
        val sessions = FakeSessions(now = { now }, ttlMs = 60_000)
        val chat = makeChat(api, sessions, now = { now })
        chat.send("one")
        now += 31_000 // 29 s left: inside the margin
        chat.send("two")
        assertEquals(2, sessions.started)
        assertEquals(listOf("gas_token-1", "gas_token-2"), api.requests.map { it.token })
        chat.close()
    }

    @Test
    fun `a 401 other than user_token_expired starts a new session and sends again`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", jsonReply("""{"code":"session_expired","detail":"x"}""", 401))
            .on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
        val sessions = FakeSessions()
        val chat = makeChat(api, sessions)
        chat.send("hi")
        assertEquals(listOf("gas_token-1", "gas_token-2"), api.requests.map { it.token })
        assertNull(chat.state.value.problem)
        assertTrue(sessions.refreshed.isEmpty())
        chat.close()
    }

    @Test
    fun `signed out of the app - the signed-out problem, and Try again works after signing in`() = runBlocking {
        val api = FakeApi().on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
        val sessions = FakeSessions().apply { signedOut = true }
        val chat = makeChat(api, sessions)
        chat.send("hi")
        assertEquals(ProblemCode.SignedOut, chat.state.value.problem?.code)
        assertEquals(ChatStatus.Idle, chat.state.value.status)
        assertTrue(api.requests.isEmpty())
        sessions.signedOut = false
        chat.retry()
        assertNull(chat.state.value.problem)
        assertEquals("conversationId-1", chat.state.value.conversationId)
        chat.close()
    }

    @Test
    fun `stop ends a reply being written - no cut-off, running steps settled`() = runBlocking {
        val partial = fixture("read-answer.sse").split("\n\n").filter { it.startsWith("data: ") }.take(4)
            .joinToString("") { "$it\n\n" }
        val api = FakeApi().on("POST", "/v1/chat", sseReply(partial, hold = true))
        val chat = makeChat(api)
        val sending = async { chat.send("lal saree koto?") }
        chat.waitFor("the step") { s -> s.messages.any { m -> m.parts.any { it is ToolPart } } }
        chat.stop()
        sending.await()
        val s = chat.state.value
        assertEquals(ChatStatus.Idle, s.status)
        assertNull(s.problem)
        val step = s.messages.last().parts.filterIsInstance<ToolPart>().single()
        assertEquals(ToolState.Error, step.state)
        assertEquals("Stopped before it finished.", step.errorText)
        chat.close()
    }

    @Test
    fun `stop before the reply starts sends nothing more and keeps the message`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val api = FakeApi().on("POST", "/v1/chat", Reply(gate = gate, body = fixture("read-answer.sse"), contentType = "text/event-stream"))
        val chat = makeChat(api)
        val sending = async { chat.send("hi") }
        chat.waitFor("sending") { it.status == ChatStatus.Sending }
        chat.stop()
        sending.await()
        val s = chat.state.value
        assertEquals(ChatStatus.Idle, s.status)
        assertEquals(listOf(Role.User), s.messages.map { it.role })
        assertNull(s.problem)
        chat.close()
    }

    @Test
    fun `timeouts - connect 15 s, idle read 45 s (three missed keep-alives), no total for the stream, 30 s for JSON`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
            .on("GET", "/v1/conversations?limit=30&offset=0", jsonReply(fixture("conversations.json")))
        val chat = makeChat(api)
        chat.send("hi")
        chat.listConversations()
        val (stream, plain) = api.requests.map { it.timeouts!! }
        assertEquals(15_000L, stream.connectTimeoutMillis)
        assertEquals(45_000L, stream.socketTimeoutMillis)
        assertEquals(HttpTimeoutConfig.INFINITE_TIMEOUT_MS, stream.requestTimeoutMillis)
        assertEquals(30_000L, plain.requestTimeoutMillis)
        assertEquals(45_000L, plain.socketTimeoutMillis)
        chat.close()
    }

    @Test
    fun `listConversations throws the problem of a failed request`() = runBlocking {
        val api = FakeApi().on("GET", "/v1/conversations?limit=30&offset=0", jsonReply("""{"code":"throttled"}""", 429, mapOf("retry-after" to "12")))
        val chat = makeChat(api)
        val e = runCatching { chat.listConversations() }.exceptionOrNull() as GhuriChatException
        assertEquals(Problem(ProblemCode.Throttled, retryAfter = 12), e.problem)
        chat.close()
    }

    private fun cut(name: String, n: Int) = fixture(name).split("\n\n").filter { it.startsWith("data: ") }.take(n)
        .joinToString("") { "$it\n\n" }

    @Test
    fun `after a cut-off the conversation reloads by itself and the problem goes`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", sseReply(cut("read-answer.sse", 11)))
            .on("GET", "/v1/conversations/conversationId-1", Reply(fail = true))
            .on("GET", "/v1/conversations/conversationId-1", jsonReply(conversation))
        val chat = makeChat(api, autoReloadDelays = listOf(10, 10, 10))
        chat.send("lal saree koto?")
        assertEquals(ProblemCode.CutOff, chat.state.value.problem?.code)
        // The first reload finds no network and changes nothing; the second shows what the server saved.
        val s = chat.waitFor("the reload") { it.problem == null }
        assertEquals("Katan er stock 20 kore dao", (s.messages.first().parts.single() as TextPart).text)
        assertEquals(ChatStatus.Idle, s.status)
        assertEquals(3, api.requests.size)
        chat.close()
    }

    @Test
    fun `the automatic reload gives up after its tries and leaves the Reload button`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", sseReply(cut("read-answer.sse", 11)))
            .on("GET", "/v1/conversations/conversationId-1", Reply(fail = true))
            .on("GET", "/v1/conversations/conversationId-1", Reply(fail = true))
        val chat = makeChat(api, autoReloadDelays = listOf(10, 10))
        chat.send("lal saree koto?")
        delay(300)
        assertEquals(3, api.requests.size)
        assertEquals(ProblemCode.CutOff, chat.state.value.problem?.code)
        assertTrue(chat.state.value.messages.isNotEmpty())
        chat.close()
    }

    @Test
    fun `appForeground reloads after a cut-off, and after more than a minute away`() = runBlocking {
        var now = NOW
        val api = FakeApi()
            .on("POST", "/v1/chat", sseReply(cut("read-answer.sse", 11)))
            .on("GET", "/v1/conversations/conversationId-1", jsonReply(conversation))
            .on("GET", "/v1/conversations/conversationId-1", jsonReply(conversation))
        val chat = makeChat(api, now = { now })
        chat.send("lal saree koto?")
        assertEquals(ProblemCode.CutOff, chat.state.value.problem?.code)
        chat.appBackground()
        chat.appForeground()
        assertNull(chat.state.value.problem)
        assertEquals(2, api.requests.size)

        // Away for 30 s: nothing to reload.
        chat.appBackground()
        now += 30_000
        chat.appForeground()
        assertEquals(2, api.requests.size)

        // Away for 2 minutes: reloaded (waiting cards, finished steps, a new continuedIn may be there).
        chat.appBackground()
        now += 120_000
        chat.appForeground()
        assertEquals(3, api.requests.size)
        chat.close()
    }

    @Test
    fun `appForeground asks the capabilities again once the app asked them (paused can change)`() = runBlocking {
        val api = FakeApi()
            .on("GET", "/v1/capabilities", jsonReply("""{"paused":true,"attachments":{"enabled":false}}"""))
            .on("GET", "/v1/capabilities", jsonReply("""{"paused":false,"attachments":{"enabled":false}}"""))
        val chat = makeChat(api)
        chat.appForeground()
        assertTrue(api.requests.isEmpty(), "never asked before: a hidden chat starts no session")
        chat.loadCapabilities()
        assertTrue(chat.state.value.paused)
        chat.appForeground()
        chat.waitFor("not paused") { !it.paused }
        assertEquals(2, api.requests.size)
        chat.close()
    }

    @Test
    fun `events - tool results, a waiting change, the turn's end`() = runBlocking {
        // Two chats: the recorded streams reuse the placeholder id toolCallId-1.
        val waiting = makeChat(FakeApi().on("POST", "/v1/chat", sseReply(fixture("paused.sse"))))
        val reading = makeChat(FakeApi().on("POST", "/v1/chat", sseReply(fixture("read-answer.sse"))))
        val events = mutableListOf<ChatEvent>()
        val collecting = launch { waiting.events.collect { events.add(it) } }
        val collecting2 = launch { reading.events.collect { events.add(it) } }
        delay(50)
        waiting.send("stock 20")
        delay(50)
        reading.send("lal saree koto?")
        delay(100)
        collecting.cancel()
        collecting2.cancel()
        assertTrue(events[0] is ChatEvent.ApprovalPending)
        assertTrue(events[1] is ChatEvent.TurnEnd)
        val results = events.filterIsInstance<ChatEvent.ToolResult>()
        assertEquals(listOf("products_list", "orders_summary"), results.map { it.toolName })
        assertEquals("List products", results[0].title)
        assertTrue(events.last() is ChatEvent.TurnEnd)
        waiting.close()
        reading.close()
    }

    @Test
    fun `watch gets the current state, then every change, until closed`() = runBlocking {
        val api = FakeApi().on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
        val chat = makeChat(api)
        val seen = mutableListOf<ChatStatus>()
        val handle = chat.watch { seen.add(it.status) }
        chat.send("hi")
        delay(50)
        handle.close()
        assertEquals(ChatStatus.Idle, seen.first())
        assertTrue(ChatStatus.Streaming in seen)
        assertEquals(ChatStatus.Idle, seen.last())
        chat.close()
    }

    @Test
    fun `end ends the session through the product and forgets everything`() = runBlocking {
        val api = FakeApi().on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
        val sessions = FakeSessions()
        val chat = makeChat(api, sessions)
        chat.send("hi")
        chat.end()
        assertEquals(listOf("session-1"), sessions.ended)
        assertEquals(ChatState(), chat.state.value)
        chat.close()
    }

    @Test
    fun `the session token is not in SessionInfo's text`() {
        val s = SessionInfo("session-1", "gas_secret", Instant.ofEpochMilli(NOW).toString())
        assertFalse("gas_secret" in s.toString())
    }
}
