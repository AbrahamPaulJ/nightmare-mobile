package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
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
        val t = stepLabelText("28/28 · decoding", "decoding")
        assertEquals("28/28 · decoding", t.text)
        assertEquals(1, t.spanStyles.size)
        assertEquals(" · decoding", t.text.substring(t.spanStyles[0].start, t.spanStyles[0].end))
        assertTrue(stepLabelText("41%", null).spanStyles.isEmpty())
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

    /** One line's text layout, and whether all of [count] can be read in it. */
    private fun countIsWhole(count: String, what: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithText(count, substring = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val l = layouts.single()
        val at = l.layoutInput.text.text.indexOf(count)
        val line = l.getLineForOffset(at)
        assertTrue("$what: the count is cut in '${l.layoutInput.text.text}'", l.getLineEnd(line, visibleEnd = true) >= at + count.length &&
            l.getBoundingBox(at + count.length - 1).right <= l.size.width + 1f)
    }

    private fun clockWidth(): Int {
        val clock = Regex("""^-?\d+(ms|[.,]\d+s|m\d\ds)$""")
        return rule.onAllNodes(
            SemanticsMatcher("the clock") { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { clock.matches(it.text) } == true },
        ).fetchSemanticsNodes().single().size.width
    }

    /** ⭐ "writing the melody 250/..." (the user's phone, 2026-12-26): the count is whole in every language, at 360 dp, at any font size. */
    @Test
    fun aPhasesCountIsNeverCut() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        var case by androidx.compose.runtime.mutableStateOf(Triple("en", 1f, "pose"))
        var forming by androidx.compose.runtime.mutableStateOf(false)
        val picture = androidx.compose.ui.graphics.ImageBitmap(8, 8)
        rule.setContent {
            val (tag, font, phase) = case
            val ctx = app.createConfigurationContext(android.content.res.Configuration(app.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(tag)) })
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, font),
                androidx.compose.ui.platform.LocalContext provides ctx,
            ) {
                NightmareTheme(darkTheme = true) {
                    Surface {
                        RunFrame(
                            RunLogState(now = "ACE-Music V1 Flash", step = 2500 to 7500, phase = phase, startedAtMs = 1L),
                            aspect = 1f, modifier = Modifier.width(336.dp), fullLogOnTap = false,
                            forming = picture.takeIf { forming },
                        )
                    }
                }
            }
        }
        val least = with(rule.density) { 20.dp.toPx() }
        for (slim in listOf(false, true)) for (tag in listOf("en", "ru", "zh", "ja", "ko")) for (font in listOf(1f, 1.3f, 2f))
            for (phase in listOf("composing", "writing the melody", "pose", "as is")) {
                forming = slim
                case = Triple(tag, font, phase)
                rule.waitForIdle()
                countIsWhole("2500/7500", "$tag, font $font, $phase, slim line $slim")
                assertTrue("$tag, font $font, $phase, slim line $slim: the clock keeps its width", clockWidth() >= least)
            }
    }

    /** The canvas's run log: the name and the count wrap, and leave the clock its place. */
    @Test
    fun theRunLogsClockKeepsItsPlace() {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.5f)) {
                NightmareTheme(darkTheme = true) {
                    Surface {
                        androidx.compose.foundation.layout.Box(Modifier.width(336.dp)) {
                            RunLogPanel(RunLogState(now = "ACE-Music V1 Flash, a long name", step = 2500 to 7500, phase = "writing the melody", startedAtMs = 1L))
                        }
                    }
                }
            }
        }
        countIsWhole("2500/7500", "the run log")
        assertTrue("the clock keeps its width", clockWidth() >= with(rule.density) { 20.dp.toPx() })
    }
}
