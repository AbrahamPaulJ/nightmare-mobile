package com.abrah.nightmare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Saved #8046: Use on MiniMax H3, Text to video, and the canvas stayed on Text to image, because the Text to video
 * draft held that flow. A draft that is not of its flow is neither kept nor restored ([draftFits]).
 */
@RunWith(RobolectricTestRunner::class)
class DraftFitsTest {

    private fun build(id: String) = com.abrah.nightmare.canvas.RECIPES.first { it.id == id }.build().graph

    @Test
    fun aTextToImageCanvasIsNoTextToVideoDraft() {
        val t2v = build(com.abrah.nightmare.canvas.T2V)
        val t2i = build("txt2img")
        assertFalse("the bug: Text to image kept as Text to video's draft", draftFits(t2v, t2i))
        assertFalse(draftFits(t2i, t2v))
        assertTrue("a flow is its own draft", draftFits(t2v, t2v))
        assertTrue(draftFits(t2i, t2i))
        // ⭐ Edits stay a draft: a moved node, a changed prompt, another video model on the same node.
        val edited = Graph(t2v.nodes.map { if (it.type in VIDEO_MODEL_TYPES) it.copy(type = com.abrah.nightmare.npu.H3Node.name) else it })
        assertTrue(draftFits(t2v, edited))
    }

    /** ⭐ Saved #8080: FLUX.3's Text to image draft held Fibo 2.0 Edit's canvas, same node id, neither a video. */
    @Test
    fun aPictureDraftOfAnotherModelDoesNotFit() {
        val t2i = build("txt2img")
        val main = t2i.nodes.first { it.type == "core.output" }.inputs.getValue("media").node
        fun withMain(type: String, model: String) =
            Graph(t2i.nodes.map { if (it.id == main) it.copy(type = type, params = it.params + ("model" to model)) else it })
        val flux3 = withMain("flux3.sample", "flux3_klein")
        assertFalse("another generator", draftFits(flux3, withMain("fibo.sample", "fibo2_edit_turbo")))
        assertFalse("the same generator, another model", draftFits(flux3, withMain("flux3.sample", "flux3_other")))
        assertTrue("its own model, edited", draftFits(flux3, withMain("flux3.sample", "flux3_klein")))
    }

    /** ⭐ GitHub #162: Image to image opened as Text to image, the same node ids with the picture input gone. */
    @Test
    fun aTextToImageCanvasIsNoImageToImageDraft() {
        val i2i = build("img2img")
        val t2i = build("txt2img")
        assertFalse("the bug: Text to image kept as Image to image's draft", draftFits(i2i, t2i))
        assertTrue("Image to image's own canvas", draftFits(i2i, i2i))
        assertTrue("an edit may wire more than the recipe did", draftFits(t2i, i2i))
    }

    /** ⭐ The generator called "Portrait", with another node between it and the Output or not, is still this flow's. */
    @Test
    fun aRenamedGeneratorIsStillTheFlows() {
        for (id in listOf("txt2img", "img2img", com.abrah.nightmare.canvas.T2V)) {
            val fresh = build(id)
            val main = fresh.nodes.first { it.type == "core.output" }.inputs.getValue("media").node
            val renamed = Graph(fresh.nodes.map { n ->
                n.copy(id = if (n.id == main) "Portrait" else n.id, inputs = n.inputs.mapValues { (_, s) -> if (s.node == main) s.copy(node = "Portrait") else s })
            })
            assertTrue(id, draftFits(fresh, renamed))
            val up = Graph(renamed.nodes.map { n -> if (n.type == "core.output") n.copy(inputs = mapOf("media" to Source("up"))) else n } +
                Node("up", "image.upscale", inputs = mapOf("image" to Source("Portrait"))))
            assertTrue("$id, enlarged after it", draftFits(fresh, up))
        }
        val i2i = build("img2img")
        val main = i2i.nodes.first { it.type == "core.output" }.inputs.getValue("media").node
        assertFalse("its photo unwired is another flow", draftFits(i2i, Graph(i2i.nodes.map { if (it.id == main) it.copy(inputs = it.inputs - "image") else it })))
    }

    @Test
    fun theRecipeIdComesOutOfItsKey() {
        assertEquals("t2v", draftRecipeId("recipe:t2v"))
        assertEquals("txt2img", draftRecipeId("recipe:txt2img:sd15:abc"))
        assertNull(draftRecipeId("saved:fibo edit"))
        assertNull(draftRecipeId(null))
    }
}
