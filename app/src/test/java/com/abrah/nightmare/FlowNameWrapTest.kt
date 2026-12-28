package com.abrah.nightmare

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.WorkflowsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ No flow's name is cut inside a word, at the phone widths in use: the (i) beside it took the room (1.6.490). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlowNameWrapTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule val rule = createComposeRule()

    @Test @Config(qualifiers = "w420dp-h6000dp-mdpi")
    fun english() = check()

    @Test @Config(qualifiers = "ru-w420dp-h6000dp-mdpi")
    fun russian() = check()

    private fun check() {
        var w by mutableIntStateOf(320)
        rule.setContent {
            NightmareTheme {
                // The library page keeps 16 dp free on each side.
                Box(Modifier.width(w.dp - 32.dp).fillMaxHeight()) {
                    WorkflowsScreen(
                        recipes = RECIPES, saved = emptyList(), error = null,
                        onOpenRecipe = {}, onOpenSaved = {}, onDeleteSaved = {},
                    )
                }
            }
        }
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        val cut = mutableListOf<String>()
        for (width in listOf(320, 360, 375, 384, 393, 411)) {
            w = width
            rule.waitForIdle()
            var seen = 0
            for (name in RECIPES.map { r -> r.labelRes?.let { app.getString(it) } ?: r.label }.distinct()) {
                for (node in rule.onAllNodes(hasText(name), useUnmergedTree = true).fetchSemanticsNodes()) {
                    val out = mutableListOf<TextLayoutResult>()
                    node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
                    val l = out.firstOrNull() ?: continue
                    seen++
                    for (i in 0 until l.lineCount - 1) {
                        val e = l.getLineEnd(i)
                        if (name[e - 1].isLetter() && name[e].isLetter()) cut += "$width: ${name.take(e)}|${name.drop(e)}"
                    }
                }
            }
            assertTrue("only $seen names found at $width", seen >= RECIPES.size / 2)
        }
        assertEquals("", cut.joinToString("\n"))
    }
}
