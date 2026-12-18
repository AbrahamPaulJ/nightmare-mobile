package com.abrah.nightmare

/**
 * ⭐⭐ The sizes of a MiniMax H3 Image edit (GitHub #149, `docs/MINIMAX-H3.md` §7b): the canvas it draws at and the size its
 * pictures are read at. Pure arithmetic, so the sheet, the flow and the run ([SdSampler]) cannot disagree.
 *
 * ⚠ The floor is the model's: a 1024x1024 edit smears on every encoder and both DiTs, the 32B on a PC included, and from
 * 1536x1536 up it is clean. ⚠ Text to image is untouched: 1024x1024 is fine there.
 */
internal object H3ImageEdit {
    /** ⭐ The least an edit draws: 1536x1536, in any shape. */
    const val MIN_PIXELS = 1536L * 1536L

    /** ⚠ The 64-px grid lands a shape a little under the floor; that much is let through. */
    private const val SLACK = 0.95

    /** ⭐ The short edge the photo is read at: at a 1536x1536 canvas 1024 took 303 s and 1536 took 545, the same picture (S25). */
    const val READ_EDGE = 1024

    /** ⚠ The engine resizes every reference to a short edge within 1024..2048 (`dit/100`), so no other size means anything. */
    val READ_EDGES = listOf("1024", "1536", "2048")
    private const val ENGINE_MAX_EDGE = 2048

    /** ⚠ For the `edit_bench` harness op only: another short edge for the photo, to A/B [READ_EDGE]. */
    @Volatile var probePhotoEdge: Int? = null

    fun isFor(family: Family?): Boolean = family == Family.H3IMAGE

    /**
     * ⭐⭐ Image to image: a photo below full strength with no reference is only where the render STARTS ([ContextKey.plainStart]).
     * ⚠ Read as a reference as well, 0.65 gave the photo back with a few patches of snow, in 447 s (S25, 2026-12-18). So it has
     * neither an edit's floor nor its cost. Anything else with a picture is an edit.
     */
    fun startsFrom(photo: Boolean, references: Boolean, denoise: Double): Boolean = photo && !references && denoise < 1.0

    /** ⭐ [node]'s answer to [startsFrom], for the launch key and the sheet. */
    fun startsFrom(node: Node): Boolean = startsFrom(
        node.inputs["image"] != null, REFERENCES.any { node.inputs[it] != null }, node.params["denoise"]?.toDoubleOrNull() ?: 1.0,
    )

    /** ⭐ Whether [node] is an H3 Image EDIT: a picture it reads, so this object's sizes apply. */
    fun edits(node: Node): Boolean = node.type == SdSampler.H3IMAGE.name &&
        (node.inputs["image"] != null || REFERENCES.any { node.inputs[it] != null }) && !startsFrom(node)

    private val REFERENCES = listOf("reference") + SdSampler.EXTRA_REFS

    /** ⭐ [w]x[h] as an edit draws it: itself at or over the floor, else the same shape grown to it on the DiT grid. */
    fun canvas(w: Int, h: Int): Res {
        val enough = MIN_PIXELS * SLACK
        if (w.toDouble() * h >= enough) return Res(w, h)
        val grow = kotlin.math.sqrt(MIN_PIXELS.toDouble() / (w.toDouble() * h))
        val max = ModelCatalog.ditMax(Family.H3IMAGE)
        var r = Res(ModelCatalog.ditSnap(Math.round(w * grow).toInt(), max), ModelCatalog.ditSnap(Math.round(h * grow).toInt(), max))
        // ⚠ A very long shape meets the side limit, or the grid rounds both edges down: the shorter edge makes it up.
        while (r.width.toDouble() * r.height < enough) {
            r = if (r.width >= r.height) r.copy(height = r.height + ModelCatalog.DIT_STEP) else r.copy(width = r.width + ModelCatalog.DIT_STEP)
        }
        return r
    }

    /** ⭐ The size a [w]x[h] picture is SENT at to be read at [edge]: its short edge brought down to it, never enlarged. */
    fun sentSize(w: Int, h: Int, edge: Int): Res {
        val short = minOf(w, h)
        if (short <= edge) return Res(w, h)
        val k = edge.toDouble() / short
        return Res(Math.round(w * k).toInt().coerceAtLeast(1), Math.round(h * k).toInt().coerceAtLeast(1))
    }

    /** ⭐ The pixels a sent picture adds to every DiT block: the engine's own resize (short edge 1024..2048, a 32-px grid). */
    fun readPixels(w: Int, h: Int): Long {
        val short = minOf(w, h).coerceAtLeast(1)
        val k = short.coerceIn(READ_EDGE, ENGINE_MAX_EDGE).toDouble() / short
        fun side(v: Int) = maxOf(32L, Math.rint(v * k / 32).toLong() * 32)
        return side(w) * side(h)
    }

    /** ⭐ What [max] pixels a block (the phone's, [ModelCatalog.ditMaxPixels]) leave for a canvas beside [read] pixels. */
    sealed interface Fit {
        object Ok : Fit
        /** The same shape at the largest size that fits. */
        data class Smaller(val size: Res) : Fit
        /** ⚠ Not even the floor fits: the pictures are too many or too large. */
        object TooManyPictures : Fit
    }

    fun fit(w: Int, h: Int, read: Long, max: Long): Fit {
        val room = max - read
        if (w.toLong() * h <= room) return Fit.Ok
        if (room < MIN_PIXELS * SLACK) return Fit.TooManyPictures
        val k = kotlin.math.sqrt(room.toDouble() / (w.toDouble() * h))
        // ⚠ Floored to the grid, so the suggestion itself always fits.
        fun down(v: Int) = ((v * k).toInt() / ModelCatalog.DIT_STEP * ModelCatalog.DIT_STEP).coerceAtLeast(ModelCatalog.DIT_MIN)
        val r = Res(down(w), down(h))
        // ⚠ …and is never under the floor, or the next run would only raise it again.
        val px = r.width.toLong() * r.height
        return if (px <= room && px >= MIN_PIXELS * SLACK) Fit.Smaller(r) else Fit.TooManyPictures
    }
}
