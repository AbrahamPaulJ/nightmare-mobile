package com.abrah.nightmare

import android.content.Context
import kotlin.math.ceil

/**
 * ⭐⭐ When a batch is long enough to want the "I have cooling" tick of a long time ([TimedRun.HOT]): expected to take [LONG_MS] or more
 * (GitHub #245, Abraham 2027-01-02). Expected by what one picture took on this phone with the same model, size and switches; before the first one by the
 * published time of that model ([PUBLISHED]), and with neither there is no tick.
 */
object BatchHeat {
    const val LONG_MS = 20 * 60_000L

    /** One published time: [seconds] for a picture of [pixels] in [steps] steps, or for a clip of [length] seconds. */
    private class Time(val seconds: Double, val steps: Int = 0, val pixels: Int = 1024 * 1024, val length: Double = 0.0)

    /**
     * ⭐ README's table, a Galaxy S25 Ultra (Ideogram 4: `guide/pages/features.md`). ⚠ The app has no factor for a slower chip: there it
     * is too low until the first picture. ⚠ A family that is not here has no published time with its steps.
     */
    private val PUBLISHED = mapOf(
        Family.SD15 to Time(3.3, 20, 512 * 512), Family.SD15_SWAP to Time(3.3, 20, 512 * 512),
        Family.SDXL to Time(25.0, 20), Family.SDXL_SWAP to Time(25.0, 20),
        Family.FLUX2 to Time(21.0, 4), Family.IDEOGRAM46 to Time(28.0, 3), Family.IDEOGRAM to Time(60.0, 8, 768 * 768),
        Family.ANIMA_DIT to Time(29.0, 10), Family.MOSS to Time(42.0, 8), Family.FIBO2 to Time(44.0, 4), Family.ZIMAGE to Time(53.0, 8),
        Family.H3IMAGE to Time(58.0, 6), Family.QWEN21 to Time(60.0, 8), Family.FLUX3 to Time(78.0, 16),
        Family.KREA2 to Time(89.0, 8), Family.KREA2_EDIT to Time(179.0, 8, 768 * 768),
    )
    private val KLEIN_9B = Time(41.0, 4)
    private val NITRO = Time(26.0, 1)
    private val CLIPS = mapOf(
        com.abrah.nightmare.npu.WanVideoNode.name to Time(163.0, pixels = 832 * 480, length = 5.0),
        com.abrah.nightmare.npu.WanFunNode.name to Time(600.0, pixels = 832 * 480, length = 10.0),
        com.abrah.nightmare.npu.WanA14Node.name to Time(540.0, pixels = 832 * 480, length = 2.0),
        com.abrah.nightmare.npu.H3Node.name to Time(336.0, pixels = 384 * 384, length = 3.0),
    )
    /** Kandinsky, by the picture it is given. */
    private val REDRAWN = Time(120.0, pixels = 704 * 704)

    private const val PREFS = "batch_times"

    /** ⭐ How many runs the person ticked "I have cooling" for; a longer batch asks again. ⚠ In memory only and gone with the flow, as [TimedRun.ticked]. */
    @Volatile var ticked: Int? = null

    /** The armed knob whose window Run opens first. */
    data class Ask(val nodeId: String, val param: String)

    fun asks(graph: Graph, hotFrom: Int): Ask? {
        if (TimedRun.on(graph) != null || BatchParams.runCount(graph).let { it < hotFrom || it <= (ticked ?: 0) }) return null
        val axes = BatchParams.axesOf(graph)
        return (axes.firstOrNull { it.param == BatchParams.SEED } ?: axes.maxByOrNull { it.values.size })?.let { Ask(it.nodeId, it.param) }
    }

    /** ⭐ From how many runs on a batch of [graph] asks; [Int.MAX_VALUE] = never. */
    fun hotFrom(context: Context, graph: Graph, types: Map<String, NodeType>): Int {
        val ms = expectedMs(context, graph, types) ?: publishedMs(context, graph, types) ?: return Int.MAX_VALUE
        return ceil(LONG_MS / ms.coerceAtLeast(1.0)).toInt().coerceAtLeast(BatchParams.MIN_PER_AXIS)
    }

    /** ⭐ What one picture of [graph] takes by the published times, its steps, size and length by their share; null = none known. */
    private fun publishedMs(context: Context, graph: Graph, types: Map<String, NodeType>): Double? {
        var drawnPixels = 0
        val times = samplers(graph).mapNotNull { n ->
            val p = paramsOf(n, types)
            val model = modelOf(n, types)
            val t = CLIPS[n.type] ?: when {
                n.type !in IMAGE_SAMPLER_TYPES -> null
                model == "nitrofusion2" -> NITRO
                else -> ModelCatalog.byId(model)?.family?.let { f -> if (f == Family.FLUX2 && "9b" in model.lowercase()) KLEIN_9B else PUBLISHED[f] }
            } ?: return@mapNotNull null
            val pixels = ((p["width"]?.toIntOrNull() ?: 0) * (p["height"]?.toIntOrNull() ?: 0)).takeIf { it > 0 } ?: t.pixels
            if (n.type in IMAGE_SAMPLER_TYPES) drawnPixels = pixels
            val steps = stepsOf(n, graph, types)
            val length = if (n.type == com.abrah.nightmare.npu.WanFunNode.name) com.abrah.nightmare.npu.WanFun.windowOf(p).let { it.second - it.first }
                else (p["seconds"]?.toDoubleOrNull() ?: t.length) * (p[com.abrah.nightmare.npu.WanParts.PARTS]?.toIntOrNull() ?: 1).coerceAtLeast(1)
            t.seconds * pixels / t.pixels * (if (t.steps > 0 && steps > 0) steps / t.steps else 1.0) *
                // ⚠ The DiT families' published times are at CFG 1; above it each step draws twice.
                (if (n.type in IMAGE_SAMPLER_TYPES && ModelCatalog.byId(model)?.isDit == true && cfgTwice(n, graph, types)) 2.0 else 1.0) * (if (t.length > 0 && length > 0) length / t.length else 1.0)
        }
        if (times.isEmpty()) return null
        val redrawn = if (drawnPixels > 0 && slowUpscale(context, graph)) REDRAWN.seconds * drawnPixels / REDRAWN.pixels else 0.0
        return (times.sum() + redrawn) * 1000
    }

    /** ⭐ A Run of [graph] made its picture in [ms]. ⚠ The graph as it ran: a batch over the steps teaches by each picture's own. */
    fun record(context: Context, graph: Graph, types: Map<String, NodeType>, ms: Long) {
        if (ms <= 0 || samplers(graph).isEmpty()) return
        prefs(context).edit().putString(keyOf(context, graph, types), "$ms,${stepsOf(graph, types)}").apply()
    }

    /** What one picture of [graph] is expected to take, or null when none like it was made here. ⚠ Other steps, Denoise and motion length: by their share. */
    internal fun expectedMs(context: Context, graph: Graph, types: Map<String, NodeType>): Double? {
        val (ms, steps) = prefs(context).getString(keyOf(context, graph, types), null)?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 } ?: return null
        val now = stepsOf(graph, types)
        return if (steps > 0 && now > 0) ms * now / steps else ms
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun samplers(graph: Graph) = graph.nodes.filter { it.type in SAMPLER_TYPES }

    private fun paramsOf(n: Node, types: Map<String, NodeType>) = types[n.type]?.effectiveParams(n) ?: n.params

    private fun modelOf(n: Node, types: Map<String, NodeType>): String =
        paramsOf(n, types)["model"]?.takeIf { it.isNotBlank() } ?: if (n.type in IMAGE_SAMPLER_TYPES) SelectedModel.id else n.type

    /** ⚠ By the model behind the button ([UpscalerChoice.resolve]): Settings may change it. */
    private fun upscalerOf(context: Context, n: Node) = UpscalerChoice.resolve(context, MediaOutputNode.effectiveParams(n)[MediaOutputNode.UPSCALER].orEmpty())

    private fun slowUpscale(context: Context, graph: Graph) = graph.nodes.any { n -> MediaOutputNode.autoUpscales(n) && upscalerOf(context, n)?.diffusion == true }

    /** ⭐ The steps of one picture, every sampler's together. */
    private fun stepsOf(graph: Graph, types: Map<String, NodeType>): Double = samplers(graph).sumOf { stepsOf(it, graph, types) }

    /**
     * ⭐ …one sampler's: the steps it really runs, Denoise's share of them where a picture is wired to start from. ⚠ An edit's too:
     * below 1 the engine starts from the picture there as well and leaves out the same steps (`PipelineDit.hpp`). ⚠ Motion transfer has no steps: the seconds of its window stand for them.
     */
    private fun stepsOf(n: Node, graph: Graph, types: Map<String, NodeType>): Double {
        if (n.type == com.abrah.nightmare.npu.WanFunNode.name) return com.abrah.nightmare.npu.WanFun.windowOf(paramsOf(n, types)).let { it.second - it.first }
        val steps = valuesOf(n, "steps", graph, types).ifEmpty { return 0.0 }.average()
        return if ("image" in n.inputs) steps * (valuesOf(n, "denoise", graph, types).ifEmpty { listOf(1.0) }.average()).coerceIn(0.05, 1.0) else steps
    }

    /** ⭐ What [param] is set to on [n]: the armed values, or its one. */
    private fun valuesOf(n: Node, param: String, graph: Graph, types: Map<String, NodeType>): List<Double> =
        BatchParams.axesOf(graph).firstOrNull { it.nodeId == n.id && it.param == param }?.values?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.isNotEmpty() }
            ?: listOfNotNull(paramsOf(n, types)[param]?.toDoubleOrNull())

    /** ⭐ CFG above 1 draws each step twice; of an armed CFG one value above it counts for all. */
    private fun cfgTwice(n: Node, graph: Graph, types: Map<String, NodeType>) = valuesOf(n, "cfg", graph, types).any { it > 1.0 }

    /** ⚠ What changes the look and not the time. */
    private val NOT_TIME = setOf("seed", "steps", "scheduler", SdSampler.SUBSEED, com.abrah.nightmare.detail.Detailer.FIX_SEED, MediaOutputNode.AUTOSAVE)

    /** ⭐ What the time of a picture hangs on: each sampler's model, size, counts and switches, its wires, whether CFG draws twice, and the Output's upscale. */
    private fun keyOf(context: Context, graph: Graph, types: Map<String, NodeType>): String = graph.nodes.mapNotNull { n ->
        if (MediaOutputNode.autoUpscales(n)) {
            return@mapNotNull "up:${upscalerOf(context, n)?.id}:${MediaOutputNode.effectiveParams(n)[MediaOutputNode.SCALE]}"
        }
        if (n.type !in SAMPLER_TYPES) return@mapNotNull null
        val p = paramsOf(n, types)
        val set = types[n.type]?.widgets.orEmpty()
            .filter { it.name !in NOT_TIME && (it.type == "int" || it.type == "bool" || it.options != null) }
            .mapNotNull { w -> p[w.name]?.let { "${w.name}=$it" } }
        (listOf(n.type, modelOf(n, types), "${p["width"]}x${p["height"]}", "in${n.inputs.size}", "cfg${cfgTwice(n, graph, types)}") + set).joinToString(";")
    }.sorted().joinToString("|")
}

/** ⭐ What the batch windows ask of the whole flow: the other armed knob, and from how many runs on it wants its tick. */
internal class BatchRoom(val graph: () -> Graph, val hotFrom: (Graph) -> Int)

internal val LocalBatchRoom = androidx.compose.runtime.staticCompositionLocalOf<BatchRoom?> { null }
