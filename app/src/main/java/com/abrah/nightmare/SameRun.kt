package com.abrah.nightmare

import java.io.File

/**
 * ⭐⭐ Whether Run would make what the Outputs already show: the seed is locked and nothing else was changed (Abraham, 2026-12-30). Then the
 * Run button says so and starts nothing. ⚠ In doubt the answer is no, and Run runs: a render too many costs a minute, a button that does
 * nothing for no reason is a bug.
 */
internal object SameRun {
    /** What a whole Run drew: the flow with the seeds it rolled in place, and all it read beside the flow ([beside]). */
    class Drawn(val graph: Graph, val beside: List<Any?>, /** Its clip or song, null for a picture. */ val file: String?)

    /** ⭐ What a Run reads that no setting of a node holds. [settings]: [RenderSettings.version]; [files]: the files the flow names, as they are now. */
    fun beside(context: android.content.Context, g: Graph, settings: Int, dropped: Int): List<Any?> = listOf(settings, dropped, SelectedModel.id) +
        g.nodes.flatMap { it.params.values }.flatMap { it.split('\n', '|', ';', '"') }.filter { it.startsWith("/") }.sorted()
            .map { File(it).let { f -> Triple(it, f.length(), f.lastModified()) } } + weights(context)

    /**
     * ⭐ Every model, upscaler, LoRA and tool on the phone by size and date: one replaced under its name, deleted or added since is a change,
     * whichever the flow uses. ⚠ Not the small files beside them, which a Run writes itself; nor the date of the engine's, copied at a launch.
     */
    private fun weights(context: android.content.Context): List<Any?> {
        val engine = BackendProcess.runtimeDir(context)
        val small = BackendProcess.embeddingsDir(context)
        return listOf(BackendProcess.modelsDir(context), File(ModelStorage.root(context), "npu"), small, LocalDreamModels.root(), engine).flatMap { d ->
            runCatching {
                d.walkTopDown().maxDepth(4).filter { it.isFile && (d == small || it.length() >= WEIGHTS) }
                    .map { Triple(it.path, it.length(), if (d == engine) 0L else it.lastModified()) }.toList()
            }.getOrDefault(emptyList())
        }.sortedBy { it.first }
    }

    private const val WEIGHTS = 64L * 1024

    /**
     * ⭐ [g] as [r] drew it, or null when a second Run may give something else: a node failed, waited, or left a step out on something the
     * flow does not hold ([NodeRun.repeats]), a picture was finished early, or an Output said something about its own ([ranOn]).
     */
    fun drawn(r: GraphRun, g: Graph, types: Map<String, NodeType>, ranOn: Map<String, String>, detail: (String) -> String?): Graph? {
        if (r.error != null || r.waiting != null || r.runs.any { !it.repeats || (it.outcome != Outcome.RAN && it.outcome != Outcome.CACHED) }) return null
        if (g.nodes.any { n -> FinishNow.mark(n.id) in ranOn || n.type == MediaOutputNode.name && com.abrah.nightmare.canvas.ResultNotes.mark(n.id) in ranOn }) return null
        if (g.nodes.any { n -> types[n.type]?.let { it.cacheable || n.type in SOURCES || n.type == MediaOutputNode.name } != true }) return null
        // ⚠ A picked file read where it lies: what is behind the address can change unseen.
        if (g.nodes.any { n -> n.params.values.any { "content://" in it || "file://" in it } }) return null
        return Graph(g.nodes.map { n ->
            if (!isSampler(n.type)) return@map n
            val told = detail(n.id)
            val rolled = listOfNotNull(
                com.abrah.nightmare.canvas.seedFor(g, n.id) { told.takeIf { _ -> it == n.id } }?.let { "seed" to it },
                com.abrah.nightmare.canvas.fixSeedFor(g, n.id) { told }?.let { com.abrah.nightmare.detail.Detailer.FIX_SEED to it },
                ranOn[variationMark(n.id)]?.takeIf { seedOf(n.params[SdSampler.SUBSEED]) == 0 }?.let { SdSampler.SUBSEED to it },
            )
            n.copy(params = n.params + rolled)
        })
    }

    /** ⭐ A seed a person can unlock is why the result would stay. A flow with none runs as it always did. */
    fun hasLockedSeed(g: Graph): Boolean = g.nodes.any { isSampler(it.type) && !it.params["seed"].isNullOrBlank() && it.params["seed"]?.trim() != "0" }

    /** ⭐ A value left at its default and the same one typed are one setting, and those of a step that is off are none. */
    fun same(a: Graph, b: Graph, types: Map<String, NodeType>): Boolean {
        if (a.nodes.size != b.nodes.size) return false
        return a.nodes.all { n ->
            val m = b.byId[n.id] ?: return false
            n.type == m.type && n.inputs == m.inputs && runCatching { read(n, types) == read(m, types) }.getOrDefault(false)
        }
    }

    private fun read(n: Node, types: Map<String, NodeType>): Map<String, String> {
        val p = types.getValue(n.type).effectiveParams(n).filterKeys { !it.startsWith(BatchParams.PREFIX) }
        return if (n.type == MediaOutputNode.name && !MediaOutputNode.autoUpscales(n)) p - OF_UPSCALE else p
    }

    private val SOURCES = setOf(LoadImageNode.name, com.abrah.nightmare.npu.LoadVideoNode.name)
    private val OF_UPSCALE = setOf(MediaOutputNode.UPSCALER, MediaOutputNode.UPSCALER_MODEL, MediaOutputNode.SCALE, MediaOutputNode.CREATIVITY)
}
