package com.abrah.nightmare.pose

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Whose pose a mask means ([PosePeople]). */
@RunWith(RobolectricTestRunner::class)
class PosePeopleTest {
    @Before @After fun fresh() = PosePeople.forget()

    /** A person whose 17 joints stand down the middle of [b]. */
    private fun person(b: FloatArray) = FloatArray(399).also { p ->
        for (i in 0 until 17) { p[i * 3] = (b[0] + b[2]) / 2; p[i * 3 + 1] = b[1] + (b[3] - b[1]) * (i + .5f) / 17; p[i * 3 + 2] = 1f }
    }
    private fun box(x0: Int, y0: Int, x1: Int, y1: Int) = floatArrayOf(x0.toFloat(), y0.toFloat(), x1.toFloat(), y1.toFloat())
    private fun mask(vararg b: FloatArray) = BooleanArray(100 * 100) { i -> b.any { i % 100 >= it[0] && i % 100 < it[2] && i / 100 >= it[1] && i / 100 < it[3] } }

    private var finds = 0
    private val read = ArrayList<FloatArray>()
    /** The photo is 200 by 200, the mask 100 by 100. */
    private fun ask(found: List<FloatArray>, m: BooleanArray) = PosePeople.inMask("p", 200, 200, m, 100, 100, { finds++; found }) { read += it; person(it) }

    @Test
    fun whoeverStandsInTheMask() {
        val left = box(0, 0, 80, 200); val right = box(120, 0, 200, 200)
        assertEquals(1, ask(listOf(left, right), mask(box(0, 0, 40, 100))).size)
        assertEquals(40f, ask(listOf(left, right), mask(box(0, 0, 40, 100)))[0][0], 0f)
        assertEquals("both", 2, ask(listOf(left, right), mask(box(0, 0, 100, 100))).size)
        assertEquals("a hand of the neighbour is not the neighbour", 1, ask(listOf(left, right), mask(box(0, 0, 40, 100), box(60, 0, 100, 20))).size)
        assertEquals("read once for the photo, whatever the mask", 1, finds)
        assertEquals(2, read.size)
        assertEquals("nothing masked", 0, ask(listOf(left, right), BooleanArray(10_000)).size)
    }

    @Test
    fun theFinderSawNobody() {
        val m = mask(box(10, 20, 40, 90), box(60, 20, 90, 90), box(50, 0, 52, 2))
        val got = ask(emptyList(), m)
        assertEquals("a crumb is no person", 2, got.size)
        assertEquals("in the photo's pixels", listOf(20f, 40f, 80f, 180f), read[0].toList())
        ask(emptyList(), m)
        assertEquals("kept for the same mask", 2, read.size)
    }

    @Test
    fun aPersonHardlySeenIsNobody() {
        val p = person(box(0, 0, 80, 200))
        for (i in 4 until 17) p[i * 3 + 2] = 0f
        assertEquals(0f, PosePeople.share(p, BooleanArray(10_000) { true }, 100, 100, 200, 200), 0f)
    }
}
