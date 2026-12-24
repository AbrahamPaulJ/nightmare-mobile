package com.abrah.nightmare

import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review concurrency-4: Cancel during an Upscale. `/upscale` is one blocking read for the whole picture that a
 * coroutine cancel cannot reach, and [Backend.abortInFlight] knew only the render's stream: the run stayed on
 * "cancelling…" until the backend finished (up to 5 minutes), then threw the picture away.
 *
 * ⚠ The backend is a [HungBackend]: it reads the request and never answers, as one busy upscaling does.
 */
@RunWith(RobolectricTestRunner::class)
class UpscaleCancelTest {
    @Test(timeout = 60_000)
    fun cancelEndsAnUpscaleTheBackendIsStillWorkingOn() {
        val backend = HungBackend()
        try {
            val reply = backend.upscaleBeingAwaited()
            assertTrue("it is waiting on the backend", Backend.sendingBytes())
            val cancelledAt = System.nanoTime()
            assertTrue("Cancel found it", Backend.abortInFlight())
            val r = reply.get(10, TimeUnit.SECONDS)
            assertTrue("it ended at the Cancel", (System.nanoTime() - cancelledAt) / 1_000_000 < 10_000)
            assertEquals(-1, r.code)
            assertFalse(Backend.sendingBytes())
            assertFalse("a second Cancel finds nothing", Backend.abortInFlight())
        } finally {
            backend.close()
        }
    }
}
