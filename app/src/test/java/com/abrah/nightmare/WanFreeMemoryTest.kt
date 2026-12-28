package com.abrah.nightmare

import com.abrah.nightmare.npu.WanVideoNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ A Wan 5B clip is held whole or streamed by the memory free at launch ([DitMemoryPlan.footprint]). */
class WanFreeMemoryTest {
    private fun clip(frames: Int, w: Int = 832, h: Int = 480, prof: WanVideoNode.WanProfile = WanVideoNode.TURBO) =
        DitMemoryPlan.Clip(WanVideoNode.pinnedBytes(w, h, frames, prof), prof, stream = false)

    private fun plan(freeMb: Int, clip: DitMemoryPlan.Clip?, spec: ModelSpec = ModelCatalog.WAN22, arch: Int = 79, ramGb: Int = 11) =
        DitMemoryPlan.plan(DitMemoryPlan.Request(spec, clip = clip), DitMemoryPlan.Device(arch, true, ramGb.toLong() shl 30, freeMb.toLong() shl 20))

    @Test
    fun theMeasuredClipsStayWhole() {
        // S25, 2026-12-26: what was free at the start of the runs that ended at 3,761 and 2,993 MB.
        listOf(7735 to 25, 7814 to 121).forEach { (free, frames) ->
            val p = plan(free, clip(frames))
            assertNull("$frames frames", p.budget)
            assertFalse(p.allDisk)
            assertTrue("its DiT still goes before the decode", p.releaseDit)
        }
    }

    @Test
    fun littleFreeMemoryStreams() {
        listOf(ModelCatalog.WAN22, ModelCatalog.WAN22_FUN).forEach { m ->
            val p = plan(5000, clip(121), m)
            assertEquals("2.75", p.budget)
            assertTrue("a budget alone keeps the blocks loaded", p.allDisk)
            assertFalse(p.releaseDit)
            assertNull("no part of the key: the second clip would relaunch", p.keyBudget)
        }
        assertEquals("a 16 GB phone with little free too", "2.75", plan(5000, clip(121), ramGb = 15).budget)
    }

    @Test
    fun aShortClipNeedsLess() {
        val free = 6000
        assertNull(plan(free, clip(25)).budget)
        assertEquals("2.75", plan(free, clip(121)).budget)
    }

    @Test
    fun theLineIsWhereTheFloorIs() {
        val c = clip(49)
        val need = c.pinnedBytes + (733L shl 20) + DitMemoryPlan.WAN_FLOOR
        fun at(bytes: Long) = DitMemoryPlan.plan(DitMemoryPlan.Request(ModelCatalog.WAN22, clip = c), DitMemoryPlan.Device(79, true, 11L shl 30, bytes)).budget
        assertNull(at(need))
        assertEquals("2.75", at(need - 1))
    }

    @Test
    fun theRestIsAsItWas() {
        assertNull("no clip known", plan(3000, null).budget)
        assertNull("free memory not read", plan(0, clip(121)).budget)
        assertNull("the 1.3B", plan(3000, clip(33, prof = WanVideoNode.NSFW13), ModelCatalog.WAN21_NSFW13).budget)
        assertEquals("a v73 chip keeps its own", "2.0", plan(3000, clip(49), arch = 73).budget)
        assertEquals("a clip too big to hold", "4", plan(9000, clip(121, 1280, 704)).budget)
    }

    @Test
    fun theClipIsNoPartOfTheKey() {
        val a = ContextKey("wan", "m", 832, 480).also { it.clip = clip(25) }
        val b = ContextKey("wan", "m", 832, 480).also { it.clip = clip(121) }
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }
}
