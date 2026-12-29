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
