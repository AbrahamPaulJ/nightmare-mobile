package com.abrah.nightmare.canvas

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.BatchParams
import com.abrah.nightmare.DitRoute
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.R
import com.abrah.nightmare.SdSampler

/** ⭐ "Predict some steps" as the settings have it ([com.abrah.nightmare.Prefs.ditSpectrum]): one state, one function, two places. */
internal data class SpectrumSwitch(val on: Boolean, val onToggle: (Boolean) -> Unit)

internal val LocalSpectrum = androidx.compose.runtime.compositionLocalOf<SpectrumSwitch?> { null }

/** ⚠ Under this many steps the engine predicts none (`dit/094`). */
internal const val SPECTRUM_MIN_STEPS = 8

/**
 * ⭐ How many steps the engine draws of [steps] when it starts from a picture at [denoise] under 1: as `pipeline/image.cpp` cuts its list
 * (`t_enc`), in its own 32-bit arithmetic.
 */
internal fun stepsDrawn(steps: Int, denoise: Double): Int =
    if (denoise >= 1.0) steps else minOf((steps * denoise.toFloat()).toInt() + 1, steps)

/** ⭐ Under the Steps knob (GitHub #249), only for the models it reaches. [steps]: the knob's value, or all of a sweep's. */
@Composable
internal fun SpectrumRow(node: Node, type: NodeType?, steps: List<String>) {
    val switch = LocalSpectrum.current ?: return
    val spec = ModelCatalog.byId(node.params["model"].orEmpty())
    if (spec?.family !in BackendProcess.SPECTRUM_FAMILIES) return
    // ⚠ An 8 Gen 1's own runner never gets it ([BackendProcess]: only where the launch has no such runner).
    // ⚠ Nor the GPU's own program ([com.abrah.nightmare.GpuSteps]).
    if (com.abrah.nightmare.GpuSteps.wants(spec)) return
    if (DitRoute.hexAnima(spec) && (type as? SdSampler)?.offHexAnima(node, spec) != true) return
    val denoise = if (node.inputs["image"] == null) 1.0 else {
        val armed = BatchParams.armed(node, "denoise")?.let { BatchParams.valuesOf("denoise", it, node) }.orEmpty()
        armed.ifEmpty { listOfNotNull(type?.effectiveParams(node)?.get("denoise")) }.mapNotNull { it.toDoubleOrNull() }.maxOrNull() ?: 1.0
    }
    val most = steps.mapNotNull { it.toDoubleOrNull() }.maxOrNull()?.let { stepsDrawn(it.toInt(), denoise) }
    BoolKnobRow(
        stringResource(R.string.steps_predict), stringResource(R.string.dit_spectrum_hint), switch.on, switch.onToggle,
        note = if (most != null && most < SPECTRUM_MIN_STEPS) stringResource(R.string.steps_predict_few) else null,
    )
}
