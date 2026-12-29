package com.abrah.nightmare.vlm

import android.content.Context
import com.abrah.nightmare.BuildConfig
import java.io.File
import java.io.IOException

/**
 * ⚠⚠ A trial build only (`-PengineTry`, version name `…-enginetry`): times a text engine that is not published ([VlmEngine], `engines/vlm`)
 * against the installed one, which stays as it is. It loads `.so` files nobody has checked, so in a build people get a cable would be enough
 * to run any code as the app. ⚠ Every caller asks [BuildConfig.ENGINE_TRY] first, a constant: R8 then drops this class and the op's name.
 */
internal object EngineTry {
    const val OP = "vlm_engine_try"

    /** The engine being tried, until `off` or the app's end. */
    @Volatile
    var folder: File? = null
        private set

    /** The harness op: a folder with the engine's `.so` files, or `off`. */
    suspend fun op(ctx: Context, arg: String?, say: (String, Boolean) -> Unit) {
        try {
            // ⚠ The process loads its engine once.
            VisionDescriber.release(ctx)
            if (arg.isNullOrBlank() || arg == "off") {
                end(ctx)
                say("$OP: off, the installed engine", false)
            } else {
                start(ctx, File(arg)).forEach { say("  engine file $it", false) }
                say("$OP: on", false)
            }
        } catch (e: IOException) {
            say("$OP: FAILED ${e.message}", true)
        }
    }

    /** ⚠ Copied into the app's own files: an app may load a library from nowhere else. */
    fun start(ctx: Context, from: File): List<String> {
        if (!BuildConfig.ENGINE_TRY) throw IOException("not in this build")
        val files = from.listFiles { f -> f.name.endsWith(".so") }.orEmpty()
        if (files.none { it.name == VlmEngine.MAIN }) throw IOException("no ${VlmEngine.MAIN} in ${from.path}")
        end(ctx)
        val to = VlmEngine.trialDir(ctx).apply { mkdirs() }
        for (f in files) f.copyTo(File(to, f.name))
        folder = to
        return summed(to)
    }

    fun end(ctx: Context) {
        folder = null
        VlmEngine.clearTrial(ctx)
    }

    /** ⭐ Each `.so` in [at] with its sha256, so the trial's log names exactly what ran. */
    fun summed(at: File): List<String> =
        at.listFiles { f -> f.name.endsWith(".so") }.orEmpty().sortedBy { it.name }.map { "${it.name} ${VlmEngine.sha256(it)}" }
}
