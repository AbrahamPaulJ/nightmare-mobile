package com.abrah.nightmare.canvas

import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.Node
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.WanParts
import com.abrah.nightmare.npu.WanVideoNode
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐ Review 2026-12-24, "controls that do nothing": a knob the run never reads is not drawn ([hiddenKnob]).
 * Each case with its other half, where the same knob does act and stays on the page.
 */
@RunWith(RobolectricTestRunner::class)
class DeadKnobsTest {

    @After
    fun reset() {
        DeviceProbe.measuredForTest(null)
    }

    private fun wan(vararg params: Pair<String, String>) = Node("v", WanVideoNode.name, params = mapOf(*params))

    /** knob-parity-2: Seconds 0 is one still picture, with nothing to smooth and no second part. */
    @Test
    fun aStillHasNoSmoothMotionOrParts() {
        val still = wan("seconds" to "0", WanVideoNode.SMOOTH to "true", WanParts.PARTS to "3")
        for (knob in listOf(WanVideoNode.SMOOTH, WanParts.PARTS, WanParts.PART_PROMPTS, WanParts.KEEP_COLOURS))
            assertTrue("$knob on a still", hiddenKnob(still, knob))
        assertFalse("a still asks for no IFRNet", WanVideoNode.smooths(still))

        val clip = wan("seconds" to "2", WanVideoNode.SMOOTH to "true", WanParts.PARTS to "3")
        for (knob in listOf(WanVideoNode.SMOOTH, WanParts.PARTS, WanParts.PART_PROMPTS, WanParts.KEEP_COLOURS))
            assertFalse("$knob on a clip", hiddenKnob(clip, knob))
        assertTrue("a clip still asks for IFRNet", WanVideoNode.smooths(clip))
    }

    /** ⚠ MiniMax H3's shortest length is 22 frames, never a still: its switch stays. */
    @Test
    fun h3AtItsShortestKeepsSmoothMotion() {
        val h3 = Node("h", H3Node.name, params = mapOf("seconds" to "0", WanVideoNode.SMOOTH to "true"))
        assertFalse(hiddenKnob(h3, WanVideoNode.SMOOTH))
    }
}
