package com.abrah.nightmare

import android.os.Environment
import java.io.File

/**
 * ⭐⭐⭐ **Local Dream's models, used in place** (the user's call, 2026-10-09: read them, never
 * write or delete them). Local Dream v3.0.0-alpha.5 can keep its models in `Download/LocalDream`
 * (its PR #328, from this project's author) with the layout this app already uses —
 * `models/<id>/` — so a model downloaded there need not be downloaded twice.
 *
 * - A **catalogue** model whose id both apps share (the SD 1.5 five, Z-Image, FLUX.2 Klein 4B,
 *   Qwen 2.1, the upscalers) resolves to Local Dream's folder when this app's own copy is not
 *   complete there ([ModelSpec.dir]) — same files, same names, same sources.
 * - Its five SD 1.5 models for the CPU are `<id>cpu` there; on a phone without a usable NPU they are this catalogue's five.
 * - Its SDXL built-ins are in this catalogue under other ids ([SDXL_BUILT_INS]), and resolve the same way.
 * - Local Dream's **imports** (its `SDXL` / `ZIMAGE` / `KLEIN` / `npucustom` markers) are scanned by [CustomModels.scan].
 *
 * ⚠ Nothing here is written or deleted ([ModelInstaller.delete] refuses). The backend's caches go to the
 * launch's own folder of links ([SharedFiles.launchDir]).
 * ⚠ Needs All files access, as `Download/Nightmare` does ([ModelStorage.hasAccess]).
 */
object LocalDreamModels {
    /** ⚠ Local Dream's own folder name under `Download/` (`ModelStorage.PUBLIC_FOLDER` there). */
    const val FOLDER = "LocalDream"

    /**
     * ⭐ Local Dream's SDXL built-ins, folder to this catalogue's id: the same archives. ⚠ Until 1.6.492 each was a row of its own beside the
     * catalogue's, which offered 3.7 GB already here; a flow saved with that row names the folder ([ModelCatalog.byId]).
     */
    val SDXL_BUILT_INS = mapOf(
        "cyber_realistic_v10" to "sdxl_cyberrealistic",
        "cyber_realistic_v10_dmd2" to "sdxl_cyber_realistic_v10_dmd2",
        "illustrious_v16" to "sdxl_illustrious",
        "illustrious_v16_dmd2" to "sdxl_illustrious_v16_dmd2",
    )

    /** `Download/LocalDream/models`. ⚠ A test may point it elsewhere ([rootOverride]). */
    fun root(): File = rootOverride ?: File(
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER), "models",
    )

    @Volatile
    internal var rootOverride: File? = null

    /** ⭐ Readable at all: the access, and the folder. */
    fun available(): Boolean =
        (rootOverride != null || ModelStorage.hasAccess()) && runCatching { root().isDirectory }.getOrDefault(false)

    /** Local Dream's folder for [id], when there is one. */
    fun dirFor(id: String): File? =
        if (!available()) null
        else (listOfNotNull("${id}cpu".takeIf { id in ModelCatalog.SD15_CPU_BYTES && DeviceProbe.noNpu() }, id) + SDXL_BUILT_INS.filterValues { it == id }.keys).map { File(root(), it) }.firstOrNull { it.isDirectory }

    /** ⚠ True for anything inside Local Dream's folder — never ours to write or delete. */
    fun owns(dir: File): Boolean {
        val r = runCatching { root().canonicalPath }.getOrNull() ?: return false
        val d = runCatching { dir.canonicalPath }.getOrNull() ?: return false
        return d == r || d.startsWith(r + File.separator)
    }
}
