package com.abrah.nightmare

import java.io.File

/**
 * ⭐ TG-029, pure: what a LoRA import does with the document the user picked, decided without a phone.
 *
 * The backend reads a LoRA by its path in `_loras` ([BackendProcess.lorasDir]). The owner's answer to Q-029
 * (2026-12-24): an import is a MOVE. After it the LoRA exists once, in `_loras`; a local original is removed, one on
 * a cloud provider is kept (the app cannot and should not delete there). The four outcomes ([Outcome]):
 *
 * | the pick | outcome |
 * |---|---|
 * | its real path is directly in `_loras` | [Outcome.ALREADY_THERE]: nothing copied, nothing deleted (it is the only copy) |
 * | no path, a local provider, and `_loras` already holds its landing name at its exact size ([sameAtDest]) | [Outcome.ALREADY_THERE], the same |
 * | `_loras` holds a DIFFERENT file under the landing name (any row below) | the pick lands under the next free name ([freeName]: `x_2.safetensors`, then `x_3`); the installed LoRA and its record ([LoraLibrary]: notes, favourite, weight, folder) are untouched, the new file gets a fresh one |
 * | a local path, All files access, models in Download/Nightmare, the pick on the same volume and NOT under a models root | [Outcome.MOVED]: one rename, no second copy ever on disk |
 * | anything else, copied whole, and [shouldDeleteSource] says yes | [Outcome.COPIED_DELETED]: the provider deletes the original |
 * | anything else | [Outcome.COPIED_KEPT]: the original stays where it was |
 *
 * ⚠⚠ Never moved or deleted, whatever the provider allows: a file under a models root (a model's own part such as
 * its `vae.safetensors` or `dit.safetensors`, an embedding, a file in a subfolder of `_loras`). A mis-pick of one is
 * a harmless copy; a move would leave that model broken. A pick whose id names no path (`msf:` and numeric Downloads
 * ids, a memory card) is checked by name and size instead: against its landing name in `_loras` ([sameAtDest]),
 * and against every file under the models roots ([twinIn]).
 *
 * ⚠ Nothing is ever landed over a file: the owner's answer to the review (2026-12-24) was "keep both, add _2". Only
 * the two ALREADY_THERE rows (the very same file) skip the copy; every other taken name gives the next free one.
 *
 * ⚠ The same-file check needs no All files access: [ModelStorage.place] keeps Place.DOWNLOAD after the access is
 * revoked, and the app can still pick the files it created there.
 */
internal object LoraImport {

    /** The ExternalStorageProvider (Files app, "Internal storage"): ids are `primary:<path below the volume>`. */
    const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"

    /** The Downloads provider: ids are `raw:/storage/...`, or `msf:<n>` and plain numbers, which give no path. */
    const val DOWNLOADS = "com.android.providers.downloads.documents"

    /** ⭐ The providers whose documents are files on this phone, the only ones an import may delete from. */
    val LOCAL_PROVIDERS = setOf(EXTERNAL_STORAGE, DOWNLOADS)

    /** `DocumentsContract.Document.FLAG_SUPPORTS_DELETE`: the provider says this document can be deleted. */
    const val FLAG_SUPPORTS_DELETE = android.provider.DocumentsContract.Document.FLAG_SUPPORTS_DELETE

    /** What the import will try first, before anything is written. */
    enum class Way { ALREADY_THERE, RENAME, COPY }

    /** What the import did, for the one line the user is told ([said]). */
    enum class Outcome { ALREADY_THERE, MOVED, COPIED_DELETED, COPIED_KEPT }

    /**
     * Where an import lands and what guards it. Every path absolute, canonical where the caller can make it so.
     * [modelRoots]: [ModelStorage.rootFor] of EVERY place, not only the chosen one: a tree left in the other place
     * (a move cut short, a folder kept across an uninstall) holds models too. [sharedPlace]: [ModelStorage.place] is
     * Place.DOWNLOAD, so `_loras` is in shared storage; a rename into Android/data is never tried.
     */
    data class Where(
        val lorasDir: String,
        val primaryRoot: String,
        val modelRoots: List<String>,
        val hasAccess: Boolean,
        val sharedPlace: Boolean,
    )

    /**
     * ⭐ The real path of a picked document, or null when its id does not name one: a cloud provider, a media id
     * (`msf:12`, `image:5`), a volume other than the primary one, or a path that climbs out with `..`.
     * [primaryRoot] is `Environment.getExternalStorageDirectory()`, `/storage/emulated/0` on a phone.
     * ⚠ Null is always safe: the caller then copies, and deletes only through the provider ([shouldDeleteSource]).
     */
    fun realPathOf(authority: String?, docId: String?, primaryRoot: String): String? {
        if (authority == null || docId == null) return null
        val raw = when (authority) {
            EXTERNAL_STORAGE -> {
                if (!docId.startsWith("primary:")) return null
                val rel = docId.removePrefix("primary:").trimStart('/')
                if (rel.isEmpty()) return null
                primaryRoot.trimEnd('/') + "/" + rel
            }
            DOWNLOADS -> {
                if (!docId.startsWith("raw:")) return null
                docId.removePrefix("raw:").takeIf { it.startsWith("/") } ?: return null
            }
            else -> return null
        }
        return normalize(raw)
    }

    /**
     * ⭐⭐ What to try first for a pick whose real path is [realPath] (null: unknown, see [realPathOf]).
     * [Way.RENAME] only when all of these hold, [Way.COPY] otherwise:
     * - All files access ([Where.hasAccess]): without it the app cannot rename another app's file.
     * - Models in Download/Nightmare ([Where.sharedPlace]): a rename into Android/data would put the user's only
     *   copy where an uninstall or Clear storage deletes it, and it crosses a mount there anyway.
     * - The pick and `_loras` both on the primary volume: a rename cannot cross volumes.
     * - The pick NOT under a models root ([isUnderModels]).
     * ⚠ A failed rename (File.renameTo false) falls through to the copy, so RENAME is a first try, not a promise.
     * The `sameAtDest` argument ([LoraImport.sameAtDest]) counts only when the id names no path: it is the same-file check then.
     */
    fun plan(realPath: String?, where: Where, sameAtDest: Boolean = false): Way {
        if (realPath == null) return if (sameAtDest) Way.ALREADY_THERE else Way.COPY
        if (isInDir(realPath, where.lorasDir)) return Way.ALREADY_THERE
        if (!where.hasAccess || !where.sharedPlace) return Way.COPY
        if (!isUnder(realPath, where.primaryRoot) || !isUnder(where.lorasDir, where.primaryRoot)) return Way.COPY
        if (isUnderModels(realPath, where)) return Way.COPY
        return Way.RENAME
    }

    /**
     * ⭐⭐ Whether the import may delete the picked document after a copy that landed whole. All of these must hold:
     * - [authority] is a local provider ([LOCAL_PROVIDERS]). A cloud or unknown provider keeps its file.
     * - [flags] hold [FLAG_SUPPORTS_DELETE].
     * - [srcBytes] (the provider's SIZE) is known, above 0, and equals [copiedBytes] (the landed file's length).
     * - Never a same-file pick: [realPath] directly in `_loras`, or, when the id names no path, a file of the same
     *   name and size already under a models root ([twinInModels], which covers `_loras` itself).
     * - Never a file under a models root ([isUnderModels]).
     * ⚠ The caller deletes inside runCatching: a delete that fails is not an import that fails.
     */
    fun shouldDeleteSource(
        authority: String?,
        flags: Int,
        srcBytes: Long,
        copiedBytes: Long,
        realPath: String?,
        where: Where,
        twinInModels: Boolean,
    ): Boolean {
        if (authority == null || authority !in LOCAL_PROVIDERS) return false
        if ((flags and FLAG_SUPPORTS_DELETE) == 0) return false
        if (srcBytes <= 0L || copiedBytes != srcBytes) return false
        if (realPath != null) {
            if (isInDir(realPath, where.lorasDir)) return false
            if (isUnderModels(realPath, where)) return false
        } else if (twinInModels) {
            return false
        }
        return true
    }

    /**
     * ⭐⭐ The same-file check for a pick whose id names no path (`msf:` and numeric Downloads ids, a memory card):
     * whether the file already in `_loras` under the pick's landing name ([destName]) has exactly the pick's size
     * ([destBytes], null when there is no such file). Then the pick is taken to be that very file, and
     * [plan] gives [Way.ALREADY_THERE]: nothing copied, nothing deleted.
     * ⚠ Why: [twinIn] lists folders, and without All files access a listing in `Download/` leaves out a file another
     * app owns (a renamed-in LoRA), so it could miss the very file in `_loras`; the copy would then go over it and
     * the provider's delete could remove the only copy. This asks the one path by `stat`, not a listing.
     * Only for a local provider: a cloud pick cannot be a file in `_loras`, so one of the same name and size lands
     * beside it under the next free name ([freeName]). A wrong match only keeps a file (the user picks the new one
     * under another name).
     */
    fun sameAtDest(authority: String?, realPath: String?, srcBytes: Long, destBytes: Long?): Boolean =
        realPath == null && authority != null && authority in LOCAL_PROVIDERS && srcBytes > 0L && destBytes == srcBytes

    /** ⭐ Whether [path] is inside one of [Where.modelRoots] (or `_loras`), at any depth. */
    fun isUnderModels(path: String, where: Where): Boolean =
        (where.modelRoots + where.lorasDir).any { isUnder(path, it) }

    /**
     * ⭐ For a pick whose id names no path: whether a file called [name] (case ignored) of exactly [bytes] bytes
     * already sits anywhere under [roots]. Then the pick may be that very file (a model's part, or a LoRA in
     * `_loras`, reached through a media id), and it is never deleted. A false "twin" only keeps a file. ⚠ Asked
     * BEFORE the copy: after it, the landed file itself would match. ⚠ Blocking, it walks the folders.
     */
    fun twinIn(roots: List<File>, name: String, bytes: Long): Boolean =
        bytes > 0L && roots.any { root ->
            root.isDirectory && root.walkTopDown().any { it.isFile && it.name.equals(name, ignoreCase = true) && it.length() == bytes }
        }

    /**
     * ⭐ The name a pick lands under in `_loras`, by the rename and the copy alike. ⚠ No comma: a node's `loras`
     * param is a comma list ([LoraSpec]). `File(name).name`, so a provider's untrusted DISPLAY_NAME cannot carry
     * `../` out of the folder.
     */
    fun destName(displayName: String, stamp: Long): String =
        File(displayName).name.replace(',', '_').ifBlank { "lora_$stamp.safetensors" }

    /**
     * ⭐⭐ The name a pick lands under when [name] is taken in the folder by ANOTHER file ([taken] true): the next free
     * of `x_2.safetensors`, `x_3.safetensors`, ..., the `_2` numbering an import already gives a model whose name is
     * taken ([CustomModels.nameFromFile]). [name] itself when it is free. The extension is kept as it was spelled
     * (`A.SAFETENSORS` gives `A_2.SAFETENSORS`), and no comma is added, so a name from [destName] stays comma free.
     * ⚠ Never over a file: the installed one keeps its name, its weights and its library record. [taken] is asked
     * on disk (`File.exists`), which ignores case in shared storage, as the folder does.
     * ⚠ Asked only after the same-file rows ([plan] ALREADY_THERE): the very same file is never landed twice.
     */
    fun freeName(name: String, taken: (String) -> Boolean): String {
        if (!taken(name)) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        return generateSequence(2) { it + 1 }.map { "${stem}_$it$ext" }.first { !taken(it) }
    }

    /**
     * ⭐ The embedding import's same-file check, the LoRA rows applied to [dir] (`embeddings`): the pick's real path
     * is directly in [dir], or its id names no path and [dir] holds its name at exactly its size ([sameAtDest]).
     * Then nothing is copied: a second pick of the same file is not landed again under `_2`.
     */
    fun isAlreadyIn(dir: String, authority: String?, realPath: String?, srcBytes: Long, destBytes: Long?): Boolean =
        (realPath != null && isInDir(realPath, dir)) || sameAtDest(authority, realPath, srcBytes, destBytes)

    /**
     * ⭐ The one line the user is told after the fact (the owner's rule: no warning before, no confirm dialog).
     * [name] is the name it landed under, so a pick that took the next free name ([freeName]) is told `x_2`.
     * [folder] is the name of the folder the original was in, null when the pick's id did not say.
     * [readable] false (only asked for [Outcome.ALREADY_THERE]): the file is there but the app cannot open it, as a
     * renamed-in file may be once All files access is revoked (it may keep the downloading app as its owner).
     */
    fun said(name: String, outcome: Outcome, folder: String?, readable: Boolean = true): String {
        if (outcome == Outcome.ALREADY_THERE) {
            return if (readable) "LoRA $name is already in the LoRA folder"
            else "LoRA $name is in the LoRA folder, but the app needs All files access to read it"
        }
        val head = "imported LoRA $name"
        return when (outcome) {
            Outcome.MOVED, Outcome.COPIED_DELETED ->
                if (folder.isNullOrBlank()) "$head (moved, the original was removed)"
                else "$head (moved, the original is no longer in $folder)"
            else -> "$head (the original was kept)"
        }
    }

    /**
     * ⭐⭐ Whether [path] is a file directly in [dir] (both absolute, ideally canonical). Then the import copies
     * nothing and never deletes the source. ⚠ Compared without case: shared storage on Android is case-insensitive,
     * so `Download/nightmare` and `Download/Nightmare` are one folder. Wrong either way, "same" is the safe answer:
     * a skipped copy of a file that is already there loses nothing.
     */
    fun isInDir(path: String, dir: String): Boolean {
        val p = normalize(path) ?: return false
        val d = normalize(dir) ?: return false
        val parent = p.substringBeforeLast('/', missingDelimiterValue = "")
        if (p == "/" || parent == p) return false
        return parent.ifEmpty { "/" }.equals(d, ignoreCase = true)
    }

    /**
     * ⭐ Whether [path] is strictly inside [dir], at any depth. Case ignored, as in [isInDir]: wrong either way,
     * "inside" is the safe answer, since it only ever stops a move. A path that does not normalize is inside (safe).
     */
    fun isUnder(path: String, dir: String): Boolean {
        val p = normalize(path) ?: return true
        val d = normalize(dir) ?: return false
        if (d == "/") return p != "/"
        return p.length > d.length + 1 && p.startsWith("$d/", ignoreCase = true)
    }

    /**
     * An absolute path with `.` and empty parts dropped, or null when it is not absolute or a `..` climbs out of
     * the folder it starts in. ⚠ String work only, so the unit test runs the same on Windows.
     */
    internal fun normalize(path: String): String? {
        if (!path.startsWith("/")) return null
        val out = ArrayList<String>()
        for (part in path.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> return null
                else -> out += part
            }
        }
        return "/" + out.joinToString("/")
    }
}
