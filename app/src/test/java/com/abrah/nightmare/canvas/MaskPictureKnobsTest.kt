package com.abrah.nightmare.canvas

import com.abrah.nightmare.MaskCropNode
import com.abrah.nightmare.MaskNode
import com.abrah.nightmare.Node
import com.abrah.nightmare.PasteNode
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ Review canvas-and-mask-3: a mask PICTURE with nothing painted on it is a mask too. Only masked and Stitch act on
 * it at Run, so they are shown; grow and feather act on painting only, so they stay hidden.
 */
class MaskPictureKnobsTest {

    // ⚠ The auto-mask chips off, so no other mask creeps in.
    private val frame = mapOf("width" to "512", "height" to "512", SdSampler.PICK_SELECT to "false")

    private fun inpaint(params: Map<String, String> = emptyMap(), inputs: Map<String, Source> = emptyMap()) =
        Node("inp", SdSampler.SD15_INPAINT.name, params = frame + params, inputs = inputs)

    private val picked = inpaint(mapOf(SdSampler.MASK_IMAGE to "content://mask"))
    private val wired = inpaint(inputs = mapOf("image" to Source("photo"), SdSampler.MASK_PORT to Source("m")))

    @Test
    fun aMaskPictureShowsOnlyMaskedAndStitch() {
        for ((what, node) in listOf("picked" to picked, "wired" to wired)) {
            assertFalse("$what: Only masked", hiddenKnob(node, MaskCropNode.ONLY_MASKED))
            assertFalse("$what: Stitch", hiddenKnob(node, PasteNode.STITCH))
        }
        // ⚠ The control: with no mask of any kind both stay hidden.
        assertTrue(hiddenKnob(inpaint(), MaskCropNode.ONLY_MASKED))
        assertTrue(hiddenKnob(inpaint(), PasteNode.STITCH))
    }

    @Test
    fun aMaskPictureLeavesGrowAndFeatherHidden() {
        for (knob in listOf("grow", "feather")) {
            assertTrue(knob, hiddenKnob(picked, knob))
            assertTrue(knob, hiddenKnob(wired, knob))
        }
    }

    /** ⭐ The output is the frame, not the render size, as with a painted mask. */
    @Test
    fun aMaskPictureLeavesTheOutputSizeToTheFrame() {
        assertNull(SdSampler.SD15_INPAINT.outputSize(picked))
        assertNull(SdSampler.SD15_INPAINT.outputSize(wired))
        assertNull(SdSampler.SD15_INPAINT.outputSize(inpaint(mapOf(MaskNode.OPS to "s0.3:0.5,0.5~0,0.02"))))
        // ⚠ An inpaint promises no size with no mask either: that Run is refused (nothing masked), so there is no output.
        assertNull(SdSampler.SD15_INPAINT.outputSize(inpaint()))
        // ⚠ The control: the same frame on a sampler that takes no mask is the render size.
        assertEquals(512 to 512, SdSampler.SD15.outputSize(Node("gen", SdSampler.SD15.name, params = frame)))
    }
}
