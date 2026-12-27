package com.abrah.nightmare.music

import android.content.Context
import com.abrah.nightmare.DeviceProbe
import java.util.Locale

/**
 * ⭐⭐ Where YuE2's notes are written on a chip that makes its sound in INT8 ([MusicNode.Route.INT8]). A note is one row through the model, which
 * the INT8 matrix unit does not take (it wants 5), so on the NPU it runs on the vector units, with the 2.2 GB of weights mapped in turns.
 * On an S25 held to an 8s chip's settings the processor was twice as fast: 55 to 69 ms a note against 125 to 148 (2026-12-27); the sound is the
 * other way round, 5 s against 106.
 *
 * ⚠⚠ An ESTIMATE for the real chips, no 8s phone has run YuE2: the processor should win by 1.1 to 2 times on an 8s Gen 3 (scaled from one tester's
 * ACE-Step song), and nothing is known of an 8s Gen 4 or a 7 Gen 4. So the first song is written on the processor, the NPU is timed once after
 * it ([probeJson]), and the phone keeps the faster side ([choose]).
 */
internal object YueNotes {
    enum class Side { CPU, NPU }

    /** ⚠ An estimate, not measured: the NPU has to be this much faster, since a probe of 4 steps is a rough one. */
    const val NPU_AT_MOST = 0.9

    /** 3 notes (25 a second, a little over so that the engine's rounding down keeps the third) and the step that closes them. */
    const val PROBE_SECONDS = "0.13"

    /** ⚠ An estimate: about 5 s on an S25 with loading. A phone that takes longer than this keeps the processor. */
    const val PROBE_MOST_MS = 60_000L

    private val PREFILL = Regex("""^\[AR] (?:Score|Semantic) prefill: (\d+) ms""")
    private val STEPS = Regex("""^\[AR] (?:Score|Semantic): .* (\d+) steps, [\d.]+ s \(([\d.]+) ms/step\)""")

    /** ⭐ What one run's notes took, from the engine's own lines. ⚠ Its "ms/step" holds the prefill too. */
    class Clock {
        var prefillMs = 0.0; private set
        var totalMs = 0.0; private set
        var steps = 0; private set
        val stepMs: Double get() = if (steps > 0) (totalMs - prefillMs) / steps else 0.0

        @Synchronized
        fun on(line: String) {
            PREFILL.find(line)?.let { prefillMs += it.groupValues[1].toDouble() }
            STEPS.find(line)?.let { val n = it.groupValues[1].toInt(); steps += n; totalMs += n * it.groupValues[2].toDouble() }
        }

        override fun toString(): String = String.format(Locale.ROOT, "%d steps of %.0f ms and %.1f s before them", steps, stepMs, prefillMs / 1000)
    }

    /** ⚠ Pure: the side for this phone: the NPU only when the song [cpu] wrote would have taken it under [NPU_AT_MOST] of that time by its [npu] probe. */
    fun choose(cpu: Clock, npu: Clock): Side =
        if (cpu.steps == 0 || npu.steps == 0) Side.CPU
        else if (npu.prefillMs + cpu.steps * npu.stepMs < NPU_AT_MOST * cpu.totalMs) Side.NPU else Side.CPU

    /** ⚠ Pure: the probe's request: [r] as it was sung, [PROBE_SECONDS] long. Its LoRAs only cost a merge and change no time. */
    fun probeJson(r: MusicAudio.Request): String = MusicAudio.yueRequestJson(r.copy(loras = emptyList()), PROBE_SECONDS)

    private const val PREFS = "yue_notes"
    private const val KEY = "side"

    /** One phone's and one engine's: settings carried to another phone, or a new engine, are timed again. */
    private fun stamp() = "${DeviceProbe.soc()} ${MusicEngine.YUE_BUILD} "

    /** This phone's side, null until it was timed. */
    fun sideOf(context: Context): Side? {
        val s = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)?.takeIf { it.startsWith(stamp()) } ?: return null
        return Side.entries.firstOrNull { it.name == s.removePrefix(stamp()) }
    }

    fun remember(context: Context, side: Side) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, stamp() + side.name).apply()
    }
}
