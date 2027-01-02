package com.abrah.nightmare

import android.content.Context
import android.util.Log
import java.io.File

/**
 * ⭐⭐ The DiT models on the GPU (OpenCL on Adreno, `docs/GPU-ROUTES.md` §8): for a phone whose NPU cannot run a DiT
 * ([BackendProcess.ditOnCpu]: below v73 everything went to the CPU, ~15-20 min a picture), and for anyone who turns
 * on Settings, Performance, Use the GPU for DiT models ([Prefs.ditGpu]). The user's call, 2026-10-31.
 *
 * Measured on the S25 (Adreno 830), sd-cli: Klein 4B 1024² 4 steps in 188 s with taef2 decoding on the CPU, against
 * Fancy AI's 4:27 on the same model and size; the screen kept drawing because `dit/080` cuts every GPU dispatch to
 * ~16 ms ([ENV]). Without those cuts one dispatch ran 85 ms and the phone lagged until the user stopped it.
 */
object DitGpu {

    private const val TAG = "DitGpu"


    /** ⚠ The GPU engine links the vendor's OpenCL driver: a phone without one (Pixels) never takes the route. */
    private val OPENCL = listOf("/vendor/lib64/libOpenCL.so", "/system/vendor/lib64/libOpenCL.so", "/system/lib64/libOpenCL.so")

    private val detected: Boolean by lazy { OPENCL.any { File(it).isFile } }

    /** ⚠ A test's answer in place of the phone's; null = the files on this device. */
    @androidx.annotation.VisibleForTesting
    internal var openClForTest: Boolean? = null

    val hasOpenCl: Boolean get() = openClForTest ?: detected

    /** ⭐ Whether this phone's DiT renders may use the GPU at all; the engine variant follows it ([DitEngine]). */
    fun wanted(caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean = autoWanted(caps) || (hasOpenCl && DitRoute.anyGpu())

    /**
     * ⭐ Auto's half of [wanted]: the switch, the CPU-route chips, the HMX default. ⚠ Not a Run on pick: one model set
     * to the GPU fetches the GPU engine ([wanted]) but must not move every other model's Auto there ([DitRoute.gpu]).
     */
    fun autoWanted(caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean =
        hasOpenCl && (switchOn(caps) || BackendProcess.ditOnCpu(caps))

    /**
     * ⭐ Settings' "Use the GPU for DiT models" as it stands: set by hand, or on by this chip's default. One answer for the switch
     * Settings draws ([Prefs.lowRam]), for a change to it ([Prefs.setLowRam]) and for Auto ([autoWanted]): a 7 Gen 4 rendered on
     * the GPU by [noHmxDefault] beside a switch that read off (the owner's call, 2026-12-24).
     */
    fun switchOn(caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean = Prefs.ditGpu || noHmxDefault(caps)

    /**
     * ⭐ TG-028: on by default where the HMX self-test failed (v73+) too, not only on the two chips [Prefs.ditGpuDefault]
     * names; turned off by hand in Settings, it stays off ([Prefs.ditGpuSetByHand]).
     * ⚠ ...or where it is known to fail ([DeviceProbe.Caps.ditFp16Wrong]): a 7 Gen 4 took this default once its first launch had
     * failed, and one that starts on INT8 skips the fp16 test, so the verdict never comes. The same phone, the same default, as
     * before. ⚠ Not a finding about that chip's GPU (not measured), so [Prefs.GPU_FIRST_SOCS] stays the 8s chips'.
     */
    internal fun noHmxDefault(caps: DeviceProbe.Caps): Boolean =
        !Prefs.ditGpuSetByHand && (DeviceProbe.hmxBad || caps.ditFp16Wrong) && caps.arch >= ModelCatalog.DIT_V73_MIN_ARCH

    /**
     * ⭐ Whether [spec] renders on the GPU: [wanted] and a model measured there on this chip ([ModelSpec.gpuOn]).
     * ⚠ Klein 9B ([ModelSpec.gpuNoHmx]) also needs free RAM at launch ([DitMemoryPlan.gpuRouteFits], BackendProcess).
     */
    fun runs(spec: ModelSpec?, caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean =
        spec != null && DitRoute.gpu(spec, caps)

    /**
     * ⭐⭐ This phone's GPU would not start ggml's OpenCL backend ([openClFailed]), so the route runs on the CPU: the same
     * engine and Q4_0 build, no download. ⚠ GitHub #145, a Pixel 6 Pro (Tensor, Mali): `ggml_opencl: Mali reported invalid
     * subgroup size=0`, then `backend 'GPUOpenCL' was not found` and every DiT launch exited 1. Kept per phone.
     */
    @Volatile
    var failed: Boolean = false
        private set
    internal fun failedForTest(f: Boolean) { failed = f }

    /**
     * ⭐⭐ A chip known not to be a Snapdragon: this route's models run there on the CPU from the first start. The engine's OpenCL takes an Adreno
     * alone: Xclipse and PowerVR are refused by name, and 30 of its programs do not build for a Mali (`docs/GPU-ROUTES.md` §8, 2027-01-02). The
     * engine, the Q4_0 build and the tiny decoder stay the route's own, as [failed] left them on a Pixel 6 Pro: NitroFusion 2, 512x512, 1 step,
     * 4 min 54 s (GitHub #147). ⚠ The other build flavour keeps what it had.
     */
    fun offSnapdragon(caps: DeviceProbe.Caps = DeviceProbe.caps(), play: Boolean = playForTest ?: BuildConfig.PLAY): Boolean =
        !play && caps.noNpu && !caps.qualcomm

    /** ⭐ Settings shows its switch only where a model of this phone can take the route. */
    fun switchShown(caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean = hasOpenCl && !offSnapdragon(caps)

    /** ⚠ A test's build in place of this one. */
    @androidx.annotation.VisibleForTesting
    internal var playForTest: Boolean? = null

    /** ⭐ The route's models run on the CPU here: learned ([failed]), or known beforehand ([offSnapdragon]). */
    fun onCpu(caps: DeviceProbe.Caps = DeviceProbe.caps()): Boolean = failed || offSnapdragon(caps)

    private const val PREFS = "device_probe"
    private const val FAILED_KEY = "gpu_route_failed"

    fun load(context: Context) {
        failed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(FAILED_KEY, false)
        DitRoute.load(context)
        MnnRoute.load(context)
        DitDecoder.load(context)
    }

    /** ⚠ Pure: a launch log whose GPU backend never came up. */
    fun openClFailed(tail: List<String>): Boolean = tail.any { "backend 'GPUOpenCL' was not found" in it }

    /** ⭐ Remember [failed] after a launch that died of [openClFailed]. True when NEW: the caller relaunches once. */
    fun learnFailed(context: Context, tail: List<String>): Boolean {
        if (failed || !openClFailed(tail)) return false
        failed = true
        RenderSettings.changed() // ⚠ The DiT moves to the CPU: the next Run renders again.
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(FAILED_KEY, true).apply()
        android.util.Log.w("DitGpu", "the GPU's OpenCL would not start: DiT models run on the CPU from now on")
        return true
    }

    /** The DiT on the GPU; the text encoder and the (tiny) decoder on the CPU, as measured. */
    const val BACKEND = "diffusion=GPUOpenCL,te=CPU,vae=CPU"

    /**
     * ⭐ `dit/080`'s cuts at the measured settings: matmuls ≤ 15 GFLOP a dispatch (f16 weights x4), attention 4 heads x
     * 1,024 query rows, a 1 ms turn for the screen after every op; ~4 % slower than none (198 against 206 s of
     * sampling). The last two are the Adreno kernels' own switches, as the fork's numbers were measured.
     */
    val ENV: Map<String, String> = mapOf(
        "GGML_OPENCL_MM_MAX_GFLOP" to "15",
        "GGML_OPENCL_FA_SPLIT_HEADS" to "4",
        "GGML_OPENCL_FA_SPLIT_Q" to "1024",
        "GGML_OPENCL_YIELD_EVERY" to "1",
        "GGML_OPENCL_YIELD_US" to "1000",
        "GGML_OPENCL_Q4_0_DENSE_DP4A" to "1",
        "GGML_OPENCL_XMEM_SDPA" to "1",
    )

    /**
     * ⚠⚠ [ENV] for [spec]: Z-Image without the Adreno xmem attention, which renders it as stripes and noise (every Z-Image
     * GPU run since 2026-10-28; sd-cli 512² 4 steps: the fox with `XMEM_SDPA=0`, garbage with it on, with or without
     * DP4A). Klein is right with it (`docs/GPU-ROUTES.md` §8).
     */
    fun envFor(spec: ModelSpec?, soc: String = DeviceProbe.caps().soc): Map<String, String> {
        val base = if (measuredOn(soc)) ENV else ENV + PLAIN
        return if (spec?.family == Family.ZIMAGE) base + ("GGML_OPENCL_XMEM_SDPA" to "0") else base
    }

    /**
     * ⚠⚠ [ENV]'s Adreno switches and cut sizes were measured on ONE GPU, the S25's Adreno 830 (SM8750). Elsewhere they
     * failed three ways (2026-11-04, from the testers' logs): an Adreno 825 (SM8735, GitHub #83) aborted in the first DiT
     * segment with `CL_INVALID_WORK_GROUP_SIZE`; an Adreno 735 (8s Gen 3) rendered noise; an Adreno 730 (SM8450, Saved
     * #7647-7649) rendered grey and the app froze on a touch, its RenderThread waiting on a GPU fence behind the DiT's
     * dispatches. The grey was `dit/080`'s matmul chunks on the plain Q4_0 GEMM (a GPU without the dense DP4A kernel),
     * fixed by engine `dit/085` (the S25 with DP4A off: grey before, the fox after, 27 dB from the default). ⇒ any other
     * chip runs the plain kernels in smaller pieces ([PLAIN]): measured right on the S25 (sampling 87 s against 77 at 512²).
     */
    internal fun measuredOn(soc: String): Boolean = soc.uppercase().startsWith("SM8750")

    /** ⚠ Off any measured GPU: no dense-DP4A Q4_0 or xmem attention kernels, dispatches a third of the size. */
    val PLAIN: Map<String, String> = mapOf(
        "GGML_OPENCL_Q4_0_DENSE_DP4A" to "0",
        "GGML_OPENCL_XMEM_SDPA" to "0",
        "GGML_OPENCL_MM_MAX_GFLOP" to "5",
        "GGML_OPENCL_FA_SPLIT_Q" to "256",
    )

    /**
     * ⭐ A tiny decoder (madebyollin's TAE family, MIT) that decodes in place of the VAE (backend 052's `NM_DIT_TAESD`).
     * The VAE on this GPU took ~4 min at 1024² in 488 ms dispatches, ~7 min on the CPU; taef2 on the CPU 13.5 s, and
     * Klein's 512² picture looked the same by eye. [DitDecoder] Full keeps the full VAE.
     * ⚠ The engine then READS a picture with its small encoder too (image to image, SnapRef's reference): one runner does both.
     */
    data class Tae(val file: String, val url: String, val bytes: Long, val fallbackUrl: String? = null)

    /** For the FLUX.2 VAE (Klein). */
    val TAEF2 = Tae("taef2.safetensors", "https://huggingface.co/madebyollin/taef2/resolve/bd244ebfe4398c84fbf312a2f1c868c676b500e3/taef2.safetensors", 10_723_524L)

    /** For the FLUX.1 VAE Z-Image decodes with. */
    val TAEF1 = Tae(
        "taef1.safetensors", "https://huggingface.co/madebyollin/taef1/resolve/b1b2d00e9e440cfbf3dedb34266864da86016ceb/diffusion_pytorch_model.safetensors",
        9_848_636L,
    )

    /**
     * ⭐ For Qwen Image 2.1's VAE (engine `dit/290`), on the 8s chips with Turbo alone ([ModelSpec.qwenOnSChip]). S25 held to them, 1024x1024: 120 s
     * a picture against 351 with the full decoder on the CPU. ⚠ A file of the MODEL ([ModelCatalog.QWEN21_TAE]), not of the engine: no other model wants it.
     */
    val TAEQI21 = Tae(
        "taeqi2_1.safetensors",
        "https://huggingface.co/madebyollin/taeqi2_1/resolve/5d62f11fee0068b4df7bd699ddab685e32174010/taeqi2_1.safetensors", 30_591_264L,
    )

    val ALL = listOf(TAEF2, TAEF1)

    fun taeFor(spec: ModelSpec): Tae? = when (spec.family) {
        Family.FLUX2 -> TAEF2
        Family.ZIMAGE -> TAEF1
        else -> null
    }

    /** ⚠ Beside the engine, in internal storage ([BackendProcess.runtimeDir]): small, and fetched with it. */
    fun taeFile(context: Context, tae: Tae): File = File(BackendProcess.runtimeDir(context), tae.file)

    fun taesPresent(context: Context): Boolean = ALL.all { taeFile(context, it).length() == it.bytes }

    /**
     * ⭐ The tiny decoder on an INT8-only chip ([ModelSpec.i8HmxOn]), whose NPU cannot run the full one ([int8Tae]). Anima's: the
     * file the 8 Gen 1 route decodes with. S25 forced to v73, 1024x1024, 10 steps: 46 s a picture, 9 of them the decode, against 104.
     * ⚠ Fetched with the engine ([DitEngine.install]); null without it or with [DitDecoder] on Full, then the CPU decodes.
     */
    fun int8TinyDecoder(context: Context, spec: ModelSpec?): String? {
        val tae = int8Tae(spec) ?: return null
        return smallFile(context, spec!!, tae)
    }

    /** ⭐ Where [tae] lies for [spec]: beside the engine, or in the model's own folder. */
    private fun fileFor(context: Context, spec: ModelSpec, tae: Tae): File =
        if (tae == TAEQI21) File(spec.dir(context), tae.file) else taeFile(context, tae)

    /** ⚠ Null too when it is missing, damaged, or the person chose Full. */
    private fun smallFile(context: Context, spec: ModelSpec, tae: Tae): String? =
        fileFor(context, spec, tae).takeIf { !DitDecoder.full(spec.id) && it.length() == tae.bytes }?.absolutePath

    /**
     * ⭐⭐ Pure: the small decoder [spec] has on this phone and route, or null where its full one runs well ([DitDecoder]'s choice is shown
     * only where this answers): on the GPU route [taeFor], on an INT8-only NPU [int8Tae]. Nothing on an 8 Elite's NPU.
     */
    fun smallTae(
        spec: ModelSpec?, caps: DeviceProbe.Caps = DeviceProbe.caps(), pick: RunOn? = null,
        /** ⭐ The GPU's own program draws it ([GpuSteps]): on an older Snapdragon the launch's answer, not the model's. */
        program: Boolean = GpuSteps.wants(spec, caps) || (pick == null || pick == RunOn.AUTO) && GpuSteps.draws(spec, caps),
    ): Tae? = when {
        spec == null || !spec.isDit || DitRoute.hexAnima(spec, caps, pick) -> null
        program -> int8Tae(spec)
        DitRoute.gpu(spec, caps, pick ?: DitRoute.choice(spec.id)) && taeFor(spec) != null -> taeFor(spec)
        else -> int8Tae(spec).takeIf { spec.i8HmxOn(caps) }
    }

    /** ⭐ The small decoder a launch would take now, by its file; null = the full one. What a running engine is compared with ([BackendProcess.decoderStale]). */
    fun smallNow(context: Context, spec: ModelSpec?, caps: DeviceProbe.Caps, program: Boolean = GpuSteps.wants(spec, caps) || BackendProcess.launchedGpuSteps): String? =
        smallTae(spec, caps, program = program)?.let { smallFile(context, spec!!, it) }

    /**
     * ⭐ Which one: Anima's Wan-space [HexAnima.TAEW21], Z-Image's [TAEF1] (Telegram #9493: a real 8s Gen 3 spent 295 of a
     * picture's 452 s in the full VAE on its CPU), Qwen Image 2.1 Turbo's [TAEQI21]. ⚠ Not the Qwen base or an import, which nobody ran there
     * with it. Null for the families whose own decoder runs on the INT8 unit
     * ([BackendProcess.int8Decode]) or has no tiny one here.
     */
    fun int8Tae(spec: ModelSpec?): Tae? = when (spec?.family) {
        Family.ANIMA_DIT -> HexAnima.TAEW21
        Family.ZIMAGE -> TAEF1
        Family.QWEN21 -> TAEQI21.takeIf { spec.id in DitRoute.INT8_MODELS }
        else -> null
    }

    /**
     * ⭐ [int8TinyDecoder] for a launch on [caps], which also fetches the file when it is missing on a chip that decodes with it: the
     * engine's install only logged a failed fetch and never came back to it, so every later picture took the slow decode.
     * ⚠ In the background: this launch decodes on the CPU, the next one finds the file. One try per [TAE_RETRY_MS], failed or not.
     */
    fun launchTinyDecoder(
        context: Context, spec: ModelSpec?, caps: DeviceProbe.Caps,
        now: Long = android.os.SystemClock.elapsedRealtime(),
        background: (() -> Unit) -> Unit = { kotlin.concurrent.thread(name = "tiny-decoder", isDaemon = true) { it() } },
        fetch: (Tae) -> Unit = { installInt8Tae(context, it, {}, { false }, fileFor(context, spec!!, it)) },
    ): String? {
        int8TinyDecoder(context, spec)?.let { return it }
        val tae = int8Tae(spec) ?: return null
        if (DitDecoder.full(spec!!.id) || !spec.i8HmxOn(caps) && !(offSnapdragon(caps) && runs(spec, caps))) return null
        synchronized(taeTried) {
            if (taeTried[tae.file]?.let { now - it < TAE_RETRY_MS } == true) return null
            taeTried[tae.file] = now
        }
        Log.i(TAG, "${tae.file} is missing: fetching it in the background, this launch decodes on the CPU")
        background {
            runCatching { fetch(tae) }
                .onSuccess { Log.i(TAG, "${tae.file} is here: the next launch decodes with it") }
                .onFailure { Log.w(TAG, "${tae.file}: ${it.message}; next try in ${TAE_RETRY_MS / 60_000} minutes at the earliest") }
        }
        return null
    }

    internal const val TAE_RETRY_MS = 30 * 60_000L

    /** When each tiny decoder was last asked for, this process. */
    internal val taeTried = HashMap<String, Long>()

    /** ⚠ Blocking. [int8TinyDecoder]'s file, once, on a chip that decodes with it. A failure is the caller's to log: the CPU decodes without it. */
    fun installInt8Tae(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean) {
        for (tae in listOf(HexAnima.TAEW21, TAEF1)) installInt8Tae(context, tae, onProgress, isCancelled)
    }

    @Synchronized  // the engine's install and [launchTinyDecoder] write the same `.part`
    private fun installInt8Tae(
        context: Context, tae: Tae, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean, dest: File = taeFile(context, tae),
    ) {
        if (dest.length() == tae.bytes) return
        val part = File(dest.path + ".part")
        try {
            UpscalerCatalog.download(Prefs.apply(tae.url), part, tae.bytes, onProgress, isCancelled)
        } catch (e: java.io.IOException) {
            if (isCancelled()) throw e
            UpscalerCatalog.download(Prefs.apply(tae.fallbackUrl ?: throw e), part, tae.bytes, onProgress, isCancelled)
        }
        if (part.length() != tae.bytes || !part.renameTo(dest)) {
            part.delete()
            throw java.io.IOException("${tae.file}: not the ${tae.bytes} bytes expected")
        }
    }

    /** ⚠ Blocking. Each through a `.part` and a length check, as every other download. */
    fun installTaes(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean) {
        for (tae in ALL) {
            val dest = taeFile(context, tae)
            if (dest.length() == tae.bytes) continue
            val part = File(dest.path + ".part")
            UpscalerCatalog.download(Prefs.apply(tae.url), part, tae.bytes, onProgress, isCancelled)
            if (part.length() != tae.bytes) {
                val got = part.length()
                part.delete()
                throw java.io.IOException("${tae.file}: downloaded $got bytes, expected ${tae.bytes}")
            }
            if (!part.renameTo(dest)) throw java.io.IOException("${tae.file}: cannot move into place")
        }
    }

    /**
     * ⭐ The launch environment for [spec] on the GPU, or empty when it does not take the route: the device spec,
     * the cuts, and the tiny decoder when it is present and [DitDecoder] is not on Full.
     */
    fun launchEnv(context: Context, spec: ModelSpec?, caps: DeviceProbe.Caps = DeviceProbe.caps()): Map<String, String> {
        if (!runs(spec, caps)) return emptyMap()
        return buildMap {
            put("NM_DIT_BACKEND", if (onCpu(caps)) BlankDiagnosis.CPU_ALL else BACKEND)
            putAll(envFor(spec, caps.soc))
            // ⚠ Off a Snapdragon the engine may have come without it (no OpenCL driver, so not the GPU's): fetched for the next launch.
            spec?.let(::taeFor)?.let { smallFile(context, spec, it) ?: if (offSnapdragon(caps)) launchTinyDecoder(context, spec, caps) else null }
                ?.let { put("NM_DIT_TAESD", it) }
            put("NM_DIT_THREADS", threads().toString())
            // im2col decodes faster (17 against 24 s, 4 threads) for a 1 GB bigger buffer: only where it fits.
            if (caps.ramBytes >= ROOMY_RAM) put("NM_DIT_VAE_DIRECT", "0")
        }
    }

    /**
     * The CPU threads for the text encoder and the decoder: the GPU leaves the cores free. sd-cli, Klein 1024²: 8
     * against the backend's default 4, text 12.2 against 18.9 s, taef2 12.0 against 17.3 s, the GPU steps unchanged.
     * ⚠ In the app both run slower (17.4 and 27.7 s): its backend sits in Android's `background` cpu cgroup while the
     * activity is not on screen.
     */
    fun threads(): Int = java.lang.Runtime.getRuntime().availableProcessors().coerceIn(4, 8)

    /** A 12 GB phone reports ~11 GiB; an 8 GB one ~7.5. */
    const val ROOMY_RAM = 10L shl 30
}
