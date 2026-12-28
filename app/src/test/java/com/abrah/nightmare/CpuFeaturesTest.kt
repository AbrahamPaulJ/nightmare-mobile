package com.abrah.nightmare

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ GitHub #147: a CPU without i8mm gets the armv8.2 engine; one core without it counts. */
class CpuFeaturesTest {

    private val v9 = "fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp sha512 asimdfhm dit uscat ilrcpc flagm ssbs sb paca pacg dcpodp sve2 flagm2 frint i8mm bf16 bti"
    private val v82 = "fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp"

    /** A Cortex-A73 and A53 (Snapdragon 835, 660). */
    private val v80 = "fp asimd evtstrm aes pmull sha1 sha2 crc32"

    private fun info(vararg cores: String) =
        cores.mapIndexed { i, f -> "processor\t: $i\nBogoMIPS\t: 49.15\nFeatures\t: $f\nCPU implementer\t: 0x41\n" }.joinToString("\n")

    @Test
    fun anArmv9PhoneHasI8mm() = assertTrue(CpuFeatures.allCoresHave(info(v9, v9, v9), "i8mm"))

    @Test
    fun aTensorG1DoesNot() = assertFalse(CpuFeatures.allCoresHave(info(v82, v82, v82), "i8mm"))

    @Test
    fun oneCoreWithoutItCounts() = assertFalse(CpuFeatures.allCoresHave(info(v9, v82), "i8mm"))

    /** The armv8.2 builds need dotprod and fp16 on every core; the 888 and Tensor G1 have them. */
    @Test
    fun olderCoresDoNotRunTheV82Builds() {
        assertTrue(CpuFeatures.hasV82(info(v82, v82)))
        assertTrue(CpuFeatures.hasV82(info(v9, v82)))
        assertFalse(CpuFeatures.hasV82(info(v80, v80)))
        assertFalse("one core counts", CpuFeatures.hasV82(info(v82, v80)))
        for (f in listOf("asimddp", "asimdhp", "fphp")) assertFalse(f, CpuFeatures.hasV82(info(v82.split(' ').filter { it != f }.joinToString(" "))))
    }

    @Test
    fun aFeatureIsAWholeWordNotASubstring() = assertFalse(CpuFeatures.allCoresHave(info("fp asimd i8mmx"), "i8mm"))
}
