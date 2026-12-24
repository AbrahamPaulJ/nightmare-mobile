package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.ClipLength
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.npu.WanVideoNode
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ The owner, 2026-12-24: "for video its shows output res but not output duration". A kept clip's Info, and the
 * shared message made of it, say how long it is; a song says its length in seconds.
 */
@RunWith(RobolectricTestRunner::class)
class ClipLengthInfoTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val was = ClipLength.reader
    private val vm = HarnessViewModel(app)

    @After fun stop() {
        vm.viewModelScope.cancel()
        ClipLength.reader = was
    }

    private val length get() = app.getString(R.string.info_length)

    private fun until(done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(10)
        }
    }

    /** [graph] kept with a clip whose file says [c]. */
    private fun kept(graph: Graph, c: ClipLength): Result {
        ClipLength.reader = { c }
        val clip = File(app.cacheDir, "clip-${System.nanoTime()}.mp4").apply { writeBytes(ByteArray(16)) }
        val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        vm.keepResult(id, flow = Workflow(graph, emptyMap()), video = clip)
        until { vm.kept.any { it.imageId == id } }
        return vm.kept.first { it.imageId == id }
    }

    private fun out(from: String) = Node("output", MediaOutputNode.name, inputs = mapOf("media" to Source(from, "video")))

    @Test
    fun aClipsInfoSaysHowLongItIs() {
        val r = kept(Graph(listOf(Node("wan", WanVideoNode.name), out("wan"))), ClipLength(5_063, 81))
        val info = vm.detailsOf(r)
        assertEquals("5.1 s, 81 frames at 16 fps", info.toMap()[length])
        // ⭐ Right after the size it is the length of.
        assertEquals(info.indexOfFirst { it.first == "Output" } + 1, info.indexOfFirst { it.first == length })
        // The shared message is the Info's text ([HarnessViewModel.shareTextFor]).
        assertTrue(com.abrah.nightmare.ui.infoText(info).contains("$length: 5.1 s, 81 frames at 16 fps"))
    }

    @Test
    fun aSongsInfoSaysItsLengthInSeconds() {
        val r = kept(Graph(listOf(Node("music", com.abrah.nightmare.music.MusicNode.name), out("music"))), ClipLength(30_000, 1))
        assertEquals("30.0 s", vm.detailsOf(r).toMap()[length])
    }

    /** ⚠ Wan's Seconds 0 is one frame, a still: no "Length: 0.0 s". */
    @Test
    fun aOneFrameClipHasNoLength() {
        val r = kept(Graph(listOf(Node("wan", WanVideoNode.name), out("wan"))), ClipLength(41, 1))
        assertEquals(null, vm.detailsOf(r).toMap()[length])
    }

    /** ⚠ A clip kept before the length was stored: read once off the main thread, then shown. */
    @Test
    fun anOlderClipIsReadOnce() {
        ClipLength.reader = { ClipLength(2_000, 48) }
        val path = File(app.cacheDir, "old.mp4").apply { writeBytes(ByteArray(16)) }.path
        assertEquals("not on the main thread", null, vm.clipLengthOf(path))
        until { vm.clipLengthOf(path) != null }
        assertEquals(24, vm.clipLengthOf(path)!!.fps)
    }
}
