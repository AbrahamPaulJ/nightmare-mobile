package com.abrah.nightmare.canvas

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R
import kotlin.math.roundToInt

/** ⭐ The handle's size, and the room each side of the picture that lets it rest clear of every pixel. */
private val HANDLE = 28.dp
private val SIDE_ROOM = 32.dp

/** What a finger can grab around the handle in the fullscreen viewer. */
private val HANDLE_TOUCH = 48.dp

/**
 * ⭐⭐ **Before and after on the output** (a tester's wish, Saved #7180; the user's mock and calls, 2026-10-25): the
 * result, and the picture the flow started from (img2img, an edit, a style change) behind a divider. At rest the
 * handle sits in the room RIGHT of the picture, so the output shows whole and nothing covers it ("starting pos of
 * slider shouldnt obstruct the output image pixels"); drag it left and the input shows to the right of the line.
 * The room is on BOTH sides, so the picture stays centred.
 *
 * ⚠ [beforeRect] is the sampler's framing of its input (`x`/`y`/`w`/`h`, normalised), so both sides show the
 * same region; a framing that runs past the photo's edge shows the output there.
 * ⚠ Only a horizontal drag moves the line: a tap still opens the picture full screen ([onClick]), and the sheet
 * still scrolls vertically.
 */
@Composable
internal fun ComparePicture(
    after: ImageBitmap,
    before: ImageBitmap,
    beforeRect: CropRect,
    contentDescription: String,
    box: Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val aspect = after.width.toFloat() / after.height.coerceAtLeast(1)
    val density = LocalDensity.current
    val roomPx = with(density) { SIDE_ROOM.toPx() }
    val handlePx = with(density) { HANDLE.toPx() }
    var frame by remember { mutableStateOf(IntSize.Zero) }
    // The line's x within the picture, px. Past its width = at rest, in the room on the right.
    var lineX by remember(after, before) { mutableFloatStateOf(Float.MAX_VALUE) }
    val restX = frame.width + roomPx / 2f
    val x = lineX.coerceIn(0f, restX)
    val shownBefore = if (frame.width == 0) 0f else (1f - x / frame.width).coerceIn(0f, 1f)

    Box(box.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                // ⚠ The drag BEFORE the padding: the handle rests in the room, which must be grabbable too.
                .pointerInput(restX) {
                    detectHorizontalDragGestures { change, dx ->
                        change.consume()
                        lineX = (lineX.coerceIn(0f, restX) + dx).coerceIn(0f, restX)
                    }
                }
                .padding(horizontal = SIDE_ROOM)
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
                drawImage(after, dstSize = dst)
                if (x < size.width) clipRect(left = x) { drawBefore(before, beforeRect, IntOffset.Zero, dst) }
            }
            // The line, over the picture while it divides it, in the room on the right at rest.
            val lineDp = with(density) { x.toDp() }
            Box(
                Modifier
                    .offset(x = lineDp - 1.dp)
                    .width(2.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.onSurface),
            )
            CompareHandle(
                shownBefore,
                Modifier
                    .align(Alignment.CenterStart)
                    .offset { IntOffset((x - handlePx / 2f).roundToInt(), 0) },
            )
        }
    }
}

/** The part of [before] the sampler framed ([r]), over [dst] at [at]: the inspector and the fullscreen viewer both. */
private fun DrawScope.drawBefore(before: ImageBitmap, r: CropRect, at: IntOffset, dst: IntSize) {
    val sx = (r.x.coerceIn(0f, 1f) * before.width).roundToInt()
    val sy = (r.y.coerceIn(0f, 1f) * before.height).roundToInt()
    val sw = (r.w.coerceIn(0f, 1f - r.x.coerceIn(0f, 1f)) * before.width).roundToInt().coerceAtLeast(1)
    val sh = (r.h.coerceIn(0f, 1f - r.y.coerceIn(0f, 1f)) * before.height).roundToInt().coerceAtLeast(1)
    drawImage(before, srcOffset = IntOffset(sx, sy), srcSize = IntSize(sw, sh), dstOffset = at, dstSize = dst)
}

/** The round handle on the line. [shownBefore]: how much of the picture shows the input, 0 to 1, read aloud. */
@Composable
private fun CompareHandle(shownBefore: Float, modifier: Modifier) {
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
            },
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = MaterialTheme.colorScheme.onSurface
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, Modifier.size(12.dp), tint = tint)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(12.dp), tint = tint)
    }
}

/** What an output's picture is compared with: the input it started from, and the part of it the sampler framed. */
internal class CompareWith(val before: ImageBitmap, val rect: CropRect)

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
    return CompareWith(before, graph.byId[feeder]?.let(::cropRectOf) ?: CropRect(0f, 0f, 1f, 1f))
}

/**
 * ⭐ [ComparePicture] for the fullscreen viewer (a tester, Saved #9529: the line was gone once the picture was tapped).
 * It fills its box, and [scale] / [offset] are the viewer's own zoom, so pinch, pan, double tap and the swipe to the
 * next picture stay [viewerZoom]'s. Only a finger that starts ON the handle moves the line.
 *
 * ⚠ The line lives on the SCREEN, not in the picture: zoomed in, the picture pans under it and the handle keeps its size
 * and stays in reach. At rest (null) it waits right of the picture, or at the box's edge once the picture fills it,
 * and nothing of the input shows.
 */
@Composable
internal fun CompareInViewer(
    after: ImageBitmap,
    with: CompareWith,
    contentDescription: String,
    scale: Float,
    offset: Offset,
    top: Dp,
    bottom: Dp,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val roomPx = with(density) { SIDE_ROOM.toPx() }
    val topPx = with(density) { top.toPx() }
    val bottomPx = with(density) { bottom.toPx() }
    val touchPx = with(density) { HANDLE_TOUCH.toPx() }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var lineX by remember(after, with.before) { mutableStateOf<Float?>(null) }
    // The picture at 1x, fitted between the bands with the handle's room on both sides, then as zoomed.
    val fitted = fitBetween(after, box, roomPx, topPx, bottomPx)
    val centre = Offset(box.width / 2f, topPx + (box.height - topPx - bottomPx) / 2f)
    val drawn = Rect(
        centre + (fitted.topLeft - centre) * scale + offset,
        fitted.size * scale,
    )
    val left = drawn.left.coerceIn(0f, box.width.toFloat())
    val right = drawn.right.coerceIn(left, box.width.toFloat())
    val restX = (drawn.right + roomPx / 2f).coerceIn(left, (box.width - roomPx / 2f).coerceAtLeast(left))
    val line = lineX?.coerceAtLeast(left)?.takeIf { it < minOf(restX, right) }
    val x = line ?: restX
    val shownBefore = if (line == null || drawn.width <= 0f) 0f else ((drawn.right - line) / drawn.width).coerceIn(0f, 1f)
    // ⚠ The drag outlives a composition, so it reads the bounds as they are now.
    val now = rememberUpdatedState(Triple(x, left, restX))
    val visibleTop = drawn.top.coerceAtLeast(topPx)
    val visibleBottom = drawn.bottom.coerceAtMost(box.height - bottomPx).coerceAtLeast(visibleTop)

    Box(modifier.fillMaxSize().onSizeChanged { box = it }) {
        Canvas(Modifier.fillMaxSize().semantics { this.contentDescription = contentDescription }) {
            val at = IntOffset(drawn.left.roundToInt(), drawn.top.roundToInt())
            val dst = IntSize(drawn.width.roundToInt(), drawn.height.roundToInt())
            if (dst.width <= 0 || dst.height <= 0) return@Canvas
            // ⚠ The zoom may not leak over the buttons and the seed, as in [viewerPicture].
            clipRect(top = topPx, bottom = size.height - bottomPx) {
                drawImage(after, dstOffset = at, dstSize = dst)
                if (line != null) clipRect(left = line) { drawBefore(with.before, with.rect, at, dst) }
            }
            drawRect(Color.White, Offset(x - 1.dp.toPx(), visibleTop), Size(2.dp.toPx(), visibleBottom - visibleTop))
        }
        if (box != IntSize.Zero) Box(
            Modifier
                .offset { IntOffset((x - touchPx / 2f).roundToInt(), ((visibleTop + visibleBottom - touchPx) / 2f).roundToInt()) }
                .size(HANDLE_TOUCH)
                // ⚠ At rest beside a wide picture it sits where Android's back swipe starts.
                .systemGestureExclusion()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        // ⚠ Consumed from the down on: the pager may not take the swipe, nor a tap here close the viewer.
                        val down = awaitFirstDown()
                        down.consume()
                        var at = now.value.first
                        horizontalDrag(down.id) { change ->
                            at += change.positionChange().x
                            change.consume()
                            val (_, l, rest) = now.value
                            lineX = at.coerceAtLeast(l).takeIf { it < rest }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) { CompareHandle(shownBefore, Modifier) }
    }
}

/** [picture] fitted into [box] between the bands, [side] kept free left and right. */
private fun fitBetween(picture: ImageBitmap, box: IntSize, side: Float, top: Float, bottom: Float): Rect {
    val w = (box.width - 2 * side).coerceAtLeast(0f)
    val h = (box.height - top - bottom).coerceAtLeast(0f)
    val k = minOf(w / picture.width.coerceAtLeast(1), h / picture.height.coerceAtLeast(1))
    val size = Size(picture.width * k, picture.height * k)
    return Rect(Offset((box.width - size.width) / 2f, top + (h - size.height) / 2f), size)
}
