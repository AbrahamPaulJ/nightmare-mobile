package com.abrah.nightmare.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ A music engine on the NPU that says nothing any more ends the song; a slow one, or one Android had stopped, does not. */
class MusicSilenceTest {
    private val s = 1_000_000_000L

    /** Looks every 250 ms for [seconds]; the engine speaks every [every] seconds, 0 for never. The second it ended at, or null. */
    private fun run(limitMs: Long, seconds: Int, every: Int, gapAt: Int = -1, gap: Long = 0): Int? {
        val m = MusicNode.Silence(limitMs)
        var heard = 5L; var shift = 0L
        for (i in 0 until seconds * 4) {
            val t = i / 4
            if (i == gapAt * 4) shift = gap * s
            val now = i * s / 4 + shift
            if (every > 0 && i % (every * 4) == 0) heard = now + 5
            if (m.over(heard, now + 10)) return t
        }
        return null
    }

    @Test fun aSilentEngineOnTheNpuIsEnded() {
        val at = run(MusicNode.silenceLimitMs("HTP0"), 700, 0)!!
        assertTrue("$at s", at in 598..602)
    }

    @Test fun aSlowOneIsNot() = assertEquals(null, run(MusicNode.silenceLimitMs("HTP0"), 7200, 590))

    @Test fun norOneOnTheProcessor() = assertEquals(null, run(MusicNode.silenceLimitMs("CPU"), 7200, 0))

    @Test fun timeTheAppWasStoppedDoesNotCount() {
        assertEquals("two hours stopped in the middle", null, run(600_000, 300, 0, gapAt = 100, gap = 7200))
        assertTrue("the control: it still ends", run(600_000, 700, 0, gapAt = 100, gap = 7200)!! in 596..600)
    }

    /** ⚠ The loop asks it, ends the engine and says it: read in the source, no process here. */
    @Test fun theEngineLoopAsks() {
        val src = java.io.File("src/main/java/com/abrah/nightmare/music/MusicNode.kt").readText().substringAfter("private suspend fun runEngine(")
        val loop = src.substringAfter("while (!p.waitFor(250").substringBefore("} catch (e: CancellationException)")
        assertTrue("silence.over(heardAt.get(), System.nanoTime())" in loop && "break" in loop.substringAfter("silence.over("))
        assertTrue("throw IllegalStateException(SILENT)" in src)
        assertFalse("a finished song is thrown away", "if (silence.over) {" in src)
    }
}
