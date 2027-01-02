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
    private val cancels = AtomicInteger()

    /** ⭐ The Chat's questions ([nextOfChat]) and the ones its Stop gave up. */
    private val chat = AtomicInteger()
    private val stopped: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun next(): Int = last.incrementAndGet()

    /**
     * ⭐ A question of the Chat's, below zero: it never writes to the dialog, and each side's Cancel leaves the other's alone (the agent
     * works on while the person opens Enhance).
     */
    fun nextOfChat(): Int = chat.decrementAndGet()

    /** The one question [ask] is given up: the Chat's Stop, and every stop in the `:vlm` process ([VlmService.MSG_STOP]). */
    fun cancel(ask: Int) { stopped += ask }

    /** Every question asked up to now is given up. */
    fun cancel() { cancels.incrementAndGet(); cancelled.set(last.get()) }

    /**
     * ⭐ For a step of several questions with work between them: whether a Cancel came since this was called. ⚠ [cancel] alone gives up the
     * questions already asked, so a Cancel tapped before the first, or between two, stopped nothing.
     */
    fun chain(): () -> Boolean { val at = cancels.get(); return { cancels.get() != at } }

    fun isCancelled(ask: Int): Boolean = ask in stopped || ask > 0 && ask <= cancelled.get()

    /** Whether [ask] may write to the one dialog: the newest question, not given up. */
    fun shows(ask: Int): Boolean = ask == last.get() && !isCancelled(ask)
}

/**
 * ⭐ When the `:vlm` process ends itself: once no question is waiting or being answered, and none comes for a while ([later], a timer's
 * post; [never] takes it back). ⚠ An answer that ended (a cancelled one too) started the timer with the next question already on the
 * [worker]: that one ran past the time, the [exit] queued up behind it, and the question asked after it died with the process.
 * ⚠⚠ Android freezes a process nobody is bound to, and a frozen one's timer runs out unheard: it fired the moment the next question woke
 * the process, just before that question was read, and took it along. So a timer that comes [lateMs] after it was set, by [now], waits once more.
 */
internal class IdleExit(
    private val later: (Runnable) -> Unit, private val never: (Runnable) -> Unit,
    private val worker: java.util.concurrent.Executor, private val lateMs: Long, private val now: () -> Long, private val exit: () -> Unit,
) {
    @Volatile private var setAt = 0L
    private val open = AtomicInteger()
    // ⚠ Looked at again on the worker: a question may have come since the timer fired.
    private val due = Runnable {
        if (open.get() == 0) { if (now() - setAt >= lateMs) countDown() else worker.execute { if (open.get() == 0) exit() } }
    }

    private fun countDown() { never(due); setAt = now(); later(due) }

    fun asked() { open.incrementAndGet(); never(due) }

    fun answered() { if (open.decrementAndGet() == 0) countDown() }
}
