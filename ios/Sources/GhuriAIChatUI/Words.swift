// Levels 2 and 3 of docs/mobile-client.md, section 4: the app's words and content (title, subtitle, starters, the
// empty state's mark), and its own views for a tool. The chat's own wording stays the core's labels.
import SwiftUI

/// A suggestion on the empty screen; a tap sends `text`.
public struct GhuriStarter: Identifiable {
    public var id: String { text }
    public var text: String
    /// An SF Symbol name.
    public var systemImage: String?
    public init(_ text: String, systemImage: String? = nil) {
        self.text = text
        self.systemImage = systemImage
    }
}

/// The app's own words for the chat screen, in the language it shows.
public struct GhuriChatWords {
    /// The title before a conversation has one.
    public var title: String
    /// Under the title: the app's place, e.g. the garage's name.
    public var subtitle: String?
    /// Under "How can I help?" on the empty screen.
    public var emptyText: String?
    public var starters: [GhuriStarter]
    public init(title: String = "Ghuri AI", subtitle: String? = nil, emptyText: String? = nil, starters: [GhuriStarter] = []) {
        self.title = title
        self.subtitle = subtitle
        self.emptyText = emptyText
        self.starters = starters
    }
}

/// The few words the iOS screen needs that are not chat labels: the list's two groups, the back button to the chat,
/// the photo source choice. `matching(_:)` picks English or Bangla to match the labels.
public struct GhuriScreenWords: Equatable {
    /// The back button's title on the conversation list.
    public var chat: String
    public var today: String
    public var earlier: String
    public var takePhoto: String
    public var choosePhotos: String
    public var showSteps: String

    public init(chat: String, today: String, earlier: String, takePhoto: String, choosePhotos: String, showSteps: String) {
        self.chat = chat
        self.today = today
        self.earlier = earlier
        self.takePhoto = takePhoto
        self.choosePhotos = choosePhotos
        self.showSteps = showSteps
    }

    public static let english = GhuriScreenWords(
        chat: "Chat", today: "Today", earlier: "Earlier", takePhoto: "Take photo", choosePhotos: "Choose photos",
        showSteps: "Show steps"
    )
    public static let bangla = GhuriScreenWords(
        chat: "চ্যাট", today: "আজ", earlier: "আগে", takePhoto: "ছবি তুলুন", choosePhotos: "ছবি বেছে নিন",
        showSteps: "ধাপগুলো দেখুন"
    )

    /// Bangla when the labels are Bangla, else English.
    public static func matching(_ labels: GhuriLabels) -> GhuriScreenWords { labels.bangla ? bangla : english }
}

/// The app's own parts of the screen (level 3). A card slot replaces only the summary or the result: the library still
/// draws the exact values, the buttons and the "Needs your OK" frame, so a custom card cannot skip a confirmation.
public struct GhuriChatSlots {
    /// The mark above "How can I help?" (default: Ghuri's).
    public var emptyMark: AnyView?
    /// By tool name: the confirm card's summary, in place of the product's list of changes.
    public var confirmSummary: [String: (GhuriPendingApproval) -> AnyView]
    /// By tool name: drawn under a finished step, e.g. a job card.
    public var stepResult: [String: (GhuriToolStep) -> AnyView]
    /// Extra buttons in the navigation bar, after history and new chat.
    public var toolbar: AnyView?
    /// An action in the "You're signed out" card, e.g. the app's Sign in button.
    public var signedOutAction: AnyView?

    public init(
        emptyMark: AnyView? = nil, confirmSummary: [String: (GhuriPendingApproval) -> AnyView] = [:],
        stepResult: [String: (GhuriToolStep) -> AnyView] = [:], toolbar: AnyView? = nil, signedOutAction: AnyView? = nil
    ) {
        self.emptyMark = emptyMark
        self.confirmSummary = confirmSummary
        self.stepResult = stepResult
        self.toolbar = toolbar
        self.signedOutAction = signedOutAction
    }
}
