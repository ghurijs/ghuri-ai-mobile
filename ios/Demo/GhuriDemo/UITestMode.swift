// The demo's UI test mode: launched with `-ghuri-fixture <frame>` (and `-ghuri-bangla` for Bangla), it shows one
// fixed frame with a recording source, and writes what the buttons asked for into an element the UI tests read.
// Nothing is sent anywhere; normal launches never enter it.
import GhuriAIChatUI
import SwiftUI

struct UITestMode: View {
    static var fixture: String? {
        let args = ProcessInfo.processInfo.arguments
        guard let i = args.firstIndex(of: "-ghuri-fixture"), i + 1 < args.count else { return nil }
        return args[i + 1]
    }

    static var bangla: Bool { ProcessInfo.processInfo.arguments.contains("-ghuri-bangla") }

    let name: String
    @StateObject private var log = CallLog()

    var body: some View {
        NavigationStack {
            GhuriChatView(
                source: log.source(for: name),
                words: Fixtures.words(bangla: UITestMode.bangla)
            )
        }
        .tint(Color(red: 0.55, green: 0.10, blue: 0.18))
        .safeAreaInset(edge: .top) {
            Text(log.calls.joined(separator: "\n"))
                .font(.system(size: 6))
                .frame(maxWidth: .infinity, maxHeight: 8, alignment: .leading)
                .accessibilityIdentifier("ghuri-test-log")
                .accessibilityLabel(log.calls.joined(separator: "\n"))
        }
    }
}

@MainActor
final class CallLog: ObservableObject {
    @Published var calls: [String] = []
    private var made: RecordingSource?

    func source(for name: String) -> RecordingSource {
        if let made { return made }
        let labels = GhuriChatAdapter.labels(locale: UITestMode.bangla ? "bn" : "en", words: goGarageWords)
        let s = RecordingSource(state: Fixtures.frame(name)?.state ?? GhuriChatState(), labels: labels)
        if ProcessInfo.processInfo.arguments.contains("-ghuri-list-fails") { s.listProblem = GhuriProblem(.unavailable) }
        s.onCall = { [weak self] calls in self?.calls = calls }
        made = s
        return s
    }
}
