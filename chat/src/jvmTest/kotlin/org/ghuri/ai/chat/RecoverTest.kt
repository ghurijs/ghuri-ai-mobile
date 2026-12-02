// A reply whose connection was lost (a phone on 4G): the chat reads the conversation's real state from Ghuri AI before
// it says anything, waits while the turn is still running there, and never sends a message or a decision again. Also
// the keep-alive comments Ghuri AI sends on a silent stream, which the reader skips. The widget's test/recover.test.ts,
// on the same recorded fixtures.
package org.ghuri.ai.chat

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ID = "conversationId-1"
private const val APPROVALS = "/v1/conversations/$ID/approvals"
private const val DETAIL = "/v1/conversations/$ID"
private const val KEEPALIVE = ": keep-alive\n\n"
private val DELAYS = listOf(1L, 1L, 1L, 1L, 1L, 1L)

class RecoverTest {
    private fun saved(): JsonObject = parse(fixture("conversation.json")).jsonObject

    /** The change waiting for its decision, as `paused.sse` ends. */
    private fun waiting(): JsonArray = parseSse(fixture("paused.sse")).first { it.type == "data-turn" }["data"]!!
        .jsonObject["pendingApprovals"]!!.jsonArray

    private fun JsonObject.with(vararg fields: Pair<String, JsonElement?>): JsonObject {
        val map = toMutableMap()
        for ((k, v) in fields) if (v == null) map.remove(k) else map[k] = v
        return JsonObject(map)
    }

    private fun lastTurn(status: String, turnId: Int = 2) = buildJsonObject {
        put("turnId", turnId)
        put("status", status)
    }

    /** The conversation read while the confirmed change is still running on Ghuri AI. */
    private fun running(): JsonObject = saved().with(
        "messages" to JsonArray(saved()["messages"]!!.jsonArray.take(2)),
        "pendingApprovals" to JsonArray(waiting().map { it.jsonObject.with("started" to JsonPrimitive(true)) }),
        "turnInProgress" to JsonPrimitive(true),
        "lastTurn" to lastTurn("running"),
    )

    private fun finished(status: String = "ok"): JsonObject = saved().with("lastTurn" to lastTurn(status))

    private fun json(o: JsonObject) = jsonReply(o.toString())

    private fun tool(s: ChatState): ToolPart = s.messages.flatMap { it.parts }.filterIsInstance<ToolPart>().first()

    /** A chat whose first message ended with a change waiting for its decision. */
    private suspend fun confirmed(api: FakeApi, recoverDelays: List<Long> = DELAYS): GhuriChat {
        api.on("POST", "/v1/chat", sseReply(fixture("paused.sse")))
        val chat = makeChat(api, recoverDelays = recoverDelays)
        chat.send("Katan er stock 20 kore dao")
        assertEquals(ChatStatus.AwaitingApproval, chat.state.value.status)
        return chat
    }

    private fun FakeApi.asked(): List<String> = requests.map { "${it.method} ${it.path}" }

    private fun FakeApi.count(method: String): Int = requests.count { it.method == method }

    // --- keep-alive ----------------------------------------------------------------------------------------------

    @Test
    fun `keep-alive comments are skipped by the reader, wherever they fall between events`() = runBlocking {
        val plain = fixture("approved.sse")
        val kept = KEEPALIVE + plain.split("\n\n").joinToString("\n\n$KEEPALIVE")
        assertTrue(kept.split(KEEPALIVE).size > 10)
        assertEquals(parseSse(plain), parseSse(kept))

        val states = listOf(plain, kept).map { text ->
            val chat = confirmed(FakeApi().on("POST", APPROVALS, sseReply(text)))
            chat.approveAll()
            chat.state.value.also { chat.close() }
        }
        assertEquals(states[0], states[1])
        assertNull(states[1].problem)
        assertEquals(ToolState.Done, tool(states[1]).state)
    }

    @Test
    fun `the idle read timeout is well above the 15 s keep-alive`() {
        assertTrue(Timeouts.IDLE_READ_MS >= 2 * 15_000L)
    }

    // --- after a lost stream -------------------------------------------------------------------------------------

    @Test
    fun `waits while the change is still running, then shows what Ghuri AI recorded - no error, nothing sent twice`() = runBlocking {
        val api = FakeApi()
            .on("POST", APPROVALS, droppedReply(fixture("approved.sse"), 1))
            .on("GET", DETAIL, json(running()))
            .on("GET", DETAIL, json(running()))
            .on("GET", DETAIL, json(finished()))
        val chat = confirmed(api)
        val seen = mutableListOf<ChatState>()
        val events = mutableListOf<ChatEvent>()
        val watching = launch { chat.state.collect { seen.add(it) } }
        val listening = launch { chat.events.collect { events.add(it) } }
        delay(50)
        chat.approveAll()
        delay(50)
        watching.cancel()
        listening.cancel()

        val s = chat.state.value
        assertEquals(ChatStatus.Idle, s.status)
        assertNull(s.problem)
        assertTrue(s.pendingApprovals.isEmpty())
        assertEquals(ID, s.conversationId)
        assertEquals(ToolState.Done, tool(s).state)
        assertEquals(parse("""{"variantId":"v_19284","stock":20}"""), tool(s).output)
        assertTrue((s.messages.last().parts.last() as TextPart).text.contains("Done"))
        // Never an error or "outcome unknown" on the way, though a read mid-change said `started`; busy until the end.
        assertTrue(seen.none { it.problem != null })
        assertTrue(seen.none { x -> tool(x).state == ToolState.Error || tool(x).errorText != null })
        assertTrue(seen.none { x -> x.pendingApprovals.any { it.started == true } })
        assertTrue(seen.dropLast(1).all { it.status != ChatStatus.Idle })
        // The app hears of the result the stream never delivered.
        val results = events.filterIsInstance<ChatEvent.ToolResult>()
        assertEquals(listOf("toolCallId-1" to "inventory_adjust"), results.map { it.toolCallId to it.toolName })
        assertEquals(parse("""{"variantId":"v_19284","stock":20}"""), results[0].output)
        // One message, one set of decisions, three reads.
        assertEquals(listOf("POST /v1/chat", "POST $APPROVALS", "GET $DETAIL", "GET $DETAIL", "GET $DETAIL"), api.asked())
        chat.close()
    }

    @Test
    fun `a stream that just ends without its last parts is read again too`() = runBlocking {
        val head = fixture("approved.sse").split("\n\n").first() + "\n\n"
        val api = FakeApi().on("POST", APPROVALS, sseReply(head)).on("GET", DETAIL, json(finished()))
        val chat = confirmed(api)
        chat.approveAll()
        assertEquals(ChatStatus.Idle, chat.state.value.status)
        assertNull(chat.state.value.problem)
        assertEquals(ToolState.Done, tool(chat.state.value).state)
        chat.close()
    }

    @Test
    fun `says the reply was cut off when the turn failed on Ghuri AI, over what was saved`() = runBlocking {
        val failed = running().with("turnInProgress" to null, "lastTurn" to lastTurn("error"))
        val api = FakeApi()
            .on("POST", APPROVALS, droppedReply(fixture("approved.sse"), 1))
            .on("GET", DETAIL, json(failed))
        val chat = confirmed(api)
        chat.approveAll()
        val s = chat.state.value
        assertEquals(Problem(ProblemCode.CutOff), s.problem)
        // The change started and has no result, and no turn is running: a real "outcome unknown", still to be closed.
        assertEquals(ChatStatus.AwaitingApproval, s.status)
        assertEquals(listOf("toolCallId-1" to true), s.pendingApprovals.map { it.toolCallId to it.started })
        assertEquals(1, api.count("GET"))
        chat.close()
    }

    @Test
    fun `a failed turn that is not this one leaves no problem`() = runBlocking {
        // The read names another turn as the failed one (turn 7; this reply was turn 2): nothing to say about this one.
        val api = FakeApi()
            .on("POST", APPROVALS, droppedReply(fixture("approved.sse"), 1))
            .on("GET", DETAIL, json(saved().with("lastTurn" to lastTurn("error", turnId = 7))))
        val chat = confirmed(api)
        chat.approveAll()
        assertNull(chat.state.value.problem)
        assertEquals(ToolState.Done, tool(chat.state.value).state)
        chat.close()
    }

    @Test
    fun `shows the reply as cut off when the state cannot be read (still offline)`() = runBlocking {
        val api = FakeApi()
            .on("POST", APPROVALS, droppedReply(fixture("approved.sse"), 1))
            .on("GET", DETAIL, Reply(fail = true), always = true)
        val chat = confirmed(api)
        chat.approveAll()
        val s = chat.state.value
        assertEquals(ChatStatus.Idle, s.status)
        assertEquals(Problem(ProblemCode.CutOff), s.problem)
        assertEquals(ToolState.Error, tool(s).state)
        assertTrue(tool(s).errorText!!.contains("check before trying again"))
        assertEquals(4, api.count("GET"))
        assertEquals(2, api.count("POST"))
        chat.close()
    }

    @Test
    fun `gives up when the turn is still running after every wait`() = runBlocking {
        val api = FakeApi()
            .on("POST", APPROVALS, droppedReply(fixture("approved.sse"), 1))
            .on("GET", DETAIL, json(running()), always = true)
        val chat = confirmed(api, recoverDelays = listOf(1, 1, 1))
        chat.approveAll()
        val s = chat.state.value
        assertEquals(ChatStatus.Idle, s.status)
        assertEquals(Problem(ProblemCode.CutOff), s.problem)
        assertTrue(tool(s).errorText!!.contains("check before trying again"))
        assertEquals(3, api.count("GET"))
        assertEquals(2, api.count("POST"))
        chat.close()
    }

    @Test
    fun `does not guess on a Ghuri AI that cannot say whether a turn is running`() = runBlocking {
        val old = running().with("turnInProgress" to null, "lastTurn" to null)
        val api = FakeApi()
            .on("POST", APPROVALS, droppedReply(fixture("approved.sse"), 1))
            .on("GET", DETAIL, json(old))
        val chat = confirmed(api)
        chat.approveAll()
        assertEquals(ChatStatus.Idle, chat.state.value.status)
        assertEquals(Problem(ProblemCode.CutOff), chat.state.value.problem)
        assertEquals(1, api.count("GET"))
        chat.close()
    }

    @Test
    fun `no recoverDelays - the reply is shown as cut off at once, nothing is read`() = runBlocking {
        val api = FakeApi().on("POST", APPROVALS, droppedReply(fixture("approved.sse"), 1))
        val chat = confirmed(api, recoverDelays = emptyList())
        chat.approveAll()
        assertEquals(Problem(ProblemCode.CutOff), chat.state.value.problem)
        assertEquals(0, api.count("GET"))
        chat.close()
    }

    @Test
    fun `Stop ends the wait`() = runBlocking {
        val api = FakeApi()
            .on("POST", APPROVALS, droppedReply(fixture("approved.sse"), 1))
            .on("GET", DETAIL, json(running()), always = true)
        val chat = confirmed(api, recoverDelays = listOf(1, 1, 60_000))
        val deciding = async { chat.approveAll() }
        for (i in 1..100) if (api.count("GET") < 2) delay(20)
        delay(50)
        assertEquals(2, api.count("GET"))
        assertEquals(ChatStatus.Streaming, chat.state.value.status)
        assertEquals(ToolState.Running, tool(chat.state.value).state)
        chat.stop()
        deciding.await()
        assertEquals(ChatStatus.Idle, chat.state.value.status)
        assertEquals(Problem(ProblemCode.CutOff), chat.state.value.problem)
        chat.close()
    }

    @Test
    fun `a read reply that was dropped is recovered the same way`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", droppedReply(fixture("read-answer.sse"), 3, turnId = 1))
            .on("GET", DETAIL, json(saved().with("turnInProgress" to JsonPrimitive(true), "lastTurn" to lastTurn("running", 1))))
            .on("GET", DETAIL, json(saved().with("lastTurn" to lastTurn("ok", 1))))
        val chat = makeChat(api, recoverDelays = DELAYS)
        chat.send("lal saree koto?")
        val s = chat.state.value
        assertEquals(ChatStatus.Idle, s.status)
        assertNull(s.problem)
        assertEquals(ID, s.conversationId)
        assertTrue((s.messages.last().parts.last() as TextPart).text.contains("Done"))
        assertEquals(1, api.count("POST"))
        assertEquals(2, api.count("GET"))
        chat.close()
    }

    @Test
    fun `a read reply whose turn failed is shown as saved, marked cut off`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", droppedReply(fixture("read-answer.sse"), 3, turnId = 1))
            .on("GET", DETAIL, json(saved().with("messages" to JsonArray(saved()["messages"]!!.jsonArray.take(1)), "lastTurn" to lastTurn("error", 1))))
        val chat = makeChat(api, recoverDelays = DELAYS)
        chat.send("Katan er stock 20 kore dao")
        val s = chat.state.value
        assertEquals(ChatStatus.Idle, s.status)
        assertEquals(Problem(ProblemCode.CutOff), s.problem)
        assertEquals(listOf(Role.User), s.messages.map { it.role })
        chat.close()
    }

    // --- decisions whose request got no answer -------------------------------------------------------------------

    @Test
    fun `decisions that did reach Ghuri AI are not offered again`() = runBlocking {
        val api = FakeApi()
            .on("POST", APPROVALS, Reply(fail = true))
            .on("GET", DETAIL, json(running()))
            .on("GET", DETAIL, json(finished()))
        val chat = confirmed(api)
        val events = mutableListOf<ChatEvent>()
        val listening = launch { chat.events.collect { events.add(it) } }
        delay(50)
        chat.approveAll()
        delay(50)
        listening.cancel()
        val s = chat.state.value
        assertEquals(ChatStatus.Idle, s.status)
        assertNull(s.problem)
        assertTrue(s.pendingApprovals.isEmpty())
        assertEquals(ToolState.Done, tool(s).state)
        assertEquals(1, events.filterIsInstance<ChatEvent.ToolResult>().size)
        assertEquals(2, api.count("POST"))
        chat.close()
    }

    @Test
    fun `decisions that never arrived wait as they were, and can be sent again`() = runBlocking {
        val untouched = running().with(
            "pendingApprovals" to waiting(),
            "turnInProgress" to null,
            "lastTurn" to lastTurn("paused", 1),
        )
        val api = FakeApi()
            .on("POST", APPROVALS, Reply(fail = true))
            .on("GET", DETAIL, json(untouched))
            .on("POST", APPROVALS, sseReply(fixture("approved.sse")))
        val chat = confirmed(api)
        chat.approveAll()
        assertEquals(ChatStatus.AwaitingApproval, chat.state.value.status)
        assertEquals(Problem(ProblemCode.Unavailable), chat.state.value.problem)
        assertEquals(ToolState.AwaitingApproval, tool(chat.state.value).state)
        chat.retry()
        assertEquals(ChatStatus.Idle, chat.state.value.status)
        assertNull(chat.state.value.problem)
        assertEquals(ToolState.Done, tool(chat.state.value).state)
        chat.close()
    }

    @Test
    fun `decisions wait as they were when Ghuri AI cannot be reached at all`() = runBlocking {
        val api = FakeApi().on("POST", APPROVALS, Reply(fail = true)).on("GET", DETAIL, Reply(fail = true))
        val chat = confirmed(api)
        chat.approveAll()
        assertEquals(ChatStatus.AwaitingApproval, chat.state.value.status)
        assertEquals(Problem(ProblemCode.Unavailable), chat.state.value.problem)
        assertEquals(1, api.count("GET"))
        chat.close()
    }

    @Test
    fun `decisions Ghuri AI refused are never read back - the answer is the answer`() = runBlocking {
        val api = FakeApi().on("POST", APPROVALS, jsonReply("""{"code":"turn_in_progress"}""", 409))
        val chat = confirmed(api)
        chat.approveAll()
        assertEquals(Problem(ProblemCode.InProgress), chat.state.value.problem)
        assertEquals(0, api.count("GET"))
        chat.close()
    }

    // --- reading the conversation --------------------------------------------------------------------------------

    @Test
    fun `an older Ghuri AI without turnInProgress and lastTurn still opens and reloads`() = runBlocking {
        assertFalse("lastTurn" in saved() || "turnInProgress" in saved(), "the recorded conversation is an older server's")
        val api = FakeApi().on("GET", DETAIL, json(saved())).on("GET", DETAIL, json(saved()))
        val chat = makeChat(api, recoverDelays = DELAYS)
        chat.openConversation(ID)
        chat.reload()
        assertEquals(ChatStatus.Idle, chat.state.value.status)
        assertNull(chat.state.value.problem)
        assertEquals(ToolState.Done, tool(chat.state.value).state)
        assertEquals(2, api.count("GET"))
        chat.close()
    }

    @Test
    fun `the new fields in a shape nobody expects never fail a load`() = runBlocking {
        val shapes = listOf<Pair<JsonElement, JsonElement>>(
            JsonPrimitive("yes") to JsonPrimitive("ok"),
            JsonPrimitive(1) to JsonArray(emptyList()),
            buildJsonObject { } to buildJsonObject { put("turnId", "two") },
            JsonPrimitive(false) to buildJsonObject { put("status", 3) },
        )
        for ((progress, last) in shapes) {
            val api = FakeApi().on("GET", DETAIL, json(saved().with("turnInProgress" to progress, "lastTurn" to last)))
            val chat = makeChat(api, recoverDelays = DELAYS)
            chat.openConversation(ID)
            assertNull(chat.state.value.problem, "$progress / $last")
            assertEquals(ToolState.Done, tool(chat.state.value).state)
            assertEquals(1, api.count("GET"))
            chat.close()
        }
    }

    @Test
    fun `opening or reloading a conversation whose turn still runs waits for it to end`() = runBlocking {
        val api = FakeApi()
            .on("GET", DETAIL, json(running()))
            .on("GET", DETAIL, json(running()))
            .on("GET", DETAIL, json(finished()))
        val chat = makeChat(api, recoverDelays = DELAYS)
        val seen = mutableListOf<ChatState>()
        val watching = launch { chat.state.collect { seen.add(it) } }
        chat.openConversation(ID)
        delay(50)
        watching.cancel()
        val s = chat.state.value
        assertEquals(ChatStatus.Idle, s.status)
        assertTrue(s.pendingApprovals.isEmpty())
        assertEquals(ToolState.Done, tool(s).state)
        assertTrue(seen.none { x -> x.pendingApprovals.any { it.started == true } })
        assertEquals(3, api.count("GET"))
        chat.close()
    }

    @Test
    fun `appForeground after a cut-off reads again while the turn still runs, then shows it`() = runBlocking {
        val api = FakeApi()
            .on("POST", APPROVALS, droppedReply(fixture("approved.sse"), 1))
            // Still offline: the reply is shown as cut off.
            .on("GET", DETAIL, Reply(fail = true))
            .on("GET", DETAIL, Reply(fail = true))
            .on("GET", DETAIL, Reply(fail = true))
            .on("GET", DETAIL, Reply(fail = true))
            // Back on the screen with a network: the change is still running, then done.
            .on("GET", DETAIL, json(running()))
            .on("GET", DETAIL, json(running()))
            .on("GET", DETAIL, json(finished()))
        val chat = confirmed(api)
        chat.approveAll()
        assertEquals(Problem(ProblemCode.CutOff), chat.state.value.problem)
        chat.appBackground()
        chat.appForeground()
        // The read during the running change is not shown: no waiting card that says "outcome unknown".
        assertTrue(chat.state.value.pendingApprovals.isEmpty())
        val s = chat.waitFor("the reload") { it.problem == null }
        assertEquals(ToolState.Done, tool(s).state)
        assertTrue(s.pendingApprovals.isEmpty())
        assertEquals(7, api.count("GET"))
        assertEquals(2, api.count("POST"))
        chat.close()
    }
}
