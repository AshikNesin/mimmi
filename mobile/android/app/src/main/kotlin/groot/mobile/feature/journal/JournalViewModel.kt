package groot.mobile.feature.journal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import groot.mobile.data.DiaryRepository
import groot.mobile.data.db.DiaryStore
import groot.mobile.data.db.EntrySummary
import groot.mobile.data.markdown.Prompts
import groot.mobile.data.model.Journal
import groot.mobile.data.sync.SyncStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

data class JournalState(
    val loaded: Boolean = false,
    val journals: List<Journal> = emptyList(),
    val counts: Map<String, Int> = emptyMap(),
    val selected: String? = null,
    val tag: String? = null,
    val entries: List<EntrySummary> = emptyList(),
    val lookingBack: List<EntrySummary> = emptyList(),
    val prompt: String = "",
    val total: Int = 0,
) {
    val title: String? get() = journals.firstOrNull { it.id == selected }?.name
    fun journalOf(id: String): Journal? = journals.firstOrNull { it.id == id } ?: journals.firstOrNull()
}

class JournalViewModel(private val repo: DiaryRepository, private val prompts: Prompts) : ViewModel() {
    private val tag = MutableStateFlow<String?>(null)

    val state: StateFlow<JournalState> = combine(repo.store.version, repo.prefs.state, tag) { _, prefs, t ->
        val store = repo.store
        val selected = repo.selectedJournal()
        val today = LocalDate.now()
        JournalState(
            loaded = true,
            journals = store.journals(),
            counts = store.journalCounts(),
            selected = selected,
            tag = t,
            entries = store.entries(DiaryStore.Filter(journal = selected, tag = t)),
            lookingBack = store.lookingBack(today, selected),
            prompt = prompts[prompts.ofDay(today) + prefs.promptOffset],
            total = store.entryCount(),
        )
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JournalState())

    val sync: StateFlow<SyncStatus> = repo.sync.status

    fun setTag(t: String?) {
        tag.value = t
    }

    fun select(journal: String?) = repo.selectJournal(journal)

    fun shufflePrompt() = repo.prefs.update { it.copy(promptOffset = it.promptOffset + 1 + (0 until 7).random()) }

    fun refresh() {
        viewModelScope.launch { repo.sync.sync() }
    }
}
