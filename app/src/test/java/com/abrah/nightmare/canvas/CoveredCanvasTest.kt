package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.MainView
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.ui.LocalCovered
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.StudioCircularProgress
import com.abrah.nightmare.ui.StudioLinearProgress
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** ⭐ During a run the canvas moves; with Models, Flows, Results or Settings over it nothing under the sheet does. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class CoveredCanvasTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private var covered by mutableStateOf(false)

    @Before
    fun moving() { ANIMATED = true }

    @After
    fun still() { ANIMATED = false }

    /** Of [FRAMES] frames (2 s), those in which something on the screen changed. */
    private fun framesThatChange(): Int {
        var changed = false
        val watch = Snapshot.registerApplyObserver { states, _ -> if (states.isNotEmpty()) changed = true }
        var n = 0
        try {
            repeat(FRAMES) {
                changed = false
                ShadowSystemClock.advanceBy(Duration.ofMillis(16))
                rule.mainClock.advanceTimeByFrame()
                if (changed) n++
            }
        } finally { watch.dispose() }
        return n
    }

    private fun check(view: MainView, material3: Boolean) {
        val log = RunLogState(
            lines = listOf(RunLine("generate", "rendering")), now = "Text to image", step = 9 to 22,
            startedAtMs = android.os.SystemClock.elapsedRealtime().coerceAtLeast(1),
        )
        val w = defaultWorkflow()
        val state = CanvasState(w).withView(null).copy(editing = if (view == MainView.NODES) w.graph.nodes.last().id else null)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            NightmareTheme(darkTheme = true, material3 = material3) {
                CompositionLocalProvider(LocalCovered provides covered) {
                    CanvasScreen(
                        state = state, types = NODE_TYPES, status = mapOf("generate" to NodeStatus(progress = 9 to 22)),
                        busy = true, image = null, runLog = log, runStatus = RunStatus(RunStatus.Kind.COUNTED, "Step 9/22 · 50%", "9/22 · 50%", 0.5f), onGesture = {}, onRun = {}, onBack = {}, mainView = view, nodesVertical = true,
                        agentContent = { m, _ ->
                            Column(m) {
                                Box(Modifier.size(300.dp)) { RunFrame(log, 1f, Modifier.fillMaxSize(), fraction = 0.5f) }
                                StudioLinearProgress(null)
                                StudioCircularProgress(Modifier.size(24.dp))
                            }
                        },
                    )
                }
            }
        }
        framesThatChange()
        val open = framesThatChange()
        covered = true
        framesThatChange()
        val under = framesThatChange()
        covered = false
        framesThatChange()
        val again = framesThatChange()
        println("COVERED $view material3=$material3 of $FRAMES: open $open, under a sheet $under, open again $again")
        assertEquals("$view under a sheet", 0, under)
        // ⭐ In Advanced the bar's clock alone moves (TG-098): ten times a second in the first minute, never every frame.
        if (view == MainView.GRAPH) return assertTrue("$view between two steps: $open, $again of $FRAMES", open in 10..FRAMES / 3 && again in 10..FRAMES / 3)
        assertTrue("$view moves during a run: $open", open >= 10)
        assertTrue("$view moves again: $again of $open", again >= open - 5)
    }

    @Test fun theDefaultView() = check(MainView.NODES, false)
    @Test fun theDefaultViewWithTheMaterial3Style() = check(MainView.NODES, true)
    @Test fun advanced() = check(MainView.GRAPH, false)
    @Test fun advancedWithTheMaterial3Style() = check(MainView.GRAPH, true)
    @Test fun chat() = check(MainView.AGENT, false)
    @Test fun chatWithTheMaterial3Style() = check(MainView.AGENT, true)

    /** ⭐ What the app hands to [LocalCovered]: each sheet over the flow view counts. */
    @Test
    fun everySheetSaysItCoversTheCanvas() {
        val vm = HarnessViewModel(ApplicationProvider.getApplicationContext())
        try {
            vm.setCanvasVisible(true)
            assertFalse("nothing open", vm.canvasCovered)
            vm.setModelsVisible(true); assertTrue("Models", vm.canvasCovered); vm.closeLibrary()
            vm.setWorkflowsVisible(true); assertTrue("Flows", vm.canvasCovered); vm.closeLibrary()
            vm.setResultsVisible(true); assertTrue("Results", vm.canvasCovered); vm.closeLibrary()
            vm.setCanvasVisible(false); assertTrue("Settings", vm.canvasCovered); vm.setCanvasVisible(true)
            assertFalse("closed again", vm.canvasCovered)
        } finally { vm.viewModelScope.cancel() }
    }

    /** ⭐ The zoom mode, opened from Settings: Default for as long as it is open, and then the view that was on, behind Settings at the row. */
    @Test
    fun theZoomModeGoesBackToSettingsAndTheView() {
        val vm = HarnessViewModel(ApplicationProvider.getApplicationContext())
        try {
            for (view in listOf(MainView.GRAPH, MainView.NODES, MainView.AGENT)) {
                vm.showView(view)
                val chosen = if (view == MainView.GRAPH) { vm.editCanvas { CanvasState(defaultWorkflow()).selectAll() }; vm.canvas.selection.also { assertTrue(it.isNotEmpty()) } } else emptySet()
                vm.setCanvasVisible(false)
                vm.openZoom(rowAt = 412)
                assertTrue("$view", vm.zoomOpen && vm.showCanvas)
                assertEquals(MainView.NODES, vm.canvasView)
                assertFalse("no choosing in the Default view", vm.canvas.multiSelect)
                vm.closeZoom()
                assertFalse("$view", vm.zoomOpen || vm.showCanvas)
                assertEquals(view, vm.canvasView)
                assertEquals("what was chosen on it", chosen, vm.canvas.selection)
                assertEquals(com.abrah.nightmare.ui.SettingsFocus.ZOOM to 412, vm.settingsFocus to vm.settingsRowAt)
            }
            // ⚠ Something else took the page away: the mode is over, and Done of nothing opens no Settings.
            vm.setCanvasVisible(true)
            vm.openZoom(rowAt = 0)
            vm.showView(MainView.GRAPH)
            vm.closeZoom()
            assertTrue(!vm.zoomOpen && vm.showCanvas)
            assertEquals(MainView.GRAPH, vm.canvasView)
        } finally { vm.viewModelScope.cancel() }
    }

    /** ⭐ …and the text size from the row under it: the Advanced view, and back the same way, the Default view on the node it had open. */
    @Test
    fun theTextSizeGoesBackToSettingsAndTheView() {
        val vm = HarnessViewModel(ApplicationProvider.getApplicationContext())
        try {
            for (view in listOf(MainView.GRAPH, MainView.NODES, MainView.AGENT)) {
                vm.showView(view)
                val page = vm.canvas.workflow.graph.nodes.last().id
                if (view == MainView.NODES) vm.editCanvas { it.copy(editing = page) }
                vm.setCanvasVisible(false)
                vm.openTextSize(rowAt = 300)
                assertTrue("$view", vm.textSizeOpen && !vm.zoomOpen && vm.showCanvas)
                assertEquals(MainView.GRAPH, vm.canvasView)
                assertEquals("no sheet over the panel", null, vm.canvas.editing)
                vm.closeZoom()
                assertFalse("$view", vm.textSizeOpen || vm.showCanvas)
                assertEquals(view, vm.canvasView)
                if (view == MainView.NODES) assertEquals(page, vm.canvas.editing)
                assertEquals(com.abrah.nightmare.ui.SettingsFocus.TEXT_SIZE to 300, vm.settingsFocus to vm.settingsRowAt)
            }
        } finally { vm.viewModelScope.cancel() }
    }

    private companion object { const val FRAMES = 120 }
}
