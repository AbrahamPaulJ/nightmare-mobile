package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ The ControlNet rows name a chip's own build only when it is not the common one. */
class ControlNetLabelTest {

    private fun caps(arch: Int, soc: String) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)

    @Test
    fun anEightGenOneSeesItsOwnBuildNamed() {
        val c = caps(69, "SM8450")
        assertEquals("canny/controlnet_8gen1.bin", ControlNetCatalog.buildFor(SwapInputs.CANNY, c)?.path)
        assertEquals(R.string.controlnet_build_8gen1, ControlNetCatalog.buildLabelRes(SwapInputs.CANNY, c))
        assertEquals(R.string.controlnet_build_8gen1, ControlNetCatalog.buildLabelRes(SwapInputs.OPENPOSE, c))
    }

    @Test
    fun theCommonBuildAndSdxlStayUnlabelled() {
        val c = caps(79, "SM8750")
        assertNull(ControlNetCatalog.buildLabelRes(SwapInputs.CANNY, c))
        assertNull(ControlNetCatalog.buildLabelRes(ControlNetCatalog.idFor(Family.SDXL_SWAP, SwapInputs.CANNY), c))
    }

    /**
     * ⭐ GitHub #168: our common ControlNets are QAIRT 2.49 contexts that need fp16, which an 8s Gen 4 (SM8735) and an
     * 8s Gen 3 (SM8635) lack, though both are v73 and used to be handed the 8 Gen 2's `_8gen2` file (a 370 MB
     * download that failed at load). The 8s Gen 4 gets a build that asks for none, named as its own; every other chip is unchanged.
     */
    @Test
    fun anEightSGenFourGetsTheBuildWithoutFp16() {
        for (soc in listOf("SM8735", "sm8735")) {
            val c = caps(73, soc)
            assertTrue(soc, c.noNpuFp16)
            for (type in SwapInputs.TYPES.filter { it != SwapInputs.NONE }) {
                val b = ControlNetCatalog.buildFor(type, c)
                assertTrue("$soc $type ${b?.path}", b!!.path.startsWith("$type/controlnet_8sgen4"))
                assertEquals("$soc $type", R.string.controlnet_build_8sgen4, ControlNetCatalog.buildLabelRes(type, c))
                // A file is "installed" by its SIZE, so the failed 2.49 download must not pass for this one.
                val e = ControlNetCatalog.entry(type)!!
                assertTrue("$type size", b.bytes > 300_000_000L && b.bytes !in listOfNotNull(e.v73, e.min, e.v69).map { it.bytes })
                // SDXL's ControlNets have no build without fp16: none, never a 2.50 one.
                assertNull("$soc sdxl $type", ControlNetCatalog.buildFor(ControlNetCatalog.idFor(Family.SDXL_SWAP, type), c))
            }
        }
    }

    /** The 8s Gen 3 has no fp16 either, and 4 MB of VTCM, under the 8 MB those builds ask for: still offered none. */
    @Test
    fun anEightSGenThreeIsOfferedNoControlNet() {
        val c = DeviceProbe.Caps(arch = 73, vtcmMb = 4, measured = true, soc = "SM8635")
        assertTrue(c.noNpuFp16)
        for (type in SwapInputs.TYPES.filter { it != SwapInputs.NONE }) {
            assertNull(type, ControlNetCatalog.buildFor(type, c))
            assertNull(type, ControlNetCatalog.buildLabelRes(type, c))
        }
    }

    /**
     * ⭐ 2026-12-24: the 7s Gen 3, 7+ Gen 3 and 7 Gen 4 have no fp16 either. They were handed the 8 Gen 2's 370 MB file, which cannot
     * load there. ⚠ Their memory decides the rest: none below 8 MB (the 7 Gen 4s seen read 4), and before the NPU is measured.
     */
    @Test
    fun theSevenSeriesChipsWithoutFp16AreNeverHandedAnFp16Build() {
        for (soc in listOf("SM7635", "SM7675", "SM7750")) for (type in SwapInputs.TYPES.filter { it != SwapInputs.NONE }) {
            for (vtcm in listOf(2, 4)) assertNull("$type on $soc, $vtcm MB", ControlNetCatalog.buildFor(type, DeviceProbe.Caps(73, vtcm, true, soc)))
            assertNull("$type on $soc, not measured", ControlNetCatalog.buildFor(type, DeviceProbe.Caps(68, 2, false, soc)))
            assertEquals("$type on $soc, 8 MB measured", ControlNetCatalog.entry(type)!!.noFp16, ControlNetCatalog.buildFor(type, caps(73, soc)))
            assertNull("sdxl $type on $soc", ControlNetCatalog.buildFor(ControlNetCatalog.idFor(Family.SDXL_SWAP, type), caps(73, soc)))
        }
    }

    @Test
    fun theOtherChipsKeepTheCommonBuild() {
        // The same arch and VTCM on an 8 Gen 2, and the neighbours, still get their builds.
        assertEquals("canny/controlnet_8gen2.bin", ControlNetCatalog.buildFor(SwapInputs.CANNY, caps(73, "SM8550"))?.path)
        assertEquals("depth/controlnet_8gen2.bin", ControlNetCatalog.buildFor(SwapInputs.DEPTH, caps(73, "SM8650"))?.path)
        assertEquals("canny/controlnet_8gen2.bin", ControlNetCatalog.buildFor(SwapInputs.CANNY, caps(79, "SM8750"))?.path)
        // An UNKNOWN chip is still offered the common build: it finds out by trying (DeviceProbe.Caps.known).
        val unknown = DeviceProbe.Caps(arch = 68, vtcmMb = 2, measured = false, soc = "")
        assertEquals("canny/controlnet_8gen2.bin", ControlNetCatalog.buildFor(SwapInputs.CANNY, unknown)?.path)
    }

    /**
     * ⭐ A chip known not to be a Snapdragon (MediaTek, Exynos, Tensor) loads no QNN context and opens no Swap flow,
     * so Models, Tools offers it no ControlNet and no IP-Adapter: each was a download of hundreds of MB nothing could use.
     */
    @Test
    fun aPhoneWithNoSnapdragonIsOfferedNoControlNetOrIpAdapter() {
        for (soc in listOf("MT6989", "s5e9945", "Tensor G4")) {
            val c = DeviceProbe.Caps(arch = DeviceProbe.FLOOR_ARCH, vtcmMb = 2, measured = false, soc = soc, qualcomm = false)
            assertTrue(soc, c.known && c.staged)
            for (e in ControlNetCatalog.ENTRIES) assertNull("$soc ${e.id}", ControlNetCatalog.buildFor(e.id, c))
            assertFalse(soc, IpAdapter.offeredOn(c))
            // ...but one fetched before this gate keeps its row, so its Delete can free the space.
            assertTrue("$soc installed", IpAdapter.offeredOn(c, installed = true))
        }
        // A Snapdragon keeps both.
        assertTrue(IpAdapter.offeredOn(caps(79, "SM8750")))
    }
}
