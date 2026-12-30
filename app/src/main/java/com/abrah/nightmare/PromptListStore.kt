package com.abrah.nightmare

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ⭐ One model's prompt list on the card in Models, Tools. [count] and [bytes]: of the list here, else of the index's; null where no index was read. */
data class PromptListRow(
    val family: String,
    val name: String,
    val count: Int?,
    val bytes: Long?,
    val installed: Boolean,
    /** ⭐ The index has a newer one than the list here. */
    val update: Boolean = false,
    val progress: ModelInstaller.Progress? = null,
)

/**
 * ⭐ What the screens see of the dice's lists ([PromptLists]), and their downloads. ⚠ Their own, as the tag dictionary's: some hundred kB do not wait
 * for the 10 GB that may be downloading. Everything but the reading and fetching happens on the main thread.
 */
class PromptListStore(
    private val app: Application,
    private val scope: CoroutineScope,
    private val onLanded: (PromptPacks.Pack) -> Unit,
    /** Null: cancelled by the person. */
    private val onFailed: (family: String, why: Throwable?) -> Unit,
) {
    private var known by mutableStateOf(emptyList<PromptLists.Listed>())
    private var working by mutableStateOf<Pair<String, ModelInstaller.Progress>?>(null)

    @Volatile private var cancelled = false

    fun listed(family: String): PromptLists.Listed? = known.firstOrNull { it.family == family }
    fun progressOf(family: String): ModelInstaller.Progress? = working?.takeIf { it.first == family }?.second
    /** The model whose list is coming, or null. */
    val downloading: String? get() = working?.first

    val rows: List<PromptListRow>
        get() = PromptPacks.NAMES.map { family ->
            val here = PromptPacks.packs?.get(family)
            val l = listed(family)
            PromptListRow(
                family, l?.name ?: PromptPacks.labelOf(family), here?.prompts?.size ?: l?.count, here?.bytes ?: l?.bytes,
                installed = here != null, update = here != null && l != null && l.version > here.version, progress = progressOf(family),
            )
        }

    /** What is on the phone: the lists and the index kept from before. */
    fun load() {
        scope.launch {
            known = withContext(Dispatchers.IO) { PromptPacks.ensureLoaded(app); PromptLists.known(app) }
        }
    }

    /** ⭐ Whether there is a newer list. ⚠ Without a word when nobody asked ([done] null): it only makes Update appear. */
    fun look(done: ((Result<Unit>) -> Unit)? = null) {
        scope.launch {
            val got = withContext(Dispatchers.IO) { runCatching { PromptLists.refresh(app) } }
            got.onSuccess { known = it }
            done?.invoke(got.map { })
        }
    }

    /** False: another model's list is coming just now. */
    fun install(family: String): Boolean {
        working?.let { return it.first == family }
        cancelled = false
        working = family to ModelInstaller.Progress("connecting", 0, 0)
        scope.launch {
            val got = withContext(Dispatchers.IO) {
                runCatching {
                    PromptPacks.ensureLoaded(app)
                    PromptLists.install(app, family, { p -> scope.launch { if (working?.first == family) working = family to p } }, { cancelled })
                }
            }
            known = withContext(Dispatchers.IO) { PromptLists.known(app) }
            working = null
            got.onSuccess { PromptPacks.put(family, it); onLanded(it) }.onFailure { e ->
                if (e !is ModelInstaller.Cancelled) ErrorReport.record(e)
                onFailed(family, e.takeIf { it !is ModelInstaller.Cancelled })
            }
        }
        return true
    }

    fun cancel() { cancelled = true }

    fun delete(family: String) {
        PromptPacks.put(family, null)
        scope.launch(Dispatchers.IO) { PromptLists.delete(app, family) }
    }
}
