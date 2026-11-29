// Levels 2 and 3 of docs/mobile-client.md, section 4: the app's words and content (title, subtitle, starters, the
// empty state's mark), and its own cards for a tool. The chat's own wording stays the core's Labels.
package org.ghuri.ai.chat.compose

import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import org.ghuri.ai.chat.Labels
import org.ghuri.ai.chat.PendingApproval
import org.ghuri.ai.chat.ToolPart
import org.ghuri.ai.chat.labelsFor

/** A suggestion on the empty screen; a tap sends [text]. */
@Immutable
public data class Starter(val text: String, val icon: ImageVector? = null)

/** The app's own words for the chat screen, in the language it shows. */
@Immutable
public data class GhuriChatWords(
    /** The top bar's title before a conversation has one. */
    val title: String = "Ghuri AI",
    /** Under the title: the app's place, e.g. the garage's name. */
    val subtitle: String? = null,
    /** Under "How can I help?" on the empty screen. */
    val emptyText: String? = null,
    val starters: List<Starter> = emptyList(),
)

/**
 * The few words the Android screen needs that are not chat labels (the core's [Labels] has the rest): the back
 * button's description and the conversation list's two groups. [ScreenWords.matching] picks English or Bangla to
 * match the labels.
 */
@Immutable
public data class ScreenWords(
    val back: String,
    val today: String,
    val earlier: String,
    /** The full-screen picture's description. */
    val picture: String,
) {
    public companion object {
        public val English: ScreenWords = ScreenWords(back = "Back", today = "Today", earlier = "Earlier", picture = "Picture")
        public val Bangla: ScreenWords = ScreenWords(back = "ফিরে যান", today = "আজ", earlier = "আগে", picture = "ছবি")

        private val bnSend = labelsFor("bn").send

        /** Bangla when [labels] are the Bangla ones, else English. */
        public fun matching(labels: Labels): ScreenWords = if (labels.send == bnSend) Bangla else English
    }
}

/**
 * The app's own parts of the screen. A card slot replaces only the summary or the result: the core still supplies
 * the exact values, the buttons and the "Needs your OK" frame, so a custom card cannot skip a confirmation.
 */
@Immutable
public class GhuriChatSlots(
    /** The mark above "How can I help?" (default: Ghuri's). */
    public val emptyMark: (@Composable () -> Unit)? = null,
    /** By tool name: the confirm card's summary, in place of the product's list of changes. */
    public val confirmSummary: Map<String, @Composable (PendingApproval) -> Unit> = emptyMap(),
    /** By tool name: drawn under a finished step, e.g. a job card. */
    public val stepResult: Map<String, @Composable (ToolPart) -> Unit> = emptyMap(),
    /** Extra buttons in the top bar, after history and new chat. */
    public val topBarActions: (@Composable RowScope.() -> Unit)? = null,
    /** An action in the "You're signed out" card, e.g. the app's Sign in button. */
    public val signedOutAction: (@Composable () -> Unit)? = null,
)
