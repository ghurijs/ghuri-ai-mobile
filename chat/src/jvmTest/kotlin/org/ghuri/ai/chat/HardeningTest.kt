// The HTTP client carries a bearer token: no redirects, https only (loopback excepted), watches end with the chat.
package org.ghuri.ai.chat

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HardeningTest {
    @Test
    fun `a redirect is not followed and the token goes nowhere else`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", jsonReply("", 302, mapOf("location" to "https://elsewhere.example.net/steal")))
            .on("GET", "/v1/conversations?limit=30&offset=0", jsonReply("", 301, mapOf("location" to "https://elsewhere.example.net/")))
        val chat = makeChat(api)
        chat.send("hi")
        assertEquals(ProblemCode.Failed, chat.state.value.problem?.code)
        val e = assertFailsWith<GhuriChatException> { chat.listConversations() }
        assertEquals(ProblemCode.Failed, e.problem.code)
        assertEquals(listOf("POST /v1/chat", "GET /v1/conversations?limit=30&offset=0"), api.requests.map { "${it.method} ${it.path}" })
        chat.close()
    }

    @Test
    fun `apiUrl must be https, except loopback hosts for development`() {
        assertEquals("https://ai.ghuri.org", checkedApiUrl("https://ai.ghuri.org/"))
        assertEquals("HTTPS://AI.ghuri.org/x", checkedApiUrl("HTTPS://AI.ghuri.org/x//"))
        for (dev in listOf("http://localhost:8787", "http://127.0.0.1:8787", "http://10.0.2.2:8787", "http://[::1]:8787")) {
            assertEquals(dev, checkedApiUrl(dev))
        }
        for (bad in listOf(
            "http://ai.ghuri.org", "http://localhost.evil.example", "http://10.0.2.3", "ftp://ai.ghuri.org",
            "ai.ghuri.org", "", "https://user:pass@ai.ghuri.org", "http://localhost@evil.example",
        )) {
            assertFailsWith<IllegalArgumentException>(bad) { checkedApiUrl(bad) }
        }
        assertFailsWith<IllegalArgumentException> {
            GhuriChat(GhuriChatConfig(apiUrl = "http://ai.ghuri.org"), FakeSessions())
        }
    }

    @Test
    fun `closing the chat ends its watches`() = runBlocking {
        val chat = makeChat(FakeApi())
        val seen = mutableListOf<ChatState>()
        val watch = chat.watch { seen.add(it) } as WatchHandle
        val events = chat.watchEvents { } as WatchHandle
        delay(50)
        assertTrue(seen.isNotEmpty())
        assertTrue(watch.job.isActive && events.job.isActive)
        chat.close()
        watch.job.join()
        events.job.join()
        assertTrue(watch.job.isCancelled && events.job.isCancelled)
    }

    @Test
    fun `closing a watch ends only that watch`() = runBlocking {
        val chat = makeChat(FakeApi())
        val a = chat.watch { } as WatchHandle
        val b = chat.watch { } as WatchHandle
        a.close()
        a.job.join()
        assertTrue(a.job.isCancelled && b.job.isActive)
        chat.close()
    }
}
