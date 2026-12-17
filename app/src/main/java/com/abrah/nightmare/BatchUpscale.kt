package com.abrah.nightmare

import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * ⭐⭐ **Upscale a selection, one picture after another** (GitHub #195: "15 to 20 keepers, 1 minute each, idle gaps
 * between runs").
 *
 * ⚠ ONLY the loop lives here, so it is testable without a phone: the per-picture work is [HarnessViewModel]'s
 * `upscaleOne`, the SAME code a single Results upscale runs, so a batch result is saved exactly as a single one is.
 * ⚠ A failure or a skip never stops the batch: it is counted, and the end says how many (the reporter's whole point
 * is not having to come back between pictures).
 */
object BatchUpscale {

    /** One picture of the selection, as the loop needs to judge it (never the file). */
    data class Item(val id: String, val width: Int, val height: Int, val isClip: Boolean)

    /**
     * ⭐ What happened so far. A class the caller keeps, not a return value: a cancel THROWS out of [run] (that is how
     * a coroutine stops), and the "stopped after 3 of 12" line still needs the counts.
     */
    class Tally(val total: Int) {
        var done = 0
        var failed = 0
        var skipped = 0
        /** ⚠ The first failure's reason, for the log; the toast carries only counts. */
        var firstFailure: String? = null
        val clean get() = failed == 0 && skipped == 0
    }

    /**
     * ⭐ Why [item] is left out at [scale], or null to upscale it. The same two refusals a single upscale makes
     * ([com.abrah.nightmare.ui.upscaleRefusal]: a clip; [UpscaleNode.MAX_OUT_EDGE]), judged BEFORE the run so a
     * skipped picture costs no model load.
     */
    fun skipReason(item: Item, scale: Int): Skip? = when {
        item.isClip -> Skip.CLIP
        maxOf(item.width, item.height) * scale > UpscaleNode.MAX_OUT_EDGE -> Skip.TOO_BIG
        else -> null
    }

    enum class Skip { CLIP, TOO_BIG }

    /**
     * Go through [items] in order. [upscale] returns null when the picture was kept, else why not. [onStart] is
     * called with the 1-based position of each picture about to run, among the ones that will run (skipped ones do
     * not count, so "3 of 12" is real work). Cancelling the calling coroutine stops before the next picture (and
     * [upscale] itself sees it).
     */
    suspend fun run(
        items: List<Item>,
        scale: Int,
        tally: Tally = Tally(items.size),
        onStart: (position: Int, of: Int) -> Unit = { _, _ -> },
        upscale: suspend (Item) -> String?,
    ): Tally {
        val todo = items.filter { skipReason(it, scale) == null }
        tally.skipped = items.size - todo.size
        for ((i, item) in todo.withIndex()) {
            coroutineContext.ensureActive()
            onStart(i + 1, todo.size)
            val why = upscale(item)
            if (why == null) tally.done++ else {
                tally.failed++
                if (tally.firstFailure == null) tally.firstFailure = why
            }
        }
        return tally
    }
}
