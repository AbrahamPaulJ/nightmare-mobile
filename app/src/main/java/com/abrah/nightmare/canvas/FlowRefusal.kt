package com.abrah.nightmare.canvas

import androidx.annotation.StringRes
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.archLabel

/** ⭐ A refusal as its string and what fills it, so a test reads it with no screen. */
internal data class Refusal(@StringRes val res: Int, val args: List<Any> = emptyList())

/**
 * ⚠ Pure: why this phone cannot open [r], for its dimmed card. [chip] is the phone's own name. The chip's generation is blamed only
 * where it is the reason: a new enough chip with too little RAM is told the RAM (Wan 2.2 14B on 8 GB, 2026-12-26).
 */
internal fun flowRefusal(r: Recipe, caps: DeviceProbe.Caps, chip: String): Refusal {
    if (!caps.qualcomm) return Refusal(R.string.flow_no_snapdragon, listOf(chip))
    if (!r.v73RunsOn(caps)) r.v73Specs(caps).map { it.ramNeeded(caps) }.filter { it > 0 }.minOrNull()?.let { return Refusal(R.string.needs_ram_gb, listOf(Prefs.ramClassGb(it))) }
    if (!r.chipOpen(caps)) return Refusal(R.string.flow_unsupported, listOf(chip, caps.arch, r.minArch, archLabel(r.minArch)))
    // ⭐ A tool's own gate: with the RAM left out it says whether the chip was the reason.
    r.offeredOn?.let { on -> if (!on(caps)) return if (on(caps.copy(ramBytes = 0))) Refusal(R.string.needs_ram_gb, listOf(12)) else Refusal(R.string.cannot_run_it) }
    val models = r.models?.invoke().orEmpty()
    val ram = models.map { it.ramNeeded(caps) }.filter { it > 0 }.minOrNull()
    if (ram != null) return Refusal(R.string.needs_ram_gb, listOf(Prefs.ramClassGb(ram)))
    return models.singleOrNull()?.takeIf { it.videoFp16Blocked(caps) }?.let { Refusal(R.string.video_fp16_blocked, listOf(it.label)) }
        ?: Refusal(R.string.cannot_run_it)
}

/** ⚠ Pure: why Run refuses a video model that has no build here ([ModelSpec.buildFor]): its RAM where the chip would do, else the chip. */
internal fun videoRefusal(model: ModelSpec, caps: DeviceProbe.Caps): Refusal {
    val ram = model.ramNeeded(caps)
    return if (ram > 0) Refusal(R.string.models_needs_ram, listOf(model.label, caps.ramBytes shr 30, Prefs.ramClassGb(ram)))
    else Refusal(R.string.models_needs_arch, listOf(model.label, model.builds.minOf { it.minArch }, caps.arch))
}
