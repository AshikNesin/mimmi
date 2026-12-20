package groot.mobile.feature.onboarding

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.brand.Dims
import groot.mobile.ui.brand.Type
import groot.mobile.ui.components.AccentButton
import groot.mobile.ui.components.SecondaryButton

@Composable
fun OnboardingRoute(viewModel: OnboardingViewModel, onDone: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.step) { if (state.step == OnboardingStep.Done) onDone() }
    // Back from the key steps returns to the server address instead of leaving the app.
    BackHandler(enabled = !state.busy && (state.step is OnboardingStep.NewKey || state.step is OnboardingStep.Unlock), onBack = viewModel::back)
    when (val step = state.step) {
        OnboardingStep.Connect -> ConnectScreen(state, viewModel::setUrl, viewModel::setToken, viewModel::connect)
        is OnboardingStep.NewKey -> RecoveryKeyScreen(
            recoveryKey = step.recoveryKey,
            saved = state.saved,
            onSavedChange = viewModel::setSaved,
            onContinue = viewModel::confirmNewKey,
            busy = state.busy,
            error = state.error,
        )
        is OnboardingStep.Unlock -> UnlockScreen(state, viewModel::setKey, viewModel::unlock, viewModel::back)
        OnboardingStep.Done -> Unit
    }
}

@Composable
private fun Page(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(S.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = Dims.textColumn).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(S.lg)) { content() }
    }
}

@Composable
fun errorText(e: OnboardingError): String = stringResource(
    when (e) {
        OnboardingError.Unreachable -> R.string.onboarding_error_unreachable
        OnboardingError.BadToken -> R.string.onboarding_error_token
        OnboardingError.NotMimmi -> R.string.onboarding_error_not_mimmi
        OnboardingError.CreateFailed -> R.string.onboarding_error_create
        OnboardingError.Typo -> R.string.onboarding_error_typo
        OnboardingError.WrongKey -> R.string.onboarding_error_wrong_key
        OnboardingError.InvalidKey -> R.string.onboarding_error_invalid_key
    },
)

@Composable
fun ConnectScreen(state: OnboardingState, onUrl: (String) -> Unit, onToken: (String) -> Unit, onConnect: () -> Unit) {
    Page {
        Spacer(Modifier.padding(top = S.xxl))
        Text(stringResource(R.string.app_name), style = Type.screenTitle)
        Text(stringResource(R.string.onboarding_intro), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = state.url,
            onValueChange = onUrl,
            label = { Text(stringResource(R.string.onboarding_address)) },
            placeholder = { Text("mimmi.your-tailnet.ts.net") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.token,
            onValueChange = onToken,
            label = { Text(stringResource(R.string.onboarding_token)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go, autoCorrectEnabled = false),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { onConnect() }),
            modifier = Modifier.fillMaxWidth(),
        )
        state.error?.let { Text(errorText(it), color = Brand.danger, style = MaterialTheme.typography.bodyMedium) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(S.md)) {
            AccentButton(stringResource(R.string.onboarding_connect), onConnect, enabled = !state.busy && state.url.isNotBlank() && state.token.isNotBlank())
            if (state.busy) CircularProgressIndicator(color = Brand.accent, modifier = Modifier.padding(S.xs))
        }
        Text(stringResource(R.string.onboarding_tailscale), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

fun copySensitive(context: Context, label: String, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText(label, text)
    clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    cm.setPrimaryClip(clip)
}

/** The key in monospace groups, Copy, and a checkbox that enables "Open my diary". View-only from Settings. */
@Composable
fun RecoveryKeyScreen(
    recoveryKey: String,
    saved: Boolean,
    onSavedChange: (Boolean) -> Unit,
    onContinue: (() -> Unit)?,
    busy: Boolean = false,
    error: OnboardingError? = null,
    onClose: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    Page {
        if (onClose != null) {
            TextButton(onClick = onClose) {
                Icon(AppIcons.back, contentDescription = null)
                Text(stringResource(R.string.back), modifier = Modifier.padding(start = S.sm))
            }
        } else {
            Spacer(Modifier.padding(top = S.xl))
        }
        Text(stringResource(R.string.key_title), style = Type.screenTitle)
        Text(stringResource(R.string.key_explain), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val groups = recoveryKey.split("-")
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(S.md),
            verticalArrangement = Arrangement.spacedBy(S.xs),
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = S.sm),
        ) {
            groups.forEach { Text(it, style = Type.key) }
        }
        SecondaryButton(stringResource(R.string.key_copy), onClick = { copySensitive(context, "Mimmi recovery key", recoveryKey) })
        if (onContinue != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = saved,
                    onCheckedChange = onSavedChange,
                    colors = CheckboxDefaults.colors(checkedColor = Brand.accent),
                )
                Text(stringResource(R.string.key_saved), style = MaterialTheme.typography.bodyLarge)
            }
            error?.let { Text(errorText(it), color = Brand.danger) }
            AccentButton(stringResource(R.string.key_open_diary), onContinue, enabled = saved && !busy)
        }
    }
}

@Composable
fun UnlockScreen(state: OnboardingState, onKey: (String) -> Unit, onUnlock: () -> Unit, onBack: () -> Unit) {
    Page {
        TextButton(onClick = onBack) {
            Icon(AppIcons.back, contentDescription = null)
            Text(stringResource(R.string.back), modifier = Modifier.padding(start = S.sm))
        }
        Text(stringResource(R.string.unlock_title), style = Type.screenTitle)
        Text(stringResource(R.string.unlock_explain), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = state.key,
            onValueChange = onKey,
            label = { Text(stringResource(R.string.unlock_key)) },
            placeholder = { Text("MIMI-XXXX-XXXX-…") },
            textStyle = Type.code,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
        )
        state.error?.let { Text(errorText(it), color = Brand.danger) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(S.md)) {
            AccentButton(stringResource(R.string.unlock_restore), onUnlock, enabled = !state.busy && state.key.isNotBlank())
            if (state.busy) {
                CircularProgressIndicator(color = Brand.accent)
                Text(stringResource(R.string.unlock_restoring), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
