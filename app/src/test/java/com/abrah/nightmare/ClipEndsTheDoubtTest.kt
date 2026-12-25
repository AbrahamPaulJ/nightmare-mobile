package com.abrah.nightmare

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.ServerSocket

/** ⭐ A finished clip ends the doubt an earlier Cancel left ([BackendProcess.renderInterrupted]), as a finished picture does. */
@RunWith(RobolectricTestRunner::class)
class ClipEndsTheDoubtTest {
    @Test
    fun aFinishedClipIsARenderThatWorked() {
        assumeTrue("the app talks to its own launch over a socket here", BackendProcess.socketName == null)
        val server = runCatching { ServerSocket(Backend.PORT, 8, InetAddress.getLoopbackAddress()) }.getOrNull()
        assumeTrue("something already listens on the backend's port", server != null)
        val answer = "data: {\"type\":\"complete\",\"path\":\"/x.raw\",\"frames\":25,\"width\":832,\"height\":480,\"fps\":24}\n\n"
        val t = Thread {
            runCatching {
                server!!.accept().use { c ->
                    val read = c.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) head.append(read.read().toChar())
                    val length = Regex("(?i)content-length: *(\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                    repeat(length) { read.read() }
                    c.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nContent-Length: ${answer.length}\r\nConnection: close\r\n\r\n$answer".toByteArray())
                        flush()
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            BackendProcess.renderInterrupted()
            val made = runBlocking {
                Backend.video("a cat", "", 832, 480, 25, 24, 1L, 4, "euler", emptyList(), "", "/x.raw")
            }
            assertTrue("$made", made is Backend.Result.Ok)
            assertFalse("no run was stopped just before the next refusal", BackendProcess.restartCleanInstead())
        } finally {
            server!!.close()
            t.join(5_000)
            BackendProcess.renderSucceeded()
        }
    }
}
