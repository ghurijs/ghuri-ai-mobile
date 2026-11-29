// The demo: sign in to GoGarageBD with your own number and SMS code, pick a garage, and chat. Everything is in memory
// (no @AppStorage, @SceneStorage, UserDefaults or keychain): closing the app signs out. "Look at the chat screen
// first" draws the screen from an empty state, with no sign-in, and sends nothing.
import GhuriAIChatUI
import Shared
import SwiftUI

@main
struct GhuriDemoApp: App {
    var body: some Scene {
        WindowGroup {
            if let name = UITestMode.fixture {
                UITestMode(name: name)
            } else {
                DemoRoot()
            }
        }
    }
}

/// GoGarageBD's words for its place and main screen, from the app's own Kotlin module.
let goGarageWords = GoGarageKt.GoGarageWords

/// The demo's state, in memory only.
@MainActor
final class DemoModel: ObservableObject {
    let api = GoGarage()
    @Published private(set) var language = "en"
    @Published var me: Me?
    @Published var garage: Membership?
    @Published private(set) var chat: GhuriChatAdapter?
    @Published var busy = false
    @Published var error: String?
    @Published var codeSent = false
    /// What is typed on the sign-in screen: in memory only, cleared once used.
    @Published var phone = ""
    @Published var code = ""
    /// The chat screen drawn from an empty state, with no sign-in and nothing sent (for a first look).
    @Published var preview = false

    var labels: GhuriLabels { GhuriChatAdapter.labels(locale: language, words: goGarageWords) }

    func switchLanguage(_ lang: String) {
        language = lang
        Task { await api.setLanguage(lang) }
    }

    private func run(_ block: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true
        error = nil
        Task {
            defer { busy = false }
            do {
                try await block()
            } catch let e as GoGarageError {
                error = e.detail ?? (e.status == 0 ? t(language, .offline) : t(language, .failed))
            } catch {
                self.error = t(language, .failed)
            }
        }
    }

    func requestCode() {
        let phone = self.phone
        run {
            try await self.api.requestCode(phone: phone)
            self.codeSent = true
        }
    }

    func verify() {
        let phone = self.phone
        let code = self.code
        run {
            let user = try await self.api.verify(phone: phone, code: code)
            self.code = ""
            self.phone = ""
            self.me = user
            if user.memberships.count == 1, let only = user.memberships.first { self.open(only) }
        }
    }

    func open(_ m: Membership) {
        chat?.chat.close()
        garage = m
        let api = self.api
        let garageId = m.garageId
        let sessions = GhuriSessions(
            start: {
                let s = try await api.startSession(garage: garageId)
                return (s.sessionId, s.sessionToken, s.expiresAt)
            },
            refreshUserToken: { try await api.refreshSession(garage: garageId, id: $0) },
            end: { try await api.endSession(garage: garageId, id: $0) }
        )
        let config = GhuriChatConfig(
            apiUrl: "https://ai.ghuri.org", locale: language, words: goGarageWords, labels: nil,
            attachments: AttachmentOptions(accept: nil, maxCount: nil, maxBytes: nil, maxEdge: nil, targetBytes: nil),
            selections: false
        )
        chat = GhuriChatAdapter(chat: GhuriChat(config: config, sessions: sessions, photos: nil), locale: language, words: goGarageWords)
    }

    /// Back from the chat to the garages: its session ends through GoGarageBD.
    func closeChat() {
        guard let c = chat else { return }
        chat = nil
        garage = nil
        GhuriPictures.clear()
        Task {
            try? await c.chat.end()
            c.chat.close()
        }
    }

    func signOut() {
        let c = chat
        Task {
            // Ends the Ghuri AI session through GoGarageBD, then the sign-in (which ends any other sessions too).
            try? await c?.chat.end()
            c?.chat.close()
            await api.signOut()
        }
        chat = nil
        garage = nil
        me = nil
        GhuriPictures.clear()
        codeSent = false
        phone = ""
        code = ""
    }
}

struct DemoRoot: View {
    @StateObject private var model = DemoModel()

    var body: some View {
        NavigationStack {
            Group {
                if let me = model.me {
                    GaragePicker(model: model, me: me)
                } else {
                    SignInView(model: model)
                }
            }
            .navigationDestination(isPresented: Binding(get: { model.chat != nil }, set: { if !$0 { model.closeChat() } })) {
                if let chat = model.chat { ChatPage(model: model, chat: chat) }
            }
            .navigationDestination(isPresented: $model.preview) {
                PreviewPage(model: model)
            }
        }
        // Ghuri's default accent, as in the mockups (an app sets its own tint).
        .tint(Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 0.89, green: 0.25, blue: 0.35, alpha: 1) : UIColor(red: 0.55, green: 0.10, blue: 0.18, alpha: 1) }))
        .environment(\.locale, Locale(identifier: model.language == "bn" ? "bn_BD" : "en"))
    }
}

struct LanguageSwitch: View {
    @ObservedObject var model: DemoModel

    var body: some View {
        Picker("Language", selection: Binding(get: { model.language }, set: { model.switchLanguage($0) })) {
            Text("English").tag("en")
            Text("বাংলা").tag("bn")
        }
        .pickerStyle(.segmented)
        .frame(maxWidth: 220)
    }
}

struct SignInView: View {
    @ObservedObject var model: DemoModel

    var body: some View {
        let lang = model.language
        Form {
            Section {
                LanguageSwitch(model: model).frame(maxWidth: .infinity, alignment: .trailing)
                    .listRowBackground(Color.clear)
            }
            Section {
                Text(t(lang, .intro)).foregroundStyle(.secondary)
                // The number and the SMS code live in the model (memory only), never in scene storage.
                TextField(t(lang, .phone), text: $model.phone)
                    .keyboardType(.phonePad)
                    .textContentType(.telephoneNumber)
                    .disabled(model.codeSent || model.busy)
                if model.codeSent {
                    TextField(t(lang, .code), text: Binding(get: { model.code }, set: { model.code = String($0.filter(\.isNumber).prefix(6)) }))
                        .keyboardType(.numberPad)
                        .textContentType(.oneTimeCode)
                        .disabled(model.busy)
                }
                if let error = model.error {
                    Text(error).foregroundStyle(.red).font(.callout)
                }
                HStack {
                    if model.codeSent {
                        Button(t(lang, .signIn)) { model.verify() }
                            .buttonStyle(.borderedProminent)
                            .disabled(model.code.count < 4 || model.busy)
                        Button(t(lang, .changeNumber)) {
                            model.codeSent = false
                            model.code = ""
                        }
                        .buttonStyle(.borderless)
                    } else {
                        Button(t(lang, .sendCode)) { model.requestCode() }
                            .buttonStyle(.borderedProminent)
                            .disabled(model.phone.trimmingCharacters(in: .whitespaces).isEmpty || model.busy)
                    }
                    if model.busy { ProgressView().padding(.leading, 8) }
                }
                .frame(minHeight: 44)
            } footer: {
                Text(t(lang, .memory))
            }
            Section {
                Button(t(lang, .preview)) { model.preview = true }
                    .frame(minHeight: 44)
            }
        }
        .navigationTitle(t(lang, .title))
    }
}

struct GaragePicker: View {
    @ObservedObject var model: DemoModel
    let me: Me

    var body: some View {
        let lang = model.language
        List {
            if me.memberships.isEmpty { Text(t(lang, .noGarage)) }
            ForEach(me.memberships) { m in
                Button(m.garageName) { model.open(m) }.frame(minHeight: 44)
            }
            Section {
                Button(t(lang, .signOut), role: .destructive) { model.signOut() }
            }
        }
        .navigationTitle(t(lang, .pickGarage))
    }
}

/// The chat for the chosen garage.
struct ChatPage: View {
    @ObservedObject var model: DemoModel
    let chat: GhuriChatAdapter

    var body: some View {
        let lang = model.language
        GhuriChatView(
            source: chat,
            labels: model.labels,
            words: GhuriChatWords(title: "Ghuri AI", subtitle: model.garage?.garageName, emptyText: t(lang, .emptyText), starters: starters(lang)),
            slots: GhuriChatSlots(
                toolbar: AnyView(Menu {
                    Button(lang == "bn" ? "English" : "বাংলা") { model.switchLanguage(lang == "bn" ? "en" : "bn") }
                    Button(t(lang, .signOut), role: .destructive) { model.signOut() }
                } label: {
                    Image(systemName: "ellipsis.circle")
                }
                .accessibilityLabel(t(lang, .more))),
                signedOutAction: AnyView(Button(t(lang, .signIn)) { model.signOut() }.buttonStyle(.borderedProminent))
            )
        )
        .navigationBarBackButtonHidden(false)
    }
}

/// Level 4 in small: the screen drawn from a state the app holds. Nothing here reaches a server.
struct PreviewPage: View {
    @ObservedObject var model: DemoModel
    @StateObject private var source = PreviewSource()

    var body: some View {
        let lang = model.language
        GhuriChatView(
            source: source,
            labels: model.labels,
            words: GhuriChatWords(title: "Ghuri AI", subtitle: t(lang, .previewSubtitle), emptyText: t(lang, .emptyText), starters: starters(lang)),
            slots: GhuriChatSlots(toolbar: AnyView(Button(lang == "bn" ? "EN" : "বাং") { model.switchLanguage(lang == "bn" ? "en" : "bn") }
                .accessibilityLabel(lang == "bn" ? "English" : "বাংলা")))
        )
    }
}

func starters(_ lang: String) -> [GhuriStarter] {
    lang == "bn" ? [
        GhuriStarter("আজ কোন কাজগুলো এখনো খোলা?", systemImage: "wrench.and.screwdriver"),
        GhuriStarter("কোন পার্টস কমে যাচ্ছে?", systemImage: "shippingbox"),
        GhuriStarter("এই মাসের বাকি ইনভয়েস", systemImage: "doc.text"),
        GhuriStarter("একজন কাস্টমারের সার্ভিস বুক করুন", systemImage: "car"),
    ] : [
        GhuriStarter("Which jobs are still open today?", systemImage: "wrench.and.screwdriver"),
        GhuriStarter("Which parts are running low?", systemImage: "shippingbox"),
        GhuriStarter("Unpaid invoices this month", systemImage: "doc.text"),
        GhuriStarter("Book a service for a customer", systemImage: "car"),
    ]
}

enum Word {
    case title, intro, phone, code, sendCode, signIn, changeNumber, signOut, memory, pickGarage, noGarage, emptyText
    case offline, preview, previewSubtitle, failed, more
}

func t(_ lang: String, _ w: Word) -> String {
    let (en, bn): (String, String) = {
        switch w {
        case .title: return ("Ghuri AI demo", "Ghuri AI ডেমো")
        case .intro: return ("Sign in to GoGarageBD with your phone number. We'll send you a code by SMS.",
                             "ফোন নম্বর দিয়ে GoGarageBD-তে সাইন ইন করুন। আমরা SMS-এ একটি কোড পাঠাব।")
        case .phone: return ("Phone number", "ফোন নম্বর")
        case .code: return ("Code from the SMS", "SMS-এর কোড")
        case .sendCode: return ("Send code", "কোড পাঠান")
        case .signIn: return ("Sign in", "সাইন ইন")
        case .changeNumber: return ("Change number", "নম্বর বদলান")
        case .signOut: return ("Sign out", "সাইন আউট")
        case .memory: return ("Your sign-in is kept in memory only: closing the app signs you out.",
                              "আপনার সাইন ইন শুধু মেমোরিতে থাকে: অ্যাপ বন্ধ করলে সাইন আউট হয়ে যাবেন।")
        case .pickGarage: return ("Choose a garage", "গ্যারেজ বেছে নিন")
        case .noGarage: return ("This number is not in any garage yet.", "এই নম্বর এখনো কোনো গ্যারেজে নেই।")
        case .emptyText: return ("Ask about jobs, parts, customers and invoices.", "কাজ, পার্টস, কাস্টমার আর ইনভয়েস নিয়ে জিজ্ঞেস করুন।")
        case .offline: return ("Couldn't reach GoGarageBD. Check your connection.", "GoGarageBD-তে পৌঁছানো যায়নি। ইন্টারনেট সংযোগ দেখুন।")
        case .preview: return ("Look at the chat screen first (no sign-in, nothing is sent)",
                               "আগে চ্যাট স্ক্রিন দেখুন (সাইন ইন ছাড়া, কিছুই পাঠানো হয় না)")
        case .previewSubtitle: return ("Preview · nothing is sent", "প্রিভিউ · কিছুই পাঠানো হয় না")
        case .failed: return ("Something went wrong. Please try again.", "কিছু একটা ভুল হয়েছে। আবার চেষ্টা করুন।")
        case .more: return ("More", "আরও")
        }
    }()
    return lang == "bn" ? bn : en
}
