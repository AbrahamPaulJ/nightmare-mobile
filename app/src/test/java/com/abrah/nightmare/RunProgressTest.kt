package com.abrah.nightmare

import com.abrah.nightmare.canvas.RunLogState
import com.abrah.nightmare.canvas.RunProgress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Item 88 (Saved #8241-8244): one bar for the whole run. "Starting" swept to 80 %, then "0/8 · 0%" sat still for 13 s
 * while MOSS loaded, then jumped. Preparing fills its learned share by time and never past it; steps fill the rest.
 */
class RunProgressTest {

    @After
    fun clear() = RunProgress.clearForTest()

    @Test
    fun preparingFillsItsShareByTimeAndStopsShortOfIt() {
        val moss = RunProgress.Learned(prepMs = 13_000, totalMs = 16_000)
        assertEquals(0f, RunProgress.fraction(null, 0, moss), 1e-4f)
        val half = RunProgress.fraction(0 to 9, 6_500, moss)
        assertEquals(0.8125f * 0.5f, half, 1e-3f)
        // Past its usual time, still below the share: it never claims a step that has not come.
        val late = RunProgress.fraction(0 to 9, 60_000, moss)
        assertTrue(late < 0.8125f)
        // The first step starts AT the share, so the bar does not go backwards.
        val first = RunProgress.fraction(1 to 9, 60_000, moss)
        assertTrue(first > late)
        assertEquals(1f, RunProgress.fraction(9 to 9, 0, moss), 1e-4f)
    }

    @Test
    fun aModelNeverRunHereGetsTheDefaultSplit() {
        assertEquals(RunProgress.DEFAULT_SHARE * 0.5f, RunProgress.fraction(null, RunProgress.DEFAULT_PREP_MS / 2, null), 1e-3f)
        assertEquals(RunProgress.DEFAULT_SHARE + (1 - RunProgress.DEFAULT_SHARE) * 0.5f, RunProgress.fraction(5 to 10, 0, null), 1e-3f)
    }

    @Test
    fun theSplitIsLearnedPerModelAsARunningAverage() {
        RunProgress.record("moss", 12_000, 16_000)
        RunProgress.record("moss", 14_000, 16_000)
        assertEquals(RunProgress.Learned(13_000, 16_000), RunProgress.of("moss"))
        assertNull(RunProgress.of("sd15"))
        RunProgress.record("bad", 20_000, 16_000)
        assertNull("a prep longer than the node is ignored", RunProgress.of("bad"))
        assertEquals(RunProgress.Learned(5, 9), RunProgress.parse("5,9"))
        assertNull(RunProgress.parse("x,9"))
    }

    @Test
    fun theRunStateSaysPreparingOnlyForASamplerCountingNothing() {
        val s = RunLogState(now = "generate", startedAtMs = 1_000, progressKey = "moss", step = 0 to 9)
        assertTrue(s.preparing)
        assertNull("not 0/8 · 0%", s.stepLabel)
        assertTrue(!s.copy(step = 1 to 9).preparing)
        assertTrue("a node with no steps is not preparing", !s.copy(progressKey = null).preparing)
        // After the sampler, the output node is the run's end, not a fresh empty bar.
        assertEquals(1f, RunLogState(now = "output", startedAtMs = 1_000, stepsDone = true).fraction(30_000), 1e-4f)
    }

    /** ⭐ TG-019: "8/8 · 88%" stood still for the whole decode. The decode slot fills by its learned time, never to the end. */
    @Test
    fun theDecodeSlotFillsByTimeAndStopsShortOfThePicture() {
        val moss = RunProgress.Learned(prepMs = 13_000, totalMs = 16_000, decodeMs = 4_000)
        val share = 0.8125f
        val atLastStep = share + (1 - share) * 8f / 9
        val slot = (1 - share) / 9
        assertEquals(atLastStep, RunProgress.fraction(8 to 9, 20_000, moss, decodingForMs = 0), 1e-4f)
        assertEquals(atLastStep + slot * 0.5f, RunProgress.fraction(8 to 9, 22_000, moss, decodingForMs = 2_000), 1e-4f)
        // A decode far slower than learned (the CPU route) waits at the cap, below 100 %.
        val late = RunProgress.fraction(8 to 9, 600_000, moss, decodingForMs = 580_000)
        assertEquals(atLastStep + slot * 0.95f, late, 1e-4f)
        assertTrue(late < 1f)
        // Never decoded here: the default time.
        val fresh = RunProgress.fraction(8 to 9, 0, null, decodingForMs = RunProgress.DEFAULT_DECODE_MS / 2)
        val freshStep = RunProgress.DEFAULT_SHARE + (1 - RunProgress.DEFAULT_SHARE) * 8f / 9
        assertEquals(freshStep + (1 - RunProgress.DEFAULT_SHARE) / 9 * 0.5f, fresh, 1e-4f)
    }

    @Test
    fun theBarNeverGoesBackFromTheLastStepIntoTheDecode() {
        RunProgress.record("moss", 13_000, 16_000, 4_000)
        val start = 1_000L
        val stepping = RunLogState(now = "generate", startedAtMs = start, progressKey = "moss", prepMs = 13_000,
            step = 7 to 9, askedSteps = 8, lastIsDecode = true)
        val before = stepping.fraction(20_000)
        val decoding = stepping.copy(step = 8 to 9, decodeFromMs = start + 21_000)
        assertTrue(decoding.decoding)
        var last = before
        for (ms in listOf(21_000L, 21_500L, 23_000L, 25_000L, 60_000L, 600_000L)) {
            val f = decoding.fraction(ms)
            assertTrue("$ms: $f after $last", f >= last)
            assertTrue("$ms: $f must stay below 100 %", f < 1f)
            last = f
        }
        assertTrue("it moved during the decode", last > decoding.fraction(21_000))
        // No decode start known (a screenshot, a state made by hand): the old still bar.
        assertEquals(RunProgress.fraction(8 to 9, 60_000, RunProgress.of("moss")),
            decoding.copy(decodeFromMs = 0L).fraction(60_000), 1e-4f)
    }

    @Test
    fun aVideoLearnsItsDecodeAtItsFirstFrame() {
        // A video's count goes to 9/9 at its first frame, before the node ends: the decode is measured there.
        val decoding = RunLogState(now = "video", startedAtMs = 1_000, progressKey = "wan", prepMs = 5_000,
            step = 8 to 9, askedSteps = 8, lastIsDecode = true, decodeFromMs = 30_000)
        assertEquals(12_000L, decoding.decodedAfter(9, 9, 42_000))
        val framed = decoding.copy(step = 9 to 9, decodeFromMs = 0L, decodedMs = 12_000)
        assertTrue(!framed.decoding)
        assertEquals("a repeat of the end keeps it", 12_000L, framed.decodedAfter(9, 9, 50_000))
        assertEquals("the node's end teaches it", 12_000L, framed.decodeMsAt(90_000))
        // An image still decoding at its end measures to the end; a count that is not the end clears it.
        assertEquals(15_000L, decoding.decodeMsAt(45_000))
        assertEquals(0L, framed.decodedAfter(3, 9, 50_000))
        assertEquals("no decode start, nothing learned", 0L, decoding.copy(decodeFromMs = 0L).decodedAfter(9, 9, 42_000))
    }

    @Test
    fun aPrefSavedBeforeTheDecodeWasLearnedStillParses() {
        assertEquals(RunProgress.Learned(5, 9, 0), RunProgress.parse("5,9"))
        assertEquals(RunProgress.Learned(5, 9, 3), RunProgress.parse("5,9,3"))
        assertEquals("a bad decode field keeps the split", RunProgress.Learned(5, 9, 0), RunProgress.parse("5,9,x"))
        assertNull(RunProgress.parse("x,9,3"))
        // A run that measured no decode keeps the decode learned before; one that did averages it.
        RunProgress.record("moss", 12_000, 16_000, 4_000)
        RunProgress.record("moss", 14_000, 16_000)
        assertEquals(RunProgress.Learned(13_000, 16_000, 4_000), RunProgress.of("moss"))
        RunProgress.record("moss", 13_000, 16_000, 6_000)
        assertEquals(RunProgress.Learned(13_000, 16_000, 5_000), RunProgress.of("moss"))
    }

    @Test
    fun aNodeWithoutADecodeSlotIsUnchanged() {
        RunProgress.record("sd15", 1_000, 20_000, 4_000)
        // Not a DiT: its last count is a step like any other, even with a decode start set.
        val sd = RunLogState(now = "sample", startedAtMs = 1_000, progressKey = "sd15", prepMs = 1_000,
            step = 21 to 22, decodeFromMs = 5_000)
        assertTrue(!sd.decoding)
        val still = RunProgress.fraction(21 to 22, 10_000, RunProgress.of("sd15"))
        assertEquals(still, sd.fraction(10_000), 1e-4f)
        assertEquals(still, sd.fraction(100_000), 1e-4f)
        // A DiT before its last step is not decoding either.
        val dit = sd.copy(progressKey = "moss", step = 6 to 9, lastIsDecode = true)
        assertTrue(!dit.decoding)
        assertEquals(RunProgress.fraction(6 to 9, 0, null), dit.fraction(50_000), 1e-4f)
    }

    @Test
    fun thePersonDrawnFirstNeitherFillsTheBarNorTeachesIt() {
        // "Keep the person's body" (OwnBody): 4 of 11 of a first drawing, three steps of measuring, then the picture.
        RunProgress.record("anima", 5_000, 40_000)
        val share = 5_000f / 40_000f
        var log = RunLogState(startedAtMs = 1_000, progressKey = "anima", lastIsDecode = true)
        var last = 0f
        fun land(phase: String?, step: Int, total: Int, at: Long) {
            log = log.copy(phase = phase).counted("generate", step, total, 10, 1_000 + at)
            val f = log.fraction(at)
            assertTrue("$phase $step/$total: $f after $last", f >= last)
            last = f
        }
        for (i in 1..4) land(OwnBody.DRAWING, i, 11, 3_000L * i)
        assertTrue("$last stays in the preparing part", last < share)
        assertEquals("the label still counts it", "4/11 · ${OwnBody.DRAWING}", log.stepLabel)
        assertEquals("nor does the node's own bar run ahead", 0 to 11, log.nodeStep(4, 11))
        // ⚠ 10 of 11 is a decode elsewhere, never here.
        land(OwnBody.DRAWING, 10, 11, 13_000)
        assertEquals(0L, log.decodeFromMs)
        for (i in 1..3) land(OwnBody.MEASURING, i, 3, 14_000L + i)
        assertNull("the picture has not begun", log.prepMs)
        assertTrue(last < share)
        for (i in 1..10) land(null, i, 11, 20_000L + 3_000L * i)
        assertEquals(1 to 11, log.nodeStep(1, 11))
        assertEquals("then as always", RunProgress.fraction(10 to 11, 50_000, RunProgress.of("anima"), 0), log.fraction(50_000), 1e-4f)
        assertTrue("its times are not the model's", log.besideSeen)
        val plain = RunLogState(startedAtMs = 1_000, progressKey = "anima").counted("generate", 1, 11, 10, 6_000)
        assertTrue(!plain.besideSeen)
        assertEquals(5_000L, plain.prepMs)
    }
}
