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
 * ⭐ The rule agreed with the engine side (`notes/gh219-7gen4-black-video-2026-12-24.md` §7, the engine's `dit/250`): in every
 * channel, all pixels of all frames read stay within [SPREAD] of 255 levels (no detail AND no change between frames). Read from
 * the engine's own frame file (`.nmv`, [WanVideoNode]) before the encoder touches it, so there is no encoder noise to allow for,
 * and every pixel of the frames read ([sampled]: first, quarter, middle, three quarters, last). ⚠ No trim: a black clip with one
 * small star in it is not flat, as the engine sees it. ⚠ A clip a person asked to be one colour reports it too, so the words say
 * what came out ("came out as one colour"), never that it failed or that the person did wrong.
 * ⚠ Cost: the first frame with any detail ends the read, so an ordinary clip costs one frame (2.7 MB at 1280x704); a flat one, five.
 */
internal object FlatClip {

    /** Per channel, max minus min over every pixel of every frame read: one colour is within this, of 255. */
    const val SPREAD = 2

    private const val MAGIC = "NMV1"
    private const val HEADER_BYTES = 20

    /** What was seen: the colour every frame read is, and how many of how many frames were read. */
    data class Seen(val rgb: List<Int>, val checked: Int, val frames: Int) {
        val colour: String get() = rgb.joinToString(", ")

        /** ⭐ The report's words, in place of "nothing to redo" ([com.abrah.nightmare.ErrorReport]). */
        val report: String get() = "every frame checked came out as one colour (RGB $colour; $checked of $frames frames read)"
    }

    /** ⚠ Pure: which frames of a [count]-frame clip are read. */
    fun sampled(count: Int): List<Int> =
        if (count <= 0) emptyList() else listOf(0, count / 4, count / 2, (3 * count) / 4, count - 1).distinct()

    /** ⭐ The running min, max and sum per channel of the frames read so far ([take]). */
    class Range {
        val min = IntArray(3) { 255 }
        val max = IntArray(3)
        private val sum = LongArray(3)
        private var n = 0L

        /** ⚠ Pure: one RGB8 frame added; false as soon as a channel spreads past [SPREAD] (the clip is not one colour). */
        fun take(rgb: ByteArray): Boolean {
            var i = 0
            while (i + 2 < rgb.size) {
                for (c in 0..2) {
                    val v = rgb[i + c].toInt() and 0xFF
                    if (v < min[c]) min[c] = v
                    if (v > max[c]) max[c] = v
                    sum[c] += v
                }
                n++
                if (max[0] - min[0] > SPREAD || max[1] - min[1] > SPREAD || max[2] - min[2] > SPREAD) return false
                i += 3
            }
            return true
        }

        val flat: Boolean get() = n > 0 && (0..2).all { max[it] - min[it] <= SPREAD }

        /** The mean colour, rounded. */
        val rgb: List<Int> get() = (0..2).map { c -> if (n == 0L) 0 else ((sum[c] + n / 2) / n).toInt() }
    }

    /** ⭐ The engine's frame file read and judged; null when it is not one colour, or cannot be read. Never throws. */
    fun check(raw: File): Seen? = runCatching { read(raw) }.getOrNull()

    private fun read(raw: File): Seen? {
        RandomAccessFile(raw, "r").use { f ->
            val head = ByteArray(HEADER_BYTES)
            f.readFully(head)
            if (String(head, 0, 4, Charsets.US_ASCII) != MAGIC) return null
            val ints = ByteBuffer.wrap(head, 4, 16).order(ByteOrder.LITTLE_ENDIAN)
            val w = ints.int
            val h = ints.int
            val count = ints.int
            if (w <= 0 || h <= 0 || count <= 0) return null
            val frame = ByteArray(w * h * 3)
            val range = Range()
            val frames = sampled(count)
            for (k in frames) {
                f.seek(HEADER_BYTES + k.toLong() * frame.size)
                f.readFully(frame)
                if (!range.take(frame)) return null
            }
            return if (range.flat) Seen(range.rgb, frames.size, count) else null
        }
    }
}
