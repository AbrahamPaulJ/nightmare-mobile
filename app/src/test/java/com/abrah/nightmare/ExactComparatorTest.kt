package com.abrah.nightmare

import com.dropbox.differ.Image
import com.dropbox.differ.ImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** ⭐ The fast picture comparison every golden goes through ([ExactComparator]) says exactly what Roborazzi's own does. */
class ExactComparatorTest {
    private val original = RoborazziOptions.CompareOptions.DefaultImageComparator

    private fun picture(w: Int, h: Int, type: Int, at: (Int, Int) -> Int): Image {
        val int = Int::class.javaPrimitiveType!!
        val p = AwtPicture.PICTURE.getConstructor(int, int, int).newInstance(w, h, type)
        val set = AwtPicture.PICTURE.getMethod("setRGB", int, int, int)
        for (y in 0 until h) for (x in 0 until w) set.invoke(p, x, y, at(x, y))
        return AwtPicture.WRAPPER.getConstructor(AwtPicture.PICTURE).newInstance(p) as Image
    }

    private fun both(a: Image, b: Image): ImageComparator.ComparisonResult {
        val want = original.compare(a, b, null)
        assertEquals(want, ExactComparator().compare(a, b, null))
        return want
    }

    @Test
    fun itAgreesWithTheOriginalOnRandomPictures() {
        val r = Random(487)
        val types = intArrayOf(AwtPicture.TYPE_INT_ARGB, AwtPicture.TYPE_INT_RGB, AwtPicture.TYPE_4BYTE_ABGR, AwtPicture.TYPE_INT_ARGB_PRE)
        var some = 0
        repeat(400) {
            val w = r.nextInt(1, 40); val h = r.nextInt(1, 40)
            val base = IntArray(60 * 60) { r.nextInt() }
            val change = r.nextInt(0, 6)  // colour steps: 0.007 lies between one step and two
            val a = picture(w, h, types.random(r)) { x, y -> base[y * 60 + x] }
            val b = picture(if (r.nextInt(4) == 0) r.nextInt(1, 40) else w, if (r.nextInt(4) == 0) r.nextInt(1, 40) else h, types.random(r)) { x, y ->
                base[y * 60 + x] xor if (r.nextInt(5) == 0) change shl (8 * r.nextInt(4)) else 0
            }
            if (both(a, b).pixelDifferences in 1 until a.width * a.height) some++
        }
        assertTrue("pictures that differ in part: $some", some > 100)
    }

    /** ⚠ Each single step of one channel, where the 0.007 decides. */
    @Test
    fun itAgreesAtTheThreshold() {
        for (channel in 0..3) for (from in 0..250 step 25) for (step in 0..5) {
            val p = (0x80808080.toInt() and (0xFF shl (8 * channel)).inv()) or (from shl (8 * channel))
            val q = (p and (0xFF shl (8 * channel)).inv()) or ((from + step) shl (8 * channel))
            val n = both(picture(3, 2, AwtPicture.TYPE_INT_ARGB) { _, _ -> p }, picture(3, 2, AwtPicture.TYPE_INT_ARGB) { x, _ -> if (x == 1) q else p })
            // A pixel that is not there at all has no colour, so one step up from it brings the whole colour.
            val appears = channel == 3 && from == 0 && step > 0
            assertEquals("channel $channel from $from step $step", if (step >= 2 || appears) 2 else 0, n.pixelDifferences)
        }
    }
}
