// Problems (busy, refused, signed out, paused, offline, …), the full conversation and its hand-over. The wording is
// the core's labels; which button each problem offers follows the widget.
package org.ghuri.ai.chat.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Subject
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.HighlightOff
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SyncProblem
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.ghuri.ai.chat.ChatState
import org.ghuri.ai.chat.ContinuedFrom
import org.ghuri.ai.chat.Handover
import org.ghuri.ai.chat.Labels
import org.ghuri.ai.chat.Problem
import org.ghuri.ai.chat.ProblemCode

/** The buttons a problem offers. */
internal enum class ProblemAction { TryAgain, Resume, NewConversation, Reload, Continue, ContinueSmaller, SignIn }

internal fun actionsFor(code: ProblemCode): List<ProblemAction> = when (code) {
    ProblemCode.Busy, ProblemCode.Failed, ProblemCode.Unavailable, ProblemCode.StoreUnreachable -> listOf(ProblemAction.TryAgain)
    ProblemCode.Paused -> listOf(ProblemAction.Resume)
    ProblemCode.Refused, ProblemCode.ConversationFull -> listOf(ProblemAction.NewConversation)
    ProblemCode.CutOff, ProblemCode.InProgress -> listOf(ProblemAction.Reload)
    ProblemCode.AnswerCut, ProblemCode.StepLimit -> listOf(ProblemAction.Continue)
    ProblemCode.TooLong -> listOf(ProblemAction.ContinueSmaller)
    ProblemCode.SignedOut -> listOf(ProblemAction.SignIn)
    else -> emptyList()
}

/** Whether a problem can be put away (one that must be answered by a button, or that clears itself, cannot). */
private fun dismissible(code: ProblemCode): Boolean = code !in setOf(
    ProblemCode.Refused, ProblemCode.Reconnecting, ProblemCode.SignedOut, ProblemCode.Paused, ProblemCode.ConversationFull,
)

private fun warning(code: ProblemCode): Boolean = code in setOf(
    ProblemCode.Busy, ProblemCode.Throttled, ProblemCode.InProgress, ProblemCode.Paused, ProblemCode.Reconnecting,
    ProblemCode.TokenExpired, ProblemCode.AnswerCut, ProblemCode.StepLimit, ProblemCode.TooLong, ProblemCode.CutOff,
    ProblemCode.Unavailable,
)

private fun iconOf(code: ProblemCode): ImageVector = when (code) {
    ProblemCode.Busy, ProblemCode.Throttled, ProblemCode.InProgress -> Icons.Outlined.HourglassEmpty
    ProblemCode.Paused -> Icons.Outlined.PauseCircle
    ProblemCode.Unavailable -> Icons.Outlined.CloudOff
    ProblemCode.Reconnecting, ProblemCode.TokenExpired -> Icons.Outlined.Sync
    ProblemCode.CutOff -> Icons.Outlined.SyncProblem
    ProblemCode.AnswerCut, ProblemCode.StepLimit, ProblemCode.TooLong -> Icons.AutoMirrored.Outlined.Subject
    ProblemCode.SignedOut -> Icons.Outlined.Lock
    else -> Icons.Outlined.HighlightOff
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProblemCard(problem: Problem, state: ChatState, labels: Labels, actions: GhuriChatActions, slots: GhuriChatSlots) {
    val colors = GhuriChatTheme.colors
    val label = labels.problem(problem.code)
    val warn = warning(problem.code)
    val shape = GhuriChatTheme.shapes.card
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (warn) colors.warningContainer else colors.dangerContainer)
            .border(1.dp, if (warn) colors.warningBorder else colors.dangerBorder, shape)
            .padding(16.dp)
            .testTag(GhuriChatTags.PROBLEM)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(iconOf(problem.code), null, Modifier.size(22.dp), tint = if (warn) colors.warningIcon else colors.danger)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    label.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onBackground,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.size(4.dp))
                Text(label.text(problem.retryAfter), style = MaterialTheme.typography.bodyMedium, color = colors.muted)
                if (problem.code == ProblemCode.PhotosRefused || problem.code == ProblemCode.SelectionsRefused) {
                    problem.message?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = colors.muted, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
        val buttons = actionsFor(problem.code).filter { it != ProblemAction.SignIn || slots.signedOutAction != null }
        if (buttons.isNotEmpty() || dismissible(problem.code)) {
            Spacer(Modifier.size(12.dp))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (dismissible(problem.code)) {
                    TextButton(onClick = actions::dismissProblem, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(labels.dismiss, color = colors.muted)
                    }
                }
                for (b in buttons) ProblemButton(b, state, labels, actions, slots)
            }
        }
    }
}

@Composable
private fun ProblemButton(b: ProblemAction, state: ChatState, labels: Labels, actions: GhuriChatActions, slots: GhuriChatSlots) {
    when (b) {
        ProblemAction.TryAgain -> AccentButton(labels.tryAgain) { actions.retry() }
        ProblemAction.Resume -> AccentButton(labels.tryAgain) { actions.resumeAfterPause() }
        ProblemAction.NewConversation -> AccentButton(labels.newConversation, EditSquare) { actions.newConversation() }
        ProblemAction.Reload -> AccentButton(labels.reload) { actions.reload() }
        ProblemAction.Continue -> AccentButton(labels.`continue`, enabled = canWrite(state)) { actions.send(labels.continueMessage) }
        ProblemAction.ContinueSmaller -> AccentButton(labels.`continue`, enabled = canWrite(state)) { actions.send(labels.continueSmallerMessage) }
        ProblemAction.SignIn -> slots.signedOutAction?.invoke()
    }
}

@Composable
internal fun AccentButton(text: String, icon: ImageVector? = null, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = GhuriChatTheme.colors
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = GhuriChatTheme.shapes.button,
        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
    ) {
        icon?.let {
            Icon(it, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text)
    }
}

@Composable
private fun NoticeCard(content: @Composable () -> Unit) {
    val colors = GhuriChatTheme.colors
    val shape = GhuriChatTheme.shapes.card
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (colors.card == colors.background) colors.composer.copy(alpha = 0.45f) else colors.card)
            .border(1.dp, colors.outline, shape)
            .padding(20.dp),
    ) { content() }
}

/** "This conversation is full": continue in a new one (with a hand-over) or start empty. */
@Composable
internal fun FullCard(state: ChatState, labels: Labels, actions: GhuriChatActions) {
    val colors = GhuriChatTheme.colors
    val waiting = state.pendingApprovals.isNotEmpty()
    NoticeCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) { heading() }) {
            Icon(Icons.Outlined.Inventory2, null, Modifier.size(22.dp), tint = colors.accent)
            Spacer(Modifier.width(12.dp))
            Text(labels.full.title, style = MaterialTheme.typography.titleMedium, color = colors.onBackground)
        }
        Spacer(Modifier.size(10.dp))
        Text(if (waiting) labels.full.textWaiting else labels.full.text, style = MaterialTheme.typography.bodyMedium, color = colors.muted)
        Spacer(Modifier.size(16.dp))
        AccentButton(labels.full.`continue`, Icons.AutoMirrored.Outlined.ArrowForward, Modifier.fillMaxWidth(), enabled = !waiting) {
            actions.continueConversation()
        }
        Spacer(Modifier.size(10.dp))
        OutlinedButton(
            onClick = actions::newConversation,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = GhuriChatTheme.shapes.button,
        ) { Text(labels.full.startEmpty, color = colors.onBackground) }
    }
}

/** While Ghuri AI writes the hand-over. */
@Composable
internal fun ContinuingCard(labels: Labels) {
    val colors = GhuriChatTheme.colors
    NoticeCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            CircularProgressIndicator(Modifier.size(20.dp), color = colors.accent, strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(labels.full.workingTitle, style = MaterialTheme.typography.titleMedium, color = colors.onBackground)
                Text(labels.full.workingText, style = MaterialTheme.typography.bodyMedium, color = colors.muted)
            }
        }
    }
}

/** A full conversation that went on elsewhere: read-only, with a link there. */
@Composable
internal fun ContinuedInCard(id: String, labels: Labels, actions: GhuriChatActions) {
    val colors = GhuriChatTheme.colors
    NoticeCard {
        Text(labels.full.continuedIn, style = MaterialTheme.typography.titleMedium, color = colors.onBackground)
        TextButton(onClick = { actions.openConversation(id) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(labels.full.open, color = colors.accent)
        }
    }
}

/** "Continued from “…”", opening the full conversation. */
@Composable
internal fun ContinuedFromNote(from: ContinuedFrom, labels: Labels, actions: GhuriChatActions) {
    val colors = GhuriChatTheme.colors
    Text(
        labels.full.continuedFrom(from.title),
        style = MaterialTheme.typography.bodyMedium,
        color = colors.accent,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) { actions.openConversation(from.id) }
            .padding(vertical = 14.dp),
    )
}

/** "What I carried over": the hand-over's readable lines, folded. */
@Composable
internal fun HandoverCard(handover: String, labels: Labels, carryOn: Boolean, onCarryOn: () -> Unit) {
    val colors = GhuriChatTheme.colors
    var open by rememberSaveable { mutableStateOf(false) }
    val parts = Handover.parts(handover)
    NoticeCard {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { open = !open },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(labels.full.carriedOver, style = MaterialTheme.typography.titleMedium, color = colors.onBackground, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = colors.muted)
        }
        if (open) {
            for (line in parts.lines) {
                Text(
                    line.text,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (line.heading) FontWeight.SemiBold else FontWeight.Normal,
                    color = colors.onBackground,
                    modifier = Modifier.padding(top = if (line.heading) 8.dp else 2.dp),
                )
            }
        }
        Spacer(Modifier.size(8.dp))
        Text(
            if (parts.summary) labels.full.carriedNote else labels.full.carriedNoteRecord,
            style = MaterialTheme.typography.bodySmall,
            color = colors.muted,
        )
        if (carryOn) {
            Spacer(Modifier.size(12.dp))
            AccentButton(labels.full.carryOn, Icons.AutoMirrored.Outlined.ArrowForward, Modifier.fillMaxWidth(), onClick = onCarryOn)
        }
    }
}
