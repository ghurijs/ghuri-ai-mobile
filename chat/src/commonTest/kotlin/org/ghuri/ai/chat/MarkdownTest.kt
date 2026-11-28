package org.ghuri.ai.chat

import org.ghuri.ai.chat.MarkdownBlock.Code
import org.ghuri.ai.chat.MarkdownBlock.Heading
import org.ghuri.ai.chat.MarkdownBlock.ListBlock
import org.ghuri.ai.chat.MarkdownBlock.Paragraph
import org.ghuri.ai.chat.MarkdownBlock.Quote
import org.ghuri.ai.chat.MarkdownBlock.Rule
import org.ghuri.ai.chat.MarkdownBlock.Table
import org.ghuri.ai.chat.MarkdownSpan.Bold
import org.ghuri.ai.chat.MarkdownSpan.Italic
import org.ghuri.ai.chat.MarkdownSpan.LineBreak
import org.ghuri.ai.chat.MarkdownSpan.Link
import org.ghuri.ai.chat.MarkdownSpan.Strike
import org.ghuri.ai.chat.MarkdownSpan.Text
import kotlin.test.Test
import kotlin.test.assertEquals

class MarkdownTest {
    private fun p(vararg s: MarkdownSpan) = Paragraph(s.toList())
    private fun t(s: String) = Text(s)

    @Test
    fun paragraphsWithBoldItalicCodeAndLineBreaks() {
        assertEquals(
            listOf(
                p(t("আপনার স্টোরে "), Bold(listOf(t("২টি"))), t(" লাল "), Italic(listOf(t("শাড়ি"))), t(" আছে।"), LineBreak, MarkdownSpan.Code("v_19284")),
                p(t("Second "), Strike(listOf(t("old"))), t(" new.")),
            ),
            Markdown.parse("আপনার স্টোরে **২টি** লাল *শাড়ি* আছে।\n`v_19284`\n\nSecond ~~old~~ new."),
        )
    }

    @Test
    fun noHtmlEverOnlySafeLinksAndImagesAsAltText() {
        assertEquals(
            listOf(p(t("<script>alert(1)</script> "), Link("https://example.com/a", listOf(t("shop"))), t(" bad x"))),
            Markdown.parse("<script>alert(1)</script> [shop](https://example.com/a) bad [x](javascript:alert(1))"),
        )
        assertEquals(listOf(p(t("a logo here"))), Markdown.parse("a ![logo](https://tracker.example.com/x.png) here"))
        assertEquals(listOf(p(Link("https://example.com", listOf(t("https://example.com"))), t("."))), Markdown.parse("https://example.com."))
        assertEquals(listOf(p(t("a & b < c"))), Markdown.parse("a &amp; b &lt; c"))
        assertEquals(listOf(p(t("snake_case_name and 2 * 3 * 4"))), Markdown.parse("snake_case_name and 2 * 3 * 4"))
        assertEquals(listOf(p(t("**not bold**"))), Markdown.parse("\\*\\*not bold\\*\\*"))
    }

    @Test
    fun listsHeadingsCodeQuotesRulesAndTables() {
        val md = """
            ## Orders today

            1. Katan Red Saree — **2**
            2. Jamdani
               still Jamdani

            - one
            - two

            ```json
            {"stock": 20}
            ```

            > Note: *checked*

            ---

            | Product | Stock |
            |---|--:|
            | Katan | 20 |
        """.trimIndent()
        assertEquals(
            listOf(
                Heading(2, listOf(t("Orders today"))),
                ListBlock(
                    ordered = true,
                    start = 1,
                    items = listOf(
                        listOf(p(t("Katan Red Saree — "), Bold(listOf(t("2"))))),
                        listOf(p(t("Jamdani"), LineBreak, t("still Jamdani"))),
                    ),
                ),
                ListBlock(ordered = false, start = 1, items = listOf(listOf(p(t("one"))), listOf(p(t("two"))))),
                Code("json", "{\"stock\": 20}"),
                Quote(listOf(p(t("Note: "), Italic(listOf(t("checked")))))),
                Rule,
                Table(
                    header = listOf(listOf(t("Product")), listOf(t("Stock"))),
                    rows = listOf(listOf(listOf(t("Katan")), listOf(t("20")))),
                ),
            ),
            Markdown.parse(md),
        )
    }

    @Test
    fun anOrderedListKeepsItsStartAndAnUnfinishedFenceRunsToTheEnd() {
        assertEquals(listOf(ListBlock(true, 3, listOf(listOf(p(t("three"))), listOf(p(t("four")))))), Markdown.parse("3. three\n4. four"))
        assertEquals(listOf(Code(null, "let a = 1\nlet b")), Markdown.parse("```\nlet a = 1\nlet b"))
        assertEquals(emptyList(), Markdown.parse(""))
    }

    @Test
    fun aTextPartCarriesItsBlocks() {
        assertEquals(listOf(p(Bold(listOf(t("Done"))))), TextPart("t1", "**Done**").blocks)
    }
}
