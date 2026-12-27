package com.abrah.nightmare

import android.content.Intent
import android.os.BatteryManager
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The engine is let go again after a heat pause, also when it did not take the first word ([BatteryHeat.watch]). */
@RunWith(RobolectricTestRunner::class)
class BatteryHeatWatchTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val ctx = NodeCtx(
        host = java.lang.reflect.Proxy.newProxyInstance(OpHost::class.java.classLoader, arrayOf(OpHost::class.java)) { _, m, _ ->
            error("${m.name} is not used here")
        } as OpHost,
        images = ImageStore(),
        onProgress = {},
    )

    /** What was sent, and what the engine holds. [lost]: how many releases it does not take. */
    private val sent = mutableListOf<Boolean>()
    private var lost = 0
    private var engineHolds = false

    /** ⚠ It waits, as the real request does: after a Cancel that throws. */
    private suspend fun send(paused: Boolean): Boolean {
        delay(1)
        sent += paused
        if (!paused && lost > 0) { lost--; return false }
        engineHolds = paused
        return true
    }

    @Suppress("DEPRECATION")
    private fun battery(celsius: Int) = app.sendStickyBroadcast(
        Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_TEMPERATURE, celsius * 10),
    )

    private suspend fun until(what: () -> Boolean) = withTimeout(10_000) { while (!what()) delay(2) }

    private suspend fun watched(render: suspend () -> Unit) =
        BatteryHeat.watch(app, pause = true, ctx = ctx, setPaused = ::send, pauseAt = 45.0, pollMs = 5L, render = render)

    @Test
    fun aReleaseTheEngineDidNotTakeIsSentAgain() = runBlocking {
        battery(46)
        watched {
            until { engineHolds }
            lost = 2
            battery(38)
            until { !engineHolds }
            // Once it is taken nothing more is sent.
            val n = sent.size
            delay(60)
            assertEquals(n, sent.size)
        }
        assertEquals(listOf(false, false, false), sent.takeLast(3))
    }

    @Test
    fun theReleaseAtTheEndIsSentAgainToo() = runBlocking {
        battery(46)
        watched {
            until { engineHolds }
            lost = 1
        }
        assertEquals("the first one was lost", listOf(false, false), sent.takeLast(2))
        assertTrue(!engineHolds)
    }

    /** ⚠ A Cancel: everything that waits throws from then on, and the release was never sent. */
    @Test
    fun aCancelledClipLeavesTheEngineReleased() = runBlocking {
        battery(46)
        val job = launch { watched { awaitCancellation() } }
        until { engineHolds }
        job.cancel()
        job.join()
        assertTrue(!engineHolds)
    }
}
