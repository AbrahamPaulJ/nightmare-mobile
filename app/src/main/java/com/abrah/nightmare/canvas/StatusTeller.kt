package com.abrah.nightmare.canvas

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.abrah.nightmare.Said

/** ⭐ A node of the run that takes time. [key]: what its time is learned under. [whole]: known by its whole time, not by steps ([RunPiece.whole]). */
data class Ahead(val node: String, val key: String, val decodes: Boolean = false, val whole: Boolean = false,
    /** ⭐ How long a [whole] one takes on a phone it was measured on, until this phone has done it once. */ val usualMs: Long? = null,
    /** The fixes switched on. */ val fixes: List<Doing.Counted.What> = emptyList())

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
    private var ahead = emptyList<Ahead>()
    private var nodeAt = 0L
    /** ⚠ Something of this run has begun. Before that a run that ends was refused, which is no failure. */
    private var began = false

    @Synchronized
    internal fun tell(event: RunFeed.(Long) -> RunFeed) {
        try {
            val t = clock()
            val next = feed.event(t)
            // ⚠ Kept before it is put into words: a fault in the words must not lose what happened.
            feed = next
            now = next.status(t, ctx())
        } catch (e: Exception) {
            android.util.Log.w("RunStatus", "the status line missed an event", e)
        }
    }

    /** The bar and the time left move between events too. */
    fun tick() = tell { this }

    /** ⭐ A run begins. [goesOn]: the next picture of a batch, whose notes stay. Its [nodes] that take time, in no order. */
    fun starts(model: String?, nodes: List<Ahead>, goesOn: Boolean = false) {
        part = null
        load = null
        ahead = nodes
        if (!goesOn) began = false
        startedAt = clock()
        tell { t -> start(t, loadOf(model), nodes.map { val t0 = RunProgress.of(it.key); if (it.whole) RunPiece.whole(it.node, t0, it.usualMs) else RunPiece.of(it.node, t0, it.decodes).copy(fixes = it.fixes.associateWith { f -> partOf(f, it.key) }) }).copy(notes = if (goesOn) notes else emptySet()) }
    }

    fun loading(model: String?, copied: Float?) {
        began = true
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

    fun nodeStarts(id: String, name: String) {
        began = true
        nodeAt = clock()
        tell { t -> nodeStarts(id, name, t) }
    }

    /** [ran]: it did its work, so its time is one to learn; not served from before, not failed. */
    fun nodeEnds(id: String, ran: Boolean = true) {
        endPart()
        if (ran) ahead.firstOrNull { it.whole && it.node == id }?.let { RunProgress.record(it.key, 0L, clock() - nodeAt) }
        tell { nodeEnds(id) }
    }

    /** [model]: whose faces these are, for how long one takes. */
    fun part(what: Doing.Counted.What, n: Int, of: Int, model: String?) {
        endPart()
        val key = "$what:$model"
        part = key to clock()
        val each = partOf(what, model)
        tell { t -> part(what, n, of, each, t) }
    }

    /** ⭐ What a node said, by class. ⚠ [Said.Alert] is a toast and [Said.Part] needs its model ([part]). */
    fun said(what: Said) = tell { t ->
        when (what) {
            is Said.Stage -> stage(what.text)
            is Said.Note -> note(what.text)
            is Said.Paused -> waiting(what.celsius?.let { Doing.Waiting(Math.round(it).toInt()) })
            is Said.Stretch -> stretch(what.lastsMs, what.restMs, t)
            is Said.Alert, is Said.Part -> this
        }
    }

    private fun endPart() { part?.let { (key, since) -> RunProgress.record(key, 0L, clock() - since) }; part = null }

    fun counted(step: Int, total: Int, asked: Int?, decodeSlot: Boolean, decoding: String, beside: String?) =
        tell { t -> counted(step, total, t, asked, decodeSlot, decoding, beside) }

    fun done(tookMs: Long) = tell { finished(tookMs) }

    /** ⭐ It waits for the person (nothing painted yet): the canvas says so, and nothing goes on. */
    fun stopped() { began = false; tell { closed() } }

    /** ⭐ However a run ended. [error]: the run's own words for it, which only choose the class. True: it had begun, so its log is worth keeping. */
    fun ends(error: String?, cancelled: Boolean): Boolean {
        val worked = began
        began = false
        tell { t ->
            when {
                cancelled && running -> finished(t - startedAt, cancelled = true)
                !worked -> if (running) closed() else this
                !cancelled && error != null -> failed(whyOf(error))
                running -> finished(t - startedAt)
                else -> this
            }
        }
        return worked
    }

    /** ⭐ Work that is no Run: an upscale or a repair from Results, a download. Told whole each time. */
    fun beside(others: List<Doing>) = tell { copy(others = others) }

    fun closed() = tell { if (running) this else closed() }

    private fun partOf(what: Doing.Counted.What, model: String?): Long = RunProgress.of("$what:$model")?.totalMs ?: PART_MS

    private fun loadOf(model: String?): Long = RunProgress.of(LOAD + model)?.totalMs ?: LOAD_MS

    internal companion object {
        private const val LOAD = "load:"
        private const val LOAD_MS = 12_000L
        private const val COPY_MS = 200_000L
        private const val PART_MS = 12_000L

        private val MEMORY = listOf("memory", "памят", "内存", "メモリ", "메모리")
        /** ⚠ Whole phrases of our own texts: "storage" is in a path, and Korean "저장" is also "save". */
        private val STORAGE = listOf("enospc", "no space left", "not enough storage", "storage is full", "free some space",
            "недостаточно места", "свободного места", "存储空间不足", "可用空间", "空き容量", "저장 공간", "여유 공간")

        fun whyOf(error: String): Doing.Failed.Why = error.lowercase().let { e ->
            when {
                STORAGE.any { it in e } -> Doing.Failed.Why.STORAGE
                MEMORY.any { it in e } -> Doing.Failed.Why.MEMORY
                else -> Doing.Failed.Why.OTHER
            }
        }
    }
}
