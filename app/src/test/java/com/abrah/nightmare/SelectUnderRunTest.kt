package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Audit V2-4: a model selected while a run is going (a download that just ended) waits for the run's end. */
@RunWith(RobolectricTestRunner::class)
class SelectUnderRunTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val first = SelectedModel.id

    @org.junit.After fun stop() {
        vm.viewModelScope.cancel()
        // ⚠ A run started here ends on a main thread nobody turns any more: its lock would stay held for every later class.
        RunLock.release(BackendIdle.CANVAS)
        BackendIdle.resetForTest()
        RunWakeLock.resetForTest()
        SelectedModel.set(app, first)
    }

    private fun sampler() = vm.canvas.workflow.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }

    @Test
    fun theCanvasIsNotRetargetedUnderARun() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val other = ModelCatalog.builtIn.first {
            it.family == SelectedModel.spec.family && it.id != SelectedModel.id && it !in ModelCatalog.video
        }
        val graph = vm.canvas.workflow.graph
        vm.busy = true
        vm.runLog = com.abrah.nightmare.canvas.RunLogState(startedAtMs = 1L)
        vm.selectModel(other)
        shadowOf(Looper.getMainLooper()).idleFor(600, TimeUnit.MILLISECONDS)
        assertEquals("the flow under the run is untouched", graph, vm.canvas.workflow.graph)
        assertEquals(first, SelectedModel.id)

        vm.busy = false
        shadowOf(Looper.getMainLooper()).idleFor(600, TimeUnit.MILLISECONDS)
        assertEquals("selected once the run has ended", other.id, SelectedModel.id)
        assertEquals(other.id, sampler().params["model"])
    }

    /** ⭐ Nodes chosen in Advanced: their row stands in Run's place, so it ends with the view. A look at Models keeps them. */
    @Test
    fun choosingNodesEndsWhenAdvancedIsLeft() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        for (to in listOf(MainView.NODES, MainView.AGENT)) {
            vm.showView(MainView.GRAPH)
            vm.editCanvas { it.selectAll() }
            vm.showView(MainView.GRAPH)
            assertEquals(true, vm.canvas.multiSelect)
            vm.showView(to)
            assertEquals("$to", false, vm.canvas.multiSelect)
            assertEquals("$to", emptySet<String>(), vm.canvas.selection)
        }
    }

    /** ⭐ The selection lands a moment after the run ends: it must not take the run's lines and time with it. */
    @Test
    fun theFinishedRunsLogOutlivesTheSelectionThatWaitedForIt() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val other = ModelCatalog.builtIn.first {
            it.family == SelectedModel.spec.family && it.id != SelectedModel.id && it !in ModelCatalog.video
        }
        vm.busy = true
        vm.runLog = com.abrah.nightmare.canvas.RunLogState(startedAtMs = 1L)
        vm.selectModel(other)
        val line = com.abrah.nightmare.canvas.RunLine("gen", "4.2 s")
        vm.runLog = com.abrah.nightmare.canvas.RunLogState(lines = listOf(line), totalMs = 4_200L, keptCount = 3)
        vm.busy = false
        shadowOf(Looper.getMainLooper()).idleFor(600, TimeUnit.MILLISECONDS)
        assertEquals(other.id, SelectedModel.id)
        assertEquals(4_200L, vm.runLog.totalMs)
        assertEquals(3, vm.runLog.keptCount)
        assertEquals(line, vm.runLog.lines.first())
        assertEquals("the log says the model came after it", true, other.label in vm.runLog.lines.last().text)
        // A pick by hand still starts clean.
        vm.selectModel(ModelCatalog.byId(first)!!)
        assertEquals(emptyList<Any>(), vm.runLog.lines)
    }

    /** ⭐ A sweep counts as a run from its launch on: a model landing then retargeted the flow the sweep was about to render. */
    @Test
    fun aSweepIsARunWhileItsBackendLaunches() {
        val graph = Graph(listOf(Node("p", "core.prompt", mapOf("prompt" to "a fox"))))
        vm.updateCanvas(vm.canvas.copy(workflow = com.abrah.nightmare.canvas.Workflow(graph, mapOf("p" to com.abrah.nightmare.canvas.Pt(0f, 0f)))))
        // ⚠ Held: with no backend the launch fails at once, and the sweep could be over before the line below looked.
        withIoHeld {
            vm.runBatch(BatchSpec(listOf(BatchAxis("p", "prompt", listOf("a", "b")))))
            assertEquals("the launch is under way", true, vm.busy)
        }
        val other = ModelCatalog.builtIn.first {
            it.family == SelectedModel.spec.family && it.id != SelectedModel.id && it !in ModelCatalog.video
        }
        vm.selectModel(other)
        assertEquals("the sweep's model stays", first, SelectedModel.id)
    }

    /** ⭐ FIXREVIEW-1: busy with something that is not a render (a health check), the selection is made at once. */
    @Test
    fun aBusyAppWithNoRenderSelectsAtOnce() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val other = ModelCatalog.builtIn.first {
            it.family == SelectedModel.spec.family && it.id != SelectedModel.id && it !in ModelCatalog.video
        }
        vm.busy = true
        vm.selectModel(other)
        assertEquals(other.id, SelectedModel.id)
    }
}
