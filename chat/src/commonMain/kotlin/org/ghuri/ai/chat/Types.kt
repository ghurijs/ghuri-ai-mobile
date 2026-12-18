// What the core exposes: plain, immutable data that any screen (Compose, SwiftUI, an app's own) can draw. A port of
// the web widget's widget/src/core/types.ts in ghurijs/ghuri-ai; every change to the state is a new object.
package org.ghuri.ai.chat

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/** What the product's backend returns when it starts a session (Ghuri AI's `POST /v1/sessions` answer). */
@Serializable
public data class SessionInfo(
    val sessionId: String,
    val sessionToken: String,
    /** ISO 8601. A session is renewed 30 seconds before it. */
    val expiresAt: String,
) {
    // The token is never logged (docs/mobile-client.md, section 8).
    override fun toString(): String = "SessionInfo(sessionId=$sessionId, sessionToken=…, expiresAt=$expiresAt)"
}

/**
 * The app's own backend, which starts Ghuri AI sessions with its app key. The app never holds that key, and the core
 * never calls Ghuri AI's session endpoints itself.
 */
public interface SessionProvider {
    /**
     * Start a session for the signed-in user. Throw [SignedOutException] when the user is signed out of the app: the
     * core then reports [ProblemCode.SignedOut] and the app shows its own sign-in.
     */
    public suspend fun start(): SessionInfo

    /** Give the session a fresh user token (`401 user_token_expired`). */
    public suspend fun refreshUserToken(sessionId: String)

    /** End the session (logout, switching garage or store). */
    public suspend fun end(sessionId: String) {}
}

/** Thrown by [SessionProvider.start] when the user is not signed in to the app. */
public class SignedOutException(message: String? = null) : Exception(message ?: "Signed out")

/** A photo on the product's storage, as Ghuri AI's `attachments` takes it and history returns it. */
@Serializable
public data class Attachment(
    /** The product's opaque reference to the file. */
    val ref: String,
    val name: String,
    val contentType: String,
    val size: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    /** A picture of it on the product's own host, for display. */
    val thumbnailUrl: String? = null,
)

/** A photo the app picked (camera or gallery), as it was read: the core scales it before upload. */
public class PhotoSource(
    public val bytes: ByteArray,
    /** The file name, e.g. `IMG_0042.HEIC`. */
    public val name: String = "photo",
    /** e.g. `image/jpeg`, `image/heic`. */
    public val contentType: String,
)

/** What [PhotoUploader.upload] gets with the (already scaled) photo. */
public data class UploadInfo(
    val name: String,
    val contentType: String,
    val size: Long,
    val width: Int? = null,
    val height: Int? = null,
)

/**
 * Uploads photos to the product's own storage (never to Ghuri AI) and returns their reference. With one, the core
 * offers photos in conversations that take them; without one, never. Cancelling the coroutine means the user removed
 * the photo or the conversation changed.
 */
public interface PhotoUploader {
    public suspend fun upload(bytes: ByteArray, info: UploadInfo, onProgress: (Double) -> Unit): Attachment

    /**
     * A photo that was uploaded but will not be sent (removed, left in a draft, or finished after it was removed).
     * The product may delete it. Never called for a photo that was sent. Errors are ignored.
     */
    public suspend fun discard(attachment: Attachment) {}
}

/** The product's own limits for photos, checked before uploading (the product checks again). */
public data class AttachmentOptions(
    val accept: List<String>? = null,
    val maxCount: Int? = null,
    val maxBytes: Long? = null,
    val maxEdge: Int? = null,
    val targetBytes: Long? = null,
)

/** The limits photos are checked against: the product's own, within what the app's profile takes. */
public data class AttachmentLimits(
    val accept: List<String>,
    val maxCount: Int,
    val maxBytes: Long,
    val maxEdge: Int,
    val targetBytes: Long? = null,
)

/** A photo after [ImagePreparer]: scaled, upright, without metadata. */
public class PreparedImage(
    public val bytes: ByteArray,
    public val contentType: String,
    public val width: Int? = null,
    public val height: Int? = null,
)

@Serializable
public enum class UploadStatus {
    @SerialName("preparing") Preparing,
    @SerialName("uploading") Uploading,
    @SerialName("ready") Ready,
    @SerialName("failed") Failed,
}

@Serializable
public enum class UploadError {
    @SerialName("type") Type,
    @SerialName("size") Size,
    @SerialName("count") Count,
    @SerialName("upload") Upload,
}

/**
 * A photo the user added to the message being written. `failed`: [error] says why: type / size / count (remove it) or
 * upload (retry or remove).
 */
@Serializable
public data class Upload(
    val id: String,
    val name: String,
    val contentType: String,
    val size: Long,
    val status: UploadStatus,
    val progress: Double,
    val error: UploadError? = null,
    val message: String? = null,
    val attachment: Attachment? = null,
)

/** The product's own description of a waiting change (its describe tool). Display text from the product. */
@Serializable
public data class ChangePreview(
    val summary: String,
    val changes: List<Change> = emptyList(),
) {
    @Serializable
    public data class Change(val label: String, val current: String? = null, val next: String)
}

@Serializable
public enum class ToolState {
    /** The AI is still writing the call. */
    @SerialName("input") Input,
    /** The call was sent. */
    @SerialName("running") Running,
    /** A change waiting for the user's decision. */
    @SerialName("awaiting-approval") AwaitingApproval,
    @SerialName("done") Done,
    @SerialName("error") Error,
    /** The user cancelled it. */
    @SerialName("denied") Denied,
}

@Serializable
public enum class Role {
    @SerialName("user") User,
    @SerialName("assistant") Assistant,
}

/** One part of a message. */
@Serializable
public sealed interface MessagePart

/** Words. [blocks] is the reply's markdown, parsed for drawing (no HTML, ever). */
@Serializable
@SerialName("text")
public data class TextPart(val id: String, val text: String) : MessagePart {
    /** The text as blocks and spans (the widget's markdown subset). */
    val blocks: List<MarkdownBlock> by lazy { Markdown.parse(text) }
}

/** One step of the AI's work in a reply: a tool it called. */
@Serializable
@SerialName("tool")
public data class ToolPart(
    val toolCallId: String,
    val toolName: String,
    /** The tool's human title from the product's MCP server, when it has one. */
    val title: String? = null,
    /** For a change that waited for confirmation: the product's description of it. */
    val preview: ChangePreview? = null,
    /** Null: no input. JSON null is [kotlinx.serialization.json.JsonNull]. */
    val input: JsonElement? = null,
    val state: ToolState,
    val approvalId: String? = null,
    val output: JsonElement? = null,
    /** Pictures the tool returned (e.g. screenshots), base64. */
    val images: List<ToolImage>? = null,
    val errorText: String? = null,
    /** It ran without a confirm card, on an allowance the user gave for this conversation ("Allowed"). */
    val allowed: Boolean? = null,
    /** The user confirmed this change with "Allow for this conversation". */
    val granted: Boolean? = null,
) : MessagePart

/** The photos of a user message. */
@Serializable
@SerialName("attachments")
public data class AttachmentsPart(val id: String, val attachments: List<Attachment>) : MessagePart

/** A file and line of the product's code (a [PageSelection]'s `source` and `within`). */
@Serializable
public data class SourcePlace(val file: String, val line: Int? = null)

/** The product's own reference to a selected thing, e.g. `section` / `home/2`. */
@Serializable
public data class SelectionRef(val type: String, val id: String)

/** Where the element was on the page, in CSS pixels (whole numbers). */
@Serializable
public data class SelectionBox(val x: Int, val y: Int, val width: Int, val height: Int)

/** The size of the page's viewport when it was picked, in CSS pixels. */
@Serializable
public data class SelectionViewport(val width: Int, val height: Int)

/**
 * Something the user pointed at on the host's page (Ghuri AI's `selections`, ghuri-ai's docs/preview-picker.md), e.g.
 * one element of a store's design preview: no picture, a short description of it. Only [label] is required. The same
 * shape as the web widget's `PageSelection`; the host builds it (the core cuts the text fields to Ghuri AI's limits).
 */
@Serializable
public data class PageSelection(
    /** What the chip shows, e.g. `Heading "Eid sale" · Hero.tsx` (at most 80 characters). */
    val label: String,
    /** The file and line of the product's code that made it. */
    val source: SourcePlace? = null,
    /** Files it sits inside, nearest first (at most 3). */
    val within: List<SourcePlace>? = null,
    /** [source] is on the element itself (false: on an element around it). */
    val exact: Boolean? = null,
    /** The product's own reference, e.g. `SelectionRef("section", "home/2")`. */
    val ref: SelectionRef? = null,
    val tag: String? = null,
    val role: String? = null,
    /** Its accessible name (at most 80). */
    val name: String? = null,
    /** Its visible text (at most 160). */
    val text: String? = null,
    val box: SelectionBox? = null,
    val viewport: SelectionViewport? = null,
    /** A path on the host's page, e.g. `/collections/eid`. */
    val page: String? = null,
    /** A version label of what was shown, e.g. `draft v4`. */
    val version: String? = null,
)

/** A selection waiting in the composer: [id] is the core's own (for [GhuriChat.removeSelection]). */
@Serializable
public data class ComposerSelection(val id: String, val selection: PageSelection) {
    val label: String get() = selection.label
}

/** What a user message pointed at. */
@Serializable
@SerialName("selections")
public data class SelectionsPart(val id: String, val selections: List<PageSelection>) : MessagePart

/** What a [ChatNotice] says. More may come: a screen draws nothing for one it does not know. */
@Serializable
public enum class ChatNoticeKind {
    /** The rest of the turn is done by a stronger model ([Labels.modelSwitched]). Never names a model. */
    @SerialName("model-switch") ModelSwitch,
    /** This month's use of stronger models is at its limit; the work goes on without them ([Labels.modelLimit]). */
    @SerialName("model-limit") ModelLimit,
}

/** A quiet line in a reply that is neither the assistant's words nor a step. At most one of each kind in a turn. */
@Serializable
public data class ChatNotice(
    val id: String,
    val kind: ChatNoticeKind,
    /** Its place: how many of the message's [ChatMessage.parts] come before it. */
    val at: Int,
    /** [ChatNoticeKind.ModelSwitch]: the tool whose rule started it, and its human title. */
    val toolName: String? = null,
    val title: String? = null,
    /** [ChatNoticeKind.ModelLimit]: when stronger models are back (ISO 8601). */
    val resetsAt: String? = null,
)

/**
 * A message. Calls that Ghuri AI held back for a stronger model are not among its [parts]: nothing ran and nothing
 * went wrong, and the stronger model makes its own.
 */
@Serializable
public data class ChatMessage(
    val id: String,
    val role: Role,
    val parts: List<MessagePart>,
    /** Lines to draw between the parts, in order. */
    val notices: List<ChatNotice> = emptyList(),
) {
    /** As before 0.4.0, also for Swift and for code compiled against an older version. */
    public constructor(id: String, role: Role, parts: List<MessagePart>) : this(id, role, parts, emptyList())
}

/** A change waiting for the user's decision (Ghuri AI's `pendingApprovals`). */
@Serializable
public data class PendingApproval(
    val approvalId: String,
    val toolCallId: String,
    val toolName: String,
    val title: String? = null,
    val input: JsonElement? = null,
    val preview: ChangePreview? = null,
    /** The user may answer with "Allow for this conversation". */
    val allowable: Boolean? = null,
    /** It was confirmed before and started, but its result was lost: deciding it closes it as "outcome unknown". */
    val started: Boolean? = null,
)

/** What became of one change the user decided. */
@Serializable
public data class DecisionOutcome(
    val approvalId: String,
    val toolCallId: String,
    val toolName: String,
    /** `done`, `failed`, `cancelled` or `unknown` (it had started before and its result was lost). */
    val outcome: String,
    val error: String? = null,
)

@Serializable
public data class Decision(
    val approvalId: String,
    val approved: Boolean,
    val reason: String? = null,
    /** Confirm and let later calls of the same tool in this conversation run without a card. Needs `allowable`. */
    val allowForConversation: Boolean? = null,
)

/** A tool the user allowed for this conversation: it runs without asking until taken back or [expiresAt]. */
@Serializable
public data class Allowance(
    val toolName: String,
    val title: String? = null,
    val grantedAt: String,
    val expiresAt: String,
)

/** The end of a turn (Ghuri AI's `data-turn` part). Fields Ghuri AI adds later are ignored. */
@Serializable
public data class TurnResult(
    val turnId: Long,
    val conversationId: String,
    /** `ok`, `paused` or `error`. */
    val status: String,
    val pendingApprovals: List<PendingApproval> = emptyList(),
    /** Ghuri AI's own explanation of a limit. */
    val error: String? = null,
    /** `model_busy`, `model_refused` or `internal`. */
    val errorCode: String? = null,
    /** `conversation`, `turn`, `output` or `steps`. */
    val limitReached: String? = null,
    val paused: Boolean? = null,
    val allowances: List<Allowance>? = null,
    /** With `limitReached: output`: `tool-call` or `text`. */
    val cut: String? = null,
    val userTokenExpired: Boolean? = null,
    val decisions: List<DecisionOutcome>? = null,
)

/**
 * Something the user should be told, in plain words ([Labels.problems] has the wording).
 *
 * The widget's codes, plus [SignedOut] (mobile only): the user is signed out of the app, which shows its own sign-in.
 */
@Serializable
public enum class ProblemCode(public val wire: String) {
    @SerialName("reconnecting") Reconnecting("reconnecting"),
    @SerialName("token-expired") TokenExpired("token-expired"),
    @SerialName("in-progress") InProgress("in-progress"),
    @SerialName("conversation-full") ConversationFull("conversation-full"),
    @SerialName("throttled") Throttled("throttled"),
    @SerialName("forbidden") Forbidden("forbidden"),
    @SerialName("store-unreachable") StoreUnreachable("store-unreachable"),
    @SerialName("unavailable") Unavailable("unavailable"),
    @SerialName("too-long") TooLong("too-long"),
    @SerialName("answer-cut") AnswerCut("answer-cut"),
    @SerialName("step-limit") StepLimit("step-limit"),
    @SerialName("cut-off") CutOff("cut-off"),
    @SerialName("photos-refused") PhotosRefused("photos-refused"),
    @SerialName("selections-refused") SelectionsRefused("selections-refused"),
    @SerialName("paused") Paused("paused"),
    @SerialName("busy") Busy("busy"),
    @SerialName("refused") Refused("refused"),
    @SerialName("failed") Failed("failed"),
    @SerialName("signed-out") SignedOut("signed-out"),
}

@Serializable
public data class Problem(
    val code: ProblemCode,
    /** Seconds, for [ProblemCode.Throttled]. */
    val retryAfter: Int? = null,
    val message: String? = null,
)

/** A conversation in the history list (`GET /v1/conversations`). */
@Serializable
public data class ConversationSummary(
    val id: String,
    val title: String,
    val createdAt: String,
    val updatedAt: String,
    val continuedFrom: String? = null,
    val continuedIn: String? = null,
)

@Serializable
public data class ConversationList(val count: Int, val results: List<ConversationSummary>)

@Serializable
public enum class ChatStatus {
    /** Ready for a message. */
    @SerialName("idle") Idle,
    /** Waiting for the reply to start. */
    @SerialName("sending") Sending,
    /** The reply is arriving. */
    @SerialName("streaming") Streaming,
    /** The reply paused on changes the user must confirm or cancel. */
    @SerialName("awaiting-approval") AwaitingApproval,
    /** Opening a conversation. */
    @SerialName("loading") Loading,
}

@Serializable
public data class ContinuedFrom(val id: String, val title: String)

/** The one thing screens read. Every change is a new object. */
@Serializable
public data class ChatState(
    val status: ChatStatus = ChatStatus.Idle,
    val conversationId: String? = null,
    val messages: List<ChatMessage> = emptyList(),
    val pendingApprovals: List<PendingApproval> = emptyList(),
    val problem: Problem? = null,
    /** The last turn's result, when there was one. */
    val lastTurn: TurnResult? = null,
    /** Photos can be added here: an uploader is set and the open conversation takes them. */
    val canAttach: Boolean = false,
    /** Photos added to the message being written. */
    val uploads: List<Upload> = emptyList(),
    /** What the user pointed at on the host's page, waiting in the composer (chips above the box). */
    val selections: List<ComposerSelection> = emptyList(),
    /**
     * Whether the open conversation takes [selections] (the host asked for them, [GhuriChatConfig.selections], and the
     * conversation's profile takes them). False with selections waiting: they cannot be sent here; a new conversation
     * may take them.
     */
    val canSelect: Boolean = false,
    /** Tools allowed for this conversation; the bar above the composer lists them. */
    val allowances: List<Allowance> = emptyList(),
    /** The open conversation is full: no new message; waiting changes can still be answered; it can be continued. */
    val full: Boolean = false,
    /** The app's assistant is paused for now (its monthly limit): no message can be sent. */
    val paused: Boolean = false,
    /** The hand-over is being written ([GhuriChat.continueConversation]). */
    val continuing: Boolean = false,
    /** The full conversation this one continues, for "Continued from …". */
    val continuedFrom: ContinuedFrom? = null,
    /** What this conversation started with, for "What I carried over" ([Handover.parts] makes it readable). */
    val handover: String? = null,
    /** Where this (full) conversation went on: it is read-only, with a link there. */
    val continuedIn: String? = null,
)

/** Events for the app (refreshing its own screens after a change, for example). */
public sealed interface ChatEvent {
    /** A tool finished (successfully or not). */
    public data class ToolResult(
        val toolCallId: String,
        val toolName: String,
        val title: String?,
        val input: JsonElement?,
        val output: JsonElement?,
        val images: List<ToolImage>?,
        val error: String?,
    ) : ChatEvent

    /** The reply paused on changes the user must decide. */
    public data class ApprovalPending(val approvals: List<PendingApproval>) : ChatEvent

    /** A turn ended. */
    public data class TurnEnd(val turn: TurnResult) : ChatEvent

    /** A selection left the composer: the user removed it, or a new one replaced the oldest. */
    public data class SelectionRemoved(val id: String) : ChatEvent

    /** Selections went with a message (and left the composer). */
    public data class SelectionSent(val ids: List<String>) : ChatEvent

    /** A photo was refused or failed to upload. */
    public data class AttachmentErrorEvent(
        val name: String,
        val contentType: String,
        val reason: UploadError,
        val message: String?,
    ) : ChatEvent
}
