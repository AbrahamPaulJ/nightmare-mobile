package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ [ModelInstaller.fetch] over byte ranges (a tester, 2026-10-13: slow China mirrors).
 * A local server, so every rule is exercised for real: ranges honoured, ranges refused
 * (one connection instead), and a resume from the `.mt.ranges` file.
 * ⚠ A bare [ServerSocket]: the Android unit-test classpath has no `com.sun` HTTP server.
 */
@RunWith(RobolectricTestRunner::class)
class ParallelFetchTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val body = ByteArray(1_000_003) { (it * 31 + it / 7).toByte() }
    private lateinit var server: ServerSocket
    private val ranged = AtomicInteger()
    @Volatile private var honourRanges = true
    /** This many requests for a range get the whole file. */
    private val wholes = AtomicInteger()
    private val asked = java.util.concurrent.ConcurrentLinkedQueue<Int>()
    /** `/page`: a mirror's error page, answered with a 200 to every request; [pageLength] says whether it names its size. */
    private val page = ByteArray(1_500) { 'x'.code.toByte() }
    @Volatile private var pageLength = true
    /** `/new`: the file re-uploaded upstream at another size, ranges honoured. */
    private val newer = ByteArray(body.size + 4_096) { (it * 13).toByte() }
    private val saved = ModelInstaller.parallelMinBytes

    @Before
    fun up() {
        ModelInstaller.parallelMinBytes = 1L shl 16
        server = ServerSocket(0, 16, java.net.InetAddress.getLoopbackAddress())
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                Thread { serve(s) }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun serve(s: java.net.Socket) = s.use {
        val reader = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val path = reader.readLine()?.split(' ')?.getOrNull(1) ?: return
        var range: String? = null
        while (true) {
            val line = reader.readLine() ?: return
            if (line.isEmpty()) break
            if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
        }
        val out = s.getOutputStream()
        if (path == "/page") {
            val length = if (pageLength) "Content-Length: ${page.size}\r\n" else ""
            out.write("HTTP/1.1 200 OK\r\n${length}Connection: close\r\n\r\n".toByteArray())
            out.write(page)
        } else if (path == "/nolength") {
            out.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(body)
        } else if (path == "/new" && range != null) {
            val (a, b) = range.removePrefix("bytes=").split('-')
            val start = a.toInt()
            val end = if (b.isEmpty()) newer.size - 1 else b.toInt()
            out.write(
                ("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $start-$end/${newer.size}\r\n" +
                    "Content-Length: ${end - start + 1}\r\nConnection: close\r\n\r\n").toByteArray(),
            )
            out.write(newer, start, end - start + 1)
        } else if (path == "/new") {
            out.write("HTTP/1.1 200 OK\r\nContent-Length: ${newer.size}\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(newer)
        } else if (range != null && honourRanges && wholes.getAndDecrement() <= 0) {
            asked += range.removePrefix("bytes=").substringBefore('-').toInt()
            ranged.incrementAndGet()
            val (a, b) = range.removePrefix("bytes=").split('-')
            val start = a.toInt()
            val end = if (b.isEmpty()) body.size - 1 else b.toInt()
            out.write(
                ("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $start-$end/${body.size}\r\n" +
                    "Content-Length: ${end - start + 1}\r\nConnection: close\r\n\r\n").toByteArray(),
            )
            out.write(body, start, end - start + 1)
        } else {
            out.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
            out.write(body)
        }
        out.flush()
    }

    @After
    fun down() {
        server.close()
        ModelInstaller.parallelMinBytes = saved
    }

    private val url get() = "http://127.0.0.1:${server.localPort}/f"
    private fun at(path: String) = "http://127.0.0.1:${server.localPort}$path"
    private fun dest() = File(ctx.cacheDir, "pf-${System.nanoTime()}.bin")

    @Test
    fun aBigFileArrivesOverFourRanges() {
        val d = dest()
        ModelInstaller.fetch(url, d, body.size.toLong(), "downloading", {})
        assertArrayEquals(body, d.readBytes())
        assertEquals(4, ranged.get())
        assertFalse("no partial left", File(d.path + ".mt").exists() || File(d.path + ".mt.ranges").exists())
    }

    @Test
    fun aServerThatIgnoresRangesGetsOneConnection() {
        honourRanges = false
        val d = dest()
        ModelInstaller.fetch(url, d, body.size.toLong(), "downloading", {})
        assertArrayEquals(body, d.readBytes())
        assertFalse(File(d.path + ".mt").exists())
    }

    @Test
    fun aParallelPartialResumesWhereItStopped() {
        val d = dest()
        val n = body.size.toLong()
        val starts = LongArray(4) { n * it / 4 }
        // Each range half done; the bytes for those halves already in the `.mt` file.
        val done = LongArray(4) { (n * (it + 1) / 4 - starts[it]) / 2 }
        java.io.RandomAccessFile(File(d.path + ".mt"), "rw").use { raf ->
            raf.setLength(n)
            for (i in 0 until 4) {
                raf.seek(starts[i])
                raf.write(body, starts[i].toInt(), done[i].toInt())
            }
        }
        File(d.path + ".mt.ranges").writeText(done.joinToString(" "))
        ModelInstaller.fetch(url, d, n, "downloading", {})
        assertArrayEquals(body, d.readBytes())
        assertEquals("each range asked only for its rest", 4, ranged.get())
    }

    /**
     * ⭐ downloads-1: a mirror answers with a 1.5 KB error page and a 200. It is not kept as the head of the file:
     * the fallback resumed after it, and HTML at the head of a file of the right length was installed for good.
     */
    @Test
    fun aMirrorErrorPageIsNotResumedByTheFallback() {
        for (named in listOf(true, false)) {
            pageLength = named
            val d = dest()
            ModelInstaller.fetchWithFallback(at("/page"), url, d, body.size.toLong(), "downloading", {})
            assertArrayEquals("error page names its size: $named", body, d.readBytes())
        }
    }

    /** ⭐ downloads-1: …and with no fallback, the page is not left as a part that "Download again" resumes. */
    @Test
    fun anErrorPageLeavesNoPartToResume() {
        for (named in listOf(true, false)) {
            pageLength = named
            val d = dest()
            assertNotNull(runCatching { ModelInstaller.fetch(at("/page"), d, body.size.toLong(), "downloading", {}) }.exceptionOrNull())
            assertFalse("error page names its size: $named", File(d.path + ".part").exists() || d.exists())
        }
    }

    /**
     * Review fix of downloads-1: a 200 that names no size, cancelled mid-way, keeps what arrived (its bytes are the
     * head of the file), and the next try resumes it with a range. Deleting it made every stall and cancel start over.
     */
    @Test
    fun aCancelledDownloadWithNoSizeKeepsItsPart() {
        ModelInstaller.parallelMinBytes = Long.MAX_VALUE
        val d = dest()
        var polls = 0
        val e = runCatching {
            ModelInstaller.fetch(at("/nolength"), d, body.size.toLong(), "downloading", {}, { ++polls > 3 })
        }.exceptionOrNull()
        assertTrue("cancelled, got $e", e is ModelInstaller.Cancelled)
        val part = File(d.path + ".part")
        assertTrue("the part was kept", part.exists() && part.length() > 0 && part.length() < body.size)
        ModelInstaller.fetch(url, d, body.size.toLong(), "downloading", {})
        assertArrayEquals(body, d.readBytes())
        assertEquals("resumed with one range", 1, ranged.get())
    }

    /** Review fix of downloads-1: the refusal gives an error page's size in KB, not "0 MB". */
    @Test
    fun aWrongFileUnderOneMegabyteIsSaidInKilobytes() {
        pageLength = true
        val e = runCatching { ModelInstaller.fetch(at("/page"), dest(), body.size.toLong(), "downloading", {}) }.exceptionOrNull()
        assertTrue("said: ${e?.message}", e?.message?.contains("(1 KB, this version expects 976 KB)") == true)
        assertEquals("21 MB", ModelInstaller.sizeText(21L shl 20))
    }

    /** ⭐ downloads-2: a file re-uploaded at another size is refused, not cut to the old length over four ranges. */
    @Test
    fun aFileChangedOnTheServerIsRefusedOverRanges() {
        val d = dest()
        val e = runCatching { ModelInstaller.fetch(at("/new"), d, body.size.toLong(), "downloading", {}) }.exceptionOrNull()
        assertNotNull("installed ${d.length()} bytes of a ${newer.size}-byte file", e)
        assertFalse(d.exists())
        assertFalse("no partial left", File(d.path + ".mt").exists() || File(d.path + ".mt.ranges").exists())
    }

    /** ⭐ downloads-2: …and on one connection it is refused before it is written, not downloaded whole and thrown away. */
    @Test
    fun aFileChangedOnTheServerIsRefusedOnOneConnection() {
        ModelInstaller.parallelMinBytes = Long.MAX_VALUE
        val d = dest()
        assertNotNull(runCatching { ModelInstaller.fetch(at("/new"), d, body.size.toLong(), "downloading", {}) }.exceptionOrNull())
        assertFalse(d.exists())
        assertFalse("nothing written", File(d.path + ".part").exists())
    }

    /** ⭐ downloads-3: the bytes already downloaded, whichever partial holds them. */
    @Test
    fun partialBytesCountsEveryKindOfPartial() {
        val d = dest()
        assertEquals(0L, ModelInstaller.partialBytes(d))
        File(d.path + ".part").writeBytes(ByteArray(700))
        assertEquals(700L, ModelInstaller.partialBytes(d))
        File(d.path + ".part").delete()
        java.io.RandomAccessFile(File(d.path + ".mt"), "rw").use { it.setLength(4_000) }
        File(d.path + ".mt.ranges").writeText("100 200 300 400")
        assertEquals(1_000L, ModelInstaller.partialBytes(d))
        d.writeBytes(ByteArray(4_000))
        assertEquals(4_000L, ModelInstaller.partialBytes(d))
    }

    /** A `.mt` with the first half of each of its four ranges. */
    private fun halfDone(d: File) {
        val n = body.size.toLong()
        val starts = LongArray(4) { n * it / 4 }
        val done = LongArray(4) { (n * (it + 1) / 4 - starts[it]) / 2 }
        java.io.RandomAccessFile(File(d.path + ".mt"), "rw").use { raf ->
            raf.setLength(n)
            for (i in 0 until 4) { raf.seek(starts[i]); raf.write(body, starts[i].toInt(), done[i].toInt()) }
        }
        File(d.path + ".mt.ranges").writeText(done.joinToString(" "))
    }

    /** ⭐ One answer with the whole file, to a download that holds bytes: they stay, and none is asked for twice. */
    @Test
    fun oneWholeFileAnswerKeepsWhatArrived() {
        val nap = ModelInstaller.nap
        ModelInstaller.nap = {}
        try {
            val d = dest()
            halfDone(d)
            wholes.set(2)
            ModelInstaller.fetch(url, d, body.size.toLong(), "downloading", {})
            assertArrayEquals(body, d.readBytes())
            val n = body.size.toLong()
            val halves = (0 until 4).map { i -> (n * i / 4 + (n * (i + 1) / 4 - n * i / 4) / 2).toInt() }
            assertEquals("only the second halves were asked for", halves, asked.sorted())
        } finally {
            ModelInstaller.nap = nap
        }
    }

    /** ⚠ A part begun on a host with ranges, then a host that has none: it still arrives, over one connection. */
    @Test
    fun aHostWithoutRangesStillFinishesAPartBegunElsewhere() {
        val nap = ModelInstaller.nap
        ModelInstaller.nap = {}
        try {
            val d = dest()
            halfDone(d)
            honourRanges = false
            ModelInstaller.fetch(url, d, body.size.toLong(), "downloading", {})
            assertArrayEquals(body, d.readBytes())
        } finally {
            ModelInstaller.nap = nap
        }
    }
}
