package com.abrah.nightmare.api

import android.content.Context
import android.util.Base64
import com.abrah.nightmare.ControlNetCatalog
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.DitEngine
import com.abrah.nightmare.Graph
import com.abrah.nightmare.GraphRun
import com.abrah.nightmare.HarnessOps
import com.abrah.nightmare.HexMossKnobs
import com.abrah.nightmare.NegativePrompt
import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelFeatures
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.Outcome
import com.abrah.nightmare.RunLock
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.Value
import com.abrah.nightmare.applyDefaults
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.WorkflowFormatError
import com.abrah.nightmare.canvas.WorkflowStore
import com.abrah.nightmare.canvas.defaultWorkflow
import com.abrah.nightmare.canvas.workflowFromJson
import com.abrah.nightmare.skipEmptyPictures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * ⭐⭐⭐ **The API's commands** (`docs/AGENT-API.md` §3) — one implementation for the HTTP shell
 * ([NightmareApi]) and the in-app agent (`agent/AgentTools.kt`): the agent's tools ARE these.
 *
 * ⚠ [ops] decides whose picture store the results land in: the API brings its own, the agent
 * the view model's, so what it makes can be kept to Results like a canvas render.
 * ⚠ [holder] names who holds [RunLock] while a render runs ("api", "agent").
 * ⚠ Blocking: call off the main thread.
 */
class ApiCore(internal val ctx: Context, val ops: HarnessOps, private val holder: String) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /**
     * ⚠ One per holder: the agent wrote into the API's, and the API's [KEEP_RUNS] prune deleted pictures the chat
     * still showed. The agent's go with its chat (`AgentSession.clearFiles`).
     */
    val resultsDir = File(ctx.filesDir, if (holder == "api") "api/results" else "$holder/results")
    private val uploadsDir = File(ctx.cacheDir, "api/uploads")
    private val store get() = WorkflowStore(File(ctx.filesDir, "workflows"))
    @Volatile private var runJob: Job? = null

    /** ⚠ A test's own, as [com.abrah.nightmare.HarnessViewModel.stopsEngine]. */
    internal var stopsEngine: () -> Unit = { com.abrah.nightmare.BackendProcess.stop() }

    fun models(): JSONObject {
        val arr = JSONArray()
        // ⭐ Wan too (Turbo, Fun Control): they are not checkpoints, but a flow names them all the same.
        for (s in ModelCatalog.installed(ctx) + ModelCatalog.video.filter { it.installed(ctx) }) {
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("label", s.label)
                    .put("family", s.family.name)
                    .put("dit", s.isDit)
                    .put("native", "${s.native.width}x${s.native.height}")
                    .put("steps", s.steps).put("cfg", s.cfg).put("scheduler", s.scheduler)
                    .put("features", JSONArray(ModelFeatures.told(s).sorted())),
            )
        }
        return JSONObject().put("models", arr)
    }

    fun flows(): JSONObject {
        val caps = DeviceProbe.caps()
        val recipes = JSONArray()
        for (r in RECIPES) {
            recipes.put(
                JSONObject()
                    .put("id", r.id)
                    .put("label", r.label)
                    .put("about", r.about)
                    .put("uses_checkpoint", r.usesCheckpoint)
                    .put("families", r.families?.let { f -> JSONArray(f.map { it.name }) } ?: JSONObject.NULL)
                    .put("runs_here", r.runsOnDevice(caps)),
            )
        }
        val saved = JSONArray(listOf("current") + store.saved().map { "saved:" + it.name })
        return JSONObject().put("recipes", recipes).put("saved", saved)
    }

    /** A flow by its `/flows` id. */
    fun workflowFor(id: String): Workflow = when {
        id == "current" -> runCatching { store.load("current")?.workflow }.getOrNull() ?: defaultWorkflow()
        id.startsWith("saved:") -> try {
            // ⚠ The name is a path on disk: the same rule as save and rename, or `saved:../../…` reads any .json.
            store.validName(id.removePrefix("saved:"))?.let { throw ApiError(400, "bad flow name: $it") }
            store.load(id.removePrefix("saved:"))?.workflow ?: throw ApiError(404, "no saved flow \"${id.removePrefix("saved:")}\"")
        } catch (e: WorkflowFormatError) {
            throw ApiError(400, "that saved flow cannot be read: ${e.message}")
        }
        else -> RECIPES.firstOrNull { it.id == id }?.build?.invoke()
            ?: throw ApiError(404, "no flow \"$id\". List_flows / GET /flows names them")
    }

    fun flowSchema(id: String): JSONObject = schemaOf(id, workflowFor(id), ops.nodeTypes())

    /** ⭐ A flow's nodes with every widget's schema — `/flows/<id>` and the agent's `get_canvas`. */
    fun schemaOf(id: String, wf: Workflow, types: Map<String, NodeType>): JSONObject {
        val nodes = JSONArray()
        // ⭐ As a run takes it: a kept 7 steps is told as the 8 that run (GitHub #222).
        for (n in HexMossKnobs.settled(wf.graph).nodes) {
            val t = types[n.type]
            nodes.put(
                JSONObject()
                    .put("id", n.id)
                    .put("type", n.type)
                    .put("inputs", JSONObject(n.inputs.mapValues { it.value.node }))
                    // ⭐ Never a knob nothing reads (MOSS on the 8 Gen 1, [HexMossKnobs]): the caller would set it and trust it.
                    .put("params", JSONObject(HexMossKnobs.told(t?.let { applyDefaults(it.widgets, n) } ?: n.params,
                        HexMossKnobs.on(n) || NegativePrompt.unread(wf.graph, n.id))))
                    .put("widgets", JSONArray(HexMossKnobs.offered(wf.graph, n, t?.widgets.orEmpty()).map { w ->
                        // ⚠ The range the API takes, so a frame's says it may hang off the photo (an outpaint).
                        val (lo, hi) = apiRange(t!!, w)
                        JSONObject().put("name", w.name).put("type", w.type)
                            .put("default", w.default ?: JSONObject.NULL)
                            .put("min", lo ?: JSONObject.NULL).put("max", hi ?: JSONObject.NULL)
                            .put("options", w.options?.let { JSONArray(it) } ?: JSONObject.NULL)
                    })),
            )
        }
        return JSONObject().put("id", id).put("nodes", nodes)
    }

    fun cancel(): JSONObject {
        val job = runJob ?: return JSONObject().put("cancelled", false)
        abortRender()
        job.cancel()
        return JSONObject().put("cancelled", true)
    }

    /** ⚠ Both, as the canvas's Cancel: an 8 Gen 1's first MOSS launch copies 12 GB for minutes with no stream open to cut. */
    internal fun abortRender() {
        com.abrah.nightmare.Backend.abortInFlight()
        com.abrah.nightmare.HexAnima.cancelConversion()
    }

    /** A request checked and applied, ready to render — everything that can be a 4xx happened. */
    class Prepared internal constructor(val runId: String, val workflow: Workflow)

    /**
     * ⭐ [req] resolved, overridden and checked ([applyOverrides], the installed models, an
     * empty picture that cannot be skipped). Throws [ApiError]. [inputPath] maps a previous
     * result's url (`/results/<run>/<file>`) for the agent's `input_images`.
     */
    fun prepare(req: RunRequest, inputPaths: Map<String, String> = emptyMap()): Prepared {
        val types = ops.nodeTypes()
        val base = if (req.graph != null) {
            try {
                workflowFromJson(req.graph).workflow
            } catch (e: Exception) {
                throw ApiError(400, "graph: ${e.message}")
            }
        } else workflowFor(req.flow!!)
        val spec = req.model?.let { ModelCatalog.hereInstead(ctx, it) ?: it }?.let { id ->
            ModelCatalog.byId(id)?.takeIf { it.installed(ctx) }
                ?: throw ApiError(409, "model \"$id\" is not installed. List_models / GET /models lists what is")
        }
        val runId = "r" + System.currentTimeMillis().toString(36)
        // ⚠ Uploads land before the checks below: a refusal deletes them, or a client retrying fills the cache.
        try {
            var graph = applyOverrides(base.graph, types, req, spec) { node, b64 -> upload(runId, node, b64) }
            for ((node, url) in inputPaths) {
                val n = graph.byId[node] ?: throw ApiError(400, "input_images: no node \"$node\" in this flow")
                if (n.type != "core.image") throw ApiError(400, "input_images: \"$node\" is not an image node")
                graph = graph.withParam(node, "uri", resultFileOf(url).absolutePath)
            }
            // ⭐ Audit A07-1: no param may name a file on the phone, but what the stored flow holds and this request's own.
            val mine = listOf(File(uploadsDir, runId), resultsDir).map { it.canonicalPath + File.separator }
            refuseForeignFiles(graph, base.graph.takeIf { req.graph == null }) { v ->
                !v.startsWith("content://") && runCatching { File(v).canonicalPath }.getOrNull()?.let { p -> mine.any { p.startsWith(it) } } == true
            }
            graph = frameShaped(graph, types, req) { uri ->
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(uri.removePrefix("file://"), o)
                (o.outWidth to o.outHeight).takeIf { o.outWidth > 0 && o.outHeight > 0 }
            }
            // ⭐ As the canvas does before a Run ([ModelCatalog.hereInstead]).
            for (n in graph.nodes) n.params["model"]?.let { ModelCatalog.hereInstead(ctx, it) }?.let { graph = graph.withParam(n.id, "model", it) }
            modelsMissing(graph, types)?.let { throw ApiError(409, it) }
            return Prepared(runId, base.copy(graph = HexMossKnobs.settled(graph)))
        } catch (e: Throwable) {
            File(uploadsDir, runId).deleteRecursively()
            throw e
        }
    }

    /** What a render made: the answer (as the HTTP API says it) and the pictures, by node. */
    class RunResult(val answer: JSONObject, val images: List<Pair<String, String>>, val workflow: Workflow)

    /**
     * ⭐⭐ Render [p]. [event] gets the run log as it happens (`node`, `done_node`, `progress`,
     * `log`, `warn` — the HTTP API's server-sent events). ⚠ 409 while anything else renders.
     */
    fun run(p: Prepared, event: (String, JSONObject) -> Unit = { _, _ -> }): RunResult {
        if (!RunLock.tryAcquire(holder)) {
            File(uploadsDir, p.runId).deleteRecursively()
            throw ApiError(409, when (RunLock.heldBy) {
                "canvas" -> "the app is rendering. Try again when it finishes"
                else -> "already rendering (${RunLock.heldBy})"
            })
        }
        try {
            val warnings = JSONArray()
            val graph = p.workflow.graph
            // ⚠ Lazy, started by [awaitRun]: a stop ([cancelRunning]) that lands any time after the lock finds a job to cancel.
            val job = scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                // ⚠ local-api-1: the launch before the render loads a model for 5 to 60 s (minutes for a first 8 Gen 1 MOSS
                // copy), and the API's phone usually has its screen off. The render's own lock came only after it.
                com.abrah.nightmare.RunWakeLock.begin(ctx)
                com.abrah.nightmare.BackendIdle.begin()
                try {
                    if (!ops.ensureBackendFor(graph)) return@async null
                    ops.runWorkflow(
                        p.workflow,
                        onStart = { id, type -> event("node", JSONObject().put("node", id).put("type", type)) },
                        onNode = { n ->
                            event("done_node", JSONObject().put("node", n.id).put("outcome", n.outcome.name.lowercase())
                                .put("ms", n.ms).put("detail", n.detail))
                        },
                        onProgress = { id, step, total ->
                            event("progress", JSONObject().put("node", id).put("step", step).put("total", total))
                        },
                        onLog = { id, text -> event("log", JSONObject().put("node", id).put("text", text)) },
                        onWarn = { id, text ->
                            warnings.put(text)
                            event("warn", JSONObject().put("node", id).put("text", text))
                        },
                    )
                } finally {
                    try { com.abrah.nightmare.BackendIdle.end() } finally { com.abrah.nightmare.RunWakeLock.end() }
                }
            }
            runJob = job
            rendering = this
            event("start", JSONObject().put("run", p.runId))
            val outcome = awaitRun(job, ::abortRender)
            val answer = JSONObject().put("run", p.runId)
            var images = emptyList<Pair<String, String>>()
            when (outcome) {
                null -> answer.put("error", "the backend did not start for this flow")
                "cancelled" -> answer.put("error", "cancelled")
                is GraphRun -> {
                    // ⚠ As after a Run in the app, and before the lock goes: the next run waited behind an engine that hangs.
                    if (com.abrah.nightmare.ENGINE_SILENT in outcome.error.orEmpty()) stopsEngine()
                    answer.put("ms", outcome.totalMs).put("warnings", warnings)
                    outcome.error?.let { answer.put("error", it) }
                    outcome.waiting?.let { (node, why) -> answer.put("error", "$node: $why") }
                    val (json, imgs) = saveResults(p.runId, graph, outcome)
                    answer.put("results", json)
                    images = imgs
                    answer.put("failed", JSONArray(outcome.runs.filter { it.outcome == Outcome.FAILED }.map { it.id }))
                }
            }
            return RunResult(answer, images, p.workflow)
        } finally {
            rendering = null
            runJob = null
            RunLock.release(holder)
            File(uploadsDir, p.runId).deleteRecursively()
        }
    }

    /**
     * ⭐ Audit A07-3: the render's answer, or "cancelled". ⚠ Switching the API off interrupts the thread that waits here
     * ([MiniHttp.stop]) and the render went on in its own scope, with the run lock free and nothing left to stop it. An
     * interrupt now stops the render ([abort], cancel) and waits for its end, so the caller's `finally` frees the lock then.
     */
    internal fun awaitRun(job: kotlinx.coroutines.Deferred<Any?>, abort: () -> Unit): Any? = try {
        runBlocking { try { job.await() } catch (e: kotlinx.coroutines.CancellationException) { "cancelled" } }
    } catch (e: InterruptedException) {
        abort()
        job.cancel()
        runBlocking { job.join() }
        "cancelled"
    }

    /** ⭐ What `HarnessViewModel.modelsPresentOrAsk` checks, said as a sentence. */
    private fun modelsMissing(graph: Graph, types: Map<String, NodeType>): String? {
        for (n in graph.nodes) {
            val t = types[n.type] as? SdSampler ?: continue
            val id = applyDefaults(t.widgets, n)["model"].orEmpty()
            val spec = ModelCatalog.byId(id)
            if (spec == null || !spec.installed(ctx)) return "node \"${n.id}\" needs model \"$id\", which is not installed"
            if (spec.isDit && !DitEngine.isInstalled(ctx)) return "${spec.label} needs the DiT engine. Download it in the app first"
            if (com.abrah.nightmare.SnapRef.wired(t.family, t.inpaint, n) && !com.abrah.nightmare.SnapRef.isInstalledFor(ctx, t.family, t.inpaint, n)) {
                return "node \"${n.id}\" reads a picture with ${com.abrah.nightmare.SnapRef.label(t.family)}, which is not installed. Run the flow once in the app to download it, or unwire its reference"
            }
            if (com.abrah.nightmare.AnimaControl.asks(t.family, n, DeviceProbe.caps(), ControlNetCatalog.isInstalled(ctx, com.abrah.nightmare.AnimaControl.ID))) {
                return "node \"${n.id}\" is steered by Anima's ControlNet, which is not installed. Run the flow once in the app to download it, or set its controlnet to none"
            }
            if (com.abrah.nightmare.AnimaPose.asks(t.family, t.inpaint, n, DeviceProbe.caps(), ControlNetCatalog.isInstalled(ctx, com.abrah.nightmare.AnimaPose.ID))) {
                return "node \"${n.id}\" keeps the pose of the person in its mask, which needs Anima Pose, and it is not installed. Download it in the app (Models, Tools) or set its controlnet to none"
            }
            if (com.abrah.nightmare.OwnBody.asks(t.family, t.inpaint, graph, n) && com.abrah.nightmare.OwnBody.missing(ctx) != null) {
                return "node \"${n.id}\" has ${com.abrah.nightmare.OwnBody.PARAM} on, which measures the person with DWPose, the Auto Segmenter and Segment Anything 2.1, and not all of them are installed. Download them in the app (Models, Tools) or turn it off"
            }
        }
        // ⭐ Wan names no `model` param: its node is its model, as in `modelsPresentOrAsk`.
        for (n in graph.nodes) {
            val spec = com.abrah.nightmare.npu.WanVideoNode.specOf(n) ?: continue
            if (!spec.installed(ctx)) return "node \"${n.id}\" needs ${spec.label} (\"${spec.id}\"), which is not installed"
            if (!DitEngine.isInstalled(ctx)) return "${spec.label} needs the DiT engine. Download it in the app first"
            if (n.type != com.abrah.nightmare.npu.WanFunNode.name) continue
            val p = com.abrah.nightmare.npu.WanFunNode.effectiveParams(n)
            val pose = com.abrah.nightmare.npu.WanFun.Mode.of(p[com.abrah.nightmare.npu.WanVideoNode.MOTION_MODE]) == com.abrah.nightmare.npu.WanFun.Mode.POSE
            // ⭐ MoveNet finds the person for Pose, the follow crop and the lined-up picture; DWPose draws Pose.
            val tracking = pose || p[com.abrah.nightmare.npu.WanFun.FOLLOW] != "false" || p[com.abrah.nightmare.npu.WanFun.ALIGN] != "false"
            if (tracking && !com.abrah.nightmare.pose.PoseDetector.isInstalled(ctx)) {
                return "node \"${n.id}\" finds the person with the Pose Detector, which is not installed. Download it in the app (Models, Tools), or set motion_mode to as_is and follow and align to false"
            }
            if (pose && !com.abrah.nightmare.pose.WholeBodyPose.isInstalled(ctx)) {
                return "node \"${n.id}\" draws poses with ${com.abrah.nightmare.pose.WholeBodyPose.LABEL}, which is not installed. Download it in the app (Models, Tools) or set motion_mode to as_is"
            }
        }
        // ⭐ Fix faces / Fix hands: the app asks for the detector with a popup; a caller is told ([PartDetector]).
        graph.nodes.firstOrNull { n -> (types[n.type] as? com.abrah.nightmare.SdSampler)?.detailWanted(n) == true }?.let { n ->
            if (!com.abrah.nightmare.detail.PartDetector.isInstalled(ctx)) {
                return "node \"${n.id}\" has fix_faces or fix_hands on, and the face and hand detector is not installed. Download it in the app (Models, Tools) or turn them off"
            }
        }
        graph.nodes.firstOrNull { it.type == com.abrah.nightmare.npu.LoadVideoNode.name && it.params["uri"].isNullOrBlank() }?.let {
            return "video node \"${it.id}\" has no video. Send one in \"videos\""
        }
        // ⚠ An empty picture node the run cannot skip ([skipEmptyPictures]) would fail; say it now.
        val (left, _) = skipEmptyPictures(graph)
        left.nodes.firstOrNull { it.type == "core.image" && it.params["uri"].isNullOrBlank() }?.let {
            return "image node \"${it.id}\" has no picture. Send one"
        }
        return null
    }

    private fun upload(runId: String, node: String, b64: String): String {
        val bytes = try {
            Base64.decode(b64.substringAfter("base64,"), Base64.DEFAULT)
        } catch (e: IllegalArgumentException) {
            throw ApiError(400, "images.$node is not base64")
        }
        val dir = File(uploadsDir, runId).apply { mkdirs() }
        return File(dir, fileStem(node) + ".bin").apply { writeBytes(bytes) }.absolutePath
    }

    /**
     * ⭐ The pictures and clips the flow's OUTPUT nodes hold, written to `results/<run>/`
     * (the picture store keeps twelve, so a later run would evict them). A flow with no
     * output node gives its last picture. ⚠ The newest [KEEP_RUNS] runs are kept.
     */
    private fun saveResults(runId: String, graph: Graph, r: GraphRun): Pair<JSONArray, List<Pair<String, String>>> {
        val dir = File(resultsDir, runId).apply { mkdirs() }
        val picked = graph.nodes.filter { it.type == MediaOutputNode.name }.mapNotNull { n -> r.outputs[n.id]?.let { n.id to it } }
            .ifEmpty {
                r.runs.asReversed().firstNotNullOfOrNull { run -> (r.outputs[run.id] as? Value.Image)?.let { listOf(run.id to it) } }.orEmpty()
            }
        val out = JSONArray()
        val images = mutableListOf<Pair<String, String>>()
        for ((node, v) in picked) {
            when (v) {
                is Value.Video -> {
                    val f = File(dir, fileStem(node) + ".mp4")
                    File(v.path).copyTo(f, overwrite = true)
                    out.put(JSONObject().put("node", node).put("kind", "video").put("w", v.w).put("h", v.h)
                        .put("url", "/results/$runId/${f.name}"))
                }
                is Value.Object -> {
                    val f = File(dir, fileStem(node) + ".glb")
                    File(v.path).copyTo(f, overwrite = true)
                    out.put(JSONObject().put("node", node).put("kind", "object").put("triangles", v.triangles).put("url", "/results/$runId/${f.name}"))
                }
                else -> {
                    val img = v as? Value.Image ?: continue
                    val bmp = ops.images.get(img.id) ?: continue
                    val f = File(dir, fileStem(node) + ".png").apply { writeBytes(ImageStore.encodePng(bmp)) }
                    images += node to img.id
                    out.put(JSONObject().put("node", node).put("kind", "image").put("w", img.w).put("h", img.h)
                        .put("url", "/results/$runId/${f.name}"))
                }
            }
        }
        resultsDir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(KEEP_RUNS).forEach { it.deleteRecursively() }
        return out to images
    }

    /** ⭐ A result's file by its url, `/results/<run>/<file>`. */
    fun resultFileOf(url: String): File {
        val parts = url.trim('/').split('/')
        if (parts.size != 3 || parts[0] != "results") throw ApiError(400, "not a result url: $url")
        return resultFile(parts[1], parts[2])
    }

    fun resultFile(runId: String, file: String): File {
        // ⚠ Plain names only: no `..`, no separators — it is a path on disk.
        if (!runId.matches(Regex("[a-z0-9]+")) || !file.matches(Regex("[A-Za-z0-9_.-]+")) || file.contains("..")) {
            throw ApiError(400, "bad result name")
        }
        val f = File(File(resultsDir, runId), file)
        if (!f.isFile) throw ApiError(404, "no such result")
        return f
    }

    /** What [describe] asks of the vision model. ⚠ A test's own in its place: no phone model runs on a PC. */
    internal var vision: Vision = AppVision(ctx)

    /**
     * ⭐ `POST /describe` (GitHub #233): the app's Describe for a caller on the network. The same model, memory rule
     * ([com.abrah.nightmare.vlm.VisionDescriber.unloadFor]) and [MinorSafety][com.abrah.nightmare.MinorSafety]: typed words are read
     * before the model sees them, as Enhance's idea is, and the answer before anyone gets it. ⚠ 409 only for what passes by itself;
     * a model that is not here is a 503, and nothing is downloaded. A `/run` that comes meanwhile waits for the answer
     * ([com.abrah.nightmare.vlm.VisionDescriber.release]), then renders.
     */
    fun describe(req: DescribeRequest): JSONObject {
        val safety = com.abrah.nightmare.MinorSafety
        val vd = com.abrah.nightmare.vlm.VisionDescriber
        try {
            req.prompt?.let(safety::require)
            vision.missing()?.let { throw ApiError(503, it) }
            val t0 = System.nanoTime()
            val text = vd.onlyIfIdle {
                // ⚠ As a render's: with the screen off the phone would sleep in the middle of the answer.
                com.abrah.nightmare.RunWakeLock.begin(ctx)
                try {
                    val raw = vision.look(pictureOf(req.image), req.ask)
                    val said = if (req.style != null) com.abrah.nightmare.vlm.VisionPrompts.finish(req.style, raw) else raw.trim()
                    safety.require(said?.takeIf { it.isNotBlank() } ?: throw ApiError(500, "the model gave no usable answer. Try again, or another picture"))
                } finally {
                    com.abrah.nightmare.RunWakeLock.end()
                    // ⚠ Asked under the answer, so it is done as this one ends, and never under someone else's.
                    if (req.unload) vision.unload()
                }
            }
            return JSONObject().put("text", text).put("ms", (System.nanoTime() - t0) / 1_000_000)
        } catch (e: com.abrah.nightmare.MinorSafety.Refused) {
            throw ApiError(400, ctx.getString(com.abrah.nightmare.R.string.minor_refused))
        } catch (e: com.abrah.nightmare.vlm.VisionDescriber.Busy) {
            throw ApiError(409, e.message!!)
        } catch (e: java.util.concurrent.CancellationException) {
            throw ApiError(409, "the answer was cancelled in the app")
        }
    }

    /** The picture [image] names or holds, at the size Describe reads one. ⚠ A path is one of this API's results, nothing else on the phone. */
    private fun pictureOf(image: String): android.graphics.Bitmap {
        val bytes = if (image.startsWith("/results/")) {
            val f = resultFileOf(image)
            if (f.name.endsWith(".mp4")) throw ApiError(400, "that result is a clip. Send one of its frames as a picture")
            if (f.name.endsWith(".glb")) throw ApiError(400, "that result is a 3D object, not a picture")
            f.readBytes()
        } else try {
            Base64.decode(image.substringAfter("base64,"), Base64.DEFAULT)
        } catch (e: IllegalArgumentException) {
            throw ApiError(400, "image is neither base64 nor a /results/ path")
        }
        return runCatching { ImageStore().decode(bytes, com.abrah.nightmare.LoadImageNode.MAX_EDGE) }.getOrNull()
            ?: throw ApiError(400, "image is not a picture this phone can read. Send a PNG or a JPEG")
    }

    companion object {
        const val KEEP_RUNS = 20

        /** The core whose render holds [RunLock], for [cancelRunning]. */
        @Volatile private var rendering: ApiCore? = null

        /**
         * ⭐ Review concurrency-3: [cancel] for whichever core is rendering, for the notification's Stop and exit. ⚠ Cutting
         * the open stream alone is not a stop: while the model loads there is none to cut and the render then started, and
         * an A1111 batch went on to its next picture.
         */
        fun cancelRunning() { rendering?.cancel() }

        /**
         * ⭐⚠ A node id as a file name. Ids come from the caller's graph (or a shared flow the agent opens): `../x`
         * wrote outside the run's folder. Anything but `[A-Za-z0-9_-]` becomes `_`; [resultFile]'s rule accepts it.
         */
        fun fileStem(node: String): String =
            node.replace(Regex("[^A-Za-z0-9_-]"), "_").take(64).ifEmpty { "node" }
    }
}
