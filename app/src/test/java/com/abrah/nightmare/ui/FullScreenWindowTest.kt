package com.abrah.nightmare.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Every window that fills the screen keeps its last row clear of the navigation bar (the user, 2026-12-28: Review's Delete and Keep
 * sat under it). Inside a Compose dialog `WindowInsets` stay 0, so only [fullScreenDialogPadding] (or [PullDownSheet]) knows the bar.
 * ⚠ A scan of the sources: Robolectric has no bars, so no picture can show it.
 */
class FullScreenWindowTest {
    private val src = File("src/main/java/com/abrah/nightmare")
    private val wide = Regex("""usePlatformDefaultWidth\s*=\s*false""")
    private val blind = Regex("""\b(safeDrawingPadding|safeContentPadding|navigationBarsPadding|systemBarsPadding|statusBarsPadding|imePadding)\(""")

    /** The dialog whose properties stand at [at]: from its `Dialog(` to the brace that closes its content. */
    private fun dialogAt(s: String, at: Int): String {
        val start = s.lastIndexOf("Dialog(", s.lastIndexOf("DialogProperties(", at) - 1)
        var i = s.indexOf('(', start)
        fun close(open: Char, shut: Char): Int {
            var d = 0
            while (i < s.length) { if (s[i] == open) d++ else if (s[i] == shut && --d == 0) return i++; i++ }
            return s.length
        }
        close('(', ')')
        i = s.indexOf('{', i)
        return s.substring(start, close('{', '}'))
    }

    private fun problems(name: String, text: String): List<String> {
        // ⚠ Comments name the very functions that are refused.
        val s = text.replace(Regex("""/\*[\s\S]*?\*/"""), "").replace(Regex("""//.*"""), "")
        return wide.findAll(s).mapNotNull { m ->
            val d = dialogAt(s, m.range.first)
            when {
                blind.containsMatchIn(d) -> "$name: ${blind.find(d)!!.groupValues[1]} is 0 inside a dialog"
                "fullScreenDialogPadding()" !in d && "sheetInsets(" !in d -> "$name: a full-screen dialog without fullScreenDialogPadding()"
                "decorFitsSystemWindows = false" !in d -> "$name: fullScreenDialogPadding() needs decorFitsSystemWindows = false"
                else -> null
            }
        }.toList()
    }

    @Test
    fun everyFullScreenDialogKnowsTheNavigationBar() {
        val files = src.walk().filter { it.extension == "kt" }.map { it to it.readText() }.toList()
        assertTrue("the scan finds the windows", files.sumOf { (_, t) -> wide.findAll(t).count() } >= 5)
        assertEquals("", files.flatMap { (f, t) -> problems(f.name, t) }.joinToString("\n"))
        // ⚠ Material's sheet is a dialog too: every sheet is a [PullDownSheet].
        assertEquals("", files.filter { (_, t) -> Regex("""^\s*(androidx\.compose\.material3\.)?ModalBottomSheet\(""", RegexOption.MULTILINE).containsMatchIn(t) }.joinToString { it.first.name })
    }

    /** ⭐ The three ways it went wrong, refused. */
    @Test
    fun theScanSeesTheMistake() {
        fun d(props: String, body: String) = "Dialog(onDismissRequest = ::x, properties = DialogProperties($props)) {\n Column($body) { }\n}"
        val edge = "usePlatformDefaultWidth = false, decorFitsSystemWindows = false"
        assertEquals(1, problems("review", d("usePlatformDefaultWidth = false", "Modifier.fillMaxSize().safeDrawingPadding()")).size)
        assertEquals(1, problems("bare", d(edge, "Modifier.fillMaxSize()")).size)
        assertEquals(1, problems("fitted", d("usePlatformDefaultWidth = false", "Modifier.padding(fullScreenDialogPadding())")).size)
        assertEquals(0, problems("good", d(edge, "Modifier.padding(fullScreenDialogPadding())")).size)
        assertEquals(0, problems("small", d("dismissOnBackPress = false", "Modifier")).size)
    }

    /** ⭐ A bubble opens over its (i) sooner than behind the bar. */
    @Test
    fun aBubbleStaysOffTheBar() {
        val window = androidx.compose.ui.unit.IntSize(400, 800)
        val icon = androidx.compose.ui.unit.IntRect(100, 640, 140, 680)
        fun y(clear: Int) = BesideAnchor(10, clear).calculatePosition(icon, window, androidx.compose.ui.unit.LayoutDirection.Ltr, androidx.compose.ui.unit.IntSize(200, 90)).y
        assertEquals("room without a bar", 685, y(0))
        assertEquals("over the icon, off the bar", 545, y(48))
    }
}
