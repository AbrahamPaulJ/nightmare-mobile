package com.abrah.nightmare.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import kotlinx.coroutines.delay

/**
 * ⭐⭐ **Press and hold any icon and it says what it does; a normal tap shows nothing** (the user, 2026-12-22).
 *
 * Every icon button in the app is a [HintIconButton], [HintFilledIconButton] or [HintFilterChip], and anything else that is
 * only an icon calls [iconHint] and [IconHintBubble]. ⚠ Never Material's own: `IconHintTest` reads the source and fails on one.
 * [text] is also the screen reader's, so an icon inside has `contentDescription = null`.
 * ⚠ No button does anything else on a hold (the user, 2026-12-29: the sparkle's window behind one was found by nobody).
 */
@Stable
class IconHint(val text: String) {
    internal var held by mutableStateOf(false)
    internal var shown by mutableStateOf(false)
}

@Composable
fun rememberIconHint(text: String): IconHint = remember(text) { IconHint(text) }

/** ⚠ Goes BEFORE the clickable: it watches the finger first, and takes the release after a hold so that it presses nothing. */
fun Modifier.iconHint(hint: IconHint): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    semantics {
        contentDescription = hint.text
    }.pointerInput(hint) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // ⚠ A scroll or a drag that takes the finger ends the wait, as a lift does.
            val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                waitForUpOrCancellation(PointerEventPass.Initial); true
            }
            if (ended != null) return@awaitEachGesture
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            hint.held = true
            hint.shown = true
            try {
                do {
                    val e = awaitPointerEvent(PointerEventPass.Initial)
                    e.changes.forEach { it.consume() }
                } while (e.changes.any { it.pressed })
            } finally {
                hint.held = false
            }
        }
    }
}

/** ⭐ The bubble, over the icon so the finger does not cover it. ⚠ Called INSIDE the icon's own box: that is what it stands by. */
@Composable
fun IconHintBubble(hint: IconHint) {
    if (!hint.shown) return
    LaunchedEffect(hint.held) {
        if (!hint.held) { delay(HINT_STAYS_MS); hint.shown = false }
    }
    val margin = with(LocalDensity.current) { Space.s.roundToPx() }
    Popup(
        popupPositionProvider = remember(margin) { BesideAnchor(margin, overFirst = true) },
        onDismissRequest = { hint.shown = false },
    ) {
        BubbleSurface(Modifier.widthIn(max = 240.dp)) {
            Text(
                // ⭐ Shown as a sentence: many of these texts were written for a screen reader, in lower case.
                hint.text.replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = Space.m, vertical = Space.s),
            )
        }
    }
}

private const val HINT_STAYS_MS = 1_500L

/**
 * ⚠ Material puts a 48dp target INSIDE a button laid out smaller, so of two 24dp icons side by side the right one took the taps
 * on the left one's half (the run log's share and close, 2026-12-22). Here a button takes the taps on itself, and Compose
 * gives a tap beside it to the nearest one, up to the same 48dp. With no size of its own it is laid out 48dp, as before.
 */
@Composable
internal fun OwnTarget(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified, content = content)

/** ⚠ In a low field it is as high as the field ([FieldHeight]): the ✕ that comes with the first letter made the search box 4dp higher. */
@Composable
private fun Modifier.iconTarget(): Modifier {
    val least = LocalMinimumInteractiveComponentSize.current.takeIf { it == fieldHeight() } ?: 48.dp
    return sizeIn(minWidth = 48.dp, minHeight = least)
}

/** ⭐ THE icon button: Material's, plus its [hint]. The same parameters, so a call is a rename. ⚠ [shape] cuts the content too: a round one took ☰'s corner. */
@Composable
fun HintIconButton(
    onClick: () -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: IconButtonColors = IconButtonDefaults.iconButtonColors(),
    shape: Shape = IconButtonDefaults.standardShape,
    content: @Composable () -> Unit,
) {
    val h = rememberIconHint(hint)
    val m = modifier.iconTarget().iconHint(h)
    OwnTarget {
        if (LocalMaterial3.current) IconButton(onClick, IconButtonDefaults.shapes(shape = shape), m, enabled, colors) { content(); IconHintBubble(h) }
        else IconButton(onClick, m, enabled, colors, shape = shape) { content(); IconHintBubble(h) }
    }
}

/** ⭐ An icon button with the edge of the list button it stands beside ([browserTop]): the (i) of a family, Mr.J's refresh. */
@Composable
internal fun HintOutlinedIconButton(onClick: () -> Unit, hint: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) = HintIconButton(
    onClick, hint, modifier.border(1.dp, MaterialTheme.studio.controlBorder, RoundedCornerShape(Radius.card)),
    colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.studio.accentText), content = content,
)

@Composable
fun HintFilledIconButton(
    onClick: () -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = IconButtonDefaults.filledShape,
    colors: IconButtonColors = IconButtonDefaults.filledIconButtonColors(),
    content: @Composable () -> Unit,
) {
    val h = rememberIconHint(hint)
    val m = modifier.iconTarget().iconHint(h)
    OwnTarget {
        if (LocalMaterial3.current) FilledIconButton(onClick, IconButtonDefaults.shapes(shape = shape), m, enabled, colors) { content(); IconHintBubble(h) }
        // ⚠ The greyed-out fill by name, as [StudioButton]'s: material3 1.5 made it fainter.
        else FilledIconButton(onClick, m, enabled, shape, colors.copy(disabledContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f))) { content(); IconHintBubble(h) }
    }
}

/** ⭐ A tool chip whose label is only an icon (the mask, object and drawing tools). */
@Composable
fun HintFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    hint: String,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = FilterChipDefaults.shape,
) {
    val h = rememberIconHint(hint)
    // ⚠ As tall as the chip: the bubble stands over this row, and since material3 1.5 a chip's label is only as tall as its icon.
    val body = @Composable {
        Row(Modifier.heightIn(min = FilterChipDefaults.Height), verticalAlignment = Alignment.CenterVertically) { label(); IconHintBubble(h) }
    }
    StudioFilterChip(selected, onClick, label = body, modifier = modifier.iconHint(h), enabled = enabled, shape = shape)
}
