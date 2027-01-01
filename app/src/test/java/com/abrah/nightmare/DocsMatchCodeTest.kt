package com.abrah.nightmare

import com.abrah.nightmare.music.MusicEngine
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
        // ⭐ README only says that they are converted, the guide says into what.
        assertTrue("the guide does not say INT4 ConvRot becomes Q4_0", "in the INT4 ConvRot format is converted to Q4_0" in doc("guide/pages/models/bring-your-own.md"))
    }

    /** ⭐ The NPU runtime a phone downloads ([QnnPack.FILES]): the shared pair plus its arch's trio, 35.5 to 37.9 MB. */
    @Test
    fun theGuideGivesTheNpuRuntimeSize() {
        val shared = QnnPack.FILES.getValue("libQnnHtp.so").first + QnnPack.FILES.getValue("libQnnSystem.so").first
        val totals = QnnPack.RUNTIME_ARCHES.associateWith { a ->
            (shared + listOf("", "Skel", "Stub").sumOf { QnnPack.FILES.getValue("libQnnHtpV$a$it.so").first }) / 1e6
        }
        val said = Regex("NPU runtime for your phone's chip \\(about (\\d+)(?: to (\\d+))? MB").find(doc("guide/pages/models/index.md"))
        val lo = said!!.groupValues[1].toInt()
        val hi = said.groupValues[2].ifEmpty { said.groupValues[1] }.toInt()
        val off = totals.filterValues { it < lo - 1 || it > hi + 1 }
        assertEquals("the guide says $lo to $hi MB", emptyMap<Int, Double>(), off)
    }

    /** ⭐ NOTICE's HexAnima entry names every runner its download holds ([HexAnima.RUNNERS]) and the Wan 2.2 route. */
    @Test
    fun noticeNamesEveryHexAnimaRunner() {
        val notice = File("../NOTICE").readText().replace("\r\n", "\n")
        val start = notice.indexOf("\nHexAnima (")
        val entry = notice.substring(start, notice.indexOf("\n\n", start + 1).takeIf { it > 0 } ?: notice.length)
        val missing = HexAnima.RUNNERS.filter { Regex("\\b$it\\b") !in entry } + listOf("Wan 2.2").filter { it !in entry }
        assertEquals("NOTICE's HexAnima entry leaves out", emptyList<String>(), missing)
    }

    /**
     * ⭐ The NDK's `libomp.so` comes as it is with ACE-Music V1 Flash's engine ([MusicEngine.FLASH_FILES]): a copy of LLVM's
     * OpenMP runtime, not code compiled into ours, so NOTICE and the credits page name it.
     */
    @Test
    fun noticeNamesTheOpenMpRuntime() {
        assertTrue("Flash no longer ships libomp.so: drop this test and the NOTICE entry", MusicEngine.FLASH_FILES.any { it.first == "libomp.so" })
        assertTrue("NOTICE does not name libomp.so", "libomp.so" in File("../NOTICE").readText())
        assertTrue("credits.md does not name libomp.so", "libomp.so" in File("../guide/pages/credits.md").readText())
    }
}
