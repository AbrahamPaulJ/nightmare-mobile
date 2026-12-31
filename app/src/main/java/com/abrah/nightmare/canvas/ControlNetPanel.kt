package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.StudioButton
import com.abrah.nightmare.ui.StudioOutlinedButton
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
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
 * ⚠ An untouched region (the whole picture) opens as what the run reads for it ([pictureRegion]).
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

/**
 * ⭐ A ControlNet picture's region as framed: an untouched one fills the render's shape with its middle, no bars (the user, 2026-12-28:
 * the black bars of a fitted one went to the ControlNet as "nothing here").
 */
internal fun pictureRegion(rect: CropRect, srcW: Int, srcH: Int, aspect: Float): CropRect =
    if (rect == CropRect.WHOLE) wholePhotoFraming(srcW, srcH, aspect, com.abrah.nightmare.PadRule.NEVER) else rect

/**
 * ⭐ What IP-Adapter reads of its picture: a square, with no bars. Untouched, that is the middle of a wide picture and the TOP of a
 * tall one, where the head is: the middle square of a 9:16 portrait drops its first 22%, the face with it.
 */
internal fun referenceRegion(rect: CropRect, srcW: Int, srcH: Int): CropRect =
    if (rect != CropRect.WHOLE) rect else wholePhotoFraming(srcW, srcH, 1f, com.abrah.nightmare.PadRule.NEVER).copy(y = 0f)

/** …and the shape its crop window keeps: that square, or the render's shape a crop saved before 1.6.489 has. */
internal fun referenceAspect(rect: CropRect, srcW: Int, srcH: Int): Float {
    if (rect == CropRect.WHOLE || rect.h <= 0f || srcH <= 0) return 1f
    val a = rect.w * srcW / (rect.h * srcH)
    // ⚠ The stored numbers are rounded, so a square one is not exactly 1.
    return if (a in 0.98f..1.02f) 1f else a
}

/** ⭐ The two places any picture comes from, as [PictureSources] cells. */
@Composable
internal fun photoAndFileSources(pick: ImagePick): List<PictureSource> = listOf(
    PictureSource(R.string.pick_photos_title, R.string.pick_photos_sub, pick.photos) { SourceIcon(androidx.compose.ui.res.painterResource(R.drawable.ic_gallery)) },
    PictureSource(R.string.pick_files_title, R.string.pick_files_sub, pick.files) {
        SourceIcon(androidx.compose.ui.graphics.vector.rememberVectorPainter(com.abrah.nightmare.ui.FolderIcon))
    },
)

/**
 * ⭐ The row of a picture a tool reads, the Image node's own: photos and files replace it, the bin takes it out, which switches the
 * tool off ([controlOff], [ipOff]). Null [pick] = nothing but the bin. ⚠ It wraps: Crop does not fit beside three tiles at 320 dp.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun PictureInUse(pick: ImagePick?, onClear: () -> Unit, cropping: Boolean, onCrop: (() -> Unit)?) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (pick == null) RemovePictureTile(onClear) else ImageActions(onPick = pick, onClear = onClear, tiles = true)
        onCrop?.let { StudioOutlinedButton(onClick = it) { Text(stringResource(if (cropping) R.string.crop_done else R.string.crop)) } }
    }
}

/**
 * ⭐ A Models, Tools download as a panel offers it. ⚠ One object, not three parameters: every parameter of the node page's body
 * costs registers, and R8 wrote code older Android refuses once it had too many (1.6.483).
 */
class ToolHandle(val row: com.abrah.nightmare.ui.ToolRow?, val onInstall: () -> Unit, val onDelete: () -> Unit)

/** ⭐ What a ControlNet's card says it is for, by its id ([com.abrah.nightmare.ControlNetCatalog.idFor]): one answer, for the node's tab and for Models. */
internal fun controlNetAbout(id: String): Int = when {
    id == com.abrah.nightmare.AnimaControl.ID -> R.string.cn_about_anima
    id == com.abrah.nightmare.AnimaPose.ID -> R.string.pose_about_anima
    id == com.abrah.nightmare.InpaintFix.ID -> R.string.inpaint_fix_about
    // ⚠ Below v79: leaves out cn_about_sdxl's Illustrious claim; a phone with no NPU room is told after the run (`npuSpaceRefused`, review strings-2).
    "sdxl_" in id && com.abrah.nightmare.DeviceProbe.caps().let { it.known && it.arch < 79 } -> R.string.cn_about_sdxl_v75
    "sdxl_" in id -> R.string.cn_about_sdxl
    else -> R.string.cn_about
}

/** ⭐ …and the licence line that stays on its card, null for none. */
internal fun controlNetTerms(id: String): Int? = R.string.terms_non_commercial.takeIf { com.abrah.nightmare.ControlNetCatalog.entry(id)?.family == com.abrah.nightmare.Family.ANIMA_DIT }

/** What the ControlNet tile shows: the hint, or which estimator it is waiting for. */
internal class ControlHint(
    val bitmap: ImageBitmap?, val missing: String?,
    /** ⭐ [SwapInputs.Hint.nobody], and [SwapInputs.Hint.ready]. */
    val nobody: Boolean = false, val ready: Boolean = false,
    /** ⭐ Whose body the figure in [bitmap] has ([com.abrah.nightmare.OwnBody.shown]), null where that switch has no say. */
    val person: com.abrah.nightmare.OwnBody.Seen? = null,
    /** ⭐ [bitmap] without the node's bars, for its tile beside the Crop one ([com.abrah.nightmare.SwapInputs.keptPart]). */
    val kept: ImageBitmap? = bitmap,
)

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
    person: com.abrah.nightmare.OwnBody.Shown? = null,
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
    // ⚠ A picture of its own is not redrawn when the node's crop moves, only when the part that comes back does.
    val bars = SdSampler.keptOf(node.type, live)
    return rememberOffMain(node.id, "control hint", cn, uri, wired, photo, frame, region, aspect, bars, poseInstalled, depthInstalled, detector, wholeBodyReady, person, keep = true, settleMs = 500,
        // ⭐ A tester, 2026-10-13: the estimate started the moment a photo was added, and a drag
        // released then regrabbed waited behind it. Now it waits for the crop too, and a moved
        // crop stops the running estimate ([com.abrah.nightmare.pose.DepthEstimator.cancel]).
        settleFirst = true, onCancel = { t -> com.abrah.nightmare.pose.DepthEstimator.cancel(t); com.abrah.nightmare.pose.WholeBodyPose.cancel(t) }) {
        if (cn == SwapInputs.NONE) return@rememberOffMain null
        val picked = if (wired == null) uri.takeIf { it.isNotBlank() }?.let { AddObjects.load(ctx, it) } else null
        val made = SdSampler.controlHintFor(ctx, node, live, wired?.asAndroidBitmap(), photo?.asAndroidBitmap(), picked, person)
            ?: return@rememberOffMain null
        ControlHint(made.bitmap?.asImageBitmap(), made.missing, made.nobody, made.ready, person?.seen,
            made.bitmap?.let { SwapInputs.keptPart(it, node.type, live, aspect) }?.asImageBitmap())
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
    val uri = live[SdSampler.CONTROL_IMAGE].orEmpty()
    val fromPhoto = SdSampler.controlIsPhoto(node)
    val family = (type as? SdSampler)?.family
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var cropping by androidx.compose.runtime.saveable.rememberSaveable(node.id) {
        androidx.compose.runtime.mutableStateOf(false)
    }
    // ⭐⭐ ControlNet is OFF exactly when it has no picture (the user, 2026-12-28), so None is not a choice: until there is one, the
    // kind tapped is only remembered here, and the first picture switches it on ([swapWired] wires it).
    val stored = live[SdSampler.CONTROLNET].orEmpty()
    val none = stored !in SwapInputs.kindsFor(family) || (wired == null && uri.isBlank() &&
        // ⚠ Pose in Inpaint is on before its photo is there: it waits for it, and says "Mask a person first".
        !(fromPhoto && (photo != null || com.abrah.nightmare.AnimaPose.on(node))))
    // ⚠ One that is on is always among them, a saved flow's pose from a photo on Anima too.
    val kinds = SwapInputs.offeredFor(family, node).let { if (none || stored in it) it else it + stored }
    // ⭐ On Anima a photo is depth's and a ready pose is the pose's, so the two never share a picture: tapping the other kind shows
    // what it can take, and the picture in use stays until another is picked.
    val anima = family == com.abrah.nightmare.Family.ANIMA_DIT
    // ⭐ …and a ready pose is a pose on every model: under Depth or Canny it was read as a photo of a stick figure.
    val posed = readyPoseOf(LocalControlUri.current)
    val apart = anima || posed != null
    var chosen by androidx.compose.runtime.saveable.rememberSaveable(node.id) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val cn = chosen?.takeIf { it in kinds } ?: stored.takeIf { it in kinds } ?: kinds.first()
    /** ⚠ …so "off" is also the kind being looked at having no picture yet. */
    val off = none || cn != stored
    val poseOnly = anima && cn == SwapInputs.OPENPOSE
    // ⭐ In Inpaint the pose is that of whoever stands in the mask: no picture to pick, so choosing it switches it on ([com.abrah.nightmare.AnimaPose]).
    val maskPose = poseOnly && com.abrah.nightmare.AnimaPose.offered(node)
    val land = { picture: String ->
        chosen = null
        if (stored != cn) onSetParam(SdSampler.CONTROLNET, cn)
        onSetParam(SdSampler.CONTROL_IMAGE, picture)
    }
    // ⭐ A pick lands in the wired image node, or a new one (`SwapWiring.kt`).
    val pick = rememberImagePick(onPicked = land)
    // ⚠⚠ NOT `verticalScroll`: the popup body already scrolls its panel, and a
    // scrolling column inside it crashes the tab on open (the golden caught it).
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val pose = stringResource(R.string.cn_pose)
        Chooser(
            label = stringResource(R.string.cn_label),
            hint = null,
            note = stringResource(when (cn) {
                SwapInputs.CANNY -> R.string.cn_kind_canny
                SwapInputs.OPENPOSE -> if (maskPose) R.string.cn_kind_pose_mask else if (anima) R.string.cn_kind_pose else R.string.cn_kind_openpose
                else -> R.string.cn_kind_depth
            }),
            options = kinds.map { if (anima && it == SwapInputs.OPENPOSE) pose else it },
            current = if (poseOnly) pose else cn,
            onPick = { label ->
                val kind = if (label == pose) SwapInputs.OPENPOSE else label
                // ⚠ The photo's WIRE, not the photo: with no wire a picture node would be made for it.
                if (kind == SwapInputs.OPENPOSE && node.inputs["image"] != null && com.abrah.nightmare.AnimaPose.offered(node)) {
                    chosen = null
                    // ⚠ Off first, as the photo's own cell below: a picture still wired in would be read in its place.
                    if (!com.abrah.nightmare.AnimaPose.on(node)) {
                        onSetParam(SdSampler.CONTROLNET, SwapInputs.NONE); onSetParam(SdSampler.CONTROLNET, kind)
                    }
                } else if (none || apart) chosen = kind else onSetParam(SdSampler.CONTROLNET, kind)
            },
        )
        // ⭐ The ControlNet itself: downloaded HERE when missing (`docs/UI.md` §8.1),
        // or said plainly when no build exists for this phone's chip.
        // ⭐ SDXL Swap's own ControlNet (`sdxl_<type>`), SD 1.5's by its bare type.
        val cnId = if (maskPose) com.abrah.nightmare.AnimaPose.ID else com.abrah.nightmare.ControlNetCatalog.idFor(family, cn)
        val cnRow = cnRows[cnId]
        if (cnRow == null) {
            // ⚠ A file already on disk (a 370 MB canny fetched before GitHub #168's gate) is no reason to stay silent:
            // when the catalogue has no build for this chip the run refuses it, so say so here too.
            if (!SwapInputs.controlnetFile(ctx, cnId).isFile ||
                com.abrah.nightmare.ControlNetCatalog.buildFor(cnId) == null
            ) {
                ErrorNotice(stringResource(R.string.cn_not_for_chip, cn))
                // ⚠ Nothing below would do anything here; a picture already in can still go.
                if (!off) PictureInUse(null, onClear = { onSetParam(SdSampler.CONTROLNET, SwapInputs.NONE) }, false, null)
                return@Column
            }
        } else if (!cnRow.installed || cnRow.progress != null) {
            ErrorNotice(stringResource(R.string.cn_not_installed, if (anima) "Anima" else cn))
            com.abrah.nightmare.ui.ToolCard(
                row = cnRow,
                busy = busy,
                onInstall = { onInstallControlNet?.invoke(cnId) },
                onCancel = { onCancelPose?.invoke() },
                detail = stringResource(controlNetAbout(cnId)),
                terms = controlNetTerms(cnId),
                onDelete = { onDeleteControlNet?.invoke(cnId) },
            )
        }
        // ⭐ Ready figures, the same eight for every model. The skeleton is drawn at the hint's own size, so it goes in pixel for pixel.
        val saveFailed = stringResource(R.string.save_failed)
        val failure = com.abrah.nightmare.ui.LocalFailure.current
        // ⚠ Text to image only ([readyPosesFor]).
        if (cn == SwapInputs.OPENPOSE && readyPosesFor(node)) ReadyPoseRow(posed.takeUnless { off }) { pose ->
            val (w, h) = readyPoseSize(node, live)
            scope.launch {
                val made = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { readyPosePicture(ctx, pose, w, h) } }
                made.onSuccess {
                    cropping = false
                    // ⚠ The whole figure: the crop of the picture before it is not this one's.
                    onSetParams(CropRect.WHOLE.asCtlParams().toMap())
                    land(it)
                }.onFailure { failure?.failed?.invoke("save", saveFailed.format(it.message), it) }
            }
        }
        // ⭐ …drawn on the person's own body, on Anima alone ([com.abrah.nightmare.OwnBody]).
        if (anima && cn == SwapInputs.OPENPOSE && readyPosesFor(node)) KeepBodySwitch(live, posed.takeUnless { off }, onSetParam)
        // ⭐ What reads the pose out of a photo (GitHub #214): the labels say what each one reads.
        val whole = maskPose || cn == SwapInputs.OPENPOSE && live[SdSampler.POSE_DETECTOR] == SwapInputs.POSE_WHOLE
        if (cn == SwapInputs.OPENPOSE && !anima && (off || hint?.ready != true) && type?.widgets?.any { it.name == SdSampler.POSE_DETECTOR } == true) {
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
        if (!off) type?.widgets?.firstOrNull { it.name == SdSampler.CONTROL_STRENGTH }?.let { w ->
            SliderRow(
                widget = w,
                current = live[w.name].orEmpty(),
                onSet = { onSetParam(w.name, it) },
            )
        }
        if (off && !poseOnly) {
            // ⭐ Where the picture can come from, the empty Image node's cells; the node's own photo first where it has one.
            val own = photo?.takeIf { "image" in node.inputs }
            PictureSources(listOfNotNull(
                own?.let { p ->
                    PictureSource(R.string.cn_use_photo, R.string.cn_use_photo_sub, {
                        // ⚠ Off first: an empty picture node still wired in would keep the photo out.
                        onSetParam(SdSampler.CONTROLNET, SwapInputs.NONE); onSetParam(SdSampler.CONTROLNET, cn); chosen = null
                    }) {
                        Image(p, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.size(28.dp).clip(RoundedCornerShape(4.dp)))
                    }
                },
            ) + photoAndFileSources(pick))
        } else if (!off) {
            val unmasked = maskPose && node.params[com.abrah.nightmare.MaskNode.OPS].isNullOrBlank() &&
                node.inputs[SdSampler.MASK_PORT] == null && node.params[SdSampler.MASK_IMAGE].isNullOrBlank()
            if (unmasked || (fromPhoto && !maskPose)) Text(stringResource(if (unmasked) R.string.cn_pose_mask_first else R.string.cn_from_photo), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // ⚠ No photo for Anima's pose, and nothing to crop on a ready one: another pose is a tap above.
            PictureInUse(pick.takeUnless { poseOnly }, onClear = { cropping = false; onSetParam(SdSampler.CONTROLNET, SwapInputs.NONE) },
                cropping, onCrop = { cropping = !cropping }.takeIf { wired != null && !fromPhoto && posed == null })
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
            ((maskPose && !com.abrah.nightmare.pose.WholeBodyPose.readsPictures(ctx)) || hint?.missing == (if (whole) SwapInputs.POSE_WHOLE else cn) || toolRow?.progress != null)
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
        // ⚠ Not while it is off: the hint of a picture just taken out may still be on its way out.
        val shown = hint?.bitmap?.takeUnless { off }
        if (!off && hint?.nobody == true) ErrorNotice(stringResource(R.string.cn_nobody))
        if (shown != null) {
            Text(stringResource(R.string.cn_sees), style = MaterialTheme.typography.titleSmall)
            // ⭐ Whose body it is, unless it is simply this person's ([com.abrah.nightmare.OwnBody.shown]).
            when (hint.person) {
                com.abrah.nightmare.OwnBody.Seen.LAST_RUN -> R.string.cn_body_last_run
                com.abrah.nightmare.OwnBody.Seen.NOT_YET -> R.string.cn_body_not_yet
                com.abrah.nightmare.OwnBody.Seen.REFUSED -> R.string.run_body_not_measured
                com.abrah.nightmare.OwnBody.Seen.MEASURED, null -> null
            }?.let { Text(stringResource(it), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            // ⭐ ⬇ Save the map itself — a canny / depth / pose picture is worth
            // keeping and loading back into an image node (asked for 2026-10-05).
            // The SAME `PictureActions` every picture's row is (`docs/UI.md` §8.3),
            // with only the download offered, and ABOVE the picture (§8.18).
            val savedMsg = stringResource(R.string.cn_saved)
            val failedMsg = stringResource(R.string.cn_save_failed)
            val failure = com.abrah.nightmare.ui.LocalFailure.current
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
                                        "nightmare-control-${if (anima) SwapInputs.DEPTH else cn}-" + System.currentTimeMillis(),
                                    )
                                }
                            }
                            ok.onFailure { failure?.failed?.invoke("save", failedMsg + " " + it.message, it) }.onSuccess {
                                failure?.worked?.invoke("save")
                                android.widget.Toast.makeText(ctx, savedMsg, android.widget.Toast.LENGTH_SHORT).show()
                            }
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
        }
    }
}
