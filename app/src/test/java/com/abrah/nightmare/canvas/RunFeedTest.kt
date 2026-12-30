package com.abrah.nightmare.canvas

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.Doing.Counted.What
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/** ⭐ Runs played through [RunFeed] as recorded events: what the line says, and that the bar never goes back. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class RunFeedTest {

    private val app: Context = ApplicationProvider.getApplicationContext()
    private val en = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.ENGLISH) })

    /** Plays events and looks at the bar four times a second in between. */
    private inner class Play(var feed: RunFeed = RunFeed()) {
        var clock = 1_000L
        var last = 0f
        val lines = mutableListOf<String>()

        fun look(): RunStatus? = feed.status(clock, en).also { s ->
            s?.fraction?.let { f ->
                assertTrue("the bar went back from $last to $f: ${s.text}", f >= last - 0.0001f)
                last = f
            }
            s?.text?.replace(Regex(" · \\d+%.*"), "")?.let { if (lines.lastOrNull() != it) lines += it }
        }

        fun then(ms: Long = 0L, event: RunFeed.() -> RunFeed): Play {
            val end = clock + ms
            while (clock < end) { look(); clock = minOf(end, clock + 250L) }
            feed = feed.event()
            look()
            return this
        }

        /** The first [n] steps of [of]. */
        fun steps(n: Int, eachMs: Long, of: Int = 8) { for (s in 1..n) then(eachMs) { counted(s, of + 1, clock, asked = of, decodeSlot = true, decoding = "decoding") } }
        fun text() = look()!!.text
    }

    private val krea = RunPiece("n2", prepMs = 3_000, stepsMs = 24_000, decodeMs = 4_000)

    @Test
    fun `case 1, a large model loads, and nothing says loading after the picture`() {
        val p = Play()
        p.then { start(p.clock, 20_000, listOf(krea)) }
        assertTrue(p.text().startsWith("Loading the model"))
        p.then { loading(Doing.Loading("Krea 2 Turbo"), p.clock) }
        p.then(20_000) { loading(null, p.clock) }
        p.then { nodeStarts("n1", "text", p.clock) }.then(2) { nodeEnds("n1") }
        p.then { nodeStarts("n2", "Generate", p.clock) }
        p.then(3_000) { counted(0, 9, p.clock, asked = 8, decodeSlot = true) }
        p.steps(3, 3_000)
        assertEquals("Step\u00A03/8 · 61% · 19\u00A0s\u00A0left", p.text())
        for (s in 4..8) p.then(3_000) { counted(s, 9, p.clock, asked = 8, decodeSlot = true, decoding = "decoding") }
        assertTrue(p.text().startsWith("Decoding"))
        p.then(4_000) { nodeEnds("n2") }
        p.then { finished(62_000) }
        p.then { loading(Doing.Loading("Krea 2 Turbo"), p.clock) }.then(5_000) { this }
        assertEquals("Done in 1\u00A0min\u00A02\u00A0s", p.text())
        assertEquals(
            listOf("Loading the model", "Loading Krea 2 Turbo", "Working", "Step\u00A00/8") +
                (1..7).map { "Step\u00A0$it/8" } + listOf("Decoding", "Working", "Done in 1\u00A0min\u00A02\u00A0s"),
            p.lines,
        )
    }

    @Test
    fun `case 1b, the first copy of a model says so, and moves`() {
        val p = Play()
        p.then { start(p.clock, 15_000, listOf(krea)) }
        p.then { loading(Doing.Loading("MOSS", firstCopy = true), p.clock, lastsMs = 200_000) }
        p.then(100_000) { copied(0.5f, p.clock) }
        assertTrue(p.text(), p.text().startsWith("Copying MOSS, first time · 4"))
        p.then(100_000) { copied(1f, p.clock) }
        p.then { loading(Doing.Loading("MOSS"), p.clock) }
        assertTrue(p.text().startsWith("Loading MOSS · "))
    }

    @Test
    fun `case 2, the pose is named, and each face counts on`() {
        for (faces in listOf(0, 1, 3)) {
            val p = Play()
            p.then { start(p.clock, 5_000, listOf(if (faces == 0) krea else krea.copy(fixes = mapOf(What.FACE to 9_000L)))) }.then { nodeStarts("n2", "Generate", p.clock) }
            p.then { stage("finding the pose") }
            assertTrue(p.text().startsWith("Finding the pose"))
            p.steps(8, 3_000)
            for (f in 1..faces) {
                p.then(4_000) { part(What.FACE, f, faces, 9_000, p.clock) }
                if (f == 1) assertTrue("room for the faces: ${p.last}", p.last < 0.9f)
                for (s in 1..8) p.then(1_000) { counted(s, 9, p.clock, asked = 8, decodeSlot = true, decoding = "decoding") }
                assertTrue(p.text(), p.text().startsWith("Face\u00A0$f\u00A0of\u00A0$faces · 8/8"))
            }
            p.then { nodeEnds("n2") }.then { finished(60_000) }
            assertEquals("the whole bar is used, with $faces faces", true, p.last > 0.85f)
        }
    }

    @Test
    fun `case 3 and 5, an upscale and a download beside`() {
        val p = Play(RunFeed(ended = Doing.Finished(26_500)))
        p.then { copy(others = listOf(Doing.Counted(3, 12, label = "Kandinsky", job = Job.UPSCALE))) }
        assertEquals("a running upscale covers the finished run", "Kandinsky 3/12 · 25%", p.text())
        p.then { copy(others = listOf(Doing.Background("Krea 2", 0.64f))) }
        assertEquals("Done in 26.5\u00A0s", p.text())
        assertEquals("↓ 64%", p.look()!!.beside)
        p.then { closed() }
        assertEquals("Downloading Krea 2 · 64%", p.text())
    }

    @Test
    fun `case 4, a pause stands over the count and gives it back`() {
        val p = Play()
        p.then { start(p.clock, 1_000, listOf(krea)) }.then { nodeStarts("n2", "Generate", p.clock) }
        p.steps(3, 1_000)
        p.then { waiting(Doing.Waiting(45)) }
        assertEquals(RunStatus.Kind.WAITING, p.look()!!.kind)
        p.then(60_000) { waiting(null) }
        assertTrue(p.text().startsWith("Step\u00A03/8"))
    }

    @Test
    fun `two samplers are told apart, and share the bar`() {
        val p = Play()
        p.then { start(p.clock, 1_000, listOf(krea, krea.copy(node = "n5"))) }.then { nodeStarts("n2", "Sketch", p.clock) }
        p.steps(4, 3_000)
        assertTrue(p.text(), p.text().startsWith("Sketch 4/8"))
        assertTrue("half of the work is still ahead", p.last < 0.5f)
    }

    @Test
    fun `a count that is not the person's steps shows how far, not a wrong number`() {
        val p = Play()
        p.then { start(p.clock, 1_000, listOf(krea)) }.then { nodeStarts("n2", "Generate", p.clock) }
        p.then(1_000) { counted(5, 22, p.clock) }.then(1_000) { counted(6, 22, p.clock) }
        assertTrue(p.text(), Regex("Working · \\d+% · \\d+\u00A0s\u00A0left").matches(p.text()))
        assertFalse(p.text(), "/22" in p.text())
    }

    @Test
    fun `no time left before the second step, none for work beside the picture`() {
        val p = Play()
        p.then { start(p.clock, 1_000, listOf(krea)) }.then { nodeStarts("n2", "Generate", p.clock) }
        p.then { counted(12, 49, p.clock, beside = "reading the pose") }
        assertTrue(p.text(), p.text().startsWith("Reading the pose 12/49 · "))
        p.steps(1, 3_000)
        assertFalse(p.text(), "left" in p.text())
        p.then(3_000) { counted(2, 9, p.clock, asked = 8, decodeSlot = true) }
        assertTrue(p.text(), p.text().endsWith("left"))
    }

    @Test
    fun `a clip's second part keeps its name through the load it starts with`() {
        val p = Play()
        p.then { start(p.clock, 5_000, listOf(krea)) }.then { nodeStarts("n2", "Video", p.clock) }
        p.then { part(What.PART, 1, 2, 20_000, p.clock) }
        for (s in 1..4) p.then(4_000) { counted(s, 5, p.clock, asked = 4, decodeSlot = true) }
        p.then(2_000) { part(What.PART, 2, 2, 20_000, p.clock) }.then { loading(Doing.Loading("Wan"), p.clock) }
        assertTrue(p.text(), p.text().startsWith("Part\u00A02\u00A0of\u00A02 · "))
        p.then(5_000) { loading(null, p.clock) }.then(4_000) { counted(1, 5, p.clock, asked = 4, decodeSlot = true) }
        assertTrue(p.text(), p.text().startsWith("Part\u00A02\u00A0of\u00A02 · 1/4 · "))
    }

    @Test
    fun `a clip's last part says it decodes, with room on the bar`() {
        val p = Play()
        p.then { start(p.clock, 5_000, listOf(krea)) }.then { nodeStarts("n2", "Video", p.clock) }
        for (n in 1..2) {
            p.then { part(What.PART, n, 2, 20_000, p.clock) }
            for (s in 1..4) p.then(4_000) { counted(s, 5, p.clock, asked = 4, decodeSlot = true, decoding = "decoding") }
            assertTrue(p.text(), p.text().startsWith("Decoding · "))
            assertTrue("not full yet: ${p.last}", p.last < 0.95f)
        }
        assertTrue(p.lines.toString(), "Part\u00A02\u00A0of\u00A02 · 3/4" in p.lines)
    }

    @Test
    fun `a failure makes room for an upscale, and comes back`() {
        val up = Doing.Counted(3, 12, label = "Kandinsky", job = Job.UPSCALE)
        val p = Play(RunFeed(ended = Doing.Failed(Doing.Failed.Why.OTHER)))
        p.then { copy(others = listOf(Doing.Background("Krea 2", 0.64f))) }
        assertEquals("Failed", p.text())
        p.then { copy(others = listOf(up)) }
        assertEquals("Kandinsky 3/12 · 25%", p.text())
        p.last = 0f
        p.then { copy(others = emptyList()) }
        assertEquals("Failed", p.text())
    }

    @Test
    fun `a stage after the steps is shown, not the last step`() {
        val p = Play()
        p.then { start(p.clock, 1_000, listOf(krea)) }.then { nodeStarts("n2", "Generate", p.clock) }
        for (s in 1..8) p.then(3_000) { counted(s, 8, p.clock, asked = 8) }
        p.then { stage("enlarging ×2") }
        assertTrue(p.text(), p.text().startsWith("Enlarging ×2"))
    }

    @Test
    fun `nothing to say is nothing`() {
        assertNull(RunFeed().status(5, en))
        assertNull(RunFeed().loading(Doing.Loading("Krea"), 5).status(5, en))
        assertNotNull(RunFeed().failed(Doing.Failed.Why.MEMORY).status(5, en))
    }
}
