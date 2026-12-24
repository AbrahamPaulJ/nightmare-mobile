package com.abrah.nightmare

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * ⭐ Audit V2-3: copy [open]'s bytes to [target] through `<name>.part`, moved over the target only when whole.
 * A LoRA or embedding import wrote straight onto the real name, so a read that broke part way (a cloud document, a
 * full disk) left a cut file under it and destroyed the one it replaced. ⚠ Blocking. The part never outlives the call.
 * ⚠⚠ [replace] false (the LoRA and embedding imports, which pick a free name first: "keep both, add _2"): a file that
 * appeared under [target] since is never replaced; the move throws (FileAlreadyExistsException) and the part goes.
 * The music import uses it too ([com.abrah.nightmare.music.MusicImports]). [verify] reads the whole part before the
 * move and throws to refuse it (the music import reads its header again). ⚠ A 1 MiB buffer: imports are gigabytes.
 */
internal fun copyWhole(target: File, replace: Boolean = true, verify: (File) -> Unit = {}, open: () -> InputStream?) {
    val part = File(target.parentFile, target.name + ".part")
    try {
        (open() ?: throw IOException("could not read that file")).use { input ->
            part.outputStream().use { input.copyTo(it, 1 shl 20) }
        }
        verify(part)
        if (replace) Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        else Files.move(part.toPath(), target.toPath())
    } finally {
        part.delete()
    }
}

/**
 * ⭐ Audit V2-2: the file a node's drawing is written to. The node's name went into the file name as typed, and a
 * node may be named `face/ref`: the write threw in a coroutine with no handler and the app closed at Draw's Done.
 */
internal fun drawingFile(dir: File, nodeId: String, stamp: Long): File =
    File(dir, nodeId.replace(Regex("[^A-Za-z0-9._-]"), "_") + "_$stamp.png")

/** ⚠ Blocking. Throws when the folder cannot be made, the file not written (a full disk) or the picture not encoded. */
internal fun writePng(f: File, bmp: android.graphics.Bitmap) {
    f.parentFile?.mkdirs()
    f.outputStream().use {
        if (!bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) throw IOException("the picture could not be encoded")
    }
}

/**
 * ⭐ Audit V1-2, pure: the name an imported flow is saved under, from the picked file's name: at most 40 characters
 * the store takes, and not one of [taken]. `"$base $n".take(40)` gave a 40-character base back unchanged, so the
 * second import of such a file looped for ever on one busy thread. ⇒ The number is kept, the base gives way.
 */
internal fun importName(displayName: String?, taken: Set<String>, valid: (String) -> Boolean = { true }): String {
    val base = (displayName ?: "imported")
        .substringBeforeLast('.')
        // ⭐ Any script, as the store's names ([com.abrah.nightmare.canvas.WorkflowStore.validName]): 猫の絵.json was "imported".
        .replace(Regex("[^\\p{L}\\p{N} _-]"), " ")
        .trim()
        .ifEmpty { "imported" }
        .take(40).trimEnd()
        // ⚠ A name the store refuses ("current", the canvas autosave's) is not used as it is.
        .let { if (valid(it)) it else "imported" }
    if (base !in taken) return base
    var n = 2
    while (true) {
        val tag = " $n"
        val name = base.take(40 - tag.length).trimEnd() + tag
        if (name !in taken) return name
        n++
    }
}
