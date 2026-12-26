package com.abrah.nightmare.segment

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** ⭐ BiRefNet's two ends ([Cutout]): the photo as the model was trained to read it, and its logits as a grey matte. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CutoutTest {

    /** ⚠ A pinned commit, never `main`: the size check below is only true of one file. */
    @Test
    fun theDownloadIsOneFilePinnedToOneCommit() {
        assertTrue(Cutout.URL, Regex("/resolve/[0-9a-f]{40}/").containsMatchIn(Cutout.URL))
        assertEquals(191_877_254L, Cutout.BYTES)
    }

    /** ⭐ 1/255, then ImageNet's mean and std, channel by channel, at the export's fixed 512². */
    @Test
    fun thePhotoIsNormalisedAsTheModelWasTrained() {
        val white = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFFFFFFF.toInt()) }
        val buf = Cutout.pixels(white)
        val n = Cutout.DIM * Cutout.DIM
        assertEquals(3 * n, buf.limit())
        assertEquals((1f - 0.485f) / 0.229f, buf.get(0), 1e-4f)
        assertEquals((1f - 0.456f) / 0.224f, buf.get(n), 1e-4f)
        assertEquals((1f - 0.406f) / 0.225f, buf.get(2 * n), 1e-4f)
    }

    /** ⭐ A logit through a sigmoid: sure subject white, sure background black, an even call mid grey. */
    @Test
    fun theLogitsBecomeAGreyMatteInThePhotosShape() {
        val n = Cutout.DIM * Cutout.DIM
        val logits = FloatArray(n) { i -> if (i < n / 2) 40f else -40f }
        val grey = Cutout.greyOf(logits, Cutout.DIM, Cutout.DIM)
        assertEquals(0xFF, grey.getPixel(5, 5) and 0xFF)
        assertEquals(0x00, grey.getPixel(5, Cutout.DIM - 5) and 0xFF)
        val even = Cutout.greyOf(FloatArray(n), 768, 1024)
        assertEquals(768, even.width)
        assertEquals(1024, even.height)
        assertEquals(127, even.getPixel(100, 100) and 0xFF)
    }
}
