package com.abrah.nightmare

import android.content.Context
import java.io.File
import java.io.RandomAccessFile

/**
 * ⭐⭐ Second copies of one model file, already on the phone (`docs/ALPHA.md` §2). New downloads borrow instead of
 * fetching ([ModelSpec.lentBy]); this finds what was fetched twice before that, for Settings, Advanced, **Duplicate
 * model files** (the sibling of [TempCleaner]: scan, show the total, confirm, delete).
 *
 * Measured on the S25 (2026-11-29): 5.8 GB of 71 GB. A file is one file when two catalogue entries list the same
 * url, name and size ([ModelSpec.lentBy]'s rule); the first installed copy in catalogue order is kept, the rest go,
 * and their models read the kept one from then on.
 *
 * ⚠ Catalogue model folders only. `_dit_shared` is not one: Klein 4B's own `llm.gguf` beside the shared one stays,
 * because the app counts a missing own copy there as damage ([ModelSpec.missing]) though the backend would read it.
 */
object SharedParts {

    /** ⭐ The second copies, each with the copy that stays. ⚠ Blocking: it stats every model file. */
    fun duplicates(context: Context): List<Pair<File, File>> {
        val root = ModelCatalog.root(context)
        val kept = HashMap<Triple<String, String, Long>, File>()
        val extra = ArrayList<Pair<File, File>>()
        for (spec in ModelCatalog.all + ModelCatalog.video) {
            if (spec.isCustom) continue
            val dir = File(root, spec.id)
            if (!dir.isDirectory) continue
            for (f in spec.active) {
                val copy = File(dir, f.name)
                if (copy.length() != f.bytes) continue
                val key = Triple(f.url, f.name, f.bytes)
                val first = kept[key]
                // ⚠ Only a copy its model can read from another folder goes ([ModelSpec.readsFromParts]); a Klein
                // VAE is kept, and may itself be the copy the others keep.
                if (first == null) kept[key] = copy
                else if (f.name in spec.readsFromParts && sameEnds(first, copy)) extra += copy to first
            }
        }
        return extra
    }

    /** ⭐ Deletes [duplicates]; returns the bytes freed. */
    fun clean(context: Context): Long {
        var freed = 0L
        for ((copy, _) in duplicates(context)) {
            val n = copy.length()
            if (copy.delete()) freed += n
        }
        return freed
    }

    /**
     * ⚠ A guard, not the proof (the url and size are): the first and last MiB must match, so a file someone
     * replaced in place with another of the same size is never taken for a copy.
     */
    internal fun sameEnds(a: File, b: File): Boolean {
        val n = minOf(a.length(), END).toInt()
        fun ends(f: File): ByteArray = RandomAccessFile(f, "r").use { r ->
            val out = ByteArray(2 * n)
            r.readFully(out, 0, n)
            r.seek(f.length() - n)
            r.readFully(out, n, n)
            out
        }
        return runCatching { ends(a).contentEquals(ends(b)) }.getOrDefault(false)
    }

    private const val END = 1L shl 20
}
