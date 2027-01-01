package com.abrah.nightmare.canvas

import android.content.Context
import com.abrah.nightmare.R

/**
 * ⭐⭐ The ONE line that says what the app is doing now: the bar, the picture frame, the Chat's card and the notification all
 * show [text] and draw [fraction]. What is true is a list of [Doing]; [pick] takes the highest class, never the newest.
 *
 * ⚠ The number in [text] is [fraction], so the words and the bar cannot disagree.
 */
data class RunStatus(
    val kind: Kind,
    /** One line in the app's language, at most [MAX_WIDTH] wide ([widthOf]). */
    val text: String,
    /** The same in at most [SHORT_WIDTH], for a bar with little room: `3/8 · 33%`. Never empty. */
    val short: String,
    /** Of the whole run, 0..1; null when nothing is on its way (failed, finished) or nothing is known. */
    val fraction: Float? = null,
    /** A download beside a run, `↓ 64%`, for the line's right end; null when there is none or [text] leaves it no room. */
    val beside: String? = null,
    val tap: Tap = Tap.LOG,
) {
    /** ⭐ The seven classes, highest first. ⚠ The order IS the priority. */
    enum class Kind { FAILED, WAITING, COUNTED, STAGE, LOADING, FINISHED, BACKGROUND }

    /** What a tap on the line opens: this run's full log, or the Models page for a download. */
    enum class Tap { LOG, MODELS }

    val percent: Int? get() = fraction?.let(::percentOf)

    companion object {
        const val MAX_WIDTH = 40
        const val SHORT_WIDTH = 24

        /** ⚠ A longer line leaves [beside] no room. */
        const val MAX_WIDTH_BESIDE = 32
    }

    /** ⭐ The same line, said of [who]. */
    fun by(who: String): RunStatus = copy(text = "$who: $text", short = "$who: $short")
}

/** ⭐ The other side draws (the Chat, or the flow in Default): its line and its clock stand in this side's bar, with Cancel (Abraham, 2027-01-01). ⚠ Never its picture. */
data class RunElsewhere(val status: RunStatus?, val startedAtMs: Long)

/** Whose work it is. ⚠ The order breaks a tie within a class: a run before an upscale, an upscale before a download. */
enum class Job { RUN, UPSCALE, DOWNLOAD }

/** ⭐ One thing that is true now. ⚠ Facts, no sentences: a [Stage.words] or [Counted.label] is in the app's language already. */
sealed interface Doing {
    val kind: RunStatus.Kind
    val job: Job get() = Job.RUN

    /** ⚠ Never the error's own text, which holds node ids and paths: a tap opens it. */
    data class Failed(val why: Why = Why.OTHER) : Doing {
        enum class Why { MEMORY, STORAGE, OTHER }
        override val kind get() = RunStatus.Kind.FAILED
    }

    /** The count stands still until the battery cools. [celsius]: its heat, where the phone says. */
    data class Waiting(val celsius: Int? = null) : Doing {
        override val kind get() = RunStatus.Kind.WAITING
    }

    /**
     * ⭐ Work with a number: [step] of [steps], and for a fix which face or part of how many. ⚠ [steps] 0: how far it is
     * is known, but the engine's count is not the person's steps ([RunLogState.step]), so no count is shown.
     */
    data class Counted(
        val step: Int,
        val steps: Int,
        val what: What = What.STEP,
        val part: Pair<Int, Int>? = null,
        /** What is counted when it is not steps ("Writing the melody"), or the sampler's own name where a flow has two. */
        val label: String? = null,
        val leftMs: Long? = null,
        override val job: Job = Job.RUN,
    ) : Doing {
        enum class What { STEP, FACE, HAND, PART, PICTURE, VIEW }
        override val kind get() = RunStatus.Kind.COUNTED
    }

    /** A stage with a name and no count: "finding the pose". */
    data class Stage(val words: String, override val job: Job = Job.RUN) : Doing {
        override val kind get() = RunStatus.Kind.STAGE
    }

    /** A model on its way into memory. [firstCopy]: this run also makes the copy it is read from. */
    data class Loading(val model: String?, val firstCopy: Boolean = false, override val job: Job = Job.RUN) : Doing {
        override val kind get() = RunStatus.Kind.LOADING
    }

    data class Finished(val tookMs: Long, val notes: Int = 0, val cancelled: Boolean = false) : Doing {
        override val kind get() = RunStatus.Kind.FINISHED
    }

    /** A download. [done] is its own share, not a run's. */
    data class Background(val name: String, val done: Float?) : Doing {
        override val kind get() = RunStatus.Kind.BACKGROUND
        override val job get() = Job.DOWNLOAD
    }
}

/** ⭐ The highest class that is true, whatever was said last; null when nothing is. */
fun pick(doing: List<Doing>): Doing? = doing.minWithOrNull(compareBy({ it.kind }, { it.job }))

/** ⚠ Down, not rounded: 100% is only what is finished. */
internal fun percentOf(fraction: Float): Int = (fraction * 100).toInt().coerceIn(0, 100)

/** ⭐ The state every surface shows, or null when there is nothing to say. [fraction] is the whole run's ([RunProgress]). */
fun runStatus(doing: List<Doing>, fraction: Float?, ctx: Context): RunStatus? {
    val top = pick(doing) ?: return null
    val moving = when (top.kind) {
        RunStatus.Kind.FAILED, RunStatus.Kind.FINISHED -> null
        RunStatus.Kind.BACKGROUND -> (top as Doing.Background).done
        else -> fraction
    }?.coerceIn(0f, 1f)
    val text = statusText(top, moving, ctx)
    val download = doing.firstNotNullOfOrNull { it as? Doing.Background }?.takeIf { it !== top }
    return RunStatus(
        kind = top.kind, text = text, short = shortText(top, moving, ctx), fraction = moving,
        beside = download?.done?.let { "↓ ${percentOf(it)}%" }?.takeIf { widthOf(text) <= RunStatus.MAX_WIDTH_BESIDE },
        tap = if (top is Doing.Background) RunStatus.Tap.MODELS else RunStatus.Tap.LOG,
    )
}

private fun shortText(d: Doing, fraction: Float?, ctx: Context): String {
    val percent = fraction?.let { "${percentOf(it)}%" }
    return when {
        d is Doing.Counted && d.steps > 0 -> listOfNotNull("${d.step}/${d.steps}", percent).joinToString(" · ")
        d is Doing.Counted -> statusText(d.copy(leftMs = null), fraction, ctx, RunStatus.SHORT_WIDTH)
        d is Doing.Loading -> listOfNotNull(ctx.getString(R.string.load_loading), percent).joinToString(" · ")
        d is Doing.Finished -> statusText(d.copy(notes = 0), null, ctx, RunStatus.SHORT_WIDTH)
        d is Doing.Failed -> ctx.getString(R.string.status_failed)
        d is Doing.Waiting -> ctx.getString(R.string.status_paused)
        // ⚠ The word for it alone fills the short line in Japanese: the arrow of [RunStatus.beside].
        d is Doing.Background && percent != null -> "↓ $percent"
        else -> statusText(d, fraction, ctx, RunStatus.SHORT_WIDTH)
    }
}

/** ⭐ The sentence for one [Doing]. Too long: the time left goes first, then the name or label is cut. */
internal fun statusText(d: Doing, fraction: Float?, ctx: Context, width: Int = RunStatus.MAX_WIDTH): String {
    val percent = fraction?.let { "${percentOf(it)}%" }
    return when (d) {
        is Doing.Failed -> fitted(width, 
            ctx.getString(
                when (d.why) {
                    Doing.Failed.Why.MEMORY -> R.string.status_failed_memory
                    Doing.Failed.Why.STORAGE -> R.string.status_failed_storage
                    Doing.Failed.Why.OTHER -> R.string.status_failed
                },
            ),
        ) { it }
        is Doing.Waiting -> fitted(width, 
            when {
                d.celsius != null -> ctx.getString(R.string.status_paused_heat, d.celsius)
                else -> ctx.getString(R.string.status_paused)
            },
        ) { it }
        is Doing.Counted -> {
            if (d.steps <= 0 && d.part == null) return fitted(width, ctx.getString(R.string.status_working), percent, d.leftMs?.let { leftText(it, ctx) }) { it }
            val count = if (d.steps > 0) "${d.step}/${d.steps}" else ""
            val left = d.leftMs?.let { leftText(it, ctx) }
            val part = d.part?.let { (n, of) ->
                when (d.what) {
                    Doing.Counted.What.FACE -> ctx.getString(R.string.status_face, n, of)
                    Doing.Counted.What.HAND -> ctx.getString(R.string.status_hand, n, of)
                    Doing.Counted.What.VIEW -> ctx.getString(R.string.status_view, n, of)
                    Doing.Counted.What.PICTURE -> ctx.getString(R.string.status_picture, n, of)
                    else -> ctx.getString(R.string.status_part, n, of)
                }
            }
            fitted(width, d.label.orEmpty(), percent, left) { name ->
                val named = if (name.isEmpty()) null else "$name $count".trim()
                if (part != null) listOfNotNull(part, (named ?: count).ifEmpty { null }).joinToString(" · ")
                else named ?: ctx.getString(R.string.status_step, d.step, d.steps)
            }
        }
        is Doing.Stage -> fitted(width, d.words, percent) { it }
        is Doing.Loading -> when {
            d.model == null -> fitted(width, ctx.getString(R.string.status_loading_model), percent) { it }
            d.firstCopy -> fitted(width, d.model, percent) { ctx.getString(R.string.status_copying, it) }
            else -> fitted(width, d.model, percent) { ctx.getString(R.string.status_loading, it) }
        }
        is Doing.Finished -> if (d.cancelled) ctx.getString(R.string.status_cancelled) else fitted(
            width,
            ctx.getString(R.string.status_done, timeText(d.tookMs, ctx)),
            d.notes.takeIf { it > 0 }?.let { ctx.resources.getQuantityString(R.plurals.status_notes, it, it) },
        ) { it }
        is Doing.Background -> fitted(width, d.name, percent) { ctx.getString(R.string.status_downloading, it) }
    }
}

/**
 * ⭐ What a run took, its unit and decimal sign in the app's language as [leftText]'s: "26.5 s", in Russian "26,5 с".
 * ⚠ Not [formatMs], which the log, the clock and Info write ("26.5s") and saved results hold.
 */
internal fun timeText(ms: Long, ctx: Context): String =
    // ⚠ From here on one decimal would read "60.0 s".
    if (ms < 59_950) ctx.getString(R.string.status_time_s, String.format(ctx.resources.configuration.locales[0], "%.1f", ms / 1000.0))
    else (ms / 1000).coerceAtLeast(60).let { ctx.getString(R.string.status_time_min, (it / 60).toInt(), (it % 60).toInt()) }

/** ⚠ Nothing under 3 s: it would be gone before it is read. In steps of 5 from 20 s on, or the number flickers. */
internal fun leftText(ms: Long, ctx: Context): String? {
    val s = (ms + 500) / 1000
    return when {
        s < 3 -> null
        s < 20 -> ctx.getString(R.string.status_left_s, s.toInt())
        s < 58 -> ctx.getString(R.string.status_left_s, ((s + 2) / 5 * 5).toInt())
        else -> ctx.getString(R.string.status_left_min, ((s + 30) / 60).coerceAtLeast(1).toInt())
    }
}

/**
 * [head] built around [name], then the [tail] parts. ⚠ Over [width] the last of two tail parts goes, then
 * [name] is cut with "…": the first part of the tail is the percent, which stays.
 */
private fun fitted(width: Int, name: String, vararg tail: String?, head: (String) -> String): String {
    fun line(n: String, t: List<String>) = (listOf(head(n)) + t).joinToString(" · ").replaceFirstChar { it.uppercaseChar() }
    val parts = tail.filterNotNull()
    line(name, parts).let { if (widthOf(it) <= width) return it }
    val kept = if (parts.size > 1) parts.dropLast(1) else parts
    var cut = name.trim()
    while (widthOf(line(cut, kept)) > width) {
        val shorter = cut.removeSuffix("…").dropLast(1).trimEnd()
        if (shorter.isEmpty()) break
        // ⚠ Never half of a pair (an emoji in a file's name).
        cut = shorter.dropLastWhile { it.isHighSurrogate() } + "…"
    }
    return line(cut, kept)
}

/** How wide a line is, in Latin letters: a Chinese, Japanese or Korean character takes two. */
internal fun widthOf(text: String): Int = text.sumOf { c ->
    (if (c in '\u1100'..'\u11FF' || c in '\u2E80'..'\uD7A3' || c in '\uF900'..'\uFAFF' || c in '\uFF00'..'\uFF60') 2 else 1).toInt()
}
