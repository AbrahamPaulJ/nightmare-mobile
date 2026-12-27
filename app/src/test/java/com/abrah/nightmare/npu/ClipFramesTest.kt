package com.abrah.nightmare.npu

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.Node
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit A12-5, CK-F1: a clip whose encode fails keeps its frames, and the next Run of the flow finds them. */
@RunWith(RobolectricTestRunner::class)
class ClipFramesTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private val clip = listOf(Node("v", WanVideoNode.name, mapOf("seed" to "0")))

    @Test
    fun aFailedSmoothingEncodesOnceMorePlain() {
        fun next(smoothing: Boolean = true, cancelled: Boolean = false, stalled: Boolean = false, film: Boolean = false) =
            ClipFrames.afterFailure(smoothing, cancelled, stalled, film)
        assertEquals(ClipFrames.Next.ENCODE_PLAIN, next())
        assertEquals(ClipFrames.Next.FAIL, next(smoothing = false))
        assertEquals(ClipFrames.Next.FAIL, next(cancelled = true))
        assertEquals(ClipFrames.Next.FAIL, next(stalled = true))
        assertEquals(ClipFrames.Next.FAIL, next(film = true))
    }

    @Test
    fun onlyAFailureKeepsTheFrames() {
        assertTrue(ClipFrames.keep(done = false, cancelled = false))
        assertFalse(ClipFrames.keep(done = true, cancelled = false))
        assertFalse(ClipFrames.keep(done = false, cancelled = true))
    }

    @Test
    fun theMarkerCountsOnlyWithItsFrames() {
        val dir = File(ctx.cacheDir, "frames").apply { mkdirs() }
        val marker = File(dir, "wan_k.parts").apply { writeText("3 10") }
        val raw = File(dir, "wan_k.nmv")
        assertNull(ClipFrames.resume(marker, raw, 3, 100, 20))
        raw.writeBytes(ByteArray(1019))
        assertNull(ClipFrames.resume(marker, raw, 3, 100, 20))
        raw.writeBytes(ByteArray(1020))
        assertEquals(3 to 10, ClipFrames.resume(marker, raw, 3, 100, 20))
    }

    @Test
    fun theSeedsOfKeptFramesComeBackAndWordNoCrash() {
        val key = RunResume.keyOf(clip)
        fun begin() = RunResume.begun(ctx, key, mapOf("v" to 42), mapOf("s" to 9), carriesOn = true, resumable = false)
        begin()
        RunResume.framesKept("v")
        RunResume.ended(ctx, key, mapOf("v" to 42), mapOf("s" to 9))
        // ⚠ The Fix seed too: a new face is a new start picture, so a new clip.
        val pins = mapOf("v" to mapOf("seed" to "42"), "s" to mapOf("fix_seed" to "9"))
        assertEquals(pins, RunResume.pinsFor(ctx, key))
        assertFalse(RunResume.pending(ctx))
        // A run that stops before the clip changes nothing.
        begin()
        RunResume.ended(ctx, key, mapOf("v" to 42), mapOf("s" to 9))
        assertEquals(pins, RunResume.pinsFor(ctx, key))
        // The next run finishes the clip: the one after rolls fresh.
        begin()
        RunResume.framesGone("v")
        RunResume.ended(ctx, key, mapOf("v" to 42), mapOf("s" to 9))
        assertNull(RunResume.pinsFor(ctx, key))
    }

    /** ⭐ The picture a clip starts from can have a rolled variation seed: lost, the picture and so the clip were others. */
    @Test
    fun aRolledVariationSeedComesBackToo() {
        val key = RunResume.keyOf(clip)
        RunResume.begun(ctx, key, mapOf("v" to 42), emptyMap(), mapOf("s" to 5), carriesOn = true, resumable = true)
        assertEquals(mapOf("v" to mapOf("seed" to "42"), "s" to mapOf("subseed" to "5")), RunResume.pinsFor(ctx, key))
    }

    @Test
    fun aKilledRunStillWordsTheNoticeAndAnotherFlowLeavesItsRecord() {
        val key = RunResume.keyOf(clip)
        RunResume.begun(ctx, key, mapOf("v" to 7), emptyMap(), carriesOn = true, resumable = true)
        assertTrue(RunResume.pending(ctx))
        RunResume.ended(ctx, "another", mapOf("v" to 1))
        assertEquals(mapOf("v" to mapOf("seed" to "7")), RunResume.pinsFor(ctx, key))
        assertTrue(RunResume.hasClip(clip))
        assertFalse(RunResume.hasClip(listOf(Node("p", "text.prompt"))))
    }

    @Test
    fun onlyOldFramesOfOtherClipsAreSwept() {
        val now = 10L * 24 * 60 * 60 * 1000
        fun f(name: String, age: Long) = File(ctx.cacheDir, name).apply { writeText("x"); setLastModified(now - age) }
        val day = 24L * 60 * 60 * 1000
        val old = f("wan_a.nmv", 2 * day)
        val gone = listOf(old, f("wan_a_p2.lat", 2 * day), f("wan_a_p2.lat.part", 2 * day), f("wan_a.audio.tail", 2 * day))
        val files = gone + listOf(f("wan_b.nmv", day / 2), f("wan_mine.nmv", 2 * day), f("wan_too_p1.lat", 2 * day), f("clip_wan_a.mp4", 2 * day))
        assertEquals(gone, ClipFrames.stale(files, now, "mine", "too"))
    }
}
