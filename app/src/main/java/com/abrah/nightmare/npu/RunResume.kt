package com.abrah.nightmare.npu

import android.content.Context
import com.abrah.nightmare.Node

/**
 * ⭐ The seeds of a Motion transfer run while it is in flight, so a run Android kills can be carried on
 * (the user's call, 2026-10-27).
 *
 * ⚠⚠ A finished part is kept under a key that includes the seed ([WanFunNode]'s parts marker), and a
 * random seed (0) rolls a NEW one every Run, so after a kill the next Run never found its parts. Saved
 * when the run starts, cleared however it ends; only a dead process leaves them behind, and the next Run
 * of the SAME flow takes them back ([pinsFor]). A run that ended normally rolls fresh, as before.
 * ⚠ `commit`, not `apply`: the moment this matters is the process dying before an async write lands.
 */
object RunResume {
    private const val FILE = "run_resume"
    private const val KEY_GRAPH = "graph"
    private const val KEY_SEEDS = "seeds"
    private const val KEY_AT = "at"
    private const val KEY_FIX = "fix"
    private const val KEY_VARIATION = "variation"
    private const val KEY_WAITING = "waiting"
    private const val KEY_RUNNING = "running"
    /** ⚠ A day: a record older than that is from a run nobody is coming back to, and must not word a later crash. */
    private const val KEEP_MS = 24 * 60 * 60 * 1000L

    /**
     * ⭐ Motion transfer resumes across a kill ([WanFunNode]'s parts), and so does any Wan clip made in parts.
     * ⚠ Audit A12-4: a clip in parts keeps its finished parts under a key that holds the seed, as Motion transfer
     * does, but its rolled seed was not kept: after a kill in part 3 the next Run rolled again and part 1 started over.
     * Only the kill, the app's or its engine's ([framesKept]): a Cancel or any other failure clears the seeds, as the rule above says.
     */
    fun resumable(nodes: List<Node>): Boolean = nodes.any {
        it.type == WanFunNode.name || (it.type in WAN_CLIPS && WanParts.countOf(it.params) > 1)
    }

    /** ⚠ A flow holding any Wan clip: its finished frames can outlive a failed encode ([kept]). */
    fun hasClip(nodes: List<Node>): Boolean = nodes.any { it.type == WanFunNode.name || it.type in WAN_CLIPS }

    /**
     * ⭐ Audit A12-5: the clip nodes whose frames this run left waiting for their encode ([ClipFrames]) or for their other parts
     * (the engine died in one), and those whose
     * frames are gone (the clip is out, or its encode was cancelled). ⚠ By node: a run that fails or is cancelled before
     * it reaches the waiting clip says nothing about it, and must not forget the seeds that name its frames.
     */
    private val kept = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val gone = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * ⭐ False while a run's seeds will not come back (a batch over seeds rolls new ones each time): its frames could never
     * be found again, so they are neither kept nor promised.
     */
    @Volatile
    var carriesOn: Boolean = true
        private set

    /** ⭐ The nodes whose seed this run rolled itself: after a Cancel no Run comes back to that number ([isRolled]). */
    private val rolledHere = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** ⚠ False for a typed seed, and for one a caller gave: the next Run may ask for it again, and goes on from what is there. */
    fun isRolled(node: String): Boolean = node in rolledHere

    fun framesKept(node: String) { kept += node }
    fun framesGone(node: String) { gone += node }

    /** ⭐ A run starts. [seeds], [fix] and [variation] are saved at once only for a flow whose PARTS outlive a kill ([resumable]). */
    fun begun(
        context: Context, key: String, seeds: Map<String, Int>, fix: Map<String, Int>, variation: Map<String, Int> = emptyMap(),
        carriesOn: Boolean, resumable: Boolean, given: Set<String> = emptySet(),
    ) {
        kept.clear(); gone.clear(); rolledHere.clear()
        rolledHere += seeds.keys - given
        this.carriesOn = carriesOn
        if (resumable) save(context, key, seeds, fix, variation, waitingOf(context, key, seeds, fix, variation), running = true)
    }

    /**
     * ⭐ The end of a run of [key]: its seeds are forgotten, unless a clip's frames wait for them, from this run or an
     * earlier one. ⚠ A kept record is not a killed run ([pending]), so it never words a crash notice. Another flow's
     * record is left alone.
     */
    fun ended(
        context: Context, key: String, seeds: Map<String, Int>, fix: Map<String, Int> = emptyMap(), variation: Map<String, Int> = emptyMap(),
    ) {
        val waiting = waitingOf(context, key, seeds, fix, variation) + kept - gone
        if (waiting.isNotEmpty()) save(context, key, seeds, fix, variation, waiting)
        else if (prefs(context).getString(KEY_GRAPH, null) == key) clear(context)
        kept.clear(); gone.clear(); rolledHere.clear()
        carriesOn = true
    }

    /** ⚠ Only with these very seeds: frames made with others are not this run's to find. */
    private fun waitingOf(
        context: Context, key: String, seeds: Map<String, Int>, fix: Map<String, Int>, variation: Map<String, Int>,
    ): Set<String> = prefs(context).let { p ->
        if (!fresh(context) || p.getString(KEY_GRAPH, null) != key ||
            p.getString(KEY_SEEDS, null) != text(seeds) || p.getString(KEY_FIX, null).orEmpty() != text(fix) ||
            p.getString(KEY_VARIATION, null).orEmpty() != text(variation)
        ) emptySet()
        else p.getStringSet(KEY_WAITING, null).orEmpty().toSet()
    }

    private val WAN_CLIPS = setOf(WanVideoNode.name, WanA14Node.name, WanNsfw13Node.name, H3Node.name)

    /** ⚠ What the flow IS, unrolled: ids, types, knobs and wires. A changed knob is a different run. */
    fun keyOf(nodes: List<Node>): String =
        nodes.sortedBy { it.id }.joinToString("|") { n ->
            n.id + ";" + n.type + ";" + n.params.toSortedMap() + ";" + n.inputs.toSortedMap()
        }.hashCode().toString()

    private fun text(m: Map<String, Int>) = m.toSortedMap().entries.joinToString(",") { "${it.key}=${it.value}" }

    /** ⚠ [fix] and [variation]: the other rolled seeds. The picture a clip starts from is part of its key, and a new face is a new picture. */
    private fun save(
        context: Context, key: String, seeds: Map<String, Int>, fix: Map<String, Int>, variation: Map<String, Int>, waiting: Set<String>,
        running: Boolean = false,
    ) {
        if (seeds.isEmpty() && fix.isEmpty() && variation.isEmpty()) return
        prefs(context).edit()
            .putString(KEY_GRAPH, key)
            .putString(KEY_SEEDS, text(seeds))
            .putString(KEY_FIX, text(fix))
            .putString(KEY_VARIATION, text(variation))
            .putLong(KEY_AT, System.currentTimeMillis())
            .putStringSet(KEY_WAITING, waiting)
            .putBoolean(KEY_RUNNING, running)
            .commit()
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().commit()
    }

    /** True when a killed run left its seeds: the crash notice says Run carries on ([pinsFor]). */
    fun pending(context: Context): Boolean = fresh(context) && prefs(context).getString(KEY_GRAPH, null) != null &&
        prefs(context).getBoolean(KEY_RUNNING, true)

    private fun fresh(context: Context) = System.currentTimeMillis() - prefs(context).getLong(KEY_AT, 0L) < KEEP_MS

    /** The killed run's seeds, as `runWorkflow`'s `pinned`, when [key] is the same flow; else null. */
    fun pinsFor(context: Context, key: String): Map<String, Map<String, String>>? {
        val p = prefs(context)
        if (!fresh(context) || p.getString(KEY_GRAPH, null) != key) return null
        val seeds = parse(p.getString(KEY_SEEDS, null))
        val fix = parse(p.getString(KEY_FIX, null), com.abrah.nightmare.detail.Detailer.FIX_SEED)
        val variation = parse(p.getString(KEY_VARIATION, null), com.abrah.nightmare.SdSampler.SUBSEED)
        return (seeds.keys + fix.keys + variation.keys)
            .associateWith { seeds[it].orEmpty() + fix[it].orEmpty() + variation[it].orEmpty() }.takeIf { it.isNotEmpty() }
    }

    /** ⚠ Pure, so it is JVM-tested: `a=1,b=2` to `{a: {seed: 1}, b: {seed: 2}}`, junk dropped. */
    internal fun parse(raw: String?, name: String = "seed"): Map<String, Map<String, String>> =
        raw.orEmpty().split(",").mapNotNull { e ->
            val (id, v) = e.split("=", limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
            v.toIntOrNull()?.takeIf { it > 0 }?.let { id to mapOf(name to it.toString()) }
        }.toMap()

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
