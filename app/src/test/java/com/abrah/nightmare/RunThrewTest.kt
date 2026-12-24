package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ Review error-paths-1: a Run that ends on an ERROR (an OutOfMemoryError, a missing native library's
 * UnsatisfiedLinkError) says so on the run bar and keeps its stack for the report. It wrote one log line, so the
 * run bar showed nothing and the "done" chime played.
 */
@RunWith(RobolectricTestRunner::class)
class RunThrewTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel(); RunLock.release(BackendIdle.CANVAS) }

    private fun until(done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(10)
        }
    }

    @Test
    fun aRunThatRunsOutOfMemorySaysSo() {
        assertNull(vm.run("graph") { throw OutOfMemoryError("run-threw-test oom") })
        until { vm.runError != null }
        assertEquals(app.getString(R.string.run_no_memory), vm.runError)
        assertTrue("its stack is in the report", ErrorReport.last?.trace.orEmpty().contains("run-threw-test oom"))
    }

    @Test
    fun aMissingLibraryIsAFailureOnTheRunBar() {
        assertNull(vm.run("graph") { throw UnsatisfiedLinkError("run-threw-test libfoo.so") })
        until { vm.runError != null }
        assertNotNull(vm.runError)
        assertTrue(vm.runError!!, vm.runError!!.contains("UnsatisfiedLinkError: run-threw-test libfoo.so"))
        assertTrue(ErrorReport.last?.trace.orEmpty().contains("run-threw-test libfoo.so"))
    }

    @Test
    fun theHousekeepingHealthCheckStaysOffTheRunBar() {
        vm.run("health") { throw UnsatisfiedLinkError("run-threw-test health") }
        until { ErrorReport.last?.trace.orEmpty().contains("run-threw-test health") }
        assertNull("nobody pressed Run", vm.runError)
    }

    /**
     * ⭐ Review four: the same check beside an API client's render. Turning the phone or opening the app fires it, and the
     * run bar then said in red to run again when the API finishes, to a person who had run nothing.
     */
    @Test
    fun theHealthCheckBesideAnApiRenderStaysOffTheRunBar() {
        assertTrue(RunLock.tryAcquire("api"))
        try {
            assertNotNull("it does not start", vm.run("health") {})
            assertNull("nobody pressed Run", vm.runError)
            assertEquals(app.getString(R.string.api_busy_rendering), vm.run("canvas") {})
            assertEquals("a Run that was pressed is told", app.getString(R.string.api_busy_rendering), vm.runError)
        } finally {
            RunLock.release("api")
        }
    }
}
