package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ TG-081: the "Material 3 style" switch is Material 3 Expressive, and it takes no more room than Violet Studio. */
@RunWith(RobolectricTestRunner::class)
class ExpressiveTest {
    @get:Rule
    val rule = createComposeRule()

    private val parts: Map<String, @Composable (Modifier) -> Unit> = mapOf(
        "bar" to { m -> StudioLinearProgress({ 0.4f }, m.fillMaxWidth()) },
        "bar without an end" to { m -> StudioLinearProgress(null, m.fillMaxWidth()) },
        "run bar" to { m -> StudioLinearProgress({ 0.4f }, m.fillMaxWidth(), thickness = 6.dp) },
        "spinner" to { m -> StudioCircularProgress(m.size(24.dp)) },
        "ring" to { m -> StudioCircularProgress(m.size(22.dp), progress = { 0.4f }) },
        "chip" to { m -> StudioFilterChip(true, {}, { Text("Euler") }, m) },
        "button" to { m -> StudioButton({}, m) { Text("Run") } },
        "outlined" to { m -> StudioOutlinedButton({}, m) { Text("Cancel") } },
        "compact" to { m -> StudioTextButton({}, m) { Text("Change") } },
        "tonal" to { m -> StudioTonalButton({}, m) { Text("Use") } },
    )

    /** ⚠ The clock stands still: a wave and a spinner never settle. Both styles side by side, one content per test.
     * ⚠ The tag sits on a box AROUND the part: a bar's own node also counts 10dp above and below that only a screen reader sees. */
    @Test
    fun noPartIsTallerWithTheSwitchOn() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Column {
                for (on in listOf(false, true)) NightmareTheme(darkTheme = true, material3 = on) {
                    Column { for ((name, part) in parts) Box(Modifier.testTag("$name $on")) { part(Modifier) } }
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        fun h(tag: String): Dp = rule.onNodeWithTag(tag).getUnclippedBoundsInRoot().height
        val taller = parts.keys.filter { h("$it true") > h("$it false") + 0.5.dp }.map { "$it: ${h("$it false")} -> ${h("$it true")}" }
        assertEquals(emptyList<String>(), taller)
    }

    @Test
    fun theSwitchBringsExpressiveMotionAndHeadingsAndOffKeepsTheStandardOnes() {
        val motion = mutableMapOf<Boolean, MotionScheme>()
        val title = mutableMapOf<Boolean, FontWeight?>()
        rule.setContent {
            for (on in listOf(false, true)) NightmareTheme(darkTheme = true, material3 = on) {
                motion[on] = MaterialTheme.motionScheme
                title[on] = MaterialTheme.typography.titleMedium.fontWeight
            }
        }
        rule.waitForIdle()
        assertSame(MotionScheme.standard(), motion[false])
        assertSame(MotionScheme.expressive(), motion[true])
        assertEquals(FontWeight.SemiBold, title[false])
        assertEquals(FontWeight.Bold, title[true])
    }
}
