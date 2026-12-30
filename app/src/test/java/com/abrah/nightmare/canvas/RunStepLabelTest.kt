package com.abrah.nightmare.canvas

import org.junit.Assert.assertEquals
import org.junit.Test

/** ⭐ GitHub #95: the real step where the count IS the steps; else how far the run is, the bottom bar's number and never one of its own. */
class RunStepLabelTest {
    private fun label(step: Pair<Int, Int>, asked: Int?, phase: String? = null) =
        RunLogState(step = step, askedSteps = asked, phase = phase).stepLabel("decoding", 0.418f)

    @Test
    fun aDitTextToImageNamesItsStep() {
        assertEquals("3/8", label(3 to 9, 8))
        assertEquals("0/8", label(0 to 9, 8))
    }

    /** ⚠ The decode's slot, past the last step: "9/8" is the bug this must never show. */
    @Test
    fun theDecodeIsNotAStep() = assertEquals("41%", label(9 to 9, 8))

    /** ⚠ The QNN pipeline reports `steps + 2`: its numerator is not the user's step (see [RunLogState.step]). */
    @Test
    fun theQnnPipelineStaysAPercentage() = assertEquals("41%", label(10 to 22, 20))

    /** ⭐ GitHub #212: a long decode stood at "8/8 · 88%" and read as a hang. An edit's count has no steps to name. */
    @Test
    fun theDecodeIsNamed() {
        val dit = RunLogState(now = "generate", step = 8 to 9, askedSteps = 8, lastIsDecode = true)
        assertEquals("8/8 · decoding", dit.stepLabel("decoding"))
        assertEquals("an edit, trimmed by its denoise", "decoding", dit.copy(step = 4 to 5, askedSteps = null).stepLabel("decoding"))
        assertEquals("still drawing", "7/8", dit.copy(step = 7 to 9).stepLabel("decoding"))
        assertEquals("loading, no step yet", "6%", dit.copy(step = 0 to 1, askedSteps = null).stepLabel("decoding", 0.06f))
        assertEquals("the QNN pipeline's count says nothing about it", "93%", RunLogState(step = 21 to 22).stepLabel("decoding", 0.93f))
        assertEquals("48/49 · pose", dit.copy(step = 48 to 49, phase = "pose").stepLabel("decoding"))
    }

    @Test
    fun noAskedStepsIsAPercentage() = assertEquals("41%", label(3 to 9, null))

    @Test
    fun withNothingToldThereIsNoNumber() = assertEquals(null, RunLogState(step = 3 to 9).stepLabel("decoding"))

    @Test
    fun aPhaseKeepsItsOwnCount() = assertEquals("12/49 · pose", label(12 to 49, 8, "pose"))
}
