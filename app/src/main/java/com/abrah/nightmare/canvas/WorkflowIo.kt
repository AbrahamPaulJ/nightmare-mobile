package com.abrah.nightmare.canvas

import com.abrah.nightmare.Graph
import com.abrah.nightmare.CropNode
import com.abrah.nightmare.HexAnima
import com.abrah.nightmare.MaskCropNode
import com.abrah.nightmare.MaskNode
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.PasteNode
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.Source
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Reading and writing a workflow.
 *
 * ⚠⚠ A saved graph records **which plugins it needs, and at what version**
 * (`docs/ARCHITECTURE.md` §6). Without that, opening a workflow on a device
 * missing a pack fails with "unknown type com.example.pack:Thing" — which tells
 * the user the name of something they have never heard of, rather than "install
 * com.example.pack 0.1.0". The node type string alone cannot say that, because
 * it carries no version.
 *
 * ⚠ Positions live here too, and they are the one thing that must NOT reach the
 * executor: a workflow file is layout plus graph, and the graph half is what
 * runs.
 */

/** A plugin a saved workflow depends on. */
data class Requirement(val pluginId: String, val version: String)

/**
 * Where the canvas was, and how it was held, when the workflow was saved.
 *
 * ⭐⭐ Saved because opening a graph onto empty space is opening it onto
 * nothing. The nodes were wherever the user left them -- a long way from the
 * origin, after an afternoon of panning -- so a load that kept the CURRENT view
 * showed a blank grid and left them to hunt for their own workflow. Asked for
 * from the phone, 2026-09-09.
 *
 * ⚠ The locks travel with it for the same reason: they are how the user had the
 * canvas set up to work on this graph, which is exactly what reopening it should
 * restore.
 *
 * ⚠⚠ NOT part of [Workflow]. `updateCanvas` triggers the autosave and the
 * preview resolve on `workflow` changing identity, so a viewport inside it would
 * fire both on every pointer event of a pan.
 */
data class SavedView(
    val offset: Pt,
    val scale: Float,
    val zoomLocked: Boolean = false,
    val panLocked: Boolean = false,
)

/** What came out of a file, and what it needs to run. */
data class LoadedWorkflow(
    val workflow: Workflow,
    val requires: List<Requirement>,
    /** ⚠ Null for a file written before views were saved. The caller frames it. */
    val view: SavedView? = null,
    /** ⭐ What opening it CHANGED (a deleted node type rebuilt away), to be said out loud. */
    val notes: List<String> = emptyList(),
)

open class WorkflowFormatError(message: String) : Exception(message)

/** ⭐ A JSON file of some other app: a ComfyUI workflow is the usual one. An import says so in the person's language. */
class NotAFlowError : WorkflowFormatError("not a workflow file: it has no \"format\"")

/** Bumped only when the shape changes incompatibly. ⭐ 2: the alpha's, with the format-1 migrations deleted. */
const val WORKFLOW_FORMAT = 2

/**
 * ⭐ Which of the app's defaults the untouched knobs of a file mean: a knob nobody moved is not in the file. An optional field, not a
 * format bump (an older app ignores it). Absent = up to 1.6.486, when MOSS-Image SFT started at 8 steps.
 */
private const val DEFAULTS = "defaults"
private const val DEFAULTS_NOW = 1

/** ⚠ Pure: MOSS-Image SFT's steps in a flow from before 1.6.487, written in where nobody had moved them: it keeps the 8 it was made with. */
internal fun keepingOldMossSteps(nodes: List<Node>): List<Node> = nodes.map { n ->
    if ((n.type == SdSampler.MOSS.name || n.type == SdSampler.MOSS_INPAINT.name) && "steps" !in n.params &&
        n.params["model"].let { it == HexAnima.MOSS_ID || it == HexAnima.MOSS_Q8_ID }
    ) n.copy(params = n.params + ("steps" to ModelCatalog.MOSS_SFT_OLD_STEPS.toString())) else n
}

/**
 * ⚠ [types] is needed for the `requires` list: a node's type string names its
 * plugin but not the version, and the version is the whole point of recording
 * the dependency.
 */
fun Workflow.toJson(types: Map<String, NodeType>, view: SavedView? = null): String {
    val nodes = JSONArray()
    for (n in graph.nodes) {
        val pos = positions[n.id] ?: Pt(0f, 0f)
        nodes.put(
            JSONObject()
                .put("id", n.id)
                .put("type", n.type)
                .put("params", JSONObject(n.params.toMap()))
                // ⚠ `"node"` or `"node:port"` — a flat string map, so a workflow
                // written before outputs were addressable still reads back.
                .put("inputs", JSONObject(n.inputs.mapValues { it.value.toString() }))
                .put("x", pos.x.toDouble())
                .put("y", pos.y.toDouble())
                // ⚠ Only when the user actually resized it, so a workflow does
                // not pin a default that a later release may want to change.
                .apply {
                    sizes[n.id]?.let { put("w", it.toDouble()) }
                    // ⚠ Beside "w" and for the same reason: a node the user
                    // sized is sized until they say otherwise, and a reopened
                    // flow that forgot it would silently shrink their prompts.
                    proseLines[n.id]?.let { put("lines", it) }
                }
        )
    }

    // ⚠ Derived from the nodes actually present, deduped. Recording every
    // loaded plugin would make a workflow demand packs it never used.
    val requires = JSONArray()
    graph.nodes
        .mapNotNull { types[it.type] }
        .mapNotNull { type ->
            // A plugin node's version is "<pluginId>@<version>" (Plugin.kt).
            type.version.substringBefore('@').takeIf { it != type.version }
                ?.let { it to type.version.substringAfter('@') }
        }
        .distinct()
        .sortedBy { it.first }
        .forEach { (id, version) ->
            requires.put(JSONObject().put("id", id).put("version", version))
        }

    return JSONObject()
        .put("format", WORKFLOW_FORMAT)
        .put(DEFAULTS, DEFAULTS_NOW)
        .put("nodes", nodes)
        .put("requires", requires)
        // ⚠⚠ An OPTIONAL field, and deliberately not a format bump. The format
        // number is refused when it does not match, so raising it would make
        // every workflow anyone has already saved fail to open -- to add a field
        // that an older file simply does not have.
        .apply {
            view?.let {
                put(
                    "view",
                    JSONObject()
                        .put("x", it.offset.x.toDouble())
                        .put("y", it.offset.y.toDouble())
                        .put("scale", it.scale.toDouble())
                        .put("zoomLock", it.zoomLocked)
                        .put("panLock", it.panLocked),
                )
            }
        }
        .toString(2)
}

fun workflowFromJson(json: String): LoadedWorkflow = try {
    parseWorkflow(json)
} catch (e: org.json.JSONException) {
    // ⚠ A truncated or hand-edited file throws from `getJSONObject` / `getDouble` deep inside; every caller
    // catches [WorkflowFormatError] and says "this file is not a workflow", so a raw JSONException was a crash.
    throw WorkflowFormatError("not a workflow file: ${e.message}")
}

/**
 * ⭐ An id names files (`<id>.png` in a run's outputs, the API's uploads), so one from a shared or API-sent
 * flow must not be able to walk out of the folder it lands in. ⚠ [CanvasState.renameNode] refuses such a
 * name; one already in a file is renamed on load ([safeNodeIds]), never refused.
 */
internal fun badNodeId(id: String): Boolean =
    id == "." || id == ".." || id.any { it == '/' || it == '\\' || it.isISOControl() }

/**
 * ⭐ A new id for every id in [ids] that [badNodeId] refuses: '/', '\\' and control characters become '-', a
 * bare "." or ".." becomes "node", and a name another node already has gets `_2`, `_3` as [Graph.freeId] does.
 * ⚠⚠ Renamed, not refused: a rename in the inspector once let "sky/sea" through, and refusing the file then
 * lost the autosave, the saved flow and every result's Reopen. The wires are rewritten with it, so the graph
 * is the same graph under a name that names no path, and the new name on the node says what changed.
 */
internal fun safeNodeIds(ids: Collection<String>): Map<String, String> {
    val taken = ids.filterNot(::badNodeId).toMutableSet()
    val out = LinkedHashMap<String, String>()
    for (id in ids) {
        if (!badNodeId(id) || id in out) continue
        val base = if (id == "." || id == "..") "node"
            else id.map { if (it == '/' || it == '\\' || it.isISOControl()) '-' else it }.joinToString("")
        var name = base
        var n = 2
        while (name in taken) name = "${base}_${n++}"
        taken += name
        out[id] = name
    }
    return out
}

private fun parseWorkflow(json: String): LoadedWorkflow {
    val root = try {
        JSONObject(json)
    } catch (e: Exception) {
        throw WorkflowFormatError("not a workflow file: ${e.message}")
    }
    // ⚠ Its own answer: it was counted as format -1, "workflow format -1; this app reads 2".
    if (!root.has("format")) throw NotAFlowError()
    val format = root.optInt("format", -1)
    // ⚠ Refused by number rather than adapted to. A file from a newer app may
    // mean something different by the same field names, and guessing produces a
    // graph that looks right and runs wrong.
    // ⭐⭐ Format 1 is checked node by node below ([formatOneNeedsMigration]), never migrated.
    if (format != WORKFLOW_FORMAT && format != 1) {
        throw WorkflowFormatError(
            "workflow format $format; this app reads $WORKFLOW_FORMAT"
        )
    }

    val nodesJson = root.optJSONArray("nodes")
        ?: throw WorkflowFormatError("workflow has no \"nodes\"")
    val nodes = mutableListOf<Node>()
    val sizes = mutableMapOf<String, Float>()
    val proseLines = mutableMapOf<String, Int>()
    val positions = mutableMapOf<String, Pt>()
    var duplicates = 0
    val renamed = safeNodeIds((0 until nodesJson.length()).map { nodesJson.getJSONObject(it).optString("id") })
    for (i in 0 until nodesJson.length()) {
        val o = nodesJson.getJSONObject(i)
        val raw = o.optString("id").ifEmpty { throw WorkflowFormatError("node $i has no id") }
        val id = renamed[raw] ?: raw
        // ⚠ Two nodes under one id drew stacked and shared one position: the second silently won every map.
        // ⚠⚠ The later copy is DROPPED with a note, never the whole file refused: refusing would fail the
        // autosave's restore and lose the canvas of anyone whose flow already carries one.
        if (positions.containsKey(id)) { duplicates++; continue }
        val type = o.optString("type").ifEmpty {
            throw WorkflowFormatError("node \"$id\" has no type")
        }
        // ⚠⚠ A node whose type this app does not know is KEPT, not dropped.
        // Dropping it would silently delete the user's work and leave a graph
        // that looks complete; keeping it means the executor refuses by name and
        // the missing plugin can be installed.
        nodes += Node(
            id = id,
            type = type,
            params = o.optJSONObject("params").toStringMap(),
            inputs = o.optJSONObject("inputs").toStringMap().mapValues {
                Source.parse(it.value).let { src -> renamed[src.node]?.let { to -> src.copy(node = to) } ?: src }
            },
        )
        positions[id] = Pt(
            o.optDouble("x", 0.0).toFloat(),
            o.optDouble("y", 0.0).toFloat(),
        )
        // ⚠ Clamped as [Workflow.resized] and [Workflow.proseResized] clamp: a hand-edited 0 or 1e9 is a node
        // nobody can see or grab.
        if (o.has("w")) sizes[id] = o.getDouble("w").toFloat().coerceIn(Sizes.NODE_WIDTH, Sizes.NODE_MAX_WIDTH)
        // ⚠ Absent in every flow written before this existed, which is correct:
        // `proseLinesOf` falls back to the default.
        if (o.has("lines")) proseLines[id] = o.getInt("lines").coerceIn(1, Sizes.PROSE_MAX_LINES)
    }

    // ⭐ No migrations (`docs/ALPHA.md` §1, the user 2026-11-29): a format-2 file names only today's node types.
    // ⚠⚠ A format-1 file opens when it is already in today's shape, as every flow and result saved by a recent
    // version is (the format number was all that differed). 1.6.346-352 refused them all, and a tester's 998
    // results lost Reopen, Info, Use and Regenerate (2026-11-29). Only one that needed a deleted migration is refused.
    if (format == 1) formatOneNeedsMigration(nodes)?.let { why ->
        throw WorkflowFormatError("this flow was made by an older version of Nightmare, which this one no longer opens ($why): build it again")
    }
    val notes = mutableListOf<String>()
    if (duplicates > 0) notes += "removed " + (if (duplicates == 1) "a node" else "$duplicates nodes") +
        " that repeated another node's name"
    val told = if (root.optInt(DEFAULTS, 0) < DEFAULTS_NOW) keepingOldMossSteps(nodes) else nodes
    val migrated = droppingDanglingInputs(told to positions, notes)

    val requiresJson = root.optJSONArray("requires")
    val requires = (0 until (requiresJson?.length() ?: 0)).map {
        val o = requiresJson!!.getJSONObject(it)
        Requirement(o.getString("id"), o.optString("version"))
    }

    // ⚠ A scale of 0 would make the canvas un-navigable and un-recoverable, and
    // it is what a hand-edited or truncated file produces. Clamped to the same
    // range a pinch can reach.
    val view = root.optJSONObject("view")?.let { v ->
        SavedView(
            offset = Pt(v.optDouble("x", 0.0).toFloat(), v.optDouble("y", 0.0).toFloat()),
            scale = v.optDouble("scale", 1.0).toFloat().coerceIn(CANVAS_MIN_ZOOM, CANVAS_MAX_ZOOM),
            zoomLocked = v.optBoolean("zoomLock", false),
            panLocked = v.optBoolean("panLock", false),
        )
    }
    return LoadedWorkflow(
        Workflow(Graph(migrated.first), migrated.second, sizes, proseLines), requires, view, notes,
    )
}

/** ⭐ Node types this app no longer has, and the model each one ran: a flow that names one opens, and says so ([removedModel]). */
internal val REMOVED_TYPES = mapOf("iris.sample" to "Iris 3B Turbo")

/** ⚠ Pure: the model a flow was made with that is no longer in the app, or null. */
internal fun removedModel(nodes: List<Node>): String? = nodes.firstNotNullOfOrNull { REMOVED_TYPES[it.type] }

/**
 * ⚠ Pure: a format-1 graph that the deleted migrations (1.6.346, `docs/ALPHA.md` §1) would have changed: a built-in
 * type that is gone (a plugin's `pack:Type` is always kept), or one of the shapes they rewrote on a type that stays:
 * the output node's `image`/`video` port (now `media`), an inpaint sampler's `mask` wire, the Wan node's `shape`/`size`
 * (now `width`/`height`) or a bare wire from it, and the video sampler's prompt as a param.
 */
internal fun formatOneNeedsMigration(nodes: List<Node>): String? {
    val wan = com.abrah.nightmare.npu.WanVideoNode.name
    val wanIds = nodes.filter { it.type == wan }.map { it.id }.toSet()
    return nodes.firstNotNullOfOrNull { n ->
        when {
            ':' !in n.type && n.type !in com.abrah.nightmare.NODE_TYPES && n.type !in REMOVED_TYPES -> "a removed node, ${n.type}"
            n.type == com.abrah.nightmare.MediaOutputNode.name && ("image" in n.inputs || "video" in n.inputs) -> "an old output node"
            n.type in com.abrah.nightmare.INPAINT_TYPES && "mask" in n.inputs -> "an old inpaint mask wire"
            n.type == wan && "width" !in n.params && ("size" in n.params || "shape" in n.params) -> "an old video size"
            n.type == "nd.sample" && "prompt" in n.params && "prompt" !in n.inputs -> "an old video prompt"
            n.inputs.values.any { it.node in wanIds && it.port == null } -> "an old video wire"
            else -> null
        }
    }
}

/**
 * ⭐ A wire from a node the file does not have is DROPPED, with a note. ⚠ Kept, it was invisible (`wires()`
 * draws only wires with both ends) and the graph could never run, with nothing on screen saying why.
 */
private fun droppingDanglingInputs(
    input: Pair<List<Node>, Map<String, Pt>>,
    notes: MutableList<String>,
): Pair<List<Node>, Map<String, Pt>> {
    val ids = input.first.map { it.id }.toSet()
    var dropped = 0
    val nodes = input.first.map { n ->
        val kept = n.inputs.filterValues { it.node in ids }
        dropped += n.inputs.size - kept.size
        if (kept.size == n.inputs.size) n else n.copy(inputs = kept)
    }
    if (dropped == 0) return input
    notes += "removed " + (if (dropped == 1) "a wire" else "$dropped wires") + " from a node the file does not have"
    return nodes to input.second
}

/**
 * What a loaded workflow needs and this app does not have, in words a user can
 * act on.
 *
 * ⚠ A version MISMATCH is reported, not tolerated. A plugin's version is part of
 * its nodes' cache keys and may change what a node produces, so silently running
 * against a different one is how a workflow quietly stops meaning what it did.
 */
fun missingRequirements(
    requires: List<Requirement>,
    types: Map<String, NodeType>,
): List<String> {
    val present = types.values
        .mapNotNull { t ->
            t.version.substringBefore('@').takeIf { it != t.version }
                ?.let { it to t.version.substringAfter('@') }
        }
        .toMap()
    return requires.mapNotNull { req ->
        val have = present[req.pluginId]
        when {
            have == null -> "${req.pluginId} ${req.version} is not installed"
            have != req.version ->
                "${req.pluginId} is ${have}, the workflow wants ${req.version}"
            else -> null
        }
    }
}

private fun JSONObject?.toStringMap(): Map<String, String> {
    if (this == null) return emptyMap()
    val out = LinkedHashMap<String, String>()
    for (k in keys()) out[k] = getString(k)
    return out
}

/**
 * ⭐ Saves of ONE file, in the order of what they hold: one after another, and an older one never over a newer.
 *
 * ⚠ A save that is being written cannot be called off. A slow one ended after the newer one and put the older canvas back over it: with
 * the app closed then, the last change was gone.
 */
internal class SaveOrder {
    private val taken = java.util.concurrent.atomic.AtomicLong()
    private var landed = 0L

    /** ⚠ Taken together with what is to be saved, not when the writing starts. */
    fun ticket(): Long = taken.incrementAndGet()

    /** ⚠ A save that fails is not counted: an older one is better than none. */
    @Synchronized
    fun write(ticket: Long, save: () -> Unit) {
        if (ticket < landed) return
        save()
        landed = ticket
    }
}

/**
 * Where workflows live.
 *
 * ⚠ `filesDir`, not external storage: a workflow is app data, and external
 * storage is where things the user hands us go (models, plugin packs). Mixing
 * them would make "clear the plugin directory" delete someone's graphs.
 */
class WorkflowStore(private val dir: File) {

    /** ⚠ The canvas autosave, not a user save. Same string the view model uses. */
    private val CURRENT = "current"

    fun file(name: String) = File(dir, "$name.json")

    fun save(
        name: String,
        workflow: Workflow,
        types: Map<String, NodeType>,
        view: SavedView? = null,
    ) {
        dir.mkdirs()
        // ⚠ Written to a temp file and renamed. A process death midway through
        // a direct write leaves a truncated file that fails to parse, and the
        // user's graph is gone -- for a saving mechanism that is the one
        // failure that must not happen.
        // ⚠⚠ Unique per write. A fixed `$name.json.tmp` is shared state: two
        // saves of the same workflow at once deleted and renamed it out from
        // under each other, which is how a crop drag turned into a crash. The
        // caller conflates saves now, but a temp file named after its content's
        // destination is a trap regardless of who calls it.
        val tmp = File(dir, "$name.json.${Thread.currentThread().id}.${System.nanoTime()}.tmp")
        try {
            tmp.writeText(workflow.toJson(types, view))
            // ⚠⚠ ONE atomic replace, no `dest.delete()` first: that left a window in which the autosave did not
            // exist at all, and a process death inside it lost the canvas the temp file was there to protect.
            // ⚠ A replace that is refused is tried again, then the save FAILS and the old file stays whole. It fell back to a
            // copy over it, which is a delete and a write: the same window (Windows refuses while anybody reads the file).
            for (wait in REPLACE_WAITS_MS) {
                try {
                    return replace(tmp, file(name))
                } catch (e: java.io.IOException) {
                    Thread.sleep(wait)
                }
            }
            replace(tmp, file(name))
        } finally {
            tmp.delete()
        }
    }

    /** ⚠ A var for a test only: a replace the disk refuses. */
    internal var replace: (File, File) -> Unit = { from, to ->
        java.nio.file.Files.move(
            from.toPath(), to.toPath(),
            java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
        )
    }

    /**
     * The user's saved workflows, newest first.
     *
     * ⚠ `CURRENT` is excluded: it is the autosave of whatever is on the canvas
     * right now, not something the user chose to keep, and listing it would
     * offer people their own scratch state as a saved graph.
     */
    fun saved(): List<SavedWorkflow> =
        (dir.listFiles().orEmpty())
            .filter { it.isFile && it.name.endsWith(".json") }
            .map { it.name.removeSuffix(".json") to it }
            .filter { (name, _) -> name != CURRENT }
            .sortedByDescending { (_, f) -> f.lastModified() }
            .map { (name, f) -> SavedWorkflow(name, f.lastModified()) }

    /** ⚠ Returns false rather than throwing: a missing file is already the goal. */
    fun delete(name: String): Boolean = file(name).delete()

    /**
     * Rename a saved workflow. Returns why not, or null on success.
     *
     * ⚠⚠ It REFUSES to overwrite an existing name rather than silently
     * replacing it. A rename that lands on a name already in use destroys the
     * other graph, and the two are indistinguishable in a list afterwards.
     *
     * ⚠ [validName] first, for the same reason `save` needs it: the new name
     * is a FILE, and one carrying `/` or `..` writes outside this directory.
     */
    fun rename(from: String, to: String): String? {
        val target = to.trim()
        renameError(from, target)?.let { return it }
        if (target == from) return null
        val src = file(from)
        if (!src.isFile) return "\"$from\" is gone"
        return if (src.renameTo(file(target))) null else "could not rename \"$from\""
    }

    /** ⭐ Why [from] cannot be called [to], or null: [rename]'s own rule, asked by its dialog while the name is typed. */
    fun renameError(from: String, to: String): String? =
        validName(to) ?: if (to.trim() == from) null else taken(to)

    /**
     * ⭐ Why [name] is not free, or null: a saved flow has it. ⚠ One rule for Rename and Save, the file's own answer: names
     * that differ only in case are two flows wherever they are two files, as they are in the app's folder on a phone.
     */
    fun taken(name: String): String? = name.trim().let { if (file(it).exists()) "\"$it\" already exists" else null }

    /**
     * ⚠ Rejects anything that is not a plain name. A saved workflow is a
     * FILE, and a name carrying `/` or `..` writes outside the directory --
     * the user types this string.
     */
    fun validName(name: String): String? {
        val n = name.trim()
        return when {
            n.isEmpty() -> "give it a name"
            n == CURRENT -> "\"$CURRENT\" is reserved for the canvas autosave"
            // ⭐ Letters and digits of ANY script (a tester's ask, Saved #7154: Chinese and Russian names); still no
            // `/`, `.` or anything else a path is made of.
            !n.matches(Regex("""[\p{L}\p{N} _-]{1,40}""")) ->
                "letters, digits, spaces, - and _ only"
            else -> null
        }
    }

    /** Null when there is nothing saved; throws [WorkflowFormatError] on a bad file. */
    fun load(name: String): LoadedWorkflow? {
        val f = file(name)
        if (!f.isFile) return null
        return workflowFromJson(f.readText())
    }

    /** ⚠ The bytes a file that holds nothing is made of: zero, tab, line feed, carriage return, space ([keepUnreadable]). */
    private val NOTHING = byteArrayOf(0, 9, 10, 13, 32)

    /** ⭐ Where [keepUnreadable] puts [name]'s copy. ⚠ Not `.json` at its end, which is what [saved] lists a flow by. */
    private fun unreadableCopy(name: String) = File(dir, "$name.json.unreadable")

    /**
     * ⭐ Review four, the owner's call (2026-12-24): [name]'s file, when it will not read ([load] threw), copied ONCE
     * beside it. The canvas autosave is the case: the view model leaves a file it cannot restore alone, and then the
     * first edit of the starter flow is saved over it, so whatever it held (most of a flow, when it was cut short; all
     * of one, when a newer version wrote it) was gone for good. Returns the copy when this call made it.
     *
     * ⚠ Once: a copy that is there stays, whatever the file holds now. A later unreadable file may be the emptier of the
     * two (a save cut short by a full disk), and it would replace the copy that holds a flow; and the same file met
     * again at the next start is not written a second time.
     * ⚠ An empty file is not kept, nor one of nothing but zero bytes and blanks, which is what a save cut off by a power
     * loss can leave: it holds nothing, and it would be the one copy.
     * ⚠ Written beside and moved, as [save] does: a copy cut short under its final name would count as the one copy.
     * ⚠ Never a flow: [saved] lists `.json` at the END of a name, and [validName] refuses a name with a dot in it, so
     * no list, open, rename or delete reaches it. `PickedFiles.sweep` does read it (any name with `.json` in it), as
     * text: the pictures it names stay beside it.
     */
    fun keepUnreadable(name: String): File? {
        val src = file(name)
        val copy = unreadableCopy(name)
        if (!src.isFile || copy.exists()) return null
        // ⚠ Read once: what is judged here is what is written below.
        val held = src.readBytes()
        if (held.all { it in NOTHING }) return null
        val tmp = File(dir, "${copy.name}.${System.nanoTime()}.tmp")
        try {
            tmp.writeBytes(held)
            java.nio.file.Files.move(tmp.toPath(), copy.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
        return copy
    }
}

/** ⚠ Short: a save can run as the app goes to the background. */
private val REPLACE_WAITS_MS = longArrayOf(10, 20, 40, 80)

/** One of the user's saved graphs, for the Workflows list. */
data class SavedWorkflow(val name: String, val savedAt: Long)
