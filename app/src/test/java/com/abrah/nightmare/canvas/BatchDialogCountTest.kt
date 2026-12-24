package com.abrah.nightmare.canvas

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.abrah.nightmare.BatchParams
import com.abrah.nightmare.Node
import com.abrah.nightmare.R
import com.abrah.nightmare.Widget
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * ⭐ Review round four: the Batch dialog's range keeps its last value. It counted `(to - from) / step` on the sliders'
 * Floats and cut the fraction off, and that quotient is a hair under a whole number for about one range in four
 * (0.35 - 0.05 over 0.05 is 5.9999995): the sweep ended one step early, "to" read one step short of where its slider
 * stood, and two neighbouring values could not be batched at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class BatchDialogCountTest {

    @get:Rule(order = com.abrah.nightmare.FastIdle.OUTER)
    val fastIdle = com.abrah.nightmare.FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()

    /** ⭐ Every pair of slider positions holds one value per increment between them, both ends included. */
    @Test
    fun everyRangeOnTheKnobsGridKeepsItsLastValue() {
        for (param in listOf("denoise", "cfg", "steps")) {
            val sweep = BatchParams.sweepFor(param, null, null, param == "steps")
            val stops = Math.round((sweep.max - sweep.min) / sweep.step).toInt()
            for (a in 0..stops) for (b in a..stops) {
                // ⚠ The Floats the two sliders hold at these positions, made the way the dialog makes them.
                val from = snapToStep((sweep.min + a * sweep.step).toFloat(), sweep)
                val to = snapToStep((sweep.min + b * sweep.step).toFloat(), sweep)
                assertEquals("$param $from..$to", b - a + 1, sweepCount(from, to, sweep.step, 1))
                assertEquals("$param $from..$to in threes", (b - a) / 3 + 1, sweepCount(from, to, sweep.step, 3))
            }
        }
    }

    @Test
    fun aRangeThatIsNoRangeIsOneValueOrNone() {
        assertEquals(1, sweepCount(0.5f, 0.5f, 0.05, 1))
        assertEquals("to below from is the one value", 1, sweepCount(0.5f, 0.2f, 0.05, 1))
        assertEquals(0, sweepCount(0f, 1f, 0.0, 1))
    }

    /**
     * ⭐ What a person met: a batch of Denoise 0.05 to 0.35 reopened, then Arm. The dialog had dropped 0.35 on reading
     * its own values back, so pressing Arm rewrote the batch one value short.
     */
    @Test
    fun anArmedRangeReopenedAndArmedAgainKeepsEveryValue() {
        val spec = "0.05, 0.10, 0.15, 0.20, 0.25, 0.30, 0.35"
        val node = Node("s", "sd.sample", mapOf(BatchParams.keyFor("denoise") to spec))
        val widget = Widget("denoise", "float", "0.6", 0.0, 1.0)
        var set: String? = null
        rule.setContent { MaterialTheme { BatchDialog(node, widget, alreadyArmed = 1, onDismiss = {}, onSet = { set = it }) } }
        rule.waitForIdle()
        rule.onNodeWithText(app.getString(R.string.inspector_arm)).performClick()
        rule.waitForIdle()
        assertEquals(spec, set)
    }
}
