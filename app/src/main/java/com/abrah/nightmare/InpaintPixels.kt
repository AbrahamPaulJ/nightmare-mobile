package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The pixel half of [InpaintCrop]: find a mask's bounds, cut a crop, and blend a
 * patch back. ⚠ DreamUI's `InpaintCrop.composite`/`feather`, unchanged in
 * behaviour; the only adaptation is that the mask arrives as a RASTER here (a
 * wire carries a picture, not stroke geometry), so bounds and the seam are
 * measured off pixels.
 */
object InpaintPixels {

    /** Resolution the blend alpha map is computed at, then scaled up bilinear. */
    private const val ALPHA_DIM = 256

    /** Feather band, as a divisor of the patch edge, and its floor in px. */
    private const val FEATHER_DIVISOR = 24
    private const val MIN_FEATHER = 3

    /** ⚠ Bounds are measured on a copy this big — a readout, not the mask. */
    private const val BOUNDS_DIM = 256

    /**
     * The painted bounds of a white-on-black [mask], normalised
     * (left, top, right, bottom), or null when nothing is painted.
     */
    fun bounds01(mask: Bitmap): FloatArray? {
        val k = min(1f, BOUNDS_DIM.toFloat() / max(mask.width, mask.height))
        val w = (mask.width * k).roundToInt().coerceAtLeast(1)
        val h = (mask.height * k).roundToInt().coerceAtLeast(1)
        val small = if (w == mask.width && h == mask.height) mask else Bitmap.createScaledBitmap(mask, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        // ⚠ Transient copies are recycled where made (here, [composite], [feather]): each is up to
        // 64 MB at 4096 px, allocated beside a loaded model, and the GC frees native pixels late.
        if (small !== mask) small.recycle()
        var l = w; var t = h; var r = -1; var b = -1
        for (y in 0 until h) for (x in 0 until w) {
            if ((px[y * w + x] and 0xFF) >= 128) {
                if (x < l) l = x
                if (x > r) r = x
                if (y < t) t = y
                if (y > b) b = y
            }
        }
        if (r < 0) return null
        return floatArrayOf(l.toFloat() / w, t.toFloat() / h, (r + 1f) / w, (b + 1f) / h)
    }

    /** ⭐ Bria's grey: what Fibo's own pipeline paints over the area to edit ([greyMasked]). */
    const val BRIA_GREY = 128

    /**
     * ⭐ Bria's native mask for Fibo 2.0 Edit (GitHub #179): [image] with the masked area painted flat grey, in
     * proportion to the mask (white = edit), as diffusers' `BriaFiboEditPipeline.paste_mask_on_image` does with PIL's
     * `Image.composite` before the picture is encoded. The model was trained to redraw the grey; nothing else of the
     * mask reaches it. [mask] is white-on-black at [image]'s size.
     */
    fun greyMasked(image: Bitmap, mask: Bitmap): Bitmap {
        require(image.width == mask.width && image.height == mask.height) {
            "mask ${mask.width}x${mask.height} is not the picture's ${image.width}x${image.height}"
        }
        val w = image.width
        val h = image.height
        val px = IntArray(w * h)
        val mk = IntArray(w * h)
        image.getPixels(px, 0, w, 0, 0, w, h)
        mask.getPixels(mk, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val m = mk[i] and 0xFF
            if (m == 0) continue
            val c = px[i]
            fun mix(v: Int) = (v * (255 - m) + BRIA_GREY * m + 127) / 255
            px[i] = (c and 0xFF000000.toInt()) or
                (mix((c shr 16) and 0xFF) shl 16) or (mix((c shr 8) and 0xFF) shl 8) or mix(c and 0xFF)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * ⭐ A mask PICTURE as an ALPHA_8 coverage map (GitHub #179), at most [MASK_PICTURE_EDGE] on the long side (a mask
     * is read in fractions). Two readings, picked per picture by [readsByAlpha]:
     * - a picture with see-through parts (a cut-out, white on transparent) is its ALPHA: solid = repaint, clear = keep;
     * - any other picture, a black-and-white mask with clear parts included, is its luma times its alpha (white =
     *   repaint, black = keep, grey in between, clear = keep).
     *
     * Null when nothing in it reaches near-black's 16, so an empty picture is "nothing masked", not an empty render.
     */
    fun lumaAlpha(picture: Bitmap): Bitmap? {
        val k = min(1f, MASK_PICTURE_EDGE.toFloat() / max(picture.width, picture.height))
        val w = (picture.width * k).roundToInt().coerceAtLeast(1)
        val h = (picture.height * k).roundToInt().coerceAtLeast(1)
        val small = if (w == picture.width && h == picture.height) picture else Bitmap.createScaledBitmap(picture, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== picture) small.recycle()
        // ⚠⚠ A cut-out keeps its OWN colours where it is solid (RMBG's Remove background, the editor's Save cut-out), so
        // luma times alpha read a dark solid subject (a black jacket, hair) as "keep" and left holes in the mask, until
        // 2026-12-24. Its alpha is the mask it means.
        val byAlpha = readsByAlpha(px)
        val luma = ByteArray(w * h)
        var any = false
        for (i in px.indices) {
            val c = px[i]
            val a = (c ushr 24) and 0xFF
            val y = if (byAlpha) a
            else ((((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000) * a / 255
            if (y >= MASKS_FROM) any = true
            luma[i] = y.toByte()
        }
        if (!any) return null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val stride = bmp.rowBytes
        val buf = java.nio.ByteBuffer.allocate(stride * h)
        for (row in 0 until h) {
            buf.position(row * stride)
            buf.put(luma, row * w, w)
        }
        buf.rewind()
        bmp.copyPixelsFromBuffer(buf)
        return bmp
    }

    /** ⚠ A mask value under this is near-black: it masks nothing ([lumaAlpha], [masksNothing]). */
    private const val MASKS_FROM = 16

    /**
     * ⭐ Whether the white-on-black [mask] masks nothing at all, by [lumaAlpha]'s own line. Read row by row, so a mask
     * with anything in it is answered early and a full-size one costs no second copy.
     */
    fun masksNothing(mask: Bitmap): Boolean {
        val row = IntArray(mask.width)
        for (y in 0 until mask.height) {
            mask.getPixels(row, 0, mask.width, 0, y, mask.width, 1)
            for (c in row) if ((c and 0xFF) >= MASKS_FROM) return false
        }
        return true
    }

    /** ⭐ [lumaAlpha]'s long side: the editor's own mask raster cap is the same order. */
    internal const val MASK_PICTURE_EDGE = 2048

    /**
     * ⭐ Whether a mask picture is read by its alpha: at least [SEE_THROUGH_PERCENT] % of [px] (ARGB, as read) are
     * mostly clear (alpha under 128), and its solid part is not a black-and-white mask ([isBlackAndWhite]).
     * Opaque pictures (JPEG, a black-and-white mask) have no clear pixels, so they keep luma.
     * ⚠ A soft edge grows with the outline, not the area, and half of it sits at 128 or above; a 1 px clear border on
     * 1024 px is about 0.4 %, a screenshot's rounded corners about 0.05 %: none of these flip the reading. A misread
     * costs little: for white and for clear pixels the two readings agree.
     */
    internal fun readsByAlpha(px: IntArray): Boolean {
        var clear = 0L
        for (c in px) if ((c ushr 24) < 128) clear++
        if (clear * 100 < px.size.toLong() * SEE_THROUGH_PERCENT) return false
        return !isBlackAndWhite(px)
    }

    /**
     * ⚠⚠ A black-and-white mask with clear parts (white strokes and black ones painted on a transparent layer, a mask
     * rotated or padded in an editor) stays white = repaint, black = keep, as luma times alpha always read it: read by
     * its alpha, its black would be repainted. Second reader, 2026-12-24. It is one when at least
     * [BW_SOLID_PERCENT] % of its solid pixels (alpha 128 or above) are grey and near-black or near-white, and some are
     * white. A photo's cut-out (RMBG) is nowhere near that: its dark parts are shades, not pure black. A wholly black
     * shape on clear has no white, so it is read by its alpha (repainted).
     */
    private fun isBlackAndWhite(px: IntArray): Boolean {
        var solid = 0L
        var bw = 0L
        var white = false
        for (c in px) {
            if ((c ushr 24) < 128) continue
            solid++
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            if (max(r, max(g, b)) - min(r, min(g, b)) > BW_GREY_SPREAD) continue
            val y = (r * 299 + g * 587 + b * 114) / 1000
            if (y >= 240) { bw++; white = true } else if (y < 16) bw++
        }
        return white && bw * 100 >= solid * BW_SOLID_PERCENT
    }

    /** [readsByAlpha]'s share, in percent of the picture's pixels. */
    private const val SEE_THROUGH_PERCENT = 1

    /** [isBlackAndWhite]'s share of pure black or white, in percent of the solid pixels. */
    private const val BW_SOLID_PERCENT = 95

    /** [isBlackAndWhite]'s widest channel spread that is still grey (lossy WebP with alpha shifts channels a little). */
    private const val BW_GREY_SPREAD = 24

    /** [rect] (left, top, width, height in [src] pixels), scaled to [outW] x [outH]. */
    fun cut(src: Bitmap, rect: IntArray, outW: Int, outH: Int): Bitmap {
        val region = Bitmap.createBitmap(src, rect[0], rect[1], rect[2], rect[3])
        return if (region.width == outW && region.height == outH) region
        else Bitmap.createScaledBitmap(region, outW, outH, true)
    }

    /**
     * Pastes [patch] into a copy of [target] over [dst] (target pixels).
     *
     * ⚠⚠ Blended along the mask rather than pasted as a rectangle. The patch's
     * UNMASKED pixels have been through a resample and a VAE round trip, so they
     * differ subtly from the original and a straight paste leaves a visible
     * square seam. Two feathers handle the two seams: a ramp out from the painted
     * region, and a ramp to zero at any patch edge that sits inside the target.
     *
     * ⚠⚠ TWO kinds of edge keep full strength, for one reason — there is
     * nothing on the other side to blend into: an edge flush with the photo's
     * border, and an edge the MASK runs up to ([feather]). The second was
     * missing until 2026-09-21 and ate the bottom of every "Only masked"
     * render whose painting reached the crop.
     *
     * @param cropMask the mask in the PATCH's frame, white = repainted.
     */
    fun composite(
        target: Bitmap,
        patch: Bitmap,
        dst: RectF,
        cropMask: Bitmap,
        /** ⭐ The feather's width as a share of the patch's short side; null keeps 1/[FEATHER_DIVISOR] (Fix faces' Mask blur). */
        featherFrac: Float? = null,
    ): Bitmap {
        val out = target.copy(Bitmap.Config.ARGB_8888, true)
        val r = Rect(dst.left.roundToInt(), dst.top.roundToInt(), dst.right.roundToInt(), dst.bottom.roundToInt())
        if (r.width() <= 0 || r.height() <= 0) return out

        val scaled = if (patch.width == r.width() && patch.height == r.height()) patch
        else Bitmap.createScaledBitmap(patch, r.width(), r.height(), true)

        val alpha = feather(
            cropMask,
            fadeLeft = r.left > 0,
            fadeTop = r.top > 0,
            fadeRight = r.right < target.width,
            fadeBottom = r.bottom < target.height,
            dstW = r.width(),
            dstH = r.height(),
            featherFrac = featherFrac,
        )
        val masked = scaled.copy(Bitmap.Config.ARGB_8888, true)
        // ⚠ copy() carries hasAlpha=false from an opaque decode, and DST_IN then
        // composites to opaque black instead of transparent.
        masked.setHasAlpha(true)
        Canvas(masked).drawBitmap(
            alpha, null, Rect(0, 0, masked.width, masked.height),
            Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) },
        )
        // ⚠ A rect partly outside the target (a padded frame) is simply clipped
        // by the canvas; the edge flags above already treat that side as a border.
        Canvas(out).drawBitmap(masked, r.left.toFloat(), r.top.toFloat(), null)
        alpha.recycle()
        masked.recycle()
        if (scaled !== patch) scaled.recycle()
        return out
    }

    /**
     * ⭐ GitHub #128: a picture with see-through parts keeps them where nothing was repainted. The frame the model sees is
     * drawn over black ([CropNode.render]), so without this every transparent pixel came back black.
     *
     * [out] takes, per pixel, the larger of [photo]'s own alpha (placed at [photoAt]; [opaqueAt], the padding the run
     * filled, counts as opaque) and the repainted area ([patchMask], white = repainted, placed at [dst]). A photo with no
     * transparent pixel returns [out] untouched.
     */
    fun keepTransparency(out: Bitmap, photo: Bitmap, photoAt: RectF, opaqueAt: RectF?, patchMask: Bitmap, dst: RectF): Bitmap {
        if (!seeThrough(photo)) return out
        val layer = Bitmap.createBitmap(out.width, out.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(layer)
        opaqueAt?.let { c.drawRect(it, Paint().apply { color = android.graphics.Color.WHITE }) }
        // SRC: inside the photo its alpha REPLACES the opaque padding underneath.
        c.drawBitmap(photo, null, photoAt, Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) })
        // The repainted area, its brightness as alpha, over the top: max-like (m + a(1 - m)).
        val toAlpha = android.graphics.ColorMatrix(floatArrayOf(
            0f, 0f, 0f, 0f, 255f,
            0f, 0f, 0f, 0f, 255f,
            0f, 0f, 0f, 0f, 255f,
            0.299f, 0.587f, 0.114f, 0f, 0f,
        ))
        c.drawBitmap(patchMask, null, dst, Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = android.graphics.ColorMatrixColorFilter(toAlpha) })
        val kept = if (out.isMutable) out else out.copy(Bitmap.Config.ARGB_8888, true)
        kept.setHasAlpha(true)
        Canvas(kept).drawBitmap(layer, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        layer.recycle()
        return kept
    }

    /** ⚠ Whether any pixel is not fully opaque; a row at a time, stopping at the first. */
    internal fun seeThrough(photo: Bitmap): Boolean {
        if (!photo.hasAlpha()) return false
        val row = IntArray(photo.width)
        for (y in 0 until photo.height) {
            photo.getPixels(row, 0, photo.width, 0, y, photo.width, 1)
            if (row.any { (it ushr 24) != 0xFF }) return true
        }
        return false
    }

    /**
     * Blend alpha: opaque over the painted region, smoothstep falloff across the
     * band outside it, ramped to zero toward the selected edges. Computed small
     * and stretched by the caller's bilinear draw, which is what makes the ramp
     * smooth rather than banded.
     */
    private fun feather(
        cropMask: Bitmap,
        fadeLeft: Boolean,
        fadeTop: Boolean,
        fadeRight: Boolean,
        fadeBottom: Boolean,
        dstW: Int,
        dstH: Int,
        featherFrac: Float? = null,
    ): Bitmap {
        // ⚠ The alpha map carries the DESTINATION's aspect, or one axis is
        // stretched more than the other and the seam goes lopsided.
        val longEdge = max(dstW, dstH).coerceAtLeast(1)
        val dw = (ALPHA_DIM * dstW / longEdge).coerceAtLeast(1)
        val dh = (ALPHA_DIM * dstH / longEdge).coerceAtLeast(1)

        val small = Bitmap.createScaledBitmap(cropMask, dw, dh, true)
        val px = IntArray(dw * dh)
        small.getPixels(px, 0, dw, 0, 0, dw, dh)
        if (small !== cropMask) small.recycle()

        // Band off the shorter edge so the feather is the same physical width on
        // both axes.
        val bandPx = featherFrac?.let { max(1f, min(dw, dh) * it) }
            ?: max(MIN_FEATHER, min(dw, dh) / FEATHER_DIVISOR).toFloat()

        // ⭐⭐⭐ **An edge the MASK reaches is not faded.**
        //
        // ⚠⚠⚠ Reported from the phone 2026-09-21: with AbsoluteReality
        // Inpaint, clothes masked all the way down came back with the bottom
        // edge unpainted — *"as if the composite wasnt overlayed on image
        // correctly"*. It was not the paste geometry. It was this ramp.
        //
        // The edge ramp exists to hide the patch's RECTANGLE: its unmasked
        // pixels have been through a resample and a VAE round trip, so they
        // differ subtly from the original and a hard rectangular boundary
        // shows. But it was applied to every edge sitting inside the photo,
        // whatever the mask was doing — so when the painted region ran to the
        // edge of the crop (which "Only masked" makes the COMMON case, since
        // it crops around the mask) the ramp blended the paint itself away
        // and let the original pixels back through.
        //
        // ⇒ Fade an edge only where there is unmasked patch to blend INTO.
        // Where the mask reaches the edge there is nothing to blend with and
        // nothing to hide, exactly as an edge flush with the photo border is
        // already left alone by the caller.
        //
        // ⚠⚠ Per EDGE, not per pixel. A mask touching only part of an edge
        // keeps that whole edge at full strength, which can leave a short
        // rectangle seam beside the painting — far milder than a band of the
        // picture that refused to change, and the alternative (a per-pixel
        // rule) is a discontinuity right where the eye is already looking.
        val reach = bandPx.toInt().coerceAtLeast(1)
        var mLeft = dw; var mTop = dh; var mRight = -1; var mBottom = -1
        for (y in 0 until dh) for (x in 0 until dw) {
            if ((px[y * dw + x] and 0xFF) >= 128) {
                if (x < mLeft) mLeft = x
                if (x > mRight) mRight = x
                if (y < mTop) mTop = y
                if (y > mBottom) mBottom = y
            }
        }
        val painted = mRight >= 0
        val keepLeft = painted && mLeft <= reach
        val keepTop = painted && mTop <= reach
        val keepRight = painted && mRight >= dw - 1 - reach
        val keepBottom = painted && mBottom >= dh - 1 - reach

        val dist = MaskRaster.seed(px, dw, dh)
        MaskRaster.chamfer(dist, dw, dh)
        val band = bandPx * MaskRaster.CH_STRAIGHT

        for (y in 0 until dh) {
            for (x in 0 until dw) {
                val i = y * dw + x
                val inside = 1f - MaskRaster.smoothstep(min(dist[i].toFloat() / band, 1f))
                var e = Int.MAX_VALUE
                if (fadeLeft && !keepLeft) e = min(e, x)
                if (fadeTop && !keepTop) e = min(e, y)
                if (fadeRight && !keepRight) e = min(e, dw - 1 - x)
                if (fadeBottom && !keepBottom) e = min(e, dh - 1 - y)
                val edge = if (e == Int.MAX_VALUE) 1f else MaskRaster.smoothstep(min(e / bandPx, 1f))
                val a = (inside * edge * 255f).roundToInt().coerceIn(0, 255)
                px[i] = (a shl 24) or 0xFFFFFF
            }
        }
        return Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888).apply {
            setPixels(px, 0, dw, 0, 0, dw, dh)
        }
    }
}
