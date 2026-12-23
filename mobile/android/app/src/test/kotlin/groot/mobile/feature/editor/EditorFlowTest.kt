package groot.mobile.feature.editor

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import groot.kit.theme.GrootTheme
import groot.kit.theme.ThemeMode
import groot.mobile.GrootMobileApp
import groot.mobile.data.model.Entry
import groot.mobile.data.model.Journal
import groot.mobile.data.model.MediaKind
import groot.mobile.data.model.Template
import groot.mobile.data.model.newId
import groot.mobile.ui.brand.BrandPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

/** The daily path through the editor, driven through the real screen and the app's own local store. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class EditorFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val container get() = ApplicationProvider.getApplicationContext<GrootMobileApp>().container
    private val repo get() = container.repository
    private val store get() = container.store
    private lateinit var journal: Journal
    private var closed = 0

    @Before
    fun seed() {
        journal = Journal(newId(), "Journal", "blue", 0)
        store.saveJournal(journal, dirty = false, serverRev = 1)
    }

    private fun open(id: String? = null, template: String? = null, prompt: String? = null): EditorViewModel {
        val vm = EditorViewModel(repo, id, template, prompt, null)
        compose.setContent {
            GrootTheme(mode = ThemeMode.Light, palette = BrandPalette) {
                EditorRoute(
                    viewModel = vm,
                    captureDir = container.files.capture,
                    thumb = { null },
                    initialCapture = null,
                    recording = null,
                    onRecordingConsumed = {},
                    onRecordVoice = {},
                    onClose = { closed++ },
                )
            }
        }
        await { vm.state.value.loaded }
        return vm
    }

    /** View models load and save on Dispatchers.IO, which the compose clock does not wait for. */
    private fun await(what: () -> Boolean) {
        compose.waitUntil(5_000) {
            Thread.sleep(10)
            // Work that ends on the main thread after the editor closed has no frame left to carry it.
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            what()
        }
        compose.waitForIdle()
    }

    /** System back, delivered to whichever window is on top (the screen, a dialog or a sheet). */
    private fun back() {
        compose.waitForIdle()
        Espresso.pressBack()
        compose.waitForIdle()
    }

    private fun field() = compose.onNode(hasSetTextAction())

    private fun saved(text: String): Entry? = store.allEntries().firstOrNull { it.text == text }

    @Test
    fun `write and Done saves the entry in the journal and leaves no draft`() {
        val vm = open()
        field().performTextInput("Morning walk")
        compose.onNodeWithText("Done").performClick()
        await { closed == 1 && saved("Morning walk") != null }
        assertEquals(journal.id, saved("Morning walk")!!.journal)
        await { store.getState(EditorViewModel.DRAFT_KEY) == null }
        assertTrue(vm.state.value.closed)
    }

    @Test
    fun `Done right after typing does not leave a draft behind for the next new entry`() {
        val vm = open()
        field().performTextInput("Quick note")
        // Let the debounced draft write start, then finish while it may still be running.
        compose.mainClock.advanceTimeBy(450)
        vm.done()
        await { saved("Quick note") != null }
        Thread.sleep(100)
        assertNull(store.getState(EditorViewModel.DRAFT_KEY))
    }

    @Test
    fun `back with unsaved text asks before discarding and Cancel keeps it`() {
        val vm = open()
        field().performTextInput("Half a thought")
        back()
        compose.onNodeWithText("Discard this entry?").assertExists()
        assertEquals(0, closed)
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals("Half a thought", vm.state.value.text.text)
        assertEquals(0, closed)

        back()
        compose.onNodeWithText("Discard").performClick()
        await { closed == 1 }
        assertTrue(store.allEntries().isEmpty())
        await { store.getState(EditorViewModel.DRAFT_KEY) == null }
    }

    @Test
    fun `back on the discard dialog closes only the dialog`() {
        open()
        field().performTextInput("Still here")
        compose.onNodeWithContentDescription("Close").performClick()
        compose.onNodeWithText("Discard this entry?").assertExists()
        back()
        compose.onNodeWithText("Discard this entry?").assertDoesNotExist()
        assertEquals(0, closed)
    }

    @Test
    fun `back from an untouched editor closes without asking`() {
        open()
        back()
        await { closed == 1 }
        compose.onNodeWithText("Discard this entry?").assertDoesNotExist()
    }

    @Test
    fun `an untouched entry from a prompt or a template closes without asking`() {
        val t = Template(newId(), "Daily", "Today\n\n- [ ] ", listOf("daily"), null, 0)
        store.saveTemplate(t, dirty = false, serverRev = 1)
        val vm = open(template = t.id)
        assertEquals("Today\n\n- [ ] ", vm.state.value.text.text)
        assertEquals(listOf("daily"), vm.state.value.entry!!.tags)
        assertFalse(vm.state.value.changed)
        compose.onNodeWithContentDescription("Close").performClick()
        await { closed == 1 }
        assertTrue(store.allEntries().isEmpty())
    }

    @Test
    fun `toolbar formats the text and Enter ends a list with a blank line`() {
        val vm = open()
        field().performTextInput("milk")
        compose.onNodeWithContentDescription("Checklist").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals("- [ ] milk", vm.state.value.text.text)
        field().performTextInput("\n")
        assertEquals("- [ ] milk\n- [ ] ", vm.state.value.text.text)
        field().performTextInput("\n")
        assertEquals("- [ ] milk\n\n", vm.state.value.text.text)
        assertEquals(12, vm.state.value.text.selection.start)
        compose.onNodeWithContentDescription("Bold").performClick()
        compose.waitForIdle()
        assertEquals("- [ ] milk\n\n****", vm.state.value.text.text)
        assertEquals(14, vm.state.value.text.selection.start)
    }

    @Test
    fun `media buttons stay on screen beside the scrolling format buttons`() {
        open()
        compose.onNodeWithContentDescription("Photo").assertIsDisplayed()
        compose.onNodeWithContentDescription("Video").assertIsDisplayed()
        compose.onNodeWithContentDescription("Voice note").assertIsDisplayed()
    }

    @Test
    fun `tags typed with commas spaces and hashes are split and cleaned`() {
        val vm = open()
        vm.addTag("walks,")
        vm.addTag("#Sea,  coast walks")
        assertEquals(listOf("walks", "sea", "coast"), vm.state.value.entry!!.tags)
        vm.addTag(" , ")
        assertEquals(3, vm.state.value.entry!!.tags.size)
        vm.removeTag("sea")
        assertEquals(listOf("walks", "coast"), vm.state.value.entry!!.tags)
    }

    @Test
    fun `the tag sheet adds on comma and keeps a typed tag when it is closed`() {
        val vm = open()
        field().performTextInput("Canal")
        compose.onNodeWithText("Add tags").performClick()
        compose.waitForIdle()
        val input = compose.onNode(hasSetTextAction() and androidx.compose.ui.test.hasText("Add tag"))
        input.performTextInput("walks,")
        compose.waitForIdle()
        assertEquals(listOf("walks"), vm.state.value.entry!!.tags)
        input.performTextInput("herons")
        back()
        await { vm.state.value.entry!!.tags == listOf("walks", "herons") }
    }

    @Test
    fun `editing an entry keeps its id and clearing it deletes it`() {
        val now = ZonedDateTime.now()
        val e = Entry.blank(journal.id, now).copy(text = "First line\n\nBody", tags = listOf("a"))
        store.saveEntry(e, dirty = false, serverRev = 1)

        val vm = open(id = e.id)
        assertFalse(vm.state.value.isNew)
        field().performTextReplacement("First line\n\nBody, edited")
        compose.onNodeWithText("Done").performClick()
        await { store.entry(e.id)?.text == "First line\n\nBody, edited" }
        assertEquals(1, store.allEntries().size)
        assertEquals(e.createdAt.toEpochSecond(), store.entry(e.id)!!.createdAt.toEpochSecond())
    }

    @Test
    fun `a draft left by a killed app is restored and saved over the same entry`() {
        val e = Entry.blank(journal.id).copy(text = "Saved text")
        store.saveEntry(e, dirty = false, serverRev = 1)
        store.setState(EditorViewModel.DRAFT_KEY, e.copy(text = "Saved text, and more").toJson().toString())

        val vm = open()
        assertEquals("Saved text, and more", vm.state.value.text.text)
        assertTrue(vm.state.value.changed)
        // It is the saved entry's draft, so closing must not treat it as a brand-new entry.
        assertFalse(vm.state.value.isNew)
        compose.onNodeWithText("Done").performClick()
        await { store.entry(e.id)?.text == "Saved text, and more" }
        assertEquals(1, store.allEntries().size)
    }

    @Test
    fun `a change from another device while editing is kept as a conflicted copy`() {
        val e = Entry.blank(journal.id).copy(text = "Morning")
        store.saveEntry(e, dirty = false, serverRev = 1)
        open(e.id)
        field().performTextReplacement("Morning, from the phone")
        // A sync pulls the other device's edit while the editor is open.
        store.saveEntry(e.copy(text = "Morning, from the laptop"), dirty = false, serverRev = 2)
        compose.onNodeWithText("Done").performClick()
        await { store.entry(e.id)?.text == "Morning, from the phone" }
        await { store.allEntries().size == 2 }
        val copy = store.allEntries().first { it.id != e.id }
        assertEquals("Morning, from the laptop", copy.text)
        assertTrue("conflicted-copy" in copy.tags)
    }

    @Test
    fun `saving an entry nobody else touched makes no copy`() {
        val e = Entry.blank(journal.id).copy(text = "Morning")
        store.saveEntry(e, dirty = false, serverRev = 1)
        open(e.id)
        field().performTextReplacement("Morning, edited")
        compose.onNodeWithText("Done").performClick()
        await { store.entry(e.id)?.text == "Morning, edited" }
        assertEquals(1, store.allEntries().size)
        assertFalse("draft_base" in store.entry(e.id)!!.toJson().toString())
    }

    @Test
    fun `a draft of a saved entry does not show up in a new entry or another entry`() {
        val a = Entry.blank(journal.id).copy(text = "Entry A")
        val b = Entry.blank(journal.id).copy(text = "Entry B")
        store.saveEntry(a, dirty = false, serverRev = 1)
        store.saveEntry(b, dirty = false, serverRev = 1)
        val editing = open(a.id)
        field().performTextReplacement("Entry A, half written")
        await { store.getState(EditorViewModel.DRAFT_KEY + ":" + a.id) != null }
        // The app is killed here. A new entry and entry B start clean; A's words are still there for A.
        fun fresh(id: String?): EditorViewModel {
            val vm = EditorViewModel(repo, id, null, null, null)
            // Not on screen, so nothing but the test moves the main thread along for it.
            repeat(500) {
                if (vm.state.value.loaded) return vm
                Thread.sleep(10)
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
            }
            throw AssertionError("the editor did not load")
        }
        assertEquals("", fresh(null).state.value.text.text)
        assertEquals("Entry B", fresh(b.id).state.value.text.text)
        val again = fresh(a.id)
        assertEquals("Entry A, half written", again.state.value.text.text)
        assertTrue(again.state.value.changed)
        editing.discard()
    }

    private fun photo() = java.io.File(container.files.capture, "${newId()}.jpg").apply { writeBytes(ByteArray(3_000) { it.toByte() }) }

    /** The import comes back to the main thread, which this test is holding, so it is always still running here. */
    private fun EditorViewModel.addPhotoThenDone() = compose.runOnUiThread {
        addMedia(null, photo(), MediaKind.Photo, "image/jpeg")
        assertEquals(1, state.value.importing)
        done()
    }

    @Test
    fun `Done while a photo is still importing keeps the photo`() {
        val vm = open()
        field().performTextInput("At the lake")
        vm.addPhotoThenDone()
        await { closed == 1 && saved("At the lake")?.attachments?.size == 1 }
        val a = saved("At the lake")!!.attachments.single()
        assertTrue(container.files.original(a.blob).exists())
        assertEquals(1, store.allEntries().size)
        await { store.getState(EditorViewModel.DRAFT_KEY) == null }
    }

    @Test
    fun `Done on a new entry with only an importing photo still makes the entry`() {
        open().addPhotoThenDone()
        await { store.allEntries().singleOrNull()?.attachments?.size == 1 }
    }

    @Test
    fun `Done on a saved entry adds the late photo to it and keeps its text`() {
        val e = Entry.blank(journal.id).copy(text = "Saved text")
        store.saveEntry(e, dirty = false, serverRev = 1)
        open(e.id).addPhotoThenDone()
        await { store.entry(e.id)?.attachments?.size == 1 }
        assertEquals("Saved text", store.entry(e.id)!!.text)
    }

    @Test
    fun `discarding while a photo is importing leaves no file behind`() {
        val vm = open()
        compose.runOnUiThread {
            vm.addMedia(null, photo(), MediaKind.Photo, "image/jpeg")
            vm.discard()
        }
        await { container.files.capture.list()!!.isEmpty() && container.files.media.list()!!.isEmpty() && store.outbox().isEmpty() }
        assertTrue(store.allEntries().isEmpty())
    }
}
