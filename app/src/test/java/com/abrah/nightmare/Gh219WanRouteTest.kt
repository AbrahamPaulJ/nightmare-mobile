package com.abrah.nightmare

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐⭐ GitHub #219 (2026-12-24): a Snapdragon 7 Gen 4 (SM7750, HTP v73 measured, 4 MB of VTCM) whose fp16 HMX self-test says
 * WRONG ([DeviceProbe.hmxBad]) made Wan 2.2 Turbo clips of one flat colour on 1.6.483: Wan launched on the fp16 HMX the app
 * knew was broken (`notes/gh219-7gen4-black-video-2026-12-24.md` §3). The owner's call: the 8s chips' 8-bit route, refused in
 * one sentence when the 8-bit self-test fails too. ⭐ Since 2026-12-24 that chip is known by name ([DeviceProbe.DIT_FP16_WRONG_SOCS]) and
 * takes the route from its first launch; the learned verdict stays for a chip no list names. ⚠ Every other chip's environment stays as it was: pinned here row by row.
 */
class Gh219WanRouteTest {

    private val gib8 = 8L shl 30
    private val sm7750 = DeviceProbe.Caps(arch = 73, vtcmMb = 4, measured = true, soc = "SM7750", ramBytes = gib8)
    private val two = listOf(ModelCatalog.WAN22, ModelCatalog.WAN22_FUN)

    /** The 8s chips' Wan launch: INT8 alone, Wan's Q4_1 weights on it, the TAE decode on the INT8 NPU ([BackendProcess.int8Decode]). */
    private val i8Wan = mapOf(BackendProcess.W8A8_KEY to "1", BackendProcess.I8ONLY_KEY to "1", BackendProcess.W8A8_Q4_1_KEY to "1")

    /** The 8 Gen 2's experimental Wan launch: INT8 products beside a right fp16 HMX. */
    private val v73Wan = mapOf(BackendProcess.W8A8_KEY to "1", BackendProcess.W8A8_Q4_1_KEY to "1")

    @After
    fun reset() {
        DeviceProbe.hmxBadForTest(false)
        DeviceProbe.hmxI8BadForTest(false)
    }

    /** ⭐ The note's test (A): empty at 1b4d5e92 (the bug), the 8s chips' INT8 set after the fix. */
    @Test
    fun aSnapdragon7Gen4WhoseFp16FailedRunsWanOnTheInt8Route() {
        DeviceProbe.hmxBadForTest(true)
        for (wan in two) {
            val what = "${wan.id} on an SM7750, fp16 WRONG"
            assertTrue(what, wan.int8VideoOn(sm7750))
            assertTrue(what, wan.noHmxOn(sm7750))
            assertTrue(what, wan.i8HmxOn(sm7750))
            assertFalse(what, wan.chipBlocked(sm7750))
            assertTrue(what, wan.buildFor(sm7750) != null)
            assertEquals(what, i8Wan, BackendProcess.hmxEnv(wan, sm7750))
            assertTrue("$what: the TAE decodes on the INT8 NPU, not fp16", BackendProcess.int8Decode(wan, sm7750))
            // ⭐ The run label reads "NPU INT8" (the report said "NPU": fp16 HMX).
            val where = BackendProcess.routeWhere(wan, false, sm7750)
            assertEquals(what, "NPU, INT8 HMX", where)
            assertEquals(what, "NPU INT8", BackendProcess.launchedMode(where, BackendProcess.hmxEnv(wan, sm7750)))
            // ⭐ The 8s chips' route, so their limits and note: no 832x480 cap, not the 8 Gen 2's experimental line.
            assertFalse(what, wan.v73ExperimentalOn(sm7750))
            assertFalse(what, wan.v73VideoInt8(sm7750))
        }
        assertEquals(com.abrah.nightmare.npu.WanVideoNode.TURBO, com.abrah.nightmare.npu.WanVideoNode.turboOn(sm7750))
    }

    /** ⭐ The mirror: the 8-bit self-test failed too. Wan is refused ([ModelSpec.int8VideoBlocked]), never launched on fp16. */
    @Test
    fun aSnapdragon7Gen4WhoseInt8FailedTooIsRefusedWan() {
        DeviceProbe.hmxBadForTest(true)
        DeviceProbe.hmxI8BadForTest(true)
        for (wan in two) {
            val what = "${wan.id} on an SM7750, both self-tests failed"
            assertTrue(what, wan.int8VideoOn(sm7750))
            assertTrue(what, wan.int8VideoBlocked(sm7750))
            assertTrue(what, wan.chipBlocked(sm7750))
            assertNull(what, wan.buildFor(sm7750))
        }
        // ⚠ The control: Z-Image still runs there, with HMX off.
        val zit = ModelCatalog.byId("z_image_turbo")!!
        assertFalse(zit.chipBlocked(sm7750))
        assertEquals(mapOf(BackendProcess.NO_HMX_KEY to "0", "NM_DIT_BACKEND" to BlankDiagnosis.CPU_VAE), BackendProcess.hmxEnv(zit, sm7750))
    }

    /**
     * ⭐ A fresh install on an SM7750: before the probe measures it, the v68 floor (no Wan); measured, the INT8 route at once, with
     * no verdict learned. ⚠ Until 2026-12-24 this pinned the 8 Gen 2's route (W8A8 beside fp16, 832x480) for the first launch,
     * which had to fail its self-test first; two real phones read WRONG (#58, #219), so there is nothing to try.
     */
    @Test
    fun aFreshSnapdragon7Gen4StartsOnTheInt8Route() {
        val floor = DeviceProbe.Caps(arch = DeviceProbe.FLOOR_ARCH, vtcmMb = DeviceProbe.FLOOR_VTCM_MB, measured = false, soc = "SM7750", ramBytes = gib8)
        for (wan in two) assertNull("${wan.id} before the measurement", wan.buildFor(floor))
        for (wan in two) {
            assertFalse(wan.id, wan.v73ExperimentalOn(sm7750))
            assertTrue(wan.id, wan.int8VideoOn(sm7750))
            assertTrue(wan.id, wan.buildFor(sm7750) != null)
            assertEquals(wan.id, i8Wan, BackendProcess.hmxEnv(wan, sm7750))
        }
        assertEquals(com.abrah.nightmare.npu.WanVideoNode.TURBO, com.abrah.nightmare.npu.WanVideoNode.turboOn(sm7750))
        // ⭐ A verdict learned by an older version changes nothing: the same launch.
        DeviceProbe.hmxBadForTest(true)
        assertEquals(i8Wan, BackendProcess.hmxEnv(ModelCatalog.WAN22, sm7750))
    }

    /** ⭐ A v73 chip NO list names still starts on the 8 Gen 2's route and is moved by its own WRONG self-test (SM7999 is made up). */
    @Test
    fun anUnlistedV73ChipStartsOnTheV73RouteAndMovesOnTheVerdict() {
        val unlisted = sm7750.copy(soc = "SM7999")
        for (wan in two) {
            assertTrue(wan.id, wan.v73ExperimentalOn(unlisted))
            assertEquals(wan.id, v73Wan, BackendProcess.hmxEnv(wan, unlisted))
        }
        assertEquals(com.abrah.nightmare.npu.WanVideoNode.TURBO_V73, com.abrah.nightmare.npu.WanVideoNode.turboOn(unlisted))
        val before = BackendProcess.hmxEnv(ModelCatalog.WAN22, unlisted)
        DeviceProbe.hmxBadForTest(true)
        val after = BackendProcess.hmxEnv(ModelCatalog.WAN22, unlisted)
        assertEquals(i8Wan, after)
        assertTrue("the relaunch changes the route", before != after)
    }

    /**
     * ⭐ The owner's call reaches every v73-v81 chip whose fp16 self-test failed, the 8 Gen 2 and 8 Gen 3 included: the 8s route.
     * ⚠ This replaced `NoHmxChipTest.wanKeepsItsRouteOnAnotherChipWhoseSelfTestFailed`, which pinned the fp16 launch (REG-4).
     */
    @Test
    fun everyV73ToV81ChipWhoseFp16FailedTakesTheInt8Route() {
        DeviceProbe.hmxBadForTest(true)
        for ((arch, soc) in listOf(73 to "SM8550", 73 to "SM7675", 75 to "SM8650", 79 to "SM8750", 81 to "SM8850")) {
            val c = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc, ramBytes = 12L shl 30)
            for (wan in two) {
                val what = "${wan.id} on $soc, fp16 failed"
                assertTrue(what, wan.int8VideoOn(c))
                assertFalse(what, wan.chipBlocked(c))
                assertEquals(what, i8Wan, BackendProcess.hmxEnv(wan, c))
                assertEquals(what, "NPU, INT8 HMX", BackendProcess.routeWhere(wan, false, c))
            }
            DeviceProbe.hmxI8BadForTest(true)
            for (wan in two) assertTrue("${wan.id} on $soc, both failed", wan.chipBlocked(c))
            DeviceProbe.hmxI8BadForTest(false)
        }
    }

    /**
     * ⚠⚠ Must stay exactly as they were: one row per chip and state, the Wan 2.2 Turbo environment and its label. The 8s chips
     * (with and without a learned verdict: real ones learn WRONG), the 8 Gen 2 and 7+ Gen 3 while their fp16 passes (INT8 failed
     * or not), and the v75 / v79 phones whose self-test passes. See also `NoHmxChipTest` and `DitRouteTest` for the same chips.
     */
    @Test
    fun theChipsThatWereRightKeepTheirEnvironment() {
        data class Row(val what: String, val caps: DeviceProbe.Caps, val hmxBad: Boolean, val i8Bad: Boolean, val env: Map<String, String>, val where: String)
        fun chip(arch: Int, soc: String, vtcm: Int = 8) = DeviceProbe.Caps(arch = arch, vtcmMb = vtcm, measured = true, soc = soc, ramBytes = 12L shl 30)
        val rows = listOf(
            Row("8s Gen 3", chip(73, "SM8635"), false, false, i8Wan, "NPU, INT8 HMX"),
            Row("8s Gen 3, fp16 learned WRONG", chip(73, "SM8635"), true, false, i8Wan, "NPU, INT8 HMX"),
            Row("8s Gen 4", chip(73, "SM8735"), false, false, i8Wan, "NPU, INT8 HMX"),
            Row("8s Gen 4, fp16 learned WRONG", chip(73, "SM8735"), true, false, i8Wan, "NPU, INT8 HMX"),
            Row("8 Gen 2, fp16 right", chip(73, "SM8550"), false, false, v73Wan, "NPU, INT8 HMX"),
            Row("8 Gen 2, fp16 right, INT8 failed", chip(73, "SM8550"), false, true, emptyMap(), "NPU"),
            // ⚠ In [DeviceProbe.NO_FP16_SOCS] since 2026-12-24, for QNN contexts: its Wan launch is its self-test's to change.
            Row("7+ Gen 3, no verdict, 2 MB", chip(73, "SM7675", 2), false, false, v73Wan, "NPU, INT8 HMX"),
            Row("7+ Gen 3, fp16 learned WRONG", chip(73, "SM7675", 2), true, false, i8Wan, "NPU, INT8 HMX"),
            Row("8 Gen 3, fp16 right", chip(75, "SM8650"), false, false, emptyMap(), "NPU"),
            // ⭐ INT8 under Auto since 2026-12-25 ([DitRoute.autoInt8]), and 16-bit again once its self-test fails.
            Row("8 Elite, fp16 right", chip(79, "SM8750"), false, false, mapOf(BackendProcess.W8A8_KEY to "1", BackendProcess.W8A8_Q4_1_KEY to "1"), "NPU, INT8 HMX"),
            Row("8 Elite, fp16 right, INT8 failed", chip(79, "SM8750"), false, true, emptyMap(), "NPU"),
        )
        for (r in rows) {
            DeviceProbe.hmxBadForTest(r.hmxBad)
            DeviceProbe.hmxI8BadForTest(r.i8Bad)
            assertEquals(r.what, r.env, BackendProcess.hmxEnv(ModelCatalog.WAN22, r.caps))
            assertEquals(r.what, r.where, BackendProcess.routeWhere(ModelCatalog.WAN22, false, r.caps))
            assertFalse(r.what, ModelCatalog.WAN22.chipBlocked(r.caps))
        }
        DeviceProbe.hmxBadForTest(false)
        DeviceProbe.hmxI8BadForTest(false)
        // ⭐ The 8 Gen 2's 832x480 cap while its fp16 passes; the 8s chips keep the full size.
        assertEquals(com.abrah.nightmare.npu.WanVideoNode.TURBO_V73, com.abrah.nightmare.npu.WanVideoNode.turboOn(chip(73, "SM8550")))
        assertEquals(com.abrah.nightmare.npu.WanVideoNode.TURBO, com.abrah.nightmare.npu.WanVideoNode.turboOn(chip(73, "SM8635")))
    }

    /**
     * ⭐ The owner's call 2: Wan 2.2 14B (text and picture), NSFW Wan 1.3B, MiniMax H3 and H3 Reference have no INT8 route proven on
     * the 8s chips (all are v75 and up, never offered there), so on a phone whose fp16 failed they are refused in one sentence
     * ([ModelSpec.videoFp16Blocked]), not launched on that fp16. ⚠ Only where the arch runs them; a passing phone keeps them.
     */
    @Test
    fun theBiggerVideoModelsAreRefusedWhereFp16Failed() {
        val bigger = listOf(ModelCatalog.WAN22_A14B, ModelCatalog.WAN22_A14B_I2V, ModelCatalog.WAN21_NSFW13, ModelCatalog.MINIMAX_H3, ModelCatalog.MINIMAX_H3_REF)
        for (spec in bigger) assertFalse("${spec.id} has no INT8 route", spec.id in ModelCatalog.INT8_VIDEO_IDS)
        val gen3 = DeviceProbe.Caps(arch = 75, vtcmMb = 8, measured = true, soc = "SM8650", ramBytes = 16L shl 30)
        val elite = DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 16L shl 30)
        val gen5 = DeviceProbe.Caps(arch = 81, vtcmMb = 8, measured = true, soc = "SM8850", ramBytes = 16L shl 30)
        // ⚠ The controls first: a passing phone keeps every one its arch runs.
        for (c in listOf(gen3, elite, gen5)) for (spec in bigger) assertFalse("${spec.id} on ${c.soc}, fp16 right", spec.videoFp16Blocked(c))
        for (spec in bigger) assertTrue("${spec.id} on the 8 Elite, fp16 right", spec.buildFor(elite) != null)
        DeviceProbe.hmxBadForTest(true)
        for (c in listOf(gen3, elite, gen5)) for (spec in bigger) {
            val what = "${spec.id} on ${c.soc}, fp16 failed"
            val archRuns = spec.builds.any { c.supportsArch(it.minArch) }
            assertEquals(what, archRuns, spec.videoFp16Blocked(c))
            assertEquals(what, archRuns, spec.chipBlocked(c))
            assertNull(what, spec.buildFor(c))
            assertFalse(what, spec.noHmxOn(c))
        }
        // ⭐ The 14B for pictures and H3 run on v75: refused there; the T2V 14B and the 1.3B start at v79, so v75 keeps its arch reason.
        assertTrue(ModelCatalog.WAN22_A14B_I2V.videoFp16Blocked(gen3))
        assertTrue(ModelCatalog.MINIMAX_H3.videoFp16Blocked(gen3))
        assertFalse(ModelCatalog.WAN21_NSFW13.videoFp16Blocked(gen3))
        // ⚠ The 5B keeps its 8-bit route there ([aSnapdragon7Gen4WhoseFp16FailedRunsWanOnTheInt8Route]): not this block.
        for (wan in two) for (c in listOf(sm7750, gen3, elite, gen5)) assertFalse("${wan.id} on ${c.soc}", wan.videoFp16Blocked(c))
        // ⚠ The 8s chips are untouched (none of these is offered on v73), and so is the 8 Gen 1's HexAnima Wan (v69).
        for (soc in listOf("SM8635", "SM8735", "SM7635", "SM7675", "SM7750")) for (spec in bigger + two) {
            assertFalse("${spec.id} on $soc", spec.videoFp16Blocked(DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = soc)))
        }
        val gen1 = DeviceProbe.Caps(arch = 69, vtcmMb = 8, measured = true, soc = "SM8450", ramBytes = 12L shl 30)
        for (spec in bigger + two) assertFalse("${spec.id} on an 8 Gen 1", spec.videoFp16Blocked(gen1))
    }

    /**
     * ⚠ The picture models are untouched: their HMX route reads [DeviceProbe.Caps.ditNoHmx] and [ModelSpec.noHmxOn] as before,
     * whatever the chip or verdict. This repeats the pre-fix rule for every non-video DiT model.
     */
    @Test
    fun noPictureModelChangesRoute() {
        val chips = listOf(sm7750, sm7750.copy(soc = "SM8550", vtcmMb = 8), sm7750.copy(soc = "SM8635"), sm7750.copy(arch = 75, soc = "SM8650"), sm7750.copy(arch = 79, soc = "SM8750"))
        for (bad in listOf(false, true)) {
            DeviceProbe.hmxBadForTest(bad)
            for (spec in ModelCatalog.all.filter { it.isDit && it.family != Family.WAN }) for (c in chips) {
                val what = "${spec.id} on ${c.soc}, fp16 failed: $bad"
                assertEquals(what, spec.family != Family.IRIS && c.ditNoHmx, spec.noHmxOn(c))
                assertEquals(what, (spec.family == Family.IRIS && c.ditNoHmx) || spec.noEngineFor(c), spec.chipBlocked(c))
            }
        }
    }
}
