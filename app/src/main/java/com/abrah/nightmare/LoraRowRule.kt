package com.abrah.nightmare

import android.content.Context

/**
 * ⭐⭐ The engine's old rule for a LoRA below v75, left out on an 8 Gen 2 (Abraham, 2027-01-01) until this phone's NPU stops in a run with one.
 * One stop puts the rule back until the app starts again, so "Run again" gives the picture; the second one, for as long as the engine is the same.
 *
 * The rule (`dit/107`, GitHub #176: Klein 9B with any LoRA stopped the NPU of an S23 Ultra) keeps a product whose input rows are over 65,535 bytes off the
 * matrix unit while a LoRA is live, and such a one then lands on the processor: 16,384 numbers a row in Klein 9B and Krea 2. The copy of those rows that
 * probably stopped it was replaced a day later (`dit/177`, `201`). What the rule costs, on the S25 held to v73 (2027-01-01): a Krea 2 edit 220 s a step
 * against 21, Klein 9B 149 and 172 s against 38 and 39 at 512x512.
 * ⚠ No real chip of that kind has run without it. ⚠ An engine older than `dit/329` does not know the switch and keeps the rule.
 */
object LoraRowRule {
    const val KEY = "GGML_HEXAGON_WIDE_ROW_RULE"
    private const val PREFS = "lora_row_rule"
    private const val STOPS = "stops"

    /**
     * ⚠ Pure: the chips it may be left out on, those the S25 was held to: v73 with the 16-bit matrix unit and 8 MB of fast memory (8 Gen 2, 7+ Gen 3). Not the
     * 8s chips: with 4 MB the LoRA's half (6.2 MB) does not fit anyway, and the 8-bit unit has not run such a row with a LoRA.
     */
    fun mayDrop(caps: DeviceProbe.Caps): Boolean =
        caps.known && caps.qualcomm && caps.arch == ModelCatalog.DIT_V73_MIN_ARCH && caps.vtcmMb >= 8 && !caps.ditNoHmx

    /** ⚠ Pure: what a DiT launch gets. */
    fun env(caps: DeviceProbe.Caps, holds: Boolean): Map<String, String> = if (!holds && mayDrop(caps)) mapOf(KEY to "0") else emptyMap()

    /** ⭐ Stopped once since the app started. ⚠ Not kept: one chance stop must not slow a phone for good, and the rule costs a factor of four to eleven. */
    @Volatile
    private var stoppedNow = false

    fun holds(context: Context): Boolean = stoppedNow || stops(context) >= 2

    /** ⚠ Counted for the engine they happened with: a new one is tried again. */
    private fun stops(context: Context): Int = prefs(context).getInt(STOPS + DitEngine.npuPin, 0)

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** ⚠ For tests: the app starts again. */
    internal fun restarted() { stoppedNow = false }

    /**
     * ⭐ The newest request has a LoRA: noted as the engine's lines come in ([BackendProcess]). ⚠ Not looked up afterwards: the app keeps 400 lines and one
     * step of Krea 2 in parts prints 550, so the line is gone long before a stop (the S25 held to v73, its NPU process ended on purpose, 2027-01-01).
     */
    @Volatile
    var loraInRequest = false
        private set

    fun line(text: String) {
        if (" Rcvd: P:" in text) loraInRequest = false else if (" - lora /" in text) loraInRequest = true
    }

    /**
     * ⚠ Pure: the NPU's process stopped or went silent (engine `dit/303`), in the engine's own words, and not while decoding: no LoRA is at work there, and a real
     * 8 Gen 3 stopped in a decode for other reasons.
     */
    fun stopped(launch: List<String>): Boolean =
        launch.any { l -> WORDS.any { it in l } } && launch.lastOrNull { "executing segment" in it }?.contains("vae executing segment") != true

    private val WORDS = listOf("the NPU process stopped", "dspqueue_read failed", "dspqueue_write failed", "the NPU has not answered for")

    /** ⭐ True when this run taught it, then the caller stops the engine. [dropped]: that launch ran without the rule. False stops a loop. */
    fun learn(context: Context, dropped: Boolean, launch: List<String>): Boolean {
        if (!dropped || !loraInRequest || holds(context) || !stopped(launch)) return false
        stoppedNow = true
        prefs(context).edit().putInt(STOPS + DitEngine.npuPin, stops(context) + 1).apply()
        return true
    }
}
