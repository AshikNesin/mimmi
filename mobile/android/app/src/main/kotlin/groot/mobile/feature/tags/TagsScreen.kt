package groot.mobile.feature.tags

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.data.DiaryRepository
import groot.mobile.data.db.TagCount
import groot.mobile.data.model.normalizeTag
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.components.AccentButton
import groot.mobile.ui.components.ConfirmDialog
import groot.mobile.ui.components.EmptyState
import groot.mobile.ui.components.GrootTopBar
import groot.mobile.ui.components.MimmiSheet
import groot.mobile.ui.components.SheetRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class TagsViewModel(private val repo: DiaryRepository) : ViewModel() {
    /** Counts within the selected journal (DESIGN.md §8.6). */
    val tags: StateFlow<List<TagCount>> = combine(repo.store.version, repo.prefs.state) { _, _ -> repo.store.tags(repo.selectedJournal()) }
        .flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun rename(old: String, new: String) = viewModelScope.launch(Dispatchers.IO) { repo.renameTag(old, new) }
    fun delete(tag: String) = viewModelScope.launch(Dispatchers.IO) { repo.deleteTag(tag) }
}

/** Tags with counts; tap to filter the journal; Rename and Delete in a row menu (W5). */
@Composable
fun TagsRoute(viewModel: TagsViewModel, onBack: () -> Unit, onFilter: (String) -> Unit) {
    val tags by viewModel.tags.collectAsStateWithLifecycle()
    // Kept by tag, so an open menu, rename or question survives a rotation.
    var menuTag by rememberSaveable { mutableStateOf<String?>(null) }
    var renameTag by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteTag by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(topBar = { GrootTopBar(stringResource(R.string.tags), onNavigateUp = onBack) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            if (tags.isEmpty()) item { EmptyState(stringResource(R.string.tags_empty)) }
            items(tags, key = { it.tag }) { t ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = S.touchTarget).clickable(role = Role.Button) { onFilter(t.tag) }.padding(start = S.lg, end = S.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("#${t.tag}", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(t.count.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    IconButton(onClick = { menuTag = t.tag }) { Icon(AppIcons.more, stringResource(R.string.more)) }
                }
            }
        }
    }
    tags.firstOrNull { it.tag == menuTag }?.let { t ->
        MimmiSheet({ menuTag = null }, "#${t.tag}") {
            SheetRow(stringResource(R.string.rename), { menuTag = null; renameTag = t.tag }, leading = { Icon(AppIcons.edit, null) })
            SheetRow(stringResource(R.string.delete), { menuTag = null; deleteTag = t.tag }, leading = { Icon(AppIcons.trash, null, tint = Brand.danger) }, color = Brand.danger)
        }
    }
    tags.firstOrNull { it.tag == renameTag }?.let { t ->
        var name by rememberSaveable(t.tag) { mutableStateOf(t.tag) }
        MimmiSheet({ renameTag = null }, stringResource(R.string.rename_tag)) {
            Column(Modifier.padding(horizontal = S.xl), verticalArrangement = Arrangement.spacedBy(S.lg)) {
                OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(pluralStringResource(R.plurals.tag_rewrite, t.count, t.count), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                // "#" or "," alone normalises to nothing, which would delete the tag instead of renaming it.
                AccentButton(stringResource(R.string.save), { viewModel.rename(t.tag, name); renameTag = null }, enabled = normalizeTag(name).let { it.isNotEmpty() && it != t.tag })
            }
        }
    }
    tags.firstOrNull { it.tag == deleteTag }?.let { t ->
        ConfirmDialog(
            title = stringResource(R.string.delete_tag_title, t.tag),
            text = pluralStringResource(R.plurals.delete_tag_text, t.count, t.count),
            confirm = stringResource(R.string.delete),
            onConfirm = { viewModel.delete(t.tag) },
            onDismiss = { deleteTag = null },
        )
    }
}
