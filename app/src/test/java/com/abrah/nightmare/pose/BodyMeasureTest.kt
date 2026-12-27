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
import kotlin.math.abs

/**
 * How near a factor must be to the Python's. ⚠ An arm is so thin that one pixel of the figure's outline is .03 of its width, and the Python itself goes
 * from 1.777 to 1.807 for shares that differ by one in 10 000 (measured on the long coat). The shares have their own, narrow limit.
 */
internal fun factorLimit(p: Part) = if (p == Part.UPPER_ARM_R || p == Part.FOREARM_R) .035 else .02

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
                if (want.isNull(k)) { if (!got.isNaN()) faults += "person $i $k: $got" } else if (!(abs(want.getDouble(k) - got) <= 2e-4)) faults += "person $i $k ${want.getDouble(k)} is $got"
            }
            assertEquals("person $i hem", o.getDouble("hem"), r.hem, 1e-6)
            val c = o.getJSONArray("cloth")
            assertEquals("person $i cloth", c.length(), r.cloth.size)
            for ((j, q) in r.cloth.withIndex()) assertEquals("person $i cloth $j", c.getJSONArray(j).getDouble(1), q.half, 2e-4)
            val wf = o.getJSONObject("factors")
            for ((k, p) in names) if (abs(wf.getDouble(k) - f[p]) > factorLimit(p)) faults += "person $i factor $k ${wf.getDouble(k)} is ${f[p]}"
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
        for (o in v.getJSONArray("figures").objects()) {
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
    fun `nobody to measure says why`() {
        val none = BodyMeasure.read(FloatArray(399), BooleanArray(64 * 128), 64, 128, null)
        assertFalse(none.ok)
        assertNull(none.share)
        assertEquals(listOf(BodyMeasure.Why.SHOULDERS, BodyMeasure.Why.HIPS, BodyMeasure.Why.LEGS, BodyMeasure.Why.FACE, BodyMeasure.Why.OUTLINE), none.why)
    }
}
