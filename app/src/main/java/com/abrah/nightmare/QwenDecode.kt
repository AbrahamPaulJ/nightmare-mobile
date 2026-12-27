package com.abrah.nightmare

import android.content.Context

/**
 * ⭐⭐ Where Qwen Image 2.1's decode runs on a v73 chip with a right fp16 unit (8 Gen 2, 7+ Gen 3), and the way back.
 *
 * GitHub #143 (2026-11-21): on that NPU the decode came out as four bands, each a squashed slice of the picture, so since
 * 1.6.320 it runs on the CPU: 65 to 80 % of a picture's time. With [NPU_ON_V73] it goes back to the NPU, and a decode that
 * dies, comes out in one colour or in bands sends the next Run to the CPU ([trial]; "Run again" repeats the Run by itself).
 * ⚠ One failure can be chance (GitHub #125, #154) and a good CPU picture does not say the NPU is broken, so the next engine start
 * tries the NPU again. Two failures with no good NPU picture between them stay with the CPU, until the app has a new engine.
 */
object QwenDecode {
    /** ⚠ The one switch. The S25 held to v73 is the measurement (`docs/DEVICES.md` §3b), not a real 8 Gen 2. */
    const val NPU_ON_V73 = true

    private const val PREFS = "qwen_decode"
    private const val KEY = "npu_failures"
    private const val ENOUGH = 2

    /** ⭐ NPU decodes that failed where the CPU then made a good picture, since the last good one on the NPU. Kept per engine. */
    @Volatile
    private var failures = 0

    /** ⭐ This phone's NPU decode is given up, for the engine the app has now. */
    val cpuLearned: Boolean get() = failures >= ENOUGH

    /** ⭐ The NPU decode just failed: the CPU's turn. In memory only. */
    @Volatile
    var trial = false
        private set

    /** ⚠ False: the failure behind [trial] followed a Cancel or a crash, which leaves the NPU in doubt (#154), so it counts for nothing. */
    @Volatile
    private var trialCounts = false

    /** ⭐ The CPU made the same bands: the person asked for such a picture, and the check stays quiet until a restart. */
    @Volatile
    private var bandsAreReal = false

    /** Decodes Android stopped for memory in a row, and the last one's process (an error is explained more than once). */
    private var kills = 0
    private var lastKill = 0

    /** ⚠ The NPU engine's name, whatever engine runs: with the GPU switch on, [DitEngine.URL] is another one. */
    fun load(context: Context) {
        failures = decode(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null), DitEngine.npuPin)
    }

    fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, "${DitEngine.npuPin}|$failures").apply()
    }

    internal fun decode(stored: String?, engine: String): Int =
        stored?.split('|')?.takeIf { it.size == 2 && it[0] == engine }?.get(1)?.toIntOrNull() ?: 0

    /**
     * ⚠ Pure but for what was learned: this launch decodes on the CPU. ⭐ [small]: it has the small decoder ([DitGpu.TAEQI21]), the one thing of
     * Qwen's that decodes on an NPU without a right fp16 unit. ⚠ After a failure that decoder runs on the CPU, 3.4 s on the S25.
     */
    internal fun onCpu(spec: ModelSpec?, caps: DeviceProbe.Caps, npu: Boolean = NPU_ON_V73, small: Boolean = false): Boolean =
        applies(spec, caps) && (!npu || (caps.ditNoHmx && !small) || cpuLearned || trial)

    /** ⚠ Pure: a launch with this `NM_DIT_BACKEND` decodes on the NPU (unset: everything does). */
    internal fun vaeOnNpu(backend: String?): Boolean = backend == null || "vae=HTP0" in backend

    internal fun applies(spec: ModelSpec?, caps: DeviceProbe.Caps): Boolean =
        spec?.family == Family.QWEN21 && caps.known && caps.arch in 73 until 75

    /**
     * ⚠ Pure: this render's decode began and did not end. ⚠ Not "VAE decode failed", which the engine also says in a run that
     * ends well (it goes on in smaller pieces).
     */
    internal fun decodeBroke(lines: List<String>): Boolean {
        val mine = lines.subList(lines.indexOfLast { "Req Rcvd" in it }.coerceAtLeast(0), lines.size)
        val began = mine.indexOfLast { DECODING.containsMatchIn(it) }
        return began >= 0 && mine.subList(began, mine.size).none { DECODED.containsMatchIn(it) }
    }

    private val DECODING = Regex("""decoding \d+ latents""")
    private val DECODED = Regex("""latent \d+ decoded""")

    /**
     * ⭐ A render that ended without a picture. The person's sentence when the NPU decode is why, else null. Idempotent.
     * ⚠ [exit] null: the process lives. Stopped by the app (Cancel) says nothing about the decode; killed for memory (137) only
     * the second time in a row, since the CPU decode needs less. [doubt]: the launch followed a Cancel or a crash.
     */
    @Synchronized
    internal fun failed(onNpu: Boolean, died: Boolean, exit: BackendProcess.Exit?, lines: List<String>, doubt: Boolean = false): String? {
        if (!onNpu || !decodeBroke(lines)) return null
        if (died) {
            if (exit == null || exit.byApp) return null
            if (exit.code == 137) {
                if (exit.pid != lastKill) { lastKill = exit.pid; kills++ }
                if (kills < 2) return null
            }
        }
        return toCpu("stopped", counts = !doubt)
    }

    /** ⭐ A finished picture in one colour ([flat]) or in bands. [doubt] as in [failed]. The person's sentence, or null when the decode is not the cause. */
    internal fun wrong(onNpu: Boolean, flat: Boolean, bands: Boolean, doubt: Boolean = false): String? = when {
        !flat && (!bands || bandsAreReal) -> null
        onNpu -> toCpu(if (flat) "gave a blank picture" else "gave a picture in bands", counts = !doubt)
        // ⚠ The CPU did the same: it was not the decode, so the NPU has it back.
        else -> { if (trial) { trial = false; if (!flat) bandsAreReal = true }; null }
    }

    private fun toCpu(what: String, counts: Boolean): String {
        trial = true
        trialCounts = counts
        // ⚠ "Run again" is what repeats the Run by itself, and [OpFailure] keeps 200 characters.
        return "this phone's NPU $what at the last stage. The app now does that stage on the CPU, which is slower: press Run again"
    }

    /** ⭐ The running engine still decodes on the NPU and must not: it is started again before the next render, whoever asks. */
    fun staleLaunch(onNpu: Boolean): Boolean = onNpu && (trial || cpuLearned)

    /** ⭐ A good picture of a Qwen launch on v73. On the NPU it clears the count; on the CPU after a [trial] it adds to it. */
    @Synchronized
    internal fun rendered(qwen: Boolean, onNpu: Boolean, save: () -> Unit) {
        if (!qwen) return
        val before = failures
        if (onNpu) {
            kills = 0
            failures = 0
        } else if (trial) {
            trial = false
            if (trialCounts) failures++
        }
        if (failures != before) save()
    }

    /**
     * ⚠ Pure: a hard edge across the picture at 1/4, 1/2 AND 3/4 of its height, as in #143. An edge is the mean grey step
     * between two rows over the median step of the rows around it. #143's picture: 2.0, 3.1, 2.6; the lowest of the three in
     * 45 good pictures: 1.05 at most. ⚠ Not "the bands look alike": in #143 they do not (correlation 0.14).
     */
    internal fun inBands(px: IntArray, w: Int, h: Int): Boolean {
        if (w < 64 || h < 128 || px.size < w * h) return false
        fun grey(p: Int) = 0.299 * ((p shr 16) and 0xFF) + 0.587 * ((p shr 8) and 0xFF) + 0.114 * (p and 0xFF)
        fun step(row: Int): Double {
            var s = 0.0
            for (x in 0 until w) s += kotlin.math.abs(grey(px[(row + 1) * w + x]) - grey(px[row * w + x]))
            return s / w
        }
        return (1..3).all { q ->
            val k = h * q / 4
            val edge = (k - 2..k).maxOf(::step)
            val near = ((k - 14 until k - 2) + (k + 1..k + 12)).map(::step).sorted()
            edge / ((near[11] + near[12]) / 2 + 0.5) >= EDGE
        }
    }

    private const val EDGE = 1.6

    @androidx.annotation.VisibleForTesting
    internal fun resetForTest() {
        failures = 0; trial = false; trialCounts = false; bandsAreReal = false; kills = 0; lastKill = 0
    }
}
