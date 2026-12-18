// One chat with Ghuri AI for one signed-in user: a port of the web widget's core/client.ts (ChatClient). It starts and
// renews the session through the app's backend, sends messages, reads the streamed reply, handles confirmations,
// history and every error, and publishes immutable state for screens to draw. It never sees the app key or the
// user's MCP token; the session token lives in memory only and is never logged or put in a URL.
//
// Where the widget's code is the answer, this copies it. The additions are the ones docs/mobile-client.md names:
// appForeground() / appBackground(), the signed-out problem, the automatic reload after a cut-off, the timeouts.
//
// A reply whose connection was lost (a phone on 4G) is not an error yet: Ghuri AI goes on with the turn. recover()
// reads the conversation's real state first, waits while the turn still runs there, and never sends anything again.
package org.ghuri.ai.chat

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.time.Instant

/** How the chat reaches Ghuri AI, and its words. */
public data class GhuriChatConfig(
    /** Ghuri AI's base URL, e.g. `https://ai.ghuri.org`. */
    val apiUrl: String,
    /** `bn…` for Bangla, anything else English. */
    val locale: String? = null,
    /** The product's words for its place and main screen (GoGarageBD: "garage", "app"). */
    val words: PlaceWords = PlaceWords(),
    /** Change any label, e.g. `{ it.copy(send = "Ask") }`. */
    val labels: ((Labels) -> Labels)? = null,
    /** The product's own photo limits (within what the app's profile takes). */
    val attachments: AttachmentOptions = AttachmentOptions(),
    /**
     * This host lets the user point at elements of its page ([GhuriChat.addSelection]), e.g. a store's design preview
     * beside the chat (the web widget's `selections: true`). With it, the chat asks Ghuri AI whether the app takes
     * selections; without it, [GhuriChat.addSelection] does nothing.
     */
    val selections: Boolean = false,
    /**
     * After a reply's connection was lost: the waits, in milliseconds, before each read of the conversation's real
     * state from Ghuri AI (the web widget's `recoverDelays`). While Ghuri AI says the turn is still running, the chat
     * waits and reads again; when the list runs out, the reply is shown as cut off. Empty: never read, show the reply
     * as cut off at once.
     */
    val recoverDelays: List<Long> = DEFAULT_RECOVER_DELAYS_MS,
) {
    /** As before [recoverDelays] (0.2.0), for Swift, which has no default arguments. */
    public constructor(
        apiUrl: String,
        locale: String?,
        words: PlaceWords,
        labels: ((Labels) -> Labels)?,
        attachments: AttachmentOptions,
        selections: Boolean,
    ) : this(apiUrl, locale, words, labels, attachments, selections, DEFAULT_RECOVER_DELAYS_MS)
}

/**
 * [GhuriChatConfig.recoverDelays] unless the app says otherwise: 1, 2, 3 s, then every 5 s; about two minutes in all,
 * longer than Ghuri AI holds a conversation for a turn that died (90 s).
 */
public val DEFAULT_RECOVER_DELAYS_MS: List<Long> = listOf(1_000L, 2_000L, 3_000L) + List(23) { 5_000L }

/** Reads that may fail in a row (the network is still away) before the reply is shown as cut off. */
private const val RECOVER_FAILED_READS = 4

/** A request that failed: [problem] says what to tell the user ([GhuriChat.listConversations]). */
public class GhuriChatException(public val problem: Problem, cause: Throwable? = null) :
    Exception("Ghuri AI: ${problem.code.wire}", cause)

/** Something to stop: what [GhuriChat.watch] returns. */
public fun interface Closeable {
    public fun close()
}

/** A watch's collector: a child of the chat's own scope, so [GhuriChat.close] ends it too. */
internal class WatchHandle(val job: Job) : Closeable {
    override fun close() {
        job.cancel()
    }
}

/** Hosts that may be reached over plain http, for development (the Android emulator reaches its computer at 10.0.2.2). */
private val LOOPBACK = setOf("localhost", "127.0.0.1", "10.0.2.2", "[::1]", "::1")

/**
 * The API URL without its trailing slashes. Only `https://`, except loopback hosts for development: the session token
 * never crosses a network in clear text.
 */
internal fun checkedApiUrl(apiUrl: String): String {
    val url = apiUrl.trim().trimEnd('/')
    val match = Regex("^([A-Za-z][A-Za-z0-9+.-]*)://(\\[[^\\]]*\\]|[^/:?#@]*)", RegexOption.IGNORE_CASE).find(url)
        ?: throw IllegalArgumentException("apiUrl must be an https URL, e.g. https://ai.ghuri.org")
    val scheme = match.groupValues[1].lowercase()
    val host = match.groupValues[2].lowercase()
    require(host.isNotEmpty() && !url.contains('@')) { "apiUrl must be an https URL without credentials" }
    require(scheme == "https" || (scheme == "http" && host in LOOPBACK)) {
        "apiUrl must be https:// (plain http only for localhost, 127.0.0.1, 10.0.2.2 or [::1])"
    }
    return url
}

/** A request answered with an error status, kept so the caller can turn it into a [Problem]. */
internal class HttpError(
    val status: Int,
    val code: String,
    val detail: String,
    val retryAfter: Int?,
    /** The field errors of a `400` (`{ attachments: [...] }`). */
    val fields: JsonObject,
) : Exception(detail.ifEmpty { "HTTP $status" })

/** What the user is told about a failed request. */
internal fun problemFor(err: Throwable?): Problem {
    if (err is SignedOutException) return Problem(ProblemCode.SignedOut)
    if (err is GhuriChatException) return err.problem
    if (err !is HttpError) return Problem(ProblemCode.Unavailable)
    val status = err.status
    val code = err.code
    val photos = err.fields["attachments"]
    val selections = err.fields["selections"]
    if (status == 400 && selections is JsonArray) {
        return Problem(ProblemCode.SelectionsRefused, message = selections.firstOrNull().str())
    }
    if (status == 400 && photos is JsonArray) return Problem(ProblemCode.PhotosRefused, message = photos.firstOrNull().str())
    // The app's monthly limit: not "try again in a moment", so not 429.
    if (code == "spending_cap_reached") return Problem(ProblemCode.Paused)
    if (status == 429) return Problem(ProblemCode.Throttled, retryAfter = err.retryAfter)
    if (code == "turn_in_progress") return Problem(ProblemCode.InProgress)
    if (code == "conversation_too_long") return Problem(ProblemCode.ConversationFull)
    if (code == "mcp_forbidden") return Problem(ProblemCode.Forbidden)
    if (code == "mcp_unavailable" || status == 502) return Problem(ProblemCode.StoreUnreachable)
    if (code == "model_unavailable" || code == "no_active_profile" || status == 503) return Problem(ProblemCode.Unavailable)
    return Problem(ProblemCode.Failed, message = err.detail.ifEmpty { null })
}

/** A session is renewed this long before it expires, so a request never starts on a session about to end. */
private const val SESSION_MARGIN_MS = 30_000L

/** Shown on a change that had started before and whose result was lost (it is never run again). */
private const val STARTED_TEXT = "This change had already started, and its result was not recorded. Check before trying again."

/**
 * Timeouts (docs/mobile-client.md, section 3): OkHttp's 10 s read default is not used. Ghuri AI sends a keep-alive
 * comment after 15 s of silence, so 45 s without a byte is three missed ones: the connection is dead, and what happened
 * is read from the conversation (recover()).
 */
internal object Timeouts {
    const val CONNECT_MS = 15_000L
    const val IDLE_READ_MS = 45_000L
    const val JSON_MS = 30_000L

    /**
     * The longest a reply is read, keep-alives or not. Ghuri AI stops a turn after 5 minutes; a stream still open a
     * minute after that is given up and the conversation is read instead (recover()), so "Working…" never stays.
     */
    const val REPLY_MS = 6 * 60_000L

    /**
     * Back on screen with a reply being read: a connection that sends nothing for this long (a keep-alive comes every
     * 15 s) died while the app was away, and the conversation is read instead of waiting for [IDLE_READ_MS].
     */
    const val FOREGROUND_SILENCE_MS = 20_000L

    /** Back on screen, Ghuri AI says the reply's turn already ended: the stream has this long to deliver its end. */
    const val ENDED_GRACE_MS = 2_000L
}

/** After a cut-off: reload the conversation by itself after these delays, until one works (section 3). */
internal val AUTO_RELOAD_DELAYS_MS = listOf(5_000L, 15_000L, 30_000L)

/** The app came back after this long away: reload the open conversation. */
private const val AWAY_RELOAD_MS = 60_000L

private val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = false
}

/**
 * Whether a session is safe to use for a new request. An expiry that cannot be read is trusted until Ghuri AI says
 * otherwise (a 401 starts a new session), rather than starting a new session on every request.
 */
private fun sessionUsable(s: SessionInfo, now: Long): Boolean {
    val expires = try {
        Instant.parse(s.expiresAt).toEpochMilliseconds()
    } catch (_: Exception) {
        return true
    }
    return expires - SESSION_MARGIN_MS > now
}

private fun isDate(iso: String): Boolean = try {
    Instant.parse(iso)
    true
} catch (_: Exception) {
    false
}

private fun nowMs(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()

/** What the app's active profile allows for photos (Ghuri AI's `GET /v1/capabilities`). */
private data class AttachmentPolicy(
    val enabled: Boolean,
    val accept: List<String>? = null,
    val maxCount: Int? = null,
    val vision: Boolean = false,
)

/** What the app's active profile allows for selections (Ghuri AI's `GET /v1/capabilities`). */
private data class SelectionPolicy(val enabled: Boolean, val maxCount: Int? = null)

/** Ghuri AI's most selections per message. */
public const val SELECTION_MAX: Int = 3

/** Ghuri AI's limits for one selection's text fields: cut here so a long heading never makes a message fail. */
private object SelectionText {
    const val LABEL = 80
    const val NAME = 80
    const val TEXT = 160
    const val VERSION = 40
    const val PAGE = 300
}

/** JavaScript's `\s`: Unicode spaces as well as ASCII ones (the widget collapses the same characters). */
private val JS_SPACE = Regex("[\\t\\n\u000B\\f\\r \u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000\uFEFF]+")

/** Whitespace collapsed and cut to [max] characters (with an ellipsis), or null when nothing is left. */
internal fun cut(value: String?, max: Int): String? {
    if (value == null) return null
    val s = value.replace(JS_SPACE, " ").trim(' ')
    if (s.isEmpty()) return null
    if (s.length <= max) return s
    // Never half of a surrogate pair (an emoji): one character fewer instead.
    var end = max - 1
    if (s[end - 1].isHighSurrogate()) end -= 1
    return s.substring(0, end) + "…"
}

/** A host's selection made ready to send: text fields cut to Ghuri AI's limits; everything else as given. */
internal fun cleanSelection(sel: PageSelection): PageSelection? {
    val label = cut(sel.label, SelectionText.LABEL) ?: return null
    val page = sel.page?.split('?', '#')?.first()?.takeIf { it.startsWith("/") && it.length <= SelectionText.PAGE }
    return sel.copy(
        label = label,
        name = cut(sel.name, SelectionText.NAME),
        text = cut(sel.text, SelectionText.TEXT),
        version = cut(sel.version, SelectionText.VERSION),
        page = page,
    )
}

@Serializable
private data class ConversationData(
    val messages: List<JsonElement> = emptyList(),
    /** The switches that held calls back, each as the data of its `data-model-switch` part (a newer Ghuri AI). */
    val modelSwitches: JsonElement? = null,
    val pendingApprovals: List<PendingApproval> = emptyList(),
    val toolTitles: Map<String, JsonElement> = emptyMap(),
    val attachments: Boolean? = null,
    val selections: Boolean? = null,
    val allowances: List<Allowance>? = null,
    val allowedCalls: List<CallPreview> = emptyList(),
    val decidedCalls: List<CallPreview> = emptyList(),
    val limitReached: String? = null,
    val title: String? = null,
    val continuedFrom: String? = null,
    val continuedIn: String? = null,
    val handover: String? = null,
    // Since December 2026; an older Ghuri AI sends neither. Read by hand, so an unexpected shape never fails a load.
    val turnInProgress: JsonElement? = null,
    val lastTurn: JsonElement? = null,
) {
    /** A turn still runs there: a change it started reads as "started", which is not "result lost" yet. */
    val running: Boolean get() = (turnInProgress as? JsonPrimitive)?.booleanOrNull == true

    /** How the latest turn ended; null from a Ghuri AI that cannot say (or a conversation without a turn). */
    val last: LastTurn?
        get() = (lastTurn as? JsonObject)?.let { LastTurn((it["turnId"] as? JsonPrimitive)?.longOrNull, it["status"].str()) }
}

/** `running`, `ok`, `paused` or `error`. */
private class LastTurn(val turnId: Long?, val status: String?)

/** What a quiet reload did: shown, left alone because a turn still runs there, or not read. */
private enum class Reloaded { Shown, Running, Failed }

@Serializable
private data class CallPreview(val toolCallId: String, val preview: ChangePreview? = null)

/** A turn's network part, which [GhuriChat.stop] cancels (the widget's AbortController). */
private class Controller {
    var aborted = false
        private set

    /** Given up by the chat itself (too long, or dead after the app came back): read as a lost connection. */
    var dropped = false
        private set
    private var job: Job? = null

    fun abort() {
        aborted = true
        job?.cancel()
    }

    fun drop() {
        if (aborted) return
        dropped = true
        job?.cancel()
    }

    suspend fun <T> run(block: suspend () -> T): T = coroutineScope {
        val d = async { block() }
        job = d
        if (aborted) d.cancel()
        d.await()
    }
}

private val UNFINISHED = setOf(ToolState.Input, ToolState.Running, ToolState.AwaitingApproval)

private enum class Outcome { Answered, NotSent }

/** The reply being read: its turn and how many bytes arrived so far (keep-alive comments count: the line is alive). */
private class LiveReply(val controller: Controller) {
    var turnId: Long? = null
    var bytes = 0L
}

/** A notice and where it was, to show it again when its conversation is read again. */
private class SeenNotice(
    val notice: MNotice,
    val conversationId: String?,
    /** The step beside it (toolCallId), and whether the notice is above that step or below it; null: no step yet. */
    val step: String?,
    val above: Boolean,
    /** The user's message it answered: which one, and its words. */
    val question: Int,
    val questionText: String,
)

private class FileEntry(val source: PhotoSource) {
    var job: Job? = null
}

/**
 * One chat with Ghuri AI. Screens read [state]; every action is safe to call twice.
 *
 * ```
 * val chat = GhuriChat(GhuriChatConfig(apiUrl = "https://ai.ghuri.org", locale = "bn"), sessions, photos)
 * chat.state.collect { draw(it) }
 * chat.send("Katan er stock 20 kore dao")
 * ```
 */
// Every public suspend function is @Throws(Exception::class): from Swift, a failure (a cancelled call, the product's
// backend failing in end(), a list that could not load) then arrives as an Error instead of ending the app.
public class GhuriChat internal constructor(
    config: GhuriChatConfig,
    private val sessions: SessionProvider,
    private val photos: PhotoUploader?,
    engine: HttpClientEngine?,
    private val now: () -> Long,
    private val preparer: ImagePreparer?,
    dispatcher: CoroutineDispatcher,
    private val autoReloadDelays: List<Long>,
    private val replyLimitMs: Long = Timeouts.REPLY_MS,
    private val foregroundSilenceMs: Long = Timeouts.FOREGROUND_SILENCE_MS,
    private val endedGraceMs: Long = Timeouts.ENDED_GRACE_MS,
) {
    /** A chat; [photos] is optional: no uploader, no photo button. */
    public constructor(config: GhuriChatConfig, sessions: SessionProvider, photos: PhotoUploader? = null) :
        this(config, sessions, photos, null, ::nowMs, null, Dispatchers.Default, AUTO_RELOAD_DELAYS_MS)

    private val opts = config.copy(apiUrl = checkedApiUrl(config.apiUrl))

    /** The chat's words for [GhuriChatConfig.locale], with the product's words and overrides. */
    public val labels: Labels = labelsFor(config.locale, config.words, config.labels)

    // Everything that touches the state runs here, one piece at a time, as the widget runs on one JavaScript thread.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val lane = dispatcher.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + lane)

    private val http: HttpClient = (engine?.let { HttpClient(it) { setup() } } ?: HttpClient(defaultEngine()) { setup() })

    private fun io.ktor.client.HttpClientConfig<*>.setup() {
        expectSuccess = false
        // Ghuri AI's API never redirects, and a redirect must not carry the session token anywhere: a 3xx is an error
        // like any other status. (The OkHttp and Darwin engines leave redirects to this setting.)
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = Timeouts.CONNECT_MS
            socketTimeoutMillis = Timeouts.IDLE_READ_MS
            requestTimeoutMillis = Timeouts.JSON_MS
        }
        // No logging plugin: nothing the user writes, no tool data and no token is ever logged.
    }

    // Photos are never offered before Ghuri AI says the app takes them (loadCapabilities).
    private var st = MState(canAttach = false)
    private val _state = MutableStateFlow(st.freeze())
    private val _events = MutableSharedFlow<ChatEvent>(extraBufferCapacity = 64)

    /** The one thing screens read. */
    public val state: StateFlow<ChatState> = _state.asStateFlow()

    /** Tool results, waiting changes and turn ends (for app refreshes). */
    public val events: Flow<ChatEvent> = _events.asSharedFlow()

    private var session: SessionInfo? = null
    private var starting: Deferred<SessionInfo>? = null
    private var controller: Controller? = null

    /** Every tool step of the open conversation, by tool call id (an approval's reply finishes earlier steps). */
    private var tools = LinkedHashMap<String, MTool>()

    /** Tool name → title, learnt from the stream (saved messages do not carry titles). */
    private val titles = mutableMapOf<String, String>()

    /** Calls Ghuri AI held back for a stronger model (toolCallId), and the notices shown: only the stream has them. */
    private val heldCalls = mutableSetOf<String>()
    private val noticesSeen = mutableListOf<SeenNotice>()
    private var retryAction: (suspend () -> Unit)? = null

    /**
     * Bumped whenever the open conversation is replaced (new, opened, ended). A turn or a load that started under an
     * older generation stops touching the state.
     */
    private var generation = 0
    private var seq = 0
    private var files = mutableMapOf<String, FileEntry>()
    private var policy: AttachmentPolicy? = null
    private var loadingPolicy: Deferred<Unit>? = null

    /** The app's selections policy for new conversations, loaded with the photo policy. */
    private var selectionPolicy: SelectionPolicy? = null

    /** The selections of the message being sent, put back in the composer if Ghuri AI refuses them. */
    private var sending: List<ComposerSelection> = emptyList()

    /** Set once the app asked; a new conversation then asks again, an ended chat does not. */
    private var capabilitiesWanted = false
    private var autoReload: Job? = null
    private var backgroundAt: Long? = null

    /** The reply being read right now, if any. */
    private var live: LiveReply? = null
    private var liveCheck: Job? = null
    private val grace = BackgroundGrace()

    // --- state and events ----------------------------------------------------------------------------------------

    /**
     * For Swift without SKIE: [block] gets every state (the current one first), on the main thread on iOS. Close the
     * result to stop; closing the chat stops every watch too.
     */
    public fun watch(block: (ChatState) -> Unit): Closeable =
        WatchHandle(scope.launch(watchDispatcher()) { state.collect { block(it) } })

    /** For Swift without SKIE: [block] gets every event. Close the result (or the chat) to stop. */
    public fun watchEvents(block: (ChatEvent) -> Unit): Closeable =
        WatchHandle(scope.launch(watchDispatcher()) { _events.collect { block(it) } })

    private fun changed(patch: MState.() -> Unit = {}) {
        st.patch()
        _state.value = st.freeze()
    }

    private fun emit(event: ChatEvent) {
        _events.tryEmit(event)
    }

    private fun id(prefix: String): String {
        seq += 1
        return "$prefix$seq"
    }

    private suspend fun <T> confined(block: suspend () -> T): T = withContext(lane) { block() }

    // --- sessions ------------------------------------------------------------------------------------------------

    private suspend fun ensureSession(): SessionInfo {
        session?.let { if (sessionUsable(it, now())) return it }
        session = null
        val pending = starting ?: scope.async {
            try {
                sessions.start().also { session = it }
            } finally {
                starting = null
            }
        }.also { starting = it }
        return pending.await()
    }

    private sealed class Sent<out T> {
        class Done<T>(val value: T) : Sent<T>()
        class Unauthorized(val error: HttpError) : Sent<Nothing>()
    }

    /**
     * A request to Ghuri AI with the session token. A `401` is handled once: an expired user token is refreshed through
     * the product (or, if the product's session is gone, a new session started), an expired session is replaced; then
     * the request is sent again. [handle] reads the answer while it is open (a stream is read there).
     */
    private suspend fun <T> request(
        path: String,
        method: HttpMethod = HttpMethod.Get,
        body: String? = null,
        stream: Boolean = false,
        retried: Boolean = false,
        handle: suspend (HttpResponse) -> T,
    ): T {
        val session = ensureSession()
        val sent: Sent<T> = http.prepareRequest {
            url("${opts.apiUrl}$path")
            this.method = method
            header(HttpHeaders.Authorization, "Bearer ${session.sessionToken}")
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body)
            }
            if (stream) {
                // JSON as a fallback: servers that negotiate content types strictly still answer, and still stream.
                header(HttpHeaders.Accept, "text/event-stream, application/json;q=0.9")
                timeout { requestTimeoutMillis = HTTP_INFINITE }
            }
        }.execute { res ->
            if (res.status.value != 401 || retried) {
                // The request that followed a 401 got its answer: the "Reconnecting…" note goes.
                if (retried && st.problem?.code == ProblemCode.Reconnecting) changed { problem = null }
                Sent.Done(handle(res))
            } else {
                Sent.Unauthorized(httpError(res))
            }
        }
        if (sent is Sent.Done) return sent.value
        val err = (sent as Sent.Unauthorized).error
        changed { problem = Problem(ProblemCode.Reconnecting) }
        if (err.code == "user_token_expired") {
            try {
                sessions.refreshUserToken(session.sessionId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                this.session = null // the product's session is gone: start a new one
            }
        } else {
            this.session = null
        }
        return request(path, method, body, stream, retried = true, handle)
    }

    private suspend fun httpError(res: HttpResponse): HttpError {
        val body = try {
            json.parseToJsonElement(res.bodyAsText())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        val obj = body as? JsonObject
        val retry = res.headers["retry-after"]?.trim()?.toDoubleOrNull()
        return HttpError(
            status = res.status.value,
            code = obj?.get("code").str() ?: "",
            detail = obj?.get("detail").str() ?: "",
            retryAfter = if (retry != null && retry.isFinite() && retry > 0) kotlin.math.ceil(retry).toInt() else null,
            fields = obj ?: JsonObject(emptyMap()),
        )
    }

    private suspend fun jsonRequest(path: String, method: HttpMethod = HttpMethod.Get, body: String? = null): JsonElement =
        request(path, method, body) { res ->
            if (!res.status.isSuccess()) throw httpError(res)
            json.parseToJsonElement(res.bodyAsText())
        }

    // --- actions -------------------------------------------------------------------------------------------------

    /**
     * Send a message with the photos that finished uploading. Waiting changes, if any, are cancelled by it (Ghuri AI
     * closes them). Nothing is sent while a photo is still being prepared or uploaded.
     */
    @Throws(Exception::class)
    public suspend fun send(text: String): Unit = confined {
        val message = text.trim()
        val ready = st.uploads.filter { it.status == UploadStatus.Ready && it.attachment != null }
        if ((message.isEmpty() && ready.isEmpty()) || busy() || uploading() || retryable()) return@confined
        // Ghuri AI would refuse it (409): say so without sending, and keep the draft and the waiting changes.
        if (st.full) {
            changed { problem = Problem(ProblemCode.ConversationFull) }
            return@confined
        }
        // Selections go only with words (pointing at something is not a request), and only where they are taken.
        val selections = st.selections
        if (selections.isNotEmpty() && (message.isEmpty() || !st.canSelect)) return@confined
        for (a in st.pendingApprovals) tools[a.toolCallId]?.state = ToolState.Denied
        val attachments = ready.map { it.attachment!! }
        val sent = selections.map { it.selection }
        val parts = mutableListOf<MPart>()
        if (sent.isNotEmpty()) parts.add(MSelections(id("p"), sent))
        if (attachments.isNotEmpty()) parts.add(MAttachments(id("p"), attachments))
        if (message.isNotEmpty()) parts.add(MText(id("t"), message))
        st.messages.add(MMessage(id("u"), Role.User, parts))
        files = mutableMapOf()
        sending = selections
        changed {
            pendingApprovals = emptyList()
            problem = null
            uploads = mutableListOf()
            this.selections = emptyList()
        }
        if (selections.isNotEmpty()) emit(ChatEvent.SelectionSent(selections.map { it.id }))
        val conversationId = st.conversationId
        turn(
            "/v1/chat",
            buildJsonObject {
                put("message", message)
                if (conversationId != null) put("conversationId", conversationId)
                if (attachments.isNotEmpty()) put("attachments", json.encodeToJsonElement(attachments))
                if (sent.isNotEmpty()) put("selections", json.encodeToJsonElement(sent))
                // A new conversation takes photos only if the client that starts it can upload (Ghuri AI pins it).
                if (conversationId == null && photos != null) put("capabilities", buildJsonObject { put("attachments", true) })
            },
        )
    }

    // --- selections ----------------------------------------------------------------------------------------------

    /** Whether a new conversation takes selections: this host offers them and the app's profile takes them. */
    private fun newConversationTakesSelections(): Boolean = opts.selections && selectionPolicy?.enabled == true

    /**
     * Add something the user pointed at on the host's page to the message being written (a chip above the box).
     * Returns its id, or null when this host or app does not take selections (or it has no label). When the limit (3,
     * or the app's) is reached, the oldest is replaced ([ChatEvent.SelectionRemoved]).
     */
    @Throws(Exception::class)
    public suspend fun addSelection(selection: PageSelection): String? = confined {
        if (!opts.selections || selectionPolicy?.enabled == false) return@confined null
        val clean = cleanSelection(selection) ?: return@confined null
        if (selectionPolicy == null) scope.launch { loadCapabilities() }
        val max = selectionLimit()
        val list = st.selections.toMutableList()
        while (list.size >= max) {
            val oldest = list.removeAt(0)
            emit(ChatEvent.SelectionRemoved(oldest.id))
        }
        val id = id("s")
        list.add(ComposerSelection(id, clean))
        changed { selections = list }
        id
    }

    /** Most selections one message may carry here (the app's limit, at most Ghuri AI's 3). */
    public fun selectionLimit(): Int = maxOf(1, minOf(SELECTION_MAX, selectionPolicy?.maxCount ?: SELECTION_MAX))

    /** Take a selection out of the message being written. */
    @Throws(Exception::class)
    public suspend fun removeSelection(id: String): Unit = confined {
        val list = st.selections.filter { it.id != id }
        if (list.size == st.selections.size) return@confined
        changed { selections = list }
        emit(ChatEvent.SelectionRemoved(id))
    }

    /** Take every selection out of the message being written. */
    @Throws(Exception::class)
    public suspend fun clearSelections(): Unit = confined { dropSelections() }

    private fun dropSelections() {
        val ids = st.selections.map { it.id }
        if (ids.isEmpty()) return
        changed { selections = emptyList() }
        for (id in ids) emit(ChatEvent.SelectionRemoved(id))
    }

    // --- photos --------------------------------------------------------------------------------------------------

    /** The limits photos are checked against: the product's own, within what the app's profile takes. */
    public fun attachmentLimits(): AttachmentLimits {
        val o = opts.attachments
        val mine = o.accept?.takeIf { it.isNotEmpty() } ?: AttachmentDefaults.accept
        val allowed = policy?.accept?.takeIf { it.isNotEmpty() }
        val vision = policy?.vision == true
        return AttachmentLimits(
            accept = if (allowed != null) mine.filter { it in allowed } else mine,
            maxCount = minOf(
                o.maxCount ?: AttachmentDefaults.MAX_COUNT,
                policy?.maxCount ?: AttachmentDefaults.MAX_COUNT,
                AttachmentDefaults.MAX_COUNT,
            ),
            maxBytes = o.maxBytes ?: AttachmentDefaults.MAX_BYTES,
            maxEdge = o.maxEdge ?: (if (vision) VisionDefaults.MAX_EDGE else AttachmentDefaults.MAX_EDGE),
            targetBytes = if ((o.targetBytes ?: 0) > 0 || vision) o.targetBytes ?: VisionDefaults.TARGET_BYTES else null,
        )
    }

    /** A photo that failed to upload and can be retried: sending would silently leave it out. */
    private fun retryable(): Boolean = st.uploads.any { it.status == UploadStatus.Failed && it.error == UploadError.Upload }

    /** Whether a new conversation offers photos: this chat can upload and the app's profile takes them. */
    private fun newConversationTakesPhotos(): Boolean = photos != null && policy?.enabled == true

    /**
     * Ask Ghuri AI what the app takes (photos) and whether its assistant is paused (once; again after a refusal, a new
     * conversation or [appForeground]). Until it answers, no photo button. Starts the session.
     *
     * The widget asks only when it can upload or point at its page; the paused flag matters to every app, so this
     * always asks. With [GhuriChatConfig.selections], the answer also says whether selections are taken.
     */
    @Throws(Exception::class)
    public suspend fun loadCapabilities(): Unit = confined {
        capabilitiesWanted = true
        if (policy != null) return@confined
        val pending = loadingPolicy ?: scope.async { fetchCapabilities() }.also { loadingPolicy = it }
        pending.await()
    }

    private suspend fun fetchCapabilities() {
        try {
            val data = jsonRequest("/v1/capabilities") as? JsonObject
            val paused = (data?.get("paused") as? JsonPrimitive)?.booleanOrNull == true
            if (paused != st.paused) changed { this.paused = paused }
            val sel = data?.get("selections") as? JsonObject ?: JsonObject(emptyMap())
            selectionPolicy = SelectionPolicy(
                enabled = (sel["enabled"] as? JsonPrimitive)?.booleanOrNull == true,
                maxCount = (sel["maxCount"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull,
            )
            val a = data?.get("attachments") as? JsonObject ?: JsonObject(emptyMap())
            policy = AttachmentPolicy(
                enabled = (a["enabled"] as? JsonPrimitive)?.booleanOrNull == true,
                accept = (a["accept"] as? JsonArray)?.mapNotNull { it.str() },
                maxCount = (a["maxCount"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull,
                vision = (a["vision"] as? JsonPrimitive)?.booleanOrNull == true,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            // An older Ghuri AI without the endpoint: no photos. Anything else: ask again next time.
            if (err is HttpError && err.status == 404) {
                policy = AttachmentPolicy(enabled = false)
                selectionPolicy = SelectionPolicy(enabled = false)
            }
        } finally {
            loadingPolicy = null
        }
        if (st.conversationId == null) {
            changed {
                canAttach = newConversationTakesPhotos()
                canSelect = newConversationTakesSelections()
            }
        }
        // An app that takes none: selections added before Ghuri AI answered cannot be sent anywhere.
        if (selectionPolicy?.enabled == false && st.selections.isNotEmpty()) dropSelections()
    }

    private fun uploading(): Boolean = st.uploads.any { it.status == UploadStatus.Preparing || it.status == UploadStatus.Uploading }

    private fun upload(id: String): MUpload? = st.uploads.find { it.id == id }

    private fun refuse(u: MUpload, reason: UploadError, message: String? = null) {
        u.status = UploadStatus.Failed
        u.error = reason
        if (message != null) u.message = message
        emit(ChatEvent.AttachmentErrorEvent(u.name, u.contentType, reason, message))
    }

    /**
     * Add a photo to the message being written: it is checked, scaled (location data dropped) and uploaded to the
     * product. A refused one stays as a failed chip the user can remove. Returns its upload id, or null where photos
     * are not offered.
     */
    @Throws(Exception::class)
    public suspend fun addPhoto(photo: PhotoSource): String? = addPhotos(listOf(photo)).firstOrNull()

    /** [addPhoto] for several photos at once (the widget's `addFiles`); returns their upload ids. */
    @Throws(Exception::class)
    public suspend fun addPhotos(photos: List<PhotoSource>): List<String> = confined {
        if (!st.canAttach || this.photos == null) return@confined emptyList()
        val limits = attachmentLimits()
        val ids = mutableListOf<String>()
        for (file in photos) {
            val u = MUpload(
                id = id("f"),
                name = file.name.ifEmpty { "photo" },
                contentType = file.contentType,
                size = file.bytes.size.toLong(),
                status = UploadStatus.Preparing,
                progress = 0.0,
            )
            ids.add(u.id)
            st.uploads.add(u)
            val kept = st.uploads.count { it.status != UploadStatus.Failed || it.error == UploadError.Upload }
            if (file.contentType !in limits.accept) {
                refuse(u, UploadError.Type)
            } else if (kept > limits.maxCount) {
                refuse(u, UploadError.Count)
            } else {
                files[u.id] = FileEntry(file)
                startUpload(u.id)
            }
        }
        changed()
        ids
    }

    /** Take a photo off the message being written (stops its upload). */
    @Throws(Exception::class)
    public suspend fun removeUpload(id: String): Unit = confined {
        val u = upload(id) ?: return@confined
        u.attachment?.let { discard(it) }
        files[id]?.job?.cancel()
        files.remove(id)
        changed { uploads = uploads.filter { it.id != id }.toMutableList() }
    }

    /** Upload a photo again after it failed to upload. */
    @Throws(Exception::class)
    public suspend fun retryUpload(id: String): Unit = confined {
        val u = upload(id)
        if (u?.status != UploadStatus.Failed || u.error != UploadError.Upload || id !in files) return@confined
        startUpload(id)
    }

    private fun startUpload(id: String) {
        val entry = files[id] ?: return
        val u = upload(id) ?: return
        val uploader = photos ?: return
        val generation = this.generation
        entry.job?.cancel()
        u.status = UploadStatus.Preparing
        u.progress = 0.0
        u.error = null
        u.message = null
        changed()
        val (_, _, maxBytes, maxEdge, targetBytes) = attachmentLimits()
        entry.job = scope.launch {
            val job = currentCoroutineContext()[Job]
            fun live() = generation == this@GhuriChat.generation && upload(id) === u && files[id]?.job === job
            try {
                val prepared = try {
                    (preparer ?: platformImagePreparer()).prepare(entry.source.bytes, u.contentType, maxEdge, targetBytes)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    PreparedImage(entry.source.bytes, u.contentType)
                }
                if (!live()) return@launch
                if (prepared.bytes.size > maxBytes) {
                    refuse(u, UploadError.Size)
                    changed()
                    return@launch
                }
                // A picture re-encoded in another type (a PNG screenshot made JPEG) gets a name that says so.
                u.status = UploadStatus.Uploading
                u.size = prepared.bytes.size.toLong()
                u.name = nameFor(u.name, prepared.contentType)
                u.contentType = prepared.contentType
                changed()
                val attachment = uploader.upload(
                    prepared.bytes,
                    UploadInfo(u.name, prepared.contentType, prepared.bytes.size.toLong(), prepared.width, prepared.height),
                ) { fraction ->
                    scope.launch {
                        if (!live() || u.status != UploadStatus.Uploading) return@launch
                        u.progress = if (fraction.isNaN()) 0.0 else fraction.coerceIn(0.0, 1.0)
                        changed()
                    }
                }
                if (!live()) {
                    // Removed (or the conversation changed) while it uploaded: the product has it, but it will not be sent.
                    if (attachment.ref.isNotEmpty()) discard(attachment)
                    return@launch
                }
                if (attachment.ref.isEmpty()) throw IllegalStateException("The upload gave no reference.")
                u.status = UploadStatus.Ready
                u.progress = 1.0
                u.attachment = attachment.copy(
                    name = attachment.name.ifEmpty { u.name },
                    contentType = attachment.contentType.ifEmpty { prepared.contentType },
                    width = attachment.width ?: prepared.width,
                    height = attachment.height ?: prepared.height,
                )
                changed()
            } catch (e: CancellationException) {
                throw e
            } catch (err: Throwable) {
                if (!live()) return@launch
                refuse(u, UploadError.Upload, err.message?.ifEmpty { null })
                changed()
            }
        }
    }

    /** Tell the product an uploaded photo will not be sent (it may delete it). Never throws. */
    private fun discard(attachment: Attachment) {
        val uploader = photos ?: return
        scope.launch {
            try {
                uploader.discard(attachment)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // the product's callback failed: nothing to do
            }
        }
    }

    private fun dropPhotos() {
        // A draft the user moved away from: its uploaded photos will not be sent.
        for (u in st.uploads) u.attachment?.let { discard(it) }
        for (entry in files.values) entry.job?.cancel()
        files = mutableMapOf()
    }

    /** Confirm or cancel the waiting changes: one decision for each, sent together. */
    @Throws(Exception::class)
    public suspend fun decide(decisions: List<Decision>): Unit = confined {
        val id = st.conversationId
        if (id == null || busy() || st.pendingApprovals.isEmpty()) return@confined
        val pending = st.pendingApprovals
        val byId = decisions.associateBy { it.approvalId }
        for (a in pending) {
            val part = tools[a.toolCallId]
            val d = byId[a.approvalId]
            if (part != null && a.started == true) {
                // It ran before and its result was lost: deciding it only closes it, it never runs again.
                part.state = ToolState.Error
                part.errorText = STARTED_TEXT
                continue
            }
            if (part != null) part.state = if (d?.approved == true) ToolState.Running else ToolState.Denied
            if (part != null && d?.approved == true && d.allowForConversation == true) part.granted = true
        }
        changed {
            pendingApprovals = emptyList()
            problem = null
        }
        val outcome = turn(
            "/v1/conversations/${id.encodeURLPathPart()}/approvals",
            buildJsonObject { put("decisions", json.encodeToJsonElement(decisions)) },
            decided = decisions.map { it.approvalId },
        )
        if (outcome != Outcome.NotSent) return@confined
        // The decisions never reached Ghuri AI (or it refused them): the changes are still waiting, as they were.
        for (a in pending) {
            tools[a.toolCallId]?.let {
                it.state = ToolState.AwaitingApproval
                it.granted = null
                it.errorText = null
            }
        }
        retryAction = { decide(decisions) }
        changed {
            pendingApprovals = pending
            status = ChatStatus.AwaitingApproval
        }
    }

    /**
     * Take back "Allow for this conversation" for a tool: its next call asks again. Returns whether Ghuri AI took it
     * back (false: nothing was in force, or the request failed; the problem then says why).
     */
    @Throws(Exception::class)
    public suspend fun revokeAllowance(toolName: String): Boolean = confined {
        val id = st.conversationId ?: return@confined false
        try {
            val data = jsonRequest(
                "/v1/conversations/${id.encodeURLPathPart()}/allowances/${toolName.encodeURLPathPart()}",
                HttpMethod.Delete,
            ) as? JsonObject
            val list = (data?.get("allowances") as? JsonArray)?.let { json.decodeFromJsonElement<List<Allowance>>(it) }
            changed { allowances = list ?: emptyList() }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            // 404: it had already ended (expired, or taken back elsewhere); either way nothing is allowed for it now.
            val problem = problemFor(err)
            changed {
                allowances = allowances.filter { it.toolName != toolName }
                if (!(err is HttpError && err.status == 404)) this.problem = problem
            }
            false
        }
    }

    /**
     * Confirm every waiting change. [allowForConversation]: also "Allow for this conversation" (only from a tap on a
     * card that offers it).
     */
    @Throws(Exception::class)
    public suspend fun approveAll(allowForConversation: Boolean = false): Unit = confined {
        decide(
            st.pendingApprovals.map {
                Decision(it.approvalId, approved = true, allowForConversation = if (allowForConversation) true else null)
            },
        )
    }

    /** Cancel every waiting change. */
    @Throws(Exception::class)
    public suspend fun rejectAll(reason: String? = null): Unit = confined {
        decide(st.pendingApprovals.map { Decision(it.approvalId, approved = false, reason = reason?.ifEmpty { null }) })
    }

    /** Stop the reply being written (Ghuri AI stops the turn; what finished is kept). */
    @Throws(Exception::class)
    public suspend fun stop(): Unit = confined { controller?.abort() }

    /** Run the action that failed again (Try again). */
    @Throws(Exception::class)
    public suspend fun retry(): Unit = confined {
        val action = retryAction
        if (action == null || busy()) return@confined
        retryAction = null
        changed { problem = null }
        action()
    }

    @Throws(Exception::class)
    public suspend fun dismissProblem(): Unit = confined { changed { problem = null } }

    /** "Try again" on a paused assistant: let the user send once more. If it is still paused, Ghuri AI refuses again. */
    @Throws(Exception::class)
    public suspend fun resumeAfterPause(): Unit = confined {
        changed {
            problem = null
            paused = false
        }
    }

    /**
     * Continue the open, full conversation in a new one: Ghuri AI writes a hand-over (a few seconds; `continuing`) and
     * the new conversation opens with it. Not while a change is waiting, and a conversation already continued just
     * opens where it went on.
     */
    @Throws(Exception::class)
    public suspend fun continueConversation(): Unit = confined {
        val id = st.conversationId
        if (id == null || st.continuing || busy()) return@confined
        st.continuedIn?.let { return@confined openConversation(it) }
        if (!st.full || st.pendingApprovals.isNotEmpty()) return@confined
        val generation = this.generation
        retryAction = null
        changed {
            continuing = true
            problem = null
        }
        val next: String
        try {
            val data = jsonRequest(
                "/v1/conversations/${id.encodeURLPathPart()}/continue",
                HttpMethod.Post,
                // As for a new conversation on /v1/chat: photos only if this client can upload them.
                (if (photos != null) buildJsonObject { put("capabilities", buildJsonObject { put("attachments", true) }) } else JsonObject(emptyMap())).toString(),
            )
            next = (data as JsonObject)["conversationId"].str() ?: throw IllegalStateException("No conversationId")
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            if (generation != this.generation) return@confined
            retryAction = { continueConversation() }
            changed {
                continuing = false
                problem = problemFor(err)
            }
            return@confined
        }
        if (generation != this.generation) return@confined
        openConversation(next)
    }

    /** Start a new conversation (the next message creates it). */
    @Throws(Exception::class)
    public suspend fun newConversation(): Unit = confined {
        reset()
        // Ask again only when the app already asked (the chat is shown): a hidden chat starts no session.
        if (capabilitiesWanted) scope.launch { loadCapabilities() }
    }

    /** Forget the open conversation (new conversation, end). */
    private fun reset(keepSelections: Boolean = true) {
        generation += 1
        controller?.abort()
        autoReload?.cancel()
        dropPhotos()
        tools = LinkedHashMap()
        retryAction = null
        // Selections are about the host's page, not the conversation: they stay for the new one (not after end()).
        val kept = if (keepSelections) st.selections else emptyList()
        st = MState(canAttach = newConversationTakesPhotos(), canSelect = newConversationTakesSelections())
        st.selections = kept
        changed()
    }

    /** The user's conversations in this product and tenant, newest first. Throws [GhuriChatException]. */
    @Throws(Exception::class)
    public suspend fun listConversations(limit: Int = 30, offset: Int = 0): ConversationList = confined {
        try {
            json.decodeFromJsonElement<ConversationList>(jsonRequest("/v1/conversations?limit=$limit&offset=$offset"))
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            throw GhuriChatException(problemFor(err), err)
        }
    }

    /** Open a saved conversation, including any change still waiting for a decision. */
    @Throws(Exception::class)
    public suspend fun openConversation(id: String): Unit = confined {
        generation += 1
        val generation = this.generation
        controller?.abort()
        autoReload?.cancel()
        changed {
            status = ChatStatus.Loading
            problem = null
        }
        try {
            var data = fetchConversation(id)
            // A turn still runs there (a reply this phone lost, or another device): a change it started would read as
            // "outcome unknown". Wait for it to end, as recover() does; shown as it is when the waits run out.
            for (wait in opts.recoverDelays) {
                if (!data.running || generation != this.generation) break
                delay(wait)
                if (generation != this.generation) break
                data = fetchConversation(id)
            }
            if (generation != this.generation) return@confined // replaced while it loaded
            showConversation(id, data)
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            if (generation != this.generation) return@confined
            retryAction = { openConversation(id) }
            changed {
                status = ChatStatus.Idle
                problem = problemFor(err)
            }
        }
    }

    private suspend fun fetchConversation(id: String): ConversationData =
        json.decodeFromJsonElement(jsonRequest("/v1/conversations/${id.encodeURLPathPart()}"))

    /**
     * Show a conversation as Ghuri AI has it, replacing what is on the screen. [keepComposer]: it is only read again
     * (after a lost reply), so photos being added to the next message stay.
     */
    private fun showConversation(id: String, data: ConversationData, keepComposer: Boolean = false) {
        // Saved messages carry no titles; the server keeps the ones this conversation's tools had.
        for ((name, title) in data.toolTitles) title.str()?.takeIf { it.isNotEmpty() }?.let { titles[name] = it }
        val pending = data.pendingApprovals
        for (a in pending) a.title?.takeIf { it.isNotEmpty() }?.let { titles[a.toolName] = it }
        val messages = messagesFromHistory(data.messages, pending, titles)
        tools = LinkedHashMap()
        for (m in messages) for (p in m.parts) if (p is MTool) tools[p.toolCallId] = p
        restoreNotices(id, messages, data.modelSwitches)
        keepPreviews(pending)
        // Steps that ran without a card, on an allowance: marked, with what they changed.
        for (c in data.allowedCalls) {
            val part = tools[c.toolCallId] ?: continue
            part.allowed = true
            c.preview?.let { part.preview = it }
        }
        // Changes the user decided: named as the confirm card named them.
        for (c in data.decidedCalls) {
            val part = tools[c.toolCallId]
            if (part != null && c.preview != null && part.preview == null) part.preview = c.preview
        }
        retryAction = null
        val uploads = if (keepComposer) st.uploads else mutableListOf()
        val paused = keepComposer && st.paused
        if (!keepComposer) dropPhotos()
        // Photos only where the conversation was started with them (Ghuri AI pins it) and this client can upload;
        // selections only where its pinned profile takes them and this host can point.
        val waiting = st.selections
        st = MState(
            canAttach = photos != null && data.attachments == true,
            canSelect = opts.selections && data.selections == true,
        ).apply {
            // Selections waiting in the composer stay (the conversation's pinned profile decides whether they can go).
            selections = waiting
            this.uploads = uploads
            this.paused = paused
            conversationId = id
            this.messages = messages
            pendingApprovals = pending
            allowances = data.allowances ?: emptyList()
            status = if (pending.isNotEmpty()) ChatStatus.AwaitingApproval else ChatStatus.Idle
            // A full conversation says so as it opens, so nobody types a message it cannot take.
            full = data.limitReached == "conversation"
            problem = if (data.limitReached == "conversation") Problem(ProblemCode.ConversationFull) else null
            continuedFrom = data.continuedFrom?.takeIf { it.isNotEmpty() }?.let { ContinuedFrom(it, data.title ?: "") }
            handover = data.handover?.takeIf { it.isNotEmpty() }
            continuedIn = data.continuedIn
        }
        changed()
    }

    /** Load the open conversation again (after a reply was cut off). */
    @Throws(Exception::class)
    public suspend fun reload(): Unit = confined { st.conversationId?.let { openConversation(it) } }

    /**
     * Reload the open conversation without showing "Loading…", and keep everything as it is when it fails (the
     * automatic reload after a cut-off, and [appForeground]). While a turn still runs on Ghuri AI nothing is shown
     * either: a change it started would read as "outcome unknown".
     */
    private suspend fun quietReload(): Reloaded {
        val id = st.conversationId ?: return Reloaded.Failed
        if (busy() || st.continuing || st.uploads.isNotEmpty()) return Reloaded.Failed
        val generation = this.generation
        val data = try {
            fetchConversation(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return Reloaded.Failed
        }
        if (generation != this.generation || st.conversationId != id || busy() || st.uploads.isNotEmpty()) return Reloaded.Failed
        if (data.running) return Reloaded.Running
        this.generation += 1
        showConversation(id, data)
        return Reloaded.Shown
    }

    /** After a cut-off: reload by itself until one works, so the user sees what finished. Never re-sends anything. */
    private fun scheduleAutoReload(delays: List<Long> = autoReloadDelays, cutOffOnly: Boolean = true) {
        autoReload?.cancel()
        val id = st.conversationId ?: return
        val generation = this.generation
        autoReload = scope.launch {
            for (wait in delays) {
                delay(wait)
                if (generation != this@GhuriChat.generation || st.conversationId != id) return@launch
                if (cutOffOnly && st.problem?.code != ProblemCode.CutOff) return@launch
                if (quietReload() == Reloaded.Shown) return@launch
            }
        }
    }

    /**
     * The app came back to the screen. If a reply was cut off, or the app was away more than a minute, the open
     * conversation is reloaded (waiting confirm cards, finished steps, a new `continuedIn`); what the app takes
     * (photos, paused) is asked again. A reply still being read is checked (checkLiveReply()): its connection may have
     * died while the app was away, however short the trip.
     */
    @Throws(Exception::class)
    public suspend fun appForeground(): Unit = confined {
        val away = backgroundAt?.let { now() - it }
        backgroundAt = null
        grace.end()
        if (capabilitiesWanted && loadingPolicy == null) {
            policy = null
            scope.launch { loadCapabilities() }
        }
        live?.let { checkLiveReply(it) }
        if (st.problem?.code == ProblemCode.CutOff || (away != null && away > AWAY_RELOAD_MS)) {
            // A turn still runs there: read again until it ended, then show it.
            if (quietReload() == Reloaded.Running) scheduleAutoReload(opts.recoverDelays, cutOffOnly = false)
        }
    }

    /**
     * Back on screen while a reply is read. A phone that slept or switched networks may have lost the connection
     * without being told, and the chat would show "Working…" until the idle timeout (45 s). So: if Ghuri AI says the
     * reply's turn already ended, the stream gets a moment to deliver its end and is then given up; otherwise, a stream
     * that sends nothing (not even a keep-alive) for [foregroundSilenceMs] is given up. Given up means read as a lost
     * connection: the conversation is read and shown as Ghuri AI has it (recover()). Nothing is sent again.
     */
    private fun checkLiveReply(reply: LiveReply) {
        liveCheck?.cancel()
        val bytesAtReturn = reply.bytes
        liveCheck = scope.launch {
            fun reading() = live === reply && !reply.controller.aborted && !reply.controller.dropped
            val id = st.conversationId
            val turnId = reply.turnId
            if (id != null && turnId != null) {
                val data = try {
                    fetchConversation(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
                val last = data?.last
                if (data != null && !data.running && last != null && last.turnId == turnId) {
                    delay(endedGraceMs)
                    if (reading()) reply.controller.drop()
                    return@launch
                }
            }
            // Not a byte since the app came back, not even a keep-alive: the connection is gone.
            delay(foregroundSilenceMs)
            if (reading() && reply.bytes == bytesAtReturn) reply.controller.drop()
        }
    }

    /**
     * The app left the screen. On iOS a reply being written gets the system's background time (about 30 s) to finish;
     * on Android the process keeps running. Nothing else runs in the background.
     */
    @Throws(Exception::class)
    public suspend fun appBackground(): Unit = confined {
        backgroundAt = now()
        if (st.status == ChatStatus.Sending || st.status == ChatStatus.Streaming) grace.begin()
    }

    /** End the session through the product (logout, switching garage or store) and forget everything. */
    @Throws(Exception::class)
    public suspend fun end(): Unit = confined {
        controller?.abort()
        val session = this.session
        this.session = null
        // Ending never starts anything: no capabilities request, so no new session for a chat that is going away.
        capabilitiesWanted = false
        heldCalls.clear()
        noticesSeen.clear()
        reset(keepSelections = false)
        grace.end()
        if (session != null) sessions.end(session.sessionId)
    }

    /** Release the HTTP client and stop everything (the chat cannot be used afterwards). */
    public fun close() {
        controller?.abort()
        grace.end()
        scope.cancel()
        http.close()
    }

    private fun busy(): Boolean =
        st.status == ChatStatus.Sending || st.status == ChatStatus.Streaming || st.status == ChatStatus.Loading

    // --- a turn --------------------------------------------------------------------------------------------------

    /**
     * Post a message or decisions and read the streamed reply into a new assistant message. Returns `NotSent` when the
     * request failed or was refused before a reply started (nothing happened on the server), else `Answered`.
     */
    private suspend fun turn(path: String, body: JsonObject, decided: List<String>? = null): Outcome {
        val generation = this.generation
        fun current() = generation == this.generation
        val assistant = MMessage(id("a"), Role.Assistant)
        st.messages.add(assistant)
        changed { status = ChatStatus.Sending }
        val controller = Controller()
        this.controller = controller
        val reply = LiveReply(controller)
        live = reply
        // However the reply goes on (keep-alives with no end), it is read for [replyLimitMs] at most.
        val cap = scope.launch {
            delay(replyLimitMs)
            controller.drop()
        }
        var started = false
        var failure: Throwable? = null
        var finished = false
        var turnResult: TurnResult? = null
        var cut = false
        var turnId: Long? = null
        val texts = mutableMapOf<String, MText>()
        try {
            controller.run {
                request(path, HttpMethod.Post, body.toString(), stream = true) { res ->
                    if (!res.status.isSuccess()) throw httpError(res)
                    started = true
                    turnId = res.headers["x-turn-id"]?.trim()?.toLongOrNull()?.takeIf { it != 0L }
                    reply.turnId = turnId
                    if (!current()) return@request
                    changed { status = ChatStatus.Streaming }
                    try {
                        val channel = res.bodyAsChannel()
                        val parser = SseParser()
                        val decoder = Utf8Decoder()
                        val buf = ByteArray(8192)
                        fun take(chunks: List<StreamChunk>): Boolean {
                            for (chunk in chunks) {
                                if (!current()) return false
                                when (chunk.type) {
                                    "finish" -> finished = true
                                    "data-turn" -> turnResult = json.decodeFromJsonElement<TurnResult>(chunk["data"]!!)
                                }
                                apply(chunk, assistant, texts)
                                changed()
                            }
                            return true
                        }
                        var going = true
                        while (going) {
                            val n = channel.readAvailable(buf, 0, buf.size)
                            if (n == -1) break
                            reply.bytes += n
                            going = take(parser.push(decoder.decode(buf, n)))
                        }
                        if (going) going = take(parser.push(decoder.end()))
                        if (going) take(parser.end())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        cut = true
                    }
                }
            }
        } catch (e: CancellationException) {
            // Stopped (stop(), a new conversation), or given up by the chat (drop()): anything else cancelling this
            // coroutine goes on up.
            if (!(controller.aborted || controller.dropped) || !currentCoroutineContext().isActive) throw e
            // Given up before any answer: like a request that failed on the network.
            if (controller.dropped && !started) failure = ReplyGivenUp()
        } catch (e: Throwable) {
            failure = e
        }
        cap.cancel()
        if (live === reply) {
            live = null
            liveCheck?.cancel()
        }
        if (this.controller === controller) this.controller = null
        // The selections of this message, if it was one: put back in the composer when nothing was sent.
        val unsent = if (path == "/v1/chat" && !started) sending else emptyList()
        sending = emptyList()

        if (!started) {
            if (!current()) return Outcome.Answered // replaced meanwhile: leave the new conversation alone
            drop(assistant)
            if (failure == null) {
                // Stopped before the reply started.
                changed { status = ChatStatus.Idle }
                return Outcome.NotSent
            }
            // Decisions whose request failed without any answer may still have reached Ghuri AI, which then runs them:
            // read what happened before putting the cards back (a second send would be refused, never run twice).
            if (decided != null && failure !is HttpError && failure !is SignedOutException) {
                val recovered = recover(generation, null, decided)
                if (recovered || !current()) {
                    grace.end()
                    return Outcome.Answered
                }
            }
            val problem = problemFor(failure)
            when (problem.code) {
                ProblemCode.SelectionsRefused -> {
                    // Not taken in this conversation: take the unsent message back and put the selections back in the
                    // composer, so the user can remove them or start a new conversation, which may take them.
                    st.messages.lastOrNull()?.takeIf { it.role == Role.User }?.let { drop(it) }
                    changed {
                        status = ChatStatus.Idle
                        this.problem = problem
                        selections = unsent
                        canSelect = false
                    }
                    return Outcome.NotSent
                }
                ProblemCode.PhotosRefused -> {
                    // Not this app or not this conversation: take the unsent message back, stop offering photos here,
                    // and ask Ghuri AI again what new conversations take.
                    st.messages.lastOrNull()?.takeIf { it.role == Role.User }?.let { drop(it) }
                    policy = null
                    changed {
                        status = ChatStatus.Idle
                        this.problem = problem
                        canAttach = false
                    }
                    scope.launch { loadCapabilities() }
                    return Outcome.NotSent
                }
                ProblemCode.Paused -> {
                    // Paused: nothing was sent. The words go back to the composer (the screen does that) and trying
                    // again now would be refused again.
                    st.messages.lastOrNull()?.takeIf { it.role == Role.User }?.let { drop(it) }
                    if (unsent.isNotEmpty()) st.selections = unsent
                    retryAction = null
                    changed {
                        status = ChatStatus.Idle
                        this.problem = problem
                        paused = true
                    }
                    return Outcome.NotSent
                }
                else -> {}
            }
            retryAction = { turn(path, body, decided) }
            // Full: trying again would be refused again. Waiting changes can still be answered.
            if (problem.code == ProblemCode.ConversationFull) {
                retryAction = null
                st.full = true
                // The chips go back to the composer and stay through "Continue in a new conversation".
                if (unsent.isNotEmpty()) st.selections = unsent
            }
            changed {
                status = ChatStatus.Idle
                this.problem = problem
            }
            return Outcome.NotSent
        }

        if (!current()) return Outcome.Answered
        if (assistant.parts.isEmpty()) drop(assistant)
        val result = turnResult
        if (result != null) {
            finishTurn(result)
        } else {
            // Stopped by the user, or the connection dropped before the reply finished.
            val stopped = controller.aborted
            // Dropped: Ghuri AI may still be running the turn, or have finished it. Its real state is read first; only
            // if that cannot be had is the reply shown as cut off, with "check before trying again" on a confirmed
            // change. Until then the steps stay as running and the chat as busy.
            if (!stopped && (cut || !finished)) {
                val recovered = recover(generation, turnId)
                if (recovered || !current()) {
                    grace.end()
                    return Outcome.Answered
                }
            }
            settleUnfinished(stopped)
            if (!stopped && (cut || !finished) && st.problem == null) st.problem = Problem(ProblemCode.CutOff)
            changed { status = if (pendingApprovals.isNotEmpty()) ChatStatus.AwaitingApproval else ChatStatus.Idle }
            if (st.problem?.code == ProblemCode.CutOff) scheduleAutoReload()
        }
        grace.end()
        return Outcome.Answered
    }

    /**
     * A reply's connection was lost (or a decision's request never got its answer): read what really happened before
     * saying anything. Ghuri AI goes on with a turn whose client went away, so the change may be running still, done or
     * failed; a read while it runs would show it as "started, result lost", so the chat waits until Ghuri AI says no
     * turn is in progress. Nothing is ever sent again. [stop] ends the wait. Returns whether the conversation is now
     * shown as Ghuri AI has it (false: it could not be read, the waits ran out, or this Ghuri AI cannot say, and the
     * caller shows the reply as cut off).
     *
     * [decided]: the approval ids of a decisions request that failed before any answer; false is returned at once when
     * Ghuri AI still has them waiting untouched (the request never arrived), or when it cannot be reached.
     */
    private suspend fun recover(generation: Int, turnId: Long?, decided: List<String>? = null): Boolean {
        val id = st.conversationId ?: return false
        val delays = opts.recoverDelays
        if (delays.isEmpty()) return false
        val controller = Controller()
        this.controller = controller
        fun current() = generation == this.generation && !controller.aborted
        // Steps without a result when the connection went: the app is told once their result is known.
        val open = tools.values.filter { it.state == ToolState.Input || it.state == ToolState.Running }.map { it.toolCallId }
        var failedReads = 0
        try {
            return controller.run {
                for (wait in delays) {
                    delay(wait)
                    if (!current()) return@run false
                    val data = try {
                        fetchConversation(id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        if (!current()) return@run false
                        failedReads += 1
                        if (decided != null || failedReads >= RECOVER_FAILED_READS) return@run false
                        continue
                    }
                    if (!current()) return@run false
                    failedReads = 0
                    // A Ghuri AI that cannot say whether a turn is running: a read now could show a running change as lost.
                    val last = data.last ?: return@run false
                    if (data.running) continue
                    // The decisions never arrived: the changes wait as they were.
                    if (decided != null && data.pendingApprovals.any { it.approvalId in decided && it.started != true }) {
                        return@run false
                    }
                    // (The generation stays: a photo still uploading for the next message belongs to this conversation.)
                    showConversation(id, data, keepComposer = true)
                    // The turn itself failed on Ghuri AI: what it saved is shown, and the reply is still marked as cut off.
                    if (last.status == "error" && (turnId == null || last.turnId == turnId) && st.problem == null) {
                        changed { problem = Problem(ProblemCode.CutOff) }
                    }
                    for (toolCallId in open) {
                        val part = tools[toolCallId] ?: continue
                        if (part.hidden) continue
                        if (part.state != ToolState.Done && part.state != ToolState.Error) continue
                        emit(
                            ChatEvent.ToolResult(
                                toolCallId = part.toolCallId,
                                toolName = part.toolName,
                                title = part.title?.takeIf { it.isNotEmpty() },
                                input = part.input,
                                output = if (part.state == ToolState.Done) part.output else null,
                                images = part.images?.takeIf { it.isNotEmpty() },
                                error = if (part.state == ToolState.Done) null else part.errorText,
                            ),
                        )
                    }
                    if (st.pendingApprovals.isNotEmpty()) emit(ChatEvent.ApprovalPending(st.pendingApprovals))
                    return@run true
                }
                false
            }
        } catch (e: CancellationException) {
            // Stopped (stop(), a new conversation): anything else cancelling this coroutine goes on up.
            if (!controller.aborted || !currentCoroutineContext().isActive) throw e
            return false
        } finally {
            if (this.controller === controller) this.controller = null
        }
    }

    /**
     * Steps still writing or running when a reply ended early never get their result: mark them, so nothing spins
     * forever. A confirmed change in that state may or may not have run ("outcome unknown").
     */
    private fun settleUnfinished(stopped: Boolean) {
        val why = if (stopped) "Stopped before it finished." else "The reply was cut off before it finished."
        for (part in tools.values) {
            if (part.state != ToolState.Input && part.state != ToolState.Running) continue
            part.state = ToolState.Error
            part.errorText = if (part.approvalId != null) "$why The result was not recorded; check before trying again." else why
        }
    }

    private fun drop(message: MMessage) {
        st.messages = st.messages.filter { it !== message }.toMutableList()
    }

    private fun finishTurn(turn: TurnResult) {
        // A step still writing or running when the turn ended never gets a result now: settle it.
        settleUnfinished(false)
        // What became of each decided change, as saved: a step whose result never streamed still ends done, failed or
        // cancelled, never "running".
        for (d in turn.decisions ?: emptyList()) {
            val part = tools[d.toolCallId] ?: continue
            when (d.outcome) {
                "cancelled" -> part.state = ToolState.Denied
                "done" -> part.state = ToolState.Done
                else -> {
                    part.state = ToolState.Error
                    part.errorText = if (d.outcome == "unknown") STARTED_TEXT else d.error ?: part.errorText ?: ""
                }
            }
        }
        val pending = turn.pendingApprovals
        for (a in pending) a.title?.takeIf { it.isNotEmpty() }?.let { titles[a.toolName] = it }
        keepPreviews(pending)
        var problem: Problem? = st.problem
        if (turn.userTokenExpired == true) {
            problem = Problem(ProblemCode.TokenExpired)
            // Renew the token now, so "Continue" works; a failure here is handled on the next request.
            session?.let { s ->
                scope.launch {
                    try {
                        sessions.refreshUserToken(s.sessionId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        session = null
                    }
                }
            }
        } else if (turn.paused == true) {
            // The decisions ran (each step shows its outcome) and the model was not asked: say why there is no reply.
            problem = Problem(ProblemCode.Paused)
        } else if (turn.limitReached == "steps") {
            problem = Problem(ProblemCode.StepLimit)
        } else if (turn.limitReached == "conversation") {
            // Full, whatever the status.
            problem = Problem(ProblemCode.ConversationFull)
        } else if (turn.status == "error") {
            problem = when {
                turn.limitReached == "output" -> Problem(if (turn.cut == "text") ProblemCode.AnswerCut else ProblemCode.TooLong)
                turn.errorCode == "model_busy" -> Problem(ProblemCode.Busy)
                turn.errorCode == "model_refused" -> Problem(ProblemCode.Refused)
                else -> Problem(
                    ProblemCode.Failed,
                    message = if (!turn.error.isNullOrEmpty() && turn.errorCode.isNullOrEmpty()) turn.error else null,
                )
            }
        }
        changed {
            conversationId = turn.conversationId
            pendingApprovals = pending
            lastTurn = turn
            allowances = turn.allowances ?: emptyList()
            this.problem = problem
            status = if (pending.isNotEmpty()) ChatStatus.AwaitingApproval else ChatStatus.Idle
            full = full || turn.limitReached == "conversation"
            paused = paused || turn.paused == true
        }
        if (pending.isNotEmpty()) emit(ChatEvent.ApprovalPending(pending))
        emit(ChatEvent.TurnEnd(turn))
    }

    /** Copy each waiting change's preview onto its step, so the record after the decision still names it. */
    private fun keepPreviews(pending: List<PendingApproval>) {
        for (a in pending) {
            val part = tools[a.toolCallId]
            if (part != null && a.preview != null) part.preview = a.preview
        }
    }

    /** Apply one stream chunk to the reply being written. */
    private fun apply(c: StreamChunk, assistant: MMessage, texts: MutableMap<String, MText>) {
        when (c.type) {
            "start" -> {
                val id = (c["messageMetadata"] as? JsonObject)?.get("conversationId").str()
                if (id != null) st.conversationId = id
            }
            "text-start" -> {
                val part = MText(id("t"), "")
                texts[jsString(c["id"])] = part
                assistant.parts.add(part)
            }
            "text-delta" -> {
                val key = jsString(c["id"])
                val part = texts[key] ?: MText(id("t"), "").also {
                    texts[key] = it
                    assistant.parts.add(it)
                }
                part.text += jsString(c["delta"])
            }
            "tool-input-start", "tool-input-available" -> {
                val part = toolPart(c, assistant)
                if (c.type == "tool-input-available") {
                    part.input = c["input"]
                    if (part.state == ToolState.Input) part.state = ToolState.Running
                }
            }
            "tool-input-error" -> {
                val part = toolPart(c, assistant)
                part.state = ToolState.Error
                part.errorText = jsString(c["errorText"])
            }
            "tool-approval-request" -> {
                tools[jsString(c["toolCallId"])]?.let {
                    it.state = ToolState.AwaitingApproval
                    it.approvalId = jsString(c["approvalId"])
                }
            }
            "tool-output-available", "tool-output-error" -> {
                val part = tools[jsString(c["toolCallId"])] ?: return
                if (c.type == "tool-output-available") {
                    part.state = ToolState.Done
                    val (output, images) = splitToolOutput(c["output"])
                    part.output = output
                    if (images.isNotEmpty()) part.images = images
                } else {
                    part.state = ToolState.Error
                    part.errorText = jsString(c["errorText"])
                }
                if (part.hidden) return
                emit(
                    ChatEvent.ToolResult(
                        toolCallId = part.toolCallId,
                        toolName = part.toolName,
                        title = part.title?.takeIf { it.isNotEmpty() },
                        input = part.input,
                        output = if (part.state == ToolState.Done) part.output else null,
                        images = part.images?.takeIf { it.isNotEmpty() },
                        error = if (part.state == ToolState.Done) null else part.errorText,
                    ),
                )
            }
            "tool-output-denied" -> tools[jsString(c["toolCallId"])]?.state = ToolState.Denied
            "data-allowed" -> {
                // A call that runs on an allowance: Ghuri AI marks it just before its result, with what it changed.
                val d = c["data"] as? JsonObject ?: JsonObject(emptyMap())
                val part = tools[jsString(d["toolCallId"])] ?: return
                part.allowed = true
                val preview = d["preview"]
                if (preview != null && preview !is kotlinx.serialization.json.JsonNull) {
                    try {
                        part.preview = json.decodeFromJsonElement<ChangePreview>(preview)
                    } catch (_: Exception) {
                        // not a preview: the step keeps its own
                    }
                }
            }
            "data-model-switch" -> showSwitch(assistant, c["data"])
            "data-model-limit" -> {
                val resetsAt = (c["data"] as? JsonObject)?.get("resetsAt").str() ?: return
                if (!isDate(resetsAt)) return
                // Above the steps still under way: the note is about the work that goes on.
                var at = assistant.parts.size
                while ((assistant.parts.getOrNull(at - 1) as? MTool)?.state in UNFINISHED) at -= 1
                addNotice(MNotice(id("n"), ChatNoticeKind.ModelLimit, resetsAt = resetsAt), assistant, at)
            }
            // Never the stream's text (a server may pass a provider's error through): the turn that follows says why.
            "error" -> st.problem = Problem(ProblemCode.Failed)
            // start-step, finish-step, text-end, tool-input-delta, finish, data-turn, unknown types
            else -> {}
        }
    }

    /**
     * The rest of [reply] is a stronger model's ([data] of `data-model-switch`, or one of a saved conversation's
     * `modelSwitches`): the calls held back for it are not shown, and one line stands where the first of them was.
     * Anything but `to: "stronger"` is ignored whole, as any unknown part is.
     */
    private fun showSwitch(reply: MMessage, data: JsonElement?, saved: Boolean = false) {
        val d = data as? JsonObject ?: return
        if (d["to"].str() != "stronger") return
        hold((d["notRun"] as? JsonArray)?.mapNotNull { it.str() } ?: emptyList())
        val first = reply.parts.indexOfFirst { it is MTool && it.hidden }
        val title = d["title"].str()?.takeIf { it.isNotEmpty() }
        val notice = MNotice(id("n"), ChatNoticeKind.ModelSwitch, toolName = d["toolName"].str(), title = title)
        addNotice(notice, reply, if (first < 0) reply.parts.size else first, seen = !saved)
    }

    private fun hold(toolCallIds: List<String>) {
        heldCalls.addAll(toolCallIds)
        for (toolCallId in toolCallIds) tools[toolCallId]?.held = true
    }

    /** Put [notice] at [at] in the reply, unless it already has one of its kind. */
    private fun addNotice(notice: MNotice, reply: MMessage, at: Int, seen: Boolean = true) {
        if (reply.parts.any { it is MNotice && it.kind == notice.kind }) return
        reply.parts.add(at, notice)
        // Only the stream says all of this: remember it for when the conversation is read again.
        if (!seen) return
        val asked = st.messages.indexOfLast { it.role == Role.User }
        val next = reply.parts.getOrNull(at + 1) as? MTool
        val before = st.messages.drop(asked + 1).filter { it !== reply }.flatMap { it.parts } + reply.parts.take(at)
        noticesSeen.add(
            SeenNotice(
                notice, st.conversationId,
                step = (next ?: before.lastOrNull { it is MTool } as MTool?)?.toolCallId,
                above = next != null,
                question = st.messages.count { it.role == Role.User },
                questionText = st.messages.getOrNull(asked)?.text() ?: "",
            ),
        )
    }

    /**
     * The held calls and notices of a conversation read again ([messages]). [switches] is Ghuri AI's mark for held
     * calls (`modelSwitches` in `GET /v1/conversations/<id>`); a server without it shows them as failed steps. What
     * this chat saw in the stream is put back too: the mark leaves out limits, and switches that held nothing.
     */
    private fun restoreNotices(conversationId: String, messages: List<MMessage>, switches: JsonElement?) {
        fun MMessage.has(step: String?) = parts.any { it is MTool && it.toolCallId == step }
        hold(tools.keys.filter { it in heldCalls })
        for (seen in noticesSeen.filter { it.conversationId == conversationId }) {
            val message: MMessage
            var at = 0
            if (seen.step != null) {
                message = messages.find { it.has(seen.step) } ?: continue
                at = message.parts.indexOfFirst { it is MTool && it.toolCallId == seen.step }
                if (!seen.above) {
                    at += 1
                    while (message.parts.getOrNull(at) is MNotice) at += 1
                }
            } else {
                // No step near it: the start of the reply to the same message of the user.
                val question = messages.filter { it.role == Role.User }.getOrNull(seen.question - 1)
                    ?.takeIf { it.text() == seen.questionText } ?: continue
                message = messages.getOrNull(messages.indexOf(question) + 1)?.takeIf { it.role == Role.Assistant } ?: continue
            }
            if (message.parts.none { it is MNotice && it.kind == seen.notice.kind }) message.parts.add(at, seen.notice)
        }
        for (s in switches as? JsonArray ?: return) {
            val held = ((s as? JsonObject)?.get("notRun") as? JsonArray)?.mapNotNull { it.str() } ?: continue
            messages.find { m -> held.any { m.has(it) } }?.let { showSwitch(it, s, saved = true) }
        }
    }

    private fun toolPart(c: StreamChunk, assistant: MMessage): MTool {
        val id = jsString(c["toolCallId"])
        val part = tools[id] ?: MTool(id, jsString(c["toolName"]), ToolState.Input).also {
            it.held = id in heldCalls
            tools[id] = it
            assistant.parts.add(it)
        }
        val title = c["title"].str()
        if (!title.isNullOrEmpty()) {
            part.title = title
            titles[part.toolName] = title
        } else if (part.title.isNullOrEmpty()) {
            titles[part.toolName]?.let { part.title = it }
        }
        return part
    }

    internal companion object {
        /** Ktor's "no timeout" value. */
        const val HTTP_INFINITE: Long = Long.MAX_VALUE

        /** A chat for tests: its own HTTP engine, clock, preparer and dispatcher. */
        fun forTest(
            config: GhuriChatConfig,
            sessions: SessionProvider,
            photos: PhotoUploader? = null,
            engine: HttpClientEngine,
            now: () -> Long = ::nowMs,
            preparer: ImagePreparer? = null,
            dispatcher: CoroutineDispatcher = Dispatchers.Default,
            autoReloadDelays: List<Long> = emptyList(),
            replyLimitMs: Long = Timeouts.REPLY_MS,
            foregroundSilenceMs: Long = Timeouts.FOREGROUND_SILENCE_MS,
            endedGraceMs: Long = Timeouts.ENDED_GRACE_MS,
        ): GhuriChat = GhuriChat(
            config, sessions, photos, engine, now, preparer, dispatcher, autoReloadDelays,
            replyLimitMs, foregroundSilenceMs, endedGraceMs,
        )
    }
}

/** A reply the chat gave up on before it started (no answer within [Timeouts.REPLY_MS]). */
private class ReplyGivenUp : Exception("No answer in time")

/** The platform's HTTP engine: OkHttp on Android and the JVM, Darwin (NSURLSession) on iOS. */
internal expect fun defaultEngine(): HttpClientEngine

/** Where [GhuriChat.watch] calls back: the main thread on iOS. */
internal expect fun watchDispatcher(): CoroutineDispatcher

/** The system's background time for a reply being written (iOS); nothing elsewhere. */
internal expect class BackgroundGrace() {
    fun begin()
    fun end()
}
