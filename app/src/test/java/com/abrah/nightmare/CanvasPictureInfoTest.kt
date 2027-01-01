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

    /** ⚠⚠ A Run that is refused or fails leaves the picture of the Run before on the Output: its seed and time stay that picture's. */
    @Test
    fun aRunThatMadeNothingLeavesThePicturesSeedAndTime() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val g = vm.canvas.workflow.graph
        val sampler = g.nodes.first { it.type in IMAGE_SAMPLER_TYPES }
        val out = g.nodes.first { it.type == MediaOutputNode.name }.id
        assertEquals("the control: the flow does not hold the seed", "0", sampler.params["seed"])
        fun makes(seed: String, ms: Long) {
            vm.aRunStarts()
            vm.noteNodeRun(NodeRun(sampler.id, sampler.type, Outcome.RAN, ms, "seed $seed"))
            val image = Value.Image(vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)), 8, 8)
            vm.landBatchRun(GraphRun(emptyList(), mapOf(out to image), ms))
            vm.keepLanded(mapOf(out to image), vm.canvas.workflow)
        }
        fun said() = vm.detailsOfNode(out).filter { it.first == "Seed" || it.first.startsWith("Time") }
        makes("4242", 23_900)
        val first = said()
        assertTrue("$first", first.any { it.second == "4242" } && first.any { it.second == com.abrah.nightmare.canvas.formatMs(23_900) })
        vm.aRunStarts()
        vm.noteNodeRun(NodeRun(sampler.id, sampler.type, Outcome.FAILED, 18, "seed 555  out of memory"))
        assertEquals("that Run made nothing", first, said())
        // ⭐ …and the next picture has its own.
        makes("777", 11_000)
        assertTrue("${said()}", said().any { it.second == "777" } && said().any { it.second == com.abrah.nightmare.canvas.formatMs(11_000) })
    }

    /** ⚠ A Run that starts keeps the lines of the picture before it, and that makes it no picture out of Results: its Output's Upscale is not in its pixels, and an enlarged look would list it twice. */
    @Test
    fun aPictureKeptAtTheNextRunHasNoStepsItNeverHad() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val g = vm.canvas.workflow.graph
        val out = g.nodes.first { it.type == MediaOutputNode.name }.id
        vm.editCanvas { s -> s.copy(workflow = s.workflow.copy(graph = s.workflow.graph.withParams(out, mapOf(MediaOutputNode.UPSCALE to "true")))) }
        assertTrue("the control: the flow asks for one", PostDone.asked(vm.canvas.workflow.graph, out, NODE_TYPES).isNotEmpty())
        val image = Value.Image(vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)), 8, 8)
        vm.landBatchRun(GraphRun(emptyList(), mapOf(out to image), 100))
        vm.keepLanded(mapOf(out to image), vm.canvas.workflow)
        vm.aRunStarts()
        assertEquals(emptyList<PostDone.Step>(), vm.stepsBefore(out, image.id))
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
