package com.abrah.nightmare.canvas

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.layout.height

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import com.abrah.nightmare.NodeType

/**
 * The canvas, with the run bar over it.
 *
 * ⚠ Stateless, like `HarnessContent`, so the goldens can put it in states the
 * app is hard to hold still in — mid-render, failed, mid-wire. A composable that
 * can only be reached by driving the real app is a composable nobody pins.
 */
@Composable
fun CanvasScreen(
    state: CanvasState,
    types: Map<String, NodeType>,
    /** ⭐ What Add node offers — [types] less anything this phone cannot run (VideoGate). */
    paletteTypes: Map<String, NodeType> = types,
    status: Map<String, NodeStatus>,
    busy: Boolean,
    image: ImageBitmap?,
    /**
     * A whole new state, from the GESTURE LOOP only.
     *
     * ⚠⚠ Named for the one caller it may have. A gesture threads its own state
     * for its duration and publishes each step immediately, so its value is
     * never stale (`CanvasGestures.kt`). Everything else must use [onEdit]: a
     * state captured at composition time and written back late reverts the
     * whole graph, which is what took the chosen photo and the dragged crop
     * rect away on sheet dismissal. `HarnessViewModel.editCanvas` has the log.
     */
    onGesture: (CanvasState) -> Unit,
    /** ⭐ Audit A08-2: each step of a finger on the canvas, applied to the owner's live state ([canvasGestures]). */
    onGestureStep: (((CanvasState) -> CanvasState) -> CanvasState)? = null,
    onRun: () -> Unit,
    /** ⭐ Stop the run in flight. Null hides the affordance (previews, goldens). */
    onCancelRun: (() -> Unit)? = null,
    /** ⭐ Open the Batch sheet. See `BatchSheet.kt`. */
    onBatch: () -> Unit = {},
    /** ⭐ Which run of how many, while a sweep is going. Null when it is not. */
    batchProgress: Pair<Int, Int>? = null,
    /** ⭐ …until a time is over ([com.abrah.nightmare.TimedRun]). */
    timedNow: com.abrah.nightmare.TimedRun.Now? = null,
    onCancelBatch: () -> Unit = {},
    /** ⭐ Knobs armed for a sweep, read from the graph. See `BatchParams`. */
    armedSweeps: List<ArmedSweep> = emptyList(),
    onReleaseSweep: (ArmedSweep) -> Unit = {},
    onBack: () -> Unit,
    /**
     * ⚠ Why the LAST RUN failed, shown here rather than only in the harness log.
     * A user on the canvas cannot see that log, so a refused graph looked
     * exactly like a button that did nothing.
     */
    runError: String? = null,
    /** ⭐ The ✕ on that error. */
    onDismissRunError: () -> Unit = {},
    /** ⭐ What is running now, and what the last run cost — `RunLog.kt`. */
    runLog: RunLogState = RunLogState(),
    /** ⭐⭐ The one line in the bar that says what goes on ([RunStatus]). */
    runStatus: RunStatus? = null,
    /** ⭐ …of the other side's run, in its place ([RunElsewhere]). */
    elsewhere: RunElsewhere? = null,
    /** A tap on "Done" gives the seed its place back. ⚠ It does not cancel the render. */
    onCloseRunLog: () -> Unit = {},
    /** The failed run's own log, for a tap on "Failed". */
    failedLog: suspend () -> String? = { null },
    /** The model in use, so the user can see WHAT will render before pressing Run. */
    modelLabel: String = "",
    /** ⭐ The app's build and the phone's NPU, tiny in the top row ([TopBar]). */
    build: com.abrah.nightmare.ui.AppBuild? = null,
    backendUp: Boolean = false,
    /** ⭐ The active flow's name, and whether it has unsaved edits. */
    flowName: String? = null,
    flowDirty: Boolean = false,
    /** ⭐ The two cards right of the seed: this phone's NPU, and the model's run mode ([RunBarCards]). Null draws none. */
    runCards: RunCards? = null,
    /** ⭐ What the Run bar shows of RAM and temperatures ([BarShows]). Null draws neither it nor its button. */
    barShows: BarShows? = null,
    /** ⭐ Open the sidebar (`ui/ShellDrawer.kt`, drawn by `MainActivity`). */
    onMenu: () -> Unit = {},
    /** ⭐ What the view toggle shows while a sidebar tap is on its way somewhere — see `MainActivity`. */
    toggleView: com.abrah.nightmare.MainView? = null,
    /** ⭐ Bumped by the sidebar's Save flow: opens THIS screen's save dialog, the one ⭐ save uses. */
    saveRequest: Int = 0,
    /** The save dialog closed without saving — a pending "save, then open" is dropped. */
    onSaveDismiss: () -> Unit = {},
    onModels: () -> Unit = {},
    onResults: () -> Unit = {},
    onWorkflows: () -> Unit = {},
    /** ⭐⭐ Which of the three views shows (`com.abrah.nightmare.MainView`) and how to switch. */
    mainView: com.abrah.nightmare.MainView = com.abrah.nightmare.MainView.GRAPH,
    onView: (com.abrah.nightmare.MainView) -> Unit = {},
    /** ⭐ The Nodes view top to bottom (Settings). */
    nodesVertical: Boolean = false,
    /** ⭐ How much the Default view fits, and its [ZoomMode], opened from Settings, Appearance: [onZoomDone] leaves it. */
    zoom: com.abrah.nightmare.ui.DefaultZoom = com.abrah.nightmare.ui.DefaultZoom.NORMAL,
    onZoom: (com.abrah.nightmare.ui.DefaultZoom) -> Unit = {},
    zoomOpen: Boolean = false,
    onZoomDone: () -> Unit = {},
    /** ⭐ …and the Advanced view's [TextSizeMode], from the row under it. */
    onTextSize: (CanvasTextSize) -> Unit = {},
    textSizeOpen: Boolean = false,
    /** ⭐ What runs now was started by the Chat, which has its own Stop. */
    chatsRun: Boolean = false,
    /** ⭐ Settings' "Hide chat view": the view button offers Default and Advanced only. */
    hideChat: Boolean = false,
    /** ⭐ The Agent view's body, below the top bar (`ui/AgentScreen.kt`). */
    agentContent: @Composable (Modifier, ChatFrames) -> Unit = { _, _ -> },
    /** ⭐ For the Chat's pictures no Output shows any more ([ChatResult]). */
    chatPictures: ChatPictures? = null,
    /** ⭐ The shell's height, for a destination drawn below it from outside (the library). */
    onShellHeight: (androidx.compose.ui.unit.Dp) -> Unit = {},
    /**
     * Save the canvas under this name.
     *
     * ⚠ [savedAs] is the workflow it came from, and the dialog offers it
     * rather than an empty box: saving over your own graph should not require
     * remembering what you called it.
     */
    onSave: (String) -> Unit = {},
    savedAs: String? = null,
    /**
     * ⭐ What the save dialog offers when this flow has no name yet — the recipe
     * it came from plus the first free index, `t2i_01`.
     *
     * ⚠ A suggestion in an editable box, never a silent filename.
     */
    suggestedName: String = "",
    /** ⭐ Installed checkpoints as `id to label`, for a sampler's own picker. */
    installedModels: List<CheckpointChoice> = emptyList(),
    /** ⭐ A change of mode that would replace steps or CFG set by hand, waiting for the person ([com.abrah.nightmare.ui.ModeAsk]); true = replace, false = keep, null = neither. */
    onSetModel: (String, String) -> Unit = { _, _ -> },
    /** ⭐ "Save as this model's defaults" for a node whose model is an import, else null ([com.abrah.nightmare.HarnessViewModel.defaultsSaver]). */
    defaultsSaver: (String) -> (() -> Unit)? = { null },
    /** ⭐ Backend relaunches this graph will cost, said before Run. */
    plannedLoads: Int = 0,
    /** ⭐ A family swap waiting on a yes, or null. */
    pendingSwap: com.abrah.nightmare.HarnessViewModel.ModelSwap? = null,
    /** @param takeRecipe / takePrompt — the two boxes in [ModelSwapDialog]. */
    onConfirmSwap: (
        com.abrah.nightmare.HarnessViewModel.ModelSwap, Boolean, Boolean,
    ) -> Unit = { _, _, _ -> },
    onCancelSwap: () -> Unit = {},
    /** Resolves an image id to pixels, for node previews and the viewer. */
    imageFor: (String) -> ImageBitmap? = { null },
    /**
     * ⭐⭐ Apply a change to the canvas **as it is when the change happens**,
     * rather than to the one this composition was given.
     *
     * ⚠⚠ Everything that is not a gesture goes through here, and that is a
     * bug fix rather than a style. `onGesture(state.something())` captures the
     * WHOLE graph at composition time, so a callback that fires late -- a sheet
     * dismissal, a result from the image picker (which runs while this activity
     * is stopped), the end of a dismiss animation -- writes back a snapshot
     * that undoes every edit made since. On the phone that reverted the `uri`
     * the user had just chosen, and the crop rect they had just dragged, the
     * instant the sheet closed. `HarnessViewModel.editCanvas` has the log.
     *
     * ⚠ The default keeps the old behaviour for the goldens, which fire no
     * callbacks at all.
     */
    onEdit: ((CanvasState) -> CanvasState) -> Unit = { change -> onGesture(change(state)) },
    /**
     * ⭐⭐ A mask edit, as a transform of the node's OWN ops.
     *
     * ⚠⚠ Separate from [onEdit] because the staleness that bit here was in the
     * VALUE, not the write: rebuilding the whole ops string from a captured
     * node and handing it over as an absolute loses any stroke made since.
     * `HarnessViewModel.editMask` has the measurement.
     */
    /**
     * ⭐⭐ Set ONE node's render size.
     *
     * ⚠ Not an `onEdit` transform like [onSetParam] is: the size is checked
     * against the node's model and every derived picture is re-derived — which
     * a pure `CanvasState` edit cannot do. `HarnessViewModel.setNodeResolution`.
     */
    onSetResolution: (node: String, com.abrah.nightmare.Res) -> Unit = { _, _ -> },
    /** ⭐ The same for a fixed-canvas family, where the choice is a ratio. */
    onSetAspect: (String) -> Unit = {},
    onEditMask: (node: String, (com.abrah.nightmare.MaskState) -> com.abrah.nightmare.MaskState) -> Unit =
        { _, _ -> },
    /** ⭐ The mask editor's Tap tool — `HarnessViewModel.tapMask`. */
    onTapMask: (node: String, x: Float, y: Float, done: (String?) -> Unit) -> Unit =
        { _, _, _, done -> done(null) },
    /**
     * ⭐ Why a workflow name will not do, or null — `WorkflowStore.validName`.
     * ⚠ Passed IN rather than duplicated here: two copies of a naming rule
     * disagreeing is how a dialog accepts a name the store then refuses.
     */
    validateWorkflowName: (String) -> String? = { null },
    /**
     * Forget the picture on a `load_image` node.
     *
     * ⚠⚠ Not `onEdit { it.setParam(id, "uri", "") }`, though that is half of it.
     * Clearing the uri leaves the node's PREVIEW -- and every preview derived
     * from it downstream -- still hanging on the canvas, because previews are
     * only ever added (`HarnessViewModel.resolvePreviews`). Dropping them is the
     * view model's job, and it is the only thing that may touch that map.
     */
    onClearImage: (String) -> Unit = {},
    /** ⭐ The Draw window on an image node — `HarnessViewModel.saveDrawing` / `blankPicture`. */
    onSaveDrawing: (String, android.graphics.Bitmap?) -> Unit = { _, _ -> },
    /**
     * ⭐ Audit A08-6: the edit a picker's result makes. `HarnessViewModel.editAfterRestore`: after a process death the
     * result arrives before the saved flow is back. [onEdit] where nothing is restored.
     */
    onPickedEdit: (((CanvasState) -> CanvasState) -> Unit)? = null,
    onBlankPicture: (String) -> Unit = {},
    /** ⭐ A video node's model, as its node type: Wan 2.2, Wan 2.2 14B or Neodragon (`HarnessViewModel.setVideoModel`). */
    onSetVideoModel: (String, String) -> Unit = { _, _ -> },
    /** ⭐ Swap flow, and the Default view's Remove input ([com.abrah.nightmare.HarnessViewModel.swapFlows]). */
    swapFlows: List<com.abrah.nightmare.canvas.SwapFlow>? = null,
    onSwapFlow: (com.abrah.nightmare.canvas.Recipe) -> Unit = {},
    /** ⭐ Switch which node the inspector shows — the node strip. */
    onInspectNode: (String) -> Unit = {},
    /** ⭐ Write a rendered image to the gallery. */
    onSaveImage: (String) -> Unit = {},
    /** ⭐ Hand a node's picture to another app. */
    onShareImage: (String) -> Unit = {},
    /** ⭐ Send a node's picture into a flow ([com.abrah.nightmare.ui.SendToDialog]). */
    onSendImage: (String) -> Unit = {},
    /** ⭐ Keep a rendered image AND the flow that made it, in Results. */
    onStarImage: (String) -> Unit = {},
    /** ⚠ Whether the picture behind an id is FLAGGED — the star's tint. */
    isFavourite: (String) -> Boolean = { false },
    onDisabledAction: ((String) -> Unit)? = null,
    onKeepImage: (String) -> Unit = {},
    /** ⭐ Is this picture already kept? Drives the star's filled/outline state. */
    isKept: (String) -> Boolean = { false },
    /** ⭐ Drop a render from the node that made it. */
    onClearOutput: (String) -> Unit = {},
    /**
     * ⭐⭐⭐ Enlarge what an output node made — it puts an upscale node into
     * the flow behind that output and Runs
     * (`HarnessViewModel.offerUpscaleNode`).
     */
    onUpscaleNode: ((String) -> Unit)? = null,
    /** ⭐ The looks tried on an Output's picture ([com.abrah.nightmare.PostLooks]). */
    postLooks: com.abrah.nightmare.PostLooks? = null,
    /** ⭐ GitHub #189: the two upscale buttons as split buttons in the Output's Upscale settings; null keeps plain chips. */
    upscaleButtons: com.abrah.nightmare.ui.UpscaleButtons? = null,
    /** ⭐⭐ What made this node's picture, for the ⓘ dialog. */
    detailsOfNode: ((String) -> List<Pair<String, String>>)? = null,
    /** ⭐⭐⭐ Drop the enlargement, keeping what the output received. */
    onDropEnlargement: ((String) -> Unit)? = null,
    /** ⭐⭐⭐ Drop what the output received, keeping the enlargement. */
    onDropReceived: ((String) -> Unit)? = null,
    /** ⭐⭐ Download the segmenter from an inpaint node's Tap-select row. */
    onInstallSegmenter: (() -> Unit)? = null,
    /** ⭐⭐ …and delete it from there. */
    onDeleteSegmenter: (() -> Unit)? = null,
    /** ⚠ Whether the segmenter weights are on the phone. */
    segmenterInstalled: Boolean = true,
    /** ⭐⭐ The Models tab's own row for the segmenter — see the inspector's copy. */
    segmenterRow: com.abrah.nightmare.ui.ToolRow? = null,
    onCancelSegmenter: (() -> Unit)? = null,
    /** ⭐⭐ …and the PARSER's half of the same, for Pick by name. */
    onPickMask: ((node: String, target: String, done: (String?) -> Unit) -> Unit)? = null,
    /** ⭐ The mask editor's Auto (RMBG 3.0): find the photo's subject; done(null) when the mask can take it. */
    onAutoSubject: ((node: String, done: (String?) -> Unit) -> Unit)? = null,
    /** ⭐⭐ Translate a prompt into English — [NodeInspectorBody]'s `onTranslate`. */
    onTranslate: ((node: String, param: String, done: (String) -> Unit) -> Unit)? = null,
    /** ⭐⭐ The prompt enhancer (`docs/FLORENCE.md` §7): Qwen3-VL rewrites the prompt; done(null) when it could not. */
    onEnhance: ((node: String, param: String, seed: Int, picture: String?, done: (String?) -> Unit) -> Unit)? = null,
    /** ⭐ TG-009: the shipped prompt model's download popup, from the Enhance and Describe dialogs' link. */
    onGetPromptModel: ((forEnhance: Boolean) -> Unit)? = null,
    /**
     * ⭐⭐ Describe a picture into words for the prompt (`docs/FLORENCE.md`) —
     * `HarnessViewModel.describePicture`: a canvas image id or a photo URI and a
     * [com.abrah.nightmare.DescribeMode]; [done] gets the text or null. ⚠ Null draws no button.
     */
    onDescribe: ((picture: String, mode: com.abrah.nightmare.DescribeMode, seed: Int?, done: (String?) -> Unit) -> Unit)? = null,
    parserInstalled: Boolean = true,
    parserRow: com.abrah.nightmare.ui.ToolRow? = null,
    onInstallParser: (() -> Unit)? = null,
    onDeleteParser: (() -> Unit)? = null,
    onCancelParser: (() -> Unit)? = null,
    /** ⭐ SD 1.5 Swap's openpose detector — the ControlNet tab offers it. */
    poseRow: com.abrah.nightmare.ui.ToolRow? = null,
    onInstallPose: (() -> Unit)? = null,
    onDeletePose: (() -> Unit)? = null,
    /** ⭐ DWPose, for openpose's hands and face ([ControlNetPanel]). */
    wholeBody: ToolHandle? = null,
    depthRow: com.abrah.nightmare.ui.ToolRow? = null,
    onInstallDepth: (() -> Unit)? = null,
    onDeleteDepth: (() -> Unit)? = null,
    /** ⭐ SD 1.5 Swap's ControlNet downloads, by type ([com.abrah.nightmare.ControlNetCatalog]). */
    cnRows: Map<String, com.abrah.nightmare.ui.ToolRow> = emptyMap(),
    onInstallControlNet: ((String) -> Unit)? = null,
    onDeleteControlNet: ((String) -> Unit)? = null,
    /** ⭐⭐ Import a `.safetensors` adapter from inside a node's LoRA picker. */
    onImportLora: (() -> Unit)? = null,
    /** ⭐⭐ Get LoRAs — opens the browser on the node's family (`docs/LORA-BROWSER.md`); null hides it. */
    onBrowseLoras: ((com.abrah.nightmare.LoraSources.Target) -> Unit)? = null,
    /** ⭐ Delete a LoRA file from a node's picker (`HarnessViewModel.deleteLora`); null hides it. */
    onDeleteLora: ((String) -> Unit)? = null,
    /** ⚠⚠ `HarnessViewModel.loraEpoch` — what re-reads `_loras` after an Add. */
    loraEpoch: Int = 0,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density
    // ⚠ The gesture modifier outlives every recomposition (see below), so it
    // must read these through a stable holder rather than capture them.
    val liveState = rememberUpdatedState(state)
    val liveTypes = rememberUpdatedState(types)
    val liveOnState = rememberUpdatedState(onGesture)
    val liveOnStep = rememberUpdatedState(onGestureStep)
    // ⚠ Needed so a node from the palette lands where the user is LOOKING.
    // Placing at the world origin would drop it off screen as soon as the
    // canvas had been panned once.
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    // ⚠ Local to the screen: a half-typed name and an unanswered "are you
    // sure" are not graph state, and putting them in `CanvasState` would autosave
    // them and restore them on a cold start.
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(saveRequest) { if (saveRequest > 0) saving = true }
    // ⚠ Which node's ⓘ is open in the fullscreen viewer, or null.
    // ⭐ The chrome's heights, so the Nodes and Agent views sit between the top bar and the Run bar.
    var topBarPx by remember { mutableIntStateOf(0) }
    var runBarPx by remember { mutableIntStateOf(0) }
    val clipNoUpscaleText = stringResource(R.string.output_clip_no_upscale)
    val objectNoUpscaleText = stringResource(R.string.pictures_only_object)
    val renameBadText = stringResource(R.string.rename_node_bad)
    val zooming = zoomOpen && mainView == com.abrah.nightmare.MainView.NODES
    val sizing = textSizeOpen && mainView == com.abrah.nightmare.MainView.GRAPH
    // ⚠ A screen reader goes past what lies in the dark: no finger reaches it either.
    val inTheDark = if (zooming || sizing) Modifier.clearAndSetSemantics {} else Modifier
    val cropHonoured = remember { mutableIntStateOf(0) }
    // ⭐ Two columns where the list is top to bottom: a page of [nodesVertical] off shows one node, which has nothing to stand beside.
    val zoomSteps = com.abrah.nightmare.ui.zoomSteps(
        withColumns = nodesVertical && com.abrah.nightmare.ui.columnsFit() && remember(state.workflow, types) { uprightColumns(state.workflow, types) } != null,
    )
    val chrome = androidx.compose.ui.platform.LocalDensity.current
    val topPad = with(chrome) { topBarPx.toDp() }
    val bottomPad = with(chrome) { runBarPx.toDp() }
    // ⭐⭐ The Chat has no Run bar (Abraham, 2027-01-01, "Hide the bar in Chat"): its Run only repeated the flow and left the Chat.
    // ⚠ Except while something runs that the Chat did not start: Cancel stands nowhere else.
    val barHere = mainView.isCanvas &&
        (mainView != com.abrah.nightmare.MainView.AGENT || !chatsRun && (busy || batchProgress != null || timedNow != null))
    LaunchedEffect(topPad) { onShellHeight(topPad) }
    var showingNodeInfo by remember { mutableStateOf<String?>(null) }
    // ⚠ The add-node offer in flight: the plan and where the node will go.
    var confirmingDelete by remember { mutableStateOf(false) }

    Box(
        modifier
            .fillMaxSize()
            .background(CanvasColors.background)
            .onSizeChanged { canvasSize = it },
    ) {
        // ⭐⭐ **The loop's clock.** One ticker for the whole screen, driving both
        // the thumbnails on the canvas and the one in the open sheet.
        //
        // ⚠⚠ It only runs while a clip is actually on the canvas. A permanent
        // 12 Hz invalidation would redraw every node, every wire and the grid
        // forever on a graph that has no video in it at all — on battery, for
        // nothing. `state.videos.isEmpty()` is the whole condition.
        //
        // ⚠ `withFrameMillis` rather than `delay`: it ties the tick to the
        // display's own frame callback, so the loop pauses with the window
        // instead of waking a backgrounded app twelve times a second.
        // ⚠ The TERMINAL clips only -- see [clipNodes]. A sampler feeding an
        // output node draws its poster still and lets the end of the chain play.
        // ⚠ Remembered: this walks every node's inputs, and it is read from a
        // draw scope that runs at 12 Hz while a clip is on the canvas.
        val playing = remember(state.workflow.graph, state.videos) {
            clipNodes(state.workflow.graph, state.videos).filterNot { com.abrah.nightmare.three.isObjectFile(state.videos[it]) }.toSet()
        }
        // ⚠ [ANIMATED]: an endless frame loop under Robolectric stalls every later test.
        // ⚠ Only Graph draws the clock ([clipClockRuns]); a library sheet over it hides the canvas.
        val animate = clipClockRuns(
            mainView, com.abrah.nightmare.ui.LocalCovered.current, playing.isNotEmpty() || DrivingLoops.frames.isNotEmpty(),
        ) && ANIMATED
        var clipTick by remember { mutableIntStateOf(0) }
        LaunchedEffect(animate) {
            if (!animate) return@LaunchedEffect
            var last = 0L
            while (true) {
                withFrameMillis { now ->
                    if (now - last >= 1000L / com.abrah.nightmare.ClipStore.FPS) {
                        last = now
                        clipTick++
                    }
                }
            }
        }

        // ⚠ Reads `clipTick` INSIDE the lambda, which is what makes the canvas
        // redraw — a draw scope records its state reads. Hoisting the frame out
        // here would animate nothing.
        val clipFrameFor: (String) -> androidx.compose.ui.graphics.ImageBitmap? = { id ->
            state.videos[id]?.takeIf { id in playing }?.let { path ->
                com.abrah.nightmare.ClipStore.get(path)?.let { f ->
                    f[clipTick % f.size]
                }
            }
        }

        // ⭐ The first time Advanced shows this flow, frame the whole graph ([CanvasState.framedIn]).
        // ⚠ Waits for both bars to be measured: they sit OVER the canvas, so the visible part is
        // what lies between them.
        val graphShown = mainView == com.abrah.nightmare.MainView.GRAPH
        LaunchedEffect(graphShown, state.framePending, canvasSize, topBarPx, runBarPx) {
            if (graphShown && state.framePending && canvasSize.width > 0 && topBarPx > 0 && runBarPx > 0) {
                onEdit { s ->
                    s.framedIn(
                        types, canvasSize.width.toFloat(), canvasSize.height.toFloat(), chrome.density,
                        topPx = topBarPx.toFloat(), bottomPx = runBarPx.toFloat(),
                    )
                }
            }
        }

        if (mainView == com.abrah.nightmare.MainView.GRAPH) GraphCanvas(
            workflow = state.workflow,
            types = types,
            viewport = state.viewport,
            selected = state.selection,
            wire = state.wire,
            wireConfirming = state.wireConfirming,
            status = status,
            pending = state.pending,
            previews = state.previews,
            beforePreviews = state.beforePreviews,
            controlHints = state.controlHints,
            held = state.held,
            imageFor = imageFor,
            clipFrameFor = clipFrameFor,
            // ⚠ Reads `clipTick` inside, like [clipFrameFor], so the loop animates.
            controlClipFor = { id -> DrivingLoops.frames[id]?.let { f -> f[(clipTick / 2) % f.size] } },
            modifier = Modifier
                .fillMaxSize()
                .canvasGestures(
                    // ⚠⚠ Read through `rememberUpdatedState`, NOT `{ state }`.
                    //
                    // `state` is a function parameter, so `{ state }` captures
                    // its VALUE at the composition that created the lambda —
                    // and `pointerInput(Unit)` keeps the block it was first
                    // given. The gesture loop therefore read the canvas as it
                    // was when the screen opened, forever: press/drag/release
                    // all computed against a stale Idle state, so nothing moved,
                    // nothing zoomed and a tap opened nothing.
                    //
                    // ⚠ It looked correct — the old comment here even argued for
                    // lambdas — and it survived a touch test, because that test
                    // passed a delegated local `var` whose closure reads the
                    // MutableState live. Only `CanvasTouchTest` driving THIS
                    // composable catches it. Measured on device 2026-09-08: a
                    // pan swipe moved the canvas by exactly zero pixels.
                    state = { liveState.value },
                    types = { liveTypes.value },
                    density = density,
                    onGesture = { liveOnState.value(it) },
                    live = if (onGestureStep == null) null else { change -> liveOnStep.value?.invoke(change) ?: change(liveState.value) },
                ),
        )

        // ⚠ The old floating corner preview is GONE. A picture in the corner
        // belongs to no node, so with more than one image node on a canvas it
        // could not say which had produced it -- and it covered whatever was
        // underneath. Previews are drawn ON the node that made them.

        // ⚠⚠ Anything that must not be squeezed out goes in the SAME container as what would
        // squeeze it: the save icon vanished once as a sibling of an unweighted brand card.
        TopBar(
            onMenu = onMenu,
            onSave = { saving = true },
            onResults = onResults,
            onModels = onModels,
            hideChat = hideChat,
            modelLabel = modelLabel,
            build = build,
            mainView = toggleView ?: mainView,
            onView = onView,
            modifier = Modifier.align(Alignment.TopStart).onSizeChanged { topBarPx = it.height }
                .background(CanvasColors.background).statusBarsPadding().then(inTheDark),
        )

        // ⭐ Default and Advanced share the Run bar (seeds, Run / Cancel); Default drops the graph's own buttons. ⚠ None in the library
        // destinations, and none in the Chat ([barHere]).
        if (barHere) RunBar(
            graphControls = mainView == com.abrah.nightmare.MainView.GRAPH,
            cards = runCards,
            shows = barShows,
            plannedLoads = plannedLoads,
            onResults = onResults,
            state = state,
            busy = busy,
            onRun = onRun,
            onCancelRun = onCancelRun,
            onBatch = onBatch,
            batchProgress = batchProgress,
            timedNow = timedNow,
            onCancelBatch = onCancelBatch,
            armedSweeps = if (mainView == com.abrah.nightmare.MainView.AGENT) emptyList() else armedSweeps,
            onReleaseSweep = onReleaseSweep,
            onAdd = { onEdit { s -> s.openPalette() } },
            onBack = onBack,
            onToggleZoomLock = { onEdit { s -> s.toggleZoomLock() } },
            onTogglePanLock = { onEdit { s -> s.togglePanLock() } },
            onSelectAll = { onEdit { s -> s.selectAll() } },
            onDeleteSelected = { confirmingDelete = true },
            // ⚠ No confirm: a clone is undone by deleting it, which is the
            // control right beside it. `ConfirmDelete` is for what cannot be
            // taken back (`docs/UI.md` §8.2).
            onCloneSelected = { onEdit { s -> s.cloneSelected() } },
            onClearSelection = { onEdit { s -> s.clearSelection() } },
            runError = runError.takeIf { mainView != com.abrah.nightmare.MainView.AGENT },
            onDismissRunError = onDismissRunError,
            onDismissMessage = { onEdit { s -> s.copy(message = null) } },
            status = if (elsewhere != null) elsewhere.status else runStatus,
            startedAtMs = (elsewhere?.startedAtMs ?: runLog.startedAtMs),
            others = elsewhere != null,
            keptCount = runLog.keptCount.takeIf { mainView != com.abrah.nightmare.MainView.AGENT && !runLog.running } ?: 0,
            onCloseStatus = onCloseRunLog,
            failedLog = failedLog,
            // ⚠⚠ ANY sampler ([com.abrah.nightmare.SAMPLER_TYPES]), not just
            // `sd.sample`: the text-to-video recipe rolls a seed like every
            // other recipe and had no lock at all, so a clip worth keeping
            // could not be asked for again. Reported from the phone, 2026-09-12.
            // ⭐⭐ EVERY sampler, in graph order — one lock each (2026-09-17). The
            // label only appears when there is more than one to tell apart.
            // ⚠ No seed row in the Agent view — the chat is the space there (the user, 2026-10-09).
            seeds = if (mainView == com.abrah.nightmare.MainView.AGENT) emptyList() else state.workflow.graph.nodes.filter {
                com.abrah.nightmare.isSampler(it.type)
            }.let { samplers ->
                samplers.flatMap { n ->
                    val picture = SeedState(
                        value = n.params["seed"]?.trim()?.takeIf { it.isNotEmpty() && it != "0" },
                        lastRolled = seedFor(state.workflow.graph, n.id) { status[it]?.detail },
                        nodeId = n.id,
                        label = n.id.takeIf { samplers.size > 1 },
                    )
                    // ⭐ A second lock while Fix faces or Fix hands is on (com.abrah.nightmare.detail.Detailer.FIX_SEED, the user's call
                    // 2026-10-23): the picture's seed locked and this one free, each Run keeps the picture and tries
                    // another face.
                    val fixOn = listOf(com.abrah.nightmare.detail.Detailer.FIX_FACES, com.abrah.nightmare.detail.Detailer.FIX_HANDS).any { n.params[it].equals("true", ignoreCase = true) }
                    if (!fixOn) listOf(picture) else listOf(
                        picture,
                        SeedState(
                            value = n.params[com.abrah.nightmare.detail.Detailer.FIX_SEED]?.trim()?.takeIf { it.isNotEmpty() && it != "0" },
                            lastRolled = fixSeedFor(state.workflow.graph, n.id) { status[it]?.detail },
                            nodeId = n.id,
                            label = n.id.takeIf { samplers.size > 1 },
                            param = com.abrah.nightmare.detail.Detailer.FIX_SEED,
                        ),
                    )
                }
            },
            onToggleSeed = { chip ->
                state.workflow.graph.byId[chip.nodeId]?.let { n ->
                    val pinned = n.params[chip.param]?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
                    if (pinned != null) {
                        onEdit { st -> st.setParam(n.id, chip.param, "0") }
                    } else {
                        // ⚠ Only when there IS a rolled seed to pin. Locking
                        // before anything has run would pin nothing.
                        (if (chip.isFix) fixSeedFor(state.workflow.graph, n.id) { status[it]?.detail }
                        else seedFor(state.workflow.graph, n.id) { status[it]?.detail })
                            ?.let { rolled -> onEdit { st -> st.setParam(n.id, chip.param, rolled) } }
                    }
                }
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .onSizeChanged { runBarPx = it.height }.then(inTheDark),
        )
    }

    // ⭐ A picture of the Chat that no Output shows any more, open in the viewer or its details.
    var oldViewed by remember { mutableStateOf<com.abrah.nightmare.agent.ChatItem.Picture?>(null) }
    var oldInfo by remember { mutableStateOf<com.abrah.nightmare.agent.ChatItem.Picture?>(null) }
    if (mainView == com.abrah.nightmare.MainView.AGENT) {
        val run = runLog.takeIf { it.running }
        agentContent(
            Modifier.fillMaxSize().padding(top = topPad).windowInsetsPadding(belowChrome(PAGE_GAP + if (barHere) bottomPad else WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())),
            ChatFrames(
                picture = { p ->
                    if (chatPictures != null) androidx.compose.runtime.CompositionLocalProvider(LocalRunShare provides runStatus.share(), LocalRunAtWork provides atWork(run, runStatus)) {
                        ChatResult(
                            p, state, types, postLooks, run, chatPictures, imageFor, onSaveImage, onShareImage, onSendImage, onKeepImage, onStarImage,
                            isKept, isFavourite, onDisabledAction, onClearOutput, onUpscaleNode,
                            onView = { id, on -> oldViewed = p.takeIf { on == null }; onEdit { s -> s.copy(viewing = id, viewingNode = on) } },
                            onInfo = { on -> if (on != null) showingNodeInfo = on else oldInfo = p },
                        )
                    }
                },
                // ⚠ An enlargement is drawn on its own picture ([ChatResult]).
                running = run?.takeIf { postLooks?.upscalingNode == null }?.let { r -> {
                    androidx.compose.runtime.CompositionLocalProvider(LocalRunShare provides runStatus.share(), LocalRunAtWork provides atWork(run, runStatus)) { ChatRun(state, types, r, imageFor) }
                } },
            ),
        )
    }
    oldInfo?.let { p -> chatPictures?.let { c -> com.abrah.nightmare.ui.ResultInfoDialog(c.details(p)) { oldInfo = null } } }
    // ⚠ Outside the Box, so the sheet's scrim covers the run bar too. Inside it
    // the bar would sit on top of the scrim and still be tappable, which is how
    // a graph gets run while its own inspector is open.
    // ⭐ The SAME dialog Results and the inspector open.
    showingNodeInfo?.let { n ->
        detailsOfNode?.let { d ->
            com.abrah.nightmare.ui.ResultInfoDialog(d(n)) { showingNodeInfo = null }
        }
    }
    // ⭐⭐ An empty image node tapped on the canvas: the file picker, directly
    // ([CanvasState.pickImageFor]). ⚠ The SAME launcher the sheet's + uses
    // ([rememberImagePick]), and the pick lands through the same setParam.
    // ⚠ Saveable: the picker is another activity, and a recreation while it is open dropped the chosen photo.
    val pickTarget = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val launchImagePick = rememberImagePick { uri ->
        // ⚠ Audit A08-6: on the restored flow ([onPickedEdit]), not on whatever the canvas holds at that moment.
        pickTarget.value?.let { id -> (onPickedEdit ?: onEdit) { s -> s.setParam(id, "uri", uri) } }
    }
    LaunchedEffect(state.pickImageFor) {
        val id = state.pickImageFor ?: return@LaunchedEffect
        pickTarget.value = id
        onEdit { s -> s.consumePickRequest() }
        launchImagePick()
    }
    // ⚠ Only where a node page belongs: the Nodes view draws it inline, Graph as a sheet.
    if (mainView == com.abrah.nightmare.MainView.GRAPH || mainView == com.abrah.nightmare.MainView.NODES) androidx.compose.runtime.CompositionLocalProvider(LocalRunShare provides runStatus.share()) { NodeInspector(
        // ⭐⭐ A run: the output page shows its FRAME, log inside ([RunFrame]), in Advanced as in the Default view (Abraham, 2027-01-01).
        // The pages stay — the run opens on the output, and a swipe still leaves it (2026-10-10).
        runFrame = runLog.takeIf { it.running },
        runFrameAspect = runAspect(state.workflow.graph, types),
        state = state,
        types = types,
        onUpscale = onUpscaleNode,
        postLooks = postLooks,
        upscaleButtons = upscaleButtons,
        detailsOf = detailsOfNode,
        onDropEnlargement = onDropEnlargement,
        onDropReceived = onDropReceived,
        onReset = { id -> onEdit { st -> st.resetNodeForItsModel(id, types) } },
        onResetDefaults = { id -> onEdit { st -> st.resetSamplerDefaults(id, types) } },
        onAddReference = { id, uri, side -> onEdit { st -> st.addReference(id, uri, types, side) } },
        onPickPictures = { id, uris -> onEdit { st -> st.placePictures(id, uris, types) } },
        onRemoveReference = { id, port -> onEdit { st -> st.removeReference(id, port, types) } },
        onInstallSegmenter = onInstallSegmenter,
        onDeleteSegmenter = onDeleteSegmenter,
        segmenterInstalled = segmenterInstalled,
        segmenterRow = segmenterRow,
        onCancelSegmenter = onCancelSegmenter,
        onPickMask = onPickMask,
        onAutoSubject = onAutoSubject,
        onTranslate = onTranslate,
        onEnhance = onEnhance,
        onGetPromptModel = onGetPromptModel,
        onDescribe = onDescribe,
        parserInstalled = parserInstalled,
        parserRow = parserRow,
        onInstallParser = onInstallParser,
        onDeleteParser = onDeleteParser,
        onCancelParser = onCancelParser,
        poseRow = poseRow,
        onInstallPose = onInstallPose,
        onDeletePose = onDeletePose,
        wholeBody = wholeBody,
        depthRow = depthRow,
        onInstallDepth = onInstallDepth,
        onDeleteDepth = onDeleteDepth,
        cnRows = cnRows,
        onInstallControlNet = onInstallControlNet,
        onDeleteControlNet = onDeleteControlNet,
        busy = busy,
        // ⚠ Inline, the canvas's Run bar sits under the pages; a second Run would be one too many.
        onRun = onRun.takeIf { mainView == com.abrah.nightmare.MainView.GRAPH },
        onCancelRun = onCancelRun,
        onInspectNode = onInspectNode,
        inline = if (mainView == com.abrah.nightmare.MainView.NODES) {
            Modifier.fillMaxSize().padding(top = topPad + PAGE_GAP).windowInsetsPadding(belowChrome(bottomPad + PAGE_GAP)).then(inTheDark)
        } else null,
        // ⭐ The Default view's layout only; Advanced's inspector stays left-right cards (2026-10-10).
        vertical = nodesVertical && mainView == com.abrah.nightmare.MainView.NODES,
        cropHonoured = cropHonoured,
        zoom = if (mainView == com.abrah.nightmare.MainView.NODES) zoom.among(zoomSteps) else com.abrah.nightmare.ui.DefaultZoom.NORMAL,
        onImportLora = onImportLora,
        onBrowseLoras = onBrowseLoras,
        onDeleteLora = onDeleteLora,
        loraEpoch = loraEpoch,
        status = status,
        onClearImage = onClearImage,
        onSaveDrawing = onSaveDrawing,
        onBlankPicture = onBlankPicture,
        onSetVideoModel = onSetVideoModel,
        swapFlows = swapFlows,
        onSwapFlow = onSwapFlow,
        onSaveImage = onSaveImage,
        onShareImage = onShareImage,
        onSendImage = onSendImage,
        onKeepImage = onKeepImage,
        isKept = isKept,
        installedModels = installedModels,
        onSetModel = onSetModel,
        defaultsSaver = defaultsSaver,
        // ⚠⚠⚠ **All four, or the two surfaces disagree.** The inspector and the
        // fullscreen viewer draw the SAME [PictureActions]; these were wired
        // into the viewer and not here, so in the node view the star did nothing
        // and the save tick stayed live while autosave dimmed it one tap away.
        // Reported 2026-09-15 — *"the ticks in fullscreen view and node view
        // aren't same behavior"*. ⚠ The rule this broke is the oldest one in
        // `docs/ARCHITECTURE.md` §5.6: a rule honoured in N−1 of N places is a
        // bug, and the missed place is the one the user opens first.
        onStarImage = onStarImage,
        isFavourite = isFavourite,
        onDisabledAction = onDisabledAction,
        onClearOutput = onClearOutput,
        imageFor = imageFor,
        // ⚠⚠ The node whose CARD was tapped, not `s.editing`: a Run turns the Default view to the Output, and a tap on the
        // photo further up then had the Output's buttons, whose bin deletes the render (2026-12-30).
        // ⚠⚠ The Default view keeps its page open UNDER the viewer (GitHub #66): `editing = null` there made the
        // pages fall back to the FIRST node, so closing the viewer landed on the prompt, and the `focusField` a
        // prompt tap had left behind brought the keyboard up on it. The canvas still closes its sheet.
        onViewFullscreen = { node, id ->
            onEdit { s ->
                s.copy(
                    editing = s.editing.takeIf { mainView == com.abrah.nightmare.MainView.NODES },
                    focusField = null,
                    viewing = id,
                    viewingNode = node,
                )
            }
        },
        // ⭐ Through [swapWired]: a Swap node's ControlNet / IP-Adapter pictures
        // are wired image nodes, kept in step with the tiles (`SwapWiring.kt`).
        onSetParam = { node, name, value -> onEdit { s -> s.setParam(node, name, value).swapWired(node, name, value, s) } },
        onSetParams = { node, values -> onEdit { s -> s.setParams(node, values) } },
        onEditMask = onEditMask,
        onTapMask = onTapMask,
        onSetResolution = onSetResolution,
        onSetAspect = onSetAspect,
        // ⚠ A pure state edit, like every other canvas change: renameNode
        // rewires the graph and moves every id-keyed map with it.
        onRename = { from, to -> onEdit { s -> s.renameNode(from, to, renameBadText) } },
        onDelete = { id -> onEdit { s -> s.removeNode(id) } },
        onDismiss = { onEdit { s -> s.closeInspector() } },
    ) }

    // ⭐⭐⭐ **The checkpoint swap's question**, over the inspector it came from.
    //
    // ⚠⚠⚠ It did not exist until 2026-09-15, while `pendingSwap` had been a
    // parameter of this function for a day — declared, passed in from
    // `MainActivity`, and read by nothing. So a cross-family pick set the state
    // and drew no dialog: on the phone the picker simply did nothing. ⚠ A
    // parameter no line of the body mentions is dead wiring, and the compiler
    // says nothing about it; the golden below is what will notice next time.
    pendingSwap?.let { swap ->
        ModelSwapDialog(swap, onConfirmSwap, onCancelSwap)
    }
    // ⭐ Fullscreen. A 190-unit node preview is a thumbnail; this is where a
    // person actually looks at what they made.
    //
    // ⚠⚠ WHICH NODE is showing this picture, found by reversing `previews`
    // rather than carried in `viewing`. The viewer needs it for two things a
    // picture alone cannot answer -- whether this is a photo the user chose (so
    // it can be swapped or dropped) and which sampler made it (so it can show
    // the seed) -- and the reverse lookup keeps `viewing` a plain image id, so
    // nothing has to keep the two halves in step.
    // ⚠⚠ The node the TAP named, and only as a fallback the reverse lookup —
    // which is ambiguous whenever two nodes hold the same picture (see
    // [CanvasState.viewingNode]). The fallback covers a viewer opened from
    // somewhere that has no node, and nothing else.
    val viewedNode = state.viewedNode
    val viewedType = viewedNode?.let { state.workflow.graph.byId[it] }?.type
    val viewedIsPhoto = viewedType == "core.image"
    /**
     * ⭐⭐ A SAMPLER's picture is an INPUT, not a result — it is the framed
     * photo going in ([applyFramedPreviews]) — so the viewer offers nothing.
     *
     * ⚠⚠ Every action in that row acts on a RESULT: keep it, download it, share
     * it, delete it. Offering them over a crop preview means "delete" clears a
     * render that was never made and "keep" files an input as if it were
     * output. The user's call, 2026-09-15: *"in sample fullscreen view, don't
     * need any btns."*
     */
    // ⭐⭐⭐ **A RECEIVED picture is NOT an input** — reversed 2026-09-22 at
    // the user's ask: *"why the fuck dont the icons show in fullscreen"*.
    //
    // ⚠⚠ The rule used to add `beforePreviews[viewedNode] == viewing` here,
    // on the argument that the picture belongs to the node upstream. It does not
    // on the node that actually has one: an auto-upscaling `core.output` MADE
    // both halves in one run, so its Received picture is its own result at an
    // earlier stage — savable, sharable, keepable, and deletable. Every
    // callback below already binds to `id`, the picture being VIEWED, so they
    // act on the right one.
    // ⚠ FRAMING_TYPES, not the image samplers: a Wan node previews its framed picture too (the user, 2026-10-16).
    val viewedIsInput = viewedType in com.abrah.nightmare.PICKED_TYPES || viewedType in com.abrah.nightmare.FRAMING_TYPES

    // ⭐⭐ **The pictures this node holds, in the order they were made** — what
    // a swipe moves between. Received first, Made second; one entry for every
    // other node, which turns the pager off.
    val viewedPages: List<String> = viewedNode?.let { n ->
        listOfNotNull(
            state.beforePreviews[n]?.first,
            state.previews[n]?.first ?: state.rendered[n],
        ).distinct()
    }.orEmpty()
    // ⚠⚠ Hoisted OUT of the `let` below: `rememberImagePick` registers an
    // activity-result launcher, and a launcher registered inside a conditional
    // is registered and torn down as the condition flips -- which is exactly
    // when the result comes back, since the picker runs while this activity is
    // stopped.
    val pickForViewed = rememberImagePick { uri ->
        viewedNode?.let { n -> onEdit { s -> s.setParam(n, "uri", uri) } }
        // ⚠ Back to the canvas, because the picture on screen is now the OLD
        // one: the new photo resolves into a new image id a moment later, and a
        // viewer still holding the previous id would sit there showing the
        // thing the user just replaced.
        onEdit { s -> s.copy(viewing = null, viewingNode = null) }
    }
    // ⭐ The picture in the viewer is being enlarged: it stays, the enlarged one takes its place when it is there ([com.abrah.nightmare.showing]).
    val enlargingNote = stringResource(com.abrah.nightmare.R.string.run_already_running).takeIf { viewedNode != null && postLooks?.upscalingNode == viewedNode }
    state.viewing?.let { id ->
        val old = oldViewed?.takeIf { viewedNode == null && it.image == id }
        val oldGone = stringResource(R.string.chat_picture_upscale_gone)
        imageFor(id)?.let { bmp ->
            FullscreenImage(
                bmp,
                onDismiss = { onEdit { s -> s.copy(viewing = null, viewingNode = null) } },
                // ⭐⭐ The clip, when the node being viewed is the one that OWNS
                // it. ⚠ Found through `viewedNode` rather than carried in
                // `viewing`, for the reason the block above gives: `viewing`
                // stays a plain image id and nothing has to keep two halves in
                // step.
                //
                // ⚠⚠⚠ **Filtered by [clipNodes], exactly as the canvas and the
                // sheet are.** Without the filter, opening the SAMPLER full
                // screen played the finished video — and once Save and Share
                // learned about clips, the sampler shared it too. Reported from
                // the phone, 2026-09-13: *"i still don't get why the sample in
                // fullscreen/share is showing the video output"*. The `VIDEO`
                // value flows sampler → output so every node on the chain holds
                // the same path; `clipNodes` picking the END is the ONE rule
                // that decides what a node shows, saves and sends, and a
                // surface that opts out of it is a surface that disagrees with
                // the three that do.
                // ⚠⚠ Resolved from the image id AGAIN rather than from
                // `viewedNode`, and not for tidiness: several nodes share one
                // poster (the clip flows sampler → output and both record it),
                // so `viewedNode` is whichever the map yielded first and may
                // not be the one that owns the clip. Asking for the OWNER is
                // the same question `HarnessViewModel.clipForImage` asks, and
                // the two must agree or the button and the picture disagree.
                videoPath = clipNodes(state.workflow.graph, state.videos).let { owners ->
                    state.previews.entries
                        .filter { it.value.first == id }
                        .map { it.key }
                        .firstOrNull { it in owners }
                        ?.let { state.videos[it] }
                } ?: old?.clip,
                seed = viewedNode?.let { n ->
                    state.openedSeeds[id] ?: seedFor(state.workflow.graph, n) { status[it]?.detail }
                } ?: old?.let { chatPictures?.seed?.invoke(it) },
                hasSampler = viewedNode?.let { samplerFor(state.workflow.graph, it) } != null || old?.let { chatPictures?.seed?.invoke(it) } != null,
                // ⚠ The SAMPLER only, not every input. A photo's viewer keeps
                // its pick and bin — choosing the picture IS what that viewer is
                // for. The sampler's preview is a derived crop with nothing to
                // act on.
                chromeless = viewedType in com.abrah.nightmare.FRAMING_TYPES,
                onPick = if (viewedIsPhoto) pickForViewed else null,
                onClear = if (viewedIsPhoto && viewedNode != null) {
                    {
                        onClearImage(viewedNode)
                        onEdit { s -> s.copy(viewing = null, viewingNode = null) }
                    }
                } else null,
                // ⚠ Only for a RENDER. A photo the user chose is already in
                // their gallery, and offering to save it back would make a
                // second copy of a file they already have.
                onSave = if (!viewedIsInput) {
                    { onSaveImage(id) }
                } else null,
                // ⭐ Share, wherever Save is offered. ⚠ Including an UPSCALE's
                // output: the whole point of a 4x is sending it somewhere.
                onShare = if (!viewedIsInput) {
                    { onShareImage(id) }
                } else null,
                // ⭐ Send into a flow — the viewer closes, the choice pops up.
                onSendTo = if (!viewedIsInput) {
                    {
                        onEdit { s -> s.copy(viewing = null, viewingNode = null) }
                        onSendImage(id)
                    }
                } else null,
                // ⭐⭐ Keep it, WITH the graph. ⚠ Distinct from the gallery
                // button beside it and the difference is the whole point: the
                // gallery gets a picture, this gets a picture you can reopen as
                // a flow.
                onKeep = if (!viewedIsInput) {
                    { onKeepImage(id) }
                } else null,
                // ⭐ The STAR keeps it too — the difference is the flag Results
                // filters on ([PictureActions]).
                onStar = if (!viewedIsInput) {
                    { onStarImage(id) }
                } else null,
                kept = isKept(id),
                favourite = isFavourite(id),
                onDisabledAction = onDisabledAction,
                // ⭐⭐⭐ **The bin here drops the picture ON SCREEN**, the same
                // as the row in the sheet — the Received one or the enlargement,
                // not both. ⚠ Which one is decided by IDENTITY against
                // `beforePreviews`, never by node type.
                onDeleteOutput = if (!viewedIsInput && viewedNode != null) {
                    val isReceived = state.beforePreviews[viewedNode]?.first == id
                    val hasPair = state.beforePreviews[viewedNode] != null
                    {
                        when {
                            isReceived -> onDropReceived?.invoke(viewedNode)
                            hasPair -> onDropEnlargement?.invoke(viewedNode)
                            // ⭐ Audit A08-7: the page's own bin. [onClearImage] is an image node's: it wrote a `uri`
                            // onto the Output and left the autosaved copy in Results.
                            else -> {
                                onClearOutput(viewedNode)
                                // ⭐ Cleared from the Chat, it leaves the Chat.
                                if (mainView == com.abrah.nightmare.MainView.AGENT) chatPictures?.remove?.invoke(id)
                            }
                        }
                        onEdit { s -> s.copy(viewing = null, viewingNode = null) }
                    }
                } else old?.let { p -> {
                    chatPictures?.drop?.invoke(p)
                    onEdit { s -> s.copy(viewing = null, viewingNode = null) }
                } },
                // ⚠ Offered only when there IS a rolled seed and it is not
                // already pinned — a lock button that is already locked says
                // nothing, and the release lives in the run bar where it stays
                // visible after this closes.
                seedLock = viewedNode?.let { n -> seedLock(state.workflow.graph, n, { status[it]?.detail }, state.openedSeeds[id]) },
                onToggleSeedLock = { lock ->
                    val (k, v) = toggleSeedLock(lock)
                    onEdit { s -> s.setParam(lock.sampler, k, v) }
                },
                // ⭐⭐ The same two the inspector's row offers — one picture,
                // one set of actions, whichever surface it is on.
                // ⚠ Only on an OUTPUT this node made, never on a photo the user
                // picked: there is no wire behind an input to trace.
                // ⚠⚠ **Dimmed, not gone**, when the node already auto-upscales
                // — the same rule and the same words the inspector's row uses.
                onUpscale = viewedNode
                    ?.takeIf { !viewedIsInput && onUpscaleNode != null }
                    ?.let { n -> { onUpscaleNode?.invoke(n) } } ?: old?.let { {} },
                deleteDisabledReason = enlargingNote,
                upscaleDisabledReason = enlargingNote ?: viewedNode
                    ?.let { state.workflow.graph.byId[it] }
                    ?.let { n ->
                        when {
                            com.abrah.nightmare.MediaOutputNode.takesVideo(state.workflow.graph, n, types) ->
                                if (com.abrah.nightmare.MediaOutputNode.takesObject(state.workflow.graph, n)) objectNoUpscaleText else clipNoUpscaleText
                            com.abrah.nightmare.MediaOutputNode.autoUpscales(n) ->
                                "this output already enlarges every render. Untick auto upscale to choose"
                            else -> null
                        }
                    } ?: old?.let { oldGone },
                onInfo = viewedNode
                    ?.takeIf { !viewedIsInput && detailsOfNode != null }
                    ?.let { n -> { showingNodeInfo = n } } ?: old?.let { p -> { oldInfo = p } },
                // ⭐⭐ Received ⇄ Made, to swipe between while zoomed out.
                // ⚠ Only when every page has a bitmap: a pager with a hole in
                // it swipes to a black screen.
                pages = viewedPages.mapNotNull(imageFor).takeIf {
                    it.size == viewedPages.size && viewedPages.size > 1
                }.orEmpty(),
                pageIndex = viewedPages.indexOf(id).coerceAtLeast(0),
                // ⚠⚠ A swipe moves `viewing`, and `viewingNode` STAYS put —
                // it is the node whose pictures these are, and recomputing it
                // from the image id would be the ambiguous reverse lookup the
                // comment above warns about.
                onPage = { i ->
                    viewedPages.getOrNull(i)?.let { next ->
                        if (next != id) onEdit { st -> st.copy(viewing = next) }
                    }
                },
                // ⭐ An Output's looks: the edges step through them as the arrows under its frame do. ⚠ Never beside [pages]: only the
                // retired `image.upscale` still has a pair.
                looks = viewedNode?.takeIf { n -> state.previews[n]?.first == id }?.let { n -> postLooks?.let { looksNav(it, n, imageFor) } },
                // The before/after line of the inspector, on the output's own picture only (a tester, Saved #9529).
                compare = viewedNode
                    ?.takeIf { n -> state.previews[n]?.first.let { it != null && (it == id || it in viewedPages) } }
                    ?.let { n -> compareFor(state, types, n, postLooks, imageFor) },
                comparePage = viewedNode?.let { viewedPages.indexOf(state.previews[it]?.first) } ?: 0,
            )
        }
    }

    // ⭐⭐ A confirm before deleting nodes, because delete is the one canvas
    // action with no undo -- the wires that pointed at those nodes go with them.
    if (confirmingDelete && state.selection.isNotEmpty()) {
        ConfirmDeleteNodes(
            ids = state.selection.sorted(),
            onConfirm = { onEdit { s -> s.removeSelected() } },
            onDismiss = { confirmingDelete = false },
        )
    }

    if (saving) {
        SaveWorkflowDialog(
            initial = savedAs.orEmpty(),
            suggested = suggestedName,
            onDismiss = { saving = false; onSaveDismiss() },
            onSave = { saving = false; onSave(it) },
            validate = validateWorkflowName,
        )
    }

    if (state.showPalette) {
        NodePalette(
            types = paletteTypes,
            onPick = { type ->
                // The middle of what is on screen, in world units.
                val centre = state.viewport.forDevice(density).toWorld(
                    Pt(canvasSize.width / 2f, canvasSize.height / 2f)
                )
                // ⚠ Offset by half a node so the node is centred rather than
                // starting at the centre, which puts most of it off to one side.
                val at = Pt(centre.x - Sizes.NODE_WIDTH / 2f, centre.y - Sizes.HEADER_HEIGHT)
                // ⚠⚠⚠ **A pick ADDS the node, and nothing else.** The
                // helper/snap assist sheet that sat here was REVERTED on
                // 2026-09-22 at the user's ask — `docs/ROADMAP.md` §5 keeps the
                // idea. It is not a bad idea; it was decided before the shape
                // of the problem was settled, and half-built it cost more to
                // keep correct than it gave back.
                onEdit { s -> s.addNode(type, at) }
            },
            onDismiss = { onEdit { s -> s.closePalette() } },
        )
    }
    // ⭐ Last, over the page and the bars.
    if (zooming) ZoomMode(zoom.among(zoomSteps), zoomSteps, onZoom, onZoomDone)
    if (sizing) TextSizeMode(CanvasText.size, onTextSize, onZoomDone)
}

/** ⭐ Between a page's card and the bars above and below it. */
private val PAGE_GAP = 8.dp

/**
 * ⭐ Whether the canvas clip clock ticks. Only the Graph view's canvas reads it; Nodes, Agent and
 * Chat have nothing that draws from it, and a library sheet over Graph hides the canvas, so a tick
 * there would post a frame callback at every vsync, or redraw the whole hidden graph, for nothing.
 */
internal fun clipClockRuns(view: com.abrah.nightmare.MainView, covered: Boolean, hasClips: Boolean): Boolean =
    view == com.abrah.nightmare.MainView.GRAPH && !covered && hasClips

/**
 * ⭐⭐ The bottom of a page drawn over the canvas (Agent, Nodes): the Run bar, or the keyboard when
 * it is up — whichever is TALLER, never both. ⚠ Both were added once (the bar's height outside, an
 * `imePadding` inside), and with the keyboard up the Agent's chat and text box got zero height —
 * the keyboard already covers the bar (phone screenshot, 2026-10-09).
 */
@Composable
internal fun belowChrome(runBar: androidx.compose.ui.unit.Dp): WindowInsets =
    pageKeyboard().union(WindowInsets(bottom = runBar))
