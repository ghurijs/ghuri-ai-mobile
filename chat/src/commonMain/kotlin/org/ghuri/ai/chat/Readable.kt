// A confirm card's values as people read them. A product's tool may take a page body as HTML (`pages_update`): the
// card shows its words, not its tags; the exact value stays under "Exactly what will be sent". Values that are not
// HTML are shown as they are. The SwiftUI screens have the same rule (ios/Sources/GhuriAIChatUI/Readable.swift).
package org.ghuri.ai.chat

private val TAG = Regex("</?[A-Za-z][A-Za-z0-9-]*(\\s[^<>]*)?/?>")
private val HIDDEN = Regex("<(script|style)\\b[^>]*>[\\s\\S]*?</\\1\\s*>", RegexOption.IGNORE_CASE)
private val COMMENT = Regex("<!--[\\s\\S]*?-->")
private val BREAK = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
private val ITEM = Regex("<li\\b[^>]*>", RegexOption.IGNORE_CASE)
private val BLOCK = Regex(
    "</?(p|div|h[1-6]|ul|ol|li|tr|table|section|article|header|footer|blockquote|pre|figure|hr)\\b[^>]*>",
    RegexOption.IGNORE_CASE,
)
private val ANY_TAG = Regex("<[^>]*>")
private val ENTITY = Regex("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[a-zA-Z]{2,8});")
private val SPACES = Regex("[ \\t\\u00A0]+")
private val NAMED = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ",
    "ndash" to "–", "mdash" to "—", "hellip" to "…", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”",
    "laquo" to "«", "raquo" to "»", "bull" to "•", "middot" to "·", "times" to "×", "copy" to "©", "reg" to "®",
    "trade" to "™", "deg" to "°",
)

/** Whether [value] has HTML tags in it (`<p>`, `</mark>`, `<br/>`); `a < b` and `<3` do not count. */
public fun looksLikeHtml(value: String): Boolean = TAG.containsMatchIn(value)

/**
 * [value] as people read it: HTML becomes its text (paragraphs and line breaks as new lines, list items as "• ",
 * entities decoded, scripts and styles dropped); anything else is returned unchanged.
 */
public fun readableValue(value: String): String {
    if (!looksLikeHtml(value)) return value
    var s = value.replace(HIDDEN, "").replace(COMMENT, "")
    s = s.replace(BREAK, "\n").replace(ITEM, "\n• ").replace(BLOCK, "\n").replace(ANY_TAG, "")
    s = s.replace(ENTITY) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") || e.startsWith("#X") -> e.substring(2).toIntOrNull(16)?.let(::codePoint)
            e.startsWith("#") -> e.substring(1).toIntOrNull()?.let(::codePoint)
            else -> NAMED[e.lowercase()]
        } ?: m.value
    }
    return s.split('\n').map { it.replace(SPACES, " ").trim() }.filter { it.isNotEmpty() }.joinToString("\n")
}

private fun codePoint(cp: Int): String? = when {
    cp == 0 || cp > 0x10FFFF || cp in 0xD800..0xDFFF -> null
    cp < 0x10000 -> cp.toChar().toString()
    else -> {
        val v = cp - 0x10000
        charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
    }
}
