package com.abrah.nightmare.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.goldenPath
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The notice over Results while a picture is enlarged: one, one of a selection, and a long name. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w393dp-h851dp-xxhdpi")
class UpscalingNoticeTest {
    @Test fun light() = shoot("upscaling-notice-light", false)
    @Test fun dark() = shoot("upscaling-notice-dark", true)
    @Test fun material3() = shoot("upscaling-notice-material3", true, material3 = true)
    @Test @Config(qualifiers = "ru-w393dp-h851dp-xxhdpi") fun russian() = shoot("upscaling-notice-ru", true)
    @Test @Config(qualifiers = "ja-w393dp-h851dp-xxhdpi") fun japanese() = shoot("upscaling-notice-ja", true)

    // ⚠ With a clock of its own, stopped: the spinner never ends, and [com.abrah.nightmare.drawGolden] waits until nothing moves.
    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER) val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule val rule = createComposeRule()

    private fun shoot(name: String, dark: Boolean, material3: Boolean = false) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            NightmareTheme(darkTheme = dark, material3 = material3) {
                Column(Modifier.background(MaterialTheme.colorScheme.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.testTag("notice0")) { UpscalingNotice("Kandinsky 4x", null) {} }
                    Box(Modifier.testTag("notice1")) { UpscalingNotice("Remacri 4x", 3 to 12) {} }
                    Box(Modifier.testTag("notice2")) { UpscalingNotice("WinkyUpscaler 2 Detailed 4x", null) {} }
                }
            }
        }
        rule.mainClock.advanceTimeBy(500)
        // ⭐ As high as it was before it had the button, whatever the name and the language.
        for (i in 0..2) assertEquals("notice $i", 48f, rule.onNodeWithTag("notice$i").getUnclippedBoundsInRoot().run { bottom - top }.value - 8f, .5f)
        rule.onRoot().captureRoboImage(goldenPath(this, name))
    }
}
