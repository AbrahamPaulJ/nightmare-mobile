package com.abrah.nightmare

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * ⭐⭐ One copy of a model part on the phone, however many models read it (`docs/ALPHA.md` §2, TG-023: two MOSS imports
 * each held the same 5 GB `llm.gguf`, tokenizer and VAE; an imported Klein 9B a second 4.5 GB `llm.gguf`).
 *
 * A model folder that reads another folder's copy holds `<part>.ref`, one line: the kept copy's absolute path. ⚠ No
 * hardlinks or symlinks there: the models folder is on `/sdcard`, FUSE, which refuses both. So a launch whose folder
 * holds a `.ref` passes the backend an app-private folder of symbolic links instead ([launchDir]): every real file of
 * the model and every referenced part, plus `_dit_shared` beside it, so `ditFile()`'s own-then-shared lookup in
 * `main.cpp`, backend 040's `--wan_parts` and every path the app sends all resolve the same. No backend change.
 *
 * ⭐ Identity is by content, never by name: size first, then the first and last 4 MiB, then a full SHA-256 only
 * when both match ([identical]). The catalogue's url rule ([ModelSpec.lentBy]) still serves catalogue models.
 * ⚠ A shared part still LOADS per model: [ModelSpec.loadedBytes] counts a referenced part like an own one.
 */
object SharedFiles {

    const val REF = ".ref"

    /** ⭐ Not worth a reference below this (markers, configs, small JSON). */
    const val MIN_BYTES = 1L shl 20

    // ---- references -------------------------------------------------------------------------------------------

    fun refFile(dir: File, name: String): File = File(dir, name + REF)

    /** ⭐ The kept copy [dir] reads [name] from, or null (no `.ref`, or its target is gone). */
    fun target(dir: File, name: String): File? {
        return pointedAt(dir, refFile(dir, name))?.takeIf { it.isFile }
    }

    /**
     * ⭐ Where [ref] points. ⚠ It holds an absolute path, so a models folder moved to the other place ([ModelStorage]) left every
     * one of them pointing at the old folder: then the same model beside [dir] is the file it meant.
     * ⚠ In the Download folder any app with file access can write a `.ref`, so one that names a place outside the models folders
     * ([inModels]) is never followed: it too means the model beside [dir], or a part that is missing.
     */
    private fun pointedAt(dir: File, ref: File): File? {
        if (!ref.isFile) return null
        val path = runCatching { ref.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        val at = File(path)
        val ours = inModels(dir, at)
        if (ours && at.isFile) return at
        val beside = File(File(dir.parentFile, at.parentFile?.name ?: return null), at.name)
        // ⚠ `beside` is checked too: a path ending in `../x` would step out of the folder again.
        return if (inModels(dir, beside) && (beside.isFile || !ours)) beside else at.takeIf { ours }
    }

    /**
     * ⭐ The app's own two models folders, in its storage and in Download ([ModelStorage]), canonical. A move that was stopped leaves an
     * import in one and the model it reads a part from in the other. ⚠ Only `models` of each, never the folder above.
     */
    @Volatile
    internal var ownModels: List<File> = emptyList()

    /** ⭐ Once at the app's start. ⚠ Each by itself: the Download folder throws while no storage is mounted. */
    fun start(context: Context) {
        ownModels = ModelStorage.Place.entries.mapNotNull { p ->
            runCatching { File(ModelStorage.rootFor(context, p), "models").canonicalFile }.getOrNull()
        }
    }

    /**
     * ⭐ Whether [at] lies in the models folder [dir] is in, in one of the app's own ([ownModels]), or in Local Dream's (its models are
     * read in place, [LocalDreamModels]).
     */
    private fun inModels(dir: File, at: File): Boolean = LocalDreamModels.owns(at) || runCatching {
        val real = at.canonicalFile
        (ownModels + dir.absoluteFile.parentFile!!.canonicalFile).any { real != it && real.startsWith(it) }
    }.getOrDefault(false)

    /** ⭐ [name] as [dir]'s model reads it: its own file, else the referenced copy, else null. */
    fun resolve(dir: File, name: String): File? = File(dir, name).takeIf { it.isFile } ?: target(dir, name)

    /** ⭐ Every part [dir] references, by name (target may be missing: a broken reference). */
    fun refs(dir: File): Map<String, File> =
        dir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(REF) }.mapNotNull { f ->
            f.name.removeSuffix(REF) to (pointedAt(dir, f) ?: return@mapNotNull null)
        }.toMap()

    /** ⭐ Writes [dir]/[name].ref → [kept], through a temp file so a killed write leaves no half reference. */
    fun writeRef(dir: File, name: String, kept: File) {
        val tmp = File(dir, "$name$REF.tmp")
        tmp.writeText(kept.absolutePath)
        val ref = refFile(dir, name)
        if (!tmp.renameTo(ref)) {
            ref.delete()
            if (!tmp.renameTo(ref)) { tmp.delete(); throw java.io.IOException("$name: could not write its reference") }
        }
    }

    // ---- identity ---------------------------------------------------------------------------------------------

    private const val ENDS = 4L shl 20

    /** ⭐ The first and last 4 MiB (the whole file when smaller): the cheap guard before a full hash. */
    fun endsDigest(f: File): String {
        val md = MessageDigest.getInstance("MD5")
        RandomAccessFile(f, "r").use { r ->
            val len = r.length()
            val buf = ByteArray(1 shl 20)
            fun read(from: Long, count: Long) {
                r.seek(from)
                var left = count
                while (left > 0) {
                    val n = r.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n <= 0) break
                    md.update(buf, 0, n)
                    left -= n
                }
            }
            if (len <= 2 * ENDS) read(0, len) else { read(0, ENDS); read(len - ENDS, ENDS) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** ⚠ Blocking, reads the whole file. */
    fun sha256(f: File, isCancelled: () -> Boolean = { false }): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                if (isCancelled()) throw ModelInstaller.Cancelled()
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** ⭐ The same bytes: size, then the ends, then SHA-256 of both. ⚠ Blocking. */
    fun identical(a: File, b: File, isCancelled: () -> Boolean = { false }): Boolean {
        if (a.canonicalPath == b.canonicalPath) return true
        if (!a.isFile || !b.isFile || a.length() != b.length()) return false
        if (runCatching { endsDigest(a) != endsDigest(b) }.getOrDefault(true)) return false
        return runCatching { sha256(a, isCancelled) == sha256(b, isCancelled) }.getOrElse {
            if (it is ModelInstaller.Cancelled) throw it
            false
        }
    }

    // ---- which files may be shared ----------------------------------------------------------------------------

    /**
     * ⭐ A model's PARTS, the files that may be one copy for many: text encoders, VAEs, tokenizers, vision towers,
     * projections. ⚠ Never the DiT weights (`dit.*`, the one file that makes a model itself), a model's own LoRA
     * (MOSS's 8-step one, read by its own path), markers, or anything small.
     */
    internal fun sharable(f: File): Boolean {
        val n = f.name
        if (!f.isFile || f.length() < MIN_BYTES) return false
        if (n.startsWith("dit.") || n.endsWith(".part") || n.endsWith(REF) || n.endsWith(".tmp")) return false
        return n in partNames
    }

    /** ⚠ Every part name the catalogue's DiT models list, less the weights and their own LoRAs. */
    internal fun isPart(name: String): Boolean = name in partNames

    private val partNames: Set<String> by lazy {
        val dits = (ModelCatalog.builtIn + ModelCatalog.video).filter { it.isDit }
        val loras = dits.mapNotNull { it.ownLora }.toSet() +
            setOf(ModelCatalog.WAN_HIGH_DIT, ModelCatalog.WAN_HIGH_LORA, ModelCatalog.WAN_LOW_LORA)
        dits.flatMap { s -> s.files + s.builds.flatMap { it.files } }.map { it.name }
            .filter { !it.startsWith("dit.") && it !in loras }.toSet()
    }

    /** ⭐ The DiT model folders under [root] (catalogue or import, both read through [launchDir]), and `_dit_shared`. */
    internal fun modelDirs(root: File, isDit: (String) -> Boolean = { id -> ModelCatalog.byId(id)?.isDit == true }): List<File> =
        root.listFiles().orEmpty().filter { it.isDirectory && (it.name == CustomModels.DIT_SHARED || isDit(it.name)) }
            .sortedBy { it.name }

    // ---- the Free space scan ----------------------------------------------------------------------------------

    /** ⭐ [copy] is the same bytes as [keep]; replacing it with a reference frees its size. */
    data class Dup(val copy: File, val keep: File) {
        val bytes: Long get() = copy.length()
    }

    /**
     * ⭐ The order a kept copy is chosen in: a catalogue model's own folder first (its own logic never sees the
     * reference), then `_dit_shared`, then the import by name. ⚠ A folder that holds `.ref`s is never a keep target for
     * that name: it does not hold the file.
     */
    private fun keepRank(dir: File, isCatalogue: (String) -> Boolean): Int = when {
        isCatalogue(dir.name) -> 0
        dir.name == CustomModels.DIT_SHARED -> 1
        else -> 2
    }

    /**
     * ⭐⭐ Second copies of one part among [dirs]: grouped by size, then by their ends, then by SHA-256 (only where the
     * ends match, so a phone with no copies hashes nothing). One stays per group ([keepRank]); the rest are [Dup]s.
     * ⚠ `_dit_shared` is never a [Dup.copy]: the backend reads it directly, not through a model's references.
     * ⚠ Blocking.
     */
    fun scan(
        dirs: List<File>,
        isCatalogue: (String) -> Boolean = { id -> ModelCatalog.byId(id)?.isCustom == false },
        isCancelled: () -> Boolean = { false },
        onHash: (File) -> Unit = {},
    ): List<Dup> {
        val files = dirs.flatMap { d -> d.listFiles().orEmpty().filter(::sharable) }
        val out = ArrayList<Dup>()
        for ((_, sameSize) in files.groupBy { it.length() }) {
            if (sameSize.size < 2) continue
            for ((_, sameEnds) in sameSize.groupBy { runCatching { endsDigest(it) }.getOrNull() }) {
                if (sameEnds.size < 2) continue
                val byHash = sameEnds.groupBy { onHash(it); runCatching { sha256(it, isCancelled) }.getOrElse { e -> if (e is ModelInstaller.Cancelled) throw e; null } }
                for ((hash, same) in byHash) {
                    if (hash == null || same.size < 2) continue
                    val ordered = same.sortedWith(compareBy({ keepRank(it.parentFile!!, isCatalogue) }, { it.parentFile!!.name }))
                    val keep = ordered.first()
                    ordered.drop(1).filter { it.parentFile?.name != CustomModels.DIT_SHARED }.forEach { out += Dup(it, keep) }
                }
            }
        }
        return out
    }

    /** ⭐ [scan] over every DiT model folder installed here ([modelDirs]). ⚠ Blocking. */
    fun scanInstalled(context: Context, onHash: (File) -> Unit = {}): List<Dup> =
        scan(modelDirs(ModelCatalog.root(context)), onHash = onHash)

    /**
     * ⭐ Replaces each [Dup.copy] with a reference to its [Dup.keep]: every reference that pointed at the copy is moved
     * to the kept one first, then the reference is written, THEN the copy is deleted (a crash in between leaves a
     * second copy, never a model without its part). Returns the bytes freed.
     */
    fun apply(root: File, dups: List<Dup>): Long {
        var freed = 0L
        for (d in dups) {
            if (!d.copy.isFile || !d.keep.isFile) continue
            val n = d.copy.length()
            retarget(root, d.copy, d.keep)
            writeRef(d.copy.parentFile!!, d.copy.name, d.keep)
            if (d.copy.delete()) freed += n
        }
        return freed
    }

    // ---- references between folders --------------------------------------------------------------------------

    /** ⭐ Every (folder, part name) under [root] whose reference points at [file]. */
    fun referrers(root: File, file: File): List<Pair<File, String>> {
        val path = file.absolutePath
        return root.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }.flatMap { d ->
            refs(d).filter { (_, t) -> t.absolutePath == path }.map { (name, _) -> d to name }
        }
    }

    /** ⚠ Every reference to [from] now points at [to]. */
    internal fun retarget(root: File, from: File, to: File) {
        for ((dir, name) in referrers(root, from)) {
            if (dir == to.parentFile && name == to.name) refFile(dir, name).delete() else writeRef(dir, name, to)
        }
    }

    /** ⭐ A part [dir] held that another model still reads: kept, and where it went. */
    data class Kept(val name: String, val bytes: Long, val by: List<String>)

    /**
     * ⭐⭐ Before [dir] is deleted: each of its files that another folder's reference points at is MOVED into the first
     * such folder (a rename on the same storage, free; that folder's reference is dropped, it holds the file now) and
     * every other reference to it is moved along. The model's Delete then removes only what nobody else reads.
     * Returns what was kept and for whom (folder names).
     */
    fun handOver(root: File, dir: File): List<Kept> {
        referDonorParts(root, dir)
        val kept = ArrayList<Kept>()
        for (f in dir.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(REF) }) {
            // ⚠ A reader that has its own copy too needs no reference: it is no heir, and must not end the others' search.
            val (own, readers) = referrers(root, f).filter { (d, _) -> d != dir }.partition { (d, n) -> File(d, n).isFile }
            own.forEach { (d, n) -> refFile(d, n).delete() }
            if (readers.isEmpty()) continue
            val (heir, heirName) = readers.first()
            val dest = File(heir, heirName)
            val bytes = f.length()
            // ⚠⚠ The caller deletes [dir] next, so a file that cannot be moved is copied, and one that cannot be copied stops the
            // Delete (this throws): the reference was restored here and the file deleted with its folder all the same.
            if (!f.renameTo(dest)) {
                val part = File(heir, "$heirName.part")
                try {
                    f.copyTo(part, overwrite = true)
                    if (part.length() != bytes || !part.renameTo(dest)) throw java.io.IOException("could not keep ${f.name} for ${heir.name}")
                } catch (t: Throwable) {
                    part.delete()
                    throw t
                }
            }
            refFile(heir, heirName).delete()
            for ((d, n) in readers.drop(1)) writeRef(d, n, dest)
            kept += Kept(f.name, bytes, readers.map { it.first.name })
        }
        return kept
    }

    /** ⭐ The imports under [root] that read [dir]'s parts by its name ([CustomModels.PARTS_FROM_FILE]). */
    private fun importsFrom(root: File, dir: File): List<File> = root.listFiles().orEmpty().filter { d ->
        d.isDirectory && d != dir &&
            runCatching { File(d, CustomModels.PARTS_FROM_FILE).readText().trim() }.getOrNull() == dir.name
    }.sortedBy { it.name }

    /** ⭐ The files of [dir] the import [reader] reads there by name: every part it lacks, and MOSS's speed-up while it is on. */
    private fun readByName(dir: File, reader: File): List<File> {
        val speed = CustomModels.mossSpeedLora(reader).takeIf { CustomModels.mossSpeedOn(reader) }
        return dir.listFiles().orEmpty().filter { f ->
            f.isFile && (f.name in partNames || f.name == speed) && resolve(reader, f.name) == null
        }
    }

    /**
     * ⭐⭐ Before [dir] goes: an import that borrows it by name gets a reference to each file it reads there, so the hand-over
     * that follows keeps them for it. ⚠ Without it only references were handed over, so deleting MOSS-Image SFT took the
     * encoder, tokenizer and VAE from every MOSS import (Telegram #9487-9492, 2026-12-21).
     */
    fun referDonorParts(root: File, dir: File) {
        for (d in importsFrom(root, dir)) for (f in readByName(dir, d)) writeRef(d, f.name, f)
    }

    /** ⭐ The run log's tail for a Delete that kept files: ", 2.3 GB kept, used by Klein X". Empty when none. */
    fun keptNote(kept: List<Kept>): String {
        if (kept.isEmpty()) return ""
        val by = kept.flatMap { it.by }.distinct().joinToString { id -> ModelCatalog.byId(id)?.label ?: id }
        return ", %.1f GB kept, used by %s".format(java.util.Locale.ROOT, kept.sumOf { it.bytes } / 1e9, by)
    }

    /** ⭐ What [handOver] would keep, without moving anything: for the Delete confirmation. */
    fun wouldKeep(root: File, dir: File): List<Kept> {
        val byName = importsFrom(root, dir).map { d -> d.name to readByName(dir, d).map { it.name }.toSet() }
        return dir.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(REF) }.mapNotNull { f ->
            val readers = referrers(root, f).filter { (d, _) -> d != dir }.map { it.first.name } +
                byName.filter { (_, names) -> f.name in names }.map { it.first }
            if (readers.isEmpty()) null else Kept(f.name, f.length(), readers.distinct())
        }
    }

    // ---- the launch -------------------------------------------------------------------------------------------

    /**
     * ⭐⭐ The folder a launch passes as `--model_dir` for [dir]: [dir] itself when it references nothing and only this app can
     * open it; else `filesDir/views/<name>/`, symbolic links to each of [dir]'s own files and each referenced part, with
     * `views/_dit_shared` linking the real shared folder (`ditFile()` reads `<model_dir>/../_dit_shared`).
     * ⚠ Real subfolders the backend made there (its prompt cache) are kept between launches; only links are redone.
     *
     * ⭐ A model in `Download/` (ours or Local Dream's) always launches from links, under `filesDir/launch/models/`: the backend
     * writes and reads `<model_dir>/cache/` (what it made of the prompts, tuning files), and every app with file access could
     * read or replace it there. ⚠ `launch/embeddings` stands in for the embeddings, which `main.cpp` looks for two folders up.
     */
    fun launchDir(context: Context, dir: File): File =
        if (isPrivate(context, dir)) launchDir(File(context.filesDir, "views"), dir)
        else launchDir(File(context.filesDir, "launch/models"), dir, always = true)

    /** Where [launchDirWithout] makes its folders: apart from the lender's own, whose links hold every file. */
    private const val LENT = "launch/lent"

    /**
     * ⭐⭐ The folder a model launches from when its weights lie in ANOTHER model's folder [dir], which holds files that are not this model's ([without],
     * [ModelSpec.notMineIn]): links to all but those. ⚠⚠ The backend goes by what lies there: Krea 2 Turbo in an edit's folder, with its vision
     * file, ran as an editor, and image to image lost its start picture. ⚠ A failure here is no reason to launch from [dir] itself.
     */
    internal fun launchDirWithout(filesDir: File, dir: File, without: Set<String>, link: (target: File, at: File) -> Unit = ::symlink): File =
        launchDir(File(filesDir, LENT), dir, always = true) { target, at -> if (at.name !in without) link(target, at) }

    /** ⭐ Whether only this app can open [dir]: its private storage, or its own folder on the shared one (closed since Android 11). */
    internal fun isPrivate(context: Context, dir: File): Boolean = runCatching {
        val real = dir.canonicalFile
        listOfNotNull(context.dataDir, context.getExternalFilesDir(null)).any { real.startsWith(it.canonicalFile) }
    }.getOrDefault(false)

    /** ⭐ [name]'s model is deleted: its launch folders go, with the caches in them. ⚠ Never through a link into a model. */
    fun dropLaunchDirs(context: Context, name: String) {
        for (root in listOf("views", "launch/models", LENT)) runCatching { dropTree(File(File(context.filesDir, root), name)) }
    }

    /** ⚠ `deleteRecursively` follows a link to a folder and empties it; here a link is deleted as a link. */
    private fun dropTree(f: File) {
        if (f.isDirectory && !java.nio.file.Files.isSymbolicLink(f.toPath())) f.listFiles().orEmpty().forEach { dropTree(it) }
        java.nio.file.Files.deleteIfExists(f.toPath())
    }

    /** What a launch folder was made from: name, size and time of each part. Another model under the same name must not read its caches. */
    private const val MADE_FROM = ".made-from"

    /** ⚠ [link] is a test's on a host that cannot make links: it copies, and throws on a name that is there, as the real one does. */
    internal fun launchDir(viewsRoot: File, dir: File, always: Boolean = false, link: (target: File, at: File) -> Unit = ::symlink): File {
        val refs = refs(dir).filterValues { it.isFile }
        if (refs.isEmpty() && !always) return dir
        val view = File(viewsRoot, dir.name).apply { mkdirs() }
        val madeFrom = (dir.listFiles().orEmpty().filter { it.isFile } + refs.values)
            .filter { it.name != TUNED && it.name != MADE_FROM }
            .map { "${it.name} ${it.length()} ${it.lastModified()}" }.sorted().joinToString("\n")
        val stamp = File(view, MADE_FROM)
        if (runCatching { stamp.readText() }.getOrNull() != madeFrom) { dropTree(File(view, CACHE)); dropTree(File(view, TUNED)) }
        fun isLink(f: File) = java.nio.file.Files.isSymbolicLink(f.toPath())
        view.listFiles().orEmpty().filter { isLink(it) || it.isFile && it.name != TUNED }.forEach { it.delete() }
        for (f in dir.listFiles().orEmpty()) {
            if (f.name.endsWith(REF) || f.name.endsWith(".tmp") || f.name.endsWith(".part") || f.name in setOf(CACHE, TUNED, MADE_FROM)) continue
            // ⚠ A link over a name that is there throws, and the launch then falls back to the shared folder.
            if (File(view, f.name).exists()) continue
            link(f, File(view, f.name))
        }
        for ((name, target) in refs) if (!File(dir, name).exists() && !File(view, name).exists()) link(target, File(view, name))
        val shared = File(dir.parentFile, CustomModels.DIT_SHARED)
        val sharedLink = File(viewsRoot, CustomModels.DIT_SHARED)
        // ⭐ Audit A07-8: also when the link names another place: after the models folder was moved it still named the old one.
        val linked = runCatching { java.nio.file.Files.readSymbolicLink(sharedLink.toPath()) }.getOrNull()
        if (shared.isDirectory && linked != shared.toPath().toAbsolutePath()) {
            // ⚠ A link is deleted as a link: `deleteRecursively` would empty the folder it names.
            if (linked != null) sharedLink.delete() else sharedLink.deleteRecursively()
            link(shared, sharedLink)
        }
        if (always) {
            val words = File(dir.parentFile?.parentFile, "embeddings")
            val at = File(viewsRoot.parentFile, "embeddings")
            java.nio.file.Files.deleteIfExists(at.toPath())
            if (words.isDirectory) link(words, at)
        }
        stamp.writeText(madeFrom)
        return view
    }

    /** The backend's own folder in its `--model_dir` (`MnnUtils.hpp`, `ensureCacheDir`). */
    private const val CACHE = "cache"

    /**
     * ⭐ The GPU tuning the SDXL MNN engine writes into its `--model_dir` itself (`PipelineSdxlMnn.hpp`): kept like [CACHE], or every
     * engine start tuned again. ⚠ Never the one in the model's own folder, which in Download any app can replace.
     */
    private const val TUNED = "unet.mnnc"

    internal fun symlink(target: File, at: File) {
        java.nio.file.Files.createSymbolicLink(at.toPath(), target.toPath().toAbsolutePath())
    }
}
