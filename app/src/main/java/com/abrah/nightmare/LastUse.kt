package com.abrah.nightmare

import android.content.Context

/**
 * ⭐ When each model and each tool last ran, for "Recently used first" in Models (the user, 2027-01-01). Nothing kept it before.
 *
 * ⚠ Marked where it RUNS, never where its card or its switch is drawn. A model the picture server loads is marked by the executor, for every
 * node at once; any other calls [mark] beside the line that takes its model. ⚠ Some tools are marked just before that line finds the model
 * missing: asked for, downloaded and not run yet, such a tool is first.
 * The key is the card's in Models ([com.abrah.nightmare.ui.ModelHit.use], a checkpoint's [ModelSpec.id]).
 */
object LastUse {
    private const val PREFS = "last_use"

    /** ⚠ DWPose and the clip's frames ask for their model many times a second: one write a second is enough. */
    private const val EVERY_MS = 1_000L
    private val written = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mark(context: Context, key: String, now: Long = System.currentTimeMillis()) {
        val last = written[key]
        if (last != null && now - last in 0 until EVERY_MS) return
        written[key] = now
        prefs(context).edit().putLong(key, now).apply()
    }

    /** ⚠ Tests: the process outlives the preferences there, and a mark of the test before would hold this one's back. */
    internal fun forget() = written.clear()

    /** Everything that ever ran, by its key, with when. */
    fun all(context: Context): Map<String, Long> = prefs(context).all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
}
