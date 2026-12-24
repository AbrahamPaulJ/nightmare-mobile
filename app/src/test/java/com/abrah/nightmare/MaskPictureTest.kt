package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ A mask PICTURE as a mask ([InpaintPixels.lumaAlpha], GitHub #179): which reading each kind of picture gets.
 *
 * ⚠⚠ Until 2026-12-24 every picture was luma times alpha, so a colour cut-out (RMBG's Remove background wired into an
 * inpaint node's `mask`) read its dark solid parts as "keep" and the mask had holes there. A cut-out is now its alpha;
 * an opaque picture is still its luma, byte for byte, which [luma] pins against the old formula.
 *
 * Native graphics: the result is an ALPHA_8 bitmap, which the legacy shadows refuse.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MaskPictureTest {

    private fun blank(w: Int, h: Int, c: Int = 0) =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(c) }

    private fun fill(b: Bitmap, l: Int, t: Int, r: Int, bottom: Int, c: Int) {
        for (y in t until bottom) for (x in l until r) b.setPixel(x, y, c)
    }

    private fun argb(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    /** The ALPHA_8 map's values, row by row, without its row padding. */
    private fun values(a: Bitmap): IntArray {
        assertEquals(Bitmap.Config.ALPHA_8, a.config)
        val buf = java.nio.ByteBuffer.allocate(a.rowBytes * a.height)
        a.copyPixelsToBuffer(buf)
        return IntArray(a.width * a.height) { i -> buf.get((i / a.width) * a.rowBytes + i % a.width).toInt() and 0xFF }
    }

    /** The formula every picture got before 2026-12-24: luma times alpha. */
    private fun luma(c: Int): Int {
        val a = (c ushr 24) and 0xFF
        return ((((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000) * a / 255
    }

    /** ⭐ (a) An opaque black-and-white mask, grey edge included: white = repaint, black = keep, as before. */
    @Test
    fun anOpaqueBlackAndWhiteMaskIsItsBrightness() {
        val pic = blank(16, 16, 0xFF000000.toInt())
        fill(pic, 4, 4, 12, 12, 0xFFFFFFFF.toInt())
        fill(pic, 3, 4, 4, 12, 0xFF808080.toInt())
        val out = values(InpaintPixels.lumaAlpha(pic)!!)
        assertEquals(255, out[8 * 16 + 8])
        assertEquals(0, out[0])
        assertEquals(128, out[8 * 16 + 3])
        assertTrue("unchanged from the old formula", out.contentEquals(argb(pic).map(::luma).toIntArray()))
    }

    /** ⭐ (b) White on transparent, a half-clear white pixel included: the alpha, which is what the old formula gave. */
    @Test
    fun whiteOnTransparentIsItsAlpha() {
        val pic = blank(16, 16)
        fill(pic, 4, 4, 12, 12, 0xFFFFFFFF.toInt())
        pic.setPixel(2, 2, 0x80FFFFFF.toInt())
        val px = argb(pic)
        val out = values(InpaintPixels.lumaAlpha(pic)!!)
        assertEquals(255, out[8 * 16 + 8])
        assertEquals(0, out[0])
        assertEquals(128, out[2 * 16 + 2])
        assertTrue("the alpha", out.contentEquals(px.map { it ushr 24 }.toIntArray()))
        assertTrue("unchanged from the old formula", out.contentEquals(px.map(::luma).toIntArray()))
    }

    /**
     * ⚠⚠ A black-and-white mask with clear parts (white and black strokes on a transparent layer, a mask padded in an
     * editor) stays white = repaint, black = keep, byte for byte: read by its alpha its black would be repainted. Its
     * grey edge between black and white does not flip it. A wholly black shape on clear has no white: its alpha.
     */
    @Test
    fun aBlackAndWhiteMaskWithClearPartsIsItsBrightness() {
        val pic = blank(20, 20)
        fill(pic, 0, 0, 20, 10, 0xFF000000.toInt())
        fill(pic, 4, 2, 10, 8, 0xFFFFFFFF.toInt())
        fill(pic, 3, 2, 4, 8, 0xFF808080.toInt())
        val px = argb(pic)
        assertFalse(InpaintPixels.readsByAlpha(px))
        val out = values(InpaintPixels.lumaAlpha(pic)!!)
        assertEquals("white is repainted", 255, out[5 * 20 + 6])
        assertEquals("black is kept", 0, out[5 * 20 + 15])
        assertEquals("clear is kept", 0, out[15 * 20 + 5])
        assertTrue("unchanged from the old formula", out.contentEquals(px.map(::luma).toIntArray()))

        val shape = blank(20, 20)
        fill(shape, 5, 5, 15, 15, 0xFF000000.toInt())
        assertTrue("black on clear is a silhouette", InpaintPixels.readsByAlpha(argb(shape)))
        assertEquals(255, values(InpaintPixels.lumaAlpha(shape)!!)[10 * 20 + 10])
    }

    /**
     * ⚠⚠ (c) The fault: a colour cut-out whose subject is dark. Its solid part is the mask, whatever its colours. Under
     * luma times alpha the near-black jacket read 20 of 255 (8 %, a hole), the mid-tone 128 (half a repaint) and the
     * black 0 (kept). ⚠ A black shape on clear is therefore repainted now: the one change of behaviour.
     */
    @Test
    fun aColourCutOutWithADarkSubjectIsItsSolidPart() {
        val pic = blank(20, 20)
        fill(pic, 5, 5, 15, 15, 0xFF141414.toInt())
        fill(pic, 5, 5, 15, 7, 0xFF808080.toInt())
        fill(pic, 5, 13, 15, 15, 0xFF000000.toInt())
        fill(pic, 5, 9, 15, 11, 0xFFE03020.toInt())
        fill(pic, 5, 14, 15, 15, 0xFFFFFFFF.toInt()) // a white collar: black and white are 20 % of it, not a mask
        assertTrue(InpaintPixels.readsByAlpha(argb(pic)))
        val out = values(InpaintPixels.lumaAlpha(pic)!!)
        for (y in 5 until 15) for (x in 5 until 15) assertEquals("solid at ($x, $y)", 255, out[y * 20 + x])
        assertEquals("the clear background is kept", 0, out[0])
        assertEquals(0, out[19 * 20 + 19])
    }

    /** ⭐ (d) An opaque colour photo stays a brightness mask, byte for byte; a few clear corner pixels do not flip it. */
    @Test
    fun anOpaquePhotoStaysItsBrightness() {
        val pic = blank(100, 100, 0xFF87CEEB.toInt())
        fill(pic, 0, 50, 100, 100, 0xFF202020.toInt())
        fill(pic, 30, 30, 70, 70, 0xFFB05A2C.toInt())
        val out = values(InpaintPixels.lumaAlpha(pic)!!)
        assertTrue(out.contentEquals(argb(pic).map(::luma).toIntArray()))
        // Rounded corners, 4 of 10,000 pixels clear (0.04 %): still the brightness.
        for ((x, y) in listOf(0 to 0, 99 to 0, 0 to 99, 99 to 99)) pic.setPixel(x, y, 0)
        val cornered = values(InpaintPixels.lumaAlpha(pic)!!)
        assertTrue(cornered.contentEquals(argb(pic).map(::luma).toIntArray()))
    }

    /** ⭐ An anti-aliased edge of a dark cut-out is its alpha all the way round, a ramp and not a dark rim. */
    @Test
    fun anAntiAliasedEdgeIsItsAlpha() {
        val pic = blank(40, 40)
        Canvas(pic).drawCircle(20f, 20f, 13.3f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A1A2A.toInt() })
        val px = argb(pic)
        assertTrue("the disc has a soft edge", px.any { (it ushr 24) in 1..254 })
        val out = values(InpaintPixels.lumaAlpha(pic)!!)
        assertTrue(out.contentEquals(px.map { it ushr 24 }.toIntArray()))
    }

    /** ⭐ A picture over [InpaintPixels.MASK_PICTURE_EDGE] is read small, in its own shape, by the same rule. */
    @Test
    fun aBigPictureIsReadAtTheCap() {
        val pic = blank(4096, 32)
        Canvas(pic).drawRect(2048f, 0f, 4096f, 32f, Paint().apply { color = 0xFF101010.toInt() })
        val a = InpaintPixels.lumaAlpha(pic)!!
        assertEquals(InpaintPixels.MASK_PICTURE_EDGE, a.width)
        assertEquals(16, a.height)
        val out = values(a)
        assertEquals("the dark solid half is repainted", 255, out[8 * a.width + 1500])
        assertEquals("the clear half is kept", 0, out[8 * a.width + 500])
        pic.recycle()
    }

    /** A wholly clear picture masks nothing, as an all-black one does. */
    @Test
    fun aClearPictureMasksNothing() {
        assertNull(InpaintPixels.lumaAlpha(blank(16, 16)))
        assertNull(InpaintPixels.lumaAlpha(blank(16, 16, 0xFF000000.toInt())))
    }

    /** ⭐ The switch: 1 % of the pixels under alpha 128; 128 itself is not clear. */
    @Test
    fun onePercentClearPicksTheAlpha() {
        fun pic(clear: Int, a: Int = 0) = IntArray(1000) { i -> if (i < clear) (a shl 24) or 0xFFFFFF else 0xFF000000.toInt() }
        assertFalse(InpaintPixels.readsByAlpha(pic(9)))
        assertTrue(InpaintPixels.readsByAlpha(pic(10)))
        assertTrue(InpaintPixels.readsByAlpha(pic(10, a = 127)))
        assertFalse(InpaintPixels.readsByAlpha(pic(1000, a = 128)))
    }
}
