package groot.mobile

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.widget.Toast
import androidx.core.content.ContextCompat
import groot.kit.buildinfo.BuildInfo
import groot.kit.log.Log
import groot.kit.theme.ThemeModeStore
import groot.mobile.data.AppPrefs
import groot.mobile.data.DiaryRepository
import groot.mobile.data.crypto.KeystoreKeyStorage
import groot.mobile.data.crypto.Vault
import groot.mobile.data.db.DiaryDb
import groot.mobile.data.db.DiaryStore
import groot.mobile.data.markdown.Prompts
import groot.mobile.data.media.JxlCodec
import groot.mobile.data.media.MediaFiles
import groot.mobile.data.media.MediaImporter
import groot.mobile.data.media.Packing
import groot.mobile.data.media.VoiceRecorder
import groot.mobile.data.sync.SyncEngine
import groot.mobile.data.sync.SyncScheduler
import java.io.File

class GrootMobileApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        Log.enabled = BuildConfig.DEBUG
        container = AppContainer(this)
        if (container.prefs.current.setupDone) SyncScheduler.schedulePeriodic(this)
    }
}

/** Manual dependency wiring; no DI framework (RFC 0001 §3). */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val root: File = appContext.filesDir

    val prefs: AppPrefs = AppPrefs.create(appContext)
    val themeMode: ThemeModeStore = ThemeModeStore.create(appContext)
    val vault = Vault(KeystoreKeyStorage(File(root, "master.key")))
    val store = DiaryStore(DiaryDb(appContext))
    val files = MediaFiles(root)
    private val packing = Packing(files, JxlCodec(appContext))
    val prompts: Prompts by lazy { Prompts.load(appContext) }
    val recorder: VoiceRecorder by lazy { VoiceRecorder(appContext) }

    val sync: SyncEngine = SyncEngine(
        store = store,
        cipher = { if (vault.isSetUp) vault.records() else null },
        api = { repository.api() },
        files = files,
        mediaAllowed = { !prefs.current.wifiOnly || unmetered() },
        mediaLimit = { if (prefs.current.keepAllMedia) null else SyncEngine.MEDIA_LIMIT },
    )

    val repository: DiaryRepository = DiaryRepository(
        store = store,
        vault = vault,
        prefs = prefs,
        files = files,
        importer = MediaImporter(appContext, files, packing),
        sync = sync,
        packing = packing,
        onChanged = {
            sync.refreshPending()
            if (prefs.current.setupDone) SyncScheduler.syncSoon(appContext)
        },
        onImportFailed = {
            ContextCompat.getMainExecutor(appContext).execute { Toast.makeText(appContext, R.string.attach_failed_late, Toast.LENGTH_LONG).show() }
        },
    )

    /** Lazy: the kit reads nothing but the theme key at startup. */
    val buildInfo: BuildInfo by lazy { BuildInfo.from(appContext, commit = BuildConfig.GIT_COMMIT) }

    private fun unmetered(): Boolean {
        val cm = appContext.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}
