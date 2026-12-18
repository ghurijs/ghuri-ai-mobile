// Taps on the real screen, through VoiceOver's own labels: each launch shows one fixed frame (the demo's UI test
// mode) with a recording source, and the test reads back what the buttons asked for. Nothing is sent anywhere.
import XCTest

final class InteractionTests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    private func launch(_ frame: String, bangla: Bool = false, extra: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-ghuri-fixture", frame] + (bangla ? ["-ghuri-bangla"] : []) + extra
        app.launch()
        return app
    }

    /// What the buttons asked for so far, one call per line.
    private func calls(_ app: XCUIApplication) -> [String] {
        app.staticTexts["ghuri-test-log"].label.split(separator: "\n").map(String.init)
    }

    private func waitForCall(_ app: XCUIApplication, _ prefix: String, file: StaticString = #filePath, line: UInt = #line) -> String {
        let deadline = Date().addingTimeInterval(5)
        while Date() < deadline {
            if let hit = calls(app).first(where: { $0.hasPrefix(prefix) }) { return hit }
            RunLoop.current.run(until: Date().addingTimeInterval(0.1))
        }
        XCTFail("no \(prefix) in \(calls(app))", file: file, line: line)
        return ""
    }

    private func reveal(_ element: XCUIElement, in app: XCUIApplication) {
        var tries = 0
        while !element.isHittable && tries < 6 {
            app.scrollViews.firstMatch.swipeDown()
            tries += 1
        }
    }

    func testSend() {
        let app = launch("X_allowed")
        let field = app.textFields["ghuri-composer"].exists ? app.textFields["ghuri-composer"] : app.textViews["ghuri-composer"]
        field.tap()
        field.typeText("Add one more set to job 1051")
        app.buttons["Send"].tap()
        XCTAssertEqual(waitForCall(app, "send:"), "send:Add one more set to job 1051")
    }

    private func composer(_ app: XCUIApplication) -> XCUIElement {
        app.textFields["ghuri-composer"].exists ? app.textFields["ghuri-composer"] : app.textViews["ghuri-composer"]
    }

    private func waitForNoKeyboard(_ app: XCUIApplication, file: StaticString = #filePath, line: UInt = #line) {
        let gone = NSPredicate(format: "count == 0")
        let wait = XCTNSPredicateExpectation(predicate: gone, object: app.keyboards)
        XCTAssertEqual(XCTWaiter.wait(for: [wait], timeout: 5), .completed, "the keyboard is still up", file: file, line: line)
    }

    /// The keyboard can always be closed (the host app's tab bar comes back): a tap on the messages, a drag on the
    /// empty screen, and sending.
    func testTheKeyboardCloses() {
        let app = launch("X_allowed")
        composer(app).tap()
        XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
        // A tap on the messages, high on the screen (never under the keyboard).
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.25)).tap()
        waitForNoKeyboard(app)

        let empty = launch("I1_empty")
        composer(empty).tap()
        XCTAssertTrue(empty.keyboards.firstMatch.waitForExistence(timeout: 5))
        // A drag on the empty screen, above the keyboard.
        empty.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.2))
            .press(forDuration: 0.05, thenDragTo: empty.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)))
        waitForNoKeyboard(empty)

        composer(empty).tap()
        composer(empty).typeText("Which parts are running low?")
        empty.buttons["Send"].tap()
        waitForNoKeyboard(empty)
    }

    func testAStarterSends() {
        let app = launch("I1_empty")
        app.buttons["Which parts are running low?"].tap()
        XCTAssertEqual(waitForCall(app, "send:"), "send:Which parts are running low?")
    }

    func testConfirmOne() {
        let app = launch("I3_confirm_one")
        app.buttons["Confirm"].tap()
        XCTAssertEqual(waitForCall(app, "decide:"), "decide:ap1=yes")
    }

    func testCancelOne() {
        let app = launch("I3_confirm_one")
        app.buttons["Cancel"].tap()
        XCTAssertEqual(waitForCall(app, "decide:"), "decide:ap1=no")
    }

    func testConfirmAndAllowForThisConversation() {
        let app = launch("I3_confirm_one")
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Confirm and allow for this conversation'")).firstMatch.tap()
        XCTAssertEqual(waitForCall(app, "decide:"), "decide:ap1=allow")
    }

    func testConfirmManyWithOneUnticked() {
        let app = launch("I4_confirm_many")
        let line = app.buttons["ghuri-line-stock-0"]
        reveal(line, in: app)
        line.tap()
        let confirm = app.buttons["Confirm 22"]
        XCTAssertTrue(confirm.waitForExistence(timeout: 5), "one fewer to confirm: \(app.buttons.allElementsBoundByIndex.map(\.label))")
        XCTAssertFalse(line.isSelected, "unticked")
        confirm.tap()
        let decided = waitForCall(app, "decide:").dropFirst("decide:".count).split(separator: ",")
        XCTAssertEqual(decided.count, 23, "one decision for every change the card drew")
        XCTAssertTrue(decided.contains("stock-0=no"))
        XCTAssertEqual(decided.filter { $0.hasSuffix("=yes") }.count, 22)
    }

    func testCancelAll() {
        let app = launch("I4_confirm_many")
        app.buttons["Cancel all"].tap()
        let decided = waitForCall(app, "decide:").dropFirst("decide:".count).split(separator: ",")
        XCTAssertEqual(decided.count, 23)
        XCTAssertTrue(decided.allSatisfy { $0.hasSuffix("=no") }, "explicit cancels, one per change")
    }

    func testALineOpensToExactlyWhatWillBeSent() {
        let app = launch("I4_confirm_many")
        let details = app.buttons["ghuri-details-price-0"]
        reveal(details, in: app)
        details.tap()
        let exact = app.staticTexts.containing(NSPredicate(format: "label CONTAINS '\"job\": 1042' AND label CONTAINS '\"price\": 520'")).firstMatch
        XCTAssertTrue(exact.waitForExistence(timeout: 3), "the full input, every key")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Oil filter'")).firstMatch.exists, "and every change the product described")
        XCTAssertTrue(calls(app).allSatisfy { !$0.hasPrefix("decide:") }, "opening decides nothing")
    }

    func testAnInputTooDeepToReadIsStillShownWhole() {
        let app = launch("X_deep_input")
        let exact = app.staticTexts.containing(NSPredicate(format: "label BEGINSWITH '{\"rows\":[[[[' AND label CONTAINS '520]]]]'")).firstMatch
        XCTAssertTrue(exact.waitForExistence(timeout: 5), "the card shows exactly what will be sent, without a tap")
        app.buttons["Confirm"].tap()
        XCTAssertEqual(waitForCall(app, "decide:"), "decide:deep1=yes")
    }

    func testTheListsProblemOffersTryAgainOnly() {
        let app = launch("I3_confirm_one", extra: ["-ghuri-list-fails"])
        app.buttons["Conversations"].tap()
        let again = app.buttons["Try again"]
        XCTAssertTrue(again.waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["Dismiss"].exists, "nothing to put away behind the list's problem")
        again.tap()
        let deadline = Date().addingTimeInterval(5)
        while calls(app).filter({ $0 == "list:0" }).count < 2 && Date() < deadline { RunLoop.current.run(until: Date().addingTimeInterval(0.1)) }
        XCTAssertEqual(calls(app).filter { $0 == "list:0" }.count, 2, "Try again loads the list again")
        XCTAssertFalse(calls(app).contains("retry"), "and does not retry the chat")
    }

    func testStop() {
        let app = launch("I2_streaming")
        app.buttons["Stop"].tap()
        _ = waitForCall(app, "stop")
    }

    func testRetry() {
        let app = launch("I6_busy")
        app.buttons["Try again"].tap()
        _ = waitForCall(app, "retry")
    }

    func testNewConversationAfterRefused() {
        let app = launch("I6_refused")
        app.buttons["New conversation"].tap()
        _ = waitForCall(app, "new")
    }

    func testContinueAFullConversation() {
        let app = launch("I7_full")
        let button = app.buttons["Continue in a new conversation"]
        reveal(button, in: app)
        button.tap()
        _ = waitForCall(app, "continue")
    }

    func testRevokeAnAllowance() {
        let app = launch("X_allowed")
        app.buttons["Ask every time"].tap()
        XCTAssertEqual(waitForCall(app, "revoke:"), "revoke:add_part_to_job")
    }

    func testReloadAfterACutOff() {
        let app = launch("X_cut_off")
        app.buttons["Reload"].tap()
        _ = waitForCall(app, "reload")
    }

    func testOpenAConversation() {
        let app = launch("I3_confirm_one")
        app.buttons["Conversations"].tap()
        let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Bumper damage'")).firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 5))
        row.tap()
        XCTAssertEqual(waitForCall(app, "open:"), "open:c-bumper")
    }

    func testBangla() {
        let app = launch("I3_confirm_one", bangla: true)
        app.buttons["নিশ্চিত করুন"].tap()
        XCTAssertEqual(waitForCall(app, "decide:"), "decide:ap1=yes")
        XCTAssertTrue(app.staticTexts["আপনার অনুমতি দরকার"].exists)
    }

    func testControlsAreAtLeast44PointsTall() {
        let app = launch("I3_confirm_one")
        for label in ["Confirm", "Cancel", "Send", "Conversations", "New chat"] {
            let b = app.buttons[label]
            XCTAssertTrue(b.exists, label)
            XCTAssertGreaterThanOrEqual(b.frame.height, 44, label)
        }
    }

    /// VoiceOver stops at each line once, and the switch line stands in for "Working…".
    func testModelSwitchLinesAreReadOnce() {
        let app = launch("M2_just_switched")
        let line = NSPredicate(format: "label CONTAINS 'Switched to design mode'")
        XCTAssertTrue(app.staticTexts["Switched to design mode"].waitForExistence(timeout: 5))
        XCTAssertEqual(app.descendants(matching: .any).matching(line).count, 1)
        XCTAssertFalse(app.descendants(matching: .any)["Working…"].exists)

        let limited = launch("M3_limit")
        let note = NSPredicate(format: "label BEGINSWITH 'This garage has used its advanced help for December.'")
        XCTAssertTrue(limited.staticTexts.matching(note).firstMatch.waitForExistence(timeout: 5))
        XCTAssertEqual(limited.descendants(matching: .any).matching(note).count, 1)
    }
}
