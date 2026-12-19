package groot.mobile.navigation

import android.net.Uri
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import groot.kit.theme.S
import groot.mobile.AppContainer
import groot.mobile.feature.about.AboutScreen
import groot.mobile.feature.editor.Capture
import groot.mobile.feature.editor.EditorRoute
import groot.mobile.feature.editor.EditorViewModel
import groot.mobile.feature.entry.EntryRoute
import groot.mobile.feature.entry.EntryViewModel
import groot.mobile.feature.journals.JournalsRoute
import groot.mobile.feature.journals.JournalsViewModel
import groot.mobile.feature.onboarding.OnboardingRoute
import groot.mobile.feature.onboarding.OnboardingViewModel
import groot.mobile.feature.onboarding.RecoveryKeyScreen
import groot.mobile.feature.recorder.RecorderScreen
import groot.mobile.feature.search.SearchRoute
import groot.mobile.feature.search.SearchViewModel
import groot.mobile.feature.share.SharedContent
import groot.mobile.feature.tags.TagsRoute
import groot.mobile.feature.tags.TagsViewModel
import groot.mobile.feature.templates.TemplateEditorRoute
import groot.mobile.feature.templates.TemplatesRoute
import groot.mobile.feature.templates.TemplatesViewModel
import groot.mobile.ui.factory
import java.io.File
import java.time.LocalDate

object Routes {
    const val ONBOARDING = "onboarding"
    const val MAIN = "main"
    const val EDITOR = "editor?id={id}&template={template}&prompt={prompt}&capture={capture}&recording={recording}&date={date}&shared={shared}"
    const val ENTRY = "entry/{id}"
    const val RECORD = "record?then={then}"
    const val SEARCH = "search?tag={tag}"
    const val JOURNALS = "journals"
    const val TAGS = "tags"
    const val TEMPLATES = "templates"
    const val TEMPLATE = "template?id={id}"
    const val KEY = "key"
    const val ABOUT = "about"

    fun editor(id: String? = null, template: String? = null, prompt: String? = null, capture: Capture? = null, recording: String? = null, date: LocalDate? = null, shared: Boolean = false): String {
        val q = listOfNotNull(
            id?.let { "id=$it" },
            template?.let { "template=$it" },
            prompt?.let { "prompt=${Uri.encode(it)}" },
            capture?.let { "capture=${it.name}" },
            recording?.let { "recording=${Uri.encode(it)}" },
            date?.let { "date=$it" },
            "shared=1".takeIf { shared },
        )
        return "editor" + if (q.isEmpty()) "" else "?" + q.joinToString("&")
    }

    fun entry(id: String) = "entry/$id"
    fun search(tag: String? = null) = "search" + (tag?.let { "?tag=${Uri.encode(it)}" } ?: "")
    fun template(id: String?) = "template" + (id?.let { "?id=$it" } ?: "")
}

private const val TRANSITION_MS = 250
private val easing = FastOutSlowInEasing
private fun AnimatedContentTransitionScope<NavBackStackEntry>.enter(): EnterTransition = slideInHorizontally(tween(TRANSITION_MS, easing = easing)) { it }
private fun AnimatedContentTransitionScope<NavBackStackEntry>.popExit(): ExitTransition = slideOutHorizontally(tween(TRANSITION_MS, easing = easing)) { it }

private fun opt(name: String) = navArgument(name) { type = NavType.StringType; nullable = true; defaultValue = null }

@Composable
fun AppNavHost(
    container: AppContainer,
    onAppLockChange: (Boolean) -> Unit,
    onViewKey: (onAllowed: () -> Unit) -> Unit,
    openPrompt: Boolean,
    onPromptHandled: () -> Unit,
    share: SharedContent?,
    onShareHandled: () -> Unit,
    navController: NavHostController = rememberNavController(),
) {
    val repo = container.repository
    val setupDone = remember { container.prefs.current.setupDone && container.vault.isSetUp }
    var pendingTag by remember { mutableStateOf<String?>(null) }
    val thumb: (String?) -> File? = { repo.thumbFile(it) }

    fun openEditor(route: String) = navController.navigate(route)

    // A share from another app opens a new entry with it; the editor takes it once loaded.
    var shareForEditor by remember { mutableStateOf<SharedContent?>(null) }
    LaunchedEffect(share) {
        if (share != null) {
            if (container.prefs.current.setupDone) {
                shareForEditor = share
                openEditor(Routes.editor(shared = true))
            }
            onShareHandled()
        }
    }

    LaunchedEffect(openPrompt) {
        if (openPrompt && container.prefs.current.setupDone) {
            val p = container.prompts
            openEditor(Routes.editor(prompt = p[p.ofDay(LocalDate.now())]))
            onPromptHandled()
        }
    }

    NavHost(
        navController = navController,
        startDestination = if (setupDone) Routes.MAIN else Routes.ONBOARDING,
        enterTransition = { enter() },
        exitTransition = { ExitTransition.KeepUntilTransitionsFinished },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { popExit() },
        predictivePopEnterTransition = { EnterTransition.None },
        predictivePopExitTransition = { popExit() },
    ) {
        composable(Routes.ONBOARDING) {
            Screen {
                val vm: OnboardingViewModel = viewModel(factory = factory { OnboardingViewModel(repo) })
                OnboardingRoute(vm) {
                    groot.mobile.data.sync.SyncScheduler.schedulePeriodic(navController.context)
                    navController.navigate(Routes.MAIN) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
                }
            }
        }
        composable(Routes.MAIN) {
            Screen {
                MainShell(
                    container = container,
                    pendingTag = pendingTag,
                    onTagConsumed = { pendingTag = null },
                    onOpenEntry = { navController.navigate(Routes.entry(it)) },
                    onEditEntry = { navController.navigate(Routes.editor(id = it)) },
                    onNew = { openEditor(it) },
                    onVoice = { navController.navigate("record?then=new") },
                    onSearch = { navController.navigate(Routes.search(it)) },
                    onJournals = { navController.navigate(Routes.JOURNALS) },
                    onTags = { navController.navigate(Routes.TAGS) },
                    onTemplates = { navController.navigate(Routes.TEMPLATES) },
                    onKey = { onViewKey { navController.navigate(Routes.KEY) } },
                    onAbout = { navController.navigate(Routes.ABOUT) },
                    onAppLockChange = onAppLockChange,
                    onDisconnected = {
                        groot.mobile.data.sync.SyncScheduler.cancelAll(navController.context)
                        navController.navigate(Routes.ONBOARDING) { popUpTo(0) }
                    },
                )
            }
        }
        composable(
            Routes.EDITOR,
            arguments = listOf(opt("id"), opt("template"), opt("prompt"), opt("capture"), opt("recording"), opt("date"), opt("shared")),
        ) { entry ->
            Screen {
                val args = entry.arguments
                val id = args?.getString("id")
                val vm: EditorViewModel = viewModel(
                    factory = factory {
                        EditorViewModel(repo, id, args?.getString("template"), args?.getString("prompt"), args?.getString("date"))
                    },
                )
                val handle = entry.savedStateHandle
                val fromRecorder by handle.getStateFlow<String?>("recording", null).collectAsStateWithLifecycle()
                var initialRecording by remember { mutableStateOf(args?.getString("recording")) }
                EditorRoute(
                    viewModel = vm,
                    captureDir = container.files.capture,
                    thumb = thumb,
                    initialCapture = args?.getString("capture")?.let { runCatching { Capture.valueOf(it) }.getOrNull() },
                    recording = (fromRecorder ?: initialRecording)?.let(::File),
                    onRecordingConsumed = { handle["recording"] = null; initialRecording = null },
                    shared = shareForEditor.takeIf { args?.getString("shared") == "1" },
                    onSharedConsumed = { shareForEditor = null },
                    onRecordVoice = { navController.navigate("record?then=back") },
                    onClose = { navController.popBackStack() },
                )
            }
        }
        composable(Routes.RECORD, arguments = listOf(opt("then"))) { entry ->
            Screen {
                val then = entry.arguments?.getString("then")
                var done by remember { mutableStateOf(false) }
                RecorderScreen(
                    recorder = container.recorder,
                    dir = container.files.capture,
                    onFinished = { f ->
                        if (done) return@RecorderScreen
                        done = true
                        if (then == "new") {
                            navController.navigate(Routes.editor(recording = f.absolutePath)) { popUpTo(Routes.RECORD) { inclusive = true } }
                        } else {
                            navController.previousBackStackEntry?.savedStateHandle?.set("recording", f.absolutePath)
                            navController.popBackStack()
                        }
                    },
                    onDiscard = { if (!done) { done = true; navController.popBackStack() } },
                )
            }
        }
        composable(Routes.ENTRY, arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
            Screen {
                val id = entry.arguments?.getString("id").orEmpty()
                val vm: EntryViewModel = viewModel(factory = factory { EntryViewModel(repo, id) })
                EntryRoute(
                    vm,
                    onBack = { navController.popBackStack() },
                    onEdit = { navController.navigate(Routes.editor(id = it)) },
                    onTag = { t -> pendingTag = t; navController.popBackStack(Routes.MAIN, false) },
                    onDeleted = { navController.popBackStack() },
                )
            }
        }
        composable(Routes.SEARCH, arguments = listOf(opt("tag"))) { entry ->
            Screen {
                val vm: SearchViewModel = viewModel(factory = factory { SearchViewModel(repo) })
                SearchRoute(vm, entry.arguments?.getString("tag"), { navController.popBackStack() }, { navController.navigate(Routes.entry(it)) }, { navController.navigate(Routes.TAGS) })
            }
        }
        composable(Routes.JOURNALS) {
            Screen {
                val vm: JournalsViewModel = viewModel(factory = factory { JournalsViewModel(repo) })
                JournalsRoute(vm) { navController.popBackStack() }
            }
        }
        composable(Routes.TAGS) {
            Screen {
                val vm: TagsViewModel = viewModel(factory = factory { TagsViewModel(repo) })
                TagsRoute(vm, { navController.popBackStack() }) { t -> pendingTag = t; navController.popBackStack(Routes.MAIN, false) }
            }
        }
        composable(Routes.TEMPLATES) {
            Screen {
                val vm: TemplatesViewModel = viewModel(factory = factory { TemplatesViewModel(repo) })
                TemplatesRoute(vm, { navController.popBackStack() }) { id -> navController.navigate(Routes.template(id)) }
            }
        }
        composable(Routes.TEMPLATE, arguments = listOf(opt("id"))) { entry ->
            Screen {
                val vm: TemplatesViewModel = viewModel(factory = factory { TemplatesViewModel(repo) })
                TemplateEditorRoute(vm, entry.arguments?.getString("id")) { navController.popBackStack() }
            }
        }
        composable(Routes.KEY) {
            Screen {
                val key = remember { runCatching { container.vault.recoveryKey() }.getOrDefault("") }
                RecoveryKeyScreen(key, saved = true, onSavedChange = {}, onContinue = null, onClose = { navController.popBackStack() })
            }
        }
        composable(Routes.ABOUT) {
            Screen { AboutScreen(buildInfo = container.buildInfo, onNavigateUp = { navController.popBackStack() }) }
        }
    }
}

/** An opaque background and a soft edge shadow, so a sliding screen reads as a sheet over the one behind. */
@Composable
private fun Screen(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().shadow(S.md).background(MaterialTheme.colorScheme.background)) { content() }
}
