package com.abrah.nightmare

/**
 * **What shape a picture has to come out as, and where the frame that makes it
 * lands on the source.**
 *
 * ⚠⚠ Compose-free and Android-free on purpose, like `CanvasModel.kt` and
 * `Previews.kt`, and for the sharpest version of the same reason: *a framing
 * that is off by a factor renders the wrong region of the photo and never
 * throws.* The editor would look right and the output would be wrong, and no
 * screenshot of either shows it. Everything here is arithmetic over floats with
 * a JVM test; `CropNode` and `CropEditor` convert at the boundary.
 */

/**
 * The crop frame in SOURCE PIXELS.
 *
 * ⚠⚠ It may lie partly outside the bitmap, and that is the point — see
 * [CropGeometry.needsPadding]. `android.graphics.Rect` would tempt someone to
 * clamp it, and clamping silently re-frames the crop instead of padding it.
 */
data class Frame(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun width() = right - left
    fun height() = bottom - top
}

object CropGeometry {

    /** ⚠ A frame narrower than this in source pixels is a rounding artefact. */
    private const val MIN_PX = 1f

    /** The normalised rect, on a source of [srcW] x [srcH]. */
    fun frameOf(x: Float, y: Float, w: Float, h: Float, srcW: Int, srcH: Int): Frame {
        val fw = (w * srcW).coerceAtLeast(MIN_PX)
        val fh = (h * srcH).coerceAtLeast(MIN_PX)
        val fx = x * srcW
        val fy = y * srcH
        return Frame(fx, fy, fx + fw, fy + fh)
    }

    /**
     * The output's pixel size.
     *
     * ⚠⚠ `0` means **"the framed region at its own size"**, which is what an
     * unwired crop produces: nothing is resampled that nobody asked to be. A
     * consumer that demands a size overwrites both, and then this is simply that
     * size. ⚠ Capped, because a 0-derived size comes from a rect a finger drew
     * and a silly one would allocate a bitmap nothing can hold.
     */
    fun outputSize(outW: Int, outH: Int, frame: Frame, max: Int): Pair<Int, Int> =
        if (outW > 0 && outH > 0) {
            outW.coerceIn(1, max) to outH.coerceIn(1, max)
        } else {
            Math.round(frame.width()).coerceIn(1, max) to
                Math.round(frame.height()).coerceIn(1, max)
        }

    /**
     * ⭐⭐ Would this frame have to ENLARGE the picture to fill the output?
     *
     * That is the one condition under which the frame is allowed outside the
     * bitmap. A photo big enough to cover the demanded size must cover it — bars
     * around a picture that had the pixels all along would be a mistake, not a
     * choice. A photo that is genuinely too small has only two honest answers,
     * and padding is the one that does not quietly turn it soft.
     */
    fun needsPadding(srcW: Int, srcH: Int, outW: Int, outH: Int): Boolean =
        outW > 0 && outH > 0 && (srcW < outW || srcH < outH)

    /**
     * The smallest scale the editor may zoom out to, mapping source pixels to
     * viewport pixels.
     *
     * ⚠⚠ Two floors, and the SMALLER wins:
     *  - **cover** — the picture fills the frame. This is the floor for any
     *    picture big enough, and it is what stops a crop taking in bars of
     *    nothing it has no way to render.
     *  - **1:1** — one source pixel per output pixel. Below this the crop would
     *    be enlarging, so for a picture too small to cover, this is where the
     *    zoom stops and the remainder becomes padding.
     *
     * For a big photo `cover < 1:1`, so the result is `cover` and nothing about
     * the old behaviour changes. For a small one `1:1 < cover`, and the picture
     * is allowed to sit inside the frame with bars around it.
     *
     * ⚠ [outW] is 0 when nothing demands a size — then the output IS the framed
     * pixels, no enlargement is possible by construction, and cover is the floor.
     */
    fun minScale(
        viewW: Float, viewH: Float, imgW: Float, imgH: Float, outW: Int,
        rule: PadRule = PadRule.WHEN_TOO_SMALL,
    ): Float {
        if (imgW <= 0f || imgH <= 0f) return 1f
        val cover = maxOf(viewW / imgW, viewH / imgH)
        return when (rule) {
            PadRule.NEVER -> cover
            // ⭐ DreamUI's `padScale`: "the whole photo fits", then √2 further.
            PadRule.OUTPAINT, PadRule.PAD, PadRule.ZOOM ->
                minOf(viewW / imgW, viewH / imgH) / OUTPAINT_LIMIT
            PadRule.WHEN_TOO_SMALL -> if (outW <= 0) cover else minOf(cover, viewW / outW)
        }
    }

    /**
     * ⭐⭐ How far past "the whole photo fits" an outpaint frame may reach, as a
     * LINEAR factor — √2 per edge is **twice the photo's area**.
     *
     * ⚠ DreamUI's `PAD_LIMIT`, and its reasoning: past this the model is
     * inventing more than it was given, and an inpaint checkpoint is not an
     * outpainting one. ⚠ Linear, not area — 2.0 here would quadruple it.
     */
    val OUTPAINT_LIMIT = kotlin.math.sqrt(2f)

    /**
     * ⭐⭐ The part of a frame that is real photo, as FRACTIONS OF THE FRAME —
     * or null when the frame lies wholly inside the photo.
     *
     * ⚠ DreamUI's `inPhotoFraction`, over this app's normalised rect (the photo
     * is 0..1 on both axes). Wholly outside returns an EMPTY frame rather than
     * null, so the caller treats all of it as padding rather than as none.
     * ⚠ A rounding step of slack: the params are stored to three decimals, and
     * a frame flush with an edge must not grow a sliver of padding.
     */
    /**
     * ⭐ [photo] (fractions of a frame) as a pixel rect `[x, y, w, h]` of a
     * [w]x[h] render, or null when it is empty. Rounded inwards so no bar pixel
     * survives the cut. [PadRule.ZOOM]'s output crop.
     */
    fun photoPixels(photo: Frame, w: Int, h: Int): IntArray? {
        val l = kotlin.math.ceil(photo.left * w - 1e-3f).toInt().coerceIn(0, w)
        val t = kotlin.math.ceil(photo.top * h - 1e-3f).toInt().coerceIn(0, h)
        val r = kotlin.math.floor(photo.right * w + 1e-3f).toInt().coerceIn(0, w)
        val b = kotlin.math.floor(photo.bottom * h + 1e-3f).toInt().coerceIn(0, h)
        if (r - l < 1 || b - t < 1) return null
        return intArrayOf(l, t, r - l, b - t)
    }

    fun photoInFrame(x: Float, y: Float, w: Float, h: Float): Frame? {
        val eps = 2e-3f
        if (w <= 0f || h <= 0f) return null
        if (x >= -eps && y >= -eps && x + w <= 1f + eps && y + h <= 1f + eps) return null
        val l = ((0f - x) / w).coerceIn(0f, 1f)
        val t = ((0f - y) / h).coerceIn(0f, 1f)
        val r = ((1f - x) / w).coerceIn(0f, 1f)
        val b = ((1f - y) / h).coerceIn(0f, 1f)
        if (r <= l || b <= t) return Frame(0f, 0f, 0f, 0f)
        return Frame(l, t, r, b)
    }
}

/**
 * ⭐⭐ When a frame may hang off the photo — DreamUI's rule, per sampler kind
 * (asked for 2026-09-17).
 *
 * ⚠⚠ Three answers, not a flag. DreamUI allows zoom-out ONLY for inpaint,
 * because the bands become a generated region and a model with no mask has
 * nothing to fill them with — on image-to-image they are bars of invented edge
 * that nothing repaints. The video node keeps the older "only when the photo is
 * too small" rule, which `image.crop` had until it was deleted (2026-09-17).
 */
enum class PadRule {
    /** Bars only when the photo cannot fill the demanded size. The video node (and `image.crop`, until it was deleted). */
    WHEN_TOO_SMALL,

    /**
     * Always cover the frame: an image edit without *Allow padding* (GitHub #208), a reference's own region.
     */
    NEVER,

    /** Zoom out to [CropGeometry.OUTPAINT_LIMIT]; the bars are masked. Inpaint. */
    OUTPAINT,

    /**
     * ⭐ Zoom out as far as [OUTPAINT] — but NOTHING masks the bars: they are
     * the pad fill (black, blurred, green), sent as pixels. FLUX.2 image edit
     * with *Allow padding* ticked, for an outpaint LoRA (the user's call,
     * 2026-09-27). ⚠ So the editors draw the real fill here, never the blue
     * that means "masked".
     */
    PAD,

    /**
     * ⭐⭐ IMAGE-TO-IMAGE (the user's call, 2026-10-05): zoom out as far as
     * [OUTPAINT] — "the same √2 logic as inpaint" — so a subject can be made
     * smaller in the frame. The model is fed the bars filled with the blurred
     * mirror ([CropNode.PAD_BLUR], [SdSampler.padFill]) and they are CUT AWAY
     * from the output ([SdSampler.keepPhotoOnly]): only the photo's own region
     * comes back. ⚠ So the editor draws them as a CHECKERBOARD — none of them
     * is kept, and neither "masked" blue nor a real fill would say that.
     */
    ZOOM,

    ;

    /** ⚠ The Pad chooser is hidden: nothing to choose (NEVER) or fixed to the mirror (ZOOM). */
    val hidesPadChoice get() = this == NEVER || this == ZOOM
}

/**
 * ⭐⭐ The rule for a NODE — [padRuleFor] its type, unless it is an image edit: there *Allow padding*
 * ([SdSampler.ALLOW_PAD]) decides, [PadRule.PAD] ticked and [PadRule.NEVER] not (GitHub #208: the frame zoomed out past
 * the photo with the switch off, and an edit has no use for the bars). ⚠ Every caller that has the node asks THIS, so
 * the editor, the fitting and the preview agree. ⚠ A plain image-to-image keeps [PadRule.ZOOM], the user's 2026-10-05
 * call; an edit saved zoomed out renders as it did ([SdSampler.zoomsOut]) until its crop window is opened.
 */
fun padRuleOf(node: Node): PadRule = when {
    SdSampler.allowsPad(node) -> PadRule.PAD
    SdSampler.isEdit(node.type) -> PadRule.NEVER
    else -> padRuleFor(node.type)
}

/** ⚠ The ONE place a node type's [PadRule] is decided — editor and sampler both ask. */
fun padRuleFor(type: String): PadRule = when (type) {
    in INPAINT_TYPES -> PadRule.OUTPAINT
    in IMAGE_SAMPLER_TYPES -> PadRule.ZOOM
    else -> PadRule.WHEN_TOO_SMALL
}

/**
 * ⭐⭐ Why this wire may not land, on size grounds — or null.
 *
 * ⚠⚠ The refusal is about a PROMISE, not a measurement. `load_image` outputs
 * whatever the user photographed, so it cannot be checked; it can only be
 * declined. Saying "512x512 required, got 3024x4032" would be worse than
 * useless — it would be wrong for the next photo.
 *
 * ⚠ Computed while the finger is still down (`CanvasState.refusal`). Finding out
 * on Run, after the wait, is the failure this exists to remove.
 */
fun sizeRefusal(
    graph: Graph,
    types: Map<String, NodeType>,
    fromNode: String,
    toNode: String,
    toPort: String,
): String? {
    val consumer = graph.byId[toNode] ?: return null
    val consumerType = types[consumer.type] ?: return null
    val want = runCatching { consumerType.requiredInputSize(consumer, toPort) }.getOrNull()
        ?: return null
    val producer = graph.byId[fromNode] ?: return null
    val producerType = types[producer.type] ?: return null

    val promise = runCatching { producerType.outputSize(producer) }.getOrNull()
        ?: return "$toNode needs ${want.first}x${want.second} and $fromNode " +
            "cannot promise a size. Put a Crop between them"
    if (promise != want) {
        return "$toNode needs ${want.first}x${want.second}, " +
            "$fromNode makes ${promise.first}x${promise.second}"
    }
    return null
}

/**
 * ⭐⭐⭐ Nodes that made a picture with nowhere to send it.
 *
 * ⚠⚠ Since 2026-09-15 a renderer does not draw its own result
 * ([NodeType.showsResult]), so a graph whose sampler reaches no `core.output`
 * would run for 24 seconds and show the user nothing at all. ⇒ Refused BEFORE
 * the run, by name, with the fix in the sentence.
 *
 * ⚠ It walks forward rather than checking "is there an output node anywhere":
 * a graph with two branches and one output node must still be refused for the
 * branch that has none.
 */
fun rendersNowhere(graph: Graph, types: Map<String, NodeType>): List<String> {
    val consumers = graph.nodes.flatMap { n -> n.inputs.values.map { it.node to n.id } }
        .groupBy({ it.first }, { it.second })

    fun reachesAnOutput(id: String, seen: MutableSet<String>): Boolean {
        if (!seen.add(id)) return false
        val t = types[graph.byId[id]?.type]
        // A sink that takes a picture IS the destination.
        if (t != null && t.outputs.isEmpty() && t.inputs.any { it.type == "IMAGE" || it.type == "MEDIA" }) return true
        return consumers[id].orEmpty().any { reachesAnOutput(it, seen) }
    }

    return graph.nodes
        .filter { types[it.type]?.showsResult == false }
        .filterNot { reachesAnOutput(it.id, mutableSetOf()) }
        .map { it.id }
}
