package com.abrah.nightmare

import android.content.Context

/**
 * ⭐⭐ A fixed prompt the person writes ONCE per model, put before every prompt that model renders.
 *
 * ⚠ Why (a tester, Saved #8843, 2026-12-07): every model reads prompts its own way, and a person who has found the
 * words a model likes (a "90s look", its quality tags) retypes them on every flow. Fancy AI's Aura studio does this as
 * a per-model "prompt prefix" (Apache 2.0; the idea, not its code): the prefix, a comma, then the prompt, and nothing
 * added when the prompt already starts with it.
 *
 * ⚠ Per model id, in the app's preferences: a flow shared with someone else carries none of it. Applied where a picture
 * sampler takes its wired prompt (`SdSampler.render`), before `<lora:>` tags are read, so a tag in the prefix works too.
 */
object PromptPrefix {
    private const val FILE = "prompt_prefix"

    /** ⭐ Counts the changes: a page that draws from a prefix reads this, for the store is no Compose state. */
    val changes = androidx.compose.runtime.mutableIntStateOf(0)

    fun get(context: Context, modelId: String): String =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(modelId, null).orEmpty()

    fun set(context: Context, modelId: String, prefix: String) {
        val new = prefix.trim() != get(context, modelId)
        if (new) RenderSettings.changed()
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().apply {
            if (prefix.isBlank()) remove(modelId) else putString(modelId, prefix.trim())
        }.apply()
        if (new) changes.intValue++
    }

    /** ⭐ Audit CK-B1: the fixed prompt each picture sampler of [graph] renders with, by node id, to be filed with its picture. */
    fun of(context: Context, graph: Graph): Map<String, String> = graph.nodes
        .filter { it.type in IMAGE_SAMPLER_TYPES && it.inputs["prompt"] != null }
        .mapNotNull { n ->
            val model = applyDefaults(NODE_TYPES[n.type]?.widgets.orEmpty(), n)["model"].orEmpty()
            get(context, model).takeIf { it.isNotBlank() }?.let { n.id to it }
        }.toMap()

    /** ⭐ Pure: [prefix], a comma, then [prompt]; either alone when the other is blank; [prompt] alone when it already starts with it. */
    fun join(prefix: String, prompt: String): String {
        val p = prefix.trim().trimEnd(',', ' ')
        val text = prompt.trim().trimStart(',', ' ')
        if (p.isEmpty()) return prompt
        if (text.isEmpty()) return p
        if (text.startsWith(p, ignoreCase = true)) return text
        return "$p, $text"
    }
}
