package com.abrah.nightmare.pose

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * How near a factor must be to the Python's. ⚠ An arm is so thin that one pixel of the figure's outline is .03 of its width, and the Python itself goes
 * from 1.777 to 1.807 for shares that differ by one in 10 000 (measured on the long coat), and on a broad person's forearm from 1.946 to 1.992. The shares
 * have their own, narrow limit.
 */
internal fun factorLimit(p: Part) = if (p == Part.UPPER_ARM_R || p == Part.FOREARM_R) .05 else if (p.muscle) .035 else .02

/**
 * ⚠ A limb has a muscle from 1.1 times its width on, and an arm's width moves by [factorLimit]: at that edge one side has the muscle and the other a straight
 * limb. The Python's [want] and the app's [got] of the thickest part, one of them 1.
 */
internal fun atTheEdge(want: Double, got: Double) = minOf(want, got) == 1.0 && maxOf(want, got) < 1.1 + .035
internal val MOST_OF = mapOf(Part.ELBOW to Part.UPPER_ARM_MOST, Part.WRIST to Part.FOREARM_MOST, Part.KNEE to Part.THIGH_MOST, Part.ANKLE to Part.SHIN_MOST)

/** The factors of [got] that are not the Python's, by the Python's names. */
internal fun wrongFactors(names: Map<String, Part>, want: JSONObject, got: BodyShape): List<String> {
    val by = names.entries.associate { (k, p) -> p to want.getDouble(k) }
    return names.filter { (k, p) ->
        val most = MOST_OF[p] ?: p
        abs(want.getDouble(k) - got[p]) > factorLimit(p) && !(p.muscle && atTheEdge(by.getValue(most), got[most]))
    }.map { (k, p) -> "factor $k ${want.getDouble(k)} is ${got[p]}" }
}

/** ⭐ [BodyMeasure], [BodyShape] and the refitted [DepthFigure] against the Python they come from (`tools/pose-body/vectors.py`). */
@RunWith(RobolectricTestRunner::class)
class BodyMeasureTest {
    private val v by lazy {
        java.util.zip.GZIPInputStream(javaClass.getResourceAsStream("/pose-body/vectors.json.gz")!!).use { JSONObject(it.readBytes().decodeToString()) }
    }
    private val names = mapOf(
        "headneck" to Part.HEAD_NECK, "hh" to Part.HEAD, "hw" to Part.HEAD_WIDTH, "trunk" to Part.TRUNK, "thigh" to Part.THIGH, "shin" to Part.SHIN, "ua" to Part.UPPER_ARM,
        "fa" to Part.FOREARM, "sh" to Part.SHOULDERS, "hip" to Part.HIPS, "w_chest" to Part.CHEST, "w_waist" to Part.WAIST, "w_hip" to Part.HIP_WIDTH, "r_ua" to Part.UPPER_ARM_R,
        "r_fa" to Part.FOREARM_R, "r_th" to Part.THIGH_R, "r_sn" to Part.SHIN_R,
        "b_ua" to Part.UPPER_ARM_MOST, "b_fa" to Part.FOREARM_MOST, "b_th" to Part.THIGH_MOST, "b_sn" to Part.SHIN_MOST, "e_ua" to Part.ELBOW, "e_fa" to Part.WRIST, "e_th" to Part.KNEE, "e_sn" to Part.ANKLE,
    )
    private val reasons = mapOf("feet cut off" to BodyMeasure.Why.FEET_CUT, "head cut off" to BodyMeasure.Why.HEAD_CUT, "legs bent" to BodyMeasure.Why.LEGS_BENT, "the outline leaks" to BodyMeasure.Why.LEAK)

    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
    private fun mask(runs: JSONArray, size: Int) = BooleanArray(size).also { m -> for (i in 0 until runs.length() step 2) m.fill(true, runs.getInt(i), runs.getInt(i + 1)) }
    private fun cloth(a: JSONArray) = (0 until a.length()).map { a.getJSONArray(it) }.map { Cloth(it.getDouble(0), it.getDouble(1)) }
    private fun shape(o: JSONObject) = BodyShape(DoubleArray(Part.entries.size).also { d -> for ((k, p) in names) d[p.ordinal] = o.getDouble(k) }, cloth(o.getJSONArray("cloth")))

    private fun read(o: JSONObject): BodyMeasure.Reading {
        val w = o.getInt("w"); val h = o.getInt("h")
        val p = o.getJSONArray("points").let { a -> FloatArray(a.length()) { a.getDouble(it).toFloat() } }
        val g = o.getInt("grid")
        val labels = if (o.isNull("labels")) null else o.getString("labels").let { s ->
            val probs = FloatArray(18 * g * g) { .1f / 17 }
            for (i in s.indices) probs[(s[i] - 'A') * g * g + i] = .9f
            BodyMeasure.Labels(probs, g, g, w, h)
        }
        return BodyMeasure.read(p, mask(o.getJSONArray("mask"), w * h), w, h, labels)
    }

    @Test
    fun `a body is measured as the Python measures it`() {
        val faults = ArrayList<String>()
        val people = v.getJSONArray("people").objects()
        // Side by side: each makes its body with five drawn figures.
        val made = people.indices.toList().parallelStream().map { i -> read(people[i]).let { it to BodyShape.of(it.share!!, it.cloth) } }.toList()
        for ((i, o) in people.withIndex()) {
            val (r, f) = made[i]
            assertEquals("person $i", o.getJSONArray("why").let { a -> (0 until a.length()).map { reasons[a.getString(it)] } }, r.why)
            assertEquals("person $i height", o.getDouble("height"), r.height, .01)
            val want = o.getJSONObject("share")
            for ((k, p) in names) {
                val got = r.share!![p.ordinal]
                if (want.isNull(k)) { if (!got.isNaN()) faults += "person $i $k: $got" } else if (!(abs(want.getDouble(k) - got) <= if (p.muscle) 4e-4 else 2e-4)) faults += "person $i $k ${want.getDouble(k)} is $got"
            }
            assertEquals("person $i hem", o.getDouble("hem"), r.hem, 1e-6)
            val c = o.getJSONArray("cloth")
            assertEquals("person $i cloth", c.length(), r.cloth.size)
            for ((j, q) in r.cloth.withIndex()) assertEquals("person $i cloth $j", c.getJSONArray(j).getDouble(1), q.half, 2e-4)
            faults += wrongFactors(names, o.getJSONObject("factors"), f).map { "person $i $it" }
        }
        assertTrue(faults.joinToString("\n"), faults.isEmpty())
    }

    @Test
    fun `a pose on a measured body is drawn as the Python draws it`() {
        val faults = ArrayList<String>()
        val shapes = v.getJSONObject("shapes")
        val poses = mapOf(
            "standing" to ReadyPose.STANDING, "hips" to ReadyPose.HANDS_ON_HIPS, "waving" to ReadyPose.WAVING, "arms_up" to ReadyPose.ARMS_UP,
            "walking" to ReadyPose.WALKING, "running" to ReadyPose.RUNNING, "sitting" to ReadyPose.SITTING, "kneeling" to ReadyPose.KNEELING, "walking_old" to ReadyPose.WALKING,
        )
        // Of the 64 the first one of every pose, of every body and of every size and side: no two of them say the same.
        val seen = HashSet<String>()
        val figures = v.getJSONArray("figures").objects().filter { o ->
            listOf(o.getString("pose"), "body ${o.opt("shape")}", "${o.getInt("w")}x${o.getInt("h")} ${o.getBoolean("front")}").count { seen.add(it) } > 0
        }
        assertEquals(16, figures.size)
        for (o in figures) {
            val name = "${o.getString("pose")} ${o.opt("shape")} ${o.getInt("w")} front ${o.getBoolean("front")}"
            val w = o.getInt("w"); val h = o.getInt("h")
            val ready = poses.getValue(o.getString("pose"))
            val pose = if (o.getString("pose") == "walking_old") ready.pose(w.toFloat() / h) else ready.forDepth(w.toFloat() / h)
            // ⭐ No shape: the plain figure, with a front (a ready pose) and without (a pose from a photo, and what every pose was before).
            val m = if (o.isNull("shape")) null else shape(shapes.getJSONObject(o.getString("shape")))
            if (m != null) {
            val f = DepthFigure.outline(pose, w, h, m)
            val q = o.getJSONArray("joints")
            for (i in 0 until 18) {
                assertEquals("$name joint $i x", q.getJSONArray(i).getDouble(0), f.x[i].toDouble(), .1)
                assertEquals("$name joint $i y", q.getJSONArray(i).getDouble(1), f.y[i].toDouble(), .1)
            }
            val want = mask(o.getJSONArray("mask"), w * h)
            val off = want.indices.count { want[it] != f.mask[it] }
            if (off >= .003 * want.count { it }) faults += "$name: $off pixels differ of ${want.count { it }}"
            }
            val d = DepthFigure.depth(listOf(pose), w, h, m, o.getBoolean("front"))
            System.getenv("OWN_BODY_DUMP")?.let { java.io.File(it, name.replace(' ', '_') + ".raw").writeBytes(d) }
            val depth = o.getJSONArray("depth")
            var k = 0; var bad = 0
            for (y in 8 until h step 16) for (x in 8 until w step 16) if (abs(depth.getInt(k++) - (d[y * w + x].toInt() and 0xFF)) > 2) bad++
            if (bad > k / 300) faults += "$name: $bad of $k depths differ"
        }
        assertTrue(faults.joinToString("\n"), faults.isEmpty())
    }

    @Test
    fun `hair that stands up is no head, and only a muscular limb is thicker in the middle`() {
        val people = v.getJSONArray("people").objects()
        val strong = people.filter { o -> o.getJSONObject("factors").getDouble("b_ua") > 1.1 }
        assertEquals(3, strong.size)
        val (plain, tall) = strong.take(2).map { read(it) }
        val rows = strong.take(2).map { it.getJSONArray("mask").getInt(0) / it.getInt("w") }
        assertTrue("the hair stands ${rows[0] - rows[1]} px over the head", rows[0] - rows[1] > 40)
        assertEquals(plain.height, tall.height, .02 * plain.height)
        val round = BodyShape.of(read(people[1]).let { it.share!! }, emptyList())
        for (p in Part.entries) if (p.muscle) assertEquals("$p", 1.0, round[p], 0.0)
    }

    @Test
    fun `a costume the clothes reader does not know keeps its arms`() {
        val o = v.getJSONArray("people").objects().first { it.getJSONObject("factors").getDouble("b_ua") > 1.1 }
        val w = o.getInt("w"); val h = o.getInt("h"); val g = o.getInt("grid")
        val p = o.getJSONArray("points").let { a -> FloatArray(a.length()) { a.getDouble(it).toFloat() } }
        val person = mask(o.getJSONArray("mask"), w * h)
        // Everything left and right of the trunk, from the shoulders to the knees, is "background" to the clothes reader.
        val neck = (p[5 * 3] + p[6 * 3]) / 2; val reach = .5f * (p[5 * 3] - p[6 * 3])
        fun known(x: Int, y: Int) = kotlin.math.abs(x - neck) < reach || y < p[5 * 3 + 1] || y > p[13 * 3 + 1]
        fun labels(all: Boolean) = BodyMeasure.Labels(FloatArray(18 * g * g).also { a ->
            for (i in 0 until g * g) { val x = (i % g * 2 + 1) * w / (2 * g); val y = (i / g * 2 + 1) * h / (2 * g); a[(if (person[y * w + x] && (all || known(x, y))) 4 else 0) * g * g + i] = 1f }
        }, g, g, w, h)
        val want = BodyMeasure.read(p, person, w, h, labels(true)); val got = BodyMeasure.read(p, person, w, h, labels(false))
        assertTrue("${got.why}", got.ok)
        for (part in listOf(Part.UPPER_ARM_R, Part.FOREARM_R, Part.UPPER_ARM_MOST, Part.HIP_WIDTH, Part.WAIST)) assertEquals("$part", want.share!![part.ordinal], got.share!![part.ordinal], .04 * want.share!![part.ordinal])

        // The same for SAM's masks: the whole person is kept, the whole picture is not, whether the clothes are known or not.
        val d = 256
        fun logits(m: (Int) -> Boolean) = com.abrah.nightmare.segment.SegmentModel.Logits(
            listOf(FloatArray(d * d) { i -> val x = (i % d * 2 + 1) * h / (2 * d); val y = (i / d * 2 + 1) * h / (2 * d); if (x < w && y < h && m(y * w + x)) 5f else -5f }), d, w.toFloat() / h, 1f)
        val tap = neck to (p[5 * 3 + 1] + p[11 * 3 + 1]) / 2
        for (all in listOf(true, false)) {
            val some = BooleanArray(w * h) { i -> person[i] && (all || known(i % w, i / w)) }
            val c = BodyOutline.Collector(some, w, h, p)
            c.add(tap, logits { true }); assertEquals("the whole picture", 0, c.kept)
            c.add(tap, logits { person[it] }); assertEquals("the person, clothes known: $all", 1, c.kept)
        }
    }

    /**
     * ⚠ One glove under a cape the clothes reader misses loosened the outline round every limb: slim people got thighs of 2.2 to 2.5 (2026-12-28).
     * One glove changes nothing now, and two of them do not let a wide cape through as thick arms.
     */
    @Test
    fun `a glove does not let a cape in`() {
        val tried = AtomicInteger(); val compared = AtomicInteger()
        // Side by side, as above: each person is read a dozen times.
        v.getJSONArray("people").objects().filter { it.getJSONObject("factors").getDouble("b_ua") <= 1.1 }.parallelStream().forEach { o ->
            val w = o.getInt("w"); val h = o.getInt("h"); val g = o.getInt("grid")
            val p = o.getJSONArray("points").let { a -> FloatArray(a.length()) { a.getDouble(it).toFloat() } }
            val person = mask(o.getJSONArray("mask"), w * h)
            fun x(i: Int) = p[i * 3]
            fun y(i: Int) = p[i * 3 + 1]
            val tall = ((y(11) + y(12)) / 2 - (y(5) + y(6)) / 2) / .32f
            /** From .6 of the forearm to past the hand, within .05 of the height. */
            fun glove(e: Int, k: Int, px: Int, py: Int): Boolean {
                val dx = x(k) - x(e); val dy = y(k) - y(e)
                val t = (((px - x(e)) * dx + (py - y(e)) * dy) / (dx * dx + dy * dy)).coerceIn(.6f, 1.4f)
                return Math.hypot((px - x(e) - dx * t).toDouble(), (py - y(e) - dy * t).toDouble()) < .05 * tall
            }
            /** On a limb, within .06 of the height. */
            fun limb(px: Int, py: Int) = listOf(5 to 7, 7 to 9, 6 to 8, 8 to 10, 11 to 13, 13 to 15, 12 to 14, 14 to 16).any { (a, b) ->
                val dx = x(b) - x(a); val dy = y(b) - y(a)
                val t = (((px - x(a)) * dx + (py - y(a)) * dy) / (dx * dx + dy * dy)).coerceIn(0f, 1.2f)
                Math.hypot((px - x(a) - dx * t).toDouble(), (py - y(a) - dy * t).toDouble()) < .06 * tall
            }
            fun read(gloves: List<Pair<Int, Int>>, wide: Float?, costume: Boolean = false): BodyMeasure.Reading {
                val left = minOf(x(5), x(6)); val right = maxOf(x(5), x(6))
                val cape = BooleanArray(w * h) { i -> wide != null && i / w > y(5) && i / w < (y(13) + y(14)) / 2 && i % w > left - wide * tall && i % w < right + wide * tall }
                val a = FloatArray(18 * g * g)
                for (i in 0 until g * g) {
                    val px = (i % g * 2 + 1) * w / (2 * g); val py = (i / g * 2 + 1) * h / (2 * g)
                    a[(if (person[py * w + px] && gloves.none { (e, k) -> glove(e, k, px, py) } && !(costume && limb(px, py))) 4 else 0) * g * g + i] = 1f
                }
                return BodyMeasure.read(p, BooleanArray(w * h) { person[it] || cape[it] }, w, h, BodyMeasure.Labels(a, g, g, w, h))
            }
            val one = listOf(7 to 9); val both = listOf(7 to 9, 8 to 10)
            if (!read(emptyList(), null).ok) return@forEach
            tried.incrementAndGet()
            for (wide in listOf(null, .02f, .05f, .12f)) {
                val plain = read(emptyList(), wide); val gloved = read(one, wide)
                if (wide == null) assertTrue("one glove: ${gloved.why}", gloved.ok)
                assertTrue("one glove lets a cape of $wide in", plain.ok || !gloved.ok)
                if (gloved.ok) for (part in listOf(Part.UPPER_ARM_R, Part.FOREARM_R, Part.THIGH_R, Part.SHIN_R)) {
                    if (wide != null) compared.incrementAndGet()
                    assertFalse("$part, cape $wide: ${plain.share!![part.ordinal]} ${gloved.share!![part.ordinal]}", gloved.share!![part.ordinal] > 1.05 * plain.share!![part.ordinal])
                }
            }
            // Two gloves: the forearms may be read past the clothes reader's edge, up to 1.5 times the other limbs, each against the plain figure's; else no further than .045 of the height from the bone, as with known clothes.
            val b = read(both, .12f)
            if (b.ok) {
                val others = listOf(Part.UPPER_ARM_R to .0273, Part.THIGH_R to .0351, Part.SHIN_R to .0310).map { (k, plain) -> b.share!![k.ordinal] / plain }.filter { !it.isNaN() }.sorted()
                val arm = b.share!![Part.FOREARM_R.ordinal]
                assertTrue("two gloves: $arm, others $others", arm <= maxOf(1.51 * .0225 * others[others.size / 2], .0465))
            }
            // No limb known at all: the trunk is the measure.
            for (wide in listOf(.05f, .12f)) {
                val c = read(emptyList(), wide, costume = true)
                if (!c.ok) continue
                val trunk = listOf(Part.CHEST to .0967, Part.WAIST to .0804, Part.HIP_WIDTH to .1053).map { (k, plain) -> c.share!![k.ordinal] / plain }.filter { !it.isNaN() }.sorted()
                val thigh = c.share!![Part.THIGH_R.ordinal]
                assertFalse("a whole costume, cape $wide: $thigh, trunk $trunk", thigh > maxOf(1.51 * .0351 * trunk[trunk.size / 2], .0465))
            }
        }
        assertTrue("capes compared: $compared", compared.get() > 0)
        assertTrue("people tried: $tried", tried.get() > 0)
    }

    /** ⚠ A bag before both thighs of a broad person was read as their thighs, 2.6 where 1.7 was right; and one narrower than the legs hides nothing (2026-12-29). */
    @Test
    fun `a bag before both thighs is no thigh`() {
        var wide = 0; var narrow = 0; var control = 0
        for (o in v.getJSONArray("people").objects()) {
            val w = o.getInt("w"); val h = o.getInt("h"); val g = o.getInt("grid")
            val p = o.getJSONArray("points").let { a -> FloatArray(a.length()) { a.getDouble(it).toFloat() } }
            val person = mask(o.getJSONArray("mask"), w * h)
            fun x(i: Int) = p[i * 3]
            fun y(i: Int) = p[i * 3 + 1]
            val tall = ((y(11) + y(12)) / 2 - (y(5) + y(6)) / 2) / .32f
            val xs = listOf(x(11), x(12), x(13), x(14)); val top = (y(11) + y(12)) / 2; val knee = (y(13) + y(14)) / 2
            /** Trousers all over; a bag this much [past] the bones, called [what] by the clothes reader. */
            fun thigh(past: Float?, what: Int = 16): Double? {
                fun bag(px: Int, py: Int) = past != null && px > xs.min() - past * tall && px < xs.max() + past * tall && py > top + .1f * (knee - top) && py < top + .95f * (knee - top)
                val a = FloatArray(18 * g * g)
                for (i in 0 until g * g) {
                    val px = (i % g * 2 + 1) * w / (2 * g); val py = (i / g * 2 + 1) * h / (2 * g)
                    a[(if (bag(px, py)) what else if (person[py * w + px]) 6 else 0) * g * g + i] = 1f
                }
                return BodyMeasure.read(p, BooleanArray(w * h) { person[it] || bag(it % w, it / w) }, w, h, BodyMeasure.Labels(a, g, g, w, h)).takeIf { it.ok }?.share?.get(Part.THIGH_R.ordinal)
            }
            val plain = thigh(null)?.takeIf { !it.isNaN() } ?: continue
            val past = (plain + .035).toFloat()
            thigh(past)?.let { wide++; assertTrue("${o.optString("name")}: $it behind a wide bag, $plain without", it.isNaN() || it < 1.05 * plain) }
            if (plain > .05) thigh(.01f)?.let { narrow++; assertEquals("${o.optString("name")}: a narrow bag", plain, it, .04 * plain) }
            thigh(past, what = 0)?.let { if (it > 1.1 * plain) control++ }
        }
        assertTrue("wide bags $wide, narrow $narrow, too thick when it is not known as a bag: $control", wide > 0 && narrow > 0 && control > 0)
    }

    /** ⚠ His arms gave his hidden hips their width (1.8), and the figure shrank until it fitted the picture. */
    @Test
    fun `hidden hips go by the trunk, not by thick arms`() {
        val o = v.getJSONArray("people").objects().first { it.getJSONObject("factors").getDouble("b_ua") > 1.1 }
        val share = read(o).share!!.copyOf()
        val chest = BodyShape.of(share, emptyList()).let { minOf(it[Part.CHEST], it[Part.WAIST]) }
        share[Part.HIP_WIDTH.ordinal] = Double.NaN
        val b = BodyShape.of(share, emptyList())
        assertTrue("hips ${b[Part.HIP_WIDTH]}, arms ${b[Part.UPPER_ARM_R]}", b[Part.HIP_WIDTH] < chest * 1.1 && b[Part.HIP_WIDTH] < b[Part.UPPER_ARM_R] - .2)
    }

    @Test
    fun `nobody to measure says why`() {
        val none = BodyMeasure.read(FloatArray(399), BooleanArray(64 * 128), 64, 128, null)
        assertFalse(none.ok)
        assertNull(none.share)
        assertEquals(listOf(BodyMeasure.Why.SHOULDERS, BodyMeasure.Why.HIPS, BodyMeasure.Why.LEGS, BodyMeasure.Why.FACE, BodyMeasure.Why.OUTLINE), none.why)
    }
}
