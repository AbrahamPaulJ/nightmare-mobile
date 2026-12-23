package com.abrah.nightmare.canvas

import com.abrah.nightmare.CropGeometry
import com.abrah.nightmare.Node
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The crop rectangle's rules, and the pan/zoom that produces one.
 *
 * ⚠⚠ Pure maths, tested without a screen, because this is the part that fails
 * SILENTLY: a framing that is off by a factor renders the wrong region of the
 * photo and never throws. The editor would look correct and the picture would
 * be wrong, and no golden of the editor shows it.
 */
class CropRectTest {

    // A landscape photo, framed by a square viewport.
    private val vw = 400f
    private val vh = 400f
    private val iw = 1600f
    private val ih = 900f

    /**
     * ⚠ `outW = 0` is "nothing downstream demands a size", which is the case
     * every test below except the padding ones assumes. It is also the case in
     * which the old covering rule is unchanged, so these still pin what they
     * always pinned.
     */
    private fun minScale(outW: Int = 0) =
        com.abrah.nightmare.CropGeometry.minScale(vw, vh, iw, ih, outW)

    /**
     * ⭐ The whole contract in one line: what the viewport shows IS the crop.
     * At the covering scale, a square viewport over a 16:9 photo takes the full
     * height and a 9/16 slice of the width.
     */
    @Test
    fun theViewportIsTheCrop() {
        val s = minScale()
        val r = CropView.rectOf(vw, vh, iw, ih, s, 0f, 0f)
        assertEquals("full height", 1f, r.h, 1e-3f)
        assertEquals("a square slice of the width", 900f / 1600f, r.w, 1e-3f)
        assertEquals(0f, r.x, 1e-3f)
    }

    /**
     * ⚠⚠ The crop is SQUARE IN PIXELS whatever the picture's shape.
     *
     * This is the aspect lock, and it is geometry rather than a feature: the old
     * editor let a rectangle be any shape while the output was square, so a
     * non-square selection was silently stretched. Here the rect's normalised
     * numbers differ, and it is `w*imgW == h*imgH` that has to hold.
     */
    @Test
    fun theCropIsSquareInPixelsEvenThoughTheFractionsDiffer() {
        val s = minScale() * 1.7f
        val r = CropView.rectOf(vw, vh, iw, ih, s, -120f, -60f)
        assertTrue("the fractions should not be equal", kotlin.math.abs(r.w - r.h) > 0.05f)
        assertEquals("but the pixels must be", r.w * iw, r.h * ih, 1.0f)
    }

    /** ⚠ Round trip: framing a rect and reading it back must be the same rect. */
    @Test
    fun aRectSurvivesBeingPutOnScreenAndReadBack() {
        val r = CropRect(0.25f, 0.1f, 0.3f, 0.533f)
        val s = CropView.scaleFor(vw, iw, r)
        val back = CropView.rectOf(vw, vh, iw, ih, s, -r.x * iw * s, -r.y * ih * s)
        assertEquals(r.x, back.x, 2e-3f)
        assertEquals(r.y, back.y, 2e-3f)
        assertEquals(r.w, back.w, 2e-3f)
    }

    /**
     * ⚠⚠ A picture BIG ENOUGH may not be zoomed smaller than the frame:
     * bars around a photo that had the pixels all along would be a mistake, not
     * a choice.
     */
    @Test
    fun aBigEnoughPictureCannotBeZoomedSmallerThanTheFrame() {
        // 1600x900 asked for 512x512 -- both edges are larger, so covering holds.
        for (outW in listOf(0, 512)) {
            val s = minScale(outW)
            assertTrue("outW=$outW", iw * s >= vw - 0.5f)
            assertTrue("outW=$outW", ih * s >= vh - 0.5f)
        }
    }

    // --- padding: the one case where the frame leaves the picture ----------

    /**
     * ⭐⭐ …and a picture TOO SMALL may, because the only alternative is to
     * enlarge it. A 300x400 photo asked for 512² has fewer pixels than the
     * output in both axes; the honest answer is bars, not a soft picture.
     */
    @Test
    fun aTooSmallPictureMayBeZoomedOutUntilItStopsBeingEnlarged() {
        val small = 300f
        val tall = 400f
        val cover = CropGeometry.minScale(vw, vh, small, tall, 0)
        val padded = CropGeometry.minScale(vw, vh, small, tall, 512)
        assertTrue("padding must allow zooming out further", padded < cover)
        // ⚠ The floor is exactly 1 source pixel per output pixel -- below it
        // the crop would be enlarging again, which is what this avoids.
        assertEquals(vw / 512f, padded, 1e-4f)
        // …and at that floor the picture really is smaller than the frame.
        assertTrue("expected bars", small * padded < vw)
    }

    /**
     * ⚠⚠ "Too small" is per AXIS, not per area. A 600x400 photo has plenty
     * of width for a 512² output and not enough height, and enlarging it to
     * cover would soften the whole picture for the sake of one edge.
     */
    @Test
    fun oneShortEdgeIsEnoughToAllowPadding() {
        assertTrue(CropGeometry.needsPadding(600, 400, 512, 512))
        assertTrue(!CropGeometry.needsPadding(600, 600, 512, 512))
        // ⚠ …and with nothing demanding a size there is no enlargement to
        // avoid, so there is never padding.
        assertTrue(!CropGeometry.needsPadding(10, 10, 0, 0))
    }

    /**
     * ⭐ A picture smaller than the frame SLIDES INSIDE it rather than escaping
     * it -- the same clamp, read the other way round.
     */
    @Test
    fun aPaddedPictureStaysInsideTheFrame() {
        val s = 0.5f            // 1600*0.5 = 800 wide in a 400 viewport? no:
        val smallW = 300f
        val smallH = 400f
        val sc = CropGeometry.minScale(vw, vh, smallW, smallH, 512)
        val o = CropView.clampOffset(vw, vh, smallW, smallH, sc, -9999f, 9999f)
        assertTrue("pushed off the left: $o", o.x >= -0.001f)
        assertTrue("pushed off the bottom: $o", o.y <= vh - smallH * sc + 0.001f)
        assertTrue(s > 0f)
    }

    /**
     * ⭐⭐ DreamUI's outpaint floor: the whole photo FITS, then √2 further —
     * twice its area. ⚠ Checked as area, because √2 read as an area factor is
     * the easy mistake DreamUI's `PAD_LIMIT` comment warns about.
     */
    @Test
    fun outpaintZoomsOutToTwiceThePhotosArea() {
        val iw = 1600f
        val ih = 1200f
        val fit = minOf(vw / iw, vh / ih)
        val floor = CropGeometry.minScale(vw, vh, iw, ih, 512, com.abrah.nightmare.PadRule.OUTPAINT)
        assertEquals(2f, (fit / floor) * (fit / floor), 1e-3f)
        // ⚠ …and image-to-image never pads, even for a photo too small to cover.
        val never = CropGeometry.minScale(vw, vh, 300f, 400f, 512, com.abrah.nightmare.PadRule.NEVER)
        assertEquals(maxOf(vw / 300f, vh / 400f), never, 1e-4f)
    }

    /**
     * ⭐⭐ On a model switch: inpaint shows the WHOLE photo and pads, i2i fills
     * the frame from inside the photo (the user's calls, 2026-09-17). Checked in
     * PIXELS, since the rect is normalised per axis and a per-axis slip keeps
     * the numbers plausible while changing the shape.
     */
    @Test
    fun aModelSwitchFramesTheWholePhotoByTheNodesPadRule() {
        val (sw, sh) = 1200 to 800          // a 3:2 photo
        val aspect = 2f / 3f                // into a 2:3 frame
        val fit = wholePhotoFraming(sw, sh, aspect, com.abrah.nightmare.PadRule.OUTPAINT)
        assertEquals(aspect, (fit.w * sw) / (fit.h * sh), 1e-4f)
        assertTrue("the whole photo is inside the frame", fit.x <= 0f && fit.y <= 0f && fit.x + fit.w >= 1f && fit.y + fit.h >= 1f)
        assertEquals("the photo's width fills the frame's", 1f, fit.w, 1e-4f)

        val cover = wholePhotoFraming(sw, sh, aspect, com.abrah.nightmare.PadRule.NEVER)
        assertEquals(aspect, (cover.w * sw) / (cover.h * sh), 1e-4f)
        assertTrue("the frame is inside the photo", cover.x >= 0f && cover.y >= 0f && cover.x + cover.w <= 1f && cover.y + cover.h <= 1f)
        assertEquals("the photo's height fills the frame's", 1f, cover.h, 1e-4f)
    }

    /** ⭐ The photo's extent in a padded frame, as fractions of the frame. */
    @Test
    fun photoInFrameIsNullInsideAndFractionsOutside() {
        assertEquals(null, CropGeometry.photoInFrame(0.1f, 0.1f, 0.5f, 0.5f))
        // ⚠ Flush with the edges, to three decimals, is NOT padding.
        assertEquals(null, CropGeometry.photoInFrame(0f, 0f, 1.001f, 1f))
        val p = CropGeometry.photoInFrame(-0.2f, 0f, 1.4f, 1f)!!
        assertEquals(0.2f / 1.4f, p.left, 1e-4f)
        assertEquals(1.2f / 1.4f, p.right, 1e-4f)
        assertEquals(0f, p.top, 1e-4f)
        assertEquals(1f, p.bottom, 1e-4f)
    }

    /** ⚠ …and the rect that describes it is allowed to hang over the edge. */
    @Test
    fun aPaddedRectMayReachOutsideTheImage() {
        val r = CropRect(-0.2f, -0.1f, 1.4f, 1.2f).clamped()
        assertEquals(-0.2f, r.x, 1e-4f)
        assertEquals(1.4f, r.w, 1e-4f)
    }

    /** ⚠⚠ …but never so far that the picture leaves the frame entirely. */
    @Test
    fun aRectCannotBeMovedOffThePictureAltogether() {
        val r = CropRect(-9f, 0f, 1f, 1f).clamped()
        assertTrue("no overlap left: $r", r.x + r.w > 0f)
        val q = CropRect(9f, 0f, 1f, 1f).clamped()
        assertTrue("no overlap left: $q", q.x < 1f)
    }

    /** ⚠ …and panning cannot walk the frame off the edge of the picture. */
    @Test
    fun panningStopsAtTheEdgeOfThePicture() {
        val s = minScale() * 1.4f
        val o = CropView.clampOffset(vw, vh, iw, ih, s, 9999f, -9999f)
        assertEquals("cannot pan past the left edge", 0f, o.x, 1e-3f)
        assertEquals("cannot pan past the bottom", vh - ih * s, o.y, 1e-3f)
        val r = CropView.rectOf(vw, vh, iw, ih, s, o.x, o.y)
        assertTrue("escaped: $r", r.x >= -1e-3f && r.x + r.w <= 1.001f)
        assertTrue("escaped: $r", r.y >= -1e-3f && r.y + r.h <= 1.001f)
    }

    @Test
    fun aRectCannotBeCollapsedToNothing() {
        // ⚠ A zero-width crop reaches `Bitmap.createBitmap` as width 0 and
        // crashes there -- at the wrong end of the app from the gesture.
        val r = CropRect(0.2f, 0.2f, 0f, -1f).clamped()
        assertTrue("w collapsed: $r", r.w >= CropRect.MIN)
        assertTrue("h collapsed: $r", r.h >= CropRect.MIN)
    }

    /** ⭐ The rect round-trips through the node params, which is where it lives. */
    @Test
    fun theRectRoundTripsThroughNodeParams() {
        val r = CropRect(0.125f, 0.25f, 0.5f, 0.375f)
        val node = Node("c", "image.crop", params = r.asParams().toMap())
        val back = cropRectOf(node)
        assertEquals(r.x, back.x, 1e-3f)
        assertEquals(r.y, back.y, 1e-3f)
        assertEquals(r.w, back.w, 1e-3f)
        assertEquals(r.h, back.h, 1e-3f)
    }

    /**
     * ⚠⚠ …and `near` has to accept that round trip, or the editor re-frames
     * itself on every pointer event: it emits a rect, the params round it to
     * three decimals, it comes back as a "change from outside", and the picture
     * jumps under the finger.
     */
    @Test
    fun aRoundedRectStillCountsAsTheSameOne() {
        val r = CropRect(0.1234f, 0.5678f, 0.4321f, 0.4321f)
        val back = cropRectOf(Node("c", "image.crop", params = r.asParams().toMap()))
        assertTrue("$r vs $back", r.near(back))
        assertTrue("a real move must NOT count as the same", !r.near(r.copy(x = r.x + 0.05f)))
    }

    /** ⚠ A node with no crop params yet is the WHOLE image, not an empty one. */
    @Test
    fun aFreshCropNodeFramesEverything() {
        assertEquals(CropRect.FULL, cropRectOf(Node("c", "image.crop")))
    }

    /** ⚠ And a malformed param must not stop the sheet opening. */
    @Test
    fun rubbishParamsFallBackRatherThanThrowing() {
        val back = cropRectOf(Node("c", "image.crop", params = mapOf("x" to "banana", "w" to "")))
        assertEquals(0f, back.x, 1e-4f)
        assertEquals(1f, back.w, 1e-4f)
    }

    // ── GitHub #208: a size change keeps the centre and the zoom ──

    private fun size(r: CropRect, sw: Int, sh: Int, w: Int, h: Int, rule: com.abrah.nightmare.PadRule): CropRect {
        // ⚠ Through the params, as the node stores it: three decimals each time.
        val p = refitToSize(r, sw, sh, w.toFloat() / h, rule).asParams().toMap()
        return cropRectOf(com.abrah.nightmare.Node("n", "t", p))
    }

    /** ⭐ The report's own steps: 512x512 to 704x704, height then width, as a slider walks it in 64s. */
    @Test
    fun aSizeChangedAndPutBackIsTheSameFrame() {
        val (sw, sh) = 1200 to 1600
        for (rule in listOf(com.abrah.nightmare.PadRule.NEVER, com.abrah.nightmare.PadRule.ZOOM)) {
            val start = wholePhotoFraming(sw, sh, 1f, rule)
            var r = start
            for (h in listOf(576, 640, 704)) r = size(r, sw, sh, 512, h, rule)
            for (w in listOf(576, 640, 704)) r = size(r, sw, sh, w, 704, rule)
            assertTrue("$rule $r is $start", r.near(start))
            // …and a frame zoomed in to half is still zoomed in to half.
            val tight = CropRect(0.3f, 0.2f, 0.5f, 0.375f)
            var t = tight
            for (h in listOf(576, 640, 704)) t = size(t, sw, sh, 512, h, rule)
            for (w in listOf(576, 640, 704)) t = size(t, sw, sh, w, 704, rule)
            assertTrue("$rule $t is $tight", kotlin.math.abs(t.w - tight.w) < 0.01f && kotlin.math.abs(t.x - tight.x) < 0.01f)
        }
    }

    /** ⭐ Where the frame filled the photo it fills it at every other shape, with no bar and nothing cut that need not be. */
    @Test
    fun aFrameThatFillsThePhotoFillsItAtEveryShape() {
        val never = com.abrah.nightmare.PadRule.NEVER
        for ((sw, sh) in listOf(1200 to 1600, 1600 to 900, 1000 to 1000)) for ((w, h) in listOf(1024 to 576, 512 to 768, 704 to 704)) {
            val r = refitToSize(wholePhotoFraming(sw, sh, 1f, never), sw, sh, w.toFloat() / h, never)
            assertTrue("$sw x $sh to $w x $h: $r", r.x >= -1e-3f && r.y >= -1e-3f && r.x + r.w <= 1.001f && r.y + r.h <= 1.001f)
            assertEquals("one side is the photo's own", 1f, maxOf(r.w, r.h), 2e-3f)
            assertEquals("the output's shape", w.toFloat() / h, r.w * sw / (r.h * sh), 0.01f)
        }
    }

    /** ⭐ Outpaint: the whole photo in view stays the whole photo in view, also from a frame of the photo's own shape. */
    @Test
    fun aWholePhotoOutpaintStaysWhole() {
        val out = com.abrah.nightmare.PadRule.OUTPAINT
        val (sw, sh) = 1200 to 1200
        val r = refitToSize(wholePhotoFraming(sw, sh, 1f, out), sw, sh, 1.5f, out)
        assertTrue("$r", r.near(wholePhotoFraming(sw, sh, 1.5f, out)))
        val back = refitToSize(r, sw, sh, 1f, out)
        assertTrue("$back", back.near(CropRect.WHOLE))
        // A frame √2 past it stays √2 past it.
        val far = CropRect(-0.207f, -0.207f, 1.414f, 1.414f)
        assertTrue(refitToSize(refitToSize(far, sw, sh, 1.5f, out), sw, sh, 1f, out).near(far))
    }

    /**
     * ⭐ Audit A08-1: image to image (it zooms, it does not pad), a photo of the frame's own shape, zoomed out a
     * little: a new size keeps the framing. It divided by ln(1) and the frame became 64 times the photo.
     */
    @Test
    fun aZoomedOutFrameOnAPhotoOfItsOwnShapeSurvivesANewSize() {
        val zoom = com.abrah.nightmare.PadRule.ZOOM
        val (sw, sh) = 1024 to 1024
        val far = CropRect(-0.1f, -0.1f, 1.2f, 1.2f)
        // The same shape at another size (512x512 to 1024x1024): the same frame.
        val same = refitToSize(far, sw, sh, 1f, zoom)
        assertTrue("$same", same.near(far))
        // Another shape and back.
        val wide = refitToSize(far, sw, sh, 1.5f, zoom)
        for (v in listOf(wide.x, wide.y, wide.w, wide.h)) assertTrue("$wide", v.isFinite() && kotlin.math.abs(v) < 4f)
        val back = refitToSize(wide, sw, sh, 1f, zoom)
        assertTrue("$back", back.near(far))
    }

    /** ⚠ Half way between filling and the whole photo: still half way, and back. */
    @Test
    fun aPartlyPaddedFrameComesBack() {
        val out = com.abrah.nightmare.PadRule.OUTPAINT
        val start = CropRect(-0.1f, 0.05f, 1.2f, 0.9f)
        val r = refitToSize(refitToSize(start, 1200, 1600, 1.6f, out), 1200, 1600, 1f, out)
        assertEquals(start.w, r.w, 5e-3f)
        assertEquals(start.h, r.h, 5e-3f)
    }
}
