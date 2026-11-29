// Selections from the host's page (ghuri-ai's docs/preview-picker.md): the host adds what the user pointed at, the
// core keeps them for the composer's chips and sends them with the next message. A port of the widget's
// widget/test/selections.test.ts (the contract has no recorded selections yet), on the same fake Ghuri AI.
package org.ghuri.ai.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SelectionsTest {
    private val button = PageSelection(
        label = "Button “Add to cart” · ProductCard.tsx",
        source = SourcePlace("app/components/ProductCard.tsx", 14),
        tag = "button",
        role = "button",
        name = "Add to cart",
        page = "/collections/eid",
        version = "draft v4",
    )
    private val heading = PageSelection(label = "Heading “Best sellers” · home.tsx", tag = "h2")
    private val link = PageSelection(label = "Link “Offers” · Header.tsx", tag = "a")
    private val menu = PageSelection(label = "Button “Menu” · Header.tsx", tag = "button")

    /** The JSON the widget sends for [button] (the test's TypeScript object, as JSON). */
    private val buttonJson =
        """{"label":"Button “Add to cart” · ProductCard.tsx","source":{"file":"app/components/ProductCard.tsx","line":14},""" +
            """"tag":"button","role":"button","name":"Add to cart","page":"/collections/eid","version":"draft v4"}"""

    private class Setup(val chat: GhuriChat, val events: MutableList<ChatEvent>)

    /** A chat of a host that offers selections, on an app whose policy is [policy]. */
    private suspend fun setup(api: FakeApi, policy: String = """{"enabled":true,"maxCount":3}"""): Setup {
        api.on("GET", "/v1/capabilities", jsonReply("""{"attachments":{"enabled":false},"selections":$policy}"""))
        val chat = makeChat(api, selections = true)
        val events = java.util.Collections.synchronizedList(mutableListOf<ChatEvent>())
        kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch {
            chat.events.collect { if (it is ChatEvent.SelectionRemoved || it is ChatEvent.SelectionSent) events.add(it) }
        }
        chat.loadCapabilities()
        api.requests.clear()
        return Setup(chat, events)
    }

    private suspend fun until(what: String, cond: () -> Boolean) {
        try {
            withTimeout(2_000) { while (!cond()) delay(5) }
        } catch (e: Exception) {
            throw AssertionError("timed out waiting for $what", e)
        }
    }

    private fun chatBodies(api: FakeApi) = api.requests.filter { it.path == "/v1/chat" }.map { parse(it.body!!).jsonObject }

    @Test
    fun `a host without the option never takes one`() = runBlocking {
        val api = FakeApi().on("GET", "/v1/capabilities", jsonReply("""{"selections":{"enabled":true}}"""))
        val chat = makeChat(api)
        chat.loadCapabilities()
        assertNull(chat.addSelection(button))
        assertEquals(emptyList(), chat.state.value.selections)
        assertFalse(chat.state.value.canSelect)
        chat.close()
    }

    @Test
    fun `an app that does not take them - nothing is added`() = runBlocking {
        val (chat) = setup(FakeApi(), """{"enabled":false}""").let { listOf(it.chat) }
        assertFalse(chat.state.value.canSelect)
        assertNull(chat.addSelection(button))
        assertEquals(emptyList(), chat.state.value.selections)
        chat.close()
    }

    @Test
    fun `an older Ghuri AI without capabilities takes none, and chips added before it answered go`() = runBlocking {
        val api = FakeApi().on("GET", "/v1/capabilities", jsonReply("""{"detail":"Not found."}""", 404))
        val chat = makeChat(api, selections = true)
        // Added before Ghuri AI answered: kept until it says no.
        val id = chat.addSelection(button)
        assertTrue(id != null)
        chat.waitFor("the chip to go") { it.selections.isEmpty() && api.requests.isNotEmpty() }
        assertNull(chat.addSelection(button))
        chat.close()
    }

    @Test
    fun `adds chips up to the limit, then replaces the oldest, and removing tells the host`() = runBlocking {
        val (chat, events) = setup(FakeApi()).let { it.chat to it.events }
        assertTrue(chat.state.value.canSelect)
        val a = chat.addSelection(button)!!
        val b = chat.addSelection(heading)!!
        val c = chat.addSelection(link)!!
        assertEquals(listOf(button.label, heading.label, link.label), chat.state.value.selections.map { it.label })
        val d = chat.addSelection(menu)!!
        assertEquals(listOf(b, c, d), chat.state.value.selections.map { it.id })
        until("the replaced one's event") { events.size == 1 }
        assertEquals(listOf<ChatEvent>(ChatEvent.SelectionRemoved(a)), events.toList())
        chat.removeSelection(b)
        chat.removeSelection("nope")
        assertEquals(listOf(c, d), chat.state.value.selections.map { it.id })
        chat.clearSelections()
        assertEquals(emptyList(), chat.state.value.selections)
        until("every removal") { events.size == 4 }
        assertEquals(listOf(a, b, c, d), events.map { (it as ChatEvent.SelectionRemoved).id })
        chat.close()
    }

    @Test
    fun `follows the app's smaller limit, and cuts long text to Ghuri AI's limits`() = runBlocking {
        val chat = setup(FakeApi(), """{"enabled":true,"maxCount":1}""").chat
        assertEquals(1, chat.selectionLimit())
        chat.addSelection(button)
        chat.addSelection(
            PageSelection(
                label = "  ${"x".repeat(100)}  ",
                name = "n".repeat(90),
                text = "t".repeat(200),
                version = "  ",
                page = "/a?preview=secret#top",
            ),
        )
        val only = chat.state.value.selections.single().selection
        assertEquals(80, only.label.length)
        assertTrue(only.label.endsWith("…"))
        assertEquals(80, only.name!!.length)
        assertEquals(160, only.text!!.length)
        assertNull(only.version)
        assertEquals("/a", only.page)
        assertNull(chat.addSelection(PageSelection(label = "   ")))
        chat.close()
    }

    @Test
    fun `cleaning - whitespace as JavaScript sees it, pages that are not paths, emoji never split`() {
        val clean = cleanSelection(
            PageSelection(label = " Eid \n sale　", page = "https://example.com/a", name = "a\tb"),
        )!!
        assertEquals("Eid sale", clean.label)
        assertNull(clean.page)
        assertEquals("a b", clean.name)
        assertNull(cleanSelection(PageSelection(label = "/" + "a".repeat(400), page = "/" + "a".repeat(300)))!!.page)
        // 78 letters and an emoji (two UTF-16 units) at 79-80: the emoji is not cut in half.
        val emoji = cut("x".repeat(78) + "😀" + "yy", 80)!!
        assertEquals("x".repeat(78) + "…", emoji)
        assertEquals("x".repeat(78) + "😀", cut("x".repeat(78) + "😀", 80))
    }

    @Test
    fun `sends them with words only, then clears them and marks the message`() = runBlocking {
        val api = FakeApi().on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
        val (chat, events) = setup(api).let { it.chat to it.events }
        val id = chat.addSelection(button)!!
        chat.send("   ")
        assertEquals(emptyList(), api.requests.toList())
        chat.send("ei button ta boro koro")
        assertEquals(
            parse("""{"message":"ei button ta boro koro","selections":[$buttonJson]}"""),
            chatBodies(api).single(),
        )
        assertEquals(emptyList(), chat.state.value.selections)
        until("the sent event") { events.any { it is ChatEvent.SelectionSent } }
        assertTrue(ChatEvent.SelectionSent(listOf(id)) in events)
        val user = chat.state.value.messages[0]
        assertEquals(listOf("selections", "text"), user.parts.map { if (it is SelectionsPart) "selections" else "text" })
        assertEquals(SelectionsPart((user.parts[0] as SelectionsPart).id, listOf(button)), user.parts[0])
        chat.close()
    }

    @Test
    fun `photos and selections go together`() = runBlocking {
        val api = FakeApi().on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
        val chat = setup(api).chat
        chat.addSelection(heading)
        chat.send("ei heading ta choto koro")
        val body = chatBodies(api).single()
        assertEquals(parse("""[{"label":"Heading “Best sellers” · home.tsx","tag":"h2"}]"""), body["selections"])
        assertFalse("capabilities" in body, "selections are pinned by the profile, not asked for")
        chat.close()
    }

    @Test
    fun `an opened conversation decides - chips stay, but are only sent where its profile takes them`() = runBlocking {
        fun saved(selections: Boolean) = jsonReply(
            """{"id":"c1","title":"t","messages":[],"pendingApprovals":[],"attachments":false,"selections":$selections}""",
        )
        val api = FakeApi()
            .on("GET", "/v1/conversations/c1", saved(false))
            .on("GET", "/v1/conversations/c1", saved(true))
            .on("GET", "/v1/capabilities", jsonReply("""{"selections":{"enabled":true}}"""))
        val chat = setup(api).chat
        chat.addSelection(button)
        chat.openConversation("c1")
        assertFalse(chat.state.value.canSelect)
        assertEquals(listOf(button), chat.state.value.selections.map { it.selection })
        chat.send("ei ta boro koro")
        assertEquals(emptyList(), chatBodies(api))
        chat.openConversation("c1")
        assertTrue(chat.state.value.canSelect)
        chat.newConversation()
        assertTrue(chat.state.value.canSelect)
        assertEquals(listOf(button), chat.state.value.selections.map { it.selection })
        chat.end()
        assertEquals(emptyList(), chat.state.value.selections)
        chat.close()
    }

    @Test
    fun `a refusal puts them back and takes the message back`() = runBlocking {
        val api = FakeApi().on(
            "POST",
            "/v1/chat",
            jsonReply("""{"selections":["This conversation does not take selections from the page."]}""", 400),
        )
        val chat = setup(api).chat
        chat.addSelection(button)
        chat.send("ei ta")
        val s = chat.state.value
        assertEquals(Problem(ProblemCode.SelectionsRefused, message = "This conversation does not take selections from the page."), s.problem)
        assertEquals(emptyList(), s.messages)
        assertEquals(listOf(button), s.selections.map { it.selection })
        assertFalse(s.canSelect)
        chat.close()
    }

    @Test
    fun `paused - nothing was sent, the chips come back`() = runBlocking {
        val api = FakeApi().on("POST", "/v1/chat", jsonReply("""{"code":"spending_cap_reached","detail":"Paused."}""", 402))
        val chat = setup(api).chat
        chat.addSelection(button)
        chat.send("ei ta")
        assertEquals(ProblemCode.Paused, chat.state.value.problem?.code)
        assertEquals(listOf(button), chat.state.value.selections.map { it.selection })
        chat.close()
    }

    @Test
    fun `a full conversation - the chips wait, and go on with Continue in a new conversation`() = runBlocking {
        fun saved(id: String, extra: String) = jsonReply(
            """{"id":"$id","title":"t","messages":[],"pendingApprovals":[],"attachments":false,"selections":true$extra}""",
        )
        val api = FakeApi()
            .on("GET", "/v1/conversations/c1", saved("c1", ""","limitReached":"conversation""""))
            .on(
                "POST",
                "/v1/conversations/c1/continue",
                jsonReply(
                    """{"conversationId":"c2","continuedFrom":"c1","title":"t","attachments":false,"selections":true,""" +
                        """"handover":"<handover>\nx\n</handover>"}""",
                    201,
                ),
            )
            .on("GET", "/v1/conversations/c2", saved("c2", ""","continuedFrom":"c1","handover":"<handover>\nx\n</handover>""""))
            .on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
        val chat = setup(api).chat
        chat.openConversation("c1")
        chat.addSelection(button)
        chat.send("ei button ta boro koro")
        assertEquals(emptyList(), chatBodies(api))
        var s = chat.state.value
        assertTrue(s.full)
        assertEquals(ProblemCode.ConversationFull, s.problem?.code)
        assertEquals(listOf(button), s.selections.map { it.selection })

        chat.continueConversation()
        s = chat.state.value
        assertEquals("c2", s.conversationId)
        assertFalse(s.full)
        assertTrue(s.canSelect)
        assertEquals(listOf(button), s.selections.map { it.selection })
        chat.send("ei button ta boro koro")
        assertEquals(
            parse("""{"message":"ei button ta boro koro","conversationId":"c2","selections":[$buttonJson]}"""),
            chatBodies(api).single(),
        )
        chat.close()
    }

    @Test
    fun `a message the server finds full (409) - its chips come back, stale ones never do`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
            .on("POST", "/v1/chat", jsonReply("""{"code":"conversation_too_long","detail":"This conversation is too long."}""", 409))
        val chat = setup(api).chat
        chat.addSelection(button)
        chat.send("first")
        assertEquals(emptyList(), chat.state.value.selections)
        // The next message has no chips and is refused as full: the earlier, sent chips must not come back.
        chat.send("second")
        assertTrue(chat.state.value.full)
        assertEquals(emptyList(), chat.state.value.selections)
        chat.close()

        val again = setup(
            FakeApi().on("POST", "/v1/chat", jsonReply("""{"code":"conversation_too_long","detail":"too long"}""", 409)),
        ).chat
        again.addSelection(button)
        again.send("ei ta")
        assertTrue(again.state.value.full)
        assertEquals(listOf(button), again.state.value.selections.map { it.selection })
        again.close()
    }

    @Test
    fun `history shows what a message pointed at, not the text block the model read`() {
        val block = "<selection>\n- selection 1: button “Add to cart”\n</selection>"
        val messages = parse(
            """[{"role":"user","content":[{"type":"text","text":"ei button ta boro koro"},""" +
                """{"type":"text","text":${JsonObject(mapOf("t" to kotlinx.serialization.json.JsonPrimitive(block)))["t"]},""" +
                """"providerOptions":{"ghuri":{"selections":[$buttonJson,{"nope":1}]}}}]}]""",
        ) as kotlinx.serialization.json.JsonArray
        val user = messagesFromHistory(messages).single().freeze()
        assertEquals(2, user.parts.size)
        assertEquals(listOf(button), (user.parts[0] as SelectionsPart).selections)
        assertEquals("ei button ta boro koro", (user.parts[1] as TextPart).text)
    }
}
