package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.HintFilterChip
import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.abrah.nightmare.AddObjects
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.NoteTextStyle
import com.abrah.nightmare.MaskOp
import com.abrah.nightmare.MaskState
import com.abrah.nightmare.MaskTaps
import com.abrah.nightmare.segment.Parser
import com.abrah.nightmare.segment.Segmenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ⭐⭐ One object waiting to be placed: its record, and the pixels cut out.
 * [index] is where it sits in the node's list when it is being MOVED, null when
 * it is new.
 */
internal class Placing(val obj: AddObjects.Placed, val cut: Bitmap, val index: Int?)

/**
 * ⭐⭐⭐ **Place an object on the photo** — drag to move, pinch to resize (the
 * user's calls, 2026-09-23). The WHOLE photo, zoomed out, so where it goes is
 * judged against the whole picture rather than the crop.
 *
 * ⚠ Sized by the mask editor's own rule ([HEIGHT_SHARE], [MIN_FRAME]) so the
 * window does not jump between painting and placing.
 * ⚠ The gesture is consumed from the first event, like [MaskEditor]'s, so the
 * scrolling sheet never takes a drag meant for the object.
 */
@Composable
internal fun ObjectPlacer(
    photo: ImageBitmap,
    placing: Placing,
    onChange: (AddObjects.Placed) -> Unit,
    modifier: Modifier = Modifier,
) {
    val aspect = photo.width.toFloat() / photo.height.coerceAtLeast(1)
    // ⚠ Through rememberUpdatedState, as [current] is: the gesture below is keyed on Unit, and
    // `nextPlacing()` swaps the cut in the same composition, so a captured value resized the second object
    // with the FIRST one's shape ([MaskEditor]'s stale-capture note).
    val cutAspect by rememberUpdatedState(placing.cut.width.toFloat() / placing.cut.height.coerceAtLeast(1))
    val current by rememberUpdatedState(placing.obj)
    val change by rememberUpdatedState(onChange)
    val cutImage = remember(placing.cut) { placing.cut.asImageBitmap() }
    val cap = editorCap()
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val frameW = minOf(maxWidth, cap * aspect)
        Box(
            Modifier
                .width(frameW)
                .aspectRatio(aspect)
                .clip(RoundedCornerShape(8.dp))
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val first = awaitPointerEvent(PointerEventPass.Main)
                            if (first.changes.none { it.pressed }) continue
                            first.changes.forEach { it.consume() }
                            var startSpread = 0f
                            var startW = current.w
                            while (true) {
                                val e = awaitPointerEvent(PointerEventPass.Main)
                                val down = e.changes.filter { it.pressed }
                                if (down.isEmpty()) break
                                val o = current
                                val pan = down.fold(Offset.Zero) { acc, c -> acc + (c.position - c.previousPosition) } / down.size.toFloat()
                                var w = o.w
                                if (down.size > 1) {
                                    val c = down.fold(Offset.Zero) { acc, p -> acc + p.position } / down.size.toFloat()
                                    val spread = down.map { (it.position - c).getDistance() }.average().toFloat()
                                    if (startSpread == 0f) { startSpread = spread; startW = o.w }
                                    if (startSpread > 0f) w = (startW * spread / startSpread).coerceIn(OBJECT_MIN_W, OBJECT_MAX_W)
                                } else startSpread = 0f
                                // ⚠ Resized about its CENTRE, so a pinch does not
                                // walk the object off towards the top-left.
                                val hOld = o.w * size.width / cutAspect / size.height
                                val hNew = w * size.width / cutAspect / size.height
                                change(
                                    o.copy(
                                        x = o.x + pan.x / size.width - (w - o.w) / 2f,
                                        y = o.y + pan.y / size.height - (hNew - hOld) / 2f,
                                        w = w,
                                    )
                                )
                                e.changes.forEach { it.consume() }
                            }
                        }
                    }
                },
        ) {
            Image(photo, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Canvas(Modifier.fillMaxSize()) {
                val o = placing.obj
                val w = o.w * size.width
                val h = w / cutAspect
                val left = o.x * size.width
                val top = o.y * size.height
                drawImage(
                    cutImage,
                    dstOffset = IntOffset(left.toInt(), top.toInt()),
                    dstSize = IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)),
                )
            }
        }
    }
}

/**
 * ⭐⭐⭐ **Choose your object(s)** — the source photo, with the mask window's own
 * tools: brush, erase, undo, redo, invert, clear, and Tap / Auto mask when this node
 * has them enabled (the user's design, 2026-09-23). ⚠ The SAME [MaskEditor]
 * draws and paints; only the state is local, because nothing is stored until
 * Done.
 *
 * [onDone] gets the chosen mask as ops, in the source photo's coordinates.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun ObjectChooser(
    uri: String,
    tapEnabled: Boolean,
    pickEnabled: Boolean,
    onCancel: () -> Unit,
    onDone: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var source by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(uri) { mutableStateOf(false) }
    LaunchedEffect(uri) {
        val b = withContext(Dispatchers.IO) { AddObjects.loadOrRecord(context, uri) }
        if (b == null) failed = true else source = b
    }
    var mask by remember { mutableStateOf(MaskState()) }
    // ⭐ The mask window's own undo and redo ([EditHistory]).
    val history = rememberEditHistory(uri, mask)
    var tool by remember { mutableStateOf(MaskTool.BRUSH) }
    // ⚠ The mask window's brush ([BRUSH_DEFAULT]): 0.06 was the DreamUI drift MaskWindow already fixed.
    var radius by remember { mutableStateOf(BRUSH_DEFAULT) }
    // ⚠ Bumped when a tap or a pick lands in its model's cache, so the view
    // re-resolves (the resolve below reads the caches only).
    var warmed by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    // ⭐ Why a tap or a chip took nothing, as the Mask window says it.
    var note by remember(uri) { mutableStateOf<String?>(null) }
    // ⭐ …and why it broke, with its share.
    var broke by remember(uri) { mutableStateOf<String?>(null) }
    val canTap = tapEnabled && Segmenter.installed
    val canPick = pickEnabled && Parser.installed

    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // ⚠⚠⚠ **Cancel and Done are PINNED under the content**, which scrolls
            // above them. They were the last item in one scrolling column, and
            // with Auto mask on its chips pushed them off the bottom — where a
            // drag could not reach them, because the picture takes every drag for
            // the brush. Reported 2026-09-24.
            val sideways = com.abrah.nightmare.ui.shortWindow()
            Column(Modifier.fillMaxSize().padding(com.abrah.nightmare.ui.fullScreenDialogPadding()).padding(horizontal = 16.dp, vertical = if (sideways) 8.dp else 16.dp)) {
                SideRoom { seen -> Column(
                    Modifier.weight(1f).then(seen).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val head: @Composable () -> Unit = {
                        Text(stringResource(R.string.objects_choose), style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.objects_choose_hint),
                            style = NoteTextStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    val src = source
                    if (!sideways || src == null) head()
                    when {
                        failed -> com.abrah.nightmare.ui.ErrorNotice(stringResource(R.string.objects_this_unreadable), reportable = true)
                        src == null -> Text(stringResource(R.string.objects_opening_photo), style = NoteTextStyle)
                        // ⭐ Sideways the photo left, its tools right ([SideBySide]); [chrome]: the padding and the pinned buttons.
                        else -> SideBySide(12.dp, stacked = false, chrome = 88.dp) {
                            val image = remember(src) { src.asImageBitmap() }
                            if (sideways) head()
                            val shown = remember(mask, warmed, src) {
                                MaskTaps.resolve(mask, pick = { t -> Parser.cachedPick(src, t) }, subject = { com.abrah.nightmare.segment.SubjectMatte.cached(null, src) }) { x, y ->
                                    Segmenter.cached(src, x, y)?.candidates
                                }
                            }
                            MaskEditor(
                                source = image,
                                state = shown,
                                tool = tool,
                                brushRadiusFrac = radius,
                                onStroke = { s ->
                                    mask = mask.plus(if (tool == MaskTool.ERASE) MaskOp.Erase(s) else MaskOp.Stroke(s))
                                },
                                modifier = Modifier.sideFrame(),
                                onTap = { x, y ->
                                    if (!busy) {
                                        busy = true
                                        note = null
                                        val before = mask.ops
                                        scope.launch {
                                            val tapped = withContext(Dispatchers.Default) {
                                                runCatching { MaskTaps.tapped(before, x, y) { u, v -> Segmenter.segment(context, src, u, v) } }
                                            }
                                            tapped.onFailure { note = context.getString(R.string.mask_pick_failed, it.message ?: it.javaClass.simpleName) }
                                                .onSuccess { t -> if (t == null) note = context.getString(R.string.mask_tap_nothing) else mask = mask.copy(ops = t.on(mask.ops)) }
                                            busy = false
                                            warmed++
                                        }
                                    }
                                },
                            )
                            androidx.compose.foundation.layout.FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                HintFilterChip(tool == MaskTool.BRUSH, { tool = MaskTool.BRUSH }, hint = stringResource(R.string.cd_paint), label = {
                                    Icon(com.abrah.nightmare.ui.BrushIcon, null, Modifier.size(18.dp))
                                })
                                HintFilterChip(tool == MaskTool.ERASE, { tool = MaskTool.ERASE }, hint = stringResource(R.string.cd_erase), label = {
                                    Icon(com.abrah.nightmare.ui.EraserIcon, null, Modifier.size(18.dp))
                                })
                                if (canTap) HintFilterChip(tool == MaskTool.TAP, { tool = MaskTool.TAP }, hint = stringResource(R.string.cd_tap_object), label = {
                                    Icon(com.abrah.nightmare.ui.TapObjectIcon, null, Modifier.size(18.dp))
                                })
                                HintIconButton(onClick = { history.undo(mask) { mask = it } }, hint = stringResource(R.string.cd_undo_stroke), enabled = history.canUndo) {
                                    Icon(com.abrah.nightmare.ui.UndoIcon, null, Modifier.size(18.dp))
                                }
                                HintIconButton(onClick = { history.redo(mask) { mask = it } }, hint = stringResource(R.string.cd_redo_stroke), enabled = history.canRedo) {
                                    Icon(com.abrah.nightmare.ui.RedoIcon, null, Modifier.size(18.dp))
                                }
                                HintIconButton(onClick = { mask = mask.plus(MaskOp.Invert) }, hint = stringResource(R.string.cd_invert_mask)) {
                                    Icon(com.abrah.nightmare.ui.InvertMaskIcon, null, Modifier.size(18.dp))
                                }
                                HintIconButton(onClick = { mask = mask.cleared() }, hint = stringResource(R.string.cd_clear_mask), enabled = !mask.isEmpty) {
                                    Icon(com.abrah.nightmare.ui.ClearLayersIcon, null, Modifier.size(18.dp))
                                }
                            }
                            if (tool == MaskTool.BRUSH || tool == MaskTool.ERASE) {
                                // ⭐ The mask window's own slider, px readout and all ([MaskParamSlider]).
                                MaskParamSlider(
                                    tool = tool, brush = radius, onBrush = { radius = it },
                                    grow = 0f, growMin = 0f, growMax = 0f, onGrow = null,
                                    feather = 0f, featherMax = 0f, onFeather = null,
                                )
                            }
                            if (canPick) {
                                val picked = mask.ops.filterIsInstance<MaskOp.Pick>().map { it.target }.toSet()
                                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Parser.TARGETS.forEach { t ->
                                        com.abrah.nightmare.ui.StudioFilterChip(
                                            selected = t.id in picked,
                                            enabled = !busy,
                                            onClick = {
                                                note = null
                                                broke = null
                                                if (t.id in picked) {
                                                    mask = mask.copy(ops = mask.ops.filterNot { it is MaskOp.Pick && it.target == t.id })
                                                } else {
                                                    busy = true
                                                    scope.launch {
                                                        val found = withContext(Dispatchers.Default) {
                                                            runCatching { Parser.pick(context, src, t.id) }
                                                        }
                                                        found.onFailure {
                                                            com.abrah.nightmare.ErrorReport.record(it)
                                                            broke = context.getString(R.string.mask_pick_failed, it.message ?: it.javaClass.simpleName)
                                                        }
                                                            .onSuccess {
                                                                if (it == null) note = context.getString(R.string.mask_target_not_found, context.getString(t.labelRes))
                                                                else mask = mask.plus(MaskOp.Pick(t.id))
                                                            }
                                                        busy = false
                                                        warmed++
                                                    }
                                                }
                                            },
                                            label = { Text(stringResource(t.labelRes)) },
                                        )
                                    }
                                }
                            }
                            if (busy) Text(stringResource(R.string.objects_reading_photo), style = NoteTextStyle)
                            else broke?.let { com.abrah.nightmare.ui.ErrorNotice(it, reportable = true) }
                                ?: note?.let { Text(it, style = NoteTextStyle, color = MaterialTheme.colorScheme.error) }
                        }
                    }
                } }
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                ) {
                    StudioOutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                    StudioButton(onClick = { onDone(mask.encode()) }, enabled = source != null && !mask.isEmpty && !busy) {
                        Text(stringResource(R.string.crop_done))
                    }
                }
            }
        }
    }
}

/**
 * ⭐⭐⭐ **A node's placed objects, cut out** — THE one way a surface gets them.
 * The mask window, the node view's Crop and Mask tiles and (through the view
 * model) the canvas box all show objects; they used to decide separately, and
 * the tiles never showed them at all (reported 2026-09-23).
 *
 * ⚠ Off the main thread: a cut decodes the source photo and may segment it.
 */
@Composable
internal fun rememberObjectCuts(
    node: com.abrah.nightmare.Node,
    type: com.abrah.nightmare.NodeType?,
): List<Pair<AddObjects.Placed, Bitmap>> {
    val context = LocalContext.current
    val params = com.abrah.nightmare.applyDefaults(type?.widgets.orEmpty(), node)
    val objects = AddObjects.of(params)
    val key = params[AddObjects.ENABLE] + "|" + params[AddObjects.PARAM].orEmpty()
    val cuts by androidx.compose.runtime.produceState<List<Pair<AddObjects.Placed, Bitmap>>>(emptyList(), key) {
        value = if (objects.isEmpty()) emptyList() else withContext(Dispatchers.IO) {
            AddObjects.cuts(
                objects,
                load = { AddObjects.load(context, it) },
                resolve = { src, m -> AddObjects.resolveOn(context, src, m) },
            ).first
        }
    }
    return cuts
}

/**
 * ⭐ A node's mask PICTURE as its alpha map (GitHub #179), for the mask editor and the Mask tile: the picture [wired] into
 * `mask`, else the one picked in the editor ([com.abrah.nightmare.SdSampler.MASK_IMAGE]), in the sampler's own order and
 * read by its own [com.abrah.nightmare.InpaintPixels.lumaAlpha]; [com.abrah.nightmare.MaskState.withMaskPicture] joins it.
 * ⚠ Null while it loads, when it cannot be read or masks nothing, and for a wire whose node has made no picture yet.
 */
@Composable
internal fun rememberMaskPicture(node: com.abrah.nightmare.Node, wired: ImageBitmap?): Bitmap? {
    val context = LocalContext.current.applicationContext
    // ⚠ A wire wins even before it has a picture: the run will not read the picked one.
    val isWired = node.inputs[com.abrah.nightmare.SdSampler.MASK_PORT] != null
    val picture = if (isWired) wired?.asAndroidBitmap() else null
    val uri = if (isWired) "" else node.params[com.abrah.nightmare.SdSampler.MASK_IMAGE].orEmpty()
    var alpha by remember(node.id, picture, uri) { mutableStateOf<Bitmap?>(null) }
    if (picture != null || uri.isNotBlank()) {
        LaunchedEffect(node.id, picture, uri) {
            alpha = withContext(pictureDispatcher) {
                if (picture == null) maskPictureAlpha(context, uri)
                else runCatching { com.abrah.nightmare.InpaintPixels.lumaAlpha(picture) }.getOrNull()
            }
        }
    }
    return alpha
}

/**
 * ⭐⭐⭐ **How tall a part of a [com.abrah.nightmare.ui.PullDownSheet] may be** — the frame the system
 * actually gives a window, not the display. ⚠ A full-screen `Dialog` of its own takes
 * [com.abrah.nightmare.ui.fullScreenDialogPadding] instead (`FullScreenWindowTest`).
 *
 * ⚠⚠⚠ A Compose `Dialog` measures its content against the DISPLAY (2340 px on
 * the S25 Ultra) and asks for a window that size, but the window manager
 * confines it between the status and navigation bars (96..2205, 2109 px) —
 * so whatever sat in the bottom 231 px was drawn off screen. That is where
 * Choose your object(s)' Cancel and Done were, and the inpaint popup lost its
 * bottom 44 px the same way. Read off `dumpsys window` (requested 1080x2340,
 * frame [0,96][1080,2205]) on 2026-09-24, after a `decorFitsSystemWindows`
 * and `systemBarsPadding()` fix changed nothing.
 *
 */
@Composable
internal fun rememberDialogHeight(): androidx.compose.ui.unit.Dp {
    val view = androidx.compose.ui.platform.LocalView.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    val config = LocalConfiguration.current
    return remember(view, density, config) {
        val r = android.graphics.Rect()
        view.getWindowVisibleDisplayFrame(r)
        with(density) {
            (if (r.height() > 0) r.height() else view.resources.displayMetrics.heightPixels).toDp()
        }
    }
}
