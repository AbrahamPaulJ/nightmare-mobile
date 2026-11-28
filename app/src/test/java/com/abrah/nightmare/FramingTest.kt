package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pixel geometry shared by the live sampler framing editors. */
class FramingTest {

    @Test
    fun theFrameLandsWhereTheFractionsSay() {
        val f = CropGeometry.frameOf(0.25f, 0.5f, 0.5f, 0.25f, 800, 400)
        assertEquals(200f, f.left, 1e-3f)
        assertEquals(200f, f.top, 1e-3f)
        assertEquals(400f, f.width(), 1e-3f)
        assertEquals(100f, f.height(), 1e-3f)
    }

    @Test
    fun theFrameMayHangOverTheEdge() {
        val f = CropGeometry.frameOf(-0.5f, -0.5f, 2f, 2f, 100, 100)
        assertEquals(-50f, f.left, 1e-3f)
        assertEquals(150f, f.right, 1e-3f)
    }

    @Test
    fun anUndemandedOutputIsTheFramedPixels() {
        val f = CropGeometry.frameOf(0f, 0f, 0.5f, 0.25f, 800, 400)
        assertEquals(400 to 100, CropGeometry.outputSize(0, 0, f, 8192))
    }

    @Test
    fun aDemandedOutputWins() {
        val f = CropGeometry.frameOf(0f, 0f, 0.5f, 0.25f, 800, 400)
        assertEquals(512 to 512, CropGeometry.outputSize(512, 512, f, 8192))
    }

    @Test
    fun anAbsurdFrameCannotAllocateTheWorld() {
        val f = CropGeometry.frameOf(0f, 0f, 40f, 40f, 4000, 4000)
        val (w, h) = CropGeometry.outputSize(0, 0, f, 8192)
        assertEquals(8192, w)
        assertEquals(8192, h)
    }
}
