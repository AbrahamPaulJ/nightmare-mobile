package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ Review concurrency-1: every view model run marks the backend in use and keeps the CPU awake for its whole length,
 * not only a graph's. UltraFix, auto mask and the canvas's own launch before its graph called the backend unmarked,
 * so a minute out of sight, or the notification's Free memory, stopped the backend under them.
 */
@RunWith(RobolectricTestRunner::class)
class RunInUseTest {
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
    fun anUltraFixUsesTheBackendAndKeepsTheCpuAwakeUntilItEnds() {
        var inUse: Boolean? = null
        var awake: Boolean? = null
        assertNull(vm.run("ultrafix") {
            inUse = BackendIdle.inUse()
            awake = RunWakeLock.heldForTest()
        })
        until { !vm.busy }
        assertEquals("out of sight for a minute, the release waits for it", true, inUse)
        assertEquals("a screen-off phone does not pause it", true, awake)
        assertFalse("given back at its end", BackendIdle.inUse())
        assertFalse(RunWakeLock.heldForTest())
    }

    @Test
    fun aCancelledRunGivesTheBackendBack() {
        assertNull(vm.run("ultrafix") { kotlinx.coroutines.awaitCancellation() })
        until { BackendIdle.inUse() }
        vm.cancelRun()
        until { !vm.busy }
        assertFalse(vm.busy)
        assertFalse("a cancel still ends the use", BackendIdle.inUse())
        assertFalse(RunWakeLock.heldForTest())
    }
}
