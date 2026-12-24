package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.canvas.DropdownSlider
import com.abrah.nightmare.canvas.SliderChoice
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
}
