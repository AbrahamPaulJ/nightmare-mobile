package com.abrah.nightmare.canvas

import com.abrah.nightmare.MainView
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ The canvas clip clock ticks only where it is drawn: the Graph view's canvas, with no library
 * sheet over it. It used to tick at every vsync in Nodes, Agent and Chat, and to redraw the hidden
 * graph 12 times a second behind Models, Flows/Results and Settings.
 */
class ClipClockTest {
    @Test
    fun graphWithAClipTicks() = assertTrue(clipClockRuns(MainView.GRAPH, covered = false, hasClips = true))

    @Test
    fun noClipNoTick() = assertFalse(clipClockRuns(MainView.GRAPH, covered = false, hasClips = false))

    @Test
    fun theOtherViewsDoNotTick() {
        for (v in listOf(MainView.NODES, MainView.AGENT)) {
            assertFalse("$v", clipClockRuns(v, covered = false, hasClips = true))
        }
    }

    @Test
    fun aLibrarySheetOverGraphStopsTheTick() =
        assertFalse(clipClockRuns(MainView.GRAPH, covered = true, hasClips = true))
}
