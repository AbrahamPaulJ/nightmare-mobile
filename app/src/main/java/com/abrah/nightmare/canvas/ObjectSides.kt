package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.R
import com.abrah.nightmare.three.ObjectNode

/** ⭐ A slot for every side of the 3D object [nodeId], wired or not: an empty one has no source. */
internal fun sideSlots(state: CanvasState, nodeId: String, types: Map<String, NodeType>, imageFor: (String) -> ImageBitmap?): List<ReferenceSlot> {
    val wired = referenceSlots(state, nodeId, ObjectNode.Side.entries.map { it.port }, types, imageFor).associateBy { it.port }
    return ObjectNode.Side.entries.map { wired[it.port] ?: ReferenceSlot(it.port, sourceNode = "", picture = null) }
}

/**
 * ⭐ Image to 3D's pictures from the other sides (GitHub #262), in the References row's place and out of its pieces: each side has its own box under its
 * name, all optional. Advanced has the same pictures on wires.
 */
@Composable
internal fun ObjectSides(slots: List<ReferenceSlot>, onAdd: (uri: String, side: String) -> Unit, onReplace: (String, String) -> Unit, onRemove: (String) -> Unit) {
    // ⚠ Saveable, as the References row's: the picker is another activity.
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    var replacing by rememberSaveable { mutableStateOf<String?>(null) }
    val pickNew = rememberImagePick { uri -> picking?.let { onAdd(uri, it) }; picking = null }
    val pickReplace = rememberImagePick { uri -> replacing?.let { onReplace(it, uri) }; replacing = null }
    val names = remember { NameSizes() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        com.abrah.nightmare.ui.NameWithInfo(stringResource(R.string.object_sides), stringResource(R.string.object_sides_hint), style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (s in slots) {
                val name = stringResource(ObjectNode.side(s.port)!!.title)
                if (s.sourceNode.isEmpty()) EmptyPictureRow(name, Modifier.weight(1f), stacked = true, names = names) { picking = s.port; pickNew() }
                else Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TileName(name, row = names)
                    ReferenceTile(s, null, stringResource(R.string.object_side_remove, name), { onRemove(s.port) }) { replacing = s.sourceNode; pickReplace() }
                }
            }
        }
        Text(stringResource(R.string.object_sides_time), style = com.abrah.nightmare.ui.NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
