// The adapter against the real Kotlin core (the Shared framework): labels in both languages with GoGarageBD's words,
// state conversion field by field, a real GhuriChat watched and stopped, signed-out reaching the screen. No test
// reaches the network: the chat's sessions fail before any request, and its URL never resolves.
import GhuriAIChatUI
import Shared
import XCTest

@MainActor
final class AdapterTests: XCTestCase {
    func testLabelsComeFromTheCoreInBothLanguagesWithTheGaragesWords() {
        let en = GhuriChatAdapter.labels(locale: "en", words: GoGarageKt.GoGarageWords)
        XCTAssertEqual(en.language, "en")
        XCTAssertEqual(en.confirmN(22), "Confirm 22")
        XCTAssertEqual(en.many.ticked(4, 5), "4 of 5 ticked")
        XCTAssertEqual(en.many.ticked(18, 18), "18 ticked")
        XCTAssertEqual(en.problem(.storeUnreachable).title, "Couldn't reach your garage")
        XCTAssertEqual(en.problem(.photosRefused).text(nil), "Nothing was sent. Send your message without photos, or upload them in the app.")
        XCTAssertEqual(en.problem(.throttled).text(20), "Please wait 20 seconds before sending another.")
        XCTAssertEqual(en.allowHint(["Add part to job"], false), "Add part to job won't ask again in this chat. Other kinds of changes still ask.")
        XCTAssertEqual(en.many.counts(GhuriStepCounts(done: 24)), "24 done")
        XCTAssertEqual(en.photoProblem(.upload), "Upload failed")
        XCTAssertEqual(en.full.continueLabel, "Continue in a new conversation")
        XCTAssertEqual(en.continueLabel, "Continue")
        XCTAssertEqual(en.problems.count, GhuriProblemCode.allCases.count, "every problem has its words")

        let bn = GhuriChatAdapter.labels(locale: "bn", words: GoGarageKt.GoGarageWords)
        XCTAssertEqual(bn.language, "bn")
        XCTAssertEqual(bn.confirmN(22), "২২টি নিশ্চিত করুন")
        XCTAssertEqual(bn.problem(.storeUnreachable).title, "গ্যারেজে পৌঁছানো যায়নি")
        XCTAssertEqual(bn.problem(.busy).title, "অ্যাসিস্ট্যান্ট এখন ব্যস্ত")
        XCTAssertEqual(bn.dismiss, "ঠিক আছে")
        XCTAssertEqual(GhuriScreenWords.matching(bn), .bangla)
        XCTAssertEqual(GhuriScreenWords.matching(en), .english)
    }

    func testTheCoresStateBecomesSwiftValues() throws {
        let input = try ForSwiftKt.jsonElementOf(text: #"{"job":1042,"part":"BP-220","quantity":1.50}"#)
        let output = try ForSwiftKt.jsonElementOf(text: #""{\"results\":[1,2,3]}""#)
        let tool = ToolPart(
            toolCallId: "t1", toolName: "add_part_to_job", title: "Add part to job",
            preview: ChangePreview(summary: "Add", changes: [ChangePreview.Change(label: "Stock", current: "3", next: "2")]),
            input: input, state: ToolState.done, approvalId: "ap0", output: output, images: nil, errorText: nil,
            allowed: KotlinBoolean(bool: true), granted: nil
        )
        let state = ChatState(
            status: ChatStatus.awaitingapproval, conversationId: "c1",
            messages: [
                ChatMessage(id: "u1", role: Role.user, parts: [TextPart(id: "u1-t", text: "Hi **there**")]),
                ChatMessage(id: "a1", role: Role.assistant, parts: [tool, TextPart(id: "a1-t", text: "- **Bosch**: 3\n- [site](https://gogarage.app)")]),
            ],
            pendingApprovals: [PendingApproval(approvalId: "ap1", toolCallId: "t2", toolName: "adjust_part_stock", title: nil, input: input, preview: nil, allowable: KotlinBoolean(bool: true), started: nil)],
            problem: Problem(code: ProblemCode.throttled, retryAfter: KotlinInt(int: 20), message: nil),
            lastTurn: nil, canAttach: true,
            uploads: [Upload(id: "f1", name: "a.jpg", contentType: "image/jpeg", size: 10, status: UploadStatus.failed, progress: 0, error: UploadError.upload, message: nil, attachment: nil)],
            selections: [], canSelect: false,
            allowances: [Allowance(toolName: "add_part_to_job", title: "Add part to job", grantedAt: "g", expiresAt: "e")],
            full: false, paused: false, continuing: false, continuedFrom: ContinuedFrom(id: "c0", title: "Before"),
            handover: "<handover>\nThis conversation continues an earlier one.\n\nSummary, written by the assistant at the end of that conversation:\n- One\n</handover>",
            continuedIn: nil
        )
        let s = GhuriStateConverter().state(state)
        XCTAssertEqual(s.status, .awaitingApproval)
        XCTAssertEqual(s.conversationId, "c1")
        XCTAssertEqual(s.messages.map(\.role), [.user, .assistant])
        guard case let .tool(step) = s.messages[1].parts[0] else { return XCTFail("a step") }
        XCTAssertEqual(step.input?.prettyPrinted, "{\n  \"job\": 1042,\n  \"part\": \"BP-220\",\n  \"quantity\": 1.50\n}", "order and numbers as sent")
        XCTAssertEqual(step.state, .done)
        XCTAssertTrue(step.allowed)
        XCTAssertFalse(step.granted)
        XCTAssertEqual(step.preview?.changes.first?.current, "3")
        XCTAssertEqual(step.output?["results"], .array([.number("1"), .number("2"), .number("3")]), "JSON sent as text is read")
        guard case let .text(_, _, blocks) = s.messages[1].parts[1] else { return XCTFail("text") }
        XCTAssertEqual(blocks, [.list(ordered: false, start: 1, items: [
            [.paragraph([.bold([.text("Bosch")]), .text(": 3")])],
            [.paragraph([.link(href: "https://gogarage.app", spans: [.text("site")])])],
        ])])
        XCTAssertEqual(s.pendingApprovals.first?.allowable, true)
        XCTAssertEqual(s.pendingApprovals.first?.started, false)
        XCTAssertEqual(s.problem, GhuriProblem(.throttled, retryAfter: 20))
        XCTAssertEqual(s.uploads.first?.status, .failed)
        XCTAssertEqual(s.uploads.first?.error, .upload)
        XCTAssertEqual(s.allowances.first?.toolName, "add_part_to_job")
        XCTAssertEqual(s.continuedFrom, GhuriContinuedFrom(id: "c0", title: "Before"))
        XCTAssertEqual(s.handover?.summary, true)
        XCTAssertEqual(s.handover?.lines.map(\.text), ["Summary, written by the assistant at the end of that conversation:", "- One"])
    }

    func testNoticesAndTheirWordsComeFromTheCore() {
        let message = ChatMessage(id: "a1", role: Role.assistant, parts: [TextPart(id: "t", text: "Hi")], notices: [
            ChatNotice(id: "n1", kind: ChatNoticeKind.modelswitch, at: 1, toolName: "theme_files_write", title: "Edit design files", resetsAt: nil),
            ChatNotice(id: "n2", kind: ChatNoticeKind.modellimit, at: 1, toolName: nil, title: nil, resetsAt: "2027-01-01T00:00:00.000Z"),
        ])
        XCTAssertEqual(message.notices.compactMap(GhuriStateConverter.notice), [
            GhuriNotice(id: "n1", kind: .modelSwitch, at: 1, toolName: "theme_files_write", title: "Edit design files"),
            GhuriNotice(id: "n2", kind: .modelLimit, at: 1, resetsAt: "2027-01-01T00:00:00.000Z"),
        ])
        XCTAssertEqual(ChatNoticeKind.entries.count, 2, "a new kind needs its words and its drawing")
        let en = GhuriChatAdapter.labels(locale: "en")
        XCTAssertEqual(en.modelSwitched("x"), "Switched to design mode")
        XCTAssertEqual(en.modelLimit("1 January", "December"), "This store has used its advanced help for December. I can still help with simpler work. Full help is back on 1 January.")
        XCTAssertTrue(GhuriChatAdapter.labels(locale: "en", words: GoGarageKt.GoGarageWords).modelLimit("", "").hasPrefix("This garage has"))
        XCTAssertEqual(GhuriChatAdapter.labels(locale: "bn").modelSwitched("x"), "ডিজাইন মোড চালু হয়েছে")
    }

    /// Input nested deeper than the Swift reader goes is still on the card, as the core's own text.
    func testInputTooDeepToReadIsKeptAsItsText() throws {
        let deep = "{\"a\":" + String(repeating: "[", count: 300) + "1" + String(repeating: "]", count: 300) + "}"
        let input = try ForSwiftKt.jsonElementOf(text: deep)
        let state = ChatState(
            status: ChatStatus.awaitingapproval, conversationId: "c1", messages: [],
            pendingApprovals: [PendingApproval(approvalId: "ap1", toolCallId: "t1", toolName: "x", title: nil, input: input, preview: nil, allowable: nil, started: nil)],
            problem: nil, lastTurn: nil, canAttach: false, uploads: [], selections: [], canSelect: false, allowances: [], full: false, paused: false,
            continuing: false, continuedFrom: nil, handover: nil, continuedIn: nil
        )
        let approval = try XCTUnwrap(GhuriStateConverter().state(state).pendingApprovals.first)
        XCTAssertEqual(approval.input, .raw(deep))
        XCTAssertEqual(approval.input?.prettyPrinted, deep)
    }

    func testEveryStatusAndProblemCodeIsKnown() {
        for code in ProblemCode.entries {
            XCTAssertNotNil(GhuriProblemCode(rawValue: code.wire), code.wire)
        }
        XCTAssertEqual(ChatStatus.entries.map(GhuriStateConverter.status), [.idle, .sending, .streaming, .awaitingApproval, .loading])
        XCTAssertEqual(ToolState.entries.map(GhuriStateConverter.toolState), [.input, .running, .awaitingApproval, .done, .error, .denied])
    }

    /// A real GhuriChat: its sessions say "signed out", so nothing reaches the network, and the screen is told.
    func testARealChatIsWatchedUntilTheScreenMovesOn() async throws {
        let ended = expectation(description: "signed out shown")
        let chat = Self.signedOutChat()
        let adapter = GhuriChatAdapter(chat: chat, locale: "en", words: GoGarageKt.GoGarageWords)
        let controller = GhuriChatController(source: adapter)
        var seen: [GhuriProblemCode?] = []
        let watch = adapter.watch { state in
            seen.append(state.problem?.code)
            if state.problem?.code == .signedOut { ended.fulfill() }
        }
        controller.send("Which parts are running low?")
        await fulfillment(of: [ended], timeout: 10)
        XCTAssertEqual(controller.state.problem?.code, .signedOut, "the controller saw it too")
        watch.cancel()

        // Another chat: the controller stops watching the first one.
        let other = GhuriChatAdapter(chat: Self.signedOutChat(), locale: "bn", words: GoGarageKt.GoGarageWords)
        controller.bind(other)
        XCTAssertNil(controller.state.problem)
        try await chat.doNewConversation()
        try await chat.send(text: "again")
        try await Task.sleep(nanoseconds: 300_000_000)
        XCTAssertNil(controller.state.problem, "the first chat's states no longer reach the screen")
        chat.close()
    }

    /// Selections cross both ways: a chip added from Swift reaches the core (cut to Ghuri AI's limits) and comes back,
    /// a sent message's selections part becomes Swift values, and the labels are the core's.
    func testSelectionsCrossBothWays() async throws {
        let chat = Self.signedOutChat(selections: true)
        let adapter = GhuriChatAdapter(chat: chat, locale: "bn", words: GoGarageKt.GoGarageWords)
        // The adapter's state follows the core while it is watched (the screen always watches).
        let watch = adapter.watch { _ in }
        func until(_ what: String, _ cond: () -> Bool) async throws {
            for _ in 0..<200 where !cond() { try await Task.sleep(nanoseconds: 10_000_000) }
            XCTAssertTrue(cond(), what)
        }
        XCTAssertEqual(adapter.labels.removeSelection, "সরান")
        XCTAssertEqual(adapter.labels.selectionsNote(3), "সর্বোচ্চ ৩টি। আরেকটি বাছলে সবচেয়ে পুরোনোটি সরে যাবে।")
        XCTAssertEqual(adapter.selectionLimit(), 3)
        let picked = GhuriPageSelection(
            label: "  Heading “Brake service” · Hero.tsx  ", source: GhuriSourcePlace(file: "app/sections/Hero.tsx", line: 12),
            within: [GhuriSourcePlace(file: "app/routes/index.tsx")], exact: true, ref: GhuriSelectionRef(type: "section", id: "home/2"),
            tag: "h1", role: "heading", name: "Brake service", text: String(repeating: "x", count: 200),
            box: GhuriSelectionBox(x: 0, y: 120, width: 390, height: 48), viewport: GhuriSelectionViewport(width: 390, height: 844),
            page: "/?preview=secret", version: "draft v4"
        )
        let added = await adapter.addSelection(picked)
        let id = try XCTUnwrap(added)
        try await until("the chip") { !adapter.state.selections.isEmpty }
        let waiting = try XCTUnwrap(adapter.state.selections.first)
        XCTAssertEqual(waiting.id, id)
        var expected = picked
        expected.label = "Heading “Brake service” · Hero.tsx"
        expected.text = String(repeating: "x", count: 159) + "…"
        expected.page = "/"
        XCTAssertEqual(waiting.selection, expected)
        await adapter.removeSelection(id)
        try await until("no chip") { adapter.state.selections.isEmpty }
        watch.cancel()

        let state = ChatState(
            status: ChatStatus.idle, conversationId: "c1",
            messages: [ChatMessage(id: "u1", role: Role.user, parts: [
                SelectionsPart(id: "u1-s", selections: [GhuriStateConverter.kotlinSelection(expected)]),
                TextPart(id: "u1-t", text: "boro koro"),
            ])],
            pendingApprovals: [], problem: nil, lastTurn: nil, canAttach: false, uploads: [],
            selections: [ComposerSelection(id: "s9", selection: PageSelection(label: "Button", source: nil, within: nil, exact: nil, ref: nil, tag: nil, role: nil, name: nil, text: nil, box: nil, viewport: nil, page: nil, version: nil))],
            canSelect: true, allowances: [], full: false, paused: false, continuing: false, continuedFrom: nil, handover: nil,
            continuedIn: nil
        )
        let s = GhuriStateConverter().state(state)
        XCTAssertEqual(s.messages.first?.parts.first, .selections(id: "u1-s", selections: [expected]))
        XCTAssertEqual(s.selections, [GhuriComposerSelection(id: "s9", selection: GhuriPageSelection(label: "Button"))])
        XCTAssertTrue(s.canSelect)
        chat.close()
    }

    func testSignedOutReachesTheCoreAsItsOwnException() async {
        let sessions = GhuriSessions(start: { throw GhuriSignedOut() }, refreshUserToken: { _ in }, end: { _ in })
        let error: Error? = await withCheckedContinuation { c in sessions.start { _, e in c.resume(returning: e) } }
        XCTAssertTrue((error as NSError?)?.userInfo["KotlinException"] is SignedOutException)
        let other: Error? = await withCheckedContinuation { c in
            GhuriSessions(start: { throw URLError(.notConnectedToInternet) }, refreshUserToken: { _ in }, end: { _ in }).start { _, e in c.resume(returning: e) }
        }
        XCTAssertFalse((other as NSError?)?.userInfo["KotlinException"] is SignedOutException)
    }

    func testPhotoBytesCrossInOneCopy() {
        let data = Data((0..<100_000).map { UInt8($0 % 251) })
        let source = ForSwiftKt.photoSourceOf(data: data, name: "a.jpg", contentType: "image/jpeg")
        XCTAssertEqual(source.bytes.size, 100_000)
        XCTAssertEqual(ForSwiftKt.nsDataOf(bytes: source.bytes), data)
        XCTAssertEqual(ForSwiftKt.nsDataOf(bytes: ForSwiftKt.byteArrayOf(data: Data())), Data())
    }

    static func signedOutChat(selections: Bool = false) -> GhuriChat {
        GhuriChat(
            config: GhuriChatConfig(
                apiUrl: "https://ghuri-tests.invalid", locale: "en", words: GoGarageKt.GoGarageWords, labels: nil,
                attachments: AttachmentOptions(accept: nil, maxCount: nil, maxBytes: nil, maxEdge: nil, targetBytes: nil),
                selections: selections
            ),
            sessions: GhuriSessions(start: { throw GhuriSignedOut() }, refreshUserToken: { _ in }, end: { _ in }),
            photos: nil
        )
    }
}
