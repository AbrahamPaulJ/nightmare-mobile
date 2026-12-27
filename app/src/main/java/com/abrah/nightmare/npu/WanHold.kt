package com.abrah.nightmare.npu

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * ⭐⭐ Keep colours, on a clip of one part (GitHub #224) and of several ([join]): each frame's drift measured on what the picture still shows, and undone.
 *
 * The drift, read off the parts of a tester's clips that did not move: dark tones are crushed and bright ones stay (24 → 9,
 * 40 → 20, 80 → 58, 160 → 157, 205 → 206), green and blue more than red, so a clip gets darker AND redder.
 *
 * ⚠ Not the whole frame's mean and spread, as before: those move with what is IN the frame. A change past 20 % was
 * taken for a new scene and let go, and the clips that drift most pass that (the tester's went to 54 % of its brightness, and
 * was "held" to 60). Here a small copy of the frame is laid over the first one's, block by block, and only blocks that show
 * the same thing say how a level moved. Once too few are left, a later frame, whose own curve is known, is the reference.
 *
 * ⭐ Real light is told by the BRIGHT parts, which drift leaves alone: up to [DRIFT] darker is held, from [REAL] on
 * nothing is brought back, and in between it eases over, so no frame jumps. ⚠ Two real changes look the same as drift and are
 * held: a slow fade of less than [DRIFT], and a scene that gets darker, however much, while a window or a lamp in it stays lit.
 * The switch is for those.
 */
class WanHold(private val w: Int, private val h: Int) {
    private val scale = maxOf(maxOf(w, h).toFloat() / GRID, 1f)
    private val gw = (w / scale).roundToInt()
    private val gh = (h / scale).roundToInt()
    private val n = gw * gh

    private var anchor: Small? = null
    private var ref: Small? = null
    private var prev: Small? = null
    private var off = false
    private var age = 0
    private var part = 1f

    /** What to add at each of [KNOTS], per channel: as last measured, the drift's own ([RAMP]), as wanted (light let through), as done (smoothed). */
    private var raw = Array(3) { FloatArray(KNOTS.size) }
    private var drift = raw
    private var want = Array(3) { FloatArray(KNOTS.size) }
    private val done = Array(3) { FloatArray(KNOTS.size) }

    /** In place: the next frame of the clip, packed RGB. The first one sets the colours and is not changed. */
    fun apply(rgb: ByteArray) {
        if (off) return
        val seen = shrink(rgb)
        val a = anchor
        if (a == null) {
            // ⚠ A start from black has nothing to hold to: every frame of a fade up came out wrong.
            if (seen.average() < BLACK) off = true
            anchor = Small(seen, seen, gw, gh).also { ref = it }
            return
        }
        val now = Small(seen, seen, gw, gh)
        age++
        var m = match(a, now)
        val near = m.share >= ENOUGH
        if (!near) {
            m = match(ref!!, now)
            val p = prev
            if (m.share < ENOUGH && p != null) { ref = p; m = match(p, now) }
        }
        // ⚠ Nothing in common (a cut): the last curve stays, the drift did not go away with the scene.
        if (m.share >= LEAST) measure(m, near)
        now.first = FloatArray(3 * n) { i -> (seen[i] + at(raw[i / n], seen[i])).coerceIn(0f, 255f) }
        prev = now
        for (c in 0 until 3) for (k in KNOTS.indices) done[c][k] += SMOOTHING * (want[c][k] - done[c][k])
        val to = Array(3) { c ->
            var low = 0f
            ByteArray(256) { v -> low = maxOf(low, (v + at(done[c], v.toFloat())).coerceIn(0f, 255f)); low.roundToInt().toByte() }
        }
        val (r, g, b) = to
        var i = 0
        while (i + 2 < rgb.size) {
            rgb[i] = r[rgb[i].toInt() and 0xFF]
            rgb[i + 1] = g[rgb[i + 1].toInt() and 0xFF]
            rgb[i + 2] = b[rgb[i + 2].toInt() and 0xFF]
            i += 3
        }
    }

    /**
     * ⭐ The next frames are a new part's, which the model made from [start], the clip's last frame as it is held. ⚠ The drift begins again from
     * nothing there, so the old curve would brighten the new part. The first frame stays what everything is held to; once it is out of sight,
     * [start] takes over. ⚠ Nothing else is carried over: a clip resumed from its first and last frame goes on to the byte.
     */
    fun join(start: ByteArray) {
        if (off || anchor == null) return
        val seen = shrink(start)
        ref = Small(seen, seen, gw, gh)
        prev = ref
        raw = Array(3) { FloatArray(KNOTS.size) }
        drift = raw
        want = Array(3) { FloatArray(KNOTS.size) }
        done.forEach { it.fill(0f) }
        age = 0
        part = 1f
    }

    /** [near]: the FIRST frame still shows some of it. Else, after [RAMP], the drift is known and only the light is looked at. */
    private fun measure(m: Match, near: Boolean) {
        val count = m.was[0].size
        val y = m.seen
        val x = m.was
        raw = Array(3) { c -> fit(y[c], x[c]).also { q -> for (k in q.indices) q[k] = q[k].coerceIn(-120f, 120f) } }
        val lum = FloatArray(count) { (x[0][it] + x[1][it] + x[2][it]) / 3 }
        val edge = lum.sortedArray()[(count * 9 / 10).coerceAtMost(count - 1)]
        val bright = (0 until count).filter { lum[it] >= edge }
        fun median(v: FloatArray) = FloatArray(bright.size) { v[bright[it]] }.sortedArray()[bright.size / 2]
        if (near || age <= RAMP) drift = raw
        val was = median(lum)
        // ⚠⚠ One share for the three channels: each with its own let red go before green, and a shade came out green, then blue.
        val now = share((was - median(FloatArray(count) { (y[0][it] + y[1][it] + y[2][it]) / 3 })) / maxOf(was, 8f))
        // ⚠⚠ Only the first frame can say that light has come back. A newer reference is a frame plus its curve, and a curve goes by level: a
        // bright wall in the shade and a dark one look the same to it. The picture jumped up by 35 levels when the first frame was left behind.
        part = if (near) now else minOf(part, now)
        want = Array(3) { c -> FloatArray(KNOTS.size) { k -> (drift[c][k] * part).coerceIn(-MOST_DOWN, if (k == 0) MOST_BLACK else MOST_UP) } }
    }

    /** Blocks that show the same thing in both, per channel: the frame's own levels ([seen]) and what they [was] in the first frame's light; [share] of the frame they are. */
    private class Match(val seen: Array<FloatArray>, val was: Array<FloatArray>, val share: Float)

    /** A plane read [tx], [ty] of a block away from block [j]. */
    private fun between(v: FloatArray, j: Int, tx: Float, ty: Float): Float {
        val sx = if (tx < 0) -1 else 1
        val sy = if (ty < 0) -gw else gw
        val near = v[j] + (v[j + sx] - v[j]) * abs(tx)
        val next = v[j + sy] + (v[j + sy + sx] - v[j + sy]) * abs(tx)
        return near + (next - near) * abs(ty)
    }

    /**
     * Each block of [now] looked for in [ref], up to [REACH] blocks away, by the shape of its 5x5 neighbourhood. ⭐ The likeness
     * takes no notice of brightness or contrast, so how far a level has drifted does not decide what counts.
     */
    private fun match(ref: Small, now: Small): Match {
        val side = 2 * REACH + 1
        val likes = FloatArray(side * side * n) { -1f }
        val best = FloatArray(n) { -1f }
        val from = IntArray(n)
        val both = FloatArray(n)
        for (dy in -REACH..REACH) for (dx in -REACH..REACH) {
            java.util.Arrays.fill(both, 0f)
            for (y in maxOf(0, -dy) until minOf(gh, gh - dy)) for (x in maxOf(0, -dx) until minOf(gw, gw - dx))
                both[y * gw + x] = now.grey[y * gw + x] * ref.grey[(y + dy) * gw + x + dx]
            val cross = box(both, gw, gh)
            val far = FARTHER * (abs(dx) + abs(dy))
            val plane = ((dy + REACH) * side + dx + REACH) * n
            // Only where the whole neighbourhood lies in both frames.
            for (y in maxOf(2, 2 - dy) until minOf(gh - 2, gh - 2 - dy)) for (x in maxOf(2, 2 - dx) until minOf(gw - 2, gw - 2 - dx)) {
                val i = y * gw + x
                val j = i + dy * gw + dx
                if (now.varc[i] < FLAT || ref.varc[j] < FLAT) continue
                val like = (cross[i] - now.mean[i] * ref.mean[j]) / sqrt(now.varc[i] * ref.varc[j]) - far
                likes[plane + i] = like
                if (like > best[i]) { best[i] = like; from[i] = j }
            }
        }
        // ⚠ Neighbours move together: a block that went elsewhere than those around it only looks alike (a repeating pattern).
        fun together(i: Int): Boolean {
            val dx = from[i] % gw - i % gw
            val dy = from[i] / gw - i / gw
            // ⚠ At the edge of the search it may lie further out still: half a block off, always to the same side, along a
            // sky that gets lighter one way, reads as a change of light.
            if (abs(dx) == REACH || abs(dy) == REACH) return false
            var same = 0
            for (ny in -1..1) for (nx in -1..1) {
                val j = i + ny * gw + nx
                if (j != i && best[j] > ALIKE && abs(from[j] % gw - j % gw - dx) <= 1 && abs(from[j] / gw - j / gw - dy) <= 1) same++
            }
            return same >= AROUND
        }
        val at = (0 until n).filter { best[it] > ALIKE && together(it) }.toIntArray()
        // ⭐ Between the blocks too: the likeness one step to either side says where its top lies, and the level is read there.
        fun top(i: Int, step: Int): Float {
            val here = ((from[i] / gw - i / gw + REACH) * side + from[i] % gw - i % gw + REACH) * n + i
            val a = likes[here - step * n]
            val b = likes[here + step * n]
            val bend = a + b - 2 * likes[here]
            return if (a <= 0f || b <= 0f || bend > -1e-6f) 0f else ((a - b) / (2 * bend)).coerceIn(-0.5f, 0.5f)
        }
        val was = Array(3) { FloatArray(at.size) }
        val seen = Array(3) { FloatArray(at.size) }
        for ((k, i) in at.withIndex()) {
            // ⚠ Half the way in each of the two: reading between blocks softens, and softening one alone would take contrast away.
            val tx = top(i, 1) / 2
            val ty = top(i, side) / 2
            for (c in 0 until 3) {
                was[c][k] = between(ref.first, c * n + from[i], tx, ty)
                seen[c][k] = between(now.seen, c * n + i, -tx, -ty)
            }
        }
        return Match(seen, was, at.size.toFloat() / ((gw - 4) * (gh - 4)))
    }

    private fun shrink(rgb: ByteArray): FloatArray {
        val sum = FloatArray(3 * n)
        val cnt = IntArray(n)
        // Every other pixel each way is plenty for a block of 4x4 and more.
        val step = if (scale >= 4) 2 else 1
        val col = IntArray(w) { it * gw / w }
        for (py in 0 until h step step) {
            val row = py * gh / h * gw
            var i = py * w * 3
            for (px in 0 until w step step) {
                val o = row + col[px]
                sum[o] += (rgb[i].toInt() and 0xFF).toFloat()
                sum[n + o] += (rgb[i + 1].toInt() and 0xFF).toFloat()
                sum[2 * n + o] += (rgb[i + 2].toInt() and 0xFF).toFloat()
                cnt[o]++
                i += 3 * step
            }
        }
        for (i in sum.indices) sum[i] /= maxOf(cnt[i % n], 1).toFloat()
        return sum
    }

    /** A small frame, RGB planes: its own colours ([seen]) and what they were in the first frame's light ([first]). */
    private class Small(val seen: FloatArray, var first: FloatArray, gw: Int, gh: Int) {
        private val n = gw * gh
        val grey = FloatArray(n) { (seen[it] + seen[n + it] + seen[2 * n + it]) / 3 }
        val mean = box(grey, gw, gh)
        val varc = box(FloatArray(n) { grey[it] * grey[it] }, gw, gh).also { v -> for (i in 0 until n) v[i] -= mean[i] * mean[i] }
    }

    companion object {
        /** The small frame's longer side. */
        private const val GRID = 64

        /** How far a block is looked for, in blocks; one found less far than this counts (up to 5 % of the longer side). */
        private const val REACH = 4
        private const val ALIKE = 0.93f

        /** How many of a block's 8 neighbours must have moved as it did. */
        private const val AROUND = 5
        private const val FARTHER = 0.002f
        private const val FLAT = 0.5f

        /** Below this share of matching blocks a newer reference is taken; below [LEAST] nothing is measured. */
        private const val ENOUGH = 0.2f
        private const val LEAST = 0.08f

        /** A first frame darker than this on average sets no colours. */
        private const val BLACK = 12f

        /** ⭐ Bright parts darker by up to this share: drift, brought back whole (clips from a phone: up to 0.2, most under 0.08). */
        const val DRIFT = 0.2f

        /** From this share on the light itself changed: none of it is brought back. */
        const val REAL = 0.5f

        /** Drift does not brighten: up to this share is held, from three times as much on nothing is. */
        private const val RISE = 0.05f

        /** The most a level is moved up (the worst measured: about 45) and down. */
        const val MOST_UP = 48f
        const val MOST_DOWN = 10f

        /** …and black, which drift hardly moves (10 comes out at 0): more turned it grey when a lamp went down. */
        private const val MOST_BLACK = 12f

        /**
         * ⭐ Drift is a ramp of about 20 frames, then level. After this many it is measured again only while the FIRST frame still
         * matches: each newer reference costs a little contrast, and over a camera move of 5 s black came out at 26.
         */
        private const val RAMP = 24

        /** How far each frame moves the correction towards what it measured: a step is nine tenths there after 5 frames, and a steady drift is followed 1.5 frames late. */
        private const val SMOOTHING = 0.4f

        /** A block this many levels off the curve counts half. */
        private const val NEAR = 4.0

        /** From this many levels off it changed by itself. */
        private const val APART = 14f

        private val KNOTS = floatArrayOf(0f, 32f, 72f, 128f, 192f, 255f)

        /** ⭐ Pure: how much of the drift is brought back when the bright parts are darker by [fall], a share of their brightness (under 0 = brighter). */
        internal fun share(fall: Float): Float =
            if (fall > 0) ((REAL - fall) / (REAL - DRIFT)).coerceIn(0f, 1f) else ((3 * RISE + fall) / (2 * RISE)).coerceIn(0f, 1f)

        /** The curve [q] over [KNOTS] at [v]. */
        private fun at(q: FloatArray, v: Float): Float {
            var k = 0
            while (k < KNOTS.size - 2 && v >= KNOTS[k + 1]) k++
            val t = (v - KNOTS[k]) / (KNOTS[k + 1] - KNOTS[k])
            return q[k] + (q[k + 1] - q[k]) * t
        }

        /**
         * ⭐ Pure: the curve that takes levels [y] to [x], block by block the same thing. First without the blocks that changed by
         * themselves (a person in the shade); then the rest, darkest to darkest and brightest to brightest: a block never lies
         * exactly on its other half, and pair by pair that pulls dark levels up and bright ones down, a little more each time a
         * newer reference is taken.
         */
        internal fun fit(y: FloatArray, x: FloatArray): FloatArray {
            val q = curve(y, x, 7)
            val keep = y.indices.filter { abs(x[it] - y[it] - at(q, y[it])) < APART }
            if (keep.size < y.size / 4) return q
            fun sorted(v: FloatArray) = FloatArray(keep.size) { v[keep[it]] }.also(FloatArray::sort)
            return curve(sorted(y), sorted(x), 3)
        }

        /** What to add at each of [KNOTS], straight between them: least squares, each round counting a pair less the further off
         *  it was, and bent as little as the pairs allow, so a range of levels nobody shows follows its neighbours. */
        private fun curve(y: FloatArray, x: FloatArray, rounds: Int): FloatArray {
            val m = KNOTS.size
            var q = FloatArray(m)
            val weight = DoubleArray(y.size) { 1.0 }
            repeat(rounds) { round ->
                val a = Array(m) { DoubleArray(m + 1) }
                val total = weight.sum()
                for (i in y.indices) {
                    var k = 0
                    while (k < m - 2 && y[i] >= KNOTS[k + 1]) k++
                    val t = ((y[i] - KNOTS[k]) / (KNOTS[k + 1] - KNOTS[k])).toDouble()
                    val s = weight[i] / total
                    val d = (x[i] - y[i]).toDouble()
                    a[k][k] += s * (1 - t) * (1 - t)
                    a[k][k + 1] += s * t * (1 - t)
                    a[k + 1][k] += s * t * (1 - t)
                    a[k + 1][k + 1] += s * t * t
                    a[k][m] += s * (1 - t) * d
                    a[k + 1][m] += s * t * d
                }
                val bend = doubleArrayOf(1.0, -2.0, 1.0)
                for (r in 0 until m - 2) for (i in 0..2) for (j in 0..2) a[r + i][r + j] += 0.02 * bend[i] * bend[j]
                for (i in 0 until m) a[i][i] += 1e-3
                q = solve(a)
                for (i in y.indices) {
                    val out = abs(x[i] - y[i] - at(q, y[i])).toDouble()
                    weight[i] = if (round < 3) 1.0 / maxOf(out, 2.0) else 1.0 / (1 + out * out / (NEAR * NEAR))
                }
            }
            return q
        }

        /** Gauss without pivoting: the matrix is symmetric and positive (the ridge in [fit]). */
        private fun solve(a: Array<DoubleArray>): FloatArray {
            val m = a.size
            for (i in 0 until m) for (r in i + 1 until m) {
                val f = a[r][i] / a[i][i]
                for (c in i..m) a[r][c] -= f * a[i][c]
            }
            val q = DoubleArray(m)
            for (i in m - 1 downTo 0) {
                var v = a[i][m]
                for (c in i + 1 until m) v -= a[i][c] * q[c]
                q[i] = v / a[i][i]
            }
            return FloatArray(m) { q[it].toFloat() }
        }

        /** The mean over each block's 5x5 neighbourhood; the two outermost rows and columns stay 0. */
        private fun box(v: FloatArray, gw: Int, gh: Int): FloatArray {
            val rows = FloatArray(v.size)
            for (y in 0 until gh) for (x in 2 until gw - 2) {
                val i = y * gw + x
                rows[i] = v[i - 2] + v[i - 1] + v[i] + v[i + 1] + v[i + 2]
            }
            val out = FloatArray(v.size)
            for (y in 2 until gh - 2) for (x in 2 until gw - 2) {
                val i = y * gw + x
                out[i] = (rows[i - 2 * gw] + rows[i - gw] + rows[i] + rows[i + gw] + rows[i + 2 * gw]) / 25
            }
            return out
        }
    }
}
