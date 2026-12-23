package groot.mobile.feature.entry

import android.media.MediaPlayer
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.data.model.Attachment
import groot.mobile.data.model.MediaKind
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.components.Formats
import groot.mobile.ui.components.LocalImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/** One attachment in the reading view: photo (opens full size), video (plays in place) or voice (a player row). */
@Composable
fun AttachmentView(a: Attachment, thumb: File?, original: suspend (Attachment) -> File?) {
    when (a.kind) {
        MediaKind.Photo -> PhotoView(a, thumb, original)
        MediaKind.Video -> VideoPlayer(a, thumb, original)
        MediaKind.Voice -> VoicePlayer(a, original)
    }
}

private fun ratio(a: Attachment): Float = if (a.width > 0 && a.height > 0) (a.width.toFloat() / a.height).coerceIn(0.4f, 2.5f) else 4f / 3f

@Composable
private fun PhotoView(a: Attachment, thumb: File?, original: suspend (Attachment) -> File?) {
    var full by remember { mutableStateOf<File?>(null) }
    var viewer by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(a.blob) {
        full = original(a)
        failed = full == null
    }
    val desc = stringResource(R.string.photo)
    LocalImage(
        full ?: thumb,
        desc,
        Modifier
            .fillMaxWidth()
            .aspectRatio(ratio(a))
            .clip(RoundedCornerShape(S.sm))
            .clickable(role = Role.Image, onClickLabel = stringResource(R.string.open_full_size)) { viewer = true },
        maxPx = if (full != null) 1600 else 512,
    )
    if (viewer) {
        Dialog(onDismissRequest = { viewer = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            var scale by remember { mutableFloatStateOf(1f) }
            var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            val t = rememberTransformableState { z, pan, _ ->
                scale = (scale * z).coerceIn(1f, 6f)
                offset += pan
            }
            Box(Modifier.fillMaxSize().background(Brand.viewerBackground)) {
                LocalImage(
                    full ?: thumb,
                    desc,
                    Modifier
                        .fillMaxSize()
                        .transformable(t)
                        .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
                    maxPx = 4096,
                    contentScale = ContentScale.Fit,
                )
                IconButton(onClick = { viewer = false }, modifier = Modifier.safeDrawingPadding().align(Alignment.TopEnd)) {
                    Icon(AppIcons.close, stringResource(R.string.close), tint = Brand.onViewer)
                }
                // What is on screen then is only the thumbnail.
                if (failed) Text(stringResource(R.string.media_unavailable), color = Brand.onViewer, modifier = Modifier.safeDrawingPadding().align(Alignment.BottomCenter).padding(S.lg))
            }
        }
    }
}

@Composable
private fun PlayBadge(loading: Boolean) {
    Box(Modifier.size(S.touchTarget + S.md).clip(CircleShape).background(Brand.accent), contentAlignment = Alignment.Center) {
        if (loading) CircularProgressIndicator(color = Brand.onAccent, modifier = Modifier.size(S.xl)) else Icon(AppIcons.play, null, tint = Brand.onAccent)
    }
}

@Composable
private fun VideoPlayer(a: Attachment, thumb: File?, original: suspend (Attachment) -> File?) {
    var file by remember { mutableStateOf<File?>(null) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(ratio(a))
            .clip(RoundedCornerShape(S.sm))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val f = file
        if (f == null) {
            LocalImage(thumb, null, Modifier.fillMaxSize())
            Box(
                Modifier.fillMaxSize().clickable(role = Role.Button, onClickLabel = stringResource(R.string.play)) {
                    loading = true
                    scope.launch {
                        file = original(a)
                        failed = file == null
                        loading = false
                    }
                },
                contentAlignment = Alignment.Center,
            ) { PlayBadge(loading) }
            if (failed) Text(stringResource(R.string.media_unavailable), color = Brand.onViewer, modifier = Modifier.align(Alignment.BottomCenter).padding(S.sm))
        } else {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        val mc = MediaController(ctx)
                        mc.setAnchorView(this)
                        setMediaController(mc)
                        setVideoPath(f.absolutePath)
                        setOnPreparedListener { start() }
                    }
                },
                modifier = Modifier.fillMaxSize(),
                onRelease = { it.stopPlayback() },
            )
        }
    }
}

@Composable
private fun VoicePlayer(a: Attachment, original: suspend (Attachment) -> File?) {
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var position by remember { mutableFloatStateOf(0f) }
    var failed by remember { mutableStateOf(false) }
    val duration = a.durationMs.coerceAtLeast(1)
    val scope = rememberCoroutineScope()
    DisposableEffect(a.blob) { onDispose { player?.release() } }
    LaunchedEffect(playing) {
        while (playing) {
            player?.let { position = it.currentPosition.toFloat() / (it.duration.takeIf { d -> d > 0 } ?: duration.toInt()) }
            delay(200)
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(S.cornerRadius))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(S.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(S.sm),
    ) {
        IconButton(onClick = {
            val p = player
            if (p != null) {
                if (p.isPlaying) { p.pause(); playing = false } else { p.start(); playing = true }
                return@IconButton
            }
            loading = true
            scope.launch {
                val f = original(a)
                loading = false
                if (f == null) { failed = true; return@launch }
                // A damaged or half-downloaded file must not crash the entry.
                val p = MediaPlayer()
                val ok = runCatching {
                    p.setDataSource(f.absolutePath)
                    p.setOnCompletionListener { playing = false; position = 0f }
                    p.prepare()
                    p.start()
                }.isSuccess
                if (!ok) {
                    p.release()
                    failed = true
                    return@launch
                }
                player = p
                failed = false
                playing = true
            }
        }) {
            if (loading) CircularProgressIndicator(Modifier.size(S.xl), color = Brand.accent)
            else Icon(if (playing) AppIcons.pause else AppIcons.play, stringResource(if (playing) R.string.pause else R.string.play), tint = Brand.accent)
        }
        Slider(
            value = position,
            onValueChange = { v -> position = v; player?.let { it.seekTo((v * it.duration).toInt()) } },
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = Brand.accent, activeTrackColor = Brand.accent),
        )
        Text(
            if (failed) stringResource(R.string.media_unavailable) else Formats.duration(a.durationMs),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
