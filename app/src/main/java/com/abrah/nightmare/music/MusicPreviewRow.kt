package com.abrah.nightmare.music

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.Radius
import com.abrah.nightmare.ui.Space
import com.abrah.nightmare.ui.StudioTextButton

/**
 * ⭐⭐ The live preview's control ([MusicPreview]): "0:23 of the song is ready" and Listen / Stop. Nothing while there
 * is nothing to hear. ⚠ Called by EVERY run surface (the canvas run log, [com.abrah.nightmare.canvas.RunFrame] for
 * the Default view and Chat), so a song made from any of them can be heard early: a control on one of three would be
 * the one the user opens first without it (CLAUDE.md, find the sibling).
 */
@Composable
fun MusicPreviewRow(modifier: Modifier = Modifier) {
    val s by MusicPreview.state.collectAsState()
    if (!s.shown) return
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.control))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(start = Space.m, end = Space.xs, top = 2.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (s.done) stringResource(R.string.music_preview_done)
            else stringResource(R.string.music_preview_ready, MusicAudio.clock(s.seconds.toInt())),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        StudioTextButton(onClick = { MusicPreview.toggle() }) {
            Text(stringResource(if (s.playing) R.string.music_preview_stop else R.string.music_preview_listen))
        }
    }
}
