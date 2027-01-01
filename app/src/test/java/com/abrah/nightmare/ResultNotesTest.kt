package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.ResultNotes
import com.abrah.nightmare.canvas.musicWorkflow
import com.abrah.nightmare.canvas.underNames
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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

    private fun until(done: () -> Boolean) = repeat(200) {
        if (done()) return@repeat
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(25, java.util.concurrent.TimeUnit.MILLISECONDS)
        Thread.sleep(5)
    }

    @Test
    fun `a song's score stays out of a log shared after an upscale`() {
        RunFacts.begin(graph)
        vm.history.starts(RunFacts.privateTexts(graph))
        RunFacts.keepScore("X:1 K:C CDEF GABc")
        vm.history.say("score: X:1 K:C CDEF GABc")
        vm.noteNodeRun(NodeRun("music", "music", Outcome.RAN, 5L, ""))
        // ⚠ What an upscale from Results does: the run's facts begin anew.
        RunFacts.begin(Graph(emptyList()))
        assertFalse("CDEF GABc" in vm.errorReport(null))
    }

    @Test
    fun `the failed run's log is there at once, also after newer work and with no room for its file`() {
        java.io.File(app.filesDir, "last_failed_run.txt").mkdirs()
        vm.history.starts(emptyList()); vm.history.say("the engine did not start", bad = true)
        vm.keepFailedLog("the engine did not start")
        vm.history.starts(emptyList())
        val log = kotlinx.coroutines.runBlocking { vm.lastFailedLog() }.orEmpty()
        assertEquals(log, true, "the engine did not start" in log)
        assertEquals("the Chat's flow has its own", null, kotlinx.coroutines.runBlocking { vm.lastFailedLog(vm.chatDesk) })
    }

    @Test
    fun `a batch's end keeps its notes, and one that waits for the person is not done`() {
        for (waited in listOf(false, true)) {
            vm.statusLine.starts(null, emptyList()); vm.statusLine.nodeStarts("n", "Generate"); vm.statusLine.said(Said.Note("LoRA x is not installed"))
            if (!waited) vm.statusLine.done(1_000)
            var over = false
            vm.viewModelScope.launch { vm.settleBatch("b", done = 0, total = 2, started = 0L, waited = waited); over = true }
            until { over }
            val text = vm.statusLine.now?.text
            assertEquals("$waited: $text", !waited, text != null && text.startsWith(app.getString(R.string.status_done, "").trim()) && text.contains(" · 1\u00A0"))
            if (waited) assertEquals(null, text)
        }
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
