// The ready-made chat screen. Put it in the app's NavigationStack: it sets its own title (the conversation's, with the
// app's title and place under it), the history and new-chat buttons, and pushes the conversation list.
//
//     NavigationStack {
//         GhuriChatView(source: adapter, words: GhuriChatWords(title: "Ghuri AI", subtitle: garage.name, …))
//     }
//
// The chat is not lost when the view is rebuilt: the controller is a @StateObject (or the app's own, passed in), and
// giving the view another source stops watching the one before. The scene's phase reaches the chat as
// appForeground/appBackground.
import SwiftUI

/// Accessibility identifiers of the screen's parts, for apps' own UI tests.
public enum GhuriChatIdentifiers {
    public static let composer = "ghuri-composer"
    public static let send = "ghuri-send"
    public static let stop = "ghuri-stop"
    public static let messages = "ghuri-messages"
    public static let confirmCard = "ghuri-confirm-card"
    public static let exactValues = "ghuri-exact-values"
    public static let problem = "ghuri-problem"
    public static let full = "ghuri-full"
    public static let conversations = "ghuri-conversations"
    /// The selections waiting above the composer.
    public static let selections = "ghuri-selections"
}

private struct SlotsKey: EnvironmentKey {
    static let defaultValue = GhuriChatSlots()
}

extension EnvironmentValues {
    var ghuriChatSlots: GhuriChatSlots {
        get { self[SlotsKey.self] }
        set { self[SlotsKey.self] = newValue }
    }
}

/// The chat screen bound to a source.
public struct GhuriChatView: View {
    @StateObject private var owned: GhuriChatController
    private let external: GhuriChatController?
    private let source: GhuriChatSource?
    private let labels: GhuriLabels?
    private let words: GhuriChatWords
    private let slots: GhuriChatSlots
    private let screenWords: GhuriScreenWords?
    @Environment(\.scenePhase) private var scenePhase

    /// The screen for `source`, with a controller of its own (kept while this view keeps its identity).
    /// - `labels`: the chat's words (default: the source's). Pass other labels to switch language without a new chat.
    /// - `words`: the app's title, place and starters (level 2); `slots`: its own views (level 3).
    public init(
        source: GhuriChatSource, labels: GhuriLabels? = nil, words: GhuriChatWords = GhuriChatWords(),
        slots: GhuriChatSlots = GhuriChatSlots(), screenWords: GhuriScreenWords? = nil
    ) {
        _owned = StateObject(wrappedValue: GhuriChatController(source: source))
        external = nil
        self.source = source
        self.labels = labels
        self.words = words
        self.slots = slots
        self.screenWords = screenWords
    }

    /// The screen for a controller the app keeps itself (e.g. in its own model, to outlive this view).
    public init(
        controller: GhuriChatController, labels: GhuriLabels? = nil, words: GhuriChatWords = GhuriChatWords(),
        slots: GhuriChatSlots = GhuriChatSlots(), screenWords: GhuriScreenWords? = nil
    ) {
        _owned = StateObject(wrappedValue: controller)
        external = controller
        source = nil
        self.labels = labels
        self.words = words
        self.slots = slots
        self.screenWords = screenWords
    }

    public var body: some View {
        let controller = external ?? owned
        let shownLabels = labels ?? controller.source.labels
        GhuriChatContent(
            labels: shownLabels, words: words, screenWords: screenWords ?? .matching(shownLabels)
        )
        .environmentObject(controller)
        .environment(\.ghuriChatSlots, slots)
        .onAppear { if let source { controller.bind(source) } }
        .onChange(of: source.map(ObjectIdentifier.init)) { _ in
            // Another chat: stop watching the one before.
            if let source { controller.bind(source) }
        }
        .onChange(of: scenePhase) { controller.scenePhaseChanged(to: $0) }
    }
}

/// The chat drawn from a controller in the environment (level 4 apps can give it any GhuriChatSource).
public struct GhuriChatContent: View {
    let labels: GhuriLabels
    let words: GhuriChatWords
    let screenWords: GhuriScreenWords
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style
    @Environment(\.ghuriChatSlots) private var slots
    @State private var listOpen = false
    @State private var opened: OpenedPicture?
    @FocusState private var composerFocused: Bool

    public init(labels: GhuriLabels, words: GhuriChatWords = GhuriChatWords(), screenWords: GhuriScreenWords) {
        self.labels = labels
        self.words = words
        self.screenWords = screenWords
    }

    public var body: some View {
        let state = controller.state
        let open = state.conversationId != nil || !state.messages.isEmpty || state.continuedFrom != nil
        let title = open ? state.conversationId.flatMap { controller.titles[$0] } : nil
        VStack(spacing: 0) {
            Group {
                if state.status == .loading && state.messages.isEmpty {
                    LoadingView(labels: labels)
                } else if !open {
                    EmptyChatView(state: state, labels: labels, words: words)
                } else {
                    ConversationView(state: state, labels: labels, opened: $opened)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            // A tap anywhere on the messages closes the keyboard (buttons there still work).
            .contentShape(Rectangle())
            .simultaneousGesture(TapGesture().onEnded { composerFocused = false })
            ComposerView(state: state, labels: labels, screenWords: screenWords, focused: $composerFocused)
        }
        .background(style.colors.background.ignoresSafeArea())
        .modifier(ChatHeader(
            title: title ?? words.title,
            subtitle: title != nil ? [words.title, words.subtitle].compactMap { $0 }.joined(separator: " · ") : words.subtitle,
            backTitle: screenWords.chat
        ))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .navigationBarTrailing) {
                Button { listOpen = true } label: { ToolbarIcon(systemName: "clock") }
                    .accessibilityLabel(labels.history)
                Button { controller.newConversation() } label: { ToolbarIcon(systemName: "square.and.pencil") }
                    .accessibilityLabel(labels.newChat)
                slots.toolbar
            }
        }
        .navigationDestination(isPresented: $listOpen) {
            GhuriConversationList(
                labels: labels, screenWords: screenWords, currentId: state.conversationId,
                onOpen: { id in
                    listOpen = false
                    if id != controller.state.conversationId { controller.openConversation(id) }
                },
                onNew: {
                    listOpen = false
                    controller.newConversation()
                }
            )
            .environmentObject(controller)
        }
        .fullScreenCover(item: $opened) { picture in
            FullScreenPicture(image: picture.image, description: picture.description, closeLabel: labels.close) { opened = nil }
        }
    }
}

/// The title and subtitle. From iOS 26 the system lays them out (`navigationSubtitle`): centred and clear of the
/// toolbar's glass, also in a sheet. Before, a centred two-line title of the chat's own fonts.
private struct ChatHeader: ViewModifier {
    let title: String
    let subtitle: String?
    /// The back button's title on the conversation list before iOS 26.
    let backTitle: String
    @Environment(\.ghuriChatStyle) private var style

    func body(content: Content) -> some View {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            if let subtitle, !subtitle.isEmpty {
                content.navigationTitle(title).navigationSubtitle(subtitle)
            } else {
                content.navigationTitle(title)
            }
        } else {
            legacy(content)
        }
        #else
        legacy(content)
        #endif
    }

    private func legacy(_ content: Content) -> some View {
        content
            .navigationTitle(backTitle)
            .toolbar {
                ToolbarItem(placement: .principal) {
                    VStack(alignment: .center, spacing: 1) {
                        Text(title).font(style.fonts.navigationTitle).foregroundStyle(style.colors.text)
                            .lineLimit(1)
                        if let subtitle, !subtitle.isEmpty {
                            Text(subtitle).font(style.fonts.navigationSubtitle).foregroundStyle(style.colors.muted).lineLimit(1)
                        }
                    }
                    .multilineTextAlignment(.center)
                    .accessibilityElement(children: .combine)
                    .accessibilityAddTraits(.isHeader)
                }
            }
    }
}

/// A toolbar button's symbol: the system's own size from iOS 26 (in the toolbar's glass), a 44 pt target before.
private struct ToolbarIcon: View {
    let systemName: String

    var body: some View {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            Image(systemName: systemName)
        } else {
            Image(systemName: systemName).frame(width: 44, height: 44)
        }
        #else
        Image(systemName: systemName).frame(width: 44, height: 44)
        #endif
    }
}

private struct LoadingView: View {
    let labels: GhuriLabels
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        VStack(spacing: 12) {
            ProgressView()
            Text(labels.loading).font(style.fonts.secondary).foregroundStyle(style.colors.muted)
        }
        .accessibilityElement(children: .combine)
    }
}

private struct EmptyChatView: View {
    let state: GhuriChatState
    let labels: GhuriLabels
    let words: GhuriChatWords
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style
    @Environment(\.ghuriChatSlots) private var slots

    var body: some View {
        GeometryReader { geo in
            ScrollView {
                VStack(spacing: 0) {
                    Spacer(minLength: 24)
                    Group {
                        if let mark = slots.emptyMark { mark } else { GhuriMark().frame(width: 56, height: 56) }
                    }
                    .frame(width: 64, height: 64)
                    .accessibilityHidden(true)
                    Text(labels.emptyTitle)
                        .font(style.fonts.emptyTitle)
                        .foregroundStyle(style.colors.text)
                        .multilineTextAlignment(.center)
                        .padding(.top, 20)
                        .accessibilityAddTraits(.isHeader)
                    if let text = words.emptyText {
                        Text(text).font(style.fonts.body).foregroundStyle(style.colors.muted)
                            .multilineTextAlignment(.center)
                            .padding(.top, 8)
                    }
                    if !words.starters.isEmpty {
                        StartersView(starters: words.starters, enabled: state.canWrite) { controller.send($0) }
                            .padding(.top, 28)
                    }
                    if let problem = state.problem {
                        ProblemCard(problem: problem, state: state, labels: labels).padding(.top, 16)
                    }
                    Spacer(minLength: 24)
                }
                .padding(.horizontal, 20)
                .frame(minHeight: geo.size.height)
            }
            // Any drag on the empty screen closes the keyboard (nothing to read there), even when everything fits.
            .scrollDismissesKeyboard(.immediately)
            .modifier(AlwaysBounce())
        }
    }
}

/// A scroll view that can be dragged even when its content fits (so a drag can close the keyboard).
private struct AlwaysBounce: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 16.4, *) { content.scrollBounceBehavior(.always) } else { content }
    }
}

private struct StartersView: View {
    let starters: [GhuriStarter]
    let enabled: Bool
    let onTap: (String) -> Void
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: style.cornerRadius, style: .continuous)
        VStack(spacing: 0) {
            ForEach(Array(starters.enumerated()), id: \.offset) { i, starter in
                if i > 0 { Divider().padding(.leading, starter.systemImage == nil ? 16 : 52) }
                Button { onTap(starter.text) } label: {
                    HStack(spacing: 14) {
                        if let icon = starter.systemImage {
                            Image(systemName: icon).foregroundStyle(.tint).frame(width: 22).accessibilityHidden(true)
                        }
                        Text(starter.text).font(style.fonts.body).foregroundStyle(style.colors.text)
                            .multilineTextAlignment(.leading)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                    .frame(minHeight: 52)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(!enabled)
            }
        }
        .background(shape.fill(style.colors.composer))
        .clipShape(shape)
    }
}

private struct ConversationView: View {
    let state: GhuriChatState
    let labels: GhuriLabels
    @Binding var opened: OpenedPicture?
    @EnvironmentObject private var controller: GhuriChatController

    var body: some View {
        let last = state.messages.last
        let showProblem = state.problem.flatMap { $0.code == .conversationFull && state.full ? nil : $0 }
        let lastLength = last?.parts.reduce(0) { n, p in if case let .text(_, t, _) = p { return n + t.count } else { return n + 1 } } ?? 0
        let lastNotices = last?.notices.count ?? 0
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 14) {
                    if let from = state.continuedFrom { ContinuedFromNote(from: from, labels: labels) }
                    if let handover = state.handover {
                        HandoverCard(handover: handover, labels: labels, carryOn: state.messages.isEmpty && state.canWrite)
                    }
                    ForEach(state.messages) { message in
                        let working = message.id == last?.id && message.role == .assistant && state.busy
                        MessageView(message: message, labels: labels, working: working, opened: $opened)
                    }
                    if !state.pendingApprovals.isEmpty {
                        ApprovalsCard(pending: state.pendingApprovals, labels: labels, enabled: state.status == .awaitingApproval)
                    }
                    if state.continuing {
                        ContinuingCard(labels: labels)
                    } else if let id = state.continuedIn {
                        ContinuedInCard(id: id, labels: labels)
                    } else if state.full {
                        FullCard(state: state, labels: labels)
                    }
                    if let problem = showProblem { ProblemCard(problem: problem, state: state, labels: labels) }
                    Color.clear.frame(height: 1).id(bottomID)
                }
                .padding(16)
            }
            .scrollDismissesKeyboard(.interactively)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(GhuriChatIdentifiers.messages)
            .onAppear { proxy.scrollTo(bottomID, anchor: .bottom) }
            .onChange(of: [state.messages.count, lastLength, lastNotices, state.pendingApprovals.count]) { _ in
                proxy.scrollTo(bottomID, anchor: .bottom)
            }
            .onChange(of: state.problem?.code) { _ in proxy.scrollTo(bottomID, anchor: .bottom) }
            .onChange(of: state.full || state.continuing) { _ in proxy.scrollTo(bottomID, anchor: .bottom) }
        }
    }

    private var bottomID: String { "ghuri-bottom" }
}

/// Ghuri's mark: a kite in the brand's three colours.
public struct GhuriMark: View {
    public init() {}

    public var body: some View {
        Canvas { ctx, size in
            let w = size.width
            let h = size.height
            var body = Path()
            body.move(to: CGPoint(x: w * 0.36, y: h * 0.05))
            body.addLine(to: CGPoint(x: w * 0.62, y: h * 0.30))
            body.addLine(to: CGPoint(x: w * 0.50, y: h * 0.48))
            body.addLine(to: CGPoint(x: w * 0.66, y: h * 0.80))
            body.addLine(to: CGPoint(x: w * 0.08, y: h * 0.55))
            body.closeSubpath()
            ctx.fill(body, with: .color(Color(red: 0x8E / 255, green: 0x1B / 255, blue: 0x2F / 255)))
            var wing = Path()
            wing.move(to: CGPoint(x: w * 0.40, y: h * 0.10))
            wing.addLine(to: CGPoint(x: w * 0.92, y: h * 0.30))
            wing.addLine(to: CGPoint(x: w * 0.70, y: h * 0.78))
            wing.addLine(to: CGPoint(x: w * 0.55, y: h * 0.48))
            wing.addLine(to: CGPoint(x: w * 0.67, y: h * 0.30))
            wing.closeSubpath()
            ctx.fill(wing, with: .color(Color(red: 0xF0 / 255, green: 0x4E / 255, blue: 0x2A / 255)))
            var tail = Path()
            tail.move(to: CGPoint(x: w * 0.60, y: h * 0.76))
            tail.addLine(to: CGPoint(x: w * 0.86, y: h * 0.98))
            tail.addLine(to: CGPoint(x: w * 0.52, y: h * 0.98))
            tail.closeSubpath()
            ctx.fill(tail, with: .color(Color(red: 0x14 / 255, green: 0x91 / 255, blue: 0x5A / 255)))
        }
        .accessibilityHidden(true)
    }
}
