package groot.mobile.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import groot.kit.theme.S
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.brand.Dims
import groot.mobile.ui.brand.Type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun JournalDot(color: String, modifier: Modifier = Modifier) {
    Box(modifier.size(Dims.journalDot).clip(CircleShape).background(Brand.journalColor(color)))
}

/** `#F2F2F2` pill with black text; the active filter is black with white text (DESIGN.md §10.1). */
@Composable
fun TagChip(tag: String, active: Boolean = false, onClick: (() -> Unit)? = null, trailing: ImageVector? = null) {
    val bg = if (active) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceVariant
    val fg = if (active) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onBackground
    Row(
        Modifier
            .clip(RoundedCornerShape(S.cornerRadius))
            .background(bg)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = S.md, vertical = S.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(S.xs),
    ) {
        Text("#$tag", style = Type.chip, color = fg)
        if (trailing != null) Icon(trailing, contentDescription = null, tint = fg, modifier = Modifier.size(S.lg))
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    Text(
        text.uppercase(),
        style = Type.label,
        color = if (accent) Brand.accent else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@Composable
fun AccentButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = S.touchTarget),
        colors = ButtonDefaults.buttonColors(containerColor = Brand.accent, contentColor = Brand.onAccent),
    ) { Text(text) }
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = S.touchTarget),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onBackground,
        ),
    ) { Text(text) }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier.fillMaxWidth().padding(S.xxl),
    )
}

/** Destructive actions confirm once (DESIGN.md §10.5). */
@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) { Text(confirm, color = Brand.danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(androidx.compose.ui.res.stringResource(groot.mobile.R.string.cancel)) } },
        containerColor = MaterialTheme.colorScheme.background,
    )
}

private val bitmapCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

/** A local image file, decoded off the main thread at roughly [maxPx] and cached. */
@Composable
fun LocalImage(
    file: File?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    maxPx: Int = 512,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val key = file?.let { "${it.absolutePath}@$maxPx" }
    var bmp by remember(key) { mutableStateOf(key?.let { bitmapCache.get(it) }) }
    LaunchedEffect(key) {
        if (file == null || bmp != null || !file.exists()) return@LaunchedEffect
        bmp = withContext(Dispatchers.IO) {
            runCatching { groot.mobile.data.media.MediaImporter.decodeSampled(file, maxPx, exifRotation(file)) }.getOrNull()
        }?.also { bitmapCache.put(key, it) }
    }
    val b = bmp
    if (b != null) {
        Image(b.asImageBitmap(), contentDescription, modifier, contentScale = contentScale)
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

private fun exifRotation(f: File): Int = runCatching {
    when (android.media.ExifInterface(f.absolutePath).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
        android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
        android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
        android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
        else -> 0
    }
}.getOrDefault(0)

@Composable
fun Thumbnail(file: File?, size: Dp, modifier: Modifier = Modifier) {
    LocalImage(file, null, modifier.size(size).clip(RoundedCornerShape(S.sm)), maxPx = 256)
}

object Formats {
    /** Built for the language in use now and rebuilt when it changes, so a language switch shows at once. */
    private class Set(val locale: Locale) {
        val dateLine: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMMM yyyy · h:mm a", locale)
        val month: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", locale)
        val weekday: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE", locale)
        val time: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", locale)
        val dayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
    }

    @Volatile private var set = Set(Locale.getDefault())
    private fun current(): Set = Locale.getDefault().let { l -> set.takeIf { it.locale == l } ?: Set(l).also { set = it } }
    private val dateLine get() = current().dateLine
    private val month get() = current().month
    private val weekday get() = current().weekday
    private val time get() = current().time
    private val dayMonth get() = current().dayMonth

    fun dateLine(t: ZonedDateTime): String = t.format(dateLine).uppercase()
    fun month(t: java.time.temporal.TemporalAccessor): String = month.format(t)
    fun weekday(t: ZonedDateTime): String = t.format(weekday).uppercase()
    fun time(t: ZonedDateTime): String = t.format(time)
    fun day(t: java.time.temporal.TemporalAccessor): String = dayMonth.format(t)

    /** [minuteOfDay] minutes after midnight, in the same style as entry times. */
    fun timeOfDay(minuteOfDay: Int): String = java.time.LocalTime.of(minuteOfDay / 60 % 24, minuteOfDay % 60).format(time)

    fun duration(ms: Long): String {
        val s = ms / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }
}
