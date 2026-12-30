package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Audit A04-5: after "no /health after 45s" every Run failed with "already running" until the old process went. */
class SilentBackendTest {
    private val a = ContextKey("sd15npu", "a", 512, 512)

    @Test
    fun aSilentBackendIsWaitedOnOrReplacedNeverLaunchedOver() {
        assertEquals(Silent.LAUNCH, whenSilent(running = false, have = null, want = a))
        assertEquals("exited, its key not cleared yet", Silent.LAUNCH, whenSilent(running = false, have = a, want = a))
        assertEquals("still loading this model", Silent.WAIT, whenSilent(running = true, have = a, want = a))
        assertEquals("another one", Silent.REPLACE, whenSilent(running = true, have = a.copy(model = "b"), want = a))
        assertEquals("an upscale-only server", Silent.REPLACE, whenSilent(running = true, have = null, want = a))
    }

    /** ⭐ A backend that answers late is asked what a launch asks: its self-test, and the INT8 setting. */
    @Test
    fun aBackendWaitedForIsStillAskedWhetherItIsFit() {
        assertEquals(null, unfit(hmxFailed = false, i8Stale = false))
        assertTrue("HMX" in unfit(hmxFailed = true, i8Stale = false)!!)
        assertTrue("INT8" in unfit(hmxFailed = false, i8Stale = true)!!)
        val src = java.io.File("src/main/java/com/abrah/nightmare/HarnessOps.kt").readText()
        assertEquals("the one that answers and the one waited for", 2, Regex("[^n] unfitToServe\\(target\\)").findAll(src).count())
    }

    /** ⚠ The loop itself needs a live process; that it asks is read from the source. */
    @Test
    fun theLaunchAsksIt() {
        val src = java.io.File("src/main/java/com/abrah/nightmare/HarnessOps.kt").readText()
        assertTrue("whenSilent(BackendProcess.isRunning, BackendProcess.launchedKey, target)" in src)
    }

    /** ⚠ A load of 50 s ended the Run, and with it a whole batch or a clip in parts, while the engine was still loading. */
    @Test
    fun aLoadThatIsStillGoingIsWaitedForOnceMore() = kotlinx.coroutines.runBlocking {
        suspend fun load(alive: Boolean, vararg answers: Boolean): Triple<Boolean, Int, Int> {
            var asked = 0
            var said = 0
            val up = awaitLoad({ alive }, { said++ }) { answers[asked++] }
            return Triple(up, asked, said)
        }
        assertEquals("up in time", Triple(true, 1, 0), load(true, true))
        assertEquals("up in the second wait", Triple(true, 2, 1), load(true, false, true))
        assertEquals("never", Triple(false, 2, 1), load(true, false, false))
        assertEquals("exited", Triple(false, 1, 0), load(false, false))
        val src = java.io.File("src/main/java/com/abrah/nightmare/HarnessOps.kt").readText()
        org.junit.Assert.assertTrue("the launch waits so", "val up = awaitLoad({ BackendProcess.isRunning }" in src)
    }
}
