package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import java.io.File
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The starting model was picked and not downloaded, then another one was, from Models: Run is on the one that is here. */
@RunWith(RobolectricTestRunner::class)
class FirstModelFromModelsTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val was = SelectedModel.id
    private val first = ModelCatalog.byId("anima_turbo_1_2b")!!
    private val got = ModelCatalog.byId("absolutereality")!!

    @After
    fun stop() {
        vm.viewModelScope.cancel()
        ModelCatalog.root(app).deleteRecursively()
        SelectedModel.set(app, was)
    }

    private fun open(model: ModelSpec) {
        val f = RECIPES.first { it.id == "txt2img" }.build()
        vm.openWorkflow(f.copy(graph = retargetedGraph(f.graph, vm.nodeTypes, model)))
    }

    private fun here(spec: ModelSpec) {
        // ⚠ SD 1.5 comes as an archive: its spec lists no files, only the names it needs once unpacked.
        val dir = spec.dir(app).apply { mkdirs() }
        for (name in spec.requiredFiles) File(dir, name).writeText("")
        assertTrue("control: ${spec.label} is here", spec.installed(app))
    }

    private fun named() = contextKeyModels(vm.canvas.workflow.graph, vm.nodeTypes).distinct()

    @Test
    fun theOpenFlowGoesAlongWithTheChoiceItRan() {
        SelectedModel.set(app, first.id)
        open(first)
        assertEquals("control", listOf(first.id), named())
        assertFalse(first.installed(app))
        here(got)
        vm.useIfNoneHere(got)
        assertEquals(got.id, SelectedModel.id)
        assertEquals("Run asked for ${first.label} again", listOf(got.id), named())
    }

    /** ⚠ The flow's own model waits for its download: the one that came first does not take the flow. */
    @Test
    fun aFlowWhoseModelIsStillComingStays() {
        SelectedModel.set(app, first.id)
        open(first)
        vm.installing = "pose-tool"
        vm.installModel(first)
        assertEquals("control: it waits", listOf(first.id), vm.downloadQueue)
        here(got)
        vm.useIfNoneHere(got)
        assertEquals(got.id, SelectedModel.id)
        assertEquals(listOf(first.id), named())
        vm.installModel(first)
        vm.installing = null
    }

    /** ⚠ Another picture model was here already: this is no first download, and only the choice moves. */
    @Test
    fun aSecondModelDoesNotTakeTheFlow() {
        SelectedModel.set(app, first.id)
        open(first)
        here(ModelCatalog.byId("anythingv5")!!)
        here(got)
        vm.useIfNoneHere(got)
        assertEquals(got.id, SelectedModel.id)
        assertEquals(listOf(first.id), named())
    }

    /** ⚠ An edit flow keeps its picture: an SD 1.5 sampler has no port for it. */
    @Test
    fun anEditFlowKeepsItsModelAndItsWires() {
        val f = RECIPES.first { r -> r.build().graph.nodes.any { it.inputs.containsKey("reference") && it.type in IMAGE_SAMPLER_TYPES } }.build()
        vm.openWorkflow(f)
        val model = named().single()
        assertFalse(ModelCatalog.byId(model)!!.installed(app))
        SelectedModel.set(app, model)
        val wires = vm.canvas.workflow.graph.nodes.map { it.inputs }
        here(got)
        vm.useIfNoneHere(got)
        assertEquals(got.id, SelectedModel.id)
        assertEquals(listOf(model), named())
        assertEquals(wires, vm.canvas.workflow.graph.nodes.map { it.inputs })
    }

    /** ⚠ A background remover and a fill model run no Text to image. */
    @Test
    fun aModelForAnotherJobDoesNotTakeTheFlow() {
        for (other in ModelCatalog.all.filter { it.matte || it.fill }) {
            SelectedModel.set(app, first.id)
            open(first)
            vm.useIfNoneHere(other, first = true)
            assertEquals(other.label, listOf(first.id), named())
        }
    }

    /** ⚠ A flow on another model, one that is not here either, is the person's own: only the choice moves. */
    @Test
    fun aFlowOnAnotherModelStays() {
        val other = ModelCatalog.byId("moss_image")!!
        open(other)
        SelectedModel.set(app, first.id)
        here(got)
        vm.useIfNoneHere(got)
        assertEquals(got.id, SelectedModel.id)
        assertEquals(listOf(other.id), named())
    }
}
