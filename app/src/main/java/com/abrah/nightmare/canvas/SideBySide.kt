package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.ui.shortWindow
import kotlin.math.roundToInt

private const val FRAME = "side-by-side-frame"

/** ⭐ The picture of a [SideBySide], on a DIRECT child of it. Upright it does nothing. */
internal fun Modifier.sideFrame(): Modifier = layoutId(FRAME)

/** How high a picture may be inside a [SideBySide] held sideways; null everywhere else. */
private val LocalSideCap = compositionLocalOf<Dp?> { null }

/** How much of a [SideRoom]'s list is seen at once, in px; 0 until it was laid out, null outside one. */
private val LocalSideRoom = compositionLocalOf<Int?> { null }

/**
 * ⭐⭐ Round the scrolling list a [SideBySide] stands in, which puts [list]'s modifier just before its `verticalScroll`: the picture is never higher
 * than what is seen of the list. ⚠ [SideBySide]'s `chrome` is a number, and it knew neither the status bar nor the gesture zone: the picture's
 * bottom lay under the edge.
 */
@Composable
internal fun SideRoom(list: @Composable (Modifier) -> Unit) {
    var room by remember { mutableIntStateOf(0) }
    CompositionLocalProvider(LocalSideRoom provides room) { list(Modifier.onSizeChanged { room = it.height }) }
}

/** ⭐ How far a zoomed picture is moved, in a frame that became another size (the phone turned): the same part of it stays in the middle. */
internal fun Offset.inFrame(was: Float, now: Float): Offset = if (was > 0f && now > 0f) this * (now / was) else this

/** ⭐ The height an editor's picture may take: [HEIGHT_SHARE] of the window, or a [SideBySide]'s whole height. */
@Composable
internal fun editorCap(): Dp =
    LocalSideCap.current ?: (LocalConfiguration.current.screenHeightDp.dp * HEIGHT_SHARE).coerceAtLeast(MIN_FRAME)

/**
 * ⭐⭐ **An editor on a phone held sideways: the picture left, everything else beside it on the right** (the user,
 * 2026-12-29: "we shouldnt obstruct the frame ... limit it sideways"). Upright it is the column it always was.
 *
 * The [content] is one list, tools over the picture and sliders under it, and only the child marked [sideFrame] goes left.
 * ⚠ Where the right side is taller than the window it scrolls with its sheet, and the picture stays in view beside it.
 *
 * @param stacked false: upright the children go straight into the caller's own column.
 * @param chrome what the window keeps above and below the picture; inside a [SideRoom] it is also measured.
 */
@Composable
internal fun SideBySide(
    spacing: Dp,
    modifier: Modifier = Modifier,
    stacked: Boolean = true,
    chrome: Dp = 136.dp,
    /** ⚠ False where there may be no picture: an empty layout is still a row of the column round it, with its gap. */
    split: Boolean = true,
    content: @Composable () -> Unit,
) {
    // ⚠ The same content moved from one layout to the other as the phone is turned, not built anew: the zoom and an open choice were lost.
    val now by rememberUpdatedState(content)
    val kept = remember { movableContentOf { now() } }
    if (!split || !shortWindow()) {
        if (stacked) Column(modifier, verticalArrangement = Arrangement.spacedBy(spacing)) { kept() } else kept()
        return
    }
    // How much of the layout has scrolled away above: the picture is moved down by it.
    var gone by remember { mutableIntStateOf(0) }
    val seen = LocalSideRoom.current?.takeIf { it > 0 }?.let { with(LocalDensity.current) { it.toDp() } }
    val cap = (LocalConfiguration.current.screenHeightDp.dp - chrome).let { if (seen != null) minOf(it, seen) else it }.coerceAtLeast(MIN_FRAME)
    CompositionLocalProvider(LocalSideCap provides cap) {
        Layout(
            kept,
            modifier.onGloballyPositioned { gone = (it.boundsInWindow().top - it.positionInWindow().y).roundToInt().coerceAtLeast(0) },
        ) { all, c ->
            val gap = 16.dp.roundToPx()
            val space = spacing.roundToPx()
            val side = (c.maxWidth * 2 / 5).coerceIn(minOf(272.dp.roundToPx(), c.maxWidth / 2), 320.dp.roundToPx())
            val loose = c.copy(minWidth = 0, minHeight = 0)
            val frame = all.filter { it.layoutId == FRAME }.map { it.measure(loose.copy(maxWidth = (c.maxWidth - side - gap).coerceAtLeast(0))) }
            val rest = all.filter { it.layoutId != FRAME }.map { it.measure(loose.copy(maxWidth = side)) }.filter { it.height > 0 }
            val restH = rest.sumOf { it.height } + space * (rest.size - 1).coerceAtLeast(0)
            val frameH = frame.maxOfOrNull { it.height } ?: 0
            val h = maxOf(restH, frameH)
            layout(c.maxWidth, h) {
                frame.forEach { it.place(0, gone.coerceAtMost(h - frameH)) }
                var y = 0
                rest.forEach { it.place(c.maxWidth - side, y); y += it.height + space }
            }
        }
    }
}
