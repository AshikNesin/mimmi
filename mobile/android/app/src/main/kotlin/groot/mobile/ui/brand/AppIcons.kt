// Generated from spec/icons.json by spec/gen-icons.py. Do not edit by hand.
package groot.mobile.ui.brand

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** 24 dp stroke icons with 2 px round strokes (DESIGN.md §10.1); the web app draws the same paths. */
object AppIcons {
    private fun icon(name: String, d: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(
            pathData = PathParser().parsePathString(d).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()

    val plus: ImageVector by lazy { icon("plus", "M12 5v14M5 12h14") }
    val search: ImageVector by lazy { icon("search", "M11 4a7 7 0 1 0 0 14a7 7 0 1 0 0-14zM20 20l-4-4") }
    val tag: ImageVector by lazy { icon("tag", "M3 12V4h8l9 9-8 8-9-9zM7.5 7.5h.01") }
    val close: ImageVector by lazy { icon("close", "M6 6l12 12M18 6L6 18") }
    val check: ImageVector by lazy { icon("check", "M5 12l5 5 9-10") }
    val calendar: ImageVector by lazy { icon("calendar", "M4 6h16v14H4zM4 10h16M8 3v4M16 3v4") }
    val image: ImageVector by lazy { icon("image", "M4 5h16v14H4zM4 16l5-5 4 4 2-2 5 5M15.5 9.5h.01") }
    val video: ImageVector by lazy { icon("video", "M3 7h12v10H3zM15 11l6-3v8l-6-3") }
    val mic: ImageVector by lazy { icon("mic", "M12 3a3 3 0 0 1 3 3v6a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3zM5 11a7 7 0 0 0 14 0M12 18v3") }
    val book: ImageVector by lazy { icon("book", "M5 4h11a3 3 0 0 1 3 3v13H8a3 3 0 0 1-3-3zM5 17a3 3 0 0 1 3-3h11") }
    val grid: ImageVector by lazy { icon("grid", "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z") }
    val settings: ImageVector by lazy { icon("settings", "M4 7h9M17 7h3M4 17h3M11 17h9M15 5v4M9 15v4") }
    val chevronDown: ImageVector by lazy { icon("chevronDown", "M6 9l6 6 6-6") }
    val chevronLeft: ImageVector by lazy { icon("chevronLeft", "M15 6l-6 6 6 6") }
    val chevronRight: ImageVector by lazy { icon("chevronRight", "M9 6l6 6-6 6") }
    val back: ImageVector by lazy { icon("back", "M19 12H5M11 6l-6 6 6 6") }
    val more: ImageVector by lazy { icon("more", "M5 12h1M12 12h1M19 12h1") }
    val edit: ImageVector by lazy { icon("edit", "M4 20h4L19 9l-4-4L4 16zM13 7l4 4") }
    val trash: ImageVector by lazy { icon("trash", "M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3") }
    val play: ImageVector by lazy { icon("play", "M7 4l13 8-13 8z") }
    val pause: ImageVector by lazy { icon("pause", "M8 5v14M16 5v14") }
    val stop: ImageVector by lazy { icon("stop", "M6 6h12v12H6z") }
    val bold: ImageVector by lazy { icon("bold", "M7 5h6a3.5 3.5 0 0 1 0 7H7zM7 12h7a3.5 3.5 0 0 1 0 7H7z") }
    val italic: ImageVector by lazy { icon("italic", "M10 5h8M6 19h8M14 5l-4 14") }
    val strike: ImageVector by lazy { icon("strike", "M5 12h14M16 7c-.8-1.3-2.2-2-4-2-2.5 0-4 1.3-4 3 0 1.2.8 2 2 2.6M8 17c.8 1.3 2.2 2 4 2 2.5 0 4-1.3 4-3") }
    val heading: ImageVector by lazy { icon("heading", "M6 5v14M18 5v14M6 12h12") }
    val listBullet: ImageVector by lazy { icon("listBullet", "M9 6h11M9 12h11M9 18h11M4 6h1M4 12h1M4 18h1") }
    val listNumbered: ImageVector by lazy { icon("listNumbered", "M10 6h10M10 12h10M10 18h10M4 4l1.5-1v5M4 14c0-1 .7-1.5 1.5-1.5S7 13 7 14c0 1.2-3 2-3 3.5h3") }
    val checklist: ImageVector by lazy { icon("checklist", "M4 4h5v5H4zM4 15h5v5H4zM12 6.5h8M12 17.5h8M5.5 17.5l1 1 1.5-2") }
    val quote: ImageVector by lazy { icon("quote", "M5 7h5v5c0 2.5-1.5 4-4 5M14 7h5v5c0 2.5-1.5 4-4 5") }
    val link: ImageVector by lazy { icon("link", "M10 14a4 4 0 0 0 6 0l3-3a4 4 0 0 0-6-6l-1 1M14 10a4 4 0 0 0-6 0l-3 3a4 4 0 0 0 6 6l1-1") }
    val code: ImageVector by lazy { icon("code", "M8 8l-4 4 4 4M16 8l4 4-4 4") }
    val place: ImageVector by lazy { icon("place", "M12 21s-7-6-7-11a7 7 0 0 1 14 0c0 5-7 11-7 11zM12 8a2 2 0 1 0 0 4a2 2 0 1 0 0-4z") }
    val shuffle: ImageVector by lazy { icon("shuffle", "M4 7h3l10 10h3M4 17h3l3-3M14 10l3-3h3M18 5l2 2-2 2M18 15l2 2-2 2") }
    val lock: ImageVector by lazy { icon("lock", "M6 11h12v9H6zM8 11V8a4 4 0 0 1 8 0v3") }
    val key: ImageVector by lazy { icon("key", "M7.5 15.5a4 4 0 1 1 0-8a4 4 0 0 1 0 8zM11.5 11.5H21M18 11.5v3M21 11.5v2") }
    val copy: ImageVector by lazy { icon("copy", "M8 8h12v12H8zM4 16V4h12") }
    val template: ImageVector by lazy { icon("template", "M5 3h10l4 4v14H5zM15 3v4h4M8 12h8M8 16h6") }
    val drag: ImageVector by lazy { icon("drag", "M9 6h1M14 6h1M9 12h1M14 12h1M9 18h1M14 18h1") }
    val download: ImageVector by lazy { icon("download", "M12 4v12M7 11l5 5 5-5M5 20h14") }
    val eye: ImageVector by lazy { icon("eye", "M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12zM12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z") }
    val clock: ImageVector by lazy { icon("clock", "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18zM12 7v5l3 2") }
    val sync: ImageVector by lazy { icon("sync", "M20 11a8 8 0 0 0-14.5-4.5M4 4v3h3M4 13a8 8 0 0 0 14.5 4.5M20 20v-3h-3") }
    val cloudOff: ImageVector by lazy { icon("cloudOff", "M3 3l18 18M8 7a6 6 0 0 1 9.6 2.5A4 4 0 0 1 19 17M6.5 9.5A4 4 0 0 0 7 17h10") }
    val upload: ImageVector by lazy { icon("upload", "M12 20V8M7 13l5-5 5 5M5 4h14") }
    val pen: ImageVector by lazy { icon("pen", "M4 20h4L19 9l-4-4L4 16z") }
}
