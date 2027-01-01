package com.abrah.nightmare.canvas

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.NoteTextStyle

/**
 * ⭐ What a node made, on its page: the run in progress on the output node ([RunFrame]), else the picture or looping
 * clip with its action row, and Animate portrait's driving clip.
 *
 * ⚠⚠ Its own function, NOT inline in [NodeInspectorBody] (1.6.207): that body is one method of ~17k dex
 * instructions and 328 registers, and R8 gave one register an object on one path and an int on another. ART on the
 * testers' phones and on an Android 14 emulator rejected the class at startup ("copy-cat1 ... type=Conflict"); the
 * S25's (Android 17) did not, and a dev build has no R8. Keep new page sections out of that body, and run
 * `tools/verify_dex.sh` on a release APK (HANDOFF §3b).
 */
@Composable
internal fun NodeResultPreview(
    node: com.abrah.nightmare.Node,
    preview: ImageBitmap?,
    cropSource: ImageBitmap?,
    maskSource: ImageBitmap?,
    beforeImage: ImageBitmap?,
    clip: List<ImageBitmap>?,
    hasClip: Boolean,
    /** ⭐ The 3D object this Output shows ([com.abrah.nightmare.three.isObjectFile]); [hasClip] is true with it. */
    objectFile: String? = null,
    runFrame: RunLogState?,
    runFrameAspect: Float,
    /** ⭐ An Output that shows a picture: its frame keeps the slider's room from the start, or the first look shrank it. */
    pictureOutput: Boolean,
    /** ⭐ [preview] is the picture forming ([isLiveFrame]): drawn inside the run frame. */
    previewLive: Boolean = false,
    faceNode: Boolean,
    drivingVideo: String?,
    onViewFullscreen: () -> Unit,
    onEditFace: () -> Unit,
    onSaveImage: (() -> Unit)?,
    onShareImage: () -> Unit,
    onSendImage: () -> Unit,
    onStarImage: (() -> Unit)?,
    favourite: Boolean,
    onDisabledAction: ((String) -> Unit)?,
    onKeepImage: (() -> Unit)?,
    kept: Boolean,
    onClearOutput: (() -> Unit)?,
    onDropEnlargement: (() -> Unit)?,
    onUpscale: (() -> Unit)?,
    upscaleDisabledReason: String?,
    onShowInfo: (() -> Unit)?,
    onOpenFlow: (() -> Unit)? = null,
    compareWith: CompareWith? = null,
    looks: LooksNav? = null,
    /** ⭐ What the bin's question says where it does not empty a node ([ChatResult]). */
    clearBody: String? = null,
) {
    // ⭐⭐⭐ **The icons, ABOVE the picture they act on** — the user's
    // call, 2026-09-22, and the same order the Received half uses.
    // ⚠ The SAME row the fullscreen viewer draws, in the same order,
    // with the same confirm on the bin (`docs/UI.md` §8.3).
    // ⭐ A Face edit node draws it UNDER its picture and without the bin (the user, 2026-10-21): the
    // picture is the page there, and Run makes it again.
    val actions: @Composable (Boolean) -> Unit = { resting -> if (onSaveImage != null) {
        // ⚠ Nine icons in the Chat's narrower panel do not fit one line at 320dp: the last goes under, never cut off.
        androidx.compose.foundation.layout.FlowRow(
            Modifier.layoutId(PagePart.ICONS),
            itemVerticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            PictureActions(
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                deleteTint = MaterialTheme.colorScheme.error,
                isClip = hasClip,
                isObject = objectFile != null,
                // ⭐⭐ With a Received picture above, this drops the
                // ENLARGEMENT and leaves that one as the node's output.
                // With no pair, it empties the node as it always did.
                onDelete = if (faceNode) null else if (beforeImage != null) onDropEnlargement else onClearOutput,
                deleteTitle = if (beforeImage != null) stringResource(R.string.inspector_drop_upscaled_title) else null,
                deleteBody = if (beforeImage != null) {
                    stringResource(R.string.inspector_drop_upscaled_body)
                } else clearBody,
                onKeep = onKeepImage,
                onDownload = { onSaveImage() },
                pictureKey = preview,
                onShare = { onShareImage() },
                onSendTo = { onSendImage() },
                onStar = onStarImage,
                kept = kept,
                favourite = favourite,
                onDisabledAction = onDisabledAction,
                starKeptTint = com.abrah.nightmare.ui.StarKept,
                starIdleTint = com.abrah.nightmare.ui.StarIdle,
                // ⚠⚠ Disabled while `auto upscale` is on — the user's
                // call: the node is already enlarging every render, so
                // a button offering to enlarge it again is offering
                // nothing.
                onUpscale = onUpscale,
                upscaleDisabledReason = upscaleDisabledReason,
                onInfo = onShowInfo,
                onOpenFlow = onOpenFlow,
                resting = resting,
            )
        }
    } }
    // ⭐⭐ While a Default view run goes, the output page shows the run where its picture will
    // be — the frame at the render's shape, log inside, no popup ([RunFrame], 2026-10-10).
    // ⭐ With a frame of the picture forming, the frame shows IT under a slim progress line ([OutputSlot.FORMING]).
    // ⭐ Enlarging: the icons and the arrows keep their places, dimmed (the save icon alone works, [PictureActions]), so pressing Upscale moves nothing (the user, 2026-12-22).
    // ⭐ Upright in two columns the picture stands beside the settings ([NodePagePolicy]). ⚠ Not a pair, one over the other.
    val spot = LocalResultSpot.current?.takeIf { beforeImage == null && node.type == "core.output" }
    val place = spot?.place
    val enlarging = looks?.upscaling == true && preview != null
    if (runFrame != null && node.type == "core.output") {
        if (enlarging) actions(true)
        RunFrame(
            runFrame,
            // ⭐ Enlarging the picture that is there: it stays in the frame, at its own shape, over the run's line.
            if (looks?.upscaling == true && preview != null) preview.width.toFloat() / preview.height.coerceAtLeast(1) else spot?.size?.let { (w, h) -> w.toFloat() / h } ?: runFrameAspect,
            Modifier.layoutId(PagePart.RESULT).fillMaxWidth().resultCap(place, pictureCap()).resultSides(place, both = pictureOutput),
            fullLogOnTap = false,
            forming = preview?.takeIf { outputSlot(true, previewLive || looks?.upscaling == true) == OutputSlot.FORMING },
            onPicture = onViewFullscreen.takeIf { enlarging },
            fraction = LocalRunShare.current,
            atWork = LocalRunAtWork.current ?: runFrame.now,
        )
        if (enlarging) looks?.let { Resting(Modifier.layoutId(PagePart.LOOKS)) { LooksRow(it) } }
    } else preview?.takeIf { cropSource == null && maskSource == null }?.let { still ->
        // ⭐ Only labelled when there is a "Received" picture above it to
        // read against — every other node with a preview still shows one
        // plain, unlabelled picture, exactly as before.
        if (beforeImage != null) {
            Text(
                stringResource(R.string.inspector_upscaled),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!faceNode) actions(false)
        // ⭐⭐ A clip loops here exactly as it does on the node.
        //
        // ⚠ Its OWN ticker rather than one shared with the canvas: the sheet
        // is a separate window over a canvas that may be scrolled away, and
        // a clock hoisted to the screen would keep the hidden one redrawing.
        // ⚠ Keyed on the clip, so opening a different node restarts it at
        // frame 0 instead of wherever the last one happened to be.
        var frame by remember(clip) { mutableIntStateOf(0) }
        val covered = com.abrah.nightmare.ui.LocalCovered.current
        LaunchedEffect(clip, covered) {
            if (clip == null || covered) return@LaunchedEffect
            var last = 0L
            while (true) {
                withFrameMillis { now ->
                    if (now - last >= 1000L / com.abrah.nightmare.ClipStore.FPS) {
                        last = now
                        frame++
                    }
                }
            }
        }
        val shown = clip?.let { f -> f[frame % f.size] } ?: still
        // ⭐⭐ Image and Output nodes get the FRAME (the user's call,
        // 2026-09-23: a 1dp outline, 12dp corners, hugging the picture —
        // node view only). ⚠ Every other node keeps the plain picture.
        // ⭐ The output with an input picture behind it: before and after on one divider ([ComparePicture]).
        // ⚠ …and any picture output: one with nothing to compare keeps the slider's room, so neither the first look nor a
        // step past the original moves the picture.
        if (objectFile != null) {
            com.abrah.nightmare.three.ObjectOnPage(
                objectFile, still, Modifier.layoutId(PagePart.RESULT).resultCap(place, pictureCap()).resultSides(place, both = false), onViewFullscreen,
            )
        } else if (pictureOutput && clip == null) {
            ComparePicture(
                after = shown,
                with = compareWith,
                contentDescription = stringResource(R.string.inspector_cd_node_image),
                box = Modifier.layoutId(PagePart.RESULT).resultCap(place, pictureCap()),
                onClick = onViewFullscreen,
                frameOf = looks?.takeIf { it.count > 1 }?.original ?: shown,
                place = place,
            )
        } else if (node.type == "core.image" || node.type == "core.output") {
            FramedPicture(
                bitmap = shown,
                contentDescription = stringResource(R.string.inspector_cd_node_image),
                box = Modifier.layoutId(PagePart.RESULT).resultCap(place, pictureCap()).resultSides(place, both = false),
                onClick = onViewFullscreen,
            )
        } else Image(
            bitmap = shown,
            contentDescription = stringResource(R.string.inspector_cd_node_image),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                // ⚠ Bounded by the WINDOW, not by a fixed 240dp. In
                // landscape the whole window is ~360dp tall, so a flat cap
                // is most of the screen -- and on a `crop` node this picture
                // sits UNDER the framing view, which has already taken half.
                // ⚠ A fixed box when there is a Received picture above to
                // match, a cap when this is the only picture — letterboxing
                // a lone wide render would waste half the sheet.
                .then(
                    if (beforeImage != null) Modifier.height(pictureCap(pair = true))
                    else Modifier.heightIn(max = pictureCap()),
                )
                .clip(RoundedCornerShape(10.dp))
                .clickable { if (faceNode) onEditFace() else onViewFullscreen() },
        )
        if (faceNode) actions(false)
        looks?.let { LooksRow(it, Modifier.layoutId(PagePart.LOOKS)) }
    }
    if (spot != null && runFrame == null && preview == null) EmptyFrame(spot)
    // ⭐ Animate portrait's page shows the driving clip PLAYING (the user, 2026-10-21: "similar to sampler of wan
    // fun", the input clip), above the seconds it reads.
    if (node.type == com.abrah.nightmare.portrait.AnimatePortraitNode.name) {
        Text(stringResource(R.string.animate_driver_title), style = MaterialTheme.typography.titleSmall)
        if (drivingVideo == null) {
            Text(stringResource(R.string.animate_driver_none), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            com.abrah.nightmare.ui.ClipPlayer(
                drivingVideo,
                Modifier.fillMaxWidth().height(pictureCap(pair = true)).clip(RoundedCornerShape(10.dp)),
                muted = true,
            )
        }
    }
}
