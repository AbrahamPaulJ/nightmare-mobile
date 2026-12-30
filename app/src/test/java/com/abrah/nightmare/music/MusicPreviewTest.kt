package com.abrah.nightmare.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class MusicPreviewTest {

    @Test fun `seconds count whole stereo float frames at 48 kHz`() {
        assertEquals(0.0, MusicPreview.secondsOf(0), 0.0)
        assertEquals(1.0, MusicPreview.secondsOf(48_000L * 8), 1e-9)
        // A half-written frame is not playable yet.
        assertEquals(1.0, MusicPreview.secondsOf(48_000L * 8 + 7), 1e-9)
    }

    @Test fun `gain lands the loudest sample at 0_9, never above 8x, unity on silence`() {
        assertEquals(1f, MusicPreview.gainFor(0f), 0f)
        assertEquals(0.9f, MusicPreview.gainFor(1f), 1e-6f)
        assertEquals(1.8f, MusicPreview.gainFor(0.5f), 1e-6f)
        assertEquals(8f, MusicPreview.gainFor(0.01f), 0f)
    }

    @Test fun `the Listen row shows while there is sound and the render or the playback goes on`() {
        assertFalse(MusicPreview.State().shown)
        assertTrue(MusicPreview.State(seconds = 15.0).shown)
        assertTrue(MusicPreview.State(seconds = 15.0, playing = true, done = true).shown)
        assertFalse(MusicPreview.State(seconds = 15.0, done = true).shown)
    }

    /**
     * ⭐ Review music-3: the engine's end was always "done", so a crash (exit 134, 137) while Listen played showed
     * "The song is finished" as the run threw. Only a kept song is done now; the rest stops as a cancel.
     */
    @Test fun `only a song the run keeps ends the preview as done`() {
        assertTrue("exited 0 with its song", MusicNode.previewDone(0, finished = false, outBytes = 1_000))
        assertTrue("crashed while closing, after All done", MusicNode.previewDone(139, finished = true, outBytes = 1_000))
        assertFalse("killed for memory", MusicNode.previewDone(137, finished = false, outBytes = 1_000))
        assertFalse("an NPU abort before any song", MusicNode.previewDone(134, finished = false, outBytes = 0))
        assertFalse("exited 0 and wrote nothing", MusicNode.previewDone(0, finished = false, outBytes = 0))
        assertFalse("said done, then no file", MusicNode.previewDone(139, finished = true, outBytes = 0))
    }

    /** ⭐ Cancel at "making the clip" deleted the song and left its preview playing. A clip that is made leaves the playback alone. */
    @Test fun `a Cancel while the clip is made ends the preview`() {
        val f = File.createTempFile("preview", ".pcm")
        fun playing(): Any? = MusicPreview::class.java.getDeclaredField("player").run { isAccessible = true; get(MusicPreview) }
        fun start() {
            MusicPreview.begin(f)
            f.writeBytes(ByteArray(8))
            MusicPreview.grew(48_000L * 8)
            MusicPreview::class.java.getDeclaredField("player").run { isAccessible = true; set(MusicPreview, Thread {}) }
            MusicPreview.end()
        }
        start()
        runBlocking { MusicNode.endingPreview { } }
        assertTrue("it plays to its end", playing() != null && f.isFile)
        start()
        runCatching { runBlocking { MusicNode.endingPreview<Unit> { throw CancellationException("Cancel") } } }
        assertTrue("stopped", playing() == null)
        assertFalse("and its sound is gone", f.isFile)
    }
}
