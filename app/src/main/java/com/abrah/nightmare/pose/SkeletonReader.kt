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
 */
object SkeletonReader {

    private class Dot(val joint: Int, val x: Float, val y: Float, val r: Float)

    fun people(picture: android.graphics.Bitmap): List<Pose> {
        val px = IntArray(picture.width * picture.height)
        picture.getPixels(px, 0, picture.width, 0, 0, picture.width, picture.height)
        return people(px, picture.width, picture.height)
    }

    /** ⚠ Pure. */
    fun people(px: IntArray, w: Int, h: Int): List<Pose> {
        // 1..18 a joint's full colour, 101..117 a limb's darker one, 0 neither.
        val kind = ByteArray(px.size) { kindOf(px[it]).toByte() }
        val dots = dots(kind, w, h)
        class Link(val limb: Int, val a: Int, val b: Int, val score: Float)
        val links = ArrayList<Link>()
        for ((i, l) in OpenPoseRender.LIMBS.withIndex()) {
            for (a in dots.indices) if (dots[a].joint == l[0]) for (b in dots.indices) if (dots[b].joint == l[1]) {
                val s = drawn(kind, w, h, dots[a], dots[b], i)
                if (s >= ENOUGH) links += Link(i, a, b, s)
            }
        }
        // The best drawn first; a dot has one limb of each kind.
        val group = IntArray(dots.size) { it }
        fun root(i: Int): Int { var r = i; while (group[r] != r) r = group[r]; return r }
        val linked = BooleanArray(dots.size)
        val used = HashSet<Int>()
        for (l in links.sortedByDescending { it.score }) {
            val ka = l.limb * 100_000 + l.a
            val kb = (l.limb + OpenPoseRender.LIMBS.size) * 100_000 + l.b
            if (ka in used || kb in used) continue
            val ra = root(l.a); val rb = root(l.b)
            // ⚠ Never two left hands on one person: a limb that would join them belongs to the crossing one.
            if (ra != rb) {
                val mine = dots.indices.filter { root(it) == ra }.map { dots[it].joint }
                if (dots.indices.any { root(it) == rb && dots[it].joint in mine }) continue
                group[rb] = ra
            }
            used += ka; used += kb
            linked[l.a] = true; linked[l.b] = true
        }
        return dots.indices.filter { linked[it] }.groupBy { root(it) }.values.map { of ->
            Pose().also { p -> for (d in of) p.set(dots[d].joint, (dots[d].x + .5f) / w, (dots[d].y + .5f) / h) }
        }
    }

    private const val ENOUGH = .4f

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
