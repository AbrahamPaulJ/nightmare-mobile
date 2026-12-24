package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.ui.NightmareTheme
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
 * ⭐ Review accessibility-and-small-screens-6: during the decode the run frame's 34 sp label, '28/28 · декодирование'
 * in Russian, was wider than the frame. It wrapped to two lines and squeezed the elapsed-time clock beside it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "ru-w411dp-h891dp-xxhdpi")
class RunFrameLabelTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun theDecodeWordIsSmallerThanTheCount() {
        val t = stepLabelText("28/28 · decoding", "decoding", decoding = true)
        assertEquals("28/28 · decoding", t.text)
        assertEquals(1, t.spanStyles.size)
        assertEquals(" · decoding", t.text.substring(t.spanStyles[0].start, t.spanStyles[0].end))
        assertTrue(stepLabelText("41%", "decoding", decoding = false).spanStyles.isEmpty())
    }

    @Test
    fun theDecodeLabelKeepsOneLineAndTheClockKeepsItsWidth() = labelAndClockFit(fontScale = 1f)

    @Test
    fun theDecodeLabelAndTheClockFitAtALargeFont() = labelAndClockFit(fontScale = 1.5f)

    private fun labelAndClockFit(fontScale: Float) {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                NightmareTheme(darkTheme = true) {
                    Surface {
                        RunFrame(
                            RunLogState(
                                lines = listOf(RunLine("n2", "rendering")),
                                now = "generate",
                                step = 28 to 29,
                                askedSteps = 28,
                                lastIsDecode = true,
                                startedAtMs = 1L,
                            ),
                            aspect = 2f / 3f,
                            modifier = Modifier.width(320.dp),
                            fullLogOnTap = false,
                        )
                    }
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText("28/28", substring = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val label = layouts.single()
        val measured = "needs ${label.multiParagraph.maxIntrinsicWidth} px, has ${label.size.width} of ${label.layoutInput.constraints.maxWidth}"
        assertEquals("one line", 1, label.lineCount)
        assertFalse("the decode word is not cut: $measured", label.hasVisualOverflow)

        val clock = Regex("""^-?\d+(ms|[.,]\d+s|m\d\ds)$""")
        val clocks = rule.onAllNodes(
            SemanticsMatcher("the clock") { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { clock.matches(it.text) } == true },
        ).fetchSemanticsNodes()
        val least = with(rule.density) { 20.dp.toPx() }
        assertTrue("the clock keeps its width", clocks.single().size.width >= least)
    }
}
