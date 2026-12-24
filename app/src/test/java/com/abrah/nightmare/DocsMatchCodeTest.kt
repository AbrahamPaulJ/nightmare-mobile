package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ⭐ The public docs (README, NOTICE, the guide) state facts the code decides. Each test here reads one such sentence
 * and checks it against the code, so the next change to the code fails a test instead of leaving the docs behind.
 * Unit tests run from `app/`, so the repo root is `..`.
 */
class DocsMatchCodeTest {
    private fun doc(path: String) = File("..", path).readText().replace(Regex("\\s+"), " ")

    /** ⭐ int8 ConvRot becomes Q8_0 and INT4 ConvRot (`convrot_w4a4`) Q4_0 ([Int8Gguf]): a bare "ConvRot" says the wrong one. */
    @Test
    fun readmeSaysWhichConvRotBecomesWhat() {
        val readme = doc("README.md")
        val bare = Regex("(?<!int8 |INT4 )ConvRot").findAll(readme).map { readme.substring(maxOf(0, it.range.first - 60), it.range.last + 1) }
        assertEquals("", bare.joinToString("\n"))
        assertTrue("README does not say INT4 ConvRot becomes Q4_0", "INT4 ConvRot files become Q4_0" in readme)
    }
}
