package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.ResultNotes
import com.abrah.nightmare.canvas.musicWorkflow
import com.abrah.nightmare.canvas.underNames
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Info opens with what makes the result other than asked, and a song's score can be copied from it. */
@RunWith(RobolectricTestRunner::class)
class ResultNotesTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val graph = musicWorkflow().graph
    private val kept = mapOf(
        ResultNotes.mark("music") to "ACE-Step takes one LoRA: only a.safetensors is used\nLoRA \"b\" is not installed. Skipped",
        ResultNotes.scoreMark("music") to "X:1\nK:C\nCDEF",
    )

    @After fun stop() = vm.viewModelScope.cancel()

    @Test
    fun `notes come first, the score after the settings`() {
        val rows = vm.detailsOfGraph(graph, null, ranOn = kept) { null }
        assertEquals(List(2) { app.getString(R.string.info_note) }, rows.take(2).map { it.first })
        assertEquals("LoRA \"b\" is not installed. Skipped", rows[1].second)
        assertEquals("X:1\nK:C\nCDEF", rows.toMap()[app.getString(R.string.info_score)])
        val plain = vm.detailsOfGraph(graph, null) { null }
        assertEquals("a result as asked has neither", rows.drop(2).filter { it.first != app.getString(R.string.info_score) }, plain)
    }

    @Test
    fun `a share's message carries neither`() {
        val rows = vm.detailsOfGraph(graph, null, ranOn = kept, leaving = true) { null }
        assertFalse(rows.toString(), rows.any { it.first == app.getString(R.string.info_note) || it.first == app.getString(R.string.info_score) })
    }

    @Test
    fun `a renamed node keeps them`() {
        val moved = kept.underNames(mapOf("music" to "song"))
        assertEquals(setOf(ResultNotes.mark("song"), ResultNotes.scoreMark("song")), moved.keys)
    }
}
