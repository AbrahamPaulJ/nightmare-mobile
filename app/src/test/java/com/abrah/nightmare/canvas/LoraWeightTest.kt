package com.abrah.nightmare.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.LoraSpec
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ GitHub #210: a LoRA turned off and on again came back at 1, and its slider jumped under the finger. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class LoraWeightTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val name = "style.safetensors"
    private val slider = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    @Before
    fun clean() = LoraLibrary.rememberWeight(ctx, name, LoraSpec.FULL)

    private var spec by mutableStateOf("")
    private var writes = 0
    private var open by mutableStateOf(true)

    private fun show(start: String, negative: Boolean = true) {
        spec = start
        rule.setContent {
            NightmareTheme {
                if (open) LoraPickerContent(listOf(name to 8L), spec, onSet = { spec = it; writes++ }, allowNegative = negative)
            }
        }
    }

    @Test
    fun offAndOnKeepsTheWeight() {
        show("$name@1.35")
        rule.onNode(isToggleable()).performClick()
        rule.runOnIdle { assertEquals("", spec) }
        // ⭐ Through a closed picker too.
        open = false
        rule.waitForIdle()
        open = true
        rule.waitForIdle()
        rule.onNode(isToggleable()).performClick()
        rule.runOnIdle { assertEquals("$name@1.35", spec) }
    }

    /** ⚠ A negative weight from a DiT node is not one an SD node can use. */
    @Test
    fun aNegativeWeightIsNotGivenToANodeThatCannotUseIt() {
        LoraLibrary.rememberWeight(ctx, name, -0.5)
        show("", negative = false)
        rule.onNode(isToggleable()).performClick()
        rule.runOnIdle { assertEquals(name, spec) }
    }

    /**
     * ⭐⭐ The finger crosses the widths of "1", "1.05" and "1.2": the track must not move under it, and the node is written
     * once, when it lifts. The number the drag ends on is where the finger is.
     */
    @Test
    fun aDragFollowsTheFingerAndWritesOnce() {
        show("$name@0.5")
        val widths = mutableSetOf<Int>()
        val start = rule.onNode(slider).fetchSemanticsNode().size
        rule.onNode(slider).performTouchInput { down(Offset(width * 0.625f, height / 2f)) }
        for (i in 1..40) {
            rule.onNode(slider).performTouchInput { moveBy(Offset(width * 0.005f, 0f)) }
            rule.waitForIdle()
            widths += rule.onNode(slider).fetchSemanticsNode().size.width
        }
        assertEquals("nothing is written while the finger is down", 0, writes)
        rule.onNode(slider).performTouchInput { up() }
        rule.waitForIdle()
        assertEquals("the track kept its width", setOf(start.width), widths)
        assertEquals(1, writes)
        // 0.625 + 40 x 0.005 = 0.825 of a -2..2 track = 1.3, less the touch slop and the thumb's margins. ⚠ Past 1, which is not stored.
        val got = LoraSpec.parse(spec).single().strength
        assertTrue("$got", got in 1.05..1.35)
        assertEquals("and it is remembered", got, LoraLibrary.lastWeight(ctx, name)!!, 1e-9)
    }

    /** ⭐ Telegram #9517: the knob reaches what the engine takes. */
    @Test
    fun theShiftKnobReachesTwenty() {
        val knob = com.abrah.nightmare.NODE_TYPES.values.filterIsInstance<SdSampler>().flatMap { it.widgets }.filter { it.name == SdSampler.SHIFT }
        assertTrue(knob.isNotEmpty())
        for (w in knob) assertEquals("20", SdSampler.shiftOf(mapOf(SdSampler.SHIFT to w.max.toString())))
    }
}
