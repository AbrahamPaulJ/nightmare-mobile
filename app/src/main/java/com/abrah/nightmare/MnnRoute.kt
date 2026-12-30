package com.abrah.nightmare

import android.content.Context
import java.io.File

/**
 * ⭐⭐ Where an MNN model renders: SD 1.5 ([ModelCatalog.SD15_CPU]) and SDXL ([ModelCatalog.SDXL_MNN]), the two that need no NPU. The GPU
 * through OpenCL, or the CPU, asked per request (`use_opencl`), so a change of route needs no other files.
 *
 * - **Auto**: SD 1.5 on the GPU of a Snapdragon (Adreno), on the CPU of every other chip: a Mali has drawn broken SD 1.5 pictures through this very
 *   library (local-dream #76), and none was ever measured here. SDXL keeps the GPU wherever there is OpenCL, as it always had.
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
            RunOn.AUTO -> !failed && (caps.qualcomm || spec.backendType == ModelCatalog.SDXL_MNN)
            else -> false
        }

    /** ⭐ The route of the engine that runs now, or null when it is no MNN model's. */
    fun runningOnGpu(): Boolean? =
        BackendProcess.launchedKey?.takeIf { isType(it.type) }?.let { key -> ModelCatalog.byId(key.model)?.let { gpu(it) } ?: false }

    /** ⭐ The last picture was asked of the GPU ([Ops.sample] sets it): only then is a failure held against it. */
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
     * ⚠ [exit] is null while the engine lives.
     */
    fun learnFailed(context: Context, model: String?, exit: BackendProcess.Exit?, error: String): Boolean {
        if (!lastOnGpu || !broke(exit, error)) return false
        lastOnGpu = false
        failed = true
        RenderSettings.changed()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(FAILED_KEY, true).apply()
        if (model != null && DitRoute.choice(model) == RunOn.GPU) DitRoute.set(context, model, RunOn.AUTO)
        android.util.Log.w("MnnRoute", "the GPU failed: MNN models run on the CPU from now on")
        return true
    }
}
