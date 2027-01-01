package com.abrah.nightmare.canvas

import android.content.Context

/**
 * ⭐ One stretch of a run's bar: from [from] to [to], filled by [done] where something is counted, else by the time it
 * should take, stopping short of its end. ⚠ [next] starts where the last one stands and shares out only what is left of
 * the bar, so it cannot go back, whatever is found late (faces) or takes longer than learned.
 */
data class RunStretch(
    val from: Float = 0f,
    val to: Float = 0f,
    val sinceMs: Long = 0L,
    val lastsMs: Long = 1L,
    val done: Float? = null,
) {
    fun at(clock: Long): Float = from + (to - from) * share(clock)

    private fun share(clock: Long): Float =
        (done ?: ((clock - sinceMs).toFloat() / lastsMs.coerceAtLeast(1L)).coerceIn(0f, CAP)).coerceIn(0f, 1f)

    /** ⚠ Never less than the time alone had filled already. */
    fun filled(share: Float, clock: Long): RunStretch = copy(done = maxOf(share, share(clock)))

    /** The next stretch, taking [lastsMs], with [restMs] of work after it. */
    fun next(clock: Long, lastsMs: Long, restMs: Long): RunStretch {
        val here = at(clock)
        val lasts = lastsMs.coerceAtLeast(1L)
        return RunStretch(here, here + (1f - here) * lasts / (lasts + restMs.coerceAtLeast(0L)), clock, lasts)
    }

    private companion object {
        /** ⚠ A bar that fills by time alone waits here for the real thing. */
        const val CAP = 0.95f
    }
}

/** What one sampler is expected to take ([RunProgress.Learned]). [decodeMs] 0: its count has no slot for the decode. */
data class RunPiece(val node: String, val prepMs: Long, val stepsMs: Long, val decodeMs: Long,
    /** ⭐ The fixes switched on, each by the time one face or hand takes: how many there are is only known once they start. */
    val fixes: Map<Doing.Counted.What, Long> = emptyMap(),
) {
    val fixMs: Long get() = fixes.values.sum()
    val ms: Long get() = prepMs + stepsMs + decodeMs + fixMs

    /** ⭐ Work known by its whole time alone: a song, an enlargement at the end. */
    val whole: Boolean get() = stepsMs == 0L

    companion object {
        /** ⚠ A model that never ran here: only the shares matter, and they are put right by its first run. */
        fun of(node: String, learned: RunProgress.Learned?, decodes: Boolean): RunPiece {
            val prep = learned?.prepMs ?: RunProgress.DEFAULT_PREP_MS
            val decode = if (!decodes) 0L else learned?.decodeMs?.takeIf { it > 0 } ?: RunProgress.DEFAULT_DECODE_MS
            val steps = learned?.let { (it.totalMs - it.prepMs - decode).coerceAtLeast(1_000L) } ?: DEFAULT_STEPS_MS
            return RunPiece(node, prep, steps, decode)
        }

        fun whole(node: String, learned: RunProgress.Learned?, usualMs: Long? = null): RunPiece = RunPiece(node, learned?.totalMs ?: usualMs ?: DEFAULT_STEPS_MS, 0L, 0L)

        private const val DEFAULT_STEPS_MS = 25_000L
    }
}

/**
 * ⭐⭐ What a run has told so far, and the one line it makes ([status]). Events in, [RunStatus] out: no clock of its own, no
 * Compose, so a recorded run can be played through it (`RunFeedTest`).
 */
data class RunFeed(
    val running: Boolean = false,
    /** The end, once it has come: [Doing.Finished] or [Doing.Failed]. */
    val ended: Doing? = null,
    private val waiting: Doing.Waiting? = null,
    private val loading: Doing.Loading? = null,
    private val stage: String? = null,
    private val count: Doing.Counted? = null,
    /** ⭐ What makes the result other than asked ([com.abrah.nightmare.NodeCtx.note]), each once. */
    val notes: Set<String> = emptySet(),
    /** An upscale from Results, a download: work that is not this run's. */
    val others: List<Doing> = emptyList(),
    private val bar: RunStretch = RunStretch(),
    private val ahead: List<RunPiece> = emptyList(),
    private val loadMs: Long = 0L,
    /** Nothing loads any more, so a moment between two nodes is not called loading. */
    private val loaded: Boolean = false,
    /** The flow has more than one sampler, so each goes by its name. */
    private val several: Boolean = false,
    /** The sampler at work, and its name where the flow has more than one. */
    private val piece: RunPiece? = null,
    private val label: String? = null,
    /** When the count's first and last steps landed, for the time left. */
    private val firstStep: Pair<Int, Long>? = null,
    private val lastStepAt: Long = 0L,
    /** The engine's own count, whether or not it is the person's steps: the time left is measured on it. */
    private val engine: Pair<Int, Int>? = null,
    /** What comes after the count within this node: its decode, further faces. */
    private val afterMs: Long = 0L,
    /** ⭐ The node told what its work is made of ([stretch]): a count with words of its own fills the stretch it is in. */
    private val stretched: Boolean = false,
) {
    private fun later(): Long = ahead.filter { it.node != piece?.node }.sumOf { it.ms }

    fun start(clock: Long, loadMs: Long, pieces: List<RunPiece>): RunFeed = RunFeed(
        running = true, others = others, ahead = pieces, loadMs = loadMs, several = pieces.count { !it.whole } > 1,
        bar = RunStretch().next(clock, loadMs, pieces.sumOf { it.ms }),
    )

    /** A model starts to load, or (null) is loaded. ⚠ Mid-run too: a second model of the same flow. */
    fun loading(what: Doing.Loading?, clock: Long, lastsMs: Long = loadMs): RunFeed = when {
        !running || what == loading -> this
        what == null -> copy(loading = null, loaded = true)
        else -> copy(
            // ⚠ A clip's part stays named: each starts with a load of its own.
            loading = what, count = count?.takeIf { it.part != null }?.copy(step = 0, steps = 0), stage = null, firstStep = null,
            bar = bar.next(clock, lastsMs, ahead.sumOf { it.ms } + if (what.firstCopy) loadMs else 0L),
        )
    }

    /** How much of the first-time copy is made. */
    fun copied(share: Float, clock: Long): RunFeed = if (loading?.firstCopy == true) copy(bar = bar.filled(share, clock)) else this

    fun nodeStarts(id: String, name: String, clock: Long): RunFeed {
        if (!running) return this
        val mine = ahead.firstOrNull { it.node == id }
        val base = copy(piece = mine, stage = null, count = null, firstStep = null, loading = null, loaded = true, afterMs = 0L, stretched = false,
            label = name.takeIf { mine?.whole == false && several })
        return if (mine == null) base else base.copy(bar = bar.next(clock, mine.prepMs, mine.ms - mine.prepMs + base.later()))
    }

    fun nodeEnds(id: String): RunFeed = copy(
        ahead = ahead.filter { it.node != id }, piece = null, label = null, stage = null, count = null, firstStep = null, stretched = false,
    )

    fun note(text: String): RunFeed = if (running) copy(notes = notes + text) else this

    /** ⭐ A stage with a name, in the app's language. */
    fun stage(words: String): RunFeed = when {
        !running -> this
        // ⚠ The steps before it are over, or their last number would stand over it; a face keeps its own count.
        count?.part == null -> copy(stage = words, count = null, firstStep = null)
        else -> copy(stage = words)
    }

    /** ⭐ The node's next stretch of work ([com.abrah.nightmare.Said.Stretch]), with a share of the bar of its own. */
    fun stretch(lastsMs: Long, restMs: Long, clock: Long): RunFeed =
        if (!running) this else copy(stretched = true, bar = bar.next(clock, lastsMs, restMs + later()))

    /** Paused, or waiting for something; null: it goes on. */
    fun waiting(on: Doing.Waiting?): RunFeed = copy(waiting = on)

    /** ⭐ A fix begins its part [n] of [of], each about [eachMs]. */
    fun part(what: Doing.Counted.What, n: Int, of: Int, eachMs: Long, clock: Long): RunFeed {
        if (!running) return this
        // ⚠ Hands come after the faces.
        val more = eachMs * (of - n) + if (what == Doing.Counted.What.FACE) piece?.fixes?.get(Doing.Counted.What.HAND) ?: 0L else 0L
        return copy(
            count = Doing.Counted(0, 0, what, n to of), stage = null, firstStep = null, afterMs = more,
            bar = bar.next(clock, eachMs, more + later()),
        )
    }

    /**
     * ⭐ The engine's count. [asked]: the person's steps, when the count is made of them; else no count is shown, only how far.
     * [decodeSlot]: the last of [total] is the decode, which is called [decoding]. [beside]: words for work that is counted
     * but is not the picture (a pose being read), so the bar goes on by time.
     */
    fun counted(
        step: Int, total: Int, clock: Long, asked: Int? = null, decodeSlot: Boolean = false, decoding: String = "", beside: String? = null,
    ): RunFeed {
        if (!running || total <= 0) return this
        if (beside != null) return copy(
            count = Doing.Counted(step, total, label = beside), firstStep = null,
            bar = if (stretched && step > 0) bar.filled(step.toFloat() / total, clock) else bar,
        )
        val steps = if (decodeSlot) total - 1 else total
        val part = count?.part
        // ⭐ Not a sampler's: an upscaler's own steps, under the name of its stage. ⚠ They fill what the bar gave the whole node.
        if (part == null && piece?.whole != false) return copy(
            count = stage?.let { Doing.Counted(step, total, label = it) } ?: Doing.Counted(0, 0), firstStep = null,
            bar = if (piece == null) bar else bar.filled(step.toFloat() / total, clock),
        )
        val what = count?.what ?: Doing.Counted.What.STEP
        val shown = Doing.Counted(step.coerceAtMost(steps), if (asked == steps || (part != null && decodeSlot)) steps else 0, what, part, label.takeIf { part == null })
        if (step <= 0) return copy(count = shown)
        if (decodeSlot && step >= steps && part == null) {
            if (count == null && stage == decoding) return this
            return copy(count = null, stage = decoding, firstStep = null, bar = (if (firstStep != null) bar.filled(1f, clock) else bar).next(clock, piece?.decodeMs ?: 1L, (piece?.fixMs ?: 0L) + later()))
        }
        // ⭐ A clip's part decodes too, the last one before the joining. ⚠ Each part is told anew ([part]), so its count can go.
        val clip = what == Doing.Counted.What.PART && decodeSlot
        if (clip && step >= steps) return copy(count = null, stage = decoding, firstStep = null,
            bar = bar.filled(steps.toFloat() / total, clock).next(clock, piece?.decodeMs ?: 1L, afterMs + later()))
        // ⚠ The first step ends the preparing: the steps get their own stretch from here. A face's count fills its own part.
        val first = firstStep ?: (step to clock)
        val b = if (firstStep != null || part != null) bar else bar.next(clock, piece?.stepsMs ?: 1L, (piece?.decodeMs ?: 0L) + (piece?.fixMs ?: 0L) + later())
        val from = if (part != null) 0 else first.first - 1
        val share = ((step - from).toFloat() / ((if (clip) total else steps) - from).coerceAtLeast(1)).coerceIn(0f, 1f)
        return copy(
            count = shown, stage = null, firstStep = first, lastStepAt = if (count?.step == shown.step && firstStep != null) lastStepAt else clock, engine = shown.step to steps,
            afterMs = if (part != null) afterMs else (piece?.decodeMs ?: 0L) + (piece?.fixMs ?: 0L),
            bar = b.filled(share, clock),
        )
    }

    /** ⭐ From the second step on: this run's own speed, then what was learned for the rest. */
    private fun leftMs(clock: Long): Long? {
        val (n0, t0) = firstStep ?: return null
        if (count == null) return null
        val (n, total) = engine ?: return null
        if (n <= n0) return null
        val each = (lastStepAt - t0) / (n - n0)
        return (each * (total - n) - (clock - lastStepAt)).coerceAtLeast(0L) + afterMs + later()
    }

    /** ⭐ The last node is done. ⚠ Said BEFORE the model is let go: that is not the run any more. */
    fun finished(tookMs: Long, notes: Int = this.notes.size, cancelled: Boolean = false): RunFeed =
        // ⚠ The notes stay: a batch's end is told twice, by its last picture and by its whole time.
        RunFeed(ended = Doing.Finished(tookMs, notes, cancelled), notes = this.notes, others = others)
    fun failed(why: Doing.Failed.Why): RunFeed = RunFeed(ended = Doing.Failed(why), others = others)
    fun closed(): RunFeed = RunFeed(others = others)

    /** ⭐ The run's; with no run going, the count of what goes instead (an upscale from Results). */
    fun fraction(clock: Long): Float? =
        if (running) bar.at(clock) else (pick(others) as? Doing.Counted)?.let { c ->
            // ⚠ The picture under way is not done yet.
            c.part?.let { (n, of) -> (n - 1f) / of.coerceAtLeast(1) } ?: c.takeIf { it.steps > 0 }?.let { it.step.toFloat() / it.steps }
        }

    fun doing(clock: Long): List<Doing> {
        val live = if (!running) emptyList() else listOfNotNull(
            waiting, count?.copy(leftMs = leftMs(clock)), stage?.let { Doing.Stage(it) }, loading,
        ).ifEmpty { listOf(if (loaded) Doing.Counted(0, 0) else Doing.Loading(null)) }
        // ⚠ A failure stands until something else goes on, or an upscale from Results would read "Failed".
        val end = ended?.takeUnless { it is Doing.Failed && others.any { o -> o.job != Job.DOWNLOAD } }
        return live + listOfNotNull(end) + others
    }

    fun status(clock: Long, ctx: Context): RunStatus? = runStatus(doing(clock), fraction(clock), ctx)
}
