package com.abrah.nightmare.ui

import com.abrah.nightmare.ui.StudioTextButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R

/**
 * ⭐⭐ What this phone's NPU is, and what that means for the catalogue.
 *
 * ⚠⚠ It exists because **"Snapdragon 8 Gen 2 or newer" is not the requirement
 * and never was** — it is a date test, and the hardware is not ordered by date.
 * Two numbers decide everything: the HTP **arch** and its **VTCM**. Neither can
 * be read off the marketing name, and one of them (VTCM) is cut down on the "s"
 * tier of chips that are otherwise newer.
 *
 * ⚠ The measured/assumed distinction is shown, not hidden. An assumption is
 * good enough to pick a download and **not** good enough to tell someone their
 * phone works.
 */
@Composable
fun DeviceSheet(
    caps: DeviceProbe.Caps,
    onDismiss: () -> Unit,
    /** ⭐ The download the measuring needs, or null ([com.abrah.nightmare.HarnessViewModel.chipCheck]). */
    chipCheck: com.abrah.nightmare.ModelInstaller.Progress? = null,
    onCancel: () -> Unit = {},
) {
    StudioDialog(
        ownScroll = true,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.device_title)) },
        text = {
            // ⚠ Scrolls: an AlertDialog does not scroll its own text slot (as [BatchSheet]).
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(androidx.compose.ui.unit.Dp(2f))) {
                if (chipCheck != null) WorkBanner(stringResource(R.string.chip_checking), chipCheck, onCancel, sizes = true)
                Field(stringResource(R.string.device_chip), caps.soc.ifBlank { stringResource(R.string.device_unknown) })
                // ⚠ No Hexagon, nothing to measure: the three rows showed the floor's v68 and 2 MB above the line that says there is none.
                if (caps.qualcomm) {
                    Field(stringResource(R.string.device_htp_arch), stringResource(R.string.device_arch_value, caps.arch))
                    Field(stringResource(R.string.device_vtcm), stringResource(R.string.device_mb, caps.vtcmMb))
                    Field(
                        stringResource(R.string.device_source),
                        // ⚠⚠ `--device_info` reads arch and VTCM from the hardware
                        // and needs no model, no context and no server — so the
                        // answer is available before a gigabyte is committed to.
                        if (caps.measured) stringResource(R.string.device_measured)
                        else stringResource(R.string.device_assumed),
                    )
                }
                Spacer()

                // ⚠ The one that actually strands a user: without a Skel for
                // this arch the NPU cannot initialise AT ALL, whatever model is
                // installed, and the error names neither the arch nor the file.
                // ⭐ Not a Snapdragon at all (GitHub #85): no NPU model runs, and says so before any download.
                if (!caps.qualcomm) {
                    Text(
                        stringResource(R.string.device_no_snapdragon, caps.soc.ifEmpty { stringResource(R.string.flow_this_chip) }),
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer()
                } else if (!caps.staged) {
                    Text(
                        // ⭐ A chip newer than every Skel we ship says so in words, not "v99".
                        if (caps.npuTooNew) stringResource(
                            R.string.device_npu_too_new,
                            caps.soc.ifEmpty { "?" },
                            "v" + (DeviceProbe.STAGED_ARCHES.maxOrNull() ?: 0),
                        ) else stringResource(
                            R.string.device_qnn_missing,
                            caps.arch,
                            DeviceProbe.STAGED_ARCHES.joinToString { "v$it" },
                        ),
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Spacer()
                }

                // ⭐ The catalogue, counted against THIS device — which is the
                // question the numbers above are being asked in service of.
                //
                // ⚠⚠ `builtIn`, NOT `all`: an imported model has no published
                // build, so `buildFor` answers null for it and it would drag
                // both halves of this fraction the wrong way — "4 of 16" when
                // the user imports one, as though importing it had cost them a
                // supported model. This line is about OUR catalogue against
                // this chip, and a custom model makes no arch claim at all.
                val runnable = ModelCatalog.builtIn.count { it.buildFor(caps) != null && !it.hiddenHere(caps, here = false) && com.abrah.nightmare.MossModes.counts(it.id, caps) }
                Field(
                    stringResource(R.string.device_models_runnable),
                    stringResource(R.string.device_of_total, runnable, ModelCatalog.builtIn.count { !it.hiddenHere(caps, here = false) && com.abrah.nightmare.MossModes.counts(it.id, caps) }),
                )
                val tiers = ModelCatalog.builtInFor(caps).firstOrNull()?.buildFor(caps)?.tier
                if (tiers != null) Field(stringResource(R.string.device_sd15_build), tiers.removePrefix("_"))
                Field(
                    "SDXL",
                    if (ModelCatalog.sdxlRunsOn(caps)) stringResource(R.string.device_supported)
                    // ⚠ Names the smallest requirement of any SDXL file we offer (SdxlOldChipBuildsTest holds the two together).
                    else stringResource(R.string.device_sdxl_requirement),
                )

                if (!caps.measured && caps.qualcomm) {
                    Spacer()
                    Text(
                        stringResource(R.string.device_measure_note),
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { StudioButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun Field(name: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = NoteTextStyle, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Spacer() = Text("", style = NoteTextStyle)
