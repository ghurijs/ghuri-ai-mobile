// Binds a GhuriChat (the Kotlin core, from the app's own KMP framework) to the SwiftUI screens of GhuriAIChatUI.
//
// Add this file to the app target once. If the app's KMP framework is not called `Shared`, change the `import Shared`
// line below to its name; nothing else changes. The framework must export the core (`export("org.ghuri:ai-chat:…")`
// or `export(project(":chat"))` in its `binaries.framework { }`).
//
//     let chat = GhuriChat(config: GhuriChatConfig(apiUrl: "https://ai.ghuri.org", locale: "bn", words: words,
//                                                  labels: nil, attachments: AttachmentOptions(…),
//                                                  selections: false),   // true: the app lets the user point at its page
//                          sessions: GhuriSessions(start: { … }, refreshUserToken: { … }, end: { … }),
//                          photos: nil)
//     let source = GhuriChatAdapter(chat: chat, locale: "bn", words: words)
//     GhuriChatView(source: source, words: …)
//
// Nothing here logs or stores anything: the session token stays inside the core, in memory.
import Foundation
import GhuriAIChatUI
import Shared

// MARK: - The source

/// A GhuriChat as a GhuriChatSource.
@MainActor
public final class GhuriChatAdapter: GhuriChatSource {
    public let chat: GhuriChat
    public private(set) var labels: GhuriLabels
    private let converter = GhuriStateConverter()
    private var current: GhuriChatState

    /// `locale` and `words` should be the ones the chat's config has: the labels are made the same way.
    public init(chat: GhuriChat, locale: String?, words: PlaceWords = PlaceWords(place: nil, screen: nil)) {
        self.chat = chat
        labels = GhuriChatAdapter.labels(locale: locale, words: words)
        current = GhuriChatState()
        if let s = chat.state.value as? ChatState { current = converter.state(s) }
    }

    /// The core's labels for `locale` (`bn…` Bangla, else English) with the product's words: switch the screen's
    /// language without a new chat.
    public static func labels(locale: String?, words: PlaceWords = PlaceWords(place: nil, screen: nil)) -> GhuriLabels {
        GhuriLabelsConverter.labels(LabelsKt.labelsFor(locale: locale, words: words, overrides: nil), locale: locale)
    }

    public var state: GhuriChatState { current }

    public func watch(_ onChange: @escaping @MainActor (GhuriChatState) -> Void) -> GhuriCancellable {
        let converter = self.converter
        // The core calls this on the main thread, with the current state first: GhuriChat.watch runs its block on
        // watchDispatcher(), which is Dispatchers.Main on iOS (chat/src/iosMain/.../Platform.ios.kt).
        let handle = chat.watch { [weak self] s in
            MainActor.assumeIsolated {
                let next = converter.state(s)
                self?.current = next
                onChange(next)
            }
        }
        return GhuriCancelBlock { handle.close() }
    }

    public func watchTurnEnds(_ onTurnEnd: @escaping @MainActor (String) -> Void) -> GhuriCancellable {
        // Also on the main thread (GhuriChat.watchEvents uses the same dispatcher).
        let handle = chat.watchEvents { event in
            guard let end = event as? ChatEventTurnEnd else { return }
            let id = end.turn.conversationId
            MainActor.assumeIsolated { onTurnEnd(id) }
        }
        return GhuriCancelBlock { handle.close() }
    }

    // Kotlin suspend functions are called from the main thread; what they throw (a cancelled call) is dropped: the
    // problem, if any, is in the state.
    public func send(_ text: String) async { try? await chat.send(text: text) }

    public func decide(_ decisions: [GhuriDecision]) async {
        let list = decisions.map {
            Decision(
                approvalId: $0.approvalId, approved: $0.approved, reason: $0.reason,
                allowForConversation: $0.allowForConversation ? KotlinBoolean(bool: true) : nil
            )
        }
        try? await chat.decide(decisions: list)
    }

    public func revokeAllowance(_ toolName: String) async { _ = try? await chat.revokeAllowance(toolName: toolName) }
    public func stop() async { try? await chat.stop() }
    public func retry() async { try? await chat.retry() }
    public func dismissProblem() async { try? await chat.dismissProblem() }
    public func reload() async { try? await chat.reload() }
    public func resumeAfterPause() async { try? await chat.resumeAfterPause() }
    public func newConversation() async { try? await chat.doNewConversation() }
    public func continueConversation() async { try? await chat.continueConversation() }
    public func openConversation(_ id: String) async { try? await chat.openConversation(id: id) }
    public func loadCapabilities() async { try? await chat.loadCapabilities() }
    public func appForeground() async { try? await chat.appForeground() }
    public func appBackground() async { try? await chat.appBackground() }
    public func removeUpload(_ id: String) async { try? await chat.removeUpload(id: id) }
    public func retryUpload(_ id: String) async { try? await chat.retryUpload(id: id) }

    public func listConversations(limit: Int, offset: Int) async throws -> GhuriConversationPage {
        do {
            let list = try await chat.listConversations(limit: Int32(limit), offset: Int32(offset))
            return GhuriConversationPage(count: Int(list.count), results: list.results.map(GhuriStateConverter.summary))
        } catch {
            if let e = (error as NSError).userInfo["KotlinException"] as? GhuriChatException {
                throw GhuriChatError(GhuriStateConverter.problem(e.problem))
            }
            throw GhuriChatError(GhuriProblem(.unavailable))
        }
    }

    public func addPhotos(_ photos: [GhuriPhoto]) async -> [String] {
        // One copy each into Kotlin, off the main thread (photos are megabytes).
        let sources = await Task.detached(priority: .userInitiated) {
            photos.map { ForSwiftKt.photoSourceOf(data: $0.data, name: $0.name, contentType: $0.contentType) }
        }.value
        return (try? await chat.addPhotos(photos: sources)) ?? []
    }

    public func addSelection(_ selection: GhuriPageSelection) async -> String? {
        (try? await chat.addSelection(selection: GhuriStateConverter.kotlinSelection(selection))) ?? nil
    }

    public func removeSelection(_ id: String) async { try? await chat.removeSelection(id: id) }
    public func clearSelections() async { try? await chat.clearSelections() }
    public func selectionLimit() -> Int { Int(chat.selectionLimit()) }

    public func attachmentLimits() -> GhuriAttachmentLimits? {
        let l = chat.attachmentLimits()
        return GhuriAttachmentLimits(accept: l.accept, maxCount: Int(l.maxCount), maxBytes: l.maxBytes)
    }
}

// MARK: - The app's backend, from Swift

/// The user is signed out of the app: throw it from `GhuriSessions.start`, and the chat shows "You're signed out".
public struct GhuriSignedOut: Error {
    public init() {}
}

/// A SessionProvider from three Swift closures that call the app's own backend (never Ghuri AI directly).
public final class GhuriSessions: NSObject, SessionProvider {
    public typealias Session = (sessionId: String, sessionToken: String, expiresAt: String)
    private let startSession: () async throws -> Session
    private let refresh: (String) async throws -> Void
    private let endSession: (String) async throws -> Void

    public init(
        start: @escaping () async throws -> Session,
        refreshUserToken: @escaping (String) async throws -> Void,
        end: @escaping (String) async throws -> Void
    ) {
        startSession = start
        refresh = refreshUserToken
        endSession = end
    }

    public func start(completionHandler: @escaping (SessionInfo?, Error?) -> Void) {
        Task {
            do {
                let s = try await startSession()
                completionHandler(SessionInfo(sessionId: s.sessionId, sessionToken: s.sessionToken, expiresAt: s.expiresAt), nil)
            } catch {
                completionHandler(nil, GhuriSessions.kotlinError(error))
            }
        }
    }

    public func refreshUserToken(sessionId: String, completionHandler: @escaping (Error?) -> Void) {
        Task {
            do {
                try await refresh(sessionId)
                completionHandler(nil)
            } catch {
                completionHandler(GhuriSessions.kotlinError(error))
            }
        }
    }

    public func end(sessionId: String, completionHandler: @escaping (Error?) -> Void) {
        Task {
            do {
                try await endSession(sessionId)
                completionHandler(nil)
            } catch {
                completionHandler(GhuriSessions.kotlinError(error))
            }
        }
    }

    /// Signed out reaches the core as its own SignedOutException; anything else as a plain failure.
    static func kotlinError(_ error: Error) -> Error {
        if error is GhuriSignedOut { return SignedOutException(message: nil).asError() }
        return KotlinException(message: "The app's backend failed").asError()
    }
}

/// A PhotoUploader from Swift closures: photos go to the product's own storage (never to Ghuri AI).
public final class GhuriUploads: NSObject, PhotoUploader {
    /// The photo (already scaled, without metadata), its name, type, size in bytes, width and height, and a progress
    /// callback (0…1). Returns the product's attachment.
    public typealias Upload = (Data, String, String, Int64, Int?, Int?, @escaping (Double) -> Void) async throws -> GhuriAttachment
    private let send: Upload
    private let drop: (GhuriAttachment) async -> Void

    public init(upload: @escaping Upload, discard: @escaping (GhuriAttachment) async -> Void = { _ in }) {
        send = upload
        drop = discard
    }

    public func upload(
        bytes: KotlinByteArray, info: UploadInfo, onProgress: @escaping (KotlinDouble) -> Void,
        completionHandler: @escaping (Attachment?, Error?) -> Void
    ) {
        let data = ForSwiftKt.nsDataOf(bytes: bytes)
        Task {
            do {
                let a = try await send(
                    data, info.name, info.contentType, info.size, info.width.map { Int(truncating: $0) },
                    info.height.map { Int(truncating: $0) }, { onProgress(KotlinDouble(double: $0)) }
                )
                completionHandler(GhuriUploads.attachment(a), nil)
            } catch {
                completionHandler(nil, KotlinException(message: "Upload failed").asError())
            }
        }
    }

    public func discard(attachment: Attachment, completionHandler: @escaping (Error?) -> Void) {
        let a = GhuriStateConverter.attachment(attachment)
        Task {
            await drop(a)
            completionHandler(nil)
        }
    }

    static func attachment(_ a: GhuriAttachment) -> Attachment {
        Attachment(
            ref: a.ref, name: a.name, contentType: a.contentType, size: a.size.map { KotlinLong(longLong: $0) },
            width: a.width.map { KotlinInt(int: Int32($0)) }, height: a.height.map { KotlinInt(int: Int32($0)) },
            thumbnailUrl: a.thumbnailURL
        )
    }
}

// MARK: - Kotlin values to Swift values

/// Turns the core's ChatState into a GhuriChatState. Parsed markdown and JSON are kept while their text is the same,
/// so a streaming reply does not parse every earlier part again. Used on the main thread only.
final class GhuriStateConverter {
    private var blocks: [String: (text: String, blocks: [GhuriMarkdownBlock])] = [:]
    private var json: [String: GhuriJSON] = [:]

    func state(_ s: ChatState) -> GhuriChatState {
        let next = GhuriChatState(
            status: Self.status(s.status),
            conversationId: s.conversationId,
            messages: s.messages.map(message),
            pendingApprovals: s.pendingApprovals.map(approval),
            problem: s.problem.map(Self.problem),
            canAttach: s.canAttach,
            uploads: s.uploads.map(Self.upload),
            allowances: s.allowances.map { GhuriAllowance(toolName: $0.toolName, title: $0.title, grantedAt: $0.grantedAt, expiresAt: $0.expiresAt) },
            full: s.full,
            paused: s.paused,
            continuing: s.continuing,
            continuedFrom: s.continuedFrom.map { GhuriContinuedFrom(id: $0.id, title: $0.title) },
            handover: s.handover.map(Self.handover),
            continuedIn: s.continuedIn,
            selections: s.selections.map { GhuriComposerSelection(id: $0.id, selection: Self.selection($0.selection)) },
            canSelect: s.canSelect
        )
        // Forget what the state no longer has.
        if blocks.count > 512 { blocks = [:] }
        if json.count > 2048 { json = [:] }
        return next
    }

    private func message(_ m: ChatMessage) -> GhuriMessage {
        GhuriMessage(id: m.id, role: m.role.name == "User" ? .user : .assistant, parts: m.parts.compactMap(part),
                     notices: m.notices.compactMap(Self.notice))
    }

    static func notice(_ n: ChatNotice) -> GhuriNotice? {
        let kind: GhuriNotice.Kind
        switch n.kind.name {
        case "ModelSwitch": kind = .modelSwitch
        case "ModelLimit": kind = .modelLimit
        default: return nil
        }
        return GhuriNotice(id: n.id, kind: kind, at: Int(n.at), toolName: n.toolName, title: n.title, resetsAt: n.resetsAt)
    }

    private func part(_ p: MessagePart) -> GhuriMessagePart? {
        if let t = p as? TextPart {
            if let hit = blocks[t.id], hit.text == t.text { return .text(id: t.id, text: t.text, blocks: hit.blocks) }
            let b = t.blocks.map(Self.block)
            blocks[t.id] = (t.text, b)
            return .text(id: t.id, text: t.text, blocks: b)
        }
        if let t = p as? ToolPart {
            return .tool(GhuriToolStep(
                toolCallId: t.toolCallId, toolName: t.toolName, title: t.title, preview: t.preview.map(Self.preview),
                input: value(t.input), state: Self.toolState(t.state), approvalId: t.approvalId,
                output: value(OutputKt.parsedOutput(output: t.output)),
                images: (t.images ?? []).map { GhuriToolImage(mediaType: $0.mediaType, data: $0.data, width: $0.width?.intValue, height: $0.height?.intValue) },
                errorText: t.errorText, allowed: t.allowed?.boolValue == true, granted: t.granted?.boolValue == true
            ))
        }
        if let a = p as? AttachmentsPart {
            return .attachments(id: a.id, attachments: a.attachments.map(Self.attachment))
        }
        if let s = p as? SelectionsPart {
            return .selections(id: s.id, selections: s.selections.map(Self.selection))
        }
        return nil
    }

    private func approval(_ a: PendingApproval) -> GhuriPendingApproval {
        GhuriPendingApproval(
            approvalId: a.approvalId, toolCallId: a.toolCallId, toolName: a.toolName, title: a.title, input: value(a.input),
            preview: a.preview.map(Self.preview), allowable: a.allowable?.boolValue == true, started: a.started?.boolValue == true
        )
    }

    /// A JSON value: its exact text (from the core: an object reaches Swift as an NSDictionary) read back, keys in order.
    private func value(_ e: Kotlinx_serialization_jsonJsonElement?) -> GhuriJSON? {
        guard let e else { return nil }
        let text = ForSwiftKt.jsonText(element: e)
        if let hit = json[text] { return hit }
        // Text this parser refuses (nesting deeper than it reads) is kept as it is: never dropped from a card.
        let v = GhuriJSON.parse(text) ?? .raw(text)
        if text.utf8.count < 64 * 1024 { json[text] = v }
        return v
    }

    static func status(_ s: ChatStatus) -> GhuriChatStatus {
        switch s.name {
        case "Sending": return .sending
        case "Streaming": return .streaming
        case "AwaitingApproval": return .awaitingApproval
        case "Loading": return .loading
        default: return .idle
        }
    }

    static func toolState(_ s: ToolState) -> GhuriToolState {
        switch s.name {
        case "Input": return .input
        case "Running": return .running
        case "AwaitingApproval": return .awaitingApproval
        case "Done": return .done
        case "Error": return .error
        default: return .denied
        }
    }

    static func problem(_ p: Problem) -> GhuriProblem {
        GhuriProblem(GhuriProblemCode(rawValue: p.code.wire) ?? .failed, retryAfter: p.retryAfter?.intValue, message: p.message)
    }

    static func preview(_ p: ChangePreview) -> GhuriChangePreview {
        GhuriChangePreview(summary: p.summary, changes: p.changes.map { GhuriChangePreview.Change(label: $0.label, current: $0.current, next: $0.next) })
    }

    static func attachment(_ a: Attachment) -> GhuriAttachment {
        GhuriAttachment(
            ref: a.ref, name: a.name, contentType: a.contentType, size: a.size?.int64Value, width: a.width?.intValue,
            height: a.height?.intValue, thumbnailURL: a.thumbnailUrl
        )
    }

    static func selection(_ s: PageSelection) -> GhuriPageSelection {
        let place = { (p: SourcePlace) in GhuriSourcePlace(file: p.file, line: p.line?.intValue) }
        return GhuriPageSelection(
            label: s.label, source: s.source.map(place), within: (s.within ?? []).map(place), exact: s.exact?.boolValue,
            ref: s.ref.map { GhuriSelectionRef(type: $0.type, id: $0.id) }, tag: s.tag, role: s.role, name: s.name,
            text: s.text,
            box: s.box.map { GhuriSelectionBox(x: Int($0.x), y: Int($0.y), width: Int($0.width), height: Int($0.height)) },
            viewport: s.viewport.map { GhuriSelectionViewport(width: Int($0.width), height: Int($0.height)) },
            page: s.page, version: s.version
        )
    }

    /// A selection the app built in Swift, for the core (which checks and cuts it).
    static func kotlinSelection(_ s: GhuriPageSelection) -> PageSelection {
        let int = { (n: Int) in Int32(clamping: n) }
        let place = { (p: GhuriSourcePlace) in SourcePlace(file: p.file, line: p.line.map { KotlinInt(int: int($0)) }) }
        return PageSelection(
            label: s.label, source: s.source.map(place), within: s.within.isEmpty ? nil : s.within.map(place),
            exact: s.exact.map { KotlinBoolean(bool: $0) }, ref: s.ref.map { SelectionRef(type: $0.type, id: $0.id) },
            tag: s.tag, role: s.role, name: s.name, text: s.text,
            box: s.box.map { SelectionBox(x: int($0.x), y: int($0.y), width: int($0.width), height: int($0.height)) },
            viewport: s.viewport.map { SelectionViewport(width: int($0.width), height: int($0.height)) },
            page: s.page, version: s.version
        )
    }

    static func upload(_ u: Upload) -> GhuriUpload {
        GhuriUpload(
            id: u.id, name: u.name, contentType: u.contentType, size: u.size,
            status: GhuriUploadStatus(rawValue: u.status.name.lowercased()) ?? .failed, progress: u.progress,
            error: u.error.flatMap { GhuriUploadError(rawValue: $0.name.lowercased()) }, message: u.message
        )
    }

    static func handover(_ text: String) -> GhuriHandover {
        let parts = Handover.shared.parts(handover: text)
        return GhuriHandover(summary: parts.summary, lines: parts.lines.map { GhuriHandover.Line(text: $0.text, heading: $0.heading) })
    }

    static func summary(_ c: ConversationSummary) -> GhuriConversationSummary {
        GhuriConversationSummary(
            id: c.id, title: c.title, createdAt: c.createdAt, updatedAt: c.updatedAt, continuedFrom: c.continuedFrom,
            continuedIn: c.continuedIn
        )
    }

    static func block(_ b: MarkdownBlock) -> GhuriMarkdownBlock {
        switch b {
        case let p as MarkdownBlockParagraph: return .paragraph(p.spans.map(span))
        case let h as MarkdownBlockHeading: return .heading(level: Int(h.level), spans: h.spans.map(span))
        case let l as MarkdownBlockListBlock: return .list(ordered: l.ordered, start: Int(l.start), items: l.items.map { $0.map(block) })
        case let c as MarkdownBlockCode: return .code(language: c.language, text: c.text)
        case let q as MarkdownBlockQuote: return .quote(q.blocks.map(block))
        case let t as MarkdownBlockTable: return .table(header: t.header.map { $0.map(span) }, rows: t.rows.map { $0.map { $0.map(span) } })
        default: return .rule
        }
    }

    static func span(_ s: MarkdownSpan) -> GhuriMarkdownSpan {
        switch s {
        case let t as MarkdownSpanText: return .text(t.text)
        case let b as MarkdownSpanBold: return .bold(b.spans.map(span))
        case let i as MarkdownSpanItalic: return .italic(i.spans.map(span))
        case let x as MarkdownSpanStrike: return .strike(x.spans.map(span))
        case let c as MarkdownSpanCode: return .code(c.text)
        case let l as MarkdownSpanLink: return .link(href: l.href, spans: l.spans.map(span))
        default: return .lineBreak
        }
    }
}

// MARK: - Labels

enum GhuriLabelsConverter {
    static func labels(_ k: Labels, locale: String?) -> GhuriLabels {
        let int = { (n: Int) in KotlinInt(int: Int32(clamping: n)) }
        var problems: [GhuriProblemCode: GhuriProblemLabel] = [:]
        for (code, label) in k.problems {
            guard let c = GhuriProblemCode(rawValue: code.wire) else { continue }
            let text = label.text
            problems[c] = GhuriProblemLabel(title: label.title) { s in text(s.map { KotlinInt(int: Int32(clamping: $0)) }) }
        }
        let photo = k.photoProblem
        let f = k.full
        let m = k.many
        return GhuriLabels(
            language: (locale ?? "").lowercased().hasPrefix("bn") ? "bn" : "en",
            picture: k.picture,
            showPicture: { k.showPicture(int($0), int($1)) },
            attachPhoto: k.attachPhoto,
            removePhoto: k.removePhoto,
            retryPhoto: k.retryPhoto,
            photoProblem: { e in
                switch e {
                case .type: return photo.type
                case .size: return photo.size
                case .count: return photo.count
                case .upload: return photo.upload
                }
            },
            photosLimit: { k.photosLimit(int($0), int($1)) },
            placeholder: k.placeholder,
            pausedPlaceholder: k.pausedPlaceholder,
            send: k.send,
            stop: k.stop,
            close: k.close,
            history: k.history,
            newChat: k.newChat,
            conversations: k.conversations,
            searchChats: k.searchChats,
            emptyTitle: k.emptyTitle,
            confirm: k.confirm,
            cancel: k.cancel,
            confirmN: { k.confirmN(int($0)) },
            cancelAll: k.cancelAll,
            changes: { k.changes(int($0)) },
            needsOk: k.needsOk,
            exactValues: k.exactValues,
            unticked: k.unticked,
            showMore: k.showMore,
            showLess: k.showLess,
            confirmed: k.confirmed,
            cancelled: k.cancelled,
            outcomeUnknown: k.outcomeUnknown,
            stepFailed: k.stepFailed,
            running: k.running,
            found: { k.found(int($0)) },
            footer: k.footer,
            footerAllowed: k.footerAllowed,
            newMessageCancels: k.newMessageCancels,
            tryAgain: k.tryAgain,
            reload: k.reload,
            continueLabel: k.continue_,
            continueMessage: k.continueMessage,
            continueSmallerMessage: k.continueSmallerMessage,
            allowChoice: k.allowChoice,
            allowHint: { k.allowHint($0, KotlinBoolean(bool: $1)) },
            allowed: k.allowed,
            confirmedAllowed: k.confirmedAllowed,
            allowanceBar: { k.allowanceBar($0) },
            askEveryTime: k.askEveryTime,
            newConversation: k.newConversation,
            dismiss: k.dismiss,
            full: GhuriFullLabels(
                title: f.title, text: f.text, textWaiting: f.textWaiting, continueLabel: f.continue_,
                startEmpty: f.startEmpty, placeholder: f.placeholder, workingTitle: f.workingTitle,
                workingText: f.workingText, continuedFrom: { f.continuedFrom($0) }, carriedOver: f.carriedOver,
                carriedNote: f.carriedNote, carriedNoteRecord: f.carriedNoteRecord, carryOn: f.carryOn,
                carryOnMessage: f.carryOnMessage, continuedIn: f.continuedIn, open: f.open
            ),
            many: GhuriManyLabels(
                ticked: { m.ticked(int($0), int($1)) },
                showAll: { m.showAll(int($0)) },
                showFewer: m.showFewer,
                details: m.details,
                counts: {
                    m.counts(StepCounts(
                        done: Int32($0.done), failed: Int32($0.failed), cancelled: Int32($0.cancelled),
                        unknown: Int32($0.unknown), running: Int32($0.running)
                    ))
                },
                continued: m.continued,
                fullContinued: m.fullContinued
            ),
            problems: problems,
            noConversations: k.noConversations,
            loading: k.loading,
            removeSelection: k.removeSelection,
            selectionsNote: { k.selectionsNote(int($0)) },
            selectionsNeedWords: k.selectionsNeedWords,
            selectionsNotHere: k.selectionsNotHere,
            modelSwitched: { k.modelSwitched($0) },
            modelLimit: { k.modelLimit($0, $1) }
        )
    }
}
