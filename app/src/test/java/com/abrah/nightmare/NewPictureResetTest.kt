package com.abrah.nightmare

import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.Workflow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * ⭐ A framing and a mask are normalised to the picture they were made on, so a
 * NEW picture resets both — on every node downstream, not only the next one.
 */
class NewPictureResetTest {

    private val framed = mapOf("x" to "0.2", "y" to "0.1", "w" to "0.5", "h" to "0.5", CropNode.LOCKED to "true")

    private fun state() = CanvasState(
        Workflow(
            Graph(
                listOf(
                    Node("photo", "core.image", mapOf("uri" to "content://old")),
                    Node("i2i", "sd15.sample", framed + ("pad" to "blur"), sources("image" to "photo")),
                    Node(
                        "inpaint", "sd15.inpaint",
                        framed + (MaskNode.OPS to "s0.3:0.5,0.5~0,0.02") + ("grow" to "0.05"),
                        sources("image" to "i2i"),
                    ),
                    Node("other", "sd15.sample", framed),
                ),
            ),
            positions = emptyMap(),
        ),
    )

    @Test fun aNewPictureResetsEveryFramingAndMaskDownstream() {
        val g = state().setParam("photo", "uri", "content://new").workflow.graph
        assertEquals("content://new", g.byId.getValue("photo").params["uri"])
        for (id in listOf("i2i", "inpaint")) {
            val p = g.byId.getValue(id).params
            for (k in framed.keys) assertFalse("$id kept $k", k in p)
        }
        assertFalse(MaskNode.OPS in g.byId.getValue("inpaint").params)
        // ⚠ Settings are not content.
        assertEquals("blur", g.byId.getValue("i2i").params["pad"])
        assertEquals("0.05", g.byId.getValue("inpaint").params["grow"])
        // ⚠ A sampler fed by nothing of this photo is untouched.
        assertEquals(framed, g.byId.getValue("other").params)
    }

    /** ⭐ Audit A03-1: a new ControlNet or reference picture is not a new PHOTO: the mask, the objects and the crop stay. */
    @Test fun aNewSidePictureKeepsTheMaskAndTheCrop() {
        val painted = framed + (MaskNode.OPS to "s0.3:0.5,0.5~0,0.02")
        fun flow(port: String) = CanvasState(Workflow(Graph(listOf(
            Node("photo", "core.image", mapOf("uri" to "content://a")),
            Node("side", "core.image", mapOf("uri" to "content://b")),
            Node("inpaint", "sd15.inpaint", painted, sources("image" to "photo", port to "side")),
            // …and a sampler behind it that only takes the result as its control picture keeps its own work.
            Node("after", "sd15.inpaint", painted, sources("image" to "photo", "control" to "inpaint")),
        )), positions = emptyMap()))
        for (port in listOf("control", "reference", "mask")) {
            val g = flow(port).setParam("side", "uri", "content://c").setParam("side", "uri", "content://d").workflow.graph
            assertEquals(port, painted, g.byId.getValue("inpaint").params)
            assertEquals(port, painted, g.byId.getValue("after").params)
            // The same rule for a wire: a different control picture wired in forgets nothing.
            val rewired = flow(port).workflow.graph.connected("inpaint", port, "photo").disconnected("inpaint", port)
            assertEquals(port, painted, rewired.byId.getValue("after").params)
        }
        // ⚠ The photo itself still resets both.
        val g = flow("control").setParam("photo", "uri", "content://e").workflow.graph
        assertFalse(MaskNode.OPS in g.byId.getValue("inpaint").params)
        assertFalse(MaskNode.OPS in g.byId.getValue("after").params)
    }

    /** ⭐ Review canvas-and-mask-2: the ControlNet picture's own crop goes with its picture, on a Replace and on a rewire. */
    @Test fun aNewControlPictureForgetsItsOwnCrop() {
        val ctl = mapOf(SdSampler.CTL_X to "0.5", SdSampler.CTL_Y to "0.5", SdSampler.CTL_W to "0.5", SdSampler.CTL_H to "0.5")
        val ref = SnapRef.cropParams("reference").associateWith { "0.25" }
        fun flow() = CanvasState(Workflow(Graph(listOf(
            Node("photo", "core.image", mapOf("uri" to "content://a")),
            Node("pose", "core.image", mapOf("uri" to "content://b")),
            Node("char", "core.image", mapOf("uri" to "content://c")),
            Node("other", "core.image", mapOf("uri" to "content://d")),
            Node("swap", "sd15.inpaint", framed + ctl + ref, sources("image" to "photo", "control" to "pose", "reference" to "char")),
        )), positions = emptyMap()))
        // Replace: a new picture on the control node.
        val replaced = flow().setParam("pose", "uri", "content://e").workflow.graph.byId.getValue("swap").params
        assertEquals(framed + ref, replaced)
        // Rewire: a different node wired into each port forgets only that port's crop.
        val g = flow().workflow.graph
        assertEquals(framed + ref, g.connected("swap", "control", "other").byId.getValue("swap").params)
        assertEquals(framed + ctl, g.connected("swap", "reference", "other").byId.getValue("swap").params)
        // ⚠ Re-dropping the same wire keeps it.
        assertEquals(framed + ctl + ref, g.connected("swap", "control", "pose").byId.getValue("swap").params)
        // ⚠ A wire removed first, then a new picture into the empty port: the old crop went with the old wire.
        assertEquals(framed + ref, g.disconnected("swap", "control").connected("swap", "control", "other").byId.getValue("swap").params)
        assertEquals(framed + ctl, g.disconnected("swap", "reference").connected("swap", "reference", "other").byId.getValue("swap").params)
    }

    /**
     * ⭐ Review canvas-and-mask-1: the mask PICTURE (GitHub #179) was picked for the old photo, so a new photo forgets it
     * as it forgets the strokes, picked or wired, on this node and downstream (the owner's call, 2026-12-24). Run had
     * stretched the old picture over the new photo.
     */
    @Test fun aNewPhotoForgetsTheMaskPicture() {
        val picked = framed + (SdSampler.MASK_IMAGE to "content://mask")
        fun flow() = CanvasState(Workflow(Graph(listOf(
            Node("photo", "core.image", mapOf("uri" to "content://a")),
            Node("other", "core.image", mapOf("uri" to "content://b")),
            Node("inpaint", "sd15.inpaint", picked, sources("image" to "photo")),
            Node("after", "sd15.inpaint", picked, sources("image" to "inpaint")),
        )), positions = emptyMap()))
        // Picked: a new photo on the image node.
        val g = flow().setParam("photo", "uri", "content://c").workflow.graph
        for (id in listOf("inpaint", "after")) assertFalse("$id kept its mask picture", SdSampler.MASK_IMAGE in g.byId.getValue(id).params)
        // Wired: a different node into `image`, or the wire taken away.
        val wired = flow().workflow.graph
        assertFalse(SdSampler.MASK_IMAGE in wired.connected("inpaint", "image", "other").byId.getValue("inpaint").params)
        assertFalse(SdSampler.MASK_IMAGE in wired.disconnected("inpaint", "image").byId.getValue("inpaint").params)
        // ⚠ The same photo again, or the same wire re-dropped, keeps it.
        assertEquals("content://mask", flow().setParam("photo", "uri", "content://a").workflow.graph.byId.getValue("inpaint").params[SdSampler.MASK_IMAGE])
        assertEquals("content://mask", wired.connected("inpaint", "image", "photo").byId.getValue("inpaint").params[SdSampler.MASK_IMAGE])
    }

    @Test fun theSamePictureAgainResetsNothing() {
        val g = state().setParam("photo", "uri", "content://old").workflow.graph
        assertEquals("0.2", g.byId.getValue("i2i").params["x"])
    }
}
