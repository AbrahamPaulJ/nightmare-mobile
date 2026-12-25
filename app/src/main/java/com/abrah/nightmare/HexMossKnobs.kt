package com.abrah.nightmare

/**
 * ⭐ GitHub #217: what a MOSS picture on HexAnima's 8 Gen 1 route reads. `mossrun` takes the prompt, the size, the seed and the
 * steps, nothing else (`dit/110`: `gen IDS H W SEED STEPS OUT`): its sampler is fixed, it has no CFG and so no negative
 * prompt, and its pack holds the codes of [STEPS] steps. A control that does nothing is not shown (the user), so the page
 * hides those and ends the steps there.
 *
 * ⚠ Per NODE, not per model: the same MOSS on the same phone reads all of them once it takes our own engine: a picture or a
 * mask going in, Fix faces, a GPU or CPU pick, the route switched off ([SdSampler.onHexMoss]). The values stay in the flow,
 * so they are back when the route is not taken.
 */
internal object HexMossKnobs {

    /** The steps the pack is made for (lodestones' DMD): the runner cuts a higher number to it. */
    const val STEPS = 8

    /**
     * ⭐ GitHub #222: a picture at 7 steps comes out soft with a woven pattern over it, with both of the author's adapters (2 prompts,
     * 2 seeds, 2026-12-25), where 6 and 8 are clean. Not offered, and a kept 7 runs as 8 ([settled]). The cause is not known.
     */
    const val NOT_OFFERED = 7

    private val UNREAD = setOf("scheduler", "cfg", SdSampler.SHIFT)

    fun on(node: Node): Boolean = (NODE_TYPES[node.type] as? SdSampler)?.onHexMoss(node) == true

    fun unread(node: Node, name: String): Boolean = name in UNREAD && on(node)

    /** [widgets] with the steps ending at [STEPS] and without [NOT_OFFERED] on the route: the slider, and the sweep dialog made from it. */
    fun capped(node: Node, widgets: List<Widget>): List<Widget> = capping(node, widgets.map { w ->
        // ⭐ The number shown is the one that runs ([ownDefault]).
        ownDefault(w, node).let { if (it == w.default) w else w.copy(default = it) }
    })

    private fun capping(node: Node, widgets: List<Widget>): List<Widget> =
        if (!on(node)) widgets else widgets.map { if (it.name == "steps") it.copy(max = STEPS.toDouble(), cutsPastMax = true, skips = NOT_OFFERED) else it }

    /** ⭐ What the API and the agent are told [node] takes: [capped], without the knobs nothing reads. */
    fun offered(graph: Graph, node: Node, widgets: List<Widget>): List<Widget> =
        capped(node, widgets).filterNot { unread(node, it.name) || (it.name == "negative" && negativeUnread(graph, node.id)) }

    /** ⭐ Everything prompt node [promptId] feeds is a MOSS on the route ([made]), so nobody reads its negative prompt. */
    fun negativeUnread(graph: Graph, promptId: String, made: (Node) -> Boolean = ::on): Boolean =
        graph.nodes.filter { n -> n.inputs.values.any { it.node == promptId } }.let { fed -> fed.isNotEmpty() && fed.all(made) }

    /**
     * ⭐ [graph] as a run starts it: a kept [NOT_OFFERED] is written as [STEPS] in the flow itself, so the picture's records say 8.
     * ⚠ Never in [told]: a picture made with 7 before this rule must go on saying 7. The same graph when there is nothing to change.
     */
    fun settled(graph: Graph): Graph {
        fun kept7(n: Node) = n.params["steps"]?.trim()?.toIntOrNull() == NOT_OFFERED && on(n)
        return if (graph.nodes.none(::kept7)) graph
        else graph.copy(nodes = graph.nodes.map { if (kept7(it)) it.copy(params = it.params + ("steps" to STEPS.toString())) else it })
    }

    /** ⚠ Pure: a steps sweep as the runner makes it: past [STEPS], and at [NOT_OFFERED], it is the [STEPS] picture, so once is enough. */
    fun swept(node: Node, param: String, values: List<String>): List<String> =
        if (param != "steps" || !on(node)) values
        else values.map { v -> if ((v.toDoubleOrNull() ?: 0.0) >= NOT_OFFERED) STEPS.toString() else v }.distinct()

    // ---- what a picture's own records say ---------------------------------------------------------------------------

    /** ⭐ The process that is running makes [modelId]'s pictures with the runner: what was LAUNCHED, not what was picked. */
    fun ran(modelId: String): Boolean = BackendProcess.launchedHexMoss && BackendProcess.launched?.modelId == modelId

    /**
     * ⭐ The mark a run leaves beside where sampler [id] ran ([com.abrah.nightmare.canvas.Result.ranOn]), kept with the picture
     * and in its PNG. ⚠ Never [on] for a kept picture: that asks THIS phone, and the picture may be from another one.
     */
    fun mark(id: String): String = "$id#hexmoss"

    fun marked(ranOn: Map<String, String>, id: String): Boolean = mark(id) in ranOn

    /** ⚠ Pure: a sampler's or prompt's [params] as its records may name them: what the runner did not read is left out. */
    fun told(params: Map<String, String>, runner: Boolean): Map<String, String> =
        if (!runner) params else params.filterKeys { it !in UNREAD && it != "negative" }
            .mapValues { (k, v) -> if (k == "steps" && (v.toIntOrNull() ?: 0) > STEPS) STEPS.toString() else v }
}
