package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.net.ServerSocket
import java.util.Collections
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowStatFs

/**
 * ⭐ downloads-6 (the user's choice, 2026-12-24: "resume when there is room"): a Mr.J download is saved to a resumable
 * part file first when the phone has room for it and the import's copy, and streams into the import as before when it
 * has not. A part file a drop or a kill left is resumed with a byte range, not fetched again from 0.
 * ⚠ A bare [ServerSocket], as [ParallelFetchTest]: the unit-test classpath has no HTTP server.
 */
@RunWith(RobolectricTestRunner::class)
class MrjSaveFirstTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val body = ByteArray(1_000_003) { (it * 17 + it / 5).toByte() }
    private lateinit var server: ServerSocket
    /** Each request's Range header, "" for none. */
    private val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    // ⚠ An SDXL zip: its import downloads nothing more, so the room asked is the two copies and the spare.
    private val entry = MrjCatalog.Entry(
        "${MrjCatalog.AUTHOR}/Test-SDXL", "Test_8gen3.zip", body.size.toLong(), MrjCatalog.Kind.SDXL, null, "mrj_savetest", "Test", false,
    )

    @Before fun up() {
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
        reader.readLine() ?: return
        var range: String? = null
        while (true) {
            val line = reader.readLine() ?: return
            if (line.isEmpty()) break
            if (line.startsWith("Range:", ignoreCase = true)) range = line.substringAfter(':').trim()
        }
        asked += range.orEmpty()
        val out = s.getOutputStream()
        if (range != null) {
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

    @After fun down() {
        server.close()
        ModelCatalog.downloads(ctx).deleteRecursively()
    }

    private val url get() = "http://127.0.0.1:${server.localPort}/f"

    /** Free space in the downloads folder, in ShadowStatFs's 4 KB blocks. */
    private fun room(bytes: Long) {
        val dir = ModelCatalog.downloads(ctx).apply { mkdirs() }
        val blocks = (bytes / 4096).toInt()
        ShadowStatFs.registerStats(dir.absolutePath, blocks, blocks, blocks)
    }

    @Test fun theChoiceSavesFirstOnlyWithRoomForBothCopies() {
        val gb = 1L shl 30
        val spare = MrjCatalog.SAVE_SPARE
        assertTrue("room for both", MrjCatalog.savesFirst(5 * gb, 0, 10 * gb + spare))
        assertFalse("room for one copy only: stream", MrjCatalog.savesFirst(5 * gb, 0, 6 * gb))
        assertFalse("both, but not the spare", MrjCatalog.savesFirst(5 * gb, 0, 10 * gb))
        assertTrue("what a stopped download saved is not asked for again", MrjCatalog.savesFirst(5 * gb, 4 * gb, 6 * gb + spare))
        assertFalse("no size from the listing: stream", MrjCatalog.savesFirst(0, 0, 100 * gb))
        // ⚠ What the import downloads after the save (a Qwen DiT's 6.6 GB of parts): 12 GB held a stream, not this.
        val parts = 6_600L shl 20
        assertFalse("both copies fit, the parts do not: stream", MrjCatalog.savesFirst(5 * gb, 0, 12 * gb, parts))
        assertTrue("room for both copies and the parts", MrjCatalog.savesFirst(5 * gb, 0, 10 * gb + parts + spare, parts))
    }

    @Test fun aSavedFileIsDeletedOnlyWhenTheImportRefusedIt() {
        val header = java.io.IOException("this is an SD 1.5 checkpoint, not a DiT")
        assertFalse("its header refused: the same bytes would be refused again", MrjCatalog.keepsSaved(header, refused = true))
        val parts = java.net.SocketTimeoutException("Read timed out")
        assertTrue("past its checks, the parts' download dropped", MrjCatalog.keepsSaved(parts, refused = false))
        val full = java.io.IOException("write failed", java.io.IOException("write failed: ENOSPC (No space left on device)"))
        assertTrue("a zip that filled the storage", MrjCatalog.keepsSaved(full, refused = true))
        val room = ModelInstaller.NoSpace(6600L shl 20, 2000L shl 20)
        assertTrue("the parts' own space check", MrjCatalog.keepsSaved(room, refused = true))
        assertTrue("known by its type under another message", MrjCatalog.keepsSaved(java.io.IOException("x", room), refused = true))
    }

    @Test fun aDitWhosePartsDoNotFitBesideBothCopiesStreams() {
        // ⚠ Room for the file, its copy and the spare, but not for the engine and parts no test phone has installed.
        room(2 * body.size + (64L shl 20) + MrjCatalog.SAVE_SPARE)
        val dit = MrjCatalog.Entry(
            MrjCatalog.DIT_REPO, "Qwen-Test-Q4_0.gguf", body.size.toLong(), MrjCatalog.Kind.DIT, Family.QWEN21,
            "mrj_savetest_dit", "Qwen Test", false,
        )
        assertNull("streams, as before", MrjCatalog.saveFirst(ctx, dit, {}, { false }, from = url))
        assertTrue("nothing fetched", asked.isEmpty())
    }

    @Test fun withRoomTheFileIsSavedWhole() {
        room((64L shl 20) + MrjCatalog.SAVE_SPARE)
        val f = MrjCatalog.saveFirst(ctx, entry, {}, { false }, from = url)
        assertNotNull(f)
        assertArrayEquals(body, f!!.readBytes())
        assertEquals(MrjCatalog.savedFile(ctx, entry), f)
        assertTrue("in the downloads folder, which Clean temp files counts", f.parentFile == ModelCatalog.downloads(ctx))
    }

    @Test fun aLeftoverPartIsResumedNotRestarted() {
        room((64L shl 20) + MrjCatalog.SAVE_SPARE)
        val half = body.size / 2
        val part = File(MrjCatalog.savedFile(ctx, entry).path + ".part")
        part.writeBytes(body.copyOfRange(0, half))
        val f = MrjCatalog.saveFirst(ctx, entry, {}, { false }, from = url)
        assertArrayEquals(body, f!!.readBytes())
        assertEquals("one request, from where it stopped", listOf("bytes=$half-"), asked.toList())
        assertFalse(part.exists())
    }

    /** ⭐ Review round 3: a new version under the same id was resumed onto the old one's bytes: right length, wrong file. */
    @Test fun anOlderVersionsLeftoverIsNotTheStartOfTheNewOne() {
        room((64L shl 20) + MrjCatalog.SAVE_SPARE)
        val old = MrjCatalog.savedFile(ctx, entry.copy(file = "Test_v0_8gen3.zip", bytes = 400_000))
        old.writeBytes(ByteArray(400_000) { 1 })
        // The name before sizes were in it, and a neighbour whose id only starts the same.
        val unsized = File(old.parentFile, "${entry.id}.zip.part.part").apply { writeBytes(ByteArray(1_000) { 2 }) }
        val other = MrjCatalog.savedFile(ctx, entry.copy(id = "${entry.id}.1")).apply { writeBytes(ByteArray(10)) }
        val f = MrjCatalog.saveFirst(ctx, entry, {}, { false }, from = url)
        assertArrayEquals(body, f!!.readBytes())
        assertEquals("fetched from its start", listOf(""), asked.toList())
        assertFalse("the old version's file is gone", old.exists())
        assertFalse(unsized.exists())
        assertTrue("another model's file stays", other.exists())
    }

    /** ⭐ A stopped download is known in each of its shapes: the card stays above and asks nothing (2027-01-01). */
    @Test fun aStoppedDownloadIsKnownByItsSavedFile() {
        val f = MrjCatalog.savedFile(ctx, entry)
        fun known(e: MrjCatalog.Entry = entry) = MrjCatalog.resumes(ctx, e, f.parentFile!!.list().orEmpty().toSet())
        assertFalse("nothing saved", known())
        f.parentFile!!.mkdirs()  // (a fresh phone has none: the line above)
        val part = File(f.path + ".part")
        part.writeBytes(ByteArray(0))
        assertFalse("not a byte yet", known())
        part.writeBytes(ByteArray(10))
        assertTrue("one stream's", known())
        assertFalse("another size is another version", known(entry.copy(bytes = entry.bytes + 1)))
        part.delete()
        File(f.path + ".mt").writeBytes(ByteArray(100))
        File(f.path + ".mt.ranges").writeText("5 7")
        assertTrue("several streams'", known())
        ModelInstaller.discard(f)
        f.writeBytes(ByteArray(10))
        assertTrue("whole, its import still to do", known())
    }

    @Test fun withoutRoomItStreamsAndDropsTheLeftover() {
        room(body.size.toLong())
        val part = File(MrjCatalog.savedFile(ctx, entry).path + ".part")
        part.writeBytes(body.copyOfRange(0, 1000))
        assertNull("streams, as before", MrjCatalog.saveFirst(ctx, entry, {}, { false }, from = url))
        assertTrue("nothing fetched", asked.isEmpty())
        assertFalse("a stream cannot use the part, and the import needs its room", part.exists())
    }
}
