package com.abrah.nightmare

import android.content.Context
import java.io.File

// A model as the app knows it: its files, builds, family, resolutions, licence, and ModelSpec's own rules
// (what is installed, lent, launched). Split out of ModelCatalog.kt along top-level declarations (1.6.352,
// CLAUDE.md: a file past ~2,000 lines); the catalogue itself stays there.

/**
 * ⭐ One file of a plain-file model package: where it is published, what the
 * backend expects it to be called, and its exact served size — THE integrity
 * check, exactly as a zip's byte count is ([ModelInstaller.fetch]).
 */
data class RemoteFile(
    val url: String,
    val name: String,
    val bytes: Long,
    /**
     * ⭐ Set when [name] is MADE on the phone from what [url] serves (Anima's
     * official BF16 DiT → Q8_0 GGUF, [AnimaGguf]): the download is
     * [sourceBytes] long, fetched beside the output, converted, size-checked
     * against [bytes] and deleted. [bytes] stays the installed file's size, so
     * every "is it installed" check is unchanged.
     */
    val sourceBytes: Long = 0L,
    val convert: Converter? = null,
    /**
     * ⭐ Tried when [url] fails (not on a cancel): TAEHV is on our Hugging Face repo FIRST (reachable through the
     * mirror from China, GitHub #194) and on madebyollin's GitHub as the fallback. Same bytes, same [bytes] check.
     */
    val fallbackUrl: String? = null,
    /** ⭐ The file's sha256, for our own uploads and a file pinned to one commit: checked once, after its download ([ModelInstaller]). Null = the size alone. */
    val sha256: String? = null,
    /** What the conversion leaves on the disk, where that is not [bytes]: [GpuSteps] writes a second file, and the first is mostly holes. */
    val madeBytes: Long = bytes,
    /** ⭐ The file whose download [convert] reads: another's where two are made of one ([GpuSteps.both]). */
    val source: String = name,
)

/** ⭐ Whether an earlier file of this list brings [f]'s [RemoteFile.source]. ⚠ Not one that is in [dir] already: that brings nothing. */
internal fun List<RemoteFile>.sharesDownload(f: RemoteFile, dir: java.io.File): Boolean =
    f.convert != null && takeWhile { it !== f }.any { it.convert != null && it.source == f.source && java.io.File(dir, it.name).length() != it.bytes }

/**
 * ⭐ Turns a downloaded source file into the file the backend loads ([RemoteFile.convert]).
 * Returns the bytes written to [dst], counted on the open file after a sync: ⚠ `File.length()` read
 * right after the write said 0 for a 2.28 GB file on Android 17 (two S25s, 2026-10-16).
 */
fun interface Converter {
    fun run(src: java.io.File, dst: java.io.File, onProgress: (done: Long, total: Long) -> Unit, isCancelled: () -> Boolean): Long
}

/**
 * ⭐ What a checkpoint IS, as opposed to which files it ships.
 *
 * ⚠ The family decides the **node vocabulary** and the native resolution, and
 * nothing else (`docs/MODELS.md` §2). Two checkpoints of the same family are
 * interchangeable in a graph; two families are not, because `sd.sample` on an
 * SDXL model is a different `--type` and therefore a different [ContextKey].
 */
enum class Family(
    val label: String,
    /**
     * ⭐⭐⭐ **A general-purpose starter prompt for the whole family**, and the
     * fallback for any checkpoint that carries none of its own.
     *
     * ⚠⚠ **No SUBJECT in it.** Every per-model prompt in this file names one
     * — "a cat on grass", "1girl, solo, cute, white hair" — because upstream
     * wrote them as demos of a checkpoint's style. That is right for a
     * checkpoint we know and wrong as a default: a person who came to draw
     * something has to delete a cat before they can start. These are quality
     * tags only, so the box is finished by typing what you want.
     *
     * ⚠ It does NOT replace [ModelSpec.prompt] — a checkpoint's own text is
     * still what that checkpoint opens on ([ModelSpec.starterPrompt]), and the
     * upstream-verbatim rule above is untouched. This fills the two gaps that
     * rule leaves: an IMPORTED model, whose prompt is empty by design, and the
     * user asking for a neutral starting point. The user's ask, 2026-09-15.
     */
    val prompt: String,
    val negative: String,
    /** ⚠ For ids — a new node is `sdxl_inpaint`, never `SDXL Inpaint` with a space. */
    val slug: String,
    /**
     * ⭐⭐ Rendered WHOLE by `libdit_engine.so` (upstream local-dream 3.0): one
     * `/generate` call, prompt and optional picture in, picture out. No
     * conditioning or latent handles exist for it, no patches, no inpaint, and
     * its size is a request field rather than a launch one.
     */
    val dit: Boolean = false,
    /**
     * ⭐ A NATIVE EDIT model: the engine takes the base picture as a clean
     * reference latent (`PipelineDit::isNativeEditModel`), so it has a
     * `reference` port, "Image edit" as its job, denoise born at 1.0 and green
     * padding. The ONE place that says which families those are — FLUX.2
     * Klein, and Qwen Image 2.1 since upstream 440899f.
     */
    val edit: Boolean = false,
) {
    SD15("SD 1.5", GP_SD15, GP_SD15_NEG, "sd15"),
    /**
     * ⭐⭐ **SD 1.5 Swap** — the user's name, 2026-09-29. An SD 1.5 checkpoint
     * converted by npuforge into the TEMPLATE UNet whose LoRA and ControlNet
     * residuals are graph inputs, so both change per render with no conversion
     * (`backend-patches/015`, `../npuforge/docs/SD15-LORA-CN-TEMPLATE.md`).
     *
     * ⚠⚠ Its own family, not a flag on [SD15]: a PORT is per node type, and
     * the `control` port exists only here — the FLUX.2 `reference` precedent.
     * Same launch type ([ModelCatalog.SD15_NPU]) and prompts as SD 1.5; 512²
     * only (the template ships no resolution patches). Recognised by
     * [TemplateLora.TARGETS_FILE] beside the UNet ([CustomModels]).
     */
    SD15_SWAP("SD 1.5 Swap", GP_SD15, GP_SD15_NEG, "sd15swap"),
    SDXL("SDXL", GP_SDXL, GP_SDXL_NEG, "sdxl"),
    /**
     * ⭐⭐ **SDXL Swap** — an SDXL checkpoint converted by npuforge (1.0.10+) into
     * the SDXL Swap TEMPLATE UNet (`../npuforge/docs/SDXL-SWAP-TEMPLATE.md`): its
     * LoRA (700 rank-64 targets), ControlNet residuals and IP-Adapter K/V are
     * graph inputs. **This app feeds the LoRA** (`backend-patches/018` binds them
     * by name on the 231-masked SDXL path); ControlNet and IP-Adapter inputs stay
     * zero — the identity — until their SDXL models exist on the phone.
     * Same launch type, prompts and 1024² as [SDXL]; its own family for the
     * [SD15_SWAP] reason (the LoRA widget is per node type). Recognised by
     * [TemplateLora.TARGETS_FILE] beside an SDXL UNet ([CustomModels]).
     */
    SDXL_SWAP("SDXL Swap", GP_SDXL, GP_SDXL_NEG, "sdxlswap"),
    ANIMA("Anima", GP_ANIMA, GP_ANIMA_NEG, "anima"),
    FLUX2("FLUX.2", GP_DIT, GP_DIT_NEG, "flux2", dit = true, edit = true),
    ZIMAGE("Z-Image", GP_DIT, GP_DIT_NEG, "zimage", dit = true),
    QWEN21("Qwen Image", GP_DIT, GP_DIT_NEG, "qwen21", dit = true, edit = true),
    /**
     * ⚠ Text to image ONLY, although the engine can edit with it: the fork's
     * own README shows its edits failing (the user's call, 2026-09-28).
     */
    KREA2("Krea 2", GP_DIT, GP_DIT_NEG, "krea2", dit = true),
    /**
     * ⭐⭐ **Anima on the DiT engine** (`docs/ANIMA-GGML.md`): the same model as
     * [ANIMA], rendered whole by `libdit_engine.so` instead of QNN context
     * binaries — so any size, any Anima `.safetensors`, and faster (56 s vs 82 s
     * at 1024², 10 steps). Its own family because the node vocabulary is the
     * DiT one ([dit]), not [ANIMA]'s latent-handle samplers. Anima's own tag
     * prompts, not the DiT sentences: the text encoder is the same Qwen3-0.6B.
     */
    ANIMA_DIT("Anima DiT", GP_ANIMA, GP_ANIMA_NEG, "animadit", dit = true),
    /**
     * ⭐⭐ **MOSS-Image** (OpenMOSS, Apache 2.0) on the DiT engine (`docs/MOSS.md`, engine `dit/028`): a 5B DiT,
     * Qwen3.5 9B as its text encoder, the FLUX.2 VAE, and lodestones' 8-step DMD LoRA applied on EVERY render
     * ([ModelSpec.ownLora]). Text to image and inpaint ([SdSampler.MOSS_INPAINT]).
     */
    MOSS("MOSS-Image", GP_DIT, GP_DIT_NEG, "moss", dit = true),
    /**
     * ⭐⭐ **Ideogram 4** (Ideogram, non-commercial) on the DiT engine (`docs/ROADMAP.md` "Models past Wan 5B", engine
     * `dit/029`): a 9.3B single-stream DiT, Qwen3-VL-8B as its text encoder, the FLUX.2 VAE, and ostris' TurboTime LoRA
     * applied on EVERY render ([ModelSpec.ownLora]): 8 steps, no CFG, no unconditional model. ⚠ Text to image only.
     */
    IDEOGRAM("Ideogram 4", GP_DIT, GP_DIT_NEG, "ideogram", dit = true),
    /**
     * ⭐ **Ideogram 4.6** (engine `dit/316`, `docs/IDEOGRAM.md` §7): Ideogram 4's transformer, encoder and VAE, and an editor: its pictures go in
     * as references, in their own shape. Its own family because [edit] belongs to a family, and Ideogram 4 reads no picture.
     */
    IDEOGRAM46("Ideogram 4.6", GP_DIT, GP_DIT_NEG, "ideogram46", dit = true, edit = true),
    /**
     * ⭐ **Krea 2 Edit and Krea 2 Identity Edit** (GitHub #240, engine `dit/324`): Krea 2 Turbo's own files, a vision file and one edit LoRA on every
     * render ([ModelSpec.ownLora]). Its own family because [edit] belongs to a family: Krea 2's picture is a start picture, this one's a reference.
     * ⚠ One picture ([SdSampler.onePicture]): two were never tried.
     */
    KREA2_EDIT("Krea 2 Edit", GP_DIT, GP_DIT_NEG, "krea2edit", dit = true, edit = true),
    /**
     * ⭐⭐ **FLUX.3 Image Klein** (Black Forest Labs) on the DiT engine (`docs/DIT.md` §FLUX.3, engine `dit/042`, a
     * backport of upstream sd.cpp's #2143): a new 3072-wide DiT with per-mode early blocks, Krea 2's Qwen3-VL-4B text
     * encoder and the FLUX.2 VAE. The distilled Klein: 16 steps, no CFG. ⭐ An editor too since 1.6.258 (GitHub #72;
     * the engine's edit matched upstream at 51 dB, `docs/FLUX3.md` §3); its own family because FLUX.2's [FLUX2] launch is
     * Klein 4B's shared parts.
     */
    FLUX3("FLUX.3", GP_DIT, GP_DIT_NEG, "flux3", dit = true, edit = true),
    /**
     * ⭐ **FLUX.1 dev** (Black Forest Labs, non-commercial, S#7926): 12B, T5 + CLIP-L on the CPU, 20 steps at CFG 1 with its
     * distilled guidance 3.5. Launched as `krea2` with T5 in the package's `llm.gguf` and CLIP-L's path in `NM_DIT_CLIP_L`
     * (`dit/092`), so neither the ABI nor the backend moved. ⚠ Text to image only: nothing else measured.
     */
    FLUX1("FLUX.1", GP_DIT, GP_DIT_NEG, "flux1", dit = true),
    /** ⭐ Bria's Fibo 2.0 Edit Turbo (GH #69, `dit/056`): an 8B editor on Z-Image's DiT, Qwen3-VL-4B with its vision. */
    FIBO2("Fibo 2.0", GP_DIT, GP_DIT_NEG, "fibo2", dit = true, edit = true),
    /**
     * ⭐ **MiniMax H3 Image** (MiniMax, MiniMax-H3-Image Community License, `docs/MINIMAX-H3.md` §7): H3's transformer run
     * without audio, six "PDD" output heads blended per step, its own 2D VAE (engine `dit/100`, sd.cpp's #2324). Launched
     * as `krea2` with FastH3's text route: Qwen3-VL-4B through ClipProj (`NM_H3_CLIPPROJ`, set by the app). ⭐ An editor
     * too (GitHub #149): its pictures go in as references, at [H3ImageEdit]'s sizes. It keeps Image to image as well.
     */
    H3IMAGE("MiniMax H3 Image", GP_DIT, GP_DIT_NEG, "h3image", dit = true, edit = true),
    /**
     * ⭐⭐ **Wan 2.2 TI2V 5B video** on the DiT engine (`docs/VIDEO-GGML.md`): a prompt, or a
     * prompt and a start picture, into a clip through `/video` (backend 028, engine ABI 106).
     * ⚠⚠ NOT a checkpoint: its one model ([ModelCatalog.WAN22]) is kept out of
     * [ModelCatalog.all], so no picture flow, picker or Models list offers it. The family
     * exists for the launch path ([dit] picks the engine, its DSP env and its checks).
     */
    WAN("Wan video", GP_DIT, GP_DIT_NEG, "wan", dit = true),
}

// ---- the general-purpose prompts --------------------------------------------

/**
 * ⚠ The DiT families read SENTENCES through a Qwen3 text encoder, not CLIP
 * tags, and both published checkpoints are distilled to cfg 1 — where a
 * negative prompt is not read at all. Upstream ships them with an empty one.
 */
private const val GP_DIT = "a detailed photo,"

/**
 * ⭐⭐ **A starting negative for the DiT families** — the user's ask,
 * 2026-09-19, replacing the empty string that stood here because upstream ships
 * one.
 *
 * ⚠⚠⚠ **It does nothing at cfg 1, and that is not a bug in it.** Both shipped
 * checkpoints are guidance-distilled and open at cfg 1.0, where
 * `stable-diffusion.cpp` skips the unconditional pass entirely — the text
 * reaches the engine through `dit_gen_params.negative_prompt` and is never
 * encoded. Raise cfg above 1 on the node and it starts being read, at roughly
 * twice the time per step. ⇒ It is here so the box is not empty and so the knob
 * works the moment it can, NOT because it changes today's default render. The
 * decision was made knowing that (the user's call, asked and answered).
 *
 * ⚠ SENTENCE-shaped, not a CLIP tag list. Qwen3 reads prose, so `GP_SD15_NEG`'s
 * comma-separated tags would be read as a sentence about commas — the same
 * reason [GP_DIT] is a phrase rather than "masterpiece, best quality".
 */
private const val GP_DIT_NEG =
    "blurry, low quality, distorted, deformed, watermark, text, oversaturated"

// ⚠ Top-level rather than inside [ModelCatalog]: [Family] is declared above it
// and an enum's constructor arguments must be compile-time constants it can see.

/**
 * ⚠ SD 1.5 reads TAGS, not sentences — this is a tag list by design, and it is
 * the shape every per-model SD 1.5 prompt in this file has.
 */
private const val GP_SD15 =
    "masterpiece, best quality, ultra-detailed, sharp focus, 8k,"

/**
 * ⚠ The union of what the per-model SD 1.5 negatives agree on, with anything
 * style-specific dropped — no "cartoon, anime" (that belongs to the
 * photographic checkpoints) and no "realistic photo" (that belongs to the anime
 * ones). A general negative that fights half the catalogue is not general.
 */
private const val GP_SD15_NEG =
    "worst quality, low quality, normal quality, lowres, blurry, out of focus, " +
        "jpeg artifacts, signature, watermark, text, error, bad anatomy, " +
        "bad hands, missing fingers, extra digit, cropped,"

/** ⚠ SDXL needs fewer quality tags than SD 1.5 — it was trained on captions. */
internal const val GP_SDXL =
    "masterpiece, best quality, highly detailed, sharp focus,"

/**
 * ⚠ The quality prefix every published Anima checkpoint's own `config.json`
 * opens with — `masterpiece, best quality, score_7` — without the demo that
 * follows it (a girl holding a sign), for the no-subject reason above.
 * ⚠⚠ Led by the rating tag `safe`: without one Anima picks its own rating, and
 * the bare prefix rendered NSFW (2026-10-13). At cfg 1 the negative is never
 * read, so the rating has to be in the POSITIVE (`docs/ANIMA-GGML.md` §6).
 */
private const val GP_ANIMA = "safe, masterpiece, best quality, score_7,"

/**
 * ⚠⚠ Unread at the published cfg of 1 — every Anima `config.json` says so in
 * its own words. It is here for a user who raises cfg, where it starts to matter.
 */
private const val GP_ANIMA_NEG =
    "worst quality, low quality, lowres, blurry, jpeg artifacts, bad anatomy, " +
        "bad hands, extra fingers, watermark, signature, text,"

/** ⚠ Upstream's own general SDXL negative, which eight of the ten already use. */
internal const val GP_SDXL_NEG =
    "lowres, bad anatomy, bad hands, text, error, missing fingers, extra digit, " +
        "fewer digits, cropped, worst quality, low quality, normal quality, " +
        "jpeg artifacts, signature, watermark, username, blurry,"

/**
 * Where a model runs.
 *
 * ⚠ This decides the **device gate** and the speed, and nothing else:
 * `sd15cpu` and `sd15npu` are the same [Family] and drive the same nodes
 * (`docs/MODELS.md` §2). It is separate from [Family] precisely so a CPU
 * fallback is a second runtime rather than a second vocabulary.
 */
enum class Runtime { NPU, CPU }

/**
 * A resolution a model's graphs were compiled for.
 *
 * ⚠⚠ Not a preference. `--patch` binds at backend launch like everything else
 * in a [ContextKey], and `sdxl`/`anima` **force 1024 inside the backend's
 * request parser whatever the client sends** -- so a graph asking for 512 on
 * one of those renders 1024 in silence. That is the reason this lives on the
 * model rather than as a `"512"` default next to the widget.
 */
data class Res(val width: Int, val height: Int) {
    override fun toString() = "${width}x$height"

    val isSquare: Boolean get() = width == height

    /** Pixels, so a list of these sorts by cost. */
    val area: Int get() = width * height

    /** width / height, for anything that has to match the output's shape. */
    val aspect: Float get() = width.toFloat() / height.toFloat()

    /**
     * ⭐ The zstd patch this resolution needs, or **null for the base 512²**
     * that `unet.bin` already is.
     *
     * ⚠ Matches what the conversion pipeline emits, and the two forms are not
     * interchangeable: `768.patch` for a square, `512x768.patch` for a
     * rectangle (`npuconvert/export.sh`). ⚠⚠ Per width AND height — handing a
     * portrait build the square patch is a graph of the wrong shape, and the
     * backend does not check.
     */
    val patchName: String?
        get() = when {
            this == ModelCatalog.SD15_NPU_RES -> null
            isSquare -> "$width.patch"
            else -> "${width}x$height.patch"
        }

    companion object {
        /** `768.patch` and `512x768.patch` respectively. */
        private val SQUARE_PATCH = Regex("""^(\d+)\.patch$""")
        private val RECT_PATCH = Regex("""^(\d+)x(\d+)\.patch$""")

        /**
         * The inverse of [toString] — `"768x512"` back to a [Res].
         *
         * ⚠ Shared by the chips and by the `res_use` harness op so a size typed
         * on a command line and one tapped on screen cannot parse differently.
         */
        fun fromLabel(s: String): Res? {
            val p = s.split("x")
            if (p.size != 2) return null
            val w = p[0].trim().toIntOrNull() ?: return null
            val h = p[1].trim().toIntOrNull() ?: return null
            return if (w > 0 && h > 0) Res(w, h) else null
        }

        /** Parses a patch filename back into a resolution, or null when it is not one. */
        fun fromPatch(name: String): Res? {
            SQUARE_PATCH.matchEntire(name)?.let { m ->
                val n = m.groupValues[1].toIntOrNull() ?: return null
                return Res(n, n)
            }
            RECT_PATCH.matchEntire(name)?.let { m ->
                val w = m.groupValues[1].toIntOrNull() ?: return null
                val h = m.groupValues[2].toIntOrNull() ?: return null
                return Res(w, h)
            }
            return null
        }
    }
}

/**
 * ⭐⭐ ONE published build of a checkpoint, and the two numbers that decide
 * whether this phone can load it.
 *
 * ⚠⚠ A checkpoint is published several ways and **only the graph config
 * differs** — same weights, same pictures. `_8gen2` is a v73 context wanting
 * 8 MB of VTCM, `_8gen1` a v69 one wanting 8 MB, `_min` a v68 one wanting 2 MB.
 * A QNN context runs **forward only**, so a v69 HTP cannot load a v73 build at
 * all: it is not slower, it fails at load after the whole download.
 *
 * ⇒ Serving the wrong tier is the difference between an app that works on one
 * phone and an app that works. `../LocalDream/docs/DEVICE-SUPPORT.md` §5.
 *
 * ⚠ [bytes] is per-tier and is **data, not arithmetic** — the tiers differ in
 * both directions and by tens of MB. It is the only integrity check
 * [ModelInstaller] has, so every one of these was HEAD-checked against the repo.
 */
data class Build(
    /** The archive-name suffix, e.g. `_8gen2`. Also what the user is told they got. */
    val tier: String,
    val archive: String,
    val bytes: Long,
    /** The HTP arch this CONTEXT needs. A lower-arch device cannot load it. */
    val minArch: Int,
    val minVtcmMb: Int,
    /**
     * ⭐ Further archives extracted into the same model dir — archive name to
     * served byte count, on the same base URL.
     *
     * ⚠⚠ Per BUILD, not per model, because what they carry is resolution
     * patches: a patch is a byte-diff against ONE `unet.bin`, so an `_8gen2`
     * patch reconstructs garbage against a `_min` install. Only the build it
     * was cut from may fetch it, and [ModelSpec.availableResolutions] then
     * discovers it from disk like any other patch.
     */
    val extras: List<Pair<String, Long>> = emptyList(),
    /**
     * ⭐ The phone RAM (`MemTotal`) below which this build cannot run at all —
     * 0 for none. Krea 2 Turbo's 6.5 GB DiT was reaped by lmkd while loading
     * on a 12 GB phone (2026-09-28), so it is offered on the 16 GB class only.
     *
     * ⚠ Unknown RAM (0) is offered the model, for the reason
     * [DeviceProbe.Caps.known] gives about an unknown chip: trying is
     * recoverable, hiding is not.
     */
    val minRamBytes: Long = 0L,
    /**
     * ⭐ A plain-file package's files FOR THIS BUILD — empty means the model's
     * own [ModelSpec.files]. Qwen Image 2.1 is the one user (2026-10-06): its FP8
     * DiT needs the 16 GB class (measured: the 6.8 GB DiT got the FOREGROUND app
     * lmkd-killed on the 12 GB S25 Ultra), so it ships Q4_0 below that.
     */
    val files: List<RemoteFile> = emptyList(),
    /**
     * ⭐ A lower arch floor for the chips without fp16 alone ([DeviceProbe.Caps.noNpuFp16]: the 8s Gen 3, 8s Gen 4 and three of the 7 series); 0 for
     * none. They are v73 like the 8 Gen 2 and take another route (INT8, `dit/174` to `184`), so a model measured on
     * theirs says nothing about the 8 Gen 2. MOSS (from 1.6.430) and Wan 2.2 (from 1.6.471) had it until the
     * 8 Gen 2 was measured too, and their own floor is v73 now. The SD 1.5 Swap models' 8s Gen 4 builds use it.
     */
    val noFp16MinArch: Int = 0,
    /**
     * ⭐ Opens on the 8 Gen 2 too, under [minArch] ([DeviceProbe.Caps.gen2]), while its fp16 unit is right: Krea 2 Turbo and Fibo 2.0 Edit
     * Turbo, experimental there ([ModelSpec.v73ExperimentalOn]). ⚠ By name, so [minArch] stays v75: no other v73 chip was measured.
     */
    val gen2Too: Boolean = false,
    /** ⭐ A context compiled for a chip with fp16, which a [DeviceProbe.NO_FP16_SOCS] chip refuses at load (GitHub #168): never offered there. */
    val needsFp16: Boolean = false,
    /** ⭐ The build of the chips whose 16-bit unit is wrong ([DeviceProbe.DIT_FP16_WRONG_SOCS]) and of no other: Qwen Image 2.1 Turbo with its small decoder. */
    val fp16WrongOnly: Boolean = false,
    /**
     * ⭐ What THIS build takes per render where it differs from the model's other builds ([ModelSpec.features]); null = the model's own.
     * Illustrious XL Swap has ControlNet and IP-Adapter in its v79 file and LoRA alone in its v73 ones.
     */
    val features: Set<String>? = null,
    /** ⭐ Where this archive is when it is not in the model's own repo ([ModelSpec.baseUrl]): the SDXL Swap models' v73 files. */
    val archiveBase: String? = null,
    /** ⭐ Asks nothing of the NPU ([ModelCatalog.SD15_CPU]), as an upscaler's build of that name: the RAM alone decides. */
    val anyChip: Boolean = false,
) {
    fun runsOn(caps: DeviceProbe.Caps): Boolean = if (anyChip) ramOk(caps) else
        (!fp16WrongOnly || caps.ditFp16Wrong) && ((caps.supportsArch(minArch) && caps.vtcmMb >= minVtcmMb && !(needsFp16 && caps.noNpuFp16)) || noFp16RunsOn(caps) || gen2RunsOn(caps)) && ramOk(caps)

    /** ⚠ See [gen2Too]. */
    fun gen2RunsOn(caps: DeviceProbe.Caps): Boolean = gen2Too && caps.gen2 && !caps.ditNoHmx

    /** ⚠ See [noFp16MinArch]. ⚠ The build's own VTCM floor counts: the 8s Gen 3 has 4 MB, and an 8 MB context cannot load there. */
    fun noFp16RunsOn(caps: DeviceProbe.Caps): Boolean =
        noFp16MinArch > 0 && caps.noNpuFp16 && caps.supportsArch(noFp16MinArch) &&
            caps.vtcmMb >= maxOf(minVtcmMb, ModelCatalog.DIT_V73_MIN_VTCM_MB)

    /** ⚠ See [minRamBytes]. */
    fun ramOk(caps: DeviceProbe.Caps): Boolean =
        minRamBytes <= 0L || caps.ramBytes <= 0L || caps.ramBytes >= minRamBytes
}

/**
 * ⭐ A licence the person accepts before a model downloads ([ModelSpec.licence]): the dialog's title and terms, and
 * the full text's address. Accepted once a model, remembered in [Prefs.licenceAccepted].
 */
data class ModelLicence(val titleRes: Int, val termsRes: Int, val url: String)

/**
 * Which checkpoints exist, where they come from, and whether one is installed.
 *
 * ⚠ This file is DATA plus disk state; fetching lives in [ModelInstaller] and
 * the picking UI in `ui/ModelsScreen.kt`. Before it existed the model was a
 * free-text widget defaulting to a directory somebody had pushed over adb by
 * hand, so a user had no way to obtain a model at all.
 *
 * ⭐ The set is **local-dream's own five SD1.5 NPU checkpoints**. That is the
 * base-model support this project is a fork of, and `docs/ARCHITECTURE.md` §5.1
 * pins [V1_MODEL] as v1's default out of the five. The rest are downloadable
 * because a graph may use any ONE of them — §5.2 pins one context key per
 * *graph*, not one model per install, and the executor already refuses a graph
 * that names two.
 */
data class ModelSpec(
    /** The directory name, and the value of every node's `model` param. */
    val id: String,
    val label: String,
    /**
     * ⭐⭐ Every published build, **best first**.
     *
     * ⚠⚠ Each carries its own EXACT size, and that size is the only integrity
     * check that exists: there is no published checksum, and
     * `HttpURLConnection` reports success on a truncated body — a short read
     * looks like a finished download and fails later as a corrupt model.
     *
     * ⚠ Ordered by preference, not by size, because [buildFor] takes the FIRST
     * one the device can load. Highest arch first: it is the fastest build the
     * hardware will accept.
     */
    val builds: List<Build>,
    /** A prompt that suits this checkpoint. Model data, never translated: SD1.5 reads English tags. */
    val prompt: String,
    val negative: String,
    val family: Family = Family.SD15,
    val runtime: Runtime = Runtime.NPU,
    /**
     * ⭐ The backend's `--type` -- the first third of a [ContextKey], and one of
     * the three things bound at process launch.
     *
     * ⚠ Derived from [family] + [runtime] + capability in principle, and stored
     * explicitly anyway: `sd15npu_inpaint` and `sd15npu_control_inpaint` are the
     * same family and runtime as `sd15npu`, so the mapping is not a function of
     * two enums and pretending it is would need a third enum to fix it later.
     */
    val backendType: String = ModelCatalog.SD15_NPU,
    /**
     * ⚠ **First is native** -- what a new node is sized to, and what the locked
     * `width`/`height` widgets show. The rest are what the resolution patches in
     * the archive make reachable; nothing reads them yet, because a second
     * resolution is a second [ContextKey] and v1 pins one (§5.2).
     */
    val resolutions: List<Res> = listOf(ModelCatalog.SD15_NPU_RES),
    /**
     * ⚠ Per-family, because SDXL is a **different repository** —
     * `xororz/sdxl-qnn`, not `xororz/sd-qnn`. It was one constant while there
     * was one family.
     */
    val baseUrl: String = ModelCatalog.SD15_BASE_URL,
    /**
     * ⚠⚠ What the backend needs before it will start, **per family**.
     * SD 1.5 wants one `clip_v2.mnn`; SDXL wants two encoders with their own
     * embedding tables and CLIP-G's external weight file. A file list that is
     * merely close makes a 3.7 GB model report "not installed" forever, with no
     * error anywhere — nothing reads a required list and asks why.
     */
    val requiredFiles: List<String> = ModelCatalog.SD15_REQUIRED,
    /**
     * The archive tier, which is a statement about the CHIP: `_8gen2` is a v73
     * context, `_8gen3` a v75 one. ⚠ Named so it can be checked rather than
     * trusted — [ModelCatalog.TIER] used to be one constant spliced into every
     * filename, which cannot express a catalogue with two.
     */
    val tier: String = ModelCatalog.TIER,
    /**
     * ⚠ The HTP architecture below which this model cannot load AT ALL.
     * SDXL is compiled `_8gen3`, so 75.
     *
     * ⚠⚠ **Not what gates a device.** [buildFor] reads [builds] (each [Build.minArch]) and never this
     * field; it survives only as `ModelBrowser`'s fallback for an entry with no builds (an import).
     * A new entry's chip floor goes in its builds, or this says one thing and the gate another.
     */
    val minHtpArch: Int = 68,
    /**
     * `--lowram`: load and release each stage rather than holding the whole
     * pipeline resident. ⚠ Not a preference — SDXL's UNet is ~3× SD 1.5's at
     * 1024², and DreamUI sets it on every SDXL checkpoint.
     *
     * ⚠⚠ **One flag, TWO meanings, decided by the family.** On a DiT package
     * `main.cpp` does not stage anything — it turns this into the engine's
     * `params_backend = "te=disk"`, which streams the text encoder's parameters
     * off disk and holds the rest. Same word, same flag, different mechanism;
     * what the two share is "this model does not fit resident on a 12 GB
     * phone". ⇒ Read the branch in `createPipeline` before reasoning about what
     * it costs for a given model.
     */
    val lowram: Boolean = false,
    /**
     * ⭐⭐ The sampler this checkpoint was TUNED for, and the default a new
     * `sd.sample` node picks up.
     *
     * ⚠⚠ Not cosmetic, and not a small effect. Measured on device 2026-09-10
     * against an imported distilled SDXL checkpoint at its published settings
     * (10 steps, cfg 1.5): `dpm` produced a crunchy, over-sharpened picture
     * with halos, `euler_a` a clean natural one — same seed, same steps, same
     * cfg, same weights. A distilled model is trained for a particular sampler
     * and the wrong one does not fail, it looks *bad*.
     *
     * ⚠ [ModelCatalog.DEFAULT_SCHEDULER] for everything we publish, because
     * that is what the backend used for all of them before the field was sent
     * — so this changes no built-in's output. A checkpoint that wants
     * otherwise says so: a custom model through `config.json`'s
     * `default_scheduler` ([CustomModels.Config]), a catalogue entry by setting
     * this.
     */
    val scheduler: String = ModelCatalog.DEFAULT_SCHEDULER,
    /**
     * ⭐⭐ The step count and guidance this checkpoint wants — the other two
     * thirds of the same problem [scheduler] solves.
     *
     * ⚠⚠ A **distilled** model is the case that makes these model data rather
     * than user preference. This app's node defaults (20 steps, cfg 7.5) are
     * right for an ordinary checkpoint and badly wrong for a distilled one,
     * which publishes something like 10 steps at cfg 1.5 — and at 7.5 it does
     * not fail, it renders burnt and oversaturated. Measured on device
     * 2026-09-10 against an imported SDXL checkpoint whose page says exactly
     * that.
     *
     * ⚠ The defaults here are the node's own, so a catalogue entry that says
     * nothing behaves exactly as before.
     */
    val steps: Int = ModelCatalog.DEFAULT_STEPS,
    val cfg: Double = ModelCatalog.DEFAULT_CFG,
    /**
     * ⭐ The user brought this one — see [CustomModels].
     *
     * ⚠⚠ It is **not** derivable from `builds.isEmpty()`, though today the two
     * coincide. The empty build list says "nothing to download"; this says
     * "nothing we published, so we know nothing about it" — which is what the
     * UI must branch on. A built-in whose archives were withdrawn would have
     * the first property and not the second, and would want the "unsupported"
     * wording rather than the "you imported this" wording.
     */
    val isCustom: Boolean = false,
    /**
     * ⭐ Converted and hosted by a community member, not by us ([ModelCatalog.communityModels]): a "Community" badge
     * on its card, and the word finds it in the search.
     */
    val community: Boolean = false,
    /**
     * ⭐ A licence the person must accept before the download starts ([HarnessViewModel.installModel] asks, once a
     * model): MiniMax H3's territory and output terms. Null for every model whose licence the README covers.
     */
    val licence: ModelLicence? = null,
    /**
     * ⭐ Made for adult content: listed (Models, the video dropdown, the palette) only with Settings' Show mature
     * content on ([Prefs.matureContent]), with the CivitAI NSFW search (the user, 2026-10-30). Installed, it still runs.
     */
    val mature: Boolean = false,
    /**
     * ⭐ Measured on the GPU route ([DitGpu], `docs/GPU-ROUTES.md` §8): where [DitGpu.wanted], it renders there from
     * its GGUF Q4_0 build ([buildFor]). Klein 4B; Z-Image waits for its faster attention, the bigger DiTs for limit tests.
     */
    val gpu: Boolean = false,
    /**
     * ⭐ GitHub #105: on the GPU route only where the NPU would run it without its matrix unit ([gpuOn]): Klein 9B, ~23 min
     * a 512x768 picture on an 8s Gen 4's HVX, 299 s streamed on the S25's Adreno. Whether THIS launch has the room is
     * decided by free RAM at launch ([DitMemoryPlan.gpuRouteFits]); short of it, the NPU route as before.
     */
    val gpuNoHmx: Boolean = false,
    /** ⭐ A [gpu] model a phone without a Snapdragon drew in minutes on its CPU ([DitGpu.offSnapdragon]): NitroFusion 2. */
    val anyPhone: Boolean = false,
    /**
     * ⭐ An absolute folder this model lives in, outside the models root — Local Dream's imports
     * ([LocalDreamModels]). Null for everything else: [dir] is then root + [id].
     */
    val home: String? = null,
    /**
     * ⭐ How many CLIP tokens the UNet reads: 77, or 231 for an npuforge SDXL
     * export (`qnn_context.txt` = `231_masked_v1` — three 77-token chunks and an
     * attention mask; `backend-patches/005`). Only the prompt COUNT reads it:
     * the backend detects the contract from the same file on its own.
     */
    val promptTokens: Int = 77,
    /**
     * ⭐ npuforge's masked 231-token SD 1.5 UNet, shipped as a patch of the 77-token `unet.bin`
     * (`swap_features.json` `long_prompt`, npuforge 1.0.13; backend 062). Set only when the file is
     * there. The 512² launch applies it ([patchFor]); the other sizes are 77-token graphs (npuforge
     * builds the two apart), so the counter says 77 there ([PromptTokens]).
     */
    val longPromptPatch: String? = null,
    /**
     * ⭐⭐ A package of PLAIN FILES rather than a zip — the DiT families, whose
     * weights are fetched from the repositories that publish them (upstream's
     * `packageFiles`). Empty for everything else. When non-empty, the installer
     * fetches these into the model dir and [builds] only gates the device.
     */
    val files: List<RemoteFile> = emptyList(),
    /**
     * ⭐⭐ A DiT package whose text encoder and VAE are its OWN, never the
     * family's shared ones in [CustomModels.DIT_SHARED] — Qwen Image 2.1,
     * Krea 2 Turbo, and FLUX.2 Klein 9B (whose Qwen3-8B encoder is not the
     * FLUX.2 family's Qwen3-4B).
     *
     * ⚠ Per model rather than per family, because of the 9B: a family flag
     * would either give Klein 4B's imports the 8B encoder, or give the 9B the
     * 4B one. It is also what keeps the 9B from being chosen as the donor an
     * import copies its parts from ([CustomModels.ditPartsPlan]).
     */
    val ownDitParts: Boolean = false,
    /**
     * ⭐ Another model whose copy of some of [files] this one may use instead of its own: Wan 2.2 Fun
     * Control takes Wan 2.2 Turbo's umT5 and TAEHV (3.6 GB not downloaded twice). The donor is the
     * SIBLING folder of this model's ([donorDir]), the path the backend gets as `--wan_parts`
     * (backend 033), so the two cannot disagree. A file counts as present when the donor holds it at its
     * exact size; the installer skips it ([toFetch]); this model's own copy wins when it has one.
     */
    val partsFrom: String? = null,
    /** ⭐ For HexAnima's 8 Gen 1 route: no other phone, and no other Run on, is offered it ([buildFor], [hiddenHere]). */
    val hexOnly: Boolean = false,
    /**
     * ⭐ The model this one is a faster file of (MOSS-Image SFT Fast: the 4-step entry with its LoRA merged in): there only where it was
     * measured ([mergedFileOn]), downloaded only from its own row in the window ([MossModes]), and a flow that names either runs on the
     * one that is here ([ModelCatalog.hereInstead]).
     */
    val fasterOf: String? = null,
    /** ⭐ No longer offered for a new download (MOSS-Image Turbo): whoever has it, or a part of it, keeps its card. */
    val retired: Boolean = false,
    /**
     * ⭐ [partsFrom]'s own donor lends too: H3 Reference takes FastH3's parts, and FastH3 leaves `llm.gguf` in Krea 2's
     * folder when Krea 2 is installed (GitHub #93: `File not found: minimax_h3_fast/llm.gguf`, cured by copying it).
     * ⚠ Only where the backend walks the list (`--wan_parts a:b`, backend 056, the H3 block); every other family's
     * lookup is one folder, so a chain there would call a model installed and fail its launch.
     */
    val partsChain: Boolean = false,
    /**
     * ⭐ A LoRA file in this model's own folder, applied at full strength on every render before the node's own
     * LoRAs: MOSS-Image's 8-step DMD distillation. ⚠⚠ At run time, never merged: its change to each weight is
     * about 1/1000 of a Q4_0 rounding step, so a merge into the shipped Q4_0 erases it (measured 2026-10-18).
     */
    val ownLora: String? = null,
    /** ⭐ The name of the LoRA [ownLora] replaced: it is sent where the newer one is not here yet ([ownLoraFile], H3 Reference). */
    val ownLoraOlder: String? = null,
    /**
     * ⭐ Anima 2.9B (40 blocks), built-in or imported ([CustomModels.ANIMA29_MARK]): its LoRAs are filed apart from
     * Anima 2B's ([LoraLibrary.Base.ANIMA29], Telegram #8323); one of the 2B's has its blocks moved for it ([LoraAnima29]).
     */
    val anima29: Boolean = false,
    /** ⭐ TG-109: an imported MOSS the 8 Gen 1's route takes ([CustomModels.mossOnGen1]). */
    val mossOnGen1: Boolean = false,
    /** ⭐ INT8 can make this model faster ([DitWeights]): false for an import whose DiT is 16-bit or a K-quant. */
    val int8Helps: Boolean = true,
    /**
     * ⭐ The flow shift this model samples at, for the whole launch (`NM_DIT_FLOW_SHIFT`, `dit/048`), when it is not its
     * family's default. Null = the family's: NitroFusion 2 wants 6 at 2 steps, where Z-Image's default is 3.
     */
    val flowShift: String? = null,
    /** ⭐ Its first build is a newer file of the same model: where another build is installed, the card offers it ([updateBytes]). */
    val offersUpdate: Boolean = false,
    /**
     * ⭐ The size a node STARTS at when it takes this model — a new flow, or
     * "Use" on the Models tab — when that is not [native]. Null = [native].
     *
     * ⚠⚠ Never the context key: [native] stays what the key is pinned to, and
     * a DiT's size is a request field, so this moves no launch. It exists for
     * FLUX.2 Klein 9B, which completed 5 of 5 renders at 768² and 3 of 4 at
     * 1024² on a 12 GB phone (2026-09-28; the user's call to start it at 768).
     * The user can still slide it up; a node's own size is never overwritten.
     */
    val startRes: Res? = null,
    /**
     * ⭐⭐ A DiT that renders ONLY its [resolutions], not the 64-px grid. For one distilled
     * at a few shapes, which decodes apart into blocks at any other. So the size panel
     * offers the list, and [ModelCatalog.keptSize] / `runDit` pick from it instead of snapping.
     */
    val fixedSizes: Boolean = false,
    /**
     * ⭐⭐ A background remover, not a picture model (RMBG 3.0, GitHub #136): an editor that always gets Bria's fixed
     * instruction ([Matte.INSTRUCTION]), whatever the prompt says, and whose grey matte becomes the photo's alpha
     * ([Matte.cut]). Opened by the Remove background flow and the mask editor's Auto, never as a generator.
     */
    val matte: Boolean = false,
    /**
     * ⭐⭐ A FILL model (FLUX.1 Fill dev, GitHub #183): it SEES the hole it fills (the engine's `VERSION_FLUX_FILL`, its
     * `img_in` 384 wide: latent + masked picture + mask), so it runs only where there is a mask: Inpaint, never a
     * text-to-image or image-to-image flow ([com.abrah.nightmare.canvas.runsOn]), at denoise 1.0.
     */
    val fill: Boolean = false,
    /**
     * ⭐⭐ What this conversion takes per render — [ModelFeatures.LORA], `CONTROLNET`,
     * `IP_ADAPTER`, `INPAINT` — read from its `swap_features.json` at import
     * ([ModelFeatures.of]). Null = a built-in entry: its family's default.
     */
    val features: Set<String>? = null,
) {
    /** ⭐ [features], or the family's default when the spec does not say ([ModelFeatures]). */
    val featureSet: Set<String> get() = ModelFeatures.installed(id) ?: offeredFeatures(DeviceProbe.caps())

    /** ⭐ What the file this phone would download takes ([Build.features]), whatever is installed. */
    fun offeredFeatures(caps: DeviceProbe.Caps): Set<String> =
        (if (builds.any { it.features != null }) buildFor(caps)?.features else null) ?: features ?: ModelFeatures.defaultFor(family)

    /** ⭐ Rendered by the DiT engine through `/generate` — see [Family.dit]. */
    val isDit: Boolean get() = family.dit

    /**
     * ⭐ A chip where this model runs with the NPU's matrix unit off ([DeviceProbe.DIT_NO_HMX_SOCS]): a note on the row.
     * ⚠⚠ With HMX off a model that keeps BF16 rows ABORTS (`dsp-rsp NO-SUPPORT`): HVX matmuls take only
     * Q4_0 / Q4_1 / Q8_0 / IQ4_NL / MXFP4 weights (`matmul-ops.c`).
     * ⚠ Of the video models, only those with an INT8 route ([int8VideoOn]).
     */
    fun noHmxOn(caps: DeviceProbe.Caps): Boolean =
        isDit && caps.ditNoHmx && (family != Family.WAN || int8VideoOn(caps))

    /**
     * ⭐ Wan 2.2 Turbo and Fun Control where fp16 HMX is wrong: they run on INT8 HMX alone ([BackendProcess.hmxEnv], engine `dit/211`),
     * measured on the S25 held to v73 (`docs/ENGINE-PERF.md` §6), no real 8s yet. The two models are
     * [ModelCatalog.INT8_VIDEO_IDS], never the 14B, NSFW 1.3B or H3 ([videoFp16Blocked]). ⚠ Never an 8 Gen 2 whose fp16 is right.
     * ⭐⭐ GitHub #219 (2026-12-24, the owner's call): the chips by NAME ([DeviceProbe.Caps.ditFp16Wrong]: the 8s chips and that 7 Gen 4), AND any v73-v81 phone
     * whose fp16 self-test failed ([DeviceProbe.hmxBad]), on the arches whose skel has the INT8 kernel ([DeviceProbe.I8_HMX_ARCHES]).
     * ⚠ What it replaced (REG-4, 1.6.476 to 1.6.484): the names alone, so a failed phone "kept the launch it had", which is fp16 HMX
     * it knows returns zeros. A Snapdragon 7 Gen 4 (SM7750, v73 measured, fp16 WRONG) got one flat colour for every frame (#219).
     * Where its int8 self-test fails too, or the person turned INT8 off, Wan is refused ([int8VideoBlocked]) in one sentence.
     */
    fun int8VideoOn(caps: DeviceProbe.Caps): Boolean = id in ModelCatalog.INT8_VIDEO_IDS && caps.ditNoHmx &&
        (caps.ditFp16Wrong || (DeviceProbe.hmxBad && caps.qualcomm && caps.arch in DeviceProbe.I8_HMX_ARCHES)) &&
        builds.any { caps.supportsArch(it.minArch) }

    /**
     * ⭐ Built-in MOSS, Qwen Image 2.1 Turbo, Wan 2.2 Turbo and Fun Control on the 8 Gen 2 and 7+ Gen 3: offered, and said to be experimental. Measured on
     * the S25 held to v73 with their 2.0 GiB budget, not on a real one. ⚠ Not the 8s chips and the 7 Gen 4 (their note is the 8-bit mode's), nor a phone whose fp16 failed:
     * that one takes the 8s chips' route ([int8VideoOn]), with their note and their full size (`WanVideoNode.turboOn`).
     * ⭐ Ideogram 4.6 on the 8 Gen 2 alone ([ideogram46ClosedOn]); Krea 2 Turbo and Fibo 2.0 Edit Turbo too ([Build.gen2Too]), Fibo's edit up to 1024x1024 ([ModelCatalog.gen2EditMaxPixels]).
     */
    fun v73ExperimentalOn(caps: DeviceProbe.Caps): Boolean =
        ((family == Family.MOSS && !isCustom) || (family == Family.IDEOGRAM46 && !isCustom && caps.gen2) || id in ModelCatalog.INT8_VIDEO_IDS || id in DitRoute.INT8_MODELS || builds.any { it.gen2RunsOn(caps) }) &&
            caps.arch == ModelCatalog.DIT_V73_MIN_ARCH && !caps.ditNoHmx

    /**
     * ⭐ Wan on the 8 Gen 2 and 7+ Gen 3 runs its products in INT8 beside a right fp16 HMX, until this phone's int8 self-test fails:
     * then fp16. S25 held to v73, 832x480 2 s: 42.8 s of sampling against 50.0 (`docs/ENGINE-PERF.md` §6). ⚠ Not v75 and up.
     */
    fun v73VideoInt8(caps: DeviceProbe.Caps): Boolean =
        id in ModelCatalog.INT8_VIDEO_IDS && v73ExperimentalOn(caps) && !DeviceProbe.hmxI8Bad

    /** ⭐ ...and its INT8 is off or failed its self-test: blocked. HVX alone was never timed, and fp16 is noise there. */
    fun int8VideoBlocked(caps: DeviceProbe.Caps): Boolean = int8VideoOn(caps) && !caps.ditI8Hmx

    /**
     * ⭐ Qwen Image 2.1 Turbo on the 8s Gen 3, 8s Gen 4 and 7 Gen 4 (GitHub #226): experimental, measured on the S25 held to their limits
     * (INT8 unit alone, 4 MB of VTCM, 2.0 GiB): 1024x1024 in 120 s with the small decoder ([DitGpu.TAEQI21]) on the NPU, 351 s with the full one on
     * the CPU; free memory never under 3.3 GB, against 1.6. ⚠ By name only: an 8 Gen 2 whose self-test failed was not measured.
     */
    fun qwenOnSChip(caps: DeviceProbe.Caps): Boolean =
        id in DitRoute.INT8_MODELS && caps.qualcomm && caps.arch == ModelCatalog.DIT_V73_MIN_ARCH && caps.ditFp16Wrong

    /**
     * ⭐ Ideogram 4.6 on the 8s Gen 3 and 8s Gen 4, experimental: the S25 held to them (INT8 unit alone, 2.0 GiB, 4 threads; its 8 MB of VTCM, not the 8s Gen 3's 4), 768², a text
     * picture and an edit, clean, free memory never under 4.1 GB (2026-12-31). ⚠ Not [qwenOnSChip]: it reads pictures and decodes with its own decoder ([BackendProcess.int8Decode]).
     */
    fun ideogram46OnSChip(caps: DeviceProbe.Caps): Boolean =
        family == Family.IDEOGRAM46 && !isCustom && caps.sChip

    /** ⭐ ...and closed on every other chip of that generation (7+ Gen 3, 7 Gen 4, an unlisted one), and on an 8 Gen 2 whose fp16 unit failed its self-test: nothing was run for them. */
    fun ideogram46ClosedOn(caps: DeviceProbe.Caps): Boolean =
        family == Family.IDEOGRAM46 && !isCustom && caps.arch == ModelCatalog.DIT_V73_MIN_ARCH && !ideogram46OnSChip(caps) && !v73ExperimentalOn(caps)

    /** ⭐ A v73 chip that takes this model by name, whatever its RAM: Krea 2 and Fibo on the 8 Gen 2, Ideogram 4.6 there and on the 8s Gen 3 and 8s Gen 4 ([com.abrah.nightmare.canvas.Recipe.v73Models]). */
    fun namedOnV73(caps: DeviceProbe.Caps): Boolean =
        builds.any { it.gen2RunsOn(caps) } || ideogram46OnSChip(caps) || (family == Family.IDEOGRAM46 && v73ExperimentalOn(caps))

    /** ⭐ ...and there it makes pictures from a prompt alone: nothing that reads a picture was measured, and the small decoder would read it too. */
    fun textOnlyOn(caps: DeviceProbe.Caps): Boolean = qwenOnSChip(caps) || GpuSteps.wants(this, caps)

    /** ⭐ ...and it needs the INT8 unit, as Wan does ([int8VideoBlocked]): switched off or failed, nobody has run it. */
    fun int8Blocked(caps: DeviceProbe.Caps): Boolean = int8VideoBlocked(caps) || ((qwenOnSChip(caps) || ideogram46OnSChip(caps)) && !caps.ditI8Hmx)

    /**
     * ⭐ GitHub #219 (the owner's call, 2026-12-24): a video model with no 8-bit route here ([int8VideoOn]) on a phone whose fp16 HMX
     * is wrong is refused in one sentence, not launched into a clip of one flat colour. Wan 2.2 14B (both), NSFW Wan 1.3B, MiniMax H3
     * and H3 Reference: none has an INT8 route proven on the 8s chips (all are v75 and up, so never offered there), so all four are
     * refused; Turbo and Fun Control too where their INT8 kernel is missing (v85). ⚠ Only where the arch would run it otherwise, and
     * from v73: below, HMX is off by design and the 8 Gen 1 has HexAnima's own route. ⚠ The 8s chips never reach it.
     */
    fun videoFp16Blocked(caps: DeviceProbe.Caps): Boolean =
        family == Family.WAN && caps.qualcomm && caps.arch >= ModelCatalog.DIT_V73_MIN_ARCH && caps.ditNoHmx && !int8VideoOn(caps) &&
            builds.any { caps.supportsArch(it.minArch) }

    /**
     * ⭐ ...where that launch keeps the INT8 matrix unit ([DeviceProbe.Caps.ditI8Hmx], `dit/115`): the 8s Gen 3 / 8s Gen 4
     * route since 1.6.394, the decode on the INT8 unit too where it can ([BackendProcess.int8Decode]), else on the CPU.
     */
    fun i8HmxOn(caps: DeviceProbe.Caps): Boolean = noHmxOn(caps) && caps.ditI8Hmx

    /**
     * ⭐ ⋮ Test the NPU on this chip: every [noHmxOn] picture model.
     * ⚠ Not below v73: the 8 Gen 1's skel has no HMX to test (`dit/034`), so the legs would only fail.
     */
    fun npuTestOn(caps: DeviceProbe.Caps): Boolean =
        isDit && family != Family.WAN && caps.ditNoHmx && caps.arch >= ModelCatalog.DIT_V73_MIN_ARCH

    /**
     * ⭐ Measured on the GPU route on this chip: [gpu] everywhere, or [gpuNoHmx] where the NPU runs DiTs without HMX
     * (v73 and up: the 8s Gen 4 and 8s Gen 3, or a failed HMX self-test). ⚠ Not v69-v72: no such phone was measured,
     * and Klein 9B's minimum is v73. Whether a launch takes it is [DitGpu.runs] (the switch) and free RAM.
     */
    fun gpuOn(caps: DeviceProbe.Caps): Boolean =
        gpu || (caps.ditNoHmx && caps.arch >= ModelCatalog.DIT_V73_MIN_ARCH &&
            // ⭐ TG-028 / TG-037: every model of a family measured on the GPU, imports and Mr.J's too ([DitRoute.GPU_FAMILIES]).
            (gpuNoHmx || (DitRoute.gpuFamily(family) && DitRoute.gpuFile(this))))

    /**
     * ⭐ A TRUE inpainting checkpoint — a 9-channel UNet whose `conv_in`
     * takes the mask, not a plain one masked by latent blending.
     *
     * ⚠ Read off [backendType] rather than a flag of its own, because that
     * string is what actually launches the backend (`--type sd15npu_inpaint`);
     * a separate boolean would be a second place for the same fact to live and
     * to disagree. `docs/MODELS.md`, `../LocalDream/docs/INPAINT.md`.
     */
    val isInpaint: Boolean get() = backendType.contains("inpaint")

    /** ⚠ [resolutions] is never empty; the constructor default is one entry. */
    val native: Res get() = resolutions.first()

    /**
     * ⭐ Where a node starts: [startRes], else [native]. ⚠ Never over what this phone renders ([ModelCatalog.keptSize]): MiniMax H3
     * Image's 1536x1536 is more than the smallest budget a phone can learn holds, and a new node must not open on a refusal.
     * ⭐ ...and smaller where it runs on the CPU ([ModelCatalog.cpuStart]).
     */
    // ⚠ A Krea edit on an 8 Gen 2 takes less than its start size ([ModelCatalog.gen2EditMaxPixels]): a picture wired in would be refused at it.
    val bornAt: Res get() = (startRes?.let { r -> ModelCatalog.gen2EditMaxPixels(id)?.takeIf { family == Family.KREA2_EDIT && it < r.width * r.height }?.let { ModelCatalog.ditLargest(r.width, r.height, it) } ?: r } ?: ModelCatalog.cpuStart(this, DeviceProbe.caps()))?.let { if (isDit) ModelCatalog.keptSize(this, it.width, it.height) else it } ?: native

    /**
     * ⭐⭐ **What a new prompt node opens on for this checkpoint** — its own
     * text, or its family's general-purpose one when it has none.
     *
     * ⚠⚠ Every reader of [prompt] as a STARTING POINT wants this one.
     * [prompt] is raw catalogue data and is empty for an imported model, which
     * is how an import ended up opening a blank prompt box while every built-in
     * opened on upstream's text. ⚠ [modelPromptRetarget] still reads [prompt]
     * as well, because it has to recognise the OLD text to decide whether it may
     * overwrite it.
     */
    val starterPrompt: String get() = prompt.ifBlank { family.prompt }

    /** ⚠ See [starterPrompt]; both fields answer the same way or neither does. */
    val starterNegative: String get() = negative.ifBlank { family.negative }

    /** ⭐ A model the 8 Gen 2 and 7+ Gen 3 take and one of them whose 16-bit unit failed its self-test does not. ⚠ The 8s chips and the 7 Gen 4 have a build of their own ([qwenOnSChip]). */
    fun closedOnSChip(caps: DeviceProbe.Caps): Boolean =
        id in DitRoute.INT8_MODELS && caps.arch == ModelCatalog.DIT_V73_MIN_ARCH && caps.ditNoHmx && !qwenOnSChip(caps)

    /**
     * ⭐⭐ The best build this phone can actually load, or **null** when it can
     * load none.
     *
     * ⚠ Null is a real answer and the UI must show it as one: SDXL publishes
     * `_8gen3` only, so on anything below a v75 HTP there is no build at all —
     * not a slower one, none. Falling back to "download the biggest and hope"
     * is how a user spends 3.5 GB on a file their chip rejects at load.
     */
    fun buildFor(caps: DeviceProbe.Caps): Build? {
        if (coresTooOld) return null  // ⚠ first: the GPU and CPU routes below answer before [chipBlocked] is asked
        if (GpuSteps.wants(this, caps)) return GpuSteps.build(this).takeIf { it.ramOk(caps) }
        if (hexOnly && !DitRoute.hexAnima(this, caps)) return null
        if (fasterOf != null && !mergedFileOn(caps)) return null
        if (id == MossModes.FULL && HexAnima.chip(caps)) return null
        // ⚠ Qwen Turbo on v73 is for a right fp16 unit (8 Gen 2, 7+ Gen 3), or for the 8s chips and the 7 Gen 4 with their own build
        // ([qwenOnSChip]). A phone that only failed the self-test decodes it on the CPU, minutes a picture: not offered there.
        if (closedOnSChip(caps) || ideogram46ClosedOn(caps)) return null
        // ⭐ The GPU route ([DitGpu]): the GGUF Q4_0 build whatever the NPU's arch, the format the Adreno kernels run
        // (no FP8 there), and the one a v69 phone, which no DiT build here targets, can render at all.
        // ⭐ [DitRoute.gpu]: Auto's rule or the person's Run on pick.
        if (DitRoute.gpu(this, caps)) gpuBuildOn(caps)?.takeIf { it.ramOk(caps) }?.let { return it }
        // ⭐ GitHub #104 Round 2: MOSS-Image SFT on an 8 Gen 1 with the HexAnima route on ([HexAnima.wants]): the pack is
        // made from exactly these files on the phone, whatever arch the ggml builds ask. A tester's 8 Gen 1 "cannot
        // download it" (2026-12-13). Streamed by `mossrun`, so no RAM floor beyond the build's own.
        // ⭐ Wan 2.2 Turbo the same: its pack is made from this very `dit.gguf` ([HexAnima.prepareWan]).
        // ⚠ MOSS's OLDER build there: the pack is made from that file, and nobody has made one from the newer ([ModelCatalog.MOSS_SFT_DIT]).
        if ((family == Family.MOSS || family == Family.WAN) && DitRoute.hexAnima(this, caps)) {
            (if (family == Family.MOSS) builds.asReversed() else builds).firstOrNull { it.ramOk(caps) }?.let { return it }
        }
        // ⭐⭐ The CPU route ([BackendProcess.ditOnCpu]): a Snapdragon below v73 renders a DiT on the CPU, so the NPU's
        // arch says nothing about it. The 888 (v68) was refused Anima Turbo and 2.9B as "needs v69" while the 8 Gen 1
        // ran them on the same CPU route (the user's S21 FE, 2026-11-21). The v69-tier builds, on RAM alone.
        if (isDit && caps.qualcomm && BackendProcess.ditOnCpu(caps)) {
            builds.firstOrNull { it.minArch <= ModelCatalog.DIT_V69_MIN_ARCH && it.ramOk(caps) }?.let { return if (GpuSteps.beside(this, caps)) GpuSteps.both(this, it) else it }
        }
        val mine = builds.filter { it.runsOn(caps) }
        return (mine.firstOrNull { it.fp16WrongOnly } ?: mine.firstOrNull())?.takeIf { !chipBlocked(caps) }
    }

    /** ⚠ The smallest build whose DiT is a GGUF (`dit.gguf`): Q4_0 for Klein 4B and Z-Image. ⚠ Not where the second is only the older file ([offersUpdate]). */
    private fun gpuBuild(): Build? =
        builds.filter { b -> b.files.any { it.name == "dit.gguf" } }.let { l -> if (offersUpdate) l.firstOrNull() else l.minByOrNull { it.bytes } }

    /**
     * ⭐ Off a Snapdragon an [anyPhone] model that is on the phone is used whatever [buildFor] offers: the RAM closes its download alone, and
     * either of its files does, for the CPU reads both. ⚠ The Q8_0 one was never run on such a phone: it is kept, and never offered.
     */
    fun keptHere(caps: DeviceProbe.Caps): Boolean = anyPhone && !coresTooOld && DitGpu.offSnapdragon(caps)

    /** ⭐ ...with the RAM an [anyPhone] model asks for off a Snapdragon. */
    private fun gpuBuildOn(caps: DeviceProbe.Caps): Build? =
        gpuBuild()?.let { if (anyPhone && DitGpu.offSnapdragon(caps)) it.copy(minRamBytes = ModelCatalog.SMALL_RAM) else it }

    /** ⭐ Not even listed as "cannot run it": a [hexOnly] model on a phone without the route, a [fasterOf] file elsewhere than where it was measured, and a [retired] one, unless some of it is on the phone. */
    fun hiddenHere(caps: DeviceProbe.Caps, here: Boolean): Boolean = !here &&
        (hexOnly && !HexAnima.wants(this, caps) || fasterOf != null && !mergedFileOn(caps) || retired)

    /** ⭐ Where a [fasterOf] file was timed and its pictures compared: the 8 Elite's NPU (S25, 2026-12-25). ⚠ Another chip only once it was, too. */
    private fun mergedFileOn(caps: DeviceProbe.Caps): Boolean = caps.qualcomm && caps.arch == 79 && !caps.ditNoHmx

    /**
     * ⭐ This chip cannot run this model in any way we have. So [buildFor] offers no build (dimmed, install refused), an installed
     * copy is told so, and its launch is refused ([BackendProcess]) except under Diagnose.
     */
    fun chipBlocked(caps: DeviceProbe.Caps): Boolean =
        int8Blocked(caps) || videoFp16Blocked(caps) || noEngineFor(caps) || coresTooOld

    /** ⭐ A DiT model on cores no build of the engine runs on ([DitEngine.startsHere]). */
    val coresTooOld: Boolean get() = isDit && !DitEngine.startsHere

    /**
     * ⭐ A DiT model on an NPU the engine has no skel for. ⚠ v85 (the 8 Elite Gen 6) was the case (Hexagon SDK 6.6
     * lacked its HVX intrinsics) until the v85 skel, built with SDK 6.7 ([BackendProcess.DIT_SKEL_ARCHES]); a pack
     * arch with no skel is still dimmed, with this reason.
     */
    fun noEngineFor(caps: DeviceProbe.Caps): Boolean =
        isDit && caps.arch in DeviceProbe.PACK_ARCHES && caps.arch !in BackendProcess.DIT_SKEL_ARCHES

    /**
     * ⭐ The files THIS phone installs and runs: the [buildFor] build's own list
     * ([Build.files]) when it has one, else [files]. ⚠ Every reader of a DiT
     * package's files reads this — `missing`, `fetchBytes`, the installer — or a
     * 16 GB phone would be told its Q4_0 Qwen is installed while FP8 is its build.
     */
    val active: List<RemoteFile>
        get() {
            val caps = DeviceProbe.caps()
            // ⚠ The RAM closes an [anyPhone] model's download, never the copy a phone has: [files] is another build's list.
            return (buildFor(caps) ?: if (anyPhone && DitGpu.offSnapdragon(caps)) gpuBuild() else null)?.files?.takeIf { it.isNotEmpty() } ?: files
        }

    /** ⭐ [partsFrom]'s folder beside [modelDir], or null. */
    fun donorDir(modelDir: File): File? = partsFrom?.let { File(modelDir.parentFile, it) }

    /** ⭐ Every folder that lends to this model, nearest first: [donorDir] and, with [partsChain], its donor's. */
    fun donorDirs(modelDir: File): List<File> {
        val first = donorDir(modelDir) ?: return emptyList()
        val second = if (partsChain) partsFrom?.let { ModelCatalog.byId(it) }?.donorDir(modelDir) else null
        return listOfNotNull(first, second)
    }

    /** ⭐ [ownLora] on disk: this model's own copy, else its donor's (a MOSS import's speed-up). Null when neither. */
    fun ownLoraFile(modelDir: File): File? = ownLora?.let { name ->
        // ⚠ Whole by its size: the newer one is downloaded in place, and half of it must not take over from the older.
        fun whole(n: String) = SharedFiles.resolve(modelDir, n)?.takeIf { f -> ownLoraOlder == null || builds.flatMap { it.files }.any { it.name == n && it.bytes == f.length() } }
        whole(name) ?: ownLoraOlder?.let { whole(it) } ?: donorDir(modelDir)?.let { File(it, name) }?.takeIf { it.isFile }
    }

    /**
     * ⭐ The file a launch hands the engine by PATH (MOSS's tokenizer, FLUX.1's CLIP-L, H3 Image's ClipProj): this model's
     * own copy or reference, the declared donor's, or any catalogue model's that holds the same file now ([lenderOf]).
     * ⚠⚠ [donorDir] alone is a folder NAME: with MOSS-Image SFT deleted its tokenizer had moved to the 4-step model, and
     * every other MOSS still asked for `moss_image/tokenizer.json` and aborted (Telegram #9487, 1.6.430).
     */
    fun partFile(modelDir: File, name: String): File? =
        SharedFiles.resolve(modelDir, name)
            ?: donorDirs(modelDir).map { File(it, name) }.firstOrNull { it.isFile }
            ?: active.firstOrNull { it.name == name }?.let { lenderOf(modelDir, it) }

    /**
     * ⭐ Whether [f] is served by the donor ([partsFrom]) rather than [modelDir].
     *
     * ⚠⚠ Only a file the donor's catalogue entry lists from the SAME url: MOSS Base's DiT and LoRA have the same
     * names AND sizes as SFT's (3,217,359,072 and 1,189,176,800 bytes), so a name-and-size match called Base
     * installed with nothing to fetch on any phone with SFT, and its launch found no folder (Saved #6990, 1.6.208).
     */
    fun borrows(modelDir: File, f: RemoteFile): Boolean {
        if (File(modelDir, f.name).length() == f.bytes) return false
        // ⭐ Or a reference to one identical copy anywhere ([SharedFiles], `docs/ALPHA.md` §2).
        if (SharedFiles.target(modelDir, f.name)?.length() == f.bytes) return true
        return lenderOf(modelDir, f) != null
    }

    /**
     * ⭐ The copy of [f] this model reads instead of its own: the declared donor's ([partsFrom], nearest first), else
     * ANY other catalogue model's that lists the same file ([lentBy], `docs/ALPHA.md` §2). Null when none holds it.
     */
    fun lenderOf(modelDir: File, f: RemoteFile): File? {
        val donor = partsFrom?.let { ModelCatalog.byId(it) }
        // ⚠ The same URL either way: a chained part is what the near donor would have borrowed itself.
        if (donor != null && donor.active.any { it.name == f.name && it.url == f.url }) {
            donorDirs(modelDir).map { File(it, f.name) }.firstOrNull { it.length() == f.bytes }?.let { return it }
        }
        return lentBy(modelDir, f)
    }

    /**
     * ⭐⭐ Dedup (`docs/ALPHA.md` §2, measured 2026-11-29: 5.8 GB of the S25's 71 GB were second copies): a catalogue
     * file is ONE file wherever it is listed, by url, name and size (Fibo 2.0 Edit's encoder is MiniMax H3's, its
     * vision tower H3 Reference's, its VAE Klein 4B's). The first other model folder holding it whole lends it.
     * ⚠ url, not name and size alone: MOSS Base's DiT matches SFT's on both and is another file ([borrows]' note).
     * ⚠ Catalogue models only, in their sibling folders: an import or a Local Dream model lends nothing.
     */
    fun lentBy(modelDir: File, f: RemoteFile): File? {
        // ⭐ The weights too between Krea 2 Turbo and its two edits, and between two modes of one model ([ModelCatalog.weightsGroup]): 6 to 8 steps finds them in the 4-step folder, and the launch
        // goes there ([launchDir]). ⚠ Not on the 8 Gen 1's route, whose converter reads them in this model's own folder.
        val weights = f.name == CustomModels.DIT_GGUF && ModelCatalog.weightsGroup(id) != null && !HexAnima.wants(this)
        if (isCustom || f.name !in readsFromParts && !weights) return null
        // ⚠ Through [ModelCatalog.listers]: a scan of every entry's [active] per missing file made the model list
        // miss its 10 s start budget (WorkflowRestoreTest, 2026-11-29).
        for (other in ModelCatalog.listers(f)) {
            if (other.id == id || other.isCustom || weights && ModelCatalog.weightsGroup(other.id) != ModelCatalog.weightsGroup(id)) continue
            // ⭐ A mode's older weights are lent too ([olderHere]): 6 to 8 steps goes on with the file 4 steps came with.
            if ((if (weights) other.files + other.builds.flatMap { it.files } else other.active).none { it.name == f.name && it.url == f.url && it.bytes == f.bytes }) continue
            val copy = File(File(modelDir.parentFile, other.id), f.name)
            if (copy.length() == f.bytes) return copy
        }
        return null
    }

    /**
     * ⭐ The older build of a mode ([MossModes], [offersUpdate]) while its weights are on the phone, here or in another mode's folder, and the newer
     * ones are nowhere. ⚠ Everything that asks what is missing, fetched or launched goes by [filesHere], so nothing is downloaded over a file
     * that works; Update alone asks for the newer one. ⚠ Full has no older build: it never runs on that file.
     */
    private fun olderHere(modelDir: File): Build? {
        if (!offersUpdate || MossModes.groupOf(id) == null) return null
        fun at(f: RemoteFile) = File(modelDir, f.name).length() == f.bytes || lentBy(modelDir, f) != null
        val now = active.firstOrNull { it.name == CustomModels.DIT_GGUF } ?: return null
        if (at(now)) return null
        val caps = DeviceProbe.caps()
        return builds.firstOrNull { b -> now !in b.files && b.runsOn(caps) && b.files.any { it.name == now.name && at(it) } }
    }

    /** ⭐ What this phone runs the model from: [active], or an older mode's files ([olderHere]). */
    internal fun filesHere(modelDir: File): List<RemoteFile> = olderHere(modelDir)?.files ?: active

    /**
     * ⭐ The files this model's backend type reads from `--wan_parts` when its own folder lacks them (`main.cpp`:
     * 040 for krea2 / Qwen and their tokenizer, 055 for H3, 033 for Wan). ⚠⚠ Only these may be lent by a
     * model that is not a declared donor: FLUX.2 Klein and Z-Image read their own folder or `_dit_shared` and
     * never the parts folder, so Klein borrowing Fibo's identical VAE would install fine and fail to launch.
     */
    internal val readsFromParts: Set<String>
        get() = when (backendType) {
            ModelCatalog.KREA2, ModelCatalog.QWEN21 ->
                setOf("llm.gguf", "llm_vision.gguf", "vae.safetensors", "tokenizer.json")
            ModelCatalog.H3 -> setOf("llm.gguf", "llm_vision.gguf", "vae.gguf", "audio_vae.safetensors", "clipproj.safetensors")
            ModelCatalog.WAN -> setOf("umt5.gguf", "tae.safetensors")
            else -> emptySet()
        }

    /**
     * ⭐ The `--wan_parts` folders a launch passes: [donorDirs] as before, unless a part is lent by a model that is
     * not a declared donor ([lentBy]); then FIRST a folder of symbolic links to every borrowed part, app-private
     * (`/sdcard`'s FUSE makes no links), which backend 040 / 055 read like any donor folder. ⚠ Single-folder
     * families (krea2, Qwen, Wan) read only the first, so the link folder holds every part that is not in the launch's own ([partsLinks]).
     */
    fun partsDirs(context: Context, modelDir: File): List<File> {
        val declared = donorDirs(modelDir)
        val parts = partsLinks(modelDir) ?: return declared
        val links = File(context.filesDir, "parts/$id").apply { deleteRecursively(); mkdirs() }
        for ((name, src) in parts) android.system.Os.symlink(src.absolutePath, File(links, name).absolutePath)
        return listOf(links) + if (partsChain) declared else emptyList()
    }

    /**
     * ⭐ What [partsDirs]' folder of links holds, by name; null when the declared donors' own folders hold every part.
     * ⚠⚠ This model's OWN parts too when the launch goes to another folder ([launchDir]): MOSS at 6 to 8 steps held the encoder, the VAE and
     * the tokenizer while the weights lay with Full, so the backend looked in Full's folder and in the links, and they were in neither (#243).
     */
    internal fun partsLinks(modelDir: File): Map<String, File>? {
        val declared = donorDirs(modelDir)
        val lent = active.filter { borrows(modelDir, it) }.mapNotNull { f -> lenderOf(modelDir, f)?.let { f.name to it } }
        val from = launchDir(modelDir)
        val own = if (from == modelDir) emptyList() else active.filter { it.name in readsFromParts && SharedFiles.resolve(from, it.name) == null }
            // ⚠ Whole ones: half a download never stands before the copy another model lends.
            .mapNotNull { f -> SharedFiles.resolve(modelDir, f.name)?.takeIf { it.length() == f.bytes || GgufHeader.isComplete(it) }?.let { f.name to it } }
        if (own.isEmpty() && lent.all { (_, src) -> src.parentFile in declared }) return null
        return (lent + own).toMap()
    }

    /**
     * ⭐ Before this model's folder is deleted: each file of it another catalogue model would borrow ([lenderOf]) and
     * has no other lender for is MOVED into that model's folder (a rename on the same storage, free), so deleting
     * Fibo 2.0 Edit does not break MiniMax H3's encoder. Returns what moved, as "file to model".
     */
    fun handOverLentFiles(modelDir: File): List<String> {
        if (isCustom) return emptyList()
        val moved = ArrayList<String>()
        val mine = (builds.flatMap { it.files } + files).distinctBy { it.name to it.url }
        for (f in mine) {
            val src = File(modelDir, f.name)
            if (src.length() != f.bytes) continue
            for (other in ModelCatalog.all + ModelCatalog.video) {
                if (other.id == id || other.isCustom) continue
                val theirs = File(modelDir.parentFile, other.id)
                if (!theirs.isDirectory) continue
                val want = other.filesHere(theirs).firstOrNull { it.name == f.name && it.url == f.url && it.bytes == f.bytes } ?: continue
                if (File(theirs, want.name).length() == want.bytes) continue
                // ⚠ Still lent by someone else once this folder goes: nothing to do.
                val elsewhere = other.lenderOf(theirs, want)
                if (elsewhere != null && elsewhere.parentFile != modelDir) continue
                val dest = File(theirs, want.name)
                if (!src.renameTo(dest)) break
                moved += "${f.name} to ${other.id}"
                // ⚠⚠ The imports that read it by reference follow it: they kept the old path, so deleting Qwen Image, whose
                // tokenizer went to another built-in, made a Krea 2 import unusable (Telegram #9489, 2026-12-21).
                SharedFiles.retarget(modelDir.parentFile!!, src, dest)
                // ⚠ …and so does a built-in that read it from this folder and cannot find it in the new one by itself.
                for (third in ModelCatalog.all + ModelCatalog.video) {
                    if (third.id == id || third.id == other.id || third.isCustom) continue
                    val d = File(modelDir.parentFile, third.id)
                    val w = third.active.firstOrNull { it.name == f.name && it.url == f.url && it.bytes == f.bytes } ?: continue
                    if (third.donorDirs(d).none { it == modelDir } || !d.isDirectory) continue
                    if (File(d, w.name).length() != w.bytes && !third.borrows(d, w)) SharedFiles.writeRef(d, w.name, dest)
                }
                break
            }
        }
        return moved
    }

    /**
     * ⭐ The folder a launch reads: this model's, unless its DiT is the donor's very file (SFT at 4 steps is SFT with
     * another LoRA, 3.2 GB not fetched twice). ⚠ The backend reads `dit.gguf` from `--model_dir` alone; the first such
     * launch exited with its usage text (S25, 2026-11-09). [ownLoraFile] still finds this model's own LoRA first.
     */
    fun launchDir(modelDir: File): File =
        filesHere(modelDir).firstOrNull { it.name == "dit.gguf" }?.takeIf { borrows(modelDir, it) }?.let { lenderOf(modelDir, it)?.parentFile } ?: modelDir

    /**
     * ⭐ What must not be seen in the lender's folder [from] by a launch of this model: a vision file this model does not have, by which the
     * backend takes a Krea 2 launch for an editor ([SharedFiles.launchDirWithout]).
     */
    internal fun notMineIn(from: File): Set<String> =
        if (backendType != ModelCatalog.KREA2 || active.any { it.name == ModelCatalog.VISION_FILE } || SharedFiles.resolve(from, ModelCatalog.VISION_FILE) == null) emptySet()
        else setOf(ModelCatalog.VISION_FILE)

    /** ⭐ Whether this model borrows any of its files from the folder [other]. */
    internal fun readsFrom(modelDir: File, other: File): Boolean =
        filesHere(modelDir).any { borrows(modelDir, it) && lenderOf(modelDir, it)?.parentFile == other }

    /** ⭐ What an install must fetch: [filesHere], or for an [update] the newest files, less what the donor holds whole. */
    fun toFetch(context: Context, update: Boolean = false): List<RemoteFile> =
        ownDir(context).let { d -> (if (update) active else filesHere(d)).filterNot { borrows(d, it) } }
            // ⚠ A repair of another file does not bring the GPU's: [missing].
            .let { l -> if (!update && GpuSteps.beside(this) && CustomModels.DIT_GGUF !in missing(context)) l.filter { it.name != DIT_WEIGHTS } else l }

    /**
     * ⭐ The RAM this model needs when RAM is the ONLY reason [buildFor] is null
     * — so the row can say "needs a 16 GB phone" instead of blaming the chip.
     * 0 when the chip is the problem, or nothing is.
     */
    fun ramNeeded(caps: DeviceProbe.Caps): Long =
        // ⚠ [chipBlocked] is a reason of its own: a 12 GB phone whose 16-bit mode is wrong was told to have 12 GB (2026-12-26).
        if (buildFor(caps) != null || chipBlocked(caps)) 0L
        else if (GpuSteps.wants(this, caps)) GpuSteps.build(this).minRamBytes
        else if (anyPhone && DitGpu.offSnapdragon(caps)) gpuBuildOn(caps)?.minRamBytes ?: 0L
        else builds.filter { it.copy(minRamBytes = 0L).runsOn(caps) }
            .minOfOrNull { it.minRamBytes } ?: 0L

    /**
     * ⚠ The PREFERRED build, for anything that must name one without a device.
     *
     * ⚠⚠ **Nullable**, and it must stay that way: a [CustomModels] entry has no
     * builds at all, and this was `builds.first()` — which threw from the
     * delete confirmation the moment an imported model could be deleted. A
     * caller that wants a download size has to handle "there isn't one".
     */
    val best: Build? get() = builds.firstOrNull()

    fun url(b: Build): String = (b.archiveBase ?: baseUrl) + b.archive

    /**
     * ⭐⭐ Where this model's files are: [home] if it has one; else this app's own folder — unless
     * that copy is not complete and Local Dream's is ([LocalDreamModels], used in place).
     * ⚠ Our own copy wins whenever it is complete, and an incomplete one of ours with no complete
     * Local Dream copy stays ours, so Repair and Delete still act on our folder.
     */
    fun dir(context: Context): File {
        home?.let { return File(it) }
        val own = ownDir(context)
        if (missingIn(own, active).isEmpty()) return own
        val ld = LocalDreamModels.dirFor(id) ?: return own
        return if (missingIn(ld, active).isEmpty()) ld else own
    }

    /** ⚠ This app's folder for the model, whether or not the files are there. */
    fun ownDir(context: Context): File = File(ModelCatalog.root(context), id)

    /** ⭐ Its files are Local Dream's — shown as such, used in place, never deleted from here. */
    fun fromLocalDream(context: Context): Boolean = LocalDreamModels.owns(dir(context))

    /**
     * Required files that are absent — i.e. why the backend cannot start.
     *
     * ⭐⭐ …unless ANOTHER build this phone's NPU runs is whole in the folder (the user, 2026-11-14: "why is it asking
     * for repair when I turn it off"). Klein 4B installed with the GPU switch on holds only the Q4_0 GGUF; switched off,
     * the S25's build is the FP8 and Repair wanted 4 GB, while its NPU runs that Q4_0 as it is (the v73 build). The
     * backend loads whichever DiT file is there (`dit.gguf` first). ⚠ Not on the GPU route: the Adreno runs Q4_0 only,
     * so an FP8 left from the NPU is no stand-in there. ⚠ [reclaimObsolete] asks [missingPreferred], so a stand-in is
     * never deleted as "the other build".
     */
    fun missing(context: Context): List<String> {
        val d = dir(context)
        // ⚠ Krea 2 Turbo with an edit installed: every file of it is on the phone and nobody installed it. Its folder says that somebody did, so
        // Delete can take it away again and a launch finds one. ⚠ Not MOSS: its modes are one card, and the launch makes the folder.
        if (!d.isDirectory && MossModes.groupOf(id) == null && ModelCatalog.weightsGroup(id) != null) return active.map { it.name }
        // ⭐ The small decoder alone is no reason for Repair: the launch fetches it ([DitGpu.launchTinyDecoder]) and decodes with the full one meanwhile.
        val want = missingIn(d, filesHere(d)).let { if (it == listOf(ModelCatalog.QWEN21_TAE.name)) emptyList() else it }
        val caps = DeviceProbe.caps()
        // ⭐ An older Snapdragon's model is whole without the GPU's file: its card offers that one ([updateBytes]).
        if (GpuSteps.beside(this, caps) && CustomModels.DIT_GGUF !in want) return want - DIT_WEIGHTS
        if (want.isEmpty() || !isDit || builds.size < 2 || DitGpu.runs(this) && !keptHere(caps)) return want
        // ⚠ A build made for this chip has no stand-in: the other one lacks the small decoder, and only that is fetched (31 MB).
        if (chipBlocked(caps) || buildFor(caps)?.fp16WrongOnly == true) return want
        val standIn = builds.firstOrNull { b ->
            b.files.isNotEmpty() && b.files != active && (keptHere(caps) || b.runsOn(caps)) && missingIn(d, b.files).isEmpty()
        }
        return if (standIn != null) emptyList() else want
    }

    /** ⭐ What the build this phone PREFERS lacks, with no stand-in: what [reclaimObsolete] waits for. */
    fun missingPreferred(context: Context): List<String> = missingIn(dir(context), active)

    /**
     * ⭐ What Update downloads: the files of the newer build ([offersUpdate]) where an older build of ours is installed and works.
     * 0 = nothing to offer. ⚠ A person's own GGUF is no older build ([missingIn] takes it as it is), so it is never offered over.
     */
    fun updateBytes(context: Context): Long {
        val gpu = GpuSteps.beside(this)
        if (!offersUpdate && !gpu || !installed(context) || fromLocalDream(context)) return 0L
        val lacks = missingPreferred(context) + (if (gpu && !GpuSteps.made(dir(context))) listOf(DIT_WEIGHTS) else emptyList())
        return active.filter { it.name in lacks }.sumOf { it.bytes }
    }

    private fun missingIn(d: File, wanted: List<RemoteFile>): List<String> {
        // ⚠⚠ A plain-file package is downloaded IN PLACE, so an interrupted
        // download leaves a real file of the right name and the wrong size.
        // Existence alone would call a half-fetched 4 GB DiT installed.
        if (wanted.isNotEmpty()) {
            // ⭐⭐⭐ **…unless the user brought their own DiT weights.**
            //
            // ⭐⭐ A DiT family loads a plain `.safetensors` at run time — there
            // is no context binary and no conversion (`docs/ROADMAP.md` §2b) — so
            // swapping [DIT_WEIGHTS] for a community fine-tune of the same
            // architecture is a supportable thing to do. The exact-size check
            // above is what stops it: any other file reads as "not installed"
            // forever and the Run is refused before the engine sees it.
            //
            // ⚠⚠ The marker is the whole mechanism, and it is deliberately
            // NOT "skip the check when the size differs". That would quietly
            // accept a half-downloaded 6 GB file, which is the exact failure the
            // check exists for. A marker is written on purpose, by an import or
            // by hand, and says *this one file is mine now*.
            //
            // ⚠ The other files keep their exact sizes unless they are a GGUF its
            // header proves whole (below): the VAE and tokenizer are OURS, shared by
            // every model of the family; a text encoder does get swapped by users.
            // ⭐⭐ …and a GGUF of another size that its own header proves whole
            // ([GgufHeader.isComplete]): users do replace the text encoder after all
            // (Telegram #6290, #6310: a modified `llm.gguf` read "missing, repair 0 MB").
            // ⚠ The proof is the header, not the size: a half-download still ends short.
            val byo = File(d, BRING_YOUR_OWN).exists()
            return wanted.filter {
                val f = File(d, it.name)
                val len = f.length()
                when {
                    byo && it.name == DIT_WEIGHTS -> len <= 0L
                    len == it.bytes -> false
                    // ⭐ A part the donor model holds whole ([partsFrom]).
                    borrows(d, it) -> false
                    // ⚠⚠ Audit A06-1: …but not the model's own DiT in ANOTHER build's size. The header rule has no name
                    // test, so the NPU's Q8_0 `dit.gguf` passed for the GPU route's Q4_0: no download was offered and
                    // the Adreno rendered with weights the catalogue measured as wrong there. [missing]'s stand-in
                    // rule still calls it installed off the GPU route. ⚠ The Q4_0 then downloads OVER `dit.gguf`:
                    // back on the NPU the Q4_0 stands in, and the Q8_0 is gone until a repair.
                    // ⚠ …nor in the size another mode came with: Full refuses the older weights, whatever folder they are in.
                    it.name == CustomModels.DIT_GGUF && MossModes.all(this).flatMap { m -> m.builds }.any { b -> b.files.any { o -> o.name == it.name && o.bytes == len } } -> true
                    it.name.endsWith(".gguf", ignoreCase = true) && len > 0L -> !GgufHeader.isComplete(f)
                    else -> true
                }
            }.map { it.name }
        }
        // ⭐⭐⭐ A DiT package may keep its shared parts BESIDE the models.
        //
        // ⚠⚠⚠ This must agree with the backend, which resolves the same three
        // files the same way (`ditFile()` in `main.cpp`, `backend-patches/010`).
        // Two answers here is the worst outcome available: the app calls a
        // model installed and the backend cannot open it, or the reverse hides
        // a model that would have run.
        // ⚠ DiT only. An SD model whose own tokenizer went missing must read
        // as broken, not borrow one.
        val shared = File(d.parentFile, CustomModels.DIT_SHARED)
        // ⭐ …or the donor's folder ([partsFrom]): a MOSS import beside the built-in (`CustomModels.PARTS_FROM_FILE`).
        val donor = donorDir(d)
        return requiredFiles.filter {
            !File(d, it).exists() && !(usesDitShared && File(shared, it).exists()) &&
                !(donor != null && File(donor, it).isFile) &&
                // ⭐ …or a reference to an identical copy ([SharedFiles]).
                SharedFiles.target(d, it) == null
        }
    }

    /**
     * ⚠ Whether [CustomModels.DIT_SHARED] may stand in for a missing part. NOT
     * a package with [ownDitParts]: the shared parts are FLUX.2/Z-Image's
     * Qwen3-4B encoder and VAE, and the backend reads Qwen's and Krea 2's own
     * directory only (`backend-patches/013`, `014`) — the two answers must be
     * the same one.
     */
    private val usesDitShared: Boolean get() = isDit && !ownDitParts

    companion object {
        /** The DiT weights inside a DiT package — the one file a user may replace. */
        const val DIT_WEIGHTS = "dit.safetensors"

        /**
         * ⭐ Present in a model directory: [DIT_WEIGHTS] here is the user's, so
         * its size is not ours to check. Empty; only its existence means anything.
         */
        const val BRING_YOUR_OWN = "custom-dit"
    }

    /**
     * Whether the extractor keeps an archive entry of this basename.
     *
     * ⚠ Per-spec rather than one catalogue-wide rule, for the same reason
     * [requiredFiles] is. ⚠ `vae_encoder.bin` is kept although it is not in
     * every family's REQUIRED list upstream: img2img is a graph edge here.
     *
     * ⭐ Resolution patches are kept although v1 cannot use them (§5.2 pins one
     * context key, and `--patch` binds at backend launch). They are ~80 MB
     * against a ~1.2 GB install; the alternative when resolution support lands
     * is re-downloading a gigabyte to obtain them. ⚠ SDXL has none — its graphs
     * are compiled at a fixed 1024.
     *
     * ⚠⚠ [IpAdapter.TARGETS_FILE] too — the Swap v2 marker is OPTIONAL (a v1 model
     * installs without it), so it is not in [requiredFiles], and the first v2
     * download dropped it here: the model installed, rendered, and refused every
     * reference picture as "converted before IP-Adapter" (2026-09-30, the phone).
     */
    fun wanted(name: String): Boolean =
        name in requiredFiles || name == "vae_encoder.bin" || name.endsWith(".patch") ||
            // ⚠ An empty file: without it a v-prediction model is run as an ordinary one and draws noise.
            name == IpAdapter.TARGETS_FILE || name == ModelFeatures.FILE || name == BackendProcess.V_PRED_MARKER

    fun installed(context: Context): Boolean = missing(context).isEmpty()

    /**
     * ⭐ Some of its files are here and some are not — a model damaged or
     * half-moved, not one never downloaded. ⚠ `.part` files do not count: a
     * download that never finished is still "not installed".
     */
    fun partial(context: Context): Boolean =
        !installed(context) &&
            dir(context).listFiles().orEmpty().any { it.isFile && !it.name.endsWith(".part") && it.length() > 0 }

    /**
     * ⭐⭐ What a Download or Repair will FETCH. A plain-file package (the DiT
     * families) fetches only what is absent or short — [ModelInstaller] skips
     * a file already at full size; an archive is fetched whole, because it is
     * one zip. The user's call, 2026-09-27: repair names what is missing and
     * keeps the whole-archive download.
     */
    fun fetchBytes(context: Context, build: Build?): Long =
        if (active.isNotEmpty()) {
            // ⚠⚠ The installer's own list and folder ([toFetch], [ownDir]): summing every [active]
            // file against [dir] counted the parts a donor lends ([partsFrom]), so MOSS Base beside SFT
            // promised ~5.6 GB more than it fetched, and the free-space story disagreed with the bar.
            val own = ownDir(context)
            // ⭐ Less what a stopped download holds: it goes on from there, and a window offered all of it again.
            val list = toFetch(context)
            list.sumOf { f ->
                val out = File(own, f.name)
                // ⚠ A converted file's `.part` is the conversion's: what is downloaded is its source, larger than the file it becomes.
                if (f.convert == null) ModelInstaller.toFetch(f, out)
                else if (out.isFile && out.length() == f.bytes || list.sharesDownload(f, own)) 0L
                else (f.sourceBytes - ModelInstaller.partialBytes(ModelInstaller.sourceOf(File(own, f.source)))).coerceAtLeast(0L)
            }
        } else build?.let { (it.bytes - ModelInstaller.partialBytes(archiveOf(context, it))).coerceAtLeast(0L) } ?: 0L

    private fun archiveOf(context: Context, build: Build) = File(ModelCatalog.downloads(context), build.archive)

    /**
     * ⭐ A download of this model was stopped and goes on where it stopped: nothing is damaged. ⚠ Not [partial], which the cards read
     * for "Incomplete" and for Delete.
     */
    fun unfinished(context: Context, build: Build?): Boolean =
        !installed(context) && (ownDir(context).list().orEmpty().any { ModelInstaller.isPartial(it) } ||
            // ⚠ A source that is whole waits for its conversion: not a partial file, and nothing is damaged.
            active.any { it.convert != null && ModelInstaller.sourceOf(File(ownDir(context), it.source)).isFile } ||
            active.isEmpty() && build != null && ModelInstaller.partialBytes(archiveOf(context, build)) > 0)

    /**
     * Whether this model's `unet.bin` is a 512 base that resolution patches
     * apply to.
     *
     * ⚠ SDXL's graphs are compiled at a fixed 1024 and ship no patches at all;
     * ControlNet is a frozen 512 graph. Only the SD 1.5 NPU builds take one —
     * the 9-channel inpaint UNet included, which the backend patches exactly
     * as it does `sd15npu`.
     */
    val servesPatches: Boolean
        get() = (backendType == ModelCatalog.SD15_NPU || backendType == ModelCatalog.SD15_NPU_INPAINT) &&
            // ⚠ Swap launches as `sd15npu` too, and its template ships no patches.
            family != Family.SD15_SWAP

    /**
     * ⭐ Families whose graphs are frozen at one square size and which reach a
     * non-1:1 output through [ModelCatalog.aspectTarget] instead of a patch.
     *
     * ⚠ The backend's own condition is `sdxl || anima`, and it *forces* the
     * canvas for both — so this is the set for which a size widget is a lie and
     * an aspect chip is the truth.
     */
    val fixedCanvas: Boolean
        get() = family == Family.SDXL || family == Family.SDXL_SWAP || family == Family.ANIMA

    /**
     * ⭐⭐ The patch file [res] needs, or null when it needs none.
     *
     * ⚠⚠ **Null is ambiguous on its own and the caller must not treat it as
     * "fine, carry on".** It means either "this is the 512 base" or "this model
     * takes no patches" — both legitimate — but a patch that is *wanted and
     * absent* must NOT reach here as null. [missingPatch] is the question a
     * launch has to ask; upstream and DreamUI both answer it with a warning and
     * a silent fall back to 512, which is the same wrong-size-reported-as-success
     * shape `SDXL_NPU_RES` documents.
     */
    fun patchFor(context: Context, res: Res): File? {
        if (!servesPatches) return null
        // ⭐ The base 512² takes the 231-token graph when the export carries it (backend 062 reads its
        // contract from the patch's name). ⚠ Not [missingPatch]: it is optional, never a refusal.
        val name = res.patchName ?: longPromptPatch ?: return null
        return File(dir(context), name).takeIf { it.exists() }
    }

    /** The patch [res] needs and does not have, or null when the launch can proceed. */
    fun missingPatch(context: Context, res: Res): String? {
        if (!servesPatches) return null
        val name = res.patchName ?: return null
        return name.takeIf { !File(dir(context), it).exists() }
    }

    /**
     * ⭐ The resolutions this model can actually serve **right now**.
     *
     * ⚠⚠ **Discovered from the files on disk, not declared.** Offering a size
     * whose patch is absent would launch the backend against a `unet.bin` that
     * cannot serve it, and upstream's answer to that is a silent 512. A
     * checkpoint whose archive shipped fewer patches therefore offers fewer
     * sizes instead of offering one that fails — the same reasoning
     * [DeviceProbe]-gated builds use, applied to graph shapes.
     *
     * ⚠ Before install this is just [native]: there are no files to scan yet.
     *
     * ⚠⚠⚠ **A LIST, and a DiT model's answer is not one** — ask [serves]
     * instead of this whenever the question is "can it render X". A DiT size is
     * a request field on a 64-px grid, so its legal set is 625 pairs; this
     * returns [native] alone for that family, which is the one size a caller
     * wanting a representative can use. Enumerating the grid here would put 625
     * chips in a dropdown and 625 lines in `res_list`.
     */
    fun availableResolutions(context: Context): List<Res> {
        // ⭐⭐ A DiT model serves every pair on its grid and needs no file for
        // any of them: the size is a request field, not a `--patch`
        // ([backendContextKey]). ⚠ [native] is untouched — it stays
        // [ModelCatalog.DIT_RES], because that is what the context key is
        // pinned to and what a new node is born at.
        // ⭐ ...except a [fixedSizes] DiT, which serves exactly its list.
        if (isDit) return if (fixedSizes) resolutions else listOf(native)
        if (!servesPatches) return resolutions
        val found = dir(context).listFiles().orEmpty()
            .filter { it.isFile }
            .mapNotNull { Res.fromPatch(it.name) }
        return (listOf(ModelCatalog.SD15_NPU_RES) + found)
            .distinct()
            .sortedWith(compareBy({ it.area }, { it.width }))
    }

    /**
     * ⭐⭐⭐ **Can this model render [res]? — the ONE authority**, asked by the
     * size control, the harness op, the workflow-adopt path and
     * [SelectedModel.setRes].
     *
     * ⚠⚠ It exists because the two families answer by different *kinds* of
     * rule: a patched family serves a LIST discovered on disk, a DiT family
     * serves a GRID computed by arithmetic. Five call sites each testing
     * `res in availableResolutions(ctx)` was fine while every family answered
     * with a list; the moment one of them stopped, that idiom refused every
     * legal DiT size but one. ⇒ Ask this, never the list.
     */
    fun serves(context: Context, res: Res): Boolean =
        if (isDit && !fixedSizes) ModelCatalog.ditMax(family).let { m -> ModelCatalog.ditSupported(res.width, m) && ModelCatalog.ditSupported(res.height, m) } &&
            ModelCatalog.ditAreaFits(family, res.width, res.height)
        else res in availableResolutions(context)

    /**
     * ⭐ What to tell someone whose size was refused — the same split as
     * [serves], so a refusal never reads like a list the user could have
     * picked from when the real rule is a range.
     */
    fun sizesServedText(context: Context): String =
        if (isDit && !fixedSizes) "any size ${ModelCatalog.DIT_MIN}–${ModelCatalog.ditMax(family)} in ${ModelCatalog.DIT_STEP}-pixel steps" +
            (ModelCatalog.ditMaxPixels(family)?.let { ", up to ${it / 1_000_000.0} megapixels" } ?: "")
        else availableResolutions(context).joinToString(", ")

    /** What this model occupies on disk, or 0 when it is not installed. ⚠ Not a half download beside it: [loadedBytes] counts from this. */
    fun bytesOnDisk(context: Context): Long =
        dir(context).walkTopDown().filter { it.isFile && !ModelInstaller.isPartial(it.name) }.sumOf { GpuSteps.onDisk(it) }

    /**
     * ⭐⭐⭐ **What a LAUNCH of this model brings into memory** — which is
     * not what its directory occupies.
     *
     * ⚠⚠⚠ The two differ by 2.6 GB for an IMPORTED DiT package, and that
     * gap is enough to flip a decision. Measured 2026-09-21: a bring-your-own
     * Z-Image holds only `dit.safetensors` (6.16 GB) in its own directory and
     * borrows the text encoder, VAE and tokenizer from [CustomModels.DIT_SHARED],
     * so [bytesOnDisk] reported 6.16 GB where the built-in reports 8.76 GB. The
     * residency gate releases a checkpoint over 65% of device RAM — 7.6 GB on
     * an 11.7 GB phone — so the built-in was released between runs and the
     * import, which loads exactly the same weights, was not. **Second run:
     * killed by lmkd while preparing the 5.87 GB of params.** The shared
     * directory saved disk and quietly lied about memory.
     *
     * ⚠ [bytesOnDisk] is still the right answer for "what does this occupy"
     * and "what would deleting it free" — the two questions are genuinely
     * different here, so they are two functions rather than one compromise.
     *
     * ⚠⚠ Counts a shared part only when this model does NOT have its own
     * copy, matching how the backend resolves each file (`ditFile()` in
     * `main.cpp`, `backend-patches/010`) and how [missing] decides it is there.
     */
    fun loadedBytes(context: Context): Long {
        if (GpuSteps.wants(this)) return GpuSteps.loadedBytes(this)
        val d = dir(context)
        // ⭐ Where both ways lie in one folder, a launch takes one of them. ⚠ Whether the GPU's is used or not: refused, or with a pick under "Runs on", its files stay.
        val two = id in GpuSteps.IDS && File(d, CustomModels.DIT_GGUF).isFile
        if (two && GpuSteps.besideNow && BackendProcess.launchedKey?.model == id) return GpuSteps.loadedBytes(this)
        val own = bytesOnDisk(context) - (if (two) GpuSteps.besideOnDisk(d) + ModelInstaller.sourceOf(File(d, CustomModels.DIT_GGUF)).length() else 0L)
        // ⚠⚠ …and a part the DONOR lends ([partsFrom], the same [borrows] rule [missingIn] and
        // [toFetch] use): MOSS Base beside SFT reads SFT's 5.38 GB `llm.gguf`, and counting only
        // its own folder told the residency gate ~4.4 GB for a ~10 GB load (Wan Fun's umT5 alike).
        // ⚠ A custom spec has no [active] files to match by url: a MOSS import counts what its folder lacks and the donor holds.
        // ⭐ A referenced part ([SharedFiles]) loads like an own one: one copy on disk, one per model in RAM (§2).
        val lent = if (isCustom) requiredFiles.filter { !File(d, it).exists() }
            .sumOf { n -> (SharedFiles.target(d, n) ?: donorDir(d)?.let { File(it, n) })?.length() ?: 0L }
            else active.filter { borrows(d, it) }.sumOf { f -> (SharedFiles.target(d, f.name) ?: lenderOf(d, f))?.length() ?: 0L }
        if (!usesDitShared) return own + lent
        val shared = File(d.parentFile, CustomModels.DIT_SHARED)
        return own + lent + requiredFiles
            .filter { !File(d, it).exists() && SharedFiles.target(d, it) == null }
            .sumOf { File(shared, it).length() }
    }
}
