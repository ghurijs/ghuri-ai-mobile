// A reply's blocks, drawn natively. Spans become an AttributedString (bold, italic, strikethrough, code, links); the
// text is never read as markup.
import SwiftUI

struct MarkdownBlocksView: View {
    let blocks: [GhuriMarkdownBlock]
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ForEach(Array(blocks.enumerated()), id: \.offset) { _, block in
                BlockView(block: block)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct BlockView: View {
    let block: GhuriMarkdownBlock
    @Environment(\.ghuriChatStyle) private var style

    var body: some View {
        switch block {
        case let .paragraph(spans):
            Text(Spans.attributed(spans, style: style)).font(style.fonts.body).foregroundStyle(style.colors.text)
                .fixedSize(horizontal: false, vertical: true)
        case let .heading(level, spans):
            Text(Spans.attributed(spans, style: style))
                .font(level <= 1 ? .title3.weight(.semibold) : level == 2 ? .headline : style.fonts.bodyEmphasized)
                .foregroundStyle(style.colors.text)
                .accessibilityAddTraits(.isHeader)
        case let .list(ordered, start, items):
            VStack(alignment: .leading, spacing: 6) {
                ForEach(Array(items.enumerated()), id: \.offset) { i, item in
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text(ordered ? "\(start + i)." : "•").font(style.fonts.body).foregroundStyle(style.colors.text)
                            .accessibilityHidden(!ordered)
                        VStack(alignment: .leading, spacing: 6) {
                            ForEach(Array(item.enumerated()), id: \.offset) { _, b in BlockView(block: b) }
                        }
                    }
                }
            }
            .padding(.leading, 6)
        case let .code(_, text):
            ScrollView(.horizontal, showsIndicators: false) {
                Text(text).font(style.fonts.code).foregroundStyle(style.colors.text).textSelection(.enabled)
                    .padding(12)
            }
            .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(style.colors.composer))
        case let .quote(blocks):
            HStack(alignment: .top, spacing: 10) {
                Rectangle().fill(style.colors.separator).frame(width: 3)
                VStack(alignment: .leading, spacing: 6) {
                    ForEach(Array(blocks.enumerated()), id: \.offset) { _, b in BlockView(block: b) }
                }
            }
            .fixedSize(horizontal: false, vertical: true)
        case let .table(header, rows):
            ScrollView(.horizontal, showsIndicators: false) {
                Grid(alignment: .leading, horizontalSpacing: 16, verticalSpacing: 6) {
                    GridRow {
                        ForEach(Array(header.enumerated()), id: \.offset) { _, cell in
                            Text(Spans.attributed(cell, style: style)).font(style.fonts.bodyEmphasized)
                        }
                    }
                    Divider()
                    ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                        GridRow {
                            ForEach(Array(row.enumerated()), id: \.offset) { _, cell in
                                Text(Spans.attributed(cell, style: style)).font(style.fonts.body)
                            }
                        }
                    }
                }
                .foregroundStyle(style.colors.text)
            }
        case .rule:
            Divider()
        }
    }
}

enum Spans {
    static func attributed(_ spans: [GhuriMarkdownSpan], style: GhuriChatStyle) -> AttributedString {
        var out = AttributedString()
        append(spans, to: &out, bold: false, italic: false, strike: false, link: nil, style: style)
        return out
    }

    /// The spans' plain text (for accessibility and tests).
    static func plain(_ spans: [GhuriMarkdownSpan]) -> String {
        spans.map { span in
            switch span {
            case let .text(t), let .code(t): return t
            case let .bold(s), let .italic(s), let .strike(s), let .link(_, s): return plain(s)
            case .lineBreak: return "\n"
            }
        }.joined()
    }

    private static func append(
        _ spans: [GhuriMarkdownSpan], to out: inout AttributedString, bold: Bool, italic: Bool, strike: Bool,
        link: URL?, style: GhuriChatStyle
    ) {
        for span in spans {
            switch span {
            case let .text(t):
                out += run(t, bold: bold, italic: italic, strike: strike, link: link, code: false)
            case let .code(t):
                out += run(t, bold: bold, italic: italic, strike: strike, link: link, code: true)
            case let .bold(s):
                append(s, to: &out, bold: true, italic: italic, strike: strike, link: link, style: style)
            case let .italic(s):
                append(s, to: &out, bold: bold, italic: true, strike: strike, link: link, style: style)
            case let .strike(s):
                append(s, to: &out, bold: bold, italic: italic, strike: true, link: link, style: style)
            case let .link(href, s):
                // The core keeps only http(s) and mailto; checked again here.
                let url = URL(string: href).flatMap { ["http", "https", "mailto"].contains($0.scheme?.lowercased() ?? "") ? $0 : nil }
                append(s, to: &out, bold: bold, italic: italic, strike: strike, link: url ?? link, style: style)
            case .lineBreak:
                out += AttributedString("\n")
            }
        }
    }

    private static func run(_ text: String, bold: Bool, italic: Bool, strike: Bool, link: URL?, code: Bool) -> AttributedString {
        var a = AttributedString(text)
        var intent: InlinePresentationIntent = []
        if bold { intent.insert(.stronglyEmphasized) }
        if italic { intent.insert(.emphasized) }
        if strike { intent.insert(.strikethrough) }
        if code { intent.insert(.code) }
        if !intent.isEmpty { a.inlinePresentationIntent = intent }
        if let link {
            a.link = link
            a.underlineStyle = .single
        }
        return a
    }
}
