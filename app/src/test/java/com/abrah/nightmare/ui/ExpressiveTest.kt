package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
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
    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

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

    /** ⭐ A finger finds every control as easily as before: at least 48dp each way, with the switch off and on. */
    @Test
    fun everyControlKeepsA48dpTarget() {
        val controls: Map<String, @Composable () -> Unit> = mapOf(
            "chip" to { StudioFilterChip(false, {}, { Text("2x") }) },
            "picked chip" to { StudioFilterChip(true, {}, { Text("2x") }) },
            "suggestion" to { StudioSuggestionChip({}) { Text("long hair") } },
            "icon chip" to { HintFilterChip(false, {}, "Brush", { Box(Modifier.size(18.dp)) }) },
            "icon" to { HintIconButton({}, "Share") { Box(Modifier.size(24.dp)) } },
            "filled icon" to { HintFilledIconButton({}, "Send") { Box(Modifier.size(24.dp)) } },
            "button" to { StudioButton({}) { Text("Run") } },
            "outlined" to { StudioOutlinedButton({}) { Text("OK") } },
            "compact" to { StudioTextButton({}) { Text("OK") } },
            "tonal" to { StudioTonalButton({}) { Text("Use") } },
        )
        rule.setContent {
            Column {
                for (on in listOf(false, true)) NightmareTheme(darkTheme = true, material3 = on) {
                    for ((name, c) in controls) Box(Modifier.testTag("$name $on").padding(24.dp)) { c() }
                }
            }
        }
        rule.waitForIdle()
        val small = mutableListOf<String>()
        for (on in listOf(false, true)) for (name in controls.keys) {
            val n = rule.onNode(hasClickAction() and hasAnyAncestor(hasTestTag("$name $on"))).fetchSemanticsNode()
            val t = n.touchBoundsInRoot
            val d = n.layoutInfo.density.density
            if (t.width / d < 47.5f || t.height / d < 47.5f) small += "$name $on: ${t.width / d} x ${t.height / d}"
        }
        assertEquals(emptyList<String>(), small)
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
