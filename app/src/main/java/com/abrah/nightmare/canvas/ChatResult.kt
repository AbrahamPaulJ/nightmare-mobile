package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.Node
import com.abrah.nightmare.R
import com.abrah.nightmare.agent.ChatItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** ⭐ What the Chat draws of the canvas: a picture a Run made, and the Run itself. ⚠ [running] is null while there is none to draw. */
class ChatFrames(val picture: @Composable (ChatItem.Picture) -> Unit, val running: (@Composable () -> Unit)?)

/** ⭐ What the view model does for a picture of the Chat that no Output shows any more. */
class ChatPictures(
    /** ⭐ Its pixels back in the store under its own id, then the call: from there on the canvas's own functions work on it. */
    val use: (ChatItem.Picture, (String) -> Unit) -> Unit,
    /** Out of the Chat, and autosave's copy of it out of Results. */
    val drop: (ChatItem.Picture) -> Unit,
    /** Out of the Chat alone: its Output was cleared. */
    val remove: (String) -> Unit,
    val details: (ChatItem.Picture) -> List<Pair<String, String>>,
    val seed: (ChatItem.Picture) -> String?,
    /** ⭐ The flow that made it, opened in Default. */
    val openFlow: (ChatItem.Picture) -> Unit,
)

/** ⭐ The Output that still shows [p], or a look on it. Null: the canvas has moved on. */
internal fun outputShowing(state: CanvasState, looks: com.abrah.nightmare.PostLooks?, p: ChatItem.Picture): String? = p.node?.takeIf { n ->
    val shown = state.previews[n]?.first
    state.workflow.graph.byId[n]?.type == MediaOutputNode.name && shown != null &&
        (shown == p.image || looks?.of(n)?.items.orEmpty().let { l -> l.any { it.imageId == p.image } && l.any { it.imageId == shown } })
}

/**
 * ⭐⭐ A picture of the Chat in the Output's own frame, with the Output's own icons ([NodeResultPreview]; Abraham, 2026-12-31: "The generated img
 * output frame and icons seem to be missing … Be consistent"). While its Output shows it, every icon is that Output's. Later the same functions
 * act on the picture by its id ([ChatPictures.use]), and Upscale, which needs the Output, is dimmed and says why.
 */
@Composable
internal fun ChatResult(
    p: ChatItem.Picture, state: CanvasState, types: Map<String, com.abrah.nightmare.NodeType>, looks: com.abrah.nightmare.PostLooks?, run: RunLogState?,
    old: ChatPictures, imageFor: (String) -> ImageBitmap?, onSave: (String) -> Unit, onShare: (String) -> Unit, onSend: (String) -> Unit,
    onKeep: (String) -> Unit, onStar: (String) -> Unit, isKept: (String) -> Boolean, isFavourite: (String) -> Boolean, onDisabled: ((String) -> Unit)?,
    onClear: (String) -> Unit, onUpscale: ((String) -> Unit)?,
    /** The picture's id, and the Output it is on. */
    onView: (String, String?) -> Unit,
    onInfo: (String?) -> Unit,
) {
    val file by produceState<ImageBitmap?>(null, p.path) {
        value = withContext(Dispatchers.IO) { com.abrah.nightmare.ImageStore.forChat(java.io.File(p.path))?.asImageBitmap() }
    }
    val graph = state.workflow.graph
    val on = outputShowing(state, looks, p)
    val id = on?.let { state.previews[it]?.first } ?: p.image ?: return
    val still = on?.let { imageFor(id) } ?: file ?: return
    val node = on?.let { graph.byId[it] } ?: Node(p.node ?: "output", MediaOutputNode.name)
    val clip = if (on != null) state.videos[on]?.takeIf { on in clipNodes(graph, state.videos) } else p.clip
    // ⚠ Of a chain's Outputs only the last keeps and enlarges, as on its page.
    val acts = on == null || com.abrah.nightmare.isLastOutput(graph, on)
    val enlarged = on?.let { looks?.of(it) }?.current?.let { com.abrah.nightmare.PostSteps.on(it.params, MediaOutputNode.UPSCALE) } ?: true
    val use: ((String) -> Unit) -> Unit = { act -> if (on != null) act(id) else old.use(p, act) }
    val gone = stringResource(R.string.chat_picture_upscale_gone)
    Page {
        NodeResultPreview(
            node = node, preview = still, cropSource = null, maskSource = null, beforeImage = null,
            clip = clip?.let(com.abrah.nightmare.ClipStore::get), hasClip = clip != null,
            objectFile = clip?.takeIf { com.abrah.nightmare.three.isObjectFile(it) },
            // ⭐ Being enlarged: it stays in its place, as on its page.
            runFrame = run?.takeIf { on != null && looks?.upscalingNode == on }, runFrameAspect = 1f,
            pictureOutput = clip == null, faceNode = false, drivingVideo = null,
            onViewFullscreen = { use { onView(it, on) } }, onEditFace = {},
            onSaveImage = { use(onSave) }, onShareImage = { use(onShare) }, onSendImage = { use(onSend) },
            onStarImage = if (acts) ({ use(onStar) }) else null, favourite = isFavourite(id), onDisabledAction = onDisabled,
            onKeepImage = if (acts) ({ use(onKeep) }) else null, kept = isKept(id),
            onClearOutput = { if (on != null) { onClear(on); p.image?.let(old.remove); old.remove(id) } else old.drop(p) },
            clearBody = if (on == null) stringResource(R.string.chat_picture_clear_body) else null,
            onDropEnlargement = null,
            onUpscale = onUpscale?.takeIf { acts }?.let { up -> { on?.let(up) } },
            upscaleDisabledReason = when {
                clip != null -> stringResource(if (com.abrah.nightmare.three.isObjectFile(clip)) R.string.pictures_only_object else R.string.output_clip_no_upscale)
                on == null -> gone
                // ⚠ By the picture, not the switch alone: the Chat leaves one as it was drawn under a switch that is on ([MediaOutputNode.forChat]).
                MediaOutputNode.autoUpscales(node) && enlarged -> stringResource(R.string.output_auto_upscale_on)
                else -> null
            },
            onShowInfo = { use { onInfo(on) } }, onOpenFlow = { old.openFlow(p) },
            compareWith = on?.let { compareFor(state, types, it, looks, imageFor) },
            looks = on?.let { n -> looks?.let { looksNav(it, n, imageFor) } },
        )
    }
}

/** ⭐ The Run in the Chat, as the Output's page shows it: its log until there is something to see, then the picture forming over the run's line. */
@Composable
internal fun ChatRun(state: CanvasState, types: Map<String, com.abrah.nightmare.NodeType>, run: RunLogState, imageFor: (String) -> ImageBitmap?) {
    val graph = state.workflow.graph
    val outs = graph.nodes.filter { it.type == MediaOutputNode.name }
    val node = outs.firstOrNull { isLiveFrame(state.previews[it.id]?.first) } ?: outs.lastOrNull { com.abrah.nightmare.isLastOutput(graph, it.id) }
        ?: Node("output", MediaOutputNode.name)
    val shown = state.previews[node.id]?.first
    Page {
        NodeResultPreview(
            node = node, preview = shown?.let(imageFor), cropSource = null, maskSource = null, beforeImage = null, clip = null, hasClip = false,
            runFrame = run, runFrameAspect = runAspect(graph, types), pictureOutput = !MediaOutputNode.takesVideo(graph, node, types), previewLive = isLiveFrame(shown),
            faceNode = false, drivingVideo = null, onViewFullscreen = {}, onEditFace = {}, onSaveImage = null, onShareImage = {}, onSendImage = {}, onStarImage = null,
            favourite = false, onDisabledAction = null, onKeepImage = null, kept = false, onClearOutput = null, onDropEnlargement = null, onUpscale = null,
            upscaleDisabledReason = null, onShowInfo = null,
        )
    }
}

/** ⚠ [NodeResultPreview] lays its parts as a page does, one under the other. */
@Composable
private fun Page(content: @Composable () -> Unit) = CompositionLocalProvider(LocalResultSpot provides null) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
