package groot.mobile.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import groot.mobile.data.api.Change
import groot.mobile.data.api.ChangesPage
import groot.mobile.data.api.DiaryApi
import groot.mobile.data.api.HttpException
import groot.mobile.data.api.WriteResult
import groot.mobile.data.crypto.RecordCipher
import groot.mobile.data.db.DiaryDb
import groot.mobile.data.db.DiaryStore
import groot.mobile.data.media.MediaFiles
import groot.mobile.data.crypto.BlobCipher
import groot.mobile.data.model.Attachment
import groot.mobile.data.model.Entry
import groot.mobile.data.model.MediaKind
import groot.mobile.data.model.newId
import groot.mobile.data.sync.SyncEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.time.OffsetDateTime

/** An in-memory server with the same revision rules as server/store.go. */
class FakeServer : DiaryApi {
    class Rec(val rev: Long, val seq: Long, val deleted: Boolean, val data: ByteArray?)

    var keycheck: ByteArray? = null
    val records = linkedMapOf<String, Rec>()
    val blobs = mutableMapOf<String, ByteArray>()
    var seq = 0L
    var offline = false
    /** Answers like a Wi-Fi sign-in page: 200 with a body that is not Mimmi's JSON. */
    var garbage = false

    private fun check() {
        if (offline) throw java.io.IOException("offline")
        if (garbage) throw org.json.JSONException("not json")
    }

    override fun vault(): ByteArray? { check(); return keycheck }
    override fun putVault(keycheck: ByteArray) { check(); this.keycheck = keycheck }

    override fun changes(since: Long, limit: Int): ChangesPage {
        check()
        val all = records.entries.filter { it.value.seq > since }.sortedBy { it.value.seq }
        val page = all.take(limit)
        return ChangesPage(
            page.map { (id, r) -> Change(id, r.rev, r.seq, r.deleted, r.data) },
            page.lastOrNull()?.value?.seq ?: since,
            all.size > limit,
        )
    }

    override fun putRecord(id: String, baseRev: Long, data: ByteArray, blobIds: List<String>): WriteResult {
        check()
        val cur = records[id]
        if ((cur?.rev ?: 0L) != baseRev) return WriteResult.Conflict(cur!!.rev, cur.deleted, cur.data)
        val r = Rec((cur?.rev ?: 0) + 1, ++seq, false, data)
        records.remove(id)
        records[id] = r
        return WriteResult.Ok(r.rev, r.seq)
    }

    override fun deleteRecord(id: String, baseRev: Long): WriteResult {
        check()
        val cur = records[id] ?: return WriteResult.Ok(0, seq)
        if (cur.rev != baseRev) return WriteResult.Conflict(cur.rev, cur.deleted, cur.data)
        val r = Rec(cur.rev + 1, ++seq, true, null)
        records.remove(id)
        records[id] = r
        return WriteResult.Ok(r.rev, r.seq)
    }

    override fun headBlob(id: String): Long? { check(); return blobs[id]?.size?.toLong() }
    override fun putBlob(id: String, file: File) { check(); blobs[id] = file.readBytes() }
    override fun getBlob(id: String, to: File) { check(); to.writeBytes(blobs[id] ?: throw HttpException(404, "not_found")) }
}

@RunWith(AndroidJUnit4::class)
class SyncEngineTest {
    @get:Rule val tmp = TemporaryFolder()

    private val mk = ByteArray(32) { 7 }
    private val server = FakeServer()

    private inner class Device(name: String) {
        val store = DiaryStore(DiaryDb(ApplicationProvider.getApplicationContext(), null))
        val files = MediaFiles(tmp.newFolder(name))
        var limit: Long? = null
        val sync = SyncEngine(store, { RecordCipher(mk) }, { server }, files, { true }, mediaLimit = { limit })
        fun run() = runBlocking { sync.sync() }
    }

    private fun entry(id: String, text: String) = OffsetDateTime.parse("2026-03-01T09:00:00+05:30").let {
        Entry(id, "j1", it, it, "Asia/Kolkata", text, listOf("morning"), null, emptyList())
    }

    @Test
    fun `an entry written on one device appears on the other, encrypted on the server`() {
        val a = Device("a")
        val b = Device("b")
        a.store.saveEntry(entry("e1", "# Hello\nfirst words"))
        assertTrue(a.run())
        assertEquals(0, a.store.pendingCount())
        val onServer = server.records.getValue("e1").data!!
        assertTrue("server sees no plaintext", !String(onServer, Charsets.ISO_8859_1).contains("first words"))

        assertTrue(b.run())
        assertEquals("# Hello\nfirst words", b.store.entry("e1")?.text)
        assertEquals(listOf("morning"), b.store.entry("e1")?.tags)
    }

    @Test
    fun `edits made offline on two devices keep both texts`() {
        val a = Device("a")
        val b = Device("b")
        a.store.saveEntry(entry("e1", "original"))
        a.run()
        b.run()

        a.store.saveEntry(entry("e1", "edited on phone"))
        b.store.saveEntry(entry("e1", "edited on laptop"))
        assertTrue(a.run())
        assertTrue(b.run())
        assertTrue(a.run())

        for (d in listOf(a, b)) {
            val texts = d.store.entries().map { d.store.entry(it.id)!! }
            assertEquals(setOf("edited on phone", "edited on laptop"), texts.map { it.text }.toSet())
            val copy = texts.single { it.id != "e1" }
            assertTrue(copy.tags.contains(SyncEngine.CONFLICT_TAG))
            assertEquals("edited on laptop", d.store.entry("e1")?.text)
        }
    }

    @Test
    fun `an answer that is not from Mimmi ends the sync as a server error and the next one recovers`() {
        val a = Device("a")
        a.store.saveEntry(entry("e1", "kept"))
        server.garbage = true
        assertTrue(!a.run())
        assertEquals(groot.mobile.data.sync.SyncError.Server, a.sync.status.value.error)
        assertTrue(!a.sync.status.value.running)
        assertEquals(1, a.store.pendingCount())
        server.garbage = false
        assertTrue(a.run())
        assertNull(a.sync.status.value.error)
    }

    @Test
    fun `deletes propagate`() {
        val a = Device("a")
        val b = Device("b")
        a.store.saveEntry(entry("e1", "short-lived"))
        a.run()
        b.run()
        b.store.deleteEntry("e1")
        b.run()
        a.run()
        assertNull(a.store.entry("e1"))
        assertTrue(server.records.getValue("e1").deleted)
    }

    @Test
    fun `offline saves wait and the status says so`() {
        val a = Device("a")
        server.offline = true
        a.store.saveEntry(entry("e1", "on the train"))
        assertTrue(!a.run())
        assertEquals(groot.mobile.data.sync.SyncError.Offline, a.sync.status.value.error)
        assertEquals(1, a.sync.status.value.pending)
        server.offline = false
        assertTrue(a.run())
        assertEquals(0, a.sync.status.value.pending)
        assertNull(a.sync.status.value.error)
    }

    @Test
    fun `a record from another key is counted and skipped`() {
        val a = Device("a")
        server.putRecord("x", 0, RecordCipher(ByteArray(32)).encryptRecord("x", "{}"), emptyList())
        a.store.saveEntry(entry("e1", "fine"))
        assertTrue(a.run())
        assertEquals(1, a.sync.status.value.undecryptable)
    }

    @Test
    fun `media blobs upload encrypted and thumbnails download on the other device`() {
        val a = Device("a")
        val b = Device("b")
        val plain = tmp.newFile("thumb.jpg").apply { writeBytes(ByteArray(5000) { (it % 251).toByte() }) }
        val key = a.sync.encodeKey(ByteArray(32) { 3 })
        a.sync.enqueue("t1", key, plain, isThumb = true, entryId = "e1")
        val att = groot.mobile.data.model.Attachment.fromJson(
            org.json.JSONObject("""{"id":"m1","kind":"photo","blob":"o1","key":"$key","mime":"image/jpeg","size":1,"thumb":"t1","thumb_key":"$key"}"""),
        )
        a.store.saveEntry(entry("e1", "photo").copy(attachments = listOf(att)))
        assertTrue(a.run())
        assertEquals(1, server.blobs.size)
        assertTrue(!server.blobs.getValue("t1").contentEquals(plain.readBytes()))

        assertTrue(b.run())
        assertTrue(b.files.thumb("t1").readBytes().contentEquals(plain.readBytes()))
    }

    private val day = 24 * 60 * 60 * 1000L

    /** A stored photo of [size] bytes, last opened [daysAgo] days ago, waiting to upload. */
    private fun Device.photo(size: Int, daysAgo: Int): Attachment {
        val key = java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 3 })
        val a = Attachment(newId(), null, null, MediaKind.Photo, "image/jpeg", "p.jpg", size.toLong(), 0, 0, 0, key, null, null)
        val f = files.original(a.blob).apply { writeBytes(ByteArray(size)) }
        sync.enqueue(a.blob, key, f, isThumb = false, entryId = "e-${a.blob}")
        f.setLastModified(System.currentTimeMillis() - daysAgo * day)
        return a
    }

    private fun Device.save(a: Attachment, id: String = "e-${a.blob}") = store.saveEntry(entry(id, "photo").copy(attachments = listOf(a)))

    @Test
    fun `over the limit, the files opened longest ago leave the phone and nothing else`() {
        val d = Device("d")
        val old = d.photo(1000, daysAgo = 3)
        val older = d.photo(1000, daysAgo = 9)
        val today = d.photo(1000, daysAgo = 0)
        listOf(old, older, today).forEach { d.save(it) }
        assertTrue(d.run())
        assertTrue("no limit keeps everything", d.files.original(older.blob).exists())

        d.limit = 2500
        assertTrue(d.run())
        assertEquals(listOf(true, false, true), listOf(old, older, today).map { d.files.original(it.blob).exists() })

        d.limit = 0
        assertTrue(d.run())
        assertEquals("a file in use stays", listOf(false, false, true), listOf(old, older, today).map { d.files.original(it.blob).exists() })
    }

    @Test
    fun `a file the server does not have in full is never removed`() {
        val d = Device("d")
        val missing = d.photo(1000, daysAgo = 9)
        val cut = d.photo(1000, daysAgo = 9)
        val draft = d.photo(1000, daysAgo = 9)
        d.save(missing)
        d.save(cut)
        assertTrue(d.run())
        server.blobs.remove(missing.blob)
        server.blobs[cut.blob] = server.blobs.getValue(cut.blob).copyOf(500)
        d.limit = 0
        assertTrue(d.run())
        assertTrue(listOf(missing, cut, draft).all { d.files.original(it.blob).exists() })
    }

    @Test
    fun `the expected encrypted size is the real one`() {
        for (n in listOf(0, 1, 1000, 1_048_520, 1_048_521, 2_097_080, 2_097_081)) {
            assertEquals(BlobCipher.encryptBytes(ByteArray(32), "b", ByteArray(n)).size.toLong(), BlobCipher.encryptedSize(n.toLong()))
        }
    }

    @Test
    fun `deleting a conflicted copy keeps the upload its twin still needs`() {
        val d = Device("d")
        val a = d.photo(10, daysAgo = 0)
        d.save(a)
        d.save(a, id = "copy")
        d.store.deleteEntry("e-${a.blob}")
        assertEquals(listOf(a.blob), d.store.outbox().map { it.blobId })
        assertTrue(d.store.isBlobReferenced(a.blob))
        d.store.deleteEntry("copy")
        assertTrue(d.store.outbox().isEmpty())
        assertTrue(!d.store.isBlobReferenced(a.blob))
    }
}
