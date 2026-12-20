package groot.mobile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureScreenRoboImage
import groot.kit.theme.GrootTheme
import groot.kit.theme.ThemeMode
import groot.mobile.data.model.Attachment
import groot.mobile.data.model.Entry
import groot.mobile.data.model.Journal
import groot.mobile.data.model.MediaKind
import groot.mobile.data.model.Template
import groot.mobile.data.model.newId
import groot.mobile.data.sync.SyncError
import groot.mobile.data.sync.SyncStatus
import groot.mobile.feature.editor.EditorRoute
import groot.mobile.feature.editor.EditorViewModel
import groot.mobile.feature.entry.EntryRoute
import groot.mobile.feature.entry.EntryViewModel
import groot.mobile.feature.journal.StatusLine
import groot.mobile.feature.journals.JournalsRoute
import groot.mobile.feature.journals.JournalsViewModel
import groot.mobile.feature.lock.LockScreen
import groot.mobile.feature.onboarding.ConnectScreen
import groot.mobile.feature.onboarding.OnboardingError
import groot.mobile.feature.onboarding.OnboardingState
import groot.mobile.feature.onboarding.RecoveryKeyScreen
import groot.mobile.feature.onboarding.UnlockScreen
import groot.mobile.feature.search.SearchRoute
import groot.mobile.feature.search.SearchViewModel
import groot.mobile.feature.tags.TagsRoute
import groot.mobile.feature.tags.TagsViewModel
import groot.mobile.feature.templates.TemplateEditorRoute
import groot.mobile.feature.templates.TemplatesRoute
import groot.mobile.feature.templates.TemplatesViewModel
import groot.mobile.navigation.MainShell
import groot.mobile.ui.brand.BrandPalette
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Screens and states the README screenshots do not show: empty states, sheets, dialogs, errors, onboarding,
 * settings, long content and the tablet layout. All data is invented. Like the README screenshots, this only runs
 * when recording (`:app:recordRoborazziDebug`); images go to build/outputs/roborazzi/audit/.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class AuditScreenshotsTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val container get() = ApplicationProvider.getApplicationContext<GrootMobileApp>().container
    private val repo get() = container.repository
    private val store get() = container.store
    private val zone = ZoneId.systemDefault()

    private fun journal(name: String = "Journal", color: String = "blue", order: Int = 0) =
        Journal(newId(), name, color, order).also { store.saveJournal(it, dirty = false, serverRev = 1) }

    private fun entry(j: Journal, daysAgo: Long, text: String, tags: List<String> = emptyList(), place: String? = null, attachments: List<Attachment> = emptyList()): Entry {
        val at = LocalDate.now().minusDays(daysAgo).atTime(LocalTime.of(9, 30)).atZone(zone).toOffsetDateTime()
        return Entry(newId(), j.id, at, at, zone.id, text, tags, place, attachments).also { store.saveEntry(it, dirty = false, serverRev = 1) }
    }

    private fun voice() = Attachment(newId(), null, null, MediaKind.Voice, "audio/mp4", "voice.m4a", 120_000, 94_000, 0, 0, "k", null, null)

    private fun seedSome(): Pair<Journal, Entry> {
        val j = journal()
        val g = journal("Garden", "green", 1)
        Template.starters().forEach { store.saveTemplate(it, dirty = false, serverRev = 1) }
        entry(g, 1, "First frost\n\nCovered the chard.", listOf("garden"), "Allotment")
        entry(j, 2, "Walk home\n\nRecorded a few thoughts.", listOf("walks"), null, listOf(voice()))
        val long = entry(
            j, 0,
            "A very long title that keeps going well past the width of a phone screen to see how the list and the reading view wrap it\n\n" +
                "Body with a [link](https://example.com), `code`, ~~struck~~ and _italic_ text.\n\n1. One\n2. Two\n\n```\nval x = 1\n```\n\n---\n\n- [ ] Unticked\n- [x] Ticked",
            listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "a-rather-long-tag-name", "ten"),
            "A place with quite a long name, Somewhere far away",
        )
        entry(j, 3, "", emptyList(), null, listOf(voice()))
        entry(j, 4, "just one line without anything else")
        return j to long
    }

    @Composable
    private fun Shell() {
        MainShell(
            container = container, pendingTag = null, onTagConsumed = {}, onOpenEntry = {}, onEditEntry = {}, onNew = {}, onVoice = {},
            onSearch = {}, onJournals = {}, onTags = {}, onTemplates = {}, onKey = {}, onAbout = {}, onAppLockChange = {}, onDisconnected = {},
        )
    }

    @Composable
    private fun Editor(vm: EditorViewModel) {
        EditorRoute(vm, container.files.capture, { repo.thumbFile(it) }, null, null, {}, {}, {})
    }

    // ---------- onboarding ----------

    @Test fun onboardingConnect() = shot("onboarding_connect") { ConnectScreen(OnboardingState(), {}, {}, {}) }

    @Test fun onboardingError() = shot("onboarding_error", ThemeMode.Dark) {
        ConnectScreen(OnboardingState(url = "mimmi.example.ts.net", token = "secret", error = OnboardingError.Unreachable), {}, {}, {})
    }

    @Test fun onboardingKey() = shot("onboarding_key") {
        RecoveryKeyScreen("MIMI-ABCD-EFGH-JKLM-NPQR-STUV-WXYZ-2345-6789-ABCD-EFGH-JKLM-NPQR-STUV", saved = false, onSavedChange = {}, onContinue = {})
    }

    @Test fun onboardingUnlock() = shot("onboarding_unlock") {
        UnlockScreen(OnboardingState(key = "MIMI-ABCD", error = OnboardingError.Typo), {}, {}, {})
    }

    @Test fun keyFromSettings() = shot("settings_key") {
        RecoveryKeyScreen("MIMI-ABCD-EFGH-JKLM-NPQR-STUV-WXYZ-2345-6789-ABCD-EFGH-JKLM-NPQR-STUV", saved = true, onSavedChange = {}, onContinue = null, onClose = {})
    }

    @Test fun lock() = shot("lock", ThemeMode.Dark) { LockScreen(onUnlock = {}) }

    // ---------- main tabs ----------

    @Test fun journalEmpty() {
        journal()
        shot("journal_empty") { Shell() }
    }

    @Test fun journalLongContent() {
        seedSome()
        shot("journal_long") { Shell() }
    }

    @Config(qualifiers = "w1280dp-h800dp-xhdpi")
    @Test fun journalTablet() {
        seedSome()
        shot("journal_tablet") { Shell() }
    }

    @Test fun newEntrySheet() {
        seedSome()
        render { Shell() }
        compose.onNodeWithContentDescription("New entry").performClick()
        capture("new_entry_sheet")
    }

    @Test fun journalSwitcher() {
        seedSome()
        render { Shell() }
        compose.onNodeWithText("All entries").performClick()
        capture("journal_switcher")
    }

    @Test fun tagFilterSheet() {
        seedSome()
        render { Shell() }
        compose.onNodeWithContentDescription("Filter by tag").performClick()
        capture("tag_filter_sheet")
    }

    @Test fun calendarEmptyAndMedia() {
        journal()
        render { Shell() }
        compose.onNodeWithText("Calendar").performClick()
        capture("calendar_empty")
        compose.onNodeWithText("Media").performClick()
        capture("media_empty")
    }

    @Test fun mediaWithVoice() {
        seedSome()
        render(ThemeMode.Dark) { Shell() }
        compose.onNodeWithText("Media").performClick()
        capture("media_dark")
    }

    @Test fun settings() {
        journal()
        container.prefs.update { it.copy(serverUrl = "https://mimmi.example.ts.net", reminder = true, appLock = true) }
        render { Shell() }
        compose.onNodeWithText("Settings").performClick()
        capture("settings")
    }

    @Test fun settingsDark() {
        journal()
        container.prefs.update { it.copy(serverUrl = "https://mimmi.example.ts.net") }
        render(ThemeMode.Dark) { Shell() }
        compose.onNodeWithText("Settings").performClick()
        capture("settings_dark")
    }

    @Test fun statusLines() = shot("status_lines") {
        androidx.compose.foundation.layout.Column(Modifier.background(MaterialTheme.colorScheme.background)) {
            StatusLine(SyncStatus(error = SyncError.Offline, pending = 3))
            StatusLine(SyncStatus(error = SyncError.Unauthorized))
            StatusLine(SyncStatus(pending = 2))
            StatusLine(SyncStatus(lastSyncAt = System.currentTimeMillis() - 5 * 60_000, undecryptable = 1))
        }
    }

    // ---------- entry and editor ----------

    @Test fun entryLong() {
        val (_, e) = seedSome()
        val vm = EntryViewModel(repo, e.id)
        shot("entry_long") { EntryRoute(vm, onBack = {}, onEdit = {}, onTag = {}, onDeleted = {}) }
    }

    @Test fun entryDeleteDialog() {
        val (_, e) = seedSome()
        val vm = EntryViewModel(repo, e.id)
        render(ThemeMode.Dark) { EntryRoute(vm, onBack = {}, onEdit = {}, onTag = {}, onDeleted = {}) }
        compose.onNodeWithContentDescription("Delete").performClick()
        capture("entry_delete_dialog_dark")
    }

    @Test fun entryGone() {
        journal()
        val vm = EntryViewModel(repo, "missing")
        shot("entry_gone") { EntryRoute(vm, onBack = {}, onEdit = {}, onTag = {}, onDeleted = {}) }
    }

    @Test fun editorNew() {
        journal()
        val vm = EditorViewModel(repo, null, null, null, null)
        shot("editor_new") { Editor(vm) }
    }

    @Test fun editorPromptDark() {
        journal()
        val vm = EditorViewModel(repo, null, null, "What is a fear you have outgrown?", null)
        shot("editor_prompt_dark", ThemeMode.Dark) { Editor(vm) }
    }

    @Test fun editorWithAttachmentAndSheets() {
        val j = journal()
        val e = entry(j, 0, "Canal walk\n\nHerons again.", listOf("walks", "herons", "evening", "canal", "long-tag-name"), "Canal path", listOf(voice()))
        val vm = EditorViewModel(repo, e.id, null, null, null)
        render { Editor(vm) }
        capture("editor_attachment")
        compose.onNodeWithText("#walks", substring = true).performClick()
        capture("editor_tag_sheet")
    }

    @Test fun editorPlaceSheet() {
        val j = journal()
        entry(j, 1, "Elsewhere", emptyList(), "Allotment")
        val e = entry(j, 0, "Canal walk", emptyList(), "Canal path")
        val vm = EditorViewModel(repo, e.id, null, null, null)
        render { Editor(vm) }
        compose.onNodeWithText("Canal path").performClick()
        capture("editor_place_sheet")
    }

    @Test fun editorDiscardDialog() {
        journal()
        val vm = EditorViewModel(repo, null, null, null, null)
        render { Editor(vm) }
        compose.onNode(hasSetTextAction()).performTextInput("Half a thought")
        compose.onNodeWithContentDescription("Close").performClick()
        capture("editor_discard_dialog")
    }

    @Test fun editorDatePicker() {
        journal()
        val vm = EditorViewModel(repo, null, null, null, null)
        render { Editor(vm) }
        compose.onNodeWithText("Done").assertExists()
        compose.onAllNodesWithContentDescription("Close").onFirst().assertExists()
        compose.onNode(androidx.compose.ui.test.hasClickAction() and androidx.compose.ui.test.hasText(LocalDate.now().year.toString(), substring = true)).performClick()
        capture("editor_date_picker")
    }

    // ---------- search and management ----------

    @Test fun searchEmptyAndNone() {
        seedSome()
        val vm = SearchViewModel(repo)
        render { SearchRoute(vm, null, {}, {}, {}) }
        capture("search_start")
        compose.onNode(hasSetTextAction()).performTextInput("zzzz")
        capture("search_none")
    }

    @Test fun journalsAndDelete() {
        seedSome()
        val vm = JournalsViewModel(repo)
        render { JournalsRoute(vm) {} }
        capture("journals")
        compose.onAllNodesWithContentDescription("More").onFirst().performClick()
        capture("journals_menu")
        compose.onNodeWithText("Delete").performClick()
        capture("journals_delete")
    }

    @Test fun journalAdd() {
        seedSome()
        val vm = JournalsViewModel(repo)
        render(ThemeMode.Dark) { JournalsRoute(vm) {} }
        compose.onNodeWithContentDescription("New journal").performClick()
        capture("journal_add_dark")
    }

    @Test fun tagsAndRename() {
        seedSome()
        val vm = TagsViewModel(repo)
        render { TagsRoute(vm, {}) {} }
        capture("tags")
        compose.onAllNodesWithContentDescription("More").onFirst().performClick()
        compose.onNodeWithText("Rename").performClick()
        capture("tags_rename")
    }

    @Test fun tagsEmpty() {
        journal()
        val vm = TagsViewModel(repo)
        shot("tags_empty") { TagsRoute(vm, {}) {} }
    }

    @Test fun templates() {
        seedSome()
        val vm = TemplatesViewModel(repo)
        render { TemplatesRoute(vm, {}) {} }
        capture("templates")
        compose.onAllNodesWithContentDescription("More").onFirst().performClick()
        capture("templates_menu")
    }

    @Test fun templateEditor() {
        seedSome()
        val vm = TemplatesViewModel(repo)
        val id = store.templates().first().id
        shot("template_editor") { TemplateEditorRoute(vm, id) {} }
    }

    @Test fun templateNew() {
        seedSome()
        val vm = TemplatesViewModel(repo)
        shot("template_new", ThemeMode.Dark) { TemplateEditorRoute(vm, null) {} }
    }

    // ---------- helpers ----------

    private fun render(mode: ThemeMode = ThemeMode.Light, content: @Composable () -> Unit) {
        compose.setContent {
            GrootTheme(mode = mode, palette = BrandPalette) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
            }
        }
        settle()
    }

    private fun shot(name: String, mode: ThemeMode = ThemeMode.Light, content: @Composable () -> Unit) {
        render(mode, content)
        capture(name)
    }

    /** The whole screen, so sheets and dialogs (their own windows) are in the picture. */
    private fun capture(name: String) {
        settle()
        captureScreenRoboImage("build/outputs/roborazzi/audit/$name.png")
    }

    private fun settle() {
        repeat(6) {
            compose.waitForIdle()
            Thread.sleep(150)
            compose.mainClock.advanceTimeBy(500)
        }
        compose.waitForIdle()
    }
}
