package com.abrah.nightmare.canvas

import com.abrah.nightmare.Graph
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.PasteNode
import com.abrah.nightmare.sources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** ⭐ An output card before its first Run: the empty frame in the shape of the picture to come (Abraham, 2027-01-02). */
class OutputFrameTest {
    private fun flow(type: String, vararg params: Pair<String, String>, photo: Boolean = false, more: List<Node> = emptyList()) = CanvasState(
        Workflow(
            Graph(
                listOf(Node("image", "core.image"), Node("make", type, params = mapOf(*params), inputs = if (photo) sources("image" to "image") else emptyMap())) + more +
                    Node("out", "core.output", inputs = sources("media" to (more.lastOrNull()?.id ?: "make"))),
            ),
            mapOf("image" to Pt(0f, 0f), "make" to Pt(400f, 0f), "out" to Pt(900f, 0f)),
        ),
    )

    private fun CanvasState.card() = layout(workflow, NODE_TYPES, previews).first { it.id == "out" }
    private fun CanvasState.shape() = card().let { b -> b.preview?.let { (b.width - 2 * Sizes.BODY_PADDING) / it.height } }

    @Test
    fun theFrameHasTheFlowsShapeAndFollowsIt() {
        val s = flow(KLEIN, "width" to "768", "height" to "1344")
        assertEquals(768f / 1344, s.shape()!!, 0.001f)
        assertEquals("no picture", "", s.card().preview!!.imageId)
        assertEquals(1344f / 768, s.copy(workflow = flow(KLEIN, "width" to "1344", "height" to "768").workflow).shape()!!, 0.001f)
    }

    /** ⭐ The card keeps its height when the picture comes, and a picture of another shape its own. */
    @Test
    fun thePictureTakesTheFramesPlace() {
        val s = flow(KLEIN, "width" to "768", "height" to "1344")
        assertNotNull(s.card().preview)
        assertEquals(s.card().height, s.copy(previews = mapOf("out" to ("img" to 768f / 1344))).card().height, 0.01f)
        assertEquals(2f, s.copy(previews = mapOf("out" to ("img" to 2f))).shape()!!, 0.001f)
    }

    /** ⭐ Dragged by the corner it is drawn at, the card gets the width and keeps the shape. */
    @Test
    fun theEmptyCardIsSizedByItsCorner() {
        val s = flow(KLEIN, "width" to "768", "height" to "1344")
        val b = s.card()
        val corner = Pt(b.right, b.bottom)
        val wide = s.press(corner, NODE_TYPES).drag(Pt(corner.x + 120f, corner.y), Pt(120f, 0f), NODE_TYPES)
        assertEquals(b.width + 120f, wide.card().width, 0.5f)
        assertEquals(768f / 1344, wide.shape()!!, 0.001f)
    }

    @Test
    fun aTapOnTheEmptyFrameOpensTheNode() {
        val s = flow(KLEIN, "width" to "768", "height" to "1344")
        val b = s.card()
        val at = Pt(b.topLeft.x + 30f, b.previewTop + 30f)
        val after = s.press(at, NODE_TYPES).release(at, NODE_TYPES)
        assertEquals("out", after.editing)
        assertNull(after.viewing)
    }

    @Test
    fun noFrameWhereNoShapeIsKnown() {
        assertNotNull("the control", flow(KLEIN).shape())
        assertNull("a song", flow("music.sample").shape())
        assertNull("3D", flow("object.sample").shape())
        assertNull("a changed face", flow("face.edit").shape())
        assertNull("an upscaler", flow(KLEIN, more = listOf(Node("up", "image.upscale", inputs = sources("image" to "make")))).shape())
        assertNull("nothing wired in", flow(KLEIN).let { s -> s.copy(workflow = s.workflow.copy(graph = Graph(s.workflow.graph.nodes.map { if (it.id == "out") it.copy(inputs = emptyMap()) else it }))) }.shape())
    }

    /** ⭐ "Slide covered cards down" for the frame too, and the picture that takes its place moves nothing. The flow itself is not written. */
    @Test
    fun aCardUnderTheEmptyOutputSlidesClear() {
        val s = flow(KLEIN, "width" to "768", "height" to "1344").let { it.copy(workflow = it.workflow.copy(positions = it.workflow.positions + ("image" to Pt(900f, 200f)))) }
        fun CanvasState.boxes() = layout(workflow, NODE_TYPES, previews)
        fun CanvasState.top() = boxes().first { it.id == "image" }.topLeft.y
        assertFalse("under the frame", s.boxes().first { it.id == "out" }.covers(s.boxes().first { it.id == "image" }))
        assertEquals("the picture moves nothing", s.top(), s.copy(previews = mapOf("out" to ("img" to 768f / 1344))).top(), 0.01f)
        assertEquals("the flow holds the place it was put", 200f, s.workflow.positions.getValue("image").y, 0f)
        val beside = s.copy(workflow = s.workflow.copy(positions = s.workflow.positions + ("image" to Pt(900f, 3000f))))
        assertEquals("one that is clear stays", 3000f, beside.top(), 0f)
    }

    /** ⭐ A repaint pasted back is the whole photo. */
    @Test
    fun aPastedRepaintHasThePhotosShape() {
        val s = flow("animadit.inpaint", "width" to "1024", "height" to "1024", PasteNode.STITCH to "true", photo = true)
        assertNull("no photo yet", s.shape())
        assertEquals(1.5f, s.copy(previews = mapOf("image" to ("photo" to 1.5f))).shape()!!, 0.001f)
        assertEquals(1f, flow("animadit.inpaint", "width" to "1024", "height" to "1024", photo = true).copy(previews = mapOf("image" to ("photo" to 1.5f))).shape()!!, 0.001f)
    }

    private companion object { const val KLEIN = "flux2.sample" }
}
