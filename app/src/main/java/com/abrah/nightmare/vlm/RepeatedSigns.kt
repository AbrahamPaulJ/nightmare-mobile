package com.abrah.nightmare.vlm

/**
 * ⭐⭐ TG-100 (an 8 Gen 3): Describe wrote the same few Chinese signs and scraps of words, over and over, from its first word on, and the app offered it as
 * the prompt. An NPU that calculates wrongly fails with no error, so the words are looked at as they come ([add], in pieces cut anywhere).
 *
 * [found]: [ROW] signs in a row with nothing between them, at most [KINDS] different. A sign is one Chinese, Japanese or Korean letter, a scrap of another
 * script stuck between them, or "!", full-width too (this model family's word number 0, what is picked when every number is 0 or none is one).
 * ⚠ Only a row that begins within the first [HEAD] characters: TG-100 was wrong from its first word, and a model that falls into a loop after a good
 * answer has its good words kept.
 * ⚠ A space, a line break, a comma, any other mark or a digit begins a new row: tag lists, tables, layouts, code, verses and a model that repeats its tags
 * (which the clean-up mends) all have them. Garbage with marks between its signs is therefore not seen; a real answer called garbage would cost more.
 */
internal class RepeatedSigns {
    /** Each sign, and how many characters had come before its end. */
    private val row = ArrayDeque<Pair<String, Int>>()
    private var come = 0
    private val word = StringBuilder()

    /** What was seen, for the log, or null. ⚠ Counts alone: no word of an answer goes into a log. */
    @Volatile
    var found: String? = null
        private set

    fun add(part: String) {
        if (found != null) return
        part.codePoints().forEach { c ->
            come++
            when {
                isSign(c) -> { endWord(); sign(String(Character.toChars(c))) }
                Character.isLetter(c) -> word.appendCodePoint(c)
                else -> { word.setLength(0); row.clear() }
            }
        }
    }

    private fun endWord() {
        if (word.isEmpty()) return
        sign(word.toString())
        word.setLength(0)
    }

    private fun sign(s: String) {
        if (found != null) return
        row.addLast(s to come)
        if (row.size > ROW) row.removeFirst()
        if (row.size == ROW && row.first().second <= HEAD) row.distinctBy { it.first }.size.let { if (it <= KINDS) found = "$ROW in a row, $it different" }
    }

    companion object {
        const val ROW = 48
        const val KINDS = 4
        const val HEAD = 200

        private val SCRIPTS = setOf(
            Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL,
        )

        // ⚠ The long-vowel mark belongs to both kana, so to no script.
        private fun isSign(c: Int) = c == '!'.code || c == '！'.code || c == 'ー'.code || Character.isLetter(c) && Character.UnicodeScript.of(c) in SCRIPTS
    }
}
