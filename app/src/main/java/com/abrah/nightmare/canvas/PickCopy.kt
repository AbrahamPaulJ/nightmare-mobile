package com.abrah.nightmare.canvas

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.PickedFiles
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.StudioOutlinedButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ⚠ The app's own, not a composition's: a pick whose page is recomposed or turned while its file is copied would be lost,
 * the photo with it.
 */
private val pickScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/**
 * ⚠ Main thread only: the copiers with a copy under way, by [PickCopy.id]. Turning the phone makes the page anew; without
 * this its dialog and Cancel went while the copy ran on, and another flow could be opened before the picture landed.
 */
private val running = HashMap<String, PickCopy>()

/**
 * ⭐ A picked file on its way into the app ([PickedFiles]), then to the node: every picker lands through [bring], so none
 * can keep an address of its own.
 */
internal class PickCopy(context: Context, private val id: String) {
    private val app = context.applicationContext

    /** 0..1 of the file being copied, null while its size is not known. */
    var share by mutableStateOf<Float?>(null)
        private set

    /** ⭐ A copy that takes long enough to be noticed. */
    var showing by mutableStateOf(false)
        private set

    private var job: Job? = null

    /** ⚠ The newest pick's number: a cancelled one still waiting on its file must not hide the next one's dialog. */
    @Volatile private var newest = 0

    /**
     * ⚠⚠ [land] is taken when the picker answers, and runs once with what the node keeps for each of [uris], unless the copy
     * is cancelled. The dialog keeps the page as it is meanwhile, so the picture cannot land on another node.
     */
    fun bring(uris: List<Uri>, land: (List<String>) -> Unit) {
        if (uris.isEmpty()) return
        val turn = ++newest
        share = null
        running[id] = this
        job = pickScope.launch {
            val slow = launch { delay(SHOW_AFTER_MS); if (turn == newest) showing = true }
            try {
                val held = withContext(Dispatchers.IO) {
                    uris.map { uri -> PickedFiles.bring(app, uri, stopped = { !isActive }) { if (turn == newest) share = it } }
                }
                // ⚠ The dialog goes first: what lands may open a sheet of its own.
                slow.cancel()
                if (turn == newest) showing = false
                land(held)
            } finally {
                if (turn == newest) {
                    showing = false
                    share = null
                    running.remove(id)
                }
            }
        }
    }

    /** ⚠ Hidden at once: a read a cloud drive holds up ends only when it answers, and its file is then dropped. */
    fun cancel() {
        job?.cancel()
        showing = false
    }

    private companion object {
        const val SHOW_AFTER_MS = 300L
    }
}

/** ⭐ The one copier a picker holds, with its dialog. ⚠ Called unconditionally, beside the picker's launchers. */
@Composable
internal fun rememberPickCopy(): PickCopy {
    val ctx = LocalContext.current
    val id = rememberSaveable { java.util.UUID.randomUUID().toString() }
    val copy = remember(id) { running[id] ?: PickCopy(ctx, id) }
    if (copy.showing) {
        AlertDialog(
            // ⚠ Not by a tap outside: that would drop the pick. Cancel says so.
            onDismissRequest = {},
            title = { Text(stringResource(R.string.pick_copying)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val share = copy.share
                    if (share == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(progress = { share }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {},
            dismissButton = { StudioOutlinedButton(onClick = copy::cancel) { Text(stringResource(R.string.cancel)) } },
        )
    }
    return copy
}
