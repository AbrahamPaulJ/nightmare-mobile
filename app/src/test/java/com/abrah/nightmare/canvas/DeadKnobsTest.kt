package com.abrah.nightmare.canvas

import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.INPAINT_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.Source
import com.abrah.nightmare.detail.Detailer
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.WanA14Node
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
        DeviceProbe.measuredForTest(caps(79, "SM8750"))
        val still = wan("seconds" to "0", WanVideoNode.SMOOTH to "true", WanParts.PARTS to "3")
        for (knob in listOf(WanVideoNode.SMOOTH, WanParts.PARTS, WanParts.PART_PROMPTS, WanParts.KEEP_COLOURS))
            assertTrue("$knob on a still", hiddenKnob(still, knob))
        assertFalse("a still asks for no IFRNet", WanVideoNode.smooths(still))

        val clip = wan("seconds" to "2", WanVideoNode.SMOOTH to "true", WanParts.PARTS to "3")
        for (knob in listOf(WanVideoNode.SMOOTH, WanParts.PARTS, WanParts.PART_PROMPTS, WanParts.KEEP_COLOURS))
            assertFalse("$knob on a clip", hiddenKnob(clip, knob))
        assertTrue("a clip still asks for IFRNet", WanVideoNode.smooths(clip))
    }

    /** ⭐ Keep colours shows wherever it acts: several parts, or one part of the 5B that starts from a picture. */
    @Test
    fun keepColoursShowsWhereItActs() {
        val photo = mapOf("image" to Source("photo"))
        fun hidden(type: String, inputs: Map<String, Source> = emptyMap(), vararg params: Pair<String, String>) =
            hiddenKnob(Node("v", type, params = mapOf("seconds" to "2", *params), inputs = inputs), WanParts.KEEP_COLOURS)
        assertTrue("one part from words", hidden(WanVideoNode.name))
        assertFalse("one part from a picture", hidden(WanVideoNode.name, photo))
        assertTrue("a still from a picture", hidden(WanVideoNode.name, photo, "seconds" to "0"))
        assertTrue("the 14B was not measured", hidden(WanA14Node.name, photo))
        assertTrue("nor MiniMax H3", hidden(H3Node.name, photo))
        assertFalse("three parts", hidden(WanA14Node.name, emptyMap(), WanParts.PARTS to "3"))
        // ⭐ MiniMax H3's go on from latents once the pinned engine can ([WanParts.goesOn]): the switch goes with the pin.
        assertTrue("H3 in parts", hidden(H3Node.name, emptyMap(), WanParts.PARTS to "3") == WanParts.goesOn(H3Node.name))
        assertTrue("no second part, no prompt for it", hiddenKnob(Node("v", WanVideoNode.name, inputs = photo), WanParts.PART_PROMPTS))
    }

    private fun caps(arch: Int, soc: String) = DeviceProbe.Caps(arch = arch, vtcmMb = 8, measured = true, soc = soc)

    /** knob-parity-3: no IFRNet build below the 8 Gen 3, so no Smooth motion switch; the saved value stays. */
    @Test
    fun noSmoothMotionWithoutAnIfrnetBuild() {
        val clip = wan("seconds" to "2", WanVideoNode.SMOOTH to "true")
        DeviceProbe.measuredForTest(caps(73, "SM8550"))
        assertTrue("an 8 Gen 2", hiddenKnob(clip, WanVideoNode.SMOOTH))
        assertTrue("on MiniMax H3 too", hiddenKnob(Node("h", H3Node.name), WanVideoNode.SMOOTH))
        DeviceProbe.measuredForTest(caps(75, "SM8650"))
        assertFalse("an 8 Gen 3", hiddenKnob(clip, WanVideoNode.SMOOTH))
    }

    /** knob-parity-4: the 8 Gen 1's own Wan kernels take no LoRA; off the route, and on the other video models, the row stays. */
    @Test
    fun noLoraRowOnTheEightGen1Route() {
        Prefs.hexAnimaForce = true
        try {
            assertTrue("Wan on the route", hiddenKnob(wan(), SdSampler.LORAS))
            assertFalse("the 14B is not on the route", hiddenKnob(Node("a", WanA14Node.name), SdSampler.LORAS))
            Prefs.v69Npu = false
            assertFalse("the route turned off", hiddenKnob(wan(), SdSampler.LORAS))
        } finally {
            Prefs.hexAnimaForce = false
            Prefs.v69Npu = true
        }
        assertFalse("another phone", hiddenKnob(wan(), SdSampler.LORAS))
    }

    /** knob-parity-7: Match colours matches the render to a picture going in, or a fixed face or hand to the render. */
    @Test
    fun matchColoursOnlyWhereThereIsSomethingToMatch() {
        val m = SdSampler.MATCH_COLORS
        assertTrue("an SD 1.5 knob", SdSampler.SD15.widgets.any { it.name == m })
        fun sd(vararg params: Pair<String, String>, inputs: Map<String, Source> = emptyMap()) =
            Node("s", SdSampler.SD15.name, params = mapOf(m to "true", *params), inputs = inputs)
        assertTrue("text to image", hiddenKnob(sd(), m))
        assertFalse("a picture going in", hiddenKnob(sd(inputs = mapOf("image" to Source("photo"))), m))
        assertFalse("Fix faces", hiddenKnob(sd(Detailer.FIX_FACES to "true"), m))
        assertFalse("Fix hands", hiddenKnob(sd(Detailer.FIX_HANDS to "true"), m))
        assertFalse("inpaint", hiddenKnob(Node("i", INPAINT_TYPES.first(), params = mapOf(m to "true")), m))
    }

    /** ⭐ ...and its hint no longer explains the state where it is hidden, in any language (the owner's rule: hide, never explain). */
    @Test
    fun matchColoursHintDoesNotExplainWhereItIsHidden() {
        val gone = mapOf(
            "values" to "Does nothing",
            "values-ja" to "何もしません",
            "values-ko" to "아무것도 하지 않습니다",
            "values-ru" to "Ничего не делает",
            "values-zh" to "不起作用",
        )
        for ((dir, sentence) in gone) {
            val file = java.io.File("src/main/res/$dir/strings.xml")
            assertTrue("$file not found from ${java.io.File(".").absolutePath}", file.isFile)
            val hint = file.readLines().single { "name=\"hint_match_colours\"" in it }
            assertFalse("$dir: $hint", sentence in hint)
        }
    }

    /** knob-parity-10: at Variation strength 0 the picture is the seed alone, so the variation seed is not drawn. */
    @Test
    fun theVariationSeedWaitsForItsStrength() {
        val s = SdSampler.SUBSEED
        assertTrue("an SD 1.5 knob", SdSampler.SD15.widgets.any { it.name == s })
        fun sd(vararg params: Pair<String, String>) = Node("s", SdSampler.SD15.name, params = mapOf(s to "1234", *params))
        assertTrue("strength unset", hiddenKnob(sd(), s))
        assertTrue("strength 0", hiddenKnob(sd(SdSampler.SUBSEED_STRENGTH to "0.0"), s))
        assertFalse("strength 0.3", hiddenKnob(sd(SdSampler.SUBSEED_STRENGTH to "0.3"), s))
        assertFalse("the strength itself stays", hiddenKnob(sd(), SdSampler.SUBSEED_STRENGTH))
    }

    /** ⚠ MiniMax H3's shortest length is 22 frames, never a still: its switch stays. */
    @Test
    fun h3AtItsShortestKeepsSmoothMotion() {
        val h3 = Node("h", H3Node.name, params = mapOf("seconds" to "0", WanVideoNode.SMOOTH to "true"))
        assertFalse(hiddenKnob(h3, WanVideoNode.SMOOTH))
    }
}
