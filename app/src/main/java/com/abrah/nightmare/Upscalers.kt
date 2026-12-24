package com.abrah.nightmare

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * ⭐⭐ **Upscalers: the second KIND of model this app installs.**
 *
 * ⚠⚠ A separate catalogue from [ModelCatalog] rather than more rows in it, and
 * the reason is not tidiness — the two differ in every way that matters:
 *
 * | | checkpoint | upscaler |
 * |---|---|---|
 * | on disk | a directory of ~12 files, unzipped | ONE loose `upscaler.bin` |
 * | download | a 1-3.7 GB zip, extracted | a 8-24 MB file, used as-is |
 * | launch | binds `--type`/`--model_dir`/`--patch` | **nothing** |
 * | context key | `(type, model, resolution)` | **none** |
 * | loading | held for the process's life | per REQUEST, freed after |
 *
 * ⭐⭐⭐ **The last two rows are why an upscaler can share a graph with a
 * sampler.** `/upscale` is registered in `main.cpp` outside the `if (pipeline)`
 * guards and builds its QNN model from the path in the request header, so it
 * runs inside whichever backend is already up and costs no process transition
 * ⚠⚠ …**as long as that process has a QNN runtime, which is not free.** It held
 * for SD and SDXL and silently did not for FLUX.2: `main.cpp` initialised the
 * QNN runtime only for a QNN pipeline, so inside a DiT process `/upscale` could
 * not build its context and every upscale in the app failed — including one
 * started from Results on a picture no DiT model made, because
 * `HarnessOps.ensureUpscaleServer` reuses whatever is up. Fixed in
 * `backend-patches/008`; the reason it is written here is that this comment is
 * the claim that was wrong.
 * (`docs/ARCHITECTURE.md` §4). An upscaler is not a checkpoint the graph is
 * pinned to; it is a file a node names. ⚠ `--upscaler_mode` is unrelated — it
 * means "a server with NO diffusion model".
 *
 * ⚠ Sizes below were read from the Hugging Face tree API on 2026-09-10, not
 * estimated: they are what the free-space check and the progress bar divide by.
 */
data class UpscalerBuild(
    /** The published tier, e.g. `8gen2`. ⚠ No leading underscore: upstream's
     *  upscaler files are `upscaler_8gen2.bin`, where a checkpoint archive is
     *  `..._qnn2.28_8gen2.zip`. Two different spellings of the same idea. */
    val tier: String,
    val bytes: Long,
    /** The HTP arch this context needs. A lower-arch device cannot load it. */
    val minArch: Int,
    val minVtcmMb: Int,
    /** ⭐ A hosted file ([UpscalerCatalog.HOSTED]) fetched from here instead of `xororz/upscaler`'s pattern. */
    val url: String? = null,
    /** ⭐ Checked after the download when set: a hosted file is pinned by content, not only by size. */
    val sha256: String? = null,
    /** ⭐ An ESRGAN the DiT engine runs (ggml, CPU/GPU): no HTP arch or VTCM gate. */
    val anyChip: Boolean = false,
) {
    fun runsOn(caps: DeviceProbe.Caps): Boolean =
        anyChip || (caps.supportsArch(minArch) && caps.vtcmMb >= minVtcmMb)
}

/**
 * One upscaler, as the catalogue holds it.
 *
 * ⚠ [remoteDir] is the folder in `xororz/upscaler`; the file inside it is
 * `upscaler_<tier>.bin` for every tier.
 */
data class UpscalerSpec(
    val id: String,
    val label: String,
    val about: String,
    val remoteDir: String,
    /** ⚠ Best-first — [buildFor] takes the FIRST one this device can load. */
    val builds: List<UpscalerBuild>,
    @androidx.annotation.StringRes val labelRes: Int? = null,
    @androidx.annotation.StringRes val aboutRes: Int? = null,
    /**
     * ⭐ The file in its folder: a QNN context binary (`upscaler.bin`), or an imported ESRGAN the DiT engine runs
     * (`upscaler.pth` / `upscaler.safetensors`, GitHub S#7774; backend 054 picks the route by this extension).
     */
    val fileName: String = UpscalerCatalog.FILE_NAME,
    /**
     * ⭐ The upscale buttons this upscaler may stand behind ([UpscaleSlot], GitHub #189): Settings lists it under
     * each. An import fits both: nothing says what it was trained on.
     */
    val slots: Set<UpscaleSlot> = UpscaleSlot.entries.toSet(),
    /** ⭐ The model's own name where [label] is a button's ("Realistic 4x"): what Settings lists it as. */
    val model: String? = null,
) {
    /** ⭐ An imported ESRGAN, run by the DiT engine rather than QNN ([UpscalerCatalog.GGML_FILES]). */
    val ggml: Boolean get() = fileName != UpscalerCatalog.FILE_NAME

    /** ⭐ A chip with no Snapdragon NPU runs only the engine's upscalers; a `.bin` is a QNN file. */
    fun runsOn(caps: DeviceProbe.Caps): Boolean = caps.qualcomm || ggml

    fun dir(context: Context): File {
        val own = ownDir(context)
        if (ownInstalled(context)) return own
        // ⭐ Local Dream keeps the same `upscaler_<kind>/upscaler.bin` ([LocalDreamModels]).
        val ld = LocalDreamModels.dirFor(id) ?: return own
        return if (File(ld, UpscalerCatalog.FILE_NAME).let { it.isFile && it.length() > 0 }) ld else own
    }

    /** ⚠ Where an install writes and a delete removes — never Local Dream's folder. */
    fun ownDir(context: Context): File = File(BackendProcess.modelsDir(context), id)

    /** ⚠ Our own copy is there: what a delete is judged by. [installed] is also true for Local Dream's. */
    fun ownInstalled(context: Context): Boolean = File(ownDir(context), fileName).let { it.isFile && it.length() > 0 }

    /**
     * ⚠⚠ The file the BACKEND is told to open, by absolute device path. The
     * weights never cross the wire — the same handles-not-buffers rule the rest
     * of the op surface follows (`docs/ARCHITECTURE.md` §6).
     */
    fun file(context: Context): File = File(dir(context), fileName)

    /**
     * ⚠ Existence AND non-zero length, matching what upstream checks. A
     * half-written file from a killed download is present and useless, and the
     * failure it causes surfaces inside QNN rather than here.
     */
    fun installed(context: Context): Boolean = file(context).let { it.exists() && it.length() > 0 }

    fun bytesOnDisk(context: Context): Long = file(context).takeIf { it.exists() }?.length() ?: 0L

    fun buildFor(caps: DeviceProbe.Caps): UpscalerBuild? = builds.firstOrNull { it.runsOn(caps) }

    /** ⭐ The name Settings lists this upscaler under: the model's own name ("4x UltraSharp V2 Lite", "Remacri 4x"). */
    fun modelName(context: Context): String = model ?: labelRes?.let(context::getString) ?: label
}

object UpscalerCatalog {

    private const val TAG = "Upscalers"

    /** ⚠ The name upstream uses, and what `UpscaleNode` hands the backend. */
    const val FILE_NAME = "upscaler.bin"

    /** ⭐ An imported ESRGAN's file, by the extension it came with ([UpscalerSpec.ggml]). */
    val GGML_FILES = listOf("upscaler.pth", "upscaler.safetensors")

    const val BASE_URL = "https://huggingface.co/xororz/upscaler/resolve/main/"

    /** ⭐ Our mirror of the ESRGANs in [ALL] that `xororz/upscaler` does not carry, at a pinned commit (#189). */
    const val HOSTED = "https://huggingface.co/AbrahamPJ/nightmare-upscalers/resolve/005ba26d5c793113a3ae68000959ea82e2bfcc00/"

    /**
     * ⚠⚠ The SAME three tiers the checkpoints use, deliberately.
     *
     * Upstream also publishes `8gen3` and `8gen4`, and both are byte-identical
     * in size to `8gen2` — so they are near-certainly the same context rebuilt
     * for a different `socModel`, and `8gen2` is a v73 context that newer HTPs
     * run forward (`../LocalDream/docs/MODEL-SUPPORT.md`). Adding tiers whose
     * arch numbers nobody here has verified would be inventing a gate, and a
     * wrong gate refuses a device that would have worked.
     */
    private const val ARCH_8GEN2 = 73
    private const val ARCH_8GEN1 = 69
    private const val ARCH_MIN = 68

    /**
     * ⚠ Two, and they are a genuine pair rather than a quality ladder: the
     * anime one is a 6-block RealESRGAN trained on illustration, the realistic
     * one is UltraSharp. Running a photo through the anime weights does not
     * fail, it flattens the texture — so the choice is stated on the node.
     */
    val ALL: List<UpscalerSpec> = listOf(
        UpscalerSpec(
            id = "upscaler_anime",
            label = "Anime 4x",
            about = "RealESRGAN x4plus anime 6B: for illustration and anime. " +
                "Flattens skin and fabric texture on a photo.",
            remoteDir = "realesrgan_x4plus_anime_6b",
            builds = listOf(
                UpscalerBuild("8gen2", 8_353_936L, ARCH_8GEN2, 8),
                UpscalerBuild("8gen1", 11_286_672L, ARCH_8GEN1, 8),
                UpscalerBuild("min", 10_492_056L, ARCH_MIN, 2),
            ),
            labelRes = R.string.upscaler_anime_label,
            aboutRes = R.string.upscaler_anime_about,
            slots = setOf(UpscaleSlot.ANIME),
            model = "RealESRGAN x4plus anime 6B",
        ),
        UpscalerSpec(
            id = "upscaler_realistic",
            label = "Realistic 4x",
            about = "4x UltraSharp V2 Lite: for photos and realistic renders.",
            remoteDir = "4x_UltraSharpV2_Lite",
            builds = listOf(
                UpscalerBuild("8gen2", 23_461_888L, ARCH_8GEN2, 8),
                UpscalerBuild("8gen1", 23_662_592L, ARCH_8GEN1, 8),
                UpscalerBuild("min", 21_647_360L, ARCH_MIN, 2),
            ),
            labelRes = R.string.upscaler_realistic_label,
            aboutRes = R.string.upscaler_realistic_about,
            slots = setOf(UpscaleSlot.REALISTIC),
            model = "4x UltraSharp V2 Lite",
        ),
        // ⭐⭐ GitHub #189: two full ESRGANs (RRDB 23 blocks) that keep grain and texture, where the built-ins are
        // denoising Lite/compact nets. Files unchanged on our HF ([HOSTED]), pinned by the SHA-256 OpenModelDB
        // publishes; CC BY-NC-SA 4.0, credited in `guide/pages/credits.md` and NOTICE. Run by the DiT engine
        // (`.pth`, backend 054), the route an imported ESRGAN takes.
        UpscalerSpec(
            id = "upscaler_remacri",
            label = "Remacri 4x",
            about = "4x-Remacri by foolhardy: keeps film grain, skin and fabric texture. A full ESRGAN.",
            remoteDir = "",
            builds = listOf(
                UpscalerBuild(
                    "ESRGAN", 67_025_055L, 0, 0, url = HOSTED + "4x_foolhardy_Remacri.pth",
                    sha256 = "e1a73bd89c2da1ae494774746398689048b5a892bd9653e146713f9df8bca86a", anyChip = true,
                ),
            ),
            labelRes = R.string.upscaler_remacri_label,
            aboutRes = R.string.upscaler_remacri_about,
            fileName = "upscaler.pth",
            slots = setOf(UpscaleSlot.REALISTIC),
        ),
        UpscalerSpec(
            id = "upscaler_ultrasharp",
            label = "UltraSharp 4x",
            about = "4x-UltraSharp by Kim2091, the full model: lots of detail, keeps texture. Photos and art.",
            remoteDir = "",
            builds = listOf(
                UpscalerBuild(
                    "ESRGAN", 66_961_958L, 0, 0, url = HOSTED + "4x-UltraSharp.pth",
                    sha256 = "a5812231fc936b42af08a5edba784195495d303d5b3248c24489ef0c4021fe01", anyChip = true,
                ),
            ),
            labelRes = R.string.upscaler_ultrasharp_label,
            aboutRes = R.string.upscaler_ultrasharp_about,
            fileName = "upscaler.pth",
            // ⭐ Its author: "Any, it's universal".
            slots = setOf(UpscaleSlot.REALISTIC, UpscaleSlot.ANIME),
        ),
    )

    /**
     * ⭐⭐ Upscalers the user brought — imported from a bare `.bin`, the same
     * way [CustomModels] handles a checkpoint, but far simpler: an upscaler
     * IS one loose file, so there is no family to infer, only a name and the
     * bytes. Reported 2026-09-18: *"i need allowing of importing upscalers
     * like local dream"*.
     *
     * ⚠ Populated by [scanCustom], not cached across process death — same
     * reasoning as [CustomModels.scanned]: the normal way one of these
     * arrives is a copy made while the app is running.
     */
    @Volatile
    var scanned: List<UpscalerSpec> = emptyList()
        private set

    /** Every upscaler this app knows about, built-in first. */
    fun allSpecs(): List<UpscalerSpec> = ALL + scanned

    /**
     * Re-reads [BackendProcess.modelsDir] for directories that are a bare
     * `upscaler.bin` and nothing this catalogue or [CustomModels] already
     * claims.
     *
     * ⚠⚠ Skips a checkpoint's OWN directory, and skips a built-in upscaler's
     * id — both share the same root as a plain `id -> directory` mapping, so
     * a collision would otherwise shadow one with the other, exactly the trap
     * [CustomModels.scan] guards against for checkpoints.
     */
    fun scanCustom(context: Context) {
        val reserved = ALL.map { it.id }.toSet() + ModelCatalog.builtIn.map { it.id }.toSet()
        scanned = BackendProcess.modelsDir(context).listFiles().orEmpty()
            .filter { it.isDirectory && it.name !in reserved }
            .mapNotNull { dir ->
                val f = (listOf(FILE_NAME) + GGML_FILES).map { File(dir, it) }.firstOrNull { it.isFile && it.length() > 0 }
                if (f != null) {
                    UpscalerSpec(
                        id = dir.name,
                        label = dir.name,
                        about = if (f.name == FILE_NAME) "Imported: ${dir.name}." else "Imported ESRGAN: ${dir.name}.",
                        fileName = f.name,
                        remoteDir = "",
                        // ⚠ Empty, like a custom checkpoint's: there is no URL
                        // that could produce this file, and an empty list is
                        // what tells [UpscalerCard] there is no re-download
                        // offer if it is ever deleted.
                        builds = emptyList(),
                    )
                } else null
            }
            .sortedBy { it.label.lowercase() }
    }

    /** ⚠ A directory name: no separators, no leading dot, not empty — [CustomModels.isValidName]'s rule. */
    fun isValidName(name: String): Boolean =
        name.isNotBlank() && name.none { it == '/' || it == '\\' || it == ':' } && !name.startsWith(".")

    /**
     * ⚠ What an import refuses before a byte is copied: the file type, then a name it cannot take. Throws as `require`
     * does. On its own so that the picker's import ([importWithEngine]) refuses before it downloads anything.
     */
    fun checkImport(context: Context, name: String, ext: String) {
        val fileName = "upscaler.$ext"
        require(fileName == FILE_NAME || fileName in GGML_FILES) { "an upscaler is a .bin, .pth or .safetensors file" }
        require(isValidName(name)) { "\"$name\" is not a usable name" }
        // ⚠ CK-B5: without case. Shared storage matches folder names that way, so `Upscaler_Anime` WAS the built-in's
        // folder: the import replaced its file.
        require(ALL.none { it.id.equals(name, ignoreCase = true) }) { "\"$name\" is a built-in upscaler's name; pick another" }
        require(ModelCatalog.builtIn.none { it.id.equals(name, ignoreCase = true) }) {
            "\"$name\" is a checkpoint's name; pick another"
        }
        // ⚠⚠ Audit A07-2: the folder may already be there, an upscaler imported earlier under this name or another
        // model's folder. ⇒ Only an upscaler's folder is written into.
        val dir = File(BackendProcess.modelsDir(context), name)
        require(!dir.exists() || (listOf(FILE_NAME) + GGML_FILES).any { File(dir, it).isFile }) {
            "\"$name\" is the folder of another model; pick another name"
        }
    }

    /**
     * ⭐ The picker's import, whole: what the import refuses is refused first ([checkImport]), then the DiT engine an
     * ESRGAN runs on is fetched when the phone has none (23 MB, backend 054), then the copy ([importCustom]).
     * ⚠ The engine before the copy ([install]'s order): fetched after it, a failed engine download said "could not
     * import" of an upscaler that was imported, listed only at the next refresh. ⚠ ...and after the checks: a name the
     * import refuses is answered at once, not after 23 MB. ⚠ Blocking, network.
     */
    fun importWithEngine(context: Context, name: String, ext: String, open: () -> InputStream): UpscalerSpec {
        checkImport(context, name, ext)
        if ("upscaler.$ext" != FILE_NAME && !DitEngine.isInstalled(context)) DitEngine.install(context, onProgress = {})
        return importCustom(context, name, ext, open)
    }

    /**
     * Copies [open]'s bytes to `modelsDir/[name]/upscaler.bin` and rescans.
     *
     * ⚠ Blocking — call it off the main thread, same as [install].
     */
    fun importCustom(
        context: Context,
        name: String,
        /** ⭐ "bin" (QNN), or "pth" / "safetensors" for an ESRGAN the DiT engine runs. */
        ext: String = "bin",
        open: () -> InputStream,
    ): UpscalerSpec {
        val fileName = "upscaler.$ext"
        checkImport(context, name, ext)
        val dir = File(BackendProcess.modelsDir(context), name)
        // ⚠⚠ Audit A07-2: the folder may already be there, an upscaler imported earlier under this name ([checkImport]
        // let no other model's folder through). A failed import deleted it whole. ⇒ A failure takes away what THIS
        // call made: the part file, and the folder only when it was new.
        val fresh = !dir.exists()
        dir.mkdirs()
        val dest = File(dir, fileName)
        val tmp = File(dir, "$fileName.part")
        try {
            open().use { input -> tmp.outputStream().use { input.copyTo(it) } }
            if (tmp.length() == 0L) throw IOException("that file was empty")
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) throw IOException("could not finish writing ${dest.name}")
            // ⚠ The one it replaces may have another extension, and [scanCustom] takes the first it finds: the old file ran on.
            (listOf(FILE_NAME) + GGML_FILES).filter { it != fileName }.forEach { File(dir, it).delete() }
        } catch (e: Exception) {
            tmp.delete()
            if (fresh) dir.deleteRecursively()
            throw e
        }
        scanCustom(context)
        Log.i(TAG, "imported custom upscaler '$name' (${dest.length()} bytes)")
        return scanned.first { it.id == name }
    }

    /** ⚠ Only for a CUSTOM one — a built-in goes through [delete] instead. */
    fun deleteCustom(context: Context, id: String) {
        File(BackendProcess.modelsDir(context), id).deleteRecursively()
        scanCustom(context)
    }

    fun byId(id: String): UpscalerSpec? = allSpecs().firstOrNull { it.id == id }

    fun installed(context: Context): List<UpscalerSpec> = allSpecs().filter { it.installed(context) }

    /**
     * ⭐⭐ The installed ids, **cached**, for the node's dropdown.
     *
     * ⚠⚠ Cached for the same reason `SelectedModel.resolutions` is: a
     * `NodeType.widgets` getter has no [Context], so it cannot ask the disk —
     * and [UpscaleNode] was therefore defaulting to `ALL.first()` and offering
     * every published upscaler whether or not it was on the device. On this
     * phone that is `upscaler_anime`, which is NOT installed, so a freshly
     * dropped upscale node was pre-set to a file that does not exist and failed
     * the moment it ran. Reported from the phone 2026-09-11 ("I get an error if
     * I just connect an image to upscale").
     *
     * ⚠ Empty until [refresh] runs. Callers fall back to [ALL] so the control
     * is never blank; the node's own run() still names what is missing.
     */
    @Volatile
    var installedIds: List<String> = emptyList()
        private set

    /** ⚠ Call whenever an upscaler is downloaded, imported or deleted. */
    fun refresh(context: Context) {
        scanCustom(context)
        // ⚠ Only what this phone runs: Hires fix and Enlarge ask nothing more than "is there one".
        installedIds = installed(context).filter { it.runsOn(DeviceProbe.caps()) }.map { it.id }
    }

    /**
     * ⚠ The absolute path, or null when it is not installed. Null is the node's
     * cue to fail with a sentence naming the upscaler rather than to hand the
     * backend a path that is not there — QNN's own error for a missing context
     * file names neither the file nor the node.
     */
    fun pathFor(context: Context, id: String): String? =
        byId(id)?.takeIf { it.installed(context) }?.file(context)?.absolutePath

    /**
     * Fetch [spec] into its model directory.
     *
     * ⚠ Blocking — call it off the main thread.
     *
     * ⚠⚠ Downloaded straight to its final name via a `.part` file, with NO
     * unzip step: an upscaler ships as a bare weight file. That is also why
     * there is no "twice the download" free-space rule here, unlike
     * [ModelInstaller] — nothing is ever on disk twice.
     */
    fun install(
        context: Context,
        spec: UpscalerSpec,
        build: UpscalerBuild,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean = { false },
    ) {
        val dir = spec.ownDir(context).apply { mkdirs() }
        val dest = File(dir, spec.fileName)
        val part = File(dir, "${spec.fileName}.part")
        val url = build.url ?: "$BASE_URL${spec.remoteDir}/upscaler_${build.tier}.bin"

        download(url, part, build.bytes, onProgress, isCancelled)

        // ⚠⚠ Renamed only once the bytes are all there. `installed()` tests the
        // final name, so a download killed at 90% must not leave something that
        // answers "yes" — the failure would then be a QNN init error on a
        // truncated context, which names nothing a user can act on.
        if (part.length() != build.bytes) {
            val got = part.length()
            part.delete()
            throw IOException(
                "${spec.label}: downloaded $got bytes, expected ${build.bytes} from $url"
            )
        }
        build.sha256?.let { want ->
            val got = sha256(part)
            if (got != want) {
                part.delete()
                throw IOException("${spec.label}: sha256 is $got, expected $want from $url. The download is corrupt")
            }
        }
        // ⭐ An ESRGAN runs on the DiT engine (backend 054): a phone with no DiT model has none yet (the import's rule).
        // ⚠⚠ BEFORE the file takes its final name: fetched after it, an engine download that failed or was cancelled
        // left a card that read Installed with no Download to press again, and an upscale that could never run. The
        // checked `.part` stays, so the next Download fetches the engine alone.
        if (spec.ggml && !DitEngine.isInstalled(context)) DitEngine.install(context, onProgress, isCancelled)
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) throw IOException("could not finish writing ${dest.name}")
        Log.i(TAG, "installed ${spec.id} tier ${build.tier} (${dest.length()} bytes)")
    }

    /**
     * ⭐ Whether an installed upscaler here runs on the DiT engine: the app then keeps that engine current after an update
     * as it does for a DiT model. A phone with Remacri 4x and no DiT model was passed over, and its engine never came back.
     */
    fun wantsEngine(context: Context): Boolean = installed(context).any { it.ggml }

    /**
     * ⭐ The DiT engine for [spec]'s upscale, fetched (23 MB) when there is none at all: an upscaler installed before the
     * engine came first ([install]), or one found in the folder. The backend's own answer was "cannot load the DiT engine:
     * dlopen failed", with nothing in the app offering the engine to a phone that has no DiT model.
     * ⚠ Only a MISSING engine: one from before an update still upscales when its ABI is the backend's, so it is left to the
     * start-up update and never costs a run a wait for the network. ⚠ Blocking, network.
     */
    fun ensureEngine(context: Context, spec: UpscalerSpec?, isCancelled: () -> Boolean = { false }) {
        if (spec?.ggml != true || DitEngine.file(context).length() > 0L) return
        try {
            DitEngine.install(context, onProgress = {}, isCancelled)
        } catch (e: ModelInstaller.Cancelled) {
            throw e
        } catch (e: IOException) {
            throw IOException("${spec.label} runs on the ${DitEngine.LABEL}, which could not be downloaded. ${e.message}")
        }
    }

    private fun sha256(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** ⚠ The whole directory, `.part` leftovers included. */
    fun delete(context: Context, spec: UpscalerSpec) {
        spec.ownDir(context).deleteRecursively()
    }

    /**
     * ⚠⚠ **A near-copy of `ModelInstaller.download`, and it is a copy on
     * purpose.** The first version of this was written from scratch "because an
     * upscaler is just one file", and it left a 0-byte `upscaler.bin.part` on
     * the device with no picture of why: the stream was opened for WRITING
     * before the response body was opened for READING, so anything that threw
     * on the first read created the file and then abandoned it. The proven
     * downloader opens them the other way round.
     *
     * ⇒ Same order, same `!in 200..299` check, same resume rule, same integrity
     * check. The differences that remain are the ones that are actually
     * different: no zip, and the size comes from the catalogue rather than a
     * `Build`.
     *
     * ⚠ A resumed request answered with `200` rather than `206` means the
     * server ignored the `Range` header and is sending the WHOLE file —
     * appending that produces a file of the right length made of the wrong
     * bytes. Restart cleanly instead.
     *
     * ⚠ `internal`: the segmenter's archive (`segment/Segmenter.kt`) is fetched
     * through this too, rather than through a third copy.
     */
    internal fun download(
        url: String,
        dest: File,
        expected: Long,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        if (dest.exists() && dest.length() == expected) return
        var from = if (dest.exists()) dest.length() else 0L
        // A partial LONGER than the target is not a partial; it is junk.
        if (from > expected) {
            dest.delete()
            from = 0L
        }

        // ⭐⭐ The mirror — the OTHER of the two connection sites. The
        // segmenter and the DiT engine come through here too, so a mirror set
        // in Settings covers them without either knowing about it.
        val conn = (URL(Prefs.apply(url)).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            if (from > 0) setRequestProperty("Range", "bytes=$from-")
        }
        try {
            val code = conn.responseCode
            // ⚠ The URL is in the message. A bare "HTTP 404" on a catalogue
            // whose paths are hand-written says nothing about which path.
            if (code !in 200..299) throw IOException("HTTP $code for $url")
            val append = from > 0 && code == HttpURLConnection.HTTP_PARTIAL
            if (!append) from = 0L

            // ⚠⚠ READ opened before WRITE — see the note above. This ordering
            // is the actual bug fix.
            conn.inputStream.use { input ->
                java.io.FileOutputStream(dest, append).use { output ->
                    copy(input, output, from, expected, onProgress, isCancelled)
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    /** ⚠ Progress throttled to ~1 MB: it crosses to the main thread. */
    private fun copy(
        input: InputStream,
        output: OutputStream,
        startAt: Long,
        total: Long,
        onProgress: (ModelInstaller.Progress) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        val buf = ByteArray(64 * 1024)
        var done = startAt
        var lastReport = 0L
        while (true) {
            if (isCancelled()) throw ModelInstaller.Cancelled()
            val n = input.read(buf)
            if (n < 0) break
            output.write(buf, 0, n)
            done += n
            if (done - lastReport >= 1_000_000L) {
                lastReport = done
                onProgress(ModelInstaller.Progress("downloading", done, total))
            }
        }
        onProgress(ModelInstaller.Progress("downloading", done, total))
    }
}

/**
 * ⭐⭐ **The two upscale buttons** (GitHub #189, the user 2026-12-14): every picker shows exactly these, and Settings
 * chooses the model behind each ([UpscalerChoice]).
 *
 * ⚠ Each one's [id] IS its built-in upscaler's id, on purpose: every flow, node and API call saved before #189 names
 * `upscaler_realistic` / `upscaler_anime`, and they all follow the setting with no migration. The built-in is also
 * the default behind its button, so a person who never opens Settings sees nothing change.
 */
enum class UpscaleSlot(val id: String) {
    // ⚠ Catalogue order ([UpscalerCatalog.ALL]): [UpscalerChoice.auto] keeps the pre-#189 "first installed" rule.
    ANIME("upscaler_anime"),
    REALISTIC("upscaler_realistic"),
    ;

    companion object {
        fun of(id: String?): UpscaleSlot? = entries.firstOrNull { it.id == id }
    }
}

/**
 * ⭐⭐⭐ **What an upscaler id runs as: the ONE function** (#189's sibling rule). The picker's two buttons, the
 * upscale node, the Output's Upscale, Use, flows, the API and Hires fix / Enlarge all reach the weights through
 * [resolve] (via [UpscaleNode.upscaleTo]) or [auto], so the Settings choice holds everywhere.
 *
 * - A button id ([UpscaleSlot]) runs the model Settings chose for it, if installed; else its built-in.
 * - Any other id (an import, Remacri named by Use) runs as itself.
 */
object UpscalerChoice {

    /**
     * ⭐ The id Settings chose for [slot]: the built-in (the slot's own id) until changed. ⚠ Read from [Prefs], a
     * plain cache, so a widgets getter with no Context can ask it too.
     */
    fun chosen(slot: UpscaleSlot): String = Prefs.upscalerFor(slot) ?: slot.id

    /** ⭐ What Settings lists under [slot]: every known upscaler that fits it, installed or downloadable, built-in first. */
    fun options(slot: UpscaleSlot): List<UpscalerSpec> = UpscalerCatalog.allSpecs().filter { slot in it.slots }

    /**
     * ⭐ The model the button wants, installed or not: what its picker row shows and offers to download. ⭐ With no Snapdragon
     * NPU the built-ins cannot run: the button is then the first of its models that can, Remacri 4x behind Realistic and
     * UltraSharp 4x behind Anime (the user, 2026-12-24: Upscale a photo on every chip).
     */
    fun wanted(slot: UpscaleSlot, caps: DeviceProbe.Caps = DeviceProbe.caps()): UpscalerSpec =
        UpscalerCatalog.byId(chosen(slot))?.takeIf { slot in it.slots && it.runsOn(caps) }
            ?: builtIn(slot).takeIf { it.runsOn(caps) }
            ?: UpscalerCatalog.ALL.firstOrNull { slot in it.slots && it.runsOn(caps) }
            ?: builtIn(slot)

    fun builtIn(slot: UpscaleSlot): UpscalerSpec = UpscalerCatalog.ALL.first { it.id == slot.id }

    /**
     * ⭐⭐⭐ The spec [id] runs as. A button: its [wanted] model when installed, else the built-in (a chosen model
     * deleted, never downloaded or an import gone falls back, rather than failing a flow that worked yesterday).
     * Null only for an id nothing knows.
     */
    fun resolve(context: Context, id: String): UpscalerSpec? {
        val slot = UpscaleSlot.of(id) ?: return UpscalerCatalog.byId(id)
        val wanted = wanted(slot)
        // ⚠ The built-in only where it runs: elsewhere the wanted model stays named, so the run says what to download.
        return wanted.takeIf { it.installed(context) } ?: builtIn(slot).takeIf { it.runsOn(DeviceProbe.caps()) } ?: wanted
    }

    /**
     * ⭐ The download to offer when [id] would run nothing installed: a button's [wanted] model (the person chose it),
     * or the named upscaler. Null when something installed runs ([resolve]'s fallback included).
     */
    fun missing(context: Context, id: String): UpscalerSpec? {
        val slot = UpscaleSlot.of(id) ?: return UpscalerCatalog.byId(id)?.takeIf { !it.installed(context) }
        if (resolve(context, id)?.installed(context) == true) return null
        return wanted(slot)
    }

    /** ⭐ [resolve] with no disk access, for a widgets getter: by [UpscalerCatalog.installedIds]. */
    private fun resolveCached(slot: UpscaleSlot): String =
        wanted(slot).id.takeIf { it in UpscalerCatalog.installedIds } ?: slot.id

    /**
     * ⭐⭐ The upscaler Hires fix and Enlarge run, and a new node's default: the first BUTTON whose model is installed
     * (catalogue order, so pre-#189 "first installed" is unchanged at the defaults), then any installed upscaler
     * (someone with only an import), else null. Returns the button's id, so the run still goes through [resolve].
     */
    fun auto(): String? =
        UpscaleSlot.entries.firstOrNull { resolveCached(it) in UpscalerCatalog.installedIds }?.id
            ?: UpscalerCatalog.installedIds.firstOrNull()

    /**
     * ⭐⭐ The Upscaler row of a picture's Info (GitHub #189): the model it ran, as Settings names it, from the stamp
     * kept with its flow ([MediaOutputNode.UPSCALER_MODEL]). A flow kept before the stamp names only what it asked
     * for, so that is shown as it was: a button's name ("Realistic 4x"), never today's Settings choice.
     */
    fun infoName(context: Context, upscaler: String, model: String?): String {
        model?.takeIf { it.isNotBlank() }?.let { m -> return UpscalerCatalog.byId(m)?.modelName(context) ?: m }
        val spec = UpscalerCatalog.byId(upscaler) ?: return upscaler
        return spec.labelRes?.let(context::getString) ?: spec.label
    }

    /** ⭐ The node widgets' default: [auto], else the first button (a fresh install; the run names the download). */
    fun nodeDefault(): String = auto() ?: UpscaleSlot.entries.first().id

    /** ⭐ The node widgets' options: the two buttons, as every picker offers them. */
    val nodeOptions: List<String> get() = UpscaleSlot.entries.map { it.id }
}
