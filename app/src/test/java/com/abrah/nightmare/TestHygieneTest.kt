package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ⭐ Test time is a budget (`notes/HANDOFF.md` §3c): the rules that keep the suite under it, checked
 * rather than remembered. ⚠ 2026-10-14: 22 Compose tests each waited out Espresso's 60 s idle timeout and a
 * 2-minute suite took 28. [FastIdle] caps that wait at 5 s; a Compose test class without it puts it back.
 */
class TestHygieneTest {
    /** Gradle runs unit tests from the module directory, so this is `app/src/test/java`. */
    private val sources = File("src/test/java")

    @Test
    fun everyComposeTestClassCapsItsIdleWait() {
        assertTrue("test sources not found from ${File(".").absolutePath}", sources.isDirectory)
        val compose = Regex("""create(Android)?ComposeRule""")
        val all = sources.walk().filter { it.isFile && it.extension == "kt" && it.name != "TestHygieneTest.kt" }.toList()
        val composeClasses = all.filter { compose.containsMatchIn(it.readText()) }
        // ⚠ The control: a scan that finds nothing would pass for the wrong reason.
        assertTrue("found only ${composeClasses.size} Compose test classes; is the scan broken?", composeClasses.size >= 12)
        val missing = composeClasses.filter { "FastIdle()" !in it.readText() }.map { it.name }.sorted()
        assertEquals(
            "Compose test classes without the FastIdle rule (a leak would cost 60 s per test instead of 5)",
            emptyList<String>(), missing,
        )
        // ⚠ And OUTSIDE the Compose rule, which waits for idle before the body runs (see [FastIdle]).
        val outer = Regex("""@get:(org\.junit\.)?Rule\(order = (com\.abrah\.nightmare\.)?FastIdle\.OUTER\)\s+val \w+ = (com\.abrah\.nightmare\.)?FastIdle\(\)""")
        assertEquals(
            "FastIdle must be the outer rule: @get:Rule(order = FastIdle.OUTER)",
            emptyList<String>(), composeClasses.filterNot { outer.containsMatchIn(it.readText()) }.map { it.name }.sorted(),
        )
    }

    /**
     * ⭐ No test class picks its own Android SDK. Robolectric builds one sandbox per SDK in every JVM, 16 to 60 s
     * each, so one `@Config(sdk = [34])` costs a whole extra sandbox wherever it lands; d57ccaec (2026-12-17) dropped
     * two for that, and 1.6.461 to 1.6.467 added four back. Every golden is drawn at robolectric.properties' 35.
     */
    @Test
    fun noTestClassPinsItsOwnSdk() {
        assertTrue("test sources not found from ${File(".").absolutePath}", sources.isDirectory)
        // ⚠ The long spelling too: DownloadJobTest wrote it, and cost 8 s a run (2026-12-29).
        val pin = Regex("""@(org\.robolectric\.annotation\.)?Config\([^)]*\bsdk\s*=""")
        for (s in listOf("@Config(sdk = [33])", "@org.robolectric.annotation.Config(sdk = [33])")) assertTrue(s, pin.containsMatchIn(s))
        val all = sources.walk().filter { it.isFile && it.extension == "kt" && it.name != "TestHygieneTest.kt" }.toList()
        // ⚠ The control: a scan that finds no @Config at all would pass for the wrong reason.
        val configured = all.count { "@Config(" in it.readText() }
        assertTrue("found only $configured files with @Config; is the scan broken?", configured >= 20)
        assertEquals(
            "test classes that pin their own SDK (an extra Robolectric sandbox in each JVM that runs them)",
            emptyList<String>(), all.filter { pin.containsMatchIn(it.readText()) }.map { it.name }.sorted(),
        )
    }

    /**
     * ⭐ Audit A03-12: no render writes debug copies of a person's photo to shared storage. A hunt left on did, on
     * every inpaint with placed objects; and what it left on phones is in Clean temp files' list.
     */
    @Test
    fun noRenderDumpsThePhotoToSharedStorage() {
        val dumps = File("src/main/java").walk().filter { it.isFile && it.extension == "kt" }
            .filter { f -> Regex("""getExternalFilesDir\("[a-z-]*debug"\)""").containsMatchIn(f.readText()) }
            .map { it.name }.toList()
        assertEquals(emptyList<String>(), dumps)
        assertTrue("objects-debug" in TempCleaner.SCRATCH_DIRS)
    }

    /**
     * ⭐ Audit A05: no raw NUL byte in a source file. Four files held one inside a string or char literal (the op/arg
     * separator, two cache keys), and ripgrep and git then read the whole file as binary: searches missed lines in
     * `MainActivity.kt` and `HarnessViewModel.kt`. Write the escape, `\\u0000`.
     */
    @Test
    fun noSourceFileHoldsARawNulByte() {
        val roots = listOf(File("src/main/java"), File("src/test/java"), File("src/main/res/values"))
        val files = roots.flatMap { r -> r.walk().filter { it.isFile && it.extension in setOf("kt", "java", "xml") }.toList() }
        assertTrue("found only ${files.size} source files; is the scan broken?", files.size >= 200)
        assertEquals(emptyList<String>(), files.filter { f -> f.readBytes().any { it == 0.toByte() } }.map { it.name }.sorted())
    }
}
