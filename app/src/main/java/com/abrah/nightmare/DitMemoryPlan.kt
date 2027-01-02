package com.abrah.nightmare

import com.abrah.nightmare.npu.WanVideoNode

/**
 * ⭐⭐ THE one place a DiT launch's memory is decided: the engine's NPU budget (`DIT_MAX_VRAM`, GiB; null = the DiT runs
 * whole), whether its weights stream from disk (`all=disk`), the VAE tile and the reference cap. Pure: every input is an
 * argument (the phone, what is free, the learned per-model cap, the user's stream switch), so a test sees the FINAL
 * figure a phone gets, not one leaf of the chain (`DitMemoryPlanCasesTest`, `DitMemoryPlanInvariantsTest`).
 *
 * It runs in two halves because they run at two moments, and [plan] composes both:
 * - [keyBudget], when a node builds its launch key (`Fused.SdSampler.contextKey`, `WanVideoNode.keyFor`): the request's
 *   own budget (a Klein edit, a video clip) and the learned cap. A changed key budget is what relaunches the backend.
 * - [launch], in `BackendProcess.start`: the chip's budget, then the free-RAM rules, then the import rule, from the key.
 *
 * ⚠⚠ Why one function (the 2026-11-30 budget audit): the chain was spread over four files, and two of its bugs were in
 * the COMPOSITION, which no per-function test could see: the video key never read the learned cap, and a learned cap
 * could replace (and so raise) a model's own chip budget. Both are fixed here, in [keyBudget].
 * ⚠ A changed value here adds a row to `DitMemoryPlanCasesTest` (append-only); it never edits one.
 */
object DitMemoryPlan {

    /** ⭐ The phone: its NPU arch (and whether the chip table or a measurement knows it), its RAM, what is free now. */
    data class Device(val arch: Int, val known: Boolean, val ramBytes: Long, val availBytes: Long = 0L) {
        /** ⭐ A chip known to be below v79: the ~3.1 GB per-process map, so every DiT streams under a budget. */
        val belowV79: Boolean get() = known && arch < ModelCatalog.DIT_MIN_ARCH

        /** ⚠ The arch, or 0 when the chip is not known: what [kleinEditBudget] and [videoBudget] take. */
        val knownArch: Int get() = if (known) arch else 0

        companion object {
            fun of(caps: DeviceProbe.Caps, availBytes: Long = 0L) = Device(caps.arch, caps.known, caps.ramBytes, availBytes)
        }
    }

    /** ⭐ A video clip: what it holds resident ([WanVideoNode.pinnedBytes]), its profile, and Settings' stream switch. */
    data class Clip(val pinnedBytes: Long, val profile: WanVideoNode.WanProfile, val stream: Boolean)

    /**
     * ⭐ What is asked: the model ([spec]; [family] is the node's when it has no spec), the picture size and how many
     * pictures it reads (edit, image to image, references), or a [clip]. [ditBytes] is the DiT file plus its own LoRA
     * (an import's size, [importBudget]); [gpuWhole] is the GPU route that never streams ([BackendProcess.gpuWhole]).
     */
    data class Request(
        val spec: ModelSpec?,
        val family: Family? = spec?.family,
        val width: Int = 0,
        val height: Int = 0,
        val pictures: Int = 0,
        val clip: Clip? = null,
        val ditBytes: Long = 0L,
        val gpuWhole: Boolean = false,
        /** ⭐ This launch renders on the GPU route ([DitGpu.runs], not a render that asked for the NPU). */
        val gpu: Boolean = false,
        /** ⭐ How many characters Anima reads ([SnapRef], [ContextKey.snapRef]): their K and V and adapters beside the model. */
        val snapRef: Int = 0,
        /** ⭐ …read for its art style, and with a strength of its own ([ContextKey.snapRefStyle], [ContextKey.snapRefStrength]). */
        val snapRefStyle: Boolean = false,
        val snapRefWeighed: Boolean = false,
        /** ⭐ Anima steered by a depth picture ([AnimaControl], [ContextKey.control]): 0.6 GB of weights beside the model. */
        val control: Boolean = false,
        /** ⭐ Anima's small nets in this launch ([AnimaNets]), 0 for none: [netsFootprint]. A v79 phone with under ~6.5 GB free loads Anima in pieces for them, where plain Anima is always whole. */
        val nets: Int = 0,
        /** ⭐ This launch may use Klein 9B's smallest parts, or a Krea edit's ([ContextKey.smallParts]): only the key knows the picture's size and whether the run reads one. */
        val smallParts: Boolean = false,
    )

    /**
     * ⭐ The decision. [keyBudget] is what the launch key carries; [budget] is `DIT_MAX_VRAM` (null = whole); [allDisk] is
     * `--dit_params_backend all=disk`; [vaeTile] is `NM_VAE_TILE_LATENT`; [refCapPixels] is `NM_REF_CAP_PIXELS`; [keepDit] is
     * `NM_KEEP_DIT` ([keepsDit]). [keepNeeds] is the free RAM that takes, null where no launch keeps it; [dropsParts]: without it
     * nothing of the model stays after a picture ([DitMemoryPlan.dropsParts]).
     */
    data class Plan(
        val keyBudget: String?,
        val budget: String?,
        val allDisk: Boolean,
        val vaeTile: Int?,
        val refCapPixels: Int?,
        val keepDit: Boolean = false,
        val keepNeeds: Long? = null,
        val dropsParts: Boolean = false,
        /** ⭐ The DiT is let go before the decode ([releasesDit]): `--dit_params_backend diffusion=disk`. */
        val releaseDit: Boolean = false,
        /** ⭐ What must be free to load the model whole ([Footprint.whole] + its floor), for the run log; null = no rule applied. */
        val wholeNeeds: Long? = null,
    )

    /** ⭐⭐ Both halves at once: the plan a launch for [req] gets on [device] with [learnedCap]. */
    fun plan(req: Request, device: Device, learnedCap: String? = null, maxVramOverride: String? = null): Plan =
        // ⚠ As the app does it: a launch never sees the pictures ([BackendProcess.launchRequest]), only what the key says of them.
        launch(keyBudget(req, device, learnedCap), req.copy(pictures = 0, smallParts = smallParts(req, device)), device, maxVramOverride)

    /**
     * ⭐ The launch key's budget: the request's own ([videoBudget] for a clip, [kleinEditBudget] for a picture), then
     * what this phone's NPU taught us for this model ([learnedCap], GitHub #97: a changed budget in the key relaunches).
     *
     * ⚠⚠ Two fixes from the 2026-11-30 budget audit, both here:
     * - (§4 item 1) A VIDEO clip honours the learned cap too. `WanVideoNode.keyFor` never read it, so a Wan / H3 clip that
     *   failed to map below v79 learned a smaller budget, told the person "press Run again", and launched at 2.75 again.
     * - (§4 item 3) A learned cap never RAISES a model over its own chip budget: the cap used to REPLACE the key budget,
     *   which wins over [lowArchDitBudget] at launch, so a phone-wide 1.75 put Klein 9B on a v73 at 1.75 (its rule: 1.5)
     *   and a lift to 2.75 put it on a v75 at 2.75, the value GitHub #30 aborted at. Now the smaller of the two.
     */
    fun keyBudget(req: Request, device: Device, learnedCap: String? = null): String? {
        val clip = req.clip
        val own = if (clip != null) videoBudget(clip.pinnedBytes, device.ramBytes, device.knownArch, clip.stream, clip.profile)
        else req.family?.let { kleinEditBudget(it, req.pictures, req.width, req.height, device.ramBytes, device.knownArch) } ?: oldGpuBudget(req, device.knownArch) ?: kreaEditBudget(req, device) ?: kreaLargeBudget(req, device)
        if (clip == null && req.family?.dit != true) return own
        if (learnedCap?.toDoubleOrNull() == null) return own
        // ⭐ The budget this launch would get without the cap (audit §4 item 3): the request's own, else the chip's.
        val ceiling = own ?: lowArchDitBudget(req.spec, device.arch).takeIf { device.belowV79 && req.family != Family.WAN }
        return cappedDitBudget(ceiling, learnedCap)
    }

    /**
     * ⭐ The launch half: `DIT_MAX_VRAM` is the first of the diagnostic override, the key's budget, the chip's below v79,
     * the free-RAM rules ([kreaBudget]) and the import rule ([importBudget]).
     */
    fun launch(keyBudget: String?, req: Request, device: Device, maxVramOverride: String? = null): Plan {
        val spec = req.spec
        // ⭐⭐ The engine's VRAM budget in GiB (`backend-patches/dit/006`). Below v79
        // one FastRPC session maps ~3.1 GB (ggml-hexagon's `HTP_OP_MAX_VMEM_DEFAULT`),
        // and Klein 4B's 4.1 GB DiT planned as ONE graph segment failed to map on
        // every 8 Gen 3 (1.6.128's report: TE 1.46 GB mapped and released, then the
        // DiT's blocks ran out ~1 s in; Qwen's 5.1 GB encoder the same way). A budget
        // makes the graph cut split it.
        // ⭐ 2.75, not 2 (1.6.138): the budget covers COMPUTE buffers too, and at 1024²
        // anything with an input picture outgrew 2 GiB: FLUX's VAE in one tile needs
        // 2657 MB, a double block with a reference's tokens 2241 MB, so img2img, edit
        // and reference all failed `generate_image failed` (GitHub #13, #16). Reproduced
        // on the S25 forced to v75 and fixed at 2.75; still under the ~3.1 GiB map.
        // ⚠ `nightmare-dit-max-vram.txt` overrides it on ANY chip — how the split is
        // proven on a v79 phone, which never needs it (`docs/DIT.md` §9e).
        // ⚠⚠ Not by chip for Wan: a budget WITHOUT `all=disk` keeps the 5B's segments
        // resident and fails at block 25 of 30 (the S25 forced to v75 at 2.75). Wan gets
        // one per clip instead, with `all=disk`: [videoBudget] (`docs/VIDEO-GGML.md` §4).
        // ⚠ Not on the GPU route's streamed Klein 9B ([gpuStreams]): the map below v79 is the NPU's, and 2.75 is what ran.
        val chip = lowArchDitBudget(spec, device.arch).takeIf { device.belowV79 && spec?.family != Family.WAN && !gpuStreams(req) }
        // ⭐ Step 2 of the budget audit: ONE free-RAM rule ([footprint], [freeRamBudget]) on every RAM class.
        val fp = footprint(req, device)
        // ⚠ Not under a Klein 9B edit's own 4 GiB, unless it is as small as the one measured below that ([smallParts]).
        // ⚠ "4" alone, not any budget in the key: a learned cap puts one there for text to image too, and the edit's steps would then give it MORE than without.
        val klein9Edit = keyBudget == KLEIN_EDIT_BUDGET && fp in KLEIN9_ALL
        val freeRam = when {
            fp == null || klein9Edit && !req.smallParts -> null
            else -> freeRamBudget(if (klein9Edit) KLEIN9 else fp, device.availBytes)
        }
        // ⚠ The key's budget never RAISES the free-RAM one (a learned 2.25 over SnapRef's 2, [snapRefFootprint]): the smaller of the two.
        // ⭐ [oldGpuBudget] is for a phone short of memory; with room (or free memory unread) the chip's own reads less from storage.
        // ⚠ Nor for what only the launch knows: a 16-bit import, whose block alone is about 490 MB ([gpuStreams]), or a run the GPU has no room for.
        val old = keyBudget == OLD_GPU_BUDGET && req.family == Family.FLUX2 && device.knownArch in 1 until ModelCatalog.DIT_V73_MIN_ARCH
        val roomy = old && (!req.gpu || gpuStreams(req) || device.availBytes !in 1 until OLD_GPU_ROOM)
        // ⭐ A large Krea 2 picture ([kreaLargeBudget]): its own budget where free memory carries it, never a larger one or the whole model.
        val kreaLarge = keyBudget == KREA_LARGE_BUDGET && req.family in KREA_LARGE_FAMILIES
        val budget = maxVramOverride ?: (if (kreaLarge) kreaLargeAt(req, device.availBytes, freeRam) else null) ?: keyBudget?.takeUnless { roomy || kreaLarge }?.let { cappedDitBudget(freeRam, it) } ?: chip ?: freeRam
        return Plan(
            keyBudget = keyBudget,
            budget = budget,
            // ⭐⭐ `all=disk` on a chip below v79 (the 8 Gen 3, alpha). The first 8 Gen 3
            // report (OnePlus SM8650, 2026-10-10): the v75 skel ran the text encoder on the NPU
            // (1.46 GB mapped), then the DSP refused to map the next 86 MB of Klein 4B's
            // weights — `ggml-hex: HTP0 buffer mapping failed … fastrpc_mmap failed`, at 512²
            // and 1024² alike. Weights on disk are mapped per step, as Qwen always runs (`docs/DIT.md` §9e).
            // ⭐ A memory budget only evicts with `all=disk`: without it the segments stay resident.
            // ⭐ Z-Image below the 16 GB class runs like Krea 2 ([streamsLikeKrea]): its free-RAM budget
            // ([kreaBudget]) needs this, and the backend gives Z-Image only `te=disk` of its own.
            // ⭐ And whenever the free-RAM rule streams: an imported FLUX.2 or Z-Image too big to hold got a budget
            // without it before step 2, which kept its segments resident (Krea-launched families get it from the backend).
            allDisk = device.belowV79 || keyBudget != null || streamsLikeKrea(spec, device.ramBytes, req.gpuWhole) ||
                (freeRam != null && maxVramOverride == null && chip == null),
            // ⭐ The VAE in 512 px pieces where one tile would hold the whole picture ([vaeTile]), any chip.
            vaeTile = vaeTile(spec),
            // ⭐ Below v79 a wired REFERENCE is encoded at ~0.5 MP, not the canvas
            // area: its tokens put one Klein 9B / Qwen 2.1 block just over the budget
            // at 1 MP (GitHub #35). Backend 034 applies it only to requests with a
            // reference; engine `dit/021` does the encode. An older engine ignores it.
            refCapPixels = BackendProcess.REF_CAP_PIXELS.takeIf { device.belowV79 },
            keepDit = budget == null && keepsDit(req, device),
            keepNeeds = keepNeeds(req, device).takeIf { budget == null },
            dropsParts = budget == null && dropsParts(req, device),
            releaseDit = budget == null && releasesDit(req, device),
            wholeNeeds = fp?.whole?.let { it + fp.floor },
        )
    }

    /**
     * ⭐⭐ A Wan 2.2 5B clip held whole on a phone below the 16 GB class lets its DiT go before the decode. The DiT is read once, stays
     * through every step, and goes when the decode begins: no slower, unlike a budget, which streams it on each step.
     * Why: [videoBudget] counts the weights and the steps, not the decode BESIDE the weights. On the S25 (12 GB, 2026-12-26, sd-cli)
     * 5 s at 832x480 with FastWan ran its steps with 2.6 GB free, then fell to 1.6 when the decoder took 1.8 GB while 3.5 GB
     * of DiT lay there for nothing. Let go, the same frames to the bit and no slower: Turbo's 5 s had 4.7 GB free in the decode, not 2.1.
     * ⚠ Every clip pays it, short ones too: the setting belongs to the launch, a second clip reads the DiT again
     * (~3 s), and a changed launch would cost a whole start.
     * ⚠ Not below v79 or under a budget: those run `all=disk`, which lets it go anyway. ⚠ Not the 1.3B: 1.4 GB, its own decoder.
     */
    private fun releasesDit(req: Request, device: Device): Boolean {
        val spec = req.spec ?: return false
        return spec.family == Family.WAN && !device.belowV79 && device.ramBytes in 1 until Prefs.LOWRAM_BELOW_BYTES &&
            maxOf(req.ditBytes, catalogueDitBytes(spec)) >= RELEASE_FROM
    }

    /** ⚠ Weights worth a second read for the next clip: the 5B's 3.0 GB, not the 1.3B's 1.4. */
    private const val RELEASE_FROM = 2_000_000_000L

    /**
     * ⭐ MOSS runs `all=disk` (the backend's rule for a model with its own encoder), so its 3.6 GB DiT was dropped after every
     * picture and read again for the next: ~3.3 s of 46 (S25, 2026-12-19). Engine `dit/171` keeps it until something over 512 MB,
     * the encoder for a new prompt, needs the memory, so the same prompt again starts at once. Only where the launch finds the
     * DiT plus [KEEP_DIT_ROOM] free: the decode then runs beside it. ⚠ NPU launches only, and only the family measured.
     */
    private fun keepsDit(req: Request, device: Device): Boolean =
        keepNeeds(req, device)?.let { device.availBytes >= it } == true

    /** ⭐ The free RAM a launch needs for [keepsDit]; null where no launch keeps the DiT. */
    private fun keepNeeds(req: Request, device: Device): Long? {
        val spec = req.spec ?: return null
        if (spec.family != Family.MOSS || req.gpu || device.belowV79) return null
        return keptDitBytes(req).takeIf { it > 0 }?.let { it + KEEP_DIT_ROOM + (if (req.snapRef > 0) MOSS_REFERENCE_ROOM else 0L) }
    }

    /**
     * ⭐⭐ Our own MOSS on the NPU, v79 up: a launch that does not keep the DiT drops every part after its stage (`all=disk`), so
     * between pictures the engine holds none of its files. ⚠ Counted by its files (8.9 GB) it was stopped after EVERY Run on a
     * 12 GB phone that had under 5.7 GB free at launch, and the same prompt again paid the start and the text encoder too
     * (2026-12-25, 1.6.486). ⚠ MOSS only, on purpose: Qwen, Krea 2 and Iris run `all=disk` as well, but none was measured
     * for a second picture in one process on a full phone; an import can carry other files. They keep the count by files.
     */
    private fun dropsParts(req: Request, device: Device): Boolean =
        req.spec?.isCustom == false && keepNeeds(req, device) != null

    /** ⭐ What [keepsDit] keeps: the DiT alone (a run-time LoRA is dropped with its stage), or an import's whole [Request.ditBytes]. */
    fun keptDitBytes(req: Request): Long {
        val spec = req.spec ?: return 0L
        return if (spec.isCustom && req.ditBytes > 0) req.ditBytes else catalogueDitBytes(spec)
    }

    /** ⚠ Measured on the S25 (1024², two pictures, 2026-12-19): 1.4 GB over the DiT at the lowest, no deeper than its own encoder stage goes. */
    private const val KEEP_DIT_ROOM = 2_500_000_000L

    /**
     * ⭐ What a character reference holds beside the DiT ([MossSnapRef]): 516,096 bytes for each of a whole 512x768 picture's 1,536 tokens, and the
     * adapter's 67 MB. ⚠ Reckoned, not measured in the app. A cut-out picture holds a third.
     */
    private const val MOSS_REFERENCE_ROOM = 860_000_000L

    /** ⚠ Pure: the smaller of a launch's own budget and what this phone taught us; [cap] alone stands in for no budget. */
    fun cappedDitBudget(budget: String?, cap: String?): String? {
        val c = cap?.toDoubleOrNull() ?: return budget
        val b = budget?.toDoubleOrNull() ?: return cap
        return if (c < b) cap else budget
    }

    /**
     * ⭐ FLUX.2 Klein 4B on the GPU of a chip whose NPU runs no DiT (a Snapdragon 888): parts smaller than the chip's 2.0 GiB, for a run whose biggest
     * part fits them, else null (the chip's own, as before). ⚠ In the launch KEY, by the run's own size and pictures: the engine is started with the
     * model's native size whatever is drawn. Free memory is asked at the launch alone ([launch], [OLD_GPU_ROOM]): in the key it would start a loaded model again.
     * ⚠ Reckoned, not measured on a whole picture (2026-12-31): the one GPU run measured in parts took 1.5 GB over its budget ([KLEIN9_GPU]), so 2.0 GiB
     * asks about 3.7 GB, and an S21 FE had 3.0 to 3.8 free. Two blocks there used 282 MB of working memory at 512x512 and 838 MB at 1024x1024, so
     * [OLD_GPU_PIXELS] and the text take about 1,020 MB, and a block's weights 138. A picture it reads adds its own area, or a wired one up to the cap.
     */
    private fun oldGpuBudget(req: Request, arch: Int): String? {
        val spec = req.spec ?: return null
        if (!req.gpu || arch !in 1 until ModelCatalog.DIT_V73_MIN_ARCH || spec.family != Family.FLUX2 || gpuStreams(req) ||
            // ⚠ An imported Klein 9B: its size is not known in the key.
            spec.ownDitParts) return null
        val px = req.width.toLong() * req.height
        val all = px + req.pictures * maxOf(px, BackendProcess.REF_CAP_PIXELS.toLong())
        return OLD_GPU_BUDGET.takeIf { px > 0 && all <= OLD_GPU_PIXELS }
    }

    private const val OLD_GPU_BUDGET = "1.25"
    private const val OLD_GPU_PIXELS = 1280L * 1024
    /** From this much free memory on, such a launch takes the chip's own budget after all. */
    private const val OLD_GPU_ROOM = 4_000_000_000L

    // ───────────────────────────── the chip ─────────────────────────────

    /**
     * ⭐ The DiT budget below v79: on the 8 Gen 3 (v75) 2.75 GiB, and 2.25 for FLUX.2 Klein 9B (its own parts:
     * catalogue or import); on v73 each 0.75 less ([V73_MAP_SHORTFALL_GIB]).
     * ⚠⚠ GitHub #30: a real SM8650 aborted Klein 9B at 1024² mid-DiT (`dspqueue_read 0x2e`), on a fresh
     * backend too. Not reproduced on the S25 forced to v75, which lacks the real ~3.1 GB per-process map: at
     * 2.75 the 8B encoder's segments held 2,704 MB on HTP0 before release and the DiT then filled the budget
     * with 1,157 MB of compute. At 2.25: 2,186 MB, still renders, 135 s vs 119 s (2026-10-15). Reasoned, not
     * proven on the real chip. ⚠ A 9B edit with a reference at 1024² may need more (4B's needed 2.75).
     */
    fun lowArchDitBudget(spec: ModelSpec?, arch: Int): String {
        // ⚠ NOT Fibo 2.0 Edit: 1.6.274 gave it 2.25 for the 8 Gen 3's `HTP0 buffer mapping failed` (Saved #7722), and on
        // the S25 forced to v75 its 960x1280 edit then failed at DiT segment 3/47 (`need 2187 MB / 2449 budget`). The
        // 1.78 GB buffer was the reference's VAE encode, untiled: [vaeTile] is the fix, and 2.75 renders it.
        val v75 = if (spec?.family == Family.FLUX2 && spec.ownDitParts) 2.25 else 2.75
        return (if (arch < 75) v75 - V73_MAP_SHORTFALL_GIB else v75).toString()
    }

    /**
     * ⭐ A real 8 Gen 2 maps only ~2.5 GB per FastRPC session (v75: ~3.1). A Xiaomi SM8550 on 1.6.173
     * (2026-10-17, Z-Image 768x1024 at the then 2.5 GiB budget) failed `HTP0 buffer mapping failed` at DiT
     * segment 18/36 with 1,759 MB of weights + 682 MB of graph-cut cache held and no eviction yet, i.e.
     * still inside the budget. 0.75 less keeps v75's headroom. On the S25 forced to v73: Z-Image 768x1024
     * at 2.0 renders (73 s against 62 s at 2.5), Klein 9B 1024² at 1.5 the same picture byte for byte as at
     * 2.0 (167 s). `docs/DEVICES.md` §3b. ⚠ The 0.25 it replaced came from ggml's own 3,000 MiB default.
     */
    private const val V73_MAP_SHORTFALL_GIB = 0.75

    /**
     * ⭐ The VAE tile (`NM_VAE_TILE_LATENT`, backend 053), in latent px, or null for the backend's own.
     * ⚠⚠ Fibo 2.0 Edit's FLUX.2 VAE is 16x, and the backend's 64 covered a 960x1280 reference as ONE tile: an
     * 1,800 MB encode on the NPU, the 1.78 GB a real 8 Gen 3 failed to map (Saved #7722). The engine encodes at twice
     * the decode tile, so 16 = a 512 px encode: 384 MB, and a 160 MB decode (S25 forced to v75, 2026-11-04, 960x1280
     * edit at 2.75 GiB: renders, no seams; 32 left a 1,440 MB encode).
     */
    fun vaeTile(spec: ModelSpec?): Int? = if (spec?.family in VAE16_TILED) 16 else null

    /**
     * ⭐ The families whose FLUX.2 VAE goes in 512 px pieces, on EVERY chip. ⚠ GitHub #141 (Z Fold6, 8 Gen 3): FLUX.3 at
     * 1088x1088 sampled, then its VAE asked 2,657 MB of a 2,304 MB budget, and on 1.6.312 "1284 MB of working memory".
     * ⚠⚠ GitHub #161 (an S25 Ultra, v79, 1.6.353): a Klein 4B edit at 960x1344 encoded its 1216x864 reference as ONE
     * tile and the NPU aborted (`dspqueue_read failed 0x2e`). The same on our S25 with the app's edit budget (4 GiB,
     * `all=disk`); with 16 the edit renders in 109 s, no seams, the decode in 35 pieces 5.6 s against 3.7 whole. The
     * tile applies only when the engine tiles at all (a picture input above 640x640), so text to image is unchanged.
     * ⚠ GitHub #167 (an S25 Ultra, 1.6.364): MOSS-Image, the FLUX.2 VAE too, image to image at 640x832 encoded the
     * input as ONE 40x52 tile and died the same way (`dspqueue_read failed 0x2e`, SIGABRT), twice.
     */
    private val VAE16_TILED = setOf(Family.FLUX2, Family.FIBO2, Family.FLUX3, Family.MOSS, Family.IDEOGRAM46)

    // ───────────────────────────── the request ─────────────────────────────

    /**
     * ⭐⭐ A FLUX.2 Klein run that READS a picture (edit, image to image, inpaint, a reference) above 512x512
     * streams its DiT under a 4 GiB budget (`DIT_MAX_VRAM` with `all=disk`, [ContextKey.memoryBudget]) below
     * the 16 GB class. Every picture adds a full canvas of tokens AND a VAE encode, so the 3.9 GB DiT plus
     * ~1.5 GB of compute is more than a 12 GB phone keeps free. Measured on the S25 2026-10-23, 576x1024 with
     * a reference: unbudgeted, reaped by lmkd 7 s into the edit with 6.3 GB free (the user's crash at 5.3 GB
     * free, the same); 2.75 GiB, 138 s; 4 GiB, 127 s, and it completed from 2.1 GB free. 512x512 with a
     * reference renders unbudgeted in 20 s, so it keeps full speed, as does text to image.
     * ⚠ Not an engine regression: the DiT (3,882 MB) and the compute (1,460 MB) match `docs/DIT.md` §9.
     * ⭐ Klein 9B too (the budget audit's §4 item 2 guessed its edits fail at 4 GiB, as a 9B import's text to image had):
     * on the S25, 768x1024 with a reference at 4 GiB `all=disk` rendered clean in 167 s, 2.56 GB free at the lowest; whole,
     * its image to image was killed by lmkd 18 s in from 6.0 GB free (2026-12-02).
     */
    // ⚠ Not below v79: a chip there already runs every DiT at its own smaller budget ([lowArchDitBudget]: 2.75, Klein 9B
    // 2.25, v73 0.75 less, under the ~3.1 GB map), and a key budget would override it with this larger one.
    fun kleinEditBudget(family: Family, pictures: Int, w: Int, h: Int, ramBytes: Long, arch: Int): String? =
        KLEIN_EDIT_BUDGET.takeIf {
            family == Family.FLUX2 && pictures > 0 && w.toLong() * h > KLEIN_RESIDENT_EDIT_PX &&
                ramBytes in 1 until Prefs.LOWRAM_BELOW_BYTES && arch !in 1..78
        }

    private const val KLEIN_EDIT_BUDGET = "4"

    /** ⚠ The largest Klein edit measured to fit resident on a 12 GB phone ([kleinEditBudget]). */
    const val KLEIN_RESIDENT_EDIT_PX = 512L * 512L

    /**
     * ⭐⭐ Pure: the engine's memory budget (GiB) for a clip that [pinned] too much to hold resident, or null.
     * With it (and `all=disk`) the DiT streams one block at a time instead of holding its 2.9 GB of weights
     * plus the whole compute: 704x1280 for 5 s rendered on the 12 GB S25 with apps open in 750 s, min 2.2 GB
     * free, where unbudgeted it was killed ~15 s in (2026-10-15). It costs ~30% (480p 5 s: DiT 196 s vs
     * 152 s), so only clips over [BUDGET_FROM] get it, below the 16 GB class. ⚠ One block at 704p 5 s needs
     * 3.7 GB by itself (attention), so 4 GiB is the floor there.
     * ⚠⚠ v75: 2.75 GiB (under the ~3.1 GB map) for EVERY clip. A real 8 Gen 3 (a tester, 1.6.166, 2026-10-16)
     * rendered NOISE at 832x480 2 s, which fit [WanVideoNode.V75_NPU_BYTES] and so ran resident, and a clean clip at
     * 1280x704, which ran budgeted; a fresh backend per clip did not help. The same tester's LoRA put the resident DiT
     * at 3.0 GB and fastrpc refused the compute. Budgeted, the weights stream and a LoRA's add little.
     * ⚠⚠ [stream] (Settings → Memory → Video: stream the model, GitHub #48/#59) budgets EVERY clip, and the budget
     * must sit BELOW the weights: the engine keeps the whole graph resident whenever weights plus compute fit, so
     * the switch's first fixed 4 GiB still ran a 2 s 480p clip resident (2,892 + 528 MB) and a 16 GB 8 Elite drew
     * its colour grid there, while 5 s (compute 1.46 GB) streamed and came out clean. 2.75 when one block fits it,
     * else 4: such a clip is over 4 GiB whole, so it streams there too.
     */
    fun videoBudget(pinned: Long, ramBytes: Long, arch: Int, stream: Boolean, prof: WanVideoNode.WanProfile): String? = when {
        // ⭐ MiniMax H3: 11.6 GB of DiT, so every clip streams; 4.5 GiB holds one block of every size it offers on
        // v79 (832x480 3 s: block 0 needs 4,416 MB with a structured prompt), 2.75 below (`docs/MINIMAX-H3.md` §5d).
        // ⭐ The 10.1 s clip (10,368 tokens at 384², past [WanVideoNode.WanProfile.maxTokens]) needs more: block 0 asked
        // 5,024 MB at 4.5 and refused; at [H3_LONG_BUDGET] it rendered in 1,212 s, 2.0 GB free at the lowest (S25, 2026-11-19).
        prof.sound -> when {
            arch in 1..78 -> "2.75"
            prof.maxTokens > 0 && (pinned - prof.ditBytes) / prof.bytesPerToken > prof.maxTokens -> H3_LONG_BUDGET
            else -> H3_BUDGET
        }
        // ⭐ Wan 2.2 A14B: 8.6 GB an expert, held by no phone, so every clip streams ([WanVideoNode.WanProfile.alwaysStream]).
        // ⭐ Below v79 one FastRPC session maps ~3.1 GB, so the 14B streams there at 2.75 like everything else (the S25
        // forced to v75, 480x832 1 s, `docs/DEVICES.md` §3e).
        prof.alwaysStream -> if (arch in 1..78) "2.75" else if (pinned - prof.ditBytes > A14B_SMALL_COMPUTE) A14B_BIG_BUDGET else A14B_BUDGET
        // ⭐ v73 (the 8 Gen 2, 7+ Gen 3 and 8s chips): 2.0, what a real 8 Gen 2 maps ([V73_MAP_SHORTFALL_GIB]) and what every v73 clip was measured at.
        arch in 1 until 75 -> "2.0"
        arch in 1..78 -> "2.75"
        stream -> if (pinned - prof.ditBytes + BLOCK_BYTES <= STREAM_FLOOR) "2.75" else "4"
        // ⭐ Compute that one NPU session cannot map streams on EVERY phone (Saved #7101, a 16 GB 8 Elite, 1.6.216):
        // 704x1280 5 s holds 3.4 GB of compute, over the ~3.1 GB a batch maps (`vmem 3311845376`), and resident it
        // aborted at the first DiT graph (`dspqueue_read failed`) where its 2 s clips rendered.
        pinned - prof.ditBytes > RESIDENT_COMPUTE_MAX -> "4"
        ramBytes in 1 until Prefs.LOWRAM_BELOW_BYTES -> "4".takeIf { pinned > BUDGET_FROM }
        else -> null
    }

    /**
     * ⭐⭐ A Wan 2.2 5B clip that [videoBudget] would hold whole, streamed when too little memory is free at launch: 12 GB phones ended such
     * clips at 1.7 to 1.9 GB free, 1.44 at the worst. Up to the last step a clip took its [Clip.pinnedBytes] plus 733 MB
     * (832x480, 25 frames) and 410 MB (121 frames) on the S25 (`docs/VIDEO-GGML.md` §4); the decode takes less, the DiT is gone by then ([releasesDit]).
     * ⭐ Streamed, the same clip to the bit (S25, INT8, 832x480, 121 frames, one run each, 2026-12-29): 125 s against 120, and 3,865 MB free at the
     * lowest against 3,040. ⚠ In 16-bit on an older engine it was 196 s of steps against 152, so the floor is [WAN_FLOOR], not [FLOOR].
     * ⚠ Not the 1.3B: 1.4 GB of weights, which the smallest budget would hold whole anyway. Not below v79 or the 14B: always a key budget.
     */
    private fun wanFootprint(req: Request, device: Device): Footprint? {
        val clip = req.clip ?: return null
        if (device.availBytes <= 0L) return null  // not read: whole, as before
        if (device.belowV79 || clip.profile.alwaysStream || clip.profile.sound || clip.profile.ditBytes < RELEASE_FROM) return null
        val streamed = videoBudget(clip.pinnedBytes, device.ramBytes, device.knownArch, stream = true, clip.profile) ?: return null
        return Footprint(clip.pinnedBytes + WAN_BESIDE, listOf(streamed to 0L), WAN_FLOOR)
    }

    /** ⭐ What a whole Wan clip takes over its weights and compute: 733 MB, the larger of the two measured. */
    private const val WAN_BESIDE = 733L shl 20

    /** ⚠ What a whole Wan clip must leave free: [KREA12_FLOOR]'s 1.5 GB. At [FLOOR] a 5 s clip would stream below 7.4 GB free, most of a 12 GB phone's days. */
    internal const val WAN_FLOOR = 1_500_000_000L

    private const val H3_BUDGET = "4.5"

    /** ⚠ H3's budget past [WanVideoNode.WanProfile.maxTokens]: only the 10.1 s clip at 384² or smaller (v79+) gets there. */
    internal const val H3_LONG_BUDGET = "5.25"

    private const val STREAM_FLOOR = 2_816L shl 20

    /** ⚠ The most compute a clip may hold resident: under the ~3.1 GB one NPU batch maps, with room for the rest. */
    private const val RESIDENT_COMPUTE_MAX = 2_816L shl 20

    private const val BUDGET_FROM = 4_608L shl 20

    /** ⚠ One streamed Wan block's weights, over its compute ([videoBudget]'s stream switch). */
    private const val BLOCK_BYTES = 300L shl 20

    /**
     * ⚠ The 14B's budget (GiB): one block's chunked compute plus its weights must fit, the weights stream. 832x480 5 s
     * needs 4.19 GB with the engine's own reserve (S25, `dit/046`), over 4 GiB, so long clips get 4.5 ([A14B_BIG_BUDGET])
     * from [A14B_SMALL_COMPUTE] of compute (~20k tokens; 832x480 2 s is 14k and ran at 4).
     */
    private const val A14B_BUDGET = "4"
    private const val A14B_BIG_BUDGET = "4.5"
    private const val A14B_SMALL_COMPUTE = 1_400L shl 20

    // ───────────────────────────── free RAM ─────────────────────────────

    /**
     * ⭐⭐ Step 2 of the 2026-11-30 budget audit (`docs/DIT-BUDGET-AUDIT.md` §6): ONE free-RAM rule on every RAM class. A
     * model's MEASURED RAM costs ([Footprint]: whole, and at each budget it may stream under) against what is free at launch,
     * less one [FLOOR] kept free. Before it, each family had its own `if` with its own floor (1.5, 2.0, 2.2 GB) and a RAM
     * class gate, so Ideogram 4, Z-Image and NitroFusion ran whole and unbudgeted on 16 GB phones whatever was free (audit
     * §4 item 6), and an import too big to hold ran whole there too.
     * ⚠ A new family adds a [footprint] branch from a MEASUREMENT (whole cost, a budget's cost), never a threshold.
     */
    data class Footprint(
        /** RAM a whole run takes, bytes; null = never whole (no phone holds it). */
        val whole: Long?,
        /** Budgets it may stream under, largest first, each with the RAM it costs there (the last one is the fallback). */
        val rungs: List<Pair<String, Long>>,
        /** What must stay free after it: [FLOOR], or a measured exception. */
        val floor: Long = FLOOR,
    )

    /** ⭐ Whole when [Footprint.whole] plus the floor is free; else the largest rung that fits; else the last rung. */
    fun freeRamBudget(fp: Footprint, availBytes: Long): String? {
        if (fp.whole != null && availBytes >= fp.whole + fp.floor) return null
        return fp.rungs.firstOrNull { (_, cost) -> availBytes >= cost + fp.floor }?.first ?: fp.rungs.last().first
    }

    /**
     * ⭐ What [req] costs in RAM, or null when no rule applies (the model runs whole, as every family without a measurement
     * always has). Families first (an import of a measured family is that family), then imports by their size.
     */
    fun footprint(req: Request, device: Device): Footprint? {
        val spec = req.spec ?: return null
        // ⭐ First, whatever the RAM reading: a GPU route with a measured footprint ([gpuFootprint]; Klein 9B streams always).
        if (req.gpu) gpuFootprint(req)?.let { return it }
        if (device.ramBytes <= 0) return null
        val big = device.ramBytes >= Prefs.LOWRAM_BELOW_BYTES
        return when (spec.family) {
            // ⭐ MiniMax H3 Image: an 11.6 GB DiT, held by no phone, streams on every one ([H3_IMAGE_BUDGET]).
            Family.H3IMAGE -> Footprint(null, listOf(H3_IMAGE_BUDGET to 0L))
            // ⭐ Anima with a character reference ([snapRefFootprint]); plain Anima keeps the rule it always had, the import one below.
            Family.ANIMA_DIT -> if (req.control) controlFootprint(req) else if (req.nets != 0) netsFootprint(req) else if (req.snapRef > 0) snapRefFootprint(req) else importFootprint(spec, req.ditBytes)
            // ⭐ A Wan 2.2 5B clip, held whole only where that leaves [WAN_FLOOR] free ([wanFootprint]).
            Family.WAN -> wanFootprint(req, device)
            Family.FIBO2 -> Footprint(FIBO_WHOLE + importExtra(req), listOf("4" to 0L))
            Family.FLUX1 -> Footprint(FLUX1_WHOLE + importExtra(req), listOf("4" to 0L))
            // ⚠ Krea 2 keeps its two measured whole costs and the 12 GB tester's 1.5 GB floor ([KREA_WHOLE]).
            // ⚠⚠ GitHub #206: an import's own size counts. It passed 0, so a 14.6 GB INT8 Krea 2 import was taken for the
            // built-in's 6.8 GB, loaded whole from 10.7 GB free on a 16 GB phone, and Android killed the app.
            Family.KREA2 -> kreaFootprint(big, req.ditBytes)
            // ⭐ The Krea edits: the same DiT and their LoRA. ⚠ By the catalogue's sizes: the DiT mostly lies in Krea 2 Turbo's folder.
            // ⭐ Below the 16 GB class their own parts ([KREA_EDIT]), for the runs that fit them ([smallParts]). ⚠ Else, and on a 16 GB phone, where no edit was
            // measured, Krea 2's rule.
            Family.KREA2_EDIT -> if (!big && req.smallParts) KREA_EDIT else kreaFootprint(big, spec.files.filter { it.name.startsWith("dit.") || it.name == spec.ownLora }.sumOf { it.bytes })
            // ⭐ Krea-sized: Krea's footprint, scaled up by the DiT's size, never down (NitroFusion's Q8 is 7.2 GB).
            // ⚠ Both Ideograms with a rung below 4 GiB, for their encoder ([IDEOGRAM12_4_COST]).
            Family.IDEOGRAM, Family.IDEOGRAM46, Family.ZIMAGE ->
                if (req.gpuWhole) null
                else kreaFootprint(big, req.ditBytes.takeIf { it > 0 } ?: catalogueDitBytes(spec)).let {
                    if (spec.family == Family.ZIMAGE) it else it.copy(rungs = it.rungs.filter { r -> r.first != "4" } + listOf("4" to (if (big) IDEOGRAM_4_COST else IDEOGRAM12_4_COST), "2.75" to 0L))
                }
            // ⭐ Klein 4B (GitHub #170): measured whole, it took a 12 GB Fold from 5.4 GB free to 534 MB at 1024² and lmkd
            // closed the app. An edit follows it too, under its own 4 GiB at most ([kleinEditBudget]; Klein 9B's keeps that, [launch]).
            // ⚠⚠ TG-030 (a 16 GB 8 Elite Gen 5, 1.6.389): everything the Klein rules do not cover (an import bigger than our 9B)
            // falls through to the import rule, as every FLUX.2 run did up to 1.6.364. Without it a 9.98 GB Klein 9B Q8_0
            // import edited whole from 10.3 GB free and Android killed it loading the DiT (every version since 1.6.365).
            Family.FLUX2 -> (if (req.gpuWhole) null else kleinFootprint(req, spec, big)) ?: importFootprint(spec, req.ditBytes)
            else -> importFootprint(spec, req.ditBytes)
        }
    }

    /** ⚠ What an import's DiT holds over the largest built-in of its family, whose whole cost was measured; 0 for a built-in. */
    private fun importExtra(req: Request): Long {
        val spec = req.spec?.takeIf { it.isCustom } ?: return 0L
        return (req.ditBytes - builtInDitBytes(spec.family)).coerceAtLeast(0L)
    }

    /**
     * ⚠ Krea 2's footprint: whole costs [KREA_WHOLE] on a 12 GB phone and [KREA16_WHOLE] on a 16 GB one, measured on two
     * phones and within 4 % since the S25 was measured whole (2026-12-19). [ditBytes] over Krea's own scales the whole cost
     * up. The 5 GiB rung costs [KREA_5_COST], on a 12 GB phone [KREA12_5_COST].
     */
    private fun kreaFootprint(big: Boolean, ditBytes: Long): Footprint {
        val base = if (big) KREA16_WHOLE else KREA_WHOLE
        val kreaDit = KREA_DIT_BYTES
        val whole = if (kreaDit > 0 && ditBytes > kreaDit) (base.toDouble() * ditBytes / kreaDit).toLong() else base
        return Footprint(whole, listOf("5" to (if (big) KREA_5_COST else KREA12_5_COST), "4" to 0L), if (big) FLOOR else KREA12_FLOOR)
    }

    /** ⚠ Krea 2 below the 16 GB class only: what a 12 GB tester's phone kept free and still finished (1.6.177). */
    private const val KREA12_FLOOR = 1_500_000_000L

    /**
     * ⭐⭐ The Krea edits below the 16 GB class: 2.75 GiB, whatever is free. S25, 2027-01-01, 768x768, 8 steps, one photo, the same Identity edit twice: 4 GiB
     * 137 s, 2.75 GiB 138 s, the same picture byte for byte. Most blocks are read again in every step either way (21 and 26 of 28), so more room buys nothing.
     * ⚠ Not lower: with a photo the first block alone needs 2,133 MB, and 2 GiB failed.
     * ⭐ What it holds, read from the process every second (General, 768x768): 2.90 GB on the NPU and 0.75 of its own, 3.56 at most together, and free memory
     * fell by 3.50. ⚠ Free memory alone says less: runs with the same buffers lost 2.8 and 4.5 GB of it, the phone's own share. [KREA_EDIT_COST] is the 3.5.
     * ⭐ Without a photo up to 1024x1024 as well: at 768x768 the same bytes as at 4 GiB, 57 s and 63; 1024x1024 is reckoned, with fewer tokens than that edit.
     * ⚠ Larger ones keep Krea 2's 4 GiB: 2.75 is reckoned to end near 2 MP, and up to 2048x2048 is offered.
     */
    private const val KREA_EDIT_COST = 3_500_000_000L
    private val KREA_EDIT = Footprint(null, listOf("2.75" to KREA_EDIT_COST), KREA12_FLOOR)

    /**
     * ⭐ …and an edit over 768x768, on a 16 GB phone too: 4 GiB, never 5 or whole, whose costs were measured without a photo. In the launch KEY, as Klein's ([kleinEditBudget]): a large picture from text looks the same to the
     * launch, and keeps Krea 2's rule.
     * S25, 2027-01-02, General at 1024x1024, 8 steps, one photo, outside the app: 237 s, a clean picture; 4.30 GB on the NPU and 0.72 of its own at their highest, 4.81
     * at most together, and free memory fell by 4.62, 6.49 GB to 1.87. The Identity edit the same day:
     * 238 s, 4.32 and 0.72, 4.71 together, 4.64 less free (6.72 to 2.08). ⚠ One run each: [KREA_EDIT_LARGE_COST] is the largest of these numbers.
     */
    private fun kreaEditBudget(req: Request, device: Device): String? =
        KREA_EDIT_BUDGET.takeIf {
            req.spec?.id in ModelCatalog.KREA_LARGE_EDITS && req.pictures > 0 && !req.gpu && !device.belowV79 && device.ramBytes > 0 &&
                req.width.toLong() * req.height > KREA_EDIT_PIXELS
        }

    private const val KREA_EDIT_BUDGET = "4"
    private const val KREA_EDIT_LARGE_COST = 4_800_000_000L

    /**
     * ⭐⭐ Krea 2 over [KREA_LARGE_PIXELS], image to image too (the photo is only its start): 4.25 GiB in place of 4. At 2048x2048, which is offered, the first block asked for 4,104 MB of 4,096 and
     * the engine refused after 2.5 s (S25, 2027-01-01). In the launch KEY, for only that knows the picture's size. ⚠ A phone short of it stays at 4 and the
     * person reads which size fits ([ModelCatalog.largestMeasured]).
     * ⚠ Never 5 GiB or whole, whatever is free: those costs were measured at 1024x1024, and here the work memory alone is near 4 GB, so the whole model would take
     * about 11 GB where the rule counts 7.4. Most of the 63 s a step is computing, so reading the blocks again costs little.
     */
    private fun kreaLargeBudget(req: Request, device: Device): String? =
        KREA_LARGE_BUDGET.takeIf { req.family in KREA_LARGE_FAMILIES && !device.belowV79 && !req.gpu && (req.family == Family.KREA2 || req.pictures == 0) && req.width.toLong() * req.height > KREA_LARGE_PIXELS }

    /**
     * ⚠ Pure: what such a launch gets; 4 where free memory is short or unread. ⚠ An import clearly bigger than ours (GitHub #206: 14.6 GB in INT8) has blocks that
     * do not fit 4.25 either, reckoned 4,385 MB: it keeps the free RAM rule's [freeRam], but not whole.
     */
    private fun kreaLargeAt(req: Request, availBytes: Long, freeRam: String?): String =
        if (req.ditBytes > KREA_DIT_BYTES + KREA_LARGE_SPARE) freeRam ?: "5" else if (availBytes >= KREA_LARGE_NEED) KREA_LARGE_BUDGET else "4"

    /** ⚠ Pure: the engine was started at 4 for want of memory, and now there is enough for the 4.25 its key asks for: another start, or every Run would be refused like the first. */
    fun kreaLargeStale(keyBudget: String?, launched: String?, availBytes: Long): Boolean =
        keyBudget == KREA_LARGE_BUDGET && launched == "4" && availBytes >= KREA_LARGE_NEED

    /** ⭐ The free memory to wait for before such a launch decides ([settledFree]); null for every other. The engine just stopped gives its own back over seconds. */
    fun kreaLargeNeed(keyBudget: String?, req: Request): Long? =
        KREA_LARGE_NEED.takeIf { keyBudget == KREA_LARGE_BUDGET && req.family in KREA_LARGE_FAMILIES && !req.gpu }

    const val KREA_LARGE_BUDGET = "4.25"
    private const val KREA_LARGE_SPARE = 1_000_000_000L
    private const val KREA_LARGE_PIXELS = 1792L * 1792
    private val KREA_LARGE_FAMILIES = setOf(Family.KREA2, Family.KREA2_EDIT)

    /** ⭐ 2048x2048, 8 steps, S25, 2027-01-01: 4.56 GB on the NPU and 0.54 of its own, 4.96 at most together; free memory fell by 5.03, 7.04 GB to 2.01. 523 s, a clean picture. */
    private const val KREA_LARGE_COST = 5_000_000_000L
    const val KREA_LARGE_NEED = KREA_LARGE_COST + KREA12_FLOOR

    private val KREA_DIT_BYTES: Long by lazy { builtInDitBytes(Family.KREA2) }

    /**
     * ⭐ Klein 4B's text to image, whole: ~5.13 GB plus ~0.66 GB a megapixel. Measured in the app on the S25 (12 GB, 1024², 2026-12-19) with
     * its encoder released (`te=disk`, [ModelSpec.lowram]): 7.90 GB free to 2.08. The 4.58 before it (2026-12-09) was too low. Below that plus [FLOOR] it streams at 2.75 GiB with `all=disk`.
     * Klein 9B has its own, [KLEIN9]. Null for an unknown size and for a DiT bigger than the built-in 9B's: an import, by its size ([importFootprint]).
     */
    private fun kleinFootprint(req: Request, spec: ModelSpec, big: Boolean): Footprint? {
        val dit = req.ditBytes.takeIf { it > 0 } ?: catalogueDitBytes(spec)
        if (dit in KLEIN4_DIT_MAX..builtInDitBytes(Family.FLUX2)) return if (big) KLEIN9_16 else if (req.smallParts) KLEIN9_SMALL else KLEIN9
        if (dit !in 1 until KLEIN4_DIT_MAX || req.width <= 0 || req.height <= 0) return null
        val mp = req.width.toLong() * req.height / 1_000_000.0
        return Footprint((KLEIN4_BASE + KLEIN4_PER_MP * mp).toLong(), listOf("2.75" to 0L))
    }

    /**
     * ⭐⭐ Klein 9B's text to image on the NPU. It had no entry here, so it was held whole at ANY free memory: on the S25 (12 GB, 1024², 1.6.501, 2027-01-01)
     * 7.24 GB free fell to 0.97 at the first step and 5.36 to 1.40 while loading; both were stopped by hand.
     * In parts, same day, one picture each, the same bytes (engine next18): 4 GiB took 4.12 GB, 30.6 s; 2.75 took 3.57, 33.6 s; 2 took 2.61, 32.5 s;
     * 1.5 took 2.09, 32.6 s. The counts hold the text encoder, which keeps its layers until the budget is full, so a smaller budget lowers it too. No LoRA.
     * ⚠ An edit reaches this as well ([BackendProcess.launchRequest] has no pictures): above 512x512 on a phone below the 16 GB class it keeps its 4 GiB ([launch]),
     * since with a reference one block alone needed 2,344 MB at 960x1024 (GitHub #35). ⭐ Up to 768x1024 with one picture it may go to 2.75 ([smallParts]): clean, 48.9 s, 3.22 GB taken.
     * ⚠ The whole cost is RECKONED, not measured: 6.3 GB is only what it had taken when it was stopped, so the DiT plus what Klein 4B took over its own (1.7 GB).
     * ⚠ An import of the same file is the same run. S#7755 failed in parts (1.6.276, 2026-11-04) because that app gave an import the budget without
     * `all=disk`: every block stayed loaded until the budget was full (segment 16 at 4 GiB, 25 at 5: 1,024 MB over nine blocks of 117). [launch] sets both since 1.6.361.
     */
    private val KLEIN9 = Footprint(7_300_000_000L, listOf("4" to 4_120_000_000L, "2.75" to 3_570_000_000L))

    /**
     * ⭐ On a 16 GB phone 4 GiB is the one step: an edit there has no budget in its key ([kleinEditBudget]), so its launch looks like text to image's, and an edit
     * of any size keeps the 4 GiB it has on a 12 GB phone. ⚠ Nothing of this was run on a 16 GB phone.
     */
    private val KLEIN9_16 = KLEIN9.copy(rungs = KLEIN9.rungs.take(1))

    /** What a run takes in the smallest parts there are, 1.5 GiB: [KLEIN9]. */
    private const val KLEIN9_LEAST = 2_090_000_000L

    /** ⭐ …and for text to image up to 1024x1024 two smaller steps. ⚠ 2.75 is not among them: it took 1 GB more than 2 and was no faster ([KLEIN9]). */
    private val KLEIN9_SMALL = KLEIN9.copy(rungs = listOf(KLEIN9.rungs.first(), "2" to 2_610_000_000L, "1.5" to KLEIN9_LEAST))

    private val KLEIN9_ALL: List<Footprint?> = listOf(KLEIN9, KLEIN9_16, KLEIN9_SMALL)

    /**
     * ⭐ Whether [req], as the NODE asks it, may go below what Klein 9B's other runs get, no further than was measured: text to image up to 1024x1024
     * ([KLEIN9_SMALL]), and an edit of one picture up to 768x1024, to 2.75 under its 4 GiB ([launch]). ⚠ The engine brings the picture it reads to the
     * canvas's area, so the canvas counts for both. ⚠ It is part of the launch key, so any other run starts the engine again and never runs in parts too
     * small for it. Not on a 16 GB phone: there text to image and a small edit go on sharing one launch. ⭐ The Krea edits too ([KREA_EDIT]): with a photo
     * up to 768x768, without one up to 1024x1024, and those two share one launch.
     */
    fun smallParts(req: Request, device: Device): Boolean {
        val spec = req.spec ?: return false
        if (!(spec.family == Family.FLUX2 && spec.ownDitParts || spec.family == Family.KREA2_EDIT)) return false
        if (req.gpu || device.belowV79 || device.ramBytes !in 1 until Prefs.LOWRAM_BELOW_BYTES) return false
        if (req.width <= 0 || req.height <= 0) return false
        val pixels = req.width.toLong() * req.height
        if (spec.family == Family.KREA2_EDIT) return pixels <= if (req.pictures == 0) SMALL_PARTS_PIXELS else KREA_EDIT_PIXELS
        // ⚠ An edit without a key budget (up to 512x512) stays out: its launch could not tell it from text to image.
        return if (req.pictures == 0) pixels <= SMALL_PARTS_PIXELS
        else req.pictures == 1 && pixels <= SMALL_EDIT_PIXELS && kleinEditBudget(spec.family, 1, req.width, req.height, device.ramBytes, device.arch) != null
    }

    private const val SMALL_PARTS_PIXELS = 1024L * 1024
    private const val SMALL_EDIT_PIXELS = 768L * 1024

    /** ⭐ A Krea edit as measured in the small parts ([KREA_EDIT]); a larger one has its own budget ([kreaEditBudget]). */
    const val KREA_EDIT_PIXELS = 768L * 768

    /**
     * ⭐ What the NPU launch of Klein 9B, or of a Krea edit ([KREA_EDIT]), takes at the very least, for the sentence that stops one Android would close in the middle
     * ([com.abrah.nightmare.music.MusicModel.ramRefusal], with [LEAST_FLOOR]); null for every other launch. ⚠ One number for all its runs, the smallest measured:
     * a larger picture or an edit takes more, but what it takes short of memory is not measured, so it is not refused for that.
     * ⭐ A Krea edit over 768x768 has its own number: [keyBudget] tells it from a large picture out of text ([kreaEditBudget]).
     */
    fun leastNeeded(req: Request, device: Device, keyBudget: String? = null): Long? =
        if (!device.known || device.belowV79 || req.gpu) null
        else if (req.family == Family.KREA2_EDIT && keyBudget == KREA_EDIT_BUDGET && !req.smallParts) KREA_EDIT_LARGE_COST
        else footprint(req, device).let { if (it == null) null else if (it in KLEIN9_ALL) KLEIN9_LEAST else if (it === KREA_EDIT) KREA_EDIT_COST else null }

    /** ⚠ A choice, not a measurement, and YuE2's too ([com.abrah.nightmare.music.MusicModel.YUE_FLOOR]): Android closed the app at 0.53 GB free, 0.86 went well. */
    const val LEAST_FLOOR = 1_000_000_000L

    /**
     * ⭐ The free memory to decide by when a launch needs [total]: [first] when that is enough or unread, else read again every 0.5 s for up to 5 s, as the
     * music models do ([com.abrah.nightmare.music.MusicNode]): a picture model just stopped gives its memory back over a few seconds.
     * ⚠ [sleep] blocks on purpose: the launch holds a lock that only the thread that took it may give back, and a delay() can resume on another.
     */
    fun settledFree(
        total: Long, first: Long, read: () -> Long, cancelled: () -> Boolean = { false }, sleep: () -> Unit = { Thread.sleep(500) },
    ): Long {
        var free = first
        for (i in 0 until 10) {
            if (free <= 0L || free >= total || cancelled()) break
            sleep()
            free = read()
        }
        return free
    }

    /**
     * ⭐ Anima with a character reference ([SnapRef]), whole: ~4.1 GB plus ~0.5 GB a megapixel, the most it took. Measured in the app on the S25 (12 GB,
     * 2026-12-20, engine `snapref190`, two runs each from a stopped backend): 3.93 and 4.34 GB at 512x768, 4.39 and 3.78 at 1024x1024, against
     * 2.6 to 3.8 for plain Anima. A run that started lower went under 2 GB free, so below the cost plus [FLOOR] it streams at [SNAPREF_BUDGET].
     * Streamed, the same pictures byte for byte: 21.5 s against 18.8 and 47 against 44, at most 2.6 GB taken, 2.6 GB free at the lowest from 5.2.
     * ⚠ Two characters: one more picture's K and V (352 MB) and the two branches (220 MB) on top, [SNAPREF_SECOND]. In the app on the S25 (2026-12-22, engine `duo192`): 4.72 GB
     * whole at 512x768 against 4.30 for one that day, 2.7 streamed, one picture byte for byte. ⚠ 1024x1024 with two was stopped by heat, not measured.
     * ⚠ A style adds its branch (162 MB, reckoned from the file), a strength its attention mask, held twice (`dit/193`, reckoned: 2 bytes for each of
     * the picture's tokens times each it reads, 92 MB at 1024x1024).
     */
    private fun snapRefFootprint(req: Request): Footprint {
        val mp = req.width.toLong() * req.height / 1_000_000.0
        val tokens = req.width / 16.0 * (req.height / 16.0)
        val mask = if (req.snapRefWeighed) 2 * 2 * tokens * (tokens + SNAPREF_TOKENS * req.snapRef) else 0.0
        return Footprint(
            (SNAPREF_BASE + SNAPREF_PER_MP * mp + (if (req.snapRef > 1) SNAPREF_SECOND else 0.0) + (if (req.snapRefStyle) SNAPREF_STYLE else 0.0) + mask).toLong(),
            listOf(SNAPREF_BUDGET to 0L),
        )
    }

    /**
     * ⭐ Anima with its ControlNet ([AnimaControl]), whole: 4.5 and 5.0 GB at 1152x896 against 3.7 and 4.3 without (S25, 12 GB, 2026-12-27, the engine's own
     * tool, two pictures each). ⚠ Streamed below that, as a character reference is; that way was not measured.
     */
    private fun controlFootprint(req: Request): Footprint {
        val alone = (CONTROL_BASE + SNAPREF_PER_MP * req.width.toLong() * req.height / 1_000_000.0).toLong()
        // ⚠ Beside a character: the larger of the two, plus the control's weights. Not measured whole; at budget 2 it drew one
        // in 56 s with 4.4 GB still free (S25, 1024x1024, 2026-12-27, `engine-host-1227`).
        val whole = if (req.snapRef > 0) maxOf(alone, snapRefFootprint(req).whole ?: 0L) + CONTROL_WEIGHTS else alone
        return Footprint(whole, listOf(SNAPREF_BUDGET to 0L))
    }

    /**
     * ⭐ Anima with its small nets ([AnimaNets]), whole: 3.9 and 4.5 GB with the inpainting model at 832x1216 and 1216x832 against 4.3 without, so
     * they add no more than their file (S25, 12 GB, 2026-12-30, the engine's own tool: two runs with, one without; started at 6.0 GB free it left 2.1).
     * In pieces 2.1 to 2.4 GB, the same pictures, 1 to 7 s slower. ⚠ One size measured: never whole under 4.5 GB, and the rest per megapixel is [SNAPREF_PER_MP].
     */
    private fun netsFootprint(req: Request): Footprint {
        val file = if (req.nets == AnimaNets.POSE) NETS_POSE else if (req.nets == AnimaNets.SCENE) NETS_SCENE else NETS_BOTH
        val alone = maxOf(NETS_LEAST, (NETS_BASE + SNAPREF_PER_MP * req.width.toLong() * req.height / 1_000_000.0).toLong() + file)
        val whole = if (req.snapRef > 0) maxOf(alone, (snapRefFootprint(req).whole ?: 0L) + file) else alone
        return Footprint(whole, listOf(SNAPREF_BUDGET to 0L))
    }

    private const val NETS_LEAST = 4_500_000_000L
    private const val NETS_BASE = 3_950_000_000.0
    private const val NETS_SCENE = 84_085_832L
    private const val NETS_POSE = 66_996_472L
    private const val NETS_BOTH = 142_156_496L

    private const val CONTROL_BASE = 4_500_000_000.0
    private const val CONTROL_WEIGHTS = 595_906_144L

    private const val SNAPREF_BASE = 4_100_000_000.0
    private const val SNAPREF_PER_MP = 500_000_000.0
    private const val SNAPREF_SECOND = 600_000_000.0
    private const val SNAPREF_STYLE = 162_000_000.0
    /** A 512x768 picture's, the size the engine reads one at. */
    private const val SNAPREF_TOKENS = 1536.0
    private const val SNAPREF_BUDGET = "2"

    /**
     * ⭐⭐ GitHub #105: a FLUX.2 DiT too big for the Adreno whole (Klein 9B, 5.6 GB) on the GPU route always streams at 2.75
     * GiB with `all=disk`. ⚠ Whole it never finishes: on the S25 (12 GB, 2026-12-13, 512x768) every one of its 34 segments
     * stayed on the GPU, kgsl grew 0.7 to 6.4 GB in step 1, free RAM 5.5 to 1.1 GB, lmkd reclaimed ~14 apps, then the app.
     */
    fun gpuStreams(req: Request): Boolean {
        val spec = req.spec ?: return false
        return req.gpu && spec.family == Family.FLUX2 && (req.ditBytes.takeIf { it > 0 } ?: catalogueDitBytes(spec)) >= KLEIN4_DIT_MAX
    }

    /**
     * ⭐ Klein 9B streamed on the GPU (S25, 2026-12-13, 512x768 4 steps, 299 s, `docs/GPU-ROUTES.md` §8): 7.14 GB free at
     * launch, lowest 3.25 in the text encoder and 2.68 in the DiT (kgsl peak 3.53 GB), so it costs ~4.5 GB over [FLOOR].
     */
    private val KLEIN9_GPU = Footprint(null, listOf("2.75" to 4_500_000_000L))

    /**
     * ⭐⭐ GitHub #105: whether a GPU-route launch has the room its footprint needs (any rung's cost + the floor free now).
     * True for every launch without such a footprint (Klein 4B, Z-Image: unchanged). False: the launch takes the NPU
     * route instead, as before (BackendProcess). ⚠ Not a budget rung: [freeRamBudget] falls back to its last rung even
     * when nothing fits, and the GPU's memory is charged to the app, so short of room it would be killed (run 1 above).
     */
    fun gpuRouteFits(req: Request, device: Device): Boolean {
        if (!req.gpu) return true
        val need = gpuNeed(req) ?: return true
        return device.availBytes >= need
    }

    /**
     * ⭐ The GPU route's footprint for [req], or null when none is measured (the route is then not gated, as Klein 4B and
     * Z-Image always were). Klein 9B's ([gpuStreams]), else [GPU_FOOTPRINTS] by family: a family joins
     * [DitRoute.GPU_FAMILIES] with its measurement here (time, lowest free RAM, kgsl peak on the S25, `docs/GPU-ROUTES.md` §8).
     */
    fun gpuFootprint(req: Request): Footprint? {
        val spec = req.spec ?: return null
        if (gpuStreams(req)) return KLEIN9_GPU
        return GPU_FOOTPRINTS[spec.family]
    }

    /** ⭐ The free RAM a GPU launch needs now: the cheapest way it runs (whole or a rung) plus its floor; null = no gate. */
    fun gpuNeed(req: Request): Long? {
        val fp = gpuFootprint(req) ?: return null
        return (listOfNotNull(fp.whole) + fp.rungs.map { it.second }).minOrNull()?.let { it + fp.floor }
    }

    /** ⚠ Measured GPU-route footprints by family (none yet beyond Klein 9B's [KLEIN9_GPU]). */
    private val GPU_FOOTPRINTS: Map<Family, Footprint> = emptyMap()

    private const val KLEIN4_BASE = 5_130_000_000.0
    private const val KLEIN4_PER_MP = 660_000_000.0
    /** ⚠ Klein 4B's DiT is ~4.1 GB in every build; Klein 9B's 5.6. */
    private const val KLEIN4_DIT_MAX = 5_000_000_000L

    /** ⚠ The largest DiT file [spec] downloads in any build, or 0. */
    fun catalogueDitBytes(spec: ModelSpec): Long =
        (spec.files + spec.builds.flatMap { it.files }).filter { it.name.startsWith("dit.") }.maxOfOrNull { it.bytes } ?: 0L

    /**
     * ⭐ What stays free after a DiT launch: 2 GB, the floor the user set for Fibo and Krea on 16 GB phones (2026-11-04),
     * which FLUX.1 and the import rule also kept (its 2.2 GB headroom was this plus [IMPORT_OVERHEAD]).
     */
    const val FLOOR = 2_000_000_000L


    /**
     * ⭐⭐ Krea 2 below the 16 GB class: its budget from what is FREE at launch ([availBytes]), not from
     * the phone's size. Whole when it fits; else 5 or 4 GiB, so its 6.5 GB DiT streams in segments.
     * ⚠⚠ 1.6.160 gave every phone under 16 GB 4 GiB, fitted to the 12 GB S25 (reaped loading it whole),
     * and a phone that ran it whole went from 3-4 min to 8 (a tester, 2026-10-16; the user: "we didnt
     * want that slow down on phones it already worked").
     * Measured on the S25 2026-10-17: at 4 GiB, 5.36 GB free at launch fell to 1.82 at the worst (3.54
     * used). ⚠ Whole was then ADDED UP (5.8 GB) and wrong: measured 7.7 on 2026-12-19, 5 GiB 5.4. With a 1.5 GB floor:
     * whole from 9.2 GB free, 5 from 6.9 ([KREA_WHOLE], [KREA12_5_COST]). Null on unknown RAM; a 16 GB phone has its own cost ([KREA16_WHOLE]).
     * ⭐ Ideogram 4 too: its DiT and TurboTime LoRA are 6.2 GB on the NPU, Krea's size. ⚠ Unbudgeted on the S25
     * (2026-10-18, 6.0 GB free) the engine mapped all 6,192 MB as one segment and lmkd reclaimed the APP mid-step
     * ("min watermark is breached and swap is low"); sd-cli at 2.5 GiB rendered. Krea's thresholds, unmeasured whole.
     * ⭐ Z-Image Turbo too: its fp8 DiT is 5.9 GB, Krea's size, and unbudgeted lmkd reclaimed the app at 1024²: on a
     * 12 GB realme (8 Elite, 4.6 GB free, lowest 802 MB 24 s in; a tester, Saved #7193) and twice on the S25 at step
     * 6-7 (`docs/ENGINE-PERF.md` §2e). Measured 2026-12-19 (S25, 1024², 8 steps): whole took 6 to 6.7 GB and left 0.82 to 1.51;
     * 4 GiB 80 s and 2.69 GB left, whole about 77 s, from a cool phone, so the shared rule costs it nothing. Krea was, whole, on 2026-12-19 ([KREA_WHOLE]). Krea's thresholds.
     * ⭐ Fibo 2.0 Edit too: its DiT is 6.59 GB (2.6 of it BF16), launched as `krea2`. Unbudgeted on the S25 (2026-10-27,
     * 1.6.249 dev) the engine mapped all 6,290 MB as one segment and lmkd reclaimed the app before the first step; sd-cli
     * at 2.5 GiB `all=disk` edits in 72 s at 512². Krea's thresholds, unmeasured whole.
     * ⭐⭐ Fibo on EVERY RAM class since 1.6.258 ([FIBO_WHOLE]): a 16 GB phone ran it whole and went from 7.0 GB free
     * to 0.9 (0.5 on text to image), lagging (a tester, Saved #7440/#7445). Measured on the S25 2026-10-29, the edit at
     * 896x1600, 4 steps: 5 GiB 251 s, 7.07 GB free falling to 1.6-2.0 (low 1.35); 4 GiB 251 s, 6.84 to 2.1-2.4 (low
     * 1.99): the same time, so 4. Whole costs ~6.1 GB (the tester's), so it runs whole only with 2 GB left after.
     * ⚠ [gpuWhole]: Z-Image on the GPU route never streams ([BackendProcess.gpuWhole]).
     */
    // ⚠ Since step 2 the free-RAM rule ([footprint]) for the built-in families, on every RAM class; kept for its tests.
    fun kreaBudget(spec: ModelSpec?, ramBytes: Long, availBytes: Long, gpuWhole: Boolean): String? {
        if (spec == null || spec.family !in KREA_RULE_FAMILIES) return null
        val req = Request(spec, gpuWhole = gpuWhole)
        val dev = Device(ModelCatalog.DIT_MIN_ARCH, true, ramBytes, availBytes)
        return footprint(req, dev)?.let { freeRamBudget(it, availBytes) }
    }

    private val KREA_RULE_FAMILIES = setOf(Family.KREA2, Family.KREA2_EDIT, Family.IDEOGRAM, Family.IDEOGRAM46, Family.ZIMAGE, Family.FIBO2, Family.FLUX1, Family.H3IMAGE)

    /**
     * ⚠ Pure: a family the BACKEND does not put on `all=disk` itself (Krea 2 and Qwen are its `own_only`) but whose
     * [kreaBudget] needs it to evict: Z-Image below the 16 GB class. Keyed to the phone's RAM, never to what is free,
     * so the launch flag and the budget cannot disagree at a threshold.
     */
    fun streamsLikeKrea(spec: ModelSpec?, ramBytes: Long, gpuWhole: Boolean): Boolean =
        spec?.family == Family.ZIMAGE && ramBytes in 1 until Prefs.LOWRAM_BELOW_BYTES && !gpuWhole

    /** ⭐ FLUX.1 whole: its 6.8 GB DiT, 3.4 GB T5 and 0.25 GB CLIP-L, ~10.5 GB ([FLOOR] on top). Reasoned, not measured. */
    private const val FLUX1_WHOLE = 10_500_000_000L

    /** ⚠ MiniMax H3 Image's NPU budget, GiB: under its 11.6 GB DiT so it streams; one 217 MB block and a picture's compute. */
    const val H3_IMAGE_BUDGET = "4"

    /**
     * ⭐⭐ The most pixels MiniMax H3 Image renders under [budgetGib]: one block needs ~363 MB a megapixel + 361 MB (S25,
     * 2026-11-21, `docs/MINIMAX-H3.md` §7a), and [H3_AREA_MARGIN_MB] is left over, capped at [ModelCatalog.H3_IMAGE_MAX_PIXELS]
     * (3072², which v79's 4 GiB holds). ⚠ Audit §4 item 4: the 9.4 MP cap was fitted to v79's 4 GiB, so an 8 Gen 3 (2.75)
     * was offered 4K 16:9 and failed at block 1; now it is offered ~5.9 MP (a phone that learned 1.75: ~3.1), refused at the
     * size picker. Null budget (whole) = the cap.
     */
    fun h3ImageMaxPixels(budgetGib: String?): Int {
        val mb = budgetGib?.toDoubleOrNull()?.times(1024) ?: return ModelCatalog.H3_IMAGE_MAX_PIXELS
        val mp = (mb - H3_AREA_MARGIN_MB - H3_BLOCK_BASE_MB) / H3_BLOCK_MB_PER_MP
        return minOf(ModelCatalog.H3_IMAGE_MAX_PIXELS.toDouble(), maxOf(mp, 0.0) * 1e6).toInt()
    }

    /** ⭐ [h3ImageMaxPixels] for the budget THIS phone would launch H3 Image at (its chip, its learned cap); the cap off a phone. */
    fun h3ImageMaxPixelsHere(): Int = runCatching {
        val spec = ModelCatalog.byId(H3_IMAGE_ID)!!
        h3ImageMaxPixels(plan(Request(spec), Device.of(DeviceProbe.caps()), DeviceProbe.ditMapCapFor(spec.id)).budget)
    }.getOrDefault(ModelCatalog.H3_IMAGE_MAX_PIXELS)

    private const val H3_IMAGE_ID = "minimax_h3_image"
    private const val H3_BLOCK_MB_PER_MP = 363.0
    private const val H3_BLOCK_BASE_MB = 361.0
    private const val H3_AREA_MARGIN_MB = 300.0

    /**
     * ⭐⭐ Krea 2 whole: 7.7 GB on the 12 GB S25 (2026-12-19, 1024², 1 step, fp16: 8.25 GB free to 0.54, finished), ~7.4 GB
     * on a 16 GB phone (Saved #7754). ⚠ It was 5.8, added up from a streamed run and never run whole: 1.6.420 launched
     * it whole from 7.57 GB free and lmkd took the app 20 s in, at 0.67. 1.6.417's engine was killed too (7.70 to 0.51).
     */
    private const val KREA_WHOLE = 7_700_000_000L
    private const val KREA16_WHOLE = 7_400_000_000L

    /** ⭐ Krea 2 at 5 GiB: 4 GiB's 3.54 GB used plus ~1.07 GB per GiB (S25, 2026-10-17). */
    private const val KREA_5_COST = 4_600_000_000L

    /** ⭐ The same below the 16 GB class: 5.4 GB used (S25, 2026-12-19, 1.6.420, 8 steps, twice: 7.14 and 7.11 GB free to 1.73). */
    private const val KREA12_5_COST = 5_400_000_000L

    /**
     * ⭐⭐ Both Ideograms at 4 GiB: their text encoder (Qwen3-VL 8B, 4,073 MB) just fits the budget and goes in WHOLE. Ideogram 4.6 on the 12 GB S25
     * (2026-12-31, 768²): an edit from 6.20 GB free fell to 1.90, 4.3 used; a start from 4.96 GB was at 1.48 seconds in and was stopped. At
     * 2.75 GiB the encoder goes in pieces and took no longer: 5.89 GB free to 2.62. ⚠ Ideogram 4 downloads the same encoder file and got the same rule, not run.
     */
    private const val IDEOGRAM_4_COST = 4_300_000_000L

    /** ⭐ The same below the 16 GB class, with 0.4 GB more: 4 GiB only from 6.2 GB free. (Ideogram 4 finished at 4 GiB from 6.0 in 1.6.197; its lowest was not written down.) */
    private const val IDEOGRAM12_4_COST = 4_700_000_000L

    /** ⭐ Fibo whole: ~6.1 GB (the tester's 16 GB phone, Saved #7440), [FLOOR] on top. */
    private const val FIBO_WHOLE = 6_100_000_000L

    // ───────────────────────────── imports ─────────────────────────────

    /**
     * ⭐⭐ An IMPORTED DiT too big to hold whole streams under 4 GiB below the 16 GB class, as Krea 2 does
     * ([kreaBudget]): a tester's 10.2 GB fp16 MOSS checkpoint on a 12 GB S25 (5.5 GB free) was reaped by lmkd within
     * 10 s of its first render (Saved #7118, 1.6.218). ⚠ Imports only, and only over [IMPORT_STREAM_FROM]: a
     * built-in's memory is measured per family, and a 3-5 GB GGUF or fp8 import renders whole. Whole whenever what is
     * free holds the DiT plus Krea's measured ~2.2 GB of headroom.
     * ⭐ [ditBytes] counts the model's own run-time LoRA too: an int8 MOSS SFT import (5.71 GB as Q8_0,
     * [Int8Gguf]) plus the 1.19 GB 8-step LoRA was reaped by lmkd as its DiT loaded on the S25 (2026-10-27, 1.6.252 dev).
     */
    fun importBudget(spec: ModelSpec?, ditBytes: Long, ramBytes: Long, availBytes: Long): String? {
        if (spec == null || ramBytes <= 0) return null
        return importFootprint(spec, ditBytes)?.let { freeRamBudget(it, availBytes) }
    }

    /**
     * ⭐ An import's footprint: its DiT (and own LoRA) plus [IMPORT_OVERHEAD] whole, else 4 GiB. ⚠ Since step 2 on every
     * RAM class: a 10 GB fp16 import on a 16 GB phone with 9 GB free ran whole before it.
     */
    private fun importFootprint(spec: ModelSpec, ditBytes: Long): Footprint? {
        if (!spec.isCustom || !spec.isDit || ditBytes <= IMPORT_STREAM_FROM) return null
        // ⚠⚠ An import no bigger than its family's largest built-in runs as that built-in does (S#7755, 2026-11-04): a
        // tester's Klein 9B Q4_0 import (5,616 MB, leejet's own file) failed at 4 GiB on a 12 GB S25, segment 16/34 short
        // by 0.9 MB, for want of `all=disk` ([KLEIN9]). Text to image has the built-in's
        // own footprint since 2027-01-01 ([KLEIN9]). This rule is for the fp16 MOSS kind, not a file we ship.
        if (ditBytes <= builtInDitBytes(spec.family)) return null
        return Footprint(ditBytes + IMPORT_OVERHEAD, listOf("4" to 0L))
    }

    /**
     * ⚠ The largest DiT file a built-in of [family] ships, in any build; 0 for a family with none. ⚠ Not a [ModelSpec.hexOnly]
     * one: it never ran whole in this engine, and MOSS's 5.7 GB Q8_0 let every Q8 import load whole (Saved #7339 restarted a phone).
     */
    fun builtInDitBytes(family: Family): Long =
        ModelCatalog.builtIn.filter { it.family == family && !it.isCustom && !it.hexOnly }
            .flatMap { s -> s.files + s.builds.flatMap { it.files } }
            .filter { it.name.startsWith("dit.") }
            .maxOfOrNull { it.bytes } ?: 0L

    /**
     * ⚠ 4 GB, not 6 (1.6.261): the tester's fp16 MOSS, converted to a ~5 GB Q8_0 on import ([MossGguf]), fell under 6 GB and
     * ran whole on a 12 GB S25 Ultra with 4.5 GB free at 768x1280; the phone went to 471 MB free and restarted, twice
     * (Saved #7338-7339, 1.6.251). Reasoned from that log, not re-measured: streaming only happens when what is free
     * cannot hold the DiT plus [IMPORT_OVERHEAD] and [FLOOR], so a phone with room still renders whole.
     */
    private const val IMPORT_STREAM_FROM = 4_000_000_000L
    /** ⚠ An import's whole cost over its DiT: the old 2.2 GB headroom less [FLOOR]. */
    private const val IMPORT_OVERHEAD = 200_000_000L
}
