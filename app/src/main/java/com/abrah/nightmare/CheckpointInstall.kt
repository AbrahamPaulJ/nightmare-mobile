package com.abrah.nightmare

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * ⭐⭐ TG-049: download one CivitAI checkpoint version for the import ([LoraSources.Kind.CHECKPOINT], the browser's
 * Checkpoints). The sibling of [LoraInstall]: the URL resolved per attempt ([LoraSources.resolve], the key never sent to
 * the storage host), the app's one downloader with its resume and size rules ([ModelInstaller.fetch]), the SHA-256 the
 * site publishes checked. What it does not do is keep the file: the view model hands it to `CustomModels.importDit`
 * (the Models "+" import) and deletes it after, so a model lives in one place only.
 *
 * ⚠ Blocking. Call from `Dispatchers.IO`.
 */
object CheckpointInstall {

    /** @return the downloaded file, whole and checked, in the downloads scratch dir ([ModelCatalog.downloads]). */
    fun download(
        context: Context,
        version: LoraSources.Version,
        key: String?,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean,
    ): File {
        val file = version.file ?: throw IOException("this version has no model file")
        onProgress(ModelInstaller.Progress("connecting", 0, 0))
        val resolved = LoraSources.resolve(file, key)
        val scratch = ModelCatalog.downloads(context).apply { mkdirs() }
        // ⚠ Named by the version, so a second try resumes the same part file.
        val ext = if (file.name.endsWith(".gguf", ignoreCase = true)) "gguf" else "safetensors"
        val part = File(scratch, "ckpt_${version.id.filter { it.isLetterOrDigit() }.take(16)}.$ext.part")
        // ⚠ Room for the download AND the import's own copy (a 16-bit file is converted, others are copied in).
        ModelInstaller.requireFreeSpace(scratch, 2 * resolved.bytes - part.length().coerceAtMost(resolved.bytes))
        ModelInstaller.fetch(resolved.url, part, resolved.bytes, "downloading", onProgress, isCancelled)
        if (file.sha256 != null) {
            onProgress(ModelInstaller.Progress("verifying", resolved.bytes, resolved.bytes))
            if (!LoraInstall.matches(part, file.sha256)) {
                part.delete()
                throw IOException("the download is damaged (SHA-256 does not match). Download again.")
            }
        }
        return part
    }

    /** ⭐ The family a browser family stands for, when the file's own tensor names do not say ([CustomModels.ditFamilyOf]). */
    fun familyOf(target: LoraSources.Target): Family? = when (target) {
        LoraSources.Target.ANIMA -> Family.ANIMA_DIT
        LoraSources.Target.FLUX2 -> Family.FLUX2
        LoraSources.Target.ZIMAGE -> Family.ZIMAGE
        LoraSources.Target.KREA -> Family.KREA2
        else -> null
    }
}
