package com.abrah.nightmare.canvas

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.DefaultZoom
import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.MinusIcon
import com.abrah.nightmare.ui.Radius
import com.abrah.nightmare.ui.Space
import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.studio

/** ⭐ How far the fingers close for one step: as far as the page shrinks, so it follows them. ⚠ More between one column and two, which is another page. */
private const val PINCH_SIZE = 0.93f
private const val PINCH_OVERVIEW = 0.88f
private const val PINCH_COLUMNS = 0.85f

private fun pinchTo(smaller: DefaultZoom, larger: DefaultZoom): Float =
    if (smaller.columns != larger.columns) PINCH_COLUMNS else if (smaller.columns) PINCH_OVERVIEW else PINCH_SIZE

/** ⭐ Pure: where fingers [by] times as far apart as at [from] take the page, and the span the next step counts from; null when no step is reached. */
internal fun pinchStep(from: DefaultZoom, by: Float, steps: List<DefaultZoom>): Pair<DefaultZoom, Float>? {
    val i = steps.indexOf(from)
    val smaller = steps.getOrNull(i + 1)
    val larger = steps.getOrNull(i - 1)
    if (smaller != null) pinchTo(smaller, from).let { if (by <= it) return smaller to it }
    if (larger != null) (1f / pinchTo(from, larger)).let { if (by >= it) return larger to it }
    return null
}

/**
 * ⭐⭐ The Default view's zoom mode (the user, 2026-12-30: "Touching it darkens the screen with hints showing to zoom ... with a Done
 * btn/icon (it has to be obvious to user)"): the page darkened, a pinch or minus and plus change the step at once, Done and Back leave, for the Settings page
 * it was opened from.
 * ⚠ It takes every touch, so a pinch never fights the page's own scroll and sliders. ⚠ Drawn in the page's window: a dialog could not
 * be in a golden, and would not let the page change under it be seen.
 */
@Composable
internal fun ZoomMode(zoom: DefaultZoom, steps: List<DefaultZoom>, onZoom: (DefaultZoom) -> Unit, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val now by rememberUpdatedState(zoom)
    val set by rememberUpdatedState(onZoom)
    val offered by rememberUpdatedState(steps)
    val haptic = LocalHapticFeedback.current
    // ⚠ A text box in use keeps the keyboard up, and the panel would open behind it.
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.compose.runtime.LaunchedEffect(Unit) { focus.clearFocus(force = true) }
    var pinching by remember { mutableStateOf(false) }
    val title = stringResource(R.string.zoom_adjust)
    Box(
        Modifier.fillMaxSize()
            // ⭐ Lighter while the fingers are down: the change is what is being looked at.
            .background(Color.Black.copy(alpha = if (pinching) 0.25f else 0.6f))
            .semantics { paneTitle = title }
            .testTag("zoom-mode")
            .pointerInput(Unit) {
                awaitEachGesture {
                    // ⚠⚠ A button of the panel took this press: consuming the finger's small moves cancelled its click, so Done and
                    // minus did nothing (found by a test, 2026-12-30). ⇒ Only what the panel left, and any two fingers.
                    val onButton = awaitFirstDown(requireUnconsumed = false).isConsumed
                    var from = 0f
                    // ⚠ Its own: [now] is told only when the page is drawn again, and one move can be two steps.
                    var at = now
                    var fingers = 0
                    try { do {
                        val e = awaitPointerEvent()
                        val down = e.changes.filter { it.pressed }
                        // ⚠ The span is the mean over all fingers: with one more or less it is another measure, and the page would jump.
                        if (down.size != fingers) { fingers = down.size; from = 0f }
                        if (down.size >= 2) {
                            pinching = true
                            val span = e.calculateCentroidSize(useCurrent = true)
                            if (from == 0f) from = span
                            while (from > 0f) {
                                val (to, by) = pinchStep(at, span / from, offered) ?: break
                                at = to
                                from *= by
                                set(to)
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                            // ⭐ At an end the count goes with the fingers: turning back answers at once.
                            if (at == offered.first() && span > from || at == offered.last() && span < from) from = span
                        } else from = 0f
                        if (!onButton || down.size >= 2) e.changes.forEach { it.consume() }
                    } while (down.isNotEmpty()) } finally { pinching = false }
                }
            },
    ) {
        val i = steps.indexOf(zoom)
        StepPanel(
            stringResource(R.string.zoom_pinch), zoomName(zoom), i, steps.size, onDone,
            smaller = steps.getOrNull(i + 1)?.let { { onZoom(it) } }, larger = steps.getOrNull(i - 1)?.let { { onZoom(it) } },
            breakAt = steps.indexOfFirst { it.columns }, advice = stringResource(R.string.zoom_advice), picture = { PinchPicture() },
        )
    }
}

/**
 * ⭐ The Advanced view's text size (the user, 2026-12-31), on the open flow: the zoom mode's panel without the pinch. ⚠ Less dark than that one:
 * the letters behind it are what is being looked at.
 */
@Composable
internal fun TextSizeMode(size: CanvasTextSize, onSize: (CanvasTextSize) -> Unit, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val title = stringResource(R.string.text_size_adjust)
    val steps = CanvasTextSize.entries
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.25f)).semantics { paneTitle = title }.testTag("text-size-mode")
            // ⚠ Takes the touches from the canvas under it, which is only looked at; the panel's own buttons come first.
            .pointerInput(Unit) {},
    ) {
        StepPanel(
            stringResource(R.string.text_size_title), textSizeName(size), size.ordinal, steps.size, onDone,
            smaller = steps.getOrNull(size.ordinal + 1)?.let { { onSize(it) } }, larger = steps.getOrNull(size.ordinal - 1)?.let { { onSize(it) } },
        )
    }
}

/** ⭐ A step in words, of what everybody starts with. */
@Composable
internal fun textSizeName(size: CanvasTextSize): String =
    if (size == CanvasTextSize.NORMAL) stringResource(R.string.zoom_normal) else "${Math.round(size.scale / CanvasTextSize.NORMAL.scale * 100)}%"

/** ⭐ Both modes' panel: what it is for, minus and plus with the step between them, Done. [breakAt] is where the scale has its gap. */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.StepPanel(
    title: String, step: String, at: Int, count: Int, onDone: () -> Unit, smaller: (() -> Unit)?, larger: (() -> Unit)?,
    breakAt: Int = -1, advice: String? = null, picture: (@Composable () -> Unit)? = null,
) = Surface(
    Modifier.align(Alignment.BottomCenter).windowInsetsPadding(com.abrah.nightmare.ui.BottomSafe).padding(horizontal = Space.l).widthIn(max = 420.dp).fillMaxWidth(),
    shape = RoundedCornerShape(Radius.sheet), color = MaterialTheme.colorScheme.surfaceContainerHigh,
    border = BorderStroke(1.dp, MaterialTheme.studio.controlBorder),
) {
    Column(Modifier.padding(Space.l), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.m)) {
        // ⚠ Sideways the panel would cover the page it changes.
        if (!com.abrah.nightmare.ui.shortWindow()) picture?.invoke()
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            // ⭐ (the user, 2026-12-31) ⚠ Not sideways either: the panel has no height to spare there, above all in large letters.
            if (advice != null && !com.abrah.nightmare.ui.shortWindow()) Text(
                advice, style = MaterialTheme.typography.bodySmall.copy(lineBreak = androidx.compose.ui.text.style.LineBreak.Heading),
                color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            StepButton(R.string.zoom_smaller, smaller) { Icon(MinusIcon, contentDescription = null) }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Text(step, style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                ZoomScale(at, count, breakAt)
            }
            StepButton(R.string.zoom_larger, larger) { Icon(Icons.Filled.Add, contentDescription = null) }
        }
        StudioButton(onClick = onDone, modifier = Modifier.fillMaxWidth(), main = true) { Text(stringResource(R.string.crop_done)) }
    }
}

/** ⭐ The step in words: here, and beside its row in Settings. */
@Composable
internal fun zoomName(zoom: DefaultZoom): String = when (zoom) {
    DefaultZoom.NORMAL -> stringResource(R.string.zoom_normal)
    else -> "${Math.round(zoom.scale * 100)}%".let { if (zoom.columns) stringResource(R.string.zoom_columns) + ", " + it else it }
}

/** ⭐ Where on the scale the page is: a line with a marker (ten dots read as a row of dots), broken where two columns begin. ⚠ The name over it says it in words. */
@Composable
private fun ZoomScale(at: Int, count: Int, columnsFrom: Int) {
    val line = MaterialTheme.studio.controlBorder
    val mark = MaterialTheme.studio.accentText
    Canvas(Modifier.size(128.dp, 14.dp)) {
        val r = 6.dp.toPx()
        val w = 3.dp.toPx()
        fun x(i: Float) = r + (size.width - 2 * r) * i / (count - 1).coerceAtLeast(1)
        fun part(from: Float, to: Float) = drawLine(line, Offset(from, center.y), Offset(to, center.y), w, StrokeCap.Round)
        if (columnsFrom > 0) {
            val gap = x(columnsFrom - 0.5f)
            part(x(0f), gap - 4.dp.toPx())
            part(gap + 4.dp.toPx(), x(count - 1f))
        } else part(x(0f), x(count - 1f))
        drawCircle(mark, r, Offset(x(at.toFloat()), center.y))
    }
}

/** ⚠ Needed beside the pinch: one hand, a screen reader or a switch cannot pinch. */
@Composable
private fun StepButton(hint: Int, step: (() -> Unit)?, icon: @Composable () -> Unit) = Surface(
    shape = RoundedCornerShape(Radius.control), color = Color.Transparent,
    border = BorderStroke(1.dp, MaterialTheme.studio.controlBorder), contentColor = MaterialTheme.studio.accentText,
) { HintIconButton(onClick = { step?.invoke() }, hint = stringResource(hint), enabled = step != null) { icon() } }

/** Two fingertips closing on a line of the page. */
@Composable
private fun PinchPicture() {
    val tip = MaterialTheme.colorScheme.primary
    val arrow = MaterialTheme.colorScheme.onSurface
    val line = MaterialTheme.studio.controlBorder
    Canvas(Modifier.size(84.dp, 76.dp)) {
        val w = 2.dp.toPx()
        val mid = center
        fun stroke(c: Color, a: Offset, b: Offset) = drawLine(c, a, b, w, StrokeCap.Round)
        stroke(line, Offset(0f, mid.y), Offset(size.width * 0.34f, mid.y))
        stroke(line, Offset(size.width * 0.66f, mid.y), Offset(size.width, mid.y))
        for (up in listOf(1f, -1f)) {
            val edge = mid.y - up * size.height / 2
            drawCircle(tip, 9.dp.toPx(), Offset(mid.x, edge + up * 9.dp.toPx()))
            val point = Offset(mid.x, mid.y - up * 5.dp.toPx())
            stroke(arrow, Offset(mid.x, edge + up * 21.dp.toPx()), point)
            stroke(arrow, point + Offset(-4.dp.toPx(), -up * 4.dp.toPx()), point)
            stroke(arrow, point + Offset(4.dp.toPx(), -up * 4.dp.toPx()), point)
        }
    }
}
