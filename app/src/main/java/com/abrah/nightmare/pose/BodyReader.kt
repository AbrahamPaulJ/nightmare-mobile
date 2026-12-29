package com.abrah.nightmare.pose

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.abrah.nightmare.segment.ParseModel
import com.abrah.nightmare.segment.Parser
import com.abrah.nightmare.segment.SegmentModel
import com.abrah.nightmare.segment.Segmenter
import kotlin.math.abs

/**
 * ⭐ A drawn person read for [BodyMeasure] with three tools the app has: DWPose and its people finder (joints), the Auto Segmenter (clothes and
 * hair), Segment Anything 2.1 (the outline). On the processor, one after the other, each let go before the next opens.
 */
object BodyReader {
    private const val TAG = "BodyReader"

    /** The three tools' passes, so that a test can stand in for them. */
    internal class Tools(
        val points: (Context, Bitmap, () -> Unit) -> FloatArray? = WholeBodyPose::largest,
        val labels: (Context, Bitmap) -> ParseModel.Labels? = Parser::map,
        val masks: (Context, Bitmap, List<Pair<Float, Float>>, () -> Unit, (Int, SegmentModel.Logits) -> Unit) -> Boolean = Segmenter::logits,
    )

    /**
     * ⚠ Blocking, a few seconds. [step]: 1 to 3 as each tool starts and between its passes; it may throw to stop, so a Cancel waits for one pass at most (SAM's
     * encoder, about a second). Null when a tool is not installed or failed.
     */
    fun read(context: Context, picture: Bitmap, step: (Int) -> Unit = {}): BodyMeasure.Reading? = read(context, picture, Tools(), step)

    internal fun read(context: Context, picture: Bitmap, tools: Tools, step: (Int) -> Unit): BodyMeasure.Reading? {
        val t0 = System.currentTimeMillis()
        val w = picture.width; val h = picture.height
        step(1)
        val p = try { tools.points(context, picture) { step(1) } } finally { WholeBodyPose.trim() } ?: return null
        step(2)
        val labels = try { tools.labels(context, picture) } finally { Parser.trim() } ?: return null
        val t2 = System.currentTimeMillis()
        step(3)
        val some = BodyOutline.dressed(labels, w, h)
        val taps = BodyOutline.taps(p, w, h)
        val sam = BodyOutline.Collector(some, w, h, p)
        val used = try { tools.masks(context, picture, taps.map { (x, y) -> x / w to y / h }, { step(3) }) { i, m -> step(3); sam.add(taps[i], m) } } finally { Segmenter.trim() }
        if (!used) return null
        val outline = sam.outline(taps)
        step(3)
        val r = BodyMeasure.read(p, outline, w, h, BodyMeasure.Labels(labels.probs, labels.w, labels.h, w, h))
        Log.i(TAG, "read in ${System.currentTimeMillis() - t0} ms (outline ${System.currentTimeMillis() - t2}), ${sam.kept} of ${taps.size} taps kept, ${if (r.ok) "ok" else r.why.joinToString()}")
        return r
    }
}

/** ⭐ The outline out of SAM's masks and the clothes reader's person. ⚠ Pure, a port of `reader.py`. */
internal object BodyOutline {

    /** The clothes reader's person: neither background nor a bag. */
    fun dressed(l: ParseModel.Labels, w: Int, h: Int): BooleanArray {
        val at = BodyMeasure.Labels(l.probs, l.w, l.h, w, h)
        return BooleanArray(w * h) { at.at(BodyMeasure.NOBODY, it % w, it / w) < .5 }
    }

    /** Where SAM is tapped: down the trunk first, the middle of every limb that was seen, the face. In pixels. */
    fun taps(p: FloatArray, w: Int, h: Int): List<Pair<Float, Float>> {
        fun ok(vararg i: Int) = i.all { p[it * 3 + 2] >= .3f }
        fun mid(a: Int, b: Int) = (p[a * 3] + p[b * 3]) / 2 to (p[a * 3 + 1] + p[b * 3 + 1]) / 2
        val out = ArrayList<Pair<Float, Float>>()
        if (ok(5, 6, 11, 12)) {
            val c = mid(5, 6); val q = mid(11, 12)
            for (k in floatArrayOf(.25f, .6f, .95f)) out += c.first + (q.first - c.first) * k to c.second + (q.second - c.second) * k
        }
        for ((a, b) in listOf(5 to 7, 7 to 9, 6 to 8, 8 to 10, 11 to 13, 13 to 15, 12 to 14, 14 to 16)) if (ok(a, b)) out += mid(a, b)
        if (ok(0)) {
            out += p[0] to p[1]
            out += p[0] to p[1] - .6f * abs(p[1] - mid(5, 6).second)
        }
        return out.filter { (x, y) -> x >= 0 && x < w && y >= 0 && y < h }
    }

    /** SAM's masks put together: of each tap's the largest that stays inside the clothes reader's person, a little fatter. */
    class Collector(private val some: BooleanArray, private val w: Int, private val h: Int, points: FloatArray) {
        private val near = BodyMeasure.mayBe(points, some, Masks.grown(some, w, h, 12), w, h)
        private val all = BooleanArray(w * h)
        var kept = 0; private set

        fun add(tap: Pair<Float, Float>, m: SegmentModel.Logits) {
            val at = tap.second.toInt() * w + tap.first.toInt()
            var best: BooleanArray? = null
            var most = 0
            for (mask in m.masks) {
                val on = onPicture(mask, m, w, h)
                if (!on[at]) continue
                var n = 0; var inside = 0
                for (i in on.indices) if (on[i]) { n++; if (near[i]) inside++ }
                if (n < 50 || inside < .9 * n || n <= most) continue
                best = on
                most = n
            }
            best?.let { b -> kept++; for (i in b.indices) if (b[i]) all[i] = true }
        }

        /**
         * ⚠ SAM misses a sleeve now and then, and the clothes reader's edge is coarse: where both know the person SAM's edge counts, what SAM left
         * out comes from the other. Then the one piece the trunk's [taps] lie on, small gaps closed.
         */
        fun outline(taps: List<Pair<Float, Float>>): BooleanArray {
            val m = if (kept == 0) some else Masks.shrunk(some, w, h, 2).also { s -> for (i in s.indices) s[i] = s[i] || all[i] }
            return Masks.shrunk(Masks.grown(piece(m, w, h, taps.take(3)), w, h, 2), w, h, 2)
        }
    }

    /** A mask of SAM's grid at the picture's size: the edge lies where its smoothed value crosses 0. */
    private fun onPicture(mask: FloatArray, m: SegmentModel.Logits, w: Int, h: Int): BooleanArray {
        val d = m.size
        val x0 = IntArray(w); val ax = FloatArray(w)
        for (x in 0 until w) ((x + .5f) / w * m.fx * d - .5f).coerceIn(0f, d - 1.001f).let { x0[x] = it.toInt(); ax[x] = it - it.toInt() }
        val out = BooleanArray(w * h)
        for (y in 0 until h) {
            val fy = ((y + .5f) / h * m.fy * d - .5f).coerceIn(0f, d - 1.001f)
            val r = fy.toInt() * d; val ay = fy - fy.toInt()
            for (x in 0 until w) {
                val i = r + x0[x]; val a = ax[x]
                val up = mask[i] + (mask[i + 1] - mask[i]) * a
                val low = mask[i + d] + (mask[i + d + 1] - mask[i + d]) * a
                out[y * w + x] = up + (low - up) * ay > 0f
            }
        }
        return out
    }

    /** The connected piece most of [taps] lie on; on none, the largest. */
    fun piece(m: BooleanArray, w: Int, h: Int, taps: List<Pair<Float, Float>>): BooleanArray {
        val id = IntArray(m.size)
        val sizes = arrayListOf(0)
        val stack = IntArray(m.size)
        for (s in m.indices) {
            if (!m[s] || id[s] != 0) continue
            val n = sizes.size
            var top = 0; var count = 0
            stack[top++] = s; id[s] = n
            while (top > 0) {
                val i = stack[--top]; count++
                val x = i % w; val y = i / w
                for (yy in maxOf(0, y - 1)..minOf(h - 1, y + 1)) for (xx in maxOf(0, x - 1)..minOf(w - 1, x + 1)) {
                    val j = yy * w + xx
                    if (m[j] && id[j] == 0) { id[j] = n; stack[top++] = j }
                }
            }
            sizes += count
        }
        if (sizes.size == 1) return m
        val hit = taps.map { (x, y) -> id[y.toInt() * w + x.toInt()] }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: 0
        val keep = if (hit != 0) hit else (1 until sizes.size).maxBy { sizes[it] }
        return BooleanArray(m.size) { id[it] == keep }
    }
}
