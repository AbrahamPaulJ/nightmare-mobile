package com.abrah.nightmare.canvas

import com.abrah.nightmare.IpAdapter
import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.SwapInputs

/**
 * ⭐⭐⭐ **An SD 1.5 Swap node's ControlNet and IP-Adapter pictures are NODES on
 * the canvas, wired in** — the user's call, 2026-10-01: *"auto wire image to
 * control dot of sampler if control img is enabled inside node inspector. same
 * for ipadapter img, show it as img input wired to the sampler. if user wants to
 * use different control image, they can change it from canvas view or within the
 * node inspector."*
 *
 * Until then a picture picked in the ControlNet or IP-Adapter tile was a hidden
 * PARAM ([SdSampler.CONTROL_IMAGE] / [SdSampler.IP_IMAGE]) — invisible on the
 * canvas, and the photo that silently became the control picture was never
 * drawn as one. ⇒ Every inspector edit passes through [swapWired], so the tile,
 * the canvas and anything added later share ONE set of rules:
 *
 * | edit | effect |
 * |---|---|
 * | ControlNet none → a type | the sampler's `image` source is wired into `control` too (img2img); with none, a NEW image node is |
 * | a type → none, or the control picture deleted | ⭐ one and the same (the user, 2026-12-28): ControlNet is off exactly when it has no picture. The type goes to none, the `control` wire goes, and its image node with it unless something else reads it (the img2img photo stays) |
 * | IP-Adapter none → an adapter | always a NEW image node into `reference` (a reference is almost never the source photo) |
 * | an adapter → none, or its picture deleted | as ControlNet, for `reference` ([ipOff]): no None chip, off exactly when it has no picture (the user, 2026-12-28) |
 * | a picture picked in a tile | written INTO the wired image node when nothing else reads it; when it is SHARED — the img2img photo, or one node wired into both `control` and `reference` — a new node is wired in instead, so changing one never changes the other (2026-10-01) |
 * | any rewire | an image node left reading into nothing is removed — the executor runs every node |
 *
 * ⚠ The picked-picture params are emptied once a node holds the picture: one
 * place per fact. They are still READ by the sampler, so a flow saved before
 * this renders as it did.
 */
internal fun CanvasState.swapWired(nodeId: String, name: String, value: String, before: CanvasState): CanvasState {
    val node = workflow.graph.byId[nodeId] ?: return this
    if (!SdSampler.hasControlNet(node.type)) return this
    val was = before.workflow.graph.byId[nodeId]?.params
    return when (name) {
        SdSampler.CONTROLNET -> {
            val off = value.ifBlank { SwapInputs.NONE } == SwapInputs.NONE
            val wasOff = was?.get(SdSampler.CONTROLNET).orEmpty().ifBlank { SwapInputs.NONE } == SwapInputs.NONE
            when {
                off -> controlOff(nodeId)
                !off && wasOff && node.inputs[SdSampler.CONTROL] == null -> {
                    val photo = node.inputs["image"]?.node
                    if (photo != null) {
                        copy(workflow = workflow.copy(graph = workflow.graph.connected(nodeId, SdSampler.CONTROL, photo)))
                    } else {
                        withPictureNode(nodeId, SdSampler.CONTROL, "control", node.params[SdSampler.CONTROL_IMAGE].orEmpty())
                            .clearingParam(nodeId, SdSampler.CONTROL_IMAGE)
                    }
                }
                else -> this
            }
        }
        SdSampler.IP_ADAPTER -> {
            val off = value == IpAdapter.NONE
            val wasOff = was?.get(SdSampler.IP_ADAPTER) == IpAdapter.NONE
            when {
                off -> ipOff(nodeId)
                !off && wasOff && node.inputs["reference"] == null ->
                    withPictureNode(nodeId, "reference", "ipadapter", node.params[SdSampler.IP_IMAGE].orEmpty())
                        .clearingParam(nodeId, SdSampler.IP_IMAGE)
                else -> this
            }
        }
        SdSampler.CONTROL_IMAGE -> picked(nodeId, SdSampler.CONTROL, "control", SdSampler.CONTROL_IMAGE, value)
        SdSampler.IP_IMAGE -> picked(nodeId, "reference", "ipadapter", SdSampler.IP_IMAGE, value)
        else -> this
    }
}

/**
 * A picture picked (or removed) in a tile — see the table. ⚠ Never written into
 * a node anything else reads: the img2img photo, or the other tile's picture.
 */
private fun CanvasState.picked(nodeId: String, port: String, base: String, param: String, uri: String): CanvasState {
    val node = workflow.graph.byId[nodeId] ?: return this
    val wiredId = node.inputs[port]?.node
    val wired = wiredId?.let { workflow.graph.byId[it] }
    val own = wired != null && wired.type == "core.image" && !readElsewhere(wiredId!!, nodeId, port)
    if (uri.isBlank() && port == SdSampler.CONTROL) return controlOff(nodeId)
    if (uri.isBlank()) return ipOff(nodeId)
    val placed = if (own) setParam(wiredId!!, "uri", uri)
    else withPictureNode(nodeId, port, base, uri).droppingOrphan(wiredId)
    return placed.clearingParam(nodeId, param)
}

/**
 * ⭐⭐ ControlNet off, whichever way it is asked: the type at none, no wire, no picture of its own, and no crop left for the
 * next one. ⚠ Also a node whose type is none already but which still holds a wire (a Reset): a wire that does nothing.
 */
internal fun CanvasState.controlOff(nodeId: String): CanvasState {
    val out = unwire(nodeId, SdSampler.CONTROL, dropNode = true)
    val drop = setOf(SdSampler.CTL_X, SdSampler.CTL_Y, SdSampler.CTL_W, SdSampler.CTL_H)
    val g = out.workflow.graph
    return out.copy(workflow = out.workflow.copy(graph = g.copy(nodes = g.nodes.map { n ->
        if (n.id != nodeId) n
        else n.copy(params = n.params - drop + (SdSampler.CONTROLNET to SwapInputs.NONE) + (if (SdSampler.CONTROL_IMAGE in n.params) mapOf(SdSampler.CONTROL_IMAGE to "") else emptyMap()))
    })))
}

/** ⭐⭐ [controlOff] for a Swap node's IP-Adapter: `reference` unwired, its picture node and crop gone. ⚠ On Anima that port is a character. */
internal fun CanvasState.ipOff(nodeId: String): CanvasState {
    if (workflow.graph.byId[nodeId]?.let { SdSampler.isSwapType(it.type) } != true) return this
    val out = unwire(nodeId, "reference", dropNode = true)
    val g = out.workflow.graph
    return out.copy(workflow = out.workflow.copy(graph = g.copy(nodes = g.nodes.map { n ->
        if (n.id != nodeId) n
        else n.copy(params = n.params - REF_CROP + (SdSampler.IP_ADAPTER to IpAdapter.NONE) + (if (SdSampler.IP_IMAGE in n.params) mapOf(SdSampler.IP_IMAGE to "") else emptyMap()))
    })))
}

/**
 * ⭐ A flow as it is opened: a ControlNet type or an IP-Adapter with no picture is off, and its empty picture node goes. ⚠ Not where the photo is the
 * control picture and only the photo is missing: that one is waiting for its photo.
 */
internal fun Workflow.withoutEmptyControl(): Workflow {
    var s = CanvasState(this)
    for (n in graph.nodes) {
        val ip = n.inputs["reference"]?.node?.let { graph.byId[it] }
        if (SdSampler.isSwapType(n.type) && ip?.type == "core.image" && ip.params["uri"].isNullOrBlank()) s = s.ipOff(n.id)
        if (!SdSampler.hasControlNet(n.type) || n.params[SdSampler.CONTROLNET].orEmpty().ifBlank { SwapInputs.NONE } == SwapInputs.NONE) continue
        val photo = n.inputs["image"]?.node
        val from = n.inputs[SdSampler.CONTROL]?.node
        val src = from?.let { graph.byId[it] }
        val empty = if (from == null) photo == null && n.params[SdSampler.CONTROL_IMAGE].isNullOrBlank()
        else from != photo && src?.type == "core.image" && src.params["uri"].isNullOrBlank()
        if (empty) s = s.controlOff(n.id)
    }
    return if (s.workflow.graph == graph) this else s.workflow
}

/**
 * ⭐ After a sampler changed to a type without some of its ports: the picture nodes only those ports read. A ControlNet's goes with
 * its wire and its type goes to none, as when it is switched off; any other goes when it is empty. ⚠ Left behind, an empty one
 * failed the next run, "no image chosen", with nothing on the screen to explain it.
 */
internal fun com.abrah.nightmare.Graph.droppingLostPictures(before: com.abrah.nightmare.Graph): com.abrah.nightmare.Graph {
    var g = this
    for (old in before.nodes) for ((port, src) in old.inputs) {
        val now = g.byId[old.id] ?: continue
        if (now.type == old.type) continue
        // ⭐ `reference` is IP-Adapter's picture on a Swap model, and a character or an edit's picture elsewhere: never one for the other.
        val meaning = port == "reference" && SdSampler.isSwapType(old.type) != SdSampler.isSwapType(now.type)
        if (port in now.inputs && !meaning) continue
        if (meaning) {
            g = g.disconnected(old.id, port)
            g = g.copy(nodes = g.nodes.map { n ->
                if (n.id != old.id) n
                else n.copy(params = n.params - REF_CROP + (if (SdSampler.isSwapType(n.type)) mapOf(SdSampler.IP_ADAPTER to IpAdapter.NONE) else emptyMap()))
            })
        }
        val control = port == SdSampler.CONTROL && SdSampler.hasControlNet(old.type)
        if (control && SdSampler.CONTROLNET in now.params) g = g.withParam(old.id, SdSampler.CONTROLNET, SwapInputs.NONE)
        val picture = g.byId[src.node]?.takeIf { it.type == "core.image" } ?: continue
        if (g.nodes.any { n -> n.inputs.values.any { it.node == picture.id } }) continue
        if (control || meaning || picture.params["uri"].isNullOrBlank()) g = g.without(picture.id)
    }
    // ⭐ A Swap model's canny, or its pose from a photo, becomes depth on Anima, which takes a photo no other way ([SwapInputs.offeredFor]).
    for (old in before.nodes) {
        val now = g.byId[old.id] ?: continue
        if (!SdSampler.isSwapType(old.type) || SdSampler.isSwapType(now.type) || !SdSampler.hasControlNet(now.type)) continue
        if (now.params[SdSampler.CONTROLNET] !in listOf(SwapInputs.OPENPOSE, SwapInputs.CANNY)) continue
        val uri = now.inputs[SdSampler.CONTROL]?.node?.let { g.byId[it] }?.params?.get("uri") ?: now.params[SdSampler.CONTROL_IMAGE]
        if (!isReadyPose(uri.orEmpty())) g = g.withParam(now.id, SdSampler.CONTROLNET, SwapInputs.DEPTH)
    }
    return g
}

/**
 * ⭐ A picture node emptied on its own page, or on the canvas: the tool that read it is off, as from its tile. ⚠ Left on without a
 * picture, Run asked for its download and then rendered without it, and Info listed it all the same.
 */
internal fun CanvasState.offWhereEmptied(before: CanvasState): CanvasState {
    var s = this
    for (n in workflow.graph.nodes) {
        if (n.type != "core.image" || !n.params["uri"].isNullOrBlank() || before.workflow.graph.byId[n.id]?.params?.get("uri").isNullOrBlank()) continue
        for (reader in workflow.graph.nodes) {
            // ⚠ The photo itself, read by ControlNet too, is waiting for its next picture.
            if (reader.inputs["image"]?.node == n.id) continue
            if (reader.inputs[SdSampler.CONTROL]?.node == n.id && SdSampler.hasControlNet(reader.type)) s = s.controlOff(reader.id)
            if (reader.inputs["reference"]?.node == n.id) s = s.ipOff(reader.id)
            if (s.editing != null && s.editing !in s.workflow.graph.byId) s = s.copy(editing = reader.id)
        }
    }
    return s
}

/**
 * ⭐ Another flow of the same model ([com.abrah.nightmare.HarnessViewModel.swapFlow]): ControlNet, IP-Adapter and Anima's character go
 * along, with their pictures and crops, from [from] in [old] to [toId] here. ⚠ Not a ready pose into a flow with a photo ([readyPosesFor]).
 */
internal fun CanvasState.carryingTools(from: Node, old: com.abrah.nightmare.Graph, toId: String): CanvasState {
    val to = workflow.graph.byId[toId] ?: return this
    if (!SdSampler.hasControlNet(from.type) || !SdSampler.hasControlNet(to.type) || SdSampler.isSwapType(from.type) != SdSampler.isSwapType(to.type)) return this
    var s = this
    fun set(name: String, value: String) { val b = s; s = s.setParam(toId, name, value).swapWired(toId, name, value, b) }
    fun copy(names: Collection<String>) { s = s.setParams(toId, from.params.filterKeys { it in names }) }
    fun uriAt(port: String, param: String) = from.inputs[port]?.node?.let { old.byId[it] }?.params?.get("uri") ?: from.params[param].orEmpty()
    val kind = from.params[SdSampler.CONTROLNET].orEmpty().ifBlank { SwapInputs.NONE }
    val picture = uriAt(SdSampler.CONTROL, SdSampler.CONTROL_IMAGE)
    copy(setOf(SdSampler.CONTROL_STRENGTH, SdSampler.POSE_DETECTOR, SdSampler.IP_SCALE))
    if (kind == SwapInputs.NONE) Unit
    else if (SdSampler.controlIsPhoto(from)) { if (to.inputs["image"] != null) set(SdSampler.CONTROLNET, kind) }
    else if (picture.isNotBlank() && (!isReadyPose(picture) || readyPosesFor(to))) {
        set(SdSampler.CONTROLNET, kind); set(SdSampler.CONTROL_IMAGE, picture)
        copy(setOf(SdSampler.CTL_X, SdSampler.CTL_Y, SdSampler.CTL_W, SdSampler.CTL_H))
    }
    if (SdSampler.isSwapType(from.type)) {
        val face = uriAt("reference", SdSampler.IP_IMAGE)
        val adapter = from.params[SdSampler.IP_ADAPTER].orEmpty().ifBlank { IpAdapter.PLUS }
        if (adapter != IpAdapter.NONE && face.isNotBlank()) {
            set(SdSampler.IP_ADAPTER, adapter); set(SdSampler.IP_IMAGE, face); copy(REF_CROP)
        }
        return s
    }
    val inpaint = to.type in com.abrah.nightmare.INPAINT_TYPES
    val anima = com.abrah.nightmare.Family.ANIMA_DIT
    if (!com.abrah.nightmare.SnapRef.takes(anima, inpaint)) return s
    for (port in listOf("reference", com.abrah.nightmare.SnapRef.SECOND)) {
        val uri = uriAt(port, "").ifBlank { null } ?: break
        if (port != "reference" && !com.abrah.nightmare.SnapRef.takesMore(anima, inpaint)) break
        val there = to.inputs[port]?.node
        s = if (there != null) s.setParam(there, "uri", uri) else s.withPictureNode(toId, port, "character", uri)
    }
    if (from.inputs["reference"] != null) copy(REF_CROP + com.abrah.nightmare.SnapRef.CROP2 + com.abrah.nightmare.SnapRef.TAKES + com.abrah.nightmare.SnapRef.STRENGTH)
    return s
}

/**
 * ⭐ Whether [g] holds what [com.abrah.nightmare.HarnessViewModel.swapFlow] would leave behind: a node or a wire beyond the sampler, its
 * prompt, its picture, its output and the pictures of its tools ([carryingTools]). ⚠ A picture node with no picture in it is no loss.
 */
internal fun swapDrops(g: com.abrah.nightmare.Graph): Boolean {
    val sampler = g.nodes.singleOrNull { it.type in com.abrah.nightmare.SAMPLER_TYPES } ?: return false
    // ⚠ The swap takes the FIRST prompt, wired or not.
    val prompt = g.nodes.firstOrNull { it.type == "core.prompt" }
    val kept = mutableSetOf(sampler.id)
    for ((port, from) in sampler.inputs) {
        val n = g.byId[from.node] ?: continue
        val tool = SdSampler.hasControlNet(sampler.type)
        val comes = when {
            n.type == "core.prompt" -> n.id == prompt?.id && port == "prompt"
            n.type != "core.image" -> false
            port == "image" || n.params["uri"].isNullOrBlank() -> true
            !tool -> false
            port == SdSampler.CONTROL -> sampler.params[SdSampler.CONTROLNET].orEmpty().ifBlank { SwapInputs.NONE } != SwapInputs.NONE
            port == "reference" || port == com.abrah.nightmare.SnapRef.SECOND ->
                !SdSampler.isSwapType(sampler.type) || sampler.params[SdSampler.IP_ADAPTER] != IpAdapter.NONE
            else -> false
        }
        if (!comes) return true
        kept += n.id
    }
    g.nodes.singleOrNull { it.type == "core.output" && it.inputs["media"]?.node == sampler.id }?.let { kept += it.id }
    // ⚠ …and nothing may go INTO what is kept but the sampler's own wires: a prompt read from a picture is one the person wired.
    return g.nodes.any { n ->
        n.id !in kept || (n.id != sampler.id && n.inputs.any { (port, from) -> !(n.type == "core.output" && port == "media" && from.node == sampler.id) })
    }
}

private val REF_CROP = setOf(SdSampler.REF_X, SdSampler.REF_Y, SdSampler.REF_W, SdSampler.REF_H)

/** Does anything but [nodeId]'s own [port] read [id]? */
private fun CanvasState.readElsewhere(id: String, nodeId: String, port: String): Boolean =
    workflow.graph.nodes.any { n ->
        n.inputs.any { (p, src) -> src.node == id && !(n.id == nodeId && p == port) }
    }

/** An image node nothing reads any more is removed (the executor runs every node). */
private fun CanvasState.droppingOrphan(id: String?): CanvasState {
    val n = id?.let { workflow.graph.byId[it] } ?: return this
    if (n.type != "core.image") return this
    val read = workflow.graph.nodes.any { m -> m.inputs.values.any { it.node == id } }
    return if (read) this else removeNode(id).copy(editing = editing)
}

/**
 * The wire into [port] goes. Its image node goes too when nothing else reads it
 * — always on a switch-off ([dropNode]), only when EMPTY on a tile's Remove (a
 * picture someone put there is kept). ⚠ Never the img2img photo: the sampler's
 * `image` wire still reads it. ⚠⚠ An empty one is never left behind: the
 * executor runs every node, wired or not, and it fails "no image chosen".
 */
private fun CanvasState.unwire(nodeId: String, port: String, dropNode: Boolean = false): CanvasState {
    val src = workflow.graph.byId[nodeId]?.inputs?.get(port)?.node ?: return this
    val cut = copy(workflow = workflow.copy(graph = workflow.graph.disconnected(nodeId, port)))
    val srcNode = cut.workflow.graph.byId[src] ?: return cut
    if (srcNode.type != "core.image") return cut
    val empty = srcNode.params["uri"].isNullOrBlank()
    val read = cut.workflow.graph.nodes.any { n -> n.inputs.values.any { it.node == src } }
    return if (!read && (empty || dropNode)) cut.removeNode(src).copy(editing = editing) else cut
}

private fun CanvasState.clearingParam(nodeId: String, param: String): CanvasState =
    if (workflow.graph.byId[nodeId]?.params?.get(param).isNullOrBlank()) this
    else copy(workflow = workflow.copy(graph = workflow.graph.withParam(nodeId, param, "")))

/**
 * A new `core.image` node holding [uri], wired into [port] of [nodeId], placed
 * in the feeder column below whatever already feeds the sampler. ⚠ The open
 * inspector stays on the sampler: the person is mid-edit there.
 */
private fun CanvasState.withPictureNode(nodeId: String, port: String, base: String, uri: String): CanvasState {
    val g = workflow.graph
    val id = g.freeId(base)
    val sampler = g.byId[nodeId] ?: return this
    val at = workflow.positions[nodeId] ?: Pt(0f, 0f)
    val feeders = sampler.inputs.values.mapNotNull { workflow.positions[it.node] }
    val x = feeders.minOfOrNull { it.x } ?: (at.x - PICTURE_STEP_X)
    var y = (feeders.maxOfOrNull { it.y } ?: at.y) + PICTURE_STEP_Y
    // ⚠ Below anything already standing there, so two auto-added nodes never stack.
    while (workflow.positions.values.any { kotlin.math.abs(it.x - x) < 100f && kotlin.math.abs(it.y - y) < 150f }) {
        y += PICTURE_STEP_Y
    }
    val added = Node(id, "core.image", params = mapOf("uri" to uri))
    return copy(
        workflow = workflow.copy(
            graph = g.copy(nodes = g.nodes + added).connected(nodeId, port, id),
            positions = workflow.positions + (id to Pt(x, y)),
        ),
        // ⚠ A reused id must not inherit a deleted node's picture ([CanvasState.addNode]).
        previews = previews - id,
        rendered = rendered - id,
        beforePreviews = beforePreviews - id,
        beforeHidden = beforeHidden - id,
        videos = videos - id,
    )
}

/**
 * ⭐⭐ A picture wired into a Swap node's `reference` or `control` ON THE CANVAS
 * switches that tool on when it is off — IP-Adapter to Plus, ControlNet to canny
 * (depth on Anima, which reads no edges; reported 2026-10-01: *"when i connect reference image from graph view, why
 * tf ipadapter selection is still none?"*). A wire is the person saying "use
 * this"; leaving the tool at none made it a wire that does nothing. ⚠ A tool
 * already on keeps its choice.
 */
internal fun com.abrah.nightmare.Graph.switchingOnFor(nodeId: String, port: String): com.abrah.nightmare.Graph {
    val n = byId[nodeId] ?: return this
    if (!SdSampler.hasControlNet(n.type)) return this
    return when (port) {
        // ⚠ Anima's `reference` is a character ([com.abrah.nightmare.SnapRef]), not this.
        "reference" -> if (SdSampler.isSwapType(n.type) && n.params[SdSampler.IP_ADAPTER] == IpAdapter.NONE) {
            withParam(nodeId, SdSampler.IP_ADAPTER, IpAdapter.PLUS)
        } else this
        SdSampler.CONTROL -> if (n.params[SdSampler.CONTROLNET].orEmpty().ifBlank { SwapInputs.NONE } == SwapInputs.NONE) {
            withParam(nodeId, SdSampler.CONTROLNET, if (SdSampler.isSwapType(n.type)) SwapInputs.CANNY else SwapInputs.DEPTH)
        } else this
        else -> this
    }
}

/**
 * ⭐⭐ The mirror of [switchingOnFor]: a Swap node whose `reference` or `control`
 * wire is REMOVED on the canvas switches that tool to none (the user, 2026-10-07:
 * *"when i remove a control image from graph view, node view should switch to
 * None for controlnet. same for ipadapter"*). A tool left on with nothing wired
 * would fall back to the node's own photo — a ControlNet the person just took away.
 */
internal fun com.abrah.nightmare.Graph.switchingOffFor(nodeId: String, port: String): com.abrah.nightmare.Graph {
    val n = byId[nodeId] ?: return this
    if (!SdSampler.hasControlNet(n.type) || n.inputs[port] != null) return this
    return when (port) {
        "reference" -> if (SdSampler.isSwapType(n.type)) withParam(nodeId, SdSampler.IP_ADAPTER, IpAdapter.NONE) else this
        SdSampler.CONTROL -> withParam(nodeId, SdSampler.CONTROLNET, SwapInputs.NONE)
        else -> this
    }
}

/** ⭐ [switchingOffFor] for every Swap node that [removed] fed — deleting the picture node removes its wires too. */
internal fun com.abrah.nightmare.Graph.switchingOffAfterRemoving(
    before: com.abrah.nightmare.Graph,
    removed: String,
): com.abrah.nightmare.Graph = before.nodes.fold(this) { g, n ->
    listOf("reference", SdSampler.CONTROL)
        .filter { n.inputs[it]?.node == removed }
        .fold(g) { acc, port -> acc.switchingOffFor(n.id, port) }
}

private const val PICTURE_STEP_X = 420f
private const val PICTURE_STEP_Y = 380f
