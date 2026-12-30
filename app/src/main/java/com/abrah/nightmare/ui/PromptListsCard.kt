package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.PromptListRow
import com.abrah.nightmare.R

/** ⭐ The dice's lists for the Models page, and what their card can do. [onLook]: whether there are newer ones, asked as Tools opens. */
class PromptListsSlot(
    val rows: List<PromptListRow>,
    val onInstall: (family: String) -> Unit = {},
    val onCancel: () -> Unit = {},
    val onDelete: (family: String) -> Unit = {},
    val onLook: () -> Unit = {},
)

/** ⭐ "360 prompts, 245 kB", or as much of it as is known. */
@Composable
internal fun promptListSize(count: Int?, bytes: Long?): String? =
    if (count == null || bytes == null) null else stringResource(R.string.prompt_list_size, count, addonSize(bytes))

/**
 * ⭐ The dice's prompt lists in one card, a row per model (Abraham, 2026-12-30: "update or delete it in Models"), in [AddonCard]'s look.
 * ⚠ Its buttons are out of a ⋮: each row has its own.
 */
@Composable
internal fun PromptListsCard(slot: PromptListsSlot) {
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    // ⚠ One at a time ([com.abrah.nightmare.PromptListStore.install]).
    val busy = slot.rows.any { it.progress != null }
    Card(
        Modifier.fillMaxWidth(),
        shape = AddonCardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(start = Space.l, end = Space.s, top = Space.m, bottom = Space.m), verticalArrangement = Arrangement.spacedBy(Space.m)) {
            Text(stringResource(R.string.prompt_lists_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            for (row in slot.rows) PromptListLine(row, busy, slot) { deleting = row.family }
        }
    }
    slot.rows.firstOrNull { it.family == deleting && it.installed }?.let { row ->
        ConfirmDelete(
            title = stringResource(R.string.models_delete_title, stringResource(R.string.prompt_list_of, row.name)),
            body = stringResource(R.string.prompt_list_delete_body, addonSize(row.bytes ?: 0L)),
            onConfirm = { slot.onDelete(row.family) },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun PromptListLine(row: PromptListRow, busy: Boolean, slot: PromptListsSlot, onDelete: () -> Unit) = Column(Modifier.fillMaxWidth()) {
    val buttons: @Composable () -> Unit = {
        when {
            row.progress != null -> StudioOutlinedButton(onClick = slot.onCancel, contentPadding = CardButton) { Text(stringResource(R.string.cancel)) }
            row.installed -> {
                StudioOutlinedButton(onClick = onDelete, colors = dangerOutlinedColors(), contentPadding = CardButton) { Text(stringResource(R.string.delete)) }
                if (row.update) StudioOutlinedButton(onClick = { slot.onInstall(row.family) }, enabled = !busy, contentPadding = CardButton) { Text(stringResource(R.string.update)) }
            }
            else -> StudioOutlinedButton(onClick = { slot.onInstall(row.family) }, enabled = !busy, contentPadding = CardButton) { Text(stringResource(R.string.download)) }
        }
    }
    // ⚠ Two buttons go under the text: beside it they left a Russian line three words wide on a 320dp phone.
    val two = row.installed && row.update && row.progress == null
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = Space.s)) {
            Text(row.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            promptListSize(row.count, row.bytes)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (!two) buttons()
    }
    if (two) Row(Modifier.fillMaxWidth().padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s, Alignment.End)) { buttons() }
    row.progress?.let { p ->
        StudioLinearProgress(if (p.total > 0) ({ p.fraction }) else null, modifier = Modifier.fillMaxWidth().padding(top = Space.s, end = Space.s))
    }
}
