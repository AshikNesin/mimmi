package groot.mobile.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import groot.mobile.GrootMobileApp
import groot.mobile.data.crypto.RecordCipher
import groot.mobile.data.db.DiaryDb
import groot.mobile.data.db.DiaryStore
import groot.mobile.data.media.JpegCodec
import groot.mobile.data.media.MediaFiles
import groot.mobile.data.media.MediaImporter
import groot.mobile.data.media.Packing
import groot.mobile.data.model.Attachment
import groot.mobile.data.model.Entry
import groot.mobile.data.model.MediaKind
import groot.mobile.data.model.Packed
import groot.mobile.data.model.newId
import groot.mobile.data.sync.SyncEngine
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Exact like libjxl, which only runs on a phone (JxlCodecTest in androidTest covers the real one). */
private class ZipCodec : JpegCodec {
    var fails = false
    /** Unpacks to something else without noticing. */
    var lies = false

    override fun pack(jpeg: File, out: File): Boolean {
        GZIPOutputStream(out.outputStream()).use { it.write(jpeg.readBytes()) }
        return !fails
    }

    override fun unpack(packed: File, out: File): Boolean {
        out.writeBytes(GZIPInputStream(packed.inputStream()).use { it.readBytes() } + if (lies) byteArrayOf(1) else byteArrayOf())
        return !fails
    }
}

/** What is stored for a photo, and what comes back on another phone. */
@RunWith(AndroidJUnit4::class)
class PackingTest {
    @get:Rule val tmp = TemporaryFolder()

    private val app get() = ApplicationProvider.getApplicationContext<GrootMobileApp>()
    private val server = FakeServer()
    private val codec = ZipCodec()
    private val photo = File("../../../spec/vectors/packed/exif.jpg").readBytes()
    /** With plain data after the picture, as in a motion photo, so that [ZipCodec] can make it smaller. */
    private val jpeg = photo + ByteArray(100_000)

    private inner class Device(name: String) {
        val store = DiaryStore(DiaryDb(app, null))
        val files = MediaFiles(tmp.newFolder(name))
        val packing = Packing(files, codec)
        var limit: Long? = null
        val sync = SyncEngine(store, { RecordCipher(ByteArray(32) { 7 }) }, { server }, files, { true }, mediaLimit = { limit })
        val repo = DiaryRepository(
            store, app.container.vault, app.container.prefs, files, MediaImporter(app, files, packing), sync, packing,
            apiFactory = { _, _ -> server },
        )

        fun import(bytes: ByteArray, kind: MediaKind = MediaKind.Photo, mime: String = "image/jpeg"): Attachment = runBlocking {
            val a = repo.importMedia("e1", null, tmp.newFile(newId()).apply { writeBytes(bytes) }, kind, mime)
            store.saveEntry(Entry.blank("j").copy(id = "e1", text = "x", attachments = listOf(a)))
            assertTrue(sync.sync())
            a
        }

        fun open(a: Attachment): File? = runBlocking { repo.originalFile(a) }
    }

    @Before
    fun connect() = app.container.prefs.update { it.copy(serverUrl = "http://server", token = "t") }

    @Test
    fun `a photo is stored packed and opens as the original on another phone`() {
        val a = Device("a")
        val b = Device("b")
        val made = a.import(jpeg)
        assertEquals("describes the original", jpeg.size.toLong(), made.bytes)
        assertEquals("image/jpeg", made.mime)
        assertTrue("small on the server", server.blobs.getValue(made.blob).size < 90_000)
        assertArrayEquals("plain on this phone", jpeg, a.files.original(made.blob).readBytes())
        assertEquals("nothing left over", 0, a.files.download.list()!!.size)

        assertTrue(runBlocking { b.sync.sync() })
        val seen = b.store.entry("e1")!!.attachments.single()
        assertEquals(made.packed, seen.packed)
        assertArrayEquals(jpeg, b.open(seen)!!.readBytes())
        assertEquals(0, b.files.download.list()!!.size)
    }

    @Test
    fun `an unpacked file that is not the original is never shown`() {
        val made = Device("a").import(jpeg)
        val b = Device("b")
        codec.lies = true
        assertNull(b.open(made))
        codec.lies = false
        codec.fails = true
        assertNull(b.open(made))
        codec.fails = false
        assertNull(b.open(made.copy(packed = made.packed!!.copy(codec = "later"))))
        assertEquals(0, b.files.media.list()!!.size)
        assertEquals(0, b.files.download.list()!!.size)
        assertArrayEquals(jpeg, b.open(made)!!.readBytes())
    }

    @Test
    fun `everything else is stored as it is`() {
        val a = Device("a")
        fun plain(made: Attachment, bytes: ByteArray) {
            assertNull(made.packed)
            assertTrue(!made.toJson().has("packed"))
            assertTrue(server.blobs.getValue(made.blob).size > bytes.size)
            assertEquals(0, a.files.download.list()!!.size)
        }
        val png = ByteArray(1000) { 9 }
        plain(a.import(png), png)
        plain(a.import(jpeg, MediaKind.Video, "video/mp4"), jpeg)
        val noise = photo + java.util.Random(1).let { r -> ByteArray(5000).also(r::nextBytes) }
        plain(a.import(noise), noise)
        codec.fails = true
        plain(a.import(jpeg), jpeg)
    }

    @Test
    fun `a packed original can leave the phone and come back`() {
        val a = Device("a")
        val made = a.import(jpeg)
        a.files.original(made.blob).setLastModified(System.currentTimeMillis() - 5 * 60 * 60 * 1000L)
        a.limit = 0
        assertTrue(runBlocking { a.sync.sync() })
        assertTrue(!a.files.original(made.blob).exists())
        assertArrayEquals(jpeg, a.open(made)!!.readBytes())
    }

    @Test
    fun `packed fields survive JSON`() {
        val json = """{"blob":"b","key":"k","packed":{"codec":"jxl-jpeg","bytes":5,"sha256":"ab"},"display_packed":{"codec":"later","bytes":6,"sha256":"cd"}}"""
        val a = Attachment.fromJson(JSONObject(json))
        assertEquals(Packed("jxl-jpeg", 5, "ab"), a.packed)
        val back = a.copy(name = "x").toJson()
        for (k in listOf("packed", "display_packed")) assertEquals(JSONObject(json).getJSONObject(k).toString(), back.getJSONObject(k).toString())
    }
}
