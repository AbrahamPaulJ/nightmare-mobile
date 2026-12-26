package com.abrah.nightmare

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.File
import java.io.IOException

/**
 * ⭐⭐ **SnapRef v4: a character from one picture on MOSS-Image** (0ppxnhximxr, Apache 2.0, `docs/SNAPREF.md` §10). [SnapRef] is Anima's and
 * decides which of the two a node reads; this is what is MOSS's own: its file, its strength, and the cut-out.
 *
 * ⭐ The engine (`dit/280`) reads the picture once, but keeps only the CHARACTER's part of it, told by a mask ([writeMask]). Without one it keeps
 * the whole picture: about 800 MB at 512x768 against 200 to 255.
 */
object MossSnapRef {

    /**
     * ⚠⚠ The one switch of the whole way in: the port, its settings, the flow, the download's card, Run's offer, the Local API ([SnapRef.takes]
     * asks it, everything else asks that). Shut until the bundled engine has `dit/280`: without it the picture does nothing.
     * ⭐ To open it with that engine, revert the commit that shut it: the texts, NOTICE and MossCharacterShutTest go with it.
     */
    val OPEN: Boolean = false

    private const val TAG = "MossSnapRef"

    const val ID = "snapref_moss"
    const val LABEL = "SnapRef v4 (MOSS-Image character reference)"

    /** ⚠ Bumped whenever the FILE changes ([SnapRef.REVISION]'s rule). */
    const val REVISION = 1
    const val FILE = "snapref_moss_v4_char.safetensors"

    /** ⚠ Pinned to a commit, as [SnapRef.URL]. */
    const val URL = "https://huggingface.co/0ppxnhximxr/SnapRef-Moss-v4/resolve/05ca53f158e86d431da232d251ebda0e8f11b16b/snapref_moss_v4_fp8.safetensors"

    /** The download, and [FILE] as [convert] writes it: one character's half, at the rank it was trained at. */
    const val BYTES = 740_043_664L
    const val FILE_BYTES = 363_424_864L

    /**
     * ⭐ The strength a node starts at, and what a blank means: 1.3 held the character best at 4 steps on the S25 (2026-12-26, §10g and §10j).
     * ⚠ So 1 is SENT here, unlike Anima's ([SnapRef.strengthOf]): the engine takes no word for 1.
     */
    const val STRENGTH = "1.3"

    /** ⚠ An 8 Elite: the older chips' smaller maps have not run it (`docs/SNAPREF.md` §10). */
    const val MIN_ARCH = 79

    /** The author's rank for one character, of the 128 in his file: the rest is the art style's. */
    private const val RANK = 64L

    fun dir(context: Context): File = File(BackendProcess.modelsDir(context), ID)
    internal fun file(context: Context): File = File(dir(context), FILE)
    private fun stamp(context: Context) = File(dir(context), ".rev")

    fun isInstalled(context: Context): Boolean = file(context).length() == FILE_BYTES &&
        runCatching { stamp(context).readText().trim().toInt() }.getOrDefault(0) >= REVISION

    fun bytesOnDisk(context: Context): Long = dir(context).listFiles()?.sumOf { it.length() } ?: 0L

    /** ⭐ The cheap answer for a preview, as [SnapRef.installed]. */
    @Volatile
    var installed: Boolean = false
        private set

    @Volatile
    private var installing = false

    /** ⚠ Also clears what a conversion the system ended left behind, unless one runs now. */
    fun refresh(context: Context) {
        if (!installing) Fp8Adapter.clearHalf(file(context))
        installed = isInstalled(context)
    }

    /** Fetch and convert it. ⚠ Blocking: off the main thread. */
    fun install(
        context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false },
    ) {
        check(OPEN) { "$LABEL is not in this version" }
        installing = true
        try {
            Fp8Adapter.install(LABEL, URL, BYTES, file(context), FILE_BYTES, onProgress, isCancelled, ::convert)
            stamp(context).writeText(REVISION.toString())
        } finally {
            installing = false
        }
        refresh(context)
        Log.i(TAG, "installed $LABEL revision $REVISION (${bytesOnDisk(context)} bytes)")
    }

    fun delete(context: Context) {
        dir(context).deleteRecursively()
        refresh(context)
    }

    /**
     * ⭐ The author's fp8 file → what the engine reads for ONE character: his `read` and `draw` pairs at the first [RANK] ranks, in BF16 under the
     * engine's names, with the gain per head (`character.lam`) and the reader's `role`. ⚠ Left out: the ranks above it (art style) and the bank for
     * two people (`multi`), which this app does not offer.
     */
    fun convert(src: File, dst: File, onProgress: (Long, Long) -> Unit, isCancelled: () -> Boolean): Long =
        Fp8Adapter.rewrite(src, dst, "moss_snapref/1", onProgress, isCancelled) { all ->
            val gains = all.filter { it.name == "character.lam" || it.name == "role" }
            val pairs = all.filter { it.name.startsWith("read.") || it.name.startsWith("draw.") }
            if (gains.size != 2 || pairs.isEmpty()) throw IOException("not a SnapRef v4 adapter for MOSS-Image (no character bank)")
            all.filter { it in gains || it in pairs }.map { e ->
                when {
                    e.name == "character.lam" -> Fp8Adapter.Out("moss_snapref.lam", e)
                    e.name == "role" -> Fp8Adapter.Out("moss_snapref.role", e, longArrayOf(e.shape.fold(1L) { a, b -> a * b }))
                    e.name.endsWith(".A") -> Fp8Adapter.Out("moss_snapref.${e.name.dropLast(1)}lora_down", e, longArrayOf(RANK, e.shape[1]))
                    e.name.endsWith(".B") -> Fp8Adapter.Out("moss_snapref.${e.name.dropLast(1)}lora_up", e, longArrayOf(e.shape[0], RANK))
                    else -> throw IOException("${e.name}: not a part of a SnapRef v4 adapter")
                }
            }
        }

    // ---- the cut-out ------------------------------------------------------

    /** ⚠ In the app's cache, one path for good: the engine takes the PATH at its start and reads the content again for every picture. */
    fun maskFile(context: Context): File = File(context.cacheDir, "snapref_moss_keep.pgm")

    /** The alpha of [picture] when it really cuts something out: at least a hundredth of it clear, and as much left. Else null: a photo. */
    fun cutOf(picture: Bitmap): ByteArray? {
        if (!picture.hasAlpha()) return null
        return alphaOf(picture).takeIf(::cuts)
    }

    private fun cuts(alpha: ByteArray): Boolean {
        val clear = alpha.count { (it.toInt() and 0xFF) < 128 }
        return clear >= alpha.size / 100 && alpha.size - clear >= alpha.size / 100
    }

    /** ⭐ An automatic cut is worth making: the picture has none of its own and none is kept. */
    fun wantsCut(context: Context, picture: Bitmap): Boolean =
        cutOf(picture) == null && com.abrah.nightmare.segment.SubjectMatte.cached(context, picture) == null

    private fun alphaOf(b: Bitmap): ByteArray {
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return ByteArray(px.size) { (px[it] ushr 24).toByte() }
    }

    /** [picture] as the engine gets it, and [keep], what of it is the character (null: all of it). */
    class Sent(val picture: Bitmap, val keep: ByteArray?)

    /**
     * ⭐ [picture] and its cut-out through the same crop ([region]): a transparent picture's own ([cutOf]), else [matte], a cut this phone already
     * made of it ([com.abrah.nightmare.segment.SubjectMatte]), else none and the whole picture counts, as with a cut that found nothing.
     * ⚠ A transparent one lies on white, as the author trained it; [region] flattens on black, so the white and the mask come first.
     */
    fun sent(picture: Bitmap, matte: Bitmap?, region: (Bitmap) -> Bitmap): Sent {
        val w = picture.width
        val h = picture.height
        val own = cutOf(picture)
        val cut = own ?: matte?.let { if (it.width == w && it.height == h) it else Bitmap.createScaledBitmap(it, w, h, true) }?.let(::alphaOf)?.takeIf(::cuts)
        val flat = if (own == null) picture else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            android.graphics.Canvas(it).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(picture, 0f, 0f, null) }
        }
        val keep = cut?.let { a ->
            val grey = Bitmap.createBitmap(IntArray(a.size) { i -> (a[i].toInt() and 0xFF) * 0x010101 or (0xFF shl 24) }, w, h, Bitmap.Config.ARGB_8888)
            val part = region(grey)
            val px = IntArray(part.width * part.height).also { part.getPixels(it, 0, part.width, 0, 0, part.width, part.height) }
            ByteArray(px.size) { (px[it] and 0xFF).toByte() }
        }
        return Sent(region(flat), keep)
    }

    /**
     * ⭐ [keep] (white on the character, [w] by [h], the picture as it is sent) where the engine looks for it, whole or not at all.
     * ⚠ null takes the last picture's away: with it left there, this one would be cut to another one's shape.
     */
    fun writeMask(file: File, keep: ByteArray?, w: Int, h: Int) {
        if (keep == null) {
            if (file.exists() && !file.delete()) throw IOException("the last cut-out could not be removed")
            return
        }
        require(keep.size == w * h) { "a cut-out of ${keep.size} for ${w}x$h" }
        val part = File(file.parentFile, "${file.name}.part")
        part.outputStream().use { it.write("P5\n$w $h\n255\n".toByteArray(Charsets.US_ASCII)); it.write(keep) }
        if (!part.renameTo(file)) throw IOException("the cut-out could not be saved")
    }
}
