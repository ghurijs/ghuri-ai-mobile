// The model's replies as safe Markdown, as blocks and spans for native screens to draw. The widget (ui/markdown.ts)
// lexes with marked (GFM, `breaks: true`) and draws a fixed subset; this parser covers the same subset. Nothing is
// ever HTML: raw HTML stays text, images become their alt text (never loaded), and only http(s) and mailto links
// are links.
package org.ghuri.ai.chat

/** A block of a reply. */
public sealed interface MarkdownBlock {
    public data class Paragraph(val spans: List<MarkdownSpan>) : MarkdownBlock

    /** Drawn as a bold paragraph, as on the web (level kept for screens that want it). */
    public data class Heading(val level: Int, val spans: List<MarkdownSpan>) : MarkdownBlock

    /** Each item is its own blocks (a tight item is one paragraph). [start] is the first number of an ordered list. */
    public data class ListBlock(val ordered: Boolean, val start: Int, val items: List<List<MarkdownBlock>>) : MarkdownBlock

    public data class Code(val language: String?, val text: String) : MarkdownBlock

    public data class Quote(val blocks: List<MarkdownBlock>) : MarkdownBlock

    public data class Table(val header: List<List<MarkdownSpan>>, val rows: List<List<List<MarkdownSpan>>>) : MarkdownBlock

    public data object Rule : MarkdownBlock
}

/** A run of text inside a block. */
public sealed interface MarkdownSpan {
    public data class Text(val text: String) : MarkdownSpan
    public data class Bold(val spans: List<MarkdownSpan>) : MarkdownSpan
    public data class Italic(val spans: List<MarkdownSpan>) : MarkdownSpan
    public data class Strike(val spans: List<MarkdownSpan>) : MarkdownSpan
    public data class Code(val text: String) : MarkdownSpan

    /** Only http(s) and mailto links; any other link is its text. */
    public data class Link(val href: String, val spans: List<MarkdownSpan>) : MarkdownSpan
    public data object LineBreak : MarkdownSpan
}

public object Markdown {
    private val SAFE_LINK = Regex("^(https?:|mailto:)", RegexOption.IGNORE_CASE)
    private val FENCE = Regex("^ {0,3}(`{3,}|~{3,})\\s*([^`\\s]*)?.*$")
    private val HEADING = Regex("^ {0,3}(#{1,6})(?:[ \\t]+(.*?))?(?:[ \\t]+#+)?[ \\t]*$")
    private val RULE = Regex("^ {0,3}([-*_])(?:[ \\t]*\\1){2,}[ \\t]*$")
    private val QUOTE = Regex("^ {0,3}> ?(.*)$")
    private val BULLET = Regex("^( {0,3})([-*+])([ \\t]+)(.*)$")
    private val ORDERED = Regex("^( {0,3})(\\d{1,9})([.)])([ \\t]+)(.*)$")
    private val TABLE_DELIMITER = Regex("^ {0,3}\\|?[ \\t]*:?-+:?[ \\t]*(\\|[ \\t]*:?-+:?[ \\t]*)*\\|?[ \\t]*$")
    private val INDENTED = Regex("^( {4}|\\t)(.*)$")

    /** Whether a link target may be opened. */
    public fun safeHref(href: String): String? = href.trim().takeIf { SAFE_LINK.containsMatchIn(it) }

    /** A reply as blocks. */
    public fun parse(text: String): List<MarkdownBlock> = blocks(text.replace(Regex("\r\n?"), "\n").split("\n"))

    private fun isBlank(line: String) = line.isBlank()

    private fun closesFence(line: String, fence: String): Boolean {
        val t = line.trim()
        return t.length >= fence.length && t.all { it == fence[0] }
    }

    private fun startsBlock(line: String): Boolean =
        FENCE.matches(line) || HEADING.matches(line) || RULE.matches(line) || QUOTE.matches(line) ||
            BULLET.matches(line) || ORDERED.find(line)?.groupValues?.get(2) == "1"

    private fun blocks(lines: List<String>): List<MarkdownBlock> {
        val out = mutableListOf<MarkdownBlock>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (isBlank(line)) {
                i++
                continue
            }
            val fenceMatch = FENCE.matchEntire(line)
            if (fenceMatch != null) {
                val fence = fenceMatch.groupValues[1]
                val lang = fenceMatch.groupValues[2].takeIf { it.isNotEmpty() }
                val body = mutableListOf<String>()
                i++
                while (i < lines.size && !closesFence(lines[i], fence)) {
                    body.add(lines[i])
                    i++
                }
                i++ // the closing fence (or the end)
                out.add(MarkdownBlock.Code(lang, body.joinToString("\n")))
                continue
            }
            val headingMatch = HEADING.matchEntire(line)
            if (headingMatch != null) {
                out.add(MarkdownBlock.Heading(headingMatch.groupValues[1].length, inline(headingMatch.groupValues[2])))
                i++
                continue
            }
            if (RULE.matches(line)) {
                out.add(MarkdownBlock.Rule)
                i++
                continue
            }
            if (QUOTE.matches(line)) {
                val inner = mutableListOf<String>()
                while (i < lines.size && !isBlank(lines[i])) {
                    val q = QUOTE.matchEntire(lines[i])
                    inner.add(q?.groupValues?.get(1) ?: lines[i])
                    i++
                }
                out.add(MarkdownBlock.Quote(blocks(inner)))
                continue
            }
            if (BULLET.matches(line) || ORDERED.matches(line)) {
                i = list(lines, i, out)
                continue
            }
            if (i + 1 < lines.size && line.contains('|') && TABLE_DELIMITER.matches(lines[i + 1])) {
                val header = cells(line)
                val rows = mutableListOf<List<List<MarkdownSpan>>>()
                i += 2
                while (i < lines.size && !isBlank(lines[i]) && lines[i].contains('|')) {
                    val row = cells(lines[i])
                    rows.add(List(header.size) { k -> row.getOrElse(k) { emptyList() } })
                    i++
                }
                out.add(MarkdownBlock.Table(header, rows))
                continue
            }
            if (INDENTED.matches(line)) {
                val body = mutableListOf<String>()
                while (i < lines.size && (INDENTED.matches(lines[i]) || isBlank(lines[i]))) {
                    body.add(INDENTED.matchEntire(lines[i])?.groupValues?.get(2) ?: "")
                    i++
                }
                out.add(MarkdownBlock.Code(null, body.joinToString("\n").trimEnd('\n')))
                continue
            }
            // A paragraph: until a blank line or the start of another block.
            val para = mutableListOf(line.trim())
            i++
            while (i < lines.size && !isBlank(lines[i]) && !startsBlock(lines[i]) &&
                !(i + 1 < lines.size && lines[i].contains('|') && TABLE_DELIMITER.matches(lines[i + 1]))
            ) {
                para.add(lines[i].trim())
                i++
            }
            out.add(MarkdownBlock.Paragraph(inline(para.joinToString("\n"))))
        }
        return out
    }

    /** One list from line [start]; returns the line after it. */
    private fun list(lines: List<String>, start: Int, out: MutableList<MarkdownBlock>): Int {
        val first = lines[start]
        val ordered = !BULLET.matches(first)
        val startNumber = if (ordered) ORDERED.matchEntire(first)!!.groupValues[2].toInt() else 1
        val marker = if (ordered) ORDERED.matchEntire(first)!!.groupValues[3] else BULLET.matchEntire(first)!!.groupValues[2]
        val items = mutableListOf<List<MarkdownBlock>>()
        var i = start
        while (i < lines.size) {
            val m = if (ordered) ORDERED.matchEntire(lines[i]) else BULLET.matchEntire(lines[i])
            if (m == null) break
            val sameMarker = if (ordered) m.groupValues[3] == marker else m.groupValues[2] == marker
            if (!sameMarker) break
            val indent = m.groupValues[1].length +
                (if (ordered) m.groupValues[2].length + 1 + m.groupValues[4].length else 1 + m.groupValues[3].length)
            val body = mutableListOf(m.groupValues.last())
            i++
            // The item's own lines: indented ones, lazy continuation lines, and blank lines followed by indented ones.
            while (i < lines.size) {
                val l = lines[i]
                if (isBlank(l)) {
                    val next = lines.getOrNull(i + 1)
                    if (next != null && leading(next) >= indent) {
                        body.add("")
                        i++
                        continue
                    }
                    break
                }
                if (leading(l) >= indent) {
                    body.add(l.drop(minOf(indent, leading(l))))
                    i++
                    continue
                }
                if (BULLET.matches(l) || ORDERED.matches(l) || startsBlock(l)) break
                body.add(l.trim()) // lazy continuation of the item's paragraph
                i++
            }
            items.add(blocks(body))
            // A blank line between two items of the same list keeps the list going.
            if (i < lines.size && isBlank(lines[i])) {
                val next = lines.getOrNull(i + 1)
                val again = next?.let { if (ordered) ORDERED.matchEntire(it) else BULLET.matchEntire(it) }
                if (again != null && (if (ordered) again.groupValues[3] == marker else again.groupValues[2] == marker)) i++
            }
        }
        out.add(MarkdownBlock.ListBlock(ordered, startNumber, items))
        return i
    }

    private fun leading(line: String): Int = line.takeWhile { it == ' ' }.length + line.takeWhile { it == '\t' }.length * 4

    private fun cells(row: String): List<List<MarkdownSpan>> {
        var t = row.trim()
        if (t.startsWith("|")) t = t.drop(1)
        if (t.endsWith("|") && !t.endsWith("\\|")) t = t.dropLast(1)
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var k = 0
        while (k < t.length) {
            val c = t[k]
            if (c == '\\' && k + 1 < t.length && t[k + 1] == '|') {
                cur.append('|')
                k += 2
                continue
            }
            if (c == '|') {
                out.add(cur.toString())
                cur.clear()
            } else {
                cur.append(c)
            }
            k++
        }
        out.add(cur.toString())
        return out.map { inline(it.trim()) }
    }

    // --- spans ---------------------------------------------------------------------------------------------------

    private const val PUNCTUATION = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"
    private val AUTOLINK = Regex("^<((?:https?://|mailto:)[^\\s<>]+)>")
    private val BARE_URL = Regex("^https?://[^\\s<]*[^\\s<?!.,:*_~)\"']")

    /** The spans of a block's text. A newline is a line break (`breaks: true`). */
    public fun inline(text: String): List<MarkdownSpan> {
        val out = mutableListOf<MarkdownSpan>()
        val buf = StringBuilder()
        fun flush() {
            if (buf.isNotEmpty()) {
                val s = decode(buf.toString())
                val last = out.lastOrNull()
                if (last is MarkdownSpan.Text) out[out.size - 1] = MarkdownSpan.Text(last.text + s) else out.add(MarkdownSpan.Text(s))
                buf.clear()
            }
        }
        fun add(span: MarkdownSpan) {
            flush()
            out.add(span)
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\\' && i + 1 < text.length && text[i + 1] in PUNCTUATION -> {
                    buf.append(text[i + 1])
                    i += 2
                }
                c == '\\' && i + 1 < text.length && text[i + 1] == '\n' -> {
                    add(MarkdownSpan.LineBreak)
                    i += 2
                }
                c == '\n' -> {
                    // Trailing spaces before a break are not shown.
                    while (buf.isNotEmpty() && buf.last() == ' ') buf.setLength(buf.length - 1)
                    add(MarkdownSpan.LineBreak)
                    i++
                }
                c == '`' -> {
                    val run = text.drop(i).takeWhile { it == '`' }.length
                    val close = findRun(text, i + run, '`', run)
                    if (close == -1) {
                        buf.append(text, i, i + run)
                        i += run
                    } else {
                        var code = text.substring(i + run, close).replace('\n', ' ')
                        if (code.length >= 2 && code.startsWith(" ") && code.endsWith(" ") && code.isNotBlank()) {
                            code = code.substring(1, code.length - 1)
                        }
                        add(MarkdownSpan.Code(code))
                        i = close + run
                    }
                }
                c == '!' && i + 1 < text.length && text[i + 1] == '[' -> {
                    val link = linkAt(text, i + 1)
                    if (link == null) {
                        buf.append(c)
                        i++
                    } else {
                        // Images from the model are not loaded (they could track the user); the alt text is shown.
                        buf.append(link.first)
                        i = link.third
                    }
                }
                c == '[' -> {
                    val link = linkAt(text, i)
                    if (link == null) {
                        buf.append(c)
                        i++
                    } else {
                        val (label, href, end) = link
                        val safe = safeHref(href)
                        val spans = inline(label)
                        if (safe != null) add(MarkdownSpan.Link(safe, spans)) else spans.forEach { s -> if (s is MarkdownSpan.Text) buf.append(s.text) else add(s) }
                        i = end
                    }
                }
                c == '<' && AUTOLINK.containsMatchIn(text.substring(i)) -> {
                    val m = AUTOLINK.find(text.substring(i))!!
                    val href = m.groupValues[1]
                    add(MarkdownSpan.Link(href, listOf(MarkdownSpan.Text(href))))
                    i += m.value.length
                }
                (c == 'h' || c == 'H') && (i == 0 || !text[i - 1].isLetterOrDigit()) &&
                    BARE_URL.containsMatchIn(text.substring(i)) -> {
                    val m = BARE_URL.find(text.substring(i))!!
                    add(MarkdownSpan.Link(m.value, listOf(MarkdownSpan.Text(m.value))))
                    i += m.value.length
                }
                c == '*' || c == '_' || c == '~' -> {
                    val run = text.drop(i).takeWhile { it == c }.length
                    val emphasis = emphasisAt(text, i, c, run)
                    if (emphasis == null) {
                        buf.append(text, i, i + run)
                        i += run
                    } else {
                        add(emphasis.first)
                        i = emphasis.second
                    }
                }
                else -> {
                    buf.append(c)
                    i++
                }
            }
        }
        flush()
        return out
    }

    /** The next run of exactly [n] [ch] at or after [from], or -1. */
    private fun findRun(text: String, from: Int, ch: Char, n: Int): Int {
        var k = from
        while (k < text.length) {
            if (text[k] == ch) {
                val run = text.drop(k).takeWhile { it == ch }.length
                if (run == n) return k
                k += run
            } else {
                k++
            }
        }
        return -1
    }

    /** `[label](href "title")` at [open]: the label, the target and the index after it. */
    private fun linkAt(text: String, open: Int): Triple<String, String, Int>? {
        var depth = 0
        var k = open
        while (k < text.length) {
            when (text[k]) {
                '\\' -> k++
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) break
                }
            }
            k++
        }
        if (k >= text.length || k + 1 >= text.length || text[k + 1] != '(') return null
        val label = text.substring(open + 1, k)
        var j = k + 2
        var parens = 1
        val target = StringBuilder()
        while (j < text.length) {
            val ch = text[j]
            if (ch == '(') parens++
            if (ch == ')') {
                parens--
                if (parens == 0) break
            }
            target.append(ch)
            j++
        }
        if (j >= text.length) return null
        var href = target.toString().trim()
        // An optional title after the target: `(https://x "title")`.
        Regex("^(\\S+)\\s+[\"'(].*$").matchEntire(href)?.let { href = it.groupValues[1] }
        if (href.startsWith("<") && href.endsWith(">")) href = href.substring(1, href.length - 1)
        return Triple(label, href, j + 1)
    }

    /** Bold, italic or strikethrough starting at [i], and the index after it. */
    private fun emphasisAt(text: String, i: Int, c: Char, run: Int): Pair<MarkdownSpan, Int>? {
        val after = text.getOrNull(i + run)
        if (after == null || after.isWhitespace()) return null
        // `_` inside a word (snake_case) is not emphasis.
        if (c == '_' && i > 0 && text[i - 1].isLetterOrDigit()) return null
        val n = when {
            c == '~' -> if (run <= 2) run else return null
            run >= 3 -> 3
            else -> run
        }
        var k = i + n
        while (k < text.length) {
            if (text[k] == '\\') {
                k += 2
                continue
            }
            if (text[k] == '`') {
                val r = text.drop(k).takeWhile { it == '`' }.length
                val close = findRun(text, k + r, '`', r)
                k = if (close == -1) k + r else close + r
                continue
            }
            if (text[k] == c) {
                val r = text.drop(k).takeWhile { it == c }.length
                val before = text[k - 1]
                val next = text.getOrNull(k + r)
                val closes = !before.isWhitespace() && r >= n &&
                    !(c == '_' && next != null && next.isLetterOrDigit())
                if (closes && k > i + n) {
                    val inner = inline(text.substring(i + n, k))
                    val span: MarkdownSpan = when {
                        c == '~' -> MarkdownSpan.Strike(inner)
                        n == 3 -> MarkdownSpan.Bold(listOf(MarkdownSpan.Italic(inner)))
                        n == 2 -> MarkdownSpan.Bold(inner)
                        else -> MarkdownSpan.Italic(inner)
                    }
                    return span to k + n
                }
                k += r
                continue
            }
            k++
        }
        return null
    }

    /** marked keeps `&amp;` and friends in text; the widget shows them as the characters. */
    private fun decode(text: String): String = text
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&amp;", "&")
}
