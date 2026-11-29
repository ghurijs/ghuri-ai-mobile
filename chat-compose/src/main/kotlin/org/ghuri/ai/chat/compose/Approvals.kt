// "Needs your OK": one change (Confirm, Cancel, Allow for this conversation) or many, folded into the compact list
// with ticks. Decisions are only ever made from a tap here (docs/mobile-client.md, section 8).
package org.ghuri.ai.chat.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.ghuri.ai.chat.Decision
import org.ghuri.ai.chat.Labels
import org.ghuri.ai.chat.PendingApproval
import org.ghuri.ai.chat.readableValue

/** Items shown per tool before "Show all". */
private const val FOLDED = 3

private val pretty = Json { prettyPrint = true }

private fun titleOf(a: PendingApproval) = a.title?.takeIf { it.isNotBlank() } ?: a.toolName

/**
 * A change's lines: the product's preview, else the input's plain values. HTML (a page body) is shown as its words;
 * the exact value is under "Exactly what will be sent".
 */
private fun rowsOf(a: PendingApproval): List<Pair<String, String>> {
    a.preview?.changes?.takeIf { it.isNotEmpty() }?.let { changes ->
        return changes.map { c -> c.label to (c.current?.let { "${readableValue(it)} → ${readableValue(c.next)}" } ?: readableValue(c.next)) }
    }
    val input = a.input as? JsonObject ?: return emptyList()
    return input.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.let { k to readableValue(it.content) } }
}

/** Values longer than this, or on several lines, go under their label at full width. */
private const val SIDE_BY_SIDE_MAX = 40

/** Lines of a long value shown on the card (all of it is under "Exactly what will be sent"). */
private const val LONG_VALUE_LINES = 12

/** A label and its value, read as one: side by side when the value is short, else the value under the label. */
@Composable
private fun ChangeRow(label: String, value: String, style: androidx.compose.ui.text.TextStyle, labelWeight: Float) {
    val colors = GhuriChatTheme.colors
    if (value.length <= SIDE_BY_SIDE_MAX && '\n' !in value) {
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
            Text(label, style = style, color = colors.muted, modifier = Modifier.weight(labelWeight))
            Text(value, style = style, color = colors.onBackground, modifier = Modifier.weight(1f - labelWeight))
        }
    } else {
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = style, color = colors.muted)
            Text(value, style = style, color = colors.onBackground, maxLines = LONG_VALUE_LINES, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun ApprovalsCard(
    pending: List<PendingApproval>,
    labels: Labels,
    actions: GhuriChatActions,
    slots: GhuriChatSlots,
    enabled: Boolean,
) {
    val colors = GhuriChatTheme.colors
    val shape = GhuriChatTheme.shapes.card
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(1.dp, colors.accent.copy(alpha = 0.35f), shape)
            .background(colors.card)
            .testTag(GhuriChatTags.CONFIRM_CARD),
    ) {
        if (pending.size == 1) OneChange(pending.single(), labels, actions, slots, enabled) else ManyChanges(pending, labels, actions, enabled)
    }
}

@Composable
private fun CardHeader(title: String, labels: Labels) {
    val colors = GhuriChatTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.accentContainer)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Edit, null, Modifier.size(20.dp), tint = colors.accent)
        Spacer(Modifier.width(10.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = colors.onBackground, modifier = Modifier.weight(1f))
        Text(labels.needsOk, style = MaterialTheme.typography.labelLarge, color = colors.accent)
    }
}

@Composable
private fun OneChange(a: PendingApproval, labels: Labels, actions: GhuriChatActions, slots: GhuriChatSlots, enabled: Boolean) {
    val colors = GhuriChatTheme.colors
    var exact by rememberSaveable(a.approvalId) { mutableStateOf(false) }
    CardHeader(titleOf(a), labels)
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val custom = slots.confirmSummary[a.toolName]
        if (custom != null) {
            custom(a)
        } else {
            val rows = rowsOf(a)
            if (rows.isEmpty()) a.preview?.summary?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = colors.onBackground) }
            for ((label, value) in rows) {
                ChangeRow(label, value, MaterialTheme.typography.bodyLarge, labelWeight = 0.34f)
            }
        }
        if (a.started == true) Text(labels.outcomeUnknown, style = MaterialTheme.typography.bodyMedium, color = colors.muted)
        if (a.input != null) {
            Text(
                labels.exactValues,
                style = MaterialTheme.typography.labelLarge,
                color = colors.accent,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { exact = !exact }
                    .padding(vertical = 14.dp),
            )
            if (exact) ExactValues(a.input!!)
        }
    }
    HorizontalDivider(color = colors.outline)
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = { actions.decide(listOf(Decision(a.approvalId, approved = false))) },
            enabled = enabled,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            shape = GhuriChatTheme.shapes.button,
        ) { Text(labels.cancel, color = colors.onBackground) }
        Button(
            onClick = { actions.decide(listOf(Decision(a.approvalId, approved = true))) },
            enabled = enabled,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            shape = GhuriChatTheme.shapes.button,
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
        ) { Text(labels.confirm) }
    }
    if (a.allowable == true) {
        val shape = RoundedCornerShape(12.dp)
        Column(
            Modifier
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                .fillMaxWidth()
                .clip(shape)
                .border(1.dp, colors.outline, shape)
                .clickable(enabled = enabled, role = Role.Button) {
                    actions.decide(listOf(Decision(a.approvalId, approved = true, allowForConversation = true)))
                }
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.VerifiedUser, null, Modifier.size(20.dp), tint = colors.success)
                Spacer(Modifier.width(8.dp))
                Text(labels.allowChoice, style = MaterialTheme.typography.titleSmall, color = colors.onBackground)
            }
            Spacer(Modifier.size(4.dp))
            Text(labels.allowHint(listOf(titleOf(a)), false), style = MaterialTheme.typography.bodyMedium, color = colors.muted)
        }
    }
}

@Composable
private fun ExactValues(input: JsonElement) {
    val colors = GhuriChatTheme.colors
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.composer)
            .horizontalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        SelectionContainer {
            Text(
                pretty.encodeToString(JsonElement.serializer(), input),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.onBackground,
            )
        }
    }
}

@Composable
private fun ManyChanges(pending: List<PendingApproval>, labels: Labels, actions: GhuriChatActions, enabled: Boolean) {
    val colors = GhuriChatTheme.colors
    // Unticked = cancelled. Kept by id across rotation.
    var unticked by rememberSaveable(pending.map { it.approvalId }) { mutableStateOf(listOf<String>()) }
    val groups = pending.groupBy { it.toolName }
    val tickedCount = pending.count { it.approvalId !in unticked }
    CardHeader(labels.changes(pending.size), labels)
    for ((tool, items) in groups) {
        GroupBlock(tool, items, labels, unticked, enabled) { unticked = it }
    }
    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            // Only the changes this card drew, never whatever else is waiting by the time of the tap.
            onClick = { actions.decide(pending.map { Decision(it.approvalId, approved = false) }) },
            enabled = enabled,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            shape = GhuriChatTheme.shapes.button,
        ) { Text(labels.cancelAll, color = colors.onBackground) }
        Button(
            onClick = { actions.decide(pending.map { Decision(it.approvalId, approved = it.approvalId !in unticked) }) },
            enabled = enabled && tickedCount > 0,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            shape = GhuriChatTheme.shapes.button,
            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
        ) { Text(labels.confirmN(tickedCount)) }
    }
    Text(
        labels.unticked,
        style = MaterialTheme.typography.bodySmall,
        color = colors.muted,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
    )
}

@Composable
private fun GroupBlock(
    tool: String,
    items: List<PendingApproval>,
    labels: Labels,
    unticked: List<String>,
    enabled: Boolean,
    onChange: (List<String>) -> Unit,
) {
    val colors = GhuriChatTheme.colors
    var all by rememberSaveable(tool) { mutableStateOf(false) }
    val ticked = items.count { it.approvalId !in unticked }
    val ids = items.map { it.approvalId }
    val groupState = when (ticked) {
        items.size -> ToggleableState.On
        0 -> ToggleableState.Off
        else -> ToggleableState.Indeterminate
    }
    val checkColors = CheckboxDefaults.colors(checkedColor = colors.accent, uncheckedColor = colors.muted, checkmarkColor = colors.onAccent)
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.composer.copy(alpha = 0.5f))
            .padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TriStateCheckbox(
            state = groupState,
            onClick = { onChange(if (groupState == ToggleableState.On) (unticked + ids).distinct() else unticked - ids.toSet()) },
            enabled = enabled,
            colors = checkColors,
            modifier = Modifier.semantics { contentDescription = titleOf(items.first()) },
        )
        Text(
            "${titleOf(items.first())} · ${items.size}",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = colors.onBackground,
            modifier = Modifier.weight(1f),
        )
        Text(labels.many.ticked(ticked, items.size), style = MaterialTheme.typography.bodySmall, color = colors.muted)
    }
    val shown = if (all || items.size <= FOLDED + 1) items else items.take(FOLDED)
    // Lines opened to their exact values: nothing that will be sent is summarised away.
    var opened by rememberSaveable(tool) { mutableStateOf(listOf<String>()) }
    for (a in shown) {
        val on = a.approvalId !in unticked
        val open = a.approvalId in opened
        Row(Modifier.fillMaxWidth().padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // The line ticks, not only the box: a bigger target, read as one checkbox.
            Row(
                Modifier
                    .weight(1f)
                    .toggleable(value = on, enabled = enabled, role = Role.Checkbox) {
                        onChange(if (it) unticked - a.approvalId else unticked + a.approvalId)
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = on, onCheckedChange = null, enabled = enabled, colors = checkColors, modifier = Modifier.padding(12.dp))
                Text(
                    a.preview?.summary?.takeIf { it.isNotBlank() } ?: titleOf(a),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (on) colors.onBackground else colors.muted,
                    modifier = Modifier.weight(1f),
                )
                rowsOf(a).firstOrNull()?.let { (_, value) ->
                    Text(
                        value.substringBefore('\n'),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp).widthIn(max = 140.dp),
                    )
                }
            }
            IconButton(
                onClick = { opened = if (open) opened - a.approvalId else opened + a.approvalId },
                modifier = Modifier.semantics { stateDescription = if (open) labels.showLess else labels.showMore },
            ) {
                Icon(
                    if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = labels.many.details,
                    tint = colors.muted,
                )
            }
        }
        if (open) LineDetails(a, labels)
    }
    if (items.size > FOLDED + 1) {
        Text(
            if (all) labels.many.showFewer else labels.many.showAll(items.size),
            style = MaterialTheme.typography.labelLarge,
            color = colors.accent,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { all = !all }
                .padding(PaddingValues(horizontal = 16.dp, vertical = 14.dp)),
        )
    }
}

/** An opened line of the compact list: every change the product described, then exactly what will be sent. */
@Composable
private fun LineDetails(a: PendingApproval, labels: Labels) {
    val colors = GhuriChatTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(start = 60.dp, end = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for ((label, value) in rowsOf(a)) {
            ChangeRow(label, value, MaterialTheme.typography.bodyMedium, labelWeight = 0.4f)
        }
        a.input?.let { input ->
            Text(labels.exactValues, style = MaterialTheme.typography.labelLarge, color = colors.muted, modifier = Modifier.padding(top = 4.dp))
            ExactValues(input)
        }
    }
}
