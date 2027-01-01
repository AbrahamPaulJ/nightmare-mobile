package com.abrah.nightmare.three

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File

/**
 * ⭐⭐ Whether [path] is a 3D object and not a clip. A finished object's file goes where a clip's does (`CanvasState.videos`,
 * `Result.videoPath`), so whatever refuses a clip as no picture refuses it too; what plays, saves, shares or names the file asks this.
 */
fun isObjectFile(path: String?): Boolean = path?.endsWith(".glb", ignoreCase = true) == true

/** ⚠ A name of its own for each file: a second object on the same node is another picture. */
fun objectPosterId(file: File): String = "img_object_" + file.nameWithoutExtension

/** ⭐ The pill's count, "139K" (the drawing of 2026-12-31); Info says the whole number. */
fun trianglesShort(n: Int): String = if (n < 10_000) n.toString() else "${Math.round(n / 1000.0)}K"

const val GLB_MIME = "model/gltf-binary"

/**
 * ⚠ Pure: the type a download is filed under: what this phone itself calls a .glb ([known]), else "just bytes". With a type it cannot match to
 * the ending Android takes the ending for a part of the name, and a second copy became "x.glb (1)", which no program opens.
 */
internal fun downloadMime(known: String?): String = known ?: "application/octet-stream"

/**
 * ⭐ A copy of [file] in the phone's Download/Nightmare. ⚠ MediaStore, as [com.abrah.nightmare.npu.VideoWriter.publish]: an app cannot write there by
 * path. ⚠ Downloads and no gallery folder: those take pictures and videos only.
 */
fun publishObject(ctx: Context, file: File, displayName: String): Uri {
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, displayName)
        put(MediaStore.Downloads.MIME_TYPE, downloadMime(android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension("glb")))
        put(MediaStore.Downloads.RELATIVE_PATH, "Download/Nightmare")
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val resolver = ctx.contentResolver
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("MediaStore refused to create the entry")
    try {
        resolver.openOutputStream(uri).use { out ->
            checkNotNull(out) { "could not open $uri for writing" }
            file.inputStream().use { it.copyTo(out) }
        }
    } catch (e: Throwable) {
        // ⚠ Or a hidden, half written file stays for days.
        runCatching { resolver.delete(uri, null, null) }
        throw e
    }
    resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
    return uri
}
