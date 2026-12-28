package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.R
import com.abrah.nightmare.Recommended

/** ⭐⭐ First launch, step 1: which view to open on (the user's call, 2026-10-08). Changeable in Settings. */
@Composable
fun StartViewDialog(onDefault: () -> Unit, onAdvanced: () -> Unit) = AlertDialog(
    onDismissRequest = {},
    title = { Text(stringResource(R.string.view_ask_title)) },
    text = { Text(stringResource(R.string.view_ask_body)) },
    confirmButton = { StudioButton(onClick = onDefault) { Text(stringResource(R.string.view_ask_nodes)) } },
    dismissButton = { StudioOutlinedButton(onClick = onAdvanced) { Text(stringResource(R.string.view_ask_graph)) } },
)

/**
 * ⭐⭐ First launch, step 2, a fresh install only: the small model or the best one (the user, 2026-12-22: "Offer 2 defaults
 * on install"). The tap on a card IS the choice, so there is no button; nothing downloads until Run or Download asks.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun StartModelDialog(start: Recommended.Start, caps: DeviceProbe.Caps, onPick: (ModelSpec) -> Unit) =
    // ⚠ Not [AlertDialog]: with no button it still keeps a button's row, an empty band under the cards.
    BasicAlertDialog(onDismissRequest = {}) {
        Surface(shape = AlertDialogDefaults.shape, color = AlertDialogDefaults.containerColor) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(Space.xl),
                verticalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                Text(
                    stringResource(R.string.start_model_title),
                    Modifier.padding(bottom = Space.xs),
                    style = MaterialTheme.typography.headlineSmall,
                    color = AlertDialogDefaults.titleContentColor,
                )
                StartCard(stringResource(R.string.start_model_fastest), start.fastest, caps, onPick)
                StartCard(stringResource(R.string.start_model_quality), start.quality, caps, onPick)
            }
        }
    }

@Composable
private fun StartCard(title: String, spec: ModelSpec, caps: DeviceProbe.Caps, onPick: (ModelSpec) -> Unit) =
    StudioCard(onClick = { onPick(spec) }) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            SectionHeading(title, note = spec.label)
            // ⭐ What a tap gets (the size, and the time where it was measured on this chip), so the choice means something.
            val time = Recommended.timeOf(spec, caps)
            Text(
                if (time == null) stringResource(R.string.start_model_picture, "${spec.native.width}x${spec.native.height}")
                else stringResource(R.string.start_model_picture_time, time.size, time.seconds),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            spec.buildFor(caps)?.let {
                Text(
                    stringResource(R.string.start_model_size, gb2(it.bytes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
