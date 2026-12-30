package com.abrah.nightmare

import com.abrah.nightmare.canvas.Result
import java.util.Locale

/**
 * ⭐⭐ What was really done to a picture after it was drawn, one step a line in the order it was done, kept with the picture beside where it
 * ran ([Result.ranOn]), so it goes into the PNG and to an edited copy with it (Abraham, 2026-12-30: "post processes are not in the info
 * sometimes"). ⚠ Info read them from the flow, which says what was ASKED for: an enlargement refused as too large was listed, and an edited
 * copy, whose flow is one step, had lost every step before it.
 */
object PostDone {
    /** ⚠ No node's: the picture's own. */
    const val KEY = "#post"

    /** ⚠ "Nothing was done", as it is kept: [com.abrah.nightmare.canvas.ResultsStore.read] drops an empty note. Without the key nothing is known. */
    const val NONE = "-"

    /** ⚠ Before a button's id, where a flow named no model: the built-in shares its button's id, and Info must not name today's. */
    const val BUTTON = "button:"

    /** [upscaler]: a model's id, or [BUTTON] and the button's. [creativity]: only where it was changed and is read. */
    sealed interface Step {
        data class Upscale(val upscaler: String, val scale: Int, val creativity: Int? = null) : Step
        data object AutoColour : Step
        /** By [PostSteps.SLIDERS]' names, the ones that moved. */
        data class Adjust(val by: Map<String, Float>) : Step
        data object Face : Step
        data object UltraFix : Step
    }

    fun written(steps: List<Step>): String = steps.joinToString("\n") { s ->
        when (s) {
            is Step.Upscale -> listOfNotNull("upscale", s.upscaler, s.scale, s.creativity).joinToString("\t")
            Step.AutoColour -> "colour"
            is Step.Adjust -> (listOf("adjust") + s.by.map { (k, v) -> k + "=" + String.format(Locale.ROOT, "%.2f", v) }).joinToString("\t")
            Step.Face -> "face"
            Step.UltraFix -> "ultrafix"
        }
    }.ifEmpty { NONE }

    /** Null: not known. ⚠ A line this version does not know is left out, never guessed. */
    fun read(kept: String?): List<Step>? = kept?.lines()?.mapNotNull { line ->
        val f = line.split('\t')
        when (f[0]) {
            "upscale" -> f.getOrNull(2)?.toIntOrNull()?.let { Step.Upscale(f[1], it, f.getOrNull(3)?.toIntOrNull()) }
            "colour" -> Step.AutoColour
            "adjust" -> Step.Adjust(f.drop(1).mapNotNull { kv -> kv.substringAfter('=').toFloatOrNull()?.let { kv.substringBefore('=') to it } }.toMap())
            "face" -> Step.Face
            "ultrafix" -> Step.UltraFix
            else -> null
        }
    }

    /**
     * ⭐ What an Output with the settings [p] did, its picture [from] wide before and [to] after: the scale is the one the pixels have,
     * so an enlargement that was refused is no step and a smaller one says its own. ⚠ Colours at zero change nothing.
     */
    fun byOutput(p: Map<String, String>, upscaler: String, from: Int, to: Int): List<Step> {
        val scale = Math.round(to.toDouble() / from.coerceAtLeast(1)).toInt()
        val moved = PostSteps.SLIDERS.mapNotNull { k -> p[k]?.toFloatOrNull()?.takeIf { kotlin.math.abs(it) >= 0.005f }?.let { k to it } }.toMap()
        return listOfNotNull(
            if (PostSteps.on(p, MediaOutputNode.UPSCALE) && scale > 1) upscale(upscaler, scale, UpscalerChoice.creativityOf(p)) else null,
            Step.AutoColour.takeIf { PostSteps.on(p, MediaOutputNode.AUTO_COLOR) },
            Step.Adjust(moved).takeIf { PostSteps.on(p, MediaOutputNode.ADJUST) && moved.isNotEmpty() },
        )
    }

    fun upscale(upscaler: String, scale: Int, creativity: Int) =
        Step.Upscale(upscaler, scale, creativity.takeIf { it != UpscalerChoice.CREATIVITY && UpscalerCatalog.byId(upscaler)?.diffusion == true })

    /** ⭐ [now] after [before]. The same upscaler twice running is one enlargement by both. */
    fun after(before: List<Step>, now: List<Step>): List<Step> {
        val last = before.lastOrNull()
        val next = now.firstOrNull()
        if (last !is Step.Upscale || next !is Step.Upscale || last.copy(scale = next.scale) != next) return before + now
        return before.dropLast(1) + next.copy(scale = last.scale * next.scale) + now.drop(1)
    }

    /**
     * ⭐ The steps behind [r], for a copy made of it. One kept before this has none noted: what its flow [g] asked for, as its own Info says.
     * ⚠ Of several Outputs the one that showed it ([ofOutput]), else the only one that enlarges.
     */
    fun of(r: Result, g: Graph?, types: Map<String, NodeType>): List<Step> = read(r.ranOn[KEY]) ?: g?.let { asked(it, ofOutput(r, it), types) }.orEmpty()

    /** ⭐ The Output a Run with several kept [r] by, or null: not said, or no such Output. */
    fun ofOutput(r: Result, g: Graph): String? = r.batchLabel.takeIf { g.byId[it]?.type == MediaOutputNode.name }

    /** ⭐ The steps [g] asked its Output [output] for, or the one that enlarges, else the last. */
    fun asked(g: Graph, output: String?, types: Map<String, NodeType>): List<Step> {
        val out = output?.let { g.byId[it] } ?: g.nodes.firstOrNull { MediaOutputNode.autoUpscales(it) } ?: g.nodes.lastOrNull { it.type == MediaOutputNode.name }
        val p = out?.let(PostSteps::read).orEmpty()
        return listOfNotNull(
            Step.UltraFix.takeIf { g.nodes.singleOrNull()?.id == ULTRAFIX_NODE },
            Step.Face.takeIf { g.nodes.any { it.type == com.abrah.nightmare.portrait.FaceEditNode.name } },
        ) + if (out == null || MediaOutputNode.takesVideo(g, out, types)) emptyList() else byOutput(
            p, out.params[MediaOutputNode.UPSCALER_MODEL] ?: (BUTTON + p[MediaOutputNode.UPSCALER].orEmpty()), 1, UpscaleNode.scaleOf(p[MediaOutputNode.SCALE]),
        )
    }
}
