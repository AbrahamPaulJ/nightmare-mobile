package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.IconHintBubble
import com.abrah.nightmare.ui.iconHint
import com.abrah.nightmare.ui.rememberIconHint
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R

/** One reference on the row: its port, the image node holding it, and its picture once loaded. */
internal data class ReferenceSlot(
    val port: String,
    val sourceNode: String,
    val picture: ImageBitmap?,
    /** Whether [sourceNode] is an image node, whose picture a tap may change. */
    val pickable: Boolean = true,
)

/**
 * ⭐ The wired references of [nodeId] among [ports]. ⚠ Audit A10-1: [ReferenceSlot.pickable] is set HERE, for the row and the
 * character tiles alike: the row left it out, and a photo picked on a reference that comes from an Upscale or a Crop was
 * written onto that node, where it changes nothing.
 */
internal fun referenceSlots(
    state: CanvasState, nodeId: String, ports: List<String>, types: Map<String, com.abrah.nightmare.NodeType>, imageFor: (String) -> ImageBitmap?,
): List<ReferenceSlot> {
    val g = state.workflow.graph
    return ports.mapNotNull { port ->
        g.byId[nodeId]?.inputs?.get(port)?.let { src ->
            ReferenceSlot(
                port, src.node, state.pictureInto(nodeId, types, port)?.let(imageFor),
                pickable = g.byId[src.node]?.type == "core.image",
            )
        }
    }
}

/**
 * ⭐⭐ A DiT edit's References row, the Default view's way to add image 2 and on (the user's call, 2026-10-21):
 * numbered thumbnails, tap one to replace its picture, x to remove it, and a + tile for the next. Advanced shows the
 * same pictures as image nodes on growing `reference` ports ([com.abrah.nightmare.SdSampler.inputsFor]).
 * ⚠ The + tile is DIMMED with its reason, never hidden (`docs/UI.md` §8.18): full, or [roomless]. ⭐ GitHub #259: short of memory is no reason
 * to refuse: the picture is added, and [note] says it once under them.
 */
@Composable
internal fun ReferencesRow(
    slots: List<ReferenceSlot>,
    /** Why another cannot be added, or null. */
    roomless: String?,
    /** ⭐ GitHub #259: the pictures the model takes in all ([com.abrah.nightmare.SdSampler.maxPictures]). */
    most: Int,
    /** ⭐ One line under the pictures: more than this phone is expected to hold. They are kept and tried. */
    note: String? = null,
    onAdd: (uri: String) -> Unit,
    onReplace: (sourceNode: String, uri: String) -> Unit,
    onRemove: (port: String) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // ⚠ A toast, as the mask window and the LoRA picker say why a control is dimmed.
    val onToast = { text: String -> android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show() }
    // ⚠ Saveable: the picker is another activity, and a recreation while it is open dropped the chosen photo.
    var replacing by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    // ⭐ GitHub #107: several at once, each into the next free reference.
    val pickNew = rememberImagePick(onPickedMany = { uris -> uris.forEach(onAdd) }, onPicked = { uri -> onAdd(uri) })
    val pickReplace = rememberImagePick { uri -> replacing?.let { onReplace(it, uri) }; replacing = null }
    val full = stringResource(R.string.references_full, most)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // ⭐ None yet: one line, as every empty picture ([EmptyPictureRow]).
        val about = stringResource(R.string.references_hint)
        if (slots.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
            EmptyPictureRow(stringResource(R.string.references_title), Modifier.weight(1f), dim = roomless != null) { if (roomless != null) onToast(roomless) else pickNew() }
            com.abrah.nightmare.ui.InfoBubble(stringResource(R.string.references_title), about)
        } else com.abrah.nightmare.ui.NameWithInfo(stringResource(R.string.references_title), about, style = MaterialTheme.typography.titleSmall)
        if (slots.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            slots.forEachIndexed { i, s ->
                // ⭐ The number the prompt uses: the base picture is image 1.
                ReferenceTile(s, "${i + 2}", stringResource(R.string.references_remove, i + 2), { onRemove(s.port) }) { replacing = s.sourceNode; pickReplace() }
            }
            val dead = when {
                slots.size >= most - 1 -> full
                else -> roomless
            }
            val add = rememberIconHint(dead ?: stringResource(R.string.references_add))
            Box(
                Modifier.size(64.dp).iconHint(add).clip(RoundedCornerShape(10.dp))
                    .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline), RoundedCornerShape(10.dp))
                    .clickable { if (dead != null) onToast(dead) else pickNew() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Add,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (dead != null) 0.38f else 1f),
                )
                IconHintBubble(add)
            }
        }
        if (note != null) Text(note, style = com.abrah.nightmare.ui.NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** ⭐ GitHub #259: what to say of [pictures] in all at [w]x[h], [wired] of them references, or null: the phone's expected number first. */
internal fun referenceNote(
    context: android.content.Context, w: Int, h: Int, wired: Int, pictures: Int, family: com.abrah.nightmare.Family?, modelId: String?,
): String? {
    if (family == null || com.abrah.nightmare.H3ImageEdit.isFor(family)) return null
    val caps = com.abrah.nightmare.DeviceProbe.caps()
    val fits = com.abrah.nightmare.SdSampler.expectedPictures(family, caps.arch, caps.ramBytes, w, h)
    return if (fits != null && pictures > fits) context.getString(R.string.run_refs_over, pictures, fits)
    else if (wired > 0 && pictures < com.abrah.nightmare.SdSampler.maxPictures(family)) referenceRoomless(context, w, h, wired, family, modelId) else null
}

/** ⭐ One picture of the row: a tap picks another ([ReferenceSlot.pickable]), the x takes it out. [number] on its corner, where a prompt names it. */
@Composable
internal fun ReferenceTile(s: ReferenceSlot, number: String?, removeHint: String, onRemove: () -> Unit, onPick: () -> Unit) {
    Box(
        Modifier.size(64.dp).clip(RoundedCornerShape(10.dp))
            .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(10.dp))
            .clickable(enabled = s.pickable, onClick = onPick),
    ) {
        s.picture?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(64.dp)) }
        if (number != null) Text(
            number,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
                .padding(horizontal = 5.dp),
        )
        val remove = rememberIconHint(removeHint)
        Box(
            Modifier.align(Alignment.TopEnd).padding(2.dp).size(20.dp).iconHint(remove)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f), RoundedCornerShape(10.dp))
                .clickable(onClick = onRemove),
        ) {
            Icon(
                Icons.Filled.Close, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp),
            )
            IconHintBubble(remove)
        }
    }
}

/**
 * ⭐ Why one more reference would not fit in RAM at [w]x[h], or null. ⚠ An ESTIMATE until measured on a phone
 * (PROGRESS): each reference lengthens the DiT sequence by the canvas's tokens, and its VAE encode runs at the
 * canvas size (`docs/DIT.md` §9: 1536 MB for an encode at 1024²; the flux buffer 491 → 1599 MB from 512² to 1024²
 * with one reference). Taken as ~0.9 GB per megapixel per reference ([referenceFits]).
 * ⚠⚠ Review memory-plans-7: it read free RAM with the last picture model still loaded (Klein 4B stays on a 12 GB S25), so
 * the '+' was refused for an edit whose launch relaunches the backend, gets that memory back and streams under 4 GiB.
 * Now what a relaunch frees counts, less what the edit's own model takes back ([relaunchFrees], [relaunchRoom]), and an
 * edit with a key budget, which streams, is not refused. The refusal names what is free now, not that sum.
 */
internal fun referenceRoomless(
    context: android.content.Context, w: Int, h: Int, wired: Int, family: com.abrah.nightmare.Family? = null,
    modelId: String? = null,
): String? {
    // ⭐ MiniMax H3 Image streams under a fixed budget, so free RAM is not its limit: the area one block holds is
    // ([com.abrah.nightmare.H3ImageEdit]), the photo and each reference at their least, 1024x1024.
    if (com.abrah.nightmare.H3ImageEdit.isFor(family)) {
        val edge = com.abrah.nightmare.H3ImageEdit.READ_EDGE
        val size = com.abrah.nightmare.H3ImageEdit.canvas(w, h)
        val read = (wired + 2L) * com.abrah.nightmare.H3ImageEdit.readPixels(edge, edge)
        val max = com.abrah.nightmare.ModelCatalog.ditMaxPixels(family)!!.toLong()
        return if (com.abrah.nightmare.H3ImageEdit.fit(size.width, size.height, read, max) == com.abrah.nightmare.H3ImageEdit.Fit.TooManyPictures)
            context.getString(R.string.h3_edit_no_room) else null
    }
    val free = com.abrah.nightmare.ErrorReport.availableRamBytes()
    if (free <= 0L) return null
    val spec = modelId?.let { com.abrah.nightmare.ModelCatalog.byId(it) }
    val device = com.abrah.nightmare.DitMemoryPlan.Device.of(com.abrah.nightmare.DeviceProbe.caps())
    // ⭐ The edit's own launch budget, as its sampler's key gets it (`SdSampler.contextKey`): one picture more than is wired.
    val asked = spec?.let { com.abrah.nightmare.DitMemoryPlan.Request(it, family ?: it.family, w, h, wired + 1, gpu = com.abrah.nightmare.DitGpu.runs(it)) }
    val keyBudget = spec?.let {
        com.abrah.nightmare.DitMemoryPlan.keyBudget(
            asked!!,
            device,
            learnedCap = if ((family ?: it.family).dit) com.abrah.nightmare.DeviceProbe.ditMapCapFor(it.id) else null,
        )
    }
    val launched = com.abrah.nightmare.BackendProcess.launchedKey
    val held = if (!relaunchFrees(launched, modelId, keyBudget, asked != null && com.abrah.nightmare.DitMemoryPlan.smallParts(asked, device))) 0L else runCatching {
        com.abrah.nightmare.ModelCatalog.byId(launched!!.model)?.let {
            com.abrah.nightmare.Residency.heldBytes(
                it.loadedBytes(context), com.abrah.nightmare.BackendProcess.launchedKeptBytes, com.abrah.nightmare.BackendProcess.launchedDropsParts,
            )
        } ?: 0L
    }.getOrDefault(0L)
    val room = relaunchRoom(free, held, if (held == 0L) null else runCatching { spec?.loadedBytes(context) }.getOrNull())
    return if (referenceFits(w, h, wired, room, streams = keyBudget != null)) null
    else context.getString(R.string.references_no_room, (free shr 20).toInt(), "${w}x$h")
}

/**
 * ⚠ Pure: the room for the edit when its launch relaunches the backend: [freeBytes] now, plus what the loaded model
 * holds ([heldBytes]) less what the edit's own model takes back when it loads ([newLoadBytes], unknown = all of it).
 * Never less than what is free now.
 */
internal fun relaunchRoom(freeBytes: Long, heldBytes: Long, newLoadBytes: Long?): Long =
    freeBytes + (heldBytes - (newLoadBytes ?: heldBytes)).coerceAtLeast(0L)

/**
 * ⚠ Pure: whether one more reference fits at [w]x[h] beside [wired] ones in [roomBytes] (free now, plus what a relaunch
 * frees), keeping [com.abrah.nightmare.DitMemoryPlan.FLOOR] free as every launch does (it kept 1 GiB). Always when the
 * edit's DiT streams under its key budget ([streams]): the budget holds its tokens, not free RAM. 0 is an unread [roomBytes].
 */
internal fun referenceFits(w: Int, h: Int, wired: Int, roomBytes: Long, streams: Boolean): Boolean {
    if (streams || roomBytes <= 0L) return true
    val perRef = (w.toLong() * h / (1024.0 * 1024.0) * 900.0 * (1L shl 20)).toLong()
    return perRef * (wired + 1) + com.abrah.nightmare.DitMemoryPlan.FLOOR <= roomBytes
}

/**
 * ⚠ Pure: whether the edit's launch relaunches the backend now loaded ([launched]), so the memory it holds comes back
 * first: another model, another key budget, or Klein 9B started for runs that may take smaller parts, or for others ([smallParts]). Nothing loaded frees nothing.
 */
internal fun relaunchFrees(launched: com.abrah.nightmare.ContextKey?, modelId: String?, keyBudget: String?, smallParts: Boolean = false): Boolean =
    launched != null && (launched.model != modelId || launched.memoryBudget != keyBudget || launched.smallParts != smallParts)

/** ⭐ Whether [node] gets the References row: a DiT edit sampler, the kind with [com.abrah.nightmare.SdSampler.EXTRA_REFS]. */
internal fun nodeShowsReferences(node: com.abrah.nightmare.Node, types: Map<String, com.abrah.nightmare.NodeType>): Boolean =
    types[node.type]?.inputs?.any { it.name == com.abrah.nightmare.SdSampler.EXTRA_REFS.first() } == true
