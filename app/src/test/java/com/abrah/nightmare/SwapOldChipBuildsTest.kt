package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ The built-in SD 1.5 Swap models below v79 (2026-12-24). ControlNet works only on a Swap model, so before these builds an
 * 8s Gen 4 or 8 Gen 2 could download the ControlNets and had no built-in model to use them on.
 */
class SwapOldChipBuildsTest {

    /** As the chip table reads it, with what the probe measures: arch and VTCM. */
    private fun chip(soc: String, arch: Int, vtcm: Int = 8) = DeviceProbe.Caps(arch = arch, vtcmMb = vtcm, measured = true, soc = soc)

    private fun tiers(c: DeviceProbe.Caps) = ModelCatalog.swapModels.map { it.buildFor(c)?.tier }

    private fun all(tier: String?) = List(3) { tier }

    @Test
    fun theThreeModelsAreHere() = assertEquals(3, ModelCatalog.swapModels.size)

    @Test
    fun the8sGen4GetsTheBuildThatAsksForNoFp16() {
        assertEquals(all(ModelCatalog.TIER_SWAP_NO_FP16), tiers(chip("SM8735", 73)))
    }

    /** ⚠ GitHub #168: an fp16 context is refused at load, after the whole download. In any order of the list. */
    @Test
    fun noFp16BuildIsOfferedToAChipWithoutFp16() {
        for (soc in DeviceProbe.NO_FP16_SOCS.keys) for (m in ModelCatalog.swapModels) {
            val v73 = m.builds.single { it.tier == ModelCatalog.TIER_SWAP_V73 }
            assertFalse("${m.id} on $soc", v73.runsOn(chip(soc, 73)))
        }
    }

    /** ⚠ v73 without fp16 like the 8s Gen 4, but 4 MB of VTCM: an 8 MB context cannot load. The 8 MB line is the control. */
    @Test
    fun the8sGen3GetsNothing() {
        assertEquals(all(null), tiers(chip("SM8635", 73, vtcm = 4)))
        assertEquals(all(ModelCatalog.TIER_SWAP_NO_FP16), tiers(chip("SM8635", 73, vtcm = 8)))
    }

    @Test
    fun the8Gen2UpToThe8Gen3GetTheV73Build() {
        for ((soc, arch) in listOf("SM8550" to 73, "SM8650" to 75)) {
            assertEquals(soc, all(ModelCatalog.TIER_SWAP_V73), tiers(chip(soc, arch)))
        }
        assertEquals("under 8 MB", all(null), tiers(chip("SM8550", 73, vtcm = 2)))
        assertEquals("the 8 Gen 1", all(null), tiers(chip("SM8450", 69)))
    }

    /** ⭐ The 7+ Gen 3 is in [DeviceProbe.NO_FP16_SOCS]: only the build that asks for no fp16, and only where its NPU has the 8 MB. */
    @Test
    fun the7PlusGen3GetsTheBuildThatAsksForNoFp16() {
        assertEquals(all(ModelCatalog.TIER_SWAP_NO_FP16), tiers(chip("SM7675", 73)))
        assertEquals("under 8 MB", all(null), tiers(chip("SM7675", 73, vtcm = 2)))
    }

    @Test
    fun the8EliteAndNewerKeepTheirZip() {
        for ((soc, arch) in listOf("SM8750" to 79, "SM8850" to 81)) {
            assertEquals(soc, all(ModelCatalog.TIER_DIT), tiers(chip(soc, arch)))
        }
        assertEquals(
            listOf("absolutereality_v181_swap_v2_v79.zip", "cuteyukimix_swap_v2_v79.zip", "anything_v5_swap_v2_v79.zip"),
            ModelCatalog.swapModels.map { it.buildFor(chip("SM8750", 79))!!.archive },
        )
    }

    /** ⭐ What it is all for: a phone that gets one of these models gets all three ControlNets too, in a build its NPU loads. */
    @Test
    fun everyChipWithASwapModelHasItsControlNets() {
        for (c in listOf(chip("SM8735", 73), chip("SM8550", 73), chip("SM8650", 75), chip("SM8750", 79))) {
            for (type in listOf(SwapInputs.CANNY, SwapInputs.DEPTH, SwapInputs.OPENPOSE)) {
                val e = ControlNetCatalog.entry(ControlNetCatalog.idFor(Family.SD15_SWAP, type))!!
                val b = ControlNetCatalog.buildFor(e.id, c)
                assertNotNull("${e.id} on ${c.soc}", b)
                assertEquals("${e.id} on ${c.soc}", if (c.noNpuFp16) e.noFp16 else e.v73, b)
            }
        }
    }

    /** ⭐ The installer keeps the list of what the conversion takes, or ControlNet's tile could not be told apart from a dropped feature. */
    @Test
    fun theInstallerKeepsTheFeatureList() {
        for (m in ModelCatalog.swapModels) assertTrue(m.id, m.wanted(ModelFeatures.FILE))
    }

    /** ⚠ "8s Gen 3+" would be false: these builds are not for the 8s Gen 3. */
    @Test
    fun theCardSaysWhichPhonesRunIt() {
        for (soc in listOf("SM8735", "SM8635", "SM8550")) for (m in ModelCatalog.swapModels) {
            assertEquals("${m.id} on $soc", "8 Gen 2+", com.abrah.nightmare.ui.modelChipLabel(m, chip(soc, 73)))
        }
    }

    /** ⚠ A size nobody filled in fails every download at the end. */
    @Test
    fun everyBuildHasItsSize() {
        for (m in ModelCatalog.swapModels) for (b in m.builds) assertTrue("${b.archive} ${b.bytes}", b.bytes in 1_000_000_000..1_500_000_000)
    }

    @Test
    fun theOldFloorStillHoldsForABuildThatNamesNoVtcm() {
        val b = Build("t", "t.zip", 1L, 79, 2, noFp16MinArch = 73)
        assertTrue(b.runsOn(chip("SM8635", 73, vtcm = 2)))
        assertNull(ModelCatalog.swapModels.first().buildFor(chip("SM8635", 73, vtcm = 2)))
    }
}
