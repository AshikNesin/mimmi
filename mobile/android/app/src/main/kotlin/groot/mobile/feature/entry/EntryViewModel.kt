package groot.mobile.feature.entry

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import groot.mobile.data.DiaryRepository
import groot.mobile.data.model.Attachment
import groot.mobile.data.model.Entry
import groot.mobile.data.model.Journal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.io.File

data class EntryState(val loaded: Boolean = false, val entry: Entry? = null, val journal: Journal? = null, val showJournal: Boolean = false)

class EntryViewModel(private val repo: DiaryRepository, private val id: String) : ViewModel() {
    val state: StateFlow<EntryState> = repo.store.version.map {
        val e = repo.store.entry(id)
        val js = repo.store.journals()
        EntryState(true, e, e?.let { x -> js.firstOrNull { it.id == x.journal } ?: js.firstOrNull() }, js.size > 1)
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EntryState())

    fun delete() = repo.deleteEntry(id)

    fun toggle(index: Int) = repo.toggleCheckbox(id, index)

    suspend fun original(a: Attachment): File? = repo.originalFile(a)

    fun thumb(blobId: String?): File? = repo.thumbFile(blobId)
}
