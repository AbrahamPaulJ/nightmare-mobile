package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.Dp
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ With Android's "Remove animations" the Material 3 style's spinner is the plain one: Expressive's shape goes on jumping,
 * its timer does not follow the setting. Told apart by their own sizes, 48dp for the shape and 40dp for the ring.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalTestApi::class)
class RemovedAnimationsTest {
    private class Scale(override val scaleFactor: Float) : MotionDurationScale

    private fun spinnerWidth(scale: Float): Dp {
        var width = Dp.Unspecified
        runComposeUiTest(effectContext = Scale(scale)) {
            mainClock.autoAdvance = false
            setContent {
                NightmareTheme(darkTheme = true, material3 = true) { Box(Modifier.testTag("spinner")) { StudioCircularProgress() } }
            }
            mainClock.advanceTimeByFrame()
            width = onNodeWithTag("spinner").getUnclippedBoundsInRoot().let { it.right - it.left }
        }
        return width
    }

    @Test
    fun theMorphingShapeOnlyWithAnimations() {
        assertEquals("animations on", 48f, spinnerWidth(1f).value, 0.5f)
        assertEquals("animations removed", 40f, spinnerWidth(0f).value, 0.5f)
    }
}
