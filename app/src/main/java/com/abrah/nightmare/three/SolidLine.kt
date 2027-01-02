package com.abrah.nightmare.three

/** ⚠ Pure: what the 3D program says of itself, one line each, "@3d" in front ([SolidEngine]). Every other line is for the log alone. */
internal sealed interface SolidLine {
    data class Start(val version: Int) : SolidLine

    /**
     * ⭐ Stage [n] of [of] is about to load: it takes [needMb], and has [steps], 0 for none. [again]: the object is painted already and came out nearly
     * black, so this stage is run once more; the program can do without it.
     */
    data class Stage(val n: Int, val of: Int, val name: String, val needMb: Int, val steps: Int, val again: Boolean = false) : SolidLine {
        /** ⭐ For the run line, in the person's words ([com.abrah.nightmare.phaseText] has the other languages). A stage and its decoder are one. */
        val words: String get() = when (name.removeSuffix("_decode")) {
            "look" -> "reading the picture"
            "form" -> "finding the rough form"
            "shape" -> "building the shape"
            "colour" -> "adding the colours"
            else -> "finishing the 3D object"
        }
    }

    data class Step(val step: Int, val of: Int) : SolidLine
    data class Done(val triangles: Int, val bytes: Long) : SolidLine
    data class Error(val word: String, val reason: String) : SolidLine
    data object Alive : SolidLine

    companion object {
        const val VERSION = 1

        /** ⭐ Seconds of each stage, one whole run on an S25 Ultra (2027-01-01, 338 s). ⚠ For the bar's shares alone: another phone takes longer in all of them. */
        private val SECONDS = linkedMapOf(
            "look" to 9, "form" to 102, "form_decode" to 22, "shape" to 51, "shape_decode" to 46, "colour" to 32, "colour_decode" to 36, "mesh" to 37,
        )

        /**
         * ⭐ Seconds one more picture adds to a stage at 12 steps, [PER_PICTURE_S] in all, as the page says. Four pictures on the S25 Ultra took 446 s more than one
         * (784 and 338 s), by stage 10, 53, 47 and 50 a picture; the last two are a little less here, for the stages that took less in that run. ⚠ Before [ALL_MS], which reads it.
         */
        private val MORE = mapOf("look" to 10, "form" to 53, "shape" to 43, "colour" to 44)
        const val PER_PICTURE_S = 150
        val ALL_MS = allMs(SolidEngine.STEPS)

        /** ⭐ The whole run with [steps] and [pictures]: three of its stages take as long as their steps. */
        fun allMs(steps: Int, pictures: Int = 1): Long = SECONDS.keys.sumOf { msOf(it, steps, pictures) }

        private fun msOf(name: String, steps: Int, pictures: Int): Long {
            val ms = (SECONDS.getValue(name) + (MORE[name] ?: 0) * (pictures - 1)) * 1000L
            return if (name == "form" || name == "shape" || name == "colour") ms * steps / SolidEngine.STEPS else ms
        }

        /** ⭐ How long stage [name] takes with [steps] and [pictures], and how much comes after it; null for one this version does not know. */
        fun shareOf(name: String, steps: Int = SolidEngine.STEPS, pictures: Int = 1): Pair<Long, Long>? = if (name !in SECONDS) null else
            msOf(name, steps, pictures) to SECONDS.keys.dropWhile { it != name }.drop(1).sumOf { msOf(it, steps, pictures) }

        /** ⭐ Null for a log line and for a word this version does not know. ⚠ A line that is cut off is no line: a half number would be believed. */
        fun of(line: String): SolidLine? {
            val w = line.trimEnd().split(' ').filter { it.isNotEmpty() }
            if (w.size < 2 || w[0] != "@3d") return null
            fun num(key: String): Long? = w.firstOrNull { it.startsWith("$key=") }?.substringAfter('=')?.toLongOrNull()
            fun part(s: String?): Pair<Int, Int>? = s?.split('/')?.mapNotNull { it.toIntOrNull() }?.takeIf { it.size == 2 }?.let { it[0] to it[1] }
            return when (w[1]) {
                "start" -> num("version")?.let { Start(it.toInt()) }
                "stage" -> part(w.getOrNull(2))?.let { (n, of) ->
                    Stage(n, of, w.getOrNull(3) ?: return null, (num("need") ?: return null).toInt(), (num("steps") ?: return null).toInt(), again = num("again") == 1L)
                }
                "step" -> part(w.getOrNull(2))?.let { (i, of) -> Step(i, of) }
                // ⚠ A stage that ended moved on, and has nothing to show: the next one speaks for itself.
                "end" -> part(w.getOrNull(2))?.let { null }
                "alive" -> Alive
                "done" -> Done((num("triangles") ?: return null).toInt(), num("bytes") ?: return null)
                "error" -> Error(w.getOrNull(2) ?: "internal", w.drop(3).joinToString(" "))
                else -> null
            }
        }
    }
}
