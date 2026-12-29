package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * ⭐⭐⭐ **The backend's own reason, turned into one line a person can act on.**
 *
 * ⚠⚠⚠ Reported 2026-09-21: importing a community FLUX checkpoint failed with
 * *"the backend would not start — see Settings > Diagnostics"*, and Settings
 * has had no Diagnostics section since 2026-09-19. The deeper failure is that
 * the backend had already said exactly what was wrong and there was nowhere to
 * read it: `HarnessOps` `say`s the whole log, and `say` writes to the harness
 * log, which lived on the deleted screen.
 *
 * ⚠⚠ The fixture below is the REAL output, captured off the phone for
 * `tinflux2Klein4B_4bFp8`. Inventing a plausible-looking log would test the
 * parser against my idea of the format rather than against the format.
 */
class BackendFailureReasonTest {

    /**
     * ⚠⚠ Feeds lines in ARRIVAL order, exactly as `BackendProcess` does
     * (`output.addFirst(line)` per line read), so index 0 ends up newest and the
     * oldest sits last. ⚠ Getting this backwards is how the first version of
     * this test "failed": it fed the log reversed and then blamed the parser for
     * returning the last line. The fixture was wrong, not the code.
     */
    private fun feed(oldestFirst: List<String>) {
        BackendProcess.output.clear()
        oldestFirst.forEach { BackendProcess.output.addFirst(it) }
    }

    @Before
    fun clean() = BackendProcess.output.clear()

    /** The capture, oldest first, exactly as the device printed it. */
    private val realFailure = listOf(
        "   521.1ms [  INFO ] [dit] model_loader.cpp:197  - load /storage/.../dit.safetensors using safetensors format",
        "   521.1ms [  INFO ] [dit] model_loader.cpp:265  - init from '/storage/.../dit.safetensors', prefix = 'model.diffusion_model.'",
        "   522.3ms [ ERROR ] [dit] model_loader.cpp:270  - parsing ComfyUI quantization metadata tensor failed: 'model.diffusion_model.double_blocks.0.img_attn.proj.comfy_quant'",
        "   522.3ms [ ERROR ] [dit] diffusion_engine.cpp:705  - loading diffusion model from '/storage/.../dit.safetensors' failed",
        "   536.1ms [ ERROR ] [dit] diffusion_engine.cpp:893  - get sd version from file failed: ''",
        "   536.4ms [ ERROR ] engine create failed: new_sd_ctx failed",
        "ERROR: Pipeline initialization failed!",
        "[exited 1]",
    )

    /**
     * ⭐⭐⭐ **The FIRST error, not the last** — the clause the whole thing turns
     * on.
     *
     * ⚠⚠ A failing launch always ends with its most generic line. Taking the
     * newest would report *"engine create failed: new_sd_ctx failed"* to a user
     * whose actual problem is a quantisation format their checkpoint uses, which
     * is the difference between "try a different file" and "this app is broken".
     */
    @Test
    fun itReportsTheRootCauseNotTheLastGasp() {
        feed(realFailure)
        assertEquals(
            "parsing ComfyUI quantization metadata tensor failed: " +
                "'model.diffusion_model.double_blocks.0.img_attn.proj.comfy_quant'",
            BackendProcess.failureReason(),
        )
    }

    /**
     * ⭐ Audit A01-8: a render that dies with nothing to say is not explained with an error an EARLIER render of
     * the same launch logged. Only the lines after the last request are this render's.
     */
    @Test
    fun anErrorBeforeTheLastRequestIsNotThisRendersReason() {
        feed(listOf(
            "exec: /data/app/lib/libstable_diffusion_core.so --type flux2",
            "Req Rcvd: P:a cat NP:",
            "   522.3ms [ ERROR ] [dit] lora.cpp:88  - LoRA tensor shape mismatch",
            "Req Rcvd: P:a dog NP:",
            "sampling step 3/8",
        ))
        assertNull(BackendProcess.failureReason())
        // An error of THIS render is still its reason, and a launch that took no render keeps the oldest error.
        feed(listOf(
            "exec: /data/app/lib/libstable_diffusion_core.so --type flux2",
            "Req Rcvd: P:a cat NP:",
            "   522.3ms [ ERROR ] [dit] lora.cpp:88  - LoRA tensor shape mismatch",
            "Req Rcvd: P:a dog NP:",
            "   901.0ms [ ERROR ] [dit] ggml.c:12  - failed to map the weights",
        ))
        assertEquals("failed to map the weights", BackendProcess.failureReason())
    }

    /** ⭐ The same for clips, whose request line reads "Video Rcvd". */
    @Test
    fun anErrorBeforeTheLastClipIsNotThisClipsReason() {
        feed(listOf(
            "exec: /data/app/lib/libstable_diffusion_core.so --type wan",
            "Video Rcvd: P:a cat Size:832x480x49 Seed:1 I2V:1 Control:0 Ref:0",
            "   522.3ms [ ERROR ] [dit] lora.cpp:88  - LoRA tensor shape mismatch",
            "Video Rcvd: P:a dog Size:832x480x49 Seed:2 I2V:1 Control:0 Ref:0",
            "sampling step 2/4",
        ))
        assertNull(BackendProcess.failureReason())
    }

    /** ⚠ The timing, level and source file are noise on a chip. */
    @Test
    fun itStripsTheEnginesPrefix() {
        feed(realFailure)
        val why = BackendProcess.failureReason()!!
        assertTrue("timing must go: $why", !why.contains("ms ["))
        assertTrue("the level must go: $why", !why.contains("[ ERROR ]"))
        assertTrue("the source file must go: $why", !why.contains("model_loader.cpp"))
    }

    /** ⚠ A line with no ` - ` separator still yields its message. */
    @Test
    fun itHandlesAnUnprefixedError() {
        feed(listOf("starting", "ERROR: Pipeline initialization failed!", "[exited 1]"))
        assertEquals("Pipeline initialization failed!", BackendProcess.failureReason())
    }

    /**
     * ⚠⚠ Null rather than a guess. A launch that produced no error line has no
     * reason to offer, and the caller then says only that it would not start —
     * inventing one would be worse than the dead pointer this replaced.
     */
    @Test
    fun aCleanLogHasNoReason() {
        feed(listOf("   12.0ms [  INFO ] [dit] loading", "   99.0ms [  INFO ] serving"))
        assertNull(BackendProcess.failureReason())
    }

    @Test
    fun anEmptyLogHasNoReason() {
        BackendProcess.output.clear()
        assertNull(BackendProcess.failureReason())
    }

    // ---- and the same answer for a backend that dies MID-RENDER ------------

    /**
     * ⭐⭐⭐ Reported 2026-09-22: `generate failed http -1 — EOFException: no
     * message` on a FLUX.2 render with a LoRA. True, and useless.
     *
     * ⚠ The tests here run with no process, so [BackendProcess.isRunning] is
     * false — which is exactly the state being described.
     */
    @Test
    fun aDeadBackendIsNamedRatherThanTheSocketException() {
        feed(realFailure)
        val msg = explainOpFailure(-1, "EOFException: no message")
        assertTrue("it should name the backend: $msg", msg.startsWith("the backend stopped"))
        assertTrue("it should carry the engine's own reason: $msg", msg.contains("comfy_quant"))
        // ⚠⚠ KEPT, not replaced: EOFException and SocketTimeoutException are
        // different failures and the next diagnosis needs to tell them apart.
        assertTrue("the socket's words must survive: $msg", msg.contains("EOFException"))
    }

    /** ⚠ No error line means no reason — the sentence still has to work. */
    @Test
    fun aDeadBackendWithNothingToSayStillReadsAsDead() {
        BackendProcess.output.clear()
        val msg = explainOpFailure(-1, "EOFException: no message")
        assertTrue(msg.startsWith("the backend stopped."))
        assertTrue(msg.contains("EOFException"))
    }

    /**
     * ⚠⚠ A real HTTP status is the BACKEND answering, so it is left exactly
     * as it came. Rewriting a 500 as "the backend stopped" would be a lie, and
     * it is the error bodies that name the real problem.
     */
    @Test
    fun aRealHttpErrorIsUntouched() {
        feed(realFailure)
        assertEquals("no such handle", explainOpFailure(500, "no such handle"))
    }

    /**
     * ⚠⚠ EVERY Wan launch logs this gguf complaint first, and lmkd's kill at 704p logs nothing: the user
     * was told the backend stopped because of a tensor's dimensions (2026-10-15). Lines from the S25.
     */
    private val wanGguf =
        "    22.4ms [ ERROR ] [dit] util.cpp:634  - gguf_init_from_reader: tensor 'patch_embedding.weight' has invalid number of dimensions: 5 > 4"

    @Test
    fun wansHarmlessGgufLineIsNeverTheReason() {
        feed(listOf(wanGguf, "151461.2ms [  INFO ] [dit] ggml_runner.cpp:949  - taehv compute buffer size: 3478.75 MB(VRAM) on HTP0"))
        assertNull(BackendProcess.failureReason())
    }

    @Test
    fun aRealErrorAfterWansGgufLineStillLeads() {
        feed(listOf(
            wanGguf,
            " 18398.8ms [ ERROR ] [dit] model_manager.cpp:1748 - model manager cannot make enough memory available on HTP0: need 3385.40 MB device / 3705.09 MB budget",
        ))
        assertTrue(BackendProcess.failureReason()!!.startsWith("model manager cannot make enough memory available"))
    }

    /** ⭐ A tester's Krea 2 + LoRA abort (1.6.173, 2026-10-16), trimmed to the lines that matter. */
    private val kreaLoraAbort = listOf(
        "  1425.1ms [ ERROR ] [dit] llm.hpp:1937 - no vision weights detected, vision disabled",
        "  1918.4ms [  INFO ] [dit] diffusion_engine.cpp:1669 - lora /storage/emulated/0/Android/data/com.abrah.nightmare/files/models/_loras/vrchat-krea2_v1_epoch14.safetensors:1.00",
        "  2060.6ms [  INFO ] [dit] model_loader.cpp:1033 - loading 264/793 tensors from /storage/emulated/0/Android/data/com.abrah.nightmare/files/models/_loras/vrchat-krea2_v1_epoch14.safetensors",
        " 10144.2ms [  INFO ] [dit] image.cpp:842  - generating image: 1/1 - seed 634209964",
        "/home/runner/work/nightmare-mobile/nightmare-mobile/local-dream/app/src/main/cpp/3rdparty/stable-diffusion.cpp/ggml/src/ggml.c:3525: GGML_ASSERT(ggml_can_mul_mat(a, b)) failed",
        "[exited 134]",
    )

    @Test
    fun kreasVisionLineIsNeverTheReason() {
        feed(kreaLoraAbort.take(1))
        assertNull(BackendProcess.failureReason())
    }

    @Test
    fun aMulMatAssertWithALoraNamesTheLora() {
        feed(kreaLoraAbort)
        val why = BackendProcess.assertReason()!!
        assertTrue(why, why.startsWith("the LoRA vrchat-krea2_v1_epoch14.safetensors does not fit this model"))
    }

    @Test
    fun anAssertIsNotExplainedAsMemory() {
        feed(kreaLoraAbort)
        val msg = explainOpFailure(-1, "EOFException: no message")
        assertTrue(msg, "vrchat-krea2_v1_epoch14" in msg && "close other apps" !in msg && "vision" !in msg)
    }

    /** ⭐ A real 8 Gen 3's Z-Image abort (1.6.174, 2026-10-17): the DiT done, the NPU gone in the decode. */
    private val v75DecodeAbort = listOf(
        "115739.2ms [  INFO ] [dit] ggml_runner.cpp:922  - z_image executing segment 36/36: ggml_runner.final",
        "116130.9ms [  INFO ] [dit] ggml_runner.cpp:922  - vae executing segment 1/1: graph",
        "/home/runner/work/nightmare-mobile/nightmare-mobile/local-dream/app/src/main/cpp/3rdparty/stable-diffusion.cpp/ggml/src/ggml-hexagon/ggml-hexagon.cpp:3281: ggml-hex: dspqueue_read failed: 0x0000002e",
        "[exited 134]",
    )

    @Test
    fun aDspCrashSaysTheNpuAndTheStage() {
        feed(v75DecodeAbort)
        val msg = explainOpFailure(-1, "EOFException: no message")
        assertTrue(msg, "the NPU stopped responding while decoding the picture" in msg && "assert" !in msg)
        feed(listOf(v75DecodeAbort[0], v75DecodeAbort[2]))
        assertTrue(BackendProcess.assertReason()!!.contains("while sampling"))
    }

    /** ⭐ Engine `dit/303`: an NPU that lives and never answers. A smaller size would not help, so it is not advised. */
    @Test
    fun aSilentNpuIsSaidAsSuch() {
        val silent = v75DecodeAbort[2].substringBefore("ggml-hex:") + "ggml-hex: HTP0 the NPU has not answered for 300 s: the run ends"
        feed(listOf(v75DecodeAbort[0], v75DecodeAbort[1], silent, "[exited 134]"))
        val msg = explainOpFailure(-1, "EOFException: no message")
        assertTrue(msg, "the NPU did not answer for minutes while decoding the picture, so the run was ended" in msg)
        assertTrue(msg, "smaller" !in msg && "assert" !in msg && "close other apps" !in msg)
    }

    /** ⭐ `dit/105`'s words for a dead NPU process: they fell through to "an assert on something in the model". */
    @Test
    fun aDeadNpuProcessIsNotAnAssert() {
        feed(listOf(v75DecodeAbort[0], v75DecodeAbort[2].substringBefore("ggml-hex:") + "ggml-hex: HTP0 the NPU process stopped (dspqueue error 0x0000004d): no reply will come", "[exited 134]"))
        assertTrue(BackendProcess.assertReason()!!, BackendProcess.assertReason()!!.startsWith("the NPU stopped responding while sampling"))
    }

    /** ⭐ A live engine past its read timeout, and the control: the same words from an engine that is gone. */
    @Test
    fun aHangingEngineIsSaidInASentence() {
        val live = ProcessHandleStub()
        val field = BackendProcess::class.java.getDeclaredField("process").apply { isAccessible = true }
        val was = field.get(BackendProcess)
        feed(listOf("[ INFO ] sampling"))
        try {
            BackendProcess.exitForTest(live, null)
            field.set(BackendProcess, live)
            val msg = explainOpFailure(-1, "SocketTimeoutException: Read timed out")
            assertTrue(msg, msg.startsWith(ENGINE_SILENT) && "SocketTimeoutException" in msg)
            assertEquals("another failure of a live engine is left as it is", "ConnectException: refused", explainOpFailure(-1, "ConnectException: refused"))
            field.set(BackendProcess, null)
            assertFalse(ENGINE_SILENT in explainOpFailure(-1, "SocketTimeoutException: Read timed out"))
        } finally { field.set(BackendProcess, was); BackendProcess.exitForTest(null, null) }
    }

    /** ⭐ A real 8 Gen 2's launch notes (1.6.174): ERROR lines on every healthy v73 launch, never a reason. */
    @Test
    fun v73HexagonNotesAreNeverTheReason() {
        feed(listOf(
            "   602.2ms [ ERROR ] [dit] util.cpp:631  - ggml-hex: forcing ndev to 1 for SoCs archs lower than v75.",
            "   604.8ms [ ERROR ] [dit] util.cpp:631  - ggml-hex: HTP0 failed to get URI (physical 0, virtual 0) : error 0x14. Falling back to single session URI: file:///libggml-htp-v73.so?htp_iface_skel_handle_invoke&_modver=1.0&_dom=cdsp&_session=0",
        ))
        assertNull(BackendProcess.failureReason())
    }

    /** ⭐ The user's S21 FE (v68, GPU route, 2026-11-22): the arch notes are no reason; the exit signal is. */
    @Test
    fun v68HexagonNotesAreNeverTheReason() {
        feed(listOf(
            "   837.2ms [ ERROR ] [dit] util.cpp:631  - ggml-hex: Hexagon arch v68 is under supported range, capping at v69",
            "   837.2ms [ ERROR ] [dit] util.cpp:631  - ggml-hex: forcing ndev to 1 for SoCs archs lower than v75.",
            "   837.2ms [  INFO ] [dit] util.cpp:625  - ggml-hex: FASTRPC_GET_DOMAINS query failed (0x6c), using static CDSP domains",
        ))
        assertNull(BackendProcess.failureReason())
    }

    @Test
    fun aMulMatAssertWithoutALoraBlamesTheFile() {
        feed(kreaLoraAbort.filterNot { "lora" in it })
        assertTrue(BackendProcess.assertReason()!!.contains("this model file's layout is not supported"))
    }

    /** ⭐ GitHub #142's own lines (HONOR, SM8975): the DSP refused QNN's session; said for a person, not as err 4000. */
    @Test
    fun aRefusedQnnSessionIsExplained() {
        feed(listOf(
            "exec: /data/app/x/libstable_diffusion_core.so --type sd15npu",
            "     0.0ms [ ERROR ] QnnDsp <E> remote work start failed with error: 1",
            "     0.0ms [ ERROR ] QnnDsp <E> DspTransport.getHandle failed, error 0x0000001b",
            "     0.0ms [ ERROR ] QnnDsp <E> Failed to load skel, error: 1002",
            "   466.5ms [ ERROR ] Failed to create device",
            "QnnDsp <E> loadRemoteSymbols failed with err 4000",
        ))
        assertEquals(BackendProcess.NPU_SESSION_REFUSED, BackendProcess.failureReason())
    }

    /** ⭐ The app stops an engine under a render, and that engine's own exit is not in yet: never explained with an older one. */
    @Test
    fun aStoppedEngineIsNotExplainedWithAnOlderExit() {
        val p = ProcessHandleStub()
        fun exit(code: Int, byApp: Boolean, of: Process?) =
            BackendProcess.Exit(code, 0L, byApp, if (of == null) 1 else System.identityHashCode(of))
        try {
            BackendProcess.exitForTest(p, exit(137, false, null))
            val late = Thread { Thread.sleep(200); BackendProcess.exitForTest(p, exit(143, true, p)) }.apply { start() }
            val msg = explainOpFailure(-1, "EOFException: no message")
            late.join()
            assertFalse(msg, "SIGKILL" in msg)
            assertTrue(msg, msg.startsWith("the backend stopped"))
            // ⚠ The control: this engine's OWN exit is still named.
            BackendProcess.exitForTest(p, exit(137, false, p))
            assertTrue("SIGKILL" in explainOpFailure(-1, "EOFException: no message"))
        } finally { BackendProcess.exitForTest(null, null) }
    }

    private class ProcessHandleStub : Process() {
        override fun getOutputStream() = java.io.ByteArrayOutputStream()
        override fun getInputStream() = java.io.ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream() = java.io.ByteArrayInputStream(ByteArray(0))
        override fun waitFor() = 0
        override fun exitValue() = 0
        override fun destroy() {}
        override fun isAlive() = true
    }
}
