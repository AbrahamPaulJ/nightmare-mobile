package com.abrah.nightmare.canvas

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.abrah.nightmare.Widget
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ Audit A10-6: a picture read with 100 steps runs 100, and its slider, which ends at 60, said 60. */
@RunWith(RobolectricTestRunner::class)
class SliderPastItsEndTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun theNumberIsTheOneTheRunUses() {
        val steps = Widget(name = "steps", type = "int", default = "20", min = 1.0, max = 60.0)
        rule.setContent { NightmareTheme { SliderRow(steps, current = "100", onSet = {}) } }
        rule.onAllNodesWithText("100", substring = true).assertCountEquals(1)
        rule.onAllNodesWithText("60", substring = true).assertCountEquals(0)
    }
}
