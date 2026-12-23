package groot.mobile.data.sync

import groot.mobile.data.api.DiaryApi
import groot.mobile.data.api.HttpException
import groot.mobile.data.api.WriteResult
import groot.mobile.data.crypto.BlobCipher
import groot.mobile.data.crypto.DecryptionException
import groot.mobile.data.crypto.RecordCipher
import groot.mobile.data.db.DiaryStore
import groot.mobile.data.db.DirtyRecord
import groot.mobile.data.db.RecordTable
import groot.mobile.data.media.MediaFiles
import groot.mobile.data.model.Entry
import groot.mobile.data.model.newId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Base64

data class SyncStatus(
    val running: Boolean = false,
    val lastSyncAt: Long? = null,
    val pending: Int = 0,
    val error: SyncError? = null,
    /** Records that failed authentication and were skipped (tampered, or from another key). */
    val undecryptable: Int = 0,
)

enum class SyncError { Offline, Unauthorized, Server, NotSetUp }

/**
 * Single-flight sync (DESIGN.md §6): push records, pull changes, push blobs, pull thumbnails, free phone space.
 * Local first: nothing here blocks a save, and every step is safe to repeat.
 */
class SyncEngine(
    private val store: DiaryStore,
    private val cipher: () -> RecordCipher?,
    private val api: () -> DiaryApi?,
    private val files: MediaFiles,
    /** Whether full-size media may upload now (Wi-Fi only by default, S3). */
    private val mediaAllowed: () -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
    /** Bytes of full-size files to keep on the phone, or null for no limit. */
    private val mediaLimit: () -> Long? = { null },
) {
    private val mutex = Mutex()
    private val _status = MutableStateFlow(SyncStatus(lastSyncAt = store.getState(LAST_SYNC)?.toLongOrNull()))
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val b64 = Base64.getEncoder()
    private val unb64 = Base64.getDecoder()

    fun refreshPending() {
        _status.value = _status.value.copy(pending = store.pendingCount())
    }

    /** Runs one sync unless one is already running. Returns true when it completed without error. */
    suspend fun sync(): Boolean {
        if (!mutex.tryLock()) return false
        try {
            return withContext(Dispatchers.IO) { runOnce() }
        } finally {
            mutex.unlock()
        }
    }

    private fun runOnce(): Boolean {
        val c = cipher()
        val a = api()
        if (c == null || a == null) {
            _status.value = _status.value.copy(error = SyncError.NotSetUp)
            return false
        }
        _status.value = _status.value.copy(running = true)
        var undecryptable = 0
        val error: SyncError? = try {
            pushRecords(c, a)
            undecryptable = pull(c, a)
            pushBlobs(a)
            pullThumbnails(a)
            trimMedia(a)
            null
        } catch (e: HttpException) {
            if (e.code == 401) SyncError.Unauthorized else SyncError.Server
        } catch (e: IOException) {
            SyncError.Offline
        } catch (e: Exception) {
            // An answer that is not Mimmi's (a Wi-Fi sign-in page answering 200 with HTML, say) fails to parse.
            // It must end this run like any other server error, not crash the app or leave "Syncing…" stuck.
            SyncError.Server
        }
        val at = if (error == null) now().also { store.setState(LAST_SYNC, it.toString()) } else _status.value.lastSyncAt
        _status.value = SyncStatus(
            running = false,
            lastSyncAt = at,
            pending = store.pendingCount(),
            error = error,
            undecryptable = if (error == null) undecryptable else _status.value.undecryptable,
        )
        return error == null
    }

    // 1. Push records.
    internal fun pushRecords(c: RecordCipher, a: DiaryApi) {
        // A conflict can create a new record (the server's copy); push it in this same pass.
        val seen = HashSet<String>()
        repeat(3) {
            val batch = store.dirtyRecords().filter { seen.add(it.table.name + it.id) }
            if (batch.isEmpty()) return
            for (r in batch) pushOne(c, a, r, attempts = 3)
        }
    }

    private fun pushOne(c: RecordCipher, a: DiaryApi, r: DirtyRecord, attempts: Int) {
        if (attempts == 0) return
        val result = if (r.deleted) {
            a.deleteRecord(r.id, r.serverRev)
        } else {
            a.putRecord(r.id, r.serverRev, c.encryptRecord(r.id, r.json), r.blobIds)
        }
        when (result) {
            is WriteResult.Ok -> store.markSynced(r, result.rev)
            is WriteResult.Conflict -> resolve(c, a, r, result, attempts)
        }
    }

    /**
     * Two devices wrote the same record. Text is never lost (S6): the local edit wins, and for entries whose
     * content differs the server's version is kept as a separate entry tagged `conflicted-copy`.
     */
    private fun resolve(c: RecordCipher, a: DiaryApi, r: DirtyRecord, conflict: WriteResult.Conflict, attempts: Int) {
        val serverJson = conflict.data?.let { runCatching { JSONObject(c.decryptRecord(r.id, it)) }.getOrNull() }
        if (r.deleted) {
            if (conflict.deleted || serverJson == null) {
                store.markSynced(r, conflict.rev)
            } else if (r.table == RecordTable.Entries) {
                // Deleted here, edited elsewhere: keep the edit.
                store.applyRemote(serverJson.also { store.markSynced(r, conflict.rev) }, conflict.rev)
            } else {
                pushOne(c, a, r.copy(serverRev = conflict.rev), attempts - 1)
            }
            return
        }
        if (!conflict.deleted && serverJson != null && r.table == RecordTable.Entries && differs(JSONObject(r.json), serverJson)) {
            val copy = Entry.fromJson(serverJson).let { it.copy(id = newId(), tags = (it.tags + CONFLICT_TAG).distinct()) }
            store.saveEntry(copy)
        }
        store.setServerRev(r.table, r.id, conflict.rev)
        pushOne(c, a, r.copy(serverRev = conflict.rev), attempts - 1)
    }

    private fun differs(local: JSONObject, server: JSONObject): Boolean {
        val keys = listOf("text", "tags", "place", "attachments", "journal", "created_at")
        return keys.any { local.opt(it)?.toString() != server.opt(it)?.toString() }
    }

    // 2. Pull.
    internal fun pull(c: RecordCipher, a: DiaryApi): Int {
        var cursor = store.getState(CURSOR)?.toLongOrNull() ?: 0L
        var bad = 0
        while (true) {
            val page = a.changes(cursor)
            for (ch in page.changes) {
                if (ch.deleted || ch.data == null) {
                    store.applyRemoteDelete(ch.id)?.let { e -> e.blobIds().forEach { if (!store.isBlobReferenced(it)) files.deleteBlob(it) } }
                    continue
                }
                val json = try {
                    JSONObject(c.decryptRecord(ch.id, ch.data))
                } catch (e: DecryptionException) {
                    bad++
                    continue
                } catch (e: org.json.JSONException) {
                    bad++
                    continue
                }
                if (json.optString("id") != ch.id) {
                    bad++
                    continue
                }
                store.applyRemote(json, ch.rev)
            }
            cursor = page.cursor
            store.setState(CURSOR, cursor.toString())
            if (!page.more) break
        }
        return bad
    }

    // 3. Push blobs. Thumbnails always; originals when the network allows (S3). One at a time.
    internal fun pushBlobs(a: DiaryApi) {
        for (item in store.outbox()) {
            if (!item.isThumb && !mediaAllowed()) continue
            val f = files.outboxFile(item.blobId)
            if (!f.exists()) {
                store.removeOutbox(item.blobId)
                continue
            }
            if (a.headBlob(item.blobId) != f.length()) a.putBlob(item.blobId, f)
            f.delete()
            store.removeOutbox(item.blobId)
        }
    }

    // 4. Pull thumbnails eagerly; originals are fetched when an entry is opened.
    internal fun pullThumbnails(a: DiaryApi) {
        for ((id, key) in store.thumbKeys()) {
            val out = files.thumb(id)
            if (out.exists()) continue
            if (files.outboxFile(id).exists()) continue
            try {
                downloadAndDecrypt(a, id, key, out)
            } catch (e: HttpException) {
                if (e.code != 404) throw e // 404: the other device has not uploaded it yet
            } catch (e: DecryptionException) {
                // Skip a bad thumbnail; the entry still opens.
            }
        }
    }

    // 5. Free phone space: full-size files over the limit go, the ones opened longest ago first.
    internal fun trimMedia(a: DiaryApi) {
        val limit = mediaLimit() ?: return
        val local = files.media.listFiles().orEmpty().filter { it.isFile }
        var total = local.sumOf { it.length() }
        if (total <= limit) return
        val waiting = store.outbox().mapTo(HashSet()) { it.blobId }
        // Files no entry holds are left alone: they may belong to a draft.
        val known = HashSet<String>()
        val packed = HashMap<String, Long>()
        for (att in store.allEntries().flatMap { it.attachments }) {
            known += att.blobIds()
            att.packed?.let { packed[att.blob] = it.bytes }
            att.displayPacked?.let { p -> att.display?.let { packed[it] = p.bytes } }
        }
        val recent = now() - KEEP_RECENT_MS
        for (f in local.sortedBy { it.lastModified() }) {
            if (total <= limit || f.lastModified() > recent) return
            if (f.name !in known || f.name in waiting || files.outboxFile(f.name).exists()) continue
            val size = f.length()
            // Never the only copy: the server must have the whole file.
            if (a.headBlob(f.name) != BlobCipher.encryptedSize(packed[f.name] ?: size)) continue
            if (f.delete()) total -= size
        }
    }

    fun downloadAndDecrypt(a: DiaryApi, blobId: String, keyB64: String, out: File) {
        val enc = File(files.download, "$blobId.enc")
        try {
            a.getBlob(blobId, enc)
            BlobCipher.decryptFile(unb64.decode(keyB64), blobId, enc, out)
        } finally {
            enc.delete()
        }
    }

    /** Encrypts a stored plaintext file into the outbox. */
    fun enqueue(blobId: String, keyB64: String, plain: File, isThumb: Boolean, entryId: String) {
        val out = files.outboxFile(blobId)
        BlobCipher.encryptFile(unb64.decode(keyB64), blobId, plain, out)
        store.addOutbox(groot.mobile.data.db.OutboxItem(blobId, isThumb, out.length(), entryId))
    }

    fun encodeKey(k: ByteArray): String = b64.encodeToString(k)

    companion object {
        const val CURSOR = "cursor"
        const val LAST_SYNC = "last_sync_at"
        /** Full-size files kept on the phone unless "Keep everything on this phone" is on. */
        const val MEDIA_LIMIT = 2L shl 30
        /** Files opened or added this recently stay, whatever the limit: one may be on screen. */
        private const val KEEP_RECENT_MS = 60 * 60 * 1000L
        const val CONFLICT_TAG = "conflicted-copy"
    }
}
