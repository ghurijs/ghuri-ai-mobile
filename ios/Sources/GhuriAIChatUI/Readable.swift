// A confirm card's values as people read them. A product's tool may take a page body as HTML (`pages_update`): the
// card shows its words, not its tags; the exact value stays under "Exactly what will be sent". Values that are not
// HTML are shown as they are. The same rule as the core's `readableValue` (chat/.../Readable.kt), with the same tests.
import Foundation

public enum GhuriReadable {
    private static func re(_ pattern: String, _ options: NSRegularExpression.Options = []) -> NSRegularExpression {
        // swiftlint:disable:next force_try
        try! NSRegularExpression(pattern: pattern, options: options)
    }

    private static let tag = re("</?[A-Za-z][A-Za-z0-9-]*(\\s[^<>]*)?/?>")
    private static let hidden = re("<(script|style)\\b[^>]*>[\\s\\S]*?</\\1\\s*>", .caseInsensitive)
    private static let comment = re("<!--[\\s\\S]*?-->")
    private static let lineBreak = re("<br\\s*/?>", .caseInsensitive)
    private static let item = re("<li\\b[^>]*>", .caseInsensitive)
    private static let block = re(
        "</?(p|div|h[1-6]|ul|ol|li|tr|table|section|article|header|footer|blockquote|pre|figure|hr)\\b[^>]*>",
        .caseInsensitive
    )
    private static let anyTag = re("<[^>]*>")
    private static let entity = re("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")
    private static let spaces = re("[ \\t\\u00A0]+")
    private static let named: [String: String] = [
        "amp": "&", "lt": "<", "gt": ">", "quot": "\"", "apos": "'", "nbsp": " ",
        "ndash": "–", "mdash": "—", "hellip": "…", "lsquo": "‘", "rsquo": "’", "ldquo": "“", "rdquo": "”",
        "laquo": "«", "raquo": "»", "bull": "•", "middot": "·", "times": "×", "copy": "©", "reg": "®",
        "trade": "™", "deg": "°",
    ]

    private static func replace(_ s: String, _ regex: NSRegularExpression, _ with: String) -> String {
        regex.stringByReplacingMatches(in: s, range: NSRange(s.startIndex..., in: s), withTemplate: with)
    }

    /// Whether `value` has HTML tags in it (`<p>`, `</mark>`, `<br/>`); `a < b` and `<3` do not count.
    public static func looksLikeHTML(_ value: String) -> Bool {
        tag.firstMatch(in: value, range: NSRange(value.startIndex..., in: value)) != nil
    }

    /// `value` as people read it: HTML becomes its text (paragraphs and line breaks as new lines, list items as "• ",
    /// entities decoded, scripts and styles dropped); anything else is returned unchanged.
    public static func text(_ value: String) -> String {
        guard looksLikeHTML(value) else { return value }
        var s = replace(replace(value, hidden, ""), comment, "")
        s = replace(replace(replace(replace(s, lineBreak, "\n"), item, "\n• "), block, "\n"), anyTag, "")
        s = decodeEntities(s)
        return s.components(separatedBy: "\n")
            .map { replace($0, spaces, " ").trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: "\n")
    }

    private static func decodeEntities(_ s: String) -> String {
        let ns = s as NSString
        var out = ""
        var last = 0
        for m in entity.matches(in: s, range: NSRange(location: 0, length: ns.length)) {
            out += ns.substring(with: NSRange(location: last, length: m.range.location - last))
            let e = ns.substring(with: m.range(at: 1))
            var decoded: String?
            if e.hasPrefix("#x") || e.hasPrefix("#X") {
                decoded = UInt32(e.dropFirst(2), radix: 16).flatMap(Unicode.Scalar.init).map { String(Character($0)) }
            } else if e.hasPrefix("#") {
                decoded = UInt32(e.dropFirst()).flatMap(Unicode.Scalar.init).map { String(Character($0)) }
            } else {
                decoded = named[e.lowercased()]
            }
            if decoded == "\u{0}" { decoded = nil }
            out += decoded ?? ns.substring(with: m.range)
            last = m.range.location + m.range.length
        }
        out += ns.substring(from: last)
        return out
    }
}
