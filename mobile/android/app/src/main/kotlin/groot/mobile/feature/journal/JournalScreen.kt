package groot.mobile.feature.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.data.db.EntrySummary
import groot.mobile.data.db.TagCount
import groot.mobile.data.sync.SyncError
import groot.mobile.data.sync.SyncStatus
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.brand.Dims
import groot.mobile.ui.brand.Type
import groot.mobile.ui.components.EmptyState
import groot.mobile.ui.components.Formats
import groot.mobile.ui.components.JournalLabel
import groot.mobile.ui.components.JournalSwitcherSheet
import groot.mobile.ui.components.SectionLabel
import groot.mobile.ui.components.TagChip
import groot.mobile.ui.components.TagFilterSheet
import groot.mobile.ui.components.Thumbnail
import java.io.File
import java.time.YearMonth

/** What a row needs to show its thumbnail; the screen stays free of file logic. */
typealias ThumbLookup = (String?) -> File?

@Composable
fun JournalScreen(
    state: JournalState,
    sync: SyncStatus,
    tags: List<TagCount>,
    thumb: ThumbLookup,
    selectedEntry: String?,
    onSelectJournal: (String?) -> Unit,
    onTag: (String?) -> Unit,
    onOpenEntry: (String) -> Unit,
    onSearch: () -> Unit,
    onManageJournals: () -> Unit,
    onManageTags: () -> Unit,
    onWritePrompt: (String) -> Unit,
    onShufflePrompt: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var switcher by rememberSaveable { mutableStateOf(false) }
    var tagSheet by rememberSaveable { mutableStateOf(false) }
    val groups = remember(state.entries) { state.entries.groupBy { YearMonth.from(it.time) } }

    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = S.xxl * 3)) {
        item(key = "header") {
            Column(Modifier.statusBarsPadding().padding(start = S.lg, end = S.sm, top = S.md)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(S.sm))
                            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.switch_journal)) { switcher = true }
                            .padding(vertical = S.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            state.title ?: stringResource(R.string.all_entries),
                            style = Type.screenTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                        )
                        Icon(AppIcons.chevronDown, contentDescription = null, modifier = Modifier.padding(start = S.xs))
                    }
                    IconButton(onClick = onSearch) { Icon(AppIcons.search, stringResource(R.string.search)) }
                    IconButton(onClick = { tagSheet = true }) { Icon(AppIcons.tag, stringResource(R.string.filter_by_tag)) }
                }
                StatusLine(sync)
                if (state.tag != null) {
                    Row(Modifier.padding(top = S.sm)) { TagChip(state.tag, active = true, onClick = { onTag(null) }, trailing = AppIcons.close) }
                }
            }
        }
        if (state.tag == null) {
            item(key = "prompt") { PromptCard(state.prompt, onWrite = { onWritePrompt(state.prompt) }, onShuffle = onShufflePrompt) }
            if (state.lookingBack.isNotEmpty()) {
                item(key = "back") { LookingBackCard(state.lookingBack, onOpenEntry) }
            }
        }
        if (state.loaded && state.entries.isEmpty()) {
            item(key = "empty") {
                EmptyState(stringResource(if (state.tag != null) R.string.journal_empty_tag else R.string.journal_empty))
            }
        }
        groups.forEach { (month, entries) ->
            item(key = "m$month") {
                SectionLabel(
                    Formats.month(month),
                    Modifier
                        .padding(start = S.lg, top = S.xl, bottom = S.sm)
                        .semantics { heading() },
                )
            }
            items(entries, key = { it.id }) { e ->
                EntryRow(
                    e,
                    journal = if (state.selected == null && state.journals.size > 1) state.journalOf(e.journalId) else null,
                    thumb = thumb(e.thumbBlob),
                    selected = e.id == selectedEntry,
                    onClick = { onOpenEntry(e.id) },
                    onTag = onTag,
                )
            }
        }
    }

    if (switcher) {
        JournalSwitcherSheet(
            journals = state.journals,
            counts = state.counts,
            selected = state.selected,
            allowAll = true,
            onSelect = onSelectJournal,
            onManage = onManageJournals,
            onDismiss = { switcher = false },
        )
    }
    if (tagSheet) TagFilterSheet(tags, state.tag, onTag, onManageTags) { tagSheet = false }
}

@Composable
fun StatusLine(sync: SyncStatus) {
    val text = when {
        sync.error == SyncError.Offline -> stringResource(R.string.status_offline)
        sync.error == SyncError.Unauthorized -> stringResource(R.string.status_unauthorized)
        sync.error == SyncError.Server -> stringResource(R.string.status_server)
        sync.pending > 0 -> pluralStringResource(R.plurals.status_pending, sync.pending, sync.pending)
        sync.running -> stringResource(R.string.status_syncing)
        sync.lastSyncAt != null -> stringResource(R.string.status_synced, relative(sync.lastSyncAt))
        else -> stringResource(R.string.status_encrypted)
    }
    val bad = if (sync.undecryptable > 0) " · " + pluralStringResource(R.plurals.status_undecryptable, sync.undecryptable, sync.undecryptable) else ""
    Text(
        text + bad,
        style = MaterialTheme.typography.bodySmall,
        color = if (sync.error != null) Brand.danger else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun relative(at: Long): String {
    val mins = (System.currentTimeMillis() - at) / 60_000
    return when {
        mins < 1 -> stringResource(R.string.just_now)
        mins < 60 -> pluralStringResource(R.plurals.minutes_ago, mins.toInt(), mins.toInt())
        mins < 60 * 24 -> pluralStringResource(R.plurals.hours_ago, (mins / 60).toInt(), (mins / 60).toInt())
        else -> pluralStringResource(R.plurals.days_ago, (mins / 1440).toInt(), (mins / 1440).toInt())
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier
            .padding(horizontal = S.lg, vertical = S.sm)
            .fillMaxWidth()
            .clip(RoundedCornerShape(S.cornerRadius))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(S.lg),
        verticalArrangement = Arrangement.spacedBy(S.sm),
    ) { content() }
}

@Composable
fun PromptCard(prompt: String, onWrite: () -> Unit, onShuffle: () -> Unit) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(stringResource(R.string.prompt_of_the_day), Modifier.weight(1f), accent = true)
            IconButton(onClick = onShuffle) { Icon(AppIcons.shuffle, stringResource(R.string.prompt_shuffle)) }
        }
        Text(
            prompt,
            style = Type.h3,
            modifier = Modifier
                .heightIn(min = S.touchTarget)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.prompt_write), onClick = onWrite),
        )
        TextButton(onClick = onWrite, contentPadding = PaddingValues()) {
            Text(stringResource(R.string.prompt_write), color = Brand.accent)
        }
    }
}

@Composable
fun LookingBackCard(entries: List<EntrySummary>, onOpen: (String) -> Unit) {
    Card {
        SectionLabel(stringResource(R.string.looking_back), accent = true)
        entries.take(3).forEach { e ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = S.touchTarget)
                    .clickable(role = Role.Button) { onOpen(e.id) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(S.md),
            ) {
                Text(e.time.year.toString(), style = Type.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(e.title.ifEmpty { e.preview }.ifEmpty { "—" }, style = Type.listTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun EntryRow(
    e: EntrySummary,
    journal: groot.mobile.data.model.Journal?,
    thumb: File?,
    selected: Boolean,
    onClick: () -> Unit,
    onTag: (String) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) Brand.accentTint else MaterialTheme.colorScheme.background)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = S.lg, vertical = S.md),
        horizontalArrangement = Arrangement.spacedBy(S.md),
    ) {
        Column(Modifier.width(Dims.dayColumn), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(e.time.dayOfMonth.toString(), style = Type.dayNumber)
            Text(Formats.weekday(e.time), style = Type.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(S.xxs)) {
            if (journal != null) JournalLabel(journal)
            val title = e.title.ifEmpty { stringResource(if (e.attachmentCount > 0) R.string.media_entry else R.string.untitled) }
            Text(title, style = Type.listTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (e.preview.isNotEmpty()) {
                Text(e.preview, style = Type.preview, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            val meta = listOfNotNull(Formats.time(e.time), e.place).joinToString(" · ")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(S.xs)) {
                Text(meta, style = Type.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (e.hasVoice) Icon(AppIcons.mic, stringResource(R.string.voice_note), Modifier.width(S.lg), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (e.tags.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(S.xs), verticalArrangement = Arrangement.spacedBy(S.xs), modifier = Modifier.padding(top = S.xs)) {
                    e.tags.forEach { t -> TagChip(t, onClick = { onTag(t) }) }
                }
            }
        }
        if (e.thumbBlob != null) {
            Thumbnail(thumb, Dims.thumbnail)
        } else {
            Spacer(Modifier.width(S.xxs))
        }
    }
}
