package groot.mobile.data

import groot.mobile.data.api.ApiClient
import groot.mobile.data.api.DiaryApi
import groot.mobile.data.api.HttpException
import groot.mobile.data.crypto.RecoveryKey
import groot.mobile.data.crypto.Vault
import groot.mobile.data.db.DiaryStore
import groot.mobile.data.media.MediaFiles
import groot.mobile.data.media.MediaImporter
import groot.mobile.data.media.Packing
import groot.mobile.data.model.Attachment
import groot.mobile.data.model.Entry
import groot.mobile.data.model.Journal
import groot.mobile.data.model.MediaKind
import groot.mobile.data.model.Template
import groot.mobile.data.model.newId
import groot.mobile.data.sync.SyncEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

sealed interface ConnectResult {
    /** A fresh server: a new key will be made. */
    data object Fresh : ConnectResult
    /** The server already has a diary: ask for the recovery key. */
    data class Existing(val keycheck: ByteArray) : ConnectResult
    data class Failed(val reason: Reason) : ConnectResult
    enum class Reason { Unreachable, BadToken, NotMimmi }
}

sealed interface UnlockResult {
    data object Ok : UnlockResult
    data object Typo : UnlockResult
    data object WrongKey : UnlockResult
    data object Invalid : UnlockResult
}

/**
 * What the screens call. Writes go to the local store and return; [onChanged] asks for a sync behind them
 * (S1, "saving never blocks").
 */
class DiaryRepository(
    val store: DiaryStore,
    val vault: Vault,
    val prefs: AppPrefs,
    val files: MediaFiles,
    private val importer: MediaImporter,
    val sync: SyncEngine,
    private val packing: Packing,
    private val apiFactory: (String, String) -> DiaryApi = { url, token -> ApiClient(url, token) },
    private val onChanged: () -> Unit = {},
    private val onImportFailed: () -> Unit = {},
) {
    fun api(): DiaryApi? = prefs.current.takeIf { it.serverUrl.isNotEmpty() }?.let { apiFactory(it.serverUrl, it.token) }

    // ---------- onboarding ----------

    suspend fun connect(url: String, token: String): ConnectResult = withContext(Dispatchers.IO) {
        val api = apiFactory(ApiClient.normalizeUrl(url), token.trim())
        try {
            val kc = api.vault()
            prefs.update { it.copy(serverUrl = ApiClient.normalizeUrl(url), token = token.trim()) }
            if (kc == null) ConnectResult.Fresh else ConnectResult.Existing(kc)
        } catch (e: HttpException) {
            ConnectResult.Failed(if (e.code == 401) ConnectResult.Reason.BadToken else ConnectResult.Reason.NotMimmi)
        } catch (e: IOException) {
            ConnectResult.Failed(ConnectResult.Reason.Unreachable)
        } catch (e: org.json.JSONException) {
            ConnectResult.Failed(ConnectResult.Reason.NotMimmi)
        } catch (e: IllegalArgumentException) {
            ConnectResult.Failed(ConnectResult.Reason.Unreachable)
        }
    }

    /** The first device: called once the user has confirmed they saved the key (P2). */
    suspend fun createDiary(masterKey: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val api = api() ?: return@withContext false
        val cipher = groot.mobile.data.crypto.RecordCipher(masterKey)
        try {
            api.putVault(cipher.makeKeycheck())
        } catch (e: IOException) {
            return@withContext false
        }
        vault.adopt(masterKey)
        if (store.journals().isEmpty()) store.saveJournal(Journal(newId(), "Journal", "blue", 0))
        if (store.templates().isEmpty()) Template.starters().forEach { store.saveTemplate(it) }
        prefs.update { it.copy(setupDone = true) }
        onChanged()
        true
    }

    /** A new device or a reinstall: verify the typed key against the server's key check, then restore (S4). */
    suspend fun unlock(recoveryKey: String, keycheck: ByteArray): UnlockResult = withContext(Dispatchers.IO) {
        when (val p = RecoveryKey.parse(recoveryKey)) {
            RecoveryKey.Parsed.Invalid -> UnlockResult.Invalid
            RecoveryKey.Parsed.Typo -> UnlockResult.Typo
            is RecoveryKey.Parsed.Ok -> {
                if (!groot.mobile.data.crypto.RecordCipher(p.masterKey).verifyKeycheck(keycheck)) return@withContext UnlockResult.WrongKey
                vault.adopt(p.masterKey)
                prefs.update { it.copy(setupDone = true) }
                sync.sync()
                if (store.journals().isEmpty()) store.saveJournal(Journal(newId(), "Journal", "blue", 0))
                onChanged()
                UnlockResult.Ok
            }
        }
    }

    /** "Disconnect this device": the key, the database, every media file and the settings go. */
    fun disconnect() {
        vault.forget()
        store.wipe()
        files.wipe()
        prefs.clear()
    }

    // ---------- journals ----------

    fun selectedJournal(): String? = prefs.current.selectedJournal?.takeIf { id -> store.journals().any { it.id == id } }

    fun selectJournal(id: String?) = prefs.update { it.copy(selectedJournal = id) }

    /** J4: the journal being viewed, or from "All entries" the last one written in. */
    fun journalForNewEntry(): String {
        val js = store.journals()
        val sel = selectedJournal()
        return sel ?: store.lastJournalUsed()?.takeIf { id -> js.any { it.id == id } } ?: js.firstOrNull()?.id ?: ensureJournal().id
    }

    private fun ensureJournal(): Journal = store.journals().firstOrNull() ?: Journal(newId(), "Journal", "blue", 0).also { store.saveJournal(it) }

    fun addJournal(name: String, color: String) {
        val order = (store.journals().maxOfOrNull { it.order } ?: -1) + 1
        store.saveJournal(Journal(newId(), name.trim().ifEmpty { "Journal" }, color, order))
        onChanged()
    }

    fun updateJournal(j: Journal) {
        store.saveJournal(j)
        onChanged()
    }

    /** J6: the last journal cannot be deleted. */
    fun deleteJournal(id: String, moveTo: String?): Boolean {
        if (store.journals().size <= 1) return false
        val entries = store.entries(DiaryStore.Filter(journal = id))
        val blobs = if (moveTo == null) entries.flatMap { store.entry(it.id)?.blobIds().orEmpty() } else emptyList()
        store.deleteJournal(id, moveTo)
        deleteUnusedFiles(blobs)
        if (prefs.current.selectedJournal == id) selectJournal(null)
        onChanged()
        return true
    }

    fun reorderJournals(ids: List<String>) {
        store.reorderJournals(ids)
        onChanged()
    }

    // ---------- entries ----------

    fun saveEntry(e: Entry) {
        store.saveEntry(e)
        onChanged()
    }

    fun deleteEntry(id: String) {
        val blobs = store.entry(id)?.blobIds().orEmpty()
        store.deleteEntry(id)
        deleteUnusedFiles(blobs)
        onChanged()
    }

    /** A conflicted copy shares its files with the entry it came from, so a file goes only with its last entry. */
    private fun deleteUnusedFiles(blobIds: List<String>) = blobIds.forEach { if (!store.isBlobReferenced(it)) files.deleteBlob(it) }

    /** A file picked in the editor could not be read, and the editor is already closed. */
    fun reportImportFailed() = onImportFailed()

    /** Imports a captured or picked file; the encrypted copies wait in the outbox for upload. */
    suspend fun importMedia(entryId: String, source: android.net.Uri?, file: File?, kind: MediaKind, mime: String? = null): Attachment =
        withContext(Dispatchers.IO) {
            val imported = if (source != null) {
                importer.fromUri(source, kind)
            } else {
                val f = requireNotNull(file)
                importer.fromFile(f, newId(), kind, mime ?: MediaImporter.guessMime(kind, f.name), f.name)
            }
            val a = imported.attachment
            try {
                for ((blobId, plain) in imported.files) {
                    val key = when (blobId) {
                        a.thumb -> a.thumbKey!!
                        a.display -> a.displayKey!!
                        else -> a.key
                    }
                    sync.enqueue(blobId, key, plain, isThumb = blobId in imported.thumbIds, entryId = entryId)
                }
            } finally {
                imported.temporary.forEach { it.delete() }
            }
            a
        }

    /** Drops files of attachments removed from a draft before it was saved. */
    fun discardAttachment(a: Attachment) {
        a.blobIds().forEach { id ->
            if (!store.isBlobReferenced(id)) {
                files.deleteBlob(id)
                store.removeOutbox(id)
            }
        }
    }

    /** The playable or viewable file for an attachment, downloading and decrypting it on first open (S4). */
    suspend fun originalFile(a: Attachment): File? = withContext(Dispatchers.IO) {
        val id = a.display ?: a.blob
        val key = if (a.display != null) a.displayKey else a.key
        val packed = if (a.display != null) a.displayPacked else a.packed
        val f = files.original(id)
        if (f.exists()) {
            f.setLastModified(System.currentTimeMillis()) // the storage limit removes what was opened longest ago
            return@withContext f
        }
        // Our own capture is still on the phone under its original id.
        if (a.display != null && files.original(a.blob).exists()) return@withContext files.original(a.blob)
        val api = api() ?: return@withContext null
        try {
            key ?: return@withContext null
            if (packed == null) {
                sync.downloadAndDecrypt(api, id, key, f)
            } else {
                val stored = File.createTempFile("stored", ".jxl", files.download)
                try {
                    sync.downloadAndDecrypt(api, id, key, stored)
                    packing.unpack(packed, stored, f)
                } finally {
                    stored.delete()
                }
            }
            f
        } catch (e: Exception) {
            null
        }
    }

    fun thumbFile(blobId: String?): File? = blobId?.let { files.thumb(it) }?.takeIf { it.exists() }

    fun toggleCheckbox(entryId: String, index: Int) {
        val e = store.entry(entryId) ?: return
        saveEntry(e.copy(text = groot.mobile.data.markdown.MarkdownEdit.toggleCheckbox(e.text, index)))
    }

    // ---------- tags and templates ----------

    fun renameTag(old: String, new: String) {
        store.renameTag(old, new)
        onChanged()
    }

    fun deleteTag(tag: String) {
        store.renameTag(tag, null)
        onChanged()
    }

    fun saveTemplate(t: Template) {
        store.saveTemplate(t)
        onChanged()
    }

    fun deleteTemplate(id: String) {
        store.deleteTemplate(id)
        onChanged()
    }

    fun reorderTemplates(ids: List<String>) {
        val all = store.templates().associateBy { it.id }
        ids.forEachIndexed { i, id -> all[id]?.takeIf { it.order != i }?.let { store.saveTemplate(it.copy(order = i)) } }
        onChanged()
    }
}
