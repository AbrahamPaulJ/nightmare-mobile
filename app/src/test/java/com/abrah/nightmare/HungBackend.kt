package com.abrah.nightmare

import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume

/**
 * ⭐ A bare [ServerSocket] on the backend's port that takes an `/upscale` and never answers, as a backend busy upscaling
 * does. Any other request that reaches it is closed at once, as if nothing listened. ⚠ The test is SKIPPED when the
 * port is taken (another test JVM, or a real backend).
 */
internal class HungBackend : Closeable {
    private val server: ServerSocket
    private val held = CopyOnWriteArrayList<Socket>()
    private val asked = CountDownLatch(1)

    init {
        Assume.assumeTrue("the app talks to its own launch over a socket here", BackendProcess.socketName == null)
        val s = runCatching { ServerSocket(Backend.PORT, 8, InetAddress.getLoopbackAddress()) }.getOrNull()
        Assume.assumeTrue("something already listens on the backend's port", s != null)
        server = s!!
        Thread {
            while (!server.isClosed) {
                val c = runCatching { server.accept() }.getOrNull() ?: break
                val line = runCatching { c.getInputStream().bufferedReader().readLine() }.getOrNull().orEmpty()
                if ("/upscale" in line) { held += c; asked.countDown() } else runCatching { c.close() }
            }
        }.apply { isDaemon = true; start() }
    }

    /**
     * An upscale's request, returned once the app is blocked reading the reply.
     *
     * ⚠⚠ Not merely once the request has ARRIVED: the JDK's own connection, which stands in for the phone's here, opens a
     * second connection when it is cut after the request is sent and before the reply is read, and waits on that one.
     * The tests cut it in that gap now and then and failed on their time limit. The phone's [UnixHttpConnection]
     * refuses to go on once it is cut.
     */
    fun upscaleBeingAwaited(): CompletableFuture<Backend.BinaryResponse> {
        val reply = CompletableFuture.supplyAsync {
            runBlocking {
                Backend.postBytes("/upscale", ByteArray(12), mapOf("X-Image-Width" to "2", "X-Image-Height" to "2"),
                    readTimeoutMs = 300_000)
            }
        }
        assertTrue("the request reached the backend", asked.await(20, TimeUnit.SECONDS))
        val giveUp = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!readingReply() && System.nanoTime() < giveUp) Thread.sleep(1)
        assertTrue("the app is reading the reply", readingReply())
        return reply
    }

    private fun readingReply(): Boolean = Thread.getAllStackTraces().values.any { stack ->
        stack.any { it.className == "sun.net.www.http.HttpClient" && it.methodName == "parseHTTP" } &&
            stack.any { it.className.startsWith(Backend::class.java.name) }
    }

    override fun close() {
        server.close()
        held.forEach { runCatching { it.close() } }
    }
}
