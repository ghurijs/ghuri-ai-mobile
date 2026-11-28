// "What I carried over": the readable part of Ghuri AI's hand-over note, as lines to draw. Ported from the widget's
// core/handover.ts; the three strings below are a contract with the server (HANDOVER_LINES in ghuri-ai).
package org.ghuri.ai.chat

/** One line of "What I carried over": a heading ("Adjust stock: 57 done, 1 cancelled") or an item. */
public data class HandoverLine(val text: String, val heading: Boolean)

/** The lines, and whether the model's summary is in them (else the record stands alone). */
public data class HandoverParts(val summary: Boolean, val lines: List<HandoverLine>)

public object Handover {
    internal const val SUMMARY_HEAD: String = "Summary, written by the assistant at the end of that conversation:"
    internal const val NO_SUMMARY: String = "(No summary could be written; the record below is complete.)"
    internal const val RECORD_HEAD: String = "Record, kept by Ghuri AI:"

    private val OPEN = Regex("^\\s*<handover>\\s*\\n?")
    private val CLOSE = Regex("\\n?\\s*</handover>\\s*$")

    /**
     * The readable part of a hand-over ([ChatState.handover]): without its `<handover>` tags and the opening paragraph
     * that tells the assistant how to read it.
     */
    public fun text(handover: String): String {
        val lines = handover.replace(OPEN, "").replace(CLOSE, "").split("\n")
        // The first paragraph is for the assistant ("This conversation continues an earlier one …").
        val start = lines.indexOfFirst { it.isBlank() }
        return (if (start >= 0) lines.drop(start + 1) else lines).joinToString("\n").trim()
    }

    /** "What I carried over" as lines to draw. Text only: never read as markup. */
    public fun lines(handover: String): List<HandoverLine> = parts(handover).lines

    public fun parts(handover: String): HandoverParts {
        var lines = text(handover).split("\n")
        val noSummary = lines.firstOrNull()?.trim() == NO_SUMMARY
        if (noSummary) lines = lines.drop(1).filter { it.trim() != RECORD_HEAD }
        var inRecord = noSummary
        val out = mutableListOf<HandoverLine>()
        for (line in lines) {
            if (line.isBlank()) continue
            if (line.trim() == RECORD_HEAD) inRecord = true
            val heading = line.trim() == RECORD_HEAD || line.trim() == SUMMARY_HEAD || (inRecord && !line.startsWith("- "))
            out.add(HandoverLine(line, heading))
        }
        return HandoverParts(!noSummary, out)
    }
}
