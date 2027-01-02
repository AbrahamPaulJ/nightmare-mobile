package com.abrah.nightmare

import com.abrah.nightmare.canvas.switchingOffFor

/** One empty picture node left out of a run, and the port of [consumer] it fed. */
data class SkippedPicture(val imageNode: String, val consumer: String, val port: String)

/**
 * ⭐⭐ Empty `core.image` nodes that feed ONLY optional pictures are left out of the
 * run with a warning, instead of failing it "no image chosen" (the user's call,
 * 2026-10-08): a sampler's `control` (ControlNet goes to none) and `reference`
 * (IP-Adapter goes to none — [switchingOffFor], the canvas's own rule for an
 * unwired port), and the `image` of a sampler that renders without one —
 * image-to-image then renders from text.
 *
 * ⚠ An inpaint's photo is not optional: there is nothing to repaint. An empty
 * picture that also feeds anything else still fails, by name.
 * ⚠ Pure, and the person's graph is not changed — the run gets the copy.
 */
fun skipEmptyPictures(graph: Graph): Pair<Graph, List<SkippedPicture>> {
    val empties = graph.nodes.filter { it.type == LoadImageNode.name && it.params["uri"].isNullOrBlank() }
    if (empties.isEmpty()) return graph to emptyList()
    var g = graph
    val skipped = mutableListOf<SkippedPicture>()
    for (empty in empties) {
        val reads = graph.nodes.flatMap { n ->
            n.inputs.filterValues { it.node == empty.id }.keys.map { n to it }
        }
        // ⭐ One nothing reads (its wire was deleted, or another picture dragged onto it) has no say in the render: left out,
        // unless it is all there is, where the person ran the picture itself.
        if (reads.isEmpty()) {
            if (graph.nodes.any { it.type != LoadImageNode.name }) g = g.copy(nodes = g.nodes.filterNot { it.id == empty.id })
            continue
        }
        if (!reads.all { (n, port) -> optionalPicture(n.type, port) }) continue
        for ((n, port) in reads) {
            g = g.disconnected(n.id, port).switchingOffFor(n.id, port)
            skipped += SkippedPicture(empty.id, n.id, port)
        }
        g = g.copy(nodes = g.nodes.filterNot { it.id == empty.id })
    }
    return g to skipped
}

/** ⭐ The video nodes the Text and Image to video flows switch between ([HarnessViewModel.setVideoModel]). */
val VIDEO_MODEL_TYPES = setOf("nd.sample", com.abrah.nightmare.npu.WanVideoNode.name, com.abrah.nightmare.npu.WanA14Node.name, com.abrah.nightmare.npu.WanNsfw13Node.name, com.abrah.nightmare.npu.H3Node.name)

private fun optionalPicture(type: String, port: String): Boolean = when (port) {
    SdSampler.CONTROL -> type in IMAGE_SAMPLER_TYPES
    // ⭐ MiniMax H3's too: an empty reference runs FastH3 from the prompt, with the warning, as on a picture model.
    "reference" -> type in IMAGE_SAMPLER_TYPES || type == com.abrah.nightmare.npu.H3Node.name
    // ⚠ Images 3 and 4 of an edit too: an empty one there failed "no image chosen" where the
    // same node wired into `reference` was skipped with a warning.
    in SdSampler.EXTRA_REFS, SnapRef.SECOND -> type in IMAGE_SAMPLER_TYPES
    "image" -> type in IMAGE_SAMPLER_TYPES && type !in INPAINT_TYPES
    // ⭐ A side of a 3D object: it is made from the others.
    in com.abrah.nightmare.three.ObjectNode.Side.entries.map { it.port } -> type == com.abrah.nightmare.three.ObjectNode.name
    else -> false
}
