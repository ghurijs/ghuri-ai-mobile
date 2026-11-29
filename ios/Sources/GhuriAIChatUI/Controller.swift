// The screen's side of a chat: it watches a GhuriChatSource, runs the actions the screen's buttons ask for, learns
// conversation titles, and keeps what the screen itself remembers (ticks, opened lines, the draft, photo previews) in
// memory only. Held by the screen as a @StateObject, so a rebuilt view keeps it (and a reply being written keeps
// streaming); given another chat, it stops watching the one before; gone for good, it stops watching at all.
import SwiftUI
import UIKit

@MainActor
public final class GhuriChatController: ObservableObject {
    /// The state drawn now.
    @Published public private(set) var state: GhuriChatState
    /// Conversation id → title, from every list the screen loaded.
    @Published public private(set) var titles: [String: String] = [:]

    // What the screen remembers, in memory only (never scene storage: messages are the user's data).
    @Published var draft = ""
    /// The words just sent, given back to the draft if nothing was sent (refused photos or selections, full, paused).
    private var unsent: String?
    /// Unticked lines of many changes, by approval id: unticked = cancelled.
    @Published var unticked: Set<String> = []
    /// Lines of the compact list opened to their exact values, by approval id.
    @Published var openedLines: Set<String> = []
    /// Groups of the compact list showing all their lines, by tool name.
    @Published var expandedGroups: Set<String> = []
    /// One-change cards showing "Exactly what will be sent", by approval id.
    @Published var exactShown: Set<String> = []
    /// Folded steps opened, by the first step's tool call id.
    @Published var openFolds: Set<String> = []
    @Published var handoverOpen = false
    /// Small previews of photos being added, by upload id (the core keeps no local preview).
    @Published var thumbnails: [String: UIImage] = [:]

    public private(set) var source: GhuriChatSource
    private var watches: [GhuriCancellable] = []
    private let stopper = Stopper()

    public init(source: GhuriChatSource) {
        self.source = source
        state = source.state
        start()
    }

    /// Show another chat: the one before is no longer watched, and what the screen remembered of it is dropped.
    public func bind(_ next: GhuriChatSource) {
        guard next !== source else { return }
        stopWatching()
        GhuriPictures.clear()
        source = next
        state = next.state
        titles = [:]
        draft = ""
        unsent = nil
        unticked = []
        openedLines = []
        expandedGroups = []
        exactShown = []
        openFolds = []
        handoverOpen = false
        thumbnails = [:]
        start()
    }

    private func start() {
        let s = source
        watches = [
            s.watch { [weak self] next in
                guard let self, self.source === s else { return }
                self.state = next
                self.giveBackUnsent(next)
            },
            s.watchTurnEnds { [weak self] conversationId in
                guard let self, self.source === s, self.titles[conversationId] == nil else { return }
                // A new conversation gets its title from Ghuri AI after its first turn: look it up.
                Task { _ = try? await self.listConversations(limit: 10, offset: 0) }
            },
        ]
        stopper.watches = watches
        // What the app takes (photos, paused): asked once the chat is shown; this starts the session.
        Task { await s.loadCapabilities() }
    }

    /// Stop watching the chat (the screen is gone for good). Called by `deinit` too.
    public func stopWatching() {
        watches.forEach { $0.cancel() }
        watches = []
        stopper.watches = []
    }

    deinit { stopper.cancel() }

    // MARK: actions (each returns at once; the work runs on the chat)

    private func run(_ block: @escaping @MainActor (GhuriChatSource) async -> Void) {
        let s = source
        Task { await block(s) }
    }

    public func send(_ text: String) { run { await $0.send(text) } }

    /// Sends the draft and clears it.
    func sendDraft() {
        let text = draft
        draft = ""
        unsent = text
        send(text)
    }

    /// Problems after which nothing was sent, and the words go back to the composer (as the web widget does).
    private static let giveBack: Set<GhuriProblemCode> = [.photosRefused, .selectionsRefused, .conversationFull, .paused]

    private func giveBackUnsent(_ next: GhuriChatState) {
        guard let text = unsent else { return }
        if next.status == .streaming {
            unsent = nil
        } else if next.status == .idle, let code = next.problem?.code, Self.giveBack.contains(code) {
            if draft.isEmpty { draft = text }
            unsent = nil
        }
    }

    /// Add something the user pointed at on the app's page. Returns its id, or nil where selections are not taken.
    @discardableResult
    public func addSelection(_ selection: GhuriPageSelection) async -> String? { await source.addSelection(selection) }
    public func removeSelection(_ id: String) { run { await $0.removeSelection(id) } }
    public func clearSelections() { run { await $0.clearSelections() } }
    func selectionLimit() -> Int { source.selectionLimit() }

    public func decide(_ decisions: [GhuriDecision]) { run { await $0.decide(decisions) } }
    public func revokeAllowance(_ toolName: String) { run { await $0.revokeAllowance(toolName) } }
    public func stop() { run { await $0.stop() } }
    public func retry() { run { await $0.retry() } }
    public func dismissProblem() { run { await $0.dismissProblem() } }
    public func reload() { run { await $0.reload() } }
    public func resumeAfterPause() { run { await $0.resumeAfterPause() } }
    public func newConversation() { run { await $0.newConversation() } }
    public func continueConversation() { run { await $0.continueConversation() } }
    public func openConversation(_ id: String) { run { await $0.openConversation(id) } }
    public func removeUpload(_ id: String) {
        thumbnails[id] = nil
        run { await $0.removeUpload(id) }
    }

    public func retryUpload(_ id: String) { run { await $0.retryUpload(id) } }

    public func attachmentLimits() -> GhuriAttachmentLimits? { state.canAttach ? source.attachmentLimits() : nil }

    /// Loads a page of the list, and learns its titles.
    public func listConversations(limit: Int, offset: Int) async throws -> GhuriConversationPage {
        let s = source
        let page = try await s.listConversations(limit: limit, offset: offset)
        guard s === source else { return page }
        for c in page.results where !c.title.trimmingCharacters(in: .whitespaces).isEmpty {
            titles[c.id] = c.title
        }
        return page
    }

    /// Adds picked photos; their previews are made off the main thread, at a small size.
    public func addPhotos(_ photos: [GhuriPhoto]) {
        guard !photos.isEmpty else { return }
        let s = source
        Task {
            let ids = await s.addPhotos(photos)
            for (id, photo) in zip(ids, photos) {
                let data = photo.data
                let preview = await Task.detached(priority: .userInitiated) { GhuriPictures.decode(data, maxEdge: 192) }.value
                if s === self.source, let preview { self.thumbnails[id] = preview }
            }
        }
    }

    // MARK: the scene

    func scenePhaseChanged(to phase: ScenePhase) {
        switch phase {
        case .active: run { await $0.appForeground() }
        case .background: run { await $0.appBackground() }
        default: break
        }
    }

    // MARK: confirm cards

    /// The decisions "Confirm N" sends: one for every change the card drew, approved unless unticked.
    func manyDecisions(_ drawn: [GhuriPendingApproval]) -> [GhuriDecision] {
        drawn.map { GhuriDecision(approvalId: $0.approvalId, approved: !unticked.contains($0.approvalId)) }
    }

    /// The decisions "Cancel all" sends: one cancel for every change the card drew, never anything else.
    func cancelDecisions(_ drawn: [GhuriPendingApproval]) -> [GhuriDecision] {
        drawn.map { GhuriDecision(approvalId: $0.approvalId, approved: false) }
    }

    func setTicked(_ ids: [String], _ on: Bool) {
        if on { unticked.subtract(ids) } else { unticked.formUnion(ids) }
    }

    func toggle(_ set: ReferenceWritableKeyPath<GhuriChatController, Set<String>>, _ id: String) {
        if self[keyPath: set].contains(id) { self[keyPath: set].remove(id) } else { self[keyPath: set].insert(id) }
    }
}

/// Holds the watches apart from the controller, so `deinit` can stop them without touching main-actor state.
private final class Stopper: @unchecked Sendable {
    var watches: [GhuriCancellable] = []
    func cancel() {
        let w = watches
        watches = []
        w.forEach { $0.cancel() }
    }
}
