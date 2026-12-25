package com.abrah.nightmare.npu

/**
 * ⭐⭐ A Wan clip made in PARTS (the user's ask, 2026-10-27: testers chained Wan 2.2 Turbo nodes by hand through
 * `last_frame` and the clip went darker each time): up to [MAX] parts of the node's Seconds each, every part starting
 * on the last frame of the one before, a prompt per part ([promptsFor]), joined in one file by
 * [WanVideoNode.runClip]. The 5B and the 14B; Motion transfer has its own parts ([WanFun.partsOf]).
 *
 * ⚠⚠ The drift is the MODEL's, not the codec's: the tester's 3-part clip went from a mean of 71 to ~25 (R/G 1.15 to
 * 2.0), while 8 round trips of its first frame through TAEHV moved it 1.2 (PC, 2026-10-27, `docs/VIDEO-GGML.md` §10).
 * Each part drifts a little and the next starts from that, so it compounds. [Lock] holds every frame's per-channel
 * mean and spread to the first frame's, gently ([MAX_GAIN], [MAX_SHIFT]), so the start frame each part continues
 * from is the first part's colour and the compounding stops. A switch, on by default ([KEEP_COLOURS]): a clip meant
 * to get darker turns it off.
 *
 * ⭐ ONE part drifts too when it starts from a picture: Turbo's clips ended at 83 to 93 % of their first frame's
 * brightness, and at 98 to 100 % held, with no more flicker (15 clips of 3 photos, the
 * authors' code with our weights, 2026-12-25). From words there was nothing to
 * hold (101 %). So one part is held on the 5B's node, from a picture only ([holds], [holdFile]), and only against drift:
 * a clip that really changes its light is left alone ([driftWeight]).
 */
object WanParts {
    const val PARTS = "parts"
    const val PART_PROMPTS = "part_prompts"
    const val KEEP_COLOURS = "keep_colours"
    const val MAX = 10

    val KNOBS = setOf(PARTS, PART_PROMPTS, KEEP_COLOURS)

    /**
     * ⭐ Pure: whether [KEEP_COLOURS] has anything to do on a [type] node's clip: always with several parts, and with one
     * part only on the 5B's node when a [picture] starts it. ⚠ The 14B, the NSFW 1.3B and MiniMax H3 were not measured
     * with one part, so theirs stays as the model made it. ⚠ Turbo was; with FastWan, on the same node, it was not.
     */
    fun holds(type: String, parts: Int, picture: Boolean): Boolean =
        parts > 1 || (picture && type == WanVideoNode.name)

    /** ⭐ [holds] for a [node] on the page, by its own Parts and wires. */
    fun holds(node: com.abrah.nightmare.Node): Boolean = holds(node.type, countOf(node.params), node.inputs["image"] != null)

    /**
     * ⭐ The mark a run of one part leaves beside where sampler [id] ran ([com.abrah.nightmare.canvas.Result.ranOn]): "true"
     * held, "false" switched off. ⚠ A clip made before one part was held has none, so its Info does not claim it was.
     */
    fun mark(id: String): String = "$id#colours"

    fun countOf(p: Map<String, String>): Int = (p[PARTS]?.toIntOrNull() ?: 1).coerceIn(1, MAX)

    /**
     * ⭐ Pure: each part's prompt. Part 1 is the wired Prompt node's; part k is line k-1 of [lines], and a blank or
     * missing line repeats the part before, so leaving the box empty runs one prompt throughout.
     */
    fun promptsFor(main: String, lines: String?, n: Int): List<String> {
        val ls = lines.orEmpty().lines()
        val out = ArrayList<String>(n)
        out += main
        for (i in 1 until n) {
            val l = ls.getOrNull(i - 1)?.trim().orEmpty()
            out += if (l.isEmpty()) out[i - 1] else l
        }
        return out
    }

    enum class Source { MAIN, LINE, REPEAT }

    class Row(val part: Int, val source: Source, val text: String)

    /** [rows] one per part; [unused] the non-blank lines past the last part, which no part reads; [needed] the Parts that reads them all. */
    class Readout(val rows: List<Row>, val unused: Int, val needed: Int)

    /**
     * ⚠ Pure: what each of [n] parts runs with and where it came from, the rule [promptsFor] applies, for the box's
     * live readout (`canvas.PartPromptsNote`). Texts are shortened to a line's worth.
     */
    fun readout(main: String, lines: String?, n: Int): Readout {
        val ls = lines.orEmpty().lines().map { it.trim() }
        fun short(s: String) = s.trim().replace(Regex("\\s+"), " ").let { if (it.length > 60) it.take(57).trimEnd() + "..." else it }
        val rows = (1..n).map { k ->
            when {
                k == 1 -> Row(1, Source.MAIN, short(main))
                ls.getOrNull(k - 2).isNullOrEmpty() -> Row(k, Source.REPEAT, "")
                else -> Row(k, Source.LINE, short(ls[k - 2]))
            }
        }
        val unused = ls.drop((n - 1).coerceAtLeast(0)).count { it.isNotEmpty() }
        val needed = (ls.indexOfLast { it.isNotEmpty() } + 2).coerceIn(n, MAX)
        return Readout(rows, unused, needed)
    }

    /** Per-channel mean and standard deviation of an RGB frame, 0..255. */
    class Stats(val mean: FloatArray, val sd: FloatArray)

    /** ⚠ Pure: [Stats] of packed RGB, every [stride]-th pixel (a frame's statistics need far fewer than all). */
    fun stats(rgb: ByteArray, stride: Int = 4): Stats {
        val sum = DoubleArray(3)
        val sq = DoubleArray(3)
        var n = 0
        var i = 0
        val step = 3 * stride
        while (i + 2 < rgb.size) {
            for (c in 0 until 3) {
                val v = (rgb[i + c].toInt() and 0xFF).toDouble()
                sum[c] += v; sq[c] += v * v
            }
            n++
            i += step
        }
        val mean = FloatArray(3) { (sum[it] / n).toFloat() }
        val sd = FloatArray(3) { kotlin.math.sqrt(maxOf(0.0, sq[it] / n - (sum[it] / n) * (sum[it] / n))).toFloat() }
        return Stats(mean, sd)
    }

    /** ⚠ The most a frame's spread is scaled, either way: a frame meant to look different is nudged, never repainted. */
    const val MAX_GAIN = 1.25f

    /** ⚠ The most a channel's mean moves, as a share of the first frame's mean (the tester's worst part drifted 29%). */
    const val MAX_SHIFT = 0.4f

    /** ⭐ A change up to this share is drift ([driftWeight]; 4 to 15.5 % in 30 clips of 3 photos, 2026-12-26); from twice it, none. */
    const val DRIFT = 0.2f

    /**
     * ⭐ Pure: how much of [match] a frame of ONE part gets: 1 up to [DRIFT], 0 from twice that on, by the channel that
     * changed most, in levels, against the first frame's brightest channel. ⚠ Not each against itself: a photo's dark channel
     * drifts by 9 levels of 15, which let the hold go on the clip that drifts most (98.5 % back to 83.3 %, measured).
     * ⚠⚠ A scene that really gets darker is not drift: held, a clip from a white wall that turns to a room
     * (mean 230 to 140) had its black lifted to 118. ⚠ One weight for the three channels, or a colour cast comes in.
     */
    fun driftWeight(cur: Stats, anchor: Stats): Float {
        val most = (0 until 3).maxOf { kotlin.math.abs(anchor.mean[it] - cur.mean[it]) }
        return (2f - most / maxOf(anchor.mean.max(), 8f) / DRIFT).coerceIn(0f, 1f)
    }

    /**
     * ⭐ In place: each channel of [rgb] moved from [cur] towards [anchor]: `(x - mean) * gain + target`, the gain the
     * ratio of spreads held to 1/[MAX_GAIN]..[MAX_GAIN], the target mean the anchor's within [MAX_SHIFT] of [cur]'s.
     * [weight] is the share of both that is done; at 0 the frame is left as it is.
     */
    fun match(rgb: ByteArray, cur: Stats, anchor: Stats, weight: Float = 1f) {
        if (weight <= 0f) return
        val gain = FloatArray(3) { c ->
            val g = if (cur.sd[c] < 1f) 1f else (anchor.sd[c] / cur.sd[c]).coerceIn(1f / MAX_GAIN, MAX_GAIN)
            if (weight >= 1f) g else 1f + (g - 1f) * weight
        }
        val target = FloatArray(3) { c ->
            val room = MAX_SHIFT * maxOf(anchor.mean[c], 8f)
            val shift = (anchor.mean[c] - cur.mean[c]).coerceIn(-room, room)
            cur.mean[c] + if (weight >= 1f) shift else shift * weight
        }
        // ⭐ Worked out once for each of the 256 levels, not for each of the frame's millions of values: the same bytes.
        val to = Array(3) { c -> ByteArray(256) { v -> Math.round((v - cur.mean[c]) * gain[c] + target[c]).coerceIn(0, 255).toByte() } }
        val (r, g, b) = to
        var i = 0
        while (i + 2 < rgb.size) {
            rgb[i] = r[rgb[i].toInt() and 0xFF]
            rgb[i + 1] = g[rgb[i + 1].toInt() and 0xFF]
            rgb[i + 2] = b[rgb[i + 2].toInt() and 0xFF]
            i += 3
        }
    }

    /**
     * ⭐ The whole clip held to its first frame's colour. The statistics it corrects from are smoothed over frames
     * ([SMOOTHING]): a hand crossing the frame changes them for a moment, and following that would flicker.
     * [driftOnly]: a change too large to be drift is left alone ([driftWeight]). One part's; several parts are held as before.
     */
    class Lock(private val anchor: Stats, private val driftOnly: Boolean = false) {
        private var seen: Stats? = null

        /**
         * ⚠⚠ At every join: the new part's first frame is corrected by its OWN statistics. Smoothed across the join, a
         * part that came out 17 brighter than the frame it started from flashed and faded over 6 frames (S25, the
         * tester's 3 parts, 2026-10-27: 67.3 → 84.7 → 78.8 → 74.7 … 67.9): the smoothing's lag, not the model's.
         */
        fun restart() {
            seen = null
        }

        fun apply(rgb: ByteArray) {
            val s = stats(rgb)
            val prev = seen
            val sm = if (prev == null) s else Stats(
                FloatArray(3) { prev.mean[it] + SMOOTHING * (s.mean[it] - prev.mean[it]) },
                FloatArray(3) { prev.sd[it] + SMOOTHING * (s.sd[it] - prev.sd[it]) },
            )
            seen = sm
            match(rgb, sm, anchor, if (driftOnly) driftWeight(sm, anchor) else 1f)
        }
    }

    /**
     * ⭐ A one-part clip's frame file held in place: [frames] frames of [w]x[h] packed RGB after a [header]. ⚠ One frame in
     * memory at a time (2.7 MB at 1280x704), never the clip (327 MB for 121 frames). ⚠ A file left half way is neither the
     * model's frames nor held ones: the caller deletes it. [step] is asked before each frame and throws to stop.
     */
    fun holdFile(raw: java.io.File, header: Int, w: Int, h: Int, frames: Int, step: () -> Unit = {}) {
        val buf = ByteArray(w * h * 3)
        var lock: Lock? = null
        java.io.RandomAccessFile(raw, "rw").use { f ->
            for (k in 0 until frames) {
                step()
                val at = header + k.toLong() * buf.size
                f.seek(at)
                f.readFully(buf)
                val l = lock ?: Lock(stats(buf), driftOnly = true).also { lock = it }
                l.apply(buf)
                f.seek(at)
                f.write(buf)
            }
            // ⚠ On the disk before the caller's marker vouches for them: a phone that dies between the two must not leave a
            // marker over frames that are half held.
            f.fd.sync()
        }
    }

    /** ⚠ How far each frame's statistics move the smoothed ones: 0.3, about a third of a second at 24 fps. */
    const val SMOOTHING = 0.3f
}
