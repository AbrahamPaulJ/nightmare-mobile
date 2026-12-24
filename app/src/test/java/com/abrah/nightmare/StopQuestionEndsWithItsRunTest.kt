package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ Review four: "Stop this run?" belongs to the run it was asked about. A run past a minute asks before it stops; when
 * that run ended by itself with the question still up, the question stayed set, and the next Run opened it again the
 * moment it started, over a run nobody had asked to stop.
 */
@RunWith(RobolectricTestRunner::class)
class StopQuestionEndsWithItsRunTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.Before fun fresh() { BackendIdle.resetForTest(); RunWakeLock.resetForTest() }

    @org.junit.After fun stop() {
        vm.viewModelScope.cancel()
        RunLock.release(BackendIdle.CANVAS)
        BackendIdle.resetForTest()
        RunWakeLock.resetForTest()
    }

    private fun until(done: () -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(5)
        }
    }

    @Test
    fun aRunThatEndsUnderTheQuestionTakesTheQuestionWithIt() {
        val end = CompletableDeferred<Unit>()
        var inSweep = false
        // A sweep's row is what dates a long run for the Cancel button ([HarnessViewModel.requestCancelRun]).
        assertNull(vm.run("ultrafix") { vm.sweeping { row -> row(1, 2); inSweep = true; end.await() } })
        until { inSweep }
        assertTrue(inSweep)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(61))
        vm.requestCancelRun()
        assertTrue("past a minute, Cancel asks first", vm.confirmCancel)
        assertTrue("and stops nothing yet", vm.busy)

        end.complete(Unit)
        until { !vm.busy }
        assertFalse(vm.busy)
        assertFalse("the run is over: there is nothing left to ask about", vm.confirmCancel)

        // The next run starts with no question over it.
        val next = CompletableDeferred<Unit>()
        var started = false
        assertNull(vm.run("ultrafix") { started = true; next.await() })
        until { started }
        assertTrue(vm.busy)
        assertFalse("nobody pressed Cancel on this one", vm.confirmCancel)
        next.complete(Unit)
        until { !vm.busy }
    }
}
