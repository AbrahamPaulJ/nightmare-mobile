package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ Review four: an enlargement of the picture that is there waits for its run's answer. A Cancel that landed while the
 * run was still marking the backend in use (behind a stop in progress) ended the run before its first line, so nothing
 * answered and the look stayed "enlarging" for good.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class RunAnsweringTest {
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
    fun aRunCancelledBeforeItsFirstLineStillAnswers() {
        // The stop in progress: it holds this lock until the process is gone ([RunInUseTest]).
        val stopping = CountDownLatch(1)
        val gone = CountDownLatch(1)
        val stop = Thread { synchronized(BackendIdle) { stopping.countDown(); gone.await() } }
            .apply { isDaemon = true; start() }
        val made = CompletableDeferred<Int>()
        var ran = false
        try {
            assertTrue(stopping.await(10, TimeUnit.SECONDS))
            assertNull(vm.runAnswering("ultrafix", made) { ran = true; made.complete(1) })
            assertTrue(vm.busy)
            vm.cancelRun()
        } finally {
            gone.countDown()
            stop.join(10_000)
            until { !vm.busy }
        }
        assertFalse(vm.busy)
        assertFalse("the Cancel came first", ran)
        until { made.isCompleted }
        assertTrue("whoever waits for the answer is told it was stopped", made.isCompleted)
        assertTrue(made.getCompletionExceptionOrNull() is PostLooks.Cancelled)
    }

    @Test
    fun anAnswerTheRunGaveIsKept() {
        val made = CompletableDeferred<Int>()
        assertNull(vm.runAnswering("ultrafix", made) { made.complete(7) })
        until { !vm.busy && made.isCompleted }
        assertEquals(7, made.getCompleted())
    }

    @Test
    fun aRunThatEndsBeforeItIsLookedAtStillAnswers() {
        vm.startsOn = kotlinx.coroutines.Dispatchers.Unconfined
        val made = CompletableDeferred<Int>()
        assertNull(vm.runAnswering("ultrafix", made) { })
        assertFalse("the control: it has ended", vm.busy)
        assertTrue("whoever waits is told", made.isCompleted)
        assertTrue(made.getCompletionExceptionOrNull() is PostLooks.Cancelled)
    }

    /** ⚠ As an enlargement asks when its look-up ended at once: the wait was told "stopped" while the run went on. */
    @Test
    fun aRunStartedFromACoroutineKeepsItsAnswer() {
        val made = CompletableDeferred<Int>()
        var refused: String? = "not asked"
        vm.viewModelScope.launch { refused = vm.runAnswering("ultrafix", made) { made.complete(7) } }
        until { made.isCompleted && !vm.busy }
        assertNull(refused)
        assertNull("the answer, not a stop", made.getCompletionExceptionOrNull())
        assertEquals(7, made.getCompleted())
    }

    @Test
    fun aRefusedRunSaysWhyAndLeavesTheAnswerOpen() {
        val held = CompletableDeferred<Unit>()
        assertNull(vm.run("ultrafix") { held.await() })
        val made = CompletableDeferred<Int>()
        assertTrue(vm.runAnswering("ultrafix", made) { made.complete(1) } != null)
        assertFalse("the caller reads the refusal instead", made.isCompleted)
        held.complete(Unit)
        until { !vm.busy }
        assertFalse("another run's end is not this one's answer", made.isCompleted)
    }
}
