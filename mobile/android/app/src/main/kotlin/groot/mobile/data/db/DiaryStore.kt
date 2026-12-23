package groot.mobile.data.db

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import groot.mobile.data.model.Entry
import groot.mobile.data.model.Journal
import groot.mobile.data.model.Markdown
import groot.mobile.data.model.MediaKind
import groot.mobile.data.model.Template
import groot.mobile.data.model.normalizeTag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class EntrySummary(
    val id: String,
    val journalId: String,
    val time: ZonedDateTime,
    val title: String,
    val preview: String,
    val tags: List<String>,
    val place: String?,
    /** A thumbnail to show: the first photo's or video's thumb blob id. */
    val thumbBlob: String?,
    val hasVoice: Boolean,
    val attachmentCount: Int,
)

data class MediaItem(
    val blobId: String,
    val entryId: String,
    val kind: MediaKind,
    val time: Long,
    val thumbBlob: String?,
    val durationMs: Long,
)

data class TagCount(val tag: String, val count: Int)

data class OutboxItem(val blobId: String, val isThumb: Boolean, val bytes: Long, val entryId: String?)

enum class RecordTable(val sql: String, val type: String) {
    Entries("entries", "entry"), Journals("journals", "journal"), Templates("templates", "template")
}

data class DirtyRecord(
    val table: RecordTable,
    val id: String,
    val json: String,
    val serverRev: Long,
    val deleted: Boolean,
    val blobIds: List<String>,
)

/** Every read and write of the local diary. [version] ticks on each change so screens can reload. */
class DiaryStore(private val helper: DiaryDb) {
    private val db: SQLiteDatabase get() = helper.writableDatabase
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.value = _version.value + 1
    }

    private inline fun <T> tx(block: SQLiteDatabase.() -> T): T {
        val d = db
        d.beginTransaction()
        try {
            val r = d.block()
            d.setTransactionSuccessful()
            return r
        } finally {
            d.endTransaction()
        }
    }

    private fun upsert(d: SQLiteDatabase, table: String, values: ContentValues, id: String) {
        if (d.update(table, values, "id = ?", arrayOf(id)) == 0) {
            values.put("id", id)
            d.insertOrThrow(table, null, values)
        }
    }

    // ---------- journals ----------

    fun journals(): List<Journal> = db.rawQuery("SELECT json FROM journals WHERE deleted = 0 ORDER BY ord, name", null).use { c ->
        c.map { Journal.fromJson(JSONObject(it.getString(0))) }
    }

    fun journal(id: String): Journal? = journals().firstOrNull { it.id == id }

    /** Entry counts per journal; entries in an unknown journal count toward the first one (DESIGN.md §3.1). */
    fun journalCounts(): Map<String, Int> {
        val js = journals()
        val known = js.map { it.id }.toSet()
        val raw = db.rawQuery("SELECT journal_id, COUNT(*) FROM entries WHERE deleted = 0 GROUP BY journal_id", null).use { c ->
            c.map { it.getString(0) to it.getInt(1) }
        }
        val out = mutableMapOf<String, Int>()
        for ((j, n) in raw) {
            val key = if (j in known) j else js.firstOrNull()?.id ?: continue
            out[key] = (out[key] ?: 0) + n
        }
        return out
    }

    fun saveJournal(j: Journal, dirty: Boolean = true, serverRev: Long? = null) {
        tx {
            val v = ContentValues().apply {
                put("name", j.name)
                put("color", j.color)
                put("ord", j.order)
                put("json", j.toJson().toString())
                put("dirty", if (dirty) 1 else 0)
                put("deleted", 0)
                serverRev?.let { put("server_rev", it) }
            }
            upsert(this, "journals", v, j.id)
        }
        notifyChanged()
    }

    /** Moves or deletes a journal's entries as ordinary edits, then tombstones it (DESIGN.md §3.1). */
    fun deleteJournal(id: String, moveTo: String?) {
        val first = journals().firstOrNull()?.id
        val ids = entryIdsInJournal(id, includeOrphans = id == first)
        for (eid in ids) {
            val e = entry(eid) ?: continue
            if (moveTo != null) saveEntry(e.copy(journal = moveTo)) else deleteEntry(eid)
        }
        markDeleted(RecordTable.Journals, id)
    }

    fun reorderJournals(ordered: List<String>) {
        val current = journals().associateBy { it.id }
        ordered.forEachIndexed { i, id ->
            val j = current[id] ?: return@forEachIndexed
            if (j.order != i) saveJournal(j.copy(order = i))
        }
    }

    private fun entryIdsInJournal(id: String, includeOrphans: Boolean): List<String> {
        val sql = if (includeOrphans) {
            "SELECT id FROM entries WHERE deleted = 0 AND (journal_id = ? OR journal_id NOT IN (SELECT id FROM journals WHERE deleted = 0 AND id != ?))"
        } else {
            "SELECT id FROM entries WHERE deleted = 0 AND journal_id = ?"
        }
        val args = if (includeOrphans) arrayOf(id, id) else arrayOf(id)
        return db.rawQuery(sql, args).use { c -> c.map { it.getString(0) } }
    }

    // ---------- entries ----------

    fun entry(id: String): Entry? =
        db.rawQuery("SELECT json FROM entries WHERE id = ? AND deleted = 0", arrayOf(id)).use { c ->
            if (c.moveToFirst()) Entry.fromJson(JSONObject(c.getString(0))) else null
        }

    fun saveEntry(e: Entry, dirty: Boolean = true, serverRev: Long? = null) {
        tx {
            val z = e.zoned
            val tags = e.tags.map(::normalizeTag).filter { it.isNotEmpty() }.distinct()
            val v = ContentValues().apply {
                put("journal_id", e.journal)
                put("created_at", e.createdAt.toInstant().toEpochMilli())
                put("local_date", z.toLocalDate().toString())
                put("month_day", z.format(MONTH_DAY))
                put("tz", e.tz)
                put("title", e.title)
                put("body", Markdown.strip(e.body))
                put("place", e.place)
                put("json", e.toJson().toString())
                put("dirty", if (dirty) 1 else 0)
                put("deleted", 0)
                serverRev?.let { put("server_rev", it) }
            }
            upsert(this, "entries", v, e.id)
            delete("entry_tags", "entry_id = ?", arrayOf(e.id))
            tags.forEach { t -> insert("entry_tags", null, ContentValues().apply { put("entry_id", e.id); put("tag", t) }) }
            delete("attachments", "entry_id = ?", arrayOf(e.id))
            e.attachments.forEach { a ->
                insertWithOnConflict(
                    "attachments", null,
                    ContentValues().apply {
                        put("blob_id", a.blob)
                        put("entry_id", e.id)
                        put("journal_id", e.journal)
                        put("kind", a.kind.wire)
                        put("created_at", e.createdAt.toInstant().toEpochMilli())
                        put("thumb_id", a.thumb)
                        put("duration_ms", a.durationMs)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE,
                )
            }
            indexFts(this, e.id, e.title, Markdown.strip(e.body), tags.joinToString(" "), e.place.orEmpty())
        }
        notifyChanged()
    }

    private fun indexFts(d: SQLiteDatabase, id: String, title: String, body: String, tags: String, place: String) {
        val rowid = d.rawQuery("SELECT rowid FROM entries WHERE id = ?", arrayOf(id)).use { if (it.moveToFirst()) it.getLong(0) else return }
        d.execSQL("DELETE FROM entries_fts WHERE docid = ?", arrayOf(rowid))
        d.execSQL("INSERT INTO entries_fts (docid, title, body, tags, place) VALUES (?, ?, ?, ?, ?)", arrayOf<Any>(rowid, title, body, tags, place))
    }

    private fun unindex(d: SQLiteDatabase, table: RecordTable, id: String) {
        if (table != RecordTable.Entries) return
        val rowid = d.rawQuery("SELECT rowid FROM entries WHERE id = ?", arrayOf(id)).use { if (it.moveToFirst()) it.getLong(0) else return }
        d.execSQL("DELETE FROM entries_fts WHERE docid = ?", arrayOf(rowid))
        d.delete("entry_tags", "entry_id = ?", arrayOf(id))
        d.delete("attachments", "entry_id = ?", arrayOf(id))
    }

    fun deleteEntry(id: String) = markDeleted(RecordTable.Entries, id)

    /** A record never sent to the server is removed outright; otherwise it becomes a dirty tombstone. */
    fun markDeleted(table: RecordTable, id: String) {
        tx {
            val rev = rawQuery("SELECT server_rev FROM ${table.sql} WHERE id = ?", arrayOf(id)).use { if (it.moveToFirst()) it.getLong(0) else return@tx }
            val blobs = if (table == RecordTable.Entries) entry(id)?.blobIds().orEmpty() else emptyList()
            unindex(this, table, id)
            if (rev == 0L) {
                delete(table.sql, "id = ?", arrayOf(id))
            } else {
                update(table.sql, ContentValues().apply { put("deleted", 1); put("dirty", 1) }, "id = ?", arrayOf(id))
            }
            if (table == RecordTable.Entries) dropOutbox(this, id, blobs)
        }
        notifyChanged()
    }

    /** Forgets a deleted entry's uploads, except files that another entry (a conflicted copy) also holds. */
    private fun dropOutbox(d: SQLiteDatabase, entryId: String, blobs: List<String>) {
        val unused = "NOT EXISTS (SELECT 1 FROM entries e WHERE e.deleted = 0 AND instr(e.json, outbox.blob_id) > 0)"
        d.delete("outbox", "entry_id = ? AND $unused", arrayOf(entryId))
        blobs.forEach { d.delete("outbox", "blob_id = ? AND $unused", arrayOf(it)) }
    }

    data class Filter(
        val journal: String? = null,
        val tag: String? = null,
        val from: LocalDate? = null,
        val to: LocalDate? = null,
        val date: LocalDate? = null,
        val limit: Int = 5000,
    )

    private fun where(f: Filter, args: MutableList<String>): String {
        val w = mutableListOf("e.deleted = 0")
        if (f.journal != null) {
            val first = journals().firstOrNull()?.id
            if (f.journal == first) {
                w += "(e.journal_id = ? OR e.journal_id NOT IN (SELECT id FROM journals WHERE deleted = 0))"
            } else {
                w += "e.journal_id = ?"
            }
            args += f.journal
        }
        if (f.tag != null) {
            w += "e.id IN (SELECT entry_id FROM entry_tags WHERE tag = ?)"
            args += f.tag
        }
        f.from?.let { w += "e.local_date >= ?"; args += it.toString() }
        f.to?.let { w += "e.local_date <= ?"; args += it.toString() }
        f.date?.let { w += "e.local_date = ?"; args += it.toString() }
        return w.joinToString(" AND ")
    }

    fun entries(f: Filter = Filter()): List<EntrySummary> {
        val args = mutableListOf<String>()
        val sql = "SELECT e.json FROM entries e WHERE ${where(f, args)} ORDER BY e.created_at DESC LIMIT ${f.limit}"
        return db.rawQuery(sql, args.toTypedArray()).use { c -> c.map { summary(Entry.fromJson(JSONObject(it.getString(0)))) } }
    }

    /** Full-text search (FTS4 with prefix matching on every word), combinable with the filter (B5). */
    fun search(query: String, f: Filter = Filter()): List<EntrySummary> {
        val words = query.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return if (f.tag != null || f.from != null || f.to != null || f.journal != null) entries(f) else emptyList()
        val match = words.joinToString(" ") { "$it*" }
        val args = mutableListOf(match)
        val sql = """SELECT e.json FROM entries e JOIN entries_fts ON entries_fts.docid = e.rowid
            WHERE entries_fts MATCH ? AND ${where(f, args)} ORDER BY e.created_at DESC LIMIT 500"""
        return db.rawQuery(sql, args.toTypedArray()).use { c -> c.map { summary(Entry.fromJson(JSONObject(it.getString(0)))) } }
    }

    fun summary(e: Entry): EntrySummary {
        val visual = e.attachments.firstOrNull { it.kind != MediaKind.Voice && it.thumb != null }
        return EntrySummary(
            id = e.id,
            journalId = e.journal,
            time = e.zoned,
            title = e.title,
            preview = Markdown.preview(e.text),
            tags = e.tags,
            place = e.place,
            thumbBlob = visual?.thumb,
            hasVoice = e.attachments.any { it.kind == MediaKind.Voice },
            attachmentCount = e.attachments.size,
        )
    }

    fun daysWithEntries(month: YearMonth, journal: String?): Set<LocalDate> {
        val args = mutableListOf<String>()
        val f = Filter(journal = journal, from = month.atDay(1), to = month.atEndOfMonth())
        val sql = "SELECT DISTINCT e.local_date FROM entries e WHERE ${where(f, args)}"
        return db.rawQuery(sql, args.toTypedArray()).use { c -> c.map { LocalDate.parse(it.getString(0)) }.toSet() }
    }

    /** Entries from this day in earlier years (B6). */
    fun lookingBack(today: LocalDate, journal: String?): List<EntrySummary> {
        val args = mutableListOf<String>()
        val w = where(Filter(journal = journal), args)
        args += today.format(MONTH_DAY)
        args += today.withDayOfMonth(1).withMonth(1).toString()
        val sql = "SELECT e.json FROM entries e WHERE $w AND e.month_day = ? AND e.local_date < ? ORDER BY e.created_at DESC LIMIT 20"
        return db.rawQuery(sql, args.toTypedArray()).use { c -> c.map { summary(Entry.fromJson(JSONObject(it.getString(0)))) } }
    }

    fun tags(journal: String? = null): List<TagCount> {
        val args = mutableListOf<String>()
        val sql = """SELECT t.tag, COUNT(*) AS n FROM entry_tags t JOIN entries e ON e.id = t.entry_id
            WHERE ${where(Filter(journal = journal), args)} GROUP BY t.tag ORDER BY n DESC, t.tag"""
        return db.rawQuery(sql, args.toTypedArray()).use { c -> c.map { TagCount(it.getString(0), it.getInt(1)) } }
    }

    /** Rewrites every entry carrying [old]; [new] null deletes the tag. */
    fun renameTag(old: String, new: String?) {
        val target = new?.let(::normalizeTag)?.takeIf { it.isNotEmpty() }
        val ids = db.rawQuery("SELECT entry_id FROM entry_tags WHERE tag = ?", arrayOf(old)).use { c -> c.map { it.getString(0) } }
        for (id in ids) {
            val e = entry(id) ?: continue
            val tags = e.tags.map(::normalizeTag).flatMap { if (it == old) listOfNotNull(target) else listOf(it) }.distinct()
            saveEntry(e.copy(tags = tags))
        }
    }

    fun media(kind: MediaKind?, journal: String?): List<MediaItem> {
        val args = mutableListOf<String>()
        val w = mutableListOf("e.deleted = 0")
        if (kind != null) { w += "a.kind = ?"; args += kind.wire }
        val jw = if (journal != null) {
            val inner = mutableListOf<String>()
            val s = where(Filter(journal = journal), inner)
            args += inner
            " AND $s"
        } else ""
        val sql = """SELECT a.blob_id, a.entry_id, a.kind, a.created_at, a.thumb_id, a.duration_ms FROM attachments a
            JOIN entries e ON e.id = a.entry_id WHERE ${w.joinToString(" AND ")}$jw ORDER BY a.created_at DESC"""
        return db.rawQuery(sql, args.toTypedArray()).use { c ->
            c.map { MediaItem(it.getString(0), it.getString(1), MediaKind.of(it.getString(2)), it.getLong(3), it.getStringOrNull(4), it.getLong(5)) }
        }
    }

    /** The journal of the most recently created entry (J4, from "All entries"). */
    fun lastJournalUsed(): String? =
        db.rawQuery("SELECT journal_id FROM entries WHERE deleted = 0 ORDER BY created_at DESC LIMIT 1", null).use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    fun recentPlaces(limit: Int = 8): List<String> =
        db.rawQuery(
            "SELECT place, MAX(created_at) AS t FROM entries WHERE deleted = 0 AND place IS NOT NULL AND place != '' GROUP BY place ORDER BY t DESC LIMIT $limit",
            null,
        ).use { c -> c.map { it.getString(0) } }

    fun entryCount(): Int = db.rawQuery("SELECT COUNT(*) FROM entries WHERE deleted = 0", null).use { it.moveToFirst(); it.getInt(0) }

    /** Every entry, oldest first (export, re-indexing). */
    fun allEntries(): List<Entry> = db.rawQuery("SELECT json FROM entries WHERE deleted = 0 ORDER BY created_at", null).use { c ->
        c.map { Entry.fromJson(JSONObject(it.getString(0))) }
    }

    // ---------- templates ----------

    fun templates(): List<Template> = db.rawQuery("SELECT json FROM templates WHERE deleted = 0 ORDER BY ord, name", null).use { c ->
        c.map { Template.fromJson(JSONObject(it.getString(0))) }
    }

    fun template(id: String): Template? = templates().firstOrNull { it.id == id }

    fun saveTemplate(t: Template, dirty: Boolean = true, serverRev: Long? = null) {
        tx {
            val v = ContentValues().apply {
                put("name", t.name)
                put("ord", t.order)
                put("json", t.toJson().toString())
                put("dirty", if (dirty) 1 else 0)
                put("deleted", 0)
                serverRev?.let { put("server_rev", it) }
            }
            upsert(this, "templates", v, t.id)
        }
        notifyChanged()
    }

    fun deleteTemplate(id: String) = markDeleted(RecordTable.Templates, id)

    // ---------- sync support ----------

    fun dirtyRecords(): List<DirtyRecord> = RecordTable.entries.flatMap { t ->
        db.rawQuery("SELECT id, json, server_rev, deleted FROM ${t.sql} WHERE dirty = 1", null).use { c ->
            c.map {
                val json = it.getString(1)
                val blobs = if (t == RecordTable.Entries) Entry.fromJson(JSONObject(json)).blobIds() else emptyList()
                DirtyRecord(t, it.getString(0), json, it.getLong(2), it.getInt(3) == 1, blobs)
            }
        }
    }.sortedBy { it.table != RecordTable.Journals } // journals first, so entries never arrive before their journal

    fun dirtyCount(): Int = RecordTable.entries.sumOf { t ->
        db.rawQuery("SELECT COUNT(*) FROM ${t.sql} WHERE dirty = 1", null).use { it.moveToFirst(); it.getInt(0) }
    }

    /** Clears dirty only if the row was not edited again since [json] was read. */
    fun markSynced(r: DirtyRecord, rev: Long) {
        tx {
            if (r.deleted) {
                delete(r.table.sql, "id = ? AND deleted = 1", arrayOf(r.id))
            } else {
                update(r.table.sql, ContentValues().apply { put("server_rev", rev); put("dirty", 0) }, "id = ? AND json = ?", arrayOf(r.id, r.json))
                update(r.table.sql, ContentValues().apply { put("server_rev", rev) }, "id = ?", arrayOf(r.id))
            }
        }
    }

    fun setServerRev(table: RecordTable, id: String, rev: Long) {
        db.update(table.sql, ContentValues().apply { put("server_rev", rev) }, "id = ?", arrayOf(id))
    }

    fun localState(id: String): Pair<RecordTable, Boolean>? {
        for (t in RecordTable.entries) {
            db.rawQuery("SELECT dirty FROM ${t.sql} WHERE id = ?", arrayOf(id)).use { if (it.moveToFirst()) return t to (it.getInt(0) == 1) }
        }
        return null
    }

    /** A record from the server; never overwrites a local edit that has not been pushed yet. */
    fun applyRemote(json: JSONObject, rev: Long): Boolean {
        val id = json.optString("id")
        if (localState(id)?.second == true) return false
        when (json.optString("type")) {
            "entry" -> saveEntry(Entry.fromJson(json), dirty = false, serverRev = rev)
            "journal" -> saveJournal(Journal.fromJson(json), dirty = false, serverRev = rev)
            "template" -> saveTemplate(Template.fromJson(json), dirty = false, serverRev = rev)
            else -> return false
        }
        return true
    }

    fun applyRemoteDelete(id: String): Entry? {
        val (table, dirty) = localState(id) ?: return null
        if (dirty) return null
        val e = if (table == RecordTable.Entries) entry(id) else null
        val blobs = e?.blobIds().orEmpty()
        tx {
            unindex(this, table, id)
            delete(table.sql, "id = ?", arrayOf(id))
            if (table == RecordTable.Entries) dropOutbox(this, id, blobs)
        }
        notifyChanged()
        return e
    }

    /** Whether any entry holds this file, as an original, a thumbnail or a display copy. */
    fun isBlobReferenced(blobId: String): Boolean =
        db.rawQuery("SELECT 1 FROM entries WHERE deleted = 0 AND instr(json, ?) > 0 LIMIT 1", arrayOf(blobId)).use { it.moveToFirst() }

    fun getState(k: String): String? = db.rawQuery("SELECT v FROM sync_state WHERE k = ?", arrayOf(k)).use { if (it.moveToFirst()) it.getStringOrNull(0) else null }

    fun setState(k: String, v: String?) {
        db.insertWithOnConflict("sync_state", null, ContentValues().apply { put("k", k); put("v", v) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun addOutbox(item: OutboxItem) {
        db.insertWithOnConflict(
            "outbox", null,
            ContentValues().apply {
                put("blob_id", item.blobId)
                put("is_thumb", if (item.isThumb) 1 else 0)
                put("bytes", item.bytes)
                put("entry_id", item.entryId)
            },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
        notifyChanged()
    }

    fun outbox(): List<OutboxItem> = db.rawQuery("SELECT blob_id, is_thumb, bytes, entry_id FROM outbox ORDER BY is_thumb DESC, bytes", null).use { c ->
        c.map { OutboxItem(it.getString(0), it.getInt(1) == 1, it.getLong(2), it.getStringOrNull(3)) }
    }

    fun removeOutbox(blobId: String) {
        db.delete("outbox", "blob_id = ?", arrayOf(blobId))
        notifyChanged()
    }

    /** Records and files still to send (S5). */
    fun pendingCount(): Int = dirtyCount() + db.rawQuery("SELECT COUNT(*) FROM outbox", null).use { it.moveToFirst(); it.getInt(0) }

    /** All thumbnail blobs referenced by entries: id to key. */
    fun thumbKeys(): List<Pair<String, String>> = allEntries().flatMap { e ->
        e.attachments.flatMap { a -> listOfNotNull(a.thumb?.let { t -> a.thumbKey?.let { t to it } }) }
    }

    fun wipe() {
        tx {
            listOf("journals", "entries", "entry_tags", "templates", "attachments", "outbox", "entries_fts", "sync_state").forEach { delete(it, null, null) }
        }
        notifyChanged()
    }

    companion object {
        val MONTH_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd")
    }
}

internal inline fun <T> Cursor.map(f: (Cursor) -> T): List<T> {
    val out = ArrayList<T>(count.coerceAtLeast(0))
    while (moveToNext()) out += f(this)
    return out
}

internal fun Cursor.getStringOrNull(i: Int): String? = if (isNull(i)) null else getString(i)
