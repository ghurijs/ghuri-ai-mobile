// The client's working copy of the state. The widget changes its state in place (a tool step is shared by the message
// that shows it and the map that finishes it later) and publishes a copy; the port does the same with these mutable
// classes, and publishes immutable ChatState snapshots.
package org.ghuri.ai.chat

import kotlinx.serialization.json.JsonElement

internal sealed class MPart {
    /** The part as screens see it; null: it is not one of the message's parts (a held call, a notice). */
    abstract fun freeze(): MessagePart?
}

internal class MNotice(
    val id: String,
    val kind: ChatNoticeKind,
    val toolName: String? = null,
    val title: String? = null,
    val resetsAt: String? = null,
) : MPart() {
    override fun freeze() = null

    fun freeze(at: Int) = ChatNotice(id, kind, at, toolName, title, resetsAt)
}

internal class MText(val id: String, var text: String) : MPart() {
    override fun freeze() = TextPart(id, text)
}

internal class MTool(
    val toolCallId: String,
    val toolName: String,
    var state: ToolState,
) : MPart() {
    var title: String? = null
    var preview: ChangePreview? = null
    var input: JsonElement? = null
    var approvalId: String? = null
    var output: JsonElement? = null
    var images: List<ToolImage>? = null
    var errorText: String? = null
    var allowed: Boolean? = null
    var granted: Boolean? = null

    /** Ghuri AI held this call back for a stronger model ([GhuriChat.hold]). */
    var held = false

    /** A held call is not shown. One that has a result or was on a card is, whatever the server said about it. */
    val hidden: Boolean
        get() = held && approvalId == null && state != ToolState.Done && state != ToolState.AwaitingApproval

    override fun freeze() = if (hidden) null else ToolPart(
        toolCallId = toolCallId,
        toolName = toolName,
        title = title,
        preview = preview,
        input = input,
        state = state,
        approvalId = approvalId,
        output = output,
        images = images,
        errorText = errorText,
        allowed = allowed,
        granted = granted,
    )
}

internal class MSelections(val id: String, val selections: List<PageSelection>) : MPart() {
    override fun freeze() = SelectionsPart(id, selections)
}

internal class MAttachments(val id: String, val attachments: List<Attachment>) : MPart() {
    override fun freeze() = AttachmentsPart(id, attachments)
}

internal class MMessage(val id: String, val role: Role, val parts: MutableList<MPart> = mutableListOf()) {
    fun freeze(): ChatMessage {
        val shown = mutableListOf<MessagePart>()
        val notices = mutableListOf<ChatNotice>()
        for (p in parts) if (p is MNotice) notices.add(p.freeze(at = shown.size)) else p.freeze()?.let { shown.add(it) }
        return ChatMessage(id, role, shown, notices)
    }

    fun text(): String = parts.filterIsInstance<MText>().joinToString("") { it.text }
}

internal class MUpload(
    val id: String,
    var name: String,
    var contentType: String,
    var size: Long,
    var status: UploadStatus,
    var progress: Double,
) {
    var error: UploadError? = null
    var message: String? = null
    var attachment: Attachment? = null

    fun freeze() = Upload(id, name, contentType, size, status, progress, error, message, attachment)
}

internal class MState(
    var canAttach: Boolean = false,
    var canSelect: Boolean = false,
) {
    var status: ChatStatus = ChatStatus.Idle
    var conversationId: String? = null
    var messages: MutableList<MMessage> = mutableListOf()
    var pendingApprovals: List<PendingApproval> = emptyList()
    var problem: Problem? = null
    var lastTurn: TurnResult? = null
    var uploads: MutableList<MUpload> = mutableListOf()
    var selections: List<ComposerSelection> = emptyList()
    var allowances: List<Allowance> = emptyList()
    var full: Boolean = false
    var paused: Boolean = false
    var continuing: Boolean = false
    var continuedFrom: ContinuedFrom? = null
    var handover: String? = null
    var continuedIn: String? = null

    fun freeze() = ChatState(
        status = status,
        conversationId = conversationId,
        messages = messages.map { it.freeze() },
        pendingApprovals = pendingApprovals,
        problem = problem,
        lastTurn = lastTurn,
        canAttach = canAttach,
        uploads = uploads.map { it.freeze() },
        selections = selections,
        canSelect = canSelect,
        allowances = allowances,
        full = full,
        paused = paused,
        continuing = continuing,
        continuedFrom = continuedFrom,
        handover = handover,
        continuedIn = continuedIn,
    )
}
