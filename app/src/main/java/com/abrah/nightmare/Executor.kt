package com.abrah.nightmare

import android.util.Log
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch

/**
 * The executor: a topologically ordered walk of a [Graph] that runs only the
 * nodes whose result it does not already have.
 *
 * ⭐ This is the difference between a node graph and a preset picker with wires
 * (docs/ARCHITECTURE.md §4). `/sample` was already content-addressed and `/handles`
 * already reported what was resident; nothing consulted either, so re-running
 * an unchanged node re-rendered it.
 *
 * ⚠⚠ The cache is TWO facts, not one, and both are required:
 *
 *  1. the app's `key -> value` memory, which survives as long as this object;
 *  2. `GET /handles`, which says whether the backend still holds the tensor
 *     that value names.
 *
 * Trusting (1) alone serves a handle the backend no longer has -- after a
 * restart, an idle release, or an eviction -- and `/vae_decode` answers that
 * with an error rather than with a wrong picture, so the failure is at least
 * loud. Trusting (2) alone cannot work at all: the executor never computes a
 * backend handle id, it only remembers one. ⇒ [prune] is what joins them, and
 * `graph` pass D on the device is the check that it is really consulted -- a
 * pure in-app cache passes every other pass identically.
 */

/** What happened to one node in one run. */
enum class Outcome { RAN, CACHED, FAILED, BLOCKED }

/**
 * ⭐⭐ A node that cannot run until a PERSON does something — thrown, not
 * returned, and reported as [Outcome.BLOCKED] with no graph error.
 *
 * ⚠⚠ The chaining rule (`docs/ARCHITECTURE.md`, "Chains through a node a person
 * must act on"): an inpaint fed a GENERATED picture has nothing to repaint
 * until someone paints on that picture, so everything upstream runs and is
 * cached, this node stops with the reason, and the next Run carries on.
 * ⚠ Not a failure: nothing went wrong, and a red run bar would say it had.
 */
class NeedsInput(message: String) : Exception(message)

/**
 * ⭐ A node that needs a DOWNLOAD it only discovered while running (a ControlNet's estimator reading a photo,
 * the Pose Detector for Motion transfer): the run fails as usual and the canvas offers the download in its
 * missing-model popup (the user's call, 2026-10-16: "always ask to download with a popup").
 * [tool] is `pose`, `depth`, or a Models, Tools row key (a ControlNet id, `ip_<adapter>`).
 */
class NeedsDownload(val tool: String, message: String) : Exception(message) {
    companion object {
        const val POSE = "pose"
        const val DEPTH = "depth"
        /** ⭐ Fix faces / Fix hands' detector ([com.abrah.nightmare.detail.PartDetector]). */
        const val DETAILER = "adetailer"
        /** ⭐ Face edit's LivePortrait set ([com.abrah.nightmare.portrait.LivePortrait]). */
        const val LIVEPORTRAIT = "liveportrait"
        /** ⭐ Smooth motion's IFRNet set ([com.abrah.nightmare.npu.FrameInterp]). */
        const val INTERP = "ifrnet"
        /** ⭐ Motion transfer's whole-body pose, DWPose ([com.abrah.nightmare.pose.WholeBodyPose]). */
        const val WHOLE_BODY = "dwpose"
        /** ⭐ The same download for the openpose ControlNet, which also needs its people finder ([com.abrah.nightmare.pose.WholeBodyPose.readsPictures]). */
        const val WHOLE_BODY_PICTURE = "dwpose-picture"
        /** ⭐ The Auto Segmenter and Segment Anything 2.1, for a person's own body ([OwnBody]). */
        const val PARSER = "atrparse"
        const val SEGMENTER = "sam2"
        /** ⭐ Anima's character reference ([com.abrah.nightmare.SnapRef]). */
        const val SNAPREF = "snapref"
        /** ⭐ …and MOSS-Image's ([com.abrah.nightmare.MossSnapRef]). */
        const val SNAPREF_MOSS = "snapref-moss"
        /** ⭐ Remove background's BiRefNet ([com.abrah.nightmare.segment.Cutout]). */
        const val CUTOUT = "cutout"
        /** ⭐ The content filter's OpenNSFW2 ([com.abrah.nightmare.ContentFilter]), when the filter is on. */
        const val FILTER = "nsfwfilter"
        /** ⭐ Music's ACE-Step 1.5 weights ([com.abrah.nightmare.music.MusicModel]). */
        const val MUSIC = "acestep"
        /** ⭐ Music's XL DiT ([com.abrah.nightmare.music.MusicModel.XL_DIT]), an add-on beside [MUSIC]. */
        const val MUSIC_XL = "acestep_xl"
        /** ⭐ Music's YuE2 3B ([com.abrah.nightmare.music.MusicModel.YUE_FILES]). */
        const val MUSIC_YUE = "yue2"
        /** ⭐ YuE2's VAE alone ([com.abrah.nightmare.music.MusicModel.YUE_VAE_FILES]): all an imported YuE2 needs. */
        const val MUSIC_YUE_VAE = "yue2-vae"
        /** ⭐ YuE2 covers' transcriber and its audio encoder ([com.abrah.nightmare.music.MusicModel.COVER_FILES]). */
        const val MUSIC_COVER = "yue2-cover"
        /** ⭐ Music's ACE-Music V1 Flash ([com.abrah.nightmare.music.MusicModel.FLASH_FILES]), its own folder. */
        const val MUSIC_FLASH = "ace-music-flash"
        /** ⭐ A music engine alone ([com.abrah.nightmare.music.MusicEngine.MUSIC], [com.abrah.nightmare.music.MusicEngine.FLASH_PACK]): the models are here. */
        const val MUSIC_ENGINE = "music-engine"
        const val MUSIC_FLASH_ENGINE = "flash-engine"
        /** ⭐ Image to 3D's TRELLIS.2 ([com.abrah.nightmare.three.Trellis]). */
        const val OBJECT = com.abrah.nightmare.three.Trellis.ID
    }
}

/** ⭐ A result the content filter hid ([ContentFilter]): its node FAILS with [message], and nothing is cached or shown. */
class ContentBlocked(message: String) : Exception(message)

data class NodeRun(
    val id: String,
    val type: String,
    val outcome: Outcome,
    val ms: Long,
    val detail: String,
    /** ⭐ A [Outcome.BLOCKED] that waits for the person ([NeedsInput]), itself or a node before it: nothing went wrong. */
    val waits: Boolean = false,
    /** ⚠ False: it left a step out on something its settings do not hold ([NodeCtx.dontCache]), so the same Run may give something else. */
    val repeats: Boolean = true,
)

data class GraphRun(
    val runs: List<NodeRun>,
    val outputs: Map<String, Value>,
    val totalMs: Long,
    /** Non-null when the graph could not be run at all (bad shape, no backend). */
    val error: String? = null,
    /**
     * Cached values dropped this run because the backend no longer held them.
     * ⚠ Reported rather than logged internally: it is the only visible sign
     * that residency was consulted at all, and a run that pruned nothing looks
     * identical to one that never asked.
     */
    val prunedHandles: Int = 0,
    /** ⭐ The first node that stopped for a person ([NeedsInput]) — its id and why. */
    val waiting: Pair<String, String>? = null,
    /** ⭐ The download the first failing node asked for ([NeedsDownload.tool]), for the canvas's popup. */
    val missing: String? = null,
) {
    val ran get() = runs.count { it.outcome == Outcome.RAN }
    val cached get() = runs.count { it.outcome == Outcome.CACHED }
    val failed get() = runs.count { it.outcome == Outcome.FAILED }
}

/**
 * The backend, as the executor sees it.
 *
 * ⚠ An interface only so the executor can be tested on the JVM without a phone,
 * an NPU or a 1.2 GB checkpoint. It is NOT an abstraction layer over transports:
 * [BackendHost] is the one real implementation and the ops it wraps mirror
 * `backend-patches/003-op-endpoints.patch` one-for-one.
 */
interface OpHost {
    /** Resident handle ids, or null when the backend could not be asked. */
    suspend fun residentHandles(): Set<String>?

    /**
     * ⚠⚠ **No prompt.** The text lives in `encode_text` and reaches the
     * sampler as [condHandle] -- ComfyUI's shape, where a KSampler takes
     * CONDITIONING and has no text field at all. `/sample` is still the FUSED
     * op and its JSON still carries a prompt string (docs/ARCHITECTURE.md §3),
     * so the empty one goes on at the wire boundary in [BackendHost] rather
     * than here: this interface is what a NODE may ask for, and a node may no
     * longer ask for text.
     */
    suspend fun sample(
        steps: Int,
        cfg: Double,
        seed: Int,
        width: Int,
        height: Int,
        /** Non-null for img2img: start from this latent instead of from noise. */
        latentHandle: String? = null,
        denoise: Double = 0.6,
        /**
         * ⚠ Which sampler. Defaults to the backend's own so a caller that does
         * not care cannot accidentally change anyone's output.
         */
        scheduler: String = ModelCatalog.DEFAULT_SCHEDULER,
        /** The conditioning the graph encoded. Required by the sampler. */
        condHandle: String,
        /**
         * ⭐ `w:h` for a fixed-canvas family, or null for the plain square.
         *
         * ⚠ NOT a size. It asks the backend to paint a centered rectangle of
         * that shape into the canvas it was launched with; the canvas, and so
         * the context key, is unchanged (`ModelCatalog.aspectTarget`).
         */
        aspect: String? = null,
        /** ⭐ An inpaint node's picture + mask, PNG — see `Ops.sample`. */
        inpaintImage: ByteArray? = null,
        inpaintMask: ByteArray? = null,
        /** ⭐ SD 1.5 Swap's LoRA / ControlNet ([Ops.TemplateInputs]); null for every other model. */
        template: Ops.TemplateInputs? = null,
        /** ⭐ A1111's variation seed ([Ops.Variation]); null = the seed alone. */
        variation: Ops.Variation? = null,
        onProgress: (Ops.Progress) -> Unit,
    ): Ops.Result<Ops.Sampled>

    suspend fun vaeDecode(latentHandle: String, width: Int, height: Int): Ops.Result<Ops.Decoded>

    /**
     * ⭐ The whole render in one call — see `Ops.generate`. Only the DiT
     * families take this path. ⚠ Defaulted to a refusal so a host that does not
     * serve it (every test fake written before it) says so by name.
     */
    suspend fun generate(
        prompt: String, negative: String, steps: Int, cfg: Double, seed: Int,
        width: Int, height: Int, imagePng: ByteArray?, denoise: Double,
        /** ⚠ Klein's masked redraw only; the backend refuses a mask with no image. */
        maskPng: ByteArray? = null,
        /** ⚠ Klein's edit references, at their own aspect ratios. */
        referencePngs: List<ByteArray> = emptyList(),
        /** ⭐ See `Backend.generate` — DiT only. */
        loras: List<Pair<String, Double>> = emptyList(),
        onProgress: (Ops.Progress) -> Unit,
        /** ⭐ The engine's sampler by name ([ModelCatalog.DIT_SAMPLERS]); null = the backend's Euler. */
        scheduler: String? = null,
        /** ⭐ Anima's depth picture ([AnimaControl]). */
        control: DepthControl? = null,
    ): Ops.Result<Ops.Decoded> = Ops.Result.Err(501, "this host cannot run a whole-render model")

    /**
     * ⭐ UltraFix — Local Dream's tiled repair of [png] at its own size ([UltraFix]), through
     * `/generate`. The sampler's Hires fix runs it after its ×2 upscale. Refused by default, as
     * [generate] is, so an old fake says so by name.
     */
    suspend fun ultrafix(
        png: ByteArray, width: Int, height: Int,
        prompt: String, negative: String, steps: Int, cfg: Double, seed: Int, denoise: Double,
        tileSize: Int, scheduler: String,
        onProgress: (Ops.Progress) -> Unit,
    ): Ops.Result<Ops.Decoded> = Ops.Result.Err(501, "this host cannot run UltraFix")

    /** ⭐ Wan 2.2 video — see `Ops.video`. Refused by default, as [generate] is. */
    suspend fun video(
        prompt: String, negative: String, width: Int, height: Int, frames: Int, fps: Int,
        seed: Long, steps: Int, sampleMethod: String, sigmas: List<Double>, tilingArgs: String,
        out: String, startPng: ByteArray?, loras: List<Pair<String, Double>>,
        onProgress: (Ops.Progress) -> Unit, vaeTileSize: Int = 0,
        /** ⭐ Wan Fun Control: an NMV1 control video's path, and the reference picture (backend 033). */
        controlVideo: String? = null, refPng: ByteArray? = null,
        /** ⭐ See [Ops.video]. */
        flowShift: Double? = null, keepLatents: String? = null, continueLatents: String? = null,
    ): Ops.Result<Ops.Clip> = Ops.Result.Err(501, "this host cannot run a video model")

    /**
     * ⚠ **mask = 1 takes [b]**, matching `/generate`'s own per-step blend where
     * the mask means "repaint". Blending the other way round produces a
     * plausible picture with the wrong region replaced and raises nothing.
     */
    suspend fun latentBlend(a: String, b: String, maskPng: ByteArray): Ops.Result<Ops.Blended>

    suspend fun vaeEncode(png: ByteArray, seed: Int, width: Int, height: Int): Ops.Result<Ops.Sampled>

    suspend fun encodeText(prompt: String, negative: String): Ops.Result<Ops.Cond>

    /**
     * ⭐⭐ 4x a picture, through the upscaler weight file at [upscalerPath].
     *
     * ⚠⚠ **Takes a PATH, not bytes, and it is the only op here that does.** The
     * backend opens the file itself, so a 24 MB weight never crosses the wire —
     * and, more importantly, the upscaler is loaded per request and freed after,
     * so this op joins no context key and forces no relaunch. `Upscalers.kt`
     * has the whole table of how an upscaler differs from a checkpoint.
     */
    suspend fun upscale(
        rgb: ByteArray,
        width: Int,
        height: Int,
        upscalerPath: String,
    ): Ops.Result<Ops.Upscaled>

    /** ⭐ The same through the diffusion upscaler, at [factor] 2 or 4 and [creativity] 0 to 8, with its steps told as it goes. */
    suspend fun restore(
        rgb: ByteArray, width: Int, height: Int, upscalerPath: String, factor: Int, creativity: Int, onProgress: (Ops.Progress) -> Unit,
    ): Ops.Result<Ops.Upscaled> = Ops.Result.Err(-1, "this host has no diffusion upscaler")
}

/** The real one. */
object BackendHost : OpHost {
    override suspend fun residentHandles() = Ops.handles()

    override suspend fun video(
        prompt: String, negative: String, width: Int, height: Int, frames: Int, fps: Int,
        seed: Long, steps: Int, sampleMethod: String, sigmas: List<Double>, tilingArgs: String,
        out: String, startPng: ByteArray?, loras: List<Pair<String, Double>>,
        onProgress: (Ops.Progress) -> Unit, vaeTileSize: Int,
        controlVideo: String?, refPng: ByteArray?, flowShift: Double?,
        keepLatents: String?, continueLatents: String?,
    ) = Ops.video(
        prompt = prompt, negative = negative, width = width, height = height, frames = frames,
        fps = fps, seed = seed, steps = steps, sampleMethod = sampleMethod, sigmas = sigmas,
        tilingArgs = tilingArgs, out = out, startPng = startPng, loras = loras,
        onProgress = onProgress, vaeTileSize = vaeTileSize, controlVideo = controlVideo, refPng = refPng,
        flowShift = flowShift, keepLatents = keepLatents, continueLatents = continueLatents,
    )

    override suspend fun upscale(rgb: ByteArray, width: Int, height: Int, upscalerPath: String) =
        Ops.upscale(rgb, width, height, upscalerPath)

    override suspend fun restore(
        rgb: ByteArray, width: Int, height: Int, upscalerPath: String, factor: Int, creativity: Int, onProgress: (Ops.Progress) -> Unit,
    ) = Ops.restore(rgb, width, height, upscalerPath, factor, creativity, onProgress)

    override suspend fun sample(
        steps: Int, cfg: Double, seed: Int,
        width: Int, height: Int, latentHandle: String?, denoise: Double,
        scheduler: String, condHandle: String, aspect: String?,
        inpaintImage: ByteArray?, inpaintMask: ByteArray?,
        template: Ops.TemplateInputs?,
        variation: Ops.Variation?,
        onProgress: (Ops.Progress) -> Unit,
        // ⚠ Named, not positional. Ops.sample grew preview arguments BEFORE
        // onProgress, and a positional forward silently bound the callback to
        // the wrong parameter -- caught here only because the types happened to
        // disagree. Named arguments make the next insertion a non-event.
    ) = Ops.sample(
        // ⚠⚠ The empty prompt is not a placeholder for one nobody typed. The
        // backend requires the FIELD to be present (`Missing 'prompt'`), and
        // ignores its value entirely once `cond_handle` is set -- the supplied
        // conditioning replaces the CLIP encode outright
        // (backend-patches/002-pipeline-op-surface.patch). It still counts
        // towards the backend's own content-addressed key, where it is constant
        // and the cond TENSOR hash is what separates two renders.
        prompt = "", negative = "", steps = steps, cfg = cfg, seed = seed,
        width = width, height = height, latentHandle = latentHandle, denoise = denoise,
        scheduler = scheduler, condHandle = condHandle, aspect = aspect,
        inpaintImage = inpaintImage, inpaintMask = inpaintMask,
        template = template,
        variation = variation,
        onProgress = onProgress,
    )

    override suspend fun vaeDecode(latentHandle: String, width: Int, height: Int) =
        Ops.vaeDecode(latentHandle = latentHandle, width = width, height = height)

    override suspend fun generate(
        prompt: String, negative: String, steps: Int, cfg: Double, seed: Int,
        width: Int, height: Int, imagePng: ByteArray?, denoise: Double,
        maskPng: ByteArray?,
        referencePngs: List<ByteArray>,
        loras: List<Pair<String, Double>>,
        onProgress: (Ops.Progress) -> Unit,
        scheduler: String?,
        control: DepthControl?,
    ) = Ops.generate(
        prompt = prompt, negative = negative, steps = steps, cfg = cfg, seed = seed,
        width = width, height = height, imagePng = imagePng, denoise = denoise,
        maskPng = maskPng, referencePngs = referencePngs, loras = loras,
        onProgress = onProgress, scheduler = scheduler, pixels = true, control = control,
    )

    override suspend fun ultrafix(
        png: ByteArray, width: Int, height: Int,
        prompt: String, negative: String, steps: Int, cfg: Double, seed: Int, denoise: Double,
        tileSize: Int, scheduler: String,
        onProgress: (Ops.Progress) -> Unit,
    ) = Ops.generate(
        prompt = prompt, negative = negative, steps = steps, cfg = cfg, seed = seed,
        width = width, height = height, imagePng = png, denoise = denoise,
        ultrafix = true, tileSize = tileSize, scheduler = scheduler,
        onProgress = onProgress,
    )

    override suspend fun latentBlend(a: String, b: String, maskPng: ByteArray) =
        Ops.latentBlend(a = a, b = b, maskPng = maskPng)

    override suspend fun vaeEncode(png: ByteArray, seed: Int, width: Int, height: Int) =
        Ops.vaeEncode(png = png, seed = seed, width = width, height = height)

    override suspend fun encodeText(prompt: String, negative: String) =
        Ops.encodeText(prompt, negative)
}

/** ⭐ What a node says while it runs, by class ([NodeCtx]). */
sealed interface Said {
    data class Stage(val text: String) : Said
    /** [failed]: a part of the work broke, and the rest stands ([NodeCtx.failed]). */
    data class Note(val text: String, val failed: Boolean = false) : Said
    data class Alert(val text: String) : Said
    data class Paused(val celsius: Double?) : Said
    data class Part(val what: com.abrah.nightmare.canvas.Doing.Counted.What, val n: Int, val of: Int) : Said

    /** ⭐ A stretch of the node's work begins: [lastsMs] as measured, [restMs] of the node after it. Only their shares matter. */
    data class Stretch(val lastsMs: Long, val restMs: Long) : Said
}

/**
 * What a node gets to work with while it runs.
 *
 * ⚠ [android] is nullable so the executor can be tested with no Android at all.
 * A node that needs it says so by failing with a sentence, which is better than
 * a test suite that cannot construct the executor.
 */
class NodeCtx(
    val host: OpHost,
    val images: ImageStore,
    val android: android.content.Context? = null,
    val onProgress: (Ops.Progress) -> Unit,
    /** ⭐ A line for the full log only ([RunFacts], the report): nothing on screen moves for it. */
    val log: (String) -> Unit = {},
    /**
     * ⭐⭐ What is being done NOW, in the person's words, where nothing counts it ("finding the pose"): the status line
     * shows it until the next stage or count ([com.abrah.nightmare.canvas.RunFeed.stage]). Logged too.
     */
    val stage: (String) -> Unit = log,
    /**
     * ⭐⭐ The result is NOT what was asked for (a LoRA left out, an upscale made smaller): counted on the finished line and
     * listed in Info. ⚠ Not for advice, and not for what only the log needs. Logged too.
     */
    val note: (String) -> Unit = log,
    /** ⭐ A [note] because a part of the work FAILED and the result stands without it: shown where the person is too, with the share icon ([com.abrah.nightmare.ui.FailureNotice]). */
    val failed: (String) -> Unit = note,
    /** ⭐ About the phone or the next Run, not about this result: a toast ([BatteryHeat], a clip's kept frames). Logged too. */
    val alert: (String) -> Unit = log,
    /** ⭐ The engine waits for the battery to cool, at this many °C; null: it goes on. */
    val paused: (Double?) -> Unit = {},
    /** ⭐ The node begins part n of m, each with a count of its own: a face, a hand, a clip's part. */
    val part: (com.abrah.nightmare.canvas.Doing.Counted.What, Int, Int) -> Unit = { _, _, _ -> },
    /** ⭐ For the bar alone: what begins now takes so long, and so much of this node comes after it ([Said.Stretch]). */
    val stretch: (lastsMs: Long, restMs: Long) -> Unit = { _, _ -> },
    /**
     * ⭐⭐ Which of THIS node's output ports something downstream actually
     * reads.
     *
     * ⚠⚠ It exists for one real cost: `nd.clip_encode` produces two
     * conditionings, and the one the first frame needs requires `clipl`
     * (234 MB) to be mapped and executed. In an image-to-video graph nothing
     * consumes it, and paying for it anyway would undo the saving that makes
     * i2v the cheaper path (`docs/NEODRAGON.md` §8).
     *
     * ⚠ Empty means "nothing downstream", which is the honest answer for a
     * terminal node — a node must still produce its primary output, because
     * that is what the canvas draws.
     */
    val wanted: Set<String> = emptySet(),
    /**
     * ⭐ The types of every node upstream of this one. ⚠ For the chaining rule
     * ([NeedsInput]): an inpaint must know whether its picture was GENERATED,
     * which is a fact about the graph, not about the pixels.
     */
    val ancestorTypes: Set<String> = emptySet(),
    /** ⭐ Each sampler's fixed prompt as the run started ([PromptPrefix.of]), by node; null: read as it is now. */
    val fixed: Map<String, String>? = null,
    /**
     * ⭐ Load a different backend context from INSIDE a node — the executor's own switch, so its
     * idea of what is loaded moves with it and the next keyed node relaunches back. One user:
     * the sampler's Hires fix, whose UltraFix tiles need the model's square graph while the
     * render may have used a resolution patch (a 512 tile into a 512x768 graph is a SIGSEGV,
     * 2026-10-11). Null in tests and any runner that cannot switch.
     */
    val switchKey: (suspend (ContextKey) -> Boolean)? = null,
    /**
     * ⭐ A playable MP4 of what this node has made SO FAR, shown on its card while it carries on: a video in parts
     * plays each part as it lands, joined up to the latest (the user's ask, 2026-10-31). The node's result replaces it.
     * ⭐ Or a 3D object before it is repainted: after a Cancel it is what stays.
     */
    val onSoFar: (Value) -> Unit = {},
    /**
     * ⭐ Stops the loaded engine for a node that needs its memory; the next keyed node loads it again. Null where the rest
     * of the graph needs the engine as it is (something it holds, an upscale), or the runner cannot load one.
     */
    val freeEngine: (suspend () -> Unit)? = null,
    /**
     * ⭐ Puts an upscale-only backend in the loaded engine's place, for the diffusion upscaler ([UpscalerSpec.diffusion]): it needs the
     * NPU and the memory to itself. False: it did not start. The next keyed node loads its model again. Null where the graph still
     * holds something in the engine.
     */
    val ownUpscaler: (suspend () -> Boolean)? = null,
    /** ⭐ Which Outputs had their Upscale switched off since this Run began; null where nobody can. */
    val upscaleSwitch: UpscaleSwitch? = null,
) {
    /**
     * ⭐ Set by [dontCache]: this run's result must not be served again for the same params.
     *
     * ⚠ For a node that SKIPPED its step on something the params do not hold: a download not installed, a load that
     * failed. The cache key is params and inputs, so after the upscaler was installed the same request came back
     * in 46 ms with the un-hired picture and no warning (LIST-N4 item 37, S25, 1.6.287, 2026-11-10).
     * ⚠ Not every warning: the heat notes are on every hot run and would turn the cache off on a warm phone.
     */
    @Volatile var uncacheable = false
        private set

    fun dontCache() { uncacheable = true }
}

/** ⭐ A node that never asks the engine for anything. ⚠ An Output that enlarges does. */
internal fun runsWithoutEngine(n: Node): Boolean = when (n.type) {
    LoadImageNode.name, PromptNode.name, com.abrah.nightmare.segment.CutoutNode.name, com.abrah.nightmare.three.ObjectNode.name -> true
    MediaOutputNode.name -> !MediaOutputNode.autoUpscales(n)
    else -> false
}

/** App resources on-device; the exact English fallback keeps headless JVM graph tests context-free. */
internal fun NodeCtx.text(
    @androidx.annotation.StringRes id: Int,
    fallback: String,
    vararg args: Any,
): String = android?.getString(id, *args)
    ?: if (args.isEmpty()) fallback else String.format(java.util.Locale.ROOT, fallback, *args)

/**
 * A node type: what it costs to run, what backend it needs, and how to run it.
 *
 * ⚠ [version] is part of every cache key derived from this type. Bump it when
 * the implementation changes what the node produces, or the app keeps serving
 * outputs computed by code that no longer exists. A plugin node's version is
 * its plugin's, so a hot reload invalidates exactly its own outputs.
 */
interface NodeType {
    val name: String
    val version: String

    /**
     * What the canvas draws and what a wire may attach to.
     *
     * ⚠ Declared, not inferred from the graph. An input with nothing connected
     * still has to be visible -- that is the whole state a user is in before
     * they connect it.
     */
    val inputs: List<Port>

    /**
     * ⭐ The inputs [node] SHOWS: [inputs] unless a type grows its ports with its wires (a DiT edit's references,
     * [SdSampler.inputsFor]). ⚠ Drawing and sizing only; a wire into any declared port stays valid.
     */
    fun inputsFor(node: Node): List<Port> = inputs
    val outputs: List<Port>

    /** Groups nodes in the palette, and is the only thing that earns a hue (docs/UI.md §1). */
    val category: String

    /**
     * ⭐⭐ What the PALETTE calls this, when the stripped type name is not enough.
     *
     * ⚠⚠ The sampler fork of 2026-09-15 put FOUR entries in `generate` whose
     * stripped names are `sample`, `sample`, `inpaint`, `inpaint` — a list with
     * two identical rows and nothing to choose between them. Reported the same
     * day: *"why are there two sample in generate without any other desc?"*
     *
     * ⚠ Defaults to the stripped type name, so every other node and every plugin
     * is unchanged.
     */
    val paletteName: String get() = name.substringAfterLast('.').substringAfterLast(':')

    /** ⭐ One line under the palette row saying what it is FOR. Empty for none. */
    val about: String get() = ""

    /**
     * ⭐⭐ Which palette CARD this type belongs on, and the chip that picks it.
     *
     * ⚠ Types sharing a [paletteGroup] draw as ONE card whose chips are their
     * [paletteVariant]s — three families of the same job are one thing a person
     * wants, not three rows (the user's call, 2026-09-16). Defaults to the type
     * name with no variant, so every other node and every plugin is its own card.
     */
    val paletteGroup: String get() = name
    val paletteVariant: String? get() = null

    /**
     * ⭐⭐ What a node of this type is called ON THE CANVAS, given how it is wired —
     * `SDXL Inpaint`, `SD 1.5 Image to image`. Null for the stripped type name.
     *
     * ⚠⚠ The user's call, 2026-09-16: *"remove the word sample all around"* and
     * name a node by its family and what it is doing. The TYPE id (`sdxl.sample`)
     * is what a saved flow and a manifest depend on and does not change.
     */
    fun titleFor(node: Node): String? = null

    /** ⭐ The id a NEW node of this type is given, before [Graph.freeId] numbers it. Null for the stripped name. */
    val defaultId: String? get() = null

    /**
     * ⭐⭐ How wide a NEW node of this type is, in world units, or null for the
     * ordinary 190.
     *
     * ⚠ A node the user has resized keeps their size — this is only the birth
     * width. ⚠⚠ It is here rather than in the layout because the reason is the
     * TYPE's: a prompt holds prose, an output holds the picture you came to
     * look at, and both were columns 26 characters wide. The user's call,
     * 2026-09-15.
     */
    val defaultWidth: Float? get() = null

    /**
     * ⭐⭐⭐ False for a node that RENDERS: its result belongs to `core.output`.
     *
     * ⚠⚠ The user's call, 2026-09-15 — *"sample shouldn't show output"*. A
     * render appearing on the node that made it reads as the end of the flow,
     * so a graph could finish with its picture nowhere in particular and still
     * look complete. ⇒ **One place shows a result, and a graph has to say where
     * it goes.** [rendersNowhere] refuses a run that does not.
     *
     * ⚠ It is NOT `appSide == false`: `image.crop` shows its picture and always
     * should — that picture is an INPUT being framed, not a result. The
     * distinction is "did this node make it", not "was it expensive".
     *
     * ⚠⚠ This reverses the reasoning of 2026-09-13 that deleted the output node
     * because "every terminal node draws its own result". That rule was ours and
     * the user changed it (`CLAUDE.md`, *The rules here are ours to change*).
     */
    val showsResult: Boolean get() = true

    /**
     * ⭐ True for a type that still RUNS but is no longer offered in the palette.
     *
     * ⚠⚠ The rework of docs/ARCHITECTURE.md §5.7 replaces ten types with one
     * fused sampler, and the two sets have to coexist for exactly one build —
     * long enough to render the old inpaint graph and the new one at the same
     * seed and compare them. Unregistering the old types instead would make that
     * comparison impossible, and shipping them in the palette would offer a user
     * two ways to do the same thing.
     *
     * ⚠ They are DELETED in the next push, not hidden forever. A permanently
     * hidden node type is a node type nobody maintains.
     */
    val hidden: Boolean get() = false

    /**
     * The knobs the inspector shows.
     *
     * ⚠ Declared even for built-ins. Before this, a built-in's params existed
     * only as whatever the graph happened to carry, so the canvas had no way to
     * offer them — the prompt was editable nowhere.
     */
    val widgets: List<Widget> get() = emptyList()

    /**
     * The backend process this node needs, or null if it runs app-side and
     * needs none — every Tier 0 node, and the reason a graph of them can run
     * with no backend at all.
     */
    fun contextKey(node: Node): ContextKey?

    /**
     * ⚠⚠ False for a node with a SIDE EFFECT.
     *
     * The cache says "this node already produced this result", which is a lie
     * for a node whose result is a file on disk: the second Run would skip it
     * and silently save nothing, and the user would have pressed the button
     * twice and received one picture. A node that touches the world outside the
     * graph must run every time it is asked.
     */
    val cacheable: Boolean get() = true

    /**
     * ⭐⭐ True when this node runs **entirely in the app**, with no backend.
     *
     * ⚠⚠ **This is what makes a node safe to run for a PREVIEW**, and it is a
     * flag rather than `contextKey == null` because those two stopped meaning
     * the same thing the moment `image.upscale` existed. `Previews.kt` said so
     * in advance: `encode_text` has no context key — encoding a prompt does not
     * care about the resolution — and calls the backend anyway, and it was safe
     * only because it emits a COND rather than an IMAGE, so the IMAGE filter in
     * `previewTargets` never reached it.
     *
     * `image.upscale` breaks that: it has no context key (the upscaler is
     * loaded per request from a path, so it never joins the launch contract),
     * it emits an IMAGE, and it calls `/upscale`. Under the old test, opening a
     * canvas containing one would have STARTED THE BACKEND and run a 4x
     * upscale, because a sheet was opened. ⇒ Declared, once, here.
     *
     * ⚠ Default TRUE, which is right for every Tier 0 plugin: a contributor's
     * node calls host ops that are app-side by construction (`ARCHITECTURE` §2),
     * and the four built-ins that reach the server override it.
     */
    val appSide: Boolean get() = true

    /**
     * ⭐ True when this node's INSPECTOR is where its picture is worked on.
     *
     * ⚠⚠ The canvas needs it for one decision it cannot otherwise make: a tap
     * on a node's preview. For an ordinary node that means "let me look at
     * this", so it opens the viewer; for an interactive one the picture IS the
     * control, so it must open the node's own editor instead. Tapping the
     * cropper's picture and getting a fullscreen copy of it is the gesture
     * landing on the wrong thing entirely.
     */
    val interactive: Boolean get() = false

    /**
     * ⭐⭐ The exact pixel size this node NEEDS on [port], or null when any
     * size will do.
     *
     * ⚠⚠ Declared rather than discovered, and that is the whole point: before
     * this, `vae_encode`'s "3 * w * h or nothing" was knowable only by running
     * it, so the canvas could draw a graph it knew would fail and say nothing
     * until the user pressed Run and waited. A demand a consumer can be ASKED
     * for is what lets `crop` size itself and what lets a doomed wire be refused
     * while the finger is still down.
     *
     * ⚠ It takes the node, not just the port name, because the demand usually
     * comes from that node's own params -- here the context-key resolution.
     */
    fun requiredInputSize(node: Node, port: String): Pair<Int, Int>? = null

    /**
     * ⭐⭐ **The exact size this node's FRAMING view produces**, or null when it
     * does not frame or its size is already a param.
     *
     * ⚠⚠ It exists for the one node whose framing size is in neither place:
     * the video sampler renders 512x320 because that is what its compiled QNN
     * context was built for, and no param says so. `framingOutSize` guessed from
     * `out_w`/`out_h` then `width`/`height`, found neither, and the cropper came
     * out the shape of the user's photo — which the encoder then centre-cropped
     * without saying. Reported 2026-09-15.
     *
     * ⚠ Distinct from [requiredInputSize], which is a demand made of whatever
     * is WIRED IN and is null for every node that fits what it is given. This is
     * what the node emits after fitting it.
     */
    fun framesTo(node: Node): Pair<Int, Int>? = null

    /**
     * ⭐⭐ The exact pixel size this node PROMISES, or null when it cannot.
     *
     * ⚠⚠ Null is not "unknown to us", it is **"this node refuses to promise"**,
     * and `load_image` is the case that matters: its output is whatever the
     * photo happens to be. That is exactly why a `load_image` may not be wired
     * straight into a `vae_encode` -- not because the size is wrong, but because
     * nothing can say it is right.
     */
    fun outputSize(node: Node): Pair<Int, Int>? = null

    /**
     * ⭐⭐ Param names whose VALUES this node shows in its body on the canvas.
     *
     * ⚠ For a node whose whole content is text. A prompt node's ports carry a
     * conditioning, so without this the canvas can only draw a box with a name
     * and the only way to see what it says is to open the inspector.
     *
     * ⚠ Declared by the TYPE rather than matched by name, so a plugin node that
     * holds prose gets the same treatment and one that merely has a `prompt`
     * param does not.
     */
    val prose: List<String> get() = emptyList()

    /**
     * The params as the node will actually be run with, defaults filled in.
     *
     * ⚠⚠ The CACHE KEY is computed from this, not from what the user typed. A
     * widget left at its default must key the same as one set explicitly to
     * that value, or the two are different nodes to the cache and the user sees
     * a re-render for touching nothing.
     */
    fun effectiveParams(node: Node): Map<String, String> = applyDefaults(widgets, node)

    suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value

    /**
     * ⭐⭐ Every output port this node produces — the general form of [run].
     *
     * ⚠⚠ Defaulted to "[run]'s value, under the first port", so every
     * single-output node in the app is unchanged and none of them had to be
     * touched. A type that genuinely makes two things overrides THIS and lets
     * [run] delegate to it.
     *
     * ⚠ The executor caches per PORT, so a two-output node whose consumers
     * were added one at a time does not recompute the half it already had.
     */
    suspend fun runPorts(
        ctx: NodeCtx,
        node: Node,
        inputs: Map<String, Value>,
        // ⚠⚠ `firstOrNull`, not `first`: a SINK declares no outputs at all
        // (`save_image`), and its value is still recorded -- under a name no
        // wire can spell -- so the sink keeps appearing in `GraphRun.outputs`
        // while staying unwireable. `first()` here crashed every sink in the
        // app the moment multi-output landed.
    ): Map<String, Value> =
        mapOf(outputs.firstOrNull()?.name.orEmpty() to run(ctx, node, inputs))
}

/**
 * ⚠ Throws rather than defaulting. A missing widget is a malformed graph, and a
 * default here would render something plausible that the user did not ask for.
 */
internal fun Node.str(name: String): String =
    params[name] ?: throw IllegalArgumentException("node \"$id\": missing param \"$name\"")

internal fun Node.int(name: String): Int =
    str(name).toIntOrNull()
        ?: throw IllegalArgumentException("node \"$id\": param \"$name\" is not an int: ${params[name]}")

internal fun Node.dbl(name: String): Double =
    str(name).toDoubleOrNull()
        ?: throw IllegalArgumentException("node \"$id\": param \"$name\" is not a number: ${params[name]}")

val NODE_TYPES: Map<String, NodeType> = (
    listOf(
        // ⭐⭐⭐ The set of docs/ARCHITECTURE.md §5.7 — what a person wires.
        // ⚠⚠⚠ `image.upscale` is absent because `core.output` owns that action.
        // The helper object remains the shared implementation of `upscaleTo`.
        PromptNode, LoadImageNode, MediaOutputNode,
        // ⭐ Six SD samplers (three families × sample/inpaint): one class, two
        // arguments of difference.
        // docs/ARCHITECTURE.md §5.7 has why the fork is capability AND family.
    ) + SdSampler.ALL + listOf(
        // ⭐ The video path (docs/NEODRAGON.md). ⚠ Listed here like any other
        // built-in ON PURPOSE: it reaches the NPU in-process rather than
        // through the backend server, and a registry that made that visible
        // would be leaking a transport detail into the palette.
        //
        // ⚠⚠⚠ **`nd.video_sample`, `video.output` and `image.output` are GONE**,
        // 2026-09-13. The first was one node doing five jobs; the other two
        // existed only to hold a `save` switch, and every terminal node draws
        // its own result and carries save/share/star. `WorkflowIo` rebuilds a
        // saved graph that names any of them, so nothing a user kept fails to
        // open. `docs/NEODRAGON.md` §8.
        // ⭐⭐ ONE video sampler, 2026-09-15 — the user's call. The five-node
        // split of 2026-09-13 is reversed: `nd.clip_encode` became `core.prompt`
        // (text, shared with the SD path), and the first frame, the encode, the
        // sample and the decode are all inside this node. ⚠ The first frame is
        // no longer a node you can see before the clip; that is the cost, and it
        // was accepted to make t2v and i2v the same three nodes as t2i and i2i.
        com.abrah.nightmare.npu.VideoSampleNode,
        // ⭐ Wan 2.2 video on the DiT engine (`docs/VIDEO-GGML.md`), beside Neodragon's.
        com.abrah.nightmare.npu.WanVideoNode,
        // ⭐ Motion transfer, Wan 2.2 Fun Control (`npu.WanFunNode`), and its driving clip's node.
        com.abrah.nightmare.npu.WanFunNode,
        // ⭐ Wan 2.2 14B (`npu.WanA14Node`), text to video on the big model.
        com.abrah.nightmare.npu.WanA14Node,
        // ⭐ NSFW Wan 1.3B (`npu.WanNsfw13Node`), a community fine-tune, text to video only.
        com.abrah.nightmare.npu.WanNsfw13Node,
        // ⭐ MiniMax H3 (`npu.H3Node`), text to video with sound.
        com.abrah.nightmare.npu.H3Node,
        com.abrah.nightmare.npu.LoadVideoNode,
        // ⭐ LivePortrait's face editor (docs/LIVEPORTRAIT.md), in-process on the NPU like the video nodes.
        com.abrah.nightmare.portrait.FaceEditNode,
        com.abrah.nightmare.portrait.AnimatePortraitNode,
        // ⭐ Music (`music.MusicNode`, ACE-Step 1.5; the engine is bundled, [com.abrah.nightmare.music.MusicEngine]).
        com.abrah.nightmare.music.MusicNode,
        // ⭐ Remove background on BiRefNet, on the CPU.
        com.abrah.nightmare.segment.CutoutNode,
        // ⭐ Image to 3D (`three.ObjectNode`, TRELLIS.2), a program of its own as Music's.
        com.abrah.nightmare.three.ObjectNode,
    )).associateBy { it.name }

/**
 * `cacheKey -> value`, bounded, least-recently-used first out.
 *
 * ⚠ Bounded because a canvas will have many more nodes than this harness, and
 * every entry pins something real -- a backend tensor or a bitmap. An unbounded
 * cache on a device that runs for hours is a leak nobody notices until the app
 * is killed.
 */
class NodeCache(private val limit: Int = 16) {
    private val entries = LinkedHashMap<String, Value>(16, 0.75f, true)

    // ⚠ Every access is locked: a download that ends beside a run empties this ([HarnessOps.dropNodeCache]) while the run reads it.
    val size @Synchronized get() = entries.size

    @Synchronized
    fun get(key: String): Value? = entries[key]

    @Synchronized
    fun put(key: String, value: Value) {
        entries[key] = value
        while (entries.size > limit) {
            val oldest = entries.keys.iterator()
            oldest.next()
            oldest.remove()
        }
    }

    /**
     * Drop every remembered value whose bytes are gone. Returns how many went.
     *
     * ⚠⚠ [alive] covers BOTH stores, and it has to. A backend handle dies when
     * that process restarts; an image handle dies when the app-side store
     * evicts it. They are different lifetimes with the same failure — a cache
     * hit naming something nobody holds — and a prune that knew about only one
     * of them would hand a plugin an id that resolves to nothing.
     *
     * ⭐ A surviving image entry is what makes the post-restart split work: the
     * re-render is content-addressed, so it returns the same latent id, so the
     * decode's key still matches and the decode is skipped. The device check
     * predicts exactly that.
     */
    @Synchronized
    fun prune(alive: (Value) -> Boolean): Int {
        val gone = entries.filterValues { !alive(it) }.keys.toList()
        gone.forEach { entries.remove(it) }
        return gone.size
    }

    @Synchronized
    fun clear() = entries.clear()
}

/**
 * Runs graphs, remembering what it has already computed.
 *
 * ⚠ Stateful, and deliberately owned by the caller rather than global: the
 * cache's lifetime IS this object's lifetime, so a caller that wants a cold run
 * makes a new one (or calls `cache.clear()`) instead of hunting for an
 * invalidation flag.
 */
class Executor(
    private val host: OpHost = BackendHost,
    val cache: NodeCache = NodeCache(),
    /**
     * Where app-side pixels live. ⚠ Shared with whatever created it (the
     * harness, and the plugin host that hands ids to JS) — an executor with a
     * private store could not resolve a handle a plugin returned.
     */
    val images: ImageStore = ImageStore(),
    /**
     * ⚠ Node types are a REGISTRY, not a `when`. Plugins add entries here; a
     * hardcoded dispatch would mean a contributor's node could only exist by
     * editing the executor, which is the whole thing the tier design is trying
     * to avoid.
     */
    private val types: Map<String, NodeType> = NODE_TYPES,
    /**
     * ⚠ Only for nodes that must touch the platform (saving to the gallery).
     * Null in tests, and a node that needs it fails with a sentence naming
     * itself rather than a null dereference.
     */
    private val android: android.content.Context? = null,
    /**
     * ⭐⭐⭐ Load a different backend context mid-graph, returning whether it
     * came up — the relaunch that makes two checkpoints in one graph possible.
     *
     * ⚠⚠ A CALLBACK, not something the executor does itself: launching the
     * server is a process, a notification and a health poll, and every one of
     * those belongs to the layer that already owns them
     * (`HarnessOps.ensureBackend`). The executor decides WHEN; the host decides
     * HOW. ⚠ Null in tests and in any runner that cannot switch — a graph
     * needing two keys is then refused by name rather than run against the
     * wrong one.
     */
    private val switchKey: (suspend (ContextKey) -> Boolean)? = null,
    /**
     * ⚠ What the backend holds as a run begins, for [scheduleByKey] to start
     * from. Must be the SAME answer [launchKeyFor] was given, or the pre-run
     * launch and the schedule disagree and pay a relaunch between them.
     */
    private val loadedKey: () -> ContextKey? = { null },
    /**
     * ⭐ With [loadedKey] gone: the code the engine ended with by itself, null when the app stopped it. ⚠ One that crashed is not started again within the
     * Run: what the app learns and shows is read off its last launch. One Android took for memory while another node worked is, unless it held what a later node needs.
     */
    private val endedAs: () -> Int? = { null },
    /**
     * ⭐ Why the last [switchKey] that failed did, in words for a person, or null. Review graph-runner-3: with the
     * loaded key kept before a Run, the first model's launch can be the executor's switch, and its refusal (not
     * enough memory, a missing file) said only "could not load ContextKey(...)". Null in every JVM test.
     */
    private val switchRefusal: () -> String? = { null },
    /** ⭐ Starts the upscale-only backend, for [NodeCtx.ownUpscaler]. */
    private val upscaleServer: (suspend () -> Boolean)? = null,
    /** ⭐ Stops the backend, for [NodeCtx.freeEngine]. Null in every JVM test that does not ask. */
    private val stopEngine: (suspend () -> Unit)? = null,
    /**
     * ⭐ Why a value a node made may not be shown, or null ([ContentFilter.screen], `docs/ALPHA.md` §3). Called on
     * every port of every node that RAN and of every cache hit, before the value is cached or reaches [onValue].
     * Null (the default, and every JVM test) screens nothing.
     */
    private val screen: ((Value) -> String?)? = null,
    /** ⭐ [NodeCtx.upscaleSwitch]. */
    private val upscaleSwitch: UpscaleSwitch? = null,
) {

    suspend fun run(
        graph: Graph,
        onProgress: (nodeId: String, step: Int, total: Int) -> Unit = { _, _, _ -> },
        onNode: (NodeRun) -> Unit = {},
        /**
         * ⭐ Fired as each node is REACHED, before it is run or served from the
         * cache.
         *
         * ⚠⚠ [onNode] fires when a node FINISHES, which is useless for telling
         * a user what is happening now: on SDXL a single `sample` is 24 seconds
         * during which the only callback that fires is [onProgress], and only
         * the sampler emits those. Without this the canvas could not name the
         * node it was waiting on -- and a 24 s silence reads as a button that
         * did nothing (`docs/UI.md` §5).
         */
        onStart: (nodeId: String, type: String) -> Unit = { _, _ -> },
        /**
         * ⭐ A node's own narration, forwarded live — see [NodeCtx.log].
         *
         * ⚠ Fired from whatever thread the node runs on, which for a long node
         * is an IO worker. Compose state takes writes off the main thread and
         * the rest of this app already relies on that.
         */
        onLog: (nodeId: String, text: String) -> Unit = { _, _ -> },
        /** ⭐ A node telling the person something — see [NodeCtx.note] and [NodeCtx.alert]. Already logged through [onLog]. */
        onWarn: (nodeId: String, text: String) -> Unit = { _, _ -> },
        /** ⭐ The phase a node's progress belongs to ([Ops.Progress.phase]), null for its main work. */
        onPhase: (nodeId: String, phase: String?) -> Unit = { _, _ -> },
        /**
         * ⭐ A node's value (its first output) the moment it lands, so the canvas draws an Output's
         * picture then rather than when the whole graph is done (#7221: the picture appeared only
         * after the video that followed it).
         */
        onValue: (nodeId: String, value: Value) -> Unit = { _, _ -> },
        /** ⭐ TG-046: a node's picture forming ([Ops.Progress.preview], JPEG or PNG bytes), as it arrives. */
        onPreview: (nodeId: String, bytes: ByteArray) -> Unit = { _, _ -> },
        /** ⭐ What a node says of itself, each with its class ([Said]). ⚠ All but [Said.Part] and [Said.Paused] reach [onLog] too. */
        onSaid: (nodeId: String, what: Said) -> Unit = { _, _ -> },
        /** ⭐ Each sampler's fixed prompt as this run started ([NodeCtx.fixed]). */
        fixed: Map<String, String>? = null,
    ): GraphRun {
        val t0 = wallNanos()
        fun sinceMs() = (wallNanos() - t0) / 1_000_000

        val order = when (val o = topoSort(graph)) {
            is Order.Broken -> return GraphRun(emptyList(), emptyMap(), sinceMs(), o.why)
            is Order.Ok -> o.nodes
        }

        val nodeTypes = mutableMapOf<String, NodeType>()
        for (n in order) {
            nodeTypes[n.id] = types[n.type]
                ?: return GraphRun(emptyList(), emptyMap(), sinceMs(),
                    com.abrah.nightmare.canvas.REMOVED_TYPES[n.type]?.let { "$it is no longer in the app. Use another model in this flow." }
                        ?: "node \"${n.id}\": unknown type \"${n.type}\"")
        }

        // ⚠ A wire naming an output port the upstream type does not declare is
        // a BROKEN GRAPH, and it is refused here rather than at the node that
        // reads it: by then the message would blame the consumer for a mistake
        // made on the producer's side. Checked statically because it can be --
        // nothing about it depends on a value.
        for (n in order) {
            for ((port, src) in n.inputs) {
                val from = nodeTypes.getValue(src.node)
                val have = from.outputs.joinToString(", ") { it.name }.ifEmpty { "none" }
                if (src.port == null) {
                    // ⚠ A bare source means "the sole output", so it is only
                    // meaningful while there IS one. Taking the first of several
                    // would render a plausible wrong picture from a wire the user
                    // never disambiguated -- and every workflow written before
                    // [Source] existed is bare, so this is the case that matters.
                    if (from.outputs.size != 1) {
                        return GraphRun(emptyList(), emptyMap(), sinceMs(),
                            "node \"${n.id}\" input \"$port\" does not say which output of " +
                                "\"${src.node}\" it comes from; it has $have")
                    }
                } else if (from.outputs.none { it.name == src.port }) {
                    return GraphRun(emptyList(), emptyMap(), sinceMs(),
                        "node \"${n.id}\" input \"$port\" names output \"${src.port}\" on " +
                            "\"${src.node}\", which has $have")
                }
                // ✅ A NON-FIRST port is legal now. It used to be refused here
                // because `NodeType.run` returned one value, so only the first
                // port was ever filled -- the wire format could address a second
                // output and the runtime could not produce one. [NodeType.runPorts]
                // closed that gap on 2026-09-13, which is what `nd.clip_encode`'s
                // two conditionings needed (`docs/NEODRAGON.md` §8). The branch
                // above still catches a port the type does not declare, which is
                // the only thing left that can be wrong here.
            }
        }

        // ⚠ v1 pins ONE context key for the whole graph (ARCHITECTURE §5.2), so
        // a second one is refused here rather than scheduled. The scheduler is
        // v1.1 work and it is to be designed against a measurement of real
        // workflows; a placeholder that silently ran the nodes anyway would
        // decode at a resolution the backend was not launched with.
        val keys = try {
            order.mapNotNull { nodeTypes.getValue(it.id).contextKey(it) }.toSet()
        } catch (e: IllegalArgumentException) {
            return GraphRun(emptyList(), emptyMap(), sinceMs(), e.message ?: "bad params")
        }
        // ⭐⭐⭐ **Two checkpoints in one graph are SCHEDULED, not refused** —
        // 2026-09-15, the user's call. The refusal that stood here named the
        // models and told the user to pick one; what replaces it is
        // [scheduleByKey], which orders the graph so each checkpoint is loaded
        // once, and a relaunch between groups. `docs/ARCHITECTURE.md` §4.
        //
        // ⚠ The ORDER is computed even for one key: it is a no-op there
        // (`scheduleByKey` returns its input), so there is one path rather than
        // a fast one and a scheduled one that could diverge.
        val scheduled = try {
            outputsEarly(scheduleByKey(order, { nodeTypes.getValue(it.id).contextKey(it) }, loadedKey()))
        } catch (e: IllegalArgumentException) {
            return GraphRun(emptyList(), emptyMap(), sinceMs(), e.message ?: "bad params")
        }
        // ⚠⚠ A graph that needs a switch and has no way to make one is refused
        // HERE rather than failing at the first node of the second group — at
        // which point half the renders have already been paid for.
        if (keys.size > 1 && switchKey == null) {
            return GraphRun(
                emptyList(), emptyMap(), sinceMs(),
                "cannot run: this graph needs ${keys.size} checkpoints and this runner " +
                    "cannot switch between them",
            )
        }

        // The residency snapshot, taken once. ⚠ An unreachable /handles is a
        // DOWN BACKEND, not an empty cache: treating it as "nothing resident"
        // would send the executor off to re-run every node against a server
        // that is not there, and report the backend's absence as four node
        // failures instead of one.
        // ⭐ `keys.isEmpty()` is a graph of Tier 0 nodes ONLY, and it runs with
        // no backend at all -- asking a server that need not exist whether it
        // holds tensors nobody named would make an all-app-side graph fail for
        // a reason that has nothing to do with it.
        // ⚠ null = not asked: the graph names no backend, so residency is UNKNOWN, not empty.
        // An empty set here dropped every cached handle on each app-side-only run (a preview),
        // and the next real Run re-rendered latents the server still held.
        val resident: Set<String>? = if (keys.isEmpty()) null else host.residentHandles()
            ?: return GraphRun(emptyList(), emptyMap(), sinceMs(),
                "GET /handles unreachable. Backend down, nothing can run")
        val pruned = cache.prune { v ->
            when (v) {
                is Value.Handle -> resident == null || v.id in resident
                is Value.Image -> v.id in images
                // ⚠⚠ A clip is kept while its FILE is there, not while its
                // poster frame is. The poster lives in a store bounded at
                // twelve, so keying on it would drop a perfectly good 2 s
                // render as soon as a dozen other nodes had drawn something --
                // and re-rendering it costs 25 s.
                is Value.Video -> java.io.File(v.path).isFile
                is Value.Object -> java.io.File(v.path).isFile
                // ⚠⚠ A store lookup, not a backend question: these never
                // leave this process ([Value.Tensors]). ⚠ The store is bounded
                // at four because a video latent is tens of MB, so an eviction
                // here is ordinary and means "run that node again".
                is Value.Tensors -> v.id in com.abrah.nightmare.npu.TensorStore
                // ⚠ Never stale: it is the text itself, not a handle to
                // something a store or a server might have dropped.
                is Value.Prompt -> true
            }
        }

        val runs = mutableListOf<NodeRun>()
        // ⚠ Per node, per OUTPUT PORT. A flat `nodeId -> Value` cannot represent
        // a node that produced two things, and the map is what a consumer reads
        // -- so this is the half of multi-output that the graph model alone
        // could not fix.
        val values = mutableMapOf<String, MutableMap<String, Value>>()
        // The port a bare [Source] means. Validated above to exist and be sole.
        // ⚠ `orEmpty()` covers a SINK (`save_image` declares no outputs): its
        // value is still recorded, under a name no wire can spell, so the sink
        // keeps appearing in [GraphRun.outputs] while staying unwireable. The
        // static pass above already refuses a wire that tries.
        fun outName(nodeId: String) = nodeTypes.getValue(nodeId).outputs.firstOrNull()?.name.orEmpty()
        fun resolve(src: Source): Value? = values[src.node]?.get(src.port ?: outName(src.node))
        var stopped: String? = null
        var waiting: Pair<String, String>? = null
        var missingTool: String? = null

        // ⚠ Tracks what the BACKEND holds, so a group boundary is a change of
        // key rather than "this node names one".
        var loaded: ContextKey? = null
        // ⭐ The engine was seen up with it. Gone since, something stopped it that had no way to say so: Image to 3D and Music make room for
        // themselves ([com.abrah.nightmare.music.MusicNode.freeMemoryFor]), and the next node on that model asked an engine that was not there.
        var seen = false
        try {
            for (node in scheduled) {
                val type = nodeTypes.getValue(node.id)
                onStart(node.id, node.type)

                // A node whose upstream failed cannot run and must not be reported
                // as cached. BLOCKED is its own outcome so a log reader can see
                // where the damage started rather than counting failures.
                val missing = node.inputs.filterValues { resolve(it) == null }
                if (missing.isNotEmpty()) {
                    val r = NodeRun(node.id, node.type, Outcome.BLOCKED, 0,
                        "waiting on " + missing.values.joinToString(", "),
                        waits = missing.values.all { s -> runs.any { it.id == s.node && it.waits } })
                    runs += r; onNode(r)
                    continue
                }

                val inputs = node.inputs.mapValues { (_, up) -> resolve(up)!! }
                // ⚠ effectiveParams, not node.params: a widget left at its default
                // must key identically to one set explicitly to that value.
                val params = try {
                    type.effectiveParams(node)
                } catch (e: Exception) {
                    val r = NodeRun(node.id, node.type, Outcome.FAILED, 0,
                        e.message ?: e.javaClass.simpleName)
                    stopped = stopped ?: "${node.id}: ${e.message}"
                    runs += r; onNode(r)
                    continue
                }
                val key = cacheKey(node.type, type.version, params, inputs)

                // ⚠ A node with a side effect is never served from the cache, and
                // never put into it either -- storing it would only invite a later
                // change to start trusting it.
                // ⭐⭐ Which ports anything downstream reads — see [NodeCtx.wanted].
                // Computed from the graph, which is the only thing that knows.
                val wanted = order.flatMap { c -> c.inputs.values.filter { it.node == node.id } }
                    .mapTo(mutableSetOf()) { it.port ?: outName(node.id) }
                val ports = type.outputs.map { it.name }
                // ⚠⚠ Cached per OUTPUT PORT. A two-output node whose consumers were
                // wired one at a time must not recompute the half it already has,
                // and a flat per-node entry cannot express "I have `cond` but not
                // `frame_cond`".
                val hits = if (type.cacheable) {
                    ports.mapNotNull { portName ->
                        cache.get(portKey(key, portName))?.let { portName to it }
                    }.toMap()
                } else {
                    emptyMap()
                }
                // ⚠ Everything downstream wants, plus the PRIMARY port, must be
                // present. The primary is the one the canvas draws, so a hit that
                // lacked it would leave the node blank.
                val need = (wanted + ports.take(1)).filter { it in ports }
                if (hits.isNotEmpty() && need.isNotEmpty() && need.all { it in hits }) {
                    // ⚠ A hit is screened too: it may have been cached while the filter was off.
                    val hidden = try {
                        screen?.let { sc ->
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { hits.values.firstNotNullOfOrNull { sc(it) } }
                        }
                    } catch (e: NeedsDownload) {
                        if (stopped == null) missingTool = e.tool
                        e.message ?: "needs a download"
                    }
                    if (hidden != null) {
                        stopped = stopped ?: "${node.id}: $hidden"
                        val r = NodeRun(node.id, node.type, Outcome.FAILED, 0, hidden)
                        runs += r; onNode(r)
                        continue
                    }
                    values[node.id] = hits.toMutableMap()
                    val shown = hits[outName(node.id)] ?: hits.values.first()
                    val r = NodeRun(node.id, node.type, Outcome.CACHED, 0, shown.describe())
                    runs += r; onNode(r); onValue(node.id, shown)
                    continue
                }

                // ⭐⭐ The relaunch. ⚠ Before the node runs and after everything the
                // previous key needed is done, which is what [scheduleByKey]
                // guarantees, and why the switch can be this simple.
                // ⚠⚠ Only HERE, after the BLOCKED check and a cache miss (review graph-runner-3): before
                // them, a cached or blocked node paid a whole relaunch (the 14B, in Text to video 14B),
                // and a failed one replaced the upstream's real error with "could not load".
                val want = try {
                    type.contextKey(node)
                } catch (e: IllegalArgumentException) {
                    null
                }
                if (want != null && seen && loadedKey() == null && endedAs().let { it == null || it == BackendProcess.KILLED && values.values.none { v -> v.values.any { h -> h is Value.Handle } } }) { loaded = null; seen = false }
                if (want != null && want != loaded) {
                    // ⚠⚠ A failed switch stops the graph. Carrying on would run the
                    // rest against whatever is still loaded and produce plausible
                    // pictures from the wrong checkpoint: the silent failure this
                    // whole key mechanism exists to prevent.
                    if (loaded != null || switchKey != null) {
                        val ok = switchKey?.invoke(want) ?: false
                        if (!ok) {
                            return GraphRun(
                                runs, values.mapValues { (id, byPort) -> byPort.getValue(outName(id)) },
                                sinceMs(), stopped ?: switchRefusal() ?: "could not load $want",
                                prunedHandles = pruned, waiting = waiting, missing = missingTool,
                            )
                        }
                    }
                    loaded = want
                    seen = loadedKey() != null
                }

                // ⭐ The one place every model of the picture server passes, a picture, a clip or an inpaint ([LastUse]).
                android?.let { a -> want?.let { LastUse.mark(a, it.model) } }
                val n0 = wallNanos()
                val r = try {
                    // ⭐⭐⭐ **A node's work never runs on the main thread** (1.6.083).
                    // simpleperf on the phone, 2026-10-06, an inpaint run: 49% of the
                    // MAIN thread was `SdSampler.run` — PNG encode 17%, the inpaint
                    // composite 14.5%, `LoadImageNode`'s decode 13%, crop 8% — and the
                    // Results sheet's slide stuttered over it. From the canvas the run
                    // is on `Dispatchers.Main`, so the node goes to Default and its
                    // callbacks come BACK to main in order (`relay`, FIFO).
                    // ⚠ Only from main: a harness op or a JVM test calls from its own
                    // thread, and is left exactly as it was.
                    val outer = currentCoroutineContext()
                    val fromMain = outer[kotlin.coroutines.ContinuationInterceptor] is kotlinx.coroutines.MainCoroutineDispatcher
                    val relay = kotlinx.coroutines.CoroutineScope(outer)
                    fun back(f: () -> Unit) { if (fromMain) relay.launch { f() } else f() }
                    val ctx = NodeCtx(
                        host, images, android,
                        onProgress = { p ->
                            back { onPhase(node.id, p.phase); onProgress(node.id, p.step, p.total) }
                            p.preview?.let { b -> back { onPreview(node.id, b) } }
                        },
                        log = { line -> back { onLog(node.id, line) } },
                        stage = { line -> back { onLog(node.id, line); onSaid(node.id, Said.Stage(line)) } },
                        note = { line -> back { onLog(node.id, line); onWarn(node.id, line); onSaid(node.id, Said.Note(line)) } },
                        failed = { line -> back { onLog(node.id, line); onWarn(node.id, line); onSaid(node.id, Said.Note(line, failed = true)) } },
                        alert = { line -> back { onLog(node.id, line); onWarn(node.id, line); onSaid(node.id, Said.Alert(line)) } },
                        paused = { c -> back { onSaid(node.id, Said.Paused(c)) } },
                        part = { p, n, of -> back { onSaid(node.id, Said.Part(p, n, of)) } },
                        stretch = { lasts, rest -> back { onSaid(node.id, Said.Stretch(lasts, rest)) } },
                        wanted = wanted,
                        ancestorTypes = ancestorTypes(node.id, order),
                        fixed = fixed,
                        switchKey = switchKey?.let { sw ->
                            val tracked: suspend (ContextKey) -> Boolean = { k -> sw(k).also { ok -> if (ok) { loaded = k; seen = loadedKey() != null; android?.let { LastUse.mark(it, k.model) } } } }
                            tracked
                        },
                        freeEngine = stopEngine?.takeIf {
                            switchKey != null && values.values.none { v -> v.values.any { it is Value.Handle } } &&
                                scheduled.dropWhile { it.id != node.id }.drop(1).all { n ->
                                    runsWithoutEngine(n) || runCatching { nodeTypes.getValue(n.id).contextKey(n) }.getOrNull() != null
                                }
                        }?.let { stop -> { stop(); loaded = null } },
                        ownUpscaler = upscaleServer?.takeIf { switchKey != null && values.values.none { v -> v.values.any { it is Value.Handle } } }
                            ?.let { up -> { loaded = null; up() } },  // ⚠ Before it: a stop while it starts leaves no model loaded either.
                        upscaleSwitch = upscaleSwitch,
                        // ⭐ The clip so far goes the way a finished value does ([onValue]); the result replaces it.
                        // ⚠ Screened like the result ([screen]): a part the filter hides is not shown (a failed
                        // look hides it too). The result's own screen still fails the node.
                        onSoFar = { v -> val sc = screen; if (sc == null || runCatching { sc(v) }.getOrElse { "unchecked" } == null) back { onValue(node.id, v) } },
                    )
                    // ⚠⚠ The node is run with the SAME params the key was computed
                    // from. Keying on the effective values but running on the
                    // written ones is the classic way a cache starts serving a
                    // result the node never produced -- and it would only show up
                    // once a widget had a default, which is to say once plugins
                    // existed.
                    // ⭐ Screened before the cache or the canvas sees it ([screen]), on the node's thread: the
                    // filter is a ~100 ms CPU model, never for the main thread.
                    suspend fun runAndScreen(): Map<String, Value> = type.runPorts(ctx, node.copy(params = params), inputs).also { out ->
                        screen?.let { sc -> out.values.firstNotNullOfOrNull { sc(it) }?.let { throw ContentBlocked(it) } }
                    }
                    val produced = if (fromMain) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { runAndScreen() }
                    } else runAndScreen()
                    if (type.cacheable && !ctx.uncacheable) {
                        produced.forEach { (portName, pv) -> cache.put(portKey(key, portName), pv) }
                    }
                    values[node.id] = produced.toMutableMap()
                    // ⚠ The PRIMARY port is what the run line shows. A node that made
                    // two things describes the one the canvas draws, not an
                    // arbitrary map entry.
                    val v = produced[outName(node.id)] ?: produced.values.first()
                    NodeRun(node.id, node.type, Outcome.RAN,
                        (wallNanos() - n0) / 1_000_000, v.describe(), repeats = !ctx.uncacheable)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // ⚠⚠ A cancelled run is not a FAILED node. The generic catch below
                    // swallowed it, so Cancel showed as a red failure, the error report
                    // kept the cancellation's stack, and a cancelled preview reported
                    // success to its caller (which then marked its signature done).
                    // ⚠ Only a REAL cancel (this run's Job no longer active) is rethrown; a stray
                    // one (a `withTimeout` inside a node) is that node failing, as it always was.
                    if (kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.isActive == false) throw e
                    stopped = stopped ?: "${node.id}: ${e.message}"
                    NodeRun(node.id, node.type, Outcome.FAILED, (wallNanos() - n0) / 1_000_000, e.message ?: "timed out")
                } catch (e: NeedsInput) {
                    // ⭐ Waiting on a person — BLOCKED, and no graph error.
                    waiting = waiting ?: (node.id to (e.message ?: "needs you"))
                    NodeRun(node.id, node.type, Outcome.BLOCKED, 0, e.message ?: "needs you", waits = true)
                } catch (e: ContentBlocked) {
                    // ⭐ Not a bug: no error report, only the reason.
                    stopped = stopped ?: "${node.id}: ${e.message}"
                    NodeRun(node.id, node.type, Outcome.FAILED, (wallNanos() - n0) / 1_000_000, e.message ?: "hidden")
                } catch (e: NeedsDownload) {
                    // ⭐ A failure like any other, plus what to offer ([GraphRun.missing]).
                    if (stopped == null) missingTool = e.tool
                    stopped = stopped ?: "${node.id}: ${e.message}"
                    NodeRun(node.id, node.type, Outcome.FAILED, (wallNanos() - n0) / 1_000_000, e.message ?: "needs a download")
                } catch (e: OutOfMemoryError) {
                    RunFacts.outOfMemory(node.id, e)
                    throw e
                } catch (e: Exception) {
                    // ⭐ The stack for the error report's share icon — the message
                    // below is all that reaches the screen.
                    if (stopped == null) ErrorReport.record(e)
                    // ⭐ The engine's answer as it came: the message holds only its sentence ([opFailureMessage]).
                    if (e is OpFailure) runCatching { Log.w("Nightmare", "${node.id}: $e") }
                    val said = RunFacts.withReferences(node.id, e.message ?: e.javaClass.simpleName)
                    stopped = stopped ?: "${node.id}: $said"
                    NodeRun(node.id, node.type, Outcome.FAILED, (wallNanos() - n0) / 1_000_000, said)
                }
                // ⚠ Gone by itself under the node that used it. Not always seen yet: a death Android has not reported is one load more, for 137 alone.
                if (want != null && loadedKey() == null && endedAs() != null) seen = false
                runs += r; onNode(r)
                if (r.outcome == Outcome.RAN) values[node.id]?.get(outName(node.id))?.let { onValue(node.id, it) }
            }
        } finally {
            // ⚠⚠⚠ **The video runner is released HERE, once, when the graph is
            // done** — not per node. Residency across node boundaries is the whole
            // reason the split is affordable: `clipg` costs 1897 ms to map and 40 ms
            // to run, and two phases need it. ⚠ Holding it past the run is what put
            // ~7.5 GB of context in one process and got the app killed
            // (`docs/NEODRAGON.md` §8), so it is released however the run ended —
            // including a node that threw.
            com.abrah.nightmare.npu.VideoRunner.releaseAll()
        }

        return GraphRun(
            runs = runs,
            // ⚠ Flattened to the node's FIRST output. Every caller asks "what
            // did this node produce"; when a type grows a second output, the
            // caller that needs to tell them apart wants a new accessor rather
            // than a silently reinterpreted map.
            outputs = values.mapValues { (id, byPort) -> byPort.getValue(outName(id)) },
            totalMs = sinceMs(),
            error = stopped,
            prunedHandles = pruned,
            waiting = waiting,
            missing = missingTool,
        )
    }

    /**
     * ⭐ The TYPES of every node upstream of [id] — what [NodeCtx.ancestorTypes]
     * carries, so a node can ask "was my picture generated" without the graph.
     */
    private fun ancestorTypes(id: String, order: List<Node>): Set<String> {
        val byId = order.associateBy { it.id }
        val out = mutableSetOf<String>()
        val seen = mutableSetOf<String>()
        val queue = ArrayDeque(byId[id]?.inputs?.values?.map { it.node }.orEmpty())
        while (queue.isNotEmpty()) {
            val n = byId[queue.removeFirst()] ?: continue
            if (!seen.add(n.id)) continue
            out += n.type
            n.inputs.values.forEach { queue.addLast(it.node) }
        }
        return out
    }
}

/**
 * ⭐ A run's clock: wall time that KEEPS COUNTING while the phone sleeps (`elapsedRealtimeNanos`).
 * ⚠ `System.nanoTime` stops in deep sleep, so a render that paused with the screen off showed
 * 4m27s for a run that took over 10 minutes (a tester, 2026-10-13). Off the device (plain JVM
 * tests, where the SDK is a stub) it falls back to `nanoTime`.
 */
internal fun wallNanos(): Long =
    try { android.os.SystemClock.elapsedRealtimeNanos() } catch (e: RuntimeException) { System.nanoTime() }
