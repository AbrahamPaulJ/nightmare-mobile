package com.abrah.nightmare.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * ⭐ Review music-2: the Model hint said XL "needs an 8 Elite or newer", though XL runs on the 8 Gen 1, 8 Gen 2 and
 * 8 Gen 3 ([MusicModel.xlRuns]), and that Flash does, though an 8 Elite Gen 6 (v85) is refused ([MusicModel.flashRuns]).
 * The hint names no chip now (a chip that cannot run a model is told so when it tries), and the refusal names the chips
 * Flash runs on.
 */
class MusicChipWordsTest {
    private val res = File("src/main/res")

    private fun hint(folder: String, name: String = "hint_music_model"): String {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings.xml"))
        val all = doc.documentElement.getElementsByTagName("string")
        for (i in 0 until all.length) {
            val e = all.item(i) as org.w3c.dom.Element
            if (e.getAttribute("name") == name) return e.textContent
        }
        throw AssertionError("$folder has no $name")
    }

    @Test
    fun theModelHintNamesNoChipInAnyLanguage() {
        assertTrue("XL runs below the 8 Elite", MusicModel.xlRuns(75, true) && MusicModel.xlRuns(73, true))
        val problems = listOf("values", "values-ja", "values-ko", "values-ru", "values-zh")
            .map { it to hint(it) }.filter { (_, t) -> "8 Elite" in t }.map { (f, t) -> "$f: $t" }
        assertEquals("", problems.joinToString("\n"))
    }

    /**
     * ⭐ Review music-2: Flash's card in Models said "it needs an 8 Elite or newer" ("8 Elite 以降", "8 Elite 이상",
     * "8 Elite или новее", "8 Elite 或更新"), above the cannot-run note an 8 Elite Gen 6 is shown. The card names no chip
     * now: where Flash is refused, that note says so.
     */
    @Test
    fun theFlashCardNamesNoChipInAnyLanguage() {
        assertFalse("an 8 Elite Gen 6 is refused", MusicModel.flashRuns(85, true))
        val problems = listOf("values", "values-ja", "values-ko", "values-ru", "values-zh")
            .map { it to hint(it, "music_flash_about") }.filter { (_, t) -> "8 Elite" in t || "8 Gen" in t }
            .map { (f, t) -> "$f: $t" }
        assertEquals("", problems.joinToString("\n"))
    }

    @Test
    fun theFlashRefusalNamesTheChipsFlashRunsOn() {
        assertFalse("an 8 Elite Gen 6 is refused", MusicModel.flashRuns(85, true))
        val s = MusicNode.FLASH_NEEDS_NPU
        assertFalse("an 8 Elite Gen 6 is an 8 Elite or newer: $s", "or newer" in s)
        for (chip in listOf("8 Elite", "8 Elite Gen 5", "8 Gen 5")) assertTrue("names the $chip: $s", chip in s)
        assertTrue("every arch it names runs Flash", listOf(79, 81).all { MusicModel.flashRuns(it, true) })
    }
}
