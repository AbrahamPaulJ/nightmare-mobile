package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.CropRect
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.cropRectOf
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review round four: a new photo fits the sampler it feeds once the picture has been read, and that wait was kept by
 * node id alone. Opening another flow did not end it, and starter flows share their ids (`generate`): a photo that
 * was never read (a file that is gone, a picture still loading) left the wait behind, and the NEXT flow opened, a
 * saved one with its own size and crop, was fitted to the whole of its photo with the crop window over it.
 */
@RunWith(RobolectricTestRunner::class)
class PhotoFitStaysWithItsFlowTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test
    fun aFitStillWaitingIsNotCarriedToTheNextFlow() {
        val vm = HarnessViewModel(app)
        try {
            vm.openRecipe(RECIPES.first { it.id == "img2img" })
            val first = vm.canvas.workflow.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }
            vm.editCanvas { it.setParam(first.inputs.getValue("image").node, "uri", "/sdcard/Pictures/gone.png") }
            assertEquals("a new photo waits to be fitted", setOf(first.id), vm.pendingAutoFrame.keys)

            // A saved flow with a photo and a crop of its own, on a sampler of the same name.
            val saved = RECIPES.first { it.id == "img2img" }.build().let { w ->
                val s = w.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }
                assertEquals("starter flows share their node names", first.id, s.id)
                w.copy(
                    graph = w.graph.withParams(s.inputs.getValue("image").node, mapOf("uri" to "/sdcard/Pictures/portrait.png"))
                        .withParams(s.id, mapOf("x" to "0.25", "y" to "0.25", "w" to "0.5", "h" to "0.5")),
                )
            }
            vm.openWorkflow(saved)
            assertTrue("the wait ended with the flow it was for: ${vm.pendingAutoFrame}", vm.pendingAutoFrame.isEmpty())
            val now = vm.canvas.workflow.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }
            assertEquals(CropRect(0.25f, 0.25f, 0.5f, 0.5f), cropRectOf(now))
        } finally { vm.viewModelScope.cancel() }
    }
}
