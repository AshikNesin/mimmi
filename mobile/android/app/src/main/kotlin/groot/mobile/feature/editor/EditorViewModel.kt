package groot.mobile.feature.editor

import android.net.Uri
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import groot.mobile.data.DiaryRepository
import groot.mobile.data.db.TagCount
import groot.mobile.data.markdown.Edit
import groot.mobile.data.markdown.LineStyle
import groot.mobile.data.markdown.MarkdownEdit
import groot.mobile.data.markdown.Prompts
import groot.mobile.data.model.Attachment
import groot.mobile.data.model.Entry
import groot.mobile.data.model.Journal
import groot.mobile.data.model.MediaKind
import groot.mobile.data.model.normalizeTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

enum class Format { Bold, Italic, Strike, Heading, Bullet, Numbered, Checklist, Quote, Link, Code }

data class EditorState(
    val loaded: Boolean = false,
    val isNew: Boolean = true,
    val entry: Entry? = null,
    val text: TextFieldValue = TextFieldValue(""),
    val journals: List<Journal> = emptyList(),
    val counts: Map<String, Int> = emptyMap(),
    val allTags: List<TagCount> = emptyList(),
    val recentPlaces: List<String> = emptyList(),
    val importing: Int = 0,
    val importFailed: Boolean = false,
    val changed: Boolean = false,
    val closed: Boolean = false,
) {
    val journal: Journal? get() = entry?.let { e -> journals.firstOrNull { it.id == e.journal } ?: journals.firstOrNull() }
}

/**
 * The editor edits Markdown source (DESIGN.md §8.2). The draft is written to the local database on every
 * change (E7), so killing the app loses nothing; Done saves and returns at once.
 */
class EditorViewModel(
    private val repo: DiaryRepository,
    private val entryId: String?,
    private val templateId: String?,
    private val prompt: String?,
    private val date: String?,
) : ViewModel() {
    private val _state = MutableStateFlow(EditorState())
    val state: StateFlow<EditorState> = _state.asStateFlow()
    private var draftJob: Job? = null

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { load() }
            _state.value = loaded
        }
    }

    private fun load(): EditorState {
        val store = repo.store
        val draft = store.getState(DRAFT_KEY)?.let { runCatching { Entry.fromJson(JSONObject(it)) }.getOrNull() }
        val existing = entryId?.let { store.entry(it) }
        val entry: Entry
        var changed = false
        if (draft != null && (entryId == null || draft.id == entryId)) {
            // A draft that survived the app being killed (E7).
            entry = draft
            changed = true
        } else if (existing != null) {
            entry = existing
        } else {
            val template = templateId?.let { store.template(it) }
            val journal = template?.journal?.takeIf { j -> store.journals().any { it.id == j } } ?: repo.journalForNewEntry()
            val now = date?.let { runCatching { LocalDate.parse(it).atTime(LocalTime.now()).atZone(ZoneId.systemDefault()) }.getOrNull() } ?: ZonedDateTime.now()
            entry = Entry.blank(journal, now).copy(
                text = when {
                    template != null -> template.text
                    prompt != null -> Prompts.draftText(prompt)
                    else -> ""
                },
                tags = template?.tags.orEmpty(),
            )
        }
        return EditorState(
            loaded = true,
            isNew = existing == null,
            entry = entry,
            text = TextFieldValue(entry.text, TextRange(entry.text.length)),
            journals = store.journals(),
            counts = store.journalCounts(),
            allTags = store.tags(),
            recentPlaces = store.recentPlaces(),
            changed = changed,
        )
    }

    private fun mutate(f: (Entry) -> Entry) {
        _state.update { s -> s.entry?.let { s.copy(entry = f(it), changed = true) } ?: s }
        scheduleDraft()
    }

    private fun scheduleDraft() {
        draftJob?.cancel()
        draftJob = viewModelScope.launch(Dispatchers.IO) {
            delay(400)
            val e = currentEntry() ?: return@launch
            repo.store.setState(DRAFT_KEY, e.toJson().toString())
        }
    }

    private fun currentEntry(): Entry? = _state.value.entry?.copy(text = _state.value.text.text)

    fun onText(v: TextFieldValue) {
        val old = _state.value.text
        val continued = if (v.text != old.text) {
            MarkdownEdit.continueList(old.text, Edit(v.text, v.selection.start, v.selection.end))
        } else null
        val next = continued?.let { TextFieldValue(it.text, TextRange(it.start, it.end)) } ?: v
        _state.update { it.copy(text = next, changed = it.changed || next.text != old.text) }
        if (next.text != old.text) scheduleDraft()
    }

    fun format(f: Format) {
        val v = _state.value.text
        val sel = v.selection
        val e = Edit(v.text, minOf(sel.start, sel.end), maxOf(sel.start, sel.end))
        val r = when (f) {
            Format.Bold -> MarkdownEdit.toggleInline(e, "**")
            Format.Italic -> MarkdownEdit.toggleInline(e, "_")
            Format.Strike -> MarkdownEdit.toggleInline(e, "~~")
            Format.Code -> MarkdownEdit.toggleInline(e, "`")
            Format.Heading -> MarkdownEdit.cycleHeading(e)
            Format.Bullet -> MarkdownEdit.toggleLine(e, LineStyle.Bullet)
            Format.Numbered -> MarkdownEdit.toggleLine(e, LineStyle.Numbered)
            Format.Checklist -> MarkdownEdit.toggleLine(e, LineStyle.Checklist)
            Format.Quote -> MarkdownEdit.toggleLine(e, LineStyle.Quote)
            Format.Link -> MarkdownEdit.link(e)
        }
        onText(TextFieldValue(r.text, TextRange(r.start, r.end)))
    }

    fun setJournal(id: String) = mutate { it.copy(journal = id) }

    fun setDateTime(date: LocalDate, time: LocalTime) = mutate { e ->
        val zone = runCatching { ZoneId.of(e.tz) }.getOrDefault(ZoneId.systemDefault())
        val z = date.atTime(time).atZone(zone)
        e.copy(createdAt = z.toOffsetDateTime(), tz = zone.id)
    }

    fun addTag(raw: String) {
        val t = normalizeTag(raw)
        if (t.isEmpty()) return
        mutate { if (t in it.tags) it else it.copy(tags = it.tags + t) }
    }

    fun removeTag(t: String) = mutate { it.copy(tags = it.tags - t) }

    fun setPlace(p: String) = mutate { it.copy(place = p.trim().ifEmpty { null }) }

    fun addMedia(uri: Uri?, file: File?, kind: MediaKind, mime: String? = null) {
        val e = _state.value.entry ?: return
        _state.update { it.copy(importing = it.importing + 1, importFailed = false) }
        viewModelScope.launch {
            val a = runCatching { repo.importMedia(e.id, uri, file, kind, mime) }.getOrNull()
            _state.update { it.copy(importing = it.importing - 1, importFailed = a == null || it.importFailed) }
            if (a != null) mutate { it.copy(attachments = it.attachments + a) }
        }
    }

    fun removeAttachment(a: Attachment) {
        mutate { e ->
            e.copy(attachments = e.attachments.filterNot { it.blob == a.blob })
        }
        val t = _state.value.text.text.replace(Regex("""!\[[^\]]*]\(mimmi:${a.blob}\)\n?"""), "")
        _state.update { it.copy(text = TextFieldValue(t, TextRange(t.length.coerceAtMost(it.text.selection.start)))) }
        if (_state.value.isNew) repo.discardAttachment(a)
    }

    /** W4: inserts the attachment's reference at the cursor. */
    fun placeHere(a: Attachment) {
        val v = _state.value.text
        val r = MarkdownEdit.insertBlock(Edit(v.text, v.selection.min, v.selection.max), "![](mimmi:${a.blob})")
        onText(TextFieldValue(r.text, TextRange(r.start)))
    }

    /** Done: save and return at once; upload happens behind it. An empty new entry is simply dropped. */
    fun done() {
        val e = currentEntry() ?: return
        val empty = e.text.isBlank() && e.attachments.isEmpty()
        draftJob?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            if (empty) {
                if (!_state.value.isNew) repo.deleteEntry(e.id)
            } else if (_state.value.changed || _state.value.isNew) {
                repo.saveEntry(e.copy(editedAt = ZonedDateTime.now().toOffsetDateTime(), tags = e.tags.distinct()))
            }
            repo.store.setState(DRAFT_KEY, null)
        }
        _state.update { it.copy(closed = true) }
    }

    fun discard() {
        draftJob?.cancel()
        val s = _state.value
        viewModelScope.launch(Dispatchers.IO) {
            if (s.isNew) s.entry?.attachments?.forEach { repo.discardAttachment(it) }
            repo.store.setState(DRAFT_KEY, null)
        }
        _state.update { it.copy(closed = true) }
    }

    companion object {
        const val DRAFT_KEY = "draft"
    }
}
