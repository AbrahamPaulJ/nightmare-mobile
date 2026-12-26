package com.abrah.nightmare.segment

import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.ContextKey
import com.abrah.nightmare.Matte
import com.abrah.nightmare.NeedsDownload
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.Port
import com.abrah.nightmare.Value
import com.abrah.nightmare.Widget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ⭐⭐ Remove background, the quick one: a picture in, the same picture with its background transparent out
 * ([Cutout], BiRefNet-lite on the CPU). ⚠ No backend and no context key, like Face edit: it joins any graph freely
 * and never relaunches the engine. The matte is kept per photo ([SubjectMatte]), so the mask editor's Auto on the same
 * photo, and a second run, cost nothing.
 */
object CutoutNode : NodeType {
    override val name = "segment.cutout"
    override val version = "1"
    override val inputs = listOf(Port("image", "IMAGE"))
    override val outputs = listOf(Port("image", "IMAGE"))
    override val category = "image"
    override val paletteName = "Remove background"
    override val defaultId = "cutout"
    override val about = "the picture with its background made transparent (BiRefNet)"
    override val widgets: List<Widget> = emptyList()

    override fun contextKey(node: Node): ContextKey? = null

    override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value {
        val src = inputs["image"] as? Value.Image
            ?: throw IllegalArgumentException("node \"${node.id}\": \"image\" is not connected. Wire the picture to cut out")
        val android = ctx.android ?: throw IllegalStateException("remove background needs the app")
        if (!Cutout.isInstalled(android)) {
            throw NeedsDownload(NeedsDownload.CUTOUT, "node \"${node.id}\": download ${Cutout.LABEL} first. In Models, Tools")
        }
        val photo = ctx.images.get(src.id)
            ?: throw IllegalStateException("node \"${node.id}\": the picture is no longer held. Run again")
        val kept = withContext(Dispatchers.Default) { SubjectMatte.cachedGrey(android, photo) }
        // ⚠ The cut peaks at 1.7 GB: a loaded engine goes first where that would leave too little, as in the mask editor's Auto.
        if (kept == null && BackendProcess.launchedKey != null && !Cutout.hasRoom(android)) ctx.freeEngine?.invoke()
        val out = withContext(Dispatchers.Default) {
            val matte = kept ?: Cutout.matte(android, photo).also { SubjectMatte.put(android, photo, it) }
            Matte.cut(photo, matte)
        }
        return Value.Image(ctx.images.put(out), out.width, out.height)
    }
}
