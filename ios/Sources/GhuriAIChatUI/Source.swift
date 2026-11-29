// What the screens ask of a chat (docs/mobile-client.md, section 4): its state as Swift values, its labels, and its
// actions. The SwiftUI screens cannot import an app's Kotlin framework by name, so they read this protocol; the
// adapter in ios/Adapter/GhuriChatAdapter.swift binds a GhuriChat to it (the app adds that file once and changes only
// its `import` line). Tests and apps that drive the screen from elsewhere implement it themselves (level 4).
//
// There is no "confirm all" or "cancel all" here: a card always sends one explicit decision for each change it drew.
import Foundation

/// Something to stop: what `GhuriChatSource.watch` returns.
public protocol GhuriCancellable: AnyObject {
    func cancel()
}

/// A chat, as the screens see it. Every action returns once the chat took it; the work runs in the chat.
@MainActor
public protocol GhuriChatSource: AnyObject {
    /// The state now.
    var state: GhuriChatState { get }

    /// The chat's own labels, in its language, with the product's words.
    var labels: GhuriLabels { get }

    /// Calls `onChange` with every new state, on the main thread, until the result is cancelled.
    func watch(_ onChange: @escaping @MainActor (GhuriChatState) -> Void) -> GhuriCancellable

    /// Calls `onTurnEnd` with the conversation id each time a turn ends (the screen then learns the new title).
    func watchTurnEnds(_ onTurnEnd: @escaping @MainActor (String) -> Void) -> GhuriCancellable

    func send(_ text: String) async
    /// One decision for each change; only ever from a tap on a confirm card.
    func decide(_ decisions: [GhuriDecision]) async
    func revokeAllowance(_ toolName: String) async
    func stop() async
    func retry() async
    func dismissProblem() async
    func reload() async
    func resumeAfterPause() async
    func newConversation() async
    func continueConversation() async
    func openConversation(_ id: String) async
    /// Throws `GhuriChatError` with the problem to show.
    func listConversations(limit: Int, offset: Int) async throws -> GhuriConversationPage
    /// Returns the uploads' ids, in order.
    func addPhotos(_ photos: [GhuriPhoto]) async -> [String]
    func removeUpload(_ id: String) async
    func retryUpload(_ id: String) async
    /// Nil: photos are not offered.
    func attachmentLimits() -> GhuriAttachmentLimits?

    /// What the app takes (photos, paused): asked once the chat is first shown.
    func loadCapabilities() async
    /// From the scene's phase: the app came back to the screen.
    func appForeground() async
    /// From the scene's phase: the app left the screen (a reply being written gets the system's background time).
    func appBackground() async
}

/// A `GhuriCancellable` that runs a closure once.
public final class GhuriCancelBlock: GhuriCancellable {
    private var block: (() -> Void)?
    public init(_ block: @escaping () -> Void) { self.block = block }
    public func cancel() {
        let b = block
        block = nil
        b?()
    }

    deinit { cancel() }
}
