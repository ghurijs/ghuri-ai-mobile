# Ghuri AI for mobile apps

A Kotlin Multiplatform library that puts the Ghuri AI chat in Android and iOS apps. It is the logic of Ghuri AI's web
chat widget, in Kotlin: sessions, API calls, the reply stream, confirmations ("Needs your OK"), history, photos, the
problem codes, the labels in English and Bangla, and the markdown subset. The core draws nothing; the ready-made
Compose screen is `org.ghuri:ai-chat-compose` and the ready-made SwiftUI screen is the Swift package `GhuriAIChatUI`
(both below).

**This library is maintained for Ghuri's own products** (GoGarageBD, the Ghuri Commerce merchant app). It is public so
those apps can use it; it is not a general-purpose SDK, and issues or pull requests from outside may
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

The libraries are at `https://maven.ghuri.org`, our own Maven address, from 0.3.0 (`docs/releasing.md` says how a release
is made). The app adds the address once:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        exclusiveContent {
            forRepository { maven("https://maven.ghuri.org") }
            filter { includeGroup("org.ghuri") }
        }
    }
}
```

`exclusiveContent` means `org.ghuri` comes only from this address, so nobody can slip in a library with our name from
somewhere else. Apps that still take `org.ghuri` from Maven Central can stay on 0.4.0 or older; newer versions are only
at `https://maven.ghuri.org`.

Then, in the app's KMP `shared` module (the one its SwiftUI app already uses):

```kotlin
// shared/build.gradle.kts
kotlin {
    sourceSets {
        commonMain.dependencies { api("org.ghuri:ai-chat:0.4.0") }
    }
}
```

An Android app that uses the ready-made screen adds `implementation("org.ghuri:ai-chat-compose:0.4.0")`, which brings
the core with it. To try a version before it is released, run `./gradlew publishToMavenLocal` in this repository and use
`forRepository { mavenLocal() }` in that block.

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
chat.events: Flow<ChatEvent>       // ToolResult, ApprovalPending, TurnEnd, AttachmentErrorEvent, SelectionRemoved, SelectionSent
chat.labels: Labels                // every word, in the chat's language, with the product's words

chat.send("Katan er stock 20 kore dao")
chat.approveAll()                  // or decide(listOf(Decision(...))), rejectAll(reason)
chat.stop(); chat.retry(); chat.reload(); chat.dismissProblem()
chat.continueConversation(); chat.newConversation(); chat.openConversation(id); chat.listConversations()
chat.addPhoto(PhotoSource(bytes, name, contentType)); chat.removeUpload(id); chat.retryUpload(id)
chat.revokeAllowance(toolName)
chat.addSelection(PageSelection(label = "…")); chat.removeSelection(id)   // see "Pointing at the app's page"
chat.appForeground(); chat.appBackground()   // from the app's lifecycle
chat.end()                                   // sign-out
```

- **Android**: `chat.state.collectAsStateWithLifecycle()` in a `ViewModel`.
- **iOS**: the ready-made SwiftUI screen (below), through `ios/Adapter/GhuriChatAdapter.swift`.
- **iOS with SKIE**: `for await state in chat.state`. **Without SKIE**: `let handle = chat.watch { state in … }`
  (called on the main thread), and `handle.close()` to stop. Suspend actions are Swift `async` functions.
- A reply's text is `TextPart.blocks`: paragraphs, headings, lists, code, quotes, tables and rules, with spans (bold,
  italic, strikethrough, code, links). Never HTML; only http(s) and mailto links; images show their alt text.
- A confirm card shows a value that is HTML (a page body) as its words, and a long value under its label; the exact
  value is always under "Exactly what will be sent". `readableValue(text)` is the rule, for an app's own cards.
- Confirmations are only ever made from a tap on the card on screen: no deep link, notification or shortcut may call
  `decide()`.

## Mobile networks: a reply whose connection was lost (0.3.0)

On a phone the connection sometimes closes in the middle of a reply (4G, a network switch). Ghuri AI still finishes the
turn, so the chat does not show an error or "Outcome unknown" straight away:

- It reads the conversation (`GET /v1/conversations/<id>`), and while Ghuri AI says `turnInProgress` it waits and reads
  again: after 1, 2 and 3 s, then every 5 s, for about two minutes (`GhuriChatConfig.recoverDelays`, the web widget's
  `recoverDelays`; an empty list turns this off). Meanwhile the chat stays busy (`Streaming`), running steps stay
  running, and Stop ends the wait.
- When the turn has ended, the conversation is shown as Ghuri AI saved it: the answer, each step's result
  (`ChatEvent.ToolResult` for the ones the stream never delivered), a change still waiting. If `lastTurn.status` is
  `error`, the `cut-off` problem is shown over what was saved.
- Only when it cannot be read (four failed reads in a row), the waits run out, or an older Ghuri AI does not send
  `lastTurn`, the reply is shown as before: `cut-off`, with "check before trying again" on a confirmed change, a Reload
  button, and a reload by itself after 5, 15 and 30 s.
- The same for a confirmation (`decide`, `approveAll`) whose request failed before any answer: the conversation is read
  first, and the cards come back only if Ghuri AI still has them waiting untouched.
- `reload()`, `openConversation()` and `appForeground()` wait in the same way while a turn is still running.
- Nothing is ever sent twice: recovery only reads.
- Ghuri AI sends an SSE comment (`: keep-alive`) after 15 s of silence; the reader skips it. The idle read timeout is
  45 s (three missed keep-alives) and the connect timeout 15 s.
- A reply is read for 6 minutes at most, keep-alives or not (Ghuri AI stops a turn after 5). A stream still open then
  is given up and recovered as above, so "Working…" never stays on screen.
- `appForeground()` while a reply is being read checks the stream, however short the trip away: if Ghuri AI says the
  reply's turn already ended, the stream gets 2 s to deliver its end; if not a byte (not even a keep-alive) arrives in
  the 20 s after coming back, the connection died while the app was away. Either way it is given up and recovered as
  above, instead of waiting for the 45 s idle timeout.

No screen changes: both ready-made screens draw the state above as they draw any reply being written.

## Model switching (0.4.0)

Ghuri AI can move a conversation to a stronger model for chosen work (`docs/model-switching.md` in `ghurijs/ghuri-ai`).
The chat shows it as the web widget does, and never names a model:

- **The line** "Switched to design mode" stands where the calls held back for the stronger model were. Those calls never
  ran, so they are not in `ChatMessage.parts`, and no failed step is shown. A real failure still is.
- **The limit's note**, when the month's use of stronger models is spent: "This store has used its advanced help for
  December. I can still help with simpler work. Full help is back on 1 January." (with your `PlaceWords`; both dates in
  UTC, as the limit is counted).
- Each at most once a turn. They are `ChatMessage.notices` (`ChatNotice`: its kind, and `at`, how many of the parts come
  before it). Both ready-made screens draw them; a screen of your own that does not simply shows neither.
- The words are `Labels.modelSwitched(toolName)` and `Labels.modelLimit(date, month)`. If your profile's rules are not
  about design, change the first: `labels = { it.copy(modelSwitched = { "Using a stronger assistant" }) }`.
- **A conversation opened again** shows the line where Ghuri AI marks the held calls (`modelSwitches` in
  `GET /v1/conversations/<id>`). A Ghuri AI without that mark cannot tell them from failures, so they show as failed
  steps, except in the chat that saw the switch itself, which remembers it until sign-out or until the app is closed.
- `ChatEvent.ToolResult` may still report a held call's error: its result arrives before the switch is announced.
- With a Ghuri AI that sends none of this, or a switch this version does not know, nothing changes.

On iOS, copy `GhuriChatAdapter.swift` again: with an older copy the held steps are hidden but no line or note is shown. Swift code that
builds or copies the Kotlin `Labels` itself (`doCopy`) must give the two new labels.

## Pointing at the app's page (0.2.0)

An app that shows a page beside the chat (the merchant app's store preview) can let the user tap an element of it and
point Ghuri AI at it, as the web widget's `addSelection` does (`docs/preview-picker.md` in `ghurijs/ghuri-ai`). Only an
app that can point asks for it:

```kotlin
val chat = GhuriChat(GhuriChatConfig(apiUrl = "https://ai.ghuri.org", locale = "bn", selections = true), sessions)

// From the page's picker (no screenshot: a short description of the element). Only `label` is required.
val id: String? = chat.addSelection(
    PageSelection(
        label = "Heading “Eid sale” · Hero.tsx",                 // what the chip shows (cut to 80 characters)
        source = SourcePlace("app/sections/Hero.tsx", 12),       // the product's code that made it
        ref = SelectionRef("section", "home/2"), tag = "h1", text = "Eid sale",
        box = SelectionBox(0, 120, 390, 48), viewport = SelectionViewport(390, 844),
        page = "/", version = "draft v4",
    ),
)
chat.removeSelection(id!!)        // or clearSelections(); selectionLimit() is the most one message may carry
```

- `addSelection` returns null when the app's profile does not take selections (Ghuri AI's `GET /v1/capabilities`,
  `selections.enabled`) or the label is blank. Up to 3 wait in `state.selections` (or the profile's `maxCount`); one
  more replaces the oldest (`ChatEvent.SelectionRemoved`). Text fields are cut to Ghuri AI's limits, as the widget
  cuts them; `page` loses its query and fragment.
- They go with the next message that has words (`ChatEvent.SelectionSent`), and the sent message shows a
  `SelectionsPart` (history too). Whether a conversation takes them is pinned by its profile: `state.canSelect` is
  false where it does not, and nothing is sent until the user removes them or starts a new conversation, which keeps
  them. If Ghuri AI refuses them (`ProblemCode.SelectionsRefused`), or the conversation is full or the assistant
  paused, nothing was sent and the chips come back.
- Both ready-made screens draw the chips above the composer (with a remove button), the note under them, the
  "This conversation can't take these" notice with New conversation, and the chips of a sent message. On iOS,
  `GhuriChatController.addSelection(GhuriPageSelection(…))` (or `GhuriChatSource.addSelection`) adds one.
- Everything in a selection comes from the page, so Ghuri AI treats it as untrusted data: it never reaches a
  confirmation or an allowance.

From 0.1.0: `ChatState` has two more fields, `MessagePart` has `SelectionsPart`, and on iOS `GhuriMessagePart` has
`.selections` (a `switch` over it needs the case) and `GhuriChatConfig` takes `selections:` (Swift has no default
arguments for Kotlin). `GhuriChatActions` and `GhuriChatSource` gain the selection calls with defaults, so an app's own
implementation still builds.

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

## The ready-made iOS screen

`GhuriAIChatUI` (Swift package, `Package.swift` at the repo root, sources in `ios/Sources/`, SwiftUI, iOS 16) draws the
same chat as the Android screen, in iOS's own look: navigation bar title and buttons, the system search field in the
conversation list, `PhotosPicker` and the camera, SF Symbols, Dynamic Type, VoiceOver labels, light and dark, English
and Bangla. It is Swift source only. The core reaches it through the app's own KMP framework (never a second Kotlin
framework), and the screen reads it through a small protocol, `GhuriChatSource`.

1. In the app's KMP `shared` module, export the core: `api("org.ghuri:ai-chat:…")` and, in `binaries.framework { }`,
   `export("org.ghuri:ai-chat:…")`. (`ios/shared/` is such a module, for the demo.)
2. Add the package in Xcode (File › Add Package Dependencies…, this repository's URL, "Up to Next Minor Version" from
   `0.4.0`, the same version as `org.ghuri:ai-chat`) and link `GhuriAIChatUI` to the app target.
3. Copy `ios/Adapter/GhuriChatAdapter.swift` (from the same version's tag) into the app target once. If the app's
   framework is not called `Shared`, change its `import Shared` line; nothing else.

```swift
let words = PlaceWords(place: LocalWord(en: "garage", bn: "গ্যারেজ"), screen: LocalWord(en: "app", bn: "অ্যাপ"))
let chat = GhuriChat(
    config: GhuriChatConfig(apiUrl: "https://ai.ghuri.org", locale: "bn", words: words, labels: nil,
                            attachments: AttachmentOptions(accept: nil, maxCount: nil, maxBytes: nil, maxEdge: nil, targetBytes: nil),
                            selections: false),   // true: the app lets the user point at its page
    sessions: GhuriSessions(                       // the app's own backend; throw GhuriSignedOut() when signed out
        start: { try await backend.startAssistantSession() },
        refreshUserToken: { try await backend.refreshAssistant($0) },
        end: { try await backend.endAssistant($0) }),
    photos: nil)                                   // or GhuriUploads(upload: …): no uploader, no photo button
let source = GhuriChatAdapter(chat: chat, locale: "bn", words: words)

NavigationStack {
    GhuriChatView(
        source: source,
        labels: GhuriChatAdapter.labels(locale: language, words: words),   // switch language without a new chat
        words: GhuriChatWords(title: "Ghuri AI", subtitle: garage.name, emptyText: "…", starters: [GhuriStarter("…", systemImage: "wrench")]),
        slots: GhuriChatSlots(confirmSummary: ["add_part_to_job": { AnyView(PartCard($0)) }]))
}
```

The view keeps its controller as a `@StateObject` (or takes the app's own `GhuriChatController`), so a rebuilt view keeps
the chat; given another source it stops watching the one before, and it stops watching when it goes away for good. It
calls `appForeground()`/`appBackground()` from the scene's phase and asks for the capabilities when first shown. Nothing
is kept in scene storage, `@AppStorage` or `UserDefaults`. The four levels of `docs/mobile-client.md`, section 4:

1. **Theme.** It follows the app's tint, Dynamic Type, light and dark; `.ghuriChatStyle(GhuriChatStyle(accent:, colors:,
   fonts:, cornerRadius: …))` changes any of it. With an `accent`, the text on accent buttons is black or white,
   whichever reads better in light and dark (or `onAccent:`); an app whose tint is light in dark mode passes `accent`.
   From iOS 26 the title and subtitle are the system's (`navigationSubtitle`), centred in a sheet too.
2. **Words.** `GhuriChatWords` (title, subtitle, starters), `labels` (the core's; every field is a `var`),
   `GhuriScreenWords`.
3. **Own cards.** `GhuriChatSlots`: a confirm card's summary or a step's result by tool name, the empty mark, toolbar
   buttons, the signed-out card's button. The library keeps the buttons and the "Needs your OK" frame.
4. **Own screens.** Implement `GhuriChatSource` (any state, any actions) and use `GhuriChatView`, `GhuriChatContent` or
   `GhuriConversationList`; or draw everything from the core.

```bash
./gradlew :ios-shared:assembleSharedDebugXCFramework           # the Kotlin framework the demo and its tests link
xcodebuild test -scheme GhuriAIChatUI -destination 'platform=iOS Simulator,name=iPhone 16'
xcodebuild test -project ios/Demo/GhuriDemo.xcodeproj -scheme GhuriDemo -destination 'platform=iOS Simulator,name=iPhone 16'
```

The second runs the package's own tests (picture limits, exact values, folding). The third builds the demo and runs its
tests: snapshots of every mockup frame in light, dark and Bangla (written to `ios/screenshots/`; selection chips
waiting, refused, and in a conversation that cannot take them included), the adapter against the real core, and taps
on the running screen (send, confirm one, confirm many with one unticked, cancel all, a line's exact values, stop,
retry, revoke an allowance, open a conversation). `ios/Demo/` is a small app (never published): sign in to
GoGarageBD with a phone number and SMS code, pick a garage, chat, switch English/Bangla, or look at the chat screen first
without signing in. To run it, build the framework (above), open `ios/Demo/GhuriDemo.xcodeproj` and run the `GhuriDemo`
scheme on a simulator; no team or signing identity is needed. `ios/Demo/project.yml` regenerates the project with
`xcodegen generate`.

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
