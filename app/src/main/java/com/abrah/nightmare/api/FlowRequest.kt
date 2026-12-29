package com.abrah.nightmare.api

import com.abrah.nightmare.Graph
import com.abrah.nightmare.IMAGE_SAMPLER_TYPES
import com.abrah.nightmare.LoadImageNode
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.PromptNode
import com.abrah.nightmare.Res
import com.abrah.nightmare.SAMPLER_TYPES
import com.abrah.nightmare.Widget
import com.abrah.nightmare.modelRecipeRetarget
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
 *    `loras`: every picture sampler that has the widget, else the video node that has it; an
 *    `aspect` where no sampler has one sets the size ([shapedSizes]);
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
                    val inner = p.optJSONObject(id) ?: throw ApiError(400, "params.$id must be an object")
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
    for (n in prompts) {
        req.prompt?.let { g = g.withParam(n.id, "prompt", it) }
        req.negative?.let { g = g.withParam(n.id, "negative", it) }
    }
    for ((k, v) in req.knobs) {
        fun having(among: Set<String>) = g.nodes.filter { n -> n.type in among && types[n.type]?.widgets?.any { it.name == k } == true }
        // ⭐ A video flow's node only where no picture sampler takes it: a flow with both keeps its clip as it was.
        val takers = having(IMAGE_SAMPLER_TYPES).ifEmpty { having(SAMPLER_TYPES) }
        if (takers.isEmpty() && k == "aspect") {
            val sizes = shapedSizes(g, types, req, v)
            if (sizes.isNotEmpty()) {
                g = sizes.entries.fold(g) { acc, (id, s) -> acc.withParams(id, mapOf("width" to s.width.toString(), "height" to s.height.toString())) }
                continue
            }
        }
        if (takers.isEmpty()) throw ApiError(400, "no sampler in this flow takes \"$k\"" + instead(g, types, k))
        for (n in takers) g = g.withParam(n.id, k, checked(types.getValue(n.type), n.id, k, v))
    }
    for ((id, p) in req.params) {
        val n = g.byId[id] ?: throw ApiError(400, "params: no node \"$id\" in this flow")
        val t = types[n.type] ?: throw ApiError(400, "params: node \"$id\" has an unknown type ${n.type}")
        g = g.withParams(id, p.mapValues { (k, v) -> checked(t, id, k, v) })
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

/** ⭐ What to send in place of a shortcut nothing here takes: a caller told only "no" tried the same again. */
private fun instead(g: Graph, types: Map<String, NodeType>, k: String): String {
    fun has(name: String, among: Set<String>? = null) =
        g.nodes.firstOrNull { n -> (among == null || n.type in among) && types[n.type]?.widgets?.any { it.name == name } == true }
    if (k == "aspect") return if (has("width", SAMPLER_TYPES) != null) ". Send \"width\" and \"height\"" else ""
    return has(k)?.let { ". Send \"params\": {\"${it.id}\": {\"$k\": …}}" }.orEmpty()
}

/**
 * ⭐ [aspect] as a size, per node of a family that chooses its size (every DiT: Anima, MOSS, FLUX.2): the Shape row's own arithmetic
 * ([ModelCatalog.ditFit]), at about the area the node renders. ⚠ Never against a size of the same request: one the shape does not fit
 * is refused, one within 4% of it stands.
 */
private fun shapedSizes(g: Graph, types: Map<String, NodeType>, req: RunRequest, aspect: String): Map<String, Res> {
    val nodes = g.nodes.mapNotNull { n ->
        if (n.type !in IMAGE_SAMPLER_TYPES) return@mapNotNull null
        val model = n.params["model"] ?: types[n.type]?.widgets?.firstOrNull { it.name == "model" }?.default
        ModelCatalog.byId(model.orEmpty())?.takeIf { it.isDit }?.let { n to it }
    }
    if (nodes.isEmpty()) return emptyMap()
    val ratio = ModelCatalog.ratioValue(aspect) ?: throw ApiError(400, "\"aspect\" must be a shape such as 3:4 or 16:9")
    val sent = listOf("width", "height").mapNotNull { req.knobs[it]?.toDoubleOrNull() }
    if (sent.isNotEmpty() && (sent.size < 2 || kotlin.math.abs(kotlin.math.ln(sent[0] / sent[1] / ratio)) > 0.04)) {
        throw ApiError(400, "\"aspect\" $aspect does not go with the \"width\" and \"height\" sent. Send the shape alone, or both sides")
    }
    return nodes.associate { (n, spec) ->
        val now = Res(n.params["width"]?.toIntOrNull() ?: spec.native.width, n.params["height"]?.toIntOrNull() ?: spec.native.height)
        // ⚠ Through [ModelCatalog.keptSize], as a run does: a family's own area, or the sizes on a model's list.
        n.id to if (sent.isNotEmpty()) now else
            ModelCatalog.ditFit(ratio, now, ModelCatalog.editMaxPixels(n)).let { ModelCatalog.keptSize(spec, it.width, it.height) }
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
    val w: Widget = t.widgets.firstOrNull { it.name == k }
        ?: throw ApiError(400, "node \"$id\" (${t.name}) has no \"$k\". It has ${t.widgets.joinToString { it.name }}")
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
