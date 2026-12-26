package com.abrah.nightmare.segment

import android.content.Context
import android.graphics.Bitmap
import java.io.File

/**
 * ⭐ RMBG 3.0's matte per PHOTO, for the mask editor's Auto ([com.abrah.nightmare.MaskOp.Subject], GitHub #136).
 *
 * ⚠ Kept in memory AND on disk: finding it relaunches the DiT engine and renders for about a minute, so a reopened
 * flow, a restarted app and the run itself must all find the same one without that again. Keyed by
 * [Segmenter.photoKey], the key the segmenter and the parser cache by.
 */
object SubjectMatte {

    private val memory = object : LinkedHashMap<Long, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Bitmap>?) = size > 4
    }

    /**
     * ⚠⚠ CHECK-E (missed 1): in the app's FILES, not its cache. Clean temp files and Android itself empty the cache
     * folder, and a saved flow's Auto mask then stopped every Run with "the subject mask was made on another
     * picture" until Auto was run again. Bounded by count instead ([KEEP]).
     */
    private fun dir(context: Context) = File(context.filesDir, DIR).apply { mkdirs() }

    private fun file(context: Context, key: Long): File {
        val f = File(dir(context), "$key.png")
        // A matte an older version left in the cache folder moves over.
        if (!f.isFile) File(File(context.cacheDir, DIR), f.name).takeIf { it.isFile }?.let { old ->
            runCatching { old.copyTo(f, overwrite = true); old.delete() }
        }
        return f
    }

    private const val DIR = "rmbg_matte"

    /** ⚠ Mattes kept on disk: the most recently made or used. A matte is a grey PNG, well under 1 MB. */
    internal const val KEEP = 48

    private fun trim(context: Context) {
        val all = dir(context).listFiles()?.filter { it.isFile } ?: return
        all.sortedByDescending { it.lastModified() }.drop(KEEP).forEach { it.delete() }
    }

    /** ⚠ Tests only: what a restarted app holds. */
    internal fun forgetMemory() = synchronized(memory) { memory.clear() }

    /**
     * ⚠ Audit A10-2: whether Auto's answer may add the subject to the mask: no [note] (nothing went wrong) AND the
     * matte is [there]. A cancelled Auto answered with no note and no matte, and the mask got an op the run refuses.
     */
    fun autoAdds(note: String?, there: Boolean): Boolean = note == null && there

    /** ⭐ The ALPHA_8 matte for [photo], or null when Auto has not been run on it. [context] null = memory only. */
    fun cached(context: Context?, photo: Bitmap): Bitmap? {
        val key = Segmenter.photoKey(photo)
        synchronized(memory) { memory[key] }?.let { return it }
        val f = context?.let { file(it, key) }?.takeIf { it.isFile } ?: return null
        val grey = android.graphics.BitmapFactory.decodeFile(f.absolutePath) ?: return null
        f.setLastModified(System.currentTimeMillis())
        return alphaOf(grey).also { synchronized(memory) { memory[key] = it } }
    }

    /** ⭐ The grey matte kept for [photo] ([put]), as [com.abrah.nightmare.Matte.cut] reads it; null when there is none. */
    fun cachedGrey(context: Context, photo: Bitmap): Bitmap? =
        file(context, Segmenter.photoKey(photo)).takeIf { it.isFile }?.let { android.graphics.BitmapFactory.decodeFile(it.absolutePath) }

    /** ⭐ Keeps [matte] (the engine's grey picture) for [photo]; returns it as ALPHA_8. */
    fun put(context: Context, photo: Bitmap, matte: Bitmap): Bitmap {
        val key = Segmenter.photoKey(photo)
        runCatching { file(context, key).outputStream().use { matte.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        runCatching { trim(context) }
        return alphaOf(matte).also { synchronized(memory) { memory[key] = it } }
    }

    /** ⚠ Luma, as [com.abrah.nightmare.Matte.alphaFrom] reads it. */
    private fun alphaOf(grey: Bitmap): Bitmap {
        val w = grey.width
        val h = grey.height
        val px = IntArray(w * h).also { grey.getPixels(it, 0, w, 0, 0, w, h) }
        val black = IntArray(w * h)
        val a = com.abrah.nightmare.Matte.alphaFrom(black, px)
        return SegmentModel.alphaBitmap(ByteArray(w * h) { (a[it] ushr 24).toByte() }, w, h)
    }
}
