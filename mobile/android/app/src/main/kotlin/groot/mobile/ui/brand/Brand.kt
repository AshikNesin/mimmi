package groot.mobile.ui.brand

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import groot.kit.theme.GrootTheme
import groot.kit.tokens.GrootColors
import groot.kit.tokens.GrootPalette

/*
 * Mimmi's brand (DESIGN.md §10.1). This folder is the one place in app code where colour literals and raw
 * sizes are allowed (`check:tokens`). Light mode uses the kit's monochrome tokens unchanged; dark mode has its
 * own palette. Mimmi adds one accent, a pale tint, the eight journal colours, the reading type and a few fixed sizes.
 */

/**
 * Light keeps the kit's monochrome tokens. Dark is Mimmi's own: a blue-black page with slate cards and soft
 * off-white text, after Day One's night look, rather than the kit's true-black AMOLED palette (DESIGN.md §10.1).
 */
val BrandPalette: GrootPalette = GrootPalette(
    light = GrootColors.Light,
    dark = GrootColors(
        primary = Color(0xFFE3E6E8),
        onPrimary = Color(0xFF0F1417),
        primaryContainer = Color(0xFF262E33),
        onPrimaryContainer = Color(0xFFE3E6E8),
        secondary = Color(0xFFA0A7AC),
        onSecondary = Color(0xFF0F1417),
        secondaryContainer = Color(0xFF262E33),
        onSecondaryContainer = Color(0xFFE3E6E8),
        background = Color(0xFF0F1417),
        onBackground = Color(0xFFE3E6E8),
        surface = Color(0xFF0F1417),
        onSurface = Color(0xFFE3E6E8),
        surfaceVariant = Color(0xFF222629),
        onSurfaceVariant = Color(0xFFA0A7AC),
        surfaceContainerLow = Color(0xFF171C1F),
        surfaceContainer = Color(0xFF1B2023),
        surfaceContainerHigh = Color(0xFF262E33),
        cardSurface = Color(0xFF171C1F),
        outline = Color(0xFF5C646A),
        outlineVariant = Color(0xFF262C30),
        error = Color(0xFFFF8A80),
        onError = Color(0xFF0F1417),
    ),
)

/**
 * Brand colours for one mode. Read them through [Brand], which picks the mode from the current theme.
 * The blues are Day One's: one sky-blue seed expanded into Material 3 tones (T10–T95), the same steps Day One's
 * Android app uses, so the accent reads as a journal app rather than a default link blue.
 */
@Immutable
class BrandColors(
    /** The one accent: Done, record, play, today's ring, small labels, selected controls. */
    val accent: Color,
    val onAccent: Color,
    /** The + button and the Write tile: a softer fill than [accent], like Day One's "New entry" button. */
    val accentContainer: Color,
    val onAccentContainer: Color,
    /** A selected row or a highlighted search match. */
    val accentTint: Color,
    /** Reserved for delete and disconnect. */
    val danger: Color,
    /** Behind inline code in running text. */
    val inlineCode: Color,
)

private val LightBrand = BrandColors(
    // Day One blue T40: 6.5:1 on white both ways.
    accent = Color(0xFF00658D),
    onAccent = Color(0xFFFFFFFF),
    // T90 with T10 on it: 13.3:1.
    accentContainer = Color(0xFFC5E7FF),
    onAccentContainer = Color(0xFF001E2D),
    accentTint = Color(0xFFE6F4FD),
    danger = Color(0xFFC62828),
    inlineCode = Color(0x14000000),
)

private val DarkBrand = BrandColors(
    // Day One blue T80: 10.9:1 on the page; T20 on it is 7.7:1.
    accent = Color(0xFF8ECFF2),
    onAccent = Color(0xFF00344C),
    // T30 with T90 on it: 7.2:1. Day One's dark "New entry" button.
    accentContainer = Color(0xFF004C6B),
    onAccentContainer = Color(0xFFC5E7FF),
    accentTint = Color(0xFF173447),
    danger = Color(0xFFFF8A80),
    inlineCode = Color(0x1FFFFFFF),
)

object Brand {
    private val current: BrandColors
        @Composable @ReadOnlyComposable
        get() = if (GrootTheme.isDark) DarkBrand else LightBrand

    val accent: Color @Composable @ReadOnlyComposable get() = current.accent
    val onAccent: Color @Composable @ReadOnlyComposable get() = current.onAccent
    val accentContainer: Color @Composable @ReadOnlyComposable get() = current.accentContainer
    val onAccentContainer: Color @Composable @ReadOnlyComposable get() = current.onAccentContainer
    val accentTint: Color @Composable @ReadOnlyComposable get() = current.accentTint
    val danger: Color @Composable @ReadOnlyComposable get() = current.danger
    val inlineCode: Color @Composable @ReadOnlyComposable get() = current.inlineCode

    /** Scrim behind the photo viewer; the same in both modes. */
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
