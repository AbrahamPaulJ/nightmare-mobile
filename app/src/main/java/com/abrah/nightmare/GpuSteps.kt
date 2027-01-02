package com.abrah.nightmare

import android.content.Context
import android.util.Log
import com.abrah.nightmare.music.MusicEngine
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

/**
 * ⭐⭐ Anima Turbo on the GPU of a phone without a Snapdragon (Mali, Xclipse, PowerVR), by a program of our own on Google's ML Drift
 * (Apache-2.0): `docs/GPU-ROUTES.md` §9. The engine's own OpenCL takes an Adreno alone ([DitGpu.offSnapdragon]).
 *
 * The engine keeps the text encoder, the sampler, the previews and the decoder, all on the processor; each step goes to `gpu_steps`
 * (engine `dit/350`, `dit/351`). Its weights are a file of its own ([ROWS], 8 bit, made here from the makers' public file), so the engine's
 * model file is a stub: the list of the layers, no numbers, but for the text's own layers ([Stub]). The stub names the [ROWS] it was made
 * with, and the engine refuses another.
 *
 * ⚠ Before anything large is downloaded the program is tried ([test]): made-up numbers with a known answer. Wrong ones close the model here.
 * ⚠ Text to picture alone: no LoRA, no reference, no ControlNet. The engine ends such a request with an error, the app does not offer it ([takes]).
 */
object GpuSteps {

    private const val TAG = "GpuSteps"

    /** ⚠ True ONLY once the pinned engine has `dit/350` and `dit/351` and [PACK] is hosted: an older engine would compute the stub's zeros. */
    @Volatile
    internal var ready: Boolean = false

    /** The program and the converter, one archive ([MusicEngine.Pack]: size and sha256 of each, never replaced). */
    private const val STEPS = "gpu_steps"
    private const val ROUND = "neutral"
    internal val PACK = MusicEngine.Pack(
        "GPU program", "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/gpu-steps-1/gpu-steps-1.zip", 1_384_486L,
        "b681803c1ee12c20d80ccf78ef991ce7fa71cd8226b6e45e8be68b9c36f12c10",
        listOf(
            Triple(STEPS, 2_942_712L, "b4089adfeb6044e6f82dc748197bea56d3e35d32ac8c09ceb014620a6d245e30"),
            Triple(ROUND, 153_392L, "f465002c25682fc4e1325706d11b2f6e6bd2845ca50ee4cce3f5dc2b4667d447"),
        ),
        "gpu-steps-1", "gpu-steps", ".gpu-steps", { it },
    )

    /** Both have the same 685 layers in the same places. ⚠ Not the 2.9B (40 blocks), nor an import: the program knows 28 blocks, and only these two were drawn. */
    val IDS = setOf("anima_turbo_1_1", "anima_turbo_1_2b")

    /** ⭐ The weights the program computes with, beside the stub. */
    const val ROWS = "gpu-rows.safetensors"
    internal const val ROWS_BYTES = 1_980_305_112L
    /** What the program makes of them for this chip and driver, at the first picture; made again when one of them changes. */
    private const val STORE = "gpu-ready.bin"
    private const val KERNELS = "gpu-kernels.bin"
    internal const val STORE_BYTES = 1_945_539_426L

    /** What a picture at 512x512 needs free when it starts (an 8 GB phone, 2027-01-02: 2.65 GB was enough, 1.3 GB stayed). */
    internal const val MIN_FREE_RAM = 2_650_000_000L

    /** ⚠ A test's answer, and `nightmare-gpu-steps.txt` on a phone of ours: a Snapdragon takes the route too. */
    @Volatile
    internal var forced: Boolean = false

    /** ⭐ Whether [spec] is drawn this way here. Asked BEFORE [DitGpu], whose route means the processor on such a phone. */
    fun wants(spec: ModelSpec?, caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean =
        ready && !BuildConfig.PLAY && spec != null && spec.id in IDS && (forced || DitGpu.offSnapdragon(caps)) && !spec.coresTooOld && !verdict.refuses

    // ---- the test ----

    /** What [test] found. [way] 1: the chip's own 8-bit kernels; 2: without them. ⚠ [DRIVER] and [FAILED] refuse nothing for good: it may have been memory or time, so the next download asks again. */
    enum class Verdict(val way: Int = 0, val refuses: Boolean = false) {
        UNKNOWN, FAST(way = 1), PLAIN(way = 2), WRONG(refuses = true), SMALL(refuses = true), DRIVER, FAILED;

        val right: Boolean get() = way > 0
    }

    @Volatile
    var verdict: Verdict = Verdict.UNKNOWN
        private set

    internal fun verdictForTest(v: Verdict) { verdict = v }

    private const val PREFS = "gpu_steps"

    /** A new system brings a new driver, and a new program another calculation: both are tried afresh. */
    private fun key(): String = android.os.Build.FINGERPRINT + "|" + PACK.url.substringAfterLast('/')

    /** For [converter], which a download calls without one. */
    @Volatile
    private var app: Context? = null

    fun load(context: Context) {
        app = context.applicationContext ?: context
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        verdict = p.getString("verdict", null)?.takeIf { p.getString("key", "") == key() }
            ?.let { v -> Verdict.entries.firstOrNull { it.name == v } } ?: Verdict.UNKNOWN
        forced = BackendProcess.readDiagnosticFile(context, "nightmare-gpu-steps.txt")?.trim() == "1"
    }

    /** ⚠ Pure: the program's one line. */
    internal fun read(line: String): Verdict = when (line.trim()) {
        "right way=1" -> Verdict.FAST
        "right way=2" -> Verdict.PLAIN
        "wrong answers" -> Verdict.WRONG
        "wrong small" -> Verdict.SMALL
        // ⚠ No OpenCL for apps on this phone, or a driver that could not build the programs.
        "failed the driver could not be used" -> Verdict.DRIVER
        else -> Verdict.FAILED
    }

    private fun program(context: Context, name: String) = listOf(HexAnima.LINKER, PACK.file(context, name).absolutePath)
    private fun work(context: Context) = File(context.cacheDir, "gpu-steps").apply { mkdirs() }
    private const val LIBS = "/system/lib64:/vendor/lib64:/vendor/lib64/egl"

    /**
     * ⭐ The program on this phone, and its answer once: before the download, and at a launch after a system update. ⚠ Blocking, up to some
     * minutes: a driver builds its programs the first time. Its log goes along with an error report ([logs]).
     */
    fun prepare(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean) {
        MusicEngine.install(context, PACK, onProgress, isCancelled)
        // ⚠ Without it the engine's full decoder works, slower: no reason to stop.
        try { DitGpu.installInt8Tae(context, onProgress, isCancelled) } catch (e: ModelInstaller.Cancelled) { throw e } catch (e: IOException) { Log.w(TAG, "the small decoder: ${e.message}") }
        if (verdict.right) return
        onProgress(ModelInstaller.Progress(TESTING, 0, 0))
        val log = File(work(context), "gpu_test.log")
        val out = run(program(context, STEPS) + listOf("test", "type=int8"), work(context), log, TEST_SECONDS, isCancelled)
        val line = out.lastOrNull().orEmpty()
        val v = read(line)
        Log.i(TAG, "the GPU's test: $line")
        if (v.right || v.refuses) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("key", key()).putString("verdict", v.name).apply()
        verdict = v
        if (!v.right) throw IOException(context.getString(whyNot(v)))
    }

    internal const val TESTING = "testing the GPU"
    /** Two ways, each with its own 180 s in the program. */
    private const val TEST_SECONDS = 400L

    /** ⭐ Why the model is not drawn here, for the card and the refused download. */
    fun whyNot(v: Verdict = verdict): Int = when (v) {
        Verdict.DRIVER -> R.string.gpu_steps_driver
        Verdict.FAILED -> R.string.gpu_steps_failed
        else -> R.string.gpu_steps_wrong
    }

    /** ⭐ A phone that would have had it, and whose GPU gave wrong answers: the card says that, not "needs a Snapdragon". */
    fun refused(spec: ModelSpec, caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean =
        ready && !BuildConfig.PLAY && spec.id in IDS && DitGpu.offSnapdragon(caps) && verdict.refuses

    // ---- the model's files ----

    /** The makers' file to the stub, with [ROWS] beside it. ⚠ [ROWS] is in place first: a stub without them would count as an installed model. */
    private val converter = Converter { src, dst, onProgress, isCancelled ->
        val ctx = app ?: throw IOException("the app is not ready")
        val rows = File(dst.parentFile, ROWS)
        listOf(rows, File(rows.path + ".part"), File(rows.parentFile, STORE), File(rows.parentFile, KERNELS)).forEach { it.delete() }
        val log = File(work(ctx), "gpu_round.log")
        run(program(ctx, ROUND) + listOf(src.absolutePath, rows.absolutePath), work(ctx), log, ROUND_SECONDS, isCancelled) {
            onProgress(maxOf(rows.length(), File(rows.path + ".part").length()).coerceAtMost(ROWS_BYTES), ROWS_BYTES)
        }
        if (sizeOf(rows) != ROWS_BYTES) throw IOException("the model could not be made smaller: ${log.takeIf { it.isFile }?.readLines()?.lastOrNull { it.isNotBlank() } ?: "no word"}")
        Stub.write(src, dst, rows).also {
            // ⚠ The backend takes this one first (an import's, or another route's): the program would be asked for weights it has not.
            File(dst.parentFile, CustomModels.DIT_GGUF).delete()
        }
    }

    /** ⚠ Opened, not `length()`: right after the write that read 0 on Android 17 ([ModelInstaller]). */
    private fun sizeOf(f: File): Long = runCatching { RandomAccessFile(f, "r").use { it.length() } }.getOrDefault(-1L)

    /** 1 min 36 s for Klein's 4 GB on a phone of 2021. */
    private const val ROUND_SECONDS = 1200L

    /** ⭐ The layers' list with an empty body: it takes the storage of the text's layers alone, whatever its length says. */
    internal object Stub {
        /** The list, padded to this, so that the file's length is known beforehand. */
        const val HEAD = 98_304
        const val BYTES = HEAD + 4_182_137_856L + 4L
        private const val ROOT = "model.diffusion_model."

        /** ⚠ As `WeightsFile::Mark` in the program (`weights_file.h`): its length, and a sum over 256 places of it and its head. */
        fun mark(rows: File): String = RandomAccessFile(rows, "r").use { f ->
            val size = f.length()
            val head = ByteArray(8).also { f.readFully(it) }
            val base = 8 + ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).long
            val b = ByteArray(4096)
            var h = 1469598103934665603uL
            for (i in 0..256) {
                f.seek(if (i == 256) 0L else base + (size - base) / 256 * i)
                var n = 0
                while (n < b.size) { val r = f.read(b, n, b.size - n); if (r < 0) break; n += r }
                for (k in 0 until n) h = (h xor b[k].toUByte().toULong()) * 1099511628211uL
            }
            "$size-$h"
        }

        /** Returns the length of [dst]. */
        fun write(src: File, dst: File, rows: File): Long = RandomAccessFile(src, "r").use { from ->
            val n = ByteArray(8).also { from.readFully(it) }.let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).long }
            if (n !in 2L..HEAD.toLong()) throw IOException("not the model this was made for: its list is $n bytes long")
            val json = JSONObject(String(ByteArray(n.toInt()).also { from.readFully(it) }, Charsets.UTF_8))
            val kept = mutableListOf<LongRange>()
            var end = 0L
            for (k in json.keys()) {
                val at = json.getJSONObject(k).optJSONArray("data_offsets") ?: continue
                end = maxOf(end, at.getLong(1))
                if ("llm_adapter" in k) kept += at.getLong(0) until at.getLong(1)
            }
            if (kept.isEmpty() || !json.has(ROOT + "blocks.0.self_attn.q_proj.weight")) throw IOException("not Anima's own file")
            json.put(ROOT + "nm_stub." + mark(rows), JSONObject("""{"dtype":"F32","shape":[1],"data_offsets":[$end,${end + 4}]}"""))
            val head = json.toString().toByteArray(Charsets.UTF_8)
            if (head.size > HEAD - 8) throw IOException("the model's list is ${head.size} bytes long")
            dst.delete()
            RandomAccessFile(dst, "rw").use { to ->
                to.setLength(HEAD + end + 4)
                to.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(HEAD - 8L).array())
                to.write(head + ByteArray(HEAD - 8 - head.size) { ' '.code.toByte() })
                val b = ByteArray(1 shl 20)
                for (r in kept) {
                    from.seek(8 + n + r.first)
                    to.seek(HEAD + r.first)
                    var left = r.last + 1 - r.first
                    while (left > 0) {
                        val got = from.read(b, 0, minOf(left, b.size.toLong()).toInt())
                        if (got < 0) throw IOException("the model's file ends early")
                        to.write(b, 0, got)
                        left -= got
                    }
                }
                to.fd.sync()
            }
            HEAD + end + 4
        }
    }

    /** ⭐ The model's files here: the download and the stub made of it in place of the processor's file, everything else its own. */
    private fun files(own: List<RemoteFile>): List<RemoteFile> = own.map { f ->
        if (f.name != CustomModels.DIT_GGUF) f else RemoteFile(f.url, ModelSpec.DIT_WEIGHTS, Stub.BYTES, sourceBytes = f.sourceBytes, convert = converter)
    }

    private val builds = java.util.concurrent.ConcurrentHashMap<String, Build>()

    /** ⭐ What this phone downloads of [spec]: 8 GB phones and up. */
    fun build(spec: ModelSpec): Build = builds.getOrPut(spec.id) {
        files(spec.files).let { l -> spec.builds.first().copy(bytes = l.sumOf { it.bytes }, files = l, minRamBytes = ModelCatalog.SMALL_RAM) }
    }

    /** ⭐ What a launch brings into the memory of the engine: the encoder, the decoder and the text's layers, not the files' lengths. */
    fun loadedBytes(spec: ModelSpec): Long = build(spec).files.filter { it.name != ModelSpec.DIT_WEIGHTS }.sumOf { it.bytes } + TEXT_LAYERS
    private const val TEXT_LAYERS = 269_327_360L

    /** ⭐ What a launch lacks that [ModelSpec.missing] cannot see, or null. */
    fun lacks(model: File): String? = ROWS.takeIf { sizeOf(File(model, ROWS)) != ROWS_BYTES }

    // ---- the launch ----

    /** ⚠ For one step; the program's own limit is 180. The first step loads the model and builds the chip's programs: 33 s on a phone of 2021, at 512. */
    private const val STEP_SECONDS = 840

    /** ⭐ The engine's settings for the route (`dit/350`). The small decoder comes with it where it is on the phone ([prepare]). */
    fun env(context: Context, spec: ModelSpec, model: File): Map<String, String> = buildMap {
        val rows = File(model, ROWS).absolutePath
        put("NM_GPU_STEPS", PACK.file(context, STEPS).absolutePath)
        put("NM_GPU_LINKER", HexAnima.LINKER)
        put("NM_GPU_LD", LIBS)
        put("NM_GPU_WORK", work(context).absolutePath)
        put("NM_GPU_TIMEOUT", (STEP_SECONDS + 60).toString())
        put(
            "NM_GPU_ARGS",
            listOfNotNull(
                "model=$rows", "type=int8", "lift=1", "sum32=1", "sum=0.0625", "parts=2", "floor=1024", "seconds=$STEP_SECONDS",
                "store=${File(model, STORE).absolutePath}", "kernels=${File(model, KERNELS).absolutePath}",
                "i8conv=0".takeIf { verdict == Verdict.PLAIN },
            ).joinToString("|"),
        )
        put("NM_DIT_BACKEND", BlankDiagnosis.CPU_ALL)
        put("NM_DIT_THREADS", DitGpu.threads().toString())
        DitGpu.int8TinyDecoder(context, spec)?.let { put("NM_DIT_TAESD", it) }
    }

    /** The program's logs for the error report and the full log: the test, the rounding, the last launch. ⚠ Chip, driver, memory and times, no words of a prompt. */
    fun logs(context: Context, lines: Int = 60): List<String> =
        File(context.cacheDir, "gpu-steps").listFiles().orEmpty().filter { it.name.endsWith(".log") }.sortedBy { it.name }.flatMap { f ->
            runCatching { f.readLines().takeLast(lines).map { "[${f.name}] $it" } }.getOrDefault(emptyList())
        }

    /** One of the two programs to its end: its lines, with everything else it says in [log]. */
    private fun run(cmd: List<String>, dir: File, log: File, seconds: Long, isCancelled: () -> Boolean, tick: () -> Unit = {}): List<String> {
        val out = File(dir, log.name + ".out")
        val p = ProcessBuilder(cmd).directory(dir).redirectOutput(out).redirectError(log).apply { environment()["LD_LIBRARY_PATH"] = LIBS }.start()
        try {
            p.outputStream.close()
            val t0 = System.nanoTime()
            while (!p.waitFor(300, TimeUnit.MILLISECONDS)) {
                if (isCancelled()) throw ModelInstaller.Cancelled()
                if (TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - t0) > seconds) throw IOException("${log.name.removeSuffix(".log")}: no answer in ${seconds / 60} minutes")
                tick()
            }
            return out.readLines().filter { it.isNotBlank() }
        } finally {
            p.destroyForcibly()
            out.delete()
        }
    }
}
