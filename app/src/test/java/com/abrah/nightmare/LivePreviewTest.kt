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

    /** ⭐ Audit V3-2: a render's live frames never push the flow's own pictures out of the store of twelve. */
    @Test
    fun twentyLiveFramesLeaveTheFlowsPhotoInTheStore() {
        fun pic(c: Int) = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(c) }
        val photo = vm.ops.images.put(pic(0xFF112233.toInt()))
        val before = vm.ops.images.size
        repeat(20) { vm.putLiveFrame("generate", pic(it)) }
        assertTrue("the photo is still there", vm.ops.images.get(photo) != null)
        assertEquals("one live frame, whatever the step count", before + 1, vm.ops.images.size)
    }

    @Test
    fun livePreviewIsOnByDefault() {
        assertTrue(Prefs.ditLivePreview)
    }
}
