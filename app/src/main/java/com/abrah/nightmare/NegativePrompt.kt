package com.abrah.nightmare

import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.npu.VideoGate

/**
 * ⭐ Who reads a negative prompt (the user, 2026-12-28: "Hide it there"): the box is shown only where something it feeds does.
 * What was typed stays in the flow, so it is back with a model that reads it.
 *
 * ⚠ A model that starts at CFG 1 and reads it above that keeps its box: only what can NEVER read one is here.
 */
internal object NegativePrompt {

    /**
     * ⚠ By what the node IS, on any phone, so a kept result can be asked too: every clip is made at a fixed CFG 1
     * ([Backend.video]), Neodragon and Music take none, a background remover's instruction is fixed ([ModelSpec.matte]).
     */
    fun neverReads(node: Node): Boolean =
        node.type in WAN_TYPES || node.type == VideoGate.VIDEO_TYPE || node.type == MusicNode.name || node.type == com.abrah.nightmare.three.ObjectNode.name ||
            (node.type in IMAGE_SAMPLER_TYPES && ModelCatalog.byId(node.params["model"].orEmpty())?.matte == true)

    /**
     * ⭐ Nothing prompt node [promptId] feeds reads its negative. One reader is enough to keep it: Text to video (14B) has its
     * picture model. [hexMoss] = made by the 8 Gen 1's MOSS runner: this phone's route, or a kept picture's own mark.
     */
    fun unread(graph: Graph, promptId: String, hexMoss: (Node) -> Boolean = HexMossKnobs::on): Boolean =
        graph.nodes.filter { n -> n.inputs.values.any { it.node == promptId } }
            .let { fed -> fed.isNotEmpty() && fed.all { neverReads(it) || hexMoss(it) } }
}
