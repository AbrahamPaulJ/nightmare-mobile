package com.abrah.nightmare

import com.abrah.nightmare.InfoKnobs.Facts
import com.abrah.nightmare.InfoKnobs.Row
import com.abrah.nightmare.detail.Detailer
import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.VideoSampleNode
import com.abrah.nightmare.npu.WanParts
import com.abrah.nightmare.npu.WanVideoNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐ The owner, 2026-12-24: "when some of the Other option stuff arent applied no need to show in info as False, just
 * omit". [InfoKnobs] decides every knob row of a result's Info: a setting not applied gives no row, a switch reads on or
 * off, and a value whose partner is absent is left out. Pure: no Android.
 */
class InfoKnobsTest {

    /** The knob rows of a [type] node with [params], by knob name. */
    private fun rows(type: NodeType, params: Map<String, String> = emptyMap(), facts: Facts = Facts()): Map<String, Row> {
        val p = applyDefaults(type.widgets, Node("n", type.name, params))
        return InfoKnobs.rows(type.widgets, p, facts).toMap()
    }

    /** ⚠ The aspect chip is declared on SDXL only when its model has fixed shapes: listed when it is there. */
    private fun withAspect(type: NodeType, names: Set<String>) =
        if (type.widgets.any { it.name == "aspect" }) names + "aspect" else names

    // ---- an all-default result, per family -------------------------------------------------------------------------

    @Test
    fun aDefaultSdxlPictureListsOnlyWhatRan() {
        val r = rows(SdSampler.SDXL)
        // ⚠ No Hires fix, Match colours, Fix faces, Fix hands, Fix strength, Fix seed, Variation seed or strength, Auto
        // crop, Denoise or Pad (no picture in), nor the framing or reference coordinates.
        assertEquals(withAspect(SdSampler.SDXL, setOf("steps", "cfg", "scheduler", "width", "height")), r.keys)
        assertFalse(r.values.any { it is Row.Switch })
    }

    @Test
    fun aDefaultDitPictureListsOnlyWhatRan() {
        val r = rows(SdSampler.ZIMAGE)
        // ⚠ Shift 0 is the model's own, and no LoRA was picked.
        assertEquals(setOf("steps", "cfg", "scheduler", "width", "height"), r.keys)
    }

    @Test
    fun aDefaultWanClipListsOnlyWhatRan() {
        val r = rows(WanVideoNode)
        // ⚠ No Smooth motion (off), Parts 1 (one part), and Keep colours means nothing for one part.
        assertEquals(setOf("width", "height", "seconds"), r.keys)
    }

    @Test
    fun aDefaultSongListsOnlyWhatRan() {
        val r = rows(MusicNode)
        // ⚠ No Tempo (0, the model's own), Key (auto), MP3 (off); the Planner is on by default and ran.
        assertEquals(setOf(MusicNode.SECONDS, MusicNode.PLANNER, MusicNode.STEPS), r.keys)
        assertEquals(Row.Switch(true), r[MusicNode.PLANNER])
        assertEquals(Row.Value("30"), r[MusicNode.SECONDS])
    }

    @Test
    fun aDefaultSwapPictureListsNoControlNetOrIpAdapter() {
        val r = rows(SdSampler.SD15_SWAP)
        // ⚠ ControlNet none; IP-Adapter Plus is the default but reads nothing without a reference.
        assertEquals(withAspect(SdSampler.SD15_SWAP, setOf("steps", "cfg", "scheduler", "width", "height")), r.keys)
    }

    /** ⭐ Which detector read the pose is said for openpose, the only ControlNet that asks one (#214). */
    @Test
    fun thePoseDetectorIsListedForOpenposeAlone() {
        for ((cn, listed) in listOf(SwapInputs.OPENPOSE to true, SwapInputs.CANNY to false, SwapInputs.NONE to false)) {
            val r = rows(SdSampler.SD15_SWAP, mapOf(SdSampler.CONTROLNET to cn, SdSampler.POSE_DETECTOR to SwapInputs.POSE_WHOLE))
            assertEquals(cn, listed, SdSampler.POSE_DETECTOR in r)
        }
        // ⭐ A ready pose was read by nobody.
        val posed = rows(SdSampler.SD15_SWAP, mapOf(SdSampler.CONTROLNET to SwapInputs.OPENPOSE), Facts(readyPose = true))
        assertFalse(SdSampler.POSE_DETECTOR in posed)
        assertTrue(SdSampler.CONTROLNET in posed)
    }

    @Test
    fun aDefaultNeodragonClipSaysItsUpscale() {
        assertEquals(Row.Switch(true), rows(VideoSampleNode)["upscale"])
    }

    // ---- a default-on switch turned off ----------------------------------------------------------------------------

    @Test
    fun aDefaultOnSwitchTurnedOffKeepsItsRowAsOff() {
        assertEquals(Row.Switch(false), rows(MusicNode, mapOf(MusicNode.PLANNER to "false"))[MusicNode.PLANNER])
        assertEquals(Row.Switch(false), rows(VideoSampleNode, mapOf("upscale" to "false"))["upscale"])
        val parts = rows(WanVideoNode, mapOf(WanParts.PARTS to "3", WanParts.KEEP_COLOURS to "false"))
        assertEquals(Row.Switch(false), parts[WanParts.KEEP_COLOURS])
        assertEquals(Row.Value("3"), parts[WanParts.PARTS])
        val onlyMasked = Widget(MaskCropNode.ONLY_MASKED, "bool", "true")
        assertEquals(Row.Switch(false), InfoKnobs.row(onlyMasked, "false", emptyMap(), Facts(image = true, mask = true)))
    }

    @Test
    fun aDefaultOffSwitchTurnedOnReadsOn() {
        val r = rows(SdSampler.SDXL, mapOf(Detailer.FIX_FACES to "true"))
        assertEquals(Row.Switch(true), r[Detailer.FIX_FACES])
        assertFalse("Fix hands stayed off", Detailer.FIX_HANDS in r)
        assertEquals(Row.Switch(true), rows(MusicNode, mapOf(MusicNode.MP3 to "true"))[MusicNode.MP3])
        assertEquals(Row.Switch(true), rows(WanVideoNode, mapOf(WanVideoNode.SMOOTH to "true"))[WanVideoNode.SMOOTH])
    }

    // ---- a value whose partner is absent ---------------------------------------------------------------------------

    @Test
    fun aValueWithNoPartnerHasNoRow() {
        // Fix strength and seed with no fix on; with a fix on, the strength (its seed 0 names no seed that was used).
        val noFix = rows(SdSampler.SDXL, mapOf(Detailer.DETAIL_DENOISE to "0.6", Detailer.FIX_SEED to "77"))
        assertFalse(Detailer.DETAIL_DENOISE in noFix)
        assertFalse(Detailer.FIX_SEED in noFix)
        val fix = rows(SdSampler.SDXL, mapOf(Detailer.FIX_HANDS to "true", Detailer.DETAIL_DENOISE to "0.6"))
        assertEquals(Row.Value("0.6"), fix[Detailer.DETAIL_DENOISE])
        assertFalse(Detailer.FIX_SEED in fix)
        // A variation seed at strength 0.
        assertFalse(SdSampler.SUBSEED in rows(SdSampler.SDXL, mapOf(SdSampler.SUBSEED to "1234")))
        val varied = rows(SdSampler.SDXL, mapOf(SdSampler.SUBSEED to "1234", SdSampler.SUBSEED_STRENGTH to "0.3"))
        assertEquals(Row.Value("1234"), varied[SdSampler.SUBSEED])
        assertEquals(Row.Value("0.3"), varied[SdSampler.SUBSEED_STRENGTH])
        // Match colours with no picture going in and no fix.
        assertFalse(SdSampler.MATCH_COLORS in rows(SdSampler.SDXL, mapOf(SdSampler.MATCH_COLORS to "true")))
        assertEquals(
            Row.Switch(true),
            rows(SdSampler.SDXL, mapOf(SdSampler.MATCH_COLORS to "true"), Facts(image = true))[SdSampler.MATCH_COLORS],
        )
        // Part prompts and Keep colours for a one-part clip.
        val one = rows(WanVideoNode, mapOf(WanParts.PART_PROMPTS to "a | b", WanParts.KEEP_COLOURS to "false"))
        assertFalse(WanParts.PART_PROMPTS in one)
        assertFalse(WanParts.KEEP_COLOURS in one)
        // ⭐ ...unless the run says it acted on that one part. ⚠ A picture alone does not: a clip from before says nothing.
        assertFalse(WanParts.KEEP_COLOURS in rows(WanVideoNode, facts = Facts(image = true)))
        assertEquals(Row.Switch(true), rows(WanVideoNode, facts = Facts(image = true, colours = true))[WanParts.KEEP_COLOURS])
        assertEquals(
            Row.Switch(false),
            rows(WanVideoNode, mapOf(WanParts.KEEP_COLOURS to "false"), Facts(image = true, colours = true))[WanParts.KEEP_COLOURS],
        )
        // Parts that went on from each other's latents: the switch did nothing. The parts themselves are still said.
        val wentOn = rows(H3Node, mapOf(WanParts.PARTS to "3"), Facts(colours = true, wentOn = true))
        assertFalse(WanParts.KEEP_COLOURS in wentOn)
        assertEquals(Row.Value("3"), wentOn[WanParts.PARTS])
        // The Cover when a Score is typed in (the Score wins).
        val scored = rows(MusicNode, mapOf(MusicNode.MODEL to MusicNode.YUE, MusicNode.SCORE to "X:1", MusicNode.COVER to "content://a"))
        assertFalse(MusicNode.COVER in scored)
        assertEquals(Row.Value("X:1"), scored[MusicNode.SCORE])
    }

    @Test
    fun swapWeightsNeedTheirPartner() {
        // ControlNet strength at none; the type and its strength once one is chosen.
        assertFalse(SdSampler.CONTROL_STRENGTH in rows(SdSampler.SD15_SWAP, mapOf(SdSampler.CONTROL_STRENGTH to "0.8")))
        val canny = rows(SdSampler.SD15_SWAP, mapOf(SdSampler.CONTROLNET to SwapInputs.CANNY))
        assertEquals(Row.Value(SwapInputs.CANNY), canny[SdSampler.CONTROLNET])
        assertEquals(Row.Value("1.0"), canny[SdSampler.CONTROL_STRENGTH])
        // A model whose conversion dropped ControlNet ignores it.
        val dropped = rows(SdSampler.SD15_SWAP, mapOf(SdSampler.CONTROLNET to SwapInputs.CANNY), Facts(features = setOf(ModelFeatures.LORA)))
        assertFalse(SdSampler.CONTROLNET in dropped)
        assertFalse(SdSampler.CONTROL_STRENGTH in dropped)
        // IP-Adapter with a reference wired, and switched off.
        val ref = rows(SdSampler.SD15_SWAP, facts = Facts(reference = true))
        assertEquals(Row.Value(IpAdapter.PLUS), ref[SdSampler.IP_ADAPTER])
        assertEquals(true, SdSampler.IP_SCALE in ref)
        val off = rows(SdSampler.SD15_SWAP, mapOf(SdSampler.IP_ADAPTER to IpAdapter.NONE), Facts(reference = true))
        assertFalse(SdSampler.IP_ADAPTER in off)
        assertFalse(SdSampler.IP_SCALE in off)
    }

    @Test
    fun maskKnobsNeedAMaskAndPadNeedsItsChoice() {
        val grow = Widget("grow", "float", "0.02")
        val stitch = Widget(PasteNode.STITCH, "bool", "false")
        assertEquals(Row.Omit, InfoKnobs.row(grow, "0.02", emptyMap(), Facts(image = true)))
        assertEquals(Row.Value("0.02"), InfoKnobs.row(grow, "0.02", emptyMap(), Facts(image = true, mask = true)))
        assertEquals(Row.Omit, InfoKnobs.row(stitch, "true", emptyMap(), Facts(image = true)))
        assertEquals(Row.Switch(true), InfoKnobs.row(stitch, "true", emptyMap(), Facts(image = true, mask = true)))
        val feather = Widget("feather", "float", "0.0")
        assertEquals("a hard edge is no feather", Row.Omit, InfoKnobs.row(feather, "0.0", emptyMap(), Facts(mask = true)))
        assertEquals("Pose draws to a hard edge", Row.Omit, InfoKnobs.row(feather, "0.05", emptyMap(), Facts(mask = true, maskPose = true)))
        // ⚠ Image to image always pads with the blurred mirror: "Pad: black" named a fill that was never used.
        val pad = Widget(CropNode.PAD, "string", CropNode.PAD_BLACK, options = listOf(CropNode.PAD_BLACK, CropNode.PAD_BLUR))
        assertEquals(Row.Omit, InfoKnobs.row(pad, CropNode.PAD_BLACK, emptyMap(), Facts(image = true, padHidden = true)))
        assertEquals(
            Row.Value(CropNode.PAD_BLUR),
            InfoKnobs.row(pad, CropNode.PAD_BLUR, emptyMap(), Facts(image = true, padded = true)),
        )
        // ⚠ No bars when the frame stays inside the photo: nothing was filled.
        assertEquals(Row.Omit, InfoKnobs.row(pad, CropNode.PAD_BLUR, emptyMap(), Facts(image = true)))
        // Add objects with none placed; the editor's own switches never.
        val objects = Widget(AddObjects.ENABLE, "bool", "true")
        assertEquals(Row.Omit, InfoKnobs.row(objects, "true", emptyMap(), Facts(image = true)))
        assertEquals(Row.Switch(true), InfoKnobs.row(objects, "true", emptyMap(), Facts(image = true, objects = true)))
        assertEquals("its default is the last choice", Row.Omit, InfoKnobs.row(objects, "false", emptyMap(), Facts(objects = true)))
        assertEquals(Row.Omit, InfoKnobs.row(Widget(SdSampler.TAP_SELECT, "bool", "true"), "true", emptyMap(), Facts(mask = true)))
    }

    /**
     * ⚠ A value at its default is still a setting unless it means unused: Ref max "Original" is the reference untouched,
     * but MiniMax H3 Image's default 1024 is the edge it read the reference at.
     */
    @Test
    fun refMaxIsLeftOutOnlyWhenTheReferenceIsUntouched() {
        val sd = Widget(SdSampler.REF_MAX, "string", SdSampler.REF_ORIGINAL, options = SdSampler.REF_SIZES)
        assertEquals(Row.Omit, InfoKnobs.row(sd, SdSampler.REF_ORIGINAL, emptyMap(), Facts(reference = true)))
        assertEquals(Row.Value("768"), InfoKnobs.row(sd, "768", emptyMap(), Facts(reference = true)))
        assertEquals(Row.Omit, InfoKnobs.row(sd, "768", emptyMap(), Facts()))
        val h3 = Widget(SdSampler.REF_MAX, "string", "1024", options = H3ImageEdit.READ_EDGES)
        assertEquals(Row.Value("1024"), InfoKnobs.row(h3, "1024", emptyMap(), Facts(reference = true)))
    }

    /** ⚠ A switch always reads on or off: nothing here is ever "true" or "false". */
    @Test
    fun noRowReadsTrueOrFalse() {
        for (type in listOf(SdSampler.SDXL, SdSampler.ZIMAGE, SdSampler.SD15_SWAP, WanVideoNode, MusicNode, VideoSampleNode)) {
            val all = type.widgets.filter { it.type == "bool" }.associate { it.name to "true" }
            for ((name, row) in rows(type, all, Facts(image = true, reference = true, mask = true, objects = true))) {
                assertFalse("$name on ${type.name}", row is Row.Value && row.text in setOf("true", "false"))
            }
        }
    }
}
