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
 */
internal fun copyWhole(target: File, open: () -> InputStream?) {
    val part = File(target.parentFile, target.name + ".part")
    try {
        (open() ?: throw IOException("could not read that file")).use { input ->
            part.outputStream().use { input.copyTo(it) }
        }
        Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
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
