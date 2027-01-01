package com.abrah.nightmare

/**
 * ⭐⭐ **Which knobs are armed for a sweep, stored ON the node.**
 *
 * ⚠⚠ In the node's params, deliberately (the user's call, 2026-09-10): a saved
 * flow then carries its sweep, sharing a flow shares the sweep, and it survives
 * a restart — all for free, because `WorkflowIo` already round-trips params
 * verbatim. The seed lock works the same way and for the same reason: it IS a
 * param, so there is one copy of the fact.
 *
 * ⚠⚠ The one thing that had to be handled for that to be safe: a `batch:` param
 * is **excluded from the cache key** (`Graph.cacheKey`). It records a RANGE, not
 * a value, and changes nothing about the picture the node renders — so leaving
 * it in the key would make arming a sweep re-render the sampler and everything
 * after it, spending 15 s to change an icon's colour.
 *
 * ⚠ Compose-free and Android-free, like `Batch.kt` and `Framing.kt`: this
 * decides how many renders a person spends, and it is arithmetic with a test.
 */
object BatchParams {

    /** ⚠ A `:` cannot appear in a widget name, so this can never shadow one. */
    const val PREFIX = "batch:"

    /** ⚠⚠ Ten values per knob, a hard cap; the seed's count goes to [MAX_RUNS] ([mostOf]). */
    const val MAX_PER_AXIS = 10

    /** ⭐ The most runs of one batch, two knobs multiplied out (GitHub #245, Abraham 2027-01-02). */
    const val MAX_RUNS = 100

    /** ⭐ How many values [param] takes by itself. */
    fun mostOf(param: String): Int = if (isCount(param)) MAX_RUNS else MAX_PER_AXIS

    /** ⭐ ...and beside [others], the runs the other armed knob makes: no more than [MAX_RUNS] in all. */
    fun mostOf(param: String, others: Int): Int = minOf(mostOf(param), MAX_RUNS / others.coerceAtLeast(1))

    /** ⭐ A count as its slider stops: each up to 20, then fives, and always [most] itself. */
    fun snappedCount(n: Int, most: Int): Int =
        (if (n >= most) most else if (n <= 20) n else n / 5 * 5).coerceIn(MIN_PER_AXIS, most.coerceAtLeast(MIN_PER_AXIS))

    /** ⚠⚠ TWO axes, and [MAX_RUNS] of them multiplied out. A long one asks for its tick first ([BatchHeat]). */
    const val MAX_AXES = 2

    /**
     * ⭐ The params a sweep may vary today.
     *
     * ⚠ A short explicit list rather than "anything numeric". Everything here
     * is a SAMPLER knob: they are what "try a few" means, they all re-run the
     * same node, and none of them touches the context key. ⚠ `scheduler` is in
     * the list and is NOT a range — it is a choice of options, so its control is
     * a multi-select. [isRange] is the test.
     */
    val ALLOWED: Map<String, List<String>> =
        // ⚠ Every SD sampler, not one of them: a sweep offered on SD 1.5 and
        // missing on SDXL would look like a broken screen rather than a rule.
        IMAGE_SAMPLER_TYPES.associateWith { listOf("seed", "steps", "cfg", "denoise", "scheduler") } +
            // ⭐ The video nodes' seed (GitHub #29: "loop a workflow while I go do something else" had no
            // answer for video, the user's pick 2026-10-15). Seed only: a clip's other knobs are its shape.
            (com.abrah.nightmare.WAN_TYPES + "nd.sample").associateWith { listOf("seed") } +
            // ⭐ GitHub #137 (the user's pick 2026-11-21, "one per line"): the prompt node's prompt, a LIST of whole
            // prompts ([isList]), so each picture of a batch takes its own. Not a sampler knob: [canSweep] lets the
            // graph's last prompt node arm it.
            mapOf(LoraNotes.PROMPT_TYPE to listOf(PROMPT))

    /**
     * ⭐⭐ **How a knob is swept, per knob.** This is what makes the popup
     * sliders rather than a text box.
     *
     * ⚠⚠ `step` is the knob's OWN natural increment — the smallest move that
     * means anything for that parameter. `cfg` moves in 0.1, `steps` in whole
     * numbers, `denoise` in 0.05. The popup lets a user make the step BIGGER
     * (in multiples of this) and never smaller: a sweep at 0.01 across cfg's
     * 1..20 is 1900 renders, and the cap would silently refuse it after the
     * typing rather than before.
     *
     * ⚠ `int` decides how a value is written back: a seed or a step count of
     * "3.0" is not a seed or a step count.
     */
    data class Sweep(val min: Double, val max: Double, val step: Double, val int: Boolean)

    /**
     * ⚠ Falls back to the widget's own bounds when a knob is not listed, so a
     * new batchable param works before anyone remembers to add it here — with a
     * step of 1 for an int and a hundredth of the range otherwise.
     */
    fun sweepFor(param: String, widgetMin: Double?, widgetMax: Double?, isInt: Boolean): Sweep =
        when (param) {
            // ⚠ `cfg` 1..20 in tenths: the checkpoint recipes publish 1.5 and
            // 7.5, so halves are not fine enough to land on a model's own value.
            "cfg" -> Sweep(1.0, 20.0, 0.1, false)
            // ⚠ Whole steps only. "12.5 steps" is not a thing the sampler can do.
            // ⚠ Never past the widget's own end (MOSS on the 8 Gen 1 stops at 8, [HexMossKnobs]).
            "steps" -> Sweep(1.0, minOf(STEPS_MAX.toDouble(), widgetMax ?: STEPS_MAX.toDouble()), 1.0, true)
            // ⚠ 0.05 across 0..1: twentieths. Finer than that is below what a
            // denoise visibly changes, and 0..1 by 0.01 is 101 renders.
            "denoise" -> Sweep(0.0, 1.0, 0.05, false)
            // ⚠⚠ **1..100 is a COUNT here, not the seeds themselves.** A seed
            // has no magnitude, so the slider's numbers never meant anything;
            // what the user is choosing is HOW MANY. [BatchSpec.rollSeeds]
            // replaces these values with as many random seeds when the sweep
            // starts, so a second sweep is not the same pictures.
            SEED -> Sweep(1.0, MAX_RUNS.toDouble(), 1.0, true)
            else -> {
                val lo = widgetMin ?: 0.0
                val hi = widgetMax ?: 1.0
                Sweep(lo, hi, if (isInt) 1.0 else ((hi - lo) / 100.0), isInt)
            }
        }

    const val SEED = "seed"

    /**
     * ⚠⚠ **The seed is swept by COUNT, and the count is all the slider
     * means.** Two user reports pulled in opposite directions and the answer
     * has to satisfy both:
     *
     * - 2026-09-10: swept "by count", the values were N placeholder ZEROS that
     *   `runRolled` turned into fresh seeds inside each iteration. Every card
     *   was labelled `seed 0`, so a picture you liked named no seed to pin.
     * - 2026-09-13: swept as the literal range 1..10, the same sweep twice
     *   gives the same ten pictures, which is not what a seed sweep is for.
     *
     * ⇒ [BatchSpec.rollSeeds] rolls real seeds ONCE when the sweep starts and
     * writes them into the axis. Fresh every sweep, and every card labelled
     * with the seed that actually made it.
     *
     * ⚠ This returns true so the UI can say "how many", and nothing else
     * depends on it — the spec grammar and the slider are unchanged.
     */
    fun isCount(param: String) = param == SEED

    /**
     * ⚠⚠ **Two is the smallest sweep.** One value is not a batch — it is the
     * knob's ordinary value with extra ceremony — and allowing it would put a
     * "1 run" batch in the run bar that does exactly what Run already does.
     * The user's call, 2026-09-10.
     */
    const val MIN_PER_AXIS = 2

    fun isBatchable(nodeType: String, param: String): Boolean =
        ALLOWED[nodeType]?.contains(param) == true

    /**
     * ⚠ Three shapes, not two: a numeric RANGE (a from/to/step slider), an
     * option SET (`scheduler`, a multi-select) and a COUNT (`seed`).
     */
    fun isRange(param: String): Boolean = param != "scheduler" && !isList(param)

    const val PROMPT = "prompt"

    /**
     * ⭐ The fourth shape (#137): whole prompts, ONE PER LINE. ⚠ Lines, not commas: a prompt is a comma list itself.
     */
    fun isList(param: String): Boolean = param == PROMPT

    /** ⚠ How far a listed prompt is shown in a one-line readout (the run bar, an armed row, a card's label). */
    fun shown(param: String, values: List<String>): List<String> =
        if (!isList(param)) values
        else values.mapIndexed { i, v -> "${i + 1}. " + if (v.length > PROMPT_BRIEF) v.take(PROMPT_BRIEF).trimEnd() + "…" else v }

    /** ⭐ [shown], joined for one readout: a line each for prompts (a prompt has commas of its own), else commas. */
    fun joined(param: String, values: List<String>): String =
        shown(param, values).joinToString(if (isList(param)) "\n" else ", ")

    /** A non-range spec's values: lines for a [isList] knob, else a comma list. */
    private fun split(param: String, spec: String): List<String> =
        (if (isList(param)) spec.lines() else spec.split(',')).map { it.trim() }.filter { it.isNotEmpty() }

    fun keyFor(param: String) = PREFIX + param

    /**
     * ⭐ A node's params after it became a [type] node (its model is another family's now). An armed sampler sweep
     * holds NAMES, and the names are a family's ([ModelCatalog.schedulersFor]). A name the new family has not is not
     * refused at Run: Anima runs its second sampler for every name but one, a DiT model its default. So as many
     * identical pictures were rendered as there were such names, each labelled with a sampler that did not make it,
     * and the armed row listed them as what would run.
     * ⇒ The names the new family offers stay; fewer than a sweep ([MIN_PER_AXIS]) releases it, as the node's own
     * sampler is replaced when its family has not got it.
     * ⚠ The ranges (steps, CFG, denoise) and the seed count mean the same on any family: they stay.
     */
    fun afterRetype(before: Map<String, String>, type: String, types: Map<String, NodeType>): Map<String, String> {
        // ⚠ A time is for pictures ([TimedRun.fits]).
        val params = if (TimedRun.fits(type) || TimedRun.minutesOf(before[keyFor(SEED)]) == null) before else before - keyFor(SEED)
        val key = keyFor("scheduler")
        val spec = params[key]?.takeIf { it.isNotBlank() } ?: return params
        val offered = types[type]?.widgets?.firstOrNull { it.name == "scheduler" }?.options ?: return params - key
        val kept = split("scheduler", spec).filter { it in offered }
        return if (kept.size >= MIN_PER_AXIS) params + (key to kept.joinToString(",")) else params - key
    }

    /** ⭐ [graph] with no knob armed: the flow of ONE picture of a sweep, whose own values its nodes hold already. */
    fun released(graph: Graph): Graph =
        if (graph.nodes.none { n -> n.params.keys.any { it.startsWith(PREFIX) } }) graph
        else graph.copy(nodes = graph.nodes.map { n -> n.copy(params = n.params.filterKeys { !it.startsWith(PREFIX) }) })

    /** The stored spec for [param] on [node], or null when it is not armed. */
    fun armed(node: Node, param: String): String? =
        node.params[keyFor(param)]?.takeIf { it.isNotBlank() }

    /**
     * Every armed axis on a graph, in graph order. ⚠ Node id, param, values.
     * ⚠⚠ Only knobs [isBatchable] on that node's TYPE: a `batch:` param the inspector draws no toggle
     * for (a node retyped under it, a hand-edited flow) would sweep with nothing on screen to turn it
     * off (GitHub #34).
     */
    fun axesOf(graph: Graph): List<BatchAxis> =
        graph.nodes.flatMap { n ->
            n.params.entries
                .filter { it.key.startsWith(PREFIX) && it.value.isNotBlank() && isBatchable(n.type, it.key.removePrefix(PREFIX)) &&
                    // ⚠ The same trap on one route: MOSS on the 8 Gen 1 draws no CFG or sampler ([HexMossKnobs]).
                    !HexMossKnobs.unread(n, it.key.removePrefix(PREFIX)) }
                .mapNotNull { (k, v) ->
                    val param = k.removePrefix(PREFIX)
                    val values = valuesOf(param, v, n)
                    if (values.isEmpty()) null else BatchAxis(n.id, param, values)
                }
        }

    /**
     * ⚠ The stored string parsed back into values.
     *
     * A range uses [BatchValues]; an option set is a plain comma list, so a
     * scheduler never goes near the range grammar (`dpm..euler` is nonsense).
     */
    fun valuesOf(param: String, spec: String): List<String> {
        val out = if (isRange(param)) BatchValues.parse(spec) else split(param, spec)
        // ⚠ Outside [MIN_PER_AXIS]..[mostOf] is "not a sweep", not a
        // clamped one: silently running two when nine were asked for is worse
        // than refusing and saying why.
        return if (out.size !in MIN_PER_AXIS..mostOf(param)) emptyList() else out
    }

    /** ⭐ ...as [node] renders them, for the run, its count and the armed row alike ([HexMossKnobs.swept]). */
    fun valuesOf(param: String, spec: String, node: Node): List<String> =
        HexMossKnobs.swept(node, param, valuesOf(param, spec)).let { if (it.size < MIN_PER_AXIS) emptyList() else it }

    /**
     * ⭐⭐ Why this spec will not do, or null — the validation the popup shows
     * and the run refuses on.
     *
     * ⚠⚠ Said in the popup rather than at Run. A sweep that is refused after
     * the button is pressed has already made the user wait to be told something
     * that was knowable while they were typing.
     */
    fun refusalFor(param: String, spec: String, alreadyArmed: Int): String? {
        // ⚠⚠ RAW, uncapped. [valuesOf] returns an empty list past the cap, so
        // computing the refusal from it would report "not a list or a range"
        // for eleven perfectly readable values — hiding the one number the
        // user needs in order to fix it. Caught by a test, 2026-09-10.
        val values = if (isRange(param)) BatchValues.parse(spec) else split(param, spec)
        val timed = param == SEED && TimedRun.minutesOf(spec) != null
        return when {
            spec.isBlank() -> null
            timed && alreadyArmed < MAX_AXES -> null
            values.isEmpty() && isRange(param) ->
                "not a list or a range. Try 1, 2, 3 or 1..20 by 2"
            values.size == 1 && !timed -> "one value is not a batch. Pick at least $MIN_PER_AXIS"
            values.isEmpty() -> "pick at least $MIN_PER_AXIS"
            values.size > mostOf(param) ->
                "${values.size} values. At most ${mostOf(param)} per knob" +
                    (if (isRange(param)) ", so widen the step" else "")
            alreadyArmed >= MAX_AXES ->
                "$MAX_AXES knobs can be batched at once. Clear one first"
            else -> null
        }
    }

    /** ⭐ How many knobs are armed, a time ([TimedRun]) among them: it is no axis, it has no values. */
    fun armedCount(graph: Graph): Int = axesOf(graph).size + if (TimedRun.on(graph) != null) 1 else 0

    /** ⚠ Every armed axis multiplied out. 0 when nothing is armed. */
    fun runCount(graph: Graph): Int =
        axesOf(graph).fold(0) { acc, a -> if (acc == 0) a.values.size else acc * a.values.size }
}
