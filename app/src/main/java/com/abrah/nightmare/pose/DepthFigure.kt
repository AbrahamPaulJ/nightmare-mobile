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

    /** ⚠ Pure: 0..255 a pixel, row-major. Joints normalised over the picture, as [Pose] holds them. */
    fun depth(people: List<Pose>, width: Int, height: Int): ByteArray {
        val bodies = people.mapNotNull { Body.of(it, width, height) }
        val at = FloatArray(width * height)
        val tallest = bodies.maxOfOrNull { it.tall }
        if (tallest != null) {
            floor(at, width, height, bodies.maxBy { it.tall })
            // ⚠ The camera's distance in heights, for a lens that sees about 40 degrees: closer for a close-up, never inside it.
            for (b in bodies) b.draw(at, width, height, plane = b.tall / tallest, camera = max(1.6f, 1.37f * height / b.tall) * b.tall)
        }
        return ByteArray(at.size) { i -> ((at[i] * PLANE).coerceIn(0f, 1f).pow(.9f) * 255f + .5f).toInt().toByte() }
    }

    fun render(people: List<Pose>, width: Int, height: Int): android.graphics.Bitmap {
        val d = depth(people, width, height)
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

    private class Limb(val a: P, val ra: Float, val b: P, val rb: Float)

    private class Body(val tall: Float, private val limbs: List<Limb>, val soles: Float?, val top: Float) {

        /** [at] holds inverse depth, 1 on the tallest person's plane; the nearest wins. */
        fun draw(at: FloatArray, w: Int, h: Int, plane: Float, camera: Float) {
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
                        val z = min(l.a.z + (l.b.z - l.a.z) * t + sqrt(in2), camera * .6f)
                        val v = plane * camera / (camera - z)
                        if (v > at[y * w + x]) at[y * w + x] = v
                    }
                }
            }
        }

        companion object {
            /** Null for someone with neither a trunk nor a limb to measure. */
            fun of(p: Pose, w: Int, h: Int): Body? {
                fun at(i: Int): P? = if (p.present[i]) P(p.x[i] * w, p.y[i] * h) else null
                fun mid(a: P?, b: P?): P? = if (a != null && b != null) a.toward(b, .5f) else a ?: b
                fun dist(a: P?, b: P?): Float = if (a == null || b == null) 0f else hypot(a.x - b.x, a.y - b.y)

                val shR0 = at(2); val shL0 = at(5)
                val neck = at(1) ?: mid(shR0, shL0).takeIf { shR0 != null && shL0 != null }
                val hipR0 = at(8); val hipL0 = at(11)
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
                val tall = min(read.last(), 1.35f * read[read.size / 2])
                if (tall < 12f) return null
                fun s(share: Float) = share * tall

                // 1 facing us, -1 seen from behind, near 0 from the side.
                val face = when {
                    shR0 != null && shL0 != null -> ((shL0.x - shR0.x) / s(.16f)).coerceIn(-1f, 1f)
                    else -> if (at(0) != null) 1f else -1f
                }
                val sign = if (face < -.35f) -1f else 1f
                fun out(a: P, b: P, length: Float): Float {
                    val seen = hypot(a.x - b.x, a.y - b.y)
                    val whole = s(length)
                    return if (seen > .75f * whole) 0f else sqrt(whole * whole - seen * seen)
                }

                val limbs = ArrayList<Limb>()
                fun limb(a: P?, ra: Float, b: P?, rb: Float = ra) { if (a != null && b != null) limbs += Limb(a, s(ra), b, s(rb)) }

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
                    val waist = chest.toward(hips, .62f)
                    limb(chest.toward(hips, .26f), .062f, waist, .052f)
                    limb(waist, .052f, hips, .056f)
                    for ((sh, hip0) in listOf(shR to hipR0, shL to hipL0)) {
                        val hip = hip0 ?: if (hips0 == null && sh != null) hips.moved((sh.x - chest.x) * .6f, (sh.y - chest.y) * .6f) else hips
                        val ribs = (if (sh != null) chest.toward(sh, .52f) else chest).toward(hips, .17f)
                        val side = waist.moved((hip.x - hips.x) * .42f, (hip.y - hips.y) * .42f)
                        if (sh != null) limb(chest.toward(hips, .14f), .050f, chest.toward(sh, .80f).toward(hips, .09f), .034f)
                        limb(ribs, .049f, side, .044f)
                        limb(side, .044f, hips.toward(hip, .76f), .044f)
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
                    val dx = ux / n * s(.024f); val dy = uy / n * s(.024f)
                    limbs += Limb(head.moved(dx, dy), s(.057f), head.moved(-dx, -dy), s(.052f))
                    if (chest != null) limb(chest, .034f, head, .032f)
                    if (nose != null) limbs += Limb(nose.moved(0f, 0f, s(.05f) * max(0f, face)), s(.012f), nose.moved(0f, -s(.02f), s(.045f) * max(0f, face)), s(.010f))
                }

                // ---- the shoulders slope down from the neck; with no head to see, from the chest.
                if (chest != null) for (sh in listOf(shR, shL)) limb(if (head != null) chest.toward(head, .28f) else chest, .026f, sh, .028f)

                // ---- the arms. ⚠ A hand over the trunk is before it when we see the front, behind it when we see the back.
                for ((sh, el0, wr0) in listOf(Triple(shR, at(3), at(4)), Triple(shL, at(6), at(7)))) {
                    if (sh == null || el0 == null) continue
                    val el = el0.moved(0f, 0f, sign * .5f * out(sh, el0, UPPER_ARM))
                    limb(sh, .029f, el, .025f)
                    if (wr0 == null) continue
                    val over = chest != null && hips != null && distanceTo(wr0, chest, hips) < s(.10f) && wr0.y > chest.y - s(.02f)
                    val reach = el.z + sign * out(el0, wr0, FOREARM)
                    val wr = wr0.moved(0f, 0f, if (!over || abs(face) < .35f) reach else if (sign > 0) max(reach, s(.085f)) else min(reach, -s(.085f)))
                    limb(el, .025f, wr, .019f)
                    limbs += Limb(wr, s(.021f), wr.moved((wr0.x - el0.x) * .38f, (wr0.y - el0.y) * .38f, (wr.z - el.z) * .38f), s(.021f))
                }

                // ---- the legs: a short thigh comes at us (sitting), a short shin goes back (kneeling)
                val side = if (abs(face) >= .35f || nose == null) 0f else ((nose.x - (ears ?: chest ?: nose).x) / s(.05f)).coerceIn(-1f, 1f)
                var soles: Float? = null
                for ((hip, kn0, an0) in listOf(Triple(hipR0, at(9), at(10)), Triple(hipL0, at(12), at(13)))) {
                    if (hip == null || kn0 == null) continue
                    val kn = kn0.moved(0f, 0f, sign * out(hip, kn0, THIGH))
                    limb(if (hips != null) hip.toward(hips, .2f) else hip, .045f, kn, .036f)
                    if (an0 == null) continue
                    val an = an0.moved(0f, 0f, kn.z - sign * out(kn0, an0, SHIN))
                    limb(kn, .034f, an, .025f)
                    val foot = an.moved(side * s(.08f), s(.022f), sign * s(.06f) * (1f - abs(side)))
                    limb(an, .025f, foot, .021f)
                    soles = maxOf(soles ?: 0f, an.y + s(.045f), kn.y + s(.036f))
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
}
