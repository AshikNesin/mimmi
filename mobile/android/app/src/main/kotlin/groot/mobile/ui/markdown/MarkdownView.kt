package groot.mobile.ui.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import groot.kit.theme.S
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.brand.Dims
import groot.mobile.ui.brand.Type
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text as MdText
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

/** CommonMark plus strikethrough and checklists, raw HTML shown as text (DESIGN.md §8.1). */
object MarkdownParser {
    val parser: Parser = Parser.builder()
        .extensions(listOf(StrikethroughExtension.create(), TaskListItemsExtension.create()))
        .build()

    fun parse(text: String): Node = parser.parse(text)
}

private fun Node.children(): List<Node> {
    val out = mutableListOf<Node>()
    var c = firstChild
    while (c != null) {
        out += c
        c = c.next
    }
    return out
}

private fun ListItem.taskMarker(): TaskListItemMarker? =
    (firstChild as? TaskListItemMarker) ?: ((firstChild as? Paragraph)?.firstChild as? TaskListItemMarker)

/** A blob id when a paragraph is nothing but one attachment reference. */
private fun Paragraph.soleAttachment(): String? {
    val kids = children().filterNot { it is SoftLineBreak || (it is MdText && it.literal.isBlank()) }
    val img = kids.singleOrNull() as? Image ?: return null
    return img.destination.removePrefix("mimmi:").takeIf { img.destination.startsWith("mimmi:") }
}

/**
 * Renders an entry's Markdown as Compose (W3): headings and body in the reading serif, quotes with a rule, code
 * on grey, checklists as boxes that can be ticked. `![](mimmi:<id>)` paragraphs call [attachment].
 */
@Composable
fun MarkdownView(
    text: String,
    modifier: Modifier = Modifier,
    skipTitle: Boolean = false,
    onToggleCheckbox: ((Int) -> Unit)? = null,
    attachment: @Composable (String) -> Unit = {},
) {
    val doc = remember(text) { MarkdownParser.parse(text) }
    val taskIndex = remember(doc) {
        val map = HashMap<Node, Int>()
        var n = 0
        fun walk(node: Node) {
            if (node is ListItem && node.taskMarker() != null) map[node] = n++
            node.children().forEach(::walk)
        }
        walk(doc)
        map
    }
    val ctx = RenderContext(taskIndex, onToggleCheckbox, attachment)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(S.md)) {
        var blocks = doc.children()
        if (skipTitle && blocks.isNotEmpty() && (blocks.first() is Heading || blocks.first() is Paragraph)) {
            val first = blocks.first()
            // The title is the first line; drop it if the first block is a single line.
            val oneLine = first !is Paragraph || first.children().none { it is SoftLineBreak || it is HardLineBreak }
            if (oneLine) blocks = blocks.drop(1)
        }
        blocks.forEach { Block(it, ctx) }
    }
}

private class RenderContext(
    val taskIndex: Map<Node, Int>,
    val onToggle: ((Int) -> Unit)?,
    val attachment: @Composable (String) -> Unit,
)

@Composable
private fun Block(node: Node, ctx: RenderContext) {
    val colors = MaterialTheme.colorScheme
    when (node) {
        is Heading -> {
            val style = when (node.level) {
                1 -> Type.entryTitle
                2 -> Type.h2
                else -> Type.h3
            }
            Text(inline(node, colors.onBackground), style = style, color = colors.onBackground)
        }
        is Paragraph -> {
            val att = node.soleAttachment()
            if (att != null) ctx.attachment(att) else Text(inline(node, colors.onBackground), style = Type.body, color = colors.onBackground)
        }
        is BlockQuote -> Row(Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(Dims.quoteRule).fillMaxHeight().background(colors.onBackground))
            Column(Modifier.padding(start = S.md), verticalArrangement = Arrangement.spacedBy(S.sm)) {
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalContentColor provides colors.onSurfaceVariant,
                ) {
                    node.children().forEach { child ->
                        if (child is Paragraph) {
                            Text(inline(child, colors.onSurfaceVariant), style = Type.body, color = colors.onSurfaceVariant)
                        } else {
                            Block(child, ctx)
                        }
                    }
                }
            }
        }
        is BulletList, is OrderedList -> {
            var number = (node as? OrderedList)?.markerStartNumber ?: 1
            Column(verticalArrangement = Arrangement.spacedBy(S.xs)) {
                node.children().filterIsInstance<ListItem>().forEach { item ->
                    val task = item.taskMarker()
                    val marker = if (node is OrderedList) "${number++}." else "•"
                    Row(verticalAlignment = Alignment.Top) {
                        if (task != null) {
                            val idx = ctx.taskIndex[item] ?: -1
                            Checkbox(task.isChecked, onClick = ctx.onToggle?.let { { it(idx) } })
                        } else {
                            Text(marker, style = Type.body, modifier = Modifier.width(S.xl), color = colors.onBackground)
                        }
                        Column(Modifier.padding(start = S.xs), verticalArrangement = Arrangement.spacedBy(S.xs)) {
                            item.children().filterNot { it is TaskListItemMarker }.forEach { child ->
                                if (child is Paragraph) {
                                    val done = task?.isChecked == true
                                    Text(
                                        inline(child, colors.onBackground),
                                        style = Type.body,
                                        color = if (done) colors.onSurfaceVariant else colors.onBackground,
                                    )
                                } else {
                                    Block(child, ctx)
                                }
                            }
                        }
                    }
                }
            }
        }
        is FencedCodeBlock -> CodeBlock(node.literal.trimEnd('\n'))
        is IndentedCodeBlock -> CodeBlock(node.literal.trimEnd('\n'))
        is HtmlBlock -> Text(node.literal.trimEnd('\n'), style = Type.body, color = colors.onBackground)
        is ThematicBreak -> HorizontalDivider(color = colors.outlineVariant)
        else -> node.children().forEach { Block(it, ctx) }
    }
}

@Composable
private fun Checkbox(checked: Boolean, onClick: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val label = androidx.compose.ui.res.stringResource(groot.mobile.R.string.checklist_item)
    val state = androidx.compose.ui.res.stringResource(if (checked) groot.mobile.R.string.checked else groot.mobile.R.string.unchecked)
    Box(
        Modifier
            .size(S.touchTarget)
            .then(if (onClick != null) Modifier.clickable(role = Role.Checkbox, onClick = onClick) else Modifier)
            .semantics {
                contentDescription = label
                stateDescription = state
            },
        contentAlignment = Alignment.TopStart,
    ) {
        Box(
            Modifier
                .padding(top = S.xs)
                .size(Dims.checkbox)
                .clip(RoundedCornerShape(S.xs))
                .background(if (checked) colors.onBackground else Color.Transparent)
                .border(S.borderWidth * 2, colors.onBackground, RoundedCornerShape(S.xs)),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Icon(AppIcons.check, contentDescription = null, tint = colors.background, modifier = Modifier.size(S.lg))
        }
    }
}

@Composable
private fun CodeBlock(code: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(S.sm))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .horizontalScroll(rememberScrollState())
            .padding(S.md),
    ) {
        Text(code, style = Type.code, color = MaterialTheme.colorScheme.onBackground)
    }
}

@Composable
private fun inline(node: Node, color: Color): AnnotatedString = inline(node, color, Brand.inlineCode)

private fun inline(node: Node, color: Color, codeBackground: Color): AnnotatedString = buildAnnotatedString {
    fun walk(n: Node) {
        when (n) {
            is MdText -> append(n.literal)
            is SoftLineBreak -> append(" ")
            is HardLineBreak -> append("\n")
            is Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)) { append(n.literal) }
            is Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { n.children().forEach(::walk) }
            is StrongEmphasis -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { n.children().forEach(::walk) }
            is Strikethrough -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { n.children().forEach(::walk) }
            is Link -> {
                val safe = n.destination.startsWith("https://") || n.destination.startsWith("http://") || n.destination.startsWith("mailto:")
                if (safe) {
                    withLink(LinkAnnotation.Url(n.destination, TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline)))) {
                        n.children().forEach(::walk)
                    }
                } else {
                    n.children().forEach(::walk)
                }
            }
            // Images in text are only attachment references; any other image URL renders as plain text, so an
            // entry can never fetch from another host.
            is Image -> if (!n.destination.startsWith("mimmi:")) append(n.destination)
            is HtmlInline -> append(n.literal)
            is TaskListItemMarker -> Unit
            else -> n.children().forEach(::walk)
        }
    }
    node.children().forEach(::walk)
}
