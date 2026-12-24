package com.abrah.nightmare.api

import java.net.HttpURLConnection
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * ⭐ local-api-3: one peer that opened connection after connection and sent nothing held every worker and the queue,
 * so a script's `/run` and `/cancel` were shut out. It gets [MiniHttp.PER_PEER] requests being read at once now, and
 * its other connections wait in its own line.
 */
class PerPeerTest {
    @Test(timeout = 30_000)
    fun onePeerCannotHoldMoreThanItsShareOfTheWorkers() {
        val s = MiniHttp(0, { _, r -> r.json(200, "{}") }, deadlineMs = 20_000)
        s.start()
        val idle = (1..MiniHttp.PER_PEER).map { Socket("127.0.0.1", s.boundPort) }
        try {
            Socket("127.0.0.1", s.boundPort).use { extra ->
                extra.getOutputStream().apply { write("GET / HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()); flush() }
                extra.soTimeout = 1_000
                // ⚠ Without the share a worker reads it at once and this read gets the answer.
                try {
                    val b = extra.getInputStream().read()
                    fail("a connection past the peer's share is read only when a place is free, got $b")
                } catch (e: SocketTimeoutException) {
                }
                // ⭐ A request that is read gives its place to the next connection in the peer's line.
                idle[0].soTimeout = 5_000
                idle[0].getOutputStream().apply { write("GET / HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()); flush() }
                val answer = idle[0].getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue(answer, answer.startsWith("HTTP/1.1 200"))
                extra.soTimeout = 5_000
                // ⚠ Closed at accept (the first version of the share), this read got -1 or a reset.
                val waited = extra.getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue(waited, waited.startsWith("HTTP/1.1 200"))
            }
            val c = URL("http://127.0.0.1:${s.boundPort}/").openConnection() as HttpURLConnection
            c.connectTimeout = 5_000
            c.readTimeout = 5_000
            assertEquals(200, c.responseCode)
        } finally {
            idle.forEach { runCatching { it.close() } }
            s.stop()
        }
    }

    /**
     * ⭐ Review of local-api-3: a page loading six result pictures, or a script fetching a batch's `/results` on six
     * threads, opens six connections before the first head is read. Closing the ones past the share broke them.
     */
    @Test(timeout = 30_000)
    fun aBurstFromOnePeerIsServedWhole() {
        val s = MiniHttp(0, { _, r -> r.json(200, "{}") }, deadlineMs = 20_000)
        s.start()
        val burst = (1..MiniHttp.PER_PEER * 2).map { Socket("127.0.0.1", s.boundPort) }
        try {
            burst.forEach { it.getOutputStream().apply { write("GET / HTTP/1.1\r\n\r\n".toByteArray()); flush() } }
            burst.forEachIndexed { i, sock ->
                sock.soTimeout = 5_000
                val answer = sock.getInputStream().readBytes().toString(Charsets.UTF_8)
                assertTrue("connection ${i + 1}: $answer", answer.startsWith("HTTP/1.1 200"))
            }
        } finally {
            burst.forEach { runCatching { it.close() } }
            s.stop()
        }
    }
}
