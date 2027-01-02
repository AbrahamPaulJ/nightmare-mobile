package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * ⭐⭐⭐ **The error report a user shares** ([ErrorReport]) — that it carries the
 * evidence, and that it never carries the prompt (the user's call, 2026-10-01).
 *
 * ⚠ The `Req Rcvd` line is the backend's real format (`main.cpp`'s request log).
 */
class ErrorReportTest {

    /** ⭐ GitHub #88: byte-level BPE tokens ARE the prompt, so the list goes whether or not the prompt is known. */
    @Test
    fun theTokenListIsLeftOut() {
        val bpe = """12.0ms [ DEBUG ] [dit] bpe_tokenizer.cpp:208 - googlesplit prompt "1girl, smile" to 89 tokens ["1", "Ġgirl", ",", "Ġsmile"]"""
        for (known in listOf(emptyList(), listOf("1girl, smile"))) {
            val out = ErrorReport.redact(bpe, known)
            assertFalse(out, out.contains("girl"))
            assertFalse(out, out.contains("smile"))
            assertTrue(out, out.contains("to 89 tokens [***]"))
            assertTrue(out, out.contains("bpe_tokenizer.cpp:208"))
        }
        val t5 = ErrorReport.redact("""t5_unigram_tokenizer.cpp:336 - split prompt "a red fox" to tokens ["▁a", "▁red", "▁fox"]""", emptyList())
        assertFalse(t5, t5.contains("fox"))
        val parse = ErrorReport.redact("""6103.4ms [ INFO ] [dit] conditioner.hpp:1742 - parse 'a red fox' to [['a red fox', 1], ]""", emptyList())
        assertFalse(parse, parse.contains("fox"))
        assertTrue(parse, parse.contains("conditioner.hpp:1742"))
        // A prompt with a newline: its tail lands on its own line with the list after it.
        val spill = ErrorReport.redact("""second line" to 12 tokens ["second", "Ġline"]""", emptyList())
        assertFalse(spill, spill.contains("Ġline"))
        // ⚠ The controls: an ordinary line naming a parse, or a token count, is left alone.
        val other = "lora.hpp:980 - failed to parse 'x.safetensors'"
        assertEquals(other, ErrorReport.redact(other, emptyList()))
        val count = "llm.hpp:392 - llm: num_layers = 28, 512 tokens"
        assertEquals(count, ErrorReport.redact(count, emptyList()))
    }

    /** ⭐ An earlier clip's prompt, edited on the canvas since, is left out of a report too; its size and seed stay. */
    @Test
    fun aClipsPromptIsLeftOutWhenTheCanvasNoLongerHasIt() {
        val out = ErrorReport.redact("Video Rcvd: P:a red fox runs Size:832x480x49 Seed:7 I2V:1 Control:0 Ref:0", listOf("something else"))
        assertEquals("Video Rcvd: P:[prompt removed] Size:832x480x49 Seed:7 I2V:1 Control:0 Ref:0", out)
        assertEquals("Video Rcvd: P:[prompt removed]", ErrorReport.redact("Video Rcvd: P:a red fox", emptyList()))
    }

    @Before
    fun clean() = BackendProcess.output.clear()

    private val prompt = "一张充满生活电影感的成年男女双人插画，9:16竖构图，超清"
    private val negative = "blurry, low quality, distorted"

    private fun facts(tail: List<String>, exit: BackendProcess.Exit? = null) = ErrorReport.Facts(
        message = "generate: generate failed http -1. The backend stopped",
        nowMs = 10_000L,
        version = "1.6.068 (168)",
        device = "Xiaomi 25010PN30C",
        android = "15 (API 35)",
        chip = "SM8750 · HTP v79",
        ramTotal = 16_000_000_000L,
        ramAvailable = 9_000_000_000L,
        storageFree = 50_000_000_000L,
        model = "darkBeast [darkbeast] · ZIMAGE · dit",
        modelFiles = listOf("dit.safetensors" to 6_000_000_000L),
        backendRunning = false,
        backendExit = exit,
        backendTail = tail,
        appLog = listOf("run  prompt  cached · ${prompt.take(14)}…"),
        failure = ErrorReport.Failure(9_000L, "java.io.EOFException\n\tat okio.RealBufferedSource"),
    )

    @Test
    fun theBackendsRequestLineLosesBothPrompts() {
        val line = "Req Rcvd: P:$prompt NP:$negative S:8 CFG:1 Seed:1312268168 Size:768x1344"
        val out = ErrorReport.redact(line, emptyList())
        assertFalse(out, out.contains(prompt))
        assertFalse(out, out.contains(negative))
        assertTrue("the rest is evidence and stays: $out", out.contains("S:8 CFG:1 Seed:1312268168 Size:768x1344"))
    }

    /** ⚠ A prompt with a newline spills onto lines with no marker on them. */
    @Test
    fun aMultiLinePromptIsRemovedWhereverItSpills() {
        val twoLines = "first line of a long prompt\nsecond line, also private"
        val out = listOf("Req Rcvd: P:first line of a long prompt", "second line, also private NP: S:8")
            .map { ErrorReport.redact(it, listOf(twoLines)) }
        out.forEach { assertFalse(it, it.contains("private") || it.contains("long prompt")) }
        assertTrue(out[1], out[1].contains("S:8"))
    }

    private val engine = "   900.0ms [ ERROR ] [dit] ggml.c:123  - GGML_ASSERT failed"

    /** ⚠ An OLDER prompt with line breaks is on no canvas: its later lines stayed in the report, a picture's and a clip's. */
    @Test
    fun anOlderPromptsLaterLinesAreRemovedToo() {
        val picture = ErrorReport.redactLog(
            listOf("exec: core", "Req Rcvd: P:a private first line", "", "a private S:5 second", engine, "third NP:private", "too S:8 CFG:1 Seed:7 Size:768x1344", "after", "[exited 134]"),
            listOf("what the canvas says now"),
        )
        assertEquals(
            listOf("exec: core", "Req Rcvd: P:[prompt removed] NP:[prompt removed] S:8 CFG:1 Seed:7 Size:768x1344", engine, "after", "[exited 134]"),
            picture,
        )
        val clip = ErrorReport.redactLog(listOf("Video Rcvd: P:private one", "private two Size:832x480x49 Seed:7 I2V:1", "after"), emptyList())
        assertEquals(listOf("Video Rcvd: P:[prompt removed] Size:832x480x49 Seed:7 I2V:1", "after"), clip)
        val text = ErrorReport.render(facts(listOf("Req Rcvd: P:private one", "private two NP: S:8 CFG:1")), emptyList())
        assertFalse(text, "private" in text)
        assertTrue(text, "S:8 CFG:1" in text)
    }

    /** ⭐ The tokenizer writes the whole prompt again: an older one with line breaks stayed in the report through it. */
    @Test
    fun anOlderPromptIsRemovedFromTheTokenizersEchoToo() {
        val head = "12.0ms [ DEBUG ] [dit] bpe_tokenizer.cpp:208 - split prompt"
        val split = ErrorReport.redactLog(
            listOf("Req Rcvd: P:x NP: S:8 CFG:1", "$head \"private one", "private [two]", "private three\" to 89 tokens [\"private\", \"four\"]", "after"), emptyList(),
        )
        assertEquals(listOf("$head [prompt removed] [***]", "[prompt removed] to 89 tokens [***]", "after"), split.drop(1))
        val info = "6103.4ms [ INFO ] [dit] conditioner.hpp:1742 - parse"
        val parse = ErrorReport.redactLog(
            listOf("Req Rcvd: P:x NP: S:8 CFG:1", "$info 'private one", "private two' to [['private one", "private [two]", "private three', 1], ]", engine, "after"), emptyList(),
        )
        assertEquals(listOf("$info [prompt removed] [***]", "[prompt removed] to [***]", engine, "after"), parse.drop(1))
        // One that never reached its end (a crash in the tokenizer) does not swallow the exit.
        assertEquals(
            listOf("$head [prompt removed] [***]", "[exited 134]"),
            ErrorReport.redactLog(listOf("$head \"private one", "private two", "[exited 134]"), emptyList()),
        )
        // On one line, what follows stays.
        assertEquals("after", ErrorReport.redactLog(listOf("$head \"private\" to 2 tokens [\"private\"]", "after"), emptyList()).last())
        assertEquals("after", ErrorReport.redactLog(listOf("$info 'private' to [['private', 1], ]", "after"), emptyList()).last())
        // A log cut inside the echo.
        assertEquals(
            listOf("[prompt removed] to 89 tokens [***]", "after"),
            ErrorReport.redactLog(listOf("private two", "private three\" to 89 tokens [\"private\"]", "after"), emptyList()),
        )
        // …and inside its token list, which holds the prompt again: `parse`'s, and the T5 form's.
        assertEquals(
            listOf("[prompt removed]", engine, "after"),
            ErrorReport.redactLog(listOf("private [two]", "private three', 1], ]", engine, "after"), emptyList()),
        )
        assertEquals(
            listOf("[prompt removed]", engine, "after"),
            ErrorReport.redactLog(listOf("private two", "\"private\", \"three\"]", engine, "after"), emptyList()),
        )
    }

    /** ⚠ The log holds 400 lines: it can start in the middle of a prompt. One that ends in a prompt keeps the exit after it. */
    @Test
    fun aLogCutInsideAPromptShowsNoneOfIt() {
        assertEquals(
            listOf(engine, "[prompt removed] S:8 CFG:1 Seed:7", "after"),
            ErrorReport.redactLog(listOf("private two", engine, "private three NP: S:8 CFG:1 Seed:7", "after"), emptyList()),
        )
        assertEquals(
            listOf("Req Rcvd: P:[prompt removed] NP:[prompt removed]", "[exited 137]", "exec: core", "ready"),
            ErrorReport.redactLog(listOf("Req Rcvd: P:private one", "private two", "[exited 137]", "exec: core", "ready"), emptyList()),
        )
        // ⚠ The control: a log with no request in it is left alone.
        val plain = listOf("loading", engine, "ready")
        assertEquals(plain, ErrorReport.redactLog(plain, emptyList()))
    }

    /** ⭐ The user, 2026-12-19: a run that did not fail has a full log, never an "error:" line. */
    @Test
    fun aRunThatDidNotFailHasNoErrorLine() {
        val ok = ErrorReport.render(facts(emptyList()).copy(message = null), listOf(prompt))
        assertTrue(ok, ok.startsWith("Nightmare full log\n"))
        assertFalse(ok, ok.lines().any { it.startsWith("error:") })
        val failed = ErrorReport.render(facts(emptyList()), listOf(prompt))
        assertTrue(failed, failed.startsWith("Nightmare error report\n"))
        assertTrue(failed, "error: generate: generate failed http -1" in failed)
    }

    /** ⭐ A log kept with a result by an older version, in any language, reads as the full log it is; a new one is untouched. */
    @Test
    fun anOlderKeptLogLosesItsErrorLine() {
        val ok = ErrorReport.render(facts(listOf("error: a backend line stays")).copy(message = null), emptyList())
        for (said in listOf("A report of this run (it did not fail)", "本次运行的报告（没有出错）")) {
            val old = ErrorReport.render(facts(listOf("error: a backend line stays")).copy(message = said), emptyList())
            assertEquals(ok, ErrorReport.asFullLog(old))
        }
        assertEquals(ok, ErrorReport.asFullLog(ok))
    }

    /** ⚠⚠ The run log CLIPS a prompt with `…`; an exact match would miss it. */
    @Test
    fun aClippedPromptInTheRunLogIsRemoved() {
        val out = ErrorReport.redact("prompt  cached · ${prompt.take(14)}…  done", listOf(prompt))
        assertFalse(out, out.contains(prompt.take(12)))
        assertTrue(out, out.endsWith("done"))
    }

    @Test
    fun theReportCarriesTheEvidenceAndNoPrompt() {
        val text = ErrorReport.render(
            facts(
                tail = listOf(
                    "exec: libstable_diffusion_core.so --type zimage",
                    "Req Rcvd: P:$prompt NP:$negative S:8 CFG:1",
                    "   900.0ms [ ERROR ] [dit] ggml.c:123  - GGML_ASSERT failed",
                    "[exited 134]",
                ),
                exit = BackendProcess.Exit(134, 8_000L, byApp = false, pid = 1),
            ),
            listOf(prompt, negative),
        )
        assertFalse(text, text.contains(prompt.take(12)))
        assertFalse(text, text.contains(negative))
        assertTrue(text, text.contains("GGML_ASSERT failed"))
        assertTrue(text, text.contains("java.io.EOFException"))
        assertTrue(text, text.contains("SIGABRT"))
        assertTrue(text, text.contains("dit.safetensors"))
        assertTrue(text, text.contains("16.00 GB total"))
    }

    /** ⭐ Walkthrough 1.6.424, item 8: which build, beside the version. */
    @Test
    fun theHeaderNamesTheBuild() {
        assertTrue(ErrorReport.render(facts(emptyList()).copy(store = ErrorReport.storeName(play = false)), emptyList()).contains("app: 1.6.068 (168) · GitHub build\n"))
        assertTrue(ErrorReport.render(facts(emptyList()).copy(store = ErrorReport.storeName(play = true)), emptyList()).contains("app: 1.6.068 (168) · build B\n"))
    }

    /** ⭐ Item 7: a picture run says its mode, engine, memory and whether its decode was done again. */
    @Test
    fun aPictureRunSaysWhatItUsed() {
        val part = RunFacts.Part(
            "Krea 2", "NPU INT8", listOf("1024x1024", "8 steps", "seed 42"), modelId = "krea2", engine = "dit-engine-abi111-fuse173",
            memory = listOf("streamed, 6.5 GiB at a time"), backend = true, dit = true,
        )
        val text = ErrorReport.render(facts(listOf("exec: x")).copy(run = RunFacts.Snapshot(listOf(part))), emptyList())
        assertTrue(text, text.contains("Krea 2 [krea2] · NPU INT8 · 1024x1024 · 8 steps · seed 42"))
        assertTrue(text, text.contains("engine: dit-engine-abi111-fuse173"))
        assertTrue(text, text.contains("memory: streamed, 6.5 GiB at a time"))
        assertTrue(text, text.contains("decode check: nothing to redo"))
        assertTrue("the backend ran it, so its log is this run's", text.contains("exec: x"))
        val again = ErrorReport.render(
            facts(emptyList()).copy(run = RunFacts.Snapshot(listOf(part), decodeCheck = "krea2 1024x1024: static in 60 cells")), emptyList(),
        )
        assertTrue(again, again.contains("decode check: krea2 1024x1024: static in 60 cells"))
        // ⭐ GitHub #260: each line of the double decode, with the chip in it.
        assertTrue(text, !text.contains("decode twice"))
        val twice = ErrorReport.render(
            facts(emptyList()).copy(
                chip = "SM8650 · HTP v75 (measured) · VTCM 8 MB",
                run = RunFacts.Snapshot(listOf(part), decodeTwice = listOf("place 1: x 473 to 482, y 169 to 178, up to 91 of 255", "qwen_image_2_1 768x1152: both decodes are equal")),
            ), emptyList(),
        )
        assertTrue(twice, twice.contains("  decode twice (SM8650, HTP v75 (measured)): place 1: x 473 to 482, y 169 to 178, up to 91 of 255\n"))
        assertTrue(twice, twice.contains("  decode twice (SM8650, HTP v75 (measured)): qwen_image_2_1 768x1152: both decodes are equal\n"))
    }

    /** ⭐ GitHub #219: a video of one flat colour says what was seen in place of "nothing to redo", beside the engine's own words. */
    @Test
    fun aFlatClipIsSaidInTheDecodeCheckLine() {
        val wan = RunFacts.Part("Wan 2.2 Turbo", "NPU INT8", listOf("320x320", "25 frames"), modelId = "wan22_ti2v_turbo", backend = true, dit = true)
        val flat = "every frame checked came out as one colour (RGB 0, 0, 0; 5 of 25 frames read)"
        val text = ErrorReport.render(facts(emptyList()).copy(run = RunFacts.Snapshot(listOf(wan), flatClip = flat)), emptyList())
        assertTrue(text, text.contains("decode check: $flat\n"))
        assertTrue(text, !text.contains("nothing to redo"))
        val both = ErrorReport.render(
            facts(emptyList()).copy(run = RunFacts.Snapshot(listOf(wan), decodeCheck = "wan 320x320: static in 3 cells", flatClip = flat)), emptyList(),
        )
        assertTrue(both, both.contains("decode check: wan 320x320: static in 3 cells; $flat"))
        // ⭐ GitHub #246
        val tiles = "tile check: worst 74 of 255 (limit 60), 1 piece decoded again, taken"
        val h3 = ErrorReport.render(facts(emptyList()).copy(run = RunFacts.Snapshot(listOf(wan), tileChecks = listOf(tiles))), emptyList())
        assertTrue(h3, h3.contains("  decode check: nothing to redo\n  $tiles\n"))
    }

    /** ⚠ A song's report named the last PICTURE model and carried that model's backend log, with nothing of the music engine's. */
    @Test
    fun aSongsReportCarriesTheMusicEngineAndNotThePictureModels() {
        val song = RunFacts.Part("ACE-Music V1 Flash", "NPU", listOf("30 s", "15 steps"), engine = "flash-ci-1")
        val text = ErrorReport.render(
            facts(listOf("exec: libstable_diffusion_core.so --type krea2")).copy(
                model = "ACE-Music V1 Flash",
                run = RunFacts.Snapshot(listOf(song), engineLog = listOf("[ace_music.placement] lm -> HTP0 (Hexagon)", "we left the city before the dawn")),
            ),
            listOf("we left the city before the dawn\nthe windows open"),
        )
        assertTrue(text, text.contains("[ace_music.placement] lm -> HTP0 (Hexagon)"))
        assertTrue(text, text.contains("backend: not used by this run"))
        assertFalse(text, text.contains("--type krea2"))
        assertFalse("no decode check on a song", text.contains("decode check"))
        assertFalse("the lyrics stay on the phone", text.contains("left the city"))
    }

    // ---- the backend's exit, which is all an lmkd kill leaves ---------------

    @Test
    fun signalsAreNamed() {
        assertTrue(BackendProcess.describeExit(137)!!.contains("memory"))
        assertTrue(BackendProcess.describeExit(134)!!.contains("SIGABRT"))
        assertTrue(BackendProcess.describeExit(139)!!.contains("SIGSEGV"))
        assertTrue(BackendProcess.describeExit(132)!!.contains("CPU instruction"))
        assertEquals("killed by signal 1", BackendProcess.describeExit(129))
        assertNull(BackendProcess.describeExit(0))
    }

    /** ⚠ [BackendProcess.stop]'s own kill is not a crash and must not read as one. */
    @Test
    fun anExitTheAppAskedForExplainsNothing() {
        assertNull(BackendProcess.exitMeaning(BackendProcess.Exit(137, 0L, byApp = true, pid = 1)))
        assertTrue(BackendProcess.exitMeaning(BackendProcess.Exit(137, 0L, byApp = false, pid = 1))!!.contains("memory"))
    }

    /**
     * ⚠⚠ The root cause is the newest LAUNCH's first error. The buffer spans
     * launches, and an earlier launch's error used to be reported for this one.
     */
    @Test
    fun anEarlierLaunchesErrorIsNotThisOnes() {
        listOf(
            "exec: first launch",
            "   1.0ms [ ERROR ] [dit] a.cpp:1  - the old failure",
            "[exited 1]",
            "exec: second launch",
            "   2.0ms [ ERROR ] [dit] b.cpp:2  - the new failure",
        ).forEach { BackendProcess.output.addFirst(it) }
        assertEquals("the new failure", BackendProcess.failureReason())
    }
}
