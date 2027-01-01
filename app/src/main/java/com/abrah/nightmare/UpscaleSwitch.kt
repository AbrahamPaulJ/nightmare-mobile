package com.abrah.nightmare

import java.util.Collections
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

/**
 * ⭐⭐ An Output's Upscale switched OFF while a Run goes: that Run leaves the enlargement out, or ends it, and goes on with the picture as it
 * was drawn (a tester, 1.6.501: "The toggle switch has no effect": Kandinsky worked on for minutes). ⚠ A Run reads its settings as it starts,
 * and keeps to them in everything else.
 */
class UpscaleSwitch {
    private val off = MutableStateFlow(emptySet<String>())
    private val leftOut: MutableSet<String> = Collections.synchronizedSet(HashSet())

    /** A Run starts or is over: what was switched in another one is nothing to it. */
    fun clear() { off.value = emptySet(); leftOut.clear() }

    /** The next picture of a batch: what was switched off stays so, what it does to this one is still to be seen. */
    fun nextPicture() { leftOut.clear() }

    fun turned(output: String, on: Boolean) { off.update { if (on) it - output else it + output } }

    /** ⭐ [g] as its pictures were really made: the switch off on each Output whose enlargement was left out. */
    fun asMade(g: Graph): Graph {
        val out = synchronized(leftOut) { leftOut.toSet() }.filter { it in g.byId }
        return out.fold(g) { now, id -> now.withParams(id, mapOf(MediaOutputNode.UPSCALE to "false")) }
    }

    /**
     * ⭐ [work], or null when [output] was switched off before it or during it. [hangUp] ends what a coroutine's cancel does not reach: the
     * request the engine is still working on. ⚠ A Run that is cancelled, and work that fails by itself, end as they always did.
     */
    suspend fun <T : Any> unlessOff(output: String, hangUp: () -> Unit, work: suspend () -> T): T? {
        if (output in off.value) { leftOut += output; return null }
        return supervisorScope {
            var ended = false
            val job = async { work() }
            val watch = launch {
                off.first { output in it }
                ended = true
                runCatching(hangUp)
                job.cancel()
            }
            try {
                job.await()
            } catch (e: Throwable) {
                if (!ended || !currentCoroutineContext().isActive) throw e
                // ⚠ What it still has to put away comes first.
                job.join()
                leftOut += output
                null
            } finally {
                watch.cancel()
            }
        }
    }
}
