package com.abrah.nightmare.music

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐⭐ YuE2 on an 8s chip: the notes in a launch of their own, on the NPU where the engine is new enough and on the processor when that stops; the sound on the NPU, always. */
@RunWith(RobolectricTestRunner::class)
class YueNotesTest {
    private val song = MusicAudio.Request(caption = "warm pop", lyrics = "[verse]\nWalking home", seconds = 10, seed = 42, steps = 32, yue = true)

    @Test fun theSoundsRunKeepsRoomForTheWrittenScoreAlone() {
        val sung = song.copy(score = "x".repeat(564))
        assertEquals(5120, MusicAudio.yueSeq(song))
        assertEquals("under half of it, so more of the weights stay mapped", 2048, MusicAudio.yueSeq(sung))
    }

    @Test fun theEndOfTheNotesIsAFinish() {
        assertTrue(MusicNode.finishedLine(MusicEngine.YUE, "[Synth] Tokens only: 250 frames, replay request written beside x.json"))
        assertTrue(MusicNode.finishedLine(MusicEngine.YUE, "[Synth] Done: 10.0 s of audio"))
        for (s in listOf(MusicNode.YUE_NOT_NOW, MusicNode.COVER_NOT_HERE)) assertFalse(s, '\u2014' in s)
    }

    @Test fun theNotesGoToTheNpuWithTheNewEngineAlone() {
        val need = 3_600_000_000L
        val more = 300_000_000L
        val enough = need + more + MusicModel.YUE_FLOOR
        assertEquals("HTP0", MusicNode.notesDevice("HTP0", newest = true, free = enough, need = need, more = more))
        assertEquals("too little memory", "CPU", MusicNode.notesDevice("HTP0", newest = true, free = enough - 1, need = need, more = more))
        assertEquals("CPU", MusicNode.notesDevice("HTP0", newest = false, free = enough, need = need, more = more))
        // The old cache beside the new one: 4,096 of a 10 s song's 5,120 rows, 1,024 of 2,048, less the 200 MB the NPU needs less.
        assertEquals(4096 * 114_688L - 200_000_000L, MusicNode.notesMore(5120, 5120 * 114_688L))
        assertEquals(0L, MusicNode.notesMore(2048, 2048 * 114_688L))
        assertEquals("two sets with no score", 4096 * 229_376L - 200_000_000L, MusicNode.notesMore(5120, 5120 * 229_376L))
        assertTrue("the engine stopped or went silent", MusicNode.cpuRetry(MusicNode.Route.INT8, MusicNode.SILENT))
        assertFalse("Android ended it for memory", MusicNode.cpuRetry(MusicNode.Route.INT8, "the music engine stopped (yue-synth, exit 137): "))
        assertEquals(mapOf("YUE_KV_GROW" to "1024", "YUE_EMBED_HOST" to "1", "YUE_GUESS" to "0,7,15,15"), MusicNode.NOTES_ENV)
        assertFalse('\u2014' in MusicNode.NOTES_STOPPED)
    }

    /** Lines of the S25's run held to an 8s chip (2026-12-29). */
    @Test fun theReportSaysHowTheNotesWereWritten() {
        val f = MusicLog.NotesFacts()
        assertEquals("nothing heard", "notes on CPU", f.words("CPU"))
        for (l in listOf(
            "ggml-hex: HTP0 address space full at 1775 MB (next 224 MB): weights are mapped in turns from here on",
            "[AR] Score prefill: 1123 ms, CFG=1.00, top_k=30, budget=4096, songs=1, batch=1", "[AR] Score 100/4096",
            "[AR] Score: 1425 tokens over 1 songs, 1426 steps, 123.2 s (86.4 ms/step)",
            "[AR] Semantic prefill: 1497 ms, CFG=1.00, top_k=100, budget=250, songs=1, batch=1",
            "ggml-hex: HTP0 let go of 512 slices so far, 132931 MB, 3915 ms, 88 graphs",
            "ggml-hex: HTP0 let go of 1024 slices so far, 265761 MB, 9039 ms, 173 graphs",
            "[AR] Semantic: 250 tokens over 1 songs, 251 steps, 24.1 s (96.2 ms/step)",
        )) f.on(l)
        assertEquals("notes on NPU INT8, 86 ms a score token, 90 ms a song token, 1775 MB mapped, then in turns, at least 1024 remaps", f.words("NPU INT8"))
    }

    /** The S25's own numbers: Rss leaves out what is shared with the NPU, and the model file's pages are not the engine's to keep. */
    @Test fun whatTheEngineHoldsIsItsOwnAndTheNpusShare() {
        val status = "Name:\tyue-synth\nVmRSS:\t 2558232 kB\nRssAnon:\t  432484 kB\nRssFile:\t 2122218 kB\n"
        val maps = sequenceOf(
            "6c768d3000-6c801dd000 rw-s 00000000 00:0c 1234   /dmabuf:",
            "6df549c000-6df549d000 rw-s 00000000 00:0c 1235   /dmabuf:",
            "7000000000-7100000000 r--p 00000000 fd:51 99     /data/YuE2-3B-Q8_0.gguf",
        )
        assertEquals(432_484L * 1024 + 0x990a000 + 0x1000, MusicLog.held(status, maps))
        assertEquals("nothing to read", 0L, MusicLog.held("", emptySequence()))
    }

    /** ⚠ [MusicNode.render] needs an engine, so its source is read. */
    @Test fun theTwoLaunchesAreWhatTheyShouldBe() {
        val src = File("src/main/java/com/abrah/nightmare/music/MusicNode.kt").readText().replace("\r\n", "\n")
        val yue = src.substringAfter("private suspend fun renderYue(").substringBefore("private suspend fun transcribe(")
        assertTrue("split only in INT8", "val split = int8\n" in yue)
        val notes = yue.substringAfter("if (split) {\n                suspend fun").substringBefore("\n            }\n")
        assertTrue(notes, "MusicEngine.YUE, reqFile, on, dir, notes," in notes && "int8 = npu, notesOnly = true" in notes && "preview" !in notes)
        val back = notes.substringAfter("compose(notesOn)")
        assertTrue("a Cancel is no reason to go on", back.indexOf("is kotlinx.coroutines.CancellationException") in 0 until back.indexOf("compose(\"CPU\")"))
        assertTrue("half a score is not sung", back.indexOf("scoreOut?.delete()") in 0 until back.indexOf("compose(\"CPU\")"))
        assertTrue("the notes' own switches on the NPU alone", "if (int8 && notesOnly) environment().putAll(NOTES_ENV)" in src)
        val sound = yue.substringAfter(notes).substringBefore("} catch")
        assertTrue(sound, "if (split) notes else reqFile, device, dir, wav," in sound && "int8 = int8" in sound && "notesOnly" !in sound)
        assertTrue("the notes go whatever happens", "notes.delete()" in yue.substringAfterLast("} finally {").substringBefore("}\n"))
        assertEquals("two launches in the source, and no third that times the NPU", 2, Regex("runEngine\\(").findAll(yue).count())
        assertTrue("(if (notesOnly) listOf(\"--tokens-only\") else emptyList())" in src)
    }
}
