package com.abrah.nightmare

import java.util.Locale
import kotlin.math.roundToInt

/**
 * ⭐⭐ The prompt toolbar's edits: the tag under the caret made heavier or lighter, deleted, or followed by a new one
 * (`docs/CANVAS.md`, the prompt box). Asked for by a user, 2026-10-08: *"weight/tag editor like in LD"*.
 *
 * ⚠ Our own code since 2026-12-22, written from the behaviour `PromptTagsTest` pins. The prompt is read as its commas
 * cut it: a list of [Slot]s, one of which holds the caret, and every edit is said in terms of that list.
 *
 * The weights are A1111's: `(tag:1.2)` says one outright, each plain `( )` adds 0.1 and each `[ ]` takes 0.1 away. A tag
 * brought back to 1.0 loses its brackets. Pure, so the tests drive it. Each edit returns (new text, new caret), or null
 * when there is nothing to act on.
 */
object PromptTags {

    /** What lies between two commas: [left] is after the first, [right] is the second (or the end), [tag] the text without its blanks. */
    private class Slot(text: String, val left: Int, val right: Int) {
        val tag: String = text.substring(left, right).trim()
        val from: Int = left + text.substring(left, right).let { it.length - it.trimStart().length }
        val until: Int get() = from + tag.length
    }

    /** The prompt's slots and which one holds [caret]; null when the caret is not in the text. */
    private fun cut(text: String, caret: Int): Pair<List<Slot>, Int>? {
        if (caret !in 0..text.length) return null
        val edges = listOf(-1) + text.indices.filter { text[it] == ',' } + text.length
        val slots = edges.zipWithNext { before, after -> Slot(text, before + 1, after) }
        return slots to slots.indexOfFirst { caret <= it.right }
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

    /** ✕: the slot under the caret with one comma beside it. ⚠ An empty slot closes; the tag before it stays. */
    fun deleteTag(text: String, caret: Int): Pair<String, Int>? {
        val (slots, at) = cut(text, caret) ?: return null
        val slot = slots[at]
        return when {
            at > 0 -> text.removeRange(slot.left - 1, slot.right) to slot.left - 1
            slots.size > 1 -> text.drop(slot.right + 1).trimStart() to 0
            slot.tag.isEmpty() -> null
            else -> "" to 0
        }
    }

    /** +: ", " after the tag under the caret, the caret in the new empty slot. An empty prompt is just focused. */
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
