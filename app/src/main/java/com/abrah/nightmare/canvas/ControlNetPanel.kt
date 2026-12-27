package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.abrah.nightmare.AddObjects
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.R
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.SwapInputs
import com.abrah.nightmare.ui.ErrorNotice
import com.abrah.nightmare.ui.NoteTextStyle

/**
 * ⭐ The node's photo as its base will see it ([SwapInputs.framedPhoto]) — the
 * layer a ControlNet or IP-Adapter picture is cropped over. Null with no photo.
 */
@Composable
internal fun rememberFramedPhoto(node: Node, type: NodeType?, photo: ImageBitmap?): ImageBitmap? {
    val live = com.abrah.nightmare.applyDefaults(type?.widgets.orEmpty(), node)
    val frame = SdSampler.swapFrame(node.type, live)
    val aspect = SdSampler.swapAspect(node, live)
    return rememberOffMain(node.id, "framed photo", photo, frame, aspect, keep = true) {
        photo?.let { SwapInputs.framedPhoto(it.asAndroidBitmap(), frame, aspect).asImageBitmap() }
    }
}

/**
 * ⭐⭐ Crop a ControlNet / IP-Adapter picture — the SAME [CropEditor] as every
 * other crop window (`docs/UI.md` §8.8), over the framed photo when there is one
 * so the two can be lined up.
 *
 * ⭐⭐ The RENDER's shape ([SdSampler.swapAspect]) and the inpaint crop's √2
 * zoom-out (the user's call, 2026-10-08) — [com.abrah.nightmare.PadRule.PAD]:
 * the bars are real pixels, black, as the hint and the reference send them.
 * ⚠ An untouched region (the whole picture) opens as the whole picture fitted
 * in that shape ([wholePhotoFraming]) — what the run reads for it.
 */
@Composable
internal fun PictureCrop(
    source: ImageBitmap,
    rect: CropRect,
    onChange: (CropRect) -> Unit,
    underlay: ImageBitmap?,
    aspect: Float,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CropEditor(
            source = source,
            rect = pictureRegion(rect, source.width, source.height, aspect),
            onChange = onChange,
            interactive = true,
            outW = 0,
            aspect = aspect,
            pad = null,
            rule = com.abrah.nightmare.PadRule.PAD,
            underlay = underlay,
        )
        Text(
            stringResource(if (underlay != null) R.string.crop_over_photo else R.string.crop_gestures),
            style = NoteTextStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** ⭐ A ControlNet / IP-Adapter region as framed: the untouched whole picture is the picture fitted in [aspect]. */
internal fun pictureRegion(rect: CropRect, srcW: Int, srcH: Int, aspect: Float): CropRect =
    if (rect == CropRect.WHOLE) wholePhotoFraming(srcW, srcH, aspect, com.abrah.nightmare.PadRule.PAD) else rect

/**
 * ⭐ A Models, Tools download as a panel offers it. ⚠ One object, not three parameters: every parameter of the node page's body
 * costs registers, and R8 wrote code older Android refuses once it had too many (1.6.483).
 */
class ToolHandle(val row: com.abrah.nightmare.ui.ToolRow?, val onInstall: () -> Unit, val onDelete: () -> Unit)

/** ⭐ What a ControlNet's card says it is for, by its id ([com.abrah.nightmare.ControlNetCatalog.idFor]): one answer, for the node's tab and for Models. */
internal fun controlNetAbout(id: String): Int = when {
    id == com.abrah.nightmare.AnimaControl.ID -> R.string.cn_about_anima
    // ⚠ Below v79: leaves out cn_about_sdxl's Illustrious claim; a phone with no NPU room is told after the run (`npuSpaceRefused`, review strings-2).
    "sdxl_" in id && com.abrah.nightmare.DeviceProbe.caps().let { it.known && it.arch < 79 } -> R.string.cn_about_sdxl_v75
    "sdxl_" in id -> R.string.cn_about_sdxl
    else -> R.string.cn_about
}

/** What the ControlNet tile shows: the hint, or which estimator it is waiting for. */
internal class ControlHint(val bitmap: ImageBitmap?, val missing: String?)

/**
 * ⭐⭐ The hint an SD 1.5 Swap node's ControlNet will see, made by the SAME
 * [SwapInputs.hint] the sampler sends, off the main thread: the `control` wire's
 * picture, else the one picked on the node, else the node's own [photo] — cut by
 * the node's crop window whenever a photo is wired ([SdSampler.swapFrame]).
 * ⚠ Keyed on the frame, so moving the crop redraws it — once the crop has been
 * still for 500 ms, one estimate at a time, and kept across opens
 * ([rememberOffMain]): depth costs ~2 s alone, and per-pixel runs stacked eight
 * deep (a tester's log, 2026-10-13). Null with ControlNet at
 * `none` or no picture.
 */
@Composable
internal fun rememberControlHint(
    node: Node,
    type: NodeType?,
    wired: ImageBitmap?,
    photo: ImageBitmap?,
    poseInstalled: Boolean,
    depthInstalled: Boolean,
    wholeBodyReady: Boolean = false,
): ControlHint? {
    val ctx = LocalContext.current
    val live = com.abrah.nightmare.applyDefaults(type?.widgets.orEmpty(), node)
    val cn = live[SdSampler.CONTROLNET].orEmpty().ifBlank { SwapInputs.NONE }
    val uri = live[SdSampler.CONTROL_IMAGE].orEmpty()
    val detector = live[SdSampler.POSE_DETECTOR].orEmpty()
    // ⚠ The run's own rule ([SdSampler.controlIsPhoto]): the photo follows the
    // node's frame, any other picture its own crop ([SdSampler.CTL_X]).
    val fromPhoto = SdSampler.controlIsPhoto(node)
    val frame = if (photo != null && fromPhoto) SdSampler.swapFrame(node.type, live) else null
    val region = listOf(SdSampler.CTL_X, SdSampler.CTL_Y, SdSampler.CTL_W, SdSampler.CTL_H).map { live[it] }
    val aspect = SdSampler.swapAspect(node, live)
    return rememberOffMain(node.id, "control hint", cn, uri, wired, photo, frame, region, aspect, poseInstalled, depthInstalled, detector, wholeBodyReady, keep = true, settleMs = 500,
        // ⭐ A tester, 2026-10-13: the estimate started the moment a photo was added, and a drag
        // released then regrabbed waited behind it. Now it waits for the crop too, and a moved
        // crop stops the running estimate ([com.abrah.nightmare.pose.DepthEstimator.cancel]).
        settleFirst = true, onCancel = { t -> com.abrah.nightmare.pose.DepthEstimator.cancel(t); com.abrah.nightmare.pose.WholeBodyPose.cancel(t) }) {
        if (cn == SwapInputs.NONE) return@rememberOffMain null
        val picked = if (wired == null) uri.takeIf { it.isNotBlank() }?.let { AddObjects.load(ctx, it) } else null
        val made = SdSampler.controlHintFor(ctx, node, live, wired?.asAndroidBitmap(), photo?.asAndroidBitmap(), picked)
            ?: return@rememberOffMain null
        ControlHint(made.bitmap?.asImageBitmap(), made.missing)
    }
}

/**
 * ⭐⭐ SD 1.5 Swap's **ControlNet** tab — one of the node's picture tiles
 * (`docs/UI.md` §8.12), because the control picture is a picture on the node.
 *
 * Type ([Chooser]), strength ([SliderRow]), where the picture comes from (the
 * `control` wire, a picked picture, or the node's own photo), and the hint
 * itself — canny's edges, the detected skeleton, or the depth map as sent —
 * so a person sees what the ControlNet will read. The pose detector's download
 * is offered HERE when a photo needs it ([com.abrah.nightmare.ui.ToolCard],
 * `docs/UI.md` §8.1). The user's design, 2026-09-29.
 */
@Composable
internal fun ControlNetPanel(
    node: Node,
    type: NodeType?,
    /** The picture wired into `control`, if any. */
    wired: ImageBitmap?,
    /** The node's own photo (the `image` wire), if any — the default control picture. */
    photo: ImageBitmap?,
    hint: ControlHint?,
    poseRow: com.abrah.nightmare.ui.ToolRow? = null,
    busy: Boolean = false,
    onInstallPose: (() -> Unit)? = null,
    onCancelPose: (() -> Unit)? = null,
    onDeletePose: (() -> Unit)? = null,
    /** ⭐ DWPose, for the hands and face ([SwapInputs.POSE_WHOLE]). */
    wholeBody: ToolHandle? = null,
    depthRow: com.abrah.nightmare.ui.ToolRow? = null,
    onInstallDepth: (() -> Unit)? = null,
    onDeleteDepth: (() -> Unit)? = null,
    cnRows: Map<String, com.abrah.nightmare.ui.ToolRow> = emptyMap(),
    onInstallControlNet: ((String) -> Unit)? = null,
    onDeleteControlNet: ((String) -> Unit)? = null,
    /** ⚠ One write per crop gesture — four separate ones crashed a drag (`CropEditor`). */
    onSetParams: (Map<String, String>) -> Unit = {},
    onSetParam: (String, String) -> Unit,
) {
    val ctx = LocalContext.current
    val live = com.abrah.nightmare.applyDefaults(type?.widgets.orEmpty(), node)
    val cn = live[SdSampler.CONTROLNET].orEmpty().ifBlank { SwapInputs.NONE }
    val uri = live[SdSampler.CONTROL_IMAGE].orEmpty()
    // ⭐ A pick lands in the wired image node, or a new one (`SwapWiring.kt`).
    val pick = rememberImagePick { onSetParam(SdSampler.CONTROL_IMAGE, it) }
    val fromPhoto = SdSampler.controlIsPhoto(node)
    val family = (type as? SdSampler)?.family
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var cropping by androidx.compose.runtime.saveable.rememberSaveable(node.id) {
        androidx.compose.runtime.mutableStateOf(false)
    }
    // ⚠⚠ NOT `verticalScroll`: the popup body already scrolls its panel, and a
    // scrolling column inside it crashes the tab on open (the golden caught it).
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Chooser(
            label = stringResource(R.string.cn_label),
            hint = stringResource(if (SwapInputs.CANNY in SwapInputs.typesFor(family)) R.string.cn_hint else R.string.cn_hint_anima),
            options = SwapInputs.typesFor(family),
            current = cn,
            onPick = { onSetParam(SdSampler.CONTROLNET, it) },
        )
        if (cn == SwapInputs.NONE) return@Column
        // ⭐ The ControlNet itself: downloaded HERE when missing (`docs/UI.md` §8.1),
        // or said plainly when no build exists for this phone's chip.
        // ⭐ SDXL Swap's own ControlNet (`sdxl_<type>`), SD 1.5's by its bare type.
        val cnId = com.abrah.nightmare.ControlNetCatalog.idFor(family, cn)
        val cnRow = cnRows[cnId]
        if (cnRow == null) {
            // ⚠ A file already on disk (a 370 MB canny fetched before GitHub #168's gate) is no reason to stay silent:
            // when the catalogue has no build for this chip the run refuses it, so say so here too.
            if (!SwapInputs.controlnetFile(ctx, cnId).isFile ||
                com.abrah.nightmare.ControlNetCatalog.buildFor(cnId) == null
            ) {
                ErrorNotice(stringResource(R.string.cn_not_for_chip, cn))
            }
        } else if (!cnRow.installed || cnRow.progress != null) {
            ErrorNotice(stringResource(R.string.cn_not_installed, cn))
            com.abrah.nightmare.ui.ToolCard(
                row = cnRow,
                busy = busy,
                onInstall = { onInstallControlNet?.invoke(cnId) },
                onCancel = { onCancelPose?.invoke() },
                detail = stringResource(controlNetAbout(cnId)),
                onDelete = { onDeleteControlNet?.invoke(cnId) },
            )
        }
        // ⭐ Ready figures, the same eight for every model. The skeleton is drawn at the hint's own size, so it goes in pixel for pixel.
        val saveFailed = stringResource(R.string.save_failed)
        if (cn == SwapInputs.OPENPOSE) ReadyPoseRow { pose ->
            val aspect = SdSampler.swapAspect(node, live)
            val (w, h) = SwapInputs.aspectBox(if (family == com.abrah.nightmare.Family.SD15_SWAP) SwapInputs.SIZE else 1024, aspect)
            scope.launch {
                val made = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { readyPosePicture(ctx, pose, w, h) } }
                made.onSuccess {
                    cropping = false
                    // ⚠ The whole figure: the crop of the picture before it is not this one's.
                    onSetParams(CropRect.WHOLE.asCtlParams().toMap())
                    onSetParam(SdSampler.CONTROL_IMAGE, it)
                }.onFailure { android.widget.Toast.makeText(ctx, saveFailed.format(it.message), android.widget.Toast.LENGTH_SHORT).show() }
            }
        }
        // ⭐ What reads the pose out of a photo (GitHub #214): the labels say what each one reads.
        val whole = cn == SwapInputs.OPENPOSE && live[SdSampler.POSE_DETECTOR] == SwapInputs.POSE_WHOLE
        if (cn == SwapInputs.OPENPOSE && type?.widgets?.any { it.name == SdSampler.POSE_DETECTOR } == true) {
            val body = stringResource(R.string.cn_pose_body)
            val wholeLabel = stringResource(R.string.cn_pose_whole)
            Chooser(
                label = stringResource(R.string.cn_pose_from_photo),
                hint = stringResource(R.string.cn_pose_hint),
                options = listOf(body, wholeLabel),
                current = if (whole) wholeLabel else body,
                onPick = { onSetParam(SdSampler.POSE_DETECTOR, if (it == wholeLabel) SwapInputs.POSE_WHOLE else SwapInputs.POSE_BODY) },
            )
        }
        type?.widgets?.firstOrNull { it.name == SdSampler.CONTROL_STRENGTH }?.let { w ->
            SliderRow(
                widget = w,
                current = live[w.name].orEmpty(),
                onSet = { onSetParam(w.name, it) },
            )
        }
        when {
            wired != null -> Text(
                stringResource(R.string.cn_from_wire),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            uri.isBlank() && photo != null -> Text(
                stringResource(R.string.cn_from_photo),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // ⭐⭐ Always offered, wired or not (2026-10-01): Replace writes into the
        // wired picture node — or a new one, when the wire is the node's own
        // photo — and Clear unwires it. Crop is the picture's own region, for
        // any picture that is not the photo.
        val own = (wired != null && !fromPhoto) || uri.isNotBlank()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // ⚠ Destructive first, primary last (`docs/UI.md` §8.1).
            if (own) {
                StudioOutlinedButton(onClick = { onSetParam(SdSampler.CONTROL_IMAGE, ""); cropping = false }) {
                    Text(stringResource(R.string.cn_clear))
                }
            }
            if (wired != null && !fromPhoto) {
                StudioOutlinedButton(onClick = { cropping = !cropping }) {
                    Text(stringResource(if (cropping) R.string.crop_done else R.string.crop))
                }
            }
            StudioButton(onClick = pick) {
                Text(stringResource(if (!own) R.string.cn_pick else R.string.cn_replace))
            }
        }
        if (cropping && wired != null && !fromPhoto) {
            PictureCrop(
                source = wired,
                rect = ctlCropRectOf(node),
                onChange = { r -> onSetParams(r.asCtlParams().toMap()) },
                underlay = rememberFramedPhoto(node, type, photo),
                aspect = SdSampler.swapAspect(node, live),
            )
        }
        // ⭐ The estimator this photo needs, offered HERE — the pose detector for
        // openpose, the depth estimator for depth. Also while one downloads, so
        // the progress stays in view.
        val depthKind = cn == SwapInputs.DEPTH
        val toolRow = when {
            depthKind -> depthRow
            whole -> wholeBody?.row
            else -> poseRow
        }
        if ((cn == SwapInputs.OPENPOSE || depthKind) &&
            (hint?.missing == (if (whole) SwapInputs.POSE_WHOLE else cn) || toolRow?.progress != null)
        ) {
            ErrorNotice(stringResource(if (depthKind) R.string.cn_depth_missing else if (whole) R.string.cn_whole_missing else R.string.cn_pose_missing))
            toolRow?.let { row ->
                com.abrah.nightmare.ui.ToolCard(
                    row = row,
                    busy = busy,
                    onInstall = { (if (depthKind) onInstallDepth else if (whole) wholeBody?.onInstall else onInstallPose)?.invoke() },
                    onCancel = { onCancelPose?.invoke() },
                    detail = stringResource(if (depthKind) R.string.depth_about else if (whole) R.string.whole_body_about else R.string.pose_about),
                    onDelete = { (if (depthKind) onDeleteDepth else if (whole) wholeBody?.onDelete else onDeletePose)?.invoke() },
                )
            }
        }
        val shown = hint?.bitmap
        if (shown != null) {
            Text(stringResource(R.string.cn_sees), style = MaterialTheme.typography.titleSmall)
            // ⭐ ⬇ Save the map itself — a canny / depth / pose picture is worth
            // keeping and loading back into an image node (asked for 2026-10-05).
            // The SAME `PictureActions` every picture's row is (`docs/UI.md` §8.3),
            // with only the download offered, and ABOVE the picture (§8.18).
            val savedMsg = stringResource(R.string.cn_saved)
            val failedMsg = stringResource(R.string.cn_save_failed)
            Row {
                PictureActions(
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    deleteTint = MaterialTheme.colorScheme.error,
                    isClip = false,
                    onDelete = null,
                    onKeep = null,
                    onDownload = {
                        scope.launch {
                            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                runCatching {
                                    com.abrah.nightmare.ImageSaver.saveBitmap(
                                        ctx, shown.asAndroidBitmap(),
                                        "nightmare-control-$cn-" + System.currentTimeMillis(),
                                    )
                                }
                            }
                            android.widget.Toast.makeText(
                                ctx,
                                ok.fold({ savedMsg }, { failedMsg + " " + it.message }),
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    onShare = null,
                    onStar = null,
                    kept = false,
                    favourite = false,
                    starKeptTint = MaterialTheme.colorScheme.primary,
                    starIdleTint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Image(
                bitmap = shown,
                contentDescription = stringResource(R.string.cn_sees),
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(shown.width.toFloat() / shown.height)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
        } else if (wired == null && uri.isBlank() && photo == null) {
            Text(
                stringResource(
                    when (cn) {
                        SwapInputs.CANNY -> R.string.cn_no_picture_photo
                        SwapInputs.OPENPOSE -> R.string.cn_no_picture_pose
                        SwapInputs.DEPTH -> R.string.cn_no_picture_depth
                        else -> R.string.cn_no_picture_hint
                    },
                ),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
