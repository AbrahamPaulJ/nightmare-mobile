package com.abrah.nightmare.agent

import com.abrah.nightmare.Graph
import com.abrah.nightmare.IMAGE_SAMPLER_TYPES
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.api.RunRequest
import com.abrah.nightmare.canvas.madeFor
import com.abrah.nightmare.canvas.plain

/** ⭐ What [heldToModel] left: the canvas, the sentence for the tool's answer, and the settings it did not take. */
internal class Held(val graph: Graph, val note: String?, val knobs: Set<String>)

/** The numbers a person wrote: "cfg 3,5", "8 steps", "832x1216". ⚠ Digits of every script, and a comma as the point. */
internal fun numbersIn(text: String): Set<Double> =
    Regex("""\d+(?:[.,]\d+)?""").findAll(text.map { if (it.isDigit()) it.digitToInt().digitToChar() else it }.joinToString(""))
        .mapNotNull { it.value.replace(',', '.').toDoubleOrNull() }.toSet()

/**
 * ⭐ Whether the person's message says anything of a larger or sharper picture, in the app's languages and the commonest others: the phone's
 * small model may not enlarge without it. ⚠ Alone it enlarges nothing, the model must ask for it too: "do not upscale" says the word as well.
 */
internal fun speaksOfEnlarging(text: String): Boolean = ENLARGE.containsMatchIn(text)

private val ENLARGE = Regex(
    """up-?\s?(scal|siz|res)|enlarg|bigger|larger|magnif|sharper|hi(gh(er)?)?[\s-]?(res|def|qual)|r[eé]sol|risol|aufl[öo]s|\bu?hd\b|(?<![\d\p{L}])\d ?k\b""" +
        """|(?<![\d\p{L}])[2-8] ?[x×х](?!\s?\d)|(?<!\d )(?<![\d\p{L}])[x×х] ?[2-8](?!\d)|\b(double|twice|triple|quadruple)\b""" +
        """|апскейл|увелич|крупнее|больше|разреш|ч[её]тче|放大|超分|高清|分辨率|解析度|更大|更清晰|倍|拡大|アップスケ|高解像|解像度|大きく|高画質|업스케일|확대|해상도|크게|고화질""" +
        """|ampli|agrand|vergr[öo]|gr[öo](ß|ss)er|hochskal|ingrand|aument|powi[ęe]k|b[üu]y[üu]t|perbesar|phóng""",
    RegexOption.IGNORE_CASE,
)

/**
 * ⭐⭐ The phone's own small model writes a CFG or steps a few-step model is not made for, unasked: 5 of 59 messages on the PC, "cfg 7.5"
 * for Anima Turbo on the phone (2026-12-30). ⇒ On each picture sampler of [after] such a value of THIS call ([req]) goes back to what the
 * node had in [before], or to the new model's own. What a model is made for is the inspector's rule ([madeFor]): imports and ordinary
 * models take any value.
 * ⚠ A number in the person's message [said] always wins, and so does a value the node had already.
 */
internal fun heldToModel(before: Graph, after: Graph, types: Map<String, NodeType>, req: RunRequest, said: String): Held {
    val asked = numbersIn(said)
    var g = after
    val notes = mutableListOf<String>()
    val knobs = mutableSetOf<String>()
    for (n in after.nodes) {
        if (n.type !in IMAGE_SAMPLER_TYPES) continue
        fun default(name: String) = types[n.type]?.widgets?.firstOrNull { it.name == name }?.default
        val model = n.params["model"] ?: default("model")
        val spec = ModelCatalog.byId(model.orEmpty()) ?: continue
        val was = before.byId[n.id]?.takeIf { (it.params["model"] ?: default("model")) == model }
        for (k in listOf("cfg", "steps")) {
            if (k !in req.knobs && k !in req.params[n.id].orEmpty()) continue
            val now = n.params[k] ?: continue
            if (madeFor(spec, k, now) == null || now.toDoubleOrNull() in asked) continue
            val own = if (k == "cfg") spec.cfg.toString() else spec.steps.toString()
            val keep = if (was == null) own else was.params[k] ?: default(k) ?: own
            if (keep.toDoubleOrNull() == now.toDoubleOrNull()) continue
            // ⚠ A node that had no value of its own has none again: the default written on it would stay when the default changes.
            g = if (was != null && k !in was.params) g.copy(nodes = g.nodes.map { if (it.id == n.id) it.copy(params = it.params - k) else it })
                else g.withParam(n.id, k, keep)
            knobs += k
            notes += "\"$k\" on \"${n.id}\" stays ${keep.toDoubleOrNull()?.let(::plain) ?: keep}, as ${spec.label} is made for few steps: " +
                "another value only when the person's message names the number"
        }
    }
    return Held(g, notes.joinToString(". ").ifEmpty { null }, knobs)
}
