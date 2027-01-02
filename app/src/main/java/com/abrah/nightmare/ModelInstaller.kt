package com.abrah.nightmare

import android.content.Context
import android.net.ConnectivityManager
import android.os.StatFs
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Fetches a checkpoint and unpacks it into its model directory.
 *
 * ⚠ Every guard below is one DreamUI's `ModelDownloader.kt` already paid for on
 * ~1 GB archives over phone connections; none of them is defensive
 * programming for its own sake. The shape is deliberately simpler than that
 * one — a model is a SINGLE archive with no shared-file donor logic,
 * because every entry in `ModelCatalog.all` is self-contained. ⚠ That stays
 * true with SDXL: it shares nothing with SD 1.5 (different encoders, different
 * VAE), so a second family adds entries rather than a donor graph.
 */
object ModelInstaller {

    private const val TAG = "ModelInstaller"
    private const val BUFFER = 1 shl 16

    /**
     * ⚠ How often [fetch] reports progress, at most. 150 ms is ~7 updates a
     * second: faster than a person reads a percentage and slower than the
     * display refreshes, so nothing is gained by a smaller number and the cost
     * is paid on the main thread.
     */
    private const val TICK_MS = 150L

    /** Progress, in the shape a UI can render without knowing the phases. */
    data class Progress(val phase: String, val done: Long, val total: Long) {
        val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
    }

    /**
     * ⭐ How far a conversion is, on the download's scale: [done] of the [all] bytes it writes, as a part of [sourceBytes].
     * ⚠ By a fraction, never `done * sourceBytes / all`: two byte counts multiplied pass 2^63 once both are a few GB, and
     * Anima 2.9B's card read "-2358 of 6573 MB" with an empty bar for the second half of its conversion.
     */
    internal fun convertedShare(done: Long, all: Long, sourceBytes: Long): Long =
        if (all <= 0L) 0L else (done.toDouble() / all * sourceBytes).toLong().coerceIn(0L, sourceBytes)

    class Cancelled : IOException("cancelled")

    /**
     * Downloads and extracts [spec], then verifies the result.
     *
     * ⚠ Blocking. Call it off the main thread; the callers here are coroutines
     * on `Dispatchers.IO`.
     *
     * @param onProgress called from the worker thread, at most every [TICK_MS].
     * @param isCancelled polled during IO so a cancel takes effect promptly
     *   rather than at the end of a gigabyte.
     */
    fun install(
        context: Context,
        spec: ModelSpec,
        /**
         * ⭐ WHICH published build. ⚠ Passed in rather than chosen here: the
         * caller already knows the device, and a downloader that silently
         * picked a tier would be a second place the choice lives.
         */
        build: Build,
        onProgress: (Progress) -> Unit,
        isCancelled: () -> Boolean = { false },
        /**
         * ⭐ The newer build over an installed older one ([ModelSpec.updateBytes]), only ever on the person's tap: without it an
         * install takes the older one as it is. The old file is there until the new one is whole and checked.
         */
        update: Boolean = false,
    ) {
        // ⚠⚠⚠ ONE install per model, across every caller. The Models tab
        // guards its own button, but the headless `model_install` op does not
        // go through it — and on 2026-09-19 the two ran at once on FLUX, both
        // appending to the same in-place `dit.safetensors`: 76 MB and then
        // 115 MB of duplicated stream in the middle of a 3.9 GB file (head and
        // tail both intact). The size check caught it; this stops it. A second
        // caller fails at once rather than waiting behind a 7 GB download.
        if (!inFlight.add(spec.id)) throw IOException("${spec.label} is already downloading")
        try {
            installOnce(context, spec, build, onProgress, isCancelled, update)
        } finally {
            inFlight.remove(spec.id)
        }
    }

    /** ⭐ Where a [RemoteFile.convert] file's download waits for its conversion. */
    internal fun sourceOf(out: File) = File(out.parentFile, out.name + ".source")

    /** ⚠ Model ids with an install running — see [install]. */
    private val inFlight: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun installOnce(
        context: Context,
        spec: ModelSpec,
        build: Build,
        onProgress: (Progress) -> Unit,
        isCancelled: () -> Boolean,
        update: Boolean,
    ) {
        if (spec.isDit && !DitEngine.startsHere) throw IOException(DitEngine.whyNotHere(context, spec.label))  // before gigabytes nothing here can run
        // ⚠ OUR folder, always — never Local Dream's, even when its copy is the one in use.
        val modelDir = spec.ownDir(context).apply { mkdirs() }
        val cache = ModelCatalog.downloads(context).apply { mkdirs() }

        // ⭐⭐ The DiT engine rides along with the WEIGHTS, here rather than in
        // the ViewModel, because the headless `model_install` op is a second
        // caller (`HarnessOps`) and a checkpoint that downloads without the
        // code to run it is the same class of failure in both.
        // ⚠⚠ ONE bar with the model's, the engine first (a tester, 2026-10-13, Krea 2 Turbo on
        // a China mirror: the engine's own 22 MB bar crawled in single-digit MB and then
        // "9000 MB" appeared, which read as a broken progress display). Its bytes are the
        // head of the package total; its verify/unpack phases hold the bar where it is.
        val engineBytes = if (spec.isDit && !DitEngine.isInstalled(context)) DitEngine.BYTES else 0L
        // ⭐ The QNN runtime for this phone's NPU ([QnnPack], ~28 MB once) rides at the head of the same bar, so the
        // first model's download fetches it with progress shown, not the first launch with none.
        val runtimeBytes = QnnPack.missingBytes(
            BackendProcess.runtimeDir(context), DeviceProbe.runtimeLibs(QnnPack.FILES.keys.toList()),
        )
        // ⭐ Less what a donor model holds whole ([ModelSpec.partsFrom]: Fun Control's umT5 and TAEHV).
        // ⭐ An update's bar counts what it downloads, not the parts that stay.
        // ⚠ A stub whose weights are gone counts as there by its length: an older Snapdragon's model would never get them again.
        if (GpuSteps.beside(spec) && !GpuSteps.made(modelDir)) File(modelDir, ModelSpec.DIT_WEIGHTS).takeIf { GpuSteps.isStub(it) }?.delete()
        var fetchList = spec.toFetch(context, update).let { l -> if (update) spec.missingPreferred(context).let { m -> l.filter { it.name in m } } else l }
        // ⚠⚠ What the spec calls MISSING, not every file whose size differs from the catalogue's. A user-swapped
        // `llm.gguf` its header proves whole, or a bring-your-own `dit.safetensors`, passes [ModelSpec.missing] at
        // another size; fetched again, the smaller one was Range-resumed into a file of the official LENGTH made of
        // two files' bytes (it then passed the size check and rendered garbage), the larger one deleted as junk
        // (a 6 GB fine-tune). Repair pressed for a missing VAE must touch the VAE only. ⚠ `null` = the spec reads
        // another folder (Local Dream's): fetch as before, nothing of the user's is in ours.
        val missingNow = if (spec.dir(context) == modelDir) (if (update) spec.missingPreferred(context) else spec.missing(context)).toSet() else null
        val wanted = { f: RemoteFile -> missingNow == null || f.name in missingNow }
        // ⭐ …and an archive's own size, with its extras: the runtime ran a whole bar of its own to the end before the model's began.
        val archives = if (spec.active.isEmpty()) build.bytes + build.extras.sumOf { it.second } else 0L
        // ⚠ Asked once, before anything is made: a file that is in place later still brought its download.
        val sharers = fetchList.filter { fetchList.sharesDownload(it, modelDir) }.toMutableSet()
        val packageTotal = runtimeBytes + engineBytes + archives + fetchList.sumOf { if (it in sharers) 0L else maxOf(it.bytes, it.sourceBytes) }
        if (runtimeBytes > 0) {
            BackendProcess.prepareRuntime(context, isCancelled) { p ->
                onProgress(Progress(p.phase, p.done.coerceAtMost(runtimeBytes), packageTotal.coerceAtLeast(runtimeBytes)))
            }
        }
        if (engineBytes > 0) {
            DitEngine.install(context, { p ->
                val done = runtimeBytes + if (p.total > 0) p.done.coerceAtMost(engineBytes) else engineBytes
                onProgress(Progress(p.phase, done, packageTotal.coerceAtLeast(runtimeBytes + engineBytes)))
            }, isCancelled)
        }

        // ⭐ The GPU's own test before gigabytes ([GpuSteps]): wrong answers end it here.
        if (GpuSteps.wants(spec)) GpuSteps.prepare(context, { onProgress(Progress(it.phase, 0, 0)) }, isCancelled)
        // ⭐ An older Snapdragon's model is not held up by it: the processor draws everything ([GpuSteps.begin]). Asked for alone, its failure is the answer.
        var gpuPart = GpuSteps.part(spec, fetchList)?.takeIf(wanted)
        // ⚠ Out of the list, not only passed over: the processor's file then brings the download, and the bar counts it there.
        fun dropGpuPart() { gpuPart?.let { fetchList = fetchList - it }; sharers.clear(); gpuPart = null }
        if (gpuPart != null) try {
            val test = { GpuSteps.whileTesting { GpuSteps.prepare(context, { onProgress(Progress(it.phase, 0, 0)) }, isCancelled) } }
            // ⚠ A Run goes on beside this download, and its test fails for the memory a picture on the processor holds.
            if (update && !GpuSteps.tested) whenIdle(spec, { onProgress(Progress("waiting for the render to end", 0, 0)) }, isCancelled, test) else test()
        } catch (e: IOException) {
            if (e is Cancelled || update) throw e
            Log.w(TAG, "${spec.id} without the GPU's file: ${e.message}")
            dropGpuPart()
        }

        // ⭐⭐ A plain-file package (the DiT families): each file fetched into
        // the model dir under the name the backend expects, no zip, no extract.
        // ⚠ Straight into place, resumably: a 4 GB file that had to be copied
        // out of a download cache would need twice the space for no reason.
        // A file already present at its full size is skipped by [fetch], which
        // is what lets an interrupted 7 GB install pick up where it stopped.
        if (spec.active.isNotEmpty()) {
            fun room() = fetchList.filter(wanted).sumOf { f ->
                val out = File(modelDir, f.name)
                when {
                    // ⚠ downloads-3: what a `.part` or `.mt` already holds is not asked for again.
                    f.convert == null -> toFetch(f, out)
                    out.isFile && out.length() == f.bytes -> 0L
                    // ⚠ A conversion holds its source and its output at once.
                    f in sharers -> f.madeBytes
                    else -> f.sourceBytes - partialBytes(sourceOf(File(modelDir, f.source))).coerceAtMost(f.sourceBytes) + f.madeBytes
                }
            }
            // ⭐ Room for the processor's files alone: those, and the card offers the GPU's when there is more.
            if (gpuPart != null && !update && freeBytes(modelDir) < room()) { Log.w(TAG, "${spec.id} without the GPU's file: no room for both"); dropGpuPart() }
            requireFreeSpace(modelDir, room())
            // ⭐⭐ ONE bar for the whole package, not one per file. Per file, it
            // ran to 100% on the 3.9 GB DiT and dropped to 0% for the next one
            // — which reads as "it started over" (reported 2026-09-19).
            // Upstream reports packageOffset + done against the package total
            // for the same reason.
            val total = packageTotal
            var before = runtimeBytes + engineBytes
            for ((i, f) in fetchList.withIndex()) {
                val out = File(modelDir, f.name)
                val convert = f.convert
                // ⭐ The second file of one download: the bar stays where that ended.
                val shares = f in sharers
                val at = { done: Long -> if (shares) before else before + done }
                if (!wanted(f)) {
                    Log.i(TAG, "kept ${f.name} (${out.length()} bytes): the spec accepts it as it is")
                } else if (convert == null) {
                    checked(f, out, isCancelled, { move ->
                        if (update) whenIdle(spec, { onProgress(Progress("waiting for the render to end", before + f.bytes, total)) }, isCancelled, move) else move()
                    }) { to ->
                        fetchWithFallback(f.url, f.fallbackUrl, to, f.bytes, "downloading", { p ->
                            onProgress(Progress(p.phase, before + p.done, total))
                        }, isCancelled)
                    }
                } else if (!(out.isFile && out.length() == f.bytes)) {
                    // ⭐ Download the source beside the output (resumable, size-checked like
                    // any file), convert into a `.part`, check the EXACT size, then rename:
                    // a half-written output must never pass for an installed one.
                    val src = sourceOf(File(modelDir, f.source))
                    fetch(f.url, src, f.sourceBytes, "downloading", { p ->
                        onProgress(Progress(p.phase, at(p.done), total))
                    }, isCancelled)
                    val part = File(modelDir, f.name + ".part")
                    // ⚠ A failed or cancelled conversion deletes its 2-3 GB `.part`; the source stays, so a retry
                    // converts again without downloading.
                    val written = try {
                        convert.run(src, part, { done, all ->
                            onProgress(Progress("converting", at(convertedShare(done, all, f.sourceBytes)), total))
                        }, isCancelled)
                    } catch (t: Throwable) {
                        part.delete()
                        // ⭐ …and without the GPU's file the processor's is made all the same. ⚠ Not of a damaged download, which is gone by now.
                        if (f === gpuPart && !update && t is IOException && t !is Cancelled && src.isFile) {
                            Log.w(TAG, "${spec.id} without the GPU's file: ${t.message}")
                            gpuPart = null
                            before += f.sourceBytes
                            continue
                        }
                        throw t
                    }
                    // ⚠⚠ The WRITER's count, not `part.length()`: on Android 17 that read 0 for a finished
                    // 2.28 GB Anima conversion (a tester's S25 and ours, 2026-10-16), so every Anima Turbo
                    // 1.1 download failed at the very end. All four logged until it is understood.
                    val opened = runCatching { java.io.RandomAccessFile(part, "r").use { it.length() } }.getOrDefault(-1L)
                    Log.i(TAG, "converted ${f.name}: wrote $written, exists ${part.exists()}, length ${part.length()}, opened $opened")
                    if (written != f.bytes) {
                        part.delete()
                        throw IOException("${f.name}: converted to $written bytes, expected ${f.bytes}")
                    }
                    if (!part.renameTo(out)) throw IOException("could not move ${part.name} into place")
                    if (fetchList.drop(i + 1).none { it.convert != null && it.source == f.source && wanted(it) }) src.delete()
                    Log.i(TAG, "converted ${f.name} (${f.bytes} bytes) from a ${f.sourceBytes}-byte download")
                }
                if (!shares) before += maxOf(f.bytes, f.sourceBytes)
            }
            val missing = if (update) spec.missingPreferred(context) else spec.missing(context)
            if (missing.isNotEmpty()) {
                throw IOException("install incomplete, still missing: ${missing.joinToString()}")
            }
            Log.i(TAG, "installed ${spec.id} (${spec.bytesOnDisk(context)} bytes)")
            // ⭐ One real step before the first picture ([GpuSteps.check]). ⚠ Only now: what it makes needs the room the download had.
            if (GpuSteps.wants(spec)) alone(GpuSteps.MIN_FREE_RAM) { GpuSteps.whileTesting { GpuSteps.check(context, spec, modelDir, { onProgress(Progress(it.phase, 0, 0)) }, isCancelled) } }
            if (gpuPart != null) try {
                if (alone(GpuSteps.MIN_FREE_RAM) { GpuSteps.whileTesting { GpuSteps.check(context, spec, modelDir, { onProgress(Progress(it.phase, 0, 0)) }, isCancelled) } }) GpuSteps.passed()
                else Log.i(TAG, "${spec.id}: the GPU's step is not checked now, for the memory or a render")
            } catch (e: IOException) {
                if (e is Cancelled || update) throw e
                Log.w(TAG, "${spec.id}: the processor draws it: ${e.message}")
            }
            // ⭐ MOSS's newer weights are in, whole and checked: no mode reads the older ones again, so they go, with nothing rendering from them.
            if (MossModes.isSft(spec.id)) MossModes.oldWeights(context).takeIf { it.isNotEmpty() }?.let { old ->
                whenIdle(spec, { onProgress(Progress("waiting for the render to end", total, total)) }, isCancelled) {
                    old.forEach { if (it.delete()) Log.i(TAG, "removed ${it.parentFile?.name}'s older ${it.name}: the newer one is here") }
                }
            }
            return
        }

        // ⚠ The archive and its unpacked copy are both on disk at once, so the
        // requirement is roughly twice the download. Failing here beats dying
        // three quarters of the way through and leaving both behind.
        // ⚠⚠ For SDXL that is ~7.5 GB free for a 3.7 GB model, and this check
        // is the only thing that says so before an hour of downloading.
        val zip = File(cache, build.archive)
        requireFreeSpace(cache, (build.bytes + build.extras.sumOf { it.second }) * 2 - partialBytes(zip).coerceAtMost(build.bytes))

        var before = runtimeBytes + engineBytes
        val onBar = { p: Progress -> onProgress(if (p.total > 0) Progress(p.phase, before + p.done, packageTotal) else p) }
        download(spec, build, zip, onBar, isCancelled)
        before += build.bytes
        extract(spec, zip, modelDir, onProgress, isCancelled)
        // ⚠ Deleted on success only. A failed extract keeps the archive so a
        // retry resumes from the file rather than re-fetching a gigabyte.
        zip.delete()

        // ⭐ The build's extra archives — resolution patches cut against THIS
        // build's `unet.bin` ([Build.extras]) — into the same directory, where
        // `availableResolutions` discovers them. ⚠ Same resumable, size-checked
        // fetch as the model itself, and the same delete-on-success.
        for ((name, bytes) in build.extras) {
            val extra = File(cache, name)
            fetch(spec.baseUrl + name, extra, bytes, "downloading", onBar, isCancelled)
            before += bytes
            extract(spec, extra, modelDir, onProgress, isCancelled)
            extra.delete()
        }

        val missing = spec.missing(context)
        if (missing.isNotEmpty()) {
            throw IOException("install incomplete, still missing: ${missing.joinToString()}")
        }
        Log.i(TAG, "installed ${spec.id} (${spec.bytesOnDisk(context)} bytes)")
    }

    /**
     * ⚠ Removes the whole directory, archive leftovers included.
     *
     * ⚠⚠ Refuses to delete the model the app is currently set to use unless
     * [force]. Deleting it leaves the backend pointed at a directory that is no
     * longer there, and the failure surfaces as a launch error naming a path
     * rather than as "you deleted the model you were using".
     */
    fun delete(context: Context, spec: ModelSpec): List<SharedFiles.Kept> {
        // ⭐⭐ The model the BACKEND holds is let go first, and that is the only "in use" there is (GitHub #56: an SDXL
        // model stayed undeletable after Wan runs, because it was still the selected one; the reporter asked for a
        // "release models" button). Selected-but-not-loaded was refused for nothing: the callers move the selection.
        // ⚠ Blocking (the process exits first): call it off the main thread. The UI refuses it mid-render.
        // ⚠ …and so is one that runs from this model's files: they move below, and the engine reads them by their old name (Krea 2 Edit from Krea 2 Turbo's).
        val held = BackendProcess.launchedKey?.model?.let { ModelCatalog.byId(it) }
        if (held != null && (held.id == spec.id || held.readsFrom(held.dir(context), spec.dir(context)))) BackendProcess.stop()
        // ⚠⚠ Never in Local Dream's folder (the user, 2026-10-09: used in place, never deleted).
        if (spec.fromLocalDream(context)) {
            throw IllegalStateException(context.getString(R.string.ld_delete_refused, spec.label))
        }
        return remove(context, spec)
    }

    /** ⭐ The files of [spec], with nothing running from them: [delete] after its refusals. What another model reads stays, with that one. */
    internal fun remove(context: Context, spec: ModelSpec): List<SharedFiles.Kept> {
        // ⭐ An import that reads this model's parts by its name gets references first: both hand-overs below follow those.
        SharedFiles.referDonorParts(ModelCatalog.root(context), spec.dir(context))
        // ⭐ A file another installed model borrows goes to that model, not the bin (`docs/ALPHA.md` §2).
        spec.handOverLentFiles(spec.dir(context)).forEach { android.util.Log.i("ModelInstaller", "kept $it (deleting ${spec.id})") }
        // ⭐⭐ …and a file another model reads by reference ([SharedFiles], TG-023) moves to that model: Delete removes
        // only what no other model uses (the user, 2026-12-13).
        val kept = SharedFiles.handOver(ModelCatalog.root(context), spec.dir(context))
        kept.forEach { android.util.Log.i("ModelInstaller", "kept ${it.name} for ${it.by.joinToString()} (deleting ${spec.id})") }
        spec.dir(context).deleteRecursively()
        GpuSteps.forget(context, spec.id)
        DitRoute.dropAppPick(context, spec.id)
        SharedFiles.dropLaunchDirs(context, spec.dir(context).name)
        // ⚠ EVERY tier's archive, not just the one we would pick today: a
        // half-finished download of a different tier is still gigabytes, and it
        // is invisible in the model directory.
        for (b in spec.builds) {
            discard(File(ModelCatalog.downloads(context), b.archive))
            for ((name, _) in b.extras) discard(File(ModelCatalog.downloads(context), name))
        }
        return kept
    }

    /**
     * ⭐ downloads-3: the bytes of [dest] already on the phone: [dest] itself, its single-stream `.part`, or what
     * `.mt.ranges` says the parallel `.mt` holds (sized up front, but only the written ranges take space).
     * ⚠ A free-space check that read [dest] alone saw 0 for every partial: a 7.1 GB download stopped at 6.5 GB asked
     * for 6.8 GB more.
     */
    internal fun partialBytes(dest: File): Long {
        if (dest.isFile) return dest.length()
        val part = partOf(dest)
        if (part.isFile) return part.length()
        if (!File(dest.path + ".mt").isFile) return 0L
        return runCatching {
            File(dest.path + ".mt.ranges").readText().trim().split(' ').sumOf { it.toLong() }
        }.getOrDefault(0L)
    }

    /** ⚠ A download, its single-stream partial (`.part`) and its parallel one ([fetchParallel]'s `.mt` + `.mt.ranges`). */
    internal fun discard(f: File) {
        f.delete()
        partOf(f).delete()
        File(f.path + ".mt").delete()
        File(f.path + ".mt.ranges").delete()
    }

    // ---- internals -------------------------------------------------------

    /**
     * Fetches [spec] into [dest], resuming an existing partial file.
     *
     * ⚠ A resumed request that is answered with a plain `200` instead of `206`
     * means the server ignored the `Range` header and is sending the WHOLE
     * file: appending that to the partial would produce a file of the right
     * length made of the wrong bytes. What is here already is read past ([stream]).
     */
    private fun download(
        spec: ModelSpec,
        build: Build,
        dest: File,
        onProgress: (Progress) -> Unit,
        isCancelled: () -> Boolean,
    ) = fetch(spec.url(build), dest, build.bytes, "downloading", onProgress, isCancelled)

    /** ⭐ A download that has not become its file yet, running or stopped: nothing loads it. */
    internal fun isPartial(name: String): Boolean = listOf(".part", ".mt", ".mt.ranges", ".unchecked").any { name.endsWith(it) }

    /** Where [checked] downloads a file that has a [RemoteFile.sha256]. */
    internal fun unchecked(out: File) = File(out.path + ".unchecked")

    /**
     * What [f] still needs on the disk: its size without what a stopped download of it holds. ⚠ A file with a [RemoteFile.sha256] is
     * downloaded under its other name only ([checked]), so what lies under [out] is another file's: MiniMax H3's older DiT is the
     * LARGER one, and an update over it asked for no room at all.
     */
    internal fun toFetch(f: RemoteFile, out: File): Long =
        if (out.length() == f.bytes) 0L
        else (f.bytes - partialBytes(if (f.sha256 != null) unchecked(out) else out)).coerceAtLeast(0L)

    /** ⭐ [work] where nothing renders and [free] bytes of memory are there; otherwise not now: the model's first start does it. False when it waits for that. */
    internal fun alone(free: Long, work: () -> Unit): Boolean {
        if (ErrorReport.availableRamBytes() in 1 until free || !RunLock.tryAcquire(UPDATE, picture = false)) return false
        try { work() } finally { RunLock.release(UPDATE) }
        return true
    }

    /** The [RunLock]'s name while an update puts its file in place. */
    internal const val UPDATE = "update"

    /**
     * ⭐ Runs [move], which puts a newer file under a name the backend may have open, while nothing renders and with the backend that
     * holds [spec] let go. ⚠ The engine reads its weights off that name for as long as a clip runs, and a clip's schedule was chosen
     * by the file it began with ([ModelCatalog.videoShift]).
     */
    internal fun whenIdle(spec: ModelSpec, waiting: () -> Unit, isCancelled: () -> Boolean, move: () -> Unit) {
        while (!RunLock.tryAcquire(UPDATE, picture = false)) {
            if (isCancelled()) throw Cancelled()
            waiting()
            Thread.sleep(TICK_MS)
        }
        try {
            // ⚠ Any mode of it: they read one file ([MossModes]).
            if (MossModes.all(spec).any { it.id == BackendProcess.launchedKey?.model }) BackendProcess.stop()
            move()
        } finally {
            RunLock.release(UPDATE)
        }
    }

    /**
     * ⭐ [fetch]es [f] into [out], through its [RemoteFile.sha256] when it has one. ⚠ Under another name until the check has passed: the
     * right size and name count as installed, so an app killed during the check would have kept an unchecked file for good.
     */
    internal fun checked(
        f: RemoteFile, out: File, isCancelled: () -> Boolean = { false },
        /** Runs the rename into place, now or once it may ([whenIdle]). */
        place: (move: () -> Unit) -> Unit = { it() },
        fetch: (File) -> Unit,
    ) {
        val sha = f.sha256
        if (sha == null || out.length() == f.bytes) return fetch(out)
        val raw = unchecked(out)
        fetch(raw)
        if (SharedFiles.sha256(raw, isCancelled) != sha) {
            raw.delete()
            throw IOException("${f.name}: the download is damaged, try again")
        }
        place {
            java.nio.file.Files.move(
                raw.toPath(), out.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
        }
        // ⚠ What a stopped download of the file before this one left under [out]'s own name: nothing reads it again.
        partOf(out).delete()
        File(out.path + ".mt").delete()
        File(out.path + ".mt.ranges").delete()
    }

    /** ⭐ [fetch] from [url], then from [fallback] if that fails for any reason but a cancel (one resumable `.part` serves both). */
    internal fun fetchWithFallback(
        url: String,
        fallback: String?,
        dest: File,
        bytes: Long,
        label: String,
        onProgress: (Progress) -> Unit,
        isCancelled: () -> Boolean = { false },
    ) {
        try {
            fetch(url, dest, bytes, label, onProgress, isCancelled)
        } catch (e: Cancelled) {
            throw e
        } catch (e: IOException) {
            if (fallback == null || isCancelled() || e is Storage) throw e
            Log.w(TAG, "${dest.name}: $url failed (${e.message}); trying $fallback")
            try {
                fetch(fallback, dest, bytes, label, onProgress, isCancelled)
            } catch (x: Cancelled) {
                throw x
            } catch (x: IOException) {
                throw toTell(listOf(e, x))
            }
        }
    }

    /**
     * ⭐⭐ One resumable, size-checked GET: the only downloader in the app.
     *
     * ⚠⚠ Lifted out of [download] rather than copied for the video models
     * ([com.abrah.nightmare.npu.VideoInstaller]). The resume rules below are the
     * part that is easy to get subtly wrong (a `200` answering a `Range`
     * request appends a whole file onto a partial one and produces a file of
     * the right LENGTH made of the wrong bytes), and two copies of that
     * reasoning is one copy that eventually stops matching.
     * ⭐ A connection that drops, stalls or ends early is asked again from where the file stands, for as long as the
     * file keeps growing ([Patience]). What ends a download at once is a cancel or the server's own answer ([NoRetry]).
     *
     * @param bytes the expected size. ⚠⚠ **THE integrity check**: nothing here
     *   publishes a checksum, and a truncated body arrives as a perfectly
     *   successful read.
     */
    fun fetch(
        url: String,
        dest: File,
        bytes: Long,
        label: String,
        onProgress: (Progress) -> Unit,
        isCancelled: () -> Boolean = { false },
    ) {
        if (dest.exists() && dest.length() == bytes) {
            Log.i(TAG, "already downloaded: ${dest.name}")
            return
        }
        // ⚠⚠ The single stream writes `<dest>.part` and renames it on the exact size, as the parallel path does
        // with `.mt`: a partial under the FINAL name is a file every other reader (a GGUF's header check, a custom
        // DiT's exists check) can take for an installed one. ⚠ A short [dest] from a build before this is that
        // partial: it becomes the `.part` and keeps resuming.
        val part = partOf(dest)
        if (!part.exists() && dest.isFile && dest.length() in 1 until bytes) dest.renameTo(part)
        // ⭐⭐ Big files over [PARALLEL] connections, unless a single-stream partial is
        // already here, which keeps resuming the way it started.
        if (bytes >= parallelMinBytes && !(part.exists() && part.length() > 0)) {
            if (fetchParallel(url, dest, bytes, label, onProgress, isCancelled)) return
        }
        single(url, part, bytes, dest.name, label, true, onProgress, isCancelled)
        if (!part.renameTo(dest)) throw IOException("could not move ${part.name} into place")
    }

    /**
     * ⭐ [fetch] for a caller that checks and renames its own [part]: the tools, the upscalers, the engines and the QNN
     * runtime ([UpscalerCatalog.download]). One connection, the same rule for a drop and for what is already here.
     */
    internal fun fetchInto(
        url: String,
        part: File,
        bytes: Long,
        label: String,
        onProgress: (Progress) -> Unit,
        isCancelled: () -> Boolean,
    ) = single(url, part, bytes, part.name.removeSuffix(".part"), label, false, onProgress, isCancelled)

    /**
     * ⭐⭐ One file over one connection at a time into [part]: after a drop the rest is asked for from where [part]
     * stands, until it is whole or [Patience] runs out. Returns only with [part] at exactly [bytes].
     *
     * ⚠⚠ One request and no more until 2026-12-24: anything but a stall ended the download, and on a link that drops a
     * person had to press Download again each time.
     * @param name the file's name, for the sentence a person reads.
     * @param resume whether that sentence may promise that the next Download resumes ([gaveUp]).
     */
    private fun single(
        url: String,
        part: File,
        bytes: Long,
        name: String,
        label: String,
        resume: Boolean,
        onProgress: (Progress) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        // ⭐⭐ The mirror, applied HERE and not in the catalogue ([Prefs.apply];
        // [LoraSources] applies it to its Hugging Face API calls too).
        // ⚠ Read once, before the first try: an address that cannot be read is not a drop to ask again about.
        val source = URL(Prefs.apply(url))
        val arriving = warm(source.host)
        val patience = Patience(source.host, { part.length() })
        val link = Link()
        while (true) {
            if (isCancelled()) throw Cancelled()
            // ⚠ A new row of tries afterwards: the ones the network's end used up are not this connection's.
            if (onHold()) {
                onProgress(Progress(RECONNECTING, part.length(), bytes))
                patience.reset()
                DownloadJob.rest()
                try {
                    waitOut(isCancelled)
                } finally {
                    DownloadJob.awake()
                }
                continue
            }
            // ⚠ A part already whole (the app died before the rename) asks for nothing: the request for "the rest"
            // was answered 416, and that file failed for good.
            if (part.isFile && part.length() == bytes) return
            val failed = try {
                stream(url, source, part, bytes, name, label, link, onProgress, isCancelled)
                return
            } catch (e: Cancelled) {
                throw e
            } catch (e: NoRetry) {
                throw e
            } catch (e: IOException) {
                e
            }
            if (isCancelled()) throw Cancelled()
            if (onHold()) continue
            val wait = patience.next()
            if (wait < 0) throw gaveUp(source.host, arriving, name, part.length(), bytes, link.answered, failed, resume)
            Log.w(TAG, "$name: ${failed.message}; asking again in ${wait / 1000} s")
            onProgress(Progress(RECONNECTING, part.length(), bytes))
            pause(wait) { isCancelled() || onHold() }
        }
    }

    /**
     * ⚠ One connection of [single]: asks for what [part] lacks and writes it. Returns when the body ended with [part]
     * whole; anything else is thrown, as a [NoRetry] when another connection would be told the same.
     * ⚠⚠ [part] comes out no shorter than it went in, unless the server has another file. The tries come by themselves,
     * so an answer that is not the rest (a mirror's page, a server without ranges) meets several GB here with nobody
     * there to press Cancel: it cut them to nothing.
     */
    private fun stream(
        url: String,
        source: URL,
        part: File,
        bytes: Long,
        name: String,
        label: String,
        link: Link,
        onProgress: (Progress) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        var from = if (part.exists()) part.length() else 0L
        // A partial LONGER than the target is not a partial; it is junk.
        if (from > bytes) {
            part.delete()
            from = 0L
        }
        val conn = (source.openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            if (from > 0) setRequestProperty("Range", "bytes=$from-")
        }
        // ⚠ A part is the head of the file only when it came from a 206 or from a 200 that named the full size.
        // A 200 with no size that ends short is an error page (not kept, below); one cut off by a cancel is kept, and
        // by a drop or a stall when it had brought more than a page does, so the next try resumes it.
        var prefix = false
        try {
            val code = conn.responseCode
            link.answered = true
            // ⚠⚠ downloads-1/2: the size the server gives for the WHOLE file must be ours. A mirror's error page
            // (a 200 of 1.5 KB) kept as the part was resumed by the next try or the fallback into a file of the
            // right length with HTML at its head; a file re-uploaded at another size came out truncated or never.
            val total = serverTotal(conn, code)
            if (total >= 0 && total != bytes && (code in 200..299 || code == HTTP_RANGE_NOT_SATISFIABLE)) {
                if (isPage(total, from)) throw Page()
                part.delete()
                throw WrongFile(name, total, bytes)
            }
            if (code !in 200..299) throw refused(code, url)
            prefix = code == HttpURLConnection.HTTP_PARTIAL || total == bytes
            // Where this body begins in the file: a 206 says so, anything else sends the file from its first byte.
            // ⚠⚠ What [part] holds already is read past: not appended again (the right length of the wrong bytes, and
            // the size is the only integrity check there is), and not cut off first (a server without ranges, or a
            // mirror that rounds them down, then left less here after its next drop than there was before).
            val at = if (code == HttpURLConnection.HTTP_PARTIAL) rangeStart(conn).let { if (it < 0) from else it } else 0L
            // ⚠⚠ A 206 from PAST the end of [part] would leave a hole in the file.
            if (at > from) {
                part.delete()
                throw NoRetry("the server resumed $name from the wrong place. Download again. That file starts over.")
            }

            conn.inputStream.use { input ->
                local { java.io.FileOutputStream(part, true) }.use { output ->
                    val buf = ByteArray(BUFFER)
                    var written = at
                    var last = 0L
                    val watch = StallWatch()
                    while (true) {
                        if (isCancelled()) throw Cancelled()
                        if (onHold()) throw Held()
                        val n = input.read(buf)
                        if (n < 0) break
                        val known = (from - written).coerceIn(0L, n.toLong()).toInt()
                        if (known < n) local { output.write(buf, known, n - known) }
                        written += n
                        watch.add(n)
                        // ⚠⚠ Throttled on TIME, not bytes. Every chunk would be
                        // thousands of updates a second — but so was the 1 MB
                        // rule this replaced, because it scales with the
                        // CONNECTION: at 60 MB/s it fires 60 times a second, and
                        // each one crosses to the main thread. A bar cannot show
                        // more than the display refreshes anyway.
                        val now = android.os.SystemClock.uptimeMillis()
                        heard[source.host] = now
                        if (now - last >= TICK_MS) {
                            last = now
                            onProgress(Progress(label, written, bytes))
                        }
                    }
                    onProgress(Progress(label, written, bytes))
                }
            }
        } catch (e: IOException) {
            // ⚠⚠ Broken off before it had shown itself to be the file, and short enough for a page: not kept. As the
            // head of the file it was resumed by the next try, into the right length of the wrong bytes.
            if (!prefix && e !is Cancelled && part.length() - from in 1L until REFILL_BYTES) cutBack(part, from)
            throw e
        } finally {
            conn.disconnect()
        }

        val have = part.length()
        if (have == bytes) return
        // ⚠ LONGER than expected is not a short download and cannot be resumed: the next attempt discards it (the
        // top of this function). Saying "resume" there promised a thing that does not happen.
        if (have > bytes) {
            throw NoRetry("the download came out larger than expected ($name) and is damaged. Download again. That file starts over.")
        }
        if (!prefix) {
            // ⚠ It ended, and it was not the file: [part] is again what it was before.
            if (from >= REFILL_BYTES) {
                cutBack(part, from)
                throw Page()
            }
            part.delete()
            throw NoRetry(
                "the download stopped short. ${amount(have, bytes)} arrived ($name). Download again. That file starts over."
            )
        }
        // ⚠⚠ A body that ends before its size is a DROP, whatever `read` called it: the JDK reports the normal end of
        // a stream, Android throws. It ended the download with "stopped short" before; now the part stays and
        // [single] asks for the rest.
        throw EndedEarly()
    }

    /** ⚠ [single]'s partial. */
    private fun partOf(dest: File) = File(dest.path + ".part")

    /** The whole file's size a 206 or a 416 names (the 1000 of `bytes 100-199/1000`); -1 when it does not say. */
    private fun rangeTotal(conn: HttpURLConnection): Long =
        conn.getHeaderField("Content-Range")?.substringAfterLast('/', "")?.trim()?.toLongOrNull() ?: -1L

    /** ⚠ What the server says the WHOLE file is: the total of a 206 or a 416, the length of anything else; -1 when unknown. */
    private fun serverTotal(conn: HttpURLConnection, code: Int): Long =
        if (code == HttpURLConnection.HTTP_PARTIAL || code == HTTP_RANGE_NOT_SATISFIABLE) rangeTotal(conn) else conn.contentLengthLong

    private const val HTTP_RANGE_NOT_SATISFIABLE = 416

    /** ⚠ The server sends a file of another size than this version expects: an error page, or a file changed upstream. */
    private class WrongFile(name: String, total: Long, bytes: Long) : NoRetry(
        "the server sent another file for $name (${sizeText(total)}, this version expects ${sizeText(bytes)}). " +
            "Try again later or update the app."
    )

    /**
     * ⚠⚠ A page where the rest of the file should be: a mirror's error or a Wi-Fi sign-in, sent with a 200. It says
     * nothing about the file, so what is here of it stays and the rest is asked for again, like a drop ([Patience]).
     */
    private class Page : IOException("the server sent a page instead of the rest of the file")

    /**
     * ⚠ Whether an answer of [size] bytes is a [Page] and not another version of the file ([WrongFile]): under
     * [REFILL_BYTES], while [held], more than that, is here already. With less here there is nothing to lose, and the
     * refusal can name the size.
     */
    private fun isPage(size: Long, held: Long): Boolean = size in 0L until REFILL_BYTES && held >= REFILL_BYTES

    /**
     * ⚠ [isPage] of a 200 that answers one range of [fetchParallel]. One that names no size (a phone asks for gzip, and a
     * packed page has none) is read until it ends, or is too long for a page.
     */
    private fun answersWithPage(conn: HttpURLConnection, held: Long): Boolean {
        var size = conn.contentLengthLong
        if (size < 0 && held >= REFILL_BYTES) {
            size = 0L
            conn.inputStream.use { input ->
                val buf = ByteArray(BUFFER)
                while (size < REFILL_BYTES) {
                    val n = input.read(buf)
                    if (n < 0) break
                    size += n
                }
            }
        }
        return isPage(size, held)
    }

    /** ⚠ [part] back to its first [keep] bytes: what followed them was not the file. Gone if the storage refuses even that. */
    private fun cutBack(part: File, keep: Long) {
        if (keep == 0L || runCatching { java.io.RandomAccessFile(part, "rw").use { it.setLength(keep) } }.isFailure) part.delete()
    }

    /** ⚠ KB under 1 MB: an error page of 1.5 KB read "0 MB". */
    internal fun sizeText(b: Long): String = if (b < 1L shl 20) "${b shr 10} KB" else "${b shr 20} MB"

    /**
     * ⭐ [url] as a failure's message shows it: without its query. ⚠⚠ A CivitAI download's address is signed in its
     * query ([LoraSources.resolve]), and whoever holds the whole address can fetch that file until it expires, a day
     * later. The message goes into the app's log and the error report, which people post in public (security review,
     * 2026-12-24). The host and the path are what a reader needs.
     */
    internal fun shown(url: String): String = url.substringBefore('?').substringBefore('#')

    /** ⚠ …and here for the tools' small files: "0 of 0 MB arrived". */
    private fun amount(have: Long, bytes: Long): String =
        if (bytes < 1L shl 20) "${have shr 10} of ${bytes shr 10} KB" else "${have shr 20} of ${bytes shr 20} MB"

    /** The first byte a 206 carries (`Content-Range: bytes 100-199/1000`); -1 when it does not say. */
    private fun rangeStart(conn: HttpURLConnection): Long =
        conn.getHeaderField("Content-Range")?.substringAfter("bytes ", "")?.substringBefore('-')?.trim()?.toLongOrNull() ?: -1L

    /**
     * ⭐ How many connections a big download uses (a tester, 2026-10-13: *"increase the
     * number of download threads? Download speeds are too slow when using mirrors in
     * China"* — a mirror throttles per connection, so four ranges are ~four times one).
     */
    private const val PARALLEL = 4

    /** ⚠ Below this, one connection: four requests for a small file cost more than they save. */
    @androidx.annotation.VisibleForTesting
    internal var parallelMinBytes = 64L shl 20

    /** ⚠ How often the ranges file is rewritten (after an fsync of what it claims). */
    private const val PERSIST_MS = 1_000L

    private class RangesRefused : NoRetry("the server ignored a Range request")

    /**
     * ⭐ The same answer to a download that holds bytes already: a drop, asked again under [Patience] with every byte kept. ⚠⚠ As
     * [RangesRefused] it deleted what all four ranges held: one such answer took a download back to 0 after gigabytes.
     */
    private class WholeFile : IOException("the server answered a Range request with the whole file")

    /** ⚠ A connection still alive but barely moving ([StallWatch]); a fresh one resumes the file. */
    private class Stalled : IOException("the download slowed to a crawl")

    /**
     * ⭐ Throws [Stalled] when a connection delivers under [STALL_BYTES] in [STALL_MS]. ⚠⚠ The 60 s read
     * timeout only catches a connection that sends NOTHING; one trickling a few KB a second never trips
     * it and the bar sits still (a tester's Qwen 2.1 Turbo at 88%, 2026-10-16; a CDN edge "downloading
     * single digits of MB" before, #4691). A reconnect usually lands on another edge.
     */
    private class StallWatch {
        private var since = android.os.SystemClock.uptimeMillis()
        private var got = 0L
        fun add(n: Int) {
            got += n
            val now = android.os.SystemClock.uptimeMillis()
            if (now - since < STALL_MS) return
            if (got < STALL_BYTES) throw Stalled()
            since = now
            got = 0L
        }
    }

    private const val STALL_MS = 30_000L
    private const val STALL_BYTES = 256L shl 10

    // ---- when a download gives up -----------------------------------------

    /**
     * ⚠ A failure another connection cannot mend: the server's definite answer (401, 403, 404, another file, a Range
     * request it ignored) or the phone's own storage. No [Patience] is spent on it: it ends the download at once.
     */
    internal open class NoRetry(message: String?, cause: Throwable? = null) : IOException(message, cause)

    /** ⚠ The phone's own storage failing (full, the folder gone): no other connection mends that, and no other address ([toTell]). */
    private class Storage(cause: IOException) : NoRetry(cause.message, cause)

    /** ⚠ The server asking for time (408, 429, 5xx): tried again, and named in the sentence when it never lets up ([gaveUp]). */
    private class Busy(val code: Int, url: String) : IOException("HTTP $code for ${shown(url)}")

    /** ⚠ A body that ended before the size it named. */
    private class EndedEarly : IOException("the connection closed before the end of the file")

    /** ⚠ A range of [fetchParallel] with its tries used up ([Patience]); [last] is the failure that ended the row. */
    private class Spent(val last: IOException) : IOException(last.message, last)

    /**
     * ⭐ [fetch] used up its tries ([Patience]): the message is a whole sentence for a person ([gaveUp]), the cause is the
     * failure that ended the row.
     */
    open class GaveUp internal constructor(message: String, cause: Throwable) : IOException(message, cause)

    /**
     * ⭐ …and the host had not answered once: no address, no route, a timeout or a reset before any status line, in every
     * try. [host] is the one that was asked: the mirror's, while one is chosen ([Prefs.apply]). [arriving]: it had been
     * sending another file until just before, so this is a link that dropped and not a host out of reach.
     */
    class NoAnswer internal constructor(
        val host: String, val arriving: Boolean, message: String, cause: Throwable,
        /** ⭐ Part of the file is here and the next Download goes on from it. */
        val kept: Boolean = false,
    ) :
        GaveUp(message, cause)

    /** Hugging Face's own name: what a download asks while no mirror is chosen. */
    private val HF_HOST = URL(Prefs.HF_ORIGIN).host

    /**
     * ⭐ Whether [e], or what it wraps, is Hugging Face itself out of reach: not one answer in the whole download. ⚠ Not a
     * drop in the middle of a model, not a refusal, and never while a mirror is chosen.
     */
    internal fun hfUnreachable(e: Throwable): Boolean =
        generateSequence(e) { it.cause }.take(6).any { it is NoAnswer && it.host == HF_HOST && !it.arriving }

    /**
     * ⭐ What a person reads when a download failed with [e]. Hugging Face out of reach is one sentence that names the
     * mirror setting (the owner's call, 2026-12-24); no room ([NoSpace]) and a silent host ([NoAnswer]) are sentences in the
     * person's language too, while the log and the report keep the English message; anything else is [said], its own words. ⚠ A phone with no network at
     * all ([connected]) is told to check the connection: no mirror mends that.
     */
    fun whyFailed(context: Context, e: Throwable, said: String = e.message ?: e.javaClass.simpleName): String =
        if (hfUnreachable(e) && connected(context)) context.getString(R.string.download_hf_no_answer)
        else generateSequence(e) { it.cause }.take(6).firstNotNullOfOrNull { t ->
            when (t) {
                // ⭐ In GB as the phone's own storage page counts: what is needed rounded up, what is there down.
                is NoSpace -> context.getString(
                    R.string.download_no_space, CustomModels.gbUp(t.needed),
                    String.format(java.util.Locale.ROOT, "%.1f", t.free / 100_000_000 / 10.0),
                )
                is NoAnswer -> context.getString(if (t.kept) R.string.download_no_answer_kept else R.string.download_no_answer, t.host)
                else -> null
            }
        } ?: said

    /**
     * ⚠ Whether Android has a network connected, not whether it found the internet there (NET_CAPABILITY_VALIDATED): that
     * check asks Google, which is out of reach in the places the mirror is for. Unknown counts as connected.
     */
    internal fun connected(context: Context): Boolean = runCatching {
        context.getSystemService(ConnectivityManager::class.java).activeNetwork != null
    }.getOrDefault(true)

    /**
     * ⚠ Which failure is told when every address of one file failed ([failures], in the order they were asked). Hugging
     * Face out of reach comes before anything another address did: a mirror mends it ([hfUnreachable]). Else the last one,
     * or the first when no address answered. ⚠ The phone's own storage before all of them: a mirror does not mend that.
     */
    internal fun toTell(failures: List<IOException>): IOException =
        failures.firstOrNull { it is Storage }
            ?: failures.firstOrNull { hfUnreachable(it) }
            ?: if (failures.all { it is NoAnswer }) failures.first() else failures.last()

    /** ⭐ [failures] of an engine's hosts, each by its name, as one: every host is named, and the cause is the one [toTell] picks. */
    internal fun noSource(label: String, failures: List<Pair<String, IOException>>): IOException = IOException(
        "$label: no source answered. " + failures.joinToString("; ") { (host, e) -> clause(host, e) },
        toTell(failures.map { it.second }),
    )

    /** ⚠ [e]'s words as a part of another sentence: no full stop, and [of] (a host, a file) in front unless they name it. */
    internal fun clause(of: String, e: Throwable): String {
        val said = (e.message ?: e.javaClass.simpleName).trimEnd('.')
        return if (of in said) said else "$of: $said"
    }

    /** ⚠ Whether the host has answered at all in this download, with any status: what tells "no connection" from a drop. */
    private class Link {
        @Volatile
        var answered = false
    }

    /**
     * ⭐ How many tries in a row may bring nothing before a download gives up ([Patience]): eight, with pauses of 1, 2,
     * 4, 8, 16, 30 and 30 s between them. A link that is gone for a minute and a half comes back into the same download.
     */
    @androidx.annotation.VisibleForTesting
    internal const val TRIES = 8

    /**
     * ⚠ ...and three, with pauses of 1 and 2 s, for a download that has not started: nothing arrived in this one, nor
     * from its host in any other for [WARM_MS]. With no connection or a blocked host every try can wait out the 30 s
     * connect timeout, and eight of those kept a person five minutes from the sentence that says so.
     */
    @androidx.annotation.VisibleForTesting
    internal const val FIRST_TRIES = 3

    /** ⚠ What a try must bring to count: less is nothing ([StallWatch]'s own measure of a crawl). */
    private const val REFILL_BYTES = STALL_BYTES
    private const val PAUSE_MAX_MS = 30_000L

    /** ⚠ A pause is slept in slices this long, so a Cancel ends it at once ([pause]). */
    private const val NAP_MS = 100L

    /** ⚠ How long after its last byte a host still counts as delivering: the next file of the same model starts inside it. */
    private const val WARM_MS = 120_000L

    /** What the bar says during a pause: it is waiting, not stuck. */
    internal const val RECONNECTING = "reconnecting"

    /**
     * When each host last sent a byte of any download ([android.os.SystemClock.uptimeMillis]), by the name it was asked
     * under. ⚠ By host: one that is blocked was given eight tries because another had just delivered the engine.
     */
    private val heard = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun warm(host: String): Boolean =
        heard[host]?.let { android.os.SystemClock.uptimeMillis() - it < WARM_MS } == true

    /** ⚠ Tests only: no download has received anything yet, as on a fresh start ([FIRST_TRIES]). */
    internal fun coldForTest() = heard.clear()

    /**
     * ⚠ One slice of a pause. A test puts its own here, to count the pauses and to cancel inside one.
     * ⚠ `SystemClock.sleep`, not `Thread.sleep`: under Robolectric it only moves the test clock, so a test that meets a
     * dead address does not wait out a minute and a half.
     */
    @androidx.annotation.VisibleForTesting
    @Volatile
    internal var nap: (Long) -> Unit = { android.os.SystemClock.sleep(it) }

    /** ⚠ Waits [ms], and returns at once when [stopped] says so: a Cancel pressed during a 30 s pause. */
    private fun pause(ms: Long, stopped: () -> Boolean) {
        var left = ms
        while (left > 0 && !stopped()) {
            val slice = minOf(left, NAP_MS)
            nap(slice)
            left -= slice
        }
    }

    /**
     * ⭐ Whether the system has stopped the transfer for now ([DownloadJob.paused]): connections close, no try is counted,
     * and the download waits where it stands.
     */
    @androidx.annotation.VisibleForTesting
    @Volatile
    internal var onHold: () -> Boolean = { DownloadJob.paused }

    /** ⚠ A connection given up because of [onHold]: neither a drop nor a cancel. */
    private class Held : IOException("the system stopped the transfer")

    private fun waitOut(stopped: () -> Boolean) {
        while (onHold() && !stopped()) nap(NAP_MS)
    }

    /** ⚠ [block] reads or writes the phone's own storage: what it throws is a [Storage], not a drop. */
    private inline fun <T> local(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw Storage(e)
    }

    /**
     * ⚠ A status that is not the file. 408, 429 and 5xx are the server asking for time ([Busy], tried again); any other
     * (401, 403, 404, 416, a redirect not followed) is its answer, and asking again changes nothing.
     */
    private fun refused(code: Int, url: String): IOException =
        if (code == 408 || code == 429 || code >= 500) Busy(code, url)
        else NoRetry("HTTP $code for ${shown(url)}")

    /**
     * ⭐⭐ When a download gives up: after [TRIES] failed tries IN A ROW that brought nothing. The one rule, held by the
     * single stream and by each range of [fetchParallel].
     *
     * ⚠⚠ In a row, not in all. A file had five stalls for its whole length before this, however much arrived between
     * them, and a single stream ended at its first lost byte. Now a try that brought [REFILL_BYTES] before it failed
     * sets the count back to zero, so a link that drops every few hundred MB is asked again for as long as the file
     * grows.
     * ⚠ Brought to the FILE ([file]), not by this connection: a range the server keeps turning away while the others
     * arrive is asked again too. Its pause grows with its OWN failures ([stream]): it asks every 30 s, not every second.
     * ⚠ A server without ranges sends the file from its start each time: nothing is gained until it is past what is here.
     */
    private class Patience(private val host: String, private val stream: () -> Long, private val file: () -> Long = stream) {
        private var streamMark = stream()
        private var fileMark = file()
        private var row = 0
        private var misses = 0

        /**
         * Whether this download is arriving: something came since it began, or from [host] just before. ⚠ Once true it
         * stays so. Asked anew at each failure, "just before" ran out in the middle of a row of 30 s timeouts.
         */
        private var fed = warm(host)

        /** A try just failed: the pause before the next one in ms, or -1 when that was the last of the row. */
        fun next(): Long {
            val s = stream()
            row = if (s - streamMark >= REFILL_BYTES) 0 else row + 1
            streamMark = maxOf(streamMark, s)
            val f = file()
            if (f - fileMark >= REFILL_BYTES) {
                misses = 0
                fed = true
            } else {
                misses++
            }
            fileMark = maxOf(fileMark, f)
            if (warm(host)) fed = true
            if (misses >= (if (fed) TRIES else FIRST_TRIES)) return -1L
            return minOf(PAUSE_MAX_MS, 1_000L shl (row - 1).coerceIn(0, 5))
        }

        /**
         * ⭐ A new row of tries for after a wait for the system ([onHold]). ⚠ Called BEFORE that wait: it can outlast
         * [WARM_MS], and a download that was arriving then had three tries left, about 3 s, once the app was opened.
         */
        fun reset() {
            if (warm(host) || file() > fileMark) fed = true
            row = 0
            misses = 0
            streamMark = stream()
            fileMark = file()
        }
    }

    /**
     * ⭐ What a person reads once the tries are used up; [last], the failure that ended the row, goes along as the cause
     * (Error details shows it). Three cases: the host never answered ([NoAnswer]), it kept asking for time ([Busy]), or
     * the connection kept breaking.
     * ⚠ Said for a PERSON: it reaches the Models screen verbatim. It printed
     * `size mismatch for X.zip: 913410048 != 1056615116` until the design review, 2026-09-15; the file name stays for
     * the harness log.
     * @param resume false when the caller owns the part file and may delete it ([fetchInto]): nothing is promised then.
     */
    private fun gaveUp(
        host: String,
        arriving: Boolean,
        name: String,
        have: Long,
        bytes: Long,
        answered: Boolean,
        last: IOException,
        resume: Boolean,
    ): GaveUp {
        val kept = if (resume && have >= (1L shl 20)) " ${amount(have, bytes)} are kept." else ""
        if (!answered) {
            val then = if (!resume) "" else if (kept.isEmpty()) " Check the connection, then download again." else " Download again to resume."
            return NoAnswer(host, arriving, "$host did not answer ($name).$kept$then", last, kept.isNotEmpty())
        }
        if (last is Busy) {
            val then = if (!resume) "" else if (kept.isEmpty()) " Download again later." else " Download again later to resume."
            return GaveUp("$host is turning downloads away for now (HTTP ${last.code}, $name).$kept$then", last)
        }
        return GaveUp(
            "the download stopped short. ${amount(have, bytes)} arrived ($name)." + if (resume) " Download again to resume." else "",
            last,
        )
    }

    /**
     * ⭐⭐ [fetch] over [PARALLEL] byte ranges. True when [dest] is complete; false when the
     * server will not serve ranges (or fails before a single byte), and the caller falls back
     * to one connection.
     *
     * ⚠⚠ Written into `<dest>.mt`, never into [dest]: the file is sized up front, and a
     * full-length [dest] is what "installed" means everywhere ([ModelSpec.missing], the top of
     * [fetch]). Renamed into place only when every range is complete.
     * ⚠⚠ Resumable through `<dest>.mt.ranges` — the bytes done per range, written only after
     * an fsync of those bytes, so after a crash it can be behind the data but never ahead.
     * ⭐ A range that drops is asked again under the single stream's rule ([Patience]), measured on the WHOLE file: a
     * range the host keeps turning away is asked again for as long as the others arrive.
     * ⚠⚠ Three tries per range and no more until 2026-12-24, one and two seconds apart: a link gone for three seconds
     * ended a download of several GB, with Java's own text for a sentence.
     */
    private fun fetchParallel(
        url: String,
        dest: File,
        bytes: Long,
        label: String,
        onProgress: (Progress) -> Unit,
        isCancelled: () -> Boolean,
    ): Boolean {
        // ⚠ Read once, before anything is written: an address that cannot be read is not a drop to ask again about.
        val source = URL(Prefs.apply(url))
        val arriving = warm(source.host)
        val mt = File(dest.path + ".mt")
        val side = File(dest.path + ".mt.ranges")
        val starts = LongArray(PARALLEL) { bytes * it / PARALLEL }
        val ends = LongArray(PARALLEL) { bytes * (it + 1) / PARALLEL }
        val resumed = runCatching {
            side.readText().trim().split(' ').map { it.toLong() }
        }.getOrNull()?.takeIf { d ->
            mt.isFile && mt.length() == bytes && d.size == PARALLEL &&
                d.indices.all { d[it] in 0..(ends[it] - starts[it]) }
        }
        if (resumed == null) {
            mt.delete()
            side.delete()
            java.io.RandomAccessFile(mt, "rw").use { it.setLength(bytes) }
        }
        val done = java.util.concurrent.atomic.AtomicLongArray(PARALLEL)
        val synced = java.util.concurrent.atomic.AtomicLongArray(PARALLEL)
        resumed?.forEachIndexed { i, d -> done.set(i, d); synced.set(i, d) }
        fun held(): Long = (0 until PARALLEL).sumOf { done.get(it) }
        val startedWith = held()
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val link = Link()
        // How many ranges are in a pause between two tries: the bar says so when that is every range still at work.
        val waiting = java.util.concurrent.atomic.AtomicInteger(0)
        // ⚠ Live connections, disconnected on cancel: a worker blocked in `read` otherwise waits out the 60 s read
        // timeout before it sees `stop`, and the Cancel the person pressed does nothing for a minute.
        val live: MutableSet<HttpURLConnection> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        // ⚠ Ends every range now: for a cancel, and for a range that failed for good (the others read on for nothing).
        fun halt() {
            if (!stop.getAndSet(true)) live.forEach { runCatching { it.disconnect() } }
        }

        // ⚠⚠ `.mt.ranges` may only claim what an fsync has put on the disk: the sync first. ⚠ One that fails ends the
        // download, as a write that fails does. A lost write is reported once: passed over, the next sync went through
        // and its claim covered the hole.
        fun settle(i: Int, raf: java.io.RandomAccessFile) {
            local { raf.fd.sync() }
            synced.set(i, done.get(i))
        }

        fun range(i: Int) {
            val patience = Patience(source.host, { done.get(i) }, { held() })
            while (!stop.get() && starts[i] + done.get(i) < ends[i]) {
                if (onHold()) {
                    patience.reset()
                    waiting.incrementAndGet()
                    try {
                        waitOut { stop.get() }
                    } finally {
                        waiting.decrementAndGet()
                    }
                    continue
                }
                val pos = starts[i] + done.get(i)
                val conn = (source.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 30_000
                    readTimeout = 60_000
                    instanceFollowRedirects = true
                    setRequestProperty("Range", "bytes=$pos-${ends[i] - 1}")
                }
                live.add(conn)
                var dropped: IOException? = null
                try {
                    if (stop.get()) break
                    val code = conn.responseCode
                    link.answered = true
                    // ⚠⚠ A whole file here, or another one below, ends every range and deletes what all four hold: a
                    // [Page] is told apart from both first.
                    if (code == HttpURLConnection.HTTP_OK) throw if (answersWithPage(conn, held())) Page() else if (held() > 0) WholeFile() else RangesRefused()
                    // ⚠ downloads-2: a total other than ours is another file; its ranges would be cut at our length.
                    if (code == HttpURLConnection.HTTP_PARTIAL || code == HTTP_RANGE_NOT_SATISFIABLE) {
                        val total = rangeTotal(conn)
                        if (total >= 0 && total != bytes) {
                            throw if (isPage(total, held())) Page() else WrongFile(dest.name, total, bytes)
                        }
                    }
                    // ⚠ A connection closed for [onHold] can come back as an answer that is none.
                    if (code != HttpURLConnection.HTTP_PARTIAL) throw if (onHold()) Held() else refused(code, url)
                    // ⚠ A 206 for another offset would be written at ours (see [stream]).
                    if (rangeStart(conn).let { it >= 0 && it != pos }) throw if (held() > 0) WholeFile() else RangesRefused()
                    local { java.io.RandomAccessFile(mt, "rw") }.use { raf ->
                        local { raf.seek(pos) }
                        try {
                            conn.inputStream.use { input ->
                                val buf = ByteArray(BUFFER)
                                var lastSync = android.os.SystemClock.uptimeMillis()
                                val watch = StallWatch()
                                while (!stop.get()) {
                                    val left = ends[i] - starts[i] - done.get(i)
                                    if (left <= 0) break
                                    val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                                    // ⚠ A body that ends before its range is a drop ([stream]). It asked again at
                                    // once before, uncounted and with no pause.
                                    if (n < 0) throw EndedEarly()
                                    local { raf.write(buf, 0, n) }
                                    done.addAndGet(i, n.toLong())
                                    watch.add(n)
                                    val now = android.os.SystemClock.uptimeMillis()
                                    heard[source.host] = now
                                    if (now - lastSync >= PERSIST_MS) {
                                        lastSync = now
                                        settle(i, raf)
                                    }
                                }
                            }
                        } finally {
                            // ⚠ After a drop and a cancel too. What a connection wrote before it failed was only
                            // recorded by the next one's sync: a download that gave up kept up to a second less
                            // than it held.
                            settle(i, raf)
                        }
                    }
                } catch (e: NoRetry) {
                    throw e
                } catch (e: IOException) {
                    if (stop.get()) throw e
                    dropped = e
                } finally {
                    live.remove(conn)
                    conn.disconnect()
                }
                val e = dropped ?: continue
                if (onHold()) continue
                val wait = patience.next()
                if (wait < 0) throw Spent(e)
                Log.w(TAG, "range $i of ${dest.name}: ${e.message}; asking again in ${wait / 1000} s")
                waiting.incrementAndGet()
                try {
                    pause(wait) { stop.get() || onHold() }
                } finally {
                    waiting.decrementAndGet()
                }
            }
        }

        val workers = (0 until PARALLEL).map { i ->
            Thread({
                try {
                    range(i)
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                    halt()
                }
            }, "fetch-${dest.name}-$i").apply { start() }
        }
        // ⚠ Written over in place, each number at one width. `writeText` empties the file first: a full disk or a killed
        // app then left it empty, and the next Download deleted the whole `.mt` for it.
        fun persist() = runCatching {
            val record = (0 until PARALLEL).joinToString(" ") { synced.get(it).toString().padStart(20, '0') }
            java.io.RandomAccessFile(side, "rw").use { it.write(record.toByteArray()) }
        }
        var lastPersist = 0L
        var told = false
        while (workers.any { it.isAlive }) {
            if (isCancelled()) halt()
            if (onHold()) live.forEach { runCatching { it.disconnect() } }
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastPersist >= PERSIST_MS) {
                lastPersist = now
                persist()
            }
            val busy = workers.count { it.isAlive }
            // ⚠ Said once: a wait for the system can last hours, and every line of it reaches the notification shade.
            val waits = busy > 0 && waiting.get() >= busy
            if (!(waits && onHold() && told)) onProgress(Progress(if (waits) RECONNECTING else label, held(), bytes))
            told = waits && onHold()
            // ⚠ Only once every range waits: until then the last bytes are on their way to the disk.
            if (told) DownloadJob.rest() else DownloadJob.awake()
            workers.firstOrNull { it.isAlive }?.join(TICK_MS)
        }
        DownloadJob.awake()
        persist()
        val got = held()
        onProgress(Progress(label, got, bytes))
        if (isCancelled()) throw Cancelled()
        failure.get()?.let { t ->
            // ⚠ Not this file: nothing of it is kept, and one connection would only be told the same.
            if (t is WrongFile) {
                mt.delete()
                side.delete()
                throw t
            }
            // ⚠ Not one answer from the host, on any range: one more connection would wait for the same silence.
            if (t is Spent && got == 0L && !link.answered) {
                mt.delete()
                side.delete()
                throw gaveUp(source.host, arriving, dest.name, 0L, bytes, false, t.last, true)
            }
            // ⚠ Nothing gained: let one connection try instead (a host that refuses ranges,
            // or limits connections). Something gained: fail now, resume next time.
            // ⚠ …and a host that answers a whole row of tries with the whole file gives no ranges now: the file can only be had whole.
            if (t is RangesRefused || got == startedWith && startedWith == 0L || t is Spent && t.last is WholeFile) {
                Log.i(TAG, "${dest.name}: parallel download not possible (${t.message}); one connection")
                mt.delete()
                side.delete()
                return false
            }
            if (t is Spent) throw gaveUp(source.host, arriving, dest.name, got, bytes, link.answered, t.last, true)
            throw t as? IOException ?: IOException(t)
        }
        if (got != bytes || mt.length() != bytes) {
            throw IOException(
                "the download stopped short. ${got shr 20} of ${bytes shr 20} MB " +
                    "arrived (${dest.name}). Download again to resume."
            )
        }
        side.delete()
        if (!mt.renameTo(dest)) throw IOException("could not move ${mt.name} into place")
        Log.i(TAG, "downloaded ${dest.name} over $PARALLEL connections")
        return true
    }

    /**
     * Writes the wanted entries of [archive] into [modelDir], flattened.
     *
     * ⚠ Matched on BASENAME: the archives nest under a build directory
     * (`output_512/qnn_models_8gen2/` for SD 1.5), and the model directory is
     * flat.
     * ⚠ Each file is written to `<name>.part` and renamed, so an interrupted
     * extract cannot leave a truncated file that [ModelSpec.missing] then
     * reports as present.
     */
    private fun extract(
        spec: ModelSpec,
        archive: File,
        modelDir: File,
        onProgress: (Progress) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        archive.inputStream().buffered(BUFFER).use { raw ->
            ZipInputStream(raw).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name.substringAfterLast('/')
                    // ⚠ The SPEC's filter, not one catalogue-wide rule: SD 1.5
                    // ships one `clip_v2.mnn`, SDXL two encoders plus an
                    // external weight file. A shared list would either drop
                    // files SDXL cannot start without or unpack a gigabyte
                    // nothing reads.
                    if (entry.isDirectory || !spec.wanted(name)) {
                        zip.closeEntry()
                        continue
                    }
                    onProgress(Progress("extracting $name", 0, 0))
                    val target = File(modelDir, name)
                    val tmp = File(modelDir, "$name.part")
                    tmp.outputStream().use { out -> copy(zip, out, isCancelled) }
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                    zip.closeEntry()
                    Log.i(TAG, "extracted $name (${target.length()} bytes)")
                }
            }
        }
    }

    /** ⭐ The free bytes [requireFreeSpace] reads, for a caller that chooses rather than refuses (downloads-6, [MrjCatalog.savesFirst]). */
    fun freeBytes(dir: File): Long {
        val stat = StatFs(dir.absolutePath)
        return stat.availableBlocksLong * stat.blockSizeLong
    }

    private fun copy(input: InputStream, output: OutputStream, isCancelled: () -> Boolean) {
        val buf = ByteArray(BUFFER)
        while (true) {
            if (isCancelled()) throw Cancelled()
            val n = input.read(buf)
            if (n < 0) break
            output.write(buf, 0, n)
        }
    }

    /**
     * ⭐ The phone has [free] bytes and [needed] are asked for. ⚠ Known by its TYPE ([whyFailed], [MrjCatalog.keepsSaved]):
     * the message is for the log, and nothing may look for its words.
     */
    class NoSpace(val needed: Long, val free: Long) :
        IOException("not enough free space: need ~${needed shr 20} MB, have ${free shr 20} MB")

    /**
     * ⚠ Public since 2026-09-21: [CustomModels] space-checks a DiT import's
     * shared parts the same way, and two copies of this sum would drift.
     */
    fun requireFreeSpace(dir: File, needed: Long) {
        val free = freeBytes(dir)
        if (free < needed) {
            throw NoSpace(needed, free)
        }
    }
}
