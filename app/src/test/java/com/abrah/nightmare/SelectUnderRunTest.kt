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
