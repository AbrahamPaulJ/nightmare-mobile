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
        /** The family to assume when the file does not say, as the import does ([familyOf]). */
        expect: Family?,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean,
    ): File {
        val file = version.file ?: throw IOException("this version has no model file")
        onProgress(ModelInstaller.Progress("connecting", 0, 0))
        val resolved = LoraSources.resolve(file, key)
        if (!file.name.endsWith(".gguf", ignoreCase = true)) {
            onProgress(ModelInstaller.Progress("checking the file", 0, 0))
            refusal(context, resolved, expect)?.let { throw it }
        }
        val scratch = ModelCatalog.downloads(context).apply { mkdirs() }
        // ⚠ Named by the version, so a second try resumes the same part file.
        val ext = if (file.name.endsWith(".gguf", ignoreCase = true)) "gguf" else "safetensors"
        val part = File(scratch, "ckpt_${version.id.filter { it.isLetterOrDigit() }.take(16)}.$ext.part")
        // ⚠ Room for the download AND the import's own copy (a 16-bit file is converted, others are copied in).
        ModelInstaller.requireFreeSpace(scratch, 2 * resolved.bytes - ModelInstaller.partialBytes(part).coerceAtMost(resolved.bytes))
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

    /**
     * ⭐⭐ Why the import would refuse this `.safetensors`, read off its header over the network BEFORE its gigabytes: the import's own checks
     * ([CustomModels.checkDit], [CustomModels.packedTensorProblem], [CustomModels.packedUnnamed]), so the same words. ⚠ Null when it could not be read (a server
     * without byte ranges, a dropped line): the download goes on, and the import checks the file as it always did.
     */
    internal fun refusal(context: Context, at: LoraSources.Resolved, expect: Family?): IOException? {
        val remote = RemoteFile(at)
        val head = runCatching { CustomModels.ditHeader(remote::open) }.getOrNull() ?: return null
        val kind = CustomModels.kindOfHeader(head.json) as? CustomModels.ImportKind.Checkpoint ?: return null
        runCatching { CustomModels.checkDit(head, kind.family ?: expect) }.exceptionOrNull()?.let { return it as? IOException }
        if (CustomModels.packedUnnamed(head)) return IOException(context.getString(R.string.import_packed_unnamed))
        return runCatching { CustomModels.packedTensorProblem(head, remote::open) }.getOrNull()?.let { IOException(it) }
    }

    /** A file on a server as a stream: a skip costs nothing, a read fetches at least [WINDOW] bytes, and the last window is kept. */
    private class RemoteFile(private val at: LoraSources.Resolved) {
        private var from = 0L
        private var window = ByteArray(0)

        fun open(): java.io.InputStream = object : java.io.InputStream() {
            private var pos = 0L
            override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (pos >= at.bytes) return -1
                if (pos < from || pos >= from + window.size) {
                    window = LoraSources.range(at.url, pos, minOf(at.bytes, pos + maxOf(len, WINDOW)))
                    from = pos
                }
                val n = minOf(len.toLong(), from + window.size - pos).toInt()
                window.copyInto(b, off, (pos - from).toInt(), (pos - from).toInt() + n)
                pos += n
                return n
            }
            override fun skip(n: Long): Long = n.coerceIn(0, at.bytes - pos).also { pos += it }
        }
    }

    private const val WINDOW = 64 shl 10

    /** ⭐ The family a browser family stands for, when the file's own tensor names do not say ([CustomModels.ditFamilyOf]). */
    fun familyOf(target: LoraSources.Target): Family? = when (target) {
        LoraSources.Target.ANIMA -> Family.ANIMA_DIT
        LoraSources.Target.FLUX2 -> Family.FLUX2
        LoraSources.Target.ZIMAGE -> Family.ZIMAGE
        LoraSources.Target.KREA -> Family.KREA2
        else -> null
    }
}
