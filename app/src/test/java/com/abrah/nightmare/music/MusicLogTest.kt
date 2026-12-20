package com.abrah.nightmare.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Item 10 of the 1.6.424 walkthrough: every music engine gives the live log the same short lines, never its own. */
class MusicLogTest {

    /** What the live log gets from an engine's output, as `MusicNode.runEngine` feeds it: (second, line) pairs. */
    private fun live(vararg lines: Pair<Double, String>): List<String> {
        var t = 0.0
        val said = mutableListOf<String>()
        val clock = MusicLog.StageClock({ (t * 1000).toLong() }) { said += it }
        val plans = HashSet<String>()
        for ((at, l) in lines) {
            t = at
            MusicAudio.stageOf(l)?.let(clock::on)
            MusicLog.planLine(l)?.let { if (plans.add(it)) said += it }
        }
        clock.end()
        return said
    }

    /** ⚠ The S25's own output of a 30 s Flash song (2026-12-19, 03:20:46), the one that filled the live log with placement lines. */
    @Test
    fun flashSaysItsStagesAndNoneOfItsEngineLines() {
        val said = live(
            5.6 to "[ace_music.placement] lm -> HTP0 (Hexagon)",
            5.6 to "[ace_music.placement] decoder -> HTP0 (Hexagon) + CPU fallback (CPU, 4 threads, max 1.000000 GFLOP per evaluation)",
            5.6 to "[ace_music.placement] decoder tile 128 frames, im2col budget upstream's; modules loaded per stage and freed after it (sequential_modules)",
            9.2 to "[ace_music.memory] lm loaded: VmRSS 1387 MB, VmSwap 0 MB, DMA-BUF 754 MB",
            23.3 to "[ace_music.memory] text towers loaded: VmRSS 2900 MB, VmSwap 0 MB, DMA-BUF 831 MB",
            30.0 to "[ace_music.progress] music 25/750",
            60.0 to "[ace_music.progress] music 750/750",
            65.6 to "[ace_music.placement] dit (750 frames, 1026 tokens): 1721 nodes, 1711 on HTP0, 10 on CPU, 7 splits",
            65.6 to "[ace_music.progress] dit 1/15",
            89.3 to "[ace_music.progress] dit 15/15",
            91.1 to "[ace_music.placement] decoder (128 frames): 76 nodes, 75 on HTP0, 1 on CPU, 1 splits",
            109.6 to "[ace_music.memory] window decoded: VmRSS 121 MB, VmSwap 133 MB, DMA-BUF 1962 MB",
        )
        assertEquals(
            listOf("read the description in 6.7 s", "wrote the melody in 35.6 s", "composed in 25.5 s", "rendered the sound in 18.5 s"), said,
        )
    }

    @Test
    fun aceStepSaysTheSameStagesAndItsPlan() {
        val said = live(
            0.0 to "[LM-Phase1] Prefill 766ms, 100 tokens, N=1, CFG=1.00",
            4.0 to "bpm: 83", 4.0 to "keyscale: G minor", 4.0 to "timesignature: 4",
            5.0 to "[LM-Phase2] Prefill 80ms (shared, 1 cond + 1 uncond)", 5.5 to "bpm: 83",
            20.0 to "[Ace-LM] Total 20000 ms",
            21.0 to "[Load] TextEncoder backend: HTP0 (CPU threads: 8)",
            22.0 to "[DiT] Step 1/8 t=1.000", 30.0 to "[DiT-Generate] Total: 8000.0 ms (8000.0 ms/sample)",
            31.0 to "[VAE] Tiled decode: 12 tiles (chunk=256, overlap=12, stride=232)", 41.0 to "[WAV] Wrote x.wav", 41.2 to "[Ace-Synth] All done",
        )
        assertEquals(
            listOf(
                "the plan: 83 bpm", "the plan: G minor", "planned the song in 5.0 s", "wrote the melody in 16.0 s", "read the description in 1.0 s",
                "composed in 9.0 s", "rendered the sound in 10.0 s",
            ),
            said,
        )
        assertTrue("no engine tag reaches the live log", said.none { '[' in it })
    }

    /** ⭐ YuE2's own counters (yue2.cpp `generate.h`, `nar.h`) were never read: its run showed no progress at all. */
    @Test
    fun yue2SaysTheSameStages() {
        assertEquals(MusicAudio.Stage.Composing(3, 32), MusicAudio.stageOf("[NAR] Step 3/32, 877 ms"))
        assertEquals(MusicAudio.Stage.Melody(100, 750), MusicAudio.stageOf("[AR] Semantic 100/750"))
        val said = live(
            0.0 to "[AR] Score prefill: 120 ms, CFG=1.00, top_k=0, budget=4096, songs=1, batch=1",
            10.0 to "[AR] Score 100/4096",
            20.0 to "[AR] Score song 0: end token at step 412",
            21.0 to "[AR] Semantic prefill: 130 ms, CFG=1.50, top_k=50, budget=750, songs=1, batch=2",
            50.0 to "[AR] Semantic 700/750",
            60.0 to "[NAR] Step 1/32, 880 ms", 88.0 to "[NAR] Step 32/32, 877 ms",
            89.0 to "[VAE] Tiled decode: 4 tiles (core=512, halo=16)", 99.0 to "[WAV] Wrote yue.wav: 1440000 samples, 48000 Hz, stereo",
            99.1 to "[Synth] Done: 30.0 s of audio, seeds 42 and 42 -> yue.wav",
        )
        assertEquals(listOf("wrote the score in 21.0 s", "wrote the melody in 39.0 s", "composed in 29.0 s", "rendered the sound in 10.0 s"), said)
    }

    /** ⚠ A cover's transcription opens by reading its WAV, which read as "writing the song". */
    @Test
    fun aCoverBeingReadIsNotASongBeingWritten() {
        assertNull(MusicAudio.stageOf("[WAV] Read buffer: 1323000 samples, 44100 Hz, 2 ch, 16 bit"))
        assertNull(MusicAudio.stageOf("[MP3] Read buffer: 1323000 samples, 44100 Hz, 2 ch"))
    }

    /** ⭐ TG-056: a song whose beat could not be followed is told apart from a transcriber that failed. */
    @Test
    fun aSongWithNoScoreIsNotAnEngineFailure() {
        assertTrue(MusicLog.noScore("[Transcribe] FATAL: no score: the beat could not be followed, 40 slips in 41 measures"))
        assertFalse(MusicLog.noScore("[Transcribe] FATAL: transcription failed"))
        assertFalse(MusicLog.noScore("[Transcribe] FATAL: cannot read /data/cover.wav"))
        assertFalse(MusicLog.noScore("[SheetSage] Repaired: 1 slips in 124 measures (beats: 1 added, 0 renumbered, 0 dropped), 0 of 700 notes and labels dropped"))
    }

    @Test
    fun onlyTheTempoAndTheKeyAreReadFromAPlan() {
        assertNull(MusicLog.planLine("bpm: N/A"))
        assertNull(MusicLog.planLine("caption: bpm: 83"))
        assertNull(MusicLog.planLine("[Request] bpm=83 dur=88 key=G major"))
    }

    /** ⭐ One order for every model: length, steps, seed, the model's own part, LoRAs. */
    @Test
    fun everyModelsParamsReadAlike() {
        val r = MusicAudio.Request(caption = "x", lyrics = "", seconds = 30, seed = 42, steps = 8)
        assertEquals(listOf("30 s", "8 steps", "seed 42", "planner on NPU"), MusicLog.params(r, "planner on ${MusicLog.where("HTP0")}"))
        assertEquals(listOf("30 s", "8 steps", "seed 42", "no score", "LoRA jazz 0.5"), MusicLog.params(r.copy(loras = listOf("jazz.safetensors" to 0.5)), "no score"))
        assertEquals("CPU", MusicLog.where("CPU"))
    }
}
