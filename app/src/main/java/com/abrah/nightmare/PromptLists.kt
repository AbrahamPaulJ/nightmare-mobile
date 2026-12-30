package com.abrah.nightmare

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * ⭐⭐ Where the dice's prompts come from (Abraham, 2026-12-30: "download per model"): a small live index on Hugging Face names the newest list
 * of each family, so new prompts need no app update. ⚠ Never a size or a sha256 in this code: that would bring back the app update.
 */
object PromptLists {
    const val INDEX_URL = "${Prefs.HF_ORIGIN}AbrahamPJ/nightmare-prompts/resolve/main/index.json"

    /** One family's newest list as the index has it. [name]: the model's, as a person reads it. */
    data class Listed(val family: String, val name: String, val version: Int, val count: Int, val bytes: Long, val sha256: String, val url: String)

    /** ⚠ A list is some hundred kB; an index that says more is not ours. */
    private const val MAX_BYTES = 16L shl 20

    /**
     * Pure: the index [json]. ⚠ Refused whole when any of it is wrong. A family this app does not know is left out: it is a later version's.
     * ⚠ Only addresses on Hugging Face: the chosen mirror ([Prefs.apply]) serves nothing else.
     */
    fun readIndex(json: String): List<Listed> {
        val o = JSONObject(json)
        require(o.getInt("format") == 1) { "prompt lists: format ${o.getInt("format")}" }
        val a = o.getJSONArray("lists")
        val all = (0 until a.length()).map { a.getJSONObject(it) }.map { l ->
            Listed(
                l.getString("family"), l.getString("name"), l.getInt("version"), l.getInt("count"), l.getLong("bytes"),
                l.getString("sha256").lowercase(), l.getString("url"),
            )
        }
        for (l in all) {
            require(l.name.isNotBlank() && l.version > 0 && l.count > 0 && l.bytes in 1..MAX_BYTES) { "prompt lists: ${l.family} is incomplete" }
            require(Regex("[0-9a-f]{64}").matches(l.sha256)) { "prompt lists: ${l.family} has no sha256" }
            require(l.url.startsWith(Prefs.HF_ORIGIN)) { "prompt lists: ${l.family} is not on Hugging Face" }
        }
        require(all.map { it.family }.toSet().size == all.size) { "prompt lists: a family twice" }
        return all.filter { it.family in PromptPacks.NAMES }
    }

    private fun dir(context: Context) = File(context.filesDir, "prompts").apply { mkdirs() }
    private fun indexFile(context: Context) = File(dir(context), "index.json")
    internal fun file(context: Context, family: String) = File(dir(context), "$family.json")

    /** The last good index, kept for a phone without a network. Empty: none was ever read. */
    fun known(context: Context): List<Listed> =
        runCatching { readIndex(indexFile(context).readText()) }.getOrDefault(emptyList())

    /**
     * ⚠ Never Hugging Face itself from a test, as [BackendProcess] has it for the server: a flow that opens may ask for a list by itself, so
     * any test that opens one could. A test's own server is a mirror ([Prefs.downloadBase]).
     */
    private fun reach(url: String): String = Prefs.apply(url).also {
        if (IN_TESTS && it.startsWith(Prefs.HF_ORIGIN)) throw IOException("no network under Robolectric")
    }

    private val IN_TESTS = android.os.Build.FINGERPRINT == "robolectric"

    /** ⚠ Blocking, the network. The index as it is now, kept; a bad or missing one throws and leaves the kept one alone. */
    fun refresh(context: Context): List<Listed> {
        val text = MrjCatalog.get(reach(INDEX_URL))
        val lists = readIndex(text)
        put(indexFile(context)) { it.writeText(text) }
        return lists
    }

    /**
     * ⚠ Blocking, the network. [family]'s newest list, checked and in place; anything wrong throws and leaves the one that is here alone.
     * ⚠ Not [ModelInstaller.checked]: a file of the same size as the one here passes there without its sha256, and an update can have it.
     */
    fun install(context: Context, family: String, onProgress: (ModelInstaller.Progress) -> Unit, isCancelled: () -> Boolean): PromptPacks.Pack {
        // ⭐ Asked again: the kept index may be weeks old. ⚠ Without an answer the kept one still names a file that is there.
        val lists = try {
            refresh(context)
        } catch (e: Exception) {
            known(context).ifEmpty { throw e }
        }
        val l = lists.firstOrNull { it.family == family } ?: throw IOException("no prompt list for $family")
        var pack: PromptPacks.Pack? = null
        reach(l.url)
        put(file(context, family)) { part ->
            UpscalerCatalog.download(l.url, part, l.bytes, onProgress, isCancelled)
            if (SharedFiles.sha256(part, isCancelled) != l.sha256) throw IOException("${l.name}: the download is damaged, try again")
            val read = PromptPacks.read(part.readText(), family)
            if (read.version != l.version || read.prompts.size != l.count) throw IOException("${l.name}: the list is not the one the index names")
            if (isCancelled()) throw ModelInstaller.Cancelled()
            pack = read
        }
        return pack!!
    }

    /** ⭐ [write] fills a file beside [out], which takes its place in one move, or goes. ⚠ Fresh each time: the rest of another version is no start. */
    private fun put(out: File, write: (File) -> Unit) {
        val part = File.createTempFile(out.name, ".part", out.parentFile)
        try {
            write(part)
            java.nio.file.Files.move(
                part.toPath(), out.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            part.delete()
        }
    }

    /** ⚠ What a killed app left of a download ([put]). */
    internal fun sweep(context: Context) = dir(context).listFiles().orEmpty().filter { it.name.endsWith(".part") }.forEach { it.delete() }

    fun delete(context: Context, family: String) { file(context, family).delete() }
}
