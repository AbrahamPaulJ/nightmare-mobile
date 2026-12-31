package com.abrah.nightmare.three

import android.content.Context
import android.graphics.Bitmap
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.Matte
import com.abrah.nightmare.NeedsDownload
import com.abrah.nightmare.segment.Cutout
import com.abrah.nightmare.segment.SubjectMatte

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
     * [freeEngine] is called when a loaded engine leaves the cut too little memory ([Cutout.ROOM]), as in Remove background.
     */
    fun of(context: Context, photo: Bitmap, freeEngine: () -> Unit = {}): Bitmap {
        val small = within(photo)
        val out = if (seeThrough(small)) small else {
            val kept = SubjectMatte.cachedGrey(context, photo)
            if (kept == null) {
                if (!Cutout.isInstalled(context)) throw NeedsDownload(NeedsDownload.CUTOUT, "download ${Cutout.LABEL} first. In Models, Tools")
                if (BackendProcess.launchedKey != null && !Cutout.hasRoom(context)) freeEngine()
            }
            Matte.cut(small, kept ?: Cutout.matte(context, photo).also { SubjectMatte.put(context, photo, it) })
        }
        check(holdsObject(pixels(out))) { "no object was found in the picture. Try one with a single object that stands out from its background" }
        return out
    }

    internal fun within(photo: Bitmap): Bitmap {
        val long = maxOf(photo.width, photo.height)
        if (long <= MAX_SIDE) return photo
        val k = MAX_SIDE.toFloat() / long
        return Bitmap.createScaledBitmap(photo, (photo.width * k).toInt().coerceAtLeast(1), (photo.height * k).toInt().coerceAtLeast(1), true)
    }

    private fun pixels(b: Bitmap) = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
}
