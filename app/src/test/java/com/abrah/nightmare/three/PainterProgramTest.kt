package com.abrah.nightmare.three

import com.abrah.nightmare.three.SolidEngineTest.Program
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ One command of the painter: what it says is read, and the process is gone however it ends ([PainterProgram]). */
class PainterProgramTest {
    private val log = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val asked = mutableListOf<List<String>>()

    private fun tool(program: Program, silentMs: Long = 60_000) =
        PainterProgram({ asked += it; program }, { log += it }, silentMs) { it.destroy(); it.waitFor(5, TimeUnit.SECONDS) }

    private fun run(program: Program, silentMs: Long = 60_000) = runBlocking { withTimeout(20_000) { tool(program, silentMs).run("render", "a.glb", "front") } }
    private fun failure(program: Program, silentMs: Long = 60_000) = runCatching { run(program, silentMs) }.exceptionOrNull()!!.let { assertTrue("$it", it is IllegalStateException); it.message!! }

    @Test
    fun itsLinesAreReadAndItIsStartedOnce() {
        val said = run(Program { say("loading"); say("@3d figure top=0.06 bottom=0.94"); 0 })
        assertEquals(listOf("@3d figure top=0.06 bottom=0.94"), said)
        assertEquals(listOf("loading", "@3d figure top=0.06 bottom=0.94"), log.toList())
        assertEquals(listOf(listOf("render", "a.glb", "front")), asked)
    }

    @Test
    fun aFailureSaysWhatItWasDoingAndWhy() {
        assertEquals("the painter stopped at render: memory need 600 MB", failure(Program { say("@3d error memory need 600 MB"); 1 }))
        assertEquals("the painter stopped at render (exit 139)", failure(Program { 139 }))
    }

    @Test
    fun oneThatSaysNothingIsEnded() {
        val p = Program { Thread.sleep(60_000); 0 }
        assertTrue(failure(p, silentMs = 300).startsWith("the painter did not answer"))
        assertTrue(p.killed)
    }

    @Test
    fun aCancelEndsIt() = runBlocking<Unit> {
        val started = CompletableDeferred<Unit>()
        val p = Program { started.complete(Unit); Thread.sleep(60_000); 0 }
        val job = async(Dispatchers.IO) { runCatching { tool(p).run("lay") }.exceptionOrNull() }
        withTimeout(20_000) { started.await(); job.cancel(); runCatching { job.join() } }
        assertTrue(p.killed)
        assertTrue(job.isCancelled)
    }
}
