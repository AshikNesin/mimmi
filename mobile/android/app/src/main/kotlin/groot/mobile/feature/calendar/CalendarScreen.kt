package groot.mobile.feature.calendar

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.data.DiaryRepository
import groot.mobile.data.db.DiaryStore
import groot.mobile.data.db.EntrySummary
import groot.mobile.feature.journal.EntryRow
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.brand.Dims
import groot.mobile.ui.brand.Type
import groot.mobile.ui.components.EmptyState
import groot.mobile.ui.components.Formats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

data class CalendarState(val month: YearMonth = YearMonth.now(), val days: Set<LocalDate> = emptySet(), val entries: List<EntrySummary> = emptyList())

class CalendarViewModel(private val repo: DiaryRepository) : ViewModel() {
    val month = MutableStateFlow(YearMonth.now())
    val state: StateFlow<CalendarState> = combine(repo.store.version, repo.prefs.state, month) { _, _, m ->
        val j = repo.selectedJournal()
        CalendarState(
            m,
            repo.store.daysWithEntries(m, j),
            repo.store.entries(DiaryStore.Filter(journal = j, from = m.atDay(1), to = m.atEndOfMonth())),
        )
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CalendarState())

    fun daysFor(m: YearMonth): Set<LocalDate> = if (m == state.value.month) state.value.days else emptySet()
}

private const val PAGES = 1200
private const val NOW_PAGE = PAGES - 1

/** Month grid, Monday first; days with entries filled, today ringed; swipe between months; the month's entries below (B3). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CalendarRoute(viewModel: CalendarViewModel, thumb: (String?) -> File?, onOpenEntry: (String) -> Unit, onTag: (String) -> Unit = {}, onOpenDay: (LocalDate, List<EntrySummary>) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val pager = rememberPagerState(initialPage = NOW_PAGE) { PAGES }
    val scope = rememberCoroutineScope()
    LaunchedEffect(pager.currentPage) { viewModel.month.value = YearMonth.now().minusMonths((NOW_PAGE - pager.currentPage).toLong()) }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.padding(start = S.lg, end = S.sm, top = S.md), verticalAlignment = Alignment.CenterVertically) {
            Text(Formats.month(state.month), style = Type.screenTitle, modifier = Modifier.weight(1f))
            IconButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }) { Icon(AppIcons.chevronLeft, stringResource(R.string.previous_month)) }
            IconButton(enabled = pager.currentPage < NOW_PAGE, onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } }) {
                Icon(AppIcons.chevronRight, stringResource(R.string.next_month))
            }
        }
        HorizontalPager(pager, modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) { page ->
            val m = YearMonth.now().minusMonths((NOW_PAGE - page).toLong())
            MonthGrid(m, if (m == state.month) state.days else emptySet()) { day ->
                val list = state.entries.filter { it.time.toLocalDate() == day }
                // One entry opens; several, or none yet, show the day with "Write on this day".
                if (list.size == 1) onOpenEntry(list.first().id) else onOpenDay(day, list)
            }
        }
        if (state.entries.isEmpty()) EmptyState(stringResource(R.string.calendar_empty))
        state.entries.forEach { e -> EntryRow(e, null, thumb(e.thumbBlob), false, { onOpenEntry(e.id) }, onTag) }
    }
}

@Composable
fun MonthGrid(month: YearMonth, days: Set<LocalDate>, onDay: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    val first = month.atDay(1)
    val lead = (first.dayOfWeek.value - DayOfWeek.MONDAY.value)
    val cells = lead + month.lengthOfMonth()
    Column(Modifier.fillMaxWidth().padding(horizontal = S.md), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = Dims.textColumn)) {
            Row {
                listOf("M", "T", "W", "T", "F", "S", "S").forEach {
                    Text(it, style = Type.label, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.weight(1f).padding(vertical = S.sm))
                }
            }
            for (week in 0 until (cells + 6) / 7) {
                Row {
                    for (dow in 0 until 7) {
                        val idx = week * 7 + dow - lead
                        Box(Modifier.weight(1f).aspectRatio(1f).padding(S.xxs), contentAlignment = Alignment.Center) {
                            if (idx in 0 until month.lengthOfMonth()) {
                                val d = month.atDay(idx + 1)
                                val has = d in days
                                val isToday = d == today
                                val label = Formats.day(d)
                                Box(
                                    Modifier
                                        .size(Dims.calendarCell)
                                        .clip(CircleShape)
                                        .background(if (has) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.background)
                                        .then(if (isToday) Modifier.border(Dims.todayRing, Brand.accent, CircleShape) else Modifier)
                                        .clickable(enabled = !d.isAfter(today), role = Role.Button) { onDay(d) }
                                        .semantics { contentDescription = label },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        (idx + 1).toString(),
                                        color = if (has) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onBackground,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
