package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.HintFilledIconButton
import com.abrah.nightmare.ui.StudioTextField
import com.abrah.nightmare.ui.studio
import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.async
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Surface
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.ImageBitmap
import kotlin.math.roundToInt
import kotlin.math.sqrt
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.CropGeometry
import com.abrah.nightmare.CropNode
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.MaskRaster
import com.abrah.nightmare.Widget
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.lazy.items
import com.abrah.nightmare.ui.MeasureTextStyle
import com.abrah.nightmare.ui.fadingEdges
import com.abrah.nightmare.ui.NoteTextStyle
import androidx.compose.material.icons.filled.Check
import androidx.compose.animation.core.animateFloat
import androidx.compose.material.icons.filled.Edit
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Card

/**
 * ⭐⭐ **The strip's order: the order the graph RUNS in.**
 *
 * ⚠⚠ It was canvas position (left to right, then top to bottom) for a few
 * hours on 2026-09-20 and the user replaced it on the 21st: *"changing card
 * order on node based on canvas position is a bad and expensive idea. lets
 * just do execution order instead."* Both readings of "bad" hold. Position
 * makes the strip reshuffle every time a node is DRAGGED, so the card you
 * were about to tap moves for a reason that has nothing to do with the flow;
 * and it costs a sort with a map lookup per comparison, recomputed on every
 * recomposition of an open sheet.
 *
 * ⇒ [topoSort] instead — the executor's own order, so the strip reads the
 * way a Run reads: prompt, photo, sampler, output. It is the SAME function
 * the run uses, not a second opinion about what depends on what.
 *
 * ⚠ A graph that cannot be ordered — a cycle, or a wire to a node that is
 * half drawn — falls back to declaration order rather than emptying the
 * strip. An inspector is exactly where someone goes to FIX such a graph, so
 * it must still list its nodes.
 */
fun nodeStripOrder(workflow: Workflow): List<com.abrah.nightmare.Node> {
    val ordered = when (val o = com.abrah.nightmare.topoSort(workflow.graph)) {
        is com.abrah.nightmare.Order.Ok -> o.nodes
        is com.abrah.nightmare.Order.Broken -> workflow.graph.nodes
    }
    val loose = looseNodes(workflow.graph)
    if (loose.isEmpty()) return ordered
    // ⚠ `partition` keeps each side's own order, so both halves stay in
    // execution order — this only moves the boundary.
    val (main, rest) = ordered.partition { it.id !in loose }
    return main + rest
}

/**
 * ⭐⭐⭐ **The nodes that are NOT part of the main flow**, by id.
 *
 * ⚠⚠ The user's rule, 2026-09-22: *"if 2 nodes are connected and theres a
 * 3rd unconnected row, 2 is majority so those show"*. ⇒ the LARGEST weakly
 * connected group is the flow, and everything else is loose.
 *
 * ⚠ **Weakly** connected — direction is ignored. A prompt feeds a sampler and
 * nothing feeds the prompt; on a directed reading it is its own component, and
 * it is obviously part of the flow.
 *
 * ⚠⚠ Ties keep everything. With two groups of two there is no majority, and
 * guessing which pair is "the flow" would hide half a graph on the strength of
 * a coin toss.
 *
 * ⚠⚠⚠ Loose nodes are ORDERED LAST, never hidden — the user's call when
 * asked. A node you just dropped has no wires yet, and a strip that refused to
 * page to it would leave no way to configure it before wiring it up. Being
 * last says "not in the flow" and strands nobody.
 */
fun looseNodes(graph: com.abrah.nightmare.Graph): Set<String> {
    if (graph.nodes.size < 2) return emptySet()
    // Union-find over the wires, undirected.
    val parent = HashMap<String, String>()
    fun find(a: String): String {
        var r = a
        while (parent[r] != null && parent[r] != r) r = parent[r]!!
        return r
    }
    fun union(a: String, b: String) {
        parent.getOrPut(a) { a }; parent.getOrPut(b) { b }
        val ra = find(a); val rb = find(b)
        if (ra != rb) parent[ra] = rb
    }
    for (n in graph.nodes) parent.getOrPut(n.id) { n.id }
    for (n in graph.nodes) {
        for (src in n.inputs.values) {
            // ⚠ A wire to a node that is not there (a half-loaded flow) joins
            // nothing rather than throwing.
            if (graph.byId.containsKey(src.node)) union(n.id, src.node)
        }
    }
    val groups = graph.nodes.groupBy { find(it.id) }
    val biggest = groups.values.maxOfOrNull { it.size } ?: return emptySet()
    // ⚠ A tie means no majority — nothing is loose.
    if (groups.values.count { it.size == biggest } > 1) return emptySet()
    return groups.values.filter { it.size != biggest }.flatten().map { it.id }.toSet()
}
/**
 * The knobs of one node, as a bottom sheet.
 *
 * ⚠⚠ A SHEET, not fields drawn on the node. Text editing inside a custom canvas
 * means reimplementing selection, the IME, and scroll-into-view above a
 * keyboard — all of which M3 already does correctly. docs/UI.md §1 says M3
 * governs the chrome and the canvas stays custom-drawn; this is the line.
 *
 * ⚠ Values are written back on every keystroke rather than on a Done button.
 * A field the user typed into and then dismissed must not silently discard what
 * they typed — and because the executor is content-addressed, a half-typed
 * prompt costs nothing until Run is pressed.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun NodeInspector(
    state: CanvasState,
    types: Map<String, NodeType>,
    /** ⭐ The run in progress, drawn on the OUTPUT page as a [RunFrame] — Default view only. */
    runFrame: RunLogState? = null,
    runFrameAspect: Float = 1f,
    onSetParam: (node: String, name: String, value: String) -> Unit,
    onSetParams: (node: String, values: Map<String, String>) -> Unit,
    /** ⚠⚠ A transform — `HarnessViewModel.editMask`, and the reason it exists. */
    onEditMask: (node: String, (com.abrah.nightmare.MaskState) -> com.abrah.nightmare.MaskState) -> Unit =
        { _, _ -> },
    onDelete: (String) -> Unit,
    /** ⭐ Rename a node — see [NodeInspectorBody.onRename]. */
    onRename: (from: String, to: String) -> Unit = { _, _ -> },
    /**
     * ⭐ A tap with the mask editor's Tap tool, in the PHOTO's coordinates —
     * `HarnessViewModel.tapMask`. The last argument reports back: null, or a
     * sentence to show.
     */
    onTapMask: (node: String, x: Float, y: Float, done: (String?) -> Unit) -> Unit =
        { _, _, _, done -> done(null) },
    onDismiss: () -> Unit,
    /** ⭐ Per node — see [NodeInspectorBody.onSetResolution]. */
    onSetResolution: (node: String, com.abrah.nightmare.Res) -> Unit = { _, _ -> },
    onSetAspect: (String) -> Unit = {},
    /** ⭐ Whether THIS node may arm a sweep — the last-node rule. */
    canSweep: Boolean = true,
    installedModels: List<CheckpointChoice> = emptyList(),
    onSetModel: (String, String) -> Unit = { _, _ -> },
    /** ⭐ "Save as this model's defaults" for a node whose model is an import, else null ([com.abrah.nightmare.HarnessViewModel.defaultsSaver]). */
    defaultsSaver: (String) -> (() -> Unit)? = { null },
    imageFor: (String) -> ImageBitmap? = { null },
    /** ⭐ (the node whose card was tapped, the picture). ⚠ The card, never the open step: in the list every card is on screen. */
    onViewFullscreen: (String, String) -> Unit = { _, _ -> },
    /**
     * ⚠ Only for the SEED. The rolled seed of a `seed = 0` sampler exists
     * nowhere but the run's per-node detail line, so a sheet that wants to show
     * which seed made this picture has to be given the run.
     */
    status: Map<String, NodeStatus> = emptyMap(),
    /** Forget the picture on a `load_image` node. ⚠ The VM owns previews. */
    onClearImage: (String) -> Unit = {},
    /** ⭐ The Draw window's Done on an image node — the layer, or null to remove it. */
    onSaveDrawing: (String, android.graphics.Bitmap?) -> Unit = { _, _ -> },
    /** ⭐ A white page on an empty image node, to draw on. */
    onBlankPicture: (String) -> Unit = {},
    /** ⭐ GitHub #107: (image node, pictures) when several are picked at once. */
    onPickPictures: ((String, List<String>) -> Unit)? = null,
    /** ⭐ A video node's model: Wan 2.2 or Neodragon. */
    onSetVideoModel: (String, String) -> Unit = { _, _ -> },
    swapFlows: List<com.abrah.nightmare.canvas.SwapFlow>? = null,
    onSwapFlow: (com.abrah.nightmare.canvas.Recipe) -> Unit = {},
    /** ⭐ The same three the fullscreen viewer offers — see the body's note. */
    onSaveImage: (String) -> Unit = {},
    /** ⭐ Hand a node's picture to another app. */
    onShareImage: (String) -> Unit = {},
    /** ⭐ Send a node's picture into a flow. */
    onSendImage: (String) -> Unit = {},
    onStarImage: (String) -> Unit = {},
    isFavourite: (String) -> Boolean = { false },
    onDisabledAction: ((String) -> Unit)? = null,
    onKeepImage: (String) -> Unit = {},
    isKept: (String) -> Boolean = { false },
    onClearOutput: (String) -> Unit = {},
    /**
     * ⭐ Switch which node this sheet is showing — [NodeStrip].
     *
     * ⚠ It must also clear whatever was pending for the node being left: a
     * `cropRequest` or a focused field belongs to that node and would otherwise
     * fire on the new one (`HarnessViewModel.inspectNode`).
     */
    /**
     * ⭐⭐ Import a `.safetensors` adapter from inside the LoRA picker.
     * Null (a golden, a preview) hides the Add button.
     */
    onImportLora: (() -> Unit)? = null,
    /** ⭐⭐ Get LoRAs — opens the browser on the node's family (`docs/LORA-BROWSER.md`); null hides it. */
    onBrowseLoras: ((com.abrah.nightmare.LoraSources.Target) -> Unit)? = null,
    /** ⭐ Delete a LoRA file from the picker's ⋮ (`HarnessViewModel.deleteLora`); null hides it. */
    onDeleteLora: ((String) -> Unit)? = null,
    /**
     * ⚠⚠ Bumped by `HarnessViewModel.refreshLoras`. The picker reads the
     * DIRECTORY, which cannot be stale but also cannot be observed, so this is
     * what makes an Add inside the open dialog show up in its own list.
     */
    loraEpoch: Int = 0,
    /** ⭐⭐ Enlarge the node's picture by editing the flow behind it. */
    onUpscale: ((String) -> Unit)? = null,
    /** ⭐ The looks tried on an Output's picture ([com.abrah.nightmare.PostLooks]); null in a golden. */
    postLooks: com.abrah.nightmare.PostLooks? = null,
    /** ⭐ GitHub #189: the two upscale buttons as split buttons in the Output's Upscale settings; null keeps plain chips. */
    upscaleButtons: com.abrah.nightmare.ui.UpscaleButtons? = null,
    /** ⭐⭐⭐ Drop the enlargement, keeping what the node received. */
    onDropEnlargement: ((String) -> Unit)? = null,
    /** ⭐⭐⭐ Drop what the node received, keeping the enlargement. */
    onDropReceived: ((String) -> Unit)? = null,
    /** ⭐⭐ Put a node's knobs back to their defaults — [CanvasState.resetNode]. */
    onReset: ((String) -> Unit)? = null,
    /** ⭐ The Default view's sampler Reset defaults — [CanvasState.resetSamplerDefaults]. */
    onResetDefaults: ((String) -> Unit)? = null,
    /** ⭐ A DiT edit's References row ([ReferencesRow]): add (sampler, uri) and remove (sampler, port). */
    onAddReference: ((String, String, String?) -> Unit)? = null,
    onRemoveReference: ((String, String) -> Unit)? = null,
    /** ⭐⭐ Download the segmenter from an inpaint node's Tap-select row. */
    onInstallSegmenter: (() -> Unit)? = null,
    /** ⭐⭐ …and delete it from there too. */
    onDeleteSegmenter: (() -> Unit)? = null,
    /** ⚠ Whether the segmenter weights are on the phone. */
    segmenterInstalled: Boolean = true,
    /**
     * ⭐⭐⭐ **The SAME row the Models tab draws** — so the download beside
     * the checkbox has a size, a progress bar and a Cancel, like every other
     * download in the app (`docs/UI.md` §8.2).
     *
     * ⚠⚠ It was a bare `TextButton` reading "Download"/"Delete", with the
     * installed state read from a `remember(vm.working)` snapshot that neither
     * install nor delete invalidates — so the button did nothing visible, showed
     * no progress, and still said the same thing afterwards. Reported from the
     * phone 2026-09-22.
     */
    segmenterRow: com.abrah.nightmare.ui.ToolRow? = null,
    onCancelSegmenter: (() -> Unit)? = null,
    /** ⭐⭐ …and the PARSER's half of the same, for Pick by name. */
    onPickMask: ((node: String, target: String, done: (String?) -> Unit) -> Unit)? = null,
    /** ⭐ The mask editor's Auto (RMBG 3.0): find the photo's subject; done(null) when the mask can take it. */
    onAutoSubject: ((node: String, done: (String?) -> Unit) -> Unit)? = null,
    /**
     * ⭐⭐ Translate a Russian/Chinese prompt into English (`docs/TRANSLATE.md`).
     * [done] gets the English, for a focused field holding its own copy. ⚠ Null
     * draws no button — a preview has no engine.
     */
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
    poseRow: com.abrah.nightmare.ui.ToolRow? = null,
    onInstallPose: (() -> Unit)? = null,
    onDeletePose: (() -> Unit)? = null,
    wholeBody: ToolHandle? = null,
    depthRow: com.abrah.nightmare.ui.ToolRow? = null,
    onInstallDepth: (() -> Unit)? = null,
    onDeleteDepth: (() -> Unit)? = null,
    cnRows: Map<String, com.abrah.nightmare.ui.ToolRow> = emptyMap(),
    onInstallControlNet: ((String) -> Unit)? = null,
    onDeleteControlNet: ((String) -> Unit)? = null,
    busy: Boolean = false,
    /** ⭐⭐ Run from the sheet — null in a preview, which draws no bar. */
    onRun: (() -> Unit)? = null,
    onCancelRun: (() -> Unit)? = null,
    /** ⭐⭐ What made this picture, for the ⓘ dialog. */
    detailsOf: ((String) -> List<Pair<String, String>>)? = null,
    onInspectNode: (String) -> Unit = {},
    /**
     * ⭐⭐ Null = the SHEET over the graph; a modifier = drawn INLINE as the Nodes view (the
     * user's three views, 2026-10-08) — the same pages, never a copy of them.
     */
    inline: Modifier? = null,
    /** ⭐ The Nodes view top to bottom, every node one under another, instead of swiped pages. */
    vertical: Boolean = false,
    /** ⭐ How much a page of the Default view fits ([com.abrah.nightmare.ui.DefaultZoom]). */
    zoom: com.abrah.nightmare.ui.DefaultZoom = com.abrah.nightmare.ui.DefaultZoom.NORMAL,
    cropHonoured: androidx.compose.runtime.MutableIntState = remember { androidx.compose.runtime.mutableIntStateOf(0) },
) {
    // ⭐⭐ The Default view sideways: the result beside the rest, always in view ([nodeColumns]).
    val columns = if (inline != null && com.abrah.nightmare.ui.shortWindow()) {
        nodeColumns(state.workflow, types).takeIf { it.results.isNotEmpty() && it.left.isNotEmpty() }
    } else null
    val ordered = columns?.left ?: nodeStripOrder(state.workflow)
    // ⚠ The Nodes view always shows SOMETHING: with no node chosen it opens on the first.
    val nodeId = state.editing?.takeIf { state.workflow.graph.byId[it] != null }
        ?: (if (inline != null) ordered.firstOrNull()?.id else null) ?: return
    val node = state.workflow.graph.byId[nodeId] ?: return
    val type = types[node.type]
    // ⚠ A retry for the install that happened after launch: the first checkpoint
    // is what brings a vocabulary to a phone that had none. A no-op once loaded.
    val appCtx = LocalContext.current.applicationContext
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.abrah.nightmare.PromptPacks.ensureLoaded(appCtx)
            com.abrah.nightmare.PromptTokens.ensureLoaded(appCtx)
        }
    }

    // ⚠ Run turns to the output, which is no page of its own beside its column: the page that was open stays, or every Run went to the prompt.
    val windows = rememberPageWindows()
    // ⭐ Turned with a picture's window open, the page goes to that picture's node ([PageWindows.picture]).
    val painting = windows.picture
    LaunchedEffect(columns != null) { if (painting != null && painting != state.editing) onInspectNode(painting) }
    val kept = remember { intArrayOf(0) }
    ordered.indexOfFirst { it.id == (painting ?: nodeId) }.let { if (it >= 0) kept[0] = it }
    val here = kept[0].coerceIn(0, ordered.lastIndex)
    val keys = pageKeyboard()
    val phone = androidx.compose.ui.platform.LocalDensity.current
    // ⚠ Derived: the keyboard's way up is thirty heights, and only the first of them changes the page.
    val typing by remember(keys, phone) { androidx.compose.runtime.derivedStateOf { keys.getBottom(phone) > 0 } }
    // ⭐ GitHub #110: sideways the keyboard leaves little more than the text box's own height.
    val typingSideways = com.abrah.nightmare.ui.shortWindow() && typing
    // ⚠ A window outlives the row it was opened from, and that row's flow is the one from before.
    val live by androidx.compose.runtime.rememberUpdatedState(state)
    // ⭐⭐ The shared pull-down sheet — its long-pull rule lives there
    // ([com.abrah.nightmare.ui.PullDownSheet]) — or the Nodes view's page.
    // ⭐ One side padding for the pills and the fields: the card's, or the sheet's.
    val gutter = if (inline != null) com.abrah.nightmare.ui.PANEL_PAD else 20.dp
        // ⭐ One node's page — the pager's and the top-to-bottom list's, so the two cannot differ.
        val pageOf: @Composable (com.abrah.nightmare.Node, Boolean) -> Unit = { node, scrolls ->
        // ⭐ Half a phone keeps less air at its sides.
        val side = if (com.abrah.nightmare.ui.LocalHalfWidth.current) 8.dp else gutter
        @Suppress("NAME_SHADOWING") val nodeId = node.id
        @Suppress("NAME_SHADOWING") val type = types[node.type]
        // ⭐⭐ Upscale is the one before/after exception to "a renderer's own
        // result belongs to `core.output` alone" ([NodeType.showsResult]) — it
        // shows what it MADE here too, not just what it received just above.
        // Reported 2026-09-18: a generate → upscale chain showed neither
        // picture anywhere until the node reached `core.output`.
        val shownId = if (node.type == com.abrah.nightmare.UpscaleNode.name) {
            state.rendered[nodeId]
        } else {
            state.previews[nodeId]?.first
        }
        val previewId = shownId
        // ⭐ The BEFORE half, same source the canvas box draws
        // ([CanvasState.beforePreviews]) — so the sheet and the graph agree.
        val beforeId = state.beforePreviews[nodeId]?.first
        // ⚠ The ⓘ for the Received picture. It lives HERE rather than in the
        // body because `beforeActions` is a slot built at this level — and it
        // opens the SAME rows the Made ⓘ does, since one run made both.
        var showingBeforeInfo by remember(nodeId) { mutableStateOf(false) }
        // ⚠ A crop is framed against its INPUT, not its output. Showing the
        // node's own result would be showing the crop that has already happened.
        // ⚠ Every node that is not an output still acts on its own picture —
        // the rule is about which OUTPUT owns a branch, not about muting
        // everything that holds pixels.
        val actsOnItsPicture = node.type != "core.output" ||
            com.abrah.nightmare.isLastOutput(state.workflow.graph, nodeId)
        // ⚠⚠ [CanvasState.pictureInto] — a sampler upstream is read by what it
        // RENDERED, not by its preview (its framed input).
        val sourceId = state.pictureInto(nodeId, types)
        // ⭐ An output wired a clip: no auto upscale, and Upscale dimmed with the same words.
        val clipNoUpscale = if (node.type == com.abrah.nightmare.MediaOutputNode.name &&
            com.abrah.nightmare.MediaOutputNode.takesVideo(state.workflow.graph, node, types)
        ) stringResource(if (com.abrah.nightmare.MediaOutputNode.takesObject(state.workflow.graph, node)) R.string.pictures_only_object else R.string.output_clip_no_upscale) else null
        val controlUri = node.inputs[com.abrah.nightmare.SdSampler.CONTROL]?.node?.let { state.workflow.graph.byId[it] }?.params?.get("uri").orEmpty()
        androidx.compose.runtime.CompositionLocalProvider(
            LocalControlUri provides controlUri,
            LocalSpeedNode provides speedNodeOf(state.workflow.graph, node, type),
            LocalCropHonoured provides cropHonoured,
            LocalPageWindows provides windows,
            LocalPerson provides com.abrah.nightmare.OwnBody.shown(androidx.compose.ui.platform.LocalContext.current, state.workflow.graph, node),
        ) {
        com.abrah.nightmare.ui.Zoomed(zoom) {
        NodeInspectorBody(
            nodeId, node, type, onSetParam, onSetParams, onEditMask, onDelete,
            runFrame = runFrame,
            runFrameAspect = runFrameAspect,
            onRename = onRename,
            takenNames = state.workflow.graph.byId.keys,
            onTapMask = onTapMask,
            scrolls = scrolls,
            // ⭐ The Nodes view keeps a node's page to its settings: Reset / Delete live in Graph
            // (the user, 2026-10-09).
            nodeActions = inline == null,
            // ⚠ The page's sides stay where the pills and the lines between nodes have them.
            // ⚠ …but in two columns they shrink with everything else.
            gutter = if (zoom.columns) side else side / zoom.scale,
            // ⚠ Read HERE, not in the body: the body
            // must stay a function of its arguments so the goldens can render
            // it, and this list is a cached disk scan.
            focusField = state.focusField,
            cropRequest = state.cropRequest,
            cropRequestTab = state.cropRequestTab,
            // ⚠⚠ THIS node's model, never the top bar's — they differ as soon as
            // a sampler's checkpoint is picked on the node. `remember`ed on the
            // id so the directory scan runs once per model, not per frame.
            // ⚠⚠⚠ **OFF the first frame.** This is a DIRECTORY SCAN, and it
            // ran inside `remember` during composition — on the main thread,
            // in the frame that opens the sheet. That is the choppy open
            // reported 2026-09-21: the sheet cannot draw until a `listFiles`
            // over a model directory comes back.
            // ⚠ Starts from the model's DECLARED sizes, which need no disk at
            // all, and the scanned list (patches found on disk) replaces it a
            // frame later. The control is correct either way; it only gains
            // entries.
            resolutions = run {
                val modelId = node.params["model"].orEmpty()
                val spec = com.abrah.nightmare.ModelCatalog.byId(modelId)
                androidx.compose.runtime.produceState(
                    initialValue = spec?.resolutions
                        ?: com.abrah.nightmare.SelectedModel.resolutions,
                    key1 = modelId,
                ) {
                    if (spec != null) {
                        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            com.abrah.nightmare.SelectedModel.resolutionsOf(appCtx, spec)
                        }
                    }
                }.value
            },
            onSetResolution = { onSetResolution(nodeId, it) },
            onSetAspect = onSetAspect,
            canSweep = com.abrah.nightmare.canSweep(state.workflow.graph, nodeId),
            armedAxes = com.abrah.nightmare.BatchParams.armedCount(state.workflow.graph),
            // ⚠ Read HERE for the same reason: what a prompt is measured
            // against depends on what it is WIRED into.
            promptBudget = com.abrah.nightmare.PromptTokens.budgetFor(state.workflow.graph, nodeId),
            // ⭐ The Prompt node a Wan node's parts start from: part 1 of the Part prompts readout ([PartPromptsNote]).
            partMainPrompt = node.inputs["prompt"]?.node?.let { state.workflow.graph.byId[it]?.params?.get("prompt") }.orEmpty(),
            // ⭐ …and so is a prompt's hint: a prompt into MiniMax H3 is read in sections ([com.abrah.nightmare.npu.H3Prompt]).
            promptHint = R.string.hint_prompt_h3.takeIf {
                state.workflow.graph.nodes.any { n -> n.type == com.abrah.nightmare.npu.H3Node.name && n.inputs.values.any { it.node == nodeId } }
            } ?: R.string.hint_prompt_music.takeIf { feedsMusic(state.workflow.graph, nodeId) }
                ?: R.string.hint_prompt_wan_t2v.takeIf { feedsWanTextToVideo(state.workflow.graph, nodeId) },
            negativeUnread = com.abrah.nightmare.NegativePrompt.unread(state.workflow.graph, nodeId),
            // ⭐ The one picture model this prompt feeds: its fixed prompt is edited above the prompt ([PromptPrefixField]).
            prefixModel = prefixModelFor(state.workflow.graph, nodeId),
            dice = com.abrah.nightmare.PromptPacks.diceFor(state.workflow.graph, nodeId),
            // ⭐ …and so are the LoRAs its chips offer first ([com.abrah.nightmare.PromptLoras.hintFor]).
            loraHint = com.abrah.nightmare.PromptLoras.hintFor(state.workflow.graph, nodeId),
            describePictures = if (onDescribe != null && node.type == com.abrah.nightmare.PromptNode.name) {
                describePictures(state, types, imageFor)
            } else emptyList(),
            describeDefault = com.abrah.nightmare.DescribeMode.defaultFor(state.workflow.graph, nodeId),
            enhanceFamily = com.abrah.nightmare.vlm.PromptEnhance.targetFor(state.workflow.graph, nodeId).instructions,
            enhancePicture = enhancePictureFor(state.workflow.graph, nodeId, { state.previews[it]?.first }, imageFor),
            describeVision = com.abrah.nightmare.DescribeMode.visionFor(state.workflow.graph, nodeId)
                .takeIf { com.abrah.nightmare.vlm.VisionDescriber in com.abrah.nightmare.DescribeMode.models },
            installedModels = installedModels,
            onSetModel = onSetModel,
            defaultsSaver = defaultsSaver,
            preview = shownId?.let(imageFor),
            previewLive = isLiveFrame(shownId),
            onViewFullscreen = { shownId?.let { onViewFullscreen(nodeId, it) } },
            // ⭐ Upscale's BEFORE half — see [beforeId] above.
            beforeImage = beforeId?.let(imageFor),
            onViewBeforeFullscreen = { beforeId?.let { onViewFullscreen(nodeId, it) } },
            // ⭐⭐ The SAME row, bound to the BEFORE picture — **every icon it
            // has**, the bin included.
            //
            // ⚠⚠⚠ It had no bin, on the argument that the picture belongs to
            // the node upstream. That argument is wrong for the node this row
            // is actually on: an auto-upscaling `core.output` MADE both halves
            // in one run, so its Received picture is its own, and a pair of
            // pictures side by side with different buttons reads as a bug.
            // The user's call, 2026-09-22 — and the bin clears the WHOLE output,
            // the same as the bin on the Made row, because half a result is not
            // a state worth being able to reach.
            beforeActions = beforeId?.let { id ->
                {
                    PictureActions(
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        deleteTint = MaterialTheme.colorScheme.error,
                        isClip = false,
                        // ⭐⭐⭐ **Drops THIS picture, not the node.** The bin
                        // below drops the enlargement and leaves this one; this
                        // one drops the original and leaves the enlargement.
                        // They both called `clearOutput` and emptied everything
                        // — *"why do both the delete icons do the same fucking
                        // thing"*, 2026-09-22.
                        onDelete = onDropReceived?.let { { it(nodeId) } },
                        deleteTitle = stringResource(R.string.inspector_drop_original_title),
                        deleteBody = stringResource(R.string.inspector_drop_original_body),
                        onKeep = { onKeepImage(id) },
                        onDownload = { onSaveImage(id) },
                        onShare = { onShareImage(id) },
                        onSendTo = { onSendImage(id) },
                        onStar = { onStarImage(id) },
                        kept = isKept(id),
                        favourite = isFavourite(id),
                        // ⭐ Keep works here with autosave on too (the user's call, 2026-09-22): autosave keeps the Made picture below,
                        // and this row is the only way to put the un-enlarged one into Results.
                        onDisabledAction = onDisabledAction,
                        starKeptTint = com.abrah.nightmare.ui.StarKept,
                        starIdleTint = com.abrah.nightmare.ui.StarIdle,
                        // ⚠ ⓘ too, and it is the SAME dialog the Made row opens
                        // — one run made both pictures, so there is one answer.
                        // A missing ⓘ on one of two pictures is exactly the
                        // asymmetry this row was rebuilt to remove.
                        onInfo = if (detailsOf == null) null else { { showingBeforeInfo = true } },
                    )
                }
            } ?: {},
            // ⭐⭐ The framing and the painting live on the SAMPLER now
            // (docs/ARCHITECTURE.md §5.7), so the two editors are drawn for it
            // as well as for the nodes they came from.
            //
            // ⚠⚠ Moving the params without moving the editors is what shipped
            // 1.4.54 with no way to paint a mask by hand — the storage and the
            // interface are one change, not two.
            cropSource = if (node.type in FRAMES) sourceId?.let(imageFor) else null,
            // ⭐ The output's before/after ([ComparePicture]): the picture wired into the node that feeds it, and that
            // node's framing, so both sides show one region. Null on a flow with no input picture (text to image).
            compareWith = compareFor(state, types, nodeId, postLooks, imageFor),
            // ⭐⭐ FLUX.2's reference, resolved through the SAME `pictureInto`
            // the base uses — it takes the port as an argument precisely so a
            // second picture into one node does not need a second rule.
            refSource = state.pictureInto(nodeId, types, port = "reference")?.let(imageFor),
            // ⭐ SD 1.5 Swap's ControlNet picture — the same rule, a third port.
            controlSource = state.pictureInto(
                nodeId, types, port = com.abrah.nightmare.SdSampler.CONTROL,
            )?.let(imageFor),
            // ⭐ An inpaint node's wired mask picture (GitHub #179), the same rule again.
            maskWired = state.pictureInto(nodeId, types, port = com.abrah.nightmare.SdSampler.MASK_PORT)?.let(imageFor),
            // ⭐ The Video node wired into Motion transfer's `control`: its chosen video.
            // ⭐ …and into Animate portrait's `driver`, the same picker's video.
            drivingVideo = (node.inputs[com.abrah.nightmare.npu.WanFunNode.CONTROL] ?: node.inputs[com.abrah.nightmare.portrait.AnimatePortraitNode.DRIVER])
                ?.let { state.workflow.graph.byId[it.node] }
                ?.takeIf { it.type == com.abrah.nightmare.npu.LoadVideoNode.name }
                ?.params?.get("uri")?.takeIf { it.isNotBlank() },
            // ⚠ Same upstream picture, different job: the cropper FRAMES it,
            // the mask editor is PAINTED on it. ⚠⚠ Both arrive as the PHOTO —
            // the mask is STORED in the photo's coordinates, so re-framing a
            // shot moves the picture and the strokes together. ⚠⚠⚠ The body
            // then paints on the FRAMED crop and converts at that boundary
            // ([MaskFraming]); it is not a second opinion about which picture
            // this is.
            maskSource = if (node.type in PAINTS) sourceId?.let(imageFor) else null,
            faceSource = if (node.type == com.abrah.nightmare.portrait.FaceEditNode.name) sourceId?.let(imageFor) else null,
            // ⚠ Only for a node that HAS a picture and did not make it from a
            // photo the user chose: a `load_image` already has swap/remove.
            onSaveImage = previewId?.takeIf { node.type !in com.abrah.nightmare.PICKED_TYPES }
                ?.let { id -> { onSaveImage(id) } },
            onShareImage = { previewId?.let(onShareImage) },
            onSendImage = { previewId?.let(onSendImage) },
            // ⭐⭐ The clip's frames, so the sheet loops what the node loops.
            //
            // ⚠⚠ This replaced a ▶ Play button that handed the MP4 to an
            // external player. The user's call, 2026-09-12: a node graph shows
            // you what a node made, and leaving the app to find out is not that.
            // ⭐ Tapping the still opens the FULLSCREEN player
            // ([com.abrah.nightmare.ui.ClipPlayer]) -- the loop is the preview,
            // the player is the watch. The MP4 that `video.output` writes to
            // Movies/Nightmare is where a clip goes to be KEPT, not to be seen.
            // ⚠ Same rule as the canvas ([clipNodes]): the END of the video
            // chain loops, everything upstream of it shows its poster. One rule
            // in both places, or the sheet and the node disagree about what a
            // node made.
            clip = state.videos[nodeId]
                ?.takeIf { nodeId in clipNodes(state.workflow.graph, state.videos) }
                ?.let(com.abrah.nightmare.ClipStore::get),
            hasClip = nodeId in clipNodes(state.workflow.graph, state.videos),
            objectFile = state.videos[nodeId]?.takeIf { com.abrah.nightmare.three.isObjectFile(it) && nodeId in clipNodes(state.workflow.graph, state.videos) },
            // ⭐ An Output fed by a video node draws no picture post-processing (the user's call, Saved #7156).
            videoSource = node.inputs.values.any { s -> state.workflow.graph.byId[s.node]?.type in com.abrah.nightmare.FILE_MAKER_TYPES },
            objectSource = com.abrah.nightmare.MediaOutputNode.takesObject(state.workflow.graph, node),
            // ⭐⭐⭐ **The LAST-node rule**, the other half: an output node owns
            // save / star / download only when no other output is downstream of
            // it (`isLastOfKind`). In `sample → output → … → output` the first
            // one displays and the second one acts, so there is one answer to
            // "which picture does starring keep".
            //
            // ⚠ A BRANCHING graph has two last outputs and both act — each owns
            // its own branch. The user's call: allow it, and let the branch the
            // sweep was armed on decide what Results collects.
            onKeepImage = previewId
                ?.takeIf { node.type !in com.abrah.nightmare.PICKED_TYPES && actsOnItsPicture }
                ?.let { id -> { onKeepImage(id) } },
            onStarImage = previewId
                ?.takeIf { node.type !in com.abrah.nightmare.PICKED_TYPES && actsOnItsPicture }
                ?.let { id -> { onStarImage(id) } },
            kept = previewId?.let(isKept) == true,
            favourite = previewId?.let(isFavourite) == true,
            onDisabledAction = onDisabledAction,
            onClearOutput = previewId?.takeIf { node.type !in com.abrah.nightmare.PICKED_TYPES }
                ?.let { { onClearOutput(nodeId) } },
            autoUpscaleLocked = clipNoUpscale,
            seed = previewId?.let { state.openedSeeds[it] } ?: seedFor(state.workflow.graph, nodeId) { status[it]?.detail },
            // ⭐⭐ The lock beside it — the SAME toggle the fullscreen viewer
            // draws ([seedLock]); asked for on the output inspector 2026-09-23.
            seedLock = seedLock(state.workflow.graph, nodeId, { status[it]?.detail }, previewId?.let { state.openedSeeds[it] }),
            onToggleSeedLock = { lock ->
                val (k, v) = toggleSeedLock(lock)
                onSetParam(lock.sampler, k, v)
            },
            onClearImage = { onClearImage(nodeId) },
            onSaveDrawing = { onSaveDrawing(nodeId, it) },
            // ⭐ An inpaint node's Draw tab paints on the Image node feeding it ([DrawSource]).
            drawSource = if (node.type !in com.abrah.nightmare.INPAINT_TYPES) null else
                node.inputs["image"]?.node?.let { src -> state.workflow.graph.byId[src] }
                    ?.takeIf { it.type == "core.image" && !it.params["uri"].isNullOrBlank() }
                    ?.let { img -> DrawSource(img.id, img.params["uri"].orEmpty(), img.params[com.abrah.nightmare.LoadImageNode.DRAWING].orEmpty()) },
            onSaveDrawingOn = { id, bmp -> onSaveDrawing(id, bmp) },
            onBlankPicture = { onBlankPicture(nodeId) },
            onPickPictures = onPickPictures?.let { f -> { uris: List<String> -> f(nodeId, uris) } },
            onSetVideoModel = { type -> onSetVideoModel(nodeId, type) },
            swapFlows = swapFlows,
            onSwapFlow = onSwapFlow,
            onImportLora = onImportLora,
            onBrowseLoras = onBrowseLoras,
            onDeleteLora = onDeleteLora,
            loraEpoch = loraEpoch,
            onAddToPrompt = com.abrah.nightmare.LoraNotes.promptNodeOf(state.workflow.graph, nodeId)
                ?.let { pid ->
                    { add: String ->
                        val now = live.workflow.graph.byId[pid]?.params?.get("prompt").orEmpty()
                        val next = com.abrah.nightmare.LoraNotes.appendToPrompt(now, add)
                        if (next != now) onSetParam(pid, "prompt", next)
                    }
                },
            // ⭐ The same prompt node, its text swapped for the trigger words.
            onReplacePrompt = com.abrah.nightmare.LoraNotes.promptNodeOf(state.workflow.graph, nodeId)
                ?.let { pid -> { text: String -> onSetParam(pid, "prompt", text) } },
            // ⚠ Only on a node that HAS a picture and acts on it — the same
            // `actsOnItsPicture` rule the star and the disk follow.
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
            onReset = onReset,
            onResetDefaults = onResetDefaults,
            references = if (onAddReference != null && node.type == com.abrah.nightmare.three.ObjectNode.name) sideSlots(state, nodeId, types, imageFor) else if (onAddReference == null || !nodeShowsReferences(node, types)) null else
                referenceSlots(state, nodeId, state.referencePorts(nodeId, types), types, imageFor),
            characterSlots = referenceSlots(state, nodeId, com.abrah.nightmare.SnapRef.PORTS, types, imageFor).takeIf { it.size == com.abrah.nightmare.SnapRef.PORTS.size },
            referenceRoom = if (!nodeShowsReferences(node, types)) null else {
                val ctx = LocalContext.current
                remember(nodeId, node.params["width"], node.params["height"], node.inputs.size, node.params["model"]) {
                    val w = node.params["width"]?.toIntOrNull() ?: 1024
                    val h = node.params["height"]?.toIntOrNull() ?: 1024
                    val wired = state.referencePorts(nodeId, types).count { node.inputs[it] != null }
                    val family = com.abrah.nightmare.ModelCatalog.byId(node.params["model"].orEmpty())?.family
                    // ⭐ Only MiniMax H3 Image refuses one more: its run would ([com.abrah.nightmare.H3ImageEdit]). The others are told and try.
                    if (com.abrah.nightmare.H3ImageEdit.isFor(family)) referenceRoomless(ctx, w, h, wired, family, node.params["model"]) to null
                    else null to referenceNote(ctx, w, h, wired, wired + if (node.inputs["image"] != null) 1 else 0, family, node.params["model"])
                }
            },
            onAddReference = onAddReference?.let { f -> { uri: String, side: String? -> f(nodeId, uri, side) } },
            onRemoveReference = onRemoveReference?.let { f -> { port: String -> f(nodeId, port) } },
            // ⚠⚠ **Not offered when the node ALREADY auto-upscales** — the
            // user's call, 2026-09-22. The button's whole job is to put an
            // upscale into the flow behind this output, and the checkbox above
            // has already done it: pressing it would enlarge an enlarged
            // picture, which is not what a second tap means.
            // ⚠⚠ **Offered even when the node ALREADY auto-upscales** — dimmed,
            // with the reason, rather than gone. See
            // [PictureActions.upscaleDisabledReason].
            // ⚠⚠ A clip's output keeps the button too, DIMMED with the reason (the user,
            // 2026-10-15), the way Results shows Upscale on a clip and refuses it by name.
            onUpscale = onUpscale
                ?.takeIf { previewId != null && actsOnItsPicture }
                ?.let { up -> { up(nodeId) } },
            onDropEnlargement = onDropEnlargement?.let { d -> { d(nodeId) } },
            looks = if (node.type == "core.output") postLooks?.let { looksNav(it, nodeId, imageFor) } else null,
            upscaleButtons = upscaleButtons,
            // ⚠⚠ Dimmed only while an enlargement is ON the node — the user's
            // call, 2026-09-23: after the Made picture is binned, the Received
            // one must be upscalable again, even with the box still ticked.
            upscaleDisabledReason =
                if (clipNoUpscale != null || nodeId in clipNodes(state.workflow.graph, state.videos)) {
                    clipNoUpscale ?: stringResource(R.string.output_clip_no_upscale)
                } else if (com.abrah.nightmare.MediaOutputNode.autoUpscales(node) && node.type == "core.output" && previewId != null) {
                    stringResource(R.string.output_auto_upscale_on)
                } else null,
            onInfo = detailsOf?.takeIf { previewId != null }?.let { d -> { d(nodeId) } },
        )
        }
        }
        if (showingBeforeInfo && detailsOf != null) {
            com.abrah.nightmare.ui.ResultInfoDialog(detailsOf(nodeId)) {
                showingBeforeInfo = false
            }
        }
        }
    // ⚠ The result beside the rest stays as it is while a person types: the keyboard stands in front of its lower part.
    InspectorFrame(inline, onDismiss, beside = columns?.let { { Box(Modifier.heldHeight { keys.getBottom(phone) > 0 }) { ResultColumn(it.results, pageOf) } } }) {
        androidx.compose.runtime.CompositionLocalProvider(LocalLoraEpoch provides loraEpoch) { PageWindowsHost(windows, state.workflow) }
        // ⭐⭐⭐ **The nodes are PAGES, and the pager is [SwipeTabs]** — the
        // same one the Models sub-tabs use, which is where the asked-for feel
        // comes from: the next node peeks in as the finger moves instead of
        // appearing when it lifts.
        //
        // ⚠⚠⚠ This replaced a hand-rolled `detectHorizontalDragGestures`
        // that stepped on RELEASE. It worked and it felt wrong, because a
        // step-on-release has no in-between to animate — reported 2026-09-21,
        // *"i need it to have proper moving animation … how we can peek onto
        // the next tab as we slide, similar to Models subtabs"*. The sibling
        // already existed and I wrote a worse one beside it, which is the
        // failure `CLAUDE.md` opens with.
        //
        // ⚠⚠ `fillHeight` and a `fillMaxHeight` modifier together: a pager
        // sized by its page resizes the sheet on every swipe, so the pills
        // jump away from the finger — [SwipeTabs] carries that note from the
        // Add node sheet, and a node inspector has far more size variance
        // between pages than that one does (a prompt is three fields, a
        // sampler is a page of sliders). Also what makes stepping look
        // steady, asked for in the same message.
        //
        // ⚠ The pager is the source of truth while the sheet is open;
        // `state.editing` follows it through [onInspectNode] on settle.
        Column(Modifier.fillMaxHeight()) {
        if (vertical) {
            // ⭐ Top to bottom (Settings → Nodes view): no pills, no pages — each node's own
            // title heads it as the list scrolls.
            // ⭐ Lazy, so the list can be turned to a node — the output, after a Run.
            val list = androidx.compose.foundation.lazy.rememberLazyListState()
            // ⭐ The last zoom steps ([com.abrah.nightmare.ui.DefaultZoom.columns]): one row of two columns, the rest under it.
            val upright = remember(zoom.columns, state.workflow, types) { if (zoom.columns) uprightColumns(state.workflow, types) else null }
            // ⭐ The list goes up by itself as far as the line typed in needs ([BoxCaret]); with the keyboard gone it is back where it was,
            // but not from where a finger has moved it meanwhile. ⚠ Read as the keyboard comes, before the list is measured with less height.
            val before = remember { intArrayOf(-1, 0) }
            remember(typing) {
                if (typing) androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { before[0] = list.firstVisibleItemIndex; before[1] = list.firstVisibleItemScrollOffset }
                typing
            }
            LaunchedEffect(list, typing) {
                if (typing) list.interactionSource.interactions.collect { if (it is androidx.compose.foundation.interaction.DragInteraction.Start) before[0] = -1 }
                else if (before[0] >= 0) list.animateScrollToItem(before[0], before[1])
            }
            val bar = remember { TypingBar() }
            // ⭐ The left column's Prompt is as high as the right column lets it, and an output has the rest.
            val room = remember { PageRoom() }
            val prompt = remember { PromptRoom() }
            val stretched = upright?.first?.lastOrNull { n -> types[n.type]?.widgets?.any { it.name == "prompt" } == true }?.id
            val line = 4.dp * zoom.scale
            val spots = remember { mutableMapOf<String, androidx.compose.foundation.relocation.BringIntoViewRequester>() }
            val inColumn: @Composable (com.abrah.nightmare.Node) -> Unit = { n ->
                androidx.compose.runtime.key(n.id) {
                    Box(
                        Modifier.then(if (n.id == stretched) Modifier.layoutId(PagePart.PROMPT) else Modifier)
                            .bringIntoViewRequester(spots.getOrPut(n.id) { androidx.compose.foundation.relocation.BringIntoViewRequester() }),
                        propagateMinConstraints = true,
                    ) { androidx.compose.runtime.CompositionLocalProvider(LocalTypingBar provides bar, LocalPromptRoom provides prompt.takeIf { n.id == stretched }) { pageOf(n, false) } }
                }
            }
            // ⚠ The page just opened stays where it was left; only a turn after it goes up to the first row.
            val turned = remember { booleanArrayOf(false) }
            LaunchedEffect(nodeId) {
                // ⚠ …and only a turn that was asked for: with its node removed the page falls back to the first one and stays where it is.
                val again = turned[0] && state.editing == nodeId
                turned[0] = true
                val i = upright?.rowOf(nodeId) ?: ordered.indexOfFirst { it.id == nodeId }
                // ⚠ Turned while a person types: the page stays there when the keyboard goes.
                if (i > 0 || i == 0 && again) before[0] = -1
                if (i > 0 || (i == 0 && again && upright == null)) list.animateScrollToItem(i)
                else if (i == 0 && again) {
                    // ⭐ Both columns are one row: to the row, then to the node in it.
                    if (list.layoutInfo.visibleItemsInfo.none { it.index == 0 }) list.animateScrollToItem(0)
                    spots[nodeId]?.bringIntoView()
                }
            }
            Box(Modifier.weight(1f)) {
                androidx.compose.foundation.lazy.LazyColumn(
                    // ⚠ The height from before the keyboard, and before the line of tools: the output's picture keeps its size.
                    Modifier.tellRoom { if (room.window == 0 || keys.getBottom(phone) == 0 && bar.tools == null) room.window = it }.fillMaxSize().fadingEdges(list), state = list,
                ) {
                    if (upright != null) item(key = "columns") {
                        KeptWhileCovered()
                        androidx.compose.runtime.CompositionLocalProvider(com.abrah.nightmare.ui.LocalHalfWidth provides true) {
                            TwoColumns({ room.above = it + line.roundToPx() * 2 + 1.dp.roundToPx() }, { upright.first.forEach { inColumn(it) } }, { upright.second.forEach { inColumn(it) } })
                        }
                    }
                    (upright?.under ?: ordered).forEachIndexed { i, n ->
                        item(key = n.id) {
                            KeptWhileCovered()
                            if (i > 0 || upright != null) androidx.compose.material3.HorizontalDivider(Modifier.padding(horizontal = gutter, vertical = if (zoom.columns) line else 4.dp))
                            val size = if (upright != null && n.type == "core.output") resultSize(state.workflow.graph, n, types) else null
                            val place = remember(n.id) { ResultPlace(room) }
                            androidx.compose.runtime.CompositionLocalProvider(LocalResultSpot provides size?.let { ResultSpot(place, it) }, LocalTypingBar provides bar.takeIf { upright != null }) { pageOf(n, false) }
                        }
                    }
                }
                // ⭐ Back to the result after a run, when the list was scrolled away from it (the user, 2026-12-09).
                if (columns == null) JumpToResult(
                    list = list,
                    index = ordered.lastOrNull { com.abrah.nightmare.isLastOutput(state.workflow.graph, it.id) }
                        ?.let { n -> upright?.rowOf(n.id) ?: ordered.indexOf(n) } ?: ordered.lastIndex,
                    running = runFrame != null,
                    onJump = { before[0] = -1 },
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
                )
            }
            TypingBarLine(bar, gutter)
        } else {
        val folds = rememberPrefixFolds(inline != null && com.abrah.nightmare.ui.shortWindow(), state.workflow.graph, ordered)
        androidx.compose.runtime.CompositionLocalProvider(LocalPrefixFolds provides folds) { com.abrah.nightmare.ui.SwipeTabs(
            head = if (folds.isEmpty()) null else com.abrah.nightmare.ui.SheetHead(lead = {}, trail = { PrefixToggle(folds[ordered.getOrNull(here)?.id], Modifier.padding(end = gutter)) }),
            // ⭐⭐⭐ The SAME name the canvas box draws
            // ([com.abrah.nightmare.nodeNameOf]). It was `it.id`, and an id is
            // frozen at creation — a node added as SD 1.5 and switched to
            // FLUX.2 kept announcing itself as `sd15_generate` here while the
            // box beside it already said "FLUX.2 Image edit".
            labels = ordered.map { localizedNodeName(it, types, LocalContext.current).primary },
            // ⭐⭐ Where the main flow ends and the loose nodes begin
            // ([looseNodes]). Null when every node is in the flow, which is the
            // ordinary case and draws no rule at all.
            dividerBefore = run {
                val loose = looseNodes(state.workflow.graph)
                if (loose.isEmpty()) null
                else ordered.indexOfFirst { it.id in loose }.takeIf { it > 0 }
            },
            fillHeight = true,
            pills = columns == null || (ordered.size > 1 && !typingSideways),
            edge = if (inline != null) com.abrah.nightmare.ui.PANEL_PAD else 4.dp,
            initialPage = here,
            onPage = { i -> ordered.getOrNull(i)?.let { onInspectNode(it.id) } },
            // ⚠ weight, not fillMaxHeight: the pinned Run bar below takes its
            // height first, and the pages scroll above it.
            modifier = Modifier.weight(1f),
        ) { page ->
            ordered.getOrNull(page)?.let { pageOf(it, true) }
        } }
        }
        // ⭐⭐⭐ **Run, pinned under every page** — the user's call, 2026-09-23:
        // *"show run button persisting at bottom regardless of scroll level for
        // node view"*. ⚠ Never greyed out: Run always runs, and what is missing is
        // said the usual way, on the canvas this closes onto
        // (`HarnessViewModel.runCanvas`). ⚠ The SAME [RunButton] the canvas bar
        // draws.
        // ⭐ GitHub #110: sideways with the keyboard up, the tabs and this bar filled all the room left and the prompt
        // being typed was pushed out of sight. While typing in a short window the bar steps aside; it is back when
        // the keyboard goes.
        if (onRun != null && !typingSideways) {
            Row(
                Modifier
                    .fillMaxWidth()
                    // ⭐ [com.abrah.nightmare.ui.BottomSafe], not the nav bar alone (an iQOO 12, 2026-10-10).
                    .windowInsetsPadding(com.abrah.nightmare.ui.BottomSafe)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                RunButton(
                    busy = busy,
                    onRun = onRun,
                    onCancelRun = onCancelRun,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        }
    }
}

/**
 * ⭐ The node name's double tap opens its rename, and the same rename is a named click for TalkBack and Switch Access,
 * which send a click, never a double tap (review accessibility-and-small-screens-5). ⚠ Outside [NodeInspectorBody]:
 * blocks added in that body failed ART's verifier twice (HANDOFF).
 */
internal fun Modifier.renameOnDoubleTap(key: Any, label: String, onRename: () -> Unit): Modifier =
    pointerInput(key) { detectTapGestures(onDoubleTap = { onRename() }) }
        .semantics { onClick(label = label) { onRename(); true } }

/**
 * ⭐ The node name's field, open after a double tap on the name. ⚠ Outside [NodeInspectorBody], as [renameOnDoubleTap] is.
 * ⚠⚠ A name [CanvasState.renameNode] refuses keeps the field open with the reason under it: the sheet covers the Run bar, so
 * a refusal sent only there went unseen while the old name came back. ⭐ One another node has ([taken]) too: it closed the
 * field and nothing said why. Said on Done, cleared when the text changes.
 */
@Composable
private fun RenameField(
    nodeId: String,
    value: TextFieldValue,
    taken: Set<String>,
    onEdit: (TextFieldValue) -> Unit,
    onDone: (String) -> Unit,
) {
    val focus = remember { FocusRequester() }
    // ⚠ Requested once the field EXISTS. Asking before it is composed does nothing, and the user gets a selected field
    // with no keyboard.
    LaunchedEffect(Unit) { focus.requestFocus() }
    var refused by remember(nodeId) { mutableStateOf<Int?>(null) }
    StudioTextField(
        value = value,
        onValueChange = {
            // ⚠ The text's change, not the cursor's: a tap in the field to fix the name keeps the reason in view.
            if (it.text != value.text) refused = null
            onEdit(it)
        },
        singleLine = true,
        label = { Text(stringResource(R.string.rename_node)) },
        isError = refused != null,
        supportingText = refused?.let { why -> { Text(stringResource(why)) } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        // ⚠⚠ Commit through [onDone], never as a param write: the id is what every wire points at, so renaming the node
        // alone would disconnect the graph.
        keyboardActions = KeyboardActions(onDone = {
            val name = value.text.trim()
            refused = when {
                com.abrah.nightmare.Source.SEP in name || badNodeId(name) -> R.string.rename_node_bad
                name != nodeId && name in taken -> R.string.rename_node_taken
                else -> null
            }
            if (refused == null) onDone(value.text)
        }),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
}

/**
 * What the sheet contains — everything except the sheet.
 *
 * ⚠ Split out to be SEEN. A `ModalBottomSheet` renders into its own window, so
 * a Roborazzi capture of the screen behind it comes back without the sheet in
 * it — a golden that passes while showing none of the thing it is named for.
 * The body is ordinary layout and goldens normally.
 */
// ⚠ For `BringIntoViewRequester` (the Upscaled picture after an enlarging run).
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun NodeInspectorBody(
    nodeId: String,
    node: com.abrah.nightmare.Node,
    type: NodeType?,
    onSetParam: (node: String, name: String, value: String) -> Unit,
    /** ⚠ A tuple that means ONE thing, written as one change. [CropEditor]. */
    onSetParams: (node: String, values: Map<String, String>) -> Unit = { _, _ -> },
    /**
     * ⚠⚠ The mask's edits are TRANSFORMS, not writes — `HarnessViewModel.editMask`.
     * Defaulted to a no-op so a golden and a preview still render the sheet.
     */
    onEditMask: (node: String, (com.abrah.nightmare.MaskState) -> com.abrah.nightmare.MaskState) -> Unit =
        { _, _ -> },
    onDelete: (String) -> Unit,
    /**
     * ⭐ Rename a node. **Not a param write** -- the id is what every wire
     * points at, so this goes through `CanvasState.renameNode`, which moves
     * every wire, position, size and preview with it.
     */
    onRename: (from: String, to: String) -> Unit = { _, _ -> },
    /** ⭐ Every node's name on this canvas: a rename to one of them is refused in [RenameField]. */
    takenNames: Set<String> = emptySet(),
    /**
     * ⭐ A tap with the mask editor's Tap tool, in the PHOTO's coordinates —
     * `HarnessViewModel.tapMask`. The last argument reports back: null, or a
     * sentence to show.
     */
    onTapMask: (node: String, x: Float, y: Float, done: (String?) -> Unit) -> Unit =
        { _, _, _, done -> done(null) },
    /**
     * ⭐⭐ Open with this field focused and the keyboard up — set by a tap on
     * that prompt's box on the canvas.
     *
     * ⚠ Null for every other route in, so opening the sheet the ordinary way
     * does not throw a keyboard over it.
     */
    focusField: String? = null,
    /**
     * ⭐⭐ The sizes THIS NODE's model can actually render, for the size chips
     * on a context-key node.
     *
     * ⚠⚠ **Passed in, never read from [SelectedModel] here.** This body is what
     * the goldens render and it must stay a function of its arguments; the list
     * is also a disk scan behind a cache, which has no business inside a
     * recomposition. ⚠ Fewer than two entries draws no control — a lone chip
     * that cannot be unselected is furniture.
     */
    resolutions: List<com.abrah.nightmare.Res> = emptyList(),
    /**
     * ⭐ Choose THIS node's render size (`HarnessViewModel.setNodeResolution`).
     * **Not [onSetParam]**: a size is a third of the [ContextKey], so the pick
     * is checked against the node's model and every derived picture is
     * invalidated. ⚠⚠ Per node since the executor schedules keys instead of
     * refusing a graph with two (`docs/ARCHITECTURE.md` §4) — it used to
     * rewrite the whole graph against the TOP BAR's model, which refused every
     * size an SD 1.5 node offered while SDXL was selected.
     */
    onSetResolution: (com.abrah.nightmare.Res) -> Unit = {},
    /**
     * ⭐ Choose the output shape on a fixed-canvas family. Graph-wide for the
     * same reason as [onSetResolution], though for a different one underneath:
     * the sampler uses the ratio to place the rectangle it paints and the
     * decoder uses it to cut that rectangle out, so the two disagreeing crops
     * the wrong region of a correctly rendered picture.
     */
    onSetAspect: (String) -> Unit = {},
    /** ⭐ Whether THIS node may arm a sweep — the last-node rule. */
    canSweep: Boolean = true,
    /**
     * ⭐ Sweeps armed on the WHOLE graph ([com.abrah.nightmare.BatchParams.MAX_AXES] is per graph): a prompt batch (#137)
     * arms on the prompt node, so counting this node's alone let a third axis past the cap.
     */
    armedAxes: Int = 0,
    /** ⭐ What this node's prose is counted against — [com.abrah.nightmare.PromptTokens.budgetFor]. */
    promptBudget: com.abrah.nightmare.PromptTokens.Budget? = null,
    /** ⭐ The prompt box's hint when what it feeds reads prompts its own way (MiniMax H3's sections), else the widget's. */
    promptHint: Int? = null,
    /** ⭐ The picture model whose fixed prompt ([com.abrah.nightmare.PromptPrefix]) a Prompt node shows above its prompt. */
    prefixModel: com.abrah.nightmare.ModelSpec? = null,
    /** ⭐ What the dice rolls from ([RollToggle]), null for no dice ([com.abrah.nightmare.PromptPacks.diceFor]). */
    dice: com.abrah.nightmare.PromptPacks.Dice? = null,
    /** ⭐ The negative box's hint when what it feeds reads none (Music), else the widget's. */
    /** ⭐ No negative box at all: what this prompt feeds cannot read one ([com.abrah.nightmare.HexMossKnobs]). */
    negativeUnread: Boolean = false,
    /** ⭐ The wired Prompt node's text, part 1 in [PartPromptsNote]. */
    partMainPrompt: String = "",
    /** ⭐ What `<lora:` autocomplete offers first ([LoraSuggestions]). */
    loraHint: com.abrah.nightmare.PromptLoras.Hint? = null,
    /** ⭐ The canvas's pictures the describe button offers — [describePictures]. */
    describePictures: List<DescribePicture> = emptyList(),
    /** ⭐ The chip the describe dialog opens on — [com.abrah.nightmare.DescribeMode.defaultFor]. */
    describeDefault: com.abrah.nightmare.DescribeMode = com.abrah.nightmare.DescribeMode.DETAILED,
    /**
     * ⭐ The vision chip's mode for this prompt ([com.abrah.nightmare.DescribeMode.visionFor]); null where the vision
     * model is not offered, and no chip is drawn.
     */
    describeVision: com.abrah.nightmare.DescribeMode? = null,
    /** ⭐ Whose prompts the Enhance window shows ([EnhanceToggle]). */
    enhanceFamily: com.abrah.nightmare.vlm.PromptEnhance.Instructions = com.abrah.nightmare.vlm.PromptEnhance.Instructions.PROSE,
    /** ⭐ The picture this prompt's flow starts from or edits, which Enhance reads with the words. */
    enhancePicture: EnhancePicture? = null,
    /** ⚠ Whether a mode's model is on the phone: the tests answer for it. */
    describeReady: (com.abrah.nightmare.DescribeMode) -> Boolean = { it.ready() },
    installedModels: List<CheckpointChoice> = emptyList(),
    onSetModel: (String, String) -> Unit = { _, _ -> },
    /** ⭐ "Save as this model's defaults" for a node whose model is an import, else null ([com.abrah.nightmare.HarnessViewModel.defaultsSaver]). */
    defaultsSaver: (String) -> (() -> Unit)? = { null },
    /** The picture this node is showing, if any. */
    preview: ImageBitmap? = null,
    /** ⭐ [preview] is a sampler's picture forming ([isLiveFrame]), not a result. */
    previewLive: Boolean = false,
    onViewFullscreen: () -> Unit = {},
    /**
     * ⭐ What a before/after node RECEIVED (`image.upscale` only) — drawn
     * ABOVE [preview], which for that same node type is what it MADE. See
     * `CanvasState.beforePreviews`.
     */
    beforeImage: ImageBitmap? = null,
    /**
     * ⭐⭐ The actions on the RECEIVED picture — asked for 2026-09-22:
     * *"previews before and after with all the needed btns and views for both"*.
     *
     * ⚠ A slot rather than six more callbacks, so this body stays a function
     * of its arguments and a golden can still draw it with none.
     */
    beforeActions: @Composable () -> Unit = {},
    onViewBeforeFullscreen: () -> Unit = {},
    /** The picture a `crop` node is framing — its upstream image. */
    cropSource: ImageBitmap? = null,
    /** ⭐ The output's "before": the picture its renderer started from, and the renderer's framing of it. */
    compareWith: CompareWith? = null,
    /** ⭐ The picture wired into `reference`, if any. FLUX.2 samplers only. */
    refSource: ImageBitmap? = null,
    /** ⭐ The picture wired into `control`, if any. SD 1.5 Swap samplers only. */
    controlSource: ImageBitmap? = null,
    /** ⭐ The picture wired into an inpaint node's `mask`, if any ([rememberMaskPicture]). */
    maskWired: ImageBitmap? = null,
    /**
     * ⭐ Motion transfer's driving video: the `uri` of the Video node wired into its `control`
     * ([com.abrah.nightmare.npu.WanFunNode]), for the popup's Video tab ([DrivingVideoPanel]).
     */
    drivingVideo: String? = null,
    /** The picture an `image.mask` node is painted on — its upstream image. */
    maskSource: ImageBitmap? = null,
    /** ⭐ The picture into a Face edit node ([FaceEditControls]), by the same [CanvasState.pictureInto]. */
    faceSource: ImageBitmap? = null,
    /** ⭐ The same three actions the fullscreen viewer offers. Null hides them. */
    onSaveImage: (() -> Unit)? = null,
    /** ⭐ Hand this node's picture to another app. */
    onShareImage: () -> Unit = {},
    /** ⭐ Send this node's picture into a flow. */
    onSendImage: () -> Unit = {},
    /**
     * ⭐ The frames to loop instead of [preview], when this node made a clip.
     *
     * ⚠ Null for every other node, and null is not "no picture": the poster in
     * [preview] still draws. A clip whose frames have been evicted from
     * [com.abrah.nightmare.ClipStore] falls back to its still rather than to a
     * hole.
     */
    clip: List<androidx.compose.ui.graphics.ImageBitmap>? = null,
    /**
     * ⭐ Whether this node's Save and Share act on the CLIP.
     *
     * ⚠ The same [clipNodes] rule as [clip], and separate from it only
     * because [clip]'s frames can be evicted from `ClipStore` while the MP4 is
     * still there — a sheet falling back to the poster must still SAVE the
     * clip. ⚠⚠ Never a broader rule than [clip]'s: a node that shows a still
     * and shares a video is the bug this pair was reported for.
     */
    hasClip: Boolean = clip != null,
    /** ⭐ …and it is a 3D object: its file. */
    objectFile: String? = null,
    /**
     * ⭐ This node is an Output fed by a node that makes a file ([com.abrah.nightmare.FILE_MAKER_TYPES]): its Post-processing
     * (Upscale, Fix faces and the rest) acts on pictures only, so it is not drawn (the user's call, Saved #7156).
     */
    videoSource: Boolean = false,
    /** ⭐ …and that file is a 3D object: Post-processing holds its own switches alone ([com.abrah.nightmare.three.ObjectNode.SWITCHES]). */
    objectSource: Boolean = false,
    /** ⭐ The STAR: keep it AND flag it. [PictureActions]. */
    onStarImage: (() -> Unit)? = null,
    favourite: Boolean = false,
    onDisabledAction: ((String) -> Unit)? = null,
    onKeepImage: (() -> Unit)? = null,
    /** ⚠ Filled star when true. The action toggles, so the icon must say which way. */
    kept: Boolean = false,
    onClearOutput: (() -> Unit)? = null,
    /** ⭐ Why `auto_upscale` is locked here, or null: an output wired a clip. */
    autoUpscaleLocked: String? = null,
    /**
     * The seed that made this node's picture, or null when there is none yet.
     * ⚠ It comes from the SAMPLER upstream, not from this node. [seedFor].
     */
    seed: String? = null,
    /** ⭐ The seed's lock ([seedLock]); null when there is nothing to lock. */
    seedLock: SeedLock? = null,
    onToggleSeedLock: (SeedLock) -> Unit = {},
    onClearImage: () -> Unit = {},
    onSaveDrawing: (android.graphics.Bitmap?) -> Unit = {},
    /** ⭐ The Image node an inpaint node's Draw tab paints on; null on every other node. */
    drawSource: DrawSource? = null,
    onSaveDrawingOn: (String, android.graphics.Bitmap?) -> Unit = { _, _ -> },
    onBlankPicture: () -> Unit = {},
    /** ⭐ GitHub #107: several pictures onto this image node, the rest as new nodes ([CanvasState.placePictures]). */
    onPickPictures: ((List<String>) -> Unit)? = null,
    /** ⭐ This video node's model: Wan 2.2 (false) or Neodragon (true). */
    onSetVideoModel: (String) -> Unit = {},
    /** ⭐ Swap flow on the sampler's page, Remove input on the picture's: Default view only. */
    swapFlows: List<com.abrah.nightmare.canvas.SwapFlow>? = null,
    onSwapFlow: (com.abrah.nightmare.canvas.Recipe) -> Unit = {},
    /** ⭐⭐ Import a `.safetensors` from inside the LoRA picker; null hides Add. */
    onImportLora: (() -> Unit)? = null,
    /** ⭐⭐ Get LoRAs — opens the browser on the node's family (`docs/LORA-BROWSER.md`); null hides it. */
    onBrowseLoras: ((com.abrah.nightmare.LoraSources.Target) -> Unit)? = null,
    /** ⭐ Delete a LoRA file from the picker's ⋮; null hides it. */
    onDeleteLora: ((String) -> Unit)? = null,
    /** ⚠⚠ See [NodeInspector]'s copy — it is what re-reads `_loras`. */
    loraEpoch: Int = 0,
    /**
     * ⭐ A LoRA note's "Add to prompt": appends to the `core.prompt` node wired
     * into this sampler ([com.abrah.nightmare.LoraNotes.promptNodeOf]). Null
     * when there is none — the button is then dimmed and says why.
     */
    onAddToPrompt: ((String) -> Unit)? = null,
    /** ⭐ "Replace prompt": that node's text becomes the trigger words. Null exactly when [onAddToPrompt] is. */
    onReplacePrompt: ((String) -> Unit)? = null,
    /** ⭐⭐ Enlarge this node's picture — see [PictureActions.onUpscale]. */
    onUpscale: (() -> Unit)? = null,
    /** ⭐⭐ Why it is dimmed — see [PictureActions.upscaleDisabledReason]. */
    upscaleDisabledReason: String? = null,
    /**
     * ⭐⭐⭐ Drop the enlargement and keep what the node received —
     * `HarnessViewModel.dropEnlargement`. Null when there is no pair.
     */
    onDropEnlargement: (() -> Unit)? = null,
    /** ⭐⭐ Put this node's knobs back to their defaults — [CanvasState.resetNode]. */
    onReset: ((String) -> Unit)? = null,
    /** ⭐ The Default view's sampler Reset defaults — [CanvasState.resetSamplerDefaults]. */
    onResetDefaults: ((String) -> Unit)? = null,
    /** ⭐ A DiT edit's References row ([ReferencesRow]); null where the node has none. */
    references: List<ReferenceSlot>? = null,
    /** ⭐ Anima's two characters, once both are wired ([characterTiles]); null with one. */
    characterSlots: List<ReferenceSlot>? = null,
    /** ⭐ Why another reference cannot be added, and what to say of those there are ([ReferencesRow]). */
    referenceRoom: Pair<String?, String?>? = null,
    onAddReference: ((String, String?) -> Unit)? = null,
    onRemoveReference: ((String) -> Unit)? = null,
    /** ⭐⭐ Download the segmenter from the Tap-select row; null hides the button. */
    onInstallSegmenter: (() -> Unit)? = null,
    /** ⭐⭐ …and delete it, the other half of saying it is here. */
    onDeleteSegmenter: (() -> Unit)? = null,
    /** ⚠ Whether the segmenter weights are on the phone — read by the caller. */
    segmenterInstalled: Boolean = true,
    /**
     * ⭐⭐⭐ **The SAME row the Models tab draws** — so the download beside
     * the checkbox has a size, a progress bar and a Cancel, like every other
     * download in the app (`docs/UI.md` §8.2).
     *
     * ⚠⚠ It was a bare `TextButton` reading "Download"/"Delete", with the
     * installed state read from a `remember(vm.working)` snapshot that neither
     * install nor delete invalidates — so the button did nothing visible, showed
     * no progress, and still said the same thing afterwards. Reported from the
     * phone 2026-09-22.
     */
    segmenterRow: com.abrah.nightmare.ui.ToolRow? = null,
    onCancelSegmenter: (() -> Unit)? = null,
    /** ⭐⭐ …and the PARSER's half of the same, for Pick by name. */
    onPickMask: ((node: String, target: String, done: (String?) -> Unit) -> Unit)? = null,
    /** ⭐ The mask editor's Auto (RMBG 3.0): find the photo's subject; done(null) when the mask can take it. */
    onAutoSubject: ((node: String, done: (String?) -> Unit) -> Unit)? = null,
    /**
     * ⭐⭐ Translate a Russian/Chinese prompt into English (`docs/TRANSLATE.md`).
     * [done] gets the English, for a focused field holding its own copy. ⚠ Null
     * draws no button — a preview has no engine.
     */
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
    poseRow: com.abrah.nightmare.ui.ToolRow? = null,
    onInstallPose: (() -> Unit)? = null,
    onDeletePose: (() -> Unit)? = null,
    wholeBody: ToolHandle? = null,
    depthRow: com.abrah.nightmare.ui.ToolRow? = null,
    onInstallDepth: (() -> Unit)? = null,
    onDeleteDepth: (() -> Unit)? = null,
    cnRows: Map<String, com.abrah.nightmare.ui.ToolRow> = emptyMap(),
    onInstallControlNet: ((String) -> Unit)? = null,
    onDeleteControlNet: ((String) -> Unit)? = null,
    busy: Boolean = false,
    /** ⭐ The Output's looks: back and forward under its picture, and what its settings windows preview on ([LooksNav]). */
    looks: LooksNav? = null,
    /** ⭐ GitHub #189: the two upscale buttons as split buttons in the Output's Upscale settings; null keeps plain chips. */
    upscaleButtons: com.abrah.nightmare.ui.UpscaleButtons? = null,
    /** ⭐⭐ What made this picture — the rows for [com.abrah.nightmare.ui.ResultInfoDialog]. */
    onInfo: (() -> List<Pair<String, String>>)? = null,
    /** ⚠ For a golden only: draw the inpaint popup's tab INLINE, since a Dialog is a window a screenshot cannot reach. */
    inlinePopupTab: Int? = null,
    /** ⭐ [CanvasState.cropRequest] — open the Crop popup when it names this node. */
    cropRequest: Pair<String, Int>? = null,
    cropRequestTab: Int = 0,
    /** ⚠ False inside the top-to-bottom Nodes view, which scrolls every node as one list. */
    scrolls: Boolean = true,
    /** ⚠ False in the Nodes view: no Reset / Delete node there — the graph is where nodes go. */
    nodeActions: Boolean = true,
    /** ⭐ The page's side padding: the sheet's 20dp, or the Nodes view card's [com.abrah.nightmare.ui.PANEL_PAD]. */
    gutter: androidx.compose.ui.unit.Dp = 20.dp,
    /** ⭐ [NodeInspector]'s run frame, for the output page. */
    runFrame: RunLogState? = null,
    runFrameAspect: Float = 1f,
) {
    // ⚠ Local: an unanswered confirm is not something to persist, same as every
    // other one in the app.
    // ⚠ Null when not renaming. Keyed on the node so opening another node's
    // sheet cannot leave a half-typed name from the last one behind.
    var renaming by remember(nodeId) { mutableStateOf<TextFieldValue?>(null) }
    // ⭐⭐ Per prompt field, (original, English) from the last translate — the
    // button is an UNDO while the field still holds exactly that English, and
    // stops being one the moment the text is edited (`docs/TRANSLATE.md`).
    var translated by remember(nodeId) { mutableStateOf<Map<String, Pair<String, String>>>(emptyMap()) }
    // ⭐ A column; upright in two columns the output's picture stands beside its settings and the Prompt fills its side ([NodePagePolicy]).
    NodePage(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = gutter)
            // ⭐ Fades at an edge with more beyond it ([com.abrah.nightmare.ui.fadingEdges]), not a hard cut.
            .then(if (scrolls) rememberScrollState().let {
                Modifier.navigationBarsPadding().fadingEdges(it).verticalScrollThatStays(it, nodeId, looks?.let { l -> Triple(l.at, l.count, runFrame != null) }, looks?.asked ?: 0)
            } else Modifier)
            // ⚠ After the scroll: before it, a dead strip stood under every page.
            .padding(bottom = com.abrah.nightmare.ui.nodeFoot()),
        gap = com.abrah.nightmare.ui.nodeGap(),
    ) {
        // ⭐ Sideways in the Default view a line with the name alone is not drawn: the lit pill over the page says it (a list of every node has none, so there it stays), and on a small
        // phone it left the prompt one line. A sampler's and a picture's hold their icons, so they stay.
        // ⭐ …and a prompt's holds its Prefix, which had a line of its own there too.
        // ⚠ The result beside the rest has no pill of its own, so its name stays (the user, 2026-12-30).
        val beside = LocalPictureCap.current != null
        val prefixFold = rememberPrefixFold(node, prefixModel)
        val nameOnly = !beside && scrolls && prefixFold?.onPills != false && !nodeActions && com.abrah.nightmare.ui.shortWindow() && renaming == null && node.type != "core.image" &&
            node.type !in com.abrah.nightmare.IMAGE_SAMPLER_TYPES && node.type !in com.abrah.nightmare.VIDEO_MODEL_TYPES
        // ⚠ A FlowRow so the Default view's Swap flow sits beside the name when it fits (below).
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
        if (!nameOnly)
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            // ⭐⭐ **Double-tap the name to rename the node.**
            //
            // ⚠ A node's id is its title on the canvas, and it was fixed at
            // creation: `freeId` hands out `upscale`, `upscale2`, so a graph of
            // six nodes read as a list of TYPES rather than of steps. Asked for
            // from the phone 2026-09-11.
            //
            // ⚠⚠ The whole name is SELECTED when the field opens, so the first
            // keystroke replaces it -- renaming `clip_encode` to `prompt` should
            // not begin with deleting eleven characters. That is what the
            // `TextRange(0, length)` does.
            //
            // ⚠ DOUBLE tap, not single: the title sits above a sheet people
            // scroll, and a rename opening on a stray touch would put a keyboard
            // over the knobs they were reaching for.
            val editingName = renaming
            if (editingName == null) {
                Text(
                    // ⭐ A sampler's job in the person's language, not its generated id ("generate"); a typed name wins.
                    localizedNodeName(node, com.abrah.nightmare.NODE_TYPES, LocalContext.current).primary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = if (beside) RESULT_TITLE else 20.sp,
                    modifier = Modifier.align(Alignment.CenterVertically).renameOnDoubleTap(
                        nodeId, stringResource(R.string.rename_node_action),
                    ) { renaming = TextFieldValue(nodeId, TextRange(0, nodeId.length)) }.nameLine(),
                )
                // ⚠ The type id (`core.image`) in Advanced only: the Default view is for people who
                // never see the graph, and the id meant nothing there (the user, 2026-10-11).
                if (nodeActions) Text(
                    node.type,
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Bottom),
                )
            } else {
                RenameField(
                    nodeId, editingName, takenNames,
                    onEdit = { renaming = it },
                    onDone = { onRename(nodeId, it); renaming = null },
                )
            }
            // ⭐⭐ Swap flow and Remove input (the user's ask, 2026-10-11), on a one-sampler flow ([swapFlows] null else).
            // ⭐ Swap flow in Advanced too (the user, 2026-12-29); Remove input is the Default view's, Advanced has Delete.
            // ⚠ On the NAME's row, at its end, and down a line only when the name leaves no room
            // (the user, 2026-10-20: a line of its own under a short name was wasted height).
            PrefixToggle(prefixFold, Modifier.weight(1f).align(Alignment.CenterVertically))
            if (swapFlows != null) {
                // ⚠ Not beside the Prefix, which takes the room itself: the two shared it and the toggle stood mid-line.
                if (prefixFold == null) Spacer(Modifier.weight(1f))
                // ⭐ …and the video node of Text to video / Image to video (the user, 2026-10-30), the model kept.
                if ((node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES || node.type in com.abrah.nightmare.VIDEO_MODEL_TYPES) &&
                    swapFlows.size > 1
                ) {
                    var choosing by remember(nodeId) { mutableStateOf(false) }
                    // ⭐ An icon only, at the name's end (the user's mock, 2026-10-23).
                    HintIconButton(onClick = { choosing = true }, hint = stringResource(R.string.swap_flow)) {
                        Icon(com.abrah.nightmare.ui.SwapIcon, contentDescription = null, tint = MaterialTheme.studio.accentText)
                    }
                    if (choosing) SwapFlowDialog(swapFlows, onPick = { choosing = false; onSwapFlow(it) }, onDismiss = { choosing = false })
                }
                if (!nodeActions && node.type == "core.image") swapFlows.firstOrNull { !it.takesPicture }?.let { t2i ->
                    var confirming by remember(nodeId) { mutableStateOf(false) }
                    // ⭐ The card's ✕ (the user's mock, 2026-10-23): it asks first, so an icon is enough.
                    HintIconButton(onClick = { confirming = true }, hint = stringResource(R.string.remove_input)) {
                        Icon(Icons.Filled.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
                    }
                    if (confirming) com.abrah.nightmare.ui.StudioDialog(
                        onDismissRequest = { confirming = false },
                        title = { Text(stringResource(R.string.remove_input_title)) },
                        text = {
                            // ⚠ The picture and its mask are what the ✕ is for, and the sentence before says so.
                            val more = t2i.drops.filter { it.label != R.string.palette_node_image && it.label != R.string.inspector_mask }
                            Text(stringResource(R.string.remove_input_body) + if (more.isEmpty()) "" else " " + swapLossText(more, LocalContext.current))
                        },
                        confirmButton = {
                            StudioButton(onClick = { confirming = false; onSwapFlow(t2i.recipe) }) { Text(stringResource(R.string.remove_input)) }
                        },
                        dismissButton = { StudioOutlinedButton(onClick = { confirming = false }) { Text(stringResource(R.string.cancel)) } },
                    )
                }
            }
        }

        // ⭐⭐ The crop node's real interface. Its four params are the rectangle;
        // the number fields below stay, because they are what a workflow stores
        // and because typing an exact value is sometimes the point.
        // ⭐⭐⭐ **The checkpoint, FIRST.** The user's call, 2026-09-15 — and it
        // is the right place: which model a sampler runs decides what every knob
        // below it means (a distilled checkpoint's cfg 1.5 against a stock 7.5),
        // what sizes are reachable, and whether the graph pays for a relaunch.
        // Buried under Steps and CFG it read as one more knob.
        // ⚠⚠ No `installedModels.isNotEmpty()` gate. A sampler ALWAYS has a
        // checkpoint field: with nothing installed it shows the model the node
        // names, marked "· not installed", which is the one state where a user
        // most needs to be told something rather than shown nothing. That gate
        // is also what made the field vanish entirely on a cold start
        // ([HarnessViewModel.init]) — an empty list and "no models" were
        // indistinguishable.
        // ⚠ Whether the LoRA picker is open. Local: an unanswered popup is
        // not something to persist. ⚠⚠ Declared HERE rather than beside the
        // other knob-popup state below, because [LoraRow] is now drawn under
        // the checkpoint picker and a Kotlin local has to exist before its use.
        var pickingLoras by rememberOnPage(nodeId, "picking loras") { mutableStateOf(false) }
        // ⚠ Whether ⓘ is open. Local, keyed on the node, same as the picker.
        var showingInfo by remember(nodeId) { mutableStateOf(false) }
        // ⭐ Face edit's viewer, opened by its button AND by a tap on the picture (the user, 2026-10-21).
        var faceEditing by rememberOnPage(nodeId, "face open") { mutableStateOf(false) }
        val faceNode = node.type == com.abrah.nightmare.portrait.FaceEditNode.name
        if (node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES) {
            CheckpointPicker(
                // ⭐⭐ Derived from the TYPES, not from a hardcoded family list:
                // a checkpoint is offered here when its family has an inpaint
                // sampler at all. One source of truth: registering
                // `flux2.inpaint` (2026-10-23) lit FLUX.2 up here with nothing
                // to keep in sync.
                // ⚠ The rule this replaced spelled the exclusion as
                // "never a DiT model", which was a fact about the engine
                // hardcoded in the UI.
                // ⚠⚠ [SdSampler.canInpaint], not a copy of it: the Use dialog
                // asks the same question and the two must give one answer.
                installed = modelsListed(installedModels, node, type),
                currentId = node.params["model"].orEmpty(),
                onPick = { onSetModel(nodeId, it) },
            )
            // ⭐⭐⭐ **Directly under the checkpoint, because that is what it
            // modifies.** The user's call, 2026-09-22. It was declared in
            // [com.abrah.nightmare.SdSampler.ditWidgets] and therefore drawn
            // wherever the knob loop reached it — under CFG and the size
            // sliders, pages away from the model whose weights it patches.
            //
            // ⚠ Same reasoning the checkpoint itself was moved to the top for
            // (§above): a control belongs beside the thing it changes the
            // meaning of, not in declaration order.
            // ⚠⚠ The [Widget] stays declared — it is what a saved flow
            // stores and what [com.abrah.nightmare.SdSampler.parseLoras] reads.
            // Only the DRAWING moved; the loop skips it.
            type?.widgets?.firstOrNull { it.name == com.abrah.nightmare.SdSampler.LORAS }?.let { w ->
                LoraRow(
                    widget = w,
                    value = node.params[w.name].orEmpty(),
                    // ⭐ A Swap conversion without LoRA says so ([com.abrah.nightmare.ModelFeatures]).
                    why = w.locked ?: missingText(
                        com.abrah.nightmare.ModelCatalog.byId(node.params["model"].orEmpty()),
                        com.abrah.nightmare.ModelFeatures.LORA,
                    ),
                    onOpen = { pickingLoras = true },
                )
            }
        }
        // ⭐ The Wan video node's LoRA row: the image nodes' control and picker, at the top of its sheet
        // (the user's call, 2026-10-15). Wan 2.2 5B LoRAs only; the node says so when one does not fit.
        // ⭐⭐ The video flows' model choice (2026-10-15): Wan 2.2 by default, Neodragon for speed. ⚠ Only Neodragon goes
        // where its gate hides it (review chip-gates-1); the chooser lives outside this body ([VideoModelChooser]).
        VideoModelChooser(node, onSetVideoModel)
        H3ReferenceNote(node)
        // ⚠⚠ Called from a composable LAMBDA, as [NodeLoraPicker] and the knob list are: inline, R8 gave this lookup's
        // iterator a register the body later reads as an int, and ART's verifier rejected the whole class
        // (`tools/verify_dex.sh` on the 1.6.360 candidate, `[0x1250] ... Iterator but expected Integer`). The lambda
        // compiles as its own class. Blocks move out of this body, never in.
        val wanLoraRow: @Composable () -> Unit = {
            type?.widgets?.firstOrNull { it.name == com.abrah.nightmare.SdSampler.LORAS }?.let { w ->
                LoraRow(widget = w, value = node.params[w.name].orEmpty(), why = w.locked, onOpen = { pickingLoras = true })
            }
        }
        // ⭐ Music's Model comes first on its page, as the image nodes' checkpoint and the video nodes' model do: in the knob
        // list it sat under the LoRA row and YuE2's Cover, so it moved when YuE2 was picked (2026-12-19). Its list grows
        // with the user's imports, so it is always a dropdown (§8.6), by name as the Models tab calls each model.
        val musicModelRow: @Composable () -> Unit = {
            type?.widgets?.firstOrNull { it.name == com.abrah.nightmare.music.MusicNode.MODEL }?.let { w ->
                // ⭐ Only the models this chip runs, the node's own kept (review knob-parity-1).
                val chip = remember { com.abrah.nightmare.DeviceProbe.caps() }
                val ids = com.abrah.nightmare.music.MusicNode.modelsOffered(
                    w.options.orEmpty(), node.params[w.name] ?: w.default, chip,
                )
                val label = { id: String -> com.abrah.nightmare.music.MusicNode.modelLabel(id) }
                Chooser(
                    label = w.name.localizedKnobLabel(),
                    hint = w.localizedHint(),
                    options = ids.map(label),
                    current = label(node.params[w.name] ?: w.default.orEmpty()),
                    onPick = { picked -> onSetParam(nodeId, w.name, ids.firstOrNull { label(it) == picked } ?: picked) },
                    variesInLength = true,
                )
            }
        }
        if (node.type == com.abrah.nightmare.music.MusicNode.name) musicModelRow()
        // ⭐ Image to 3D's Model, first on its page and a dropdown, as Music's.
        if (node.type == com.abrah.nightmare.three.ObjectNode.name) type?.widgets?.firstOrNull { it.name == com.abrah.nightmare.three.ObjectNode.MODEL }?.let { w ->
            val name = com.abrah.nightmare.three.ObjectNode::modelLabel
            Chooser(
                label = w.name.localizedKnobLabel(),
                hint = null,
                options = w.options.orEmpty().map(name),
                current = name(node.params[w.name] ?: w.default),
                onPick = { picked -> w.options?.firstOrNull { name(it) == picked }?.let { onSetParam(nodeId, w.name, it) } },
                variesInLength = true,
            )
        }
        // ⭐ The Music node's too (P2, 2026-12-13): the same row and picker, ACE-Step and YuE2 LoRAs; none for
        // ACE-Music V1 Flash, which takes no LoRA ([com.abrah.nightmare.music.MusicNode.unusedKnobs]).
        if ((node.type in com.abrah.nightmare.WAN_TYPES || node.type == com.abrah.nightmare.music.MusicNode.name) &&
            !hiddenKnob(node, com.abrah.nightmare.SdSampler.LORAS)
        ) wanLoraRow()
        // ⭐ ACE-Music V1 Flash's licence credit, on the page where its music is made ([FlashCredit]).
        val flashCreditRow: @Composable () -> Unit = { FlashCredit() }
        if (node.type == com.abrah.nightmare.music.MusicNode.name &&
            com.abrah.nightmare.music.MusicNode.isFlash(node.params[com.abrah.nightmare.music.MusicNode.MODEL])
        ) flashCreditRow()
        // ⭐ P4: YuE2's Cover, a song to sing your words to; a lambda for the reason above (ART's verifier).
        val songRow: @Composable () -> Unit = {
            SongPicker(
                current = node.params[com.abrah.nightmare.music.MusicNode.COVER].orEmpty(),
                onPicked = { uri -> onSetParam(nodeId, com.abrah.nightmare.music.MusicNode.COVER, uri) },
                onClear = { onSetParam(nodeId, com.abrah.nightmare.music.MusicNode.COVER, "") },
            )
        }
        if (node.type == com.abrah.nightmare.music.MusicNode.name &&
            com.abrah.nightmare.music.MusicNode.showsCover(node.params, com.abrah.nightmare.DeviceProbe.caps())
        ) songRow()

        val canSweepHere = canSweep
        // ⭐ An SD sampler edits its crop (and, on inpaint, its mask) in a popup,
        // and has no crop lock. ⚠ Image-to-image too since 2026-09-17, the user's
        // call: "i2i should have crop window similar to inpaint, without the lock".
        // ⭐ …and both Wan nodes since 2026-10-15 (the user's call): Motion transfer has two
        // pictures (the reference and the driving video), and the two Wan nodes stay alike.
        val popup = node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES || node.type in com.abrah.nightmare.WAN_TYPES
        val padRule = com.abrah.nightmare.padRuleOf(node)
        // ⚠⚠ No crop lock anywhere now: the video node was the last to draw
        // one, and it went at the user's call, 2026-09-27 — like the popup
        // croppers, it is framed and then left alone. A saved flow's
        // `crop_locked=true` is ignored rather than honoured.
        val cropLocked = false
        // ⭐⭐ The framing and the painting as PANELS, drawn inline on every node
        // but an inpaint one — which shows them as two small previews that open
        // one popup ([InpaintEditors]). The user's call, 2026-09-17: two
        // picture-sized editors stacked in a scrolling sheet fought the sheet
        // for every drag, and a Dialog is its own window with no sheet under it.

        // ⭐⭐ **The render size, as ONE control where the node carries two
        // params.** `width` and `height` stay separate params -- that is what a
        // saved workflow stores and what `backendContextKey` reads -- but they
        // are never two knobs to a person: nobody wants 768 wide and 512 tall
        // as independent choices, because only the PAIRS a patch file exists
        // for can be rendered at all.
        //
        // ⚠⚠ Chips of the reachable sizes, never number fields. A typed 640
        // has no `640.patch`, and `BackendProcess.start` would refuse the launch
        // -- correctly, but only after the user had already committed to it.
        val sizeKnob = type?.widgets.orEmpty()
            .count { it.contextKey && (it.name == "width" || it.name == "height") } == 2
        // ⭐⭐ ONE composable, drawn in the sheet AND at the top of the crop
        // popup (asked for 2026-09-17) — two copies of the size control would
        // stop agreeing the first time one of them learned something.
        // ⭐⭐⭐ **A DiT sampler's size, in the SAME slot and the same two
        // controls every other family gets.** Reported 2026-09-19: the Flux node
        // "doesn't maintain an ounce of consistency" with the SD ones, and this
        // was the loudest part of it — `sizeKnob` above asks for two
        // [Widget.contextKey] size widgets, which a DiT node deliberately does
        // not have (its size costs no relaunch), so it fell through every branch
        // here and its width and height turned up as two raw sliders loose in
        // the knob list at the bottom of the sheet.
        //
        // ⚠⚠ **A DiT size is not an ASPECT and the two must not be merged
        // however alike they read.** An aspect chip on SDXL crops a frozen
        // 1024² canvas and changes no dimension; these sliders CHOOSE the width
        // and height the engine renders. Same subject, two mechanisms — which
        // is why this calls [onSetResolution] (a size) and never [onSetAspect]
        // (a crop).
        //
        // ⭐⭐⭐ **Two free sliders, upstream's control**
        // (`local-dream/.../AdvancedSettingsDialog.kt`), the user's call
        // 2026-09-21. ⚠⚠ They replaced a Shape chooser over a table of
        // hand-picked pairs, and the table is what the report was about: at
        // `4:3` it could offer only 1024x768 or 2048x1536, so 1280x960 — legal
        // on this engine, legal upstream — was unreachable, and a person after
        // an ordinary 4:3 picture was pushed to 2048x1536. A table of pairs
        // cannot cover a 64-px grid; two sliders are the grid.
        //
        // ⚠ The table only existed because [ModelCatalog.DIT_STEP] was wrongly
        // believed to be 256, where `4:3` and `3:2` really do collide. At 64
        // they do not, and the reasoning the table rested on went with it.
        val ditSpec = com.abrah.nightmare.ModelCatalog.byId(node.params["model"].orEmpty())
            ?.takeIf { it.isDit && node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }
        val ditPanel: @Composable () -> Unit = ditPanel@{
            val spec = ditSpec ?: return@ditPanel
            // ⭐ A [com.abrah.nightmare.ModelSpec.fixedSizes] model renders only its list, so it
            // gets the resolution dropdown every listed-size model has, not the free sliders.
            if (spec.fixedSizes) {
                val cur = com.abrah.nightmare.Res(
                    node.params["width"]?.toIntOrNull() ?: spec.native.width,
                    node.params["height"]?.toIntOrNull() ?: spec.native.height,
                )
                Chooser(
                    label = stringResource(R.string.resolution),
                    hint = null,
                    note = stringResource(R.string.hint_fixed_sizes),
                    options = spec.resolutions.map { it.toString() },
                    current = com.abrah.nightmare.ModelCatalog.keptSize(spec, cur.width, cur.height).toString(),
                    onPick = { l -> com.abrah.nightmare.Res.fromLabel(l)?.let(onSetResolution) },
                    variesInLength = true,
                )
                return@ditPanel
            }
            val widthW = type?.widgets?.firstOrNull { it.name == "width" } ?: return@ditPanel
            val heightW = type?.widgets?.firstOrNull { it.name == "height" } ?: return@ditPanel
            val cur = com.abrah.nightmare.Res(
                node.params["width"]?.toIntOrNull() ?: spec.native.width,
                node.params["height"]?.toIntOrNull() ?: spec.native.height,
            )
            // ⚠⚠ The value under the finger, held here until the finger lifts —
            // see [SliderRow]'s `onCommit`. ⚠ Keyed on `cur` as well as the node,
            // so it drops itself the moment the committed size lands (and when
            // anything else moves it, such as dropping a photo in).
            var draft by remember(nodeId, cur) { mutableStateOf<com.abrah.nightmare.Res?>(null) }
            val shown = draft ?: cur
            // ⭐ Shape, a SHORTCUT above the sliders (the user's call, 2026-10-17, for a tester's 5:3 and
            // 9:7): a ratio moves both to the nearest grid size at about this area ([ModelCatalog.ditFit],
            // Match picture's arithmetic, not a table of pairs). The sliders stay the size control, so a
            // size no ratio names shows none chosen.
            val ratios = com.abrah.nightmare.ModelCatalog.ASPECTS
            Chooser(
                label = "aspect".localizedKnobLabel(),
                hint = stringResource(R.string.hint_dit_shape),
                options = ratios,
                current = com.abrah.nightmare.ModelCatalog.ratioOf(shown).orEmpty(),
                onPick = { r ->
                    com.abrah.nightmare.ModelCatalog.ratioValue(r)?.let { a ->
                        val most = com.abrah.nightmare.ModelCatalog.shapeMost(node.params["model"].orEmpty(), shown, com.abrah.nightmare.ModelCatalog.editMaxPixels(node))
                        onSetResolution(com.abrah.nightmare.ModelCatalog.ditFit(a, shown, most))
                    }
                },
            )
            // ⚠ One commit for the pair, not one per slider: [onSetResolution]
            // takes a [com.abrah.nightmare.Res] and a half-applied size is not a
            // thing the graph should ever hold.
            val commit = { draft?.let(onSetResolution); draft = null }
            SliderRow(
                widthW, shown.width.toString(),
                onSet = { v -> v.toIntOrNull()?.let { draft = shown.copy(width = it) } },
                onCommit = commit,
            )
            SliderRow(
                heightW, shown.height.toString(),
                onSet = { v -> v.toIntOrNull()?.let { draft = shown.copy(height = it) } },
                onCommit = commit,
            )
        }
        // ⭐⭐ The Wan video node's size: [ditPanel]'s two sliders (GitHub #23, the user's call
        // 2026-10-14), one commit per lift through [onSetParams] so the pair lands as ONE revision.
        // ⚠ Kept within Wan's area by [WanVideoNode.fitArea]: the side NOT under the finger gives way,
        // so a drag never lands on a size the node would refuse.
        val wanPanel: @Composable () -> Unit = wanPanel@{
            val wan = com.abrah.nightmare.npu.WanVideoNode
            if (node.type !in com.abrah.nightmare.WAN_TYPES) return@wanPanel
            val widthW = type?.widgets?.firstOrNull { it.name == "width" } ?: return@wanPanel
            val heightW = type?.widgets?.firstOrNull { it.name == "height" } ?: return@wanPanel
            // ⭐ This node's own grid and area (the 14B: 16 px, 1280x720; the 5B's: 32 px, 1280x704).
            val sizeProf = wan.profileOf(node.type, wan.deviceArch())
            val cur = type?.framesTo(node) ?: wan.framesTo(node)
            var draft by remember(nodeId, cur) { mutableStateOf<Pair<Int, Int>?>(null) }
            val shown = draft ?: cur
            val commit = {
                draft?.let { (w, h) -> onSetParams(nodeId, mapOf("width" to "$w", "height" to "$h")) }
                draft = null
            }
            SliderRow(
                widthW, shown.first.toString(),
                onSet = { v -> v.toIntOrNull()?.let { draft = wan.fitArea(it, shown.second, widthMoved = true, sizeProf) } },
                onCommit = commit,
            )
            SliderRow(
                heightW, shown.second.toString(),
                onSet = { v -> v.toIntOrNull()?.let { draft = wan.fitArea(shown.first, it, widthMoved = false, sizeProf) } },
                onCommit = commit,
            )
            // ⭐ A size x length the phone probably cannot hold, said BEFORE the run, with the length that fits
            // (a tester's 928x928 for 5 s on an 8 Gen 3, 2026-10-16). WARNED, never refused: the user's call.
            // ⚠ The picker's LoRAs only: the prompt's tags are on another node, and the run log counts them.
            val caps = remember { com.abrah.nightmare.DeviceProbe.caps() }
            if (caps.known && type != null) {
                val p = type.effectiveParams(node)
                // ⚠ One PASS: Motion transfer makes a long window as parts ([com.abrah.nightmare.npu.WanVideoNode.passFrames]).
                val frames = wan.passFrames(node, p)
                val loras = if (node.type == com.abrah.nightmare.npu.WanFunNode.name) 0
                    else com.abrah.nightmare.LoraSpec.parse(p[com.abrah.nightmare.SdSampler.LORAS]).size
                val size = "${shown.first}x${shown.second}"
                val prof = wan.profileOf(node.type, if (caps.known) caps.arch else 0)
                // ⭐ …at the budget this phone has learned for the model, which the run gets too.
                val learned = if (prof.sound) null else com.abrah.nightmare.DeviceProbe.ownDitMapCap(wan.specOf(node)?.id)
                if (!wan.fitsPhone(shown.first, shown.second, frames, loras, caps.ramBytes, caps.arch, prof, learned)) {
                    // ⭐ MiniMax H3 in its own lengths ([com.abrah.nightmare.npu.H3Node.LENGTHS]), Wan in whole seconds.
                    val h3 = com.abrah.nightmare.npu.H3Node
                    val fit = if (prof.sound) h3.lengthThatFits(shown.first, shown.second, caps.ramBytes, caps.arch)
                        else wan.secondsThatFit(shown.first, shown.second, loras, caps.ramBytes, caps.arch, prof, learned).takeIf { it > 0 }?.toString()
                    val now = if (prof.sound) h3.label(frames) else (frames / prof.fps).toString()
                    Text(
                        if (fit != null) stringResource(R.string.wan_too_big_seconds, size, now, fit)
                        else stringResource(R.string.wan_too_big_any, size),
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            // ⭐ Following its picture (Text to video (14B)): the sliders set how many pixels, the picture the shape.
            val follows = node.params[com.abrah.nightmare.npu.WanVideoNode.FOLLOW_PICTURE] == "true"
            if (follows) Text(
                stringResource(R.string.wan_follow_picture),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // ⭐ A picture of another shape is cropped to the clip's: say so, and offer its shape in one tap
            // (GitHub #25, the user's pick 2026-10-15). Gone once they match.
            cropSource?.takeIf { !follows && wan.shapeDiffers(it.width, it.height, shown.first, shown.second) }?.let { src ->
                val (mw, mh) = wan.matchPicture(src.width, src.height, shown, sizeProf)
                NoteWithButton(
                    stringResource(R.string.wan_shape_differs, "${src.width}x${src.height}", "${shown.first}x${shown.second}"),
                    stringResource(R.string.wan_match_picture, "${mw}x$mh"),
                ) { onSetParams(nodeId, mapOf("width" to "$mw", "height" to "$mh")) }
            }
        }
        val sizePanel: @Composable () -> Unit = {
            ditPanel()
            wanPanel()
            if (sizeKnob && resolutions.size > 1) {
                val current = com.abrah.nightmare.Res(
                    node.params["width"]?.toIntOrNull() ?: 0,
                    node.params["height"]?.toIntOrNull() ?: 0,
                ).toString()
                // ⚠ [Chooser] owns the chips-or-dropdown rule — and a list whose
                // length is the CHECKPOINT's is always a dropdown there.
                Chooser(
                    label = stringResource(R.string.resolution),
                    hint = null,
                    note = stringResource(R.string.resolution_reloads),
                    options = resolutions.map { it.toString() },
                    current = current,
                    onPick = { l -> com.abrah.nightmare.Res.fromLabel(l)?.let(onSetResolution) },
                    variesInLength = true,
                )
            }
            // ⭐ The ASPECT, in the same place — it is the size control of a
            // fixed-canvas family, which has one resolution and so draws none.
            type?.widgets.orEmpty().firstOrNull { it.name == "aspect" }?.let { w ->
                Chooser(
                    label = w.name.localizedKnobLabel(),
                    hint = w.localizedHint(),
                    options = w.options.orEmpty(),
                    current = node.params[w.name] ?: w.default.orEmpty(),
                    // ⚠⚠ Graph-wide on a SAMPLER only ([onSetAspect]); a crop
                    // node's `aspect` is its own frame shape, its own vocabulary.
                    onPick = {
                        if (node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES) onSetAspect(it)
                        else onSetParam(nodeId, w.name, it)
                    },
                )
            }
        }
        // ⭐⭐⭐ The REFERENCE's region — a different job to the crop above,
        // and the comment is here because the two look alike on screen.
        //
        // The crop FRAMES the base into the output canvas: it is locked to the
        // render's shape, it can pad, and what falls outside is discarded.
        // This one only chooses WHICH PART of the reference to send, and the
        // region travels at its own aspect ratio — so no `aspect`, no padding,
        // and `PadRule.NEVER`. Fitting a reference to the canvas is exactly
        // what FLUX.2's reference-token scheme exists to avoid
        // (`docs/MODELS.md` §9).
        val refPanelOf: @Composable (ImageBitmap?, String) -> Unit = refPanel@{ source, port ->
            val src = source ?: return@refPanel
            val snapRefNode = (type as? com.abrah.nightmare.SdSampler)?.let { com.abrah.nightmare.SnapRef.takes(it.family, it.inpaint) } == true
            // ⭐⭐⭐ **The reference's OWN size, first** — the slot the Crop tab
            // uses for Shape + Resolution, filled by a control of this picture's
            // own ([SdSampler.REF_MAX]).
            //
            // ⚠⚠⚠ It must NOT be the output resolution, and for one build it
            // was: 1.5.518 drew [sizePanel] here on the reasoning that the canvas
            // is the only thing deciding a reference's cost (true) and therefore
            // the only honest size control for it (false). Both tabs then wrote
            // the same `width`/`height`, so moving one moved the other. Reported
            // the same day: *"dont share same resolution dropdown. have base
            // image res. and reference img res so i can test, for example, 1024
            // base img and 512 reference"*.
            //
            // ⚠⚠ What it controls is DETAIL, never memory — the hint says so,
            // and the warning below states the cost the canvas really does set.
            type?.widgets.orEmpty()
                .firstOrNull { it.name == com.abrah.nightmare.SdSampler.REF_MAX }
                // ⭐ Not on Anima: SnapRef reads every reference at one size ([com.abrah.nightmare.SnapRef]).
                ?.takeIf { popup && !snapRefNode }
                ?.let { w ->
                    Chooser(
                        label = stringResource(R.string.inspector_reference_size),
                        // ⭐ What the reference is, too: the window has no other place for its (i).
                        hint = listOfNotNull(w.localizedHint(), stringResource(R.string.inspector_reference_hint)).joinToString("\n\n"),
                        options = w.options.orEmpty(),
                        current = node.params[w.name] ?: w.default.orEmpty(),
                        onPick = { onSetParam(nodeId, w.name, it) },
                        variesInLength = true,
                    )
                }
            if (!popup || snapRefNode) com.abrah.nightmare.ui.NameWithInfo(
                stringResource(R.string.inspector_reference), stringResource(R.string.inspector_reference_hint),
                Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall,
            )
            // ⭐⭐⭐ **The one combination that quietly does nothing.**
            //
            // ⚠⚠ With a reference wired AND denoise below 1, the base is
            // both the init latent and reference #1: it is told to stay where
            // it is while the noised init has little room to move, and the
            // render comes back as the input. Reported from the phone twice,
            // and it is why FLUX.2 nodes are now born at 1.0
            // ([SdSampler.defaultDenoise]).
            //
            // ⚠ Said, not enforced. Klein img2img at 0.65 with NO reference
            // works and looks good (measured), so the knob stays free and the
            // warning is scoped to the combination that misbehaves — it appears
            // only while both conditions hold and vanishes when either changes.
            // ⚠ The EFFECTIVE value, not the raw param: a node that has never
            // had denoise touched carries none, and reading null as "fine" would
            // hide the warning on exactly the nodes most likely to need it.
            val refDenoise = node.params["denoise"]?.toFloatOrNull()
                ?: type?.widgets.orEmpty()
                    .firstOrNull { it.name == "denoise" }?.default?.toFloatOrNull()
            if (refDenoise != null && refDenoise < 1f && !snapRefNode) {
                Text(
                    stringResource(R.string.inspector_reference_denoise_warning, refDenoise),
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            CropEditor(
                source = src,
                rect = portCropRectOf(node, port),
                // ⚠ ONE write per gesture, for the reason the crop above says:
                // four separate writes per pointer event is what crashed the
                // app mid-drag.
                onChange = { r -> onSetParams(nodeId, r.asPortParams(port)) },
                interactive = true,
                outW = src.width,
                // ⚠⚠ The REFERENCE's OWN aspect, so the region is a zoom into
                // it rather than a reshape of it, and `CropEditor` never has to
                // pad. Its `aspect` is not nullable and a free-form rect is not
                // a mode it has — this is the shape that needs no padding and
                // keeps the promise the panel's text makes.
                aspect = src.width.toFloat() / src.height.coerceAtLeast(1),
                pad = null,
                rule = com.abrah.nightmare.PadRule.NEVER,
            )
            // ⚠ The SAME footer the crop draws, saying the same two gestures
            // — two editors that look alike and read differently is the report
            // this panel is answering.
            Text(
                stringResource(R.string.crop_gestures),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // ⚠ No note here on what a reference costs at this output size (review strings-1, the owner's call
            // 2026-12-24): it was an upfront warning, false below v79 where the backend caps a reference at about
            // 0.5 MP. A run that is killed gets the crash dialog, which names the model and the size.
        }
        val cropPanel: @Composable () -> Unit = { SideBySide(12.dp, stacked = false, split = popup && cropSource != null) {
            // ⭐ The size first, in the crop window too — the frame's shape is
            // decided by it, so it is changed where the frame is.
            // ⚠⚠ Only when the popup is actually the one drawing this: a
            // txt2img sampler has `popup = true` (every IMAGE_SAMPLER_TYPES node
            // does) but no `cropSource`, so it never opens the popup and falls
            // into the inline `cropPanel()` call below instead — which used to
            // draw this SAME size control a second time, stacked under the one
            // `sizePanel()` already drew unconditionally above. Reported
            // 2026-09-18: "generate node shows 2 aspect ratio / resolution".
            if (popup && cropSource != null) sizePanel()
            cropSource?.let { src ->
                val (outW, outH) = framingOutSize(node, type)
                // ⭐⭐ A TITLE over each editor. Reported 2026-09-15: with framing and
                // painting both on one node, two picture-sized controls sat one
                // above the other with nothing saying which was which.
                // ⚠ Not in the popup: its tab already says Crop. ⚠ The video
                // node's crop LOCK went 2026-09-27 (the user's call); the title stays.
                if (!popup) Text(stringResource(R.string.crop), style = MaterialTheme.typography.titleSmall)
                CropEditor(
                    modifier = Modifier.sideFrame(),
                    source = src,
                    rect = cropRectOf(node),
                    // ⚠⚠ ONE write per gesture, not four. Setting the params
                    // individually ran the canvas-update-and-autosave path four
                    // times per pointer event, and the concurrent saves that came
                    // out of that are what crashed the app mid-drag.
                    // ⚠ A locked crop ignores the gesture entirely. Disabling the
                    // WRITE rather than the view keeps the picture visible — the
                    // framing is still the thing you look at while painting.
                    onChange = { r ->
                        if (!cropLocked) onSetParams(nodeId, r.asParams().toMap())
                    },
                    // ⚠ …and takes no gesture, so a drag over the frame scrolls the sheet.
                    interactive = !cropLocked,
                    outW = outW,
                    aspect = cropAspect(node, src.width, src.height, type),
                    // ⚠ The fill the node will RENDER — black, blurred or green.
                    pad = if (padRule.hidesPadChoice) null
                    else node.params[CropNode.PAD]
                        ?: type?.widgets?.firstOrNull { it.name == CropNode.PAD }?.default,
                    rule = padRule,
                )
                // ⭐⭐ The photo is too small for what is being asked of it, said
                // plainly. This is the ONE state where bars appear, and a user who
                // has not been told will read them as a bug in the cropper rather
                // than as the honest answer to "this picture has fewer pixels than
                // the pipeline needs".
                // ⚠ Only under that rule: an image-to-image node never pads, and on
                // an inpaint node bars are a choice (outpaint), not a shortfall.
                if (padRule == com.abrah.nightmare.PadRule.WHEN_TOO_SMALL &&
                    CropGeometry.needsPadding(src.width, src.height, outW, outH)
                ) {
                    Text(
                        stringResource(R.string.inspector_picture_too_small, src.width, src.height, outW, outH),
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    if (cropLocked) {
                        if (outW > 0) stringResource(R.string.inspector_crop_locked_out, outW, outH)
                        else stringResource(R.string.inspector_crop_locked)
                    } else if (outW > 0) stringResource(R.string.inspector_crop_gestures_out, outW, outH)
                    else stringResource(R.string.inspector_crop_gestures_frame),
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // ⭐⭐ *Allow padding* — FLUX.2 edit only ([SdSampler.ALLOW_PAD]),
                // ABOVE the Pad choice it unlocks. ⚠ The SAME [BoolKnobRow] every
                // bool draws. ⚠⚠ Unticked with the frame hanging off the photo,
                // the frame is put back over the WHOLE photo at once: otherwise
                // the node would keep rendering bars the window no longer allows.
                if (popup) {
                    type?.widgets?.firstOrNull { it.name == com.abrah.nightmare.SdSampler.ALLOW_PAD }?.let { w ->
                        BoolKnobRow(
                            label = stringResource(R.string.inspector_allow_padding),
                            hint = w.localizedHint(),
                            checked = (node.params[w.name] ?: w.default).equals("true", ignoreCase = true),
                            onChange = { v ->
                                val r = cropRectOf(node)
                                val off = com.abrah.nightmare.CropGeometry.photoInFrame(r.x, r.y, r.w, r.h) != null
                                val reframe = if (!v && off && outW > 0 && outH > 0) {
                                    wholePhotoFraming(
                                        src.width, src.height, outW.toFloat() / outH,
                                        com.abrah.nightmare.PadRule.NEVER,
                                    ).asParams().toMap()
                                } else emptyMap()
                                onSetParams(nodeId, mapOf(w.name to v.toString()) + reframe)
                            },
                        )
                    }
                }
                if (popup && !padRule.hidesPadChoice) {
                    type?.widgets?.firstOrNull { it.name == CropNode.PAD }?.let { w ->
                        ChoiceRow(
                            label = w.name.localizedKnobLabel(),
                            hint = w.localizedHint(),
                            options = w.options.orEmpty(),
                            current = node.params[w.name] ?: w.default.orEmpty(),
                            onPick = { onSetParam(nodeId, w.name, it) },
                        )
                    }
                }
                // ⭐⭐ Enable auto crop, in the crop window it replaces — the
                // user's call, 2026-09-23. ⚠ The SAME row every bool knob draws
                // ([BoolKnobRow]), not a second hand-rolled checkbox.
                if (popup) {
                    type?.widgets?.firstOrNull { it.name == com.abrah.nightmare.SdSampler.AUTO_CROP }?.let { w ->
                        BoolKnobRow(
                            label = stringResource(R.string.inspector_enable_auto_crop),
                            hint = w.localizedHint(),
                            checked = (node.params[w.name] ?: w.default).equals("true", ignoreCase = true),
                            onChange = { v -> onSetParam(nodeId, w.name, v.toString()) },
                        )
                    }
                }
            }
        } }
        val maskPanel: @Composable () -> Unit = {
            // ⭐⭐ The mask node's real interface.
            maskSource?.let { raw ->
                if (!popup) Text(stringResource(R.string.inspector_mask), style = MaterialTheme.typography.titleSmall)
                // ⭐⭐⭐ **Painted on the FRAMED picture, and it follows the crop.**
                //
                // Asked for 2026-09-15: *"mask should track the crop and update
                // instantly when crop changes."* The node rasterises a painting at
                // the SOURCE's size and puts it through the same framing the picture
                // gets ([SdSampler.run]), so the strokes follow the subject — and
                // the editor shows the view the model will see.
                //
                // ⚠⚠⚠ Which means the picture below and the coordinates the strokes
                // are stored in are DIFFERENT SPACES, and [MaskFraming] is the only
                // thing that reconciles them. Showing the framed picture without it
                // made the sampler apply the crop to the mask a SECOND time: the
                // repaint landed the frame's own offset further down the photo, and
                // it still rendered (2026-09-16).
                //
                // ⚠ ONE decision about which space this is — `frame` and the picture
                // are computed from it together, never tested for separately.
                //
                // ⚠ `remember` on the rect as well as the picture: re-framing must
                // re-cut this immediately, and re-cutting on every recomposition
                // would run a bitmap draw on every frame of an unrelated gesture.
                val rect = cropRectOf(node)
                val framed = node.type in com.abrah.nightmare.INPAINT_TYPES
                val (src, frame) = if (!framed) raw to CropRect.WHOLE else {
                    val outSize = framingOutSize(node, type)
                    val fill = effectivePad(node, type)
                    // ⚠ OFF the main thread: a full-resolution re-cut on the UI thread at every crop change.
                    // ⚠ The photo itself for the frame or two before the first cut lands.
                    maskViewOf(raw, rememberOffMain(node.id, "mask source", raw, rect, outSize, fill, keep = true) {
                        val (outW, outH) = outSize
                        CropNode.render(
                            raw.asAndroidBitmap(),
                            rect.x, rect.y, rect.w, rect.h,
                            outW, outH,
                            fill,
                        ).first.asImageBitmap() to rect
                    })
                }
                MaskToolbar(
                    nodeId = nodeId,
                    node = node,
                    source = src,
                    photo = raw,
                    frame = frame,
                    // ⭐ OUTPAINT padding, locked and drawn blue — the same test
                    // the sampler masks it by ([com.abrah.nightmare.CropGeometry.photoInFrame]).
                    padding = if (padRule == com.abrah.nightmare.PadRule.OUTPAINT) {
                        com.abrah.nightmare.CropGeometry.photoInFrame(frame.x, frame.y, frame.w, frame.h)
                    } else null,
                    maskWired = maskWired,
                    onEditMask = onEditMask,
                    onTapMask = onTapMask,
                    type = type,
                    onSetParam = { k, v -> onSetParam(nodeId, k, v) },
                    segmenterInstalled = segmenterInstalled,
                    segmenterRow = segmenterRow,
                    onCancelSegmenter = onCancelSegmenter,
                    onPickMask = onPickMask,
                    onAutoSubject = onAutoSubject,
                    parserInstalled = parserInstalled,
                    parserRow = parserRow,
                    onInstallParser = onInstallParser,
                    onDeleteParser = onDeleteParser,
                    onCancelParser = onCancelParser,
                    busy = busy,
                    onInstallSegmenter = onInstallSegmenter,
                    onDeleteSegmenter = onDeleteSegmenter,
                )
            }
        }
        // ⭐⭐ ABOVE the crop and mask (asked for 2026-09-17): the size decides
        // the shape of both, so it is chosen before them, not scrolled past.
        sizePanel()

        // ⭐⭐⭐ **ONE editor mechanism for every picture on the node.**
        //
        // ⚠⚠ Reported from the phone 2026-09-20: *"why doesnt inpaint node
        // have consistency for base and reference img, both should have
        // consistent cropper windows with their respective names and knobs for
        // size"*. It was the N−1-of-N rule again (`docs/ARCHITECTURE.md`
        // §5.6) — the base's crop and mask went behind a titled thumbnail into
        // a tabbed popup, and the reference, which is the same gesture on the
        // same [CropEditor], was drawn loose in the sheet with no thumbnail, no
        // tab and no size control. On a FLUX.2 image-to-image node the two sat
        // one above the other with an empty half-row between them, because
        // `paints = false` left the Mask tile's slot spare — which is exactly
        // where the Reference tile belongs.
        // ⭐⭐ SD 1.5 Swap: the ControlNet picture is a tile of its own, present
        // whether or not anything is picked yet — it is where one gets picked.
        // ⚠⚠ By FAMILY, not by type name: it was `== SD15_SWAP.name`, which left the
        // Swap INPAINT node with no ControlNet tile — a picture wired into its
        // `control` port was silently ignored (ControlNet stayed `none`), reported
        // from the phone 2026-09-30.
        val swapFamily = (type as? com.abrah.nightmare.SdSampler)?.family
        // ⭐ ControlNet and IP-Adapter on both Swap families (SDXL: backends 023, 024).
        val ipSwap = swapFamily == com.abrah.nightmare.Family.SD15_SWAP || swapFamily == com.abrah.nightmare.Family.SDXL_SWAP
        // ⭐ …and the ControlNet tile on Anima ([com.abrah.nightmare.AnimaControl]), the same panel.
        val swap = com.abrah.nightmare.SdSampler.hasControlNet(node.type)
        val controlHint = if (swap) {
            rememberControlHint(
                node, type, controlSource, cropSource,
                poseRow?.installed == true, depthRow?.installed == true,
                wholeBody?.row?.installed == true,
                LocalPerson.current,
            )
        } else null
        // ⭐ "Empty" = switched off or no picture to read: a + rather than grey.
        // ⚠ A type this family does not read is off too: the run ignores it ([com.abrah.nightmare.AnimaControl.kind]).
        val cnOff = node.params[com.abrah.nightmare.SdSampler.CONTROLNET].orEmpty() !in com.abrah.nightmare.SwapInputs.kindsFor(swapFamily)
        val controlEmpty = cnOff || (controlSource == null && cropSource == null &&
            node.params[com.abrah.nightmare.SdSampler.CONTROL_IMAGE].isNullOrBlank())
        // ⭐⭐ What this conversion kept ([com.abrah.nightmare.ModelFeatures]): a dropped
        // feature's tile stays where it is, dimmed, and opens on the reason (the
        // user's call, 2026-10-07) — the node's shape never changes with the model.
        val nodeSpec = com.abrah.nightmare.ModelCatalog.byId(node.params["model"].orEmpty())
        val cnMissing = missingText(nodeSpec, com.abrah.nightmare.ModelFeatures.CONTROLNET)
        val ipMissing = missingText(nodeSpec, com.abrah.nightmare.ModelFeatures.IP_ADAPTER)
        val controlTile = if (!swap) null else EditorTile(
            androidx.compose.ui.res.stringResource(com.abrah.nightmare.R.string.cn_label),
            // ⚠ Pose in Inpaint: the photo, whose skeleton is in the mask's window.
            if (com.abrah.nightmare.AnimaPose.on(node)) cropSource else controlHint?.kept,
            empty = controlEmpty,
            waits = controlHint?.missing != null,
            unavailable = cnMissing,
        ) {
            ControlNetPanel(
                node, type, controlSource, cropSource, controlHint,
                poseRow = poseRow, busy = busy,
                onInstallPose = onInstallPose, onCancelPose = onCancelParser, onDeletePose = onDeletePose,
                wholeBody = wholeBody,
                depthRow = depthRow, onInstallDepth = onInstallDepth, onDeleteDepth = onDeleteDepth,
                cnRows = cnRows, onInstallControlNet = onInstallControlNet, onDeleteControlNet = onDeleteControlNet,
                onSetParams = { onSetParams(nodeId, it) },
            ) { k, v -> onSetParam(nodeId, k, v) }
        }
        // ⭐⭐ …and its IP-Adapter tile: the square the encoder will read, present
        // whether or not a reference is chosen yet — it is where one gets picked.
        val ipSquare = if (ipSwap) rememberIpSquare(node, type, refSource) else null
        val ipEmpty = node.params[com.abrah.nightmare.SdSampler.IP_ADAPTER] == com.abrah.nightmare.IpAdapter.NONE ||
            (refSource == null && node.params[com.abrah.nightmare.SdSampler.IP_IMAGE].isNullOrBlank())
        val ipTile = if (!ipSwap) null else EditorTile(
            androidx.compose.ui.res.stringResource(com.abrah.nightmare.R.string.ip_label), ipSquare,
            empty = ipEmpty,
            unavailable = ipMissing,
        ) {
            IpAdapterPanel(
                node, type, refSource, ipSquare,
                busy = busy, rows = cnRows,
                onInstall = onInstallControlNet, onCancel = onCancelParser, onDelete = onDeleteControlNet,
                onSetParams = { onSetParams(nodeId, it) },
            ) { k, v -> onSetParam(nodeId, k, v) }
        }
        // ⭐⭐ Motion transfer's Video tab: the part of the driving video and its crop ([DrivingVideoPanel]).
        val videoTile = if (node.type != com.abrah.nightmare.npu.WanFunNode.name) null else {
            val live = com.abrah.nightmare.applyDefaults(type?.widgets.orEmpty(), node)
            val (clipW, clipH) = framingOutSize(node, type)
            drivingTile(node, live, drivingVideo, clipW, clipH) {
                DrivingVideoPanel(node, live, drivingVideo, clipW, clipH) { onSetParams(nodeId, it) }
            }
        }
        // ⭐ What Anima takes from its picture, how many characters, how strongly ([SnapRefControls]).
        SnapRefControls(node, type, { k, v -> onSetParam(nodeId, k, v) }, onAddReference, onRemoveReference)
        // ⭐ The Default view's References row on a DiT edit (images 2 to 4); Advanced wires them ([ReferencesRow]).
        if (!nodeActions && references != null && onAddReference != null && onRemoveReference != null) {
            // ⭐ …and a 3D object's other sides in the same place ([ObjectSides]).
            if (node.type == com.abrah.nightmare.three.ObjectNode.name) ObjectSides(
                references, onAdd = { uri, side -> onAddReference(uri, side) }, onReplace = { src, uri -> onSetParam(src, "uri", uri) }, onRemove = onRemoveReference,
            ) else ReferencesRow(
                slots = references,
                roomless = referenceRoom?.first,
                most = com.abrah.nightmare.SdSampler.maxPictures((type as com.abrah.nightmare.SdSampler).family),
                note = referenceRoom?.second,
                onAdd = { uri -> onAddReference(uri, null) },
                onReplace = { src, uri -> onSetParam(src, "uri", uri) },
                onRemove = onRemoveReference,
            )
        }
        val pair = characterSlots?.takeIf { popup }?.let { characterTiles(node, it, onPicked = { src, uri -> onSetParam(src, "uri", uri) }) { s -> refPanelOf(s.picture, s.port) } }
        val refPanel: @Composable () -> Unit = { refPanelOf(refSource, "reference") }
        // ⚠⚠ From a composable LAMBDA, as [NodeLoraPicker] and the knob list are: in this body R8 wrote a number over the register
        // that held `cropPanel` before the else branch called it, and ART's verifier rejected the whole class
        // (`tools/verify_dex.sh` on a 1.6.483 candidate, `[0x172E] copy1 v1<-v23 type=Imprecise Constant: 127`).
        val editors: @Composable () -> Unit = {
            if (popup && (cropSource != null || refSource != null || pair != null || controlTile != null || videoTile != null)) {
                InpaintEditors(
                    node = node,
                    type = type,
                    photo = cropSource,
                    refPhoto = refSource,
                    cropPanel = cropPanel,
                    maskPanel = maskPanel,
                    refPanel = refPanel,
                    inlineTab = inlinePopupTab,
                    paints = node.type in com.abrah.nightmare.INPAINT_TYPES,
                    maskWired = maskWired,
                    openCrop = cropRequest?.takeIf { it.first == nodeId }?.second,
                    openTab = cropRequestTab,
                    control = controlTile ?: videoTile,
                    ip = ipTile,
                    draw = drawSource?.let { d -> drawTile(d, onSaveDrawingOn) },
                    pair = pair,
                )
            } else {
                OffPage(nodeId, "pictures")
                cropPanel()
                maskPanel()
                // ⚠ The inline fallback — a node whose sheet draws no popup at all.
                // Draws itself only when something is wired into `reference`.
                refPanel()
            }
        }
        editors()
        // ⚠ The sampler frames AND paints, so an empty one would print two
        // notes that say "wire a picture in" — the framing one below covers both.
        if (maskSource == null && node.type in PAINTS && node.type !in com.abrah.nightmare.IMAGE_SAMPLER_TYPES) {
            Text(
                stringResource(R.string.inspector_no_picture_to_paint),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (cropSource == null && node.type in FRAMES) {
            // ⚠ One sentence for the sampler, naming BOTH things the picture
            // would unlock, because one node does both jobs now.
            // ⚠ Nothing for a sampler. An empty framing view on a node with no
            // picture wired is self-evident — the input port above it is visibly
            // unconnected — and the sentence explaining it was instructions for
            // a thing the user had not tried to do yet.
            // ⚠ Nor for the video models (the user, 2026-10-30: "why does it say to wire an image in default view"):
            // Text to video has no picture by design, and the way to one is Swap flow to Image to video.
            if (node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES || node.type in com.abrah.nightmare.VIDEO_MODEL_TYPES) Unit else
            // ⚠ Says WHY there is no framing view. It no longer says "press Run
            // once": the input is resolved on demand when it can be
            // (`HarnessViewModel.resolveInputPreview`), so the only cases left
            // are genuinely missing input -- nothing wired, or no photo picked.
            Text(
                if (node.inputs.containsKey("image"))
                    stringResource(R.string.inspector_no_picture_load)
                else
                    stringResource(R.string.inspector_wire_image),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // ⚠ Which knob's batch popup is open, or null. Local: an unanswered
        // popup is not something to persist.
        var batching by rememberOnPage(nodeId, "batching") { mutableStateOf<Widget?>(null) }
        // ⭐ Motion transfer's Mode ⓘ: which mode to use when ([MotionModeInfo]).
        var motionInfo by remember(nodeId) { mutableStateOf(false) }
        if (motionInfo) MotionModeInfo(onDismiss = { motionInfo = false })
        // ⚠ Null when not renaming. Keyed on the node so opening another
        // node's sheet cannot leave a half-typed name from the last one.

        val widgets = com.abrah.nightmare.HexMossKnobs.capped(node, type?.widgets.orEmpty())
            .filterNot { negativeUnread && it.name == "negative" }
        // ⚠ Only when there is a frame to explain: on a `crop` with no input
        // picture the chooser is a knob for bars that cannot appear yet.
        val padWidget = if (cropSource != null) {
            widgets.firstOrNull { it.name == CropNode.PAD }
        } else null
        // ⚠ On an inpaint node the chooser is drawn IN the Crop tab of its popup
        // (the user's call, 2026-09-17), so not here as well — and never on an
        // image-to-image node, which cannot pad at all ([com.abrah.nightmare.PadRule.NEVER]).
        val padHere = padWidget?.takeIf { !popup && !padRule.hidesPadChoice }
        // ⭐⭐ The pad chooser sits DIRECTLY under the framing view, because it
        // answers a question the framing view has just raised: the bars appear
        // as soon as the frame runs off the picture, and "black or mirrored" is
        // then the next thing you want. It used to be near the bottom, under the
        // numbers, which is nowhere near the thing it changes.
        padHere?.let { w ->
            ChoiceRow(
                label = w.name.localizedKnobLabel(),
                hint = w.localizedHint(),
                options = w.options.orEmpty(),
                current = node.params[w.name] ?: w.default.orEmpty(),
                onPick = { onSetParam(nodeId, w.name, it) },
            )
        }

        // ⭐ The picture, where the person editing the node can actually see it.
        // ⚠ `Fit`, so a portrait photo is not cropped to a square in the one
        // place the node's own input is being inspected.
        //
        // ⚠⚠ NOT on a node that has a framing view. A `crop` node's own output
        // drawn under the cropper is a second copy of the same picture, smaller
        // and non-interactive, and it says nothing the frame above it has not
        // already said -- it only pushes every actual control off the screen.
        // Asked for from the phone, 2026-09-09.
        // ⭐⭐ The SAME actions the fullscreen viewer offers, on the node.
        //
        // ⚠⚠ A picture appears in three places — the node preview, this sheet,
        // and the viewer — and an action available in one and missing from
        // another reads as a bug (`docs/UI.md`). These were built on the viewer
        // first and the sheet was forgotten, which is the failure that section
        // exists to prevent.
        // ⭐⭐ Upscale's BEFORE half — what it received, directly above what it
        // made below. The only before/after node today: a renderer's own
        // result belongs to `core.output` alone ([NodeType.showsResult]), so
        // nothing else showed the intermediate picture in a chain like
        // generate → upscale. Reported 2026-09-18. ⚠ Tap opens it fullscreen
        // too, the same as the picture below it.
        // ⭐⭐ The picture's SIZE in a container of its own, LEFT of the seed's
        // — the user's ask, 2026-09-26, for both the original and the upscaled
        // picture on an output node; the fullscreen viewer's own row
        // ([SizePill] then [SeedRow], `CanvasScreen`). ⚠ The same row under
        // BOTH pictures: two pictures side by side with different rows reads as
        // a bug (`docs/UI.md` §8.18).
        val sizeAndSeed: @Composable (ImageBitmap) -> Unit = { pic ->
            if (node.type == "core.output") PagePills(Modifier.layoutId(PagePart.SEED)) {
                if (objectFile != null) com.abrah.nightmare.three.TrianglesPill(objectFile)
                else SizePill(pic.width, pic.height, room = looks?.sizeRoom ?: 0)
                if (seed != null) SeedRow(
                    seed,
                    locked = seedLock?.locked == true,
                    onToggleLock = seedLock?.let { l -> { onToggleSeedLock(l) } },
                )
            }
        }
        beforeImage?.let { bmp ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    // ⚠ "Original" / "Upscaled" — the user's words, 2026-09-23,
                    // replacing Received / Made: they name what each picture IS.
                    stringResource(R.string.inspector_original),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // ⭐⭐⭐ **Label, then icons, then the picture** — the user's
                // call, 2026-09-22, and it is the layout BOTH halves use.
                //
                // ⚠⚠⚠ The two halves disagreed: this row sat UNDER its picture
                // while the Made row sat above the "Made" label, so the same
                // sheet put one picture's controls below it and the other's two
                // elements above it. That is the N−1-of-N shape `CLAUDE.md`
                // warns about, in one function, three lines apart.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) { beforeActions() }
                // ⭐ Framed — the Received half only exists on an Output node.
                // ⚠⚠⚠ A FIXED height, not a cap, and the SAME one the
                // Made picture below gets.
                //
                // ⚠⚠ `heightIn(max =)` lets each picture sit at its own
                // natural size, and the Received one is by definition the
                // SMALLER file — it is the render before a 4x. So the
                // pair came out at two different sizes, which is the one
                // thing a before/after must not do: the smaller picture
                // reads as the worse render rather than as the earlier
                // one. ⚠ `ContentScale.Fit` letterboxes inside the box,
                // so nothing is cropped to achieve it.
                FramedPicture(
                    bitmap = bmp,
                    contentDescription = stringResource(R.string.inspector_cd_original),
                    box = Modifier.height(pictureCap(pair = true)),
                    onClick = onViewBeforeFullscreen,
                )
                sizeAndSeed(bmp)
            }
        }
        // ⚠ Nothing here: the Made row is drawn with the Made picture below,
        // label → icons → picture, exactly as the Received half above.
        // ⭐⭐⭐ **The image node's own controls, ABOVE its picture.**
        //
        // ⚠⚠ They were drawn below the picture, under the knob list, which
        // put the swap and the bin further from the thing they act on than any
        // other node's icons are — and on the opposite side of it. The user's
        // call, 2026-09-22. ⚠ With no picture chosen this IS the picture's
        // slot, so the framed + stands where the photo will stand.
        if (node.type == "core.image") {
            // ⭐ Blank page lives IN the empty frame now (the user's mock, 2026-10-11); the draw
            // sheet opens once the blank picture has landed ([DrawControls]).
            var afterBlank by remember(nodeId) { mutableStateOf(false) }
            // ⭐ Draw is a tile in the picture's row (the user's mock, 2026-10-23); the sheet stays [DrawControls]'.
            var drawRequest by remember(nodeId) { androidx.compose.runtime.mutableIntStateOf(0) }
            ImagePicker(
                current = node.params["uri"].orEmpty(),
                onPicked = { uri -> onSetParam(nodeId, "uri", uri) },
                onClear = onClearImage,
                onBlank = { afterBlank = true; onBlankPicture() },
                onDraw = { drawRequest++ },
                onPickedMany = onPickPictures,
            )
            DrawControls(
                nodeId = nodeId,
                uri = node.params["uri"].orEmpty(),
                drawing = node.params[com.abrah.nightmare.LoadImageNode.DRAWING].orEmpty(),
                onSaveDrawing = onSaveDrawing,
                afterBlank = afterBlank,
                onBlankHandled = { afterBlank = false },
                openRequest = drawRequest,
                buttons = false,
            )
        }
        // ⭐ The Video node's own controls, where the image node's are ([VideoPicker]).
        if (node.type == com.abrah.nightmare.npu.LoadVideoNode.name) {
            VideoPicker(
                current = node.params["uri"].orEmpty(),
                onPicked = { uri -> onSetParam(nodeId, "uri", uri) },
                onClear = { onSetParam(nodeId, "uri", "") },
            )
        }
        // ⚠⚠ …and NOT on a `mask` node either, for the same reason plus a
        // sharper one: the mask's own output is a black-and-white raster, and
        // the editor above is already showing that same mask as a RED overlay
        // on the picture you are painting. Two renderings of one thing, one of
        // which is unreadable on its own, and the b/w copy pushed the brush
        // controls off the screen. It still appears on the node ON THE CANVAS,
        // where it is the only thing that shows what the node produces.
        // Asked for from the phone, 2026-09-10.
        // ⭐ The picture or clip, its actions, the run in progress and Animate's driver ([NodeResultPreview]).
        NodeResultPreview(
            node = node, preview = preview, cropSource = cropSource, maskSource = maskSource,
            beforeImage = beforeImage, clip = clip, hasClip = hasClip, objectFile = objectFile,
            runFrame = runFrame, runFrameAspect = runFrameAspect, pictureOutput = node.type == "core.output" && !hasClip && autoUpscaleLocked == null, previewLive = previewLive, faceNode = faceNode, drivingVideo = drivingVideo,
            onViewFullscreen = onViewFullscreen, onEditFace = { faceEditing = true },
            onSaveImage = onSaveImage, onShareImage = onShareImage, onSendImage = onSendImage,
            onStarImage = onStarImage, favourite = favourite,
            onDisabledAction = onDisabledAction, onKeepImage = onKeepImage, kept = kept,
            onClearOutput = onClearOutput, onDropEnlargement = onDropEnlargement,
            onUpscale = onUpscale, upscaleDisabledReason = upscaleDisabledReason,
            onShowInfo = onInfo?.let { { showingInfo = true } },
            compareWith = compareWith,
            looks = looks,
        )
        // ⭐ Face edit's page: the picture (above, once it has run), what is changed, Edit face ([FaceEditControls]).
        if (faceNode) {
            FaceEditControls(
                nodeId, node, faceSource, onSetParams,
                hasResult = preview != null,
                open = { faceEditing },
                onOpen = { faceEditing = it },
            )
        }

        // ⭐⭐ WHICH seed made this. `seed = 0` means a new picture every Run, so
        // the number that produced the one on screen exists only in the run that
        // rolled it -- and a user who likes what they see has no other way to
        // ask for it again. ⚠ Beside a COPY, because the thing you do with a
        // ten-digit number is paste it into the sampler, and retyping it off a
        // screen by hand is how you get a different picture and no idea why.
        // ⚠⚠ On the OUTPUT node only — the one place a result is shown
        // (§5.7). An inpaint node carried it too (the user, 2026-09-17).
        // ⚠ Only under a RESULT ([outputSlot]): during a run the picture forming is the 128x128 projection, and its
        // size read as the render's (the user, 1.6.404 walkthrough).
        if (node.type != "core.output" || looks?.upscaling == true || outputSlot(runFrame != null, previewLive) == OutputSlot.RESULT) {
            preview?.takeIf { cropSource == null && maskSource == null }?.let { sizeAndSeed(it) }
        }

        // ⭐ The popup for whichever knob's BAT icon was tapped.
        // ⭐ The LoRA picker, opened from the knob's own row below.
        //
        // ⚠⚠ The installed list is read HERE, not in [com.abrah.nightmare.SdSampler]'s
        // widget declaration — a `NodeType.widgets` getter is a plain property
        // with no Context, which is why this param shipped as free text. A
        // composable has one.
        // ⭐ The SAME dialog Results opens — one function, so the two cannot
        // drift (`docs/ARCHITECTURE.md` §5.6).
        if (showingInfo && onInfo != null) {
            com.abrah.nightmare.ui.ResultInfoDialog(onInfo()) { showingInfo = false }
        }
        // ⚠⚠ Called from a composable LAMBDA, as the knob list is: R8 inlines a one-caller private function, so a direct
        // call put [NodeLoraPicker] back inside this body, and 1.6.317's LoRA chip branches tipped it into a method ART's
        // verifier rejects again (`tools/verify_dex.sh` on the 1.6.321 candidate). The lambda compiles as its own class.
        val loraPicker: @Composable (com.abrah.nightmare.Node?) -> Unit = { now ->
            if (pickingLoras) NodeLoraPicker(
                nodeId, now ?: node, type, loraEpoch, onSetParam, onImportLora, onBrowseLoras, onAddToPrompt, onReplacePrompt,
                onDeleteLora, onDismiss = { pickingLoras = false },
            )
        }
        OnPage(nodeId, "loras", content = loraPicker)

        val batch: @Composable (com.abrah.nightmare.Node?) -> Unit = { now -> batching?.let { w ->
            BatchDialog(
                node = now ?: node,
                widget = w,
                alreadyArmed = maxOf(armedAxes, com.abrah.nightmare.BatchParams.armedCount(com.abrah.nightmare.Graph(listOf(node)))),
                onDismiss = { batching = null },
                onSet = { spec ->
                    onSetParam(nodeId, com.abrah.nightmare.BatchParams.keyFor(w.name), spec)
                },
            )
        } }
        OnPage(nodeId, "batch", content = batch)

        if (widgets.isEmpty()) {
            // ⚠ Says so rather than showing an empty sheet. A node with no
            // knobs and a node whose type failed to load look identical
            // otherwise, and one of those is a bug.
            Text(
                if (type == null) REMOVED_TYPES[node.type]?.let { stringResource(R.string.flow_model_removed, it) }
                    ?: stringResource(R.string.inspector_unknown_node_type)
                else stringResource(R.string.inspector_no_widgets),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // ⭐ A picker for the one widget nobody can type: a content:// URI.
        //
        // ⚠ It REPLACES that widget's text field rather than sitting above it.
        // The first golden of this sheet showed the chosen URI twice -- once
        // under the button and once in an editable box -- and the box is worse
        // than redundant: a hand-typed `content://media/.../258620` is a
        // valid-looking string that resolves to nothing, or to somebody else's
        // picture.
        val picked = if (node.type in com.abrah.nightmare.PICKED_TYPES) "uri" else null

        // ⚠⚠ The knob list is a composable LAMBDA, as the panels above are, so it compiles OUTSIDE this method:
        // inline, R8 built this body into a method ART's verifier rejects (`type=Conflict`, 1.6.207 and the 1.6.212
        // candidate; `notes/HANDOFF.md` §3b, `tools/verify_dex.sh`). Blocks move out of this body, never in.
        val knobList: @Composable () -> Unit = {
        // ⭐⭐⭐ **The LAST-node rule** (`isLastOfKind`): only the last sampler
        // in a chain may arm a sweep. Sweeping an earlier one re-runs everything
        // downstream, so ten seeds on a two-sampler chain is twenty renders —
        // a control that does not say so hides a twenty-minute job behind a tap.
        //
        // ⚠ ONE function, asked by all four places that draw a sweep control.
        // Four copies of "is this batchable" would disagree the first time one
        // of them learned about chains, which is exactly what just happened.
        fun sweepable(param: String): Boolean =
            com.abrah.nightmare.BatchParams.isBatchable(node.type, param) && canSweepHere

        // ⭐⭐ **More options** (the user's call, 2026-10-17): a sampler's after-render knobs ([MORE_OPTIONS])
        // fold under one header at the end of its knobs, closed by default, open or closed remembered
        // ([com.abrah.nightmare.Prefs.moreOptionsOpen]). ⚠ Closed, the header names every one switched on,
        // so nothing that changes the picture is out of sight. One loop draws both halves: a second copy
        // of the knob loop would stop agreeing with the first.
        val isOutput = node.type == com.abrah.nightmare.MediaOutputNode.name
        val (moreUnsorted, notMore) = widgets.filterNot {
            // ⭐ A 3D object has its own two switches there and nothing else; every other Output all but those.
            isOutput && if (it.name in com.abrah.nightmare.three.ObjectNode.SWITCHES) !objectSource
                else videoSource && (it.name in OUTPUT_POST || OUTPUT_POST_SETTINGS.values.any { s -> it.name in s })
        }.partition {
            (node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES && it.name in MORE_OPTIONS) ||
                (isOutput && it.name in OUTPUT_POST)
        }
        // ⭐ Scheduler, seed and CFG: their own fold on an image sampler ([SAMPLING_KNOBS]).
        val (samplingUnsorted, mainWidgets) = notMore.partition {
            // ⭐ …and Image to 3D's steps, triangles and seed, in the same fold: it has no other knob.
            (node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES && it.name in SAMPLING_KNOBS) ||
                (node.type == com.abrah.nightmare.three.ObjectNode.name && it.name in com.abrah.nightmare.three.ObjectNode.FOLD)
        }
        // ⚠ In the title's order (Scheduler, seed and CFG), inside and in the closed summary.
        val samplingWidgets = samplingUnsorted.sortedBy { SAMPLING_KNOBS.indexOf(it.name) }
        val isObject = node.type == com.abrah.nightmare.three.ObjectNode.name
        var samplingOpen by remember(isObject) { mutableStateOf(if (isObject) com.abrah.nightmare.Prefs.objectOpen else com.abrah.nightmare.Prefs.samplingOpen) }
        val samplingSummary = samplingWidgets.filterNot { hiddenKnob(node, it.name) }.mapNotNull { w ->
            val v = (node.params[w.name] ?: w.default).orEmpty()
            armedSummary(node, w.name)?.let { return@mapNotNull it }
            when (w.name) {
                "seed" -> if (v.isBlank() || v == "0") stringResource(R.string.inspector_seed_random)
                    else stringResource(R.string.sampling_seed_value, v)
                "cfg" -> stringResource(R.string.sampling_cfg_value, v)
                com.abrah.nightmare.three.ObjectNode.STEPS -> stringResource(R.string.sampling_steps_value, com.abrah.nightmare.three.ObjectNode.stepsFor(node))
                com.abrah.nightmare.three.ObjectNode.TRIANGLES -> stringResource(R.string.object_triangles, grouped(com.abrah.nightmare.three.ObjectNode.trianglesFor(node)))
                // ⭐ Shift only when set: 0 is the model's own, and the fallthrough read "0.0" as a scheduler ("DPM++ 2M").
                com.abrah.nightmare.SdSampler.SHIFT -> com.abrah.nightmare.SdSampler.shiftOf(mapOf(w.name to v))
                    ?.let { stringResource(R.string.sampling_shift_value, it) }
                // ⚠ The scheduler as its dropdown names it ("Euler A"), never the id ("euler_a").
                else -> v.takeIf { it.isNotBlank() }?.let { com.abrah.nightmare.ModelCatalog.schedulerLabel(it) }
            }
        }.joinToString(" · ")
        // ⭐ The variation seed LAST in the fold (the user, 2026-10-23); a stable sort keeps the rest in the knob order.
        val moreWidgets = moreUnsorted.sortedBy {
            it.name == com.abrah.nightmare.SdSampler.SUBSEED || it.name == com.abrah.nightmare.SdSampler.SUBSEED_STRENGTH
        }
        val prefsContext = LocalContext.current
        // ⚠ The Output's Post-processing keeps its own open state ([com.abrah.nightmare.Prefs.postOpen]).
        var moreOpen by remember(isOutput) {
            mutableStateOf(if (isOutput) com.abrah.nightmare.Prefs.postOpen else com.abrah.nightmare.Prefs.moreOptionsOpen)
        }
        var negativeOpen by remember { mutableStateOf(com.abrah.nightmare.Prefs.negativeOpen) }
        val keepNegativeOpen = {
            if (!negativeOpen) {
                negativeOpen = true
                com.abrah.nightmare.Prefs.setNegativeOpen(prefsContext, true)
            }
        }
        for (pass in 0..2) {
        if (pass == 1) {
            if (samplingWidgets.none { !hiddenKnob(node, it.name) }) continue
            MoreOptionsHeader(
                open = samplingOpen,
                on = emptyList(),
                onToggle = {
                    samplingOpen = !samplingOpen
                    if (isObject) com.abrah.nightmare.Prefs.setObjectOpen(prefsContext, samplingOpen) else com.abrah.nightmare.Prefs.setSamplingOpen(prefsContext, samplingOpen)
                },
                // ⚠ The seed alone (MOSS on the 8 Gen 1) is not "Scheduler, seed and CFG".
                title = if (isObject) R.string.object_fold
                    else if (samplingWidgets.all { it.name == "seed" || hiddenKnob(node, it.name) }) R.string.knob_seed else R.string.sampling_fold,
                summary = samplingSummary,
            )
            if (!samplingOpen) continue
        }
        if (pass == 2) {
            // ⭐ The end of the open Scheduler, seed and CFG fold, for the person's own import.
            val saveDefaults = if (samplingOpen && samplingWidgets.any { !hiddenKnob(node, it.name) }) defaultsSaver(nodeId) else null
            if (saveDefaults != null) com.abrah.nightmare.ui.StudioTextButton(onClick = saveDefaults) { Text(stringResource(R.string.model_defaults_save)) }
            val shownMore = moreWidgets.filterNot { hiddenKnob(node, it.name) }
            val layout = hasLayout(node, cropSource)
            if (shownMore.isEmpty() && !layout) break
            MoreOptionsHeader(
                open = moreOpen,
                on = listOfNotNull(
                    stringResource(R.string.layout_tab).takeIf {
                        layout && com.abrah.nightmare.MossLayout.read(node.params[com.abrah.nightmare.MossLayout.PARAM]).boxes.isNotEmpty()
                    },
                ) + shownMore.filter { it.type == "bool" && isOn(node.params[it.name] ?: it.default) }
                    .map { it.name.localizedKnobLabel() },
                onToggle = {
                    moreOpen = !moreOpen
                    if (isOutput) com.abrah.nightmare.Prefs.setPostOpen(prefsContext, moreOpen)
                    else com.abrah.nightmare.Prefs.setMoreOptionsOpen(prefsContext, moreOpen)
                },
                title = if (isOutput) R.string.post_processing else R.string.more_options,
            )
            if (!moreOpen) break
            if (layout) MossLayoutRow(node, type, cropSource, onSetParam = { name, v -> onSetParam(nodeId, name, v) })
        }
        for (w in when (pass) { 0 -> mainWidgets; 1 -> samplingWidgets; else -> moreWidgets }) {
            if (w.name == picked) continue
            // ⭐ Detection settings (GitHub #46): above Fix strength, under the same rule ([DetectSettingsRow]).
            if (w.name == com.abrah.nightmare.detail.Detailer.DETAIL_DENOISE && !hiddenKnob(node, w.name)) {
                DetectSettingsRow(
                    nodeId, node.params, preview,
                    onSetParam = { name, v -> onSetParam(nodeId, name, v) },
                    onSetParams = { onSetParams(nodeId, it) },
                    patch = (type as? com.abrah.nightmare.SdSampler)?.detailPatch(node),
                )
            }
            if (w.name == "prompt") PromptPrefixField(prefixFold)
            // ⚠ The doodle layer is drawn, never typed (`DrawWindow.kt`).
            if (node.type == "core.image" && w.name == com.abrah.nightmare.LoadImageNode.DRAWING) continue
            // ⭐⭐⭐ **A knob that cannot matter is not drawn** — §5.7, and the
            // price of fusing ten nodes into one.
            if (hiddenKnob(node, w.name)) continue
            // ⚠ Drawn above as one size control, or not at all. A node whose
            // model serves a single size has nothing to choose, and two locked
            // number fields saying 512 would be noise on every node in the graph.
            if (sizeKnob && (w.name == "width" || w.name == "height")) continue
            // ⚠ Already drawn, under the framing view it belongs to.
            if (w === padWidget) continue
            // ⚠ Drawn above, beside the resolution — or not at all when the graph fixed the size.
            if (w.name == "aspect") continue
            // ⚠ Drawn in its card's popup ([OUTPUT_POST_SETTINGS]), never on the page.
            if (isOutput && OUTPUT_POST_SETTINGS.values.any { w.name in it }) continue
            // ⭐⭐⭐ The CHECKPOINT is a picker, not a locked string. Every
            // installed model; picking one from another family swaps this node's
            // TYPE with it, which is safe because the four types declare the
            // same ports (docs/ARCHITECTURE.md §5.7).
            //
            // ⚠ Only on a sampler; on any other node `model` stays a locked string.
            // ⚠ Drawn at the TOP of the sheet, not here — see below.
            if (w.name == "model" && node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES) continue
            // ⚠ Music's too ([musicModelRow]).
            if (w.name == com.abrah.nightmare.music.MusicNode.MODEL && (node.type == com.abrah.nightmare.music.MusicNode.name || node.type == com.abrah.nightmare.three.ObjectNode.name)) continue
            // ⚠⚠ The mask's ops string is never worth typing. `crop` keeps its
            // four number fields beside the framing view because an exact
            // rectangle is sometimes the point; a list of stroke coordinates
            // never is, and showing it puts a wall of digits between the two
            // sliders that DO matter.
            if (w.name == com.abrah.nightmare.MaskNode.OPS && maskSource != null) continue
            // ⭐ A short fixed set of values is a row of chips, not a text box
            // that accepts "Black", "mirrored" and a typo that fails at Run.
            val options = w.options
            // ⚠ `aspect` never reaches here — it is graph-wide ([onSetAspect])
            // and drawn above; every chip row in this loop is per-node.
            val pick: (String) -> Unit = { v -> onSetParam(nodeId, w.name, v) }
            if (options != null) {
                // ⭐⭐ **An armed CHOICE says what it will sweep, exactly as an
                // armed slider does.**
                //
                // ⚠⚠ A slider replaced itself with "Batching 4 values: …" when
                // armed, but a chips/dropdown knob kept rendering its single
                // parked value with only the toggle icon changing state — so
                // `scheduler`, the one batchable knob that is a CHOICE, showed
                // no armed status and never said which samplers were picked.
                // Reported from the phone 2026-09-11. A control parked on one
                // value under a batch that will run four is two answers to
                // "what will this run with", and the parked one is wrong.
                val armedChoice = if (
                    sweepable(w.name)
                ) com.abrah.nightmare.BatchParams.armed(node, w.name) else null
                if (armedChoice != null) {
                    val picked = com.abrah.nightmare.BatchParams.valuesOf(w.name, armedChoice)
                        // ⚠ Named, not raw: the sweep list must read the same
                        // way the picker above it does, or the user sees
                        // "dpm_sde_karras" listed for a sampler they chose as
                        // "DPM++ 2M SDE".
                        .map { if (w.name == "scheduler") ModelCatalog.schedulerLabel(it) else it }
                    ArmedSweepRow(w.name.localizedKnobLabel(), picked, armedChoice) { batching = w }
                    continue
                }
                // ⭐⭐ **The sampler is FIVE names and a Karras toggle**, not nine
                // raw ids — `local-dream`'s own presentation, and the upstream
                // this project follows (`CLAUDE.md`). The four `_karras` values
                // are the same four samplers with Karras sigmas, so listing them
                // separately asked the user to scan `dpm_sde_karras` out of a
                // dropdown to find a thing they know as "DPM++ 2M SDE".
                // ⚠ The stored param is untouched — still one of the nine wire
                // values, so a saved workflow and a bug report carry what the
                // backend actually receives.
                if (w.name == "scheduler") {
                    val cur = node.params[w.name] ?: w.default.orEmpty()
                    val (base, schedule) = ModelCatalog.splitScheduler(cur)
                    // ⚠⚠ Only the samplers THIS node's family distinguishes —
                    // [ModelCatalog.schedulersFor]. Anima offers two, a DiT family
                    // the engine's own ([ModelCatalog.DIT_SAMPLERS]); the widget's
                    // options say so, and the picker reads them.
                    val allowed = w.options ?: ModelCatalog.SCHEDULERS
                    // ⚠ By BASE: since engine ABI 108 a DiT value carries a schedule too (`euler_karras`), and a
                    // raw-value test sent DiT nodes to the SD list, which has no ER-SDE, Res Multistep or iPNDM.
                    val ditIds = allowed.all { ModelCatalog.splitScheduler(it).first in ModelCatalog.DIT_SAMPLER_IDS } &&
                        allowed.any { ModelCatalog.SAMPLERS.none { s -> s.first == it } }
                    val samplers = if (ditIds) ModelCatalog.DIT_SAMPLERS.filter { it.first in allowed }
                    else ModelCatalog.SAMPLERS.filter { (id, _) ->
                        allowed.any { ModelCatalog.splitScheduler(it).first == id }
                    }
                    // ⭐ The schedules this family offers at all (GitHub #19: Karras became one of
                    // three, beside Exponential). ⚠ Its own dropdown, not a checkbox per schedule.
                    val schedules = ModelCatalog.DIT_SCHEDULES.filter { (sfx, _) ->
                        sfx.isEmpty() || allowed.any { it.endsWith(sfx) }
                    }
                    ChoiceDropdown(
                        label = w.name.localizedKnobLabel(),
                        hint = w.localizedHint(),
                        options = samplers.map { it.second },
                        current = samplers.firstOrNull { it.first == base }?.second
                            ?: ModelCatalog.schedulerLabel(cur),
                        onPick = { label ->
                            val id = samplers.first { it.second == label }.first
                            pick(ModelCatalog.joinScheduler(id, schedule))
                        },
                    )
                    // ⚠ Disabled rather than hidden for LCM: a control that vanishes reads as a
                    // bug, where a greyed one saying why tells the person the variant does not
                    // exist. ⚠⚠ And the VALUE drops too ([ModelCatalog.joinScheduler]), or LCM
                    // with Karras armed would send `lcm_karras`, which the backend renders as `dpm`.
                    val canSchedule = ModelCatalog.schedulesSupported(base)
                    val scheduleNames = schedules.map { it.first to scheduleLabel(it.first) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (schedules.size > 1) Box(Modifier.weight(1f)) {
                            if (canSchedule) ChoiceDropdown(
                                label = stringResource(R.string.sampler_schedule),
                                hint = stringResource(R.string.hint_schedule),
                                options = scheduleNames.map { it.second },
                                current = scheduleNames.firstOrNull { it.first == schedule }?.second.orEmpty(),
                                onPick = { label ->
                                    val sfx = scheduleNames.first { it.second == label }.first
                                    pick(ModelCatalog.joinScheduler(base, sfx))
                                },
                            ) else Text(
                                stringResource(
                                    if (base == ModelCatalog.H3_SPECTRAL) R.string.schedule_unavailable_spectral
                                    else R.string.schedule_unavailable,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else Spacer(Modifier.weight(1f))
                        // ⚠ The REAL armed state, not a hardcoded null. It is
                        // always null on this path today -- an armed knob is
                        // drawn by the branch above and never reaches here --
                        // but writing the literal made that ordering
                        // load-bearing and invisible, and the icon would have
                        // lied the moment the branches moved.
                        if (sweepable(w.name)) {
                            BatchToggle(
                                armed = com.abrah.nightmare.BatchParams.armed(node, w.name),
                                onClick = { batching = w },
                            )
                        }
                    }
                    continue
                }
                // ⚠⚠ Chips do not scale. `pad` has two values and reads as a
                // pair of buttons; `scheduler` has NINE, which becomes a
                // horizontally-scrolling strip where the current value can be
                // off-screen — a control that hides its own state. [Chooser] is
                // where that is decided, for every choice in this sheet.
                // ⭐ Motion transfer's mode: stored as an id, shown in words.
                val ctxRes = LocalContext.current
                val shown: (String) -> String = if (w.name == com.abrah.nightmare.npu.WanVideoNode.MOTION_MODE) {
                    { id ->
                        when (com.abrah.nightmare.npu.WanFun.Mode.of(id)) {
                            com.abrah.nightmare.npu.WanFun.Mode.POSE -> ctxRes.getString(R.string.wan_motion_pose)
                            com.abrah.nightmare.npu.WanFun.Mode.AS_IS -> ctxRes.getString(R.string.wan_motion_as_is)
                        }
                    }
                } else { id -> id }
                Chooser(
                    label = w.name.localizedKnobLabel(),
                    hint = w.localizedHint(),
                    note = w.localizedNote(),
                    options = options.map(shown),
                    current = shown(node.params[w.name] ?: w.default.orEmpty()),
                    onPick = { label -> pick(options.firstOrNull { shown(it) == label } ?: label) },
                    onInfo = if (w.name == com.abrah.nightmare.npu.WanVideoNode.MOTION_MODE) {
                        { motionInfo = true }
                    } else null,
                )
                // ⚠ No sweep toggle here: the one batchable CHOICE, `scheduler`, has its own branch above
                // ([com.abrah.nightmare.BatchParams.ALLOWED]). One here was unreachable, and would have drawn
                // the icon on a line of its own.
                continue
            }
            // ⚠ The sampler used to need a case here: it carried a prompt that
            // the wired conditioning silently overrode, so the field had to
            // apologise for itself in its own supporting text. It no longer has
            // one (docs/ARCHITECTURE.md §3) — the fix for a knob that does nothing
            // was to delete the knob, not to label it.
            val why = when {
                w.name == com.abrah.nightmare.MediaOutputNode.UPSCALE && autoUpscaleLocked != null -> autoUpscaleLocked
                else -> w.locked
            }
            // ⚠⚠ Drawn ABOVE, directly under the checkpoint picker, because a
            // LoRA is a property OF that checkpoint — see [LoraRow]. It stays a
            // declared [Widget] so a workflow still carries the param.
            if (w.name == com.abrah.nightmare.SdSampler.LORAS) continue
            // ⭐ The Music node's Cover is drawn as a song picker above ([SongPicker]), never as a text box.
            if (w.name == com.abrah.nightmare.music.MusicNode.COVER) continue
            // ⭐⭐⭐ **A `bool` is a CHECKBOX.** It had no branch at all, so
            // every one in the app fell through to the text field at the bottom
            // of this loop — a number-less keyboard and the word `true` to type
            // by hand, where a typo (`True`, `ture`) reads as false and nothing
            // says so until the Run that quietly did not save. Reported from
            // the phone, 2026-09-12, about `video.output`'s `save` and
            // `nd.video_sample`'s `upscale`; `image.output`'s `save` had the
            // same field and the same trap.
            //
            // ⚠ The DEFAULT decides an unset param, not `false`: `video.output`
            // ships `save = true`, and a box drawn unchecked over a node that
            // will in fact save is a control lying about its own state.
            // ⚠ Written lowercase, the one spelling every `run` compares against.
            // ⚠⚠ **Hidden from the knob list — it is drawn in the MASK EDITOR**,
            // under the slider, where the tapping happens (the user's call,
            // 2026-09-22). A second checkbox for one param in the sheet above
            // would be two controls over one state, which §8.6 spent four
            // shapes learning not to do.
            if (w.name == com.abrah.nightmare.SdSampler.TAP_SELECT) continue
            // ⚠ Drawn in the CROP tab, beside Pad, where the cropping is.
            if (w.name == com.abrah.nightmare.SdSampler.AUTO_CROP) continue
            // ⚠ …and Allow padding, drawn above Pad in the same window.
            if (w.name == com.abrah.nightmare.SdSampler.ALLOW_PAD) continue
            // ⚠ …and Add Objects in the MASK window, beside the other two.
            if (w.name == com.abrah.nightmare.AddObjects.ENABLE) continue
            // ⚠ …and the same for Pick by name, drawn in the same place.
            if (w.name == com.abrah.nightmare.SdSampler.PICK_SELECT) continue
            // ⭐ The Output node's three post-processing switches are CARDS ([OutputPostCard], the user's mock 2026-10-23).
            if (isOutput && w.name in OUTPUT_POST_CARDS) {
                val settingWidgets = OUTPUT_POST_SETTINGS[w.name].orEmpty().mapNotNull { s -> widgets.firstOrNull { it.name == s } }
                OutputPostCard(
                    nodeId, w.name,
                    checked = (node.params[w.name] ?: w.default).equals("true", ignoreCase = true),
                    enabled = why == null, locked = why,
                    onChange = { v -> if (why == null) onSetParam(nodeId, w.name, v.toString()) },
                    summary = outputPostSummary(w.name, widgets, node.params),
                    settings = settingWidgets,
                    params = node.params,
                    onSettings = { onSetParams(nodeId, it) },
                    upscaleButtons = upscaleButtons,
                    original = looks?.original,
                    onEnlarge = looks?.onEnlarge.takeIf { w.name == com.abrah.nightmare.MediaOutputNode.UPSCALE && why == null },
                    stays = staysEnlarged(w, node, looks),
                )
                continue
            }
            // ⭐ …and the Output's Autosave, the row above them.
            if (w.type == "bool" && (pass == 2 || isOutput)) {
                com.abrah.nightmare.ui.OptionRow(
                    name = w.name.localizedKnobLabel(), info = w.localizedHint(), value = why,
                    checked = (node.params[w.name] ?: w.default).equals("true", ignoreCase = true),
                    enabled = why == null,
                    onChange = { v -> if (why == null) onSetParam(nodeId, w.name, v.toString()) },
                )
                continue
            }
            if (w.name == com.abrah.nightmare.InpaintFix.PARAM) {
                InpaintFixRow(node, cnRows[com.abrah.nightmare.InpaintFix.ID], busy, onInstallControlNet, onCancelParser, onDeleteControlNet) { onSetParam(nodeId, w.name, it.toString()) }
                continue
            }
            if (w.type == "bool") {
                BoolKnobRow(
                    label = if (why != null) stringResource(R.string.knob_locked, w.name.localizedKnobLabel())
                    else w.name.localizedKnobLabel(),
                    hint = w.localizedHint(),
                    note = why ?: w.localizedNote(),
                    checked = (node.params[w.name] ?: w.default).equals("true", ignoreCase = true),
                    enabled = why == null,
                    onChange = { v -> if (why == null) onSetParam(nodeId, w.name, v.toString()) },
                )
                continue
            }
            // ⭐⭐ A knob with BOTH bounds is a slider, not a text field.
            //
            // ⚠ `steps`, `cfg` and `denoise` declare a range and were typed
            // into: a number pad over the canvas, no sense of where 7.5 sits
            // between 1 and 20, and nothing stopping 200. ⚠ `seed` declares no
            // range on purpose — it is an identifier, not a magnitude — so it
            // stays a text field, and so does anything locked.
            // ⭐⭐ **The batch affordance sits ON the knob it sweeps.** Asked
            // for from the phone, 2026-09-10, and it is the right shape for the
            // same reason the seed lock lives in the run bar: the control
            // belongs next to the thing it changes, not in a separate sheet
            // where you have to already know the feature exists.
            val batchable = sweepable(w.name)
            val armedSpec = if (batchable) {
                com.abrah.nightmare.BatchParams.armed(node, w.name)
            } else null
            // ⭐⭐ **An armed knob shows what it will SWEEP, not the one value
            // it is parked on.** A slider sitting at 7.5 under a bar that says
            // "Batching 4 cfg" is two answers to "what will this run with", and
            // the slider is the wrong one. Asked for from the phone,
            // 2026-09-10.
            // ⚠ A sweep whose values all end at the same number is one ordinary run: the slider says which ([Widget.cutsPastMax]).
            val vals = armedSpec?.let { com.abrah.nightmare.BatchParams.valuesOf(w.name, it, node) }.orEmpty()
            if (armedSpec != null && (vals.isNotEmpty() || !w.cutsPastMax)) {
                ArmedSweepRow(w.name.localizedKnobLabel(), vals, armedSpec, com.abrah.nightmare.BatchParams.joined(w.name, vals), newPrompts(node, armedSpec)) { batching = w }
                if (w.name == "steps") SpectrumRow(node, type, vals)
                continue
            }
            if (why == null && w.numeric && w.min != null && w.max != null) {
                val made = madeFor(com.abrah.nightmare.ModelCatalog.byId(node.params["model"].orEmpty()), w.name, node.params[w.name] ?: w.default.orEmpty())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SliderRow(
                            widget = w,
                            current = node.params[w.name] ?: w.default.orEmpty(),
                            onSet = { onSetParam(nodeId, w.name, it) },
                        )
                        made?.let { MadeForLine(it) }
                    }
                    if (batchable) {
                        BatchToggle(
                            armed = com.abrah.nightmare.BatchParams.armed(node, w.name),
                            onClick = { batching = w },
                        )
                    }
                }
                if (w.name == "steps") SpectrumRow(node, type, listOf(node.params[w.name] ?: w.default.orEmpty()))
                continue
            }
            // ⭐ The model's own negative, folded in the Default view ([foldsNegative]). ⚠ Drawing only: the text stays in the
            // node and is sent as it is.
            if (!nodeActions && !negativeOpen && why == null && focusField != w.name && foldsNegative(node, w.name, prefixModel)) {
                MoreOptionsHeader(open = false, on = emptyList(), onToggle = keepNegativeOpen, title = R.string.knob_negative, minHeight = 48.dp)
                continue
            }
            // ⚠⚠⚠ **The toggle belongs to the KNOB, not to the control drawn
            // for it.** It was added to the slider branch and the dropdown
            // branch and NOT to this one — so `seed`, which declares no min/max
            // and therefore falls through to a text field, had no batch icon at
            // all while every other sampler knob did. Reported from the phone,
            // 2026-09-10, and it is the third time a control has been attached
            // to one rendering path instead of to the thing it acts on.
            Row(promptPart(w.name), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
            // ⚠ The two fields that hold sentences rather than a value.
            val isProse = w.name == "prompt" || w.name == "negative" || w.name == com.abrah.nightmare.npu.WanParts.PART_PROMPTS || w.name == com.abrah.nightmare.music.MusicNode.LYRICS || w.name == com.abrah.nightmare.music.MusicNode.SCORE
            // ⭐⭐ The field a canvas tap asked for. Focus is requested ONCE per
            // open (keyed on the node and name), so scrolling the sheet or
            // editing another knob does not drag the keyboard back up.
            val wanted = w.name == focusField
            val fieldFocus = remember(w.name) { FocusRequester() }
            val current = node.params[w.name] ?: w.default.orEmpty()
            // ⭐⭐ **The cursor starts at the END of the text, not the start.**
            //
            // ⚠⚠ A plain `String` value carries no selection, so focusing one
            // puts the caret at offset 0 — tap a prompt on the canvas and you
            // are typing in FRONT of what is already there, which is never what
            // anyone means. Reported from the phone, 2026-09-11.
            //
            // ⚠ A [TextFieldValue] is the only way to say where the caret goes,
            // and it is used ONLY for the field being focused: every other field
            // here stays a plain String, because a locally-held TextFieldValue
            // stops reflecting a param written from outside (the image picker
            // sets `uri`, a model switch rewrites `steps`).
            val seeded = remember(nodeId, w.name) {
                mutableStateOf(boxText(current, typing = wanted))
            }
            // ⭐⭐ A PROSE box always holds a TextFieldValue now — the tag toolbar
            // needs the caret ([PromptToolbar]). ⚠⚠ The note above is why it is
            // SYNCED: when the param changes from what this box last saw and is not
            // what the box holds, the write came from outside (translate, describe,
            // a checkpoint's prompt) and replaces it. ⚠ Keyed on the CHANGE, not on
            // "differs": a recomposition that still carries the old param while a
            // typed letter is in flight must not undo the letter.
            var proseFocused by remember(nodeId, w.name) { mutableStateOf(false) }
            val seenParam = remember(nodeId, w.name) { mutableStateOf(current) }
            // ⭐ The dice wrote in this box: Back and Forward stand under it also while it is not being edited ([StepArrows]).
            // ⚠ It and the history are this flow's: the page stays when another opens, and Back brought that one's words ([PromptFlow]).
            val flow = PromptFlow.opened
            var rolled by remember(nodeId, w.name, flow) { mutableStateOf(false) }
            if (isProse && current != seenParam.value) {
                seenParam.value = current
                if (current != seeded.value.text) {
                    seeded.value = boxText(current, typing = proseFocused)
                    rolled = false
                }
            }
            val countSpot = remember(nodeId, w.name) { CountSpot() }
            val history = remember(nodeId, w.name, flow) { com.abrah.nightmare.PromptTags.History() }
            var historyTick by remember(nodeId, w.name, flow) { mutableStateOf(0) }
            // ⭐ A rolled text from before this page was opened: Back brings the words from before the rolls ([com.abrah.nightmare.PromptPacks.undoOf]).
            // ⚠ Asked at every drawing: after a start of the app what was rolled is read a moment later.
            if (w.name == "prompt" && !rolled) com.abrah.nightmare.PromptPacks.undoOf(nodeId, current)?.let {
                rolled = true
                history.record(it, 0L, coalesce = false)
            }
            if (wanted) {
                LaunchedEffect(nodeId, w.name) { fieldFocus.requestFocus() }
            }
            if (wanted || isProse) {
                // ⚠⚠ The box must NOT be drawn again when nothing of it changed (GitHub #225). Compose's text field
                // scrolls to the START of the selection when it is given the selection it already has
                // (`TextFieldScrollerPosition.getOffsetToFollow`, the same in 1.12.1): a page redrawn while a handle
                // was dragged threw a long prompt back to its first line. ⇒ What it is given stays the same object,
                // so Compose skips it, and a selection that moved writes no param: the text is the same.
                val setParam = androidx.compose.runtime.rememberUpdatedState(onSetParam)
                val locked = androidx.compose.runtime.rememberUpdatedState(why != null)
                // ⚠ …and of this flow, whose history it writes to.
                val typed = remember(nodeId, w, flow) {
                    { v: TextFieldValue ->
                        val before = seeded.value.text
                        seeded.value = v
                        if (v.text != before) {
                            if (isProse) {
                                history.record(before, System.currentTimeMillis(), coalesce = true)
                                historyTick++
                            }
                            // ⚠ Written in without having been unfolded (a flow with words of its own): it does not fold later.
                            if (w.name == "negative" && !nodeActions) keepNegativeOpen()
                            if (!locked.value) setParam.value(nodeId, w.name, if (v.text.isBlank() && w.numeric) w.default.orEmpty() else v.text)
                        }
                    }
                }
                val place = remember(nodeId, w.name) {
                    Modifier.fillMaxWidth().focusRequester(fieldFocus).then(BoxCaret(seeded, isProse).modifier { proseFocused = it })
                }
                val arrows = rolled && w.name == "prompt" && why == null && historyTick >= 0 && (history.canUndo || history.canRedo)
                val count = if (isProse) com.abrah.nightmare.PromptTokens.countBox(w.name, if (wanted) seeded.value.text else current, promptBudget, prefixFold?.text.orEmpty()) else null
                val tight = if (why == null) countSpot.tooNarrow(w.name, count) else null
                // ⭐ Small has no line under the box until it is typed in ([com.abrah.nightmare.ui.DefaultZoom]), but always the arrows after a roll.
                // ⚠ In two columns the tools stand above the keyboard, and the box is as if nobody typed in it ([TypingBar]).
                val toolsHere = proseFocused && LocalTypingBar.current == null
                val tools: @Composable () -> Unit = { ProseTools(seeded, history, { historyTick }, { historyTick++ }, loraHint) { onSetParam(nodeId, w.name, it) } }
                TypingTools(isProse && proseFocused && why == null && w.name != com.abrah.nightmare.npu.WanParts.PART_PROMPTS, tools)
                val noLine = isProse && !toolsHere && why == null && proseLines() < 3 && w.name != com.abrah.nightmare.npu.WanParts.PART_PROMPTS && !arrows
                val countUnder = count.takeIf { !noLine && tight != null && lineUnder(w, promptHint, arrows, editing = toolsHere) }
                StudioTextField(
                    value = seeded.value,
                    onValueChange = typed,
                    readOnly = why != null,
                    enabled = why == null,
                    label = { if (countUnder != null) ProseLabel(w.name, why, null) else ProseLabel(w.name, why, count, tight) },
                    supportingText = if (noLine) null else ({
                        val jump: (String?) -> Unit = { text ->
                            if (text != null) {
                                historyTick++
                                seeded.value = if (proseFocused) TextFieldValue(text, TextRange(com.abrah.nightmare.PromptTags.caretAfter(seeded.value.text, text)))
                                else boxText(text, typing = false)
                                onSetParam(nodeId, w.name, text)
                            }
                        }
                        // ⭐⭐ The tag toolbar takes the hint's line while the box is
                        // being edited — attached to the box, above the keyboard.
                        // ⚠ Not on Part prompts: tags mean nothing to umT5, and the readout below must stay in view.
                        if (w.name == com.abrah.nightmare.npu.WanParts.PART_PROMPTS && why == null) {
                            PartPromptsNote(partMainPrompt, if (wanted || isProse) seeded.value.text else current, com.abrah.nightmare.npu.WanParts.countOf(node.params))
                        } else if (isProse && toolsHere && why == null) {
                            tools()
                        } else {
                            CountLine(countUnder) {
                                if (arrows) StepArrows(
                                    history.canUndo, history.canRedo,
                                    onUndo = { jump(history.undo(seeded.value.text)) }, onRedo = { jump(history.redo(seeded.value.text)) },
                                ) else ProseNote(w, why, promptHint)
                            }
                        }
                    }),
                    singleLine = !isProse,
                    minLines = if (isProse) proseLines() else 1,
                    maxLines = if (isProse) promptLines(w.name) else 1,
                    // ⭐ The format, shown while the box is empty (the user, 2026-10-30).
                    placeholder = if (w.name == com.abrah.nightmare.npu.WanParts.PART_PROMPTS) {
                        { Text(stringResource(R.string.part_prompts_placeholder), style = NoteTextStyle) }
                    } else null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (w.numeric) KeyboardType.Number else KeyboardType.Text,
                    ),
                    modifier = promptHeight(w.name).then(countSpot.under(place)),
                )
            } else {
            // ⭐ A seed of 0 ("a new one each run") EMPTIES when the box is pressed, with 0 greyed in
            // it, so a fixed seed is typed straight in (GitHub #19: "the zero I have to delete every
            // time"). ⚠ Only while focused: an empty unfocused box draws its label inside, no 0.
            var seedFocused by remember(nodeId, w.name) { mutableStateOf(false) }
            val seedZero = w.name == "seed" && current == "0" && why == null && seedFocused
            StudioTextField(
                // ⚠ The manifest default when the graph carries nothing, so
                // the field shows what the node will actually RUN with
                // rather than an empty box that means "0.5".
                value = if (seedZero) "" else current,
                placeholder = if (seedZero) ({ Text("0") }) else null,
                onValueChange = {
                    // ⚠⚠ An emptied NUMERIC field writes its default rather
                    // than "", because "" is not a number: `seed` blank made
                    // `node.int("seed")` throw at Run with "param is not an
                    // int", which reads as a broken sampler rather than as an
                    // empty box. ⚠ The default for `seed` is "0", which already
                    // means "roll a new one".
                    if (why == null) {
                        onSetParam(
                            nodeId,
                            w.name,
                            if (it.isBlank() && w.numeric) w.default.orEmpty() else it,
                        )
                    }
                },
                readOnly = why != null,
                enabled = why == null,
                label = { ProseLabel(w.name, why, if (isProse) com.abrah.nightmare.PromptTokens.countBox(w.name, if (wanted) seeded.value.text else current, promptBudget, prefixFold?.text.orEmpty()) else null) },
                trailingIcon = if (why == null) w.localizedHint()?.let { { com.abrah.nightmare.ui.InfoBubble(w.name.localizedKnobLabel(), it) } } else null,
                supportingText = if (why == null && w.noteRes == null && w.localizedHint() != null) null else ({
                    val range = if (w.min != null && w.max != null) {
                        "  ${w.min}..${w.max}"
                    } else ""
                    Text(
                        why ?: w.localizedNote() ?: (w.type + range),
                        style = NoteTextStyle,
                        // ⚠ Not error red: a LOCKED knob is information, not a failure (`docs/UI.md` §8.5).
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }),
                // ⚠ Only Text Encode has these now, and a prompt is the one
                // field people paste paragraphs into.
                singleLine = !isProse,
                // ⚠⚠ **minLines, not just `singleLine = false`.** Without a floor
                // the box OPENS one line tall and grows as you type, which reads
                // as a single-line field that happens to wrap — you cannot see
                // the prompt you already have without scrolling inside it. Three
                // lines up front makes it a text area; eight caps it so a long
                // negative cannot push the rest of the sheet off screen.
                // Asked for from the phone, 2026-09-11.
                minLines = if (isProse) proseLines() else 1,
                maxLines = if (isProse) 8 else 1,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (w.numeric) KeyboardType.Number else KeyboardType.Text,
                ),
                modifier = Modifier.fillMaxWidth().onFocusChanged { seedFocused = it.isFocused },
            )
            }
            // ⭐⭐ **Translate, then Undo, in ONE slot** — on the field's top
            // border, opposite its label (`docs/TRANSLATE.md`, the user's calls
            // 2026-09-26). ⚠ Not a `trailingIcon`: that takes ~48dp off every
            // line and appears with the first Cyrillic letter, reflowing the
            // text under the finger. ⚠ Shown only for Russian/Chinese text,
            // detected from the characters, and never on a locked field.
            // ⭐⭐ **Describe sits in the same border row, LEFT of Translate**
            // (`docs/FLORENCE.md`, the user's call 2026-10-08) — positive prompt
            // only, always shown: it needs no text to qualify.
            // ⭐ …and Expand, first in the row, on every prose box: a long prompt in the whole screen ([PromptExpandButton]).
            if (isProse && why == null) {
                val name = w.name
                val show: (String) -> Unit = { text ->
                    seeded.value = boxText(text, typing = proseFocused)
                }
                // ⚠ Closer together with the dice: five stand on a 360dp phone beside Anima's token count.
                val rolls = dice.takeIf { name == "prompt" }
                BorderIcons(countSpot, close = rolls != null, Modifier.align(Alignment.TopEnd)) {
                ProseInfo(w, promptHint)
                // ⚠ Keyed: what it saves over a restart must not open on another node's box.
                androidx.compose.runtime.key(nodeId, name) {
                    PromptExpandButton(name.localizedKnobLabel(), current, "$nodeId\n$name") { text -> onSetParam(nodeId, name, text); show(text) }
                }
                // ⭐ A prompt batch's toggle (#137) on the border too: beside the box it narrowed the prompt against the negative.
                if (batchable && com.abrah.nightmare.BatchParams.isList(name)) {
                    BorderBatchToggle(armed = com.abrah.nightmare.BatchParams.armed(node, name), onClick = { batching = w })
                }
                PerPromptBox(nodeId, name) {
                if (name == "prompt" && onDescribe != null) {
                    DescribeToggle(
                        prompt = current,
                        pictures = describePictures,
                        defaultMode = describeDefault,
                        visionMode = describeVision,
                        isReady = describeReady,
                        onDescribe = onDescribe,
                        onGetPromptModel = onGetPromptModel,
                        onWrite = { text ->
                            onSetParam(nodeId, name, text)
                            show(text)
                        },
                    )
                }
                // ⭐ The negative box: the vision model lists what looks wrong in a picture (a Reddit user, 2026-12-08). Only
                // where Qwen3-VL is offered ([describeVision] is null elsewhere): the caption models write no faults.
                if (name == "negative" && onDescribe != null && describeVision != null) {
                    DescribeToggle(
                        prompt = current,
                        pictures = describePictures,
                        defaultMode = com.abrah.nightmare.DescribeMode.VLM_FLAWS,
                        visionMode = com.abrah.nightmare.DescribeMode.VLM_FLAWS,
                        isReady = describeReady,
                        onDescribe = onDescribe,
                        onGetPromptModel = onGetPromptModel,
                        onWrite = { text ->
                            onSetParam(nodeId, name, text)
                            show(text)
                        },
                        negative = true,
                    )
                }
                // ⭐ Enhance (`docs/FLORENCE.md` §7), then Undo in the same slot, Translate's shape; the positive prompt only.
                // ⚠ An empty box has nothing to rewrite, but a character swap takes a second picture in place of a name.
                if (name == "prompt" && onEnhance != null && (current.isNotBlank() || enhancePicture?.swaps == true && LocalSwapPrompt.current != null)) {
                    EnhanceToggle(
                        prompt = current,
                        family = enhanceFamily,
                        picture = enhancePicture,
                        onEnhance = { seed, picture, done -> onEnhance(nodeId, name, seed, picture, done) },
                        onSwap = LocalSwapPrompt.current?.takeIf { enhancePicture?.listsSwap == true }?.let { f -> { second, done -> f(nodeId, name, second, done) } },
                        onGetPromptModel = onGetPromptModel,
                        onWrite = { text ->
                            onSetParam(nodeId, name, text)
                            show(text)
                        },
                    )
                }
                }
                val undo = translated[w.name]?.takeIf { it.second == current }
                val canTranslate = onTranslate != null && undo == null &&
                    remember(current) { com.abrah.nightmare.PromptTranslate.detect(current) } != null
                if (onTranslate != null && (undo != null || canTranslate)) {
                    TranslateToggle(
                        undo = undo != null,
                        onClick = {
                            if (undo != null) {
                                onSetParam(nodeId, name, undo.first)
                                show(undo.first)
                                translated = translated - name
                            } else {
                                val original = current
                                onTranslate(nodeId, name) { english ->
                                    translated = translated + (name to (original to english))
                                    show(english)
                                }
                            }
                        },
                    )
                }
                if (rolls != null) RollToggle(rolls, nodeId, current, seeded) { text ->
                    rolled = true
                    history.record(current, System.currentTimeMillis(), coalesce = false)
                    historyTick++
                    onSetParam(nodeId, name, text)
                }
                }
            }
            }
            if (batchable && !com.abrah.nightmare.BatchParams.isList(w.name)) {
                BatchToggle(
                    armed = com.abrah.nightmare.BatchParams.armed(node, w.name),
                    onClick = { batching = w },
                )
            }
            }        }
        }
        }
        knobList()

        // ⚠ No "inputs: prompt ← prompt" line (removed 1.6.193, the user): the wires are on the canvas, and a
        // sheet that repeats them only takes height. A wire is a gesture there, never edited here.

        // ⭐ Reset / Delete / Reset defaults and their confirms: [NodeActionsFooter], OUT of this function on
        // purpose (`notes/HANDOFF.md` §3b: R8 builds a class ART rejects once this body grows; 1.6.212 tipped it).
        NodeActionsFooter(
            nodeId = nodeId, nodeActions = nodeActions, isImage = node.type == "core.image",
            isSampler = type is com.abrah.nightmare.SdSampler,
            onReset = onReset, onResetDefaults = onResetDefaults, onDelete = onDelete,
        )
    }
}

/** ⭐ Pure: whether prompt [node]'s [knob] is a negative that is [model]'s own text to the letter: nobody typed it. An empty one is not. */
internal fun foldsNegative(node: com.abrah.nightmare.Node, knob: String, model: com.abrah.nightmare.ModelSpec?): Boolean =
    knob == "negative" && node.type == com.abrah.nightmare.PromptNode.name && model != null &&
        node.params[knob].orEmpty().let { it.isNotBlank() && it == model.starterNegative }

/** ⭐ Pure: the single picture model prompt node [nodeId] feeds ([com.abrah.nightmare.PromptPrefix] is applied there), or null. */
internal fun prefixModelFor(graph: com.abrah.nightmare.Graph, nodeId: String): com.abrah.nightmare.ModelSpec? =
    graph.nodes.filter { n ->
        com.abrah.nightmare.isSampler(n.type) && n.type !in com.abrah.nightmare.WAN_TYPES && n.inputs.values.any { it.node == nodeId }
    }.mapNotNull { com.abrah.nightmare.ModelCatalog.byId(it.params["model"].orEmpty()) }.distinct().singleOrNull()

/**
 * ⭐ A model's fixed prompt (Saved #8843): its toggle on the prompt's title line ([PrefixToggle]), its field above the prompt it goes
 * before ([PromptPrefixField]), saved per model as it is typed. ⚠ Kept on the phone, not in the flow ([com.abrah.nightmare.PromptPrefix]).
 */
internal class PrefixFold(val spec: com.abrah.nightmare.ModelSpec, private val context: android.content.Context, nodeId: String, /** ⭐ Its toggle stands on the pills' line ([rememberPrefixFolds]), not on the title's. */ val onPills: Boolean = false) {
    private val key = nodeId to spec.id
    var text by mutableStateOf(com.abrah.nightmare.PromptPrefix.get(context, spec.id))
        private set

    // ⭐ Folded until a person uses it (the user, 2026-12-22): open when this model has one, closed next time once it is
    // cleared. ⚠ Never folded WHILE it is being cleared: the field would go from under the keyboard.
    // ⭐ Folded by hand it stays folded, on every visit to this node, until another flow opens ([folded]).
    private var used by mutableStateOf(text.isNotBlank())
    val open get() = used && key !in folded

    fun toggle() {
        if (!open) { used = true; folded.remove(key) } else if (text.isBlank()) used = false else folded[key] = true
    }

    fun type(v: String) { text = v; com.abrah.nightmare.PromptPrefix.set(context, spec.id, v) }

    companion object {
        /** Node and model of every prefix folded by hand in the open flow; `HarnessViewModel.openWorkflow` empties it. */
        internal val folded = androidx.compose.runtime.mutableStateMapOf<Pair<String, String>, Boolean>()
    }
}

/** The open flow's folds whose toggle is on the pills' line, by node ([rememberPrefixFolds]). */
private val LocalPrefixFolds = androidx.compose.runtime.compositionLocalOf<Map<String, PrefixFold>> { emptyMap() }

/**
 * ⭐ Sideways in pages the lit pill says "prompt" already, so the title's line goes and the Prefix stands at the pills' right end (2026-12-30).
 * ⚠ Made here and not on the page: the toggle and the field it opens must be one fold.
 */
@Composable
private fun rememberPrefixFolds(on: Boolean, graph: com.abrah.nightmare.Graph, nodes: List<com.abrah.nightmare.Node>): Map<String, PrefixFold> {
    val context = LocalContext.current.applicationContext
    val specs = if (!on) emptyList() else nodes.filter { it.type == com.abrah.nightmare.PromptNode.name }.mapNotNull { n -> prefixModelFor(graph, n.id)?.let { n.id to it } }
    return remember(specs.map { (id, spec) -> id to spec.id }) { specs.associate { (id, spec) -> id to PrefixFold(spec, context, id, onPills = true) } }
}

/** ⭐ Null for a node that is not a prompt of one picture model ([prefixModelFor]). */
@Composable
internal fun rememberPrefixFold(node: com.abrah.nightmare.Node, spec: com.abrah.nightmare.ModelSpec?): PrefixFold? {
    LocalPrefixFolds.current[node.id]?.let { return it }
    val context = LocalContext.current.applicationContext
    return remember(node.id, spec?.id) { spec?.takeIf { node.type == com.abrah.nightmare.PromptNode.name }?.let { PrefixFold(it, context, node.id) } }
}

/**
 * ⭐ On the title's line, at its end (the user's mark, 2026-12-30): a row of its own cost the prompt 60dp.
 * ⚠ Closed over a prefix that is set, it wears a dot and TalkBack reads the prefix: every Run still uses it.
 * ⚠ [modifier] gives the room, and it stands at its end: on a line of its own under a long title too.
 */
@Composable
internal fun PrefixToggle(fold: PrefixFold?, modifier: Modifier = Modifier) {
    if (fold == null) return
    val hidden = fold.text.takeIf { !fold.open && it.isNotBlank() }
    val state = listOfNotNull(stringResource(if (fold.open) R.string.fold_expanded else R.string.fold_collapsed), hidden).joinToString(", ")
    Row(modifier, horizontalArrangement = Arrangement.End) { Row(
        Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(com.abrah.nightmare.ui.Radius.button))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = fold::toggle)
            .semantics { stateDescription = state }
            .heightIn(min = com.abrah.nightmare.ui.notUnder(32.dp, 32.dp)).padding(start = 4.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (fold.open) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(stringResource(R.string.prompt_prefix_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 4.dp))
        if (hidden != null) androidx.compose.foundation.layout.Box(
            Modifier.padding(start = 6.dp).size(8.dp).background(MaterialTheme.studio.accentText, androidx.compose.foundation.shape.CircleShape),
        )
    } }
}

@Composable
internal fun PromptPrefixField(fold: PrefixFold?) {
    if (fold?.open != true) return
    // ⚠ One line, its explanation only while it is being typed in: a full box with two lines of hint above every prompt
    // pushed the prompt itself down the page. ⚠ In two columns it stays one line: no height changes there while a person types ([TypingBar]).
    var focused by remember { mutableStateOf(false) }
    val still = LocalTypingBar.current != null
    StudioTextField(
        value = fold.text,
        onValueChange = fold::type,
        label = { Text(stringResource(R.string.prompt_prefix_label, fold.spec.label)) },
        supportingText = if (focused) ({ Text(stringResource(R.string.prompt_prefix_hint), style = NoteTextStyle) }) else null,
        singleLine = !focused,
        maxLines = if (focused) 3 else 1,
        compact = true, // ⚠ Both ways: a field that changed kind as it is pressed would lose the keyboard.
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused && !still },
    )
}

/** What a text box is given: the caret at the end for the one typed in, else at the start, for a box shows the part its caret is in. */
private fun boxText(text: String, typing: Boolean) = TextFieldValue(text, TextRange(if (typing) text.length else 0))

/**
 * ⭐ A long prompt shows its first lines until it is typed in, and again after that. ⚠ Focus that comes without a finger (a keyboard, a
 * screen reader) goes to the END of the text, as a tap on the canvas does; a finger's caret is where it touched, the very start too.
 * ⭐ …and the line touched is what the page keeps above the keyboard ([touched]): of a high box it showed any part, the line not among them.
 */
private class BoxCaret(private val value: androidx.compose.runtime.MutableState<TextFieldValue>, private val prose: Boolean) {
    private var finger = false
    private var focused = false
    private var touched: androidx.compose.ui.geometry.Rect? = null

    fun modifier(onFocus: (Boolean) -> Unit): Modifier = Modifier.focusProperties { touched?.let { focusRect = it } }.onFocusChanged {
        val was = focused
        focused = it.isFocused
        if (!focused) touched = null
        onFocus(focused)
        val v = value.value
        if (prose && was != focused) {
            if (!focused) value.value = boxText(v.text, typing = false)
            else if (!finger && v.selection == TextRange.Zero) value.value = boxText(v.text, typing = true)
        }
    }.pointerInput(this) {
        awaitEachGesture {
            val y = awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial).position.y
            finger = true
            // A line and the air round it, in the page's own size.
            touched = androidx.compose.ui.geometry.Rect(0f, (y - 20.dp.toPx()).coerceAtLeast(0f), size.width.toFloat(), (y + 20.dp.toPx()).coerceAtMost(size.height.toFloat()))
            // ⚠ The last pass: the field takes its focus in the one before, as the finger goes up.
            try { do { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Final) } while (e.changes.any { it.pressed }) } finally { finger = false }
        }
    }
}

/** ⭐ The tag toolbar and the suggestions over it ([PromptToolbar]), for the box [value] is. ⚠ Outside [NodeInspectorBody], as every block that can be. */
@Composable
private fun ProseTools(
    value: androidx.compose.runtime.MutableState<TextFieldValue>, history: com.abrah.nightmare.PromptTags.History,
    /** Read, so that Back and Forward are drawn anew with it. */
    steps: () -> Int, onStep: () -> Unit, loraHint: com.abrah.nightmare.PromptLoras.Hint?, onWrite: (String) -> Unit,
) {
    val put: (TextFieldValue) -> Unit = { onStep(); value.value = it; onWrite(it.text) }
    val apply: ((String, Int) -> Pair<String, Int>?) -> Unit = { edit ->
        val v = value.value
        edit(v.text, v.selection.start)?.let { (text, caret) ->
            history.record(v.text, System.currentTimeMillis(), coalesce = false)
            put(TextFieldValue(text, TextRange(caret)))
        }
    }
    val jump: (String?) -> Unit = { text -> if (text != null) put(TextFieldValue(text, TextRange(com.abrah.nightmare.PromptTags.caretAfter(value.value.text, text)))) }
    // ⭐ Tag autocomplete ([com.abrah.nightmare.TagDictionary]), above the toolbar.
    // ⚠ One Column: the slot is a Box, and two children would overlap.
    Column {
        // ⭐ Inside a `<lora:` tag the row offers LoRAs instead of tags (GitHub #19).
        val openLora = com.abrah.nightmare.PromptLoras.openTagAt(value.value.text, value.value.selection.start)
        if (openLora != null) {
            LoraSuggestions(openLora, loraHint) { file ->
                val v = value.value
                val (text, from, to) = com.abrah.nightmare.PromptLoras.complete(v.text, openLora, v.selection.start, file)
                history.record(v.text, System.currentTimeMillis(), coalesce = false)
                // ⚠ The strength SELECTED: the next keystroke types over it.
                put(TextFieldValue(text, TextRange(from, to)))
            }
        } else TagSuggestions(value.value) { range, tag -> apply { t, _ -> com.abrah.nightmare.TagDictionary.complete(t, range, tag) } }
        PromptToolbar(
            canUndo = steps() >= 0 && history.canUndo,
            canRedo = steps() >= 0 && history.canRedo,
            onHeavier = { apply { t, c -> com.abrah.nightmare.PromptTags.adjustWeight(t, c, 0.1) } },
            onLighter = { apply { t, c -> com.abrah.nightmare.PromptTags.adjustWeight(t, c, -0.1) } },
            onDelete = { apply(com.abrah.nightmare.PromptTags::deleteTag) },
            onAdd = { apply(com.abrah.nightmare.PromptTags::addTagAfter) },
            onUndo = { jump(history.undo(value.value.text)) },
            onRedo = { jump(history.redo(value.value.text)) },
        )
    }
}

/** ⭐ The lines a prompt box opens with: 3, and 2 at the Default view's smallest sizes. */
@Composable
@androidx.compose.runtime.ReadOnlyComposable
private fun proseLines(): Int = if (com.abrah.nightmare.ui.zoomHere().scale < 0.86f) 2 else 3

/**
 * ⭐ The icons on a text box's upper border. ⚠ In half a phone's width three stand there, and a prompt has up to six: there they have lines of
 * their own over the box, which goes down by their height ([CountSpot.over]).
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun BorderIcons(spot: CountSpot, close: Boolean, modifier: Modifier, icons: @Composable () -> Unit) {
    // ⚠ At 60 % the half is as wide to them as a small phone, and they are back on the border.
    if (com.abrah.nightmare.ui.LocalHalfWidth.current && com.abrah.nightmare.ui.zoomHere().scale > 0.65f) androidx.compose.foundation.layout.FlowRow(
        modifier.onGloballyPositioned { spot.over = it.size.height },
        horizontalArrangement = Arrangement.spacedBy((-4).dp, Alignment.End),
    ) { icons() } else {
        androidx.compose.runtime.SideEffect { spot.over = 0 }
        Row(
            modifier.onGloballyPositioned { spot.icons = it.positionInParent().x.toInt() },
            if (close) Arrangement.spacedBy((-4).dp) else Arrangement.Start, Alignment.CenterVertically,
        ) { icons() }
    }
}

/** ⭐ The line under a text box: why it is locked, else its one short line. ⚠ Outside [NodeInspectorBody], as every block that can be. */
@Composable
private fun ProseNote(w: Widget, why: String?, promptHint: Int?) {
    val line = why ?: proseLine(w, promptHint)
    // ⚠ Not error red: a LOCKED knob is information, not a failure (`docs/UI.md` §8.5).
    if (line != null) Text(line, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun proseLine(w: Widget, promptHint: Int?): String? {
    val own = promptHint?.takeIf { w.name == "prompt" }
    return if (own != null && own != R.string.hint_prompt_h3) stringResource(own) else if (own != null) null else w.localizedNote()
}

/** ⭐ Whether a line stands under the box anyway, for the count ([CountLine]). ⚠ [editing]: the toolbar has the note's place, its own [arrows] too. */
@Composable
private fun lineUnder(w: Widget, promptHint: Int?, arrows: Boolean, editing: Boolean): Boolean =
    w.name != com.abrah.nightmare.npu.WanParts.PART_PROMPTS && !editing && (arrows || proseLine(w, promptHint) != null)

/** ⭐ A text box's (i), first in the row on its border: MiniMax H3's sections on a prompt that feeds it, else the box's own text. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ProseInfo(w: Widget, promptHint: Int?) {
    val text = if (w.name == "prompt" && promptHint == R.string.hint_prompt_h3) stringResource(promptHint) else w.localizedHint()
    // ⚠ The look and the place of [PromptExpandButton] beside it: bare, the field's border ran through it.
    if (text != null) androidx.compose.material3.Surface(
        color = androidx.compose.material3.BottomSheetDefaults.ContainerColor,
        shape = androidx.compose.foundation.shape.CircleShape,
        modifier = Modifier.padding(end = 8.dp).offset(y = (-8).dp),
    ) {
        Box(Modifier.size(com.abrah.nightmare.ui.notUnder(32.dp, 32.dp)), contentAlignment = Alignment.Center) { com.abrah.nightmare.ui.InfoBubble(w.name.localizedKnobLabel(), text) }
    }
}

/** ⭐ Whether prompt node [nodeId] feeds a Music node ([com.abrah.nightmare.music.MusicNode]). */
private fun feedsMusic(graph: com.abrah.nightmare.Graph, nodeId: String): Boolean =
    graph.nodes.any { n -> n.type == com.abrah.nightmare.music.MusicNode.name && n.inputs.values.any { it.node == nodeId } }

/**
 * ⭐ GitHub #203: a prompt into Wan 2.2 Turbo with no picture wired says to describe the background and the light too: with
 * a picture the clip takes both from it, so image to video says nothing.
 */
internal fun feedsWanTextToVideo(graph: com.abrah.nightmare.Graph, nodeId: String): Boolean =
    graph.nodes.any { n ->
        n.type == com.abrah.nightmare.npu.WanVideoNode.name && n.inputs["image"] == null && n.inputs["prompt"]?.node == nodeId
    }

/**
 * ⭐ The Default view, top to bottom: when a run ends while the list is scrolled away from its result (the prompt in
 * view, say), a round button offers the way back. One tap scrolls to the result and the button goes; scrolling there
 * by hand hides it too (the user, 2026-12-09).
 */
@Composable
private fun JumpToResult(
    list: androidx.compose.foundation.lazy.LazyListState,
    index: Int,
    running: Boolean,
    onJump: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var offered by remember { mutableStateOf(false) }
    var wasRunning by remember { mutableStateOf(false) }
    val inView by remember(index) {
        androidx.compose.runtime.derivedStateOf { list.layoutInfo.visibleItemsInfo.any { it.index == index } }
    }
    LaunchedEffect(running) {
        if (wasRunning && !running && !inView) offered = true
        if (running) offered = false
        wasRunning = running
    }
    LaunchedEffect(inView) { if (inView) offered = false }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // ⭐ The user, 2026-12-09: an arrow pointing at the result (not a reload icon), centred, blinking, see-through.
    // Down when the result is below what is on screen, up when above.
    val below by remember(index) {
        androidx.compose.runtime.derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) < index }
    }
    androidx.compose.animation.AnimatedVisibility(offered, modifier) {
        // ⚠ The blink lives INSIDE the visible arrow: an endless animation composed while hidden kept every Default-view
        // frame busy, and the screenshot suite waited on it for ever (27 min, 2026-12-09).
        val blink by if (com.abrah.nightmare.ui.LocalCovered.current) remember { androidx.compose.runtime.mutableFloatStateOf(0.85f) }
        else androidx.compose.animation.core.rememberInfiniteTransition(label = "jump").animateFloat(
            initialValue = 0.85f,
            targetValue = 0.3f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                androidx.compose.animation.core.tween(700),
                androidx.compose.animation.core.RepeatMode.Reverse,
            ),
            label = "jumpAlpha",
        )
        HintFilledIconButton(
            onClick = {
                offered = false
                onJump()
                scope.launch { list.animateScrollToItem(index) }
            },
            hint = stringResource(R.string.jump_to_result),
            shape = androidx.compose.foundation.shape.CircleShape,
            colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
            ),
            modifier = Modifier.size(48.dp).graphicsLayer { alpha = blink },
        ) {
            Icon(
                if (below) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                contentDescription = null,
                modifier = Modifier.size(32.dp),
            )
        }
    }
}

/** ⭐ The Model list of sampler [node]: what its type can run ([com.abrah.nightmare.SdSampler.takes]), and with no picture wired no model that only changes one. ⚠ Outside [NodeInspectorBody], as every block that can be. */
internal fun modelsListed(installed: List<CheckpointChoice>, node: com.abrah.nightmare.Node, type: com.abrah.nightmare.NodeType?): List<CheckpointChoice> {
    val inpaint = (type as? com.abrah.nightmare.SdSampler)?.inpaint == true
    return installed.filter { c ->
        val takes = com.abrah.nightmare.ModelCatalog.byId(c.id)?.let { com.abrah.nightmare.SdSampler.takes(inpaint, it, com.abrah.nightmare.DeviceProbe.caps()) }
            ?: (!inpaint || com.abrah.nightmare.SdSampler.canInpaint(c.family))
        takes && com.abrah.nightmare.SdSampler.listed(c.family, node.inputs["image"] != null, c.id == node.params["model"])
    }
}

/** ⭐ Upscale is off and the picture is still an enlarged one: why. ⚠ Outside [NodeInspectorBody], as every block that can be. */
@Composable
private fun staysEnlarged(w: com.abrah.nightmare.Widget, node: com.abrah.nightmare.Node, looks: LooksNav?): String? =
    if (w.name != com.abrah.nightmare.MediaOutputNode.UPSCALE || looks?.staysEnlarged != true || com.abrah.nightmare.MediaOutputNode.autoUpscales(node)) null
    else stringResource(R.string.post_stays_enlarged)
