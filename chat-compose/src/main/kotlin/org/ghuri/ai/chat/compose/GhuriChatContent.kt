// The chat screen drawn from a ChatState: the top bar, the conversation (or the empty state), the composer, and the
// conversation list. Stateless apart from what the screen itself remembers (the draft, the list being open).
package org.ghuri.ai.chat.compose

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.ghuri.ai.chat.ChatState
import org.ghuri.ai.chat.ChatStatus
import org.ghuri.ai.chat.Labels
import org.ghuri.ai.chat.ProblemCode
import org.ghuri.ai.chat.Role
import org.ghuri.ai.chat.TextPart

/** Test tags of the screen's parts, for apps' own UI tests. */
public object GhuriChatTags {
    public const val COMPOSER: String = "ghuri-composer"
    public const val SEND: String = "ghuri-send"
    public const val STOP: String = "ghuri-stop"
    public const val MESSAGES: String = "ghuri-messages"
    public const val CONFIRM_CARD: String = "ghuri-confirm-card"
    public const val PROBLEM: String = "ghuri-problem"
    public const val CONVERSATIONS: String = "ghuri-conversations"
    /** The selections waiting above the composer. */
    public const val SELECTIONS: String = "ghuri-selections"
}

/**
 * The chat screen for [state], with [actions] for what the user does. [GhuriChatScreen] calls it with a chat's state;
 * an app that keeps the state elsewhere (or a test) calls it directly. [conversationTitle] is the open
 * conversation's title when known.
 */
@Composable
public fun GhuriChatContent(
    state: ChatState,
    labels: Labels,
    actions: GhuriChatActions,
    modifier: Modifier = Modifier,
    words: GhuriChatWords = GhuriChatWords(),
    slots: GhuriChatSlots = GhuriChatSlots(),
    screenWords: ScreenWords = ScreenWords.matching(labels),
    conversationTitle: String? = null,
    onBack: (() -> Unit)? = null,
) {
    var listOpen by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = listOpen) { listOpen = false }
    val colors = GhuriChatTheme.colors
    Box(
        modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        if (listOpen) {
            ConversationList(
                labels = labels,
                screenWords = screenWords,
                actions = actions,
                currentId = state.conversationId,
                onClose = { listOpen = false },
                onOpen = { id ->
                    listOpen = false
                    if (id != state.conversationId) actions.openConversation(id)
                },
                onNew = {
                    listOpen = false
                    actions.newConversation()
                },
            )
        } else {
            ChatPane(state, labels, actions, words, slots, screenWords, conversationTitle, onBack, onHistory = { listOpen = true })
        }
    }
}

@Composable
private fun ChatPane(
    state: ChatState,
    labels: Labels,
    actions: GhuriChatActions,
    words: GhuriChatWords,
    slots: GhuriChatSlots,
    screenWords: ScreenWords,
    conversationTitle: String?,
    onBack: (() -> Unit)?,
    onHistory: () -> Unit,
) {
    val colors = GhuriChatTheme.colors
    val open = state.conversationId != null || state.messages.isNotEmpty() || state.continuedFrom != null
    Column(Modifier.fillMaxSize()) {
        TopBar(
            title = if (open) conversationTitle ?: words.title else words.title,
            subtitle = if (open && conversationTitle != null) {
                listOfNotNull(words.title, words.subtitle).joinToString(" · ")
            } else {
                words.subtitle
            },
            labels = labels,
            screenWords = screenWords,
            onBack = onBack,
            onHistory = onHistory,
            onNew = actions::newConversation,
            extra = slots.topBarActions,
        )
        if (open) HorizontalDivider(color = colors.outline)
        val focus = LocalFocusManager.current
        // A tap on the messages closes the keyboard (buttons there still work: they take their own taps).
        Box(Modifier.weight(1f).fillMaxWidth().pointerInput(Unit) { detectTapGestures { focus.clearFocus() } }) {
            when {
                state.status == ChatStatus.Loading && state.messages.isEmpty() -> Loading(labels)
                !open -> EmptyState(state, labels, actions, words, slots)
                else -> Conversation(state, labels, actions, slots)
            }
        }
        Composer(state, labels, actions)
    }
}

@Composable
private fun TopBar(
    title: String,
    subtitle: String?,
    labels: Labels,
    screenWords: ScreenWords,
    onBack: (() -> Unit)?,
    onHistory: () -> Unit,
    onNew: () -> Unit,
    extra: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)?,
) {
    val colors = GhuriChatTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = screenWords.back, tint = colors.onBackground)
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f).padding(start = 4.dp).semantics(mergeDescendants = true) { heading() }) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onHistory) {
            Icon(Icons.Outlined.History, contentDescription = labels.history, tint = colors.onBackground)
        }
        IconButton(onClick = onNew) {
            Icon(EditSquare, contentDescription = labels.newChat, tint = colors.onBackground)
        }
        extra?.invoke(this)
    }
}

@Composable
private fun Loading(labels: Labels) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(Modifier.size(28.dp), color = GhuriChatTheme.colors.accent, strokeWidth = 3.dp)
        Spacer(Modifier.size(12.dp))
        Text(labels.loading, color = GhuriChatTheme.colors.muted, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun EmptyState(
    state: ChatState,
    labels: Labels,
    actions: GhuriChatActions,
    words: GhuriChatWords,
    slots: GhuriChatSlots,
) {
    val colors = GhuriChatTheme.colors
    val canSend = canWrite(state)
    val scroll = rememberScrollState()
    val focus = LocalFocusManager.current
    LaunchedEffect(scroll) {
        scroll.interactionSource.interactions.collect { if (it is DragInteraction.Start) focus.clearFocus() }
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .pointerInput(Unit) { detectTapGestures { focus.clearFocus() } }
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            (slots.emptyMark ?: { GhuriMark(Modifier.size(56.dp)) })()
        }
        Spacer(Modifier.size(20.dp))
        Text(
            labels.emptyTitle,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Medium,
            color = colors.onBackground,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        words.emptyText?.let {
            Spacer(Modifier.size(8.dp))
            Text(it, style = MaterialTheme.typography.bodyLarge, color = colors.muted, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.size(20.dp))
        for (starter in words.starters) {
            StarterButton(starter, enabled = canSend) { actions.send(starter.text) }
            Spacer(Modifier.size(10.dp))
        }
        state.problem?.let {
            Spacer(Modifier.size(8.dp))
            ProblemCard(it, state, labels, actions, slots)
        }
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun StarterButton(starter: Starter, enabled: Boolean, onClick: () -> Unit) {
    val colors = GhuriChatTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(GhuriChatTheme.shapes.card)
            .border(1.dp, colors.outline, GhuriChatTheme.shapes.card)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        starter.icon?.let {
            Icon(it, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
        }
        Text(starter.text, style = MaterialTheme.typography.bodyLarge, color = colors.onBackground)
    }
}

/** Ghuri's mark, drawn: a kite in the brand's three colours. */
@Composable
public fun GhuriMark(modifier: Modifier = Modifier) {
    Canvas(modifier.clearAndSetSemantics { }) {
        val w = size.width
        val h = size.height
        val body = Path().apply {
            moveTo(w * 0.36f, h * 0.05f)
            lineTo(w * 0.62f, h * 0.30f)
            lineTo(w * 0.50f, h * 0.48f)
            lineTo(w * 0.66f, h * 0.80f)
            lineTo(w * 0.08f, h * 0.55f)
            close()
        }
        drawPath(body, Color(0xFF8E1B2F))
        val wing = Path().apply {
            moveTo(w * 0.40f, h * 0.10f)
            lineTo(w * 0.92f, h * 0.30f)
            lineTo(w * 0.70f, h * 0.78f)
            lineTo(w * 0.55f, h * 0.48f)
            lineTo(w * 0.67f, h * 0.30f)
            close()
        }
        drawPath(wing, Color(0xFFF04E2A))
        val tail = Path().apply {
            moveTo(w * 0.60f, h * 0.76f)
            lineTo(w * 0.86f, h * 0.98f)
            lineTo(w * 0.52f, h * 0.98f)
            close()
        }
        drawPath(tail, Color(0xFF14915A))
    }
}

/** Whether a message can be written now (not full, paused, read-only or loading). */
internal fun canWrite(state: ChatState): Boolean =
    !state.full && !state.paused && state.continuedIn == null && !state.continuing && state.status != ChatStatus.Loading

@Composable
private fun Conversation(state: ChatState, labels: Labels, actions: GhuriChatActions, slots: GhuriChatSlots) {
    val listState = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    val focus = LocalFocusManager.current
    // The user dragging the messages closes the keyboard; the list following a reply does not.
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) focus.clearFocus() }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { moving -> if (!moving) follow = !listState.canScrollForward }
    }
    val last = state.messages.lastOrNull()
    val lastLength = last?.parts?.sumOf { (it as? TextPart)?.text?.length ?: 1 }?.plus(last.notices.size) ?: 0
    val userCount = state.messages.count { it.role == Role.User }
    LaunchedEffect(userCount) { follow = true }
    val tick = listOf(state.messages.size, lastLength, state.pendingApprovals.size, state.problem?.code, state.full, state.continuing)
    LaunchedEffect(tick) {
        val total = listState.layoutInfo.totalItemsCount
        if (follow && total > 0) {
            listState.scrollToItem(total - 1)
            listState.scrollBy(100_000f)
        }
    }
    val showProblem = state.problem?.takeUnless { it.code == ProblemCode.ConversationFull && state.full }
    LazyColumn(
        Modifier.fillMaxSize().testTag(GhuriChatTags.MESSAGES),
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.continuedFrom?.let { from -> item(key = "continued-from") { ContinuedFromNote(from, labels, actions) } }
        state.handover?.let { handover ->
            item(key = "handover") {
                HandoverCard(handover, labels, carryOn = state.messages.isEmpty() && canWrite(state)) {
                    actions.send(labels.full.carryOnMessage)
                }
            }
        }
        items(state.messages, key = { it.id }) { message ->
            val working = message === last && message.role == Role.Assistant &&
                (state.status == ChatStatus.Sending || state.status == ChatStatus.Streaming)
            MessageView(message, labels, slots, working = working)
        }
        if (state.pendingApprovals.isNotEmpty()) {
            item(key = "approvals") { ApprovalsCard(state.pendingApprovals, labels, actions, slots, enabled = state.status == ChatStatus.AwaitingApproval) }
        }
        when {
            state.continuing -> item(key = "continuing") { ContinuingCard(labels) }
            state.continuedIn != null -> item(key = "continued-in") { ContinuedInCard(state.continuedIn!!, labels, actions) }
            state.full -> item(key = "full") { FullCard(state, labels, actions) }
        }
        showProblem?.let { problem -> item(key = "problem") { ProblemCard(problem, state, labels, actions, slots) } }
    }
}
