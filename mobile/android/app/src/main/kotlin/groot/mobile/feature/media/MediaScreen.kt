package groot.mobile.feature.media

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.data.DiaryRepository
import groot.mobile.data.db.MediaItem
import groot.mobile.data.model.MediaKind
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.brand.Dims
import groot.mobile.ui.brand.Type
import groot.mobile.ui.components.EmptyState
import groot.mobile.ui.components.Formats
import groot.mobile.ui.components.LocalImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import java.io.File
import java.time.Instant
import java.time.ZoneId

data class MediaState(val kind: MediaKind? = null, val items: List<MediaItem> = emptyList(), val loaded: Boolean = false)

class MediaViewModel(private val repo: DiaryRepository) : ViewModel() {
    val kind = MutableStateFlow<MediaKind?>(null)
    val state: StateFlow<MediaState> = combine(repo.store.version, repo.prefs.state, kind) { _, _, k ->
        MediaState(k, repo.store.media(k, repo.selectedJournal()), true)
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MediaState())
}

/** Filter chips over a three-column grid with date and duration badges (B4). */
@Composable
fun MediaRoute(viewModel: MediaViewModel, thumb: (String?) -> File?, onOpenEntry: (String) -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text(stringResource(R.string.media), style = Type.screenTitle, modifier = Modifier.padding(start = S.lg, top = S.md, bottom = S.sm))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = S.lg, vertical = S.sm), horizontalArrangement = Arrangement.spacedBy(S.sm)) {
            listOf(null to R.string.all, MediaKind.Photo to R.string.photos, MediaKind.Video to R.string.videos, MediaKind.Voice to R.string.voice)
                .forEach { (k, label) -> FilterChip(stringResource(label), state.kind == k) { viewModel.kind.value = k } }
        }
        if (state.loaded && state.items.isEmpty()) EmptyState(stringResource(R.string.media_empty))
        LazyVerticalGrid(
            GridCells.Fixed(3),
            contentPadding = PaddingValues(start = S.xxs, end = S.xxs, bottom = S.xxl * 3),
            horizontalArrangement = Arrangement.spacedBy(S.xxs),
            verticalArrangement = Arrangement.spacedBy(S.xxs),
        ) {
            items(state.items, key = { it.blobId + it.entryId }) { m -> MediaCell(m, thumb(m.thumbBlob)) { onOpenEntry(m.entryId) } }
        }
    }
}

@Composable
private fun FilterChip(text: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(S.cornerRadius))
            .background(if (active) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = S.lg, vertical = S.sm),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (active) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.onBackground)
    }
}

@Composable
private fun MediaCell(m: MediaItem, thumb: File?, onClick: () -> Unit) {
    Box(Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant).clickable(role = Role.Button, onClick = onClick)) {
        if (m.kind == MediaKind.Voice) {
            Icon(AppIcons.mic, stringResource(R.string.voice_note), Modifier.align(Alignment.Center))
        } else {
            LocalImage(thumb, null, Modifier.fillMaxSize(), maxPx = 384)
        }
        val date = Formats.day(Instant.ofEpochMilli(m.time).atZone(ZoneId.systemDefault()))
        Badge(date, Modifier.align(Alignment.BottomStart))
        if (m.durationMs > 0) Badge(Formats.duration(m.durationMs), Modifier.align(Alignment.BottomEnd))
        if (m.kind == MediaKind.Video) Icon(AppIcons.play, stringResource(R.string.video), tint = Brand.onViewer, modifier = Modifier.align(Alignment.Center))
    }
}

@Composable
private fun Badge(text: String, modifier: Modifier) {
    Text(
        text,
        style = Type.label,
        color = Brand.onViewer,
        modifier = modifier
            .padding(Dims.mediaBadgePadding)
            .clip(RoundedCornerShape(S.xs))
            .background(Brand.viewerBackground.copy(alpha = 0.55f))
            .padding(horizontal = S.xs),
    )
}

