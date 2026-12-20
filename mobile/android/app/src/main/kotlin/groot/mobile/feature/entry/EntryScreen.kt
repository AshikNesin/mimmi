package groot.mobile.feature.entry

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.data.model.Markdown
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.brand.Dims
import groot.mobile.ui.brand.Type
import groot.mobile.ui.components.ConfirmDialog
import groot.mobile.ui.components.EmptyState
import groot.mobile.ui.components.Formats
import groot.mobile.ui.components.JournalLabel
import groot.mobile.ui.components.TagChip
import groot.mobile.ui.markdown.MarkdownView

/** Media not placed inline, date line, rendered Markdown, tags, place; Edit and Delete in the top bar (B2). */
@Composable
fun EntryRoute(
    viewModel: EntryViewModel,
    onBack: (() -> Unit)?,
    onEdit: (String) -> Unit,
    onTag: (String) -> Unit,
    onDeleted: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirm by rememberSaveable { mutableStateOf(false) }
    val e = state.entry
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = S.xs), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(onClick = onBack) { Icon(AppIcons.back, stringResource(R.string.navigate_up)) }
            Spacer(Modifier.weight(1f))
            if (e != null) {
                IconButton(onClick = { onEdit(e.id) }) { Icon(AppIcons.edit, stringResource(R.string.edit)) }
                IconButton(onClick = { confirm = true }) { Icon(AppIcons.trash, stringResource(R.string.delete), tint = Brand.danger) }
            }
        }
        if (e == null) {
            if (state.loaded) EmptyState(stringResource(R.string.entry_gone))
            return@Column
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = S.lg, vertical = S.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = Dims.textColumn).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(S.md)) {
                val inline = remember(e.text) { Markdown.inlineRefs(e.text).toSet() }
                e.attachments.filter { it.blob !in inline }.forEach { a ->
                    AttachmentView(a, viewModel.thumb(a.thumb), viewModel::original)
                }
                if (state.showJournal) JournalLabel(state.journal)
                Text(Formats.dateLine(e.zoned), style = Type.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (e.title.isNotEmpty()) Text(e.title, style = Type.entryTitle, modifier = Modifier.semantics { heading() })
                val byId = e.attachments.associateBy { it.blob }
                MarkdownView(
                    e.text,
                    skipTitle = e.title.isNotEmpty(),
                    onToggleCheckbox = viewModel::toggle,
                    attachment = { id -> byId[id]?.let { AttachmentView(it, viewModel.thumb(it.thumb), viewModel::original) } },
                )
                if (e.tags.isNotEmpty() || e.place != null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(S.xs), verticalArrangement = Arrangement.spacedBy(S.xs), modifier = Modifier.padding(top = S.md)) {
                        e.tags.forEach { t -> TagChip(t, onClick = { onTag(t) }) }
                        e.place?.let { p ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = S.sm)) {
                                Icon(AppIcons.place, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = S.xs))
                                Text(p, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                Spacer(Modifier.padding(bottom = S.xxl))
            }
        }
    }
    if (confirm) {
        ConfirmDialog(
            title = stringResource(R.string.delete_entry_title),
            text = stringResource(R.string.delete_entry_text),
            confirm = stringResource(R.string.delete),
            onConfirm = { viewModel.delete(); onDeleted() },
            onDismiss = { confirm = false },
        )
    }
}
