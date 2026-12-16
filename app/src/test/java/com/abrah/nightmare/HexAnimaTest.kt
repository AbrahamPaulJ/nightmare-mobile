package com.abrah.nightmare

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * ⭐ GitHub #104: which renders take HexAnima's v69 route ([HexAnima.wants]) and when a model's converted tiles count as
 * there ([HexAnima.animaTiles]). The route is the 8 Gen 1's only (HexAnima's chips), Anima and MOSS-Image SFT only.
 */
class HexAnimaTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun caps(soc: String, arch: Int) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = false, soc = soc)

    @After
    fun reset() {
        Prefs.hexAnimaForce = false
    }

    @Test
    fun onlyAnEightGenOneTakesTheRouteForAnimaAndMossSft() {
        val anima = ModelCatalog.byId("anima_turbo_1_1")
        val moss = ModelCatalog.byId(HexAnima.MOSS_ID)
        val moss4 = ModelCatalog.byId("moss_image_4step")
        val klein = ModelCatalog.all.first { it.family == Family.FLUX2 }
        for (soc in listOf("SM8450", "SM8475")) {
            assertTrue(soc, HexAnima.wants(anima, caps(soc, 69)))
            assertTrue("1.2b takes the route like 1.1: $soc", HexAnima.wants(ModelCatalog.byId("anima_turbo_1_2b"), caps(soc, 69)))
            assertTrue(soc, HexAnima.wants(moss, caps(soc, 69)))
            assertFalse("the 4-step pack is not made: $soc", HexAnima.wants(moss4, caps(soc, 69)))
            assertFalse("other DiT families stay on the GPU or CPU: $soc", HexAnima.wants(klein, caps(soc, 69)))
        }
        // ⚠ The 7+ Gen 2 measures v69 too, but HexAnima lists only the two (design §8 Q9).
        assertFalse(HexAnima.wants(anima, caps("SM7475", 69)))
        assertFalse(HexAnima.wants(anima, caps("SM8750", 79)))
    }

    /**
     * ⭐ Round 2 (a tester's 8 Gen 1, 2026-12-13): the route counts as the NPU everywhere "CPU only" is decided, the run
     * log's warning and the card's badge; with the switch off they say CPU again.
     */
    @Test
    fun theRouteIsTheNpuNotTheCpu() {
        val anima = ModelCatalog.byId("anima_turbo_1_1")!!
        val gen1 = caps("SM8450", 69)
        try {
            assertFalse("no 'its NPU cannot run this model'", SdSampler.FLUX2.ditAllOnCpu(anima, gen1))
            assertEquals("NPU", com.abrah.nightmare.ui.routeOf(anima, gen1))
            Prefs.v69Npu = false
            assertEquals("CPU", com.abrah.nightmare.ui.routeOf(anima, gen1))
        } finally {
            Prefs.v69Npu = true
        }
    }

    /** ⭐ Round 2: MOSS-Image SFT is offered on an 8 Gen 1 while the route is on (it was dimmed: "cannot download it"). */
    @Test
    fun mossSftIsOfferedOnTheRouteOnly() {
        val moss = ModelCatalog.byId(HexAnima.MOSS_ID)!!
        val gen1 = caps("SM8450", 69)
        try {
            assertTrue(moss.buildFor(gen1) != null)
            assertNull("the 4-step entry has no pack", ModelCatalog.byId("moss_image_4step")!!.buildFor(gen1))
            assertNull("the 7+ Gen 2 is not HexAnima's", moss.buildFor(caps("SM7475", 69)))
            Prefs.v69Npu = false
            assertNull("switch off: no route, no MOSS", moss.buildFor(gen1))
        } finally {
            Prefs.v69Npu = true
        }
        assertFalse("the originals stay until a tester confirms a clean picture (the user)", HexAnima.SLIM_MOSS)
    }

    /** ⭐ Round 2: Anima's NPU decoder context per chip: v69 for the route, v79 only for the S25's tests, else the CPU. */
    @Test
    fun theDecoderContextFollowsTheChip() {
        assertEquals(HexAnima.ANIMA_VAE, HexAnima.animaVaeFor(caps("SM8450", 69)))
        assertEquals(HexAnima.ANIMA_VAE, HexAnima.animaVaeFor(caps("SM8475", 69)))
        assertEquals(HexAnima.ANIMA_VAE_V79, HexAnima.animaVaeFor(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")))
        assertNull(HexAnima.animaVaeFor(DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = "SM8550")))
        // ⚠ MOSS's context is v69 only: on the S25 it ran and returned zeros (a grey picture), so only the 8 Gen 1 uses it.
        assertTrue(HexAnima.mossVaeOn(caps("SM8450", 69)))
        assertFalse(HexAnima.mossVaeOn(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750")))
    }

    @Test
    fun theHarnessForceIsHowTheS25TestsIt() {
        Prefs.hexAnimaForce = true
        assertTrue(HexAnima.wants(ModelCatalog.byId("anima_turbo_1_1"), caps("SM8750", 79)))
        assertTrue(HexAnima.wants(ModelCatalog.byId("moss_image_4step"), caps("SM8750", 79)))
    }

    @Test
    fun tilesCountOnlyWhenWholeAndFinished() {
        val model = tmp.newFolder("anima_turbo_1_1")
        val t = File(model, HexAnima.ANIMA_TILES).apply { mkdirs() }
        File(t, "small.bin").writeText("x")
        for (i in 0 until 28) File(t, "blk%02d.bin".format(i)).writeText("x")
        assertNull("no .done: a conversion that died half way", HexAnima.animaTiles(model))
        File(t, ".done").writeText("dit.gguf")
        assertEquals(t, HexAnima.animaTiles(model))
        File(t, "blk27.bin").delete()
        assertNull("27 blocks is neither 2B nor 2.9B", HexAnima.animaTiles(model))
    }
}
