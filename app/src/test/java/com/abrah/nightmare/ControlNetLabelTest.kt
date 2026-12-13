package com.abrah.nightmare

import org.junit.Assert.assertEquals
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
     * ⭐ GitHub #168: our ControlNets are QAIRT 2.49 contexts that need fp16, which an 8s Gen 4 (SM8735) and an
     * 8s Gen 3 (SM8635) lack, though both are v73 and used to be handed the 8 Gen 2's `_8gen2` file (a 370 MB
     * download that failed at load). None is offered there, for every SD 1.5 type; every other chip is unchanged.
     */
    @Test
    fun aChipWithoutFp16IsOfferedNoControlNet() {
        for (soc in listOf("SM8735", "SM8635", "sm8735")) {
            val c = caps(73, soc)
            assertTrue(soc, c.noNpuFp16)
            for (type in SwapInputs.TYPES.filter { it != SwapInputs.NONE }) {
                assertNull("$soc $type", ControlNetCatalog.buildFor(type, c))
                assertNull("$soc $type", ControlNetCatalog.buildLabelRes(type, c))
            }
        }
        // The same arch and VTCM on an 8 Gen 2, and the neighbours, still get their builds.
        assertEquals("canny/controlnet_8gen2.bin", ControlNetCatalog.buildFor(SwapInputs.CANNY, caps(73, "SM8550"))?.path)
        assertEquals("depth/controlnet_8gen2.bin", ControlNetCatalog.buildFor(SwapInputs.DEPTH, caps(73, "SM8650"))?.path)
        assertEquals("canny/controlnet_8gen2.bin", ControlNetCatalog.buildFor(SwapInputs.CANNY, caps(79, "SM8750"))?.path)
        // An UNKNOWN chip is still offered the common build: it finds out by trying (DeviceProbe.Caps.known).
        val unknown = DeviceProbe.Caps(arch = 68, vtcmMb = 2, measured = false, soc = "")
        assertEquals("canny/controlnet_8gen2.bin", ControlNetCatalog.buildFor(SwapInputs.CANNY, unknown)?.path)
    }
}
