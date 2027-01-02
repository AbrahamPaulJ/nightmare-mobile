package com.abrah.nightmare

import android.content.Context
import java.io.File

object ModelCatalog {

    /**
     * The `--type` and native size of v1's only family, named once.
     *
     * ⚠ Also [ModelSpec]'s constructor default, so a new catalogue entry is
     * SD 1.5 on the NPU at 512² unless it says otherwise.
     */
    const val SD15_NPU = "sd15npu"
    val SD15_NPU_RES = Res(512, 512)

    /**
     * ⭐ An SD 1.5 checkpoint whose UNet takes 9 channels — [SD15_NPU]'s layout
     * with an inpainting `conv_in`. ⚠ A different `--type`, so a different
     * context key: a graph mixing it with a plain SD 1.5 model relaunches
     * between them like any two checkpoints.
     */
    const val SD15_NPU_INPAINT = "sd15npu_inpaint"

    /**
     * The same pair for SDXL, named once for the same reason.
     *
     * ⚠⚠ 1024 is **not** a default that can be overridden: the backend forces
     * `width = height = 1024` inside `parseGenerationRequest` for `--type sdxl`
     * whatever the client sends, so a graph asking for 512 renders 1024 and
     * reports success.
     *
     * ⚠ These were literals inside [sdxl] until custom models needed them too.
     * A second copy of `"sdxl"` is exactly the hazard [backendTypeOf] documents
     * — a node keyed one way against a process launched the other does not
     * fail, it renders at the wrong size in silence.
     */
    const val SDXL_NPU = "sdxl"
    val SDXL_NPU_RES = Res(1024, 1024)

    /**
     * ⭐ SDXL on the CPU (MNN): upstream's `--type sdxlmnn` (backend 036), an IMPORT only (GitHub #58: Fancy AI /
     * Local Dream's `_mnn` zips). The same family, nodes and fixed 1024² canvas as [SDXL_NPU]; runs on any chip.
     */
    const val SDXL_MNN = "sdxlmnn"

    /** ⭐ What an SDXL MNN package holds (upstream's layout; the `.weight` files are the weights). */
    val SDXL_MNN_REQUIRED = listOf(
        "tokenizer.json",
        "clip.mnn", "pos_emb.bin", "token_emb.bin",
        "clip_2.mnn", "clip_2.mnn.weight", "pos_emb_2.bin", "token_emb_2.bin",
        "unet.mnn", "unet.mnn.weight", "vae_decoder.mnn", "vae_encoder.mnn",
    )

    /**
     * ⭐⭐ SD 1.5 with no NPU at all (MNN): upstream's `--type sd15cpu`, on the CPU or through OpenCL on the GPU ([MnnRoute]). The five
     * models of [SD15_CPU_BYTES] where a phone has no NPU we can use ([DeviceProbe.Caps.noNpu]), an import anywhere.
     */
    const val SD15_CPU = "sd15cpu"
    const val SD15_CPU_BASE_URL = "https://huggingface.co/xororz/sd-mnn/resolve/332f02a38932005d1f5af35c6dab0448f8b13996/"
    const val TIER_CPU = "_mnn"

    /** ⭐ Its networks. ⚠ Each may keep its weights beside it in `<name>.weight`, as all five of the list do ([sd15CpuFiles]). */
    private val SD15_CPU_NETS = listOf("clip_v2.mnn", "unet.mnn", "vae_decoder.mnn", "vae_encoder.mnn")
    val SD15_CPU_REQUIRED = listOf("tokenizer.json", "pos_emb.bin", "token_emb.bin") + SD15_CPU_NETS + SD15_CPU_NETS.map { "$it.weight" }

    /** ⚠ An `.mnn` this small is the graph alone (1.1 MB is the largest of the five models), so its weights must lie beside it. */
    private const val SD15_CPU_GRAPH_BYTES = 8L shl 20

    /** ⭐ What an import in [dir] needs: a package that holds the weights inside its `.mnn` files is whole without the others. */
    fun sd15CpuFiles(dir: java.io.File): List<String> = SD15_CPU_REQUIRED.filterNot { name ->
        name.endsWith(".weight") && java.io.File(dir, name.removeSuffix(".weight")).length() > SD15_CPU_GRAPH_BYTES
    }

    /**
     * ⭐ The sizes offered: the engine reads the size per request and takes any multiple of 8, so there is no patch to look for. ⚠ No larger than
     * 512 a side: upstream stops there too, and a step grows with the area on a CPU.
     */
    val SD15_CPU_SIZES = listOf(Res(512, 512), Res(384, 512), Res(512, 384), Res(384, 384), Res(256, 256))

    /** ⚠ Android reports less than is sold: "8 GB" is about 7.4, "6 GB" about 5.5. */
    const val SMALL_RAM = 13L shl 29

    /**
     * ⭐ Where SD 1.5's CPU files start on a phone sold with 6 GB or less: 384x384. Null = the model's own 512x512, also where the memory is
     * unknown. On the S25's CPU 512x512 took 4.7 GB of the free memory and 384x384 took 1.5 (2026-12-31). ⚠ A start, no limit: every size stays on the list.
     */
    fun sd15CpuStart(spec: ModelSpec, caps: DeviceProbe.Caps): Res? =
        Res(384, 384).takeIf { spec.backendType == SD15_CPU && caps.ramBytes in 1 until SMALL_RAM }

    /** ⭐ Where a model that runs on the CPU starts: [sd15CpuStart], and 512x512 for an [ModelSpec.anyPhone] model, the size measured there. */
    fun cpuStart(spec: ModelSpec, caps: DeviceProbe.Caps): Res? =
        sd15CpuStart(spec, caps) ?: Res(512, 512).takeIf { (spec.anyPhone && DitGpu.offSnapdragon(caps)) || GpuSteps.wants(spec, caps) || GpuSteps.draws(spec, caps) }

    /** ⭐ xororz's five, by this list's ids: archive and exact length on [SD15_CPU_BASE_URL]. */
    val SD15_CPU_BYTES: Map<String, Pair<String, Long>> = mapOf(
        "absolutereality" to ("AbsoluteReality.zip" to 1_190_041_452L),
        "anythingv5" to ("AnythingV5.zip" to 1_191_044_427L),
        "chilloutmix" to ("ChilloutMix.zip" to 1_203_917_293L),
        "cuteyukimix" to ("CuteYukiMix.zip" to 1_188_112_898L),
        "qteamix" to ("QteaMix.zip" to 1_191_096_924L),
    )

    /** ⭐ [spec] as its MNN files: the same id, name and prompts, so a flow, a default and a pick mean the same model on every phone. */
    private fun onCpu(spec: ModelSpec): ModelSpec {
        val (archive, bytes) = SD15_CPU_BYTES[spec.id] ?: return spec
        return spec.copy(
            builds = listOf(Build(TIER_CPU, archive, bytes, minArch = 0, minVtcmMb = 0, anyChip = true)),
            baseUrl = SD15_CPU_BASE_URL, backendType = SD15_CPU, runtime = Runtime.CPU,
            requiredFiles = SD15_CPU_REQUIRED, resolutions = SD15_CPU_SIZES,
        )
    }

    /**
     * ⭐ The same pair for Anima. ⚠ 1024 is forced by the backend exactly as it
     * is for SDXL — `RequestParser.hpp` guards on `sdxl || anima`.
     */
    const val ANIMA_NPU = "anima"
    val ANIMA_NPU_RES = Res(1024, 1024)

    /** ⭐ The DiT engine's `--type`s (backend-patches/007). */
    const val KLEIN = "klein"
    const val ZIMAGE = "zimage"
    /** ⭐ Qwen Image 2.1 (upstream local-dream 440899f, backend-patches/013). */
    const val QWEN21 = "qwen21"
    /** ⭐ Krea 2 Turbo (the fork's e70d89b, backend-patches/014). */
    const val KREA2 = "krea2"

    /** ⭐ FLUX.1's CLIP-L, in its folder; its T5 is the package's `llm.gguf` (`dit/092`). */
    const val FLUX1_CLIP_L = "clip_l.safetensors"
    /** ⭐ FLUX.1 Fill dev's id ([ModelSpec.fill], GitHub #183). */
    const val FLUX1_FILL = "flux1_fill"
    /** ⭐ FLUX.1 Krea dev's id (GitHub #223). ⚠ A FLUX.1, not a Krea 2. */
    const val FLUX1_KREA = "flux1_krea_dev"

    /** ⭐ MOSS-Image's own LoRA, in its folder ([ModelSpec.ownLora]). */
    const val MOSS_LORA = "dmd8.safetensors"

    /**
     * ⭐ MOSS-Image SFT's weights for every mode but Fast ([MossModes]): plain Q4_0 as before, each block matrix rounded for its output and the
     * modulation and in/out layers in Q8_0 (ours, `docs/MOSS.md` §4c). Closer to the unrounded model at 4, 8 and 50 steps, and what Full needs.
     */
    val MOSS_SFT_DIT = RemoteFile(
        HF + "AbrahamPJ/nightmare-moss-image/resolve/main/moss-image-sft-q4_0-gptq.gguf", "dit.gguf", 3_255_889_824L,
        sha256 = "2ebd42b27140b63a8cdca320108a4cd8b05728ea03d817fce84f0aafeee6d4ab",
    )

    /** ⭐ …and the file before it: whoever has it goes on with it at 4 and 6 to 8 steps ([ModelSpec.filesHere]) and is offered the newer. ⚠ Fast's file has this size too. */
    val MOSS_SFT_OLD_DIT = RemoteFile(HF + "AbrahamPJ/nightmare-moss-image/resolve/main/moss-image-sft-q4_0.gguf", "dit.gguf", 3_217_359_072L)

    /** ⭐ A mode with its older file as a second build ([ModelSpec.offersUpdate]). */
    private fun ModelSpec.withOldMossWeights(): ModelSpec {
        val old = files.map { if (it == MOSS_SFT_DIT) MOSS_SFT_OLD_DIT else it }
        return copy(offersUpdate = true, builds = builds.first().let { b -> listOf(b.copy(files = files), b.copy(bytes = old.sumOf { it.bytes }, files = old)) })
    }

    /**
     * ⭐ MOSS-Image SFT's own LoRA since GitHub #94: lodestones' `lora_latest`, at 1.0 ([ModelSpec.ownLora] is sent at full
     * strength). The tester's prompt and seed, S25, 1024²: `lora.safetensors` at 1.0 gives the red skin they reported, this
     * one natural skin at the same speed; its card's 0.7 stays red (the user's pick from the pictures, 2026-11-09, `docs/MOSS.md`).
     * ⚠ A new NAME, because it is the SAME size as the old one: under the old name every phone would read as installed.
     */
    const val MOSS_SFT_LORA = "lora_latest.safetensors"

    /**
     * ⭐ What MOSS-Image SFT and its Q8_0 start at (the user, 2026-12-26): as good to the eye as 8 and sooner done; 8 stays a pick, and
     * is what the LoRA was made for. ⚠ These two only: Base, Turbo and imports with the speed-up have other weights and were not compared.
     */
    const val MOSS_SFT_STEPS = 6

    /** ⭐ What they started at up to 1.6.486: a flow saved then with its steps untouched holds no number ([com.abrah.nightmare.canvas.keepingOldMossSteps]). */
    const val MOSS_SFT_OLD_STEPS = 8

    /** ⚠ The exact size of SFT's old LoRA, the one [reclaimObsolete] may delete. */
    private const val MOSS_OLD_LORA_BYTES = 1_189_176_800L

    /**
     * ⚠ Pure: removes SFT's old LoRA from [dir] once the new one is in place ([whole]), at the size we shipped: anything
     * else there is the person's. Base and the 4-step keep a `dmd8.safetensors` of their own, in their own folders.
     */
    internal fun reclaimOldMossLora(dir: File, whole: Boolean): Boolean {
        val old = File(dir, MOSS_LORA)
        return whole && File(dir, MOSS_SFT_LORA).isFile && old.isFile && old.length() == MOSS_OLD_LORA_BYTES && old.delete()
    }

    /** ⭐ Anima 2.9B's own LoRA ([ModelSpec.ownLora]): Karely_ai's turbo, 8 steps at CFG 1 (GitHub #55). */
    const val ANIMA29_TURBO_LORA = "anima29_turbo.safetensors"

    /** ⭐ Ideogram 4's own LoRA, in its folder ([ModelSpec.ownLora]): ostris' TurboTime, its few-step distillation. */
    const val IDEOGRAM_LORA = "turbotime.safetensors"

    /** ⭐ Ideogram 4.6's own LoRA ([ModelSpec.ownLora]): lvladikov's 3-step distillation, made for 4.6. */
    const val IDEOGRAM46_LORA = "ideogram46_3steps.safetensors"

    /** ⭐ Krea 2 Turbo's files, which its edits run on too. ⚠ Lazy: the list of models is built from it. */
    private val KREA2_FILES: List<RemoteFile> by lazy {
        listOf(
            RemoteFile(HF + "gguf-org/krea-2-gguf/resolve/7813603b1acf32759db87950268afb7e61b362b1/krea2_turbo-mxfp4_moe.gguf", "dit.gguf", 6_837_146_720L),
            RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/Qwen_Qwen3-VL-4B-Instruct-Q4_0.gguf", "llm.gguf", 2_375_774_112L),
            RemoteFile(HF + "Comfy-Org/Wan_2.1_ComfyUI_repackaged/resolve/ddc3310a3aea914622253a6ef0f14b114ef62f3d/split_files/vae/wan_2.1_vae.safetensors", "vae.safetensors", 253_815_318L),
            RemoteFile(HF + "Qwen/Qwen3-VL-4B-Instruct/resolve/ebb281ec70b05090aa6165b016eac8ec08e71b17/tokenizer.json", "tokenizer.json", 7_032_403L),
        )
    }

    /** ⭐ The two Krea edits (GitHub #240), and their LoRAs, each in its own folder. */
    const val KREA2_TURBO = "krea2_turbo"
    const val KREA2_EDIT = "krea2_edit"
    const val KREA2_IDENTITY = "krea2_identity_edit"
    /**
     * ⭐ Whether the Krea edits open on the 8 Gen 2, as Krea 2 Turbo does: yes, at 640x640 ([gen2EditMaxPixels]), since the engine's old LoRA
     * rule is off there ([LoraRowRule]). ⚠ Run on the S25 held to one alone, no real one yet. To close them: false here, and the chip lines of
     * `models_family_krea2edit` and `flow_flux_edit_about` with them.
     */
    internal const val KREA_EDITS_ON_GEN2 = true
    const val KREA2_EDIT_LORA = "krea2_general_edit_v2_r64.safetensors"
    const val KREA2_IDENTITY_LORA = "krea2_identity_edit_v2_r64.safetensors"
    /** The part that makes an editor of a Krea 2 launch ([ModelSpec.notMineIn]). */
    const val VISION_FILE = "llm_vision.gguf"
    private val KREA_WEIGHTS = setOf(KREA2_TURBO, KREA2_EDIT, KREA2_IDENTITY)

    /** ⭐ The models that run on one and the same `dit.gguf`, wherever it lies: MOSS's modes ([MossModes]), and Krea 2 Turbo with its edits. Null: the weights are this model's alone. */
    internal fun weightsGroup(id: String): Any? = MossModes.groupOf(id) ?: KREA_WEIGHTS.takeIf { id in it }

    /** ⚠ The size a NEW node starts at, and the context key's constant size. */
    val DIT_RES = Res(1024, 1024)
    /**
     * ⭐ Upstream's `DitResolution`: any size 512–2048, in **64**-px steps.
     *
     * ⚠⚠ **This said 256 until 2026-09-21, and it was simply wrong about
     * upstream.** `local-dream/.../data/DitResolution.kt` is `SIZE_STEP = 64`,
     * and its own comment says the models need only multiples of 16 — 64 is
     * upstream's slider-usability choice, not an engine limit. The 256 here was
     * never measured against anything; it was a guess that then had a whole
     * size vocabulary built on top of it.
     *
     * ⚠ 64 rather than 16, deliberately, and that is the one deviation from
     * "what the engine needs": it is upstream parity (`CLAUDE.md`, *follow
     * local-dream's implementation as much as possible*), and 16 makes a slider
     * a precision instrument for a choice nobody makes that finely.
     *
     * ⚠ [DIT_MIN] is itself a multiple of [DIT_STEP], which is what lets
     * [ditSnap] offset from it and still land on upstream's grid exactly.
     */
    const val DIT_MIN = 512
    const val DIT_MAX = 2048
    const val DIT_STEP = 64

    /**
     * ⭐ MiniMax H3 Image's ceiling: 4096 a side (Telegram #8301/#8315, 2026-11-20: "designed in native 4K"), so a 4K
     * picture at 16:9 (3840x2160) renders. Every other DiT keeps [DIT_MAX].
     */
    const val H3_IMAGE_MAX = 4096

    /**
     * ⚠⚠ …and at most this many PIXELS: a block's memory grows with the area (~363 MB a megapixel + 361 MB on the S25,
     * 2026-11-21). 3072x3072 renders at its 4 GiB budget (21 min); 3584x3584 needs 5,027 MB and 4096x4096 6,453 MB, and
     * at a 7 GiB budget lmkd killed the app on a 12 GB phone (`docs/MINIMAX-H3.md` §7).
     */
    const val H3_IMAGE_MAX_PIXELS = 3072 * 3072

    /** ⭐ Where a new MiniMax H3 Image node starts, ours or an import (TG-080, the user 2026-12-27). 1024x1024 stays a pick. */
    val H3_IMAGE_START = Res(1536, 1536)

    /** ⭐ The most pixels [family] renders, or null where the sides alone decide. */
    // ⭐ H3 Image's by THIS phone's budget ([DitMemoryPlan.h3ImageMaxPixels]): 9.4 MP at v79's 4 GiB, ~5.9 MP at v75's 2.75.
    fun ditMaxPixels(family: Family?): Int? = if (family == Family.H3IMAGE) DitMemoryPlan.h3ImageMaxPixelsHere() else null

    /**
     * ⭐ The most pixels an EDIT may have: the Krea edits on every chip (below), and Fibo 2.0 Edit Turbo on an 8 Gen 2, by Abraham's word (2026-12-29), or null for no limit: the S25 held to v73 mapped 2,065 MB
     * at 1024x1024 under the 2.0 GiB budget, and at 960x1280 one segment asked for 2,187. ⚠ The built-in one alone ([Build.gen2Too]): an
     * import keeps what it could do, and a picture from a prompt alone, and Krea 2 Turbo, take every size.
     */
    fun gen2EditMaxPixels(modelId: String, caps: DeviceProbe.Caps = DeviceProbe.caps()): Int? =
        when {
            // ⭐ 1024x1024 from the 8 Elite on, at 4 GiB (S25, 2027-01-02, one run of each edit).
            // ⚠ The 8 Gen 3 has 2.75 GiB (2,816 MB) and stays at 768x768: reckoned, the first block asks for about 2,830 MB at 1024x1024.
            // ⚠ On an 8 Gen 2 640x640, the S25 held to it (2027-01-01): at 768x768 the first block asked for 2,349 of 2,048 MB.
            modelId == KREA2_EDIT || modelId == KREA2_IDENTITY ->
                if (caps.gen2) 640 * 640 else if (modelId in KREA_LARGE_EDITS && caps.known && caps.arch >= DIT_MIN_ARCH) 1024 * 1024 else 768 * 768
            !caps.gen2 -> null
            modelId == "fibo2_edit_turbo" -> 1024 * 1024
            else -> null
        }

    /**
     * ⭐ The largest area that RENDERED on the S25 held to an 8 Gen 2 (v73, 2.0 GiB, 2026-12-29), for the message of a run the engine refused
     * ([sizeThatFits]); no limit: every size stays offered (Abraham). Krea 2: 1216x1216, where 1280x1280 asked for 2,178 of 2,048 MB. Fibo from a prompt: 1472x1472, where 1536x1536 did not fit.
     * Ideogram 4.6: an edit at 1280x960 (2026-12-31, the largest one tried), for the 8s chips too, whose budget is the same.
     */
    fun gen2LargestMeasured(modelId: String, caps: DeviceProbe.Caps = DeviceProbe.caps()): Int? =
        when {
            modelId in MossModes.IDEOGRAM46_IDS && (caps.gen2 || caps.sChip) -> 1280 * 960
            !caps.gen2 -> null
            modelId == "krea2_turbo" -> 1216 * 1216
            modelId == "fibo2_edit_turbo" -> 1472 * 1472
            else -> null
        }

    /** ⭐ …and the budget it rendered under: [gen2LargestMeasured] at the 8 Gen 2's 2.0 GiB, or Krea 2 on v79 and newer at 4 ([DitMemoryPlan.KREA_LARGE_BUDGET] is for what lies over it). */
    fun largestMeasured(modelId: String, caps: DeviceProbe.Caps = DeviceProbe.caps()): Pair<Int, Double>? =
        gen2LargestMeasured(modelId, caps)?.let { it to 2.0 }
            ?: (1792 * 1792 to 4.0).takeIf { caps.known && caps.arch >= DIT_MIN_ARCH && modelId in setOf(KREA2_TURBO, KREA2_EDIT, KREA2_IDENTITY) }

    /** ⭐ [gen2EditMaxPixels] for [node] as it is wired: null while it reads no picture. An area, not a side: memory grows with the pixels. */
    fun editMaxPixels(node: Node): Int? = gen2EditMaxPixels(node.params["model"].orEmpty())
        ?.takeIf { node.type in INPAINT_TYPES || (listOf("image", "reference") + SdSampler.EXTRA_REFS).any { node.inputs[it] != null } }

    /** ⭐ The Krea edits that go over 768x768 where the chip can ([gen2EditMaxPixels]): the ones that have run so. */
    val KREA_LARGE_EDITS = setOf(KREA2_EDIT, KREA2_IDENTITY)

    /**
     * ⭐ The most a new SHAPE may make of a node at [around] ([ditFit]), where [most] is the model's own limit: a Krea edit at 768x768 or less stays there, for over it the
     * run takes more memory ([DitMemoryPlan.keyBudget]), and a 3:2 photo alone would have brought it to 960x640. The sliders go on to [most].
     */
    fun shapeMost(modelId: String, around: Res, most: Int?): Int? =
        if (most != null && modelId in KREA_LARGE_EDITS && around.width.toLong() * around.height <= DitMemoryPlan.KREA_EDIT_PIXELS) minOf(most, DitMemoryPlan.KREA_EDIT_PIXELS.toInt()) else most

    /** ⭐ Does [w]x[h] fit [family]'s area ([ditMaxPixels])? */
    fun ditAreaFits(family: Family?, w: Int, h: Int): Boolean = ditMaxPixels(family)?.let { w.toLong() * h <= it } ?: true

    /** ⭐ The largest side [family] renders on the grid. */
    fun ditMax(family: Family?): Int = if (family == Family.H3IMAGE) H3_IMAGE_MAX else DIT_MAX

    /**
     * ⭐ The grid, as ONE function — the sampler snaps a request to it and the
     * size control only ever writes values already on it.
     *
     * ⚠ It lived as a local `snap` inside `SdSampler.runDit`, which made the
     * control and the render two places that each decided what a legal DiT size
     * is. Two such places stop agreeing, and the symptom is a picture that comes
     * back a different size from the one the sheet says.
     */
    fun ditSnap(v: Int, max: Int = DIT_MAX): Int =
        (((v - DIT_MIN) + DIT_STEP / 2) / DIT_STEP * DIT_STEP + DIT_MIN)
            .coerceIn(DIT_MIN, max)

    /**
     * ⭐⭐ The size a node KEEPS when its model changes with "keep my settings" (GitHub #33, the
     * user's call 2026-10-15): [w]x[h] held, pulled inside what [spec] renders. A DiT model takes any
     * size on its grid; a fixed-size model (SD 1.5, SDXL on the NPU) takes the listed size nearest
     * that shape, then nearest that area, because it renders its own size whatever is asked.
     * ⚠ [sizes] are the ones on THIS phone for a model whose sizes are files (every SD 1.5 one declares 512x512 alone): the
     * overload with a context reads them. Without it 512x768 became 512x512 at a change of model and over the Local API.
     */
    fun keptSize(context: Context, spec: ModelSpec, w: Int, h: Int): Res = keptSize(spec, w, h, SelectedModel.resolutionsOf(context, spec))

    fun keptSize(spec: ModelSpec, w: Int, h: Int, sizes: List<Res> = spec.resolutions): Res {
        if (spec.isDit && !spec.fixedSizes) {
            val m = ditMax(spec.family)
            var r = Res(ditSnap(w, m), ditSnap(h, m))
            // ⭐ Over [ditMaxPixels]: the same shape, smaller, a grid step at a time until it fits.
            while (!ditAreaFits(spec.family, r.width, r.height) && (r.width > DIT_MIN || r.height > DIT_MIN)) {
                r = if (r.width >= r.height) Res(r.width - DIT_STEP, ditSnap((r.width - DIT_STEP) * r.height / r.width, m))
                    else Res(ditSnap((r.height - DIT_STEP) * r.width / r.height, m), r.height - DIT_STEP)
            }
            return r
        }
        val aspect = w.toDouble() / h.coerceAtLeast(1)
        val area = w.toDouble() * h
        return sizes.minWithOrNull(
            compareBy<Res>({ Math.abs(Math.log(it.width.toDouble() / it.height / aspect)) }, { Math.abs(Math.log(it.width.toDouble() * it.height / area)) })
        ) ?: spec.native
    }

    /**
     * ⭐ Is [v] already on the grid? — upstream's `DitResolution.isSupported`.
     *
     * ⚠ [ditSnap] is the fixer and this is the test; a caller that wants to
     * REFUSE a stored size asks this, one that wants to repair it calls that.
     * Rewriting a saved workflow's size silently is the thing the 2026-09-19
     * "picture came back a different size" report was about.
     */
    fun ditSupported(v: Int, max: Int = DIT_MAX): Boolean =
        v in DIT_MIN..max && (v - DIT_MIN) % DIT_STEP == 0

    /**
     * ⭐⭐⭐ **The size nearest [aspect] that a DiT model can render** — both
     * edges on the grid, area held near [around].
     *
     * ⚠⚠⚠ **This is NOT [aspectTarget] and must never be routed through it.**
     * That one means "render the square canvas the graph is frozen at, then crop
     * to this ratio", which is what SDXL and Anima do and what
     * [ModelSpec.fixedCanvas] gates. A DiT model has no fixed canvas — it
     * renders whatever width and height it is handed — so this *chooses* the
     * width and height and there is no crop at all.
     *
     * ⚠⚠ **It replaced a table of hand-picked pairs (`DIT_SHAPES`), and the
     * table is what the 2026-09-21 report was about**: on a 256-px grid `4:3`
     * could only offer 1024x768 or 2048x1536, so a person wanting a 4:3 picture
     * at an ordinary size had 1280x960 — legal upstream, legal on the engine —
     * nowhere to reach. A table cannot hold 625 pairs; arithmetic can.
     *
     * ⚠⚠ **The rule is RATIO first, area only as the tie-break** — and on
     * this grid the tie is usually real, because 4:3 is exact at 1024x768,
     * 1280x960, 1536x1152 and 2048x1536. Ranking by area first instead picks
     * 1216x896 for a 4:3 photo: 1.8% off the ratio, closer in pixels, and a
     * size no one recognises. ⚠ 16:9 is where that costs something: `w = 16k,
     * h = 9k` with both on a 64-px grid forces k to a multiple of 64, so the
     * only exact pairs are 1024x576 and 2048x1152 and a node at 1024² drops to
     * 576 tall. That is the honest answer — the long edge is held and the
     * picture really is 16:9 — and the sliders are right there for anyone who
     * wants 1344x768 (1.75) instead.
     */
    /** ⚠ The most [ditFit] may grow a node's area: a new picture or ratio changes the shape, not the cost. */
    const val DIT_FIT_MAX_GROW = 1.25

    // ⭐ [most]: an area it never passes, however large [around] is ([gen2EditMaxPixels]): from 1024x1024 a 4:3 photo is 1280x960
    // without one and 1024x768 with 1024x1024, so a photo never sets a size that Run refuses.
    fun ditFit(aspect: Float, around: Res, most: Int? = null): Res {
        if (!aspect.isFinite() || aspect <= 0f) return around
        val want = kotlin.math.ln(aspect.toDouble())
        val area = (around.width.toDouble() * around.height).coerceAtLeast(1.0)
        val grid = (DIT_MIN..DIT_MAX step DIT_STEP).toList()
        // ⚠⚠ Every pair on the grid, scored by RATIO first. 25 candidates —
        // one per width, each with the single height nearest the ratio, because
        // a second height on the same width is strictly further from it.
        // ⚠⚠⚠ …but never more than [DIT_FIT_MAX_GROW] times the area the node renders. Ratio-first with no cap
        // sent an odd-shaped photo to the ONE pair that hits its exact ratio: a 1600x1536 picture (25:24) moved a
        // FLUX.2 edit set to 640x1152 to 1600x1536, 3.3x the pixels, and lmkd reaped the app at sampling (the
        // user's report 2026-10-23, "i definitely used smaller resolutions"). A picture changes the SHAPE; the
        // size stays the person's. 1.25 keeps the aspect picker's 4:3 at 1280x960 and 3:2 at 1344x896 from 1024².
        val candidates = grid.map { w -> Res(w, ditSnap((w / aspect).toInt())) }
            .let { all -> all.filter { it.width.toDouble() * it.height <= minOf(area * DIT_FIT_MAX_GROW, most?.toDouble() ?: Double.MAX_VALUE) }.ifEmpty { all } }
        // ⚠ Log ratio, matching `HarnessViewModel.autoFraming`'s `far`: it makes
        // 2:3 and 3:2 equally far from 1:1, which a plain difference does not.
        fun err(r: Res) = kotlin.math.abs(kotlin.math.ln(r.width.toDouble() / r.height) - want)
        val best = candidates.minOf(::err)
        // ⭐⭐ **Area breaks the tie, and on this grid the tie is usually real.**
        // 4:3 is EXACT at 1024x768, 1280x960, 1536x1152 and 2048x1536, so
        // picking the first would hand back a quarter of the pixels the node was
        // rendering. ⚠ The epsilon admits pairs that are equally good rather
        // than exactly equal — float error alone would split 1280x960 from
        // 1536x1152 and make the choice depend on rounding.
        return candidates
            .filter { err(it) <= best + 1e-4 }
            .minByOrNull { kotlin.math.abs(it.width.toDouble() * it.height - area) }
            ?: around
    }

    /**
     * ⭐ The largest size on the grid in the shape of [w]x[h] with at most [most] pixels, for a message that names one: 2048x1536 under 1216x1216
     * is 1408x1024. ⚠ Not [ditFit], which puts the exact ratio first and gives 1280x960 there: up to 4% off the shape is the same shape to the eye.
     */
    fun ditLargest(w: Int, h: Int, most: Int): Res {
        val want = kotlin.math.ln(w.toDouble() / h)
        val grid = DIT_MIN..DIT_MAX step DIT_STEP
        return grid.flatMap { a -> grid.map { b -> Res(a, b) } }
            .filter { it.width.toLong() * it.height <= most && kotlin.math.abs(kotlin.math.ln(it.width.toDouble() / it.height) - want) <= 0.04 }
            .maxByOrNull { it.width.toLong() * it.height } ?: ditFit(w.toFloat() / h, Res(w, h), most)
    }

    /** ⭐ What the backend checks for in a DiT package dir (`main.cpp`) — plus the tokenizer it loads for every type. */
    val DIT_REQUIRED = listOf("dit.safetensors", "llm.gguf", "vae.safetensors", "tokenizer.json")
    /** ⭐ Qwen Image 2.1's two DiTs — the 16 GB class's FP8 (alpha.4) and everyone else's Q4_0. */
    val QWEN21_FP8 = RemoteFile(HF + "unsloth/Qwen-Image-2.1-FP8/resolve/bb21a8ba7f0371c19ad1f72c82a5e8fc10f39939/Qwen-Image-2.1-FP8.safetensors", "dit.safetensors", 7_122_877_560L)
    val QWEN21_Q4 = RemoteFile(HF + "leejet/Qwen-Image-2.1-GGUF/resolve/0bca76da6edd8a18211e9717454615c1bbaaf6ed/qwen_image_2.1-Q4_0.gguf", "dit.gguf", 4_197_494_816L)
    /**
     * ⭐ Qwen Image 2.1 TURBO's DiT: the 8-step distillation (Qwen, 2026-10-09) as molbal's Q4_0: the
     * same 265 tensors, shapes and Q4_0 layers as [QWEN21_Q4] (header read 2026-10-14), so a drop-in.
     * ⚠ Not Abiray's Q4_0: it splits the MLP (`gate_layer`/`proj`), a different layout. `docs/DIT.md` §9b.
     */
    val QWEN21_TURBO_Q4 = RemoteFile(HF + "molbal/Qwen-Image-2.1-Turbo-GGUF/resolve/228f40ea1e6e55469369bcd15321358b561ef57d/qwen_image_2.1_turbo_Q4_0.gguf", "dit.gguf", 4_197_519_520L)
    /** ⭐ Qwen Image 2.1's files beside the DiT, the same for every build and for Turbo. */
    val QWEN21_SHARED = listOf(
        RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-8B-Instruct-GGUF/resolve/6398fcccbd940691854d2cffd85b435ed8eee4ca/Qwen_Qwen3-VL-8B-Instruct-Q4_0.gguf", "llm.gguf", 4_787_333_600L),
        RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-8B-Instruct-GGUF/resolve/6398fcccbd940691854d2cffd85b435ed8eee4ca/mmproj-Qwen_Qwen3-VL-8B-Instruct-f16.gguf", "llm_vision.gguf", 1_159_029_920L),
        RemoteFile(HF + "Qwen/Qwen3-VL-8B-Instruct/resolve/0c351dd01ed87e9c1b53cbc748cba10e6187ff3b/tokenizer.json", "tokenizer.json", 7_032_403L),
        RemoteFile(HF + "Comfy-Org/Qwen-Image-2.1/resolve/aacf31a6d48e707f352ecba714cee0680da3479b/vae/qwen_image_2.1_vae_bf16.safetensors", "vae.safetensors", 675_509_688L),
    )
    /**
     * ⭐ Turbo's small decoder on the 8s Gen 3, 8s Gen 4 and 7 Gen 4 ([ModelSpec.qwenOnSChip], [DitGpu.TAEQI21]): a file of the model there, so the
     * download, Repair and Delete are the model's own. ⚠ Pinned to one commit and checked by sha256: `main` can change under the app.
     */
    val QWEN21_TAE = RemoteFile(
        DitGpu.TAEQI21.url, DitGpu.TAEQI21.file, DitGpu.TAEQI21.bytes,
        sha256 = "6578b31cc5e336233a2c842eba61b56425bbcac97c7088705f7c7db93291887e",
    )
    /** ⭐ Qwen Image 2.1's package — a DiT of either build and the VLM's vision tower (`main.cpp`, 013). */
    val QWEN21_REQUIRED = listOf("dit.gguf", "llm.gguf", "llm_vision.gguf", "vae.safetensors", "tokenizer.json")
    /** ⭐ Qwen's parts beside its DiT, for an import whose DiT may be either format. */
    val QWEN21_PARTS = QWEN21_REQUIRED.drop(1)

    /**
     * ⭐⭐ A built-in DiT model's builds share a directory, and backend 014 loads a `dit.gguf` in preference to
     * `dit.safetensors`, so the build this phone does NOT run has its DiT deleted: a stray Q4_0 would shadow FP8 (Qwen
     * on a 16 GB phone; Klein 4B after the GPU switch is turned off, [DitGpu]) and a stray FP8 costs 4-7 GB for nothing.
     * ⚠ Only once this phone's build is whole: the switch flipped must not take the working build before its
     * replacement is down. ⚠ Only at the EXACT size this catalogue shipped: a user's own weights in that dir are
     * theirs. ⚠ Built-in dir only: an import's DiT is its weights.
     */
    fun reclaimObsolete(context: Context) {
        if (MINIMAX_H3_REF.dir(context) == MINIMAX_H3_REF.ownDir(context) && reclaimOldH3RefLora(MINIMAX_H3_REF.ownDir(context), MINIMAX_H3_REF.missingPreferred(context).isEmpty())) {
            android.util.Log.i("ModelCatalog", "reclaimed $H3_REF_LORA_OLD. $H3_REF_LORA replaces it")
        }
        byId("moss_image")?.let { spec ->
            if (spec.dir(context) == spec.ownDir(context) && reclaimOldMossLora(spec.ownDir(context), spec.missing(context).isEmpty())) {
                android.util.Log.i("ModelCatalog", "reclaimed ${spec.label} $MOSS_LORA. $MOSS_SFT_LORA replaces it")
            }
        }
        // ⭐ What an app closed between the two left behind ([ModelInstaller]): never under a backend that runs a mode.
        if (BackendProcess.launchedKey?.model?.let { MossModes.isSft(it) } != true) MossModes.oldWeights(context).forEach { it.delete() }
        for (id in SHARED_DIR_BUILDS) {
            val spec = byId(id) ?: continue
            if (spec.dir(context) != spec.ownDir(context) || spec.missingPreferred(context).isNotEmpty()) continue
            for (other in obsoleteDits(spec)) {
                val f = File(spec.ownDir(context), other.name)
                if (f.isFile && f.length() == other.bytes && f.delete()) {
                    android.util.Log.i("ModelCatalog", "reclaimed ${spec.label} ${other.name}. This phone's build is not it")
                }
            }
        }
    }

    /** ⭐ The DiT files of [spec]'s other builds that [reclaimObsolete] deletes once this phone's build is whole. */
    internal fun obsoleteDits(spec: ModelSpec, caps: DeviceProbe.Caps = DeviceProbe.caps()): List<RemoteFile> {
        val active = spec.buildFor(caps)?.files?.takeIf { it.isNotEmpty() } ?: spec.files
        val want = active.firstOrNull { it.name.startsWith("dit.") } ?: return emptyList()
        // ⚠ A GPU-route model keeps its FP8 under the Q4_0 the route runs: the GGUF is loaded first, so it shadows
        // nothing, and the switch turned off again runs FP8 at once instead of a 4 GB download.
        return spec.builds.flatMap { it.files }.filter {
            it.name.startsWith("dit.") && it.name != want.name && !(spec.gpu && it.name == ModelSpec.DIT_WEIGHTS)
        }.distinctBy { it.name to it.bytes }
    }

    /** The built-in models whose builds hold their DiT under different names in one folder ([reclaimObsolete]). */
    private val SHARED_DIR_BUILDS = listOf("qwen_image_2_1", "flux2_klein_4b", "z_image_turbo")

    /** ⭐ Krea 2 Turbo's package — a GGUF DiT, no vision tower (`main.cpp`, 014). */
    val KREA2_REQUIRED = listOf("dit.gguf", "llm.gguf", "vae.safetensors", "tokenizer.json")

    /**
     * ⭐⭐ Non-square output on a family whose graphs are frozen at 1024.
     *
     * ⚠⚠ **`aspect_ratio` is a DIFFERENT FEATURE from resolution, wearing a
     * similar name** (`docs/ROADMAP.md` §Resolution). A resolution patch
     * changes what the UNet graph *is* and binds at launch; this changes
     * nothing about the graph. The backend renders the full 1024² canvas and
     * reaches a non-1:1 output by inpainting a centered rectangle into it
     * (`RequestParser.hpp`, `aspect_pad_inpaint`), then cropping that rectangle
     * back out. ⇒ It is a REQUEST field: no patch, no relaunch, and **it is not
     * part of the context key**.
     *
     * ⚠ `1:1` is the identity and is deliberately first: the backend ignores an
     * `aspect_ratio` whose terms are equal, so sending it is the same as
     * sending nothing.
     *
     * ⭐ Squarest first. 9:7 and 5:3 were a tester's ask (2026-10-16, the user: both).
     */
    val ASPECTS = listOf("1:1", "9:7", "7:9", "4:3", "3:4", "3:2", "2:3", "5:3", "3:5", "16:9", "9:16")

    const val DEFAULT_ASPECT = "1:1"

    /** ⚠ Pure: `w:h` as a number, or null when it is not one. */
    fun ratioValue(ratio: String): Float? {
        val (a, b) = ratio.split(':').takeIf { it.size == 2 } ?: return null
        val w = a.trim().toFloatOrNull() ?: return null
        val h = b.trim().toFloatOrNull() ?: return null
        return if (w > 0f && h > 0f) w / h else null
    }

    /** ⚠ Pure: the [ASPECTS] entry [size] is (within 1%), or null: the DiT Shape row's current choice. */
    fun ratioOf(size: Res): String? {
        if (size.width <= 0 || size.height <= 0) return null
        val have = kotlin.math.ln(size.width.toDouble() / size.height)
        return ASPECTS.firstOrNull { r ->
            ratioValue(r)?.let { kotlin.math.abs(kotlin.math.ln(it.toDouble()) - have) < 0.01 } == true
        }
    }

    /**
     * ⚠⚠ **A SECOND COPY of arithmetic that lives in C++, and it has to be
     * exact.** `RequestParser.hpp` computes the target rectangle and
     * `Pipeline.hpp` crops to it; on the decomposed op path the crop never runs
     * (see [VaeDecodeNode]), so the app repeats the sum to know what to cut.
     * The two drifting apart is an off-centre or wrongly-sized picture with
     * nothing reporting it.
     *
     * ⇒ Mirrors the backend line for line: long edge pinned to the canvas, the
     * short edge floored to a multiple of 8, a floor of 8, and **equal terms
     * meaning "no crop"** — the C++ guards on `!(rw == rh)`.
     *
     * Returns null when [ratio] is not `w:h`, has a non-positive term, or is
     * square. All three are "render the plain canvas", which is what the
     * backend does with them too.
     */
    fun aspectTarget(ratio: String, canvas: Res): Res? {
        val colon = ratio.indexOf(':').takeIf { it >= 0 } ?: return null
        val rw = ratio.substring(0, colon).trim().toIntOrNull() ?: return null
        val rh = ratio.substring(colon + 1).trim().toIntOrNull() ?: return null
        if (rw <= 0 || rh <= 0 || rw == rh) return null
        // ⚠ `canvas.width` on both branches, matching the C++ literal 1024 --
        // the backend forces a SQUARE canvas for these families, so there is
        // only one edge length in play.
        val edge = canvas.width
        return if (rw >= rh) {
            Res(edge, (((edge.toDouble() * rh) / rw).toInt() / 8 * 8).coerceAtLeast(8))
        } else {
            Res((((edge.toDouble() * rw) / rh).toInt() / 8 * 8).coerceAtLeast(8), edge)
        }
    }

    /**
     * ⭐⭐ The samplers the backend implements, and the ONLY legal values of a
     * `scheduler` param.
     *
     * ⚠⚠ **Mirrors `backend-src/src/Pipeline.hpp`'s chain of comparisons, and
     * an unknown string there falls through to `dpm` in silence** — it is not
     * rejected. So a free-text field would let a typo render with the wrong
     * sampler and report success, which is why the widget carries these as
     * [Widget.options] chips rather than as text.
     *
     * ⚠ Order is deliberate: [DEFAULT_SCHEDULER] first, then the ancestral and
     * Karras variants, then `lcm`. It is the order the chips are drawn in.
     */
    val SCHEDULERS: List<String> by lazy {
        SAMPLERS.flatMap { (id, _) -> SCHEDULES.map { (sfx, _) -> joinScheduler(id, sfx) } }.distinct()
    }

    /**
     * ⭐⭐ The samplers a FAMILY's backend actually distinguishes.
     *
     * ⚠⚠ Anima's `makeScheduler` reads exactly one bit: `euler` is the
     * deterministic flow-match sampler and EVERY other string is the ancestral
     * one. Offering the SD ids there would be many names for one sampler,
     * and Karras means nothing on flow-match. ⇒ Two, named for what they do.
     * ⭐ The DiT families take the engine's own samplers by name (backend 029,
     * GitHub #19): [DIT_SAMPLERS], and since engine ABI 108 (`dit/032`, a tester's wish
     * 2026-10-19) Karras and Exponential too ([DIT_SCHEDULERS]). ⚠ Not Wan (its video
     * request has no schedule).
     */
    fun schedulersFor(family: Family): List<String> = when {
        family == Family.ANIMA -> listOf("euler", "euler_a")
        family == Family.WAN -> DIT_COMMON_SAMPLER_IDS
        // ⭐ H3 Image alone has the spectral sampler ([H3_SPECTRAL]).
        family == Family.H3IMAGE -> DIT_SCHEDULERS + H3_SPECTRAL
        family.dit -> DIT_SCHEDULERS
        else -> SCHEDULERS
    }

    /** ⭐ The DiT samplers, each with the schedules ([DIT_SCHEDULES]) the engine takes since ABI 108. */
    val DIT_SCHEDULERS: List<String> by lazy {
        DIT_COMMON_SAMPLER_IDS.flatMap { id -> DIT_SCHEDULES.map { (sfx, _) -> joinScheduler(id, sfx) } }.distinct()
    }

    /**
     * ⭐⭐ The SD samplers, named the way every other SD tool names them (`local-dream`'s
     * picker: names plus a schedule). ⭐ DPM++ 3M and 3M SDE since backend 029 (GitHub #19:
     * "Pony Realism's creator recommends DPM++ 3M"): the solver's third order was there and
     * never selected; the SDE branch at that order is diffusers'.
     *
     * ⚠ The stored param is still ONE wire value ([joinScheduler]), so a saved workflow, a
     * plugin manifest and a bug report all carry what the backend receives.
     */
    val SAMPLERS: List<Pair<String, String>> = listOf(
        "dpm" to "DPM++ 2M",
        "dpm_sde" to "DPM++ 2M SDE",
        "dpm3" to "DPM++ 3M",
        "dpm3_sde" to "DPM++ 3M SDE",
        // ⭐ GitHub #121 (an SDXL model made for it): k-diffusion's single-step DPM++ SDE, backend 058. ⚠ Two model calls
        // a step but the last, so twice the time of the others, said in its name like Heun's.
        "dpmpp_sde" to "DPM++ SDE (2x slower)",
        "euler_a" to "Euler A",
        "euler" to "Euler",
        "lcm" to "LCM",
        // ⭐ Backend 060: LCM's step on the trailing timesteps, 999/749/499/249 at 4 steps, the list DMD2 was trained on
        // and its model card runs (plain LCM gives 999/759/499/259). Like LCM, no schedule of its own.
        LCM_TRAILING to "LCM Trailing (DMD2)",
    )

    /** ⭐ Backend 060's LCM on trailing timesteps ([SAMPLERS]). */
    const val LCM_TRAILING = "lcm_trailing"

    /**
     * ⭐⭐ The sigma SCHEDULES, as a suffix on the wire (`dpm3_sde_exponential`). "Exponential"
     * is what turbo / hyper SDXL checkpoints recommend (GitHub #19, 2026-10-14) — a schedule,
     * like Karras, not a sampler; backend 029 runs it on DPM, Euler and Euler A.
     */
    val SCHEDULES: List<Pair<String, String>> = listOf(
        "" to "Normal",
        "_karras" to "Karras",
        "_exponential" to "Exponential",
    )

    /**
     * ⭐ The DiT engine's schedules: [SCHEDULES] plus SGM Uniform and Bong Tangent (testers' wishes, 2026-10-20, the
     * user's call: every DiT model). stable-diffusion.cpp already knows both names (`str_to_scheduler`); backend 039
     * passes the suffixes through. ⚠ Not on the SD samplers: their backend has neither. ⭐ Simple and Beta too
     * (ComfyUI's names, a tester's wish for MOSS-Image, 2026-10-22): the ABI 108 engine knows both, backend 043.
     */
    val DIT_SCHEDULES: List<Pair<String, String>> = SCHEDULES + listOf(
        "_sgm_uniform" to "SGM Uniform",
        "_bong_tangent" to "Bong Tangent",
        "_simple" to "Simple",
        "_beta" to "Beta",
        // ⭐ GitHub #111 (a reader's wish; the user's call 2026-11-14: schedules, no new samplers), engine `dit/097`, backend
        // 057: ComfyUI's Linear Quadratic (made for Mochi: half its steps near full noise, murky at 4 to 8 steps), RES4LYF's
        // Beta57 (beta with alpha 0.5, beta 0.7) and Radiance Shift. Sigmas match ComfyUI's Python to 5e-7.
        "_linear_quadratic" to "Linear Quadratic",
        "_beta57" to "Beta57",
        "_radiance_shift" to "Radiance Shift",
    )

    /**
     * ⭐ The DiT engine's samplers by its own names (stable-diffusion.cpp), the ones backend 029
     * passes through; anything else renders with Euler. Heun runs the model twice a step.
     */
    val DIT_SAMPLERS: List<Pair<String, String>> = listOf(
        "euler" to "Euler",
        "euler_a" to "Euler A",
        "heun" to "Heun (2x slower)",
        "dpm++2m" to "DPM++ 2M",
        "dpm++2m_sde" to "DPM++ 2M SDE",
        "er_sde" to "ER-SDE",
        "res_multistep" to "Res Multistep",
        "ipndm" to "iPNDM",
        "lcm" to "LCM",
        H3_SPECTRAL to "Euler Spectral",
    )

    /** Every DiT sampler name the app knows (to recognise and label a stored value). */
    val DIT_SAMPLER_IDS: List<String> = DIT_SAMPLERS.map { it.first }

    /**
     * ⭐ H3 Image's spectral sampler (engine `dit/102` + `dit/104`, the user's call 2026-11-22: "ship as an option"):
     * Euler, with the noise above a frequency cutoff re-drawn on the middle steps. The request carries it, so a switch
     * needs no relaunch. An engine before `dit/104` does not know the name and falls back to the model's default sampler.
     * No schedule of its own ([schedulesSupported]). Offered by [schedulersFor] for [Family.H3IMAGE] only.
     */
    const val H3_SPECTRAL = "h3_spectral"

    /** The samplers every DiT family takes: all but the one family's own. */
    val DIT_COMMON_SAMPLER_IDS: List<String> = DIT_SAMPLER_IDS - H3_SPECTRAL
    const val DIT_DEFAULT_SAMPLER = "euler"

    /**
     * ⚠ LCM has no schedule of its own to change — the backend's LCM scheduler ignores both
     * (upstream guards the same: `karrasSupported = baseId != "lcm"`), and DiT samplers take none.
     */
    fun schedulesSupported(base: String) = base != "lcm" && base != LCM_TRAILING && base != H3_SPECTRAL && (SAMPLERS.any { it.first == base } || base in DIT_SAMPLER_IDS)

    /** ⚠ Kept for its callers: Karras is one of the schedules. */
    fun karrasSupported(base: String) = schedulesSupported(base)

    /** `"dpm_sde_karras"` -> `("dpm_sde", "_karras")`; a DiT id comes back whole with `""`. */
    fun splitScheduler(value: String): Pair<String, String> {
        if (value in DIT_SAMPLER_IDS && SAMPLERS.none { it.first == value }) return value to ""
        val sfx = DIT_SCHEDULES.map { it.first }.filter { it.isNotEmpty() }.firstOrNull { value.endsWith(it) } ?: ""
        val base = value.removeSuffix(sfx)
        // ⚠ An unrecognised base falls back to the default rather than being
        // passed through: the backend would silently treat it as `dpm`, and a
        // picker showing nothing selected is how that stays invisible.
        return if (SAMPLERS.any { it.first == base } || base in DIT_SAMPLER_IDS) base to sfx
        else DEFAULT_SCHEDULER to ""
    }

    /** The inverse. ⚠ Drops the schedule where the sampler has none. */
    fun joinScheduler(base: String, schedule: String): String =
        if (schedule.isNotEmpty() && schedulesSupported(base)) base + schedule else base

    /** ⚠ The old Karras-flag form, for its callers. */
    fun joinScheduler(base: String, karras: Boolean): String = joinScheduler(base, if (karras) "_karras" else "")

    /** ⭐ A sampler id's name, without its schedule (`dpm3` -> "DPM++ 3M"); the Results filter's sampler list (#117). */
    fun samplerName(base: String): String =
        SAMPLERS.firstOrNull { it.first == base }?.second ?: DIT_SAMPLERS.firstOrNull { it.first == base }?.second ?: base

    /** How a wire value should read on screen, e.g. `"DPM++ 2M SDE Karras"`. */
    fun schedulerLabel(value: String): String {
        if (value in DIT_SAMPLER_IDS) DIT_SAMPLERS.firstOrNull { it.first == value }?.let {
            if (SAMPLERS.none { s -> s.first == value }) return it.second
        }
        val (base, sfx) = splitScheduler(value)
        val name = SAMPLERS.firstOrNull { it.first == base }?.second
            ?: DIT_SAMPLERS.firstOrNull { it.first == base }?.second ?: base
        val sched = DIT_SCHEDULES.firstOrNull { it.first == sfx && sfx.isNotEmpty() }?.second
        return if (sched != null) "$name $sched" else name
    }

    /**
     * ⚠⚠ **The backend's own default** — `RequestParser.hpp` reads
     * `json.value("scheduler", "dpm")`. Named here so the app's default and the
     * backend's cannot drift: before the `scheduler` field was sent at all,
     * every render in this app silently used this value, including checkpoints
     * whose author specified something else.
     */
    const val DEFAULT_SCHEDULER = "dpm"

    /**
     * ⚠ The sampler node's own defaults, named here because [ModelSpec] now
     * carries per-checkpoint overrides of them and the two must agree. 20/7.5
     * is DreamUI's default too.
     *
     * ⚠ The bounds are the widget's, and a `config.json` value outside them is
     * clamped rather than refused — an author who writes 60 steps meant "a lot",
     * and the slider cannot express it.
     */
    const val DEFAULT_STEPS = 20
    const val DEFAULT_CFG = 7.5
    /** ⚠ To the slider's end: 55 saved as a model's default came back as 50. */
    val STEPS_RANGE = 1..STEPS_MAX
    val CFG_RANGE = 1.0..20.0

    /**
     * xororz's QNN builds — the upstream local-dream publishes against.
     *
     * ⚠ **Two repositories, not one.** SDXL lives in `sdxl-qnn`; assuming one
     * base URL is how a catalogue with a second family produces 404s that look
     * like network trouble.
     */
    const val SD15_BASE_URL = "https://huggingface.co/xororz/sd-qnn/resolve/64d16039e0c3a71d3c5db1faccc090faae93cb28/"
    const val SDXL_BASE_URL = "https://huggingface.co/xororz/sdxl-qnn/resolve/ead90f4635e21e7412b8200a5efd220b0193beeb/"
    const val ANIMA_BASE_URL = "https://huggingface.co/xororz/anima-qnn/resolve/69016e97f681a6de9aa34e55222c2ba697b7ec8e/"

    /**
     * ⚠ Every checkpoint is published as `_8gen1` / `_8gen2` / `_min`, and we
     * take `_8gen2` — the v73 context, which newer HTPs run forward.
     *
     * ⚠⚠ This is NOT yet a device decision, and it must become one. The APK
     * stages **V79 QNN libs only** (`tools/stage_backend.ps1`), so it already
     * runs on exactly one phone; shipping a `_min` archive to a chip whose
     * runtime libraries are absent would fail either way. ⇒ The archive tier and
     * the staged-library tier have to be lifted together —
     * `../LocalDream/docs/DEVICE-SUPPORT.md` has the real rule, and
     * The device-tier half is what is still open; `notes/PROGRESS.md` tracks it.
     */
    const val TIER = "_8gen2"

    /**
     * ⭐⭐ The three ways xororz publishes every SD 1.5 checkpoint, and what
     * each one demands of the HTP. Only the graph config differs — same
     * weights, same pictures.
     *
     * ⚠⚠ A QNN context runs **forward only**. An 8 Gen 1 has the full 8 MB of
     * VTCM but a **v69** HTP, so it cannot load the v73 `_8gen2` build at all;
     * before `_8gen1` was used such a chip fell all the way to `_min` and gave
     * up three quarters of its VTCM for want of an arch, at roughly 2.5× the
     * time per image.
     */
    const val TIER_8GEN1 = "_8gen1"
    const val TIER_MIN = "_min"
    private const val ARCH_8GEN2 = 73
    private const val ARCH_8GEN1 = 69
    private const val ARCH_MIN = 68

    /**
     * ⚠⚠ SDXL is published `_8gen3` ONLY — there is no `_8gen2` SDXL archive to
     * choose. That is a v75 context, so an 8 Gen 2 cannot load one at all, which
     * is why every SDXL entry carries `minHtpArch = 75` and why upstream
     * restricts SDXL to 8 Gen 3 and newer. The arch gate doubles as a rough
     * memory gate.
     */
    const val SDXL_TIER = "_8gen3"

    /**
     * What `--type sd15npu` needs before it will start.
     *
     * ⚠ SD1.5-shaped and hardcoded, which is correct exactly while every entry
     * in [all] is [Family.SD15]. It becomes per-family with the first SDXL
     * entry -- `docs/MODELS.md` §3 step 2 -- and deliberately NOT before, so
     * step 1 changes no behaviour it cannot be blamed for.
     *
     * ⚠ `vae_encoder.bin` is required HERE though DreamUI treats it as optional:
     * `vae_encode` and both img2img routes are graph edges in this app
     * (`docs/ARCHITECTURE.md` §3), so a model without it is one whose nodes fail
     * at run time rather than at install time.
     */
    val SD15_REQUIRED = listOf(
        "tokenizer.json", "clip_v2.mnn", "pos_emb.bin", "token_emb.bin",
        "unet.bin", "vae_decoder.bin", "vae_encoder.bin",
    )

    /** ⭐ SD 1.5 Swap: SD 1.5's files plus the template's LoRA target order. */
    val SD15_SWAP_REQUIRED = SD15_REQUIRED + TemplateLora.TARGETS_FILE

    /**
     * ⚠⚠ SDXL's CLIP side is **two encoders**, each with its own embedding
     * tables — not the single `clip_v2.mnn` SD 1.5 uses. And
     * `clip_2.mnn.weight` is CLIP-G's EXTERNAL weight file: MNN splits the
     * bigger encoder into graph plus weights, and `clip_2.mnn` will not load
     * without it. Dropping it leaves an install that passes every size check
     * and fails at the first prompt.
     *
     * ⚠ The list is the backend's own (`main.cpp`, `--type sdxl`), plus that
     * weight file, plus `vae_encoder.bin` — required HERE though DreamUI treats
     * it as optional, because img2img is a graph edge in this app.
     */
    val SDXL_REQUIRED = listOf(
        "tokenizer.json",
        "clip.mnn", "pos_emb.bin", "token_emb.bin",
        "clip_2.mnn", "clip_2.mnn.weight", "pos_emb_2.bin", "token_emb_2.bin",
        "unet.bin", "vae_decoder.bin", "vae_encoder.bin",
    )

    /** ⭐ SDXL Swap: SDXL's files plus the LoRA target list the packer cannot do without. */
    val SDXL_SWAP_REQUIRED = SDXL_REQUIRED + TemplateLora.TARGETS_FILE

    /**
     * ⭐⭐ A CATALOGUE SDXL Swap v2: also its 462-token marker and its feature list.
     * ⚠⚠ The installer extracts ONLY [ModelSpec.wanted] files, and without
     * `qnn_context.txt` the backend reads a 462-token UNet as xororz's 77 —
     * so a download would have been a model that cannot render. Imports keep
     * [SDXL_SWAP_REQUIRED]: they bring their own folder.
     */
    val SDXL_SWAP_V2_REQUIRED =
        SDXL_SWAP_REQUIRED + CustomModels.LONG_CONTEXT_FILE + "swap_features.json"

    /**
     * ⭐ What `--type anima` needs — the backend's own list (`main.cpp`,
     * `createPipeline`), plus `vae_encoder.bin` for the reason SDXL's has it.
     *
     * ⚠⚠ `tokenizer.json` here is QWEN's, not CLIP's; `tokenizer_t5.json` is what
     * the prompt is counted against. ⚠ No `pos_emb.bin` — the Qwen encoder uses
     * RoPE — and no patches: the DiT is compiled at 1024.
     */
    val ANIMA_REQUIRED = listOf(
        "tokenizer.json", "tokenizer_t5.json", "token_emb.bin",
        "clip.bin", "unet_part1.bin", "unet_part2.bin",
        "vae_decoder.bin", "vae_encoder.bin",
    )

    /** ⚠ Under [ModelStorage.root] — the person may have moved it to `Download/Nightmare`. */
    fun root(context: Context): File = File(ModelStorage.root(context), "models")

    /** Where a part-downloaded archive lives. ⚠ Not the model dir: a stray zip there reads as a model. */
    fun downloads(context: Context): File =
        // ⚠ Beside the models, so the finished file RENAMES into place rather
        // than copying across mounts.
        File(ModelStorage.root(context), "downloads")

    // ---- prompts ---------------------------------------------------------
    // ⭐⭐ Model parameters rather than UI copy, and **`local-dream`'s own, id
    // for id** (`../LocalDream/local-dream/.../data/Model.kt`, `codeDefaults`).
    //
    // ⚠⚠ These were DreamUI's until 2026-09-12, and DreamUI had collapsed
    // upstream's per-model text into two shared negatives and one anime prompt
    // — a simplification that costs exactly what CLAUDE.md warns DreamUI's
    // simplifications cost. It did not show while nothing READ them; now a new
    // graph opens on this text, so a checkpoint tuned for chibi opening on a
    // generic "detailed face" prompt is what the user sees first. The user's
    // call, 2026-09-12: copy upstream verbatim.
    //
    // ⚠ Verbatim also means a picture that differs from local-dream's on the
    // same checkpoint is a difference in the RUNTIME rather than in what was
    // asked for — the reason the old ones were copied from DreamUI unchanged.

    /** ⚠ Upstream's one anime negative, shared by its three SD 1.5 anime models and Illustrious. */
    /**
     * ⭐ A searchable style word for a catalogue model — the Models search box
     * finds "anime" checkpoints by the anime negative they all share, since no
     * tag list exists to search (2026-10-05).
     */
    fun styleWords(spec: ModelSpec): String = if (spec.negative == NEG_ANIME) "anime" else ""

    /** ⭐ What kind of picture a checkpoint is for, as the Models search knows it: "anime", "realistic" or neither. */
    fun lookWords(spec: ModelSpec): String = when {
        spec.family == Family.ANIMA || spec.family == Family.ANIMA_DIT -> "anime"
        spec.negative == NEG_ABSOLUTE || spec.negative == NEG_CHILLOUT || spec.prompt == P_CYBERREALISTIC -> "realistic photo"
        else -> styleWords(spec)
    }

    /** ⚠ A flow saved with an older wording must still read as ours: that wording goes to `LEGACY_RECIPE_TEXT`. */
    internal const val NEG_ANIME =
        "lowres, bad anatomy, bad hands, missing fingers, extra fingers, " +
            "bad arms, missing legs, missing arms, poorly drawn face, bad face, " +
            "fused face, cloned face, three crus, fused feet, fused thigh, " +
            "extra crus, ugly fingers, horn, realistic photo, huge eyes, worst face, " +
            "long fingers, disconnected limbs,"

    /** ⚠ AnythingV5 and CuteYukiMix share it upstream; QteaMix does NOT (it is chibi). */
    private const val P_ANIME_GIRL =
        "masterpiece, best quality, 1girl, solo, cute, white hair,"
    /** ⚠ Shared by the two made for portraits of people. */
    private const val P_PORTRAIT =
        "RAW photo, best quality, realistic, photo-realistic, masterpiece, " +
            "1girl, upper body, facing front, portrait, white shirt"
    private const val P_QTEA =
        "chibi, best quality, 1girl, solo, cute, pink hair,"

    // ⚠ A negative per photographic checkpoint, not one shared constant: upstream
    // gives AbsoluteReality 22 tags about photo realism and ChilloutMix a shorter
    // list about skin. Collapsing them was DreamUI's loss, not a tidy-up.
    /** ⚠ Shared by AbsoluteReality and its inpainting checkpoint — one text, two entries. */
    private const val P_ABSOLUTE = "masterpiece, best quality, ultra-detailed, realistic, 8k, a cat on grass,"

    /**
     * ⚠ The same tags with NO SUBJECT, for the inpaint checkpoint — the user's
     * call, 2026-09-23: *"for inpaint flows, remove cat on a grass from default
     * prompt"*. An inpaint prompt describes what goes IN the masked area, and a
     * cat that has to be deleted first is the [Family.prompt] rule's complaint.
     */
    private const val P_ABSOLUTE_INPAINT = "masterpiece, best quality, ultra-detailed, realistic, 8k,"

    private const val NEG_ABSOLUTE =
        "worst quality, low quality, normal quality, poorly drawn, lowres, " +
            "low resolution, signature, watermarks, ugly, out of focus, error, " +
            "blurry, unclear photo, bad photo, unrealistic, semi realistic, " +
            "pixelated, cartoon, anime, cgi, drawing, 2d, 3d, censored, duplicate,"
    private const val NEG_CHILLOUT =
        "paintings, cartoon, anime, lowres, bad anatomy, bad hands, text, error, " +
            "missing fingers, extra digit, cropped, worst quality, low quality, " +
            "normal quality, jpeg artifacts, signature, watermark, username, " +
            "skin spots, acnes, skin blemishes"

    /**
     * ⭐⭐ **Every checkpoint the app knows about** — ours plus the user's.
     *
     * ⚠⚠ This is what [byId] reads, and that is the whole reason
     * [CustomModels] merges in here rather than being a list the picker knows
     * about separately. `backendTypeOf` falls back to `sd15npu` for an
     * unknown id, so a custom SDXL model missing from THIS list would launch
     * the backend `--type sd15npu` and render 512 in silence.
     *
     * ⚠ Order: **SD 1.5 first, then SDXL**, with [V1_MODEL] at the head because
     * it is v1's default, and imported models last. SD 1.5 first is not
     * alphabetical tidiness — an SDXL entry is ~3.7 GB against ~1 GB and needs
     * a newer chip, so the cheap, universally-runnable ones belong where a
     * user's eye lands first. ⚠ The picker re-sorts anyway (installed first,
     * per family), so this order is the *curator's*, not the screen's.
     *
     * ⚠ Not stable across a [CustomModels.scan] — by design.
     */
    val all: List<ModelSpec>
        get() {
            // ⚠⚠ Memoised on the scan's list IDENTITY (`CustomModels.scan`
            // replaces it, never mutates it): [byId] is called during
            // composition, and rebuilding ~60 specs per call was 5% of the main
            // thread in the 2026-10-05 capture.
            val reg = CustomModels.registered
            // ⚠ …and on the list's own: the five are other files once an old Snapdragon's NPU has been measured ([builtInFor]).
            val own = builtIn
            allMemo?.let { (o, r, a) -> if (r === reg && o === own) return a }
            return (own + reg).also { allMemo = Triple(own, reg, it) }
        }

    @Volatile private var allMemo: Triple<List<ModelSpec>, List<ModelSpec>, List<ModelSpec>>? = null

    /**
     * ⭐⭐ The ids that are ON THE PHONE, cached so a caller with no
     * `Context` can still prefer an installed checkpoint.
     *
     * ⚠ [UpscalerCatalog.installedIds]'s shape exactly, for its reason: a
     * recipe is built from half a dozen call sites that have no context to
     * hand, and threading one through every builder to answer "is this
     * downloaded?" would be a lot of plumbing for one question.
     *
     * ⚠ Empty until [refreshInstalled] runs, so a caller must degrade to the
     * full catalogue rather than to "nothing is installed".
     */
    @Volatile
    var installedIds: List<String> = emptyList()
        // ⚠ `internal`, not `private`: `RecipeModelTest` sets it directly rather
        // than writing a gigabyte of fixture to disk, since this cache is the
        // only thing `Workflows.ctxKeyParams` reads. Nothing outside the module
        // can write it.
        internal set

    /** ⚠ Call after anything that installs, imports or deletes a checkpoint. */
    fun refreshInstalled(context: Context) {
        installedIds = all.filter { it.installed(context) }.map { it.id }
    }

    /**
     * ⭐⭐ The checkpoints WE publish — the catalogue proper.
     *
     * ⚠ Distinct from [all], which also carries whatever [CustomModels.scan]
     * last found on disk. Anything reasoning about **downloads or device
     * support in general** wants this one: a custom model has no archive and
     * makes no arch claim, so counting it among "models this phone can run"
     * answers a question about our catalogue with a fact about the user's
     * import.
     *
     * ⚠ It is also the collision set. A custom directory whose name matches an
     * id here is skipped by the scan, because [byId] returns the first match
     * and a shadowed built-in would point its downloads at the user's files.
     */
    // ⚠ `by lazy`, not a getter (it rebuilt the list per call) and not a plain
    // val (it would read the lists below before they are initialised).
    val builtIn: List<ModelSpec> get() = if (DeviceProbe.noNpu()) builtInOnCpu else builtInOnNpu

    /** ⭐ The list as a phone of [caps] has it: without a usable NPU the five of [SD15_CPU_BYTES] are their MNN files ([onCpu]). */
    fun builtInFor(caps: DeviceProbe.Caps): List<ModelSpec> = if (caps.noNpu) builtInOnCpu else builtInOnNpu

    private val builtInOnCpu: List<ModelSpec> by lazy { builtInOnNpu.map(::onCpu) }

    private val builtInOnNpu: List<ModelSpec> by lazy {
        sd15Models + swapModels + sdxlModels + plainSdxlModels +
            // ⚠ An entry whose archive size is not known yet (still uploading) is
            // not offered: `missing()` checks exact sizes, so it could not install.
            sdxlSwapModels.filter { m -> m.builds.all { it.bytes > 0 } } +
            communityModels + animaModels + ditModels
    }

    /** ⚠ Kept as its own list so a family can be counted, filtered and tested. */
    /**
     * One of xororz's SD 1.5 checkpoints, in all three published tiers.
     *
     * ⚠ Ordered best-first, which is [ModelSpec.buildFor]'s contract: `_8gen2`
     * is the fastest build any device that can take it should get, and `_min`
     * is the one that runs anywhere.
     */
    private fun sd15(
        id: String, label: String, stem: String,
        bytes8gen2: Long, bytes8gen1: Long, bytesMin: Long,
        prompt: String, negative: String,
    ) = ModelSpec(
        id = id,
        label = label,
        builds = listOf(
            Build(TIER, "${stem}_qnn2.28$TIER.zip", bytes8gen2, ARCH_8GEN2, 8),
            Build(TIER_8GEN1, "${stem}_qnn2.28$TIER_8GEN1.zip", bytes8gen1, ARCH_8GEN1, 8),
            Build(TIER_MIN, "${stem}_qnn2.28$TIER_MIN.zip", bytesMin, ARCH_MIN, 2),
        ),
        prompt = prompt,
        negative = negative,
    )

    /**
     * ⭐⭐ `Lykon/absolute-reality-1.6525-inpainting` — a 9-channel inpainting
     * UNet, listed among the SD 1.5 models as an ordinary checkpoint (the
     * user's call, 2026-09-19). An inpaint node naming it gets true inpainting,
     * where the model SEES the hole it fills; any other node gets the whole
     * frame repainted, i.e. text- and image-to-image. The backend decides from
     * its UNet (`backend-patches/006`), so nothing in the UI asks.
     *
     * ⚠⚠ The QAIRT **2.28** rebuild (`fix228c`), from DreamUI, and ONLY that
     * one: measured equal to the 2.49 build in quality (`extreme_frac` 0.0318
     * vs 0.0304 at 512², 0.0576 vs 0.0579 at 512×768) and it carries no fp16
     * stamp, so it is the build meant to load on the chips 2.49 is refused by
     * (`../LocalDream/docs/MODEL-SUPPORT.md` §4). ⚠ Proven on v79 only — no
     * chip that genuinely lacks fp16 has loaded it yet.
     *
     * ⚠ Sizes: `_8gen2` is 512 + 512×768 (the portrait patch is its own 5.8 MB
     * archive, cut against THIS `unet.bin`). `_min` is 512 alone — its patches
     * exist but measured 10.8 min per image, so they are not published. 768×512
     * is built and quality-equal but withheld at 21.7 s against 9.3 s on 2.49.
     *
     * ⚠ Self-contained: its CLIP and VAE are NOT xororz's AbsoluteReality's
     * (0/196 and 0/248 tensors bit-identical, measured in DreamUI), so nothing
     * is shared with that entry.
     */
    private val absrealityInpaint = ModelSpec(
        id = "absreality_inpaint",
        label = "AbsoluteReality Inpaint",
        builds = listOf(
            Build(
                TIER, "AbsoluteRealityInpaint_qnn2.28fix228c$TIER.zip", 1_232_146_314L, ARCH_8GEN2, 8,
                extras = listOf("AbsoluteRealityInpaint_qnn2.28fix228c_res512x768$TIER.zip" to 5_841_671L),
            ),
            // ⚠ No `_8gen1`: only xororz publishes that tier, so an 8 Gen 1
            // takes `_min` here, as it does in DreamUI.
            Build(TIER_MIN, "AbsoluteRealityInpaint_qnn2.28fix228c$TIER_MIN.zip", 1_298_100_138L, ARCH_MIN, 2),
        ),
        // ⚠ Its BASE's starter text, not DreamUI's negative-only entry. There it
        // was an inpaint-only model; here it also does text to image, and an
        // empty prompt cleared the box when a node was switched onto it.
        prompt = P_ABSOLUTE_INPAINT,
        negative = NEG_ABSOLUTE,
        backendType = SD15_NPU_INPAINT,
        baseUrl = "https://huggingface.co/AbrahamPJ/absolutereality-inpainting-qnn/resolve/main/",
    )

    /**
     * ⭐⭐ The SD 1.5 Swap tab's defaults — the user's pick, 2026-09-30 (Anything V5
     * added 2026-10-01): one realistic, two anime, converted in npuforge as *SD1.5 Swap* and hosted at
     * [SWAP_BASE_URL]. ⚠⚠ Converted ON the S25, so the UNet and VAE contexts are
     * v79 builds (npuforge compiles for the device's own arch), for the 8 Elite and newer.
     * ⭐ Since 2026-12-24 the same three checkpoints also have two v73 builds, made by npuforge's PC kit
     * (`_v3_`: LoRA, ControlNet, IP-Adapter): one for the 8s Gen 4, which has no fp16, and one for the 8 Gen 2 up to
     * the 8 Gen 3. Before, those phones had the ControlNets and no built-in model to use them on.
     */
    // ⭐ **Swap v2** since 1.6.065 (IP-Adapter inputs, `docs/MODELS-SWAP.md` §10): the same CLIP/VAE,
    // a v2 UNet converted on the S25 and `ip_targets.json`. ⚠ A v1 copy already installed stays
    // "installed" (the required files are all there) and renders as before; only a reference
    // picture asks for a re-download ([SwapInputs.resolve]).
    val swapModels: List<ModelSpec> = listOf(
        swapModel(
            "absolutereality_swap", "AbsoluteReality Swap",
            "absolutereality_v181_swap_v2_v79.zip", 1_309_413_181L,
            "absolutereality_v181_swap_v3", noFp16Bytes = 1_223_290_758L, v73Bytes = 1_308_242_596L,
            prompt = P_ABSOLUTE, negative = NEG_ABSOLUTE,
        ),
        swapModel(
            "cuteyukimix_swap", "CuteYukiMix Swap",
            "cuteyukimix_swap_v2_v79.zip", 1_309_413_181L,
            "cuteyukimix_swap_v3", noFp16Bytes = 1_223_290_758L, v73Bytes = 1_308_226_207L,
            prompt = P_ANIME_GIRL, negative = NEG_ANIME,
        ),
        // ⭐ The user's pick, 2026-10-01: Anything V5 (Yuno779), npuforge's own export
        // zip hosted unchanged (it is what the user imported; same 9 files, v2).
        swapModel(
            "anything_v5_swap", "Anything V5 Swap",
            "anything_v5_swap_v2_v79.zip", 1_309_614_404L,
            "anything_v5_swap_v3", noFp16Bytes = 1_223_290_758L, v73Bytes = 1_308_230_303L,
            prompt = P_ANIME_GIRL, negative = NEG_ANIME,
        ),
    )

    private fun swapModel(
        id: String, label: String, archive: String, bytes: Long,
        /** ⭐ The PC-made builds' name, before the tier. */
        pcName: String, noFp16Bytes: Long, v73Bytes: Long,
        prompt: String, negative: String,
    ) = ModelSpec(
        id = id,
        label = label,
        // ⚠ [ModelSpec.buildFor] takes the first that runs, best first. The 8s Gen 4 is v73 with 8 MB, so by arch it passes the
        // last build's gate too: [Build.needsFp16] is what keeps that one, which its NPU refuses at load, away from it.
        builds = listOf(
            Build(TIER_DIT, archive, bytes, DIT_MIN_ARCH, 8),
            Build(TIER_SWAP_NO_FP16, "$pcName$TIER_SWAP_NO_FP16.zip", noFp16Bytes, DIT_MIN_ARCH, 8, noFp16MinArch = 73),
            Build(TIER_SWAP_V73, "$pcName$TIER_SWAP_V73.zip", v73Bytes, 73, 8, needsFp16 = true),
        ),
        family = Family.SD15_SWAP,
        requiredFiles = SD15_SWAP_REQUIRED,
        prompt = prompt,
        negative = negative,
        baseUrl = SWAP_BASE_URL,
    )

    const val SWAP_BASE_URL = "https://huggingface.co/AbrahamPJ/nightmare-sd15-swap-models/resolve/main/"

    /**
     * ⭐⭐ The SDXL Swap tab's defaults — the user's pick, 2026-10-05: Illustrious
     * XL v1.0 (anime) and Juggernaut XL Ragnarok (realism), converted ON the S25
     * by npuforge 1.0.11 as SDXL Swap v2 with LoRA (462 tokens, v79 contexts) and
     * hosted unchanged at [SDXL_SWAP_BASE_URL]. ⚠ Not the inpaint conversions:
     * a plain one does text and image to image, and inpaints by blend.
     * ⭐ Illustrious is npuforge 1.0.12's LoRA + ControlNet + IP-Adapter conversion since
     * 1.6.122 (`_v3_`; a user had downloaded the SDXL ControlNets and found its tiles dim).
     * A copy downloaded before keeps its own `swap_features.json` ([ModelFeatures.installed]).
     */
    val sdxlSwapModels: List<ModelSpec> = listOf(
        sdxlSwap(
            "illustrious_xl_swap", "Illustrious XL Swap",
            "illustrious_xl_v1_swap_v3_v79.zip", ILLUSTRIOUS_SWAP_BYTES,
            v73 = sdxlV73("illustrious_xl_v1_swap_lora", 3_959_334_371L, 4_097_812_465L, setOf(ModelFeatures.LORA)),
            prompt = P_ILLUSTRIOUS, negative = NEG_ANIME,
            features = setOf(ModelFeatures.LORA, ModelFeatures.CONTROLNET, ModelFeatures.IP_ADAPTER),
        ),
        sdxlSwap(
            "juggernaut_xl_swap", "Juggernaut XL Swap",
            "juggernaut_xl_ragnarok_swap_v2_v79.zip", JUGGERNAUT_SWAP_BYTES,
            v73 = sdxlV73("juggernaut_xl_ragnarok_swap_lora", 3_959_334_371L, 4_097_841_142L),
            prompt = P_SDXL, negative = NEG_GENERAL,
        ),
    )

    private fun sdxlSwap(
        id: String, label: String, archive: String, bytes: Long,
        prompt: String, negative: String,
        features: Set<String>? = null,
        /** ⭐ The files of the chips below the 8 Elite ([sdxlV73]). */
        v73: List<Build> = emptyList(),
    ) = ModelSpec(
        id = id,
        label = label,
        builds = listOf(Build(TIER_DIT, archive, bytes, DIT_MIN_ARCH, 8)) + v73,
        prompt = prompt,
        negative = negative,
        features = features,
        family = Family.SDXL_SWAP,
        backendType = SDXL_NPU,
        resolutions = listOf(SDXL_NPU_RES),
        baseUrl = SDXL_SWAP_BASE_URL,
        requiredFiles = SDXL_SWAP_V2_REQUIRED,
        tier = TIER_DIT,
        minHtpArch = DIT_MIN_ARCH,
        lowram = true,
        promptTokens = 462,
    )

    /**
     * ⭐⭐ Plain SDXL of our own (the user, 2026-12-29), made with npuforge's PC kit from the checkpoints the Swap versions came from: the
     * first SDXL the 8 Gen 2 and the 8s chips are offered. ⚠ Not [sdxlModels]' "Illustrious v16" (WAI) and "Juggernaut XL", other checkpoints.
     */
    val plainSdxlModels: List<ModelSpec> = listOf(
        plainSdxl("illustrious_xl_v1", "Illustrious XL", sdxlOwn("illustrious_xl_v1", 3_921_681_519L, 3_921_792_131L, 4_048_603_037L), P_ILLUSTRIOUS, NEG_ANIME, promptTokens = 462),
        plainSdxl("juggernaut_xl_ragnarok", "Juggernaut XL Ragnarok", sdxlOwn("juggernaut_xl_ragnarok", 3_916_436_817L, 3_916_440_918L, 4_047_835_375L), P_SDXL, NEG_GENERAL, promptTokens = 231),
    )

    /**
     * ⚠ Illustrious is npuforge's SWAP graph with every extra left out, hence 462 tokens: the plain template's ranges come from one photo
     * checkpoint, and Illustrious drew grey and smeared through it (the S25, 2026-12-29). Juggernaut draws right through the plain one, 231.
     */
    private fun plainSdxl(id: String, label: String, builds: List<Build>, prompt: String, negative: String, promptTokens: Int) =
        sdxl(id, label, "", 0L, prompt, negative).copy(
            builds = builds,
            baseUrl = SDXL_OWN_BASE_URL,
            // ⚠ Without `qnn_context.txt` the backend reads either as 77 ([SDXL_SWAP_V2_REQUIRED]'s trap).
            requiredFiles = SDXL_REQUIRED + CustomModels.LONG_CONTEXT_FILE,
            promptTokens = promptTokens,
            tier = TIER_SWAP_V73,
            minHtpArch = 73,
        )

    /**
     * ⭐ One SDXL model's two v73 files. ⚠ Best first: the 8 MB one asks for fp16 at load, so [Build.needsFp16] keeps it from the 8s chips
     * whatever their VTCM; the 4 MB one (soc 68, integer VAE) is theirs, and any other chip's whose NPU has 4 MB. A 2 MB chip gets neither.
     */
    private fun sdxlV73(name: String, bytes: Long, bytes4mb: Long, features: Set<String>? = null): List<Build> = listOf(
        Build(TIER_SWAP_V73, "$name$TIER_SWAP_V73.zip", bytes, minArch = 73, minVtcmMb = 8, needsFp16 = true, features = features, archiveBase = SDXL_OWN_BASE_URL),
        Build(TIER_SDXL_4MB, "$name$TIER_SDXL_4MB.zip", bytes4mb, minArch = 73, minVtcmMb = 4, features = features, archiveBase = SDXL_OWN_BASE_URL),
    )

    /** ⭐ The plain models have a file for the 8 Gen 3 and newer too. */
    private fun sdxlOwn(name: String, bytesV75: Long, bytes: Long, bytes4mb: Long): List<Build> =
        listOf(Build(TIER_SDXL_V75, "$name$TIER_SDXL_V75.zip", bytesV75, minArch = 75, minVtcmMb = 8, needsFp16 = true, archiveBase = SDXL_OWN_BASE_URL)) +
            sdxlV73(name, bytes, bytes4mb)

    /** ⭐ Phone details' SDXL line: is there a file for this phone, plain or Swap? ⚠ Not [sdxlModels] alone, which are all for the 8 Gen 3 and newer. */
    fun sdxlRunsOn(caps: DeviceProbe.Caps): Boolean =
        builtIn.any { (it.family == Family.SDXL || it.family == Family.SDXL_SWAP) && it.buildFor(caps) != null }

    const val SDXL_OWN_BASE_URL = "https://huggingface.co/AbrahamPJ/nightmare-sdxl/resolve/main/"

    const val SDXL_SWAP_BASE_URL = "https://huggingface.co/AbrahamPJ/nightmare-sdxl-swap-models/resolve/main/"

    /**
     * ⭐⭐ COMMUNITY conversions (the user, 2026-10-18): npuforge 1.0.12 run ON an 8 Gen 3 (SM8650, `soc` in each
     * `swap_features.json`), so v75 contexts that load on the 8 Gen 3 and everything after (contexts run forward,
     * `docs/DEVICES.md` §2): the gap the S25's v79 conversions leave. Hosted UNCHANGED on the converter's own
     * Hugging Face, and marked [ModelSpec.community] so the app says whose they are. ⚠ The README and guide name
     * none of them (the user's call).
     * ⚠ Read by range request, not trusted from the names: the two `_swap` zips are SDXL Swap v2 with LoRA,
     * ControlNet and IP-Adapter (462 tokens); the two DMD ones are PLAIN SDXL with DMD2 merged (231 tokens, no
     * `config.json`, so the defaults are upstream's for its DMD2 builds: LCM, 8 steps, cfg 1).
     */
    val communityModels: List<ModelSpec> = listOf(
        communitySwap(
            "community_lustify_apex_v8_swap", "Lustify Apex V8 Swap", "JIONing/apexV8",
            "lustifyNSFWCheckpoint_apexV8_npuforge_swap_ControlNet_IP-Adapt.zip", 3_816_006_388L,
            prompt = P_SDXL, negative = NEG_GENERAL,
        ).copy(mature = true),
        communitySwap(
            "community_rinflanime_v50_swap", "rinFlanime Illustrious v5 Swap", "JIONing/rinFlanimeIllustrious_v50",
            "rinFlanimeIllustrious_v50_npuforge_swap.zip", 3_907_307_857L,
            prompt = P_ILLUSTRIOUS, negative = NEG_ANIME,
        ),
        communityDmd(
            "community_lustify_apex_v8_dmd2", "Lustify Apex V8 DMD2", "JIONing/apexV8",
            "lustifyNSFWCheckpoint_apexV8+dmd2_8gen3.zip", 3_859_554_287L,
            prompt = P_SDXL, negative = NEG_GENERAL,
        ).copy(mature = true),
        communityDmd(
            "community_rinflanime_v50_wicked_city_dmd2", "rinFlanime v5 Wicked City DMD2", "JIONing/rinFlanimeIllustrious_v50",
            "rinFlanimeIllustrious_v50+Wicked_City_Illustrious_0.1@0.8+dm.zip", 3_859_554_609L,
            prompt = P_ILLUSTRIOUS, negative = NEG_ANIME,
        ),
    )

    /** ⚠ Somebody else's repository, so one commit of it: a file replaced there under the same name has another size, and nobody can install it. */
    private fun hf(repo: String) = "https://huggingface.co/$repo/resolve/" + when (repo) {
        "JIONing/apexV8" -> "a5834c8223ca9434929ee0027f0d72681b49cfde"
        "JIONing/rinFlanimeIllustrious_v50" -> "cf3a0bbf912b4966eea48790961c4993e22b11d9"
        else -> error("no commit for $repo")
    } + "/"

    private fun communitySwap(
        id: String, label: String, repo: String, archive: String, bytes: Long, prompt: String, negative: String,
    ) = sdxlSwap(
        id, label, archive, bytes, prompt, negative,
        features = setOf(ModelFeatures.LORA, ModelFeatures.CONTROLNET, ModelFeatures.IP_ADAPTER),
    ).copy(
        builds = listOf(Build(SDXL_TIER, archive, bytes, minArch = 75, minVtcmMb = 8)),
        baseUrl = hf(repo),
        tier = SDXL_TIER,
        minHtpArch = 75,
        community = true,
    )

    private fun communityDmd(
        id: String, label: String, repo: String, archive: String, bytes: Long, prompt: String, negative: String,
    ) = sdxl(id, label, archive, bytes, prompt, negative).copy(
        baseUrl = hf(repo),
        // ⚠ Without `qnn_context.txt` the backend reads a 231-token UNet as 77 ([SDXL_SWAP_V2_REQUIRED]'s trap).
        requiredFiles = SDXL_REQUIRED + CustomModels.LONG_CONTEXT_FILE,
        promptTokens = 231,
        scheduler = "lcm",
        steps = 8,
        cfg = 1.0,
        community = true,
    )
    private const val ILLUSTRIOUS_SWAP_BYTES = 3_899_749_590L
    private const val JUGGERNAUT_SWAP_BYTES = 3_886_131_553L

    val sd15Models: List<ModelSpec> = listOf(
        sd15(
            V1_MODEL, "AbsoluteReality", "AbsoluteReality",
            1_054_661_172L, 1_059_732_796L, 993_451_663L,
            prompt = P_ABSOLUTE,
            negative = NEG_ABSOLUTE,
        ),
        // ⭐ Directly under its base, where someone looking for AbsoluteReality
        // finds both (the user's call, 2026-09-19).
        absrealityInpaint,
        sd15(
            "anythingv5", "AnythingV5", "AnythingV5",
            1_057_820_237L, 1_061_290_117L, 995_100_213L,
            prompt = P_ANIME_GIRL, negative = NEG_ANIME,
        ),
        sd15(
            "chilloutmix", "ChilloutMix", "ChilloutMix",
            1_069_856_038L, 1_073_617_353L, 1_007_485_231L,
            prompt = P_PORTRAIT,
            negative = NEG_CHILLOUT,
        ),
        sd15(
            "cuteyukimix", "CuteYukiMix", "CuteYukiMix",
            1_057_299_173L, 1_059_582_346L, 993_526_703L,
            prompt = P_ANIME_GIRL, negative = NEG_ANIME,
        ),
        sd15(
            "qteamix", "QteaMix", "QteaMix",
            1_056_615_116L, 1_061_160_208L, 995_347_176L,
            prompt = P_QTEA, negative = NEG_ANIME,
        ),
        // ⭐ A model with numbers of its own has its maker's: steps, CFG and sampler from their page (docs/MODELS.md).
        // ⭐ The rest of his repository (Abraham, 2026-12-29), by name. ⚠ The first graph sizes a file brings are read from its patches.
        sd15("counterfeitv30", "Counterfeit v3.0", "counterfeitV30", 1_034_414_820L, 1_034_536_350L, 1_157_039_313L, prompt = P_ANIME_GIRL, negative = NEG_ANIME),
        sd15("crosskemono25", "CrossKemono 2.5", "CrossKemono2.5", 1_068_054_709L, 1_072_385_058L, 1_006_705_044L, prompt = P_ANIME_GIRL, negative = NEG_ANIME),
        sd15("darksushiv4", "Dark Sushi v4", "DarkSushiV4", 1_033_065_066L, 1_033_284_420L, 1_157_705_057L, prompt = P_ANIME_GIRL, negative = NEG_ANIME),
        sd15("dreamshaperv8", "DreamShaper v8", "DreamShaperV8", 1_032_290_626L, 1_032_481_706L, 1_154_529_244L, prompt = Family.SD15.prompt, negative = Family.SD15.negative),
        sd15("hyperspirev5", "HyperSpire v5", "HyperSpireV5", 1_067_653_544L, 1_071_984_420L, 1_005_874_378L, prompt = P_ANIME_GIRL, negative = NEG_ANIME).copy(steps = 10, cfg = 4.0, scheduler = "dpm_sde"),
        sd15("majicmixrealisticv7", "majicMIX realistic v7", "MajicmixRealisticV7", 1_055_975_131L, 1_059_073_569L, 993_001_718L, prompt = P_PORTRAIT, negative = NEG_CHILLOUT).copy(steps = 25, scheduler = "euler"),
        sd15("meinamixv12", "MeinaMix v12", "MeinaMixV12", 1_031_765_133L, 1_032_314_916L, 1_156_786_441L, prompt = P_ANIME_GIRL, negative = NEG_ANIME),
        sd15("mistoonanimev3", "MistoonAnime v3", "MistoonAnimeV3", 1_052_577_511L, 1_057_071_590L, 990_892_974L, prompt = P_ANIME_GIRL, negative = NEG_ANIME),
        sd15("naianimev2", "NAI Anime v2", "NaiAnimeV2", 1_052_105_518L, 1_055_448_913L, 989_892_898L, prompt = P_ANIME_GIRL, negative = NEG_ANIME),
        sd15("neverendingdreamv122", "NeverEnding Dream v1.22", "NeverEndingDreamV122", 1_031_689_930L, 1_032_366_907L, 1_156_937_629L, prompt = Family.SD15.prompt, negative = Family.SD15.negative),
        sd15("realisianv6", "Realisian v6", "RealisianV6", 1_043_759_055L, 1_044_639_038L, 1_166_389_677L, prompt = P_ABSOLUTE, negative = NEG_ABSOLUTE).copy(steps = 12, cfg = 3.0, scheduler = "dpmpp_sde_karras"),
        sd15("realisticvisionhyper", "Realistic Vision Hyper", "RealisticVisionHyper", 1_068_141_522L, 1_072_234_959L, 1_005_957_458L, prompt = P_ABSOLUTE, negative = NEG_ABSOLUTE).copy(steps = 6, cfg = 1.5, scheduler = "dpmpp_sde_karras"),
        sd15("superinvinciblev2", "SuperInvincible v2", "superinvinciblev2", 1_032_658_974L, 1_033_102_184L, 1_157_436_046L, prompt = P_ANIME_GIRL, negative = NEG_ANIME),
        sd15("sweetmixv22flat", "SweetMix v2.2 Flat", "SweetMixV22Flat", 1_032_146_162L, 1_032_689_513L, 1_157_637_084L, prompt = P_ANIME_GIRL, negative = NEG_ANIME),
        sd15("unstableillusion", "unStable Illusion", "unStableIllusion", 1_069_134_400L, 1_072_504_395L, 1_006_709_026L, prompt = Family.SD15.prompt, negative = Family.SD15.negative),
    )

    // ---- SDXL ------------------------------------------------------------

    /**
     * ⚠ The fallback for the eight of the ten with **no upstream entry** —
     * DreamUI's own list, so this is DreamUI's prompt, unchanged.
     *
     * ⚠⚠ It is a fallback rather than the SDXL prompt: the two ids upstream
     * also publishes take upstream's text ([P_CYBERREALISTIC], [P_ILLUSTRIOUS]),
     * per the SD 1.5 rule above. Inventing one per checkpoint for the other
     * eight would be guessing at what their authors wanted, which is the thing
     * `config.json` exists to stop us doing.
     */
    // ⚠⚠ It is the FAMILY default now, not a prompt of its own. It used to
    // append "a majestic cat sitting on a windowsill at sunset," — a subject
    // this project invented for eight checkpoints whose authors said nothing,
    // which is the guessing the paragraph above says not to do, and a cat the
    // user had to delete before typing. The user's ask, 2026-09-15.
    private const val P_SDXL = GP_SDXL

    // ⭐ Two of the ten ARE upstream models, and upstream gives each its own
    // text. ⚠ CyberRealistic's negative is already [NEG_GENERAL] byte for byte,
    // so only the prompt differs; Illustrious is an anime checkpoint and takes
    // the anime negative, which is why the shared SDXL default cannot serve it.
    private const val P_CYBERREALISTIC =
        "masterpiece, best quality, " +
            "a majestic cat sitting on a windowsill at sunset,"
    private const val P_ILLUSTRIOUS =
        "1girl, solo, blue twintails, very long hair, bangs, blue eyes, jewelry, " +
            "necklace, hair bow, off-shoulder white frilled dress, bare shoulders, " +
            "collarbone, underwater, floating hair, reaching towards viewer, " +
            "air bubbles, blue theme, blurry foreground, masterpiece"
    // ⚠ ONE home: this is byte-for-byte [Family.SDXL]'s general negative, so it
    // is that constant rather than a second copy of it.
    private const val NEG_GENERAL = GP_SDXL_NEG

    /**
     * One of xororz's SDXL checkpoints.
     *
     * ⚠ Nothing is shared with SD 1.5 — different text encoders, different VAE,
     * different everything — so each is a self-contained ~3.7 GB install. ⚠⚠ And
     * ~3.7 GB is the DOWNLOAD; [ModelInstaller] needs roughly twice that free
     * because the archive and its unpacked copy are on disk at once.
     *
     * ⭐ It needs **no new node types**: `sd.clip_encode → COND → sd.sample`
     * works unchanged because COND is an opaque HANDLE, so SDXL's two encoders
     * are the backend's problem and never the graph's. That is the payoff of
     * the handle rule in `docs/ARCHITECTURE.md` §3.
     */
    private fun sdxl(
        id: String, label: String, archive: String, bytes: Long,
        // ⚠ Defaulted rather than required: eight of the ten have no upstream
        // entry to copy from, and inventing a prompt per checkpoint is guessing.
        prompt: String = P_SDXL,
        negative: String = NEG_GENERAL,
    ) = ModelSpec(
        id = id,
        label = label,
        // ⚠⚠ ONE build, and that is the whole SDXL device story: xororz
        // publishes `_8gen3` only -- 46 files, no `min`. So on anything below a
        // v75 HTP there is no SDXL build at all, not a slower one, and
        // `buildFor` correctly answers null rather than offering 3.5 GB the
        // chip would reject at load.
        builds = listOf(Build(SDXL_TIER, archive, bytes, minArch = 75, minVtcmMb = 8)),
        prompt = prompt,
        negative = negative,
        family = Family.SDXL,
        backendType = SDXL_NPU,
        // ⚠⚠ Forced by the backend, not chosen here -- see [SDXL_NPU_RES].
        // ⇒ The locked widgets read this.
        resolutions = listOf(SDXL_NPU_RES),
        baseUrl = SDXL_BASE_URL,
        requiredFiles = SDXL_REQUIRED,
        tier = SDXL_TIER,
        minHtpArch = 75,
        // ⚠ Every SDXL checkpoint, as in DreamUI: a ~3× UNet at 1024² does not
        // fit beside its VAE and two encoders.
        lowram = true,
    )

    /** ⭐ One with DMD2 merged in: LCM, 8 steps, CFG 1, as the `config.json` in each of his archives says. */
    private fun sdxlDmd(id: String, label: String, archive: String, bytes: Long, prompt: String = P_SDXL, negative: String = NEG_GENERAL) =
        sdxl(id, label, archive, bytes, prompt, negative).copy(scheduler = "lcm", steps = 8, cfg = 1.0)

    /** ⚠ All 46 of the repo (Abraham, 2026-12-29); the first ten are DreamUI's, in its order. */
    val sdxlModels: List<ModelSpec> = listOf(
        sdxl("sdxl_base", "SDXL Base 1.0", "sdxl_base_qnn2.28$SDXL_TIER.zip", 3_753_226_114L),
        sdxl("sdxl_dreamshaper", "DreamShaper XL", "dreamshaper_qnn2.28$SDXL_TIER.zip", 3_753_755_544L),
        sdxl("sdxl_juggernaut", "Juggernaut XL", "juggernaut_qnn2.28$SDXL_TIER.zip", 3_747_687_306L),
        sdxl("sdxl_realvis", "RealVis XL v5", "realvis_xl_v5_qnn2.28$SDXL_TIER.zip", 3_499_694_289L),
        sdxl("sdxl_epicrealism", "epiCRealism XL", "epic_realism_qnn2.28$SDXL_TIER.zip", 3_502_991_005L),
        sdxl(
            "sdxl_cyberrealistic", "CyberRealistic v10",
            "cyber_realistic_v10_qnn2.28$SDXL_TIER.zip", 3_745_235_842L,
            prompt = P_CYBERREALISTIC,
        ),
        sdxl(
            "sdxl_illustrious", "Illustrious v16",
            "illustrious_v16_qnn2.28$SDXL_TIER.zip", 3_726_876_852L,
            prompt = P_ILLUSTRIOUS, negative = NEG_ANIME,
        ),
        sdxl("sdxl_animagine", "Animagine v4", "animagine_v4_qnn2.28$SDXL_TIER.zip", 3_752_469_362L),
        sdxl("sdxl_pony", "Pony Diffusion v6 XL", "ponydiffusion_v6xl_qnn2.28$SDXL_TIER.zip", 3_725_876_252L),
        sdxl("sdxl_novaanime", "NovaAnime v19", "novaanime_v19_qnn2.28$SDXL_TIER.zip", 3_732_162_768L),
        // ⭐ The rest of his repository (Abraham, 2026-12-29), by name.
        sdxl("sdxl_anikawa_v4", "AniKawa v4", "anikawa_v4_qnn2.28$SDXL_TIER.zip", 3_729_112_783L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 28),
        sdxl("sdxl_chenkinnoob_v05", "ChenkinNoob v0.5", "chenkinnoob_v0.5_qnn2.28$SDXL_TIER.zip", 3_448_038_228L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 28, cfg = 5.5, scheduler = "euler_a"),
        sdxlDmd("sdxl_chenkinnoob_v05_dmd2", "ChenkinNoob v0.5 DMD2", "chenkinnoob_v0.5_dmd2_qnn2.28$SDXL_TIER.zip", 3_456_740_577L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME),
        sdxl("sdxl_counterfeit_v25", "CounterfeitXL v2.5", "counterfeit_v2.5_qnn2.28$SDXL_TIER.zip", 3_750_506_037L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME),
        sdxlDmd("sdxl_cyber_realistic_v10_dmd2", "CyberRealistic v10 DMD2", "cyber_realistic_v10_dmd2_qnn2.28$SDXL_TIER.zip", 3_745_395_451L, prompt = P_CYBERREALISTIC),
        sdxl("sdxl_furrytoonmix_v3", "FurryToonMix v3", "furrytoonmix_v3_qnn2.28$SDXL_TIER.zip", 3_728_917_179L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME),
        sdxl("sdxl_gonzalomo_v7", "GonzaLomo v7", "gonzalomo_v7_qnn2.28$SDXL_TIER.zip", 3_748_103_946L).copy(steps = 25, cfg = 4.0, scheduler = "dpm_sde"),
        sdxlDmd("sdxl_gonzalomo_v7_dmd2", "GonzaLomo v7 DMD2", "gonzalomo_v7_dmd2_qnn2.28$SDXL_TIER.zip", 3_746_696_804L),
        sdxl("sdxl_illustrij_v21", "illustriJ v21", "illustrij_v21_qnn2.28$SDXL_TIER.zip", 3_716_099_909L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(cfg = 5.0),
        sdxlDmd("sdxl_illustrious_v16_dmd2", "Illustrious v16 DMD2", "illustrious_v16_dmd2_qnn2.28$SDXL_TIER.zip", 3_722_127_035L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME),
        sdxl("sdxl_illustrious_v17", "Illustrious v17", "illustrious_v17_qnn2.28$SDXL_TIER.zip", 3_723_557_978L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 25, cfg = 6.0, scheduler = "euler_a"),
        sdxlDmd("sdxl_illustrious_v17_dmd2", "Illustrious v17 DMD2", "illustrious_v17_dmd2_qnn2.28$SDXL_TIER.zip", 3_720_464_362L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME),
        sdxl("sdxl_intorealism_ultra_v11", "IntoRealism Ultra v11", "intorealism_ultra_v11_qnn2.28$SDXL_TIER.zip", 3_745_911_651L).copy(steps = 10, cfg = 1.5, scheduler = "euler_a_karras"),
        sdxlDmd("sdxl_juggernaut_dmd2", "Juggernaut XL DMD2", "juggernaut_dmd2_qnn2.28$SDXL_TIER.zip", 3_748_655_389L),
        sdxl("sdxl_lemonsugarmix_v3", "LemonSugarMix v3", "lemonsugarmix_v3_qnn2.28$SDXL_TIER.zip", 3_722_930_867L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME),
        sdxl("sdxl_miaomiao_harem_v2", "MiaoMiao Harem v2", "miaomiao_harem_v2_qnn2.28$SDXL_TIER.zip", 3_445_585_440L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 30, cfg = 5.0, scheduler = "euler_a_exponential"),
        sdxl("sdxl_miaomiao_realskin_v14", "MiaoMiao RealSkin v1.4", "miaomiao_realskin_v1.4_qnn2.28$SDXL_TIER.zip", 3_461_578_277L, prompt = P_ILLUSTRIOUS).copy(steps = 30, cfg = 5.0, scheduler = "euler_a_exponential"),
        sdxl("sdxl_noobai_vpred", "NoobAI v-pred", "noobai_vpred_qnn2.28$SDXL_TIER.zip", 3_443_971_931L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 28, cfg = 5.0, scheduler = "euler"),
        sdxl("sdxl_nova_orange_rex_v1", "Nova Orange Rex v1", "nova_orange_rex_v1_qnn2.28$SDXL_TIER.zip", 3_723_477_809L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 25, cfg = 4.0, scheduler = "euler_a"),
        sdxl("sdxl_novaanime_v18", "NovaAnime v18", "novaanime_v18_qnn2.28$SDXL_TIER.zip", 3_724_396_542L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 25, cfg = 5.0, scheduler = "euler_a"),
        sdxlDmd("sdxl_novaanime_v19_dmd2", "NovaAnime v19 DMD2", "novaanime_v19_dmd2_qnn2.28$SDXL_TIER.zip", 3_733_213_121L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME),
        sdxl("sdxl_novafurry_v18", "NovaFurry v18", "novafurry_v18_qnn2.28$SDXL_TIER.zip", 3_724_017_895L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 25, cfg = 4.0, scheduler = "euler_a"),
        sdxl("sdxl_perfect_deliberate_v9", "Perfect Deliberate v9", "perfect_deliberate_v9_qnn2.28$SDXL_TIER.zip", 3_724_959_205L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 25, cfg = 6.0, scheduler = "euler_a"),
        sdxl("sdxl_perfection_realistic_v8", "Perfection Realistic v8", "perfection_realistic_v8_qnn2.28$SDXL_TIER.zip", 3_735_902_139L, prompt = P_ILLUSTRIOUS).copy(steps = 24, cfg = 4.0, scheduler = "dpm3_sde"),
        sdxl("sdxl_pppanimix_v20", "PPP AniMix v20", "pppanimix_v20_qnn2.28$SDXL_TIER.zip", 3_731_176_662L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME),
        sdxl("sdxl_prefect_illustrious_v8", "Prefect Illustrious v8", "prefect_illustrious_v8_qnn2.28$SDXL_TIER.zip", 3_732_606_258L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 25, cfg = 5.5, scheduler = "euler_a"),
        sdxl("sdxl_raehoshi_v10", "Raehoshi v10", "raehoshi_v10_qnn2.28$SDXL_TIER.zip", 3_737_860_487L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 25, cfg = 6.0, scheduler = "euler_a"),
        sdxlDmd("sdxl_raehoshi_v10_dmd2", "Raehoshi v10 DMD2", "raehoshi_v10_dmd2_qnn2.28$SDXL_TIER.zip", 3_739_505_928L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME),
        sdxlDmd("sdxl_realvis_xl_v5_dmd2", "RealVis XL v5 DMD2", "realvis_xl_v5_dmd2_qnn2.28$SDXL_TIER.zip", 3_504_486_107L),
        sdxl("sdxl_reed_xxx_v14", "Reed XXX v14", "reed_xxx_v14_qnn2.28$SDXL_TIER.zip", 3_727_643_206L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(mature = true, steps = 30, cfg = 7.0, scheduler = "euler_a"),
        sdxl("sdxl_rin_anime_blend_v4", "Rin Anime Blend v4", "rin_anime_blend_v4_qnn2.28$SDXL_TIER.zip", 3_727_548_766L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 25, cfg = 5.0, scheduler = "euler_a"),
        sdxl("sdxl_rin_animepopcute_v4", "Rin AnimePopCute v4", "rin_animepopcute_v4_qnn2.28$SDXL_TIER.zip", 3_735_458_342L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 25, cfg = 5.0, scheduler = "euler_a"),
        sdxlDmd("sdxl_rin_animepopcute_v4_dmd2", "Rin AnimePopCute v4 DMD2", "rin_animepopcute_v4_dmd2_qnn2.28$SDXL_TIER.zip", 3_736_410_551L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME),
        sdxl("sdxl_rin_featherfall_v4", "Rin Featherfall v4", "rin_featherfall_v4_qnn2.28$SDXL_TIER.zip", 3_736_269_305L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 25, cfg = 5.0, scheduler = "euler_a"),
        sdxl("sdxl_rin_flanime_v4", "Rin Flanime v4", "rin_flanime_v4_qnn2.28$SDXL_TIER.zip", 3_734_846_226L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME).copy(steps = 25, cfg = 5.0, scheduler = "euler_a"),
        sdxlDmd("sdxl_rin_flanime_v4_dmd2", "Rin Flanime v4 DMD2", "rin_flanime_v4_dmd2_qnn2.28$SDXL_TIER.zip", 3_735_667_929L, prompt = P_ILLUSTRIOUS, negative = NEG_ANIME),
    )

    /**
     * ⭐ One of xororz's Anima checkpoints — `xororz/anima-qnn`.
     *
     * ⚠⚠ The defaults are READ, not chosen: all nine archives' `config.json`
     * were fetched by range request on 2026-09-16 and every one says `euler`,
     * 10 steps, cfg 1 — they are TURBO (distilled) checkpoints, where 20 steps
     * at 7.5 does not fail but burns. Measured on the phone the same day:
     * 4 steps is visibly hazy, 8 matched 10 on the one prompt that finished
     * (`docs/MODELS.md` §8). ⇒ The author's 10 stands.
     *
     * ⚠ The PROMPT is not copied: all nine ship the same demo (a girl holding a
     * sign that reads "My phone is burning!"), so they take the family's.
     */
    private fun anima(id: String, label: String, archive: String, bytes: Long) = ModelSpec(
        id = id,
        label = label,
        // ⚠ `_8gen3` only, like SDXL — a v75 context, so nothing older can load it.
        // ⚠ And the 12 GB class ([Prefs.RAM_12GB_CLASS_BYTES]): on an 8 GB Galaxy S24 (7.46 GB) the second UNet half's
        // ~2.95 GB context found no NPU space beside the first (GitHub #184). One report; whether a 12 GB v75 phone always
        // holds both is unmeasured (the S25 does). The DiT engine's Anima streams and is offered there instead.
        builds = listOf(Build(SDXL_TIER, archive, bytes, minArch = 75, minVtcmMb = 8, minRamBytes = Prefs.RAM_12GB_CLASS_BYTES)),
        prompt = "",
        negative = "",
        family = Family.ANIMA,
        backendType = ANIMA_NPU,
        resolutions = listOf(ANIMA_NPU_RES),
        baseUrl = ANIMA_BASE_URL,
        requiredFiles = ANIMA_REQUIRED,
        tier = SDXL_TIER,
        minHtpArch = 75,
        // ⚠⚠ Two ~2 GB DiT halves, a 1.2 GB Qwen encoder and a 16-channel VAE:
        // upstream defaults `anima_lowram` ON, and on an 11.4 GB phone even that
        // was killed while the phone was in use (`docs/MODELS.md` §8).
        lowram = true,
        scheduler = "euler",
        steps = 10,
        cfg = 1.0,
    )

    /** ⚠ All nine xororz publishes, in the repo's order; sizes off the HF listing. */
    val animaModels: List<ModelSpec> = listOf(
        anima("anima_base", "Anima Base v1 Turbo", "anima_base_v1_turbo_qnn2.28$SDXL_TIER.zip", 4_290_828_128L),
        anima("anima_yume", "AnimaYume v1 Turbo", "animayume_v1_turbo_qnn2.28$SDXL_TIER.zip", 4_287_096_388L),
        anima("anima_cyberrealistic", "CyberRealistic v3 Turbo", "cyberrealistic_v3_turbo_qnn2.28$SDXL_TIER.zip", 4_853_683_064L),
        anima("anima_miaomiao", "MiaoMiao v1.4 Turbo", "miaomiao_v1.4_turbo_qnn2.28$SDXL_TIER.zip", 4_299_044_507L),
        anima("anima_novaanime25", "NovaAnime v2.5 Turbo", "novaanime_v2.5_turbo_qnn2.28$SDXL_TIER.zip", 4_290_744_025L),
        anima("anima_novaanime3", "NovaAnime v3 Turbo", "novaanime_v3_turbo_qnn2.28$SDXL_TIER.zip", 4_292_018_537L),
        anima("anima_rin_flanime", "Rin FlAnime v1 Turbo", "rin_flanime_v1_turbo_qnn2.28$SDXL_TIER.zip", 4_854_654_219L),
        anima("anima_sam_realistic", "SAM Anima Realistic v2.3 Turbo", "sam_anima_realistic_v2.3_turbo_qnn2.28$SDXL_TIER.zip", 4_290_163_015L),
        anima("anima_wai", "WAI Anima v1 Turbo", "wai_anima_v1_turbo_qnn2.28$SDXL_TIER.zip", 4_281_870_655L),
    )

    // ---- DiT (FLUX.2 Klein, Z-Image) -------------------------------------

    private const val HF = "https://huggingface.co/"

    /**
     * ⚠ The Qwen3 tokenizer both packages carry — the backend loads a
     * `tokenizer.json` from every model dir at startup, and `/tokenize` counts
     * the prompt with it. Byte-identical in both upstream sources.
     */
    private val DIT_TOKENIZER_BYTES = 11_422_654L

    /**
     * ⭐⭐ One DiT package: four plain files from the repositories that publish
     * them, never rehosted — upstream local-dream 3.0's `packageFiles`, verbatim
     * URLs, sizes read from the served Content-Length (2026-09-19).
     *
     * ⚠⚠ **v79 and newer only** (8 Elite, 8 Elite Gen 5). The engine ships
     * Hexagon skels for v79/v81 alone; upstream gates on SM8750+, which is the
     * same set of phones as this arch gate. ⚠ One pseudo-build carries the gate
     * and the total size — there is no archive to fetch.
     */
    private fun dit(
        id: String, label: String, family: Family, type: String, steps: Int,
        files: List<RemoteFile>,
        /** ⚠ Upstream's own starter prompt for the checkpoint. */
        prompt: String = "a lovely cat wearing black sunglasses, studio photo,",
        /**
         * ⭐⭐ On a DiT package `--lowram` does ONE thing, and it is not what it
         * does for SDXL: `main.cpp` turns it into the engine's
         * `params_backend = "te=disk"`, which streams the text encoder's
         * parameters from disk instead of holding them resident. It does not
         * load and release stages.
         *
         * ⚠ So it is a property of the MODEL's SIZE against this class of
         * phone, which is why it is a per-entry argument rather than a family
         * flag: FLUX.2 Klein fits without it and Z-Image does not.
         */
        lowram: Boolean = false,
        /** ⚠ See [ModelSpec.ownDitParts]. */
        ownDitParts: Boolean = false,
        /** ⚠ See [Build.minRamBytes]. */
        minRamBytes: Long = 0L,
        /** ⚠ See [ModelSpec.startRes]. */
        startRes: Res? = null,
        /** ⭐ Per-RAM builds, best first, each with its own [Build.files] (Qwen). Null = one build of [files]. */
        builds: List<Build>? = null,
        /** ⭐ The chip floor: [DIT_GGML_MIN_ARCH], [DIT_V73_MIN_ARCH] where measured, or [DIT_MIN_ARCH] for FP8. */
        minArch: Int = DIT_GGML_MIN_ARCH,
        /** ⚠ See [Build.noFp16MinArch]. */
        noFp16MinArch: Int = 0,
        /** ⚠ See [Build.gen2Too]. */
        gen2Too: Boolean = false,
        /** ⚠ See [ModelSpec.partsFrom]. */
        partsFrom: String? = null,
        /** ⚠ See [ModelSpec.hexOnly]. */
        hexOnly: Boolean = false,
        /** ⚠ See [ModelSpec.fasterOf]. */
        fasterOf: String? = null,
        /** ⚠ See [ModelSpec.retired]. */
        retired: Boolean = false,
        /** ⭐ Its ONLY sizes, first = native ([ModelSpec.fixedSizes]); null = the free 64-px grid. */
        sizes: List<Res>? = null,
        /** ⭐ 1 for every turbo here; a base model (Anima 2.9B) wants its own. */
        cfg: Double = 1.0,
        /** ⚠ See [ModelSpec.ownLora]. */
        ownLora: String? = null,
        /** ⚠ See [ModelSpec.ownLoraOlder]. */
        ownLoraOlder: String? = null,
        anima29: Boolean = false,
        /** ⚠ See [ModelSpec.gpu]. */
        gpu: Boolean = false,
        /** ⚠ See [ModelSpec.gpuNoHmx]. */
        gpuNoHmx: Boolean = false,
        /** ⚠ See [ModelSpec.anyPhone]. */
        anyPhone: Boolean = false,
        /** ⚠ See [ModelSpec.flowShift]. */
        flowShift: String? = null,
        /** ⚠ See [ModelSpec.matte]. */
        matte: Boolean = false,
        /** ⚠ See [ModelSpec.fill]. */
        fill: Boolean = false,
    ) = ModelSpec(
        matte = matte,
        fill = fill,
        ownLora = ownLora, ownLoraOlder = ownLoraOlder,
        anima29 = anima29,
        flowShift = flowShift,
        gpu = gpu,
        gpuNoHmx = gpuNoHmx,
        anyPhone = anyPhone,
        startRes = startRes,
        fixedSizes = sizes != null,
        lowram = lowram,
        ownDitParts = ownDitParts,
        partsFrom = partsFrom,
        hexOnly = hexOnly,
        fasterOf = fasterOf,
        retired = retired,
        id = id,
        label = label,
        builds = builds ?: listOf(Build(TIER_DIT, "", files.sumOf { it.bytes }, minArch, ditVtcmFloor(minArch), minRamBytes = minRamBytes, noFp16MinArch = noFp16MinArch, gen2Too = gen2Too)),
        prompt = prompt,
        negative = "",
        family = family,
        backendType = type,
        resolutions = sizes ?: listOf(DIT_RES),
        requiredFiles = files.map { it.name },
        scheduler = "euler",
        steps = steps,
        cfg = cfg,
        files = files,
    )

    /** ⭐ RMBG 3.0's id ([ModelSpec.matte]) and its GGUF's size, read off the file. */
    const val RMBG3 = "rmbg3"
    const val RMBG3_BYTES = 4_870_390_432L

    /** ⚠ The tier label a DiT build reports — it is a device gate, not an archive. */
    const val TIER_DIT = "_v79"

    /** ⭐ SD 1.5 Swap for the 8 Gen 2 up to the 8 Gen 3: compiled for soc 43, whose contexts ask for fp16. */
    const val TIER_SWAP_V73 = "_v73"

    /** ⭐ SD 1.5 Swap for the 8s Gen 4: compiled for soc 85, integer VAE, no fp16 asked for. ⚠ Needs 8 MB of VTCM, so not the 8s Gen 3's. */
    const val TIER_SWAP_NO_FP16 = "_v73_nofp16"

    /** ⭐ SDXL for the 8s Gen 3 and 8s Gen 4: compiled for soc 68 with 4 MB of VTCM, integer VAE, no fp16 asked for. */
    const val TIER_SDXL_4MB = "_v73_4mb"

    /** ⭐ Our plain SDXL for the 8 Gen 3 and newer. */
    const val TIER_SDXL_V75 = "_v75"

    /**
     * ⭐⭐⭐ **The HTP arch a DiT model and the video models need** — v79,
     * which is the Snapdragon 8 Elite and everything after it.
     *
     * ⚠⚠ Named because THREE things gate on it and a literal 79 in each
     * would be three chances to drift: every `dit()` build, and the FLUX edit
     * and video FLOWS, which refuse to open below it
     * (`canvas/Workflows.kt`). The engine ships v79/v81 skels and the video
     * contexts are v79 binaries — `docs/NEODRAGON.md` §4, `docs/MODELS.md` §9.
     *
     * ⚠ A QNN context runs on the arch it was built for and every newer one,
     * so this is a floor and never an allowlist: gen 5 needed no entry.
     */
    const val DIT_MIN_ARCH = 79

    /**
     * ⭐⭐ **The floor for the ggml DiT engine's QUANTISED builds — v75, the 8 Gen 3 (alpha).**
     * Four models go lower, to [DIT_V73_MIN_ARCH].
     *
     * The engine's own source (happyyzy/ggml `f875862`, what `dit-engine-abi105-a4` and Local Dream
     * alpha.5 both build) has v73/v75 code paths and builds v73 and v75 skels; upstream ships only
     * v79/v81 to save APK size. Ours are built from that exact tree (`assets/ditlibs/libggml-htp-v73.so`,
     * `-v75.so`, `docs/DIT.md` §9e, `docs/DEVICES.md` §3b). ⚠⚠ FP8 weights stay at [DIT_MIN_ARCH]: below v79 the engine refuses
     * `F8_E4M3` matmuls on the NPU (`opt_arch < 79`) and runs them on the CPU — so Klein 4B and Qwen
     * each have an FP8 build at v79 and a GGUF build below it (Q8_0 / Q4_0), and so does Z-Image Turbo (leejet's
     * Q4_0) since engine `dit/025` stopped its `attention.out` overflowing fp16 on HTP (`docs/DIT.md` §2e).
     * ✅ FLUX.2 Klein and Qwen 2.1 render on an 8 Gen 3 since 1.6.133 (user, 2026-10-11; `docs/DIT.md` §9e).
     */
    const val DIT_GGML_MIN_ARCH = 75

    /**
     * ⭐ v73 (8 Gen 2, 8s Gen 4, and the 8s Gen 3 under [DIT_V73_MIN_VTCM_MB]), ALPHA, for the
     * models that rendered right on the S25 forced to the v73 skel (`GGML_HEXAGON_ARCH=73`, the app's
     * below-v79 env plus `SWIGLU` on the CPU, `docs/DEVICES.md` §3b): Z-Image Turbo's Q4_0 build,
     * FLUX.2 Klein 9B, Anima Turbo 1.1 (and Klein 4B's Q4_0, below). ⚠ NOT Krea 2 Turbo and Fibo 2.0 Edit Turbo, which open on the
     * 8 Gen 2 alone ([Build.gen2Too]; Krea's 64 KB rows no longer fault, engine `dit/177` to `215`), the Qwen Image 2.1 base (Turbo opened on the 8 Gen 2 and 7+ Gen 3, [QwenDecode], and on the 8s chips, [ModelSpec.qwenOnSChip]), Wan, imports or the
     * edit flow (not run). Klein 4B's Q4_0 since 1.6.257: a tester's import of one rendered on a real 8s Gen 4.
     */
    const val DIT_V73_MIN_ARCH = 73

    /**
     * ⭐ v69 (8 Gen 1, 8+ Gen 1), ALPHA: our skel (engine `dit/034`), HVX only, decode on the CPU
     * ([DeviceProbe.DIT_NO_HMX_SOCS]). Only the models that rendered right on the S25 forced to it
     * (`docs/DEVICES.md` §3c). Its VTCM floor is [ditVtcmFloor]'s, as v73's. No real 8 Gen 1 has run it.
     */
    const val DIT_V69_MIN_ARCH = 69

    /**
     * ⭐ The v73 builds' VTCM floor: the chip table's own floor, so the 8s Gen 3 (SM8635, under 8 MB) gets them
     * as alpha (the user's call, 2026-10-17). ⚠ The 8 MB every other build asks is the QNN context binaries'
     * rule, fixed at build time. ggml-hexagon sizes its work to the session's VTCM at run time: a fusion that
     * does not fit is skipped, a kernel that cannot run reports `VTCM-TOO-SMALL` ([HexFallback] then runs
     * unfused). Unmeasured on a real 8s Gen 3.
     */
    const val DIT_V73_MIN_VTCM_MB = DeviceProbe.FLOOR_VTCM_MB

    /** ⭐ A DiT build's VTCM floor: [DIT_V73_MIN_VTCM_MB] for the v73 builds, 8 MB for every other. */
    fun ditVtcmFloor(minArch: Int): Int = if (minArch <= DIT_V73_MIN_ARCH) DIT_V73_MIN_VTCM_MB else 8

    /** ⚠ Klein 4B's shared parts — the text encoder, VAE and tokenizer both its builds load. */
    private val KLEIN4B_PARTS = listOf(
        RemoteFile(HF + "zhiyuanasad/flux2_klein_adreno/resolve/233d195563e9f3edeb7c85c6f2b46cb9e7315411/llm.gguf", "llm.gguf", 2_262_670_048L),
        RemoteFile(HF + "zhiyuanasad/flux2_klein_adreno/resolve/233d195563e9f3edeb7c85c6f2b46cb9e7315411/vae.safetensors", "vae.safetensors", 336_213_556L),
        RemoteFile(HF + "Qwen/Qwen3-4B/resolve/1cfa9a7208912126459214e8b04321603b3df60c/tokenizer.json", "tokenizer.json", DIT_TOKENIZER_BYTES),
    )
    private val KLEIN4B_FP8 = listOf(
        RemoteFile(HF + "black-forest-labs/FLUX.2-klein-4b-fp8/resolve/5b4408e59397a4a37ccb46afe426d8ed86379441/flux-2-klein-4b-fp8.safetensors", "dit.safetensors", 4_070_624_520L),
    ) + KLEIN4B_PARTS
    /** ⭐ The 8 Gen 3 build: leejet's Q8_0 (the 9B's author), `dit.gguf` — backend 014 loads it first. */
    private val KLEIN4B_Q8 = listOf(
        RemoteFile(HF + "leejet/FLUX.2-klein-4B-GGUF/resolve/3b1f5a9dc3abb32238b053aeb3d823c30afdacbd/flux-2-klein-4b-Q8_0.gguf", "dit.gguf", 4_300_629_440L),
    ) + KLEIN4B_PARTS

    /** ⭐ v73 (8 Gen 2, 8s Gen 4): a Q4_0 Klein 4B import ran on a real 8s Gen 4 (a tester, 1.6.251, Saved #7439). */
    private val KLEIN4B_Q4 = listOf(
        RemoteFile(HF + "leejet/FLUX.2-klein-4B-GGUF/resolve/3b1f5a9dc3abb32238b053aeb3d823c30afdacbd/flux-2-klein-4b-Q4_0.gguf", "dit.gguf", 2_460_378_560L),
    ) + KLEIN4B_PARTS

    /** ⚠ Z-Image's shared parts — the text encoder, VAE and tokenizer both its builds load. */
    private val ZIMAGE_PARTS = listOf(
        RemoteFile(HF + "zhiyuanasad/z_image_turbo_adreno/resolve/63709f2e05e6e7b8c70f8060ff05cb5084cf7372/llm.gguf", "llm.gguf", 2_262_670_048L),
        RemoteFile(HF + "zhiyuanasad/z_image_turbo_adreno/resolve/63709f2e05e6e7b8c70f8060ff05cb5084cf7372/vae.safetensors", "vae.safetensors", 335_304_388L),
        RemoteFile(HF + "Tongyi-MAI/Z-Image-Turbo/resolve/f332072aa78be7aecdf3ee76d5c247082da564a6/tokenizer/tokenizer.json", "tokenizer.json", DIT_TOKENIZER_BYTES),
    )
    private val ZIMAGE_FP8 = listOf(
        RemoteFile(HF + "Kijai/Z-Image_comfy_fp8_scaled/resolve/952c72754beb38038a35c87a03a6da85d8232278/z-image-turbo_fp8_scaled_e4m3fn_KJ.safetensors", "dit.safetensors", 6_158_115_074L),
    ) + ZIMAGE_PARTS
    /** ⭐ The 8 Gen 3 build: leejet's Q4_0, `dit.gguf`. Renders right only on an engine with `dit/025` (`docs/DIT.md` §2e). */
    private val ZIMAGE_Q4 = listOf(
        RemoteFile(HF + "leejet/Z-Image-Turbo-GGUF/resolve/c61c0e422dc8b541b7548cf33a4ef8302b0f8085/z_image_turbo-Q4_0.gguf", "dit.gguf", 3_683_370_944L),
    ) + ZIMAGE_PARTS

    /** NitroFusion 2: ChenDY's Q8_0 (v79+), and our true Q4_0 of it for the GPU route and v73-v75. */
    private val NF2_Q8 = listOf(
        RemoteFile(HF + "ChenDY/NitroFusion2/resolve/31614c6fc9ef01ebb74d5ca99b830b277d876b02/nf2-Q8_0.gguf", "dit.gguf", 7_222_556_736L),
    ) + ZIMAGE_PARTS
    private val NF2_Q4 = listOf(
        RemoteFile(HF + "AbrahamPJ/nightmare-nitrofusion2/resolve/main/nf2-Q4_0.gguf", "dit.gguf", 3_506_423_872L),
    ) + ZIMAGE_PARTS

    val ditModels: List<ModelSpec> = listOf(
        dit(
            "flux2_klein_4b", "FLUX.2 Klein 4B", Family.FLUX2, KLEIN, steps = 4,
            files = KLEIN4B_FP8,
            gpu = true,
            // ⭐ `lowram` (the engine's `te=disk`): the text encoder, 1.7 GB, is released once the prompt is encoded. Measured in the app on
            // the 12 GB S25, 1024², 4 steps, INT8 (2026-12-19): 7.9 GB free fell to 2.08 with it and to 0.67 without it, where Android
            // closes apps, and it was no slower (first picture 23.5 s against 28.1, the same prompt again 17.4 against 19.2).
            // ⚠ It was off from 1.5.514 on as "a pure loss", because the encoder was then released before the DiT loaded anyway. Today's
            // engine keeps it loaded unless told not to: the log has no release line. What that decision got right still holds: it does
            // not help a 1024x1024 edit, whose cost is the VAE's scratch per reference ([SdSampler.REF_ENCODED_AT_CANVAS]).
            lowram = true,
            // ⭐ Two builds, Qwen's way: Black Forest Labs' FP8 on v79+, leejet's Q8_0 GGUF on an 8 Gen 3
            // — below v79 the engine runs FP8 matmuls on the CPU ([DIT_GGML_MIN_ARCH], `docs/DIT.md` §9e).
            builds = listOf(
                Build(TIER_DIT, "", KLEIN4B_FP8.sumOf { it.bytes }, DIT_MIN_ARCH, 8, files = KLEIN4B_FP8),
                Build(TIER_DIT, "", KLEIN4B_Q8.sumOf { it.bytes }, DIT_GGML_MIN_ARCH, 8, files = KLEIN4B_Q8),
                // ⭐ The user's call, 2026-10-29: offered at v73 with the slow note ([noHmxOn]), as Z-Image is.
                Build(TIER_DIT, "", KLEIN4B_Q4.sumOf { it.bytes }, DIT_V73_MIN_ARCH, ditVtcmFloor(DIT_V73_MIN_ARCH), files = KLEIN4B_Q4),
            ),
        ),
        // ⭐⭐⭐ **`lowram` because it does not FIT, measured 2026-09-19.** This
        // entry used to carry a note saying Z-Image "crashes on the dev phone
        // (8 Elite) in upstream LocalDream too … not broken, not yet mature",
        // which was inference from upstream's reports rather than a reading of
        // ours. The log says something narrower and actionable: it is not a
        // crash at all. The engine loads, prints
        //
        //   total params memory size = 8193.44MB
        //   text_encoders 2158.46MB | diffusion_model 5874.97MB | vae 160.00MB
        //   weights will be prepared lazily
        //
        // takes the request, and ~4 s into preparing those weights **lmkd**
        // reclaims the app — `oom_score_adj 0`, foreground, and it takes
        // whatever else is running down with it. No tombstone, no `F DEBUG`
        // block. 8.2 GB of weights on an 11.7 GB phone.
        //
        // ⚠⚠ **The RESOLUTION is not the lever**, which is the trap here: the
        // report was "512x512 crashed", and 512 cannot help because the model
        // size is fixed and only activations scale. `te=disk` drops the text
        // encoder to ~6.0 GB resident — about FLUX.2 Klein's footprint, and
        // that one renders on this phone.
        dit(
            "z_image_turbo", "Z-Image Turbo", Family.ZIMAGE, ZIMAGE, steps = 8,
            lowram = true,
            // ⚠ Off the GPU route for now (the user, 2026-10-31: ship Klein 4B only). Right there with the xmem attention
            // off (1.6.270) but ~760 s at 1024² 8 steps; back on with the `dit/083` engine if it pays (`ROADMAP.md`).
            files = ZIMAGE_FP8,
            // ⭐ Two builds, Klein's way: Kijai's FP8 on v79+, leejet's Q4_0 GGUF on an 8 Gen 3 (below v79 FP8
            // runs on the CPU). The GGUF went NaN on HTP until engine `dit/025` (`docs/DIT.md` §2e).
            builds = listOf(
                Build(TIER_DIT, "", ZIMAGE_FP8.sumOf { it.bytes }, DIT_MIN_ARCH, 8, files = ZIMAGE_FP8),
                Build(TIER_DIT, "", ZIMAGE_Q4.sumOf { it.bytes }, DIT_V73_MIN_ARCH, ditVtcmFloor(DIT_V73_MIN_ARCH), files = ZIMAGE_Q4),
            ),
        ),
        // ⭐ NitroFusion 2 (ChenDY, Apache 2.0, GitHub item S#7937): a 1-2 step Z-Image Turbo. Same encoder, VAE and tokenizer,
        // BORROWED when Z-Image is installed ([ModelSpec.partsFrom]). Measured on the S25 (`sd-cli`, 2026-11-09), 1024²:
        // 1 step 18.5-23 s, 2 steps 39-41 s, against Z-Image Turbo Q4_0's 113 s at 8 steps. ⚠ Q8_0 only: its "Q4_0" file is
        // mostly q5_1 / q4_1, which the NPU's matmul cannot take: 626 s a step on the CPU. Flow shift 6 is its 2-step
        // setting; a single step starts at sigma 1 on any shift. The optional de-distill LoRA is not applied. ⚠ KREA2, not ZIMAGE: only an own-files launch takes a donor, and Z-Image's VAE is not in `_dit_shared`.
        dit(
            "nitrofusion2", "NitroFusion 2 (1-2 steps)", Family.ZIMAGE, KREA2, steps = 1,
            lowram = true,
            ownDitParts = true,
            partsFrom = "z_image_turbo",
            flowShift = "6",
            prompt = "a red fox sitting in a snowy pine forest at dawn, soft light, photograph",
            files = NF2_Q8,
            // ⭐ The GPU route (the 8s Gen 4 tester's ask, S#8010-8021) and the 8 Gen 2 / 8 Gen 3 NPU: our requant of the Q8_0
            // to ALL Q4_0 (`AbrahamPJ/nightmare-nitrofusion2`, its README). ⚠⚠ Not leejet's Z-Image layout, which keeps the 10
            // context-refiner tensors at Q8_0: on the Adreno those Q8_0 matmuls lose the prompt (a garbled sign, another
            // scene; 14 dB from a CPU render of the seed), all-Q4_0 matches it at 30.9 dB (S25, 512² 1 step, 2026-11-14).
            // S25: GPU 1024² 1 step 127-150 s (94-116 s the step, ~26 s the tiny decoder on the CPU), the right sign; the NPU 49 s.
            gpu = true,
            anyPhone = true,
            builds = listOf(
                Build(TIER_DIT, "", NF2_Q8.sumOf { it.bytes }, DIT_MIN_ARCH, 8, files = NF2_Q8),
                Build(TIER_DIT, "", NF2_Q4.sumOf { it.bytes }, DIT_V73_MIN_ARCH, ditVtcmFloor(DIT_V73_MIN_ARCH), files = NF2_Q4),
            ),
        ),
        // ⭐ FLUX.1 dev (`docs/IMPORTS.md`): city96's Q4_0, the NPU's own matmul format. S25 `sd-cli`, streamed at 4 GiB: 512² 20
        // steps 242 s, 1024² 425 s, clean. ⚠ Not Q6_K (the tester's ask, S#7926): its K-quant matmuls fall to the CPU, ~154 s
        // a step at 512², 51 min a picture. T5 Q5_K_M, the smallest its author recommends. Its own VAE and tokenizer: an
        // import's donor is this folder, and the backend walks one donor only. ⚠ The tokenizer only satisfies the backend's
        // load: the engine tokenizes T5 and CLIP itself.
        dit(
            "flux1_dev", "FLUX.1 dev", Family.FLUX1, KREA2, steps = 20,
            ownDitParts = true,
            minArch = DIT_MIN_ARCH,
            minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
            prompt = "a red fox sitting in a snowy pine forest at dawn, soft light, photograph",
            files = listOf(
                RemoteFile(HF + "city96/FLUX.1-dev-gguf/resolve/3c60ac659f4b1f2ab3ca8bd4488272069b36a148/flux1-dev-Q4_0.gguf", "dit.gguf", 6_791_167_136L),
                RemoteFile(HF + "city96/t5-v1_1-xxl-encoder-gguf/resolve/005a6ea51a7d0b84d677b3e633bb52a8c85a83d9/t5-v1_1-xxl-encoder-Q5_K_M.gguf", "llm.gguf", 3_386_856_640L),
                RemoteFile(HF + "comfyanonymous/flux_text_encoders/resolve/6af2a98e3f615bdfa612fbd85da93d1ed5f69ef5/clip_l.safetensors", FLUX1_CLIP_L, 246_144_152L),
            ) + ZIMAGE_PARTS.filter { it.name != "llm.gguf" },
        ),
        // ⭐⭐ FLUX.1 Fill dev (GitHub #183): BFL's inpainting FLUX.1, the same 12B with `img_in` 384 wide (latent + masked
        // picture + 64-channel mask), which the engine reads as `VERSION_FLUX_FILL` and feeds from the request's picture
        // and mask. YarvixPA's Q4_0 (a direct conversion, `flux-1-dev-non-commercial-license`): city96's layout, the same
        // 304 Q4_0 matmuls as `flux1_dev`, its small tensors F32 (checked by header, 2026-12-13); not rehosted (our HF
        // storage is full). It BORROWS FLUX.1 dev's T5, CLIP-L, VAE and tokenizer when dev holds them
        // ([ModelSpec.partsFrom]). Inpaint only ([ModelSpec.fill]); gated like FLUX.1 dev.
        dit(
            FLUX1_FILL, "FLUX.1 Fill dev", Family.FLUX1, KREA2, steps = 20,
            ownDitParts = true,
            partsFrom = "flux1_dev",
            minArch = DIT_MIN_ARCH,
            minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
            prompt = "a red wooden door",
            fill = true,
            files = listOf(
                RemoteFile(HF + "YarvixPA/FLUX.1-Fill-dev-GGUF/resolve/78b83f1da140a4dcd6466580516544e1f6effe3e/flux1-fill-dev-Q4_0.gguf", "dit.gguf", 6_809_920_800L),
                RemoteFile(HF + "city96/t5-v1_1-xxl-encoder-gguf/resolve/005a6ea51a7d0b84d677b3e633bb52a8c85a83d9/t5-v1_1-xxl-encoder-Q5_K_M.gguf", "llm.gguf", 3_386_856_640L),
                RemoteFile(HF + "comfyanonymous/flux_text_encoders/resolve/6af2a98e3f615bdfa612fbd85da93d1ed5f69ef5/clip_l.safetensors", FLUX1_CLIP_L, 246_144_152L),
            ) + ZIMAGE_PARTS.filter { it.name != "llm.gguf" },
        ),
        // ⭐ FLUX.1 Krea dev (GitHub #223): BFL's FLUX.1 trained with Krea for photographs, a FLUX.1 by its tensors (the same 780
        // names and shapes as `flux1_dev`), NOT a Krea 2. QuantStack's Q4_0: the same 304 Q4_0 matmuls, its small tensors F32 and
        // ten BF16, `img_in` among them (by header, 2026-12-25). Borrows FLUX.1 dev's parts as Fill does. Guidance 4.5
        // ([BackendProcess.ditGuidance]) is its model card's; the card names no step count, so FLUX.1 dev's 20.
        dit(
            FLUX1_KREA, "FLUX.1 Krea dev", Family.FLUX1, KREA2, steps = 20,
            ownDitParts = true,
            partsFrom = "flux1_dev",
            minArch = DIT_MIN_ARCH,
            minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
            prompt = "candid photograph of an old fisherman mending a net on a harbour wall, soft overcast light",
            files = listOf(
                RemoteFile(
                    HF + "QuantStack/FLUX.1-Krea-dev-GGUF/resolve/b17b5df266ee23dcdea70e027173002aac36a1c8/flux1-krea-dev-Q4_0.gguf", "dit.gguf", 6_797_337_888L,
                    sha256 = "d3c279be141390e22732656514df4cb59afa959021a6d8188e72c1829e5986ac",
                ),
                RemoteFile(HF + "city96/t5-v1_1-xxl-encoder-gguf/resolve/005a6ea51a7d0b84d677b3e633bb52a8c85a83d9/t5-v1_1-xxl-encoder-Q5_K_M.gguf", "llm.gguf", 3_386_856_640L),
                RemoteFile(HF + "comfyanonymous/flux_text_encoders/resolve/6af2a98e3f615bdfa612fbd85da93d1ed5f69ef5/clip_l.safetensors", FLUX1_CLIP_L, 246_144_152L),
            ) + ZIMAGE_PARTS.filter { it.name != "llm.gguf" },
        ),
        // ⭐ Krea 2 Turbo — `happyyzy/stable-diffusion.cpp`'s README, file for
        // file (e70d89b; sizes HEAD-checked 2026-09-28). A 6.8 GB MXFP4 MoE DiT,
        // Qwen3-VL-4B as the text encoder, the Wan 2.1 VAE; 8 steps at cfg 1.
        //
        // ⚠ Text to image only ([Family.KREA2]). The backend runs it
        // `all=disk` like Qwen, and reads its own directory only
        // (backend-patches/014) — none of it is FLUX.2's.
        //
        // ⚠⚠ **12 GB phones and up, under a budget** (the user's call, 2026-10-14). Unbudgeted,
        // the 12 GB S25 Ultra's lmkd reaped the app while its 6,520 MB DiT loaded (2026-09-28),
        // so it was 16 GB only. With `DIT_MAX_VRAM` 4 (set below the 16 GB class by
        // [BackendProcess]) it runs in 29 segments: 1024² in 211–235 s from a cool phone, 2.8 GB
        // left free, all pictures clean (budgets 3/4/5 measured, `notes/PROGRESS.md`).
        // ⚠ 8 GB phones stay out: never run there.
        dit(
            "krea2_turbo", "Krea 2 Turbo", Family.KREA2, KREA2, steps = 8,
            // ⭐ The 8 Gen 2, experimental: the S25 held to v73, 1024² 8 steps, 190 s against 131, clean (33 dB to v79's), 2026-12-29.
            gen2Too = true,
            ownDitParts = true,
            minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
            files = KREA2_FILES,
        ),
        // ⭐⭐ Krea 2 Edit and Krea 2 Identity Edit (GitHub #240, conradlocke's V2 LoRAs, non-commercial and Krea's own licence; `NOTICE`): Krea 2 Turbo's four
        // files, borrowed with its DiT ([ModelSpec.launchDir]), Qwen3-VL's vision tower and one LoRA each on every render ([ModelSpec.ownLora]).
        // Edit changes a photo by instruction; Identity puts the person of a photo into a new scene. ⚠ Never both LoRAs: together they give noise.
        // ⚠ The vision file lies in their own folders, never in Krea 2 Turbo's: the backend takes a `krea2` folder with one for an editor.
        // ⚠ 8 Gen 2: 640x640 with a photo ([gen2EditMaxPixels]), run on the S25 held to it, no real one yet. Sizes read off the files 2027-01-01.
        *listOf(
            Triple(KREA2_EDIT, "Krea 2 Edit", KREA2_EDIT_LORA),
            Triple(KREA2_IDENTITY, "Krea 2 Identity Edit", KREA2_IDENTITY_LORA),
        ).map { (id, label, lora) ->
            dit(
                id, label, Family.KREA2_EDIT, KREA2, steps = 8,
                gen2Too = KREA_EDITS_ON_GEN2,
                ownDitParts = true,
                partsFrom = KREA2_TURBO,
                minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
                startRes = Res(768, 768),
                prompt = if (id == KREA2_EDIT) "Turn the scene into winter, with snow on the ground and the trees"
                    else "The person stands on a misty mountain ridge in a red rain jacket and hiking boots, full body, early morning light",
                ownLora = lora,
                files = KREA2_FILES + listOf(
                    RemoteFile(HF + "Qwen/Qwen3-VL-4B-Instruct-GGUF/resolve/1cd86afb9a95c410a6038ab3b40d8b578c892266/mmproj-Qwen3VL-4B-Instruct-Q8_0.gguf", "llm_vision.gguf", 453_974_304L),
                    RemoteFile(HF + "conradlocke/krea2-identity-edit/resolve/f33b26291c640e8ec50b0da420bfee3c9a660daa/$lora", lora, 457_140_008L),
                ),
            )
        }.toTypedArray(),
        // ⭐⭐ Anima Turbo 1.1 on the DiT engine (`docs/ANIMA-GGML.md`): circlestone's
        // OFFICIAL turbo (CFG 1, 8–12 steps), the one users asked for over the DMD
        // merges the QNN packages are. 56 s at 1024², 10 steps, against 82 s on QNN.
        //
        // ⚠ The DiT is downloaded as the official BF16 file and converted on the
        // phone to Q8_0 ([AnimaGguf]): nothing re-hosted, and Q8_0 renders the same
        // picture 16% faster in 1.8 GB less NPU memory. The text encoder is
        // Qwen3-0.6B-Base, the VAE Anima's own; sizes HEAD-checked 2026-10-13.
        //
        // ⚠ Launched as `--type krea2`, the backend's shape for "own files, no
        // edit" (`main.cpp`): the engine detects Anima from the weights and reads
        // `kind` only for reference presets — the Krea 2 precedent itself.
        // ⚠ Needs `GGML_HEXAGON_OPFILTER` to include ADD ([BackendProcess]).
        dit(
            "anima_turbo_1_1", "Anima Turbo 1.1", Family.ANIMA_DIT, KREA2, steps = 10,
            prompt = "",
            // ⭐ v69 too: the S25 forced to v69, HVX only, 512² 4 steps, a clean picture (`docs/DEVICES.md` §3c).
            minArch = DIT_V69_MIN_ARCH,
            ownDitParts = true,
            files = listOf(
                RemoteFile(
                    HF + "circlestone-labs/Anima/resolve/1bb9a04f43992ebb2ad28bcdb79bf14fc6ddf101/split_files/diffusion_models/anima-turbo-v1.1.safetensors",
                    "dit.gguf", AnimaGguf.TURBO_11_BYTES,
                    sourceBytes = 4_182_230_656L, convert = AnimaGguf.converter,
                ),
                RemoteFile(HF + "mradermacher/Qwen3-0.6B-Base-GGUF/resolve/b8b11a6dbbb14c739e25018f3f77abac860c28f4/Qwen3-0.6B-Base.Q8_0.gguf", "llm.gguf", 639_447_232L),
                RemoteFile(HF + "circlestone-labs/Anima/resolve/1bb9a04f43992ebb2ad28bcdb79bf14fc6ddf101/split_files/vae/qwen_image_vae.safetensors", "vae.safetensors", 253_806_246L),
                RemoteFile(HF + "Qwen/Qwen3-0.6B-Base/resolve/da87bfb608c14b7cf20ba1ce41287e8de496c0cd/tokenizer.json", "tokenizer.json", 7_031_645L),
            ),
        ),
        // ⭐⭐ Anima Turbo 1.2b (circlestone's newer official turbo, the user's call 2026-12-17: ADDED beside 1.1, which
        // stays). The same graph as 1.1: all 685 tensors agree in name, dtype and shape (checked off both headers), so it
        // converts to the same [AnimaGguf.TURBO_11_BYTES] and shares 1.1's encoder, VAE, tokenizer, sizes, steps (10) and
        // CFG 1 (the card: "CFG 1 and 8-12 steps", no 1.2 line). The BF16 source is 4,182,230,656 B, sha256
        // 15e47432107d9786008f9f0e0825b84db65f5b1a83f9cb6bdae08bd612abc25e (HF lfs oid, HEAD-checked 2026-12-17).
        // Measured on the S25 (an import of this file): 1024², 10 steps 46 s (1.1: 42 s), fuller scenes and better prompt
        // following than 1.1. Every gate, route and test that names 1.1 holds for it: the 8 Gen 1 HexAnima route reads the
        // family ([HexAnima.wants]), not the id. ⚠ Listed after 1.1, which stays the import donor ([CustomModels.DitVariant]).
        dit(
            "anima_turbo_1_2b", "Anima Turbo 1.2b", Family.ANIMA_DIT, KREA2, steps = 10,
            prompt = "",
            minArch = DIT_V69_MIN_ARCH,
            ownDitParts = true,
            files = listOf(
                RemoteFile(
                    HF + "circlestone-labs/Anima/resolve/1bb9a04f43992ebb2ad28bcdb79bf14fc6ddf101/split_files/diffusion_models/anima-turbo-v1.2b.safetensors",
                    "dit.gguf", AnimaGguf.TURBO_11_BYTES,
                    sourceBytes = 4_182_230_656L, convert = AnimaGguf.converter,
                ),
                RemoteFile(HF + "mradermacher/Qwen3-0.6B-Base-GGUF/resolve/b8b11a6dbbb14c739e25018f3f77abac860c28f4/Qwen3-0.6B-Base.Q8_0.gguf", "llm.gguf", 639_447_232L),
                RemoteFile(HF + "circlestone-labs/Anima/resolve/1bb9a04f43992ebb2ad28bcdb79bf14fc6ddf101/split_files/vae/qwen_image_vae.safetensors", "vae.safetensors", 253_806_246L),
                RemoteFile(HF + "Qwen/Qwen3-0.6B-Base/resolve/da87bfb608c14b7cf20ba1ce41287e8de496c0cd/tokenizer.json", "tokenizer.json", 7_031_645L),
            ),
        ),
        // ⭐ Anima 2.9B preview (Gazingstars123, CircleStone non-commercial; `docs/ANIMA-GGML.md` §4): Anima's 28 blocks
        // deepened to 40, the same engine path unchanged (it reads the depth from the weights). A BASE model: 28 steps
        // at CFG 4, its card's floor (28-50, 3.5-5). Converted on the phone like Turbo ([AnimaGguf], its RoPE tables
        // dropped), to [AnimaGguf.ANIMA_29_PREVIEW_BYTES]. Measured on the S25 (1.6.186): 1024², 20 steps, CFG 4, 300 s.
        // ⚠ Its own copy of Turbo's encoder, VAE and tokenizer (0.9 GB): [ModelSpec.partsFrom] reaches the backend
        // for Wan only. ⚠ Below v79 never run (as Turbo was before its 8 Gen 2 report).
        // ⭐⭐ With Karely_ai's turbo LoRA on every render ([ModelSpec.ownLora], GitHub #55, the user's call 2026-10-19:
        // the easiest path, on by default): 8 steps at CFG 1, 95 s at 1024² on the S25 against ~7 min for the base's
        // 28 at CFG 4. Re-hosted unchanged on our HF (CivitAI serves it only with a key; its permissions allow it).
        dit(
            "anima_29b_preview", "Anima 2.9B (preview)", Family.ANIMA_DIT, KREA2, steps = 8, cfg = 1.0,
            prompt = "",
            // ⭐ v69 too: the S25 forced to v69 through the app, 512² 4 steps, turbo LoRA on, 357 s, clean (`DEVICES.md` §3c).
            minArch = DIT_V69_MIN_ARCH,
            ownDitParts = true,
            ownLora = ANIMA29_TURBO_LORA,
            anima29 = true,
            files = listOf(
                RemoteFile(
                    HF + "Gazingstars123/Anima-2.9B/resolve/8f07d216910cc5a39d157effab558083050be01d/Anima-2.9B-preview-v1.safetensors",
                    "dit.gguf", AnimaGguf.ANIMA_29_PREVIEW_BYTES,
                    sourceBytes = 5_843_204_206L, convert = AnimaGguf.converter,
                ),
                RemoteFile(HF + "mradermacher/Qwen3-0.6B-Base-GGUF/resolve/b8b11a6dbbb14c739e25018f3f77abac860c28f4/Qwen3-0.6B-Base.Q8_0.gguf", "llm.gguf", 639_447_232L),
                RemoteFile(HF + "circlestone-labs/Anima/resolve/1bb9a04f43992ebb2ad28bcdb79bf14fc6ddf101/split_files/vae/qwen_image_vae.safetensors", "vae.safetensors", 253_806_246L),
                RemoteFile(HF + "Qwen/Qwen3-0.6B-Base/resolve/da87bfb608c14b7cf20ba1ce41287e8de496c0cd/tokenizer.json", "tokenizer.json", 7_031_645L),
                RemoteFile(HF + "AbrahamPJ/nightmare-anima-turbo-lora/resolve/main/anima29_turbo_remapped.safetensors", ANIMA29_TURBO_LORA, 148_911_854L),
            ),
        ),
        // ⭐⭐ MOSS-Image SFT is ONE model with modes ([MossModes]). ⚠ 4 steps first: the first MOSS that is here is a new flow's.
        // ⭐ MOSS-Image SFT at 4 STEPS (akhaliq's 4-step LoRA, Apache 2.0, on SFT's Q4_0; the idea from HexAnima's notes, which
        // use darask0's data-space adapter): plain Euler at CFG 1, the engine's own schedule. S25 `sd-cli`, 1024²: 77 s against
        // 127 s at 8 steps, 1 fox of 1 on every seed tried (darask0's took 73 s, and drew 2 foxes on 2 of 3 seeds:
        // `docs/MOSS.md` §2). SFT's encoder, VAE and tokenizer BORROWED as Base does; the DiT is its own copy, as Base's is.
        dit(
            "moss_image_4step", "MOSS-Image SFT (4-step model)", Family.MOSS, KREA2, steps = 4,
            ownDitParts = true,
            minArch = DIT_V73_MIN_ARCH,
            partsFrom = "moss_image",
            prompt = "a red fox sitting in a snowy pine forest at dawn, soft light, photograph",
            ownLora = MOSS_LORA,
            files = listOf(
                MOSS_SFT_DIT,
                RemoteFile(HF + "unsloth/Qwen3.5-9B-GGUF/resolve/3885219b6810b007914f3a7950a8d1b469d598a5/Qwen3.5-9B-Q4_0.gguf", "llm.gguf", 5_379_417_312L),
                RemoteFile(HF + "realrebelai/MOSS-Image_GGUFs/resolve/4f21f583c9213eb2230a09e9b33bfa86605aecf2/MOSS-VAE.safetensors", "vae.safetensors", 249_521_372L),
                RemoteFile(HF + "OpenMOSS-Team/MOSS-Image-Base/resolve/85975793d8b3d432f1b6e27f352abaa4c2a4c0d3/tokenizer/tokenizer.json", "tokenizer.json", 19_989_325L),
                RemoteFile(HF + "akhaliq/MOSS-Image-SFT-4-steps/resolve/2ded95c37a029360245926fe72e475e30039bbfb/moss_image_sft_4step_v2.0.safetensors", MOSS_LORA, 1_189_176_752L),
            ),
        ).withOldMossWeights(),
        // ⭐ The 4-step model with its LoRA merged into the weights BEFORE quantizing (ours, `LocalDream/moss-fast-1225`): no run-time
        // LoRA. S25, test program, mean of 4: 512² 10.0 s against 12.3, 1024² 26.0 against 28.8, and 1.19 GB less on the phone. The same
        // seed draws other details, by eye as good on six pairs. ⚠ An entry of its OWN: its DiT has the 4-step's name AND its exact
        // size, so in that folder nothing could tell the two apart, and the 4-step's may be SFT's very file. ⚠ On the 8 Elite alone
        // ([ModelSpec.fasterOf]), and only by a tap on its own row: about 10 % is not worth a second 3 GB file nobody asked for.
        // The sha256 is checked for the same reason.
        dit(
            MOSS_FAST, "MOSS-Image SFT Fast (4-step model)", Family.MOSS, KREA2, steps = 4,
            ownDitParts = true,
            minArch = DIT_V73_MIN_ARCH,
            partsFrom = "moss_image",
            fasterOf = "moss_image_4step",
            prompt = "a red fox sitting in a snowy pine forest at dawn, soft light, photograph",
            files = listOf(
                RemoteFile(HF + "AbrahamPJ/nightmare-moss-image/resolve/main/moss-image-sft-4step-merged-q4_0.gguf", "dit.gguf", 3_217_359_072L, sha256 = "9922b403074b346ab8cdb8d1ef57c0c07d0aca5dd4326286e92a8a00ec50df93"),
                RemoteFile(HF + "unsloth/Qwen3.5-9B-GGUF/resolve/3885219b6810b007914f3a7950a8d1b469d598a5/Qwen3.5-9B-Q4_0.gguf", "llm.gguf", 5_379_417_312L),
                RemoteFile(HF + "realrebelai/MOSS-Image_GGUFs/resolve/4f21f583c9213eb2230a09e9b33bfa86605aecf2/MOSS-VAE.safetensors", "vae.safetensors", 249_521_372L),
                RemoteFile(HF + "OpenMOSS-Team/MOSS-Image-Base/resolve/85975793d8b3d432f1b6e27f352abaa4c2a4c0d3/tokenizer/tokenizer.json", "tokenizer.json", 19_989_325L),
            ),
        ),
        // ⭐⭐ MOSS-Image (OpenMOSS, Apache 2.0; `docs/MOSS.md`): the SFT DiT as Q4_0 (ours, made from realrebelai's
        // Q8_0; the NPU runs no K-quant), Qwen3.5 9B Q4_0 and its own tokenizer.json (a vocabulary Qwen2's is not:
        // the engine reads it via `SD_QWEN35_TOKENIZER`, [BackendProcess]), the FLUX.2 VAE, and lodestones' 8-step
        // LoRA on every render ([ModelSpec.ownLora]). Measured on the S25 (v79, `all=disk`, engine `dit/035`): 512² 8
        // steps 50 s, 1024² 163 s. ⭐ v75 (8 Gen 3) ALPHA since 1.6.214: right on the S25 forced to v75, 512² 133 s; a real
        // 8 Gen 3 is owed (`docs/MOSS.md` §3b). ⭐ v73 since R2: the 8s chips on INT8, the 8 Gen 2 and 7+ Gen 3 on Auto's 16-bit
        // route, experimental ([ModelSpec.v73ExperimentalOn]): S25 held to v73 and 2.0 GiB, 1024² 4 steps 62 s, clean. Sizes read off the files 2026-10-17.
        dit(
            "moss_image", "MOSS-Image SFT (6 to 8-step model)", Family.MOSS, KREA2, steps = MOSS_SFT_STEPS,
            ownDitParts = true,
            minArch = DIT_V73_MIN_ARCH,
            prompt = "a red fox sitting in a snowy pine forest at dawn, soft light, photograph",
            ownLora = MOSS_SFT_LORA,
            files = listOf(
                MOSS_SFT_DIT,
                RemoteFile(HF + "unsloth/Qwen3.5-9B-GGUF/resolve/3885219b6810b007914f3a7950a8d1b469d598a5/Qwen3.5-9B-Q4_0.gguf", "llm.gguf", 5_379_417_312L),
                RemoteFile(HF + "realrebelai/MOSS-Image_GGUFs/resolve/4f21f583c9213eb2230a09e9b33bfa86605aecf2/MOSS-VAE.safetensors", "vae.safetensors", 249_521_372L),
                RemoteFile(HF + "OpenMOSS-Team/MOSS-Image-Base/resolve/85975793d8b3d432f1b6e27f352abaa4c2a4c0d3/tokenizer/tokenizer.json", "tokenizer.json", 19_989_325L),
                // ⚠ Pinned to the commit we tested: a file called "latest" on `main` can change under every phone, at this same size.
                RemoteFile(HF + "lodestones/MOSS-Image-SFT-8-steps-dmd/resolve/f95df83b5e90ae91ea412434b3f9b7f1c8c6314f/lora_latest.safetensors", MOSS_SFT_LORA, MOSS_OLD_LORA_BYTES),
            ),
        ).withOldMossWeights(),
        // ⭐ MOSS-Image SFT with NO speed-up: 50 steps at CFG 3 with a negative prompt, from the modes' newer weights and never the older file (one
        // build). S25, INT8, 1024x1024: 480 s, about 2.5 GB of memory left free (2026-12-28, `docs/MOSS.md` §4c). ⚠ Measured on v79 alone.
        // ⚠ Not on the 8 Gen 1: its pack has the speed-up LoRA in the slot of the weights ([ModelSpec.buildFor]).
        *(if (!MossModes.OFFERS_FULL) emptyArray() else arrayOf(dit(
            MossModes.FULL, "MOSS-Image SFT (Full model, 25 to 50 steps)", Family.MOSS, KREA2, steps = 50, cfg = 3.0,
            ownDitParts = true,
            minArch = DIT_V73_MIN_ARCH,
            partsFrom = "moss_image",
            prompt = "a red fox sitting in a snowy pine forest at dawn, soft light, photograph",
            files = listOf(
                MOSS_SFT_DIT,
                RemoteFile(HF + "unsloth/Qwen3.5-9B-GGUF/resolve/3885219b6810b007914f3a7950a8d1b469d598a5/Qwen3.5-9B-Q4_0.gguf", "llm.gguf", 5_379_417_312L),
                RemoteFile(HF + "realrebelai/MOSS-Image_GGUFs/resolve/4f21f583c9213eb2230a09e9b33bfa86605aecf2/MOSS-VAE.safetensors", "vae.safetensors", 249_521_372L),
                RemoteFile(HF + "OpenMOSS-Team/MOSS-Image-Base/resolve/85975793d8b3d432f1b6e27f352abaa4c2a4c0d3/tokenizer/tokenizer.json", "tokenizer.json", 19_989_325L),
            ),
        ).copy(negative = "worst quality, bad anatomy, watermark, jpeg artifact"))),
        // ⭐ MOSS-Image BASE (#6960, a tester's wish): the pre-SFT model, as Q4_0 (ours, from realrebelai's Base Q8_0,
        // 2026-10-21; the same 3,217,359,072 bytes as SFT's, the same layout), with lodestones' Base 8-step DMD LoRA
        // (CFG 1, 4-8 steps, its card). ⭐ SFT's encoder, VAE and tokenizer are BORROWED when SFT is installed
        // ([ModelSpec.partsFrom], backend 040): 5.6 GB not fetched twice; this list still names them for a phone
        // without SFT. ⚠ Never run on a phone until measured (PROGRESS).
        dit(
            "moss_image_base", "MOSS-Image Base (8 steps)", Family.MOSS, KREA2, steps = 8,
            ownDitParts = true,
            minArch = DIT_V73_MIN_ARCH,
            partsFrom = "moss_image",
            prompt = "a red fox sitting in a snowy pine forest at dawn, soft light, photograph",
            ownLora = MOSS_LORA,
            files = listOf(
                RemoteFile(HF + "AbrahamPJ/nightmare-moss-image/resolve/main/moss-image-base-q4_0.gguf", "dit.gguf", 3_217_359_072L),
                RemoteFile(HF + "unsloth/Qwen3.5-9B-GGUF/resolve/3885219b6810b007914f3a7950a8d1b469d598a5/Qwen3.5-9B-Q4_0.gguf", "llm.gguf", 5_379_417_312L),
                RemoteFile(HF + "realrebelai/MOSS-Image_GGUFs/resolve/4f21f583c9213eb2230a09e9b33bfa86605aecf2/MOSS-VAE.safetensors", "vae.safetensors", 249_521_372L),
                RemoteFile(HF + "OpenMOSS-Team/MOSS-Image-Base/resolve/85975793d8b3d432f1b6e27f352abaa4c2a4c0d3/tokenizer/tokenizer.json", "tokenizer.json", 19_989_325L),
                RemoteFile(HF + "lodestones/MOSS-Image-Base-8-steps-dmd/resolve/da05cb3b52899179e2bb5f7efe1058fefcbae21b/lora.safetensors", MOSS_LORA, 1_189_176_800L),
            ),
        ),
        // ⭐ MOSS-Image TURBO (1.6.215, the user's call): molbal's "MOSS Image Turbo GGUF (8 step)" Q4_0, SFT with
        // lodestones' 8-step LoRA merged before quantizing (CivitAI 3415613, every permission open; re-hosted on ours).
        // No run-time LoRA, so the fastest MOSS: S25 1024² 8 steps 145 s against SFT's 163 s (`docs/MOSS.md` §3).
        // Fused `proj.qkv` (Comfy-Org's layout). SFT's parts BORROWED as Base does ([ModelSpec.partsFrom]).
        // ⭐ [ModelSpec.retired] since 1.6.489: 4 steps is sooner done and no worse. Whoever has it keeps it.
        dit(
            "moss_image_turbo", "MOSS-Image Turbo (8 steps)", Family.MOSS, KREA2, steps = 8,
            ownDitParts = true,
            minArch = DIT_V73_MIN_ARCH,
            partsFrom = "moss_image",
            retired = true,
            prompt = "a red fox sitting in a snowy pine forest at dawn, soft light, photograph",
            files = listOf(
                RemoteFile(HF + "AbrahamPJ/nightmare-moss-image/resolve/main/moss-image-turbo-q4_0-molbal.gguf", "dit.gguf", 3_328_170_880L),
                RemoteFile(HF + "unsloth/Qwen3.5-9B-GGUF/resolve/3885219b6810b007914f3a7950a8d1b469d598a5/Qwen3.5-9B-Q4_0.gguf", "llm.gguf", 5_379_417_312L),
                RemoteFile(HF + "realrebelai/MOSS-Image_GGUFs/resolve/4f21f583c9213eb2230a09e9b33bfa86605aecf2/MOSS-VAE.safetensors", "vae.safetensors", 249_521_372L),
                RemoteFile(HF + "OpenMOSS-Team/MOSS-Image-Base/resolve/85975793d8b3d432f1b6e27f352abaa4c2a4c0d3/tokenizer/tokenizer.json", "tokenizer.json", 19_989_325L),
            ),
        ),
        // ⭐ MOSS-Image SFT from Q8_0, on the 8 Gen 1's route alone ([HexAnima.MOSS_Q8_ID], GitHub #217): every other phone runs the
        // Q4_0 its NPU or GPU has kernels for. Ours, from OpenMOSS's own weights (`engines/moss/make_q8.py`). ⚠ AFTER the others:
        // the first MOSS here is a new flow's model. SFT's encoder, VAE, tokenizer and LoRA BORROWED as Base does.
        dit(
            HexAnima.MOSS_Q8_ID, "MOSS-Image SFT Q8_0 (6 to 8-step model, cleaner detail)", Family.MOSS, KREA2, steps = MOSS_SFT_STEPS,
            ownDitParts = true,
            minArch = DIT_V73_MIN_ARCH,
            partsFrom = "moss_image",
            hexOnly = true,
            prompt = "a red fox sitting in a snowy pine forest at dawn, soft light, photograph",
            ownLora = MOSS_SFT_LORA,
            files = listOf(
                RemoteFile(HF + "AbrahamPJ/nightmare-moss-image/resolve/main/moss-image-sft-q8_0.gguf", "dit.gguf", 5_705_576_736L, sha256 = "fdaf1f43abbe342a96f4e6c85458a3cd36a40e014009f5dc35d6d8995a1724a7"),
                RemoteFile(HF + "unsloth/Qwen3.5-9B-GGUF/resolve/3885219b6810b007914f3a7950a8d1b469d598a5/Qwen3.5-9B-Q4_0.gguf", "llm.gguf", 5_379_417_312L),
                RemoteFile(HF + "realrebelai/MOSS-Image_GGUFs/resolve/4f21f583c9213eb2230a09e9b33bfa86605aecf2/MOSS-VAE.safetensors", "vae.safetensors", 249_521_372L),
                RemoteFile(HF + "OpenMOSS-Team/MOSS-Image-Base/resolve/85975793d8b3d432f1b6e27f352abaa4c2a4c0d3/tokenizer/tokenizer.json", "tokenizer.json", 19_989_325L),
                RemoteFile(HF + "lodestones/MOSS-Image-SFT-8-steps-dmd/resolve/f95df83b5e90ae91ea412434b3f9b7f1c8c6314f/lora_latest.safetensors", MOSS_SFT_LORA, MOSS_OLD_LORA_BYTES),
            ),
        ),
        // ⭐⭐ FLUX.3 Image Klein (Black Forest Labs, 5.6B, FLUX Kommunity License; `NOTICE`): leejet's Q4_0 DiT (every
        // matmul Q4_0, the NPU's), Krea 2's Qwen3-VL-4B Q4_0 encoder and tokenizer.json (the engine reads
        // layers 4 to 32 through Qwen3-VL's template, `dit/042`), and Klein's FLUX.2 VAE from the same url as Ideogram's
        // (BFL's own comfy repo is gated). The distilled model: 16 steps at CFG 1, euler (upstream's docs/flux3.md).
        // Launched as `--type krea2`, the engine reads FLUX.3 off the weights. Sizes read off the files 2026-10-25.
        // ⭐ Krea 2's encoder and tokenizer are BORROWED when Krea 2 is installed ([ModelSpec.partsFrom], backend 040):
        // 2.4 GB not fetched twice. The VAE is never Krea 2's (Wan's), so it is always this model's own.
        dit(
            "flux3_klein", "FLUX.3 Image Klein", Family.FLUX3, KREA2, steps = 16,
            ownDitParts = true,
            partsFrom = "krea2_turbo",
            // ⭐ v75 (8 Gen 3, alpha) since 1.6.249: engine `dit-engine-abi108-fibo` carries `dit/055`'s block cut
            // points, so the 2.75 GiB budget streams it (S25 forced to v75: 512² 129 s, 58 dB from v79; DEVICES §3e).
            minArch = DIT_GGML_MIN_ARCH,
            prompt = "a red fox sitting in a snowy pine forest at dawn, soft light, photograph",
            files = listOf(
                RemoteFile(HF + "leejet/flux-3-image-klein-GGUF/resolve/57dfa91df2284f4985a4107c399d05d12e0f9b63/flux3-image-klein-Q4_0.gguf", "dit.gguf", 3_514_023_104L),
                RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/Qwen_Qwen3-VL-4B-Instruct-Q4_0.gguf", "llm.gguf", 2_375_774_112L),
                RemoteFile(HF + "zhiyuanasad/flux2_klein_adreno/resolve/233d195563e9f3edeb7c85c6f2b46cb9e7315411/vae.safetensors", "vae.safetensors", 336_213_556L),
                RemoteFile(HF + "Qwen/Qwen3-VL-4B-Instruct/resolve/ebb281ec70b05090aa6165b016eac8ec08e71b17/tokenizer.json", "tokenizer.json", 7_032_403L),
            ),
        ),
        // ⭐⭐ Fibo 2.0 Edit Turbo (Bria, 8B, non-commercial, GH #69; `NOTICE`): realrebelai's Q4_0 GGUF, FLUX.3's Qwen3-VL-4B
        // Q4_0 encoder and tokenizer with bartowski's f16 vision tower (`llm_vision.gguf`: Fibo reads the picture through
        // it, backend 049 passes it), the FLUX.2 VAE. 4 steps at CFG 1, euler (upstream's fibo2-edit-turbo recipe).
        // Launched as `--type krea2`; the engine reads Fibo off the weights (`dit/056`). An editor: the picture is the
        // reference (backend 049 makes a launch with a vision tower a native editor). ⭐ S25 (sd-cli, engine 056+057,
        // `all=disk` 2.5 GiB, 512² 4 steps): 72 s, 15 s a step, the CPU's edit within 32 dB; without 057's fused rope
        // 53 s a step. ⭐ v75 (the S25 forced to the 8 Gen 3 skel, the app's below-v79 op filter, 2.75 GiB): 82 s, the
        // v79 picture within 56.6 dB (`docs/FIBO2.md` §2). ⭐ Krea 2's encoder and tokenizer are borrowed when Krea 2
        // is installed ([ModelSpec.partsFrom]), as FLUX.3's are. Sizes read off the files 2026-10-27.
        dit(
            "fibo2_edit_turbo", "Fibo 2.0 Edit Turbo", Family.FIBO2, KREA2, steps = 4,
            // ⭐ The 8 Gen 2, experimental: the S25 held to v73, 1024² 4 steps, 106 s and an edit in 254, against 66 and 184; both clean, 2026-12-29.
            gen2Too = true,
            ownDitParts = true,
            partsFrom = "krea2_turbo",
            minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
            minArch = DIT_GGML_MIN_ARCH,
            prompt = "Make the sky a warm sunset and keep everything else the same",
            files = listOf(
                // ⭐ Ours: realrebelai's Q4_0 with its BF16 cross-attention, perceiver and noise refiner also Q4_0 (4.87 GB, not
                // 6.59): the same edit within 29 dB, and 11.4 s a step on the S25 against 15 (`docs/FIBO2.md` §2).
                RemoteFile(HF + "AbrahamPJ/fibo2-edit-turbo-q4_0-gguf/resolve/main/fibo2_edit_turbo-q4_0.gguf", "dit.gguf", 4_870_390_432L),
                RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/Qwen_Qwen3-VL-4B-Instruct-Q4_0.gguf", "llm.gguf", 2_375_774_112L),
                RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/mmproj-Qwen_Qwen3-VL-4B-Instruct-f16.gguf", "llm_vision.gguf", 836_180_256L),
                RemoteFile(HF + "zhiyuanasad/flux2_klein_adreno/resolve/233d195563e9f3edeb7c85c6f2b46cb9e7315411/vae.safetensors", "vae.safetensors", 336_213_556L),
                RemoteFile(HF + "Qwen/Qwen3-VL-4B-Instruct/resolve/ebb281ec70b05090aa6165b016eac8ec08e71b17/tokenizer.json", "tokenizer.json", 7_032_403L),
            ),
        ),
        // ⭐ Fibo 2.0 Dev (Bria, 8B, non-commercial; the user's call 2026-11-21, Saved #8329): the base model, text to image
        // and editing, 30 steps at CFG 5 (realrebelai's and molbal's cards: 30-50 at ~5). Ours: realrebelai's Q4_0 made
        // all-Q4_0 as Edit Turbo's (`../LocalDream/fibo/requant_q4.py`, 4.87 GB, 2026-11-21). The same architecture, so
        // the same launch (`dit/056`, backend 049); it BORROWS Edit Turbo's vision tower, VAE, encoder and tokenizer when
        // Edit Turbo holds them ([ModelSpec.partsFrom]; a part Edit Turbo itself borrowed from Krea 2 is fetched here).
        dit(
            "fibo2_dev", "Fibo 2.0 Dev", Family.FIBO2, KREA2, steps = 30, cfg = 5.0,
            ownDitParts = true,
            partsFrom = "fibo2_edit_turbo",
            minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
            minArch = DIT_GGML_MIN_ARCH,
            prompt = "a red fox sitting in a snowy pine forest at dawn, soft light, photograph",
            files = listOf(
                RemoteFile(HF + "AbrahamPJ/fibo2-dev-q4_0-gguf/resolve/main/fibo2_dev-q4_0.gguf", "dit.gguf", 4_870_390_432L),
                RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/Qwen_Qwen3-VL-4B-Instruct-Q4_0.gguf", "llm.gguf", 2_375_774_112L),
                RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/mmproj-Qwen_Qwen3-VL-4B-Instruct-f16.gguf", "llm_vision.gguf", 836_180_256L),
                RemoteFile(HF + "zhiyuanasad/flux2_klein_adreno/resolve/233d195563e9f3edeb7c85c6f2b46cb9e7315411/vae.safetensors", "vae.safetensors", 336_213_556L),
                RemoteFile(HF + "Qwen/Qwen3-VL-4B-Instruct/resolve/ebb281ec70b05090aa6165b016eac8ec08e71b17/tokenizer.json", "tokenizer.json", 7_032_403L),
            ),
        ),
        // ⭐⭐ RMBG 3.0 (Bria, non-commercial, GitHub #136): Fibo 2.0 Edit Turbo fine-tuned to render an alpha matte in
        // 4 steps at CFG 1. Ours: Bria's `rmbg3_bf16.safetensors` in Edit Turbo's per-tensor types, the same 634 tensors
        // (`../LocalDream/fibo/rmbg3/rmbg3_q4.py`), so the same launch; every other part is BORROWED from Edit Turbo.
        // ⚠ The prompt is fixed ([ModelSpec.matte]): another one gives a coloured picture, not a matte.
        dit(
            RMBG3, "RMBG 3.0 (background remover)", Family.FIBO2, KREA2, steps = 4,
            ownDitParts = true,
            partsFrom = "fibo2_edit_turbo",
            minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
            minArch = DIT_GGML_MIN_ARCH,
            prompt = Matte.INSTRUCTION,
            matte = true,
            files = listOf(
                RemoteFile(HF + "AbrahamPJ/rmbg-3.0-q4_0-gguf/resolve/main/rmbg3-q4_0.gguf", "dit.gguf", RMBG3_BYTES),
                RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/Qwen_Qwen3-VL-4B-Instruct-Q4_0.gguf", "llm.gguf", 2_375_774_112L),
                RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/mmproj-Qwen_Qwen3-VL-4B-Instruct-f16.gguf", "llm_vision.gguf", 836_180_256L),
                RemoteFile(HF + "zhiyuanasad/flux2_klein_adreno/resolve/233d195563e9f3edeb7c85c6f2b46cb9e7315411/vae.safetensors", "vae.safetensors", 336_213_556L),
                RemoteFile(HF + "Qwen/Qwen3-VL-4B-Instruct/resolve/ebb281ec70b05090aa6165b016eac8ec08e71b17/tokenizer.json", "tokenizer.json", 7_032_403L),
            ),
        ),
        // ⭐⭐ Ideogram 4 (Ideogram Non-Commercial Model Agreement; `NOTICE`): leejet's Q4_0 DiT, unsloth's Qwen3-VL-8B
        // Q4_0 (the engine reads 13 of its hidden layers) with Qwen3-VL's tokenizer.json (the backend loads one for a
        // `krea2` launch), Klein's FLUX.2 VAE, and ostris' TurboTime LoRA on every render ([ModelSpec.ownLora]): the
        // base needs a second 9.3B unconditional model and 20+ steps. ⚠ `dit/029` is what makes it usable: the stock
        // engine runs its rope as composed ops, 73-85 s a step at 768². Measured on the S25 (v79, sd-cli, `all=disk`
        // 2.5 GiB): 768² 8 steps 324 s, 36-42 s a step, the sign's text spelled right. By the app's own route 2026-12-31: 101 s, and
        // 62 s with engine `dit/318` in INT8 on the fused blocks ([DitRoute.INT8_PICKS]). ⚠ v79 only. Sizes read off the files 2026-10-18.
        dit(
            "ideogram_4_turbo", "Ideogram 4 (8 steps)", Family.IDEOGRAM, KREA2, steps = 8,
            ownDitParts = true,
            // ⚠ Krea 2's gate and budget ([BackendProcess.kreaBudget]): 6.2 GB on the NPU, streamed below 16 GB.
            minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
            minArch = DIT_MIN_ARCH,
            startRes = Res(768, 768),
            prompt = "a cozy bookshop storefront at dusk, a wide wooden sign above the window reads OPEN LATE, warm light, realistic photograph",
            ownLora = IDEOGRAM_LORA,
            files = listOf(
                RemoteFile(HF + "leejet/ideogram-4-GGUF/resolve/c93c0ac616d3abc7910c9af0bf117244ce3a11c4/ideogram4-Q4_0.gguf", "dit.gguf", 5_643_820_832L),
                RemoteFile(HF + "unsloth/Qwen3-VL-8B-Instruct-GGUF/resolve/b93a7ee713758252c555be4210c00540df954dc2/Qwen3-VL-8B-Instruct-Q4_0.gguf", "llm.gguf", 4_787_333_984L),
                RemoteFile(HF + "zhiyuanasad/flux2_klein_adreno/resolve/233d195563e9f3edeb7c85c6f2b46cb9e7315411/vae.safetensors", "vae.safetensors", 336_213_556L),
                RemoteFile(HF + "Qwen/Qwen3-VL-8B-Instruct/resolve/0c351dd01ed87e9c1b53cbc748cba10e6187ff3b/tokenizer.json", "tokenizer.json", 7_032_403L),
                RemoteFile(HF + "ostris/ideogram_4_turbotime_lora/resolve/63f528b4fa97bb3be64dff89096c83b8e9b84b87/ideogram_4_turbotime_v1.safetensors", IDEOGRAM_LORA, 846_778_576L),
            ),
        ),
        // ⭐⭐ Ideogram 4.6 dev (the same non-commercial agreement; `NOTICE`): simota1987's Q4_0, Ideogram 4's encoder, VAE and tokenizer
        // (BORROWED when Ideogram 4 is installed, [ModelSpec.partsFrom]: 5.13 GB) and lvladikov's 3-step LoRA on every render. ⭐ An editor too
        // (`dit/316`): a reference is read in its own shape, one megapixel at most. ⚠ It needs an engine with `dit/316`. Sizes read off the files 2026-12-31.
        dit(
            "ideogram_46_dev", "Ideogram 4.6 (3 steps)", Family.IDEOGRAM46, KREA2, steps = 3,
            ownDitParts = true,
            partsFrom = "ideogram_4_turbo",
            minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
            minArch = DIT_V73_MIN_ARCH,  // ⭐ below v75 experimental ([ModelSpec.v73ExperimentalOn], [ModelSpec.ideogram46OnSChip])
            startRes = Res(768, 768),
            prompt = "a cozy bookshop storefront at dusk, a wide wooden sign above the window reads OPEN LATE, warm light, realistic photograph",
            ownLora = IDEOGRAM46_LORA,
            files = listOf(
                RemoteFile(HF + "simota1987/Ideogram-4.6-dev-Q4_0-GGUF/resolve/3769de714f61c9a34f59ff43fcd09b8592d8c6fd/ideogram_4.6-Q4_0.gguf", "dit.gguf", 5_413_569_376L),
                RemoteFile(HF + "unsloth/Qwen3-VL-8B-Instruct-GGUF/resolve/b93a7ee713758252c555be4210c00540df954dc2/Qwen3-VL-8B-Instruct-Q4_0.gguf", "llm.gguf", 4_787_333_984L),
                RemoteFile(HF + "zhiyuanasad/flux2_klein_adreno/resolve/233d195563e9f3edeb7c85c6f2b46cb9e7315411/vae.safetensors", "vae.safetensors", 336_213_556L),
                RemoteFile(HF + "Qwen/Qwen3-VL-8B-Instruct/resolve/0c351dd01ed87e9c1b53cbc748cba10e6187ff3b/tokenizer.json", "tokenizer.json", 7_032_403L),
                RemoteFile(HF + "lvladikov/Ideogram-4.6-dev-Distill-3steps-eDMD-LADD-LoRA/resolve/0e0a21847a1848ba62ecf9ed8d95a83db64b01df/ideogram46_3steps_edmd_ladd_rank_64_lora_comfyui.safetensors", IDEOGRAM46_LORA, 501_413_728L),
            ),
        ),
        // ⭐ …and with no speed-up LoRA: 12 steps without guidance, as its maker runs it (TG-104). Every file is the 3-step one's ([MossModes]).
        dit(
            MossModes.IDEOGRAM_TWELVE, "Ideogram 4.6 (12 steps)", Family.IDEOGRAM46, KREA2, steps = 12,
            ownDitParts = true,
            partsFrom = MossModes.IDEOGRAM_THREE,
            minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
            minArch = DIT_V73_MIN_ARCH,  // ⭐ below v75 experimental ([ModelSpec.v73ExperimentalOn], [ModelSpec.ideogram46OnSChip])
            startRes = Res(768, 768),
            prompt = "a cozy bookshop storefront at dusk, a wide wooden sign above the window reads OPEN LATE, warm light, realistic photograph",
            files = listOf(
                RemoteFile(HF + "simota1987/Ideogram-4.6-dev-Q4_0-GGUF/resolve/3769de714f61c9a34f59ff43fcd09b8592d8c6fd/ideogram_4.6-Q4_0.gguf", "dit.gguf", 5_413_569_376L),
                RemoteFile(HF + "unsloth/Qwen3-VL-8B-Instruct-GGUF/resolve/b93a7ee713758252c555be4210c00540df954dc2/Qwen3-VL-8B-Instruct-Q4_0.gguf", "llm.gguf", 4_787_333_984L),
                RemoteFile(HF + "zhiyuanasad/flux2_klein_adreno/resolve/233d195563e9f3edeb7c85c6f2b46cb9e7315411/vae.safetensors", "vae.safetensors", 336_213_556L),
                RemoteFile(HF + "Qwen/Qwen3-VL-8B-Instruct/resolve/0c351dd01ed87e9c1b53cbc748cba10e6187ff3b/tokenizer.json", "tokenizer.json", 7_032_403L),
            ),
        ),
        // ⭐ MiniMax H3 Image ([Family.H3IMAGE], `docs/MINIMAX-H3.md` §7): our Q4_0 of Comfy-Org's pruned bf16 DiT (40.2 GB:
        // FastH3's 50 blocks with six PDD output heads and no audio), the image VAE as Comfy ships it, and FastH3's text
        // route, Qwen3-VL-4B through ClipProj v3.1 (Krea 2's 4B and tokenizer when Krea 2 is installed, [ModelSpec.partsFrom]).
        // 6 steps at CFG 1: the engine blends the heads on its own six sigmas ("Normal" schedule). ⚠ v79 until v75 is run.
        dit(
            "minimax_h3_image", "MiniMax H3 Image", Family.H3IMAGE, KREA2, steps = 6,
            startRes = H3_IMAGE_START,
            ownDitParts = true,
            partsFrom = "krea2_turbo",
            minArch = DIT_GGML_MIN_ARCH,
            minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
            prompt = "a silver tabby kitten holding a hand-painted wooden sign that reads NIGHTMARE, natural daylight, realistic photograph",
            files = listOf(
                RemoteFile(HF + "AbrahamPJ/minimax-h3-image-q4_0-gguf/resolve/main/minimax_h3_image_q4_0.gguf", "dit.gguf", H3_IMAGE_DIT_BYTES),
                RemoteFile(HF + "Comfy-Org/MiniMax-H3-Image/resolve/bacff39403ac8e4a4cb6e34d5a130455b3da3bf2/vae/minimax_h3_image_vae_fp16.safetensors", "vae.safetensors", 1_168_505_312L),
                RemoteFile(HF + "NicoLab28/ClipProj-MiniMax-H3/resolve/2ebdbcdc27a29a9607efdb221a9afcb9a0cdd808/mmh3-4b-ClipProj-v3.1.safetensors", H3_CLIPPROJ, 26_256_128L),
                RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/Qwen_Qwen3-VL-4B-Instruct-Q4_0.gguf", "llm.gguf", 2_375_774_112L),
                RemoteFile(HF + "Qwen/Qwen3-VL-4B-Instruct/resolve/ebb281ec70b05090aa6165b016eac8ec08e71b17/tokenizer.json", "tokenizer.json", 7_032_403L),
            ),
        ).copy(
            licence = ModelLicence(R.string.licence_h3img_title, R.string.licence_h3img_terms, "https://huggingface.co/MiniMaxAI/MiniMax-H3-Image/blob/main/LICENSE"),
        ),
        // ⭐ FLUX.2 Klein 9B — the same architecture as 4B, so the same family,
        // sampler and edit; only the files differ. `leejet`'s Q4_0 DiT and
        // Qwen3-8B as the text encoder, as the fork's README runs it (7841da2;
        // sizes HEAD-checked 2026-09-28). The VAE and tokenizer are 4B's.
        //
        // ⚠ [ModelSpec.ownDitParts]: the 8B encoder is not the family's 4B one,
        // so nothing here may come from, or go to, `_dit_shared`.
        // ⚠ `lowram` (te=disk) is the fork's own setting for the 9B: 10.7 GB on
        // disk, a 5.6 GB DiT — Z-Image's footprint with its encoder streamed.
        dit(
            "flux2_klein_9b", "FLUX.2 Klein 9B", Family.FLUX2, KLEIN, steps = 4,
            lowram = true,
            minArch = DIT_V73_MIN_ARCH,
            // ⚠ Measured 2026-09-28 on the 12 GB S25 Ultra, five renders in a
            // row: 768² 5 of 5 (64–94 s); 1024² 3 of 4 (84–97 s), the fourth
            // reaped by lmkd mid-sampling. ⇒ Nodes start at 768.
            startRes = Res(768, 768),
            ownDitParts = true,
            // ⭐ GitHub #105: on the GPU route where HMX is off, streamed, when free RAM allows ([ModelSpec.gpuNoHmx]).
            gpuNoHmx = true,
            files = listOf(
                RemoteFile(HF + "leejet/FLUX.2-klein-9B-GGUF/resolve/cc588497a95ffc2937ebbd6b9b3916a11ada6e5b/flux-2-klein-9b-Q4_0.gguf", "dit.gguf", 5_616_208_032L),
                RemoteFile(HF + "bartowski/Qwen_Qwen3-8B-GGUF/resolve/0b69f75b7472688e6808490aa2b85efdb81b5ce7/Qwen_Qwen3-8B-Q4_0.gguf", "llm.gguf", 4_787_332_640L),
                RemoteFile(HF + "zhiyuanasad/flux2_klein_adreno/resolve/233d195563e9f3edeb7c85c6f2b46cb9e7315411/vae.safetensors", "vae.safetensors", 336_213_556L),
                RemoteFile(HF + "Qwen/Qwen3-8B/resolve/b968826d9c46dd6066d109eabc6255188de91218/tokenizer.json", "tokenizer.json", DIT_TOKENIZER_BYTES),
            ),
        ),
        // ⭐ Qwen Image 2.1 — upstream local-dream v3.0.0-alpha.3 (440899f) and
        // alpha.4 (18be9aa), sizes HEAD-checked. A DiT plus Qwen3-VL-8B as the
        // text encoder; `llm_vision.gguf` is its vision tower, which native
        // EDITING needs. 20 steps at cfg 1, upstream's defaults.
        //
        // ⭐⭐ TWO BUILDS BY RAM (the user's call, 2026-10-06): alpha.4 moved the
        // DiT to unsloth's FP8 (7.1 GB, 6.8 GB of params) — and on the 12 GB S25
        // Ultra, with the app IN FRONT, the text encoder ran (3.74 GB) and lmkd
        // killed the app 2 s into the FP8 DiT load (`docs/DIT.md` §9b). So FP8 is
        // the 16 GB class's build and Q4_0 (4.2 GB, 4.0 GB of params; ran here on
        // 2026-09-28) is everyone else's. The parts beside the DiT are shared.
        //
        // ⚠ Whatever the build, the backend runs it `all=disk` — each of TE, DiT
        // and VAE loaded for its stage and dropped (backend-patches/013, 022).
        // ⚠ Every file lives in the model's OWN directory: `_dit_shared` holds
        // FLUX.2/Z-Image's Qwen3-4B encoder and VAE, which are not these.
        // ⚠ [reclaimObsolete] deletes the OTHER build's DiT: backend 014 loads a
        // `dit.gguf` in preference to `dit.safetensors`.
        run {
            val fp8 = listOf(QWEN21_FP8) + QWEN21_SHARED
            val q4 = listOf(QWEN21_Q4) + QWEN21_SHARED
            dit(
                "qwen_image_2_1", "Qwen Image 2.1", Family.QWEN21, QWEN21, steps = 20,
                prompt = "a lovely cat holding a sign that says 'Qwen Image 2.1',",
                ownDitParts = true,
                files = q4,
                builds = listOf(
                    Build(TIER_DIT, "", fp8.sumOf { it.bytes }, DIT_MIN_ARCH, 8, minRamBytes = Prefs.LOWRAM_BELOW_BYTES, files = fp8),
                    // ⭐ Q4_0: also the build a v75 phone takes, whatever its RAM ([DIT_GGML_MIN_ARCH]).
                    Build(TIER_DIT, "", q4.sumOf { it.bytes }, DIT_GGML_MIN_ARCH, 8, files = q4),
                ),
            )
        },
        // ⭐ Qwen Image 2.1 TURBO (the user's call, 2026-10-14: a second entry, the base stays): the same
        // 7B, distilled to 8 steps at cfg 1. S25, 1024²: 104 s against the base's 259 s; edit 469 s against
        // 14.5 min (`docs/DIT.md` §9b). One Q4_0 build for every phone (no Turbo FP8 is published).
        // ⚠ Its own directory, like the base: the backend reads Qwen's parts from the model's dir only, so a
        // phone with both holds the 6.6 GB of parts twice (FUSE has no links; [CustomModels.ditPartsPlan]).
        // ⚠ Turbo was distilled on its own 8 sigmas; the engine sends sd.cpp's shift 3, which looked the same
        // on the S25 (one prompt). The exact schedule needs an ABI 107 engine.
        run {
            val turbo = listOf(QWEN21_TURBO_Q4) + QWEN21_SHARED
            val small = turbo + QWEN21_TAE
            dit(
                "qwen_image_2_1_turbo", "Qwen Image 2.1 Turbo", Family.QWEN21, QWEN21, steps = 8,
                prompt = "a lovely cat holding a sign that says 'Qwen Image 2.1',",
                ownDitParts = true,
                files = turbo,
                builds = listOf(
                    // ⭐ Every other phone; the 8 Gen 2 family experimental ([ModelSpec.v73ExperimentalOn]), its decode: [QwenDecode].
                    Build(TIER_DIT, "", turbo.sumOf { it.bytes }, DIT_V73_MIN_ARCH, ditVtcmFloor(DIT_V73_MIN_ARCH), files = turbo),
                    // ⭐ The 8s Gen 3, 8s Gen 4 and 7 Gen 4, experimental: the same files and the small decoder ([ModelSpec.qwenOnSChip]).
                    Build(TIER_DIT, "", small.sumOf { it.bytes }, DIT_V73_MIN_ARCH, ditVtcmFloor(DIT_V73_MIN_ARCH), files = small, fp16WrongOnly = true),
                ),
            )
        },
    )

    /**
     * ⭐ Every catalogue model, the video ones ([video]) included. ⚠ Only the launch path and
     * the video row need [video]; a checkpoint list must keep reading [all].
     */
    fun byId(id: String): ModelSpec? = all.firstOrNull { it.id == id } ?: video.firstOrNull { it.id == id }
        ?: LocalDreamModels.SDXL_BUILT_INS[id]?.let { now -> all.firstOrNull { it.id == now } }

    /** ⭐ MOSS-Image SFT at 4 steps with its LoRA merged in ([ModelSpec.fasterOf]). */
    const val MOSS_FAST = "moss_image_4step_fast"

    /** ⭐ The other of the two a [ModelSpec.fasterOf] makes a pair, or null. */
    private fun otherOf(id: String): ModelSpec? = byId(id)?.let { s -> s.fasterOf?.let { byId(it) } ?: builtIn.firstOrNull { it.fasterOf == id } }

    /**
     * ⭐ The id to run in place of [id]: its pair's other model, when [id] is not on the phone and that one is. Null = [id] as it is.
     * ⚠ The pair alone: both draw in 4 steps. 6 to 8 steps is another picture and another wait, so it never stands in for them.
     */
    fun hereInstead(context: Context, id: String): String? {
        val other = otherOf(id) ?: return null
        return other.id.takeIf { byId(id)?.installed(context) != true && other.installed(context) }
    }

    /**
     * ⭐ What a flow that names [spec] is offered when it is not here: the 4-step model for its Fast file, which only its own row in the window
     * downloads, and for [ModelSpec.retired]. Any other model is itself.
     */
    fun toDownload(spec: ModelSpec): ModelSpec = (if (spec.retired) MossModes.FOUR else spec.fasterOf)?.let { byId(it) } ?: spec

    /** ⭐ The catalogue models listing [f] (same url, name, size) in any build: [ModelSpec.lentBy]'s candidates. */
    fun listers(f: RemoteFile): List<ModelSpec> = byFile[Triple(f.url, f.name, f.bytes)].orEmpty()

    private val byFile: Map<Triple<String, String, Long>, List<ModelSpec>> by lazy {
        val m = HashMap<Triple<String, String, Long>, MutableList<ModelSpec>>()
        for (spec in all + video) {
            for (f in (spec.builds.flatMap { it.files } + spec.files).distinct()) {
                val list = m.getOrPut(Triple(f.url, f.name, f.bytes)) { ArrayList() }
                if (spec !in list) list += spec
            }
        }
        m
    }

    /** ⭐ The backend `--type` of [WAN22] (backend 028). */
    const val WAN = "wan"

    /**
     * ⭐⭐ **Wan 2.2 TI2V 5B Turbo** — quanhaol's Self-Forcing DMD distillation, 4 steps at
     * cfg 1, as hum-ma's Q4_0 GGUF; umT5-XXL as city96's Q4_K_M (Q8_0's picture quality,
     * 2.3 GB less RAM); TAEHV as the decoder (madebyollin, GitHub only, pinned to a commit). Sizes HEAD-checked 2026-10-14.
     * Measured on the S25 Ultra: `docs/VIDEO-GGML.md` §1.
     * ⭐ Alpha on the 8 Gen 3 (v75, the user's call 2026-10-14): the S25 forced to v75 renders the v79
     * clip (50.5 dB, T2V). ⚠ Unproven on a real 8 Gen 3, whose ~3.1 GB map cap the forced S25 lacks
     * (`docs/VIDEO-GGML.md` §6).
     */
    val WAN22: ModelSpec = dit(
        "wan22_ti2v_turbo", "Wan 2.2 Turbo", Family.WAN, WAN, steps = 4,
        prompt = "",
        ownDitParts = true,
        minArch = DIT_V73_MIN_ARCH,  // ⭐ the 8 Gen 2 and 7+ Gen 3 on fp16 ([ModelSpec.v73ExperimentalOn]), the 8s chips on INT8 ([ModelSpec.int8VideoOn])
        files = listOf(
            RemoteFile(HF + "hum-ma/Wan2.2-TI2V-5B-Turbo-GGUF/resolve/9873ba175b4b204a81f4a43c9644e6c385ee4459/Wan2_2-TI2V-5B-Turbo-Q4_0.gguf", "dit.gguf", 3_033_897_696L),
            RemoteFile(HF + "city96/umt5-xxl-encoder-gguf/resolve/b535255bee98c2b0a59ea7c0ae2dcd0c6657b3b7/umt5-xxl-encoder-Q4_K_M.gguf", "umt5.gguf", 3_655_145_312L),
            RemoteFile("https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/taehv/taew2_2.safetensors", "tae.safetensors", 22_848_048L, fallbackUrl = "https://raw.githubusercontent.com/madebyollin/taehv/fa579a9a726b0a55951998d73e309bfdf0abd342/safetensors/taew2_2.safetensors"),
        ),
    )

    /**
     * ⭐⭐ **Wan 2.2 Fun 5B Control** (alibaba-pai, QuantStack's Q4_0 GGUF): a picture moving like a driving
     * video (its pose or depth), the "Motion transfer" flow (`npu.WanFunNode`, `docs/VIDEO-GGML.md` §7).
     * A fine-tune of the BASE TI2V 5B: Kijai's FastWan 5B LoRA ([FUN_LORA]) gives it 3 steps at cfg 1.
     * ⭐ Its umT5 and TAEHV are Wan 2.2 Turbo's when Turbo is installed ([ModelSpec.partsFrom]): 3.7 GB
     * then, 7.3 GB alone. Measured on the S25: 480x832 x49 in 84 s, 704x1280 x49 in 259 s (2026-10-15).
     */
    val WAN22_FUN: ModelSpec = dit(
        "wan22_fun5b_control", "Wan 2.2 Fun Control", Family.WAN, WAN, steps = 3,
        prompt = "",
        ownDitParts = true,
        partsFrom = "wan22_ti2v_turbo",
        minArch = DIT_V73_MIN_ARCH,  // ⭐ as [WAN22]
        files = listOf(
            RemoteFile(HF + "QuantStack/Wan2.2-Fun-5B-Control-GGUF/resolve/f994aab7895ba843a404688bdd7f422b33d9fd9b/Wan2.2-Fun-5B-Control-Q4_0.gguf", "dit.gguf", 3_040_004_960L),
            RemoteFile(HF + "Kijai/WanVideo_comfy/resolve/8260d429d19fd7a72304cad059160b95d843913f/FastWan/Wan2_2_5B_FastWanFullAttn_lora_rank_128_bf16.safetensors", FUN_LORA, 660_874_456L),
            RemoteFile(HF + "city96/umt5-xxl-encoder-gguf/resolve/b535255bee98c2b0a59ea7c0ae2dcd0c6657b3b7/umt5-xxl-encoder-Q4_K_M.gguf", "umt5.gguf", 3_655_145_312L),
            RemoteFile("https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/taehv/taew2_2.safetensors", "tae.safetensors", 22_848_048L, fallbackUrl = "https://raw.githubusercontent.com/madebyollin/taehv/fa579a9a726b0a55951998d73e309bfdf0abd342/safetensors/taew2_2.safetensors"),
        ),
    )

    /** ⭐ The video models with an INT8 route, for the chips without fp16 ([ModelSpec.int8VideoOn]): measured one by one. */
    val INT8_VIDEO_IDS = setOf("wan22_ti2v_turbo", "wan22_fun5b_control")

    /** ⭐ Fun Control's speed LoRA, in its own folder (applied by `npu.WanFunNode`). */
    const val FUN_LORA = "fastwan_lora.safetensors"

    /** ⭐ Wan 2.2 A14B's high-noise expert, beside its low-noise `dit.gguf` ([WAN22_A14B], engine `dit/044`). */
    const val WAN_HIGH_DIT = "dit_high.gguf"
    /** ⭐ Lightning's two halves, one per expert, applied on every clip by the engine (`dit/044`). */
    const val WAN_HIGH_LORA = "lightning_high.safetensors"
    const val WAN_LOW_LORA = "lightning_low.safetensors"

    /**
     * ⭐⭐ **Wan 2.2 T2V A14B** (Wan-AI, Apache 2.0): the big Wan, two 14B experts (high noise for the first steps,
     * low noise for the rest), QuantStack's Q4_0 GGUFs, 4 steps through lightx2v's Lightning LoRAs (Seko V1.1,
     * rank 64, one per expert: euler, shift 5, CFG 1, two steps each, their ComfyUI workflow). ⚠ The LoRAs are OUR
     * FP16 copies (AbrahamPJ/nightmare-wan22-a14b-lightning): the originals store `alpha` as I64, which the engine
     * aborts on ("type i32 unsupported"), and their F32 weights are twice the bytes to stream. The Wan 2.1 latent
     * space, so TAEHV's `taew2_1` decodes, and 16 fps. Its umT5 is Wan 2.2 Turbo's when Turbo is installed
     * ([ModelSpec.partsFrom]). ⚠ 8.6 GB a expert: it always STREAMS (`all=disk` + a budget, `npu.WanA14Node`), one
     * block at a time. Text to video; a wired picture runs [WAN22_A14B_I2V]. Measured on the S25: `docs/VIDEO-GGML.md` §8.
     */
    val WAN22_A14B: ModelSpec = dit(
        "wan22_t2v_a14b", "Wan 2.2 14B", Family.WAN, WAN, steps = 4,
        prompt = "",
        ownDitParts = true,
        partsFrom = "wan22_ti2v_turbo",
        minArch = DIT_MIN_ARCH,
        minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
        files = listOf(
            RemoteFile(HF + "QuantStack/Wan2.2-T2V-A14B-GGUF/resolve/73eafba53a1a8f29254e4c77f92e74ea27d7cd6f/LowNoise/Wan2.2-T2V-A14B-LowNoise-Q4_0.gguf", "dit.gguf", 8_556_458_496L),
            RemoteFile(HF + "QuantStack/Wan2.2-T2V-A14B-GGUF/resolve/73eafba53a1a8f29254e4c77f92e74ea27d7cd6f/HighNoise/Wan2.2-T2V-A14B-HighNoise-Q4_0.gguf", WAN_HIGH_DIT, 8_556_458_496L),
            RemoteFile(HF + "AbrahamPJ/nightmare-wan22-a14b-lightning/resolve/main/wan22_t2v_a14b_lightning_high_fp16.safetensors", WAN_HIGH_LORA, 613_558_320L),
            RemoteFile(HF + "AbrahamPJ/nightmare-wan22-a14b-lightning/resolve/main/wan22_t2v_a14b_lightning_low_fp16.safetensors", WAN_LOW_LORA, 613_558_320L),
            RemoteFile(HF + "city96/umt5-xxl-encoder-gguf/resolve/b535255bee98c2b0a59ea7c0ae2dcd0c6657b3b7/umt5-xxl-encoder-Q4_K_M.gguf", "umt5.gguf", 3_655_145_312L),
            RemoteFile("https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/taehv/taew2_1.safetensors", "tae.safetensors", 22_642_902L, fallbackUrl = "https://raw.githubusercontent.com/madebyollin/taehv/fa579a9a726b0a55951998d73e309bfdf0abd342/safetensors/taew2_1.safetensors"),
        ),
    )

    /**
     * ⭐⭐ **Wan 2.2 I2V A14B, 4-step distilled** (Wan-AI, lightx2v's Wan2.2-Distill-Models; jayn7's Q4_0 GGUFs): a
     * picture into a clip on the big Wan. lightx2v trained the 4 steps INTO both experts (no Lightning LoRA, so no
     * run-time LoRA cost); `high_noise_1030` (2025-10-30) and `low_noise`, the newest with a Q4_0 (the 2026-04 pair
     * is Q4_K only, which the NPU does not run). Same schedule, fps and decoder as [WAN22_A14B], MoE boundary 0.9.
     * ⚠ The start picture is encoded through TAEHV in time chunks (`BackendProcess.wanA14Env`): whole, 480x832 x33
     * asked 6 GB. Measured on the S25 (sd-cli): 480x832 2 s in 538 s. `docs/VIDEO-GGML.md` §8.
     */
    val WAN22_A14B_I2V: ModelSpec = dit(
        "wan22_i2v_a14b", "Wan 2.2 14B", Family.WAN, WAN, steps = 4,
        prompt = "",
        ownDitParts = true,
        partsFrom = "wan22_ti2v_turbo",
        minArch = DIT_GGML_MIN_ARCH,  // ⭐ 8 Gen 3 (v75) since 2026-10-26, up to 832x480 there (`WanVideoNode.A14B_LOW_ARCH`)
        minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
        files = listOf(
            RemoteFile("https://huggingface.co/jayn7/WAN2.2-I2V_A14B-DISTILL-LIGHTX2V-4STEP-GGUF/resolve/338fb8eedd8f485c9188cf1b1de541721fc81d66/low_noise/wan2.2_i2v_A14b_low_noise_lightx2v_4step-Q4_0.gguf", "dit.gguf", 8_567_937_664L),
            RemoteFile("https://huggingface.co/jayn7/WAN2.2-I2V_A14B-DISTILL-LIGHTX2V-4STEP-GGUF/resolve/338fb8eedd8f485c9188cf1b1de541721fc81d66/high_noise_1030/wan2.2_i2v_A14b_high_noise_lightx2v_4step_1030-Q4_0.gguf", WAN_HIGH_DIT, 8_567_937_664L),
            RemoteFile(HF + "city96/umt5-xxl-encoder-gguf/resolve/b535255bee98c2b0a59ea7c0ae2dcd0c6657b3b7/umt5-xxl-encoder-Q4_K_M.gguf", "umt5.gguf", 3_655_145_312L),
            RemoteFile("https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/taehv/taew2_1.safetensors", "tae.safetensors", 22_642_902L, fallbackUrl = "https://raw.githubusercontent.com/madebyollin/taehv/fa579a9a726b0a55951998d73e309bfdf0abd342/safetensors/taew2_1.safetensors"),
        ),
    )

    /** ⭐ The NSFW 1.3B's speed LoRA, in its own folder (applied on every clip by `npu.WanVideoNode`). */
    const val CAUSVID_LORA = "causvid_lora.safetensors"

    /**
     * ⭐⭐ **NSFW Wan 1.3B** (NSFW-API's NSFW_Wan_1.3b, `exp_e14`, their recommended checkpoint): a Wan 2.1 T2V 1.3B
     * fine-tune, text to video only, trained by a community member, so [ModelSpec.community] (the user, 2026-10-29).
     * Nothing re-hosted: their BF16 file is converted to Q8_0 on the phone ([WanGguf]). Kijai's CausVid 1.3B LoRA
     * ([CAUSVID_LORA]) gives it 6 steps at cfg 1; Wan 2.1's latent space, so TAEHV's `taew2_1` and 16 fps, as the 14B.
     * Its umT5 is Wan 2.2 Turbo's when Turbo is installed ([ModelSpec.partsFrom]). ⚠ Wan 2.1's 8x VAE: four times the
     * 5B's tokens a frame, so slower than Turbo a second of clip (`docs/ROADMAP.md`, the stock 1.3B measured).
     */
    val WAN21_NSFW13: ModelSpec = dit(
        "wan21_nsfw_1_3b", "NSFW Wan 1.3B", Family.WAN, WAN, steps = 6,
        prompt = "",
        ownDitParts = true,
        partsFrom = "wan22_ti2v_turbo",
        minArch = DIT_MIN_ARCH,
        files = listOf(
            RemoteFile(
                HF + "NSFW-API/NSFW_Wan_1.3b/resolve/4d8db25317335b4a0cfbefad9877b893f08dbc67/wan_1.3B_exp_e14.safetensors",
                "dit.gguf", WanGguf.NSFW13_BYTES,
                sourceBytes = 2_838_077_328L, convert = WanGguf.converter,
            ),
            RemoteFile(HF + "Kijai/WanVideo_comfy/resolve/8260d429d19fd7a72304cad059160b95d843913f/Wan21_CausVid_bidirect2_T2V_1_3B_lora_rank32.safetensors", CAUSVID_LORA, 91_233_416L),
            RemoteFile(HF + "city96/umt5-xxl-encoder-gguf/resolve/b535255bee98c2b0a59ea7c0ae2dcd0c6657b3b7/umt5-xxl-encoder-Q4_K_M.gguf", "umt5.gguf", 3_655_145_312L),
            RemoteFile("https://huggingface.co/AbrahamPJ/nightmare-dit-engine/resolve/main/taehv/taew2_1.safetensors", "tae.safetensors", 22_642_902L, fallbackUrl = "https://raw.githubusercontent.com/madebyollin/taehv/fa579a9a726b0a55951998d73e309bfdf0abd342/safetensors/taew2_1.safetensors"),
        ),
    ).copy(community = true, mature = true)

    /** ⭐ MiniMax-H3's backend `--type` (backend 050): `/video` with a soundtrack beside the frames. */
    const val H3 = "h3"

    /**
     * ⭐⭐ **MiniMax H3** (MiniMax, MiniMax H3 Community License; `NOTICE`), as MiniMax's own weights with lightx2v's 4-step
     * turbo LoRA v1.3 merged in ([H3_TURBO_DIT]), or, where it was installed before that, FastVideo's FastH3 4-step Preview v1
     * Dense ([H3_FAST_DIT]): a stand-in that goes on working ([ModelSpec.missing]) and is offered the newer file ([ModelSpec.updateBytes]).
     * A video WITH SOUND (speech, effects, music) from text, one DiT over video and stereo audio tokens
     * (`docs/MINIMAX-H3.md`). Our Q4_0 of either (the NPU runs Q4_0), Gestura's Q8_0 video VAE,
     * Comfy's fp32 audio VAE, and Qwen3-VL-4B as the text encoder through NicoLab28's ClipProj v3.1 (MIT) in place of
     * H3's own 32B (the user's call, 2026-10-29: 2.4 GB against 13 GB, the same scene). The 4B is Krea 2's when Krea 2
     * is installed ([ModelSpec.partsFrom]). 4 steps, euler, CFG 1, 24 fps on a 17k+5 frame grid ([npu.H3Node]).
     * ⚠ [ModelSpec.licence]: the person accepts its territory and output terms before the download.
     * ⭐ v79 and v75 (8 Gen 3: the S25 forced to v75 at 2.75 GiB, `docs/MINIMAX-H3.md` §5d). 12 GB class: one block
     * streams at 4.5 GiB and the 1152x640 clip left 1.69 GB free on the S25.
     */
    val MINIMAX_H3: ModelSpec = dit(
        "minimax_h3_fast", "MiniMax H3", Family.WAN, H3, steps = 4,
        prompt = "",
        ownDitParts = true,
        partsFrom = "krea2_turbo",
        minArch = DIT_GGML_MIN_ARCH,
        minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
        files = listOf(H3_TURBO_DIT) + H3_PARTS,
        // ⚠ The turbo file first: what a new download takes, and what an installed FastH3 is offered.
        builds = listOf(listOf(H3_TURBO_DIT) + H3_PARTS, listOf(H3_FAST_DIT) + H3_PARTS).map { f ->
            Build(TIER_DIT, "", f.sumOf { it.bytes }, DIT_GGML_MIN_ARCH, ditVtcmFloor(DIT_GGML_MIN_ARCH), minRamBytes = Prefs.RAM_12GB_CLASS_BYTES, files = f)
        },
    ).copy(
        offersUpdate = true,
        licence = ModelLicence(R.string.licence_h3_title, R.string.licence_h3_terms, "https://huggingface.co/MiniMaxAI/MiniMax-H3/blob/main/LICENSE"),
    )

    /** ⭐ MiniMax H3's DiT: the base with lightx2v's 4-step LoRA v1.3 merged, Q4_0. ⚠ It needs [H3_TURBO_SHIFT] sent with every clip. */
    private val H3_TURBO_DIT: RemoteFile get() = RemoteFile(
        HF + "AbrahamPJ/minimax-h3-turbo-q4_0-gguf/resolve/main/h3_turbo_4step_v13_q4_0.gguf", "dit.gguf", H3_TURBO_DIT_BYTES,
        sha256 = "43b79aea0b24087b420ff2def959d723334bc9edf05a3c27d532a572c62c2571",
    )
    internal const val H3_TURBO_DIT_BYTES = 11_564_176_320L

    /** ⭐ …and FastH3's, offered until the turbo file: its time table holds the steps of the engine's own shift 12 only. */
    private val H3_FAST_DIT: RemoteFile get() = RemoteFile(
        HF + "AbrahamPJ/fasth3-dense-v1-q4_0-gguf/resolve/main/fasth3_dense_v1_euler4_q4_0.gguf", "dit.gguf", 11_583_540_608L,
    )

    /** ⭐ The turbo LoRA's video shift. The sound's is 3 in the engine for every H3. */
    private const val H3_TURBO_SHIFT = 6.0

    /**
     * ⚠⚠ The video shift [spec]'s clips need sent, by the FILE in [dir] and never by the model: the other shift makes a wrong
     * picture and no error. ⚠ The exact size: a person's own GGUF and FastH3 keep the engine's. ⭐ H3 Reference goes by the LoRA a launch
     * sends ([ModelSpec.ownLoraFile]): 6 with v1.0, the engine's with v0.1.
     */
    fun videoShift(spec: ModelSpec, dir: File): Double? =
        H3_TURBO_SHIFT.takeIf { isH3Turbo(spec, dir) || (spec.id == MINIMAX_H3_REF.id && spec.ownLoraFile(dir)?.name == H3_REF_LORA) }

    /** ⭐ [dir] holds H3's turbo file, by its exact size: [videoShift]'s rule. */
    fun isH3Turbo(spec: ModelSpec?, dir: File): Boolean =
        spec?.id == MINIMAX_H3.id && File(dir, CustomModels.DIT_GGUF).length() == H3_TURBO_DIT_BYTES

    /** ⭐ An H3 whose fused blocks a phone has run ([BackendProcess.h3FusedEnv]): the turbo file, and H3 Image's own. ⚠ Not an import. */
    fun h3FusedRan(spec: ModelSpec?, dir: File): Boolean = isH3Turbo(spec, dir) || spec?.id == "minimax_h3_image"

    /** ⭐ H3's files beside its DiT, the same for both. */
    private val H3_PARTS: List<RemoteFile> get() = listOf(
        RemoteFile(HF + "ZawShiShawn/Gestura-MiniMax-H3-VAE-GGUF/resolve/ccf393e652b3e9abe649bd3a173a175a7341cc15/split/vae/minimax_h3_video_vae_Q8_0.gguf", "vae.gguf", 2_936_962_688L),
        RemoteFile(HF + "Comfy-Org/MiniMax-H3/resolve/7361244d1a5a44bb6d1b3e72b9b2fe3d7bba968e/vae/minimax_h3_audio_vae_fp32.safetensors", "audio_vae.safetensors", 605_254_808L),
        RemoteFile(HF + "NicoLab28/ClipProj-MiniMax-H3/resolve/2ebdbcdc27a29a9607efdb221a9afcb9a0cdd808/mmh3-4b-ClipProj-v3.1.safetensors", H3_CLIPPROJ, 26_256_128L),
        RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/Qwen_Qwen3-VL-4B-Instruct-Q4_0.gguf", "llm.gguf", 2_375_774_112L),
    )

    /** ⭐ ClipProj's file in an H3 package: FastH3's backend reads it by name, H3 Image's launch passes its path. */
    const val H3_CLIPPROJ = "clipproj.safetensors"

    /** ⭐ H3 Reference's own LoRA ([ModelSpec.ownLora]): lightx2v's 4-step turbo v1.0 for the Ref2VA DiT. ⚠ It needs [H3_TURBO_SHIFT] ([videoShift]). */
    const val H3_REF_LORA = "ref2v_turbo4_v10.safetensors"

    /** ⭐ …and v0.1, which runs on the engine's own shift: where it is installed it goes on until Update. ⚠ Both files are of ONE size: only the name tells them apart. */
    const val H3_REF_LORA_OLD = "ref2v_turbo4.safetensors"
    private const val H3_REF_LORA_BYTES = 1_956_193_000L

    /** The old LoRA in [dir] goes once the build that replaces it is whole ([whole]). True = it was deleted. ⚠ Only at the exact size. */
    internal fun reclaimOldH3RefLora(dir: File, whole: Boolean): Boolean =
        whole && File(dir, H3_REF_LORA_OLD).let { it.length() == H3_REF_LORA_BYTES && it.delete() }

    /** Everything of H3 Reference but its LoRA. */
    private val H3_REF_REST: List<RemoteFile> get() = listOf(
        RemoteFile(HF + "AbrahamPJ/minimax-h3-ref2va-pruned-q4_0-gguf/resolve/main/h3_ref2va_pruned_q4_0.gguf", "dit.gguf", H3_REF_DIT_BYTES),
        RemoteFile(HF + "bartowski/Qwen_Qwen3-VL-4B-Instruct-GGUF/resolve/30cab06d3c6ade289ddc97a9d7c75c2b847ff32a/mmproj-Qwen_Qwen3-VL-4B-Instruct-f16.gguf", "llm_vision.gguf", 836_180_256L),
        // ⭐ FastH3's parts, all but its DiT: borrowed when FastH3 holds them ([ModelSpec.borrows]), as Fun Control lists
        // Wan's, so H3 Reference on its own installs whole instead of failing at launch (GitHub #93).
    ) + MINIMAX_H3.files.filter { it.name != "dit.gguf" }

    private val H3_REF_FILES: List<RemoteFile> get() = listOf(
        RemoteFile(
            HF + "lightx2v/Minimax-h3-Turbo/resolve/ff0edf44b7a96e1b1b4a0c84287dfe9f6a7d133e/minimax_h3_ref2v_turbo_4step_v1.0_768p_comfyui_bf16.safetensors", H3_REF_LORA, H3_REF_LORA_BYTES,
            sha256 = "b4da466e43588004097dfbcde245ccc439c34a26bc997cb76a0b53a1d549ea0d",
        ),
    ) + H3_REF_REST

    private val H3_REF_FILES_OLD: List<RemoteFile> get() = listOf(
        RemoteFile(HF + "Comfy-Org/MiniMax-H3/resolve/7361244d1a5a44bb6d1b3e72b9b2fe3d7bba968e/loras/minimax_h3_ref2v_turbo_4step_v0.1_comfyui_bf16.safetensors", H3_REF_LORA_OLD, H3_REF_LORA_BYTES),
    ) + H3_REF_REST

    /**
     * ⭐⭐ **MiniMax H3 Reference** (GitHub #82): H3's Ref2VA weights, a clip that keeps a PICTURE's subject in a new
     * scene, with sound. Abiray's pruned Ref2VA Q4_K_M requantized to the NPU's Q4_0 (ours, on AbrahamPJ's Hugging Face,
     * as FastH3's is), run at 4 steps by lightx2v's ref2v turbo LoRA ([H3_REF_LORA]). Everything else is FastH3's
     * ([ModelSpec.partsFrom], backend 055): the encoder, both VAEs, ClipProj; plus bartowski's Qwen3-VL-4B vision tower,
     * which reads the picture as Picture 1 (sd.cpp's H3 conditioner). Chosen by [npu.H3Node] when a reference is wired.
     */
    val MINIMAX_H3_REF: ModelSpec = dit(
        "minimax_h3_ref", "MiniMax H3 Reference", Family.WAN, H3, steps = 4,
        prompt = "",
        ownDitParts = true,
        partsFrom = "minimax_h3_fast",
        ownLora = H3_REF_LORA,
        ownLoraOlder = H3_REF_LORA_OLD,
        minArch = DIT_GGML_MIN_ARCH,
        minRamBytes = Prefs.RAM_12GB_CLASS_BYTES,
        files = H3_REF_FILES,
        // ⚠ The newer LoRA first, as [MINIMAX_H3]'s two files.
        builds = listOf(H3_REF_FILES, H3_REF_FILES_OLD).map { f ->
            Build(TIER_DIT, "", f.sumOf { it.bytes }, DIT_GGML_MIN_ARCH, ditVtcmFloor(DIT_GGML_MIN_ARCH), minRamBytes = Prefs.RAM_12GB_CLASS_BYTES, files = f)
        },
    ).copy(
        offersUpdate = true,
        partsChain = true,
        licence = ModelLicence(R.string.licence_h3_title, R.string.licence_h3_terms, "https://huggingface.co/MiniMaxAI/MiniMax-H3/blob/main/LICENSE"),
    )

    /** ⚠ Our Q4_0 of the Ref2VA DiT, read off the converted file. */
    private const val H3_REF_DIT_BYTES = 11_564_180_576L

    /** ⚠ Our Q4_0 of MiniMax H3 Image's DiT (`../LocalDream/h3img/h3imgq4.py`): 208 Q4_0 linears, the rest F32. */
    private const val H3_IMAGE_DIT_BYTES = 11_573_102_144L

    /** ⚠ The video models: found by [byId], never listed as checkpoints. */
    // ⚠ Not [WAN22_A14B]: one 14B download, its image to video experts; text to video on the 14B makes the first
    // frame with a picture model (`canvas.T2V14`, the user's call 2026-10-25: two 17 GB downloads was too much).
    val video: List<ModelSpec> = listOf(WAN22, WAN22_FUN, WAN22_A14B_I2V, WAN21_NSFW13, MINIMAX_H3, MINIMAX_H3_REF)

    fun installed(context: Context): List<ModelSpec> = all.filter { it.installed(context) }

    /**
     * ⭐⭐ The backend `--type` a model needs -- **the one function both the
     * launch and every `contextKey()` read**.
     *
     * ⚠⚠ That is the whole point of it existing. `--type` was a literal in two
     * places (`BackendProcess` and three node types), and two literals that must
     * agree are two literals that eventually will not: a node keyed `sd15npu`
     * against a process launched `sdxl` does not fail, it renders at the wrong
     * size in silence.
     *
     * ⚠ An id that is not in the catalogue falls back to the SD 1.5 default
     * rather than throwing. A model directory pushed by hand over adb is a real
     * developer path and has no catalogue entry, and that is exactly what this
     * returned before the field existed -- so the fallback is today's behaviour,
     * not a new guess. It stops being harmless when a second family ships, at
     * which point an unknown id has no honest answer; the `model` param is
     * locked, so by then only a hand-edited workflow file can produce one.
     */
    fun backendTypeOf(modelId: String): String =
        byId(modelId)?.backendType ?: SD15_NPU

    /** The size a new node on [modelId] is built at. ⚠ Same fallback as [backendTypeOf]. */
    fun resolutionOf(modelId: String): Res = byId(modelId)?.native ?: SD15_NPU_RES
}

/**
 * Which model the app is currently set to use.
 *
 * ⚠⚠ ONE source of truth, read by BOTH the backend launch and the `model`
 * widget default. They cannot be allowed to disagree: the backend is launched
 * with `--model_dir <id>` while a node's `model` param only feeds the context
 * key, so a graph naming a different checkpoint from the running server does
 * not fail — it renders, silently, with the server's model. A picture that
 * looks almost right, from a mismatch nothing reports.
 *
 * ⚠ A process-global rather than a parameter because [NODE_TYPES] is a static
 * registry built without a `Context`. It is loaded once in [MainActivity].
 */
object SelectedModel {

    private const val PREFS = "nightmare"
    private const val KEY = "model"
    private const val KEY_RES = "resolution"

    @Volatile
    var id: String = V1_MODEL
        private set

    /**
     * ⭐⭐ The resolution every backend node on a new graph is sized to — the
     * `width`/`height` thirds of the [ContextKey], chosen graph-wide rather
     * than per node.
     *
     * ⚠⚠ **Graph-wide on purpose.** §5.2 pins ONE context key per graph, and
     * `--patch` binds at backend launch exactly as `--type` and `--model_dir`
     * do. A per-node size widget would make the executor's "needs 2 backend
     * contexts" refusal a normal-path experience for something the user chose
     * deliberately; picking it beside the model instead means [contextKeyRetarget]
     * rewrites every node at once and the graph still names one key. The pin is
     * untouched.
     *
     * ⚠ Stored per MODEL, not globally: 768x512 is meaningful on SD 1.5 and
     * impossible on SDXL, so one shared value would follow the user across a
     * family switch into a size that model cannot serve.
     */
    @Volatile
    var res: Res = ModelCatalog.SD15_NPU_RES
        private set

    /**
     * ⭐ The sizes the selected model can serve, **cached**.
     *
     * ⚠⚠ Cached because [ModelSpec.availableResolutions] reads the disk and the
     * places that need this list have no [Context]: the size chips are built
     * from a `NodeType.widgets` getter and drawn by a composable that must stay
     * a function of its arguments so the goldens can render it. Reading
     * `listFiles()` from either would be a disk hit inside a recomposition.
     *
     * ⚠ Refreshed wherever the answer can change — [load], [set], and after an
     * install or a delete ([refresh]). A stale list offers a size whose patch is
     * gone, and `BackendProcess.start` then refuses the launch by name, which is
     * the right failure but a late one.
     */
    @Volatile
    var resolutions: List<Res> = listOf(ModelCatalog.SD15_NPU_RES)
        private set

    /** ⚠ Call after anything that adds or removes files in a model directory. */
    fun refresh(context: Context) {
        perModel.clear()
        resolutions = spec.availableResolutions(context)
        ModelFeatures.refreshInstalled(context)
    }

    private val perModel = java.util.concurrent.ConcurrentHashMap<String, List<Res>>()

    /**
     * ⭐⭐ The sizes ANY model can serve, cached the same way as [resolutions].
     *
     * ⚠⚠ A sampler's size chips must come from ITS model, not from this
     * selection. Since the model became a per-node choice (`ARCHITECTURE.md`
     * §4) the two differ routinely, and reading [resolutions] showed an SD 1.5
     * node the one size SDXL has — so no size chooser at all (2026-09-17).
     * ⚠ Cleared by [refresh], which every install and delete already calls.
     */
    fun resolutionsOf(context: Context, spec: ModelSpec): List<Res> =
        perModel.getOrPut(spec.id) { spec.availableResolutions(context) }

    /**
     * The catalogue entry in use -- family, native resolution and `--type`.
     *
     * ⚠ Never null: [load] and [set] both refuse an id [ModelCatalog] does not
     * know, so the fallback here is unreachable and exists only so callers do
     * not each invent their own.
     */
    val spec: ModelSpec
        get() = ModelCatalog.byId(id) ?: ModelCatalog.byId(V1_MODEL)!!

    /**
     * ⚠ Falls back to [V1_MODEL] when the stored id names a model that is gone.
     *
     * ⚠⚠ **[CustomModels.scan] must have run first.** This drops a stored id
     * the catalogue cannot see, and an imported model is only in the catalogue
     * after a scan — so loading first would silently reset a user whose
     * selected checkpoint is a custom one back to [V1_MODEL] on every launch,
     * and the graph-authoritative restore would then relaunch the backend to
     * "correct" it. The scan is therefore unconditional and comes first in
     * [MainActivity] and [OpService]; it is cheap (one stat per directory).
     */
    fun load(context: Context) {
        CustomModels.scan(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stored = prefs.getString(KEY, null)
        id = stored?.takeIf { ModelCatalog.byId(it) != null } ?: V1_MODEL
        res = readRes(context, prefs.getString(resKey(id), null))
        refresh(context)
    }

    fun set(context: Context, newId: String) {
        require(ModelCatalog.byId(newId) != null) { "unknown model \"$newId\"" }
        id = newId
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY, newId).apply()
        // ⚠⚠ The resolution MUST be re-resolved here and not carried over. The
        // previous model's size may be one this one cannot serve at all -- every
        // SDXL size but 1024² , or a patch this checkpoint's archive did not
        // ship -- and a stale value would reach `--patch` as a file that is not
        // there. Re-reading per model is what makes [setRes] safe to be dumb.
        res = readRes(context, prefs.getString(resKey(newId), null))
        refresh(context)
    }

    /**
     * ⚠ Refuses a size the model cannot serve, rather than storing it and
     * failing at launch. The caller has [ModelSpec.availableResolutions] and
     * this is the backstop for a stored value that has gone stale -- a model
     * re-downloaded from a build with fewer patches, say.
     */
    fun setRes(context: Context, newRes: Res) {
        require(spec.serves(context, newRes)) {
            "\"${spec.label}\" cannot render $newRes. It serves ${spec.sizesServedText(context)}"
        }
        res = newRes
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(resKey(id), "${newRes.width}x${newRes.height}").apply()
    }

    private fun resKey(modelId: String) = "$KEY_RES.$modelId"

    /**
     * ⚠ Falls back to the model's native size whenever the stored string is
     * absent, malformed, or names a resolution this install can no longer
     * serve. All three are the same answer and none is an error.
     */
    private fun readRes(context: Context, stored: String?): Res {
        // ⚠ [ModelSpec.bornAt], not `native`: a model with no stored size
        // starts where its entry says (Klein 9B at 768²).
        val native = spec.bornAt
        val parts = stored?.split("x") ?: return native
        val w = parts.getOrNull(0)?.toIntOrNull() ?: return native
        val h = parts.getOrNull(1)?.toIntOrNull() ?: return native
        val want = Res(w, h)
        return if (spec.serves(context, want)) want else native
    }
}
