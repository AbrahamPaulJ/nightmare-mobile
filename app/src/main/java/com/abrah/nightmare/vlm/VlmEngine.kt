package com.abrah.nightmare.vlm

import android.content.Context
import android.util.Log
import com.abrah.nightmare.BuildConfig
import com.abrah.nightmare.DescribeModel
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.R
import com.abrah.nightmare.music.MusicEngine
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * ⭐⭐ The picture-to-prompt engine (GitHub #120): `libnmvlm.so` (llama.cpp's mtmd and ggml, CPU and Hexagon, linked
 * statically into our bridge) and the four Hexagon skels it opens NPU sessions with. Built by `vlm-engine.yml` at a
 * pinned llama.cpp commit, published once as a tag-pinned release asset and mirrored on Hugging Face, checked by
 * sha256 ([com.abrah.nightmare.DitEngine]'s rules: native code, so a length check is not enough).
 *
 * ⚠ Its own directory, not the backend's runtime dir: [VlmService] points ggml-hexagon at it, and the skel names
 * (`libggml-htp-v79.so`) must not mix with the DiT engine's.
 */
object VlmEngine {

    private const val TAG = "VlmEngine"
    const val MAIN = "libnmvlm.so"

    /**
     * ⭐ Engine 5: llama.cpp v1.0.0 (`b1b770d`), CI 52887379384. Engine 4 plus a Chat whose next question does not read again what
     * it shares with the one before (`engines/vlm/kept_prefix.h`), and the NPU queue's repairs. The tag is the version stamp. A phone on
     * engine 4 goes on with it, and gets this one (5.5 MB) by itself before its next answer ([update]).
     */
    const val URL = "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/vlm-engine-5/vlm-engine-5.zip"
    const val BYTES = 5_483_462L
    private const val SHA256 = "422dd3bdae52e6102b869c1c57e0ef8c598f734a00fb9c44ec781d7204508774"

    /** What engine 4's archive was: the one a phone goes on with until this one has come. */
    private const val URL_4 = "https://github.com/AbrahamPaulJ/nightmare-mobile/releases/download/vlm-engine-4/vlm-engine-4.zip"

    /**
     * ⭐ Fetched, checked, unpacked and replaced as the music engines are ([MusicEngine]): one way for all of them.
     * ⚠ The skels are engine 4's size to the byte and not the same files.
     */
    internal val PACK: MusicEngine.Pack = listOf(
        Triple(MAIN, 5_861_440L, "3ed38bb95fae33002da49e243faa73214e112471e64eea75e5782f060caf6567"),
        Triple("libggml-htp-v73.so", 969_864L, "60913f0911ec6adfb89216c0d41d4ad9c0ae29e245cf53afc1cef3fb84ba1ac2"),
        Triple("libggml-htp-v75.so", 969_864L, "6bec780b671f2628c750d4a56ec1c0326135a00e87be414425f655d508b798fe"),
        Triple("libggml-htp-v79.so", 990_440L, "26e73465baef2f530e9848d236006f30ae48780c71eb2d8dda86ef47d2a18e14"),
        Triple("libggml-htp-v81.so", 1_002_792L, "f69f5776d9a2c5ff958662f340aea7158cfe4a1be1ce46e41c24a8ca26b279ee"),
        Triple("libggml-htp-v85.so", 1_002_792L, "0246d06731acdc0de16b3510f35c03d4474d632622f082ab47ffd37cfeff0d2e"),
    ).let { files ->
        MusicEngine.Pack(
            "picture-to-prompt engine", URL, BYTES, SHA256, files, build = "", folder = "vlm-engine", stampName = ".vlm-engine", jni = { it },
            before = URL_4 to files.associate { (n, size, _) -> n to if (n == MAIN) 5_813_792L else size },
        )
    }

    /** Every file the archive must unpack, and its exact size. */
    internal val FILES: List<Pair<String, Long>> get() = PACK.files.map { it.first to it.second }

    fun dir(context: Context): File = PACK.dir(context)

    /** Where the `:vlm` process loads the engine from: [dir], but in a trial build an engine being tried ([EngineTry]). */
    internal fun runDir(context: Context): File = if (BuildConfig.ENGINE_TRY) EngineTry.folder ?: dir(context) else dir(context)

    /** ⭐ Which engine answers, for the Chat's log. */
    internal fun named(context: Context): String =
        (if (isNewest(context)) URL else URL_4).substringAfterLast('/').removeSuffix(".zip") + if (runDir(context) == dir(context)) "" else " replaced by a trial one"

    internal fun trialDir(context: Context) = File(context.filesDir, "vlm-engine-trial")

    /** ⚠ At each start of the app, in every build: what a trial build left is never kept. */
    internal fun clearTrial(context: Context) {
        trialDir(context).deleteRecursively()
    }

    /** ⭐ An engine is here: this version's, or engine 4, which answers as well ([update]). */
    fun isInstalled(context: Context): Boolean = MusicEngine.isInstalled(context, PACK)

    internal fun isNewest(context: Context): Boolean = MusicEngine.isNewest(context, PACK)

    fun bytesOnDisk(context: Context): Long = dir(context).listFiles()?.sumOf { it.length() } ?: 0L

    /** Fetch, check, unpack. ⚠ Blocking. ⭐ For a phone that has engine 4 no reason to fail: a model's download goes on with it. */
    fun install(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean) {
        synchronized(files) {
            File(dir(context), "vlm-engine.zip.part").delete()  // what a stopped download of an older version of the app left
            if (isInstalled(context)) MusicEngine.refresh(context, PACK, onProgress, isCancelled)
            else MusicEngine.install(context, PACK, onProgress, isCancelled)
        }
    }

    /** ⭐ The new engine on its way ([update]), for the line in the Chat and in Enhance's and Describe's window. Null = none is. */
    internal val coming = MutableStateFlow<ModelInstaller.Progress?>(null)

    /** ⚠ Tests put their own here: none may open the network. */
    @Volatile
    internal var fetch: (Context, (ModelInstaller.Progress) -> Unit, () -> Boolean) -> Boolean = { c, p, stop -> MusicEngine.refresh(c, PACK, p, stop) }

    @Volatile
    internal var online: (Context) -> Boolean = ModelInstaller::connected

    private val updating = ReentrantLock()

    /** ⚠ Held over a whole download and what it leaves: a stopped one takes its half file away late, and that must not be the next one's. */
    private val files = Any()

    /** No try before this ([System.nanoTime]): one that failed is not repeated at every question. Null = none failed. */
    @Volatile
    private var notBefore: Long? = null

    internal fun forgetTries() { notBefore = null }

    /** How long nothing may arrive, and how long it may take in all, before the question goes on with the engine that is here. ⚠ A test's own. */
    @Volatile internal var quietMs = 10_000L
    @Volatile internal var longestMs = 60_000L

    /**
     * ⭐⭐ Engine 4 becomes this version's before the answer about to be written, with nothing asked. ⚠ It never stops that answer: no network, a
     * host that is down or a slow link leaves engine 4 where it is, and it answers. What came of the archive is kept for the next try. ⭐ The person's own stop
     * leaves nothing of it, and no wait before the next try.
     * ⚠ Not under a `:vlm` process that is up ([VisionDescriber]): it has the old library open. Blocking.
     * @throws java.util.concurrent.CancellationException when the question is given up ([stopped]).
     */
    internal fun update(context: Context, stopped: () -> Boolean) {
        fun due() = runDir(context) == dir(context) && isInstalled(context) && !isNewest(context) && notBefore.let { it == null || System.nanoTime() - it >= 0 }
        if (!due()) return
        // ⚠ An archive that is here whole needs no network: the app was killed before it was unpacked.
        if (File(dir(context), "engine.zip.part").length() != BYTES && !online(context)) return
        fun goOn() { if (stopped()) throw CancellationException("cancelled") }
        // ⚠ The Chat and Enhance can both be about to ask: the second waits for the first one's try.
        while (!updating.tryLock(100, TimeUnit.MILLISECONDS)) goOn()
        try {
            if (!due()) return
            val came = fetchOrGoOn(context, ::goOn)
            if (came) VlmEngineModel.refresh(context) else notBefore = System.nanoTime() + TimeUnit.MINUTES.toNanos(10)
            Log.i(TAG, if (came) "engine 5 came in place of engine 4" else "engine 5 could not be fetched now: engine 4 answers")
        } finally {
            coming.value = null
            updating.unlock()
        }
    }

    /** ⚠ On a thread of its own: a connection that does not answer holds its caller for 30 s, and nothing can call it back. */
    private fun fetchOrGoOn(context: Context, goOn: () -> Unit): Boolean {
        val givenUp = AtomicBoolean()
        val stoppedByHand = AtomicBoolean()
        val begun = System.nanoTime()
        val moved = AtomicLong(begun)
        val most = AtomicLong()
        val arriving = AtomicBoolean(true)
        val came = AtomicBoolean()
        coming.value = ModelInstaller.Progress("downloading", 0, BYTES)
        val t = thread(name = "vlm-engine-update") {
            synchronized(files) {
                runCatching {
                    if (givenUp.get()) return@runCatching
                    came.set(fetch(context, { p ->
                        // ⚠ Checking and unpacking take no time worth a limit, and are not cut short by one.
                        arriving.set(p.total > 0)
                        if (p.done > most.get()) { most.set(p.done); moved.set(System.nanoTime()) }
                        // ⚠ Under one lock with the end: a late word of a given-up download put the line back for good.
                        synchronized(givenUp) { if (p.total > 0 && !givenUp.get()) coming.value = p }
                    }) { givenUp.get() })
                }.onFailure { Log.w(TAG, "the update stopped: ${it.message}") }
                if (stoppedByHand.get()) dir(context).listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }
            }
        }
        try {
            while (true) {
                t.join(100)
                if (!t.isAlive) return came.get()
                try { goOn() } catch (e: CancellationException) { stoppedByHand.set(true); throw e }
                val now = System.nanoTime()
                if (arriving.get() && (now - moved.get() > quietMs * 1_000_000 || now - begun > longestMs * 1_000_000)) return false
            }
        } finally {
            synchronized(givenUp) { givenUp.set(true) }
        }
    }

    fun delete(context: Context) {
        dir(context).deleteRecursively()
    }

    internal fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().buffered(1 shl 16).use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

/**
 * ⭐ TG-009: the engine alone, for the download popup ([com.abrah.nightmare.HarnessViewModel.MissingModel.Describe]) when
 * Enhance or Describe can run on an image model's encoder but the engine is not on the phone: 5.5 MB asked, not the
 * shipped model's 2.8 GB ([VisionDescriber.missingFor]). Not a Tools row: the shipped download's row installs it too.
 */
object VlmEngineModel : DescribeModel {
    override val id = "vlmengine"
    override val label = "Prompt engine"
    override val labelRes = R.string.prompt_engine_label
    override val bytes: Long get() = VlmEngine.BYTES

    @Volatile
    override var installed: Boolean = false
        private set

    override fun refresh(context: Context) {
        installed = VlmEngine.isInstalled(context)
    }

    override fun isInstalled(context: Context): Boolean = VlmEngine.isInstalled(context)

    override fun bytesOnDisk(context: Context): Long = VlmEngine.bytesOnDisk(context)

    /** ⭐ What a stopped download left, as [VisionDescriber.leftBytes] counts its engine half. */
    override fun leftBytes(context: Context): Long = VlmEngine.bytesOnDisk(context)

    override fun install(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean) {
        VlmEngine.install(context, onProgress, isCancelled)
        refresh(context)
    }

    override fun delete(context: Context) {
        VisionDescriber.trim()
        VlmEngine.delete(context)
        refresh(context)
    }

    override fun trim() = VisionDescriber.trim()
}
