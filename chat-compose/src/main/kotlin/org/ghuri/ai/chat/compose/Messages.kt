// One message: the user's bubble and photos, or the assistant's reply with its tool steps (folded when one tool ran
// many times) and the pictures tools returned.
package org.ghuri.ai.chat.compose

import android.text.format.DateFormat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.Role as SemanticsRole
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import org.ghuri.ai.chat.AttachmentsPart
import org.ghuri.ai.chat.ChatMessage
import org.ghuri.ai.chat.ChatNotice
import org.ghuri.ai.chat.ChatNoticeKind
import org.ghuri.ai.chat.Labels
import org.ghuri.ai.chat.Role
import org.ghuri.ai.chat.SelectionsPart
import org.ghuri.ai.chat.StepCounts
import org.ghuri.ai.chat.TextPart
import org.ghuri.ai.chat.ToolPart
import org.ghuri.ai.chat.ToolState
import org.ghuri.ai.chat.parsedOutput

/** Steps of one tool in a row from this many on are folded into one line. */
private const val FOLD_FROM = 3

@Composable
internal fun MessageView(message: ChatMessage, labels: Labels, slots: GhuriChatSlots, working: Boolean) {
    if (message.role == Role.User) UserMessage(message, labels) else AssistantMessage(message, labels, slots, working)
}

@Composable
private fun UserMessage(message: ChatMessage, labels: Labels) {
    val colors = GhuriChatTheme.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (part in message.parts) {
            when (part) {
                is SelectionsPart -> SentSelections(part, labels)
                is AttachmentsPart -> SentPhotos(part, labels)
                is TextPart -> Box(
                    Modifier
                        .padding(start = 48.dp)
                        .clip(GhuriChatTheme.shapes.bubble)
                        .background(colors.userBubble)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    SelectionContainer {
                        Text(part.text, style = MaterialTheme.typography.bodyLarge, color = colors.onUserBubble)
                    }
                }
                else -> {}
            }
        }
    }
}

@Composable
private fun SentPhotos(part: AttachmentsPart, labels: Labels) {
    var open by remember { mutableStateOf<Pair<ImageBitmap, String>?>(null) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(start = 48.dp)) {
        part.attachments.forEachIndexed { i, a ->
            val description = labels.showPicture(i + 1, part.attachments.size)
            UrlPicture(a.thumbnailUrl, description, Modifier.size(96.dp)) { open = it to description }
        }
    }
    open?.let { (bitmap, description) -> FullScreenPicture(bitmap, description, labels.close) { open = null } }
}

/** A reply's parts with runs of one tool folded together. */
private sealed interface Piece {
    data class Text(val part: TextPart) : Piece
    data class Step(val part: ToolPart) : Piece
    data class Fold(val parts: List<ToolPart>) : Piece
    data class Notice(val notice: ChatNotice) : Piece
}

private fun pieces(message: ChatMessage): List<Piece> {
    val out = mutableListOf<Piece>()
    var run = mutableListOf<ToolPart>()
    fun flush() {
        if (run.size >= FOLD_FROM) out.add(Piece.Fold(run)) else run.forEach { out.add(Piece.Step(it)) }
        run = mutableListOf()
    }
    fun notices(at: (Int) -> Boolean) {
        for (n in message.notices) if (at(n.at)) {
            flush()
            out.add(Piece.Notice(n))
        }
    }
    message.parts.forEachIndexed { i, p ->
        notices { it == i }
        when {
            // A change waiting for a decision is on the confirm card below, not a step.
            p is ToolPart && p.state == ToolState.AwaitingApproval -> {}
            p is ToolPart -> {
                if (run.isNotEmpty() && run.first().toolName != p.toolName) flush()
                run.add(p)
            }
            p is TextPart -> {
                flush()
                if (p.text.isNotBlank()) out.add(Piece.Text(p))
            }
            else -> flush()
        }
    }
    notices { it >= message.parts.size }
    flush()
    return out
}

@Composable
private fun AssistantMessage(message: ChatMessage, labels: Labels, slots: GhuriChatSlots, working: Boolean) {
    val list = pieces(message)
    // The switch line stands in for "Working…" until the next step or words.
    val switching = working && (list.lastOrNull() as? Piece.Notice)?.notice?.kind == ChatNoticeKind.ModelSwitch
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (piece in list) {
            when (piece) {
                is Piece.Text -> SelectionContainer { MarkdownBlocks(piece.part.blocks) }
                is Piece.Step -> StepView(piece.part, labels, slots)
                is Piece.Fold -> FoldView(piece.parts, labels, slots)
                is Piece.Notice -> when (piece.notice.kind) {
                    ChatNoticeKind.ModelSwitch -> SwitchLine(labels.modelSwitched(piece.notice.toolName ?: ""), working = switching && piece === list.last())
                    ChatNoticeKind.ModelLimit -> LimitNote(piece.notice, labels)
                }
            }
        }
        if (working && !switching && list.none { it is Piece.Step && it.part.state.isActive() } && list.lastOrNull() !is Piece.Text) {
            TypingDots(labels.running)
        }
    }
}

private fun ToolState.isActive() = this == ToolState.Running || this == ToolState.Input

/** A step's short detail: how many it found, or the first short value it was given ("Ga-12-3456"). */
internal fun stepDetail(part: ToolPart, labels: Labels): String? {
    if (part.state == ToolState.Done) {
        val out = parsedOutput(part.output)
        val count = when (out) {
            is JsonArray -> out.size
            is JsonObject -> (out["results"] as? JsonArray)?.size ?: (out["items"] as? JsonArray)?.size
                ?: (out["count"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            else -> null
        }
        if (count != null) return labels.found(count)
    }
    val input = part.input as? JsonObject ?: return null
    return input.values.firstNotNullOfOrNull { v ->
        (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() && it.length <= 32 }
    }
}

private fun stepTitle(part: ToolPart): String = part.title?.takeIf { it.isNotBlank() } ?: part.toolName

@Composable
private fun StepView(part: ToolPart, labels: Labels, slots: GhuriChatSlots) {
    val colors = GhuriChatTheme.colors
    val title = stepTitle(part)
    val text = when (part.state) {
        ToolState.Input, ToolState.Running -> "${labels.running} $title"
        ToolState.Denied -> "$title · ${labels.cancelled}"
        ToolState.Error -> "$title · ${labels.stepFailed}"
        else -> when {
            part.granted == true -> "$title · ${labels.confirmedAllowed}"
            part.allowed == true -> "$title · ${labels.allowed}"
            part.approvalId != null -> "$title · ${labels.confirmed}"
            else -> listOfNotNull(title, stepDetail(part, labels)).joinToString(" · ")
        }
    }
    var openPicture by remember { mutableStateOf<ImageBitmap?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier
                .wrapContentWidth()
                .heightIn(min = 36.dp)
                .clip(GhuriChatTheme.shapes.step)
                .border(1.dp, colors.outline, GhuriChatTheme.shapes.step)
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StepIcon(part)
            Spacer(Modifier.width(8.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (part.state == ToolState.Denied) colors.muted else colors.onBackground,
            )
        }
        if (part.state == ToolState.Error && !part.errorText.isNullOrBlank()) {
            Text(part.errorText!!, style = MaterialTheme.typography.bodySmall, color = colors.muted)
        }
        part.images?.takeIf { it.isNotEmpty() }?.let { images ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                images.forEachIndexed { i, image ->
                    Base64Picture(image.data, labels.showPicture(i + 1, images.size), Modifier.size(96.dp)) { openPicture = it }
                }
            }
        }
        if (part.state == ToolState.Done) slots.stepResult[part.toolName]?.invoke(part)
    }
    openPicture?.let { FullScreenPicture(it, labels.picture, labels.close) { openPicture = null } }
}

@Composable
private fun StepIcon(part: ToolPart) {
    val colors = GhuriChatTheme.colors
    val size = Modifier.size(18.dp)
    when (part.state) {
        ToolState.Input, ToolState.Running -> CircularProgressIndicator(size.padding(1.dp), color = colors.accent, strokeWidth = 2.dp)
        ToolState.Error -> Icon(Icons.Outlined.ErrorOutline, null, size, tint = colors.danger)
        ToolState.Denied -> Icon(Icons.Outlined.Close, null, size, tint = colors.muted)
        else -> if (part.allowed == true) {
            Icon(Icons.Outlined.VerifiedUser, null, size, tint = colors.success)
        } else {
            Icon(Icons.Outlined.Check, null, size, tint = colors.success)
        }
    }
}

@Composable
private fun FoldView(parts: List<ToolPart>, labels: Labels, slots: GhuriChatSlots) {
    val colors = GhuriChatTheme.colors
    var open by rememberSaveable(parts.first().toolCallId) { mutableStateOf(false) }
    val counts = StepCounts(
        done = parts.count { it.state == ToolState.Done },
        failed = parts.count { it.state == ToolState.Error },
        cancelled = parts.count { it.state == ToolState.Denied },
        running = parts.count { it.state.isActive() },
    )
    val shape = GhuriChatTheme.shapes.step
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(shape)
                .border(1.dp, colors.outline, shape)
                .clickable(role = SemanticsRole.Button, onClickLabel = labels.many.details) { open = !open }
                .semantics { stateDescription = if (open) labels.showLess else labels.showMore }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val icon = when {
                counts.running > 0 -> null
                counts.failed > 0 -> Icons.Outlined.ErrorOutline
                else -> Icons.Outlined.CheckCircle
            }
            if (icon == null) {
                CircularProgressIndicator(Modifier.size(18.dp).padding(1.dp), color = colors.accent, strokeWidth = 2.dp)
            } else {
                Icon(icon, null, Modifier.size(20.dp), tint = if (counts.failed > 0) colors.danger else colors.success)
            }
            Spacer(Modifier.width(10.dp))
            Text(stepTitle(parts.first()), style = MaterialTheme.typography.bodyLarge, color = colors.onBackground, modifier = Modifier.weight(1f))
            Text(labels.many.counts(counts), style = MaterialTheme.typography.bodyMedium, color = colors.muted)
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, Modifier.padding(start = 6.dp).size(20.dp), tint = colors.muted)
        }
        if (open) for (p in parts) StepView(p, labels, slots)
    }
}

/** "Switched to design mode": a dot and quiet words. The dot breathes while nothing has followed the line yet. */
@Composable
private fun SwitchLine(text: String, working: Boolean) {
    val colors = GhuriChatTheme.colors
    Row(
        Modifier.heightIn(min = 24.dp).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val alpha = if (working) {
            rememberInfiniteTransition(label = "switched").animateFloat(
                initialValue = 1f,
                targetValue = 0.3f,
                animationSpec = infiniteRepeatable(tween(600), RepeatMode.Reverse),
                label = "dot",
            ).value
        } else {
            1f
        }
        Box(Modifier.size(8.dp).alpha(alpha).clip(CircleShape).background(colors.accent))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.muted)
    }
}

/** The month's stronger help is used up: a plain note, not a problem (the work goes on). */
@Composable
private fun LimitNote(notice: ChatNotice, labels: Labels) {
    val colors = GhuriChatTheme.colors
    val shape = GhuriChatTheme.shapes.card
    val (date, month) = remember(notice.resetsAt, labels) {
        limitDates(notice.resetsAt?.let(::millisOf) ?: return@remember null, bangla = ScreenWords.matching(labels) == ScreenWords.Bangla)
    } ?: return
    Text(
        labels.modelLimit(date, month),
        style = MaterialTheme.typography.bodyMedium,
        color = colors.onBackground,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.composer)
            .border(1.dp, colors.outline, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    )
}

/**
 * When stronger models are back ("1 January", "January 1", "১ জানুয়ারি") and the month before it, whose use is spent
 * ("December"): in the chat's language, as the device's region writes it when the device has the same language. Both in
 * UTC, as the limit is counted: west of it, the local date would be a day early.
 */
internal fun limitDates(resetsAt: Long, bangla: Boolean, device: Locale = Locale.getDefault()): Pair<String, String> {
    val locale = when {
        device.language == (if (bangla) "bn" else "en") -> device
        bangla -> Locale("bn", "BD")
        else -> Locale.UK
    }
    fun words(millis: Long, parts: String) = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, parts), locale)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date(millis))
        // Bangla digits, as in every label, also where the device's Bangla writes Latin ones.
        .map { if (bangla && it in '0'..'9') '০' + (it - '0') else it }.joinToString("")
    return words(resetsAt, "dMMMM") to words(resetsAt - 1, "MMMM")
}

@Composable
private fun TypingDots(description: String) {
    val colors = GhuriChatTheme.colors
    val transition = rememberInfiniteTransition(label = "typing")
    Row(
        Modifier.heightIn(min = 24.dp).semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until 3) {
            val a by transition.animateFloat(
                initialValue = 0.3f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(600, delayMillis = i * 150), RepeatMode.Reverse),
                label = "dot$i",
            )
            Box(Modifier.size(8.dp).alpha(a).clip(CircleShape).background(colors.muted))
        }
    }
}
