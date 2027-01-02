package com.abrah.nightmare.canvas

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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

    @After fun gone() { TimedRun.ticked = null; com.abrah.nightmare.BatchHeat.ticked = null }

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

    /** ⭐ GitHub #255: the switch stands only where the prompt box has its dice, off at first; without the list it asks for it. */
    @Test
    fun whereTheBoxHasItsDiceEachPictureCanRoll() {
        com.abrah.nightmare.PromptListServer.wipe(rule.activity)
        com.abrah.nightmare.PromptPacks.ensureLoaded(rule.activity)
        var spec by mutableStateOf("15 min")
        var type by mutableStateOf("animadit.sample")
        val needed = mutableListOf<String>()
        rule.setContent {
            val node = Node("s", type, mapOf(BatchParams.keyFor("seed") to spec), mapOf("prompt" to com.abrah.nightmare.Source("p")))
            val graph = com.abrah.nightmare.Graph(listOf(Node("p", com.abrah.nightmare.PromptNode.name), node))
            NightmareTheme(darkTheme = true) {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.abrah.nightmare.LocalBatchRoom provides com.abrah.nightmare.BatchRoom({ graph }, { Int.MAX_VALUE }),
                    LocalPromptRolls provides PromptRolls({ _, _, _ -> }, { needed += it }, {}),
                ) { androidx.compose.runtime.key(type) { BatchDialog(node, seed, 1, onDismiss = {}, onSet = { spec = it }) } }
            }
        }
        rule.onNodeWithText(s(R.string.inspector_arm)).performClick()
        assertEquals("off at first", "15 min", spec)
        rule.onNodeWithText(s(R.string.timed_dice)).performClick()
        assertEquals(listOf("anima"), needed)
        captureScreenRoboImage(goldenPath(this, "timed-run-dice"))
        rule.onNodeWithText(s(R.string.inspector_arm)).performClick()
        assertEquals("15 min dice", spec)
        type = "sd15.sample"
        rule.waitForIdle()
        rule.onNodeWithText(s(R.string.timed_dice)).assertDoesNotExist()
        rule.onNodeWithText(s(R.string.inspector_arm)).performClick()
        assertEquals("another model: the time alone", "15 min", spec)
        com.abrah.nightmare.PromptListServer.wipe(rule.activity)
    }

    /** ⭐ Asked by Run: its button runs, and nothing there takes the time away. */
    @Test
    fun askedByRunItsButtonRuns() {
        open("60 min", asks = true)
        rule.onNodeWithText(s(R.string.run)).assertIsNotEnabled()
        rule.onNodeWithText(s(R.string.cancel)).assertExists()
        rule.onNodeWithText(s(R.string.inspector_release)).assertDoesNotExist()
    }

    /** ⭐ The bar's upper line begins where the line under it begins, for a time and for a count, and stands clear of its button. */
    @Test
    fun theBarHasOneLeftEdge() {
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(100))
        val now = android.os.SystemClock.elapsedRealtime()
        var timed by mutableStateOf<TimedRun.Now?>(TimedRun.Now(now - 75 * 60_000 - 5_000, 180))
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                RunBar(
                    state = CanvasState(defaultWorkflow()).withView(null), busy = true, onRun = {}, onCancelRun = {}, onBatch = {}, onAdd = {}, onBack = {},
                    onToggleZoomLock = {}, onTogglePanLock = {}, onSelectAll = {}, onDeleteSelected = {}, onClearSelection = {}, graphControls = false, shows = BarShows(),
                    status = runStatus(listOf(Doing.Counted(3, 4, leftMs = 6_000)), 0.7f, androidx.compose.ui.platform.LocalContext.current),
                    batchProgress = 3 to 8, timedNow = timed,
                )
            }
        }
        fun box(text: String) = rule.onNodeWithText(text, substring = true, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val under = box("Step").left.value
        val stop = box(s(R.string.batch_stop)).left.value
        for (part in listOf("Picture 3", "1\u00A0h\u00A015", "1\u00A0h\u00A045")) {
            assertEquals(part, under, box(part).left.value, 0.5f)
            org.junit.Assert.assertTrue(part, box(part).right.value < stop)
        }
        timed = null
        rule.waitForIdle()
        assertEquals(under, box(s(R.string.batch_progress).format(3, 8)).left.value, 0.5f)
    }

    /** The seed's window in a flow whose batch asks from [hotFrom] runs on, with [beside] armed too. */
    private fun count(n: Int, hotFrom: Int, vararg beside: Pair<String, String>, onSet: (String) -> Unit = {}) {
        val node = Node("s", "sd15.sample", mapOf(BatchParams.keyFor("seed") to (1..n).joinToString(", ")) + beside)
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                androidx.compose.runtime.CompositionLocalProvider(
                    com.abrah.nightmare.LocalBatchRoom provides com.abrah.nightmare.BatchRoom({ com.abrah.nightmare.Graph(listOf(node)) }, { hotFrom }),
                ) { BatchDialog(node, seed, 1 + beside.size, onDismiss = {}, onSet = onSet) }
            }
        }
    }

    /** ⭐ GitHub #245: a batch expected to take long wants the tick of a long time. */
    @Test
    fun aLongBatchWantsItsTick() {
        var set: String? = null
        count(40, hotFrom = 11) { set = it }
        rule.onNodeWithText(s(R.string.timed_heat)).assertExists()
        rule.onNodeWithText(s(R.string.inspector_arm)).assertIsNotEnabled()
        captureScreenRoboImage(goldenPath(this, "batch-count-40"))
        rule.onNodeWithText(s(R.string.timed_cooling)).performClick()
        rule.onNodeWithText(s(R.string.inspector_arm)).performClick()
        assertEquals((1..40).joinToString(", "), set)
        assertEquals(40, com.abrah.nightmare.BatchHeat.ticked)
    }

    @Test
    @Config(qualifiers = "ru-w320dp-h640dp-xhdpi")
    fun aLongBatchOnANarrowPhone() {
        count(100, hotFrom = 2)
        captureScreenRoboImage(goldenPath(this, "batch-count-100-ru-320"))
    }

    /** ⭐ Two knobs make 100 in all: beside three CFG values the seeds end at 33, and they count together for the tick. */
    @Test
    fun theOtherKnobTakesItsShare() {
        var set: String? = null
        count(60, hotFrom = 100, BatchParams.keyFor("cfg") to "3, 5, 7") { set = it }
        rule.onNodeWithText(s(R.string.timed_heat)).assertDoesNotExist()
        rule.onNodeWithText(s(R.string.inspector_arm)).assertIsEnabled().performClick()
        assertEquals((1..33).joinToString(", "), set)
        assertNull(com.abrah.nightmare.BatchHeat.ticked)
    }

    @Test
    fun aVideoHasNoTime() {
        open("1, 2", type = com.abrah.nightmare.WAN_TYPES.first())
        rule.onNodeWithText(s(R.string.timed_how_long)).assertDoesNotExist()
    }
}
