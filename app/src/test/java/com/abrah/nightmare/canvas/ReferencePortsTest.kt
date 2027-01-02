package com.abrah.nightmare.canvas

import com.abrah.nightmare.Graph
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ A DiT edit's references 2 to 4 (2026-10-21): ports that grow with their wires, and the Default view's row. */
class ReferencePortsTest {

    private val edit = SdSampler.FLUX2

    private fun state(vararg wired: String): CanvasState {
        val sampler = Node("edit", edit.name, inputs = wired.associateWith { Source("p_$it") })
        val pics = wired.map { Node("p_$it", "core.image", params = mapOf("uri" to "/$it.png")) }
        return CanvasState(workflow = Workflow(Graph(listOf(sampler) + pics), mapOf("edit" to Pt(500f, 0f))))
    }

    private fun shown(st: CanvasState) = edit.inputsFor(st.workflow.graph.byId.getValue("edit")).map { it.name }

    @Test
    fun portsGrowOneAtATime() {
        assertFalse("reference_3" in shown(state()))
        assertTrue("reference_3" in shown(state("reference")))
        assertFalse("reference_4" in shown(state("reference")))
        assertTrue("reference_4" in shown(state("reference", "reference_3")))
    }

    /** ⭐ GitHub #259: as many as each model takes, by its maker, and no port past it. */
    @Test
    fun eachModelHasAsManyAsItTakes() {
        fun refs(t: SdSampler) = t.inputs.count { it.name.startsWith("reference") } + 1
        for (t in listOf(SdSampler.FLUX2, SdSampler.FIBO2)) assertEquals(t.name, 4, refs(t))
        for (t in listOf(SdSampler.QWEN21, SdSampler.FLUX3, SdSampler.IDEOGRAM46)) assertEquals(t.name, 9, refs(t))
        assertEquals(8, refs(SdSampler.H3IMAGE))
    }

    /** ⭐ Audit A10-1: only a reference that comes from an image node takes a new photo at a tap. */
    @Test
    fun aReferenceFromAnotherNodeIsNotPickable() {
        val st = state("reference", "reference_3")
        val g = st.workflow.graph
        val mixed = st.copy(workflow = st.workflow.copy(graph = Graph(g.nodes.map { if (it.id == "p_reference_3") it.copy(type = "core.crop") else it })))
        val slots = referenceSlots(mixed, "edit", mixed.referencePorts("edit", NODE_TYPES), NODE_TYPES) { null }
        assertEquals(listOf("reference" to true, "reference_3" to false), slots.map { it.port to it.pickable })
    }

    @Test
    fun addWiresTheFirstFreePortWithAnImageNode() {
        val st = state("reference").addReference("edit", "/new.png", NODE_TYPES)
        val src = st.workflow.graph.byId.getValue("edit").inputs.getValue("reference_3").node
        assertEquals("core.image", st.workflow.graph.byId.getValue(src).type)
        assertEquals("/new.png", st.workflow.graph.byId.getValue(src).params["uri"])
        // ⚠ Full: a fourth add changes nothing.
        val full = state("reference", "reference_3", "reference_4")
        assertEquals(full, full.addReference("edit", "/x.png", NODE_TYPES))
    }

    /** ⭐ GitHub #107: five pictures picked on the edit's image: one there, three references, the fifth a loose node. */
    @Test
    fun severalPicturesFillTheImageThenTheReferencesThenNewNodes() {
        val st = state("image").placePictures("p_image", listOf("/1.png", "/2.png", "/3.png", "/4.png", "/5.png"), NODE_TYPES)
        val g = st.workflow.graph
        val ins = g.byId.getValue("edit").inputs
        assertEquals("/1.png", g.byId.getValue("p_image").params["uri"])
        assertEquals(listOf("/2.png", "/3.png", "/4.png"), listOf("reference", "reference_3", "reference_4").map { p ->
            g.byId.getValue(ins.getValue(p).node).params["uri"]
        })
        val loose = g.nodes.filter { n -> n.type == "core.image" && g.nodes.none { m -> m.inputs.values.any { it.node == n.id } } }
        assertEquals(listOf("/5.png"), loose.map { it.params["uri"] })
        // ⚠ An image node feeding nothing: every other picture becomes a node of its own.
        val alone = CanvasState(workflow = Workflow(Graph(listOf(Node("pic", "core.image"))), mapOf("pic" to Pt(0f, 0f))))
            .placePictures("pic", listOf("/a.png", "/b.png"), NODE_TYPES)
        assertEquals(listOf("/a.png", "/b.png"), alone.workflow.graph.nodes.map { it.params["uri"] })
    }

    /** ⚠ Removing image 2 moves 3 and 4 up, so no port is left empty in the middle. */
    @Test
    fun removingOneRestacksTheRestAndDropsItsNode() {
        val st = state("reference", "reference_3", "reference_4").removeReference("edit", "reference", NODE_TYPES)
        val ins = st.workflow.graph.byId.getValue("edit").inputs
        assertEquals("p_reference_3", ins["reference"]?.node)
        assertEquals("p_reference_4", ins["reference_3"]?.node)
        assertNull(ins["reference_4"])
        assertNull(st.workflow.graph.byId["p_reference"])
    }

    private fun cropped(st: CanvasState) = st.copy(workflow = st.workflow.copy(graph = st.workflow.graph.copy(
        nodes = st.workflow.graph.nodes.map { n ->
            if (n.id == "edit") n.copy(params = n.params + com.abrah.nightmare.SnapRef.cropParams("reference").associateWith { "0.25" }) else n
        },
    )))

    private fun crop(st: CanvasState) =
        st.workflow.graph.byId.getValue("edit").params.keys.filter { it in com.abrah.nightmare.SnapRef.cropParams("reference") }

    /** ⭐ Audit A08-4 + A03-10: the crop made on a reference does not pass to the picture that takes its place. */
    @Test
    fun removingACroppedReferenceTakesItsCropWithIt() {
        val st = cropped(state("reference", "reference_3")).removeReference("edit", "reference", NODE_TYPES)
        assertEquals("p_reference_3", st.workflow.graph.byId.getValue("edit").inputs["reference"]?.node)
        assertEquals(emptyList<String>(), crop(st))
    }

    /** ⚠ The control the checker asked for: removing a LATER picture keeps the first one's crop. */
    @Test
    fun removingALaterReferenceKeepsTheFirstOnesCrop() {
        val st = cropped(state("reference", "reference_3", "reference_4")).removeReference("edit", "reference_4", NODE_TYPES)
        assertEquals(4, crop(st).size)
    }

    /** ⭐ A picture added on the emptied first port comes without the old crop. */
    @Test
    fun aPictureAddedOnTheFirstPortComesWithoutTheOldCrop() {
        val st = cropped(state()).addReference("edit", "/new.png", NODE_TYPES)
        assertEquals(emptyList<String>(), crop(st))
    }
}
