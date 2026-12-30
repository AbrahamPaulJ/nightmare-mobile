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
    /** [why] null: cancelled by the person. [quiet]: nobody had asked for it ([fetchQuietly]). */
    private val onFailed: (family: String, why: Throwable?, quiet: Boolean) -> Unit,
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

    /** The download under way was asked for by nobody. */
    private var quiet = false

    /** ⚠ Once per start of the app where it fails: a phone without a network must not try at every opening. */
    private val tried = mutableSetOf<String>()

    /**
     * ⭐ [family]'s list without a tap and without a word: with a download of its model ([again]), or when its flow opens and no list is here.
     * ⚠ Not one the person deleted ([PromptPacks.leftOut]), and none that is here is replaced: a newer one is their Update.
     */
    fun fetchQuietly(family: String, again: Boolean = false) {
        if (working != null || !again && family in tried) return
        scope.launch {
            val wanted = withContext(Dispatchers.IO) { PromptPacks.ensureLoaded(app); family !in PromptPacks.packs.orEmpty() && !PromptPacks.leftOut(app, family) }
            if (!wanted || working != null) return@launch
            tried += family
            start(family, quietly = true)
        }
    }

    /** False: another model's list is coming just now. */
    fun install(family: String): Boolean {
        PromptPacks.setLeftOut(app, family, false)
        working?.let { if (it.first == family) quiet = false; return it.first == family }
        start(family, quietly = false)
        return true
    }

    private fun start(family: String, quietly: Boolean) {
        quiet = quietly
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
                onFailed(family, e.takeIf { it !is ModelInstaller.Cancelled }, quiet)
            }
        }
    }

    fun cancel() { cancelled = true }

    fun delete(family: String) {
        PromptPacks.setLeftOut(app, family, true)
        PromptPacks.put(family, null)
        scope.launch(Dispatchers.IO) { PromptLists.delete(app, family) }
    }
}
