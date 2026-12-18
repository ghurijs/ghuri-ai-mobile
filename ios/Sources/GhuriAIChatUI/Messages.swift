// One message: the user's bubble and photos, or the assistant's reply with its tool steps (folded when one tool ran
// many times in a row) and the pictures tools returned.
import SwiftUI

/// Steps of one tool in a row from this many on are folded into one line.
let foldFrom = 3

/// A reply's parts with runs of one tool folded together.
enum Piece: Identifiable {
    case text(id: String, blocks: [GhuriMarkdownBlock])
    case step(GhuriToolStep)
    case fold([GhuriToolStep])
    case notice(GhuriNotice)

    var id: String {
        switch self {
        case let .text(id, _): return "t:" + id
        case let .step(s): return "s:" + s.toolCallId
        case let .fold(steps): return "f:" + (steps.first?.toolCallId ?? "")
        case let .notice(n): return "n:" + n.id
        }
    }

    static func of(_ parts: [GhuriMessagePart], notices: [GhuriNotice] = []) -> [Piece] {
        var out: [Piece] = []
        var run: [GhuriToolStep] = []
        func flush() {
            if run.count >= foldFrom { out.append(.fold(run)) } else { out += run.map { .step($0) } }
            run = []
        }
        // A notice this version does not know is not drawn.
        let known = notices.filter { $0.kind == .modelSwitch || $0.kind == .modelLimit }
        func add(_ here: [GhuriNotice]) {
            if here.isEmpty { return }
            flush()
            out += here.map { .notice($0) }
        }
        for (i, part) in parts.enumerated() {
            add(known.filter { $0.at == i })
            switch part {
            case let .tool(step):
                // A change waiting for a decision is on the confirm card below, not a step.
                if step.state == .awaitingApproval { continue }
                if let first = run.first, first.toolName != step.toolName { flush() }
                run.append(step)
            case let .text(id, text, blocks):
                flush()
                if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { out.append(.text(id: id, blocks: blocks)) }
            case .attachments, .selections:
                flush()
            }
        }
        add(known.filter { $0.at >= parts.count })
        flush()
        return out
    }
}

/// A step's short detail: how many it found, or the first short value it was given ("Ga-12-3456").
func stepDetail(_ step: GhuriToolStep, labels: GhuriLabels) -> String? {
    if step.state == .done, let out = step.output {
        var count: Int?
        switch out {
        case let .array(items): count = items.count
        case .object:
            if case let .array(r)? = out["results"] { count = r.count }
            else if case let .array(r)? = out["items"] { count = r.count }
            else if case let .number(n)? = out["count"] { count = Int(n) }
        default: break
        }
        if let count { return labels.found(count) }
    }
    guard case let .object(pairs)? = step.input else { return nil }
    for pair in pairs {
        if case let .string(s) = pair.value, !s.trimmingCharacters(in: .whitespaces).isEmpty, s.count <= 32 { return s }
    }
    return nil
}

/// What a step's chip says.
func stepText(_ step: GhuriToolStep, labels: GhuriLabels) -> String {
    let title = step.displayTitle
    switch step.state {
    case .input, .running: return "\(labels.running) \(title)"
    case .denied: return "\(title) · \(labels.cancelled)"
    case .error: return "\(title) · \(labels.stepFailed)"
    default:
        if step.granted { return "\(title) · \(labels.confirmedAllowed)" }
        if step.allowed { return "\(title) · \(labels.allowed)" }
        if step.approvalId != nil { return "\(title) · \(labels.confirmed)" }
        return [title, stepDetail(step, labels: labels)].compactMap { $0 }.joined(separator: " · ")
    }
}

struct MessageView: View {
    let message: GhuriMessage
    let labels: GhuriLabels
    let working: Bool
    @Binding var opened: OpenedPicture?

    var body: some View {
        if message.role == .user {
            UserMessageView(message: message, labels: labels, opened: $opened)
        } else {
            AssistantMessageView(message: message, labels: labels, working: working, opened: $opened)
        }
    }
}

private struct UserMessageView: View {
    let message: GhuriMessage
    let labels: GhuriLabels
    @Binding var opened: OpenedPicture?
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        VStack(alignment: .trailing, spacing: 6) {
            ForEach(Array(message.parts.enumerated()), id: \.offset) { _, part in
                switch part {
                case let .selections(_, selections):
                    SentSelectionsView(selections: selections, labels: labels)
                case let .attachments(_, attachments):
                    HStack(spacing: 6) {
                        ForEach(Array(attachments.enumerated()), id: \.offset) { i, a in
                            let description = labels.showPicture(i + 1, attachments.count)
                            PictureView(origin: .url(a.thumbnailURL), description: description, size: attachments.count == 1 ? 148 : 96) {
                                opened = OpenedPicture(image: $0, description: description)
                            }
                        }
                    }
                case let .text(_, text, _):
                    Text(text)
                        .font(style.fonts.body)
                        .foregroundStyle(style.colors.onUserBubble)
                        .textSelection(.enabled)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                        .background(RoundedRectangle(cornerRadius: style.bubbleRadius, style: .continuous).fill(style.colors.userBubble))
                case .tool:
                    EmptyView()
                }
            }
        }
        .padding(.leading, 48)
        .frame(maxWidth: .infinity, alignment: .trailing)
    }
}

private struct AssistantMessageView: View {
    let message: GhuriMessage
    let labels: GhuriLabels
    let working: Bool
    @Binding var opened: OpenedPicture?

    var body: some View {
        let pieces = Piece.of(message.parts, notices: message.notices)
        // The switch line stands in for "Working…" until the next step or words.
        let switching: GhuriNotice? = pieces.last.flatMap {
            if working, case let .notice(n) = $0, n.kind == .modelSwitch { return n } else { return nil }
        }
        VStack(alignment: .leading, spacing: 10) {
            ForEach(pieces) { piece in
                switch piece {
                case let .text(_, blocks): MarkdownBlocksView(blocks: blocks).textSelection(.enabled)
                case let .step(step): StepView(step: step, labels: labels, opened: $opened)
                case let .fold(steps): FoldView(steps: steps, labels: labels, opened: $opened)
                case let .notice(n):
                    if n.kind == .modelLimit {
                        LimitNote(notice: n, labels: labels)
                    } else {
                        SwitchLine(text: labels.modelSwitched(n.toolName ?? ""), working: n.id == switching?.id)
                    }
                }
            }
            if working, switching == nil, !pieces.contains(where: { if case let .step(s) = $0 { return s.state.isActive } else { return false } }),
               !(pieces.last.map { if case .text = $0 { return true } else { return false } } ?? false) {
                TypingDots(description: labels.running)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct StepView: View {
    let step: GhuriToolStep
    let labels: GhuriLabels
    @Binding var opened: OpenedPicture?
    @Environment(\.ghuriChatStyle) private var style
    @Environment(\.ghuriChatSlots) private var slots

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 8) {
                StepIcon(state: step.state, allowed: step.allowed)
                Text(stepText(step, labels: labels))
                    .font(style.fonts.secondary)
                    .foregroundStyle(step.state == .denied ? style.colors.muted : style.colors.text)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .frame(minHeight: 36)
            .background(RoundedRectangle(cornerRadius: style.stepRadius, style: .continuous).fill(style.colors.step))
            .accessibilityElement(children: .combine)

            if step.state == .error, let error = step.errorText, !error.isEmpty {
                Text(error).font(style.fonts.footnote).foregroundStyle(style.colors.muted)
            }
            if !step.images.isEmpty {
                HStack(spacing: 6) {
                    ForEach(Array(step.images.enumerated()), id: \.offset) { i, image in
                        let description = labels.showPicture(i + 1, step.images.count)
                        PictureView(origin: .base64(image.data), description: description) {
                            opened = OpenedPicture(image: $0, description: labels.picture)
                        }
                    }
                }
            }
            if step.state == .done, let result = slots.stepResult[step.toolName] { result(step) }
        }
    }
}

struct StepIcon: View {
    let state: GhuriToolState
    var allowed = false
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        Group {
            switch state {
            case .input, .running: ProgressView().controlSize(.small).tint(.accentColor)
            case .error: Image(systemName: "exclamationmark.circle").foregroundStyle(style.colors.danger)
            case .denied: Image(systemName: "xmark").foregroundStyle(style.colors.muted)
            default:
                Image(systemName: allowed ? "checkmark.shield" : "checkmark").foregroundStyle(style.colors.success)
            }
        }
        .font(.footnote.weight(.semibold))
        .frame(width: 18, height: 18)
        .accessibilityHidden(true)
    }
}

private struct FoldView: View {
    let steps: [GhuriToolStep]
    let labels: GhuriLabels
    @Binding var opened: OpenedPicture?
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        let key = steps.first?.toolCallId ?? ""
        let open = controller.openFolds.contains(key)
        let counts = GhuriStepCounts(
            done: steps.filter { $0.state == .done }.count,
            failed: steps.filter { $0.state == .error }.count,
            cancelled: steps.filter { $0.state == .denied }.count,
            running: steps.filter { $0.state.isActive }.count
        )
        VStack(alignment: .leading, spacing: 6) {
            Button { controller.toggle(\.openFolds, key) } label: {
                HStack(spacing: 10) {
                    if counts.running > 0 {
                        ProgressView().controlSize(.small)
                    } else {
                        Image(systemName: counts.failed > 0 ? "exclamationmark.circle" : "checkmark.circle")
                            .foregroundStyle(counts.failed > 0 ? style.colors.danger : style.colors.success)
                    }
                    Text(steps.first?.displayTitle ?? "").font(style.fonts.body).foregroundStyle(style.colors.text)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Text(labels.many.counts(counts)).font(style.fonts.secondary).foregroundStyle(style.colors.muted)
                    Image(systemName: open ? "chevron.up" : "chevron.down").font(.footnote.weight(.semibold))
                        .foregroundStyle(style.colors.muted)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .frame(minHeight: 44)
                .background(RoundedRectangle(cornerRadius: style.stepRadius, style: .continuous).fill(style.colors.step))
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityValue(open ? labels.showLess : labels.showMore)
            .accessibilityHint(labels.many.details)
            if open {
                ForEach(steps) { StepView(step: $0, labels: labels, opened: $opened).padding(.leading, 12) }
            }
        }
    }
}

/// "Switched to design mode": a dot and quiet words. The dot breathes while nothing has followed the line yet.
private struct SwitchLine: View {
    let text: String
    let working: Bool
    @State private var dim = false
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        HStack(spacing: 10) {
            Circle().fill(.tint).frame(width: 8, height: 8)
                .opacity(working && dim ? 0.3 : 1)
                .animation(working ? .easeInOut(duration: 0.6).repeatForever() : .default, value: working && dim)
            Text(text).font(style.fonts.secondary).foregroundStyle(style.colors.muted)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(minHeight: 24)
        .onAppear { dim = true }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(text)
        .accessibilityAddTraits(.isStaticText)
    }
}

/// The month's stronger help is used up: a plain note, not a problem (the work goes on).
private struct LimitNote: View {
    let notice: GhuriNotice
    let labels: GhuriLabels
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: style.cornerRadius, style: .continuous)
        if let resetsAt = notice.resetsAt.flatMap(ListDates.parse) {
            let dates = ListDates.limit(resetsAt, bangla: labels.bangla)
            Text(labels.modelLimit(dates.date, dates.month))
                .font(style.fonts.secondary)
                .foregroundStyle(style.colors.text)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
                .background(shape.fill(style.colors.step))
                .overlay(shape.strokeBorder(style.colors.separator, lineWidth: 1))
        }
    }
}

struct TypingDots: View {
    let description: String
    @State private var on = false
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        HStack(spacing: 5) {
            ForEach(0..<3) { i in
                Circle().fill(style.colors.muted).frame(width: 8, height: 8)
                    .opacity(on ? 1 : 0.3)
                    .animation(.easeInOut(duration: 0.6).repeatForever().delay(Double(i) * 0.15), value: on)
            }
        }
        .frame(minHeight: 24)
        .onAppear { on = true }
        .accessibilityElement()
        .accessibilityLabel(description)
    }
}
