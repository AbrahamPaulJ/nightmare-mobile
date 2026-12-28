package com.abrah.nightmare

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Found while reading GitHub #220 (2026-12-24): an ESRGAN enlarging a picture with no model loaded opens the DiT engine on the NPU,
 * and that launch carried no matrix-unit choice, so on a chip whose fp16 unit returns zeros it ran on that unit.
 */
class Gh220UpscalerRouteTest {

    private fun caps(soc: String, arch: Int, vtcm: Int = 8) =
        DeviceProbe.Caps(arch = arch, vtcmMb = vtcm, measured = true, soc = soc, ramBytes = 8L shl 30)

    private val int8 = mapOf(BackendProcess.W8A8_KEY to "1", BackendProcess.I8ONLY_KEY to "1", BackendProcess.CONV3D_I8_KEY to "0")

    @After
    fun reset() {
        DeviceProbe.hmxBadForTest(false)
        DeviceProbe.hmxI8BadForTest(false)
    }

    /** ⭐ The chips known by name: the INT8 unit alone, from the first upscale. */
    @Test
    fun aChipWithAWrongFp16UnitEnlargesOnTheInt8One() {
        for (soc in DeviceProbe.DIT_FP16_WRONG_SOCS.keys) {
            assertEquals(soc, int8, BackendProcess.upscalerHmxEnv(caps(soc, 73, 4)))
        }
    }

    /** ⭐ Its INT8 self-test failed too: no matrix unit at all, never fp16. */
    @Test
    fun whereInt8FailedTooTheMatrixUnitIsOff() {
        DeviceProbe.hmxI8BadForTest(true)
        assertEquals(mapOf(BackendProcess.NO_HMX_KEY to "0"), BackendProcess.upscalerHmxEnv(caps("SM8735", 73)))
    }

    /** ⭐ A chip no list names, once its own self-test said WRONG. */
    @Test
    fun aLearnedVerdictMovesTheUpscalerToo() {
        val gen2 = caps("SM8550", 73)
        assertTrue(BackendProcess.upscalerHmxEnv(gen2).isEmpty())
        DeviceProbe.hmxBadForTest(true)
        assertEquals(int8, BackendProcess.upscalerHmxEnv(gen2))
    }

    /** ⚠ Every other phone launches as before: a right fp16 unit, v69 (HMX off in the engine itself), no Snapdragon. */
    @Test
    fun otherChipsAreUntouched() {
        for (c in listOf(caps("SM8750", 79), caps("SM8650", 75), caps("SM8550", 73), caps("SM8450", 69), caps("MT6989", 68).copy(qualcomm = false))) {
            assertTrue(c.soc, BackendProcess.upscalerHmxEnv(c).isEmpty())
        }
    }
}
