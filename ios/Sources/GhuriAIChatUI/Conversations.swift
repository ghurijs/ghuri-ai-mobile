// The conversation list (history): today's and earlier conversations, newest first, with the marks for one that
// continues a full conversation and for a full one that went on elsewhere. The system search field filters the titles
// already loaded (no server change); more load as the list scrolls.
import SwiftUI

/// Conversations loaded per page.
let listPage = 30

private struct NowKey: EnvironmentKey {
    static let defaultValue: () -> Date = { Date() }
}

extension EnvironmentValues {
    /// The clock the list's "Today" is read from (tests fix it).
    public var ghuriNow: () -> Date {
        get { self[NowKey.self] }
        set { self[NowKey.self] = newValue }
    }
}

enum ListDates {
    static func parse(_ iso: String) -> Date? {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = f.date(from: iso) { return d }
        f.formatOptions = [.withInternetDateTime]
        return f.date(from: iso)
    }

    /// When stronger models are back ("1 January", "January 1", "১ জানুয়ারি") and the month before it, whose use is spent
    /// ("December"): in the chat's language, as the device's region writes it when the device has the same language. Both
    /// in UTC, as the limit is counted: west of it, the local date would be a day early.
    static func limit(_ resetsAt: Date, bangla: Bool, device: Locale = .current) -> (date: String, month: String) {
        let same = device.identifier.lowercased().hasPrefix(bangla ? "bn" : "en")
        // The limit's months are the Gregorian ones, whatever calendar the region uses; Bangla digits as in every label.
        var parts = Locale.Components(locale: same ? device : Locale(identifier: bangla ? "bn_BD" : "en_GB"))
        parts.calendar = .gregorian
        parts.numberingSystem = Locale.NumberingSystem(bangla ? "beng" : "latn")
        let locale = Locale(components: parts)
        func words(_ date: Date, _ template: String) -> String {
            let f = DateFormatter()
            f.locale = locale
            f.timeZone = TimeZone(identifier: "UTC")
            f.setLocalizedDateFormatFromTemplate(template)
            return f.string(from: date)
        }
        return (words(resetsAt, "dMMMM"), words(resetsAt.addingTimeInterval(-1), "MMMM"))
    }

    static func formatter(_ bangla: Bool, _ pattern: String) -> DateFormatter {
        let f = DateFormatter()
        f.locale = Locale(identifier: bangla ? "bn_BD" : "en_GB")
        f.dateFormat = pattern
        return f
    }
}

/// The conversation list, for a controller in the environment. The chat screen pushes it from its history button; an
/// app drawing its own screens (level 4) can show it anywhere in a NavigationStack.
public struct GhuriConversationList: View {
    let labels: GhuriLabels
    let screenWords: GhuriScreenWords
    let currentId: String?
    let onOpen: (String) -> Void
    let onNew: () -> Void

    public init(labels: GhuriLabels, screenWords: GhuriScreenWords, currentId: String?, onOpen: @escaping (String) -> Void, onNew: @escaping () -> Void) {
        self.labels = labels
        self.screenWords = screenWords
        self.currentId = currentId
        self.onOpen = onOpen
        self.onNew = onNew
    }
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style
    @Environment(\.ghuriNow) private var now
    @State private var items: [GhuriConversationSummary] = []
    @State private var total = 0
    @State private var loading = true
    @State private var problem: GhuriProblem?
    @State private var query = ""

    public var body: some View {
        let shown = query.trimmingCharacters(in: .whitespaces).isEmpty
            ? items : items.filter { $0.title.localizedCaseInsensitiveContains(query.trimmingCharacters(in: .whitespaces)) }
        let today = shown.filter { c in ListDates.parse(c.updatedAt).map { Calendar.current.isDate($0, inSameDayAs: now()) } == true }
        let earlier = shown.filter { c in !today.contains { $0.id == c.id } }
        Group {
            if items.isEmpty && loading {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if items.isEmpty, let problem {
                ScrollView {
                    ProblemCard(problem: problem, state: GhuriChatState(), labels: labels, onRetry: { Task { await load(0) } }, canDismiss: false)
                        .padding(16)
                }
            } else if items.isEmpty {
                Text(labels.noConversations).font(style.fonts.body).foregroundStyle(style.colors.muted)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                List {
                    if !today.isEmpty {
                        Section(screenWords.today) { rows(today, today: true) }
                    }
                    if !earlier.isEmpty {
                        Section(screenWords.earlier) { rows(earlier, today: false) }
                    }
                    if loading {
                        HStack { Spacer(); ProgressView(); Spacer() }.listRowBackground(Color.clear)
                    }
                }
                .listStyle(.insetGrouped)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(GhuriChatIdentifiers.conversations)
        .navigationTitle(labels.conversations)
        .navigationBarTitleDisplayMode(.large)
        .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: labels.searchChats)
        .toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                Button(action: onNew) { Image(systemName: "square.and.pencil").frame(width: 44, height: 44) }
                    .accessibilityLabel(labels.newConversation)
            }
        }
        .task { await load(0) }
    }

    @ViewBuilder private func rows(_ list: [GhuriConversationSummary], today: Bool) -> some View {
        ForEach(list) { c in
            Button { onOpen(c.id) } label: {
                ConversationRow(conversation: c, today: today, labels: labels)
            }
            .foregroundStyle(style.colors.text)
            .listRowBackground(c.id == currentId ? AnyView(Rectangle().fill(.tint.opacity(0.1))) : AnyView(style.colors.card))
            .accessibilityAddTraits(c.id == currentId ? .isSelected : [])
            .onAppear {
                if c.id == items.last?.id, !loading, problem == nil, items.count < total { Task { await load(items.count) } }
            }
        }
    }

    private func load(_ offset: Int) async {
        loading = true
        defer { loading = false }
        do {
            let page = try await controller.listConversations(limit: listPage, offset: offset)
            if offset == 0 {
                items = page.results
            } else {
                var seen = Set(items.map(\.id))
                items += page.results.filter { seen.insert($0.id).inserted }
            }
            total = page.count
            problem = nil
        } catch let e as GhuriChatError {
            problem = e.problem
        } catch {
            problem = GhuriProblem(.unavailable)
        }
    }
}

private struct ConversationRow: View {
    let conversation: GhuriConversationSummary
    let today: Bool
    let labels: GhuriLabels
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        let c = conversation
        let date = ListDates.parse(c.updatedAt)
        let full = date.map { ListDates.formatter(labels.bangla, "d MMM yyyy, HH:mm").string(from: $0) } ?? ""
        let short = date.map { ListDates.formatter(labels.bangla, today ? "HH:mm" : "d MMM yyyy, HH:mm").string(from: $0) } ?? ""
        HStack {
            VStack(alignment: .leading, spacing: 3) {
                Text(c.title.trimmingCharacters(in: .whitespaces).isEmpty ? labels.newChat : c.title)
                    .font(style.fonts.body).foregroundStyle(style.colors.text).lineLimit(2)
                Group {
                    if c.continuedIn != nil {
                        HStack(spacing: 4) {
                            Image(systemName: "archivebox").accessibilityHidden(true)
                            Text("\(labels.many.fullContinued) · \(short)")
                        }
                        .foregroundStyle(style.colors.muted)
                    } else if c.continuedFrom != nil {
                        HStack(spacing: 4) {
                            Image(systemName: "arrow.turn.down.right").foregroundStyle(.tint).accessibilityHidden(true)
                            Text(labels.many.continued).foregroundStyle(.tint)
                            Text("· \(short)").foregroundStyle(style.colors.muted)
                        }
                    } else {
                        Text(full).foregroundStyle(style.colors.muted)
                    }
                }
                .font(style.fonts.secondary)
            }
            Spacer(minLength: 8)
            Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(Color(uiColor: .tertiaryLabel))
                .accessibilityHidden(true)
        }
        .padding(.vertical, 4)
        .frame(minHeight: 44)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}
