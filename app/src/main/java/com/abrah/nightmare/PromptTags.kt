package com.abrah.nightmare

import java.util.Locale
import kotlin.math.roundToInt

/**
 * ⭐⭐ The prompt toolbar's edits: the tag under the caret made heavier or lighter, deleted, or followed by a new one
 * (`docs/CANVAS.md`, the prompt box). Asked for by a user, 2026-10-08: *"weight/tag editor like in LD"*.
 *
 * ⚠ Our own code since 2026-12-22, written from the behaviour `PromptTagsTest` pins. The prompt is read as its commas
 * and sentence ends cut it: a list of [Slot]s, one of which holds the caret, and every edit is said in terms of that list.
 * ⭐ A comma stands between two slots; a full stop belongs to the sentence it ends (GitHub #225). A prompt with no
 * sentence end is cut by its commas alone.
 *
 * The weights are A1111's: `(tag:1.2)` says one outright, each plain `( )` adds 0.1 and each `[ ]` takes 0.1 away. A tag
 * brought back to 1.0 loses its brackets. Pure, so the tests drive it. Each edit returns (new text, new caret), or null
 * when there is nothing to act on.
 */
object PromptTags {

    /**
     * What lies between two cuts, [left] until [right]. [tag] is the text without its blanks and without the [stop] that
     * ends it as a sentence. [afterComma] and [beforeComma] say which cuts are commas, the others being sentence ends.
     */
    private class Slot(text: String, val left: Int, val right: Int, val afterComma: Boolean, val beforeComma: Boolean, stop: Int?) {
        private val inside = text.substring(left, stop ?: right)
        val tag: String = inside.trim()
        val from: Int = left + inside.length - inside.trimStart().length
        val until: Int get() = from + tag.length
        /** The sentence's full stop is still there when its words are not. */
        val isStop: Boolean = tag.isEmpty() && stop != null
        val stopAt: Int = stop ?: right
    }

    /** The prompt's slots and which one holds [caret]; null when the caret is not in the text. */
    private fun cut(text: String, caret: Int): Pair<List<Slot>, Int>? {
        if (caret !in 0..text.length) return null
        val ends = sentenceEnds(text)
        // ⚠ The last stop has no sentence after it. It counts only in a prompt that has sentences: "1girl, hat." is tags.
        val inProse = ends.any { (_, after) -> text.substring(after).isNotBlank() }
        val slots = mutableListOf<Slot>()
        var left = 0
        var afterComma = false
        fun close(right: Int, comma: Boolean, stop: Int?) { slots += Slot(text, left, right, afterComma, comma, stop); afterComma = comma }
        var i = 0
        while (i < text.length) {
            val after = ends[i].takeIf { inProse }
            when {
                text[i] == ',' -> { close(i, true, null); left = i + 1; i++ }
                after == null -> i++
                text.substring(after).isBlank() -> { close(text.length, false, i); return slots to slots.indexOfFirst { caret <= it.right } }
                else -> { close(after, false, i); left = after; i = after }
            }
        }
        close(text.length, false, null)
        return slots to slots.indexOfFirst { caret <= it.right }
    }

    /** A stop after one of these is part of the word. In lower case, without the stop. */
    private val SHORT = setOf(
        "mr", "mrs", "ms", "dr", "st", "jr", "sr", "prof", "sgt", "lt", "capt", "col", "gen", "mt", "ft", "feat", "vs", "bros", "co", "corp",
        "inc", "ltd", "no", "nr", "vol", "ver", "ep", "ch", "pt", "fig", "approx", "dept", "ca",
    )

    /**
     * Where each sentence of [text] ends: its full stop, and the place after it and a closing quote. ⚠ A "." ends one only
     * with a blank or the end behind it, so `1.3`, `f/1.8` and `name.v2.safetensors` are whole. Not in brackets (a weight,
     * a `<lora:...>`), not after "e.g.", "Dr." or an initial, not as "..." and not in "1. a dog". A "。" needs no blank.
     */
    private fun sentenceEnds(text: String): Map<Int, Int> {
        if ('.' !in text && '。' !in text) return emptyMap()
        val covered = java.util.BitSet(text.length)
        val open = ArrayDeque<Int>()
        var escaped = false
        text.forEachIndexed { i, c ->
            if (escaped) { escaped = false; return@forEachIndexed }
            when (c) {
                '\\' -> escaped = true
                '(', '[', '<' -> open.addLast(i)
                ')', ']', '>' -> {
                    val with = when (c) { ')' -> '('; ']' -> '['; else -> '<' }
                    // ⚠ Only a pair covers what is in it: a bracket never closed would hide every sentence behind it.
                    val at = open.indexOfLast { text[it] == with }
                    if (at >= 0) { covered.set(open[at], i); while (open.size > at) open.removeLast() }
                }
            }
        }
        val ends = LinkedHashMap<Int, Int>()
        var sentence = 0
        text.forEachIndexed { i, c ->
            if (c == ',') sentence = i + 1
            if ((c != '.' && c != '。') || covered[i]) return@forEachIndexed
            var after = i + 1
            while (after < text.length && text[after] in "\"'”’」』") after++
            if (c == '.') {
                if (after < text.length && !text[after].isWhitespace()) return@forEachIndexed
                val word = text.substring(sentence, i).takeLastWhile { !it.isWhitespace() && it !in "([<\"'“‘" }
                val number = word.isNotEmpty() && word.all(Char::isDigit) && text.substring(sentence, i).trim() == word
                val initial = word.length == 1 && word[0].isLetter() && word[0].code < 0x250
                val closed = i > 0 && text[i - 1] in ")]>"  // "(a cat:1.1).": the stop is the bracket's, whatever is in it
                if (!closed && ('.' in word || number || initial || word.lowercase(Locale.ROOT) in SHORT)) return@forEachIndexed
                if (i > 0 && text[i - 1] == '.') return@forEachIndexed
            }
            ends[i] = after
            sentence = after
        }
        return ends
    }

    /** Where the bracket that opens [s] is closed; -1 when it never is. A bracket after a backslash is part of a name. */
    private fun partner(s: String, open: Char, close: Char): Int {
        var nested = 0
        var escaped = false
        s.forEachIndexed { i, c ->
            if (escaped) { escaped = false; return@forEachIndexed }
            when (c) {
                '\\' -> escaped = true
                open -> nested++
                close -> if (--nested == 0) return i
            }
        }
        return -1
    }

    private val NUMBER = Regex("""-?\d+(\.\d+)?""")

    /** (bare tag, weight): `(t:1.3)` is 1.3, `((t))` 1.2, `[t]` 0.9, `t` 1.0. ⚠ Counted in tenths, so no step drifts. */
    internal fun parse(content: String): Pair<String, Double> {
        var body = content.trim()
        var tenths = 10
        while (body.isNotEmpty()) {
            val round = body[0] == '('
            if (!round && body[0] != '[') break
            if (partner(body, body[0], if (round) ')' else ']') != body.lastIndex) break
            val inside = body.substring(1, body.lastIndex).trim()
            if (round) {
                val name = inside.substringBeforeLast(':', "")
                val said = inside.substringAfterLast(':').takeIf { name.isNotEmpty() && NUMBER.matches(it) }
                if (said != null) return name to ((said.toDouble() * 10).roundToInt() + tenths - 10) / 10.0
            }
            tenths += if (round) 1 else -1
            body = inside
        }
        return body to tenths / 10.0
    }

    /** ↑ / ↓: the tag's weight by [delta], one decimal, a '.' whatever the locale. An empty slot weighs the tag before it. */
    fun adjustWeight(text: String, caret: Int, delta: Double): Pair<String, Int>? {
        val (slots, at) = cut(text, caret) ?: return null
        val slot = slots[at].takeIf { it.tag.isNotEmpty() }
            ?: slots.getOrNull(at - 1)?.takeIf { it.tag.isNotEmpty() } ?: return null
        val (name, was) = parse(slot.tag)
        val tenths = ((was + delta) * 10).roundToInt()
        val written = if (tenths == 10) name else String.format(Locale.US, "(%s:%.1f)", name, tenths / 10.0)
        val out = text.replaceRange(slot.from, slot.until, written)
        // The caret ends behind the tag it is on; from anywhere else it keeps its distance to the end of the text.
        return out to if (caret in slot.from..slot.until) slot.from + written.length
        else (caret + out.length - text.length).coerceIn(0, out.length)
    }

    /**
     * ✕: the slot under the caret with one comma beside it. ⚠ An empty slot closes; the tag before it stays. A sentence goes
     * with its own full stop, and the sentences beside it stay whole.
     */
    fun deleteTag(text: String, caret: Int): Pair<String, Int>? {
        val (slots, at) = cut(text, caret) ?: return null
        val slot = slots[at]
        val toSentence = at < slots.lastIndex && !slot.beforeComma
        return when {
            // "a cat, |. A dog": the slot + opened closes, and the stop stays with the cat.
            slot.isStop && slot.afterComma -> text.removeRange(slot.left - 1, slot.stopAt) to slot.left - 1
            at == 0 && slots.size > 1 -> text.drop(if (slot.beforeComma) slot.right + 1 else slot.right).trimStart() to 0
            at == 0 -> if (slot.tag.isEmpty() && !slot.isStop) null else "" to 0
            // The comma before it now stands before the next sentence.
            slot.afterComma && toSentence -> text.removeRange(slot.left, slot.right) to slot.left - 1
            slot.afterComma -> text.removeRange(slot.left - 1, slot.right) to slot.left - 1
            // After a full stop: its own comma goes with it, or ".," would be left.
            else -> text.removeRange(slot.left, if (slot.beforeComma) slot.right + 1 else slot.right) to slot.left
        }
    }

    /** +: ", " after the tag under the caret, the caret in the new empty slot; in a sentence, before its full stop. An empty prompt is just focused. */
    fun addTagAfter(text: String, caret: Int): Pair<String, Int>? {
        val (slots, at) = cut(text, caret) ?: return null
        val slot = slots[at]
        if (slot.tag.isEmpty()) return ("" to 0).takeIf { text.isBlank() }
        return StringBuilder(text).insert(slot.until, ", ").toString() to slot.until + 2
    }

    /**
     * ⭐ Undo / redo for one prompt box. Typing within [COALESCE_MS] of the last
     * change is ONE step, so undo takes back a word, not a letter; a toolbar edit
     * is always its own step.
     */
    class History(private val limit: Int = 100) {
        private val back = ArrayDeque<String>()
        private val ahead = ArrayDeque<String>()
        private var lastAt = 0L

        val canUndo get() = back.isNotEmpty()
        val canRedo get() = ahead.isNotEmpty()

        /** [before] is the text being replaced. */
        fun record(before: String, now: Long, coalesce: Boolean) {
            if (!(coalesce && now - lastAt < COALESCE_MS && back.isNotEmpty())) {
                back.addLast(before)
                if (back.size > limit) back.removeFirst()
            }
            lastAt = if (coalesce) now else 0L
            ahead.clear()
        }

        fun undo(current: String): String? = back.removeLastOrNull()?.also { ahead.addLast(current); lastAt = 0L }

        fun redo(current: String): String? = ahead.removeLastOrNull()?.also { back.addLast(current); lastAt = 0L }

        companion object {
            const val COALESCE_MS = 800L
        }
    }
}
