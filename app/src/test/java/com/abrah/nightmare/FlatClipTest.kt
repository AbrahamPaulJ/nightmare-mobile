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
 * ⭐ GitHub #219: a clip whose sampled frames are all one flat colour is seen after the render ([FlatClip]); a clip a person might
 * ask for (a dark scene with a few lights, a fade to black, any detail at all) is not.
 */
class FlatClipTest {

    /** ⚠ Big enough that a frame is read at 2,743 points, so the 0.1 % trim drops two at each end. */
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
    fun aClipOfOneFlatColourIsSeen() {
        val seen = FlatClip.check(nmv(List(25) { frame(0, 0, 0) }))!!
        assertEquals(listOf(0, 0, 0), seen.rgb)
        assertEquals("0, 0, 0", seen.colour)
        assertEquals("every frame checked is one flat colour (RGB 0, 0, 0; 5 of 25 frames read)", seen.report)
        // ⭐ Robust to a stray value: a pixel or two off by a lot, or every pixel off by a little.
        val stray = frame(120, 120, 120).also { it[0] = 255.toByte(); it[3 * 7 * 50] = 0 }
        assertTrue(FlatClip.look(stray).flat)
        val dither = ByteArray(w * h * 3) { i -> (120 + (i / 3) % 3).toByte() }
        assertTrue(FlatClip.look(dither).flat)
    }

    /** ⚠ Not a fault: a fade (flat frames, each another colour), a picture, a dark scene with lights, one flat frame among others. */
    @Test
    fun aClipAPersonCouldWantIsNotCalledFlat() {
        assertNull("a fade", FlatClip.check(nmv(List(25) { k -> frame(k * 10, k * 10, k * 10) })))
        assertNull("a picture", FlatClip.check(nmv(List(25) { gradient() })))
        val lights = frame(2, 2, 6).also { f -> for (p in 0 until w * h step 20) { f[p * 3] = 250.toByte(); f[p * 3 + 1] = 240.toByte() } }
        assertFalse("a night scene with lights (5 % of pixels)", FlatClip.look(lights).flat)
        assertNull("a night scene", FlatClip.check(nmv(List(25) { lights })))
        assertNull("one black frame among pictures", FlatClip.check(nmv(listOf(frame(0, 0, 0)) + List(24) { gradient() })))
        assertNull("not a frame file", FlatClip.check(File.createTempFile("x", ".nmv").also { it.writeText("hello"); it.deleteOnExit() }))
        assertNull("no file", FlatClip.check(File("does-not-exist.nmv")))
    }

    /** ⚠ The verdict alone: all flat AND one colour, within [FlatClip.SAME]. */
    @Test
    fun allFlatAndOneColourOrNothing() {
        val a = FlatClip.Look(true, listOf(10, 10, 10))
        assertEquals(listOf(10, 10, 10), FlatClip.verdict(listOf(a, a.copy(rgb = listOf(11, 12, 10))), 2)?.rgb)
        assertNull(FlatClip.verdict(listOf(a, a.copy(rgb = listOf(10, 10, 20))), 2))
        assertNull(FlatClip.verdict(listOf(a, a.copy(flat = false)), 2))
        assertNull(FlatClip.verdict(emptyList(), 0))
    }
}
