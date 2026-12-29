package com.abrah.nightmare.pose

import com.abrah.nightmare.pose.OpenPoseRender.Pose
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * ⭐ The people in a picture that already IS an OpenPose skeleton ([PoseDetector.looksLikeSkeleton]), as the joints it was drawn from.
 * For a control model that reads no skeleton ([DepthFigure]): one ready-made picture then serves both.
 *
 * ⚠ Everybody has the same 18 colours, and a hand's dots have a knee's blue. So a dot is a joint only where the limb that belongs
 * to it, in that limb's own darker colour, runs to a dot of the other end. That is also what tells one person from the next.
 *
 * ⭐ A picture made smaller has dots of a few pixels whose rims drift into the next joint's colour: one knee was 8 px of a hip's colour
 * and 5 of its own, and a body fell into five pieces. [read] then goes by hue, and lets the limbs say which of the near joints a dot is.
 */
object SkeletonReader {

    /** [spot]: which patch of colour a soft dot is a reading of (-1: the only one there is), [off] how far that joint's colour is from it, 0..255. */
    private class Dot(val joint: Int, val x: Float, val y: Float, val r: Float, val spot: Int = -1, val off: Float = 0f)

    fun people(picture: android.graphics.Bitmap): List<Pose> {
        val px = IntArray(picture.width * picture.height)
        picture.getPixels(px, 0, picture.width, 0, 0, picture.width, picture.height)
        return people(px, picture.width, picture.height)
    }

    /** ⚠ Pure. */
    fun people(px: IntArray, w: Int, h: Int): List<Pose> {
        val sharp = tidy(read(px, w, h, soft = false), w, h)
        if (sharp.isNotEmpty() && sharp.all { p -> (0..13).all { p.present[it] } }) return sharp
        val soft = tidy(read(px, w, h, soft = true), w, h)
        if (soft.isEmpty()) return sharp
        // ⚠ [softDots] leaves large dots out: a person drawn larger than the others is in the sharp reading alone, no joint of theirs near a soft one.
        val both = soft + sharp.filter { p ->
            joints(p).none { i -> soft.any { q -> joints(q).any { j -> kotlin.math.hypot((p.x[i] - q.x[j]) * w, (p.y[i] - q.y[j]) * h) <= RIM } } }
        }
        // ⚠ Fuller by a limb or more, or the same joints in fewer pieces: else a sharp picture stays as it was read. Below 0 for one arm alone,
        // so an empty reading is never held against it.
        fun worth(of: List<Pose>) = of.sumOf { it.count } - 4 * of.size
        return if (worth(both) > worth(sharp)) both else sharp
    }

    private fun joints(p: Pose) = (0 until OpenPoseRender.JOINTS).filter { p.present[it] }

    private fun read(px: IntArray, w: Int, h: Int, soft: Boolean): List<Pose> {
        // 1..18 a joint's full colour, 101..117 a limb's darker one, 0 neither.
        val kind = ByteArray(px.size) { (if (soft) softKindOf(px[it]) else kindOf(px[it])).toByte() }
        val dots = if (soft) softDots(px, kind, w, h) else dots(kind, w, h)
        class Link(val limb: Int, val a: Int, val b: Int, val score: Float)
        val links = ArrayList<Link>()
        for ((i, l) in OpenPoseRender.LIMBS.withIndex()) {
            for (a in dots.indices) if (dots[a].joint == l[0]) for (b in dots.indices) if (dots[b].joint == l[1]) {
                if (dots[a].spot >= 0 && dots[a].spot == dots[b].spot) continue
                val s = drawn(kind, w, h, dots[a], dots[b], i)
                if (s >= if (soft) SOFT_ENOUGH else ENOUGH) links += Link(i, a, b, s - OFF_COLOUR * (dots[a].off + dots[b].off) / 85f)
            }
        }
        // The best drawn first; a dot has one limb of each kind.
        val group = IntArray(dots.size) { it }
        fun root(i: Int): Int { var r = i; while (group[r] != r) r = group[r]; return r }
        val linked = BooleanArray(dots.size)
        val used = HashSet<Int>()
        val reading = HashMap<Int, Int>()
        for (l in links.sortedByDescending { it.score }) {
            val ka = l.limb * 100_000 + l.a
            val kb = (l.limb + OpenPoseRender.LIMBS.size) * 100_000 + l.b
            if (ka in used || kb in used) continue
            // ⚠ A soft dot is one joint: once a limb has said which, its other readings are over.
            if ((reading[dots[l.a].spot] ?: l.a) != l.a || (reading[dots[l.b].spot] ?: l.b) != l.b) continue
            val ra = root(l.a); val rb = root(l.b)
            // ⚠ Never two left hands on one person: a limb that would join them belongs to the crossing one.
            if (ra != rb) {
                val mine = dots.indices.filter { root(it) == ra }.map { dots[it].joint }
                if (dots.indices.any { root(it) == rb && dots[it].joint in mine }) continue
                group[rb] = ra
            }
            used += ka; used += kb
            linked[l.a] = true; linked[l.b] = true
            for (d in intArrayOf(l.a, l.b)) if (dots[d].spot >= 0) reading[dots[d].spot] = d
        }
        return dots.indices.filter { linked[it] }.groupBy { root(it) }.values.map { of ->
            Pose().also { p -> for (d in of) p.set(dots[d].joint, (dots[d].x + .5f) / w, (dots[d].y + .5f) / h) }
        }
    }

    /**
     * ⭐ Two things a dot's rim does to a reading. Its pixels have the next joint's colour, so a second person appears whose every joint lies on
     * the first one's: nobody. And a nose painted over by the lines to the eyes leaves them a face without a body: it goes to the nearest neck.
     */
    private fun tidy(of: List<Pose>, w: Int, h: Int): List<Pose> {
        fun apart(a: Pose, i: Int, b: Pose, j: Int) = kotlin.math.hypot((a.x[i] - b.x[j]) * w, (a.y[i] - b.y[j]) * h)
        val real = ArrayList<Pose>()
        for (p in of.sortedByDescending { it.count }) {
            if (real.none { q -> joints(p).all { i -> joints(q).any { j -> apart(p, i, q, j) <= RIM } } }) real += p
        }
        val (faces, bodies) = real.partition { p -> joints(p).all { it >= FACE } }
        return bodies + faces.filter { f ->
            val body = bodies.filter { b ->
                b.present[1] && joints(f).none { b.present[it] } && run {
                    val wide = intArrayOf(2, 5).filter { b.present[it] }.maxOfOrNull { apart(b, it, b, 1) } ?: 0f
                    joints(f).all { apart(f, it, b, 1) <= 3 * wide }
                }
            }.minByOrNull { b -> joints(f).maxOf { apart(f, it, b, 1) } }
            if (body != null) for (i in joints(f)) body.set(i, f.x[i], f.y[i])
            body == null
        }
    }

    private const val FACE = 14
    private const val RIM = 8f
    private const val ENOUGH = .4f
    private const val SOFT_ENOUGH = .55f
    /** What a dot a whole colour step (85) off its joint's takes from the limb that says so. */
    private const val OFF_COLOUR = .35f

    /** Joints apart by 85 in a channel and limbs by 51: nearer than half of that is the colour, a JPEG's or a resize's drift included. */
    private fun kindOf(p: Int): Int {
        val r = p shr 16 and 0xFF; val g = p shr 8 and 0xFF; val b = p and 0xFF
        val top = max(r, max(g, b))
        if (top < 110 || min(r, min(g, b)) > 60) return 0
        val full = top >= 205
        var best = 0
        var at = if (full) 42 else 25
        for (i in 0 until OpenPoseRender.JOINTS) {
            val c = OpenPoseRender.jointColour(i)
            fun ch(s: Int) = (c shr s and 0xFF).let { if (full) it else (it * .6f).toInt() }
            val d = max(abs(r - ch(16)), max(abs(g - ch(8)), abs(b - ch(0))))
            if (d < at) { at = d; best = if (full) i + 1 else if (i < OpenPoseRender.LIMBS.size) i + 101 else 0 }
        }
        return best
    }

    /** ⭐ [kindOf] by hue, however dark: fading into black takes a colour's light, not its hue. */
    private fun softKindOf(p: Int): Int {
        val r = p shr 16 and 0xFF; val g = p shr 8 and 0xFF; val b = p and 0xFF
        val top = max(r, max(g, b)); val low = min(r, min(g, b))
        if (top - low < 70 || low * 3 > top) return 0
        fun pure(c: Int) = (c - low) * 255 / (top - low)
        var best = -1; var at = 44f
        for (i in 0 until OpenPoseRender.JOINTS) {
            val d = off(i, pure(r).toFloat(), pure(g).toFloat(), pure(b).toFloat())
            if (d < at) { at = d; best = i }
        }
        return if (best < 0) 0 else if (top >= SOFT_DOT) best + 1 else if (best < OpenPoseRender.LIMBS.size) best + 101 else 0
    }

    /** ⚠ Between a limb's light (153) and a dot's (255), nearer the limb's: a small dot has no pixel left that is all dot. */
    private const val SOFT_DOT = 178

    private fun off(joint: Int, r: Float, g: Float, b: Float): Float {
        val c = OpenPoseRender.jointColour(joint)
        return max(abs(r - (c shr 16 and 0xFF)), max(abs(g - (c shr 8 and 0xFF)), abs(b - (c and 0xFF))))
    }

    /** ⭐ A patch of any dot's colours together, as each joint whose colour is not far from its brighter half's. */
    private fun softDots(px: IntArray, kind: ByteArray, w: Int, h: Int): List<Dot> {
        val seen = BooleanArray(kind.size)
        val stack = IntArray(kind.size)
        val patch = IntArray(144)
        val out = ArrayList<Dot>()
        for (start in kind.indices) {
            if (seen[start] || kind[start] !in 1..OpenPoseRender.JOINTS) continue
            var n = 0; var sx = 0L; var sy = 0L
            var x0 = w; var x1 = 0; var y0 = h; var y1 = 0
            var top = 0
            stack[top++] = start; seen[start] = true
            while (top > 0) {
                val i = stack[--top]
                val x = i % w; val y = i / w
                if (n < patch.size) patch[n] = px[i]
                n++; sx += x; sy += y
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
                for (ny in max(0, y - 1)..min(h - 1, y + 1)) for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
                    val j = ny * w + nx
                    if (!seen[j] && kind[j] in 1..OpenPoseRender.JOINTS) { seen[j] = true; stack[top++] = j }
                }
            }
            val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
            // ⚠ Larger is a dot [dots] reads, or no dot at all.
            if (n < 2 || max(bw, bh) > 12 || max(bw, bh) > 3 * min(bw, bh)) continue
            val bright = patch.take(n).sortedByDescending { p -> max(p shr 16 and 0xFF, max(p shr 8 and 0xFF, p and 0xFF)) }.take(max(1, n / 2))
            val rgb = FloatArray(3) { c -> bright.map { p -> p shr (16 - 8 * c) and 0xFF }.average().toFloat() }
            val low = rgb.min(); val high = rgb.max()
            for (c in 0..2) rgb[c] = (rgb[c] - low) * 255 / (high - low)
            for (j in 0 until OpenPoseRender.JOINTS) {
                val d = off(j, rgb[0], rgb[1], rgb[2])
                if (d <= 90) out += Dot(j, sx.toFloat() / n, sy.toFloat() / n, max(bw, bh) / 2f, start, d)
            }
        }
        return out.groupBy { it.joint }.values.flatMap { same -> same.sortedByDescending { it.r }.take(MOST) }
    }

    private fun dots(kind: ByteArray, w: Int, h: Int): List<Dot> {
        val seen = BooleanArray(kind.size)
        val stack = IntArray(kind.size)
        val out = ArrayList<Dot>()
        for (start in kind.indices) {
            val k = kind[start].toInt()
            if (seen[start] || k !in 1..OpenPoseRender.JOINTS) continue
            var n = 0; var sx = 0L; var sy = 0L
            var x0 = w; var x1 = 0; var y0 = h; var y1 = 0
            var top = 0
            stack[top++] = start; seen[start] = true
            while (top > 0) {
                val i = stack[--top]
                val x = i % w; val y = i / w
                n++; sx += x; sy += y
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
                for (ny in max(0, y - 1)..min(h - 1, y + 1)) for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
                    val j = ny * w + nx
                    if (!seen[j] && kind[j].toInt() == k) { seen[j] = true; stack[top++] = j }
                }
            }
            val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
            // ⚠ A finger's line can have a joint's colour: long and thin, where a dot is round, or part of a round one.
            if (n < 6 || max(bw, bh) > 3 * min(bw, bh) || n < .35f * bw * bh) continue
            out += Dot(k - 1, sx.toFloat() / n, sy.toFloat() / n, max(bw, bh) / 2f)
        }
        return out.groupBy { it.joint }.values.flatMap { same -> same.sortedByDescending { it.r }.take(MOST) }
    }

    /** ⚠ A crowd's worth of one colour: more is noise, and each pair is looked at. */
    private const val MOST = 40

    /** How much of the way from [a] to [b] has limb [limb]'s colour. Another limb or joint over it counts half: it may be under there. */
    private fun drawn(kind: ByteArray, w: Int, h: Int, a: Dot, b: Dot, limb: Int): Float {
        var got = 0f
        val steps = 13
        for (s in 0 until steps) {
            val t = .14f + .72f * s / (steps - 1)
            val x = (a.x + (b.x - a.x) * t).toInt().coerceIn(0, w - 1)
            val y = (a.y + (b.y - a.y) * t).toInt().coerceIn(0, h - 1)
            val k = kind[y * w + x].toInt()
            got += if (k == limb + 101) 1f else if (k != 0) .5f else 0f
        }
        return got / steps
    }
}
