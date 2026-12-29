package com.abrah.nightmare.canvas

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.abrah.nightmare.Said

/**
 * ⭐ Holds the [RunFeed] and what it says ([now]). ⚠⚠ It only LISTENS: whatever goes wrong in here, the run goes on and the
 * line keeps its last good text ([tell]). Called from any thread.
 */
class StatusTeller(
    private val ctx: () -> Context,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    var now by mutableStateOf<RunStatus?>(null)
        private set

    private var feed = RunFeed()
    private var startedAt = 0L
    /** What is loading since when, to learn how long this model takes. */
    private var load: Pair<String, Long>? = null
    private var part: Pair<String, Long>? = null

    @Synchronized
    internal fun tell(event: RunFeed.(Long) -> RunFeed) {
        try {
            val t = clock()
            val next = feed.event(t)
            now = next.status(t, ctx())
            feed = next
        } catch (e: Exception) {
            android.util.Log.w("RunStatus", "the status line missed an event", e)
        }
    }

    /** The bar and the time left move between events too. */
    fun tick() = tell { this }

    /** ⭐ A run begins. [goesOn]: the next picture of a batch, whose notes stay. Its samplers ([id] to the key [RunProgress] knows its model by, and whether it counts a decode). */
    fun starts(model: String?, samplers: List<Triple<String, String, Boolean>>, goesOn: Boolean = false) {
        part = null
        load = null
        startedAt = clock()
        tell { t -> start(t, loadOf(model), samplers.map { (id, key, decodes) -> RunPiece.of(id, RunProgress.of(key), decodes) }).copy(notes = if (goesOn) notes else emptySet()) }
    }

    fun loading(model: String?, copied: Float?) {
        val ms = if (copied != null) COPY_MS else loadOf(model)
        // ⚠ A launch that made a copy first says nothing about the next one: its clock starts when the copy is ready.
        if (copied != null) load = null else if (model != null && load?.first != model) load = model to clock()
        tell { t ->
            val said = loading(Doing.Loading(model, firstCopy = copied != null), t, ms)
            if (copied != null) said.copied(copied, t) else said
        }
    }

    fun loaded(served: Boolean) {
        load?.let { (model, since) -> if (served) RunProgress.record(LOAD + model, 0L, clock() - since) }
        load = null
        tell { t -> loading(null, t) }
    }

    fun nodeStarts(id: String, name: String) = tell { t -> nodeStarts(id, name, t) }
    fun nodeEnds(id: String) { endPart(); tell { nodeEnds(id) } }

    /** [model]: whose faces these are, for how long one takes. */
    fun part(what: Doing.Counted.What, n: Int, of: Int, model: String?) {
        endPart()
        val key = "$what:$model"
        part = key to clock()
        val each = RunProgress.of(key)?.totalMs ?: PART_MS
        tell { t -> part(what, n, of, each, t) }
    }

    /** ⭐ What a node said, by class. ⚠ [Said.Alert] is a toast and [Said.Part] needs its model ([part]). */
    fun said(what: Said) = tell {
        when (what) {
            is Said.Stage -> stage(what.text)
            is Said.Note -> note(what.text)
            is Said.Paused -> waiting(what.celsius?.let { Doing.Waiting(Doing.Waiting.On.HEAT, Math.round(it).toInt()) })
            is Said.Alert, is Said.Part -> this
        }
    }

    private fun endPart() { part?.let { (key, since) -> RunProgress.record(key, 0L, clock() - since) }; part = null }

    fun counted(step: Int, total: Int, asked: Int?, decodeSlot: Boolean, decoding: String, beside: String?) =
        tell { t -> counted(step, total, t, asked, decodeSlot, decoding, beside) }

    fun done(tookMs: Long) = tell { finished(tookMs) }

    /** ⭐ However a run ended. [error]: the run's own words for it, which only choose the class. */
    fun ends(error: String?, cancelled: Boolean) = tell { t ->
        when {
            cancelled && running -> finished(t - startedAt, cancelled = true)
            !cancelled && error != null -> failed(whyOf(error))
            running -> finished(t - startedAt)
            else -> this
        }
    }

    /** ⭐ Work that is no Run: an upscale or a repair from Results, a download. Told whole each time. */
    fun beside(others: List<Doing>) = tell { copy(others = others) }

    fun closed() = tell { if (running) this else closed() }

    private fun loadOf(model: String?): Long = RunProgress.of(LOAD + model)?.totalMs ?: LOAD_MS

    internal companion object {
        private const val LOAD = "load:"
        private const val LOAD_MS = 12_000L
        private const val COPY_MS = 200_000L
        private const val PART_MS = 12_000L

        private val MEMORY = listOf("memory", "памят", "内存", "メモリ", "메모리")
        private val STORAGE = listOf("enospc", "no space left", "storage", "хранилищ", "存储", "ストレージ", "저장")

        fun whyOf(error: String): Doing.Failed.Why = error.lowercase().let { e ->
            when {
                STORAGE.any { it in e } -> Doing.Failed.Why.STORAGE
                MEMORY.any { it in e } -> Doing.Failed.Why.MEMORY
                else -> Doing.Failed.Why.OTHER
            }
        }
    }
}
