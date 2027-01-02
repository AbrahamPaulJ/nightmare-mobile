package com.abrah.nightmare.three

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.Matte
import com.abrah.nightmare.NeedsDownload
import com.abrah.nightmare.segment.Cutout
import com.abrah.nightmare.segment.SubjectMatte
import kotlinx.coroutines.CancellationException

/**
 * ⭐⭐ The picture Image to 3D's program reads: the object on nothing, cut out by the app's own background remover ([Cutout]).
 * ⚠ Neither cropped nor centred here: the program does both, with the model's 10 % margin, from what is more than 80 % there
 * (`alpha_to_cutout` in the port's preprocess.cpp), and it leaves a picture with see-through parts as it is.
 */
object ObjectCut {
    /** ⭐ The longer side handed over: the program shrinks the object to 512, so a 12 MP photo only costs time and memory. */
    const val MAX_SIDE = 2048

    /** ⚠ Pure: the program's own rule for "it has see-through parts already" (`image_has_alpha`): one pixel under 250. */
    internal fun seeThrough(px: IntArray): Boolean = px.any { (it ushr 24) < 250 }

    /** ⚠ Pure: whether anything is left to make a 3D object of, by the program's 80 %. */
    internal fun holdsObject(px: IntArray): Boolean = px.any { (it ushr 24) > 204 }

    fun seeThrough(photo: Bitmap): Boolean = photo.hasAlpha() && seeThrough(pixels(photo))

    /**
     * ⭐ [photo] ready for the program: as it is when it has see-through parts, else cut out. ⚠ Blocking, seconds; never on the main thread.
     * [named] is what the refusal calls it, where there are several. [freeEngine] is called when a loaded engine leaves the cut too little memory ([Cutout.ROOM]), as in Remove background.
     */
    fun of(context: Context, photo: Bitmap, named: String = "the picture", freeEngine: () -> Unit = {}): Bitmap {
        val small = within(photo)
        val out = if (seeThrough(small)) small else {
            val first = matteOf(context, photo, freeEngine)
            // ⚠ The kept first look may outlive the remover: no download for the second one alone.
            val near = if (Cutout.isInstalled(context)) closer(photo, first) { matteOf(context, it, freeEngine) } else null
            near ?: Matte.cut(small, first)
        }
        check(holdsObject(pixels(out))) { "no object was found in $named. Try one with a single object that stands out from its background" }
        return out
    }

    /** ⭐ [photo]'s grey matte: the kept one, else made now and kept, so another seed waits for neither look. */
    private fun matteOf(context: Context, photo: Bitmap, freeEngine: () -> Unit): Bitmap {
        SubjectMatte.cachedGrey(context, photo)?.let { return it }
        if (!Cutout.isInstalled(context)) throw NeedsDownload(NeedsDownload.CUTOUT, "download ${Cutout.LABEL} first. In Models, Tools")
        if (BackendProcess.launchedKey != null && !Cutout.hasRoom(context)) freeEngine()
        return Cutout.matte(context, photo).also { SubjectMatte.put(context, photo, it) }
    }

    /**
     * ⭐ The object's share of the photo under which a second look pays ([closer]). Measured on the PC (2027-01-01) on four pictures, by the edge pixels that
     * differ from the best cut, one look against two: at 0.30 of the photo 1,444 / 256, 1,099 / 401, 978 / 478 and 524 / 144, at 0.60 still 734 / 456 to
     * 271 / 83. Never worse, but seen by eye only as a thin light rim that goes, so from about half the photo on one look is enough.
     */
    internal const val CLOSER_UNDER = 0.45f

    /** The second look must hold this much of what the first one found, or the first one stands. */
    private const val KEEPS = 0.7f

    /**
     * ⭐⭐ A second look at the object alone, cut from the photo's own pixels: the remover sees every picture at 512x512, so a small object
     * came out with a pale rim and its narrow gaps closed. Null when it fills enough of the photo ([CLOSER_UNDER]), or when the
     * second look lost part of it. ⚠ The program crops to the object anyway, so the smaller picture changes nothing else.
     * ⚠ A second look that fails (too little memory) costs nothing: the first cut is good. A cancel is still a cancel.
     */
    internal fun closer(photo: Bitmap, first: Bitmap, look: (Bitmap) -> Bitmap): Bitmap? = try {
        nearer(photo, first, look)
    } catch (e: CancellationException) {
        throw e
    } catch (e: InterruptedException) {
        throw e
    } catch (e: Exception) {
        null.also { Log.w(TAG, "the second look failed, the first cut stands", e) }
    } catch (e: OutOfMemoryError) {
        null.also { Log.w(TAG, "no memory for the second look, the first cut stands", e) }
    }

    private fun nearer(photo: Bitmap, first: Bitmap, look: (Bitmap) -> Bitmap): Bitmap? {
        val w = first.width
        val h = first.height
        val grey = pixels(first)
        val box = boxOf(grey, w, h) ?: return null
        if ((box[2] - box[0]).toFloat() * (box[3] - box[1]) / (w.toFloat() * h) >= CLOSER_UNDER) return null
        val x0 = box[0] * photo.width / w
        val y0 = box[1] * photo.height / h
        val x1 = (box[2] * photo.width + w - 1) / w
        val y1 = (box[3] * photo.height + h - 1) / h
        val near = Bitmap.createBitmap(photo, x0, y0, x1 - x0, y1 - y0)
        val second = look(near)
        fun share(px: IntArray, of: Float) = px.count { (it and 0xFF) > SOLID } / of
        // Both as shares of the box: the two mattes differ in size.
        val had = share(grey, (box[2] - box[0]).toFloat() * (box[3] - box[1]))
        if (share(pixels(second), second.width.toFloat() * second.height) < had * KEEPS) return null
        return Matte.cut(within(near), second)
    }

    private const val SOLID = 127
    private const val TAG = "ObjectCut"

    /** ⚠ Pure: left, top, right, bottom (the last two past the end) of what is more than half there in the grey [px], with 6 % around it; null when nothing is. */
    internal fun boxOf(px: IntArray, w: Int, h: Int): IntArray? {
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (y in 0 until h) for (x in 0 until w) if ((px[y * w + x] and 0xFF) > SOLID) {
            if (x < x0) x0 = x
            if (x > x1) x1 = x
            if (y < y0) y0 = y
            if (y > y1) y1 = y
        }
        if (x1 < 0) return null
        val m = maxOf(x1 - x0, y1 - y0) * 6 / 100
        return intArrayOf(maxOf(0, x0 - m), maxOf(0, y0 - m), minOf(w, x1 + m + 1), minOf(h, y1 + m + 1))
    }

    internal fun within(photo: Bitmap): Bitmap {
        val long = maxOf(photo.width, photo.height)
        if (long <= MAX_SIDE) return photo
        val k = MAX_SIDE.toFloat() / long
        return Bitmap.createScaledBitmap(photo, (photo.width * k).toInt().coerceAtLeast(1), (photo.height * k).toInt().coerceAtLeast(1), true)
    }

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
}
