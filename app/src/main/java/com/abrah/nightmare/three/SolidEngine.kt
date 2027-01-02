package com.abrah.nightmare.three

import android.content.Context
import android.util.Log
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.HexAnima
import com.abrah.nightmare.NeedsDownload
import com.abrah.nightmare.Ops
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.R
import com.abrah.nightmare.RunFacts
import com.abrah.nightmare.music.MusicEngine
import com.abrah.nightmare.music.MusicModel
import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.music.SongHold
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** ⭐ A finished 3D object: a GLB in the cache folder, which the caller moves to where Results keeps it. */
data class Solid(val file: File, val triangles: Int, val bytes: Long, val seed: Long, val seconds: Int)

/**
 * ⭐⭐ Image to 3D's program (TRELLIS.2 on ggml, `docs/TRELLIS2.md`), a process of its own as the music engines are ([MusicNode]): a cut-out
 * picture in, a GLB out. Its lines are [SolidLine]'s.
 *
 * ⭐ It asks before it loads each stage's file ("--ask"), and nothing is loaded until the app answers "go": the memory is looked at there, stage by
 * stage, because the stages take 1 to 2.8 GB and the person may have opened something in between.
 */
object SolidEngine {
    private const val TAG = "SolidEngine"
    internal const val PROGRAM = "trellis-cli"
    /** ⭐ The program that colours and paints an object ([ObjectPainter]): small, no model, no NPU. */
    internal const val PAINTER = "painter"

    /**
     * ⭐ The programs with their NPU parts, as the music engines' archives: on a release and on Hugging Face, never replaced (a new one gets the next
     * number). Built by the engine CI's run 53119969589; number 1 was in no public version. ⚠ For cores with the int8 matrix instructions, which every chip of [Trellis.offeredOn] has.
     * ⚠ The next number names this one in `before` and is fetched by [MusicEngine.refresh]: else a phone without network makes no object after the update.
     */
    internal val PACK: MusicEngine.Pack? = MusicEngine.Pack(
        "3D engine", "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/solid-engine-2/solid-engine-2.zip", 4_321_146L,
        "9193846a287abbb85abdd99f1b05e7d7196c69b9eaed31e6905f0d9aef9104ab",
        listOf(
            Triple(PROGRAM, 3_445_320L, "fe5a28a181d385854fff76e997c83a759a26750ede937608f75621eb70765ef0"),
            Triple(PAINTER, 651_384L, "40200f4650f2d4b631b26c16953e221eaf5e6c3336c5bf051efeec6c8f86a952"),
            Triple("libggml-htp-v73.so", 1_061_968L, "71b684aa85b6327e34542dbfeabde6c54ce4da33dbf71743a4448cb63d99cf4b"),
            Triple("libggml-htp-v75.so", 1_150_832L, "c935f2d226887070078dd4b8ec8e511f2c214c839a094a7ccd9f139f327528d7"),
            Triple("libggml-htp-v79.so", 1_183_664L, "ba2562f29748e3cca8e4f24b9882042952464579ba0c5df7409269a302941eb6"),
            Triple("libggml-htp-v81.so", 1_179_600L, "377b9543dc8894cba965a4adc1f7c960fc9c9e5a8f4526ce09be1a4314040a09"),
        ),
        "engine-3d-step 776ca80", "solid-engine", ".solid-engine", { "lib3d_" + it.removePrefix("lib").removeSuffix(".so") + ".so" },
    )

    /** ⚠ What stays free beside a stage: 1 GB, YuE2's ([MusicModel.YUE_FLOOR]). */
    internal const val FLOOR = MusicModel.YUE_FLOOR

    /** ⚠ The biggest stage, measured on the S25 with one object: under it and [FLOOR] a loaded picture model goes first. */
    internal const val MOST = 2_800L shl 20

    /** How long a stage waits for memory the one before it, or a picture model, is still giving back. */
    private const val ROOM_WAIT_MS = 20_000L

    /** ⚠ No line at all, though it says "alive" every 20 s. */
    private const val SILENT_MS = 180_000L

    /** ⚠ Alive, and nothing done: a decoder on the processor is one long piece, a lost NPU job goes on for ever. */
    private const val STUCK_MS = 1_200_000L

    private const val RAM_EVERY_NS = 500_000_000L
    private const val CLOSING_NS = 10_000_000_000L

    private val one = Mutex()

    @Volatile
    var making = false
        private set

    /**
     * ⭐ [picture] (a PNG, cut out: [ObjectCut]) as a 3D object. Throws [CancellationException] on cancel, [NeedsDownload] without the model, else
     * an error in words to show. ⚠ One at a time: a second one waits.
     */
    suspend fun make(context: Context, picture: File, seed: Long, steps: Int = STEPS, triangles: Int = TRIANGLES, views: List<Pair<File, Int>> = emptyList(), onStretch: (Long, Long) -> Unit = { _, _ -> }, onProgress: (Ops.Progress) -> Unit): Solid = one.withLock {
        making = true
        try {
            SongHold.during(context, R.string.notification_making_solid) { withContext(Dispatchers.IO) { makeNow(context, picture, seed, steps, triangles, views, onStretch, onProgress) } }
        } finally { making = false }
    }

    /** ⭐ What the engine takes when it is told nothing, at 512. */
    const val STEPS = 12
    const val STEPS_MAX = 50
    const val TRIANGLES = 150_000

    /** ⚠ Pure: what the program is started with. ⚠ A setting at its start is not written, so that run is word for word the one before there was a setting. */
    internal fun arguments(picture: String, out: String, models: String, seed: Long, steps: Int, triangles: Int, views: List<Pair<String, Int>> = emptyList()): List<String> =
        listOf(picture, out, "--models", models, "--seed", seed.toString(), "--res", "512", "--backend", "HTP", "--progress", "--ask") +
            (if (steps == STEPS) emptyList() else listOf("--steps", "$steps")) + (if (triangles == TRIANGLES) emptyList() else listOf("--faces", "$triangles")) +
            // ⭐ How much the nearest picture counts. At the engine's own 2 a figure lost one of its two long pigtails, twice; at 4 it kept both (S25 Ultra, one figure, one seed).
            (if (views.isEmpty()) emptyList() else listOf("--blend-temp", "4")) + views.flatMap { (file, degrees) -> listOf("--view", "$file:$degrees:0") }

    private suspend fun makeNow(context: Context, picture: File, seed: Long, steps: Int, triangles: Int, views: List<Pair<File, Int>>, onStretch: (Long, Long) -> Unit, onProgress: (Ops.Progress) -> Unit): Solid {
        val command = standIn(context) ?: engine(context)
        val root = File(context.cacheDir, "solid").apply { mkdirs() }
        // ⚠ Left by an app that was killed in the middle: nothing else runs here ([one]).
        root.listFiles { f -> f.name.startsWith(WORK) }.orEmpty().forEach { it.deleteRecursively() }
        // ⭐ Objects of a week ago: what was kept has its own copy in Results.
        val old = System.currentTimeMillis() - KEPT_MS
        root.listFiles { f -> f.name.startsWith("solid_") && f.lastModified() < old }.orEmpty().forEach { it.delete() }
        val work = File(root, WORK + System.currentTimeMillis()).apply { mkdirs() }
        try {
            MusicNode.freeMemoryFor(context, { Log.i(TAG, it); RunFacts.engineLine(it) }, MOST + FLOOR)
            val out = File(work, "model.glb")
            RunFacts.add(RunFacts.Part(model = Trellis.LABEL, where = "NPU", params = listOf("512", "seed $seed", "$steps steps", "$triangles triangles") + if (views.isEmpty()) emptyList() else listOf("${views.size + 1} pictures"), engine = PACK?.build ?: "stand-in",
                sides = ObjectNode.Side.entries.filter { s -> views.any { it.second == s.degrees } }.joinToString(",") { it.port }.ifEmpty { null }))
            val args = arguments(picture.absolutePath, out.absolutePath, Trellis.dir(context).absolutePath, seed, steps, triangles, views.map { (f, d) -> f.absolutePath to d })
            val dir = PACK?.dir(context) ?: work
            val dsp = listOf(dir.absolutePath, "/vendor/lib/rfsa/adsp", "/vendor/dsp/cdsp", "/system/lib/rfsa/adsp", "/dsp").joinToString(";")
            val say: (String) -> Unit = { Log.i(TAG, it); RunFacts.engineLine(it) }
            val caps = BackendProcess.hmxCaps(context, DeviceProbe.caps())
            val made = onUnits(
                firstUnit(caps, DeviceProbe.solidI8Bad),
                int8Left = { caps.qualcomm && caps.arch in DeviceProbe.I8_HMX_ARCHES && Prefs.ditInt8Hmx && !DeviceProbe.hmxI8Bad && !DeviceProbe.solidI8Bad },
                wrong = { w -> say("[the self-test says ${w.verdict}: started again]"); if (w.remember) remember(context, w) },
            ) { unit ->
              if (unit.isNotEmpty()) say("[the matrix unit: $unit]")
              drive(
                start = {
                    ProcessBuilder(command + args).directory(work).redirectErrorStream(true).apply {
                        // ⚠ As the music engines' ([MusicNode]), each for the reason written there.
                        environment()["ADSP_LIBRARY_PATH"] = dsp
                        environment()["DSP_LIBRARY_PATH"] = dsp
                        environment()["LD_LIBRARY_PATH"] = listOf(dir.absolutePath, "/system/lib64", "/vendor/lib64").joinToString(":")
                        environment()["GGML_HEXAGON_LIBHTP_DIR"] = dir.absolutePath
                        environment()["TRELLIS_THREADS"] = MusicNode.allowedCpus().coerceIn(1, 8).toString()
                        environment()["TMPDIR"] = work.absolutePath
                        environment().putAll(unit)
                        environment().putAll(BackendProcess.readMusicEnvOverride(context))
                    }.start().also(::firstToGo)
                },
                out = out,
                freeRam = { MusicNode.freeRam(context) },
                log = say,
                onProgress = onProgress,
                onStretch = onStretch,
                steps = steps, pictures = 1 + views.size,
                unit = unit,
                text = { id, args -> context.getString(id, *args) },
              )
            }
            val kept = File(root, "solid_${seed}_${System.currentTimeMillis()}.glb")
            check(out.renameTo(kept)) { context.getString(R.string.solid_storage_full) }
            return Solid(kept, made.triangles, kept.length(), seed, made.seconds)
        } finally {
            work.deleteRecursively()
        }
    }

    /** ⚠ A wrong fp16 unit is the chip's, so the pictures learn it too; the INT8 kernels are this engine's own, so that stays with 3D ([DeviceProbe.solidI8Bad]). */
    private fun remember(context: Context, w: MusicNode.UnitWrong) {
        if (w.int8) DeviceProbe.recordSolidI8SelfTest(context, w.verdict) else DeviceProbe.recordHmxSelfTest(context, w.verdict)
    }

    /** ⭐ Pure: what a run starts on: the pictures' choice for a program ([BackendProcess.programHmxEnv]), without the INT8 unit once that failed here. */
    internal fun firstUnit(caps: DeviceProbe.Caps, i8Bad: Boolean): Map<String, String> =
        BackendProcess.programHmxEnv(caps).let { if (i8Bad && BackendProcess.I8ONLY_KEY in it) BackendProcess.matrixUnit(int8 = false) else it }

    /**
     * ⭐ [run] on [first], and again on the next unit when the engine's own self-test speaks against the one it was started on ([against]): the
     * INT8 one after the fp16 one where [int8Left], else none. ⚠ At most three launches: nothing speaks against none.
     */
    internal suspend fun <T> onUnits(
        first: Map<String, String>, int8Left: () -> Boolean, wrong: (MusicNode.UnitWrong) -> Unit, run: suspend (Map<String, String>) -> T,
    ): T {
        var unit = first
        while (true) {
            try {
                return run(unit)
            } catch (e: MusicNode.UnitWrong) {
                wrong(e)
                unit = BackendProcess.matrixUnit(int8 = BackendProcess.I8ONLY_KEY !in unit && int8Left())
            }
        }
    }

    /**
     * ⚠ Pure: what an engine line says against a launch on [unit], or null. Every failed self-test counts, a lock that could not be had too, but only
     * one that computed wrongly is remembered: "FAILED" and "no buffer" may be this moment's memory.
     */
    internal fun against(line: String, unit: Map<String, String>): MusicNode.UnitWrong? {
        if (unit[BackendProcess.NO_HMX_KEY] == "0" || !failedSelfTest(line)) return null
        val (kind, verdict) = BackendProcess.engineNpuLine(line) ?: return null
        return MusicNode.UnitWrong(kind == "hmx8", verdict, "self-test WRONG" in verdict || "NOT ROUTED" in verdict)
    }

    /** ⭐ [block] with the app kept alive as while an object is made: its repainting goes on with the screen off too. */
    suspend fun <T> holding(context: Context, block: suspend () -> T): T = one.withLock {
        making = true
        try { SongHold.during(context, R.string.notification_making_solid) { block() } } finally { making = false }
    }

    /** ⭐ Whether [pack] lists [PAINTER]: what the repaint switch is shown by ([ObjectBrush.inBuild]). */
    internal fun paints(pack: MusicEngine.Pack?): Boolean = pack?.files.orEmpty().any { it.first == PAINTER }

    /**
     * ⭐ The painter program ([PainterProgram]) of [pack], or null: it has none, or is not on the phone. ⚠ Without a pack `painter.sh` beside
     * [standIn]'s, under its rule.
     */
    internal fun painter(context: Context, work: File, pack: MusicEngine.Pack? = PACK): PainterProgram? {
        val command = listOf("/system/bin/env", "TMPDIR=${work.absolutePath}") + if (pack != null) {
            if (!paints(pack) || !MusicEngine.isInstalled(context, pack)) return null
            starting(context, pack, PAINTER)
        } else {
            val script = File(context.getExternalFilesDir(null) ?: return null, "standin/painter.sh").takeIf { it.isFile } ?: return null
            listOf("/system/bin/sh", script.absolutePath)
        }
        return PainterProgram(
            launch = { args -> ProcessBuilder(command + args).directory(work).redirectErrorStream(true).start().also(::firstToGo) },
            log = { Log.i(TAG, it); RunFacts.engineLine(it) },
        )
    }

    private const val WORK = "work_"
    private const val KEPT_MS = 7 * 24 * 60 * 60 * 1000L

    /** ⭐ Throws [NeedsDownload] when nothing here can make an object yet. */
    fun ready(context: Context) { if (standIn(context) == null) engine(context) }

    fun isReady(context: Context): Boolean = runCatching { ready(context) }.isSuccess

    private fun engine(context: Context): List<String> {
        val pack = PACK
        if (!Trellis.isInstalled(context) || pack == null || !MusicEngine.isInstalled(context, pack)) {
            throw NeedsDownload(NeedsDownload.OBJECT, "Image to 3D needs ${Trellis.LABEL} (${(Trellis.missingBytes(context) + 500_000) / 1_000_000} MB): download it in Models, 3D")
        }
        return starting(context, pack, PROGRAM)
    }

    /** ⭐ What starts [name] of [pack]. ⚠ An app may not start a file of its own data folder itself ([MusicEngine]). */
    internal fun starting(context: Context, pack: MusicEngine.Pack, name: String): List<String> =
        if (MusicEngine.bundled(context, pack)) listOf(pack.bundledFile(context, name).absolutePath)
        else listOf(HexAnima.LINKER, pack.file(context, name).absolutePath)

    /** ⚠ Only while there is no engine ([PACK]): `standin.sh` and `standin.glb` pushed into the app's own folder on the storage. */
    private fun standIn(context: Context): List<String>? {
        if (PACK != null) return null
        val dir = File(context.getExternalFilesDir(null) ?: return null, "standin")
        val script = File(dir, "standin.sh").takeIf { it.isFile } ?: return null
        return listOf("/system/bin/env", "NM3D_GLB=${File(dir, "standin.glb").absolutePath}", "/system/bin/sh", script.absolutePath)
    }

    /** ⭐ Under memory pressure Android ends the program before the app and the launcher: any process may raise its own app's score. */
    private fun firstToGo(p: Process) {
        val pid = BackendProcess.pidIn(p.toString()) ?: return
        runCatching { File("/proc/$pid/oom_score_adj").writeText("1000") }.onFailure { Log.w(TAG, "its OOM score stays as it is: ${it.message}") }
    }

    internal class Made(val triangles: Int, val seconds: Int)

    /**
     * ⭐ One run of the program [start] launches, until [out] is whole. Ended by a cancel, by a stage without room, by silence. ⚠ Whatever happens
     * the process is gone when this returns or throws.
     */
    internal suspend fun drive(
        start: () -> Process,
        out: File,
        freeRam: () -> Long,
        log: (String) -> Unit,
        onProgress: (Ops.Progress) -> Unit,
        roomWaitMs: Long = ROOM_WAIT_MS,
        silentMs: Long = SILENT_MS,
        stuckMs: Long = STUCK_MS,
        end: (Process) -> Unit = { BackendProcess.end(it, graceMs = 2_000) },
        /** ⭐ A stage begins, with its share of the bar ([SolidLine.shareOf]). */
        onStretch: (Long, Long) -> Unit = { _, _ -> },
        steps: Int = STEPS,
        pictures: Int = 1,
        /** ⭐ What [start] gave it for its matrix unit ([BackendProcess.programHmxEnv]): a self-test [against] that ends the run with [MusicNode.UnitWrong]. */
        unit: Map<String, String> = emptyMap(),
        /** ⭐ A string resource with its arguments, in the person's language. */
        text: (Int, Array<out Any>) -> String,
    ): Made {
        val p = start()
        val lines = LinkedBlockingQueue<String>()
        val reader = Thread {
            // The stream closes when the program exits or is ended.
            runCatching { p.inputStream.bufferedReader().forEachLine { lines.put(it) } }
        }.apply { isDaemon = true; name = "solid-log" }
        // ⚠ Not inside the block: there `start` is this function's own parameter, and the program would be launched twice.
        reader.start()
        val began = System.nanoTime()
        var stage: SolidLine.Stage? = null
        var step = 0
        var low = freeRam()
        var done: SolidLine.Done? = null
        var error: SolidLine.Error? = null
        var unitBad = false
        val silent = MusicNode.Silence(silentMs)
        val stuck = MusicNode.Silence(stuckMs)
        var heardAt = began
        var movedAt = began
        var ramAt = began
        var doneAt = 0L
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                // ⚠ Asked before the queue: what it said last is still read after it has gone.
                val gone = !p.isAlive && !reader.isAlive
                val line = lines.poll(if (gone) 0 else 250, TimeUnit.MILLISECONDS)
                val now = System.nanoTime()
                if (now - ramAt >= RAM_EVERY_NS) { ramAt = now; freeRam().let { if (it > 0) low = if (low > 0) minOf(low, it) else it } }
                // ⚠ Its file is whole by then: a program that hangs while closing is ended below, and the object kept.
                if (doneAt > 0 && now - doneAt > CLOSING_NS) break
                if (line == null && gone) break
                if (line != null) heardAt = now
                if (silent.over(heardAt, now) or stuck.over(movedAt, now)) {
                    log("[$PROGRAM did nothing for ${(now - minOf(heardAt, movedAt)) / 1_000_000_000} s and is ended]")
                    throw IllegalStateException(text(R.string.solid_no_answer, emptyArray()))
                }
                if (line == null) continue
                log(line)
                against(line, unit)?.let { throw it }
                if (failedSelfTest(line)) unitBad = true
                val said = SolidLine.of(line)
                if (said != null && said != SolidLine.Alive) movedAt = now
                when (said) {
                    is SolidLine.Start -> check(said.version == SolidLine.VERSION) { text(R.string.solid_update_app, emptyArray()) }
                    is SolidLine.Stage -> {
                        // ⭐ Above 512 one stage comes in parts, each asking for its own memory, and its steps count through: the bar and the count go on where they stand.
                        val goesOn = stage?.name == said.name && !said.again
                        stage = said
                        if (!goesOn) { step = 0; SolidLine.shareOf(said.name, steps, pictures)?.let { (lasts, rest) -> onStretch(lasts, rest) } }
                        onProgress(Ops.Progress(step, said.steps, 0L, phase = said.words))
                        // ⭐ A second colouring is a stage it can do without: no room is a "no", and it goes on with the first. Any other ends the run here.
                        val no = noRoom(said, freeRam, roomWaitMs)
                        if (no != null && !said.again) throw IllegalStateException(text(R.string.solid_needs_memory, arrayOf(Trellis.LABEL, MusicModel.gb(needed(said) + FLOOR), MusicModel.gb(no))))
                        if (no != null) log("[no second colouring: ${MusicModel.ramRefusal(Trellis.LABEL, needed(said), no, FLOOR)}]")
                        // ⚠ It may have ended in the meantime: its last lines say why, not this pipe.
                        runCatching { p.outputStream.run { write((if (no == null) "go\n" else "no\n").toByteArray()); flush() } }
                        movedAt = System.nanoTime(); heardAt = movedAt
                    }
                    is SolidLine.Step -> stage?.let { step = said.step; onProgress(Ops.Progress(said.step, said.of, 0L, phase = it.words)) }
                    is SolidLine.Done -> { done = said; doneAt = now }
                    is SolidLine.Error -> error = said
                    SolidLine.Alive, null -> Unit
                }
            }
        } finally {
            if (p.isAlive) end(p)
            log("[$PROGRAM exited ${runCatching { p.exitValue() }.getOrNull() ?: "?"}; lowest free memory ${low shr 20} MB]")
        }
        error?.let { throw IllegalStateException(text(words(it, unitBad), arrayOf(Trellis.LABEL))) }
        val made = done ?: throw IllegalStateException(text(killedWords(low, p.exitValue()), emptyArray()))
        // ⚠ A file with nothing in it is a whole file too.
        if (made.triangles <= 0) throw IllegalStateException(text(words(SolidLine.Error("empty", ""), unitBad), emptyArray()))
        // ⚠ After "done" the file is whole, whatever the program does while closing ([MusicNode] kept no song of one that crashed there).
        if (out.length() != made.bytes || !isGlb(out)) {
            log("[the file has ${out.length()} of ${made.bytes} bytes]")
            throw IllegalStateException(text(R.string.solid_storage_full, emptyArray()))
        }
        return Made(made.triangles, ((System.nanoTime() - began) / 1_000_000_000).toInt())
    }

    /** ⭐ Waits a little for [stage]'s memory: null when it is there, else the bytes that are free ([MusicModel.ramRefusal]). */
    private suspend fun noRoom(stage: SolidLine.Stage, freeRam: () -> Long, waitMs: Long): Long? {
        val until = System.nanoTime() + waitMs * 1_000_000
        while (true) {
            val free = freeRam()
            MusicModel.ramRefusal(Trellis.LABEL, needed(stage), free, FLOOR) ?: return null
            if (System.nanoTime() >= until) return free
            kotlinx.coroutines.delay(minOf(500L, waitMs.coerceAtLeast(1)))
        }
    }

    /** ⚠ Pure: what ended the program, in words that say what to do; its own reason is a line of the log. ⚠ [unitBad]: the NPU computes wrongly, so an empty form is not the picture's fault. */
    internal fun words(e: SolidLine.Error, unitBad: Boolean): Int = when (e.word) {
        "memory" -> R.string.solid_no_memory
        "empty", "picture" -> if (unitBad) R.string.solid_npu_wrong else R.string.solid_empty
        "files" -> R.string.solid_files
        "npu" -> R.string.solid_npu_stopped
        else -> R.string.solid_stopped
    }

    /** ⚠ Pure: whether [line] is a self-test that failed. */
    internal fun failedSelfTest(line: String): Boolean = BackendProcess.engineNpuLine(line)?.let { (kind, verdict) ->
        kind == "hmx" && DeviceProbe.hmxSelfTestFailed(verdict) || kind == "hmx8" && DeviceProbe.hmxI8SelfTestFailed(verdict)
    } == true

    /** ⚠ Pure: a program that ended without a word: Android took it for its memory, or it crashed. Its last lines are in the log. */
    internal fun killedWords(low: Long, exit: Int): Int = if (exit == 137 && low in 1 until FLOOR) R.string.solid_ended_memory else R.string.solid_stopped

    private fun needed(stage: SolidLine.Stage): Long = stage.needMb.toLong() shl 20

    private fun isGlb(f: File) = f.inputStream().use { s -> ByteArray(4).let { s.read(it) == 4 && String(it, Charsets.US_ASCII) == "glTF" } }
}
