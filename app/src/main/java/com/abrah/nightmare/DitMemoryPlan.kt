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
    )

    /**
     * ⭐ The decision. [keyBudget] is what the launch key carries; [budget] is `DIT_MAX_VRAM` (null = whole); [allDisk] is
     * `--dit_params_backend all=disk`; [vaeTile] is `NM_VAE_TILE_LATENT`; [refCapPixels] is `NM_REF_CAP_PIXELS`.
     */
    data class Plan(
        val keyBudget: String?,
        val budget: String?,
        val allDisk: Boolean,
        val vaeTile: Int?,
        val refCapPixels: Int?,
    )

    /** ⭐⭐ Both halves at once: the plan a launch for [req] gets on [device] with [learnedCap]. */
    fun plan(req: Request, device: Device, learnedCap: String? = null, maxVramOverride: String? = null): Plan =
        launch(keyBudget(req, device, learnedCap), req, device, maxVramOverride)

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
        else req.family?.let { kleinEditBudget(it, req.pictures, req.width, req.height, device.ramBytes, device.knownArch) }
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
        val budget = maxVramOverride ?: keyBudget
            ?: lowArchDitBudget(spec, device.arch).takeIf { device.belowV79 && spec?.family != Family.WAN }
            ?: kreaBudget(spec, device.ramBytes, device.availBytes, req.gpuWhole)
            ?: importBudget(spec, req.ditBytes, device.ramBytes, device.availBytes)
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
            allDisk = device.belowV79 || keyBudget != null || streamsLikeKrea(spec, device.ramBytes, req.gpuWhole),
            // ⭐ The VAE in 512 px pieces where one tile would hold the whole picture ([vaeTile]), any chip.
            vaeTile = vaeTile(spec),
            // ⭐ Below v79 a wired REFERENCE is encoded at ~0.5 MP, not the canvas
            // area: its tokens put one Klein 9B / Qwen 2.1 block just over the budget
            // at 1 MP (GitHub #35). Backend 034 applies it only to requests with a
            // reference; engine `dit/021` does the encode. An older engine ignores it.
            refCapPixels = BackendProcess.REF_CAP_PIXELS.takeIf { device.belowV79 },
        )
    }

    /** ⚠ Pure: the smaller of a launch's own budget and what this phone taught us; [cap] alone stands in for no budget. */
    fun cappedDitBudget(budget: String?, cap: String?): String? {
        val c = cap?.toDoubleOrNull() ?: return budget
        val b = budget?.toDoubleOrNull() ?: return cap
        return if (c < b) cap else budget
    }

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
     */
    private val VAE16_TILED = setOf(Family.FLUX2, Family.FIBO2, Family.FLUX3)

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
     */
    // ⚠ Not below v79: a chip there already runs every DiT at its own smaller budget ([lowArchDitBudget]: 2.75, Klein 9B
    // 2.25, v73 0.75 less, under the ~3.1 GB map), and a key budget would override it with this larger one.
    fun kleinEditBudget(family: Family, pictures: Int, w: Int, h: Int, ramBytes: Long, arch: Int): String? =
        "4".takeIf {
            family == Family.FLUX2 && pictures > 0 && w.toLong() * h > KLEIN_RESIDENT_EDIT_PX &&
                ramBytes in 1 until Prefs.LOWRAM_BELOW_BYTES && arch !in 1..78
        }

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
        arch in 1..78 -> "2.75"
        stream -> if (pinned - prof.ditBytes + BLOCK_BYTES <= STREAM_FLOOR) "2.75" else "4"
        // ⭐ Compute that one NPU session cannot map streams on EVERY phone (Saved #7101, a 16 GB 8 Elite, 1.6.216):
        // 704x1280 5 s holds 3.4 GB of compute, over the ~3.1 GB a batch maps (`vmem 3311845376`), and resident it
        // aborted at the first DiT graph (`dspqueue_read failed`) where its 2 s clips rendered.
        pinned - prof.ditBytes > RESIDENT_COMPUTE_MAX -> "4"
        ramBytes in 1 until Prefs.LOWRAM_BELOW_BYTES -> "4".takeIf { pinned > BUDGET_FROM }
        else -> null
    }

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
     * ⭐⭐ Krea 2 below the 16 GB class: its budget from what is FREE at launch ([availBytes]), not from
     * the phone's size. Whole when it fits; else 5 or 4 GiB, so its 6.5 GB DiT streams in segments.
     * ⚠⚠ 1.6.160 gave every phone under 16 GB 4 GiB, fitted to the 12 GB S25 (reaped loading it whole),
     * and a phone that ran it whole went from 3-4 min to 8 (a tester, 2026-10-16; the user: "we didnt
     * want that slow down on phones it already worked").
     * Measured on the S25 2026-10-17: at 4 GiB, 5.36 GB free at launch fell to 1.82 at the worst (3.54
     * used), each GiB more costs ~1.07 GB; whole needs ~2.2 GB more than 4. With a 1.5 GB floor: whole
     * from [KREA_WHOLE_FREE], 5 from [KREA_5_FREE]. Null on unknown RAM; a 16 GB phone has its own floor ([KREA16_WHOLE_FREE]).
     * ⭐ Ideogram 4 too: its DiT and TurboTime LoRA are 6.2 GB on the NPU, Krea's size. ⚠ Unbudgeted on the S25
     * (2026-10-18, 6.0 GB free) the engine mapped all 6,192 MB as one segment and lmkd reclaimed the APP mid-step
     * ("min watermark is breached and swap is low"); sd-cli at 2.5 GiB rendered. Krea's thresholds, unmeasured whole.
     * ⭐ Z-Image Turbo too: its fp8 DiT is 5.9 GB, Krea's size, and unbudgeted lmkd reclaimed the app at 1024²: on a
     * 12 GB realme (8 Elite, 4.6 GB free, lowest 802 MB 24 s in; a tester, Saved #7193) and twice on the S25 at step
     * 6-7 (`docs/ENGINE-PERF.md` §2e). Krea and MOSS never were ("never happen on krea, moss"). Krea's thresholds.
     * ⭐ Fibo 2.0 Edit too: its DiT is 6.59 GB (2.6 of it BF16), launched as `krea2`. Unbudgeted on the S25 (2026-10-27,
     * 1.6.249 dev) the engine mapped all 6,290 MB as one segment and lmkd reclaimed the app before the first step; sd-cli
     * at 2.5 GiB `all=disk` edits in 72 s at 512². Krea's thresholds, unmeasured whole.
     * ⭐⭐ Fibo on EVERY RAM class since 1.6.258 ([FIBO_WHOLE_FREE]): a 16 GB phone ran it whole and went from 7.0 GB free
     * to 0.9 (0.5 on text to image), lagging (a tester, Saved #7440/#7445). Measured on the S25 2026-10-29, the edit at
     * 896x1600, 4 steps: 5 GiB 251 s, 7.07 GB free falling to 1.6-2.0 (low 1.35); 4 GiB 251 s, 6.84 to 2.1-2.4 (low
     * 1.99): the same time, so 4. Whole costs ~6.1 GB (the tester's), so it runs whole only with 2 GB left after.
     * ⚠ [gpuWhole]: Z-Image on the GPU route never streams ([BackendProcess.gpuWhole]).
     */
    fun kreaBudget(spec: ModelSpec?, ramBytes: Long, availBytes: Long, gpuWhole: Boolean): String? {
        if (spec?.family == Family.FIBO2 && ramBytes > 0) return if (availBytes >= FIBO_WHOLE_FREE) null else "4"
        // ⚠⚠ Not Krea's thresholds: FLUX.1 holds its 3.4 GB T5 on the CPU beside the DiT. With 7.3 GB free it went whole, as
        // `segment 1/1`, and lmkd took the app 2 minutes in with no error (S25, 12 GB, 2026-11-09).
        if (spec?.family == Family.FLUX1 && ramBytes > 0) return if (availBytes >= FLUX1_WHOLE_FREE) null else "4"
        // ⭐ MiniMax H3 Image: an 11.6 GB DiT, held by no phone, streams on every one ([H3_IMAGE_BUDGET]).
        if (spec?.family == Family.H3IMAGE && ramBytes > 0) return H3_IMAGE_BUDGET
        // ⭐ Krea 2 on the 16 GB class too (Saved #7754, a 16 GB phone: whole took 7.9 GB free to 0.5, so ~7.4 GB):
        // whole only with 2 GB left after, the floor Fibo keeps (the user, 2026-11-04); else 5 or 4 GiB as below 16.
        if (spec?.family == Family.KREA2 && ramBytes >= Prefs.LOWRAM_BELOW_BYTES) return when {
            availBytes >= KREA16_WHOLE_FREE -> null
            availBytes >= KREA16_5_FREE -> "5"
            else -> "4"
        }
        // ⚠ Not Z-Image on the GPU ([gpuWhole]): there it runs whole.
        if (gpuWhole) return null
        if (spec?.family !in setOf(Family.KREA2, Family.IDEOGRAM, Family.ZIMAGE, Family.FIBO2, Family.FLUX1) || ramBytes !in 1 until Prefs.LOWRAM_BELOW_BYTES) return null
        return when {
            availBytes >= KREA_WHOLE_FREE -> null
            availBytes >= KREA_5_FREE -> "5"
            else -> "4"
        }
    }

    /**
     * ⚠ Pure: a family the BACKEND does not put on `all=disk` itself (Krea 2 and Qwen are its `own_only`) but whose
     * [kreaBudget] needs it to evict: Z-Image below the 16 GB class. Keyed to the phone's RAM, never to what is free,
     * so the launch flag and the budget cannot disagree at a threshold.
     */
    fun streamsLikeKrea(spec: ModelSpec?, ramBytes: Long, gpuWhole: Boolean): Boolean =
        spec?.family == Family.ZIMAGE && ramBytes in 1 until Prefs.LOWRAM_BELOW_BYTES && !gpuWhole

    /** ⭐ FLUX.1 whole: its 6.8 GB DiT, 3.4 GB T5 and 0.25 GB CLIP-L plus a 2 GB floor ([kreaBudget]). Reasoned, not measured. */
    private const val FLUX1_WHOLE_FREE = 12_500_000_000L

    /** ⚠ MiniMax H3 Image's NPU budget, GiB: under its 11.6 GB DiT so it streams; one 217 MB block and a picture's compute. */
    const val H3_IMAGE_BUDGET = "4"

    /** ⭐ Krea 2 whole on a 16 GB phone: the tester's ~7.4 GB (Saved #7754) + a 2 GB floor; 5 GiB costs ~4.6 GB (S25). */
    private const val KREA16_WHOLE_FREE = 9_400_000_000L
    private const val KREA16_5_FREE = 6_600_000_000L
    private const val KREA_WHOLE_FREE = 7_300_000_000L
    private const val KREA_5_FREE = 6_100_000_000L

    /** ⭐ Fibo whole: its ~6.1 GB (the tester's 16 GB phone, Saved #7440) plus a 2 GB floor ([kreaBudget]). */
    private const val FIBO_WHOLE_FREE = 8_100_000_000L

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
        if (spec?.isCustom != true || !spec.isDit || ditBytes <= IMPORT_STREAM_FROM) return null
        if (ramBytes !in 1 until Prefs.LOWRAM_BELOW_BYTES) return null
        // ⚠⚠ An import no bigger than its family's largest built-in runs as that built-in does (S#7755, 2026-11-04): a
        // tester's Klein 9B Q4_0 import (5,616 MB, leejet's own file) failed at 4 GiB on a 12 GB S25, segment 16/34 short
        // by 0.9 MB (the graph-cut cache keeps 44 MB a segment; 5 GiB failed at 25/34). The built-in 9B renders whole
        // there: S25, 768², 45 s, 857 MB free at the worst. This rule is for the fp16 MOSS kind, not a file we ship.
        if (ditBytes <= builtInDitBytes(spec.family)) return null
        return "4".takeIf { availBytes < ditBytes + IMPORT_HEADROOM }
    }

    /** ⚠ The largest DiT file a built-in of [family] ships, in any build; 0 for a family with none. */
    fun builtInDitBytes(family: Family): Long =
        ModelCatalog.builtIn.filter { it.family == family && !it.isCustom }
            .flatMap { s -> s.files + s.builds.flatMap { it.files } }
            .filter { it.name.startsWith("dit.") }
            .maxOfOrNull { it.bytes } ?: 0L

    /**
     * ⚠ 4 GB, not 6 (1.6.261): the tester's fp16 MOSS, converted to a ~5 GB Q8_0 on import ([MossGguf]), fell under 6 GB and
     * ran whole on a 12 GB S25 Ultra with 4.5 GB free at 768x1280; the phone went to 471 MB free and restarted, twice
     * (Saved #7338-7339, 1.6.251). Reasoned from that log, not re-measured: streaming only happens when what is free
     * cannot hold the DiT plus [IMPORT_HEADROOM], so a phone with room still renders whole.
     */
    private const val IMPORT_STREAM_FROM = 4_000_000_000L
    private const val IMPORT_HEADROOM = 2_200_000_000L
}
