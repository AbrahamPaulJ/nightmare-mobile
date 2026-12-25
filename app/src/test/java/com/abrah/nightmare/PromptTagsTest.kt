package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ The prompt toolbar's edits (`PromptTags`), pinned. The
 * caret is written `|` in each case and taken out before the call.
 */
class PromptTagsTest {

    private fun at(s: String): Pair<String, Int> = s.replace("|", "") to s.indexOf('|')

    private fun show(r: Pair<String, Int>?): String? = r?.let { (t, c) -> t.substring(0, c) + "|" + t.substring(c) }

    private fun heavier(s: String) = at(s).let { (t, c) -> show(PromptTags.adjustWeight(t, c, 0.1)) }
    private fun lighter(s: String) = at(s).let { (t, c) -> show(PromptTags.adjustWeight(t, c, -0.1)) }
    private fun delete(s: String) = at(s).let { (t, c) -> show(PromptTags.deleteTag(t, c)) }
    private fun add(s: String) = at(s).let { (t, c) -> show(PromptTags.addTagAfter(t, c)) }

    @Test
    fun aBareTagGetsAnExplicitWeight() {
        assertEquals("1girl, (red hat:1.1)|", heavier("1girl, red h|at"))
        assertEquals("(red hat:0.9)|, 8k", lighter("red| hat, 8k"))
    }

    @Test
    fun anExplicitWeightSteps() {
        assertEquals("(hat:1.3)|", heavier("(hat:1.2|)"))
        assertEquals("(hat:1.1)|", lighter("(h|at:1.2)"))
    }

    /** ⭐ Back to 1.0 drops the wrapper — the tag returns to its bare text. */
    @Test
    fun weightOneUnwraps() {
        assertEquals("hat|", lighter("(hat:1.1)|"))
        assertEquals("hat|", heavier("(hat:0.9)|"))
    }

    /** A1111's shorthands are read: each () +0.1, each [] −0.1. */
    @Test
    fun shorthandWrappersAreRead() {
        assertEquals("(hat:1.3)|", heavier("((h|at))"))
        assertEquals("(hat:0.8)|", lighter("[h|at]"))
        assertEquals(1.2, PromptTags.parse("((hat))").second, 1e-9)
    }

    /** ⚠ An escaped bracket is part of the NAME, not a weight — the tagger writes these. */
    @Test
    fun anEscapedBracketIsNotAWeight() {
        assertEquals("(power \\(chainsaw man\\):1.1)|", heavier("power \\(chainsaw man\\)|"))
    }

    /** ⚠ Two bracketed pieces are not one wrapped tag, and a colon in a name is no weight. */
    @Test
    fun onlyAWholeWrapIsAWeight() {
        assertEquals("((a) (b):1.1)|", heavier("(a) (b)|"))
        assertEquals("re:zero" to 1.1, PromptTags.parse("(re:zero)"))
        assertEquals("hat" to 1.4, PromptTags.parse("((hat:1.3))"))
        assertNull(heavier("a, , |"))
    }

    /** ⭐ Just after ", " the weight goes to the tag just typed, not to nothing. */
    @Test
    fun anEmptySlotWeighsThePreviousTag() {
        // The caret stays in its slot, shifted by the edit.
        assertEquals("1girl, (hat:1.1), |", heavier("1girl, hat, |"))
    }

    @Test
    fun deleteTakesTheTagAndOneComma() {
        assertEquals("1girl|, 8k", delete("1girl, red h|at, 8k"))
        assertEquals("|8k", delete("red h|at, 8k"))
        assertEquals("|", delete("h|at"))
    }

    /** ⚠ In an empty slot it closes the slot — never the intact tag before it. */
    @Test
    fun deleteInAnEmptySlotClosesTheSlot() {
        assertEquals("1girl, hat|", delete("1girl, hat, |"))
    }

    @Test
    fun addOpensASlotAfterTheTag() {
        assertEquals("1girl, hat, |, 8k", add("1girl, h|at, 8k"))
        assertEquals("|", add("|"))
        assertNull(add("1girl, |"))
    }

    /** ⭐ GitHub #225: ✕ took everything between two commas, the sentences around the one meant with it. */
    @Test
    fun deleteTakesOneSentence() {
        val rest = "pig description, person nearby,"
        assertEquals("tag1, dog description.| $rest", delete("tag1, dog description. cat descr|iption. $rest"))
        assertEquals("tag1|, cat description. $rest", delete("tag1, dog descr|iption. cat description. $rest"))
        assertEquals("tag1, dog description. cat description.| person nearby,", delete("tag1, dog description. cat description. pig| description, person nearby,"))
        assertEquals("|A cat.", delete("A d|og. A cat."))
        assertEquals("A dog.|", delete("A dog. A cat.|"))
        assertEquals("A dog.|", delete("A dog. A c|at"))
        assertEquals("A dog.|\nA pig.", delete("A dog.\nA c|at.\nA pig."))
        assertEquals("the caret behind a full stop is on its sentence", "A dog.| A pig.", delete("A dog. A cat.| A pig."))
        assertEquals("He says \"hi.\"| She waves.", delete("He says \"hi.\" He l|eaves. She waves."))
    }

    @Test
    fun aChineseOrJapaneseFullStopEndsASentence() {
        assertEquals("一只狗。|一头猪。", delete("一只狗。一只|猫。一头猪。"))
        assertEquals("犬がいる。|", delete("犬がいる。猫が|いる。"))
        assertEquals("犬がいる。(猫がいる:1.1)|。豚がいる。", heavier("犬がいる。猫が|いる。豚がいる。"))
    }

    /** ⚠ A dot that ends no sentence cuts nothing: ✕ still takes all of it, comma to comma. */
    @Test
    fun aDotInsideATagIsNoSentenceEnd() {
        for (tag in listOf(
            "a 1.3 m tall dog", "shot at f/1.8 on film", "(a dog. a cat:1.2)", "<lora:name.v2:0.8>", "<lora:my. file:0.8> dog", "model.v2.safetensors", "a pet, e.g. a dog".substringAfter(", "),
            "dr. stone", "Mr. Fox", "super smash bros. ultimate", "art by J. R. Smith", "the U.S. flag", "wait... what", "1. a dog", "no. 21", "[a. b]", "power \\(st. x\\)", "hat.",
        )) assertEquals(tag, "1girl|, 8k", delete("1girl, |$tag, 8k"))
    }

    /** ⚠ Tags with no sentence end behave as they always did, a last full stop included. */
    @Test
    fun aLastFullStopAloneMakesNoSentences() {
        assertEquals("1girl|", delete("1girl, hat.|"))
        assertEquals("1girl, (hat.:1.1)|", heavier("1girl, hat.|"))
        assertEquals("1girl, hat., |", add("1girl, hat.|"))
        assertEquals("1girl, hat. |", "1girl, hat. |".also { assertEquals("1girl|", delete(it)) })
    }

    /** The arrows and + act on the sentence ✕ would take; its full stop stays outside the weight, so a second press finds it. */
    @Test
    fun weightsAndPlusFollowTheSentence() {
        assertEquals("A dog. (A cat:1.1)|. A pig.", heavier("A dog. A c|at. A pig."))
        assertEquals("A dog. (A cat:1.2)|. A pig.", heavier("A dog. (A cat:1.1)|. A pig."))
        assertEquals("A dog. A cat|. A pig.", lighter("A dog. (A c|at:1.1). A pig."))
        assertEquals("A dog. (A pig:1.1)|.", heavier("A dog. A p|ig."))
        assertEquals("A dog. (A pig:1.1).|", heavier("A dog. A pig.|"))
        assertEquals("A dog. A cat, |. A pig.", add("A dog. A c|at. A pig."))
        assertEquals("A dog. A cat|. A pig.", delete("A dog. A cat, |. A pig."))
    }

    /** ⭐ Every prompt of tags, whatever is in it, is cut as it was by the commas alone. */
    @Test
    fun aPromptWithoutSentencesIsCutAtItsCommas() {
        val parts = listOf("1girl", " (hat:1.2)", "", " ", " <lora:a.b:0.8>", " f/1.8", " re:zero", "[x]", " v1.5 style", "((a) b", " c)", " \\(d\\)", " end.")
        val random = java.util.Random(225)
        repeat(3000) {
            val text = List(1 + random.nextInt(6)) { parts[random.nextInt(parts.size)] }.joinToString(",")
            val caret = random.nextInt(text.length + 1)
            assertEquals("$text at $caret", byCommas(text, caret), PromptTags.deleteTag(text, caret))
        }
    }

    /** What ✕ did before it knew sentences, said on its own. */
    private fun byCommas(text: String, caret: Int): Pair<String, Int>? {
        val left = text.lastIndexOf(',', caret - 1) + 1
        val right = text.indexOf(',', caret).let { if (it < 0) text.length else it }
        return when {
            left > 0 -> text.removeRange(left - 1, right) to left - 1
            right < text.length -> text.drop(right + 1).trimStart() to 0
            text.isBlank() -> null
            else -> "" to 0
        }
    }

    @Test
    fun aWeightUsesADotWhateverTheLocale() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertEquals("(hat:1.1)|", heavier("h|at"))
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    /** ⭐ Typing coalesces into one undo step; a toolbar edit is its own. */
    @Test
    fun historyCoalescesTypingAndRedoes() {
        val h = PromptTags.History()
        h.record("", 1_000, coalesce = true)        // "" -> "h"
        h.record("h", 1_200, coalesce = true)       // "h" -> "ha": same step
        h.record("ha", 1_300, coalesce = true)      // -> "hat"
        h.record("hat", 5_000, coalesce = false)    // toolbar: "hat" -> "(hat:1.1)"
        assertEquals("hat", h.undo("(hat:1.1)"))
        assertEquals("", h.undo("hat"))
        assertFalse(h.canUndo)
        assertTrue(h.canRedo)
        assertEquals("hat", h.redo(""))
        assertEquals("(hat:1.1)", h.redo("hat"))
        assertFalse(h.canRedo)
    }

    @Test
    fun anEditAfterUndoDropsTheRedo() {
        val h = PromptTags.History()
        h.record("a", 0, coalesce = false)
        h.undo("b")
        h.record("a", 10_000, coalesce = false)
        assertFalse(h.canRedo)
    }
}
