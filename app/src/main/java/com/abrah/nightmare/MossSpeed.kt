package com.abrah.nightmare

import java.io.File

/**
 * ⭐⭐ When MOSS-Image's own speed-up LoRA ([ModelSpec.ownLora]) goes along with a picture (GitHub #239): not beside another speed-up the person
 * picked, or the model is sped up twice and its pictures come out soft; and on an import not above CFG 1, where its maker's page says
 * "smudged, overcooked" (Abraham, 2026-12-31). ⚠ Decided per picture: the engine takes its LoRAs with each one, nothing is launched anew.
 */
internal object MossSpeed {
    /**
     * ⚠ By the file's name, as [CustomModels.mossFewStep] tells a checkpoint, but stricter: "hyper" and "fast" are words of style
     * LoRAs too ("hyperrealism"), and one taken for a speed-up would cost the picture its own. `lora_latest` is
     * the file name of the SFT speed-up on its maker's page: that name alone, nothing around it.
     * ⚠ A number after "step" is a training count ("v2_step_1200"). A style LoRA called "turbo" or "lightning" is still taken for one: a name cannot tell.
     */
    private val NAME = Regex(
        "^(?i:lora_latest)$|(?i:distil)|(?i:dmd2?|turbo|lightning)(?![a-z])|(?<![A-Za-z])(?i:lcm)(?![a-z])|(?<![0-9])(10|[2-9])[-_ ]?(?i:steps?)(?![a-z]|[-_ ]?[0-9]{2})",
    )

    fun isSpeedUp(file: String): Boolean = NAME.containsMatchIn(File(file).name.removeSuffix(".safetensors"))

    /** [picked]: file and strength; one at 0 does nothing. */
    fun picksOne(picked: List<Pair<String, Double>>): Boolean = picked.any { (f, s) -> s != 0.0 && isSpeedUp(f) }

    /**
     * ⚠ Pure: whether [spec]'s own LoRA goes along. ⚠ [folded]: the 8 Gen 1's runner has it inside its pack ([HexAnima.mossEnv]) and cannot
     * leave it out, an import's neither; that route has no CFG.
     */
    fun ownGoes(spec: ModelSpec, cfg: Double, picked: List<Pair<String, Double>>, folded: Boolean): Boolean =
        folded || spec.family != Family.MOSS || !(picksOne(picked) || (spec.isCustom && cfg > 1.0))

    enum class LeftOut { PICKED, CFG }

    /** ⭐ Why an import's own one stays out, or null where it goes along: the words of its switch under the LoRAs ([com.abrah.nightmare.canvas.OwnSpeedRow]). */
    fun leftOut(spec: ModelSpec, cfg: Double, picked: List<Pair<String, Double>>, folded: Boolean = false): LeftOut? = when {
        ownGoes(spec, cfg, picked, folded) -> null
        picksOne(picked) -> LeftOut.PICKED
        else -> LeftOut.CFG
    }

    /** ⭐ What a picture's request carries: [spec]'s own LoRA first, where it goes along, then the [picked] ones. [dir]: the model's folder. */
    fun sent(spec: ModelSpec, dir: File, cfg: Double, picked: List<Pair<String, Double>>, folded: Boolean, weight: Double = 1.0): List<Pair<String, Double>> =
        listOfNotNull(spec.takeIf { ownGoes(it, cfg, picked, folded) }?.ownLoraFile(dir)?.let { it.absolutePath to weight }) + picked

    /** ⭐ The run log's words for the own one where it goes along: without them a log showed the picked LoRAs alone, and "none" for none. */
    fun told(spec: ModelSpec, dir: File, cfg: Double, picked: List<Pair<String, Double>>, folded: Boolean): String? =
        if (spec.family != Family.MOSS || sent(spec, dir, cfg, picked, folded).size == picked.size) null
        else "the app's speed-up LoRA, ${CustomModels.mossSpeedSteps(dir)} steps"
}
