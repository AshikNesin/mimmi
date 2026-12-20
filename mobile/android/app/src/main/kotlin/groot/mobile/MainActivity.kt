package groot.mobile

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import groot.kit.theme.GrootTheme
import groot.mobile.feature.lock.LockScreen
import groot.mobile.feature.share.SharedContent
import groot.mobile.feature.lock.authenticate
import groot.mobile.feature.lock.canAuthenticate
import groot.mobile.navigation.AppNavHost
import groot.mobile.ui.brand.BrandPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class MainActivity : FragmentActivity() {
    private var locked by mutableStateOf(false)
    private var openPrompt by mutableStateOf(false)
    private var share by mutableStateOf<SharedContent?>(null)
    private var backgroundedAt = 0L
    private var authenticating = false

    private val container get() = (application as GrootMobileApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val prefs = container.prefs.current
        applySecure(prefs.appLock)
        locked = prefs.appLock && prefs.setupDone && savedInstanceState?.getBoolean(KEY_UNLOCKED) != true
        openPrompt = intent?.getBooleanExtra(EXTRA_PROMPT, false) == true
        // Only on a fresh start: after a rotation or process restore the share was already handled.
        if (savedInstanceState == null) share = SharedContent.from(intent)
        // One small DataStore read so the first frame is already in the saved mode (docs/guides/android.md).
        val initialTheme = runBlocking { container.themeMode.current() }

        setContent {
            val themeMode by container.themeMode.themeMode.collectAsState(initialTheme)
            GrootTheme(mode = themeMode, palette = BrandPalette) {
                Box(Modifier.fillMaxSize()) {
                    AppNavHost(
                        container = container,
                        onAppLockChange = ::setAppLock,
                        onViewKey = { allowed ->
                            if (container.prefs.current.appLock && canAuthenticate(this@MainActivity)) {
                                confirmIdentity(getString(R.string.key_view_title)) { ok -> if (ok) allowed() }
                            } else {
                                allowed()
                            }
                        },
                        openPrompt = openPrompt,
                        onPromptHandled = { openPrompt = false },
                        share = share,
                        onShareHandled = { share = null },
                    )
                    if (locked) LockScreen(onUnlock = ::unlock, onBack = { moveTaskToBack(true) })
                }
            }
        }

        // While open, sync every 30 s so the other device's edits show up (PRD §6).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    if (container.prefs.current.setupDone && container.vault.isSetUp) container.sync.sync()
                    delay(FOREGROUND_SYNC_MS)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_PROMPT, false)) openPrompt = true
        SharedContent.from(intent)?.let { share = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_UNLOCKED, !locked)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !authenticating) backgroundedAt = SystemClock.elapsedRealtime()
    }

    override fun onStart() {
        super.onStart()
        val prefs = container.prefs.current
        if (backgroundedAt > 0 && prefs.appLock && prefs.setupDone) {
            if (SystemClock.elapsedRealtime() - backgroundedAt >= prefs.lockTimeout.millis) locked = true
        }
        backgroundedAt = 0
    }

    private fun unlock() {
        // The phone's screen lock was removed after app lock was turned on: there is nothing left to ask for, and
        // staying locked would shut the owner out for good.
        if (!canAuthenticate(this)) {
            locked = false
            return
        }
        confirmIdentity(getString(R.string.unlock_title)) { ok -> if (ok) locked = false }
    }

    /** One prompt at a time; leaving for the system's PIN screen does not count as backgrounding the app. */
    private fun confirmIdentity(title: String, onResult: (Boolean) -> Unit) {
        if (authenticating) return
        authenticating = true
        authenticate(this, title) { ok ->
            authenticating = false
            onResult(ok)
        }
    }

    /**
     * Turning app lock on or off asks for the fingerprint, face or screen lock first, so it can only be switched
     * on where it can be opened again, and only be switched off by the owner.
     */
    private fun setAppLock(on: Boolean) {
        if (!canAuthenticate(this)) {
            if (on) {
                Toast.makeText(this, R.string.app_lock_needs_screen_lock, Toast.LENGTH_LONG).show()
                return
            }
            applyAppLock(false)
            return
        }
        confirmIdentity(getString(R.string.settings_app_lock)) { ok -> if (ok) applyAppLock(on) }
    }

    private fun applyAppLock(on: Boolean) {
        container.prefs.update { it.copy(appLock = on) }
        applySecure(on)
    }

    /** FLAG_SECURE keeps entries out of the recents thumbnail and screenshots while app lock is on (P5). */
    private fun applySecure(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    companion object {
        const val EXTRA_PROMPT = "io.nesin.mimmi.PROMPT"
        private const val KEY_UNLOCKED = "unlocked"
        private const val FOREGROUND_SYNC_MS = 30_000L
    }
}
