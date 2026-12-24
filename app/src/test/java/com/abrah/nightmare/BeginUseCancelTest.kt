package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.Workflow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review four: a graph's run marks the backend in use on another thread, and a Cancel can land as that hop comes
 * back. The hop then throws after the mark and before the run's `try`, so nothing ended the use: from then on no model
 * was let go out of sight and Free memory said a run was using it, until the app was closed.
 */
@RunWith(RobolectricTestRunner::class)
class BeginUseCancelTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val ops = HarnessOps(app, object : HarnessOps.Sink {
        override fun say(text: String, bad: Boolean) {}
    })
    private val scope = CoroutineScope(Dispatchers.Default)

    @org.junit.Before fun fresh() { BackendIdle.resetForTest(); RunWakeLock.resetForTest() }

    @org.junit.After fun stop() {
        scope.cancel()
        BackendIdle.resetForTest()
        RunWakeLock.resetForTest()
    }

    /** [body] cancelled while its mark waits behind a stop in progress, which holds [BackendIdle]'s lock. */
    private fun cancelledAtTheMark(body: suspend () -> Unit) {
        val stopping = CountDownLatch(1)
        val gone = CountDownLatch(1)
        val stop = Thread { synchronized(BackendIdle) { stopping.countDown(); gone.await() } }
            .apply { isDaemon = true; start() }
        assertTrue(stopping.await(10, TimeUnit.SECONDS))
        // ⚠ Undispatched: back here, the body is already waiting in its hop.
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { body() }
        job.cancel()
        gone.countDown()
        stop.join(10_000)
        runBlocking { withTimeout(10_000) { job.join() } }
    }

    @Test
    fun aRunCancelledAsItMarksTheBackendInUseEndsThatUse() {
        var came = false
        cancelledAtTheMark {
            ops.runWorkflow(Workflow(Graph(emptyList()), emptyMap()))
            came = true
        }
        assertFalse("the Cancel came first: no graph ran", came)
        assertFalse("out of sight, the model is let go again", BackendIdle.inUse())
        assertFalse("and the CPU may sleep", RunWakeLock.heldForTest())
    }

    @Test
    fun theMarkItselfIsAllOrNothing() {
        var came = false
        cancelledAtTheMark { ops.beginUse(); came = true }
        assertFalse(came)
        assertFalse(BackendIdle.inUse())
        assertFalse(RunWakeLock.heldForTest())
    }

    @Test
    fun aMarkNobodyCancelledHoldsBoth() {
        runBlocking { ops.beginUse() }
        assertTrue(BackendIdle.inUse())
        assertTrue(RunWakeLock.heldForTest())
    }
}
