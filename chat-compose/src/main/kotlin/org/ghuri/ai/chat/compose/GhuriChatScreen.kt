// The ready-made chat screen, bound to a GhuriChat. The chat lives in a ViewModel, so rotation keeps it (and a reply
// being written keeps streaming); the screen tells it when the app comes and goes.
package org.ghuri.ai.chat.compose

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.cancel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.ghuri.ai.chat.AttachmentLimits
import org.ghuri.ai.chat.ChatEvent
import org.ghuri.ai.chat.ConversationList
import org.ghuri.ai.chat.Decision
import org.ghuri.ai.chat.GhuriChat
import org.ghuri.ai.chat.Labels
import org.ghuri.ai.chat.PhotoSource
import org.ghuri.ai.chat.SELECTION_MAX

/**
 * What the screen asks of the chat. [GhuriChatScreen] binds it to a [GhuriChat]; tests and apps that drive the
 * screen from elsewhere implement it themselves. Every call returns at once; the work runs on the chat.
 */
public interface GhuriChatActions {
    public fun send(text: String)
    public fun decide(decisions: List<Decision>)
    public fun approveAll(allowForConversation: Boolean = false)
    public fun rejectAll()
    public fun revokeAllowance(toolName: String)
    public fun stop()
    public fun retry()
    public fun dismissProblem()
    public fun reload()
    public fun resumeAfterPause()
    public fun newConversation()
    public fun continueConversation()
    public fun openConversation(id: String)
    public suspend fun listConversations(limit: Int, offset: Int): ConversationList
    /** Returns the uploads' ids, in order. */
    public suspend fun addPhotos(photos: List<PhotoSource>): List<String>
    public fun removeUpload(id: String)
    public fun retryUpload(id: String)
    /** Null: photos are not offered. */
    public fun attachmentLimits(): AttachmentLimits?
    /** Take a selection out of the message being written (its chip's remove button). */
    public fun removeSelection(id: String) {}
    /** Most selections one message may carry here, for the note under the chips. */
    public fun selectionLimit(): Int = SELECTION_MAX
}

/**
 * Binds the screen to [chat]. Actions run in [scope] (a ViewModel's, so they outlive a rotation). It also learns
 * conversation titles, which the core's state does not carry, from the conversation list.
 */
public class GhuriChatController(private val chat: GhuriChat, private val scope: CoroutineScope) : GhuriChatActions {
    private val _titles = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Conversation id → title, from every list the screen loaded. */
    public val titles: StateFlow<Map<String, String>> = _titles.asStateFlow()

    init {
        // A new conversation gets its title from Ghuri AI after its first turn: look it up once a turn ends.
        scope.launch {
            chat.events.collect { event ->
                if (event is ChatEvent.TurnEnd && event.turn.conversationId !in _titles.value) learnTitles(10, 0)
            }
        }
    }

    private suspend fun learnTitles(limit: Int, offset: Int): ConversationList? = try {
        listConversations(limit, offset)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun go(block: suspend GhuriChat.() -> Unit) {
        scope.launch { chat.block() }
    }

    override fun send(text: String): Unit = go { send(text) }
    override fun decide(decisions: List<Decision>): Unit = go { decide(decisions) }
    override fun approveAll(allowForConversation: Boolean): Unit = go { approveAll(allowForConversation) }
    override fun rejectAll(): Unit = go { rejectAll() }
    override fun revokeAllowance(toolName: String): Unit = go { revokeAllowance(toolName) }
    override fun stop(): Unit = go { stop() }
    override fun retry(): Unit = go { retry() }
    override fun dismissProblem(): Unit = go { dismissProblem() }
    override fun reload(): Unit = go { reload() }
    override fun resumeAfterPause(): Unit = go { resumeAfterPause() }
    override fun newConversation(): Unit = go { newConversation() }
    override fun continueConversation(): Unit = go { continueConversation() }
    override fun openConversation(id: String): Unit = go { openConversation(id) }

    override suspend fun listConversations(limit: Int, offset: Int): ConversationList =
        chat.listConversations(limit, offset).also { list ->
            _titles.update { it + list.results.filter { c -> c.title.isNotBlank() }.associate { c -> c.id to c.title } }
        }

    override suspend fun addPhotos(photos: List<PhotoSource>): List<String> = chat.addPhotos(photos)
    override fun removeUpload(id: String): Unit = go { removeUpload(id) }
    override fun retryUpload(id: String): Unit = go { retryUpload(id) }
    override fun attachmentLimits(): AttachmentLimits = chat.attachmentLimits()
    override fun removeSelection(id: String): Unit = go { removeSelection(id) }
    override fun selectionLimit(): Int = chat.selectionLimit()

    /** Whether this controller still works for its chat (false once the screen moved on to another chat). */
    internal val active: Boolean get() = scope.isActive

    internal fun foreground() = go { appForeground() }
    internal fun background() = go { appBackground() }
    internal fun loadCapabilities() = go { loadCapabilities() }
}

/**
 * The controller of the chat a screen shows, in that screen's ViewModel: the same one across a rotation, a new one
 * (and the old one's work stopped) when the screen is given another chat, and none once the screen is gone for good.
 */
internal class ControllerHolder : ViewModel() {
    private var chat: GhuriChat? = null
    private var scope: CoroutineScope? = null
    private var controller: GhuriChatController? = null

    fun controllerFor(chat: GhuriChat): GhuriChatController {
        controller?.takeIf { this.chat === chat }?.let { return it }
        scope?.cancel()
        val parent = viewModelScope.coroutineContext
        val next = CoroutineScope(parent + SupervisorJob(parent[Job]))
        this.chat = chat
        scope = next
        return GhuriChatController(chat, next).also { controller = it }
    }

    /** The screen left for good (not a rotation): stop [chat]'s controller. */
    fun release(chat: GhuriChat) {
        if (this.chat !== chat) return
        scope?.cancel()
        scope = null
        controller = null
        this.chat = null
    }
}

internal class ChatHolder(val chat: GhuriChat) : ViewModel() {
    override fun onCleared() {
        chat.close()
    }
}

/**
 * A [GhuriChat] that survives rotation: made once by [factory] in a ViewModel of the current screen, and closed when
 * that screen is gone for good. [key] tells chats apart (one per signed-in user and garage, for example).
 */
@Composable
public fun rememberGhuriChat(key: String? = null, factory: () -> GhuriChat): GhuriChat {
    val holder: ChatHolder = viewModel(key = "ghuri-chat:${key ?: ""}") { ChatHolder(factory()) }
    return holder.chat
}

/**
 * The ready-made chat: the conversation, the composer and the conversation list, drawn from [chat]'s state.
 *
 * - [labels]: the chat's words (default: the chat's own, in its language). Pass `labelsFor("bn", words)` to switch
 *   language without a new chat.
 * - [words]: the app's title, subtitle and starters (level 2); [slots]: its own cards and buttons (level 3).
 * - [onBack]: the top bar's back arrow (none when null).
 * - [key]: tells two chat screens on one screen apart. Giving the screen another chat stops the work of the one before.
 *
 * Colours, type and shapes come from the app's MaterialTheme; [GhuriChatTheme] overrides them (level 1).
 */
@Composable
public fun GhuriChatScreen(
    chat: GhuriChat,
    modifier: Modifier = Modifier,
    labels: Labels = chat.labels,
    words: GhuriChatWords = GhuriChatWords(),
    slots: GhuriChatSlots = GhuriChatSlots(),
    screenWords: ScreenWords = ScreenWords.matching(labels),
    onBack: (() -> Unit)? = null,
    key: String? = null,
) {
    GhuriChatScreen(chat, modifier, labels, words, slots, screenWords, onBack, key) {}
}

/** [GhuriChatScreen], telling tests which controller it uses. */
@Composable
internal fun GhuriChatScreen(
    chat: GhuriChat,
    modifier: Modifier,
    labels: Labels,
    words: GhuriChatWords,
    slots: GhuriChatSlots,
    screenWords: ScreenWords,
    onBack: (() -> Unit)?,
    key: String?,
    onController: (GhuriChatController) -> Unit,
) {
    val holder: ControllerHolder = viewModel(key = "ghuri-chat-screen:${key ?: ""}") { ControllerHolder() }
    val controller = remember(chat) { holder.controllerFor(chat) }
    onController(controller)
    val state by chat.state.collectAsStateWithLifecycle()
    val titles by controller.titles.collectAsStateWithLifecycle()

    // What the app takes (photos, paused): asked once the chat is shown; this starts the session.
    LaunchedEffect(controller) { controller.loadCapabilities() }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activity = LocalContext.current.findActivity()
    DisposableEffect(lifecycle, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> controller.foreground()
                // A rotation stops the activity too: that is not the app leaving the screen.
                Lifecycle.Event.ON_STOP -> if (activity?.isChangingConfigurations != true) controller.background()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    DisposableEffect(holder, chat) {
        onDispose { if (activity?.isChangingConfigurations != true) holder.release(chat) }
    }

    GhuriChatContent(
        state = state,
        labels = labels,
        actions = controller,
        modifier = modifier,
        words = words,
        slots = slots,
        screenWords = screenWords,
        conversationTitle = state.conversationId?.let { titles[it] },
        onBack = onBack,
    )
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Conversations loaded per page in the list. */
internal const val LIST_PAGE: Int = 30
