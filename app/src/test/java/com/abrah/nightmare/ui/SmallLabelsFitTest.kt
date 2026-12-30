package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.Node
import com.abrah.nightmare.PromptNode
import com.abrah.nightmare.canvas.ChoiceDropdown
import com.abrah.nightmare.canvas.DropdownSlider
import com.abrah.nightmare.canvas.PrefixToggle
import com.abrah.nightmare.canvas.SliderChoice
import com.abrah.nightmare.canvas.rememberPrefixFold
import com.abrah.nightmare.goldenPath
import com.github.takahirom.roborazzi.captureRoboImage
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ Review accessibility-and-small-screens-7: one-line labels that were cut with no ellipsis. The Library's Models /
 * Flows card broke its name mid-letter on a 360 dp phone at a large font, and the mask brush readout's fixed 56 dp
 * wrapped the unit of '256 пикс.' away.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h800dp-xxhdpi")
class SmallLabelsFitTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    /**
     * ⚠ Not `hasVisualOverflow` / `didOverflowHeight` on what this returns. For a plain String the semantics action lays the
     * text out AGAIN, as wide as the parent allows, but reports the size on screen: a label narrower than its room always
     * "overflows" in width. And `didOverflowHeight` is also true for every line that ends in an ellipsis.
     */
    private fun layoutOf(text: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    @Test
    fun aLibraryCardTooNarrowForItsNameEndsInAnEllipsis() {
        rule.setContent {
            NightmareTheme {
                Box(Modifier.width(96.dp)) {
                    LibraryToggleCard(Icons.Filled.Star, "Models", selected = true, modifier = Modifier.width(96.dp)) {}
                }
            }
        }
        val name = layoutOf("Models")
        assertEquals(1, name.lineCount)
        assertTrue("cut with an ellipsis", name.isLineEllipsized(0))
        // ⚠ A word broken mid-letter ends its line at the break; an ellipsized line still ends at the end of the text.
        assertEquals("no second line broken off", "Models".length, name.getLineEnd(0))
        assertTrue("the line's full height shows", name.size.height >= name.multiParagraph.height)
    }

    @Test
    fun theMaskReadoutKeepsItsUnit() {
        rule.setContent {
            NightmareTheme {
                DropdownSlider(listOf(SliderChoice("Размер", 0.25f, 0f..0.25f, "256 пикс.", {})), chooseDescription = "choose")
            }
        }
        val readout = layoutOf("256 пикс.")
        assertEquals(1, readout.lineCount)
        assertFalse("the unit is not wrapped away", readout.multiParagraph.didExceedMaxLines)
        val needs = readout.multiParagraph.maxIntrinsicWidth
        assertTrue("the whole readout shows: needs $needs px, has ${readout.size.width}", readout.size.width >= needs)
        assertTrue("the line's full height shows", readout.size.height >= readout.multiParagraph.height)
    }

    /** ⭐ The heights themselves: 44dp for a field, 40 for a Library card, and the search box the same with its ✕ as without. */
    @Test
    fun theSmallerControlsHaveTheirHeights() {
        var query by androidx.compose.runtime.mutableStateOf("")
        fun tag(t: String) = Modifier.testTag(t)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Column(Modifier.padding(12.dp)) {
                    LibraryToggleCard(Icons.Filled.Star, "Models", selected = true, modifier = tag("card")) {}
                    StudioTextField("12345", {}, tag("field"), singleLine = true)
                    SearchBox(query, { query = it }, tag("search"), hint = "Search models")
                }
            }
        }
        rule.onNodeWithTag("card").assertHeightIsEqualTo(40.dp)
        rule.onNodeWithTag("field").assertHeightIsEqualTo(44.dp)
        rule.onNodeWithTag("search").assertHeightIsEqualTo(44.dp)
        rule.runOnIdle { query = "anime" }
        rule.waitForIdle()
        rule.onNodeWithTag("search").assertHeightIsEqualTo(44.dp)
    }

    /** ⭐ The smaller fields, dropdown, cards and Prefix toggle (the user, 2026-12-30) at the largest font: they grow, nothing is cut. */
    @Test
    @Config(fontScale = 2f)
    fun theSmallerControlsGrowWithTheFont() {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                Surface {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LibraryToggleCard(Icons.Filled.Star, "Models", selected = true, modifier = Modifier.weight(1f)) {}
                            LibraryToggleCard(Icons.Filled.Star, "Flows", selected = false, modifier = Modifier.weight(1f)) {}
                        }
                        PrefixToggle(rememberPrefixFold(Node("prompt", PromptNode.name), ModelCatalog.builtIn.first())!!)
                        ChoiceDropdown("Scheduler", null, listOf("Euler gy"), "Euler gy", {})
                        StudioTextField("12345 gy", {}, Modifier.fillMaxWidth(), label = { Text("Seed") }, singleLine = true)
                        StudioTextField("", {}, Modifier.fillMaxWidth(), placeholder = { Text("Search gy") }, singleLine = true)
                    }
                }
            }
        }
        rule.waitForIdle()
        for (t in listOf("Prefix", "Euler gy", "12345 gy", "Search gy")) {
            val l = layoutOf(t)
            assertEquals(t, 1, l.lineCount)
            assertTrue("$t: the line's full height shows", l.size.height >= l.multiParagraph.height)
            val whole = rule.onNodeWithText(t, useUnmergedTree = true).fetchSemanticsNode()
            assertTrue("$t is cut: ${whole.boundsInRoot} of ${whole.size}", whole.boundsInRoot.height >= whole.size.height - 1)
        }
        rule.onRoot().captureRoboImage(goldenPath(this, "small-controls-big-font"))
    }
}
