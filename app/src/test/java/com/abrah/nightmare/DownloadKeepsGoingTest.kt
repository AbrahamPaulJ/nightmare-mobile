package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ A download that is arriving does not give up ([ModelInstaller.fetch]). On a link that drops, a model of several GB
 * ended at every drop, and Download had to be pressed again each time.
 * The rule: tries are counted IN A ROW that brought nothing, the pause between them grows, and only the server's own
 * answer (404, 403, another file), the phone's storage or a cancel ends a download at once. ⚠ And since the tries come
 * by themselves, none of them may cost what is already on the phone.
 * ⚠ A bare [ServerSocket] that cuts its own connections, as [ParallelFetchTest]'s. ⚠ No test waits: the pause is
 * [ModelInstaller.nap], and here it only adds up what it was asked for.
 */
@RunWith(RobolectricTestRunner::class)
class DownloadKeepsGoingTest {

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    /** ⚠ 6 MB, for twenty connections of [CUT] bytes each: a try that brings under 256 KB counts as nothing. */
    private val body = ByteArray(6_400_007) { (it * 31 + it / 7).toByte() }
    private val n get() = body.size.toLong()
    private lateinit var server: ServerSocket

    /** One request: its number from 1, and where its Range starts (`null` for none). */
    private class Ask(val n: Int, val start: Long?)

    private sealed class Reply {
        /**
         * The file, or the range asked for, and the connection closed after [cut] bytes of it.
         * [torn]: how that cut looks to the JDK. `false` names the size and stops short (the read reports a normal
         * end), `true` leaves a chunk unfinished (the read throws). A phone throws for both.
         * [whole]: a 200 with the whole file, whatever range was asked for.
         * [early]: a range that begins this many bytes before the one asked for, and says so.
         */
        class Bytes(
            val cut: Long = Long.MAX_VALUE,
            val torn: Boolean = false,
            val whole: Boolean = false,
            val early: Long = 0L,
        ) : Reply()

        /** 1.5 KB that is not the file, with a 200: its size [named] or not, or [torn] as [Bytes] is. */
        class Page(val named: Boolean = false, val torn: Boolean = false) : Reply()

        /** A status and no body. */
        class Status(val code: Int) : Reply()

        /**
         * The range asked for, [first] bytes of it, then [then], and the connection stays open: [drips] more of the file
         * a little at a time, or the server hangs up. ⚠ Never silent: Java on a PC closes a connection from another thread only
         * once a waiting read has timed out (60 s here), Android at once. It ends when the client closes it ([closed]).
         */
        class Open(val first: Long, val drips: Boolean, val then: () -> Unit) : Reply()

        /** The connection closed with no answer at all. */
        object HangUp : Reply()
    }

    @Volatile private var reply: (Ask) -> Reply = { Reply.Bytes() }
    private val asks = AtomicInteger()

    /** Connections of a [Reply.Open] that the client closed. */
    private val closed = AtomicInteger()

    /** What the last progress line said is here. */
    private val got = AtomicLong()

    /** Where each request's Range started, in the order they arrived; -1 for a request with none. */
    @Volatile private var asked = java.util.concurrent.CopyOnWriteArrayList<Long>()

    /** Every pause the downloader asked for, in ms, added up. */
    private val napped = AtomicLong()
    private val phases = mutableListOf<String>()
    private val made = mutableListOf<File>()
    private val savedNap = ModelInstaller.nap
    private val savedHold = ModelInstaller.onHold
    private val savedMin = ModelInstaller.parallelMinBytes

    @Before
    fun up() {
        ModelInstaller.coldForTest()
        ModelInstaller.nap = { napped.addAndGet(it) }
        open()
    }

    /**
     * A server with an empty list of requests. ⚠ For the download after one whose ranges were ended together: their last requests are
     * still on their way then, and a busy PC noted them only after the list was emptied, as if the next download had asked twice.
     */
    private fun open() {
        val own = ServerSocket(0, 64, java.net.InetAddress.getLoopbackAddress())
        val log = java.util.concurrent.CopyOnWriteArrayList<Long>()
        server = own
        asked = log
        Thread {
            while (!own.isClosed) {
                val s = runCatching { own.accept() }.getOrNull() ?: break
                Thread { serve(s, log) }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun serve(s: java.net.Socket, log: MutableList<Long>) {
        s.use {
            val reader = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
            reader.readLine() ?: return
            var range: String? = null
            while (true) {
                val line = reader.readLine() ?: return
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
            }
            val start = range?.removePrefix("bytes=")?.substringBefore('-')?.toLong()
            log.add(start ?: -1L)
            val r = reply(Ask(asks.incrementAndGet(), start))
            val out = s.getOutputStream()
            // ⚠ A client that has its answer (a refusal, a cancel) hangs up while the body is still being written.
            runCatching {
                when (r) {
                    is Reply.HangUp -> Unit
                    is Reply.Status ->
                        out.write("HTTP/1.1 ${r.code} No\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    is Reply.Page -> {
                        val page = ByteArray(1_500) { 'x'.code.toByte() }
                        val head = when {
                            r.torn -> "Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n${java.lang.Long.toHexString(9_000L)}\r\n"
                            r.named -> "Content-Length: ${page.size}\r\nConnection: close\r\n\r\n"
                            else -> "Connection: close\r\n\r\n"
                        }
                        out.write("HTTP/1.1 200 OK\r\n$head".toByteArray())
                        out.write(page)
                    }
                    is Reply.Open -> {
                        val from = start ?: 0L
                        val to = range?.substringAfter('-')?.toLongOrNull() ?: (n - 1)
                        val status = if (start == null) "200 OK" else "206 Partial Content\r\nContent-Range: bytes $from-$to/$n"
                        out.write("HTTP/1.1 $status\r\nContent-Length: ${to - from + 1}\r\nConnection: close\r\n\r\n".toByteArray())
                        out.write(body, from.toInt(), r.first.toInt())
                        out.flush()
                        r.then()
                        var at = from + r.first
                        val left = runCatching {
                            while (r.drips && at <= to) {
                                val size = minOf(16_384L, to - at + 1).toInt()
                                out.write(body, at.toInt(), size)
                                at += size
                                Thread.sleep(5)
                            }
                        }.isFailure
                        if (left) closed.incrementAndGet()
                    }
                    is Reply.Bytes -> {
                        val ranged = start != null && !r.whole
                        val from = if (ranged) start!! - r.early else 0L
                        val to = if (ranged) range!!.substringAfter('-').toLongOrNull() ?: (n - 1) else n - 1
                        val length = to - from + 1
                        val sent = minOf(length, r.cut).toInt()
                        val head = if (ranged) {
                            "HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $from-$to/$n\r\n"
                        } else {
                            "HTTP/1.1 200 OK\r\n"
                        }
                        if (r.torn) {
                            // One chunk announced whole: cut short, its end never comes.
                            val chunk = java.lang.Long.toHexString(length)
                            out.write("${head}Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n$chunk\r\n".toByteArray())
                            out.write(body, from.toInt(), sent)
                            if (sent.toLong() == length) out.write("\r\n0\r\n\r\n".toByteArray())
                        } else {
                            out.write("${head}Content-Length: $length\r\nConnection: close\r\n\r\n".toByteArray())
                            out.write(body, from.toInt(), sent)
                        }
                    }
                }
                out.flush()
            }
        }
    }

    @After
    fun down() {
        server.close()
        ModelInstaller.nap = savedNap
        ModelInstaller.onHold = savedHold
        ModelInstaller.parallelMinBytes = savedMin
        made.forEach { ModelInstaller.discard(it) }
    }

    private val url get() = "http://127.0.0.1:${server.localPort}/f"
    private fun dest() = File(ctx.cacheDir, "kg-${System.nanoTime()}.bin").also { made += it }
    private fun part(d: File) = File(d.path + ".part")
    private fun mt(d: File) = File(d.path + ".mt")
    private fun ranges(d: File) = File(d.path + ".mt.ranges")

    /** Which of the four ranges a request that starts at [start] belongs to. */
    private fun rangeOf(start: Long) = (0 until 4).last { start >= n * it / 4 }

    /** One download of the file; what it threw, or `null` when it arrived. */
    private fun fetch(d: File, isCancelled: () -> Boolean = { false }): Throwable? = runCatching {
        ModelInstaller.fetch(url, d, n, "downloading", { phases += it.phase; got.set(it.done) }, isCancelled)
    }.exceptionOrNull()

    private fun oneConnection() {
        ModelInstaller.parallelMinBytes = Long.MAX_VALUE
    }

    private fun fourRanges() {
        ModelInstaller.parallelMinBytes = 1L shl 16
    }

    // ---- a link that drops, and comes back -----------------------------------

    /** ⭐ Every connection ends after 300 KB, twenty-one times, and the file still arrives whole. */
    @Test
    fun aLinkThatDropsTwentyTimesStillDeliversTheFile() {
        oneConnection()
        reply = { Reply.Bytes(cut = CUT, torn = it.n % 2 == 0) }
        val d = dest()
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
        assertTrue("dropped ${asks.get() - 1} times", asks.get() > 20)
        assertFalse("no partial left", part(d).exists())
    }

    /** …and over four ranges. ⚠ This one held before too: a range's three tries were already counted in a row. */
    @Test
    fun fourRangesThatDropTwentyTimesStillDeliverTheFile() {
        fourRanges()
        reply = { Reply.Bytes(cut = CUT, torn = it.n % 2 == 0) }
        val d = dest()
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
        assertTrue("dropped ${asks.get() - 4} times", asks.get() > 20)
        assertFalse("no partial left", mt(d).exists() || ranges(d).exists())
    }

    /**
     * ⭐ The link is gone for six tries in a row after the file began, then back: one download, no second press.
     * The pauses grow: 1 s after the drop, then 1, 2, 4, 8, 16 and 30 s. The bar says what it is doing meanwhile.
     */
    @Test
    fun aLinkGoneForSixTriesComesBackIntoTheSameDownload() {
        oneConnection()
        reply = { if (it.n == 1) Reply.Bytes(cut = CUT) else if (it.n <= 7) Reply.Status(503) else Reply.Bytes() }
        val d = dest()
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
        assertEquals("the drop, six refusals, the rest", 8, asks.get())
        assertEquals("asked for the rest only", CUT, asked.last())
        assertEquals(62_000L, napped.get())
        assertEquals(7, phases.count { it == "reconnecting" })
    }

    /** …and each of four ranges through six refusals in a row. Three ended the whole download before. */
    @Test
    fun fourRangesRefusedSixTimesEachCarryOn() {
        fourRanges()
        val seen = java.util.concurrent.ConcurrentHashMap<Int, AtomicInteger>()
        reply = {
            val k = seen.computeIfAbsent(rangeOf(it.start!!)) { AtomicInteger() }.incrementAndGet()
            if (k == 1) Reply.Bytes(cut = CUT) else if (k <= 7) Reply.Status(503) else Reply.Bytes()
        }
        val d = dest()
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
        assertEquals("per range: the drop, six refusals, the rest", 32, asks.get())
    }

    /** ⭐ A body that ends before its size is a drop: asked for the rest, not "stopped short" at the first one. */
    @Test
    fun aBodyThatEndsEarlyIsAskedForTheRest() {
        oneConnection()
        reply = { if (it.n == 1) Reply.Bytes(cut = 1_000_000) else Reply.Bytes() }
        val d = dest()
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
        assertEquals(listOf(-1L, 1_000_000L), asked.toList())
    }

    // ---- a link that does not come back ---------------------------------------

    /**
     * ⭐ Eight tries in a row with nothing, then the sentence, and the sentence is true: the next Download resumes.
     * 92 s of pauses: 1 s after the drop, then 1, 2, 4, 8, 16, 30 and 30 s between the eight tries.
     */
    @Test
    fun aLinkThatDiesAfterTheFileBeganIsAskedEightTimes() {
        oneConnection()
        reply = { if (it.n == 1) Reply.Bytes(cut = 2_200_000) else Reply.HangUp }
        val d = dest()
        val e = fetch(d)
        assertEquals("the download stopped short. 2 of 6 MB arrived (${d.name}). Download again to resume.", e?.message)
        assertFalse("the host had answered", e is ModelInstaller.NoAnswer)
        assertEquals(92_000L, napped.get())
        assertEquals(2_200_000L, part(d).length())

        reply = { Reply.Bytes() }
        asked.clear()
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
        assertEquals("the next download asked for the rest only", listOf(2_200_000L), asked.toList())
    }

    /**
     * ⭐ A download that never started gives up after three tries (pauses of 1 and 2 s), and says the host did not
     * answer: eight tries of a 30 s connect timeout kept a person five minutes from that sentence.
     * ⚠ Over four ranges too, and no single connection is tried after them: it would wait for the same silence.
     */
    @Test
    fun aDownloadThatNeverStartedGivesUpAfterThreeTries() {
        reply = { Reply.HangUp }
        oneConnection()
        val d = dest()
        val e = fetch(d)
        assertTrue("got $e", e is ModelInstaller.NoAnswer && !e.arriving)
        assertEquals("127.0.0.1 did not answer (${d.name}). Check the connection, then download again.", e?.message)
        assertEquals(3_000L, napped.get())

        fourRanges()
        ModelInstaller.coldForTest()
        napped.set(0)
        val d4 = dest()
        val e4 = fetch(d4)
        assertTrue("got $e4", e4 is ModelInstaller.NoAnswer && !e4.arriving)
        assertEquals("127.0.0.1 did not answer (${d4.name}). Check the connection, then download again.", e4?.message)
        assertTrue("three tries a range, paused ${napped.get()} ms", napped.get() in 3_000L..12_000L)
        assertFalse("nothing left behind", mt(d4).exists() || ranges(d4).exists() || part(d4).exists())
    }

    /**
     * …while the next file of a model that was arriving a moment ago keeps its eight tries (91 s of pauses). ⚠ And that
     * silence is a link that dropped, not a host out of reach: [ModelInstaller.hfUnreachable] leaves it alone.
     */
    @Test
    fun theNextFileOfADownloadThatWasArrivingKeepsEightTries() {
        for (four in listOf(false, true)) {
            if (four) fourRanges() else oneConnection()
            reply = { Reply.Bytes() }
            assertNull(fetch(dest()))
            napped.set(0)
            reply = { Reply.HangUp }
            val e = fetch(dest())
            assertTrue("got $e", e is ModelInstaller.NoAnswer && e.arriving)
            if (!four) assertEquals(91_000L, napped.get())
        }
    }

    /** …all eight, also when each of them waits out its timeout: the last byte is then more than two minutes old. */
    @Test
    fun theEightTriesDoNotRunOutWithTheClock() {
        oneConnection()
        assertNull(fetch(dest()))
        napped.set(0)
        reply = {
            android.os.SystemClock.sleep(30_000)
            Reply.HangUp
        }
        assertTrue(fetch(dest()) is ModelInstaller.NoAnswer)
        assertEquals(91_000L, napped.get())
    }

    /** ⚠ …and a host that never answered gets three, whatever another one delivered a moment ago. */
    @Test
    fun aSilentHostIsNotKeptAliveByAnother() {
        oneConnection()
        assertNull(fetch(dest()))
        napped.set(0)
        reply = { Reply.HangUp }
        val d = dest()
        val e = runCatching {
            ModelInstaller.fetch(url.replace("127.0.0.1", "localhost"), d, n, "downloading", {})
        }.exceptionOrNull()
        assertEquals("localhost did not answer (${d.name}). Check the connection, then download again.", e?.message)
        assertEquals(3_000L, napped.get())
    }

    /** ⭐ Two addresses, and no answer from either: said of the first, the one the file is at. */
    @Test
    fun whenNeitherAddressAnswersTheFirstIsNamed() {
        oneConnection()
        reply = { Reply.HangUp }
        val e = runCatching {
            ModelInstaller.fetchWithFallback(url.replace("127.0.0.1", "localhost"), url, dest(), n, "downloading", {})
        }.exceptionOrNull()
        assertEquals("got $e", "localhost", (e as? ModelInstaller.NoAnswer)?.host)
    }

    /**
     * ⭐ Four ranges that die after the file began: the sentence, and what `.mt.ranges` then claims is in `.mt` byte
     * for byte (it may be behind the data, never ahead), so the next Download asks each range for its rest only.
     */
    @Test
    fun fourRangesThatDieKeepWhatTheyHoldForTheNextDownload() {
        fourRanges()
        val begun = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
        reply = { if (begun.add(rangeOf(it.start!!))) Reply.Bytes(cut = 600_000) else Reply.HangUp }
        val d = dest()
        val e = fetch(d)
        val said = Regex("""the download stopped short\. \d of 6 MB arrived \(.+\)\. Download again to resume\.""")
        assertTrue("said: ${e?.message}", said.matches(e?.message ?: ""))
        assertTrue("eight tries in a row, paused ${napped.get()} ms", napped.get() >= 92_000L)

        val starts = LongArray(4) { n * it / 4 }
        val claimed = ranges(d).readText().trim().split(' ').map { it.toLong() }
        val held = mt(d).readBytes()
        for (i in 0 until 4) {
            val a = starts[i].toInt()
            val b = (starts[i] + claimed[i]).toInt()
            assertArrayEquals("range $i claims ${claimed[i]}", body.copyOfRange(a, b), held.copyOfRange(a, b))
        }
        assertTrue("the range that gave up had its 600 KB: $claimed", claimed.sum() >= 600_000L)

        reply = { Reply.Bytes() }
        server.close()
        open()
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
        assertEquals("each range asked for its rest", List(4) { starts[it] + claimed[it] }, asked.sorted())
    }

    /**
     * ⚠ The record of what four ranges hold is written over in place, as long as the one before whatever it counts (here
     * six digits a range, then seven). Emptied first, a full disk or a killed app left it empty, and the next Download
     * deleted the whole `.mt` for it.
     */
    @Test
    fun theRecordOfTheRangesIsWrittenOverInPlace() {
        fourRanges()
        val d = dest()
        val records = List(2) {
            val begun = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
            reply = { ask -> if (begun.add(rangeOf(ask.start ?: 0L))) Reply.Bytes(cut = 700_000) else Reply.HangUp }
            assertFalse("the link died", fetch(d) == null)
            ranges(d).readText()
        }
        assertFalse("more arrived the second time: $records", records[0] == records[1])
        assertEquals("one length: $records", records[0].length, records[1].length)
        reply = { Reply.Bytes() }
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
    }

    /** ⭐ A host that keeps answering "later" (429, 5xx) is tried again like a drop, and the sentence says who refused. */
    @Test
    fun aHostThatKeepsSayingLaterIsSaidSo() {
        oneConnection()
        reply = { Reply.Status(429) }
        val d = dest()
        val e = fetch(d)
        assertEquals("127.0.0.1 is turning downloads away for now (HTTP 429, ${d.name}). Download again later.", e?.message)
        assertFalse("it did answer", e is ModelInstaller.NoAnswer)
        assertEquals(3, asks.get())

        asks.set(0)
        reply = { if (it.n == 1) Reply.Bytes(cut = 2_200_000) else Reply.Status(429) }
        val d2 = dest()
        assertEquals(
            "127.0.0.1 is turning downloads away for now (HTTP 429, ${d2.name}). " +
                "2 of 6 MB are kept. Download again later to resume.",
            fetch(d2)?.message,
        )
        assertEquals("the drop, then eight refusals in a row", 9, asks.get())
        assertEquals(2_200_000L, part(d2).length())
    }

    // ---- an answer that is not the rest of the file ----------------------------

    /**
     * ⭐⭐ After a drop a mirror sends a page with a 200, its size named or not. What had arrived stays, and the rest is
     * asked for again. It was deleted, or cut to nothing: several GB gone, and nobody had pressed anything.
     */
    @Test
    fun aPageInPlaceOfTheRestCostsNothing() {
        oneConnection()
        for (named in listOf(true, false)) {
            asks.set(0)
            asked.clear()
            reply = { if (it.n == 1) Reply.Bytes(cut = 2_200_000) else if (it.n == 2) Reply.Page(named) else Reply.Bytes() }
            val d = dest()
            assertNull("the page names its size: $named", fetch(d))
            assertArrayEquals(body, d.readBytes())
            assertEquals("the rest, asked for twice", listOf(-1L, 2_200_000L, 2_200_000L), asked.toList())
        }
    }

    /** ⭐ …and on each of four ranges: it threw away what all four held and began again over one connection. */
    @Test
    fun aPageOnARangeCostsNothing() {
        fourRanges()
        for (named in listOf(true, false)) {
            asked.clear()
            val seen = java.util.concurrent.ConcurrentHashMap<Int, AtomicInteger>()
            reply = { ask ->
                val k = seen.computeIfAbsent(rangeOf(ask.start ?: 0L)) { AtomicInteger() }.incrementAndGet()
                if (ask.start == null) Reply.Bytes() else if (k == 1) Reply.Bytes(cut = CUT) else if (k == 2) Reply.Page(named) else Reply.Bytes()
            }
            val d = dest()
            assertNull("the page names its size: $named", fetch(d))
            assertArrayEquals(body, d.readBytes())
            assertEquals("per range: the drop, the page, the rest", 12, asked.size)
            assertFalse("the whole file was never asked for: $asked", -1L in asked)
        }
    }

    /** ⭐ A page that stays is asked eight times in a row. Then the sentence, and the next Download resumes. */
    @Test
    fun aPageThatStaysEndsTheDownloadAndCostsNothing() {
        oneConnection()
        reply = { if (it.n == 1) Reply.Bytes(cut = 2_200_000) else Reply.Page(named = it.n % 2 == 0) }
        val d = dest()
        assertEquals("the download stopped short. 2 of 6 MB arrived (${d.name}). Download again to resume.", fetch(d)?.message)
        assertEquals("the drop, then eight pages", 9, asks.get())
        assertEquals(2_200_000L, part(d).length())
        reply = { Reply.Bytes() }
        asked.clear()
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
        assertEquals("asked for the rest only", listOf(2_200_000L), asked.toList())

        fourRanges()
        val begun = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
        reply = { if (begun.add(rangeOf(it.start ?: 0L))) Reply.Bytes(cut = 600_000) else Reply.Page(named = it.n % 2 == 0) }
        val d4 = dest()
        val said = Regex("""the download stopped short\. \d of 6 MB arrived \(.+\)\. Download again to resume\.""")
        val e4 = fetch(d4)
        assertTrue("said: ${e4?.message}", said.matches(e4?.message ?: ""))
        val claimed = ranges(d4).readText().trim().split(' ').map { it.toLong() }
        assertTrue("kept what it held: $claimed", claimed.sum() >= 600_000L)
        reply = { Reply.Bytes() }
        asked.clear()
        assertNull(fetch(d4))
        assertArrayEquals(body, d4.readBytes())
        assertTrue("each range asked for its rest: $asked", asked.containsAll(List(4) { n * it / 4 + claimed[it] }))
        assertFalse("the whole file was never asked for: $asked", -1L in asked)
    }

    /**
     * ⚠⚠ A page at the very start that names no size and is cut off by a drop: not the head of the file. It was kept as
     * that, and the next try asked for "the rest": the right length, with a page in front.
     */
    @Test
    fun aTornPageIsNotTheHeadOfTheFile() {
        oneConnection()
        reply = { if (it.n == 1) Reply.Page(torn = true) else Reply.Bytes() }
        val d = dest()
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
        assertEquals("both times from the start", listOf(-1L, -1L), asked.toList())
    }

    /**
     * ⭐ A server without ranges sends the file from its start after every drop. A pass that breaks off sooner than the
     * one before takes nothing away: what is here is read past. It was cut to nothing first, and written again.
     */
    @Test
    fun aPassThatBreaksOffSoonerTakesNothingAway() {
        oneConnection()
        reply = { if (it.n == 1) Reply.Bytes(cut = 3_000_000, whole = true) else Reply.Bytes(cut = 1_000_000, whole = true) }
        val d = dest()
        assertEquals("the download stopped short. 2 of 6 MB arrived (${d.name}). Download again to resume.", fetch(d)?.message)
        assertArrayEquals(body.copyOf(3_000_000), part(d).readBytes())

        reply = { Reply.Bytes(whole = true) }
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
    }

    /** ⚠ A mirror that rounds a range down: what is here is read past too. One that begins too far on leaves a hole: refused. */
    @Test
    fun aRangeFromAnotherPlaceIsNeverWrittenAtOurs() {
        oneConnection()
        reply = { if (it.n == 1) Reply.Bytes(cut = 1_000_000) else Reply.Bytes(early = 100_000L) }
        val d = dest()
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())

        asks.set(0)
        reply = { if (it.n == 1) Reply.Bytes(cut = 1_000_000) else Reply.Bytes(early = -100_000L) }
        val hole = dest()
        val e = fetch(hole)
        assertTrue("said: ${e?.message}", e?.message?.contains("from the wrong place") == true)
        assertFalse("nothing to resume wrongly", hole.exists() || part(hole).exists())
    }

    // ---- what is not asked again ------------------------------------------------

    /** ⚠⚠ After a drop the server sends the whole file with a 200: what is here is read past, never written twice. */
    @Test
    fun aWholeFileAnsweringAResumeIsNeverAppended() {
        oneConnection()
        reply = { if (it.n == 1) Reply.Bytes(cut = 1_000_000) else Reply.Bytes(whole = true) }
        val d = dest()
        assertNull(fetch(d))
        assertEquals(n, d.length())
        assertArrayEquals(body, d.readBytes())
        assertEquals(2, asks.get())

        // Over four ranges: one connection takes the whole file instead, as before.
        fourRanges()
        val begun = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()
        reply = {
            val start = it.start
            if (start != null && begun.add(rangeOf(start))) Reply.Bytes(cut = CUT) else Reply.Bytes(whole = true)
        }
        val d4 = dest()
        assertNull(fetch(d4))
        assertEquals(n, d4.length())
        assertArrayEquals(body, d4.readBytes())
        assertFalse("no partial left", mt(d4).exists() || ranges(d4).exists())
    }

    // ---- stopped by the system ([DownloadJob]) ---------------------------------

    /**
     * ⭐ The system stops the transfer in the middle of the file: nothing is asked while it lasts, however long that is, and
     * then the rest arrives in the same download. ⚠ No byte of what was here is fetched again.
     */
    @Test
    fun stoppedByTheSystemItWaitsAndGoesOn() {
        oneConnection()
        val held = java.util.concurrent.atomic.AtomicBoolean()
        val naps = AtomicInteger()
        var asksDuring = -1
        ModelInstaller.onHold = { held.get() }
        // ⚠ Not a hang-up: the JDK asks once more by itself after one.
        reply = { if (it.n == 1) { held.set(true); Reply.Status(503) } else if (it.n == 2) Reply.Bytes(cut = CUT) else Reply.Bytes() }
        ModelInstaller.nap = { if (held.get() && naps.incrementAndGet() == 5_000) { asksDuring = asks.get(); held.set(false) } }
        val d = dest()
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
        assertEquals("nothing was asked during the wait", 1, asksDuring)
        assertEquals("the rest from where the file stood", listOf(-1L, -1L, CUT), asked.toList())
        assertTrue(phases.contains("reconnecting"))
    }

    /** ⭐ …with four connections open and bytes arriving. They close, all four wait, and what they hold stays. */
    @Test
    fun fourRangesStoppedByTheSystemGoOnFromWhatTheyHold() {
        fourRanges()
        val held = java.util.concurrent.atomic.AtomicBoolean()
        val cuts = AtomicInteger()
        val naps = AtomicInteger()
        var asksDuring = -1
        ModelInstaller.onHold = { held.get() }
        reply = {
            if (cuts.incrementAndGet() <= 4) {
                if (cuts.get() >= 4) held.set(true)
                Reply.Bytes(cut = CUT)
            } else Reply.Bytes()
        }
        ModelInstaller.nap = {
            Thread.sleep(1)
            if (held.get() && naps.incrementAndGet() == 800) { asksDuring = asks.get(); held.set(false) }
        }
        val d = dest()
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
        assertTrue("asked $asksDuring times by the end of the wait", asksDuring in 4..8)
        assertFalse(mt(d).exists() || ranges(d).exists())
        // ⚠ A range starts over only when it brought nothing, never once its bytes are on the disk.
        (0 until 4).forEach { r ->
            val starts = asked.filter { rangeOf(it) == r }
            assertEquals("range $r went back", starts.sorted(), starts)
        }
    }

    /** ⭐ Cancel during that wait. */
    @Test
    fun aCancelWhileTheSystemHoldsItIsACancel() {
        ModelInstaller.onHold = { true }
        for (setUp in listOf(::oneConnection, ::fourRanges)) {
            setUp()
            val cancelled = java.util.concurrent.atomic.AtomicBoolean()
            ModelInstaller.nap = { cancelled.set(true) }
            val e = fetch(dest()) { cancelled.get() }
            assertTrue("got $e", e is ModelInstaller.Cancelled)
        }
        assertEquals("nothing was asked", 0, asks.get())
    }

    /** ⭐ Cancel pressed during a pause: back within one 100 ms slice of it, as a cancel, with nothing asked again. */
    @Test
    fun aCancelDuringAPauseReturnsAtOnce() {
        oneConnection()
        reply = { Reply.Status(503) }
        var cancelled = false
        val naps = AtomicInteger()
        ModelInstaller.nap = {
            naps.incrementAndGet()
            cancelled = true
        }
        val e = fetch(dest()) { cancelled }
        assertTrue("got $e", e is ModelInstaller.Cancelled)
        assertEquals("the slice the cancel came in was the last", 1, naps.get())
        assertEquals(1, asks.get())
    }

    /** …and while four ranges wait, a cancel is a cancel: not the sentence of a range that ran out of tries. */
    @Test
    fun aCancelWhileFourRangesWaitIsACancel() {
        fourRanges()
        reply = { Reply.Status(503) }
        val cancelled = java.util.concurrent.atomic.AtomicBoolean()
        ModelInstaller.nap = { cancelled.set(true) }
        val e = fetch(dest()) { cancelled.get() }
        assertTrue("got $e", e is ModelInstaller.Cancelled)
    }

    /** ⚠ The server's own answer is asked once: a 404, a 403 or a 401 does not change on the next try. */
    @Test
    fun aRefusalIsAskedOnce() {
        oneConnection()
        for (code in listOf(404, 403, 401)) {
            asks.set(0)
            reply = { Reply.Status(code) }
            val e = fetch(dest())
            assertTrue("said: ${e?.message}", e?.message?.contains("HTTP $code") == true)
            assertEquals("HTTP $code", 1, asks.get())
        }
        assertEquals("no pause", 0L, napped.get())
    }

    /** …over four ranges too: each asks once, then one connection once. Three tries a range before, seconds apart. */
    @Test
    fun aRefusalOverFourRangesIsNotAskedAgain() {
        fourRanges()
        reply = { Reply.Status(404) }
        val d = dest()
        val e = fetch(d)
        assertTrue("said: ${e?.message}", e?.message?.contains("HTTP 404") == true)
        assertTrue("asked ${asks.get()} times", asks.get() <= 5)
        assertEquals("no pause", 0L, napped.get())
        assertFalse("nothing left behind", mt(d).exists() || ranges(d).exists() || part(d).exists())
    }

    /** ⚠ The phone's own storage failing (here: the folder is gone) is no drop: asked once, and its own text kept. */
    @Test
    fun theStorageFailingIsNotAskedAgain() {
        oneConnection()
        val d = File(File(ctx.cacheDir, "gone-${System.nanoTime()}"), "f.bin")
        val e = fetch(d)
        assertTrue("got $e", generateSequence(e) { it.cause }.any { it is java.io.FileNotFoundException })
        assertEquals(1, asks.get())
        assertEquals("no pause", 0L, napped.get())

        // …nor is a second address: it would meet the same storage.
        asks.set(0)
        val both = runCatching { ModelInstaller.fetchWithFallback(url, url, d, n, "downloading", {}) }.exceptionOrNull()
        assertTrue("got $both", generateSequence(both) { it.cause }.any { it is java.io.FileNotFoundException })
        assertEquals(1, asks.get())
    }

    /**
     * ⚠⚠ The app died between a write and its record: `.mt` holds more than `.mt.ranges` claims, and what lies past
     * the claim is not trusted. Each range is asked from its claim, and the file comes out right.
     */
    @Test
    fun aRangesFileBehindTheDataResumesRight() {
        fourRanges()
        val d = dest()
        val starts = LongArray(4) { n * it / 4 }
        val claimed = LongArray(4) { (n * (it + 1) / 4 - starts[it]) / 4 }
        java.io.RandomAccessFile(mt(d), "rw").use { raf ->
            raf.setLength(n)
            for (i in 0 until 4) {
                raf.seek(starts[i])
                raf.write(body, starts[i].toInt(), claimed[i].toInt())
                raf.write(ByteArray(claimed[i].toInt()) { 0x55 })
            }
        }
        ranges(d).writeText(claimed.joinToString(" "))
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
        assertEquals("each range asked from its claim", List(4) { starts[it] + claimed[it] }, asked.sorted())
    }

    // ---- the tools, the engines and the NPU runtime ------------------------------

    /** One file as those fetch it, into a `.part` they check and rename themselves; what it threw, or `null`. */
    private fun tool(to: File): Throwable? = runCatching {
        UpscalerCatalog.download(url, to, n, { phases += it.phase }, { false })
    }.exceptionOrNull()

    /** ⭐ The same rule as a model's. The first drop ended these, and Download had to be pressed again. */
    @Test
    fun aToolThatDropsTwentyTimesStillArrives() {
        reply = { Reply.Bytes(cut = CUT, torn = it.n % 2 == 0) }
        val d = dest()
        assertNull(tool(part(d)))
        assertArrayEquals(body, part(d).readBytes())
        assertTrue("dropped ${asks.get() - 1} times", asks.get() > 20)
        assertFalse("its caller renames it", d.exists())
    }

    /**
     * …and its eight tries. What came stays for the next one; the sentence does not promise that, since an engine or the
     * NPU runtime says it inside its own.
     */
    @Test
    fun aToolThatGivesUpKeepsWhatCame() {
        reply = { if (it.n == 1) Reply.Bytes(cut = 2_200_000) else Reply.HangUp }
        val d = dest()
        assertEquals("the download stopped short. 2 of 6 MB arrived (${d.name}).", tool(part(d))?.message)
        assertEquals(92_000L, napped.get())

        reply = { Reply.Bytes() }
        asked.clear()
        assertNull(tool(part(d)))
        assertArrayEquals(body, part(d).readBytes())
        assertNull("whole already", tool(part(d)))
        assertEquals("the rest, once, and nothing for a whole one", listOf(2_200_000L), asked.toList())
    }

    /** …and a refusal is asked once. */
    @Test
    fun aToolThatIsRefusedIsAskedOnce() {
        reply = { Reply.Status(404) }
        assertEquals("HTTP 404 for $url", tool(part(dest()))?.message)
        assertEquals(1, asks.get())
        assertEquals("no pause", 0L, napped.get())
    }

    private companion object {
        /** What one connection delivers before it is cut: over the 256 KB a try must bring to count. */
        const val CUT = 300_000L
    }

    /** Until [done], for at most 10 s: a server thread waiting for what the client has read. */
    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!done() && System.nanoTime() < end) Thread.sleep(2)
    }

    /**
     * ⭐ Stopped during its very first connection, for longer than a host counts as delivering (2 minutes), and the network
     * not quite back: a file that was arriving has its eight tries, not the three of one that never began.
     */
    @Test
    fun aLongWaitDoesNotCostADownloadItsTries() {
        for (setUp in listOf(::oneConnection, ::fourRanges)) {
            setUp()
            ModelInstaller.coldForTest()
            asks.set(0)
            got.set(0)
            val d = dest()
            val ranged = ModelInstaller.parallelMinBytes < n
            val first = if (ranged) 4 else 1
            val held = java.util.concurrent.atomic.AtomicBoolean()
            val naps = AtomicInteger()
            ModelInstaller.onHold = { held.get() }
            reply = { ask ->
                when {
                    ask.n <= first -> Reply.Open(CUT, drips = !ranged) {
                        until { if (ranged) got.get() >= 4 * CUT else part(d).length() >= CUT }
                        if (naps.get() == 0) held.set(true)
                    }
                    ask.n <= first * 5 -> Reply.Status(503)
                    else -> Reply.Bytes()
                }
            }
            ModelInstaller.nap = {
                Thread.sleep(1)
                if (held.get() && naps.incrementAndGet() == 200) {
                    org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(130))
                    held.set(false)
                }
            }
            assertNull(fetch(d))
            assertArrayEquals(body, d.readBytes())
        }
    }

    /**
     * ⭐ Stopped while bytes arrive on a connection the server keeps open: the client closes it itself, and nothing more comes
     * in during the wait. ⚠ One connection only: how fast the four of a large file close is Android's own, seen on a phone.
     */
    @Test
    fun aStopInTheMiddleOfTheBytesClosesTheConnection() {
        oneConnection()
        val d = dest()
        val held = java.util.concurrent.atomic.AtomicBoolean()
        val before = AtomicLong(-1)
        val after = AtomicLong(-2)
        val asksDuring = AtomicInteger(-1)
        val naps = AtomicInteger()
        ModelInstaller.onHold = { held.get() }
        reply = { ask ->
            if (ask.n == 1) Reply.Open(CUT, drips = true) {
                until { part(d).length() >= CUT }
                held.set(true)
            } else Reply.Bytes()
        }
        ModelInstaller.nap = {
            Thread.sleep(1)
            if (held.get()) {
                val k = naps.incrementAndGet()
                if (k == 1) before.set(part(d).length())
                if (k == 300) {
                    after.set(part(d).length())
                    asksDuring.set(asks.get())
                    until { closed.get() >= 1 }
                    held.set(false)
                }
            }
        }
        assertNull(fetch(d))
        assertArrayEquals(body, d.readBytes())
        assertEquals("closed by the client", 1, closed.get())
        assertEquals("nothing arrived during the wait", before.get(), after.get())
        assertTrue("stopped in the middle of the file", after.get() in CUT until n)
        assertEquals("nothing was asked during it", 1, asksDuring.get())
    }
}
