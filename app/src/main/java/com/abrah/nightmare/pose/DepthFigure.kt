package com.abrah.nightmare.pose

import com.abrah.nightmare.pose.OpenPoseRender.Pose
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * ⭐⭐ A pose drawn as DEPTH, near is bright, for a control model that reads depth and no skeleton (Anima's, [com.abrah.nightmare.AnimaControl]):
 * every person as a plain body of rounded limbs, on a floor that runs to the horizon where the feet are in the picture.
 *
 * ⚠ Joints are flat and a body is not, so its depth is reckoned: a limb drawn shorter than a body's own proportions points at
 * the viewer or away. Toward the viewer is the guess for someone who faces us (a knee of one sitting, a hand before the chest),
 * away for someone seen from behind. Nothing here is a detector: the outline is what steers the picture, the shading helps.
 *
 * ⭐ With a [BodyShape] the pose keeps its directions and gets that person's lengths and widths ([refit]), a hand on the body stays on it.
 * Without one every measure below is what it always was.
 */
object DepthFigure {

    /** Body measures as shares of the standing height. */
    private const val TORSO = .32f
    private const val THIGH = .24f
    private const val SHIN = .23f
    private const val UPPER_ARM = .165f
    private const val FOREARM = .15f
    private const val SHOULDERS = .23f

    /** The largest person's plane, and where the floor begins, as shares of the brightest value. */
    private const val PLANE = 1f / 1.2f
    private const val FLOOR_FROM = .12f
    /** The horizon over the feet, in heights: a camera at the chest. */
    private const val HORIZON = .72f

    /** The figure's head, chin to crown, and its middle to the crown, in heights. */
    internal const val HEAD = .157f
    internal const val HEAD_UP = .081f

    /** ⚠ Pure: 0..255 a pixel, row-major. Joints normalised over the picture, as [Pose] holds them. [shape]: everybody's own body, null = the figure's.
     * [front]: a figure that shows where its front is, for a ready pose; a pose found in a photo is drawn without. */
    fun depth(people: List<Pose>, width: Int, height: Int, shape: BodyShape? = null, front: Boolean = shape != null): ByteArray {
        val bodies = people.mapNotNull { Body.of(it, width, height, shape, front) }
        val at = FloatArray(width * height)
        val tallest = bodies.maxOfOrNull { it.tall }
        if (tallest != null) {
            floor(at, width, height, bodies.maxBy { it.tall })
            // ⚠ The camera's distance in heights, for a lens that sees about 40 degrees: closer for a close-up, never inside it.
            for (b in bodies) b.draw(at, width, height, plane = b.tall / tallest, camera = max(1.6f, 1.37f * height / b.tall) * b.tall)
        }
        return ByteArray(at.size) { i -> ((at[i] * PLANE).coerceIn(0f, 1f).pow(.9f) * 255f + .5f).toInt().toByte() }
    }

    /** A figure's outline (true = person), its 18 joints in pixels and its height: what [BodyShape] measures the figure with. */
    internal class Outline(val mask: BooleanArray, val x: FloatArray, val y: FloatArray, val tall: Float)

    internal fun outline(pose: Pose, width: Int, height: Int, shape: BodyShape): Outline {
        val b = Body.of(pose, width, height, shape, true)!!
        val at = FloatArray(width * height)
        b.draw(at, width, height, 1f, 10f * b.tall, flat = true)
        return Outline(BooleanArray(at.size) { at[it] > 0f }, FloatArray(18) { b.joints!![it].x }, FloatArray(18) { b.joints!![it].y }, b.unscaled)
    }

    fun render(people: List<Pose>, width: Int, height: Int, shape: BodyShape? = null, front: Boolean = shape != null): android.graphics.Bitmap {
        val d = depth(people, width, height, shape, front)
        val px = IntArray(d.size) { i -> (d[i].toInt() and 0xFF).let { v -> (0xFF shl 24) or (v shl 16) or (v shl 8) or v } }
        return android.graphics.Bitmap.createBitmap(px, width, height, android.graphics.Bitmap.Config.ARGB_8888)
    }

    /** ⚠ Inverse depth on a floor is a straight line from the horizon down, so it needs one point: the feet, as near as their body. */
    private fun floor(at: FloatArray, w: Int, h: Int, b: Body) {
        val feet = b.soles ?: return
        val horizon = feet - min(HORIZON * b.tall, .8f * (feet - b.top)).coerceAtLeast(1f)
        for (y in max(0, horizon.toInt())..h - 1) {
            val v = (y - horizon) / (feet - horizon)
            if (v >= FLOOR_FROM) at.fill(v, y * w, (y + 1) * w)
        }
    }

    /** A point: x and y in the picture's pixels, z in pixels toward the viewer from the body's plane. */
    private class P(val x: Float, val y: Float, val z: Float = 0f) {
        fun toward(o: P, t: Float) = P(x + (o.x - x) * t, y + (o.y - y) * t, z + (o.z - z) * t)
        fun moved(dx: Float, dy: Float, dz: Float = 0f) = P(x + dx, y + dy, z + dz)
    }

    private class Limb(val a: P, val ra: Float, val b: P, val rb: Float, /** The face on it. */ val face: Face? = null)

    /** A face on the head's front: the head's middle, the way up, its width and height as factors, how far the nose went aside, how strong. */
    private class Face(val at: P, val ux: Float, val uy: Float, val wide: Float, val high: Float, val aside: Float, val gain: Float)

    /** Hills and hollows: across (on both sides), down from the head's middle, height, half width, half height, in shares of the person's height. */
    private val FACE = arrayOf(
        floatArrayOf(0f, -.016f, .004f, .034f, .007f), floatArrayOf(.021f, .002f, -.007f, .011f, .008f), floatArrayOf(0f, .012f, .008f, .006f, .016f),
        floatArrayOf(0f, .026f, .012f, .008f, .008f), floatArrayOf(.028f, .022f, .003f, .010f, .010f), floatArrayOf(0f, .047f, .005f, .013f, .005f),
        floatArrayOf(0f, .057f, -.004f, .012f, .004f), floatArrayOf(0f, .068f, .007f, .013f, .008f),
    )
    /** ⚠ Stronger than life: a real face is 2 to 4 grey steps deep. */
    private const val FACE_GAIN = 8f

    /** Long clothes over a knee bent more than this many degrees open: closed they would hide the pose. They end at [OPEN_TO] then (0 hip, 1 knee, 2 ankle). */
    private const val BENT = 35f
    private const val OPEN_TO = .42

    /** ⭐ Someone who looks at the viewer, straight or turned a little: the nose between the two ears, the right side left of the left one. By x alone. */
    internal fun looksAtViewer(x: (Int) -> Float): Boolean = x(2) < x(5) && x(16) < x(17) && ((x(0) - x(16)) / (x(17) - x(16))).let { it > .1f && it < .9f }

    private fun bend(l: Triple<P, P, P>): Float {
        val (h, k, a) = l
        val ux = k.x - h.x; val uy = k.y - h.y; val uz = k.z - h.z
        val vx = a.x - k.x; val vy = a.y - k.y; val vz = a.z - k.z
        val n = max(1e-3f, sqrt(ux * ux + uy * uy + uz * uz) * sqrt(vx * vx + vy * vy + vz * vz))
        return Math.toDegrees(kotlin.math.acos(((ux * vx + uy * vy + uz * vz) / n).coerceIn(-1f, 1f)).toDouble()).toFloat()
    }

    private fun relief(u: Float, v: Float): Float {
        fun g(c: Float, s: Float) = kotlin.math.exp(-.5f * (c / s) * (c / s))
        var sum = 0f
        for ((x, y, k, a, b) in FACE) sum += k * g(v - y, b) * if (x == 0f) g(u, a) else g(u - x, a) + g(u + x, a)
        return sum
    }

    /**
     * How far a body is turned: the sine, + to the viewer's right. ⚠ Both signs are asked, narrow shoulders and a nose beside the ears: narrow
     * people and turned heads are no turned bodies.
     */
    private fun turnOf(p: List<P>, tall: Float): Float {
        fun wide(a: Int, b: Int) = hypot(p[a].x - p[b].x, p[a].y - p[b].y)
        val c = wide(2, 5) / (.22f * tall)
        if (c > .9f) return 0f
        val off = (p[0].x - if (wide(16, 17) > .03f * tall) (p[16].x + p[17].x) / 2 else p[1].x) / (.04f * tall)
        return min(sqrt(max(0f, 1 - c * c)), abs(off)) * if (off < 0f) -1f else 1f
    }

    private class Body(
        val tall: Float, private val limbs: List<Limb>, val soles: Float?, val top: Float,
        /** With a [BodyShape]: where its joints came to lie, and the height before it was fitted into the picture. */
        val joints: List<P>? = null, val unscaled: Float = tall,
    ) {
        /** ⭐ This body on the floor of [plain], the figure in the same pose, and no larger than the picture. */
        fun placed(plain: Body, joints: List<P>, w: Int, h: Int): Body {
            val lo = limbs.minOf { min(it.a.x - it.ra, it.b.x - it.rb) }
            val hi = limbs.maxOf { max(it.a.x + it.ra, it.b.x + it.rb) }
            val floor = plain.soles ?: return this
            val own = soles ?: return this
            val k = minOf(1f, .96f * w / (hi - lo), (floor - .02f * h) / (own - top))
            val cx = (lo + hi) / 2
            val to = max(.02f * w + k * (cx - lo), min(cx, .98f * w - k * (hi - cx)))
            // ⚠ The face goes with the head. `figure.py` moves it by a floor row it has already overwritten, a few pixels too high: a slip, not ported.
            fun P.put() = P(to + (x - cx) * k, floor + (y - own) * k, z * k)
            return Body(tall * k, limbs.map { l -> Limb(l.a.put(), l.ra * k, l.b.put(), l.rb * k, l.face?.let { Face(it.at.put(), it.ux, it.uy, it.wide, it.high, it.aside, it.gain) }) }, floor, floor + (top - own) * k, joints.map { it.put() }, tall)
        }

        /** [at] holds inverse depth, 1 on the tallest person's plane; the nearest wins. [flat]: 1 wherever the body is, for its outline alone. */
        fun draw(at: FloatArray, w: Int, h: Int, plane: Float, camera: Float, flat: Boolean = false) {
            for (l in limbs) {
                val r = max(l.ra, l.rb)
                val dx = l.b.x - l.a.x
                val dy = l.b.y - l.a.y
                val len = dx * dx + dy * dy
                for (y in max(0, (min(l.a.y, l.b.y) - r).toInt())..min(h - 1, (max(l.a.y, l.b.y) + r).toInt() + 1)) {
                    for (x in max(0, (min(l.a.x, l.b.x) - r).toInt())..min(w - 1, (max(l.a.x, l.b.x) + r).toInt() + 1)) {
                        val t = if (len < 1e-3f) 0f else (((x - l.a.x) * dx + (y - l.a.y) * dy) / len).coerceIn(0f, 1f)
                        val ox = x - l.a.x - t * dx
                        val oy = y - l.a.y - t * dy
                        val rr = l.ra + (l.rb - l.ra) * t
                        val in2 = rr * rr - ox * ox - oy * oy
                        if (in2 < 0f) continue
                        if (flat) { at[y * w + x] = 1f; continue }
                        var z = l.a.z + (l.b.z - l.a.z) * t + sqrt(in2)
                        l.face?.let { f ->
                            val fx = (x - f.at.x) / tall; val fy = (y - f.at.y) / tall
                            // It fades out at the head's rim.
                            z += relief((-fx * f.uy + fy * f.ux) / f.wide - f.aside, -(fx * f.ux + fy * f.uy) / f.high) * f.gain * tall * min(1f, in2 / ((.35f * rr) * (.35f * rr)))
                        }
                        z = min(z, camera * .6f)
                        val v = plane * camera / (camera - z)
                        if (v > at[y * w + x]) at[y * w + x] = v
                    }
                }
            }
        }

        companion object {
            /** Null for someone with neither a trunk nor a limb to measure. ⚠ [shape] needs all 18 joints, which every ready pose has. */
            fun of(p: Pose, w: Int, h: Int, shape: BodyShape?, front: Boolean): Body? {
                val plain = of(null, null, null) { i -> if (p.present[i]) P(p.x[i] * w, p.y[i] * h) else null } ?: return null
                if (p.count < 18 || !front && shape == null) return plain
                val joints = List(18) { P(p.x[it] * w, p.y[it] * h) }
                // ⚠ Someone seen from the side keeps the figure without a front.
                val turn = if (front && looksAtViewer { joints[it].x }) turnOf(joints, plain.tall) else null
                if (shape == null) return of(null, null, turn) { joints[it] }
                val fit = refit(joints, plain.tall, shape)
                return of(shape, fit, turn) { fit.at[it] }?.placed(plain, fit.at, w, h)
            }

            /** [turned]: how far, of a figure that has a front ([turnOf]); null for one that has none. */
            private fun of(shape: BodyShape?, fit: Fit?, turned: Float?, at: (Int) -> P?): Body? {
                fun m(part: Part): Float = shape?.get(part)?.toFloat() ?: 1f
                fun mid(a: P?, b: P?): P? = if (a != null && b != null) a.toward(b, .5f) else a ?: b
                fun dist(a: P?, b: P?): Float = if (a == null || b == null) 0f else hypot(a.x - b.x, a.y - b.y)

                // ⭐ A ready pose has a front: the near shoulder and hip of a turned one lie nearer, it has a face, and its toes come at the viewer.
                val turn = turned ?: 0f
                var shR0 = at(2); var shL0 = at(5)
                val neck = at(1) ?: mid(shR0, shL0).takeIf { shR0 != null && shL0 != null }
                var hipR0 = at(8); var hipL0 = at(11)
                val hips0 = mid(hipR0, hipL0)

                // ⚠ A limb only ever looks shorter than it is, so the longest reading is the height; one wild joint is held to the rest.
                // ⚠ The trunk and the legs first: people's arms, and the arms people draw, differ most.
                val read = listOf(
                    dist(neck, hips0) / TORSO, dist(hipR0, at(9)) / THIGH, dist(hipL0, at(12)) / THIGH, dist(at(9), at(10)) / SHIN, dist(at(12), at(13)) / SHIN,
                ).filter { it > 0f }.ifEmpty {
                    listOf(
                        dist(shR0, shL0) / SHOULDERS, dist(shR0, at(3)) / UPPER_ARM, dist(shL0, at(6)) / UPPER_ARM,
                        dist(at(3), at(4)) / FOREARM, dist(at(6), at(7)) / FOREARM,
                    ).filter { it > 0f }
                }.sorted()
                if (read.isEmpty()) return null
                val tall = fit?.tall ?: min(read.last(), 1.35f * read[read.size / 2])
                if (tall < 12f) return null
                fun s(share: Float) = share * tall
                shR0 = shR0?.moved(0f, 0f, s(.11f * turn)); shL0 = shL0?.moved(0f, 0f, -s(.11f * turn))
                hipR0 = hipR0?.moved(0f, 0f, s(.07f * turn)); hipL0 = hipL0?.moved(0f, 0f, -s(.07f * turn))

                // 1 facing us, -1 seen from behind, near 0 from the side.
                val face = when {
                    shR0 != null && shL0 != null -> ((shL0.x - shR0.x) / s(.16f * m(Part.SHOULDERS))).coerceIn(-1f, 1f)
                    else -> if (at(0) != null) 1f else -1f
                }
                val sign = if (face < -.35f) -1f else 1f
                // ⚠ Of a refitted body the depths are the pose's own, reckoned before its lengths changed.
                fun out(joint: Int, a: P, b: P, length: Float): Float {
                    if (fit != null) return fit.out[joint]
                    val seen = hypot(a.x - b.x, a.y - b.y)
                    val whole = s(length)
                    return if (seen > .75f * whole) 0f else sqrt(whole * whole - seen * seen)
                }

                val limbs = ArrayList<Limb>()
                fun limb(a: P?, ra: Float, b: P?, rb: Float = ra) { if (a != null && b != null) limbs += Limb(a, s(ra), b, s(rb)) }
                /**
                 * ⭐ A limb with its muscle: thickest at [at] of its way, thinner at its end. ⚠ Not one that points at the viewer: seen from its end a thicker
                 * part looks like a ball. [root]: its start, held to the hips' width.
                 */
                fun bulge(a: P, ra: Float, b: P, rb: Float, width: Part, most: Part, end: Part, at: Float, toUs: Float, root: Float = ra * m(width)) {
                    val r = m(width); val thick = m(most); val low = m(end)
                    if (toUs > 0f || thick == 1f && low == 1f && root == ra * r) { limb(a, ra * r, b, rb * r); return }
                    val c = a.toward(b, at)
                    val middle = (ra + (rb - ra) * at) * r * thick
                    limb(a, root, c, middle)
                    limb(c, middle, b, rb * r * low)
                }

                // ---- the trunk. ⚠ A picture cut at the waist has no hips: the trunk goes on down, square to the shoulders.
                val chest = neck ?: mid(shR0, shL0)
                val shR = shR0 ?: if (chest != null && shL0 != null) P(2 * chest.x - shL0.x, 2 * chest.y - shL0.y) else null
                val shL = shL0 ?: if (chest != null && shR0 != null) P(2 * chest.x - shR0.x, 2 * chest.y - shR0.y) else null
                val hips = hips0 ?: chest?.let { c ->
                    val dx = if (shR != null && shL != null) shL.x - shR.x else 0f
                    val dy = if (shR != null && shL != null) shL.y - shR.y else 0f
                    val n = hypot(dx, dy)
                    if (n < s(.08f)) c.moved(0f, s(TORSO)) else (if (dx < 0) -1f else 1f).let { k -> c.moved(-k * dy / n * s(TORSO), k * dx / n * s(TORSO)) }
                }
                // ⭐ Ribs, waist and hips, each side of the middle line. ⚠ The outline is copied as it is: a trunk as wide at the waist as at the
                // chest gave people like boxes (2026-12-27). From the side the two sides fall together and the middle carries the width.
                if (chest != null && hips != null) {
                    val fc = m(Part.CHEST); val fw = m(Part.WAIST); val fh = m(Part.HIP_WIDTH)
                    val shW = fc / m(Part.SHOULDERS); val hipW = 1f / m(Part.HIPS)
                    val waist = chest.toward(hips, .62f)
                    limb(chest.toward(hips, .26f), .062f * fc, waist, .052f * fw)
                    limb(waist, .052f * fw, hips, .056f * fh)
                    for ((sh, hip0) in listOf(shR to hipR0, shL to hipL0)) {
                        val hip = hip0 ?: if (hips0 == null && sh != null) hips.moved((sh.x - chest.x) * .6f, (sh.y - chest.y) * .6f) else hips
                        val ribs = (if (sh != null) chest.toward(sh, .52f * shW) else chest).toward(hips, .17f)
                        val side = waist.moved((hip.x - hips.x) * .42f * (fw * hipW), (hip.y - hips.y) * .42f * (fw * hipW), (hip.z - hips.z) * .42f * (fw * hipW))
                        if (sh != null) limb(chest.toward(hips, .14f), .050f * fc, chest.toward(sh, .80f).toward(hips, .09f), .034f * m(Part.UPPER_ARM_R).coerceIn(1f, 1.5f))
                        limb(ribs, .049f * fc, side, .044f * fw)
                        limb(side, .044f * fw, hips.toward(hip, .76f * (fh * hipW)), .044f * fh)
                    }
                }

                // ---- the head, on its neck
                val nose = at(0)
                val eyes = mid(at(14), at(15)); val ears = mid(at(16), at(17))
                // ⚠ Two ears at one place are a head from the side, not its middle: the running figure's nose hung in the air before it.
                val both = at(16) != null && at(17) != null && dist(at(16), at(17)) > s(.03f)
                val head = when {
                    both -> ears
                    ears != null && (nose ?: eyes) != null -> ears.toward((nose ?: eyes)!!, .4f)
                    else -> ears ?: eyes ?: nose
                } ?: chest?.takeIf { face < 0 }?.moved(0f, -s(.11f))
                if (head != null) {
                    val ux = if (chest != null) head.x - chest.x else 0f
                    val uy = if (chest != null) head.y - chest.y else -1f
                    val n = hypot(ux, uy).coerceAtLeast(1e-3f)
                    val hw = m(Part.HEAD_WIDTH); val hh = m(Part.HEAD)
                    val seen = turned != null && face > 0f
                    // ⚠ Two balls: from the crown to the chin whatever the head's width.
                    val up = if (shape == null) .024f else HEAD_UP * hh - .057f * hw
                    val down = if (shape == null) .024f else (HEAD - HEAD_UP) * hh - .052f * hw
                    limbs += Limb(head.moved(ux / n * s(up), uy / n * s(up)), s(.057f * hw), head.moved(-(ux / n * s(down)), -(uy / n * s(down))), s(.052f * hw),
                        if (!seen || nose == null) null else Face(head, ux / n, uy / n, hw, hh, ((nose.x - head.x) / tall / hw).coerceIn(-.03f, .03f), FACE_GAIN * face))
                    // Under a chin the neck lies back.
                    val back = if (seen) s(-.022f) else 0f
                    if (chest != null) limb(chest.moved(0f, 0f, back), .034f * min(hw, 1.3f), head.moved(0f, 0f, back), .032f * min(hw, 1.3f))
                    if (nose != null && (!seen || abs(turn) > .5f)) limbs += Limb(nose.moved(0f, 0f, s(.05f * hw) * max(0f, face)), s(.012f), nose.moved(0f, -s(.02f), s(.045f * hw) * max(0f, face)), s(.010f))
                }

                // ---- the shoulders slope down from the neck; with no head to see, from the chest.
                val ra = m(Part.UPPER_ARM_R)
                if (chest != null) for (sh in listOf(shR, shL)) limb(if (head != null) chest.toward(head, .28f) else chest, .026f, sh, .028f * ra)

                // ---- the arms. ⚠ A hand over the trunk is before it when we see the front, behind it when we see the back. A hair under .10: the hands on
                // the hips lie at exactly .10, and rounding put one before the trunk and the other beside it.
                for ((sh, el0, wr0) in listOf(Triple(shR, at(3), at(4)), Triple(shL, at(6), at(7)))) {
                    if (sh == null || el0 == null) continue
                    val upper = out(if (sh === shR) 3 else 6, sh, el0, UPPER_ARM)
                    val el = el0.moved(0f, 0f, sh.z + sign * .5f * upper)
                    bulge(sh, .029f, el, .025f, Part.UPPER_ARM_R, Part.UPPER_ARM_MOST, Part.ELBOW, .3f, upper)
                    if (wr0 == null) continue
                    // ⭐ …and on a measured body, before the trunk only where it is so on the plain figure: the limit goes with the trunk's width at the hand's
                    // height. ⚠ It did not, and the hands of a narrow woman lay on her belly (2026-12-28). Someone sitting has them on the thighs.
                    val room = if (shape == null || chest == null || hips == null) 1f else if (fit!!.out[if (sh === shR) 9 else 12] > 0f) max(1f, m(Part.WAIST)) else {
                        val dx = hips.x - chest.x; val dy = hips.y - chest.y
                        val t = (((wr0.x - chest.x) * dx + (wr0.y - chest.y) * dy) / max(dx * dx + dy * dy, 1f)).coerceIn(.17f, 1f)
                        halfWidth(shape, t) / halfWidth(BodyShape.NEUTRAL, t)
                    }
                    val over = chest != null && hips != null && distanceTo(wr0, chest, hips) < s(.0999f * room) && wr0.y > chest.y - s(.02f)
                    val lower = out(if (sh === shR) 4 else 7, el0, wr0, FOREARM)
                    val reach = el.z + sign * lower
                    // ⚠ A hand on a thick waist lies before it, one at its side only as far as beside a plain one.
                    val front = if (shape == null || chest == null || hips == null) s(.085f) else {
                        val middle = chest.toward(hips, ((wr0.y - chest.y) / max(hips.y - chest.y, 1f)).coerceIn(0f, 1f))
                        if (abs(wr0.x - middle.x) > .75f * s(halfWidth(shape, .8f))) s(.085f) else s(.085f * max(1f, m(Part.WAIST)))
                    }
                    val wr = wr0.moved(0f, 0f, if (!over || abs(face) < .35f) reach else if (sign > 0) max(reach, front) else min(reach, -front))
                    bulge(el, .025f, wr, .019f, Part.FOREARM_R, Part.FOREARM_MOST, Part.WRIST, .3f, lower)
                    limbs += Limb(wr, s(.021f), (.38f / m(Part.FOREARM)).let { k -> wr.moved((wr0.x - el0.x) * k, (wr0.y - el0.y) * k, (wr.z - el.z) * k) }, s(.021f))
                }

                // ---- the legs: a short thigh comes at us (sitting), a short shin goes back (kneeling)
                val side = if (abs(face) >= .35f || nose == null) 0f else ((nose.x - (ears ?: chest ?: nose).x) / s(.05f)).coerceIn(-1f, 1f)
                val rt = m(Part.THIGH_R)
                val bones = ArrayList<Triple<P, P, P>>(2)
                var soles: Float? = null
                for ((hip, kn0, an0) in listOf(Triple(hipR0, at(9), at(10)), Triple(hipL0, at(12), at(13)))) {
                    if (hip == null || kn0 == null) continue
                    val thigh = out(if (hip === hipR0) 9 else 12, hip, kn0, THIGH)
                    val kn = kn0.moved(0f, 0f, hip.z + sign * thigh)
                    // ⚠ A thick thigh does not make the hips wide: a strong man's came out 11 % too wide.
                    val root = if (shape == null) .045f * rt else min(.045f * rt, max(.7f * .045f * rt, .125f * m(Part.HIP_WIDTH) - .056f * m(Part.HIPS)))
                    bulge(if (hips != null) hip.toward(hips, .2f) else hip, .045f, kn, .036f, Part.THIGH_R, Part.THIGH_MOST, Part.KNEE, .4f, thigh, root)
                    if (an0 == null) continue
                    val shin = out(if (hip === hipR0) 10 else 13, kn0, an0, SHIN)
                    val an = an0.moved(0f, 0f, kn.z - sign * shin)
                    bulge(kn, .034f, an, .025f, Part.SHIN_R, Part.SHIN_MOST, Part.ANKLE, .35f, shin)
                    bones += Triple(hip, kn, an)
                    if (turned != null && sign > 0) {
                        // ⭐ Toes that come at the viewer lie nearer and lower in the picture; a turned body shows its foot from the side.
                        val c = sqrt(1 - turn * turn)
                        limb(an, .025f, an.moved(s(turn * .085f + (if (hip === hipR0) -.012f else .012f) * c), s(.022f + .036f * c), s(.10f * c)), .021f + .004f * c)
                    } else limb(an, .025f, an.moved(side * s(.08f), s(.022f), sign * s(.06f) * (1f - abs(side))), .021f)
                    soles = maxOf(soles ?: 0f, an.y + s(.045f), kn.y + s(.036f))
                }
                // ⭐ A skirt or a closed coat hangs between the legs; legs further apart stretch it flat, they do not make it wider.
                if (shape != null && bones.size == 2 && shape.cloth.isNotEmpty()) {
                    fun leg(l: Triple<P, P, P>, v: Float) = if (v <= 1f) l.first.toward(l.second, v) else l.second.toward(l.third, v - 1f)
                    val r = .042f * max(1f, rt)
                    // ⚠ Seen from the side they are left out altogether.
                    val open = bones.maxOf(::bend) > BENT
                    val end = if (!open) Double.MAX_VALUE else if (looksAtViewer { at(it)?.x ?: 0f }) OPEN_TO else 0.0
                    var i = 0
                    while (.1 + i * .05 < min(end, shape.cloth.last().level + .01)) {
                        val v = .1 + i++ * .05
                        val a = leg(bones[0], v.toFloat()); val b = leg(bones[1], v.toFloat())
                        val half = between(v, shape.cloth.map { it.level }, shape.cloth.map { it.half }).toFloat()
                        // As wide as it was measured, wider only where the legs are; along the hips' line where the legs cross in a step.
                        val hr = bones[0].first; val hl = bones[1].first
                        val now = hypot(a.x - b.x, a.y - b.y) / 2 / tall
                        val apart = (a.x - b.x) * (hr.x - hl.x) + (a.y - b.y) * (hr.y - hl.y) + (a.z - b.z) * (hr.z - hl.z) > 0f
                        val (p, q) = if (now > .03f && apart) a to b else hr to hl
                        val k = tall * max(if (apart) now else 0f, half - r) / max(hypot(p.x - q.x, p.y - q.y), 1e-3f)
                        val mid = a.toward(b, .5f)
                        limb(mid.moved((p.x - q.x) * k, (p.y - q.y) * k, (p.z - q.z) * k), r, mid.moved((q.x - p.x) * k, (q.y - p.y) * k, (q.z - p.z) * k), r)
                    }
                }
                if (limbs.isEmpty()) return null
                return Body(tall, limbs, soles, limbs.minOf { min(it.a.y - it.ra, it.b.y - it.rb) })
            }

            private fun distanceTo(q: P, a: P, b: P): Float {
                val dx = b.x - a.x
                val dy = b.y - a.y
                val t = (((q.x - a.x) * dx + (q.y - a.y) * dy) / max(dx * dx + dy * dy, 1e-3f)).coerceIn(0f, 1f)
                return hypot(q.x - a.x - t * dx, q.y - a.y - t * dy)
            }
        }
    }

    // ---- a ready pose on a person's own body

    /** The pose's joints moved onto a [BodyShape], the depth each limb's end lies from its start ([out], by the end's joint), and the pose's height. */
    private class Fit(val at: List<P>, val out: FloatArray, val tall: Float)

    /** [v] at [x] on the line through ([xs], [ys]), held at its ends. */
    private fun between(x: Double, xs: List<Double>, ys: List<Double>): Double {
        if (x <= xs.first()) return ys.first()
        val i = xs.indexOfFirst { it >= x }
        if (i < 0) return ys.last()
        return ys[i - 1] + (ys[i] - ys[i - 1]) * (x - xs[i - 1]) / (xs[i] - xs[i - 1])
    }

    private val LEVELS = listOf(.17, .62, 1.0)

    /** Half the trunk's width at [t] of the way from the neck to the hips, in heights. */
    private fun halfWidth(m: BodyShape, t: Float): Float =
        between(t.toDouble(), LEVELS, listOf(.106 * m[Part.CHEST], .073 * m[Part.WAIST], .097 * m[Part.HIP_WIDTH])).toFloat()

    /** Two bones from [a] to [target], the elbow on the side where [elbow] is. Out of reach: stretched toward it. */
    private fun bent(a: P, target: P, l1: Float, l2: Float, elbow: P): Pair<P, P> {
        val far = hypot(target.x - a.x, target.y - a.y)
        val ux = (target.x - a.x) / max(far, 1e-6f); val uy = (target.y - a.y) / max(far, 1e-6f)
        val n = min(max(far, abs(l1 - l2) + 1f), (l1 + l2) * .998f)
        val x = (l1 * l1 - l2 * l2 + n * n) / (2 * n)
        val q = sqrt(max(l1 * l1 - x * x, 0f)) * if (-uy * (elbow.x - a.x) + ux * (elbow.y - a.y) >= 0f) 1f else -1f
        return a.moved(ux * x - uy * q, uy * x + ux * q) to a.moved(ux * n, uy * n)
    }

    /** ⭐⭐ [p]'s directions with [m]'s lengths. ⭐ A hand on the body stays on it, however wide that body is; a free arm keeps its room beside the trunk. */
    private fun refit(p: List<P>, tall: Float, m: BodyShape): Fit {
        fun m(part: Part) = m[part].toFloat()
        fun dist(a: P, b: P) = hypot(a.x - b.x, a.y - b.y)
        val out = FloatArray(18)
        for ((a, b, l) in listOf(Triple(2, 3, UPPER_ARM), Triple(5, 6, UPPER_ARM), Triple(3, 4, FOREARM), Triple(6, 7, FOREARM), Triple(8, 9, THIGH), Triple(11, 12, THIGH), Triple(9, 10, SHIN), Triple(12, 13, SHIN))) {
            val seen = dist(p[a], p[b]); val whole = l * tall
            val grown = if (b == 9 || b == 12) m(Part.THIGH) else if (b == 10 || b == 13) m(Part.SHIN) else 1f
            out[b] = if (seen > .75f * whole) 0f else sqrt(whole * whole - seen * seen) * grown
        }
        val q = p.toMutableList()
        /** [from] in the new body, plus the pose's own way from joint [a] to [b], [k] as long. */
        fun on(from: P, a: P, b: P, kx: Float, ky: Float = kx) = from.moved((b.x - a.x) * kx, (b.y - a.y) * ky)
        val hips = p[8].toward(p[11], .5f)
        val chest = on(hips, hips, p[1], m(Part.TRUNK))
        q[1] = chest
        for (i in listOf(2, 5)) q[i] = on(chest, p[1], p[i], m(Part.SHOULDERS), 1f)
        for (i in listOf(8, 11)) q[i] = on(hips, hips, p[i], m(Part.HIPS))
        val head = p[16].toward(p[17], .5f)
        val headAt = on(chest, p[1], head, (.18f * m(Part.HEAD_NECK) - HEAD_UP * m(Part.HEAD)) / (.18f - HEAD_UP))
        for (i in listOf(0, 14, 15, 16, 17)) q[i] = on(headAt, head, p[i], m(Part.HEAD_WIDTH), m(Part.HEAD))
        for ((a, b, c) in listOf(Triple(8, 9, 10), Triple(11, 12, 13))) {
            q[b] = on(q[a], p[a], p[b], m(Part.THIGH))
            q[c] = on(q[b], p[b], p[c], m(Part.SHIN))
        }

        /** Where a point lies on a trunk: the share of the way from the neck to the hips, and how far to the viewer's right. */
        class Trunk(val neck: P, hips: P) {
            val l = max(dist(neck, hips), 1e-3f)
            val ux = (hips.x - neck.x) / l
            val uy = (hips.y - neck.y) / l
            fun along(o: P) = ((o.x - neck.x) * ux + (o.y - neck.y) * uy) / l
            fun aside(o: P) = (o.x - neck.x) * uy - (o.y - neck.y) * ux
            fun point(t: Float, d: Float) = neck.moved(ux * t * l + uy * d, uy * t * l - ux * d)
        }
        val old = Trunk(p[1], hips)
        val new = Trunk(chest, hips)
        fun wide(of: BodyShape, t: Float) = halfWidth(of, t.coerceIn(.17f, 1f)) * tall
        for ((a, b, c) in listOf(Triple(2, 3, 4), Triple(5, 6, 7))) {
            val l1 = dist(p[a], p[b]) * m(Part.UPPER_ARM)
            val l2 = dist(p[b], p[c]) * m(Part.FOREARM)
            var el = on(q[a], p[a], p[b], m(Part.UPPER_ARM))
            var wr = on(el, p[b], p[c], m(Part.FOREARM))
            val t = old.along(p[c]); val d = old.aside(p[c])
            val (hip, knee) = if (a == 2) 8 to 9 else 11 to 12
            val vx = p[knee].x - p[hip].x; val vy = p[knee].y - p[hip].y
            val f = (((p[c].x - p[hip].x) * vx + (p[c].y - p[hip].y) * vy) / max(vx * vx + vy * vy, 1e-3f)).coerceIn(0f, 1f)
            val offX = p[c].x - p[hip].x - vx * f; val offY = p[c].y - p[hip].y - vy * f
            if (out[knee] > 0f && hypot(offX, offY) < .1f * tall) {
                // ⭐ A hand on the thigh of someone sitting stays on the thigh.
                val r = m(Part.THIGH_R)
                bent(q[a], q[hip].toward(q[knee], f).moved(offX * r, offY * r), l1, l2, el).let { el = it.first; wr = it.second }
            } else if (t > .3f && t < 1.2f && abs(d) < wide(BodyShape.NEUTRAL, t) + .05f * tall) {
                bent(q[a], new.point(t, d * wide(m, t) / wide(BodyShape.NEUTRAL, t)), l1, l2, el).let { el = it.first; wr = it.second }
            } else {
                /** [o], a joint [l] from [root], moved out until it has the room beside the trunk that [was] has in the pose. */
                fun roomy(o: P, root: P, l: Float, was: P): P {
                    val gap = abs(old.aside(was)) - wide(BodyShape.NEUTRAL, old.along(was))
                    val tn = new.along(o); val dn = new.aside(o)
                    val need = wide(m, tn) + gap
                    if (tn <= .1f || tn >= 1.3f || gap <= 0f || abs(dn) >= need) return o
                    val by = (need - abs(dn)) * if (old.aside(was) < 0f) -1f else 1f
                    val x = o.x + new.uy * by; val y = o.y - new.ux * by
                    val n = max(hypot(x - root.x, y - root.y), 1e-6f)
                    return root.moved((x - root.x) / n * l, (y - root.y) / n * l)
                }
                val e2 = roomy(el, q[a], l1, p[b])
                wr = roomy(wr.moved(e2.x - el.x, e2.y - el.y), e2, l2, p[c])
                el = e2
            }
            q[b] = el
            q[c] = wr
        }
        return Fit(q, out, tall)
    }
}
