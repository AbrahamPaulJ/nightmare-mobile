package com.abrah.nightmare

/**
 * ⭐ TG-029, pure: what a LoRA import may do with the document the user picked, without a phone.
 *
 * The backend reads a LoRA by its path in `_loras` ([BackendProcess.lorasDir]), so a picked file is copied there.
 * One case needs no second copy, and this object decides it from the picker's document id alone: the picked file
 * IS a file of `_loras` already. Then nothing is copied (a copy onto itself would be a no-op at best), and it is
 * never deleted, since it is the only copy. Every other pick is copied and its original kept, until the owner
 * answers Q-029 ([shouldDeleteSource]).
 *
 * ⚠ The same-file check needs no All files access: [ModelStorage.place] keeps Place.DOWNLOAD after the access is
 * revoked, and the app can still pick the files it created there.
 */
internal object LoraImport {

    /** The ExternalStorageProvider (Files app, "Internal storage"): ids are `primary:<path below the volume>`. */
    const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"

    /** The Downloads provider: ids are `raw:/storage/...`, or `msf:<n>` and plain numbers, which give no path. */
    const val DOWNLOADS = "com.android.providers.downloads.documents"

    /**
     * ⭐ The real path of a picked document, or null when its id does not name one: a cloud provider, a media id
     * (`msf:12`, `image:5`), a volume other than the primary one, or a path that climbs out with `..`.
     * [primaryRoot] is `Environment.getExternalStorageDirectory()`, `/storage/emulated/0` on a phone.
     * ⚠ Null is always safe: the caller then copies, as before TG-029.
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
     * ⭐ Whether the import may delete the picked document after a copy that landed whole. ⚠⚠ False for every
     * input today: the owner decides (question Q-029) whether a LoRA import is a move (the original is deleted), a
     * copy (today), or a Settings switch.
     *
     * When the owner picks a move or the switch, this is the one place to change, plus the call in
     * [HarnessViewModel.importLora] after `copyWhole`: delete with `DocumentsContract.deleteDocument` inside
     * runCatching, and only when [authority] is a local provider ([EXTERNAL_STORAGE], [DOWNLOADS] or the media
     * documents), [flags] hold `Document.FLAG_SUPPORTS_DELETE`, and [copiedBytes] equals [srcBytes] (a known size).
     * ⚠ Never for a picked file that [isInDir] `_loras`: that pick never reaches the copy, and it is the only copy.
     *
     * A rename into `_loras` (no copy at all, with All files access) is a move too, so it waits for the same answer.
     * When it comes, rename only when [ModelStorage.hasAccess], [ModelStorage.place] is Place.DOWNLOAD (a rename
     * into Android/data would put the user's only copy where uninstall or Clear storage deletes it), and the real
     * path is NOT under [ModelStorage.root] (a mis-pick of a model's own part, such as its `vae.safetensors`, must
     * not leave that model broken); copy otherwise.
     */
    @Suppress("UNUSED_PARAMETER")
    fun shouldDeleteSource(authority: String?, flags: Int, srcBytes: Long, copiedBytes: Long): Boolean = false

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
