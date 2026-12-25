package com.abrah.nightmare.canvas

import com.abrah.nightmare.AddObjects
import com.abrah.nightmare.LoadImageNode
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.npu.LoadVideoNode

/**
 * ⭐⭐ The params that hold the ADDRESS of a picture, video or song on this phone (a content URI or a path), on any node:
 * a sampler's picked ControlNet, IP-Adapter and mask pictures and the photos objects were cut from. The image and video
 * nodes' `uri` and Music's Cover are by node type ([sourceParams]).
 */
internal val SOURCE_PARAMS: Set<String> = setOf(
    SdSampler.CONTROL_IMAGE, SdSampler.IP_IMAGE, SdSampler.MASK_IMAGE,
    AddObjects.PARAM, AddObjects.ORIGINAL,
)

/** ⭐ The params of [n] that name a picked file: the ONE list, for an export ([withoutSources]) and the API's own check. */
internal fun sourceParams(n: Node): Set<String> = when (n.type) {
    LoadImageNode.name -> SOURCE_PARAMS + "uri" + LoadImageNode.DRAWING
    LoadVideoNode.name -> SOURCE_PARAMS + "uri"
    MusicNode.name -> SOURCE_PARAMS + MusicNode.COVER
    else -> SOURCE_PARAMS
}

/**
 * ⭐⭐ This flow as it LEAVES the app: no address of a source photo, video or song (review media-saving-5, the owner,
 * 2026-12-24). A file picked through Files has its folder and name in its address, and the flow goes out inside every
 * saved and shared picture. No other phone can open the address, so its picture node opens empty there, as before.
 * ⚠ Only for a copy that goes out: the canvas, the saved flows and Results keep theirs, or nothing would render again.
 * ⚠ Placed objects keep their masks and places, without the photo each was cut from.
 */
internal fun Workflow.withoutSources(): Workflow = copy(
    graph = graph.copy(
        nodes = graph.nodes.map { n ->
            val held = sourceParams(n).filter { !n.params[it].isNullOrBlank() }
            if (held.isEmpty()) n else n.copy(
                params = n.params + held.associateWith { k ->
                    if (k == AddObjects.PARAM || k == AddObjects.ORIGINAL) AddObjects.withoutSources(n.params.getValue(k)) else ""
                },
            )
        },
    ),
)

/** ⭐ [toJson] for a flow that leaves the app: a share, a flow file, a picture's own chunk ([withoutSources]). */
internal fun Workflow.toSharedJson(types: Map<String, NodeType>, view: SavedView? = null): String =
    withoutSources().toJson(types, view)
