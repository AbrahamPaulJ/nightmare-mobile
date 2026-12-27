package com.abrah.nightmare.canvas

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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

/** ⭐ The ready figures as a row to swipe, the same for every model: a tap makes one the node's control picture. */
@Composable
internal fun ReadyPoseRow(onPick: (ReadyPose) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(stringResource(R.string.cn_ready_poses), style = MaterialTheme.typography.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            for (p in ReadyPose.entries) Column(
                Modifier.width(72.dp).clip(RoundedCornerShape(Radius.control)).clickable(role = Role.Button) { onPick(p) },
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                val picture = remember(p) { OpenPoseRender.render(listOf(p.pose(0.75f)), 216, 288).asImageBitmap() }
                Image(
                    picture, null,
                    Modifier.width(72.dp).height(96.dp).clip(RoundedCornerShape(Radius.control)).background(MaterialTheme.colorScheme.surfaceVariant),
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
    val f = java.io.File(java.io.File(context.filesDir, "drawings"), "pose_${pose.name.lowercase()}_${width}x$height.png")
    if (f.length() == 0L) {
        val part = java.io.File(f.path + ".part")
        com.abrah.nightmare.writePng(part, OpenPoseRender.render(listOf(pose.pose(width.toFloat() / height)), width, height))
        if (!part.renameTo(f)) throw java.io.IOException("the picture could not be kept")
    }
    return f.absolutePath
}
