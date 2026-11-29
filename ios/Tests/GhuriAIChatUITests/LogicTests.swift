// What the screen decides from a state, without drawing it: exact values, folded steps, step texts, problem buttons,
// change lines.
import XCTest
@testable import GhuriAIChatUI

final class JSONTests: XCTestCase {
    func testKeysKeepTheirOrderAndNumbersStayAsWritten() throws {
        let v = try XCTUnwrap(GhuriJSON.parse(#"{"zeta":1,"alpha":520.50,"mid":{"b":true,"a":null},"list":[1e3,-2,"x"]}"#))
        guard case let .object(pairs) = v else { return XCTFail() }
        XCTAssertEqual(pairs.map(\.key), ["zeta", "alpha", "mid", "list"])
        XCTAssertEqual(v["alpha"], .number("520.50"))
        XCTAssertEqual(v["list"], .array([.number("1e3"), .number("-2"), .string("x")]))
        XCTAssertEqual(v.prettyPrinted, """
        {
          "zeta": 1,
          "alpha": 520.50,
          "mid": {
            "b": true,
            "a": null
          },
          "list": [
            1e3,
            -2,
            "x"
          ]
        }
        """)
    }

    func testStringsAreReadAndWrittenBackExactly() throws {
        let text = #""line\none \"quoted\" বাং 🚗 tab\t""#
        let v = try XCTUnwrap(GhuriJSON.parse(text))
        XCTAssertEqual(v, .string("line\none \"quoted\" বাং 🚗 tab\t"))
        XCTAssertEqual(GhuriJSON.parse(v.prettyPrinted), v)
    }

    func testNotJSONIsRefused() {
        for bad in ["", "{", "[1,]", "{\"a\" 1}", "tru", "01x", "\"open", "{} {}", "nul", "-", "1."] {
            XCTAssertNil(GhuriJSON.parse(bad), bad)
        }
        XCTAssertNil(GhuriJSON.parse(String(repeating: "[", count: 1000) + String(repeating: "]", count: 1000)), "too deep")
    }

    func testTextTheParserRefusesIsKeptWhole() {
        let deep = String(repeating: "[", count: 300) + "1" + String(repeating: "]", count: 300)
        XCTAssertNil(GhuriJSON.parse(deep))
        let raw = GhuriJSON.raw(deep)
        XCTAssertEqual(raw.prettyPrinted, deep, "shown exactly as it will be sent")
        XCTAssertNil(raw.plainText)
        XCTAssertTrue(GhuriPendingApproval(approvalId: "a", toolCallId: "t", toolName: "x", input: raw).rows.isEmpty)
    }

    func testInvisibleAndDirectionCharactersAreShownEscaped() {
        let sneaky = "pay\u{202E}0001\u{200B}x\u{2066}y\u{FEFF}\u{2028}"
        XCTAssertEqual(GhuriJSON.string(sneaky).prettyPrinted, #""pay\u202e0001\u200bx\u2066y\ufeff\u2028""#)
        XCTAssertEqual(GhuriJSON.parse(GhuriJSON.string(sneaky).prettyPrinted), .string(sneaky), "and read back the same")
        XCTAssertEqual(GhuriJSON.raw("[\"a\u{202E}b\"]").prettyPrinted, #"["a\u202eb"]"#)
        XCTAssertEqual(GhuriJSON.string("বাংলা · Tk 450 → 520").prettyPrinted, "\"বাংলা · Tk 450 → 520\"", "ordinary text unchanged")
    }

    func testAChangesLinesComeFromThePreviewElseFromThePlainInputValues() {
        var a = GhuriPendingApproval(
            approvalId: "a", toolCallId: "t", toolName: "x",
            input: .object([(key: "job", value: .number("1042")), (key: "note", value: .string("hi")), (key: "list", value: .array([]))])
        )
        XCTAssertEqual(a.rows.map(\.label), ["job", "note"])
        XCTAssertEqual(a.rows.map(\.value), ["1042", "hi"])
        a.preview = GhuriChangePreview(summary: "s", changes: [.init(label: "Stock", current: "3", next: "2"), .init(label: "Part", next: "BP")])
        XCTAssertEqual(a.rows.map(\.value), ["3 → 2", "BP"])
    }
}

final class PiecesTests: XCTestCase {
    private func step(_ id: String, _ name: String, _ state: GhuriToolState = .done) -> GhuriMessagePart {
        .tool(GhuriToolStep(toolCallId: id, toolName: name, title: name.capitalized, state: state))
    }

    func testThreeOrMoreStepsOfOneToolInARowAreFolded() {
        let parts: [GhuriMessagePart] = [step("1", "a"), step("2", "a"), step("3", "a"), step("4", "b"), step("5", "b"),
                                         .text(id: "t", text: "done", blocks: []), step("6", "a")]
        let pieces = Piece.of(parts)
        XCTAssertEqual(pieces.map(\.id), ["f:1", "s:4", "s:5", "t:t", "s:6"])
    }

    func testAWaitingChangeIsOnTheCardNotAStep() {
        XCTAssertTrue(Piece.of([step("1", "a", .awaitingApproval)]).isEmpty)
    }

    func testBlankTextIsNotDrawn() {
        XCTAssertTrue(Piece.of([.text(id: "t", text: "  \n", blocks: [])]).isEmpty)
    }
}

final class ProblemButtonsTests: XCTestCase {
    /// The same buttons as the widget and the Android screen.
    func testEachProblemOffersItsButton() {
        XCTAssertEqual(problemActions(.busy), [.tryAgain])
        XCTAssertEqual(problemActions(.failed), [.tryAgain])
        XCTAssertEqual(problemActions(.unavailable), [.tryAgain])
        XCTAssertEqual(problemActions(.storeUnreachable), [.tryAgain])
        XCTAssertEqual(problemActions(.paused), [.resume])
        XCTAssertEqual(problemActions(.refused), [.newConversation])
        XCTAssertEqual(problemActions(.conversationFull), [.newConversation])
        XCTAssertEqual(problemActions(.cutOff), [.reload])
        XCTAssertEqual(problemActions(.inProgress), [.reload])
        XCTAssertEqual(problemActions(.answerCut), [.continueReply])
        XCTAssertEqual(problemActions(.stepLimit), [.continueReply])
        XCTAssertEqual(problemActions(.tooLong), [.continueSmaller])
        XCTAssertEqual(problemActions(.signedOut), [.signIn])
        XCTAssertEqual(problemActions(.throttled), [])
        XCTAssertFalse(problemDismissible(.refused))
        XCTAssertFalse(problemDismissible(.signedOut))
        XCTAssertFalse(problemDismissible(.paused))
        XCTAssertTrue(problemDismissible(.busy))
        XCTAssertTrue(problemDismissible(.throttled))
    }

    func testCanWriteFollowsTheState() {
        XCTAssertTrue(GhuriChatState().canWrite)
        XCTAssertFalse(GhuriChatState(full: true).canWrite)
        XCTAssertFalse(GhuriChatState(paused: true).canWrite)
        XCTAssertFalse(GhuriChatState(continuing: true).canWrite)
        XCTAssertFalse(GhuriChatState(continuedIn: "c2").canWrite)
        XCTAssertFalse(GhuriChatState(status: .loading).canWrite)
    }
}
