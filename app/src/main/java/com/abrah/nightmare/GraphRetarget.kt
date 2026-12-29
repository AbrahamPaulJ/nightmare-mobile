package com.abrah.nightmare

import com.abrah.nightmare.canvas.droppingLostPictures

/**
 * ⭐⭐ [graph] pointed at [spec] — every context-key knob rewritten ([contextKeyRetarget]) and
 * every sampler of ANOTHER family retyped to [spec]'s own ([SdSampler.typeFor]). The ONE
 * implementation: the canvas's model switch (`HarnessViewModel.retargetCanvas`) and the API's
 * `model` override both call it.
 */
fun retargetedGraph(graph: Graph, types: Map<String, NodeType>, spec: ModelSpec, res: Res = spec.native): Graph {
    val changes = contextKeyRetarget(graph, types, spec, res)
    if (changes.isEmpty()) return graph
    val moved = Graph(
        graph.nodes.map { n ->
            val p = changes[n.id] ?: return@map n
            val sampler = types[n.type] as? SdSampler
            val newType = if (sampler != null && sampler.family != spec.family) {
                SdSampler.typeFor(spec.family, sampler.inpaint)
            } else {
                n.type
            }
            if (newType == n.type) return@map n.copy(params = n.params + p)
            // ⭐ Audit A03-4: as a per-node swap does (`applyNodeModel`). A DiT's size is not in its launch key, so
            // [contextKeyRetarget] left 1024x1024 on an SD 1.5 node, which cannot launch at it; and a wire into a port
            // the new type has not (`reference`) stayed on the node, undrawn.
            val to = types[newType]
            val size = if (to?.widgets?.any { it.name == "width" && it.contextKey } == true) {
                mapOf("width" to res.width.toString(), "height" to res.height.toString())
            } else emptyMap()
            val ports = to?.inputs?.map { it.name }?.toSet()
            // ⚠ …and an armed sweep of samplers keeps the names the new family has ([BatchParams.afterRetype]).
            val params = BatchParams.afterRetype(n.params + p + size, newType, types)
            n.copy(type = newType, params = params, inputs = if (ports == null) n.inputs else n.inputs.filterKeys { it in ports })
        },
    ).droppingLostPictures(graph)
    // ⭐ Pose left with the model gives back what it took ([AnimaPose.left]): the API comes this way, with no canvas edit after it.
    return moved.copy(nodes = moved.nodes.map { AnimaPose.left(graph.byId[it.id], it) })
}
