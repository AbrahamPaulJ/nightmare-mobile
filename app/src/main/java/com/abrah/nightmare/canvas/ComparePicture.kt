package com.abrah.nightmare.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R
import kotlin.math.roundToInt

/** ⭐ The handle's size, and the room each side of the picture that lets it rest clear of every pixel. */
private val HANDLE = 28.dp
internal val SIDE_ROOM = 32.dp

/** ⭐ How far from the screen's side the viewer's handle stays: Android's Back swipe starts there. */
private val EDGE = 24.dp

/** What a finger can grab around the handle in the fullscreen viewer, and its strip's height. */
private val HANDLE_TOUCH = 48.dp

/**
 * ⭐ What belongs to the slider on a page that is swiped sideways, each side of the line and around the circle (the user, 2026-12-30:
 * "a little area around the slider"). ⚠ At rest beside a picture as wide as the page there are 16dp outside the line: 48 with these 32.
 */
private val LINE_GRAB = 32.dp
private val HANDLE_GRAB = 40.dp

/** ⭐ How far a held finger may roll before it is a drag. */
private val HOLD_SLOP = 14.dp

/**
 * ⭐⭐ **Before and after on the output** (a tester's wish, Saved #7180; the user's mock and calls, 2026-10-25): the
 * result, and the picture the flow started from (img2img, an edit, a style change) behind a divider. At rest the
 * handle sits in the room RIGHT of the picture, so the output shows whole and nothing covers it ("starting pos of
 * slider shouldnt obstruct the output image pixels"); drag it left and the input shows to the right of the line.
 * The room is on BOTH sides, so the picture stays centred.
 *
 * ⚠ [beforeRect] is the sampler's framing of its input (`x`/`y`/`w`/`h`, normalised), so both sides show the
 * same region; a framing that runs past the photo's edge shows the output there.
 * ⚠ Only a sideways drag moves the line: a tap opens the picture ([onClick]), up and down the page scrolls. On a page that is itself
 * swiped sideways ([com.abrah.nightmare.ui.LocalSwipedSideways]) the slider also has a strip along the line, outside the picture too
 * ([LINE_GRAB]), and the handle has the finger whatever way it goes.
 */
@Composable
internal fun ComparePicture(
    after: ImageBitmap,
    /** ⭐ Null: nothing to compare. The same picture in the same place, without the line. */
    with: CompareWith?,
    contentDescription: String,
    box: Modifier,
    onClick: () -> Unit,
    /** ⭐ The frame's shape: the original's for every look, or an enlargement rounded by a pixel moves the page by one. */
    frameOf: ImageBitmap = after,
    /** ⭐ Beside its settings the slider rests at their side, and nothing is kept free at the left ([resultSides]). */
    place: ResultPlace? = null,
) {
    val shape = RoundedCornerShape(12.dp)
    val aspect = frameOf.width.toFloat() / frameOf.height.coerceAtLeast(1)
    val density = LocalDensity.current
    val roomPx = with(density) { SIDE_ROOM.toPx() }
    val handlePx = with(density) { HANDLE.toPx() }
    val touchPx = with(density) { HANDLE_TOUCH.toPx() }
    var frame by remember { mutableStateOf(IntSize.Zero) }
    // The line's x within the picture, px. Past its width = at rest, in the room on the right.
    var lineX by remember(after, with?.before) { mutableFloatStateOf(Float.MAX_VALUE) }
    // ⚠⚠ The gesture outlives a look: it must move the line that is DRAWN. Holding on to `lineX` itself, it kept the first
    // picture's, and the slider was dead after the first post-processing (the user, 2026-12-22).
    val moveLine = rememberUpdatedState { dx: Float, rest: Float -> lineX = (lineX.coerceIn(0f, rest) + dx).coerceIn(0f, rest) }
    var asking by remember { mutableStateOf(false) }
    val under = rememberUnder(with)
    val restX = frame.width + roomPx / 2f
    val x = lineX.coerceIn(0f, restX)
    val shownBefore = if (frame.width == 0) 0f else (1f - x / frame.width).coerceIn(0f, 1f)
    val frameNow = rememberUpdatedState(Triple(x, restX, with?.choice == true))
    val haptic = LocalHapticFeedback.current
    val pages = com.abrah.nightmare.ui.LocalSwipedSideways.current

    Box(
        // ⭐ On the full width, not on the picture's: the handle rests beside it. ⚠ One detector, so a hold, a drag and a tap never race
        // each other. The page's own swipe starts at the usual slop, a held handle's drag only at [HOLD_SLOP]: without taking the moves
        // before that, the page always won (the user, 2026-12-30).
        box.fillMaxWidth().pointerInput(with == null, pages) {
            if (with != null) awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val (at, rest, choice) = frameNow.value
                val left = (size.width - frame.width - if (place?.beside == true) roomPx else 0f) / 2f
                val dx = kotlin.math.abs(down.position.x - left - at)
                val dy = kotlin.math.abs(down.position.y - size.height / 2f)
                val byHandle = pages && Offset(dx, dy).getDistance() <= HANDLE_GRAB.toPx()
                val own = byHandle || (pages && dx <= LINE_GRAB.toPx() && dy <= frame.height / 2f)
                val onPicture = kotlin.math.abs(down.position.x - left - frame.width / 2f) <= frame.width / 2f + roomPx && dy <= frame.height / 2f
                if (!own && !onPicture) return@awaitEachGesture
                val onHandle = dx <= touchPx / 2f && dy <= touchPx / 2f
                // ⚠ Decided just before the page's own slop. Nothing is taken until then, so a tap that rolls is still the picture's.
                val from = if (own) viewConfiguration.touchSlop * 0.75f else null
                when (pressOrDrag(down, canHold = onHandle && choice, takeFrom = from, anyWay = byHandle) { moveLine.value(it, rest) }) {
                    Press.HELD -> { haptic.performHapticFeedback(HapticFeedbackType.LongPress); asking = true; swallow() }
                    Press.DRAG -> dragToTheEnd(down) { moveLine.value(it, rest) }
                    Press.OTHER -> {}
                }
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .resultSides(place)
                .aspectRatio(aspect, matchHeightConstraintsFirst = true)
                .onSizeChanged { frame = it },
        ) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                    .clickable(onClick = onClick)
                    .semantics { this.contentDescription = contentDescription },
            ) {
                val dst = IntSize(size.width.roundToInt(), size.height.roundToInt())
                drawCompared(after, with, under, x.takeIf { it < size.width }, IntOffset.Zero, dst)
            }
            if (with == null) return@Box
            // The line, over the picture while it divides it, in the room on the right at rest.
            val lineDp = with(density) { x.toDp() }
            Box(
                Modifier
                    .offset(x = lineDp - 1.dp)
                    .width(2.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.onSurface),
            )
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .offset { IntOffset((x - handlePx / 2f).roundToInt(), 0) },
            ) {
                CompareHandle(shownBefore, Modifier, if (with.choice) ({ asking = true }) else null)
                CompareChoice(asking) { asking = false }
            }
        }
    }
}

/** What a finger that went down on a slider turned out to do ([pressOrDrag]). */
private enum class Press { HELD, DRAG, OTHER }

/**
 * ⭐⭐ Hold or drag. A finger held still is never still: it rolls a few px, and at the usual slop that was a drag, so holding
 * the handle did nothing (the user, 2026-12-22). Where a hold is possible the drag waits for [HOLD_SLOP]; the line then
 * goes to the finger ([moved] gets the whole way), so nothing is lost of it. [takeFrom] px away it is settled whose finger it is:
 * gone sideways, or [anyWay], every move from there on is taken and the page around hears of none; up or down is the page's.
 * Null: nothing is taken until the finger has gone sideways by the usual slop.
 */
private suspend fun AwaitPointerEventScope.pressOrDrag(down: PointerInputChange, canHold: Boolean, takeFrom: Float?, anyWay: Boolean = true, moved: (Float) -> Unit): Press {
    val slop = viewConfiguration.touchSlop.let { if (canHold) maxOf(it, HOLD_SLOP.toPx()) else it }
    var ours = false
    suspend fun AwaitPointerEventScope.settle(): Press {
        while (true) {
            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return Press.OTHER
            if (!c.pressed || (c.isConsumed && takeFrom == null)) return Press.OTHER
            val by = c.position - down.position
            if (takeFrom != null && !ours && by.getDistance() >= takeFrom) {
                if (!anyWay && kotlin.math.abs(by.y) > kotlin.math.abs(by.x)) return Press.OTHER
                ours = true
            }
            if (ours) c.consume()
            if (kotlin.math.abs(by.x) > slop && (takeFrom != null || kotlin.math.abs(by.x) >= kotlin.math.abs(by.y))) {
                c.consume()
                moved(by.x)
                return Press.DRAG
            }
            if (takeFrom == null && kotlin.math.abs(by.y) > slop) return Press.OTHER
        }
    }
    return if (canHold) withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { settle() } ?: Press.HELD else settle()
}

/** The rest of a drag, whatever way it goes. ⚠ Not `horizontalDrag`: that leaves an up or down move to the page, which then scrolled along. */
private suspend fun AwaitPointerEventScope.dragToTheEnd(down: PointerInputChange, moved: (Float) -> Unit) {
    while (true) {
        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return
        val dx = c.positionChange().x
        c.consume()
        if (!c.pressed) return
        if (dx != 0f) moved(dx)
    }
}

/**
 * The rest of a held press: nothing under it hears of it. ⚠ On the way DOWN (Initial): the picture is a child of the slider's box
 * and hears the release first on the way up, so with the handle over it, letting go was a tap that opened it full screen.
 */
private suspend fun AwaitPointerEventScope.swallow() {
    do { val e = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
}

/**
 * The part of a [srcW] x [srcH] photo inside the frame [r], and where it lies in [dst]; null when they do not meet.
 * ⚠ Audit A08-10: a frame that hangs off the photo covers only part of the output. The photo was stretched over all of it.
 */
internal fun beforePart(r: CropRect, srcW: Int, srcH: Int, dst: IntSize): Pair<IntRect, IntRect>? {
    val l = r.x.coerceIn(0f, 1f); val t = r.y.coerceIn(0f, 1f)
    val e = (r.x + r.w).coerceIn(0f, 1f); val b = (r.y + r.h).coerceIn(0f, 1f)
    if (e <= l || b <= t) return null
    fun span(from: Float, to: Float, size: Int): Pair<Int, Int> {
        val a = (from * size).roundToInt().coerceIn(0, size - 1)
        return a to (to * size).roundToInt().coerceIn(a + 1, size)
    }
    val (sl, se) = span(l, e, srcW); val (st, sb) = span(t, b, srcH)
    val (dl, de) = span((l - r.x) / r.w, (e - r.x) / r.w, dst.width)
    val (dt, db) = span((t - r.y) / r.h, (b - r.y) / r.h, dst.height)
    return IntRect(sl, st, se, sb) to IntRect(dl, dt, de, db)
}

/**
 * The result at [at], [dst] large, and right of [x] the part of the input the sampler framed; [x] null: the result alone. The
 * inspector and the fullscreen viewer both.
 *
 * ⚠⚠ Under a see-through input nothing of the result may show (Abraham, 2026-12-29: "makes the output appear behind the input").
 * There it lies on what the model was sent there ([CompareWith.fill]), drawn as [com.abrah.nightmare.CropNode.render] draws it.
 */
private fun DrawScope.drawCompared(after: ImageBitmap, with: CompareWith?, under: ImageBitmap?, x: Float?, at: IntOffset, dst: IntSize) {
    if (dst.width < 1 || dst.height < 1) return
    val part = if (with == null || x == null) null else beforePart(with.rect, with.before.width, with.before.height, dst)
    if (with == null || x == null || part == null) return drawImage(after, dstOffset = at, dstSize = dst)
    val (from, inDst) = part
    val to = inDst.translate(at)
    val left = maxOf(x, to.left.toFloat())
    if (!with.seeThrough || left >= to.right) drawImage(after, dstOffset = at, dstSize = dst)
    else clipRect(left, to.top.toFloat(), to.right.toFloat(), to.bottom.toFloat(), ClipOp.Difference) { drawImage(after, dstOffset = at, dstSize = dst) }
    clipRect(left = x) {
        if (with.seeThrough && with.fill != null) {
            drawRect(if (with.fill == com.abrah.nightmare.CropNode.PAD_GREEN) Color(com.abrah.nightmare.CropNode.GREEN_RGB) else Color.Black, Offset(to.left.toFloat(), to.top.toFloat()), Size(to.width.toFloat(), to.height.toFloat()))
            // ⭐ The blurred copy lies under the WHOLE photo, of which [to] is the framed part.
            if (under != null) clipRect(to.left.toFloat(), to.top.toFloat(), to.right.toFloat(), to.bottom.toFloat()) {
                val r = with.rect
                drawImage(
                    under,
                    dstOffset = IntOffset((at.x - r.x / r.w * dst.width).roundToInt(), (at.y - r.y / r.h * dst.height).roundToInt()),
                    dstSize = IntSize((dst.width / r.w).roundToInt().coerceAtLeast(1), (dst.height / r.h).roundToInt().coerceAtLeast(1)),
                )
            }
        }
        drawImage(with.before, srcOffset = from.topLeft, srcSize = from.size, dstOffset = to.topLeft, dstSize = to.size)
    }
}

/** ⭐ The small copy behind a see-through input whose bars are its own blurred edges, kept while the input is ([blurSource]). */
@Composable
private fun rememberUnder(with: CompareWith?): ImageBitmap? = remember(with?.before, with?.fill) {
    if (with == null || !with.seeThrough || with.fill != com.abrah.nightmare.CropNode.PAD_BLUR) null
    else com.abrah.nightmare.blurSource(with.before.asAndroidBitmap()).asImageBitmap()
}

/** The round handle on the line. [shownBefore]: how much of the picture shows the input, 0 to 1, read aloud. */
@Composable
private fun CompareHandle(shownBefore: Float, modifier: Modifier, onHold: (() -> Unit)? = null) {
    val ask = stringResource(R.string.compare_with)
    val label = stringResource(R.string.compare_handle_cd)
    val state = stringResource(R.string.compare_handle_state, (shownBefore * 100).roundToInt())
    Row(
        modifier
            .size(HANDLE)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
            .semantics {
                this.contentDescription = label
                stateDescription = state
                // ⭐ TalkBack's way to the choice.
                if (onHold != null) onLongClick(ask) { onHold(); true }
            },
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = MaterialTheme.colorScheme.onSurface
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, Modifier.size(12.dp), tint = tint)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(12.dp), tint = tint)
    }
}

/**
 * ⭐ What the slider compares with, asked by a long press on its handle (the user, 2026-12-22): the look before, or the
 * untouched original. One answer for every output, remembered ([com.abrah.nightmare.Prefs.compareOriginal]).
 */
@Composable
private fun CompareChoice(open: Boolean, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    DropdownMenu(expanded = open, onDismissRequest = onClose) {
        Text(
            stringResource(R.string.compare_with),
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        for ((original, label) in listOf(false to R.string.compare_with_previous, true to R.string.compare_with_original)) {
            val chosen = com.abrah.nightmare.Prefs.compareOriginal == original
            DropdownMenuItem(
                text = { Text(stringResource(label)) },
                leadingIcon = { RadioButton(selected = chosen, onClick = null) },
                onClick = {
                    com.abrah.nightmare.Prefs.setCompareOriginal(context, original)
                    onClose()
                },
                modifier = Modifier.semantics { selected = chosen; role = Role.RadioButton },
            )
        }
    }
}

/**
 * What an output's picture is compared with, and the part of it the sampler framed. ⭐ [choice]: a look, which can be held
 * against the one before or the original ([CompareChoice]); the flow's input picture leaves nothing to choose.
 */
internal class CompareWith(
    val before: ImageBitmap, val rect: CropRect, val choice: Boolean = false,
    /** ⭐ What the model was sent where [before] is see-through ([com.abrah.nightmare.SdSampler.padFill]). Null for a look: the page shows. */
    val fill: String? = null,
) {
    val seeThrough: Boolean = before.asAndroidBitmap().hasAlpha()
}

/**
 * The picture wired into the node that feeds this output, with that node's framing, so both sides show one region.
 * Null on any other node and on a flow with no input picture (text to image). The inspector and the viewer both ask here.
 */
internal fun compareWithFor(
    state: CanvasState,
    types: Map<String, com.abrah.nightmare.NodeType>,
    nodeId: String,
    imageFor: (String) -> ImageBitmap?,
): CompareWith? {
    val graph = state.workflow.graph
    val feeder = graph.byId[nodeId]?.takeIf { it.type == "core.output" }?.inputs?.get("media")?.node ?: return null
    val before = state.pictureInto(feeder, types)?.let(imageFor) ?: return null
    val stored = graph.byId[feeder] ?: return CompareWith(before, CropRect.WHOLE)
    val type = types[stored.type]
    // ⭐ A clip's as its run cut it ([clipCut]).
    val node = stored.copy(params = clipCut(stored, type, stored.params, before.width, before.height).first)
    // ⚠ [keptRectOf]: Image to image gives back only the photo's part of its frame, and the whole frame squeezed the input beside it.
    return CompareWith(before, keptRectOf(node, type), fill = effectivePad(node, type))
}

/**
 * ⭐⭐ What an output's slider shows, on the page and full screen (the user, 2026-12-22: "i want all images to be able to
 * use it"): every look against the one before it, or the untouched original ([CompareChoice]). The original itself has only the
 * flow's input picture, if any. ⭐ On a flow that starts from a picture, "Original" IS that picture, for every look: a Run with
 * Upscale or a colour step on lands on a look, and from 1.6.467 to 1.6.476 the photo could not be compared with it at all.
 */
internal fun compareFor(
    state: CanvasState,
    types: Map<String, com.abrah.nightmare.NodeType>,
    nodeId: String,
    looks: com.abrah.nightmare.PostLooks?,
    imageFor: (String) -> ImageBitmap?,
): CompareWith? {
    val l = looks?.of(nodeId)
    if (l == null || l.at == 0) return compareWithFor(state, types, nodeId, imageFor)
    if (com.abrah.nightmare.Prefs.compareOriginal) compareWithFor(state, types, nodeId, imageFor)?.let { return CompareWith(it.before, it.rect, choice = true, fill = it.fill) }
    // ⚠ The look before may have left memory: the original is always there.
    val before = l.previous?.takeIf { !com.abrah.nightmare.Prefs.compareOriginal }?.let { imageFor(it.imageId) } ?: imageFor(l.original.imageId)
    return before?.let { CompareWith(it, CropRect(0f, 0f, 1f, 1f), choice = true) }
}

/**
 * ⭐ The line of the fullscreen viewer's before and after: where it stands, shared by the picture that draws it
 * ([CompareInViewer]) and the strip under the picture that moves it ([CompareStrip]). Null = at rest, nothing of the input.
 *
 * ⚠ It lives on the SCREEN, not in the picture: zoomed in, the picture pans under it and the handle stays in reach.
 */
@androidx.compose.runtime.Stable
internal class CompareLine {
    var x by mutableStateOf<Float?>(null)

    /** The line over a picture drawn at [drawn], within [span] ([compareSpan]), or null while it is off the picture. */
    fun over(drawn: Rect, span: ClosedFloatingPointRange<Float>): Float? =
        x?.coerceAtLeast(leftOf(drawn, span))?.takeIf { it < rightOf(drawn, span) }
}

private fun leftOf(drawn: Rect, span: ClosedFloatingPointRange<Float>) = drawn.left.coerceAtLeast(span.start)
private fun rightOf(drawn: Rect, span: ClosedFloatingPointRange<Float>) =
    drawn.right.coerceIn(leftOf(drawn, span), span.endInclusive.coerceAtLeast(leftOf(drawn, span)))

/** ⭐ How far across the viewer the line can go, px: all of it, or sideways between the two columns, where a zoomed picture ends. */
internal fun compareSpan(room: ViewerRoom, box: IntSize, density: androidx.compose.ui.unit.Density, sideways: Boolean): ClosedFloatingPointRange<Float> =
    if (!sideways) 0f..box.width.toFloat()
    else with(density) { room.start.toPx().let { it..maxOf(it, box.width - room.end.toPx()) } }

/** ⭐ Where a [w]x[h] picture is in the viewer: fitted into its [room] as [viewerPicture] fits it, then zoomed. */
internal fun viewerFrame(w: Int, h: Int, box: IntSize, room: ViewerRoom, density: androidx.compose.ui.unit.Density, scale: Float, offset: Offset): Rect {
    val roomW = (box.width - with(density) { room.start.toPx() + room.end.toPx() }).coerceAtLeast(0f)
    val roomH = (box.height - with(density) { room.top.toPx() + room.bottom.toPx() }).coerceAtLeast(0f)
    val k = minOf(roomW / w.coerceAtLeast(1), roomH / h.coerceAtLeast(1))
    val size = Size(w * k, h * k) * scale
    val centre = room.centreIn(box, density) + offset
    return Rect(Offset(centre.x - size.width / 2f, centre.y - size.height / 2f), size)
}

/**
 * ⭐ [ComparePicture] for the fullscreen viewer (a tester, Saved #9529: the line was gone once the picture was tapped).
 * It fills its box and draws at [drawn] ([viewerFrame]), clipped between the bands. ⚠ It takes no touch at all: the
 * handle has a strip of its own under the picture ([CompareStrip]; the user, 2026-12-22: "hard to control when zoomed in"),
 * so pinch, pan, double tap and the swipe to the next picture stay [viewerZoom]'s.
 */
@Composable
internal fun CompareInViewer(
    after: ImageBitmap,
    with: CompareWith,
    line: CompareLine,
    contentDescription: String,
    drawn: Rect,
    room: ViewerRoom,
    span: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
) {
    val under = rememberUnder(with)
    Canvas(modifier.fillMaxSize().semantics { this.contentDescription = contentDescription }) {
        val at = IntOffset(drawn.left.roundToInt(), drawn.top.roundToInt())
        val dst = IntSize(drawn.width.roundToInt(), drawn.height.roundToInt())
        if (dst.width <= 0 || dst.height <= 0) return@Canvas
        // ⚠ The zoom may not leak over the buttons, the strip and the seed, as in [viewerPicture].
        clipRect(left = span.start, top = room.top.toPx(), right = span.endInclusive, bottom = size.height - room.bottom.toPx()) {
            val x = line.over(drawn, span)
            drawCompared(after, with, under, x, at, dst)
            if (x != null) {
                drawRect(Color.White, Offset(x - 1.dp.toPx(), drawn.top), Size(2.dp.toPx(), drawn.height))
            }
        }
    }
}

/**
 * ⭐ The strip in the bottom frame that moves the line: a track as wide as the picture on screen, and the handle under
 * the line. A finger anywhere on it takes the line: from the handle it drags, elsewhere the line comes to the finger.
 * ⚠ [viewerLeft]: the viewer's own left edge in the window; the strip may be inset from it (a side navigation bar).
 */
@Composable
internal fun CompareStrip(
    line: CompareLine,
    drawn: Rect,
    viewer: IntSize,
    viewerLeft: () -> Float,
    /** ⭐ Whether holding the handle asks what to compare with ([CompareWith.choice]). */
    choice: Boolean = false,
    span: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
) {
    // ⚠ Another look brings another line ([CompareLine] is remembered per picture): the gesture asks for today's.
    val lineNow = rememberUpdatedState(line)
    val choiceNow = rememberUpdatedState(choice)
    var asking by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val handlePx = with(density) { HANDLE.toPx() }
    val touchPx = with(density) { HANDLE_TOUCH.toPx() }
    var inset by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableStateOf(0) }
    val left = leftOf(drawn, span)
    val right = rightOf(drawn, span)
    val over = line.over(drawn, span)
    val x = over ?: right
    val shownBefore = if (over == null || drawn.width <= 0f) 0f else ((drawn.right - over) / drawn.width).coerceIn(0f, 1f)
    // ⚠ The drag outlives a composition, so it reads the bounds as they are now.
    val now = rememberUpdatedState(Triple(x, left, right))
    // ⭐ The track, in the strip's own px: as wide as the picture, but the whole handle stays [EDGE] clear of the screen's
    // sides, where a drag is Android's Back (2026-12-22). Beside a picture that wide the handle runs a little ahead of the line.
    val clear = with(density) { EDGE.toPx() } + handlePx / 2f
    val from = left.coerceAtLeast(clear)
    val to = right.coerceAtMost(viewer.width - clear).coerceAtLeast(from + 1f)
    val pace = ((right - left) / (to - from)).coerceAtLeast(0.01f)
    fun shown(at: Float) = from + (at.coerceIn(left, right) - left) / pace - inset
    fun lineAt(finger: Float) = left + (finger + inset - from) * pace
    // ⚠ Lambdas, not `::shown`: two references to one local function are EQUAL, so the drag kept the first composition's.
    val lineFor = rememberUpdatedState { finger: Float -> lineAt(finger) }
    val handleAt = rememberUpdatedState { at: Float -> shown(at) }
    val paceNow = rememberUpdatedState(pace)
    val track = Color.White.copy(alpha = 0.35f)
    Box(
        modifier
            .fillMaxWidth()
            .height(HANDLE_TOUCH)
            .onGloballyPositioned { inset = it.positionInWindow().x - viewerLeft(); width = it.size.width }
            // ⚠ At rest beside a wide picture the handle sits where Android's back swipe starts.
            .systemGestureExclusion()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    fun move(to: Float) {
                        val (_, l, r) = now.value
                        lineNow.value.x = to.coerceAtLeast(l).takeIf { it < r }
                    }
                    var at = now.value.first
                    if (kotlin.math.abs(down.position.x - handleAt.value(at)) > touchPx / 2f) {
                        at = lineFor.value(down.position.x)
                        move(at)
                    } else if (choiceNow.value) {
                        // ⭐ Held on the handle: the choice, and the line stays.
                        val what = pressOrDrag(down, canHold = true, takeFrom = 0f) { at += it * paceNow.value; move(at) }
                        if (what == Press.HELD) { haptic.performHapticFeedback(HapticFeedbackType.LongPress); asking = true; swallow() }
                        if (what != Press.DRAG) return@awaitEachGesture
                    }
                    horizontalDrag(down.id) { change ->
                        at += change.positionChange().x * paceNow.value
                        change.consume()
                        move(at)
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val y = size.height / 2f
            drawLine(track, Offset(shown(left), y), Offset(shown(right), y), 2.dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
        }
        Box(Modifier.align(Alignment.CenterStart).offset { IntOffset((shown(x) - handlePx / 2f).roundToInt(), 0) }) {
            CompareHandle(shownBefore, Modifier, if (choice) ({ asking = true }) else null)
            CompareChoice(asking) { asking = false }
        }
    }
}
