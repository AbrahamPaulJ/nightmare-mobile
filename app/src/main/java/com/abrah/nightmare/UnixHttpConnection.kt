package com.abrah.nightmare

import android.net.LocalSocket
import android.net.LocalSocketAddress
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.net.URL

/**
 * ⭐⭐ HTTP/1.1 to the backend over an abstract-namespace Unix socket (backend-patches 059), shaped as an
 * [HttpURLConnection] so every caller in [Backend] stays as it was.
 *
 * ⚠⚠ Why not loopback TCP: a firewall that denies THIS APP network access drops 127.0.0.1 too. Found from a
 * tester's Xiaomi (SM8750) that started the backend with mobile data on and not with it off: the backend printed
 * "Server listening on 127.0.0.1:8189" and the app's connect sat in SYN_SENT until "no /health after 45s".
 * Reproduced on the S25 with `cmd connectivity set-package-networking-enabled false` (2026-11-29). AF_UNIX is not
 * IP, so no such rule reaches it.
 *
 * ⚠ The subset [Backend] uses, and nothing else: one request per connection (`Connection: close`), the body
 * buffered until the response is asked for, a chunked or sized or until-EOF reply. [disconnect] from another thread
 * ends a blocked read, which is how Cancel stops a render ([Backend.abortInFlight]).
 */
internal class UnixHttpConnection(url: URL, private val socketName: String) : HttpURLConnection(url) {

    private var body: ByteArrayOutputStream? = null
    private var socket: LocalSocket? = null
    private var statusLine: String? = null
    private var code = -1
    private val heads = LinkedHashMap<String, String>()
    private var stream: InputStream? = null

    @Volatile
    private var closed = false

    override fun connect() = Unit

    override fun usingProxy() = false

    override fun getOutputStream(): OutputStream {
        if (!doOutput) throw ProtocolException("doOutput is false")
        return body ?: ByteArrayOutputStream().also { body = it }
    }

    override fun getResponseCode(): Int {
        exchange()
        return code
    }

    override fun getInputStream(): InputStream {
        exchange()
        if (code >= 400) throw FileNotFoundException("HTTP $code for ${url.file}")
        return stream!!
    }

    override fun getErrorStream(): InputStream? = if (statusLine != null && code >= 400) stream else null

    override fun getHeaderFields(): Map<String?, List<String>> {
        exchange()
        return LinkedHashMap<String?, List<String>>().apply {
            put(null, listOf(statusLine.orEmpty()))
            heads.forEach { (k, v) -> put(k, listOf(v)) }
        }
    }

    override fun getHeaderField(name: String?): String? {
        exchange()
        return if (name == null) statusLine else heads.entries.firstOrNull { it.key.equals(name, true) }?.value
    }

    override fun disconnect() {
        closed = true
        socket?.let { s ->
            // ⚠ shutdownInput first: it is what wakes a read blocked on another thread.
            runCatching { s.shutdownInput() }
            runCatching { s.shutdownOutput() }
            runCatching { s.close() }
        }
    }

    private fun exchange() {
        if (statusLine != null) return
        if (closed) throw IOException("Socket closed")
        // ⚠ Read before `connected`: URLConnection refuses the request properties once connected.
        val props = requestProperties
        val s = LocalSocket()
        socket = s
        try {
            s.connect(LocalSocketAddress(socketName, LocalSocketAddress.Namespace.ABSTRACT))
        } catch (e: IOException) {
            // The same name HttpURLConnection gives a refused port, so a report reads the same.
            throw java.net.ConnectException("failed to connect to @$socketName: ${e.message}")
        }
        connected = true
        if (readTimeout > 0) s.soTimeout = readTimeout
        val payload = body?.toByteArray()
        val head = StringBuilder()
            .append(method).append(' ').append(url.file.ifEmpty { "/" }).append(" HTTP/1.1\r\n")
            .append("Host: localhost\r\nConnection: close\r\n")
        props.forEach { (k, vs) -> if (k != null) vs.forEach { v -> head.append(k).append(": ").append(v).append("\r\n") } }
        if (payload != null || method == "POST" || method == "PUT") head.append("Content-Length: ").append(payload?.size ?: 0).append("\r\n")
        head.append("\r\n")
        val out = s.outputStream
        out.write(head.toString().toByteArray(Charsets.ISO_8859_1))
        payload?.let { out.write(it) }
        out.flush()

        val input = TimeoutMapped(BufferedInputStream(s.inputStream, 64 * 1024))
        val status = readLine(input) ?: throw IOException("the backend closed the connection without answering")
        val parts = status.split(' ', limit = 3)
        code = parts.getOrNull(1)?.toIntOrNull() ?: throw ProtocolException("bad status line: $status")
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) heads[line.substring(0, colon).trim()] = line.substring(colon + 1).trim()
        }
        val te = heads.entries.firstOrNull { it.key.equals("Transfer-Encoding", true) }?.value
        val len = heads.entries.firstOrNull { it.key.equals("Content-Length", true) }?.value?.toLongOrNull()
        stream = when {
            te?.contains("chunked", true) == true -> Chunked(input) { closed }
            len != null -> Sized(input, len) { closed }
            else -> input
        }
        statusLine = status
    }

    /** ⚠ `SO_RCVTIMEO` on a LocalSocket fails a read with EAGAIN; [Backend]'s callers know a timeout by its type. */
    private inner class TimeoutMapped(private val src: InputStream) : InputStream() {
        private fun <T> mapped(f: () -> T): T = try {
            f()
        } catch (e: IOException) {
            if (!closed && e !is SocketTimeoutException &&
                (e.message?.contains("EAGAIN") == true || e.message?.contains("Try again") == true)
            ) throw SocketTimeoutException("Read timed out")
            throw e
        }
        override fun read(): Int = mapped { src.read() }
        override fun read(b: ByteArray, off: Int, len: Int): Int = mapped { src.read(b, off, len) }
        override fun available(): Int = mapped { src.available() }
        override fun close() = src.close()
    }

    internal class Sized(
        private val src: InputStream, private var left: Long, private val hungUp: () -> Boolean = { false },
    ) : InputStream() {
        override fun read(): Int {
            if (left <= 0) return -1
            val b = src.read()
            if (b >= 0) left-- else { left = 0; return ended(hungUp) }
            return b
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = src.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) { left = 0; return ended(hungUp) } else left -= n
            return n
        }
        override fun close() = src.close()
    }

    /** `Transfer-Encoding: chunked`, which httplib's content providers send (the SSE streams). */
    internal class Chunked(private val src: InputStream, private val hungUp: () -> Boolean = { false }) : InputStream() {
        private var left = 0L
        private var done = false

        private fun next(): Boolean {
            if (done) return false
            if (left > 0) return true
            // ⚠ Audit A01-1: an end of file where a chunk size should be is not the end of the body ([ended]).
            val line = readLine(src) ?: run { done = true; ended(hungUp); return false }
            val size = line.substringBefore(';').trim().toLongOrNull(16)
                ?: throw ProtocolException("bad chunk size: $line")
            if (size == 0L) {
                while (true) { val t = readLine(src) ?: break; if (t.isEmpty()) break }
                done = true
                return false
            }
            left = size
            return true
        }

        private fun endOfChunk() {
            if (left == 0L) readLine(src)
        }

        override fun read(): Int {
            if (!next()) return -1
            val b = src.read()
            if (b < 0) { done = true; return ended(hungUp) }
            left--
            endOfChunk()
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!next()) return -1
            val n = src.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) { done = true; return ended(hungUp) }
            left -= n
            endOfChunk()
            return n
        }

        override fun close() = src.close()
    }

    companion object {
        /** ⚠ The words a report shows for a backend that died mid-answer ([ended]). */
        internal const val CUT_SHORT = "the backend closed the stream before its end"

        /**
         * ⭐⭐ Audit A01-1: the body ended before the backend finished it. The backend always ends what it starts (the
         * `0` chunk, on success and on an error it caught), so an early end of file means its process went away. A TCP
         * `HttpURLConnection` throws there; a Unix socket whose peer dies gives a plain end of file, and this reader took
         * it as the end of the body: since 1.6.345 an engine that died mid-render read as "http 200. stream ended with no
         * complete event", with no reason, no exit code and no memory advice, and the budget learning never ran.
         * ⚠⚠ Not when the APP hung up ([hungUp], [disconnect]): that is how Cancel ends the blocked read, and a Cancel
         * read as a backend death would lower budgets and wait out [BackendProcess.awaitExit] on a live backend.
         */
        internal fun ended(hungUp: () -> Boolean): Int {
            if (hungUp()) return -1
            throw java.io.EOFException(CUT_SHORT)
        }

        /** One CRLF- or LF-ended line, without its ending; null at EOF before any byte. */
        internal fun readLine(src: InputStream): String? {
            val buf = ByteArrayOutputStream(64)
            while (true) {
                val b = src.read()
                if (b < 0) return if (buf.size() == 0) null else buf.toString("ISO-8859-1")
                if (b == '\n'.code) break
                buf.write(b)
            }
            val bytes = buf.toByteArray()
            val n = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
            return String(bytes, 0, n, Charsets.ISO_8859_1)
        }
    }
}
