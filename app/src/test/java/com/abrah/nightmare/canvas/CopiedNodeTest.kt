package com.abrah.nightmare.canvas

import com.abrah.nightmare.Graph
import com.abrah.nightmare.MaskNode
import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.Source
import org.junit.Assert.assertEquals
import org.junit.Test

/** ⭐ A duplicated node keeps its settings and starts without the crop and the mask of the photo it is no longer wired to. */
class CopiedNodeTest {
    private val settings = mapOf("model" to "absolutereality", "steps" to "31", "width" to "512", "height" to "768")
    private val onThePhoto = mapOf(
        "x" to "0.2", "y" to "0.1", "w" to "0.4", "h" to "0.3", MaskNode.OPS to "s0.3:0.5,0.5~0,0.02",
        SdSampler.MASK_IMAGE to "content://mask", SdSampler.CTL_X to "0.3", SdSampler.REF_X to "0.4",
    )

    @Test
    fun theCopyOfAPaintedNodeHasNoMaskAndNoCrop() {
        val node = Node("inpaint", "sd15.inpaint", settings + onThePhoto, mapOf("image" to Source("photo")))
        val before = CanvasState(Workflow(Graph(listOf(Node("photo", "core.image", mapOf("uri" to "/a.png")), node)), emptyMap()))
        val after = before.copy(selection = setOf("inpaint")).cloneSelected()
        val copy = after.workflow.graph.byId.getValue(after.selection.single())
        assertEquals(settings, copy.params)
        assertEquals(emptyMap<String, Source>(), copy.inputs)
        // The control: the first one is as it was.
        assertEquals(node, after.workflow.graph.byId["inpaint"])
    }

    @Test
    fun aCopiedPhotoKeepsItsPicture() {
        val before = CanvasState(Workflow(Graph(listOf(Node("photo", "core.image", mapOf("uri" to "/a.png")))), emptyMap()))
        val after = before.copy(selection = setOf("photo")).cloneSelected()
        assertEquals("/a.png", after.workflow.graph.byId.getValue(after.selection.single()).params["uri"])
    }
}
