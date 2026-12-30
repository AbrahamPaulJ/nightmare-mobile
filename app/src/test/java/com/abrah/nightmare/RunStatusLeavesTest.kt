package com.abrah.nightmare

import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RunStatus
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ "Done in 26.5 s" and its log leave the Run bar when the PERSON changes the flow, and never because the app wrote something (2026-12-30). */
@RunWith(RobolectricTestRunner::class)
class RunStatusLeavesTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    // ⚠ One that is there: another class in this JVM may have left a model of its own selected, which is gone.
    init { SelectedModel.set(app, V1_MODEL) }

    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    private fun done() {
        shadowOf(Looper.getMainLooper()).idle()
        vm.openRecipe(com.abrah.nightmare.canvas.RECIPES.first { it.id == "txt2img" })
        shadowOf(Looper.getMainLooper()).idle()
        vm.statusLine.done(26_500)
        assertEquals("the control: it says Done", RunStatus.Kind.FINISHED, vm.runStatus?.kind)
    }

    @Test
    fun aPromptTypedGivesTheSeedItsPlaceBack() {
        done()
        vm.updateCanvas(vm.canvas.setParam("prompt", "prompt", "typed by hand"))
        assertNull(vm.runStatus)
    }

    @Test
    fun aSeedLockedDoesToo() {
        done()
        val sampler = vm.canvas.workflow.graph.nodes.first { isSampler(it.type) }.id
        vm.gesture { it.setParam(sampler, "seed", "7") }
        assertNull(vm.runStatus)
    }

    @Test
    fun aTapDoes() {
        done()
        vm.closeRunStatus()
        assertNull(vm.runStatus)
    }

    @Test
    fun theAppsOwnWritesLeaveIt() {
        done()
        val before = vm.canvas.workflow.graph
        vm.notByHand { vm.updateCanvas(vm.canvas.setParam("prompt", "prompt", "written by the app")) }
        assertFalse("the control: the flow did change", before == vm.canvas.workflow.graph)
        assertEquals(RunStatus.Kind.FINISHED, vm.runStatus?.kind)
    }

    /** ⭐ A model's download, or an import, that ends selects the model, and the flow takes its settings: the app's doing. */
    @Test
    fun aModelThatArrivesLeavesIt() {
        done()
        val was = SelectedModel.id
        val other = ModelCatalog.builtIn.first { it.family == SelectedModel.spec.family && it.id != was && it !in ModelCatalog.video }
        try {
            vm.modelArrived(other)
            assertEquals("the control: it is selected", other.id, SelectedModel.id)
            assertEquals(RunStatus.Kind.FINISHED, vm.runStatus?.kind)
            // …and one picked by hand does not.
            vm.selectModel(ModelCatalog.byId(was)!!)
            assertNull(vm.runStatus)
        } finally { SelectedModel.set(app, was) }
    }

    /** ⭐ The node's own model picker writes past [HarnessViewModel.updateCanvas]. */
    @Test
    fun aVideoModelPickedGivesTheSeedItsPlaceBack() {
        val f = com.abrah.nightmare.canvas.RECIPES.first { r -> r.build().graph.nodes.any { it.type in VIDEO_MODEL_TYPES } }
        vm.openRecipe(f)
        shadowOf(Looper.getMainLooper()).idle()
        val node = vm.canvas.workflow.graph.nodes.first { it.type in VIDEO_MODEL_TYPES }
        vm.statusLine.done(26_500)
        vm.setVideoModel(node.id, VIDEO_MODEL_TYPES.first { it != node.type })
        assertNull(vm.runStatus)
    }

    /** ⭐ Something else at work (a health check, an upscale in Results) is no Run of the canvas. */
    @Test
    fun aChangeBesideOtherWorkCounts() {
        done()
        vm.busy = true
        vm.updateCanvas(vm.canvas.setParam("prompt", "prompt", "typed by hand"))
        vm.busy = false
        assertNull(vm.runStatus)
    }

    /** A pan or a node moved is no change of the flow, and autosaves all the same. */
    @Test
    fun aLookAroundLeavesIt() {
        done()
        vm.updateCanvas(vm.canvas.copy(viewport = vm.canvas.viewport.copy(scale = vm.canvas.viewport.scale * 1.5f)))
        val node = vm.canvas.workflow.graph.nodes.first().id
        val w = vm.canvas.workflow
        vm.updateCanvas(vm.canvas.copy(workflow = w.copy(positions = w.positions - node)))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(RunStatus.Kind.FINISHED, vm.runStatus?.kind)
    }
}
