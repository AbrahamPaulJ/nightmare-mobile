package com.abrah.nightmare.canvas

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.abrah.nightmare.Graph
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.three.isObjectFile
import com.abrah.nightmare.variationMark
import org.json.JSONObject
import java.io.File

/**
 * One kept picture: the image, and **the graph that made it**.
 *
 * ⚠ [flow] is the workflow JSON, stored verbatim beside the PNG. ⭐ Keeping it
 * is close to free and was measured before being built: a workflow is **816
 * bytes** (`workflow_io` on a three-node graph) against ~2.6 MB for the picture
 * beside it — a third of a percent. The graph is the expensive thing to
 * *recreate* and the cheap thing to *store*, which is the whole argument for
 * doing it.
 */
data class Result(
    val id: String,
    val savedAt: Long,
    /**
     * ⭐⭐ The [ImageStore] id of the picture this was kept FROM, so the star
     * that kept it can be un-starred.
     *
     * ⚠⚠ A [Result] id is `"r" + currentTimeMillis`, which says nothing about
     * which picture it holds — so nothing could answer "is this one already
     * kept?" and the star was a one-way action. The image id IS a content
     * address (`img_<rgb_sha>`), so it identifies the pixels rather than the
     * moment.
     *
     * ⚠ Null for a result kept before this field existed. Those cannot be
     * un-starred from the node; they are still deletable from Results.
     */
    val imageId: String? = null,
    /** ⚠ May be null for a result kept before its sampler had rolled. */
    val seed: String?,
    val model: String?,
    val prompt: String?,
    val width: Int,
    val height: Int,
    /**
     * ⭐⭐ Which sweep this came from, or null for an ordinary render.
     *
     * ⚠⚠ Results groups by this rather than listing every item, because a
     * 10x10 sweep is a hundred cards that bury every other picture in the tab.
     * The user asked for one entry per batch that opens into its items —
     * 2026-09-10.
     */
    val batchId: String? = null,
    /** ⭐ What made this item different, e.g. `cfg 7.5`. Empty when it is alone. */
    val batchLabel: String = "",
    /**
     * ⭐ How long the run that made it took, by node id plus the whole flow's (the info sheet's
     * "Time" rows). ⚠ Empty for results kept before 1.6.163, and for a picture kept after another run
     * replaced it on the canvas: a time is never borrowed from a different run (Telegram #6293).
     */
    val times: Map<String, Long> = emptyMap(),
    /**
     * ⭐⭐ The kept CLIP, when this result came from a video graph — and null
     * for every picture.
     *
     * ⚠⚠ A COPY in the results directory, not the path the graph produced.
     * That one is in `cacheDir/video/`, which Android clears whenever it wants
     * to, so a starred clip would play until the first time the phone got
     * short of space and then silently be a still. The PNG beside it is kept
     * for exactly the same reason.
     *
     * ⚠ The PNG is still written and is still the poster: the card in the tab
     * is a grid of thumbnails, and decoding a frame out of an MP4 to draw one
     * would be work for a picture that already exists.
     */
    val videoPath: String? = null,
    /**
     * ⭐⭐ Starred — the Favourites filter in the Results tab.
     *
     * ⚠⚠ **Separate from being kept, and that is the whole point of the icon
     * change of 2026-09-15.** The disk keeps a picture; the star keeps it AND
     * flags it. Before this the star WAS the keep, so "in Results" and
     * "favourite" were one fact and there was nothing to filter by.
     *
     * ⚠ Defaults false, so every result kept before this field existed reads
     * back as an ordinary one rather than as a favourite.
     */
    val favourite: Boolean = false,
    /**
     * ⭐ Kept by the output node's AUTOSAVE rather than by a person. ⚠ Only these
     * are deleted when the picture is Cleared from the node (the user's call,
     * 2026-09-17) — something kept or starred by hand was a decision, and a
     * Clear on the canvas must not undo it. Defaults false for older files.
     */
    val auto: Boolean = false,
    /**
     * ⭐ The app version that MADE it, so a picture saved or shared after an update still says which build drew it
     * (GitHub #180: a 1.6.272 picture saved from 1.6.369 said 1.6.369). ⚠ Null for a result kept before 1.6.372:
     * [ResultsStore.madeBy] then asks its run report, and the PNG info leaves the version out when that has none either.
     */
    val version: String? = null,
    /**
     * ⭐ Where each sampler ran, by node id, in Run on's words ("NPU INT8", "GPU"): what the launch really started in
     * ([com.abrah.nightmare.BackendProcess.launchedMode]). ⚠ Empty for a result kept before this field, and no entry for a cached node.
     */
    val ranOn: Map<String, String> = emptyMap(),
    /** ⭐ Each sampler's fixed prompt as it rendered ([com.abrah.nightmare.PromptPrefix.of]); [prompt] stays what was typed. */
    val fixedPrompts: Map<String, String> = emptyMap(),
    /**
     * ⭐ The kept clip's length and frame count, read once from its file ([ClipLength]): Info's "Length" row and the
     * viewer's pill (the owner, 2026-12-24: "for video its shows output res but not output duration"). ⚠ Null for a
     * picture, and for a clip kept before this field until [ResultsStore.withClipLengths] fills it.
     */
    val clipMs: Long? = null,
    val clipFrames: Int? = null,
    /**
     * ⭐ The picture this item's looks were made from, to the times of the Run that made that picture. ⚠ Written at the first look
     * ([ResultsStore.replaceLook]), because [times] then follow the look shown: every later look is counted from these.
     */
    val lookBase: Pair<String, Map<String, Long>>? = null,
    /** ⭐ The clip is a song under its waveform cover: its flow makes music and no video ([ResultsStore.read]). */
    val isSong: Boolean = false,
    /** ⭐ Of a 3D object, for its pill and Info. */
    val triangles: Int? = null,
    /**
     * ⭐ Its own details would not open ([ResultsStore.listed]): only the files beside them are known. ⚠ [auto] is false then, so
     * nothing but the bin in Results ever deletes it ([ResultsStore.deleteAutosaved] refuses it).
     */
    val detailsUnread: Boolean = false,
) {
    /** ⭐ What the picture [original] took: this item's own when it shows it, else what its looks are counted from. Null: not known here. */
    fun timesOf(original: String): Map<String, Long>? =
        if (imageId == original) times else lookBase?.takeIf { it.first == original }?.second

    /** ⭐ Kept or starred by the person: autosave never changes it ([ResultsStore.replaceLook]). */
    val byHand: Boolean get() = !auto || favourite

    val label: String get() = prompt?.take(60)?.ifBlank { null } ?: "no prompt"

    /** ⭐ A 3D object: [videoPath] is its GLB. ⚠ Whatever refuses a clip as no picture refuses it by that alone. */
    val isObject: Boolean get() = isObjectFile(videoPath)

    val clipLength: ClipLength? get() = clipMs?.let { ClipLength(it, clipFrames) }
}

/** ⭐ A clip's length: its duration and, when the file says, its frame count ([fps] from the two). */
data class ClipLength(val ms: Long, val frames: Int? = null) {
    val fps: Int? get() = frames?.takeIf { it > 1 && ms > 0 }?.let { Math.round(it * 1000.0 / ms).toInt() }

    /** ⚠ One frame, or under a tenth of a second (Wan's Seconds 0): a still picture, with no length worth a row or a pill. */
    val still: Boolean get() = frames == 1 || ms < 100

    companion object {
        /** ⚠ Opens the file: never on the main thread. Null when it is not there or names no duration. */
        fun of(f: File): ClipLength? = if (!f.isFile || isObjectFile(f.path)) null else runCatching {
            val r = android.media.MediaMetadataRetriever()
            try {
                r.setDataSource(f.absolutePath)
                val ms = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                val n = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toIntOrNull()
                ms?.takeIf { it > 0 }?.let { ClipLength(it, n?.takeIf { k -> k > 0 }) }
            } finally {
                runCatching { r.release() }
            }
        }.getOrNull()

        /** ⚠ What a store reads a clip with: a test puts its own here (no media reader runs off a phone). */
        @Volatile internal var reader: (File) -> ClipLength? = { of(it) }
    }
}

/** ⚠ What an item's details are opened with: a test puts one here that fails, as a phone with no free file handle does. */
internal object KeptDetails {
    @Volatile var open: (File) -> String = { it.readText() }
}

/**
 * ⭐ How Info and the viewer write a clip's [c] length: "5.1 s, 81 frames at 16 fps", or "30.0 s" for a song
 * ([framesToo] false) and a clip whose frames are not known.
 */
internal fun clipLengthText(ctx: android.content.Context, c: ClipLength, framesToo: Boolean = true): String {
    val secs = String.format(java.util.Locale.getDefault(), "%.1f", c.ms / 1000.0)
    val fps = c.fps
    return if (framesToo && c.frames != null && fps != null) ctx.getString(com.abrah.nightmare.R.string.info_length_frames, secs, c.frames, fps)
        else ctx.getString(com.abrah.nightmare.R.string.info_length_seconds, secs)
}

/**
 * ⭐ A sweep, as the Results tab lists it: one entry that opens into its items.
 *
 * ⚠ `items` is newest-first like everything else here, so the cover is the
 * LAST picture the sweep made rather than the first — which is the one a user
 * was looking at when it finished.
 */
data class ResultGroup(val batchId: String?, val items: List<Result>) {
    val cover: Result get() = items.first()
    val size: Int get() = items.size
    val isBatch: Boolean get() = batchId != null && items.size > 1
}

/**
 * ⭐⭐ Pictures the user chose to keep, each with the graph that produced it.
 *
 * ⚠⚠ **Not the gallery.** Saving to the gallery hands a PNG to MediaStore and
 * loses everything about how it was made; this keeps the flow, which is the
 * point — a favourite you cannot reopen is just a photo, and the phone already
 * has somewhere to put photos.
 *
 * ⚠ App-private storage (`files/results/`), so nothing here is visible to other
 * apps and deleting the app takes it. That is the right default for something
 * the user did not explicitly export; the gallery button is the export.
 */
class ResultsStore(
    private val dir: File,
    /** ⭐ How a kept clip's length is read ([ClipLength.reader]). */
    private val clipLength: (File) -> ClipLength? = { ClipLength.reader(it) },
) {

    private companion object {
        /** ⚠ Process-wide, not per instance: two stores may share one directory. See [keep]. */
        val KEEP_LOCK = Any()
        val SECOND = Regex("""r\d+(_\d+)?\.(orig|undo)\.png""")

        /** ⭐ The longest edge of [full], and of [whole] (a 4096 square is 67 MB). */
        const val FULL_EDGE = 2048
        const val WHOLE_EDGE = 4096

        /** ⭐ [keepLog]'s limits: about 2.4 MB at most. */
        const val LOG_KEEP = 200
        const val LOG_DAYS = 30
    }

    private fun png(id: String) = File(dir, "$id.png")
    private fun meta(id: String) = File(dir, "$id.json")

    /** ⚠ See [Result.videoPath] — absent for every picture result. */
    private fun mp4(id: String) = File(dir, "$id.mp4")

    /** ⭐ …and of a 3D object. */
    private fun glb(id: String) = File(dir, "$id.glb")

    /** ⭐ The clip or the 3D object the picture stands for, or null. */
    private fun beside(id: String): File? = listOf(mp4(id), glb(id)).firstOrNull { it.isFile }

    fun imageFile(id: String): File = png(id)

    // ---- an item whose picture changes ---------------------------------------------------------------

    private fun nextPng(id: String) = File(dir, "$id.png.next")
    private fun nextMeta(id: String) = File(dir, "$id.json.next")

    /** ⚠ For a test only: called between the steps of a change, to die there. */
    internal var step: (String) -> Unit = {}

    private fun move(from: File, to: File) {
        java.nio.file.Files.move(
            from.toPath(), to.toPath(),
            java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
        )
    }

    private fun writePng(bitmap: Bitmap, to: File) {
        val tmp = File(dir, to.name + "." + System.nanoTime() + ".tmp")
        try {
            if (!tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }) {
                throw java.io.IOException("the picture could not be encoded")
            }
            move(tmp, to)
        } finally {
            tmp.delete()
        }
    }

    /**
     * ⭐⭐ The picture waiting in [nextPng] and [json] become the item, together or not at all. ⚠ Two files cannot be
     * renamed as one, so the rename of [nextMeta] is the moment it counts: killed before it, [finish] throws the new
     * picture away; killed after it, [finish] completes the change. Never half of each.
     */
    private fun commit(id: String, json: JSONObject) {
        val tmp = File(dir, "$id.json.next.tmp")
        tmp.writeText(json.toString())
        step("written")
        move(tmp, nextMeta(id))
        step("committed")
        finish(id)
    }

    private fun finish(id: String) {
        if (nextMeta(id).isFile) {
            if (nextPng(id).isFile) move(nextPng(id), png(id))
            step("picture")
            move(nextMeta(id), meta(id))
        } else nextPng(id).delete()
    }

    /** ⭐ What an app that died mid-change left ([commit]). */
    private fun recover() {
        val names = dir.list().orEmpty()
        // ⭐ 1.6.461 to 1.6.466 kept a second picture beside an item; Results never asks for it now (the user, 2026-12-22).
        // ⚠ Once per store: nothing writes such a file any more.
        if (!secondCleaned) {
            secondCleaned = true
            names.filter { SECOND.matches(it) }.forEach { File(dir, it).delete() }
        }
        // ⚠⚠ Audit A11-5: the lock only when there IS something to finish. Every listing took [KEEP_LOCK], which a
        // [keep] holds for its whole PNG encode: the screen (a refresh is on main) froze for one encode, seconds at
        // 4096 px. A keep makes no `.next` file, so a listing never waits for one.
        if (names.none { it.endsWith(".next") }) return
        synchronized(KEEP_LOCK) {
            dir.list().orEmpty().filter { it.endsWith(".next") }
                .map { it.removeSuffix(".next").removeSuffix(".json").removeSuffix(".png") }.distinct()
                .forEach { id -> runCatching { finish(id) } }
        }
    }

    @Volatile private var secondCleaned = false

    /**
     * ⭐⭐ The last look wins: [bitmap] and the settings in [flow] become item [id]'s, and [times] makes its times (an
     * upscale after the Run says what it took) from those of [originalId], the picture the look was made from. ⚠⚠ From the ITEM's stored
     * times, never the last Run's of the session: a picture opened from Results was not made by it, and its old times were lost for good. ⚠ Null, and nothing touched, when the item is not autosave's to change:
     * gone, starred, kept by hand, a clip, or from before looks existed.
     */
    fun replaceLook(
        id: String, bitmap: Bitmap, imageId: String, flow: Workflow, types: Map<String, NodeType>,
        originalId: String? = null,
        /** ⭐ What was done to this look ([com.abrah.nightmare.PostDone]); null when it is not known. */
        post: String? = null,
        times: ((Map<String, Long>) -> Map<String, Long>)? = null,
    ): Result? {
        fun mine(j: JSONObject) = j.optBoolean("looks") && j.optBoolean("auto") && !j.optBoolean("favourite") && beside(id) == null
        fun now() = meta(id).takeIf { it.isFile && png(id).isFile }?.let { JSONObject(it.readText()) }?.takeIf(::mine)
        if (now() == null) return null
        // ⚠ Encoded before the lock: a 4096 px PNG takes seconds, and a Run's own keep must not wait for it.
        val fresh = File(dir, "$id.look.tmp")
        writePng(bitmap, fresh)
        try {
            synchronized(KEEP_LOCK) {
                // ⚠ Asked again: starred while it was being encoded.
                val j = now() ?: return null
                // ⭐ A node renamed since it was kept: what the item holds by that name goes to the one [flow] has ([named]).
                read(id)?.let { r -> named(r, flow.graph).takeIf { it !== r } }?.let { r ->
                    j.put("times", JSONObject(r.times as Map<*, *>)).put("ranOn", JSONObject(r.ranOn as Map<*, *>))
                        .put("fixedPrompts", JSONObject(r.fixedPrompts as Map<*, *>))
                    r.lookBase?.let { j.put("lookBase", lookBaseJson(it.first, it.second)) }
                }
                move(fresh, nextPng(id))
                step("look")
                j.put("imageId", imageId).put("width", bitmap.width).put("height", bitmap.height).put("flow", flow.toJson(types))
                if (times != null) {
                    val held = j.optJSONObject("lookBase")?.takeIf { originalId != null && it.optString("imageId") == originalId }
                    val run = longs((held ?: j).optJSONObject("times"))
                    if (held == null) j.put("lookBase", lookBaseJson(originalId.orEmpty(), run))
                    j.put("times", JSONObject(times(run) as Map<*, *>))
                }
                // ⚠ Never the look's before it: with none known the flow is asked, as for an item kept before this.
                j.put("ranOn", (j.optJSONObject("ranOn") ?: JSONObject()).apply { if (post != null) put(com.abrah.nightmare.PostDone.KEY, post) else remove(com.abrah.nightmare.PostDone.KEY) })
                j.remove("undo")
                j.remove("original")
                commit(id, j)
                return read(id)
            }
        } finally {
            fresh.delete()
        }
    }

    /**
     * ⭐ [r] with its times, route and fixed prompts under the names its nodes have [now], in the same flow with a node renamed
     * since ([renamedSince]). ⚠⚠ An item whose flow took the new name and whose times kept the old one said in its Info that the
     * sampler was "cached", and no longer where it ran. ⚠ [r] itself when no name changed; its file is read only when one did.
     */
    fun named(r: Result, now: Graph): Result {
        val ids = r.times.keys + r.fixedPrompts.keys - com.abrah.nightmare.ui.ResultFilter.TOTAL_MS_KEY
        if (ids.all { it in now.byId }) return r
        val names = flow(r.id)?.let { renamedSince(it.workflow.graph, now) }.orEmpty()
        if (names.isEmpty()) return r
        return r.copy(
            times = r.times.underNames(names), ranOn = r.ranOn.underNames(names), fixedPrompts = r.fixedPrompts.underNames(names),
            lookBase = r.lookBase?.let { (original, took) -> original to took.underNames(names) },
        )
    }

    private fun longs(t: JSONObject?): Map<String, Long> = t?.let { it.keys().asSequence().associateWith { k -> it.optLong(k) } }.orEmpty()

    private fun lookBaseJson(imageId: String, times: Map<String, Long>) =
        JSONObject().put("imageId", imageId).put("times", JSONObject(times as Map<*, *>))

    /** ⚠ `.log.txt`, never `.json`: [all] reads every `*.json` as a result. */
    private fun log(id: String) = File(dir, "$id.log.txt")

    /** ⭐ The run's report kept with [id] ([keepLog]), or null: a result kept by hand, or one whose log was forgotten. */
    fun runLog(id: String): String? = log(id).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    /**
     * ⭐ The app version that made [r] (GitHub #180): its stored one, else the `app:` line of its own run report
     * ([runLog], written by the version that ran), else null. ⚠ Never the running version: a saved picture said
     * today's version while its own report in the app held the right one.
     */
    fun madeBy(r: Result): String? = r.version ?: runLog(r.id)?.let(com.abrah.nightmare.ErrorReport::versionIn)

    /**
     * ⭐ The report of the run that made [id] (the run log's own share, [com.abrah.nightmare.ErrorReport]), kept beside it
     * so a result that looks wrong or took too long can still send its log afterwards (a tester's 26-min Fibo render
     * had none; the user, 2026-11-22). ⚠ Forgotten on their own: older than [LOG_DAYS], or past the newest [LOG_KEEP]
     * (~12 KB each), so they never grow into what the results cost.
     */
    fun keepLog(id: String, text: String, now: Long = System.currentTimeMillis()) {
        if (!png(id).isFile) return
        log(id).writeText(text)
        val logs = dir.listFiles { f -> f.name.endsWith(".log.txt") }.orEmpty().sortedByDescending { it.lastModified() }
        logs.forEachIndexed { i, f ->
            if (i >= LOG_KEEP || now - f.lastModified() > LOG_DAYS * 86_400_000L) f.delete()
        }
    }

    /**
     * ⭐ The kept CLIP, or null when this result is an ordinary picture.
     *
     * ⚠⚠ One `stat`, and the same answer [all] derives. Reading it out of
     * [all] instead costs a directory scan and a JSON parse per result, which
     * a caller in a loop over a selection pays once per item — and the file is
     * the fact here, exactly as [Result.videoPath] says.
     */
    fun clipFile(id: String): File? = beside(id)

    /**
     * ⭐⭐ Star or un-star a result that is already kept.
     *
     * ⚠⚠ It rewrites the metadata in place rather than deleting and re-keeping:
     * the PNG, the clip and the FLOW are the expensive parts and none of them
     * changes. ⚠ Returns the new state so a caller can draw the star without
     * re-listing the whole directory.
     *
     * ⚠ Silently false for an id that is not kept — starring something that is
     * not there is not an error, it is a no-op the UI can ignore.
     */
    fun setFavourite(id: String, on: Boolean): Boolean =
        // ⭐ A star is a decision: from here autosave never changes this picture ([replaceLook]), un-starred or not.
        flag(id) { put("favourite", on).apply { if (on) put("auto", false) } } && on

    /**
     * ⭐ The save icon with Autosave on: off keeps the item for good, as a star does without its flag; on gives it back to autosave,
     * star and all. ⚠ An item from before looks existed stays one autosave does not rewrite. False when it could not be written.
     */
    fun setAuto(id: String, on: Boolean): Boolean =
        flag(id) { put("auto", on).apply { if (on) { put("favourite", false); if (has("looks")) put("looks", true) } } }

    /** ⚠ Under [KEEP_LOCK]: [replaceLook] reads these flags and writes them back, and one set in between was lost. */
    private fun flag(id: String, change: JSONObject.() -> Unit): Boolean = synchronized(KEEP_LOCK) {
        val f = meta(id)
        if (!f.isFile) return false
        try {
            val j = JSONObject(f.readText()).apply(change)
            val tmp = File(dir, "$id.json.tmp")
            tmp.writeText(j.toString())
            if (!tmp.renameTo(f)) { tmp.copyTo(f, overwrite = true); tmp.delete() }
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Keeps [bitmap] and the graph that made it.
     *
     * ⚠ Written to temp files and renamed, the same as [WorkflowStore.save] and
     * for the same reason: a process death midway through a direct write leaves
     * a truncated file, and a favourite that fails to load is worse than one
     * that was never kept.
     *
     * ⚠ Blocking — it encodes a PNG. Call it off the main thread.
     */
    fun keep(
        bitmap: Bitmap,
        /** ⚠ See [Result.imageId] — what makes the star a toggle. */
        imageId: String?,
        workflow: Workflow,
        types: Map<String, NodeType>,
        seed: String?,
        model: String?,
        prompt: String?,
        /** ⭐ Non-null when this is one item of a sweep. See [Result.batchId]. */
        batchId: String? = null,
        batchLabel: String = "",
        /**
         * ⭐ The MP4 this result was made from, copied in beside the PNG.
         *
         * ⚠ ~1-2 MB for a 2 s clip against ~2.6 MB for the picture beside it,
         * so keeping it costs about what keeping the still already did. ⚠ A
         * copy that FAILS does not fail the keep: a result with a poster and a
         * flow is still worth having, and a clip is the one part of it the
         * gallery may already hold. ⚠ A 3D object's does fail it.
         */
        video: File? = null,
        /** ⭐ True when the STAR kept this rather than the disk. */
        favourite: Boolean = false,
        /** ⭐ True when AUTOSAVE kept it. See [Result.auto]. */
        auto: Boolean = false,
        /** ⭐ The run's times by node id (and the whole flow's). See [Result.times]. */
        times: Map<String, Long> = emptyMap(),
        /** ⭐ When it was MADE, for a picture imported from another phone (GitHub #106); null = now. */
        savedAt: Long? = null,
        /** ⭐ The version that made it; an imported picture passes its own. See [Result.version]. */
        version: String? = com.abrah.nightmare.BuildConfig.VERSION_NAME,
        /** ⭐ Where each sampler ran. See [Result.ranOn]. */
        ranOn: Map<String, String> = emptyMap(),
        /** ⭐ See [Result.fixedPrompts]. */
        fixedPrompts: Map<String, String> = emptyMap(),
        /** ⭐ See [Result.lookBase]: for a look kept as a new item. */
        lookBase: Pair<String, Map<String, Long>>? = null,
    ): Result {
        synchronized(KEEP_LOCK) {
            dir.mkdirs()
            // ⚠⚠⚠ **A millisecond is not unique, and a batch keeps in a tight loop.**
            // `"r" + currentTimeMillis()` alone collided whenever two results were
            // kept inside the same millisecond: the second silently overwrote the
            // first's PNG and metadata, and `clipFile` then handed a picture the
            // other result's MP4. Found 2026-09-15 by a test that had been green for
            // days — timing, not logic, decided whether it failed.
            //
            // ⚠ A suffix rather than nanoTime: the id is a FILE NAME and it sorts,
            // so it has to stay readable and monotonic. The loop is bounded by how
            // many results share one millisecond, which is single digits.
            //
            // ⚠⚠⚠ **And the suffix only worked for keeps that run one after
            // another.** Autosave keeps every output node of a Run, each on its
            // own IO coroutine, so a flow with two outputs kept twice AT ONCE:
            // both saw no `r<ms>.png` yet (each was still writing its `.tmp`),
            // both chose the same id and compressed into the SAME
            // `r<ms>.png.tmp`. The first rename filed a PNG of interleaved bytes
            // that Skia refuses ("bad adaptive filter value") — a blank card —
            // and the second found its tmp gone and lost its picture. Reported
            // from a phone 2026-09-19 as "Results does not show the image",
            // only ever with two output nodes.
            //
            // ⇒ Two guards: [KEEP_LOCK] serialises every keep in the process,
            // and `createNewFile` CLAIMS the id atomically rather than asking
            // whether it is free, so a second writer can never share a tmp
            // name even if one ever bypasses the lock. ⚠ The claimed PNG is
            // empty until the rename replaces it, which [all] never lists: a
            // result is listed by its metadata, written last.
            var id = "r" + System.currentTimeMillis()
            var n = 1
            while (meta(id).exists() || !png(id).createNewFile()) {
                id = "r" + System.currentTimeMillis() + "_" + n++
            }
            val tmpPng = File(dir, "$id.png.tmp")
            val tmpMeta = File(dir, "$id.json.tmp")
            // ⚠⚠ A keep that fails part way takes its files with it: the claimed empty PNG and the temps are
            // never listed ([all] lists by metadata) and never deleted, yet [bytes] counts them for ever.
            try {
                if (!tmpPng.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }) {
                    throw java.io.IOException("the picture could not be encoded")
                }
                if (!tmpPng.renameTo(png(id))) {
                    tmpPng.copyTo(png(id), overwrite = true); tmpPng.delete()
                }

                if (video != null && isObjectFile(video.path)) {
                    // ⚠ An object without its file is nothing: a full storage left half of one under the result's name, and nobody was told.
                    video.copyTo(glb(id), overwrite = true)
                    if (glb(id).length() != video.length()) throw java.io.IOException("the 3D object could not be copied whole: is the storage full?")
                } else if (video != null && video.isFile) {
                    runCatching { video.copyTo(mp4(id), overwrite = true) }
                }
                // ⭐ Read once, here (already off the main thread): Info is drawn on it and must not open the file.
                val length = mp4(id).takeIf { it.isFile }?.let { runCatching { clipLength(it) }.getOrNull() }
                val triangles = glb(id).takeIf { it.isFile }?.let { com.abrah.nightmare.three.glbFacts(it)?.triangles }
                val r = Result(
                    id, savedAt ?: System.currentTimeMillis(), imageId, seed, model, prompt,
                    bitmap.width, bitmap.height, batchId, batchLabel,
                    videoPath = beside(id)?.path,
                    favourite = favourite,
                    auto = auto,
                    times = times, lookBase = lookBase,
                    version = version,
                    ranOn = ranOn,
                    fixedPrompts = fixedPrompts,
                    clipMs = length?.ms,
                    clipFrames = length?.frames,
                    triangles = triangles,
                )
                val json = JSONObject()
                    .put("savedAt", r.savedAt)
                    .put("imageId", r.imageId ?: JSONObject.NULL)
                    .put("seed", r.seed ?: JSONObject.NULL)
                    .put("model", r.model ?: JSONObject.NULL)
                    .put("prompt", r.prompt ?: JSONObject.NULL)
                    .put("width", r.width)
                    .put("height", r.height)
                    // ⚠ Written even when null, so a reader never has to guess whether
                    // an absent key means "not a batch" or "an older file".
                    .put("batchId", r.batchId ?: JSONObject.NULL)
                    .put("batchLabel", r.batchLabel)
                    .put("favourite", r.favourite)
                    .put("auto", r.auto)
                    .put("times", JSONObject(r.times as Map<*, *>))
                    .put("lookBase", r.lookBase?.let { lookBaseJson(it.first, it.second) })
                    .put("version", r.version ?: JSONObject.NULL)
                    .put("ranOn", JSONObject(r.ranOn as Map<*, *>))
                    .put("fixedPrompts", JSONObject(r.fixedPrompts as Map<*, *>))
                    .apply { length?.let { putLength(this, it) } }
                    .apply { triangles?.let { put("triangles", it) } }
                    // ⭐ Autosave's own picture, whose look may still change ([replaceLook]).
                    .put("looks", r.auto && r.videoPath == null)
                    // ⭐ The graph, as the same JSON a saved workflow uses — so
                    // reopening a result is exactly reopening a workflow, with no
                    // second format to keep in step.
                    .put("flow", workflow.toJson(types))
                    .toString()
                tmpMeta.writeText(json)
                if (!tmpMeta.renameTo(meta(id))) {
                    tmpMeta.copyTo(meta(id), overwrite = true); tmpMeta.delete()
                }
                return r
            } catch (e: Throwable) {
                for (f in listOf(tmpPng, tmpMeta, png(id), mp4(id), glb(id), meta(id))) f.delete()
                throw e
            }
        }
    }

    /**
     * ⭐⭐ Everything kept, with a sweep's items gathered into one entry.
     *
     * ⚠ Order is by the NEWEST item in each group, so a sweep that just
     * finished is at the top even though its earliest item is older than a
     * single render made in between.
     *
     * ⚠ A result with no `batchId` is its own group of one — so the list has a
     * single shape and the UI does not branch on "is this a batch" per row.
     */
    fun grouped(all: List<Result> = all()): List<ResultGroup> {
        val (batched, single) = all.partition { it.batchId != null }
        val groups = batched.groupBy { it.batchId }
            .map { (id, items) -> ResultGroup(id, items.sortedByDescending { it.savedAt }) }
        return (groups + single.map { ResultGroup(null, listOf(it)) })
            .sortedByDescending { it.items.first().savedAt }
    }

    /**
     * Everything kept, newest first.
     *
     * ⚠ A result whose metadata will not parse is SKIPPED rather than throwing.
     * One bad file must not empty the tab.
     */
    fun all(): List<Result> = try { listed() } catch (e: java.io.IOException) { emptyList() }

    /**
     * ⭐ [all], for a caller that shows the list. ⚠ Throws when the folder is there and would not be listed: that reads as
     * "nothing kept" otherwise, and every picture leaves the screen until the next good listing.
     */
    fun listed(): List<Result> {
        recover()
        val files = dir.listFiles() ?: if (dir.exists()) throw java.io.IOException("the folder of the kept pictures was not listed") else emptyArray()
        return files.toList()
            .filter { it.isFile && it.name.endsWith(".json") }
            .mapNotNull { f ->
                val id = f.name.removeSuffix(".json")
                // ⚠ Would not OPEN is not "gone" and not "broken": left out, the picture vanished without a word.
                try { opened(id) } catch (e: java.io.IOException) { unopened(id, f) } catch (e: Exception) { null }
            }
            .sortedByDescending { it.savedAt }
    }

    /**
     * ⚠ Told from the stored flow's text, not parsed: every item is read each time the list is. ⚠ A flow that makes a
     * video too is not called a song: which of the two this clip is, its text does not say.
     */
    private fun songFlow(flow: String): Boolean =
        "\"${com.abrah.nightmare.music.MusicNode.name}\"" in flow &&
            com.abrah.nightmare.VIDEO_SAMPLER_TYPES.none { it != com.abrah.nightmare.music.MusicNode.name && "\"$it\"" in flow }

    /** ⭐ What is known of an item without its details; null when it was deleted meanwhile. */
    private fun unopened(id: String, f: File): Result? =
        if (!f.isFile || !png(id).isFile) null
        else Result(
            id = id, savedAt = f.lastModified(), imageId = null, seed = null, model = null, prompt = null, width = 0, height = 0,
            videoPath = beside(id)?.path, detailsUnread = true,
        )

    /** ⭐ One item, or null when it is gone or will not read. */
    fun read(id: String): Result? = try { opened(id) } catch (e: Exception) { null }

    /** ⚠ [read], throwing what its details threw: an IOException when they would not open. */
    private fun opened(id: String): Result? {
        val f = meta(id)
        // ⚠ Both halves or neither: a metadata file whose PNG is gone
        // would draw an empty card that cannot be opened.
        if (!png(id).isFile) return null
        val j = JSONObject(KeptDetails.open(f))
        return Result(
            id = id,
            savedAt = j.optLong("savedAt", f.lastModified()),
            imageId = j.optString("imageId").takeIf { it.isNotBlank() && it != "null" },
            seed = j.optString("seed").takeIf { it.isNotBlank() && it != "null" },
            model = j.optString("model").takeIf { it.isNotBlank() && it != "null" },
            prompt = j.optString("prompt").takeIf { it.isNotBlank() && it != "null" },
            width = j.optInt("width"),
            height = j.optInt("height"),
            batchId = j.optString("batchId").takeIf { it.isNotBlank() && it != "null" },
            batchLabel = j.optString("batchLabel"),
            favourite = j.optBoolean("favourite", false),
            auto = j.optBoolean("auto", false),
            lookBase = j.optJSONObject("lookBase")?.let { it.optString("imageId") to longs(it.optJSONObject("times")) },
            times = j.optJSONObject("times")?.let { t ->
                t.keys().asSequence().associateWith { k -> t.optLong(k) }
            }.orEmpty(),
            // ⚠ Read off the DISK rather than out of the metadata:
            // the file is the fact, and a `hasVideo` flag in the
            // JSON could outlive the clip it names.
            videoPath = beside(id)?.path,
            version = j.optString("version").takeIf { !j.isNull("version") && it.isNotBlank() },
            ranOn = j.optJSONObject("ranOn")?.let { t ->
                t.keys().asSequence().associateWith { k -> t.optString(k) }.filterValues { it.isNotBlank() }
            }.orEmpty(),
            fixedPrompts = j.optJSONObject("fixedPrompts")?.let { t ->
                t.keys().asSequence().associateWith { k -> t.optString(k) }.filterValues { it.isNotBlank() }
            }.orEmpty(),
            clipMs = j.optLong("clipMs", 0L).takeIf { it > 0 },
            clipFrames = j.optInt("clipFrames", 0).takeIf { it > 0 },
            triangles = j.optInt("triangles", 0).takeIf { it > 0 },
            isSong = mp4(id).isFile && songFlow(j.optString("flow")),
        )
    }

    private fun putLength(j: JSONObject, c: ClipLength) {
        j.put("clipMs", c.ms)
        c.frames?.let { j.put("clipFrames", it) }
    }

    /** ⚠ Clips already asked once this session ([withClipLengths]): a file that names no length is not opened again. */
    private val lengthAsked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * ⭐ [list] with the length of every clip kept before [Result.clipMs] existed, read from its file once and written into
     * its item. ⚠ Opens files: off the main thread, as [all] is.
     */
    fun withClipLengths(list: List<Result>): List<Result> = list.map { r ->
        if (r.videoPath == null || r.isObject || r.detailsUnread || r.clipMs != null || !lengthAsked.add(r.id)) return@map r
        val c = mp4(r.id).takeIf { it.isFile }?.let { runCatching { clipLength(it) }.getOrNull() } ?: return@map r
        runCatching {
            synchronized(KEEP_LOCK) {
                val f = meta(r.id)
                val j = JSONObject(f.readText())
                putLength(j, c)
                val tmp = File(dir, "${r.id}.json.tmp")
                tmp.writeText(j.toString())
                move(tmp, f)
            }
        }
        r.copy(clipMs = c.ms, clipFrames = c.frames)
    }

    /** ⚠ Through a stream that is closed here: an item's picture may be replaced under its reader ([replaceLook]). */
    private fun decode(f: File, o: BitmapFactory.Options): Bitmap? = f.inputStream().use { BitmapFactory.decodeStream(it, null, o) }

    /** ⚠ Decoded at [maxEdge] so a list of 1024² PNGs is not a list of 4 MB bitmaps. */
    fun thumbnail(id: String, maxEdge: Int = 384): Bitmap? {
        val f = png(id)
        if (!f.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(f, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        var sample = 1
        while (longest / sample > maxEdge) sample *= 2
        return decode(f, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /**
     * ⚠ The stored PNG's BYTES, for a gallery save.
     *
     * ⚠⚠ Not `full(id)` re-encoded: decoding a PNG to a bitmap and compressing
     * it again is two lossless passes for nothing, and it is the copy someone
     * keeps — handing MediaStore the file we already wrote is both faster and
     * exactly what they saw.
     */
    fun fullBytes(id: String): ByteArray? = png(id).takeIf { it.isFile }?.readBytes()

    /**
     * ⭐ The kept PNG as a FILE, for a caller that can stream it.
     *
     * ⚠⚠ [fullBytes] reads the whole picture into the heap, which is ~40 MB
     * for a 4096² upscale — the same defect as `ImageStore.png()`, in the
     * other direction. A save or a share only ever copies these bytes, so
     * nothing needs them in memory. [com.abrah.nightmare.ImageSaver.saveBitmap].
     */
    fun pngFile(id: String): File? = png(id).takeIf { it.isFile }

    /**
     * ⚠⚠ Decoded at [maxEdge], same shape as [thumbnail] — NOT the raw file
     * resolution. This is what the swipeable viewer shows, called inline from
     * composition ([HarnessViewModel.resultImage]), and an upscaled result can
     * reach 6144 px on its long edge: decoding that at native size is a
     * multi-hundred-ms main-thread stall per picture, which is exactly what
     * made the Results tab "very laggy" on a swipe. 2048 is comfortably above
     * a phone's screen, and [pngFile]/[fullBytes]
     * still hand out the untouched file for a save or a share, so nothing
     * downstream of THIS picture loses resolution. ⚠ Zoomed in it is not enough (GitHub #237): [whole].
     */
    fun full(id: String, maxEdge: Int = FULL_EDGE): Bitmap? {
        val f = png(id)
        if (!f.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(f, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        var sample = 1
        while (longest / sample > maxEdge) sample *= 2
        return decode(f, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /**
     * ⭐ GitHub #237: [id] at the size it was kept, up to [WHOLE_EDGE], for the one picture looked at closely; null when [full] shows
     * all of it already. [full] halves: 4096 came out as 2048 and 2816 as 1408. ⚠ Up to 67 MB, so never cached and never two at once.
     */
    fun whole(id: String): Bitmap? {
        val f = png(id)
        if (!f.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(f, bounds)
        if (maxOf(bounds.outWidth, bounds.outHeight) <= FULL_EDGE) return null
        return full(id, WHOLE_EDGE)
    }

    /** ⭐ The graph that made [id], ready to put back on the canvas. */
    fun flow(id: String): LoadedWorkflow? {
        val f = meta(id)
        if (!f.isFile) return null
        return try {
            val j = JSONObject(KeptDetails.open(f))
            val loaded = workflowFromJson(j.getString("flow"))
            // ⚠ A sweep's picture kept up to 1.6.493 has the sweep still armed in its flow: Run on it drew all of them again.
            val swept = !j.isNull("batchId") || j.optString("batchLabel").isNotEmpty()
            if (!swept) loaded else loaded.copy(workflow = loaded.workflow.copy(graph = com.abrah.nightmare.BatchParams.released(loaded.workflow.graph)))
        } catch (e: Exception) {
            null
        }
    }

    /**
     * ⭐⭐ Everything that made this picture, as label/value pairs.
     *
     * ⚠ Read out of the STORED FLOW rather than from extra columns. The graph is
     * already kept verbatim, so the params are in it — and answering "is that
     * straightforward, given we use nodes?" with a second copy of the same
     * facts would be two things to keep in step for no gain.
     *
     * ⚠ Node types are matched, not node ids: a graph can name its sampler
     * anything, and a user's own saved flow usually does.
     */
    fun details(id: String): List<Pair<String, String>> {
        val g = flow(id)?.workflow?.graph ?: return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        val sampler = g.nodes.firstOrNull { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }
        val ranOn = read(id)?.ranOn.orEmpty()
        val runner = sampler != null && com.abrah.nightmare.HexMossKnobs.marked(ranOn, sampler.id)
        fun told(p: Map<String, String>) = com.abrah.nightmare.GpuSteps.told(com.abrah.nightmare.HexMossKnobs.told(p, runner), sampler?.let { ranOn[it.id] })
        g.nodes.firstOrNull { it.type == "sd.clip_encode" }?.params?.let(::told)?.let { p ->
            p["prompt"]?.takeIf { it.isNotBlank() }?.let { out += "prompt" to it }
            p["negative"]?.takeIf { it.isNotBlank() && !(sampler != null && com.abrah.nightmare.NegativePrompt.neverReads(sampler)) }?.let { out += "negative" to it }
        }
        sampler?.params?.let(::told)?.let { p ->
            p["model"]?.let { out += "model" to it }
            val size = listOfNotNull(p["width"], p["height"]).joinToString("x")
            if (size.isNotBlank()) out += "size" to size
            p["steps"]?.let { out += "steps" to it }
            p["cfg"]?.let { out += "cfg" to it }
            p["scheduler"]?.let { out += "scheduler" to it }
            p["seed"]?.takeIf { it != "0" }?.let { out += "seed" to it }
            // ⚠ Only when a latent is wired: on txt2img it is not read, and
            // showing it would imply it did something.
            g.nodes.firstOrNull { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }
                ?.takeIf { it.inputs.containsKey("latent") }
                ?.let { p["denoise"]?.let { d -> out += "denoise" to d } }
        }
        // ⭐ …and the video recipe, which keeps its prompt on the sampler and
        // names no checkpoint at all. ⚠ Listed here rather than in a second
        // details function: a kept clip is a kept result like any other.
        g.nodes.firstOrNull { it.type == "nd.clip_encode" }?.params?.let { p ->
            p["prompt"]?.takeIf { it.isNotBlank() }?.let { out += "prompt" to it }
            out += "size" to if (p["upscale"].equals("false", true)) "512x320" else "1024x640"
            out += "frames" to "49"
            p["seed"]?.takeIf { it != "0" }?.let { out += "seed" to it }
        }
        out += "nodes" to g.nodes.size.toString()
        return out
    }

    fun delete(id: String) {
        png(id).delete()
        meta(id).delete()
        // ⚠ The clip too, or un-starring a video leaves the biggest half of it
        // on disk with nothing left pointing at it.
        mp4(id).delete()
        glb(id).delete()
        log(id).delete()
        for (f in listOf(nextPng(id), nextMeta(id))) f.delete()
    }

    /**
     * ⭐⭐ What a bin on the CANVAS deletes: the item only if its own file says autosave made it and nobody starred or kept it.
     * ⚠⚠ Never by the list on screen: that one is older than the file while a reading fails or waits, and a picture starred a moment
     * ago went with the node's. ⚠ Details that will not open are a no. True when it was deleted.
     */
    fun deleteAutosaved(id: String): Boolean = synchronized(KEEP_LOCK) {
        val j = try { JSONObject(KeptDetails.open(meta(id))) } catch (e: Exception) { return false }
        if (!j.optBoolean("auto", false) || j.optBoolean("favourite", false)) return false
        delete(id)
        true
    }

    /** Bytes on disk, for a line that tells the user what this is costing. */
    fun bytes(): Long =
        dir.listFiles().orEmpty().filter { it.isFile }.sumOf { it.length() }
}

/**
 * ⚠ Pure: the nodes that have another name in [after] than in [before], old name to new. Empty when it is not the same flow: as
 * many nodes, of the same kinds in the same order, wired the same. ⚠ Their settings are not compared: the Output's change with
 * every look.
 */
internal fun renamedSince(before: Graph, after: Graph): Map<String, String> {
    if (before.nodes.size != after.nodes.size) return emptyMap()
    val pairs = before.nodes.zip(after.nodes)
    val names = pairs.associate { (old, new) -> old.id to new.id }
    val same = pairs.all { (old, new) ->
        old.type == new.type && new.inputs == old.inputs.mapValues { (_, src) -> src.copy(node = names[src.node] ?: src.node) }
    }
    return if (same) names.filter { (old, new) -> old != new } else emptyMap()
}

/**
 * ⚠ Pure: what a picture keeps by node name ([Result.times], [Result.ranOn], [Result.fixedPrompts]) with the nodes in [names], old
 * name to new, under their new ones. A sampler's marks ([com.abrah.nightmare.HexMossKnobs.mark],
 * [com.abrah.nightmare.npu.WanParts.mark]) go with it.
 */
internal fun <V> Map<String, V>.underNames(names: Map<String, String>): Map<String, V> {
    val marks = listOf(com.abrah.nightmare.HexMossKnobs::mark, com.abrah.nightmare.npu.WanParts::mark, com.abrah.nightmare.FinishNow::mark,
        ::variationMark, ResultNotes::mark, ResultNotes::scoreMark, com.abrah.nightmare.detail.Detailer::leftMark)
        .flatMap { mark -> names.map { (old, new) -> mark(old) to mark(new) } }.toMap()
    return mapKeys { (k, _) -> names[k] ?: marks[k] ?: k }
}

/**
 * ⭐ Pure: the Info rows for where each of [samplers] (id to name) ran: "Ran on" for one, named when there are several. [label] and
 * [shown] are the person's language; what is stored stays English.
 */
internal fun ranOnRows(
    samplers: List<Pair<String, String>>, ranOn: Map<String, String>, label: String = "Ran on", shown: (String) -> String = { it },
): List<Pair<String, String>> =
    samplers.mapNotNull { (id, name) -> ranOn[id]?.let { (if (samplers.size > 1) "$label · $name" else label) to shown(it) } }
