// What the client SENDS, for every request that is not a GET: method, path, content type and the exact JSON body.
// The contract replays answers and compares end states, but does not record the TypeScript client's requests, so
// these bodies are pinned here, each checked by hand against the widget's core/client.ts and the server's views
// (ghuri-ai src/chat/views.ts: ChatView, ApprovalView, ConversationContinueView, AllowanceDetailView; attachments in
// src/chat/attachments.ts parseAttachments).
//
// client.ts sends optional fields only when they have a value (`...(x ? { x } : {})`); the server reads
// `allowForConversation` only when it is `true` and `reason` only when it is a string, so a missing key and null are
// not the same to it: Kotlin must omit them, never send null.
//
// Not a request to Ghuri AI: the user-token refresh (`PUT /v1/sessions/<id>/user-token`) is the product backend's
// call, made through SessionProvider.refreshUserToken; the core never calls Ghuri AI's session endpoints.
package org.ghuri.ai.chat

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RequestsTest {
    private fun assertBody(expected: String, seen: Seen) {
        val diffs = mutableListOf<String>()
        diff("body", parse(expected), seen.body?.let { parse(it) }, diffs)
        assertEquals(emptyList(), diffs, "body of ${seen.method} ${seen.path}: ${seen.body}")
        assertEquals("application/json", seen.contentType?.substringBefore(';'), "content type of ${seen.method} ${seen.path}")
    }

    private fun Seen.line() = "$method $path"

    private val approvals = "/v1/conversations/conversationId-1/approvals"

    @Test
    fun `chat - a new conversation, then a message in it`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
            .on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
        val chat = makeChat(api)
        chat.send("  lal saree koto?  ")
        chat.send("aro?")
        val (first, second) = api.requests
        assertEquals("POST /v1/chat", first.line())
        // Trimmed; no conversationId, no attachments, and no capabilities without an uploader.
        assertBody("""{"message":"lal saree koto?"}""", first)
        assertBody("""{"message":"aro?","conversationId":"conversationId-1"}""", second)
        assertEquals("text/event-stream, application/json;q=0.9", first.accept)
        chat.close()
    }

    @Test
    fun `chat - photos and the capability only a client that uploads sends`() = runBlocking {
        val uploader = object : PhotoUploader {
            override suspend fun upload(bytes: ByteArray, info: UploadInfo, onProgress: (Double) -> Unit) =
                Attachment(ref = "files/42", name = info.name, contentType = info.contentType, size = info.size, width = 800, height = 600, thumbnailUrl = "https://admin.gogarage.app/t/42.jpg")
        }
        val preparer = ImagePreparer { _, _, _, _ -> PreparedImage(ByteArray(100), "image/jpeg", 800, 600) }
        val api = FakeApi()
            .on("GET", "/v1/capabilities", jsonReply("""{"attachments":{"enabled":true}}"""))
            .on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
            .on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
        val chat = makeChat(api, photos = uploader, preparer = preparer)
        chat.loadCapabilities()
        chat.addPhoto(PhotoSource(ByteArray(10), "IMG_1.HEIC", "image/jpeg"))
        chat.waitFor("ready") { it.uploads.single().status == UploadStatus.Ready }
        chat.send("")
        chat.send("ar ekta")
        val (_, photos, next) = api.requests
        // Photos only (no words) is a message the server takes: `message` is "" (client.ts sends it as it is).
        assertBody(
            """{"message":"","attachments":[{"ref":"files/42","name":"IMG_1.jpg","contentType":"image/jpeg","size":100,"width":800,"height":600,"thumbnailUrl":"https://admin.gogarage.app/t/42.jpg"}],"capabilities":{"attachments":true}}""",
            photos,
        )
        // In an existing conversation the capability is not sent again (Ghuri AI pinned it when it started).
        assertBody("""{"message":"ar ekta","conversationId":"conversationId-1"}""", next)
        chat.close()
    }

    @Test
    fun `approvals - approveAll, with and without allowing for the conversation`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", sseReply(fixture("paused.sse")))
            .on("POST", approvals, sseReply(fixture("approved.sse")))
        val chat = makeChat(api)
        chat.send("stock 20")
        chat.approveAll()
        val sent = api.requests[1]
        assertEquals("POST $approvals", sent.line())
        assertBody("""{"decisions":[{"approvalId":"approvalId-1","approved":true}]}""", sent)
        chat.close()

        val api2 = FakeApi()
            .on("POST", "/v1/chat", sseReply(fixture("allowable.sse")))
            .on("POST", approvals, sseReply(fixture("allow-granted.sse")))
        val chat2 = makeChat(api2)
        chat2.send("notun design")
        val id = chat2.state.value.pendingApprovals.single().approvalId
        chat2.approveAll(allowForConversation = true)
        assertBody("""{"decisions":[{"approvalId":"$id","approved":true,"allowForConversation":true}]}""", api2.requests[1])
        chat2.close()
    }

    @Test
    fun `approvals - rejectAll with and without a reason, and decide as given`() = runBlocking {
        for ((reason, expected) in listOf(
            "Not now" to """{"decisions":[{"approvalId":"approvalId-1","approved":false,"reason":"Not now"}]}""",
            null to """{"decisions":[{"approvalId":"approvalId-1","approved":false}]}""",
            "" to """{"decisions":[{"approvalId":"approvalId-1","approved":false}]}""",
        )) {
            val api = FakeApi()
                .on("POST", "/v1/chat", sseReply(fixture("paused.sse")))
                .on("POST", approvals, sseReply(fixture("approved.sse")))
            val chat = makeChat(api)
            chat.send("stock 20")
            chat.rejectAll(reason)
            assertBody(expected, api.requests[1])
            chat.close()
        }
        val api = FakeApi()
            .on("POST", "/v1/chat", sseReply(fixture("paused.sse")))
            .on("POST", approvals, sseReply(fixture("approved.sse")))
        val chat = makeChat(api)
        chat.send("stock 20")
        chat.decide(listOf(Decision("approvalId-1", approved = true, reason = null, allowForConversation = false)))
        // false is sent as given (client.ts passes the caller's decisions through); the server reads only true.
        assertBody("""{"decisions":[{"approvalId":"approvalId-1","approved":true,"allowForConversation":false}]}""", api.requests[1])
        chat.close()
    }

    @Test
    fun `continue - an empty body, or the photo capability from a client that uploads`() = runBlocking {
        for (withPhotos in listOf(false, true)) {
            val continued = parse(fixture("continued.json")) as kotlinx.serialization.json.JsonObject
            val api = FakeApi()
                .on("POST", "/v1/chat", sseReply(fixture("paused-full.sse")))
                .on("POST", approvals, sseReply(fixture("approved-full.sse")))
                .on("POST", "/v1/conversations/conversationId-1/continue", jsonReply(continued["continue"].toString(), 201))
                .on("GET", "/v1/conversations/conversationId-2", jsonReply(continued["new"].toString()))
            val uploader = if (withPhotos) object : PhotoUploader {
                override suspend fun upload(bytes: ByteArray, info: UploadInfo, onProgress: (Double) -> Unit) =
                    Attachment("r", "n", "image/jpeg")
            } else null
            val chat = makeChat(api, photos = uploader)
            chat.send("Katan er stock 20 kore dao")
            chat.approveAll()
            chat.continueConversation()
            val sent = api.requests[2]
            assertEquals("POST /v1/conversations/conversationId-1/continue", sent.line())
            assertBody(if (withPhotos) """{"capabilities":{"attachments":true}}""" else "{}", sent)
            assertEquals("conversationId-2", chat.state.value.conversationId)
            chat.close()
        }
    }

    @Test
    fun `allowance - DELETE with the tool in the path and no body`() = runBlocking {
        val api = FakeApi()
            .on("POST", "/v1/chat", sseReply(fixture("allowable.sse")))
            .on("POST", approvals, sseReply(fixture("allow-granted.sse")))
        val chat = makeChat(api)
        chat.send("notun design")
        chat.approveAll(allowForConversation = true)
        val tool = chat.state.value.allowances.single().toolName
        api.on("DELETE", "/v1/conversations/conversationId-1/allowances/$tool", jsonReply("""{"allowances":[]}"""))
        assertEquals(true, chat.revokeAllowance(tool))
        val sent = api.requests.last()
        assertEquals("DELETE /v1/conversations/conversationId-1/allowances/$tool", sent.line())
        assertNull(sent.body?.ifEmpty { null })
        assertEquals(emptyList(), chat.state.value.allowances)
        chat.close()
    }

    @Test
    fun `ids in a path are escaped, and GET requests carry no body`() = runBlocking {
        val api = FakeApi()
            .on("GET", "/v1/conversations/a%2Fb%20c", jsonReply(fixture("conversation.json")))
            .on("GET", "/v1/conversations?limit=5&offset=10", jsonReply(fixture("conversations.json")))
        val chat = makeChat(api)
        chat.openConversation("a/b c")
        chat.listConversations(limit = 5, offset = 10)
        assertEquals(listOf("GET /v1/conversations/a%2Fb%20c", "GET /v1/conversations?limit=5&offset=10"), api.requests.map { it.line() })
        api.requests.forEach { assertNull(it.body?.ifEmpty { null }) }
        chat.close()
    }
}
