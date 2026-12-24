package com.abrah.nightmare

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review concurrency-4: Cancel during an Upscale. `/upscale` is one blocking read for the whole picture that a
 * coroutine cancel cannot reach, and [Backend.abortInFlight] knew only the render's stream: the run stayed on
 * "cancelling…" until the backend finished (up to 5 minutes), then threw the picture away.
 *
 * ⚠ A bare [ServerSocket] on the backend's port that reads the request and never answers, as a backend busy upscaling
 * does. Any other request that reaches it in that moment is closed at once, as if nothing listened.
 */
@RunWith(RobolectricTestRunner::class)
class UpscaleCancelTest {
    @Test(timeout = 60_000)
    fun cancelEndsAnUpscaleTheBackendIsStillWorkingOn() {
        Assume.assumeTrue("the app talks to its own launch over a socket here", BackendProcess.socketName == null)
        val server = runCatching { ServerSocket(Backend.PORT, 8, InetAddress.getLoopbackAddress()) }.getOrNull()
        Assume.assumeTrue("something already listens on the backend's port", server != null)
        server!!
        val held = CopyOnWriteArrayList<Socket>()
        val asked = CountDownLatch(1)
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                val line = runCatching { s.getInputStream().bufferedReader().readLine() }.getOrNull().orEmpty()
                if ("/upscale" in line) { held += s; asked.countDown() } else runCatching { s.close() }
            }
        }.apply { isDaemon = true; start() }
        try {
            val reply = CompletableFuture.supplyAsync {
                runBlocking {
                    Backend.postBytes("/upscale", ByteArray(12), mapOf("X-Image-Width" to "2", "X-Image-Height" to "2"),
                        readTimeoutMs = 300_000)
                }
            }
            assertTrue("the request reached the backend", asked.await(20, TimeUnit.SECONDS))
            assertTrue("it is waiting on the backend", Backend.sendingBytes())
            val cancelledAt = System.nanoTime()
            assertTrue("Cancel found it", Backend.abortInFlight())
            val r = reply.get(10, TimeUnit.SECONDS)
            assertTrue("it ended at the Cancel", (System.nanoTime() - cancelledAt) / 1_000_000 < 10_000)
            assertEquals(-1, r.code)
            assertFalse(Backend.sendingBytes())
            assertFalse("a second Cancel finds nothing", Backend.abortInFlight())
        } finally {
            server.close()
            held.forEach { runCatching { it.close() } }
        }
    }
}
