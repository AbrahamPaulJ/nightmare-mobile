package com.abrah.nightmare

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ The two logs' one source ([RunFacts]): a line in one format for every family, and no engine line in the live log. */
class RunFactsTest {

    @After fun clean() = RunFacts.begin(Graph(emptyList()))

    private fun flow(vararg params: Pair<String, String>) = Graph(listOf(Node("n", "core.prompt", mapOf(*params))))

    @Test
    fun aPicturesLineNamesItsModeSizeStepsAndSeed() {
        val p = RunFacts.picture(1024, 768, "8", "1.0", "euler", "42", denoise = null, loras = LoraSpec.format(listOf(LoraSpec.Entry("detail.safetensors", 0.8))))
        assertEquals(
            "Krea 2 · NPU INT8 · 1024x768 · 8 steps · cfg 1 · euler · seed 42 · LoRA detail 0.8",
            RunFacts.Part("Krea 2", "NPU INT8", p).line,
        )
        assertEquals("no mode known, no gap", "m · 64x64", RunFacts.Part("m", null, RunFacts.picture(64, 64, "", null, null, "")).line)
        assertTrue("denoise 0.65" in RunFacts.picture(64, 64, "20", "7", null, "1", denoise = "0.65"))
        assertFalse("full denoise is no news", RunFacts.picture(64, 64, "20", "7", null, "1", denoise = "1.0").any { "denoise" in it })
    }

    @Test
    fun aClipsLoraPathLosesItsFolderAndExpert() {
        assertEquals("LoRA walk 0.8, style 1", RunFacts.loras(listOf("high:/sdcard/l/walk.safetensors" to 0.8, "/sdcard/l/style.safetensors" to 1.0)))
        assertNull(RunFacts.loras(emptyList<Pair<String, Double>>()))
    }

    @Test
    fun theModeIsNamedAsRunOnNamesIt() {
        assertEquals("NPU INT8", RunFacts.modeName("NPU, INT8 HMX"))
        assertEquals("GPU", RunFacts.modeName("GPU"))
        assertEquals("NPU INT8", BackendProcess.launchedMode("NPU, INT8 HMX", mapOf(BackendProcess.W8A8_KEY to "1")))
        assertEquals("Diagnose's control starts in 16-bit", "NPU", BackendProcess.launchedMode("NPU, INT8 HMX", emptyMap()))
    }

    @Test
    fun theMemoryLineFollowsThePlan() {
        val whole = DitMemoryPlan.Plan(null, null, allDisk = false, vaeTile = null, refCapPixels = null, keepDit = true)
        val moss = "stays loaded for the same prompt, a new prompt reads it again"
        assertEquals(listOf("loaded whole", moss), RunFacts.ditMemory(whole))
        assertEquals("Anima keeps its encoder too", listOf("loaded whole", "stays loaded between pictures"), RunFacts.ditMemory(whole.copy(keepDit = false), keepsRunners = true))
        assertEquals(
            listOf("loaded whole", "10.7 GB free at launch, 9.4 needed to load it whole", moss),
            RunFacts.ditMemory(whole.copy(wholeNeeds = 9_400_000_000L), availBytes = 10_700_000_000L),
        )
        val streamed = DitMemoryPlan.Plan("2.75", "2.75", allDisk = true, vaeTile = 64, refCapPixels = 524_288)
        assertEquals(
            listOf("streamed, 2.75 GiB at a time", "weights read from storage for each stage", "decoded in tiles", "references at 0.5 MP at most", "Spectrum on"),
            RunFacts.ditMemory(streamed, spectrum = true),
        )
        assertTrue("low RAM" in RunFacts.qnnMemory(true).single())
    }

    @Test
    fun aRunStartsClean() {
        RunFacts.begin(flow("prompt" to "a cat"))
        RunFacts.add(RunFacts.Part("A"))
        RunFacts.engineLine("x")
        RunFacts.backendLine("1ms [ WARN ] [dit] sd.cpp:2 - decode check: krea2 1024x1024: static in 60 cells, 0 in the second pass, second pass kept")
        assertTrue(RunFacts.decodedTwice())
        // ⭐ GitHub #219: a flat clip's words are this run's only.
        RunFacts.flatClip("every frame checked came out as one colour (RGB 0, 0, 0; 5 of 25 frames read)")
        assertTrue(RunFacts.snapshot().flatClip!!.startsWith("every frame checked"))
        RunFacts.begin(flow())
        assertEquals(RunFacts.Snapshot(), RunFacts.snapshot())
        assertFalse(RunFacts.decodedTwice())
        assertTrue(RunFacts.privateTexts().isEmpty())
    }

    /** ⭐ GitHub #246: the engine's own line (`dit/342`, the first as the S25 printed it) in the report's words, one for each part, and gone with the next run. */
    @Test
    fun h3sTileCheckIsSaidForEachPart() {
        fun line(worst: String, again: Int, taken: Int) =
            "1ms [  INFO ] [dit] minimax_h3_vae.hpp:896  - tile check: 2 pieces, tiles differ by $worst of 255 at most, limit 60.0; $again decoded again, $taken replaced, 33.8 at most after that"
        RunFacts.begin(flow())
        listOf(line("33.8", 0, 0), line("74.2", 1, 1), line("74.2", 1, 0), line("88.0", 2, 1), line("inf", 2, 2), "decode check: something else").forEach(RunFacts::backendLine)
        val said = listOf(
            "tile check: worst 34 of 255 (limit 60)",
            "tile check: worst 74 of 255 (limit 60), 1 piece decoded again, taken",
            "tile check: worst 74 of 255 (limit 60), 1 piece decoded again, no better",
            "tile check: worst 88 of 255 (limit 60), 2 pieces decoded again, 1 taken, the others no better",
            "tile check: worst inf of 255 (limit 60), 2 pieces decoded again, taken",
        )
        assertEquals(said, RunFacts.snapshot().tileChecks)
        RunFacts.begin(flow())
        assertEquals(emptyList<String>(), RunFacts.snapshot().tileChecks)
    }

    /**
     * ⭐ GitHub #219, the engine's flat check (`dit/250`, `notes/gh219-7gen4-black-video-2026-12-24.md` §7): its FLAT line is not a
     * static decode, and with it in the report the app's own words are left out, so one colour is said once. Kept when a later
     * decode check line takes the kept line's place.
     */
    @Test
    fun theEnginesFlatLineIsSaidOnceAndIsNotStatic() {
        RunFacts.begin(flow())
        val engine = "wan22_ti2v_turbo 320x320: FLAT, 25 frame(s) of one colour, spread 0"
        RunFacts.backendLine("1ms [ WARN ] [dit] sd.cpp:2 - decode check: $engine")
        assertFalse("one colour was not decoded again", RunFacts.decodedTwice())
        RunFacts.flatClip("every frame checked came out as one colour (RGB 0, 0, 0; 5 of 25 frames read)")
        assertEquals(engine, RunFacts.snapshot().decodeCheck)
        assertEquals("the engine's line is already in decodeCheck", null, RunFacts.snapshot().flatClip)
        RunFacts.backendLine("decode check: wan22_ti2v_turbo 320x320: static in 3 cells, 0 in the second pass, second pass kept")
        assertEquals(engine, RunFacts.snapshot().flatClip)
        // ⚠ An engine without dit/250: the app's words alone.
        RunFacts.begin(flow())
        RunFacts.flatClip("every frame checked came out as one colour (RGB 0, 0, 0; 5 of 25 frames read)")
        assertTrue(RunFacts.snapshot().flatClip!!.startsWith("every frame checked"))
        RunFacts.begin(flow())
    }

    /** ⭐ GitHub #260, #202: the engine's own words (`dit/341`) for three pictures of one run, the second with a fault in its first decode. */
    @Test
    fun whatTwoDecodesSaidIsKeptForEachPicture() {
        RunFacts.begin(flow())
        val equal = "qwen_image_2_1 768x1152: both decodes are equal, 20.9 s for the second"
        val place = "place 1: x 473 to 482, y 169 to 178, up to 91 of 255"
        val differ = "qwen_image_2_1 768x1152: the decodes DIFFER in 4 blocks, 1 places; by the third the first was wrong in 4, the second in 0, " +
            "all three differ in 0 (the first is kept there); 41.8 s more"
        RunFacts.backendLine("92389.5ms [  INFO ] [dit] diffusion_engine.cpp:3124 - decode twice: $equal")
        assertFalse(RunFacts.takeDecodesDiffered())
        RunFacts.backendLine("1ms [ WARN ] [dit] diffusion_engine.cpp:3129 - decode twice: $place")
        RunFacts.backendLine("1ms [ WARN ] [dit] diffusion_engine.cpp:3143 - decode twice: $differ")
        assertTrue(RunFacts.takeDecodesDiffered())
        assertFalse("said once", RunFacts.takeDecodesDiffered())
        RunFacts.backendLine("decode twice: $equal")
        assertEquals(listOf(equal, place, differ, equal), RunFacts.snapshot().decodeTwice)
        assertFalse("not the static check's line", RunFacts.decodedTwice())
        assertNull(RunFacts.snapshot().decodeCheck)
        RunFacts.begin(flow())
        assertTrue(RunFacts.snapshot().decodeTwice.isEmpty())
    }

    /** ⭐ A difference is said of what was drawn when it came: a picture, its redrawn face, a second node, or nothing when that render failed. */
    @Test
    fun aDifferenceIsSaidOfItsOwnPicture() {
        RunFacts.begin(flow())
        val said = mutableListOf<String>()
        fun differ() = RunFacts.backendLine("decode twice: qwen_image_2_1 1024x1024: the decodes DIFFER in 4 blocks, 1 places; the first is kept")
        fun equal() = RunFacts.backendLine("decode twice: qwen_image_2_1 1024x1024: both decodes are equal, 8.0 s for the second")
        fun draw(name: String, line: () -> Unit) = RunFacts.sayingDecodes({ said += name }) { line(); name }
        assertEquals("the picture comes back", "first node", draw("first node") { equal() })
        draw("its face") { equal(); differ(); equal() }
        draw("second node") { equal() }
        assertEquals(listOf("its face"), said)
        draw("second node again") { differ() }
        draw("its face, clean") { equal() }
        assertEquals(listOf("its face", "second node again"), said)
        runCatching { draw("failed") { differ(); error("the render failed") } }
        draw("the next one") { equal() }
        differ()  // an enlargement between the two, which asks nobody
        draw("its face, last") { equal() }
        assertEquals(listOf("its face", "second node again"), said)
        RunFacts.begin(flow())
    }

    /** ⚠ A picture cancelled in its decode goes on in the engine while the next Run waits: what it says then is not the new picture's. */
    @Test
    fun aCancelledPicturesDecodesAreNotTheNextOnes() {
        RunFacts.begin(flow())
        val said = mutableListOf<String>()
        val size = "qwen_image_2_1 1024x1024"
        fun differ() = RunFacts.backendLine("decode twice: $size: the decodes DIFFER in 4 blocks, 1 places; the first is kept")
        fun equal() = RunFacts.backendLine("decode twice: $size: both decodes are equal, 8.0 s for the second")
        fun starts() = RunFacts.backendLine("12.1ms [  INFO ] [dit] image.cpp:1110 - generate_image 1024x1024")
        fun ends() = RunFacts.backendLine("12.1ms [  INFO ] [dit] image.cpp:1349 - generate_image completed in 91.45s")
        fun draw(name: String, lines: () -> Unit) = RunFacts.sayingDecodes({ said += name }) { lines() }
        draw("the new picture") { differ(); ends(); starts(); equal(); ends() }
        assertTrue("$said", said.isEmpty())
        assertEquals("the old picture's line is not this run's", 1, RunFacts.snapshot().decodeTwice.size)
        draw("two faces") { starts(); differ(); ends(); starts(); equal(); ends() }
        assertEquals("the second face does not wipe the first", listOf("two faces"), said)
        assertEquals(3, RunFacts.snapshot().decodeTwice.size)
        draw("one that differs") { starts(); differ(); ends() }
        assertEquals(listOf("two faces", "one that differs"), said)
        RunFacts.begin(flow())
    }

    /** ⭐ The full log's times of a finished picture; the backend's two lines count whenever they land. */
    @Test
    fun aPicturesWayToTheCanvasIsTimedOnce() {
        RunFacts.begin(flow())
        RunFacts.backendLine("Enc time: 9ms")
        assertNull("nothing was asked for", RunFacts.pictureShown(5_000_000))
        RunFacts.pictureAsked()
        assertNull("asked for, not here yet", RunFacts.pictureShown(5_000_000))
        assertTrue(RunFacts.snapshot().pictureTimes.isEmpty())
        RunFacts.backendLine("Enc time: 480ms")
        RunFacts.pictureTime { width = 1024; height = 768; arrivedNanos = 1_000_000; unpackMs = 30; checkMs = 8 }
        RunFacts.pictureTime { decodeMs = 40; storeMs = 12 }
        RunFacts.pictureShown(121_000_000)
        RunFacts.backendLine("Image send time: 38ms, size: 2463420 bytes")
        assertEquals(
            "1024x768: packed 480 ms, sent 38 ms, unpacked 30 ms, checked 8 ms, decoded 40 ms, stored 12 ms, on the canvas, from its arrival 120 ms",
            RunFacts.snapshot().pictureTimes.single(),
        )
        assertNull("a second Output showing it does not count again", RunFacts.pictureShown(999_000_000))
        RunFacts.begin(flow())
        assertTrue(RunFacts.snapshot().pictureTimes.isEmpty())
    }

    /** ⚠ A picture that is meant to be static decodes the same twice: the full log keeps the line, the live one says nothing. */
    @Test
    fun twoPassesThatAgreeAreNotSaid() {
        RunFacts.backendLine("decode check: krea2 64x64: looks like static in 60 cells, but both passes agree, first pass kept")
        assertFalse(RunFacts.decodedTwice())
        assertTrue(RunFacts.snapshot().decodeCheck!!.startsWith("krea2 64x64"))
    }

    @Test
    fun theEngineLogDropsCountersAndWhatThePersonWrote() {
        listOf(
            "[ace_music.progress] music 25/750", "[DiT] Step 3/8 t=0.9", "[Registry] a.gguf -> LM", "  ",
            "[Request] caption: An upbeat pop song", "caption: A polished synth-pop track", "lyrics=[Verse] la la",
            "[ace_music.placement] lm -> HTP0 (Hexagon)",
        ).forEach(RunFacts::engineLine)
        assertEquals(
            listOf("[Request] caption: [removed]", "caption: [removed]", "lyrics= [removed]", "[ace_music.placement] lm -> HTP0 (Hexagon)"),
            RunFacts.snapshot().engineLog,
        )
    }

    /** ⚠ Only prompts were removed from a report; lyrics, a score and a layout are the person's words too. */
    @Test
    fun lyricsScoresAndLayoutsArePrivate() {
        val g = flow("prompt" to "p", "lyrics" to "l", "score" to "s", "layout" to "y", "steps" to "8", "part_prompts" to "q")
        assertEquals(setOf("p", "l", "s", "y", "q"), RunFacts.privateTexts(g).toSet())
    }

    @Test
    fun theFirstVideoPipelineKeepsItsStagesAndLosesItsNumbers() {
        assertEquals("4/6 MMDiT 18 calls", RunFacts.videoLine("[4/6] MMDiT 18 calls"))
        assertEquals("encoded 16/49", RunFacts.videoLine("      encoded 16/49"))
        for (raw in listOf(
            "      [t] rss after clip        812.0 MB", "      t5 ids[0..7] = 3,9", "      unit 2 done  rms 0.9981", "      encoder c2.qti.avc.encoder",
            "      context 12288 floats", "      encoder_hidden_states [1,77,2048]  pooled [1,1280]", "",
        )) assertNull(raw, RunFacts.videoLine(raw))
    }

    /** ⭐ The lowest free memory is said at the end of a run the backend drew, and kept for its report. */
    @Test
    fun theLowestFreeMemoryIsSaidAndKept() {
        assertEquals("nothing drawn", null, RunFacts.ended(900))
        RunFacts.add(RunFacts.Part("FLUX.2 Klein 4B", backend = true))
        assertEquals("not sampled", null, RunFacts.ended(null))
        assertEquals("lowest free memory: 0.9 GB", RunFacts.ended(900))
        assertEquals(900L, RunFacts.snapshot().lowestFreeMb)
        RunFacts.begin(Graph(emptyList()))
        assertEquals(null, RunFacts.snapshot().lowestFreeMb)
    }
}
