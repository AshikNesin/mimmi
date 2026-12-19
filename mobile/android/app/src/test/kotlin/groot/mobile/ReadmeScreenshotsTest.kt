package groot.mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import groot.kit.theme.GrootTheme
import groot.kit.theme.ThemeMode
import groot.mobile.data.media.MediaImporter
import groot.mobile.data.model.Attachment
import groot.mobile.data.model.Entry
import groot.mobile.data.model.Journal
import groot.mobile.data.model.MediaKind
import groot.mobile.data.model.Template
import groot.mobile.data.model.newId
import groot.mobile.feature.editor.EditorRoute
import groot.mobile.feature.editor.EditorViewModel
import groot.mobile.feature.entry.EntryRoute
import groot.mobile.feature.entry.EntryViewModel
import groot.mobile.feature.search.SearchRoute
import groot.mobile.feature.search.SearchViewModel
import groot.mobile.navigation.MainShell
import groot.mobile.ui.brand.BrandPalette
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * The README screenshots. Every journal, entry, tag, place and photo here is invented sample data, seeded into
 * the app's own local store; nothing touches a server. Images are written only in record mode
 * (`pnpm screenshots`, i.e. `:app:recordRoborazziDebug`); a normal test run just renders the screens.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ReadmeScreenshotsTest {
    @get:Rule
    val compose = createComposeRule()

    private val container get() = ApplicationProvider.getApplicationContext<GrootMobileApp>().container
    private val repo get() = container.repository
    private val today = LocalDate.now()
    private val zone = ZoneId.systemDefault()

    private lateinit var ferryId: String
    private lateinit var reviewId: String

    @Before
    fun seed() {
        val store = container.store
        val journal = Journal(newId(), "Journal", "blue", 0)
        val travel = Journal(newId(), "Travel", "teal", 1)
        val garden = Journal(newId(), "Garden", "green", 2)
        val reading = Journal(newId(), "Reading", "violet", 3)
        listOf(journal, travel, garden, reading).forEach { store.saveJournal(it, dirty = false, serverRev = 1) }
        Template.starters().forEach { store.saveTemplate(it, dirty = false, serverRev = 1) }

        fun entry(
            j: Journal,
            daysAgo: Long,
            time: String,
            text: String,
            tags: List<String> = emptyList(),
            place: String? = null,
            attachments: List<Attachment> = emptyList(),
        ): String {
            val at = today.minusDays(daysAgo).atTime(LocalTime.parse(time)).atZone(zone).toOffsetDateTime()
            val e = Entry(newId(), j.id, at, at, zone.id, text, tags, place, attachments)
            store.saveEntry(e, dirty = false, serverRev = 1)
            return e.id
        }

        entry(
            journal, 0, "08:12",
            "Slow Saturday\n\nCoffee on the balcony before anyone else was up. The fig tree has dropped its last leaves and the street was quiet enough to hear the bakery shutters go up.",
            listOf("morning", "home"), "Home",
        )
        entry(
            garden, 1, "16:40",
            "First frost on the beds\n\nCovered the chard with fleece and pulled the last of the beetroot. Next year: more garlic, fewer courgettes.",
            listOf("garden"), "Allotment", listOf(photo(Palette.Frost)),
        )
        ferryId = entry(
            travel, 3, "11:05",
            """
            Notes from the ferry

            The crossing took just under two hours. I found a seat by the window and watched the islands slide past, each one a little greener than the last.

            ## Things worth remembering

            - The **lighthouse café** on the pier does a very good coffee
            - Ferries leave on the hour until six

            > The sea was flat enough to read on deck.

            - [x] Postcards for the neighbours
            - [ ] Find the walking trail to the north cove
            """.trimIndent(),
            listOf("travel", "islands"), "Harbour ferry", listOf(photo(Palette.Sea)),
        )
        entry(
            reading, 5, "22:30",
            "Finished The Salt Road\n\nSlow start, but the last hundred pages were worth it. The chapter on the lighthouse winter will stay with me.",
            listOf("books"),
        )
        entry(
            journal, 6, "18:20",
            "Walk home along the canal\n\nRecorded a few thoughts on the way back. The herons were out again.",
            listOf("walks"), "Canal path",
            listOf(Attachment(newId(), null, null, MediaKind.Voice, "audio/mp4", "voice.m4a", 120_000, 94_000, 0, 0, "k", null, null)),
        )
        reviewId = entry(
            journal, 8, "19:00",
            """
            Weekly review

            ## Wins

            - Finally fixed the squeaky gate
            - Three mornings of writing before work

            ## Lessons

            - Less coffee after lunch, *better* sleep

            ## Next week

            - [x] Book the train for the coast
            - [ ] Repot the lemon tree
            - [ ] Call the plumber about the radiator
            """.trimIndent(),
            listOf("weekly"),
        )
        entry(
            journal, 11, "10:15",
            "Bread, attempt four\n\nLonger proof, hotter oven. The crust finally crackles. Ate half of it with butter while it was still warm, with a second coffee.",
            listOf("cooking", "home"), "Home", listOf(photo(Palette.Bread)),
        )
        entry(
            travel, 15, "20:45",
            "Lantern market\n\nPaper lanterns strung across the square, hot chestnuts and a brass band that only knew four songs.",
            listOf("travel"), "Old town square", listOf(photo(Palette.Dusk)),
        )
        entry(
            garden, 20, "09:30",
            "Seed catalogue arrived\n\nCircled far too many tomatoes again. Coffee and a pencil, the best kind of planning.",
            listOf("garden", "planning"),
        )
        entry(
            reading, 34, "21:10",
            "Started The Glass Orchard\n\nA quiet novel about a family of glassmakers. Promising first chapter.",
            listOf("books"),
        )
        entry(
            journal, 365, "14:00",
            "Snow day\n\nThe whole street came out with sledges. Soup, a fire and an old film.",
            listOf("winter"), "Home",
        )
        entry(
            journal, 365 * 2 + 1, "17:30",
            "Moved the desk to the window\n\nBetter light, and I can see the plane tree from here.",
            listOf("home"), "Home",
        )
    }

    @Test
    fun journal() = shot("journal") { MainShellForShots() }

    @Test
    fun journalDark() = shot("journal_dark", ThemeMode.Dark) { MainShellForShots() }

    @Test
    fun entry() {
        val vm = EntryViewModel(repo, ferryId)
        shot("entry") { EntryRoute(vm, onBack = {}, onEdit = {}, onTag = {}, onDeleted = {}) }
    }

    @Test
    fun entryDark() {
        val vm = EntryViewModel(repo, ferryId)
        shot("entry_dark", ThemeMode.Dark) { EntryRoute(vm, onBack = {}, onEdit = {}, onTag = {}, onDeleted = {}) }
    }

    @Test
    fun editor() {
        val vm = EditorViewModel(repo, reviewId, null, null, null)
        shot("editor") { EditorScreenForShots(vm) }
    }

    @Composable
    private fun EditorScreenForShots(vm: EditorViewModel) {
        EditorRoute(
            viewModel = vm,
            captureDir = container.files.capture,
            thumb = { repo.thumbFile(it) },
            initialCapture = null,
            recording = null,
            onRecordingConsumed = {},
            onRecordVoice = {},
            onClose = {},
        )
    }

    @Test
    fun calendar() {
        render(ThemeMode.Light) { MainShellForShots() }
        compose.onNodeWithText("Calendar").performClick()
        settle()
        compose.onRoot().captureRoboImage(path("calendar"))
    }

    @Test
    fun search() {
        val vm = SearchViewModel(repo)
        vm.update { it.copy(text = "coffee") }
        shot("search") { SearchRoute(vm, null, {}, {}, {}) }
    }

    // ---------- helpers ----------

    @Composable
    private fun MainShellForShots() {
        MainShell(
            container = container,
            pendingTag = null,
            onTagConsumed = {},
            onOpenEntry = {},
            onEditEntry = {},
            onNew = {},
            onVoice = {},
            onSearch = {},
            onJournals = {},
            onTags = {},
            onTemplates = {},
            onKey = {},
            onAbout = {},
            onAppLockChange = {},
            onDisconnected = {},
        )
    }

    private fun render(mode: ThemeMode, content: @Composable () -> Unit) {
        compose.setContent {
            GrootTheme(mode = mode, palette = BrandPalette) {
                // The window behind is light; the app's NavHost paints each screen's background the same way.
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
            }
        }
        settle()
    }

    private fun shot(name: String, mode: ThemeMode = ThemeMode.Light, content: @Composable () -> Unit) {
        render(mode, content)
        compose.onRoot().captureRoboImage(path(name))
    }

    /** View models and images load on Dispatchers.IO, which the compose clock does not wait for. */
    private fun settle() {
        repeat(6) {
            compose.waitForIdle()
            Thread.sleep(150)
            compose.mainClock.advanceTimeBy(500)
        }
        compose.waitForIdle()
    }

    private fun path(name: String) = "build/outputs/roborazzi/readme/$name.png"

    // ---------- invented photos: flat painted landscapes, no real images ----------

    private enum class Palette(val skyTop: Long, val skyBottom: Long, val sun: Long, val far: Long, val near: Long) {
        Sea(0xFF7FB3D5, 0xFFF6DDB8, 0xFFFFF3D6, 0xFF5D8AA8, 0xFF2E5E7E),
        Frost(0xFFB9C9D6, 0xFFEFF2F4, 0xFFFFFFFF, 0xFF9DB0A3, 0xFF5E7D69),
        Bread(0xFFE8C9A0, 0xFFF7EBDD, 0xFFFFF8EE, 0xFFC98E52, 0xFF8C5A2B),
        Dusk(0xFF2B2D5C, 0xFFE58F65, 0xFFFFD27A, 0xFF6B4A6E, 0xFF2E2440),
    }

    private fun photo(p: Palette): Attachment {
        val blob = newId()
        val thumb = newId()
        val w = 1200
        val h = 900
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h * 0.7f, p.skyTop.toInt(), p.skyBottom.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null
        paint.color = p.sun.toInt()
        c.drawCircle(w * 0.7f, h * 0.38f, h * 0.09f, paint)
        fun hill(base: Float, amp: Float, phase: Float, color: Long) {
            val path = Path().apply {
                moveTo(0f, h.toFloat())
                var x = 0f
                while (x <= w) {
                    lineTo(x, base + amp * kotlin.math.sin((x / w) * 2 * Math.PI.toFloat() + phase))
                    x += 20f
                }
                lineTo(w.toFloat(), h.toFloat())
                close()
            }
            paint.color = color.toInt()
            c.drawPath(path, paint)
        }
        hill(h * 0.62f, h * 0.05f, 0.6f, p.far)
        hill(h * 0.76f, h * 0.06f, 2.4f, p.near)
        val files = container.files
        files.original(blob).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val small = Bitmap.createScaledBitmap(bmp, w / 4, h / 4, true)
        files.thumb(thumb).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        // Decode once on the test thread. Robolectric's native graphics sets up its JNI class cache on first
        // use and aborts if that first use is on a background thread, where LocalImage decodes.
        MediaImporter.decodeSampled(files.thumb(thumb), 256)
        android.media.ExifInterface(files.thumb(thumb).absolutePath)
        return Attachment(blob, thumb, null, MediaKind.Photo, "image/jpeg", "photo.jpg", files.original(blob).length(), 0, w, h, "k", "k", null)
    }
}
