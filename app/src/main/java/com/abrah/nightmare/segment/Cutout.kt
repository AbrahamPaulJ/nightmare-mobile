package com.abrah.nightmare.segment

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.util.Log
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.Onnx
import com.abrah.nightmare.UpscalerCatalog
import java.io.File
import java.io.IOException
import java.nio.FloatBuffer

/**
 * ⭐⭐ The quick background remover: BiRefNet-lite (ZhengPeng7, MIT; Studio Ludens' 512² fp32 re-export, MIT, pinned to one
 * commit), one photo in, its subject's matte out, on the CPU through ONNX Runtime. Remove background, the mask editor's Auto
 * and MOSS-Image's character reference ([com.abrah.nightmare.MossSnapRef]) use it; RMBG 3.0 stays for who has it ([rmbgInstead]).
 *
 * ⭐ Why this one: MIT, one 192 MB file, any phone (RMBG 3.0 is a 7 GB DiT that wants a 12 GB phone and about a minute).
 * Checked on the PC 2026-12-05 (`biref_pc.py`): fur, whiskers and a held sign come out clean, at 512² as at 1024²; a
 * branch in front of the subject is cut with it, as a person would expect.
 * ⚠⚠ NOT the 1024² export (onnx-community's): its peak is 6 to 7.2 GB whatever ORT's arena settings, and the S25's
 * memory killer took the app 22 s into the first cut with 4.4 GB free (2026-12-05). 512²: 1.7 GB peak, arena off.
 * ⭐ S25 (8 Elite), screen off: 5.4-8.2 s a photo, of which opening the model is 2-3 s; free memory never under 2.9 GB.
 *
 * ⚠ The input is the photo SQUASHED to 512², the export's fixed shape and its `preprocessor_config.json` (bilinear,
 * 1/255, ImageNet mean and std), as [ParseModel] does. The output is one logit per pixel: a sigmoid gives the matte.
 * ⚠ Opened for one use and closed after it: the graph and its activations hold well over half a gigabyte, which must
 * not sit beside a checkpoint the way the parser's 28 MB can.
 */
object Cutout {

    private const val TAG = "Cutout"

    const val ID = "birefnet"
    const val LABEL = "Background Remover (BiRefNet)"

    /** ⚠ Bumped whenever the FILE changes ([Parser.REVISION]'s rule): a new pinned URL, never the same name over it. */
    const val REVISION = 2

    const val FILE = "birefnet_lite_512.onnx"

    const val URL =
        "https://huggingface.co/studioludens/birefnet-lite-512/resolve/962e67969ec6acec9c19fab76acee4f5e22e990c/onnx/model.onnx"

    /** ⚠ The export's exact size, measured. */
    const val BYTES = 191_877_254L

    /** ⚠ The export's fixed input. */
    const val DIM = 512

    /** ⚠ 4, as [SegmentModel]: letting ORT pick oversubscribes big.LITTLE. */
    private const val THREADS = 4

    private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)

    /** ⚠ Free memory a cut wants while an engine is loaded: its own 1.7 GB peak over MOSS-Image's floor. Under it the engine goes first. */
    const val ROOM = 3_600_000_000L

    fun hasRoom(context: Context): Boolean = android.app.ActivityManager.MemoryInfo().also {
        (context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(it)
    }.availMem >= ROOM

    /** ⭐ RMBG 3.0 does the job instead: it is on the phone and this one is not. With both, the quick one; Use on RMBG 3.0 opens that one. */
    fun rmbgInstead(): Boolean = !installed && com.abrah.nightmare.ModelCatalog.RMBG3 in com.abrah.nightmare.ModelCatalog.installedIds

    fun dir(context: Context): File = File(BackendProcess.modelsDir(context), ID)

    private fun file(context: Context) = File(dir(context), FILE)

    private fun stamp(context: Context) = File(dir(context), ".rev")

    private fun installedRevision(context: Context): Int =
        runCatching { stamp(context).readText().trim().toInt() }.getOrDefault(0)

    /** Present AND current. */
    fun isInstalled(context: Context): Boolean = file(context).isFile && installedRevision(context) >= REVISION

    fun bytesOnDisk(context: Context): Long = dir(context).listFiles()?.sumOf { it.length() } ?: 0L

    /** ⭐ The cheap answer, refreshed by [install], [delete] and app start. */
    @Volatile
    var installed: Boolean = false
        private set

    fun refresh(context: Context) {
        installed = isInstalled(context)
    }

    /** Fetch it. ⚠ Blocking, off the main thread. `.part` then rename, so a cut download never reads as present. */
    fun install(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean = { false }) {
        val dir = dir(context).apply { mkdirs() }
        // ⚠ An older revision's file goes first: a new revision is a new name, never written over the old one.
        dir.listFiles()?.filter { it.name != "$FILE.part" }?.forEach { it.delete() }
        val part = File(dir, "$FILE.part")
        UpscalerCatalog.download(URL, part, BYTES, onProgress, isCancelled)
        if (part.length() != BYTES) {
            val got = part.length()
            part.delete()
            throw IOException("$LABEL: downloaded $got bytes, expected $BYTES from $URL")
        }
        val target = file(context)
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
        stamp(context).writeText(REVISION.toString())
        refresh(context)
        Log.i(TAG, "installed $LABEL revision $REVISION (${bytesOnDisk(context)} bytes)")
    }

    fun delete(context: Context) {
        dir(context).deleteRecursively()
        refresh(context)
    }

    /** ⚠ One cut at a time: two sessions at once would double the memory for nothing. */
    private val lock = Any()

    /**
     * ⭐ [photo]'s matte as a grey picture in [photo]'s shape (white = subject), the form [SubjectMatte.put] and
     * [com.abrah.nightmare.Matte.cut] read. ⚠ Blocking, seconds; never on the main thread. Throws when the model is
     * missing or the graph fails, so the caller can say why.
     */
    fun matte(context: Context, photo: Bitmap): Bitmap = synchronized(lock) {
        if (!isInstalled(context)) throw IOException("$LABEL is not downloaded")
        com.abrah.nightmare.ToolUse.mark(context, ID)
        val t0 = android.os.SystemClock.elapsedRealtime()
        val input = pixels(photo)
        val env = Onnx.env("nightmare-cutout")
        // ⚠ No arena: it kept 2.0 GB at the peak where plain allocation needed 1.7 (PC, 2026-12-05), and nothing reuses it.
        // ⚠ Plain ORT, not XNNPACK: on the S25 XNNPACK ran 4.2-6.3 s where plain ran 3.3-4.9 s (2026-12-05, alternating).
        val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(THREADS); setCPUArenaAllocator(false) }
        val logits = env.createSession(file(context).absolutePath, opts).use { session ->
            val t1 = android.os.SystemClock.elapsedRealtime()
            OnnxTensor.createTensor(env, input, longArrayOf(1, 3, DIM.toLong(), DIM.toLong())).use { t ->
                session.run(mapOf(session.inputNames.first() to t)).use { out ->
                    // ⚠ The LAST output is the full-size prediction (an export may list side outputs before it).
                    val y = out.get(out.size() - 1) as OnnxTensor
                    val shape = y.info.shape
                    check(shape.size == 4 && shape[2] == DIM.toLong() && shape[3] == DIM.toLong()) {
                        "unexpected output ${shape.joinToString("x")}"
                    }
                    val f = y.floatBuffer
                    FloatArray(DIM * DIM) { f.get(it) }
                }
            }.also { Log.i(TAG, "open ${t1 - t0} ms, run ${android.os.SystemClock.elapsedRealtime() - t1} ms") }
        }
        // ⭐ In the photo's shape within a megapixel, as RMBG 3.0's mattes were: [com.abrah.nightmare.Matte.cut] and
        // [SubjectMatte] stretch it onto the photo's own pixels, so a 12 MP photo is never held as a 12 MP grey copy.
        val (w, h) = com.abrah.nightmare.Matte.renderSize(photo.width, photo.height)
        greyOf(logits, w, h)
    }

    /** ⭐ [photo]'s kept matte ([SubjectMatte]), made now when there is none and this model is here; null when neither. ⚠ Blocking, seconds. */
    fun matteFor(context: Context, photo: Bitmap): Bitmap? =
        SubjectMatte.cached(context, photo) ?: if (isInstalled(context)) SubjectMatte.put(context, photo, matte(context, photo)) else null

    /** NCHW float32 of [photo] squashed to [DIM]², normalised as the model was trained. */
    internal fun pixels(photo: Bitmap): FloatBuffer {
        val square = Bitmap.createBitmap(DIM, DIM, Bitmap.Config.ARGB_8888)
        Canvas(square).drawBitmap(photo, null, Rect(0, 0, DIM, DIM), Paint(Paint.FILTER_BITMAP_FLAG))
        val n = DIM * DIM
        val px = IntArray(n)
        square.getPixels(px, 0, DIM, 0, 0, DIM, DIM)
        square.recycle()
        val buf = FloatBuffer.allocate(3 * n)
        for (c in 0 until 3) {
            val shift = 16 - 8 * c
            for (i in 0 until n) buf.put(((px[i] shr shift and 0xFF) / 255f - MEAN[c]) / STD[c])
        }
        buf.rewind()
        return buf
    }

    /** ⭐ The logits through a sigmoid, as a grey picture stretched back to [w]x[h]. */
    internal fun greyOf(logits: FloatArray, w: Int, h: Int): Bitmap {
        val px = IntArray(DIM * DIM) { i ->
            val v = (255f / (1f + kotlin.math.exp(-logits[i]))).toInt().coerceIn(0, 255)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val square = Bitmap.createBitmap(px, DIM, DIM, Bitmap.Config.ARGB_8888)
        if (w == DIM && h == DIM) return square
        return Bitmap.createScaledBitmap(square, w, h, true).also { square.recycle() }
    }
}
