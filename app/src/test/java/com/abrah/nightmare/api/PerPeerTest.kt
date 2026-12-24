package com.abrah.nightmare.api

import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ local-api-3: one peer that opened connection after connection and sent nothing held every worker and the queue,
 * so a script's `/run` and `/cancel` were shut out. It gets [MiniHttp.PER_PEER] requests being read at once now.
 */
class PerPeerTest {
    @Test(timeout = 30_000)
    fun onePeerCannotHoldMoreThanItsShareOfTheWorkers() {
        val s = MiniHttp(0, { _, r -> r.json(200, "{}") }, deadlineMs = 20_000)
        s.start()
        val idle = (1..MiniHttp.PER_PEER).map { Socket("127.0.0.1", s.boundPort) }
        try {
            Socket("127.0.0.1", s.boundPort).use { extra ->
                extra.soTimeout = 5_000
                // ⚠ Without the share it waits in a worker for its head, and this read times out.
                assertEquals("a connection past the peer's share is closed at once", -1, extra.getInputStream().read())
            }
            // ⭐ A request that is read gives its place back.
            idle[0].soTimeout = 5_000
            idle[0].getOutputStream().apply { write("GET / HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()); flush() }
            val answer = idle[0].getInputStream().readBytes().toString(Charsets.UTF_8)
            assertTrue(answer, answer.startsWith("HTTP/1.1 200"))
            val c = URL("http://127.0.0.1:${s.boundPort}/").openConnection() as HttpURLConnection
            c.connectTimeout = 5_000
            c.readTimeout = 5_000
            assertEquals(200, c.responseCode)
        } finally {
            idle.forEach { runCatching { it.close() } }
            s.stop()
        }
    }
}
