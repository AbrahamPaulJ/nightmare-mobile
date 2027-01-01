package com.abrah.nightmare

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.isLiveFrame
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ⭐ The Output node's post-processing settings as one value: what changes the picture, and what does not. */
object PostSteps {
    val KEYS = listOf(
        MediaOutputNode.UPSCALE, MediaOutputNode.UPSCALER, MediaOutputNode.SCALE, MediaOutputNode.CREATIVITY, MediaOutputNode.AUTO_COLOR,
        MediaOutputNode.ADJUST, MediaOutputNode.BRIGHTNESS, MediaOutputNode.CONTRAST, MediaOutputNode.SATURATION, MediaOutputNode.WARMTH,
    )
    val SWITCHES = listOf(MediaOutputNode.UPSCALE, MediaOutputNode.AUTO_COLOR, MediaOutputNode.ADJUST)
    val SLIDERS = listOf(MediaOutputNode.BRIGHTNESS, MediaOutputNode.CONTRAST, MediaOutputNode.SATURATION, MediaOutputNode.WARMTH)

    fun read(node: Node): Map<String, String> = MediaOutputNode.effectiveParams(node).filterKeys { it in KEYS }

    fun on(p: Map<String, String>, step: String): Boolean = p[step].equals("true", ignoreCase = true)

    /** ⭐ The same settings with every step switched off: the original's. */
    fun off(p: Map<String, String>): Map<String, String> = p + SWITCHES.associateWith { "false" }

    /** ⭐ The upscale half of a [signature] made before; null when it has none. */
    fun upscaleOf(signature: String, p: Map<String, String>): String? = signature.substringBefore('|').takeIf { on(p, MediaOutputNode.UPSCALE) && it.isNotEmpty() }

    /** ⭐ The model an [upscaleKey] names. */
    fun modelOf(key: String): String = key.replace(Regex("_\\d+(_c\\d+)?$"), "")

    /**
     * ⭐ [want] with the enlargement [made] has, or has not: its switch and settings, and the model that made it ([key], an
     * [upscaleKey]) when another one stands behind that button by now. ⚠ As [MediaOutputNode.UPSCALER_MODEL], never as the
     * button: the built-in shares its button's id, so naming it there would name today's model.
     */
    fun keepingUpscale(want: Map<String, String>, made: Map<String, String>, key: String?, model: (String) -> String): Map<String, String> {
        val step = SET_BY.getValue(MediaOutputNode.UPSCALE) + MediaOutputNode.UPSCALE
        val kept = want.filterKeys { it !in step } + made.filterKeys { it in step }
        return if (key == null || upscaleKey(kept, model) == key) kept
        else kept + (MediaOutputNode.UPSCALER_MODEL to modelOf(key))
    }

    /** ⭐ What to put back after a change that was stopped or failed: never the enlargement chosen, which waits on the node. */
    fun undo(look: Map<String, String>, chose: Map<String, String>?, tried: Map<String, String>): Map<String, String> =
        beside(look, chose).filter { (k, v) -> k !in SET_BY.getValue(MediaOutputNode.UPSCALE) && tried[k] != v }

    /** What each step with settings of its own is set to. */
    private val SET_BY = mapOf(MediaOutputNode.UPSCALE to listOf(MediaOutputNode.UPSCALER, MediaOutputNode.SCALE, MediaOutputNode.CREATIVITY), MediaOutputNode.ADJUST to SLIDERS)

    /**
     * ⭐ What the node says beside a look: a step that is ON shows the settings that made it, a step that is OFF what the person
     * [chose] last. ⚠ An original carries the settings of the Run before it: 2x chosen, and the line said 4x again (Abraham,
     * 2026-12-30). Null: nothing was chosen on this picture, and the node keeps what it has.
     */
    fun beside(look: Map<String, String>, chose: Map<String, String>?): Map<String, String> {
        val free = SET_BY.filterKeys { !on(look, it) }.values.flatten().toSet()
        return look.filterKeys { it !in free && it in KEYS } + chose.orEmpty().filterKeys { it in free }
    }

    /**
     * ⭐ [want] without the steps [base] already holds: a picture kept with its post-processing baked in, whose untouched
     * original is gone, is never enlarged or corrected twice.
     */
    fun pending(base: Look, want: Map<String, String>, model: (String) -> String): Map<String, String> {
        if (base.signature.isEmpty()) return want
        val had = base.params
        val same = buildSet {
            if (on(had, MediaOutputNode.UPSCALE)) add(MediaOutputNode.UPSCALE)
            if (on(had, MediaOutputNode.AUTO_COLOR)) add(MediaOutputNode.AUTO_COLOR)
            if (on(had, MediaOutputNode.ADJUST) && signature(off(had) + (MediaOutputNode.ADJUST to "true"), model) ==
                signature(off(want) + (MediaOutputNode.ADJUST to "true"), model)) add(MediaOutputNode.ADJUST)
        }
        return want + same.associateWith { "false" }
    }

    /** ⭐ The upscale half of [signature], or null when there is none. [model]: the button's id to the model behind it. */
    fun upscaleKey(p: Map<String, String>, model: (String) -> String): String? =
        if (!on(p, MediaOutputNode.UPSCALE)) null
        else (p[MediaOutputNode.UPSCALER_MODEL] ?: model(p[MediaOutputNode.UPSCALER].orEmpty())).let { it + "_" + UpscaleNode.scaleOf(p[MediaOutputNode.SCALE]) + creativityKey(it, p) }

    /** ⭐ GitHub #235: only where the model reads it, and not at its own 4, so a picture kept before it is still the same one. */
    fun creativityKey(modelId: String, p: Map<String, String>): String =
        UpscalerChoice.creativityOf(p).takeIf { it != UpscalerChoice.CREATIVITY && UpscalerCatalog.byId(modelId)?.diffusion == true }?.let { "_c$it" }.orEmpty()

    /**
     * ⭐ Two settings with one signature make one picture. ⚠ A slider moved while its switch is off, or a switch over
     * four zeros, changes nothing and is not a look.
     */
    fun signature(p: Map<String, String>, model: (String) -> String): String = listOfNotNull(
        upscaleKey(p, model),
        "auto".takeIf { on(p, MediaOutputNode.AUTO_COLOR) },
        SLIDERS.map { String.format(Locale.ROOT, "%.2f", p[it]?.toFloatOrNull() ?: 0f).replace("-0.00", "0.00") }
            .takeIf { on(p, MediaOutputNode.ADJUST) && it.any { v -> v != "0.00" } }?.joinToString(","),
    ).joinToString("|")
}

/**
 * ⭐ One version of a picture: the pixels, and the post-processing that made them out of the original. [upscaled]: it was
 * enlarged after the Run; [upscaleMs] what that took, when it is known (Info's "Time · upscale"), null otherwise.
 * ⚠ [upscaled] with no [upscaleMs] (an enlargement read from the cache another session made) says no time at all: the
 * Run's Output time is a pass-through of a few ms, not this upscale's.
 */
data class Look(
    val imageId: String, val width: Int, val height: Int, val params: Map<String, String>, val signature: String,
    val upscaleMs: Long? = null,
    val upscaled: Boolean = false,
) {
    val aspect: Float get() = width.toFloat() / height.coerceAtLeast(1)
}

/** ⭐ The versions tried on ONE picture, the untouched original always first. */
data class Looks(val items: List<Look>, val at: Int = 0) {
    val original: Look get() = items.first()
    val current: Look get() = items[at]
    /** What the slider holds the current look against unless the original is asked for. */
    val previous: Look? get() = items.getOrNull(at - 1)
    val canBack: Boolean get() = at > 0
    val canForward: Boolean get() = at < items.lastIndex

    fun indexOf(signature: String): Int = items.indexOfFirst { it.signature == signature }

    /**
     * ⭐ [look] at the END and on screen: going back and trying something new loses nothing that was tried. ⚠ Past [CAP]
     * the oldest goes, never the original.
     */
    fun added(look: Look): Looks {
        val kept = items.filterIndexed { i, l -> i == 0 || l.signature != look.signature } + look
        val trimmed = if (kept.size > CAP) listOf(kept.first()) + kept.takeLast(CAP - 1) else kept
        return Looks(trimmed, trimmed.lastIndex)
    }

    companion object {
        const val CAP = 12
    }
}

/** ⭐ [nodeId] shows the current one of [looks]. ⚠ A viewer open on any of them follows: the look it left may leave memory next, and it would close. */
fun CanvasState.showing(nodeId: String, looks: Looks): CanvasState = copy(
    previews = previews + (nodeId to (looks.current.imageId to looks.current.aspect)),
    rendered = rendered + (nodeId to looks.current.imageId),
    beforePreviews = beforePreviews - nodeId,
    viewing = if (viewedNode == nodeId && looks.items.any { it.imageId == viewing }) looks.current.imageId else viewing,
)

/**
 * ⭐⭐ The looks' pixels on disk, so a dozen upscaled pictures are not held in memory. In the cache folder and bounded
 * ([maxBytes]): the oldest files go first. ⚠ Written beside and renamed, so a file that is there is whole.
 */
class LookCache(private val dir: File, private val maxBytes: Long = 200L * 1024 * 1024) {
    fun file(id: String) = File(dir, id.replace(Regex("[^A-Za-z0-9_.-]"), "_") + ".png")

    fun has(id: String): Boolean = file(id).isFile

    fun put(id: String, bitmap: Bitmap, keep: Set<String> = emptySet()) {
        val f = file(id)
        if (f.isFile) { f.setLastModified(System.currentTimeMillis()); return }
        dir.mkdirs()
        val tmp = File(dir, f.name + "." + System.nanoTime() + ".tmp")
        try {
            val ok = tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (!ok || !tmp.renameTo(f)) return
        } finally {
            tmp.delete()
        }
        trim(keep + id)
    }

    fun get(id: String): Bitmap? = file(id).takeIf { it.isFile }?.let { f ->
        f.setLastModified(System.currentTimeMillis())
        BitmapFactory.decodeFile(f.path)
    }

    private fun trim(keep: Set<String>) {
        val safe = keep.map { file(it).name }.toSet()
        val files = dir.listFiles().orEmpty().filter { it.isFile }.sortedBy { it.lastModified() }
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= maxBytes) return
            if (f.name in safe) continue
            total -= f.length()
            f.delete()
        }
    }
}

/**
 * ⭐⭐⭐ **Post-processing on the picture that is THERE** (the user, 2026-12-22: "a Run makes a NEW picture"). A changed
 * switch or setting on an Output node is applied to that Output's current picture at once: the original out of the
 * sampler, through the same steps a Run ends with. No sampler, no seed, no lock. The same settings are what the next Run
 * uses, because they ARE the node's settings.
 *
 * Every version tried is a [Look]; back and forward step through them, and put the settings that made each back on the
 * node, so the switches and the picture never disagree. One list per Output node ([looks]): two outputs never move
 * each other's.
 *
 * ⚠ Everything here runs on [scope]'s thread (Main); only the pixels are worked on elsewhere.
 */
class PostLooks(private val scope: CoroutineScope, private val host: Host) {

    interface Host {
        val canvas: CanvasState
        val types: Map<String, NodeType>
        /** Something other than an upscale of ours holds the backend: a Run, a batch, Results' upscale. */
        val busy: Boolean
        /** The model behind an upscaler button. */
        fun model(upscaler: String): String
        /** False while the upscaler is not on the phone: the download is offered elsewhere, nothing is tried. */
        fun ready(params: Map<String, String>, original: Look): Boolean
        /** ⭐ Asked for by name with its upscaler not here ([ready]): the download is offered. */
        fun offer(params: Map<String, String>) {}
        /** The settings the run that made [imageId] had on [nodeId]; null when unknown. */
        fun ranWith(imageId: String, nodeId: String): Map<String, String>?
        /** The picture of [looks]' current look on the node. ⚠ Not its settings ([setSettings]): newer ones may be waiting. */
        fun show(nodeId: String, looks: Looks)
        fun setSettings(nodeId: String, params: Map<String, String>)
        /** ⭐ The person stopped the Run while it enlarged [imageId]: only a change to its own Output's settings enlarges it. */
        fun stopped(imageId: String): Boolean = false
        suspend fun image(id: String): Bitmap?
        suspend fun store(bitmap: Bitmap, looks: Looks): String
        /** [src] enlarged. Throws [Cancelled] when the person stopped it, [Failed] with the reason when it did not work. */
        suspend fun upscale(src: Bitmap, original: Look, params: Map<String, String>): Bitmap
        /** What the last [upscale] of [original] took, in ms, or null when it is not known. */
        fun upscaleMs(original: Look): Long? = null
        fun failed(why: Throwable)
        /** A look landed or was stepped to: what Results keeps ([nodeId]'s item). */
        fun changed(nodeId: String, looks: Looks) {}
    }

    /** ⚠ Not a [CancellationException]: it is the RUN that was stopped, and this job still has the look before to put back. */
    class Cancelled : Exception("cancelled")
    open class Failed(message: String) : Exception(message)
    /** ⭐ The picture is past the size an upscale may make: the enlargement is skipped when it was on already. */
    class TooLarge(message: String) : Failed(message)

    private class Work(var want: Map<String, String>, val upscale: String?) {
        var job: Job? = null
        var upscaling = false
        var replaced = false
    }

    private val work = HashMap<String, Work>()

    /** ⭐ The settings as the person's own last change left them, per Output, with the picture they were chosen on. ⚠ Never what [step] put there. */
    private val chosen = HashMap<String, Pair<String, Map<String, String>>>()

    /** ⭐ The Output whose [enlarge] waits for its upscaler's download, and the picture it was asked for. */
    private var waiting: Pair<String, String>? = null

    private fun chose(nodeId: String, l: Looks) = chosen[nodeId]?.takeIf { it.first == l.original.imageId }?.second

    /** ⭐ Compose state: the page draws its buttons from it. Read through [of], which knows when a list is stale. */
    var looks by mutableStateOf<Map<String, Looks>>(emptyMap())
        private set

    /** ⭐ The Output an upscale is running for: its page shows the progress and Cancel. */
    var upscalingNode by mutableStateOf<String?>(null)
        private set

    /**
     * ⭐ How often a switch or setting changed what each Output shows: its page goes to the picture then, so it is seen to
     * happen (the user, 2026-12-22). ⚠ [step] never counts here: the arrows move no page.
     */
    var asked by mutableStateOf<Map<String, Int>>(emptyMap())
        private set

    private fun sig(p: Map<String, String>) = PostSteps.signature(p, host::model)

    private fun output(nodeId: String): Node? =
        host.canvas.workflow.graph.byId[nodeId]?.takeIf { it.type == MediaOutputNode.name }

    /**
     * ⭐ The looks of the picture [nodeId] shows, or null when it shows none that can be worked on (nothing yet, a clip, a
     * picture still forming). ⚠ Built from the canvas when the kept list is another picture's: a new Run needs no
     * bookkeeping to start a new list.
     */
    fun of(nodeId: String): Looks? = of(nodeId, null)

    /** ⚠ [was]: the settings BEFORE the change being applied, which are what made the picture on the node. */
    private fun of(nodeId: String, was: Map<String, String>?): Looks? {
        val c = host.canvas
        val node = output(nodeId) ?: return null
        val shown = c.previews[nodeId] ?: return null
        if (isLiveFrame(shown.first) || nodeId in c.videos) return null
        looks[nodeId]?.let { l -> if (l.items.any { it.imageId == shown.first }) return l }
        fun look(id: String, aspect: Float, p: Map<String, String>) = Look(id, (aspect * 1000).toInt(), 1000, p, sig(p))
        val now = was ?: PostSteps.read(node)
        val from = c.pictureInto(nodeId, host.types, "media")
        // ⭐ Back from Results the picture stands alone: what is baked into it is the item's ([PostSteps.pending]).
        if (from == null) return Looks(listOf(look(shown.first, shown.second, host.ranWith(shown.first, nodeId) ?: now)))
        val base = look(from, shown.second, PostSteps.off(now))
        if (from == shown.first) return Looks(listOf(base))
        return Looks(listOf(base, look(shown.first, shown.second, host.ranWith(shown.first, nodeId) ?: now)), 1)
    }

    /**
     * ⭐ Output [from] is now named [to], and nothing else changed: the looks tried on its picture are still its own. ⚠ Left under
     * the old name, the look shown was taken for the original: back was gone, and the next look made a second item in Results.
     */
    fun renamed(from: String, to: String) {
        looks[from]?.let { looks = looks - from + Pair(to, it) }
        asked[from]?.let { asked = asked - from + Pair(to, it) }
        chosen.remove(from)?.let { chosen[to] = it }
    }

    /** ⭐ The picture on the node was changed by something else (a Run, a bin): the list stands where the picture is. */
    fun follow(nodeId: String) {
        val l = of(nodeId) ?: return
        val i = l.items.indexOfFirst { it.imageId == host.canvas.previews[nodeId]?.first }
        if (i >= 0 && i != l.at) looks = looks + (nodeId to l.copy(at = i))
    }

    fun back(nodeId: String) = step(nodeId, -1)
    fun forward(nodeId: String) = step(nodeId, 1)

    private fun step(nodeId: String, by: Int) {
        val l = of(nodeId) ?: return
        val i = l.at + by
        if (i !in l.items.indices) return
        work[nodeId]?.let { replace(nodeId, it) }
        val to = l.copy(at = i)
        host.setSettings(nodeId, PostSteps.beside(to.current.params, chose(nodeId, to)))
        go(nodeId, to)
    }

    /** ⭐ Every Output whose settings no longer match its picture (a model chosen in Settings, an upscaler that landed). */
    fun syncAll() = host.canvas.workflow.graph.nodes.filter { it.type == MediaOutputNode.name }
        // ⚠ A stopped enlargement does not start again by itself because an upscaler was installed.
        .forEach { n ->
            val base = of(n.id)?.original?.imageId
            val asked = base != null && waiting == (n.id to base)
            if (asked || base == null || !host.stopped(base)) apply(n.id, null, asked)
        }

    /**
     * ⭐⭐ What [node]'s settings ask of the picture that is there. An enlargement only when it is ASKED for (Abraham,
     * 2026-12-30: Done in the Upscale window saves, for the next Run): by [now], by the switch going on, or by a switch that is
     * on over a picture still waiting for it (its upscaler has landed, its Run has). ⚠ Everything else, a colour, an upscaler
     * installed or chosen in Settings, a change made during a Run, keeps the enlargement the picture has.
     */
    private fun wanted(node: Node, l: Looks, was: Map<String, String>?, now: Boolean): Map<String, String> {
        val p = PostSteps.read(node)
        val up = MediaOutputNode.UPSCALE
        if (now || !PostSteps.on(p, up)) return p
        val running = work[node.id]
        val made = running?.want ?: l.current.params
        if (if (was == null) !PostSteps.on(made, up) else !PostSteps.on(was, up)) return p
        return PostSteps.keepingUpscale(p, made, if (running != null) running.upscale else PostSteps.upscaleOf(l.current.signature, made), host::model)
    }

    /**
     * ⭐⭐ Make [nodeId]'s picture what its settings say. Called after every change to them; does nothing when they already
     * agree, so it is safe to call twice. ⚠ Another scale alone is no reason to enlarge again ([wanted], [enlarge]).
     */
    fun sync(nodeId: String, was: Map<String, String>? = null) {
        if (was != null) choose(nodeId, was)
        apply(nodeId, was, now = false)
    }

    /** ⭐ Whether the picture on [nodeId] can be enlarged now: not while a Run or an upscale goes, nor when its own original is an enlarged one. */
    fun canEnlarge(nodeId: String): Boolean = of(nodeId) != null && !host.busy && upscalingNode == null && !staysEnlarged(nodeId)

    /** ⭐ The picture on [nodeId] came enlarged, and what it was made from is not kept: one opened from Results ([PostSteps.pending]). */
    fun staysEnlarged(nodeId: String): Boolean = of(nodeId)?.original?.let { PostSteps.upscaleOf(it.signature, it.params) != null } == true

    /** ⭐ "Upscale now": the picture there, by what its node says. Does nothing when it is that already. */
    fun enlarge(nodeId: String) {
        choose(nodeId, null)
        apply(nodeId, null, now = true)
    }

    private fun choose(nodeId: String, was: Map<String, String>?) {
        if (waiting?.first == nodeId) waiting = null
        val l = of(nodeId, was) ?: return
        chosen[nodeId] = l.original.imageId to PostSteps.read(output(nodeId) ?: return)
        // ⚠ Kept from here on: the node may now say something else than what made its picture, and [of] would take it at its word.
        if (was != null && looks[nodeId] != l) looks = looks + (nodeId to l)
    }

    private fun apply(nodeId: String, was: Map<String, String>?, now: Boolean) {
        val node = output(nodeId) ?: return
        val l = of(nodeId, was) ?: return
        var want = wanted(node, l, was, now)
        val target = sig(want)
        val running = work[nodeId]
        if (running != null) {
            if (sig(running.want) == target) { running.want = want; return }
            // ⭐ The enlargement being made is still the right one: only the colours after it changed.
            if (running.upscaling && PostSteps.upscaleKey(PostSteps.pending(l.original, want, host::model), host::model) == running.upscale) { running.want = want; return }
            replace(nodeId, running)
        }
        if (l.current.signature == target) return
        val had = l.indexOf(target)
        if (had >= 0) { ask(nodeId); go(nodeId, l.copy(at = had)); return }
        // ⚠ A Run is going: its picture is about to replace this one ([HarnessViewModel] syncs once it has landed).
        if (host.busy && running == null) return
        fun can(p: Map<String, String>) = PostSteps.pending(l.original, p, host::model).let { host.ready(it, l.original) || enlarged(l, PostSteps.upscaleKey(it, host::model)) != null }
        // ⭐ The model that made this enlargement is gone, and so are its pixels: the one behind its button takes over.
        if (!now && !can(want)) (want - MediaOutputNode.UPSCALER_MODEL).takeIf { it != want && can(it) }?.let { want = it }
        if (!can(want)) {
            // ⚠ Once: [syncAll] comes by here too while it waits.
            if (now && waiting?.first != nodeId) { waiting = nodeId to l.original.imageId; host.offer(want) }
            // ⭐ A colour on an enlargement nothing here can make: said, not dropped without a word.
            else if (!now && was != null && PostSteps.on(was, MediaOutputNode.UPSCALE)) host.offer(want)
            return
        }
        if (waiting?.first == nodeId) waiting = null
        looks = looks + (nodeId to l)
        val todo = PostSteps.pending(l.original, want, host::model)
        // ⚠ Everything asked for is in the original already, or nothing is asked: there is no new picture to make.
        if (sig(todo).isEmpty()) {
            if (l.at > 0) l.copy(at = 0).let { ask(nodeId); looks = looks + (nodeId to it); host.show(nodeId, it); host.changed(nodeId, it) }
            return
        }
        ask(nodeId)
        start(nodeId, l, want, hadUpscale = was != null && PostSteps.on(was, MediaOutputNode.UPSCALE))
    }

    private fun ask(nodeId: String) { asked = asked + (nodeId to (asked[nodeId] ?: 0) + 1) }

    /** ⚠ Out of [work] at once: the next change must not find a job that is only winding down. */
    private fun replace(nodeId: String, w: Work) {
        w.replaced = true
        work.remove(nodeId)
        if (w.upscaling && upscalingNode == nodeId) upscalingNode = null
        w.job?.cancel()
    }

    /** ⭐ To a look that exists, as soon as it is read back. ⚠ Its settings are the caller's: after a switch the node says them already. */
    private fun go(nodeId: String, l: Looks) {
        looks = looks + (nodeId to l)
        scope.launch {
            val there = host.image(l.current.imageId) != null
            // ⭐ The slider's other side, back in memory with it.
            l.previous?.let { host.image(it.imageId) }
            if (looks[nodeId] != l) return@launch
            // ⚠ Binned, or another picture there by now, while this one was read from disk: it belongs to nothing ([start]).
            if (of(nodeId)?.original?.imageId != l.original.imageId) return@launch
            if (there) { host.show(nodeId, l); host.changed(nodeId, l) }
            // ⚠ Its file was trimmed or the cache cleared: made again from the original.
            else if (l.at > 0) {
                looks = looks + (nodeId to Looks(l.items - l.current))
                start(nodeId, Looks(l.items - l.current), l.current.params)
            }
        }
    }

    /** ⭐ The look that is [key]'s enlargement and nothing else, a Run's own too: a colour goes onto it, and it is not made again. */
    private fun enlarged(l: Looks, key: String?): Look? = l.items.drop(1).firstOrNull { it.signature == key }

    /** ⭐ [graph] saying which model enlarged [imageId], when it is a look: the button may stand for another one by now. */
    fun stamped(graph: Graph, imageId: String): Graph {
        val (nodeId, look) = looks.firstNotNullOfOrNull { (n, l) -> l.items.firstOrNull { it.imageId == imageId }?.let { n to it } } ?: return graph
        val key = PostSteps.upscaleOf(look.signature, look.params)?.takeIf { nodeId in graph.byId } ?: return graph
        return graph.withParams(nodeId, mapOf(MediaOutputNode.UPSCALER_MODEL to PostSteps.modelOf(key)))
    }

    private fun start(nodeId: String, l: Looks, want: Map<String, String>, hadUpscale: Boolean = false) {
        fun todo(p: Map<String, String>) = PostSteps.pending(l.original, p, host::model)
        val w = Work(want, PostSteps.upscaleKey(todo(want), host::model))
        work[nodeId] = w
        w.job = scope.launch {
            try {
                val src = host.image(l.original.imageId) ?: throw Failed("the original picture is gone")
                var bmp = src
                var upMs: Long? = null
                var upscaled = false
                val had = enlarged(l, w.upscale)
                val there = had?.let { host.image(it.imageId) }
                if (there != null) {
                    bmp = there
                    upMs = had.upscaleMs
                    upscaled = had.upscaled
                } else if (w.upscale != null) {
                    w.upscaling = true
                    upscalingNode = nodeId
                    bmp = try {
                        host.upscale(src, l.original, want).also { upMs = host.upscaleMs(l.original); upscaled = true }
                    } catch (e: TooLarge) {
                        // ⭐ It was on already and the Run could not take it either: a colour change still applies.
                        if (hadUpscale) src else throw e
                    }
                    w.upscaling = false
                    upscalingNode = null
                }
                val p = w.want
                val out = withContext(Dispatchers.Default) { MediaOutputNode.coloured(bmp, todo(p)) ?: bmp }
                val id = host.store(out, l)
                of(nodeId)?.added(Look(id, out.width, out.height, p, sig(p), upMs, upscaled))?.previous?.let { host.image(it.imageId) }
                // ⚠ Another picture is on the node by now (a Run, another flow): this one belongs to nothing.
                val now = of(nodeId)
                if (now == null || now.original.imageId != l.original.imageId) return@launch
                val next = now.added(Look(id, out.width, out.height, p, sig(p), upMs, upscaled))
                looks = looks + (nodeId to next)
                host.show(nodeId, next)
                host.changed(nodeId, next)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // ⭐⭐ Stopped, failed or out of memory: the switch and the picture go back to the look before, together.
                if (!w.replaced) {
                    // ⚠ Only what was tried here: the rest of the node is not this change's to undo.
                    host.setSettings(nodeId, PostSteps.undo(l.current.params, chose(nodeId, l), w.want))
                    if (e !is Cancelled) host.failed(e)
                }
            } finally {
                if (work[nodeId] === w) {
                    if (upscalingNode == nodeId) upscalingNode = null
                    work.remove(nodeId)
                    // ⭐ A change made while the last step was landing. ⚠ With the node as it is for what it was: nothing is asked for here.
                    apply(nodeId, output(nodeId)?.let(PostSteps::read), now = false)
                }
            }
        }
    }
}
