package groot.mobile.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.data.DiaryRepository
import groot.mobile.data.db.DiaryStore
import groot.mobile.data.db.EntrySummary
import groot.mobile.data.db.TagCount
import groot.mobile.data.model.Journal
import groot.mobile.data.model.Markdown
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.brand.Type
import groot.mobile.ui.components.EmptyState
import groot.mobile.ui.components.Formats
import groot.mobile.ui.components.JournalDot
import groot.mobile.ui.components.JournalSwitcherSheet
import groot.mobile.ui.components.TagFilterSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

data class SearchQuery(val text: String = "", val journal: String? = null, val tag: String? = null, val from: LocalDate? = null, val to: LocalDate? = null) {
    val active: Boolean get() = text.isNotBlank() || journal != null || tag != null || from != null
}

data class SearchResult(val entry: EntrySummary, val snippet: AnnotatedString)

private const val MATCH = "match"

/** Paints the snippet's matches with [tint]; done at draw time so it follows the light/dark theme. */
private fun AnnotatedString.highlighted(tint: Color): AnnotatedString = buildAnnotatedString {
    append(this@highlighted)
    getStringAnnotations(MATCH, 0, length).forEach { addStyle(SpanStyle(background = tint), it.start, it.end) }
}

data class SearchState(
    val query: SearchQuery = SearchQuery(),
    val results: List<SearchResult> = emptyList(),
    val journals: List<Journal> = emptyList(),
    val tags: List<TagCount> = emptyList(),
    val tookMs: Long = 0,
)

/** Search over the whole diary, on the phone (B5): every word prefix-matched, combinable with journal, tag and dates. */
@OptIn(FlowPreview::class)
class SearchViewModel(private val repo: DiaryRepository) : ViewModel() {
    val query = MutableStateFlow(SearchQuery())

    val state: StateFlow<SearchState> = combine(query.debounce(80), repo.store.version) { q, _ ->
        val start = System.nanoTime()
        val store = repo.store
        val hits = if (q.active) store.search(q.text, DiaryStore.Filter(journal = q.journal, tag = q.tag, from = q.from, to = q.to)) else emptyList()
        val words = q.text.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
        val results = hits.take(200).map { s ->
            val text = store.entry(s.id)?.let { Markdown.strip(it.text) }.orEmpty()
            SearchResult(s, snippet(text, words))
        }
        SearchState(q, results, store.journals(), store.tags(), (System.nanoTime() - start) / 1_000_000)
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchState())

    fun update(f: (SearchQuery) -> SearchQuery) {
        query.value = f(query.value)
    }

    companion object {
        /** A one-line snippet around the first match. Matched words are bold and tagged [MATCH] for [highlighted]. */
        fun snippet(text: String, words: List<String>): AnnotatedString {
            val flat = text.replace(Regex("""\s+"""), " ").trim()
            val lower = flat.lowercase()
            val first = words.mapNotNull { w -> lower.indexOf(w).takeIf { it >= 0 } }.minOrNull() ?: 0
            val start = (first - 40).coerceAtLeast(0).let { s -> if (s == 0) 0 else lower.indexOf(' ', s).let { if (it < 0 || it > first) s else it + 1 } }
            val end = (start + 160).coerceAtMost(flat.length)
            val piece = flat.substring(start, end)
            val pl = piece.lowercase()
            return buildAnnotatedString {
                if (start > 0) append("…")
                val marks = mutableListOf<IntRange>()
                for (w in words) {
                    var i = pl.indexOf(w)
                    while (i >= 0) {
                        marks += i until i + w.length
                        i = pl.indexOf(w, i + w.length)
                    }
                }
                val offset = length
                append(piece)
                marks.forEach { r ->
                    addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), offset + r.first, offset + r.last + 1)
                    addStringAnnotation(MATCH, "", offset + r.first, offset + r.last + 1)
                }
                if (end < flat.length) append("…")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchRoute(viewModel: SearchViewModel, initialTag: String?, onBack: () -> Unit, onOpenEntry: (String) -> Unit, onManageTags: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // The filters come straight from the query; the results (state) lag behind it by the debounce.
    val q = viewModel.query.collectAsStateWithLifecycle().value
    // The field owns its text. Driving it from the debounced, off-thread state reset it on every
    // keystroke, so typing seemed to do nothing.
    var text by rememberSaveable { mutableStateOf(viewModel.query.value.text) }
    fun setText(v: String) {
        text = v
        viewModel.update { it.copy(text = v) }
    }
    val focus = remember { FocusRequester() }
    var journalSheet by rememberSaveable { mutableStateOf(false) }
    var tagSheet by rememberSaveable { mutableStateOf(false) }
    var dates by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (initialTag != null) viewModel.update { it.copy(tag = initialTag) } else runCatching { focus.requestFocus() }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().imePadding()) {
        Row(Modifier.padding(end = S.lg, top = S.xs), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(AppIcons.back, stringResource(R.string.navigate_up)) }
            OutlinedTextField(
                value = text,
                onValueChange = ::setText,
                placeholder = { Text(stringResource(R.string.search_hint)) },
                singleLine = true,
                leadingIcon = { Icon(AppIcons.search, null) },
                trailingIcon = if (text.isNotEmpty()) ({ IconButton(onClick = { setText("") }) { Icon(AppIcons.close, stringResource(R.string.clear)) } }) else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.weight(1f).focusRequester(focus),
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = S.lg, vertical = S.sm), horizontalArrangement = Arrangement.spacedBy(S.sm)) {
            val j = state.journals.firstOrNull { it.id == q.journal }
            Chip(j?.name ?: stringResource(R.string.all_journals), j != null, leading = j?.let { { JournalDot(it.color) } }) {
                if (j != null) viewModel.update { it.copy(journal = null) } else journalSheet = true
            }
            Chip(q.tag?.let { "#$it" } ?: stringResource(R.string.any_tag), q.tag != null) {
                if (q.tag != null) viewModel.update { it.copy(tag = null) } else tagSheet = true
            }
            val range = if (q.from != null) "${Formats.day(q.from)} – ${Formats.day(q.to ?: q.from)}" else stringResource(R.string.any_date)
            Chip(range, q.from != null) { if (q.from != null) viewModel.update { it.copy(from = null, to = null) } else dates = true }
        }
        Text(
            stringResource(R.string.search_on_device),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = S.lg),
        )
        if (state.query.active && state.results.isEmpty()) EmptyState(stringResource(R.string.search_none))
        LazyColumn(Modifier.fillMaxSize()) {
            items(state.results, key = { it.entry.id }) { r ->
                Column(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpenEntry(r.entry.id) }.padding(horizontal = S.lg, vertical = S.md),
                    verticalArrangement = Arrangement.spacedBy(S.xxs),
                ) {
                    Text(Formats.dateLine(r.entry.time), style = Type.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(r.entry.title.ifEmpty { stringResource(R.string.untitled) }, style = Type.listTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val tint = Brand.accentTint
                    Text(remember(r.snippet, tint) { r.snippet.highlighted(tint) }, style = Type.preview, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (journalSheet) JournalSwitcherSheet(state.journals, emptyMap(), q.journal, false, { id -> viewModel.update { it.copy(journal = id) } }, null) { journalSheet = false }
    if (tagSheet) TagFilterSheet(state.tags, q.tag, { t -> viewModel.update { it.copy(tag = t) } }, onManageTags) { tagSheet = false }
    if (dates) {
        val dr = rememberDateRangePickerState()
        DatePickerDialog(
            onDismissRequest = { dates = false },
            confirmButton = {
                TextButton(onClick = {
                    val from = dr.selectedStartDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    val to = dr.selectedEndDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } ?: from
                    viewModel.update { it.copy(from = from, to = to) }
                    dates = false
                }) { Text(stringResource(R.string.done), color = Brand.accent) }
            },
            dismissButton = { TextButton(onClick = { dates = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DateRangePicker(dr, modifier = Modifier.weight(1f)) }
    }
}

@Composable
private fun Chip(text: String, active: Boolean, leading: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(S.cornerRadius))
            .background(if (active) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = S.lg, vertical = S.sm),
        horizontalArrangement = Arrangement.spacedBy(S.xs),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (active) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onBackground)
        if (active) Icon(AppIcons.close, null, tint = MaterialTheme.colorScheme.background, modifier = Modifier.padding(start = S.xxs))
    }
}
