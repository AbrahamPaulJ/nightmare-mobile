package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.canvas.Workflow
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review concurrency-3: the notification's Exit, then "Stop and exit", while an API client renders. The dialog is
 * shown because [RunLock] is held, and says it stops the render, but [HarnessViewModel.stopAll] only reached
 * [HarnessViewModel.cancelRun], which returns at once with the canvas not busy: the client's render went on.
 *
 * ⚠ The API's request is stood in for by one blocking backend request ([Backend.postBytes]) on a bare [ServerSocket]
 * that never answers, as in [UpscaleCancelTest]: [Backend.abortInFlight] cuts it the same way it cuts the API's stream.
 */
@RunWith(RobolectricTestRunner::class)
class StopAllUnderApiRenderTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test(timeout = 60_000)
    fun stopAndExitEndsTheApiClientsRender() {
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
        val vm = HarnessViewModel(app)
        assertTrue(RunLock.tryAcquire("api"))
        try {
            val reply = CompletableFuture.supplyAsync {
                runBlocking {
                    Backend.postBytes("/upscale", ByteArray(12), mapOf("X-Image-Width" to "2", "X-Image-Height" to "2"),
                        readTimeoutMs = 300_000)
                }
            }
            assertTrue("the request reached the backend", asked.await(20, TimeUnit.SECONDS))
            assertFalse("the canvas is not rendering", vm.busy)
            vm.stopAll()
            // Without the fix nothing cuts it, and this waits out its 10 s and fails.
            assertEquals("Stop and exit ended the API's render", -1, reply.get(10, TimeUnit.SECONDS).code)
            assertFalse(Backend.sendingBytes())
        } finally {
            RunLock.release("api")
            vm.viewModelScope.cancel()
            server.close()
            held.forEach { runCatching { it.close() } }
            Backend.abortInFlight()
        }
    }

    /**
     * ⭐ …and while the model still loads, with no request open to cut: the API's job itself is cancelled, or the load
     * ends and the render starts after the app was closed. No backend is needed: the stop lands before the launch.
     */
    @Test(timeout = 60_000)
    fun stopAndExitEndsAnApiRunThatHasNoRequestOpenYet() {
        val vm = HarnessViewModel(app)
        try {
            val core = ApiCore(app, vm.ops, "api")
            val run = ApiCore.Prepared("rstoptest", Workflow(Graph(emptyList()), positions = emptyMap()))
            val result = core.run(run) { name, _ -> if (name == "start") vm.stopAll() }
            assertEquals("cancelled", result.answer.optString("error"))
            assertNull("the lock is free again", RunLock.heldBy)
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
