package groot.mobile.feature.lock

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import groot.kit.theme.S
import groot.mobile.R
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Type
import groot.mobile.ui.components.AccentButton

/** Fingerprint, face or screen lock (P5). Calls [onResult] with true on success. */
fun authenticate(activity: FragmentActivity, title: String, onResult: (Boolean) -> Unit) {
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(true)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onResult(false)
        },
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
        .build()
    runCatching { prompt.authenticate(info) }.onFailure { onResult(false) }
}

/**
 * False only when this phone has nothing to authenticate with (no screen lock, fingerprint or face), so app lock
 * could never be opened again.
 */
fun canAuthenticate(context: Context): Boolean =
    when (BiometricManager.from(context).canAuthenticate(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)) {
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
        BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED,
        -> false
        else -> true
    }

/**
 * Shown over everything when app lock is on and the app returns from the background. It takes every touch and the
 * back gesture, so nothing on the screen underneath can be reached while locked; [onBack] leaves the app.
 */
@Composable
fun LockScreen(onUnlock: () -> Unit, onBack: () -> Unit = {}) {
    val focus = LocalFocusManager.current
    LaunchedEffect(Unit) {
        // The keyboard must not keep typing into the editor behind the lock.
        focus.clearFocus(force = true)
        onUnlock()
    }
    BackHandler(onBack = onBack)
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).pointerInput(Unit) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(S.xl, Alignment.CenterVertically),
    ) {
        Icon(AppIcons.lock, null, modifier = Modifier.size(S.xxl * 2))
        Text(stringResource(R.string.app_name), style = Type.screenTitle)
        AccentButton(stringResource(R.string.unlock), onUnlock)
    }
}
