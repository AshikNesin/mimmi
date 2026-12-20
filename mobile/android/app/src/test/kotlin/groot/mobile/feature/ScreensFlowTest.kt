package groot.mobile.feature

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import groot.kit.theme.GrootTheme
import groot.kit.theme.ThemeMode
import groot.mobile.GrootMobileApp
import groot.mobile.data.model.Entry
import groot.mobile.data.model.Journal
import groot.mobile.data.model.Template
import groot.mobile.data.model.newId
import groot.mobile.feature.calendar.MonthGrid
import groot.mobile.feature.entry.EntryRoute
import groot.mobile.feature.entry.EntryViewModel
import groot.mobile.feature.lock.LockScreen
import groot.mobile.feature.search.SearchRoute
import groot.mobile.feature.search.SearchViewModel
import groot.mobile.feature.tags.TagsRoute
import groot.mobile.feature.tags.TagsViewModel
import groot.mobile.feature.templates.TemplateEditorRoute
import groot.mobile.feature.templates.TemplatesViewModel
import groot.mobile.navigation.MainShell
import groot.mobile.ui.brand.BrandPalette
import groot.mobile.ui.components.Formats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

/** Reading, browsing and managing, driven through the real screens and the app's own local store. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ScreensFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val container get() = ApplicationProvider.getApplicationContext<GrootMobileApp>().container
    private val repo get() = container.repository
    private val store get() = container.store
    private val zone = ZoneId.systemDefault()
    private lateinit var journal: Journal
    private lateinit var garden: Journal

    @Before
    fun seed() {
        journal = Journal(newId(), "Journal", "blue", 0).also { store.saveJournal(it, dirty = false, serverRev = 1) }
        garden = Journal(newId(), "Garden", "green", 1).also { store.saveJournal(it, dirty = false, serverRev = 1) }
    }

    private fun entry(j: Journal, daysAgo: Long, text: String, tags: List<String> = emptyList()): Entry {
        val at = LocalDate.now().minusDays(daysAgo).atTime(LocalTime.of(9, 30)).atZone(zone).toOffsetDateTime()
        return Entry(newId(), j.id, at, at, zone.id, text, tags, null, emptyList()).also { store.saveEntry(it, dirty = false, serverRev = 1) }
    }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { GrootTheme(mode = ThemeMode.Light, palette = BrandPalette) { content() } }
        compose.waitForIdle()
    }

    /** View models read and write on Dispatchers.IO, which the compose clock does not wait for. */
    private fun await(what: () -> Boolean) {
        compose.waitUntil(WAIT_MS) {
            Thread.sleep(10)
            what()
        }
        compose.waitForIdle()
    }

    private fun awaitText(text: String) = await { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun back() {
        compose.waitForIdle()
        Espresso.pressBack()
        compose.waitForIdle()
    }

    @Composable
    private fun Shell(onOpen: (String) -> Unit = {}) {
        MainShell(
            container = container, pendingTag = null, onTagConsumed = {}, onOpenEntry = onOpen, onEditEntry = {}, onNew = {}, onVoice = {},
            onSearch = {}, onJournals = {}, onTags = {}, onTemplates = {}, onKey = {}, onAbout = {}, onAppLockChange = {}, onDisconnected = {},
        )
    }

    @Test
    fun `ticking a checklist box in the reading view saves it`() {
        val e = entry(journal, 0, "Errands\n\n- [ ] milk\n- [ ] eggs")
        val vm = EntryViewModel(repo, e.id)
        show { EntryRoute(vm, onBack = {}, onEdit = {}, onTag = {}, onDeleted = {}) }
        awaitText("eggs")
        compose.onAllNodesWithContentDescription("Checklist item")[1].performClick()
        await { store.entry(e.id)?.text == "Errands\n\n- [ ] milk\n- [x] eggs" }
    }

    @Test
    fun `deleting an entry asks first and Cancel keeps it`() {
        val e = entry(journal, 0, "Keep me")
        var deleted = 0
        val vm = EntryViewModel(repo, e.id)
        show { EntryRoute(vm, onBack = {}, onEdit = {}, onTag = {}, onDeleted = { deleted++ }) }
        awaitText("Keep me")
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onNodeWithText("Delete this entry?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(e.id, store.entry(e.id)?.id)

        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onNodeWithText("Delete").performClick()
        await { deleted == 1 }
        assertNull(store.entry(e.id))
    }

    @Test
    fun `the journal list follows the selected journal and the tag filter`() {
        entry(journal, 0, "Canal walk", listOf("walks"))
        entry(garden, 1, "First frost", listOf("garden"))
        var opened: String? = null
        show { Shell { opened = it } }
        awaitText("First frost")
        compose.onNodeWithText("Canal walk").assertExists()

        // Tapping a tag on a row filters the list to it; the chip under the title clears it again.
        compose.onNodeWithText("#garden").performClick()
        await { compose.onAllNodesWithText("Canal walk").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("First frost").assertExists()
        compose.onAllNodesWithText("#garden").onFirst().performClick()
        awaitText("Canal walk")

        compose.onNodeWithText("All entries").performClick()
        compose.onAllNodesWithText("Garden").onLast().performClick()
        await { compose.onAllNodesWithText("Canal walk").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("First frost").performClick()
        assertEquals(store.allEntries().first { it.text == "First frost" }.id, opened)
        assertEquals(garden.id, repo.journalForNewEntry())
    }

    @Test
    fun `an empty journal says how to start`() {
        show { Shell() }
        awaitText("Nothing here yet. Tap + to write your first entry.")
    }

    @Test
    fun `search matches word prefixes and tags and says when nothing matches`() {
        entry(journal, 0, "Canal walk\n\nThe herons were out again.", listOf("walks"))
        entry(garden, 1, "First frost\n\nCovered the chard.")
        val vm = SearchViewModel(repo)
        show { SearchRoute(vm, null, {}, {}, {}) }
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("hero")
        awaitText("Canal walk")
        compose.onNodeWithText("First frost").assertDoesNotExist()
        field.performTextReplacement("walks")
        awaitText("Canal walk")
        field.performTextReplacement("zzzz")
        awaitText("Nothing matches.")
    }

    @Test
    fun `the lock screen takes every touch so nothing behind it can be tapped`() {
        var tapped = 0
        show {
            Box(Modifier.fillMaxSize()) {
                Button(onClick = { tapped++ }, modifier = Modifier.fillMaxSize()) { Text("Behind") }
                LockScreen(onUnlock = {})
            }
        }
        compose.onRoot().performTouchInput {
            click(topLeft)
            click(center.copy(y = height * 0.9f))
        }
        compose.waitForIdle()
        assertEquals(0, tapped)
    }

    @Test
    fun `calendar days up to today can be tapped even without entries`() {
        val month = YearMonth.now()
        val today = LocalDate.now()
        val tapped = mutableListOf<LocalDate>()
        show { MonthGrid(month, emptySet()) { tapped += it } }
        compose.onNodeWithContentDescription(Formats.day(today)).performClick()
        assertEquals(listOf(today), tapped)
        if (today.dayOfMonth < month.lengthOfMonth()) {
            compose.onNodeWithContentDescription(Formats.day(today.plusDays(1))).assertIsNotEnabled()
        }
    }

    @Test
    fun `renaming a tag needs a real new name`() {
        entry(journal, 0, "Canal walk", listOf("walks"))
        val vm = TagsViewModel(repo)
        show { TagsRoute(vm, {}) {} }
        awaitText("#walks")
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Rename").performClick()
        val field = compose.onNode(hasSetTextAction())
        compose.onNodeWithText("Save").assertIsNotEnabled()
        // "#" alone would normalise to nothing, which used to delete the tag.
        field.performTextReplacement("#")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        field.performTextReplacement("Hill Walks,")
        compose.onNodeWithText("Save").assertIsEnabled().performClick()
        await { store.allEntries().single().tags == listOf("hill-walks") }
    }

    @Test
    fun `the template editor asks before dropping changes and saves on Done`() {
        val t = Template(newId(), "Daily", "Today", emptyList(), null, 0)
        store.saveTemplate(t, dirty = false, serverRev = 1)
        var closed = 0
        val vm = TemplatesViewModel(repo)
        show { TemplateEditorRoute(vm, t.id) { closed++ } }
        awaitText("Daily")
        val name = compose.onNode(hasSetTextAction() and hasText("Daily"))
        name.performTextReplacement("Daily note")
        back()
        compose.onNodeWithText("Discard changes?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(0, closed)
        compose.onNodeWithText("Done").performClick()
        await { closed == 1 && store.template(t.id)?.name == "Daily note" }
        assertTrue(store.templates().size == 1)
    }

    @Test
    fun `an untouched template closes on back without asking`() {
        val t = Template(newId(), "Daily", "Today", emptyList(), null, 0)
        store.saveTemplate(t, dirty = false, serverRev = 1)
        var closed = 0
        val vm = TemplatesViewModel(repo)
        show { TemplateEditorRoute(vm, t.id) { closed++ } }
        awaitText("Daily")
        back()
        assertEquals(1, closed)
    }
}

/** Background saves are waited for in real time; a busy build machine can take many seconds over one. */
private const val WAIT_MS = 30_000L
