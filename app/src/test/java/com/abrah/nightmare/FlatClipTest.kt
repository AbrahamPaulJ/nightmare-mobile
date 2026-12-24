package com.abrah.nightmare

import com.abrah.nightmare.npu.FlatClip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐ GitHub #219: a clip whose frames read all came out as one colour is seen after the render ([FlatClip]), by the rule agreed
 * with the engine's `dit/250` (every channel within [FlatClip.SPREAD] of 255 over every pixel of every frame read). A clip a
 * person might ask for (a dark scene with a few lights, a fade, a night sky with one star, any detail at all) is not.
 */
class FlatClipTest {

    private val w = 160
    private val h = 120

    private fun frame(r: Int, g: Int, b: Int) = ByteArray(w * h * 3) { i -> (when (i % 3) { 0 -> r; 1 -> g; else -> b }).toByte() }

    /** A deterministic picture: a gradient across the frame. */
    private fun gradient() = ByteArray(w * h * 3) { i -> ((i / 3) % w * 4).toByte() }

    private fun nmv(frames: List<ByteArray>): File {
        val f = File.createTempFile("flat", ".nmv")
        f.deleteOnExit()
        val head = "NMV1".toByteArray(Charsets.US_ASCII) +
            ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(w).putInt(h).putInt(frames.size).putInt(24).array()
        f.outputStream().use { out -> out.write(head); frames.forEach { out.write(it) } }
        return f
    }

    @Test
    fun theFramesReadAreTheEndsTheQuartersAndTheMiddle() {
        assertEquals(listOf(0, 6, 12, 18, 24), FlatClip.sampled(25))
        assertEquals(listOf(0), FlatClip.sampled(1))
        assertEquals(listOf(0, 1), FlatClip.sampled(2))
        assertEquals(emptyList<Int>(), FlatClip.sampled(0))
    }

    /** ⭐ #219's clip: every frame the same black. Said with its colour, from the engine's own frame file. */
    @Test
    fun aClipOfOneColourIsSeen() {
        val seen = FlatClip.check(nmv(List(25) { frame(0, 0, 0) }))!!
        assertEquals(listOf(0, 0, 0), seen.rgb)
        assertEquals("0, 0, 0", seen.colour)
        assertEquals("every frame checked came out as one colour (RGB 0, 0, 0; 5 of 25 frames read)", seen.report)
        // ⭐ Within 2 of 255 is one colour: a dither of 0 to 2, and frames 1 apart.
        val dither = ByteArray(w * h * 3) { i -> (120 + (i / 3) % 3).toByte() }
        assertEquals(listOf(121, 121, 121), FlatClip.check(nmv(listOf(dither, frame(121, 121, 121), dither)))?.rgb)
        // ⚠ A still (Seconds 0) is one frame: read, and said in the same words when it is one colour.
        assertEquals(1, FlatClip.check(nmv(listOf(frame(255, 255, 255))))?.checked)
    }

    /** ⚠ Not this: a fade, a picture, a dark scene with lights, one star, one flat frame among others, frames 3 apart. */
    @Test
    fun aClipAPersonCouldWantIsNotCalledOneColour() {
        assertNull("a fade", FlatClip.check(nmv(List(25) { k -> frame(k * 10, k * 10, k * 10) })))
        assertNull("a picture", FlatClip.check(nmv(List(25) { gradient() })))
        val lights = frame(2, 2, 6).also { f -> for (p in 0 until w * h step 20) { f[p * 3] = 250.toByte(); f[p * 3 + 1] = 240.toByte() } }
        assertNull("a night scene with lights", FlatClip.check(nmv(List(25) { lights })))
        // ⚠ No trim, as the engine sees it: one small star in a black sky is detail.
        val star = frame(0, 0, 0).also { f -> f[(h / 2 * w + w / 2) * 3] = 200.toByte() }
        assertNull("a black sky with one star", FlatClip.check(nmv(List(25) { star })))
        assertNull("one black frame among pictures", FlatClip.check(nmv(listOf(frame(0, 0, 0)) + List(24) { gradient() })))
        assertNull("a last frame of another colour", FlatClip.check(nmv(List(24) { frame(10, 10, 10) } + listOf(frame(10, 10, 13)))))
        assertNull("not a frame file", FlatClip.check(File.createTempFile("flat", ".nmv").also { it.writeText("hello"); it.deleteOnExit() }))
        assertNull("no file", FlatClip.check(File("does-not-exist.nmv")))
    }

    /** ⚠ The range alone: it stops at the first pixel past the spread, so an ordinary clip costs one frame at most. */
    @Test
    fun theRangeStopsAtTheFirstDetail() {
        val r = FlatClip.Range()
        assertTrue(r.take(frame(7, 8, 9)))
        assertTrue(r.flat)
        assertEquals(listOf(7, 8, 9), r.rgb)
        assertFalse(r.take(gradient()))
        assertFalse(r.flat)
        assertFalse("nothing read is not one colour", FlatClip.Range().flat)
    }
}
