package com.abrah.nightmare.api

import com.abrah.nightmare.Graph
import com.abrah.nightmare.IMAGE_SAMPLER_TYPES
import com.abrah.nightmare.INPAINT_TYPES
import com.abrah.nightmare.LoadImageNode
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.PromptNode
import com.abrah.nightmare.Res
import com.abrah.nightmare.SAMPLER_TYPES
import com.abrah.nightmare.WAN_TYPES
import com.abrah.nightmare.Widget
import com.abrah.nightmare.modelRecipeRetarget
import com.abrah.nightmare.npu.WanVideoNode
import com.abrah.nightmare.retargetedGraph
import com.abrah.nightmare.canvas.CropRect
import org.json.JSONObject

/** A refusal with its HTTP status — said to the caller as `{"error": message}`. */
class ApiError(val code: Int, message: String) : Exception(message)

/**
 * ⭐⭐ What `POST /run` asks for (`docs/AGENT-API.md` §3). Exactly one of [flow] (a recipe id,
 * `saved:<name>`, or `current` — the canvas autosave) and [graph] (a workflow JSON as the app
 * saves it).
 *
 * The overrides, applied in this order by [applyOverrides]:
 * 1. [model] — every sampler pointed at it, retyped across families, its steps / cfg /
 *    scheduler written (what picking it in Models does);
 * 2. [prompt] / [negative] — every prompt node;
 * 3. [knobs] — `seed`, `steps`, `cfg`, `denoise`, `scheduler`, `width`, `height`, `aspect`,
 *    `loras`: every picture sampler that has the widget, or in a flow without one the
 *    video node; on a DiT model `aspect` sets the size ([shapedSizes]);
 * 4. [params] — per node id, any widget of that node's type;
 * 5. [images] — per `core.image` node id, a base64 picture;
 * 6. [videos] — per `core.video` node id, a base64 clip (Motion transfer's driving video).
 *
 * ⚠⚠ Every name is checked against the node schema before anything runs: an unknown node,
 * a widget the node does not have, a value off a chip list or out of range is a 400 that
 * names it — never a render that quietly ignored half the request (an agent cannot see that).
 */
data class RunRequest(
    val flow: String? = null,
    val graph: String? = null,
    val model: String? = null,
    val prompt: String? = null,
    val negative: String? = null,
    val knobs: Map<String, String> = emptyMap(),
    val params: Map<String, Map<String, String>> = emptyMap(),
    val images: Map<String, String> = emptyMap(),
    val videos: Map<String, String> = emptyMap(),
    /** Server-sent events while it runs; otherwise one JSON answer at the end. */
    val stream: Boolean = false,
) {
    companion object {
        /** ⭐ The knobs [applyOverrides] sends to every sampler that has them. */
        val KNOBS = listOf("seed", "subseed", "subseed_strength", "steps", "cfg", "denoise", "scheduler", "width", "height", "aspect", "loras")

        fun parse(text: String): RunRequest {
            val o = try {
                JSONObject(text.ifBlank { "{}" })
            } catch (e: Exception) {
                throw ApiError(400, "the body is not JSON: ${e.message}")
            }
            fun str(k: String): String? = if (o.has(k) && !o.isNull(k)) o.get(k).toString() else null
            val flow = str("flow")
            val graph = o.optJSONObject("graph")?.toString()
            if ((flow == null) == (graph == null)) throw ApiError(400, "give exactly one of \"flow\" and \"graph\"")
            val unknown = o.keys().asSequence().toSet() -
                (KNOBS + listOf("flow", "graph", "model", "prompt", "negative", "params", "images", "videos", "stream"))
            if (unknown.isNotEmpty()) throw ApiError(400, "unknown field(s): ${unknown.sorted().joinToString()}")
            fun obj(k: String): Map<String, String> {
                val v = o.optJSONObject(k) ?: return emptyMap()
                return v.keys().asSequence().associateWith { v.get(it).toString() }
            }
            val params = o.optJSONObject("params")?.let { p ->
                p.keys().asSequence().associateWith { id ->
                    val inner = p.optJSONObject(id) ?: throw ApiError(400, "params.$id must be an object: {node id: {setting: value}}")
                    inner.keys().asSequence().associateWith { inner.get(it).toString() }
                }
            }.orEmpty()
            return RunRequest(
                flow = flow,
                graph = graph,
                model = str("model"),
                prompt = str("prompt"),
                negative = str("negative"),
                knobs = KNOBS.mapNotNull { k -> str(k)?.let { k to it } }.toMap(),
                params = params,
                images = obj("images"),
                videos = obj("videos"),
                stream = o.optBoolean("stream", false),
            )
        }
    }
}

/**
 * ⭐⭐ [graph] with [req]'s overrides applied — see [RunRequest]. [spec] is [RunRequest.model]
 * resolved (null = unchanged). [picture] stores one decoded base64 picture (or clip) for a
 * `core.image` (`core.video`) node and returns the path its `uri` becomes. Pure apart from [picture]; throws [ApiError].
 */
fun applyOverrides(
    graph: Graph,
    types: Map<String, NodeType>,
    req: RunRequest,
    spec: ModelSpec?,
    picture: (nodeId: String, base64: String) -> String,
): Graph {
    var g = graph
    if (spec != null) {
        g = retargetedGraph(g, types, spec)
        g = modelRecipeRetarget(g, types, spec).entries.fold(g) { acc, (id, p) -> acc.withParams(id, p) }
    }
    val prompts = g.nodes.filter { it.type == PromptNode.name }
    if ((req.prompt != null || req.negative != null) && prompts.isEmpty()) {
        throw ApiError(400, "this flow has no prompt node")
    }
    // ⚠ One of the app's own flows comes with the negative of the model selected in the app: with another model it is that model's own.
    // A saved flow keeps the one it was saved with.
    val own = req.graph == null && req.flow != "current" && req.flow?.startsWith("saved:") == false
    val negative = req.negative ?: spec?.starterNegative?.takeIf { own }
    for (n in prompts) {
        req.prompt?.let { g = g.withParam(n.id, "prompt", it) }
        negative?.let { g = g.withParam(n.id, "negative", it) }
    }
    val nobody = mutableListOf<String>()
    for ((k, v) in req.knobs) {
        val among = shortcutTypes(g)
        val takers = g.nodes.filter { n -> n.type in among && types[n.type]?.widgets?.any { it.name == k } == true }
        val sizes = if (k == "aspect") shapedSizes(g, types, req, v) else emptyMap()
        if (takers.isEmpty() && sizes.isEmpty()) {
            nobody += k
            continue
        }
        if (k == com.abrah.nightmare.SdSampler.LORAS && v.isNotBlank()) takers.firstOrNull { WanVideoNode.lorasUnread(it) }?.let {
            throw ApiError(400, "node \"${it.id}\": this video model takes no LoRA on this phone")
        }
        for ((id, size) in sizes) g = g.withParams(id, mapOf("width" to size.width.toString(), "height" to size.height.toString()))
        for (n in takers) g = g.withParam(n.id, k, checked(types.getValue(n.type), n.id, k, v))
    }
    if (nobody.isNotEmpty()) throw ApiError(400, nobodyTakes(g, types, nobody))
    if ("width" in req.knobs || "height" in req.knobs) videoSizeRefusal(g)?.let { throw ApiError(400, it) }
    for ((id, p) in req.params) {
        val n = g.byId[id] ?: throw ApiError(400, "params: no node \"$id\" in this flow")
        val t = types[n.type] ?: throw ApiError(400, "params: node \"$id\" has an unknown type ${n.type}")
        val unknown = p.keys.filter { k -> t.widgets.none { it.name == k } }
        if (unknown.isNotEmpty()) throw ApiError(400, "node \"$id\" (${t.name}) has no ${quotedAll(unknown)}. It has ${t.widgets.joinToString { it.name }}")
        val set = p.mapValues { (k, v) -> checked(t, id, k, v) }
        g = g.withParams(id, if (n.type == MediaOutputNode.name) coloursOn(g, n, types, set) else set)
    }
    for ((id, b64) in req.images) {
        val n = g.byId[id] ?: throw ApiError(400, "images: no node \"$id\" in this flow")
        if (n.type != LoadImageNode.name) throw ApiError(400, "images: \"$id\" is a ${n.type}, not an image node")
        g = g.withParam(id, "uri", picture(id, b64))
        // ⚠ The stored flow's drawing was made on ITS picture ([Graph.withNewPicture]), and was painted over the new one.
        if (LoadImageNode.DRAWING !in req.params[id].orEmpty() && !n.params[LoadImageNode.DRAWING].isNullOrEmpty()) g = g.withParam(id, LoadImageNode.DRAWING, "")
    }
    for ((id, b64) in req.videos) {
        val n = g.byId[id] ?: throw ApiError(400, "videos: no node \"$id\" in this flow")
        if (n.type != com.abrah.nightmare.npu.LoadVideoNode.name) {
            throw ApiError(400, "videos: \"$id\" is a ${n.type}, not a video node")
        }
        g = g.withParam(id, "uri", picture(id, b64))
    }
    return g
}

/**
 * ⭐ [set] on the Output node [n], with "Adjust colours" on when it changes one of the four colours, as the node's own card does
 * ([MediaOutputNode.withColourSwitch]). ⚠ Not when the request sets the switch itself, nor on a clip, whose colours nothing changes.
 */
private fun coloursOn(g: Graph, n: Node, types: Map<String, NodeType>, set: Map<String, String>): Map<String, String> {
    if (MediaOutputNode.ADJUST in set || MediaOutputNode.takesVideo(g, n, types)) return set
    // ⚠ As numbers: "0.0" for a slider at its default "0" moves nothing.
    val moved = set.filter { (k, v) ->
        val had = n.params[k] ?: MediaOutputNode.widgets.first { it.name == k }.default
        v != had && (v.toDoubleOrNull() == null || v.toDoubleOrNull() != had?.toDoubleOrNull())
    }
    return set + MediaOutputNode.withColourSwitch(moved)
}

/**
 * ⭐ The types of node a shortcut ("seed", "steps") is written on in [g]. The video nodes only in a flow with NO picture sampler: in one with
 * both, a setting the picture sampler lacks never lands on the clip's node ("loras" beside an SD 1.5 one did).
 */
internal fun shortcutTypes(g: Graph): Set<String> = if (g.nodes.any { it.type in IMAGE_SAMPLER_TYPES }) IMAGE_SAMPLER_TYPES else SAMPLER_TYPES

/**
 * ⭐ The refusal of the shortcuts [ks] no sampler here takes: all of them in one, and what to send in their place. ⚠ One at a time, a model
 * took one out and sent the rest again, a reply for each; told only "no", it sent the same again.
 */
internal fun nobodyTakes(g: Graph, types: Map<String, NodeType>, ks: List<String>): String {
    fun has(name: String, among: Set<String>? = null) =
        g.nodes.firstOrNull { n -> (among == null || n.type in among) && types[n.type]?.widgets?.any { it.name == name } == true }
    val bySize = "aspect" in ks && has("width", SAMPLER_TYPES) != null
    val homes = ks.filter { it != "aspect" }.mapNotNull { k -> has(k)?.let { it.id to k } }.groupBy({ it.first }, { it.second })
    val nowhere = ks.filter { k -> if (k == "aspect") !bySize else homes.values.none { k in it } }
    return listOfNotNull(
        "no sampler in this flow takes ${quotedAll(ks)}",
        nowhere.takeIf { it.isNotEmpty() }?.let {
            if (ks.size == 1) "Nothing in this flow has it: leave ${quotedAll(it)} out"
            else "Nothing in this flow has ${quotedAll(it)}: leave ${if (it.size == 1) "it" else "them"} out"
        },
        "Send \"width\" and \"height\"".takeIf { bySize }?.plus(if (ks.size > 1) " in place of \"aspect\"" else ""),
        homes.takeIf { it.isNotEmpty() }?.entries?.joinToString(", ", "Send \"params\": {", "}") { (id, all) ->
            "\"$id\": {${all.joinToString(", ") { "\"$it\": …" }}}"
        },
    ).joinToString(". ")
}

private fun quotedAll(names: Collection<String>) = names.joinToString(", ") { "\"$it\"" }

/**
 * ⭐ Settings sent in `params` without their node ({"brightness": -0.5}, {"generate.width": 1216}): what to send instead, with the node of
 * [g] that has each, or null when every entry names a node. ⚠ Not written for the caller: two nodes can have the same setting.
 */
internal fun paramsWithoutNode(g: Graph, types: Map<String, NodeType>, params: JSONObject): String? {
    val loose = params.keys().asSequence().filter { params.optJSONObject(it) == null }.toList()
    if (loose.isEmpty()) return null
    val send = LinkedHashMap<String, JSONObject>()
    val notes = mutableListOf<String>()
    for (key in loose) {
        fun having(name: String) = g.nodes.filter { n -> types[n.type]?.widgets?.any { it.name == name } == true }
        val dotted = key.substringBefore('.').takeIf { '.' in key && it in g.byId }
        val name = if (dotted != null) key.substringAfter('.') else key
        val at = having(name).filter { dotted == null || it.id == dotted }
        when {
            key in g.byId -> notes += "\"$key\" is a node: give it an object of its settings"
            at.isEmpty() -> notes += "nothing in this flow has \"$name\": leave it out"
            at.size > 1 -> notes += "\"$name\" is on ${at.joinToString(" and ") { "\"${it.id}\"" }}: name the one you mean"
            else -> send.getOrPut(at.single().id) { JSONObject() }.put(name, params.get(key))
        }
    }
    val example = send.takeIf { it.isNotEmpty() }?.let { "Send \"params\": ${JSONObject(it as Map<*, *>)}" }
    return "\"params\" needs the node's id before its settings. " + (listOfNotNull(example) + notes).joinToString(". ")
}

/** ⭐ A clip larger than its model renders, said at the call: each side passes its own range, and only the run refused the pair. */
private fun videoSizeRefusal(g: Graph): String? {
    if (g.nodes.any { it.type in IMAGE_SAMPLER_TYPES }) return null
    for (n in g.nodes) if (n.type in WAN_TYPES) {
        val prof = WanVideoNode.profileOf(n.type, WanVideoNode.deviceArch())
        val (w, h) = WanVideoNode.sizeOf(n.params, prof)
        if (w.toLong() * h > prof.maxArea) return "node \"${n.id}\": ${w}x$h is too large. Its limit is ${WanVideoNode.areaName(prof.maxArea.toLong())} worth of pixels"
    }
    return null
}

/**
 * ⭐ [aspect] as a size, per picture sampler of a family that chooses its size (every DiT: Anima, MOSS, FLUX.2): the Shape row's own
 * arithmetic ([ModelCatalog.ditFit]), at about the area the node renders. Empty when the flow has none.
 * ⚠ All or nothing: refused when another picture sampler can take no shape (SD 1.5), when the size in the same request is not of this
 * shape (within 4%), when no size near the node's is, and beside an outpaint frame, whose own shape [frameShaped] renders.
 */
private fun shapedSizes(g: Graph, types: Map<String, NodeType>, req: RunRequest, aspect: String): Map<String, Res> {
    val without = g.nodes.filter { n -> n.type in IMAGE_SAMPLER_TYPES && types[n.type]?.widgets?.any { it.name == "aspect" } != true }
    val nodes = without.mapNotNull { n ->
        val model = n.params["model"] ?: types[n.type]?.widgets?.firstOrNull { it.name == "model" }?.default
        ModelCatalog.byId(model.orEmpty())?.takeIf { it.isDit }?.let { n to it }
    }
    if (nodes.isEmpty()) return emptyMap()
    fun refuse(why: String): Nothing = throw ApiError(400, "\"aspect\" $aspect: $why. Send \"width\" and \"height\"")
    without.firstOrNull { n -> nodes.none { it.first.id == n.id } }?.let { refuse("node \"${it.id}\" does not take one") }
    nodes.firstOrNull { (n, _) -> n.type in INPAINT_TYPES && req.params[n.id].orEmpty().keys.any { it in FRAME_KEYS } }
        ?.let { refuse("the frame set on \"${it.first.id}\" has a shape of its own") }
    val ratio = ModelCatalog.ratioValue(aspect) ?: refuse("not a shape such as 3:4 or 16:9")
    fun off(w: Double, h: Double) = kotlin.math.abs(kotlin.math.ln(w / h / ratio)) > 0.04
    val sent = listOf("width", "height").mapNotNull { req.knobs[it]?.toDoubleOrNull() }
    if (sent.isNotEmpty() && (sent.size < 2 || off(sent[0], sent[1]))) refuse("does not go with the size sent")
    return nodes.associate { (n, spec) ->
        val now = Res(n.params["width"]?.toIntOrNull() ?: spec.native.width, n.params["height"]?.toIntOrNull() ?: spec.native.height)
        if (sent.isNotEmpty()) return@associate n.id to now
        val fit = ModelCatalog.ditFit(ratio, now, ModelCatalog.shapeMost(spec.id, now, ModelCatalog.editMaxPixels(n)))
        if (off(fit.width.toDouble(), fit.height.toDouble())) refuse("no size near $now has this shape")
        // ⚠ Through [ModelCatalog.keptSize], as a run does: a family's own area, or the sizes on a model's list.
        n.id to ModelCatalog.keptSize(spec, fit.width, fit.height)
    }
}

private val FRAME_KEYS = setOf("x", "y", "w", "h")

/**
 * ⭐ An outpaint frame set through the API takes the render's shape with it: a DiT inpaint node whose `x`/`y`/`w`/`h`
 * the request set, and no size, renders at the frame's aspect with the node's pixel count, on the 16 px grid.
 *
 * ⚠⚠ Why (the demo's MOSS outpaint, 2026-11-15): a square frame (`w`/`h` 1.4 of a square photo) on a node still at
 * 896x1600 from an earlier render was squeezed into that portrait cut (`[mask] frame=1075x1075 cut=896x1600`), and the
 * new border came back as blocks. On the phone the crop editor keeps the frame to the node's shape, so only a caller
 * that sets the frame alone meets this. [photoSize] reads a `core.image` node's picture; null leaves the node as it is.
 */
fun frameShaped(
    graph: Graph,
    types: Map<String, NodeType>,
    req: RunRequest,
    photoSize: (uri: String) -> Pair<Int, Int>?,
): Graph {
    if (req.knobs.keys.any { it == "width" || it == "height" || it == "aspect" }) return graph
    var g = graph
    for ((id, p) in req.params) {
        if (FRAME_KEYS.none { it in p } || p.keys.any { it == "width" || it == "height" || it == "aspect" }) continue
        val n = g.byId[id] ?: continue
        val t = types[n.type] as? com.abrah.nightmare.SdSampler ?: continue
        if (!t.inpaint || !t.family.dit) continue
        val photo = n.inputs["image"]?.let { g.byId[it.node] }?.params?.get("uri")?.takeIf { it.isNotBlank() } ?: continue
        val (pw, ph) = photoSize(photo) ?: continue
        val fw = n.params["w"]?.toDoubleOrNull() ?: continue
        val fh = n.params["h"]?.toDoubleOrNull() ?: continue
        fun size(k: String) = (n.params[k] ?: t.widgets.firstOrNull { it.name == k }?.default)?.toIntOrNull()
        val w0 = size("width") ?: continue
        val h0 = size("height") ?: continue
        val (w, h) = shapeOf(fw * pw, fh * ph, w0.toLong() * h0) ?: continue
        g = g.withParams(id, mapOf("width" to w.toString(), "height" to h.toString()))
    }
    return g
}

/** ⭐ [area] pixels at the aspect [fw]:[fh], each side on the 16 px grid (a DiT's patch). Null when nothing changes. */
internal fun shapeOf(fw: Double, fh: Double, area: Long): Pair<Int, Int>? {
    if (fw <= 0 || fh <= 0 || area <= 0) return null
    val aspect = fw / fh
    val h = kotlin.math.sqrt(area / aspect)
    val w = h * aspect
    fun grid(v: Double) = (Math.round(v / 16).toInt() * 16).coerceAtLeast(256)
    return grid(w) to grid(h)
}

/**
 * ⭐ The range the API takes for widget [w] of [t]: its own, except a FRAME's `x`/`y`/`w`/`h`.
 *
 * ⚠ Those are declared 0..1, but a frame may hang off the photo (`CropRect`): an outpaint is `x` below 0 and
 * `w` above 1, which the crop editor writes and the 0..1 range refused (LIST-N4 item 41, the demo's outpaint,
 * 2026-11-10). So the API takes the guard `cropRectOf` clamps to: a span of [CropRect.MIN]..[CropRect.MAX_SPAN],
 * a corner from [-MAX_SPAN] to 1 - MIN. The editor's tighter √2 floor needs the photo's size, which is not
 * known here.
 */
internal fun apiRange(t: NodeType, w: Widget): Pair<Double?, Double?> {
    if (w.name !in FRAME_KEYS || !FRAME_KEYS.all { k -> t.widgets.any { it.name == k } }) return w.min to w.max
    val min = CropRect.MIN.toDouble()
    val span = CropRect.MAX_SPAN.toDouble()
    return if (w.name == "w" || w.name == "h") min to span else -span to 1.0 - min
}

/** [v] for widget [k] of [t], or a 400 naming what is wrong. */
private fun checked(t: NodeType, id: String, k: String, v: String): String {
    val w: Widget = t.widgets.first { it.name == k }
    w.options?.let { opts ->
        // ⚠ `aspect` and `loras` carry free text the chips only suggest; the rest are closed lists.
        if (k != "aspect" && k != "loras" && opts.isNotEmpty() && v !in opts) {
            throw ApiError(400, "\"$k\" on \"$id\" must be one of ${opts.joinToString()}")
        }
    }
    if (w.type == "int" || w.type == "float") {
        val d = v.toDoubleOrNull() ?: throw ApiError(400, "\"$k\" on \"$id\" must be a number")
        if (w.type == "int" && d != Math.floor(d)) throw ApiError(400, "\"$k\" on \"$id\" must be a whole number")
        val (lo, hi) = apiRange(t, w)
        if (!d.isFinite() || (lo != null && d < lo) || (hi != null && d > hi)) {
            throw ApiError(400, "\"$k\" on \"$id\" must be within ${lo ?: "…"}..${hi ?: "…"}")
        }
        // ⚠ Not through the Double: it holds 53 bits, and a client's seed can have 64.
        return if (w.type == "int") runCatching { java.math.BigDecimal(v.trim()).toBigInteger().toString() }.getOrElse { d.toLong().toString() } else v
    }
    return v
}

/** The params of [n] that name a file or a `content://` document on the phone. */
private fun fileParams(n: com.abrah.nightmare.Node): List<String> =
    // ⚠ CHECK-B: a sampler's own pictures load a path too, and came back as edges, a subject or a repaint map.
    com.abrah.nightmare.canvas.sourceParams(n).toList()

/**
 * ⭐⭐ Audit A07-1: a request cannot point a node at a file on the phone. `uri`, `drawing`, a music `cover` and the
 * placed objects took any text, in `params` and in a `graph` body, and the Output served the picture or clip back:
 * the token for running flows read the gallery. ⇒ Such a param must be what the STORED flow holds ([stored]; null
 * for a `graph` body), or a file of this request ([own]: an upload, a result). Throws a 400 otherwise.
 */
fun refuseForeignFiles(graph: Graph, stored: Graph?, own: (String) -> Boolean) {
    val (id, k) = foreignFile(graph, stored, own) ?: return
    throw ApiError(
        400,
        "node \"$id\": \"$k\" cannot name a file on the phone. Send pictures in `images` and clips in `videos`, " +
            "or a result's url in `input_images`",
    )
}

/** ⭐ The node and param [refuseForeignFiles] refuses, or null: the chat's tools say it in their own words. */
internal fun foreignFile(graph: Graph, stored: Graph?, own: (String) -> Boolean): Pair<String, String>? {
    for (n in graph.nodes) for (k in fileParams(n)) {
        val v = n.params[k].orEmpty()
        if (v.isBlank()) continue
        // ⚠ By id alone: a `model` of another family retypes the sampler, whose mask and pictures are still the stored flow's.
        if (stored?.byId?.get(n.id)?.params?.get(k) == v) continue
        if (own(v)) continue
        return n.id to k
    }
    return null
}
