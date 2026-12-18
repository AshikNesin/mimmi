package groot.mobile.ui.brand

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import groot.kit.tokens.GrootColors
import groot.kit.tokens.GrootPalette

/*
 * Mimmi's brand (DESIGN.md §10.1). This folder is the one place in app code where colour literals and raw
 * sizes are allowed (`check:tokens`). The kit's light monochrome tokens are used unchanged; Mimmi adds one
 * accent, a pale tint, the eight journal colours, the reading type and a few fixed sizes.
 */

/** Light only: both modes get the light tokens, so a dark system setting changes nothing (PRD §3). */
val BrandPalette: GrootPalette = GrootPalette(light = GrootColors.Light, dark = GrootColors.Light)

object Brand {
    /** The one accent: the + button, Done, record, play, today's ring, small labels. 4.8:1 on white both ways. */
    val accent = Color(0xFF0F6FDE)
    val onAccent = Color(0xFFFFFFFF)
    /** A selected row or a highlighted search match. */
    val accentTint = Color(0xFFE8F1FD)
    /** Reserved for delete and disconnect. */
    val danger = Color(0xFFC62828)
    /** Behind inline code in running text. */
    val inlineCode = Color(0x14000000)
    /** Scrim behind the photo viewer. */
    val viewerBackground = Color(0xFF000000)
    val onViewer = Color(0xFFFFFFFF)

    /** Journal colours, each dark enough to carry white text. */
    fun journalColor(name: String): Color = when (name) {
        "blue" -> Color(0xFF1F5FBF)
        "teal" -> Color(0xFF00796B)
        "green" -> Color(0xFF2E7D32)
        "olive" -> Color(0xFF6B6B1F)
        "orange" -> Color(0xFFB25000)
        "red" -> Color(0xFFC62828)
        "pink" -> Color(0xFFAD1457)
        "violet" -> Color(0xFF6A3FB5)
        else -> Color(0xFF666666)
    }
}

/** Fixed sizes the kit has no token for. */
object Dims {
    val journalDot = 8.dp
    val thumbnail = 64.dp
    val dayColumn = 44.dp
    val fab = 56.dp
    val recordButton = 88.dp
    val checkbox = 24.dp
    val quoteRule = 2.dp
    val textColumn = 680.dp
    val tabletBreakpoint = 840.dp
    val listPane = 380.dp
    val railWidth = 80.dp
    val calendarCell = 44.dp
    val todayRing = 2.dp
    val waveformHeight = 64.dp
    val waveformBar = 3.dp
    val sheetTile = 96.dp
    val templateChip = 40.dp
    val mediaBadgePadding = 4.dp
    val promptCardMin = 96.dp
}

/**
 * Two voices, both system fonts (no bundled fonts): diary content in the system serif, the interface in the
 * default sans (DESIGN.md §10.1).
 */
object Type {
    private val serif = FontFamily.Serif
    val screenTitle = TextStyle(fontFamily = serif, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold)
    val entryTitle = TextStyle(fontFamily = serif, fontSize = 28.sp, lineHeight = 35.sp, fontWeight = FontWeight.SemiBold)
    val h2 = TextStyle(fontFamily = serif, fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold)
    val h3 = TextStyle(fontFamily = serif, fontSize = 18.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
    val listTitle = TextStyle(fontFamily = serif, fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
    val body = TextStyle(fontFamily = serif, fontSize = 18.sp, lineHeight = 30.sp, fontWeight = FontWeight.Normal)
    val preview = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
    val label = TextStyle(fontSize = 12.sp, letterSpacing = 0.96.sp)
    val chip = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium)
    val dayNumber = TextStyle(fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium)
    val code = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 15.sp, lineHeight = 24.sp)
    val key = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 20.sp, lineHeight = 32.sp, letterSpacing = 1.sp)
    val timer = TextStyle(fontSize = 56.sp, lineHeight = 64.sp, fontWeight = FontWeight.Light)
}
