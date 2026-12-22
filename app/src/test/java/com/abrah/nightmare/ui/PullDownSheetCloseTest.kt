package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ Audit A13-2: a finger on the top bar while the sheet was going cancelled its close, and nothing could close it again. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class PullDownSheetCloseTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun aFingerOnTheBarWhileItClosesDoesNotHoldIt() {
        var closed = 0
        rule.setContent {
            NightmareTheme { PullDownSheet(onDismiss = { closed++ }) { Box(Modifier.fillMaxWidth().height(400.dp)) } }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        val bar = rule.onNodeWithContentDescription("Close")
        // ⚠ The finger is down and dragging BEFORE the close starts, so its next move lands inside the 180 ms.
        bar.performTouchInput { down(Offset(-200f, center.y)); moveBy(Offset(0f, 60f)); moveBy(Offset(0f, 10f)) }
        rule.mainClock.advanceTimeBy(32)
        androidx.test.espresso.Espresso.pressBackUnconditionally()
        rule.mainClock.advanceTimeBy(48)
        bar.performTouchInput { moveBy(Offset(0f, 5f)) }
        rule.mainClock.advanceTimeBy(48)
        bar.performTouchInput { moveBy(Offset(0f, 5f)); up() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.runOnIdle { assertEquals("closed once", 1, closed) }
    }
}
