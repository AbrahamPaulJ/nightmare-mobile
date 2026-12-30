package com.abrah.nightmare.canvas

import com.abrah.nightmare.ErrorReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ The one log: in order, with times, a run whole, and no prompt once it is written out for a report. */
class RunHistoryTest {
    private var time = 0L
    private val log = RunHistory { time += 250; time }

    @Test
    fun `run lines and app lines stand in one order, and a node's line once`() {
        log.say("an older line")
        log.starts(emptyList())
        log.say("starting the backend")
        log.say("  finding the pose"); log.node("Generate", "finding the pose")
        log.say("⚠ no picture, so no ControlNet"); log.node("Generate", "no picture, so no ControlNet")
        log.node("Output", "ran 12ms")
        val run = log.run()
        assertEquals(listOf("run started", "starting the backend", "finding the pose", "no picture, so no ControlNet", "ran 12ms"), run.map { it.text })
        assertEquals(run.map { it.atMs }.sorted(), run.map { it.atMs })
        val written = RunHistory.written(run)
        assertTrue(written.toString(), written.all { Regex("""^\d\d:\d\d:\d\d\.\d{3}  .+""").matches(it) })
        assertTrue(written[2], written[2].endsWith("Generate  finding the pose"))
    }

    @Test
    fun `the Chat reads what it read before, the nodes' lines by name`() {
        log.starts(emptyList())
        log.say("app line")
        log.say("  LoRA x is not installed"); log.node("Generate", "LoRA x is not installed")
        log.node("Output", "failed: no space", bad = true)
        assertEquals(listOf("Generate: LoRA x is not installed", "⚠ Output: failed: no space"), log.nodeLines())
    }

    /** ⚠ Byte for byte: this text goes to a chat provider. */
    @Test
    fun `the Chat's text is the old one, letter for letter`() {
        val said = listOf(RunLine("Generate", "finding the pose"), RunLine("Generate", "ran 24.1s  seed 7 \u00b7 8st "), RunLine("Output", "failed: x", bad = true))
        log.starts(emptyList())
        for (l in said) { log.say("  ${l.text}"); log.say("app line"); log.node(l.id, l.text, l.bad) }
        for (l in said) { log.say("  ${l.text}"); log.node(l.id, l.text, l.bad) }
        assertEquals((said + said).map { (if (it.bad) "⚠ " else "") + "${it.id}: ${it.text}" }, log.nodeLines())
        log.forget()
        assertEquals("a canvas that forgot its run has none", emptyList<String>(), log.nodeLines())
        assertTrue("a report still has it", log.run().size > 6)
    }

    @Test
    fun `a run is whole however long, and without one the newest lines`() {
        for (i in 1..200) log.say("line $i")
        assertEquals("line 121", log.run().first().text)
        log.starts(emptyList())
        for (i in 1..500) log.say("step $i")
        assertEquals(501, log.run().size)
        for (i in 1..9_000) log.say("more $i")
        assertEquals("its start is gone, the rest is not", RunHistory.MAX, log.run().size)
    }

    @Test
    fun `an earlier run's prompt is still blanked`() {
        log.starts(listOf("a grey heron at dawn"))
        log.say("  part 1 of 3: a grey heron at dawn")
        log.starts(listOf("a red fox in snow"))
        log.say("added to the prompt after a red fox in snow, was a grey heron at dawn")
        val out = RunHistory.written(log.run()).map { ErrorReport.redact(it, log.privateTexts()) }
        assertFalse(out.toString(), out.any { "heron" in it || "fox" in it })
    }
}
