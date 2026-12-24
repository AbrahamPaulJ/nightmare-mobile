package com.abrah.nightmare.music

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * ⭐ Review knob-parity-8 (2026-12-24): the Tempo slider let 1 to 29 bpm be picked, and the run sent no tempo at all,
 * so a 20 bpm song came back at the planner's own tempo with the slider still saying 20. Those numbers run at 30 now.
 */
class MusicTempoTest {

    private fun bpmOf(v: String) = MusicNode.requestOf(mapOf(MusicNode.BPM to v), "pop").bpm

    @Test
    fun aTempoBelowThirtyRunsAtThirtyNotAsAuto() {
        assertEquals(30, bpmOf("1"))
        assertEquals(30, bpmOf("20"))
        assertEquals(30, bpmOf("29"))
    }

    @Test
    fun zeroStaysAutoAndTheRangeIsKept() {
        assertEquals(0, bpmOf("0"))
        assertEquals(30, bpmOf("30"))
        assertEquals(120, bpmOf("120"))
        assertEquals(300, bpmOf("300"))
    }

    @Test
    fun theSliderWritesWhatTheRunTakes() {
        val w = MusicNode.widgets.first { it.name == MusicNode.BPM }
        assertEquals(0, w.raised(0))
        assertEquals(30, w.raised(12))
        assertEquals(30, w.raised(29))
        assertEquals(90, w.raised(90))
    }
}
