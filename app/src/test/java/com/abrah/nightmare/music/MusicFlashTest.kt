package com.abrah.nightmare.music

import com.abrah.nightmare.NeedsDownload
import com.abrah.nightmare.SdSampler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ ACE-Music V1 Flash in the app (`docs/MUSIC.md` §10): never on the CPU (its DiT there rebooted the S25 twice), only
 * the knobs it reads, its own steps and lengths, and the command line flash-ci's patches expect.
 */
class MusicFlashTest {

    @Test
    fun flashRunsOnlyOnTheNpusItIsBuiltForNeverOnTheCpu() {
        assertTrue("the S25", MusicModel.flashRuns(79, known = true))
        assertTrue(MusicModel.flashRuns(81, known = true))
        assertTrue("the 8 Gen 3", MusicModel.flashRuns(75, known = true))
        assertTrue("the 8 Gen 2, by name", MusicModel.flashRuns(73, known = true, gen2 = true))
        assertFalse("another v73, the 7+ Gen 3 too", MusicModel.flashRuns(73, known = true))
        assertFalse("an 8 Gen 2 whose NPU failed its self-test", MusicModel.flashRuns(73, known = true, noFp16Hmx = true, gen2 = true))
        assertFalse("music runs on the CPU there", MusicModel.flashRuns(69, known = true))
        assertFalse("an unknown chip would run it on the CPU: refused, unlike XL", MusicModel.flashRuns(79, known = false))
        assertTrue("XL keeps its own rule", MusicModel.xlRuns(68, known = false))
    }

    @Test
    fun flashAsksForItsOwnFileOnlyAndNothingWhereItCannotRun() {
        val f = MusicNode.FLASH
        assertEquals(NeedsDownload.MUSIC_FLASH, MusicNode.downloadFor(f, ace = true, xl = true, yue = true, xlRuns = true, flash = false, flashRuns = true))
        assertNull("installed", MusicNode.downloadFor(f, ace = false, xl = false, yue = false, xlRuns = true, flash = true, flashRuns = true))
        assertNull("no 4.9 GB prompt where it cannot run", MusicNode.downloadFor(f, ace = false, xl = false, yue = false, xlRuns = true, flash = false, flashRuns = false))
        assertEquals("the others are unchanged", NeedsDownload.MUSIC, MusicNode.downloadFor(MusicNode.TURBO, ace = false, xl = false, yue = false, xlRuns = true))
    }

    @Test
    fun theNodeShowsOnlyTheKnobsFlashReads() {
        val hidden = MusicNode.unusedKnobs(MusicNode.FLASH)
        for (k in listOf(MusicNode.BPM, MusicNode.KEY, MusicNode.PLANNER, MusicNode.SCORE, MusicNode.COVER, SdSampler.LORAS)) {
            assertTrue("$k hidden for Flash", k in hidden)
        }
        for (k in listOf(MusicNode.LYRICS, MusicNode.SECONDS, MusicNode.STEPS, "seed", MusicNode.MP3, MusicNode.MODEL)) {
            assertFalse("$k shown for Flash", k in hidden)
        }
        assertTrue("Flash is a Model choice", MusicNode.FLASH in MusicNode.widgets.first { it.name == MusicNode.MODEL }.options.orEmpty())
        assertEquals(MusicModel.FLASH_LABEL, MusicNode.modelLabel(MusicNode.FLASH))
        assertEquals("XL shows what ACE-Step shows but the LoRA row", MusicNode.unusedKnobs(MusicNode.TURBO) + SdSampler.LORAS, MusicNode.unusedKnobs(MusicNode.XL))
        assertFalse("ACE-Step still has its LoRA row", SdSampler.LORAS in MusicNode.unusedKnobs(MusicNode.TURBO))
    }

    @Test
    fun flashHasItsOwnStepsAndNoLoraButTheSameLengthsAndMp3() {
        val p = mapOf(
            MusicNode.MODEL to MusicNode.FLASH, MusicNode.SECONDS to "180", MusicNode.STEPS to "0",
            MusicNode.MP3 to "true", SdSampler.LORAS to "a.safetensors:1.0", "seed" to "7",
        )
        val r = MusicNode.requestOf(p, "jazz trio")
        assertTrue(r.flash)
        assertEquals("its own 15 when the knob says 0", MusicAudio.FLASH_STEPS, r.steps)
        assertTrue("its MP3 is made by the app", r.mp3)
        assertTrue(r.loras.isEmpty())
        // ⭐ The owner, 2026-12-19: Flash had 10, 30, 60 as chips beside its siblings' dropdown of 10 to 180.
        for (length in MusicNode.LENGTHS) for (m in listOf(MusicNode.TURBO, MusicNode.XL, MusicNode.YUE, MusicNode.FLASH)) {
            val q = MusicNode.requestOf(p + (MusicNode.MODEL to m) + (MusicNode.SECONDS to length), "x")
            assertEquals("$m makes what the list offers", length.toInt(), q.seconds)
            assertTrue("$m saves an MP3", q.mp3)
        }
        assertEquals("a typed step count wins", 20, MusicNode.requestOf(p + (MusicNode.STEPS to "20"), "x").steps)
    }

    @Test
    fun theCommandLineCarriesThePlacementAndOnlyWhatFlashReads() {
        val base = MusicAudio.Request(caption = " a piano trio ", lyrics = "", seconds = 10, seed = 5_000_000_000L, steps = 15, flash = true)
        val a = MusicAudio.flashArgs(base, "/m/flash.gguf", "/o/song.wav", threads = 8)
        fun after(flag: String, args: List<String> = a) = args[args.indexOf(flag) + 1]
        assertEquals("gen", after("--task"))
        assertEquals("ace_music", after("--family"))
        assertEquals("a piano trio", after("--text"))
        assertEquals("best", after("--backend"))
        assertEquals("never more than 4 CPU threads", "4", after("--threads"))
        assertEquals("the seed fits the engine's u32", (5_000_000_000L and 0xFFFF_FFFFL).toString(), after("--seed"))
        assertEquals(
            "its placement, and its parts one after another",
            listOf("exec_plan=" + MusicAudio.flashExecPlan(), "sequential_modules=true"),
            a.indices.filter { a[it] == "--session-option" }.map { a[it + 1] },
        )
        assertTrue(
            "the second try has the LM on the CPU",
            "exec_plan=" + MusicAudio.flashExecPlan(lmOnCpu = true) in MusicAudio.flashArgs(base, "m", "o", 4, lmOnCpu = true),
        )
        assertEquals("/o/song.wav", after("--out"))
        val options = a.indices.filter { a[it] == "--request-option" }.map { a[it + 1] }
        assertEquals(listOf("duration_sec=10", "num_inference_steps=15"), options)
        val sung = MusicAudio.flashArgs(base.copy(lyrics = "[Verse]\nla la"), "m", "o", 4)
        assertTrue("[Verse]\nla la" in sung.filter { it.startsWith("lyrics=") }.map { it.removePrefix("lyrics=") })
        val instrumental = MusicAudio.flashArgs(base.copy(lyrics = MusicAudio.INSTRUMENTAL), "m", "o", 4)
        assertFalse(instrumental.any { it.startsWith("lyrics=") })
        assertFalse("no tempo, key or score", a.any { "bpm" in it || "keyscale" in it || "generate_score" in it })
    }

    @Test
    fun theExecPlanKeepsTheDitOnTheNpuUnderTheCap() {
        val capped = "\"params\":{\"cpu_fallback\":true,\"threads\":4,\"max_cpu_gflop\":1}}"
        for (lmOnCpu in listOf(false, true)) {
            val plan = MusicAudio.flashExecPlan(lmOnCpu)
            assertTrue(plan.startsWith("{") && plan.endsWith("}"))
            assertEquals("balanced braces", plan.count { it == '{' }, plan.count { it == '}' })
            assertEquals("all of the LM on the CPU only for the second try", lmOnCpu, "\"lm\":{\"backend\":\"cpu\"" in plan)
            assertEquals("else its layers on HTP0", !lmOnCpu, "\"lm\":{\"impl\":\"split\"" in plan)
            assertTrue("the DiT on the model's backend (HTP0) with the capped fallback", "\"dit\":{$capped" in plan)
            assertTrue("the decoder's NPU kernel, under the same cap", "\"decoder\":{\"impl\":\"fused\",$capped" in plan)
            assertFalse("never the DiT on the CPU", "\"dit\":{\"backend\":\"cpu\"" in plan)
            assertFalse("nor the decoder", "\"decoder\":{\"backend\":\"cpu\"" in plan)
            assertFalse("no thread count above 4", Regex("\"threads\":(\\d+)").findAll(plan).any { it.groupValues[1].toInt() > 4 })
        }
    }

    @Test
    fun itsProgressIsRead() {
        assertEquals(MusicAudio.Stage.Melody(250, 750), MusicAudio.stageOf("[ace_music.progress] music 250/750"))
        assertEquals(MusicAudio.Stage.Composing(3, 15), MusicAudio.stageOf("[ace_music.progress] dit 3/15"))
        assertEquals(MusicAudio.Stage.Decoding(1), MusicAudio.stageOf("[ace_music.placement] decoder (128 frames): 76 nodes, 75 on HTP0"))
        assertNull("the DiT's placement line is no stage", MusicAudio.stageOf("[ace_music.placement] dit (250 frames, 430 tokens): 1787 nodes"))
        assertEquals("ACE-Step's own lines still read", MusicAudio.Stage.Composing(2, 8), MusicAudio.stageOf("[DiT] Step 2/8"))
    }

    @Test
    fun aFlashSongIsFinishedOnceItsAudioOutLineIsOut() {
        // TG-017: the line a Flash run prints once its WAV is renamed into place (flash-ci 010 flushes it at once), so an
        // exit 139 while closing keeps the song, as ACE-Step's "All done" does.
        assertTrue(MusicNode.finishedLine(MusicEngine.FLASH, "audio_out=/data/user/0/x/cache/music/flash_k.wav"))
        assertFalse("a stage line is no finish", MusicNode.finishedLine(MusicEngine.FLASH, "[ace_music.progress] dit 15/15"))
        assertFalse("its stdout before the write", MusicNode.finishedLine(MusicEngine.FLASH, "mode=offline"))
        assertFalse("only Flash prints audio_out=", MusicNode.finishedLine(MusicEngine.MAIN, "audio_out=song.wav"))
        assertTrue("ACE-Step's own", MusicNode.finishedLine(MusicEngine.MAIN, "[Ace-Synth] All done"))
        assertTrue("the planner's", MusicNode.finishedLine(MusicEngine.LM, "[Ace-LM] Total 17300ms | N=1 seed=42"))
        assertTrue("YuE2's", MusicNode.finishedLine(MusicEngine.YUE, "[Synth] Done: 30.0 s of audio, seeds 1 and 2 -> song.wav"))
    }

    @Test
    fun anLmThatFailsOnTheNpuIsTriedOnceOnTheCpu() {
        val died = MusicNode.stoppedMessage(MusicEngine.FLASH, 134, listOf("ggml-hex: abort"))
        assertTrue(MusicNode.flashLmRetry(died, pastLm = false))
        assertFalse("the DiT failed, not the LM", MusicNode.flashLmRetry(died, pastLm = true))
        assertFalse("ended for memory", MusicNode.flashLmRetry(MusicNode.stoppedMessage(MusicEngine.FLASH, 137, emptyList()), pastLm = false))
        assertFalse("refused by the CPU cap", MusicNode.flashLmRetry(MusicNode.FLASH_CPU_REFUSED, pastLm = false))
    }

    @Test
    fun aRefusedCpuFallbackIsSaidInWords() {
        val lines = listOf(
            "[ace_music.placement] dit (250 frames, 428 tokens): 1727 nodes, 1613 on HTP0, 114 on CPU",
            "audiocpp_cli failed: ace_music dit (250 frames, 428 tokens): the CPU fallback would run 9.272865 GFLOP per evaluation, over max_cpu_gflop 1.000000",
        )
        assertEquals(MusicNode.FLASH_CPU_REFUSED, MusicNode.stoppedMessage(MusicEngine.FLASH, 1, lines))
        for (s in listOf(MusicNode.FLASH_CPU_REFUSED, MusicNode.FLASH_NEEDS_NPU)) assertFalse("no em dash", '—' in s)
    }

    @Test
    fun flashFilesHaveTheirOwnNamesInJniLibs() {
        assertEquals("libflash_cli.so", MusicEngine.flashJniName(MusicEngine.FLASH))
        assertEquals("libflash_omp.so", MusicEngine.flashJniName("libomp.so"))
        assertEquals("libflash_ggml-htp-v79.so", MusicEngine.flashJniName("libggml-htp-v79.so"))
        val names = MusicEngine.FLASH_FILES.map { MusicEngine.flashJniName(it.first) } +
            MusicEngine.FILES.map { MusicEngine.jniName(it.first) }
        assertEquals("no clash with the ACE and YuE2 files", names.size, names.toSet().size)
        assertTrue("every Flash skel from v73 to v81", listOf(73, 75, 79, 81).all { v -> MusicEngine.FLASH_FILES.any { it.first == "libggml-htp-v$v.so" } })
    }
}
