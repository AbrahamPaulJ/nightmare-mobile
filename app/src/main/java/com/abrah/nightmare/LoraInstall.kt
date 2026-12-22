package com.abrah.nightmare

import android.content.Context
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * ⭐⭐ Download one LoRA version from the browser into `_loras`
 * (`docs/LORA-BROWSER.md`).
 *
 * ⚠⚠ Through [ModelInstaller.fetch] — the app's one downloader, with its resume
 * and size rules — never a second copy of them. What this adds is only what a
 * LoRA needs: the URL resolved per attempt ([LoraSources.resolve]), the SHA-256
 * the site publishes checked, and the trigger words saved as the LoRA's note.
 *
 * ⚠ Blocking. Call from `Dispatchers.IO`.
 */
object LoraInstall {

    /** @return the file name it was saved under in [BackendProcess.lorasDir]. */
    fun install(
        context: Context,
        version: LoraSources.Version,
        key: String?,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean,
    ): String {
        val file = version.file ?: throw IOException("this version has no .safetensors file")
        val dir = BackendProcess.lorasDir(context).apply { mkdirs() }
        onProgress(ModelInstaller.Progress("connecting", 0, 0))
        val resolved = LoraSources.resolve(file, key)
        if (resolved.bytes > LoraSources.MAX_LORA_BYTES) {
            throw IOException("${resolved.bytes shr 20} MB is too large to be a LoRA")
        }

        val name = targetName(dir, file, version, resolved.bytes, sources(context))
        val dest = File(dir, name)
        if (dest.isFile && dest.length() == resolved.bytes && matches(dest, file.sha256)) {
            saveTrigger(dir, name, version)
            record(context, name, file)
            return name
        }

        // ⚠ The part file sits in the downloads scratch dir, BESIDE the models
        // ([ModelCatalog.downloads]), so the finished file renames into place.
        val scratch = ModelCatalog.downloads(context).apply { mkdirs() }
        // ⚠ Audit A05-1: keyed by the file's own address. A Hugging Face version id is the path in the repo, the same
        // for every repo, so a cancelled download of one repo's file was resumed with another repo's bytes.
        val part = File(scratch, "lora_${file.url.hashCode().toUInt()}_$name.part")
        ModelInstaller.requireFreeSpace(scratch, resolved.bytes - part.length().coerceAtMost(resolved.bytes))
        ModelInstaller.fetch(resolved.url, part, resolved.bytes, "downloading", onProgress, isCancelled)

        if (file.sha256 != null) {
            onProgress(ModelInstaller.Progress("verifying", resolved.bytes, resolved.bytes))
            val got = sha256(part, isCancelled)
            if (!got.equals(file.sha256, ignoreCase = true)) {
                // ⚠ Deleted, not kept for a resume: the bytes are wrong, and
                // resuming would only append to them.
                part.delete()
                throw IOException("the download is damaged (SHA-256 does not match). Download again.")
            }
        }
        val was = LoraLibrary.held(context, dest)
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
        LoraLibrary.landed(context, dest, was)
        saveTrigger(dir, name, version)
        record(context, name, file)
        return name
    }

    /**
     * ⭐⭐ Audit A05-1: which address each downloaded LoRA came from, by its file name here. The browser called a
     * file "Installed" by name alone, and most Hugging Face LoRAs are `pytorch_lora_weights.safetensors`: after
     * the first, every other repo's file read "Installed" with a dead "Added" button.
     */
    fun sources(context: Context): Map<String, String> =
        context.getSharedPreferences(SOURCES, Context.MODE_PRIVATE).all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()

    private fun record(context: Context, name: String, file: LoraSources.LoraFile) {
        context.getSharedPreferences(SOURCES, Context.MODE_PRIVATE).edit().putString(name, file.url).apply()
    }

    private const val SOURCES = "lora_sources"

    /**
     * ⭐ What the browser asks [isHere] with: a file whose address is known answers for that address only; one with
     * no record (brought by hand, or downloaded before the record existed) answers for its name, as before.
     */
    fun hereKeys(names: Collection<String>, sources: Map<String, String>): Set<String> =
        names.mapTo(HashSet()) { n -> sources[n]?.let { "$FROM$it" } ?: n }

    fun isHere(file: LoraSources.LoraFile?, keys: Set<String>): Boolean =
        file != null && ("$FROM${file.url}" in keys || file.name in keys)

    private const val FROM = "from:"

    /**
     * ⭐ The file's own name — what a flow's `loras` param and the picker key
     * on. ⚠ A DIFFERENT file already under that name keeps its name; this one
     * gets the version id appended rather than overwriting someone's LoRA.
     */
    internal fun targetName(
        dir: File, file: LoraSources.LoraFile, version: LoraSources.Version, bytes: Long,
        sources: Map<String, String> = emptyMap(),
    ): String {
        // ⚠ No comma: a node's `loras` param is a comma list ([LoraSpec]), so `a,b.safetensors` read back as two.
        val base = File(file.name).name.replace(',', '_').ifBlank { "lora_${version.id}.safetensors" }
        // ⚠ Audit A05-1: the SAME file is the one from this address; with no record, the one of this length (two
        // rank-16 LoRAs saved by diffusers are the same length to the byte, so length alone renamed one over the other).
        fun same(name: String): Boolean {
            val f = File(dir, name)
            return !f.exists() || sources[name]?.let { it == file.url } ?: (f.length() == bytes)
        }
        if (same(base)) return base
        val stem = base.removeSuffix(".safetensors")
        // ⚠ A CivitAI version id is its own number; a Hugging Face one is the path, so the address makes the suffix.
        val id = version.id.substringAfterLast('/').filter { it.isLetterOrDigit() }.take(16)
        val safeId = if (id.isNotEmpty() && id.all { it.isDigit() }) id else file.url.hashCode().toUInt().toString(16)
        return generateSequence(0) { it + 1 }.map { n -> "${stem}_$safeId${if (n == 0) "" else "_$n"}.safetensors" }.first(::same)
    }

    /**
     * ⭐ The trigger words become the LoRA's note ([LoraNotes]) — its first line
     * is what "Add to prompt" appends. ⚠ Never over a note the person wrote.
     */
    private fun saveTrigger(dir: File, name: String, version: LoraSources.Version) {
        if (version.trigger.isEmpty()) return
        if (LoraNotes.read(dir).containsKey(name)) return
        LoraNotes.write(dir, name, version.trigger.joinToString(", "))
    }

    internal fun matches(f: File, sha: String?): Boolean = sha == null || sha256(f) { false }.equals(sha, ignoreCase = true)

    internal fun sha256(f: File, isCancelled: () -> Boolean): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                if (isCancelled()) throw ModelInstaller.Cancelled()
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
