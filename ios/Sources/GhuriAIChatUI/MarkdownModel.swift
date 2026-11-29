// A reply's markdown, as the core parsed it (org.ghuri.ai.chat.Markdown): blocks and spans to draw. The screens never
// parse markdown and never render HTML; only http(s) and mailto links reach here (the core checked them).

/// A block of a reply.
public indirect enum GhuriMarkdownBlock: Sendable, Equatable {
    case paragraph([GhuriMarkdownSpan])
    case heading(level: Int, spans: [GhuriMarkdownSpan])
    /// Each item is its own blocks.
    case list(ordered: Bool, start: Int, items: [[GhuriMarkdownBlock]])
    case code(language: String?, text: String)
    case quote([GhuriMarkdownBlock])
    case table(header: [[GhuriMarkdownSpan]], rows: [[[GhuriMarkdownSpan]]])
    case rule
}

/// A run of text inside a block.
public indirect enum GhuriMarkdownSpan: Sendable, Equatable {
    case text(String)
    case bold([GhuriMarkdownSpan])
    case italic([GhuriMarkdownSpan])
    case strike([GhuriMarkdownSpan])
    case code(String)
    /// `href` is http(s) or mailto (the core dropped anything else).
    case link(href: String, spans: [GhuriMarkdownSpan])
    case lineBreak
}
