// Photos in the core, with a fake preparer and uploader (the platform preparers are tested on iOS and Android).
package org.ghuri.ai.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotosTest {
    private class Uploads : PhotoUploader {
        val uploaded = mutableListOf<UploadInfo>()
        val discarded = mutableListOf<Attachment>()
        var failNext = false
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun upload(bytes: ByteArray, info: UploadInfo, onProgress: (Double) -> Unit): Attachment {
            gate?.await()
            onProgress(0.5)
            if (failNext) {
                failNext = false
                error("The network went away.")
            }
            uploaded.add(info)
            return Attachment(ref = "file-${uploaded.size}", name = "", contentType = "", size = info.size)
        }

        override suspend fun discard(attachment: Attachment) {
            discarded.add(attachment)
        }
    }

    /** Makes every picture a 100-byte JPEG of 800 × 600. */
    private val preparer = ImagePreparer { _, _, _, _ -> PreparedImage(ByteArray(100), "image/jpeg", 800, 600) }

    private val capabilities = """{"paused":false,"attachments":{"enabled":true,"maxCount":2,"vision":true}}"""

    private fun photo(name: String = "shot.png", type: String = "image/png") = PhotoSource(ByteArray(5_000), name, type)

    @Test
    fun `no photos before Ghuri AI says the app takes them, and none without an uploader`() = runBlocking {
        val chat = makeChat(FakeApi(), photos = Uploads(), preparer = preparer)
        assertFalse(chat.state.value.canAttach)
        assertEquals(emptyList(), chat.addPhotos(listOf(photo())))
        chat.close()
        val noUploader = makeChat(FakeApi().on("GET", "/v1/capabilities", jsonReply(capabilities)))
        noUploader.loadCapabilities()
        assertFalse(noUploader.state.value.canAttach)
        noUploader.close()
    }

    @Test
    fun `checked, scaled, uploaded and sent with the message`() = runBlocking {
        val uploads = Uploads()
        val api = FakeApi()
            .on("GET", "/v1/capabilities", jsonReply(capabilities))
            .on("POST", "/v1/chat", sseReply(fixture("read-answer.sse")))
        val chat = makeChat(api, photos = uploads, preparer = preparer)
        chat.loadCapabilities()
        assertTrue(chat.state.value.canAttach)
        assertEquals(AttachmentLimits(AttachmentDefaults.accept, 2, AttachmentDefaults.MAX_BYTES, 1568, 1_000_000), chat.attachmentLimits())

        val ids = chat.addPhotos(listOf(photo(), photo("doc.pdf", "application/pdf"), photo("b.jpg", "image/jpeg"), photo("c.jpg", "image/jpeg")))
        assertEquals(4, ids.size)
        val s = chat.waitFor("uploads") { st -> st.uploads.none { it.status == UploadStatus.Preparing || it.status == UploadStatus.Uploading } }
        assertEquals(
            listOf(UploadStatus.Ready to null, UploadStatus.Failed to UploadError.Type, UploadStatus.Ready to null, UploadStatus.Failed to UploadError.Count),
            s.uploads.map { it.status to it.error },
        )
        // The PNG became a JPEG: its name says so.
        assertEquals("shot.jpg", s.uploads[0].name)
        assertEquals(Attachment("file-1", "shot.jpg", "image/jpeg", 100, 800, 600), s.uploads[0].attachment?.copy(ref = "file-1"))

        // Refused chips are removed by the user before sending; a failed upload would block sending.
        chat.removeUpload(ids[1])
        chat.removeUpload(ids[3])
        chat.send("ei duita")
        val body = parse(api.requests.last().body!!).jsonObject
        assertEquals(2, body["attachments"]!!.jsonArray.size)
        assertEquals("true", body["capabilities"]!!.jsonObject["attachments"]!!.jsonPrimitive.content)
        val user = chat.state.value.messages.first()
        assertEquals(listOf("attachments", "text"), user.parts.map { if (it is AttachmentsPart) "attachments" else "text" })
        assertTrue(chat.state.value.uploads.isEmpty())
        assertTrue(uploads.discarded.isEmpty(), "sent photos are never discarded")
        chat.close()
    }

    @Test
    fun `a failed upload blocks sending until it is uploaded again or removed`() = runBlocking {
        val uploads = Uploads().apply { failNext = true }
        val api = FakeApi().on("GET", "/v1/capabilities", jsonReply(capabilities))
        val chat = makeChat(api, photos = uploads, preparer = preparer)
        chat.loadCapabilities()
        val id = chat.addPhoto(photo())!!
        val failed = chat.waitFor("failure") { it.uploads.single().status == UploadStatus.Failed }
        assertEquals(UploadError.Upload, failed.uploads.single().error)
        assertEquals("The network went away.", failed.uploads.single().message)
        chat.send("ei")
        assertEquals(1, api.requests.size, "nothing sent while a photo can be retried")
        chat.retryUpload(id)
        chat.waitFor("ready") { it.uploads.single().status == UploadStatus.Ready }
        chat.close()
    }

    @Test
    fun `too large after scaling is refused, and a removed photo is discarded`() = runBlocking {
        val uploads = Uploads()
        val api = FakeApi().on("GET", "/v1/capabilities", jsonReply(capabilities))
        val big = ImagePreparer { _, _, _, _ -> PreparedImage(ByteArray(6 * 1024 * 1024), "image/jpeg") }
        val chat = makeChat(api, photos = uploads, preparer = big)
        chat.loadCapabilities()
        chat.addPhoto(photo())
        chat.waitFor("refused") { it.uploads.single().error == UploadError.Size }
        chat.close()

        val ok = makeChat(FakeApi().on("GET", "/v1/capabilities", jsonReply(capabilities)), photos = uploads, preparer = preparer)
        ok.loadCapabilities()
        val id = ok.addPhoto(photo())!!
        ok.waitFor("ready") { it.uploads.single().status == UploadStatus.Ready }
        ok.removeUpload(id)
        delay(50)
        assertEquals(1, uploads.discarded.size)
        ok.close()
    }

    @Test
    fun `a photo removed while it uploads is discarded when the product answers`() = runBlocking {
        val uploads = Uploads()
        val chat = makeChat(FakeApi().on("GET", "/v1/capabilities", jsonReply(capabilities)), photos = uploads, preparer = preparer)
        chat.loadCapabilities()
        val id = chat.addPhoto(photo())!!
        chat.waitFor("ready") { it.uploads.single().status == UploadStatus.Ready }
        // A new conversation drops the draft: its uploaded photo will not be sent.
        chat.newConversation()
        delay(50)
        assertEquals(listOf("file-1"), uploads.discarded.map { it.ref })
        assertTrue(chat.state.value.uploads.none { it.id == id })
        chat.close()
    }

    @Test
    fun `names follow the picture's type`() {
        assertEquals("homepage.jpg", nameFor("homepage.png", "image/jpeg"))
        assertEquals("IMG_0042.jpg", nameFor("IMG_0042.HEIC", "image/jpeg"))
        assertEquals("a.jpeg", nameFor("a.jpeg", "image/jpeg"))
        assertEquals("v1.2 shot.png", nameFor("v1.2 shot", "image/png"))
        assertEquals("x.bmp", nameFor("x.bmp", "image/bmp"))
        assertEquals(1568 to 1176, scaledSize(4032, 3024, 1568))
        assertEquals(100 to 50, scaledSize(100, 50, 1568))
        assertEquals(1 to 2048, scaledSize(1, 5000, 2048))
    }
}
