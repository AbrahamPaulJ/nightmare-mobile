package com.abrah.nightmare

import android.content.Context
import android.util.Log
import java.io.File

/**
 * ⭐⭐ **Scratch the app leaves behind, and nothing else.** Ported from
 * upstream `local-dream`'s `utils/TempCleaner.kt` at the user's ask,
 * 2026-09-20, and re-aimed at OUR directory layout — the two apps share the
 * idea and not one path.
 *
 * ⚠⚠⚠ **The rule is conservative by construction: a target has to be
 * something the app can rebuild.** Everything a person would grieve is
 * enumerated as kept, not merely omitted, because the failure mode here is
 * silent and total. ⇒ `filesDir/results` (kept pictures), `filesDir/workflows`
 * (saved flows), `filesDir/sent`, `filesDir/picked` ([PickedFiles] deletes both's own), `filesDir/qnnruntime` (the QNN libraries and
 * the DiT engine), and under the external files dir `models/` (31 GB of
 * checkpoints), `npu/` (8 GB of video weights), `embeddings/`, `segment/` and
 * `plugins/` are NEVER touched.
 *
 * ⚠⚠ The two INBOXES are kept too, and that is deliberate rather than an
 * oversight: `models-inbox/` and `plugins-inbox/` hold archives that FAILED to
 * import, which are kept on purpose so a retry needs no second push
 * (`notes/HANDOFF.md`). Deleting them here would quietly undo that.
 *
 * ⚠ What it does take:
 *
 *  - `downloads/` — part-downloaded archives, which is where the GBs are.
 *    ⚠⚠ Skipped while an install is running, or cleaning pulls the file out
 *    from under a live transfer. ⚠ It costs the RESUME: our downloader
 *    resumes from the partial's length ([ModelInstaller.fetch]), so this
 *    restarts an interrupted download rather than continuing it. That is the
 *    trade the confirm states, and it is upstream's trade too.
 *  - `cacheDir` — clip previews, staged zips, the canary binary, probe PNGs.
 *    Disposable by definition; Android clears it unasked. ⚠ A starred clip is
 *    copied beside its PNG precisely so it survives this
 *    ([canvas.ResultsStore]).
 *  - the harness scratch directories — `dit_edit/`, `inpaint/`, `t2i/` and
 *    `aspect_probe.png`. Diagnostics written by ops in `notes/HANDOFF.md` §5,
 *    read once by whoever ran them, and never by the app.
 *  - the 8 Gen 1 route's converted copies inside a model's folder, once that route is off, and a half-made one always
 *    ([HexAnima.unusedCopies]). The model's own files beside them stay.
 *  - stray plain FILES directly under `models/`. A model is a directory; a
 *    loose file there is a leftover. ⚠ Directories are left alone even when
 *    unrecognised — a custom import is identified by scanning its contents,
 *    not by a marker, so "unrecognised" here does not mean "not a model".
 */
object TempCleaner {
    private const val TAG = "TempCleaner"

    /** ⚠ Harness output, not app state. `notes/HANDOFF.md` §5. */
    // ⚠⚠ EVERY harness op's output folder ([HarnessOps]), not the four it started with: the rest piled up across
    // test sessions on the S25 (dit_bench, detail_run, swap, ...) beside hand-run leftovers (the user, 2026-10-22:
    // "free up some space, I suspect temp files from older sessions"). Keep in step with HarnessOps' outputs.
    internal val SCRATCH_DIRS = listOf(
        // ⚠ Audit A03-12: copies of the photo an inpaint with placed objects wrote until 1.6.474.
        "objects-debug",
        "dit_edit", "inpaint", "inpaint-debug", "t2i", "detail_run", "dit_bench", "dit_lora", "hires", "lora_node",
        "parse", "segment", "swap", "ultrafix", "zit_ab", "lp",
    )
    private val SCRATCH_FILES = listOf("aspect_probe.png", "aspect_i2i.png", "lp_in.png", "pose.mp4")

    /** ⭐ Harness outputs in INTERNAL storage (`diagnose_picture`'s legs). */
    private val INTERNAL_SCRATCH_DIRS = listOf("diagnose_picture")

    /** Bytes [clean] would free right now. ⚠ Call off the main thread. */
    fun scan(context: Context, busy: Boolean = false): Long =
        targets(context, busy).sumOf { sizeOf(it) }

    /** Deletes them and returns what was actually freed. */
    fun clean(context: Context, busy: Boolean = false): Long {
        var freed = 0L
        for (t in targets(context, busy)) {
            val size = sizeOf(t)
            val gone = if (t.isDirectory) t.deleteRecursively() else t.delete()
            if (gone) freed += size else Log.w(TAG, "could not delete ${t.absolutePath}")
        }
        Log.i(TAG, "freed $freed bytes")
        return freed
    }

    /**
     * ⚠ Exposed so a caller can LIST what it is about to remove. The dialog
     * shows a total, but a bug here is invisible without the names.
     */
    fun targets(context: Context, busy: Boolean = false): List<File> {
        // ⚠ An API render holds only [RunLock]: asked here, so the size Settings shows and what is deleted agree.
        val live = busy || RunLock.heldBy != null
        val ext = context.getExternalFilesDir(null)
        val out = mutableListOf<File>()

        // ⚠⚠ Only when nothing is installing — see the class note.
        // ⚠ BOTH model places ([ModelStorage]): a move leaves the old one's
        // part-files behind, and they are scratch wherever they sit.
        if (!live) {
            for (place in ModelStorage.Place.entries) {
                val root = ModelStorage.rootFor(context, place)
                File(root, "downloads").takeIf { it.isDirectory }?.let { out += it }
                File(root, "models").takeIf { it.isDirectory }?.listFiles()
                    ?.filter { it.isFile }
                    ?.forEach { out += it }
                out += routeCopies(File(root, "models"))
                // ⚠ A move interrupted mid-file ([ModelStorage.move]).
                ModelStorage.SUBDIRS.map { File(root, it) }.filter { it.isDirectory }
                    .flatMap { d -> d.walkTopDown().filter { it.isFile && it.name.endsWith(".moving") }.toList() }
                    .forEach { out += it }
            }
        }
        if (ext != null) {
            for (d in SCRATCH_DIRS) File(ext, d).takeIf { it.isDirectory }?.let { out += it }
            for (f in SCRATCH_FILES) File(ext, f).takeIf { it.isFile }?.let { out += it }
            // ⭐ Logcats a test session saved beside them (`app73_krea2_turbo.logcat`).
            ext.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".logcat") }.forEach { out += it }
        }
        for (d in INTERNAL_SCRATCH_DIRS) File(context.filesDir, d).takeIf { it.isDirectory }?.let { out += it }
        context.cacheDir?.listFiles()?.filter { !live || it.name in SAFE_WHILE_BUSY }?.forEach { out += it }
        return out
    }

    private fun routeCopies(models: File): List<File> {
        val on = HexAnima.routeOn()
        return models.listFiles().orEmpty().filter { it.isDirectory }.flatMap { HexAnima.unusedCopies(it, on) }
    }

    /** ⭐ Whether [targets] holds the 8 Gen 1 route's copies because the route is off: the confirm says so. ⚠ Not with the
     * route on: a half-made copy goes then too, and the sentence gives "off" as the reason. ⚠ Off the main thread. */
    fun takesRouteCopies(context: Context, busy: Boolean = false): Boolean =
        !HexAnima.routeOn() && targets(context, busy).any { it.name in HexAnima.COPIES }

    /**
     * ⚠⚠ Audit A11-3: what the cache folder may lose while anything runs, by name. ⚠ The list used to name what to KEEP,
     * and every folder a new model added was missing from it: a press during a Music run deleted the song being made,
     * during Motion transfer the copied driving clip. A name nobody listed is now kept until nothing runs. Only the
     * harness's own probe pictures belong here: never a folder a node, an engine or the API writes to.
     */
    internal val SAFE_WHILE_BUSY = setOf("aspect_i2i_src.png", "save_upscaled_square.png")

    private fun sizeOf(f: File): Long =
        if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        else f.length()
}
