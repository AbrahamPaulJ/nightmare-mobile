package com.abrah.nightmare.canvas

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ⭐⭐ The one log: what the app says and what a run's nodes say, in the order it happened, each with its time. The full
 * log, a report and the Chat read this; nothing on screen moves for it ([RunStatus] does that).
 * ⚠ As said, prompts and all: whatever leaves the phone goes through [com.abrah.nightmare.ErrorReport] with [privateTexts].
 */
class RunHistory(private val now: () -> Long = System::currentTimeMillis) {

    /** [who]: the node a run's line is of, by its name on the canvas; null for the app's own. */
    data class Line(val atMs: Long, val text: String, val bad: Boolean = false, val who: String? = null, val starts: Boolean = false)

    private val lines = ArrayDeque<Line>()
    /** ⚠ By run: a prompt changed since is still in an older run's lines. */
    private val texts = LinkedHashSet<String>()
    /** The canvas forgot its run ([forget]): the lines stay for a report. */
    private var forgotten = false

    @Synchronized
    fun say(text: String, bad: Boolean = false, who: String? = null) {
        lines.addLast(Line(now(), text, bad, who))
        if (lines.size > MAX) {
            lines.removeFirst()
        }
    }

    /** A node's line. ⚠ [com.abrah.nightmare.HarnessOps] has just said the same to the app: that line gets its name, not a twin. */
    @Synchronized
    fun node(who: String, text: String, bad: Boolean = false) {
        val last = lines.lastOrNull()
        if (last != null && last.who == null && !last.starts && last.text.trim().removePrefix("⚠ ") == text.trim()) {
            lines[lines.size - 1] = last.copy(who = who, text = text, bad = bad)
        } else say(text, bad, who)
    }

    /** ⭐ A run begins (or a batch's next picture); [private]: the texts a person wrote in it. */
    @Synchronized
    fun starts(private: Collection<String>) {
        forgotten = false
        texts += private
        while (texts.size > MAX_TEXTS) texts.remove(texts.first())
        lines.addLast(Line(now(), "run started", starts = true))
    }

    /** The last run whole, from its start to now; without one, the newest [recent] lines. */
    @Synchronized
    fun run(recent: Int = 80): List<Line> {
        val from = lines.indexOfLast { it.starts }
        return if (from >= 0) lines.drop(from) else lines.takeLast(recent)
    }

    /** The last run is no longer this canvas's (another flow or model). */
    @Synchronized
    fun forget() { forgotten = true }

    /** ⭐ What the nodes of the last run said, for the Chat ([com.abrah.nightmare.agent.CanvasHost.lastRun]). */
    fun nodeLines(): List<String> = if (forgotten) emptyList() else run().filter { it.who != null }.map { (if (it.bad) "⚠ " else "") + "${it.who}: ${it.text}" }

    @Synchronized
    fun privateTexts(): List<String> = texts.toList()

    companion object {
        /** ⚠ A long run's lines are a few hundred; this only keeps an app that runs for days small. */
        const val MAX = 4_000
        private const val MAX_TEXTS = 400

        fun written(lines: List<Line>): List<String> {
            val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)
            return lines.map { l ->
                "${clock.format(Date(l.atMs))}  " + if (l.starts) "=== ${l.text} ===" else (if (l.bad) "⚠ " else "") + (l.who?.let { "$it  " } ?: "") + l.text
            }
        }
    }
}
