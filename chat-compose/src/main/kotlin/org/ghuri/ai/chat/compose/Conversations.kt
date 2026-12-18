// The conversation list (history): today's and earlier conversations, newest first, with the marks for one that
// continues a full conversation and for a full one that went on elsewhere.
package org.ghuri.ai.chat.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.SubdirectoryArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import org.ghuri.ai.chat.ChatState
import org.ghuri.ai.chat.ConversationSummary
import org.ghuri.ai.chat.GhuriChatException
import org.ghuri.ai.chat.Labels
import org.ghuri.ai.chat.Problem
import org.ghuri.ai.chat.ProblemCode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** The clock the list's "Today" is read from (tests fix it). */
internal val LocalNow = staticCompositionLocalOf<() -> Long> { { System.currentTimeMillis() } }

@OptIn(ExperimentalTime::class)
internal fun millisOf(iso: String): Long? = try {
    Instant.parse(iso).toEpochMilliseconds()
} catch (_: Exception) {
    null
}

private fun sameDay(a: Long, b: Long): Boolean {
    val ca = Calendar.getInstance().apply { timeInMillis = a }
    val cb = Calendar.getInstance().apply { timeInMillis = b }
    return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) && ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
}

@Composable
internal fun ConversationList(
    labels: Labels,
    screenWords: ScreenWords,
    actions: GhuriChatActions,
    currentId: String?,
    onClose: () -> Unit,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
) {
    val colors = GhuriChatTheme.colors
    var items by remember { mutableStateOf<List<ConversationSummary>>(emptyList()) }
    var total by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var problem by remember { mutableStateOf<Problem?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()

    suspend fun load(offset: Int) {
        loading = true
        try {
            val page = actions.listConversations(LIST_PAGE, offset)
            items = if (offset == 0) page.results else (items + page.results).distinctBy { it.id }
            total = page.count
            problem = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: GhuriChatException) {
            problem = e.problem
        } catch (_: Exception) {
            problem = Problem(ProblemCode.Unavailable)
        } finally {
            loading = false
        }
    }

    LaunchedEffect(attempt) { load(0) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }.collect { last ->
            if (last != null && !loading && problem == null && items.size < total && last >= listState.layoutInfo.totalItemsCount - 3) {
                load(items.size)
            }
        }
    }

    val now = LocalNow.current()
    val dateFormat = remember(screenWords) {
        SimpleDateFormat("d MMM yyyy, HH:mm", if (screenWords == ScreenWords.Bangla) Locale("bn", "BD") else Locale.ENGLISH)
    }
    val today = items.filter { c -> millisOf(c.updatedAt)?.let { sameDay(it, now) } == true }
    val earlier = items - today.toSet()

    Box(Modifier.fillMaxSize().testTag(GhuriChatTags.CONVERSATIONS)) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = screenWords.back, tint = colors.onBackground)
                }
                Text(
                    labels.conversations,
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.onBackground,
                    modifier = Modifier.padding(start = 4.dp).semantics { heading() },
                )
            }
            when {
                items.isEmpty() && loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colors.accent)
                }
                items.isEmpty() && problem != null -> Box(Modifier.padding(16.dp)) {
                    ProblemCard(problem!!, ChatState(), labels, RetryList(actions) { attempt++ }, GhuriChatSlots())
                }
                items.isEmpty() -> Text(
                    labels.noConversations,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.muted,
                    modifier = Modifier.padding(24.dp),
                )
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = PaddingValues(bottom = 96.dp),
                ) {
                    if (today.isNotEmpty()) {
                        item(key = "today") { GroupTitle(screenWords.today) }
                        items(today, key = { it.id }) { ConversationRow(it, it.id == currentId, labels, dateFormat) { onOpen(it.id) } }
                    }
                    if (earlier.isNotEmpty()) {
                        item(key = "earlier") { GroupTitle(screenWords.earlier) }
                        items(earlier, key = { it.id }) { ConversationRow(it, it.id == currentId, labels, dateFormat) { onOpen(it.id) } }
                    }
                    if (loading) item(key = "more") {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(24.dp), color = colors.accent, strokeWidth = 2.dp)
                        }
                    }
                }
            }
        }
        ExtendedFloatingActionButton(
            onClick = onNew,
            icon = { Icon(EditSquare, null) },
            text = { Text(labels.newConversation) },
            containerColor = colors.accentContainer,
            contentColor = colors.accent,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        )
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = GhuriChatTheme.colors.muted,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp).semantics { heading() },
    )
}

@Composable
private fun ConversationRow(c: ConversationSummary, current: Boolean, labels: Labels, dateFormat: SimpleDateFormat, onClick: () -> Unit) {
    val colors = GhuriChatTheme.colors
    val date = millisOf(c.updatedAt)?.let { dateFormat.format(Date(it)) } ?: ""
    Column(
        Modifier
            .fillMaxWidth()
            .background(if (current) colors.accentContainer else colors.background)
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { selected = current }
            .heightIn(min = 64.dp)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            c.title.ifBlank { labels.newChat },
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.size(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            when {
                c.continuedIn != null -> {
                    Icon(Icons.Outlined.Inventory2, null, Modifier.size(16.dp), tint = colors.muted)
                    Spacer(Modifier.width(6.dp))
                    Text("${labels.many.fullContinued} · $date", style = MaterialTheme.typography.bodyMedium, color = colors.muted)
                }
                c.continuedFrom != null -> {
                    Icon(Icons.Outlined.SubdirectoryArrowRight, null, Modifier.size(16.dp), tint = colors.accent)
                    Spacer(Modifier.width(4.dp))
                    Text(labels.many.continued, style = MaterialTheme.typography.bodyMedium, color = colors.accent)
                    Text(" · $date", style = MaterialTheme.typography.bodyMedium, color = colors.muted)
                }
                else -> Text(date, style = MaterialTheme.typography.bodyMedium, color = colors.muted)
            }
        }
    }
}

/** The list's own "Try again": loads it again; nothing else of the chat is touched. */
private class RetryList(private val inner: GhuriChatActions, private val again: () -> Unit) : GhuriChatActions by inner {
    override fun retry() = again()
    override fun dismissProblem() = again()
}
