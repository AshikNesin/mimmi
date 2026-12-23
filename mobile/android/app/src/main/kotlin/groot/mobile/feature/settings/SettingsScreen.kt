package groot.mobile.feature.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import groot.kit.buildinfo.BuildInfo
import groot.kit.settings.SettingsActionRow
import groot.kit.settings.SettingsChoice
import groot.kit.settings.SettingsChoiceRow
import groot.kit.settings.SettingsFooter
import groot.kit.settings.SettingsInfoRow
import groot.kit.settings.SettingsNavigationRow
import groot.kit.settings.SettingsNote
import groot.kit.settings.SettingsSection
import groot.kit.settings.SettingsSwitchRow
import groot.kit.theme.S
import groot.kit.theme.ThemeMode
import groot.kit.theme.ThemeModeStore
import groot.mobile.R
import groot.mobile.data.DiaryRepository
import groot.mobile.data.LockTimeout
import groot.mobile.data.Prefs
import groot.mobile.data.reminder.Reminder
import groot.mobile.data.sync.SyncStatus
import groot.mobile.ui.brand.AppIcons
import groot.mobile.ui.brand.Brand
import groot.mobile.ui.components.ConfirmDialog
import groot.mobile.ui.components.GrootTopBar
import groot.mobile.ui.makerUrl
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

class SettingsViewModel(private val repo: DiaryRepository, private val theme: ThemeModeStore) : ViewModel() {
    val prefs: StateFlow<Prefs> = repo.prefs.state
    val themeMode: StateFlow<ThemeMode> = theme.themeMode.stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.System)
    val sync: StateFlow<SyncStatus> = repo.sync.status

    fun update(f: (Prefs) -> Prefs) = repo.prefs.update(f)
    fun syncNow() = viewModelScope.launch { repo.sync.sync() }
    fun disconnect() = repo.disconnect()
    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { theme.setThemeMode(mode) }
}

/**
 * Built from the kit's settings components; the kit's own screen is not used because Mimmi's sections differ.
 * Server, Privacy, Writing, Appearance, Sync, Disconnect (DESIGN.md §10.3).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun SettingsRoute(
    viewModel: SettingsViewModel,
    buildInfo: BuildInfo,
    onRecoveryKey: () -> Unit,
    onJournals: () -> Unit,
    onTags: () -> Unit,
    onTemplates: () -> Unit,
    onAbout: () -> Unit,
    onDisconnected: () -> Unit,
    onAppLockChange: (Boolean) -> Unit,
) {
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val sync by viewModel.sync.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmDisconnect by rememberSaveable { mutableStateOf(false) }
    var timeSheet by rememberSaveable { mutableStateOf(false) }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        viewModel.update { it.copy(reminder = ok) }
        Reminder.schedule(context, ok, prefs.reminderAt)
    }
    Scaffold(topBar = { GrootTopBar(stringResource(R.string.settings_title)) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(start = S.lg, end = S.lg, top = S.xs, bottom = S.xxl * 3),
            verticalArrangement = Arrangement.spacedBy(S.xl),
        ) {
            SettingsSection(stringResource(R.string.settings_server)) {
                SettingsInfoRow(stringResource(R.string.settings_address), prefs.serverUrl.removePrefix("https://"), icon = rememberVectorPainter(AppIcons.sync))
                val last = sync.lastSyncAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()) }
                SettingsActionRow(
                    title = stringResource(R.string.settings_sync_now),
                    summary = (last?.let { stringResource(R.string.settings_last_sync, groot.mobile.ui.components.Formats.dateLine(it)) } ?: stringResource(R.string.settings_never_synced)) +
                        if (sync.pending > 0) " · " + pluralStringResource(R.plurals.status_pending, sync.pending, sync.pending) else "",
                    onClick = { viewModel.syncNow() },
                    icon = rememberVectorPainter(AppIcons.upload),
                )
            }
            SettingsSection(stringResource(R.string.settings_privacy)) {
                SettingsNavigationRow(stringResource(R.string.key_title), onRecoveryKey, icon = rememberVectorPainter(AppIcons.key), summary = stringResource(R.string.settings_key_summary))
                SettingsSwitchRow(
                    stringResource(R.string.settings_app_lock),
                    checked = prefs.appLock,
                    onCheckedChange = onAppLockChange,
                    icon = rememberVectorPainter(AppIcons.lock),
                    summary = stringResource(R.string.settings_app_lock_summary),
                )
                if (prefs.appLock) {
                    SettingsChoiceRow(
                        stringResource(R.string.settings_lock_after),
                        options = listOf(
                            SettingsChoice(LockTimeout.Immediately, stringResource(R.string.lock_immediately)),
                            SettingsChoice(LockTimeout.OneMinute, stringResource(R.string.lock_1m)),
                            SettingsChoice(LockTimeout.FiveMinutes, stringResource(R.string.lock_5m)),
                        ),
                        selected = prefs.lockTimeout,
                        onSelect = { t -> viewModel.update { it.copy(lockTimeout = t) } },
                        icon = rememberVectorPainter(AppIcons.clock),
                    )
                }
            }
            SettingsSection(stringResource(R.string.settings_writing)) {
                SettingsNavigationRow(stringResource(R.string.journals), onJournals, icon = rememberVectorPainter(AppIcons.book))
                SettingsNavigationRow(stringResource(R.string.tags), onTags, icon = rememberVectorPainter(AppIcons.tag))
                SettingsNavigationRow(stringResource(R.string.templates), onTemplates, icon = rememberVectorPainter(AppIcons.template))
                SettingsSwitchRow(
                    stringResource(R.string.settings_reminder),
                    checked = prefs.reminder,
                    onCheckedChange = { on ->
                        if (on && Build.VERSION.SDK_INT >= 33) {
                            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.update { it.copy(reminder = on) }
                            Reminder.schedule(context, on, prefs.reminderAt)
                        }
                    },
                    icon = rememberVectorPainter(AppIcons.pen),
                    summary = stringResource(R.string.settings_reminder_summary),
                )
                if (prefs.reminder) {
                    SettingsNavigationRow(
                        stringResource(R.string.settings_reminder_time),
                        { timeSheet = true },
                        icon = rememberVectorPainter(AppIcons.clock),
                        value = groot.mobile.ui.components.Formats.timeOfDay(prefs.reminderAt),
                    )
                }
            }
            SettingsSection(stringResource(R.string.settings_appearance)) {
                SettingsChoiceRow(
                    stringResource(groot.kit.R.string.groot_kit_theme),
                    options = listOf(
                        SettingsChoice(
                            ThemeMode.System,
                            stringResource(groot.kit.R.string.groot_kit_theme_system),
                            stringResource(groot.kit.R.string.groot_kit_theme_system_summary),
                        ),
                        SettingsChoice(ThemeMode.Light, stringResource(groot.kit.R.string.groot_kit_theme_light)),
                        SettingsChoice(ThemeMode.Dark, stringResource(groot.kit.R.string.groot_kit_theme_dark)),
                    ),
                    selected = themeMode,
                    onSelect = { viewModel.setThemeMode(it) },
                    icon = painterResource(groot.kit.R.drawable.groot_kit_ic_theme),
                )
            }
            SettingsSection(stringResource(R.string.settings_sync)) {
                SettingsSwitchRow(
                    stringResource(R.string.settings_wifi_only),
                    checked = prefs.wifiOnly,
                    onCheckedChange = { on -> viewModel.update { it.copy(wifiOnly = on) } },
                    icon = rememberVectorPainter(AppIcons.video),
                    summary = stringResource(R.string.settings_wifi_only_summary),
                )
                SettingsSwitchRow(
                    stringResource(R.string.settings_keep_all),
                    checked = prefs.keepAllMedia,
                    onCheckedChange = { on -> viewModel.update { it.copy(keepAllMedia = on) } },
                    icon = rememberVectorPainter(AppIcons.image),
                    summary = stringResource(R.string.settings_keep_all_summary),
                )
            }
            SettingsSection(stringResource(R.string.about_title)) {
                SettingsNavigationRow(stringResource(R.string.about_title), onAbout, icon = rememberVectorPainter(AppIcons.book), value = buildInfo.versionName)
            }
            SettingsSection(null) {
                SettingsActionRow(
                    stringResource(R.string.settings_disconnect),
                    { confirmDisconnect = true },
                    icon = rememberVectorPainter(AppIcons.close),
                    summary = stringResource(R.string.settings_disconnect_summary),
                    destructive = true,
                )
            }
            SettingsNote(stringResource(R.string.settings_privacy_note))
            val uri = androidx.compose.ui.platform.LocalUriHandler.current
            val maker = makerUrl()
            SettingsFooter(stringResource(R.string.about_footer, stringResource(R.string.config_maker_name)), onClick = { runCatching { uri.openUri(maker) } })
        }
    }
    if (confirmDisconnect) {
        ConfirmDialog(
            stringResource(R.string.settings_disconnect),
            stringResource(R.string.settings_disconnect_confirm),
            stringResource(R.string.disconnect),
            { viewModel.disconnect(); onDisconnected() },
            { confirmDisconnect = false },
        )
    }
    if (timeSheet) {
        val tp = rememberTimePickerState(prefs.reminderAt / 60, prefs.reminderAt % 60)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { timeSheet = false },
            confirmButton = {
                TextButton(onClick = {
                    val m = tp.hour * 60 + tp.minute
                    viewModel.update { it.copy(reminderAt = m) }
                    Reminder.schedule(context, true, m)
                    timeSheet = false
                }) { Text(stringResource(R.string.done), color = Brand.accent) }
            },
            dismissButton = { TextButton(onClick = { timeSheet = false }) { Text(stringResource(R.string.cancel)) } },
            text = { TimePicker(tp) },
            containerColor = MaterialTheme.colorScheme.background,
        )
    }
}
