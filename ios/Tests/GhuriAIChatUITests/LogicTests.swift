// What the screen decides from a state, without drawing it: exact values, folded steps, step texts, problem buttons,
// change lines.
import SwiftUI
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

    func testSelectionsAreNotPartOfAReplyAndBreakARun() {
        let pointed = GhuriMessagePart.selections(id: "s", selections: [GhuriPageSelection(label: "Heading")])
        XCTAssertEqual(Piece.of([step("1", "a"), step("2", "a"), pointed, step("3", "a")]).map(\.id), ["s:1", "s:2", "s:3"])
    }
}

@MainActor
final class SelectionsLayoutTests: XCTestCase {
    func testChipsWrapIntoRowsAndNeverOverflow() {
        let chips = FlowLayout(spacing: 8) {
            ForEach(0..<4, id: \.self) { i in Color.red.frame(width: i == 3 ? 500 : 120, height: 36) }
        }
        let size = ImageRenderer(content: chips.frame(width: 300)).uiImage?.size
        // 120 + 8 + 120 on the first row, 120 on the second, the over-wide one (cut to 300) on the third.
        XCTAssertEqual(size?.width, 300)
        XCTAssertEqual(size?.height, 36 * 3 + 8 * 2)
    }

    func testAStateHoldsItsWaitingSelections() {
        let state = GhuriChatState(selections: [GhuriComposerSelection(id: "s1", selection: GhuriPageSelection(label: "Heading"))])
        XCTAssertFalse(state.canSelect, "nothing is taken until the chat says so")
        XCTAssertEqual(state.selections.map(\.selection.label), ["Heading"])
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

/// The confirm card's readable values: the same cases as the core's ReadableTest.kt.
final class ReadableTests: XCTestCase {
    func testAPageBodyShowsItsWords() {
        let body = "<h2>Contact</h2><p>Questions? Message us on <b>WhatsApp</b>,<br/>and call " +
            "<mark data-check>your phone number</mark>.</p><ul><li>Sat&ndash;Thu</li><li>10&nbsp;am &amp; later</li></ul>"
        XCTAssertEqual(GhuriReadable.text(body), "Contact\nQuestions? Message us on WhatsApp,\nand call your phone number.\n• Sat–Thu\n• 10 am & later")
    }

    func testScriptsStylesCommentsAndEntitiesAreHandled() {
        XCTAssertEqual(
            GhuriReadable.text("<style>p{color:red}</style><p>Hi &#8220;there&#x201D; &#128512; &lt;ok&gt; &unknown;</p><!-- note --><script>alert(1)</script>"),
            "Hi “there” 😀 <ok> &unknown;"
        )
    }

    func testValuesThatAreNotHtmlStayAsTheyAre() {
        for v in ["Bosch BP-220", "a < b and c > d", "I <3 it", "  two  spaces  ", "line\n\nbreaks"] {
            XCTAssertFalse(GhuriReadable.looksLikeHTML(v), v)
            XCTAssertEqual(GhuriReadable.text(v), v)
        }
        XCTAssertTrue(GhuriReadable.looksLikeHTML("x <mark data-check>y</mark>"))
    }

    func testACardShowsTheWordsAndKeepsTheExactValue() {
        let html = "<p>Call <mark data-check>us</mark>.</p>"
        let a = GhuriPendingApproval(approvalId: "a", toolCallId: "t", toolName: "pages_update",
                                     input: .object([(key: "body", value: .string(html))]))
        XCTAssertEqual(a.rows.first?.value, "Call us.")
        XCTAssertEqual(a.input?["body"], .string(html), "Exactly what will be sent is unchanged")
    }
}

final class ContrastTests: XCTestCase {
    func testTextOnTheAccentIsWhicheverReadsBetter() {
        XCTAssertFalse(GhuriContrast.darkText(red: 0.61, green: 0.11, blue: 0.19), "brand red: white")
        XCTAssertTrue(GhuriContrast.darkText(red: 0.92, green: 0.92, blue: 0.94), "ink in dark mode (light): black")
        XCTAssertFalse(GhuriContrast.darkText(red: 0.1, green: 0.1, blue: 0.12), "ink in light mode (dark): white")
        XCTAssertTrue(GhuriContrast.darkText(red: 1, green: 0.8, blue: 0.2), "yellow: black")
    }

    func testAnOwnOnAccentWins() {
        XCTAssertEqual(GhuriChatStyle(accent: .white, onAccent: .red).onAccent(in: .dark), .red)
        XCTAssertEqual(GhuriChatStyle(accent: .white).onAccent(in: .light), .black)
        XCTAssertEqual(GhuriChatStyle().onAccent(in: .dark), .white, "the app's tint: white, as before")
    }
}

final class NoticeTests: XCTestCase {
    private func step(_ id: String, _ tool: String) -> GhuriMessagePart {
        .tool(GhuriToolStep(toolCallId: id, toolName: tool, state: .done))
    }

    func testNoticesKeepTheirPlaceAndBreakAFold() {
        let parts = [step("1", "a"), step("2", "a"), step("3", "a")]
        let notices = [GhuriNotice(id: "l", kind: .modelLimit, at: 0), GhuriNotice(id: "s", kind: .modelSwitch, at: 2)]
        XCTAssertEqual(Piece.of(parts, notices: notices).map(\.id), ["n:l", "s:1", "s:2", "n:s", "s:3"])
        XCTAssertEqual(Piece.of(parts, notices: [GhuriNotice(id: "s", kind: .modelSwitch, at: 3)]).map(\.id), ["f:1", "n:s"])
        XCTAssertEqual(Piece.of([], notices: [GhuriNotice(id: "s", kind: .modelSwitch, at: 0)]).map(\.id), ["n:s"])
    }

    func testANoticeThisVersionDoesNotKnowChangesNothing() {
        let parts = [step("1", "a"), step("2", "a"), step("3", "a")]
        let later = GhuriNotice(id: "x", kind: .init(rawValue: "later"), at: 1)
        XCTAssertEqual(Piece.of(parts, notices: [later]).map(\.id), ["f:1"])
    }

    func testTheLimitsDatesFollowTheChatsLanguageAndTheRegionInUTC() throws {
        let zone = NSTimeZone.default
        NSTimeZone.default = try XCTUnwrap(TimeZone(identifier: "America/New_York"))
        defer { NSTimeZone.default = zone }
        let reset = try XCTUnwrap(ListDates.parse("2027-01-01T00:00:00.000Z"))
        for (device, date) in [("en_GB", "1 January"), ("en_US", "January 1"), ("fr_FR", "1 January"), ("en_SA", "1 January")] {
            let d = ListDates.limit(reset, bangla: false, device: Locale(identifier: device))
            XCTAssertEqual([d.date, d.month], [date, "December"], device)
        }
        let bn = ListDates.limit(reset, bangla: true, device: Locale(identifier: "en_US"))
        XCTAssertTrue(bn.date.hasPrefix("১ জানু"), bn.date)
        XCTAssertEqual(bn.month, "ডিসেম্বর")
        let iran = ListDates.limit(reset, bangla: false, device: Locale(identifier: "en_IR"))
        XCTAssertTrue(iran.date.contains("January"), iran.date)
        XCTAssertEqual(iran.month, "December")
    }
}
