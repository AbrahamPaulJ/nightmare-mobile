package com.abrah.nightmare

import android.graphics.Bitmap
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.Workflow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * ⭐⭐ **One item in Results per picture, the last look wins** (Autosave, the user 2026-12-22: "save the users last
 * selection before he runs a different one"). The item is written when the Run ends, as always; a look tried after it
 * rewrites that SAME item about a second later, or at once when he runs, opens another flow or leaves ([flush]).
 *
 * ⚠ An item he starred or kept by hand is never rewritten ([ResultsStore.replaceLook] refuses): the next look starts an
 * item of its own, and going back to the kept look writes nothing: Results never has one look twice. ⚠ Used on Main; only
 * the files are written elsewhere, one at a time.
 */
class LookKeeper(
    private val scope: CoroutineScope,
    private val store: ResultsStore,
    private val waitMs: Long = 1_000,
    /** Waits for the Run's own item, which is bound here when it lands. */
    private val settled: suspend () -> Unit = {},
    private val written: suspend (Result) -> Unit = {},
    private val failed: (Throwable) -> Unit = {},
    /** ⚠ An item the bin never deletes: one opened FROM Results, which only Results deletes. */
    private val keeps: (String) -> Boolean = { false },
    /** The items in Results that show this picture. */
    private val holding: (String) -> List<Result> = { id -> store.all().filter { it.imageId == id } },
) {
    /** ⭐ A look to keep. ⚠ The pixels, not their id: the canvas may hold another flow by the time it is written. */
    class Pending(
        val imageId: String,
        val bitmap: Bitmap,
        val originalId: String,
        val flow: Workflow,
        val types: Map<String, NodeType>,
        /** A new item for it, when there is none to rewrite. Called off the main thread. */
        val keepNew: () -> Result,
        /** ⭐ The item's times with this look, from those of its original ([ResultsStore.replaceLook]); null keeps the item's. */
        val times: ((Map<String, Long>) -> Map<String, Long>)? = null,
        /** ⭐ [PostDone] of the look. */
        val post: String? = null,
    )

    /**
     * An Output node AND the original it showed, to that picture's item. ⚠⚠ Never the node alone: up to 1.6.470 a batch, a Run with
     * Autosave off or another flow left the last autosaved picture bound to the node, and the bin deleted it from Results.
     */
    private val items = HashMap<Pair<String, String>, String>()
    /** ⚠ Pictures the bin took: a look still being saved is not kept after it. Read off the main thread. */
    private val binned = java.util.concurrent.ConcurrentHashMap.newKeySet<Pair<String, String>>()
    private val waiting = LinkedHashMap<String, Pending>()
    private val timers = HashMap<String, Job>()
    private val writing = Mutex()

    fun bind(nodeId: String, resultId: String, originalId: String) {
        binned.remove(nodeId to originalId)
        items[nodeId to originalId] = resultId
    }

    fun itemOf(nodeId: String, originalId: String): String? = items[nodeId to originalId]

    /** ⭐ The node [from] is now named [to], and nothing else changed: its pictures' items are still its own. */
    fun renamed(from: String, to: String) {
        for (key in items.keys.filter { it.first == from }) items.remove(key)?.let { items[Pair(to, key.second)] = it }
        for (key in binned.filter { it.first == from }) { binned.remove(key); binned.add(Pair(to, key.second)) }
        waiting.remove(from)?.let { waiting[to] = it }
        timers.remove(from)?.let { timers[to] = it }
    }

    /** ⭐ The bin took this picture off the node: nothing more is written for it. Its item, if it has one. */
    fun forget(nodeId: String, originalId: String): String? {
        if (waiting[nodeId]?.originalId == originalId) {
            timers.remove(nodeId)?.cancel()
            waiting.remove(nodeId)
        }
        binned.add(nodeId to originalId)
        return items.remove(nodeId to originalId)
    }

    val pending: Boolean get() = waiting.isNotEmpty() || writing.isLocked

    fun later(nodeId: String, p: Pending) {
        binned.remove(nodeId to p.originalId)
        waiting[nodeId] = p
        timers.remove(nodeId)?.cancel()
        timers[nodeId] = scope.launch { delay(waitMs); flush() }
    }

    /**
     * ⭐ Everything waiting is written now. The job ends when it is on disk. [then] runs after it and before any later look is
     * written: what the save icon does to the look it was tapped on.
     */
    fun flush(then: (suspend () -> Unit)? = null): Job {
        val now = LinkedHashMap(waiting)
        waiting.clear()
        // ⚠ Not cancelled: one of them may be the caller.
        timers.clear()
        return scope.launch {
            writing.withLock {
                if (now.isEmpty() && then == null) return@withLock
                settled()
                for ((node, p) in now) {
                    val key = node to p.originalId
                    if (key in binned) continue
                    val target = items[key]
                    // ⚠ In Results already, in an item autosave will not change: a second one of the same look is never made. An item bound to
                    // another Output does not count, its look may change.
                    if (holding(p.imageId).any { it.byHand || (it.id != target && it.id !in items.values) }) continue
                    try {
                        val r = withContext(Dispatchers.IO) {
                            target?.let { store.replaceLook(it, p.bitmap, p.imageId, p.flow, p.types, p.originalId, p.post, p.times) }
                                // ⚠ Asked again: the bin may have deleted the item while the look was being encoded.
                                ?: if (key in binned) null else p.keepNew()
                        } ?: continue
                        // ⚠ Binned while its item was being written: that item goes too, unless it was opened from Results.
                        if (key in binned) { if (!keeps(r.id)) withContext(Dispatchers.IO) { store.deleteAutosaved(r.id) } } else items[key] = r.id
                        written(r)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        // ⚠ A full disk or no memory: the item keeps the look it had.
                        failed(e)
                    }
                }
                then?.invoke()
            }
        }
    }
}
