package com.abrah.nightmare

import java.util.Locale

/**
 * ⭐⭐ The `loras` param's text, in one place.
 *
 * The param is a string because a workflow is JSON and a node's params are
 * flat text — `style.safetensors@0.8, film.safetensors`. Three surfaces read
 * or write it: the picker sheet ([com.abrah.nightmare.canvas.LoraSheet]), the
 * summary line on the inspector, and [SdSampler.parseLoras] at Run.
 *
 * ⚠⚠⚠ **They call the SAME tokeniser.** Three hand-rolled splits agree right
 * up until one of them learns something the others did not — which is the
 * `clipNodes` failure (`docs/ARCHITECTURE.md` §5.6) with a different noun. So
 * the splitting and the joining live here, and resolving a name to a FILE — the
 * one part that can fail, and the one part the UI must not do — stays in
 * [SdSampler.parseLoras].
 */
object LoraSpec {

    /** A LoRA the graph names, and how hard to apply it. */
    data class Entry(val name: String, val strength: Double)

    /** ⚠ Full strength, which is every trainer's default and the engine's. */
    const val FULL = 1.0

    /**
     * ⭐ The strength range the slider offers.
     *
     * ⚠ It reaches **2.0**, not 1.0: over-driving an adapter is a real
     * technique rather than a mistake, kohya and ComfyUI both assume it, and
     * the engine takes any float. A slider that cannot reach a value the
     * format documents reads as a bug in the slider.
     */
    const val MIN = 0.0
    const val MAX = 2.0
    const val STEP = 0.05

    /**
     * ⭐ The floor where a negative weight works: the DiT families (GitHub #51), whose engine takes any multiplier.
     * ⚠⚠ Not SD 1.5 / SDXL: their NPU template quantizes `lora_S` to [0, 0.25] (SDXL [0, 0.05]), so a negative
     * weight there is silently 0, the LoRA off (npuforge `SD15-LORA-CN-TEMPLATE.md`).
     */
    const val MIN_NEGATIVE = -2.0

    /** The slider's range: [MIN_NEGATIVE]..[MAX] where a negative weight works, [MIN]..[MAX] elsewhere. */
    fun range(negative: Boolean): ClosedFloatingPointRange<Double> = (if (negative) MIN_NEGATIVE else MIN)..MAX

    /**
     * ⭐ A TYPED weight's range (and a prompt tag's): -[TYPED_DIT]..[TYPED_DIT] on the DiT families, whose engine takes any
     * multiplier (the user, 2026-11-29: the slider stays ±2, a typed value goes to ±10). ⚠ SD 1.5 / SDXL keep the slider's
     * 0..2: their NPU template quantizes the LoRA scale into a fixed band, so a bigger number would be clipped unseen.
     */
    fun typedRange(negative: Boolean): ClosedFloatingPointRange<Double> = if (negative) -TYPED_DIT..TYPED_DIT else MIN..MAX
    const val TYPED_DIT = 10.0

    /**
     * ⚠ Pure: a dragged value on the [STEP] grid, kept in [range]. ⭐ Within one step of 0 it IS 0 on a
     * range that crosses it (#51: "snap to 0 near the middle"), so a drag cannot leave 0.05 behind by accident.
     */
    fun snapped(v: Double, negative: Boolean): Double {
        val r = range(negative)
        val s = Math.round(v / STEP) * STEP
        return if (negative && kotlin.math.abs(s) <= STEP) 0.0 else s.coerceIn(r.start, r.endInclusive)
    }

    /**
     * ⚠ Pure: a TYPED weight (#51: "0.35, -0.5, 1.25"), to two decimals and kept in [range]; null when it is not
     * a number. A comma is read as the decimal point, as a European keyboard types it.
     */
    fun typed(text: String, negative: Boolean): Double? {
        val v = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (v.isNaN() || v.isInfinite()) return null
        val r = typedRange(negative)
        return (Math.round(v * 100) / 100.0).coerceIn(r.start, r.endInclusive)
    }

    /**
     * Split the param. Never throws: a name that is not installed is still an
     * entry, because the sheet has to SHOW it in order for anyone to remove it
     * — a workflow that arrived from another phone is exactly that case.
     *
     * ⚠ The LAST `@`, because a filename may contain one and a strength never
     * does: `v1@2.safetensors` is a name.
     * ⚠⚠ Sanitised to a bare filename here, so nothing downstream handles a
     * `../` — a saved workflow is untrusted text.
     */
    fun parse(spec: String?): List<Entry> {
        val text = spec?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        return text.split(',').mapNotNull { piece ->
            val entry = piece.trim()
            if (entry.isEmpty()) return@mapNotNull null
            val at = entry.lastIndexOf('@')
            val strength = if (at > 0) entry.substring(at + 1).trim().toDoubleOrNull() else null
            val raw = if (strength != null) entry.substring(0, at).trim() else entry
            val name = java.io.File(raw).name
            if (name.isEmpty()) null else Entry(name, strength ?: FULL)
        }
    }

    /** The inverse of [parse]. */
    fun format(entries: List<Entry>): String =
        entries.joinToString(", ") { e ->
            if (e.strength == FULL) e.name else "${e.name}@${number(e.strength)}"
        }

    /**
     * ⚠⚠⚠ **[Locale.ROOT], and this is not a nicety.** On a phone set to a
     * comma-decimal locale — German, French, Spanish, most of Europe —
     * `"%.2f"` writes `0,80`, and the comma is this format's SEPARATOR. One
     * slider drag would turn one LoRA into two names, neither of which exists.
     *
     * ⚠ Trailing zeros go: `0.80` is `0.8` and `1.00` never appears at all
     * (full strength is written bare).
     */
    fun number(v: Double): String =
        String.format(Locale.ROOT, "%.2f", v).trimEnd('0').trimEnd('.')

    /** The inspector's one-line summary of what will be applied. */
    fun summary(entries: List<Entry>): String =
        entries.joinToString(", ") { e -> "${e.name.removeSuffix(".safetensors")} ${number(e.strength)}" }
}
