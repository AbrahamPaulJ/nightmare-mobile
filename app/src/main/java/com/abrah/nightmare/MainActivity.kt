package com.abrah.nightmare

import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import com.abrah.nightmare.ui.LoraBrowserContent
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.abrah.nightmare.canvas.CanvasScreen
import com.abrah.nightmare.ui.MeasureTextStyle
import com.abrah.nightmare.ui.NoteTextStyle
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ScreenHeader
import com.abrah.nightmare.ui.DeviceSheet
import com.abrah.nightmare.ui.LibraryScreen
import com.abrah.nightmare.ui.ModelsScreen
import com.abrah.nightmare.ui.WorkflowsScreen
import com.abrah.nightmare.canvas.share

/** What the header shows: the build that produced this APK. */
val HARNESS_VERSION: String =
    "harness " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")"

/** ⚠ A [LanguageActivity]: the screen is drawn in the language chosen in Settings, whatever the phone hands it. */
class MainActivity : LanguageActivity() {

    /**
     * An op requested by intent, and a counter so the SAME op twice in a row
     * still fires twice.
     *
     * ⚠ This exists because driving the harness by tapping is genuinely unsafe:
     * the phone is in someone's hand, and a tap aimed at a screenshot taken
     * seconds ago lands wherever the screen has moved on to -- once, into the
     * user's Telegram. `mCurrentFocus` must be re-checked before every tap, and
     * the only way to make that rule cheap is to not need taps. See
     * notes/HANDOFF.md section 5.
     */
    private var pending by mutableStateOf<String?>(null)
    private var pendingNonce by mutableIntStateOf(0)

    /**
     * ⭐ Memory pressure, or the app leaving the screen: the segment models go
     * now rather than at their idle timeout (`segment/IdleRelease`). ⚠ Their
     * cached results stay, so nothing already drawn changes.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // ⭐ The resident checkpoint: out of sight arms [BackendIdle]'s grace
        // period — ⚠ a backstop only: [onStop] is what actually arrives on this
        // phone, UI_HIDDEN was never seen. Real pressure skips it. ⚠ TRIM_MEMORY_BACKGROUND is NOT
        // pressure — it is routine on leaving the screen, and treating it as
        // pressure would defeat the grace period for a trip to the photo picker.
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) BackendIdle.hidden()
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            BackendIdle.pressure()
            // ⭐ The Results pictures too: caches of files on disk, decoded again on demand. ⚠ Real pressure
            // only, not UI_HIDDEN: a trip to the share sheet must not blank the viewer for a decode on return.
            runCatching { harnessViewModel().trimPictureCaches() }
            // ⭐ The executor's pictures past their budget, when nothing is running (the canvas keeps its own).
            runCatching { harnessViewModel().trimImagesForMemory() }
        }
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            // ⭐ All five, IP-Adapter included — it was missing here ([PictureModels]).
            PictureModels.releaseAll()
        }
    }

    /** ⭐ Back in front: a resident checkpoint stays ([BackendIdle]). */
    override fun onStart() {
        super.onStart()
        BackendIdle.visible()
        runCatching { harnessViewModel().backOnScreen() }
    }

    /**
     * ⭐⭐ Off the screen — Home, another app, the photo picker, recents: arms
     * [BackendIdle]'s grace period, the counterpart of [onStart]'s cancel.
     *
     * ⚠⚠ This used to be `onTrimMemory(TRIM_MEMORY_UI_HIDDEN)` alone, and on this
     * One UI phone that never arrived: with per-decision logging, 2026-09-28,
     * not one `hidden:` line in two sessions of leaving the app — so the
     * one-minute release shipped in 1.6.049 had never fired (a swipe on 1.6.052
     * held the model 3+ minutes). `onStop` is the activity's own callback and
     * always comes. ⚠ Not on a rotation, which stops and restarts at once.
     */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) BackendIdle.hidden()
        // ⭐ The autosave, flushed here: the view model outlives the activity ([AppViewModels]), so its onCleared no
        // longer runs when the app is closed.
        if (!isChangingConfigurations) runCatching { harnessViewModel().flushAutosave() }
        // ⭐ The pictures and the small models, a minute later ([HarnessViewModel.leftScreen]).
        runCatching { harnessViewModel().leftScreen(turning = isChangingConfigurations) }
    }

    /** ⚠ The process-wide view model ([AppViewModels]), the one the screen draws. */
    private fun harnessViewModel(): HarnessViewModel = androidx.lifecycle.ViewModelProvider(
        AppViewModels, androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.getInstance(application),
    )[HarnessViewModel::class.java]

    /**
     * ⭐ Closed, not stepped away from — backed out of, or swiped from recents
     * with the process still up: the model goes now ([BackendIdle.exited]).
     * ⚠ Not on a rotation or other configuration change, which also destroys
     * this activity and comes straight back.
     */
    override fun onDestroy() {
        if (isFinishing && !isChangingConfigurations) BackendIdle.closed(this, "the app was closed", taskId)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // ⭐ First: a Java crash's stack for the next launch's report ([CrashReport.installHandler]).
        CrashReport.installHandler(this)
        enableEdgeToEdge()
        // ⚠ Before anything composes or any op runs: NODE_TYPES reads
        // SelectedModel for its `model` default, and the backend launches
        // against it. Loading late would render the first graph against the
        // previous selection.
        SelectedModel.load(this)
        DeviceProbe.loadHmxVerdict(this)
        AnimaNets.refresh(this)
        com.abrah.nightmare.canvas.RunProgress.load(this)
        // ⭐ The API, if it was left on (`api/ApiService.kt`).
        runCatching { com.abrah.nightmare.api.ApiService.syncWith(this) }
        // ⚠ Before NODE_TYPES is touched: the upscale node's default and its
        // dropdown read this cache, and an empty one makes a new node default to
        // an upscaler that may not be installed.
        UpscalerCatalog.refresh(this)
        // ⭐ Which checkpoints are on the phone, for the RECIPES: they are
        // built with no `Context` and must still prefer an installed model
        // over a 1 GB download (`Workflows.ctxKeyParams`).
        ModelCatalog.refreshInstalled(this)
        com.abrah.nightmare.segment.Segmenter.refresh(this)
        // ⚠⚠ The parser's twin of the line above, which was MISSING: without
        // it `Parser.installed` stayed false on every phone, so the mask window
        // never resolved a pick in the background and nothing auto-picked.
        com.abrah.nightmare.segment.Parser.refresh(this)
        com.abrah.nightmare.pose.PoseDetector.refresh(this)
        com.abrah.nightmare.detail.PartDetector.refresh(this)
        com.abrah.nightmare.pose.DepthEstimator.refresh(this)
        MaskDefaults.load(this)
        // ⭐ The DiT engine is a download too, since 1.5.502 — and an app
        // update wipes the older, APK-shipped copy out of the native dir.
        DitEngine.refresh(this)
        // ⭐ The video gate's remembered answer, before anything composes, so a
        // phone that cannot run video never draws a Video card for one frame.
        com.abrah.nightmare.npu.VideoGate.load(this, BuildConfig.VERSION_CODE)
        // ⚠ Before setContent: the theme decides the FIRST frame, and loading it
        // afterwards means a flash of the wrong palette on every cold start.
        Prefs.load(this)
        // ⚠ Off the main thread: the first load parses a ~3.6 MB tokenizer.json.
        // Nothing waits on it — the counts appear when it lands.
        val appCtx = applicationContext
        Thread { PromptTokens.ensureLoaded(appCtx) }.start()
        // ⚠ Only a fresh launch: a rotation or a relaunch from recents hands back the
        // SAME intent, which replayed the last adb op (`model_delete X`) every time.
        if (savedInstanceState == null) { takeOp(intent); takeShare(intent); takeExit(intent) }
        setContent {
            // ⚠⚠ Read from the view model, not from `Prefs` directly: the object
            // is a plain singleton with no Compose state, so a write to it would
            // change the value and recompose nothing.
            // ⭐ Process-scoped ([AppViewModels]): a finished activity no longer cancels a download or a render.
            val vm: HarnessViewModel = viewModel(
                viewModelStoreOwner = AppViewModels,
                factory = androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.getInstance(application),
            )
            // ⭐ Ask the chip once (the user's call, 2026-09-17), when its NPU runtime is here: this never downloads.
            androidx.compose.runtime.LaunchedEffect(Unit) { vm.probeVideoSupport() }
            // ⭐ GitHub #107: pictures shared in from another app go to the Send to dialog.
            val sharedNow = shared.value
            androidx.compose.runtime.LaunchedEffect(sharedNow) {
                if (sharedNow.isNotEmpty()) { vm.receiveShared(sharedNow); shared.value = emptyList() }
            }
            val dark = when (vm.theme) {
                Prefs.Theme.DARK, Prefs.Theme.BLACK -> true
                Prefs.Theme.LIGHT -> false
                Prefs.Theme.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
            }
            // ⚠⚠ The bar ICONS follow the app's theme, not the system's:
            // `enableEdgeToEdge` picks them from the system setting, so Light in
            // Settings on a dark-mode phone drew white icons on a white bar.
            val view = androidx.compose.ui.platform.LocalView.current
            androidx.compose.runtime.SideEffect {
                androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            // ⭐ Sideways, the navigation buttons hide until swiped in (GitHub #95: on the left they covered the sheets).
            val sideways = com.abrah.nightmare.ui.shortWindow()
            com.abrah.nightmare.ui.SidewaysBars(window, view, sideways)
            NightmareTheme(darkTheme = dark, black = vm.theme == Prefs.Theme.BLACK, accent = vm.accent, material3 = vm.material3) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    // ⭐ What a reportable ErrorNotice's share icon opens.
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.abrah.nightmare.ui.LocalErrorReport provides vm::errorReport,
                        com.abrah.nightmare.ui.LocalFailure provides com.abrah.nightmare.ui.FailureNow(vm.failure, vm::failed, vm::worked, vm::dismissFailure),
                        com.abrah.nightmare.ui.LocalBlankDiagnose provides vm::diagnoseBlank,
                        com.abrah.nightmare.ui.LocalUseEnabled provides vm.canUse,
                        com.abrah.nightmare.LocalBatchRoom provides vm.batchRoom,
                    ) {
                        // ⚠ The camera hole and, while swiped in, the buttons sit at a SIDE when sideways. Zero in portrait.
                        androidx.compose.foundation.layout.Box(
                            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                        ) {
                            ExitGuard(vm)
                            HarnessScreen(op = pending, nonce = pendingNonce, vm = vm)
                        }
                    }
                }
            }
        }
    }

    /**
     * ⚠ Required, not belt-and-braces. `am start` on an activity that is already
     * running delivers here and NOT to onCreate, so without this the second
     * scripted op of a session is silently dropped -- which looks exactly like
     * an op that ran and did nothing.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeOp(intent)
        takeShare(intent)
        takeExit(intent)
    }

    /** ⭐ The notification's Exit ([BackendKeepAliveService]): handed to the composition, which asks if busy. */
    private val exitRequest = androidx.compose.runtime.mutableIntStateOf(0)

    private fun takeExit(intent: Intent?) {
        intent ?: return
        if (!isExitRequest(intent)) return
        intent.removeExtra(EXTRA_EXIT)
        exitRequest.intValue++
    }

    /** ⭐ Closed for real: the task leaves recents and [onDestroy] lets the model go ([BackendIdle.exited]). */
    private fun closeApp() {
        finishAndRemoveTask()
        // ⚠ Said here too: with a second card open (a shared picture's), [onDestroy] takes this for tidying up and keeps the model.
        BackendIdle.exited("Exit")
    }

    /**
     * ⭐ Back on the home screen while a download or render runs, and the notification's Exit (a tester, 2026-12-01:
     * "pressing back just exits the app … I was downloading WAN and it got nuked"). Back used to finish the activity,
     * which cleared the view model and cancelled its download. Now, busy, Back goes to the background like Home, with
     * no question (the user, 2026-12-02: "it will run in background with notif anyway"): the activity and its jobs
     * live on under the keep-alive. Idle, Back leaves as before. Only the notification's Exit asks, when busy:
     * Keep running, or Stop and exit.
     *
     * ⚠ Composed BEFORE the screen, so its Back callback is registered first and every sheet, dialog and drawer
     * handler composed after it wins over it.
     */
    @Composable
    private fun ExitGuard(vm: HarnessViewModel) {
        var asking by remember { mutableStateOf(false) }
        // ⚠ Audit A05-3: an API client's render is work too ([RunLock]); it sets neither `busy` nor `installing`.
        BackHandler(enabled = vm.working || RunLock.heldBy != null) { moveTaskToBack(true) }
        val request = exitRequest.intValue
        androidx.compose.runtime.LaunchedEffect(request) {
            if (request == 0) return@LaunchedEffect
            if (vm.working || RunLock.heldBy != null) asking = true else closeApp()
        }
        if (asking) com.abrah.nightmare.ui.StudioDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.exit_busy_title)) },
            text = { Text(stringResource(R.string.exit_busy_body)) },
            confirmButton = {
                com.abrah.nightmare.ui.StudioButton(onClick = { asking = false; moveTaskToBack(true) }) {
                    Text(stringResource(R.string.exit_keep_running))
                }
            },
            dismissButton = {
                androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    com.abrah.nightmare.ui.StudioOutlinedButton(onClick = { asking = false }) { Text(stringResource(R.string.cancel)) }
                    com.abrah.nightmare.ui.StudioOutlinedButton(onClick = { asking = false; vm.stopAll(); closeApp() }) {
                        Text(stringResource(R.string.exit_stop_and_exit))
                    }
                }
            },
        )
    }

    /**
     * ⭐ Pictures shared in from another app (GitHub #107), for [HarnessViewModel.receiveShared]. ⚠ Once: the action is
     * cleared so a rotation or a return from history does not offer them again.
     */
    private fun takeShare(intent: Intent?) {
        intent ?: return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) return
        val uris = sharedUris(intent)
        intent.action = null
        if (uris.isNotEmpty()) shared.value = uris
    }

    /** ⭐ What [takeShare] took, handed to the view model by the composition (it owns the VM). */
    private val shared = androidx.compose.runtime.mutableStateOf<List<android.net.Uri>>(emptyList())

    private fun takeOp(intent: Intent?) {
        intent ?: return
        // ⚠⚠ Ops arrive ONLY through the `.HarnessEntry` alias, which the manifest guards
        // with DUMP (the shell holds it, no installed app can): this activity is the
        // exported launcher, so any app could otherwise send `op model_delete`.
        if (intent.component?.className != "$packageName.HarnessEntry") return
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val op = intent.getStringExtra(EXTRA_OP) ?: return
        intent.removeExtra(EXTRA_OP)
        // ⚠ The `arg` extra too, as `OpService` reads it — it was dropped here,
        // so a foreground `dit_bench t2i,20` arrived with no arguments (2026-10-06).
        pending = op + (intent.getStringExtra(OpService.EXTRA_ARG)?.let { "\u0000$it" } ?: "")
        pendingNonce++
    }

    companion object {
        /**
         * `adb shell am start -n com.abrah.nightmare/.HarnessEntry --es op start`
         *
         * Ops: start, stop, health, encode_text, vae_decode, sample, graph.
         */
        const val EXTRA_OP = "op"

        /** The notification's Exit ([BackendKeepAliveService]). */
        const val EXTRA_EXIT = "exit"

        /**
         * ⭐ The alias the notification's Exit names; the manifest keeps it unexported. ⚠ The manifest's `.ExitEntry`
         * is read against the namespace, not the applicationId, so this is spelled out rather than built from
         * `packageName`.
         */
        const val EXIT_ENTRY = "com.abrah.nightmare.ExitEntry"

        /**
         * ⭐ An exit is honoured ONLY through [EXIT_ENTRY], as an op only through `.HarnessEntry`: this activity is the
         * exported launcher, so any app in front could send the extra and close an idle Nightmare, dropping its model.
         * ⚠ Not from history: a relaunch from recents hands back the same intent.
         */
        internal fun isExitRequest(intent: Intent): Boolean =
            intent.component?.className == EXIT_ENTRY &&
                intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 &&
                intent.getBooleanExtra(EXTRA_EXIT, false)

        /**
         * ⭐ The pictures a share brings ([takeShare]): the addresses in its stream extra; none for any other intent.
         * ⚠⚠ Any app in front writes these extras (security review, 2026-12-24). Ones that cannot be read at all (a
         * class of the sender's that this app does not have ends the read with an exception) are no share: read
         * bare, they ended the app, and the render or download it was on. And a list is kept only where it holds
         * addresses: before Android 14 nothing checks what a shared list holds, and the first other thing in it
         * failed later, on the copying thread.
         */
        internal fun sharedUris(intent: Intent): List<android.net.Uri> = runCatching {
            when (intent.action) {
                Intent.ACTION_SEND -> listOfNotNull(
                    androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, android.net.Uri::class.java),
                )
                Intent.ACTION_SEND_MULTIPLE ->
                    androidx.core.content.IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, android.net.Uri::class.java)
                        .orEmpty().filterIsInstance<android.net.Uri>()
                else -> emptyList<android.net.Uri>()
            }
        }.getOrDefault(emptyList())
    }
}

@Composable
fun HarnessScreen(
    op: String? = null,
    nonce: Int = 0,
    vm: HarnessViewModel = viewModel(),
) {
    // ⭐ The sidebar (`ui/ShellDrawer.kt`) and its Save flow, which opens the canvas's own dialog.
    var drawerOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    com.abrah.nightmare.ui.KeptDraft(read = { vm.chatDraft }, write = { vm.chatDraft = it })
    var saveRequest by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // ⭐ …and the "Save, then open" answer of the unsaved-flow dialog raises the same one.
    // ⚠ Against the last ask HANDLED, saved across recreation: `saveAsk` only grows and the
    // VM outlives a rotation, so `> 0` reopened the Save dialog on every config change.
    var seenSaveAsk by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(vm.saveAsk) }
    LaunchedEffect(vm.saveAsk) { if (vm.saveAsk > seenSaveAsk) { seenSaveAsk = vm.saveAsk; saveRequest++ } }
    // ⭐⭐ A sidebar tap's destination is composed two frames later, after the sidebar has gone
    // (the user, 2026-10-09: "delay when i click models … i can see it disappear late").
    val shellScope = androidx.compose.runtime.rememberCoroutineScope()
    val openLater: (() -> Unit) -> Unit = { open ->
        shellScope.launch {
            androidx.compose.runtime.withFrameNanos { }
            androidx.compose.runtime.withFrameNanos { }
            open()
        }
    }
    // One probe on open. A harness that makes you press a button to learn
    // whether anything is running wastes the first second of every session.
    // ⚠ Skipped when this composition was started BY an op. Both effects run on
    // first composition, checkBackend() takes the view model's `busy` latch
    // first, and runOp then loses it -- the op is dropped with "already
    // running" and the harness looks like it ignored the intent. Measured
    // 2026-09-08: this is exactly what "start backend ignored" was. An op
    // supersedes the opening probe rather than racing it.
    LaunchedEffect(Unit) { if (nonce == 0 || op == null) vm.checkBackend() }
    // Keyed on the nonce, not the op: the same op asked for twice is two
    // requests, and a LaunchedEffect keyed on the string alone would run once.
    LaunchedEffect(nonce) { if (nonce > 0 && op != null) vm.runOp(op) }

    // ⚠ Two screens behind one switch rather than two activities: the canvas
    // and the harness share a view model, and therefore one executor, one image
    // store and one backend. Two activities would mean two of each, and a graph
    // run from the canvas would not be cached for the harness or the reverse.
    // ⚠ Loaded when the canvas is first shown, not at app start: reading the
    // file needs the node types, and resolving those builds the QuickJS runtime.
    LaunchedEffect(vm.showCanvas) { if (vm.showCanvas) vm.restoreWorkflow() }

    // ⭐⭐ The load readout, polled while the canvas is up.
    //
    // ⚠⚠ POLLED rather than pushed, because the number worth seeing is the one
    // DURING a render — free RAM falls as the UNet stages in, and that is the
    // whole point of showing it. A value refreshed only on backend up/down
    // would sit still through the twenty-four seconds it is describing.
    //
    // ⚠ Every 2 s, and it is one `ActivityManager.getMemoryInfo` plus a
    // `File.length()`. ⚠ Stops when the canvas is not showing, so it costs
    // nothing behind the library or in the background.
    LaunchedEffect(vm.showCanvas) {
        while (vm.showCanvas) {
            vm.refreshLoad()
            kotlinx.coroutines.delay(2_000)
        }
    }

    // ⭐ Send a picture into a flow — from the canvas viewer or Results, so drawn
    // here, above both. ⚠ Before the unsaved-flow confirm in the view model's
    // order of events: choosing a flow here may raise that one next.
    // ⭐⭐ First launch, at most two short steps: the view, then on a fresh install the model to start with.
    if (vm.askView) {
        com.abrah.nightmare.ui.StartViewDialog({ vm.chooseDefaultView(MainView.NODES) }, { vm.chooseDefaultView(MainView.GRAPH) })
    } else vm.startOffer?.let {
        com.abrah.nightmare.ui.StartModelDialog(it, DeviceProbe.caps(), vm::chooseStartModel, vm::dismissStartOffer)
    }

    // ⭐ Notifications asked once, after the view choice: a download's progress and its keep-alive live there.
    // ⚠ Nor over the download popup the picked model opens, while that still asks ([HarnessViewModel.mayAskNotify]).
    com.abrah.nightmare.ui.AskNotifyOnceAtLaunch(ready = vm.mayAskNotify)

    // ⭐ GitHub #101: a finished sweep offers to go through its pictures, keep or delete each; Results' Review does
    // the same for a selection. Over every screen, as a sweep ends wherever the person is.
    vm.reviewOffer?.let { ids ->
        com.abrah.nightmare.ui.StudioDialog(
            onDismissRequest = vm::dismissReviewOffer,
            title = { Text(stringResource(R.string.review_offer_title, ids.size)) },
            text = { Text(stringResource(R.string.review_offer_body)) },
            confirmButton = {
                com.abrah.nightmare.ui.StudioButton(onClick = { vm.startReview(ids) }) { Text(stringResource(R.string.review_offer_yes)) }
            },
            dismissButton = {
                com.abrah.nightmare.ui.StudioOutlinedButton(onClick = vm::dismissReviewOffer) { Text(stringResource(R.string.review_offer_later)) }
            },
        )
    }
    vm.reviewing?.let { ids ->
        com.abrah.nightmare.ui.ReviewSheet(
            ids = ids,
            imageFor = vm::resultImage,
            onDelete = vm::deleteReviewed,
            onClose = vm::closeReview,
        )
    }

    vm.pendingSend?.let { s ->
        com.abrah.nightmare.ui.SendToDialog(
            choices = s,
            onChat = vm::sendToChat,
            onCurrent = vm::sendToCurrent,
            onRecipe = vm::sendToRecipe,
            onSaved = vm::sendToSaved,
            onDismiss = vm::cancelSend,
        )
    }
    // ⭐⭐ A model's licence, asked before its download starts ([HarnessViewModel.installModel]): MiniMax H3's
    // territories and terms, the full text one tap away. Over every screen, as the download can start from any.
    vm.pendingLicence?.let { spec ->
        val licence = spec.licence ?: return@let
        val uri = androidx.compose.ui.platform.LocalUriHandler.current
        com.abrah.nightmare.ui.StudioDialog(
            ownScroll = true,
            onDismissRequest = vm::declineLicence,
            title = { Text(stringResource(licence.titleRes)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(licence.termsRes))
                    com.abrah.nightmare.ui.StudioTextButton(onClick = { uri.openUri(licence.url) }) {
                        Text(stringResource(R.string.licence_read))
                    }
                }
            },
            confirmButton = {
                com.abrah.nightmare.ui.StudioButton(onClick = vm::acceptLicence) { Text(stringResource(R.string.licence_accept)) }
            },
            dismissButton = {
                com.abrah.nightmare.ui.StudioOutlinedButton(onClick = vm::declineLicence) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    // ⚠ Checked BEFORE the canvas: the models screen is reachable from both,
    // and a user who has no model at all needs it before either is any use.
    // ⭐⭐ ONE library screen, two tabs. Models and Flows were separate full
    // screens reached from separate buttons, so moving between them cost three
    // taps -- and they are the same question asked twice.
    // ⭐⭐⭐ **The canvas is ALWAYS drawn** — the library and Settings are
    // pull-down SHEETS over it since 2026-09-26 (the user's call: no ✕,
    // "pull down to close" like the node sheet — [com.abrah.nightmare.ui.PullDownSheet]).
    // ⚠ They used to REPLACE the canvas, so it was torn down and rebuilt on
    // every trip to Models; now it stays composed underneath.
        // ⭐⭐ The LoRA import, launched from a node's picker rather than from
        // the Settings tab — `canvas/LoraPicker.kt`'s Add button. ⚠ Same wide
        // filter and the same validator as the Settings one: `.safetensors` has
        // no registered MIME type, so the EXTENSION is what validates
        // ([HarnessViewModel.importLora]).
        val canvasLoraPicker = rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
        ) { uri -> if (uri != null) vm.importLora(uri) }
        // ⭐⭐ How the app died last time, if it did — null on an ordinary
        // launch, which is nearly every launch (`CrashReport`). Drawn on the
        // FIRST screen, because the person who needs it is the one who just
        // watched the app vanish.
        vm.crashReport?.let { r ->
            com.abrah.nightmare.ui.CrashNotice(r, onDismiss = vm::dismissCrashReport, resumable = vm.resumePending, words = { vm.crashWords(r) })
        }
        vm.missingModel?.let { m -> MissingModelDialog(m, vm) }
        // ⚠ With the dice as on the canvas: the window asks for their list where the phone has none (GitHub #255).
        androidx.compose.runtime.CompositionLocalProvider(com.abrah.nightmare.canvas.LocalPromptRolls provides vm.promptRolls) {
        vm.timeAsks?.let { t -> com.abrah.nightmare.canvas.TimeAsksAgain(vm.canvas.workflow.graph.byId[t.nodeId], vm.nodeTypes, vm::dismissTimeAsks) { vm.runTimeTicked(t.nodeId, it) } }
        vm.batchAsks?.let { b -> com.abrah.nightmare.canvas.TimeAsksAgain(vm.canvas.workflow.graph.byId[b.nodeId], vm.nodeTypes, vm::dismissTimeAsks, b.param) { vm.runTimeTicked(b.nodeId, it, b.param) } }
        }
        // ⭐ Saved #8051: the face editor a Results picture asked for, once its model landed ([HarnessViewModel.askFaceModel]).
        vm.faceEditReady?.let { r ->
            com.abrah.nightmare.ui.FaceEditFor(r, vm::resultImage, vm::faceEditResult, vm::toast) { vm.faceEditShown() }
        }
        vm.diagnosis?.let { d ->
            com.abrah.nightmare.ui.DiagnoseDialog(d.step, d.total, d.what, d.report, onCancel = vm::cancelDiagnose, onClose = vm::closeDiagnosis)
        }
        // ⭐ GitHub #33: a kept picture's parts matched to the open flow's nodes.
        vm.pendingTransfer?.let { items ->
            com.abrah.nightmare.ui.TransferDialog(
                items = items,
                targetsFor = vm::transferTargets,
                onApply = vm::applyTransfer,
                onDismiss = vm::cancelTransfer,
            )
        }
        // ⭐⭐ Which upscaler, asked on the canvas — the SAME chooser Results
        // opens ([com.abrah.nightmare.ui.UpscalePicker]), so a person meets one
        // dialog wherever they start an upscale from.
        vm.upscaleNodePick?.let { node ->
            com.abrah.nightmare.ui.UpscalePicker(
                upscalers = vm.upscaleButtonRows,
                onPick = { id, scale, creativity -> vm.upscaleFromNode(node, id, scale, creativity) },
                // ⭐ So the scales past the cap are dimmed, as Results' are.
                width = vm.upscaleNodeSize?.first,
                height = vm.upscaleNodeSize?.second,
                // ⚠ No `askToNotify` here: that helper is scoped to the library
                // branch, and this dialog is on the canvas. An upscale started
                // here shows its progress on the canvas, not in a notification.
                onInstall = vm::installUpscaler,
                onChooseUpscaler = vm::chooseUpscaler,
                onDismiss = vm::cancelUpscaleNode,
            )
        }
        // ⭐⭐ Get LoRAs — opened from a node's LoRA list, on that node's family
        // (`docs/LORA-BROWSER.md`). The SAME pull-down sheet as Models and
        // Settings; it opens over the picker, which re-reads `_loras` on
        // [HarnessViewModel.loraEpoch] when it comes back.
        vm.loraBrowser?.let { target ->
            com.abrah.nightmare.ui.PullDownSheet(onDismiss = vm::closeLoraBrowser) {
                LoraBrowserContent(
                    initialTarget = target,
                    // ⚠ Audit A05-1: by the address each file came from where that is known, not by name alone.
                    installed = run {
                        val rows = vm.loraRows
                        val loraCtx = androidx.compose.ui.platform.LocalContext.current
                        androidx.compose.runtime.remember(rows) { LoraInstall.hereKeys(rows.associate { it.name to it.bytes }, LoraInstall.sources(loraCtx)) }
                    },
                    fetch = vm.loraFetch,
                    fetchError = vm.loraFetchError,
                    // ⚠ One download at a time, whatever is downloading (§8.1).
                    busy = vm.working,
                    downloading = vm.installingNow,
                    civitaiKey = vm.civitaiKey,
                    mature = vm.matureContent,
                    onSaveKey = vm::chooseCivitaiKey,
                    onDownload = vm::downloadLora,
                    onCancel = vm::cancelModelInstall,
                    // ⭐ TG-049: from the Models import, CivitAI's checkpoints, downloaded and imported.
                    kind = vm.loraBrowserKind,
                    onDownloadCheckpoint = vm::downloadCheckpoint,
                    kept = vm.checkpointsKept,
                    onDeleteKept = vm::deleteKeptCheckpoint,
                    onOpenKeySettings = { vm.openSettingsAt(com.abrah.nightmare.ui.SettingsFocus.CIVITAI_KEY) },
                )
            }
        }
        // ⭐⭐ Every picture the graph can make without the NPU, kept current
        // as the user works -- the chosen photo on `load_image`, the framed one
        // on `crop`. ⚠ The trigger lives in `HarnessViewModel.updateCanvas`
        // rather than in a `LaunchedEffect` here, because a canvas edit can
        // arrive from the headless ops too, and a preview that was only correct
        // when a screen happened to be composed would be a second answer to
        // "what does this node hold".
        // ⚠ `busy` too: a run that ends while the question is up leaves nothing to stop.
        if (vm.confirmCancel && vm.busy) {
            com.abrah.nightmare.canvas.StopRunDialog(
                elapsedMs = vm.runElapsedMs(), carriesOn = vm.nextRunCarriesOn, onStop = vm::cancelRun, onKeep = vm::dismissCancel,
            )
        }
        val swaps = androidx.compose.ui.platform.LocalContext.current.let { c ->
            androidx.compose.runtime.remember(c) { com.abrah.nightmare.vlm.VisionDescriber.offered && com.abrah.nightmare.vlm.SwapNames.here(c) }
        }
        // ⭐⭐ The flow this view is about: the Chat has its own. ⚠ Taken here with the state, so a gesture that ends after the view has changed is
        // written to the flow it was made on.
        val d = if (vm.canvasView == MainView.AGENT) vm.chatDesk else vm.openDesk
        androidx.compose.runtime.CompositionLocalProvider(
            com.abrah.nightmare.ui.LocalCovered provides vm.canvasCovered,
            com.abrah.nightmare.canvas.LocalSwapPrompt provides if (swaps) vm::swapPrompt else null,
            com.abrah.nightmare.canvas.LocalPromptRolls provides vm.promptRolls,
            com.abrah.nightmare.canvas.LocalSpeedSwitch provides com.abrah.nightmare.canvas.SpeedSwitch(vm.modelRows, vm.working, vm::toggleMossSpeed),
            com.abrah.nightmare.canvas.LocalSpectrum provides com.abrah.nightmare.canvas.SpectrumSwitch(vm.lowRam.ditSpectrum) { vm.chooseLowRam(Prefs.KEY_DIT_SPECTRUM, it) },
            com.abrah.nightmare.canvas.LocalSeedBlinks provides vm.seedBlinking,
        ) { CanvasScreen(
            state = d.canvas,
            types = vm.nodeTypes,
            // ⭐⭐ The SAME import the Settings tab runs, reachable from the
            // node that wants it — `canvas/LoraPicker.kt`. ⚠ A second launcher
            // rather than a shared one because `rememberLauncherForActivityResult`
            // is composition-scoped and these two screens are never composed
            // together; both call the one `HarnessViewModel.importLora`.
            onImportLora = { canvasLoraPicker.launch(arrayOf("application/octet-stream", "*/*")) },
            onBrowseLoras = vm::openLoraBrowser,
            // ⭐ The SAME delete Settings → Add-ons runs, from the node's ⋮.
            onDeleteLora = vm::deleteLora,
            loraEpoch = vm.loraEpoch,
            // ⭐⭐ Enlarge what an output made — it opens the SAME upscaler
            // chooser Results uses, then edits the flow and Runs.
            onUpscaleNode = { n -> vm.on(d) { vm.offerUpscaleNode(n) } },
            postLooks = d.looks,
            upscaleButtons = com.abrah.nightmare.ui.UpscaleButtons(vm.upscaleButtonRows, vm::chooseUpscaler),
            detailsOfNode = { n -> vm.on(d) { vm.detailsOfNode(n) } },
            onDropEnlargement = { n -> vm.on(d) { vm.dropEnlargement(n) } },
            onDropReceived = { n -> vm.on(d) { vm.dropReceived(n) } },
            // ⭐⭐ The segmenter, offered where the checkbox that needs it is.
            // ⚠ Re-read on `vm.working`, which is what changes while an install
            // runs — without a dependency the row would still say "not
            // installed" after the download finished.
            onInstallSegmenter = vm::installSegmenter,
            onDeleteSegmenter = vm::deleteSegmenter,
            onCancelSegmenter = vm::cancelModelInstall,
            // ⭐⭐⭐ **Read off `segmenterRow`, which is STATE.**
            //
            // ⚠⚠⚠ It was `remember(vm.working) { Segmenter.isInstalled(…) }`,
            // and neither `installSegmenter` nor `deleteSegmenter` touches
            // `working` — so the key never changed, the snapshot never
            // recomputed, and the row went on saying "not downloaded" after a
            // download and "Delete" after a delete. Reported from the phone
            // 2026-09-22 as *"not even the delete btn works"*: it worked, and
            // nothing on screen said so. ⇒ `segmenterRow` is a
            // `mutableStateOf` that `refreshSegmenter()` rewrites, and both
            // paths call it.
            segmenterRow = vm.segmenterRow,
            segmenterInstalled = vm.segmenterRow?.installed == true,
            // ⭐⭐ The parser, on exactly the same terms — STATE, not a
            // `remember` snapshot. The note above is why.
            onInstallParser = vm::installParser,
            onDeleteParser = vm::deleteParser,
            onCancelParser = vm::cancelModelInstall,
            parserRow = vm.parserRow,
            poseRow = vm.poseRow,
            onInstallPose = vm::installPose,
            onDeletePose = vm::deletePose,
            wholeBody = com.abrah.nightmare.canvas.ToolHandle(vm.wholeBodyRow, vm::installWholeBody, vm::deleteWholeBody),
            depthRow = vm.depthRow,
            onInstallDepth = vm::installDepth,
            onDeleteDepth = vm::deleteDepth,
            cnRows = vm.cnRows,
            onInstallControlNet = vm::installControlNet,
            onDeleteControlNet = vm::deleteControlNet,
            parserInstalled = vm.parserRow?.installed == true,
            // ⭐ Video hidden from Add node where the chip refused it (VideoGate).
            paletteTypes = if (com.abrah.nightmare.npu.VideoGate.hidden) {
                vm.nodeTypes.filterKeys { it != com.abrah.nightmare.npu.VideoGate.VIDEO_TYPE }
            } else vm.nodeTypes,
            status = d.status,
            busy = vm.busy,
            chatsRun = vm.agentRunning,
            image = vm.image,
            onGesture = { s -> vm.on(d) { vm.updateCanvas(s) } },
            onGestureStep = { change -> vm.on(d) { vm.gesture(change) } },
            onRun = vm::runPressed,
            onBatch = vm::openBatch,
            batchProgress = vm.batchProgress,
            timedNow = vm.timedNow,
            onCancelBatch = vm::cancelBatchRun,
            armedSweeps = vm.armedSweeps,
            onReleaseSweep = vm::releaseSweep,
            onBack = { vm.setCanvasVisible(false) },
            runError = d.runError,
            onDismissRunError = { vm.on(d) { vm.dismissRunError() } },
            runLog = d.runLog,
            runStatus = d.statusLine.now,
            elsewhere = vm.elsewhere(d),
            onCloseRunLog = { vm.on(d) { vm.closeRunStatus() } },
            barShows = androidx.compose.ui.platform.LocalContext.current.resources.let { words ->
                com.abrah.nightmare.canvas.BarShows(
                    ram = vm.lowRam.barRam, battery = vm.lowRam.barBattery, chips = vm.lowRam.chipTemps, chipsOffered = { ChipTemps.available },
                    onSet = vm::chooseLowRam, load = { vm.load?.let { shellLoadOf(it, vm.on(d) { vm.modelLabel }, words) } },
                )
            },
            failedLog = { vm.lastFailedLog(d) },
            modelLabel = vm.on(d) { vm.modelLabel },
            build = com.abrah.nightmare.ui.AppBuild.of(BuildConfig.VERSION_NAME, DeviceProbe.caps()),
            backendUp = vm.backend == BackendState.UP,
            // ⚠ A flow opened from Results has a name now, so the run bar
            // stops reading "unsaved flow" for a graph that plainly came from
            // somewhere. Saved name first, then the result's, then neither.
            flowName = vm.activeFlow.name ?: vm.openedResultName ?: stringResource(R.string.canvas_unsaved_flow),
            flowDirty = vm.activeFlow.dirty,
            runCards = vm.on(d) { vm.runOnSpec }.let { spec ->
                com.abrah.nightmare.canvas.RunCards(
                    spec, route = spec?.let { com.abrah.nightmare.ui.routeOf(it, vm.deviceCaps) }.orEmpty(),
                    onRunOn = vm::setRunOn, onDecoder = vm::setDecoder,
                    canChoose = !vm.working,
                    modes = com.abrah.nightmare.ui.stepModes(vm.on(d) { vm.runModes }), modesOf = spec?.let { com.abrah.nightmare.MossModes.nameOf(it) }.orEmpty(),
                    onMode = { vm.on(d) { vm.setRunMode(it.id) } },
                    onDownloadMode = { m -> com.abrah.nightmare.ModelCatalog.byId(m.id)?.let(vm::installModel) },
                )
            },
            onMenu = { drawerOpen = true },
            saveRequest = saveRequest,
            onModels = { vm.setModelsVisible(true) },
            onWorkflows = { vm.setWorkflowsVisible(true) },
            onResults = { vm.setResultsVisible(true) },
            // ⚠ The FLOW view, also while a library sheet is up: the canvas stays itself behind it.
            mainView = vm.canvasView,
            onView = vm::openDestination,
            nodesVertical = vm.nodesVertical,
            zoom = vm.defaultZoom,
            onZoom = vm::chooseDefaultZoom,
            zoomOpen = vm.zoomOpen,
            onZoomDone = vm::closeZoom,
            onTextSize = vm::chooseCanvasText,
            textSizeOpen = vm.textSizeOpen,
            hideChat = vm.hideChat,
            // ⭐⭐ The Agent view — a full page below the top bar (the user's call, 2026-10-08: the
            // panel fought the keyboard and covered Run).
            chatPictures = vm.chatPictures,
            agentContent = { m, frames ->
                val a = vm.agent
                // ⭐ On its own card, like the Default view's pages (`PanelCard`, the user's containers).
                com.abrah.nightmare.ui.PanelCard(m.padding(horizontal = com.abrah.nightmare.ui.SCREEN_GUTTER).padding(top = 8.dp)) {
                    com.abrah.nightmare.ui.AgentScreen(
                        com.abrah.nightmare.ui.AgentUi(
                            items = a.items, busy = a.busy, config = a.config, mode = a.mode,
                            models = a.models, modelsLoading = a.modelsLoading, modelsError = a.modelsError,
                            runLog = vm.chatDesk.runLog, profiles = a.profiles, attached = a.attached, draft = a.draft, atWork = a.atWork,
                            // ⚠ Only while the agent is working: a download from the browser is not the chat's.
                            download = vm.loraDownload.takeIf { a.busy },
                            phoneModel = com.abrah.nightmare.vlm.PhoneChat.offered,
                        ),
                        com.abrah.nightmare.ui.AgentActions(
                            onSend = vm::sendChat, onDraft = { a.draft = it }, onStop = a::stop, onNewChat = a::newChat,
                            onMode = { a.mode = it }, onAnswer = a::answer,
                            onSaveConfig = vm::saveChatSetup, onLoadModels = a::loadModels,
                            onUseProfile = a::useProfile, onDeleteProfile = a::deleteProfile, onRemoveSearchKey = a::removeSearchKey,
                            onAttach = a::attach, onDetach = a::detach,
                            onCancelDownload = vm::cancelModelInstall,
                        ),
                        // ⚠ No `imePadding` here: the page's own insets take the keyboard (`belowChrome`).
                        Modifier.padding(com.abrah.nightmare.ui.PANEL_PAD), frames,
                    )
                }
            },
            imageFor = vm::imageFor,
            // ⚠⚠ Not `onGesture` for these: a whole state captured at composition
            // time and written back late REVERTS the graph. See
            // `HarnessViewModel.editCanvas` -- it cost the chosen photo and the
            // dragged crop rect, both on sheet dismissal.
            onEdit = { change -> vm.on(d) { vm.editCanvas(change) } },
            onPickedEdit = { change -> vm.on(d) { vm.editAfterRestore(change) } },
            onEditMask = vm::editMask,
            onTapMask = vm::tapMask,
            onPickMask = vm::pickMask,
            onAutoSubject = vm::autoSubject,
            onTranslate = vm::translatePrompt,
            onEnhance = if (com.abrah.nightmare.vlm.VisionDescriber.offered) vm::enhancePrompt else null,
            onGetPromptModel = vm::offerPromptModel,
            onDescribe = vm::describePicture,
            onCancelRun = vm::requestCancelRun,
            onSetResolution = vm::setNodeResolution,
            onSetAspect = vm::selectAspect,
            validateWorkflowName = vm::workflowNameError,
            onClearImage = { n -> vm.on(d) { vm.clearImage(n) } },
            onSaveDrawing = vm::saveDrawing,
            onBlankPicture = { vm.blankPicture(it) },
            onSetVideoModel = vm::setVideoModel,
            swapFlows = androidx.compose.runtime.remember(vm.canvas.workflow.graph, vm.openedRecipeId) { vm.swapFlows() },
            onSwapFlow = vm::swapFlow,
            onInspectNode = vm::inspectNode,
            onSaveImage = { id -> vm.on(d) { vm.saveImage(id) } },
            onShareImage = { id -> vm.on(d) { vm.shareNodeImage(id) } },
            onSendImage = vm::offerSendImage,
            onKeepImage = { id -> vm.on(d) { vm.toggleKeepResult(id) } },
            // ⭐ Same action, one flag different — [PictureActions] has the table.
            onStarImage = { id -> vm.on(d) { vm.toggleKeepResult(id, favourite = true) } },
            isFavourite = { id -> vm.on(d) { vm.isFavourite(id) } },
            // ⚠⚠ Toasted as well as logged: a dimmed button whose reason
            // reached only the run log did nothing visible when tapped
            // (2026-09-27) — Results already toasts its own refusals.
            onDisabledAction = { why -> vm.say(why); vm.toast(why) },
            isKept = { id -> vm.on(d) { vm.isKept(id) } },
            onClearOutput = { n -> vm.on(d) { vm.clearOutput(n) } },
            onSave = { name -> vm.saveWorkflowAs(name) },
            onSaveDismiss = vm::cancelOpenAfterSave,
            savedAs = vm.currentWorkflowName,
            suggestedName = vm.suggestedFlowName(),
            // ⚠⚠⚠ **INSTALLED only** — downloaded or imported, nothing else.
            //
            // ⚠⚠ This is a REVERSAL, and both halves were the user's call on the
            // same day. It first listed every catalogue entry with the absent
            // ones labelled `· not installed`, so that someone looking for SDXL
            // could tell a missing FEATURE from a missing MODEL. With fifteen
            // checkpoints and two installed, that made a picker where thirteen
            // of fifteen entries were refusals — asked for as *"only show
            // downloaded/imported models thank you very much"*, 2026-09-15.
            //
            // ⚠ What that reasoning was protecting is now carried by the Models
            // tab, which lists the whole catalogue and is one tap away; a node's
            // picker is for choosing between what the phone can actually run.
            installedModels = vm.modelRows
                .filter { it.installed }
                .let { here ->
                    com.abrah.nightmare.MossModes.oneCard(here).map { r ->
                        com.abrah.nightmare.canvas.CheckpointChoice(
                            r.spec.id, r.name ?: r.spec.label, r.spec.family,
                            modes = com.abrah.nightmare.MossModes.all(r.spec).map { it.id }.filter { id -> id != r.spec.id && here.any { it.spec.id == id } }.toSet(),
                        )
                    }
                },
            onSetModel = vm::setNodeModel,
            defaultsSaver = vm::defaultsSaver,
            plannedLoads = vm.on(d) { vm.plannedLoads },
            pendingSwap = vm.pendingSwap,
            onConfirmSwap = vm::confirmSwap,
            onCancelSwap = vm::cancelSwap,
        ) }
        // ⚠ A dialog, so it draws OVER the canvas rather than replacing it: the
        // question it answers ("why did that fail on my phone") is asked while
        // looking at the thing that failed.
        if (vm.showDeviceInfo) {
            DeviceSheet(
                vm.deviceCaps, onDismiss = { vm.setDeviceInfoVisible(false) }, chipCheck = vm.chipCheck, onCancel = vm::cancelModelInstall,
                onShare = vm::shareDevice,
            )
        }
        // ⭐ The sweep builder. ⚠ A dialog over the canvas for the same reason
        // the device sheet is one: it is answering a question about the graph
        // you are looking at.
        if (vm.batch != null) {
            com.abrah.nightmare.canvas.BatchSheet(
                graph = vm.canvas.workflow.graph,
                types = vm.nodeTypes,
                onDismiss = vm::closeBatch,
                onRun = { spec -> vm.closeBatch(); vm.runBatch(spec) },
            )
        }

    // ⭐⭐⭐ The sidebar. ⚠ Drawn by whatever is on top: the canvas, or — through the sheet's
    // `overlay` — the open sheet, which is its own window and covers anything the activity draws.
    // One lambda, so the places cannot differ. ⚠⚠ Every destination CLOSES the other sheet first:
    // Settings asked for from inside Models used to open behind it and look dead (the user,
    // 2026-10-10: "settings cant be opened from models/flows/results").
    val sidebar: @Composable () -> Unit = {
        com.abrah.nightmare.ui.ShellDrawer(
            open = drawerOpen,
            onClose = { drawerOpen = false },
            version = BuildConfig.VERSION_NAME,
            onModels = { vm.setCanvasVisible(true); openLater { vm.setModelsVisible(true) } },
            onFlows = { vm.setCanvasVisible(true); openLater { vm.setWorkflowsVisible(true) } },
            onResults = { vm.setCanvasVisible(true); openLater { vm.setResultsVisible(true) } },
            flowName = vm.activeFlow.name ?: vm.openedResultName ?: stringResource(R.string.drawer_unsaved_flow),
            flowDirty = vm.activeFlow.dirty,
            onSaveFlow = { vm.closeLibrary(); vm.setCanvasVisible(true); saveRequest++ },
            onSendToChat = { vm.closeLibrary(); vm.setCanvasVisible(true); vm.sendFlowToChat() }.takeIf { !vm.hideChat },
            load = vm.load?.let { shellLoadOf(it, vm.modelLabel, androidx.compose.ui.platform.LocalContext.current.resources) },
            onSettings = { vm.closeLibrary(); openLater { vm.setCanvasVisible(false) } },
            onAbout = { vm.setDeviceInfoVisible(true) },
        )
    }
    // ⭐⭐ Models / Flows / Results are SHEETS over the canvas again, like Settings (the user's call
    // 2026-10-10, reversing Violet Studio's destinations-under-the-shell of 2026-10-08).
    // ⚠ The sheet handles Back itself (its Dialog's dismiss), so the gesture never leaves the app.
    // ⭐ A failed download or import has its own box on Models ([HarnessViewModel.modelError]): not said twice there.
    val here = com.abrah.nightmare.ui.LocalFailure.current
    val saidThere = vm.libraryTab == com.abrah.nightmare.ui.LibraryTab.MODELS && vm.modelError != null && here?.now?.of == com.abrah.nightmare.ui.Failure.MODELS
    if (vm.libraryOpen) androidx.compose.runtime.CompositionLocalProvider(com.abrah.nightmare.ui.LocalFailure provides here.takeUnless { saidThere }) {
        com.abrah.nightmare.ui.PullDownSheet(onDismiss = vm::closeLibrary, onMenu = { drawerOpen = true }, overlay = sidebar, listToBar = true) {
            // ⭐⭐ Asked AT the first Download, not at launch: that is the
            // moment the answer means something. Android 13+ drops every
            // notification silently without it, and the shade is where a
            // 4 GB download is watched once the screen is off.
            val askToNotify = com.abrah.nightmare.ui.rememberNotifyAsk()
            // ⭐ The flow importer, for the Flows "+" in the sheet's header (the user, 2026-10-23: the + like Models,
            // not a card at the end of the list). ⚠ Its own launcher: a flow and a model accept different files.
            val flowPicker = rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
            ) { uri -> if (uri != null) vm.importWorkflow(uri) }
            val resultPicker = rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()
            ) { uris -> vm.importResultPictures(uris) }
            LibraryScreen(
                tab = vm.libraryTab,
                onTab = vm::switchLibraryTab,
                showTabs = false,
                onMenu = { drawerOpen = true },
                modelsAction = {
                    com.abrah.nightmare.ui.ImportButton(enabled = !vm.working) { vm.importOpen = true }
                },
                // ⚠ `application/octet-stream` alongside the real type: plenty of providers hand a file over as
                // octet-stream, and filtering on the exact type greys out the file the user came to pick.
                flowsAction = {
                    com.abrah.nightmare.ui.ImportButton(enabled = !vm.working, hint = R.string.flows_import) {
                        // ⭐ image/png too: a picture Nightmare saved carries its flow (GitHub #106).
                        flowPicker.launch(arrayOf("application/json", "application/octet-stream", "image/png"))
                    }
                },
                resultsAction = {
                    com.abrah.nightmare.ui.ImportButton(enabled = !vm.working, hint = R.string.results_import) { resultPicker.launch(arrayOf("image/png")) }
                },
                models = {
                    // ⭐⭐ The ONE import picker (the Models "+", 2026-10-14): the file says what it is
                    // ([HarnessViewModel.importAny]). ⚠⚠ The NAME is captured before the picker
                    // opens and held here, because `rememberLauncherForActivityResult` hands back
                    // only a `Uri`. ⚠ `OpenDocument` rather than `GetContent`: a durable,
                    // re-readable Uri for a copy that takes minutes. ⚠ `*/*`: `.safetensors`,
                    // `.gguf` and `.bin` have no registered MIME type, and a zip often arrives as
                    // `application/octet-stream`.
                    // ⚠ Saveable: the picker round trip can recreate the activity.
                    var importName by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
                    val importPicker = rememberLauncherForActivityResult(
                        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                    ) { uri ->
                        // ⚠ Null is a CANCEL, not a failure. Saying nothing is right.
                        if (uri != null) vm.importAny(uri, importName)
                    }
                    // ⚠ `.safetensors` has no registered MIME type, so providers
                    // hand it back as `application/octet-stream` at best — same
                    // reasoning as the zip picker above.
                    val embeddingPicker = rememberLauncherForActivityResult(
                        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                    ) { uri -> if (uri != null) vm.importEmbedding(uri) }
                    // ⚠ Same reasoning: `.bin` has no registered MIME type either.
                    ModelsScreen(
                        onRename = vm::renameModel,
                        onRunOn = vm::setRunOn,
                        onDecoder = vm::setDecoder,
                        onRunOnMusic = vm::setMusicRunOn,
                        onTestNpu = { vm.diagnoseBlank(it.id) },
                        onToggleSpeed = vm::toggleMossSpeed,
                        rows = remember(vm.modelRows) { com.abrah.nightmare.MossModes.oneCard(vm.modelRows) },
                        // ⚠ Read again with the rows: the first backend start measures the chip, a Run on pick moves a route.
                        recommended = remember(vm.modelRows) { Recommended.picks() },
                        // ⚠ The OR: this screen's buttons mean "the app is doing
                        // something long", which is what [working] is for.
                        busy = vm.working,
                        error = vm.modelError,
                        onDismissError = vm::dismissModelError,
                        onInstall = { askToNotify(); vm.installModel(it) },
                        onCancel = vm::cancelModelInstall,
                        onDelete = vm::deleteModel,
                        onSelect = vm::askUse,
                        pendingUse = vm.pendingUse,
                        recipes = com.abrah.nightmare.canvas.RECIPES,
                        onConfirmUse = vm::confirmUse,
                        onCancelUse = vm::cancelUse,
                        // ⭐ Use on the other two KINDS of model. Neither selects
                        // anything globally; both open a flow that uses them.
                        onUseUpscaler = { vm.askUseUpscaler(it) },
                        onUseVideo = vm::askUseVideo,
                        importing = vm.importing,
                        importProgress = vm.importProgress,
                        chipCheck = vm.chipCheck,
                        importOpen = vm.importOpen,
                        onCloseImport = { vm.importOpen = false },
                        onFindCheckpoint = vm::openCheckpointBrowser,
                        onImportFile = { name ->
                            importName = name
                            vm.importOpen = false
                            importPicker.launch(arrayOf("*/*"))
                        },
                        familyAsk = vm.familyAsk != null,
                        onAnswerFamily = vm::importAsFamily,
                        upscalers = vm.upscalerRows,
                        onInstallUpscaler = { askToNotify(); vm.installUpscaler(it) },
                        onDeleteUpscaler = vm::deleteUpscaler,
                        segmenter = vm.segmenterRow,
                        onInstallSegmenter = { askToNotify(); vm.installSegmenter() },
                        onDeleteSegmenter = vm::deleteSegmenter,
                        parser = vm.parserRow,
                        onInstallParser = { askToNotify(); vm.installParser() },
                        onDeleteParser = vm::deleteParser,
                        pose = vm.poseRow,
                        onInstallPose = { askToNotify(); vm.installPose() },
                        onDeletePose = vm::deletePose,
                        interp = vm.interpRow,
                        onInstallInterp = { askToNotify(); vm.installInterp() },
                        onDeleteInterp = vm::deleteInterp,
                        wholeBody = vm.wholeBodyRow,
                        onInstallWholeBody = { askToNotify(); vm.installWholeBody() },
                        onDeleteWholeBody = vm::deleteWholeBody,
                        cutout = vm.cutoutRow,
                        onInstallCutout = { askToNotify(); vm.installCutout() },
                        onDeleteCutout = vm::deleteCutout,
                        objects = vm.trellisRow?.let {
                            com.abrah.nightmare.ui.ObjectModel(it, { askToNotify(); vm.installTrellis() }, vm::deleteTrellis, vm::askUseTrellis)
                        },
                        snapRef = vm.snapRefRow,
                        onInstallSnapRef = { askToNotify(); vm.installSnapRef() },
                        onDeleteSnapRef = vm::deleteSnapRef,
                        mossSnapRef = vm.mossSnapRefRow,
                        onInstallMossSnapRef = { askToNotify(); vm.installMossSnapRef() },
                        onDeleteMossSnapRef = vm::deleteMossSnapRef,
                        music = vm.musicRow,
                        onInstallMusic = { askToNotify(); vm.installMusic() },
                        onDeleteMusic = vm::deleteMusic,
                        musicXl = vm.musicXlRow,
                        onInstallMusicXl = { askToNotify(); vm.installMusicXl() },
                        onDeleteMusicXl = vm::deleteMusicXl,
                        musicYue = vm.musicYueRow,
                        onInstallMusicYue = { askToNotify(); vm.installMusicYue() },
                        onDeleteMusicYue = vm::deleteMusicYue,
                        musicFlash = vm.musicFlashRow,
                        onInstallMusicFlash = { askToNotify(); vm.installMusicFlash() },
                        onDeleteMusicFlash = vm::deleteMusicFlash,
                        musicCover = vm.musicCoverRow,
                        onInstallMusicCover = vm::installMusicCover,
                        onDeleteMusicCover = vm::deleteMusicCover,
                        musicImports = vm.musicImportRows,
                        onDeleteMusicImport = vm::deleteMusicImport,
                        onUseMusic = vm::askUseMusic,
                        mrjRows = vm.mrjRows,
                        mrjStatus = vm.mrjStatus,
                        mrjStale = vm.mrjStale,
                        onLoadMrj = vm::loadMrj,
                        onLeaveMrj = vm::leftMrjTab,
                        onInstallMrj = { askToNotify(); vm.installMrj(it) },
                        onDeleteMrj = vm::deleteMrj,
                        onUseMrj = vm::useMrj,
                        detailer = vm.detailerRow,
                        onInstallDetailer = { askToNotify(); vm.installDetailer() },
                        onDeleteDetailer = vm::deleteDetailer,
                        filter = vm.filterRow,
                        onInstallFilter = { askToNotify(); vm.installFilter() },
                        onDeleteFilter = vm::deleteFilter,
                        livePortrait = vm.livePortraitRow,
                        onInstallLivePortrait = { askToNotify(); vm.installLivePortrait() },
                        onUseLivePortrait = vm::askUseLivePortrait,
                        onDeleteLivePortrait = vm::deleteLivePortrait,
                        depth = vm.depthRow,
                        onInstallDepth = { askToNotify(); vm.installDepth() },
                        onDeleteDepth = vm::deleteDepth,
                        describe = vm.describeRows,
                        onInstallDescribe = { askToNotify(); vm.installDescribe(it) },
                        onDeleteDescribe = vm::deleteDescribe,
                        controlnets = vm.cnRows,
                        onInstallControlNet = { askToNotify(); vm.installControlNet(it) },
                        onDeleteControlNet = vm::deleteControlNet,
                        promptLists = com.abrah.nightmare.ui.PromptListsSlot(
                            vm.promptLists.rows, vm::installPromptList, vm.promptLists::cancel, vm.promptLists::delete, { vm.promptLists.look() },
                        ),
                        video = vm.videoRow?.shown(com.abrah.nightmare.npu.VideoGate.hidden),
                        wans = vm.wanRows,
                        onUseWan = vm::askUseWan,
                        onInstallVideo = { askToNotify(); vm.installVideoModels() },
                        onDeleteVideo = vm::deleteVideoModels,
                        onProbeVideo = vm::probeVideoSupport,
                    )
                },
                results = {
                    com.abrah.nightmare.ui.ResultsScreen(
                        // ⭐⭐ What the filter beside Favourites reads.
                        tagsOf = vm::resultTags,
                        readTags = vm::readResultTags,
                        read = vm.resultsRead,
                        readFailed = vm.resultsFailed,
                        autosave = MediaOutputNode.autosaves(vm.canvas.workflow.graph),
                        groups = vm.keptGroups,
                        results = vm.kept,
                        favouritesOnly = vm.favouritesOnly,
                        onFavouritesOnly = vm::showFavouritesOnly,
                        filterState = vm.resultFilter,
                        onToggleFavourite = vm::toggleResultFavourite,
                        thumbnailFor = vm::thumbnailFor,
                        onOpenFlow = { vm.openResultFlow(it.id) },
                        canOpenFlow = !vm.renderingNow,
                        transferFor = vm::infoTransferFor,
                        diagnoseFor = vm::diagnoseFor,
                        logFor = vm::runLogOf,
                        onView = { r, shown -> vm.viewResult(r, shown) },
                        onDelete = { vm.deleteResult(it.id) },
                        onDiskBytes = vm.keptBytes,
                        selected = vm.selectedResults,
                        onToggleSelect = { vm.toggleResultSelected(it.id) },
                        onSelectAll = vm::toggleSelectAllResults,
                        onRetainSelection = vm::retainResultSelection,
                        onClearSelection = vm::clearResultSelection,
                        onDeleteSelected = vm::deleteSelectedResults,
                        onDeleteGroup = vm::deleteResultGroup,
                        onSaveSelected = vm::saveSelectedResults,
                        onSave = { vm.saveResultsToGallery(listOf(it.id)) },
                        onSaveMp3 = { vm.saveSongAsMp3(it.id) },
                        onSaveGroup = { g -> vm.saveResultsToGallery(g.items.map { it.id }) },
                        onShareFlow = { vm.shareResultFlow(it.id) },
                        imageFor = vm::resultImage,
                        unreadable = vm::resultUnreadable,
                        detailsFor = vm::detailsOf,
                        onUpscale = { r, u, s, c -> vm.upscaleResult(r.id, u, s, c) },
                        onUltraFix = vm::ultrafixResult,
                        onEditFace = vm::faceEditResult,
                        onEditFaceAsk = vm::askFaceModel,
                        upscalers = vm.upscaleButtonRows,
                        onInstallUpscaler = { askToNotify(); vm.installUpscaler(it) },
                        upscaling = vm.upscalingResult,
                        upscalerBusy = vm.upscalerBusy,
                        onUpscaleSelected = { picked, u, s, c -> vm.upscaleSelectedResults(picked, u, s, c) },
                        upscaleBatch = vm.upscaleBatchProgress,
                        onCancelUpscale = vm::cancelRun,
                        onChooseUpscaler = vm::chooseUpscaler,
                        onShareResults = { ids, asFlow -> vm.shareResults(ids, asFlow) },
                        onToast = vm::toast,
                        onStarSelected = vm::starSelectedResults,
                        onSendTo = { vm.offerSendResult(it.id) },
                        onReviewSelected = vm::startReview,
                    )
                },
                flows = {
                    WorkflowsScreen(
                        recipes = com.abrah.nightmare.canvas.RECIPES.filter {
                            !com.abrah.nightmare.npu.VideoGate.hidden ||
                                it.id !in com.abrah.nightmare.npu.VideoGate.VIDEO_RECIPES
                        },
                        saved = vm.savedWorkflows,
                        error = vm.workflowError,
                        onDismissError = vm::dismissWorkflowError,
                        onOpenRecipe = vm::openRecipe,
                        onOpenSaved = vm::openSaved,
                        onDeleteSaved = vm::deleteSaved,
                        onRenameSaved = vm::renameWorkflow,
                        renameError = vm::renameError,
                        onShareSaved = vm::shareSavedWorkflow,
                    )
                },
            )
            // ⭐ A kept picture full screen, over the library. ⚠ Inside the
            // library branch, because that is where it is opened from and back
            // must return to the list rather than to the canvas.
            //
            // ⚠⚠⚠ **In its OWN WINDOW (a `Dialog`), not beside LibraryScreen.**
            // Since the library became a [PullDownSheet] (1.6.014–1.6.042) this
            // block is a `ModalBottomSheet`'s content, which is a COLUMN: the
            // viewer was laid out BELOW a LibraryScreen that already fills the
            // height, so tapping a picture composed a viewer nobody could see.
            // Reported 2026-09-27 as *"the fullscreen isnt working"*. The sheet
            // is itself a window, so nothing in the activity can draw over it;
            // a Dialog can. Back is the Dialog's `onDismissRequest`.
            vm.viewingResult?.let { _ ->
                if (vm.viewingSet.isNotEmpty()) androidx.compose.ui.window.Dialog(
                    onDismissRequest = { vm.closeResult() },
                    properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
                ) {
                    // ⚠ The viewer's own `navigationBarsPadding()` is 0 inside a dialog, so its buttons are kept clear of the bar here.
                    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).padding(com.abrah.nightmare.ui.fullScreenDialogPadding())) { com.abrah.nightmare.ui.ResultViewer(
                        onToggleFavourite = vm::toggleResultFavourite,
                        items = vm.viewingSet,
                        startIndex = vm.viewingIndex,
                        // ⚠ The FULL picture, not the list thumbnail: this is the
                        // surface where the detail is the point.
                        imageFor = { id -> vm.resultImage(id) },
                        wholeFor = vm::wholeResultImage,
                        // ⭐ Shown while the full decode is still in flight —
                        // both are async now, so this fills the gap rather than
                        // leaving a blank page for however long that takes.
                        thumbnailFor = { id -> vm.thumbnailFor(id) },
                        unreadable = vm::resultUnreadable,
                        detailsFor = vm::detailsOf,
                        transferFor = vm::infoTransferFor,
                        diagnoseFor = vm::diagnoseFor,
                        logFor = vm::runLogOf,
                        onDismiss = { vm.closeResult() },
                        onOpenFlow = { r -> vm.closeResult(); vm.openResultFlow(r.id) },
                        canOpenFlow = !vm.renderingNow,
                        onDelete = { r -> vm.deleteResult(r.id) },
                        onSave = { r -> vm.saveResultsToGallery(listOf(r.id)) },
                        onSaveMp3 = { r -> vm.saveSongAsMp3(r.id) },
                        onShare = { r -> vm.shareResultImage(r.id) },
                        onSendTo = { r -> vm.offerSendResult(r.id) },
                        // ⭐⭐ The same upscale the Results row offers, from the
                        // viewer — one picker, one refusal, one in-flight name.
                        upscalers = vm.upscaleButtonRows,
                        upscaling = vm.upscalerBusy,
                        onUpscale = { r, u, s, c -> vm.upscaleResult(r.id, u, s, c) },
                        onUltraFix = vm::ultrafixResult,
                        onEditFace = vm::faceEditResult,
                        onEditFaceAsk = vm::askFaceModel,
                        onInstallUpscaler = { askToNotify(); vm.installUpscaler(it) },
                        onChooseUpscaler = vm::chooseUpscaler,
                        onToast = vm::toast,
                    ) }
                }
            }
        }
    }
    if (vm.libraryOpen) return

    if (vm.showCanvas) {
        sidebar()
        return
    }

    com.abrah.nightmare.ui.PullDownSheet(onDismiss = { vm.setCanvasVisible(true) }, onMenu = { drawerOpen = true }, overlay = sidebar, listToBar = true) {

        // ⚠⚠ **Settings is one page now** — Community and Diagnostics (the op
        // harness) were removed 2026-09-19, at the user's ask: a pack still loads
        // from `<externalFiles>/plugins/` with no UI, and the harness is a
        // developer surface (`OpService` over adb) that never needed one either.
        // `ui/SettingsScreen.kt` has the reasoning.
        //
        // ⚠ Back returns to the canvas rather than quitting -- the same hole the
        // fullscreen viewer had, and the reason every over-canvas screen handles it.
        BackHandler { vm.setCanvasVisible(true) }
        // ⭐ Settings' own copy of the embeddings import picker — see the Models
        // tab's `embeddingPicker` for the same launcher and why it is declared
        // per-screen rather than shared (each screen owns its own launcher, the
        // existing pattern every picker in this file already follows).
        val settingsEmbeddingPicker = rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
        ) { uri -> if (uri != null) vm.importEmbedding(uri) }
        // ⚠ Same reasoning again: `.safetensors` has no registered MIME type, so
        // the filter has to be wide and the EXTENSION is what validates
        // ([HarnessViewModel.importLora]).
        // ⭐ Tag autocomplete's CSVs: which dictionary the picker is for, captured before it opens.
        // ⚠ Saveable: lost across a recreation mid-pick, a translation CSV imported as the main dictionary.
        var tagPickTranslation by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        val tagPicker = rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
        ) { uri -> if (uri != null) vm.importTags(uri, tagPickTranslation) }
        LaunchedEffect(Unit) { vm.refreshTags() }
        val settingsLoraPicker = rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
        ) { uri -> if (uri != null) vm.importLora(uri) }
        // ⭐ Whether this app is exempt from Doze/App Standby battery
        // optimisation — the belt-and-suspenders half of the background-kill fix
        // ([BackendKeepAliveService]'s foreground service is the main one). Not a
        // ViewModel field: it is OS state this app does not own, so it is read
        // fresh from PowerManager rather than cached and drifting.
        // ⚠ Re-read on RESUME, not just once: the only way it changes is the user
        // granting it from the system dialog this screen launches, and that
        // dialog closes back into this same Activity.
        val appCtx = androidx.compose.ui.platform.LocalContext.current
        var batteryUnrestricted by androidx.compose.runtime.remember {
            mutableStateOf(
                (appCtx.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager)
                    .isIgnoringBatteryOptimizations(appCtx.packageName)
            )
        }
        val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
        androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                    vm.storageAccessReturned()
                    vm.refreshApi()
                    batteryUnrestricted =
                        (appCtx.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager)
                            .isIgnoringBatteryOptimizations(appCtx.packageName)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
        androidx.compose.runtime.LaunchedEffect(Unit) { vm.refreshApi(); vm.refreshUpscalers(); vm.refreshLowRam() }
        val askApi = com.abrah.nightmare.ui.rememberLanAsk(notices = true) { vm.refreshApi() }
        val allowLan = com.abrah.nightmare.ui.rememberLanAsk(settings = true) { vm.refreshApi() }
        com.abrah.nightmare.ui.SettingsScreen(
            theme = vm.theme,
            onTheme = vm::chooseTheme,
            accent = vm.accent,
            onAccent = vm::chooseAccent,
            material3 = vm.material3,
            onMaterial3 = vm::chooseMaterial3,
            batteryUnrestricted = batteryUnrestricted,
            onRequestBatteryUnrestricted = {
                // ⚠⚠ The DIRECT request, not just a link to the settings list —
                // sideload distribution means the Play policy gating this intent
                // does not apply (CLAUDE.md), and the whole point is to save the
                // user from hunting through Battery settings for this app by name.
                val intent = android.content.Intent(
                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:${appCtx.packageName}"),
                )
                // ⚠ Some ROMs removed this screen: ActivityNotFoundException, as the storage-access sibling guards.
                runCatching { appCtx.startActivity(intent) }
            },
            loras = vm.loraRows,
            onImportLora = {
                settingsLoraPicker.launch(arrayOf("application/octet-stream", "*/*"))
            },
            onDeleteLora = vm::deleteLora,
            embeddings = vm.embeddingRows,
            onImportEmbedding = {
                settingsEmbeddingPicker.launch(arrayOf("application/octet-stream", "*/*"))
            },
            onDeleteEmbedding = vm::deleteEmbedding,
            downloadBase = vm.downloadBase,
            onDownloadBase = vm::chooseDownloadBase,
            // ⭐ The LoRA browser's two settings (`docs/LORA-BROWSER.md`).
            civitaiKey = vm.civitaiKey,
            onCivitaiKey = vm::chooseCivitaiKey,
            // ⭐ A deep link's section (the checkpoint browser's key link), cleared once shown.
            focus = vm.settingsFocus,
            onFocusShown = vm::settingsFocusShown,
            zoom = vm.defaultZoom,
            onAdjustZoom = vm::openZoom,
            onAdjustTextSize = vm::openTextSize,
            zoomRowAt = vm.settingsRowAt,
            // ⭐ GitHub #189: the model behind each upscale button.
            upscalerChoices = vm.upscalerChoices,
            upscalerRows = vm.upscalerRows,
            onChooseUpscaler = vm::chooseUpscaler,
            shareName = vm.shareName,
            onShareName = vm::chooseShareName,
            matureContent = vm.matureContent,
            onMatureContent = vm::chooseMatureContent,
            contentFilter = vm.contentFilter,
            onContentFilter = vm::chooseContentFilter,
            contentFilterRow = vm.filterRow,
            onInstallContentFilter = vm::installFilter,
            onDeleteContentFilter = vm::deleteFilter,
            api = com.abrah.nightmare.ui.ApiState(vm.apiOn, vm.apiToken, vm.apiAddresses, vm.apiCors, vm.apiLanBlocked),
            // ⚠ The listening notice is a notification: unasked, Android 13+ drops it in silence (2026-10-19).
            // ⚠ And from Android 17 the Wi-Fi's devices reach it only once allowed ([LocalNetwork]).
            onApi = { on -> if (on) askApi(); vm.chooseApi(on) },
            onAllowLan = allowLan,
            onRegenerateApiToken = vm::regenerateApiToken,
            onApiCors = vm::chooseApiCors,
            onApiLook = vm::refreshApi,
            defaultView = vm.defaultViewChoice,
            onDefaultView = vm::chooseDefaultView,
            nodesVertical = vm.nodesVertical,
            hideChat = vm.hideChat,
            onNodesVertical = vm::chooseNodesVertical,
            onHideChat = vm::chooseHideChat,
            onMenu = { drawerOpen = true },
            lowRam = vm.lowRam,
            onLowRam = vm::chooseLowRam,
            onCleanTemp = vm::cleanTempFiles,
            onCleanDuplicates = vm::cleanDuplicates,
            // ⚠ So the cleaner leaves a live download's scratch alone.
            installing = vm.working,
            translateRows = vm.translateRows,
            onInstallTranslation = vm::installTranslation,
            onDeleteTranslation = vm::deleteTranslation,
            onCancelInstall = vm::cancelModelInstall,
            modelsPlace = vm.modelsPlace,
            storageAccess = vm.storageAccess,
            strandedModels = vm.strandedModels,
            moveProgress = vm.moveProgress,
            movePlan = vm.movePlan,
            onModelsPlace = vm::chooseModelsPlace,
            onConfirmMove = vm::confirmMove,
            onDismissMove = vm::dismissMove,
            tags = vm.tagState,
            tagProgress = vm.tagProgress,
            onTagsEnabled = vm::chooseTagsEnabled,
            onDownloadTags = vm::downloadTags,
            onCancelTags = vm::cancelTagDownload,
            onImportTags = { translation ->
                tagPickTranslation = translation
                tagPicker.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*"))
            },
            onClearTags = vm::clearTags,
        )
        // ⭐ The system's All files access page, opened when a person picks
        // `Download/Nightmare` without it ([HarnessViewModel.chooseModelsPlace]).
        // ⚠ The answer is read on RESUME, below — the page returns no result.
        if (vm.wantStorageAccess) {
            androidx.compose.runtime.LaunchedEffect(Unit) {
                vm.storageAccessPageOpened()
                runCatching {
                    appCtx.startActivity(
                        android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            android.net.Uri.parse("package:${appCtx.packageName}"),
                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }
    }
}

/** ⭐ The model the missing engine runs, as the windows name it: the Chat's, or what Enhance or Describe would run on. */
@Composable
private fun engineRuns(m: HarnessViewModel.MissingModel.Describe): String {
    if (m.forChat) return com.abrah.nightmare.vlm.PhoneChat.label
    val ctx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val source = remember(m) {
        val vd = com.abrah.nightmare.vlm.VisionDescriber
        vd.source(ctx, picture = !m.forEnhance) ?: vd.source(ctx, picture = m.forEnhance)
    }
    return source?.let { com.abrah.nightmare.canvas.modelName(it) } ?: stringResource(R.string.describe_vlm)
}

/**
 * ⭐⭐ A Run stopped because a flow names a checkpoint that is not here — asked
 * ON the canvas, with the download in the popup (the user's call, 2026-09-17).
 *
 * ⚠ Stays open through the download and becomes a Run button when the model
 * lands; Hide lets the download continue with the popup closed.
 */
@Composable
internal fun MissingModelDialog(m: HarnessViewModel.MissingModel, vm: HarnessViewModel) {
    // ⭐ The dice's list landed and the prompt was not given up yet: the dice's own question, in this window's place.
    if ((m as? HarnessViewModel.MissingModel.PromptList)?.landed == true) return com.abrah.nightmare.canvas.RollReplaces(vm::replaceWithRoll, vm::dismissMissingModel)
    val displayLabel = if (m is HarnessViewModel.MissingModel.Describe) vm.describeLabel(m.model) else m.label
    val progress = vm.missingProgress
    // ⚠ Once: what is left shrinks while the bar below runs. ⚠ Read again when that download stops or fails with the window open.
    val still = progress == null
    val bytes = remember(m, still) { vm.missingBytes(m) }
    // ⭐ As the model's own card counts it ([com.abrah.nightmare.ui.gb2]).
    val inGb = m is HarnessViewModel.MissingModel.Checkpoint
    // ⭐ A model on the phone can stand in for the flow's: asked as that, with no download in it.
    val here = (m as? HarnessViewModel.MissingModel.Checkpoint)?.takeIf { it.here }
    // ⭐ The dice's list: its size is the index's, which may still be on its way.
    val list = m as? HarnessViewModel.MissingModel.PromptList
    // ⚠ Kept: Download is the answer to it, and the sentence stays while the bar runs.
    val rollTells = remember(m) { list != null && vm.rollTells() }
    val size = if (inGb) com.abrah.nightmare.ui.gb2(bytes) else com.abrah.nightmare.ui.addonSize(bytes)
    val done = vm.missingInstalled
    // ⭐ Files deleted from a built-in: say which, and call it a repair.
    val repair = remember(m, done, still) { vm.repairOf(m) }
    val unfinished = remember(m, done, still) { vm.unfinishedOf(m) }
    // ⭐ Asked by switching a knob on ([HarnessViewModel.offerSwitchedOn]): named, and nothing to Run after.
    val knob = vm.missingForKnob
    // ⭐ The model is here and only the engine under it is asked for. ⚠ "Enhancing a prompt needs a model" read as if the model were deleted.
    val engineFor = (m as? HarnessViewModel.MissingModel.Describe)?.takeIf { it.model === com.abrah.nightmare.vlm.VlmEngineModel }
    val runs = engineFor?.let { engineRuns(it) }
    // ⭐ Enhance's other models, before anything is downloading ([HarnessViewModel.MissingModel.Describe.instead]).
    val instead = (m as? HarnessViewModel.MissingModel.Describe)?.instead.orEmpty().takeIf { progress == null && !done }.orEmpty()
    com.abrah.nightmare.ui.StudioDialog(
        onDismissRequest = { vm.dismissMissingModel() },
        title = {
            Text(
                when {
                    list != null -> stringResource(R.string.prompt_list_of, displayLabel)
                    done -> stringResource(R.string.model_ready, displayLabel)
                    knob != null -> stringResource(R.string.knob_needs_title, knob)
                    // ⚠ Not "this flow": a translate tap is not a Run.
                    m is HarnessViewModel.MissingModel.Translate ->
                        androidx.compose.ui.res.stringResource(R.string.translate_needs_title)
                    // ⭐ The Chat's title names the Chat: Enhance's and Describe's is the engine's own name.
                    engineFor != null && !engineFor.forChat -> displayLabel
                    m is HarnessViewModel.MissingModel.Describe ->
                        androidx.compose.ui.res.stringResource(if (engineFor != null) R.string.chat_engine_title else if (m.forChat) R.string.chat_needs_title else if (m.forEnhance) R.string.enhance_needs_title else R.string.describe_needs_title)
                    else -> stringResource(R.string.model_needed_title)
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (m as? HarnessViewModel.MissingModel.Describe)?.takeIf { it.failed != null && !done }?.let { d ->
                    com.abrah.nightmare.ui.ErrorNotice(d.failed!!, log = d.failedLog?.let { l -> { l } })
                }
                if (list == null || list.listed != null) Text(
                    when {
                        list?.listed != null -> stringResource(R.string.prompt_list_needs_body, list.listed.count, size)
                        done && (knob != null || m is HarnessViewModel.MissingModel.Translate || m is HarnessViewModel.MissingModel.Describe) -> stringResource(R.string.model_downloaded)
                        done -> stringResource(R.string.model_downloaded_run)
                        here != null -> stringResource(R.string.model_use_here_body, here.wantedLabel, displayLabel)
                        m is HarnessViewModel.MissingModel.Checkpoint && m.substitute && m.wanted.isNotBlank() ->
                            stringResource(R.string.model_substitute_body, m.wantedLabel, displayLabel, size)
                        // ⭐ The language pair by its NAME, not the enum's code,
                        // and a promise that the tap needs no repeating.
                        m is HarnessViewModel.MissingModel.Translate ->
                            androidx.compose.ui.res.stringResource(
                                R.string.translate_needs_body,
                                vm.translateRows[m.source]?.label ?: displayLabel, size,
                            )
                        runs != null -> stringResource(R.string.chat_engine_body, runs, size)
                        m is HarnessViewModel.MissingModel.Describe ->
                            androidx.compose.ui.res.stringResource(if (m.forChat) R.string.chat_needs_body else if (m.forEnhance) R.string.enhance_needs_body else R.string.describe_needs_body, if (m.forChat) m.model.label else vm.describeLabel(m.model), size)
                        // ⚠ Not over its moving bar (Hide, then Run).
                        unfinished && progress == null -> stringResource(R.string.model_download_unfinished, displayLabel, size)
                        repair.isNotEmpty() -> androidx.compose.ui.res.stringResource(
                            R.string.repair_body, displayLabel, repair.joinToString(), size,
                        )
                        knob != null -> stringResource(R.string.knob_needs_body, knob, displayLabel, size)
                        m is HarnessViewModel.MissingModel.Segment ->
                            stringResource(R.string.model_segment_needed, displayLabel, size)
                        else -> stringResource(R.string.model_not_installed, displayLabel, size)
                    }
                )
                if (rollTells && list?.listed != null) Text(stringResource(R.string.roll_replaces))
                if (progress != null) {
                    // ⭐ No total while an archive unpacks: a moving bar and the phase, as the model's card has it. It read "0.00 of 0.00 GB".
                    val sized = progress.total > 0
                    com.abrah.nightmare.ui.StudioLinearProgress(
                        if (sized) ({ progress.fraction }) else null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val (done1, total1) = com.abrah.nightmare.ui.progressSizes(progress.done, progress.total, inGb)
                    val phase = phaseText(androidx.compose.ui.platform.LocalContext.current, progress.phase)
                    Text(
                        if (sized) stringResource(R.string.model_download_progress, done1, total1, phase) else phase,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else if (!done && here == null && list == null) {
                    Text(stringResource(R.string.model_use_wifi), style = MaterialTheme.typography.bodySmall)
                }
                vm.modelError?.takeIf { list == null }?.let { com.abrah.nightmare.ui.ErrorNotice(it, reportable = true) }
            }
        },
        confirmButton = {
            when {
                // ⚠ Only the index is being read: nothing to hide, and nothing to accept yet.
                list != null && list.listed == null -> com.abrah.nightmare.ui.StudioOutlinedButton(onClick = { vm.dismissMissingModel() }) { Text(stringResource(R.string.cancel)) }
                // ⚠ A translation or describe model has nothing to Run — the
                // prompt it was fetched for is written the moment it lands.
                done && (knob != null || m is HarnessViewModel.MissingModel.Translate || m is HarnessViewModel.MissingModel.Describe) ->
                    com.abrah.nightmare.ui.StudioButton(onClick = { vm.dismissMissingModel() }) { Text(stringResource(R.string.ok)) }
                done -> com.abrah.nightmare.ui.StudioButton(onClick = vm::runFromWindow) { Text(stringResource(R.string.run)) }
                progress != null -> com.abrah.nightmare.ui.StudioButton(onClick = { vm.dismissMissingModel() }) {
                    Text(stringResource(R.string.model_hide))
                }
                instead.isNotEmpty() -> com.abrah.nightmare.ui.DialogButtonStack {
                    com.abrah.nightmare.ui.StudioButton(onClick = { vm.downloadMissingModel() }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.download))
                    }
                    instead.forEach { c ->
                        com.abrah.nightmare.ui.StudioOutlinedButton(onClick = { vm.usePromptModel(c) }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.prompt_model_use, c.label), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                    com.abrah.nightmare.ui.StudioOutlinedButton(onClick = { vm.dismissMissingModel() }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.model_not_now))
                    }
                }
                here != null -> com.abrah.nightmare.ui.StudioButton(onClick = { vm.useModelHere() }) { Text(stringResource(R.string.use)) }
                else -> com.abrah.nightmare.ui.StudioButton(onClick = { vm.downloadMissingModel() }) {
                    Text(androidx.compose.ui.res.stringResource(if (repair.isNotEmpty()) R.string.repair else R.string.download))
                }
            }
        },
        dismissButton = {
            if (list != null && list.listed == null) Unit
            else if (progress != null) {
                com.abrah.nightmare.ui.StudioOutlinedButton(onClick = { vm.cancelMissingDownload(); vm.dismissMissingModel() }) {
                    Text(stringResource(R.string.model_cancel_download))
                }
            } else if (!done && instead.isEmpty()) {
                com.abrah.nightmare.ui.StudioOutlinedButton(onClick = { vm.dismissMissingModel() }) {
                    Text(stringResource(R.string.model_not_now))
                }
            }
        },
    )
}

/**
 * Stateless so it can be previewed. The agent loop in docs/UI.md section 2.1
 * looks at previews, and a composable that can only be rendered by running the
 * whole app is a composable nobody iterates on.
 */
@Composable
fun HarnessContent(
    state: BackendState,
    busy: Boolean,
    log: List<LogLine>,
    image: ImageBitmap?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onHealth: () -> Unit,
    onEncodeText: () -> Unit,
    onVaeDecode: () -> Unit,
    onSample: () -> Unit,
    onGraph: () -> Unit,
    onOpenCanvas: () -> Unit = {},
    onOpenModels: () -> Unit = {},
    /** ⚠ Overridden by the goldens so a version bump is not a UI change. */
    version: String = HARNESS_VERSION,
    /** step to total while the sampler runs, null otherwise. */
    progress: Pair<Int, Int>? = null,
    onNotWired: (String, String) -> Unit,
) {
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Header(version, onOpenCanvas)
            StatusRow(state)
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            OpButtons(
                busy = busy,
                running = state == BackendState.UP,
                onStart = onStart,
                onStop = onStop,
                onHealth = onHealth,
                onEncodeText = onEncodeText,
                onVaeDecode = onVaeDecode,
                onSample = onSample,
                onGraph = onGraph,
                onOpenCanvas = onOpenCanvas,
                onOpenModels = onOpenModels,
                onNotWired = onNotWired,
            )
            // ⚠ Only while sampling. A bar that is always on screen at 0% is
            // indistinguishable from a render that has not started, which is
            // the one thing the canvas will need this to tell apart (section 4).
            if (progress != null) SampleProgress(progress)
            if (image != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                DecodedImage(image)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            LogPane(log, Modifier.weight(1f))
        }
    }
}

/**
 * The sampler's live position.
 *
 * ⭐ This is the first thing in the app that could not exist before /sample
 * streamed. A monolithic /generate is an opaque wait; section 4 requires
 * per-node progress and a visible stop before the canvas can ship, and the bar
 * is the half of that which the user sees.
 *
 * ⚠ Shows the RAW step and total beside the bar. A fraction alone cannot say
 * whether a run that sat at 95% was nearly done or had a denominator that
 * moved, and sample() deliberately closes its own bar (for the VAE step it
 * never spends) -- so the numbers have to be legible, not just the fill.
 */
@Composable
private fun SampleProgress(progress: Pair<Int, Int>) {
    val (step, total) = progress
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.harness_sampling_progress, step, total),
            style = MeasureTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        com.abrah.nightmare.ui.StudioLinearProgress(
            { if (total > 0) step.toFloat() / total else 0f },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * ⚠ Fixed height, and `ContentScale.Fit`. A 512² decode on a tall phone would
 * otherwise push the log off screen, and the log is what says whether the thing
 * on screen is the image you think it is.
 */
@Composable
private fun DecodedImage(image: ImageBitmap) {
    Image(
        bitmap = image,
        contentDescription = stringResource(R.string.harness_cd_latest_vae),
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxWidth()
            .height(180.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    )
}

/**
 * ⚠ The version is a PARAMETER with a real default rather than read from
 * BuildConfig here, so a golden can pin a fixed string. Reading it directly made
 * every `versionCode` bump fail `verifyRoborazzi` on three harness screenshots
 * — a false alarm on every single push, which is how a drift check stops being
 * believed.
 */
@Composable
private fun Header(version: String = HARNESS_VERSION, onBack: () -> Unit = {}) {
    // ⚠ The same header Models and Flows draw -- three panels over the canvas
    // had grown three ways of saying "put this away". `ui/ScreenHeader.kt` owns
    // why it is a ✕ rather than an arrow.
    //
    // ⚠ The version stays, in the `trailing` slot: a failure report that cannot
    // name its build is unattributable, which is why the push rule in CLAUDE.md
    // bumps versionCode every time.
    ScreenHeader(
        "Nightmare",
        onClose = onBack,
        modifier = Modifier.padding(top = 16.dp),
    ) {
        Text(
            version,
            style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatusRow(state: BackendState) {
    val dot = when (state) {
        BackendState.UP -> MaterialTheme.colorScheme.primary
        BackendState.DOWN -> MaterialTheme.colorScheme.error
        BackendState.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = when (state) {
        BackendState.UP -> "running"
        BackendState.DOWN -> "not reachable"
        BackendState.UNKNOWN -> "checking"
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dot)
            )
            Text(
                "backend  " + label + "  :" + Backend.PORT, style = MeasureTextStyle,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        // ⚠ Read from the SELECTION rather than written out, so this panel
        // cannot disagree with what the backend was actually launched against.
        // It said "dreamshaper (dev fixture)" for as long as that was true and
        // would have kept saying it afterwards.
        Text(
            "model     " + SelectedModel.id, style = MeasureTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun OpButtons(
    busy: Boolean,
    running: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onHealth: () -> Unit,
    onEncodeText: () -> Unit,
    onVaeDecode: () -> Unit,
    onSample: () -> Unit,
    onGraph: () -> Unit,
    onOpenCanvas: () -> Unit,
    onOpenModels: () -> Unit,
    onNotWired: (String, String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // The backend is now a child of this app, so starting it is a button
        // rather than an adb command someone has to know about.
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Op(if (running) "restart backend" else "start backend", busy,
                Modifier.weight(2f), onStart)
            Op("stop", busy, Modifier.weight(1f), onStop)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Op("health", busy, Modifier.weight(1f), onHealth)
            Op("encode_text", busy, Modifier.weight(1f), onEncodeText)
            Op("vae_decode", busy, Modifier.weight(1f), onVaeDecode)
        }
        // The first two-node graph, on one button: sample -> latent handle ->
        // vae_decode. It is a row of its own because it is the only op here
        // that is a GRAPH rather than a single call.
        Op("sample -> decode  (the graph)", busy, Modifier.fillMaxWidth(), onSample)
        // Four passes over a two-branch graph, with a verdict per pass. It is
        // its own button rather than a variant of the one above because what it
        // measures is what did NOT run (HarnessViewModel.runGraph).
        Op("executor: 4-pass cache check", busy, Modifier.fillMaxWidth(), onGraph)
        // ⭐ The canvas. Its own row because it is the only button here that
        // opens a SCREEN rather than running an op.
        Op("open the canvas", busy, Modifier.fillMaxWidth(), onOpenCanvas)
        // ⭐ Where a user gets a model at all. Full width and next to the
        // canvas because on a fresh install it is the FIRST thing needed:
        // without it the graph renders against a directory that is not there.
        Op("models", busy, Modifier.fillMaxWidth(), onOpenModels)
        // Still honest stubs. Each names the step that will wire it, so the
        // screen doubles as the plan.
        Stub("tier0: resize", "QuickJS", busy, onNotWired)
        Stub("tier1: clipseg", "ORT CPU", busy, onNotWired)
    }
}

@Composable
private fun Op(label: String, busy: Boolean, modifier: Modifier, onClick: () -> Unit) {
    StudioButton(
        onClick = onClick,
        enabled = !busy,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 12.dp),
    ) { Text(label, fontSize = 13.sp) }
}

@Composable
private fun Stub(
    op: String,
    step: String,
    busy: Boolean,
    onNotWired: (String, String) -> Unit,
) {
    StudioOutlinedButton(
        onClick = { onNotWired(op, step) },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) { Text(op) }
}

@Composable
private fun LogPane(log: List<LogLine>, modifier: Modifier = Modifier) {
    LazyColumn(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (log.isEmpty()) {
            item {
                Text(
                    "no output yet", style = MeasureTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(log) { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    line.stamp, style = MeasureTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    line.text,
                    style = MeasureTextStyle,
                    color = if (line.bad) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

// Previews. The awkward states are the point (docs/UI.md section 2.1): a
// preview of the happy path only tells you the happy path fits.

@Preview(name = "backend up", showBackground = true, backgroundColor = 0xFF0B0B10)
@Composable
private fun PreviewUp() = NightmareTheme {
    HarnessContent(
        state = BackendState.UP, busy = false,
        log = listOf(
            LogLine("12:04:11", "/health 200 in 71 ms"),
            LogLine("12:04:09", "encode_text: not wired yet (step 2.1)", bad = true),
        ),
        image = null,
        onStart = {}, onStop = {},
        onHealth = {}, onEncodeText = {}, onVaeDecode = {}, onSample = {},
        onGraph = {},
        onOpenCanvas = {},
        onOpenModels = {},
        onNotWired = { _, _ -> },
    )
}

@Preview(name = "backend down, long error", showBackground = true, backgroundColor = 0xFF0B0B10)
@Composable
private fun PreviewDown() = NightmareTheme {
    HarnessContent(
        state = BackendState.DOWN, busy = false,
        log = listOf(
            LogLine("12:04:11", "  no backend on :8085. Stage and launch one first.", bad = true),
            LogLine(
                "12:04:11",
                "/health unreachable after 6001 ms. ConnectException: failed to " +
                    "connect to /127.0.0.1 (port 8085) after 6000ms",
                bad = true,
            ),
        ),
        image = null,
        onStart = {}, onStop = {},
        onHealth = {}, onEncodeText = {}, onVaeDecode = {}, onSample = {},
        onGraph = {},
        onOpenCanvas = {},
        onOpenModels = {},
        onNotWired = { _, _ -> },
    )
}

@Preview(name = "empty and busy", showBackground = true, backgroundColor = 0xFF0B0B10)
@Composable
private fun PreviewEmpty() = NightmareTheme {
    HarnessContent(
        state = BackendState.UNKNOWN, busy = true, log = emptyList(),
        image = null,
        onStart = {}, onStop = {},
        onHealth = {}, onEncodeText = {}, onVaeDecode = {}, onSample = {},
        onGraph = {},
        onOpenCanvas = {},
        onOpenModels = {},
        onNotWired = { _, _ -> },
    )
}

@Preview(name = "sampling", showBackground = true, backgroundColor = 0xFF0B0B10)
@Composable
private fun PreviewSampling() = NightmareTheme {
    HarnessContent(
        state = BackendState.UP, busy = true,
        log = listOf(
            LogLine("12:04:12", "sample: 20 steps, seed 42, streaming"),
        ),
        image = null,
        onStart = {}, onStop = {},
        onHealth = {}, onEncodeText = {}, onVaeDecode = {}, onSample = {},
        onGraph = {},
        onOpenCanvas = {},
        onOpenModels = {},
        progress = 9 to 22,
        onNotWired = { _, _ -> },
    )
}

/**
 * ⭐⭐ What the sidebar's Model card says — the checkpoint (or video model) and its state — and the
 * RAM the pill beside the seed shows. Moved from the status line under the brand (2026-10-09).
 *
 * ⚠⚠ The rules it keeps, each from a phone report: the IN-PROCESS NPU wins while it holds
 * something, because it is what is running (a video render was described as "AbsoluteReality
 * (idle)", 2026-09-13); with nothing loaded it names what THIS GRAPH will load, not the global
 * picker (a node carries its own checkpoint since 2026-09-15); a flow that needs no checkpoint
 * says so; two checkpoints read "first +1"; "Loading" while a run is in flight, because a
 * backend launch (2.3–5 s) outlasts the 2 s poll.
 */
internal fun shellLoadOf(l: HarnessViewModel.CanvasLoad, fallback: String, words: android.content.res.Resources): com.abrah.nightmare.ui.ShellLoad {
    val free = "%.1f".format(l.ramFreeBytes / 1e9)
    val total = "%.1f".format(l.ramTotalBytes / 1e9)
    val idleOr = if (l.running) com.abrah.nightmare.ui.LoadState.LOADING else com.abrah.nightmare.ui.LoadState.IDLE
    val (model, state) = when {
        l.npuGraphs > 0 -> "${com.abrah.nightmare.npu.NpuFiles.LABEL} · " +
            words.getQuantityString(R.plurals.shell_graphs, l.npuGraphs, l.npuGraphs) to com.abrah.nightmare.ui.LoadState.LOADED
        l.resident != null -> l.resident to com.abrah.nightmare.ui.LoadState.LOADED
        !l.graphNeedsCheckpoint ->
            if (l.graphIsVideo) com.abrah.nightmare.npu.NpuFiles.LABEL to idleOr
            else words.getString(R.string.shell_no_checkpoint) to com.abrah.nightmare.ui.LoadState.NONE
        else -> {
            val names = l.graphModels
            val more = if (names.size > 1) " +${names.size - 1}" else ""
            (names.firstOrNull() ?: fallback) + more to idleOr
        }
    }
    return com.abrah.nightmare.ui.ShellLoad(
        model, state, free, total, l.batteryTempC?.let { "%.0f".format(it) },
        chip = l.chipTemps?.let { t -> listOf(t.cpu, t.gpu, t.npu).map { c -> c?.let { "%.0f".format(it) } ?: "?" } },
    )
}
