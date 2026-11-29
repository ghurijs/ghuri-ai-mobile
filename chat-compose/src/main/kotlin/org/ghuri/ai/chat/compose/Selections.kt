// What the user pointed at on the host's page (GhuriChat.addSelection): chips above the composer, each with a remove
// button, the note under them, the notice when the open conversation cannot take them, and the chips of a sent
// message (without a remove button). As the web widget draws them.
package org.ghuri.ai.chat.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.ghuri.ai.chat.ChatState
import org.ghuri.ai.chat.Labels
import org.ghuri.ai.chat.PageSelection
import org.ghuri.ai.chat.SelectionsPart

private val ChipShape = RoundedCornerShape(10.dp)

/** One chip: the pointer mark and the label, and a remove button when [onRemove] is given (the composer's). */
@Composable
internal fun SelectionChip(selection: PageSelection, labels: Labels, onRemove: (() -> Unit)?) {
    val colors = GhuriChatTheme.colors
    Row(
        Modifier
            .heightIn(min = 40.dp)
            .clip(ChipShape)
            .background(colors.background)
            .border(1.dp, colors.outline, ChipShape)
            .padding(start = 10.dp, end = if (onRemove != null) 0.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.TouchApp, null, Modifier.size(16.dp), tint = colors.accent)
        Spacer(Modifier.width(6.dp))
        Text(
            selection.label,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            // As wide as the row allows; the remove button always stays.
            modifier = Modifier.weight(1f, fill = false).padding(vertical = 8.dp),
        )
        if (onRemove != null) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onRemove)
                    .semantics { contentDescription = "${labels.removeSelection}: ${selection.label}" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Close, null, Modifier.size(16.dp), tint = colors.muted)
            }
        }
    }
}

/**
 * The selections waiting in the composer. In a full conversation only the chips (the full notice says what to do);
 * where the conversation cannot take them, a notice with New conversation; else the note under the chips.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ComposerSelections(state: ChatState, hasWords: Boolean, labels: Labels, actions: GhuriChatActions) {
    if (state.selections.isEmpty()) return
    val colors = GhuriChatTheme.colors
    val blocked = !state.full && !state.canSelect
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(GhuriChatTheme.shapes.card)
            .background(colors.composer)
            .padding(12.dp)
            .testTag(GhuriChatTags.SELECTIONS),
    ) {
        if (blocked) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(18.dp), tint = colors.warningIcon)
                Spacer(Modifier.width(8.dp))
                Text(labels.selectionsNotHere, style = MaterialTheme.typography.bodySmall, color = colors.onBackground, modifier = Modifier.weight(1f))
            }
        }
        FlowRow(
            Modifier.fillMaxWidth().alpha(if (blocked) 0.6f else 1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (s in state.selections) SelectionChip(s.selection, labels) { actions.removeSelection(s.id) }
        }
        when {
            state.full -> {}
            blocked -> Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = actions::newConversation, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(labels.newConversation, color = colors.accent)
                }
            }
            else -> Text(
                if (hasWords) labels.selectionsNote(actions.selectionLimit()) else labels.selectionsNeedWords,
                style = MaterialTheme.typography.bodySmall,
                color = colors.muted,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** What a sent message pointed at, above its words. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SentSelections(part: SelectionsPart, labels: Labels) {
    FlowRow(
        Modifier.padding(start = 48.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (s in part.selections) SelectionChip(s, labels, onRemove = null)
    }
}
