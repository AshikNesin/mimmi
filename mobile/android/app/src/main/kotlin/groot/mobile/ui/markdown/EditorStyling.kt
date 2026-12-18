package groot.mobile.ui.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp

/**
 * Styling while typing (W2a): bold looks bold, headings look larger, markers stay visible but dimmed.
 * The text itself is never changed, so offsets map one to one.
 */
class EditorStyling(private val dim: Color) : VisualTransformation {
    private val heading = Regex("""(?m)^(#{1,3}) .*$""")
    private val bold = Regex("""(\*\*|__)(?=\S)(.+?)(?<=\S)\1""")
    private val italic = Regex("""(?<![*_\w])([*_])(?=\S)([^*_\n]+?)(?<=\S)\1(?![*_\w])""")
    private val strike = Regex("""~~(?=\S)(.+?)(?<=\S)~~""")
    private val code = Regex("""`([^`\n]+)`""")
    private val lineMarker = Regex("""(?m)^(\s*)([-*+] \[[ xX]] |[-*+] |\d+[.)] |> )""")
    private val ref = Regex("""!\[[^\]]*]\(mimmi:[0-9a-f-]+\)""")

    override fun filter(text: AnnotatedString): TransformedText {
        val s = text.text
        val b = AnnotatedString.Builder(s)
        val marker = SpanStyle(color = dim)
        heading.findAll(s).forEach { m ->
            val level = m.groupValues[1].length
            val size = when (level) { 1 -> 24.sp; 2 -> 21.sp; else -> 19.sp }
            b.addStyle(SpanStyle(fontWeight = FontWeight.SemiBold, fontSize = size), m.range.first, m.range.last + 1)
            b.addStyle(marker, m.range.first, m.range.first + level)
        }
        bold.findAll(s).forEach { m ->
            b.addStyle(SpanStyle(fontWeight = FontWeight.Bold), m.range.first, m.range.last + 1)
            b.addStyle(marker, m.range.first, m.range.first + 2)
            b.addStyle(marker, m.range.last - 1, m.range.last + 1)
        }
        italic.findAll(s).forEach { m ->
            b.addStyle(SpanStyle(fontStyle = FontStyle.Italic), m.range.first, m.range.last + 1)
            b.addStyle(marker, m.range.first, m.range.first + 1)
            b.addStyle(marker, m.range.last, m.range.last + 1)
        }
        strike.findAll(s).forEach { m ->
            b.addStyle(SpanStyle(textDecoration = TextDecoration.LineThrough), m.range.first + 2, m.range.last - 1)
            b.addStyle(marker, m.range.first, m.range.first + 2)
            b.addStyle(marker, m.range.last - 1, m.range.last + 1)
        }
        code.findAll(s).forEach { m -> b.addStyle(SpanStyle(fontFamily = FontFamily.Monospace), m.range.first, m.range.last + 1) }
        lineMarker.findAll(s).forEach { m -> b.addStyle(marker, m.groups[2]!!.range.first, m.groups[2]!!.range.last + 1) }
        ref.findAll(s).forEach { m -> b.addStyle(marker, m.range.first, m.range.last + 1) }
        return TransformedText(b.toAnnotatedString(), OffsetMapping.Identity)
    }
}
