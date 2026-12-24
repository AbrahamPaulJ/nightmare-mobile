package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    private val first = SelectedModel.id

    @org.junit.Before fun fresh() { BackendIdle.resetForTest(); RunWakeLock.resetForTest() }

    @org.junit.After fun stop() {
        vm.viewModelScope.cancel()
        RunLock.release(BackendIdle.CANVAS)
        SelectedModel.set(app, first)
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

    /**
     * ⭐ Marking the backend waits for a stop in progress ([BackendIdle.begin]), so the run log starts later than the
     * Run was pressed. In that wait it is a render already: no model retargets its flow and no other flow replaces it.
     */
    @Test
    fun aRunWaitingForTheBackendKeepsItsModelAndFlow() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val flow = vm.canvas.workflow.graph
        val other = ModelCatalog.builtIn.first {
            it.family == SelectedModel.spec.family && it.id != SelectedModel.id && it !in ModelCatalog.video
        }
        // The stop in progress: it holds this lock until the process is gone.
        val stopping = CountDownLatch(1)
        val gone = CountDownLatch(1)
        val stop = Thread { synchronized(BackendIdle) { stopping.countDown(); gone.await() } }
            .apply { isDaemon = true; start() }
        try {
            assertTrue(stopping.await(10, TimeUnit.SECONDS))
            assertNull(vm.runCanvas())
            assertTrue(vm.busy)
            assertFalse("the run's own lines have not started", vm.runLog.running)
            vm.selectModel(other)
            assertEquals("the run's model stays", first, SelectedModel.id)
            vm.openRecipe(RECIPES.first { it.id == "img2img" })
            assertEquals("the run's flow stays", flow, vm.canvas.workflow.graph)
        } finally {
            gone.countDown()
            stop.join(10_000)
            // ⚠ Its own end (no model is installed here), or it marks the backend in use after [stop] has reset that.
            until { !vm.busy }
        }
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
