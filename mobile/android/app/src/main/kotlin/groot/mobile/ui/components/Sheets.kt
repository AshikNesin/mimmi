package groot.mobile.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.data.db.TagCount
import groot.mobile.data.model.Journal
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.brand.Type

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MimmiSheet(onDismiss: () -> Unit, title: String? = null, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = S.lg),
        ) {
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = S.xl, vertical = S.sm))
            }
            content()
        }
    }
}

@Composable
fun SheetRow(
    text: String,
    onClick: () -> Unit,
    selected: Boolean = false,
    leading: @Composable (() -> Unit)? = null,
    trailing: String? = null,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onBackground,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = S.touchTarget)
            .background(if (selected) Brand.accentTint else MaterialTheme.colorScheme.background)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = S.xl, vertical = S.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(S.md),
    ) {
        if (leading != null) Box(Modifier.size(S.xl), contentAlignment = Alignment.Center) { leading() }
        Text(text, style = MaterialTheme.typography.bodyLarge, color = color, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        if (selected) Icon(AppIcons.check, contentDescription = stringResource(R.string.state_selected), tint = Brand.accent)
    }
}

/** The journal switcher (J3): "All entries" (when [allowAll]), each journal with colour and count, "Manage journals". */
@Composable
fun JournalSwitcherSheet(
    journals: List<Journal>,
    counts: Map<String, Int>,
    selected: String?,
    allowAll: Boolean,
    onSelect: (String?) -> Unit,
    onManage: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    MimmiSheet(onDismiss, title = stringResource(R.string.journals)) {
        if (allowAll) {
            SheetRow(
                stringResource(R.string.all_entries),
                onClick = { onSelect(null); onDismiss() },
                selected = selected == null,
                leading = { Icon(AppIcons.book, contentDescription = null) },
                trailing = counts.values.sum().toString(),
            )
        }
        journals.forEach { j ->
            SheetRow(
                j.name,
                onClick = { onSelect(j.id); onDismiss() },
                selected = selected == j.id,
                leading = { JournalDot(j.color) },
                trailing = (counts[j.id] ?: 0).toString(),
            )
        }
        if (onManage != null) {
            SheetRow(
                stringResource(R.string.manage_journals),
                onClick = { onDismiss(); onManage() },
                leading = { Icon(AppIcons.settings, contentDescription = null) },
            )
        }
    }
}

@Composable
fun TagFilterSheet(tags: List<TagCount>, active: String?, onSelect: (String?) -> Unit, onManage: () -> Unit, onDismiss: () -> Unit) {
    MimmiSheet(onDismiss, title = stringResource(R.string.filter_by_tag)) {
        if (active != null) {
            SheetRow(stringResource(R.string.clear_filter), onClick = { onSelect(null); onDismiss() }, leading = { Icon(AppIcons.close, null) })
        }
        if (tags.isEmpty()) EmptyState(stringResource(R.string.tags_empty))
        tags.forEach { t ->
            SheetRow("#${t.tag}", onClick = { onSelect(t.tag); onDismiss() }, selected = t.tag == active, trailing = t.count.toString())
        }
        SheetRow(stringResource(R.string.manage_tags), onClick = { onDismiss(); onManage() }, leading = { Icon(AppIcons.tag, null) })
    }
}

/** Label and dot for an entry's journal, shown in "All entries" (J5). */
@Composable
fun JournalLabel(journal: Journal?) {
    if (journal == null) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(S.xs)) {
        JournalDot(journal.color)
        Text(journal.name, style = Type.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
