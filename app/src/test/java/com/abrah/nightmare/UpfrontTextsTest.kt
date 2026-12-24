package com.abrah.nightmare

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Texts the review found wrong or shown before any attempt (review strings-1..4), checked in every language's file.
 * ⚠ Read from the module's own res folders, as `DeadKnobsTest.matchColoursHintDoesNotExplainWhereItIsHidden` does.
 */
class UpfrontTextsTest {

    private val dirs = listOf("values", "values-ja", "values-ko", "values-ru", "values-zh")

    private fun line(dir: String, name: String): String {
        val file = java.io.File("src/main/res/$dir/strings.xml")
        assertTrue("$file not found from ${java.io.File(".").absolutePath}", file.isFile)
        return file.readLines().single { "name=\"$name\"" in it }
    }

    /** ⭐ strings-2: the SDXL ControlNet card on a chip below v79 warned about an 8 Gen 3 before any run; the refusal after a run says it. */
    @Test
    fun sdxlControlNetCardHasNoUpfrontWarning() {
        for (dir in dirs) {
            val text = line(dir, "cn_about_sdxl_v75")
            assertFalse("$dir: $text", "⚠" in text)
            assertFalse("$dir: $text", "8 Gen 3" in text)
        }
    }

    private fun value(dir: String, name: String): String =
        Regex(""">(.*)</string>""").find(line(dir, name))!!.groupValues[1]

    /**
     * ⭐ strings-3: the MOSS refusal on an 8 Gen 1 names the Fix faces and Fix hands switches by their own labels, so a
     * reader can find them (ko said 얼굴 수정 for 얼굴 보정, zh 修复脸部 for 修复面部, ru "Исправление лиц или рук").
     */
    @Test
    fun mossRefusalNamesTheSwitchesByTheirLabels() {
        for (dir in dirs) {
            val text = value(dir, "run_moss_off_npu")
            for (knob in listOf("knob_fix_faces", "knob_fix_hands")) {
                val label = value(dir, knob)
                assertTrue("$dir: '$label' not in $text", label in text)
            }
        }
    }

    /**
     * ⭐ strings-1: the Reference tab's red "a reference is encoded at your output size ... drop the resolution" note
     * is gone on every chip (the owner's call, 2026-12-24): it warned before any run, and was false below v79. A
     * killed run gets the crash dialog instead.
     */
    @Test
    fun referenceCostNoteIsGoneInEveryLanguage() {
        for (dir in dirs) {
            val file = java.io.File("src/main/res/$dir/strings.xml")
            assertTrue("$file not found from ${java.io.File(".").absolutePath}", file.isFile)
            assertFalse("$dir still has the reference cost note", "name=\"inspector_reference_cost_warning\"" in file.readText())
        }
    }

    /** ⭐ strings-4: every language's H3 Seconds hint names the 10.1 s clip ([com.abrah.nightmare.npu.H3Node.LONG_MAX_AREA]); ja left it out. */
    @Test
    fun h3SecondsHintNamesTheLongClipInEveryLanguage() {
        for (dir in dirs) {
            val text = line(dir, "hint_h3_seconds")
            assertTrue("$dir: $text", "10.1" in text || "10,1" in text)
        }
    }
}
