package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.HintIconButton
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.layout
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
)

internal fun looksNav(looks: PostLooks, nodeId: String, imageFor: (String) -> ImageBitmap?): LooksNav? {
    val l = looks.of(nodeId) ?: return null
    return LooksNav(
        l.at, l.items.size, { looks.back(nodeId) }, { looks.forward(nodeId) },
        upscaling = looks.upscalingNode == nodeId, original = imageFor(l.original.imageId),
        sizeRoom = if (l.items.size < 2) 0 else l.items.maxOf { "${it.width}x${it.height}".length },
    )
}

/**
 * ⭐⭐ The arrows never move the page (the user, 2026-12-22: "dont force scroll to different point"). A look has its own
 * switches, so its page can be shorter, and a page scrolled near its end was pulled up by that. From a step on the page
 * stays at least as long as what is on the screen needs. ⚠ Decided while measuring: a frame later the pull has happened.
 */
@Composable
internal fun Modifier.staysWhileStepping(scroll: androidx.compose.foundation.ScrollState, nodeId: String, at: Int?): Modifier {
    val held = remember(nodeId) { intArrayOf(at ?: -1, 0) }
    return layout { measurable, constraints ->
        val step = at ?: -1
        if (step != held[0]) {
            held[1] = if (step < 0) 0 else androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { scroll.value + scroll.viewportSize }
            held[0] = step
        }
        val p = measurable.measure(constraints)
        layout(p.width, maxOf(p.height, held[1])) { p.place(0, 0) }
    }
}

/**
 * ⭐⭐ Back and forward through the looks tried on this picture (the user, 2026-12-22), centred under it. ⚠ Never ON it: a
 * control over the picture hides pixels being judged. Not drawn until there is a second look.
 */
@Composable
internal fun LooksRow(nav: LooksNav) {
    if (nav.count < 2) return
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        HintIconButton(onClick = nav.onBack, hint = stringResource(R.string.cd_look_back), enabled = nav.at > 0) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null)
        }
        Text(
            "${nav.at + 1} / ${nav.count}", style = metaValueStyle(), textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.widthIn(min = 56.dp),
        )
        HintIconButton(onClick = nav.onForward, hint = stringResource(R.string.cd_look_forward), enabled = nav.at < nav.count - 1) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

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
