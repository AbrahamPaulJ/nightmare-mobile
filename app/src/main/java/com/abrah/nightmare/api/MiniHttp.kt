package com.abrah.nightmare.api

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ⭐⭐ The Nightmare API's HTTP server — HTTP/1.1, one request per connection, nothing
 * else (`docs/AGENT-API.md` §3: NanoHTTPD-size, not Ktor). Pure `java.net`, so it is
 * tested on the JVM.
 *
 * ⚠ [allow] is asked about every peer BEFORE a byte is read: the server binds every
 * interface (a phone on Wi-Fi has no other way to be reached), and "LAN only" is
 * enforced here ([isLocalPeer]), not by the bind. [arrived] is asked too, about the connection's own end: on the
 * phone it refuses one that came in over mobile data ([ApiNetwork], local-api-2).
 * ⚠ Bounded: headers 16 KB in [HEAD_DEADLINE_MS], body [MAX_BODY] (base64 pictures), 30 s per read.
 * ⚠ A body over [OPEN_BODY] is read only when [admit] passes on the headers alone: a peer with no
 * token cannot make the phone allocate 64 MB per connection (pre-auth memory DoS).
 */
class MiniHttp(
    private val port: Int,
    private val handler: (Request, Response) -> Unit,
    private val allow: (InetAddress) -> Boolean = ::isLocalPeer,
    /** ⭐ Asked with the connection's LOCAL address, after [allow]: false closes it unanswered, as [allow] does. */
    private val arrived: (InetAddress) -> Boolean = { true },
    /** Asked with the body still EMPTY. Null = every body is read (the tests' plain servers). */
    private val admit: ((Request) -> Boolean)? = null,
    /**
     * ⭐ A connection closed with no answer, and why. ⚠ Added for LIST-N4 item 38: `/run` dropped (RemoteDisconnected
     * after 0 to 26 s) while the render went on, and these paths closed the socket without a word.
     */
    private val onDrop: (String) -> Unit = {},
    /** ⚠ The whole-request deadline of the head, and of a body read with no token asked (audit A07-9). The tests' is short. */
    private val deadlineMs: Long = HEAD_DEADLINE_MS,
    /** ⚠ The tests' only: a socket whose `accept` fails. */
    private val listen: () -> ServerSocket = ::ServerSocket,
) {
    class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        /** Lower-cased names. */
        val headers: Map<String, String>,
        val body: ByteArray,
        val peer: InetAddress,
    ) {
        fun text() = String(body, Charsets.UTF_8)
    }

    class Response internal constructor(private val out: OutputStream) {
        @Volatile var started = false
            private set

        /** ⭐ Headers every answer on this connection carries (the CORS set, [ApiSettings.CORS_HEADERS]). */
        val extra = LinkedHashMap<String, String>()

        private fun extraLines() = extra.entries.joinToString("") { "${it.key}: ${it.value}\r\n" }

        fun send(code: Int, type: String, body: ByteArray) {
            check(!started) { "response already started" }
            started = true
            val head = "HTTP/1.1 $code ${reason(code)}\r\n" +
                "Content-Type: $type\r\n" +
                "Content-Length: ${body.size}\r\n" +
                "Cache-Control: no-store\r\n" +
                extraLines() +
                "Connection: close\r\n\r\n"
            out.write(head.toByteArray(Charsets.UTF_8))
            out.write(body)
            out.flush()
        }

        fun json(code: Int, json: String) = send(code, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8))

        /**
         * ⭐ Server-sent events: the head now, then [Sse.event] per line of the run log.
         * ⚠ A write to a client that has gone is swallowed — the run it watches carries on
         * and its results stay fetchable.
         */
        fun sse(): Sse {
            check(!started) { "response already started" }
            started = true
            out.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream; charset=utf-8\r\n" +
                    "Cache-Control: no-store\r\n" + extraLines() + "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8),
            )
            out.flush()
            return Sse(out)
        }
    }

    class Sse internal constructor(private val out: OutputStream) {
        @Volatile var gone = false
            private set

        @Synchronized
        fun event(name: String, data: String) {
            if (gone) return
            try {
                val lines = data.split('\n').joinToString("") { "data: $it\n" }
                out.write("event: $name\n$lines\n".toByteArray(Charsets.UTF_8))
                out.flush()
            } catch (e: IOException) {
                gone = true
            }
        }
    }

    private var server: ServerSocket? = null
    private var pool: ExecutorService? = null
    /**
     * ⚠⚠ local-api-3: per peer, the connections whose request is still being read. One peer that kept 22 sockets
     * open, a byte at a time, and reconnected as each was dropped held every worker and the queue, `/cancel` with
     * them. A real client's head comes in one packet, so [PER_PEER] at once is plenty.
     */
    private val reading = HashMap<InetAddress, Int>()
    /**
     * ⚠⚠ Review of local-api-3: a connection past a peer's share waits here, in that peer's own line, instead of being
     * closed. A page loading six result pictures (every answer is `Connection: close`) opens six at once, before the
     * first head is read, and closing the last three broke those pictures. Past [QUEUE] in its line, one is closed.
     * ⚠ [reading] and [lines] change together under [lock], so a place freed while a socket is being parked is not lost.
     */
    private val lines = HashMap<InetAddress, ArrayDeque<Socket>>()
    private val lock = Any()

    /** True: [c] may be read now. False: it waits in its peer's line, or was closed past [QUEUE]. */
    private fun enterOrWait(peer: InetAddress, c: Socket): Boolean {
        val waiting = synchronized(lock) {
            val n = reading[peer] ?: 0
            if (n < PER_PEER) {
                reading[peer] = n + 1
                return true
            }
            val line = lines.getOrPut(peer) { ArrayDeque() }
            (line.size < QUEUE).also { if (it) line.addLast(c) }
        }
        if (!waiting) {
            onDrop("$peer already has $PER_PEER requests being read and $QUEUE waiting: connection closed")
            runCatching { c.close() }
        }
        return false
    }

    /** The peer's place is free: the next socket in its line takes it (returned), or the count goes down. */
    private fun leave(peer: InetAddress): Socket? = synchronized(lock) {
        val line = lines[peer]
        val next = line?.removeFirstOrNull()
        if (line != null && line.isEmpty()) lines.remove(peer)
        if (next == null) {
            val n = (reading[peer] ?: 1) - 1
            if (n > 0) reading[peer] = n else reading.remove(peer)
        }
        next
    }

    /** [c] holds one of [peer]'s places; that place passes on when its request is read or the work is refused. */
    private fun dispatch(p: ExecutorService, c: Socket, peer: InetAddress) {
        val slot = AtomicBoolean(true)
        val free: () -> Unit = { if (slot.getAndSet(false)) leave(peer)?.let { dispatch(p, it, peer) } }
        try {
            p.execute { try { serve(c, free) } finally { free() } }
        } catch (e: RejectedExecutionException) {
            runCatching { c.close() }
            free()
        }
    }

    val boundPort: Int get() = server?.localPort ?: -1

    @Synchronized
    fun start() {
        if (server != null) return
        val s = listen()
        s.reuseAddress = true
        s.bind(InetSocketAddress(port), 16)
        server = s
        // ⚠ A BOUNDED queue: with an unbounded one, slow clients holding every worker made each later socket wait
        // forever, holding a file descriptor apiece. A connection past the queue is closed at once.
        val p = ThreadPoolExecutor(
            THREADS, THREADS, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(QUEUE),
        ) { r -> Thread(r, "nm-api").apply { isDaemon = true } }
        pool = p
        Thread({
            while (!s.isClosed) {
                // ⚠ Audit A08-3: one failed accept (out of file descriptors, a peer gone before it was taken) ended this
                // thread, and the notification went on saying the API listens. Only [stop] ends it.
                val c = try { s.accept() } catch (e: IOException) {
                    if (s.isClosed) break
                    onDrop("connection not taken: ${e.javaClass.simpleName} ${e.message}")
                    Thread.sleep(ACCEPT_RETRY_MS)
                    continue
                }
                if (!allow(c.inetAddress)) {
                    runCatching { c.close() }
                    continue
                }
                // ⚠ local-api-2: a lookup that throws must not end this thread (A08-3); it serves, as before.
                if (!runCatching { arrived(c.localAddress) }.getOrDefault(true)) {
                    onDrop("${c.inetAddress} came in on a network the API refuses (mobile data): connection closed")
                    runCatching { c.close() }
                    continue
                }
                val peer = c.inetAddress
                if (enterOrWait(peer, c)) dispatch(p, c, peer)
            }
        }, "nm-api-accept").apply { isDaemon = true }.start()
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
        pool?.shutdownNow()
        pool = null
        synchronized(lock) {
            lines.values.forEach { line -> line.forEach { runCatching { it.close() } } }
            lines.clear()
            reading.clear()
        }
    }

    /** [readDone]: the request is read (or refused), so its peer's place in [reading] is free. */
    private fun serve(c: Socket, readDone: () -> Unit) {
        c.use { sock ->
            sock.soTimeout = READ_TIMEOUT_MS
            val out = sock.getOutputStream()
            val res = Response(out)
            var input: InputStream? = null
            val req = try {
                read(BufferedInputStream(sock.getInputStream()).also { input = it }, sock.inetAddress)
            } catch (e: BadRequest) {
                runCatching { res.json(e.code, err(e.message ?: "bad request")) }
                input?.let { drain(sock, it, e.unread) }
                return
            } catch (e: IOException) {
                onDrop("request not read: ${e.javaClass.simpleName} ${e.message}")
                return
            } catch (e: Throwable) {
                // ⚠⚠ Throwable, here and below: an Error escaping a pool thread (no uncaught handler) kills the WHOLE
                // app, mid-render, from one malformed request.
                runCatching { res.json(400, err(e.message ?: e.javaClass.simpleName)) }
                return
            } finally {
                readDone()
            }
            try {
                handler(req, res)
                if (!res.started) res.json(500, err("no response"))
            } catch (e: Throwable) {
                if (!res.started) runCatching { res.json(500, err(e.message ?: e.javaClass.simpleName)) }
                else onDrop("${req.method} ${req.path} broke after its answer started: ${e.javaClass.simpleName} ${e.message}")
            }
        }
    }

    /** [unread]: the body bytes still coming in, which [drain] reads and throws away. */
    private class BadRequest(val code: Int, message: String, val unread: Long = DRAIN_MAX) : Exception(message)

    /**
     * ⚠⚠ local-api-4: a request refused on its headers (no token for a big body, a chunked body, over 64 MB) was
     * closed with its body still coming in. That close sends a reset, and the client (curl, Python) said "connection
     * reset" in place of the sentence. The answer is out, so the end is sent, and what is left is read and thrown
     * away, at most [DRAIN_MAX] bytes in [DRAIN_MS].
     */
    private fun drain(sock: Socket, input: InputStream, unread: Long) {
        runCatching {
            sock.shutdownOutput()
            sock.soTimeout = DRAIN_MS
            val end = System.nanoTime() + DRAIN_MS * 1_000_000L
            val buf = ByteArray(8192)
            var left = minOf(unread, DRAIN_MAX)
            while (left > 0 && System.nanoTime() < end) {
                val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (n < 0) break
                left -= n
            }
        }
    }

    private fun read(input: InputStream, peer: InetAddress): Request {
        val head = ByteArrayOutputStream()
        var matched = 0
        // ⚠ The read timeout is per read: one byte every 29 s held a worker for days. The head has a whole-request deadline.
        val deadline = System.nanoTime() + deadlineMs * 1_000_000L
        while (matched < 4) {
            val b = input.read()
            if (b < 0) throw IOException("closed")
            if (System.nanoTime() > deadline) throw IOException("headers too slow")
            head.write(b)
            if (head.size() > MAX_HEAD) throw BadRequest(431, "headers too large")
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
        }
        val lines = head.toString("UTF-8").split("\r\n").filter { it.isNotEmpty() }
        val first = lines.firstOrNull()?.split(' ') ?: throw BadRequest(400, "no request line")
        if (first.size < 2) throw BadRequest(400, "bad request line")
        val headers = lines.drop(1).mapNotNull { l ->
            val i = l.indexOf(':')
            if (i <= 0) null else l.substring(0, i).trim().lowercase() to l.substring(i + 1).trim()
        }.toMap()
        // ⚠ A chunked body used to read as EMPTY and draw a misleading "give exactly one of flow and graph".
        if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
            throw BadRequest(411, "send a Content-Length, not a chunked body")
        }
        val length = headers["content-length"]?.let { it.toLongOrNull() ?: throw BadRequest(400, "bad Content-Length") } ?: 0L
        if (length < 0) throw BadRequest(400, "bad Content-Length")
        if (length > MAX_BODY) throw BadRequest(413, "body over ${MAX_BODY / (1024 * 1024)} MB")
        val target = first[1]
        val q = target.indexOf('?')
        // ⚠ A stray `%zz` threw IllegalArgumentException, which nothing caught.
        fun decode(s: String) = try {
            URLDecoder.decode(s, "UTF-8")
        } catch (e: IllegalArgumentException) {
            throw BadRequest(400, "bad percent-encoding in the address")
        }
        val path = decode(if (q >= 0) target.substring(0, q) else target)
        val query = if (q < 0) emptyMap() else target.substring(q + 1).split('&').filter { it.isNotEmpty() }.associate {
            val e = it.indexOf('=')
            if (e < 0) decode(it) to ""
            else decode(it.substring(0, e)) to decode(it.substring(e + 1))
        }
        val method = first[0].uppercase()
        if (length > OPEN_BODY && admit?.invoke(Request(method, path, query, headers, ByteArray(0), peer)) == false) {
            throw BadRequest(401, "a token is needed: Settings → Advanced → API on the phone", unread = length)
        }
        val body = ByteArray(length.toInt())
        var got = 0
        // ⚠⚠ Audit A07-9: a body up to [OPEN_BODY] is read before any token is asked for, and this loop had only the
        // per-read timeout: six connections sending one byte every 29 s held every worker for weeks, `/cancel` shut
        // out with the rest. Such a body shares the head's deadline. A larger one was admitted by its token (64 MB of
        // pictures over a slow link is a real upload) and keeps the per-read timeout alone.
        val bounded = length <= OPEN_BODY
        while (got < body.size) {
            val n = input.read(body, got, body.size - got)
            if (n < 0) throw IOException("body cut short")
            if (bounded && System.nanoTime() > deadline) throw IOException("body too slow")
            got += n
        }
        return Request(method, path, query, headers, body, peer)
    }

    companion object {
        const val MAX_HEAD = 16 * 1024
        const val MAX_BODY = 64L * 1024 * 1024
        const val READ_TIMEOUT_MS = 30_000
        const val HEAD_DEADLINE_MS = 30_000L
        /** ⚠ Between two failed accepts, so a condition that lasts does not spin a core. */
        private const val ACCEPT_RETRY_MS = 100L
        /** ⭐ The most a peer may send before [admit] has seen a token: an A1111 txt2img body with no picture fits. */
        const val OPEN_BODY = 64L * 1024
        /** ⚠ Small: one render runs at a time ([com.abrah.nightmare.RunLock]); the rest are reads. */
        const val THREADS = 6
        const val QUEUE = 16
        /** ⚠ The most [drain] reads of a refused request's body, and for how long. */
        const val DRAIN_MAX = 16L * 1024 * 1024
        const val DRAIN_MS = 3_000
        /** ⚠ Below [THREADS], so one peer always leaves workers free for the others ([reading]). */
        const val PER_PEER = 3

        fun err(message: String) = org.json.JSONObject().put("error", message).toString()

        fun reason(code: Int) = when (code) {
            200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 404 -> "Not Found"
            405 -> "Method Not Allowed"; 409 -> "Conflict"; 411 -> "Length Required"; 413 -> "Payload Too Large"
            431 -> "Request Header Fields Too Large"; 500 -> "Internal Server Error"
            503 -> "Service Unavailable"
            else -> "Status"
        }

        /**
         * ⭐⭐ Who may connect: loopback, the private ranges, link-local, and 100.64/10 —
         * carrier-grade NAT, which is where Tailscale puts a tailnet (so a PC on the
         * owner's tailnet reaches the phone). ⚠ Anything routable is refused before a
         * byte is read, token or not.
         */
        fun isLocalPeer(a: InetAddress): Boolean {
            if (a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress) return true
            val b = a.address
            if (b.size == 4) return (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64
            // IPv6 unique-local fc00::/7; an IPv4-mapped address is judged as IPv4.
            if ((b[0].toInt() and 0xFE) == 0xFC) return true
            val mapped = b.size == 16 && b.take(10).all { it.toInt() == 0 } && b[10].toInt() == -1 && b[11].toInt() == -1
            return mapped && isLocalPeer(InetAddress.getByAddress(b.copyOfRange(12, 16)))
        }
    }
}
