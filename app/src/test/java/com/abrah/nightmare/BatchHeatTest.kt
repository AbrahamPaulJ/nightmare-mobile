package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ GitHub #245: a batch of up to 100 runs, and when it wants the "I have cooling" tick. */
@RunWith(RobolectricTestRunner::class)
class BatchHeatTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    @After fun gone() { BatchHeat.ticked = null }

    private fun flow(family: Family, vararg p: Pair<String, String>): Graph {
        val model = ModelCatalog.all.first { it.family == family }
        val type = SdSampler.ALL.first { it.family == family && !it.inpaint }.name
        return Graph(listOf(Node("s", type, mapOf("model" to model.id, "width" to "512", "height" to "512", "steps" to "10") + p)))
    }
    private fun from(g: Graph) = BatchHeat.hotFrom(app, g, NODE_TYPES)
    private fun seeds(n: Int) = BatchParams.keyFor("seed") to (1..n).joinToString(", ")
    private val min = 60_000L

    @Test
    fun withNoTimeKnownTheModelDecides() {
        assertEquals("a minute and more a picture", 2, from(flow(Family.KREA2)))
        assertEquals(11, from(flow(Family.ZIMAGE)))
        assertEquals("never", Int.MAX_VALUE, from(flow(Family.SD15)))
        assertEquals("a clip", 2, from(Graph(listOf(Node("v", WAN_TYPES.first(), emptyMap())))))
        assertEquals("nothing that draws", Int.MAX_VALUE, from(Graph(emptyList())))
    }

    @Test
    fun aKnownTimeDecidesForEveryModel() {
        val sd = flow(Family.SD15)
        BatchHeat.record(app, sd, NODE_TYPES, min)
        assertEquals("20 minutes", 20, from(sd))
        assertEquals("another seed is the same work", 20, from(flow(Family.SD15, "seed" to "7", seeds(5))))
        assertEquals("twice the steps", 10, from(flow(Family.SD15, "steps" to "20")))
        assertEquals("the middle of the armed steps", 10, from(flow(Family.SD15, BatchParams.keyFor("steps") to "10, 30")))
        assertEquals("another size was never timed", Int.MAX_VALUE, from(flow(Family.SD15, "width" to "768")))
        val krea = flow(Family.KREA2)
        BatchHeat.record(app, krea, NODE_TYPES, 90_000)
        assertEquals(14, from(krea))
        BatchHeat.record(app, krea, NODE_TYPES, 60 * min)
        assertEquals("never under two", 2, from(krea))
    }

    @Test
    fun aTickHoldsForItsNumberAndFewer() {
        val g = flow(Family.ZIMAGE, seeds(20))
        assertNull(BatchHeat.asks(g, 21))
        assertEquals(BatchHeat.Ask("s", "seed"), BatchHeat.asks(g, 20))
        BatchHeat.ticked = 20
        assertNull(BatchHeat.asks(g, 2))
        assertEquals("more of them asks again", BatchHeat.Ask("s", "seed"), BatchHeat.asks(flow(Family.ZIMAGE, seeds(25)), 2))
        assertNull("a time has its own tick", BatchHeat.asks(flow(Family.ZIMAGE, BatchParams.keyFor("seed") to "90 min"), 2))
        assertNull("nothing armed", BatchHeat.asks(flow(Family.ZIMAGE), 2))
    }

    @Test
    fun aHundredSeedsAreAHundredPictures() {
        val g = flow(Family.ZIMAGE, seeds(100))
        assertEquals(100, BatchParams.runCount(g))
        val runs = BatchSpec(BatchParams.axesOf(g)).rollSeeds().expand()
        assertEquals(100, runs.map { it.getValue("s").getValue("seed") }.toSet().size)
        assertEquals("one more is no batch", emptyList<String>(), BatchParams.valuesOf("seed", (1..101).joinToString(", ")))
        assertEquals("the other knobs keep their ten", emptyList<String>(), BatchParams.valuesOf("steps", "1..11"))
    }

    @Test
    fun twoKnobsShareTheHundred() {
        assertEquals(listOf(100, 50, 33, 10, 1), listOf(1, 2, 3, 10, 60).map { BatchParams.mostOf("seed", it) })
        assertEquals(listOf(10, 10, 2), listOf(1, 10, 50).map { BatchParams.mostOf("cfg", it) })
        assertEquals(listOf(2, 20, 20, 25, 100), listOf(0, 20, 24, 25, 140).map { BatchParams.snappedCount(it, 100) })
        assertEquals("its own end too", listOf(30, 33), listOf(32, 33).map { BatchParams.snappedCount(it, 33) })
    }
}
