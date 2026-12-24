package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.MaskFraming
import com.abrah.nightmare.MaskRaster
import com.abrah.nightmare.MaskState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ Review canvas-and-mask-1: the inspector's Mask tile drew only the strokes, so a picked mask picture
 * ([com.abrah.nightmare.SdSampler.MASK_IMAGE]) looked like no mask at all. The tile now draws it through the same two
 * steps as the mask window: [maskPictureAlpha], then [withMaskPicture] over the strokes, before framing and raster.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MaskPictureTileTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun picture(w: Int, h: Int, color: (Int) -> Int): String {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) for (x in 0 until w) bmp.setPixel(x, y, color(x))
        val f = File.createTempFile("mask-picture", ".png").apply { deleteOnExit() }
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return f.path
    }

    @Test
    fun aPickedMaskPictureIsDrawnWithNoStrokes() {
        // White on the left half (repaint), black on the right (keep).
        val uri = picture(32, 32) { x -> if (x < 16) Color.WHITE else Color.BLACK }
        val alpha = maskPictureAlpha(app, uri)
        assertNotNull("the picture loads as a mask", alpha)
        val state = MaskFraming.toFrame(MaskState().withMaskPicture(alpha), 0f, 0f, 1f, 1f)
        assertTrue("the tile has something to draw", !state.isEmpty)
        val overlay = MaskRaster.overlay(state, 32, 32, MaskRaster.OVERLAY_RGB)
        assertTrue("the white half is masked", Color.alpha(overlay.getPixel(8, 16)) > 200)
        assertTrue("the black half is not", Color.alpha(overlay.getPixel(24, 16)) < 16)
    }

    @Test
    fun noPictureLeavesTheMaskAsItWas() {
        assertNull(maskPictureAlpha(app, ""))
        assertNull("an unreadable picture is not drawn", maskPictureAlpha(app, File(app.cacheDir, "gone.png").path))
        assertEquals(MaskState(), MaskState().withMaskPicture(null))
    }
}
