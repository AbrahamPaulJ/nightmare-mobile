package com.abrah.nightmare.api

import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Test

/** ⭐ Audit A08-3: after one failed accept the API took no connection again, and said it was listening. */
class AcceptRetryTest {
    @Test
    fun oneFailedAcceptDoesNotEndTheServer() {
        val fails = AtomicInteger(2)
        val dropped = AtomicInteger()
        val s = MiniHttp(0, { _, r -> r.json(200, "{}") }, onDrop = { dropped.incrementAndGet() }, listen = {
            object : ServerSocket() {
                override fun accept(): Socket =
                    if (fails.getAndDecrement() > 0) throw SocketException("Too many open files") else super.accept()
            }
        })
        s.start()
        try {
            val c = URL("http://127.0.0.1:${s.boundPort}/").openConnection() as HttpURLConnection
            c.connectTimeout = 5_000
            c.readTimeout = 5_000
            assertEquals(200, c.responseCode)
            assertEquals("each one is said", 2, dropped.get())
        } finally { s.stop() }
    }
}
