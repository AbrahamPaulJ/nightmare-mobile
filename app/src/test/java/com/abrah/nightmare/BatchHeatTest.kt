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

    /** ⭐ Before the first picture: the published time of the model, its size and steps by their share. Two Krea pictures are 3 minutes. */
    @Test
    fun withNoTimeOfItsOwnThePublishedOneDecides() {
        fun big(f: Family, steps: Int) = from(flow(f, "width" to "1024", "height" to "1024", "steps" to "$steps"))
        assertEquals("89 s each", 14, big(Family.KREA2, 8))
        assertEquals("60 s each", 20, big(Family.QWEN21, 8))
        assertEquals("53 s each", 23, big(Family.ZIMAGE, 8))
        assertEquals("3.3 s each", 364, from(flow(Family.SD15, "steps" to "20")))
        assertEquals("nothing that draws", Int.MAX_VALUE, from(Graph(emptyList())))
        assertEquals("no time published", Int.MAX_VALUE, big(Family.FLUX1, 8))
        val clip = Graph(listOf(Node("v", "wan.sample", mapOf("width" to "832", "height" to "480", "seconds" to "5"))))
        assertEquals("163 s each", 8, from(clip))
    }

    @Test
    fun aKnownTimeDecidesForEveryModel() {
        val sd = flow(Family.SD15)
        BatchHeat.record(app, sd, NODE_TYPES, min)
        assertEquals("20 minutes", 20, from(sd))
        assertEquals("another seed is the same work", 20, from(flow(Family.SD15, "seed" to "7", seeds(5))))
        assertEquals("twice the steps", 10, from(flow(Family.SD15, "steps" to "20")))
        assertEquals("the middle of the armed steps", 10, from(flow(Family.SD15, BatchParams.keyFor("steps") to "10, 30")))
        assertEquals("another size was never timed here", 485, from(flow(Family.SD15, "width" to "768")))
        val krea = flow(Family.KREA2)
        BatchHeat.record(app, krea, NODE_TYPES, 90_000)
        assertEquals(14, from(krea))
        BatchHeat.record(app, krea, NODE_TYPES, 60 * min)
        assertEquals("never under two", 2, from(krea))
    }

    /** ⚠ A short run must not teach a short time for the long one. */
    @Test
    fun aLowDenoiseAndAShortMotionTeachOnlyTheirShare() {
        fun start(f: Family, denoise: String, vararg p: Pair<String, String>) = flow(f, "denoise" to denoise, *p).let { g ->
            Graph(g.nodes.map { it.copy(inputs = mapOf("image" to Source("photo"))) })
        }
        BatchHeat.record(app, start(Family.ZIMAGE, "0.2"), NODE_TYPES, min)
        assertEquals("five times the steps", 4, from(start(Family.ZIMAGE, "1.0")))
        assertEquals("the middle of the armed ones", 8, from(start(Family.ZIMAGE, "1.0", BatchParams.keyFor("denoise") to "0.2, 0.8")))
        BatchHeat.record(app, start(Family.QWEN21, "0.2"), NODE_TYPES, min)
        assertEquals("an edit leaves steps out below 1 too", 4, from(start(Family.QWEN21, "1.0")))
        fun motion(end: String) = Graph(listOf(Node("m", "wanfun.sample", mapOf(
            com.abrah.nightmare.npu.WanFun.START to "0", com.abrah.nightmare.npu.WanFun.END to end))))
        BatchHeat.record(app, motion("2"), NODE_TYPES, 2 * min)
        assertEquals("10 seconds are 10 minutes", 2, from(motion("10")))
        assertEquals(10, from(motion("2")))
    }

    @Test
    fun cfgDrawsTwiceBeforeAFirstPictureToo() {
        fun krea(cfg: String) = from(flow(Family.KREA2, "width" to "1024", "height" to "1024", "steps" to "8", "cfg" to cfg))
        assertEquals(14, krea("1.0"))
        assertEquals(7, krea("3.0"))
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
