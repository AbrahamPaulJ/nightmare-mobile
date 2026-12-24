package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ The Results viewer's full-size cache is bounded by bytes, not only by count: twelve upscaled
 * results (2048², 16.8 MB each) used to stay pinned, about 200 MB, for the life of the process.
 */
class CacheBudgetTest {
    private val mb = 1L shl 20
    private val big = 2048L * 2048 * 4

    @Test
    fun upscaledResultsStayUnderTheByteBudget() {
        val b = CacheBudget(12, FULL_IMAGE_BYTES)
        val dropped = mutableListOf<String>()
        for (i in 0 until 12) dropped += b.add("r$i", big)
        assertEquals(6, b.size)
        assertEquals(listOf("r0", "r1", "r2", "r3", "r4", "r5"), dropped)
        assertTrue(b.bytes <= FULL_IMAGE_BYTES)
    }

    /** ⚠ The pager's picture and its two neighbours fit, so a swipe back does not decode again. */
    @Test
    fun thePagerAndItsNeighboursFit() {
        val b = CacheBudget(12, FULL_IMAGE_BYTES)
        assertEquals(emptyList<String>(), listOf("a", "b", "c").flatMap { b.add(it, big) })
    }

    @Test
    fun smallPicturesStillGoByCount() {
        val b = CacheBudget(12, 96 * mb)
        for (i in 0 until 13) b.add("r$i", 4 * mb)
        assertEquals(12, b.size)
    }

    @Test
    fun aTouchedPictureIsTheLastToGo() {
        val b = CacheBudget(3, 96 * mb)
        b.add("a", mb); b.add("b", mb); b.add("c", mb)
        b.touch("a")
        assertEquals(listOf("b"), b.add("d", mb))
    }

    @Test
    fun oneOverBudgetPictureStaysAlone() {
        val b = CacheBudget(12, 10 * mb)
        b.add("a", mb)
        assertEquals(listOf("a"), b.add("huge", 64 * mb))
        assertEquals(1, b.size)
    }

    @Test
    fun removeAndClearGiveTheBytesBack() {
        val b = CacheBudget(12, 96 * mb)
        b.add("a", 3 * mb); b.add("b", 5 * mb)
        b.remove("a")
        assertEquals(5 * mb, b.bytes)
        b.remove("missing")
        assertEquals(5 * mb, b.bytes)
        b.clear()
        assertEquals(0L, b.bytes)
        assertEquals(0, b.size)
    }
}
