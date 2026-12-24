package com.abrah.nightmare

import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * ⭐ Runs [block] while nothing sent to `Dispatchers.IO` can finish: for a test that asserts what is true BEFORE such work
 * has landed.
 *
 * ⚠ A paused main looper is not enough. `withContext(Dispatchers.IO)` whose work ends before the caller has suspended
 * returns in place, without the looper, so "a run is under way" or "nothing is shown yet" was sometimes already over on
 * the next line. A fast machine shows it: LoadReadoutTest and ResultsReadTest failed so on GitHub's Linux runners.
 *
 * Every thread `Dispatchers.IO` may use (64, or the processor count) gets a waiting task, and its queue is first in,
 * first out: whatever [block] sends there starts only after they are let go. ⚠ [block] must not itself wait for IO.
 */
internal fun <T> withIoHeld(block: () -> T): T {
    val go = CountDownLatch(1)
    val io = CoroutineScope(Dispatchers.IO)
    repeat(maxOf(64, java.lang.Runtime.getRuntime().availableProcessors())) { io.launch { go.await() } }
    try { return block() } finally { go.countDown() }
}
