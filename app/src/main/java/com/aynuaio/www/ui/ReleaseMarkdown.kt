package com.aynuaio.www.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aynuaio.www.ui.theme.AppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.*
import org.commonmark.node.*
import org.commonmark.node.Text as MarkdownText
import org.commonmark.parser.Parser

internal object ReleaseMarkup {
    private val parser by lazy {
        Parser.builder().extensions(listOf(TablesExtension.create(), StrikethroughExtension.create())).build()
    }

    fun parse(source: String): Node = parser.parse(source.take(131_072))

    fun inline(node: Node, primary: Color, linkColor: Color): AnnotatedString = buildAnnotatedString {
        fun visit(n: Node, depth: Int) {
            if (depth > 32) return
            fun children() = n.children().forEach { visit(it, depth + 1) }
            when (n) {
                is MarkdownText -> append(n.literal)
                is SoftLineBreak, is HardLineBreak -> append("\n")
                is Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace,
                    color = primary, background = primary.copy(alpha = 0.08f))) { append(n.literal) }
                is StrongEmphasis -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = primary)) { children() }
                is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { children() }
                is Strikethrough -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { children() }
                is Link -> {
                    val url = n.destination.toHttpUrlOrNull()
                    if (url != null && url.username.isEmpty() && url.password.isEmpty()) {
                        val style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
                        withLink(LinkAnnotation.Url(url.toString(), TextLinkStyles(style = style))) { children() }
                    } else children()
                }
                is HtmlInline -> if (n.literal.lowercase() in setOf("<br>", "<br/>", "<br />")) append("\n")
                else -> children() // 图片仅显示替代文字，不加载外部资源。
            }
        }
        visit(node, 0)
    }
}

private fun Node.children(): Sequence<Node> = generateSequence(firstChild) { it.next }

@Composable
internal fun ReleaseMarkdown(source: String) {
    val document by produceState<Node?>(null, source) {
        value = null
        value = withContext(Dispatchers.Default) { ReleaseMarkup.parse(source) }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        document?.children()?.forEach { ReleaseBlock(it) }
    }
}

@Composable
private fun ReleaseText(node: Node, modifier: Modifier = Modifier, bold: Boolean = false) {
    val primary = AppColors.TextPrimary
    val link = if (AppColors.isDark) Color(0xFF91C4FF) else Color(0xFF1957AA)
    val heading = node as? Heading
    val size = when (heading?.level) {
        1 -> 18
        2 -> 16
        null -> 13
        else -> 14
    }
    Text(
        remember(node, primary, link) { ReleaseMarkup.inline(node, primary, link) },
        modifier = modifier, fontSize = size.sp, lineHeight = (size + 7).sp,
        fontWeight = if (heading != null || bold) FontWeight.SemiBold else FontWeight.Normal,
        color = if (heading != null || bold) primary else AppColors.TextSecondary
    )
}

@Composable
private fun ReleaseBlock(node: Node, depth: Int = 0) {
    if (depth > 12) return
    when (node) {
        is Heading -> ReleaseText(node, Modifier.padding(top = 4.dp))
        is org.commonmark.node.Paragraph -> ReleaseText(node)
        is ThematicBreak -> HorizontalDivider(color = AppColors.Border)
        is BlockQuote -> Column(
            Modifier.fillMaxWidth().background(AppColors.Accent.copy(alpha = 0.10f), RoundedCornerShape(8.dp))
                .padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)
        ) { node.children().forEach { ReleaseBlock(it, depth + 1) } }
        is ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            node.children().forEachIndexed { index, item ->
                Row(Modifier.fillMaxWidth()) {
                    val marker = if (node is OrderedList) "${(node.markerStartNumber ?: 1) + index}." else "•"
                    Text(marker, Modifier.padding(end = 7.dp), color = AppColors.TextPrimary,
                        fontSize = 13.sp, lineHeight = 20.sp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        item.children().forEach { ReleaseBlock(it, depth + 1) }
                    }
                }
            }
        }
        is FencedCodeBlock, is IndentedCodeBlock -> {
            val code = if (node is FencedCodeBlock) node.literal else (node as IndentedCodeBlock).literal
            Text(code.trimEnd('\n'), Modifier.fillMaxWidth()
                .background(AppColors.TextPrimary.copy(alpha = 0.06f), RoundedCornerShape(8.dp))
                .horizontalScroll(rememberScrollState()).padding(10.dp), fontFamily = FontFamily.Monospace,
                fontSize = 12.sp, lineHeight = 18.sp, color = AppColors.TextPrimary)
        }
        is TableBlock -> Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            node.children().forEach { section ->
                section.children().forEach { row ->
                    val header = section is TableHead
                    Row(Modifier.background(if (header) AppColors.TextPrimary.copy(alpha = 0.07f) else Color.Transparent)) {
                        row.children().forEach { cell ->
                            ReleaseText(cell, Modifier.width(128.dp).padding(6.dp), bold = header)
                        }
                    }
                }
            }
        }
    }
}
