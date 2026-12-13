package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ A ControlNet that found no NPU space beside SDXL Swap's UNet (an HONOR SM8650, 2026-10-10). */
class NpuSpaceTest {

    private val log = listOf(
        "QnnDsp <E> openSessionForPriority failed: devKey={deviceId=0 coreId=0 pdId=2} priority=100",
        "QnnDsp <E> Failed to find available PD for contextId 2 on deviceId 0 coreId 0with context size estimate 1568580864",
        "QnnDsp <E> Fail to create context from binary with err 1002",
    )

    @Test
    fun theControlNetThatFoundNoRoomIsSaidInWords() {
        val s = npuSpaceRefused("Failed init QNN model: controlnet", log)!!
        assertTrue(s.contains("no room for the ControlNet"))
        assertTrue(s.contains("run without it", ignoreCase = true))
        // ⚠ The backend's own words are kept.
        assertTrue(s.contains("Failed init QNN model: controlnet"))
    }

    /** ⭐ GitHub #184 (Galaxy S24, 7.46 GB): the QNN Anima's second half found no PD; said in words, with the DiT route. */
    @Test
    fun aQnnAnimaWhoseSecondHalfFoundNoRoomPointsToTheDitRoute() {
        val anima = listOf(
            "QnnDsp <E> DspTransport.getHandle failed, error 0x00000003",
            "QnnDsp <E> Failed to find available PD for contextId 2 on deviceId 0 coreId 0with context size estimate 2948582656",
            "UNET_PART2 Create From Binary failure",
        )
        val s = npuSpaceRefused("[lowram] Failed init Anima unet_part2", anima)!!
        assertTrue(s, s.contains("both halves") && s.contains("2.9 GB") && s.contains("Anima DiT"))
        assertTrue(s.contains("[lowram] Failed init Anima unet_part2"))
        assertNull("no PD line, no claim", npuSpaceRefused("[lowram] Failed init Anima unet_part2", listOf("something else")))
        // The catalogue's QNN Anima builds now ask for the 12 GB class.
        val qnn = ModelCatalog.all.filter { it.family == Family.ANIMA }
        assertTrue(qnn.isNotEmpty() && qnn.all { s2 -> s2.builds.all { it.minRamBytes == Prefs.RAM_12GB_CLASS_BYTES } })
    }

    /** ⭐ GitHub #168 (an 8s Gen 4): a ControlNet refused for fp16 is not told it "could not map beside the UNet". */
    @Test
    fun aControlNetRefusedForFp16IsToldSo() {
        val fp16 = listOf(
            "Req Rcvd: /generate",
            "QnnDsp <E> Request feature fp16 enable with value 1 unsupported",
            "QnnDsp <E> Failed to create context from binary with err 0x138d",
            "ControlNet Create From Binary failure",
        )
        val s = fp16Refused("Failed to load ControlNet /x/_controlnet/canny.bin: the NPU could not map it beside the UNet", fp16)!!
        assertTrue(s.contains("no fp16 operations"))
        assertTrue(s.contains("the ControlNet"))
        assertNull(fp16Refused("Failed init QNN model: controlnet", log))
    }

    /** ⭐ The DiT engine's form: the first 8 Gen 3 report (OnePlus SM8650, 2026-10-10). */
    @Test
    fun aDitWhoseWeightsWouldNotMapIsSaidInWords() {
        val dit = listOf(
            "[ ERROR ] [dit] util.cpp:634  - ggml-hex: HTP0 buffer mapping failed : domain_id 3 size 90247168 fd 92 error 0x00000001",
            "[ ERROR ] [dit] model_manager.cpp:861  - model manager alloc params backend buffer failed, size = 86.06MB",
        )
        val s = npuSpaceRefused("DiT generation failed: generate_image failed", dit)!!
        assertTrue(s.contains("could not map the model's weights"))
        assertNull(npuSpaceRefused("DiT generation failed: generate_image failed", listOf("something else")))
    }

    /** ⭐ GitHub #97: the phone learns its ceiling from the failure, down to a floor, and then says so no more. */
    @Test
    fun aMapFailureLowersThePhonesBudgetAndThePersonIsToldToRunAgain() {
        val dit = listOf("[ ERROR ] [dit] util.cpp:634  - ggml-hex: HTP0 buffer mapping failed : domain_id 3 size 64626688")
        val told = npuSpaceRefused("DiT generation failed: generate_image failed", dit) { "1.5" }!!
        assertTrue(told, told.contains("1.5 GiB") && told.contains("Run again"))
        val floor = npuSpaceRefused("DiT generation failed: generate_image failed", dit) { null }!!
        assertTrue(floor, floor.contains("smaller canvas"))

        // ⭐ Engine `dit/105`: the DSP's own map refusing the batch is the same wall, learned the same way.
        val dsp = listOf("[ ERROR ] [dit] util.cpp:631  - ggml-hex: HTP0 dspcall : dsp-rsp MMAP-FAILED")
        assertTrue(npuSpaceRefused("EOFException: no message", dsp, died = true) { "1.25" }!!.contains("1.25 GiB"))

        // ⭐ GitHub #115: the engine died of it (the socket's EOF, http -1): still learned.
        val died = npuSpaceRefused("EOFException: no message", dit, died = true) { "2.25" }!!
        assertTrue(died, died.contains("2.25 GiB"))
        assertNull(npuSpaceRefused("EOFException: no message", dit) { "2.25" })

        assertEquals("2.25", DeviceProbe.nextDitMapCap("2.75"))
        assertEquals("1.75", DeviceProbe.nextDitMapCap("2.25"))
        assertEquals("1.5", DeviceProbe.nextDitMapCap("2.0"))
        // ⭐ GitHub #144: Anima 2.9B on an SM8650 refused at the old 1.75 floor and ran at 1.25 (1.6.307).
        assertEquals("1.25", DeviceProbe.nextDitMapCap("1.75"))
        assertEquals("the floor", "1.25", DeviceProbe.nextDitMapCap("1.5"))
        assertNull(DeviceProbe.nextDitMapCap("1.25"))
        assertNull("no budget, nothing to lower", DeviceProbe.nextDitMapCap(null))
        assertEquals("not under a block a lift was made for", "2.0", DeviceProbe.nextDitMapCap("2.25", needFloor = 2.0))
        assertNull(DeviceProbe.nextDitMapCap("2.0", needFloor = 2.0))
    }

    /**
     * ⭐ Saved #8083, GitHub #123: an 8 Gen 3 that had learned 1.25 GiB failed every Z-Image run in segment 1, before
     * mapping anything. The engine's "need X MB" lifts the cap and the person is told to run again.
     */
    @Test
    fun aCapSmallerThanOneBlockIsLifted() {
        val zit = listOf(
            "Req Rcvd: P:[prompt removed] NP:[prompt removed] S:7 CFG:1",
            "10167.2ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: " +
                "need 1324.99 MB device / 1324.99 MB budget, available 17592186044416.00 MB device / 1280.00 MB budget",
            "10167.3ms [ ERROR ] [dit] ggml_runner.cpp:875  - z_image segment 1/36 (z_image.prelude) failed during weight preparation",
        )
        var asked = 0.0
        val s = npuSpaceRefused("DiT generation failed: generate_image failed", zit, lift = { asked = it; "1.75" })!!
        assertEquals(44.99, asked, 0.001)
        assertTrue(s, s.contains("1.75 GiB") && s.contains("Run again") && s.contains("1.29 GB"))
        // No learned cap to lift (a model simply too big at the default budget): not this message.
        assertNull(npuSpaceRefused("DiT generation failed: generate_image failed", zit))

        assertEquals("1.75", DeviceProbe.liftedDitMapCap("1.25", 44.99))
        assertEquals("2.25", DeviceProbe.liftedDitMapCap("1.75", 68.58))
        assertEquals("past the top: no cap", "", DeviceProbe.liftedDitMapCap("2.25", 600.0))
        assertNull("nothing short", DeviceProbe.liftedDitMapCap("1.75", 0.0))
        // ⭐ Audit open items: lifted from what LAUNCHED (the smaller of the cap and the chip budget), and never when the
        // chip budget, not the cap, held the launch (Klein 9B at its v75 2.25 under a 2.75 cap): a Run again would repeat it.
        assertEquals("2.25", DeviceProbe.liftFrom("1.75", "1.75", 68.58))
        assertNull(DeviceProbe.liftFrom("2.75", "2.25", 300.0))
        assertNull("no cap, nothing learned to lift", DeviceProbe.liftFrom(null, "4", 300.0))
        assertEquals("no launch figure: the cap", "2.25", DeviceProbe.liftFrom("1.75", null, 68.58))
        assertNull("nothing learned", DeviceProbe.liftedDitMapCap(null, 68.58))
    }

    /**
     * ⭐ GitHub #154 (Saved #8438, S24 Ultra SM8650, learned 1.75 GiB): a Klein 9B block's DEVICE need (1,150) was under
     * the budget left (1,174) while its BUDGET need (1,242.58) was over it, because 618 MB was already resident. The old
     * check compared the first pair and lifted nothing, so every Run failed the same way.
     */
    @Test
    fun theShortfallIsBudgetAgainstBudget() {
        val klein = listOf(
            "Req Rcvd: P:[prompt removed] NP:[prompt removed] S:8 CFG:1",
            "14520.9ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: " +
                "need 1150.24 MB device / 1242.58 MB budget, available 17592186044416.00 MB device / 1174.00 MB budget",
        )
        var asked = 0.0
        val s = npuSpaceRefused("DiT generation failed: generate_image failed", klein, lift = { asked = it; "2.25" })!!
        assertEquals(68.58, asked, 0.001)
        assertTrue(s, s.contains("2.25 GiB") && s.contains("Run again"))
    }

    /** ⭐ GitHub #144: budgets are kept per model, so Anima learning 1.25 never strands Krea 2's 1.41 GB blocks. */
    @Test
    fun budgetsAreKeptPerModel() {
        val m = mapOf("anima_silvermoon" to "1.25", "krea2_turbo" to "1.75", "zimage" to "")
        val s = DeviceProbe.encodeDitMapCaps(m)
        assertEquals(m, DeviceProbe.decodeDitMapCaps(s))
        assertEquals(emptyMap<String, String>(), DeviceProbe.decodeDitMapCaps(null))
        assertEquals("a bad entry is dropped", mapOf("a" to "1.5"), DeviceProbe.decodeDitMapCaps("a=1.5;b=x;=2"))
    }

    /** ⚠ GitHub #125: a map failure in an EARLIER render of the same launch does not lower the budget on a later death. */
    @Test
    fun onlyThisRendersLinesTeach() {
        val launch = listOf(
            "Req Rcvd: P:a",
            "[ ERROR ] [dit] util.cpp:634  - ggml-hex: HTP0 failed to allocate device buffer context: ggml-hex: fastrpc_mmap failed",
            "Req Rcvd: P:b",
            "[  INFO ] [dit] ggml_runner.cpp:946  - z_image executing segment 27/36",
        )
        assertNull(npuSpaceRefused("EOFException: no message", launch, died = true) { "2.25" })
        val now = launch.take(2)
        assertTrue(npuSpaceRefused("EOFException: no message", now, died = true) { "2.25" }!!.contains("2.25 GiB"))
    }

    @Test
    fun aWorkingBufferThatFailedTeachesNothing() {
        // ⭐ GitHub #125: the last step's working buffer, not the weights; the engine then died.
        val crash = listOf(
            "Req Rcvd: P:a",
            "[  INFO ] [dit] ggml_runner.cpp:946  - z_image executing segment 36/36: ggml_runner.final",
            "[ ERROR ] [dit] util.cpp:634  - ggml-hex: HTP0 buffer mapping failed : domain_id 3 size 768942080 fd 34 error 0x00000001",
            "[ ERROR ] [dit] util.cpp:634  - ggml-hex: HTP0 failed to allocate device buffer context: ggml-hex: fastrpc_mmap failed (see log for details)",
            "[ ERROR ] [dit] util.cpp:634  - ggml_gallocr_reserve_n_impl: failed to allocate HTP0 buffer of size 768937984",
        )
        var learned = false
        val said = npuSpaceRefused("EOFException: no message", crash, died = true) { learned = true; "2.25" }!!
        assertTrue(said, said.contains("733 MB of working memory"))
        assertTrue("the budget is not lowered", !learned)
        // ⭐ GitHub #148: the same failure again within the hour is the phone's ceiling, and lowers the budget.
        val again = npuSpaceRefused("EOFException: no message", crash, died = true, strike = { 2 }) { learned = true; "1.25" }!!
        assertTrue(again, again.contains("smaller budget (1.25 GiB)"))
        assertTrue("the budget is lowered", learned)
    }

    @Test
    fun aLearnedCapOnlyEverLowersALaunchsBudget() {
        assertEquals("nothing learned", "2.25", BackendProcess.cappedDitBudget("2.25", null))
        assertNull(BackendProcess.cappedDitBudget(null, null))
        assertEquals("stands in for no budget", "1.5", BackendProcess.cappedDitBudget(null, "1.5"))
        assertEquals("lowers", "1.5", BackendProcess.cappedDitBudget("2.0", "1.5"))
        assertEquals("never raises", "1.25", BackendProcess.cappedDitBudget("1.25", "1.5"))
    }

    /**
     * ⭐ GitHub #154 on 1.6.369 (S24 Ultra SM8650, learned 1.7862890625 GiB): the streamed double blocks log "cannot make
     * enough memory" lines the engine gets past (it evicts and goes on); the FATAL one is the line before "failed during
     * weight preparation". The first line of the run was read instead (1,177.16 against 1,177.16: nothing short), so the
     * 23.94 MB the single block lacked never lifted anything, and every Run failed the same way.
     */
    @Test
    fun theFatalShortfallIsTheLineBeforeWeightPreparation() {
        val klein = listOf(
            "Req Rcvd: P:[prompt removed] NP:[prompt removed] S:4 CFG:1",
            " 16927.2ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: " +
                "need 335.53 MB device / 1177.16 MB budget, available 17592186044416.00 MB device / 1177.16 MB budget",
            " 18462.1ms [  INFO ] [dit] ggml_runner.cpp:946  - flux executing segment 3/34: flux.double_blocks.1",
            " 18490.2ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: " +
                "need 335.53 MB device / 1239.49 MB budget, available 17592186044416.00 MB device / 1177.16 MB budget",
            " 26281.6ms [  INFO ] [dit] ggml_runner.cpp:946  - flux executing segment 9/34: flux.double_blocks.7",
            " 26291.2ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: " +
                "need 295.53 MB device / 1199.49 MB budget, available 17592186044416.00 MB device / 1177.16 MB budget",
            " 27072.5ms [  INFO ] [dit] model_manager.cpp:1163 - model manager released params backend buffers (652.00 MB, 46 tensors, 8 blocks, VRAM) from HTP0",
            " 27080.3ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: " +
                "need 1718.02 MB device / 1853.10 MB budget, available 17592186044416.00 MB device / 1829.16 MB budget",
            " 27080.3ms [ ERROR ] [dit] ggml_runner.cpp:875  - flux segment 10/34 (flux.single_blocks.0) failed during weight preparation",
            " 27085.9ms [ ERROR ] [dit] diffusion_engine.cpp:2433 - diffusion model compute failed",
        )
        var asked = 0.0
        val s = npuSpaceRefused("DiT generation failed: generate_image failed", klein, lift = { asked = it; "2.25" })
        assertEquals("the single block's shortfall", 23.94, asked, 0.001)
        assertTrue("$s", s!!.contains("2.25 GiB") && s.contains("Run again") && s.contains("1.81 GB"))
    }

    /**
     * ⚠ The other side of the same lines: a run that failed to MAP, with the double blocks' passing shortfalls before it
     * (62.33 MB "short" on each), is a map failure. It lowers the budget; a lift there would raise it back into the wall.
     */
    @Test
    fun aPassingShortfallDoesNotTurnAMapFailureIntoALift() {
        val mapped = listOf(
            "Req Rcvd: P:[prompt removed] NP:[prompt removed] S:4 CFG:1",
            " 18490.2ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: " +
                "need 335.53 MB device / 1239.49 MB budget, available 17592186044416.00 MB device / 1177.16 MB budget",
            " 27215.8ms [ ERROR ] [dit] util.cpp:634  - ggml-hex: HTP0 buffer mapping failed : domain_id 3 size 45096960 fd 30 error 0x00000200",
            " 27231.7ms [ ERROR ] [dit] util.cpp:634  - ggml-hex: HTP0 failed to allocate device buffer context: ggml-hex: fastrpc_mmap failed (see log for details)",
            " 27231.8ms [ ERROR ] [dit] model_manager.cpp:861  - model manager alloc params backend buffer failed, size = 43.00MB",
            " 27907.0ms [ ERROR ] [dit] ggml_runner.cpp:875  - flux segment 8/34 (flux.double_blocks.6) failed during weight preparation",
        )
        var lifted = false
        val s = npuSpaceRefused("DiT generation failed: generate_image failed", mapped, lift = { lifted = true; "2.75" }) { "1.75" }!!
        assertTrue("no lift", !lifted)
        assertTrue(s, s.contains("smaller budget (1.75 GiB)"))
    }

    /**
     * ⭐ GitHub #154 on 1.6.369: four clean Klein 9B runs, a Cancel mid-run, and the very next run failed to map and
     * taught 2.11 GiB; one run later a 43 MB map failed. A killed engine is not this phone's ceiling: the first render
     * after a Cancel (or a crash) that fails to map restarts the engine and runs again, and teaches nothing.
     */
    @Test
    fun aMapFailureRightAfterACancelRestartsInsteadOfLearning() {
        val mapped = listOf(
            "Req Rcvd: P:[prompt removed] NP:[prompt removed] S:4 CFG:1",
            " 27215.8ms [ ERROR ] [dit] util.cpp:634  - ggml-hex: HTP0 buffer mapping failed : domain_id 3 size 45096960 fd 30 error 0x00000200",
            " 27907.0ms [ ERROR ] [dit] ggml_runner.cpp:875  - flux segment 8/34 (flux.double_blocks.6) failed during weight preparation",
        )
        var learned = false
        val s = npuSpaceRefused("DiT generation failed: generate_image failed", mapped, afterAbnormalEnd = { true }) { learned = true; "2.11" }!!
        assertTrue("nothing learned", !learned)
        assertTrue(s, s.contains("Run again") && !s.contains("smaller budget"))
        // ⚠ The same failure on a clean launch still teaches.
        val clean = npuSpaceRefused("DiT generation failed: generate_image failed", mapped) { learned = true; "1.75" }!!
        assertTrue(clean, learned && clean.contains("smaller budget (1.75 GiB)"))
        // ⚠ And a shortfall after a Cancel is still a shortfall: the block did not fit, whoever stopped the last run.
        val short = listOf(
            "Req Rcvd: P:a",
            "1.0ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: " +
                "need 1718.02 MB device / 1853.10 MB budget, available 17592186044416.00 MB device / 1829.16 MB budget",
            "1.0ms [ ERROR ] [dit] ggml_runner.cpp:875  - flux segment 10/34 (flux.single_blocks.0) failed during weight preparation",
        )
        assertTrue(npuSpaceRefused("DiT generation failed: generate_image failed", short, lift = { "2.25" }, afterAbnormalEnd = { true })!!
            .contains("2.25 GiB"))
    }

    /**
     * ⭐ Which ends leave the NPU in doubt for the next launch: a Cancel or a stop mid-render, and a crash that was not
     * itself a map failure. ⚠ A death FROM a map failure (GitHub #115) is the ceiling and must keep teaching, or a phone
     * whose engine dies of it would be told "Run again" for ever.
     */
    @Test
    fun whichEndsAreAbnormal() {
        val quiet = listOf("Req Rcvd: P:a", "[  INFO ] [dit] image.cpp:900 - done")
        val mapDeath = listOf("Req Rcvd: P:a", "[ ERROR ] [dit] util.cpp:634  - ggml-hex: HTP0 buffer mapping failed : domain_id 3 size 1")
        assertTrue("released after a finished run", !BackendProcess.endWasAbnormal(byApp = true, streaming = false, lines = quiet))
        assertTrue("stopped mid-render", BackendProcess.endWasAbnormal(byApp = true, streaming = true, lines = quiet))
        assertTrue("a crash", BackendProcess.endWasAbnormal(byApp = false, streaming = false, lines = quiet))
        assertTrue("died of a map failure: the ceiling", !BackendProcess.endWasAbnormal(byApp = false, streaming = true, lines = mapDeath))
    }

    /**
     * ⭐ GitHub #154 on 1.6.369: a lift goes no higher than the chip budget (Klein 9B's v75 2.25), and no higher than the
     * highest budget that rendered when that one covers the block: never into a value this phone has not run.
     */
    @Test
    fun aLiftStaysUnderTheChipBudgetAndWhatWorked() {
        assertEquals("his 1.786 + 23.94 MB", "2.25", DeviceProbe.liftFrom("1.7862890625", "1.7862890625", 23.94, ceiling = "2.25", good = "2.25"))
        assertNull("at the chip budget already: a Run again would repeat it", DeviceProbe.liftFrom("2.25", "2.25", 600.0, ceiling = "2.25"))
        assertEquals("not 2.75: 2.25 worked and covers it", "2.25", DeviceProbe.liftFrom("1.75", "1.75", 300.0, ceiling = "2.75", good = "2.25"))
        assertEquals("the block needs more than ever worked: the chip budget", "2.75",
            DeviceProbe.liftFrom("1.75", "1.75", 600.0, ceiling = "2.75", good = "2.25"))
        assertEquals("over the chip budget: clamped to it", "2.25", DeviceProbe.liftFrom("1.75", "1.75", 400.0, ceiling = "2.25"))
        assertNull("the chip budget cannot hold the block either", DeviceProbe.liftFrom("2.0", "2.0", 400.0, ceiling = "2.25"))
        // The good figure is the highest that rendered.
        val l = DeviceProbe.Learned().rendered("2.25").rendered("1.75")
        assertEquals(2.25, l.good!!, 1e-9)
    }

    @Test
    fun anyOtherFailureIsLeftAlone() {
        assertNull(npuSpaceRefused("Failed init QNN model: controlnet", listOf("QnnDsp <E> something else")))
        assertNull(npuSpaceRefused("sample failed: out of memory", log))
    }
}
