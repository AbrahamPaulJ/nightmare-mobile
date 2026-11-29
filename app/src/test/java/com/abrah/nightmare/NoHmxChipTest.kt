package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ The 8s Gen 4 / 8s Gen 3 grey (then noisy) picture: HMX off there since 1.6.193 (the CPU decode of 1.6.185 gave
 * noise), a way to test the NPU on demand, and the engine's own reading of the NPU kept for the report.
 */
class NoHmxChipTest {

    private fun caps(soc: String) = DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = false, soc = soc)

    @Test
    fun theTwoSChipsRunWithHmxOffAndThe8Gen2DoesNot() {
        assertTrue(caps("SM8735").ditNoHmx)
        assertTrue(caps("SM8635").ditNoHmx)
        // ⚠ The control: the 8 Gen 2 runs the same v73 skel clean.
        assertFalse(caps("SM8550").ditNoHmx)
        val zit = ModelCatalog.byId("z_image_turbo")!!
        assertTrue(zit.noHmxOn(caps("SM8735")))
        assertFalse(zit.noHmxOn(caps("SM8550")))
    }

    @Test
    fun irisKeepsHmxButIsOfferedTheTestAndWanIsNotOffered() {
        // ⚠ Iris ABORTS with HMX off (BF16 rows, `dsp-rsp NO-SUPPORT`): it keeps HMX, and gets the test.
        val iris = ModelCatalog.byId("iris_3b_turbo")!!
        assertFalse(iris.noHmxOn(caps("SM8735")))
        assertTrue(iris.npuTestOn(caps("SM8735")))
        assertFalse(iris.npuTestOn(caps("SM8550")))
        assertFalse(ModelCatalog.WAN22.noHmxOn(caps("SM8635")))
    }

    @Test
    fun irisIsNotOfferedOnTheTwoSChips() {
        // ⭐ Noise in every leg of an 8s Gen 4's ⋮ Test the NPU, and an abort with HMX off: no build there.
        val iris = ModelCatalog.byId("iris_3b_turbo")!!
        assertTrue(iris.chipBlocked(caps("SM8735")))
        assertTrue(iris.chipBlocked(caps("SM8635")))
        assertNull(iris.buildFor(caps("SM8735")))
        // ⚠ The controls: the 8 Gen 2 keeps it, and the other DiT models stay offered on the two chips.
        assertFalse(iris.chipBlocked(caps("SM8550")))
        assertTrue(iris.buildFor(caps("SM8550")) != null)
        val zit = ModelCatalog.byId("z_image_turbo")!!
        assertFalse(zit.chipBlocked(caps("SM8735")))
        assertTrue(zit.buildFor(caps("SM8735")) != null)
    }

    /** ⭐ The 8 Gen 1 (v69, engine `dit/034`): HVX only by design, so the HMX-off launch, and no NPU test to offer. */
    @Test
    fun theEightGenOneRunsHvxOnlyWithNoNpuTest() {
        fun v69(soc: String) = DeviceProbe.Caps(arch = 69, vtcmMb = 8, measured = false, soc = soc)
        for (soc in listOf("SM8450", "SM8475")) {
            assertTrue(soc, v69(soc).ditNoHmx)
            assertTrue(soc, ModelCatalog.byId("anima_turbo_1_1")!!.noHmxOn(v69(soc)))
            assertFalse(soc, ModelCatalog.byId("anima_turbo_1_1")!!.npuTestOn(v69(soc)))
            assertTrue(soc, ModelCatalog.byId("iris_3b_turbo")!!.chipBlocked(v69(soc)))
        }
    }

    /**
     * ⭐ Item 68d: any v69, not only the two in the table. A 7+ Gen 2 measures v69 with 4 MB of VTCM; an unlisted v69
     * part number that was measured gets the same launch. An unknown chip at the v68 floor does not.
     */
    @Test
    fun everyV69RunsWithHmxOffWhateverItsName() {
        assertTrue(DeviceProbe.Caps(arch = 69, vtcmMb = 4, measured = true, soc = "SM7475").ditNoHmx)
        assertTrue(DeviceProbe.Caps(arch = 69, vtcmMb = 4, measured = true, soc = "SM7999").ditNoHmx)
        assertTrue(ModelCatalog.byId("anima_turbo_1_1")!!.noHmxOn(DeviceProbe.Caps(arch = 69, vtcmMb = 4, measured = true, soc = "SM7999")))
        assertFalse(DeviceProbe.Caps(arch = 68, vtcmMb = 2, measured = false, soc = "unknown").ditNoHmx)
        assertFalse(DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = "SM8550").ditNoHmx)
        assertFalse(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750").ditNoHmx)
    }

    @Test
    fun theLaunchTurnsHmxOffByGgmlsOwnSwitch() {
        // ⚠ The leg that came back with a picture on both chips set exactly this ([BlankDiagnosis.LEGS] `no_hmx`).
        val leg = BlankDiagnosis.LEGS.first { it.id == "no_hmx" }
        assertEquals(mapOf(BackendProcess.NO_HMX_KEY to "0"), leg.env)
    }

    @Test
    fun theDecodeLegsKeepTheDecodeOnTheNpu() {
        // ⭐ Every leg after the parts tests the NPU decode, so none may set the device spec.
        val decode = listOf("no_hmx", "cpu_conv", "cpu_group_norm", "cpu_pad")
        val legs = BlankDiagnosis.LEGS.associateBy { it.id }
        for (id in decode) {
            val leg = legs[id] ?: error("missing leg $id")
            assertNull(id, leg.env["NM_DIT_BACKEND"])
        }
        assertEquals("CONV_2D.*|IM2COL", legs.getValue("cpu_conv").env[BlankDiagnosis.OPFILTER_ADD])
    }

    @Test
    fun theEnginesNpuLinesAreKept() {
        // ⚠ The real lines, from a v75 report (1.6.175).
        assertEquals(
            "arch" to "v75",
            BackendProcess.engineNpuLine("   784.7ms [  INFO ] [dit] util.cpp:628  - ggml-hex: Hexagon Arch version v75"),
        )
        assertEquals(
            "hwinfo" to "threads 4, hvx 4, hmx 1, vtcm 8 MB",
            BackendProcess.engineNpuLine("   821.3ms [  INFO ] [dit] util.cpp:628  - ggml-hex: HTP0 hwinfo: threads 4, hvx 4, hmx 1, vtcm 8 MB"),
        )
        assertNull(BackendProcess.engineNpuLine("   784.7ms [  INFO ] [dit] util.cpp:628  - ggml-hex: device 0: HTP0 (phys=0, virt=0, domain=cdsp:3)"))
        // ⭐ Engine `dit/030`'s self-test line (its format, `ggml-hexagon.cpp`).
        assertEquals(
            "hmx" to "HMX self-test WRONG (zeros), rel-err 1.0000, out/ref 0.000, max-err 41.2",
            BackendProcess.engineNpuLine("   830.0ms [  INFO ] [dit] util.cpp:628  - ggml-hex: HTP0 HMX self-test: WRONG (zeros), rel-err 1.0000, out/ref 0.000, max-err 41.2"),
        )
    }

    /**
     * ⭐ Engine `dit/105` (GitHub #105): a failed HMX lock ends the launch before the self-test's own line, so its line
     * stands in for it, as a FAILED self-test (HMX off from now on), with the lock's and the power-up's codes kept.
     */
    @Test
    fun aFailedHmxLockIsAFailedSelfTest() {
        val kv = BackendProcess.engineNpuLine("   901.2ms [ ERROR ] [dit] util.cpp:631  - ggml-hex: HTP0 HMX lock failed: 0x0000000e (HMX power rc 0xfffffffd)")!!
        assertEquals("hmx", kv.first)
        assertEquals("HMX self-test FAILED (HMX lock failed: 0x0000000e (HMX power rc 0xfffffffd))", kv.second)
        assertTrue(DeviceProbe.hmxSelfTestFailed(kv.second))
    }

    /**
     * ⭐ GitHub #104: a dead NPU process or a refused batch, in dit/105's words, is the trial's end; the 1.6.307 log's own
     * lines (the engine waiting) are not, nor is a healthy launch.
     */
    @Test
    fun aDeadNpuProcessIsSeenInTheLaunchLog() {
        assertTrue(BackendProcess.npuProcessFailed(listOf("[ ERROR ] [dit] util.cpp:631  - ggml-hex: HTP0 the NPU process stopped (dspqueue error 0x00000068): no reply will come")))
        assertTrue(BackendProcess.npuProcessFailed(listOf("[ ERROR ] [dit] util.cpp:631  - ggml-hex: HTP0 dspcall : dsp-rsp MMAP-FAILED")))
        assertTrue(BackendProcess.npuProcessFailed(listOf("[ ERROR ] [dit] util.cpp:631  - ggml-hex: HTP0 dspcall : dsp-rsp VTCM-ACQUIRE-FAILED")))
        assertFalse(BackendProcess.npuProcessFailed(listOf(
            "  2785.9ms [  INFO ] [dit] ggml_runner.cpp:946  - qwen3 executing segment 1/1: graph",
            "  2784.5ms [  INFO ] [dit] util.cpp:628  - ggml-hex: rpcmem_alloc2 not found, falling back to rpcmem_alloc",
        )))
    }

    /**
     * ⭐ The user's call (2026-10-19): a WRONG or FAILED self-test turns HMX off on this phone; ok and "skipped"
     * (a launch with HMX already off) do not. The two SM8735 reports' line is the first case.
     */
    @Test
    fun aFailedSelfTestTurnsHmxOff() {
        assertTrue(DeviceProbe.hmxSelfTestFailed("HMX self-test WRONG (zeros), rel-err 1.0000, out/ref 0.000, max-err 22"))
        assertTrue(DeviceProbe.hmxSelfTestFailed("HMX self-test WRONG, rel-err 0.4100"))
        assertTrue(DeviceProbe.hmxSelfTestFailed("HMX self-test FAILED"))
        assertFalse(DeviceProbe.hmxSelfTestFailed("HMX self-test ok, rel-err 0.0003"))
        assertFalse(DeviceProbe.hmxSelfTestFailed("HMX self-test skipped (HMX off)"))
    }
}
