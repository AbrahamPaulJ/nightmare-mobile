package com.abrah.nightmare.canvas

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.Doing.Counted.What
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/** ⭐ The status line: the highest class wins, and every line fits in every language. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RunStatusTest {

    private val app: Context = ApplicationProvider.getApplicationContext()
    private fun inLanguage(tag: String): Context =
        app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) })

    private val en = inLanguage("en")
    private fun line(d: Doing, fraction: Float? = null) = statusText(d, fraction, en)

    private val oneOfEach = listOf(
        Doing.Failed(), Doing.Waiting(45), Doing.Counted(3, 8), Doing.Stage("finding the pose"),
        Doing.Loading("Krea 2 Turbo"), Doing.Finished(26_500), Doing.Background("Krea 2", 0.64f),
    )

    @Test
    fun `the higher class wins, whichever was said last`() {
        assertEquals("one of every class, in order", RunStatus.Kind.entries, oneOfEach.map { it.kind })
        for (i in oneOfEach.indices) for (j in i + 1 until oneOfEach.size) {
            assertEquals(oneOfEach[i], pick(listOf(oneOfEach[i], oneOfEach[j])))
            assertEquals(oneOfEach[i], pick(listOf(oneOfEach[j], oneOfEach[i])))
        }
        assertNull(pick(emptyList()))
        assertNull(runStatus(emptyList(), 0.5f, en))
    }

    @Test
    fun `within a class a run stands before an upscale`() {
        val run = Doing.Counted(3, 8)
        val upscale = Doing.Counted(9, 12, job = Job.UPSCALE)
        assertEquals(run, pick(listOf(upscale, run)))
        assertEquals("a class weighs more than the job", upscale, pick(listOf(Doing.Loading("Krea 2"), upscale)))
    }

    @Test
    fun `the lines read as agreed`() {
        assertEquals("Step\u00A03/8 · 33% · 40\u00A0s\u00A0left", line(Doing.Counted(3, 8, leftMs = 40_000), 0.339f))
        assertEquals("Face\u00A01\u00A0of\u00A02 · 3/8 · 70% · 9\u00A0s\u00A0left", line(Doing.Counted(3, 8, What.FACE, 1 to 2, leftMs = 9_000), 0.70f))
        assertEquals("Sketch 3/8 · 33%", line(Doing.Counted(3, 8, label = "Sketch"), 0.33f))
        assertEquals("Finding the pose · 5%", line(Doing.Stage("finding the pose"), 0.05f))
        assertEquals("Loading Krea 2 Turbo · 40%", line(Doing.Loading("Krea 2 Turbo"), 0.4f))
        assertEquals("Copying MOSS, first time · 40%", line(Doing.Loading("MOSS", firstCopy = true), 0.4f))
        assertEquals("Paused · battery at\u00A045\u00A0°C", line(Doing.Waiting(45)))
        assertEquals("Failed · not enough memory", line(Doing.Failed(Doing.Failed.Why.MEMORY)))
        assertEquals("Done in 26.5\u00A0s · 1\u00A0note", line(Doing.Finished(26_500, notes = 1)))
        assertEquals("Done in 26.5\u00A0s", line(Doing.Finished(26_500)))
        assertEquals("Cancelled", line(Doing.Finished(26_500, cancelled = true)))
        assertEquals("Downloading Krea 2 · 64%", line(Doing.Background("Krea 2", 0.64f), 0.64f))
    }

    @Test
    fun `the time left is left out when it says nothing`() {
        assertNull(leftText(2_000, en))
        assertEquals("3\u00A0s\u00A0left", leftText(3_000, en))
        assertEquals("in steps of five", "45\u00A0s\u00A0left", leftText(43_000, en))
        assertEquals("1\u00A0min\u00A0left", leftText(58_000, en))
        assertEquals("2\u00A0min\u00A0left", leftText(110_000, en))
    }

    /** ⚠ "Done in 26.5s" stood beside "40 s left", in Russian "26,5s" beside "40 с". */
    @Test
    fun `a time is written one way, and its unit stays on its line`() {
        assertEquals("Done in 1\u00A0min\u00A04\u00A0s", line(Doing.Finished(64_000)))
        assertEquals("1\u00A0min\u00A00\u00A0s", timeText(59_990, en))
        assertEquals("26,5\u00A0с", timeText(26_500, inLanguage("ru")))
        assertEquals("1분\u00A04초", timeText(64_000, inLanguage("ko")))
        for (tag in listOf("en", "ru", "zh", "ja", "ko")) for (ms in listOf(400L, 26_500L, 64_000L))
            assertFalse("$tag: ${timeText(ms, inLanguage(tag))}", ' ' in timeText(ms, inLanguage(tag)))
    }

    @Test
    fun `the words and the bar say the same number, and 100 only at the end`() {
        val s = runStatus(listOf(Doing.Counted(8, 8)), 0.999f, en)!!
        assertEquals(99, s.percent)
        assertEquals("Step\u00A08/8 · 99%", s.text)
        assertEquals("8/8 · 99%", s.short)
        assertNull("a finished run draws no bar", runStatus(listOf(Doing.Finished(5_000)), 0.4f, en)!!.fraction)
    }

    @Test
    fun `a download beside a run is a small mark, alone it is the line`() {
        val download = Doing.Background("Krea 2", 0.64f)
        assertEquals("↓ 64%", runStatus(listOf(Doing.Counted(3, 8), download), 0.3f, en)!!.beside)
        val long = runStatus(listOf(Doing.Counted(3, 8, What.FACE, 1 to 2, leftMs = 9_000), download), 0.7f, en)!!
        assertNull("no room beside a long line", long.beside)
        val alone = runStatus(listOf(download), null, en)!!
        assertEquals(64, alone.percent)
        assertNull(alone.beside)
        assertEquals(RunStatus.Tap.MODELS, alone.tap)
    }

    @Test
    fun `every line fits in every language, with the longest name and the largest numbers`() {
        val name = "Some very long checkpoint name from the internet v12 final 8bit"
        val all = Doing.Failed.Why.entries.map { Doing.Failed(it) } +
            listOf(Doing.Waiting(45), Doing.Waiting()) +
            What.entries.flatMap { w ->
                listOf(null, name).flatMap { l -> listOf(null, 11 to 12).map { p -> Doing.Counted(1111, 1250, w, p, l, 3_540_000) } }
            } +
            listOf(name, "モデルの名前がとても長いので一行には入りません絶対に").flatMap {
                listOf(Doing.Stage(it), Doing.Loading(it), Doing.Loading(it, firstCopy = true), Doing.Background(it, 1f))
            } + Doing.Loading(null) + Doing.Finished(3_599_000, notes = 25) + Doing.Finished(1, cancelled = true)
        for (tag in listOf("en", "ru", "zh", "ja", "ko")) for (d in all) {
            val text = statusText(d, 1f, inLanguage(tag))
            assertTrue("$tag, ${widthOf(text)} wide: $text", widthOf(text) <= RunStatus.MAX_WIDTH)
            assertFalse("$tag: $text", text.isBlank() || '\n' in text || "%1" in text)
            if (d is Doing.Counted) assertTrue("the count and the percent stay: $text", "1111/1250" in text && "100%" in text)
        }
    }

    @Test
    fun `the short line is never empty and never long`() {
        for (tag in listOf("en", "ru", "zh", "ja", "ko")) for (d in oneOfEach + Doing.Counted(0, 0) + Doing.Stage("finding the pose of every person in it")) {
            val s = runStatus(listOf(d), 0.33f, inLanguage(tag))!!.short
            assertTrue("$tag: $s", s.isNotBlank() && widthOf(s) <= RunStatus.SHORT_WIDTH)
        }
        assertEquals("Loading · 33%", runStatus(listOf(Doing.Loading("Krea 2 Turbo")), 0.33f, en)!!.short)
        assertEquals("Working · 33% · 40\u00A0s\u00A0left", line(Doing.Counted(0, 0, leftMs = 40_000), 0.33f))
    }

    @Test
    fun `the languages are not English`() {
        for (tag in listOf("ru", "zh", "ja", "ko")) for (d in oneOfEach - Doing.Stage("finding the pose")) {
            assertFalse("$tag: $d", statusText(d, null, inLanguage(tag)) == line(d))
        }
    }
}
