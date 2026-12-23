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
import groot.mobile.data.model.newId
import groot.mobile.data.model.splitTags
import groot.mobile.data.sync.SyncEngine
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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

    /** Each saved entry keeps its own draft, apart from the one for a new entry, so neither can replace the other. */
    private val draftKey = entryId?.let { "$DRAFT_KEY:$it" } ?: DRAFT_KEY

    /** The saved entry as it was when editing began; Done compares the stored one with it to spot a change from elsewhere. */
    private var base: Entry? = null
    private var legacy = false

    /** Files still being copied, resized and encrypted. Only touched on the main thread. */
    private val imports = mutableListOf<Deferred<Attachment?>>()

    init {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { load() }
            _state.value = loaded
        }
    }

    private fun load(): EditorState {
        val store = repo.store
        fun read(key: String) = store.getState(key)?.let { runCatching { JSONObject(it) }.getOrNull() }
        // Versions before per-entry drafts kept every draft under the one key; one left there for this entry still counts.
        val draftJson = read(draftKey) ?: read(DRAFT_KEY)?.takeIf { it.optString("id") == entryId }?.also { legacy = true }
        // Taken out before parsing, so the remembered original never travels inside the entry itself.
        val draftBase = draftJson?.optJSONObject(BASE)?.let { runCatching { Entry.fromJson(it) }.getOrNull() }
        draftJson?.remove(BASE)
        val draft = draftJson?.let { runCatching { Entry.fromJson(it) }.getOrNull() }
        val existing = entryId?.let { store.entry(it) }
        val entry: Entry
        var changed = false
        if (draft != null && (entryId == null || draft.id == entryId)) {
            // A draft that survived the app being killed (E7).
            entry = draft
            changed = true
            base = draftBase ?: store.entry(draft.id)
        } else if (existing != null) {
            base = existing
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
            // A restored draft can be of an entry that is already saved, even when no id was asked for.
            isNew = store.entry(entry.id) == null,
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
        // A photo that finishes importing after Done or Discard must not bring the draft back.
        if (_state.value.closed) return
        draftJob?.cancel()
        draftJob = viewModelScope.launch(Dispatchers.IO) {
            delay(400)
            val e = currentEntry() ?: return@launch
            repo.store.setState(draftKey, e.toJson().apply { base?.let { put(BASE, it.toJson()) } }.toString())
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

    /** Adds every tag in [raw]: "walks, sea" is two tags, and a stray comma or '#' never ends up in one. */
    fun addTag(raw: String) {
        val new = splitTags(raw).filter { it !in _state.value.entry?.tags.orEmpty() }
        if (new.isEmpty()) return
        mutate { it.copy(tags = (it.tags + new).distinct()) }
    }

    fun removeTag(t: String) = mutate { it.copy(tags = it.tags - t) }

    fun setPlace(p: String) = mutate { it.copy(place = p.trim().ifEmpty { null }) }

    fun addMedia(uri: Uri?, file: File?, kind: MediaKind, mime: String? = null) {
        val e = _state.value.entry ?: return
        if (_state.value.closed) return
        _state.update { it.copy(importing = it.importing + 1, importFailed = false) }
        // Not cancelled when the screen closes: Done hands an unfinished import to [attachLate].
        val import = viewModelScope.async(NonCancellable) { runCatching { repo.importMedia(e.id, uri, file, kind, mime) }.getOrNull() }
        imports += import
        viewModelScope.launch {
            val a = import.await()
            imports -= import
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

    /**
     * Done: save and return at once; upload happens behind it, and so does the rest of an import still running.
     * An empty new entry is simply dropped.
     */
    fun done() {
        val s = _state.value
        if (s.closed) return
        val e = currentEntry() ?: return
        val late = imports.toList()
        val empty = e.text.isBlank() && e.attachments.isEmpty()
        _state.update { it.copy(closed = true) }
        // A new entry with nothing in it but a photo that is not ready: [attachLate] saves it once there is something to save.
        val waits = empty && s.isNew && late.isNotEmpty()
        finish(then = { if (late.isNotEmpty()) attachLate(e, late, create = waits) }) {
            if (waits) return@finish
            // Another device changed this entry while it was open here: nothing is lost (S6). This edit is saved,
            // and the other one is kept beside it as a conflicted copy, the same as when two saves meet at the server.
            val stored = repo.store.entry(e.id)
            val theirs = stored?.takeIf { now -> base?.let { differs(now, it) } == true && differs(now, e) }
            if (empty && late.isEmpty()) {
                if (!s.isNew && theirs == null) repo.deleteEntry(e.id)
            } else if (s.changed || s.isNew) {
                theirs?.let { repo.saveEntry(it.copy(id = newId(), tags = (it.tags + SyncEngine.CONFLICT_TAG).distinct())) }
                repo.saveEntry(e.copy(editedAt = ZonedDateTime.now().toOffsetDateTime(), tags = e.tags.distinct()))
            }
        }
    }

    /** Adds files that finished importing after Done to the entry, as it is by then; [create] saves [e] with them. */
    private suspend fun attachLate(e: Entry, late: List<Deferred<Attachment?>>, create: Boolean) {
        val got = late.awaitAll()
        val ready = got.filterNotNull()
        val target = if (create) e.copy(tags = e.tags.distinct()) else repo.store.entry(e.id)
        if (target == null) {
            ready.forEach { repo.discardAttachment(it) } // deleted in the meantime
            return
        }
        if (ready.isNotEmpty()) {
            repo.saveEntry(target.copy(attachments = target.attachments + ready, editedAt = ZonedDateTime.now().toOffsetDateTime()))
        }
        if (null in got) repo.reportImportFailed()
    }

    fun discard() {
        val s = _state.value
        if (s.closed) return
        val late = imports.toList()
        _state.update { it.copy(closed = true) }
        finish(then = { late.awaitAll().filterNotNull().forEach { repo.discardAttachment(it) } }) {
            if (s.isNew) s.entry?.attachments?.forEach { repo.discardAttachment(it) }
        }
    }

    /**
     * Runs the last write and clears the draft. The screen closes at once, which cancels [viewModelScope], so this
     * must not be cancellable; and a draft write already under way has to land first, or it would outlive the
     * entry and come back as the next new entry. [then] runs last, once the draft is gone.
     */
    private fun finish(then: suspend () -> Unit, write: () -> Unit) {
        val pending = draftJob
        pending?.cancel()
        viewModelScope.launch(Dispatchers.IO + NonCancellable) {
            pending?.join()
            write()
            repo.store.setState(draftKey, null)
            if (legacy) repo.store.setState(DRAFT_KEY, null)
            then()
        }
    }

    private fun differs(a: Entry, b: Entry): Boolean =
        a.text != b.text || a.tags != b.tags || a.place != b.place || a.journal != b.journal ||
            !a.createdAt.isEqual(b.createdAt) || a.attachments.map { it.blob } != b.attachments.map { it.blob }

    companion object {
        const val DRAFT_KEY = "draft"
        private const val BASE = "draft_base"
    }
}
