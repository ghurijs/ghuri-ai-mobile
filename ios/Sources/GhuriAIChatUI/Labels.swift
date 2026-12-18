// The chat's own words, in the chat's language: the core's Labels (English and Bangla, with the product's words for
// its place and screen), carried over by the adapter. Every field is a `var`, so an app changes any one of them:
//
//     var labels = chat.labels
//     labels.send = "Ask"

/// A problem's wording; `text` takes `retryAfter` (seconds, for `.throttled`).
public struct GhuriProblemLabel {
    public var title: String
    public var text: (Int?) -> String
    public init(title: String, text: @escaping (Int?) -> String) {
        self.title = title
        self.text = text
    }

    public init(title: String, text: String) {
        self.init(title: title) { _ in text }
    }
}

/// How the steps of one tool ended, for a folded line.
public struct GhuriStepCounts: Equatable {
    public var done = 0
    public var failed = 0
    public var cancelled = 0
    public var unknown = 0
    public var running = 0
    public init(done: Int = 0, failed: Int = 0, cancelled: Int = 0, unknown: Int = 0, running: Int = 0) {
        self.done = done
        self.failed = failed
        self.cancelled = cancelled
        self.unknown = unknown
        self.running = running
    }
}

/// "This conversation is full", the hand-over and the links between the two conversations.
public struct GhuriFullLabels {
    public var title: String
    public var text: String
    public var textWaiting: String
    public var continueLabel: String
    public var startEmpty: String
    public var placeholder: String
    public var workingTitle: String
    public var workingText: String
    public var continuedFrom: (String) -> String
    public var carriedOver: String
    public var carriedNote: String
    public var carriedNoteRecord: String
    public var carryOn: String
    public var carryOnMessage: String
    public var continuedIn: String
    public var open: String

    public init(
        title: String, text: String, textWaiting: String, continueLabel: String, startEmpty: String, placeholder: String,
        workingTitle: String, workingText: String, continuedFrom: @escaping (String) -> String, carriedOver: String,
        carriedNote: String, carriedNoteRecord: String, carryOn: String, carryOnMessage: String, continuedIn: String,
        open: String
    ) {
        self.title = title
        self.text = text
        self.textWaiting = textWaiting
        self.continueLabel = continueLabel
        self.startEmpty = startEmpty
        self.placeholder = placeholder
        self.workingTitle = workingTitle
        self.workingText = workingText
        self.continuedFrom = continuedFrom
        self.carriedOver = carriedOver
        self.carriedNote = carriedNote
        self.carriedNoteRecord = carriedNoteRecord
        self.carryOn = carryOn
        self.carryOnMessage = carryOnMessage
        self.continuedIn = continuedIn
        self.open = open
    }
}

/// Many changes of one tool: the compact list, folded steps, the list's marks.
public struct GhuriManyLabels {
    /// "18 ticked", "4 of 5 ticked"
    public var ticked: (_ ticked: Int, _ of: Int) -> String
    public var showAll: (Int) -> String
    public var showFewer: String
    /// The control that opens a line to its exact values.
    public var details: String
    /// "17 done · 1 failed"
    public var counts: (GhuriStepCounts) -> String
    public var continued: String
    public var fullContinued: String

    public init(
        ticked: @escaping (Int, Int) -> String, showAll: @escaping (Int) -> String, showFewer: String, details: String,
        counts: @escaping (GhuriStepCounts) -> String, continued: String, fullContinued: String
    ) {
        self.ticked = ticked
        self.showAll = showAll
        self.showFewer = showFewer
        self.details = details
        self.counts = counts
        self.continued = continued
        self.fullContinued = fullContinued
    }
}

/// Every label the screens draw.
public struct GhuriLabels {
    /// `en` or `bn`: the language of these labels (dates and the few screen words follow it).
    public var language: String
    public var picture: String
    public var showPicture: (_ n: Int, _ of: Int) -> String
    public var attachPhoto: String
    public var removePhoto: String
    public var retryPhoto: String
    public var photoProblem: (GhuriUploadError) -> String
    public var photosLimit: (_ count: Int, _ mb: Int) -> String
    public var placeholder: String
    public var pausedPlaceholder: String
    public var send: String
    public var stop: String
    public var close: String
    public var history: String
    public var newChat: String
    public var conversations: String
    public var searchChats: String
    public var emptyTitle: String
    public var confirm: String
    public var cancel: String
    public var confirmN: (Int) -> String
    public var cancelAll: String
    public var changes: (Int) -> String
    public var needsOk: String
    public var exactValues: String
    public var unticked: String
    public var showMore: String
    public var showLess: String
    public var confirmed: String
    public var cancelled: String
    public var outcomeUnknown: String
    public var stepFailed: String
    public var running: String
    public var found: (Int) -> String
    public var footer: String
    public var footerAllowed: String
    public var newMessageCancels: String
    public var tryAgain: String
    public var reload: String
    public var continueLabel: String
    public var continueMessage: String
    public var continueSmallerMessage: String
    public var allowChoice: String
    public var allowHint: (_ tools: [String], _ othersAsk: Bool) -> String
    public var allowed: String
    public var confirmedAllowed: String
    public var allowanceBar: (String) -> String
    public var askEveryTime: String
    public var newConversation: String
    public var dismiss: String
    public var full: GhuriFullLabels
    public var many: GhuriManyLabels
    public var problems: [GhuriProblemCode: GhuriProblemLabel]
    public var noConversations: String
    public var loading: String
    /// A selection chip's remove button.
    public var removeSelection: String
    /// Under the chips once words are written: the limit.
    public var selectionsNote: (_ max: Int) -> String
    /// Under the chips before any words: selections go only with words.
    public var selectionsNeedWords: String
    /// Above the chips in a conversation that cannot take them.
    public var selectionsNotHere: String
    /// A stronger model (never named) took over for the work of `toolName`. Another product's rules need other words.
    public var modelSwitched: (_ toolName: String) -> String
    /// The month's use of stronger models is spent: `month` is the one used up, `date` when it is back ("1 January").
    public var modelLimit: (_ date: String, _ month: String) -> String

    public init(
        language: String, picture: String, showPicture: @escaping (Int, Int) -> String, attachPhoto: String,
        removePhoto: String, retryPhoto: String, photoProblem: @escaping (GhuriUploadError) -> String,
        photosLimit: @escaping (Int, Int) -> String, placeholder: String, pausedPlaceholder: String, send: String,
        stop: String, close: String, history: String, newChat: String, conversations: String, searchChats: String,
        emptyTitle: String, confirm: String, cancel: String, confirmN: @escaping (Int) -> String, cancelAll: String,
        changes: @escaping (Int) -> String, needsOk: String, exactValues: String, unticked: String, showMore: String,
        showLess: String, confirmed: String, cancelled: String, outcomeUnknown: String, stepFailed: String,
        running: String, found: @escaping (Int) -> String, footer: String, footerAllowed: String,
        newMessageCancels: String, tryAgain: String, reload: String, continueLabel: String, continueMessage: String,
        continueSmallerMessage: String, allowChoice: String, allowHint: @escaping ([String], Bool) -> String,
        allowed: String, confirmedAllowed: String, allowanceBar: @escaping (String) -> String, askEveryTime: String,
        newConversation: String, dismiss: String, full: GhuriFullLabels, many: GhuriManyLabels,
        problems: [GhuriProblemCode: GhuriProblemLabel], noConversations: String, loading: String,
        removeSelection: String = "Remove",
        selectionsNote: @escaping (Int) -> String = { "Up to \($0). Pointing at another replaces the oldest." },
        selectionsNeedWords: String = "Say what to change.",
        selectionsNotHere: String = "This conversation can't take these. Start a new conversation to send them.",
        modelSwitched: @escaping (String) -> String = { _ in "Switched to design mode" },
        modelLimit: @escaping (String, String) -> String = { date, month in
            "This store has used its advanced help for \(month). I can still help with simpler work. Full help is back on \(date)."
        }
    ) {
        self.language = language
        self.picture = picture
        self.showPicture = showPicture
        self.attachPhoto = attachPhoto
        self.removePhoto = removePhoto
        self.retryPhoto = retryPhoto
        self.photoProblem = photoProblem
        self.photosLimit = photosLimit
        self.placeholder = placeholder
        self.pausedPlaceholder = pausedPlaceholder
        self.send = send
        self.stop = stop
        self.close = close
        self.history = history
        self.newChat = newChat
        self.conversations = conversations
        self.searchChats = searchChats
        self.emptyTitle = emptyTitle
        self.confirm = confirm
        self.cancel = cancel
        self.confirmN = confirmN
        self.cancelAll = cancelAll
        self.changes = changes
        self.needsOk = needsOk
        self.exactValues = exactValues
        self.unticked = unticked
        self.showMore = showMore
        self.showLess = showLess
        self.confirmed = confirmed
        self.cancelled = cancelled
        self.outcomeUnknown = outcomeUnknown
        self.stepFailed = stepFailed
        self.running = running
        self.found = found
        self.footer = footer
        self.footerAllowed = footerAllowed
        self.newMessageCancels = newMessageCancels
        self.tryAgain = tryAgain
        self.reload = reload
        self.continueLabel = continueLabel
        self.continueMessage = continueMessage
        self.continueSmallerMessage = continueSmallerMessage
        self.allowChoice = allowChoice
        self.allowHint = allowHint
        self.allowed = allowed
        self.confirmedAllowed = confirmedAllowed
        self.allowanceBar = allowanceBar
        self.askEveryTime = askEveryTime
        self.newConversation = newConversation
        self.dismiss = dismiss
        self.full = full
        self.many = many
        self.problems = problems
        self.noConversations = noConversations
        self.loading = loading
        self.removeSelection = removeSelection
        self.selectionsNote = selectionsNote
        self.selectionsNeedWords = selectionsNeedWords
        self.selectionsNotHere = selectionsNotHere
        self.modelSwitched = modelSwitched
        self.modelLimit = modelLimit
    }

    /// A problem's wording (a code the labels lack falls back to "Something went wrong").
    public func problem(_ code: GhuriProblemCode) -> GhuriProblemLabel {
        problems[code] ?? problems[.failed] ?? GhuriProblemLabel(title: code.rawValue, text: "")
    }

    var bangla: Bool { language == "bn" }
}
