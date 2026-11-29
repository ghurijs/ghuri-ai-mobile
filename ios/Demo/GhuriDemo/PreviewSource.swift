// The preview's chat: an empty state that never changes. Every action does nothing; nothing is sent anywhere.
import GhuriAIChatUI
import SwiftUI

@MainActor
final class PreviewSource: GhuriChatSource, ObservableObject {
    let state = GhuriChatState()
    var labels: GhuriLabels { GhuriChatAdapter.labels(locale: "en", words: goGarageWords) }

    func watch(_ onChange: @escaping @MainActor (GhuriChatState) -> Void) -> GhuriCancellable {
        onChange(state)
        return GhuriCancelBlock {}
    }

    func watchTurnEnds(_ onTurnEnd: @escaping @MainActor (String) -> Void) -> GhuriCancellable { GhuriCancelBlock {} }
    func send(_ text: String) async {}
    func decide(_ decisions: [GhuriDecision]) async {}
    func revokeAllowance(_ toolName: String) async {}
    func stop() async {}
    func retry() async {}
    func dismissProblem() async {}
    func reload() async {}
    func resumeAfterPause() async {}
    func newConversation() async {}
    func continueConversation() async {}
    func openConversation(_ id: String) async {}
    func listConversations(limit: Int, offset: Int) async throws -> GhuriConversationPage { GhuriConversationPage(count: 0, results: []) }
    func addPhotos(_ photos: [GhuriPhoto]) async -> [String] { [] }
    func removeUpload(_ id: String) async {}
    func retryUpload(_ id: String) async {}
    func attachmentLimits() -> GhuriAttachmentLimits? { nil }
    func loadCapabilities() async {}
    func appForeground() async {}
    func appBackground() async {}
}
