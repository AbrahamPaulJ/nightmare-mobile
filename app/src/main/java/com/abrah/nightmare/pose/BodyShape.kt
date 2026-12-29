package com.abrah.nightmare.pose

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The parts of a body that are measured: ten lengths, seven half widths ([width]), and for each limb its thickest part and its lower end
 * ([muscle]): as a factor those two are shares of the limb's own width, 1 = a straight limb.
 */
enum class Part(val width: Boolean = false, val muscle: Boolean = false) {
    HEAD_NECK, HEAD, HEAD_WIDTH, TRUNK, THIGH, SHIN, UPPER_ARM, FOREARM, SHOULDERS, HIPS,
    CHEST(true), WAIST(true), HIP_WIDTH(true), UPPER_ARM_R(true), FOREARM_R(true), THIGH_R(true), SHIN_R(true),
    UPPER_ARM_MOST(muscle = true), FOREARM_MOST(muscle = true), THIGH_MOST(muscle = true), SHIN_MOST(muscle = true),
    ELBOW(muscle = true), WRIST(muscle = true), KNEE(muscle = true), ANKLE(muscle = true),
}

/** Cloth between the legs at [level] (0 the hips, 1 the knees, 2 the ankles): its [half] width in heights. */
class Cloth(val level: Double, val half: Double)

/**
 * ⭐ A person's own body for [DepthFigure]: every [Part] as a factor on the figure's fixed measures (1 = as the figure is), and a skirt or a
 * closed coat as [cloth]. Made from a measured picture by [of].
 */
class BodyShape(private val by: DoubleArray, val cloth: List<Cloth> = emptyList(), /** For the run log: what could not be read. */ val notes: List<String> = emptyList()) {
    operator fun get(p: Part): Double = by[p.ordinal]

    companion object {
        private val PARTS = Part.entries
        private val TRUNK_WIDTHS = listOf(Part.CHEST, Part.WAIST, Part.HIP_WIDTH)
        val NEUTRAL = BodyShape(DoubleArray(PARTS.size) { 1.0 })

        /** The figure itself, standing, read with the same code: so a factor means the same on both sides. */
        private val ruler by lazy { ofFigure(NEUTRAL) }

        /** ⭐ A limb has a muscle when its thickest part is this much thicker than the rest of it: ordinary people keep straight limbs. */
        private const val BULGE = 1.1
        private val LIMBS = listOf(
            Triple(Part.UPPER_ARM_R, Part.UPPER_ARM_MOST, Part.ELBOW), Triple(Part.FOREARM_R, Part.FOREARM_MOST, Part.WRIST),
            Triple(Part.THIGH_R, Part.THIGH_MOST, Part.KNEE), Triple(Part.SHIN_R, Part.SHIN_MOST, Part.ANKLE),
        )

        private const val W = 800
        private const val H = 1600

        internal fun ofFigure(m: BodyShape): DoubleArray {
            val pose = ReadyPose.STANDING.pose(W.toFloat() / H, .8f)
            val f = DepthFigure.outline(pose, W, H, BodyShape(m.by))
            val p = FloatArray(WholeBodyPose.POINTS * 3)
            fun put(i: Int, x: Float, y: Float) { p[i * 3] = x; p[i * 3 + 1] = y; p[i * 3 + 2] = 1f }
            for ((i, b) in BodyMeasure.BODY.withIndex()) if (b >= 0) put(b, f.x[i], f.y[i])
            // The chin, from the middle of the head.
            put(31, (f.x[16] + f.x[17]) / 2, (f.y[16] + f.y[17]) / 2 + ((DepthFigure.HEAD - DepthFigure.HEAD_UP) * m[Part.HEAD] * f.tall).toFloat())
            return BodyMeasure.read(p, f.mask, W, H, null).share!!
        }

        /**
         * ⭐⭐ Shares of the height ([BodyMeasure.Reading.share]) as factors. What could not be read, or is no body's, takes the person's own middle:
         * lengths 1, widths the median of the widths that were read, a part of the trunk that of the trunk.
         */
        fun of(share: DoubleArray, cloth: List<Cloth>): BodyShape {
            val base = ruler
            val notes = ArrayList<String>()
            val m = DoubleArray(PARTS.size) { 1.0 }
            val got = DoubleArray(PARTS.size) { share[it] / base[it] }
            for (p in PARTS) if (!p.width && !p.muscle) {
                val f = got[p.ordinal]
                if (f > .55 && f < 1.8) m[p.ordinal] = f else notes += "${p.name.lowercase()} not usable"
            }
            fun fine(p: Part) = got[p.ordinal] > .5 && got[p.ordinal] < 2.6
            val widths = PARTS.filter { it.width }
            val build = widths.filter { fine(it) }.map { got[it.ordinal] }.let { if (it.isEmpty()) 1.0 else BodyMeasure.median(it) }
            // ⚠ A hidden part of the trunk goes by the rest of the trunk: a hero's arms made his hidden hips as wide, and the figure shrank to fit the picture.
            val trunk = TRUNK_WIDTHS.filter { fine(it) }.map { got[it.ordinal] }.let { if (it.isEmpty()) build else BodyMeasure.median(it) }
            for (p in widths) if (fine(p)) m[p.ordinal] = got[p.ordinal] else { m[p.ordinal] = if (p in TRUNK_WIDTHS) trunk else build; notes += "${p.name.lowercase()} hidden" }

            // ⭐ The figure is measured with the same ruler and corrected until it reads like the person. ⚠ Not the chest: beside it the arms are the
            // limit in both, so it would run away; and never far from what was read.
            val first = m.copyOf()
            val want = DoubleArray(PARTS.size) { m[it] * base[it] }
            repeat(4) {
                val now = ofFigure(BodyShape(m))
                for (p in widths) {
                    val i = p.ordinal
                    if (p != Part.CHEST && !now[i].isNaN()) m[i] = (m[i] * (want[i] / now[i]).pow(.8)).coerceIn(first[i] * .8, first[i] * 1.25)
                }
            }
            // ⭐ As tall as the figure: the reader's joints lie a little elsewhere, and the sum of the parts must be one height.
            val n = 1 / (.18 * m[Part.HEAD_NECK.ordinal] + .32 * m[Part.TRUNK.ordinal] + .23 * m[Part.THIGH.ordinal] + .22 * m[Part.SHIN.ordinal] + .05)
            // ⭐ Muscles, as shares of the limb's own width: a limb that is thickest in one place is thinner at its end.
            for ((r, most, end) in LIMBS) {
                val b = got[most.ordinal] / m[r.ordinal]; val e = got[end.ordinal] / m[r.ordinal]
                if (!fine(r) || b.isNaN() || b <= BULGE) continue
                m[most.ordinal] = minOf(b, 1.5, 2.8 / (m[r.ordinal] * n))
                if (!e.isNaN()) m[end.ordinal] = e.coerceIn(.6, 1.0)
            }
            return BodyShape(DoubleArray(PARTS.size) { if (PARTS[it].muscle) m[it] else m[it] * n }, cloth.map { Cloth(it.level, it.half * n) }, notes)
        }
    }
}

/**
 * ⭐⭐ One person in one picture → the body as shares of the height. No model here: 133 DWPose points, an outline and the clothes reader's
 * probabilities go in. ⚠ Pure, and a port of `measure.py` (`docs/POSE-BODY.md`): the numbers were set there on drawn people, so a change is
 * made there first and tested on pictures.
 */
object BodyMeasure {

    enum class Why { SHOULDERS, HIPS, LEGS, FACE, OUTLINE, FEET_CUT, HEAD_CUT, LEGS_BENT, LEANING, TURNED, LEAK }

    /** [share] by [Part], NaN where nothing could be read; null when a part of the person is missing. [height] in pixels. */
    class Reading(val why: List<Why>, val share: DoubleArray? = null, val cloth: List<Cloth> = emptyList(), val hem: Double = 0.0, val height: Double = 0.0) {
        val ok get() = why.isEmpty()
    }

    /** The clothes reader's groups as probabilities at a pixel of the picture. */
    class Labels(private val probs: FloatArray, private val gw: Int, private val gh: Int, private val w: Int, private val h: Int) {
        /** ⚠ Between the cells as OpenCV's linear resize goes: the middles of the pixels, held at the edges. */
        fun at(classes: IntArray, x: Int, y: Int): Double {
            val fx = ((x + .5) * gw / w - .5).coerceIn(0.0, gw - 1.0)
            val fy = ((y + .5) * gh / h - .5).coerceIn(0.0, gh - 1.0)
            val x0 = fx.toInt(); val y0 = fy.toInt()
            val x1 = min(x0 + 1, gw - 1); val y1 = min(y0 + 1, gh - 1)
            val ax = fx - x0; val ay = fy - y0
            var sum = 0.0
            for (c in classes) {
                val o = c * gw * gh
                sum += (probs[o + y0 * gw + x0] * (1 - ax) + probs[o + y0 * gw + x1] * ax) * (1 - ay) +
                    (probs[o + y1 * gw + x0] * (1 - ax) + probs[o + y1 * gw + x1] * ax) * ay
            }
            return sum
        }
    }

    /** 133 points → OpenPose's 18 joints; -1 is the neck, between the shoulders. */
    internal val BODY = intArrayOf(0, -1, 6, 8, 10, 5, 7, 9, 12, 14, 16, 11, 13, 15, 2, 1, 4, 3)
    private const val SURE = .3f

    // The clothes reader's labels ([com.abrah.nightmare.segment.ParseModel.ATR]).
    private val HAIR = intArrayOf(2)
    private val HAT = intArrayOf(1)
    private val CLOTH = intArrayOf(4, 5, 7)
    private val LEGS = intArrayOf(6, 12, 13, 9, 10)
    /** The background and a bag. */
    internal val NOBODY = intArrayOf(0, 16)
    private val BAG = intArrayOf(16)

    private class V(val x: Double, val y: Double) {
        operator fun plus(o: V) = V(x + o.x, y + o.y)
        operator fun minus(o: V) = V(x - o.x, y - o.y)
        operator fun times(k: Double) = V(x * k, y * k)
        infix fun dot(o: V) = x * o.x + y * o.y
        val len get() = hypot(x, y)
        fun to(o: V, t: Double) = this + (o - this) * t
    }

    /** The middle value of [all] without its NaNs; NaN for none. */
    internal fun median(all: List<Double>): Double {
        val v = all.filter { !it.isNaN() }.sorted()
        return if (v.isEmpty()) Double.NaN else (v[(v.size - 1) / 2] + v[v.size / 2]) / 2
    }

    private fun cell(v: Double, size: Int) = v.coerceIn(0.0, size - 1.0).toInt()

    private val LIMBS = listOf(2 to 3, 3 to 4, 5 to 6, 6 to 7, 8 to 9, 9 to 10, 11 to 12, 12 to 13)

    /** The lines that have to be unknown together: both upper arms, forearms, thighs, shins. */
    private val UPPER_ARMS = listOf(2 to 3, 5 to 6)
    private val FOREARMS = listOf(3 to 4, 6 to 7)
    private val THIGHS = listOf(8 to 9, 11 to 12)
    private val SHINS = listOf(9 to 10, 12 to 13)

    private fun places(p: FloatArray): Array<V> {
        fun raw(i: Int) = V(p[i * 3].toDouble(), p[i * 3 + 1].toDouble())
        return Array(18) { i -> if (BODY[i] >= 0) raw(BODY[i]) else (raw(5) + raw(6)) * .5 }
    }

    private fun sure(p: FloatArray) = BooleanArray(18) { i -> (if (BODY[i] >= 0) p[BODY[i] * 3 + 2] else min(p[5 * 3 + 2], p[6 * 3 + 2])) >= SURE }

    /**
     * ⭐ The bones in clothes the clothes reader does not know: it sees less than .9 of them as a person. Ordinary people have none. On a hero's costume it
     * leaves whole arms out, and what it leaves out was cut off the outline (All Might, 2026-12-28).
     * ⚠ A limb counts only when NEITHER side of the body is known: one glove says nothing about the body (a glove under a cape gave slim people thighs of 2.3).
     * ⚠ Never the trunk: SAM on the phone fills the gaps between his arms and his body, and room round the hips read them out to the arms (1.68, not .99).
     */
    private fun strange(at: Array<V>, good: BooleanArray, some: BooleanArray, w: Int, h: Int): Set<Pair<Int, Int>> {
        fun unknown(a: Int, b: Int) = (0..20).count { i ->
            val q = at[a] + (at[b] - at[a]) * (i / 20.0)
            some[Math.rint(q.y).toInt().coerceIn(0, h - 1) * w + Math.rint(q.x).toInt().coerceIn(0, w - 1)]
        } < .9 * 21
        return listOf(UPPER_ARMS, FOREARMS, THIGHS, SHINS).map { g -> g.filter { (a, b) -> good[a] && good[b] } }
            .filter { g -> g.all { (a, b) -> unknown(a, b) } }.flatten().toSet()
    }

    /** Where a person may be when the clothes say nothing: .09 of the height round these [bones], a forearm's hand too. */
    private fun around(near: BooleanArray, at: Array<V>, bones: Collection<Pair<Int, Int>>, tall: Double, w: Int, h: Int) {
        for ((a, b) in bones) line(near, w, h, at[a], at[b] + (at[b] - at[a]) * (if (b == 4 || b == 7) .45 else 0.0), Math.rint(.09 * tall))
    }

    /** Everything within [half] of the line from [from] to [to]. */
    private fun line(into: BooleanArray, w: Int, h: Int, from: V, to: V, half: Double) {
        val way = to - from; val sq = max(way dot way, 1e-6)
        for (y in max(0, (min(from.y, to.y) - half).toInt())..min(h - 1, (max(from.y, to.y) + half).toInt() + 1))
            for (x in max(0, (min(from.x, to.x) - half).toInt())..min(w - 1, (max(from.x, to.x) + half).toInt() + 1)) {
                val o = V(x.toDouble(), y.toDouble()) - from
                if ((o - way * ((o dot way) / sq).coerceIn(0.0, 1.0)).len <= half) into[y * w + x] = true
            }
    }

    /**
     * ⭐ For [BodyOutline]: [near], where SAM's masks may lie, with the room round the bones when the clothes reader does not know the clothes in [some].
     * ⚠ Without it a costume's arms were thrown away tap by tap (7 of 13 kept).
     */
    internal fun mayBe(p: FloatArray, some: BooleanArray, near: BooleanArray, w: Int, h: Int): BooleanArray {
        val at = places(p); val good = sure(p)
        around(near, at, strange(at, good, some, w, h), ((at[8] + at[11]) * .5 - at[1]).len / .32, w, h)
        return near
    }

    /** [p]: x, y, score of 133 points in pixels; [mask]: true = person, [w] x [h]; [labels] null = no clothes reader. */
    fun read(p: FloatArray, outline: BooleanArray, w: Int, h: Int, labels: Labels?): Reading = read(p, outline, w, h, labels, true)

    /** [room]: limbs in clothes the clothes reader does not know may be read past what it sees ([strange]). */
    private fun read(p: FloatArray, outline: BooleanArray, w: Int, h: Int, labels: Labels?, room: Boolean): Reading {
        var mask = outline
        fun score(i: Int) = p[i * 3 + 2]
        fun raw(i: Int) = V(p[i * 3].toDouble(), p[i * 3 + 1].toDouble())
        val at = places(p)
        val good = sure(p)
        fun d(a: Int, b: Int) = (at[a] - at[b]).len
        fun on(x: Int, y: Int, m: BooleanArray = mask) = x in 0 until w && y in 0 until h && m[y * w + x]

        val why = ArrayList<Why>()
        val legs = listOf(intArrayOf(8, 9, 10), intArrayOf(11, 12, 13))
        val whole = legs.filter { l -> l.all { good[it] } }
        if (!good[2] || !good[5]) why += Why.SHOULDERS
        if (!good[8] || !good[11]) why += Why.HIPS
        if (whole.isEmpty()) why += Why.LEGS
        if (!good[0]) why += Why.FACE
        if (mask.count { it } < .02 * h * w) why += Why.OUTLINE
        if (why.isNotEmpty()) return Reading(why)

        val neck = at[1]
        val hips = (at[8] + at[11]) * .5
        val ax = hips - neck
        val trunkLen = max(ax.len, 1e-6)
        val u = ax * (1 / trunkLen)
        // Toward the viewer's right when upright.
        val side = V(u.y, -u.x)
        val nose = at[0]

        // ---- the crown: the highest row over the nose that holds a person, a hat aside
        val reach = .25 * trunkLen
        val fromX = max(0, (nose.x - reach).toInt()); val toX = min(w - 1, (nose.x + reach).toInt())
        fun crown(y: Int) = (fromX..toX).any { x -> on(x, y) && !(labels != null && labels.at(HAT, x, y) > .5) }
        val noseY = nose.y.coerceIn(0.0, h - 1.0).toInt()
        val tip = (0 until noseY).firstOrNull { crown(it) } ?: noseY
        val first = mask.indexOfFirst { it } / w
        val last = mask.indexOfLast { it } / w

        /** How far the outline goes from [a] along [dir]: the last solid pixel before 2 % of [far] that is empty. */
        fun walk(a: V, dir: V, far: Double, m: BooleanArray = mask): Double {
            var miss = 0.0; var solid = 0.0
            val gap = max(2.0, far * .02)
            var i = 0.0
            while (i < far) {
                if (on(Math.rint(a.x + dir.x * i).toInt(), Math.rint(a.y + dir.y * i).toInt(), m)) { solid = i; miss = 0.0 }
                else { miss += .5; if (miss > gap) break }
                i += .5
            }
            return solid
        }

        // ---- ⭐ hair that stands up is no head: the crown is the last row over the eyes where the outline is still half a face wide across the middle.
        // Counted as head it made the whole body a tenth smaller (two tall bangs, 2026-12-28).
        val jaw = (23 until 40).filter { score(it) >= SURE }.map { raw(it) }
        val face = if (jaw.size > 8) (jaw.maxOf { it.x } - jaw.minOf { it.x }) / 2 else null
        val top = if (face == null || !good[14] || !good[15]) tip else {
            val cx = Math.rint((at[14].x + at[15].x) / 2).toInt()
            val eyesY = ((at[14].y + at[15].y) / 2).toInt()
            var solid = eyesY
            for (y in eyesY downTo 0) {
                val from = V(cx.toDouble(), y.toDouble())
                if (walk(from, V(1.0, 0.0), face) + walk(from, V(-1.0, 0.0), face) < face || (cx - 2..cx + 2).none { on(it, y) }) break
                solid = y
            }
            // ⚠ A forehead is never that low: a hole in the outline is no crown.
            if (solid - tip > .03 * (last - tip) && eyesY - solid > .5 * (jaw.maxOf { it.y } - eyesY)) solid else tip
        }

        // ---- refused: ⚠ a toe or a hair at the edge does no harm. Cut is a foot of which less than 2.5 % of the body shows under the ankle, or less head
        // over the eyes than under them.
        fun foot(l: IntArray) = max(at[l[2]].y, (if (l[0] == 8) 20..22 else 17..19).filter { score(it) >= SURE }.maxOfOrNull { raw(it).y } ?: -1e9)
        val chin = if (score(31) >= SURE) raw(31) else null
        val eye = (at[14].y + at[15].y) / 2
        val low = whole.maxOf { at[it[2]].y }
        if (last >= h - 3 && h - low < .025 * (low - top)) why += Why.FEET_CUT
        if (first <= 2 && chin != null && eye - tip < .9 * (chin.y - eye)) why += Why.HEAD_CUT
        val bend = whole.minOf { (a, b, c) ->
            Math.toDegrees(kotlin.math.acos((((at[b] - at[a]) dot (at[c] - at[b])) / max(d(a, b) * d(b, c), 1e-6)).coerceIn(-1.0, 1.0)))
        }
        if (bend > 35) why += Why.LEGS_BENT
        if (abs(ax.x) > .3 * trunkLen) why += Why.LEANING

        // ---- lengths. ⚠ A limb never looks longer than it is: the longer of the two sides
        fun longer(vararg pairs: Pair<Int, Int>) = pairs.filter { (a, b) -> good[a] && good[b] }.maxOfOrNull { (a, b) -> d(a, b) } ?: Double.NaN
        val crownAt = V(nose.x, top.toDouble())
        val headNeck = (neck - crownAt).len
        val head = if (chin != null) (chin - crownAt).len else headNeck * DepthFigure.HEAD / .18
        val thigh = longer(8 to 9, 11 to 12)
        val shin = longer(9 to 10, 12 to 13)
        val joint = d(2, 5) / 2
        val tall = headNeck + trunkLen + thigh + shin + max(.02 * trunkLen, median(whole.map { foot(it) - at[it[2]].y }))
        val r = DoubleArray(Part.entries.size) { Double.NaN }
        operator fun DoubleArray.set(k: Part, v: Double) = set(k.ordinal, v / tall)
        r[Part.HEAD_NECK] = headNeck; r[Part.HEAD] = head; r[Part.TRUNK] = trunkLen; r[Part.THIGH] = thigh; r[Part.SHIN] = shin
        r[Part.UPPER_ARM] = longer(2 to 3, 5 to 6); r[Part.FOREARM] = longer(3 to 4, 6 to 7)
        r[Part.SHOULDERS] = joint; r[Part.HIPS] = d(8, 11) / 2

        // ---- the head's width at the eyes: the outline, but never more than 1.35 faces (hair that stands off or hangs is no head)
        val eyes = (at[14] + at[15]) * .5
        val headHalf = (walk(eyes, V(1.0, 0.0), .5 * trunkLen) + walk(eyes, V(-1.0, 0.0), .5 * trunkLen)) / 2
        r[Part.HEAD_WIDTH] = min(headHalf, if (face != null && face > 0) 1.35 * face else .5 * head)
        if (joint / tall / .11 !in .55..1.9) why += Why.TURNED

        // ---- ⭐ the outline checked: it may leave the clothes reader's person by 1 % of the height, and near a bone by an arm's thickness more. The rest is
        // a leak into the background: cut away, and too much of it refuses the drawing.
        var free = emptySet<Pair<Int, Int>>()
        var seen = BooleanArray(0)
        if (labels != null) {
            val some = BooleanArray(w * h) { 1 - labels.at(NOBODY, it % w, it / w) > .5 }
            val near = Masks.grown(some, w, h, Math.rint(.01 * tall).toInt())
            for ((a, b) in LIMBS + (1 to 0)) if (good[a] && good[b]) line(near, w, h, at[a], at[b], Math.rint(.045 * tall))
            if (room) free = strange(at, good, some, w, h)
            val all = outline.count { it }
            val roomy = if (free.isEmpty()) near else near.copyOf().also { around(it, at, free, tall, w, h) }
            if (outline.indices.count { outline[it] && !roomy[it] } > .15 * all) why += Why.LEAK
            seen = near
            mask = BooleanArray(w * h) { outline[it] && near[it] }
        }
        /** ⭐ The outline for one part: with room round that part's own [bones] when they are unknown, and never round another's. */
        fun own(bones: List<Pair<Int, Int>>): BooleanArray = bones.filter { it in free }.let { b ->
            if (b.isEmpty()) mask else seen.copyOf().also { around(it, at, b, tall, w, h) }.let { n -> BooleanArray(w * h) { outline[it] && n[it] } }
        }

        // ---- widths. ⚠ Beside the trunk the arm's own line is the limit; a run that ends in hair says nothing about the body
        fun hair(q: V) = labels != null && labels.at(HAIR, cell(q.x, w), cell(q.y, h)) > .5
        fun run(a: V, dir: V, far: Double, m: BooleanArray = mask): Double {
            var n = walk(a, dir, far, m)
            if (!hair(a + dir * max(0.0, n - 2))) return n
            while (n > 0 && hair(a + dir * n)) n -= 1
            return if (n > .6 * joint) n else Double.NaN
        }
        fun bag(q: V) = labels != null && labels.at(BAG, cell(q.x, w), cell(q.y, h)) > .5
        /** A bag hid the place where a skirt or a coat would have been seen to end (below). */
        var veiled = false
        /**
         * ⭐ A limb's [run] that ends on a bag says how wide the bag is: hidden, not thick (one before both thighs of a broad person: 2.6, not 1.7).
         * ⚠ Only where it ENDS there: a bag narrower than the limbs hides nothing. A [leg] whose skirt's hem is behind the bag ends on the skirt.
         */
        fun past(a: V, dir: V, m: BooleanArray, leg: Boolean): Double {
            val n = run(a, dir, .35 * trunkLen, m)
            if (labels == null || n.isNaN()) return n
            val q = a + dir * max(0.0, n - .01 * tall)
            return if (bag(q) || leg && veiled && labels.at(CLOTH, cell(q.x, w), cell(q.y, h)) > .5) Double.NaN else n
        }
        /** ⭐ Two sides of one body: one more than 1.6 times the other is a misreading (a leak, a bag, hair), the thinner one counts. */
        fun two(v: List<Double>): Double {
            val seen = v.filter { !it.isNaN() }
            return if (seen.size == 2 && seen.max() > 1.6 * seen.min()) seen.min() else median(seen)
        }
        /** Across the limb from [a] to [b], away from the trunk. */
        fun outward(a: Int, b: Int, middle: V): V {
            val v = (at[b] - at[a]).let { it * (1 / max(it.len, 1.0)) }
            val away = side * (if ((at[a] - middle) dot side < 0) -1.0 else 1.0)
            return V(v.y, -v.x).let { if (it dot away > 0) it else it * -1.0 }
        }
        /** Half the thickness of a limb: from its line to the outline, on the side away from the trunk. */
        fun limb(bones: List<Pair<Int, Int>>, middle: V, vararg ts: Double): Double {
            val m = own(bones)
            return two(bones.filter { (a, b) -> good[a] && good[b] }.map { (a, b) ->
                val out = outward(a, b, middle)
                median(ts.map { t -> past(at[a].to(at[b], t), out, m, a > 7) })
            })
        }
        r[Part.UPPER_ARM_R] = limb(UPPER_ARMS, neck, .45, .6, .75)
        r[Part.FOREARM_R] = limb(FOREARMS, neck, .3, .5, .7)

        val arms = listOf(2 to 3, 3 to 4, 5 to 6, 6 to 7).filter { (a, b) -> good[a] && good[b] }.map { (a, b) -> at[a] to at[b] } +
            listOf(3 to 4, 6 to 7).filter { (a, b) -> good[a] && good[b] }.map { (a, b) -> at[b] to at[b] + (at[b] - at[a]) * .75 }
        /** ⚠ An arm or a hand that hangs against the body is no body: the run ends before its line, by a plain arm's half thickness. */
        fun beside(a: V, dir: V, from: Double, least: Double): Double {
            var n = from
            for ((b, c) in arms) {
                val e = b - c; val f = b - a
                val det = dir.x * e.y - e.x * dir.y
                if (abs(det) < 1e-6) continue
                val x = (f.x * e.y - e.x * f.y) / det
                val k = (dir.x * f.y - f.x * dir.y) / det
                if (k in -.05..1.05 && x > 0 && x - .024 * tall > least) n = min(n, x - .024 * tall)
            }
            return n
        }
        fun trunk(vararg ts: Double): Double {
            val o = listOf(-1.0, 1.0).map { s -> ts.map { t -> neck.to(hips, t).let { a -> beside(a, side * s, run(a, side * s, 1.2 * trunkLen), .45 * joint) } } }
            val m = o.map(::median)
            return if (m.max() > 1.6 * m.min()) two(m) else median(o.flatten())
        }
        r[Part.CHEST] = trunk(.2, .25, .3); r[Part.WAIST] = trunk(.55, .62, .7); r[Part.HIP_WIDTH] = trunk(.93, 1.0, 1.05)

        // ---- cloth between the legs: it ends where legs, shoes or the background show between them
        val cloth = ArrayList<Cloth>()
        var hem = 0.0
        if (whole.size == 2 && labels != null) {
            fun leg(l: IntArray, v: Double) = if (v <= 1) at[l[0]].to(at[l[1]], v) else at[l[1]].to(at[l[2]], v - 1)
            for (i in 0 until 37) {
                val v = .2 + i * .05
                val a = leg(legs[0], v); val b = leg(legs[1], v)
                val all = (0 until 7).map { k -> a.to(b, .25 + k * .5 / 6).let { cell(it.x, w) to cell(it.y, h) } }
                // ⚠ Behind a bag nothing is known, neither cloth nor legs.
                val q = all.filter { (x, y) -> labels.at(BAG, x, y) <= .5 }
                if (q.size < 3) { veiled = true; continue }
                if (q.count { (x, y) -> on(x, y) } / q.size.toDouble() < .8 || q.count { (x, y) -> labels.at(CLOTH, x, y) > labels.at(LEGS, x, y) } / q.size.toDouble() < .7) break
                hem = v
            }
            if (hem >= .35) veiled = false
            if (hem >= .35) for (v in generateSequence(.25) { it + .25 }.takeWhile { it < hem }.toList() + hem) {
                val m = leg(legs[0], v).to(leg(legs[1], v), .5)
                val n = listOf(V(1.0, 0.0), V(-1.0, 0.0)).map { beside(m, it, run(m, it, 1.2 * trunkLen), .45 * joint) }.filter { !it.isNaN() }
                if (n.isNotEmpty()) cloth += Cloth(v, n.average() / tall)
            }
        }
        val hidden = cloth.lastOrNull()?.level ?: 0.0
        if (hidden < .4) r[Part.THIGH_R] = limb(THIGHS, hips, .5, .6, .7)
        if (hidden < 1.2) r[Part.SHIN_R] = limb(SHINS, hips, .3, .45, .6)

        // ⚠ What was read with that room may be a cape. More than 1.5 times as thick as the middle of the limbs whose clothes are known (each against the plain
        // figure's): the room is taken back, and the picture is read, or refused, without it.
        // No limb known (a whole costume): the trunk, which never gets room, is the measure (a cape gave slim people thighs of 2.3). Not even that: no room.
        // ⭐ There a limb up to twice the trunk is held to 1.5 times instead: a very broad person's arms lie just over it, and without the room they were cut off
        // or the drawing refused.
        if (free.isNotEmpty()) {
            val limbs = listOf(Triple(UPPER_ARMS, Part.UPPER_ARM_R, .0273), Triple(FOREARMS, Part.FOREARM_R, .0225), Triple(THIGHS, Part.THIGH_R, .0351), Triple(SHINS, Part.SHIN_R, .0310))
            val (unknown, known) = limbs.map { (b, part, plain) -> b.any { it in free } to r[part.ordinal] / plain }.partition { it.first }
            val seenLimbs = median(known.map { it.second })
            val usual = seenLimbs.takeIf { !it.isNaN() }
                ?: median(listOf(Part.CHEST to .0967, Part.WAIST to .0804, Part.HIP_WIDTH to .1053).map { (part, plain) -> r[part.ordinal] / plain })
            if (seenLimbs.isNaN() && !usual.isNaN() && unknown.none { it.second > 2 * usual }) {
                for ((_, part, plain) in limbs) if (r[part.ordinal] > 1.5 * usual * plain) r[part.ordinal] = 1.5 * usual * plain
            } else if (usual.isNaN() || unknown.any { it.second > 1.5 * usual }) return read(p, outline, w, h, labels, false)
        }

        /**
         * ⭐ Half the thickness of a limb at one place of it: both sides count where the inner one is free. ⚠ Where a hand hangs beside a thigh nothing is read.
         */
        fun thick(bones: List<Pair<Int, Int>>, middle: V, vararg ts: Double): Double {
            val m = own(bones)
            return two(bones.filter { (a, b) -> good[a] && good[b] }.map { (a, b) ->
                val out = outward(a, b, middle)
                median(ts.map { t ->
                    val q = at[a].to(at[b], t)
                    val n = past(q, out, m, a > 7)
                    if (n.isNaN() || a in intArrayOf(8, 11) && beside(q, out, n, 0.0) < n) Double.NaN
                    else past(q, out * -1.0, m, a > 7).let { i -> if (i < 1.6 * n) (n + i) / 2 else n }
                })
            })
        }
        r[Part.UPPER_ARM_MOST] = thick(UPPER_ARMS, neck, .15, .22, .3); r[Part.ELBOW] = thick(UPPER_ARMS, neck, .9)
        r[Part.FOREARM_MOST] = thick(FOREARMS, neck, .2, .3, .4); r[Part.WRIST] = thick(FOREARMS, neck, .85, .9)
        if (hidden < .3) { r[Part.THIGH_MOST] = thick(THIGHS, hips, .35, .45, .55); r[Part.KNEE] = thick(THIGHS, hips, .9, 1.0) }
        if (hidden < 1.2) { r[Part.SHIN_MOST] = thick(SHINS, hips, .25, .35, .45); r[Part.ANKLE] = thick(SHINS, hips, .8, .9) }
        return Reading(why, r, cloth, hem, tall)
    }
}

/** Masks made larger and smaller, true = in it. ⚠ Pure, and as OpenCV does it. */
internal object Masks {
    /** [m] larger by [r] pixels each way, a square. */
    fun grown(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray = spread(m, w, h, r, true)

    /** …and smaller. ⚠ The picture's edge takes nothing away, as in OpenCV. */
    fun shrunk(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray = spread(m, w, h, r, false)

    /** [m] larger by a disc of [r] pixels, OpenCV's `MORPH_ELLIPSE` of 2r + 1. */
    fun round(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        // Half the disc's width at each row off its middle.
        val half = IntArray(2 * r + 1) { Math.rint(r * kotlin.math.sqrt((r * r - (it - r) * (it - r)) * (1.0 / maxOf(1, r * r)))).toInt() }
        // Every run of a row, widened, counted into the rows it reaches: +1 where it begins, -1 after its end.
        val edge = IntArray((w + 1) * h)
        for (y in 0 until h) {
            var x = 0
            while (x < w) {
                if (!m[y * w + x]) { x++; continue }
                val from = x
                while (x < w && m[y * w + x]) x++
                for (i in half.indices) {
                    val row = y + i - r
                    if (row !in 0 until h) continue
                    edge[row * (w + 1) + maxOf(0, from - half[i])]++
                    edge[row * (w + 1) + minOf(w, x + half[i])]--
                }
            }
        }
        val out = BooleanArray(m.size)
        for (y in 0 until h) { var n = 0; for (x in 0 until w) { n += edge[y * (w + 1) + x]; out[y * w + x] = n > 0 } }
        return out
    }

    /** …and smaller by it. ⚠ The picture's edge takes nothing away, as in OpenCV. */
    fun roundOff(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray =
        round(BooleanArray(m.size) { !m[it] }, w, h, r).also { for (i in it.indices) it[i] = !it[i] }

    /** Which piece each pixel of [m] belongs to, from 1 (0: none), and the pieces' sizes. [corners]: pixels that touch at a corner hang together. */
    fun pieces(m: BooleanArray, w: Int, h: Int, corners: Boolean): Pair<IntArray, IntArray> {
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
                    if (m[j] && id[j] == 0 && (corners || xx == x || yy == y)) { id[j] = n; stack[top++] = j }
                }
            }
            sizes += count
        }
        return id to sizes.toIntArray()
    }

    /** A pixel takes [value] when any within [r] has it: along the rows, then down the columns. */
    private fun spread(m: BooleanArray, w: Int, h: Int, r: Int, value: Boolean): BooleanArray {
        fun pass(from: BooleanArray, lines: Int, length: Int, line: Int, next: Int): BooleanArray {
            val out = BooleanArray(from.size) { !value }
            for (l in 0 until lines) {
                var last = -r - 1
                // Ahead by r: the newest hit at or before i + r.
                for (i in 0 until length + r) {
                    if (i < length && from[l * line + i * next] == value) last = i
                    val at = i - r
                    if (at in 0 until length && last >= at - r) out[l * line + at * next] = value
                }
            }
            return out
        }
        return pass(pass(m, h, w, w, 1), w, h, 1, w)
    }
}
