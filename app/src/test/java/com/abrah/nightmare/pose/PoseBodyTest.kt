package com.abrah.nightmare.pose

import android.graphics.BitmapFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ⭐ [PoseBody] against the pictures the study counted on (`anima-swap-1229`, `<scene>-mesh.png`). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PoseBodyTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val body by lazy { PoseBody.Body(app.assets.open("pose_body.dat").use { it.readBytes() }) }

    private fun bytes(name: String) = javaClass.getResourceAsStream("/anima-pose/$name")!!.readBytes()
    private fun points(scene: String) = ByteBuffer.wrap(bytes("$scene-133.dat")).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also(b::get) }

    private class Pic(val px: IntArray, val w: Int, val h: Int)
    private fun pic(b: ByteArray): Pic = BitmapFactory.decodeByteArray(b, 0, b.size).let { Pic(IntArray(it.width * it.height).also { p -> it.getPixels(p, 0, it.width, 0, 0, it.width, it.height) }, it.width, it.height) }

    /** How the two differ: the farthest a drawn pixel of one lies from the other's (2: more than 1 px), the share of the body's shade more than 3 off. */
    private fun differ(a: Pic, b: IntArray): Pair<Int, Double> {
        val w = a.w; val h = a.h
        fun drawn(p: IntArray) = BooleanArray(p.size) { p[it] and 0xFFFFFF != 0 }
        val x = drawn(a.px); val y = drawn(b)
        val far = if (x.contentEquals(y)) 0 else {
            val fx = Masks.grown(x, w, h, 1); val fy = Masks.grown(y, w, h, 1)
            if (x.indices.all { (!x[it] || fy[it]) && (!y[it] || fx[it]) }) 1 else 2
        }
        val line = 0x007FFF
        var n = 0; var off = 0
        for (i in x.indices) {
            if (!x[i] || !y[i] || a.px[i] and 0xFFFFFF == line || b[i] and 0xFFFFFF == line) continue
            n++
            if (listOf(16, 8, 0).any { s -> Math.abs(((a.px[i] shr s) and 255) - ((b[i] shr s) and 255)) > 3 }) off++
        }
        return far to off.toDouble() / maxOf(n, 1)
    }

    private fun check(scene: String, want: ByteArray, k: FloatArray, mask: ByteArray, cut: Boolean) {
        val a = pic(want)
        val m = pic(mask)
        val t0 = System.currentTimeMillis()
        val made = PoseBody.draw(body, k, a.w, a.h, BooleanArray(m.px.size) { m.px[it] and 0xFF > 127 }.takeIf { cut })!!
        val (far, off) = differ(a, made)
        println("PoseBodyTest: $scene outline $far px, ${"%.3f".format(off * 100)} % of the shade more than 3 off, ${System.currentTimeMillis() - t0} ms")
        assertTrue("$scene: outline", far <= 1)
        assertTrue("$scene: shade $off", off < .005)
    }

    /** Standing; behind a table, legs not seen; one of two people. */
    @Test
    fun theStudysBodies() {
        for (s in listOf("3-platform", "6-coffee", "8-two")) check(s, bytes("$s-mesh.png"), points(s), bytes("$s-mask.png"), cut = s == "6-coffee")
    }

    @Test
    fun alwaysCutToTheMask() {
        val k = points("6-coffee")
        val none = PoseBody.draw(body, k, 832, 1216, BooleanArray(832 * 1216))!!
        assertTrue("an empty mask leaves nothing", none.all { it == BodyPainter.BLACK })
        val seen = points("8-two")
        val upper = PoseBody.draw(body, seen, 1216, 832, BooleanArray(1216 * 832) { it / 1216 < 400 })!!
        assertTrue("also with both legs seen", upper.withIndex().none { (i, p) -> i / 1216 >= 400 && p != BodyPainter.BLACK } && upper.any { it != BodyPainter.BLACK })
        val chest = points("8-two")
        chest[11 * 3 + 2] = 0f
        assertTrue("one hip is enough", PoseBody.draw(body, chest, 1216, 832) != null)
        chest[12 * 3 + 2] = 0f
        assertNull("no hip, no pose", PoseBody.draw(body, chest, 1216, 832))
        for (i in 5..6) seen[i * 3 + 2] = 0f
        assertNull("a face and a hand are no pose", PoseBody.draw(body, seen, 1216, 832))
    }

    @Test
    fun nobodyReadIsNoPicture() {
        assertNull(PoseBody.picture(app, FloatArray(133 * 3), 64, 64))
        // One eye alone: no height to be had from it.
        assertNull(PoseBody.picture(app, FloatArray(133 * 3).also { it[3] = 30f; it[4] = 30f; it[5] = 1f }, 64, 64))
    }

    /** ⚠ A joint in the middle of a limb that was not read, its end read: the study's code gave no number there, a leg of nothing. */
    @Test
    fun aKneeOrElbowNotReadLeavesNoHole() {
        val k = points("8-two")
        for (i in listOf(7, 8, 13, 14)) k[i * 3 + 2] = 0f
        val f = PoseBody.Fit.of(k)!!
        assertEquals(0, body.skin(f).count { it.isNaN() })
    }
}
