package com.abrah.nightmare.vlm

import android.content.Context
import com.abrah.nightmare.DescribeModel
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ModelFiles
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.R

/**
 * ⭐⭐ The Chat's model on this phone, experimental (Abraham, 2026-12-30): Qwen3.5-4B, unsloth's Q4_0, which the NPU runs natively. It runs in
 * [VisionDescriber]'s process and under its memory rule ([VisionDescriber.chat]), is listed with the other prompt models, and is
 * the Chat's alone: [PromptSources.ENCODERS] does not name it, so Enhance and Describe never pick it.
 * ⭐ Tested on the PC with this very file (39 requests, 20 turns of long chats); its text on a phone's NPU and its seconds: not run yet.
 */
object PhoneChat : DescribeModel {
    override val id = "qwen35chat"
    override val label = "Qwen3.5 4B"
    override val labelRes = R.string.chat_model_label

    /** ⚠ A fixed revision: the size is the check at install, and the page's file could change under it. */
    private const val MODEL =
        "https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/e87f176479d0855a907a41277aca2f8ee7a09523/Qwen3.5-4B-Q4_0.gguf"
    private const val MODEL_BYTES = 2_583_221_408L

    /** The published file's ([check]). */
    internal const val SHA256 = "298fcb5fe7a77ccc79745ae24751560c5ac56874caff4bb39b1f2055bd72b8bb"

    private val FILES = ModelFiles("qwen35chat", "", listOf(MODEL to MODEL_BYTES))

    override val bytes: Long get() = FILES.bytes + VlmEngine.BYTES

    /** ⭐ Where it is offered: 8 Gen 3 and newer (two NPU sessions), and where [VisionDescriber] is (the engine's cores, 10 GB of RAM). */
    val offered: Boolean by lazy { offeredOn(VisionDescriber.offered, runCatching { DeviceProbe.caps() }.getOrNull()) }

    internal fun offeredOn(engineRuns: Boolean, caps: DeviceProbe.Caps?): Boolean =
        engineRuns && caps != null && VisionDescriber.devicesFor(caps) == VisionDescriber.TWO_SESSIONS

    internal fun source(context: Context) =
        PromptSources.Source(PromptSources.Kind.QWEN35_4B, FILES.file(context, MODEL), MODEL_BYTES)

    /** ⭐ Its own file, whole: the engine beside it stays while this is here ([VisionDescriber.delete]). */
    internal fun filesHere(context: Context): Boolean = FILES.isInstalled(context)

    /** ⭐ Holds the sha256 the file was found to have: another pinned file is checked anew. */
    private fun checked(context: Context) = java.io.File(FILES.dir(context), ".sha256-ok")

    /** ⭐ What the popup asks for: the engine alone (5.5 MB) when the model is here ([VisionDescriber.missingFor]). */
    internal fun missing(context: Context): DescribeModel = if (filesHere(context)) VlmEngineModel else this

    override fun fetchBytes(context: Context): Long = missing(context).bytes

    @Volatile
    override var installed: Boolean = false
        private set

    override fun refresh(context: Context) { installed = isInstalled(context) }

    override fun isInstalled(context: Context): Boolean = filesHere(context) && VlmEngine.isInstalled(context)

    override fun bytesOnDisk(context: Context): Long = FILES.bytesOnDisk(context)

    override fun leftBytes(context: Context): Long =
        // ⚠ The app killed between the engine and the model's first byte: the engine is this download's (its folder is here), not Smart describe's.
        FILES.leftBytes(context).takeIf { it > 0L }
            ?: if (FILES.dir(context).exists() && VisionDescriber.sources(context).isEmpty()) VlmEngine.bytesOnDisk(context) else 0L

    override fun install(context: Context, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean) {
        val total = fetchBytes(context)
        // ⚠ An earlier start's engine is not somebody else's.
        val hadEngine = VlmEngine.isInstalled(context) && !FILES.dir(context).exists()
        FILES.dir(context).mkdirs()
        // ⚠ A file fetched again is checked again.
        if (!filesHere(context)) checked(context).delete()
        try {
            VlmEngine.install(context, { p -> onProgress(ModelInstaller.Progress(p.phase, p.done, total)) }, isCancelled)
            FILES.install(context, context.getString(labelRes), { p ->
                onProgress(ModelInstaller.Progress(p.phase, VlmEngine.BYTES + p.done, total))
            }, isCancelled)
            check(context, onStart = { onProgress(ModelInstaller.Progress("verifying", total, total)) }, isCancelled = isCancelled)
        } catch (e: Exception) {
            // ⚠ Stopped before a byte of the model came: the engine it fetched is nobody's, and Smart describe's card read "Incomplete" for it.
            if (FILES.leftBytes(context) == 0L) {
                FILES.dir(context).deleteRecursively()
                if (!hadEngine) dropEngine(context)
            }
            throw e
        }
        refresh(context)
    }

    /** ⚠ [ModelFiles] looks at the size alone: a damaged file of the right size would be loaded. Once, then [checked] says so.
     * ⭐ After the download, or before the first answer when the app was killed in between ([com.abrah.nightmare.agent.PhoneChatModel]). */
    internal fun check(context: Context, sha256: String = SHA256, onStart: () -> Unit = {}, isCancelled: () -> Boolean = { false }) {
        if (runCatching { checked(context).readText() }.getOrNull() == sha256) return
        onStart()
        val file = source(context).model
        if (!com.abrah.nightmare.LoraInstall.sha256(file, isCancelled).equals(sha256, ignoreCase = true)) {
            file.delete()
            refresh(context)
            throw java.io.IOException("the download is damaged (SHA-256 does not match). Download again.")
        }
        checked(context).writeText(sha256)
    }

    /** ⚠ The engine goes with the last model that runs on it. */
    private fun dropEngine(context: Context) {
        if (VisionDescriber.sources(context).isEmpty()) VlmEngine.delete(context)
    }

    override fun delete(context: Context) {
        VisionDescriber.trim()
        VisionDescriber.forgetDevices(context, source(context))
        FILES.dir(context).deleteRecursively()
        dropEngine(context)
        refresh(context)
    }

    override fun trim() = VisionDescriber.trim()
}
