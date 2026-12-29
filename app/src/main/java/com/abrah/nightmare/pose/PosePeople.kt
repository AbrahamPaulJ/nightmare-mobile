package com.abrah.nightmare.pose

import android.content.Context
import android.graphics.Bitmap
import com.abrah.nightmare.segment.Segmenter

/**
 * ⭐ Whose pose a swap keeps: the people of a photo who stand in the mask, however it was made (tapped, picked, painted). Everybody is read once per
 * photo, so another stroke asks no model. ⚠ In a drawn picture the finder can miss people: then the mask's own pieces say where to read.
 */
object PosePeople {
    /** People read in one photo: each takes a pass of the pose model. */
    private const val MOST = 8
    /** The share of a person's joints that must lie in the mask: a neighbour's arm in it is not the neighbour. */
    private const val INSIDE = .5f
    /** A piece of the mask smaller than this share of the largest is a crumb. */
    private const val CRUMB = .1
    private const val BODY = 17

    private class Known(val photo: String, val all: List<FloatArray>)
    @Volatile private var known: Known? = null
    /** …and what the pieces of a mask gave, by the mask. */
    private val pieces = object : LinkedHashMap<String, List<FloatArray>>(4, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<FloatArray>>?) = size > 8
    }

    /** The 133 points (x, y, score, in [photo]'s pixels) of each person in [mask] ([w] by [h], any size); empty for nobody. ⚠ Blocking, seconds the first time. */
    fun inMask(context: Context, photo: Bitmap, mask: BooleanArray, w: Int, h: Int): List<FloatArray> = inMask(
        Segmenter.photoKey(photo).toString(), photo.width, photo.height, mask, w, h, { boxesForTest?.invoke() ?: WholeBodyPose.boxes(context, photo) },
    ) { pointsForTest?.invoke(it) ?: WholeBodyPose.points(context, photo, it) }

    /** ⚠ Tests only: the two models. */
    internal var boxesForTest: (() -> List<FloatArray>)? = null
    internal var pointsForTest: ((FloatArray) -> FloatArray)? = null

    @Synchronized
    internal fun inMask(
        photo: String, pw: Int, ph: Int, mask: BooleanArray, w: Int, h: Int, boxes: () -> List<FloatArray>?, points: (FloatArray) -> FloatArray?,
    ): List<FloatArray> {
        if (mask.none { it }) return emptyList()
        try {
            val all = known?.takeIf { it.photo == photo }?.all ?: run {
                val found = boxes() ?: return emptyList()
                found.sortedByDescending { (it[2] - it[0]) * (it[3] - it[1]) }.take(MOST).map { points(it) ?: return emptyList() }
                    .also { known = Known(photo, it) }
            }
            fun inside(p: FloatArray) = share(p, mask, w, h, pw, ph) >= INSIDE
            all.filter(::inside).takeIf { it.isNotEmpty() }?.let { return it }
            val key = "$photo ${mask.contentHashCode()}"
            pieces[key]?.let { return it }
            return pieceBoxes(mask, w, h).map { b ->
                points(floatArrayOf(b[0] * pw / w, b[1] * ph / h, b[2] * pw / w, b[3] * ph / h)) ?: return emptyList()
            }.filter(::inside).also { pieces[key] = it }
        } finally { WholeBodyPose.trim() }
    }

    /** ⚠ Pure: of the body's joints that were seen, the share in [mask]. 0 for fewer than five: that is nobody. */
    internal fun share(p: FloatArray, mask: BooleanArray, w: Int, h: Int, pw: Int, ph: Int): Float {
        var seen = 0; var inside = 0
        for (i in 0 until BODY) {
            if (p[i * 3 + 2] < OpenPoseRender.WHOLE_BODY_THRESHOLD) continue
            seen++
            val x = (p[i * 3] * w / pw).toInt(); val y = (p[i * 3 + 1] * h / ph).toInt()
            if (x in 0 until w && y in 0 until h && mask[y * w + x]) inside++
        }
        return if (seen < 5) 0f else inside.toFloat() / seen
    }

    /** ⚠ Pure: the boxes (x0, y0, x1, y1) of [mask]'s pieces, the largest first. */
    internal fun pieceBoxes(mask: BooleanArray, w: Int, h: Int): List<FloatArray> {
        val (id, sizes) = Masks.pieces(mask, w, h, corners = true)
        val most = sizes.drop(1).maxOrNull() ?: return emptyList()
        val box = Array(sizes.size) { floatArrayOf(w.toFloat(), h.toFloat(), 0f, 0f) }
        for (i in id.indices) if (id[i] != 0) box[id[i]].let { b ->
            val x = (i % w).toFloat(); val y = (i / w).toFloat()
            if (x < b[0]) b[0] = x
            if (y < b[1]) b[1] = y
            if (x + 1 > b[2]) b[2] = x + 1
            if (y + 1 > b[3]) b[3] = y + 1
        }
        return (1 until sizes.size).filter { sizes[it] >= CRUMB * most }.sortedByDescending { sizes[it] }.take(MOST).map { box[it] }
    }

    /** ⚠ Tests only. */
    internal fun forget() = synchronized(this) { known = null; pieces.clear(); boxesForTest = null; pointsForTest = null }
}
