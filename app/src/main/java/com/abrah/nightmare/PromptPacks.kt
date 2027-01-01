package com.abrah.nightmare

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/**
 * ⭐⭐ The dice on the prompt box (Abraham's idea, 2026-12-30): a random prompt for the models this prompt feeds, from a list per family,
 * written for it and downloaded on the first tap ([PromptLists]). ⚠ Nothing of the lists was drawn on our models, so no text may call them tested.
 * ⭐ It writes the prompt alone: no size, no negative, no seed, no Run.
 */
object PromptPacks {
    data class Entry(val id: String, val text: String)

    data class Pack(val family: String, val prompts: List<Entry>, val version: Int = 0, val bytes: Long = 0L)

    /** ⭐ The dice of a prompt box: what it rolls from, null while [family]'s list is not on the phone. */
    data class Dice(val family: String, val pack: Pack?)

    /** ⭐ A new family is a list in the index ([PromptLists]) and a line here, in [nameOf] and in [labelOf]. */
    val NAMES = listOf("anima", "moss")

    /** The pack [family] reads. ⚠ Both of Anima's families read the same prompts ([com.abrah.nightmare.ui.page]). */
    fun nameOf(family: Family?): String? = when (family) {
        Family.ANIMA, Family.ANIMA_DIT -> "anima"
        Family.MOSS -> "moss"
        else -> null
    }

    /** The model's name on the card and in the popup, as the app writes it, for as long as no index was read. */
    fun labelOf(name: String): String = if (name == "moss") "MOSS-Image" else "Anima"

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
        return Pack(name, prompts, o.optInt("version"), json.encodeToByteArray().size.toLong())
    }

    /** ⚠ State: the dice comes when the files are read, a moment after the page. */
    var packs by mutableStateOf<Map<String, Pack>?>(null)
        private set

    /** Blocking, once. ⚠ A damaged file counts as none: its family's dice offers the download again. */
    @Synchronized
    fun ensureLoaded(context: Context) {
        if (packs != null) return
        rolled = readRolled(context)
        PromptLists.sweep(context)
        packs = NAMES.mapNotNull { name ->
            val f = PromptLists.file(context, name).takeIf { it.isFile } ?: return@mapNotNull null
            runCatching { read(f.readText(), name) }.onFailure(ErrorReport::record).getOrNull()
        }.associateBy { it.family }
    }

    /** ⭐ A list came ([PromptLists.install]) or went. */
    @Synchronized
    fun put(family: String, pack: Pack?) { packs = packs.orEmpty().let { if (pack == null) it - family else it + (family to pack) } }

    internal fun forget() { packs = null; rolled = emptyList() }

    /** ⭐ The dice of prompt node [nodeId], or null: none. */
    fun diceFor(graph: Graph, nodeId: String): Dice? = packs?.let { all -> familyFor(graph, nodeId, SelectedModel.spec)?.let { Dice(it, all[it]) } }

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

    private fun shown(context: Context, family: String) = prefs(context).getString(family, null).orEmpty().split(',').filter { it.isNotEmpty() }

    /** ⭐ A list's key in [LastUse]. */
    fun useKey(family: String) = "list:$family"

    /** ⭐ [next], remembered on the phone, as it goes into the box. */
    fun roll(context: Context, pack: Pack): String {
        LastUse.mark(context, useKey(pack.family))
        val (e, shown) = next(pack, shown(context, pack.family))
        prefs(context).edit().putString(pack.family, shown.joinToString(",")).apply()
        return written(pack.family, e.text)
    }

    /** ⭐ Every prompt of [pack] was shown: the moment to look for a newer list. */
    fun roundOver(context: Context, pack: Pack): Boolean = shown(context, pack.family).toSet().containsAll(pack.prompts.map { it.id })

    /**
     * ⭐ Pure: [text] of a list, plain there, as the box has it. ⚠ Anima reads a bare bracket as a weight ([PromptSyntax]); MOSS-Image's engine
     * reads its prompt as it stands, a backslash included.
     */
    internal fun written(family: String, text: String): String = if (family == "moss") text else TagDictionary.inBrackets(text)

    /** [before]: what [node]'s box held before the rolls that led to [text]. */
    private data class Rolled(val node: String, val text: String, val before: String)

    /**
     * ⭐ The way back from every rolled text, newest last ([undoOf]). ⚠ By node AND text, and kept on the phone: the rolled text itself lives on in the
     * saved canvas, in a draft and through Swap flow, and Back must be there with it.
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
        keep(context, all)
    }

    private fun keep(context: Context, all: List<Rolled>) {
        rolled = all
        val a = org.json.JSONArray()
        all.forEach { a.put(JSONObject().put("node", it.node).put("text", it.text).put("before", it.before)) }
        prefs(context).edit().putString(ROLLED, a.toString()).apply()
    }

    private const val TOLD = "told"

    /** ⭐ Whether a tap on the dice first says that it replaces the prompt: once per phone, and not over an empty box. */
    fun tells(context: Context, current: String): Boolean = current.isNotBlank() && !prefs(context).getBoolean(TOLD, false)

    /** They agreed to it: never said again. */
    fun told(context: Context) = prefs(context).edit().putBoolean(TOLD, true).apply()

    // ---- the flow that opens with a random prompt ([HarnessViewModel]) ----

    /** ⭐ The one family whose untouched flow opens with a random prompt (Abraham, 2026-12-30: "Each time it's untouched"). */
    const val OPENS_RANDOM = "moss"

    /**
     * ⭐ The open flow was opened fresh, with [text] of the list or (null) with its standard prompt. ⚠ Kept on the phone: the canvas and the
     * drafts outlive the app, and only this tells our words from the person's. ⚠ Of the CANVAS, and a draft takes it along ([keepStart]): by
     * the flow's key, Use on another model of the family wrote over what that one's draft had.
     * ⚠ No way back leads from it ([undoOf]): the same prompt may have come from the dice once.
     */
    fun opened(context: Context, nodeId: String, text: String?) {
        prefs(context).edit().putString(START, text).remove(RAN).apply()
        if (undoOf(nodeId, text ?: return) != null) keep(context, rolled.filterNot { it.node == nodeId && it.text == text })
    }

    /** Another flow is on the canvas, of any kind. */
    fun closed(context: Context) = prefs(context).edit().remove(START).remove(RAN).apply()

    /** ⭐ …and was run since: its prompt stays, whatever came of the Run. */
    fun ran(context: Context) = prefs(context).edit().putBoolean(RAN, true).apply()

    fun wasRun(context: Context): Boolean = prefs(context).getBoolean(RAN, false)

    /** The random prompt the open flow began with, or null: none, or it was run. */
    fun startOf(context: Context): String? = prefs(context).getString(START, null)?.takeIf { !wasRun(context) }

    /** ⭐ The canvas is kept as the draft [key]… */
    fun keepStart(context: Context, key: String) = copy(context, "", key)

    /** …and that draft is on the canvas again. */
    fun takeStart(context: Context, key: String) = copy(context, key, "")

    private fun copy(context: Context, from: String, to: String) = prefs(context).let {
        it.edit().putString(START + to, it.getString(START + from, null)).putBoolean(RAN + to, it.getBoolean(RAN + from, false)).apply()
    }

    /** ⭐ Whether the draft [kept] under [key] is still what opening the flow gave: [fresh], or that with the random prompt; never run, no node moved. */
    fun untouched(context: Context, key: String, fresh: com.abrah.nightmare.canvas.Workflow, nodeId: String, kept: com.abrah.nightmare.canvas.Workflow): Boolean = prefs(context).let { p ->
        !p.getBoolean(RAN + key, false) && kept.laidOutAs(fresh) &&
            (kept.graph == fresh.graph || kept.graph == p.getString(START + key, null)?.let { fresh.graph.withParam(nodeId, "prompt", it) })
    }

    private const val START = "start:"
    private const val RAN = "ran:"

    /** ⭐ The person deleted [family]'s list: it comes back when they ask for it, never by itself ([PromptListStore.fetchQuietly]). */
    fun setLeftOut(context: Context, family: String, out: Boolean) = prefs(context).edit().putBoolean("out:$family", out).apply()
    fun leftOut(context: Context, family: String): Boolean = prefs(context).getBoolean("out:$family", false)

    /** The words Back brings back into [nodeId]'s box, or null: it holds nothing the dice wrote. */
    fun undoOf(nodeId: String, current: String): String? = rolled.lastOrNull { it.node == nodeId && it.text == current }?.before

    private fun readRolled(context: Context): List<Rolled> = runCatching {
        val a = org.json.JSONArray(prefs(context).getString(ROLLED, null) ?: return emptyList())
        (0 until a.length()).map { a.getJSONObject(it) }.map { Rolled(it.getString("node"), it.getString("text"), it.getString("before")) }
    }.getOrDefault(emptyList())

    private fun prefs(context: Context) = context.getSharedPreferences("prompt_packs", Context.MODE_PRIVATE)
}
