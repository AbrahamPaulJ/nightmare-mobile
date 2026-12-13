package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import com.abrah.nightmare.SharedFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ⭐⭐ **Free space** (TG-023, `docs/ALPHA.md` §2): the ONE place that finds second copies of a model part on the phone
 * (imports, Mr.J downloads and catalogue models alike, by content: [SharedFiles.scan]) and shows each file and what it
 * saves BEFORE anything is deleted. On the Models list and in Settings, Advanced (where Duplicate model files was),
 * the same composable: Clean temp files' shape (scan, the total, [ConfirmDelete]).
 */
@Composable
fun FreeSpaceSection(
    busy: Boolean,
    onFree: (List<SharedFiles.Dup>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<SharedFiles.Dup>?>(null) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.dup_title), style = MaterialTheme.typography.labelLarge)
        Text(stringResource(R.string.dup_body), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        StudioOutlinedButton(
            enabled = !scanning && !busy,
            onClick = {
                scanning = true
                found = null
                scope.launch {
                    // ⚠ Off the main thread: it reads the ends of every same-size pair and hashes the ones that match.
                    val r = withContext(Dispatchers.IO) {
                        runCatching { SharedFiles.scanInstalled(ctx) { f -> checking = f.name } }.getOrDefault(emptyList())
                    }
                    scanning = false
                    checking = null
                    found = r
                }
            },
        ) { Text(stringResource(R.string.dup_action)) }
        if (scanning) {
            Text(
                checking?.let { stringResource(R.string.dup_checking, it) } ?: stringResource(R.string.dup_looking),
                style = NoteTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (found?.isEmpty() == true) {
            Text(stringResource(R.string.dup_none), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    // ⚠ Only a real delete gets [ConfirmDelete] (`docs/UI.md` §8.2); "no duplicates" is said inline above.
    found?.takeIf { it.isNotEmpty() }?.let { dups ->
        val shared = stringResource(R.string.dup_shared_folder)
        fun label(id: String) = if (id == com.abrah.nightmare.CustomModels.DIT_SHARED) shared else ModelCatalog.byId(id)?.label ?: id
        val lines = dups.map { d ->
            stringResource(
                R.string.dup_line,
                d.copy.name,
                String.format(java.util.Locale.ROOT, "%.2f GB", d.bytes / 1e9),
                label(d.copy.parentFile?.name.orEmpty()),
                label(d.keep.parentFile?.name.orEmpty()),
            )
        }
        ConfirmDelete(
            title = stringResource(R.string.dup_confirm, (dups.sumOf { it.bytes } shr 20).toInt()),
            body = lines.joinToString("\n") + "\n\n" + stringResource(R.string.dup_confirm_body),
            onConfirm = {
                found = null
                onFree(dups)
            },
            onDismiss = { found = null },
        )
    }
}
