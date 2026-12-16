package com.abrah.nightmare

import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ TG-046: a DiT sampler's picture forming goes to the Output node(s) it feeds, since a renderer never draws its own
 * result ([NodeType.showsResult]); `HarnessViewModel.outputsFedBy` picks them, through any nodes between.
 */
@RunWith(RobolectricTestRunner::class)
class LivePreviewTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @Test
    fun aSamplersPreviewGoesToTheOutputItFeeds() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val g = vm.canvas.workflow.graph
        val sampler = g.nodes.first { it.type in IMAGE_SAMPLER_TYPES }
        val outputs = g.nodes.filter { it.type == MediaOutputNode.name }.map { it.id }
        assertTrue("the recipe has an Output", outputs.isNotEmpty())
        assertEquals(outputs, vm.outputsFedBy(g, sampler.id))
        // ⚠ Never upstream: the prompt is not fed by the sampler.
        val prompt = g.nodes.first { it.type == "core.prompt" }
        assertTrue(vm.outputsFedBy(g, prompt.id).containsAll(outputs))
        assertTrue("an Output feeds nothing", vm.outputsFedBy(g, outputs.first()).isEmpty())
    }

    @Test
    fun livePreviewIsOnByDefault() {
        assertTrue(Prefs.ditLivePreview)
    }
}
