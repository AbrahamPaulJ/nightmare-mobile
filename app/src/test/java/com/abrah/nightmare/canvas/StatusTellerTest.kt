package com.abrah.nightmare.canvas

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.Said
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ The listener between a run and its line: it must never be what stops a run. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en")
class StatusTellerTest {

    private val app: Context = ApplicationProvider.getApplicationContext()
    private var time = 1_000L
    private var broken = false
    private val line = StatusTeller({ if (broken) throw IllegalStateException("no words") else app }, { time })
    private val one = listOf(Ahead("n2", "krea", decodes = true))

    @After
    fun forget() = RunProgress.clearForTest()

    @Test
    fun `a fault in the line stops nothing, and the last good text stays`() {
        line.starts("Krea 2 Turbo", one)
        line.loading("Krea 2 Turbo", null)
        val good = line.now!!.text
        assertTrue(good, good.startsWith("Loading Krea 2 Turbo"))
        broken = true
        line.nodeStarts("n2", "Generate")
        line.counted(3, 9, 8, true, "decoding", null)
        line.tell { error("an event it cannot take") }
        assertEquals(good, line.now!!.text)
        broken = false
        line.counted(4, 9, 8, true, "decoding", null)
        assertTrue(line.now!!.text, line.now!!.text.startsWith("Step\u00A04/8"))
    }

    @Test
    fun `events in any order, of nodes it does not know, throw nothing`() {
        line.nodeEnds("x"); line.loaded(true); line.part(Doing.Counted.What.FACE, 1, 2, null)
        line.counted(1, 0, null, false, "", null); line.ends(null, false); line.closed()
        assertNull(line.now)
        line.starts(null, emptyList())
        line.nodeStarts("song", "Music"); line.nodeEnds("other"); line.counted(9, 4, null, true, "decoding", null)
        line.done(5_000)
        assertEquals("Done in 5.0\u00A0s", line.now!!.text)
    }

    @Test
    fun `how a run ends decides the last line`() {
        fun end(error: String?, cancelled: Boolean): String { line.starts("Krea", one); line.nodeStarts("n2", "Generate"); time += 4_000; line.ends(error, cancelled); return line.now!!.text }
        assertEquals("Cancelled", end("cancelled", true))
        assertEquals("Failed · not enough memory", end("the engine ran out of memory", false))
        assertEquals("Failed", end("n2: http 500 /data/user/0/x", false))
        assertEquals("Done in 4.0\u00A0s", end(null, false))
        line.starts("Krea", one); line.nodeStarts("n2", "Generate"); line.done(9_000); line.loading("Krea", null); line.ends(null, false)
        assertEquals("letting the model go changes nothing", "Done in 9.0\u00A0s", line.now!!.text)
        line.starts("Krea", one); line.nodeStarts("n2", "Generate"); line.done(9_000); line.ends("the picture could not be kept", false)
        assertEquals("Failed", line.now!!.text)
    }

    @Test
    fun `a load and a face teach the next run how long they take`() {
        line.starts("Krea", one); line.loading("Krea", null); time += 20_000; line.loaded(true)
        assertEquals(20_000L, RunProgress.of("load:Krea")!!.totalMs)
        line.loading("MOSS", 0.2f); time += 90_000; line.loading("MOSS", null); time += 7_000; line.loaded(true)
        assertEquals("the copy is not part of a load", 7_000L, RunProgress.of("load:MOSS")!!.totalMs)
        line.nodeStarts("n2", "Generate"); line.part(Doing.Counted.What.FACE, 1, 1, "krea"); time += 9_000; line.nodeEnds("n2")
        assertEquals(9_000L, RunProgress.of("FACE:krea")!!.totalMs)
        line.loading("Bad", null); time += 45_000; line.loaded(false)
        assertNull("a load that failed teaches nothing", RunProgress.of("load:Bad"))
    }

    @Test
    fun `an upscale from Results shows its count, and its end leaves the run's last line`() {
        line.starts("Krea", one); line.done(4_000)
        line.beside(listOf(Doing.Stage("Upscaling with Kandinsky", Job.UPSCALE)))
        assertEquals("Upscaling with Kandinsky", line.now!!.text)
        line.beside(listOf(Doing.Counted(3, 12, label = "Kandinsky", job = Job.UPSCALE)))
        assertEquals("Kandinsky 3/12 · 25%", line.now!!.text)
        line.beside(listOf(Doing.Counted(0, 0, Doing.Counted.What.PICTURE, 3 to 12, job = Job.UPSCALE)))
        assertEquals("two of twelve are done", "Picture\u00A03\u00A0of\u00A012 · 16%", line.now!!.text)
        line.beside(emptyList())
        assertEquals("Done in 4.0\u00A0s", line.now!!.text)
    }

    @Test
    fun `a refused run is no failure, and one that waits for the person is not done`() {
        line.starts("Krea", one); line.ends("Connect an Output node", false)
        assertNull("the box says why", line.now)
        line.starts("Krea", one); line.nodeStarts("n2", "Generate"); line.stopped(); line.ends(null, false)
        assertNull(line.now)
    }

    @Test
    fun `a launch that fails is a failure worth a log, a refused run is none`() {
        line.starts("Krea", one); line.loading("Krea", null); line.loaded(false)
        assertTrue(line.ends("the engine did not start", false))
        assertEquals("Failed", line.now!!.text)
        line.starts("Krea", one)
        assertEquals(false, line.ends("Generate has nowhere to send its picture", false))
    }

    @Test
    fun `the end told twice keeps its notes`() {
        line.starts("Krea", one); line.nodeStarts("n2", "Generate"); line.said(Said.Note("LoRA x is not installed"))
        line.done(4_000); line.done(9_000)
        assertEquals("Done in 9.0\u00A0s · 1\u00A0note", line.now!!.text)
    }

    /** ⭐ (Abraham, 2027-01-01) The bar of a 3D run said 95 % from about the third minute to its end. */
    @Test
    fun `a 3D run fills the bar stage by stage`() {
        val stages = listOf("look" to 9, "form" to 102, "form_decode" to 22, "shape" to 51, "shape_decode" to 46, "colour" to 32, "colour_decode" to 36, "mesh" to 37)
        line.starts(null, listOf(Ahead("object", "object.sample", whole = true, usualMs = com.abrah.nightmare.three.SolidLine.ALL_MS), Ahead("output", "photo_details", whole = true)))
        line.nodeStarts("object", "Image to 3D")
        val ends = mutableListOf<Float>(); var last = 0f
        fun look() { line.tick(); val f = line.now!!.fraction!!; assertTrue("never back: $last, $f", f >= last - 1e-4f); last = f }
        for ((name, seconds) in stages) {
            val (lasts, rest) = com.abrah.nightmare.three.SolidLine.shareOf(name)!!
            line.said(Said.Stretch(lasts, rest))
            val steps = if (name in listOf("form", "shape", "colour")) 12 else 0
            if (steps == 0) line.said(Said.Stage("finishing")) else line.counted(0, steps, null, false, "", "working")
            // ⚠ Twice as slow a phone: the shares hold all the same.
            repeat(12) { i -> time += seconds * 2000L / 12; if (steps > 0) line.counted(i + 1, steps, null, false, "", "working"); look() }
            ends += last
        }
        assertEquals("the rough form is a third of it", 0.3f, ends[1], 0.05f)
        assertTrue("half way after the shape: $ends", ends[3] in 0.45f..0.6f)
        assertTrue("far from full before the colours: $ends", ends[4] < 0.72f)
        assertTrue("each stage moves it: $ends", ends.zipWithNext().all { (a, b) -> b > a + 0.02f })
        line.nodeEnds("object"); line.nodeStarts("output", "Output"); look()
        assertTrue("room for the details: $last", last < 0.97f)
        // ⭐ More steps: the stages that have them take their share of the longer run, and no other.
        val line3d = com.abrah.nightmare.three.SolidLine
        assertEquals(102_000L * 2, line3d.shareOf("form", 24)!!.first)
        assertEquals(37_000L, line3d.shareOf("mesh", 24)!!.first)
        assertEquals(line3d.ALL_MS + 185_000L, line3d.allMs(24))
        // ⭐ One more picture adds what the page says, 2.5 minutes, and the stages that draw take as long as their steps.
        assertEquals(line3d.PER_PICTURE_S * 1000L, line3d.allMs(12, 2) - line3d.ALL_MS)
        assertEquals(3 * line3d.PER_PICTURE_S * 1000L, line3d.allMs(12, 4) - line3d.ALL_MS)
        assertEquals((102_000L + 3 * 53_000L) * 2, line3d.shareOf("form", 24, 4)!!.first)
        assertEquals("mesh is made once", 37_000L, line3d.shareOf("mesh", 12, 4)!!.first)
        assertNull("an unknown stage", com.abrah.nightmare.three.SolidLine.shareOf("polish"))
    }

    @Test
    fun `full storage is said for full storage only`() {
        val storage = Doing.Failed.Why.STORAGE
        for (t in listOf("write failed: ENOSPC (No space left on device)", "저장 공간이 부족합니다", "空き容量が足りません", "not enough storage for \"x\"")) assertEquals(t, storage, StatusTeller.whyOf(t))
        for (t in listOf("저장하지 못했습니다: 1 / 4", "cannot read /storage/emulated/0/Download/x.png")) assertEquals(t, Doing.Failed.Why.OTHER, StatusTeller.whyOf(t))
    }

    @Test
    fun `a song's stages are named, counted or not, and its time is learned`() {
        line.starts(null, listOf(Ahead("song", "music:yue", whole = true)))
        line.nodeStarts("song", "Music")
        line.said(Said.Stage("writing the score"))
        assertTrue(line.now!!.text, line.now!!.text.startsWith("Writing the score"))
        line.counted(250, 1000, null, false, "decoding", "writing the melody")
        assertTrue(line.now!!.text, line.now!!.text.startsWith("Writing the melody 250/1000 · "))
        time += 70_000
        line.nodeEnds("song")
        assertEquals(70_000L, RunProgress.of("music:yue")!!.totalMs)
        line.nodeStarts("song", "Music"); line.nodeEnds("song", ran = false)
        assertEquals("one served from before teaches nothing", 70_000L, RunProgress.of("music:yue")!!.totalMs)
    }

    @Test
    fun `an enlargement at a run's end has its name, its count and its share`() {
        line.starts("Krea", one + Ahead("out", "upscale:kandinsky", whole = true))
        line.nodeStarts("n2", "Generate"); line.counted(8, 9, 8, true, "decoding", null); line.nodeEnds("n2")
        assertTrue("the bar is not full before it", line.now!!.fraction!! < 0.7f)
        line.nodeStarts("out", "Output"); line.said(Said.Stage("Upscaling with Kandinsky"))
        assertTrue(line.now!!.text, line.now!!.text.startsWith("Upscaling with Kandinsky · "))
        line.counted(3, 12, null, false, "decoding", null); line.counted(6, 12, null, false, "decoding", null)
        assertTrue(line.now!!.text, line.now!!.text.startsWith("Upscaling with Kandinsky 6/12 · "))
    }

    @Test
    fun `what a node says goes where its class belongs`() {
        line.starts("Krea", one); line.nodeStarts("n2", "Generate")
        line.said(Said.Stage("finding the pose"))
        assertTrue(line.now!!.text, line.now!!.text.startsWith("Finding the pose"))
        val before = line.now
        line.said(Said.Note("LoRA x is not installed")); line.said(Said.Note("LoRA x is not installed")); line.said(Said.Alert("warm"))
        assertEquals("a note moves nothing while it runs", before, line.now)
        line.said(Said.Paused(45.3))
        assertEquals(RunStatus.Kind.WAITING, line.now!!.kind)
        assertTrue(line.now!!.text, "45" in line.now!!.text)
        line.said(Said.Paused(null)); line.done(4_000)
        assertEquals("the same note twice is one", "Done in 4.0\u00A0s · 1\u00A0note", line.now!!.text)
    }
}
