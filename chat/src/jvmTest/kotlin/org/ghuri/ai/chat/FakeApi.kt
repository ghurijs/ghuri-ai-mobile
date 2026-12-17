// A fake Ghuri AI for the tests, on Ktor's MockEngine: answers from the recorded fixtures in contract/ (the same ones
// the widget's tests use). No network.
package org.ghuri.ai.chat

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.time.Instant

val CONTRACT: File = File(System.getProperty("contract.dir") ?: error("contract.dir is not set (run through Gradle)"))

fun fixture(name: String): String = File(CONTRACT, name).readText()

const val API = "https://ai.example.com"

/** What a test saw of one request. */
data class Seen(
    val method: String,
    val path: String,
    val token: String,
    val body: String?,
    val accept: String?,
    val timeouts: io.ktor.client.plugins.HttpTimeoutConfig?,
    val contentType: String? = null,
)

/** One answer: a status, headers, and a body (streamed in small pieces, as a real network splits it). */
class Reply(
    val status: Int = 200,
    val headers: Map<String, String> = emptyMap(),
    val body: String = "",
    val contentType: String = "application/json",
    /** Bytes per read, so events and characters are split across reads. */
    val piece: Int = 7,
    /** Never end the body (a reply still being written). */
    val hold: Boolean = false,
    /** Fail the request before any answer (no network). */
    val fail: Boolean = false,
    /** Wait for this before answering. */
    val gate: CompletableDeferred<Unit>? = null,
    /** After the body, the connection fails (a phone that lost its network mid-reply). */
    val drop: Boolean = false,
    /** With [hold]: a keep-alive comment every this many ms (a live connection while the model thinks). */
    val heartbeat: Long? = null,
)

fun sseReply(text: String, piece: Int = 7, hold: Boolean = false) =
    Reply(body = text, contentType = "text/event-stream", piece = piece, hold = hold)

/** The first [events] events of a stream, then the connection fails. `x-turn-id` as Ghuri AI sends it. */
fun droppedReply(text: String, events: Int, turnId: Int = 2) = Reply(
    body = text.split("\n\n").filter { it.startsWith("data: ") }.take(events).joinToString("") { "$it\n\n" },
    contentType = "text/event-stream",
    headers = mapOf("x-turn-id" to turnId.toString()),
    drop = true,
)

fun jsonReply(body: String, status: Int = 200, headers: Map<String, String> = emptyMap()) =
    Reply(status = status, headers = headers, body = body)

/**
 * The first [events] events of a stream, then the connection stays open and silent (a connection that died without
 * the phone being told, or a turn that never ends), or sends only keep-alives every [heartbeat] ms.
 */
fun heldReply(text: String, events: Int, turnId: Int = 1, heartbeat: Long? = null) = Reply(
    body = text.split("\n\n").filter { it.startsWith("data: ") }.take(events).joinToString("") { "$it\n\n" },
    contentType = "text/event-stream",
    headers = mapOf("x-turn-id" to turnId.toString()),
    hold = true,
    heartbeat = heartbeat,
)

/** Routes answered in order of registration; each is used for one request (`always`: for every one). */
class FakeApi {
    val requests = mutableListOf<Seen>()
    private class Route(val method: String, val path: String, val withQuery: Boolean, val reply: Reply, val always: Boolean)
    private val routes = mutableListOf<Route>()

    /** [path] with a query is matched with it exactly; without one, on the path alone (the widget's FakeApi). */
    fun on(method: String, path: String, reply: Reply, always: Boolean = false): FakeApi {
        synchronized(this) { routes.add(Route(method, path, path.contains('?'), reply, always)) }
        return this
    }

    val engine = MockEngine { request -> answer(request) }

    private suspend fun MockRequestHandleScope.answer(request: HttpRequestData): HttpResponseData {
        val path = request.url.encodedPath
        val full = request.url.encodedPathAndQuery
        val body = when (val c = request.body) {
            is TextContent -> c.text
            is OutgoingContent.ByteArrayContent -> c.bytes().decodeToString()
            else -> null
        }
        val route = synchronized(this@FakeApi) {
            requests.add(
                Seen(
                    method = request.method.value,
                    path = full,
                    token = (request.headers[HttpHeaders.Authorization] ?: "").removePrefix("Bearer "),
                    body = body,
                    accept = request.headers[HttpHeaders.Accept],
                    timeouts = request.getCapabilityOrNull(io.ktor.client.plugins.HttpTimeoutCapability),
                    contentType = request.body.contentType?.toString(),
                ),
            )
            val i = routes.indexOfFirst { r ->
                r.method == request.method.value && (if (r.withQuery) r.path == full else r.path == path)
            }
            if (i == -1) null else if (routes[i].always) routes[i] else routes.removeAt(i)
        } ?: error("Unexpected request in a test: ${request.method.value} $full")
        val reply = route.reply
        reply.gate?.await()
        if (reply.fail) throw java.io.IOException("no network")
        val bytes = reply.body.encodeToByteArray()
        val channel: ByteReadChannel = CoroutineScope(Dispatchers.Default).writer {
            var i = 0
            while (i < bytes.size) {
                val end = minOf(bytes.size, i + reply.piece)
                channel.writeFully(bytes, i, end)
                channel.flush()
                i = end
            }
            if (reply.hold && reply.heartbeat != null) {
                while (true) {
                    kotlinx.coroutines.delay(reply.heartbeat)
                    channel.writeFully(": keep-alive\n\n".encodeToByteArray())
                    channel.flush()
                }
            }
            if (reply.hold) awaitCancellation()
            if (reply.drop) {
                // Closing with an error discards bytes not read yet: let the reader take what was delivered first.
                kotlinx.coroutines.delay(100)
                throw java.io.IOException("connection lost")
            }
        }.channel
        val headers = buildMap {
            put(HttpHeaders.ContentType, listOf(reply.contentType))
            reply.headers.forEach { (k, v) -> put(k, listOf(v)) }
        }
        return respond(channel, HttpStatusCode.fromValue(reply.status), io.ktor.http.Headers.build { headers.forEach { (k, v) -> appendAll(k, v) } })
    }
}

/** The app's backend in the tests: hands out numbered sessions. */
class FakeSessions(
    private val now: () -> Long = { NOW },
    private val ttlMs: Long = 3_600_000,
) : SessionProvider {
    var started = 0
    val refreshed = mutableListOf<String>()
    val ended = mutableListOf<String>()
    var signedOut = false
    var refreshFails = false

    override suspend fun start(): SessionInfo {
        if (signedOut) throw SignedOutException()
        started += 1
        return SessionInfo(
            sessionId = "session-$started",
            sessionToken = "gas_token-$started",
            expiresAt = Instant.ofEpochMilli(now() + ttlMs).toString(),
        )
    }

    override suspend fun refreshUserToken(sessionId: String) {
        refreshed.add(sessionId)
        if (refreshFails) error("gone")
    }

    override suspend fun end(sessionId: String) {
        ended.add(sessionId)
    }
}

val NOW: Long = Instant.parse("2026-11-25T10:00:00Z").toEpochMilli()

/** A chat wired to [api]. */
fun makeChat(
    api: FakeApi,
    sessions: FakeSessions = FakeSessions(),
    photos: PhotoUploader? = null,
    preparer: ImagePreparer? = null,
    now: () -> Long = { NOW },
    autoReloadDelays: List<Long> = emptyList(),
    locale: String? = null,
    selections: Boolean = false,
    /** Empty: a lost reply is shown as cut off at once (the recorded contract, and tests of what follows a cut-off). */
    recoverDelays: List<Long> = emptyList(),
    replyLimitMs: Long = Timeouts.REPLY_MS,
    foregroundSilenceMs: Long = Timeouts.FOREGROUND_SILENCE_MS,
    endedGraceMs: Long = Timeouts.ENDED_GRACE_MS,
): GhuriChat = GhuriChat.forTest(
    config = GhuriChatConfig(apiUrl = "$API/", locale = locale, selections = selections, recoverDelays = recoverDelays),
    sessions = sessions,
    photos = photos,
    engine = api.engine,
    now = now,
    preparer = preparer,
    autoReloadDelays = autoReloadDelays,
    replyLimitMs = replyLimitMs,
    foregroundSilenceMs = foregroundSilenceMs,
    endedGraceMs = endedGraceMs,
)

val testJson = Json { ignoreUnknownKeys = true }

fun parse(text: String): JsonElement = testJson.parseToJsonElement(text)
