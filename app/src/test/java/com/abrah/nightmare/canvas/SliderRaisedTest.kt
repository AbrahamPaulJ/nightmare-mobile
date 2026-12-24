package com.abrah.nightmare.canvas

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.abrah.nightmare.Widget
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Review knob-parity-8: Music's Tempo at 20 ran at another tempo while its slider said 20; it says what runs, 30. */
@RunWith(RobolectricTestRunner::class)
class SliderRaisedTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun aNumberTheRunRaisesShowsWhatItIsRaisedTo() {
        // ⚠ No hint: the real one reads "30 to 300", which would match the numbers looked for.
        val bpm = Widget(name = "bpm", type = "int", default = "0", min = 0.0, max = 300.0, leastAboveZero = 30)
        rule.setContent { NightmareTheme { SliderRow(bpm, current = "20", onSet = {}) } }
        rule.onAllNodesWithText("30", substring = true).assertCountEquals(1)
        rule.onAllNodesWithText("20", substring = true).assertCountEquals(0)
    }

    /** ⭐ Second reader of knob-parity-8: the thumb stood at 20 while the readout said 30. */
    @Test
    fun theThumbSitsAtTheRaisedNumber() {
        val bpm = Widget(name = "bpm", type = "int", default = "0", min = 0.0, max = 300.0, leastAboveZero = 30)
        rule.setContent { NightmareTheme { SliderRow(bpm, current = "20", onSet = {}) } }
        val info = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(30f, info.current, 0.01f)
    }
}
