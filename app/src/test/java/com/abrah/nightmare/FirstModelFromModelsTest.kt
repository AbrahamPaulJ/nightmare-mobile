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
        for (f in spec.files + spec.builds.first().files) sparseFile(File(spec.dir(app), f.name), f.bytes)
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
