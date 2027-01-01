package com.abrah.nightmare

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.security.MessageDigest

/**
 * ⭐⭐ What an **SD 1.5 Swap** render sends besides the prompt: the packed LoRA
 * directory and the ControlNet hint ([Ops.TemplateInputs], `backend-patches/015`).
 *
 * ⚠ Everything here is per REQUEST — the model is launched once and a new LoRA
 * mix or hint costs a pack (cached) or a ControlNet pass, never a relaunch.
 * The user's design, 2026-09-29 (`notes/PROGRESS.md`): several LoRAs merged into
 * the template's one rank-64 slot; ControlNet canny / depth / openpose, canny
 * computed here from a photo, openpose detected from a photo ([PoseDetector])
 * or taken as-is from a skeleton, depth taking a ready-made depth map.
 *
 * ⭐⭐ The control picture follows the node's CROP WINDOW when the node has a
 * photo wired (the user's call, 2026-09-29): with nothing else chosen the photo
 * itself is the control picture, cut by the same frame, so the hint lines up
 * with the img2img base; a separately chosen picture gets the same relative
 * frame. With no photo there is no crop window, and the picture is FITTED.
 */
object SwapInputs {

    private const val TAG = "SwapInputs"

    /** The template's ControlNet is a frozen 512² graph, and so is its UNet. */
    const val SIZE = 512

    const val NONE = "none"
    const val CANNY = "canny"
    const val DEPTH = "depth"
    const val OPENPOSE = "openpose"
    /**
     * ⭐ What the ControlNet chooser offers. Depth is back since 1.6.061: its
     * ControlNet is built (v73 + v68 tiers) and hosted ([ControlNetCatalog]).
     */
    val TYPES = listOf(NONE, CANNY, DEPTH, OPENPOSE)

    /** ⭐ …for a node of [family]: no edges for Anima, whose ControlNet reads depth ([AnimaControl]). */
    fun typesFor(family: Family?): List<String> = if (family == Family.ANIMA_DIT) TYPES - CANNY else TYPES

    /** ⭐ …and what its tile offers: [NONE] is having no picture, not a choice (the user, 2026-12-28). */
    fun kindsFor(family: Family?): List<String> = typesFor(family) - NONE

    /**
     * ⭐ …of those, what [node]'s tile lets a person choose. Anima reads depth, so a photo goes there through depth alone, in one
     * step; its pose is for the ready poses, which are text to image's, and in Inpaint for whoever stands in the mask ([AnimaPose]) (the user, 2026-12-28: a pose found in a photo and then
     * drawn as a grey figure stacked two sets of errors). ⚠ A flow or an API call that holds openpose with a photo still draws.
     */
    fun offeredFor(family: Family?, node: Node): List<String> =
        if (family == Family.ANIMA_DIT && !com.abrah.nightmare.canvas.readyPosesFor(node) && !AnimaPose.offered(node)) kindsFor(family) - OPENPOSE else kindsFor(family)

    /**
     * ⭐ What reads the pose out of a photo (GitHub #214): [POSE_BODY] is MoveNet, the body's joints; [POSE_WHOLE] is DWPose,
     * body, hands and face, with a people finder of its own ([com.abrah.nightmare.pose.WholeBodyPose.skeleton]).
     */
    const val POSE_BODY = "body"
    const val POSE_WHOLE = "whole body"
    val POSE_DETECTORS = listOf(POSE_BODY, POSE_WHOLE)

    /** ⭐ Canny is always computed; openpose and depth are estimated unless the picture already is one. */
    fun computes(type: String): Boolean = type == CANNY || type == OPENPOSE || type == DEPTH

    /** The node's crop window — [CropNode.render]'s params, normalised to the source. */
    data class Frame(
        val x: Float, val y: Float, val w: Float, val h: Float, val pad: String?,
        /** ⭐ The whole picture here means its middle, filling the render's shape ([com.abrah.nightmare.canvas.pictureRegion]). */
        val fill: Boolean = false,
    )

    /**
     * What [hint] made. [bitmap] null with [missing] set: a photo whose kind
     * needs an estimator that is not installed ([OPENPOSE], [POSE_WHOLE] or [DEPTH]) — the
     * caller offers that download.
     */
    class Hint(val bitmap: Bitmap?, val missing: String? = null,
        /** ⭐ A photo in which no person was found: an all-black pose, which steers the picture by nothing. */
        val nobody: Boolean = false,
        /** ⭐ The picture was a skeleton or a depth map already ([isReady]): no detector read it. */
        val ready: Boolean = false,
    )

    /** ⭐ IP-Adapter's default strength — diffusers' examples use 0.5–0.7 for Plus. */
    const val IP_SCALE_DEFAULT = 0.6

    /** ⚠ How many LoRA packs one model keeps; each is ~100 MB at rank 64. */
    private const val KEEP_PACKS = 4

    /**
     * ⭐ Where a ControlNet context lives: one per TYPE, shared by every Swap
     * model — the branch reads the latent, not the checkpoint, so the same
     * `controlnet.bin` drives any template UNet. Beside the models, never inside
     * one, like `_loras` and `_dit_shared`.
     */
    fun controlnetFile(context: Context, type: String): File =
        File(File(ModelCatalog.root(context), "_controlnet"), "$type.bin")

    fun installedTypes(context: Context): List<String> =
        TYPES.filter { it != NONE && controlnetFile(context, it).isFile }

    /**
     * ⭐⭐ The hint the ControlNet sees, from [src], at the template's [size]².
     *
     * [frame] is the REGION of [src] the hint is cut from — the node's crop window
     * when the picture is the photo, the picture's own region otherwise
     * ([SdSampler.controlFrame]); null is the whole picture. ⭐⭐ It is placed in the
     * render's ASPECT BOX ([aspectBox]), centred on the square canvas as the backend
     * centres the aspect rectangle, contained (never stretched) and black everywhere
     * else. Black is "nothing here" in all three kinds — and the bars are cut away by
     * the decode anyway. ⚠⚠ Until 1.6.110 the frame was squared on its WIDTH, so a
     * portrait aspect lost the top and bottom of what was framed.
     *
     * ⚠⚠ The frame may hang off the picture (a crop zoomed out √2): only the part
     * that IS picture is transformed — canny's edges, the depth, the skeleton —
     * so the picture's border never becomes an edge or a surface.
     *
     * - canny: white edges ([Canny], OpenCV's 100/200 — what the AI Hub branch
     *   was built against).
     * - openpose: a skeleton picture as it is ([PoseDetector.looksLikeSkeleton],
     *   judged on the WHOLE source); a photo through [poseDetector]'s skeleton.
     * - depth: a depth map as it is ([DepthEstimator.looksLikeDepthMap]); a
     *   photo through [DepthEstimator.depth].
     *
     * ⚠ Blocking (the estimators); off the main thread. [context] null = none.
     */
    fun hint(
        context: Context?, src: Bitmap, type: String, frame: Frame?, size: Int = SIZE, aspect: Float = 1f,
        /** ⭐ Which detector reads a photo's pose ([POSE_DETECTORS]); only openpose looks at it. */
        poseDetector: String = POSE_BODY,
    ): Hint {
        val whole = type == OPENPOSE && poseDetector == POSE_WHOLE
        val ready = type == CANNY || isReady(type, src)
        var missing = false
        fun transform(b: Bitmap): Bitmap? = when {
            type == CANNY -> cannyOf(b)
            ready -> b
            context == null -> null
            whole -> com.abrah.nightmare.pose.WholeBodyPose.skeleton(context, b)
            type == OPENPOSE -> com.abrah.nightmare.pose.PoseDetector.skeleton(context, b)
            type == DEPTH -> com.abrah.nightmare.pose.DepthEstimator.depth(context, b)
            else -> b
        }.also { if (it == null) missing = true }
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(out).drawColor(android.graphics.Color.BLACK)
        val p = placement(src.width, src.height, frame ?: WHOLE, size, aspect)
            ?: return Hint(out)
        val native = Math.round(p.part.w * src.width).coerceAtLeast(1)
        val nativeH = Math.round(p.part.h * src.height).coerceAtLeast(1)
        val piece = if (type == CANNY && native < p.w) {
            upscaleEdges(cannyOf(CropNode.render(src, p.part.x, p.part.y, p.part.w, p.part.h, native, nativeH, null).first), p.w, p.h)
        } else {
            transform(CropNode.render(src, p.part.x, p.part.y, p.part.w, p.part.h, p.w, p.h, null).first)
        }
        if (piece == null || missing) return Hint(null, missing = if (whole) POSE_WHOLE else type)
        android.graphics.Canvas(out).drawBitmap(piece, p.left.toFloat(), p.top.toFloat(), null)
        return Hint(out, nobody = type == OPENPOSE && !ready && allBlack(piece), ready = type != CANNY && ready)
    }

    /**
     * ⭐⭐ The same hint for a ControlNet that reads depth alone ([AnimaControl]), at the render's own [width] x [height] and
     * with no bars: a pose as the figures' depth ([com.abrah.nightmare.pose.DepthFigure]), a depth map or a photo's depth as [hint] makes it.
     * The joints come from the same detectors, or out of a ready-made skeleton ([com.abrah.nightmare.pose.SkeletonReader]).
     */
    fun depthHint(
        context: Context?, src: Bitmap, type: String, frame: Frame?, width: Int, height: Int, poseDetector: String = POSE_BODY,
        /** ⭐ The ready pose [src] shows, on a measured body ([OwnBody]). */
        own: OwnBody.Posed? = null,
    ): Hint {
        val side = maxOf(width, height)
        val aspect = width.toFloat() / height
        val left = (side - width) / 2
        val top = (side - height) / 2
        if (type != OPENPOSE) {
            val square = hint(context, src, type, frame, side, aspect).let { it.bitmap ?: return it }
            return Hint(if (width == height) square else Bitmap.createBitmap(square, left, top, width, height), ready = isReady(type, src))
        }
        val f = frame ?: WHOLE
        val at = placement(src.width, src.height, f, side, aspect)
            ?: return Hint(com.abrah.nightmare.pose.DepthFigure.render(emptyList(), width, height))
        // ⚠ The joints on the part of the picture that is in the frame, then moved to where that part lands.
        // ⭐ A ready pose is taken from the list, not read back from its picture: it has a front, and Walking is another one here.
        val drawn = own?.pose ?: com.abrah.nightmare.pose.ReadyPose.of(src)
        val ready = drawn != null || isReady(type, src)
        val people = if (drawn != null) {
            listOf(drawn.forDepth(src.width.toFloat() / src.height).moved({ x -> (x - at.part.x) / at.part.w }, { y -> (y - at.part.y) / at.part.h }))
        } else if (ready) {
            com.abrah.nightmare.pose.SkeletonReader.people(src).map { p ->
                p.moved({ x -> (x - at.part.x) / at.part.w }, { y -> (y - at.part.y) / at.part.h })
            }
        } else {
            val whole = poseDetector == POSE_WHOLE
            val piece = CropNode.render(src, at.part.x, at.part.y, at.part.w, at.part.h, at.w, at.h, null).first
            when {
                context == null -> null
                whole -> com.abrah.nightmare.pose.WholeBodyPose.people(context, piece)
                else -> com.abrah.nightmare.pose.PoseDetector.people(context, piece)
            } ?: return Hint(null, missing = if (whole) POSE_WHOLE else OPENPOSE)
        }
        val placed = people.map { p -> p.moved({ x -> (at.left - left + x * at.w) / width }, { y -> (at.top - top + y * at.h) / height }) }
        return Hint(com.abrah.nightmare.pose.DepthFigure.render(placed, width, height, own?.body, front = drawn != null), nobody = people.isEmpty(), ready = ready)
    }

    /** ⭐ Is [src] a finished skeleton or depth map, which goes in as it is? One answer for the hint, its tile and the run log. */
    fun isReady(type: String, src: Bitmap): Boolean = when (type) {
        OPENPOSE -> com.abrah.nightmare.pose.PoseDetector.looksLikeSkeleton(src)
        DEPTH -> com.abrah.nightmare.pose.DepthEstimator.looksLikeDepthMap(src)
        else -> false
    }

    private fun allBlack(b: Bitmap): Boolean {
        val row = IntArray(b.width)
        for (y in 0 until b.height) {
            b.getPixels(row, 0, b.width, 0, y, b.width, 1)
            if (row.any { it and 0xFFFFFF != 0 }) return false
        }
        return true
    }

    private val WHOLE = Frame(0f, 0f, 1f, 1f, null)

    /**
     * ⭐ The render's aspect rectangle on a [size]² canvas — `aspect` is width / height.
     * ⚠ Rounded like [ModelCatalog.aspectTarget] is not (it snaps to 8): a hint pixel or
     * two off the band edge is black either way.
     */
    fun aspectBox(size: Int, aspect: Float): Pair<Int, Int> =
        if (aspect <= 0f || aspect == 1f) size to size
        else if (aspect > 1f) size to Math.round(size / aspect).coerceIn(1, size)
        else Math.round(size * aspect).coerceIn(1, size) to size

    /**
     * Where the picture-covered part of [frame] lands on the [size]² hint: [part] (normalised
     * to the picture) drawn [w]x[h] at ([left], [top]). Null when the frame holds no picture.
     */
    internal class Placement(val part: Frame, val left: Int, val top: Int, val w: Int, val h: Int)

    internal fun placement(srcW: Int, srcH: Int, given: Frame, size: Int, aspect: Float): Placement? {
        val frame = if (!given.fill) given else com.abrah.nightmare.canvas.pictureRegion(
            com.abrah.nightmare.canvas.CropRect(given.x, given.y, given.w, given.h), srcW, srcH, aspect,
        ).let { Frame(it.x, it.y, it.w, it.h, given.pad) }
        val (bw, bh) = aspectBox(size, aspect)
        val pw = frame.w * srcW
        val ph = frame.h * srcH
        if (pw <= 0f || ph <= 0f) return null
        val s = minOf(bw / pw, bh / ph)
        val ox = (size - pw * s) / 2f
        val oy = (size - ph * s) / 2f
        val l = frame.x.coerceAtLeast(0f)
        val t = frame.y.coerceAtLeast(0f)
        val r = (frame.x + frame.w).coerceAtMost(1f)
        val b = (frame.y + frame.h).coerceAtMost(1f)
        if (r <= l || b <= t) return null
        return Placement(
            Frame(l, t, r - l, b - t, null),
            Math.round(ox + (l - frame.x) * srcW * s), Math.round(oy + (t - frame.y) * srcH * s),
            Math.round((r - l) * srcW * s).coerceAtLeast(1), Math.round((b - t) * srcH * s).coerceAtLeast(1),
        )
    }

    /**
     * ⭐ A [hint] without the bars that are cut from the result ([SdSampler.photoOnly]), for a preview: what is left lies on what
     * comes back. A Swap hint is a square with the render's [aspect] in its middle, so that comes off first. [hint] itself without bars.
     */
    fun keptPart(hint: Bitmap, type: String, p: Map<String, String>, aspect: Float): Bitmap {
        if (SdSampler.keptOf(type, p) == null) return hint
        val (w, h) = if (SdSampler.isSwapType(type)) aspectBox(hint.width, aspect) else hint.width to hint.height
        return SdSampler.photoOnly(com.abrah.nightmare.cropCenter(hint, w, h), type, p)
    }

    /**
     * ⭐ The node's photo as the base will see it — its crop window, with its own pad
     * fill, at the render's [aspect]. The underlay a ControlNet / IP-Adapter picture is
     * lined up against, in a crop window of the same shape.
     */
    fun framedPhoto(src: Bitmap, frame: Frame, aspect: Float, size: Int = SIZE): Bitmap {
        val (w, h) = aspectBox(size, aspect)
        return CropNode.render(src, frame.x, frame.y, frame.w, frame.h, w, h, frame.pad).first
    }

    /** ⭐ The hint's side: SD 1.5's ControlNet is a 512² graph, SDXL's a 1024² one (backend 023). */
    fun sizeFor(family: Family): Int = if (family == Family.SDXL_SWAP) 1024 else SIZE

    /** What the run log says while the hint of [type] is made. ⚠ A [ready] skeleton or depth map is used, nothing is found in it. */
    fun saying(context: Context, type: String, ready: Boolean): String = context.getString(when (type) {
        CANNY -> R.string.run_cn_edges
        OPENPOSE -> if (ready) R.string.run_cn_pose_ready else R.string.run_cn_pose
        else -> if (ready) R.string.run_cn_depth_ready else R.string.run_cn_depth
    })

    fun noPicture(type: String, context: Context?) = NeedsInput(
        context?.getString(R.string.run_cn_no_picture) ?: "ControlNet $type needs a picture. Choose one on the ControlNet tile",
    )

    /** The picture [made] holds, or the download it waits for. */
    fun pictureOf(made: Hint, context: Context?): Bitmap = made.bitmap ?: throw NeedsDownload(
        when (made.missing) {
            DEPTH -> NeedsDownload.DEPTH
            POSE_WHOLE -> NeedsDownload.WHOLE_BODY_PICTURE
            else -> NeedsDownload.POSE
        },
        if (made.missing == POSE_WHOLE) {
            readerNeeded(context, com.abrah.nightmare.pose.WholeBodyPose.LABEL)
        } else if (made.missing == DEPTH) {
            readerNeeded(context, com.abrah.nightmare.pose.DepthEstimator.LABEL)
        } else {
            readerNeeded(context, com.abrah.nightmare.pose.PoseDetector.LABEL)
        },
    )

    private fun readerNeeded(context: Context?, label: String): String =
        context?.getString(R.string.run_cn_reader, label) ?: "ControlNet needs $label to read a photo. Download it on the ControlNet tile or in Models, Tools"

    /**
     * ⚠ Edges of a picture SMALLER than the hint are found at its own size and
     * then scaled up WITHOUT filtering: upscaling first blurs every step below
     * canny's threshold (a 160 px region at ×3.2 came back black, the golden).
     */
    private fun upscaleEdges(e: Bitmap, w: Int, h: Int): Bitmap = Bitmap.createScaledBitmap(e, w, h, false)

    private fun cannyOf(b: Bitmap): Bitmap {
        val w = b.width
        val h = b.height
        val px = IntArray(w * h)
        b.getPixels(px, 0, w, 0, 0, w, h)
        val e = Canny.edges(Canny.gray(px), w, h)
        for (i in px.indices) px[i] = if (e[i].toInt() != 0) -0x1 else -0x1000000
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * ⭐⭐ The pack directory for [loras] beside [modelDir], packed on first use.
     *
     * ⚠⚠ Named after its CONTENTS — each LoRA's name, size and mtime, the
     * target list, and the strengths when they are baked — because the backend
     * keys a cached latent by `lora_dir`'s PATH (patch 015). A directory reused
     * for a different mix would hand back the previous mix's picture.
     *
     * ⭐ One LoRA at a non-negative strength is packed at 1.0 and the strength is
     * sent per request, so moving its slider costs nothing. Several (or a
     * negative strength, which `lora_S` cannot carry) are merged with their
     * strengths baked ([TemplateLora.packMerged]) and sent at 1.0.
     *
     * @return the directory and the `lora_strength` to send with it.
     */
    fun packDir(
        modelDir: File,
        loras: List<Pair<File, Double>>,
        packing: () -> Unit = {},
    ): Pair<File, Double> {
        val targetsFile = File(modelDir, TemplateLora.TARGETS_FILE)
        val single = loras.size == 1 && loras[0].second >= 0
        val md = MessageDigest.getInstance("SHA-256")
        md.update(targetsFile.readBytes())
        for ((f, strength) in loras) {
            md.update("${f.name}|${f.length()}|${f.lastModified()}".toByteArray())
            if (!single) md.update("|$strength".toByteArray())
        }
        val key = md.digest().take(8).joinToString("") { "%02x".format(it) }
        val root = File(modelDir, "swap_lora")
        val dir = File(root, key)
        val done = File(dir, ".done")
        if (!done.isFile) {
            packing()
            val t0 = System.nanoTime()
            val targets = TemplateLora.readTargets(targetsFile.readText())
            val packed = TemplateLora.packMerged(
                if (single) listOf(loras[0].first to 1.0) else loras, targets, dir,
            )
            done.writeText(packed.toString())
            Log.i(TAG, "packed ${loras.map { it.first.name to it.second }} -> ${dir.name} in " +
                "${(System.nanoTime() - t0) / 1_000_000} ms: $packed")
            if (packed.matched == 0) {
                dir.deleteRecursively()
                throw IllegalStateException(
                    "no layer of this model matched ${loras.joinToString { it.first.name }}. " +
                        "is it a LoRA for this model's family (SD 1.5 or SDXL)?",
                )
            }
        }
        dir.setLastModified(System.currentTimeMillis())
        root.listFiles { f -> f.isDirectory }.orEmpty()
            .sortedByDescending { it.lastModified() }
            .drop(KEEP_PACKS)
            .forEach { it.deleteRecursively() }
        return dir to if (single) loras[0].second else 1.0
    }

    /**
     * ⭐ Everything a Swap sample sends, or throws a message that names what is
     * missing. [control] is the picture the hint is made from (the wired
     * `control` port, else the image picked on the node).
     */
    fun resolve(
        context: Context,
        spec: ModelSpec,
        loras: List<Pair<String, Double>>,
        type: String,
        strength: Double,
        control: Bitmap?,
        frame: Frame?,
        stage: (String) -> Unit = {},
        note: (String) -> Unit = {},
        /** ⭐ The render's shape, width / height ([SdSampler.swapAspect]) — the hint's box. */
        aspect: Float = 1f,
        /** ⭐ IP-Adapter's reference picture ([IpAdapter]); null = none. */
        reference: Bitmap? = null,
        ipAdapter: String = IpAdapter.PLUS,
        ipScale: Double = IP_SCALE_DEFAULT,
        poseDetector: String = POSE_BODY,
    ): Ops.TemplateInputs {
        val modelDir = spec.dir(context)
        val (loraDir, loraStrength) = if (loras.isEmpty()) null to 1.0 else {
            val (dir, s) = packDir(modelDir, loras.map { File(it.first) to it.second }) { stage(context.getString(R.string.run_packing_lora)) }
            dir.absolutePath to s
        }
        val ipDir = reference?.let { ref ->
            if (!IpAdapter.supports(modelDir)) {
                throw NeedsInput(
                    if (spec in ModelCatalog.builtIn) {
                        "this copy of ${spec.label} predates IP-Adapter. Delete it in Models and " +
                            "download it again to use a reference picture, or unwire the reference"
                    } else {
                        "this model was converted before IP-Adapter. Convert it again with npuforge " +
                            "(SD1.5 Swap) to use a reference picture, or unwire the reference"
                    },
                )
            }
            if (!IpAdapter.isInstalled(context, ipAdapter)) {
                throw NeedsDownload(IpAdapter.rowKey(ipAdapter), context.getString(R.string.run_ip_download))
            }
            LastUse.mark(context, IpAdapter.rowKey(ipAdapter))
            IpAdapter.ipDir(context, modelDir, ref, ipAdapter, ipScale, stage).absolutePath
        }
        if (type == NONE || type.isBlank()) {
            return Ops.TemplateInputs(loraDir = loraDir, loraStrength = loraStrength, ipDir = ipDir)
        }
        require(type in TYPES) { "unknown ControlNet type \"$type\"" }
        // ⭐ SDXL Swap reads its own ControlNet (`sdxl_<type>`, [ControlNetCatalog.idFor]).
        val id = ControlNetCatalog.idFor(spec.family, type)
        val cn = controlnetFile(context, id)
        // ⚠⚠ [ControlNetCatalog.isInstalled] (this tier's exact size), not `isFile`: AI Hub's
        // v79-only canny, or a models folder moved from an 8 Elite to an 8 Gen 1, is a foreign
        // context that failed at LOAD, mid-run, instead of offering this phone's download.
        if (!ControlNetCatalog.isInstalled(context, id)) {
            if (ControlNetCatalog.buildFor(id) == null) {
                throw NeedsInput(context.getString(R.string.cn_not_for_chip, type))
            }
            throw NeedsDownload(id, context.getString(R.string.run_cn_download, type))
        }
        LastUse.mark(context, id)
        control ?: throw noPicture(type, context)
        stage(saying(context, type, isReady(type, control)))
        val made = hint(context, control, type, frame, sizeFor(spec.family), aspect, poseDetector)
        if (made.nobody) note(context.getString(R.string.cn_nobody))
        val bitmap = pictureOf(made, context)
        val png = ImageStore.encodePng(bitmap)
        return Ops.TemplateInputs(
            loraDir = loraDir, loraStrength = loraStrength,
            controlnet = cn.absolutePath, controlImage = png, controlStrength = strength,
            ipDir = ipDir,
        )
    }
}

/**
 * ⭐ Canny edges in plain Kotlin — OpenCV's `Canny(img, low, high)` with its
 * defaults: 3×3 Sobel, L1 gradient magnitude `|gx| + |gy|`, non-maximum
 * suppression in four directions, hysteresis from the strong pixels. No blur,
 * as in OpenCV (the caller's downscale already smooths).
 */
object Canny {

    /** ARGB pixels to luma 0..255 (BT.601, as OpenCV's `COLOR_RGB2GRAY`). */
    fun gray(argb: IntArray): FloatArray = FloatArray(argb.size) { i ->
        val c = argb[i]
        0.299f * ((c shr 16) and 0xFF) + 0.587f * ((c shr 8) and 0xFF) + 0.114f * (c and 0xFF)
    }

    /** @return 255 on an edge, 0 elsewhere, row-major [w]×[h]. */
    fun edges(gray: FloatArray, w: Int, h: Int, low: Float = 100f, high: Float = 200f): ByteArray {
        val gx = FloatArray(w * h)
        val gy = FloatArray(w * h)
        val mag = FloatArray(w * h)
        fun at(x: Int, y: Int) = gray[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)]
        for (y in 0 until h) for (x in 0 until w) {
            val sx = (at(x + 1, y - 1) + 2 * at(x + 1, y) + at(x + 1, y + 1)) -
                (at(x - 1, y - 1) + 2 * at(x - 1, y) + at(x - 1, y + 1))
            val sy = (at(x - 1, y + 1) + 2 * at(x, y + 1) + at(x + 1, y + 1)) -
                (at(x - 1, y - 1) + 2 * at(x, y - 1) + at(x + 1, y - 1))
            val i = y * w + x
            gx[i] = sx; gy[i] = sy
            mag[i] = kotlin.math.abs(sx) + kotlin.math.abs(sy)
        }
        // 0 = suppressed, 1 = weak, 2 = strong
        val state = ByteArray(w * h)
        val tan22 = 0.4142135f
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val m = mag[i]
            if (m <= low) continue
            val ax = kotlin.math.abs(gx[i])
            val ay = kotlin.math.abs(gy[i])
            val (a, b) = when {
                ay <= ax * tan22 -> mag[i - 1] to mag[i + 1]                       // horizontal gradient
                ax <= ay * tan22 -> mag[i - w] to mag[i + w]                       // vertical gradient
                (gx[i] > 0) == (gy[i] > 0) -> mag[i - w - 1] to mag[i + w + 1]     // 45°
                else -> mag[i - w + 1] to mag[i + w - 1]                           // 135°
            }
            // OpenCV's tie rule: strictly greater than one side, not less than the other.
            if (m > a && m >= b) state[i] = if (m > high) 2 else 1
        }
        val out = ByteArray(w * h)
        val stack = IntArray(w * h)
        var sp = 0
        for (i in state.indices) if (state[i].toInt() == 2) { out[i] = -1; stack[sp++] = i }
        while (sp > 0) {
            val i = stack[--sp]
            val x = i % w
            val y = i / w
            for (dy in -1..1) for (dx in -1..1) {
                val nx = x + dx
                val ny = y + dy
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                val j = ny * w + nx
                if (state[j].toInt() == 1 && out[j].toInt() == 0) { out[j] = -1; stack[sp++] = j }
            }
        }
        return out
    }
}
