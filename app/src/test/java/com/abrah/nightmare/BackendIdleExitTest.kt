package com.abrah.nightmare

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Audit A05-3: closing the app (a swipe from recents, the notification's Exit) stops the backend under the app's
 * own render, never under an API client's: that one failed with a backend error.
 */
@RunWith(RobolectricTestRunner::class)
class BackendIdleExitTest {
    /** ⚠ A class earlier in this fork can leave a run under way (its end waits on a main thread nobody turns): its use would hold the exit. */
    @org.junit.Before
    fun fresh() = BackendIdle.resetForTest()

    @After
    fun reset() = BackendIdle.resetForTest()

    /** The releases run on [BackendIdle]'s own thread. */
    private fun until(what: String, done: () -> Boolean) {
        val stop = System.nanoTime() + 5_000_000_000L
        while (!done()) {
            assertTrue(what, System.nanoTime() < stop)
            Thread.sleep(5)
        }
    }

    /** ⭐ Audit A01-7: one exit, one release. Every later API render was unloaded at its end until the app was opened. */
    @Test
    fun anExitReleasesOnceAndLaterRendersGetTheirMinute() {
        BackendIdle.exited("swiped away")
        until("nothing was running: the exit is spent at once") { !BackendIdle.releasesAtOnce() }

        BackendIdle.begin()
        BackendIdle.exited("swiped away during an API render")
        Thread.sleep(100)
        assertTrue("that render's end still owes the release", BackendIdle.releasesAtOnce())
        BackendIdle.end()
        until("and it is spent there") { !BackendIdle.releasesAtOnce() }

        BackendIdle.begin()
        BackendIdle.end()
        assertFalse("the next API render keeps its model for the usual minute", BackendIdle.releasesAtOnce())
    }

    @Test
    fun closingTheAppLeavesAnApiClientsRenderAlone() {
        assertFalse(BackendIdle.abandons(running = true, lockHolder = "api"))
        assertFalse(BackendIdle.abandons(running = true, lockHolder = "a1111"))
        // The app's own render is abandoned with the app, as before; so is a model that only sits loaded.
        assertTrue(BackendIdle.abandons(running = true, lockHolder = BackendIdle.CANVAS))
        assertTrue(BackendIdle.abandons(running = true, lockHolder = null))
        assertTrue(BackendIdle.abandons(running = false, lockHolder = "api"))
        assertTrue(BackendIdle.abandons(running = false, lockHolder = null))
    }
}
