// "Needs your OK": one change (Confirm, Cancel, Allow for this conversation) or many, folded into the compact list
// with ticks. Decisions are only ever made from a tap here (docs/mobile-client.md, section 8), and every button sends
// one explicit decision for each change this card drew: never "all", never something that arrived after it was drawn.
// Nothing that will be sent is summarised away: every line opens to all its changes and its exact input.
import SwiftUI

/// Lines shown per tool before "Show all".
let foldedLines = 3

struct ApprovalsCard: View {
    let pending: [GhuriPendingApproval]
    let labels: GhuriLabels
    let enabled: Bool
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: style.cornerRadius, style: .continuous)
        VStack(alignment: .leading, spacing: 0) {
            if pending.count == 1, let one = pending.first {
                OneChange(approval: one, labels: labels, enabled: enabled)
            } else {
                ManyChanges(pending: pending, labels: labels, enabled: enabled)
            }
        }
        .background(shape.fill(style.colors.card))
        .overlay(shape.strokeBorder(.tint.opacity(0.35), lineWidth: 1))
        .clipShape(shape)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(GhuriChatIdentifiers.confirmCard)
    }
}

private struct CardHeader: View {
    let title: String
    let labels: GhuriLabels
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: "pencil.line").foregroundStyle(.tint).accessibilityHidden(true)
            Text(title).font(style.fonts.cardTitle).foregroundStyle(style.colors.text)
                .frame(maxWidth: .infinity, alignment: .leading)
            Text(labels.needsOk).font(style.fonts.secondary).foregroundStyle(.tint)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .frame(minHeight: 50)
        .background(Rectangle().fill(.tint.opacity(0.08)))
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }
}

/// The decision buttons: Cancel (plain) and Confirm (accent), each at least 44 points tall.
struct DecisionButtons: View {
    let cancel: String
    let confirm: String
    let enabled: Bool
    var confirmEnabled = true
    let onCancel: () -> Void
    let onConfirm: () -> Void
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        HStack(spacing: 12) {
            Button(action: onCancel) {
                Text(cancel).font(style.fonts.bodyEmphasized).frame(maxWidth: .infinity, minHeight: 48)
            }
            .buttonStyle(FilledButtonStyle(prominent: false))
            .disabled(!enabled)
            Button(action: onConfirm) {
                Text(confirm).font(style.fonts.bodyEmphasized).frame(maxWidth: .infinity, minHeight: 48)
            }
            .buttonStyle(FilledButtonStyle(prominent: true))
            .disabled(!enabled || !confirmEnabled)
        }
    }
}

private struct OneChange: View {
    let approval: GhuriPendingApproval
    let labels: GhuriLabels
    let enabled: Bool
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style
    @Environment(\.ghuriChatSlots) private var slots

    var body: some View {
        let a = approval
        // With nothing else to read (no product lines, no summary, no app card), the exact input is shown open:
        // a card never asks for an OK on a title alone.
        let bare = slots.confirmSummary[a.toolName] == nil && a.rows.isEmpty
            && (a.preview?.summary.trimmingCharacters(in: .whitespaces).isEmpty ?? true)
        let exact = bare || controller.exactShown.contains(a.approvalId)
        CardHeader(title: a.displayTitle, labels: labels)
        VStack(alignment: .leading, spacing: 8) {
            if let custom = slots.confirmSummary[a.toolName] {
                custom(a)
            } else {
                let rows = a.rows
                if rows.isEmpty, let summary = a.preview?.summary {
                    Text(summary).font(style.fonts.body).foregroundStyle(style.colors.text)
                }
                ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                    ChangeRow(label: row.label, value: row.value, font: style.fonts.body)
                }
            }
            if a.started {
                Text(labels.outcomeUnknown).font(style.fonts.secondary).foregroundStyle(style.colors.muted)
            }
            if let input = a.input, bare {
                Text(labels.exactValues).font(style.fonts.secondary.weight(.semibold)).foregroundStyle(style.colors.muted)
                ExactValues(input: input)
            } else if let input = a.input {
                Button { controller.toggle(\.exactShown, a.approvalId) } label: {
                    Text(labels.exactValues).font(style.fonts.secondary).foregroundStyle(.tint)
                        .frame(minHeight: 44, alignment: .leading)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityValue(exact ? labels.showLess : labels.showMore)
                if exact { ExactValues(input: input) }
            }
        }
        .padding(16)
        Divider()
        DecisionButtons(
            cancel: labels.cancel, confirm: labels.confirm, enabled: enabled,
            onCancel: { controller.decide([GhuriDecision(approvalId: a.approvalId, approved: false)]) },
            onConfirm: { controller.decide([GhuriDecision(approvalId: a.approvalId, approved: true)]) }
        )
        .padding(16)
        if a.allowable {
            Button {
                controller.decide([GhuriDecision(approvalId: a.approvalId, approved: true, allowForConversation: true)])
            } label: {
                VStack(alignment: .leading, spacing: 4) {
                    Label {
                        Text(labels.allowChoice).font(style.fonts.bodyEmphasized).foregroundStyle(style.colors.text)
                    } icon: {
                        Image(systemName: "checkmark.shield").foregroundStyle(style.colors.success)
                    }
                    Text(labels.allowHint([a.displayTitle], false)).font(style.fonts.secondary)
                        .foregroundStyle(style.colors.muted)
                        .fixedSize(horizontal: false, vertical: true)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
                .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(style.colors.composer))
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!enabled)
            .padding([.horizontal, .bottom], 16)
        }
    }
}

/// Values longer than this, or on several lines, go under their label at full width.
let sideBySideMax = 40
/// Lines of a long value shown on the card (all of it is under "Exactly what will be sent").
let longValueLines = 12

/// A label and its value, read as one: side by side when the value is short, else the value under the label.
struct ChangeRow: View {
    let label: String
    let value: String
    let font: Font
    @Environment(\.ghuriChatStyle) private var style
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let stacked = typeSize.isAccessibilitySize || value.count > sideBySideMax || value.contains("\n")
        let layout = stacked ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 12))
        layout {
            Text(label).font(font).foregroundStyle(style.colors.muted)
                .frame(minWidth: stacked ? nil : 96, alignment: .leading)
            Text(value).font(font).foregroundStyle(style.colors.text)
                .lineLimit(longValueLines)
                .frame(maxWidth: .infinity, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
    }
}

/// Exactly what will be sent: the whole input, every key and value.
struct ExactValues: View {
    let input: GhuriJSON
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            Text(input.prettyPrinted)
                .font(style.fonts.code)
                .foregroundStyle(style.colors.text)
                .textSelection(.enabled)
                .fixedSize(horizontal: false, vertical: true)
                .padding(12)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(style.colors.composer))
        .accessibilityIdentifier(GhuriChatIdentifiers.exactValues)
    }
}

private struct ManyChanges: View {
    let pending: [GhuriPendingApproval]
    let labels: GhuriLabels
    let enabled: Bool
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        // The changes this card drew, captured by its buttons: a tap decides exactly these.
        let drawn = pending
        let groups = Self.groups(drawn)
        let ticked = drawn.filter { !controller.unticked.contains($0.approvalId) }.count
        CardHeader(title: labels.changes(drawn.count), labels: labels)
        ForEach(groups, id: \.tool) { group in
            GroupBlock(tool: group.tool, items: group.items, labels: labels, enabled: enabled)
        }
        Divider()
        DecisionButtons(
            cancel: labels.cancelAll, confirm: labels.confirmN(ticked), enabled: enabled, confirmEnabled: ticked > 0,
            onCancel: { controller.decide(controller.cancelDecisions(drawn)) },
            onConfirm: { controller.decide(controller.manyDecisions(drawn)) }
        )
        .padding([.horizontal, .top], 16)
        Text(labels.unticked).font(style.fonts.footnote).foregroundStyle(style.colors.muted)
            .frame(maxWidth: .infinity)
            .multilineTextAlignment(.center)
            .padding(.vertical, 12)
    }

    /// The changes by tool, in the order the tools first appear.
    static func groups(_ pending: [GhuriPendingApproval]) -> [(tool: String, items: [GhuriPendingApproval])] {
        var order: [String] = []
        var by: [String: [GhuriPendingApproval]] = [:]
        for a in pending {
            if by[a.toolName] == nil { order.append(a.toolName) }
            by[a.toolName, default: []].append(a)
        }
        return order.map { ($0, by[$0] ?? []) }
    }
}

private struct GroupBlock: View {
    let tool: String
    let items: [GhuriPendingApproval]
    let labels: GhuriLabels
    let enabled: Bool
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        let ids = items.map(\.approvalId)
        let ticked = items.filter { !controller.unticked.contains($0.approvalId) }.count
        let all = ticked == items.count
        let expanded = controller.expandedGroups.contains(tool)
        let foldable = items.count > foldedLines + 1
        let shown = expanded || !foldable ? items : Array(items.prefix(foldedLines))
        let title = items.first?.displayTitle ?? tool

        Button { controller.setTicked(ids, !all) } label: {
            HStack(spacing: 12) {
                TickMark(state: all ? .on : ticked == 0 ? .off : .mixed)
                Text("\(title) · \(items.count)").font(style.fonts.bodyEmphasized).foregroundStyle(style.colors.text)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text(labels.many.ticked(ticked, items.count)).font(style.fonts.secondary).foregroundStyle(style.colors.muted)
            }
            .padding(.horizontal, 16)
            .frame(minHeight: 48)
            .background(Rectangle().fill(style.colors.composer.opacity(0.6)))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .accessibilityAddTraits(all ? .isSelected : [])

        ForEach(shown) { a in
            LineView(approval: a, labels: labels, enabled: enabled)
        }
        if foldable {
            Button { controller.toggle(\.expandedGroups, tool) } label: {
                Text(expanded ? labels.many.showFewer : labels.many.showAll(items.count))
                    .font(style.fonts.secondary).foregroundStyle(.tint)
                    .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                    .padding(.horizontal, 16)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
    }
}

/// One line of the compact list: its tick, its first change, and a button that opens it to everything it will send.
private struct LineView: View {
    let approval: GhuriPendingApproval
    let labels: GhuriLabels
    let enabled: Bool
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        let a = approval
        let on = !controller.unticked.contains(a.approvalId)
        let open = controller.openedLines.contains(a.approvalId)
        let summary = a.preview?.summary.trimmingCharacters(in: .whitespaces).isEmpty == false ? a.preview!.summary : a.displayTitle
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 0) {
                // The whole line ticks, not only the mark: a bigger target, read as one control.
                Button { controller.setTicked([a.approvalId], !on) } label: {
                    HStack(spacing: 12) {
                        TickMark(state: on ? .on : .off)
                        Text(summary).font(style.fonts.body).foregroundStyle(on ? style.colors.text : style.colors.muted)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        if let first = a.rows.first {
                            Text(first.value.components(separatedBy: "\n")[0]).font(style.fonts.secondary).foregroundStyle(style.colors.muted)
                                .lineLimit(1).frame(maxWidth: 140, alignment: .trailing)
                                .multilineTextAlignment(.trailing)
                        }
                    }
                    .padding(.leading, 16)
                    .frame(minHeight: 48)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(!enabled)
                .accessibilityAddTraits(on ? .isSelected : [])
                .accessibilityIdentifier("ghuri-line-\(a.approvalId)")

                Button { controller.toggle(\.openedLines, a.approvalId) } label: {
                    Image(systemName: open ? "chevron.up" : "chevron.down")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(style.colors.muted)
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(labels.many.details)
                .accessibilityValue(open ? labels.showLess : labels.showMore)
                .accessibilityIdentifier("ghuri-details-\(a.approvalId)")
                .padding(.trailing, 4)
            }
            if open { LineDetails(approval: a, labels: labels) }
        }
    }
}

/// An opened line: every change the product described, then exactly what will be sent.
private struct LineDetails: View {
    let approval: GhuriPendingApproval
    let labels: GhuriLabels
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            ForEach(Array(approval.rows.enumerated()), id: \.offset) { _, row in
                ChangeRow(label: row.label, value: row.value, font: style.fonts.secondary)
            }
            if approval.started {
                Text(labels.outcomeUnknown).font(style.fonts.secondary).foregroundStyle(style.colors.muted)
            }
            if let input = approval.input {
                Text(labels.exactValues).font(style.fonts.secondary.weight(.semibold)).foregroundStyle(style.colors.muted)
                    .padding(.top, 4)
                ExactValues(input: input)
            }
        }
        .padding(.leading, 52)
        .padding(.trailing, 16)
        .padding(.bottom, 12)
    }
}

/// A round tick: on, off, or some of a group.
struct TickMark: View {
    enum State { case on, off, mixed }
    let state: State

    var body: some View {
        Group {
            switch state {
            case .on: Image(systemName: "checkmark.circle").foregroundStyle(.tint)
            case .mixed: Image(systemName: "minus.circle").foregroundStyle(.tint)
            case .off: Image(systemName: "circle").foregroundStyle(Color(uiColor: .tertiaryLabel))
            }
        }
        .font(.title3)
        .frame(width: 24, height: 24)
        .accessibilityHidden(true)
    }
}

/// A filled button: the accent with text that reads on it, or a quiet grey one.
struct FilledButtonStyle: ButtonStyle {
    let prominent: Bool
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.ghuriChatStyle) private var style
    @Environment(\.colorScheme) private var scheme

    func makeBody(configuration: Configuration) -> some View {
        let shape = RoundedRectangle(cornerRadius: style.buttonRadius, style: .continuous)
        return configuration.label
            .foregroundStyle(prominent ? AnyShapeStyle(style.onAccent(in: scheme)) : AnyShapeStyle(.tint))
            .background {
                if prominent {
                    shape.fill(.tint)
                } else {
                    shape.fill(style.colors.composer)
                }
            }
            .opacity(isEnabled ? (configuration.isPressed ? 0.75 : 1) : 0.4)
            .contentShape(shape)
    }
}
