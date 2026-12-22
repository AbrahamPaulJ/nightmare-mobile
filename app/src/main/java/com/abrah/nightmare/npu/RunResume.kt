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
    private const val KEY_FRAMES = "frames"
    /** ⚠ A day: a record older than that is from a run nobody is coming back to, and must not word a later crash. */
    private const val KEEP_MS = 24 * 60 * 60 * 1000L

    /**
     * ⭐ Motion transfer resumes across a kill ([WanFunNode]'s parts), and so does any Wan clip made in parts.
     * ⚠ Audit A12-4: a clip in parts keeps its finished parts under a key that holds the seed, as Motion transfer
     * does, but its rolled seed was not kept: after a kill in part 3 the next Run rolled again and part 1 started over.
     * Only the kill: a Cancel or a failure still clears the seeds, as the rule above says.
     */
    fun resumable(nodes: List<Node>): Boolean = nodes.any {
        it.type == WanFunNode.name || (it.type in WAN_CLIPS && WanParts.countOf(it.params) > 1)
    }

    /** ⚠ A flow holding any Wan clip: its finished frames can outlive a failed encode ([framesKept]). */
    fun hasClip(nodes: List<Node>): Boolean = nodes.any { it.type == WanFunNode.name || it.type in WAN_CLIPS }

    /**
     * ⭐ Audit A12-5: set by a clip whose encode failed with its frames kept ([ClipFrames]), so the run's end keeps the
     * seeds that name them. ⚠ The one failure that carries on: a failed PART still rolls fresh, as the rule above says.
     */
    @Volatile
    var framesKept: Boolean = false

    /**
     * ⭐ The end of a run of [key]: its seeds are forgotten, unless a clip's frames wait for them. ⚠ A kept record is not
     * a killed run ([pending]), so it never words a crash notice. Another flow's record is left alone.
     */
    fun ended(context: Context, key: String, seeds: Map<String, Int>) {
        if (framesKept) save(context, key, seeds, frames = true)
        else if (prefs(context).getString(KEY_GRAPH, null) == key) clear(context)
        framesKept = false
    }

    private val WAN_CLIPS = setOf(WanVideoNode.name, WanA14Node.name, WanNsfw13Node.name, H3Node.name)

    /** ⚠ What the flow IS, unrolled: ids, types, knobs and wires. A changed knob is a different run. */
    fun keyOf(nodes: List<Node>): String =
        nodes.sortedBy { it.id }.joinToString("|") { n ->
            n.id + ";" + n.type + ";" + n.params.toSortedMap() + ";" + n.inputs.toSortedMap()
        }.hashCode().toString()

    fun save(context: Context, key: String, seeds: Map<String, Int>, frames: Boolean = false) {
        if (seeds.isEmpty()) return
        prefs(context).edit()
            .putString(KEY_GRAPH, key)
            .putString(KEY_SEEDS, seeds.entries.joinToString(",") { "${it.key}=${it.value}" })
            .putLong(KEY_AT, System.currentTimeMillis())
            .putBoolean(KEY_FRAMES, frames)
            .commit()
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().commit()
    }

    /** True when a killed run left its seeds: the crash notice says Run carries on ([pinsFor]). */
    fun pending(context: Context): Boolean = fresh(context) && prefs(context).getString(KEY_GRAPH, null) != null &&
        !prefs(context).getBoolean(KEY_FRAMES, false)

    private fun fresh(context: Context) = System.currentTimeMillis() - prefs(context).getLong(KEY_AT, 0L) < KEEP_MS

    /** The killed run's seeds, as `runWorkflow`'s `pinned`, when [key] is the same flow; else null. */
    fun pinsFor(context: Context, key: String): Map<String, Map<String, String>>? {
        val p = prefs(context)
        if (!fresh(context) || p.getString(KEY_GRAPH, null) != key) return null
        return parse(p.getString(KEY_SEEDS, null)).takeIf { it.isNotEmpty() }
    }

    /** ⚠ Pure, so it is JVM-tested: `a=1,b=2` to `{a: {seed: 1}, b: {seed: 2}}`, junk dropped. */
    internal fun parse(raw: String?): Map<String, Map<String, String>> =
        raw.orEmpty().split(",").mapNotNull { e ->
            val (id, v) = e.split("=", limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
            v.toIntOrNull()?.takeIf { it > 0 }?.let { id to mapOf("seed" to it.toString()) }
        }.toMap()

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
