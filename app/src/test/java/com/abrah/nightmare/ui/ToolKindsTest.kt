package com.abrah.nightmare.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** ⭐ The rules behind the Tools chooser and the installed tools' row, without a screen. */
class ToolKindsTest {

    private fun hit(name: String, kind: ToolKind, mb: Long = 0, installed: Boolean = mb > 0, partial: Boolean = false, shared: String? = null) =
        ModelHit(name, "", installed, tool = kind to ToolRow(name, 1L, installed, onDisk = mb shl 20, partial = partial, sharedDisk = shared)) {}

    @Test
    fun onlyCategoriesWithAToolAreOffered() {
        val tools = listOf(hit("a", ToolKind.MASK), hit("b", ToolKind.MASK), hit("c", ToolKind.PROMPT))
        assertEquals(listOf(ToolKind.ALL to 3, ToolKind.MASK to 2, ToolKind.PROMPT to 1), toolCounts(tools))
        assertEquals(listOf("a", "b"), toolsOf(tools, ToolKind.MASK).map { it.name })
        assertEquals("All, and a category whose last tool went", 3, toolsOf(tools, ToolKind.ALL).size)
        assertEquals(3, toolsOf(tools, ToolKind.POST).size)
    }

    /** ⚠ Each IP-Adapter's row holds the size of the one folder they share: two of them are not twice that. */
    @Test
    fun aSharedFolderIsCountedOnce() {
        val tools = listOf(hit("pose", ToolKind.POSE_DEPTH, 12), hit("plus", ToolKind.REFERENCE, 900, shared = "ip"), hit("face", ToolKind.REFERENCE, 900, shared = "ip"))
        assertEquals(912L shl 20, toolBytes(tools))
    }

    /** ⭐ Largest first by the size its card says: a stopped download's card says the whole file. The list as it was is the other choice. */
    @Test
    fun installedToolsBySize() {
        val half = ModelHit("half", "", false, tool = ToolKind.PROMPT to ToolRow("half", 50L shl 20, false, onDisk = 1L shl 20, partial = true)) {}
        val face = ModelHit("LivePortrait", "", true, onDisk = 500L shl 20) {}
        val tools = listOf(hit("small", ToolKind.MASK, 5), half, hit("big", ToolKind.POST, 900), face, hit("small too", ToolKind.MASK, 5))
        assertEquals(listOf("big", "LivePortrait", "half", "small", "small too"), InstalledSort.LARGEST.of(tools, emptyMap()).map { it.name })
        assertEquals(tools, InstalledSort.RECENT.of(tools, emptyMap()))
    }

    /** ⭐ The last one that ran is first; those that never ran follow in the order they had. */
    @Test
    fun installedToolsByLastUse() {
        fun t(name: String) = ModelHit(name, "", true, use = name) {}
        val tools = listOf(t("never"), t("old"), t("never too"), t("new"), ModelHit("no key", "", true) {})
        assertEquals(listOf("new", "old", "never", "never too", "no key"), InstalledSort.RECENT.of(tools, mapOf("old" to 5L, "new" to 9L, "gone" to 20L)).map { it.name })
    }

    /** ⭐ A stopped download takes space too, and says Incomplete on its card. */
    @Test
    fun whatTakesSpaceIsListed() {
        val tools = listOf(hit("here", ToolKind.MASK, 5), hit("half", ToolKind.PROMPT, 3, installed = false, partial = true), hit("not here", ToolKind.POST))
        assertEquals(listOf("here", "half"), installedTools(tools).map { it.name })
    }

    /** ⚠ The free space an install needs is in the text behind a family's (i), in every language (a comma in Russian): it is nowhere else. */
    @Test
    fun theFamilysTextSaysTheFreeSpace() {
        for (dir in listOf("values", "values-ja", "values-ko", "values-ru", "values-zh")) {
            val xml = File("src/main/res/$dir/strings.xml").readText()
            for ((n, gb) in mapOf("anima" to "9", "animadit" to "7.5", "other" to "7.5")) {
                val note = xml.substringAfter("name=\"models_family_$n\">").substringBefore("</string>").replace(',', '.')
                assertTrue("$dir $n: $note", Regex("(?<![0-9.])" + Regex.escape(gb) + " ?(GB|ГБ)").containsMatchIn(note))
            }
        }
    }
}
