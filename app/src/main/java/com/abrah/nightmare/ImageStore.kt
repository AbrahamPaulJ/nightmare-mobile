package com.abrah.nightmare

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * The app-side half of "handles, not buffers" (docs/ARCHITECTURE.md §6).
 *
 * ⭐ A plugin node never receives pixels. It receives an id, passes it to a host
 * op, and gets another id back — so a 512² image crosses the JS boundary as ~40
 * bytes of JSON rather than 780 KB of array, and the sandbox costs nothing.
 * Latents and conditionings live in the backend's own table; images live here,
 * because image ops are app-side and never touch the backend (§3).
 *
 * ⚠⚠ Ids are CONTENT ADDRESSES — a SHA of the actual pixels, not a counter.
 * That is what makes the executor's cache work across recomputation: two runs
 * that produce the same image produce the same id, so everything downstream of
 * them stays cached. A counter would make every re-run look like new data and
 * quietly turn the cache off.
 *
 * ⚠ [limit]: a Run's own pictures must all fit, an edit's nine and a cut-out of each reference among them (GitHub #259); [trimTo] bounds the
 * bytes between Runs.
 */
class ImageStore(val limit: Int = 24) {

    private class Entry(bitmap: Bitmap, var png: ByteArray?) {
        /** ⚠ Read once: a bitmap recycled later reports 0, and the total would drift up. */
        private val pixels = bitmap.allocationByteCount.toLong()

        /** ⭐ Null while [parked] holds the pixels ([park]). */
        var bitmap: Bitmap? = bitmap
        var parked: Parked? = null
        var parkedPng: Kept? = null

        /** ⚠ What is in MEMORY: an entry in its files counts nothing. */
        val bytes: Long get() = (if (bitmap != null) pixels else 0L) + (png?.size ?: 0)

        fun forget() { parked?.delete(); parkedPng?.delete(); parked = null; parkedPng = null }
    }

    /** Access-ordered: the least recently *used* is the one that goes. */
    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)

    /** ⭐ Where a picture [put] pushes out goes when somebody still needs it, as it is: in memory, or in its files. Null: it is forgotten. */
    internal var spill: ImageStore? = null
    internal var spills: (String) -> Boolean = { false }

    /** ⚠ Pixels plus cached PNG bytes of every entry, kept in step on each put, png, remove and eviction. */
    private var held = 0L

    val size: Int get() = synchronized(entries) { entries.size }

    /** ⭐ What the store holds, in bytes ([trimTo]). */
    val bytes: Long get() = synchronized(entries) { held }

    /**
     * @param id an id the caller already knows to be a content address for
     *   these pixels — the backend's `rgb_sha` for a decoded image. ⚠ Pass it
     *   when you have it: hashing 1 MB of pixels costs milliseconds, and the
     *   backend already paid for that hash.
     */
    fun put(bitmap: Bitmap, png: ByteArray? = null, id: String? = null): String {
        val key = id ?: ("img_" + hashPixels(bitmap))
        synchronized(entries) {
            val e = Entry(bitmap, png)
            entries.put(key, e)?.let { held -= it.bytes; it.forget() }
            held += e.bytes
            // ⚠ Bounded, and it has to be: a 512² ARGB bitmap is 1 MB of heap
            // and a canvas will hold many more nodes than this. An unbounded
            // store on a device that runs for hours is a leak nobody notices
            // until the app is killed mid-render.
            while (entries.size > limit) {
                val it = entries.entries.iterator()
                val (goes, oldest) = it.next()
                it.remove()
                held -= oldest.bytes
                val to = spill?.takeIf { spills(goes) }
                if (to == null) oldest.forget() else to.take(goes, oldest)
            }
        }
        return key
    }

    private fun take(id: String, e: Entry) = synchronized(entries) {
        entries.put(id, e)?.let { held -= it.bytes; it.forget() }
        held += e.bytes
    }

    fun get(id: String): Bitmap? = synchronized(entries) { entries[id]?.let { pixelsOf(id, it) } }

    /** ⭐ [e]'s picture, read back first when it is parked. ⚠ Under the lock. A damaged file is an evicted entry. */
    private fun pixelsOf(id: String, e: Entry): Bitmap? {
        e.bitmap?.let { return it }
        val back = e.parked?.read()
        // ⚠ Kept when only the memory for it was missing: the next one that asks may get it.
        if (back == null && e.parked?.lost == false) return null
        e.parked?.delete()
        e.parked = null
        if (back == null) {
            entries.remove(id)
            held -= e.bytes
            e.forget()
            return null
        }
        e.bitmap = back
        held += back.allocationByteCount.toLong()
        return back
    }

    /**
     * ⭐⭐ Every picture to a file while the app is out of sight ([AwayPictures]): the ids stay, [contains] stays true, and [get]
     * and [png] read back what was there. ⚠ Blocking; stops between two pictures once [still] says no. ⚠ The lock is not
     * held while a file is written, so a picture that was replaced or removed meanwhile only loses its file.
     */
    internal fun park(still: () -> Boolean) {
        for ((id, e) in synchronized(entries) { entries.entries.map { it.key to it.value } }) {
            if (!still()) return
            val (pixels, bytes) = synchronized(entries) { e.bitmap to e.png }
            val file = pixels?.let { AwayPictures.park(it) }
            val pngFile = bytes?.let { AwayPictures.park(it) }
            val current = synchronized(entries) {
                // ⚠ Not `entries[id]`: a read moves the entry in the order the pictures are dropped by.
                val ours = still() && entries.entries.any { it.key == id && it.value === e }
                if (ours) {
                    held -= e.bytes
                    if (file != null && e.bitmap === pixels) { e.bitmap = null; e.parked = file }
                    if (pngFile != null && e.png === bytes) { e.png = null; e.parkedPng = pngFile }
                    held += e.bytes
                }
                ours
            }
            if (!current) { file?.delete(); pngFile?.delete() }
        }
    }

    /** ⭐ Forgets every picture not in [keep]. */
    fun retain(keep: Set<String>) = synchronized(entries) {
        for (id in entries.keys.filter { it !in keep }) entries.remove(id)?.let { held -= it.bytes; it.forget() }
    }

    /** ⭐ Forget [id]: its pixels are on disk ([LookCache]) and not on screen. */
    fun remove(id: String) { synchronized(entries) { entries.remove(id)?.let { held -= it.bytes; it.forget() } } }

    /**
     * ⭐ Drops the least recently used entries not in [keep] until the store holds at most
     * [budgetBytes]; returns how many went. The count bound alone let a dozen 4096 px upscales
     * (64 MB each, plus their PNG) stay in the app across runs.
     *
     * ⚠⚠ BETWEEN runs only, never from [put]: a step whose input was dropped mid-run fails, or
     * returns that input unchanged and skips its work. At a Run's start the executor prunes its
     * cache against this store, so a node whose picture went simply runs again.
     */
    fun trimTo(budgetBytes: Long, keep: Set<String>): Int = synchronized(entries) {
        var dropped = 0
        val it = entries.entries.iterator()
        while (held > budgetBytes && it.hasNext()) {
            val (id, e) = it.next()
            // ⚠ A parked picture gives no memory back: dropping it would only lose it.
            if (id in keep || e.bytes == 0L) continue
            held -= e.bytes
            e.forget()
            it.remove()
            dropped++
        }
        dropped
    }

    operator fun contains(id: String): Boolean = synchronized(entries) { entries.containsKey(id) }

    /**
     * The PNG bytes, encoded on first ask and then remembered.
     *
     * ⚠ Lazy because most images never need to be bytes: an intermediate in a
     * graph is decoded, resized and consumed without anything ever asking for a
     * file. Encoding every one eagerly would add ~20 ms per node for nothing.
     */
    fun png(id: String): ByteArray? = synchronized(entries) {
        val e = entries[id] ?: return null
        e.png?.let { return it }
        e.parkedPng?.let { f ->
            e.parkedPng = null
            val back = if (f.whole()) runCatching { f.file.readBytes() }.getOrNull() else null
            f.delete()
            if (back != null) return back.also { e.png = it; held += it.size }
        }
        val pixels = pixelsOf(id, e) ?: return null
        val out = ByteArrayOutputStream(64 * 1024)
        pixels.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray().also { e.png = it; held += it.size }
    }

    fun clear() = synchronized(entries) { entries.values.forEach { it.forget() }; entries.clear(); held = 0L }

    /**
     * PNG (or JPEG, or whatever BitmapFactory knows) bytes to a bitmap.
     *
     * ⚠ Here rather than at each call site so that "what config do decoded
     * images have" has one answer. [hashPixels] depends on it: a HARDWARE
     * bitmap cannot be hashed at all, so the day someone adds
     * `inPreferredConfig` for speed, this is the place the consequence is
     * written down.
     */
    /**
     * @param maxEdge when > 0, the longest edge the result may have. ⚠⚠ A
     *   MEMORY limit, not a quality one, and it is applied with `inSampleSize`
     *   so the full-size bitmap is never allocated in the first place: a 12 MP
     *   photo is ~48 MB as ARGB_8888, this store holds a dozen images, and
     *   [hashPixels] copies the whole buffer to content-address it. ⚠ Powers of
     *   two only, which is all `inSampleSize` honours, so the result is at most
     *   [maxEdge] and never less than half of it.
     */
    fun decode(bytes: ByteArray, maxEdge: Int = 0): Bitmap? {
        if (maxEdge <= 0) {
            return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { upright(it, bytes) }
        }
        val probe = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, probe)
        var sample = 1
        // ⚠ Compares the LONG edge, so a panorama is sampled by the dimension
        // that would actually blow the budget.
        while (maxOf(probe.outWidth, probe.outHeight) / sample > maxEdge) sample *= 2
        return android.graphics.BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            android.graphics.BitmapFactory.Options().apply { inSampleSize = sample },
        )?.let { upright(it, bytes) }
    }

    /**
     * ⭐⭐ The picture the right way up — its EXIF orientation applied.
     *
     * ⚠⚠ A camera writes the sensor's pixels as they came off it and a TAG saying
     * "turn this 90° to view it"; every gallery honours the tag, and
     * `BitmapFactory` does not. So a portrait photo loaded sideways here while
     * looking upright everywhere else (seen on the phone 2026-09-17). ⚠ Neither
     * DreamUI nor local-dream handles it, so there was nothing to copy.
     * ⚠ No tag (every PNG the backend returns) costs one header parse and
     * returns the bitmap untouched.
     */
    private fun upright(bmp: Bitmap, bytes: ByteArray): Bitmap {
        val orientation = try {
            android.media.ExifInterface(java.io.ByteArrayInputStream(bytes))
                .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
        } catch (e: Exception) {
            return bmp
        }
        val m = android.graphics.Matrix()
        when (orientation) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            android.media.ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            android.media.ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return bmp
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }

    companion object {
        /**
         * ⭐ The picture in [file] for the chat, the right way up ([upright]) and under 2048 px on its long side. Null when it is no picture.
         * ⚠ `BitmapFactory` alone showed a camera's portrait photo lying on its side, and it was described lying down.
         */
        fun forChat(file: java.io.File): Bitmap? = runCatching { ImageStore().decode(file.readBytes(), 2047) }.getOrNull()

        /** ⭐ The whole size of the picture in [file] as it is SEEN, its turn mark counted ([upright]); null when it is no picture. */
        fun sizeOf(file: java.io.File): Pair<Int, Int>? {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.path, o)
            if (o.outWidth <= 0 || o.outHeight <= 0) return null
            val turn = runCatching {
                file.inputStream().buffered().use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 0) }
            }.getOrDefault(0)
            // ⚠ The four that lie on their side: ROTATE_90, ROTATE_270, TRANSPOSE, TRANSVERSE.
            return if (turn in 5..8) o.outHeight to o.outWidth else o.outWidth to o.outHeight
        }

        /**
         * ⭐ What the store may hold between runs ([trimTo]): 256 MB, or 128 MB on an 8 GB class phone,
         * where the backend's model needs the room. 0 (unknown, the JVM tests) is the larger.
         */
        fun budgetFor(totalRamBytes: Long): Long =
            if (totalRamBytes in 1 until Prefs.RAM_12GB_CLASS_BYTES) 128L shl 20 else 256L shl 20

        /**
         * ⚠ Hashes the PIXELS, not the PNG. Two encoders can produce different
         * bytes for the same image (and Android's own encoder is free to change
         * between releases), which would make the id depend on the compressor
         * rather than on the picture.
         *
         * ⚠⚠ The SHAPE goes in first, and it has to. `copyPixelsToBuffer`
         * writes rows end to end with no geometry, so a 2x8 and an 8x2 solid
         * bitmap produce byte-identical buffers -- and a mask IS a solid
         * bitmap. Without the dimensions the two collide onto one id, the
         * second `put` evicts the first, and a node downstream is handed a
         * correctly-cached image of the wrong shape with nothing raising an
         * error. Found by ImageStoreTest.shapeIsPartOfTheAddress.
         */
        /**
         * ⭐ PNG bytes for a bitmap that is NOT in the store, and must not be.
         *
         * ⚠⚠ The fused sampler makes three or four intermediates per run (the
         * framed photo, the mask, the cut of each). Putting them in the store to
         * get at their bytes would evict every other node's picture from a
         * cache bounded at twelve — the canvas would go blank around whichever
         * node was rendering.
         */
        fun encodePng(bitmap: Bitmap): ByteArray {
            val out = ByteArrayOutputStream(64 * 1024)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            return out.toByteArray()
        }

        fun hashPixels(bitmap: Bitmap): String {
            // ⚠ A HARDWARE-config bitmap has no readable pixels at all and
            // throws here. Nothing in this app makes one today, so this is a
            // guard against a future decode option rather than a live case --
            // and it fails with a sentence rather than an IllegalStateException
            // from deep inside Bitmap.
            require(bitmap.config != Bitmap.Config.HARDWARE) {
                "cannot hash a HARDWARE bitmap: its pixels are not readable"
            }
            val buf = ByteBuffer.allocate(bitmap.byteCount)
            bitmap.copyPixelsToBuffer(buf)
            val md = MessageDigest.getInstance("SHA-256")
            // ⚠ The config too: the same picture at RGB_565 and ARGB_8888 has
            // different pixels *and* a different byteCount, so it is already a
            // different address -- but naming it here says that is deliberate.
            md.update("${bitmap.width}x${bitmap.height}:${bitmap.config}\u001F".toByteArray())
            val d = md.digest(buf.array())
            return d.joinToString("") { "%02x".format(it) }.take(16)
        }
    }
}
