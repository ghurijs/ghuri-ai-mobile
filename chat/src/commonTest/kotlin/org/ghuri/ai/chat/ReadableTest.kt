// The confirm card's readable values. The same cases are in ios/Tests/GhuriAIChatUITests/LogicTests.swift.
package org.ghuri.ai.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReadableTest {
    @Test
    fun aPageBodyShowsItsWords() {
        val body = "<h2>Contact</h2><p>Questions? Message us on <b>WhatsApp</b>,<br/>and call " +
            "<mark data-check>your phone number</mark>.</p><ul><li>Sat&ndash;Thu</li><li>10&nbsp;am &amp; later</li></ul>"
        assertEquals("Contact\nQuestions? Message us on WhatsApp,\nand call your phone number.\n• Sat–Thu\n• 10 am & later", readableValue(body))
    }

    @Test
    fun scriptsStylesCommentsAndEntitiesAreHandled() {
        assertEquals(
            "Hi “there” 😀 <ok> &unknown;",
            readableValue("<style>p{color:red}</style><p>Hi &#8220;there&#x201D; &#128512; &lt;ok&gt; &unknown;</p><!-- note --><script>alert(1)</script>"),
        )
    }

    @Test
    fun valuesThatAreNotHtmlStayAsTheyAre() {
        for (v in listOf("Bosch BP-220", "a < b and c > d", "I <3 it", "  two  spaces  ", "line\n\nbreaks")) {
            assertFalse(looksLikeHtml(v), v)
            assertEquals(v, readableValue(v))
        }
        assertTrue(looksLikeHtml("x <mark data-check>y</mark>"))
    }
}
