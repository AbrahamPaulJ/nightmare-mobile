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
 * ⭐ ONE part drifts too when it starts from a picture: 15 clips of 3 photos ended at 83 to 93 % of their first frame's
 * brightness (the authors' code with our weights, 2026-12-25), a tester's at 54 % (GitHub #224). From words there was nothing
 * to hold (101 %). So one part is held on the 5B's node, from a picture only ([holds], [holdFile]), by [WanHold].
 */
object WanParts {
    const val PARTS = "parts"
    const val PART_PROMPTS = "part_prompts"
    const val KEEP_COLOURS = "keep_colours"
    const val MAX = 10

    val KNOBS = setOf(PARTS, PART_PROMPTS, KEEP_COLOURS)

    /**
     * ⭐⭐ MiniMax H3's parts go on from LATENTS (`dit/301`, engine interface 113; measured 2026-12-28): the last [HELD] frames of a part, picture
     * and sound, are the first ones of the next and are held through every step. So a later part shows its frames from [HELD] on, and
     * takes no start picture. It happens by itself: every part but the last is asked for its latents, and when part 1 comes back without
     * them (an older engine) the film is joined as Wan's are. ⚠ [KEEP_COLOURS] does nothing then: it changes frames, and the next part does
     * not start from frames, so every join would show a step. The wall of the test clip did not drift without it.
     */
    const val HELD = 5

    /** ⚠ Pure: the frames of a film of [parts] parts of [frames] each: a later part repeats one frame of the film, or [HELD] when it [goesOn]. */
    fun filmFrames(parts: Int, frames: Int, goesOn: Boolean): Int = frames + (parts - 1) * (frames - if (goesOn) HELD else 1)

    /** ⚠ Pure: whether a [type] node's parts go on from latents ([HELD]) with an engine of [engine]. For the page; the run asks the engine itself. */
    fun goesOn(type: String, engine: Int = com.abrah.nightmare.DitEngine.INTERFACE): Boolean = type == H3Node.name && engine >= 113

    /**
     * ⭐ Pure: whether [KEEP_COLOURS] has anything to do on a [type] node's clip: with several parts that do not go on from latents ([goesOn]), and with one
     * part only on the 5B's node when a [picture] starts it. ⚠ The 14B, the NSFW 1.3B and MiniMax H3 were not measured
     * with one part, so theirs stays as the model made it. ⚠ Turbo was; with FastWan, on the same node, it was not.
     */
    fun holds(type: String, parts: Int, picture: Boolean, goesOn: Boolean = goesOn(type)): Boolean =
        (parts > 1 && !goesOn) || (picture && type == WanVideoNode.name)

    /** ⭐ [holds] for a [node] on the page, by its own Parts and wires. */
    fun holds(node: com.abrah.nightmare.Node): Boolean = holds(node.type, countOf(node.params), node.inputs["image"] != null)

    /**
     * ⭐ The mark a run of one part leaves beside where sampler [id] ran ([com.abrah.nightmare.canvas.Result.ranOn]): "true"
     * held, "false" switched off. ⚠ A clip made before one part was held has none, so its Info does not claim it was.
     */
    fun mark(id: String): String = "$id#colours"

    /** ⭐ …and what [mark] says for a clip whose parts went on from latents: the switch did nothing, so its Info does not name it. */
    const val WENT_ON = "latents"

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

    /**
     * ⭐ In place: each channel of [rgb] moved from [cur] towards [anchor]: `(x - mean) * gain + target`, the gain the
     * ratio of spreads held to 1/[MAX_GAIN]..[MAX_GAIN], the target mean the anchor's within [MAX_SHIFT] of [cur]'s.
     */
    fun match(rgb: ByteArray, cur: Stats, anchor: Stats) {
        val gain = FloatArray(3) { c ->
            if (cur.sd[c] < 1f) 1f else (anchor.sd[c] / cur.sd[c]).coerceIn(1f / MAX_GAIN, MAX_GAIN)
        }
        val target = FloatArray(3) { c ->
            val room = MAX_SHIFT * maxOf(anchor.mean[c], 8f)
            cur.mean[c] + (anchor.mean[c] - cur.mean[c]).coerceIn(-room, room)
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
     * Several parts'; one part has [WanHold].
     */
    class Lock(private val anchor: Stats) {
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
            match(rgb, sm, anchor)
        }
    }

    /**
     * ⭐ A one-part clip's frame file held in place: [frames] frames of [w]x[h] packed RGB after a [header]. ⚠ One frame in
     * memory at a time (2.7 MB at 1280x704), never the clip (327 MB for 121 frames). ⚠ A file left half way is neither the
     * model's frames nor held ones: the caller deletes it. [step] is asked before each frame and throws to stop.
     */
    fun holdFile(raw: java.io.File, header: Int, w: Int, h: Int, frames: Int, step: () -> Unit = {}) {
        val buf = ByteArray(w * h * 3)
        val hold = WanHold(w, h)
        java.io.RandomAccessFile(raw, "rw").use { f ->
            for (k in 0 until frames) {
                step()
                val at = header + k.toLong() * buf.size
                f.seek(at)
                f.readFully(buf)
                hold.apply(buf)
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
