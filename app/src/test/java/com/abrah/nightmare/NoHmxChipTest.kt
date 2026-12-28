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
        // ⭐ 2026-12-24: the 7 Gen 4, whose fp16 HMX read WRONG on two real phones (GitHub #58, #219).
        assertTrue(caps("SM7750").ditNoHmx)
        // ⚠ Two lists: Qualcomm's compiler refuses QNN fp16 for these two as well, but no self-test of ours has said WRONG on one.
        for (soc in listOf("SM7635", "SM7675")) {
            assertTrue(soc, caps(soc).noNpuFp16)
            assertFalse("$soc: its own self-test decides", caps(soc).ditNoHmx)
        }
        assertTrue("one route per chip", DeviceProbe.V73_FP16_SOCS.keys.none { it in DeviceProbe.DIT_NO_HMX_SOCS })
        assertTrue("wrong in the DiT engine is never right in a context", DeviceProbe.NO_FP16_SOCS.keys.containsAll(DeviceProbe.DIT_FP16_WRONG_SOCS.keys))
        for ((soc, name) in listOf("SM7635" to "7s Gen 3", "SM7675" to "7+ Gen 3", "SM7750" to "7 Gen 4", "SM8450" to "8 Gen 1", "SM7999" to "SM7999"))
            assertEquals(name, DeviceProbe.chipName(soc))
        // ⚠ The control: the 8 Gen 2 runs the same v73 skel clean.
        assertFalse(caps("SM8550").ditNoHmx)
        val zit = ModelCatalog.byId("z_image_turbo")!!
        assertTrue(zit.noHmxOn(caps("SM8735")))
        assertFalse(zit.noHmxOn(caps("SM8550")))
    }

    @Test
    fun irisKeepsHmxButIsOfferedTheTest() {
        // ⚠ Iris ABORTS with HMX off (BF16 rows, `dsp-rsp NO-SUPPORT`): it keeps HMX, and gets the test.
        val iris = ModelCatalog.byId("iris_3b_turbo")!!
        assertFalse(iris.noHmxOn(caps("SM8735")))
        assertTrue(iris.npuTestOn(caps("SM8735")))
        assertFalse(iris.npuTestOn(caps("SM8550")))
    }

    /**
     * ⭐ Wan 2.2 Turbo and Fun Control on the 8s chips since 1.6.471 (engine `wan212`): INT8 alone, decode on the NPU. The controls
     * stay as they were: the 8 Gen 1 has its own runner for Turbo alone ([HexWanTest]), the 8 Gen 3 on fp16, the other video models not offered on an 8s.
     */
    @Test
    fun wanRunsOnTheTwoSChipsOnInt8Alone() {
        for (wan in listOf(ModelCatalog.WAN22, ModelCatalog.WAN22_FUN)) for (soc in listOf("SM8735", "SM8635")) {
            val what = "${wan.id} on $soc"
            assertTrue(what, wan.buildFor(caps(soc)) != null)
            assertTrue(what, wan.i8HmxOn(caps(soc)))
            // ⚠ A real 8s Gen 3 has under 8 MB of VTCM: measured down to 2, so no floor of its own.
            assertTrue(what, wan.buildFor(DeviceProbe.Caps(arch = 73, vtcmMb = ModelCatalog.DIT_V73_MIN_VTCM_MB, measured = true, soc = soc)) != null)
            assertEquals(what, "NPU, INT8 HMX", BackendProcess.routeWhere(wan, false, caps(soc)))
        }
        fun chip(arch: Int, soc: String) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)
        assertNull("Fun Control has no runner there", ModelCatalog.WAN22_FUN.buildFor(chip(69, "SM8450")))
        for ((arch, soc) in listOf(69 to "SM8450")) {
            assertFalse("$soc says its arch, not that a check failed", ModelCatalog.WAN22_FUN.chipBlocked(chip(arch, soc)))
            assertFalse(soc, ModelCatalog.WAN22.noHmxOn(chip(arch, soc)))
        }
        for ((arch, soc) in listOf(75 to "SM8650", 79 to "SM8750")) {
            assertTrue(soc, ModelCatalog.WAN22.buildFor(chip(arch, soc)) != null)
            // ⭐ The 8 Elite's Auto is INT8 beside a right fp16 unit since 2026-12-25; no block of fp16 there ([DitRoute.autoInt8]).
            val int8 = mapOf(BackendProcess.W8A8_KEY to "1", BackendProcess.W8A8_Q4_1_KEY to "1")
            assertEquals(soc, if (arch == 79) int8 else emptyMap(), BackendProcess.hmxEnv(ModelCatalog.WAN22, chip(arch, soc)))
        }
        for (other in ModelCatalog.video - ModelCatalog.WAN22 - ModelCatalog.WAN22_FUN) {
            assertNull(other.id, other.buildFor(caps("SM8735")))
            assertFalse(other.id, other.noHmxOn(caps("SM8735")))
        }
    }

    /**
     * ⭐ The 8 Gen 2 and 7+ Gen 3 share v73 with the 8s chips, but no self-test has called their fp16 wrong: Wan 2.2 Turbo and Fun Control run INT8
     * products beside it, and plain fp16 (no block) when the INT8 self-test failed, with their own plain line. ⚠ The 14B, NSFW 1.3B and H3 stay closed on all of them.
     * ⚠ The 7 Gen 4 is with the 8s chips since 2026-12-24 ([DeviceProbe.DIT_FP16_WRONG_SOCS]).
     */
    @Test
    fun wanRunsOnThe8Gen2AsOnThe8Gen3AndNotAsOnAnSChip() {
        val two = listOf(ModelCatalog.WAN22, ModelCatalog.WAN22_FUN)
        try {
            for (i8Bad in listOf(false, true)) {
                DeviceProbe.hmxI8BadForTest(i8Bad)
                for (soc in listOf("SM8550", "SM8550P", "QCS8550", "QCM8550", "SM7675")) for (vtcm in listOf(8, ModelCatalog.DIT_V73_MIN_VTCM_MB)) {
                    val c = DeviceProbe.Caps(arch = 73, vtcmMb = vtcm, measured = true, soc = soc)
                    for (wan in two) {
                        val what = "${wan.id} on $soc, $vtcm MB, INT8 failed: $i8Bad"
                        assertTrue(what, wan.buildFor(c) != null)
                        assertTrue(what, wan.v73ExperimentalOn(c))
                        assertFalse(what, wan.int8VideoOn(c))
                        assertFalse(what, wan.chipBlocked(c))
                        assertFalse(what, wan.noHmxOn(c))
                        val int8 = mapOf(BackendProcess.W8A8_KEY to "1", BackendProcess.W8A8_Q4_1_KEY to "1")
                        assertEquals(what, if (i8Bad) emptyMap() else int8, BackendProcess.hmxEnv(wan, c))
                        assertEquals(what, if (i8Bad) "NPU" else "NPU, INT8 HMX", BackendProcess.routeWhere(wan, false, c))
                    }
                    for (other in ModelCatalog.video - two.toSet()) {
                        assertNull("${other.id} on $soc", other.buildFor(c))
                        assertFalse("${other.id} on $soc", other.v73ExperimentalOn(c))
                    }
                }
                // ⚠ The control: the same failed self-test does block the chips whose fp16 is wrong.
                for (soc in listOf("SM8635", "SM8735", "SM7750")) for (wan in two) {
                    assertEquals("${wan.id} on $soc", i8Bad, wan.chipBlocked(caps(soc)))
                    assertFalse("${wan.id} on $soc", wan.v73ExperimentalOn(caps(soc)))
                }
            }
        } finally {
            DeviceProbe.hmxI8BadForTest(false)
        }
        val gen3 = DeviceProbe.Caps(arch = 75, vtcmMb = 8, measured = true, soc = "SM8650")
        for (wan in two) assertFalse("not experimental by this line on the 8 Gen 3", wan.v73ExperimentalOn(gen3))
    }

    /** ⭐ 1280x704 left under 3 GB free on the S25 held to v73: 832x480 is the most there. ⚠ The chips on INT8 alone and the 8 Gen 3 keep the full size. */
    @Test
    fun wanStopsAt832x480OnThe8Gen2() {
        val node = com.abrah.nightmare.npu.WanVideoNode
        fun most(arch: Int, soc: String) = node.turboOn(DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)).maxArea
        for (soc in listOf("SM8550", "SM7675")) assertEquals(soc, 832 * 480, most(73, soc))
        for ((arch, soc) in listOf(73 to "SM8635", 73 to "SM8735", 73 to "SM7750", 75 to "SM8650", 79 to "SM8750")) assertEquals(soc, node.TURBO.maxArea, most(arch, soc))
        assertEquals("an unknown chip keeps the full size", node.TURBO, node.turboOn(DeviceProbe.Caps(arch = 0, vtcmMb = 0, measured = false, soc = "")))
        assertEquals(832 to 480, node.fitArea(832, 704, widthMoved = true, node.TURBO_V73))
        assertEquals(480 to 832, node.fitArea(704, 832, widthMoved = false, node.TURBO_V73))
    }

    /** ⭐ TG-068: the hint's length is one the engine takes on v73. Both ends measured: 704x1024 3 s was refused, 832x480 5 s ran. */
    @Test
    fun theLengthHintHoldsOnAV73Phone() {
        val node = com.abrah.nightmare.npu.WanVideoNode
        val gb16 = 15_960_000_000L
        assertFalse(node.fitsPhone(704, 1024, node.framesFor(3), 0, gb16, 73))
        assertEquals(2, node.secondsThatFit(704, 1024, 0, gb16, 73))
        for (ram in listOf(gb16, 11_379_968L * 1024)) assertTrue(node.fitsPhone(832, 480, node.framesFor(5), 0, ram, 73))
    }

    /** ⭐ No INT8 (a failed self-test), no Wan there: fp16 is noise and HVX alone was never timed. Z-Image still runs without it. */
    @Test
    fun wanIsBlockedOnAnSChipWhoseInt8SelfTestFailed() {
        try {
            DeviceProbe.hmxI8BadForTest(true)
            assertTrue(ModelCatalog.WAN22.chipBlocked(caps("SM8635")))
            assertNull(ModelCatalog.WAN22.buildFor(caps("SM8635")))
            assertTrue(ModelCatalog.WAN22_FUN.chipBlocked(caps("SM8735")))
            assertTrue(ModelCatalog.byId("z_image_turbo")!!.buildFor(caps("SM8635")) != null)
            val gen3 = DeviceProbe.Caps(arch = 75, vtcmMb = 8, measured = true, soc = "SM8650")
            assertFalse("the 8 Gen 3 does not use it", ModelCatalog.WAN22.chipBlocked(gen3))
        } finally {
            DeviceProbe.hmxI8BadForTest(false)
        }
    }

    /**
     * ⚠⚠ Removed 2026-12-24 (GitHub #219): `wanKeepsItsRouteOnAnotherChipWhoseSelfTestFailed` pinned REG-4, a phone whose fp16
     * self-test failed keeping Wan on fp16 HMX, which is the flat clip of #219. The owner's call replaced it: the 8s chips' INT8
     * route there, refused when INT8 fails too ([Gh219WanRouteTest.everyV73ToV81ChipWhoseFp16FailedTakesTheInt8Route]). The picture
     * models' control it carried is [Gh219WanRouteTest.noPictureModelChangesRoute].
     */

    /** ⭐ The flows follow their model: Text to video, Image to video and Motion transfer open on every v73 chip, the 14B's and H3's do not. */
    @Test
    fun theWanFlowsOpenOnEveryV73Chip() {
        val open = setOf(com.abrah.nightmare.canvas.T2V, com.abrah.nightmare.canvas.I2V, com.abrah.nightmare.canvas.MOTION)
        val closed = setOf(com.abrah.nightmare.canvas.H3REF, com.abrah.nightmare.canvas.T2V14)
        // ⭐ Its own runner makes Wan 2.2 Turbo's clips alone ([HexWanTest]).
        val gen1 = setOf(com.abrah.nightmare.canvas.T2V, com.abrah.nightmare.canvas.I2V)
        for (r in com.abrah.nightmare.canvas.RECIPES.filter { it.id in open + closed }) {
            for (soc in listOf("SM8635", "SM8735", "SM8550", "SM7675", "SM7750")) assertEquals("${r.id} on $soc", r.id in open, r.runsOnDevice(caps(soc)))
            assertEquals("${r.id} on an 8 Gen 1", r.id in gen1, r.runsOnDevice(DeviceProbe.Caps(arch = 69, vtcmMb = 8, measured = true, soc = "SM8450")))
            assertEquals("${r.id} asks an 8 Gen 3 what it did", r.minArch, r.floorOn(DeviceProbe.Caps(arch = 75, vtcmMb = 8, measured = true, soc = "SM8650")))
        }
    }

    /** ⭐ Wan and MOSS run on all of v73, and on the 8 Gen 1 by its own route, so a newer phone reads "8 Gen 1+"; the 14B still reads "8 Gen 3+". */
    @Test
    fun theBadgeSays8Gen2WhereAllOfV73Runs() {
        val s = caps("SM8635")
        val gen3 = DeviceProbe.Caps(arch = 75, vtcmMb = 8, measured = true, soc = "SM8650")
        val wan = com.abrah.nightmare.canvas.RECIPES.first { it.id == com.abrah.nightmare.canvas.I2V }
        assertEquals("8 Gen 1+", com.abrah.nightmare.ui.flowChipLabel(wan, s))
        assertEquals("8 Gen 1+", com.abrah.nightmare.ui.flowChipLabel(wan, gen3))
        val moss = ModelCatalog.all.first { it.family == Family.MOSS && it.buildFor(s) != null }
        assertEquals("8 Gen 2+", com.abrah.nightmare.ui.modelChipLabel(moss, s))
        assertEquals("8 Gen 2+", com.abrah.nightmare.ui.modelChipLabel(moss, gen3))
        assertEquals("8 Gen 1+", com.abrah.nightmare.ui.modelChipLabel(ModelCatalog.WAN22, s))
        assertEquals("8 Gen 3+", com.abrah.nightmare.ui.modelChipLabel(ModelCatalog.WAN22_A14B_I2V, s))
    }

    /** ⭐ v73 maps less than v75, so a clip streams at 2.0 there, and the size a new flow opens on fits it. */
    @Test
    fun aWanClipStreamsAtTwoGibOnV73() {
        val wan = com.abrah.nightmare.npu.WanVideoNode
        val ram = 12L shl 30
        fun budget(arch: Int) = DitMemoryPlan.videoBudget(wan.pinnedBytes(832, 480, 49), ram, arch, false, wan.TURBO)
        assertEquals("2.0", budget(73))
        assertEquals("2.75", budget(75))
        assertNull(budget(79))
        assertTrue(wan.fitsPhone(832, 480, 49, 0, ram, 73))
        assertTrue("measured, x49", wan.fitsPhone(1280, 704, 49, 0, ram, 73))
        assertFalse("the control: 5 s at 704p does not", wan.fitsPhone(1280, 704, 121, 0, ram, 73))
    }

    @Test
    fun irisIsNotOfferedOnTheTwoSChips() {
        // ⭐ Noise in every leg of an 8s Gen 4's ⋮ Test the NPU, and an abort with HMX off: no build there.
        val iris = ModelCatalog.byId("iris_3b_turbo")!!
        assertTrue(iris.chipBlocked(caps("SM8735")))
        assertTrue(iris.chipBlocked(caps("SM8635")))
        assertNull(iris.buildFor(caps("SM8735")))
        // ⭐ The 7 Gen 4's fp16 is wrong too: refused, but nobody has run Iris there, so it says what is missing and not "every test gave noise".
        assertNull(iris.buildFor(caps("SM7750")))
        assertTrue(iris.fp16Refused(caps("SM7750")))
        for (soc in listOf("SM8735", "SM8635", "SM8550", "SM7675")) assertFalse(soc, iris.fp16Refused(caps(soc)))
        // ⚠ Iris is no QNN context: a 7+ Gen 3 is offered it as before, until its own self-test fails.
        assertTrue(iris.buildFor(caps("SM7675")) != null)
        try {
            DeviceProbe.hmxBadForTest(true)
            assertNull(iris.buildFor(caps("SM7675")))
            assertTrue(iris.fp16Refused(caps("SM7675")))
        } finally {
            DeviceProbe.hmxBadForTest(false)
        }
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
            assertTrue(soc, ModelCatalog.byId("anima_turbo_1_2b")!!.noHmxOn(v69(soc)))
            assertFalse(soc, ModelCatalog.byId("anima_turbo_1_2b")!!.npuTestOn(v69(soc)))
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

    /**
     * ⭐⭐ Engine `dit/115` (1.6.394): the 8s Gen 3 / 8s Gen 4 keep the INT8 matrix unit instead of none, the decode still on
     * the CPU; back to HMX off once the int8 self-test failed on the phone, and always below v73 (no HMX) and where the
     * chip has fp16 HMX (nothing to replace). ⚠ Append-only: one row per chip and state, never an edited row.
     */
    @Test
    fun theSChipsLaunchOnInt8HmxUntilItsSelfTestFails() {
        val i8 = mapOf(
            BackendProcess.W8A8_KEY to "1", BackendProcess.I8ONLY_KEY to "1", "NM_DIT_BACKEND" to BlankDiagnosis.CPU_VAE,
        )
        // ⭐ The FLUX.2 decoder runs on the INT8 unit too (engine dit/178): nothing sends it to the CPU.
        val i8All = mapOf(BackendProcess.W8A8_KEY to "1", BackendProcess.I8ONLY_KEY to "1")
        val off = mapOf(BackendProcess.NO_HMX_KEY to "0", "NM_DIT_BACKEND" to BlankDiagnosis.CPU_VAE)
        val anima = ModelCatalog.byId("anima_turbo_1_1")!!
        val moss = ModelCatalog.byId("moss_image")!!
        val zit = ModelCatalog.byId("z_image_turbo")!!
        data class Case(val what: String, val spec: ModelSpec, val caps: DeviceProbe.Caps, val i8Bad: Boolean, val env: Map<String, String>)
        val cases = listOf(
            Case("8s Gen 4, Anima", anima, caps("SM8735"), false, i8),
            Case("8s Gen 3, MOSS (TG-037)", moss, caps("SM8635"), false, i8All),
            Case("8s Gen 4, Klein 4B (the same decoder)", ModelCatalog.byId("flux2_klein_4b")!!, caps("SM8735"), false, i8All),
            Case("8s Gen 4, Z-Image", zit, caps("SM8735"), false, i8),
            Case("8s Gen 3 after a failed int8 self-test", moss, caps("SM8635"), true, off),
            Case("8 Gen 1 (v69: no HMX at all)", anima, DeviceProbe.Caps(arch = 69, vtcmMb = 8, measured = false, soc = "SM8450"), false, off),
            Case("7+ Gen 2 (v69, measured)", anima, DeviceProbe.Caps(arch = 69, vtcmMb = 4, measured = true, soc = "SM7475"), false, off),
            Case("8 Gen 2 (fp16 HMX right)", anima, caps("SM8550"), false, emptyMap()),
            // ⚠ This row said "nothing set" until 2026-12-19, when the user made Auto INT8 there ([DitRoute.autoInt8]); never I8ONLY.
            Case("S25 (v79)", moss, DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750"), false, mapOf(BackendProcess.W8A8_KEY to "1")),
            // ⚠ This row said "not offered, nothing set" until 1.6.471 (engine `wan212`).
            Case("Wan on an 8s Gen 4", ModelCatalog.WAN22, caps("SM8735"), false, i8All + (BackendProcess.W8A8_Q4_1_KEY to "1")),
            Case("Wan 14B on an 8s Gen 4 (not offered)", ModelCatalog.WAN22_A14B_I2V, caps("SM8735"), false, emptyMap()),
            Case("Iris on an 8s Gen 4 (blocked)", ModelCatalog.byId("iris_3b_turbo")!!, caps("SM8735"), false, emptyMap()),
            // ⭐ 2026-12-24: fp16 WRONG on two real phones, so INT8 from the first launch; HMX off if its int8 self-test fails.
            Case("7 Gen 4, MOSS", moss, caps("SM7750"), false, i8All),
            Case("7 Gen 4, Z-Image", zit, caps("SM7750"), false, i8),
            Case("Wan on a 7 Gen 4", ModelCatalog.WAN22, caps("SM7750"), false, i8All + (BackendProcess.W8A8_Q4_1_KEY to "1")),
            // ⚠ Not these two: the compiler's table alone changes no launch of the DiT engine.
            Case("7+ Gen 3, Anima", anima, caps("SM7675"), false, emptyMap()),
            Case("7s Gen 3, Z-Image (were it v73)", zit, caps("SM7635"), false, emptyMap()),
            Case("7 Gen 4 after a failed int8 self-test", moss, caps("SM7750"), true, off),
        )
        try {
            for (c in cases) {
                DeviceProbe.hmxI8BadForTest(c.i8Bad)
                assertEquals(c.what, c.env, BackendProcess.hmxEnv(c.spec, c.caps))
                assertEquals(c.what, BackendProcess.I8ONLY_KEY in c.env, c.spec.i8HmxOn(c.caps))
                // ⚠ Never on the 8-bit route: it brings back a convolution that is noise there (engine 221).
                assertFalse(c.what, "NM_DIT_VAE_DIRECT" in BackendProcess.hmxEnv(c.spec, c.caps))
                assertEquals(c.what, c.env - BackendProcess.W8A8_Q4_1_KEY == i8All, BackendProcess.int8Decode(c.spec, c.caps))
            }
        } finally {
            DeviceProbe.hmxI8BadForTest(false)
        }
    }

    /** ⭐ Anima's tiny decoder goes to the NPU on an INT8-only chip where the phone has the file, and nowhere else. */
    @Test
    fun animaDecodesWithTheTinyDecoderOnTheSChipsOnly() {
        val anima = ModelCatalog.byId("anima_turbo_1_2b")!!
        val with = BackendProcess.hmxEnv(anima, caps("SM8735"), tinyDecoder = "/x/taew2_1.safetensors")
        assertEquals("/x/taew2_1.safetensors", with["NM_DIT_TAESD"])
        assertNull("the decode stays on the NPU", with["NM_DIT_BACKEND"])
        // ⚠ The controls: without the file the CPU decodes; another family never gets it; the 8 Gen 2 is left as it was.
        assertEquals(BlankDiagnosis.CPU_VAE, BackendProcess.hmxEnv(anima, caps("SM8735"))["NM_DIT_BACKEND"])
        assertNull(BackendProcess.hmxEnv(ModelCatalog.byId("moss_image")!!, caps("SM8735"), "/x/t")["NM_DIT_TAESD"])
        // ⭐ Z-Image's the same (Telegram #9493: 295 s of 452 were the full VAE on the CPU); without the file, the full one as before.
        val zimage = ModelCatalog.byId("z_image_turbo")!!
        val z = BackendProcess.hmxEnv(zimage, caps("SM8635"), "/x/taef1.safetensors")
        assertEquals("/x/taef1.safetensors", z["NM_DIT_TAESD"])
        assertNull("the decode stays on the NPU", z["NM_DIT_BACKEND"])
        assertEquals(mapOf("NM_DIT_BACKEND" to BlankDiagnosis.CPU_VAE), BackendProcess.hmxEnv(zimage, caps("SM8635")).filterKeys { it.startsWith("NM_") })
        assertTrue("the 8 Gen 3 is left as it was", BackendProcess.hmxEnv(zimage, caps("SM8650"), "/x/t").isEmpty())
        assertEquals(DitGpu.TAEF1, DitGpu.int8Tae(zimage))
        assertNull(DitGpu.int8Tae(ModelCatalog.byId("moss_image")!!))
        assertTrue(BackendProcess.hmxEnv(anima, caps("SM8550"), "/x/t").isEmpty())
    }

    /** ⭐ Only arches whose skel carries the INT8 kernel: not v85, whose skel predates `dit/115`. */
    @Test
    fun int8HmxOnlyWhereTheSkelHasIt() {
        assertTrue(caps("SM8735").ditI8Hmx)
        assertFalse(DeviceProbe.Caps(arch = 85, vtcmMb = 8, measured = true, soc = "SM8735").ditI8Hmx)
        assertFalse(DeviceProbe.Caps(arch = 69, vtcmMb = 8, measured = true, soc = "SM8735").ditI8Hmx)
        assertFalse(DeviceProbe.Caps(arch = 73, vtcmMb = 8, measured = true, soc = "SM8735", qualcomm = false).ditI8Hmx)
    }

    /**
     * ⭐ Engine `dit/115`'s own lines (its format, `ggml-hexagon.cpp`): the int8 verdict is its own key, never the fp16
     * one, and anything but "ok" or "skipped" is a failure (stricter than fp16: "no buffer" and "NOT ROUTED" too).
     */
    @Test
    fun theInt8SelfTestLineIsReadAndOnlyOkPasses() {
        val ok = BackendProcess.engineNpuLine(
            "   842.1ms [  INFO ] [dit] util.cpp:628  - ggml-hex: HTP0 HMX int8 self-test: ok, rel-err 0.0059, out/ref 1.000, max-err 0.31, q4_0 0.0059, q8_0 0.0058",
        )!!
        assertEquals("hmx8" to "HMX int8 self-test ok, rel-err 0.0059, out/ref 1.000, max-err 0.31, q4_0 0.0059, q8_0 0.0058", ok)
        assertFalse(DeviceProbe.hmxI8SelfTestFailed(ok.second))
        // ⚠ The fp16 line of an INT8 launch: "skipped", which turns nothing off.
        val fp16 = BackendProcess.engineNpuLine("   840.0ms [  INFO ] [dit] util.cpp:628  - ggml-hex: HTP0 HMX self-test: skipped (HMX_I8ONLY)")!!
        assertEquals("hmx" to "HMX self-test skipped (HMX_I8ONLY)", fp16)
        assertFalse(DeviceProbe.hmxSelfTestFailed(fp16.second))
        for (bad in listOf(
            "WRONG, rel-err 0.4100, out/ref 0.700, max-err 9.1, q4_0 0.4100, q8_0 0.3900",
            "WRONG (zeros), rel-err 1.0000, out/ref 0.000, max-err 22, q4_0 1.0000, q8_0 1.0000",
            "FAILED, rel-err 0.0000, out/ref 0.000, max-err 0, q4_0 0.0000, q8_0 0.0000",
            "NOT ROUTED, rel-err 0.0000, out/ref 0.000, max-err 0, q4_0 0.0000, q8_0 0.0000",
            "no buffer",
        )) {
            val kv = BackendProcess.engineNpuLine("[ WARN ] [dit] util.cpp:630  - ggml-hex: HTP0 HMX int8 self-test: $bad")!!
            assertEquals(bad, "hmx8", kv.first)
            assertTrue(bad, DeviceProbe.hmxI8SelfTestFailed(kv.second))
        }
        assertFalse(DeviceProbe.hmxI8SelfTestFailed("HMX int8 self-test skipped (v69 has no INT8 HMX kernel)"))
    }

    /** ⭐ An INT8 launch whose fp16 self-test RAN was served by an engine without `dit/115`: learned like a failed int8 test. */
    @Test
    fun anEngineThatIgnoredTheInt8SwitchIsCaught() {
        assertTrue(BackendProcess.i8Ignored(true, "hmx" to "HMX self-test WRONG (zeros), rel-err 1.0000"))
        assertTrue(BackendProcess.i8Ignored(true, "hmx" to "HMX self-test ok, rel-err 0.0003"))
        assertFalse(BackendProcess.i8Ignored(true, "hmx" to "HMX self-test skipped (HMX_I8ONLY)"))
        assertFalse(BackendProcess.i8Ignored(true, "hmx" to "HMX self-test skipped (HMX off)"))
        assertFalse(BackendProcess.i8Ignored(true, "hmx8" to "HMX int8 self-test ok, rel-err 0.0059"))
        // ⚠ The control: a launch that never asked for INT8 runs the fp16 test as before.
        assertFalse(BackendProcess.i8Ignored(false, "hmx" to "HMX self-test ok, rel-err 0.0003"))
    }
}
