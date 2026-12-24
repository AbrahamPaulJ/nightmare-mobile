package com.abrah.nightmare.canvas

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import com.abrah.nightmare.Widget
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review accessibility-and-small-screens-2: a knob slider told TalkBack only a percent of its track, with no name, and
 * on a fine knob that percent is of a square-root track (CFG 2 on 1..20 read as about 23 percent).
 */
@RunWith(RobolectricTestRunner::class)
class SliderSpeaksTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    /** The track itself: named, and a range. */
    private fun slider(name: String) =
        hasContentDescription(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    private fun says(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    @Test
    fun aFineKnobSaysItsNameAndItsValue() {
        val cfg = Widget(name = "cfg", type = "float", default = "7", min = 1.0, max = 20.0, fine = true)
        rule.setContent { NightmareTheme { SliderRow(cfg, current = "2.0", onSet = {}, label = "Guidance") } }
        rule.onNode(slider("Guidance")).assert(says("2.0"))
    }

    @Test
    fun anIntKnobSaysItsUnit() {
        val temp = Widget(name = "limit", type = "int", default = "40", min = 30.0, max = 50.0)
        rule.setContent { NightmareTheme { SliderRow(temp, current = "42", onSet = {}, label = "Limit", unit = " °C") } }
        rule.onNode(slider("Limit")).assert(says("42 °C"))
    }

    @Test
    fun theMaskSliderSaysWhichParameterAndItsReadout() {
        rule.setContent {
            NightmareTheme {
                DropdownSlider(
                    listOf(
                        SliderChoice("Size", 0.1f, 0f..0.25f, "102 px", {}),
                        SliderChoice("Feather", 0f, 0f..0.1f, "0 px", {}),
                    ),
                    chooseDescription = "choose",
                )
            }
        }
        rule.onNode(slider("Size")).assert(says("102 px"))
    }
}
