package com.abrah.nightmare.music

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.music.YueNotes.Side
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐⭐ YuE2 on an 8s chip: the notes on the processor, the sound on the NPU, and the one timing that may move the notes over. */
@RunWith(RobolectricTestRunner::class)
class YueNotesTest {
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = app.getSharedPreferences("yue_notes", Context.MODE_PRIVATE)
    private val song = MusicAudio.Request(caption = "warm pop", lyrics = "[verse]\nWalking home", seconds = 10, seed = 42, steps = 32, yue = true)

    @After fun reset() { prefs.edit().clear().commit() }

    private fun clock(vararg lines: String) = YueNotes.Clock().apply { lines.forEach(::on) }

    /** The engine's own lines, from the S25 (2026-12-27, `LocalDream/music-int8-kit/out/yue8_cpu.log`). */
    private val cpu = clock(
        "[AR] Score song 0: 58 tokens prefilled, 1289 ms",
        "[AR] Score prefill: 1289 ms, CFG=1.00, top_k=30, budget=4096, songs=1, batch=1",
        "[AR] Score 100/4096",
        "[AR] Score: 385 tokens over 1 songs, 386 steps, 22.7 s (58.8 ms/step)",
        "[AR] Semantic song 0: 445 tokens prefilled, 11266 ms",
        "[AR] Semantic prefill: 11266 ms, CFG=1.00, top_k=100, budget=250, songs=1, batch=1",
        "[AR] Semantic: 250 tokens over 1 songs, 251 steps, 28.6 s (113.8 ms/step)",
    )

    private fun probe(prefill: Int, step: Int) = clock(
        "[AR] Semantic prefill: $prefill ms, CFG=1.00, top_k=100, budget=3, songs=1, batch=1",
        "[AR] Semantic: 3 tokens over 1 songs, 5 steps, 1.2 s (${step + prefill / 5}.0 ms/step)",
    )

    @Test fun aNotesTimeIsReadWithoutThePrefill() {
        assertEquals(637, cpu.steps)
        assertEquals(12555.0, cpu.prefillMs, .1)
        assertEquals(51_260.0, cpu.totalMs, 10.0)
        assertEquals(60.8, cpu.stepMs, .2)
        assertEquals(148.0, probe(470, 148).stepMs, .1)
        assertEquals("no line, no time", 0.0, clock("[NAR] Step 1/8", "[Synth] Tokens only: 250 frames").stepMs, 0.0)
    }

    @Test fun theFasterSideWritesTheNotes() {
        assertEquals("the S25 in 8s settings", Side.CPU, YueNotes.choose(cpu, probe(470, 148)))
        assertEquals("the S25's own 16-bit pace", Side.NPU, YueNotes.choose(cpu, probe(230, 59)))
        // 51.3 s on the processor: the NPU needs to be under 46.1.
        assertEquals("just as fast is not enough", Side.CPU, YueNotes.choose(cpu, probe(470, 75)))
        assertEquals(Side.NPU, YueNotes.choose(cpu, probe(470, 70)))
        assertEquals("a probe that failed", Side.CPU, YueNotes.choose(cpu, clock()))
        assertEquals("a song nobody timed", Side.CPU, YueNotes.choose(clock(), probe(230, 59)))
    }

    @Test fun thePhoneRemembersUntilTheEngineOrThePhoneIsAnother() {
        assertNull(YueNotes.sideOf(app))
        for (s in Side.entries) { YueNotes.remember(app, s); assertEquals(s, YueNotes.sideOf(app)) }
        val kept = prefs.getString("side", null)!!
        assertTrue(kept, MusicEngine.YUE_BUILD in kept)
        prefs.edit().putString("side", kept.replace(MusicEngine.YUE_BUILD, "ace-ci-1")).commit()
        assertNull("another engine", YueNotes.sideOf(app))
        prefs.edit().putString("side", "SM0000 " + kept.substringAfter(' ')).commit()
        assertNull("settings of another phone", YueNotes.sideOf(app))
    }

    /** ⚠ 0.13 s: the engine takes 25 notes a second, rounded down, and refuses a budget under its 200 unless the duration set it. */
    @Test fun theProbeIsTheSameSongAlmostNoneOfIt() {
        val r = song.copy(score = "X:1\nK:D", loras = listOf("a.safetensors" to 1.0))
        val probe = YueNotes.probeJson(r)
        assertTrue(probe, "\"duration\": 0.13" in probe && "\"abc\": \"X:1\\nK:D\"" in probe)
        assertFalse(probe, "adapters" in probe || "sampling" in probe)
        assertEquals(3, (YueNotes.PROBE_SECONDS.toFloat() * 25f).toInt())
        assertTrue("a song's own request is as it was", "\"duration\": 10," in MusicAudio.yueRequestJson(song))
    }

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
        assertTrue("split only in INT8", "val split = int8 && YueNotes.sideOf(context) != YueNotes.Side.NPU" in yue)
        val notes = yue.substringAfter("if (split) {\n").substringBefore("\n            }\n")
        assertTrue(notes, "MusicEngine.YUE, reqFile, \"CPU\", dir, notes," in notes && "notesOnly = true" in notes && "int8" !in notes && "preview" !in notes)
        val sound = yue.substringAfter(notes).substringBefore("} catch")
        assertTrue(sound, "if (split) notes else reqFile, device, dir, wav," in sound && "int8 = int8" in sound && "notesOnly" !in sound)
        assertTrue("the notes go whatever happens", "notes.delete()" in yue.substringAfter("} finally {").substringBefore("}\n"))
        assertTrue("the song first, then the timing", yue.indexOf("val clip = clipOf(") < yue.indexOf("chooseNotesSide(context, sung") && yue.indexOf("val clip = clipOf(") > 0)
        assertTrue("(if (notesOnly) listOf(\"--tokens-only\") else emptyList())" in src)
    }
}
