package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.FastIdle
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ Press and hold any icon shows its hint; a tap shows none (the user, 2026-12-22). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xxhdpi")
class IconHintTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private var taps = 0

    private fun show(enabled: Boolean = true) = rule.setContent {
        NightmareTheme(darkTheme = true) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                HintIconButton(onClick = { taps++ }, hint = "delete this picture", enabled = enabled) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                }
            }
        }
    }

    @Test
    fun aHoldShowsTheHintPressesNothingAndGoesByItself() {
        show()
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("delete this picture").performTouchInput { longClick() }
        rule.mainClock.advanceTimeBy(200)
        rule.onNodeWithText("Delete this picture").assertExists()
        assertEquals(0, taps)
        rule.mainClock.advanceTimeBy(2_500)
        rule.onNodeWithText("Delete this picture").assertDoesNotExist()
    }

    @Test
    fun aTapPressesAndShowsNothing() {
        show()
        rule.onNodeWithContentDescription("delete this picture").performClick()
        rule.waitForIdle()
        assertEquals(1, taps)
        rule.onNodeWithText("Delete this picture").assertDoesNotExist()
    }

    @Test
    fun aDimmedIconStillSaysWhatItIs() {
        show(enabled = false)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("delete this picture").performTouchInput { longClick() }
        rule.mainClock.advanceTimeBy(200)
        rule.onNodeWithText("Delete this picture").assertExists()
    }

    /** ⚠ Two small icons side by side: a tap anywhere on one is that one's. */
    @Test
    fun aSmallIconKeepsItsOwnTaps() {
        val pressed = mutableListOf<String>()
        rule.setContent {
            androidx.compose.foundation.layout.Row {
                for (n in listOf("share", "close")) HintIconButton(onClick = { pressed += n }, hint = n, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                }
            }
        }
        for (x in listOf(0.1f, 0.5f, 0.9f)) for (n in listOf("share", "close")) {
            rule.onNodeWithContentDescription(n).performTouchInput { click(percentOffset(x, 0.5f)) }
        }
        assertEquals(listOf("share", "close", "share", "close", "share", "close"), pressed)
    }

    // ---- no icon forgotten -------------------------------------------------------------------------

    /** ⚠ Icons that describe themselves and are no button of their own: a word stands beside them, or they are a mark. */
    private val notButtons = setOf(
        "MaskWindow.kt" to "chooseDescription",
        "ModelBrowser.kt" to "R.string.mb_back",
        "ResultsScreen.kt" to "R.string.results_cd_clip",
        "ResultsScreen.kt" to "R.string.upscale_cd_choose_model",
    )

    @Test
    fun everyIconButtonInTheAppHasItsHint() {
        val src = listOf("src/main/java", "app/src/main/java").map(::File).first { it.isDirectory }
        val bad = mutableListOf<String>()
        var seen = 0
        src.walkTopDown().filter { it.extension == "kt" && it.name != "IconHint.kt" }.forEach { f ->
            val s = f.readText()
            fun line(at: Int) = "${f.name}:${s.substring(0, at).count { it == '\n' } + 1}"
            seen += Regex("""\bHint(Filled)?(IconButton|FilterChip)\(""").findAll(s).count()
            Regex("""(?<!\w)(Filled|FilledTonal|Outlined)?Icon(Toggle)?Button\(""").findAll(s).forEach { bad += "${line(it.range.first)} is a bare ${it.value}" }
            Regex("""(?<!\w)Icon\(""").findAll(s).forEach { m ->
                val call = s.substring(m.range.first, end(s, m.range.last))
                val said = Regex("""contentDescription\s*=\s*([\s\S]{1,90})""").find(call)?.groupValues?.get(1)
                    ?: Regex("""^Icon\([^,]+,\s*(stringResource[\s\S]{1,90})""").find(call)?.groupValues?.get(1) ?: return@forEach
                if (!said.startsWith("null") && notButtons.none { it.first == f.name && it.second in said }) {
                    bad += "${line(m.range.first)} describes itself, so its button has no hint"
                }
            }
        }
        assertTrue("$seen icon buttons found", seen > 100)
        assertEquals("give each a hint (ui/IconHint.kt)", emptyList<String>(), bad)
    }

    /** The end of the call whose bracket opens at [open]. */
    private fun end(s: String, open: Int): Int {
        var depth = 0
        for (i in open until s.length) when (s[i]) { '(' -> depth++; ')' -> if (--depth == 0) return i + 1 }
        return s.length
    }
}
