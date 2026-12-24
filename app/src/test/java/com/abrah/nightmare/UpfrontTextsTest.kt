package com.abrah.nightmare

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Texts the review found wrong or shown before any attempt (review strings-2..4), checked in every language's file.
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
}
