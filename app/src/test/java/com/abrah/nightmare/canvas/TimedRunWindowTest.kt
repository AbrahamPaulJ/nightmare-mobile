package com.abrah.nightmare.canvas

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.abrah.nightmare.BatchParams
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.R
import com.abrah.nightmare.TimedRun
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The seed's batch window by time (TG-095): the tick, and what it sets. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class TimedRunWindowTest {
    @get:Rule(order = FastIdle.OUTER) val fastIdle = FastIdle()
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @After fun gone() { TimedRun.ticked = null }

    private fun s(id: Int) = rule.activity.getString(id)
    private val seed = NODE_TYPES.getValue("sd15.sample").widgets.first { it.name == "seed" }
    private fun open(spec: String, type: String = "sd15.sample", asks: Boolean = false, onSet: (String) -> Unit = {}) = rule.setContent {
        NightmareTheme(darkTheme = true) {
            BatchDialog(Node("s", type, mapOf(BatchParams.keyFor("seed") to spec)), seed, 1, onDismiss = {}, asksToRun = asks, onSet = onSet)
        }
    }

    @Test
    fun anHourAndMoreWantsItsTick() {
        var set: String? = null
        open("90 min") { set = it }
        rule.onNodeWithText(s(R.string.timed_heat)).assertExists()
        rule.onNodeWithText(s(R.string.inspector_arm)).assertIsNotEnabled()
        captureScreenRoboImage(goldenPath(this, "timed-run-90"))
        rule.onNodeWithText(s(R.string.timed_cooling)).performClick()
        rule.onNodeWithText(s(R.string.inspector_arm)).assertIsEnabled().performClick()
        assertEquals("90 min", set)
        assertEquals(TimedRun.Set("s", 90), TimedRun.ticked)
    }

    @Test
    fun underAnHourNothingIsAsked() {
        var set: String? = null
        open("1, 2, 3") { set = it }
        rule.onNodeWithText(s(R.string.timed_how_long)).performClick()
        rule.onNodeWithText(s(R.string.timed_heat)).assertDoesNotExist()
        captureScreenRoboImage(goldenPath(this, "timed-run-15"))
        rule.onNodeWithText(s(R.string.inspector_arm)).performClick()
        assertEquals("15 min", set)
        assertNull(TimedRun.ticked)
        rule.onNodeWithText(s(R.string.timed_how_many)).performClick()
        rule.onNodeWithText(s(R.string.inspector_arm)).performClick()
        assertEquals("1, 2, 3", set)
    }

    /** ⭐ Asked by Run: its button runs, and nothing there takes the time away. */
    @Test
    fun askedByRunItsButtonRuns() {
        open("60 min", asks = true)
        rule.onNodeWithText(s(R.string.run)).assertIsNotEnabled()
        rule.onNodeWithText(s(R.string.cancel)).assertExists()
        rule.onNodeWithText(s(R.string.inspector_release)).assertDoesNotExist()
    }

    @Test
    fun aVideoHasNoTime() {
        open("1, 2", type = com.abrah.nightmare.WAN_TYPES.first())
        rule.onNodeWithText(s(R.string.timed_how_long)).assertDoesNotExist()
    }
}
