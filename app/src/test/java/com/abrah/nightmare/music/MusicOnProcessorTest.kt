package com.abrah.nightmare.music

import com.abrah.nightmare.DeviceProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ A song made on the processor is said to be, on every chip and for every model that runs there: an 8 Elite Gen 6 and an 8 Gen 1
 * said "on the NPU" and nothing else (2026-12-26). Only a chip whose NPU gets songs wrong is told that its NPU does, and an 8s chip only
 * once its INT8 unit is wrong too: until then ACE-Step is made on the NPU there ([MusicInt8RouteTest]).
 */
class MusicOnProcessorTest {
    @org.junit.After fun reset() = DeviceProbe.musicBadForTest(fp16 = false, int8 = false)

    private fun caps(soc: String, arch: Int) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)
    private val ace = MusicImports.idOf("my-ace.gguf")

    @Test
    fun aChipTheEngineHasNoFileForIsToldTheProcessor() {
        for (c in listOf(caps("SM8975", 85), caps("SM8450", 69))) {
            assertEquals(c.soc, "CPU", MusicNode.chipDevice(c))
            for (m in listOf(MusicNode.TURBO, MusicNode.XL, MusicNode.YUE, ace)) {
                assertTrue("$m on ${c.soc}", MusicNode.saysCpuOnly(m, c))
                assertFalse("$m on ${c.soc}: its NPU is not wrong", MusicNode.saysOnCpu(m, c))
            }
            assertEquals(MusicNode.CPU_ONLY, MusicNode.cpuLine(c))
        }
        assertFalse("Flash does not run there", MusicNode.saysCpuOnly(MusicNode.FLASH, caps("SM8975", 85)))
        assertFalse("no NPU is blamed", "wrong" in MusicNode.CPU_ONLY)
    }

    @Test
    fun aWrongNpuKeepsItsSentenceAndAGoodOneSaysNothing() {
        val gen8s = caps("SM8635", 73)
        for (m in listOf(MusicNode.TURBO, ace)) assertFalse("$m is on the NPU, in INT8", MusicNode.saysOnCpu(m, gen8s) || MusicNode.saysCpuOnly(m, gen8s))
        assertNull(MusicNode.cpuLine(gen8s, MusicNode.aceRoute(gen8s)))
        DeviceProbe.musicBadForTest(fp16 = false, int8 = true)
        for (m in listOf(MusicNode.TURBO, ace)) assertTrue(MusicNode.saysOnCpu(m, gen8s) && !MusicNode.saysCpuOnly(m, gen8s))
        assertFalse("XL does not run there", MusicNode.saysOnCpu(MusicNode.XL, gen8s) || MusicNode.saysCpuOnly(MusicNode.XL, gen8s))
        assertEquals(MusicNode.ON_CPU, MusicNode.cpuLine(gen8s, MusicNode.aceRoute(gen8s)))
        for (c in listOf(caps("SM8550", 73), caps("SM8650", 75), caps("SM8750", 79), caps("SM8850", 81))) {
            assertNull(c.soc, MusicNode.cpuLine(c))
            for (m in listOf(MusicNode.TURBO, MusicNode.XL, MusicNode.YUE)) assertFalse("$m on ${c.soc}", MusicNode.saysOnCpu(m, c) || MusicNode.saysCpuOnly(m, c))
        }
    }
}
