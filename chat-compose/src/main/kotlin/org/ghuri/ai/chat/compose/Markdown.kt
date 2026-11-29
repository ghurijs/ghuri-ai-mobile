// A reply's blocks and spans (parsed by the core, never HTML) as Compose text. Only http(s) and mailto links open.
package org.ghuri.ai.chat.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import org.ghuri.ai.chat.Markdown
import org.ghuri.ai.chat.MarkdownBlock
import org.ghuri.ai.chat.MarkdownSpan

/** Draws a reply's [blocks]. */
@Composable
public fun MarkdownBlocks(blocks: List<MarkdownBlock>, modifier: Modifier = Modifier, color: Color = GhuriChatTheme.colors.onBackground) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (block in blocks) MarkdownBlockView(block, color)
    }
}

@Composable
private fun MarkdownBlockView(block: MarkdownBlock, color: Color) {
    val colors = GhuriChatTheme.colors
    val body = MaterialTheme.typography.bodyLarge.copy(color = color)
    when (block) {
        is MarkdownBlock.Paragraph -> Text(spans(block.spans, colors.accent, colors.composer), style = body)
        is MarkdownBlock.Heading -> Text(spans(block.spans, colors.accent, colors.composer), style = body.copy(fontWeight = FontWeight.SemiBold))
        is MarkdownBlock.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            block.items.forEachIndexed { i, item ->
                Row {
                    val marker = if (block.ordered) "${block.start + i}." else "•"
                    Text(marker, style = body, modifier = Modifier.widthIn(min = 20.dp).padding(end = 6.dp))
                    MarkdownBlocks(item, Modifier.weight(1f), color)
                }
            }
        }
        is MarkdownBlock.Code -> Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.composer)
                .horizontalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
            Text(block.text, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, color = color))
        }
        is MarkdownBlock.Quote -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(colors.outline))
            MarkdownBlocks(block.blocks, Modifier.padding(start = 12.dp).weight(1f), colors.muted)
        }
        is MarkdownBlock.Table -> Column(Modifier.horizontalScroll(rememberScrollState())) {
            TableRow(block.header, body.copy(fontWeight = FontWeight.SemiBold))
            HorizontalDivider(color = colors.outline)
            for (row in block.rows) {
                TableRow(row, body)
                HorizontalDivider(color = colors.outline.copy(alpha = 0.5f))
            }
        }
        MarkdownBlock.Rule -> HorizontalDivider(color = colors.outline)
    }
}

@Composable
private fun TableRow(cells: List<List<MarkdownSpan>>, style: TextStyle) {
    val colors = GhuriChatTheme.colors
    Row {
        for (cell in cells) {
            Text(
                spans(cell, colors.accent, colors.composer),
                style = style,
                modifier = Modifier.widthIn(min = 72.dp, max = 220.dp).padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}

/** Spans as styled text. Links are only those the core kept (http, https, mailto), checked again here. */
internal fun spans(list: List<MarkdownSpan>, link: Color, codeBackground: Color): AnnotatedString = buildAnnotatedString {
    fun add(items: List<MarkdownSpan>) {
        for (s in items) when (s) {
            is MarkdownSpan.Text -> append(s.text)
            is MarkdownSpan.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { add(s.spans) }
            is MarkdownSpan.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { add(s.spans) }
            is MarkdownSpan.Strike -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { add(s.spans) }
            is MarkdownSpan.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)) { append(s.text) }
            is MarkdownSpan.Link -> {
                val href = Markdown.safeHref(s.href)
                if (href == null) {
                    add(s.spans)
                } else {
                    withLink(LinkAnnotation.Url(href, TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline)))) {
                        add(s.spans)
                    }
                }
            }
            MarkdownSpan.LineBreak -> append("\n")
        }
    }
    add(list)
}
