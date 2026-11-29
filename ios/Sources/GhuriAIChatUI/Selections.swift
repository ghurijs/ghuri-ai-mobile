// What the user pointed at on the app's page (GhuriChatSource.addSelection): chips above the composer, each with a
// remove button, the note under them, the notice when the open conversation cannot take them, and the chips of a
// sent message (without a remove button). As the web widget draws them.
import SwiftUI

/// One chip: the pointer mark and the label, and a remove button when `onRemove` is given (the composer's).
struct SelectionChip: View {
    let selection: GhuriPageSelection
    let labels: GhuriLabels
    var onRemove: (() -> Void)?
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        HStack(spacing: 6) {
            Image(systemName: "hand.point.up.left")
                .font(.footnote)
                .foregroundStyle(.tint)
                .accessibilityHidden(true)
            Text(selection.label)
                .font(style.fonts.secondary)
                .foregroundStyle(style.colors.text)
                .lineLimit(1)
                .truncationMode(.tail)
                .padding(.vertical, 9)
            if let onRemove {
                Button(action: onRemove) {
                    Image(systemName: "xmark")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(style.colors.muted)
                        .frame(width: 36, height: 36)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(labels.removeSelection): \(selection.label)")
            }
        }
        .padding(.leading, 10)
        .padding(.trailing, onRemove == nil ? 12 : 0)
        .frame(minHeight: 36)
        .fixedSize(horizontal: false, vertical: true)
        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(style.colors.background))
        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(style.colors.separator))
        .accessibilityElement(children: .contain)
    }
}

/// The selections waiting in the composer. In a full conversation only the chips (the full notice says what to do);
/// where the conversation cannot take them, a notice with New conversation; else the note under the chips.
struct ComposerSelectionsView: View {
    let state: GhuriChatState
    let labels: GhuriLabels
    let hasWords: Bool
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        let blocked = !state.full && !state.canSelect
        VStack(alignment: .leading, spacing: 8) {
            if blocked {
                HStack(alignment: .top, spacing: 8) {
                    Image(systemName: "exclamationmark.circle").foregroundStyle(style.colors.warningIcon).accessibilityHidden(true)
                    Text(labels.selectionsNotHere).font(style.fonts.footnote).foregroundStyle(style.colors.text)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .accessibilityElement(children: .combine)
            }
            FlowLayout(spacing: 8) {
                ForEach(state.selections) { s in
                    SelectionChip(selection: s.selection, labels: labels) { controller.removeSelection(s.id) }
                }
            }
            .opacity(blocked ? 0.6 : 1)
            if blocked {
                HStack {
                    Spacer()
                    Button(labels.newConversation) { controller.newConversation() }
                        .font(style.fonts.secondary.weight(.semibold))
                        .foregroundStyle(.tint)
                        .frame(minHeight: 44)
                }
            } else if !state.full {
                Text(hasWords ? labels.selectionsNote(controller.selectionLimit()) : labels.selectionsNeedWords)
                    .font(style.fonts.footnote).foregroundStyle(style.colors.muted)
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: style.cornerRadius, style: .continuous).fill(style.colors.composer))
        .accessibilityIdentifier(GhuriChatIdentifiers.selections)
    }
}

/// What a sent message pointed at, above its words.
struct SentSelectionsView: View {
    let selections: [GhuriPageSelection]
    let labels: GhuriLabels

    var body: some View {
        FlowLayout(spacing: 6, alignment: .trailing) {
            ForEach(Array(selections.enumerated()), id: \.offset) { _, s in
                SelectionChip(selection: s, labels: labels)
            }
        }
    }
}

/// Lays its children out in rows, wrapping when a row is full.
struct FlowLayout: Layout {
    var spacing: CGFloat
    var alignment: HorizontalAlignment = .leading

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let rows = self.rows(proposal.width ?? .infinity, subviews)
        let width = rows.map(\.width).max() ?? 0
        let height = rows.map(\.height).reduce(0, +) + spacing * CGFloat(max(0, rows.count - 1))
        return CGSize(width: proposal.width.map { min($0, width) } ?? width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for row in rows(bounds.width, subviews) {
            var x = alignment == .trailing ? bounds.maxX - row.width : bounds.minX
            for (i, size) in zip(row.indices, row.sizes) {
                subviews[i].place(at: CGPoint(x: x, y: y), proposal: ProposedViewSize(size))
                x += size.width + spacing
            }
            y += row.height + spacing
        }
    }

    private struct Row {
        var indices: [Int] = []
        var sizes: [CGSize] = []
        var width: CGFloat = 0
        var height: CGFloat = 0
    }

    private func rows(_ maxWidth: CGFloat, _ subviews: Subviews) -> [Row] {
        var rows: [Row] = []
        var row = Row()
        for (i, view) in subviews.enumerated() {
            var size = view.sizeThatFits(ProposedViewSize(width: maxWidth, height: nil))
            size.width = min(size.width, maxWidth)
            if !row.indices.isEmpty, row.width + spacing + size.width > maxWidth {
                rows.append(row)
                row = Row()
            }
            row.width += (row.indices.isEmpty ? 0 : spacing) + size.width
            row.height = max(row.height, size.height)
            row.indices.append(i)
            row.sizes.append(size)
        }
        if !row.indices.isEmpty { rows.append(row) }
        return rows
    }
}
