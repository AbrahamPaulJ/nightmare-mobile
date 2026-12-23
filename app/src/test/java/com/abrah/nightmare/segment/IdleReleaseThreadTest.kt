package com.abrah.nightmare.segment

import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Audit A12-9: a minute after the last use the model was closed on the screen's thread. */
@RunWith(RobolectricTestRunner::class)
class IdleReleaseThreadTest {
    @Test
    fun theIdleCloseRunsOffTheScreensThread() {
        val done = CountDownLatch(1)
        var on: Thread? = null
        val idle = IdleRelease(0) { on = Thread.currentThread(); done.countDown() }
        idle.begin()
        idle.end()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("released", done.await(5, TimeUnit.SECONDS))
        assertNotEquals(Looper.getMainLooper().thread, on)
        // A render's own trim still runs where it is called.
        idle.releaseNow()
        assertEquals(Thread.currentThread(), on)
    }
}
