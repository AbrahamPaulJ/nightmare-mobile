package com.abrah.nightmare

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.abrah.nightmare.segment.IdleRelease
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * ⭐⭐ The NSFW output filter (`docs/ALPHA.md` §3): every picture and clip a node makes is scored before the canvas
 * shows it, the cache keeps it or Results saves it, and one over [THRESHOLD] fails its node instead.
 *
 * OpenNSFW2 (bhky, MIT; Yahoo open_nsfw, BSD-2), the model Local Dream's `filter` build runs, rebuilt from its
 * Keras weights and hosted as ONNX on our Hugging Face (`AbrahamPJ/nightmare-nsfw-filter`, the README and
 * `port.py` name the export; it matches the Keras original within 0.0011). ONNX Runtime on the CPU, already linked.
 *
 * ⚠ Preprocessing is OpenNSFW2's "YAHOO" one, the one its weights were checked with: 256² resize, JPEG round
 * trip, 224² centre crop, BGR minus (104, 117, 123). ⚠ Local Dream's backend feeds RGB, not BGR, to an MNN copy;
 * measured on the PC (2026-11-29) that shifts the score by up to 0.1, so LD's numbers are not ours to the digit.
 *
 * ⭐ Shaped like [com.abrah.nightmare.detail.PartDetector]: a Tools download with a revision stamp, a size-checked
 * file, the session released when idle.
 */
object ContentFilter {

    private const val TAG = "ContentFilter"

    const val ID = "nsfwfilter"
    const val LABEL = "Content filter (OpenNSFW2)"

    /** ⚠ Bumped whenever the FILE changes ([com.abrah.nightmare.pose.PoseDetector.REVISION]'s rule). */
    const val REVISION = 1

    /** ⚠ Pinned to the upload's commit: a later push to `main` cannot change what an installed app fetches. */
    private const val URL =
        "https://huggingface.co/AbrahamPJ/nightmare-nsfw-filter/resolve/43bb6b5b39547e3a34939268d808321dfbeb6cbc/opennsfw2.onnx"
    private const val FILE = "opennsfw2.onnx"
    const val BYTES = 12_200_336L

    /** ⭐ Local Dream's line: over it, the picture is not shown. */
    const val THRESHOLD = 0.5f

    /** ⭐ Frames scored per clip, spread over its length, besides its poster. */
    const val VIDEO_FRAMES = 8

    fun dir(context: Context): File = File(BackendProcess.modelsDir(context), ID)

    private fun file(context: Context) = File(dir(context), FILE)

    private fun stamp(context: Context) = File(dir(context), ".rev")

    private fun installedRevision(context: Context): Int =
        runCatching { stamp(context).readText().trim().toInt() }.getOrDefault(0)

    /** Present AND current. */
    fun isInstalled(context: Context): Boolean =
        file(context).length() == BYTES && installedRevision(context) >= REVISION

    fun bytesOnDisk(context: Context): Long = dir(context).listFiles()?.sumOf { it.length() } ?: 0L

    /** ⭐ The cheap answer for a row. Refreshed by [install], [delete] and app start. */
    @Volatile
    var installed: Boolean = false
        private set

    fun refresh(context: Context) {
        installed = isInstalled(context)
    }

    /** ⚠ Blocking — off the main thread. */
    fun install(
        context: Context,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean = { false },
    ) {
        val dir = dir(context).apply { mkdirs() }
        val target = file(context)
        if (target.length() != BYTES) {
            val tmp = File(dir, "$FILE.part")
            UpscalerCatalog.download(URL, tmp, BYTES, { p -> onProgress(ModelInstaller.Progress(p.phase, p.done, BYTES)) }, isCancelled)
            if (tmp.length() != BYTES) {
                val got = tmp.length()
                tmp.delete()
                throw IOException("$LABEL: downloaded $got bytes, expected $BYTES")
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
        stamp(context).writeText(REVISION.toString())
        refresh(context)
        Log.i(TAG, "installed $LABEL revision $REVISION (${bytesOnDisk(context)} bytes)")
    }

    fun delete(context: Context) {
        close()
        dir(context).deleteRecursively()
        refresh(context)
    }

    // ---- what the executor calls ----------------------------------------------

    /**
     * ⭐⭐ Why [v] may not be shown, or null when it may. Null at once when the filter is off ([Prefs.contentFilter])
     * or [v] is not a picture or a clip.
     *
     * ⚠ Throws [NeedsDownload] when the filter is ON and its model is missing: a filter that is on must never
     * wave a picture through because it could not look (the run fails with the download offer instead).
     */
    fun screen(context: Context, images: ImageStore, v: Value): String? {
        if (!Prefs.contentFilter) return null
        if (v !is Value.Image && v !is Value.Video) return null
        if (!isInstalled(context)) {
            throw NeedsDownload(NeedsDownload.FILTER, "the content filter is on and needs its model ($LABEL)")
        }
        // ⚠⚠ CHECK-D: no score is NOT "may be shown". It read so in three places, against the rule above: the
        // session that would not open (an out of memory mid-render included), a picture no longer in the 12-entry
        // store, and a clip whose frames could not be read (scored 0, and that 0 cached). Unknown is not shown.
        val score = when (v) {
            is Value.Image -> scoreId(context, images, v.id)
            is Value.Video -> scoreClip(context, images, v)
            else -> null
        } ?: return COULD_NOT_CHECK
        return if (score > THRESHOLD) "the content filter hid this result (score %.2f)".format(score) else null
    }

    /** ⭐ Scores by content address ([ImageStore]'s ids), so a picture the cache serves again is not scored twice. */
    private val scores = object : LinkedHashMap<String, Float>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>?) = size > 128
    }

    /** ⚠ What [screen] answers when it could not look: the result is not shown, and nothing is cached as clean. */
    internal const val COULD_NOT_CHECK = "the content filter could not check this result, so it is not shown"

    /** ⚠ Tests only: the model ([score]) and the clip reader ([readFrames]). */
    internal var scoreFn: (Context, Bitmap) -> Float? = { c, b -> score(c, b) }
    internal var clipFrames: (String, (Bitmap) -> Boolean) -> Boolean = { path, each -> readFrames(path, each) }

    /** ⚠ Tests only. */
    internal fun cachedScore(key: String): Float? = synchronized(scores) { scores[key] }
    internal fun forgetScores() = synchronized(scores) { scores.clear() }

    private fun scoreId(context: Context, images: ImageStore, id: String): Float? {
        synchronized(scores) { scores[id] }?.let { return it }
        val bmp = images.get(id) ?: return null
        val s = scoreFn(context, bmp) ?: return null
        synchronized(scores) { scores[id] = s }
        return s
    }

    /** ⭐ The highest of the poster and [VIDEO_FRAMES] frames: one frame over is enough to hide the clip. */
    private fun scoreClip(context: Context, images: ImageStore, v: Value.Video): Float? {
        synchronized(scores) { scores[v.path] }?.let { return it }
        // ⚠ The poster is one more look, not THE look: gone from the store, the frames still decide.
        var best = scoreId(context, images, v.posterId) ?: 0f
        if (best <= THRESHOLD) {
            var looked = 0
            var blind = false
            val read = clipFrames(v.path) { f ->
                val s = scoreFn(context, f)
                if (s == null) blind = true else { looked++; best = maxOf(best, s) }
                s != null && best <= THRESHOLD
            }
            // ⚠⚠ CHECK-D: a clip nobody could look at has no score. It was 0, cached by path: shown, for good.
            // One frame over the line still hides it, whatever else failed.
            if (best <= THRESHOLD && (!read || blind || looked == 0)) return null
        }
        synchronized(scores) { scores[v.path] = best }
        return best
    }

    /**
     * [each] for up to [VIDEO_FRAMES] frames spread over the clip, until it answers false. False when the clip could
     * not be opened or read.
     */
    private fun readFrames(path: String, each: (Bitmap) -> Boolean): Boolean {
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(path)
            val us = (r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000L
            for (i in 0 until VIDEO_FRAMES) {
                val t = if (VIDEO_FRAMES == 1) 0L else us * i / (VIDEO_FRAMES - 1)
                val f = r.getFrameAtTime(t, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: continue
                val more = try { each(f) } finally { f.recycle() }
                if (!more) break
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "could not read frames of $path", e)
            false
        } finally {
            runCatching { r.release() }
        }
    }

    // ---- the session ------------------------------------------------------------

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null

    @Synchronized
    private fun session(context: Context): OrtSession? {
        session?.let { return it }
        if (!isInstalled(context)) return null
        return try {
            val e = env ?: OrtEnvironment.getEnvironment(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR, "nightmare-filter")
                .also { env = it }
            e.createSession(
                file(context).absolutePath,
                OrtSession.SessionOptions().apply { setIntraOpNumThreads(THREADS) },
            ).also { session = it }
        } catch (t: Throwable) {
            Log.e(TAG, "failed to open $FILE", t)
            null
        }
    }

    @Synchronized
    private fun releaseModel() {
        if (session == null) return
        runCatching { session?.close() }
        session = null
        Log.i(TAG, "session released (idle or low memory)")
    }

    private val idle = IdleRelease(IdleRelease.IDLE_MS) { releaseModel() }

    /** ⭐ Let the session go now if nothing is using it — low memory. */
    fun trim() = idle.releaseNow()

    /** ⚠ Never under a read in progress ([IdleRelease]): a Delete while another app's render was being checked closed the model it was reading with. */
    fun close() = idle.releaseNow()

    /** ⭐ The NSFW probability of [image], 0..1; null when the model is not installed or failed to open. ⚠ Blocking. */
    fun score(context: Context, image: Bitmap): Float? {
        idle.begin()
        try {
            val s = session(context) ?: return null
            val t0 = System.nanoTime()
            val input = preprocess(image)
            val p = OnnxTensor.createTensor(env, input, longArrayOf(1, 3, CROP.toLong(), CROP.toLong())).use { t ->
                s.run(mapOf(s.inputNames.first() to t)).use { r ->
                    val out = r.get(0) as OnnxTensor
                    FloatArray(out.floatBuffer.remaining()).also { out.floatBuffer.get(it) }
                }
            }
            Log.i(TAG, "score %.3f (%dx%d) in %d ms".format(p[1], image.width, image.height, (System.nanoTime() - t0) / 1_000_000))
            return p[1]
        } finally {
            idle.end()
        }
    }

    /** The YAHOO preprocessing: 256² bilinear, JPEG round trip, centre 224², BGR minus the mean, NCHW. */
    private fun preprocess(image: Bitmap): FloatBuffer {
        val src = if (image.config == Bitmap.Config.HARDWARE) image.copy(Bitmap.Config.ARGB_8888, false) else image
        val resized = downscale(src, RESIZE)
        val jpeg = ByteArrayOutputStream(32 * 1024).also { resized.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()
        if (resized !== src) resized.recycle()
        if (src !== image) src.recycle()
        val decoded = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        val px = IntArray(RESIZE * RESIZE)
        decoded.getPixels(px, 0, RESIZE, 0, 0, RESIZE, RESIZE)
        decoded.recycle()
        return toInput(px)
    }

    /**
     * ⚠ Halved first while still twice the target: one bilinear step from 1024 to 256 reads 4 of every 16 pixels
     * and aliases, where PIL's BILINEAR (what the weights were checked with) averages them all.
     */
    private fun downscale(image: Bitmap, size: Int): Bitmap {
        var cur = image
        while (cur.width >= 2 * size && cur.height >= 2 * size) {
            val next = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
            if (cur !== image) cur.recycle()
            cur = next
        }
        val out = Bitmap.createScaledBitmap(cur, size, size, true)
        if (cur !== image && cur !== out) cur.recycle()
        return out
    }

    /** ⚠ Pure: [px] is [RESIZE]² ARGB; the centre [CROP]² as BGR minus the VGG mean, channel-major. */
    internal fun toInput(px: IntArray): FloatBuffer {
        val n = CROP * CROP
        val off = (RESIZE - CROP) / 2
        val buf = ByteBuffer.allocateDirect(4 * 3 * n).order(ByteOrder.nativeOrder()).asFloatBuffer()
        // B, G, R planes: the shift of each channel in ARGB, and its mean.
        for ((shift, mean) in listOf(0 to 104f, 8 to 117f, 16 to 123f)) {
            for (y in 0 until CROP) for (x in 0 until CROP) {
                buf.put(((px[(y + off) * RESIZE + x + off] ushr shift) and 0xFF) - mean)
            }
        }
        buf.rewind()
        return buf
    }

    const val RESIZE = 256
    const val CROP = 224

    /** ⚠ PIL's default, which OpenNSFW2's preprocessing uses; Local Dream's backend uses 95. */
    private const val JPEG_QUALITY = 75

    /** [com.abrah.nightmare.pose.PoseModel.THREADS]'s reasoning: four, not ORT's pick. */
    private const val THREADS = 4
}
