package com.abrah.nightmare.canvas

import com.abrah.nightmare.ContextKey
import com.abrah.nightmare.DitMemoryPlan
import com.abrah.nightmare.Family
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Review memory-plans-7: the References '+' read free RAM with the last picture model still loaded, kept 1 GiB instead of
 * the launch's 2 GB floor, and refused a Klein edit whose launch streams under 4 GiB and was measured to finish.
 */
class ReferenceRoomTest {
    private val gb12 = 11_379_708L * 1024

    @Test
    fun aKleinEditThatStreamsIsNeverRefused() {
        // The case: a 12 GB S25 with Klein 4B still loaded, about 2.1 GB free, a second reference at 1024x1024.
        val budget = DitMemoryPlan.keyBudget(
            DitMemoryPlan.Request(null, Family.FLUX2, 1024, 1024, 2),
            DitMemoryPlan.Device(79, true, gb12),
        )
        assertEquals("the edit streams under its key budget", "4", budget)
        assertTrue(referenceFits(1024, 1024, 1, 2_100_000_000L, streams = true))
        assertFalse("the same reading without the budget is still refused", referenceFits(1024, 1024, 1, 2_100_000_000L, streams = false))
    }

    @Test
    fun theLaunchFloorIsKeptNotOneGib() {
        // Two references at 1024x1024 take about 1.89 GB; with the 2 GB floor 3.0 GB free is too little (1 GiB let it through).
        assertFalse(referenceFits(1024, 1024, 1, 3_000_000_000L, streams = false))
        assertTrue(referenceFits(1024, 1024, 1, 3_900_000_000L, streams = false))
        assertTrue("an unread reading lets it run", referenceFits(1024, 1024, 3, 0L, streams = false))
    }

    @Test
    fun onlyARelaunchGivesTheHeldModelBack() {
        val klein = ContextKey("flux2", "flux2_klein_4b", 1024, 1024)
        assertFalse("nothing loaded", relaunchFrees(null, "flux2_klein_4b", "4"))
        assertFalse("the same launch keeps its model", relaunchFrees(klein, "flux2_klein_4b", null))
        assertTrue("the edit's budget relaunches it", relaunchFrees(klein, "flux2_klein_4b", "4"))
        assertTrue("another model relaunches it", relaunchFrees(klein, "flux2_klein_9b", null))
        assertFalse(relaunchFrees(klein.copy(memoryBudget = "4"), "flux2_klein_4b", "4"))
    }
}
