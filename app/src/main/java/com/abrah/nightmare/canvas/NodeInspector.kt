package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.studio
import com.abrah.nightmare.ui.StudioTextButton
import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.async
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.bringIntoViewRequester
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.ui.layout.ContentScale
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
import com.abrah.nightmare.SizeDemand
import com.abrah.nightmare.requiredOutputSize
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
@OptIn(ExperimentalMaterial3Api::class)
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
    imageFor: (String) -> ImageBitmap? = { null },
    onViewFullscreen: (String) -> Unit = {},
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
    keepDisabledReason: String? = null,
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
    /** ⭐ Apply one post-processing step to the last picture now ([com.abrah.nightmare.HarnessViewModel.applyPostNow]). */
    onApplyPostNow: ((String) -> Unit)? = null,
    /** ⭐⭐⭐ Drop the enlargement, keeping what the node received. */
    onDropEnlargement: ((String) -> Unit)? = null,
    /** ⭐⭐⭐ Drop what the node received, keeping the enlargement. */
    onDropReceived: ((String) -> Unit)? = null,
    /** ⭐⭐ Put a node's knobs back to their defaults — [CanvasState.resetNode]. */
    onReset: ((String) -> Unit)? = null,
    /** ⭐ The Default view's sampler Reset defaults — [CanvasState.resetSamplerDefaults]. */
    onResetDefaults: ((String) -> Unit)? = null,
    /** ⭐ A DiT edit's References row ([ReferencesRow]): add (sampler, uri) and remove (sampler, port). */
    onAddReference: ((String, String) -> Unit)? = null,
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
    onEnhance: ((node: String, param: String, seed: Int, done: (String?) -> Unit) -> Unit)? = null,
    /**
     * ⭐⭐ Describe a picture into words for the prompt (`docs/FLORENCE.md`) —
     * `HarnessViewModel.describePicture`: a canvas image id or a photo URI and a
     * [com.abrah.nightmare.DescribeMode]; [done] gets the text or null. ⚠ Null draws no button.
     */
    onDescribe: ((picture: String, mode: com.abrah.nightmare.DescribeMode, done: (String?) -> Unit) -> Unit)? = null,
    parserInstalled: Boolean = true,
    parserRow: com.abrah.nightmare.ui.ToolRow? = null,
    onInstallParser: (() -> Unit)? = null,
    onDeleteParser: (() -> Unit)? = null,
    onCancelParser: (() -> Unit)? = null,
    poseRow: com.abrah.nightmare.ui.ToolRow? = null,
    onInstallPose: (() -> Unit)? = null,
    onDeletePose: (() -> Unit)? = null,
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
) {
    val ordered = nodeStripOrder(state.workflow)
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
            com.abrah.nightmare.PromptTokens.ensureLoaded(appCtx)
        }
    }

    val here = ordered.indexOfFirst { it.id == nodeId }.coerceAtLeast(0)
    // ⭐⭐ The shared pull-down sheet — its long-pull rule lives there
    // ([com.abrah.nightmare.ui.PullDownSheet]) — or the Nodes view's page.
    // ⭐ One side padding for the pills and the fields: the card's, or the sheet's.
    val gutter = if (inline != null) com.abrah.nightmare.ui.PANEL_PAD else 20.dp
    InspectorFrame(inline, onDismiss) {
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
        // ⭐ One node's page — the pager's and the top-to-bottom list's, so the two cannot differ.
        val pageOf: @Composable (com.abrah.nightmare.Node, Boolean) -> Unit = { node, scrolls ->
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
        // ⭐⭐ What the graph demands of this node, read HERE rather than
        // computed in the body: the body is what the goldens render, and it must
        // stay a function of its arguments.
        val demand =
            if (type?.sizedByConsumer == true) {
                requiredOutputSize(state.workflow.graph, types, nodeId)
            } else {
                SizeDemand.None
            }
        // ⭐ An output wired a clip: no auto upscale, and Upscale dimmed with the same words.
        val clipNoUpscale = if (node.type == com.abrah.nightmare.MediaOutputNode.name &&
            com.abrah.nightmare.MediaOutputNode.takesVideo(state.workflow.graph, node, types)
        ) stringResource(R.string.output_clip_no_upscale) else null
        NodeInspectorBody(
            nodeId, node, type, onSetParam, onSetParams, onEditMask, onDelete,
            runFrame = runFrame,
            runFrameAspect = runFrameAspect,
            onRename = onRename,
            onTapMask = onTapMask,
            scrolls = scrolls,
            // ⭐ The Nodes view keeps a node's page to its settings: Reset / Delete live in Graph
            // (the user, 2026-10-09).
            nodeActions = inline == null,
            gutter = gutter,
            // ⚠ Read HERE, like `demand` above and for the same reason: the body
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
            armedAxes = com.abrah.nightmare.BatchParams.axesOf(state.workflow.graph).size,
            // ⚠ Read HERE for the same reason: what a prompt is measured
            // against depends on what it is WIRED into.
            promptBudget = com.abrah.nightmare.PromptTokens.budgetFor(state.workflow.graph, nodeId),
            // ⭐ The Prompt node a Wan node's parts start from: part 1 of the Part prompts readout ([PartPromptsNote]).
            partMainPrompt = node.inputs["prompt"]?.node?.let { state.workflow.graph.byId[it]?.params?.get("prompt") }.orEmpty(),
            // ⭐ …and so is a prompt's hint: a prompt into MiniMax H3 is read in sections ([com.abrah.nightmare.npu.H3Prompt]).
            promptHint = R.string.hint_prompt_h3.takeIf {
                state.workflow.graph.nodes.any { n -> n.type == com.abrah.nightmare.npu.H3Node.name && n.inputs.values.any { it.node == nodeId } }
            },
            // ⭐ …and so are the LoRAs its chips offer first ([com.abrah.nightmare.PromptLoras.hintFor]).
            loraHint = com.abrah.nightmare.PromptLoras.hintFor(state.workflow.graph, nodeId),
            describePictures = if (onDescribe != null && node.type == com.abrah.nightmare.PromptNode.name) {
                describePictures(state, types, imageFor)
            } else emptyList(),
            describeDefault = com.abrah.nightmare.DescribeMode.defaultFor(state.workflow.graph, nodeId),
            describeVision = com.abrah.nightmare.DescribeMode.visionFor(state.workflow.graph, nodeId)
                .takeIf { com.abrah.nightmare.vlm.VisionDescriber in com.abrah.nightmare.DescribeMode.models },
            installedModels = installedModels,
            onSetModel = onSetModel,
            preview = shownId?.let(imageFor),
            onViewFullscreen = { shownId?.let(onViewFullscreen) },
            // ⭐ Upscale's BEFORE half — see [beforeId] above.
            beforeImage = beforeId?.let(imageFor),
            onViewBeforeFullscreen = { beforeId?.let(onViewFullscreen) },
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
                        // ⭐⭐⭐ **Keep is LIVE on the Received picture even when
                        // autosave is on** — the user's call, 2026-09-22.
                        //
                        // ⚠⚠ `keepDisabledReason` says "autosave already kept
                        // this". Autosave keeps the node's RESULT, which is the
                        // Made picture below; the un-enlarged one is not in
                        // Results and this row is the only way to put it there.
                        // Dimming it here disabled the one button that had
                        // something left to do.
                        keepDisabledReason = null,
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
            compareSource = if (node.type == "core.output") {
                node.inputs["media"]?.node?.let { state.pictureInto(it, types) }?.let(imageFor)
            } else null,
            compareRect = if (node.type == "core.output") {
                node.inputs["media"]?.node?.let { state.workflow.graph.byId[it] }?.let(::cropRectOf)
            } else null,
            // ⭐⭐ FLUX.2's reference, resolved through the SAME `pictureInto`
            // the base uses — it takes the port as an argument precisely so a
            // second picture into one node does not need a second rule.
            refSource = state.pictureInto(nodeId, types, port = "reference")?.let(imageFor),
            // ⭐ SD 1.5 Swap's ControlNet picture — the same rule, a third port.
            controlSource = state.pictureInto(
                nodeId, types, port = com.abrah.nightmare.SdSampler.CONTROL,
            )?.let(imageFor),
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
            // ⭐ An Output fed by a video node draws no picture post-processing (the user's call, Saved #7156).
            videoSource = node.inputs.values.any { s -> state.workflow.graph.byId[s.node]?.type in com.abrah.nightmare.VIDEO_SAMPLER_TYPES },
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
            keepDisabledReason = keepDisabledReason,
            onDisabledAction = onDisabledAction,
            onClearOutput = previewId?.takeIf { node.type !in com.abrah.nightmare.PICKED_TYPES }
                ?.let { { onClearOutput(nodeId) } },
            demand = demand,
            autoUpscaleLocked = clipNoUpscale,
            seed = seedFor(state.workflow.graph, nodeId) { status[it]?.detail },
            // ⭐⭐ The lock beside it — the SAME toggle the fullscreen viewer
            // draws ([seedLock]); asked for on the output inspector 2026-09-23.
            seedLock = seedLock(state.workflow.graph, nodeId) { status[it]?.detail },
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
                        val now = state.workflow.graph.byId[pid]?.params?.get("prompt").orEmpty()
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
            onDescribe = onDescribe,
            parserInstalled = parserInstalled,
            parserRow = parserRow,
            onInstallParser = onInstallParser,
            onDeleteParser = onDeleteParser,
            onCancelParser = onCancelParser,
            poseRow = poseRow,
            onInstallPose = onInstallPose,
            onDeletePose = onDeletePose,
            depthRow = depthRow,
            onInstallDepth = onInstallDepth,
            onDeleteDepth = onDeleteDepth,
            cnRows = cnRows,
            onInstallControlNet = onInstallControlNet,
            onDeleteControlNet = onDeleteControlNet,
            busy = busy,
            onReset = onReset,
            onResetDefaults = onResetDefaults,
            references = if (onAddReference == null || !nodeShowsReferences(node, types)) null else
                state.referencePorts(nodeId, types).mapNotNull { port ->
                    node.inputs[port]?.let { src -> ReferenceSlot(port, src.node, state.pictureInto(nodeId, types, port)?.let(imageFor)) }
                },
            referenceRoomless = if (!nodeShowsReferences(node, types)) null else {
                val ctx = LocalContext.current
                remember(nodeId, node.params["width"], node.params["height"], node.inputs.size) {
                    referenceRoomless(
                        ctx,
                        node.params["width"]?.toIntOrNull() ?: 1024, node.params["height"]?.toIntOrNull() ?: 1024,
                        state.referencePorts(nodeId, types).count { node.inputs[it] != null },
                    )
                }
            },
            onAddReference = onAddReference?.let { f -> { uri: String -> f(nodeId, uri) } },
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
            onApplyPostNow = onApplyPostNow,
            // ⚠⚠ Dimmed only while an enlargement is ON the node — the user's
            // call, 2026-09-23: after the Made picture is binned, the Received
            // one must be upscalable again, even with the box still ticked.
            upscaleDisabledReason =
                if (clipNoUpscale != null || nodeId in clipNodes(state.workflow.graph, state.videos)) {
                    clipNoUpscale ?: stringResource(R.string.output_clip_no_upscale)
                } else if (com.abrah.nightmare.MediaOutputNode.autoUpscales(node) && beforeId != null) {
                    stringResource(R.string.output_auto_upscale_on)
                } else null,
            onInfo = detailsOf?.takeIf { previewId != null }?.let { d -> { d(nodeId) } },
        )
        if (showingBeforeInfo && detailsOf != null) {
            com.abrah.nightmare.ui.ResultInfoDialog(detailsOf(nodeId)) {
                showingBeforeInfo = false
            }
        }
        }
        if (vertical) {
            // ⭐ Top to bottom (Settings → Nodes view): no pills, no pages — each node's own
            // title heads it as the list scrolls.
            // ⭐ Lazy, so the list can be turned to a node — the output, after a Run.
            val list = androidx.compose.foundation.lazy.rememberLazyListState()
            LaunchedEffect(nodeId) {
                val i = ordered.indexOfFirst { it.id == nodeId }
                if (i > 0) list.animateScrollToItem(i)
            }
            androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f).fadingEdges(list), state = list) {
                ordered.forEachIndexed { i, n ->
                    item(key = n.id) {
                        if (i > 0) androidx.compose.material3.HorizontalDivider(Modifier.padding(horizontal = gutter, vertical = 4.dp))
                        pageOf(n, false)
                    }
                }
            }
        } else {
        com.abrah.nightmare.ui.SwipeTabs(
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
            edge = if (inline != null) com.abrah.nightmare.ui.PANEL_PAD else 4.dp,
            initialPage = here,
            onPage = { i -> ordered.getOrNull(i)?.let { onInspectNode(it.id) } },
            // ⚠ weight, not fillMaxHeight: the pinned Run bar below takes its
            // height first, and the pages scroll above it.
            modifier = Modifier.weight(1f),
        ) { page ->
            ordered.getOrNull(page)?.let { pageOf(it, true) }
        }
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
        val typingSideways = com.abrah.nightmare.ui.shortWindow() &&
            WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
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
 * ⭐ The node types whose inspector draws a FRAMING view, and the ones that
 * draw a PAINTING view.
 *
 * ⚠⚠ Sets rather than `==`, because the answer stopped being one type on
 * 2026-09-15: the fused sampler frames and paints as well (§5.7). FOUR places
 * ask this question — the two editors and the two "nothing wired yet" notes —
 * and they must all ask the same list.
 */
/**
 * ⭐⭐⭐ Knobs the fused sampler hides, because nothing they do could apply.
 *
 * `docs/ARCHITECTURE.md` §5.7: the rework moved ten nodes of complexity into one
 * node, and the bill for that lands in this sheet. Fifteen knobs in a column,
 * four of them meaningless until a photo is wired, is a worse interface than the
 * ten nodes were.
 *
 * ⚠⚠ Hidden, never disabled. A greyed control still costs a line and still
 * invites a tap; the honest version of "this cannot apply" is an absence, and
 * the knob returns the moment the wire that gives it meaning is drawn.
 *
 * ⚠⚠⚠ **The rectangle is hidden on EVERY node that draws a framing view**,
 * which is [FRAMES] and not just the SD samplers. `image.crop` was excused on
 * the reasoning that there "the rectangle IS the node's whole content" — which
 * was a reason to keep the numbers when the crop node had no editor, and stopped
 * being one the day it got the same [CropEditor] the samplers have. So `x`, `y`,
 * `Width`, `Height` and a **"Crop locked" checkbox** sat under the picture on
 * the crop node and on the video sampler, restating the control above them and
 * duplicating the padlock in the section title. Reported from the phone,
 * 2026-09-15: *"dont expose X, Y, Width, Height etc for all croppers. and why
 * tf is there a Crop locked checkbox?"*.
 *
 * ⚠⚠ It is the N−1-of-N rule again (`docs/ARCHITECTURE.md` §5.6): one
 * surface honoured the rule, the others did not, and the ones that did not are
 * where the finger went.
 */
/**
 * ⭐ An image sampler's Scheduler, seed and CFG, folded under one header ABOVE More options, closed by default (the
 * user's call, 2026-10-25); closed, the header shows their values. The seed's padlock above Run stays where it is.
 */
internal val SAMPLING_KNOBS = setOf("scheduler", "seed", "cfg", com.abrah.nightmare.SdSampler.SHIFT)

/** ⭐ A sampler's after-render knobs, drawn under [MoreOptionsHeader]. */
internal val MORE_OPTIONS = setOf(
    com.abrah.nightmare.detail.Detailer.FIX_FACES, com.abrah.nightmare.detail.Detailer.FIX_HANDS,
    com.abrah.nightmare.detail.Detailer.DETAIL_DENOISE, com.abrah.nightmare.detail.Detailer.FIX_SEED,
    com.abrah.nightmare.SdSampler.HIRES, com.abrah.nightmare.SdSampler.ENLARGE,
    com.abrah.nightmare.SdSampler.MATCH_COLORS,
    com.abrah.nightmare.SdSampler.SUBSEED, com.abrah.nightmare.SdSampler.SUBSEED_STRENGTH,
)

/**
 * ⭐ The Output node's after-render knobs, folded the same way under **Post-processing** (the user's call,
 * 2026-10-23): Autosave stays out, it is what the node is for.
 */
internal val OUTPUT_POST = setOf(
    com.abrah.nightmare.MediaOutputNode.UPSCALE, com.abrah.nightmare.MediaOutputNode.UPSCALER, com.abrah.nightmare.MediaOutputNode.SCALE,
    com.abrah.nightmare.MediaOutputNode.AUTO_COLOR, com.abrah.nightmare.MediaOutputNode.ADJUST,
    com.abrah.nightmare.MediaOutputNode.BRIGHTNESS, com.abrah.nightmare.MediaOutputNode.CONTRAST, com.abrah.nightmare.MediaOutputNode.SATURATION, com.abrah.nightmare.MediaOutputNode.WARMTH,
)

/** ⭐ The Output switches drawn as cards ([OutputPostCard]), in the knob order. */
internal val OUTPUT_POST_CARDS = setOf(com.abrah.nightmare.MediaOutputNode.UPSCALE, com.abrah.nightmare.MediaOutputNode.AUTO_COLOR, com.abrah.nightmare.MediaOutputNode.ADJUST)

/**
 * ⭐⭐ Each card's SETTINGS, drawn in its popup and never on the page (the user's call, 2026-10-23: drawn under the cards,
 * the upscaler and the four sliders took the whole sheet). Colour correction has none, so its button applies at once.
 */
internal val OUTPUT_POST_SETTINGS = mapOf(
    com.abrah.nightmare.MediaOutputNode.UPSCALE to listOf(com.abrah.nightmare.MediaOutputNode.UPSCALER, com.abrah.nightmare.MediaOutputNode.SCALE),
    com.abrah.nightmare.MediaOutputNode.ADJUST to listOf(
        com.abrah.nightmare.MediaOutputNode.BRIGHTNESS, com.abrah.nightmare.MediaOutputNode.CONTRAST,
        com.abrah.nightmare.MediaOutputNode.SATURATION, com.abrah.nightmare.MediaOutputNode.WARMTH,
    ),
)

/** ⭐ An upscaler id in words: the catalogue's label, as the Models tab names it. */
@Composable
private fun upscalerName(id: String): String {
    val spec = com.abrah.nightmare.UpscalerCatalog.ALL.firstOrNull { it.id == id } ?: return id
    return spec.labelRes?.let { stringResource(it) } ?: spec.label
}

/**
 * ⭐ What a card's settings are set to, one line, so nothing that changes the picture is out of sight while
 * they sit in the popup. Null when there is nothing to say (Adjust colours with every slider at 0).
 */
@Composable
private fun outputPostSummary(card: String, widgets: List<Widget>, params: Map<String, String>): String? {
    fun value(name: String) = params[name] ?: widgets.firstOrNull { it.name == name }?.default.orEmpty()
    return when (card) {
        com.abrah.nightmare.MediaOutputNode.UPSCALE ->
            upscalerName(value(com.abrah.nightmare.MediaOutputNode.UPSCALER)) + " · " + value(com.abrah.nightmare.MediaOutputNode.SCALE)
        com.abrah.nightmare.MediaOutputNode.ADJUST -> OUTPUT_POST_SETTINGS.getValue(card).mapNotNull { name ->
            val v = value(name).toFloatOrNull()?.takeIf { kotlin.math.abs(it) >= 0.005f } ?: return@mapNotNull null
            name.localizedKnobLabel() + " " + "%+.2f".format(java.util.Locale.ROOT, v)
        }.joinToString(" · ").ifEmpty { null }
        else -> null
    }
}

/** ⭐ One setting inside a card's popup: the SAME [Chooser] and [SliderRow] the knob list draws. */
@Composable
private fun OutputPostSetting(w: Widget, current: String, onSet: (String) -> Unit) {
    val options = w.options
    if (options != null) {
        val upscaler = w.name == com.abrah.nightmare.MediaOutputNode.UPSCALER
        val names = options.map { if (upscaler) upscalerName(it) else it }
        Chooser(
            label = w.name.localizedKnobLabel(),
            hint = w.localizedHint(),
            options = names,
            current = names.getOrNull(options.indexOf(current)) ?: current,
            onPick = { label -> onSet(options.getOrNull(names.indexOf(label)) ?: label) },
        )
    } else SliderRow(widget = w, current = current, onSet = onSet)
}

/**
 * ⭐⭐ One post-processing step on the Output node, as the user's mock (2026-10-23): an icon tile, the name and what it
 * is set to, then **After every Run** (the switch, [com.abrah.nightmare.ui.SwitchRow]) beside a button.
 *
 * ⭐ The button: with [settings], a POPUP holding them and the apply ([com.abrah.nightmare.HarnessViewModel.applyPostNow]:
 * no render, no seed locked); without (Colour correction), it applies at once. ⚠ The settings are never drawn on the
 * page: under the cards they took every line of the sheet (the user, 2026-10-23).
 */
@Composable
private fun OutputPostCard(
    name: String,
    checked: Boolean,
    enabled: Boolean,
    locked: String?,
    divider: Boolean,
    onChange: (Boolean) -> Unit,
    onNow: (() -> Unit)?,
    busy: Boolean,
    summary: String? = null,
    settings: (@Composable () -> Unit)? = null,
) {
    val (icon, title, desc, button) = when (name) {
        com.abrah.nightmare.MediaOutputNode.UPSCALE -> listOf(com.abrah.nightmare.ui.UpscaleIcon, R.string.post_upscale_title, R.string.post_upscale_desc, R.string.post_upscale_now)
        com.abrah.nightmare.MediaOutputNode.AUTO_COLOR -> listOf(com.abrah.nightmare.ui.SparkleIcon, R.string.post_colour_title, R.string.post_colour_desc, R.string.post_colour_now)
        else -> listOf(com.abrah.nightmare.ui.TuneIcon, R.string.post_adjust_title, R.string.post_adjust_desc, R.string.post_adjust_now)
    }
    var open by remember(name) { mutableStateOf(false) }
    if (open && settings != null) androidx.compose.material3.AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(title as Int)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(com.abrah.nightmare.ui.Space.m),
            ) {
                Text(stringResource(desc as Int), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                settings()
            }
        },
        // ⚠ The settings are written as they move, so Done keeps them; the apply is the one primary.
        dismissButton = if (onNow == null) null else {
            { com.abrah.nightmare.ui.StudioOutlinedButton(onClick = { open = false }) { Text(stringResource(R.string.crop_done)) } }
        },
        confirmButton = {
            if (onNow != null) com.abrah.nightmare.ui.StudioButton(onClick = { open = false; onNow() }, enabled = enabled && !busy) {
                Text(stringResource(button as Int))
            } else com.abrah.nightmare.ui.StudioButton(onClick = { open = false }) { Text(stringResource(R.string.crop_done)) }
        },
    )
    if (divider) androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(com.abrah.nightmare.ui.Radius.control))
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon as androidx.compose.ui.graphics.vector.ImageVector, contentDescription = null, tint = MaterialTheme.studio.accentText)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(title as Int), style = MaterialTheme.typography.titleMedium)
                // ⭐ What it is set to, in the accent; what it does when there is nothing to report.
                if (locked == null && summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.studio.accentText)
                else Text(locked ?: stringResource(desc as Int), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // ⚠ SpaceBetween, the button at the end: the switch row is WEIGHTED (fill = false), so it is measured after the
        // button and gives way first. Unweighted it took its full width and broke the button's word at 320dp ("Ups cale").
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            // ⚠ Hugging its label, so the three cards' switches line up whatever their buttons' widths.
            com.abrah.nightmare.ui.SwitchRow(
                stringResource(R.string.post_every_run), null, checked, onChange,
                modifier = Modifier.weight(1f, fill = false).padding(end = 12.dp), enabled = enabled, hug = true,
            )
            // ⚠ Opening the settings is allowed mid-run; only the apply inside waits for it.
            // ⚠ ONE minimum width for the three buttons, so the switches beside them sit at one x on a narrow phone too.
            val buttonWidth = Modifier.widthIn(min = 128.dp)
            if (settings != null) com.abrah.nightmare.ui.StudioOutlinedButton(onClick = { open = true }, modifier = buttonWidth, enabled = enabled) {
                Text(stringResource(button as Int))
            } else if (onNow != null) com.abrah.nightmare.ui.StudioOutlinedButton(onClick = onNow, modifier = buttonWidth, enabled = enabled && !busy) {
                Text(stringResource(button as Int))
            }
        }
    }
}

/**
 * ⭐ The fold's header: the LoRA picker's folder row (chevron right or down, `titleSmall`), and under it,
 * while closed, which of the knobs inside are on.
 */
@Composable
internal fun MoreOptionsHeader(
    open: Boolean,
    on: List<String>,
    onToggle: () -> Unit,
    title: Int = R.string.more_options,
    /** ⭐ Shown under a CLOSED header instead of [on]: what the knobs inside are set to. */
    summary: String? = null,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 4.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (open) Icons.Filled.KeyboardArrowDown
                else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
        if (!open && summary != null) Text(
            summary,
            style = NoteTextStyle,
            color = MaterialTheme.studio.accentText,
            modifier = Modifier.padding(start = 30.dp),
        ) else if (!open && on.isNotEmpty()) Text(
            stringResource(R.string.more_options_on, on.joinToString(", ")),
            style = NoteTextStyle,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 30.dp),
        )
    }
}

internal fun hiddenKnob(node: com.abrah.nightmare.Node, name: String): Boolean {
    // ⚠ The framing rectangle and the mask ops belong to their EDITOR, on every
    // node that draws one — asked first, because the checks below are about the
    // sampler's own conditional knobs.
    if (node.type in FRAMES &&
        name in setOf("x", "y", "w", "h", com.abrah.nightmare.CropNode.LOCKED)
    ) return true
    // ⭐ The reference region belongs to ITS editor too, for the same reason:
    // it is dragged on the picture, and four more sliders under the size
    // control is the duplicate the 2026-09-18 report named.
    // ⭐ …and the reference's own SIZE, drawn at the top of that editor
    // where the base's Shape + Resolution sit in the Crop one.
    if (name in setOf(
            com.abrah.nightmare.SdSampler.REF_X, com.abrah.nightmare.SdSampler.REF_Y,
            com.abrah.nightmare.SdSampler.REF_W, com.abrah.nightmare.SdSampler.REF_H,
            com.abrah.nightmare.SdSampler.REF_MAX,
        )
    ) return true
    if (node.type in PAINTS && name == com.abrah.nightmare.MaskNode.OPS) return true
    // ⭐ Face edit's 14 sliders are its three category rows ([FaceSliders]), on the page and in the viewer.
    if (node.type == com.abrah.nightmare.portrait.FaceEditNode.name && name in com.abrah.nightmare.portrait.LivePortrait.SLIDERS) return true
    // ⭐ Motion transfer's window and video crop belong to its Video tab ([DrivingVideoPanel]).
    if (node.type == com.abrah.nightmare.npu.WanFunNode.name && name in com.abrah.nightmare.npu.WanFun.VIDEO_PARAMS) return true
    // ⭐ Set by the Text to video (14B) flow, never a switch on the page ([com.abrah.nightmare.npu.WanVideoNode.FOLLOW_PICTURE]).
    if (name == com.abrah.nightmare.npu.WanVideoNode.FOLLOW_PICTURE) return true
    // ⭐ Part prompts and Keep colours mean nothing for a one-part clip ([com.abrah.nightmare.npu.WanParts]).
    if (name in com.abrah.nightmare.npu.WanParts.FOLLOWERS &&
        com.abrah.nightmare.npu.WanParts.countOf(node.params) <= 1) return true
    // ⭐ SD 1.5 Swap's ControlNet knobs live in its ControlNet TILE ([ControlNetPanel]),
    // its IP-Adapter knobs in the IP-Adapter tile ([IpAdapterPanel]).
    if (name in setOf(
            com.abrah.nightmare.SdSampler.CONTROLNET, com.abrah.nightmare.SdSampler.CONTROL_STRENGTH,
            com.abrah.nightmare.SdSampler.CONTROL_IMAGE,
            com.abrah.nightmare.SdSampler.IP_ADAPTER, com.abrah.nightmare.SdSampler.IP_SCALE,
            com.abrah.nightmare.SdSampler.IP_IMAGE,
            com.abrah.nightmare.SdSampler.CTL_X, com.abrah.nightmare.SdSampler.CTL_Y,
            com.abrah.nightmare.SdSampler.CTL_W, com.abrah.nightmare.SdSampler.CTL_H,
        )
    ) return true
    // ⭐⭐⭐ **The Upscaler chooser only when `auto upscale` is ON** — the
    // user's call, 2026-09-22.
    //
    // ⚠⚠ Which weights to enlarge with is a question only the node that is
    // enlarging has. On an output with the box unticked it was a heading, a
    // pair of chips and a line of help text about something the node does not
    // do — and it sat directly under the checkbox that decides, so it read as
    // part of it.
    // ⚠ Rule changed 2026-10-23: shown whether or not Auto upscale is on, because the card's Upscale button uses them.
    // ⚠ The colour sliders show whether or not Adjust colours is on (2026-10-23): its Adjust button applies them now.
    // ⭐ Fix strength and Fix seed only while Fix faces or Fix hands is on: the Upscaler chooser's rule, above.
    if ((name == com.abrah.nightmare.detail.Detailer.DETAIL_DENOISE || name == com.abrah.nightmare.detail.Detailer.FIX_SEED) &&
        !isOn(node.params[com.abrah.nightmare.detail.Detailer.FIX_FACES]) &&
        !isOn(node.params[com.abrah.nightmare.detail.Detailer.FIX_HANDS])
    ) return true
    // ⭐ An inpaint node's grow and feather are drawn IN the Mask tab of its
    // popup, under the picture they change — never loose in the knob list
    // (the user's call, 2026-09-17).
    if (node.type in com.abrah.nightmare.INPAINT_TYPES && (name == "grow" || name == "feather")) return true
    // ⭐ No Pad on image-to-image (asked for 2026-09-17): its bars are always the
    // blurred mirror and are cut from the output ([com.abrah.nightmare.PadRule.ZOOM]),
    // so the choice of fill cannot matter.
    if (name == com.abrah.nightmare.CropNode.PAD &&
        com.abrah.nightmare.padRuleOf(node).hidesPadChoice
    ) return true

    // ⭐ The Wan video node's size is drawn by `wanPanel`'s pair of sliders. ⚠⚠ ABOVE the
    // image-sampler return just below: Wan is not an image sampler, so a rule placed after it
    // never ran and Width and Height drew twice (the phone, 2026-10-15; `WanSheetTest`).
    if ((name == "width" || name == "height") && node.type in com.abrah.nightmare.WAN_TYPES) return true
    if (node.type !in com.abrah.nightmare.IMAGE_SAMPLER_TYPES) return false
    // ⭐ A DiT sampler's size belongs to the shape + size pair at the top of the
    // sheet, the same way every other family's does. Its `width`/`height` are
    // ordinary params rather than [Widget.contextKey] ones, so nothing above
    // hides them and they drew as two loose sliders under the size control that
    // already sets them — the duplicate the 2026-09-18 report named on the SD
    // nodes, re-made on this one.
    if ((name == "width" || name == "height") &&
        com.abrah.nightmare.ModelCatalog.byId(node.params["model"].orEmpty())?.isDit == true
    ) return true
    val hasImage = node.inputs["image"] != null
    val painted = !com.abrah.nightmare.MaskNode.opsOf(node.type, node.params).isNullOrBlank()
    // ⚠ A `sample` type declares none of the mask widgets, so this branch never
    // fires for one — it is the inpaint types that need the conditional.
    val hasMask = painted
    return when (name) {
        // ⚠ Nothing to start FROM, so nothing to soften. `start_from`, `pad` and
        // `encode_seed` are not listed because the sampler no longer declares
        // them at all (2026-09-15) — hiding a widget that does not exist is a
        // rule nobody can check.
        "denoise" -> !hasImage
        // The mask half only exists once something is painted or wired.
        com.abrah.nightmare.MaskCropNode.ONLY_MASKED,
        com.abrah.nightmare.PasteNode.STITCH,
        "grow", "feather",
        -> !hasMask
        else -> false
    }
}

/**
 * ⭐⭐ One installed checkpoint, as the node's picker needs it.
 *
 * ⚠⚠ The FAMILY is carried, not looked up. It decides which chip the entry
 * sits under and what the field's label says, and a picker that re-derived it
 * from `ModelCatalog` would be a second place that knows what family an
 * IMPORTED model is — which is inferred from its files
 * (`docs/MODELS.md` §3b) and is exactly the kind of answer that must have one
 * home.
 */
data class CheckpointChoice(
    val id: String,
    val label: String,
    val family: com.abrah.nightmare.Family,
)

private val FRAMES = com.abrah.nightmare.FRAMES_PICTURE_TYPES

// ⚠⚠ Only the INPAINT types paint. That is the whole point of the fork: an
// image-to-image node was being handed a mask editor it has no use for.
private val PAINTS = com.abrah.nightmare.PAINTS_PICTURE_TYPES

/**
 * ⭐ A reference wired runs MiniMax H3 Reference, its 2 GB turbo LoRA on every clip: say what that costs (measured on
 * the S25, seed 42, 1.6 s: 384² 457 s vs FastH3's 186, a 384x672 first frame 433 vs 310). ⚠ Outside
 * [NodeInspectorBody]: blocks added in that body failed ART's verifier twice (HANDOFF).
 */
@Composable
internal fun H3ReferenceNote(node: com.abrah.nightmare.Node) {
    if (node.type != com.abrah.nightmare.npu.H3Node.name || node.inputs[com.abrah.nightmare.npu.H3Node.REFERENCE] == null) return
    Text(
        stringResource(R.string.h3_ref_slower),
        style = NoteTextStyle,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
    /** ⚠ Whether a mode's model is on the phone — the tests answer for it. */
    describeReady: (com.abrah.nightmare.DescribeMode) -> Boolean = { it.model.installed },
    installedModels: List<CheckpointChoice> = emptyList(),
    onSetModel: (String, String) -> Unit = { _, _ -> },
    /** The picture this node is showing, if any. */
    preview: ImageBitmap? = null,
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
    compareSource: ImageBitmap? = null,
    compareRect: CropRect? = null,
    /** ⭐ The picture wired into `reference`, if any. FLUX.2 samplers only. */
    refSource: ImageBitmap? = null,
    /** ⭐ The picture wired into `control`, if any. SD 1.5 Swap samplers only. */
    controlSource: ImageBitmap? = null,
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
    /**
     * ⭐ This node is an Output fed by a video node ([com.abrah.nightmare.VIDEO_SAMPLER_TYPES]): its Post-processing
     * (Upscale, Fix faces and the rest) acts on pictures only, so it is not drawn (the user's call, Saved #7156).
     */
    videoSource: Boolean = false,
    /** ⭐ The STAR: keep it AND flag it. [PictureActions]. */
    onStarImage: (() -> Unit)? = null,
    favourite: Boolean = false,
    /** ⚠ Non-null when autosave already keeps every Run — the disk is dimmed. */
    keepDisabledReason: String? = null,
    onDisabledAction: ((String) -> Unit)? = null,
    onKeepImage: (() -> Unit)? = null,
    /** ⚠ Filled star when true. The action toggles, so the icon must say which way. */
    kept: Boolean = false,
    onClearOutput: (() -> Unit)? = null,
    /**
     * What the graph demands of this node's output, for a node whose size is
     * derived (`crop`).
     *
     * ⚠⚠ It decides three things at once, and they have to agree: the shape
     * of the framing view, whether `out_w`/`out_h` are shown LOCKED with a
     * reason, and whether the free `aspect` chips are offered at all. Offering a
     * shape the output cannot have is the bug the whole derivation exists to
     * remove.
     */
    demand: SizeDemand = SizeDemand.None,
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
    referenceRoomless: String? = null,
    onAddReference: ((String) -> Unit)? = null,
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
    onEnhance: ((node: String, param: String, seed: Int, done: (String?) -> Unit) -> Unit)? = null,
    /**
     * ⭐⭐ Describe a picture into words for the prompt (`docs/FLORENCE.md`) —
     * `HarnessViewModel.describePicture`: a canvas image id or a photo URI and a
     * [com.abrah.nightmare.DescribeMode]; [done] gets the text or null. ⚠ Null draws no button.
     */
    onDescribe: ((picture: String, mode: com.abrah.nightmare.DescribeMode, done: (String?) -> Unit) -> Unit)? = null,
    parserInstalled: Boolean = true,
    parserRow: com.abrah.nightmare.ui.ToolRow? = null,
    onInstallParser: (() -> Unit)? = null,
    onDeleteParser: (() -> Unit)? = null,
    onCancelParser: (() -> Unit)? = null,
    poseRow: com.abrah.nightmare.ui.ToolRow? = null,
    onInstallPose: (() -> Unit)? = null,
    onDeletePose: (() -> Unit)? = null,
    depthRow: com.abrah.nightmare.ui.ToolRow? = null,
    onInstallDepth: (() -> Unit)? = null,
    onDeleteDepth: (() -> Unit)? = null,
    cnRows: Map<String, com.abrah.nightmare.ui.ToolRow> = emptyMap(),
    onInstallControlNet: ((String) -> Unit)? = null,
    onDeleteControlNet: ((String) -> Unit)? = null,
    busy: Boolean = false,
    /** ⭐ A post-processing card's button: apply that step to the last picture now ([com.abrah.nightmare.HarnessViewModel.applyPostNow]). */
    onApplyPostNow: ((String) -> Unit)? = null,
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
    // ⭐⭐ A Default view run that ENLARGED this output ends on the Upscaled picture, not on the
    // Original above it (the user, 2026-10-11): the new picture was below the fold. ⚠ Only when
    // a run ends here — opening the page later keeps its top. ⚠ Keyed on the pair too: the
    // Original can land a frame after the run frame goes.
    val upscaledFocus = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    var ranHere by remember(nodeId) { mutableStateOf(false) }
    LaunchedEffect(runFrame != null, beforeImage != null) {
        if (runFrame != null) ranHere = true
        else if (ranHere && beforeImage != null) {
            ranHere = false
            upscaledFocus.bringIntoView()
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = gutter)
            .padding(bottom = 20.dp)
            // ⭐ Fades at an edge with more beyond it ([com.abrah.nightmare.ui.fadingEdges]), not a hard cut.
            .then(if (scrolls) rememberScrollState().let {
                Modifier.navigationBarsPadding().fadingEdges(it).verticalScroll(it)
            } else Modifier),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ⚠ A FlowRow so the Default view's Swap flow sits beside the name when it fits (below).
        @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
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
                    nodeId,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 20.sp,
                    modifier = Modifier.align(Alignment.CenterVertically).pointerInput(nodeId) {
                        detectTapGestures(
                            onDoubleTap = {
                                renaming = TextFieldValue(nodeId, TextRange(0, nodeId.length))
                            }
                        )
                    },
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
                val focus = remember { FocusRequester() }
                // ⚠ Requested once the field EXISTS. Asking before it is
                // composed does nothing, and the user gets a selected field with
                // no keyboard.
                LaunchedEffect(Unit) { focus.requestFocus() }
                OutlinedTextField(
                    value = editingName,
                    onValueChange = { renaming = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.rename_node)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    // ⚠⚠ Commit through [onRename], never as a param write: the
                    // id is what every wire points at, so renaming the node
                    // alone would disconnect the graph.
                    keyboardActions = KeyboardActions(onDone = {
                        onRename(nodeId, editingName.text)
                        renaming = null
                    }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
            // ⭐⭐ Swap flow and Remove input (the user's ask, 2026-10-11): the Default view only
            // ([nodeActions] is Advanced's sheet), and only a one-sampler flow ([swapFlows] null else).
            // Advanced just shows the graph the swap produced.
            // ⚠ On the NAME's row, at its end, and down a line only when the name leaves no room
            // (the user, 2026-10-20: a line of its own under a short name was wasted height).
            if (!nodeActions && swapFlows != null) {
                Spacer(Modifier.weight(1f))
                // ⭐ …and the video node of Text to video / Image to video (the user, 2026-10-30), the model kept.
                if ((node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES || node.type in com.abrah.nightmare.VIDEO_MODEL_TYPES) &&
                    swapFlows.size > 1
                ) {
                    var choosing by remember(nodeId) { mutableStateOf(false) }
                    // ⭐ An icon only, at the name's end (the user's mock, 2026-10-23).
                    IconButton(onClick = { choosing = true }) {
                        Icon(com.abrah.nightmare.ui.SwapIcon, contentDescription = stringResource(R.string.swap_flow), tint = MaterialTheme.studio.accentText)
                    }
                    if (choosing) SwapFlowDialog(swapFlows, onPick = { choosing = false; onSwapFlow(it) }, onDismiss = { choosing = false })
                }
                if (node.type == "core.image") swapFlows.firstOrNull { !it.takesPicture }?.let { t2i ->
                    var confirming by remember(nodeId) { mutableStateOf(false) }
                    // ⭐ The card's ✕ (the user's mock, 2026-10-23): it asks first, so an icon is enough.
                    IconButton(onClick = { confirming = true }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.remove_input), tint = MaterialTheme.colorScheme.onSurface)
                    }
                    if (confirming) androidx.compose.material3.AlertDialog(
                        onDismissRequest = { confirming = false },
                        title = { Text(stringResource(R.string.remove_input_title)) },
                        text = { Text(stringResource(R.string.remove_input_body)) },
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
        var pickingLoras by remember(nodeId) { mutableStateOf(false) }
        // ⚠ Whether ⓘ is open. Local, keyed on the node, same as the picker.
        var showingInfo by remember(nodeId) { mutableStateOf(false) }
        // ⭐ Face edit's viewer, opened by its button AND by a tap on the picture (the user, 2026-10-21).
        var faceEditing by remember(nodeId) { mutableStateOf(false) }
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
                installed = if ((type as? com.abrah.nightmare.SdSampler)?.inpaint == true) {
                    installedModels.filter { com.abrah.nightmare.SdSampler.canInpaint(it.family) }
                } else installedModels,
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
        // ⭐⭐ The video flows' model choice (2026-10-15): Wan 2.2 by default, Neodragon for speed.
        // ⚠ Neodragon is not offered where its canary hid it ([com.abrah.nightmare.npu.VideoGate]).
        if (node.type in com.abrah.nightmare.VIDEO_MODEL_TYPES && !com.abrah.nightmare.npu.VideoGate.hidden) {
            // ⭐ Wan 2.2 14B (`npu.WanA14Node`): image to video only, so offered with a picture wired (text to video
            // on the 14B is its own flow, `T2V14`); only where the 8 Elite or newer (or an unknown chip) can run it.
            val types = linkedMapOf(
                com.abrah.nightmare.npu.WanVideoNode.name to stringResource(R.string.video_model_wan),
                com.abrah.nightmare.npu.WanA14Node.name to stringResource(R.string.video_model_wan14),
                com.abrah.nightmare.npu.WanNsfw13Node.name to stringResource(R.string.video_model_nsfw13),
                com.abrah.nightmare.npu.H3Node.name to stringResource(R.string.video_model_h3),
                "nd.sample" to stringResource(R.string.video_model_neodragon),
            )
            val caps = remember { com.abrah.nightmare.DeviceProbe.caps() }
            val a14Ok = node.inputs["image"] != null &&
                (!caps.known || caps.arch >= com.abrah.nightmare.ModelCatalog.WAN22_A14B_I2V.builds.minOf { it.minArch })
            if (!a14Ok && node.type != com.abrah.nightmare.npu.WanA14Node.name) types.remove(com.abrah.nightmare.npu.WanA14Node.name)
            // ⭐ NSFW Wan 1.3B (`npu.WanNsfw13Node`): text to video only, so offered with NO picture wired.
            val nsfw13Ok = node.inputs["image"] == null && com.abrah.nightmare.Prefs.matureContent &&
                (!caps.known || caps.arch >= com.abrah.nightmare.ModelCatalog.WAN21_NSFW13.builds.minOf { it.minArch })
            if (!nsfw13Ok && node.type != com.abrah.nightmare.npu.WanNsfw13Node.name) types.remove(com.abrah.nightmare.npu.WanNsfw13Node.name)
            // ⭐ MiniMax H3 (`npu.H3Node`): text or image to video with sound, on the 8 Gen 3 and up.
            val h3Ok = !caps.known || caps.arch >= com.abrah.nightmare.ModelCatalog.MINIMAX_H3.builds.minOf { it.minArch }
            if (!h3Ok && node.type != com.abrah.nightmare.npu.H3Node.name) types.remove(com.abrah.nightmare.npu.H3Node.name)
            // ⭐ A DROPDOWN, as the image nodes' model picker (the user, 2026-10-25: "why are we using cards when all
            // the image samplers use dropdowns"): its length depends on the picture and the chip, so it is always one.
            Chooser(
                label = stringResource(R.string.video_model),
                hint = stringResource(R.string.hint_video_model),
                options = types.values.toList(),
                current = types[node.type] ?: types.values.first(),
                onPick = { label -> types.entries.firstOrNull { it.value == label }?.let { onSetVideoModel(it.key) } },
                variesInLength = true,
            )
        }
        H3ReferenceNote(node)
        if (node.type in com.abrah.nightmare.WAN_TYPES) {
            type?.widgets?.firstOrNull { it.name == com.abrah.nightmare.SdSampler.LORAS }?.let { w ->
                LoraRow(widget = w, value = node.params[w.name].orEmpty(), why = w.locked, onOpen = { pickingLoras = true })
            }
        }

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
        // ⚠ A size the graph fixed is not a knob. It is still SHOWN -- a
        // locked field with a reason is how this app already explains the
        // context-key params -- but the shape chooser beside it is hidden
        // outright, because there is nothing left to choose.
        val sized = demand as? SizeDemand.Exactly
        val conflict = demand as? SizeDemand.Conflict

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
            // ⭐ A [com.abrah.nightmare.ModelSpec.fixedSizes] model (Iris) renders only its list, so it
            // gets the resolution dropdown every listed-size model has, not the free sliders.
            if (spec.fixedSizes) {
                val cur = com.abrah.nightmare.Res(
                    node.params["width"]?.toIntOrNull() ?: spec.native.width,
                    node.params["height"]?.toIntOrNull() ?: spec.native.height,
                )
                Chooser(
                    label = stringResource(R.string.resolution),
                    hint = stringResource(R.string.hint_fixed_sizes),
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
                        onSetResolution(com.abrah.nightmare.ModelCatalog.ditFit(a, shown))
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
                if (!wan.fitsPhone(shown.first, shown.second, frames, loras, caps.ramBytes, caps.arch, prof)) {
                    // ⭐ MiniMax H3 in its own lengths ([com.abrah.nightmare.npu.H3Node.LENGTHS]), Wan in whole seconds.
                    val h3 = com.abrah.nightmare.npu.H3Node
                    val fit = if (prof.sound) h3.lengthThatFits(shown.first, shown.second, caps.ramBytes, caps.arch)
                        else wan.secondsThatFit(shown.first, shown.second, loras, caps.ramBytes, caps.arch, prof).takeIf { it > 0 }?.toString()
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
                val (mw, mh) = wan.matchShape(src.width, src.height, sizeProf)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.wan_shape_differs, "${src.width}x${src.height}", "${shown.first}x${shown.second}"),
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    StudioTextButton(onClick = { onSetParams(nodeId, mapOf("width" to "$mw", "height" to "$mh")) }) {
                        Text(stringResource(R.string.wan_match_picture, "${mw}x$mh"))
                    }
                }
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
                    hint = stringResource(R.string.resolution_reloads),
                    options = resolutions.map { it.toString() },
                    current = current,
                    onPick = { l -> com.abrah.nightmare.Res.fromLabel(l)?.let(onSetResolution) },
                    variesInLength = true,
                )
            }
            // ⭐ The ASPECT, in the same place — it is the size control of a
            // fixed-canvas family, which has one resolution and so draws none.
            type?.widgets.orEmpty().firstOrNull { it.name == "aspect" }?.takeIf { sized == null }?.let { w ->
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
        val refPanel: @Composable () -> Unit = refPanel@{
            val src = refSource ?: return@refPanel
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
                ?.takeIf { popup }
                ?.let { w ->
                    Chooser(
                        label = stringResource(R.string.inspector_reference_size),
                        hint = w.localizedHint(),
                        options = w.options.orEmpty(),
                        current = node.params[w.name] ?: w.default.orEmpty(),
                        onPick = { onSetParam(nodeId, w.name, it) },
                        variesInLength = true,
                    )
                }
            if (!popup) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.inspector_reference),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                stringResource(R.string.inspector_reference_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
            if (refDenoise != null && refDenoise < 1f) {
                Text(
                    stringResource(R.string.inspector_reference_denoise_warning, refDenoise),
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            CropEditor(
                source = src,
                rect = refCropRectOf(node),
                // ⚠ ONE write per gesture, for the reason the crop above says:
                // four separate writes per pointer event is what crashed the
                // app mid-drag.
                onChange = { r -> onSetParams(nodeId, r.asRefParams().toMap()) },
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
            // ⭐⭐ What the reference COSTS, measured, where the decision is
            // made. ⚠⚠ A 1024x1024 edit with a reference has never once
            // completed on a 12 GB phone — four attempts on 2026-09-20, every one
            // reaped by lmkd, and the same graph at 512x512 renders in 54 s. The
            // person choosing the resolution two lines above is the only one who
            // can avoid it, so the warning belongs here and not in a crash report.
            val refCost = framingOutSize(node, type)
            if (refCost.first.toLong() * refCost.second > 512L * 512L) {
                Text(
                    stringResource(
                        R.string.inspector_reference_cost_warning,
                        refCost.first,
                        refCost.second,
                        refCost.first.toLong() * refCost.second * 384 / (512L * 512L),
                    ),
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        val cropPanel: @Composable () -> Unit = {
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
        }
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
                val frame = if (framed) rect else CropRect.WHOLE
                val src = if (!framed) raw else {
                    val outSize = framingOutSize(node, type)
                    val fill = effectivePad(node, type)
                    // ⚠ OFF the main thread: a full-resolution re-cut on the UI thread at every crop change.
                    // ⚠ The photo itself for the frame or two before the first cut lands.
                    rememberOffMain(node.id, "mask source", raw, rect, outSize, fill, keep = true) {
                        val (outW, outH) = outSize
                        CropNode.render(
                            raw.asAndroidBitmap(),
                            rect.x, rect.y, rect.w, rect.h,
                            outW, outH,
                            fill,
                        ).first.asImageBitmap()
                    } ?: raw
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
                        com.abrah.nightmare.CropGeometry.photoInFrame(rect.x, rect.y, rect.w, rect.h)
                    } else null,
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
        val swap = swapFamily == com.abrah.nightmare.Family.SD15_SWAP || swapFamily == com.abrah.nightmare.Family.SDXL_SWAP
        val ipSwap = swap
        val controlHint = if (swap) {
            rememberControlHint(
                node, type, controlSource, cropSource,
                poseRow?.installed == true, depthRow?.installed == true,
            )
        } else null
        // ⭐ "Empty" = switched off or no picture to read: a + rather than grey.
        val cnOff = node.params[com.abrah.nightmare.SdSampler.CONTROLNET].orEmpty()
            .ifBlank { com.abrah.nightmare.SwapInputs.NONE } == com.abrah.nightmare.SwapInputs.NONE
        val controlEmpty = cnOff || (controlSource == null && cropSource == null &&
            node.params[com.abrah.nightmare.SdSampler.CONTROL_IMAGE].isNullOrBlank())
        // ⭐⭐ What this conversion kept ([com.abrah.nightmare.ModelFeatures]): a dropped
        // feature's tile stays where it is, dimmed, and opens on the reason (the
        // user's call, 2026-10-07) — the node's shape never changes with the model.
        val nodeSpec = com.abrah.nightmare.ModelCatalog.byId(node.params["model"].orEmpty())
        val cnMissing = missingText(nodeSpec, com.abrah.nightmare.ModelFeatures.CONTROLNET)
        val ipMissing = missingText(nodeSpec, com.abrah.nightmare.ModelFeatures.IP_ADAPTER)
        val controlTile = if (!swap) null else EditorTile(
            androidx.compose.ui.res.stringResource(com.abrah.nightmare.R.string.cn_label), controlHint?.bitmap,
            empty = controlEmpty,
            unavailable = cnMissing,
        ) {
            ControlNetPanel(
                node, type, controlSource, cropSource, controlHint,
                poseRow = poseRow, busy = busy,
                onInstallPose = onInstallPose, onCancelPose = onCancelParser, onDeletePose = onDeletePose,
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
                photo = cropSource,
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
        // ⭐⭐ A MOSS sampler's Layout tab (GitHub #77): boxes on the picture, compiled into its prompt ([com.abrah.nightmare.MossLayout]).
        // ⚠ Text to image, and MOSS Inpaint (GitHub #159, the user 2026-11-29); never image to image, where a whole
        // redraw keeps the old layout. On Inpaint the boxes sit on the PHOTO (fractions of it, like the mask) and each
        // one is repainted ([SdSampler.run]).
        val mossInpaint = node.type == com.abrah.nightmare.SdSampler.MOSS_INPAINT.name && cropSource != null
        val layoutTile = if (!mossInpaint && (node.type != com.abrah.nightmare.SdSampler.MOSS.name || node.inputs["image"] != null)) null else {
            val live = com.abrah.nightmare.applyDefaults(type?.widgets.orEmpty(), node)
            val lw = if (mossInpaint) cropSource!!.width else live["width"]?.toIntOrNull()?.takeIf { it > 0 } ?: 1024
            val lh = if (mossInpaint) cropSource!!.height else live["height"]?.toIntOrNull()?.takeIf { it > 0 } ?: 1024
            val backdrop = if (mossInpaint) cropSource else null
            val param = node.params[com.abrah.nightmare.MossLayout.PARAM]
            mossLayoutTile(param, lw, lh, backdrop) {
                MossLayoutPanel(param, lw, lh, backdrop) { v ->
                    onSetParam(nodeId, com.abrah.nightmare.MossLayout.PARAM, v)
                    // ⭐ The first box on an Inpaint brings the reporter's recipe (GitHub #159: Denoise 1, a light feather),
                    // only where the person has not set their own.
                    if (mossInpaint && com.abrah.nightmare.MossLayout.read(param).boxes.isEmpty() &&
                        com.abrah.nightmare.MossLayout.read(v).boxes.isNotEmpty()
                    ) {
                        if (node.params["denoise"] == null) onSetParam(nodeId, "denoise", "1.0")
                        if (node.params["feather"] == null) onSetParam(nodeId, "feather", com.abrah.nightmare.MossLayout.INPAINT_FEATHER)
                    }
                }
            }
        }
        // ⭐ The Default view's References row on a DiT edit (images 2 to 4); Advanced wires them ([ReferencesRow]).
        if (!nodeActions && references != null && onAddReference != null && onRemoveReference != null) {
            ReferencesRow(
                slots = references,
                roomless = referenceRoomless,
                onAdd = onAddReference,
                onReplace = { src, uri -> onSetParam(src, "uri", uri) },
                onRemove = onRemoveReference,
            )
        }
        if (popup && (cropSource != null || refSource != null || controlTile != null || videoTile != null || layoutTile != null)) {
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
                openCrop = cropRequest?.takeIf { it.first == nodeId }?.second,
                openTab = cropRequestTab,
                control = controlTile ?: videoTile ?: layoutTile,
                ip = ipTile,
                draw = drawSource?.let { d -> drawTile(d, onSaveDrawingOn) },
            )
        } else {
            cropPanel()
            maskPanel()
            // ⚠ The inline fallback — a node whose sheet draws no popup at all.
            // Draws itself only when something is wired into `reference`.
            refPanel()
        }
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
        var batching by remember(nodeId) { mutableStateOf<Widget?>(null) }
        // ⭐ Motion transfer's Mode ⓘ: which mode to use when ([MotionModeInfo]).
        var motionInfo by remember(nodeId) { mutableStateOf(false) }
        if (motionInfo) MotionModeInfo(onDismiss = { motionInfo = false })
        // ⚠ Null when not renaming. Keyed on the node so opening another
        // node's sheet cannot leave a half-typed name from the last one.

        val widgets = type?.widgets.orEmpty()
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
            if (node.type == "core.output") Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SizePill(pic.width, pic.height)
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
                emptyHeight = pictureCap(),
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
            beforeImage = beforeImage, clip = clip, hasClip = hasClip, upscaledFocus = upscaledFocus,
            runFrame = runFrame, runFrameAspect = runFrameAspect, faceNode = faceNode, drivingVideo = drivingVideo,
            onViewFullscreen = onViewFullscreen, onEditFace = { faceEditing = true },
            onSaveImage = onSaveImage, onShareImage = onShareImage, onSendImage = onSendImage,
            onStarImage = onStarImage, favourite = favourite, keepDisabledReason = keepDisabledReason,
            onDisabledAction = onDisabledAction, onKeepImage = onKeepImage, kept = kept,
            onClearOutput = onClearOutput, onDropEnlargement = onDropEnlargement,
            onUpscale = onUpscale, upscaleDisabledReason = upscaleDisabledReason,
            onShowInfo = onInfo?.let { { showingInfo = true } },
            compareSource = compareSource, compareRect = compareRect,
        )
        // ⭐ Face edit's page: the picture (above, once it has run), what is changed, Edit face ([FaceEditControls]).
        if (faceNode) {
            FaceEditControls(
                nodeId, node, faceSource, onSetParams,
                hasResult = preview != null,
                open = faceEditing,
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
        preview?.takeIf { cropSource == null && maskSource == null }?.let { sizeAndSeed(it) }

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
        val loraPicker: @Composable () -> Unit = {
            NodeLoraPicker(
                nodeId, node, type, loraEpoch, onSetParam, onImportLora, onBrowseLoras, onAddToPrompt, onReplacePrompt,
                onDeleteLora, onDismiss = { pickingLoras = false },
            )
        }
        if (pickingLoras) loraPicker()

        batching?.let { w ->
            BatchDialog(
                node = node,
                widget = w,
                alreadyArmed = maxOf(armedAxes, com.abrah.nightmare.BatchParams.axesOf(com.abrah.nightmare.Graph(listOf(node))).size),
                onDismiss = { batching = null },
                onSet = { spec ->
                    onSetParam(nodeId, com.abrah.nightmare.BatchParams.keyFor(w.name), spec)
                },
            )
        }

        if (widgets.isEmpty()) {
            // ⚠ Says so rather than showing an empty sheet. A node with no
            // knobs and a node whose type failed to load look identical
            // otherwise, and one of those is a bug.
            Text(
                if (type == null) stringResource(R.string.inspector_unknown_node_type)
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
            isOutput && videoSource && (it.name in OUTPUT_POST || OUTPUT_POST_SETTINGS.values.any { s -> it.name in s })
        }.partition {
            (node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES && it.name in MORE_OPTIONS) ||
                (isOutput && it.name in OUTPUT_POST)
        }
        // ⭐ Scheduler, seed and CFG: their own fold on an image sampler ([SAMPLING_KNOBS]).
        val (samplingUnsorted, mainWidgets) = notMore.partition {
            node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES && it.name in SAMPLING_KNOBS
        }
        // ⚠ In the title's order (Scheduler, seed and CFG), inside and in the closed summary.
        val samplingWidgets = samplingUnsorted.sortedBy { SAMPLING_KNOBS.indexOf(it.name) }
        var samplingOpen by remember { mutableStateOf(com.abrah.nightmare.Prefs.samplingOpen) }
        val samplingSummary = samplingWidgets.filterNot { hiddenKnob(node, it.name) }.mapNotNull { w ->
            val v = (node.params[w.name] ?: w.default).orEmpty()
            when (w.name) {
                "seed" -> if (v.isBlank() || v == "0") stringResource(R.string.inspector_seed_random)
                    else stringResource(R.string.sampling_seed_value, v)
                "cfg" -> stringResource(R.string.sampling_cfg_value, v)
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
        for (pass in 0..2) {
        if (pass == 1) {
            if (samplingWidgets.none { !hiddenKnob(node, it.name) }) continue
            MoreOptionsHeader(
                open = samplingOpen,
                on = emptyList(),
                onToggle = {
                    samplingOpen = !samplingOpen
                    com.abrah.nightmare.Prefs.setSamplingOpen(prefsContext, samplingOpen)
                },
                title = R.string.sampling_fold,
                summary = samplingSummary,
            )
            if (!samplingOpen) continue
        }
        if (pass == 2) {
            val shownMore = moreWidgets.filterNot { hiddenKnob(node, it.name) }
            if (shownMore.isEmpty()) break
            MoreOptionsHeader(
                open = moreOpen,
                on = shownMore.filter { it.type == "bool" && isOn(node.params[it.name] ?: it.default) }
                    .map { it.name.localizedKnobLabel() },
                onToggle = {
                    moreOpen = !moreOpen
                    if (isOutput) com.abrah.nightmare.Prefs.setPostOpen(prefsContext, moreOpen)
                    else com.abrah.nightmare.Prefs.setMoreOptionsOpen(prefsContext, moreOpen)
                },
                title = if (isOutput) R.string.post_processing else R.string.more_options,
            )
            if (!moreOpen) break
        }
        for (w in when (pass) { 0 -> mainWidgets; 1 -> samplingWidgets; else -> moreWidgets }) {
            if (w.name == picked) continue
            // ⭐ Detection settings (GitHub #46): above Fix strength, under the same rule ([DetectSettingsRow]).
            if (w.name == com.abrah.nightmare.detail.Detailer.DETAIL_DENOISE && !hiddenKnob(node, w.name)) {
                DetectSettingsRow(
                    node.params, preview,
                    onSetParam = { name, v -> onSetParam(nodeId, name, v) },
                    onSetParams = { onSetParams(nodeId, it) },
                )
            }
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
            // ⚠ Only on a sampler. `model` is a param on the legacy nodes too,
            // where it stays locked — they are deleted, not re-plumbed.
            // ⚠ Drawn at the TOP of the sheet, not here — see below.
            if (w.name == "model" && node.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES) continue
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
            // ⚠ The graph's reason beats the type's: "vae_encode needs 512x512"
            // says WHICH node did this, which is the thing a user needs in order
            // to change it.
            val why = when {
                (w.name == "out_w" || w.name == "out_h") && sized != null -> sized.reason()
                (w.name == "out_w" || w.name == "out_h") && conflict != null ->
                    stringResource(R.string.inspector_consumers_disagree, conflict.reason())
                w.name == com.abrah.nightmare.MediaOutputNode.UPSCALE && autoUpscaleLocked != null -> autoUpscaleLocked
                else -> w.locked
            }
            // ⚠⚠ Drawn ABOVE, directly under the checkpoint picker, because a
            // LoRA is a property OF that checkpoint — see [LoraRow]. It stays a
            // declared [Widget] so a workflow still carries the param.
            if (w.name == com.abrah.nightmare.SdSampler.LORAS) continue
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
                    w.name,
                    checked = (node.params[w.name] ?: w.default).equals("true", ignoreCase = true),
                    enabled = why == null, locked = why,
                    divider = w.name != com.abrah.nightmare.MediaOutputNode.UPSCALE,
                    onChange = { v -> if (why == null) onSetParam(nodeId, w.name, v.toString()) },
                    onNow = onApplyPostNow?.let { now -> { now(w.name) } },
                    busy = busy,
                    summary = outputPostSummary(w.name, widgets, node.params),
                    settings = if (settingWidgets.isEmpty()) null else {
                        {
                            for (s in settingWidgets) OutputPostSetting(s, node.params[s.name] ?: s.default.orEmpty()) {
                                onSetParam(nodeId, s.name, it)
                            }
                        }
                    },
                )
                continue
            }
            if (w.type == "bool") {
                BoolKnobRow(
                    label = if (why != null) stringResource(R.string.knob_locked, w.name.localizedKnobLabel())
                    else w.name.localizedKnobLabel(),
                    hint = why ?: w.localizedHint(),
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
            if (armedSpec != null) {
                val vals = com.abrah.nightmare.BatchParams.valuesOf(w.name, armedSpec)
                ArmedSweepRow(w.name.localizedKnobLabel(), vals, armedSpec, com.abrah.nightmare.BatchParams.joined(w.name, vals)) { batching = w }
                continue
            }
            if (why == null && w.numeric && w.min != null && w.max != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        SliderRow(
                            widget = w,
                            current = node.params[w.name] ?: w.default.orEmpty(),
                            onSet = { onSetParam(nodeId, w.name, it) },
                        )
                    }
                    if (batchable) {
                        BatchToggle(
                            armed = com.abrah.nightmare.BatchParams.armed(node, w.name),
                            onClick = { batching = w },
                        )
                    }
                }
                continue
            }
            // ⚠⚠⚠ **The toggle belongs to the KNOB, not to the control drawn
            // for it.** It was added to the slider branch and the dropdown
            // branch and NOT to this one — so `seed`, which declares no min/max
            // and therefore falls through to a text field, had no batch icon at
            // all while every other sampler knob did. Reported from the phone,
            // 2026-09-10, and it is the third time a control has been attached
            // to one rendering path instead of to the thing it acts on.
            Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
            // ⚠ The two fields that hold sentences rather than a value.
            val isProse = w.name == "prompt" || w.name == "negative" || w.name == com.abrah.nightmare.npu.WanParts.PART_PROMPTS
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
                mutableStateOf(TextFieldValue(current, TextRange(current.length)))
            }
            // ⭐⭐ A PROSE box always holds a TextFieldValue now — the tag toolbar
            // needs the caret ([PromptToolbar]). ⚠⚠ The note above is why it is
            // SYNCED: when the param changes from what this box last saw and is not
            // what the box holds, the write came from outside (translate, describe,
            // a checkpoint's prompt) and replaces it. ⚠ Keyed on the CHANGE, not on
            // "differs": a recomposition that still carries the old param while a
            // typed letter is in flight must not undo the letter.
            val seenParam = remember(nodeId, w.name) { mutableStateOf(current) }
            if (isProse && current != seenParam.value) {
                seenParam.value = current
                if (current != seeded.value.text) seeded.value = TextFieldValue(current, TextRange(current.length))
            }
            var proseFocused by remember(nodeId, w.name) { mutableStateOf(false) }
            val history = remember(nodeId, w.name) { com.abrah.nightmare.PromptTags.History() }
            var historyTick by remember(nodeId, w.name) { mutableStateOf(0) }
            if (wanted) {
                LaunchedEffect(nodeId, w.name) { fieldFocus.requestFocus() }
            }
            if (wanted || isProse) {
                OutlinedTextField(
                    value = seeded.value,
                    onValueChange = { v ->
                        if (isProse && v.text != seeded.value.text) {
                            history.record(seeded.value.text, System.currentTimeMillis(), coalesce = true)
                            historyTick++
                        }
                        seeded.value = v
                        if (why == null) {
                            onSetParam(
                                nodeId, w.name,
                                if (v.text.isBlank() && w.numeric) w.default.orEmpty() else v.text,
                            )
                        }
                    },
                    readOnly = why != null,
                    enabled = why == null,
                    label = { ProseLabel(w.name, why, if (isProse) com.abrah.nightmare.PromptTokens.count(if (wanted) seeded.value.text else current, promptBudget) else null) },
                    supportingText = {
                        // ⭐⭐ The tag toolbar takes the hint's line while the box is
                        // being edited — attached to the box, above the keyboard.
                        // ⚠ Not on Part prompts: tags mean nothing to umT5, and the readout below must stay in view.
                        if (w.name == com.abrah.nightmare.npu.WanParts.PART_PROMPTS && why == null) {
                            PartPromptsNote(partMainPrompt, if (wanted || isProse) seeded.value.text else current, com.abrah.nightmare.npu.WanParts.countOf(node.params))
                        } else if (isProse && proseFocused && why == null) {
                            val apply: ((String, Int) -> Pair<String, Int>?) -> Unit = { edit ->
                                val v = seeded.value
                                edit(v.text, v.selection.start)?.let { (text, caret) ->
                                    history.record(v.text, System.currentTimeMillis(), coalesce = false)
                                    historyTick++
                                    seeded.value = TextFieldValue(text, TextRange(caret))
                                    onSetParam(nodeId, w.name, text)
                                }
                            }
                            val jump: (String?) -> Unit = { text ->
                                if (text != null) {
                                    historyTick++
                                    seeded.value = TextFieldValue(text, TextRange(text.length))
                                    onSetParam(nodeId, w.name, text)
                                }
                            }
                            // ⭐ Tag autocomplete ([com.abrah.nightmare.TagDictionary]), above the toolbar.
                            // ⚠ One Column: the slot is a Box, and two children would overlap.
                            Column {
                            // ⭐ Inside a `<lora:` tag the row offers LoRAs instead of tags (GitHub #19).
                            val openLora = com.abrah.nightmare.PromptLoras.openTagAt(seeded.value.text, seeded.value.selection.start)
                            if (openLora != null) {
                                LoraSuggestions(openLora, loraHint) { file ->
                                    val v = seeded.value
                                    val (text, from, to) = com.abrah.nightmare.PromptLoras.complete(v.text, openLora, v.selection.start, file)
                                    history.record(v.text, System.currentTimeMillis(), coalesce = false)
                                    historyTick++
                                    // ⚠ The strength SELECTED: the next keystroke types over it.
                                    seeded.value = TextFieldValue(text, TextRange(from, to))
                                    onSetParam(nodeId, w.name, text)
                                }
                            } else TagSuggestions(seeded.value) { range, tag ->
                                apply { t, _ -> com.abrah.nightmare.TagDictionary.complete(t, range, tag) }
                            }
                            PromptToolbar(
                                canUndo = historyTick >= 0 && history.canUndo,
                                canRedo = historyTick >= 0 && history.canRedo,
                                onHeavier = { apply { t, c -> com.abrah.nightmare.PromptTags.adjustWeight(t, c, 0.1) } },
                                onLighter = { apply { t, c -> com.abrah.nightmare.PromptTags.adjustWeight(t, c, -0.1) } },
                                onDelete = { apply(com.abrah.nightmare.PromptTags::deleteTag) },
                                onAdd = { apply(com.abrah.nightmare.PromptTags::addTagAfter) },
                                onUndo = { jump(history.undo(seeded.value.text)) },
                                onRedo = { jump(history.redo(seeded.value.text)) },
                            )
                            }
                        } else {
                            Text(
                                why ?: promptHint?.takeIf { w.name == "prompt" }?.let { stringResource(it) } ?: w.localizedHint().orEmpty(),
                                style = NoteTextStyle,
                                // ⚠ Not error red: a LOCKED knob is information, not a failure (`docs/UI.md` §8.5).
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    singleLine = !isProse,
                    minLines = if (isProse) 3 else 1,
                    maxLines = if (isProse) 8 else 1,
                    // ⭐ The format, shown while the box is empty (the user, 2026-10-30).
                    placeholder = if (w.name == com.abrah.nightmare.npu.WanParts.PART_PROMPTS) {
                        { Text(stringResource(R.string.part_prompts_placeholder), style = NoteTextStyle) }
                    } else null,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (w.numeric) KeyboardType.Number else KeyboardType.Text,
                    ),
                    modifier = Modifier.fillMaxWidth().focusRequester(fieldFocus)
                        .onFocusChanged { proseFocused = it.isFocused },
                )
            } else {
            // ⭐ A seed of 0 ("a new one each run") EMPTIES when the box is pressed, with 0 greyed in
            // it, so a fixed seed is typed straight in (GitHub #19: "the zero I have to delete every
            // time"). ⚠ Only while focused: an empty unfocused box draws its label inside, no 0.
            var seedFocused by remember(nodeId, w.name) { mutableStateOf(false) }
            val seedZero = w.name == "seed" && current == "0" && why == null && seedFocused
            OutlinedTextField(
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
                label = { ProseLabel(w.name, why, if (isProse) com.abrah.nightmare.PromptTokens.count(if (wanted) seeded.value.text else current, promptBudget) else null) },
                supportingText = {
                    val range = if (w.min != null && w.max != null) {
                        "  ${w.min}..${w.max}"
                    } else ""
                    Text(
                        why ?: w.localizedHint() ?: (w.type + range),
                        style = NoteTextStyle,
                        // ⚠ Not error red: a LOCKED knob is information, not a failure (`docs/UI.md` §8.5).
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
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
                minLines = if (isProse) 3 else 1,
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
                    seeded.value = TextFieldValue(text, TextRange(text.length))
                }
                Row(Modifier.align(Alignment.TopEnd)) {
                PromptExpandButton(name.localizedKnobLabel(), current) { text -> onSetParam(nodeId, name, text); show(text) }
                // ⭐ A prompt batch's toggle (#137) on the border too: beside the box it narrowed the prompt against the negative.
                if (batchable && com.abrah.nightmare.BatchParams.isList(name)) {
                    BorderBatchToggle(armed = com.abrah.nightmare.BatchParams.armed(node, name), onClick = { batching = w })
                }
                if (name == "prompt" && onDescribe != null) {
                    DescribeToggle(
                        prompt = current,
                        pictures = describePictures,
                        defaultMode = describeDefault,
                        visionMode = describeVision,
                        isReady = describeReady,
                        onDescribe = onDescribe,
                        onWrite = { text ->
                            onSetParam(nodeId, name, text)
                            show(text)
                        },
                    )
                }
                // ⭐ Enhance (`docs/FLORENCE.md` §7), then Undo in the same slot, Translate's shape; the positive prompt only.
                if (name == "prompt" && onEnhance != null && current.isNotBlank()) {
                    EnhanceToggle(
                        prompt = current,
                        onEnhance = { seed, done -> onEnhance(nodeId, name, seed, done) },
                        onWrite = { text ->
                            onSetParam(nodeId, name, text)
                            show(text)
                        },
                    )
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

/**
 * ⭐ The node sheet's footer: Reset, Delete and the Default view's Reset defaults, with their confirms. Moved out of
 * [NodeInspectorBody] whole (1.6.212): that body sits at the edge where R8 builds a class ART's verifier rejects
 * (`notes/HANDOFF.md` §3b, `tools/verify_dex.sh`), so blocks move OUT of it, never in.
 */
@Composable
private fun NodeActionsFooter(
    nodeId: String,
    nodeActions: Boolean,
    isImage: Boolean,
    isSampler: Boolean,
    onReset: ((String) -> Unit)?,
    onResetDefaults: ((String) -> Unit)?,
    onDelete: (String) -> Unit,
) {
    var confirmingDelete by remember { mutableStateOf(false) }
    var confirmingReset by remember { mutableStateOf(false) }
    var confirmingDefaults by remember { mutableStateOf(false) }
    // ⚠ Delete lives here rather than on the canvas: a gesture that
    // removes a node is a gesture someone makes by accident, and this
    // is already the "I meant this node" surface.
    //
    // ⚠⚠ …which was the whole argument for it NOT asking, and it was
    // wrong. Being the deliberate surface makes the button reachable, not
    // the tap deliberate: this sits at the bottom of a scrolling sheet
    // full of knobs, so it is one mis-scrolled tap away from taking the
    // node and every wire on it with no undo. Every other destructive
    // action in the app already asks -- multi-select delete, a saved flow,
    // a model -- and this was the one that did not. `docs/UI.md` §5.
    if (nodeActions) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        // ⭐⭐ **Reset — the knobs back to their defaults**, asked for
        // 2026-09-22. ⚠ Behind a confirm like Delete beside it: it is not
        // undoable and it can throw away a prompt somebody typed.
        // ⚠⚠ NOT error-coloured. It keeps the node, its wires and its
        // picture, so it is not the same kind of act as the button next to
        // it, and colouring them alike would make the pair read as two ways
        // to destroy something.
        // ⚠⚠ **Not on a `core.image` node** — the user's call, 2026-09-22.
        // Its only knob IS the photo, and the bin beside the picker already
        // forgets it, so Reset would be the same button twice — one of them
        // behind a confirm that says "every knob" when there is one.
        //
        // ⚠⚠⚠ The rule lives HERE, where `node` is, and not at the call
        // site that passes `onReset` in. Gated there, it was still drawn in
        // every screenshot test, because the goldens call this function
        // directly — which is `docs/UI.md` §5's blind spot exactly: a test
        // that does not drive the production wiring cannot see it.
        // ⭐ Violet Studio: Reset a quiet outlined button, Delete a red one — equal width, side by side.
        if (onReset != null && !isImage) {
            com.abrah.nightmare.ui.StudioOutlinedButton(
                onClick = { confirmingReset = true }, shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.inspector_reset_node)) }
        }
        com.abrah.nightmare.ui.StudioOutlinedButton(
            onClick = { confirmingDelete = true }, shape = RoundedCornerShape(12.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
            colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.inspector_delete_node)) }
    }
    // ⭐ The Default view's half of Reset, on every sampler (the user, 2026-10-20): no Delete there,
    // and it keeps what was picked ([CanvasState.resetSamplerDefaults]). Same quiet outlined button.
    if (!nodeActions && onResetDefaults != null && isSampler) {
        com.abrah.nightmare.ui.StudioOutlinedButton(
            onClick = { confirmingDefaults = true }, shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.inspector_reset_defaults)) }
    }

    if (confirmingDefaults && onResetDefaults != null) {
        com.abrah.nightmare.ui.ConfirmDelete(
            title = stringResource(R.string.inspector_reset_defaults_title),
            confirmLabel = stringResource(R.string.inspector_reset),
            body = stringResource(R.string.inspector_reset_defaults_body),
            onConfirm = { onResetDefaults(nodeId) },
            onDismiss = { confirmingDefaults = false },
        )
    }

    if (confirmingReset && onReset != null) {
        com.abrah.nightmare.ui.ConfirmDelete(
            title = stringResource(R.string.inspector_reset_title),
            confirmLabel = stringResource(R.string.inspector_reset),
            // ⚠ Says exactly what survives, because the word "reset" does not.
            body = stringResource(R.string.inspector_reset_body, nodeId),
            onConfirm = { onReset(nodeId) },
            onDismiss = { confirmingReset = false },
        )
    }

    if (confirmingDelete) {
        // ⚠ Closed BEFORE the delete (ConfirmDelete dismisses first): `onDelete`
        // closes the sheet this dialog belongs to.
        ConfirmDeleteNodes(
            ids = listOf(nodeId),
            onConfirm = { onDelete(nodeId) },
            onDismiss = { confirmingDelete = false },
        )
    }
}

/**
 * One knob whose values are a short fixed set, as a row of chips.
 *
 * ⚠⚠ It exists because a widget with two legal values rendered as a free
 * text field invites `Black`, `mirrored`, and a typo that reads as valid and
 * fails at Run -- and because `Widget.options` is declared in the manifest, so a
 * Tier 0 plugin gets this for free the day it wants an enum.
 */
@OptIn(ExperimentalMaterial3Api::class)
/**
 * Past this many options a chip row becomes a scrolling strip, so the choice
 * moves into a dropdown. ⚠ Four fits a 411dp phone without scrolling.
 */
private const val CHIP_LIMIT = 4

/** Below this, a [Widget.fine] knob keeps two decimals. The distilled-model band. */
private const val FINE_EDGE = 2f

/**
 * ⭐⭐⭐ **Which checkpoint this sampler runs** — one dropdown, its list
 * grouped under family headings.
 *
 * ⚠⚠⚠ **There is no filter and no browsing state, and that is the point.**
 * A family chip strip beside the field was tried twice and failed twice, in
 * opposite directions:
 *
 * | shipped | what broke |
 * |---|---|
 * | chip filters the list, field keeps showing the node's model | tap SDXL, field still reads "AbsoluteReality" over a list of SDXL models |
 * | chip picks that family's first checkpoint | tapping a chip fires the switch dialog, *"as if a dropdown item was chosen"* |
 * | chip browses, field follows, a line says "not applied" | still two controls, still two states, still wrong |
 *
 * ⇒ The user's call, 2026-09-16: *"lets not do chips just do dropdown that
 * shows by family"*. A grouped menu has **one** state — the node's `model`
 * param — so there is nothing to keep in step: the family is a HEADING over
 * rows, not a control with an opinion of its own. Every failure above came from
 * a second control that could disagree with the first.
 *
 * ⚠ The LABEL still names the family the node is set to, per the user's call on
 * the closed field. ⚠ No hint underneath: the cost of a second checkpoint is
 * said once, in the run bar, in the units that matter ("2 model loads this run
 * — about 7 s") and at the moment it applies.
 */
/**
 * ⭐⭐⭐ **The LoRA knob is a summary line that opens a picker**, not a
 * text field. A LoRA is chosen from what is on the phone; typing its filename
 * from memory is the one way to get it wrong, and a strength typed into a box
 * has no bounds at all.
 *
 * ⚠ It reads its own summary from [com.abrah.nightmare.LoraSpec] — the same
 * tokeniser the picker and Run use, so the line under the label cannot disagree
 * with what will be applied.
 *
 * ⚠⚠ Lifted out of the knob loop 2026-09-22 so it can be drawn directly
 * under the checkpoint picker. Its own drawing did not change.
 */
@Composable
private fun LoraRow(
    widget: com.abrah.nightmare.Widget,
    value: String,
    why: String?,
    onOpen: () -> Unit,
) {
    val entries = com.abrah.nightmare.LoraSpec.parse(value)
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = why == null) { onOpen() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (why != null) stringResource(R.string.knob_locked, widget.name.localizedKnobLabel())
                else widget.name.localizedKnobLabel(),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                // ⚠⚠⚠ The REASON beats everything when the knob is locked — a
                // row that still reads "adapters applied on top of this
                // checkpoint" over a dead button is the lie the lock exists to
                // stop.
                // ⚠⚠ Otherwise the HINT when nothing is picked, not the word
                // "None". The golden for this row showed it bare, and a bare row
                // is where the old text field's one useful sentence went.
                why ?: if (entries.isEmpty()) widget.localizedHint() ?: stringResource(R.string.inspector_none)
                else com.abrah.nightmare.LoraSpec.summary(entries),
                style = NoteTextStyle,
                // ⚠ Not error red: a LOCKED knob is information, not a failure (`docs/UI.md` §8.5).
                color = if (why != null || entries.isEmpty())
                    MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.primary,
            )
        }
        if (why == null) {
            StudioTextButton(onClick = onOpen) {
                Text(stringResource(if (entries.isEmpty()) R.string.inspector_choose else R.string.inspector_change))
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun CheckpointPicker(
    installed: List<CheckpointChoice>,
    currentId: String,
    onPick: (String) -> Unit,
) {
    val here = installed.firstOrNull { it.id == currentId }
    // ⚠⚠ Families in the CATALOGUE's order, not in whatever order the installs
    // happened to land — SD 1.5 before SDXL, every time this sheet opens.
    val families = com.abrah.nightmare.Family.entries
        .mapNotNull { f -> installed.filter { it.family == f }.takeIf { it.isNotEmpty() }?.let { f to it } }
    var open by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = here?.label ?: currentId,
            onValueChange = {},
            readOnly = true,
            label = {
                Text(
                    here?.family?.let { stringResource(R.string.inspector_checkpoint_family, it.label) }
                        ?: stringResource(R.string.inspector_checkpoint)
                )
            },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(androidx.compose.material3.MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for ((family, models) in families) {
                // ⚠⚠ A HEADING, not a menu item — `enabled = false` so it cannot
                // be tapped and reads as a section rather than as a checkpoint
                // that happens to be unavailable.
                // ⚠ Only when there is more than one family: a single "SD 1.5"
                // heading over every row labels nothing.
                if (families.size > 1) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                family.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        },
                        onClick = {},
                        enabled = false,
                    )
                }
                for (m in models) {
                    DropdownMenuItem(
                        text = { Text(m.label) },
                        onClick = { onPick(m.id); open = false },
                    )
                }
            }
            // ⚠⚠ The node's OWN checkpoint is listed even when it is not
            // installed. [installed] is installed-only, and a picker that cannot
            // show the value it is set to reads as blank on exactly the graph
            // that needs explaining — one saved against a model since deleted.
            // ⚠ Not clickable: picking it again would refuse with the reason,
            // which is a refusal the user did not ask for.
            if (here == null && currentId.isNotBlank()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.inspector_not_installed, currentId)) },
                    onClick = {},
                    enabled = false,
                )
            }
        }
    }
}

/**
 * ⭐⭐⭐ **One value out of a list — and the ONE place that decides how.**
 *
 * ⚠⚠⚠ The [CHIP_LIMIT] rule existed and was written out by hand at each
 * call site, which is the shape CLAUDE.md warns about: *two hand-rolled lookups
 * will stop agreeing*. They did. Two call sites branched on it and the THIRD —
 * the checkpoint picker — called [ChoiceRow] directly with **fifteen**
 * checkpoints in it, so the control that decides what the sampler runs was a
 * horizontally-scrolling strip of chips inside a vertically-scrolling sheet,
 * which could hide its own current value and fought the sheet for the gesture.
 * Reported from the phone, 2026-09-15, as *"the checkpoint picker is broken"*.
 *
 * ⚠ So the branch lives HERE and nothing outside this file chooses a control.
 */
@Composable
internal fun Chooser(
    label: String,
    hint: String?,
    options: List<String>,
    current: String,
    onPick: (String) -> Unit,
    /**
     * ⚠⚠ True when the NUMBER of options depends on something else — the
     * resolutions a checkpoint ships. Such a list is always a dropdown: under
     * [CHIP_LIMIT] it flipped to chips for a model with two sizes and back for
     * one with seven, on the same node (reported 2026-09-19, AbsoluteReality
     * Inpaint). The checkpoint picker's rule, `docs/UI.md` §8.6.
     */
    variesInLength: Boolean = false,
    /**
     * ⭐ An ⓘ after the choices that opens [onInfo]'s explanation: which option to use when
     * (Motion transfer's Mode, the user's call 2026-10-15). Null draws none.
     */
    onInfo: (() -> Unit)? = null,
) {
    if (variesInLength || options.size > CHIP_LIMIT) {
        ChoiceDropdown(label, hint, options, current, onPick, onInfo)
    } else {
        ChoiceRow(label, hint, options, current, onPick, onInfo)
    }
}

/** ⭐ [Chooser]'s ⓘ: the same small icon button wherever a choice explains itself. */
@Composable
private fun ChoiceInfoButton(label: String, onInfo: () -> Unit) {
    IconButton(onClick = onInfo, modifier = Modifier.size(36.dp)) {
        Icon(
            Icons.Outlined.Info,
            contentDescription = stringResource(R.string.inspector_cd_choice_info, label),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * One value out of a list too long for chips.
 *
 * ⚠ Read-only text field as the anchor rather than a bare button: it matches
 * every other row in this sheet, and the label stays visible while a value is
 * chosen — a plain button showing only the current value gives no clue what it
 * sets.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ChoiceDropdown(
    label: String,
    hint: String?,
    options: List<String>,
    current: String,
    onPick: (String) -> Unit,
    onInfo: (() -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }, modifier = Modifier.weight(1f)) {
        OutlinedTextField(
            value = current,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            supportingText = hint?.let {
                {
                    Text(
                        it,
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(androidx.compose.material3.MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (o in options) {
                DropdownMenuItem(
                    text = { Text(o) },
                    onClick = { onPick(o); open = false },
                )
            }
        }
    }
    onInfo?.let { ChoiceInfoButton(label, it) }
    }
}

/**
 * A bounded number, as a slider with its value in the label.
 *
 * ⚠⚠ The VALUE IS IN THE LABEL, and that is not decoration: a slider with no
 * readout cannot tell you that cfg is 1.5 rather than 1.6, and on a distilled
 * checkpoint that difference is visible in the picture.
 *
 * ⚠ An `int` knob snaps to whole numbers via `steps`; a `float` keeps one
 * decimal. Writing back the raw float would put `7.500000119` into the graph
 * and into every cache key derived from it.
 */
@Composable
internal fun SliderRow(
    widget: Widget,
    current: String,
    onSet: (String) -> Unit,
    /**
     * ⭐⭐ Called once when the finger LIFTS, for a knob whose [onSet] is too
     * expensive to run per frame.
     *
     * ⚠⚠ Null for every ordinary knob, and that is deliberate: writing a
     * param on each change is what makes the preview and the node title follow
     * the thumb. The DiT size sliders are the exception — a size write
     * invalidates every derived picture on the canvas and prints a line in the
     * run log ([HarnessViewModel.setNodeResolution]), so per-frame it would be
     * sixty invalidations and sixty log lines for one drag.
     */
    onCommit: (() -> Unit)? = null,
    /** ⭐ A label of its own, for a slider outside a node (Settings); null = the knob's name, localised. */
    label: String? = null,
    /** Printed after the value: " °C". */
    unit: String = "",
) {
    val min = widget.min!!.toFloat()
    val max = widget.max!!.toFloat()
    val isInt = widget.type == "int"
    // ⚠ Decimals follow the RANGE, not the type. One decimal is right for cfg
    // over 1..20 and useless for feather over 0..0.2, where every value a user
    // can pick rounds to "0.0" — which reads as a slider that does nothing.
    // ⚠ Decimals follow the VALUE for a [Widget.fine] knob: two below 2.0,
    // where a distilled model lives and 1.02 differs visibly from 1.2, and one
    // above it, where nobody is choosing between 7.4 and 7.45.
    fun decimalsAt(v: Float) =
        if (widget.fine) (if (v < FINE_EDGE) 2 else 1)
        else if (max - min <= 1f) 2 else 1
    // ⚠ Falls back to the DEFAULT, not to `min`: a param that failed to parse
    // is a bug, and pinning the slider to the low end of the range would
    // quietly change what the node renders with.
    val value = current.toFloatOrNull()
        ?: widget.default?.toFloatOrNull()
        ?: min
    val shown = value.coerceIn(min, max)
    // ⭐⭐ A [Widget.fine] slider is NOT linear in its value: the track position
    // is the square root of the normalised value, so the bottom of the range
    // gets far more travel. On cfg 1..20 that turns the 1.0-2.0 band from 5% of
    // the track into ~23% -- enough to land 1.02 on with a finger, which is the
    // whole point of the request.
    //
    // ⚠ Monotonic and exactly invertible, so the thumb sits where the value
    // says it does; a piecewise mapping would have a visible kink at the joint.
    // ⚠ The VALUE written to the graph is unchanged by any of this -- the
    // curve is presentation, and the param stays a plain number.
    fun toTrack(v: Float): Float =
        if (!widget.fine || max <= min) v
        else min + (max - min) * sqrt(((v - min) / (max - min)).coerceIn(0f, 1f))
    fun fromTrack(t: Float): Float {
        if (!widget.fine || max <= min) return t
        val n = ((t - min) / (max - min)).coerceIn(0f, 1f)
        return min + (max - min) * n * n
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            (label ?: widget.name.localizedKnobLabel()) + "   " +
                (if (isInt) shown.roundToInt().toString()
                else fixed(shown, decimalsAt(shown))) + unit,
            style = MaterialTheme.typography.bodyMedium,
        )
        Slider(
            value = toTrack(shown),
            onValueChange = { t ->
                val v = fromTrack(t)
                // ⭐ A [Widget.step] snaps to its grid from `min` — 512, 768, …
                val step = widget.step
                onSet(
                    if (isInt && step != null && step > 0) {
                        (min + ((v - min) / step).roundToInt() * step).roundToInt().coerceIn(min.roundToInt(), max.roundToInt()).toString()
                    } else if (isInt) v.roundToInt().toString() else fixed(v, decimalsAt(v))
                )
            },
            valueRange = min..max,
            // ⚠⚠ CONTINUOUS, even for an int knob — the snapping is done in
            // onValueChange instead. Material3 draws a tick mark per position
            // whenever `steps > 0`, so `steps` over 1..50 came out as 48 dots
            // stippled across the track: unreadable, and it made a slider that
            // is really about "roughly how many" look like a precision
            // instrument. Rounding the written value gives the same snap with
            // none of that.
            steps = 0,
            onValueChangeFinished = onCommit ?: {},
            modifier = Modifier.fillMaxWidth(),
        )
        widget.localizedHint()?.let {
            Text(it, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * ⭐ One picture editor on a node: its name, the preview that opens it, and
 * the panel behind it.
 *
 * ⚠ A type rather than parallel lists, because the thumbnail row, the tab
 * row and the index the popup is open at are all read from one order.
 */
/**
 * ⚠ The longest edge the CROP and MASK tiles are rendered at. They are a
 * third of a phone wide; building them at the render resolution cost a
 * dropped frame every time the sheet opened.
 */
private const val THUMB_MAX_EDGE = 384

internal data class EditorTile(
    val label: String,
    /** ⚠ Null while it is still being drawn off the main thread. */
    val thumb: ImageBitmap?,
    /**
     * ⭐ Nothing to show YET because nothing is chosen — drawn as a centred +,
     * not a grey slot that reads as broken (the user's call, 2026-10-01). ⚠ Not
     * the same as a null [thumb], which is also "still drawing".
     */
    val empty: Boolean = false,
    /**
     * ⭐ Why this model cannot use it ([com.abrah.nightmare.ModelFeatures.missingReason]):
     * the tile is drawn dimmed and its tab shows this sentence instead of [panel].
     */
    val unavailable: String? = null,
    val panel: @Composable () -> Unit,
)

/**
 * ⭐⭐ A node's PICTURE EDITORS: CROP, MASK and REFERENCE as small previews
 * under their names, each opening ONE popup with them as side-by-side tabs and
 * a close button. The user's call, 2026-09-17.
 *
 * ⚠⚠ A `Dialog`, not more of the sheet: the sheet scrolls and drags, and every
 * drag on a picture-sized editor inside it was a fight over who owns the finger.
 * A dialog is its own window with nothing under it to steal a gesture.
 *
 * ⚠ The popup is a FIXED height, so switching tabs does not resize it under the
 * finger — the same bug the Add node sheet had.
 *
 * ⚠ The previews are the same draws the editors make: the framed picture, that
 * picture with the mask over it ([MaskFraming], taps from the cache), and the
 * reference's chosen region.
 *
 * ⭐⭐⭐ **Which tiles appear is data, not three branches.** It was two fixed
 * ones until 2026-09-20, which is how the reference ended up outside the
 * mechanism entirely — a third picture on the same node, drawn a fourth way.
 * A tile is now `(label, thumbnail, panel)` and the list decides the tabs, the
 * order and the indices together, so a fourth picture is one entry rather than
 * another special case.
 */
@Composable
private fun InpaintEditors(
    node: com.abrah.nightmare.Node,
    type: NodeType?,
    /** ⚠ Null on a node with a reference and no base: the Crop tile is absent. */
    photo: ImageBitmap?,
    refPhoto: ImageBitmap?,
    cropPanel: @Composable () -> Unit,
    maskPanel: @Composable () -> Unit,
    refPanel: @Composable () -> Unit,
    inlineTab: Int? = null,
    /** ⚠ False on image-to-image: the Crop editor alone, no Mask tab. */
    paints: Boolean = true,
    /** ⭐ A request to open the popup ([CanvasState.cropRequest]'s count). */
    openCrop: Int? = null,
    /** ⭐ …on this tab — 1 (Mask) only where there is one. */
    openTab: Int = 0,
    /** ⭐ SD 1.5 Swap's ControlNet tile, then its IP-Adapter tile, last in the row. */
    control: EditorTile? = null,
    ip: EditorTile? = null,
    /** ⭐ An inpaint node's Draw tab, after Mask ([drawTile]). */
    draw: EditorTile? = null,
) {
    // ⚠⚠ Keyed on the NODE: the inspector can now switch node under this
    // composable ([NodeStrip]), and an unkeyed `remember` would leave the
    // popup open on the node you just left, showing the new node's picture.
    var open by remember(node.id) { mutableStateOf<Int?>(inlineTab) }
    // ⚠ Keyed on the COUNT: fires once per request, not on every recomposition.
    // ⚠⚠ …and once per request across the page leaving composition too. The request stays in the
    // state after it is honoured, and the Nodes list and the pager compose a page afresh when it
    // scrolls back in: folding the Output's Post-processing pulled the inpaint page back into view
    // and reopened Crop/Mask (reported 2026-10-23). Saveable, so the lazy page's state holder keeps
    // it; the count never repeats (`HarnessViewModel.cropSerial`).
    var honoured by androidx.compose.runtime.saveable.rememberSaveable(node.id) { mutableStateOf(0) }
    if (openCrop != null) LaunchedEffect(openCrop) {
        if (openCrop != honoured) {
            honoured = openCrop
            open = if (paints) openTab else 0
        }
    }
    val rect = cropRectOf(node)
    val ops = com.abrah.nightmare.MaskNode.opsOf(node.type, node.params).orEmpty()
    val grow = node.params["grow"]
    val feather = node.params["feather"]
    val (outW0, outH0) = framingOutSize(node, type)
    val pad = effectivePad(node, type)
    // ⚠⚠ Keyed on the render SIZE and the padding too — keyed on the photo and
    // rect alone, a resolution change left both previews at the old shape.
    // ⭐⭐ Placed objects, on the photo BEFORE it is framed and their bands in
    // the mask — the tiles show what will render ([rememberObjectCuts]).
    val objectCuts = rememberObjectCuts(node, type)
    val stored0 = com.abrah.nightmare.MaskNode.stateOf(node)
    val live = com.abrah.nightmare.applyDefaults(type?.widgets.orEmpty(), node)
    val objectsRaw = live[com.abrah.nightmare.AddObjects.PARAM]
    // ⭐ OUTPAINT padding — the same test the sampler and the editor use.
    val padding = if (!paints) null
    else com.abrah.nightmare.CropGeometry.photoInFrame(rect.x, rect.y, rect.w, rect.h)
    // ⚠ Read so these redraw when a parse or a tap lands in its cache.
    val parsed = com.abrah.nightmare.segment.Parser.epoch
    val tapped = com.abrah.nightmare.segment.Segmenter.epoch
    // ⚠⚠⚠ **Rendered at THUMBNAIL size, and OFF the main thread.** These
    // tiles are a third of a phone wide, and they were built on the main thread
    // in the frame that opens the sheet: the objects composited onto the full
    // photo, the crop, every object's ring and the mask raster — the lag
    // reported switching to an inpaint node (2026-09-21, again 2026-09-24).
    // ⚠⚠ The SHAPE is kept exactly — drawn at `outAspect`, framing maths
    // unchanged; only the pixel count drops, and a small output is left alone.
    // The Mask tile: [base] with every layer of the mask over it, as the editor draws them.
    fun maskTileOver(base: android.graphics.Bitmap, photoBmp: android.graphics.Bitmap?): ImageBitmap {
        // ⭐ The rings drawn where their objects sit — the sampler's own
        // mask ([com.abrah.nightmare.AddObjects.resolveRings]).
        val stored = if (photoBmp == null) stored0 else com.abrah.nightmare.AddObjects.resolveRings(
            stored0, com.abrah.nightmare.AddObjects.of(live), objectCuts, photoBmp.width, photoBmp.height,
        )
        if (stored.isEmpty && padding == null) return base.asImageBitmap()
        val out = base.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
        val canvas = android.graphics.Canvas(out)
        if (!stored.isEmpty) {
            val state = com.abrah.nightmare.MaskFraming.toFrame(
                // ⚠⚠⚠ `pick =` too — it was missing HERE once, and an auto mask
                // drew as nothing on this thumbnail (2026-09-23). Cache only.
                com.abrah.nightmare.MaskTaps.resolve(
                    stored,
                    pick = { t -> photoBmp?.let { com.abrah.nightmare.segment.Parser.cachedPick(it, t) } },
                    subject = { photoBmp?.let { com.abrah.nightmare.segment.SubjectMatte.cached(null, it) } },
                ) { x, y ->
                    photoBmp?.let { com.abrah.nightmare.segment.Segmenter.cached(it, x, y)?.candidates }
                },
                rect.x, rect.y, rect.w, rect.h,
            )
            val overlay = com.abrah.nightmare.MaskRaster.overlay(state, out.width, out.height, com.abrah.nightmare.MaskRaster.OVERLAY_RGB)
            canvas.drawBitmap(
                overlay, 0f, 0f,
                android.graphics.Paint().apply { alpha = com.abrah.nightmare.MaskRaster.OVERLAY_ALPHA },
            )
        }
        // ⚠ The padding as the editor draws it: blue bands over what is not photo.
        padding?.let { com.abrah.nightmare.MaskRaster.paintPadding(out, it, PADDING_ALPHA) }
        return out.asImageBitmap()
    }
    // ⚠ ONE pass for both tiles: the mask is drawn over the crop, and two
    // passes chained through state landed a frame apart.
    val tiles2 = rememberOffMain(
        node.id, "tiles", photo, objectCuts, rect, outW0, outH0, pad,
        ops, grow, feather, parsed, tapped, objectsRaw,
    ) {
        val src = photo?.asAndroidBitmap() ?: return@rememberOffMain null
        val shown = if (objectCuts.isEmpty()) src else com.abrah.nightmare.AddObjects.composite(src, objectCuts)
        val scale = (THUMB_MAX_EDGE.toFloat() / maxOf(outW0, outH0, 1)).coerceAtMost(1f)
        val outW = (outW0 * scale).toInt().coerceAtLeast(1)
        val outH = (outH0 * scale).toInt().coerceAtLeast(1)
        val crop = CropNode.render(shown, rect.x, rect.y, rect.w, rect.h, outW, outH, pad).first
        crop to maskTileOver(crop, src)
    }
    val framed = tiles2?.first
    val masked = tiles2?.second
    // ⭐⭐ The REFERENCE tile, drawn by the same [CropNode.render] its editor
    // moves. ⚠ Target size **0, 0** — the region at its own pixels, so the
    // thumbnail keeps the shape the model is handed and cannot imply a crop to
    // the canvas ([SdSampler.runDit]).
    val refRect = refCropRectOf(node)
    val refFramed = rememberOffMain(node.id, "tile reference", refPhoto, refRect, keep = true) {
        val src = refPhoto ?: return@rememberOffMain null
        CropNode.render(
            src.asAndroidBitmap(),
            refRect.x, refRect.y, refRect.w, refRect.h,
            0, 0, CropNode.PAD_BLACK,
        ).first.asImageBitmap()
    }
    // ⭐⭐⭐ The tiles, in the order they are drawn AND tabbed. ONE list, so
    // the thumbnail row, the tab row and the index [open] holds cannot disagree
    // — they were hardcoded pairs until 2026-09-20, which is how a third
    // picture on the node ended up outside this mechanism altogether.
    // ⚠⚠ A tile EXISTS by its input, never by whether its thumbnail is ready:
    // the thumbnails arrive off the main thread, one by one, and a list built
    // from the finished ones would shift the tab indices under [open].
    val outAspect =
        if (outW0 > 0 && outH0 > 0) outW0.toFloat() / outH0
        else framed?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: 1f
    val tiles = buildList {
        if (photo != null) add(EditorTile(stringResource(R.string.crop), framed?.asImageBitmap(), panel = cropPanel))
        if (paints && photo != null) add(EditorTile(stringResource(R.string.inspector_mask), masked, panel = maskPanel))
        if (paints && photo != null) draw?.let { add(it) }
        // ⚠⚠ Not on SD 1.5 Swap: there the `reference` picture is IP-Adapter's,
        // and its tile crops it (the same `ref_*` region) — two tiles showing
        // one picture read as two inputs (reported 2026-10-01).
        if (refPhoto != null && ip == null) add(EditorTile(stringResource(R.string.inspector_reference), refFramed, panel = refPanel))
        control?.let { add(it) }
        ip?.let { add(it) }
    }
    if (tiles.isEmpty()) return
    val labels = tiles.map { it.label }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        tiles.forEachIndexed { i, tile ->
            Column(
                // ⚠ Dimmed, never removed (`docs/UI.md` §8.18): still tappable — it opens on the reason.
                Modifier.weight(1f).then(if (tile.unavailable != null) Modifier.alpha(0.38f) else Modifier),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(tile.label, style = MaterialTheme.typography.titleSmall)
                // ⚠ An empty slot of the SAME shape while the thumbnail is
                // drawn, so the row does not jump when it lands.
                val thumbModifier = Modifier
                        .fillMaxWidth()
                        // ⭐ The RESOLUTION's shape, not a fixed strip (2026-09-17),
                        // and the SAME shape for every tile in the row.
                        //
                        // ⚠⚠ A reference keeps its own aspect on the wire, and
                        // giving its TILE that aspect was the first attempt here:
                        // a portrait reference beside a square canvas made one
                        // thumbnail twice the height of the other and the row
                        // read as broken — the opposite of the consistency this
                        // was changed for. The shape it is sent at is stated in
                        // its own editor, which is where that promise belongs;
                        // `ContentScale.Fit` letterboxes it here.
                        .aspectRatio(outAspect)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { open = i }
                val thumb = tile.thumb
                if (thumb == null && tile.empty) {
                    Box(thumbModifier, contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = stringResource(R.string.inspector_cd_choose_tile, tile.label),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                } else if (thumb == null) Box(thumbModifier)
                else androidx.compose.foundation.Image(
                    bitmap = thumb,
                    contentDescription = stringResource(R.string.inspector_cd_edit_tile, tile.label.lowercase()),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = thumbModifier,
                )
            }
        }
        // ⚠⚠ The SAME half width when there is only one tile. Drawn full
        // width, a lone Crop preview looked exactly like the inline crop editor
        // it replaced, and read as "no popup" on the phone (2026-09-17).
        if (tiles.size == 1) Spacer(Modifier.weight(1f))
    }
    // ⚠ Clamped: the tile list shrinks the moment a wire is pulled, and an
    // index kept across that would open a tab that is no longer there.
    val tab = (open ?: return).coerceIn(0, tiles.lastIndex)
    val body: @Composable () -> Unit = {
        val t = tiles[tab]
        InpaintPopupBody(tab, labels, onTab = { open = it }, t.unavailable?.let { why -> { UnavailableNotice(why) } } ?: t.panel)
    }
    if (inlineTab != null) {
        Box(Modifier.fillMaxWidth().height(760.dp)) { body() }
        return
    }
    // ⭐⭐ A PULL-DOWN sheet over the node sheet, closed like it — the user's
    // call, 2026-09-26, replacing the ✕ ([com.abrah.nightmare.ui.PullDownSheet]).
    // ⚠⚠ 92% of the window's REAL frame, not of the display — a dialog asked
    // for 2153 px, got 2109 and lost its bottom 44 ([rememberDialogHeight]).
    val dialogH = rememberDialogHeight()
    com.abrah.nightmare.ui.PullDownSheet(onDismiss = { open = null }) {
        Box(Modifier.fillMaxWidth().height(dialogH * 0.92f)) { body() }
    }
}

/**
 * ⭐ A tile's tab when the model cannot use it ([EditorTile.unavailable]): the reason, in
 * ordinary hint grey — information, not a failure (`docs/UI.md` §8.5).
 */
@Composable
private fun UnavailableNotice(why: String) {
    Text(
        why,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(16.dp),
    )
}

/**
 * ⭐ The popup's content: the two tabs side by side and the tab's panel — its
 * picture CENTRED in the width, the controls under it.
 */
@Composable
internal fun InpaintPopupBody(
    tab: Int,
    labels: List<String>,
    onTab: (Int) -> Unit,
    /** ⚠ The SELECTED tab's panel — the caller's tile list owns which. */
    panel: @Composable () -> Unit,
) {
    // ⚠⚠⚠ **Rule changed AGAIN 2026-09-26, at the user's ask: no ✕ — the
    // window is a pull-down sheet like every other** (the caller). On
    // 2026-09-23 it had gone the other way, because its own hand-built drag
    // closed it while scrolling to the checkboxes; a real sheet only pulls
    // once the content is at its top (`docs/LEGACY.md`).
    Column(
        Modifier.fillMaxSize()
            // ⭐ Kept: every touch-down in this window, seen FIRST and consumed
            // never (`Initial` pass). With `NmMaskTouch` in [MaskEditor] it
            // says whether a touch that did nothing reached the window at all
            // (reported 2026-09-23: drags on the frame's sides register nothing).
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        e.changes.filter { it.pressed && !it.previousPressed }.forEach {
                            android.util.Log.i(
                                "NmPopupTouch",
                                "down x=${it.position.x.toInt()} y=${it.position.y.toInt()} " +
                                    "window=${size.width}x${size.height}",
                            )
                        }
                    }
                }
            }
            // ⚠⚠ VERTICAL padding only here — the side gutters live INSIDE the
            // scrolling column below. They sat out here, so a drag beside the
            // picture belonged to nothing and the window could not be scrolled
            // at all while the picture filled the width (reported 2026-09-23:
            // *"how am i supposed to scroll this"*).
            .padding(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            // ⭐ Two tabs SIDE BY SIDE, each half the row, in the pill style
            // of [com.abrah.nightmare.ui.SwipeTabs].
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                labels.forEachIndexed { i, label ->
                    val on = tab == i
                    androidx.compose.material3.Surface(
                        onClick = { onTab(i) },
                        shape = RoundedCornerShape(20.dp),
                        color = if (on) MaterialTheme.colorScheme.secondaryContainer
                        else androidx.compose.ui.graphics.Color.Transparent,
                        border = if (on) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (on) MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            maxLines = 1,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        )
                    }
                }
            }
        }
        Column(
            // ⚠ The gutter is INSIDE the scroll (padding after verticalScroll),
            // 24dp so a thumb fits beside the picture and scrolls the window.
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            // ⚠ The EDITORS centre themselves (window-fit, [CropEditor]); the
            // text under them stays left-aligned like every other sheet.
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            panel()
        }
    }
}

/**
 * ⭐⭐⭐ **How tall a picture may be in the sheet** — ONE number, asked by
 * every surface that draws one.
 *
 * ⚠⚠ It was `min(240.dp, 40% of the window)` for the node's own picture and
 * `min(180.dp, 30%)` for the Received one above it, written out at two call
 * sites. Two pictures meant to be COMPARED drawn at two different caps makes
 * the smaller one read as the worse render, and 240dp on a 900dp window left
 * most of the sheet empty — *"dont u see all the free space vertically"*,
 * 2026-09-22.
 *
 * ⚠ Bounded by the WINDOW, not a flat dp: in landscape the whole window is
 * ~360dp tall, so a flat cap is the entire screen.
 *
 * @param pair true when a Received/Made stack is being drawn, so the two
 *   together plus their labels and icon rows still fit a scroll's worth.
 */
@Composable
internal fun pictureCap(pair: Boolean = false): androidx.compose.ui.unit.Dp {
    val window = LocalConfiguration.current.screenHeightDp.dp
    return if (pair) minOf(280.dp, window * 0.32f) else minOf(420.dp, window * 0.52f)
}

/**
 * ⭐ The little BAT toggle beside a sweepable knob.
 *
 * ⚠ It shows ARMED state by colour, not by a second label: the row is already
 * a name, a value and a slider, and a fourth element would wrap on a phone.
 */
/** ⭐ An ARMED knob's row: its name, what it will sweep, and the toggle. ONE function for the choice and the range. */
@Composable
private fun ArmedSweepRow(label: String, values: List<String>, armed: String, shown: String = values.joinToString(", "), onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                stringResource(R.string.inspector_batching_values, values.size, shown),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        BatchToggle(armed = armed, onClick = onClick)
    }
}

/** ⭐ [BatchToggle] on a prose box's top border, in the sheet's colour, as [TranslateToggle] sits there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BorderBatchToggle(armed: String?, onClick: () -> Unit) {
    Surface(
        color = androidx.compose.material3.BottomSheetDefaults.ContainerColor,
        shape = CircleShape,
        modifier = Modifier.padding(end = 8.dp).offset(y = (-8).dp),
    ) { BatchToggle(armed = armed, onClick = onClick) }
}

@Composable
private fun BatchToggle(armed: String?, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) {
        Icon(
            com.abrah.nightmare.ui.BatchIcon,
            contentDescription = if (armed == null) stringResource(R.string.inspector_sweep_this)
            else stringResource(R.string.inspector_sweeping, armed),
            tint = if (armed != null) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * ⭐⭐ The prompt box's tag toolbar, shown while the box is being edited — local-dream's
 * (`PromptTagTextField`), the user's ask 2026-10-08. ↑ / ↓ the weight of the tag
 * under the caret, ✕ delete it, + a new one after it, then undo / redo. The edits
 * are [com.abrah.nightmare.PromptTags]; 32dp buttons, [PictureActions]' size.
 */
@Composable
private fun PromptToolbar(
    canUndo: Boolean,
    canRedo: Boolean,
    onHeavier: () -> Unit,
    onLighter: () -> Unit,
    onDelete: () -> Unit,
    onAdd: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
) {
    @Composable
    fun B(icon: androidx.compose.ui.graphics.vector.ImageVector, what: Int, enabled: Boolean = true, onClick: () -> Unit) =
        IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(32.dp)) {
            Icon(icon, contentDescription = stringResource(what), modifier = Modifier.size(20.dp))
        }
    Row(verticalAlignment = Alignment.CenterVertically) {
        B(androidx.compose.material.icons.Icons.Filled.KeyboardArrowUp, R.string.tag_heavier, onClick = onHeavier)
        B(androidx.compose.material.icons.Icons.Filled.KeyboardArrowDown, R.string.tag_lighter, onClick = onLighter)
        B(androidx.compose.material.icons.Icons.Filled.Close, R.string.tag_delete, onClick = onDelete)
        B(androidx.compose.material.icons.Icons.Filled.Add, R.string.tag_add, onClick = onAdd)
        Spacer(Modifier.width(12.dp))
        B(com.abrah.nightmare.ui.UndoIcon, R.string.tag_undo, enabled = canUndo, onClick = onUndo)
        B(com.abrah.nightmare.ui.RedoIcon, R.string.tag_redo, enabled = canRedo, onClick = onRedo)
    }
}

/** A picture on the canvas the describe button can read — its node's name, its image id. */
internal data class DescribePicture(val label: String, val imageId: String, val bitmap: ImageBitmap?)

/**
 * ⭐ Every picture on the canvas a person would mean by "this one": what an IMAGE
 * node holds (the i2i photo, a reference) and what an OUTPUT node made. ⚠ Not the
 * samplers' own previews — those are the output's picture a second time.
 */
internal fun describePictures(
    state: CanvasState,
    types: Map<String, com.abrah.nightmare.NodeType>,
    imageFor: (String) -> ImageBitmap?,
): List<DescribePicture> =
    state.workflow.graph.nodes
        .filter { it.type == "core.image" || it.type == com.abrah.nightmare.MediaOutputNode.name }
        .mapNotNull { n ->
            val id = state.previews[n.id]?.first ?: return@mapNotNull null
            DescribePicture(com.abrah.nightmare.nodeNameOf(n, types).primary, id, imageFor(id))
        }
        .distinctBy { it.imageId }

/**
 * ⭐⭐ The prompt's describe button (`docs/FLORENCE.md`) — [TranslateToggle]'s
 * look, and ONE dialog that walks three steps: pick a picture, wait, then (when
 * the prompt already has text) add or replace.
 *
 * ⚠ The decisions are the user's, 2026-10-08: a button with a picker and NO wire
 * (the prompt node stays a source, and a port here would read like the sampler's
 * `reference`, which copies a look, not words); ask before touching text already
 * there; sentences now, booru tags later.
 *
 * ⚠⚠ The photo picker is registered HERE, unconditionally — not inside the
 * dialog's `if`, which flips while the picker is up ([rememberImagePick]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DescribeToggle(
    prompt: String,
    pictures: List<DescribePicture>,
    defaultMode: com.abrah.nightmare.DescribeMode,
    /** ⭐ The vision chip's first style for this prompt, or null for no vision chip. */
    visionMode: com.abrah.nightmare.DescribeMode?,
    onDescribe: (picture: String, mode: com.abrah.nightmare.DescribeMode, done: (String?) -> Unit) -> Unit,
    onWrite: (String) -> Unit,
    /** ⚠ Read at the TAP — whether "Describing…" is true, or a download popup is coming. */
    isReady: (com.abrah.nightmare.DescribeMode) -> Boolean,
) {
    var open by remember { mutableStateOf(false) }
    // ⭐ Opens on the checkpoint's kind (tags for an anime model) — the user's call, 2026-10-08.
    var mode by androidx.compose.runtime.saveable.rememberSaveable(defaultMode) { mutableStateOf(defaultMode) }
    // ⚠ A layout is a MOSS-Image prompt only (GitHub #158: an Anima prompt got the layout's JSON, "label" and "bbox"
    // and all). Kept from an earlier MOSS prompt, it falls back to the style this checkpoint reads.
    if (mode == com.abrah.nightmare.DescribeMode.VLM_LAYOUT && visionMode != com.abrah.nightmare.DescribeMode.VLM_LAYOUT) {
        mode = visionMode ?: defaultMode
    }
    var working by remember { mutableStateOf(false) }
    var offer by remember { mutableStateOf<String?>(null) }
    // ⚠ The text as it is when the caption LANDS, not when the tap happened.
    val latest = androidx.compose.runtime.rememberUpdatedState(prompt)
    // ⚠ A dialog closed while describing must not write when the caption lands.
    var ticket by remember { mutableStateOf(0) }
    val start: (String) -> Unit = { picture ->
        // ⚠⚠ A missing model is NOT "Describing…". Reported from the phone,
        // 2026-10-08: the spinner sat over the download popup, so it read as
        // working while nothing would happen until the person pressed Download.
        // ⇒ Step aside for the popup; the caption, when the download lands, opens
        // the dialog again at the add/replace question (or fills an empty prompt).
        val ready = isReady(mode)
        working = ready
        if (!ready) open = false
        val mine = ++ticket
        onDescribe(picture, mode) { caption ->
            if (mine != ticket) return@onDescribe
            working = false
            when {
                caption.isNullOrBlank() -> open = false
                latest.value.isBlank() -> { onWrite(caption); open = false }
                else -> { offer = caption; open = true }
            }
        }
    }
    val pick = rememberImagePick { uri -> start(uri) }
    val close: () -> Unit = { open = false; working = false; offer = null; ticket += 1 }

    Surface(
        color = androidx.compose.material3.BottomSheetDefaults.ContainerColor,
        shape = CircleShape,
        modifier = Modifier.padding(end = 8.dp).offset(y = (-8).dp),
    ) {
        IconButton(onClick = { open = true }, modifier = Modifier.size(32.dp)) {
            Icon(
                com.abrah.nightmare.ui.DescribeIcon,
                contentDescription = stringResource(R.string.describe_action),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
    if (!open) return
    val caption = offer
    when {
        // ⭐ §8.10's ALTERNATIVES shape: tappable rows, one Cancel — choosing is
        // the confirmation. ⚠ The caption is SHOWN, so nothing is written unread.
        caption != null -> AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.describe_offer_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // ⚠ Bounded and scrolled, as the enhancer's answer is: a long description pushed Add and Replace
                    // below the dialog, leaving only Cancel (GitHub #158).
                    Text(
                        caption, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    )
                    Spacer(Modifier.height(8.dp))
                    StudioTextButton(onClick = {
                        onWrite(com.abrah.nightmare.ImageCaption.appended(latest.value, caption)); close()
                    }) { Text(stringResource(R.string.describe_add)) }
                    StudioTextButton(onClick = { onWrite(caption); close() }) {
                        Text(stringResource(R.string.describe_replace))
                    }
                }
            },
            confirmButton = {},
            dismissButton = { StudioOutlinedButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
        )
        working -> AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.describe_action)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp))
                        Text(stringResource(R.string.describe_working), style = MaterialTheme.typography.bodyMedium)
                    }
                    // ⭐ The vision model's answer as it is written (GitHub #120): tens of seconds of a bare spinner read as a hang.
                    if (mode.vision != null) {
                        val live by com.abrah.nightmare.vlm.VisionDescriber.live.collectAsState()
                        if (live.isNotBlank()) {
                            Text(
                                live.trim(),
                                style = NoteTextStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 8,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { StudioOutlinedButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
        )
        else -> AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.describe_action)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val words = mapOf(
                        com.abrah.nightmare.DescribeMode.SHORT to stringResource(R.string.describe_short),
                        com.abrah.nightmare.DescribeMode.DETAILED to stringResource(R.string.describe_detailed),
                        com.abrah.nightmare.DescribeMode.TAGS to stringResource(R.string.describe_tags),
                    )
                    // ⭐ The vision model is ONE chip (GitHub #120); what it writes is the row under it.
                    val vlmWord = stringResource(R.string.describe_vlm)
                    val vision = mode.vision != null
                    Chooser(
                        label = stringResource(R.string.describe_length),
                        hint = stringResource(
                            when {
                                vision -> R.string.describe_vlm_hint
                                mode == com.abrah.nightmare.DescribeMode.TAGS -> R.string.describe_tags_hint
                                else -> R.string.describe_words_hint
                            },
                        ),
                        options = words.values.toList() + listOfNotNull(vlmWord.takeIf { visionMode != null }),
                        current = if (vision) vlmWord else words.getValue(mode),
                        onPick = { w ->
                            mode = if (w == vlmWord) {
                                if (vision) mode else visionMode ?: mode
                            } else words.entries.first { it.value == w }.key
                        },
                    )
                    if (vision) {
                        val forms = listOfNotNull(
                            com.abrah.nightmare.DescribeMode.VLM_PROSE to stringResource(R.string.describe_vlm_prose),
                            com.abrah.nightmare.DescribeMode.VLM_TAGS to stringResource(R.string.describe_tags),
                            (com.abrah.nightmare.DescribeMode.VLM_LAYOUT to stringResource(R.string.layout_tab))
                                .takeIf { visionMode == com.abrah.nightmare.DescribeMode.VLM_LAYOUT },
                        ).toMap()
                        Chooser(
                            label = stringResource(R.string.describe_vlm_form),
                            hint = null,
                            options = forms.values.toList(),
                            current = forms.getValue(mode),
                            onPick = { w -> mode = forms.entries.first { it.value == w }.key },
                        )
                    }
                    Text(stringResource(R.string.describe_on_canvas), style = MaterialTheme.typography.labelLarge)
                    if (pictures.isEmpty()) {
                        Text(
                            stringResource(R.string.describe_none_on_canvas),
                            style = NoteTextStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (p in pictures) {
                                Column(
                                    Modifier.width(72.dp).clickable { start(p.imageId) },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box(
                                        Modifier.size(72.dp).clip(RoundedCornerShape(8.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant),
                                    ) {
                                        p.bitmap?.let {
                                            Image(it, contentDescription = p.label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                        }
                                    }
                                    Text(p.label, style = NoteTextStyle, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    com.abrah.nightmare.ui.StudioOutlinedButton(onClick = pick, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.describe_from_phone))
                    }
                }
            },
            confirmButton = {},
            dismissButton = { StudioOutlinedButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * ⭐⭐ The prompt's translate button, and its undo — [BatchToggle]'s size and
 * tint, the knob-row icon beside it.
 *
 * ⚠ Painted in the SHEET's colour so it cuts the field's top border the way
 * the label does on the other side. ⚠ Raised 8dp to sit ON that border (the
 * outlined field's label inset); the top 8dp of it is outside its parent and
 * takes no touches, which leaves 24 of its 32dp.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TranslateToggle(undo: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = androidx.compose.material3.BottomSheetDefaults.ContainerColor,
        shape = CircleShape,
        modifier = modifier.padding(end = 8.dp).offset(y = (-8).dp),
    ) {
        IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) {
            Icon(
                if (undo) com.abrah.nightmare.ui.UndoIcon else com.abrah.nightmare.ui.TranslateIcon,
                contentDescription = stringResource(if (undo) R.string.translate_undo else R.string.translate_action),
                tint = if (undo) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/**
 * ⭐⭐ The prompt enhancer's button (`docs/FLORENCE.md` §7): Qwen3-VL rewrites the prompt into what the wired checkpoint
 * reads, the answer streaming in a dialog as the describe button's does; the result is SHOWN with Use it, Try again (a
 * new seed) and Cancel, never written unread. Once used, the slot is Undo while the box still holds the result.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EnhanceToggle(prompt: String, onEnhance: (seed: Int, done: (String?) -> Unit) -> Unit, onWrite: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var offer by remember { mutableStateOf<String?>(null) }
    // (the text before, the text written): Undo while the box holds the second.
    var undo by remember { mutableStateOf<Pair<String, String>?>(null) }
    var ticket by remember { mutableStateOf(0) }
    val latest = androidx.compose.runtime.rememberUpdatedState(prompt)
    val appCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val start: () -> Unit = {
        offer = null
        // ⚠⚠ GitHub #151: with the model missing, the download popup opened UNDER this dialog's spinner and showed only
        // after Cancel ("waits for several minutes"). [DescribeToggle]'s rule: step aside for the popup; the answer,
        // when the download lands, opens the dialog again.
        open = com.abrah.nightmare.vlm.VisionDescriber.isInstalled(appCtx)
        val mine = ++ticket
        onEnhance(kotlin.random.Random.nextInt(1, Int.MAX_VALUE)) { text ->
            if (mine != ticket) return@onEnhance
            if (text.isNullOrBlank()) open = false else { offer = text; open = true }
        }
    }
    val close: () -> Unit = { open = false; offer = null; ticket += 1 }
    val undoing = undo?.takeIf { it.second == prompt }
    Surface(
        color = androidx.compose.material3.BottomSheetDefaults.ContainerColor,
        shape = CircleShape,
        modifier = Modifier.padding(end = 8.dp).offset(y = (-8).dp),
    ) {
        IconButton(
            onClick = {
                if (undoing != null) { onWrite(undoing.first); undo = null } else start()
            },
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                if (undoing != null) com.abrah.nightmare.ui.UndoIcon else com.abrah.nightmare.ui.SparkleIcon,
                contentDescription = stringResource(if (undoing != null) R.string.enhance_undo else R.string.enhance_action),
                tint = if (undoing != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
    if (!open) return
    val text = offer
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.enhance_action)) },
        text = {
            Column(
                Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (text == null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp))
                        Text(stringResource(R.string.enhance_working), style = MaterialTheme.typography.bodyMedium)
                    }
                    val live by com.abrah.nightmare.vlm.VisionDescriber.live.collectAsState()
                    if (live.isNotBlank()) {
                        Text(live.trim(), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Text(text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            if (text != null) {
                com.abrah.nightmare.ui.DialogButtonStack {
                    com.abrah.nightmare.ui.StudioButton(
                        onClick = { undo = latest.value to text; onWrite(text); close() },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.enhance_use)) }
                    StudioOutlinedButton(onClick = start, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.enhance_again))
                    }
                    StudioOutlinedButton(onClick = close, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
        },
        dismissButton = if (text == null) {
            { StudioOutlinedButton(onClick = close) { Text(stringResource(R.string.cancel)) } }
        } else null,
    )
}

/**
 * ⭐⭐ Arm a knob for a sweep — **with sliders, never a text box.**
 *
 * ⚠⚠⚠ The first version asked people to type `1..20 by 2`. That is a grammar to
 * learn, on a phone keyboard, where a typo is silent until the count reads zero
 * — and the person typing it has a slider for every other number in this app.
 * Reported bluntly from the phone, 2026-09-10.
 *
 * ⇒ Three shapes, one per kind of knob:
 *  - a **range** (`steps`, `cfg`, `denoise`): from, to, and a step that can only
 *    grow, in multiples of the knob's own increment
 *  - a **set** (`scheduler`): multi-select over its declared options
 *  - a **count** (`seed`): how many, because a seed is an identifier rather than
 *    a magnitude and "seeds 1000..1009" is nobody's intent
 *
 * ⚠⚠ **The step only gets COARSER.** `cfg` moves in 0.1; allowing finer makes
 * 1..20 into 1900 renders, and the cap would then refuse after the work of
 * setting it up rather than before. ⚠ And `to` is SNAPPED to the last value the
 * step actually reaches — otherwise the slider shows a bound the sweep never
 * produces, which is a control lying about its own state.
 */
@Composable
private fun BatchDialog(
    node: com.abrah.nightmare.Node,
    widget: Widget,
    alreadyArmed: Int,
    onDismiss: () -> Unit,
    onSet: (String) -> Unit,
) {
    val stored = com.abrah.nightmare.BatchParams.armed(node, widget.name).orEmpty()
    val sweep = remember(widget) {
        com.abrah.nightmare.BatchParams.sweepFor(
            widget.name, widget.min, widget.max, widget.type == "int",
        )
    }
    val isRange = com.abrah.nightmare.BatchParams.isRange(widget.name)

    // ⚠ Seeded from what is already armed, so reopening an armed knob shows
    // where it is instead of resetting it.
    val parsed = remember(stored) { com.abrah.nightmare.BatchValues.parse(stored) }
    var from by remember {
        mutableStateOf(parsed.firstOrNull()?.toFloatOrNull() ?: sweep.min.toFloat())
    }
    var to by remember {
        mutableStateOf(parsed.lastOrNull()?.toFloatOrNull() ?: sweep.max.toFloat())
    }
    // How many of the knob's natural increments one sweep step is.
    var mult by remember {
        mutableStateOf(
            if (parsed.size > 1) {
                val d = (parsed[1].toFloatOrNull() ?: 0f) - (parsed[0].toFloatOrNull() ?: 0f)
                (d / sweep.step).roundToInt().coerceAtLeast(1)
            } else {
                1
            }
        )
    }
    var chosen by remember {
        mutableStateOf(stored.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet())
    }
    // ⭐ The SEED is swept by COUNT ([com.abrah.nightmare.BatchParams.isCount]): one "how many" slider. ⚠ From/to
    // sliders over 1..10 read as seeds 1, 2, 3, while `rollSeeds` swaps them for random ones at the start.
    val isCount = com.abrah.nightmare.BatchParams.isCount(widget.name)
    // ⭐ A PROMPT batch (#137): whole prompts, one per line, the node's own prompt as the first when nothing is armed.
    val isList = com.abrah.nightmare.BatchParams.isList(widget.name)
    var listText by remember {
        mutableStateOf(stored.ifBlank { node.params[widget.name].orEmpty().lines().joinToString(" ").trim() })
    }
    var count by remember {
        mutableStateOf(parsed.size.takeIf { it >= com.abrah.nightmare.BatchParams.MIN_PER_AXIS } ?: 4)
    }

    // ⚠⚠ Everything below is DERIVED from the sliders — no second source of
    // truth to drift from them.
    // ⚠⚠ **The sliders CORRECT THEMSELVES rather than letting you build an
    // invalid sweep and then refusing it.** The user's call, 2026-09-10: force
    // the controls to fit the validation.
    //
    // Two corrections, in this order:
    //  - too MANY values: the step is coarsened until the count fits the cap,
    //    because the range is what the person chose and the step is the thing
    //    they care least about
    //  - too FEW (one value): the step is fined back down, because a sweep of
    //    one is not a sweep and the cheapest fix is a smaller stride
    val maxMult = maxStepMultiple(sweep)
    val fitted = remember(from, to, mult, sweep) {
        var m = mult.coerceIn(1, maxMult)
        val span0 = (to - from).coerceAtLeast(0f)
        // Coarsen while the count is over the ceiling.
        while (m < maxMult &&
            (span0 / (sweep.step * m).toFloat()).toInt() + 1 >
            com.abrah.nightmare.BatchParams.MAX_PER_AXIS
        ) m++
        // …then fine down while the count is under the floor.
        while (m > 1 &&
            (span0 / (sweep.step * m).toFloat()).toInt() + 1 <
            com.abrah.nightmare.BatchParams.MIN_PER_AXIS
        ) m--
        m
    }
    val step = (sweep.step * fitted).toFloat()
    val span = (to - from).coerceAtLeast(0f)
    val n = if (step <= 0f) 0 else (span / step).toInt() + 1
    val snappedTo = from + step * (n - 1).coerceAtLeast(0)
    val dp = if (sweep.int) 0 else if (sweep.step < 0.1) 2 else 1
    val values = if (n <= 0) emptyList() else (0 until n).map { i ->
        val v = from + step * i
        if (sweep.int) v.roundToInt().toString() else fixed(v, dp)
    }

    val spec = when {
        isList -> listText
        !isRange -> chosen.joinToString(", ")
        isCount -> (1..count).joinToString(", ")
        else -> values.joinToString(", ")
    }
    val others = alreadyArmed -
        (if (com.abrah.nightmare.BatchParams.armed(node, widget.name) != null) 1 else 0)
    val why = com.abrah.nightmare.BatchParams.refusalFor(widget.name, spec, others)
    val armedValues = com.abrah.nightmare.BatchParams.valuesOf(widget.name, spec)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.inspector_sweep_title, widget.name.localizedKnobWord())) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when {
                    isList -> {
                        Text(
                            stringResource(R.string.inspector_sweep_prompts_note, com.abrah.nightmare.BatchParams.MAX_PER_AXIS),
                            style = NoteTextStyle,
                        )
                        OutlinedTextField(
                            value = listText,
                            onValueChange = { listText = it },
                            minLines = 4,
                            maxLines = 10,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    // ⭐ SCHEDULER: a set, with no order to make a range from.
                    !isRange -> {
                        Text(
                            stringResource(R.string.inspector_pick_up_to, com.abrah.nightmare.BatchParams.MAX_PER_AXIS),
                            style = NoteTextStyle,
                        )
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (o in widget.options.orEmpty()) {
                                FilterChip(
                                    selected = o in chosen,
                                    onClick = {
                                        chosen = if (o in chosen) chosen - o else chosen + o
                                    },
                                    // ⚠ The scheduler's LABEL, as the armed row writes it; `dpm_sde_karras` is an id.
                                    label = { Text(if (widget.name == "scheduler") ModelCatalog.schedulerLabel(o) else o, fontSize = 12.sp) },
                                    shape = RoundedCornerShape(10.dp),
                                )
                            }
                        }
                    }
                    isCount -> {
                        Text(stringResource(R.string.inspector_sweep_count, count), style = MaterialTheme.typography.bodyMedium)
                        Slider(
                            value = count.toFloat(),
                            onValueChange = {
                                count = it.roundToInt().coerceIn(
                                    com.abrah.nightmare.BatchParams.MIN_PER_AXIS, com.abrah.nightmare.BatchParams.MAX_PER_AXIS,
                                )
                            },
                            valueRange = com.abrah.nightmare.BatchParams.MIN_PER_AXIS.toFloat()..com.abrah.nightmare.BatchParams.MAX_PER_AXIS.toFloat(),
                            steps = com.abrah.nightmare.BatchParams.MAX_PER_AXIS - com.abrah.nightmare.BatchParams.MIN_PER_AXIS - 1,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    // ⭐ RANGE: from, to, and a step that only gets coarser.
                    else -> {
                        Text(stringResource(R.string.inspector_from, fixed(from, dp)), style = MaterialTheme.typography.bodyMedium)
                        Slider(
                            value = from,
                            onValueChange = {
                                from = snapToStep(it, sweep)
                                if (to < from) to = from
                            },
                            valueRange = sweep.min.toFloat()..sweep.max.toFloat(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            stringResource(R.string.inspector_to, fixed(snappedTo, dp)),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Slider(
                            value = to,
                            onValueChange = { to = snapToStep(it, sweep).coerceAtLeast(from) },
                            valueRange = sweep.min.toFloat()..sweep.max.toFloat(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        // ⚠⚠ In MULTIPLES of the knob's own increment, so it can
                        // never go finer than the knob itself moves.
                        Text(stringResource(R.string.inspector_step, fixed(step, dp)), style = MaterialTheme.typography.bodyMedium)
                        Slider(
                            // ⚠ Shows the FITTED value, so the handle sits where
                            // the sweep actually is rather than where the drag
                            // left it — a slider that disagrees with its own
                            // result is the thing this correction exists to stop.
                            value = fitted.toFloat(),
                            onValueChange = { mult = it.roundToInt().coerceAtLeast(1) },
                            valueRange = 1f..maxMult.toFloat(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                // ⭐⭐ What it will actually run, always. This line is what
                // replaces having to understand a grammar.
                Text(
                    why ?: when {
                        armedValues.isEmpty() -> stringResource(R.string.inspector_not_sweeping)
                        isCount -> stringResource(R.string.inspector_sweep_seeds, armedValues.size)
                        isList -> stringResource(R.string.inspector_sweep_prompts, armedValues.size)
                        else -> stringResource(
                            R.string.inspector_sweep_runs,
                            armedValues.size,
                            armedValues.joinToString(", ") { if (widget.name == "scheduler") ModelCatalog.schedulerLabel(it) else it },
                        )
                    },
                    style = NoteTextStyle,
                    color = if (why != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            StudioButton(
                onClick = { onSet(spec); onDismiss() },
                enabled = why == null,
            ) { Text(stringResource(if (armedValues.isEmpty()) R.string.inspector_release else R.string.inspector_arm)) }
        },
        dismissButton = {
            // ⚠ Release reachable WITHOUT dragging a slider to nothing — one
            // tap, the same as the run bar's ✕.
            if (com.abrah.nightmare.BatchParams.armed(node, widget.name) != null) {
                StudioOutlinedButton(onClick = { onSet(""); onDismiss() }) { Text(stringResource(R.string.inspector_release)) }
            } else {
                StudioOutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

/** ⚠ Snap to the knob's own increment, so a slider cannot land between values. */
private fun snapToStep(v: Float, sweep: com.abrah.nightmare.BatchParams.Sweep): Float {
    val s = sweep.step.toFloat()
    if (s <= 0f) return v
    return ((v / s).roundToInt() * s).coerceIn(sweep.min.toFloat(), sweep.max.toFloat())
}

/**
 * ⚠ How coarse the step may get: enough that the widest range still holds at
 * least two values, so the slider never reaches a setting that means nothing.
 */
private fun maxStepMultiple(sweep: com.abrah.nightmare.BatchParams.Sweep): Int {
    val steps = ((sweep.max - sweep.min) / sweep.step).toInt()
    return (steps / 2).coerceAtLeast(1)
}

/**
 * ⚠⚠ `Locale.ROOT`, and this is not pedantry. `"%.2f".format(1.5f)` uses the
 * DEFAULT locale, which across much of the world writes `1,50` — and
 * `"1,50".toFloatOrNull()` is null, so the param becomes unparseable and the
 * node throws `param "cfg" is not a number` at Run. A number a slider writes
 * has to be readable by the parser that reads it back.
 */
internal fun fixed(v: Float, decimals: Int): String =
    String.format(java.util.Locale.ROOT, "%.${decimals}f", v)

@Composable
private fun ChoiceRow(
    label: String,
    hint: String?,
    options: List<String>,
    current: String,
    onPick: (String) -> Unit,
    onInfo: (() -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // ⚠ The same label style as a slider's (`bodyMedium`), not the hint's:
        // a knob's name reads alike whichever control draws it (§7.4).
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (o in options) {
                FilterChip(
                    selected = o == current,
                    onClick = { onPick(o) },
                    // ⚠ A chip is pressed, so it is Capitalised (§7.1). The VALUE
                    // written stays `black` — only what is drawn changes.
                    label = { Text(o.replaceFirstChar { it.uppercase() }, fontSize = 12.sp) },
                    shape = RoundedCornerShape(10.dp),
                    colors = FilterChipDefaults.filterChipColors(),
                )
            }
            // ⭐ Right after the last choice ("As is" on Motion transfer).
            onInfo?.let { ChoiceInfoButton(label, it) }
        }
        hint?.let {
            Text(it, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * ⭐ The node page's LoRA picker, out of [NodeInspectorBody]. ⚠ Its own function for size, not reuse: R8 built that
 * ~17k-instruction method with one register an object on one path and an int on another, which ART below 17 rejects
 * (1.6.207's crash on open, and again before 1.6.210's release: `tools/verify_dex.sh`). Every block moved out of it
 * keeps it further from that edge.
 */
@Composable
private fun NodeLoraPicker(
    nodeId: String,
    node: com.abrah.nightmare.Node,
    type: NodeType?,
    loraEpoch: Int,
    onSetParam: (node: String, name: String, value: String) -> Unit,
    onImportLora: (() -> Unit)?,
    onBrowseLoras: ((com.abrah.nightmare.LoraSources.Target) -> Unit)?,
    onAddToPrompt: ((String) -> Unit)?,
    onReplacePrompt: ((String) -> Unit)?,
    onDeleteLora: ((String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // ⚠ Re-read every time it opens: an import on the Settings tab
    // happens while a graph is on the canvas, and a list cached at
    // composition would not show the file that was just added.
    // ⚠⚠ Keyed on [loraEpoch] as well, so an Add made from INSIDE this
    // dialog lands in its own list. Without it the read is remembered
    // across the import and the file a person just picked is invisible
    // until they close and reopen — which is exactly the shape of bug
    // the Add button was added to remove.
    // ⚠⚠ OFF the main thread ([rememberOffMain], `docs/UI.md` §8.9a): a directory scan in composition is what
    // made this sheet open choppy once already (the note at the top of [NodeInspector]).
    val installed = rememberOffMain(nodeId, "lora files", loraEpoch) {
        com.abrah.nightmare.BackendProcess.lorasDir(ctx).listFiles { f ->
            f.isFile && f.extension.equals("safetensors", ignoreCase = true)
        }.orEmpty().map { it.name to it.length() }.sortedBy { it.first.lowercase() }
    }
    // ⭐ Each file's date and base (headers only, cached), read off the main thread.
    val library by androidx.compose.runtime.produceState<List<com.abrah.nightmare.LoraLibrary.Item>?>(null, loraEpoch) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.abrah.nightmare.LoraLibrary.list(
                com.abrah.nightmare.BackendProcess.lorasDir(ctx), com.abrah.nightmare.LoraLibrary.baseOverrides(ctx),
            )
        }
    }
    // ⭐ Notes beside the files ([com.abrah.nightmare.LoraNotes]); re-read
    // with the list, written straight back on save.
    val loraDir = com.abrah.nightmare.BackendProcess.lorasDir(ctx)
    val notesRead = rememberOffMain(nodeId, "lora notes", loraEpoch) { com.abrah.nightmare.LoraNotes.read(loraDir) }
    var savedNotes by remember(loraEpoch) { mutableStateOf<Map<String, String>?>(null) }
    // ⚠ Nothing until both land (a frame or two): a picker drawn on an EMPTY list marks every chosen LoRA missing.
    if (installed == null || notesRead == null) return
    val loraNotes = savedNotes ?: notesRead
    LoraPicker(
        installed = installed,
        spec = node.params[com.abrah.nightmare.SdSampler.LORAS].orEmpty(),
        onSet = { onSetParam(nodeId, com.abrah.nightmare.SdSampler.LORAS, it) },
        onDismiss = onDismiss,
        onImport = onImportLora,
        // ⭐ Only where this family's LoRAs can be searched ([com.abrah.nightmare.LoraSources.Target.of]).
        onBrowse = (type as? com.abrah.nightmare.SdSampler)?.family
            ?.let { com.abrah.nightmare.LoraSources.Target.of(it) }
            ?.let { t -> onBrowseLoras?.let { cb -> { cb(t) } } },
        notes = loraNotes,
        onSaveNote = { name, note ->
            savedNotes = com.abrah.nightmare.LoraNotes.write(loraDir, name, note)
        },
        onAddToPrompt = onAddToPrompt,
        onReplacePrompt = onReplacePrompt,
        onDelete = onDeleteLora,
        library = library,
        nodeBase = if (node.type == com.abrah.nightmare.npu.H3Node.name) com.abrah.nightmare.LoraLibrary.Base.H3
        else if (node.type in com.abrah.nightmare.WAN_TYPES) com.abrah.nightmare.LoraLibrary.Base.WAN
        else (type as? com.abrah.nightmare.SdSampler)?.family?.let { f ->
            com.abrah.nightmare.ModelCatalog.byId(node.params["model"].orEmpty())?.takeIf { it.family == f }
                ?.let { com.abrah.nightmare.LoraLibrary.Base.of(it) } ?: com.abrah.nightmare.LoraLibrary.Base.of(f)
        },
        experimental = com.abrah.nightmare.LoraSources.Target.experimental((type as? com.abrah.nightmare.SdSampler)?.family),
        // ⭐ GitHub #51: below 0 where the engine takes it, the DiT families and Wan (`LoraSpec.MIN_NEGATIVE`).
        allowNegative = node.type in com.abrah.nightmare.WAN_TYPES ||
            (type as? com.abrah.nightmare.SdSampler)?.family?.dit == true,
    )
}

/**
 * Choose an image, and keep the right to read it.
 *
 * ⚠⚠ `takePersistableUriPermission` is the load-bearing line. Without it the
 * grant dies with the process, so a workflow saved today fails tomorrow with a
 * SecurityException — which `LoadImageNode` reports as "pick the image again",
 * a message that should be rare rather than routine.
 *
 * ⚠ `OpenDocument`, not `GetContent`: only the former's URIs can be persisted.
 * `GetContent` hands back a one-shot grant that looks identical until it stops
 * working. ⭐ The PHOTO PICKER's URIs persist too (`PickVisualMedia`, Android's
 * "persist media file access"), which is what lets it be the default.
 */
/**
 * ⭐⭐ The two ways to choose a picture: [photos] (the system photo picker, the
 * default — the user's call, 2026-10-01: *"use photo & video picker instead of
 * the file app"*) and [files] (the document picker, for a picture the gallery
 * does not index — a PNG in an app folder). Invoking it opens [photos], so every
 * caller that took a `() -> Unit` keeps working; [ImageActions] and the empty
 * frame offer [files] as the folder icon ([FilesButton]).
 *
 * ⚠⚠ [photos] on a phone WITHOUT Android's photo picker (no Google services on
 * Android ≤ 12 — Chinese phones) opens the phone's own GALLERY app, which shows
 * every album; androidx's own fallback there is the file browser, where a Xiaomi
 * user could not find their albums (report, 2026-10-08).
 */
internal class ImagePick(val photos: () -> Unit, val files: () -> Unit) : () -> Unit {
    override fun invoke() = photos()
}

/**
 ⭐ The system picker, as a plain `() -> Unit` anything can call.
 *
 * ⚠⚠ Hoisted out of [ImagePicker] because the FULLSCREEN viewer needs the same
 * launcher, and an activity-result launcher may not be registered inside an `if`
 * -- it is registered and torn down as the condition flips, which is precisely
 * when the result arrives: the picker runs while this activity is stopped.
 */
@Composable
internal fun rememberImagePick(
    /**
     * ⭐ GitHub #107: several pictures at once, from the photo picker and Files. Null keeps the one-picture pickers.
     * ⚠ The phone's own Gallery fallback still hands back one. ⚠ First, so a trailing lambda stays [onPicked].
     */
    onPickedMany: ((List<String>) -> Unit)? = null,
    onPicked: (String) -> Unit,
): ImagePick {
    val ctx = LocalContext.current
    // ⚠ Read through `rememberUpdatedState`: the launcher outlives the
    // composition that made it, so a captured callback would write the chosen
    // photo into a node the user has since navigated away from.
    val current = rememberUpdatedState(onPicked)
    val currentMany = rememberUpdatedState(onPickedMany)
    fun persist(uri: android.net.Uri) {
        try {
            ctx.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (e: SecurityException) {
            // ⚠ Not fatal: the URI still works for this session. Losing the
            // persist is a tomorrow problem, and refusing the pick outright
            // would be a today one.
        }
    }
    val onResult: (android.net.Uri?) -> Unit = { uri ->
        if (uri != null) {
            persist(uri)
            current.value(uri.toString())
        }
    }
    val onResults: (List<android.net.Uri>) -> Unit = { uris ->
        uris.forEach { persist(it) }
        val many = currentMany.value
        when {
            uris.isEmpty() -> Unit
            many != null && uris.size > 1 -> many(uris.map { it.toString() })
            else -> current.value(uris.first().toString())
        }
    }
    // ⚠ All registered unconditionally, for the reason in the note above.
    val media = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), onResult)
    val docs = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), onResult)
    val mediaMany = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK), onResults)
    val docsMany = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), onResults)
    val many = onPickedMany != null
    // ⭐ The phone's own Gallery app (`ACTION_PICK`) — [ImagePick]'s note.
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        onResult(r.data?.data)
    }
    val openGallery: () -> Unit = {
        try {
            gallery.launch(
                Intent(Intent.ACTION_PICK, android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
                    .setType("image/*"),
            )
        } catch (e: android.content.ActivityNotFoundException) {
            docs.launch(arrayOf("image/*"))
        }
    }
    // ⚠⚠ Asked BEFORE the Gallery opens, and the Gallery opens whatever the answer:
    // its URI cannot be persisted (`takePersistableUriPermission` throws), so only
    // "Photos and videos" keeps a flow's picture readable after a restart. A
    // denied permission answers at once with no dialog, so this never nags.
    val askPhotos = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { openGallery() }
    return remember(media, docs, gallery, askPhotos, mediaMany, docsMany, many) {
        ImagePick(
            photos = {
                if (many && ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(ctx)) {
                    mediaMany.launch(
                        androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                } else if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(ctx)) {
                    media.launch(
                        androidx.activity.result.PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly,
                        ),
                    )
                } else {
                    val perm = if (android.os.Build.VERSION.SDK_INT >= 33) {
                        android.Manifest.permission.READ_MEDIA_IMAGES
                    } else {
                        android.Manifest.permission.READ_EXTERNAL_STORAGE
                    }
                    if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, perm) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) openGallery() else askPhotos.launch(perm)
                }
            },
            files = { if (many) docsMany.launch(arrayOf("image/*")) else docs.launch(arrayOf("image/*")) },
        )
    }
}

/** ⭐ The most pictures one pick takes (GitHub #107): a picture and its references with room to spare. */
private const val MAX_PICK = 8

/**
 * ⭐ The Video node's picker: Choose a video (the system picker on videos) and Files, then the
 * clip's first and last frames ([VideoEnds]) and ✕ to clear it. Its first frame shows on the node once it has run, like any clip.
 */
@Composable
private fun VideoPicker(current: String, onPicked: (String) -> Unit, onClear: () -> Unit) {
    val pick = rememberVideoPick(onPicked)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.abrah.nightmare.ui.StudioOutlinedButton(onClick = pick.photos) { Text(stringResource(R.string.video_in_choose)) }
            FilesButton(pick.files)
        }
        // ⭐ Under the buttons: the clip's first and last frames, not its file name (the user's
        // call, 2026-10-16), with ✕ to clear it.
        if (current.isBlank()) {
            Text(stringResource(R.string.video_in_none), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Row(verticalAlignment = Alignment.Top) {
                VideoEnds(current, Modifier.weight(1f))
                IconButton(onClick = onClear, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.video_in_clear))
                }
            }
        }
    }
}

/**
 * ⭐ [rememberImagePick] for a VIDEO: the system picker on videos, or the document picker, the grant
 * persisted for the same reason (a saved flow names the URI). ⚠ Registered unconditionally, as there.
 */
@Composable
internal fun rememberVideoPick(onPicked: (String) -> Unit): ImagePick {
    val ctx = LocalContext.current
    val current = rememberUpdatedState(onPicked)
    val onResult: (android.net.Uri?) -> Unit = { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: SecurityException) {
                // ⚠ Not fatal: the URI works for this session ([rememberImagePick]'s note).
            }
            current.value(uri.toString())
        }
    }
    val media = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), onResult)
    val docs = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), onResult)
    return remember(media, docs) {
        ImagePick(
            photos = {
                if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(ctx)) {
                    media.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                } else {
                    docs.launch(arrayOf("video/*"))
                }
            },
            files = { docs.launch(arrayOf("video/*")) },
        )
    }
}

/**
 * ⭐⭐ **A picked photo's name**, for the one line under the swap and bin.
 *
 * ⚠ `DISPLAY_NAME` from the provider, which is what the gallery calls the
 * file. ⚠⚠ Falling back to the last path segment rather than to the whole
 * URI: a provider that answers nothing still leaves something a person can read,
 * and the URI is the string this function exists to keep off the screen.
 *
 * ⚠ `remember`ed on the URI — it is a `ContentResolver` query, and the sheet
 * recomposes on every keystroke in a prompt two nodes away.
 */
@Composable
private fun displayNameOf(uri: String): String {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    // ⚠⚠ Off the main thread: a provider query is IPC to another process, and
    // it ran in the frame that opens the node (2026-09-24). The URI's last
    // segment shows until the name lands.
    return rememberOffMain(uri, "display name") {
        if (uri.isBlank()) return@rememberOffMain uri
        val parsed = runCatching { android.net.Uri.parse(uri) }.getOrNull()
            ?: return@rememberOffMain uri
        val fromProvider = runCatching {
            ctx.contentResolver.query(
                parsed,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null, null, null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        fromProvider?.takeIf { it.isNotBlank() }
            ?: parsed.lastPathSegment?.takeIf { it.isNotBlank() }
            ?: uri
    } ?: runCatching { android.net.Uri.parse(uri).lastPathSegment }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri
}

/**
 * ⚠ How tall the empty frame is — the slot the picture will occupy, so the two
 * states of this node are the same size. See [pictureCap].
 */
@Composable
private fun ImagePicker(
    current: String,
    onPicked: (String) -> Unit,
    onClear: () -> Unit,
    emptyHeight: androidx.compose.ui.unit.Dp = 140.dp,
    /** ⭐ "Blank page", the frame's right half; null draws the old single + frame. */
    onBlank: (() -> Unit)? = null,
    /** ⭐ The Draw tile beside the picker's ([ImageActions] tiles); null draws none. */
    onDraw: (() -> Unit)? = null,
    /** ⭐ Several pictures picked at once (GitHub #107); null takes one. */
    onPickedMany: ((List<String>) -> Unit)? = null,
) {
    val pick = rememberImagePick(onPickedMany = onPickedMany, onPicked = onPicked)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // ⭐⭐ A WORD while there is no picture, ICONS once there is one, and the
        // asymmetry is deliberate. An empty node has nothing on it to explain
        // itself, so the one control it carries says what it does; a node with a
        // photo already explains itself, and a full-width "choose another" then
        // spends the sheet's widest row restating it. Asked for from the phone.
        if (current.isBlank()) {
            // ⭐⭐⭐ **A framed + where the picture will go**, not a button
            // saying so — the user's call, 2026-09-22: *"i dont want a Choose an
            // image btn on it, center a big plus btn with a frame like a gallery
            // picker"*.
            //
            // ⚠ It occupies the slot the picture will occupy, so the empty node
            // reads as a place for one rather than as a node with a control on
            // it. ⚠⚠ The dashes are drawn, not an image: a dashed border is a
            // stroke with a `PathEffect`, and `Modifier.border` cannot dash.
            val outline = MaterialTheme.colorScheme.outlineVariant
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(emptyHeight)
                    .clip(RoundedCornerShape(12.dp))
                    .then(if (onBlank == null) Modifier.clickable(onClick = pick) else Modifier)
                    .drawBehind {
                        drawRoundRect(
                            color = outline,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 2.dp.toPx(),
                                pathEffect = androidx.compose.ui.graphics.PathEffect
                                    .dashPathEffect(floatArrayOf(12f, 10f)),
                            ),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()),
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (onBlank == null) Icon(
                    Icons.Filled.Add,
                    contentDescription = stringResource(R.string.inspector_cd_choose_image),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(44.dp),
                ) else Row(Modifier.fillMaxSize()) {
                    // ⭐⭐ The user's mock (2026-10-23): the left half is the PHOTOS picker over the FILES picker, each
                    // with its own Add, a dashed line between them; the right half a blank page. No Files button under
                    // the frame any more. ⚠ Each part is its own target, the button and the area around it alike.
                    val divider = MaterialTheme.colorScheme.outlineVariant
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        PickerHalf(
                            painterResource(R.drawable.ic_gallery), R.string.pick_photos_title, R.string.pick_photos_sub,
                            pick.photos, Modifier.weight(1f), add = true,
                        )
                        Box(
                            Modifier.fillMaxWidth().height(2.dp).padding(horizontal = 2.dp).drawBehind {
                                drawLine(
                                    divider, androidx.compose.ui.geometry.Offset(0f, size.height / 2),
                                    androidx.compose.ui.geometry.Offset(size.width, size.height / 2),
                                    strokeWidth = 2.dp.toPx(),
                                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(12f, 10f)),
                                )
                            },
                        )
                        PickerHalf(
                            androidx.compose.ui.graphics.vector.rememberVectorPainter(com.abrah.nightmare.ui.FolderIcon),
                            R.string.pick_files_title, R.string.pick_files_sub, pick.files, Modifier.weight(1f), add = true,
                        )
                    }
                    Box(
                        Modifier.fillMaxHeight().width(2.dp).padding(vertical = 2.dp).drawBehind {
                            drawLine(
                                divider, androidx.compose.ui.geometry.Offset(size.width / 2, 0f),
                                androidx.compose.ui.geometry.Offset(size.width / 2, size.height),
                                strokeWidth = 2.dp.toPx(),
                                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(12f, 10f)),
                            )
                        },
                    )
                    PickerHalf(
                        androidx.compose.ui.graphics.vector.rememberVectorPainter(Icons.Filled.Edit),
                        R.string.draw_blank, R.string.draw_blank_sub, onBlank, Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
            // ⚠ The FILES picker is in the frame (above); a lone Add frame (no Blank page) still offers it under.
            if (onBlank == null) FilesButton(pick.files)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ImageActions(
                    onPick = pick,
                    onClear = onClear,
                    onDraw = onDraw,
                    tiles = true,
                )
                // ⭐⭐⭐ **The FILE's name, not the URI.** The user's call,
                // 2026-09-22: *"show the correct image name not the content://
                // bullshit"*.
                //
                // ⚠⚠ `content://media/picker/0/com.android.providers.../media/
                // 1000000034` is not a name of anything — it is the handle the
                // picker returned, it means nothing to the person who chose the
                // photo, and it is the widest string on the sheet.
                // [displayNameOf] asks the provider for `DISPLAY_NAME` and falls
                // back to the last path segment, so a provider that answers
                // nothing still gets something shorter than this.
                Text(
                    displayNameOf(current),
                    style = NoteTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
    }

}

/**
 * ⭐ Swap flow's list: the flows this model runs, the open one marked. ⚠ Rows like the Use dialog's
 * ([com.abrah.nightmare.ui.ModelsScreen]), so the two lists of flows read as one thing.
 */
@Composable
private fun SwapFlowDialog(
    flows: List<com.abrah.nightmare.canvas.SwapFlow>,
    onPick: (com.abrah.nightmare.canvas.Recipe) -> Unit,
    onDismiss: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.swap_flow)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.swap_flow_note), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                for (f in flows) {
                    val r = f.recipe
                    Surface(
                        onClick = { if (!f.current) onPick(r) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (f.current) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Text(
                                (r.labelRes?.let { stringResource(it) } ?: r.label) +
                                    if (f.current) "  ·  " + stringResource(R.string.swap_flow_current) else "",
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                r.aboutRes?.let { stringResource(it) } ?: r.about,
                                style = NoteTextStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { StudioButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** ⭐ One part of the empty picture frame: an icon, a title, a line under it, and with [add] an Add button. */
@Composable
private fun PickerHalf(
    icon: androidx.compose.ui.graphics.painter.Painter,
    @androidx.annotation.StringRes title: Int,
    @androidx.annotation.StringRes sub: Int,
    onClick: () -> Unit,
    modifier: Modifier,
    add: Boolean = false,
) {
    Column(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(36.dp))
        Spacer(Modifier.height(6.dp))
        Text(stringResource(title), style = MaterialTheme.typography.titleSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(
            stringResource(sub), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        if (add) {
            Spacer(Modifier.height(8.dp))
            StudioButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.pick_add))
            }
        }
    }
}

/**
 * Pick a different picture, or forget this one.
 *
 * ⭐ Shared with the fullscreen viewer, which is the other place a person is
 * looking straight at the photo and wants to swap or drop it -- and having it in
 * one composable is what keeps the two from drifting into different gestures for
 * the same two jobs.
 */
@Composable
internal fun ImageActions(
    onPick: () -> Unit,
    onClear: () -> Unit,
    tint: Color? = null,
    /** ⭐ The Draw tile, shown with [tiles]. */
    onDraw: (() -> Unit)? = null,
    /**
     * ⭐ The Image node's row as square tiles (the user's mock, 2026-10-23): Photos (filled), Files, Draw, Delete (red),
     * then the name. ⚠ The fullscreen viewer keeps the plain icons over its picture.
     */
    tiles: Boolean = false,
) {
    if (tiles) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionTile(painterResource(R.drawable.ic_gallery), stringResource(R.string.inspector_cd_choose_different), filled = true, onClick = onPick)
            (onPick as? ImagePick)?.let {
                ActionTile(androidx.compose.ui.graphics.vector.rememberVectorPainter(com.abrah.nightmare.ui.FolderIcon), stringResource(R.string.pick_files), onClick = it.files)
            }
            onDraw?.let {
                ActionTile(androidx.compose.ui.graphics.vector.rememberVectorPainter(Icons.Filled.Edit), stringResource(R.string.draw_on_picture), onClick = it)
            }
            ActionTile(
                androidx.compose.ui.graphics.vector.rememberVectorPainter(Icons.Filled.Delete), stringResource(R.string.inspector_cd_remove_picture),
                danger = true, onClick = onClear,
            )
        }
        return
    }
    IconButton(onClick = onPick) {
        Icon(
            painterResource(R.drawable.ic_gallery),
            contentDescription = stringResource(R.string.inspector_cd_choose_different),
            tint = tint ?: MaterialTheme.colorScheme.primary,
        )
    }
    // ⭐ The document picker, for a picture the photo picker does not show: the folder ICON the tile row draws, not
    // the word (the user's call, 2026-10-23: the viewer's row is icons).
    (onPick as? ImagePick)?.let {
        IconButton(onClick = it.files) {
            Icon(
                com.abrah.nightmare.ui.FolderIcon,
                contentDescription = stringResource(R.string.pick_files),
                tint = tint ?: MaterialTheme.colorScheme.primary,
            )
        }
    }
    // ⚠ Removes the PICTURE, not the node. Both are destructive and they sit two
    // rows apart in this sheet, which is why this one carries a label saying so
    // rather than being a second bare bin.
    IconButton(onClick = onClear) {
        Icon(
            Icons.Filled.Delete,
            contentDescription = stringResource(R.string.inspector_cd_remove_picture),
            tint = tint ?: MaterialTheme.colorScheme.error,
        )
    }
}

/** ⭐ One square tile of [ImageActions]' row: 48dp, the control corner, outlined; [filled] violet, [danger] a red glyph. */
@Composable
private fun ActionTile(
    painter: androidx.compose.ui.graphics.painter.Painter,
    description: String,
    filled: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    androidx.compose.material3.Surface(
        onClick = onClick,
        shape = RoundedCornerShape(com.abrah.nightmare.ui.Radius.control),
        color = if (filled) MaterialTheme.colorScheme.primary else Color.Transparent,
        border = if (filled) null else BorderStroke(1.dp, MaterialTheme.studio.controlBorder),
        modifier = Modifier.size(48.dp).semantics { this.contentDescription = description },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter, contentDescription = null,
                tint = when {
                    filled -> MaterialTheme.colorScheme.onPrimary
                    danger -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/**
 * ⭐⭐ "A file" — the document picker, as the FOLDER ICON tile the Image node's row draws ([ActionTile]), never the
 * word (the user, 2026-10-23: "i still see Files across the app"). ONE function for every place that offers it: the
 * empty Image frame, the Video picker and the LoRA picker. The word stays as the content description.
 */
@Composable
internal fun FilesButton(onClick: () -> Unit) {
    ActionTile(
        androidx.compose.ui.graphics.vector.rememberVectorPainter(com.abrah.nightmare.ui.FolderIcon),
        stringResource(R.string.pick_files),
        onClick = onClick,
    )
}

/**
 * ⭐⭐ **The picture's SIZE, in a container of its own.**
 *
 * Asked for 2026-09-22: *"in fullscreen views show output dimension as well
 * before the seed and its copy btn, separate containers for both."*
 *
 * ⚠ Its own pill rather than a field inside [SeedRow]: they are facts about
 * different things — the size is what came out, the seed is what would make it
 * again — and the seed's container exists to bind the number to its own two
 * buttons (see that function's note). Putting a third, unrelated value inside it
 * would undo exactly that.
 * ⚠ `512x512`, the app's spelling everywhere (`docs/UI.md` §8.11).
 */
@Composable
internal fun SizePill(width: Int, height: Int, tint: Color? = null) {
    // ⭐ [com.abrah.nightmare.ui.MetaPill] — the same height, typeface and corners as the seed beside it.
    // A [tint] means it sits over a picture (the fullscreen viewers).
    com.abrah.nightmare.ui.MetaPill(onPicture = tint != null) {
        Text("${width}x$height", style = com.abrah.nightmare.ui.metaValueStyle(), modifier = Modifier.padding(end = 8.dp))
    }
}

/**
 * `seed 1234567` and a copy button.
 *
 * ⚠ The clipboard write is the whole point, and there is no confirmation of our
 * own: Android 13+ shows one already, and a second toast on top of the system's
 * reads as the app not knowing what just happened.
 */
@Composable
internal fun SeedRow(
    /** ⚠ Null = "rolls a new one each Run" — the row still shows, saying so. */
    seed: String?,
    tint: Color? = null,
    /** ⭐ Whether the seed is pinned — draws the padlock closed. */
    locked: Boolean = false,
    /**
     * ⭐ Flip the lock ([toggleSeedLock]). Null draws no padlock at all (a
     * kept result has no sampler to pin to).
     */
    onToggleLock: (() -> Unit)? = null,
    /**
     * ⭐⭐ Compact — the number and its copy button, no container, no caption.
     *
     * ⚠ For a row that is already crowded: the Results card carries five
     * controls beside this, and the full pill pushed the primary button off the
     * edge. ⚠ The caption is dropped rather than the copy button, because the
     * button is the reason the seed is on screen at all.
     */
    compact: Boolean = false,
) {
    val clipboard = LocalClipboardManager.current
    val muted = if (tint != null) tint.copy(alpha = 0.7f) else MaterialTheme.colorScheme.onSurfaceVariant
    val iconTint = if (tint != null) tint else MaterialTheme.studio.accentText
    val parts: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        if (!compact) Text(stringResource(R.string.inspector_seed_label), style = MaterialTheme.typography.labelLarge, color = muted)
        Text(
            seed ?: stringResource(R.string.inspector_seed_random_short),
            style = com.abrah.nightmare.ui.metaValueStyle(),
            color = if (tint != null) tint else MaterialTheme.colorScheme.onSurface,
        )
        // ⚠ 36dp targets with 18dp glyphs — inside a 36dp pill a 48dp IconButton made the
        // pill taller than the size pill beside it.
        seed?.let { value ->
            IconButton(onClick = { clipboard.setText(AnnotatedString(value)) }, modifier = Modifier.size(36.dp)) {
                Icon(
                    painterResource(R.drawable.ic_copy),
                    contentDescription = stringResource(R.string.inspector_cd_copy_seed),
                    tint = iconTint, modifier = Modifier.size(18.dp),
                )
            }
        }
        onToggleLock?.let {
            IconButton(onClick = it, modifier = Modifier.size(36.dp)) {
                Icon(
                    if (locked) Icons.Filled.Lock else com.abrah.nightmare.ui.LockOpenIcon,
                    contentDescription = stringResource(
                        if (locked) R.string.inspector_cd_release_seed else R.string.inspector_cd_keep_seed,
                    ),
                    tint = iconTint, modifier = Modifier.size(18.dp),
                )
            }
        }
    }
    if (compact) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp), content = parts)
    } else {
        com.abrah.nightmare.ui.MetaPill(onPicture = tint != null, content = parts)
    }
}

/**
 * ⚠⚠ The brush, as DreamUI defines it — `../LocalDream/dreamui`'s
 * `GenerateViewModel.brushRadiusFrac` and `GenerateScreen`'s `MaskParam.BRUSH`
 * range. Kept as named constants so the next person can see they were COPIED
 * rather than chosen, and so a drift between the two apps is a diff rather than
 * an argument.
 */
internal const val BRUSH_DEFAULT = 0.08f
internal const val BRUSH_MIN = 0.02f
internal const val BRUSH_MAX = 0.25f

/**
 * ⭐ A field's label, with the token count beside it when the field is prose —
 * `local-dream`'s `PromptCountLabel`, `Prompt 23/77`.
 *
 * ⚠⚠ ONE function for both text-field branches above (the focused one and the
 * plain one): a label added to one rendering branch and not the other is the
 * bug `docs/UI.md` §7.4 records three times.
 */
@Composable
private fun ProseLabel(name: String, why: String?, count: com.abrah.nightmare.PromptTokens.Count?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (why != null) stringResource(R.string.knob_locked, name.localizedKnobLabel())
            else name.localizedKnobLabel()
        )
        if (count != null) {
            Text(
                "  ${count.label}",
                color = if (count.over) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
        }
    }
}

/**
 * ⭐⭐ A bool knob: a checkbox, its label, and the hint under it. ⚠ THE one
 * drawing of it — the knob list and the crop tab's Enable auto crop both call
 * this, so the two cannot drift apart (`CLAUDE.md`, "call the existing
 * function"). ⚠ Not error red for a hint: a locked knob is information, not a
 * failure (`docs/UI.md` §8.5).
 */
@Composable
internal fun BoolKnobRow(
    label: String,
    hint: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    // ⭐ Violet Studio (2026-10-08): every bool is the shared switch row, label left, Switch right.
    com.abrah.nightmare.ui.SwitchRow(label, hint, checked, onChange, enabled = enabled)
}

/**
 * ⭐⭐ A picture in a FRAME — 12dp corners and a 1dp soft outline, drawn round
 * the picture's own shape rather than round a letterboxed box, so the outline
 * hugs the pixels. The user's call, 2026-09-23 ("frames for all images in image
 * and output nodes"). ⚠ The ONE drawing of it: every framed picture calls this.
 *
 * @param box the space the picture may take — a fixed height for a before/after
 *   pair, a cap for a lone picture. The picture is centred in it.
 */
@Composable
internal fun FramedPicture(
    bitmap: androidx.compose.ui.graphics.ImageBitmap,
    contentDescription: String,
    box: Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val aspect = bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
    Box(box.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                // ⚠ Height first: a tall picture fills the box's height and a
                // wide one falls back to the width — either way the frame is
                // the picture's size, not the box's.
                .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                .clip(shape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .clickable(onClick = onClick),
        )
    }
}

/**
 * ⚠ Where [rememberOffMain] does its work: a background thread — except under
 * Robolectric, where it runs inline. Compose's test idling cannot see a
 * background thread, so a golden would capture a tile before its picture
 * landed (seen 2026-09-24: an empty Mask tile in every inpaint golden).
 */
internal val pictureDispatcher: kotlinx.coroutines.CoroutineDispatcher =
    if (android.os.Build.FINGERPRINT == "robolectric") kotlinx.coroutines.Dispatchers.Unconfined
    else kotlinx.coroutines.Dispatchers.Default

/**
 * ⭐⭐⭐ **Picture work OFF the main thread**, for a composable — the inspector's
 * tiles and the mask window's layers. [compute] runs on a background thread
 * whenever a key changes; until it lands, the PREVIOUS result is kept (so a
 * stroke does not blink the picture out), and a new [owner] — another node —
 * starts from nothing, so no node ever shows another's picture.
 *
 * ⚠⚠ **One run at a time per tile, the latest keys only** (a tester's log,
 * 2026-10-13: dragging a depth ControlNet's crop ran EIGHT depth estimates at
 * once, 5–15 s each, and starved every other tile — "framed" went 11 ms → 8 s).
 * Cancelling a [compute] does not stop it: it is plain blocking code. So a run
 * waits for the tile's previous one ([offMainLocks]), a waiting run is dropped
 * when the keys move again, and a recompute waits [OFF_MAIN_SETTLE_MS] first,
 * so a drag computes when it pauses, not at every pixel.
 * ⚠ **Reopening costs nothing** where [keep] is set (the hint and thumbnail
 * tiles): the last results are kept by owner, label and keys ([offMainCache]),
 * so opening a node whose inputs did not change shows its hint at once instead
 * of estimating depth again. ⚠ A picture key is held by IDENTITY HASH, never by
 * reference, so the cache cannot pin a 4096 px photo after its node is gone.
 *
 * ⚠ Timed to `NmPerf` ([com.abrah.nightmare.Perf.TAG]), so a
 * lag report is read off the phone.
 */
@Composable
internal fun <T : Any> rememberOffMain(
    owner: Any?,
    label: String,
    vararg keys: Any?,
    keep: Boolean = false,
    settleMs: Long = OFF_MAIN_SETTLE_MS,
    /** ⭐ Wait [settleMs] before the FIRST compute too (a picture just added; the crop is next). */
    settleFirst: Boolean = false,
    /**
     * ⭐ Stops a [compute] made stale mid-run, given the thread it runs on. Set, the compute is
     * awaited cancellably, so new keys stop the old run instead of queueing behind it.
     */
    onCancel: ((Thread) -> Unit)? = null,
    compute: () -> T?,
): T? {
    val caching = keep && pictureDispatcher !== kotlinx.coroutines.Dispatchers.Unconfined
    val cacheKey = if (caching) listOf(owner, label) + keys.map(::offMainKey) else null
    val held = remember(owner) {
        @Suppress("UNCHECKED_CAST")
        mutableStateOf(cacheKey?.let { k -> synchronized(offMainCache) { offMainCache[k] } } as T?)
    }
    LaunchedEffect(owner, *keys) {
        cacheKey?.let { k -> synchronized(offMainCache) { offMainCache[k] } }?.let {
            @Suppress("UNCHECKED_CAST")
            held.value = it as T
            return@LaunchedEffect
        }
        if ((held.value != null || settleFirst) && pictureDispatcher !== kotlinx.coroutines.Dispatchers.Unconfined) {
            kotlinx.coroutines.delay(settleMs)
        }
        val lock = synchronized(offMainLocks) {
            offMainLocks.getOrPut(owner to label) { kotlinx.coroutines.sync.Mutex() }
        }
        lock.withLock {
            val t0 = System.nanoTime()
            val v = if (onCancel != null && pictureDispatcher !== kotlinx.coroutines.Dispatchers.Unconfined) {
                var worker: Thread? = null
                val job = kotlinx.coroutines.CoroutineScope(pictureDispatcher).async {
                    worker = Thread.currentThread()
                    runCatching(compute).getOrNull()
                }
                try {
                    job.await()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    worker?.let(onCancel)
                    throw e
                }
            } else kotlinx.coroutines.withContext(pictureDispatcher) {
                runCatching(compute).getOrNull()
            }
            android.util.Log.i(
                com.abrah.nightmare.Perf.TAG,
                "$label: ${(System.nanoTime() - t0) / 1_000_000} ms (off main)",
            )
            if (v != null && cacheKey != null) synchronized(offMainCache) { offMainCache[cacheKey] = v }
            held.value = v
        }
    }
    return held.value
}

/** A cache key part: pictures by identity hash and size, everything else as it is. */
private fun offMainKey(k: Any?): Any? = when (k) {
    is ImageBitmap -> Triple(System.identityHashCode(k), k.width, k.height)
    is android.graphics.Bitmap -> Triple(System.identityHashCode(k), k.width, k.height)
    else -> k
}

/** ⚠ How long a tile's keys must stay still before it recomputes ([rememberOffMain]). */
private const val OFF_MAIN_SETTLE_MS = 150L

/** ⚠ One lock per owner + label: a tile's runs queue rather than pile up. */
private val offMainLocks = HashMap<Pair<Any?, String>, kotlinx.coroutines.sync.Mutex>()

/** ⚠ The last results across opens, by owner + label + keys. Small: thumbnails, not photos. */
private val offMainCache = object : LinkedHashMap<List<Any?>, Any>(32, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<Any?>, Any>?) = size > 24
}
@Composable
private fun Widget.localizedHint(): String? =
    hintRes?.let { stringResource(it, *hintArgs.toTypedArray()) } ?: hint

@Composable
private fun String.localizedKnobLabel(): String = knobLabel(LocalContext.current)

@Composable
private fun String.localizedKnobWord(): String = knobWord(LocalContext.current)

/**
 * ⭐ Where the inspector's pages live: the pull-down sheet over the graph, or — [inline] set —
 * the Nodes view's page, on a Surface (content colour) that keeps clear of the keyboard.
 */
@Composable
private fun InspectorFrame(
    inline: Modifier?,
    onDismiss: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    if (inline == null) {
        com.abrah.nightmare.ui.PullDownSheet(onDismiss = onDismiss, content = content)
    } else {
        // ⭐ On its own card ([com.abrah.nightmare.ui.PanelCard]); the pages pad by PANEL_PAD.
        com.abrah.nightmare.ui.PanelCard(inline.padding(horizontal = com.abrah.nightmare.ui.SCREEN_GUTTER)) {
            Column(Modifier.fillMaxSize().padding(top = 8.dp), content = content) // ⚠ the keyboard: `belowChrome`
        }
    }
}

/** ⭐ The Image node an inpaint node's Draw tab paints on: its id, picture and drawing layer. */
internal data class DrawSource(val nodeId: String, val uri: String, val drawing: String)

/**
 * ⭐⭐ An inpaint node's **Draw** tab (the user's call, 2026-10-23: the mask and the drawing in one window). It
 * paints the Image node feeding it, through that node's own [DrawControls], so the doodle reaches the render the
 * one way it already does (`LoadImageNode.withDrawing`); painted inside the mask, the repaint follows its colours
 * and shapes (A1111's inpaint sketch).
 */
@Composable
private fun drawTile(src: DrawSource, onSave: (String, android.graphics.Bitmap?) -> Unit): EditorTile {
    val context = LocalContext.current
    // ⚠ Off the main thread, at thumbnail size, as every tile is.
    val thumb by androidx.compose.runtime.produceState<ImageBitmap?>(null, src.uri, src.drawing) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val bytes = if (src.uri.startsWith("content://")) {
                    context.contentResolver.openInputStream(android.net.Uri.parse(src.uri))?.use { it.readBytes() }
                } else java.io.File(src.uri).readBytes()
                bytes?.let { com.abrah.nightmare.ImageStore().decode(it, 768) }
                    ?.let { com.abrah.nightmare.LoadImageNode.withDrawing(it, src.drawing) }?.asImageBitmap()
            }.getOrNull()
        }
    }
    // ⭐⭐ The tab IS the draw window, as the Mask tab is the mask editor (the user, 2026-10-23): no thumbnail and
    // Draw button opening a second sheet. ⚠ Keyed on the picture so a new one reloads it.
    return EditorTile(stringResource(R.string.draw_title), thumb, panel = {
        androidx.compose.runtime.key(src.uri) {
            DrawPanel(src.uri, src.drawing, { onSave(src.nodeId, it) }, note = stringResource(R.string.draw_note_inpaint), scroll = false)
        }
    })
}

/**
 * ⭐⭐ Draw on the image node's picture (`DrawWindow.kt`): **Draw** with a picture, **Blank page**
 * without one (a white page, then the window), and **Clear drawing** once there is one.
 */
@Composable
private fun DrawControls(
    nodeId: String,
    uri: String,
    drawing: String,
    onSaveDrawing: (android.graphics.Bitmap?) -> Unit,
    /** ⭐ Blank page was tapped in the empty frame ([ImagePicker]); open the sheet once it lands. */
    afterBlank: Boolean,
    onBlankHandled: () -> Unit,
    /** ⭐ Bumped by a Draw tile elsewhere ([ImageActions]) to open the sheet. */
    openRequest: Int = 0,
    /** ⚠ False when the Draw tile lives in the picture's row: only the sheet is drawn here. */
    buttons: Boolean = true,
) {
    var open by remember(nodeId) { mutableStateOf(false) }
    LaunchedEffect(uri, afterBlank) { if (afterBlank && uri.isNotBlank()) { onBlankHandled(); open = true } }
    LaunchedEffect(openRequest) { if (openRequest > 0 && uri.isNotBlank()) open = true }
    if (uri.isBlank() && drawing.isBlank()) return
    if (buttons) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (uri.isNotBlank()) {
            com.abrah.nightmare.ui.LabeledAction(Icons.Filled.Edit, stringResource(R.string.draw_on_picture), { open = true })
        }
        if (drawing.isNotBlank()) {
            com.abrah.nightmare.ui.LabeledAction(Icons.Filled.Delete, stringResource(R.string.draw_clear_drawing), { onSaveDrawing(null) })
        }
    }
    if (open) com.abrah.nightmare.ui.PullDownSheet(onDismiss = { open = false }) {
        DrawPanel(uri, drawing, onSaveDrawing, title = stringResource(R.string.draw_title), note = stringResource(R.string.draw_note))
    }
}

/**
 * ⭐⭐ The draw window with the picture and the layer so far decoded off the main thread: the image node's sheet and
 * the inpaint window's Draw TAB, which draws it in place (the user, 2026-10-23: no button opening a second sheet).
 * ⚠⚠ Loaded ONCE per picture: the window autosaves, each save is a new `drawing` path, and a load keyed on it
 * reopened the window mid-drawing (strokes, undo and zoom gone). It reads the drawing current at opening.
 */
@Composable
private fun DrawPanel(
    uri: String,
    drawing: String,
    onSave: (android.graphics.Bitmap?) -> Unit,
    title: String? = null,
    note: String? = null,
    /** ⚠⚠ False inside the inpaint window, whose page already scrolls: a scroll inside it crashed on Draw. */
    scroll: Boolean = true,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val drawingAtOpen = remember(uri) { drawing }
    // ⚠ A decode that FAILS must end the spinner too: it used to stay null, and the sheet spun for ever.
    var unreadable by remember(uri) { mutableStateOf(false) }
    val loaded by androidx.compose.runtime.produceState<Pair<ImageBitmap, android.graphics.Bitmap?>?>(null, uri) {
        val drawing = drawingAtOpen
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val bytes = if (uri.startsWith("content://")) {
                    context.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use { it.readBytes() }
                } else java.io.File(uri).readBytes()
                val photo = bytes?.let { com.abrah.nightmare.ImageStore().decode(it, DrawLayer.MAX_EDGE) }
                val layer = drawing.takeIf { it.isNotBlank() }?.let { android.graphics.BitmapFactory.decodeFile(it) }
                photo?.let { it.asImageBitmap() to layer }
            }.getOrNull()
        }
        unreadable = value == null
    }
    val l = loaded
    if (l == null) {
        Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
            if (unreadable) Text(stringResource(R.string.objects_this_unreadable), color = MaterialTheme.colorScheme.error)
            else androidx.compose.material3.CircularProgressIndicator()
        }
    } else {
        DrawPanelBody(l.first, l.second, onSave, title, note, scroll)
    }
}

/** ⭐ [DrawPanel] once the picture is loaded: the window and its note. */
@Composable
internal fun DrawPanelBody(
    photo: ImageBitmap,
    layer: android.graphics.Bitmap?,
    onSave: (android.graphics.Bitmap?) -> Unit,
    title: String?,
    note: String?,
    scroll: Boolean,
) {
    // ⚠ Scrolls on a short phone; the canvas consumes its own drag, so drawing never scrolls.
    Column(if (scroll) Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()) else Modifier) {
        DrawWindow(photo = photo, existing = layer, onSave = onSave, title = title)
        note?.let {
            Text(it, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}

/**
 * ⭐ [com.abrah.nightmare.ModelFeatures.missing] in the phone's language — the dimmed
 * LoRA / ControlNet / IP-Adapter control's reason.
 */
@Composable
private fun missingText(spec: com.abrah.nightmare.ModelSpec?, feature: String): String? =
    com.abrah.nightmare.ModelFeatures.missing(spec, feature)?.let { (res, name) ->
        androidx.compose.ui.res.stringResource(res, name)
    }

/** ⭐ A schedule suffix's name in the phone's language ([ModelCatalog.DIT_SCHEDULES]). */
@Composable
internal fun scheduleLabel(sfx: String): String = stringResource(
    when (sfx) {
        "_karras" -> R.string.schedule_karras
        "_exponential" -> R.string.schedule_exponential
        "_sgm_uniform" -> R.string.schedule_sgm_uniform
        "_bong_tangent" -> R.string.schedule_bong_tangent
        "_simple" -> R.string.schedule_simple
        "_beta" -> R.string.schedule_beta
        "_linear_quadratic" -> R.string.schedule_linear_quadratic
        "_beta57" -> R.string.schedule_beta57
        "_radiance_shift" -> R.string.schedule_radiance_shift
        else -> R.string.schedule_normal
    },
)

/**
 * ⭐⭐ `<lora:` autocomplete (GitHub #19, the user's pick 2026-10-14: chips in the tag row): the
 * installed LoRAs matching what is typed after `<lora:`, the ones the flow's samplers already use
 * first, then the ones made for their model ([com.abrah.nightmare.PromptLoras.rank]). A tap writes
 * `<lora:name:1.0>` with `1.0` selected. ⚠ The folder is listed off the main thread, once per open tag.
 */
@Composable
internal fun LoraSuggestions(
    open: com.abrah.nightmare.PromptLoras.Open,
    hint: com.abrah.nightmare.PromptLoras.Hint?,
    onPick: (String) -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val files by androidx.compose.runtime.produceState(emptyList<Pair<String, com.abrah.nightmare.LoraLibrary.Base>>(), open.start) {
        this.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                com.abrah.nightmare.LoraLibrary.list(
                    com.abrah.nightmare.BackendProcess.lorasDir(ctx), com.abrah.nightmare.LoraLibrary.baseOverrides(ctx),
                ).map { it.name to it.base }
            }.getOrDefault(emptyList())
        }
    }
    val found = com.abrah.nightmare.PromptLoras.rank(files, open.partial, hint)
    if (found.isEmpty()) return
    // ⚠ A scrolling Row, not a LazyRow: the supporting slot asks for intrinsic height ([TagSuggestions]).
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
            .horizontalScroll(androidx.compose.foundation.rememberScrollState())
            .padding(vertical = 2.dp),
    ) {
        for (f in found) {
            androidx.compose.material3.SuggestionChip(
                onClick = { onPick(f) },
                label = { Text(f.substringBeforeLast('.'), style = MaterialTheme.typography.labelMedium, maxLines = 1) },
            )
        }
    }
}

/**
 * ⭐ Tag autocomplete under a prompt box (Local Dream's, the user's ask 2026-10-10): the
 * dictionary's matches for the word being typed, most-used first, as a scrolling row of chips —
 * a tap replaces the word ([com.abrah.nightmare.TagDictionary.complete]). Nothing is drawn when
 * it is switched off, no dictionary is installed, or nothing matches.
 * ⚠ The search runs off the main thread: 140k entries per keystroke is not a frame's work.
 */
@Composable
internal fun TagSuggestions(value: TextFieldValue, onPick: (IntRange, String) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    if (!remember { com.abrah.nightmare.TagDictionary.active(ctx) }) return
    val range = com.abrah.nightmare.TagDictionary.wordAt(value.text, value.selection.start)
    val word = range?.let { value.text.substring(it) }.orEmpty()
    val found by androidx.compose.runtime.produceState(emptyList<com.abrah.nightmare.TagDictionary.Suggestion>(), word) {
        this.value = if (word.isBlank()) emptyList() else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            com.abrah.nightmare.TagDictionary.ensureLoaded(ctx)
            com.abrah.nightmare.TagDictionary.suggest(word)
        }
    }
    if (range == null || found.isEmpty()) return
    // ⚠ A scrolling Row, NOT a LazyRow: Material3's text field asks its supporting slot for its
    // intrinsic height, which a lazy list (SubcomposeLayout) throws on — the app died on the first
    // suggestion (TagSuggestionsTest). At most [TagDictionary.suggest]'s 12 chips, so nothing to virtualise.
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
            .horizontalScroll(androidx.compose.foundation.rememberScrollState())
            .padding(vertical = 2.dp),
    ) {
        for (s in found) {
            androidx.compose.material3.SuggestionChip(
                onClick = { onPick(range, s.tag) },
                label = {
                    Text(
                        s.tag.replace('_', ' ') + (s.translation?.let { " · $it" } ?: "") +
                            (s.alias?.let { "  ← $it" } ?: ""),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                },
            )
        }
    }
}

/**
 * ⭐ The fill a node's bars RENDER with, for every view of it (the Mask tab's framed source, both editor
 * tiles). ⚠⚠ The raw `pad` param is null on a node nobody touched, which drew BLACK bars while the inpaint
 * default and the run use blur ([com.abrah.nightmare.SdSampler.padFill], defaults applied).
 */
internal fun effectivePad(node: com.abrah.nightmare.Node, type: NodeType?): String =
    com.abrah.nightmare.SdSampler.padFill(node.type, com.abrah.nightmare.applyDefaults(type?.widgets.orEmpty(), node))

/**
 * ⭐ How the inspector reads a bool param: as the run does (`equals("true", ignoreCase = true)` in `Fused.kt`).
 * ⚠ A case-sensitive `== "true"` in two places hid a "True" switch's sliders that [BoolKnobRow] drew as on.
 */
private fun isOn(v: String?): Boolean = v.equals("true", ignoreCase = true)
