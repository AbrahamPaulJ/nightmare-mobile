package com.abrah.nightmare.three

import android.opengl.Matrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
class ObjectLookTest {
    /** Where the point ([x], [y], [z]) lands, in halves of the view. */
    private fun ObjectCamera.at(x: Float, y: Float, z: Float): Pair<Float, Float> {
        val r = FloatArray(4)
        Matrix.multiplyMV(r, 0, clip, 0, floatArrayOf(x, y, z, 1f), 0)
        assertTrue("before the eye, and not behind the end of the view", r[3] > 0 && abs(r[2]) <= r[3])
        return r[0] / r[3] to r[1] / r[3]
    }

    /** ⭐ Tall, wide and flat objects in tall, square and wide views: whole from every side, and not lost in the middle. */
    @Test
    fun theWholeObjectFitsFromEverySide() {
        val middle = floatArrayOf(0.2f, -0.1f, 0.05f)
        for ((high, reach) in listOf(0.5f to 0.17f, 0.33f to 0.55f, 0.02f to 0.7f)) for (aspect in listOf(0.46f, 1f, 2.1f)) {
            var most = 0f
            for (yaw in 0 until 360 step 45) for (pitch in listOf(-88f, -40f, 0f, 12f, 60f, 88f)) {
                val c = ObjectCamera(middle, high, reach, ObjectLook(yaw.toFloat(), pitch), aspect)
                for (a in 0 until 360 step 15) for (y in listOf(-high, high)) {
                    val t = Math.toRadians(a.toDouble()).toFloat()
                    val (px, py) = c.at(middle[0] + reach * sin(t), middle[1] + y, middle[2] + reach * cos(t))
                    assertTrue("$high $reach $aspect $yaw $pitch: $px $py", abs(px) <= 1f && abs(py) <= 1f)
                    most = maxOf(most, abs(px), abs(py))
                }
            }
            assertTrue("$high $reach $aspect fills $most", most > 0.8f)
        }
    }

    @Test
    fun aDragToTheRightBringsTheFrontToTheRight() {
        val before = ObjectCamera(FloatArray(3), 0.5f, 0.5f, ObjectLook(), 1f).at(0f, 0f, 0.5f).first
        val turned = ObjectLook().turned(-20f)
        assertEquals(0f, before, 1e-5f)
        assertTrue(ObjectCamera(FloatArray(3), 0.5f, 0.5f, turned, 1f).at(0f, 0f, 0.5f).first > 0.1f)
        assertEquals("never over the top", 88f, ObjectLook().turned(0f, 500f).pitch, 0f)
    }

    @Test
    fun twoFingersZoomAroundTheirMiddle() {
        val from = ObjectLook()
        val to = from.pinched(2f, 0.5f, -0.25f, 0f, 0f)
        assertEquals(2f, to.zoom, 0f)
        // What lay under the fingers lies there still.
        assertEquals(0.5f, 0.5f * to.zoom + to.moveX, 1e-6f)
        assertEquals(-0.25f, -0.25f * to.zoom + to.moveY, 1e-6f)
        assertEquals("not smaller than whole", 1f, from.pinched(0.3f, 0f, 0f, 0f, 0f).zoom, 0f)
        assertEquals(8f, from.pinched(50f, 0f, 0f, 0f, 0f).zoom, 0f)
        assertTrue("it cannot be pushed out of reach", from.pinched(1f, 0f, 0f, 9f, 0f).moveX <= 1f)
    }

    @Test
    fun onlyFramesThatFollowEachOtherAreCounted() {
        val f = FrameCount()
        for (i in 0..60) f.shown(1_000_000_000L + i * 16_666_667L, 120)
        f.shown(9_000_000_000L, 0)
        f.shown(9_050_000_000L, 0)
        assertEquals("63 frames, the first after 120 ms, 58 a second, 1 over 34 ms", f.toString())
    }

    @Test
    fun theSlowTurnGoesRoundOnceAndEndsAtATouch() {
        val t = ObjectTurn()
        t.slowly(90f)
        assertEquals(90f, t.look.yaw, 0f)
        t.touched()
        t.slowly(120f)
        assertEquals("a touch holds it", 90f, t.look.yaw, 0f)
        val u = ObjectTurn()
        u.slowly(361f)
        assertFalse(u.byItself)
        assertEquals("it ends where it began", 0f, u.look.yaw, 0f)
    }
}
