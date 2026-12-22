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
 * item of its own. ⚠ Used on Main; only the files are written elsewhere, one at a time.
 */
class LookKeeper(
    private val scope: CoroutineScope,
    private val store: ResultsStore,
    private val waitMs: Long = 1_000,
    /** Waits for the Run's own item, which is bound here when it lands. */
    private val settled: suspend () -> Unit = {},
    private val written: (Result) -> Unit = {},
    private val failed: (Throwable) -> Unit = {},
) {
    /** ⭐ A look to keep. ⚠ The pixels, not their id: the canvas may hold another flow by the time it is written. */
    class Pending(
        val imageId: String,
        val bitmap: Bitmap,
        val originalId: String,
        val original: Bitmap?,
        val flow: Workflow,
        val types: Map<String, NodeType>,
        /** A new item for it, when there is none to rewrite. Called off the main thread. */
        val keepNew: () -> Result,
    )

    /** Output node to its item, and the original that item belongs to: a new picture on the node is another item. */
    private val items = HashMap<String, Pair<String, String>>()
    private val waiting = LinkedHashMap<String, Pending>()
    private val timers = HashMap<String, Job>()
    private val writing = Mutex()

    fun bind(nodeId: String, resultId: String, originalId: String) { items[nodeId] = resultId to originalId }

    fun itemOf(nodeId: String): String? = items[nodeId]?.first

    /** ⭐ The node was emptied: nothing more is written for its picture. */
    fun forget(nodeId: String) {
        timers.remove(nodeId)?.cancel()
        waiting.remove(nodeId)
        items.remove(nodeId)
    }

    val pending: Boolean get() = waiting.isNotEmpty() || writing.isLocked

    fun later(nodeId: String, p: Pending) {
        waiting[nodeId] = p
        timers.remove(nodeId)?.cancel()
        timers[nodeId] = scope.launch { delay(waitMs); flush() }
    }

    /** ⭐ Everything waiting is written now. The job ends when it is on disk. */
    fun flush(): Job {
        val now = LinkedHashMap(waiting)
        waiting.clear()
        // ⚠ Not cancelled: one of them may be the caller.
        timers.clear()
        return scope.launch {
            writing.withLock {
                if (now.isEmpty()) return@withLock
                settled()
                for ((node, p) in now) {
                    val target = items[node]?.takeIf { it.second == p.originalId }?.first
                    try {
                        val r = withContext(Dispatchers.IO) {
                            target?.let { store.replaceLook(it, p.bitmap, p.imageId, p.flow, p.types, p.original, p.originalId) } ?: p.keepNew()
                        }
                        items[node] = r.id to p.originalId
                        written(r)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        // ⚠ A full disk or no memory: the item keeps the look it had.
                        failed(e)
                    }
                }
            }
        }
    }
}
