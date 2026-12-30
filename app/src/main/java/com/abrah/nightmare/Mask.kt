package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * ⭐⭐ Painting an inpaint mask, ported from DreamUI's `MaskRaster.kt`.
 *
 * ⚠ **A trimmed port, not a copy.** DreamUI's version also carries ControlNet
 * pose and the checkerboard padding of a zoom-out crop; neither exists here.
 * What is kept: brush, eraser, invert, grow, feather — and since 2026-09-17 the
 * tapped regions of the segmenter ([MaskOp.Tap], `docs/SEGMENTER.md`).
 *
 * ⚠⚠ **White = repaint, black = keep**, matching the backend's own per-step
 * blend (`docs/ARCHITECTURE.md`) and `sd.latent_blend`'s `repaint` port. This
 * convention is the one thing about masking that is easy to get backwards and
 * impossible to notice: the wrong way round replaces the region you meant to
 * keep, and the picture still looks plausible.
 */

/**
 * One painted stroke, in **normalised** [0,1] image coordinates.
 *
 * ⚠ Normalised rather than pixels so the same stroke list rasterises correctly
 * at whatever size the graph asks for — 512 today, 1024 on SDXL — and survives
 * the editor being laid out at any on-screen size.
 */
data class MaskStrokeData(
    val points: List<Pair<Float, Float>>,
    /** Brush radius as a fraction of the image WIDTH. */
    val radiusFrac: Float,
)

/**
 * One editable unit of the mask.
 *
 * ⚠ Undo replays the list, so an erase and a paint are undone by the same
 * mechanism and in the order they were actually made.
 */
sealed interface MaskOp {
    data class Stroke(val stroke: MaskStrokeData) : MaskOp

    /**
     * A stroke that **removes** coverage.
     *
     * ⚠ Carries a [MaskStrokeData] rather than a type of its own: the eraser is
     * the brush with the sign flipped, so it shares the radius and the same
     * normalised geometry.
     */
    data class Erase(val stroke: MaskStrokeData) : MaskOp

    /** ⚠ Inverts what is masked SO FAR — see [MaskRaster.composite]. */
    data object Invert : MaskOp

    /**
     * ⭐⭐ A tapped object: the POINT, in the photo's normalised coordinates, and
     * [k], which of the segmenter's candidates (area-ascending) it shows.
     *
     * ⚠⚠ The point, not the pixels (`docs/SEGMENTER.md` §3, option A): a mask is
     * a string param a shared flow carries, and a bitmap cannot live in it. The
     * region is re-segmented when drawn — deterministic for one photo and one
     * point — and cached (`segment.Segmenter`). ⚠ Rasterises to NOTHING until
     * [MaskTaps.resolve] has turned it into a [Placed]; the sampler refuses a
     * tapped mask it cannot resolve rather than render without it.
     */
    data class Tap(val x: Float, val y: Float, val k: Int) : MaskOp

    /**
     * ⭐⭐ A target picked BY NAME — `clothes`, `face`, `hair`, `shoes`, `bag`
     * ([segment.Parser.TARGETS]). The parser labels every pixel of the photo in
     * one pass, and this op is one GROUP of those labels.
     *
     * ⚠⚠ The NAME, not the pixels, for the same reason [Tap] stores a point
     * (`docs/SEGMENTER.md` §3, option A): a mask is a string param a shared flow
     * carries. The mask is recomputed when drawn and cached per PHOTO, so a
     * second target on the same picture is free.
     *
     * ⚠ Rasterises to NOTHING until [MaskTaps.resolve] has turned it into a
     * [Placed]; the sampler refuses a picked mask it cannot resolve rather than
     * render without it.
     */
    data class Pick(val target: String) : MaskOp

    /**
     * ⭐ The photo's SUBJECT, found by RMBG 3.0 (the mask editor's Auto, GitHub #136): its soft matte, hair and all.
     * Stored as this word like a [Tap], since a mask is a string; the matte is cached per PHOTO, on disk
     * ([segment.SubjectMatte]), because finding it takes the DiT engine about a minute. ⚠ Rasterises to NOTHING until
     * [MaskTaps.resolve] turns it into a [Placed]; the sampler refuses one it cannot resolve.
     */
    data object Subject : MaskOp

    /**
     * ⚠ A resolved region: an ALPHA_8 bitmap stretched over the normalised rect
     * [x],[y],[w],[h]. IN MEMORY ONLY — [MaskState.encode] never writes one; it
     * exists so framing and rasterising treat a region as geometry like a stroke.
     *
     * ⚠⚠ [exact]: drawn exactly as given — the node's grow and feather do NOT
     * spread it. An Add Objects band is shaped to reach only a few pixels into
     * the object; the default feather alone pushed it 2% of the frame further
     * in, over the pixels the feature exists to keep (2026-09-24).
     */
    data class Placed(
        val alpha: android.graphics.Bitmap,
        val x: Float = 0f,
        val y: Float = 0f,
        val w: Float = 1f,
        val h: Float = 1f,
        val exact: Boolean = false,
    ) : MaskOp

    /**
     * ⭐⭐ The ring round placed object [id] (Add Objects, `docs/ADD-OBJECTS.md`)
     * — an op on the IMAGE layer, stored like a stroke, so brush, eraser, Clear
     * and Invert treat it as ordinary mask (the user's call, 2026-09-26).
     *
     * ⚠ Rasterises to NOTHING until `AddObjects.resolveRings` has turned it into
     * an exact [Placed] round where the object sits NOW. Moving the object moves
     * this op to the END of the list (`AddObjects.freshRings`) — a clean ring at
     * the new place, while strokes that edited the old one stay where they were
     * painted (the user's call: *"least confusing"*).
     */
    data class ObjectRing(val id: Int) : MaskOp

    /**
     * ⭐⭐ A second LAYER — in memory only, never stored. Its ops are rasterised
     * on their own and ADDED to the mask where the layer stands, so nothing
     * outside it (an Invert or Erase before it) reaches in.
     */
    data class Layer(val ops: List<MaskOp>) : MaskOp
}

/** ⭐ Turning stored taps into regions — the one place that does it. */
object MaskTaps {
    fun hasTaps(state: MaskState): Boolean =
        state.ops.any { it is MaskOp.Tap || (it is MaskOp.Layer && hasTaps(MaskState(it.ops))) }

    /** ⭐ Whether anything here needs RMBG 3.0's matte ([MaskOp.Subject]). */
    fun hasSubject(state: MaskState): Boolean =
        state.ops.any { it is MaskOp.Subject || (it is MaskOp.Layer && hasSubject(MaskState(it.ops))) }

    /** ⭐ Whether anything here needs the PARSER (`segment.Parser`). */
    fun hasPicks(state: MaskState): Boolean =
        state.ops.any { it is MaskOp.Pick || (it is MaskOp.Layer && hasPicks(MaskState(it.ops))) }

    /**
     * Every [MaskOp.Tap] replaced by its candidate via [segment], and every
     * [MaskOp.Pick] by its mask via [pick]; either resolving to nothing is
     * dropped. ⚠ Both may block (see `Segmenter.segment`, `Parser.pick`).
     *
     * ⚠⚠⚠ **ONE function resolves BOTH**, and [segment] stays the trailing
     * lambda so every existing call site reads unchanged. Two resolvers would
     * be two things to remember at five call sites, and the one that forgot
     * picks would silently drop half the mask — which renders, which is how
     * every bug of this shape here has escaped the suite (`CLAUDE.md`).
     */
    fun resolve(
        state: MaskState,
        pick: ((String) -> android.graphics.Bitmap?)? = null,
        /** ⭐ The photo's subject matte ([MaskOp.Subject]), ALPHA_8; null leaves it unresolved. */
        subject: (() -> android.graphics.Bitmap?)? = null,
        segment: (Float, Float) -> List<android.graphics.Bitmap>?,
    ): MaskState {
        if (!hasTaps(state) && !hasPicks(state) && !hasSubject(state)) return state
        return state.copy(
            ops = state.ops.mapNotNull { op ->
                when (op) {
                    is MaskOp.Tap -> segment(op.x, op.y)?.takeIf { it.isNotEmpty() }
                        ?.let { MaskOp.Placed(it[op.k.coerceIn(0, it.size - 1)]) }
                    is MaskOp.Pick -> pick?.invoke(op.target)?.let { MaskOp.Placed(it) }
                    is MaskOp.Subject -> subject?.invoke()?.let { MaskOp.Placed(it) }
                    is MaskOp.Layer -> MaskOp.Layer(resolve(MaskState(op.ops), pick, subject, segment).ops)
                    else -> op
                }
            },
        )
    }

    /** What a tap found ([tapped]): a region already taken under the finger ([hit]), or a new one at [x], [y]. */
    class Tapped(val hit: MaskOp.Tap?, private val x: Float, private val y: Float, private val found: com.abrah.nightmare.segment.SegmentModel.Segmentation) {
        /**
         * ⭐ [ops] after it: a new region starts at the model's own choice (⚠ never 0, the smallest piece), one already taken steps
         * to the next piece, and off after the last. ⚠ On the ops as they are NOW: a stroke painted meanwhile stays.
         */
        fun on(ops: List<MaskOp>): List<MaskOp> {
            if (hit == null) return ops + MaskOp.Tap(x, y, found.default)
            val i = ops.lastIndexOf(hit)
            if (i < 0) return ops
            // ⚠ The cycle ends when it would come back round to where a tap starts, which is computable, so no visit count is stored.
            var next = (hit.k + 1) % found.candidates.size
            // ⚠ A piece away from the finger is stepped over: a tap must not move the selection elsewhere.
            while (next != found.default && !covers(found.candidates[next], x, y)) next = (next + 1) % found.candidates.size
            return if (next == found.default) ops.filterIndexed { j, _ -> j != i }
            else ops.mapIndexed { j, op -> if (j == i) hit.copy(k = next) else op }
        }
    }

    /** ⭐ A tap at [x], [y], for the Mask window and Add objects both; null when nothing is there. ⚠ Blocking, as [segment] is. */
    fun tapped(ops: List<MaskOp>, x: Float, y: Float, segment: (Float, Float) -> com.abrah.nightmare.segment.SegmentModel.Segmentation?): Tapped? {
        // ⭐ An existing selection under the finger, newest first.
        val hit = ops.filterIsInstance<MaskOp.Tap>().lastOrNull { t ->
            segment(t.x, t.y)?.candidates?.getOrNull(t.k)?.let { covers(it, x, y) } == true
        }
        return segment(hit?.x ?: x, hit?.y ?: y)?.let { Tapped(hit, x, y, it) }
    }

    /** ⚠ Whether [alpha], stretched over the photo, covers the point. */
    fun covers(alpha: android.graphics.Bitmap, x: Float, y: Float): Boolean {
        if (x !in 0f..1f || y !in 0f..1f) return false
        val px = (x * alpha.width).toInt().coerceIn(0, alpha.width - 1)
        val py = (y * alpha.height).toInt().coerceIn(0, alpha.height - 1)
        return (alpha.getPixel(px, py) ushr 24) >= 128
    }
}

/**
 * The whole mask, as the ops that made it.
 *
 * ⚠ Ops rather than a bitmap, because that is what a workflow can store: a
 * saved graph carries this as a string param and re-rasterises at whatever size
 * the consumer wants.
 */
data class MaskState(
    val ops: List<MaskOp> = emptyList(),
    /**
     * ⚠ Grows TAPPED and PICKED regions outward before feathering — or
     * shrinks them when negative — and nothing else: a brush stroke is already
     * exactly the size the finger asked for, and growing it would be a second
     * invisible brush-size control fighting the real one. The node's default is
     * DreamUI's 10/512, which exists for segmenter regions that trace an
     * object's true edge and need slack ([MaskNode.GROW_DEFAULT]).
     */
    val growFrac: Float = 0f,
    /**
     * ⚠ Ramps the mask edge to zero over this fraction of the width. A soft
     * edge blends better once the backend downsamples to the 64×64 latent grid.
     */
    val featherFrac: Float = 0f,
) {
    val isEmpty: Boolean get() = ops.isEmpty()

    fun plus(op: MaskOp): MaskState = copy(ops = ops + op)
    fun dropLast(): MaskState = if (ops.isEmpty()) this else copy(ops = ops.dropLast(1))
    fun cleared(): MaskState = copy(ops = emptyList())

    /**
     * ⭐⭐ THE one join of the mask PICTURE (GitHub #179: picked in the editor or wired into `mask`) with this mask, for
     * the render, the mask editor and the Mask tile. [alpha] is [InpaintPixels.lumaAlpha]'s map, in the photo's terms.
     *
     * ⚠⚠ The rule (the owner's call, 2026-12-24: "Invert the whole mask, picture included"): the picture is a layer of
     * its own that stands JUST BEFORE THE FIRST [MaskOp.Invert], or last when there is none. So an Invert flips the
     * painting and the picture together, what is painted after it adds as always, and a second one flips it all back.
     * Its place is worked out from the ops and never stored, so WHEN the picture came does not matter: one picked after
     * the Invert, swapped for another, or wired and different on every run is flipped the same, and Undo needs nothing
     * new. ⚠ Until then it was always last, so Invert flipped the painting alone: with nothing painted that is the whole
     * frame, and the picture added to it changed nothing.
     */
    fun withMaskPicture(alpha: Bitmap?): MaskState {
        if (alpha == null) return this
        val picture = MaskOp.Layer(listOf(MaskOp.Placed(alpha, exact = true)))
        val at = ops.indexOfFirst { it is MaskOp.Invert }
        return if (at < 0) plus(picture) else copy(ops = ops.take(at) + picture + ops.drop(at))
    }

    /**
     * ⭐⭐ The whole state as ONE param string, because a graph param is a
     * string and a workflow has to round-trip.
     *
     * Format: ops joined by `;`, each `s<r>:x,y|x,y|…` (stroke), `e<r>:…`
     * (erase), `i` (invert) or `t<x>,<y>,<k>` (a tap), then `~<grow>,<feather>`.
     *
     * ⚠ Three decimals: 1/1000 of a 512 px edge is half a pixel, which is finer
     * than the anti-aliased brush can express — and the string is written into
     * an autosaved JSON file on every stroke, so the digits are not free.
     */
    fun encode(): String {
        val body = ops.joinToString(";") { op ->
            when (op) {
                is MaskOp.Invert -> "i"
                is MaskOp.Stroke -> "s" + strokeText(op.stroke)
                is MaskOp.Erase -> "e" + strokeText(op.stroke)
                is MaskOp.Tap -> "t${fmt(op.x)},${fmt(op.y)},${op.k}"
                // ⚠ The target's id, which is `[a-z]+` — no separator to escape.
                is MaskOp.Pick -> "p${op.target}"
                is MaskOp.Subject -> "a"
                is MaskOp.ObjectRing -> "o${op.id}"
                // ⚠ Never stored — see [MaskOp.Placed] and [MaskOp.Layer].
                is MaskOp.Placed, is MaskOp.Layer -> ""
            }
        }.split(";").filter { it.isNotEmpty() }.joinToString(";")
        return "$body~${fmt(growFrac)},${fmt(featherFrac)}"
    }

    private fun strokeText(s: MaskStrokeData): String =
        fmt(s.radiusFrac) + ":" + s.points.joinToString("|") { "${fmt(it.first)},${fmt(it.second)}" }

    private fun fmt(f: Float): String {
        val r = (f * 1000f).roundToInt() / 1000f
        return if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
    }

    companion object {
        /**
         * ⚠ Never throws. A param edited by hand, truncated, or written by an
         * older version must not take the canvas down with it — a mask that
         * comes back empty is recoverable, a crash on graph load is not.
         */
        fun decode(text: String?): MaskState {
            if (text.isNullOrBlank()) return MaskState()
            // ⭐⭐⭐ MEMOISED (2026-10-05). The inspector's `hiddenKnob` (once per
            // knob, every recomposition) and the canvas's `drawNode` (every
            // frame) decoded the same string over and over: 33% of the MAIN
            // thread in a simpleperf capture on the S25, growing with every
            // stroke — `toFloatOrNull` runs a regex per number. A [MaskState]
            // is immutable, so one parse per distinct string is exact.
            synchronized(decoded) { decoded[text] }?.let { return it }
            return parse(text).also { synchronized(decoded) { decoded[text] = it } }
        }

        /** ⚠ A handful: the inpaint nodes on the canvas plus the edit in flight. */
        private val decoded = object : LinkedHashMap<String, MaskState>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MaskState>?) = size > 16
        }

        private fun parse(text: String): MaskState {
            return try {
                val (bodyText, tail) = text.split("~").let {
                    it[0] to it.getOrNull(1).orEmpty()
                }
                val grow = tail.split(",").getOrNull(0)?.toFloatOrNull() ?: 0f
                val feather = tail.split(",").getOrNull(1)?.toFloatOrNull() ?: 0f
                val ops = bodyText.split(";").mapNotNull { part ->
                    when {
                        part.isBlank() -> null
                        part == "i" -> MaskOp.Invert
                        part == "a" -> MaskOp.Subject
                        part.startsWith("o") -> part.substring(1).toIntOrNull()?.let { MaskOp.ObjectRing(it) }
                        part.startsWith("p") ->
                            part.substring(1).takeIf { it.isNotBlank() }?.let { MaskOp.Pick(it) }
                        part.startsWith("t") -> part.substring(1).split(",").let { c ->
                            val x = c.getOrNull(0)?.toFloatOrNull()
                            val y = c.getOrNull(1)?.toFloatOrNull()
                            val k = c.getOrNull(2)?.toIntOrNull()
                            if (x == null || y == null || k == null) null else MaskOp.Tap(x, y, k)
                        }
                        part.startsWith("s") || part.startsWith("e") -> {
                            val stroke = parseStroke(part.substring(1)) ?: return@mapNotNull null
                            if (part[0] == 's') MaskOp.Stroke(stroke) else MaskOp.Erase(stroke)
                        }
                        else -> null
                    }
                }
                MaskState(ops, grow, feather)
            } catch (e: Exception) {
                MaskState()
            }
        }

        private fun parseStroke(text: String): MaskStrokeData? {
            val colon = text.indexOf(':')
            if (colon < 0) return null
            val r = text.substring(0, colon).toFloatOrNull() ?: return null
            val pts = text.substring(colon + 1).split("|").mapNotNull { p ->
                val c = p.split(",")
                val x = c.getOrNull(0)?.toFloatOrNull()
                val y = c.getOrNull(1)?.toFloatOrNull()
                if (x == null || y == null) null else x to y
            }
            return if (pts.isEmpty()) null else MaskStrokeData(pts, r)
        }
    }
}

/**
 * ⭐⭐⭐ **A mask is STORED in the photo's coordinates and PAINTED on the framed
 * one.** This is the conversion between the two, and it is the whole of it.
 *
 * ⚠⚠ Both halves are wanted and they are not the same space:
 *  - **Stored in the photo's** terms, so re-framing a shot moves the picture and
 *    the strokes together and a painted eye stays on the eye. The alternative
 *    ties a painting to whatever the crop happened to be when it was made.
 *  - **Painted on the framed** one, because that is the view the model sees —
 *    asked for 2026-09-15 as *"mask should track the crop"*.
 *
 * ⚠⚠⚠ Before this existed nothing converted, and NOTHING FAILED: a stroke
 * painted on the frame was stored as if it had been painted on the whole photo,
 * and [SdSampler] then put it through the crop a SECOND time. The repaint landed
 * further down the picture by exactly the frame's offset — eyes came out as lips
 * (reported 2026-09-16). ⇒ The editor's picture and the editor's coordinates are
 * one change, not two.
 *
 * [x], [y], [w], [h] are the crop's own params: the frame in fractions of the
 * source (x and y scale by its width and height). The whole picture
 * is `0, 0, 1, 1`, and every function here is then the identity.
 *
 * ⚠ A frame may hang OUTSIDE the photo (the padded case), so a converted point
 * may fall outside 0..1. That is correct and the rasteriser clips it; clamping
 * here would bend a stroke back inside a frame the user deliberately overhung.
 */
object MaskFraming {

    /**
     * A stroke painted on the frame, in the SOURCE's coordinates.
     *
     * ⚠ `radiusFrac` is a fraction of the WIDTH everywhere ([MaskRaster.drawStroke]),
     * so it scales by [w] alone — the same factor the x axis takes. A frame whose
     * pixel aspect differs from the picture it renders to would need two, but that
     * is the stretch case that distorts the photo too.
     */
    fun toSource(s: MaskStrokeData, x: Float, y: Float, w: Float, h: Float): MaskStrokeData =
        if (w <= 0f || h <= 0f) s
        else MaskStrokeData(
            s.points.map { (u, v) -> (x + u * w) to (y + v * h) },
            s.radiusFrac * w,
        )

    /** The inverse of [toSource]: a stored stroke as the frame sees it. */
    fun toFrame(s: MaskStrokeData, x: Float, y: Float, w: Float, h: Float): MaskStrokeData =
        if (w <= 0f || h <= 0f) s
        else MaskStrokeData(
            s.points.map { (px, py) -> ((px - x) / w) to ((py - y) / h) },
            s.radiusFrac / w,
        )

    /**
     * The whole stored mask as the frame sees it — what the editor draws over
     * the framed picture.
     *
     * ⚠ `grow` and `feather` are width fractions like the brush, so they scale
     * with it; leaving them alone would preview a softer edge than the render
     * produces by the crop's own factor. ⚠ [MaskOp.Invert] is pointwise, so it
     * survives the mapping untouched — inverting then cropping is cropping then
     * inverting.
     */
    fun toFrame(state: MaskState, x: Float, y: Float, w: Float, h: Float): MaskState =
        if (w <= 0f || h <= 0f) state
        else state.copy(
            ops = state.ops.map { op ->
                when (op) {
                    is MaskOp.Invert -> op
                    is MaskOp.Stroke -> MaskOp.Stroke(toFrame(op.stroke, x, y, w, h))
                    is MaskOp.Erase -> MaskOp.Erase(toFrame(op.stroke, x, y, w, h))
                    // ⚠ A point moves like a stroke's; a region's rect likewise.
                    is MaskOp.Tap -> MaskOp.Tap((op.x - x) / w, (op.y - y) / h, op.k)
                    // ⚠ A Pick has NO geometry to move — it is a name, and it
                    // is resolved to a [Placed] (which does) before this runs.
                    // One that reaches here unresolved has no parser behind it
                    // and draws nothing, which is the refusal's job to report.
                    is MaskOp.Pick -> op
                    // ⚠ Like a Pick: a name, resolved to a [Placed] before this runs.
                    is MaskOp.Subject -> op
                    // ⚠ Resolved before framing, like a Pick; one here draws nothing.
                    is MaskOp.ObjectRing -> op
                    is MaskOp.Placed -> op.copy(
                        x = (op.x - x) / w, y = (op.y - y) / h, w = op.w / w, h = op.h / h,
                    )
                    // ⚠ Resolved before framing; one that reaches here draws nothing.
                    is MaskOp.Layer -> MaskOp.Layer(toFrame(MaskState(op.ops), x, y, w, h).ops)
                }
            },
            growFrac = state.growFrac / w,
            featherFrac = state.featherFrac / w,
        )
}

object MaskRaster {

    /**
     * ⭐ The mask's display colour and strength — ONE pair for the editor, the
     * inpaint previews and the canvas node, so all three look the same
     * (2026-09-17: the node drew it white).
     */
    const val OVERLAY_RGB = 0xFF3B30
    const val OVERLAY_ALPHA = 140

    /**
     * ⭐ The colour of OUTPAINT padding — masked, and locked (2026-09-17). Blue
     * so it reads as a different thing from the red a finger painted: it cannot
     * be erased. ⚠ DreamUI's segment-palette blue.
     */
    const val PADDING_RGB = 0x2FB8FF

    /**
     * ⭐⭐ Everything outside [photo] forced WHITE, whatever the painting left
     * there — DreamUI's `forcePadding`.
     *
     * ⚠⚠ Enforced HERE, on the mask the model receives, rather than by refusing
     * input: the eraser, undo, invert and clear can each take mask away, and a
     * rule repeated in four places is missed in one. Outside the photo there is
     * nothing to keep. ⚠ [photo] is in fractions of [base]; mutates it.
     */
    /**
     * ⭐ The padding as it is DISPLAYED: translucent blue bands outside [photo]
     * (fractions of [base]), drawn into [base]. ⚠ ONE function for the canvas
     * node's preview and the inspector's thumbnail; the Compose editors draw
     * the same bands with `drawPadding` at the same colour and strength.
     */
    fun paintPadding(base: Bitmap, photo: Frame, alpha: Float = 0.55f) {
        val paint = android.graphics.Paint().apply {
            color = 0xFF000000.toInt() or PADDING_RGB
            this.alpha = (alpha * 255).toInt()
        }
        bands(base, photo, paint)
    }

    private fun bands(base: Bitmap, photo: Frame, paint: android.graphics.Paint) {
        val w = base.width.toFloat()
        val h = base.height.toFloat()
        val l = photo.left * w
        val t = photo.top * h
        val r = photo.right * w
        val b = photo.bottom * h
        val canvas = android.graphics.Canvas(base)
        canvas.drawRect(0f, 0f, w, t, paint)
        canvas.drawRect(0f, b, w, h, paint)
        canvas.drawRect(0f, t, l, b, paint)
        canvas.drawRect(r, t, w, b, paint)
    }

    fun forcePadding(base: Bitmap, photo: Frame) {
        bands(base, photo, android.graphics.Paint().apply { color = android.graphics.Color.WHITE })
    }

    /**
     * ⚠ 3-4 chamfer weights: an integer distance transform, straight vs
     * diagonal. Distances therefore come back in **thirds of a pixel**.
     */
    const val CH_STRAIGHT = 3
    const val CH_DIAGONAL = 4

    /**
     * Renders [state] at [w] x [h] as an opaque black/white bitmap.
     *
     * ⚠ Anti-aliased on purpose: the backend downsamples this to the latent
     * grid, where a soft edge blends better than a hard step.
     */
    fun rasterise(state: MaskState, w: Int, h: Int = w): Bitmap {
        val featherPx = state.featherFrac * w
        val growPx = state.growFrac * w
        if (featherPx > 0f && pictureInverted(state.ops)) return featheredByRuns(state, w, h)
        val combined = composite(state.ops, growPx, w, h)
        if (featherPx <= 0f) return combined
        if (!hasExact(state.ops)) return dilate(combined, 0f, featherPx)
        // ⚠⚠ [MaskOp.Placed.exact] ops are not feathered: everything ELSE is
        // feathered on its own, then laid under the unfeathered whole — which
        // still carries the exact ops with every Erase and Invert applied.
        val loose = dilate(composite(looseOps(state.ops), growPx, w, h), 0f, featherPx)
        return union(combined, loose)
    }

    /** ⚠ Whether an exact shape (a mask picture, [MaskState.withMaskPicture]; an object's ring) has an Invert after it. */
    private fun pictureInverted(ops: List<MaskOp>): Boolean {
        val at = ops.indexOfFirst { isExact(it) || (it is MaskOp.Layer && hasExact(it.ops)) }
        return at >= 0 && ops.drop(at).any { it is MaskOp.Invert }
    }

    /**
     * ⭐ [rasterise] for a feathered mask whose picture is inverted: the ops up to an Invert are drawn and feathered as
     * they are without one, and the Invert is then the exact complement of that, so a second gives the same bytes back.
     * ⚠⚠ The other way ([looseOps] feathered, then laid under the whole) cannot do it: without the picture, "nothing,
     * inverted" is the whole frame, and it covered the picture. After the Invert strokes are feathered on their own and
     * added, and an Erase rubs out what is there. ⚠ One feather pass per Invert, never one per stroke: the mask editor
     * draws this on the main thread.
     */
    private fun featheredByRuns(state: MaskState, w: Int, h: Int): Bitmap {
        val growPx = state.growFrac * w
        var acc: Bitmap? = null
        val run = mutableListOf<MaskOp>()

        fun flush() {
            if (run.isEmpty()) return
            val combined = composite(run, growPx, w, h, acc)
            val loose = dilate(composite(looseOps(run), growPx, w, h), 0f, state.featherFrac * w)
            acc = union(combined, loose)
            run.clear()
        }

        state.ops.forEach { op ->
            when (op) {
                is MaskOp.Invert -> {
                    flush()
                    acc = invert(acc, w, h)
                }
                else -> run += op
            }
        }
        flush()
        return acc ?: coverage(emptyList(), w, h)
    }

    private fun isExact(op: MaskOp) = op is MaskOp.Placed && op.exact

    /**
     * ⭐ A tapped or picked REGION — the only thing grow acts on. A stroke is
     * already the size the Size slider showed, and an exact op is shaped on
     * purpose ([MaskOp.Placed.exact]).
     */
    private fun isRegion(op: MaskOp) = op is MaskOp.Placed && !op.exact

    private fun hasExact(ops: List<MaskOp>): Boolean =
        ops.any { isExact(it) || (it is MaskOp.Layer && hasExact(it.ops)) }

    private fun looseOps(ops: List<MaskOp>): List<MaskOp> = ops.mapNotNull {
        when {
            isExact(it) -> null
            it is MaskOp.Layer -> MaskOp.Layer(looseOps(it.ops))
            else -> it
        }
    }

    /**
     * Additive ops unioned and [MaskOp.Erase] ops subtracted, **in the order
     * they were made**.
     *
     * ⚠⚠ Order matters because the eraser is not a filter over the finished
     * mask: rubbing something out and then painting it back has to leave it
     * painted, which a single subtractive pass at the end could not express. So
     * the ops are walked in sequence and split into runs at each erase.
     *
     * [start] is a mask already drawn that [ops] go on from ([featheredByRuns]); it is consumed.
     */
    private fun composite(ops: List<MaskOp>, growPx: Float, w: Int, h: Int, start: Bitmap? = null): Bitmap {
        var acc: Bitmap? = start
        val run = mutableListOf<MaskOp>()

        fun flush() {
            if (run.isEmpty()) return
            // ⚠⚠ Grow acts on tapped and picked REGIONS only ([isRegion]) —
            // and shrinks them when negative. Strokes and exact ops are drawn
            // at the size they were made.
            val regions = run.filter(::isRegion)
            var layer = coverage(run.filterNot(::isRegion), w, h)
            if (regions.isNotEmpty()) {
                val grown = coverage(regions, w, h).let {
                    when {
                        growPx > 0f -> dilate(it, growPx, 0f)
                        growPx < 0f -> erode(it, -growPx)
                        else -> it
                    }
                }
                layer = union(layer, grown)
            }
            acc = acc?.let { union(it, layer) } ?: layer
            run.clear()
        }

        ops.forEach { op ->
            when (op) {
                is MaskOp.Erase -> {
                    flush()
                    // ⚠ An erase over empty space is a no-op; allocating a black
                    // buffer to subtract from would only cost a pass.
                    acc?.let { subtract(it, op.stroke, w, h) }
                }
                // ⚠ Inverts what is masked SO FAR, then keeps going. Later
                // strokes add to the flipped mask, which is what makes
                // "invert, then tidy the edges" work — and is why it cannot be
                // a flag applied at the end.
                is MaskOp.Invert -> {
                    flush()
                    acc = invert(acc, w, h)
                }
                // ⭐ A layer is composited on its own and ADDED ([MaskOp.Layer]).
                is MaskOp.Layer -> {
                    flush()
                    val layer = composite(op.ops, growPx, w, h)
                    acc = acc?.let { union(it, layer) } ?: layer
                }
                else -> run += op
            }
        }
        flush()
        return acc ?: coverage(emptyList(), w, h)
    }

    /** Strokes composited into one black/white bitmap. */
    private fun coverage(ops: List<MaskOp>, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(android.graphics.Color.BLACK)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            color = android.graphics.Color.WHITE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            isDither = true
        }
        ops.filterIsInstance<MaskOp.Stroke>().forEach { drawStroke(canvas, paint, it.stroke, w, h) }
        // ⭐ Regions in the same run as strokes, so grow spreads them together.
        // ⚠ An ALPHA_8 bitmap draws in the PAINT's colour, so white it is.
        paint.style = Paint.Style.FILL
        ops.filterIsInstance<MaskOp.Placed>().forEach { r ->
            canvas.drawBitmap(
                r.alpha, null,
                android.graphics.RectF(r.x * w, r.y * h, (r.x + r.w) * w, (r.y + r.h) * h),
                paint,
            )
        }
        return bmp
    }

    /**
     * ⚠ Opaque BLACK rather than a porter-duff clear: this buffer is a
     * black/white coverage map, not an alpha channel, so black *is* "not
     * masked". Anti-aliased like every other stroke, so an erased edge is as
     * soft as a painted one.
     */
    private fun subtract(base: Bitmap, stroke: MaskStrokeData, w: Int, h: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            color = android.graphics.Color.BLACK
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            isDither = true
        }
        drawStroke(Canvas(base), paint, stroke, w, h)
    }

    private fun drawStroke(canvas: Canvas, paint: Paint, s: MaskStrokeData, w: Int, h: Int) {
        // ⚠ radiusFrac is WIDTH-relative everywhere, so it scales by w on both
        // axes; that is what keeps a round dab round on a non-square image.
        val stroke = s.radiusFrac * 2f * w
        if (s.points.size == 1) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(s.points[0].first * w, s.points[0].second * h, stroke / 2f, paint)
        } else {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke
            val path = Path().apply {
                moveTo(s.points[0].first * w, s.points[0].second * h)
                s.points.drop(1).forEach { lineTo(it.first * w, it.second * h) }
            }
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.FILL
        }
    }

    /** ⭐ The inverse of grow: the mask shrunk inward by [px]. */
    private fun erode(src: Bitmap, px: Float): Bitmap {
        val w = src.width
        val h = src.height
        return invert(dilate(invert(src, w, h), px, 0f), w, h)
    }

    private fun invert(src: Bitmap?, w: Int, h: Int): Bitmap {
        val px = IntArray(w * h)
        src?.getPixels(px, 0, w, 0, 0, w, h)
        src?.recycle()
        for (i in px.indices) {
            // ⚠ The buffer is opaque greyscale, so one channel is the coverage
            // and the other two follow it.
            val v = 255 - (px[i] and 0xFF)
            px[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(px, 0, w, 0, 0, w, h)
        }
    }

    /**
     * Pixel-wise max of two black-on-white masks. [top] is consumed.
     *
     * ⚠ LIGHTEN rather than plain over: both layers are opaque, so drawing one
     * on the other would replace the strokes with the other layer's black
     * background instead of unioning them.
     */
    private fun union(base: Bitmap, top: Bitmap): Bitmap {
        Canvas(base).drawBitmap(
            top, 0f, 0f,
            Paint(Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.LIGHTEN)
            },
        )
        top.recycle()
        return base
    }

    /**
     * Grows the mask outward by [growPx] and ramps it to zero over the next
     * [featherPx].
     *
     * ⚠ Both bands come from ONE distance transform, so the cost does not grow
     * with the radius — unlike iterated dilation, where a 32 px grow is 32
     * passes over the buffer.
     */
    private fun dilate(src: Bitmap, growPx: Float, featherPx: Float): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        src.recycle()

        val dist = seed(px, w, h)
        chamfer(dist, w, h)

        val grow = growPx * CH_STRAIGHT
        val band = featherPx * CH_STRAIGHT
        for (i in px.indices) {
            val d = dist[i].toFloat()
            val a = when {
                d <= grow -> 1f
                band <= 0f -> 0f
                else -> 1f - smoothstep(min((d - grow) / band, 1f))
            }
            val v = (a * 255f).roundToInt().coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(px, 0, w, 0, 0, w, h)
        }
    }

    /** Distance seed: 0 on painted pixels, "far" elsewhere. */
    fun seed(pixels: IntArray, w: Int, h: Int): IntArray {
        val far = Int.MAX_VALUE / 4
        return IntArray(pixels.size) { if ((pixels[it] and 0xFF) >= 128) 0 else far }
    }

    /** Two-pass 3-4 chamfer distance transform, in place. */
    fun chamfer(dist: IntArray, w: Int, h: Int) {
        fun at(x: Int, y: Int) = dist[y * w + x]
        for (y in 0 until h) {
            for (x in 0 until w) {
                var d = at(x, y)
                if (y > 0) {
                    d = min(d, at(x, y - 1) + CH_STRAIGHT)
                    if (x > 0) d = min(d, at(x - 1, y - 1) + CH_DIAGONAL)
                    if (x < w - 1) d = min(d, at(x + 1, y - 1) + CH_DIAGONAL)
                }
                if (x > 0) d = min(d, at(x - 1, y) + CH_STRAIGHT)
                dist[y * w + x] = d
            }
        }
        for (y in h - 1 downTo 0) {
            for (x in w - 1 downTo 0) {
                var d = at(x, y)
                if (y < h - 1) {
                    d = min(d, at(x, y + 1) + CH_STRAIGHT)
                    if (x > 0) d = min(d, at(x - 1, y + 1) + CH_DIAGONAL)
                    if (x < w - 1) d = min(d, at(x + 1, y + 1) + CH_DIAGONAL)
                }
                if (x < w - 1) d = min(d, at(x + 1, y) + CH_STRAIGHT)
                dist[y * w + x] = d
            }
        }
    }

    fun smoothstep(t: Float): Float = t * t * (3f - 2f * t)

    /**
     * The mask as a translucent tint for drawing OVER the photo.
     *
     * ⚠⚠ Rasterised rather than re-stroked. Once grow or feather is non-zero
     * the geometry and the rasterised mask are not the same picture, and
     * showing the geometry would mean previewing something other than what gets
     * sent.
     */
    fun overlay(state: MaskState, w: Int, h: Int, color: Int): Bitmap {
        val mask = rasterise(state, w, h)
        val px = IntArray(w * h)
        mask.getPixels(px, 0, w, 0, 0, w, h)
        mask.recycle()
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        for (i in px.indices) {
            val a = px[i] and 0xFF
            px[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(px, 0, w, 0, 0, w, h)
        }
    }

    /**
     * What fraction of the frame is masked. ⚠ Sampled, not exact: it is a readout.
     * ⚠ Sampled at the FRAME's shape ([sampleH] for its height): a dab is sized by the width on both axes, so a square
     * sample read a portrait frame's strokes up to h/w too high (review canvas-and-mask-5).
     */
    fun coverageFraction(state: MaskState, sampleW: Int = 96, sampleH: Int = sampleW): Float {
        if (state.isEmpty) return 0f
        val bmp = rasterise(state, sampleW, sampleH)
        val px = IntArray(sampleW * sampleH)
        bmp.getPixels(px, 0, sampleW, 0, 0, sampleW, sampleH)
        bmp.recycle()
        return px.count { (it and 0xFF) >= 128 }.toFloat() / px.size
    }

    /** ⭐ [coverageFraction] of a [frameW] x [frameH] frame, sampled 96 wide at the frame's shape: the readout's. */
    fun frameCoverage(state: MaskState, frameW: Int, frameH: Int): Float =
        coverageFraction(state, 96, (96f * frameH / frameW.coerceAtLeast(1)).roundToInt().coerceIn(1, 96 * 8))
}
