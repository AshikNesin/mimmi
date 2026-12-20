package groot.mobile.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.withContext
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import groot.kit.theme.S
import groot.mobile.AppContainer
import groot.mobile.R
import groot.mobile.data.db.EntrySummary
import groot.mobile.data.model.Template
import groot.mobile.feature.calendar.CalendarRoute
import groot.mobile.feature.calendar.CalendarViewModel
import groot.mobile.feature.editor.Capture
import groot.mobile.feature.entry.EntryRoute
import groot.mobile.feature.entry.EntryViewModel
import groot.mobile.feature.journal.JournalScreen
import groot.mobile.feature.journal.JournalViewModel
import groot.mobile.feature.media.MediaRoute
import groot.mobile.feature.media.MediaViewModel
import groot.mobile.feature.settings.SettingsRoute
import groot.mobile.feature.settings.SettingsViewModel
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.brand.Dims
import groot.mobile.ui.components.EmptyState
import groot.mobile.ui.components.Formats
import groot.mobile.ui.components.MimmiSheet
import groot.mobile.ui.components.SheetRow
import groot.mobile.ui.factory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.LocalDate

enum class Tab(val icon: ImageVector, val label: Int) {
    Journal(AppIcons.book, R.string.tab_journal),
    Calendar(AppIcons.calendar, R.string.tab_calendar),
    Media(AppIcons.grid, R.string.tab_media),
    Settings(AppIcons.settings, R.string.tab_settings),
}

/**
 * Journal · Calendar · + · Media · Settings (DESIGN.md §10.2). At 840 dp and wider the bar becomes a side rail
 * and Journal shows the list beside the open entry (S10).
 */
@Composable
fun MainShell(
    container: AppContainer,
    pendingTag: String?,
    onTagConsumed: () -> Unit,
    onOpenEntry: (String) -> Unit,
    onEditEntry: (String) -> Unit,
    onNew: (String) -> Unit,
    onVoice: () -> Unit,
    onSearch: (String?) -> Unit,
    onJournals: () -> Unit,
    onTags: () -> Unit,
    onTemplates: () -> Unit,
    onKey: () -> Unit,
    onAbout: () -> Unit,
    onAppLockChange: (Boolean) -> Unit,
    onDisconnected: () -> Unit,
) {
    val repo = container.repository
    var tab by rememberSaveable { mutableStateOf(Tab.Journal) }
    var newSheet by rememberSaveable { mutableStateOf(false) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var day by rememberSaveable { mutableStateOf<String?>(null) }
    val journalVm: JournalViewModel = viewModel(factory = factory { JournalViewModel(repo, container.prompts) })
    val thumb: (String?) -> java.io.File? = { repo.thumbFile(it) }
    val templatesFlow = remember { repo.store.version.map { repo.store.templates() }.flowOn(Dispatchers.IO) }
    val tagsFlow = remember { repo.store.version.map { repo.store.tags(repo.selectedJournal()) }.flowOn(Dispatchers.IO) }
    val templates by templatesFlow.collectAsStateWithLifecycle(emptyList())
    val tags by tagsFlow.collectAsStateWithLifecycle(emptyList())

    LaunchedEffect(pendingTag) {
        if (pendingTag != null) {
            tab = Tab.Journal
            journalVm.setTag(pendingTag)
            onTagConsumed()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= Dims.tabletBreakpoint
        val open: (String) -> Unit = { id -> if (wide && tab == Tab.Journal) openId = id else onOpenEntry(id) }

        val content: @Composable (Modifier) -> Unit = { mod ->
            Box(mod) {
                when (tab) {
                    Tab.Journal -> {
                        val state by journalVm.state.collectAsStateWithLifecycle()
                        val sync by journalVm.sync.collectAsStateWithLifecycle()
                        // On a tablet the pane beside the list shows the tapped entry, or the newest until one is tapped.
                        val shown = openId ?: state.entries.firstOrNull()?.id
                        val list: @Composable (Modifier) -> Unit = { m ->
                            JournalScreen(
                                state = state,
                                sync = sync,
                                tags = tags,
                                thumb = thumb,
                                selectedEntry = if (wide) shown else null,
                                onSelectJournal = journalVm::select,
                                onTag = journalVm::setTag,
                                onOpenEntry = open,
                                onSearch = { onSearch(null) },
                                onManageJournals = onJournals,
                                onManageTags = onTags,
                                onWritePrompt = { p -> onNew(Routes.editor(prompt = p)) },
                                onShufflePrompt = journalVm::shufflePrompt,
                                modifier = m,
                            )
                        }
                        if (wide) {
                            Row(Modifier.fillMaxSize()) {
                                list(Modifier.width(Dims.listPane).fillMaxHeight())
                                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                val id = shown
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    if (id == null) {
                                        EmptyState(stringResource(R.string.journal_empty), Modifier.align(Alignment.Center))
                                    } else {
                                        val vm: EntryViewModel = viewModel(key = "entry-$id", factory = factory { EntryViewModel(repo, id) })
                                        EntryRoute(vm, onBack = null, onEdit = onEditEntry, onTag = journalVm::setTag, onDeleted = { openId = null })
                                    }
                                }
                            }
                        } else {
                            list(Modifier.fillMaxSize())
                        }
                    }
                    Tab.Calendar -> {
                        val vm: CalendarViewModel = viewModel(factory = factory { CalendarViewModel(repo) })
                        CalendarRoute(vm, thumb, onOpenEntry, onTag = { t -> journalVm.setTag(t); tab = Tab.Journal }) { d, _ -> day = d.toString() }
                    }
                    Tab.Media -> {
                        val vm: MediaViewModel = viewModel(factory = factory { MediaViewModel(repo) })
                        MediaRoute(vm, thumb, onOpenEntry)
                    }
                    Tab.Settings -> {
                        val vm: SettingsViewModel = viewModel(factory = factory { SettingsViewModel(repo, container.themeMode) })
                        SettingsRoute(vm, container.buildInfo, onKey, onJournals, onTags, onTemplates, onAbout, onDisconnected, onAppLockChange)
                    }
                }
            }
        }

        if (wide) {
            Row(Modifier.fillMaxSize()) {
                Rail(tab, { tab = it }, { newSheet = true })
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                content(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                content(Modifier.weight(1f).fillMaxWidth())
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                BottomBar(tab, { tab = it }, { newSheet = true })
            }
        }
    }

    if (newSheet) {
        NewEntrySheet(
            templates = templates,
            onDismiss = { newSheet = false },
            onWrite = { onNew(Routes.editor()) },
            onVoice = onVoice,
            onPhoto = { onNew(Routes.editor(capture = Capture.Photo)) },
            onVideo = { onNew(Routes.editor(capture = Capture.Video)) },
            onLibrary = { onNew(Routes.editor(capture = Capture.Library)) },
            onTemplate = { t -> onNew(Routes.editor(template = t.id)) },
        )
    }
    day?.let { d ->
        val date = LocalDate.parse(d)
        // Read off the main thread; the sheet opens once the day's entries are known.
        val entries = produceState<List<EntrySummary>?>(null, d) {
            value = withContext(Dispatchers.IO) { repo.store.entries(groot.mobile.data.db.DiaryStore.Filter(journal = repo.selectedJournal(), date = date)) }
        }.value ?: return
        DaySheet(date, entries, { id -> day = null; onOpenEntry(id) }, { day = null; onNew(Routes.editor(date = date)) }) { day = null }
    }
}

@Composable
private fun NavItem(t: Tab, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(t.label)
    Column(
        modifier
            .clip(RoundedCornerShape(S.sm))
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(vertical = S.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val c = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant
        Icon(t.icon, null, tint = c)
        Text(label, style = MaterialTheme.typography.labelSmall, color = c, maxLines = 1)
    }
}

@Composable
private fun PlusButton(onClick: () -> Unit) {
    val label = stringResource(R.string.new_entry)
    Box(
        Modifier
            .size(Dims.fab)
            .clip(CircleShape)
            .background(Brand.accentContainer)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(AppIcons.plus, null, tint = Brand.onAccentContainer) }
}

@Composable
private fun BottomBar(tab: Tab, onTab: (Tab) -> Unit, onPlus: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding().padding(horizontal = S.sm, vertical = S.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NavItem(Tab.Journal, tab == Tab.Journal, { onTab(Tab.Journal) }, Modifier.weight(1f))
        NavItem(Tab.Calendar, tab == Tab.Calendar, { onTab(Tab.Calendar) }, Modifier.weight(1f))
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { PlusButton(onPlus) }
        NavItem(Tab.Media, tab == Tab.Media, { onTab(Tab.Media) }, Modifier.weight(1f))
        NavItem(Tab.Settings, tab == Tab.Settings, { onTab(Tab.Settings) }, Modifier.weight(1f))
    }
}

@Composable
private fun Rail(tab: Tab, onTab: (Tab) -> Unit, onPlus: () -> Unit) {
    Column(
        Modifier.width(Dims.railWidth).fillMaxHeight().statusBarsPadding().navigationBarsPadding().padding(vertical = S.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(S.lg),
    ) {
        PlusButton(onPlus)
        Tab.entries.forEach { t -> NavItem(t, tab == t, { onTab(t) }, Modifier.fillMaxWidth()) }
    }
}

/** Four tiles (Write in the accent, Voice note, Photo, Video), Choose from library, and a row of templates: two taps to capture. */
@Composable
private fun NewEntrySheet(
    templates: List<Template>,
    onDismiss: () -> Unit,
    onWrite: () -> Unit,
    onVoice: () -> Unit,
    onPhoto: () -> Unit,
    onVideo: () -> Unit,
    onLibrary: () -> Unit,
    onTemplate: (Template) -> Unit,
) {
    MimmiSheet(onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = S.lg), horizontalArrangement = Arrangement.spacedBy(S.sm)) {
            Tile(stringResource(R.string.write), AppIcons.pen, Brand.accentContainer, Brand.onAccentContainer, Modifier.weight(1f)) { onDismiss(); onWrite() }
            Tile(stringResource(R.string.voice_note), AppIcons.mic, null, null, Modifier.weight(1f)) { onDismiss(); onVoice() }
            Tile(stringResource(R.string.photo), AppIcons.image, null, null, Modifier.weight(1f)) { onDismiss(); onPhoto() }
            Tile(stringResource(R.string.video), AppIcons.video, null, null, Modifier.weight(1f)) { onDismiss(); onVideo() }
        }
        // Photos and videos already on the phone, picked together.
        SheetRow(stringResource(R.string.choose_from_library), { onDismiss(); onLibrary() }, leading = { Icon(AppIcons.grid, null) })
        if (templates.isNotEmpty()) {
            Text(
                stringResource(R.string.templates).uppercase(),
                style = groot.mobile.ui.brand.Type.label,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = S.xl, top = S.xl, bottom = S.sm),
            )
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = S.lg), horizontalArrangement = Arrangement.spacedBy(S.sm)) {
                templates.forEach { t ->
                    Row(
                        Modifier
                            .height(Dims.templateChip)
                            .clip(RoundedCornerShape(S.cornerRadius))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable(role = Role.Button) { onDismiss(); onTemplate(t) }
                            .padding(horizontal = S.lg),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(S.xs),
                    ) {
                        Icon(AppIcons.template, null, Modifier.size(S.lg))
                        Text(t.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(text: String, icon: ImageVector, bg: Color?, fg: Color?, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .height(Dims.sheetTile)
            .clip(RoundedCornerShape(S.cornerRadius))
            .background(bg ?: MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(S.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(S.sm, Alignment.CenterVertically),
    ) {
        Icon(icon, null, tint = fg ?: MaterialTheme.colorScheme.onBackground)
        Text(text, style = MaterialTheme.typography.labelLarge, color = fg ?: MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DaySheet(date: LocalDate, entries: List<EntrySummary>, onOpen: (String) -> Unit, onWrite: () -> Unit, onDismiss: () -> Unit) {
    MimmiSheet(onDismiss, Formats.day(date)) {
        entries.forEach { e -> SheetRow(e.title.ifEmpty { e.preview.ifEmpty { Formats.time(e.time) } }, { onOpen(e.id) }, trailing = Formats.time(e.time)) }
        SheetRow(stringResource(R.string.write_on_day), onWrite, leading = { Icon(AppIcons.plus, null, tint = Brand.accent) })
    }
}
