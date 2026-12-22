package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    /**
     * ⭐⭐ Audit A01-1: a body that ends before the backend finished it is the backend dying, and it throws, as TCP's
     * HttpURLConnection did. Taken as the end of the body, an engine that died mid-render read as "http 200. stream
     * ended with no complete event" with no reason, on every chip since 1.6.345.
     */
    @Test
    fun aBodyTheBackendDidNotFinishThrows() {
        fun cut(read: () -> Any?): Boolean = try { read(); false } catch (e: java.io.EOFException) {
            assertEquals(UnixHttpConnection.CUT_SHORT, e.message); true
        }
        fun bytes(s: String) = ByteArrayInputStream(s.toByteArray())
        // The end of file where the next chunk size should be (no `0` chunk), and inside a chunk.
        assertTrue(cut { UnixHttpConnection.Chunked(bytes("6\r\nevent:\r\n")).bufferedReader().readText() })
        assertTrue(cut { UnixHttpConnection.Chunked(bytes("6\r\neve")).bufferedReader().readText() })
        // A sized body with bytes still owed.
        assertTrue(cut { UnixHttpConnection.Sized(bytes("{\"ok\""), 8).bufferedReader().readText() })
        assertTrue(cut { UnixHttpConnection.Sized(bytes(""), 8).read() })
    }

    /** ⚠ …but not when the app hung up: that is how Cancel ends the blocked read, and it is not a backend death. */
    @Test
    fun theAppsOwnHangUpEndsQuietly() {
        fun bytes(s: String) = ByteArrayInputStream(s.toByteArray())
        assertEquals("event:", UnixHttpConnection.Chunked(bytes("6\r\nevent:\r\n")) { true }.bufferedReader().readText())
        assertEquals("eve", UnixHttpConnection.Chunked(bytes("6\r\neve")) { true }.bufferedReader().readText())
        assertEquals("{\"ok\"", UnixHttpConnection.Sized(bytes("{\"ok\""), 8) { true }.bufferedReader().readText())
    }

    /** ⚠ A result that had arrived is kept when the backend dies before the end of its stream; without one it failed. */
    @Test
    fun aStreamCutAfterItsResultStillGivesTheResult() {
        assertEquals(false, Ops.streamFailed(-1, complete = true))
        assertEquals(true, Ops.streamFailed(-1, complete = false))
        assertEquals(true, Ops.streamFailed(500, complete = false))
        assertEquals(false, Ops.streamFailed(200, complete = false))
    }
}
