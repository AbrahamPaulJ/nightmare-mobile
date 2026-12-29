package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.InpaintFix
import com.abrah.nightmare.Node
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.NoteTextStyle
import com.abrah.nightmare.ui.ToolCard
import com.abrah.nightmare.ui.ToolRow

/**
 * ⭐ "Inpaint fix" ([InpaintFix]) on Anima's Inpaint: the switch, or its download in the same place while the file is not here. ⚠ Said quietly,
 * not as an error: nothing waits for it. Locked and off under Depth, and what it was comes back.
 */
@Composable
internal fun InpaintFixRow(
    node: Node, row: ToolRow?, busy: Boolean, onInstall: ((String) -> Unit)?, onCancel: (() -> Unit)?, onDelete: ((String) -> Unit)?, onChange: (Boolean) -> Unit,
) {
    if (row != null && (!row.installed || row.progress != null)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.inpaint_fix_missing), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ToolCard(
                row = row, busy = busy, onInstall = { onInstall?.invoke(InpaintFix.ID) }, onCancel = { onCancel?.invoke() },
                detail = stringResource(controlNetAbout(InpaintFix.ID)), terms = controlNetTerms(InpaintFix.ID), onDelete = { onDelete?.invoke(InpaintFix.ID) },
            )
        }
        return
    }
    val rests = InpaintFix.rests(node)
    BoolKnobRow(
        label = InpaintFix.PARAM.localizedKnobLabel(), hint = stringResource(R.string.hint_inpaint_fix),
        checked = !rests && InpaintFix.wanted(node.params), enabled = !rests, onChange = onChange,
    )
}
