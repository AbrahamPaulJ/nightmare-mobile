package com.abrah.nightmare.canvas

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.Family
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.MossModes
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.NoteTextStyle

/** ⭐ [knob]'s good values for a model made for few steps. */
internal data class MadeFor(val spec: ModelSpec, val from: Double, val to: Double)

/** Over this a model is no few-step one: 16 is FLUX.3 Klein's. */
private const val FEW_STEPS = 16

/**
 * ⭐ Steps and CFG as the maker's page gives them, where that is a range or not CFG 1 (docs/MODELS.md). ⚠ Only models with a speed-up inside.
 * HyperSpire is not here: its page allows it as an ordinary model too, at 30 steps and more.
 */
private val MAKERS = mapOf(
    "realisticvisionhyper" to (4.0..6.0 to 1.5..2.0),
    "sdxl_intorealism_ultra_v11" to (6.0..12.0 to 1.5..2.0),
    "sdxl_gonzalomo_v7_dmd2" to (8.0..20.0 to 1.0..2.5),
)

/**
 * ⚠ Pure: what [spec] is made for on the Steps or CFG slider, while [current] is something else; null when there is nothing to say.
 * ⭐ Only a model made for few steps (turbo, distilled, DMD2, Hyper): for the others any number is a matter of taste.
 * ⚠ Not an import: what its file is made for is not known.
 */
internal fun madeFor(spec: ModelSpec?, knob: String, current: String): MadeFor? {
    if (spec == null || spec.isCustom) return null
    val maker = MAKERS[spec.id]
    if (maker == null && (spec.steps > FEW_STEPS || spec.cfg != 1.0)) return null
    val good = when (knob) {
        "cfg" -> maker?.second ?: 1.0..1.0
        "steps" -> when {
            maker != null -> maker.first
            MossModes.kindOf(spec.id) == MossModes.Kind.SIX -> 6.0..8.0
            spec.id == "nitrofusion2" -> 1.0..2.0
            // ⭐ Anima Turbo's own card: 8 to 12.
            spec.family == Family.ANIMA_DIT && spec.steps == 10 -> 8.0..12.0
            else -> spec.steps.toDouble()..spec.steps.toDouble()
        }
        else -> return null
    }
    val now = current.trim().toDoubleOrNull() ?: return null
    return if (now in good) null else MadeFor(spec, good.start, good.endInclusive)
}

/** 8 and 1.5, never 8.0. */
internal fun plain(v: Double) = if (v == Math.floor(v)) v.toInt().toString() else v.toString()

/** ⭐ "Recommended for the 4-step model: 4", under the slider (Abraham, 2026-12-29). It never blocks. */
@Composable
internal fun MadeForLine(made: MadeFor) {
    val from = plain(made.from)
    val value = if (made.from == made.to) from else stringResource(R.string.steps_from_to, from, plain(made.to))
    Text(
        when (MossModes.kindOf(made.spec.id)) {
            MossModes.Kind.FOUR, MossModes.Kind.FAST -> stringResource(R.string.recommended_4_step, value)
            MossModes.Kind.SIX -> stringResource(R.string.recommended_8_step, value)
            else -> stringResource(R.string.recommended_for, made.spec.label, value)
        },
        style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
