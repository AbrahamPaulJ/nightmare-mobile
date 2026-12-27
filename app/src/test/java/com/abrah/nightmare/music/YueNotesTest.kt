package com.abrah.nightmare.music

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐⭐ YuE2 on an 8s chip: the notes on the processor, the sound on the NPU, always. */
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

    /** ⚠ [MusicNode.render] needs an engine, so its source is read. */
    @Test fun theTwoLaunchesAreWhatTheyShouldBe() {
        val src = File("src/main/java/com/abrah/nightmare/music/MusicNode.kt").readText().replace("\r\n", "\n")
        val yue = src.substringAfter("private suspend fun renderYue(").substringBefore("private suspend fun transcribe(")
        assertTrue("split only in INT8", "val split = int8\n" in yue)
        val notes = yue.substringAfter("if (split) {\n").substringBefore("\n            }\n")
        assertTrue(notes, "MusicEngine.YUE, reqFile, \"CPU\", dir, notes," in notes && "notesOnly = true" in notes && "int8" !in notes && "preview" !in notes)
        val sound = yue.substringAfter(notes).substringBefore("} catch")
        assertTrue(sound, "if (split) notes else reqFile, device, dir, wav," in sound && "int8 = int8" in sound && "notesOnly" !in sound)
        assertTrue("the notes go whatever happens", "notes.delete()" in yue.substringAfter("} finally {").substringBefore("}\n"))
        assertEquals("two launches and no third that times the NPU", 2, Regex("runEngine\\(").findAll(yue).count())
        assertTrue("(if (notesOnly) listOf(\"--tokens-only\") else emptyList())" in src)
    }
}
