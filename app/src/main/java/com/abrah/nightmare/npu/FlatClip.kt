package com.abrah.nightmare.npu

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐⭐ GitHub #219 (the owner's call 3, 2026-12-24): a video whose frames all came out ONE flat colour, seen after the render. The
 * 7 Gen 4's clip was a few KB of one colour, and the report said "decode check: nothing to redo": the engine's static check
 * (`dit/159`) counts clipped cells that jump, and a flat frame has neither.
 *
 * Read from the engine's own frame file (`.nmv`, [WanVideoNode]), before the encoder touches it, so no encoder noise. A few frames
 * ([sampled]: first, quarter, middle, three quarters, last), every [STEP]-th pixel. A frame is flat when, per channel, the spread
 * between its 0.1st and 99.9th percentile is at most [SPREAD] of 255. ⚠ A clip is reported only when EVERY sampled frame is flat
 * AND they are one colour ([SAME]): a person may ask for a black or white clip, so a dark scene with any detail, or a fade, is not
 * this, and the words say what was seen, never that the person did wrong.
 */
internal object FlatClip {

    /** Per channel, 0.1st to 99.9th percentile, of 255: a flat frame is within this. */
    const val SPREAD = 4

    /** Per channel, the sampled frames' mean colours may differ by this much and still be "one colour". */
    const val SAME = 2

    /** Every this-many-th pixel of a frame is read. */
    const val STEP = 7

    private const val MAGIC = "NMV1"
    private const val HEADER_BYTES = 20

    /** One frame: flat or not, and its mean colour. */
    data class Look(val flat: Boolean, val rgb: List<Int>)

    /** What was seen: the colour every sampled frame is, and how many of how many frames were read. */
    data class Seen(val rgb: List<Int>, val checked: Int, val frames: Int) {
        val colour: String get() = rgb.joinToString(", ")

        /** ⭐ The report's words, in place of "nothing to redo" ([com.abrah.nightmare.ErrorReport]). */
        val report: String get() = "every frame checked is one flat colour (RGB $colour; $checked of $frames frames read)"
    }

    /** ⚠ Pure: which frames of a [count]-frame clip are read. */
    fun sampled(count: Int): List<Int> =
        if (count <= 0) emptyList() else listOf(0, count / 4, count / 2, (3 * count) / 4, count - 1).distinct()

    /** ⚠ Pure: one RGB8 frame's [Look]. */
    fun look(rgb: ByteArray): Look {
        val hist = Array(3) { IntArray(256) }
        val sum = LongArray(3)
        var n = 0
        var p = 0
        val pixels = rgb.size / 3
        while (p < pixels) {
            for (c in 0..2) {
                val v = rgb[p * 3 + c].toInt() and 0xFF
                hist[c][v]++
                sum[c] += v
            }
            n++
            p += STEP
        }
        if (n == 0) return Look(false, listOf(0, 0, 0))
        val trim = n / 1000
        val flat = (0..2).all { c -> percentile(hist[c], n - 1 - trim) - percentile(hist[c], trim) <= SPREAD }
        return Look(flat, (0..2).map { c -> ((sum[c] + n / 2) / n).toInt() })
    }

    /** ⚠ Pure: the value at rank [rank] (0-based) of a histogram. */
    private fun percentile(h: IntArray, rank: Int): Int {
        var seen = 0
        for (v in 0..255) {
            seen += h[v]
            if (seen > rank) return v
        }
        return 255
    }

    /** ⚠ Pure: the colour every look is, when all are flat and one colour; else null. */
    fun verdict(looks: List<Look>, frames: Int): Seen? {
        if (looks.isEmpty() || looks.any { !it.flat }) return null
        val first = looks.first().rgb
        if (looks.any { l -> (0..2).any { c -> kotlin.math.abs(l.rgb[c] - first[c]) > SAME } }) return null
        return Seen(first, looks.size, frames)
    }

    /** ⭐ The engine's frame file read and judged; null when it is not one flat colour, or cannot be read. Never throws. */
    fun check(raw: File): Seen? = runCatching {
        RandomAccessFile(raw, "r").use { f ->
            val head = ByteArray(HEADER_BYTES).also { f.readFully(it) }
            if (String(head, 0, 4, Charsets.US_ASCII) != MAGIC) return null
            val ints = ByteBuffer.wrap(head, 4, 16).order(ByteOrder.LITTLE_ENDIAN)
            val w = ints.int
            val h = ints.int
            val count = ints.int
            if (w <= 0 || h <= 0 || count <= 0) return null
            val frame = ByteArray(w * h * 3)
            val looks = sampled(count).map { k ->
                f.seek(HEADER_BYTES + k.toLong() * frame.size)
                f.readFully(frame)
                look(frame)
            }
            verdict(looks, count)
        }
    }.getOrNull()
}
