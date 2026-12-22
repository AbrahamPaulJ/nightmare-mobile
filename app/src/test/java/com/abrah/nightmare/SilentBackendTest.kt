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

    /** ⚠ The loop itself needs a live process; that it asks is read from the source. */
    @Test
    fun theLaunchAsksIt() {
        val src = java.io.File("src/main/java/com/abrah/nightmare/HarnessOps.kt").readText()
        assertTrue("whenSilent(BackendProcess.isRunning, BackendProcess.launchedKey, target)" in src)
    }
}
