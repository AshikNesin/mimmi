package groot.mobile.feature.editor

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.data.model.Attachment
import groot.mobile.data.model.MediaKind
import groot.mobile.data.model.newId
import groot.mobile.feature.share.SharedContent
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.brand.Dims
import groot.mobile.ui.brand.Type
import groot.mobile.ui.components.ConfirmDialog
import groot.mobile.ui.components.Formats
import groot.mobile.ui.components.JournalDot
import groot.mobile.ui.components.JournalSwitcherSheet
import groot.mobile.ui.components.MimmiSheet
import groot.mobile.ui.components.SheetRow
import groot.mobile.ui.components.TagChip
import groot.mobile.ui.components.Thumbnail
import groot.mobile.ui.markdown.EditorStyling
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** Sources the editor can be asked to open with (the + sheet's Photo and Video, and a finished recording). */
/** What to start with when the + sheet opens the editor: the camera, the video camera, or the photo picker. */
enum class Capture { Photo, Video, Library }

private fun captureUri(context: Context, dir: File, ext: String): Pair<Uri, File> {
    val f = File(dir, "${newId()}.$ext")
    return FileProvider.getUriForFile(context, "${context.packageName}.files", f) to f
}

@Composable
fun EditorRoute(
    viewModel: EditorViewModel,
    captureDir: File,
    thumb: (String?) -> File?,
    initialCapture: Capture?,
    recording: File?,
    onRecordingConsumed: () -> Unit,
    onRecordVoice: () -> Unit,
    onClose: () -> Unit,
    shared: SharedContent? = null,
    onSharedConsumed: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingFile by rememberSaveable { mutableStateOf<String?>(null) }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = pendingFile?.let(::File)
        if (ok && f != null && f.length() > 0) viewModel.addMedia(null, f, MediaKind.Photo, "image/jpeg") else f?.delete()
        pendingFile = null
    }
    val captureVideo = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { ok ->
        val f = pendingFile?.let(::File)
        if (ok && f != null && f.length() > 0) viewModel.addMedia(null, f, MediaKind.Video, "video/mp4") else f?.delete()
        pendingFile = null
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        uris.forEach { uri ->
            val type = context.contentResolver.getType(uri).orEmpty()
            viewModel.addMedia(uri, null, if (type.startsWith("video")) MediaKind.Video else MediaKind.Photo)
        }
    }
    val camera = {
        val (uri, f) = captureUri(context, captureDir, "jpg")
        pendingFile = f.absolutePath
        takePicture.launch(uri)
    }
    val video = {
        val (uri, f) = captureUri(context, captureDir, "mp4")
        pendingFile = f.absolutePath
        captureVideo.launch(uri)
    }

    var startedCapture by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.loaded) {
        if (state.loaded && !startedCapture && initialCapture != null) {
            startedCapture = true
            when (initialCapture) {
                Capture.Photo -> camera()
                Capture.Video -> video()
                Capture.Library -> pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
            }
        }
    }
    LaunchedEffect(recording, state.loaded) {
        if (recording != null && state.loaded) {
            viewModel.addMedia(null, recording, MediaKind.Voice, "audio/mp4")
            onRecordingConsumed()
        }
    }
    LaunchedEffect(shared, state.loaded) {
        if (shared != null && state.loaded) {
            shared.text?.let { t ->
                // Below whatever is already there (a draft restored after the app was killed), never over it.
                val current = state.text.text
                val joined = if (current.isBlank()) t else current.trimEnd() + "\n\n" + t
                viewModel.onText(TextFieldValue(joined, TextRange(joined.length)))
            }
            shared.media.forEach { uri ->
                val type = context.contentResolver.getType(uri).orEmpty()
                viewModel.addMedia(uri, null, if (type.startsWith("video")) MediaKind.Video else MediaKind.Photo)
            }
            onSharedConsumed()
        }
    }
    LaunchedEffect(state.closed) { if (state.closed) onClose() }

    EditorScreen(
        state = state,
        thumb = thumb,
        onText = viewModel::onText,
        onFormat = viewModel::format,
        onDone = viewModel::done,
        onDiscard = viewModel::discard,
        onJournal = viewModel::setJournal,
        onDateTime = viewModel::setDateTime,
        onAddTag = viewModel::addTag,
        onRemoveTag = viewModel::removeTag,
        onPlace = viewModel::setPlace,
        onCamera = camera,
        onPickPhotos = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onRecordVideo = video,
        onPickVideo = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
        onVoice = onRecordVoice,
        onRemoveAttachment = viewModel::removeAttachment,
        onPlaceHere = viewModel::placeHere,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    state: EditorState,
    thumb: (String?) -> File?,
    onText: (androidx.compose.ui.text.input.TextFieldValue) -> Unit,
    onFormat: (Format) -> Unit,
    onDone: () -> Unit,
    onDiscard: () -> Unit,
    onJournal: (String) -> Unit,
    onDateTime: (LocalDate, LocalTime) -> Unit,
    onAddTag: (String) -> Unit,
    onRemoveTag: (String) -> Unit,
    onPlace: (String) -> Unit,
    onCamera: () -> Unit,
    onPickPhotos: () -> Unit,
    onRecordVideo: () -> Unit,
    onPickVideo: () -> Unit,
    onVoice: () -> Unit,
    onRemoveAttachment: (Attachment) -> Unit,
    onPlaceHere: (Attachment) -> Unit,
) {
    val entry = state.entry ?: return
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var journalSheet by rememberSaveable { mutableStateOf(false) }
    var photoSheet by rememberSaveable { mutableStateOf(false) }
    var videoSheet by rememberSaveable { mutableStateOf(false) }
    var tagSheet by rememberSaveable { mutableStateOf(false) }
    var placeSheet by rememberSaveable { mutableStateOf(false) }
    var datePicker by rememberSaveable { mutableStateOf(false) }
    var timePickerFor by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val focus = remember { FocusRequester() }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val styling = remember(dim) { EditorStyling(dim) }

    LaunchedEffect(state.loaded) { if (state.loaded && state.isNew) runCatching { focus.requestFocus() } }
    // System back is the close button: it asks before dropping changes, and never leaves a draft behind.
    val close = { if (state.changed) confirmDiscard = true else onDiscard() }
    BackHandler(onBack = close)
    // Done on a saved entry with nothing left in it deletes it, so it asks first.
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val emptied = !state.isNew && state.importing == 0 && state.text.text.isBlank() && state.entry?.attachments.isNullOrEmpty()

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().imePadding()) {
        // Close, date line, Done.
        Row(Modifier.fillMaxWidth().padding(horizontal = S.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = close) {
                Icon(AppIcons.close, stringResource(R.string.close))
            }
            Text(
                Formats.dateLine(entry.zoned),
                style = Type.label,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(S.sm))
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.change_date)) { datePicker = true }
                    .padding(S.sm),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = { if (emptied) confirmDelete = true else onDone() }) { Text(stringResource(R.string.done), color = Brand.accent, style = MaterialTheme.typography.titleMedium) }
        }
        if (state.importing > 0) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Brand.accent)

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = S.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = Dims.textColumn).fillMaxWidth()) {
                if (state.importFailed) Text(stringResource(R.string.attach_failed), color = Brand.danger, style = MaterialTheme.typography.bodySmall)
                val inline = remember(state.text.text) { groot.mobile.data.model.Markdown.inlineRefs(state.text.text).toSet() }
                entry.attachments.forEach { a -> AttachmentRow(a, thumb(a.thumb), a.blob in inline, { onPlaceHere(a) }, { onRemoveAttachment(a) }) }
                Box {
                    if (state.text.text.isEmpty()) {
                        Text(stringResource(R.string.editor_placeholder), style = Type.body, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    BasicTextField(
                        value = state.text,
                        onValueChange = onText,
                        textStyle = Type.body.copy(color = MaterialTheme.colorScheme.onBackground),
                        cursorBrush = SolidColor(Brand.accent),
                        visualTransformation = styling,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = Dims.textColumn / 2)
                            .focusRequester(focus),
                    )
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        // Journal, tags, place.
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = S.sm, vertical = S.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(S.xs),
        ) {
            val j = state.journal
            MetaButton(onClick = { journalSheet = true }) {
                if (j != null) JournalDot(j.color)
                Text(j?.name ?: stringResource(R.string.journal), style = MaterialTheme.typography.labelLarge)
            }
            MetaButton(onClick = { tagSheet = true }) {
                Icon(AppIcons.tag, null, Modifier.size(S.lg))
                Text(
                    if (entry.tags.isEmpty()) stringResource(R.string.add_tags) else entry.tags.joinToString(" ") { "#$it" },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
            }
            MetaButton(onClick = { placeSheet = true }) {
                Icon(AppIcons.place, null, Modifier.size(S.lg))
                Text(entry.place ?: stringResource(R.string.add_place), style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        FormatToolbar(onFormat, onPhoto = { photoSheet = true }, onVideo = { videoSheet = true }, onVoice = onVoice)
    }

    if (confirmDiscard) {
        ConfirmDialog(
            title = stringResource(if (state.isNew) R.string.discard_title else R.string.discard_edit_title),
            text = stringResource(if (state.isNew) R.string.discard_text else R.string.discard_edit_text),
            confirm = stringResource(R.string.discard),
            onConfirm = onDiscard,
            onDismiss = { confirmDiscard = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.delete_entry_title),
            text = stringResource(R.string.delete_entry_text),
            confirm = stringResource(R.string.delete),
            onConfirm = onDone,
            onDismiss = { confirmDelete = false },
        )
    }
    if (journalSheet) {
        JournalSwitcherSheet(state.journals, state.counts, entry.journal, allowAll = false, onSelect = { it?.let(onJournal) }, onManage = null) { journalSheet = false }
    }
    if (photoSheet) {
        MimmiSheet({ photoSheet = false }, stringResource(R.string.photo)) {
            SheetRow(stringResource(R.string.take_photo), { photoSheet = false; onCamera() }, leading = { Icon(AppIcons.image, null) })
            SheetRow(stringResource(R.string.choose_photos), { photoSheet = false; onPickPhotos() }, leading = { Icon(AppIcons.grid, null) })
        }
    }
    if (videoSheet) {
        MimmiSheet({ videoSheet = false }, stringResource(R.string.video)) {
            SheetRow(stringResource(R.string.record_video), { videoSheet = false; onRecordVideo() }, leading = { Icon(AppIcons.video, null) })
            SheetRow(stringResource(R.string.choose_video), { videoSheet = false; onPickVideo() }, leading = { Icon(AppIcons.grid, null) })
        }
    }
    if (tagSheet) TagSheet(entry.tags, state.allTags.map { it.tag }, onAddTag, onRemoveTag) { tagSheet = false }
    if (placeSheet) PlaceSheet(entry.place.orEmpty(), state.recentPlaces, onPlace) { placeSheet = false }
    if (datePicker) {
        val dp = rememberDatePickerState(initialSelectedDateMillis = entry.zoned.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { datePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePicker = false
                    timePickerFor = dp.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } ?: entry.zoned.toLocalDate()
                }) { Text(stringResource(R.string.next), color = Brand.accent) }
            },
            dismissButton = { TextButton(onClick = { datePicker = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(dp) }
    }
    timePickerFor?.let { day ->
        val tp = rememberTimePickerState(entry.zoned.hour, entry.zoned.minute)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { timePickerFor = null },
            confirmButton = {
                TextButton(onClick = { onDateTime(day, LocalTime.of(tp.hour, tp.minute)); timePickerFor = null }) {
                    Text(stringResource(R.string.done), color = Brand.accent)
                }
            },
            dismissButton = { TextButton(onClick = { timePickerFor = null }) { Text(stringResource(R.string.cancel)) } },
            text = { TimePicker(tp) },
            containerColor = MaterialTheme.colorScheme.background,
        )
    }
}

@Composable
private fun MetaButton(onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        Modifier
            .heightIn(min = S.touchTarget)
            .clip(RoundedCornerShape(S.cornerRadius))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = S.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(S.xs),
    ) { content() }
}

@Composable
private fun AttachmentRow(a: Attachment, thumb: File?, inline: Boolean, onPlace: () -> Unit, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = S.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(S.md),
    ) {
        if (a.kind == MediaKind.Voice) {
            Box(Modifier.size(Dims.thumbnail).clip(RoundedCornerShape(S.sm)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                Icon(AppIcons.mic, null)
            }
        } else {
            Thumbnail(thumb, Dims.thumbnail)
        }
        Column(Modifier.weight(1f)) {
            val kind = stringResource(
                when (a.kind) {
                    MediaKind.Photo -> R.string.photo
                    MediaKind.Video -> R.string.video
                    MediaKind.Voice -> R.string.voice_note
                },
            )
            Text(kind + if (a.durationMs > 0) " · " + Formats.duration(a.durationMs) else "", style = MaterialTheme.typography.bodyMedium)
            Text(
                if (inline) stringResource(R.string.placed_inline) else stringResource(R.string.shown_at_top),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!inline) TextButton(onClick = onPlace) { Text(stringResource(R.string.place_here), color = Brand.accent) }
        IconButton(onClick = onRemove) { Icon(AppIcons.close, stringResource(R.string.remove_attachment)) }
    }
}

@Composable
fun FormatToolbar(onFormat: (Format) -> Unit, onPhoto: (() -> Unit)?, onVideo: (() -> Unit)?, onVoice: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().navigationBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
        // Formatting scrolls; Photo, Video and Voice note stay in view at the end.
        Row(
            Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = S.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The ones a diary uses most come first, so they are on screen without scrolling.
            val items: List<Triple<ImageVector, Int, Format>> = listOf(
                Triple(AppIcons.bold, R.string.fmt_bold, Format.Bold),
                Triple(AppIcons.italic, R.string.fmt_italic, Format.Italic),
                Triple(AppIcons.heading, R.string.fmt_heading, Format.Heading),
                Triple(AppIcons.listBullet, R.string.fmt_bullet, Format.Bullet),
                Triple(AppIcons.checklist, R.string.fmt_checklist, Format.Checklist),
                Triple(AppIcons.listNumbered, R.string.fmt_numbered, Format.Numbered),
                Triple(AppIcons.quote, R.string.fmt_quote, Format.Quote),
                Triple(AppIcons.strike, R.string.fmt_strike, Format.Strike),
                Triple(AppIcons.link, R.string.fmt_link, Format.Link),
                Triple(AppIcons.code, R.string.fmt_code, Format.Code),
            )
            items.forEach { (icon, label, f) -> IconButton(onClick = { onFormat(f) }) { Icon(icon, stringResource(label)) } }
        }
        if (onPhoto != null || onVideo != null || onVoice != null) {
            Box(Modifier.size(S.borderWidth, S.xl).background(MaterialTheme.colorScheme.outlineVariant))
        }
        if (onPhoto != null) IconButton(onClick = onPhoto) { Icon(AppIcons.image, stringResource(R.string.photo), tint = Brand.accent) }
        if (onVideo != null) IconButton(onClick = onVideo) { Icon(AppIcons.video, stringResource(R.string.video), tint = Brand.accent) }
        if (onVoice != null) IconButton(onClick = onVoice) { Icon(AppIcons.mic, stringResource(R.string.voice_note), tint = Brand.accent) }
    }
}

@Composable
fun TagSheet(current: List<String>, all: List<String>, onAdd: (String) -> Unit, onRemove: (String) -> Unit, onDismiss: () -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    // Closing the sheet keeps a tag that was typed but not yet confirmed.
    MimmiSheet({ onAdd(input); onDismiss() }, stringResource(R.string.tags)) {
        Column(Modifier.padding(horizontal = S.xl), verticalArrangement = Arrangement.spacedBy(S.md)) {
            if (current.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(S.xs), verticalArrangement = Arrangement.spacedBy(S.xs)) {
                    current.forEach { t -> TagChip(t, active = true, onClick = { onRemove(t) }, trailing = AppIcons.close) }
                }
            }
            OutlinedTextField(
                value = input,
                onValueChange = { v ->
                    // A space or comma finishes the tag, typed or pasted.
                    if (v.any { it.isWhitespace() || it == ',' }) {
                        onAdd(v)
                        input = ""
                    } else {
                        input = v
                    }
                },
                label = { Text(stringResource(R.string.add_tag)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
                keyboardActions = KeyboardActions(onDone = { onAdd(input); input = "" }),
                modifier = Modifier.fillMaxWidth(),
            )
            // Existing tags by prefix, most used first (DESIGN.md §8.3).
            val q = input.trim().trimStart('#').lowercase()
            val suggestions = all.filter { it !in current && it.startsWith(q) }.take(12)
            if (suggestions.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(S.xs), verticalArrangement = Arrangement.spacedBy(S.xs)) {
                    suggestions.forEach { t -> TagChip(t, onClick = { onAdd(t); input = "" }) }
                }
            }
        }
    }
}

@Composable
fun PlaceSheet(current: String, recent: List<String>, onSet: (String) -> Unit, onDismiss: () -> Unit) {
    var input by rememberSaveable { mutableStateOf(current) }
    MimmiSheet({ onSet(input); onDismiss() }, stringResource(R.string.place)) {
        Column(Modifier.padding(horizontal = S.xl), verticalArrangement = Arrangement.spacedBy(S.sm)) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text(stringResource(R.string.place_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, capitalization = KeyboardCapitalization.Words),
                keyboardActions = KeyboardActions(onDone = { onSet(input); onDismiss() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        recent.filter { it != input }.forEach { p -> SheetRow(p, { onSet(p); onDismiss() }, leading = { Icon(AppIcons.place, null) }) }
        if (current.isNotEmpty()) SheetRow(stringResource(R.string.remove_place), { onSet(""); onDismiss() }, leading = { Icon(AppIcons.close, null) })
    }
}
