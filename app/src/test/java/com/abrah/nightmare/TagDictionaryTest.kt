package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ Tag autocomplete's dictionary (Local Dream's formats), on the JVM. */
class TagDictionaryTest {

    private val main = TagDictionary.parseMain(
        sequenceOf(
            "﻿1girl,0,6008644,\"1girls,sole_female\"",
            "long_hair,0,4350743,\"/lh,longhair\"",
            "long_sleeves,0,900000,",
            "hair_ornament,0,800000",
            "ganyu_(genshin_impact),4,50000,\"ganyu\"",
            "long_hair,0,1,",   // a duplicate — the first wins
        ),
    ).also { list ->
        val tr = TagDictionary.parseTranslation(sequenceOf("long_hair,长发", "1girl,0,1个女孩"))
        for (e in list) e.translation = tr[e.tag]
    }

    @Test
    fun prefixMatchesComeFirstByPostCount() {
        val s = TagDictionary.suggestFrom(main, "long", 12).map { it.tag }
        assertEquals(listOf("long_hair", "long_sleeves"), s)
    }

    @Test
    fun spacesMatchUnderscoresAndAliasesFind() {
        assertEquals("long_hair", TagDictionary.suggestFrom(main, "long h", 12).first().tag)
        val alias = TagDictionary.suggestFrom(main, "longh", 12).first()
        assertEquals("long_hair", alias.tag)
        assertEquals("longhair", alias.alias)
        // ⚠ A substring after the prefixes: "hair" finds hair_ornament (prefix) before long_hair (inside).
        assertEquals(listOf("hair_ornament", "long_hair"), TagDictionary.suggestFrom(main, "hair", 12).map { it.tag })
    }

    @Test
    fun anotherScriptSearchesTheTranslations() {
        val s = TagDictionary.suggestFrom(main, "长", 12)
        assertEquals("long_hair", s.single().tag)
        assertEquals("长发", s.single().translation)
        // ⚠ The LAST non-number column is the translation: `1girl,0,1个女孩`.
        assertEquals("1个女孩", TagDictionary.suggestFrom(main, "女孩", 12).single().translation)
    }

    @Test
    fun oneLetterIsNotEnough() {
        assertTrue(TagDictionary.suggestFrom(main, "l", 12).isEmpty())
    }

    @Test
    fun aTagGoesInWithSpacesEscapesAndASeparator() {
        assertEquals("ganyu \\(genshin impact\\)", TagDictionary.promptText("ganyu_(genshin_impact)"))
        val text = "masterpiece, lon"
        val range = TagDictionary.wordAt(text, text.length)!!
        assertEquals("lon", text.substring(range))
        assertEquals("masterpiece, long hair, " to 24, TagDictionary.complete(text, range, "long_hair"))
        // ⚠ Mid-prompt: the comma that follows is reused, not doubled.
        val mid = "lon, smile"
        // ⭐ #225: + puts the caret before the sentence's stop, and no comma belongs there.
        val stop = "A cat, long ha. A pig."
        assertEquals("A cat, long hair. A pig." to 16, TagDictionary.complete(stop, 7..13, "long_hair"))
        assertEquals("long hair, smile" to 9, TagDictionary.complete(mid, TagDictionary.wordAt(mid, 3)!!, "long_hair"))
    }

    @Test
    fun nothingToCompleteRightAfterASeparator() {
        assertNull(TagDictionary.wordAt("masterpiece, ", 13))
        assertNull(TagDictionary.wordAt("", 0))
    }

    /** ⭐ A Chinese prompt separates with `，`: the word is the part after it (a tester, 2026-10-16). */
    @Test
    fun aFullWidthCommaEndsAWord() {
        val text = "长发，蓝"
        assertEquals("蓝", text.substring(TagDictionary.wordAt(text, text.length)!!))
    }

    /** ⭐ A translation spelled with spaces still reaches the underscored tag. */
    @Test
    fun aTranslationWithSpacesFindsItsTag() {
        val list = TagDictionary.parseMain(sequenceOf("long_hair,0,900", "blue_eyes,0,800"))
        TagDictionary.attachTranslations(list, mapOf("long hair" to "长发", "blue_eyes" to "蓝眼睛"))
        assertEquals("long_hair", TagDictionary.suggestFrom(list, "长发", 12).single().tag)
        assertEquals("blue_eyes", TagDictionary.suggestFrom(list, "蓝", 12).single().tag)
    }
}
