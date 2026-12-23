package groot.mobile.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class LockTimeout(val millis: Long) { Immediately(0), OneMinute(60_000), FiveMinutes(300_000) }

data class Prefs(
    val serverUrl: String = "",
    val token: String = "",
    val setupDone: Boolean = false,
    val appLock: Boolean = false,
    val lockTimeout: LockTimeout = LockTimeout.Immediately,
    val wifiOnly: Boolean = true,
    /** Keep every full-size file on the phone, instead of removing the oldest over the storage limit. */
    val keepAllMedia: Boolean = false,
    val reminder: Boolean = false,
    /** Minutes after midnight. */
    val reminderAt: Int = 21 * 60,
    /** A journal id, or null for "All entries". Per device, not synced (DESIGN.md §8.6). */
    val selectedJournal: String? = null,
    val promptOffset: Int = 0,
)

/** Device settings, app-private and excluded from backup. Synchronous so workers can read them. */
class AppPrefs(private val sp: SharedPreferences) {
    private val _state = MutableStateFlow(read())
    val state: StateFlow<Prefs> = _state.asStateFlow()
    val current: Prefs get() = _state.value

    private fun read() = Prefs(
        serverUrl = sp.getString("server_url", "")!!,
        token = sp.getString("token", "")!!,
        setupDone = sp.getBoolean("setup_done", false),
        appLock = sp.getBoolean("app_lock", false),
        lockTimeout = LockTimeout.entries.getOrElse(sp.getInt("lock_timeout", 0)) { LockTimeout.Immediately },
        wifiOnly = sp.getBoolean("wifi_only", true),
        keepAllMedia = sp.getBoolean("keep_all_media", false),
        reminder = sp.getBoolean("reminder", false),
        reminderAt = sp.getInt("reminder_at", 21 * 60),
        selectedJournal = sp.getString("journal", null),
        promptOffset = sp.getInt("prompt_offset", 0),
    )

    fun update(f: (Prefs) -> Prefs) {
        val n = f(_state.value)
        sp.edit()
            .putString("server_url", n.serverUrl)
            .putString("token", n.token)
            .putBoolean("setup_done", n.setupDone)
            .putBoolean("app_lock", n.appLock)
            .putInt("lock_timeout", n.lockTimeout.ordinal)
            .putBoolean("wifi_only", n.wifiOnly)
            .putBoolean("keep_all_media", n.keepAllMedia)
            .putBoolean("reminder", n.reminder)
            .putInt("reminder_at", n.reminderAt)
            .putString("journal", n.selectedJournal)
            .putInt("prompt_offset", n.promptOffset)
            .commit()
        _state.value = n
    }

    fun clear() {
        sp.edit().clear().commit()
        _state.value = Prefs()
    }

    companion object {
        fun create(context: Context) = AppPrefs(context.getSharedPreferences("mimmi", Context.MODE_PRIVATE))
    }
}
