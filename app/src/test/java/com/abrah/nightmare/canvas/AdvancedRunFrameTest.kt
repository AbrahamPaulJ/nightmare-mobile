package com.abrah.nightmare.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.MainView
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.goldenPath
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The output node's page in Advanced shows the run and its log, as the Default view's does (Abraham, 2027-01-01). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w384dp-h832dp-xxhdpi")
class AdvancedRunFrameTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val flow = defaultWorkflow()
    private var open by mutableStateOf(flow.graph.nodes.last().id)
    private var log by mutableStateOf(RunLogState())

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test
    fun theOutputPageShowsTheRun() {
        rule.setContent {
            NightmareTheme(darkTheme = true) {
                // ⚠ As the app has it: it gives the texts their colour.
                androidx.compose.material3.Surface(color = androidx.compose.material3.MaterialTheme.colorScheme.background) { CanvasScreen(
                    state = CanvasState(flow).withView(null).copy(editing = open), types = NODE_TYPES, status = emptyMap(), busy = log.running, image = null,
                    runLog = log, runStatus = RunStatus(RunStatus.Kind.COUNTED, "Step 9/22 · 50%", "9/22 · 50%", 0.5f).takeIf { log.running },
                    onGesture = {}, onRun = {}, onBack = {}, mainView = MainView.GRAPH,
                ) }
            }
        }
        fun lines() = rule.onAllNodesWithText("reading the prompt", substring = true)
        lines().assertCountEquals(0)
        // ⚠ Twelve seconds in: at its first millisecond the clock said 0 or 1 ms, as the tests before it left the time.
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(20))
        rule.runOnIdle {
            log = RunLogState(lines = listOf(RunLine("generate", "reading the prompt")), now = "Text to image", step = 9 to 22, startedAtMs = android.os.SystemClock.elapsedRealtime() - 12_040)
        }
        rule.waitForIdle()
        lines().assertCountEquals(1)
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, "advanced-output-run"))
        rule.runOnIdle { open = "generate" }
        rule.waitForIdle()
        lines().assertCountEquals(0) // the control: another node's page has none
    }
}
