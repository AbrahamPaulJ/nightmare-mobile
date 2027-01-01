package com.abrah.nightmare

import android.content.Context

/**
 * ⭐ When each tool last ran, for "Recently used first" on the installed tools (the user, 2027-01-01). Nothing kept it before.
 *
 * ⚠ Marked where the tool RUNS, never where its card or its switch is drawn: a new tool calls [mark] beside the line that takes its model.
 * The key is the tool's own id, and its card in Models gives the same one ([com.abrah.nightmare.ui.ModelHit.use]).
 */
object ToolUse {
    private const val PREFS = "tool_use"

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

    /** Each tool that ever ran, by its key, with when. */
    fun all(context: Context): Map<String, Long> = prefs(context).all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
}
