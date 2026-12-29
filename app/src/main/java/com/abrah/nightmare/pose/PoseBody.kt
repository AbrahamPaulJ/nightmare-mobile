package com.abrah.nightmare.pose

import android.content.Context
import android.graphics.Bitmap
import com.abrah.nightmare.pose.V3.Companion.cross
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * ⭐ The picture Anima's pose net reads: a smooth shaded body in one colour on black, with an outline, in the pose of one person's 133 points
 * ([WholeBodyPose.points]). Limb lengths as read; forward and back are guessed from them.
 *
 * ⚠ A port of the study's `fit.py` (`ours`) and `mesh2.py` (`skin`, `draw`), as they are, because its counts belong to those pictures. Known
 * limits, kept: a hand behind the back is laid on the front, and people who bend or are cut by the frame can get a wrong neck or arm.
 * The body is MakeHuman's, CC0 (`assets/pose_body.dat`).
 */
object PoseBody {
    private const val OK = .3
    // Shares of the height: upper arm, forearm, thigh, shin, trunk, shoulders' width.
    private const val UP = .165
    private const val FO = .15
    private const val TH = .24
    private const val SH = .23
    private const val TO = .32
    private const val SW = .21
    /** DWPose's body points in OpenPose's order, the neck (1) made from the shoulders. */
    private val ORDER = intArrayOf(0, 15, 14, 17, 16, 5, 2, 6, 3, 7, 4, 11, 8, 12, 9, 13, 10)

    @Volatile private var kept: Body? = null

    /**
     * ⭐ [points] (133 of x, y, score) as the pose net's picture of [w] by [h], or null when too little of the person was read.
     * ⚠ Always cut to the swap's [mask]: somebody seen to the waist gets legs made up, which ran into the panel below, also when the knees counted as read. Blocking, a second or two.
     */
    fun picture(context: Context, points: FloatArray, w: Int, h: Int, mask: BooleanArray? = null): Bitmap? {
        val body = kept ?: Body(context.assets.open("pose_body.dat").use { it.readBytes() }).also { kept = it }
        val px = draw(body, points, w, h, mask) ?: return null
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    internal fun draw(body: Body, points: FloatArray, w: Int, h: Int, mask: BooleanArray? = null): IntArray? {
        val fit = Fit.of(points) ?: return null
        val px = BodyPainter.paint(body.skin(fit), body.triangles, w, h)
        if (mask != null) for (i in px.indices) if (!mask[i]) px[i] = BodyPainter.BLACK
        return px
    }

    /** What [Body.skin] needs: the joints flat ([p], y down) and in space ([q], y up, z toward us), and how head, hands and feet turn. */
    internal class Fit(
        val p: Array<DoubleArray>, val q: Array<V3>, val tall: Double, val yaw: Double, val roll: Double,
        val hands: List<Hand>, val feet: List<V3?>,
    ) {
        class Hand(val to: V3?, val curl: Double, val palm: V3)

        companion object {
            fun of(k: FloatArray): Fit? {
                fun x(i: Int) = k[i * 3].toDouble()
                fun y(i: Int) = k[i * 3 + 1].toDouble()
                fun score(i: Int) = k[i * 3 + 2].toDouble()
                val raw = Array(18) { doubleArrayOf(Double.NaN, Double.NaN) }
                ORDER.forEachIndexed { c, j -> if (score(c) >= OK) raw[j] = doubleArrayOf(x(c), y(c)) }
                // ⚠ A face and a hand are not a pose, nor is somebody seen from the chest up: hips can be guessed, but no picture drawn so was looked at.
                if (!seen(raw, 2) && !seen(raw, 5) || !seen(raw, 8) && !seen(raw, 11)) return null
                if (seen(raw, 2) && seen(raw, 5)) raw[1] = mid(raw[2], raw[5])
                val s = height(raw) ?: return null
                val p = trunk(raw, s)
                if (listOf(0, 1, 2, 5, 8, 11, 14, 15, 16, 17).any { !seen(p, it) }) return null
                fun not(i: Int) = !seen(p, i)

                // Which way the body looks: (across, toward us).
                val c = (p[5][0] - p[2][0]) / (SW * s); val c2 = (p[11][0] - p[8][0]) / (.6 * SW * s)
                val co = (.7 * c + .3 * c2).coerceIn(-1.0, 1.0)
                val so = if (abs(co) > .9) 0.0 else sqrt(1 - co * co) * if (p[0][0] - p[1][0] > 0) 1 else -1
                val front = if (co > .3) 1.0 else if (co < -.3) -1.0 else 0.0 // 0: from the side
                val near = if (so >= 0) doubleArrayOf(1.0, -1.0) else doubleArrayOf(-1.0, 1.0)
                fun ahead(other: Double) = if (front != 0.0) front else other
                val q = Array(18) { V3(p[it][0], -p[it][1], 0.0) }
                val wide = SW * s / 2
                fun z(i: Int, v: Double) { q[i] = V3(q[i].x, q[i].y, v) }
                z(2, so * wide); z(5, -so * wide); z(8, so * wide * .6); z(11, -so * wide * .6)
                /** How far a limb of length [l] comes out of the picture when it is seen shorter. ⚠ Its other end not read: not at all. */
                fun out(a: Int, b: Int, l: Double): Double {
                    val d = dist(p[a], p[b])
                    return if (d.isNaN() || d > .8 * l * s) 0.0 else sqrt(maxOf((l * s) * (l * s) - d * d, 0.0))
                }
                fun down(a: Int, b: Int, l: Double, v: V3) { q[b] = q[a] + v * (l * s / v.length) }

                val feet = listOf(intArrayOf(8, 9, 10, 20, 21), intArrayOf(11, 12, 13, 17, 18)).mapIndexed { i, (hip, kn, an, t0, t1) ->
                    if (not(kn)) down(hip, kn, TH, V3(0.0, -1.0, 0.0)) else z(kn, q[hip].z + ahead(near[i] * .5) * out(hip, kn, TH))
                    if (not(an)) down(kn, an, SH, V3(0.0, -1.0, 0.0)) else z(an, q[kn].z - ahead(near[i] * -.3) * out(kn, an, SH))
                    if (minOf(score(t0), score(t1)) < OK || not(an)) return@mapIndexed null
                    val dx = (x(t0) + x(t1)) / 2 - p[an][0]; val dy = (y(t0) + y(t1)) / 2 - p[an][1]
                    if (hypot(dx, dy) < .01 * s) null
                    else V3(dx, -dy, sqrt(maxOf((.085 * s) * (.085 * s) - dx * dx - dy * dy, 0.0)) * ahead(.3)) * (1 / s)
                }

                val hands = listOf(intArrayOf(2, 3, 4, 112), intArrayOf(5, 6, 7, 91)).mapIndexed { i, (sh, el, wr, h0) ->
                    val sg = ahead(near[i])
                    if (not(el)) down(sh, el, UP, V3((if (i == 0) -.25 else .25) * co, -1.0, 0.0)) else z(el, q[sh].z + sg * .5 * out(sh, el, UP))
                    if (not(wr)) down(el, wr, FO, V3(if (i == 0) -.05 else .05, -1.0, .25 * front))
                    else {
                        z(wr, q[el].z + sg * out(el, wr, FO))
                        val a = p[1]; val b = mid(p[8], p[11])
                        val t = along(p[wr], a, b).coerceIn(-.4, 1.1)
                        val half = maxOf(abs(p[5][0] - p[2][0]) * .5, .06 * s)
                        if (t > 0 && off(p[wr], a, b, t) < half) z(wr, if (front >= 0) maxOf(q[wr].z, .10 * s) else minOf(q[wr].z, -.10 * s)) // a hand over the trunk lies on it
                        else if (t <= 0 && dist(p[wr], mid(p[16], p[17])) < .085 * s) z(wr, if (front >= 0) maxOf(q[wr].z, .10 * s) else minOf(q[wr].z, -.08 * s)) // a hand at the face
                        for ((hip, kn) in listOf(8 to 9, 11 to 12)) if (!not(kn)) { // a hand on a raised thigh
                            val f = along(p[wr], p[hip], p[kn]).coerceIn(0.0, 1.0)
                            if (f > .15 && off(p[wr], p[hip], p[kn], f) < .06 * s && abs(q[kn].z - q[hip].z) > .08 * s) z(wr, maxOf(q[wr].z, q[hip].z + (q[kn].z - q[hip].z) * f + .05 * s))
                        }
                        val middle = (q[sh].z + q[wr].z) / 2
                        if (t > -.4 && abs(q[wr].z) >= .1 * s) z(el, if (front >= 0) maxOf(q[el].z, middle * .6) else minOf(q[el].z, middle * .6))
                    }
                    val inward = V3(if (i == 0) 1.0 else -1.0, 0.0, 0.0) * if (abs(co) > .3) co else 1.0
                    fun hand(j: Int) = doubleArrayOf(x(h0 + j) - x(h0), y(h0 + j) - y(h0))
                    val d = listOf(5, 9, 13, 17).map(::hand).let { l -> doubleArrayOf(l.sumOf { it[0] } / 4, l.sumOf { it[1] } / 4) }
                    val n = hypot(d[0], d[1])
                    if ((0 until 21).map { score(h0 + it) }.sorted()[10] < OK || not(wr) || n <= .012 * s) return@mapIndexed Hand(null, 22.0, inward + V3(0.0, 0.0, -.2))
                    val tip = listOf(8, 12, 16, 20).sumOf { j -> hand(j).let { hypot(it[0], it[1]) } } / 4
                    val curl = 70 + ((tip / n - .9) / (1.9 - .9)).coerceIn(0.0, 1.0) * (6 - 70)
                    val zz = sqrt(maxOf((.055 * s) * (.055 * s) - n * n, 0.0)) * .8 * front
                    val f = hand(5); val l = hand(17)
                    val turned = ((f[0] * -l[1] + f[1] * l[0]) / maxOf(hypot(f[0], f[1]) * hypot(l[0], l[1]), 1e-6) / .7).coerceIn(-1.0, 1.0) * if (i == 0) 1 else -1
                    Hand(V3(d[0], -d[1], zz) * (1 / s), curl, V3(0.0, 0.0, turned) + inward * sqrt(1 - turned * turned))
                }

                val ears = mid(p[16], p[17]); val apart = dist(p[16], p[17])
                var yaw = deg(asin(((p[0][0] - ears[0]) / (.070 * s)).coerceIn(-1.0, 1.0)))
                var roll = 0.0
                val face = score(0) >= OK && (score(1) >= OK || score(2) >= OK)
                if (!face) yaw = if (front < 0) 180 - deg(asin(so.coerceIn(-1.0, 1.0))) else deg(atan2(so, maxOf(co, 0.0)))
                else if (apart > .045 * s && p[17][0] > p[16][0]) roll = (-deg(atan2(p[17][1] - p[16][1], p[17][0] - p[16][0]))).coerceIn(-35.0, 35.0)
                if (face && apart < .03 * s) yaw = Math.signum(yaw) * maxOf(abs(yaw), 62.0)
                return Fit(p, q, s, yaw, roll, hands, feet)
            }

            private fun seen(p: Array<DoubleArray>, i: Int) = !p[i][0].isNaN() && !p[i][1].isNaN()
            private fun mid(a: DoubleArray, b: DoubleArray) = doubleArrayOf((a[0] + b[0]) / 2, (a[1] + b[1]) / 2)
            private fun dist(a: DoubleArray, b: DoubleArray) = hypot(a[0] - b[0], a[1] - b[1])
            private fun mean(p: Array<DoubleArray>, vararg i: Int): DoubleArray? =
                i.filter { seen(p, it) }.takeIf { it.isNotEmpty() }?.let { l -> doubleArrayOf(l.sumOf { p[it][0] } / l.size, l.sumOf { p[it][1] } / l.size) }

            /** Where [p] lies along [a] to [b], 0 to 1 between them. */
            private fun along(p: DoubleArray, a: DoubleArray, b: DoubleArray): Double {
                val x = b[0] - a[0]; val y = b[1] - a[1]
                return ((p[0] - a[0]) * x + (p[1] - a[1]) * y) / maxOf(x * x + y * y, 1.0)
            }
            private fun off(p: DoubleArray, a: DoubleArray, b: DoubleArray, t: Double) = hypot(p[0] - a[0] - (b[0] - a[0]) * t, p[1] - a[1] - (b[1] - a[1]) * t)

            /** The person's height out of what was read, as [DepthFigure]. */
            private fun height(p: Array<DoubleArray>): Double? {
                fun d(a: Int, b: Int) = dist(p[a], p[b])
                val hips = mean(p, 8, 11)
                val r = listOf(hips?.let { dist(p[1], it) / TO } ?: Double.NaN, d(8, 9) / TH, d(11, 12) / TH, d(9, 10) / SH, d(12, 13) / SH).filter { it > 0 }.sorted()
                    .ifEmpty { listOf(d(2, 5) / .23, d(2, 3) / UP, d(5, 6) / UP, d(3, 4) / FO, d(6, 7) / FO).filter { it > 0 }.sorted() }
                return if (r.isEmpty()) null else minOf(r.last(), 1.35 * r[r.size / 2])
            }

            /** What is missing of the trunk and the head, filled in. */
            private fun trunk(raw: Array<DoubleArray>, tall: Double): Array<DoubleArray> {
                val p = Array(18) { raw[it].copyOf() }
                fun not(i: Int) = !seen(p, i)
                fun plus(a: DoubleArray, x: Double, y: Double) = doubleArrayOf(a[0] + x, a[1] + y)
                val none = doubleArrayOf(Double.NaN, Double.NaN)
                if (not(1)) p[1] = mean(p, 2, 5) ?: mean(p, 0, 14, 15, 16, 17)?.let { plus(it, 0.0, .11 * tall) } ?: none
                if (not(2)) p[2] = if (!not(5)) doubleArrayOf(2 * p[1][0] - p[5][0], 2 * p[1][1] - p[5][1]) else plus(p[1], -.1 * tall, 0.0)
                if (not(5)) p[5] = doubleArrayOf(2 * p[1][0] - p[2][0], 2 * p[1][1] - p[2][1])
                fun share(at: DoubleArray, a: Int, b: Int) = plus(at, (p[a][0] - p[b][0]) * .6, (p[a][1] - p[b][1]) * .6)
                if (not(8) && not(11)) {
                    val dx = p[5][0] - p[2][0]; val dy = p[5][1] - p[2][1]; val n = hypot(dx, dy)
                    val h = if (n < .08 * tall) plus(p[1], 0.0, TO * tall) else (if (dx < 0) -1 else 1).let { plus(p[1], it * -dy / n * TO * tall, it * dx / n * TO * tall) }
                    p[8] = share(h, 2, 1); p[11] = share(h, 5, 1)
                } else if (not(8)) p[8] = share(p[11], 2, 5) else if (not(11)) p[11] = share(p[8], 5, 2)
                val head = mean(p, 0, 14, 15, 16, 17) ?: plus(p[1], 0.0, -.11 * tall)
                for (i in intArrayOf(0, 14, 15, 16, 17)) if (not(i)) p[i] = head
                return p
            }
        }
    }

    /** The body at rest: points, triangles, bones, and which bones carry each point. */
    internal class Body(file: ByteArray) {
        private class Bone(val head: V3, val tail: V3)
        private val bones = LinkedHashMap<String, Bone>()
        private val names: List<String>
        private val points: DoubleArray
        val triangles: IntArray
        private val carriers: Int
        private val by: ByteArray
        private val weight: ByteArray
        private val rest: Double

        init {
            val b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
            require(b.int == 0x31424D4E) { "pose_body.dat is not the body" }
            val n = b.short.toInt(); val t = b.short.toInt() and 0xFFFF; val count = b.short.toInt(); carriers = b.short.toInt()
            val low = DoubleArray(3) { b.float.toDouble() }; val step = DoubleArray(3) { b.float.toDouble() }
            rest = b.float.toDouble()
            fun v() = V3(b.float.toDouble(), b.float.toDouble(), b.float.toDouble())
            repeat(count) { val name = ByteArray(b.get().toInt()).also(b::get).toString(Charsets.US_ASCII); bones[name] = Bone(v(), v()) }
            names = bones.keys.toList()
            points = DoubleArray(n * 3) { low[it % 3] + (b.short.toInt() and 0xFFFF) * step[it % 3] }
            triangles = IntArray(t * 3) { b.short.toInt() and 0xFFFF }
            by = ByteArray(n * carriers).also(b::get)
            weight = ByteArray(n * carriers).also(b::get)
        }

        /** The points of the body in [f]'s pose: x, y (down) in pixels, z toward us. */
        fun skin(f: Fit): DoubleArray {
            val q = f.q; val p = f.p
            fun head(b: String) = bones[b]!!.head
            val s = f.tall / rest
            val moves = HashMap<String, Move>()
            val shR = head("upperarm01.R"); val shL = head("upperarm01.L"); val hpR = head("upperleg01.R"); val hpL = head("upperleg01.L")
            val rs = (shR + shL) * .5; val rh = (hpR + hpL) * .5
            val ts = (q[2] + q[5]) * .5; val th = (q[8] + q[11]) * .5
            fun frame(across: V3, up: V3, ra: V3, ru: V3) = axes(across, up) * axes(ra, ru).t()
            val up = ts - th
            val rc = frame(q[5] - q[2], up, shL - shR, rs - rh); val rp = frame(q[11] - q[8], up, hpL - hpR, rs - rh)
            val kc = (q[5] - q[2]).length / (s * (shL - shR).length); val kp = minOf((q[11] - q[8]).length / (s * (hpL - hpR).length), 1.12)
            val kt = up.length / (s * (rs - rh).length)
            fun trunk(t: Double): Move { // 0 hips, 1 shoulders
                val l = (rp + (rc - rp) * t).turn() * stretch(rs - rh, kt) * stretch(shL - shR, kp + (kc - kp) * t) * s
                return Move(l, th + (ts - th) * t - l * (rh + (rs - rh) * t))
            }
            moves["spine05"] = trunk(0.0)
            for (b in listOf("spine04", "spine03", "spine02", "spine01")) {
                val m = (bones[b]!!.head + bones[b]!!.tail) * .5
                moves[b] = trunk(((m - rh).dot(rs - rh) / (rs - rh).dot(rs - rh)).coerceIn(0.0, 1.0))
            }
            val chest = trunk(1.0)
            moves["breast.L"] = chest
            // The head: its eyes on the pose's, turned by the nose.
            val ear = (head("eye.L") + head("eye.R")) * .5 + V3(0.0, 0.0, -.75)
            val turn = about(V3(0.0, 0.0, 1.0), f.roll) * about(V3(0.0, 1.0, 0.0), f.yaw)
            val te = V3((p[16][0] + p[17][0]) / 2, -(p[14][1] + p[15][1]) / 2, ts.z)
            val hm = Move(turn * (1.10 * s), te - turn * ear * (1.10 * s))
            moves["head"] = hm
            for ((b, t) in listOf("neck01" to .15, "neck02" to .5, "neck03" to .85)) moves[b] = Move(chest.l * (1 - t) + hm.l * t, chest.o * (1 - t) + hm.o * t)

            for ((k, side) in listOf("R", "L").withIndex()) {
                val (sh, el, wr) = if (k == 0) Triple(2, 3, 4) else Triple(5, 6, 7)
                val (hip, kn, an) = if (k == 0) Triple(8, 9, 10) else Triple(11, 12, 13)
                /** A limb from [a] to [b] at rest onto [ta] to [tb]: its movement, and its turn alone. */
                fun limb(a: V3, b: V3, ta: V3, tb: V3, from: M3): Pair<Move, M3> {
                    val r = between(from * (b - a), tb - ta) * from
                    val l = r * stretch(b - a, (tb - ta).length / (s * (b - a).length)) * s
                    return Move(l, ta - l * a) to r
                }
                val hand = f.hands[k]
                val r0 = head("upperarm01.$side"); val r1 = head("lowerarm01.$side"); val r2 = head("wrist.$side")
                val (upper, ru) = limb(r0, r1, q[sh], q[el], rc)
                val (fore, rl) = limb(r1, r2, q[el], q[wr], rc)
                moves["upperarm01.$side"] = upper
                moves["lowerarm01.$side"] = fore
                // The shoulder follows the arm part of the way, about the joint, so that it keeps its volume.
                val d = ru * rc.t()
                val angle = deg(acos(((d[0, 0] + d[1, 1] + d[2, 2] - 1) / 2).coerceIn(-1.0, 1.0)))
                val axis = V3(d[2, 1] - d[1, 2], d[0, 2] - d[2, 0], d[1, 0] - d[0, 1])
                for ((b, share, joint) in listOf(Triple("shoulder01.$side", .55, r0), Triple("clavicle.$side", if (angle > 45) .22 else .08, head("clavicle.$side")))) {
                    val l = if (angle > 1) about(axis, angle * share) * chest.l else chest.l
                    moves[b] = Move(l, chest.l * joint + chest.o - l * joint)
                }
                val finger = bones["finger3-3.$side"]!!.tail - r2
                val to = hand.to ?: (q[wr] - q[el])
                val palm = palmAtRest(side)
                var rw = between(rl * finger, to) * rl
                run { // the palm turned to where it looks
                    val a = to.unit()
                    fun flat(v: V3) = (v - a * v.dot(a)).unit()
                    val n = flat(rw * palm); val w = flat(hand.palm)
                    rw = about(a, deg(atan2(cross(n, w).dot(a), n.dot(w)))) * rw
                }
                val hl = rw * (s * 1.05)
                val whole = Move(hl, q[wr] - hl * r2)
                moves["wrist.$side"] = whole
                for (i in 1..5) {
                    var last = whole
                    for (j in 1..3) {
                        val b = bones["finger$i-$j.$side"]!!
                        val l = last.l * about(cross(b.tail - b.head, palm), hand.curl * if (i == 1) .5 else 1.0)
                        last = Move(l, last.l * b.head + last.o - l * b.head)
                        moves["finger$i-$j.$side"] = last
                    }
                }
                val g0 = head("upperleg01.$side"); val g1 = head("lowerleg01.$side"); val g2 = head("foot.$side")
                moves["upperleg01.$side"] = limb(g0, g1, q[hip], q[kn], rp).first
                moves["lowerleg01.$side"] = limb(g1, g2, q[kn], q[an], rp).first
                val rf = f.feet[k]?.let { between(rp * (head("toe3-1.$side") - g2), it) * rp } ?: rp
                moves["foot.$side"] = Move(rf * s, q[an] - rf * s * g2)
            }

            val all = names.map { moves[it] }
            val out = DoubleArray(points.size)
            for (i in 0 until points.size / 3) {
                val v = V3(points[i * 3], points[i * 3 + 1], points[i * 3 + 2])
                var x = 0.0; var y = 0.0; var z = 0.0
                for (j in 0 until carriers) {
                    val w = (weight[i * carriers + j].toInt() and 0xFF) / 255.0
                    if (w == 0.0) continue
                    val m = all[by[i * carriers + j].toInt()]!!
                    val at = m.l * v + m.o
                    x += at.x * w; y += at.y * w; z += at.z * w
                }
                out[i * 3] = x; out[i * 3 + 1] = -y; out[i * 3 + 2] = z
            }
            return out
        }

        private fun palmAtRest(side: String): V3 {
            val a = bones["wrist.$side"]!!.head
            return cross(bones["finger2-1.$side"]!!.head - a, bones["finger5-1.$side"]!!.head - a).unit() * if (side == "R") 1.0 else -1.0
        }
    }

    /** A movement: turned and stretched by [l], then moved by [o]. */
    private class Move(val l: M3, val o: V3)

    private fun deg(r: Double) = r * 180 / PI

    /** The turn that lays [a] onto [b] the short way. */
    private fun between(a: V3, b: V3): M3 {
        val u = a.unit(); val w = b.unit(); val v = cross(u, w); val c = u.dot(w)
        if (c < -.9999) return M3(doubleArrayOf(1.0, 0.0, 0.0, 0.0, -1.0, 0.0, 0.0, 0.0, -1.0))
        val k = M3.skew(v)
        return M3.ONE + k + k * k * (1 / (1 + c))
    }

    private fun about(axis: V3, degrees: Double): M3 {
        val t = degrees * PI / 180; val k = M3.skew(axis.unit())
        return M3.ONE + k * sin(t) + k * k * (1 - cos(t))
    }

    private fun stretch(along: V3, k: Double): M3 {
        val u = along.unit(); val v = doubleArrayOf(u.x, u.y, u.z)
        return M3(DoubleArray(9) { (if (it / 3 == it % 3) 1.0 else 0.0) + (k - 1) * v[it / 3] * v[it % 3] })
    }

    private fun axes(across: V3, up: V3): M3 {
        val u = up.unit(); val x = (across - u * across.dot(u)).unit(); val z = cross(x, u)
        return M3(doubleArrayOf(x.x, u.x, z.x, x.y, u.y, z.y, x.z, u.z, z.z))
    }
}

internal class V3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = V3(x * k, y * k, z * k)
    fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    val length get() = sqrt(dot(this))
    fun unit() = this * (1 / maxOf(length, 1e-9))

    companion object {
        fun cross(a: V3, b: V3) = V3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)
    }
}

/** Three by three, row by row. */
internal class M3(private val a: DoubleArray) {
    operator fun get(r: Int, c: Int) = a[r * 3 + c]
    operator fun plus(o: M3) = M3(DoubleArray(9) { a[it] + o.a[it] })
    operator fun minus(o: M3) = M3(DoubleArray(9) { a[it] - o.a[it] })
    operator fun times(k: Double) = M3(DoubleArray(9) { a[it] * k })
    operator fun times(o: M3) = M3(DoubleArray(9) { i -> (0..2).sumOf { a[i / 3 * 3 + it] * o.a[it * 3 + i % 3] } })
    operator fun times(v: V3) = V3(a[0] * v.x + a[1] * v.y + a[2] * v.z, a[3] * v.x + a[4] * v.y + a[5] * v.z, a[6] * v.x + a[7] * v.y + a[8] * v.z)
    fun t() = M3(DoubleArray(9) { a[it % 3 * 3 + it / 3] })

    /** ⭐ The pure turn nearest to this one (numpy's u @ v of an SVD), by halving toward the inverse's transpose. */
    fun turn(): M3 {
        var m = this
        repeat(40) {
            val r = m.a
            val c = doubleArrayOf(
                r[4] * r[8] - r[5] * r[7], r[5] * r[6] - r[3] * r[8], r[3] * r[7] - r[4] * r[6],
                r[2] * r[7] - r[1] * r[8], r[0] * r[8] - r[2] * r[6], r[1] * r[6] - r[0] * r[7],
                r[1] * r[5] - r[2] * r[4], r[2] * r[3] - r[0] * r[5], r[0] * r[4] - r[1] * r[3],
            )
            val det = r[0] * c[0] + r[1] * c[1] + r[2] * c[2]
            if (abs(det) < 1e-12) return m
            m = M3(DoubleArray(9) { (r[it] + c[it] / det) / 2 })
        }
        return m
    }

    companion object {
        val ONE = M3(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0))
        fun skew(v: V3) = M3(doubleArrayOf(0.0, -v.z, v.y, v.z, 0.0, -v.x, -v.y, v.x, 0.0))
    }
}

/** ⭐ `mesh2.draw`: a depth buffer at twice the size, smooth normals, a soft light from the upper left, a second one, a gloss, the outline. ⚠ Pure. */
internal object BodyPainter {
    const val BLACK = 0xFF000000.toInt()
    private val COLOUR = doubleArrayOf(215.0, 140.0, 60.0)
    /** The colour opposite to [COLOUR], full. */
    private const val OUTLINE = 0xFF007FFF.toInt()
    private const val SS = 2
    private const val NOTHING = -1e8f

    fun paint(points: DoubleArray, triangles: IntArray, w: Int, h: Int): IntArray {
        val v = DoubleArray(points.size) { points[it] * SS }
        val bw = w * SS; val bh = h * SS
        val normal = DoubleArray(v.size)
        val toUs = BooleanArray(triangles.size / 3)
        for (t in toUs.indices) {
            val a = triangles[t * 3] * 3; val b = triangles[t * 3 + 1] * 3; val c = triangles[t * 3 + 2] * 3
            val ux = v[b] - v[a]; val uy = v[b + 1] - v[a + 1]; val uz = v[b + 2] - v[a + 2]
            val wx = v[c] - v[a]; val wy = v[c + 1] - v[a + 1]; val wz = v[c + 2] - v[a + 2]
            val nx = uy * wz - uz * wy; val ny = uz * wx - ux * wz; val nz = ux * wy - uy * wx
            for (i in intArrayOf(a, b, c)) { normal[i] -= nx; normal[i + 1] -= ny; normal[i + 2] -= nz }
            toUs[t] = nz < 0 // y is turned over, so a face toward us has its normal away
        }
        for (i in normal.indices step 3) {
            val n = maxOf(sqrt(normal[i] * normal[i] + normal[i + 1] * normal[i + 1] + normal[i + 2] * normal[i + 2]), 1e-9)
            normal[i] /= n; normal[i + 1] /= n; normal[i + 2] /= n
        }
        // ⚠ Which triangle is in front, not its normal: 32 MB for a whole picture in place of 100.
        val depth = FloatArray(bw * bh) { NOTHING }
        val front = IntArray(bw * bh) { -1 }
        for (t in toUs.indices) if (toUs[t]) over(v, triangles, t, bw, bh) { i, l0, l1, l2, a, b, c ->
            val z = (l0 * v[a + 2] + l1 * v[b + 2] + l2 * v[c + 2]).toFloat()
            if (z > depth[i]) { depth[i] = z; front[i] = t }
        }
        val sum = FloatArray(w * h * 3)
        for (t in toUs.indices) if (toUs[t]) over(v, triangles, t, bw, bh) { i, l0, l1, l2, a, b, c ->
            if (front[i] == t) shade(
                l0 * normal[a] + l1 * normal[b] + l2 * normal[c], l0 * normal[a + 1] + l1 * normal[b + 1] + l2 * normal[c + 1],
                l0 * normal[a + 2] + l1 * normal[b + 2] + l2 * normal[c + 2], sum, (i / bw / SS * w + i % bw / SS) * 3,
            )
        }
        val out = IntArray(w * h) { i ->
            fun at(c: Int) = Math.rint(sum[i * 3 + c] / (SS * SS).toDouble()).toInt().coerceIn(0, 255)
            BLACK or (at(0) shl 16) or (at(1) shl 8) or at(2)
        }
        outline(out, depth, w, h)
        return out
    }

    /** [put] at every pixel of triangle [t], with the shares of its three corners. */
    private inline fun over(v: DoubleArray, triangles: IntArray, t: Int, w: Int, h: Int, put: (Int, Double, Double, Double, Int, Int, Int) -> Unit) {
        val a = triangles[t * 3] * 3; val b = triangles[t * 3 + 1] * 3; val c = triangles[t * 3 + 2] * 3
        val x0 = maxOf(floor(minOf(v[a], v[b], v[c])).toInt(), 0); val x1 = minOf(ceil(maxOf(v[a], v[b], v[c])).toInt(), w - 1)
        val y0 = maxOf(floor(minOf(v[a + 1], v[b + 1], v[c + 1])).toInt(), 0); val y1 = minOf(ceil(maxOf(v[a + 1], v[b + 1], v[c + 1])).toInt(), h - 1)
        val d = (v[b + 1] - v[c + 1]) * (v[a] - v[c]) + (v[c] - v[b]) * (v[a + 1] - v[c + 1])
        if (x0 > x1 || y0 > y1 || abs(d) < 1e-9) return
        for (y in y0..y1) for (x in x0..x1) {
            val l0 = ((v[b + 1] - v[c + 1]) * (x - v[c]) + (v[c] - v[b]) * (y - v[c + 1])) / d
            val l1 = ((v[c + 1] - v[a + 1]) * (x - v[c]) + (v[a] - v[c]) * (y - v[c + 1])) / d
            val l2 = 1 - l0 - l1
            if (l0 >= -1e-6 && l1 >= -1e-6 && l2 >= -1e-6) put(y * w + x, l0, l1, l2, a, b, c)
        }
    }

    private val KEY = V3(.45, -.55, .75).unit()
    private val FILL = V3(-.8, -.1, .5).unit()
    private val KEY_GLOSS = (KEY + V3(0.0, 0.0, 1.0)).unit()
    private val FILL_GLOSS = (FILL + V3(0.0, 0.0, 1.0)).unit()

    private fun shade(x: Double, y: Double, z: Double, sum: FloatArray, at: Int) {
        val n = V3(x, y, z).unit().let { if (it.z < 0) it * -1.0 else it }
        val light = .34 + .50 * maxOf(n.dot(KEY), 0.0) + .16 * maxOf(n.dot(FILL), 0.0)
        val gloss = .34 * maxOf(n.dot(KEY_GLOSS), 0.0).pow(28) + .12 * maxOf(n.dot(FILL_GLOSS), 0.0).pow(24)
        for (c in 0..2) sum[at + c] += (COLOUR[c] * light * 1.05 + (COLOUR[c] * .55 + 115) * gloss).coerceIn(0.0, 255.0).toFloat()
    }

    /** Around the body, and where one part of it lies clearly before another. */
    private fun outline(px: IntArray, depth: FloatArray, w: Int, h: Int) {
        val step = .012 * maxOf(w, h) * SS
        val reach = 4.0 * minOf(w, h) / 768 / 2
        val r = reach.toInt()
        val near = (-r..r).flatMap { y -> (-r..r).map { x -> x to y } }.filter { (x, y) -> x * x + y * y <= reach * reach }
        fun z(x: Int, y: Int) = depth[y * SS * w * SS + x * SS].toDouble()
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val here = z(x, y)
            if (abs(here - z(x - 1, y)) <= step && abs(here - z(x, y - 1)) <= step) continue
            for ((dx, dy) in near) { val a = x + dx; val b = y + dy; if (a in 0 until w && b in 0 until h) px[b * w + a] = OUTLINE }
        }
    }
}
