package com.abrah.nightmare.canvas

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.R

/** ⭐ "Predict some steps" as the settings have it ([com.abrah.nightmare.Prefs.ditSpectrum]): one state, one function, two places. */
internal data class SpectrumSwitch(val on: Boolean, val onToggle: (Boolean) -> Unit)

internal val LocalSpectrum = androidx.compose.runtime.compositionLocalOf<SpectrumSwitch?> { null }

/** ⚠ Under this many steps the engine predicts none (`dit/094`). */
internal const val SPECTRUM_MIN_STEPS = 8

/** ⭐ Under the Steps knob (GitHub #249), only for the models it reaches. [steps]: the knob's value, or all of a sweep's. */
@Composable
internal fun SpectrumRow(spec: ModelSpec?, steps: List<String>) {
    val switch = LocalSpectrum.current ?: return
    if (spec?.family !in BackendProcess.SPECTRUM_FAMILIES) return
    val most = steps.mapNotNull { it.toDoubleOrNull() }.maxOrNull()
    BoolKnobRow(
        stringResource(R.string.steps_predict), stringResource(R.string.dit_spectrum_hint), switch.on, switch.onToggle,
        note = if (most != null && most < SPECTRUM_MIN_STEPS) stringResource(R.string.steps_predict_few) else null,
    )
}
