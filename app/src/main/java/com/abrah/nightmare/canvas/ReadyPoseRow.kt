package com.abrah.nightmare.canvas

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R
import com.abrah.nightmare.pose.OpenPoseRender
import com.abrah.nightmare.pose.ReadyPose
import com.abrah.nightmare.ui.NoteTextStyle
import com.abrah.nightmare.ui.Radius
import com.abrah.nightmare.ui.Space

/**
 * ⭐ Whether [node] offers the ready poses: text to image only (the user, 2026-12-28). The figure stands in the middle of the whole
 * frame, wherever the person in the photo or the mask is. ⚠ One already set by a saved flow keeps working.
 */
internal fun readyPosesFor(node: com.abrah.nightmare.Node): Boolean = "image" !in node.inputs && node.type !in com.abrah.nightmare.INPAINT_TYPES

/** ⭐ Whether [uri] is a figure [readyPosePicture] drew. */
internal fun isReadyPose(uri: String): Boolean = java.io.File(uri).let { it.name.startsWith("pose_") && it.parentFile?.name == "drawings" }

/** ⭐ The file of [pose] at a size: `pose_waving_r2_832x1216.png`. Another [ReadyPose.REVISION] is another file. */
internal fun readyPoseName(pose: ReadyPose, width: Int, height: Int): String = "pose_${pose.name.lowercase()}_r${ReadyPose.REVISION}_${width}x$height.png"

private val REVISION_END = Regex("_r\\d+$")

/** ⭐ …and which one a file is, of any revision and of none, as the first ones were named: `pose_waving_832x1216.png`. */
internal fun readyPoseOf(uri: String): ReadyPose? = if (!isReadyPose(uri)) null
    else java.io.File(uri).name.removePrefix("pose_").substringBeforeLast('_').replace(REVISION_END, "").let { n -> ReadyPose.entries.firstOrNull { it.name.equals(n, ignoreCase = true) } }

/** ⭐ The picture wired into `control` of the node on show, by its address. ⚠ A local: one more parameter of the node page's body costs registers ([ToolHandle]). */
internal val LocalControlUri = androidx.compose.runtime.staticCompositionLocalOf { "" }

/** ⭐ …and whose body that pose gets ([com.abrah.nightmare.OwnBody.shown]), a local for the same reason. */
internal val LocalPerson = androidx.compose.runtime.staticCompositionLocalOf<com.abrah.nightmare.OwnBody.Shown?> { null }

/** ⭐ The size a ready pose is drawn at for [node]: the hint's own, so it goes in pixel for pixel. */
internal fun readyPoseSize(node: com.abrah.nightmare.Node, live: Map<String, String>): Pair<Int, Int> =
    com.abrah.nightmare.SwapInputs.aspectBox(
        if (node.type in setOf(com.abrah.nightmare.SdSampler.SD15_SWAP.name, com.abrah.nightmare.SdSampler.SD15_SWAP_INPAINT.name)) com.abrah.nightmare.SwapInputs.SIZE else 1024,
        com.abrah.nightmare.SdSampler.swapAspect(node, live),
    )

/**
 * ⭐ [graph] with every ready pose drawn for the shape its sampler renders at NOW: a size or a shape changed after the pick left the
 * figure standing small in the middle, with the old one's bars. So is one drawn before its figure changed ([ReadyPose.REVISION]). The same graph when all of them fit. ⚠ Blocking when one is redrawn.
 */
internal fun withPosesFitted(graph: com.abrah.nightmare.Graph, types: Map<String, com.abrah.nightmare.NodeType>, draw: (ReadyPose, Int, Int) -> String): com.abrah.nightmare.Graph {
    var g = graph
    for (n in graph.nodes) {
        if (!com.abrah.nightmare.SdSampler.hasControlNet(n.type)) continue
        val from = n.inputs[com.abrah.nightmare.SdSampler.CONTROL]?.node ?: continue
        val uri = graph.byId[from]?.params?.get("uri").orEmpty()
        val pose = readyPoseOf(uri) ?: continue
        val (w, h) = readyPoseSize(n, com.abrah.nightmare.applyDefaults(types[n.type]?.widgets.orEmpty(), n))
        if (java.io.File(uri).name == readyPoseName(pose, w, h)) continue
        g = g.withParam(from, "uri", draw(pose, w, h))
    }
    return g
}

/** ⭐ The ready figures as a row to swipe, the same for every model: a tap makes one the node's control picture. */
@Composable
internal fun ReadyPoseRow(picked: ReadyPose? = null, onPick: (ReadyPose) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(stringResource(R.string.cn_ready_poses), style = MaterialTheme.typography.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            for (p in ReadyPose.entries) Column(
                Modifier.width(72.dp).clip(RoundedCornerShape(Radius.control))
                    .selectable(p == picked, role = Role.RadioButton) { onPick(p) },
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                val picture = remember(p) { OpenPoseRender.render(listOf(p.pose(0.75f)), 216, 288).asImageBitmap() }
                Image(
                    picture, null,
                    Modifier.width(72.dp).height(96.dp).clip(RoundedCornerShape(Radius.control)).background(MaterialTheme.colorScheme.surfaceVariant)
                        .then(if (p == picked) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(Radius.control)) else Modifier),
                )
                Text(stringResource(p.label), Modifier.width(72.dp), style = NoteTextStyle, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * ⭐ [pose] as a skeleton picture of the render's own shape ([width] x [height]), kept with the app's drawings: one file a figure and size,
 * so picking it again writes nothing. ⚠ Blocking. Throws when it cannot be written.
 */
internal fun readyPosePicture(context: android.content.Context, pose: ReadyPose, width: Int, height: Int): String {
    val f = java.io.File(java.io.File(context.filesDir, "drawings"), readyPoseName(pose, width, height))
    if (f.length() == 0L) {
        val part = java.io.File(f.path + ".part")
        com.abrah.nightmare.writePng(part, OpenPoseRender.render(listOf(pose.pose(width.toFloat() / height)), width, height))
        if (!part.renameTo(f)) throw java.io.IOException("the picture could not be kept")
    }
    return f.absolutePath
}
