package com.abrah.nightmare.vlm

import android.app.Service
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.util.Log
import java.io.File
import java.util.concurrent.Executors

/**
 * ⭐⭐ The vision model's own process (`android:process=":vlm"`, GitHub #120). The app sends a picture and an
 * instruction ([VisionDescriber]); this process loads the engine and the model once, answers in a stream, and ENDS
 * ITSELF when idle or told to ([MSG_EXIT]), which is the only sure way to give ~4 GB back before a render needs it.
 *
 * Why a process of its own:
 * - `ADSP_LIBRARY_PATH` is read once per process by fastrpc, and the app's in-process Neodragon runner sets it to its
 *   own skels (`nmqnn.cpp`);
 * - a crash in llama.cpp (an NPU session that will not open, an out-of-memory) costs one describe, not the app.
 *
 * Messenger, not AIDL: a few message kinds, bundles of strings. ⚠ The picture goes as a FILE path: a 1536² RGB is
 * 7 MB, past a binder transaction's 1 MB.
 */
class VlmService : Service() {

    private lateinit var inbox: Messenger

    override fun onCreate() {
        super.onCreate()
        val thread = HandlerThread("vlm-inbox").apply { start() }
        inbox = Messenger(object : Handler(thread.looper) {
            override fun handleMessage(msg: Message) {
                when (msg.what) {
                    MSG_DESCRIBE -> {
                        idle.asked()
                        val ask = asks.next()
                        val data = Bundle(msg.data)
                        named[data.getInt(K_ASK)] = ask
                        val reply = msg.replyTo
                        worker.execute { describe(ask, data, reply) }
                    }
                    // ⚠ That one alone: the app's other question may be waiting behind it.
                    MSG_STOP -> named[msg.arg1]?.let { asks.cancel(it) }
                    MSG_EXIT -> {
                        exiting = true
                        asks.cancel()
                        worker.execute { exitNow() }
                    }
                }
            }
        })
    }

    override fun onBind(intent: Intent?): IBinder = inbox.binder

    companion object {
        private const val TAG = "VlmService"

        /** ⭐ This process's own end, for when the app that counts ([VisionDescriber.IDLE_MS]) is gone. ⚠ Longer than the app's, or it comes first. */
        const val IDLE_MS = VisionDescriber.IDLE_MS + 60_000L

        const val MSG_DESCRIBE = 1
        const val MSG_PART = 2
        const val MSG_DONE = 3
        const val MSG_FAIL = 4
        /** `arg1`: the question it is for, its [K_ASK]. */
        const val MSG_STOP = 5
        const val MSG_EXIT = 6
        /** What a question hears that [MSG_EXIT] cut off. */
        internal const val CLOSED = "the vision model was closed before it finished. Try again"
        /** ⭐ The question's turn has come: until then an end of the process is not about it ([VisionDescriber]). */
        const val MSG_TAKEN = 7

        const val K_ENGINE_DIR = "engine"
        const val K_DEVICES = "devices"
        const val K_MATRIX_OFF = "matrix_off"
        /**
         * ⭐ The layers the CPU runs are kept out of the NPU's reach (`GGML_HEXAGON_HOSTBUF=0`, GitHub #248). Read in the engine's source: without it
         * llama.cpp puts them in the NPU's "host" buffers, which that backend also says it can run from, so the scheduler gives it their
         * products and every such buffer is mapped into the session's one address window.
         */
        const val K_HOSTBUF_OFF = "hostbuf_off"

        /**
         * ⭐ The weights go into the NPU's first 4 GB as on every older chip (`GGML_HEXAGON_DMA64=0`, GitHub #264). From v81 on the engine puts them above
         * it by itself, and the driver of an 8 Elite Gen 5 refused the first buffer there each time ([VisionDescriber.Route.lowMap]).
         */
        const val K_LOW_MAP = "low_map"
        const val K_MODEL = "model"
        const val K_MMPROJ = "mmproj"
        const val K_CTX = "ctx"
        const val K_KEEP = "keep"
        const val K_THREADS = "threads"
        const val K_NPU_LAYERS = "npu_layers"
        const val K_VISION_NPU = "vision_npu"
        const val K_IMAGE_TOKENS = "image_tokens"
        const val K_RGB = "rgb"
        const val K_W = "w"
        const val K_H = "h"
        /** The app's own number for the question ([MSG_STOP]). */
        const val K_ASK = "ask"
        const val K_SYSTEM = "system"
        const val K_USER = "user"
        const val K_MAX_TOKENS = "max_tokens"
        const val K_TEMP = "temp"
        const val K_SEED = "seed"
        const val K_TEXT = "text"
        /** ⭐ Beside a whole answer: what it cost ([stats]). */
        const val K_STATS = "stats"

        // ⚠⚠ Process-wide, not the instance's: the app unbinds after each answer, so the next describe meets a NEW
        // VlmService in the SAME process with the model still loaded. On the instance, the handle was forgotten and
        // the ~4 GB model would load a second time beside the first.
        private val worker = Executors.newSingleThreadExecutor { Thread(it, "vlm").apply { priority = Thread.MAX_PRIORITY } }
        private val main = Handler(Looper.getMainLooper())
        private val asks = Asks()

        /** The app's number for a question ([K_ASK]) → this process's own. */
        private val named = java.util.concurrent.ConcurrentHashMap<Int, Int>()

        /** ⚠ Tests only: writes the answer in the engine's place, which no PC can load. The rest of the service is the real one. */
        @Volatile
        internal var standIn: ((Bundle, (String) -> Boolean) -> String)? = null

        /** ⭐ [MSG_EXIT] arrived: this process ends, so whatever is being written is not a whole answer. */
        @Volatile private var exiting = false
        @Volatile private var handle = 0L
        @Volatile private var loadedKey: String? = null
        @Volatile private var inited = false

        private val idle = IdleExit({ main.postDelayed(it, IDLE_MS) }, { main.removeCallbacks(it) }, worker, IDLE_MS + 5_000, android.os.SystemClock::uptimeMillis) {
            Log.i(TAG, "idle, ending the process")
            exitNow()
        }

        private fun describe(ask: Int, d: Bundle, reply: Messenger?) {
            val t0 = System.nanoTime()
            val since = System.currentTimeMillis()
            send(reply, MSG_TAKEN, "")
            try {
                // ⚠ Given up while it waited its turn: the model is not loaded for it.
                if (asks.isCancelled(ask)) return send(reply, MSG_FAIL, if (exiting) CLOSED else "cancelled")
                standIn?.let { write ->
                    val text = write(d) { part -> send(reply, MSG_PART, part); !asks.isCancelled(ask) }
                    return send(reply, MSG_DONE, text)
                }
                val engine = d.getString(K_ENGINE_DIR)!!
                if (!inited) {
                    // ⚠ Before the engine loads: it reads its switches once ([VisionDescriber.matrixUnitOff], GitHub #238).
                    if (d.getBoolean(K_MATRIX_OFF)) {
                        android.system.Os.setenv(com.abrah.nightmare.BackendProcess.NO_HMX_KEY, "0", true)
                        Log.i(TAG, "the NPU's matrix unit is off")
                    }
                    if (d.getBoolean(K_HOSTBUF_OFF)) android.system.Os.setenv("GGML_HEXAGON_HOSTBUF", "0", true)
                    if (d.getBoolean(K_LOW_MAP)) android.system.Os.setenv("GGML_HEXAGON_DMA64", "0", true)
                    if (com.abrah.nightmare.BuildConfig.ENGINE_TRY) for (so in EngineTry.summed(File(engine))) Log.i(TAG, "engine file $so")
                    VlmNative.load(File(engine, VlmEngine.MAIN).path)
                    VlmNative.nativeInit(engine, d.getString(K_DEVICES, "none"))
                    inited = true
                }
                val key = d.getString(K_MODEL) + "|" + d.getString(K_MMPROJ) + "|" + d.getBoolean(K_VISION_NPU) + "|" + d.getInt(K_IMAGE_TOKENS) + "|" + d.getInt(K_CTX) + "|" + d.getBoolean(K_KEEP)
                if (handle != 0L && key != loadedKey) {
                    VlmNative.nativeFree(handle)
                    handle = 0L
                }
                var loadMs = 0L
                if (handle == 0L) {
                    // ⚠ Read at each load (`engines/vlm/nmvlm.cpp`), so another model's load does not keep the Chat's.
                    android.system.Os.setenv("NM_VLM_KEEP_PREFIX", if (d.getBoolean(K_KEEP)) "1" else "0", true)
                    handle = VlmNative.nativeLoad(
                        d.getString(K_MODEL)!!, d.getString(K_MMPROJ)!!, d.getInt(K_CTX, 4096), d.getInt(K_THREADS, 4),
                        d.getInt(K_NPU_LAYERS, 0), d.getBoolean(K_VISION_NPU, false), d.getInt(K_IMAGE_TOKENS, 0),
                    )
                    if (handle == 0L) throw IllegalStateException(withDetail(VlmNative.nativeLastError(), since))
                    loadedKey = key
                    loadMs = (System.nanoTime() - t0) / 1_000_000
                    Log.i(TAG, "loaded in $loadMs ms")
                }
                if (asks.isCancelled(ask)) return send(reply, MSG_FAIL, if (exiting) CLOSED else "cancelled")
                val w = d.getInt(K_W)
                val h = d.getInt(K_H)
                // ⭐ No picture (w or h 0): a text-only turn, the prompt enhancer ([VisionDescriber.rewrite]).
                val rgb = if (w > 0 && h > 0) File(d.getString(K_RGB)!!).readBytes() else ByteArray(0)
                require(rgb.size == maxOf(w, 0) * maxOf(h, 0) * 3) { "the picture is ${rgb.size} bytes, expected ${w * h * 3}" }
                val t1 = System.nanoTime()
                var firstMs = -1L
                val out = VlmNative.nativeDescribe(
                    handle, rgb, w, h, d.getString(K_SYSTEM).orEmpty(), d.getString(K_USER).orEmpty(),
                    d.getInt(K_MAX_TOKENS, 300), d.getFloat(K_TEMP, 0.3f), 40, 0.9f, d.getInt(K_SEED, 42),
                ) { bytes ->
                    if (firstMs < 0) firstMs = (System.nanoTime() - t1) / 1_000_000
                    send(reply, MSG_PART, String(bytes, Charsets.UTF_8))
                    !asks.isCancelled(ask)
                } ?: throw IllegalStateException(withDetail(VlmNative.nativeLastError(), since))
                val text = String(out, Charsets.UTF_8)
                Log.i(TAG, "described in ${(System.nanoTime() - t1) / 1_000_000} ms, ${text.length} chars")
                // ⚠ Audit A05-2: cut short by an exit, it is not an answer.
                if (exiting) send(reply, MSG_FAIL, CLOSED)
                else send(reply, MSG_DONE, text, stats(loadMs, firstMs, (System.nanoTime() - t1) / 1_000_000, d.getString(K_DEVICES, "none")))
            } catch (e: Throwable) {
                Log.w(TAG, "describe failed", e)
                send(reply, MSG_FAIL, e.message ?: e.javaClass.simpleName)
            } finally {
                named.remove(d.getInt(K_ASK), ask)
                idle.answered()
            }
        }

        /**
         * ⭐ The engine's one-line error with what llama.cpp and ggml logged just before it (GitHub #196, #190: "reading the
         * picture failed (1)" alone could not say whether the encoder or the decode failed, and testers cannot run adb).
         * Read from this process's own logcat, which an app may read without a permission.
         */
        private fun withDetail(error: String, since: Long): String {
            val lines = runCatching {
                val at = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date(since))
                val p = ProcessBuilder(
                    "logcat", "-d", "-v", "raw", "-T", at, "--pid", Process.myPid().toString(), "nmvlm:W", "*:S",
                ).redirectErrorStream(true).start()
                val out = p.inputStream.bufferedReader().readLines()
                p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
                out
            }.getOrDefault(emptyList())
            return error + engineDetail(lines, error).let { if (it.isEmpty()) "" else " [engine: $it]" }
        }

        /** ⭐ What the answer cost, one line of JSON: the engine's own count, or before engine 5 the times seen from here. */
        private fun stats(loadMs: Long, firstMs: Long, allMs: Long, sessions: String): String = runCatching {
            val own = try { org.json.JSONObject(VlmNative.nativeStats(handle)) } catch (e: UnsatisfiedLinkError) { org.json.JSONObject() }
            if (own.length() == 0 && firstMs >= 0) own.put("first_ms", firstMs).put("write_ms", allMs - firstMs)
            own.put("load_ms", loadMs).put("sessions", sessions).toString()
        }.getOrDefault("")

        private fun send(to: Messenger?, what: Int, text: String, stats: String? = null) {
            to ?: return
            runCatching { to.send(Message.obtain(null, what).apply { data = Bundle().apply { putString(K_TEXT, text); stats?.let { putString(K_STATS, it) } } }) }
        }

        /** ⚠ The process, not only the model: the native heap does not shrink after a free, and the NPU sessions close with it. */
        private fun exitNow() {
            if (handle != 0L) runCatching { VlmNative.nativeFree(handle) }
            handle = 0L
            Process.killProcess(Process.myPid())
        }
    }
}

/**
 * The last few warning lines worth showing: not logcat's own banners, not [error] itself, at most 300 characters.
 * ⚠ Top level, not in [VlmService]'s companion: that one builds a main-thread Handler, which a JVM test cannot.
 */
internal fun engineDetail(lines: List<String>, error: String): String =
    lines.map { it.trim() }
        .filter { it.isNotEmpty() && it != error.trim() && !it.startsWith("--------- ") }
        .takeLast(3)
        .joinToString(" | ")
        .take(300)
