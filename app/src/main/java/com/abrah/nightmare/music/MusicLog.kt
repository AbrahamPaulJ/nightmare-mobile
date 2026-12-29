package com.abrah.nightmare.music

import com.abrah.nightmare.RunFacts

/**
 * ⭐⭐ What the LIVE log says while a song is made: the same short lines for ACE-Step, XL, YuE2, its covers and Flash
 * (walkthrough 1.6.424, item 10). The engines' own lines go to the full log only ([RunFacts.engineLine]); Flash's
 * placement lines and ACE-Step's timings used to be copied into the live one.
 */
internal object MusicLog {

    /** Said when the same request was made before and its clip is still here. */
    const val KEPT = "made before with the same settings: the kept song is used"

    /** ⚠ Pure: an engine's `--device` as Run on names it. */
    fun where(device: String, int8: Boolean = false): String =
        if (!device.startsWith("HTP")) device else if (int8) "NPU INT8" else "NPU"

    /** ⚠ Pure: a song's params in the order every model's line has them; [how] is the model's own part. */
    fun params(r: MusicAudio.Request, how: String): List<String> = listOfNotNull(
        "${r.seconds} s", "${r.steps} steps", "seed ${r.seed}", how, RunFacts.loras(r.loras),
    )

    private val PLAN = Regex("""^(bpm|keyscale):\s*(\S.*)$""")

    /** ⚠ Pure: the planner's tempo or key ("bpm: 83", "keyscale: G minor") in words, or null for every other line. */
    fun planLine(line: String): String? {
        val (what, value) = PLAN.find(line.trim())?.destructured ?: return null
        val v = value.trim()
        if (v.equals("N/A", ignoreCase = true)) return null
        return if (what == "bpm") "the plan: $v bpm" else "the plan: $v"
    }

    /**
     * ⚠ Pure: the transcriber read the song and could not write it down (yue-ci patch 004: its beat slips more than once in four
     * bars, no downbeat, no key). Its other failures (a file, memory) have no "no score:" and keep their own message.
     */
    fun noScore(line: String): Boolean = line.startsWith("[Transcribe] FATAL: no score: ")

    /**
     * ⭐ How YuE2's notes were written, read from the engine's lines, one line for the full log: where, ms for a token of the score and of
     * the song (the reading of the prompt left out), what the NPU had mapped when it was full, and how often weights were mapped anew.
     * ⚠ The engine tells that count at 1, 2, 4, 8 and so on, so it is "at least".
     */
    class NotesFacts {
        private val prefill = HashMap<String, Double>()
        private val each = LinkedHashMap<String, Double>()
        private var fullAt: String? = null
        private var remaps: String? = null

        @Synchronized
        fun on(line: String) {
            PREFILL.find(line)?.let { prefill[it.groupValues[1]] = it.groupValues[2].toDouble() }
            WRITTEN.find(line)?.let { m ->
                val tokens = m.groupValues[2].toInt()
                if (tokens > 0) each[m.groupValues[1]] = (m.groupValues[3].toDouble() * 1000 - (prefill[m.groupValues[1]] ?: 0.0)) / tokens
            }
            FULL.find(line)?.let { fullAt = it.groupValues[1] }
            REMAPS.find(line)?.let { remaps = it.groupValues[1] }
        }

        @Synchronized
        fun words(where: String): String = listOfNotNull(
            "notes on $where",
            each["Score"]?.let { "${Math.round(it)} ms a score token" },
            each["Semantic"]?.let { "${Math.round(it)} ms a song token" },
            fullAt?.let { "$it MB mapped, then in turns" },
            remaps?.let { "at least $it remaps" },
        ).joinToString(", ")

        private companion object {
            val PREFILL = Regex("""^\[AR] (Score|Semantic) prefill: ([0-9.]+) ms""")
            val WRITTEN = Regex("""^\[AR] (Score|Semantic): (\d+) tokens over \d+ songs, \d+ steps, ([0-9.]+) s""")
            val FULL = Regex("""address space full at (\d+) MB""")
            val REMAPS = Regex("""let go of (\d+) slices so far""")
        }
    }

    /**
     * ⚠ Pure: the memory a process holds for itself, in bytes, from its `/proc` files [status] and [maps]: its own pages and what it shares with the
     * NPU (dma-buf mappings, which no Rss counts). The model file's pages are left out: Android takes those back when it needs them.
     */
    fun held(status: String, maps: Sequence<String>): Long =
        (Regex("""(?m)^RssAnon:\s+(\d+) kB""").find(status)?.groupValues?.get(1)?.toLong() ?: 0L) * 1024 +
            maps.filter { it.contains("dmabuf", ignoreCase = true) }.sumOf { l ->
                val (from, to) = l.substringBefore(' ').split('-')
                to.toLong(16) - from.toLong(16)
            }

    /** ⚠ Pure: what a finished [stage] did; null for one too short to say. */
    fun doneWords(stage: MusicAudio.Stage): String? = when (stage) {
        is MusicAudio.Stage.Planning -> if (stage.phase == 1) "planned the song" else "wrote the melody"
        MusicAudio.Stage.Encoding -> "read the description"
        MusicAudio.Stage.Scoring -> "wrote the score"
        is MusicAudio.Stage.Melody -> "wrote the melody"
        is MusicAudio.Stage.Composing -> "composed"
        is MusicAudio.Stage.Decoding -> "rendered the sound"
        MusicAudio.Stage.Writing -> null
    }

    /** ⭐ One line per stage as it ends, with its time: "composed in 12.3 s". */
    class StageClock(private val now: () -> Long = System::currentTimeMillis, private val say: (String) -> Unit) {
        private var words: String? = null
        private var since = 0L

        @Synchronized
        fun on(stage: MusicAudio.Stage) {
            val next = doneWords(stage)
            if (next == words) return
            end()
            words = next
            since = now()
        }

        @Synchronized
        fun end() {
            words?.let { say("$it in ${"%.1f".format(java.util.Locale.ROOT, (now() - since) / 1000.0)} s") }
            words = null
        }
    }
}
