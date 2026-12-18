package groot.mobile.feature.recorder

import android.Manifest
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.core.content.ContextCompat
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.data.media.VoiceRecorder
import groot.mobile.data.model.newId
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.brand.Dims
import groot.mobile.ui.brand.Type
import groot.mobile.ui.components.Formats
import kotlinx.coroutines.delay
import java.io.File

/**
 * Large timer, waveform, one stop button, Discard (DESIGN.md §10.3). Recording starts at once; leaving the
 * screen stops and keeps it (no foreground service).
 */
@Composable
fun RecorderScreen(recorder: VoiceRecorder, dir: File, onFinished: (File) -> Unit, onDiscard: () -> Unit) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        denied = !ok
    }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.RECORD_AUDIO) }

    var recording by remember { mutableStateOf(false) }
    var elapsed by remember { mutableLongStateOf(0L) }
    val levels = remember { mutableStateListOf<Float>() }
    var finished by remember { mutableStateOf(false) }
    val reduceMotion = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }

    LaunchedEffect(granted) {
        if (!granted || recording) return@LaunchedEffect
        runCatching { recorder.start(File(dir, "${newId()}.m4a")) }.onSuccess { recording = true }.onFailure { denied = true }
        val start = System.currentTimeMillis()
        while (recording) {
            elapsed = System.currentTimeMillis() - start
            if (!reduceMotion) {
                levels += recorder.level().coerceIn(0.05f, 1f)
                if (levels.size > 60) levels.removeAt(0)
            }
            delay(100)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            // Leaving the screen any other way stops and keeps the recording.
            if (!finished) recorder.stop()?.let(onFinished)
        }
    }

    val stop = {
        finished = true
        recording = false
        val f = recorder.stop()
        if (f != null) onFinished(f) else onDiscard()
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().padding(S.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(stringResource(R.string.voice_note), style = Type.label, color = Brand.accent)
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(S.xl)) {
            if (denied) {
                Text(stringResource(R.string.mic_denied), style = MaterialTheme.typography.bodyLarge)
            } else {
                Text(Formats.duration(elapsed), style = Type.timer)
                val barWidth = with(LocalDensity.current) { Dims.waveformBar.toPx() }
                val accent = Brand.accent
                Canvas(Modifier.fillMaxWidth().height(Dims.waveformHeight)) {
                    val step = size.width / 60f
                    levels.forEachIndexed { i, l ->
                        val x = i * step + step / 2
                        val h = size.height * l
                        drawLine(accent, Offset(x, (size.height - h) / 2), Offset(x, (size.height + h) / 2), barWidth, StrokeCap.Round)
                    }
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(S.lg)) {
            val stopLabel = stringResource(R.string.stop_recording)
            Box(
                Modifier
                    .size(Dims.recordButton)
                    .clip(CircleShape)
                    .background(Brand.accent)
                    .clickable(enabled = recording, role = Role.Button) { stop() }
                    .semantics { contentDescription = stopLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.stop, null, tint = Brand.onAccent, modifier = Modifier.size(S.xxl))
            }
            TextButton(onClick = {
                finished = true
                recording = false
                recorder.discard()
                onDiscard()
            }) { Text(stringResource(R.string.discard), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
