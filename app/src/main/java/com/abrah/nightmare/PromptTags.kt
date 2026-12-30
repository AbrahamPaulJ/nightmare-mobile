package com.abrah.nightmare

import java.util.Locale
import kotlin.math.roundToInt

/**
 * ⭐⭐ The prompt toolbar's edits: the tag under the caret made heavier or lighter, deleted, or followed by a new one
 * (`docs/CANVAS.md`, the prompt box). Asked for by a user, 2026-10-08: *"weight/tag editor like in LD"*.
 *
 * ⚠ Our own code since 2026-12-22, written from the behaviour `PromptTagsTest` pins. The prompt is read as its commas
 * and sentence ends cut it: a list of [Slot]s, one of which holds the caret, and every edit is said in terms of that list.
 * ⭐ A comma stands between two slots; a full stop, "!" or "?" belongs to the sentence it ends (GitHub #225). A prompt with no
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
        val inProse = ends.values.any { text.substring(it.after).isNotBlank() }
        val slots = mutableListOf<Slot>()
        var left = 0
        var afterComma = false
        fun close(right: Int, comma: Boolean, stop: Int?) { slots += Slot(text, left, right, afterComma, comma, stop); afterComma = comma }
        var i = 0
        while (i < text.length) {
            val after = ends[i]?.after.takeIf { inProse }
            when {
                text[i] == ',' -> { close(i, true, null); left = i + 1; i++ }
                after == null -> i++
                text.substring(after).isBlank() -> { close(text.length, false, ends[i]?.stop); return slots to slots.indexOfFirst { caret <= it.right } }
                else -> { close(after, false, ends[i]?.stop); left = after; i = after }
            }
        }
        close(text.length, false, null)
        return slots to slots.indexOfFirst { caret <= it.right }
    }

    /** A "." after one of these is part of the word. In lower case, without the stop. */
    private val SHORT = setOf(
        "mr", "mrs", "ms", "dr", "st", "jr", "sr", "prof", "sgt", "lt", "capt", "col", "gen", "mt", "ft", "feat", "vs", "bros", "co", "corp",
        "inc", "ltd", "no", "nr", "vol", "ver", "ep", "ch", "pt", "fig", "approx", "dept", "ca",
        "etc", "al", "min", "max", "sec", "hr", "rev", "maj", "int", "ext", "est", "incl",
    )

    /** "e.g", "U.S", "p.m", "Ph.D": letters with dots between them. ⚠ Not "f/1.8", "v1.5" or "example.com": a stop behind those is one. */
    private val DOTTED = Regex("""(\p{L}{1,2}\.)+\p{L}{1,2}""")

    /** …but these do end a sentence where the next word has a capital: "at 6 p.m. A woman waits." */
    private val BEFORE_CAPITAL = setOf("a.m", "p.m", "etc")

    private const val STOPS = ".!?。！？"
    private const val WIDE_STOPS = "。！？"

    /** A sentence's end: where the next one starts, and its [stop], null where that is inside the brackets or quotes it closes with. */
    private class End(val after: Int, val stop: Int?)

    /** Pairs of quote signs, first to last. ⚠ An inch sign (`6"`) opens none, and a quote never closed hides nothing. */
    private fun quotes(text: String): List<IntRange> {
        val pairs = mutableListOf<IntRange>()
        var straight = -1
        val open = ArrayDeque<Int>()
        text.forEachIndexed { i, c ->
            when (c) {
                '"' -> {
                    val before = text.getOrNull(i - 1)
                    val opens = (before == null || before.isWhitespace() || before in "([（" || before.code >= 0x2E80) && text.getOrNull(i + 1)?.isWhitespace() == false
                    if (straight >= 0 && !(opens && before?.isWhitespace() == true)) { pairs += straight..i; straight = -1 } else if (opens) straight = i
                }
                '“', '「', '『' -> open.addLast(i)
                '”', '」', '』' -> {
                    val at = open.indexOfLast { text[it] == when (c) { '”' -> '“'; '」' -> '「'; else -> '『' } }
                    if (at >= 0) { pairs += open[at]..i; while (open.size > at) open.removeLast() }
                }
            }
        }
        return pairs
    }

    /**
     * Where each sentence of [text] ends, by the place it is read at. ⚠ A "." ends one only with a blank or the end behind it,
     * so `1.3`, `f/1.8` and `name.v2.safetensors` are whole. Not in brackets (a weight, a `<lora:...>`), not after "e.g.", "Dr."
     * or an initial, not as "..." and not in "1. a dog". "!" and "?" the same, and not before a small letter: "love live! school
     * idol" is a tag. A "。" needs no blank. In quotes a stop ends the sentence only when the quote closes behind it and the
     * sentence does not go on. ⭐ A weight that holds its own stop, "(A dog.:1.1)", as the arrows write it, is a sentence too.
     */
    private fun sentenceEnds(text: String): Map<Int, End> {
        if (text.none { it in STOPS }) return emptyMap()
        val covered = java.util.BitSet(text.length)
        val brackets = HashMap<Int, Int>()  // closed at -> opened at
        val open = ArrayDeque<Int>()
        var escaped = false
        text.forEachIndexed { i, c ->
            if (escaped) { escaped = false; return@forEachIndexed }
            when (c) {
                '\\' -> escaped = true
                '(', '[', '<', '（' -> open.addLast(i)
                ')', ']', '>', '）' -> {
                    val with = when (c) { ')' -> '('; ']' -> '['; '）' -> '（'; else -> '<' }
                    // ⚠ Only a pair covers what is in it: a bracket never closed would hide every sentence behind it.
                    val at = open.indexOfLast { text[it] == with }
                    if (at >= 0) { covered.set(open[at], i); brackets[i] = open[at]; while (open.size > at) open.removeLast() }
                }
            }
        }
        val quoted = quotes(text)
        val ends = LinkedHashMap<Int, End>()
        fun next(from: Int): Char? = text.drop(from).firstOrNull { !it.isWhitespace() }
        /** The word before the "." at [i], in the piece that starts at [from], needs that stop. */
        fun isShort(i: Int, from: Int): Boolean {
            val word = text.substring(from, i).takeLastWhile { !it.isWhitespace() && it !in "([<（\"'“‘「『" }.lowercase(Locale.ROOT)
            val number = word.length in 1..2 && word.all(Char::isDigit) && text.substring(from, i).trim() == word
            val initial = word.length == 1 && word[0].isLetter() && word[0].code < 0x530
            if (word in BEFORE_CAPITAL && next(i + 1)?.isUpperCase() == true) return false
            return number || initial || DOTTED.matches(word) || word in SHORT
        }
        var sentence = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == ',' || c == '\n') sentence = i + 1
            val opened = brackets[i]
            if (c == ')' && opened != null && !covered[i] && (i == text.lastIndex || text[i + 1].isWhitespace())) {
                val weight = text.substring(opened + 1, i).substringAfterLast(':', "").takeIf { NUMBER.matches(it.trim()) }
                val inner = text.substring(0, if (weight == null) i else i - weight.length - 1).trimEnd { it.isWhitespace() || it in "\"'’”」』" }
                val last = inner.lastIndex
                if (last > opened && inner[last] in STOPS && !(inner[last] == '.' && (inner[last - 1] == '.' || isShort(last, opened + 1))) &&
                    (weight != null || next(i + 1)?.isLowerCase() != true)
                ) { ends[i] = End(i + 1, null); sentence = i + 1 }
                i++; continue
            }
            if (c !in STOPS || covered[i]) { i++; continue }
            var run = i + 1
            while (c != '.' && run < text.length && text[run] in STOPS) run++
            var after = run
            while (after < text.length && (quoted.any { it.last == after } || (text[after] in "'’" && text.getOrNull(after + 1)?.isWhitespace() != false))) after++
            val behind = next(after)
            val wide = text[run - 1] in WIDE_STOPS
            val ending = when {
                !wide && after < text.length && !text[after].isWhitespace() -> false
                // "hat. , 8k": the comma ends it.
                behind == ',' -> false
                quoted.any { i in it && it.last >= after } -> false
                quoted.any { i in it } && (behind?.isLowerCase() == true || behind == 'と' || behind == '的') -> false
                c == '.' -> {
                    val closed = i > 0 && text[i - 1] in ")]>）"  // "(a cat:1.1).": the stop is the bracket's, whatever is in it
                    (closed || !isShort(i, sentence)) && text.getOrNull(i - 1) != '.'
                }
                // ⚠ "love live! \\(series\\)" is one tag: prose never goes on with an escaped bracket.
                c in "!?" && behind == '\\' -> false
                c in "!?" && inShortTag(text, i) -> false
                c in "!?" -> behind?.isLowerCase() != true || '\n' in text.substring(after, text.indexOf(behind, after))
                else -> true
            }
            if (ending) { ends[i] = End(after, i.takeIf { after == run }); sentence = after }
            i = if (ending) after else run
        }
        return ends
    }

    /**
     * ⭐ "Love Live! Sunshine": the piece between commas around [i] is a few words with no full stop, so its "!" is part of a name.
     * ⚠ Only beside a comma: "A dog!" on a line of its own is a sentence.
     */
    private fun inShortTag(text: String, i: Int): Boolean {
        val from = text.lastIndexOfAny(charArrayOf(',', '\n'), i)
        val to = text.indexOfAny(charArrayOf(',', '\n'), i).let { if (it < 0) text.length else it }
        if (text.getOrNull(from) != ',' && text.getOrNull(to) != ',') return false
        val piece = text.substring(from + 1, to)
        return '.' !in piece && piece.trim().split(Regex("\\s+")).size <= SHORT_TAG_WORDS
    }

    private const val SHORT_TAG_WORDS = 4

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

    /** ⚠ `[0-9]`: on Android `\d` is every script's digits, and `toDouble()` throws on "１.３". */
    internal val NUMBER = Regex("""-?[0-9]+(\.[0-9]+)?""")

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
        PromptLoras.adjustStrength(text.substring(slot.from, slot.until), caret - slot.from, delta)?.let { (written, end) ->
            val out = text.replaceRange(slot.from, slot.until, written)
            return out to if (caret in slot.from..slot.until) slot.from + end else (caret + out.length - text.length).coerceIn(0, out.length)
        }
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

    /** ⚠ Pure: where the caret goes when undo or redo turned [old] into [new]: behind what changed, so a long prompt stays where it was. */
    fun caretAfter(old: String, new: String): Int {
        val same = old.commonPrefixWith(new).length
        // ⚠ The end first: "ball" back to "bal" is a letter typed there, not one put in before the l.
        return if (same == minOf(old.length, new.length)) same.let { if (new.length > old.length) new.length else it }
        else new.length - minOf(old.commonSuffixWith(new).length, new.length, old.length)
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
