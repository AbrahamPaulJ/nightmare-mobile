package com.abrah.nightmare.vlm

import java.util.concurrent.atomic.AtomicInteger

/**
 * ⭐ Audit A14-4: the questions to the vision model, numbered, so a Cancel stops the ones asked so far and never the next.
 *
 * ⚠ One flag for all of them was not enough: the next question cleared it while the cancelled answer was still being
 * written, and waited for that answer to its end. Used on both sides: the app ([VisionDescriber]) and the `:vlm`
 * process ([VlmService]). Any thread.
 */
internal class Asks {
    private val last = AtomicInteger()
    private val cancelled = AtomicInteger()

    fun next(): Int = last.incrementAndGet()

    /** Every question asked up to now is given up. */
    fun cancel() = cancelled.set(last.get())

    fun isCancelled(ask: Int): Boolean = ask <= cancelled.get()

    /** Whether [ask] may write to the one dialog: the newest question, not given up. */
    fun shows(ask: Int): Boolean = ask == last.get() && !isCancelled(ask)
}
