package com.abrah.nightmare

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐⭐ GitHub #219, fixes (c) and (d) (`notes/gh219-7gen4-black-video-2026-12-24.md` §3): a WRONG fp16 self-test on a launch that
 * computes on fp16 HMX stops the render even when the verdict was known, and a relaunch after a failed self-test happens only
 * when the route really changes, with words that say what it changes to ([afterSelfTest], [relaunchWords], [BackendProcess.hmxRoute]).
 */
class Gh219SelfTestTest {

    private val sm7750 = DeviceProbe.Caps(arch = 73, vtcmMb = 4, measured = true, soc = "SM7750", ramBytes = 8L shl 30)
    /** A v73 chip no list names (made up): it learns its verdict from its own self-test. */
    private val unlisted = sm7750.copy(soc = "SM7999")
    private val sm8550 = DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = "SM8550", ramBytes = 12L shl 30)
    private val sm8635 = DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = "SM8635", ramBytes = 12L shl 30)

    @After
    fun reset() {
        DeviceProbe.hmxBadForTest(false)
        DeviceProbe.hmxI8BadForTest(false)
    }

    private fun line(verdict: String) =
        BackendProcess.engineNpuLine("   830.0ms [  INFO ] [dit] util.cpp:628  - ggml-hex: HTP0 HMX self-test: $verdict")!!

    /** ⭐ (c): the WRONG line counts on every ordinary launch, learned before or not; "skipped" and Diagnose's legs do not. */
    @Test
    fun aWrongFp16LineIsSeenOnAnOrdinaryLaunchOnly() {
        assertTrue(BackendProcess.fp16Wrong(line("WRONG (zeros), rel-err 1.0000, out/ref 0.000, max-err 41.2"), diagnosing = false))
        assertTrue(BackendProcess.fp16Wrong(line("FAILED"), diagnosing = false))
        assertFalse("Diagnose runs HMX on a bad phone on purpose", BackendProcess.fp16Wrong(line("WRONG (zeros), rel-err 1.0000"), diagnosing = true))
        assertFalse(BackendProcess.fp16Wrong(line("ok, rel-err 0.0003"), diagnosing = false))
        assertFalse("the 8s chips' INT8 launch", BackendProcess.fp16Wrong(line("skipped (HMX_I8ONLY)"), diagnosing = false))
        assertFalse(BackendProcess.fp16Wrong(line("skipped (HMX off)"), diagnosing = false))
        assertFalse("the int8 test is its own key", BackendProcess.fp16Wrong("hmx8" to "HMX int8 self-test WRONG, rel-err 0.4100", diagnosing = false))
        // ⭐ GitHub #105's lock failure is a FAILED self-test.
        val lock = BackendProcess.engineNpuLine("   901.2ms [ ERROR ] [dit] util.cpp:631  - ggml-hex: HTP0 HMX lock failed: 0x0000000e (HMX power rc 0xfffffffd)")!!
        assertTrue(BackendProcess.fp16Wrong(lock, diagnosing = false))
    }

    /**
     * ⭐ A v73 chip no list names: its first Wan launch is the 8 Gen 2's (W8A8 beside fp16), its self-test says WRONG, and the next launch is
     * the 8s chips' INT8 route: a relaunch, said as such. If the int8 test fails there too, the next launch is refused in its own
     * sentence. ⚠ Never the flat clip: neither step can carry on with the launch that read WRONG. ⚠ This was the SM7750's own path
     * until 2026-12-24, when it got its name in [DeviceProbe.DIT_FP16_WRONG_SOCS] ([aFreshSnapdragon7Gen4NeedsNoRelaunch]).
     */
    @Test
    fun aFreshUnlistedV73ChipRelaunchesOnInt8ThenIsRefusedIfThatFailsToo() {
        val first = BackendProcess.hmxRoute(ModelCatalog.WAN22, unlisted, gpu = false)
        assertEquals("${BackendProcess.W8A8_KEY}=1,${BackendProcess.W8A8_Q4_1_KEY}=1", first)
        DeviceProbe.hmxBadForTest(true)
        val second = BackendProcess.hmxRoute(ModelCatalog.WAN22, unlisted, gpu = false)
        assertEquals(AfterSelfTest.RELAUNCH, afterSelfTest(learned = true, fp16Wrong = true, before = first, now = second))
        val words = relaunchWords(second)
        assertTrue(words, "8-bit mode" in words)
        assertFalse(words, "without it" in words)
        // ⭐ The relaunch's own self-tests: fp16 "skipped", int8 ok: it renders.
        assertEquals(AfterSelfTest.KEEP, afterSelfTest(learned = false, fp16Wrong = false, before = second, now = second))
        // ⭐ ...or int8 WRONG: Wan is refused ([ModelSpec.int8VideoBlocked]).
        DeviceProbe.hmxI8BadForTest(true)
        val third = BackendProcess.hmxRoute(ModelCatalog.WAN22, unlisted, gpu = false)
        assertEquals(BackendProcess.ROUTE_BLOCKED, third)
        assertEquals(AfterSelfTest.REFUSED, afterSelfTest(learned = true, fp16Wrong = false, before = second, now = third))
    }

    /** ⭐ The fresh SM7750 starts on the INT8 route: its fp16 test is skipped, so nothing relaunches; an int8 WRONG refuses Wan. */
    @Test
    fun aFreshSnapdragon7Gen4NeedsNoRelaunch() {
        val first = BackendProcess.hmxRoute(ModelCatalog.WAN22, sm7750, gpu = false)!!
        assertTrue(first, "${BackendProcess.I8ONLY_KEY}=1" in first)
        assertFalse(BackendProcess.fp16Wrong(line("skipped (HMX_I8ONLY)"), diagnosing = false))
        assertEquals(AfterSelfTest.KEEP, afterSelfTest(learned = false, fp16Wrong = false, before = first, now = first))
        DeviceProbe.hmxI8BadForTest(true)
        val next = BackendProcess.hmxRoute(ModelCatalog.WAN22, sm7750, gpu = false)
        assertEquals(AfterSelfTest.REFUSED, afterSelfTest(learned = true, fp16Wrong = false, before = first, now = next))
    }

    /** ⭐ (c): the verdict was known, the launch still computed on fp16 HMX, and the next one would too: stop, never render. */
    @Test
    fun aWrongFp16TestOnTheSameRouteStopsTheRender() {
        assertEquals(AfterSelfTest.STOP, afterSelfTest(learned = false, fp16Wrong = true, before = "", now = ""))
        assertEquals(AfterSelfTest.STOP, afterSelfTest(learned = true, fp16Wrong = true, before = "", now = ""))
        // ⭐ ...but a known verdict with another route now (the app moved the model since): relaunch on it.
        val i8 = BackendProcess.hmxRoute(ModelCatalog.WAN22, sm8635, gpu = false)!!
        assertEquals(AfterSelfTest.RELAUNCH, afterSelfTest(learned = false, fp16Wrong = true, before = "", now = i8))
    }

    /** ⭐ (d): a verdict that changes nothing for the next launch relaunches nothing (the old code started the same launch again). */
    @Test
    fun aRelaunchOnlyWhenTheRouteChanges() {
        val r = "${BackendProcess.W8A8_KEY}=1"
        assertEquals(AfterSelfTest.KEEP, afterSelfTest(learned = true, fp16Wrong = false, before = r, now = r))
        assertEquals(AfterSelfTest.KEEP, afterSelfTest(learned = false, fp16Wrong = false, before = r, now = ""))
        assertEquals(AfterSelfTest.RELAUNCH, afterSelfTest(learned = true, fp16Wrong = false, before = r, now = ""))
        // ⚠ Diagnose (no route of its own): a new verdict relaunches as it always did, with words that claim nothing.
        assertEquals(AfterSelfTest.RELAUNCH, afterSelfTest(learned = true, fp16Wrong = false, before = null, now = ""))
        assertEquals("this phone's NPU matrix unit (HMX) failed its self-test. Starting again", relaunchWords(null))
    }

    /**
     * ⭐ (d): "Starting again without it: slower, but right" only where the next launch turns the matrix unit off. A picture model on
     * an 8 Gen 2 that learns WRONG goes to the 8-bit mode, not to HMX off: the old line said "without it" there.
     */
    @Test
    fun theRelaunchSaysWhatItReallyChangesTo() {
        val zit = ModelCatalog.byId("z_image_turbo")!!
        val before = BackendProcess.hmxRoute(zit, sm8550, gpu = false)
        assertEquals("", before)
        DeviceProbe.hmxBadForTest(true)
        val after = BackendProcess.hmxRoute(zit, sm8550, gpu = false)!!
        assertEquals(AfterSelfTest.RELAUNCH, afterSelfTest(learned = true, fp16Wrong = true, before = before, now = after))
        assertTrue(relaunchWords(after), "8-bit mode" in relaunchWords(after))
        DeviceProbe.hmxI8BadForTest(true)
        val off = BackendProcess.hmxRoute(zit, sm8550, gpu = false)!!
        assertEquals("${BackendProcess.NO_HMX_KEY}=0" in off, true)
        assertTrue(relaunchWords(off), "without it: slower, but right" in relaunchWords(off))
        assertTrue("on the GPU" in relaunchWords(BackendProcess.ROUTE_GPU))
        assertTrue("16-bit mode" in relaunchWords(""))
        // ⚠ The serving check's line makes no claim about the route either.
        assertFalse("without it" in unfit(hmxFailed = true, i8Stale = false)!!)
    }

    /**
     * ⚠ A GPU launch sends the NPU half too ([BackendProcess.hmxEnv]), so a new fp16 verdict there changes its route and relaunches
     * (before 1.6.485 it did as well), never "the same route, stop". Its words name what changes on the NPU, not "on the GPU" again.
     */
    @Test
    fun aGpuLaunchThatLearnsAVerdictRelaunchesAndIsNotStopped() {
        val zit = ModelCatalog.byId("z_image_turbo")!!
        val before = BackendProcess.hmxRoute(zit, sm8550, gpu = true)!!
        assertEquals(BackendProcess.ROUTE_GPU, before)
        DeviceProbe.hmxBadForTest(true)
        val now = BackendProcess.hmxRoute(zit, sm8550, gpu = true)!!
        assertTrue(now, now.startsWith(BackendProcess.ROUTE_GPU + ";"))
        assertEquals(AfterSelfTest.RELAUNCH, afterSelfTest(learned = true, fp16Wrong = true, before = before, now = now))
        val words = relaunchWords(now, before)
        assertFalse(words, "on the GPU" in words)
        assertTrue(words, "8-bit mode" in words)
        // ⭐ A move from the NPU to the GPU says so.
        assertTrue("on the GPU" in relaunchWords(now, ""))
    }

    /** ⚠ A launch that is not a DiT one has no route: nothing to compare, and its self-test lines never come. */
    @Test
    fun onlyDitLaunchesHaveARoute() {
        assertEquals(null, BackendProcess.hmxRoute(null, sm8550, gpu = false))
        val sd = ModelCatalog.all.first { !it.isDit }
        assertEquals(null, BackendProcess.hmxRoute(sd, sm8550, gpu = false))
        assertEquals(BackendProcess.ROUTE_GPU, BackendProcess.hmxRoute(ModelCatalog.byId("flux2_klein_4b")!!, sm8550, gpu = true))
    }
}
