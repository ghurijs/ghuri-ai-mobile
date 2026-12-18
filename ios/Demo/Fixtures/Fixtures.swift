// Fixed states for every iOS mockup frame (design/mobile-chat-ios-1.png and -2.png in ghuri-ai), plus the problems
// the mockups do not draw. GoGarageBD's content, as in the mockups. Used by the snapshot tests, and by the demo's UI
// test mode (launched with `-ghuri-fixture <name>`), where a recording source shows what the buttons asked for.
// Compiled into the demo app and into its unit tests (each with its own copy of the package's types).
import Foundation
import GhuriAIChatUI

/// A frame: its state and the title the conversation list gave it.
struct Frame {
    let name: String
    let state: GhuriChatState
    var title: String?
    /// The mockup draws it in this variant (the others are rendered too).
    var drawn: String = "light_en"
}

enum Fixtures {
    static func words(bangla: Bool, subtitle: String = "Rahim Auto Works") -> GhuriChatWords {
        GhuriChatWords(
            title: "Ghuri AI",
            subtitle: subtitle,
            emptyText: bangla ? "কাজ, পার্টস, কাস্টমার আর ইনভয়েস নিয়ে জিজ্ঞেস করুন।" : "Ask about jobs, parts, customers and invoices.",
            starters: bangla ? [
                GhuriStarter("আজ কোন কাজগুলো এখনো খোলা?", systemImage: "wrench.and.screwdriver"),
                GhuriStarter("কোন পার্টস কমে যাচ্ছে?", systemImage: "shippingbox"),
                GhuriStarter("এই মাসের বাকি ইনভয়েস", systemImage: "doc.text"),
                GhuriStarter("একজন কাস্টমারের সার্ভিস বুক করুন", systemImage: "car"),
            ] : [
                GhuriStarter("Which jobs are still open today?", systemImage: "wrench.and.screwdriver"),
                GhuriStarter("Which parts are running low?", systemImage: "shippingbox"),
                GhuriStarter("Unpaid invoices this month", systemImage: "doc.text"),
                GhuriStarter("Book a service for a customer", systemImage: "car"),
            ]
        )
    }

    static let limits = GhuriAttachmentLimits(accept: ["image/jpeg", "image/png", "image/webp", "image/gif", "image/heic"], maxCount: 10, maxBytes: 5 * 1024 * 1024)

    private static func user(_ id: String, _ text: String) -> GhuriMessage {
        GhuriMessage(id: id, role: .user, parts: [.text(id: "\(id)-t", text: text, blocks: [.paragraph([.text(text)])])])
    }

    private static func text(_ id: String, _ text: String, _ blocks: [GhuriMarkdownBlock]) -> GhuriMessagePart {
        .text(id: id, text: text, blocks: blocks)
    }

    private static func obj(_ pairs: [(String, GhuriJSON)]) -> GhuriJSON { .object(pairs.map { (key: $0.0, value: $0.1) }) }

    private static func tool(
        _ id: String, _ name: String, _ title: String, _ state: GhuriToolState, input: [(String, String)] = [],
        output: GhuriJSON? = nil, approvalId: String? = nil
    ) -> GhuriMessagePart {
        .tool(GhuriToolStep(
            toolCallId: id, toolName: name, title: title, input: obj(input.map { ($0.0, .string($0.1)) }), state: state,
            approvalId: approvalId, output: output
        ))
    }

    private static func items(_ n: Int) -> GhuriJSON { .array((0..<n).map { obj([("id", .number(String($0)))]) }) }

    /// I1: empty, with the app's starters (dark in the mockup).
    static let empty = Frame(name: "I1_empty", state: GhuriChatState(canAttach: true), drawn: "dark_en")

    /// I2: a reply streaming, with tool steps (Bangla in the mockup).
    static let streaming = Frame(
        name: "I2_streaming",
        state: GhuriChatState(
            status: .streaming, conversationId: "c-brake",
            messages: [
                user("u1", "গা-১২-৩৪৫৬ এর জব কার্ড দেখাও, ব্রেক প্যাড স্টকে আছে?"),
                GhuriMessage(id: "a1", role: .assistant, parts: [
                    tool("t1", "find_job_card", "Find job card", .done, input: [("plate", "Ga-12-3456")], output: obj([("id", .number("1042"))])),
                    tool("t2", "check_part_stock", "Check part stock", .done, input: [("query", "brake pad")], output: items(2)),
                    tool("t3", "list_job_services", "List services on the job", .running, input: [("job", "1042")]),
                    text("a1-t", "জব #১০৪২ খোলা আছে", [
                        .paragraph([.text("জব #১০৪২, টয়োটা এক্সিও (ঢাকা মেট্রো গ-১২-৩৪৫৬) খোলা আছে: সামনের ব্রেক প্যাড আর অয়েল চেঞ্জ।")]),
                        .list(ordered: false, start: 1, items: [
                            [.paragraph([.bold([.text("Bosch BP-220")]), .text(": ৩ সেট আছে")])],
                            [.paragraph([.text("Akebono AN-6: শেষ, পরের চালান")])],
                        ]),
                    ]),
                ]),
            ],
            canAttach: true
        ),
        title: "ব্রেক প্যাড",
        drawn: "light_bn"
    )

    static let addPart = GhuriPendingApproval(
        approvalId: "ap1", toolCallId: "t5", toolName: "add_part_to_job", title: "Add part to job",
        input: obj([("job", .number("1042")), ("part", .string("BP-220")), ("quantity", .number("1"))]),
        preview: GhuriChangePreview(summary: "Add Bosch BP-220 to job #1042", changes: [
            .init(label: "Job", next: "#1042 · Toyota Axio Ga-12-3456"),
            .init(label: "Part", next: "Bosch BP-220 front brake pads"),
            .init(label: "Quantity", next: "1 set · Tk 3,200"),
            .init(label: "Stock", current: "3", next: "2"),
        ]),
        allowable: true
    )

    /// I3: one change to confirm, with Allow for this conversation.
    static let confirmOne = Frame(
        name: "I3_confirm_one",
        state: GhuriChatState(
            status: .awaitingApproval, conversationId: "c-axio",
            messages: [
                user("u1", "Job 1042 e Bosch brake pad add koro, 1 set"),
                GhuriMessage(id: "a1", role: .assistant, parts: [
                    tool("t4", "check_part_stock", "Check part stock", .done, input: [("query", "BP-220")], output: items(1)),
                    text("a1-t", "I'll add one set of Bosch BP-220 front brake pads to job #1042.", [
                        .paragraph([.text("I'll add one set of Bosch BP-220 front brake pads to job #1042.")]),
                    ]),
                    tool("t5", "add_part_to_job", "Add part to job", .awaitingApproval, approvalId: "ap1"),
                ]),
            ],
            pendingApprovals: [addPart], canAttach: true
        ),
        title: "Brake pads for Axio"
    )

    /// A page whose body is HTML (a store's `pages_update`): its words on the card, the tags only in the exact values.
    static let pageBody = GhuriPendingApproval(
        approvalId: "ap-page", toolCallId: "t-page", toolName: "pages_update", title: "Update page",
        input: .object([
            (key: "slug", value: .string("contact")),
            (key: "title", value: .string("Contact us")),
            (key: "body", value: .string(
                "<h2>Visit the workshop</h2><p>Open Sat&ndash;Thu, 10&nbsp;am to 8 pm. Questions? Message us on " +
                    "<b>WhatsApp</b>,<br/>and call <mark data-check>your phone number</mark>.</p>"
            )),
        ])
    )

    static let confirmPage = Frame(
        name: "X_confirm_page",
        state: GhuriChatState(
            status: .awaitingApproval, conversationId: "c-site",
            messages: [
                user("u1", "Contact page e WhatsApp er kotha likho"),
                GhuriMessage(id: "a1", role: .assistant, parts: [
                    text("a1-t", "Here is the new contact page.", [.paragraph([.text("Here is the new contact page. It needs your OK.")])]),
                    tool("t-page", "pages_update", "Update page", .awaitingApproval, approvalId: "ap-page"),
                ]),
            ],
            pendingApprovals: [pageBody], canAttach: true
        ),
        title: "Website changes"
    )

    private static let cars = ["Axio", "Corolla", "Premio", "Allion", "Fielder", "Noah", "Hiace", "Civic", "Vezel"]

    static let manyApprovals: [GhuriPendingApproval] = prices + stocks

    private static let prices: [GhuriPendingApproval] =
        (0..<18).map { (i: Int) -> GhuriPendingApproval in
            GhuriPendingApproval(
                approvalId: "price-\(i)", toolCallId: "tp-\(i)", toolName: "update_service_price", title: "Update service price",
                input: obj([("job", .number(String(1042 + i * 3))), ("part", .string("oil-filter")), ("price", .number("520"))]),
                preview: GhuriChangePreview(
                    summary: "Job #\(1042 + i * 3) · \(cars[i % cars.count])",
                    changes: [.init(label: "Oil filter", current: "Tk 450", next: "520")]
                )
            )
        }

    private static let shelves = ["B2", "B3", "C1", "van", "desk"]
    private static let stockSummaries = ["Oil filter · shelf B2", "Oil filter · shelf B3", "Oil filter · shelf C1", "Oil filter · van", "Oil filter · front desk"]

    private static let stocks: [GhuriPendingApproval] =
        (0..<5).map { (i: Int) -> GhuriPendingApproval in
            GhuriPendingApproval(
                approvalId: "stock-\(i)", toolCallId: "ts-\(i)", toolName: "adjust_part_stock", title: "Adjust part stock",
                input: obj([("part", .string("oil-filter")), ("shelf", .string(shelves[i])), ("delta", .number("-1"))]),
                preview: GhuriChangePreview(
                    summary: stockSummaries[i],
                    changes: [.init(label: "Stock", current: "now \(6 - i)", next: "\(5 - i)")]
                )
            )
        }

    /// I4: many changes, folded into the compact list.
    static let confirmMany = Frame(
        name: "I4_confirm_many",
        state: GhuriChatState(
            status: .awaitingApproval, conversationId: "c-oil",
            messages: [
                user("u1", "Sob open job e oil filter 450 theke 520 koro, ar stock theke kete nao"),
                GhuriMessage(id: "a1", role: .assistant, parts: [
                    text("a1-t", "18 open jobs have an oil filter.", [
                        .paragraph([.text("18 open jobs have an oil filter. I'll set it to Tk 520 on each and take 5 filters out of stock.")]),
                    ]),
                ]),
            ],
            pendingApprovals: manyApprovals, canAttach: true
        ),
        title: "New oil filter price"
    )

    /// I5: a photo sent, the next one uploading.
    static let photos = Frame(
        name: "I5_photos",
        state: GhuriChatState(
            conversationId: "c-bumper",
            messages: [
                GhuriMessage(id: "u1", role: .user, parts: [
                    .attachments(id: "u1-p", attachments: [GhuriAttachment(ref: "photo/1", name: "front.jpg", contentType: "image/jpeg", size: 300_000, width: 1200, height: 1600)]),
                    .text(id: "u1-t", text: "Front bumper is cracked, note it on the job card", blocks: []),
                ]),
                GhuriMessage(id: "a1", role: .assistant, parts: [
                    tool("t1", "find_job_card", "Find job card", .done, input: [("plate", "Ga-12-3456")], output: obj([("id", .number("1042"))])),
                    text("a1-t", "Got the photo.", [.paragraph([.text("Got the photo. I'll add a damage note with it to job #1042 once you confirm.")])]),
                ]),
            ],
            canAttach: true,
            uploads: [
                GhuriUpload(id: "up1", name: "door.jpg", contentType: "image/jpeg", size: 250_000, status: .ready, progress: 1),
                GhuriUpload(id: "up2", name: "door2.jpg", contentType: "image/jpeg", size: 250_000, status: .uploading, progress: 0),
            ]
        ),
        title: "Bumper damage"
    )

    /// I6, first half: busy, with Try again (Bangla in the mockup).
    static let busy = Frame(
        name: "I6_busy",
        state: GhuriChatState(
            conversationId: "c-invoices",
            messages: [user("u1", "এই মাসের বাকি ইনভয়েসগুলো দেখাও"), GhuriMessage(id: "a1", role: .assistant, parts: [])],
            problem: GhuriProblem(.busy), canAttach: true
        ),
        title: "বাকি ইনভয়েস",
        drawn: "light_bn"
    )

    /// I6, second half: refused, with New conversation.
    static let refused = Frame(
        name: "I6_refused",
        state: GhuriChatState(
            conversationId: "c-invoices",
            messages: [user("u1", "Puro maser sob job card er full detail ek sathe dao"), GhuriMessage(id: "a1", role: .assistant, parts: [])],
            problem: GhuriProblem(.refused), canAttach: true
        ),
        title: "বাকি ইনভয়েস",
        drawn: "light_bn"
    )

    private static let reminders: [GhuriMessagePart] = {
        var parts: [GhuriMessagePart] = (0..<24).map { (i: Int) -> GhuriMessagePart in
            tool("r\(i)", "send_service_reminder", "Send service reminder", .done, input: [("customer", "C-\(i)")])
        }
        parts.append(text("a1-t", "Done", [.paragraph([.text("Done: reminders went to all 24 customers due this month.")])]))
        return parts
    }()

    /// I7: the conversation is full; continue in a new one (dark in the mockup).
    static let full = Frame(
        name: "I7_full",
        state: GhuriChatState(
            conversationId: "c-service",
            messages: [
                user("u1", "Ebar baki 12 ta gari r reminder pathao"),
                GhuriMessage(id: "a1", role: .assistant, parts: reminders),
            ],
            problem: GhuriProblem(.conversationFull), canAttach: true, full: true
        ),
        title: "Monthly service check",
        drawn: "dark_en"
    )

    /// Not drawn in the mockups: the other problems, the allowance bar and a continued conversation.
    static let signedOut = Frame(name: "X_signed_out", state: GhuriChatState(problem: GhuriProblem(.signedOut)))
    static let paused = Frame(
        name: "X_paused",
        state: GhuriChatState(
            conversationId: "c-axio",
            messages: [user("u1", "Which parts are running low?"), GhuriMessage(id: "a1", role: .assistant, parts: [])],
            problem: GhuriProblem(.paused), paused: true
        ),
        title: "Parts running low"
    )
    static let spendingCap = paused
    static let offline = Frame(
        name: "X_offline",
        state: GhuriChatState(
            conversationId: "c-axio",
            messages: [user("u1", "Which parts are running low?"), GhuriMessage(id: "a1", role: .assistant, parts: [])],
            problem: GhuriProblem(.unavailable)
        ),
        title: "Parts running low"
    )
    static let cutOff = Frame(
        name: "X_cut_off",
        state: GhuriChatState(
            conversationId: "c-axio",
            messages: [
                user("u1", "Which parts are running low?"),
                GhuriMessage(id: "a1", role: .assistant, parts: [tool("t1", "list_low_stock", "List low stock", .done, output: items(4))]),
            ],
            problem: GhuriProblem(.cutOff)
        ),
        title: "Parts running low"
    )
    // Model switching: design/model-switching-2-chat.png in ghuri-ai, frames 1 and 3.

    /// The work moved to a stronger model; the steps after the line are the new model's.
    static let switched = Frame(
        name: "M1_switched",
        state: GhuriChatState(status: .streaming, conversationId: "c-design", messages: [
            user("u1", "Make my home page look more premium for Eid"),
            GhuriMessage(id: "a1", role: .assistant, parts: [
                tool("g1", "theme_code_guide", "Read the design guide", .done),
                tool("w1", "theme_files_write", "Write the new home page", .running),
            ], notices: [GhuriNotice(id: "n1", kind: .modelSwitch, at: 0, toolName: "theme_code_guide")]),
        ]),
        title: "Eid home page"
    )
    /// Just switched: the line is the last thing in the reply, in place of "Working…".
    static let justSwitched = Frame(
        name: "M2_just_switched",
        state: GhuriChatState(status: .streaming, conversationId: "c-design", messages: [
            user("u1", "Make my home page look more premium for Eid"),
            GhuriMessage(id: "a1", role: .assistant, parts: [
                text("a1-t", "Look", [.paragraph([.text("I'll give it a calmer, richer look.")])]),
            ], notices: [GhuriNotice(id: "n1", kind: .modelSwitch, at: 1, toolName: "theme_files_write")]),
        ]),
        title: "Eid home page"
    )
    /// The month's limit: a plain note, and the work goes on.
    static let limit = Frame(
        name: "M3_limit",
        state: GhuriChatState(status: .streaming, conversationId: "c-design", messages: [
            user("u1", "Now change the header too"),
            GhuriMessage(id: "a1", role: .assistant, parts: [
                tool("w2", "theme_update_section", "Change the header", .running),
            ], notices: [GhuriNotice(id: "n2", kind: .modelLimit, at: 0, resetsAt: "2027-01-01T00:00:00.000Z")]),
        ]),
        title: "Eid home page"
    )
    static let throttled = Frame(
        name: "X_throttled",
        state: GhuriChatState(conversationId: "c-axio", messages: [user("u1", "Which parts are running low?")], problem: GhuriProblem(.throttled, retryAfter: 20)),
        title: "Parts running low"
    )
    static let allowed = Frame(
        name: "X_allowed",
        state: GhuriChatState(
            conversationId: "c-axio",
            messages: [
                user("u1", "Add one more set to job 1045 too"),
                GhuriMessage(id: "a1", role: .assistant, parts: [
                    .tool(GhuriToolStep(toolCallId: "t9", toolName: "add_part_to_job", title: "Add part to job", state: .done, allowed: true)),
                    text("a1-t", "Added", [.paragraph([.text("Added one set of "), .bold([.text("Bosch BP-220")]), .text(" to job #1045. Stock is now 1.")])]),
                ]),
            ],
            allowances: [GhuriAllowance(toolName: "add_part_to_job", title: "Add part to job", grantedAt: "2026-11-29T03:40:00Z", expiresAt: "2026-11-29T04:40:00Z")]
        ),
        title: "Brake pads for Axio"
    )
    static let continued = Frame(
        name: "X_continued",
        state: GhuriChatState(
            conversationId: "c-service-2",
            continuedFrom: GhuriContinuedFrom(id: "c-service", title: "Monthly service check"),
            handover: GhuriHandover(summary: true, lines: [
                .init(text: "Summary, written by the assistant at the end of that conversation:", heading: true),
                .init(text: "- Reminders sent to 24 customers due this month.", heading: false),
                .init(text: "- 12 cars still need a reminder.", heading: false),
            ])
        ),
        title: "Monthly service check"
    )

    /// A change with no preview and an input nested deeper than the screen's JSON reader goes: shown as its text.
    static let deepInput = Frame(
        name: "X_deep_input",
        state: GhuriChatState(
            status: .awaitingApproval, conversationId: "c-deep",
            messages: [user("u1", "Import the price list")],
            pendingApprovals: [GhuriPendingApproval(
                approvalId: "deep1", toolCallId: "td", toolName: "import_price_list",
                input: .raw("{\"rows\":" + String(repeating: "[", count: 300) + "520" + String(repeating: "]", count: 300) + "}")
            )]
        ),
        title: "Price list"
    )

    /// Every frame, in the mockups' order.
    /// What the user pointed at on the app's page (a preview beside the chat).
    static let heading = GhuriPageSelection(
        label: "Heading “Brake service” · Hero.tsx", source: GhuriSourcePlace(file: "app/sections/Hero.tsx", line: 12),
        tag: "h1", text: "Brake service", page: "/"
    )
    static let bookButton = GhuriPageSelection(label: "Button “Book a service” · ServiceCard.tsx", tag: "button")
    static let workshopPhoto = GhuriPageSelection(label: "Image “Workshop front” · Gallery.tsx", tag: "img")
    static let pointedAt: [GhuriMessage] = [
        GhuriMessage(id: "u1", role: .user, parts: [
            .selections(id: "u1-s", selections: [heading]),
            .text(id: "u1-t", text: "Ei heading ta aro boro koro", blocks: []),
        ]),
        GhuriMessage(id: "a1", role: .assistant, parts: [
            text("a1-t", "I made the heading", [.paragraph([.text("I made the heading “Brake service” one size bigger on the draft. Have a look at the preview.")])]),
        ]),
    ]

    /// Selections waiting above the composer, and a sent message that pointed at one.
    static let selections = Frame(
        name: "I9_selections",
        state: GhuriChatState(
            conversationId: "c-site", messages: pointedAt, canAttach: true,
            selections: [GhuriComposerSelection(id: "s1", selection: bookButton), GhuriComposerSelection(id: "s2", selection: workshopPhoto)],
            canSelect: true
        ),
        title: "Website changes"
    )

    /// An opened conversation that cannot take them: the notice, with New conversation.
    static let selectionsBlocked = Frame(
        name: "X_selections_blocked",
        state: GhuriChatState(
            conversationId: "c-invoices",
            messages: [
                user("u1", "Unpaid invoices this month"),
                GhuriMessage(id: "a1", role: .assistant, parts: [text("a1-t", "Three are unpaid", [.paragraph([.text("Three are unpaid: #1042, #1047 and #1051.")])])]),
            ],
            canAttach: true,
            selections: [GhuriComposerSelection(id: "s1", selection: bookButton)],
            canSelect: false
        ),
        title: "Unpaid invoices"
    )

    /// Ghuri AI did not take them: nothing was sent, the chips are back.
    static let selectionsRefused = Frame(
        name: "X_selections_refused",
        state: GhuriChatState(
            conversationId: "c-site", messages: pointedAt,
            problem: GhuriProblem(.selectionsRefused, message: "This conversation does not take selections from the page."),
            canAttach: true,
            selections: [GhuriComposerSelection(id: "s1", selection: bookButton)],
            canSelect: false
        ),
        title: "Website changes"
    )

    static let all: [Frame] = [empty, streaming, confirmOne, confirmMany, photos, busy, refused, full, signedOut, paused, offline, cutOff, throttled, allowed, continued, deepInput, selections, selectionsBlocked, selectionsRefused, confirmPage, switched, justSwitched, limit]

    static func frame(_ name: String) -> Frame? { all.first { $0.name == name } }

    /// I8: the conversation list (29 Nov 2026 in Dhaka).
    static let conversations = GhuriConversationPage(count: 6, results: [
        GhuriConversationSummary(id: "c-axio", title: "Brake pads for Axio", createdAt: "2026-11-29T03:30:00Z", updatedAt: "2026-11-29T03:41:00Z"),
        GhuriConversationSummary(id: "c-bumper", title: "Bumper damage", createdAt: "2026-11-29T03:00:00Z", updatedAt: "2026-11-29T03:12:00Z"),
        GhuriConversationSummary(id: "c-service-2", title: "Monthly service check", createdAt: "2026-11-29T02:45:00Z", updatedAt: "2026-11-29T02:50:00Z", continuedFrom: "c-service"),
        GhuriConversationSummary(id: "c-service", title: "Monthly service check", createdAt: "2026-11-28T10:00:00Z", updatedAt: "2026-11-29T02:31:00Z", continuedIn: "c-service-2"),
        GhuriConversationSummary(id: "c-oil", title: "New oil filter price", createdAt: "2026-11-28T12:00:00Z", updatedAt: "2026-11-28T12:05:00Z"),
        GhuriConversationSummary(id: "c-invoices", title: "বাকি ইনভয়েস", createdAt: "2026-11-27T15:00:00Z", updatedAt: "2026-11-27T15:40:00Z"),
    ])

    /// 10:00 on 29 Nov 2026 in Dhaka.
    static let now = Date(timeIntervalSince1970: 1_795_924_800)
}

/// Records what the screen asked for, and shows a fixed state. Nothing is sent anywhere.
@MainActor
final class RecordingSource: GhuriChatSource {
    var state: GhuriChatState { didSet { watchers.values.forEach { $0(state) } } }
    let labels: GhuriLabels
    var calls: [String] = [] { didSet { onCall?(calls) } }
    var decisions: [[GhuriDecision]] = []
    var onCall: (([String]) -> Void)?
    var page: GhuriConversationPage
    /// When set, the list fails with this problem.
    var listProblem: GhuriProblem?
    var photos: Bool
    private var watchers: [Int: @MainActor (GhuriChatState) -> Void] = [:]
    private var next = 0
    /// How many watches are still running (a screen that moved on must have stopped its own).
    var activeWatches: Int { watchers.count }

    init(state: GhuriChatState, labels: GhuriLabels, page: GhuriConversationPage = Fixtures.conversations, photos: Bool = true) {
        self.state = state
        self.labels = labels
        self.page = page
        self.photos = photos
    }

    func watch(_ onChange: @escaping @MainActor (GhuriChatState) -> Void) -> GhuriCancellable {
        let id = next
        next += 1
        watchers[id] = onChange
        onChange(state)
        return GhuriCancelBlock { [weak self] in
            MainActor.assumeIsolated { _ = self?.watchers.removeValue(forKey: id) }
        }
    }

    func watchTurnEnds(_ onTurnEnd: @escaping @MainActor (String) -> Void) -> GhuriCancellable { GhuriCancelBlock {} }

    func send(_ text: String) async { calls.append("send:\(text)") }
    func decide(_ decisions: [GhuriDecision]) async {
        self.decisions.append(decisions)
        let text = decisions.map { "\($0.approvalId)=\($0.approved ? ($0.allowForConversation ? "allow" : "yes") : "no")" }.joined(separator: ",")
        calls.append("decide:\(text)")
    }
    func revokeAllowance(_ toolName: String) async { calls.append("revoke:\(toolName)") }
    func stop() async { calls.append("stop") }
    func retry() async { calls.append("retry") }
    func dismissProblem() async { calls.append("dismiss") }
    func reload() async { calls.append("reload") }
    func resumeAfterPause() async { calls.append("resume") }
    func newConversation() async { calls.append("new") }
    func continueConversation() async { calls.append("continue") }
    func openConversation(_ id: String) async { calls.append("open:\(id)") }
    func listConversations(limit: Int, offset: Int) async throws -> GhuriConversationPage {
        calls.append("list:\(offset)")
        if let listProblem { throw GhuriChatError(listProblem) }
        return page
    }
    func addPhotos(_ photos: [GhuriPhoto]) async -> [String] {
        calls.append("photos:\(photos.count)")
        return photos.indices.map { "p\($0)" }
    }
    func removeUpload(_ id: String) async { calls.append("remove:\(id)") }
    func retryUpload(_ id: String) async { calls.append("retryUpload:\(id)") }
    func attachmentLimits() -> GhuriAttachmentLimits? { photos ? Fixtures.limits : nil }
    func loadCapabilities() async { calls.append("capabilities") }
    func appForeground() async { calls.append("foreground") }
    func appBackground() async { calls.append("background") }
    func removeSelection(_ id: String) async { calls.append("removeSelection:\(id)") }
    func selectionLimit() -> Int { 3 }
}
