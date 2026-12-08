package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Test

/** ⭐ An inpaint keeps the photo's size (Saved #8757: 3072x6400 came back 983x2048); only an outpaint's growth is capped. */
class StitchScaleTest {

    @Test
    fun anInpaintKeepsAPhotoBiggerThanTheCap() {
        assertEquals(1f, SdSampler.stitchScale(3072, 6400, 3072f, 6400f), 0f)
    }

    @Test
    fun aSmallPhotoOutpaintedGrowsUpToTheCap() {
        assertEquals(1f, SdSampler.stitchScale(1024, 1024, 1536f, 1024f), 0f)
        assertEquals(2048f / 4096f, SdSampler.stitchScale(1024, 1024, 4096f, 1024f), 1e-6f)
    }

    @Test
    fun aBigPhotoOutpaintedStopsAtItsOwnEdge() {
        // 6400 tall, outpainted to 8000: scaled so the canvas is 6400 tall again.
        assertEquals(6400f / 8000f, SdSampler.stitchScale(3072, 6400, 3072f, 8000f), 1e-6f)
    }
}
