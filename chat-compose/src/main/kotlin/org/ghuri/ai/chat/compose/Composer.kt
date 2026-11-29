// The bottom of the screen: tools allowed for this conversation, the photos being added, the message field with
// Send (or Stop while a reply is written), and the footer.
package org.ghuri.ai.chat.compose

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ghuri.ai.chat.ChatState
import org.ghuri.ai.chat.ChatStatus
import org.ghuri.ai.chat.Labels
import org.ghuri.ai.chat.PhotoSource
import org.ghuri.ai.chat.ProblemCode
import org.ghuri.ai.chat.Upload
import org.ghuri.ai.chat.UploadError
import org.ghuri.ai.chat.UploadStatus

@Composable
internal fun Composer(state: ChatState, labels: Labels, actions: GhuriChatActions) {
    val colors = GhuriChatTheme.colors
    var draft by rememberSaveable { mutableStateOf("") }
    val thumbs = remember { mutableStateMapOf<String, ImageBitmap>() }
    val writable = canWrite(state)
    val busy = state.status == ChatStatus.Sending || state.status == ChatStatus.Streaming
    val limits = if (state.canAttach) actions.attachmentLimits() else null
    val ready = state.uploads.any { it.status == UploadStatus.Ready }
    val pendingUpload = state.uploads.any { it.status == UploadStatus.Preparing || it.status == UploadStatus.Uploading }
    val failedUpload = state.uploads.any { it.status == UploadStatus.Failed && it.error == UploadError.Upload }
    // Selections go only with words, and only where the conversation takes them.
    val selectionsOk = state.selections.isEmpty() || (draft.isNotBlank() && state.canSelect)
    val canSend = writable && !busy && (draft.isNotBlank() || ready) && !pendingUpload && !failedUpload && selectionsOk
    // Refused photos or selections, a full conversation, a paused assistant: nothing was sent, so the words come back.
    var unsent by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.status, state.problem) {
        if (state.status == ChatStatus.Streaming) unsent = null
        val text = unsent
        if (text != null && state.status == ChatStatus.Idle && state.problem?.code in GIVE_BACK) {
            if (draft.isEmpty()) draft = text
            unsent = null
        }
    }

    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    fun take(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val picked = withContext(Dispatchers.IO) { uris.mapNotNull { readPhoto(context.contentResolver, it) } }
            val ids = actions.addPhotos(picked.map { it.first })
            ids.zip(picked).forEach { (id, p) -> p.second?.let { thumbs[id] = it } }
        }
    }
    // How many more fit. The multiple picker needs at least 2; with room for one, the single picker is used. The core
    // still checks the count, and refuses any photo over it as "Too many".
    val room = ((limits?.maxCount ?: 0) - state.uploads.size).coerceAtLeast(1)
    val pickMany = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(maxOf(2, room))) { take(it) }
    val pickOne = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> take(listOfNotNull(uri)) }
    val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)

    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)) {
        for (a in state.allowances) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.VerifiedUser, null, Modifier.size(18.dp), tint = colors.success)
                Spacer(Modifier.width(8.dp))
                Text(
                    labels.allowanceBar(a.title?.takeIf { it.isNotBlank() } ?: a.toolName),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.muted,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { actions.revokeAllowance(a.toolName) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(labels.askEveryTime, color = colors.accent)
                }
            }
        }
        ComposerSelections(state, hasWords = draft.isNotBlank(), labels = labels, actions = actions)
        if (state.uploads.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .clip(GhuriChatTheme.shapes.card)
                    .background(colors.composer)
                    .padding(12.dp),
            ) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (u in state.uploads) UploadTile(u, thumbs[u.id], labels, actions)
                }
                limits?.let {
                    Spacer(Modifier.size(8.dp))
                    Text(
                        labels.photosLimit(it.maxCount, (it.maxBytes / (1024 * 1024)).toInt()),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.muted,
                    )
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clip(GhuriChatTheme.shapes.composer)
                .background(colors.composer)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (limits != null) {
                IconButton(
                    onClick = { if (room == 1) pickOne.launch(request) else pickMany.launch(request) },
                    enabled = writable && state.uploads.size < limits.maxCount,
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = labels.attachPhoto, tint = colors.onBackground.copy(alpha = if (writable) 1f else 0.38f))
                }
            } else {
                Spacer(Modifier.width(16.dp))
            }
            val placeholder = when {
                state.full -> labels.full.placeholder
                state.paused -> labels.pausedPlaceholder
                else -> labels.placeholder
            }
            Box(Modifier.weight(1f).padding(vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    enabled = writable,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onBackground),
                    cursorBrush = SolidColor(colors.accent),
                    maxLines = 6,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(GhuriChatTags.COMPOSER)
                        .semantics { contentDescription = placeholder },
                    decorationBox = { inner ->
                        if (draft.isEmpty()) {
                            Text(
                                placeholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.muted.copy(alpha = if (writable) 1f else 0.6f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    },
                )
            }
            if (busy) {
                RoundButton(labels.stop, Modifier.testTag(GhuriChatTags.STOP), enabled = true, onClick = actions::stop) {
                    Icon(Icons.Rounded.Stop, null, Modifier.size(20.dp))
                }
            } else {
                RoundButton(labels.send, Modifier.testTag(GhuriChatTags.SEND), enabled = canSend, onClick = {
                    // Sent: the keyboard goes, so the reply can be seen (as on iOS).
                    focusManager.clearFocus()
                    actions.send(draft)
                    unsent = draft
                    draft = ""
                }) {
                    Icon(Icons.Outlined.ArrowUpward, null, Modifier.size(22.dp))
                }
            }
        }
        val footer = when {
            state.pendingApprovals.isNotEmpty() -> labels.newMessageCancels
            state.allowances.isNotEmpty() -> labels.footerAllowed
            else -> labels.footer
        }
        Text(
            footer,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            color = colors.muted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
    }
}

/** Problems after which nothing was sent, and the words go back to the composer (as the widget does). */
private val GIVE_BACK = setOf(ProblemCode.PhotosRefused, ProblemCode.SelectionsRefused, ProblemCode.ConversationFull, ProblemCode.Paused)

@Composable
private fun RoundButton(
    description: String,
    modifier: Modifier,
    enabled: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val colors = GhuriChatTheme.colors
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(if (enabled) colors.accent else colors.accent.copy(alpha = 0.3f)),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.material3.LocalContentColor provides colors.onAccent,
            ) { icon() }
        }
    }
}

@Composable
private fun UploadTile(u: Upload, thumb: ImageBitmap?, labels: Labels, actions: GhuriChatActions) {
    val colors = GhuriChatTheme.colors
    val shape = GhuriChatTheme.shapes.photo
    val failed = u.status == UploadStatus.Failed
    Box(Modifier.size(width = 80.dp, height = 80.dp)) {
        Box(
            Modifier
                .padding(top = 8.dp, end = 8.dp)
                .size(72.dp)
                .clip(shape)
                .background(if (failed) colors.dangerContainer else colors.background)
                .then(if (failed) Modifier.border(1.dp, colors.dangerBorder, shape) else Modifier)
                .then(
                    if (failed && u.error == UploadError.Upload) {
                        Modifier.clickable(role = Role.Button, onClickLabel = labels.retryPhoto) { actions.retryUpload(u.id) }
                    } else {
                        Modifier
                    },
                )
                .semantics(mergeDescendants = true) { contentDescription = if (failed) labels.photoProblem[u.error ?: UploadError.Upload] else u.name },
            contentAlignment = Alignment.Center,
        ) {
            if (failed) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(4.dp)) {
                    if (u.error == UploadError.Upload) Icon(Icons.Outlined.Refresh, null, Modifier.size(20.dp), tint = colors.danger)
                    Text(
                        labels.photoProblem[u.error ?: UploadError.Upload],
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.danger,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                    )
                }
            } else {
                PictureBox(thumb, u.name, Modifier.fillMaxSize().alpha(if (u.status == UploadStatus.Ready) 1f else 0.5f), null)
                if (u.status != UploadStatus.Ready) {
                    if (u.status == UploadStatus.Uploading && u.progress > 0.0) {
                        CircularProgressIndicator(progress = { u.progress.toFloat() }, modifier = Modifier.size(24.dp), color = colors.accent, strokeWidth = 3.dp)
                    } else {
                        CircularProgressIndicator(Modifier.size(24.dp), color = colors.accent, strokeWidth = 3.dp)
                    }
                }
            }
        }
        if (u.status == UploadStatus.Ready || failed) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { actions.removeUpload(u.id) }
                    .semantics { contentDescription = labels.removePhoto },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(24.dp).clip(CircleShape).background(colors.onBackground.copy(alpha = 0.75f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Close, null, Modifier.size(16.dp), tint = colors.background)
                }
            }
        }
    }
}

/** A picked photo's bytes for the core (which scales it and drops its metadata), and a small preview for the tray. */
private fun readPhoto(resolver: ContentResolver, uri: Uri): Pair<PhotoSource, ImageBitmap?>? = try {
    val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
    val type = resolver.getType(uri) ?: "image/jpeg"
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    } ?: "photo"
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 192) sample *= 2
    val preview = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    PhotoSource(bytes, name, type) to preview?.asImageBitmap()
} catch (_: Exception) {
    null
}
