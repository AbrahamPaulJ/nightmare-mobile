package com.abrah.nightmare.pose

import com.abrah.nightmare.PoseWords
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.math.abs

/** ⭐ [BodyMeasureTest] on real readings of drawn people, with the Python's own answers. ⚠ Only when `OWN_BODY_VECTORS` names their folder: 4 MB, not in the repo. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class BodyVectorsTest {
    private val dir = System.getenv("OWN_BODY_VECTORS")?.let(::File)
    private val poses = mapOf(
        "standing" to ReadyPose.STANDING, "hips" to ReadyPose.HANDS_ON_HIPS, "waving" to ReadyPose.WAVING, "arms_up" to ReadyPose.ARMS_UP,
        "walking" to ReadyPose.WALKING, "running" to ReadyPose.RUNNING, "sitting" to ReadyPose.SITTING, "kneeling" to ReadyPose.KNEELING,
    )
    private val names = mapOf(
        "headneck" to Part.HEAD_NECK, "hh" to Part.HEAD, "hw" to Part.HEAD_WIDTH, "trunk" to Part.TRUNK, "thigh" to Part.THIGH, "shin" to Part.SHIN, "ua" to Part.UPPER_ARM,
        "fa" to Part.FOREARM, "sh" to Part.SHOULDERS, "hip" to Part.HIPS, "w_chest" to Part.CHEST, "w_waist" to Part.WAIST, "w_hip" to Part.HIP_WIDTH, "r_ua" to Part.UPPER_ARM_R,
        "r_fa" to Part.FOREARM_R, "r_th" to Part.THIGH_R, "r_sn" to Part.SHIN_R,
        "b_ua" to Part.UPPER_ARM_MOST, "b_fa" to Part.FOREARM_MOST, "b_th" to Part.THIGH_MOST, "b_sn" to Part.SHIN_MOST, "e_ua" to Part.ELBOW, "e_fa" to Part.WRIST, "e_th" to Part.KNEE, "e_sn" to Part.ANKLE,
    )

    private fun grey(f: File): Triple<IntArray, Int, Int> {
        val b = android.graphics.BitmapFactory.decodeFile(f.path)
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return Triple(IntArray(px.size) { px[it] and 0xFF }, b.width, b.height)
    }

    private fun same(name: String, picture: File, got: ByteArray, faults: MutableList<String>) {
        val (want, _, _) = grey(picture)
        System.getenv("OWN_BODY_DUMP")?.let { File(it, "real_" + name.replace(' ', '_') + ".raw").writeBytes(got) }
        val d = want.indices.map { abs(want[it] - (got[it].toInt() and 0xFF)) }
        val mean = d.average(); val far = d.count { it > 25 } * 100.0 / d.size
        println("$name: mean %.3f, over 25: %.3f %%".format(mean, far))
        if (mean > .5 || far > 1) faults += "$name mean $mean, $far % over 25"
    }

    @Test
    fun `real readings give the Python's body and pictures`() {
        assumeTrue(dir != null)
        val faults = ArrayList<String>()
        for (f in dir!!.listFiles()!!.filter { it.name.endsWith(".points.json") }.sorted()) {
            val name = f.name.removeSuffix(".points.json")
            val want = JSONObject(File(dir, "$name.expected.json").readText())
            val (m, w, h) = grey(File(dir, "$name.mask.png"))
            val nums = Regex("-?\\d+(\\.\\d+)?([eE][-+]?\\d+)?").findAll(f.readText()).map { it.value.toFloat() }.toList()
            assertEquals(399, nums.size)
            val raw = java.util.zip.GZIPInputStream(File(dir, "$name.probs.gz").inputStream()).use { it.readBytes() }
            val probs = FloatArray(raw.size) { (raw[it].toInt() and 0xFF) / 255f }
            val r = BodyMeasure.read(nums.toFloatArray(), BooleanArray(m.size) { m[it] > 127 }, w, h, BodyMeasure.Labels(probs, w, h, w, h))
            println("$name: ${r.why}, asked ${want.getJSONArray("why")}")
            assertEquals("$name ${r.why}", want.getBoolean("ok"), r.ok)
            val share = want.optJSONObject("share") ?: continue
            if (!r.ok) continue
            for ((k, p) in names) {
                val got = r.share!![p.ordinal]
                if (share.isNull(k) || share.opt(k) == "NaN") { if (!got.isNaN()) faults += "$name $k is $got, not hidden" }
                else if (abs(share.getDouble(k) - got).let { it.isNaN() || it > .002 }) faults += "$name share $k ${share.getDouble(k)} is $got"
            }
            val body = BodyShape.of(r.share!!, r.cloth)
            val factors = want.getJSONObject("factors")
            println("$name factors " + names.map { (k, p) -> "$k ${factors.getDouble(k)} ${"%.6f".format(body[p])}" })
            println("$name cloth ${factors.getJSONArray("cloth")} | ${body.cloth.map { it.level to it.half }}")
            faults += wrongFactors(names, factors, body).map { "$name $it" }
            assertEquals("$name cloth", factors.getJSONArray("cloth").length(), body.cloth.size)
            // ⭐ Drawn with the Python's own body, so that the picture says something about the drawing alone.
            val given = BodyShape(DoubleArray(Part.entries.size).also { d -> for ((k, p) in names) d[p.ordinal] = factors.getDouble(k) },
                factors.getJSONArray("cloth").let { c -> (0 until c.length()).map { c.getJSONArray(it) }.map { Cloth(it.getDouble(0), it.getDouble(1)) } })
            for ((n, p) in poses) File(dir, "$name.$n.png").takeIf { it.exists() }?.let { same("$name $n", it, DepthFigure.depth(listOf(p.forDepth(w.toFloat() / h)), w, h, given), faults) }
        }
        val plain = JSONObject(File(dir, "plain.expected.json").readText())
        for ((n, p) in poses) {
            same("plain $n", File(dir, "plain.$n.png"), DepthFigure.depth(listOf(p.forDepth(.5f)), 512, 1024, front = true), faults)
            assertEquals(n, plain.getJSONObject(n).getBoolean("facing"), PoseWords.facing("a man in a park", p) != "a man in a park")
        }
        val words = plain.getJSONObject("words")
        for (t in words.keys()) assertEquals(t, words.getString(t) + t, PoseWords.facing(t, ReadyPose.STANDING))
        assertTrue(faults.joinToString("\n"), faults.isEmpty())
    }
}
