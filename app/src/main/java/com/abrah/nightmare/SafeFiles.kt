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
