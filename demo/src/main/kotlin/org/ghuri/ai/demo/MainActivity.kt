// The demo: sign in to GoGarageBD with your own number and SMS code, pick a garage, and chat. Everything is in
// memory: closing the app signs out.
package org.ghuri.ai.demo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import org.ghuri.ai.chat.AttachmentLimits
import org.ghuri.ai.chat.ChatState
import org.ghuri.ai.chat.ConversationList
import org.ghuri.ai.chat.Decision
import org.ghuri.ai.chat.GhuriChat
import org.ghuri.ai.chat.GhuriChatConfig
import org.ghuri.ai.chat.LocalWord
import org.ghuri.ai.chat.PhotoSource
import org.ghuri.ai.chat.PlaceWords
import org.ghuri.ai.chat.labelsFor
import org.ghuri.ai.chat.compose.GhuriChatActions
import org.ghuri.ai.chat.compose.GhuriChatContent
import org.ghuri.ai.chat.compose.GhuriChatScreen
import org.ghuri.ai.chat.compose.GhuriChatSlots
import org.ghuri.ai.chat.compose.GhuriChatWords
import org.ghuri.ai.chat.compose.Starter

/** GoGarageBD's words for its place and main screen (docs/mobile-client.md, section 6). */
val GoGarageWords = PlaceWords(place = LocalWord("garage", "গ্যারেজ"), screen = LocalWord("app", "অ্যাপ"))

/** The demo's state, kept across rotation. Tokens and the chat live here, in memory only. */
class DemoModel : ViewModel() {
    val api = GoGarage()
    var language by mutableStateOf("en")
        private set
    var me by mutableStateOf<Me?>(null)
    var garage by mutableStateOf<Membership?>(null)
    var chat by mutableStateOf<GhuriChat?>(null)
        private set
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var codeSent by mutableStateOf(false)

    /** What is being typed on the sign-in screen: in memory only, cleared once used. */
    var phone by mutableStateOf("")
    var code by mutableStateOf("")

    /** The chat screen drawn from an empty state, with no sign-in and nothing sent (for a first look). */
    var preview by mutableStateOf(false)

    fun switchLanguage(lang: String) {
        language = lang
        api.language = lang
    }

    private fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                block()
            } catch (e: GoGarageException) {
                error = e.detail ?: if (e.status == 0) t(language, "offline") else t(language, "failed")
            } catch (e: Exception) {
                error = t(language, "failed")
            } finally {
                busy = false
            }
        }
    }

    fun requestCode(phone: String) = run {
        api.requestCode(phone)
        codeSent = true
    }

    fun verify(phone: String, code: String) = run {
        val user = api.verify(phone, code)
        this.code = ""
        me = user
        if (user.memberships.size == 1) open(user.memberships.single())
    }

    fun open(m: Membership) {
        chat?.close()
        garage = m
        chat = GhuriChat(
            GhuriChatConfig(apiUrl = "https://ai.ghuri.org", locale = language, words = GoGarageWords),
            sessions = api.sessions(m.garageId),
        )
    }

    fun signOut() {
        val c = chat
        viewModelScope.launch {
            // Ends the Ghuri AI session through GoGarageBD, then the sign-in (which ends any other sessions too).
            runCatching { c?.end() }
            c?.close()
            api.signOut()
        }
        chat = null
        garage = null
        me = null
        codeSent = false
        phone = ""
        code = ""
    }

    override fun onCleared() {
        chat?.close()
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { DemoApp() }
    }
}

/** Ghuri's default accent, as in the mockups (an app sets its own). */
private val LightColors = lightColorScheme(
    primary = Color(0xFF9B1B30),
    onPrimary = Color.White,
    surface = Color.White,
    background = Color.White,
    surfaceContainerHigh = Color(0xFFF1F1F3),
    surfaceContainer = Color(0xFFF6F6F7),
    secondaryContainer = Color(0xFFF6E3E6),
    onSecondaryContainer = Color(0xFF5C0F1C),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFFD23B53),
    onPrimary = Color.White,
    surface = Color(0xFF161618),
    background = Color(0xFF161618),
    surfaceContainerHigh = Color(0xFF2A2A2D),
    surfaceContainer = Color(0xFF1F1F22),
    secondaryContainer = Color(0xFF4A2229),
    onSecondaryContainer = Color(0xFFFFD9DE),
)

@Composable
fun DemoApp(model: DemoModel = viewModel()) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            val chat = model.chat
            val me = model.me
            when {
                model.preview -> PreviewPage(model)
                chat != null -> ChatPage(model, chat)
                me != null -> GaragePicker(model, me)
                else -> SignIn(model)
            }
        }
    }
}

@Composable
private fun LanguageSwitch(model: DemoModel) {
    SingleChoiceSegmentedButtonRow {
        listOf("en" to "English", "bn" to "বাংলা").forEachIndexed { i, (code, name) ->
            SegmentedButton(
                selected = model.language == code,
                onClick = { model.switchLanguage(code) },
                shape = SegmentedButtonDefaults.itemShape(i, 2),
            ) { Text(name) }
        }
    }
}

@Composable
private fun SignIn(model: DemoModel) {
    val lang = model.language
    // The number and the SMS code live in the ViewModel (memory only), never in saved instance state, which the
    // system may write to disk.
    var phone by model::phone
    var code by model::code
    Column(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { LanguageSwitch(model) }
        Spacer(Modifier.size(24.dp))
        Text(t(lang, "title"), style = MaterialTheme.typography.headlineMedium)
        Text(t(lang, "intro"), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = phone,
            onValueChange = { phone = it },
            label = { Text(t(lang, "phone")) },
            singleLine = true,
            enabled = !model.codeSent && !model.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth(),
        )
        if (model.codeSent) {
            OutlinedTextField(
                value = code,
                onValueChange = { if (it.length <= 6) code = it.filter(Char::isDigit) },
                label = { Text(t(lang, "code")) },
                singleLine = true,
                enabled = !model.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        model.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (model.codeSent) {
                Button(onClick = { model.verify(phone, code) }, enabled = code.length >= 4 && !model.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(t(lang, "signIn"))
                }
                TextButton(onClick = {
                    model.codeSent = false
                    code = ""
                }, modifier = Modifier.heightIn(min = 48.dp)) { Text(t(lang, "changeNumber")) }
            } else {
                Button(onClick = { model.requestCode(phone) }, enabled = phone.isNotBlank() && !model.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(t(lang, "sendCode"))
                }
            }
            if (model.busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        Text(t(lang, "memory"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { model.preview = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(t(lang, "preview")) }
    }
}

/** Level 4 in small: the screen drawn from a ChatState the app holds. Nothing here reaches a server. */
@Composable
private fun PreviewPage(model: DemoModel) {
    val lang = model.language
    BackHandler { model.preview = false }
    GhuriChatContent(
        state = ChatState(),
        labels = labelsFor(lang, GoGarageWords),
        actions = NothingSent,
        words = GhuriChatWords(title = "Ghuri AI", subtitle = t(lang, "previewSubtitle"), emptyText = t(lang, "emptyText"), starters = starters(lang)),
        onBack = { model.preview = false },
    )
}

/** The preview's actions: nothing is sent anywhere. */
private object NothingSent : GhuriChatActions {
    override fun send(text: String) {}
    override fun decide(decisions: List<Decision>) {}
    override fun approveAll(allowForConversation: Boolean) {}
    override fun rejectAll() {}
    override fun revokeAllowance(toolName: String) {}
    override fun stop() {}
    override fun retry() {}
    override fun dismissProblem() {}
    override fun reload() {}
    override fun resumeAfterPause() {}
    override fun newConversation() {}
    override fun continueConversation() {}
    override fun openConversation(id: String) {}
    override suspend fun listConversations(limit: Int, offset: Int) = ConversationList(0, emptyList())
    override suspend fun addPhotos(photos: List<PhotoSource>): List<String> = emptyList()
    override fun removeUpload(id: String) {}
    override fun retryUpload(id: String) {}
    override fun attachmentLimits(): AttachmentLimits? = null
}

@Composable
private fun GaragePicker(model: DemoModel, me: Me) {
    val lang = model.language
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(t(lang, "pickGarage"), style = MaterialTheme.typography.headlineSmall)
        if (me.memberships.isEmpty()) Text(t(lang, "noGarage"), style = MaterialTheme.typography.bodyLarge)
        for (m in me.memberships) {
            OutlinedButton(onClick = { model.open(m) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(m.garageName) }
        }
        TextButton(onClick = model::signOut) { Text(t(lang, "signOut")) }
    }
}

@Composable
private fun ChatPage(model: DemoModel, chat: GhuriChat) {
    val lang = model.language
    val bn = lang == "bn"
    GhuriChatScreen(
        chat = chat,
        labels = labelsFor(lang, GoGarageWords),
        words = GhuriChatWords(
            title = "Ghuri AI",
            subtitle = model.garage?.garageName,
            emptyText = t(lang, "emptyText"),
            starters = starters(lang),
        ),
        slots = GhuriChatSlots(
            topBarActions = {
                TextButton(onClick = { model.switchLanguage(if (bn) "en" else "bn") }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (bn) "EN" else "বাং")
                }
                IconButton(onClick = model::signOut) {
                    Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = t(lang, "signOut"))
                }
            },
            signedOutAction = { Button(onClick = model::signOut) { Text(t(lang, "signIn")) } },
        ),
    )
}

private fun starters(lang: String): List<Starter> = if (lang == "bn") {
    listOf(
        Starter("আজ কোন কাজগুলো এখনো খোলা?", Icons.Outlined.Build),
        Starter("কোন পার্টস কমে যাচ্ছে?", Icons.Outlined.Inventory2),
        Starter("এই মাসের বাকি ইনভয়েস", Icons.AutoMirrored.Outlined.ReceiptLong),
        Starter("একজন কাস্টমারের সার্ভিস বুক করুন", Icons.Outlined.DirectionsCar),
    )
} else {
    listOf(
        Starter("Which jobs are still open today?", Icons.Outlined.Build),
        Starter("Which parts are running low?", Icons.Outlined.Inventory2),
        Starter("Unpaid invoices this month", Icons.AutoMirrored.Outlined.ReceiptLong),
        Starter("Book a service for a customer", Icons.Outlined.DirectionsCar),
    )
}

private val WORDS = mapOf(
    "title" to ("Ghuri AI demo" to "Ghuri AI ডেমো"),
    "intro" to ("Sign in to GoGarageBD with your phone number. We'll send you a code by SMS." to
        "ফোন নম্বর দিয়ে GoGarageBD-তে সাইন ইন করুন। আমরা SMS-এ একটি কোড পাঠাব।"),
    "phone" to ("Phone number" to "ফোন নম্বর"),
    "code" to ("Code from the SMS" to "SMS-এর কোড"),
    "sendCode" to ("Send code" to "কোড পাঠান"),
    "signIn" to ("Sign in" to "সাইন ইন"),
    "changeNumber" to ("Change number" to "নম্বর বদলান"),
    "signOut" to ("Sign out" to "সাইন আউট"),
    "memory" to ("Your sign-in is kept in memory only: closing the app signs you out." to
        "আপনার সাইন ইন শুধু মেমোরিতে থাকে: অ্যাপ বন্ধ করলে সাইন আউট হয়ে যাবেন।"),
    "pickGarage" to ("Choose a garage" to "গ্যারেজ বেছে নিন"),
    "noGarage" to ("This number is not in any garage yet." to "এই নম্বর এখনো কোনো গ্যারেজে নেই।"),
    "emptyText" to ("Ask about jobs, parts, customers and invoices." to "কাজ, পার্টস, কাস্টমার আর ইনভয়েস নিয়ে জিজ্ঞেস করুন।"),
    "offline" to ("Couldn't reach GoGarageBD. Check your connection." to "GoGarageBD-তে পৌঁছানো যায়নি। ইন্টারনেট সংযোগ দেখুন।"),
    "preview" to ("Look at the chat screen first (no sign-in, nothing is sent)" to "আগে চ্যাট স্ক্রিন দেখুন (সাইন ইন ছাড়া, কিছুই পাঠানো হয় না)"),
    "previewSubtitle" to ("Preview · nothing is sent" to "প্রিভিউ · কিছুই পাঠানো হয় না"),
    "failed" to ("Something went wrong. Please try again." to "কিছু একটা ভুল হয়েছে। আবার চেষ্টা করুন।"),
)

fun t(lang: String, key: String): String = WORDS.getValue(key).let { if (lang == "bn") it.second else it.first }
