// Every iOS mockup frame (and the problems the mockups do not draw) rendered from a fixed state on an iPhone-sized
// window, light and dark in English, and light in Bangla, with the core's own labels. The images go to ios/screenshots/
// (simulator renders of the app's window: no status bar, no device data).
@testable import GhuriAIChatUI
import Shared
import SwiftUI
import XCTest

@MainActor
final class SnapshotTests: XCTestCase {
    struct Variant {
        let dark: Bool
        let bangla: Bool
        var suffix: String { (dark ? "dark" : "light") + "_" + (bangla ? "bn" : "en") }
    }

    static let variants = [Variant(dark: false, bangla: false), Variant(dark: true, bangla: false), Variant(dark: false, bangla: true)]

    override func setUp() async throws {
        NSTimeZone.default = TimeZone(identifier: "Asia/Dhaka")!
    }

    func testEveryFrame() async throws {
        for frame in Fixtures.all {
            for v in Self.variants {
                let image = try await Self.renderChat(frame, v)
                try Self.save(image, "\(frame.name)_\(v.suffix)")
            }
        }
    }

    func testManyChangesWithALineOpenedAndOneUnticked() async throws {
        for v in Self.variants {
            let image = try await Self.renderChat(Fixtures.confirmMany, v) { controller in
                // What a tap on "stock-0"'s line and on "price-0"'s chevron do.
                controller.setTicked(["stock-0"], false)
                controller.toggle(\.openedLines, "price-0")
            }
            try Self.save(image, "I4_confirm_many_line_opened_\(v.suffix)")
        }
    }

    func testOneChangeWithExactValues() async throws {
        for v in Self.variants {
            let image = try await Self.renderChat(Fixtures.confirmOne, v) { $0.toggle(\.exactShown, "ap1") }
            try Self.save(image, "I3_confirm_one_exact_\(v.suffix)")
        }
    }

    func testConversationList() async throws {
        for v in Self.variants {
            let labels = Self.labels(v.bangla)
            let source = RecordingSource(state: GhuriChatState(), labels: labels)
            let controller = GhuriChatController(source: source)
            let view = NavigationStack {
                GhuriConversationList(labels: labels, screenWords: .matching(labels), currentId: "c-axio", onOpen: { _ in }, onNew: {})
            }
            .environmentObject(controller)
            .environment(\.ghuriNow, { Fixtures.now })
            .tint(Self.accent)
            let image = try await Self.render(view, dark: v.dark, height: 874)
            try Self.save(image, "I8_conversations_\(v.suffix)")
        }
    }

    // MARK: rendering

    static let accent = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor(red: 0.89, green: 0.25, blue: 0.35, alpha: 1) : UIColor(red: 0.55, green: 0.10, blue: 0.18, alpha: 1) })

    static func labels(_ bangla: Bool) -> GhuriLabels {
        GhuriChatAdapter.labels(locale: bangla ? "bn" : "en", words: GoGarageKt.GoGarageWords)
    }

    /// Tall enough to show the whole conversation of a long frame, as the mockups do.
    static func height(_ frame: Frame) -> CGFloat {
        switch frame.name {
        case "I4_confirm_many": return 1500
        default: return 874
        }
    }

    static func renderChat(_ frame: Frame, _ v: Variant, prepare: (GhuriChatController) -> Void = { _ in }) async throws -> UIImage {
        let labels = labels(v.bangla)
        let source = RecordingSource(state: frame.state, labels: labels)
        if let id = frame.state.conversationId, let title = frame.title {
            source.page = GhuriConversationPage(count: 1, results: [GhuriConversationSummary(id: id, title: title, createdAt: "", updatedAt: "")])
        }
        let controller = GhuriChatController(source: source)
        _ = try await controller.listConversations(limit: 10, offset: 0)
        prepare(controller)
        let view = NavigationStack {
            GhuriChatView(controller: controller, labels: labels, words: Fixtures.words(bangla: v.bangla))
                .toolbar { ToolbarItem(placement: .navigationBarLeading) { Button {} label: { Label(v.bangla ? "হোম" : "Home", systemImage: "chevron.left").labelStyle(.titleAndIcon) } } }
                .navigationBarBackButtonHidden(true)
        }
        .tint(accent)
        let extra: CGFloat = controller.openedLines.isEmpty ? 0 : 150
        return try await render(view, dark: v.dark, height: height(frame) + extra)
    }

    static func render<V: View>(_ view: V, dark: Bool, height: CGFloat) async throws -> UIImage {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 402, height: height)
        window.overrideUserInterfaceStyle = dark ? .dark : .light
        let host = UIHostingController(rootView: view)
        window.rootViewController = host
        window.isHidden = false
        defer { window.isHidden = true }
        // Let SwiftUI lay it out, run its tasks and settle.
        for _ in 0..<4 {
            try await Task.sleep(nanoseconds: 150_000_000)
            host.view.setNeedsLayout()
            host.view.layoutIfNeeded()
        }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 2
        return UIGraphicsImageRenderer(bounds: window.bounds, format: format).image { _ in
            window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
        }
    }

    static let directory: URL = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        .appendingPathComponent("screenshots")

    static func save(_ image: UIImage, _ name: String) throws {
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let data = try XCTUnwrap(image.pngData())
        XCTAssertGreaterThan(data.count, 10_000, "\(name) drew something")
        try data.write(to: directory.appendingPathComponent("\(name).png"))
        let attachment = XCTAttachment(image: image)
        attachment.name = name
        attachment.lifetime = .keepAlways
        XCTContext.runActivity(named: name) { $0.add(attachment) }
    }
}
