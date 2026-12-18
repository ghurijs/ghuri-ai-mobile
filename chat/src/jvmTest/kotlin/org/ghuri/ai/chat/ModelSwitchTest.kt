// Model switching (ghuri-ai's docs/model-switching.md and README.md): `data-model-switch` and `data-model-limit` become
// notices in the reply, and the calls held back for the stronger model are never shown as failed steps. Ghuri AI's
// recorded fixtures have no such stream yet, so these are written by hand from its README.
package org.ghuri.ai.chat

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val CONV = "c-1"
private const val START = """{"type":"start","messageMetadata":{"conversationId":"$CONV"}}"""
private const val FINISH = """{"type":"finish"}"""
private const val LIMIT = """{"type":"data-model-limit","data":{"resetsAt":"2027-01-01T00:00:00.000Z"}}"""

class ModelSwitchTest {
    private fun call(id: String, tool: String = "theme_files_write") =
        """{"type":"tool-input-available","toolCallId":"$id","toolName":"$tool","input":{"path":"$id"},"title":"Edit design files"}"""

    private fun failed(id: String) = """{"type":"tool-output-error","toolCallId":"$id","errorText":""}"""
    private fun done(id: String) = """{"type":"tool-output-available","toolCallId":"$id","output":"ok"}"""
    private fun switched(vararg notRun: String, to: String = "stronger") =
        """{"type":"data-model-switch","data":{"to":"$to","toolName":"theme_files_write","title":"Edit design files",""" +
            """"notRun":[${notRun.joinToString(",") { "\"$it\"" }}]}}"""

    private fun text(words: String) = """{"type":"text-delta","id":"x-$words","delta":"$words"}"""
    private fun card(id: String) = """{"type":"tool-approval-request","approvalId":"ap-$id","toolCallId":"$id"}"""
    private fun turn(status: String = "ok", pending: String = "") =
        """{"type":"data-turn","data":{"turnId":1,"conversationId":"$CONV","status":"$status","pendingApprovals":[$pending]}}"""

    private fun stream(vararg parts: String) = parts.joinToString("") { "data: $it\n\n" }

    private fun reply(vararg parts: String) = sseReply(stream(START, *parts, turn(), FINISH))

    /** What the last reply shows, in order: notices as `<kind>`, steps as `id:state`, words as they are. */
    private fun shown(s: ChatState): List<String> {
        val m = s.messages.last()
        val out = mutableListOf<String>()
        for (i in 0..m.parts.size) {
            m.notices.filter { it.at == i }.forEach { out += "<${it.kind}>" }
            when (val p = m.parts.getOrNull(i)) {
                is ToolPart -> out += "${p.toolCallId}:${p.state}"
                is TextPart -> out += p.text
                else -> {}
            }
        }
        return out
    }

    private suspend fun ask(chat: GhuriChat, words: String = "Change the header") = chat.send(words)

    private fun saved(messages: String, extra: String = "") =
        jsonReply("""{"id":"$CONV","title":"T","messages":[$messages],"pendingApprovals":[]$extra}""")

    private fun user(text: String) = """{"role":"user","content":[{"type":"text","text":"$text"}]}"""
    private fun savedCall(id: String) =
        """{"role":"assistant","content":[{"type":"tool-call","toolCallId":"$id","toolName":"theme_files_write","input":{}}]}"""

    private fun savedFailure(id: String) =
        """{"role":"tool","content":[{"type":"tool-result","toolCallId":"$id","toolName":"theme_files_write","output":{"type":"error-text","value":""}}]}"""

    private fun savedText(text: String) = """{"role":"assistant","content":[{"type":"text","text":"$text"}]}"""

    @Test
    fun `a held call gives way to one notice, though its step was already drawn as failed`() = runBlocking {
        val api = FakeApi().on(
            "POST", "/v1/chat",
            reply(text("Sure."), call("h1"), failed("h1"), switched("h1"), call("s1"), done("s1"), text("Done.")),
        )
        val chat = makeChat(api)
        ask(chat)
        val s = chat.state.value
        assertEquals(listOf("Sure.", "<ModelSwitch>", "s1:Done", "Done."), shown(s))
        val notice = s.messages.last().notices.single()
        assertEquals("theme_files_write", notice.toolName)
        assertEquals("Edit design files", notice.title)
        assertNull(s.problem)
        assertEquals(ChatStatus.Idle, s.status)
    }

    @Test
    fun `the event may also come before the held call's step, or between its call and its result`() = runBlocking {
        for (parts in listOf(
            arrayOf(switched("h1"), call("h1"), failed("h1"), text("ok")),
            arrayOf(call("h1"), switched("h1"), failed("h1"), text("ok")),
        )) {
            val chat = makeChat(FakeApi().on("POST", "/v1/chat", reply(*parts)))
            val events = mutableListOf<ChatEvent>()
            val listening = launch { chat.events.collect { events.add(it) } }
            delay(50)
            ask(chat)
            delay(50)
            listening.cancel()
            assertEquals(listOf("<ModelSwitch>", "ok"), shown(chat.state.value))
            assertTrue(events.none { it is ChatEvent.ToolResult }, "the app is not told that a held call failed")
        }
    }

    @Test
    fun `several held calls go, and a real failure stays`() = runBlocking {
        val chat = makeChat(
            FakeApi().on("POST", "/v1/chat", reply(call("h1"), call("h2"), call("r1"), failed("h1"), failed("h2"), failed("r1"), switched("h1", "h2"))),
        )
        ask(chat)
        assertEquals(listOf("<ModelSwitch>", "r1:Error"), shown(chat.state.value), "the line is where the first held step was")
    }

    @Test
    fun `a read starts a switch with nothing held`() = runBlocking {
        val chat = makeChat(FakeApi().on("POST", "/v1/chat", reply(call("g1", "theme_code_guide"), done("g1"), switched(), text("ok"))))
        ask(chat)
        assertEquals(listOf("g1:Done", "<ModelSwitch>", "ok"), shown(chat.state.value))
    }

    @Test
    fun `a call that ran or waits on a card is always shown, whatever notRun says`() = runBlocking {
        val pending = """{"approvalId":"ap-c1","toolCallId":"c1","toolName":"theme_files_write"}"""
        val chat = makeChat(
            FakeApi().on(
                "POST", "/v1/chat",
                sseReply(stream(START, call("d1"), done("d1"), call("c1"), card("c1"), switched("d1", "c1"), turn("paused", pending), FINISH)),
            ),
        )
        ask(chat)
        assertEquals(listOf("d1:Done", "c1:AwaitingApproval", "<ModelSwitch>"), shown(chat.state.value))
        assertEquals("c1", chat.state.value.pendingApprovals.single().toolCallId)
    }

    @Test
    fun `each notice at most once a turn, and again in the next turn`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", reply(LIMIT, LIMIT, call("h1"), failed("h1"), switched("h1"), call("h2"), failed("h2"), switched("h2"), text("ok")))
            .on("POST", "/v1/chat", reply(LIMIT, text("again")))
        val chat = makeChat(api)
        ask(chat)
        assertEquals(listOf("<ModelLimit>", "<ModelSwitch>", "ok"), shown(chat.state.value))
        assertEquals("2027-01-01T00:00:00.000Z", chat.state.value.messages.last().notices.first().resetsAt)
        ask(chat)
        assertEquals(listOf("<ModelLimit>", "again"), shown(chat.state.value))
        val ids = chat.state.value.messages.flatMap { it.notices }.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `an older server, an unknown direction and broken data change nothing`() = runBlocking {
        val plain = arrayOf(call("h1"), failed("h1"), text("ok"))
        val odd = listOf(
            emptyArray(),
            arrayOf(switched("h1", to = "sideways")),
            arrayOf("""{"type":"data-model-switch"}"""),
            arrayOf("""{"type":"data-model-switch","data":{"notRun":["h1"]}}"""),
            arrayOf("""{"type":"data-model-switch","data":"stronger"}"""),
            arrayOf("""{"type":"data-model-later","data":{"to":"stronger","notRun":["h1"]}}"""),
        )
        for (extra in odd) {
            val chat = makeChat(FakeApi().on("POST", "/v1/chat", reply(*plain, *extra)))
            ask(chat)
            assertEquals(listOf("h1:Error", "ok"), shown(chat.state.value))
            assertTrue(chat.state.value.messages.all { it.notices.isEmpty() })
            assertNull(chat.state.value.problem)
        }
        // Known events with odd fields still do what they can.
        val chat = makeChat(
            FakeApi().on(
                "POST", "/v1/chat",
                reply("""{"type":"data-model-switch","data":{"to":"stronger","notRun":[1,null]}}""",
                    """{"type":"data-model-limit","data":{}}""", """{"type":"data-model-limit","data":{"resetsAt":"soon"}}"""),
            ),
        )
        ask(chat)
        assertEquals(listOf("<ModelSwitch>"), shown(chat.state.value), "no note without its date")
    }

    @Test
    fun `a conversation read again keeps what this chat saw`() = runBlocking {
        val history = listOf(
            user("Hello"), savedText("Hi."), user("Change the header"), savedText("Sure."), savedCall("h1"), savedFailure("h1"), savedText("Done."),
        ).joinToString(",")
        val api = FakeApi()
            .on("POST", "/v1/chat", reply(text("Hi.")))
            .on("POST", "/v1/chat", reply(LIMIT, text("Sure."), call("h1"), failed("h1"), switched("h1"), text("Done.")))
            .on("GET", "/v1/conversations/$CONV", saved(history), always = true)
        val chat = makeChat(api)
        ask(chat, "Hello")
        ask(chat)
        repeat(2) {
            chat.reload()
            assertEquals(listOf("<ModelLimit>", "Sure.", "<ModelSwitch>", "Done."), shown(chat.state.value))
            assertTrue(chat.state.value.messages[1].notices.isEmpty())
        }
        // Signed out: nothing is kept.
        chat.end()
        chat.openConversation(CONV)
        assertEquals(listOf("Sure.", "h1:Error", "Done."), shown(chat.state.value))
    }

    @Test
    fun `the limit's note is above the steps still under way`() = runBlocking {
        val chat = makeChat(FakeApi().on("POST", "/v1/chat", reply(call("a"), done("a"), call("b"), call("c"), LIMIT, done("b"), done("c"), text("ok"))))
        ask(chat)
        assertEquals(listOf("a:Done", "<ModelLimit>", "b:Done", "c:Done", "ok"), shown(chat.state.value))
    }

    @Test
    fun `a saved conversation's modelSwitches hide the held calls in an app that never saw the stream`() = runBlocking {
        val history = listOf(
            user("Change the header"), savedText("Sure."), savedCall("h1"), savedFailure("h1"), savedText("Done."), user("Now the footer"),
            savedCall("r1"), savedFailure("r1"),
        ).joinToString(",")
        fun mark(to: String, id: String) = """{"to":"$to","toolName":"theme_files_write","title":"Edit design files","notRun":["$id"]}"""
        suspend fun opened(marks: String): ChatState {
            val chat = makeChat(FakeApi().on("GET", "/v1/conversations/$CONV", saved(history, marks)))
            chat.openConversation(CONV)
            return chat.state.value
        }
        val s = opened(""","modelSwitches":[${mark("stronger", "h1")}]""")
        assertEquals(listOf("Sure.", "Done."), s.messages[1].parts.map { (it as TextPart).text })
        assertEquals(listOf(1), s.messages[1].notices.map { it.at })
        assertEquals(listOf("r1:Error"), shown(s))
        // None, an unknown direction, a call that is not there, and odd data: as before the mark existed.
        for (marks in listOf("", mark("sideways", "h1"), mark("stronger", "gone"), "7", """{"notRun":7}""")) {
            val plain = opened(""","modelSwitches":[$marks]""")
            assertEquals(3, plain.messages[1].parts.size, marks)
            assertTrue(plain.messages.all { it.notices.isEmpty() })
        }
        for (odd in listOf("", ""","modelSwitches":null""", ""","modelSwitches":"x"""")) assertEquals(3, opened(odd).messages[1].parts.size)
    }

    @Test
    fun `what the stream said and the server's mark give one line`() = runBlocking {
        val history = listOf(user("Change the header"), savedCall("h1"), savedFailure("h1"), savedText("Done.")).joinToString(",")
        val api = FakeApi()
            .on("POST", "/v1/chat", reply(LIMIT, call("h1"), failed("h1"), switched("h1"), text("Done.")))
            .on("GET", "/v1/conversations/$CONV", saved(history, ""","modelSwitches":[{"to":"stronger","toolName":"t","notRun":["h1"]}]"""), always = true)
        val chat = makeChat(api)
        ask(chat)
        repeat(2) {
            chat.reload()
            assertEquals(listOf("<ModelLimit>", "<ModelSwitch>", "Done."), shown(chat.state.value))
        }
    }

    @Test
    fun `a lost reply recovers with its notice and tells no failure`() = runBlocking {
        val history = listOf(user("Change the header"), savedCall("h1"), savedFailure("h1"), savedText("Done.")).joinToString(",")
        val api = FakeApi()
            .on("POST", "/v1/chat", droppedReply(stream(START, call("h1"), switched("h1"), text("D")), 3))
            .on("GET", "/v1/conversations/$CONV", saved(history, ""","lastTurn":{"turnId":2,"status":"ok"}"""))
        val chat = makeChat(api, recoverDelays = listOf(1L, 1L))
        val events = mutableListOf<ChatEvent>()
        val listening = launch { chat.events.collect { events.add(it) } }
        delay(50)
        ask(chat)
        delay(50)
        listening.cancel()
        assertEquals(listOf("<ModelSwitch>", "Done."), shown(chat.state.value))
        assertNull(chat.state.value.problem)
        assertFalse(events.any { it is ChatEvent.ToolResult })
    }

    @Test
    fun `the words name no model, in both languages, and an app can change them`() {
        val en = labelsFor("en")
        val bn = labelsFor("bn")
        assertEquals("Switched to design mode", en.modelSwitched("theme_files_write"))
        assertEquals("ডিজাইন মোড চালু হয়েছে", bn.modelSwitched("theme_files_write"))
        assertEquals(
            "This store has used its advanced help for December. I can still help with simpler work. Full help is back on 1 January.",
            en.modelLimit("1 January", "December"),
        )
        val garage = PlaceWords(place = LocalWord("garage", "গ্যারেজ"))
        assertTrue(labelsFor("en", garage).modelLimit("1 January", "December").startsWith("This garage has"))
        assertTrue(labelsFor("bn", garage).modelLimit("১ জানুয়ারি", "ডিসেম্বর").startsWith("এই গ্যারেজের ডিসেম্বর মাসের"))
        for (l in listOf(en, bn)) for (words in listOf(l.modelSwitched("x"), l.modelLimit("x", "y"))) {
            assertFalse(Regex("claude|haiku|sonnet|opus", RegexOption.IGNORE_CASE).containsMatchIn(words), words)
        }
        assertEquals("Drawing", labelsFor("en", overrides = { it.copy(modelSwitched = { "Drawing" }) }).modelSwitched("x"))
    }
}
