package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream

/** The wire decoding under [UnixHttpConnection] (backend-patches 059): the SSE streams arrive chunked. */
class UnixHttpConnectionTest {

    @Test
    fun chunkedBodyDecodesAndStopsAtTheLastChunk() {
        val wire = "6\r\nevent:\r\n7;ext=1\r\n step\n\n\r\n0\r\nX-Trailer: 1\r\n\r\nNOT BODY"
        val src = ByteArrayInputStream(wire.toByteArray())
        val text = UnixHttpConnection.Chunked(src).bufferedReader().readText()
        assertEquals("event: step\n\n", text)
        // The trailers are consumed and nothing past them is read as body.
        assertEquals("NOT BODY", src.readBytes().toString(Charsets.ISO_8859_1))
    }

    @Test
    fun sizedBodyReadsExactlyItsLength() {
        val src = ByteArrayInputStream("{\"ok\":1}EXTRA".toByteArray())
        assertEquals("{\"ok\":1}", UnixHttpConnection.Sized(src, 8).bufferedReader().readText())
    }

    @Test
    fun linesEndWithCrlfOrLf() {
        val src = ByteArrayInputStream("HTTP/1.1 200 OK\r\nA: b\n\r\n".toByteArray())
        assertEquals("HTTP/1.1 200 OK", UnixHttpConnection.readLine(src))
        assertEquals("A: b", UnixHttpConnection.readLine(src))
        assertEquals("", UnixHttpConnection.readLine(src))
        assertNull(UnixHttpConnection.readLine(src))
    }
}
