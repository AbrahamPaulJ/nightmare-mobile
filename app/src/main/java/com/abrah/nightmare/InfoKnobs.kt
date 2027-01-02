package com.abrah.nightmare

/**
 * ⭐⭐ **Which knobs a result's Info lists, and how each reads** (the owner, 2026-12-24: "when some of the Other option
 * stuff arent applied no need to show in info as False, just omit"). One rule for every family, used by the knob loop
 * of `HarnessViewModel.detailsOfGraph`, so Results Info, the canvas Info, Copy all and the shared text agree.
 *
 * 1. Not applied, no row: a switch that is off and off by default; a choice at none; a number at the value that means
 *    unused or automatic ([UNUSED_AT]); a knob of an editor or of the page, never of the render ([NEVER]).
 * 2. A switch reads as on or off ([Row.Switch]), never "true" or "false". A switch that is on by default and was turned
 *    off keeps its row: the picture depended on it.
 * 3. A value whose partner is absent, no row ([partnered]): a fix's strength with no fix on, a variation seed at
 *    strength 0, a ControlNet or IP-Adapter weight with nothing to apply it to, the mask knobs with no mask.
 *
 * ⚠ Pure, so it is tested without Android ([Facts] carries what the node's wires and model say). `model`, `seed` and
 * the mask ops are written by the caller, as before; the PNG parameters text has its own loop and is not this.
 */
object InfoKnobs {

    /** What Info writes for one knob. */
    sealed interface Row {
        /** No row. */
        data object Omit : Row

        /** The value as the node holds it (the caller may still word it, a song's steps or Cover). */
        data class Value(val text: String) : Row

        /** A switch: the caller writes it as the words for on or off. */
        data class Switch(val on: Boolean) : Row
    }

    /**
     * ⭐ What the knobs' partners are, read by the caller from the node.
     *
     * @param image a picture is wired into `image`
     * @param reference a picture is wired into `reference`
     * @param mask the render had a mask: painted, wired, loaded in the mask editor, placed objects, MOSS layout boxes, or
     *   an outpaint frame past the photo ([padded]). ⚠ Not "something is painted": an outpaint needs no painting.
     * @param objects Add objects has objects placed ([AddObjects.PARAM])
     * @param padHidden the page shows no Pad choice for this node ([PadRule.hidesPadChoice])
     * @param padded the frame runs off the photo ([CropGeometry.photoInFrame]), so there are bars for Pad to fill
     * @param colours the run says Keep colours had its one part to act on ([com.abrah.nightmare.npu.WanParts.mark])
     * @param wentOn its parts went on from each other's latents, where Keep colours does nothing ([com.abrah.nightmare.npu.WanParts.WENT_ON])
     * @param features a Swap model's features ([ModelFeatures]), null where nothing is gated by them
     */
    data class Facts(
        val image: Boolean = false,
        val reference: Boolean = false,
        val mask: Boolean = false,
        val objects: Boolean = false,
        val padHidden: Boolean = false,
        val padded: Boolean = false,
        val colours: Boolean = false,
        val wentOn: Boolean = false,
        val features: Set<String>? = null,
        /** The ControlNet's picture is a ready pose, which no detector read ([com.abrah.nightmare.canvas.readyPoseOf]). */
        val readyPose: Boolean = false,
        /** Pose in Inpaint: whoever stands in the mask ([AnimaPose.on]). */
        val maskPose: Boolean = false,
        /** The run used [InpaintFix] ([InpaintFix.mark]). */
        val inpaintFix: Boolean = false,
    )

    /** Written by the caller itself, not by this rule. */
    val CALLER_OWNED: Set<String> = setOf("model", "seed", MaskNode.OPS)

    /**
     * ⚠ Never a row: the framing and editor coordinates (drawn on the picture), the crop lock, Auto crop (which window
     * opens), Tap and Pick select (mask editor tools), Follow picture (set by its flow, never a switch).
     */
    val NEVER: Set<String> = setOf(
        "x", "y", "w", "h", CropNode.LOCKED,
        SdSampler.AUTO_CROP, SdSampler.TAP_SELECT, SdSampler.PICK_SELECT,
        SdSampler.REF_X, SdSampler.REF_Y, SdSampler.REF_W, SdSampler.REF_H,
        SdSampler.CTL_X, SdSampler.CTL_Y, SdSampler.CTL_W, SdSampler.CTL_H,
        com.abrah.nightmare.npu.WanFun.VX, com.abrah.nightmare.npu.WanFun.VY,
        com.abrah.nightmare.npu.WanFun.VW, com.abrah.nightmare.npu.WanFun.VH,
        com.abrah.nightmare.npu.WanVideoNode.FOLLOW_PICTURE,
    )

    /** ⭐ The number that means unused, or the model's own: Shift 0, Tempo 0, no variation, a hard edge, one part. */
    private val UNUSED_AT: Map<String, Double> = mapOf(
        SdSampler.SHIFT to 0.0,
        com.abrah.nightmare.music.MusicNode.BPM to 0.0,
        SdSampler.SUBSEED_STRENGTH to 0.0,
        "feather" to 0.0,
        com.abrah.nightmare.npu.WanParts.PARTS to 1.0,
        // ⚠ 0 rolls a new fix seed each Run, and that one is not kept: "Fix seed: 0" names no seed that was used.
        com.abrah.nightmare.detail.Detailer.FIX_SEED to 0.0,
        // ⚠ The same, for a picture whose rolled one is not known; a kept one's is ([withRolledVariation]).
        SdSampler.SUBSEED to 0.0,
    )

    /** ⭐ A choice that means off or automatic. */
    private val OFF_CHOICES: Set<String> = setOf("none", "off")
    private val AUTO_AT: Map<String, String> = mapOf(
        com.abrah.nightmare.music.MusicNode.KEY to com.abrah.nightmare.music.MusicAudio.AUTO_KEY,
    )

    /**
     * ⚠ A switch whose default is the user's last choice ([MaskDefaults]), not the node's: it counts as off by default,
     * so it is listed only when on.
     */
    private val DEFAULT_IS_LAST_CHOICE: Set<String> = setOf(AddObjects.ENABLE)

    private fun on(v: String?) = v.equals("true", ignoreCase = true)

    private fun fixOn(p: Map<String, String>) =
        on(p[com.abrah.nightmare.detail.Detailer.FIX_FACES]) || on(p[com.abrah.nightmare.detail.Detailer.FIX_HANDS])

    /** ⭐ Whether the knob [name] did anything, by its partners: false = no row. */
    fun partnered(name: String, p: Map<String, String>, f: Facts): Boolean {
        val cn = f.features?.contains(ModelFeatures.CONTROLNET) ?: true
        val ip = f.features?.contains(ModelFeatures.IP_ADAPTER) ?: true
        val ipReference = f.reference || !p[SdSampler.IP_IMAGE].isNullOrBlank()
        return when (name) {
            // ⚠ Read only with a picture going in.
            "denoise", SdSampler.ALLOW_PAD -> f.image
            // ⚠ The fill of the bars: none when the frame stays inside the photo.
            CropNode.PAD -> f.image && !f.padHidden && f.padded
            SdSampler.REF_MAX -> f.reference
            SdSampler.SUBSEED -> (p[SdSampler.SUBSEED_STRENGTH]?.toDoubleOrNull() ?: 0.0) > 0.0
            com.abrah.nightmare.detail.Detailer.DETAIL_DENOISE, com.abrah.nightmare.detail.Detailer.FIX_SEED -> fixOn(p)
            // ⭐ It acts on a picture going in, and on Fix faces / hands.
            SdSampler.MATCH_COLORS -> f.image || fixOn(p)
            SdSampler.CONTROLNET -> cn
            SdSampler.CONTROL_STRENGTH, SdSampler.CONTROL_IMAGE ->
                cn && p[SdSampler.CONTROLNET].orEmpty().ifBlank { SwapInputs.NONE } != SwapInputs.NONE
            // ⚠ Only openpose reads a pose out of the photo.
            SdSampler.POSE_DETECTOR -> cn && !f.readyPose && !f.maskPose && p[SdSampler.CONTROLNET] == SwapInputs.OPENPOSE
            // ⚠ Only a ready pose in text to image is drawn on the person's own body.
            OwnBody.PARAM -> cn && p[SdSampler.CONTROLNET] == SwapInputs.OPENPOSE && !f.image
            // ⚠ IP-Adapter reads a reference, wired or picked, and nothing without one.
            SdSampler.IP_ADAPTER -> ip && ipReference
            SdSampler.IP_SCALE, SdSampler.IP_IMAGE -> ip && ipReference && p[SdSampler.IP_ADAPTER] != IpAdapter.NONE
            SdSampler.LORAS -> f.features?.contains(ModelFeatures.LORA) ?: true
            com.abrah.nightmare.npu.WanParts.PART_PROMPTS -> com.abrah.nightmare.npu.WanParts.countOf(p) > 1
            // ⭐ One part from a picture is held too, since the run that says so ([Facts.colours]).
            com.abrah.nightmare.npu.WanParts.KEEP_COLOURS -> !f.wentOn && (com.abrah.nightmare.npu.WanParts.countOf(p) > 1 || f.colours)
            // ⚠ A pose in Inpaint draws the whole picture and grows the mask its own way ([AnimaPose]).
            MaskCropNode.ONLY_MASKED, "grow", "feather" -> f.mask && !f.maskPose
            PasteNode.STITCH -> f.mask
            // ⚠ On by default, and a run without its file or with Depth did not use it: not said to be on then.
            InpaintFix.PARAM -> f.inpaintFix || !InpaintFix.wanted(p)
            AddObjects.ENABLE -> f.objects
            // ⭐ "A Score typed in wins" over the Cover ([com.abrah.nightmare.music.MusicNode]).
            com.abrah.nightmare.music.MusicNode.COVER -> p[com.abrah.nightmare.music.MusicNode.SCORE].isNullOrBlank()
            else -> true
        }
    }

    /** ⭐⭐ The rule: knob [w] at value [v], on a node whose params with defaults are [p]. */
    fun row(w: Widget, v: String, p: Map<String, String>, f: Facts): Row {
        val name = w.name
        // ⚠ The object's own count stands there under the same word, and is never quite the one asked for.
        if (name in NEVER || name in CALLER_OWNED || name == com.abrah.nightmare.three.ObjectNode.TRIANGLES) return Row.Omit
        if (v.isBlank() || !partnered(name, p, f)) return Row.Omit
        if (w.type == "bool") {
            val isOn = on(v)
            val onByDefault = name !in DEFAULT_IS_LAST_CHOICE && on(w.default)
            return if (isOn || onByDefault) Row.Switch(isOn) else Row.Omit
        }
        UNUSED_AT[name]?.let { off -> if (v.toDoubleOrNull() == off) return Row.Omit }
        if (w.options != null && v.lowercase() in OFF_CHOICES) return Row.Omit
        if (AUTO_AT[name] == v) return Row.Omit
        // ⚠ "Original" is the reference untouched. ⚠⚠ Not "at its default": MiniMax H3 Image's default 1024 is the edge it
        // READ the reference at, a real setting with a cost ([H3ImageEdit.READ_EDGES]).
        if (name == SdSampler.REF_MAX && v == SdSampler.REF_ORIGINAL) return Row.Omit
        return Row.Value(v)
    }

    /** ⭐ The rows of [widgets] for params [p], by knob name, the omitted ones dropped. For tests and one-off callers. */
    fun rows(widgets: List<Widget>, p: Map<String, String>, f: Facts): List<Pair<String, Row>> =
        widgets.mapNotNull { w ->
            val v = p[w.name] ?: return@mapNotNull null
            row(w, v, p, f).takeIf { it != Row.Omit }?.let { w.name to it }
        }
}
