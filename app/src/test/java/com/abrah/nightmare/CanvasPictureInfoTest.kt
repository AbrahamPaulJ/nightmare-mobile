package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ GitHub #119 again, for a picture saved or shared from its node: what goes into the file is the flow that MADE the
 * picture. It was the canvas as it stood at the save, so a prompt typed after the Run was written into the file as that
 * picture's, and a person opening the file got a flow that never made it.
 */
@RunWith(RobolectricTestRunner::class)
class CanvasPictureInfoTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    @Test
    fun aPictureSavedAfterAnEditSaysTheFlowThatMadeIt() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val g0 = vm.canvas.workflow.graph
        val sampler = g0.nodes.first { it.type in IMAGE_SAMPLER_TYPES }
        val promptId = sampler.inputs["prompt"]!!.node
        val out = g0.nodes.first { it.type == MediaOutputNode.name }.id
        // ⚠ Autosave off: the picture is on the canvas only, which is when it is saved or shared from its node.
        val ran = vm.canvas.workflow.copy(
            graph = g0.withParams(promptId, mapOf("prompt" to "a red fox")).withParams(out, mapOf(MediaOutputNode.AUTOSAVE to "false")),
        )
        vm.updateCanvas(vm.canvas.copy(workflow = ran))
        val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        vm.keepLanded(mapOf(out to Value.Image(id, 8, 8)), ran)

        // The prompt is changed after the Run, and nothing is run again: the node still shows the fox.
        vm.updateCanvas(vm.canvas.copy(workflow = ran.copy(graph = ran.graph.withParams(promptId, mapOf("prompt" to "a blue cat")))))
        assertEquals("a blue cat", vm.canvas.workflow.graph.byId.getValue(promptId).params["prompt"])
        assertEquals(id, vm.canvas.rendered[out])

        val png = vm.canvasPngInfo(id, always = true)!!
        assertTrue(png.parameters, png.parameters.startsWith("a red fox"))
        val json = org.json.JSONObject(png.json)
        assertEquals("a red fox", json.getString("prompt"))
        assertTrue("the flow in the file is the one that made the picture", "a red fox" in json.get("flow").toString())
        assertFalse("nothing typed after the Run is in the file", "a blue cat" in png.json)
        // The node's Info, which is also the text a share sends, says the same.
        assertEquals("a red fox", vm.detailsOfNode(out).toMap()["Prompt"])
    }

    /** ⚠ A picture this session did not render has no flow of its own here: the canvas describes it, as before. */
    @Test
    fun aPictureWithNoRunBehindItIsDescribedFromTheCanvas() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val g0 = vm.canvas.workflow.graph
        val sampler = g0.nodes.first { it.type in IMAGE_SAMPLER_TYPES }
        val promptId = sampler.inputs["prompt"]!!.node
        vm.updateCanvas(vm.canvas.copy(workflow = vm.canvas.workflow.copy(graph = g0.withParams(promptId, mapOf("prompt" to "a green hill")))))
        val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        val png = vm.canvasPngInfo(id, always = true)!!
        assertEquals("a green hill", org.json.JSONObject(png.json).getString("prompt"))
    }
}
