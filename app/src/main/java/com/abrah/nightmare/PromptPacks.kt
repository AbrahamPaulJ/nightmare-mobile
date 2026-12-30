package com.abrah.nightmare

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * ⭐⭐ The dice on the prompt box (Abraham's idea, 2026-12-30): a random prompt for the models this prompt feeds, from a list per family,
 * collected by what people liked at the source (NOTICE). ⚠ Nothing of the lists was drawn on our models, so no text may call them tested.
 * ⭐ It writes the prompt alone: no size, no negative, no seed, no Run.
 */
object PromptPacks {
    data class Entry(val id: String, val text: String)

    data class Pack(val family: String, val prompts: List<Entry>)

    /** ⭐ A new family is a file in `assets/prompts` and a line here and in [nameOf]. */
    val NAMES = listOf("anima", "moss")

    /** The pack [family] reads. ⚠ Both of Anima's families read the same prompts ([com.abrah.nightmare.ui.page]). */
    fun nameOf(family: Family?): String? = when (family) {
        Family.ANIMA, Family.ANIMA_DIT -> "anima"
        Family.MOSS -> "moss"
        else -> null
    }

    /**
     * The file [json] of the pack [name]. ⚠ Refused whole when any of it is wrong; unknown fields are left alone, so a file with more in
     * it is still read.
     */
    fun read(json: String, name: String): Pack {
        val o = JSONObject(json)
        require(o.getInt("format") == 1) { "$name: format ${o.getInt("format")}" }
        require(o.getString("family") == name) { "$name: the file is ${o.getString("family")}'s" }
        val a = o.getJSONArray("prompts")
        require(a.length() > 0 && a.length() == o.getInt("count")) { "$name: ${a.length()} prompts, count ${o.getInt("count")}" }
        val sources = o.getJSONArray("sources").length()
        val prompts = (0 until a.length()).map { i ->
            val p = a.getJSONObject(i)
            val e = Entry(p.getString("id"), p.getString("text"))
            require(e.id.isNotBlank() && ',' !in e.id && e.text.isNotBlank()) { "$name: prompt $i is empty or has no id" }
            require(p.getInt("from") in 0 until sources) { "$name: ${e.id} has no source" }
            require(!MinorSafety.refuses(e.text)) { "$name: ${e.id} is refused" }
            e
        }
        require(prompts.map { it.id }.toSet().size == prompts.size) { "$name: an id twice" }
        return Pack(name, prompts)
    }

    /** ⭐ Where a pack's text comes from: the APK. The one place to change for a download. */
    @Volatile
    internal var open: (Context, String) -> String = { ctx, name -> ctx.assets.open("prompts/$name.json").bufferedReader().use { it.readText() } }

    /** ⚠ State: the dice comes when the files are read, a moment after the page. */
    private var packs by mutableStateOf<Map<String, Pack>?>(null)

    /** Blocking, once. ⚠ A damaged file takes only its own family's dice away, and there is nothing the person could do about it. */
    fun ensureLoaded(context: Context) {
        if (packs != null) return
        rolled = readRolled(context)
        packs = NAMES.mapNotNull { name ->
            runCatching { read(open(context, name), name) }.onFailure(ErrorReport::record).getOrNull()
        }.associateBy { it.family }
    }

    internal fun forget() { packs = null; rolled = emptyList() }

    /** ⭐ The pack prompt node [nodeId] can roll from, or null: no dice. */
    fun packFor(graph: Graph, nodeId: String): Pack? = packs?.let { all -> familyFor(graph, nodeId, SelectedModel.spec)?.let(all::get) }

    /**
     * ⭐ Pure: the pack's name when EVERYTHING the prompt feeds draws from words alone with models of one pack. ⚠ Not
     * [DescribeMode.visionFor]'s rule, which falls back to the selected model: a song's prompt would get Anima's dice. Only a prompt wired to
     * nothing reads [selected], as in [PromptTokens.budgetFor].
     */
    fun familyFor(graph: Graph, nodeId: String, selected: ModelSpec): String? {
        if (graph.byId[nodeId]?.type != PromptNode.name) return null
        val fed = graph.nodes.filter { n -> n.inputs.values.any { it.node == nodeId } }
        if (fed.isEmpty()) return nameOf(selected.family)
        return fed.map { if (wordsAlone(graph, it)) nameOf((NODE_TYPES[it.type] as? SdSampler)?.family) else null }.distinct().singleOrNull()
    }

    /** ⚠ A pack's prompt says the whole picture: nothing for a photo, a mask, a pose, a character or a drawn layout. */
    private fun wordsAlone(graph: Graph, n: Node): Boolean =
        n.type in IMAGE_SAMPLER_TYPES && n.type !in INPAINT_TYPES &&
            n.inputs.values.all { graph.byId[it.node]?.type == PromptNode.name } &&
            !(has(n, SdSampler.CONTROL_IMAGE) && n.params[SdSampler.CONTROLNET].orEmpty().ifBlank { SwapInputs.NONE } != SwapInputs.NONE && n.params[SdSampler.CONTROL_IMAGE].orEmpty().isNotBlank()) &&
            !(has(n, SdSampler.IP_IMAGE) && n.params[SdSampler.IP_ADAPTER] != IpAdapter.NONE && n.params[SdSampler.IP_IMAGE].orEmpty().isNotBlank()) &&
            (n.type != SdSampler.MOSS.name || MossLayout.read(n.params[MossLayout.PARAM]).boxes.isEmpty())

    /** ⚠ Another model on the same node keeps the old one's params: what this type has no knob for is not drawn, and nobody could clear it. */
    private fun has(n: Node, knob: String) = NODE_TYPES[n.type]?.widgets.orEmpty().any { it.name == knob }

    /**
     * ⭐ Pure: the next prompt and what counts as [shown] after it: every one once before any comes again, and the last of a round is not the
     * first of the next.
     */
    fun next(pack: Pack, shown: List<String>, random: kotlin.random.Random = kotlin.random.Random): Pair<Entry, List<String>> {
        val ids = pack.prompts.map { it.id }.toSet()
        val seen = shown.filter { it in ids }
        val left = pack.prompts.filter { it.id !in seen }
        if (left.isNotEmpty()) return left.random(random).let { it to seen + it.id }
        val again = pack.prompts.filter { it.id != seen.last() }.ifEmpty { pack.prompts }.random(random)
        return again to listOf(again.id)
    }

    /** ⭐ [next], remembered on the phone. */
    fun roll(context: Context, pack: Pack): String {
        val (e, shown) = next(pack, prefs(context).getString(pack.family, null).orEmpty().split(',').filter { it.isNotEmpty() })
        prefs(context).edit().putString(pack.family, shown.joinToString(",")).apply()
        return e.text
    }

    /** [before]: what [node]'s box held before the rolls that led to [text]. */
    private data class Rolled(val node: String, val text: String, val before: String)

    /**
     * ⭐ The way back from every rolled text, newest last ([undoOf]). ⚠ By node AND text, and kept on the phone: the rolled text itself lives on in the
     * saved canvas, in a draft and through Swap flow, and Undo must be there with it.
     */
    private var rolled by mutableStateOf(emptyList<Rolled>())

    private const val ROLLED = "rolled"
    private const val ROLLED_MAX = 20

    /** ⭐ [text] was rolled over [current] in [nodeId]: a roll over a rolled text keeps the words from before the first. */
    fun note(context: Context, nodeId: String, current: String, text: String) {
        val now = Rolled(nodeId, text, undoOf(nodeId, current) ?: current)
        val all = rolled.filterNot { it.node == nodeId && it.text == text }.toMutableList()
        if (now.before != text) all += now
        // ⚠ Many rolls in one box do not push out another box's words: first goes what a later roll also leads back from.
        while (all.size > ROLLED_MAX) {
            val old = all.indices.firstOrNull { i -> (i + 1 until all.size).any { all[it].node == all[i].node && all[it].before == all[i].before } }
            all.removeAt(old ?: 0)
        }
        rolled = all
        val a = org.json.JSONArray()
        all.forEach { a.put(JSONObject().put("node", it.node).put("text", it.text).put("before", it.before)) }
        prefs(context).edit().putString(ROLLED, a.toString()).apply()
    }

    /** The words Undo brings back into [nodeId]'s box, or null: it holds nothing the dice wrote. */
    fun undoOf(nodeId: String, current: String): String? = rolled.lastOrNull { it.node == nodeId && it.text == current }?.before

    private fun readRolled(context: Context): List<Rolled> = runCatching {
        val a = org.json.JSONArray(prefs(context).getString(ROLLED, null) ?: return emptyList())
        (0 until a.length()).map { a.getJSONObject(it) }.map { Rolled(it.getString("node"), it.getString("text"), it.getString("before")) }
    }.getOrDefault(emptyList())

    private fun prefs(context: Context) = context.getSharedPreferences("prompt_packs", Context.MODE_PRIVATE)
}
