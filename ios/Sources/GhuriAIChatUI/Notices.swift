// Problems (busy, refused, signed out, paused, offline, …), the full conversation and its hand-over. The wording is
// the core's labels; which button each problem offers follows the widget (and the Android screen).
import SwiftUI

/// The buttons a problem offers.
enum ProblemAction: Equatable {
    case tryAgain, resume, newConversation, reload, continueReply, continueSmaller, signIn
}

func problemActions(_ code: GhuriProblemCode) -> [ProblemAction] {
    switch code {
    case .busy, .failed, .unavailable, .storeUnreachable: return [.tryAgain]
    case .paused: return [.resume]
    case .refused, .conversationFull: return [.newConversation]
    case .cutOff, .inProgress: return [.reload]
    case .answerCut, .stepLimit: return [.continueReply]
    case .tooLong: return [.continueSmaller]
    case .signedOut: return [.signIn]
    default: return []
    }
}

/// Whether a problem can be put away (one that must be answered by a button, or that clears itself, cannot).
func problemDismissible(_ code: GhuriProblemCode) -> Bool {
    ![.refused, .reconnecting, .signedOut, .paused, .conversationFull].contains(code)
}

private func problemWarns(_ code: GhuriProblemCode) -> Bool {
    [.busy, .throttled, .inProgress, .paused, .reconnecting, .tokenExpired, .answerCut, .stepLimit, .tooLong, .cutOff, .unavailable]
        .contains(code)
}

private func problemIcon(_ code: GhuriProblemCode) -> String {
    switch code {
    case .busy, .throttled, .inProgress: return "hourglass"
    case .paused: return "pause.circle"
    case .unavailable: return "wifi.slash"
    case .reconnecting, .tokenExpired: return "arrow.triangle.2.circlepath"
    case .cutOff: return "exclamationmark.arrow.triangle.2.circlepath"
    case .answerCut, .stepLimit, .tooLong: return "text.append"
    case .signedOut: return "lock"
    default: return "xmark.circle"
    }
}

struct ProblemCard: View {
    let problem: GhuriProblem
    let state: GhuriChatState
    let labels: GhuriLabels
    /// What "Try again" does; the conversation list gives its own (it loads the list again).
    var onRetry: (() -> Void)?
    /// Whether the problem can be put away here (the conversation list's cannot: there is nothing behind it).
    var canDismiss = true
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style
    @Environment(\.ghuriChatSlots) private var slots

    var body: some View {
        let label = labels.problem(problem.code)
        let warn = problemWarns(problem.code)
        let shape = RoundedRectangle(cornerRadius: style.cornerRadius, style: .continuous)
        let buttons = problemActions(problem.code).filter { $0 != .signIn || slots.signedOutAction != nil }
        let dismissible = canDismiss && problemDismissible(problem.code)
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top, spacing: 12) {
                Image(systemName: problemIcon(problem.code))
                    .font(.title3)
                    .foregroundStyle(warn ? style.colors.warningIcon : style.colors.danger)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 4) {
                    Text(label.title).font(style.fonts.cardTitle).foregroundStyle(style.colors.text)
                        .accessibilityAddTraits(.isHeader)
                    Text(label.text(problem.retryAfter)).font(style.fonts.secondary).foregroundStyle(style.colors.muted)
                        .fixedSize(horizontal: false, vertical: true)
                    if problem.code == .photosRefused || problem.code == .selectionsRefused,
                       let message = problem.message, !message.isEmpty {
                        Text(message).font(style.fonts.footnote).foregroundStyle(style.colors.muted)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            if !buttons.isEmpty || dismissible {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 8) {
                        Spacer(minLength: 0)
                        buttonRow(buttons, dismissible: dismissible)
                    }
                    VStack(alignment: .trailing, spacing: 8) { buttonRow(buttons, dismissible: dismissible) }
                        .frame(maxWidth: .infinity, alignment: .trailing)
                }
            }
        }
        .padding(16)
        .background(shape.fill(warn ? style.colors.warningBackground : style.colors.dangerBackground))
        .overlay(shape.strokeBorder(warn ? style.colors.warningBorder : style.colors.dangerBorder, lineWidth: 1))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(GhuriChatIdentifiers.problem)
    }

    @ViewBuilder private func buttonRow(_ buttons: [ProblemAction], dismissible: Bool) -> some View {
        if dismissible {
            Button(labels.dismiss) { controller.dismissProblem() }
                .font(style.fonts.bodyEmphasized)
                .foregroundStyle(.tint)
                .frame(minHeight: 44)
                .padding(.horizontal, 8)
        }
        ForEach(Array(buttons.enumerated()), id: \.offset) { _, b in
            button(b)
        }
    }

    @ViewBuilder private func button(_ b: ProblemAction) -> some View {
        switch b {
        case .tryAgain:
            AccentButton(title: labels.tryAgain) { if let onRetry { onRetry() } else { controller.retry() } }
        case .resume:
            AccentButton(title: labels.tryAgain) { controller.resumeAfterPause() }
        case .newConversation:
            AccentButton(title: labels.newConversation, systemImage: "square.and.pencil") { controller.newConversation() }
        case .reload:
            AccentButton(title: labels.reload) { controller.reload() }
        case .continueReply:
            AccentButton(title: labels.continueLabel, enabled: state.canWrite) { controller.send(labels.continueMessage) }
        case .continueSmaller:
            AccentButton(title: labels.continueLabel, enabled: state.canWrite) { controller.send(labels.continueSmallerMessage) }
        case .signIn:
            slots.signedOutAction
        }
    }
}

struct AccentButton: View {
    let title: String
    var systemImage: String?
    var enabled = true
    var fullWidth = false
    let action: () -> Void
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                if let systemImage { Image(systemName: systemImage).accessibilityHidden(true) }
                Text(title)
            }
            .font(style.fonts.bodyEmphasized)
            .padding(.horizontal, 18)
            .frame(maxWidth: fullWidth ? .infinity : nil, minHeight: 44)
        }
        .buttonStyle(FilledButtonStyle(prominent: true))
        .disabled(!enabled)
    }
}

private struct NoticeCard<Content: View>: View {
    @ViewBuilder let content: Content
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: style.cornerRadius, style: .continuous)
        VStack(alignment: .leading, spacing: 12) { content }
            .padding(20)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(shape.fill(style.colors.composer.opacity(0.7)))
    }
}

/// "This conversation is full": continue in a new one (with a hand-over) or start empty.
struct FullCard: View {
    let state: GhuriChatState
    let labels: GhuriLabels
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        let waiting = !state.pendingApprovals.isEmpty
        NoticeCard {
            Label {
                Text(labels.full.title).font(style.fonts.cardTitle).foregroundStyle(style.colors.text)
            } icon: {
                Image(systemName: "archivebox").foregroundStyle(.tint)
            }
            .accessibilityAddTraits(.isHeader)
            Text(waiting ? labels.full.textWaiting : labels.full.text).font(style.fonts.secondary)
                .foregroundStyle(style.colors.muted)
                .fixedSize(horizontal: false, vertical: true)
            AccentButton(title: labels.full.continueLabel, systemImage: "arrow.right", enabled: !waiting, fullWidth: true) {
                controller.continueConversation()
            }
            Button { controller.newConversation() } label: {
                Text(labels.full.startEmpty).font(style.fonts.bodyEmphasized).frame(maxWidth: .infinity, minHeight: 44)
            }
            .buttonStyle(FilledButtonStyle(prominent: false))
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(GhuriChatIdentifiers.full)
    }
}

/// While Ghuri AI writes the hand-over.
struct ContinuingCard: View {
    let labels: GhuriLabels
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        NoticeCard {
            HStack(spacing: 12) {
                ProgressView()
                VStack(alignment: .leading, spacing: 2) {
                    Text(labels.full.workingTitle).font(style.fonts.cardTitle).foregroundStyle(style.colors.text)
                    Text(labels.full.workingText).font(style.fonts.secondary).foregroundStyle(style.colors.muted)
                }
            }
            .accessibilityElement(children: .combine)
        }
    }
}

/// A full conversation that went on elsewhere: read-only, with a link there.
struct ContinuedInCard: View {
    let id: String
    let labels: GhuriLabels
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        NoticeCard {
            Text(labels.full.continuedIn).font(style.fonts.cardTitle).foregroundStyle(style.colors.text)
            Button(labels.full.open) { controller.openConversation(id) }
                .font(style.fonts.bodyEmphasized)
                .foregroundStyle(.tint)
                .frame(minHeight: 44)
        }
    }
}

/// "Continued from “…”", opening the full conversation.
struct ContinuedFromNote: View {
    let from: GhuriContinuedFrom
    let labels: GhuriLabels
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        Button { controller.openConversation(from.id) } label: {
            Label(labels.full.continuedFrom(from.title), systemImage: "arrow.turn.down.right")
                .font(style.fonts.secondary)
                .foregroundStyle(.tint)
                .frame(minHeight: 44, alignment: .leading)
        }
        .buttonStyle(.plain)
    }
}

/// "What I carried over": the hand-over's readable lines, folded.
struct HandoverCard: View {
    let handover: GhuriHandover
    let labels: GhuriLabels
    let carryOn: Bool
    @EnvironmentObject private var controller: GhuriChatController
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        let open = controller.handoverOpen
        NoticeCard {
            Button { controller.handoverOpen.toggle() } label: {
                HStack {
                    Text(labels.full.carriedOver).font(style.fonts.cardTitle).foregroundStyle(style.colors.text)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: open ? "chevron.up" : "chevron.down").foregroundStyle(style.colors.muted)
                }
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityValue(open ? labels.showLess : labels.showMore)
            if open {
                VStack(alignment: .leading, spacing: 4) {
                    ForEach(Array(handover.lines.enumerated()), id: \.offset) { _, line in
                        Text(line.text)
                            .font(line.heading ? style.fonts.secondary.weight(.semibold) : style.fonts.secondary)
                            .foregroundStyle(style.colors.text)
                            .padding(.top, line.heading ? 6 : 0)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
            }
            Text(handover.summary ? labels.full.carriedNote : labels.full.carriedNoteRecord)
                .font(style.fonts.footnote).foregroundStyle(style.colors.muted)
                .fixedSize(horizontal: false, vertical: true)
            if carryOn {
                AccentButton(title: labels.full.carryOn, systemImage: "arrow.right", fullWidth: true) {
                    controller.send(labels.full.carryOnMessage)
                }
            }
        }
    }
}
