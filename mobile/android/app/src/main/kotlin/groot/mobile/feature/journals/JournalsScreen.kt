package groot.mobile.feature.journals

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.data.DiaryRepository
import groot.mobile.data.model.Journal
import groot.mobile.data.model.JournalColors
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.components.AccentButton
import groot.mobile.ui.components.GrootTopBar
import groot.mobile.ui.components.JournalDot
import groot.mobile.ui.components.MimmiSheet
import groot.mobile.ui.components.SheetRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class JournalsState(val journals: List<Journal> = emptyList(), val counts: Map<String, Int> = emptyMap())

class JournalsViewModel(private val repo: DiaryRepository) : ViewModel() {
    val state: StateFlow<JournalsState> = repo.store.version.map { JournalsState(repo.store.journals(), repo.store.journalCounts()) }
        .flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JournalsState())

    private fun io(f: () -> Unit) = viewModelScope.launch(Dispatchers.IO) { f() }
    fun add(name: String, color: String) = io { repo.addJournal(name, color) }
    fun update(j: Journal) = io { repo.updateJournal(j) }
    fun delete(id: String, moveTo: String?) = io { repo.deleteJournal(id, moveTo) }
    fun move(id: String, by: Int) = io {
        val ids = state.value.journals.map { it.id }.toMutableList()
        val i = ids.indexOf(id)
        val j = (i + by).coerceIn(0, ids.lastIndex)
        if (i < 0 || i == j) return@io
        ids.add(j, ids.removeAt(i))
        repo.reorderJournals(ids)
    }
}

private sealed interface Dialog {
    data object Add : Dialog
    data class Edit(val j: Journal) : Dialog
    data class Menu(val j: Journal) : Dialog
    data class Delete(val j: Journal) : Dialog
}

/** Journals with colour, name and count; add; a row menu with Rename, Colour, Move and Delete (J1, J6). */
@Composable
fun JournalsRoute(viewModel: JournalsViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Kept as a kind and a journal id, so an open sheet survives a rotation.
    var shown by rememberSaveable { mutableStateOf<Pair<String, String?>?>(null) }
    fun show(d: Dialog?) {
        shown = when (d) {
            null -> null
            Dialog.Add -> "add" to null
            is Dialog.Edit -> "edit" to d.j.id
            is Dialog.Menu -> "menu" to d.j.id
            is Dialog.Delete -> "delete" to d.j.id
        }
    }
    val dialog: Dialog? = shown?.let { (kind, id) ->
        val j = state.journals.firstOrNull { it.id == id }
        when {
            kind == "add" -> Dialog.Add
            j == null -> null
            kind == "edit" -> Dialog.Edit(j)
            kind == "menu" -> Dialog.Menu(j)
            else -> Dialog.Delete(j)
        }
    }
    Scaffold(
        topBar = {
            GrootTopBar(stringResource(R.string.journals), onNavigateUp = onBack) {
                IconButton(onClick = { show(Dialog.Add) }) { Icon(AppIcons.plus, stringResource(R.string.add_journal), tint = Brand.accent) }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            itemsIndexed(state.journals, key = { _, j -> j.id }) { _, j ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = S.touchTarget)
                        .clickable(role = Role.Button) { show(Dialog.Menu(j)) }
                        .padding(horizontal = S.lg, vertical = S.md),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(S.md),
                ) {
                    JournalDot(j.color)
                    Text(j.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text((state.counts[j.id] ?: 0).toString(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    IconButton(onClick = { show(Dialog.Menu(j)) }) { Icon(AppIcons.more, stringResource(R.string.more)) }
                }
            }
        }
    }
    when (val d = dialog) {
        null -> Unit
        Dialog.Add -> JournalEditSheet(null, onSave = { n, c -> viewModel.add(n, c) }) { show(null) }
        is Dialog.Edit -> JournalEditSheet(d.j, onSave = { n, c -> viewModel.update(d.j.copy(name = n.trim().ifEmpty { d.j.name }, color = c)) }) { show(null) }
        is Dialog.Menu -> MimmiSheet({ show(null) }, d.j.name) {
            SheetRow(stringResource(R.string.rename_and_colour), { show(Dialog.Edit(d.j)) }, leading = { Icon(AppIcons.edit, null) })
            if (d.j.id != state.journals.firstOrNull()?.id) {
                SheetRow(stringResource(R.string.move_up), { viewModel.move(d.j.id, -1); show(null) }, leading = { Icon(AppIcons.chevronDown, null, Modifier.rotate(180f)) })
            }
            if (d.j.id != state.journals.lastOrNull()?.id) {
                SheetRow(stringResource(R.string.move_down), { viewModel.move(d.j.id, 1); show(null) }, leading = { Icon(AppIcons.chevronDown, null) })
            }
            if (state.journals.size > 1) {
                SheetRow(stringResource(R.string.delete), { show(Dialog.Delete(d.j)) }, leading = { Icon(AppIcons.trash, null, tint = Brand.danger) }, color = Brand.danger)
            }
        }
        is Dialog.Delete -> {
            val n = state.counts[d.j.id] ?: 0
            MimmiSheet({ show(null) }, stringResource(R.string.delete_journal_title, d.j.name)) {
                // An empty journal has nothing to move: one plain Delete.
                if (n > 0) {
                    Text(
                        pluralStringResource(R.plurals.delete_journal_text, n, n),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = S.xl, vertical = S.sm),
                    )
                    state.journals.filter { it.id != d.j.id }.forEach { other ->
                        SheetRow(stringResource(R.string.move_entries_to, other.name), { viewModel.delete(d.j.id, other.id); show(null) }, leading = { JournalDot(other.color) })
                    }
                }
                SheetRow(
                    if (n > 0) pluralStringResource(R.plurals.delete_with_entries, n, n) else stringResource(R.string.delete_journal),
                    { viewModel.delete(d.j.id, null); show(null) },
                    leading = { Icon(AppIcons.trash, null, tint = Brand.danger) },
                    color = Brand.danger,
                )
            }
        }
    }
}

@Composable
private fun JournalEditSheet(journal: Journal?, onSave: (String, String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(journal?.name.orEmpty()) }
    var color by rememberSaveable { mutableStateOf(journal?.color ?: JournalColors.first()) }
    MimmiSheet(onDismiss, stringResource(if (journal == null) R.string.add_journal else R.string.rename_and_colour)) {
        Column(Modifier.padding(horizontal = S.xl), verticalArrangement = Arrangement.spacedBy(S.lg)) {
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            FlowRow(horizontalArrangement = Arrangement.spacedBy(S.md), verticalArrangement = Arrangement.spacedBy(S.md)) {
                JournalColors.forEach { c ->
                    Box(
                        Modifier
                            .size(S.touchTarget)
                            .clip(CircleShape)
                            .background(Brand.journalColor(c))
                            .then(if (c == color) Modifier.border(S.xs, MaterialTheme.colorScheme.onBackground, CircleShape) else Modifier)
                            .clickable(role = Role.RadioButton) { color = c }
                            .semantics { contentDescription = c },
                        contentAlignment = Alignment.Center,
                    ) { if (c == color) Icon(AppIcons.check, null, tint = Brand.onAccent) }
                }
            }
            AccentButton(stringResource(R.string.save), onClick = { onSave(name, color); onDismiss() }, enabled = name.isNotBlank())
        }
    }
}
