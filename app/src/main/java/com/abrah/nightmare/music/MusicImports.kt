package com.abrah.nightmare.music

import android.content.Context
import com.abrah.nightmare.GgufHeader
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐⭐ Music models a user imports (P3): any ACE-Step 1.5 DiT GGUF (`general.architecture` "acestep-dit": a fine-tune,
 * a merge, another quant) or YuE2 GGUF ("yue2"), picked through the Models "+" like every other model. The file's own
 * header says which; anything else is refused by name. Kept in [dir], offered in the Music node's Model as
 * `import:<file>` ([ids]), run by the engine that model's family needs with the shipped parts around it (ACE: the text
 * encoder, VAE and planner of [MusicModel.FILES]; YuE2: its VAE).
 *
 * ⭐ Any quantisation the engine loads, K-quants included: the music engines' ggml-hexagon runs them on the NPU. An
 * imported ACE-Step turbo Q4_K_M DiT rendered a 30 s song's DiT in 5.1 s against 10.4 s for the shipped Q8_0 (S25,
 * same seed, 2026-12-13), so the image engine's "K-quants run on the CPU" (`docs/IMPORTS.md`) does not hold here.
 */
object MusicImports {

    enum class Kind { ACE_DIT, YUE }

    const val PREFIX = "import:"

    fun dir(context: Context): File = File(context.filesDir, "music-imports")

    /** ⚠ Pure: what a GGUF's `general.architecture` makes it, or null for a model Music cannot run. */
    fun kindOf(arch: String?): Kind? = when (arch) {
        "acestep-dit" -> Kind.ACE_DIT
        "yue2" -> Kind.YUE
        else -> null
    }

    /** ⚠ Pure: `general.architecture` from the start of a GGUF, or null when it is not one or has none. */
    fun architecture(head: ByteArray): String? = runCatching {
        val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 4) if (b.get() != GgufHeader.MAGIC[i]) return null
        if (b.int < 2) return null
        b.long
        val kvs = b.long
        if (kvs !in 0..100_000) return null
        repeat(kvs.toInt()) {
            val key = GgufHeader.readString(b)
            val type = b.int
            if (key == "general.architecture" && type == 8) return GgufHeader.readString(b)
            GgufHeader.skipValue(b, type)
        }
        null
    }.getOrNull()

    /** The start of [file]: enough for any header's key-value table (a vocabulary can be megabytes). */
    fun head(file: File): ByteArray = file.inputStream().use { head(it) }

    fun head(s: InputStream, max: Int = 16 shl 20): ByteArray {
        val buf = ByteArray(max)
        var n = 0
        while (n < buf.size) { val r = s.read(buf, n, buf.size - n); if (r < 0) break; n += r }
        return buf.copyOf(n)
    }

    /** The node's id for an imported file. */
    fun idOf(name: String): String = PREFIX + name

    /** ⚠ Pure: the file name an id names, or null when it is not an import. */
    fun nameOf(id: String?): String? = id?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.takeIf { it.isNotBlank() }

    /** ⭐ The imports' kinds by file name, read when the app starts and after an import or a delete ([refresh]). ⚠ Set by tests too. */
    @Volatile var kinds: Map<String, Kind> = emptyMap()
        internal set

    /** ⭐ The Model choices the imports add ([MusicNode]'s widget reads this). */
    val ids: List<String> get() = kinds.keys.sorted().map { idOf(it) }

    fun kindOfId(id: String?): Kind? = nameOf(id)?.let { kinds[it] }

    fun file(context: Context, id: String): File? = nameOf(id)?.let { File(dir(context), it) }?.takeIf { it.isFile }

    fun refresh(context: Context) {
        kinds = dir(context).listFiles { f -> f.isFile && f.name.endsWith(".gguf", ignoreCase = true) }.orEmpty()
            .mapNotNull { f -> runCatching { kindOf(architecture(head(f))) }.getOrNull()?.let { f.name to it } }
            .toMap()
    }

    /**
     * ⭐ Imports [name] from [open]: the header first (a refusal costs no copy), then the file, then the header again
     * from the copy. Returns its kind. ⚠ Blocking.
     */
    fun import(
        context: Context,
        name: String,
        open: () -> InputStream,
        onBytes: (Long) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): Kind {
        val arch = open().use { architecture(head(it)) }
        val kind = kindOf(arch) ?: throw IOException(
            "this is not a music model the app runs (its architecture is ${arch ?: "unknown"}): " +
                "import an ACE-Step 1.5 DiT or a YuE2 GGUF",
        )
        // ⚠ Never a shipped file's name: an imported DiT is linked into the shipped models' folder for its run.
        val safe = name.replace(Regex("[^A-Za-z0-9._ -]"), "_").let { if (it.endsWith(".gguf", true)) it else "$it.gguf" }
            .let { if (it in SHIPPED) "imported-$it" else it }
        val dst = File(dir(context).apply { mkdirs() }, safe)
        val tmp = File(dst.parentFile, "$safe.part")
        try {
            open().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(1 shl 20)
                    var total = 0L
                    while (true) {
                        if (isCancelled()) throw com.abrah.nightmare.ModelInstaller.Cancelled()
                        val r = input.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        total += r
                        onBytes(total)
                    }
                }
            }
            if (kindOf(architecture(head(tmp))) != kind) throw IOException("the copy of $safe is not readable")
            if (!tmp.renameTo(dst)) throw IOException("cannot place $safe")
        } finally {
            tmp.delete()
        }
        refresh(context)
        return kind
    }

    private val SHIPPED: Set<String> get() =
        (MusicModel.FILES.files.map { it.first } + MusicModel.XL_DIT + MusicModel.YUE_LM + MusicModel.YUE_VAE).toSet()

    fun delete(context: Context, name: String) {
        File(dir(context), name).delete()
        refresh(context)
    }

    /** ⭐ What each import holds on disk, by name. */
    fun sizes(context: Context): Map<String, Long> = kinds.keys.associateWith { File(dir(context), it).length() }
}
