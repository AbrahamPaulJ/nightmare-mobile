package com.abrah.nightmare.canvas

import android.content.Context
import android.graphics.Bitmap
import com.abrah.nightmare.AnimaPose
import com.abrah.nightmare.MaskRaster
import com.abrah.nightmare.MaskState
import com.abrah.nightmare.pose.PosePeople

/** ⭐ The skeleton of whoever stands in [state], the mask on the part of [photo] in [frame], clear around it and [fw] by [fh], that part's size; null for nobody. ⚠ Blocking. */
internal fun keptSkeleton(context: Context, photo: Bitmap, fw: Int, fh: Int, frame: CropRect, state: MaskState): Bitmap? {
    val w = photo.width; val h = photo.height
    val m = MaskRaster.rasterise(state, fw, fh)
    val px = IntArray(fw * fh).also { m.getPixels(it, 0, fw, 0, 0, fw, fh) }
    // The mask on the whole photo, small: only joints are looked up in it.
    val k = minOf(1f, 512f / maxOf(w, h)); val mw = maxOf(1, (w * k).toInt()); val mh = maxOf(1, (h * k).toInt())
    val mask = BooleanArray(mw * mh) { i ->
        val x = (((i % mw + .5f) / mw - frame.x) / frame.w * fw).toInt(); val y = (((i / mw + .5f) / mh - frame.y) / frame.h * fh).toInt()
        x in 0 until fw && y in 0 until fh && px[y * fw + x] and 0xFF > 127
    }
    val people = PosePeople.inMask(context, photo, mask, mw, mh).ifEmpty { return null }
    return AnimaPose.skeletons(people.map { p -> AnimaPose.moved(p) { x, y -> ((x / w - frame.x) / frame.w * fw) to ((y / h - frame.y) / frame.h * fh) } }, fw, fh)
}
