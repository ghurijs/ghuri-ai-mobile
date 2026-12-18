// The chat's state as Swift values: what the screens draw. It mirrors the core's ChatState (org.ghuri.ai.chat), field
// for field where the screens need it; the adapter (ios/Adapter/GhuriChatAdapter.swift) fills it from a GhuriChat.
// Immutable values: every change is a new one.
import Foundation

/// The chat's status (the core's `ChatStatus`).
public enum GhuriChatStatus: String, Sendable, Equatable {
    /// Ready for a message.
    case idle
    /// Waiting for the reply to start.
    case sending
    /// The reply is arriving.
    case streaming
    /// The reply paused on changes the user must confirm or cancel.
    case awaitingApproval = "awaiting-approval"
    /// Opening a conversation.
    case loading
}

/// The core's problem codes (`ProblemCode`), by their wire names.
public enum GhuriProblemCode: String, Sendable, Equatable, CaseIterable {
    case reconnecting
    case tokenExpired = "token-expired"
    case inProgress = "in-progress"
    case conversationFull = "conversation-full"
    case throttled
    case forbidden
    case storeUnreachable = "store-unreachable"
    case unavailable
    case tooLong = "too-long"
    case answerCut = "answer-cut"
    case stepLimit = "step-limit"
    case cutOff = "cut-off"
    case photosRefused = "photos-refused"
    case selectionsRefused = "selections-refused"
    case paused
    case busy
    case refused
    case failed
    case signedOut = "signed-out"
}

/// Something the user should be told; the words are in `GhuriLabels.problems`.
public struct GhuriProblem: Sendable, Equatable {
    public var code: GhuriProblemCode
    /// Seconds, for `.throttled`.
    public var retryAfter: Int?
    public var message: String?

    public init(_ code: GhuriProblemCode, retryAfter: Int? = nil, message: String? = nil) {
        self.code = code
        self.retryAfter = retryAfter
        self.message = message
    }
}

/// A JSON value, with its object keys in their order and its numbers as written: what a tool was given, exactly.
public indirect enum GhuriJSON: Sendable, Equatable {
    case null
    case bool(Bool)
    /// The number as JSON writes it (`520`, `-1`, `3.5`).
    case number(String)
    case string(String)
    case array([GhuriJSON])
    case object([(key: String, value: GhuriJSON)])
    /// JSON text this parser did not read (too deep, or a form it refuses), kept exactly as the core holds it: what
    /// will be sent is never dropped from a card.
    case raw(String)

    public static func == (a: GhuriJSON, b: GhuriJSON) -> Bool {
        switch (a, b) {
        case (.null, .null): return true
        case let (.bool(x), .bool(y)): return x == y
        case let (.number(x), .number(y)): return x == y
        case let (.string(x), .string(y)): return x == y
        case let (.array(x), .array(y)): return x == y
        case let (.raw(x), .raw(y)): return x == y
        case let (.object(x), .object(y)):
            return x.count == y.count && zip(x, y).allSatisfy { $0.key == $1.key && $0.value == $1.value }
        default: return false
        }
    }

    /// A value of an object, by key.
    public subscript(key: String) -> GhuriJSON? {
        if case let .object(pairs) = self { return pairs.first { $0.key == key }?.value }
        return nil
    }

    /// The text of a string, a number or a boolean (what a line shows); nil for null, arrays and objects.
    public var plainText: String? {
        switch self {
        case let .string(s): return s
        case let .number(n): return n
        case let .bool(b): return b ? "true" : "false"
        default: return nil
        }
    }

    /// Indented JSON, for "Exactly what will be sent": every key and value, nothing left out.
    public var prettyPrinted: String {
        var out = ""
        write(into: &out, indent: 0)
        return out
    }

    private func write(into out: inout String, indent: Int) {
        let pad = String(repeating: "  ", count: indent)
        let inner = String(repeating: "  ", count: indent + 1)
        switch self {
        case .null: out += "null"
        case let .bool(b): out += b ? "true" : "false"
        case let .number(n): out += n
        case let .string(s): out += GhuriJSON.quoted(s)
        case let .raw(text): out += GhuriJSON.visible(text)
        case let .array(items):
            if items.isEmpty { out += "[]"; return }
            out += "[\n"
            for (i, item) in items.enumerated() {
                out += inner
                item.write(into: &out, indent: indent + 1)
                out += i < items.count - 1 ? ",\n" : "\n"
            }
            out += pad + "]"
        case let .object(pairs):
            if pairs.isEmpty { out += "{}"; return }
            out += "{\n"
            for (i, pair) in pairs.enumerated() {
                out += inner + GhuriJSON.quoted(pair.key) + ": "
                pair.value.write(into: &out, indent: indent + 1)
                out += i < pairs.count - 1 ? ",\n" : "\n"
            }
            out += pad + "}"
        }
    }

    static func quoted(_ s: String) -> String {
        var out = "\""
        for scalar in s.unicodeScalars {
            switch scalar {
            case "\"": out += "\\\""
            case "\\": out += "\\\\"
            case "\n": out += "\\n"
            case "\r": out += "\\r"
            case "\t": out += "\\t"
            default:
                if scalar.value < 0x20 || hidden(scalar) {
                    out += String(format: "\\u%04x", scalar.value)
                } else {
                    out.unicodeScalars.append(scalar)
                }
            }
        }
        return out + "\""
    }

    /// Characters that are invisible or change the direction of the text around them (so what is shown could read
    /// differently from what is sent): written as `\uXXXX`.
    static func hidden(_ scalar: Unicode.Scalar) -> Bool {
        switch scalar.value {
        case 0x200B...0x200F, 0x2028, 0x2029, 0x202A...0x202E, 0x2066...0x2069, 0xFEFF: return true
        default: return false
        }
    }

    /// Raw JSON text with the hidden characters escaped (inside its strings JSON reads them the same).
    static func visible(_ text: String) -> String {
        var out = ""
        for scalar in text.unicodeScalars {
            if hidden(scalar) { out += String(format: "\\u%04x", scalar.value) } else { out.unicodeScalars.append(scalar) }
        }
        return out
    }
}

/// The product's own description of a waiting change (display text from the product).
public struct GhuriChangePreview: Sendable, Equatable {
    public struct Change: Sendable, Equatable {
        public var label: String
        public var current: String?
        public var next: String
        public init(label: String, current: String? = nil, next: String) {
            self.label = label
            self.current = current
            self.next = next
        }
    }

    public var summary: String
    public var changes: [Change]
    public init(summary: String, changes: [Change] = []) {
        self.summary = summary
        self.changes = changes
    }
}

/// The state of a tool step (the core's `ToolState`).
public enum GhuriToolState: String, Sendable, Equatable {
    /// The AI is still writing the call.
    case input
    case running
    /// A change waiting for the user's decision (drawn on the confirm card, not as a step).
    case awaitingApproval = "awaiting-approval"
    case done
    case error
    /// The user cancelled it.
    case denied

    var isActive: Bool { self == .input || self == .running }
}

/// A picture a tool returned, base64 (untrusted: decoded with limits, see `GhuriPictures`).
public struct GhuriToolImage: Sendable, Equatable {
    public var mediaType: String
    public var data: String
    public var width: Int?
    public var height: Int?
    public init(mediaType: String, data: String, width: Int? = nil, height: Int? = nil) {
        self.mediaType = mediaType
        self.data = data
        self.width = width
        self.height = height
    }
}

/// One step of the AI's work: a tool it called (the core's `ToolPart`).
public struct GhuriToolStep: Sendable, Equatable, Identifiable {
    public var id: String { toolCallId }
    public var toolCallId: String
    public var toolName: String
    /// The tool's human title from the product's MCP server.
    public var title: String?
    public var preview: GhuriChangePreview?
    public var input: GhuriJSON?
    public var state: GhuriToolState
    public var approvalId: String?
    /// The result, with JSON sent as text already parsed (the core's `parsedOutput`).
    public var output: GhuriJSON?
    public var images: [GhuriToolImage]
    public var errorText: String?
    /// It ran on an allowance, without a card.
    public var allowed: Bool
    /// The user confirmed it with "Allow for this conversation".
    public var granted: Bool

    public init(
        toolCallId: String, toolName: String, title: String? = nil, preview: GhuriChangePreview? = nil,
        input: GhuriJSON? = nil, state: GhuriToolState, approvalId: String? = nil, output: GhuriJSON? = nil,
        images: [GhuriToolImage] = [], errorText: String? = nil, allowed: Bool = false, granted: Bool = false
    ) {
        self.toolCallId = toolCallId
        self.toolName = toolName
        self.title = title
        self.preview = preview
        self.input = input
        self.state = state
        self.approvalId = approvalId
        self.output = output
        self.images = images
        self.errorText = errorText
        self.allowed = allowed
        self.granted = granted
    }

    /// The title to show: the product's, else the tool's name.
    public var displayTitle: String {
        if let t = title, !t.trimmingCharacters(in: .whitespaces).isEmpty { return t }
        return toolName
    }
}

/// A photo on the product's storage.
public struct GhuriAttachment: Sendable, Equatable {
    public var ref: String
    public var name: String
    public var contentType: String
    public var size: Int64?
    public var width: Int?
    public var height: Int?
    /// A picture of it on the product's own host (https), for display.
    public var thumbnailURL: String?
    public init(ref: String, name: String, contentType: String, size: Int64? = nil, width: Int? = nil, height: Int? = nil, thumbnailURL: String? = nil) {
        self.ref = ref
        self.name = name
        self.contentType = contentType
        self.size = size
        self.width = width
        self.height = height
        self.thumbnailURL = thumbnailURL
    }
}

/// A file and line of the product's code (a selection's `source` and `within`).
public struct GhuriSourcePlace: Sendable, Equatable {
    public var file: String
    public var line: Int?
    public init(file: String, line: Int? = nil) {
        self.file = file
        self.line = line
    }
}

/// The product's own reference to a selected thing, e.g. `section` / `home/2`.
public struct GhuriSelectionRef: Sendable, Equatable {
    public var type: String
    public var id: String
    public init(type: String, id: String) {
        self.type = type
        self.id = id
    }
}

/// Where the element was on the page, in CSS pixels (whole numbers).
public struct GhuriSelectionBox: Sendable, Equatable {
    public var x: Int
    public var y: Int
    public var width: Int
    public var height: Int
    public init(x: Int, y: Int, width: Int, height: Int) {
        self.x = x
        self.y = y
        self.width = width
        self.height = height
    }
}

/// The page's viewport when it was picked, in CSS pixels.
public struct GhuriSelectionViewport: Sendable, Equatable {
    public var width: Int
    public var height: Int
    public init(width: Int, height: Int) {
        self.width = width
        self.height = height
    }
}

/// Something the user pointed at on the app's page (the web widget's `PageSelection`): no picture, a short
/// description of it. Only `label` is required; the core cuts the text fields to Ghuri AI's limits.
public struct GhuriPageSelection: Sendable, Equatable {
    /// What the chip shows, e.g. `Heading "Eid sale" · Hero.tsx` (at most 80 characters).
    public var label: String
    /// The file and line of the product's code that made it.
    public var source: GhuriSourcePlace?
    /// Files it sits inside, nearest first (at most 3).
    public var within: [GhuriSourcePlace]
    /// `source` is on the element itself (false: on an element around it).
    public var exact: Bool?
    public var ref: GhuriSelectionRef?
    public var tag: String?
    public var role: String?
    /// Its accessible name (at most 80).
    public var name: String?
    /// Its visible text (at most 160).
    public var text: String?
    public var box: GhuriSelectionBox?
    public var viewport: GhuriSelectionViewport?
    /// A path on the app's page, e.g. `/collections/eid`.
    public var page: String?
    /// A version label of what was shown, e.g. `draft v4`.
    public var version: String?

    public init(
        label: String, source: GhuriSourcePlace? = nil, within: [GhuriSourcePlace] = [], exact: Bool? = nil,
        ref: GhuriSelectionRef? = nil, tag: String? = nil, role: String? = nil, name: String? = nil, text: String? = nil,
        box: GhuriSelectionBox? = nil, viewport: GhuriSelectionViewport? = nil, page: String? = nil, version: String? = nil
    ) {
        self.label = label
        self.source = source
        self.within = within
        self.exact = exact
        self.ref = ref
        self.tag = tag
        self.role = role
        self.name = name
        self.text = text
        self.box = box
        self.viewport = viewport
        self.page = page
        self.version = version
    }
}

/// A selection waiting in the composer: `id` is the core's own (for `removeSelection`).
public struct GhuriComposerSelection: Sendable, Equatable, Identifiable {
    public var id: String
    public var selection: GhuriPageSelection
    public init(id: String, selection: GhuriPageSelection) {
        self.id = id
        self.selection = selection
    }
}

/// One part of a message.
public enum GhuriMessagePart: Sendable, Equatable {
    /// Words, with the reply's markdown already parsed by the core into blocks (no HTML, ever).
    case text(id: String, text: String, blocks: [GhuriMarkdownBlock])
    case tool(GhuriToolStep)
    case attachments(id: String, attachments: [GhuriAttachment])
    /// What a user message pointed at on the app's page.
    case selections(id: String, selections: [GhuriPageSelection])
}

public enum GhuriRole: String, Sendable, Equatable {
    case user
    case assistant
}

/// A quiet line in a reply that is neither the assistant's words nor a step (the core's `ChatNotice`).
public struct GhuriNotice: Sendable, Equatable, Identifiable {
    /// More may come: a screen draws nothing for one it does not know.
    public struct Kind: RawRepresentable, Sendable, Hashable {
        public let rawValue: String
        public init(rawValue: String) { self.rawValue = rawValue }
        /// A stronger model does the rest of the turn (`GhuriLabels.modelSwitched`).
        public static let modelSwitch = Kind(rawValue: "model-switch")
        /// The month's use of stronger models is at its limit (`GhuriLabels.modelLimit`).
        public static let modelLimit = Kind(rawValue: "model-limit")
    }

    public var id: String
    public var kind: Kind
    /// Its place: how many of the message's `parts` come before it.
    public var at: Int
    /// `.modelSwitch`: the tool whose rule started it, and its human title.
    public var toolName: String?
    public var title: String?
    /// `.modelLimit`: when stronger models are back (ISO 8601).
    public var resetsAt: String?
    public init(id: String, kind: Kind, at: Int, toolName: String? = nil, title: String? = nil, resetsAt: String? = nil) {
        self.id = id
        self.kind = kind
        self.at = at
        self.toolName = toolName
        self.title = title
        self.resetsAt = resetsAt
    }
}

public struct GhuriMessage: Sendable, Equatable, Identifiable {
    public var id: String
    public var role: GhuriRole
    public var parts: [GhuriMessagePart]
    /// Lines to draw between the parts, in order.
    public var notices: [GhuriNotice]
    public init(id: String, role: GhuriRole, parts: [GhuriMessagePart], notices: [GhuriNotice] = []) {
        self.id = id
        self.role = role
        self.parts = parts
        self.notices = notices
    }
}

/// A change waiting for the user's decision.
public struct GhuriPendingApproval: Sendable, Equatable, Identifiable {
    public var id: String { approvalId }
    public var approvalId: String
    public var toolCallId: String
    public var toolName: String
    public var title: String?
    /// Exactly what will be sent.
    public var input: GhuriJSON?
    public var preview: GhuriChangePreview?
    /// The user may answer with "Allow for this conversation".
    public var allowable: Bool
    /// Confirmed before and started, but its result was lost: deciding it closes it as "outcome unknown".
    public var started: Bool

    public init(
        approvalId: String, toolCallId: String, toolName: String, title: String? = nil, input: GhuriJSON? = nil,
        preview: GhuriChangePreview? = nil, allowable: Bool = false, started: Bool = false
    ) {
        self.approvalId = approvalId
        self.toolCallId = toolCallId
        self.toolName = toolName
        self.title = title
        self.input = input
        self.preview = preview
        self.allowable = allowable
        self.started = started
    }

    public var displayTitle: String {
        if let t = title, !t.trimmingCharacters(in: .whitespaces).isEmpty { return t }
        return toolName
    }

    /// The change's lines: the product's preview, else the input's plain values (in order).
    public var rows: [(label: String, value: String)] {
        let read = GhuriReadable.text
        if let changes = preview?.changes, !changes.isEmpty {
            return changes.map { c in (c.label, c.current.map { "\(read($0)) → \(read(c.next))" } ?? read(c.next)) }
        }
        guard case let .object(pairs)? = input else { return [] }
        // A page body (HTML) is shown as its words; the exact value is under "Exactly what will be sent".
        return pairs.compactMap { pair in pair.value.plainText.map { (pair.key, read($0)) } }
    }
}

/// A decision on one waiting change. The screens make one for every change a card drew.
public struct GhuriDecision: Sendable, Equatable {
    public var approvalId: String
    public var approved: Bool
    public var reason: String?
    /// Confirm and let later calls of the same tool in this conversation run without a card.
    public var allowForConversation: Bool
    public init(approvalId: String, approved: Bool, reason: String? = nil, allowForConversation: Bool = false) {
        self.approvalId = approvalId
        self.approved = approved
        self.reason = reason
        self.allowForConversation = allowForConversation
    }
}

/// A tool allowed for this conversation.
public struct GhuriAllowance: Sendable, Equatable {
    public var toolName: String
    public var title: String?
    public var grantedAt: String
    public var expiresAt: String
    public init(toolName: String, title: String? = nil, grantedAt: String, expiresAt: String) {
        self.toolName = toolName
        self.title = title
        self.grantedAt = grantedAt
        self.expiresAt = expiresAt
    }
}

public enum GhuriUploadStatus: String, Sendable, Equatable {
    case preparing, uploading, ready, failed
}

public enum GhuriUploadError: String, Sendable, Equatable {
    case type, size, count, upload
}

/// A photo added to the message being written.
public struct GhuriUpload: Sendable, Equatable, Identifiable {
    public var id: String
    public var name: String
    public var contentType: String
    public var size: Int64
    public var status: GhuriUploadStatus
    public var progress: Double
    public var error: GhuriUploadError?
    public var message: String?
    public init(id: String, name: String, contentType: String, size: Int64, status: GhuriUploadStatus, progress: Double, error: GhuriUploadError? = nil, message: String? = nil) {
        self.id = id
        self.name = name
        self.contentType = contentType
        self.size = size
        self.status = status
        self.progress = progress
        self.error = error
        self.message = message
    }
}

public struct GhuriContinuedFrom: Sendable, Equatable {
    public var id: String
    public var title: String
    public init(id: String, title: String) {
        self.id = id
        self.title = title
    }
}

/// "What I carried over", as lines (the core's `Handover.parts`).
public struct GhuriHandover: Sendable, Equatable {
    public struct Line: Sendable, Equatable {
        public var text: String
        public var heading: Bool
        public init(text: String, heading: Bool) {
            self.text = text
            self.heading = heading
        }
    }

    /// Whether the model's summary is in it (else the record stands alone).
    public var summary: Bool
    public var lines: [Line]
    public init(summary: Bool, lines: [Line]) {
        self.summary = summary
        self.lines = lines
    }
}

/// The one thing the screens read.
public struct GhuriChatState: Sendable, Equatable {
    public var status: GhuriChatStatus
    public var conversationId: String?
    public var messages: [GhuriMessage]
    public var pendingApprovals: [GhuriPendingApproval]
    public var problem: GhuriProblem?
    /// Photos can be added here.
    public var canAttach: Bool
    public var uploads: [GhuriUpload]
    public var allowances: [GhuriAllowance]
    public var full: Bool
    public var paused: Bool
    public var continuing: Bool
    public var continuedFrom: GhuriContinuedFrom?
    public var handover: GhuriHandover?
    public var continuedIn: String?
    /// What the user pointed at on the app's page, waiting in the composer (chips above the box).
    public var selections: [GhuriComposerSelection]
    /// Whether the open conversation takes `selections` (false with selections waiting: they cannot be sent here).
    public var canSelect: Bool

    public init(
        status: GhuriChatStatus = .idle, conversationId: String? = nil, messages: [GhuriMessage] = [],
        pendingApprovals: [GhuriPendingApproval] = [], problem: GhuriProblem? = nil, canAttach: Bool = false,
        uploads: [GhuriUpload] = [], allowances: [GhuriAllowance] = [], full: Bool = false, paused: Bool = false,
        continuing: Bool = false, continuedFrom: GhuriContinuedFrom? = nil, handover: GhuriHandover? = nil,
        continuedIn: String? = nil, selections: [GhuriComposerSelection] = [], canSelect: Bool = false
    ) {
        self.status = status
        self.conversationId = conversationId
        self.messages = messages
        self.pendingApprovals = pendingApprovals
        self.problem = problem
        self.canAttach = canAttach
        self.uploads = uploads
        self.allowances = allowances
        self.full = full
        self.paused = paused
        self.continuing = continuing
        self.continuedFrom = continuedFrom
        self.handover = handover
        self.continuedIn = continuedIn
        self.selections = selections
        self.canSelect = canSelect
    }

    /// Whether a message can be written now (not full, paused, read-only or loading).
    public var canWrite: Bool {
        !full && !paused && continuedIn == nil && !continuing && status != .loading
    }

    /// A reply is being written.
    public var busy: Bool { status == .sending || status == .streaming }
}

/// A conversation in the list.
public struct GhuriConversationSummary: Sendable, Equatable, Identifiable {
    public var id: String
    public var title: String
    public var createdAt: String
    public var updatedAt: String
    public var continuedFrom: String?
    public var continuedIn: String?
    public init(id: String, title: String, createdAt: String, updatedAt: String, continuedFrom: String? = nil, continuedIn: String? = nil) {
        self.id = id
        self.title = title
        self.createdAt = createdAt
        self.updatedAt = updatedAt
        self.continuedFrom = continuedFrom
        self.continuedIn = continuedIn
    }
}

/// One page of the conversation list.
public struct GhuriConversationPage: Sendable, Equatable {
    public var count: Int
    public var results: [GhuriConversationSummary]
    public init(count: Int, results: [GhuriConversationSummary]) {
        self.count = count
        self.results = results
    }
}

/// The photo limits (the core's `AttachmentLimits`).
public struct GhuriAttachmentLimits: Sendable, Equatable {
    public var accept: [String]
    public var maxCount: Int
    public var maxBytes: Int64
    public init(accept: [String], maxCount: Int, maxBytes: Int64) {
        self.accept = accept
        self.maxCount = maxCount
        self.maxBytes = maxBytes
    }
}

/// A photo the user picked, as it was read; the core scales it and drops its metadata before upload.
public struct GhuriPhoto: Sendable {
    public var data: Data
    public var name: String
    public var contentType: String
    public init(data: Data, name: String, contentType: String) {
        self.data = data
        self.name = name
        self.contentType = contentType
    }
}

/// A list request that failed: `problem` says what to tell the user.
public struct GhuriChatError: Error, Sendable, Equatable {
    public var problem: GhuriProblem
    public init(_ problem: GhuriProblem) { self.problem = problem }
}
