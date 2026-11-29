# Ghuri AI for mobile apps

A Kotlin Multiplatform library that puts the Ghuri AI chat in Android and iOS apps. It is the logic of Ghuri AI's web
chat widget, in Kotlin: sessions, API calls, the reply stream, confirmations ("Needs your OK"), history, photos, the
problem codes, the labels in English and Bangla, and the markdown subset. The core draws nothing; the ready-made
Compose screen is `org.ghuri:ai-chat-compose` (below), and SwiftUI screens come later.

**This library is maintained for Ghuri's own products** (GoGarageBD, the Ghuri Commerce merchant app). It is public so
those apps can use it from Maven Central; it is not a general-purpose SDK, and issues or pull requests from outside may
not be answered. Using it needs a Ghuri AI app key, which only Ghuri staff issue, and the key never goes in an app.

Licence: Apache-2.0.

| | |
|---|---|
| Maven | `org.ghuri:ai-chat` (Android, iOS arm64 and simulator arm64, JVM) |
| Package | `org.ghuri.ai.chat` |
| Main class | `GhuriChat` |
| Built with | Kotlin 2.1.21, Ktor client 3.1, kotlinx.serialization, kotlinx.coroutines (nothing else) |
| Android | minSdk 24 |

## Adding it to an app

Until the first release, build it and publish it to your machine's Maven repository:

```bash
./gradlew :chat:publishToMavenLocal
```

Then, in the app's KMP `shared` module (the one its SwiftUI app already uses):

```kotlin
// settings.gradle.kts
dependencyResolutionManagement { repositories { mavenLocal(); google(); mavenCentral() } }

// shared/build.gradle.kts
kotlin {
    sourceSets {
        commonMain.dependencies { api("org.ghuri:ai-chat:0.1.0-SNAPSHOT") }
    }
}
```

`api` so the app's iOS framework exports the chat's types to Swift. An app must not link a second Kotlin framework:
the chat reaches SwiftUI through the app's own one.

## How sessions work

The app never talks to Ghuri AI's session endpoints and never holds an app key. **The app's own backend starts the
sessions**: it calls Ghuri AI's `POST /v1/sessions` with its app key and a short-lived token for the signed-in user,
and gives the phone only the session token (`gas_…`, about an hour). The chat keeps that token in memory only (never
on disk, in the Keychain or in preferences), never logs it and never puts it in a URL.

The app gives the chat a `SessionProvider` that calls its backend:

```kotlin
val chat = GhuriChat(
    GhuriChatConfig(
        apiUrl = "https://ai.ghuri.org",
        locale = "bn",
        words = PlaceWords(place = LocalWord("garage", "গ্যারেজ"), screen = LocalWord("app", "অ্যাপ")),
    ),
    sessions = object : SessionProvider {
        override suspend fun start(): SessionInfo = backend.startAssistantSession()        // POST /api/assistant/sessions/
        override suspend fun refreshUserToken(sessionId: String) = backend.refreshAssistant(sessionId)
        override suspend fun end(sessionId: String) = backend.endAssistant(sessionId)      // on sign-out
    },
    photos = backend.photoUploader, // optional: no uploader, no photo button
)
```

- Before each request the chat checks the session's expiry (with a 30-second margin) and starts a new one if needed.
  It does nothing in the background: no timers, no refresh calls.
- `401 user_token_expired` is refreshed through `refreshUserToken` and the request sent once more; any other `401`
  starts a new session.
- If `start()` throws `SignedOutException`, the chat shows the `signed-out` problem and the app shows its own sign-in.
- `end()` cancels everything, ends the session through the backend and clears the state (sign-out).
- Photos are uploaded to the **product** by the app's `PhotoUploader` (Ghuri AI never gets the bytes), after the chat
  scaled them and removed their metadata (location included).

## Using the state

```kotlin
chat.state: StateFlow<ChatState>   // status, messages (text blocks, tool steps, photos), pendingApprovals, problem, …
chat.events: Flow<ChatEvent>       // ToolResult, ApprovalPending, TurnEnd, AttachmentErrorEvent
chat.labels: Labels                // every word, in the chat's language, with the product's words

chat.send("Katan er stock 20 kore dao")
chat.approveAll()                  // or decide(listOf(Decision(...))), rejectAll(reason)
chat.stop(); chat.retry(); chat.reload(); chat.dismissProblem()
chat.continueConversation(); chat.newConversation(); chat.openConversation(id); chat.listConversations()
chat.addPhoto(PhotoSource(bytes, name, contentType)); chat.removeUpload(id); chat.retryUpload(id)
chat.revokeAllowance(toolName)
chat.appForeground(); chat.appBackground()   // from the app's lifecycle
chat.end()                                   // sign-out
```

- **Android**: `chat.state.collectAsStateWithLifecycle()` in a `ViewModel`.
- **iOS with SKIE**: `for await state in chat.state`. **Without SKIE**: `let handle = chat.watch { state in … }`
  (called on the main thread), and `handle.close()` to stop. Suspend actions are Swift `async` functions.
- A reply's text is `TextPart.blocks`: paragraphs, headings, lists, code, quotes, tables and rules, with spans (bold,
  italic, strikethrough, code, links). Never HTML; only http(s) and mailto links; images show their alt text.
- Confirmations are only ever made from a tap on the card on screen: no deep link, notification or shortcut may call
  `decide()`.

## The ready-made Android screen

`org.ghuri:ai-chat-compose` (module `chat-compose/`, Jetpack Compose, Material 3, minSdk 24) draws the whole chat
from `chat.state`: the empty screen with the app's starters, replies with markdown, tool steps, confirm cards (one
change, or many with ticks), "Allow for this conversation" and its bar, every problem, the full conversation and its
hand-over, photos, and the conversation list.

```kotlin
// One chat per signed-in user and garage, kept across rotation in a ViewModel.
val chat = rememberGhuriChat(key = "$userId:$garageId") { GhuriChat(config, sessions, photos) }

GhuriChatScreen(
    chat,
    labels = labelsFor(language, words),          // switch English/Bangla without a new chat
    words = GhuriChatWords(title = "Ghuri AI", subtitle = garage.name, emptyText = "…", starters = listOf(…)),
    slots = GhuriChatSlots(confirmSummary = mapOf("add_part_to_job" to { a -> PartCard(a) })),
    onBack = { navController.popBackStack() },
)
```

The screen calls `appForeground()` and `appBackground()` from the lifecycle (not on rotation) and asks for the
capabilities when it is first shown. As in `docs/mobile-client.md` (section 4), there are four levels:

1. **Theme.** It follows the app's `MaterialTheme` (light and dark); `GhuriChatTheme(colors, shapes) { … }` changes
   any of it.
2. **Words.** `GhuriChatWords` (title, subtitle, starters), `labels` (the core's, with overrides), `ScreenWords`.
3. **Own cards.** `GhuriChatSlots`: a confirm card's summary or a step's result by tool name, the empty mark, top bar
   buttons, the signed-out card's button. The library keeps the buttons and the "Needs your OK" frame.
4. **Own screens.** `GhuriChatContent(state, labels, actions)` draws any `ChatState` with any `GhuriChatActions`; or
   draw everything from the core.

```bash
./gradlew :chat-compose:testDebugUnitTest      # interactions, and screenshots of every mockup state (light, dark, Bangla)
./gradlew :demo:installDebug                   # the demo app: sign in to GoGarageBD, then chat
```

Screenshots are written to `chat-compose/src/test/screenshots/`. `demo/` is a small app (never published) that signs
in to GoGarageBD with a phone number and SMS code and opens the chat for one garage; its tokens are kept in memory only.

## Keeping in step with Ghuri AI

`contract/` is a copy of Ghuri AI's recorded streams, answers, expected end states and labels
(`widget/test/fixtures/` in `ghurijs/ghuri-ai`). The tests replay every scenario and compare the Kotlin state with the
TypeScript widget's, field for field, and check every label in both languages.

```bash
./gradlew :chat:jvmTest                                   # fast: the contract, the client, labels, SSE, markdown
./gradlew :chat:testDebugUnitTest                         # Android, with the photo preparer on real bitmaps
./gradlew :chat:iosSimulatorArm64Test -PiosSimulator="iPhone 17 Pro"
scripts/update-contract.sh /path/to/ghuri-ai              # copy the contract from a ghuri-ai checkout
scripts/check-contract.sh /path/to/ghuri-ai               # fails when the copy is out of date
```

The design is `docs/mobile-client.md` in `ghurijs/ghuri-ai`.
