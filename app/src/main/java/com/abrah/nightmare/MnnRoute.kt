package com.abrah.nightmare

import android.content.Context
import java.io.File

/**
 * ⭐⭐ Where an MNN model renders: SD 1.5 ([ModelCatalog.SD15_CPU]) and SDXL ([ModelCatalog.SDXL_MNN]), the two that need no NPU. The GPU
 * through OpenCL, or the CPU, asked per request (`use_opencl`), so a change of route needs no other files.
 *
 * - **Auto**: SD 1.5 on the GPU of a Snapdragon (Adreno), on the CPU of every other chip: a Mali has drawn broken SD 1.5 pictures through this very
 *   library (local-dream #76), and none was ever measured here. ⚠ SDXL asks for the GPU on every phone, as it always has, and nothing learned moves it.
 * - **GPU / CPU**: the person's pick, on the model's Run on ([DitRoute], which asks here for these models).
 */
object MnnRoute {

    fun isType(backendType: String?): Boolean = backendType == ModelCatalog.SD15_CPU || backendType == ModelCatalog.SDXL_MNN

    fun takes(spec: ModelSpec?): Boolean = isType(spec?.backendType)

    /** ⭐ The Mali driver holds OpenCL itself, and a Pixel names its library differently: MNN looks for both, the DiT engine for neither. */
    private val MORE_OPENCL = listOf(MALI, "/vendor/lib64/libOpenCL-pixel.so")
    private const val MALI = "/vendor/lib64/egl/libGLES_mali.so"

    private val detected: Boolean by lazy { MORE_OPENCL.any { File(it).isFile } }

    val hasOpenCl: Boolean get() = DitGpu.openClForTest ?: (DitGpu.hasOpenCl || detected)

    /** ⭐ The folder a Mali driver really lies in, for the engine's library path; null on another phone. */
    val driverDir: String? by lazy {
        runCatching { File(MALI).takeIf { it.isFile }?.canonicalFile?.parentFile?.absolutePath }.getOrNull()
    }

    /**
     * ⭐ [driverDir] for an engine of [type]: SD 1.5's alone. ⚠ Not SDXL's: a Mali driver that did not load without it would load now, and move SDXL's
     * Auto from the engine's own CPU to a GPU nobody checked.
     */
    internal fun launchDir(type: String?, dir: String? = driverDir): String? = dir.takeIf { type == ModelCatalog.SD15_CPU }

    /** ⭐ The GPU failed here once ([learnFailed]): Auto stays on the CPU. ⚠ A GPU pick by hand still tries it. */
    @Volatile
    var failed: Boolean = false
        private set

    @androidx.annotation.VisibleForTesting
    internal fun failedForTest(f: Boolean) { failed = f }

    private const val PREFS = "device_probe"
    private const val FAILED_KEY = "mnn_gpu_failed"

    fun load(context: Context) {
        failed = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(FAILED_KEY, false)
    }

    fun gpu(spec: ModelSpec, caps: DeviceProbe.Caps = DeviceProbe.caps(), pick: RunOn = DitRoute.choice(spec.id)): Boolean =
        hasOpenCl && when (pick) {
            RunOn.GPU -> true
            RunOn.AUTO -> spec.backendType == ModelCatalog.SDXL_MNN || !failed && caps.qualcomm
            else -> false
        }

    /**
     * ⭐ Whether a request to the engine of [type] with [spec] asks for the GPU. ⚠ SDXL's Auto asks without looking for a driver file, as it always
     * did: the engine knows more places than [hasOpenCl], and takes the CPU by itself where it finds none.
     */
    internal fun asksGpu(type: String?, spec: ModelSpec?): Boolean = when (type) {
        ModelCatalog.SDXL_MNN -> spec == null || DitRoute.effective(spec) != RunOn.CPU
        ModelCatalog.SD15_CPU -> spec != null && gpu(spec)
        else -> false
    }

    /** ⭐ Where [spec]'s next picture is drawn, for the run log and Info, or null when it is no MNN model. They said "NPU" of every model but a DiT. */
    fun where(spec: ModelSpec?): String? = spec?.takeIf { takes(it) }?.let { if (DitRoute.gpu(it)) "GPU" else "CPU" }

    /** ⭐ [asksGpu] of the engine that runs now, noting for [learnFailed] whether SD 1.5 is on the GPU. */
    fun forRequest(): Boolean {
        val key = BackendProcess.launchedKey
        val on = asksGpu(key?.type, key?.let { ModelCatalog.byId(it.model) })
        lastOnGpu = on && key?.type == ModelCatalog.SD15_CPU
        return on
    }

    /** ⭐ The last picture was SD 1.5's and asked of the GPU ([forRequest]): only then is a failure held against it. */
    @Volatile
    internal var lastOnGpu: Boolean = false

    /**
     * ⚠ Pure: this failure is the GPU's. The engine crashed, or said it could not build a network there, or drew one flat colour.
     * ⚠ Not an end this app asked for, nor Android taking memory back (137): those say nothing about the GPU.
     */
    internal fun broke(exit: BackendProcess.Exit?, error: String): Boolean =
        BLANK in error || ("MNN" in error && "Fail" in error) || (exit != null && !exit.byApp && exit.code != 0 && exit.code != 137)

    /** The words of [Ops]' blank check. */
    internal const val BLANK = "returned a blank picture"

    /**
     * ⭐ Remembers a GPU that failed on the picture just asked for, and takes a GPU pick of [model] back. True when the next Run goes to the CPU.
     * ⚠ [exit] is null while the engine lives. ⚠ [model], the one that failed, must be SD 1.5's: a cancelled picture leaves [lastOnGpu] on, and another
     * model's crash after it was taken for the GPU's.
     */
    fun learnFailed(context: Context, model: String?, exit: BackendProcess.Exit?, error: String): Boolean {
        if (!lastOnGpu || model == null || ModelCatalog.byId(model)?.backendType != ModelCatalog.SD15_CPU || !broke(exit, error)) return false
        lastOnGpu = false
        failed = true
        RenderSettings.changed()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(FAILED_KEY, true).apply()
        if (DitRoute.choice(model) == RunOn.GPU) DitRoute.set(context, model, RunOn.AUTO)
        android.util.Log.w("MnnRoute", "the GPU failed: SD 1.5 runs on the CPU from now on")
        return true
    }
}
