package com.abrah.nightmare

import android.content.Context
import kotlin.math.ceil

/**
 * ⭐⭐ When a batch is long enough to want the "I have cooling" tick of a long time ([TimedRun.HOT]): expected to take [LONG_MS] or more
 * (GitHub #245, Abraham 2027-01-02). Expected by what one picture took on this phone with the same model, size and switches.
 */
object BatchHeat {
    const val LONG_MS = 20 * 60_000L

    /** ⭐ With no time known yet, a model that is neither [HEAVY] nor SD 1.5 asks above this many. */
    const val FREE = 10

    /**
     * ⭐ With no time known yet these ask from two pictures on. ⚠ By measurement: about a minute a picture or more on the fastest phone timed,
     * at least in one of the family's models (README's table, `guide/pages/features.md`). Anima, MOSS, FLUX.2 and Z-Image are under it.
     */
    private val HEAVY = setOf(
        Family.FLUX1, Family.FLUX3, Family.QWEN21, Family.KREA2, Family.KREA2_EDIT, Family.IDEOGRAM, Family.FIBO2, Family.H3IMAGE, Family.WAN,
    )
    private val LIGHT = setOf(Family.SD15, Family.SD15_SWAP)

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
        val samplers = samplers(graph).ifEmpty { return Int.MAX_VALUE }
        expectedMs(context, graph, types)?.let { return ceil(LONG_MS / it.coerceAtLeast(1.0)).toInt().coerceAtLeast(BatchParams.MIN_PER_AXIS) }
        val families = samplers.map { if (it.type in WAN_TYPES) Family.WAN else ModelCatalog.byId(modelOf(it, types))?.family }
        return when {
            families.any { it in HEAVY } || slowUpscale(context, graph) -> BatchParams.MIN_PER_AXIS
            families.all { it in LIGHT } -> Int.MAX_VALUE
            else -> FREE + 1
        }
    }

    /** ⭐ A Run of [graph] made its picture in [ms]. ⚠ The graph as it ran: a batch over the steps teaches by each picture's own. */
    fun record(context: Context, graph: Graph, types: Map<String, NodeType>, ms: Long) {
        if (ms <= 0 || samplers(graph).isEmpty()) return
        prefs(context).edit().putString(keyOf(context, graph, types), "$ms,${stepsOf(graph, types)}").apply()
    }

    /** What one picture of [graph] is expected to take, or null when none like it was made here. ⚠ Other steps: by their share. */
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

    /** ⭐ The steps of one picture, every sampler's together; over an armed Steps their middle. */
    private fun stepsOf(graph: Graph, types: Map<String, NodeType>): Double {
        val axes = BatchParams.axesOf(graph)
        return samplers(graph).sumOf { n ->
            axes.firstOrNull { it.nodeId == n.id && it.param == "steps" }?.values?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.isNotEmpty() }?.average()
                ?: paramsOf(n, types)["steps"]?.toDoubleOrNull() ?: 0.0
        }
    }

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
        (listOf(n.type, modelOf(n, types), "${p["width"]}x${p["height"]}", "in${n.inputs.size}", "cfg${(p["cfg"]?.toDoubleOrNull() ?: 1.0) > 1.0}") + set).joinToString(";")
    }.sorted().joinToString("|")
}

/** ⭐ What the batch windows ask of the whole flow: the other armed knob, and from how many runs on it wants its tick. */
internal class BatchRoom(val graph: () -> Graph, val hotFrom: (Graph) -> Int)

internal val LocalBatchRoom = androidx.compose.runtime.staticCompositionLocalOf<BatchRoom?> { null }
