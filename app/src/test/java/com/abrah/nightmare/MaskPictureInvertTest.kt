package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ Invert and the mask PICTURE ([MaskState.withMaskPicture], GitHub #179): the owner's call, 2026-12-24, is that Invert
 * flips the whole mask, picture included. Until then the picture was added after every op, so an Invert with only a
 * picture loaded masked the whole frame.
 *
 * ⚠ Each case runs with no feather and with one: the feathered raster draws the picture apart from the painting, which
 * is where "nothing, inverted" used to cover it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MaskPictureInvertTest {
    private val feathers = listOf(0f, 0.05f)

    /** White (repaint) at [l]..[r] x [t]..[b] of a black 100 x 100 picture, read as the app reads it. */
    private fun picture(l: Int = 60, t: Int = 20, r: Int = 80, b: Int = 40): Bitmap {
        val bmp = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        for (y in t until b) for (x in l until r) bmp.setPixel(x, y, Color.WHITE)
        return InpaintPixels.lumaAlpha(bmp)!!
    }

    private fun data(x: Float, y: Float, r: Float) = MaskStrokeData(listOf(x to y), r)
    private fun dab(x: Float, y: Float, r: Float = 0.1f) = MaskOp.Stroke(data(x, y, r))
    private fun rub(x: Float, y: Float, r: Float = 0.05f) = MaskOp.Erase(data(x, y, r))

    private fun values(s: MaskState): IntArray {
        val bmp = MaskRaster.rasterise(s, 100, 100)
        val px = IntArray(100 * 100).also { bmp.getPixels(it, 0, 100, 0, 0, 100, 100) }
        return IntArray(px.size) { px[it] and 0xFF }
    }

    private fun IntArray.at(x: Int, y: Int) = this[y * 100 + x]
    private fun complement(a: IntArray) = IntArray(a.size) { 255 - a[it] }
    private fun assertBytes(what: String, want: IntArray, got: IntArray) = assertTrue(what, want.contentEquals(got))

    @Test
    fun aPictureAloneInvertedIsItsComplement() {
        for (f in feathers) {
            val m = MaskState(featherFrac = f)
            val shown = values(m.withMaskPicture(picture()))
            assertEquals("the picture's white is masked", 255, shown.at(70, 30))
            assertEquals(0, shown.at(20, 80))
            val flipped = values(m.plus(MaskOp.Invert).withMaskPicture(picture()))
            assertEquals("its white is kept now (feather $f)", 0, flipped.at(70, 30))
            assertEquals("the rest is repainted", 255, flipped.at(20, 80))
            assertBytes("the complement, feather $f", complement(shown), flipped)
        }
    }

    @Test
    fun strokesAndPictureInvertTogether() {
        for (f in feathers) {
            val m = MaskState(listOf(dab(0.25f, 0.75f, 0.15f), rub(0.25f, 0.75f)), featherFrac = f)
            val shown = values(m.withMaskPicture(picture()))
            assertEquals("the ring of the dab", 255, shown.at(35, 75))
            val flipped = values(m.plus(MaskOp.Invert).withMaskPicture(picture()))
            assertEquals("the picture is kept", 0, flipped.at(70, 30))
            assertEquals("the stroke is kept", 0, flipped.at(35, 75))
            assertEquals("the rest is repainted", 255, flipped.at(50, 5))
            assertBytes("the complement of what was shown, feather $f", complement(shown), flipped)
        }
    }

    @Test
    fun aSecondInvertGivesTheFirstMaskBack() {
        for (f in feathers) for (ops in listOf<List<MaskOp>>(emptyList(), listOf(dab(0.25f, 0.75f)))) {
            val m = MaskState(ops, featherFrac = f)
            val twice = m.plus(MaskOp.Invert).plus(MaskOp.Invert)
            assertBytes("feather $f, ${ops.size} strokes", values(m.withMaskPicture(picture())), values(twice.withMaskPicture(picture())))
            assertEquals("Undo of the Invert is the mask before it", m, m.plus(MaskOp.Invert).dropLast())
        }
    }

    @Test
    fun aStrokeAfterTheInvertAddsAndAnEraseRemoves() {
        for (f in feathers) {
            val inverted = MaskState(listOf(dab(0.25f, 0.75f), MaskOp.Invert), featherFrac = f)
            val before = values(inverted.withMaskPicture(picture()))
            val painted = inverted.plus(dab(0.7f, 0.3f, 0.04f))
            val after = values(painted.withMaskPicture(picture()))
            assertEquals("painted back inside the picture", 255, after.at(70, 30))
            assertEquals("the rest of the picture is still kept", 0, after.at(62, 22))
            assertTrue("a stroke only adds", after.indices.all { after[it] >= before[it] })
            assertBytes("and the next Invert flips it too", complement(after), values(painted.plus(MaskOp.Invert).withMaskPicture(picture())))
            val rubbed = values(inverted.plus(rub(0.5f, 0.5f)).withMaskPicture(picture()))
            assertEquals("rubbed out of the inverted mask", 0, rubbed.at(50, 50))
            assertEquals(255, rubbed.at(50, 5))
        }
    }

    /** ⭐ Painting and rubbing out in turn after the Invert: each lands where it was made, the picture stays kept. */
    @Test
    fun tidyingUpAfterTheInvertKeepsTheOrder() {
        for (f in feathers) {
            val m = MaskState(
                listOf(
                    MaskOp.Invert, rub(0.2f, 0.2f, 0.08f), dab(0.2f, 0.2f, 0.02f),
                    rub(0.2f, 0.8f, 0.08f), dab(0.7f, 0.3f, 0.02f), rub(0.7f, 0.3f, 0.04f),
                ),
                featherFrac = f,
            )
            val v = values(m.withMaskPicture(picture()))
            assertEquals("painted back over the rub, feather $f", 255, v.at(20, 20))
            assertEquals("rubbed out", 0, v.at(20, 80))
            assertEquals("painted inside the picture, then rubbed out", 0, v.at(70, 30))
            assertEquals("the picture is still kept", 0, v.at(62, 38))
            assertEquals("the rest is repainted", 255, v.at(50, 60))
        }
    }

    /** ⭐ The picture's place comes from the ops, so when it was loaded, swapped or re-wired changes nothing. */
    @Test
    fun thePictureStandsBeforeTheFirstInvertWheneverItCame() {
        val pic = picture()
        val layer = MaskOp.Layer(listOf(MaskOp.Placed(pic, exact = true)))
        val a = dab(0.25f, 0.75f)
        val b = dab(0.5f, 0.5f)
        assertEquals("no Invert: last", listOf(a, layer), MaskState(listOf(a)).withMaskPicture(pic).ops)
        assertEquals(
            listOf(a, layer, MaskOp.Invert, b, MaskOp.Invert),
            MaskState(listOf(a, MaskOp.Invert, b, MaskOp.Invert)).withMaskPicture(pic).ops,
        )
        // A flow saved before 2026-12-24 with an Invert and a picture: it was the whole frame, it is the complement now.
        val saved = MaskState.decode("i~0,0.05")
        val old = values(MaskState(listOf(MaskOp.Invert, layer), featherFrac = 0.05f))
        assertTrue("control: the old order masks everything", old.all { it == 255 })
        assertEquals(0, values(saved.withMaskPicture(pic)).at(70, 30))
        // Another picture in its place is flipped the same.
        val swapped = values(saved.withMaskPicture(picture(10, 60, 30, 80)))
        assertEquals(255, swapped.at(70, 30))
        assertEquals(0, swapped.at(20, 70))
    }

    /** ⚠ With no picture the join gives the same state back, and a feathered Invert still ramps INTO the stroke. */
    @Test
    fun withoutAPictureNothingChanges() {
        val m = MaskState(listOf(dab(0.5f, 0.5f, 0.2f), MaskOp.Invert), featherFrac = 0.05f)
        assertSame(m, m.withMaskPicture(null))
        val v = values(m)
        assertEquals("the middle of the stroke is kept", 0, v.at(50, 50))
        assertEquals("outside it is repainted", 255, v.at(50, 27))
        assertTrue("the feather starts at the stroke's edge and goes in, as before", v.at(50, 32) in 60..250)
    }

    /**
     * ⭐ The mask editor and the tile frame the joined mask and then draw it ([MaskFraming]); the render draws it on the
     * whole photo and then crops it. Both join through [MaskState.withMaskPicture], and both show the same mask.
     */
    @Test
    fun theEditorAndTheRenderAgree() {
        for (f in feathers) {
            val joined = MaskState(
                listOf(dab(0.4f, 0.6f, 0.08f), MaskOp.Invert, dab(0.7f, 0.3f, 0.03f)), featherFrac = f,
            ).withMaskPicture(picture())
            assertBytes("whole photo, feather $f", values(joined), values(MaskFraming.toFrame(joined, 0f, 0f, 1f, 1f)))
            // A crop: the middle half of the photo.
            val editor = values(MaskFraming.toFrame(joined, 0.25f, 0.15f, 0.5f, 0.5f))
            val cut = CropNode.render(
                MaskRaster.rasterise(joined, 200, 200), 0.25f, 0.15f, 0.5f, 0.5f, 100, 100, CropNode.PAD_BLACK,
            ).first
            // In the crop's pixels: the picture's white is 70..110 x 10..50, the dabs are at (90, 30) and (30, 90).
            for ((x, y, want) in listOf(Triple(74, 14, 0), Triple(90, 30, 255), Triple(30, 90, 0), Triple(20, 20, 255), Triple(60, 60, 255))) {
                assertEquals("editor at ($x, $y), feather $f", want, editor.at(x, y))
                assertEquals("render at ($x, $y), feather $f", want, Color.red(cut.getPixel(x, y)))
            }
        }
    }
}
