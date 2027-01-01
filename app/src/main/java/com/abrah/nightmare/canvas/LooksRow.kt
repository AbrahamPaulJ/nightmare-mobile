package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.HintIconButton
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.PostLooks
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.metaValueStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** ⭐ What an Output's page needs of its looks ([com.abrah.nightmare.Looks]): where it stands, and the two steps. */
internal class LooksNav(
    val at: Int,
    val count: Int,
    val onBack: () -> Unit = {},
    val onForward: () -> Unit = {},
    /** ⭐ This output's picture is being enlarged: it stays in the frame, under the run's line. */
    val upscaling: Boolean = false,
    val original: ImageBitmap? = null,
    /** ⭐ The longest size among the looks, in letters: the size pill keeps that width, so a step moves nothing. */
    val sizeRoom: Int = 0,
    /** ⭐ Counts the switches that changed the picture ([PostLooks.asked]): each brings the page to it. */
    val asked: Int = 0,
    /** ⭐ "Upscale now" ([PostLooks.enlarge]); null while this picture cannot be enlarged. */
    val onEnlarge: (() -> Unit)? = null,
    /** ⭐ The smallest there is of this picture is an enlarged one ([PostLooks.staysEnlarged]): Upscale off cannot undo that. */
    val staysEnlarged: Boolean = false,
) {
    /**
     * ⭐ An edge tap in the fullscreen viewer: the arrow of that side (-1 back, 1 forward; Abraham, 2026-12-28). ⚠ Nothing at the first and
     * the last look, nor while one is being enlarged: the arrows rest then too, and a step would stop it.
     */
    fun step(side: Int) {
        if (upscaling) return
        if (side < 0 && at > 0) onBack() else if (side > 0 && at < count - 1) onForward()
    }
}

internal fun looksNav(looks: PostLooks, nodeId: String, imageFor: (String) -> ImageBitmap?): LooksNav? {
    val l = looks.of(nodeId) ?: return null
    return LooksNav(
        l.at, l.items.size, { looks.back(nodeId) }, { looks.forward(nodeId) },
        upscaling = looks.upscalingNode == nodeId, original = imageFor(l.original.imageId),
        sizeRoom = if (l.items.size < 2) 0 else l.items.maxOf { "${it.width}x${it.height}".length },
        asked = looks.asked[nodeId] ?: 0,
        onEnlarge = if (looks.canEnlarge(nodeId)) {{ looks.enlarge(nodeId) }} else null,
        staysEnlarged = looks.staysEnlarged(nodeId),
    )
}

/**
 * ⭐⭐ The arrows never move the page (the user, 2026-12-22: "dont force scroll to different point"). ⭐ A switch that
 * changes the picture does ([asked]): the page glides to it, so it is seen to happen. A page scrolled near its end is pulled when it gets shorter (a look has its own switches) or its window taller
 * (the run bar folds its line away while it enlarges). From each [step] on, the page stays as long as what is on the
 * screen needs. ⚠ Decided while measuring, in ONE chain with the scroll: a frame later the pull has happened.
 */
@Composable
internal fun Modifier.verticalScrollThatStays(scroll: androidx.compose.foundation.ScrollState, nodeId: String, step: Any?, asked: Int = 0): Modifier {
    val seen = remember(nodeId) { intArrayOf(asked) }
    androidx.compose.runtime.LaunchedEffect(nodeId, asked) {
        // ⚠ Only a change while the page is open: opening it is not one.
        if (asked != seen[0]) { seen[0] = asked; scroll.animateScrollTo(0) }
    }
    val held = remember(nodeId) { HeldPage(step) }
    return layout { measurable, constraints ->
        held.window = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
        val p = measurable.measure(constraints)
        layout(p.width, p.height) { p.place(0, 0) }
    }.verticalScroll(scroll).layout { measurable, constraints ->
        if (step != held.step) {
            held.step = step
            held.at = if (step == null) -1 else androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { scroll.value }
        }
        val p = measurable.measure(constraints)
        layout(p.width, if (held.at < 0) p.height else maxOf(p.height, held.at + held.window)) { p.place(0, 0) }
    }
}

private class HeldPage(var step: Any?, var at: Int = -1, var window: Int = 0)

/** ⭐ [content] in its place but not to be used: dimmed, no touches, nothing to read out. While a picture enlarges. */
@Composable
internal fun Resting(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier) {
        Box(Modifier.alpha(0.38f).clearAndSetSemantics {}) { content() }
        Box(Modifier.matchParentSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } })
    }
}

/**
 * ⭐⭐ Back and forward through the looks tried on this picture (the user, 2026-12-22), centred under it. ⚠ Never ON it: a
 * control over the picture hides pixels being judged. ⭐ Until there is a second look only its room is there: the first one
 * moves nothing.
 */
@Composable
internal fun LooksRow(nav: LooksNav, modifier: Modifier = Modifier) {
    if (nav.count < 2) { androidx.compose.foundation.layout.Spacer(modifier.height(48.dp)); return }
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        HintIconButton(onClick = nav.onBack, hint = stringResource(R.string.cd_look_back), enabled = nav.at > 0) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null)
        }
        Text(
            lookCount(nav), style = metaValueStyle(), textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.widthIn(min = 56.dp),
        )
        HintIconButton(onClick = nav.onForward, hint = stringResource(R.string.cd_look_forward), enabled = nav.at < nav.count - 1) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

/** ⭐ "1 / 3" in the fullscreen viewer (Abraham, 2026-12-30). No arrows: the edges step there ([LooksNav.step]). */
@Composable
internal fun LookCountPill(nav: LooksNav) = com.abrah.nightmare.ui.MetaPill(onPicture = true) {
    Text(lookCount(nav), Modifier.padding(end = 8.dp).testTag("viewer-look"), style = metaValueStyle())
}

private fun lookCount(nav: LooksNav) = "${nav.at + 1} / ${nav.count}"

/** ⚠ The longest edge the colours are tried on while a slider moves: a 4096 px picture takes seconds. */
private const val PREVIEW_EDGE = 384

/** ⭐ [original] with [params]' colour steps, following the sliders. The picture itself changes when the window closes. */
@Composable
internal fun ColourPreview(original: ImageBitmap, params: Map<String, String>) {
    val now by rememberUpdatedState(params)
    val small = remember(original) {
        val b = original.asAndroidBitmap()
        val k = PREVIEW_EDGE.toFloat() / maxOf(b.width, b.height)
        if (k >= 1f) b
        else Bitmap.createScaledBitmap(b, (b.width * k).roundToInt().coerceAtLeast(1), (b.height * k).roundToInt().coerceAtLeast(1), true)
    }
    var shown by remember(original) { mutableStateOf(small.asImageBitmap()) }
    LaunchedEffect(small) {
        snapshotFlow { now }.collectLatest { p ->
            shown = withContext(pictureDispatcher) { MediaOutputNode.coloured(small, p + (MediaOutputNode.ADJUST to "true")) ?: small }.asImageBitmap()
        }
    }
    FramedPicture(
        shown, stringResource(R.string.inspector_cd_node_image),
        Modifier.heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.22f).dp), onClick = {},
    )
}
