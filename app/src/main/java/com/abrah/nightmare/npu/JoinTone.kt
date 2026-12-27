package com.abrah.nightmare.npu

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * ⭐⭐ **The room does not stop at a join.** Every MiniMax H3 clip begins with 30 to 250 ms of digital near silence (about -95 dB), so where a
 * part or a continued clip begins, the room tone went out and came back. The quietest stretch before the join is laid under it until the new
 * part has a room of its own. Only added: nothing is cut, moved or made louder, and the length stays. Measured with `fill.py`, 2026-12-28.
 *
 * ⚠ Pure, and the same answer for the same sounds: a part joined again after a resume gets the same tone.
 */
internal object JoinTone {

    // ⚠ Times are in blocks of 10 ms: long enough for a steady level, short enough to find the hole's end.
    private const val BLOCKS_A_SECOND = 100

    /** Only the last 1.5 s: the room as it sounds at the join, not at another place earlier in the film. */
    private const val PAST = 150

    /** 120 ms fits between two words, and is long enough that its repeats are not heard as a buzz. */
    private const val BED = 12

    /** Below -80 dB it is no room but the silent start of the part before. */
    private const val SILENT_DB = -80.0

    /** Above -50 dB the quietest stretch can be speech, and repeating it would be heard: a voice was at -41 and -45 dB there, six rooms at -56 to -65 (2026-12-28). */
    private const val LOUD_DB = -50.0

    /** The new part has its room when it is within 6 dB of the old one: two rooms are never quite as loud. */
    private const val UNDER_DB = 6.0

    /** For 50 ms: a click or the first sound of a word in the hole is not the room yet. */
    private const val HOLD = 5

    /** A hole under 20 ms is not heard. */
    private const val SHORT = 2

    /** Looked for in the first 800 ms: a part still quieter then is a quieter place, and the tone glides out over all of them. */
    private const val LOOK = 80

    /** From 30 ms before the join, so that the tone is whole when the old sound goes. */
    private const val LEAD = 3

    /** 40 ms from one copy of the stretch into the next, at equal power: no click and no dip. */
    private const val LAP = 4

    /** Out over 80 ms once the new part has its own room. */
    private const val OUT = 8

    /** The sound to add: [samples] interleaved by channel, the first of them [lead] sound frames before the join. */
    class Tone(val lead: Int, private val channels: Int, val samples: FloatArray) {
        val frames: Int get() = samples.size / channels

        /** What to add [i] sound frames after the join (before it: negative). */
        fun at(i: Long, channel: Int): Float {
            val k = i + lead
            return if (k < 0 || k >= frames) 0f else samples[k.toInt() * channels + channel]
        }
    }

    /** How many sound frames before the join [of] wants. */
    fun before(rate: Int): Int = PAST * (rate / BLOCKS_A_SECOND)

    /** How many of the new part [of] looks at. */
    fun after(rate: Int): Int = (LOOK + HOLD) * (rate / BLOCKS_A_SECOND)

    /**
     * The room tone for one join, or null when it needs none. [past]: the film up to the join ([before]), [next]: the new part's own sound from
     * its first sample ([after]), as much of it as is heard. ⚠ One level, one stretch and one gain for all channels: the room keeps its place.
     */
    fun of(past: FloatArray, next: FloatArray, rate: Int, channels: Int): Tone? {
        val b = rate / BLOCKS_A_SECOND
        if (b <= 0 || channels <= 0) return null
        val was = powers(past, b, channels)
        val now = powers(next, b, channels)
        if (now.isEmpty()) return null

        var bed = -1
        var room = Double.MAX_VALUE
        for (i in 0..was.size - BED) {
            val stretch = was.copyOfRange(i, i + BED)
            if (stretch.any { it < power(SILENT_DB) }) continue
            val p = stretch.average()
            if (p < room) { room = p; bed = i }
        }
        if (bed < 0 || room > power(LOUD_DB)) return null

        val enough = room * power(-UNDER_DB)
        val hole = (0 until minOf(LOOK, now.size - HOLD + 1)).firstOrNull { k -> (k until k + HOLD).all { now[it] >= enough } }
        if (hole != null && hole < SHORT) return null

        // ⚠ Never past the part's own end: the tone goes out inside a short part too.
        val end = (if (hole != null) minOf(hole + OUT, now.size) else minOf(LOOK, now.size)) * b
        val out = if (hole != null) end - hole * b else end
        val lead = LEAD * b
        val need = lead + end
        val size = BED * b
        val lap = LAP * b
        val tone = FloatArray(need * channels)
        var at = 0
        while (at < need) {
            for (i in 0 until minOf(size, need - at)) {
                val copy = when {
                    i < lap -> rise(i, lap)
                    i >= size - lap -> rise(size - 1 - i, lap)
                    else -> 1.0
                }
                for (c in 0 until channels) tone[(at + i) * channels + c] += (past[(bed * b + i) * channels + c] * copy).toFloat()
            }
            at += size - lap
        }
        for (i in 0 until need) {
            var g = 1.0
            if (i < lead) g *= rise(i, lead)
            if (i >= need - out) g *= cos(share(i - (need - out), out))
            if (g != 1.0) for (c in 0 until channels) tone[i * channels + c] = (tone[i * channels + c] * g).toFloat()
        }
        return Tone(lead, channels, tone)
    }

    /** Equal power: the square of this one and of the one that goes out make 1. */
    private fun rise(i: Int, n: Int) = sin(share(i, n))

    private fun share(i: Int, n: Int) = i.toDouble() / (n - 1).coerceAtLeast(1) * PI / 2

    private fun power(db: Double) = 10.0.pow(db / 10)

    /** The mean square of each whole block of [b] sound frames, over all channels. */
    private fun powers(s: FloatArray, b: Int, channels: Int): DoubleArray {
        val n = b * channels
        return DoubleArray(s.size / n) { k ->
            var sum = 1e-12 * n
            for (i in k * n until (k + 1) * n) sum += s[i].toDouble() * s[i]
            sum / n
        }
    }
}
