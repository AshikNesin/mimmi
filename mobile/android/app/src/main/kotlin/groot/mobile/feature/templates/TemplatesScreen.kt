package groot.mobile.feature.templates

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.data.DiaryRepository
import groot.mobile.data.markdown.Edit
import groot.mobile.data.markdown.LineStyle
import groot.mobile.data.markdown.MarkdownEdit
import groot.mobile.data.model.Journal
import groot.mobile.data.model.Markdown
import groot.mobile.data.model.Template
import groot.mobile.data.model.newId
import groot.mobile.data.model.splitTags
import groot.mobile.feature.editor.Format
import groot.mobile.feature.editor.FormatToolbar
import groot.mobile.feature.editor.TagSheet
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.brand.Type
import groot.mobile.ui.components.ConfirmDialog
import groot.mobile.ui.components.EmptyState
import groot.mobile.ui.components.GrootTopBar
import groot.mobile.ui.components.JournalDot
import groot.mobile.ui.components.MimmiSheet
import groot.mobile.ui.components.SheetRow
import groot.mobile.ui.markdown.EditorStyling
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class TemplatesState(val templates: List<Template> = emptyList(), val journals: List<Journal> = emptyList(), val tags: List<String> = emptyList())

class TemplatesViewModel(private val repo: DiaryRepository) : ViewModel() {
    val state: StateFlow<TemplatesState> = repo.store.version.map {
        TemplatesState(repo.store.templates(), repo.store.journals(), repo.store.tags().map { it.tag })
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TemplatesState())

    fun save(t: Template) = viewModelScope.launch(Dispatchers.IO) { repo.saveTemplate(t) }
    fun delete(id: String) = viewModelScope.launch(Dispatchers.IO) { repo.deleteTemplate(id) }
    fun move(id: String, by: Int) = viewModelScope.launch(Dispatchers.IO) {
        val ids = state.value.templates.map { it.id }.toMutableList()
        val i = ids.indexOf(id)
        val j = (i + by).coerceIn(0, ids.lastIndex)
        if (i >= 0 && i != j) {
            ids.add(j, ids.removeAt(i))
            repo.reorderTemplates(ids)
        }
    }

    fun newTemplate(): Template = Template(newId(), "", "", emptyList(), null, (state.value.templates.maxOfOrNull { it.order } ?: -1) + 1)
}

/** The template list (W6): tap to edit, reorder from the row menu, add. */
@Composable
fun TemplatesRoute(viewModel: TemplatesViewModel, onBack: () -> Unit, onEdit: (String?) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Kept by id, so an open menu or question survives a rotation.
    var menuId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(
        topBar = {
            GrootTopBar(stringResource(R.string.templates), onNavigateUp = onBack) {
                IconButton(onClick = { onEdit(null) }) { Icon(AppIcons.plus, stringResource(R.string.add_template), tint = Brand.accent) }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            if (state.templates.isEmpty()) item { EmptyState(stringResource(R.string.templates_empty)) }
            items(state.templates, key = { it.id }) { t ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = S.touchTarget).clickable(role = Role.Button) { onEdit(t.id) }.padding(start = S.lg, end = S.xs, top = S.sm, bottom = S.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(t.name, style = Type.listTitle)
                        Text(Markdown.strip(t.text).replace(Regex("""\s+"""), " ").trim(), style = Type.preview, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { menuId = t.id }) { Icon(AppIcons.more, stringResource(R.string.more)) }
                }
            }
        }
    }
    state.templates.firstOrNull { it.id == menuId }?.let { t ->
        MimmiSheet({ menuId = null }, t.name) {
            SheetRow(stringResource(R.string.edit), { menuId = null; onEdit(t.id) }, leading = { Icon(AppIcons.edit, null) })
            if (t.id != state.templates.firstOrNull()?.id) {
                SheetRow(stringResource(R.string.move_up), { viewModel.move(t.id, -1); menuId = null }, leading = { Icon(AppIcons.chevronDown, null, Modifier.rotate(180f)) })
            }
            if (t.id != state.templates.lastOrNull()?.id) {
                SheetRow(stringResource(R.string.move_down), { viewModel.move(t.id, 1); menuId = null }, leading = { Icon(AppIcons.chevronDown, null) })
            }
            SheetRow(stringResource(R.string.delete), { menuId = null; deleteId = t.id }, leading = { Icon(AppIcons.trash, null, tint = Brand.danger) }, color = Brand.danger)
        }
    }
    state.templates.firstOrNull { it.id == deleteId }?.let { t ->
        ConfirmDialog(stringResource(R.string.delete_template_title, t.name), stringResource(R.string.delete_template_text), stringResource(R.string.delete), { viewModel.delete(t.id) }, { deleteId = null })
    }
}

/** The template editor is the entry editor plus a name field (DESIGN.md §10.3). */
@Composable
fun TemplateEditorRoute(viewModel: TemplatesViewModel, id: String?, onClose: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // What is being typed survives a rotation; the stored template is only read once, when it first loads.
    val tid = rememberSaveable { id ?: newId() }
    var loaded by rememberSaveable { mutableStateOf(id == null) }
    var name by rememberSaveable { mutableStateOf("") }
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var tags by rememberSaveable { mutableStateOf(listOf<String>()) }
    var journal by rememberSaveable { mutableStateOf<String?>(null) }
    val stored = state.templates.firstOrNull { it.id == tid }
    LaunchedEffect(state.templates) {
        if (!loaded && state.templates.isNotEmpty()) {
            stored?.let { t ->
                name = t.name
                text = TextFieldValue(t.text, TextRange(t.text.length))
                tags = t.tags
                journal = t.journal
            }
            loaded = true
        }
    }
    if (!loaded) return
    val changed = if (stored != null) {
        name != stored.name || text.text != stored.text || tags != stored.tags || journal != stored.journal
    } else {
        name.isNotBlank() || text.text.isNotBlank() || tags.isNotEmpty() || journal != null
    }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val close = { if (changed) confirmDiscard = true else onClose() }
    BackHandler(onBack = close)
    var tagSheet by rememberSaveable { mutableStateOf(false) }
    var journalSheet by rememberSaveable { mutableStateOf(false) }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val styling = remember(dim) { EditorStyling(dim) }

    fun apply(f: Format) {
        val e = Edit(text.text, text.selection.min, text.selection.max)
        val r = when (f) {
            Format.Bold -> MarkdownEdit.toggleInline(e, "**")
            Format.Italic -> MarkdownEdit.toggleInline(e, "_")
            Format.Strike -> MarkdownEdit.toggleInline(e, "~~")
            Format.Code -> MarkdownEdit.toggleInline(e, "`")
            Format.Heading -> MarkdownEdit.cycleHeading(e)
            Format.Bullet -> MarkdownEdit.toggleLine(e, LineStyle.Bullet)
            Format.Numbered -> MarkdownEdit.toggleLine(e, LineStyle.Numbered)
            Format.Checklist -> MarkdownEdit.toggleLine(e, LineStyle.Checklist)
            Format.Quote -> MarkdownEdit.toggleLine(e, LineStyle.Quote)
            Format.Link -> MarkdownEdit.link(e)
        }
        text = TextFieldValue(r.text, TextRange(r.start, r.end))
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = S.xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = close) { Icon(AppIcons.close, stringResource(R.string.close)) }
            Text(stringResource(R.string.template), style = Type.label, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            // Without a name there is nothing to list it under, so Done stays greyed out until one is typed.
            TextButton(enabled = name.isNotBlank(), onClick = {
                val base = stored ?: viewModel.newTemplate().copy(id = tid)
                if (changed) viewModel.save(base.copy(name = name.trim(), text = text.text, tags = tags, journal = journal))
                onClose()
            }) { Text(stringResource(R.string.done), color = if (name.isNotBlank()) Brand.accent else Color.Unspecified) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = S.lg), verticalArrangement = Arrangement.spacedBy(S.md)) {
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.template_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(S.sm)) {
                val j = state.journals.firstOrNull { it.id == journal }
                TextButton(onClick = { journalSheet = true }) {
                    if (j != null) JournalDot(j.color)
                    Text(j?.name ?: stringResource(R.string.any_journal), modifier = Modifier.padding(start = S.xs))
                }
                TextButton(onClick = { tagSheet = true }) {
                    Text(if (tags.isEmpty()) stringResource(R.string.add_tags) else tags.joinToString(" ") { "#$it" })
                }
            }
            Box {
                if (text.text.isEmpty()) Text(stringResource(R.string.template_placeholder), style = Type.body, color = dim)
                BasicTextField(
                    text, { text = it },
                    textStyle = Type.body.copy(color = MaterialTheme.colorScheme.onBackground),
                    cursorBrush = SolidColor(Brand.accent),
                    visualTransformation = styling,
                    modifier = Modifier.fillMaxWidth().heightIn(min = S.touchTarget * 4),
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        FormatToolbar(::apply, null, null, null)
    }
    if (confirmDiscard) {
        ConfirmDialog(
            title = stringResource(R.string.discard_changes_title),
            text = stringResource(R.string.discard_changes_text),
            confirm = stringResource(R.string.discard),
            onConfirm = onClose,
            onDismiss = { confirmDiscard = false },
        )
    }
    if (tagSheet) TagSheet(tags, state.tags, { v -> tags = (tags + splitTags(v)).distinct() }, { v -> tags = tags - v }) { tagSheet = false }
    if (journalSheet) {
        MimmiSheet({ journalSheet = false }, stringResource(R.string.default_journal)) {
            SheetRow(stringResource(R.string.any_journal), { journal = null; journalSheet = false }, selected = journal == null)
            state.journals.forEach { j -> SheetRow(j.name, { journal = j.id; journalSheet = false }, selected = journal == j.id, leading = { JournalDot(j.color) }) }
        }
    }
}
