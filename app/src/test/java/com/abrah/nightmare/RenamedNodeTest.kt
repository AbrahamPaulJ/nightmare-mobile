package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.CropRect
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.cropRectOf
import com.abrah.nightmare.canvas.formatMs
import com.abrah.nightmare.canvas.renamedSince
import com.abrah.nightmare.canvas.underNames
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐ Review round four: a rename is the same node under another name, and the view model did not know one. Every check
 * `editCanvas` makes asks what changed BY NODE ID, so a renamed picture node was a new photo: the sampler it feeds was
 * fitted to the whole photo again (its size and its crop gone) and the crop window opened over the canvas.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenamedNodeTest {

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun graph() = Graph(
        listOf(
            Node("photo", "core.image", mapOf("uri" to "/a.png")),
            Node("text", "core.prompt", mapOf("prompt" to "a cat")),
            Node("sample", "sd15.sample", mapOf("x" to "0.25"), sources("prompt" to "text", "image" to "photo")),
            Node("output", "core.output", inputs = sources("media" to "sample")),
        )
    )

    private fun renamed(g: Graph, from: String, to: String) = CanvasState(Workflow(g, positions = emptyMap())).renameNode(from, to).workflow.graph

    @Test
    fun aRenameIsSeenAsOne() {
        assertEquals("photo" to "portrait", renamedNode(graph(), renamed(graph(), "photo", "portrait")))
        assertEquals("sample" to "hero", renamedNode(graph(), renamed(graph(), "sample", "hero")))
        // ⚠ A name the canvas refuses changes nothing, so there is nothing to follow.
        assertNull(renamedNode(graph(), renamed(graph(), "photo", "text")))
    }

    @Test
    fun anythingElseIsNot() {
        val g = graph()
        assertNull("the same graph", renamedNode(g, g))
        assertNull("a value changed", renamedNode(g, g.withParams("text", mapOf("prompt" to "a dog"))))
        assertNull("a node deleted", renamedNode(g, g.without("output")))
        // ⚠ A node deleted and another dropped in the same edit: the new one is at the end, under whatever name.
        val swapped = Graph(g.without("output").nodes + Node("save", "core.output", inputs = sources("media" to "sample")))
        assertEquals(g.nodes.size, swapped.nodes.size)
        assertEquals("the same place, the same wires: that IS the node renamed", "output" to "save", renamedNode(g, swapped))
        val other = Graph(g.without("output").nodes + Node("save", "core.output"))
        assertNull("another node: it is wired to nothing", renamedNode(g, other))
        val moved = Graph(g.without("photo").nodes + Node("portrait", "core.image", mapOf("uri" to "/a.png")))
        assertNull("another place in the list", renamedNode(g, moved))
        // ⚠ The name with a new value in the same edit, or a wire left on the old name: not a rename and nothing else.
        val r = renamed(g, "photo", "portrait")
        assertNull(renamedNode(g, r.withParams("portrait", mapOf("uri" to "/b.png"))))
        assertNull(renamedNode(g, Graph(r.nodes.map { if (it.id == "sample") it.copy(inputs = it.inputs + ("image" to Source("photo"))) else it })))
        assertNull("two names at once", renamedNode(g, renamed(r, "text", "words")))
    }

    /** ⭐ The names two versions of one flow differ in, whatever their settings: how an item in Results is told of a rename. */
    @Test
    fun theNamesOfOneFlowAreCompared() {
        val g = graph()
        val now = renamed(renamed(g, "sample", "hero"), "output", "final").withParams("final", mapOf("upscale" to "true"))
        assertEquals(mapOf("sample" to "hero", "output" to "final"), renamedSince(g, now))
        val swapped = renamed(renamed(renamed(g, "text", "x"), "photo", "text"), "x", "photo")
        assertEquals("two names that changed places", mapOf("text" to "photo", "photo" to "text"), renamedSince(g, swapped))
        val none = emptyMap<String, String>()
        assertEquals("only a setting", none, renamedSince(g, g.withParams("text", mapOf("prompt" to "a dog"))))
        assertEquals("a node fewer", none, renamedSince(g, now.without("text")))
        assertEquals("wired otherwise", none, renamedSince(g, Graph(now.nodes.map { if (it.id == "hero") it.copy(inputs = it.inputs - "image") else it })))
        assertEquals("another kind of node", none, renamedSince(g, Graph(now.nodes.map { if (it.id == "hero") it.copy(type = "sdxl.sample") else it })))

        assertEquals(
            mapOf(com.abrah.nightmare.npu.WanParts.mark("hero") to 1L),
            mapOf(com.abrah.nightmare.npu.WanParts.mark("sample") to 1L).underNames(mapOf("sample" to "hero")),
        )
        // What is kept by those names: the whole flow's time is no node's, and the mark on a route is its sampler's.
        val names = mapOf("sample" to "hero", "output" to "sample")
        assertEquals(
            mapOf("hero" to 1L, "sample" to 2L, "@@total" to 3L, HexMossKnobs.mark("hero") to 4L),
            mapOf("sample" to 1L, "output" to 2L, "@@total" to 3L, HexMossKnobs.mark("sample") to 4L).underNames(names),
        )
    }

    private fun withPhoto(vm: HarnessViewModel): Pair<String, String> {
        val flow = RECIPES.first { it.id == "img2img" }.build()
        val sampler = flow.graph.nodes.single { it.type in IMAGE_SAMPLER_TYPES }
        val image = sampler.inputs.getValue("image").node
        // The flow comes with its photo and the crop made on it, as a saved one does.
        val framed = flow.graph.withParams(image, mapOf("uri" to "/sdcard/Pictures/portrait.png"))
            .withParams(sampler.id, mapOf("x" to "0.25", "y" to "0.25", "w" to "0.5", "h" to "0.5"))
        vm.openWorkflow(flow.copy(graph = framed))
        return image to sampler.id
    }

    @Test
    fun renamingAPictureNodeIsNotANewPhoto() {
        val vm = HarnessViewModel(app)
        try {
            val (image, sampler) = withPhoto(vm)
            assertTrue("a flow that opens with its photo waits for no fit", vm.pendingAutoFrame.isEmpty())

            vm.editCanvas { it.renameNode(image, "portrait") }
            val g = vm.canvas.workflow.graph
            assertEquals("the wire follows the name", "portrait", g.byId.getValue(sampler).inputs.getValue("image").node)
            assertTrue("no fit to the whole photo is coming: ${vm.pendingAutoFrame}", vm.pendingAutoFrame.isEmpty())
            assertEquals("the crop made on it", CropRect(0.25f, 0.25f, 0.5f, 0.5f), cropRectOf(g.byId.getValue(sampler)))
            assertNull("no crop window", vm.canvas.cropRequest)

            // ⚠ A photo that IS new still fits the sampler, under the node's new name too.
            vm.editCanvas { it.setParam("portrait", "uri", "/sdcard/Pictures/another.png") }
            assertEquals(setOf(sampler), vm.pendingAutoFrame.keys)
        } finally { vm.viewModelScope.cancel() }
    }

    /**
     * ⭐ The run's line on a sampler is the only place its rolled seed is kept, and it is kept by the node's name. It was
     * dropped with the old name: a picture saved or shared from its node after the sampler was renamed had no seed.
     */
    @Test
    fun aRenamedSamplerKeepsTheSeedOfThePictureItMade() {
        val vm = HarnessViewModel(app)
        try {
            vm.openRecipe(RECIPES.first { it.id == "txt2img" })
            val g0 = vm.canvas.workflow.graph
            val sampler = g0.nodes.first { it.type in IMAGE_SAMPLER_TYPES }
            val out = g0.nodes.first { it.type == MediaOutputNode.name }.id
            // ⚠ Autosave off: the picture is on the canvas only, which is when it is saved or shared from its node.
            val ran = vm.canvas.workflow.copy(graph = g0.withParams(out, mapOf(MediaOutputNode.AUTOSAVE to "false")))
            vm.updateCanvas(vm.canvas.copy(workflow = ran))
            vm.noteNodeRun(NodeRun(sampler.id, sampler.type, Outcome.RAN, 23_900, "seed 4242"))
            val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
            vm.keepLanded(mapOf(out to Value.Image(id, 8, 8)), ran)
            assertEquals("4242", vm.detailsOfNode(out).toMap()["Seed"])

            vm.editCanvas { it.renameNode(sampler.id, "hero") }
            assertNull("nothing is left under the old name", vm.canvasStatus[sampler.id])
            assertEquals("the run's line follows the node", "seed 4242", vm.canvasStatus["hero"]?.detail)
            assertEquals(23_900L, vm.nodeMs["hero"])
            assertEquals("4242", vm.detailsOfNode(out).toMap()["Seed"])
            val json = org.json.JSONObject(vm.canvasPngInfo(id, always = true)!!.json)
            assertEquals("the seed in a file saved from the node", "4242", json.get("seed").toString())
            assertTrue("the flow in the file names the node as the canvas does", "hero" in json.get("flow").toString())
        } finally { vm.viewModelScope.cancel() }
    }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(400) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("never: $what")
    }

    /**
     * ⚠⚠ Run, rename the sampler, try a look: the item in Results was given the flow with the new name while its times stayed
     * under the old one. Its Info said the sampler was "cached".
     */
    @Test
    fun aLookAfterASamplersRenameKeepsItsTimeInResults() {
        val vm = HarnessViewModel(app)
        try {
            vm.openRecipe(RECIPES.first { it.id == "txt2img" })
            val g0 = vm.canvas.workflow.graph
            val sampler = g0.nodes.first { it.type in IMAGE_SAMPLER_TYPES }
            val out = g0.nodes.first { it.type == MediaOutputNode.name }.id
            // ⚠ No flat colour: Auto colour has to change the pixels to make a look.
            val made = vm.ops.images.put(Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).also { b ->
                for (x in 0 until 32) for (y in 0 until 32) b.setPixel(x, y, android.graphics.Color.rgb(90 + x, 80 + y, 100))
            })
            val values = mapOf<String, Value>(sampler.id to Value.Image(made, 32, 32), out to Value.Image(made, 32, 32))
            vm.noteNodeRun(NodeRun(sampler.id, sampler.type, Outcome.RAN, 23_900, "seed 4242"))
            vm.landBatchRun(GraphRun(emptyList(), values, 25_100))
            vm.keepLanded(values, vm.canvas.workflow)
            until("kept") { vm.kept.any { it.imageId == made } }

            vm.editCanvas { it.renameNode(sampler.id, "hero") }
            vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTO_COLOR, "true"))
            until("the look is the item") { vm.kept.singleOrNull()?.imageId.let { it != made && it == vm.canvas.previews[out]!!.first } }
            for ((place, info) in listOf("Results" to vm.detailsOf(vm.kept.single()), "the canvas" to vm.detailsOfNode(out))) {
                assertEquals(place, formatMs(23_900), info.toMap()["Time · hero"])
                assertEquals(place, "4242", info.toMap()["Seed"])
            }
        } finally { vm.viewModelScope.cancel() }
    }
}
