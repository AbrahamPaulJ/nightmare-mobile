package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.BlankDiagnosis.Depth
import com.abrah.nightmare.R
import com.abrah.nightmare.RunAlert

/** ⭐ What a kept picture's Diagnose offers: the renders each [Depth] takes here, the picture's own time (null when not kept), and the start. */
data class DiagnoseOffer(val runs: Map<Depth, Int>, val pictureMs: Long?, val onStart: (Depth) -> Unit)

/**
 * ⭐ Diagnose on a picture asks how much first (the user, 2026-12-20: "let user adjust the diagnose, like how many runs").
 * `docs/UI.md` §8.10's radios with a recommended default. ⚠ Named by what each is FOR, not by a number: which renders you get
 * depends on their order, so "4 runs" alone says nothing.
 */
@Composable
internal fun DiagnosePictureDialog(offer: DiagnoseOffer, onDismiss: () -> Unit, onStart: (Depth) -> Unit) {
    var depth by rememberSaveable { mutableStateOf(Depth.QUICK) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.diagnose)) },
        text = { DiagnosePictureContent(offer, depth) { depth = it } },
        dismissButton = { StudioOutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { StudioButton(onClick = { onStart(depth) }) { Text(stringResource(R.string.diagnose)) } },
    )
}

/** ⭐ Apart from the window, so a screenshot test can draw it ([RunOnContent]'s split). */
@Composable
internal fun DiagnosePictureContent(offer: DiagnoseOffer, depth: Depth, modifier: Modifier = Modifier, onDepth: (Depth) -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.diagnose_picture_note), style = MaterialTheme.typography.bodyMedium)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (d in Depth.entries) {
                val runs = offer.runs[d] ?: continue
                val (name, what) = when (d) {
                    Depth.SPEED -> R.string.diagnose_speed to R.string.diagnose_speed_detail
                    Depth.QUICK -> R.string.diagnose_quick to R.string.diagnose_quick_detail
                    Depth.FULL -> R.string.diagnose_full to R.string.diagnose_full_detail
                }
                RadioChoice(
                    selected = d == depth,
                    label = stringResource(name) + if (d == Depth.QUICK) " " + stringResource(R.string.run_on_recommended) else "",
                    detail = diagnoseCost(d, runs, offer.pictureMs) + "\n" + stringResource(what),
                ) { onDepth(d) }
            }
        }
    }
}

/**
 * ⭐ "5 runs, at least 3 min 20 s". ⚠ "At least", never "about", past the first: a leg with a part on the CPU takes longer than the
 * picture did, by an amount only that phone knows. The old text promised "17 times as long", which was wrong for those.
 */
@Composable
private fun diagnoseCost(depth: Depth, runs: Int, pictureMs: Long?): String {
    if (pictureMs == null || pictureMs <= 0) return stringResource(R.string.diagnose_runs, runs)
    val time = RunAlert.formatTook(pictureMs * runs)
    return stringResource(if (depth == Depth.SPEED) R.string.diagnose_runs_about else R.string.diagnose_runs_at_least, runs, time)
}
