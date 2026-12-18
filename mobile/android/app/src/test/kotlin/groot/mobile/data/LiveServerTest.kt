package groot.mobile.data

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import groot.mobile.data.api.ApiClient
import groot.mobile.data.crypto.BlobCipher
import groot.mobile.data.crypto.RecordCipher
import groot.mobile.data.crypto.RecoveryKey
import groot.mobile.data.db.DiaryDb
import groot.mobile.data.db.DiaryStore
import groot.mobile.data.media.MediaFiles
import groot.mobile.data.model.Entry
import groot.mobile.data.sync.SyncEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.time.OffsetDateTime
import java.util.Base64

/**
 * Cross-client check against a running server (the E2E run sets MIMMI_E2E_URL, MIMMI_E2E_TOKEN and
 * MIMMI_E2E_KEY after the web app has written to it). Skipped otherwise.
 */
@RunWith(AndroidJUnit4::class)
class LiveServerTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `the phone reads what the browser wrote, and writes back`() {
        val url = System.getenv("MIMMI_E2E_URL")
        assumeTrue(url != null)
        val api = ApiClient(url!!, System.getenv("MIMMI_E2E_TOKEN"), ApiClient.defaultClient, Unit)
        val mk = (RecoveryKey.parse(System.getenv("MIMMI_E2E_KEY")) as RecoveryKey.Parsed.Ok).masterKey
        val cipher = RecordCipher(mk)
        assertTrue(cipher.verifyKeycheck(api.vault()!!))

        val store = DiaryStore(DiaryDb(ApplicationProvider.getApplicationContext(), null))
        val files = MediaFiles(tmp.newFolder("m"))
        val sync = SyncEngine(store, { cipher }, { api }, files, { true })
        assertTrue(runBlocking { sync.sync() })
        assertEquals(0, sync.status.value.undecryptable)

        val all = store.entries().map { store.entry(it.id)!! }
        val sea = all.single { it.title == "A day by the sea" }
        assertTrue(sea.text.contains("Written in the second browser."))
        assertTrue(sea.text.contains("- [x] Coffee"))
        assertEquals(listOf("travel"), sea.tags)
        assertEquals("Kovalam", sea.place)
        val photo = sea.attachments.single()
        assertTrue("thumbnail pulled and decrypted", files.thumb(photo.thumb!!).length() > 0)
        val original = tmp.newFile("orig")
        sync.downloadAndDecrypt(api, photo.blob, photo.key, original)
        assertEquals(photo.bytes, original.length())
        assertNotNull(store.journals().firstOrNull { it.name == "Journal" })
        assertTrue(store.templates().any { it.name == "Gratitude" })

        // Write from the phone, with a voice note, for the browser to read.
        val journal = store.journals().first().id
        val key = ByteArray(32) { 9 }
        val voice = tmp.newFile("note.m4a").apply { writeBytes(ByteArray(2048) { (it % 7).toByte() }) }
        sync.enqueue("aa11aa11-0000-4000-8000-000000000001", Base64.getEncoder().encodeToString(key), voice, isThumb = true, entryId = "x")
        val att = groot.mobile.data.model.Attachment(
            blob = "aa11aa11-0000-4000-8000-000000000001", thumb = null, display = null, kind = groot.mobile.data.model.MediaKind.Voice,
            mime = "audio/mp4", name = "note.m4a", bytes = 2048, durationMs = 1500, width = 0, height = 0,
            key = Base64.getEncoder().encodeToString(key), thumbKey = null, displayKey = null,
        )
        val now = OffsetDateTime.now(java.time.ZoneId.of("Asia/Kolkata"))
        store.saveEntry(Entry("bb22bb22-0000-4000-8000-000000000002", journal, now, now, "Asia/Kolkata", "Written on the phone\n\nWith a **voice note**.", listOf("phone"), "Home", listOf(att)))
        assertTrue(runBlocking { sync.sync() })
        assertEquals(0, store.pendingCount())
        assertTrue(BlobCipher.decryptBytes(key, att.blob, run { val f = tmp.newFile("dl"); api.getBlob(att.blob, f); f.readBytes() }).size == 2048)
    }
}
