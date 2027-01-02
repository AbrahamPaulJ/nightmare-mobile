package com.abrah.nightmare

import com.abrah.nightmare.canvas.asCtlParams
import com.abrah.nightmare.canvas.asRefParams
import com.abrah.nightmare.canvas.ctlCropRectOf
import com.abrah.nightmare.canvas.droppingLostPictures
import com.abrah.nightmare.canvas.carryingFlow
import com.abrah.nightmare.canvas.offWhereEmptied
import com.abrah.nightmare.canvas.poseLeft
import com.abrah.nightmare.canvas.withoutEmptyControl
import com.abrah.nightmare.canvas.refCropRectOf
import com.abrah.nightmare.canvas.asParams
import com.abrah.nightmare.canvas.knobLabel

import android.app.Application
import com.abrah.nightmare.ui.isInpaintModel
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.FlowDesk
import com.abrah.nightmare.canvas.SavedWorkflow
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.localizedTitle
import com.abrah.nightmare.canvas.toSharedJson
import com.abrah.nightmare.canvas.withoutSources
import com.abrah.nightmare.canvas.NodeStatus
import com.abrah.nightmare.canvas.WorkflowStore
import com.abrah.nightmare.canvas.defaultWorkflow
import com.abrah.nightmare.canvas.missingRequirements
import com.abrah.nightmare.canvas.underNames
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.abrah.nightmare.canvas.opensWith
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async as plainAsync
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch as plainLaunch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the harness knows about the backend process. */
enum class BackendState { UNKNOWN, UP, DOWN }

data class LogLine(val stamp: String, val text: String, val bad: Boolean = false)

/**
 * The harness screen's state. The ops themselves are in [HarnessOps], which
 * knows nothing about Compose so that [OpService] can run the identical code
 * with nothing on screen.
 *
 * ⚠ This screen is scaffolding, and it says so on the device. The canvas comes
 * after the runtime works; this exists so the ops can be driven from the phone
 * and so the build/install/push loop is proven before the canvas depends on it.
 */
/**
 * ⚠ Not a node id — the key `detailsOfGraph` asks the WHOLE run for.
 *
 * ⚠⚠ Top level rather than in the companion, which already exists: a second
 * `companion object` in one class does not compile, and the error it gives
 * names every constant in the FIRST one as unresolved.
 */
private const val TOTAL_MS_KEY = com.abrah.nightmare.ui.ResultFilter.TOTAL_MS_KEY

/** ⭐ The one node of UltraFix's kept flow ([HarnessViewModel.ultrafixResult]): Info names its time "Time · UltraFix". */
internal const val ULTRAFIX_NODE = "ultrafix"

/** ⚠ Below this an Output's "upscale" only passed its picture on: an enlargement through the backend takes far longer. */
private const val PASS_THROUGH_MS = 100L

/** As long as Android shows a short toast. */
private const val TOAST_SHORT_MS = 2_000L

/**
 * ⭐ What an upscale run outside a canvas Run cost, as [com.abrah.nightmare.canvas.Result.times] keeps it: the enlarging
 * node's own time and the whole run's (the owner, 2026-12-24: "the info shown in results dont show time for upscale").
 * ⚠ A node that came back cached has no time of its own, so the run's total stands for it.
 */
internal fun upscaleRunTimes(r: GraphRun, node: String = "upscale"): Map<String, Long> = mapOf(
    node to (r.runs.lastOrNull { it.id == node && it.outcome == Outcome.RAN }?.ms ?: r.totalMs),
    TOTAL_MS_KEY to r.totalMs,
)

/**
 * ⭐ The times of the picture Output [node] shows, from its Run's own: [run] (each node's ms) and [total] (the whole run's,
 * null when not known). When it shows a look enlarged after the Run ([upscaled]), that upscale is the node's time, and
 * the whole flow is the Run's total with the node's own step swapped for it (the owner, 2026-12-24: "Add the upscale to
 * the total", so the rows add up). ⚠⚠ Derived from the Run's numbers every time, never from a total already shown: the
 * same look again, a cache hit, a look switched off and on, or another upscaler counts its upscale once, and a look
 * that is not enlarged has the Run's total. ⚠ [upscaleMs] not known (read from another session's cache): no upscale time,
 * and the Run's total as it was.
 */
internal fun shownTimes(
    run: Map<String, Long>, total: Long?, node: String?, upscaled: Boolean, upscaleMs: Long?,
): Map<String, Long> {
    fun withTotal(m: Map<String, Long>, t: Long?) = if (t == null) m else m + (TOTAL_MS_KEY to t)
    if (node == null || !upscaled) return withTotal(run, total)
    val rest = run - node
    if (upscaleMs == null) return withTotal(rest, total)
    return withTotal(rest + (node to upscaleMs), total?.let { (it - (run[node] ?: 0L)).coerceAtLeast(0L) + upscaleMs })
}

/** ⭐ [shownTimes] from the times an item holds for the picture the [look] was made from (null: a look that is not enlarged). */
internal fun lookTimes(original: Map<String, Long>, node: String?, look: Look?): Map<String, Long> =
    shownTimes(original - TOTAL_MS_KEY, original[TOTAL_MS_KEY], node, look != null, look?.upscaleMs)

/**
 * ⭐ The flow and times of [r] enlarged from Results: [own], the flow that made it, its Output upscaling with [upscaler] by [scale] in
 * [ms], as the Output's own Upscale leaves them ([shownTimes]). A picture that Output had enlarged already is this scale times that one's.
 * Null when the flow cannot say it: no Output behind a sampler, a clip's, or larger than one upscale goes. ⚠ No times of its own, none here:
 * with only the upscale's, Info called its sampler cached.
 */
internal fun enlargedFlow(
    own: com.abrah.nightmare.canvas.Workflow, r: com.abrah.nightmare.canvas.Result, upscaler: String, scale: Int, creativity: Int?, ms: Long?,
    types: Map<String, NodeType> = NODE_TYPES,
): Pair<com.abrah.nightmare.canvas.Workflow, Map<String, Long>>? {
    val g = own.graph
    val outs = g.nodes.filter { it.type == MediaOutputNode.name && !MediaOutputNode.takesVideo(g, it, types) }
        .mapNotNull { n -> com.abrah.nightmare.canvas.samplerFor(g, n.id)?.let { n to g.byId.getValue(it) } }
    // ⭐ The Output a Run with several kept it by, else the one behind its seed, else the last.
    val out = (outs.firstOrNull { it.first.id == r.batchLabel } ?: outs.firstOrNull { (_, s) -> r.seed != null && s.params["seed"] == r.seed } ?: outs.lastOrNull())?.first ?: return null
    val before = MediaOutputNode.autoUpscales(out)
    val by = scale * if (before) UpscaleNode.scaleOf(MediaOutputNode.effectiveParams(out)[MediaOutputNode.SCALE]) else 1
    if (by > UpscaleNode.NATIVE_SCALE) return null
    val set = mapOf(MediaOutputNode.UPSCALE to "true", MediaOutputNode.UPSCALER to upscaler, MediaOutputNode.SCALE to "${by}x") +
        if (creativity == null) emptyMap() else mapOf(MediaOutputNode.CREATIVITY to "$creativity")
    val took = ms?.let { it + if (before) r.times[out.id] ?: 0L else 0L }
    val times = if (r.times.isEmpty()) emptyMap() else shownTimes(r.times - TOTAL_MS_KEY, r.times[TOTAL_MS_KEY], out.id, true, took)
    return own.copy(graph = g.withParams(out.id, set)) to times
}

/** ⭐ Which flow the canvas holds, for its draft ([HarnessViewModel.keepDraft]); survives a cold start. */
private const val DRAFT_KEY_PREF = "flow_draft_key"

/** ⚠ A shared picture past this is refused, and no part of it kept ([copyShared]): an untrusted app's file. */
private const val SHARE_MAX_BYTES = 128L shl 20

/**
 * ⭐ Pure: [input] copied into [to], [max] bytes at most. False, and nothing left in [to], when it holds more or the
 * read fails. ⚠⚠ The part already written was left behind: up to [SHARE_MAX_BYTES] a picture, [SHARE_MAX_PICTURES] a
 * share, with no question asked, in a folder nothing cleans ([TempCleaner]) and no screen shows. Any app in front can
 * share (security review, 2026-12-24).
 */
internal fun copyShared(input: java.io.InputStream, to: java.io.File, max: Long): Boolean {
    val whole = runCatching {
        to.outputStream().use { out ->
            val buf = ByteArray(1 shl 16)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > max) return@use false
                out.write(buf, 0, n)
            }
            true
        }
    }.getOrDefault(false)
    if (!whole) to.delete()
    return whole
}

/** ⚠ The most pictures one share brings in. */
private const val SHARE_MAX_PICTURES = 8

/** ⚠ Pure: the saved flow a draft key names (`saved:<name>`), or null for a recipe, a result or nothing (GitHub #114). */
/**
 * ⚠ Pure: whether the flow under [key] keeps a draft ([HarnessViewModel] per-flow autosave): a recipe's, while
 * [keep] ([Prefs.keepFlowEdits]); a saved flow's never (Saved #8050: it opens as saved); no key, none.
 */
internal fun keepsDraft(key: String?, keep: Boolean): Boolean = keep && key != null && !key.startsWith("saved:")

/**
 * ⭐ Review error-paths-5: a describe that came back empty (a preamble-only answer, or the model's files gone) says
 * what happened and what to try. It said "Could not describe the picture: Qwen3-VL 4B", the model's name as the reason.
 */
internal fun describedNothing(context: Context): java.io.IOException =
    java.io.IOException(context.getString(R.string.describe_empty))

/**
 * ⚠ Pure: the one node [after] has under another name, as (old id, new id), or null. A rename and nothing else: the same
 * nodes in the same order, that node's own values untouched, and every wire that named it naming it still. ⚠ A node
 * deleted and another added in one edit is not one: the new node is at the end of the list, or holds other values.
 */
internal fun renamedNode(before: Graph, after: Graph): Pair<String, String>? {
    if (before === after || before.nodes.size != after.nodes.size) return null
    var at = -1
    for (i in before.nodes.indices) {
        if (before.nodes[i].id == after.nodes[i].id) continue
        if (at >= 0) return null
        at = i
    }
    if (at < 0) return null
    val from = before.nodes[at].id
    val to = after.nodes[at].id
    val moved = before.nodes.map { n ->
        n.copy(
            id = if (n.id == from) to else n.id,
            inputs = n.inputs.mapValues { (_, src) -> if (src.node == from) src.copy(node = to) else src },
        )
    }
    return (from to to).takeIf { moved == after.nodes }
}

/**
 * ⚠ Pure: whether [draft] can be the draft of the flow [fresh] builds: what feeds its Output is a node of the same
 * kind (a video node or not), whatever it is called. Saved #8046 (a nubia Z80 Ultra, 1.6.284, a screen recording): Use on MiniMax H3,
 * Text to video, and the canvas stayed on the SD 1.5 Text to image flow. The Text to video draft HELD that flow (a
 * draft written under a key that was no longer the canvas's), so opening Text to video restored it. ⚠ Both ends ask
 * this: a draft that does not fit is neither written ([HarnessViewModel.keepDraft]) nor restored (`openRecipeNow`).
 */
internal fun draftFits(fresh: Graph, draft: Graph): Boolean {
    fun fed(g: Graph) = g.nodes.firstOrNull { it.type == "core.output" }?.inputs?.get("media")?.node
    val main = fed(fresh) ?: return true
    val want = fresh.byId[main] ?: return true
    val video = want.type in VIDEO_MODEL_TYPES
    fun fits(got: Node): Boolean {
        if ((got.type in VIDEO_MODEL_TYPES) != video) return false
        // ⭐ GitHub #162 (1.6.353, "Image to image ... just loads the standard text 2 image"): Text to image and Image to
        // image share every node id and the sampler, so a Text to image canvas filed under Image to image by an older
        // version passed every check here and came back as that flow's draft. Each port the fresh flow wires into its
        // main node must still be wired: a flow with its picture input gone is another flow.
        if (want.inputs.keys.any { it !in got.inputs }) return false
        if (video) return true
        // ⭐ A picture flow's draft renders the model it is filed under: the same generator type and the same model.
        // ⚠ Saved #8080 (1.6.293, a screen recording): Use on FLUX.3, Text to image, and the canvas stayed on Fibo 2.0 Edit's
        // Text to image, its current model unchanged. Both flows feed Output from a `generate` node that is not a video one,
        // so the check above let Fibo's canvas through as FLUX.3's draft.
        if (got.type != want.type) return false
        val m = want.params["model"]
        return m.isNullOrBlank() || got.params["model"].isNullOrBlank() || got.params["model"] == m
    }
    // ⭐ By its place, not its name: a generator called "Portrait", or put in anew, is still what the Output shows. Asked by
    // name, the draft was refused, and every edit of that flow was gone without a word.
    draft.byId[main]?.let { if (fits(it)) return true }
    val seen = mutableSetOf<String>()
    val queue = ArrayDeque(draft.nodes.filter { it.type == "core.output" }.mapNotNull { it.inputs["media"]?.node })
    while (queue.isNotEmpty()) {
        val n = queue.removeFirst().takeIf(seen::add)?.let { draft.byId[it] } ?: continue
        if (fits(n)) return true
        queue += n.inputs.values.map { it.node }
    }
    return false
}

/**
 * ⚠ Pure: a DiT engine is stuck when a render's stream is OPEN and has said nothing for [quietMs] past the limit. With no
 * stream there is nothing to be stuck in: the clock of the last one runs on for ever (`Backend.quietForMs`).
 */
internal fun engineStuck(streaming: Boolean, quietMs: Long, limitMs: Long = 30_000L): Boolean = streaming && quietMs > limitMs

/** ⭐ Pure: a Cancel that lets a DiT engine finish its decode, which hears of no hang-up: the bar says so, for the next Run waits behind it, with [Prefs.decodeTwice] for up to three. */
internal fun decodesOn(decoding: Boolean, stopped: Boolean, dit: Boolean): Boolean = decoding && !stopped && dit

/**
 * ⚠ Pure: what is said when a Cancel stops a silent engine. ⭐ [decoding]: every step was done, and a decode says nothing while it works (21 s on an 8 Gen 3,
 * twice or three times that with [Prefs.decodeTwice]). It is stopped all the same: it would go on for as long, with the next Run behind it.
 * [quietMs]: a decode that really hangs shows by it.
 */
internal fun stoppedWords(decoding: Boolean, quietMs: Long): String =
    if (decoding) "cancelled while the picture was decoded, after ${quietMs / 1000} s without a word from the engine, so it was stopped. The next Run starts it again"
    else "the engine was not responding, so it was stopped. The next Run starts it again"

/**
 * ⭐ CK-D4: the 8 Gen 1 NPU route stopped answering twice in a row, each ended by a Cancel. The person is told which switch
 * turns it off; the app does not turn it (a first stage that is only slow looks the same).
 */
internal class RouteHangs {
    private var inARow = 0
    private var lastHang = -1
    private var who = ""
    /** ⚠ An import is counted by itself: one of its failures and one of Anima's are not two in a row. */
    private fun count(of: String): Boolean { if (of != who) { inARow = 0; who = of }; return ++inARow >= 2 }
    /** An engine was stopped for not answering. True when it is time to name the switch. */
    fun hung(onRoute: Boolean, launch: Int, of: String = ""): Boolean {
        if (!onRoute) return false
        lastHang = launch
        return count(of)
    }
    /** ⭐ …and for a runner that was gone ([BackendProcess.hexRunnerGone]). ⚠ The same launch starts it again, so its next picture clears it. */
    // ⚠ An import's crashes are counted apart from its stuck Cancels: two crashes move it to the CPU, and a Cancel may only be a slow first stage.
    fun gone(of: String = ""): Boolean { lastHang = -1; return count(if (of.isEmpty()) of else "$of gone") }
    /** ⭐ The import left the NPU ([DitRoute.offHexAnima]): put back there, it starts from nothing. */
    fun settled() { inARow = 0 }
    /** ⚠ Only a launch AFTER the hang clears it: a Face edit with the engine still stopped says nothing about the route. */
    fun worked(launch: Int) { if (launch != lastHang) inARow = 0 }
}

/** ⚠ Pure: the recipe id in a draft key (`recipe:<id>` or `recipe:<id>:<model>`), or null for any other key. */
internal fun draftRecipeId(key: String?): String? =
    key?.takeIf { it.startsWith("recipe:") }?.removePrefix("recipe:")?.substringBefore(':')?.takeIf { it.isNotBlank() }

/** ⭐ Remove background on RMBG 3.0: the key of its drafts names the model after the flow; BiRefNet's names none. */
internal fun cutsWithRmbg(graph: Graph): Boolean = graph.nodes.any { ModelCatalog.byId(it.params["model"].orEmpty())?.matte == true }

/** ⚠ The flow a draft under [key] belongs to: Remove background is two, and which one opens changes with what is installed. */
internal fun draftBuild(r: com.abrah.nightmare.canvas.Recipe, key: String): com.abrah.nightmare.canvas.Workflow =
    if (r.id == com.abrah.nightmare.canvas.REMOVE_BG) com.abrah.nightmare.canvas.removeBgWorkflow(rmbg = ':' in key.removePrefix("recipe:"))
    else r.build()

/** ⚠ Pure: after a Cancel, is the server stopped? One that only upscales: always. One that holds a model: only for a [slow] upscaler. */
internal fun stopsAfterUpscaleCancel(upscaling: Boolean, slow: Boolean, upscalesOnly: Boolean): Boolean = upscaling && (upscalesOnly || slow)

internal fun restoredFlowName(key: String?): String? =
    key?.takeIf { it.startsWith("saved:") }?.removePrefix("saved:")?.takeIf { it.isNotBlank() }

/** ⭐⭐ What the Results filter reads — see `HarnessViewModel.resultTags`. */
/**
 * ⭐ What a kept result can be filtered by ([HarnessViewModel.resultTags], [com.abrah.nightmare.ui.ResultFilter]).
 * [text] is every prompt, negative and the sweep label (the search before GitHub #117); the rest came with #117.
 */
data class ResultTags(
    val models: Set<String>,
    val text: String,
    val prompt: String = "",
    val negative: String = "",
    /** Sampler LABELS ("Euler A"). */
    val samplers: Set<String> = emptySet(),
    /** Schedule suffixes, `""` = Normal. */
    val schedules: Set<String> = emptySet(),
    /** The LAST sampler's, the one whose render this is. */
    val steps: Int? = null,
    val cfg: Double? = null,
    val upscaled: Boolean = false,
    val fromImage: Boolean = false,
    val reference: Boolean = false,
)

class HarnessViewModel(app: Application) : AndroidViewModel(app) {

    private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
    private fun text(@androidx.annotation.StringRes id: Int, vararg args: Any): String =
        getApplication<Application>().getString(id, *args)

    /**
     * ⭐⭐ The two flows, each with its pictures and its last Run ([FlowDesk]): the one Default and Advanced show, and the Chat's own (Abraham,
     * 2027-01-01). Everything here is about [desk]: the open one, unless the caller works [on] the Chat's. ⚠ What starts there stays there:
     * every coroutine of this class takes its flow along ([launch]), so a Run's end finds the flow it began with, whatever is on screen.
     */
    private val onDesk = ThreadLocal<FlowDesk?>()
    internal val openDesk = FlowDesk({ getApplication() }, ::looksFor, ::keeperFor)
    private val chatLater = lazy { FlowDesk({ getApplication() }, ::looksFor, ::keeperFor, chat = true).also(::readChatsFlow) }
    internal val chatDesk: FlowDesk get() = chatLater.value
    private val desk: FlowDesk get() = onDesk.get() ?: openDesk
    /** ⚠ The Chat's only once there is one: asking must not make it. */
    private fun desks(): List<FlowDesk> = if (chatLater.isInitialized()) listOf(openDesk, chatDesk) else listOf(openDesk)

    /** ⭐ Whose Run, sweep or enlargement has the latch, while [busy]. State: the other side's bar says so. */
    private var runDesk by mutableStateOf<FlowDesk?>(null)

    /** ⭐ What goes on on the OTHER side of [d], for its bar: the Chat's by name. Null when that side draws nothing. */
    internal fun elsewhere(d: FlowDesk): com.abrah.nightmare.canvas.RunElsewhere? {
        val it = runDesk?.takeIf { busy && it !== d && drawing } ?: return null
        val now = it.statusLine.now
        return com.abrah.nightmare.canvas.RunElsewhere(if (it.chat) now?.by(text(R.string.agent_title)) else now, it.runLog.startedAtMs)
    }

    /** What holds the latch draws a picture: no health check, nothing of Results'. */
    private val drawing get() = runLabel == "canvas" || runLabel == "batch" || runLabel == POST_RUN

    /** ⭐ [block] about [d]'s flow. */
    internal fun <T> on(d: FlowDesk, block: () -> T): T {
        val was = onDesk.get()
        onDesk.set(d)
        try { return block() } finally { onDesk.set(was) }
    }

    /** ⚠⚠ Every `launch` and `async` in this class is one of these two (a member wins over the library's). */
    private fun CoroutineScope.launch(
        context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
        start: kotlinx.coroutines.CoroutineStart = kotlinx.coroutines.CoroutineStart.DEFAULT,
        block: suspend CoroutineScope.() -> Unit,
    ): kotlinx.coroutines.Job = plainLaunch(context + takenAlong(), start, block)

    private fun <T> CoroutineScope.async(
        context: kotlin.coroutines.CoroutineContext = kotlin.coroutines.EmptyCoroutineContext,
        start: kotlinx.coroutines.CoroutineStart = kotlinx.coroutines.CoroutineStart.DEFAULT,
        block: suspend CoroutineScope.() -> T,
    ): kotlinx.coroutines.Deferred<T> = plainAsync(context + takenAlong(), start, block)

    private fun takenAlong(): kotlin.coroutines.CoroutineContext =
        onDesk.get()?.let { onDesk.asContextElement(it) } ?: kotlin.coroutines.EmptyCoroutineContext

    /** ⭐ The Chat's flow as it was left. ⚠ Read where it is first asked for, so nobody sees the starter flow in its place. */
    private fun readChatsFlow(d: FlowDesk) {
        val back = try {
            chatStore.load(CURRENT)
        } catch (e: Exception) {
            android.util.Log.w("Harness", "the Chat's flow could not be read: ${e.message}")
            runCatching { chatStore.keepUnreadable(CURRENT) }
            null
        }
        d.restored = true
        d.restoreLanded = true
        if (back != null) d.canvas = CanvasState(back.workflow).withView(back.view)
        d.baseline = d.canvas.workflow
        d.untouched = d.canvas.workflow.graph
        if (back != null) on(d) { refreshPreviews() }
    }

    /** ⚠ Beside the saved flows, not among them: it is no flow of the list. [PickedFiles.sweep] reads it for the photos it names. */
    private val chatStore by lazy { WorkflowStore(java.io.File(getApplication<Application>().filesDir, PickedFiles.CHAT)) }

    val log = mutableStateListOf<LogLine>()

    /** ⭐⭐ The one log with times: the app's lines and a run's ([com.abrah.nightmare.canvas.RunHistory]). */
    val history get() = desk.history
    var backend by mutableStateOf(BackendState.UNKNOWN)
        private set
    /**
     * ⭐⭐⭐ **A RUN is in flight** — a render, a sweep, or a harness op. Not a
     * download.
     *
     * ⚠⚠⚠ It used to mean both, because the harness screen gates the same
     * buttons on either, and that is what put a red **Cancel** on the CANVAS
     * during an 8.6 GB model download. Pressing it called [cancelRun], whose
     * `runJob` is null when nothing is rendering — so it aborted whatever HTTP
     * the backend had open, said "cancelling…", and the download carried on. A
     * red Cancel that does not cancel what it appears to be about. Reported
     * from the phone, 2026-09-15.
     *
     * ⚠⚠ A second symptom from the same latch: Run was refused mid-download
     * with *"canvas ignored — already running"*, which names nothing the user
     * can see. Refusing is right; that sentence was not.
     *
     * ⇒ An install sets [installing] and nothing else. [working] is the OR, for
     * the one screen that genuinely means either.
     */
    var busy by mutableStateOf(false)
        internal set

    /** ⭐ The model [selectModel] was last asked for, so one that waited out a run is not selected over a later choice. */
    private var pendingSelect: String? = null

    /** The last decoded image. The first pixels this project puts on screen. */
    var image by mutableStateOf<ImageBitmap?>(null)
        private set

    /**
     * Live sampler progress, or null when nothing is sampling. A pair rather
     * than a float: the raw step and total are what the log needs, and a
     * fraction computed here would hide a denominator that changed.
     */
    var progress by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /**
     * Which half of the app is on screen.
     *
     * ⭐ The CANVAS is the default. The harness was the launch screen for as
     * long as this project had no users, and it shows: a person opening the app
     * met "start backend" / "encode_text" / "vae_decode" buttons before anything
     * they wanted. The harness is still there behind the top bar, because the
     * op log is where a failure is actually diagnosed.
     */
    var showCanvas by mutableStateOf(true)
        private set

    fun setCanvasVisible(on: Boolean) { showCanvas = on }

    // ---- app settings ----------------------------------------------------

    /**
     * ⭐ The app's own theme. ⚠ Mirrored into state so Compose recomposes;
     * `Prefs` owns the disk and this owns the frame.
     */
    var theme by mutableStateOf(Prefs.theme)

    /** ⭐ The accent colour, mirrored like [theme]. */
    var accent by mutableStateOf(Prefs.accent)

    /** ⭐ The Material 3 style ([Prefs.material3]), mirrored like [theme]. */
    var material3 by mutableStateOf(Prefs.material3)

    fun chooseMaterial3(value: Boolean) {
        Prefs.setMaterial3(getApplication(), value)
        material3 = value
    }

    /**
     * ⭐⭐ Where model files are fetched from — **an observable copy of
     * [Prefs.downloadBase]**, for the same reason [theme] is one.
     *
     * ⚠⚠⚠ Reported from the phone 2026-09-21: the hf-mirror and Custom
     * radios "isnt working". They were, in the sense that the preference was
     * written and every download honoured it — `Prefs.apply()` reads the same
     * field. What did not work was the SCREEN: it read `Prefs.downloadBase`
     * directly, and that is a plain `var`, so nothing recomposed, the
     * selection never moved, and the custom field's `remember` key never
     * changed. Indistinguishable from broken, and worse than broken — it was
     * silently doing what the UI denied.
     *
     * ⇒ The pattern already existed one line up. `theme` is a plain `var` in
     * [Prefs] too and the screen never touches it: the view model holds the
     * observable copy and passes it in. I read the singleton instead of
     * looking at how its neighbour was done.
     */
    var downloadBase by mutableStateOf(Prefs.downloadBase)
        private set

    /**
     * ⚠ `chooseTheme`, not `setTheme`: a `var theme` already generates a
     * `setTheme` on the JVM, and the two clash at the bytecode level with an
     * error that names a signature rather than the property.
     */
    /**
     * ⭐⭐ Point the open inspector at another node — the node strip
     * (`canvas/NodeStrip`).
     *
     * ⚠⚠ Clears `focusField`, `cropRequest` and its tab, because all three
     * belong to the node being LEFT. A crop request that survived the switch
     * would open the crop popup on the node just arrived at, which is the same
     * class of bug as a `remember` that outlives its subject.
     *
     * ⚠ Does not touch the canvas SELECTION or mark the flow dirty: looking
     * at a node changes nothing about the graph.
     */
    fun inspectNode(id: String) {
        if (canvas.workflow.graph.byId[id] == null) return
        canvas = canvas.copy(
            editing = id,
            focusField = null,
            cropRequest = null,
            cropRequestTab = 0,
        )
    }

    /** ⭐ The three low-RAM switches, observable for Settings ([Prefs.lowRam]). */
    var lowRam by mutableStateOf(Prefs.lowRam(getApplication()))
        private set

    /** ⭐ Read again as Settings opens: a launch's failed self-test turns the GPU switch on by itself ([DitGpu.switchOn]). */
    fun refreshLowRam() { lowRam = Prefs.lowRam(getApplication()) }

    // ---- Tag autocomplete ([TagDictionary]; Settings → Prompts) ------------------------------

    /** ⭐ What Settings shows of the dictionaries. ⚠ Read off main ([refreshTags]): it counts lines. */
    var tagState by mutableStateOf<TagDictionary.State?>(null)
        private set
    var tagProgress by mutableStateOf<ModelInstaller.Progress?>(null)
        private set
    @Volatile private var tagCancel = false

    fun refreshTags() {
        val app = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val s = TagDictionary.state(app)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { tagState = s }
        }
    }

    fun chooseTagsEnabled(on: Boolean) {
        TagDictionary.setEnabled(getApplication(), on)
        refreshTags()
    }

    fun downloadTags() {
        if (tagProgress != null) return
        val app = getApplication<Application>()
        tagCancel = false
        tagProgress = ModelInstaller.Progress("starting", 0, TagDictionary.DOWNLOAD_BYTES)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                TagDictionary.download(
                    app,
                    onProgress = { p -> viewModelScope.launch { if (tagProgress != null) tagProgress = p } },
                    isCancelled = { tagCancel },
                )
                viewModelScope.launch { say("tag dictionary installed"); worked("tags") }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch { say("tag dictionary download cancelled", bad = true) }
            } catch (e: Exception) {
                ErrorReport.record(e)
                viewModelScope.launch { failed("tags", whyFailed(e)) }
            } finally {
                viewModelScope.launch { tagProgress = null }
                refreshTags()
            }
        }
    }

    fun cancelTagDownload() { tagCancel = true }

    fun importTags(uri: android.net.Uri, translation: Boolean) {
        val app = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val name = runCatching {
                app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: "import.csv"
            try {
                val n = TagDictionary.import(app, uri, name, translation)
                viewModelScope.launch { worked("tags"); say("imported $name: $n ${if (translation) "translations" else "tags"}") }
            } catch (e: Exception) {
                ErrorReport.record(e)
                viewModelScope.launch { failed("tags", e.message ?: e.javaClass.simpleName) }
            }
            refreshTags()
        }
    }

    fun clearTags(translation: Boolean) {
        TagDictionary.clear(getApplication(), translation)
        refreshTags()
    }

    /**
     * ⭐ Flip one low-RAM switch. ⚠ `--lowram` binds at LAUNCH, so a backend of
     * the family it governs is stopped: the next Run relaunches with the new
     * setting instead of silently keeping the old one.
     */
    fun chooseLowRam(key: String, on: Boolean) {
        val app = getApplication<Application>()
        Prefs.setLowRam(app, key, on)
        lowRam = Prefs.lowRam(app)
        val governs: (ModelSpec) -> Boolean = { it.takesAtLaunch(key) }
        if (key == Prefs.KEY_DIT_GPU || key == Prefs.KEY_V69_NPU) {
            DitEngine.refresh(app)
            refreshModels()
            // ⭐ The other engine, fetched now rather than at the next Run's popup: two renames when it is kept
            // ([DitEngine.restoreSpare]), else its 23 MB in the background, as after an app update.
            if (key == Prefs.KEY_DIT_GPU) updateDitEngineQuietly()
        }
        val resident = BackendProcess.launchedKey?.model?.let { ModelCatalog.byId(it) }
        if (resident != null && governs(resident)) {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                // ⚠ After the render in flight, never under it (canvas or API): the
                // other stop paths go through `run`, which refuses while busy.
                while (busy || RunLock.heldBy != null) kotlinx.coroutines.delay(500)
                if (BackendProcess.launchedKey?.model?.let { ModelCatalog.byId(it) }?.let(governs) == true) BackendProcess.stop()
            }
            say("${resident.label}: setting changed. The next Run relaunches the backend")
        }
    }

    fun chooseTheme(value: Prefs.Theme) {
        Prefs.setTheme(getApplication(), value)
        theme = value
    }

    fun chooseAccent(value: Prefs.Accent) {
        Prefs.setAccent(getApplication(), value)
        accent = value
    }

    /**
     * ⭐⭐ Where model files are downloaded from — [Prefs.downloadBase].
     *
     * ⚠ Nothing is re-read or refreshed afterwards: the catalogue holds whole
     * URLs and the substitution happens at the connection ([Prefs.apply]), so
     * a change takes effect on the next download with no rebuild of anything.
     * Upstream has to call `refreshAllModels()` here; we do not.
     */
    fun chooseDownloadBase(value: String) {
        Prefs.setDownloadBase(getApplication(), value)
        // ⚠ Read BACK from Prefs rather than echoing `value`: it normalises
        // (trailing slash, blank falling back to Hugging Face), and the screen
        // must show what was actually stored.
        downloadBase = Prefs.downloadBase
        say("downloads now come from $downloadBase")
    }

    /**
     * ⭐⭐ Delete the scratch [TempCleaner] found, and SAY what was freed.
     *
     * ⚠⚠ The number comes from the delete, not from the scan that offered
     * it: a target can vanish between the two (a download finishing, Android
     * clearing its own cache), and reporting the scan would claim bytes that
     * were never freed here.
     */
    /** ⭐ Models / Settings, Free space ([SharedFiles], TG-023). ⚠ Refused mid-render: a launch may be reading one. */
    fun cleanDuplicates(dups: List<SharedFiles.Dup>) {
        if (working || RunLock.heldBy != null) {
            say("not while a render runs", bad = true)
            return
        }
        viewModelScope.launch {
            val freed = withContext(Dispatchers.IO) {
                runCatching { SharedFiles.apply(ModelCatalog.root(getApplication()), dups) }.getOrElse { e -> say("free space: ${e.message}", bad = true); 0L }
            }
            say("freed ${freed shr 20} MB: ${dups.size} second copies now read the copy that stays")
            refreshModels()
        }
    }

    fun cleanTempFiles() {
        viewModelScope.launch {
            val freed = withContext(Dispatchers.IO) {
                // ⚠ An API render is busy too, and `working` does not see it.
                TempCleaner.clean(getApplication(), busy = working || RunLock.heldBy != null)
            }
            say("cleaned ${freed shr 20} MB of temp files")
        }
    }
    /**
     * Pixels for an image id, cached per id.
     *
     * ⚠ Cached because it is called from the draw pass: converting a Bitmap on
     * every frame would re-allocate a megabyte per node per frame.
     */
    private val bitmaps = mutableMapOf<String, ImageBitmap>()

    fun imageFor(id: String): ImageBitmap? {
        bitmaps[id]?.let { return it }
        val b = (ops.images.get(id) ?: strays.get(id)?.also { strays.remove(id) })?.asImageBitmap() ?: return null
        // ⚠⚠⚠ **Pruned to what is still LIVE.** This map only ever grew, and a
        // preview pass mints a new full-size picture per edit — so every
        // framed preview ever drawn stayed reachable from here: hundreds of MB
        // of dead bitmaps for the GC to walk, which is lag (found 2026-09-24).
        // ⚠⚠ Live = still in the store OR still referenced by the canvas. The
        // store keeps few and has no disk behind it, so a picture the canvas
        // still shows may exist ONLY here; dropping it would blank its node.
        // ⚠ Also once the store is full: it is evicting then, and below 24 entries this map
        // pinned the pixels of pictures the store had already let go.
        if (bitmaps.size >= BITMAP_CACHE || ops.images.size >= ops.images.limit) {
            val shown = shownImageIds()
            bitmaps.keys.retainAll { it in ops.images || it in shown }
        }
        bitmaps[id] = b
        notRedrawn -= id
        return b
    }

    /** ⚠ The image ids the canvas draws, which must outlive the store ([imageFor], [trimImageStore]). */
    private fun shownImageIds(): Set<String> = buildSet {
        for (d in desks()) {
            val c = d.canvas
            c.previews.values.forEach { add(it.first) }
            c.beforePreviews.values.forEach { add(it.first) }
            // ⚠ The ControlNet hints too: they live only in the small store, and a pruned
            // one left its Swap node blank with a signature that said it was done.
            c.controlHints.values.forEach { add(it.first) }
            addAll(c.rendered.values)
            c.viewing?.let { add(it) }
            // ⚠ Each Output's original and the look before the one shown: [PostLooks.Host.show] keeps them in the
            // store on purpose, and the looks row and Compare read them only from here, never from [LookCache].
            for (n in c.workflow.graph.nodes) if (n.type == MediaOutputNode.name) d.looks.of(n.id)?.let { l ->
                add(l.original.imageId)
                l.previous?.let { add(it.imageId) }
            }
        }
    }

    /**
     * ⭐ The executor's pictures past [ImageStore.budgetFor] go, except those the canvas draws.
     * ⚠⚠ Between runs only ([ImageStore.trimTo]): a Run's start prunes the executor's cache
     * against the store, so a node whose picture went runs again.
     */
    private fun trimImageStore() {
        val shown = shownImageIds()
        ops.images.trimTo(imageStoreBudget, shown)
        bitmaps.keys.retainAll { it in ops.images || it in shown }
        strays.retain(shown)
    }

    /** ⭐ Pictures the canvas drew after the store let them go ([imageFor]): [bitmaps] held the only copy, so it is parked here. */
    private val strays = ImageStore(limit = Int.MAX_VALUE)

    /**
     * ⚠⚠ What [bitmaps] held when it was emptied and nothing has drawn since. [bitmaps] kept such a picture when the store let
     * it go; without it the store's own copy is the last one, so it goes to [strays] instead ([ImageStore.spill]).
     */
    private val notRedrawn: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** ⚠ On main: the app's open cards ([backOnScreen]); a picture shared to the app gets one of its own. */
    private var cards = 0

    private var awayJob: kotlinx.coroutines.Job? = null

    /** ⚠ Read by the parking thread between two pictures: a person who is back stops it. */
    @Volatile
    private var away = false

    /** ⚠ A save, a share or a Send to that is still writing its file ([heldAway]). */
    private val pictureWork = java.util.concurrent.atomic.AtomicInteger()

    private fun kotlinx.coroutines.Job.heldAway() {
        pictureWork.incrementAndGet()
        invokeOnCompletion { pictureWork.decrementAndGet() }
    }

    /** ⭐ Why the pictures stay in memory although the app is out of sight, or null. */
    internal fun awayHeldBy(): String? = when {
        busy || RunLock.heldBy != null || BackendIdle.inUse() -> "a run"
        installing != null -> "a download or an import"
        previewJob?.isActive == true -> "a preview"
        pictureWork.get() > 0 -> "a save or a share"
        else -> null
    }

    /**
     * ⭐⭐ Out of sight ([MainActivity.onStop]): after [BackendIdle.GRACE_MS] with nothing running, the pictures held in memory go to
     * files ([AwayPictures]) and the small models close. Without it a canvas of large pictures held up to 1 GB for as long
     * as the process lived, and Android ends the biggest background apps first. ⚠ Nothing is lost: each comes back,
     * the same pixels, when it is next drawn or used.
     *
     * ⚠ Only when no other card of the app is in front: a new card starts before the old one stops, so the old one's stop
     * came last and took the app on screen for one out of sight. [turning]: a rotation, which comes straight back.
     */
    fun leftScreen(turning: Boolean = false) {
        cards = (cards - 1).coerceAtLeast(0)
        if (turning || cards > 0) return
        away = true
        awayJob?.cancel()
        awayJob = viewModelScope.launch {
            kotlinx.coroutines.delay(BackendIdle.GRACE_MS)
            while (true) {
                val why = awayHeldBy() ?: break
                android.util.Log.i("Harness", "away: pictures stay, $why is going on")
                kotlinx.coroutines.delay(AWAY_RETRY_MS)
            }
            // ⚠ On main, as every use of [bitmaps]. An id the store still has is parked there.
            for ((id, b) in bitmaps) if (id !in ops.images) strays.put(b.asAndroidBitmap(), id = id)
            notRedrawn += bitmaps.keys
            ops.images.spills = { it in notRedrawn }
            ops.images.spill = strays
            bitmaps.clear()
            // ⚠ [imageFor]'s rule for [bitmaps]: past this many, only what the canvas draws.
            if (strays.size > BITMAP_CACHE) strays.retain(shownImageIds())
            // ⭐ Only copies of files on disk. ⚠ Not while one of them is what the person will come back to.
            if (!showWorkflows && viewingResult == null && reviewing == null) trimPictureCaches()
            withContext(kotlinx.coroutines.Dispatchers.IO) {
                val still = { away && awayHeldBy() == null }
                PictureModels.releaseAll()
                ops.images.park(still)
                strays.park(still)
                ClipStore.park(still)
                AddObjects.park(still)
                // ⚠ The pixels go with their Java objects, and nothing collects those in an app that is doing nothing.
                if (still()) java.lang.Runtime.getRuntime().gc()
            }
            android.util.Log.i("Harness", "away: ${ops.images.bytes shr 20} MB of pictures left in memory")
        }
    }

    /** ⭐ In front again ([MainActivity.onStart]). */
    fun backOnScreen() {
        cards++
        away = false
        awayJob?.cancel()
        awayJob = null
    }

    /** ⚠ Read once: `/proc/meminfo` is a file, and this is asked on the main thread. */
    private val imageStoreBudget by lazy { ImageStore.budgetFor(DeviceProbe.totalRamBytes()) }

    /** ⭐ Memory pressure ([MainActivity.onTrimMemory]): the store is trimmed when nothing is running. */
    fun trimImagesForMemory() {
        if (busy || RunLock.heldBy != null || previewJob?.isActive == true) return
        trimImageStore()
    }

    /** ⭐ A canvas Run or sweep is about to start: what is only cached gives its memory to the render. */
    private fun releaseBeforeRun() {
        // ⭐ The Results pictures, unless Results is on screen.
        if (!showWorkflows && viewingResult == null) trimPictureCaches()
        trimImageStore()
    }

    // ---- workflows -------------------------------------------------------

    // ⭐⭐ Flows / Results are DESTINATIONS since 2026-10-08 (Violet Studio): "showing" means that
    // tile is selected. Every older caller that opened or closed the library still works.
    var showWorkflows: Boolean
        get() = mainView == MainView.FLOWS || mainView == MainView.RESULTS
        private set(on) {
            if (on && !showWorkflows) showView(if (lastLibraryTab == com.abrah.nightmare.ui.LibraryTab.RESULTS) MainView.RESULTS else MainView.FLOWS)
            if (!on && showWorkflows) showView(lastFlowView)
        }

    var savedWorkflows by mutableStateOf<List<SavedWorkflow>>(emptyList())
        private set

    var workflowError by mutableStateOf<String?>(null)
        private set

    /** ⭐ The ✕ on the Flows error. */
    fun dismissWorkflowError() { workflowError = null }

    /** ⭐ Open the library straight onto Results, from the canvas. */
    fun setResultsVisible(on: Boolean) {
        showWorkflows = on
        workflowError = null
        if (on) {
            libraryTab = com.abrah.nightmare.ui.LibraryTab.RESULTS
            afterNextFrame { refreshResults() }
        }
    }

    fun setWorkflowsVisible(on: Boolean) {
        showWorkflows = on
        workflowError = null
        if (on) {
            libraryTab = com.abrah.nightmare.ui.LibraryTab.FLOWS
            afterNextFrame { refreshWorkflows() }
        }
    }

    // ---- device ----------------------------------------------------------

    var showDeviceInfo by mutableStateOf(false)
        private set

    /**
     * What the device sheet draws. ⚠ Read through [DeviceProbe.caps] every time
     * rather than snapshotted: it changes the first time a measurement lands,
     * and a copy taken at start-up would show the guess forever.
     */
    val deviceCaps: DeviceProbe.Caps get() = DeviceProbe.caps()

    /**
     * ⭐ Measured on demand, then cached for the process.
     *
     * ⚠ Not at app start: the probe needs the QNN libraries unpacked, which is
     * a ~25 MB copy, and doing it before anyone has asked would put that on the
     * cold-start path of a canvas that may never render anything.
     */
    fun setDeviceInfoVisible(on: Boolean) {
        showDeviceInfo = on
        if (on && DeviceProbe.measured == null) measureChip()
    }

    private val CHIP_CHECK_ID = "\u0000chip"

    /** ⭐ The download [measureChip] needs, for its banner on Models and on the Device page. Null when none runs. */
    val chipCheck: ModelInstaller.Progress? get() = if (installing == CHIP_CHECK_ID) installProgress else null

    /** ⚠ Another download was running when the chip was to be measured: its end asks again. */
    private var measureWaits = false

    /**
     * ⭐ Measures the NPU and reads the model list again: which build each row offers, and whether it offers one at all, hang on it.
     *
     * ⚠⚠ The measuring runs on the NPU runtime, 36 MB, or 204 MB on a chip no table knows. Where it is not here yet it comes down as
     * a DOWNLOAD, with its bar and Cancel: it came without a word. Cancelled or failed, the chip stays as it was read, and the next
     * opening asks again.
     */
    private fun measureChip() {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val need = withContext(kotlinx.coroutines.Dispatchers.IO) { if (DeviceProbe.canMeasure(ctx)) BackendProcess.runtimeMissing(ctx) else -1L }
            if (need < 0L) return@launch
            if (need > 0L) {
                if (installing == CHIP_CHECK_ID) return@launch
                if (installing != null) { measureWaits = true; return@launch }
                cancelInstall = false
                installProgress = ModelInstaller.Progress("starting", 0, need)
                installing = CHIP_CHECK_ID
                val here = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        BackendProcess.prepareRuntime(ctx, { cancelInstall }) { p ->
                            viewModelScope.launch { if (installing == CHIP_CHECK_ID) tickProgress(p) }
                        }
                    }.onFailure { android.util.Log.w("Harness", "the chip's check could not fetch the NPU runtime", it) }.isSuccess
                }
                // ⚠ Before the download is let go: that starts the queue, and a queued model's build is chosen by the chip.
                if (here) DeviceProbe.measure(ctx)
                DownloadNotice.clear(ctx)
                installing = null
                installProgress = null
                // ⚠ Also after a cancel: it takes the crash mark away ([CrashReport]).
                refreshModels()
                if (!here) return@launch
            } else {
                DeviceProbe.measure(ctx)
                refreshModels()
            }
            // ⭐ …and the runtime is here now: Neodragon's own question too.
            if (videoProbeWaits) probeVideoSupport()
        }
    }

    /**
     * ⚠ ONE library screen with two tabs, so both flags close together.
     * Leaving the other set would reopen the library the next time the canvas
     * asked for either — the state that used to be two independent screens is
     * now two views of one.
     */
    fun closeLibrary() {
        showModels = false
        showWorkflows = false
    }

    val libraryOpen: Boolean get() = showModels || showWorkflows

    /** ⭐ Models, Flows, Results, Settings or the LoRA browser hides the canvas ([com.abrah.nightmare.ui.LocalCovered]). */
    val canvasCovered: Boolean get() = libraryOpen || !showCanvas || loraBrowser != null

    fun refreshWorkflows() { savedWorkflows = store.saved() }

    /**
     * The saved workflow the canvas came from, or null for a recipe or a graph
     * built by hand.
     *
     * ⭐ It exists so Save can offer the name the user already chose instead of
     * an empty box. Saving over your own workflow should not require you to
     * remember and retype what you called it. ⚠ Cleared by anything that makes
     * the canvas no longer that workflow -- opening a recipe, or the autosave
     * restore, which is "whatever was on screen", not a named thing.
     */
    var currentWorkflowName: String?
        get() = desk.name
        private set(v) { desk.name = v }

    /** ⭐ Why [from] cannot be called [to], or null: the store's rule, for the rename window. */
    fun renameError(from: String, to: String): String? = store.renameError(from, to)

    /**
     * Rename a saved workflow.
     *
     * ⚠ The canvas follows it when that workflow is the one open, or Save
     * would then offer the OLD name and quietly make a second copy under it.
     */
    fun renameWorkflow(from: String, to: String) {
        val why = store.rename(from, to)
        if (why != null) { workflowError = why; return }
        for (d in desks()) if (d.name == from) d.name = to.trim()
        loadDraft("saved:$from")?.let { d ->
            runCatching { drafts.save(draftName("saved:${to.trim()}"), d.workflow, nodeTypes, d.view) }
            dropDraft("saved:$from")
        }
        if (draftKey == "saved:$from") draftKey = "saved:${to.trim()}"
        workflowError = null
        say("renamed \"$from\" to \"${to.trim()}\"")
        refreshWorkflows()
    }

    /**
     * Save the canvas under [name].
     *
     * ⚠ Params, wiring, positions and node widths all go: `WorkflowIo` already
     * round-trips them, which is why this is a button and not a project.
     */
    /**
     * ⭐ Why [name] will not do, or null. ⚠ The STORE's rule, exposed rather
     * than restated: the save dialog and `saveWorkflowAs` must refuse exactly
     * the same set, or the dialog accepts a name the store then drops.
     */
    fun workflowNameError(name: String): String? = store.validName(name)
        // ⭐ …and one ANOTHER saved flow has, as Rename refuses it (the owner's call, 2026-12-24): Save replaced that flow
        // without a word. ⚠ The canvas's own name is free: saving a flow again replaces itself.
        ?: if (name.trim() == currentWorkflowName) null else store.taken(name)

    /** @param replace true when the person was asked about the flow that has [name] and said to replace it (the chat). */
    fun saveWorkflowAs(name: String, replace: Boolean = false) {
        (if (replace) store.validName(name) else workflowNameError(name))?.let { workflowError = it; return }
        try {
            store.save(name.trim(), canvas.workflow, nodeTypes, canvas.savedView)
            // ⚠ Saved means the draft has nothing left to hold: the flow's own and the one the canvas came from.
            dropDraft(draftKey)
            dropDraft("saved:${name.trim()}")
            draftKey = "saved:${name.trim()}"
            currentWorkflowName = name.trim()
            // ⚠ Saving is the other thing that makes the canvas clean.
            savedBaseline = canvas.workflow
            // ⭐ Saved, a random prompt is the person's: no other model writes its own over it.
            if (!desk.chat) PromptPacks.closed(getApplication())
            say("saved \"${name.trim()}\"")
            workflowError = null
            refreshWorkflows()
            // ⚠ Default's question, which a save in the Chat does not answer.
            if (!desk.chat) openAfterSave?.let { open -> openAfterSave = null; open() }
        } catch (e: Exception) {
            ErrorReport.record(e)
            workflowError = e.message ?: e.javaClass.simpleName
        }
    }

    /**
     * ⚠⚠ Replaces the canvas, and CLEARS the previews with it. A picture left
     * attached to a node id that the new graph also happens to use would show
     * the old workflow's output on a node that never produced it.
     */
    /**
     * ⭐⭐ **The ACTIVE FLOW.** What is on the canvas, whether it has a name,
     * and whether it has moved since that name last meant something.
     *
     * ⚠⚠ It exists because opening a flow REPLACES the canvas, and until now it
     * did so silently. Open one from Results mid-edit and the graph you were
     * working on was gone — not corrupted, just replaced, with the autosave
     * holding whatever the 150 ms debounce had caught. Reported as the question
     * "if mid flow I go to results and open a new one, how is the old one
     * handled?", and the honest answer was "badly".
     */
    data class ActiveFlow(val name: String?, val dirty: Boolean)

    /**
     * ⚠⚠ The workflow as it was when it was last SAVED or OPENED — the
     * baseline "dirty" is measured against. Null means the canvas came from
     * nowhere nameable (a recipe, the autosave restore), which is still a
     * baseline: edits after it are real edits.
     */
    private var savedBaseline: Workflow?
        get() = desk.baseline
        set(v) { desk.baseline = v }

    /** ⭐ The flow as the app itself left it: as it was opened, or as the Chat or an import last wrote it. Any other is the person's work. */
    private var untouched: Graph?
        get() = desk.untouched
        set(v) { desk.untouched = v }

    /** ⭐ [write] is not the person's edit. ⚠ A flow they had changed before it stays changed. */
    internal fun notByHand(write: () -> Unit) {
        val same = untouched == canvas.workflow.graph
        appWrites++
        try { write() } finally { appWrites-- }
        if (same) untouched = canvas.workflow.graph
    }

    /** Above 0 while the app itself writes the flow ([notByHand]). */
    private var appWrites: Int
        get() = desk.appWrites
        set(v) { desk.appWrites = v }

    /**
     * ⭐ The person changed the flow, which was [was]: "Done in 26.5 s" makes room for the seed again. ⚠ Called by every write that is theirs, those past
     * [updateCanvas] too; never for the app's own ([notByHand]), nor for a node only moved. ⚠ Asks for a Run of the canvas, not for [busy]: an upscale
     * in Results or a health check is no reason to keep "Done".
     */
    private fun changedByHand(was: Graph) {
        val runs = runLog.running || busy && runDesk === desk && (runLabel == "canvas" || runLabel == "batch")
        if (appWrites > 0 || runs || runStatus == null || was == canvas.workflow.graph) return
        closeRunStatus()
    }

    val activeFlow: ActiveFlow
        get() = ActiveFlow(
            currentWorkflowName,
            // ⚠ Structural equality on the graph, not identity. Every gesture
            // rebuilds the state object, so `!==` would report a canvas as
            // dirty for having been panned.
            savedBaseline?.graph != canvas.workflow.graph,
        )

    /**
     * ⭐⭐ Open [what], keeping unsaved work as a draft, unless the canvas is mid-render.
     *
     * ⚠⚠ **Mid-render is a REFUSAL, not a prompt.** A run holds node results
     * keyed to the graph that started it; swapping the graph underneath leaves
     * a render writing previews onto node ids that now mean something else, and
     * the picture lands on the wrong node. There is no answer to a dialog that
     * makes that safe, so it is not offered as a choice.
     */
    private fun guardedOpen(label: String, open: () -> Unit) {
        if (refuseWhileRendering(label)) return
        // ⭐ No question any more (testers, Saved #7281-7284: "unnecessary", one tap more to open a model): unsaved
        // work is kept as that flow's DRAFT and comes back when the flow is opened again, Local Dream's way.
        // ⭐ …and a flow that was run, or whose nodes were moved, keeps its random prompt ([openRecipeNow]).
        if (activeFlow.dirty || ranOrMoved()) {
            if (keepsDraft(draftKey, Prefs.keepFlowEdits)) keepDraft()
            // ⭐ A flow opened from Results or made by Chat has no draft: changed by the person, it is kept as a flow of its own.
            // ⚠ Not known (the app was started again): nobody can say whether it was changed.
            else if (draftKey == null && untouched != null && untouched != canvas.workflow.graph && Prefs.keepFlowEdits) keepAsFlow("flow")
        }
        open()
    }

    /**
     * ⭐⭐ **Per-flow autosave** (the user's call, 2026-10-29). Each flow on the canvas has a key: a saved flow's
     * name, or a recipe plus the checkpoint it was opened on (a recipe's knobs are that model's, so Text to image on
     * SDXL and on Z-Image are two drafts). Leaving a flow with edits writes its draft; opening it reads it back. A
     * canvas from a result or a hand-built graph has no key and no draft: changed, it becomes a saved flow ([guardedOpen]). An import is
     * saved as it comes in, so it has a saved flow's key.
     * ⚠ Persisted, so the canvas restored at a cold start still knows which flow it is.
     * ⚠ The Chat's flow has none: it is left by no list, and keeps its own file.
     */
    private var draftKey: String?
        get() = if (desk.chat) null else swapPrefs.getString(DRAFT_KEY_PREF, null)
        set(v) { if (!desk.chat) swapPrefs.edit().putString(DRAFT_KEY_PREF, v).apply() }

    private val drafts by lazy {
        WorkflowStore(java.io.File(getApplication<Application>().filesDir, "drafts"))
    }

    /** ⚠ A file name from any key: model ids carry `:` and `/`; the hash keeps two cleaned keys apart. */

    private fun draftName(key: String) =
        key.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80) + "_" + Integer.toHexString(key.hashCode())

    /** ⚠ On the caller's thread, once per switch (a few KB): reopening the SAME flow reads it straight back. */
    private fun keepDraft() {
        val key = draftKey ?: return
        // ⚠ Saved #8046: never a draft of another flow under this flow's key ([draftFits]).
        val recipe = draftRecipeId(key)?.let { id -> com.abrah.nightmare.canvas.RECIPES.firstOrNull { it.id == id } }
        if (recipe != null && !runCatching { draftFits(draftBuild(recipe, key).graph, canvas.workflow.graph) }.getOrDefault(true)) {
            android.util.Log.w("Harness", "draft: the canvas is not a ${recipe.id} flow; not kept under $key")
            keepAsFlow(recipe.id)
            draftKey = null
            return
        }
        PromptPacks.keepStart(getApplication(), key)
        runCatching { drafts.save(draftName(key), canvas.workflow, nodeTypes, canvas.savedView) }
            .onFailure { say("could not keep this flow's edits. ${it.message}", bad = true) }
    }

    /** ⭐ Edits that no draft can hold are kept as a saved flow, named after [base], and said: they were dropped with a line in the log only. */
    private fun keepAsFlow(base: String) {
        if (canvas.workflow.graph.nodes.isEmpty()) return
        val name = suggestedFlowName(base)
        runCatching { store.save(name, canvas.workflow, nodeTypes, canvas.savedView) }
            .onSuccess { refreshWorkflows(); say("kept as \"$name\""); toast(text(R.string.flow_kept_as, name)) }
            .onFailure { say("could not keep this flow's edits. ${it.message}", bad = true) }
    }

    private fun loadDraft(key: String): com.abrah.nightmare.canvas.LoadedWorkflow? =
        runCatching { drafts.load(draftName(key)) }.getOrNull()

    private fun dropDraft(key: String?) {
        if (key != null) runCatching { drafts.delete(draftName(key)) }
    }

    /** ⭐ The ONE "still rendering" refusal every path that replaces or retargets the canvas calls. */
    private fun refuseWhileRendering(label: String): Boolean {
        if (!renderingNow) return false
        say("\"$label\" not opened. This flow is still rendering", bad = true)
        workflowError = text(R.string.flow_busy_rendering)
        return true
    }

    /** ⭐ Bumped to raise the canvas's save dialog from the view model. */
    var saveAsk by mutableStateOf(0)
        private set

    private var openAfterSave: (() -> Unit)? = null

    fun cancelOpenAfterSave() { openAfterSave = null }

    /**
     * ⭐ What opening a saved flow CHANGED in it — a deleted node type rebuilt
     * away ([com.abrah.nightmare.canvas.LoadedWorkflow.notes]) — logged and
     * toasted, never silent.
     */
    private fun sayNotes(loaded: com.abrah.nightmare.canvas.LoadedWorkflow) {
        loaded.notes.forEach { say(it); toast(it) }
        com.abrah.nightmare.canvas.removedModel(loaded.workflow.graph.nodes)?.let { say("this flow uses $it, which is gone"); toast(text(R.string.flow_model_removed, it)) }
    }

    // ---- send a picture into a flow -------------------------------------

    /**
     * ⭐⭐ Where a picture can be SENT (asked for 2026-09-17): an image input of
     * the flow on the canvas, a built-in flow that takes a picture, or a saved
     * flow that does. ⚠ The picture is already COPIED to [file] — a result can
     * be deleted and a canvas render evicted, and the flow it lands in must keep
     * reading it.
     */
    data class SendChoices(
        val file: java.io.File,
        /** Every `core.image` node of the canvas flow, by id — the user picks one. */
        val current: List<String>,
        val recipes: List<com.abrah.nightmare.canvas.Recipe>,
        val saved: List<String>,
        /** ⭐ The other pictures of a multi-picture share (GitHub #107), placed after [file] ([CanvasState.placePictures]). */
        val more: List<java.io.File> = emptyList(),
        /** ⭐ The kept result the picture came from (GitHub #119): a built-in flow it opens takes its prompt and LoRAs. */
        val fromResult: String? = null,
        /** ⭐ The Chat is offered too: not where Settings hides it. ⚠ It holds one picture, so with [more] its row says so and takes none. */
        val chat: Boolean = false,
    ) {
        val all: List<String> get() = (listOf(file) + more).map { it.absolutePath }

        /** ⭐ Deletes the copies nothing took (a Cancel, another share over this one); [kept] are the next one's. */
        fun discard(kept: List<String> = emptyList()) = all.filter { it !in kept }.forEach { java.io.File(it).delete() }
    }

    var pendingSend by mutableStateOf<SendChoices?>(null)
        private set

    /** ⭐ Send to, cancelled: the copies made for it go too ([SendChoices.discard]). No flow names them yet. */
    fun cancelSend() {
        pendingSend?.discard()
        pendingSend = null
    }

    /** ⭐ From the canvas: a picture in the image store. */
    fun offerSendImage(imageId: String) =
        offerSend { f -> ops.images.get(imageId)?.let { bmp ->
            f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        } != null }

    /** ⭐ From Results: the kept PNG. */
    fun offerSendResult(resultId: String) =
        offerSend(fromResult = resultId) { f -> results.pngFile(resultId)?.let { it.copyTo(f, overwrite = true); true } ?: false }

    /**
     * ⭐⭐ Pictures shared INTO the app from another (the phone's gallery's Share, GitHub #107: "send a image from the
     * gallery to the last opened workflow"). Copied in first, because a share's read grant ends with the activity;
     * then the same Send to dialog as Results', whose first answer is the flow on the canvas, the last one opened.
     * ⚠ Untrusted input from any app: each must decode as a picture, and none over [SHARE_MAX_BYTES] is copied.
     */
    fun receiveShared(uris: List<android.net.Uri>) {
        if (uris.isEmpty()) return
        val ctx = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val dir = java.io.File(ctx.filesDir, "sent").apply { mkdirs() }
            val files = uris.take(SHARE_MAX_PICTURES).mapIndexedNotNull { i, uri ->
                val f = java.io.File(dir, "shared_${System.currentTimeMillis()}_$i.img")
                // ⚠ Too big, a read that fails, not a picture: whatever it is, nothing of it stays ([copyShared]).
                val picture = runCatching {
                    val copied = ctx.contentResolver.openInputStream(uri)?.use { copyShared(it, f, SHARE_MAX_BYTES) } ?: false
                    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    if (copied) android.graphics.BitmapFactory.decodeFile(f.absolutePath, o)
                    copied && o.outWidth > 0
                }.onFailure(ErrorReport::record).getOrDefault(false)
                if (!picture) f.delete()
                f.takeIf { picture }
            }
            if (files.isEmpty()) {
                withContext(kotlinx.coroutines.Dispatchers.Main) { failed("send", text(R.string.run_picture_unreadable)) }
                return@launch
            }
            offerFiles(files.first(), files.drop(1))
        }.heldAway()
    }

    private fun offerSend(fromResult: String? = null, write: (java.io.File) -> Boolean) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val dir = java.io.File(getApplication<Application>().filesDir, "sent").apply { mkdirs() }
            val file = java.io.File(dir, "sent_${System.currentTimeMillis()}.png")
            if (!runCatching { write(file) }.onFailure(ErrorReport::record).getOrDefault(false)) {
                withContext(kotlinx.coroutines.Dispatchers.Main) { failed("send", text(R.string.run_picture_unreadable)) }
                return@launch
            }
            offerFiles(file, emptyList(), fromResult)
        }.heldAway()
    }

    /** ⭐ A copy of [from] for a node to name, under a name the sweep knows ([com.abrah.nightmare.PickedFiles.sweep]). Null, and no part left, when it could not be made. ⚠ On IO. */
    private fun sentCopy(from: java.io.File): java.io.File? {
        val dir = java.io.File(getApplication<Application>().filesDir, com.abrah.nightmare.PickedFiles.SENT).apply { mkdirs() }
        val to = java.io.File(dir, "sent_${java.util.UUID.randomUUID().toString().replace('-', '_')}.png")
        return runCatching { from.copyTo(to) }.onFailure { to.delete() }.getOrNull()
    }

    /** ⚠ On IO: lists the flows that take a picture, then raises the Send to dialog. */
    /**
     * ⭐ The starter flows "Send to a flow" offers: those that take a picture AND run on this chip. ⚠ Audit A14-3: the
     * chip rule ([com.abrah.nightmare.canvas.Recipe.runsOnDevice]) was missing from this one list, so an 8 Gen 2
     * was offered Edit with FLUX.2 and the picture to video flows, and they opened.
     */
    internal fun sendRecipes(caps: DeviceProbe.Caps): List<com.abrah.nightmare.canvas.Recipe> =
        com.abrah.nightmare.canvas.RECIPES
            .filter { !com.abrah.nightmare.npu.VideoGate.hidden || it.id !in com.abrah.nightmare.npu.VideoGate.VIDEO_RECIPES }
            .filter { it.runsOnDevice(caps) }
            .filter { r -> runCatching { r.build().graph.nodes.any { it.type == "core.image" } }.getOrDefault(false) }

    private suspend fun offerFiles(file: java.io.File, more: List<java.io.File>, fromResult: String? = null) {
        run {
            fun takesPicture(g: Graph) = g.nodes.any { it.type == "core.image" }
            val recipes = sendRecipes(DeviceProbe.caps())
            val saved = store.saved().map { it.name }
                .filter { n -> runCatching { store.load(n)?.workflow?.graph?.let(::takesPicture) }.getOrNull() == true }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                val next = SendChoices(
                    file = file,
                    // ⚠ By name: a picture sent from the Chat comes here on the Chat's flow.
                    current = openDesk.canvas.workflow.graph.nodes.filter { it.type == "core.image" }.map { it.id },
                    recipes = recipes,
                    saved = saved,
                    more = more,
                    fromResult = fromResult,
                    chat = !hideChat,
                )
                // ⚠ A share over one still asked about: the first one's copies were nobody's.
                pendingSend?.discard(kept = next.all)
                pendingSend = next
            }
        }
    }

    /**
     * ⭐ Put the sent picture on [nodeId] of the canvas flow. ⚠ Through
     * `setParam("uri")`, the same door the gallery picker uses — so the framing
     * resets and a sampler it feeds fits itself and opens its crop
     * ([markNewPictures]), exactly as if the photo had been picked.
     */
    fun sendToCurrent(nodeId: String) {
        val s = pendingSend ?: return
        pendingSend = null
        closeResult()
        showCanvasSentTo()
        // ⭐ GitHub #107: the rest of a multi-picture share go to its references or new image nodes.
        editCanvas { it.placePictures(nodeId, s.all, typesFor(it.workflow.graph)) }
        say("sent ${s.all.size} picture(s) to $nodeId")
    }

    /**
     * ⚠ Asked BEFORE [pendingSend] is emptied: refused after it, the window closed and the picture was gone, and the reason
     * stood in the Flows list alone. Refused here, the window stays with its picture, and the reason is a toast over it.
     */
    private fun sendRefused(label: String): Boolean {
        if (!refuseWhileRendering(label)) return false
        toast(text(R.string.flow_busy_rendering))
        return true
    }

    /** ⭐ The picture goes with the next message to the Chat (Abraham, 2027-01-01). ⚠ Also while something draws: nothing opens. */
    fun sendToChat() {
        val s = pendingSend?.takeIf { it.chat && it.more.isEmpty() } ?: return
        pendingSend = null
        closeResult()
        agent.attach(s.file.absolutePath, ours = true)
        showView(MainView.AGENT)
        bringCanvasForward()
    }

    /** ⭐ The open flow changed by the person's own hand: where the Chat was in front, Default shows it. */
    private fun leaveChatView() {
        if (lastFlowView == MainView.AGENT) lastFlowView = MainView.NODES
        if (mainView == MainView.AGENT) showView(MainView.NODES)
    }

    private fun showCanvasSentTo() {
        leaveChatView()
        bringCanvasForward()
    }

    /** ⭐ The canvas in front of whatever was open: a share can arrive over Settings or the LoRA browser, left open behind it. */
    private fun bringCanvasForward() {
        loraBrowser = null
        closeLibrary()
        showCanvas = true
    }

    /** ⭐ Open a built-in flow with the picture on its first image input. */
    fun sendToRecipe(r: com.abrah.nightmare.canvas.Recipe) {
        val s = pendingSend ?: return
        if (sendRefused(r.label)) return
        pendingSend = null
        guardedOpen(r.label) {
            closeResult()
            openRecipeNow(r)
            showCanvasSentTo()
            placeSent(s.all)
            s.fromResult?.let(::carryFromResult)
        }
    }

    /**
     * ⭐⭐ GitHub #119 ("the used LoRAs and the prompts should carry over to the image to image flow instead of users
     * having to copy and paste them from the gallery"): a kept picture sent into a BUILT-IN flow brings the prompt and
     * negative of the sampler that made it, and its LoRAs. ⚠ The LoRAs only onto a model of the same family: a SDXL
     * LoRA on a Klein does nothing but fail, and the flow opens with the selected model, not the picture's. ⚠ Not into a
     * saved flow or the open one: their prompts are the user's own.
     */
    private fun carryFromResult(resultId: String) {
        val g = results.flow(resultId)?.workflow?.graph ?: return
        val src = ((topoSort(g) as? Order.Ok)?.nodes ?: g.nodes).lastOrNull { isSampler(it.type) } ?: return
        val pp = src.inputs["prompt"]?.node?.let { g.byId[it] }?.takeIf { it.type == "core.prompt" }?.params.orEmpty()
        val loras = src.params[SdSampler.LORAS].orEmpty().trim()
        val srcFamily = ModelCatalog.byId(src.params["model"].orEmpty())?.family
        val carried = mutableListOf<String>()
        editCanvas { st ->
            var s = st
            val cg = s.workflow.graph
            val types = typesFor(cg)
            // ⚠ The sampler the sent picture feeds: the one whose image port is wired, else the first.
            val samplers = cg.nodes.filter { isSampler(it.type) }
            val dst = samplers.firstOrNull { it.inputs["image"] != null } ?: samplers.firstOrNull() ?: return@editCanvas s
            val promptId = dst.inputs["prompt"]?.node?.takeIf { cg.byId[it]?.type == "core.prompt" }
                ?: cg.nodes.firstOrNull { it.type == "core.prompt" }?.id
            if (promptId != null) {
                pp["prompt"]?.takeIf { it.isNotBlank() }?.let { s = s.setParam(promptId, "prompt", it); carried += "prompt" }
                pp["negative"]?.takeIf { it.isNotBlank() && !NegativePrompt.neverReads(src) }?.let { s = s.setParam(promptId, "negative", it); carried += "negative" }
            }
            if (loras.isNotEmpty() && types[dst.type]?.widgets?.any { it.name == SdSampler.LORAS } == true) {
                val dstFamily = ModelCatalog.byId(dst.params["model"].orEmpty())?.family
                if (srcFamily != null && srcFamily == dstFamily) {
                    s = s.setParam(dst.id, SdSampler.LORAS, loras)
                    carried += "LoRAs"
                } else {
                    say("the picture's LoRAs were made for ${srcFamily?.label ?: "another model"}; not carried")
                }
            }
            s
        }
        if (carried.isNotEmpty()) say("from the picture: " + carried.joinToString())
    }

    /** ⭐ Open a saved flow with the picture on its first image input. */
    fun sendToSaved(name: String) {
        val s = pendingSend ?: return
        if (sendRefused(name)) return
        pendingSend = null
        val loaded = store.load(name) ?: run { workflowError = "\"$name\" is gone"; return }
        guardedOpen(name) {
            closeResult()
            openWorkflow(loaded.workflow, loaded.view)
            // ⚠ GitHub #114, here too ([openSaved] sets it): without the key a cold start brought this canvas back as
            // "unsaved flow", and Save then offered a new name for a flow that has one.
            draftKey = "saved:$name"
            currentWorkflowName = name
            sayNotes(loaded)
            showCanvasSentTo()
            placeSent(s.all)
        }
    }

    private fun placeSent(paths: List<String>) {
        val target = canvas.workflow.graph.nodes.firstOrNull { it.type == "core.image" } ?: return
        editCanvas { it.placePictures(target.id, paths, typesFor(it.workflow.graph)) }
        say("sent ${paths.size} picture(s) to ${target.id}")
    }

    // ---- what the device is carrying -------------------------------------

    /**
     * ⭐⭐ What the canvas shows about LOAD, and it is two measured facts
     * rather than a score.
     *
     * ⚠⚠ **No synthesised gauge.** A single "load" bar needs a denominator,
     * and there is no honest one: the budget depends on the checkpoint, the
     * resolution, whether `--lowram` is staging the UNet, and what else the
     * phone is doing. A bar built on a guessed maximum would be exactly the
     * kind of authoritative-looking wrong number this project has already lost
     * days to. ⇒ Free RAM, measured; and what the backend is holding, named.
     */
    /** ⭐ [CanvasLoad.batteryTempC]: the sticky battery broadcast, tenths of a degree. ⚠ No receiver is kept. */
    private fun batteryTempC(): Float? = runCatching {
        getApplication<Application>().registerReceiver(
            null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED),
        )?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?.takeIf { it != Int.MIN_VALUE && it > 0 }?.let { it / 10f }
    }.getOrNull()

    data class CanvasLoad(
        val ramFreeBytes: Long,
        val ramTotalBytes: Long,
        /** The checkpoint the RUNNING backend was launched with, or null. */
        val resident: String?,
        val residentBytes: Long,
        /**
         * ⭐⭐ How many context binaries the IN-PROCESS runner is holding.
         *
         * ⚠ A second, independent route to the NPU — see
         * [com.abrah.nightmare.npu.QnnRunner.Resident] for why [resident] alone
         * could never describe a video render.
         */
        val npuGraphs: Int = 0,
        /**
         * ⭐⭐ Whether the graph ON THE CANVAS names a checkpoint at all.
         *
         * ⚠⚠ False for a video flow, and for an upscale-only one. Without
         * this the bar named whichever SD checkpoint happened to be selected
         * and marked it `(idle)` — which is true of that checkpoint and
         * describes nothing the open flow will do. Reported from the phone,
         * 2026-09-13: *"in t2v flow top bar says qteamix (idle)"*.
         *
         * ⚠ The same test the RUN path already makes before launching a
         * backend with no model ([contextKeyModels]); it was simply never
         * asked by the readout.
         */
        val graphNeedsCheckpoint: Boolean = true,
        /** ⚠ A checkpoint-free graph that reaches the NPU in-process. */
        val graphIsVideo: Boolean = false,
        /**
         * ⭐⭐⭐ **The checkpoint(s) the OPEN GRAPH names**, in node order.
         *
         * ⚠⚠ The readout used [SelectedModel] when nothing was resident — the
         * global picker, which is not what the flow will load once a node can
         * carry its own checkpoint. Change a sampler's model and the top bar
         * kept naming the old one. Reported from the phone, 2026-09-15:
         * *"the 'holding' at top bar of canvas isnt updated for model
         * changes"*. ⚠ The rule was already written two branches away — *name
         * what the OPEN FLOW would use, not what the picker happens to be set
         * to* — and applied only to the video case.
         *
         * ⚠ A LIST because a graph may name two since 2026-09-15; the readout
         * says "+1" rather than pretending there is one.
         */
        val graphModels: List<String> = emptyList(),
        /**
         * ⭐⭐ Whether a run is in flight.
         *
         * ⚠⚠ Without it the line said **"(idle)" during a render**: the poll
         * is every 2 s and a backend launch takes 2.3-5 s, so the whole launch
         * window — and any gap before `launchedKey` is set — was described as
         * idle while the user watched the run bar count. Reported the same day
         * as *"sometimes even says idle on runs"*. "Idle" is a claim about the
         * machine, and this is the one fact that contradicts it.
         */
        val running: Boolean = false,
        /**
         * ⭐ The battery's temperature, °C (Telegram #6287: a tester ran a separate app for it, which
         * used RAM). The battery's because every app can read it, from a sticky broadcast with no
         * permission; a CPU sensor is not readable on every phone. Null when the phone does not say.
         */
        val batteryTempC: Float? = null,
        /** ⭐ The chip's CPU, GPU and NPU temperatures, when Settings asks for them and the phone gives them ([ChipTemps]). */
        val chipTemps: ChipTemps.Temps? = null,
    )

    /**
     * ⚠⚠ Memoised on the set of node TYPES, because [refreshLoad] runs every
     * two seconds and resolving node types can build the QuickJS runtime for a
     * graph that names a pack. The answer cannot change without a type
     * appearing or disappearing.
     */
    private var keyNeedCacheFor: Set<String>? = null
    private var keyNeedCached: Pair<Boolean, Boolean> = true to false

    var load by mutableStateOf<CanvasLoad?>(null)
        private set

    /** @return (needs a checkpoint, is a video graph). ⚠ Memoised — see above. */
    private fun graphCheckpointNeed(): Pair<Boolean, Boolean> {
        val graph = canvas.workflow.graph
        val types = graph.nodes.mapTo(mutableSetOf()) { it.type }
        if (types == keyNeedCacheFor) return keyNeedCached
        val answer = runCatching {
            val needs = contextKeyModels(graph, typesFor(graph)).isNotEmpty()
            // ⚠ By DOMAIN, not by a list of type names: `<domain>.<name>` is
            // the contract a plugin depends on (`ARCHITECTURE.md` §5.3), so a
            // contributor's own `nd.*` node is covered without an entry here.
            val video = graph.nodes.any { it.type.startsWith("nd.") }
            needs to video
        }.getOrDefault(true to false)
        keyNeedCacheFor = types
        keyNeedCached = answer
        return answer
    }

    /**
     * ⚠ Cheap: one `ActivityManager` call and a `File.length()`. It is polled
     * a few times a minute while the canvas is up, because the number worth
     * seeing is the one DURING a render.
     */
    /**
     * ⭐⭐ [ModelSpec.loadedBytes] once per model, OFF the main thread.
     *
     * ⚠⚠ It walks the model's whole directory — on shared storage, with the
     * Swap LoRA packs and the prompt cache inside it — and [refreshLoad] asked
     * every 2 s on the main thread: 21.7% of it after an SDXL render, measured
     * with simpleperf on 2026-10-05 (the lag swiping between nodes). A
     * checkpoint's resident size does not change while it is loaded.
     */
    private fun residentBytesOf(spec: ModelSpec): Long {
        residentSizes[spec.id]?.let { return it }
        if (residentSizing.add(spec.id)) {
            val ctx = getApplication<Application>()
            viewModelScope.launch {
                val n = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { spec.loadedBytes(ctx) }.getOrDefault(0L)
                }
                residentSizes[spec.id] = n
                residentSizing.remove(spec.id)
                refreshLoad()
            }
        }
        return 0L
    }

    private val residentSizes = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val residentSizing = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** ⚠ Of the open flow, whoever asks. */
    fun refreshLoad(): Unit = on(openDesk) {
        val ctx = getApplication<Application>()
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        // ⚠ Only when the backend is actually UP. A checkpoint sitting on disk
        // is not "resident", and saying so would make the readout describe the
        // catalogue rather than the machine.
        //
        // ⚠⚠ **Read off the LAUNCH KEY, not off [SelectedModel].** The selection
        // is what the next graph would use; the launch key is what this process
        // actually has in memory, and they differ constantly — an upscale-only
        // graph holds no checkpoint at all, yet the readout named the t2i model
        // that merely happened to be selected. Reported from the phone
        // 2026-09-11. A process launched in `--upscaler_mode` has no model, so
        // `launchedKey` is null and the line correctly says nothing is held.
        val spec = BackendProcess.launchedKey?.model?.let { ModelCatalog.byId(it) }
        val needs = graphCheckpointNeed()
        // ⚠ Distinct labels in NODE order, so a two-checkpoint graph names the
        // one that runs first. ⚠ Falls back to the selected model for a graph
        // with no sampler at all, which is what the readout said before.
        val named = runCatching {
            contextKeyModels(canvas.workflow.graph, typesFor(canvas.workflow.graph))
                .mapNotNull { ModelCatalog.byId(it)?.label ?: it.takeIf { s -> s.isNotBlank() } }
                .distinct()
        }.getOrDefault(emptyList())
        load = CanvasLoad(
            ramFreeBytes = mi.availMem,
            ramTotalBytes = mi.totalMem,
            resident = spec?.label,
            // ⚠ The SAME function the residency gate uses, or the bar would
            // state a size the release decision disagrees with.
            residentBytes = spec?.let { residentBytesOf(it) } ?: 0L,
            // ⭐⭐ The OTHER route to the NPU. ⚠ Cheap in the same way the rest
            // of this is: a map size behind a lock, no file and no IPC.
            npuGraphs = com.abrah.nightmare.npu.QnnRunner.Resident.count(),
            graphNeedsCheckpoint = needs.first,
            graphIsVideo = needs.second,
            graphModels = named.ifEmpty { listOf(SelectedModel.spec.label) },
            running = busy,
            batteryTempC = batteryTempC(),
            chipTemps = if (Prefs.chipTemps) ChipTemps.read() else null,
        )
    }

    fun openWorkflow(saved: Workflow, view: com.abrah.nightmare.canvas.SavedView? = null) {
        // ⭐ A ControlNet type saved with no picture opens as off ([withoutEmptyControl]).
        val w = saved.withoutEmptyControl()
        layOut(w, view)
        leaveChatView()
        // ⚠ And the prefixes folded by hand: starter flows share their node ids.
        com.abrah.nightmare.canvas.PrefixFold.folded.clear()
        // ⚠ Not in [layOut]: the Chat makes one picture at a time, and its flow takes no tick of this one's.
        TimedRun.ticked = null
        BatchHeat.ticked = null
        dismissTimeAsks()
        // ⚠ …and a picture picked in Describe or Enhance.
        com.abrah.nightmare.canvas.PromptFlow.opened++
        failure = null
        showWorkflows = false
        PromptPacks.closed(getApplication())
        // ⚠ A result's flow has no draft; [openRecipeNow], [openSaved], an import and Send to set theirs right after.
        draftKey = null
        adoptGraphModel(w)
        laidOut(w)
        // ⚠ Cleared here and set again by [openResultFlow] AFTER this runs, so
        // opening anything else drops the result name rather than leaving the
        // run bar naming a picture the canvas no longer shows.
        openedResultName = null
    }

    /** ⭐ [w] in place of the flow on [desk], and nothing of the old one's left: what every way to open a flow does, the Chat's too. Then [laidOut]. */
    private fun layOut(w: Workflow, view: com.abrah.nightmare.canvas.SavedView?) {
        // ⚠ Derived on the way in: a workflow written before the sizes existed,
        // or by hand, must arrive correct rather than at the first edit.
        // ⚠⚠ The view the file recorded, or a FRESH one -- never the view the
        // user happened to be at. A recipe's nodes are laid out near the origin,
        // so the default viewport frames them; carrying the old offset over is
        // what opened a graph onto blank space.
        canvas = CanvasState(w).withView(view)
        // ⚠ With the previews. A signature remembered against the OLD graph's
        // node of the same id would make [refreshPreviews] decide the new one is
        // already up to date.
        previewSigs.clear()
        // ⚠ And with a fit still waiting for its photo ([markNewPictures]): it is the REPLACED flow's. Starter flows
        // share their node ids, so it landed on this flow's `generate` the moment a picture showed there: a saved flow
        // opened with its size and crop fitted to the whole photo again, and the crop window over it.
        pendingAutoFrame.clear()
        quietFrames.clear()
        blankImages.clear()
        autoMaskCheck.clear()
        // ⭐ The look he leaves is the one its item keeps.
        lookKeeper.flush()
        canvasStatus.clear()
        desk.newestSeeds.clear()
        runError = null
        clearRunLog()
        // ⚠ A recipe or a hand-built graph is not a saved workflow, so Save
        // must not offer a name that belongs to a different file. [openSaved]
        // sets it again immediately after calling this.
        currentWorkflowName = null
        // ⚠ Nor is it a starter flow: [openRecipeNow] and the chat's open name theirs right after. A result's flow, an
        // imported file and a saved flow opened by Send to kept the LAST starter flow's id here, so Swap flow marked
        // that one "current" and its row did nothing, on a canvas that was another flow.
        openedRecipeId = null
        // ⚠ The canvas is now what the user chose, and this has just written it
        // to the autosave. A restore afterwards could only put back what was
        // there before they chose.
        restored = true
        // ⚠ FIXREVIEW-2 on A08-6: and nothing is waited for. With no restore ever started, the autosave below was dropped
        // for the life of the process. An edit kept for the restored flow belongs to the flow this one replaced.
        restoreLanded = true
        editsForRestored.clear()
    }

    private fun laidOut(w: Workflow) {
        saveWorkflow()
        refreshPreviews()
        // ⚠ The freshly opened graph IS the baseline. Without this every open
        // would leave the canvas instantly "dirty" against the previous flow.
        savedBaseline = w
        untouched = w.graph
    }

    fun openSaved(name: String) {
        // ⚠ A saved flow has a name of its own — suggesting "t2i_02" for one
        // called "harbour at dusk" would offer to fork it under a name that
        // says nothing about it. ⇒ [openWorkflow] forgets the starter flow, once the open has gone through.
        try {
            val loaded = store.load(name)
            if (loaded == null) { workflowError = "\"$name\" is gone"; refreshWorkflows(); return }
            // ⚠ Named rather than silently dropped: a workflow using a pack that
            // is not installed opens with those nodes present and failing by
            // name, which is what tells the user which pack to fetch.
            val missing = loaded.requires.filter { nodeTypes.none { t -> t.key.startsWith(it.pluginId) } }
            if (missing.isNotEmpty()) {
                say("\"$name\" wants ${missing.joinToString { it.pluginId }}", bad = true)
            }
            guardedOpen(name) {
                val key = "saved:$name"
                // ⭐ Saved #8050 (the user, 2026-11-14): a saved flow opens as SAVED. Unsaved edits made to it are not
                // brought back here (a draft left by an older version is dropped); the canvas left open at a cold
                // start still comes back as it was, marked unsaved ([restoredFlowName]).
                dropDraft(key)
                openWorkflow(loaded.workflow, loaded.view)
                draftKey = key
                currentWorkflowName = name
                say("opened \"$name\"")
                sayNotes(loaded)
            }
        } catch (e: Exception) {
            ErrorReport.record(e)
            workflowError = "could not open \"$name\". ${e.message}"
        }
    }

    /**
     * ⭐⭐ Import a FLOW someone sent you — a `.json` written by Save.
     *
     * ⚠⚠ Imported under a name derived from the file, then OPENED, because the
     * two halves answer different questions: a file that lands in the library
     * and is not shown leaves the user hunting for what just happened.
     *
     * ⚠ The name is validated by the same rule Save uses, so an import cannot
     * create a file the library then refuses to show — and a clash gets a
     * suffix rather than silently overwriting someone's work.
     */
    /**
     * ⭐ GitHub #133: Text to image on the selected model, with a ComfyUI / A1111 picture's values ([PictureParams]).
     * The size only on a DiT model, on its 64 px grid; an SD checkpoint keeps the size its launch is bound to.
     */
    private fun pictureParamsFlow(r: com.abrah.nightmare.canvas.PictureParams.Read): com.abrah.nightmare.canvas.Workflow {
        val spec = SelectedModel.spec
        val grid: ((Int) -> Int)? = if (spec.isDit) { v -> ModelCatalog.ditSnap(v, ModelCatalog.ditMax(spec.family)) } else null
        return com.abrah.nightmare.canvas.PictureParams.apply(
            com.abrah.nightmare.canvas.defaultWorkflow(), r, ModelCatalog.schedulersFor(spec.family), grid,
        )
    }

    /** ⭐ What was read from a ComfyUI / A1111 picture, and the model it was made with, which may not be here. */
    private fun pictureParamsLine(r: com.abrah.nightmare.canvas.PictureParams.Read): String =
        text(
            R.string.flows_import_png_foreign, r.from,
            listOfNotNull(
                r.prompt?.let { text(R.string.import_read_prompt) },
                r.seed?.let { "seed $it" }, r.steps?.let { "$it steps" }, r.cfg?.let { "cfg ${LoraSpec.number(it)}" },
                r.loras.takeIf { it.isNotEmpty() }?.let { "LoRA: " + it.joinToString { e -> e.name } },
            ).joinToString(", "),
            r.model ?: "?",
        )

    fun importWorkflow(uri: android.net.Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val result = runCatching {
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw java.io.IOException("could not read that file")
                // ⭐ GitHub #106: a picture Nightmare saved carries its flow ([PngInfo]); its flow is what is imported.
                var foreign: com.abrah.nightmare.canvas.PictureParams.Read? = null
                val text = if (bytes.size > 8 && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte()) {
                    val chunks = PngInfo.read(bytes.inputStream())
                    chunks[PngInfo.NIGHTMARE]
                        ?.let { org.json.JSONObject(it).optString("flow").takeIf { f -> f.isNotBlank() } }
                        ?: run {
                            // ⭐ GitHub #133: a ComfyUI or A1111 picture opens as Text to image with its values.
                            foreign = com.abrah.nightmare.canvas.PictureParams.of(chunks)
                                ?: throw java.io.IOException(ctx.getString(R.string.flows_import_png_none))
                            null
                        }
                } else bytes.decodeToString()
                // ⚠ Parsed BEFORE anything is written. A malformed file must
                // fail as "this is not a workflow", not as a broken entry in
                // the library that fails again every time it is opened.
                val loaded = foreign?.let { r ->
                    com.abrah.nightmare.canvas.LoadedWorkflow(pictureParamsFlow(r), emptyList(), notes = listOf(pictureParamsLine(r)))
                }
                    // ⭐ Without the file addresses it carries (the owner, 2026-12-24): they name files of the phone it was made
                    // on, or a file inside this app that whoever wrote the flow chose. Its picture nodes open empty.
                    ?: com.abrah.nightmare.canvas.workflowFromJson(text!!).let { it.copy(workflow = it.workflow.withoutSources()) }
                val name = importName(uriDisplayName(uri), store.saved().map { it.name }.toSet()) { store.validName(it) == null }
                store.save(name, loaded.workflow, nodeTypes, loaded.view)
                name to loaded
            }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                result.fold(
                    onSuccess = { (name, loaded) ->
                        refreshWorkflows()
                        // ⭐ It is saved above, so a render only keeps it from opening. ⚠ The guard's refusal read as a failed
                        // import, and a second try left a second copy.
                        if (renderingNow) {
                            workflowError = null
                            say("imported \"$name\"")
                            toast(text(R.string.flows_imported_rendering, name))
                            return@fold
                        }
                        // ⚠ Through the guard, so importing over unsaved work
                        // asks first exactly as opening a saved flow does.
                        guardedOpen(name) {
                            openWorkflow(loaded.workflow, loaded.view)
                            // ⚠ GitHub #114: an import is saved under [name] above, so it is that saved flow, and a
                            // cold start must find it again by this key as it does one opened from the list.
                            draftKey = "saved:$name"
                            currentWorkflowName = name
                            closeLibrary()
                            say("imported \"$name\"")
                            sayNotes(loaded)
                        }
                    },
                    onFailure = {
                        if (it is com.abrah.nightmare.canvas.NotAFlowError) {
                            workflowError = text(R.string.flows_import_not_a_flow)
                            return@fold
                        }
                        ErrorReport.record(it)
                        workflowError = "could not import that file. ${it.message}"
                    },
                )
            }
        }
    }

    /** ⚠ The provider's display name, or null. Used only to suggest a name. */
    private fun uriDisplayName(uri: android.net.Uri): String? =
        runCatching {
            getApplication<Application>().contentResolver
                .query(uri, null, null, null, null)?.use { c ->
                    val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (i >= 0 && c.moveToFirst()) c.getString(i) else null
                }
        }.getOrNull()

    /**
     * ⭐ A picked LoRA or embedding that is not one is refused in one sentence before a byte is copied
     * ([ImportGuard]: over the CivitAI cap, or an SD checkpoint's header). [bytes] is the provider's SIZE.
     * Throws; the import's failure line says why.
     *
     * ⚠ No free-space check here: that sits just before the copy ([requireRoomFor]), so a pick that is not
     * copied after all is never refused for space it does not need.
     */
    private fun refuseNotAdapter(uri: android.net.Uri, displayName: String, bytes: Long) {
        val ctx = getApplication<Application>()
        val kind = {
            runCatching {
                CustomModels.sniffImport(displayName) {
                    ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("could not read that file")
                }
            }.getOrNull()
        }
        when (val r = ImportGuard.refusal(bytes, kind)) {
            is ImportGuard.Refusal.TooLarge -> throw java.io.IOException(ctx.getString(R.string.import_too_large_for_adapter, r.mb))
            // ⚠ The Models import's own sentence: it refuses the same file, so "import it in Models" would send the user to a second refusal.
            is ImportGuard.Refusal.Checkpoint -> throw java.io.IOException(ctx.getString(R.string.import_needs_converting, r.what))
            ImportGuard.Refusal.TextEncoder -> throw java.io.IOException(ctx.getString(R.string.import_is_text_encoder))
            null -> Unit
        }
    }

    /** ⭐ A copy of [bytes] (the provider's SIZE, -1 or 0 when it does not say) into [dir] refused first when it does not fit. */
    private fun requireRoomFor(dir: java.io.File, bytes: Long) {
        if (bytes > 0) ModelInstaller.requireFreeSpace(dir, bytes)
    }

    fun deleteSaved(name: String) {
        store.delete(name)
        dropDraft("saved:$name")
        if (draftKey == "saved:$name") draftKey = null
        // ⚠ Save must stop offering the name of a file that no longer exists.
        for (d in desks()) if (d.name == name) d.name = null
        refreshWorkflows()
    }

    /** What the canvas shows for the model in use, installed or not. */
    val modelLabel: String
        get() {
            // ⭐⭐ A Wan flow shows Wan (reported on 1.6.152: the label stayed on the last image model).
            // ⚠ From the OPEN GRAPH, not [SelectedModel]: [adoptGraphModel] never selects a video
            // model, since new image flows take their checkpoint from the selection. A graph that
            // also renders a picture names both, in the order they run.
            // ⭐ Generalised 2026-10-14: EVERY model the open graph names, in run order — a
            // Neodragon flow kept the last checkpoint too, and so did a sampler whose model was
            // changed on the node (GitHub #19). The selection only when the graph names none.
            val graph = canvas.workflow.graph
            val ordered = (topoSort(graph) as? Order.Ok)?.nodes ?: graph.nodes
            val ids = runCatching { contextKeyModels(Graph(ordered), typesFor(graph)) }.getOrNull().orEmpty()
            val labels = ids.mapNotNull { id -> ModelCatalog.byId(id)?.let(::labelOf) }.toMutableList()
            if (graph.nodes.any { it.type == "nd.sample" }) labels += com.abrah.nightmare.npu.NpuFiles.LABEL
            // ⭐ A Face edit or Animate portrait flow names LivePortrait, not the last checkpoint (the user, 2026-10-21).
            if (graph.nodes.any { it.type == com.abrah.nightmare.portrait.FaceEditNode.name || it.type == com.abrah.nightmare.portrait.AnimatePortraitNode.name }) {
                labels += com.abrah.nightmare.portrait.LivePortrait.LABEL
            }
            // ⭐ A Music flow names ACE-Step: it showed the last picture model, "AbsoluteReality (not installed)" (Saved #8751).
            // ⚠ The model ON the node ([modelOf], as a run's info names it), never the fixed ACE-Step label: switched to YuE2 3B,
            // the top bar still said "ACE-Step 1.5" (TG-048, a tester's screen video, 1.6.389).
            val musicTypes = typesFor(graph)
            ordered.filter { it.type == com.abrah.nightmare.music.MusicNode.name }
                .forEach { n -> labels += modelOf(n, musicTypes) ?: com.abrah.nightmare.music.MusicModel.LABEL }
            ordered.filter { it.type == com.abrah.nightmare.three.ObjectNode.name }.forEach { n -> modelOf(n, musicTypes)?.let { labels += it } }
            return labels.distinct().joinToString(" + ").ifEmpty {
                ModelCatalog.byId(SelectedModel.id)?.let(::labelOf) ?: SelectedModel.id
            }
        }

    /** ⭐ Bumped by [setRunOn]: [DitRoute]'s picks are not Compose state, and the run bar's card must follow one at once. */
    private var runOnEpoch by mutableStateOf(0)

    /**
     * ⭐ The open flow's model whose Run on the run bar shows ([com.abrah.nightmare.canvas.RunCards]): the first in run
     * order that has the choice ([DitRoute.offered]), or null.
     */
    val runOnSpec: ModelSpec?
        get() {
            runOnEpoch
            val graph = canvas.workflow.graph
            val ordered = (topoSort(graph) as? Order.Ok)?.nodes ?: graph.nodes
            return runCatching { contextKeyModels(Graph(ordered), typesFor(graph)) }.getOrNull().orEmpty()
                .firstNotNullOfOrNull { id -> ModelCatalog.byId(id)?.takeIf { DitRoute.offered(it) } }
        }

    /** ⭐ The nodes the run bar's model is on. */
    private fun modeNodes(id: String): List<com.abrah.nightmare.Node> = canvas.workflow.graph.nodes.filter { it.params["model"] == id && isSampler(it.type) }

    /** ⭐ [runOnSpec]'s modes for the run bar's window ([MossModes.states]); empty for a model with one way to run. */
    val runModes: List<MossModes.State>
        get() = runOnSpec?.let { spec ->
            if (MossModes.groupOf(spec.id) == null) return@let emptyList()
            MossModes.states(spec.id, modelRows)
        }.orEmpty()

    /** ⭐ The run bar's window: the open flow's model in the mode [id], with that mode's own steps and CFG (Abraham, 2026-12-29: set quietly, nothing asked). */
    fun setRunMode(id: String) {
        val from = runOnSpec ?: return
        val to = ModelCatalog.byId(id)?.takeIf { it !== from } ?: return
        // ⚠ 4 steps and Fast have the same numbers: the person's own stay.
        val keep = from.steps == to.steps && from.cfg == to.cfg
        if (refuseWhileRendering(MossModes.nameOf(to))) return
        val ids = modeNodes(from.id).map { it.id }.toSet()
        // ⭐ Run on is one pick for the model: the mode it goes to takes the one it had.
        if (DitRoute.choice(to.id) != DitRoute.choice(from.id)) DitRoute.set(getApplication(), to.id, DitRoute.choice(from.id))
        DitDecoder.set(getApplication(), to.id, DitDecoder.full(from.id))
        editCanvas { s ->
            s.copy(workflow = s.workflow.copy(graph = Graph(s.workflow.graph.nodes.map { n ->
                if (n.id !in ids) n else {
                    val p = n.params.toMutableMap()
                    p["model"] = to.id
                    // ⚠ Written down either way: a node without the number would take the new mode's.
                    if (keep) { p.getOrPut("steps") { from.steps.toString() }; p.getOrPut("cfg") { from.cfg.toString() } }
                    else { p["steps"] = to.steps.toString(); p["cfg"] = to.cfg.toString(); MODE_KNOBS.forEach { p.remove(BatchParams.keyFor(it)) } }
                    n.copy(params = p)
                }
            })))
        }
        // ⭐ Full starts from a negative prompt of its own: the app's text gives way to it and comes back, a person's own stays.
        if (from.starterNegative != to.starterNegative) {
            val fed = canvas.workflow.graph.nodes.filter { it.id in ids }.flatMap { it.inputs.values }.map { it.node }.toSet()
            modelPromptRetarget(canvas.workflow.graph, typesFor(canvas.workflow.graph), to).filterKeys { it in fed }.forEach { (id, text) ->
                text["negative"]?.let { neg -> editCanvas { s -> s.setParam(id, "negative", neg) } }
            }
        }
        refreshLoad()
        say("${MossModes.nameOf(to)}: ${to.label}")
        // ⭐ As the node's own picker does ([applyNodeModel]): the selection and the draft follow.
        if (!busy) { adoptGraphModel(canvas.workflow); rekeyDraft() }
        saveWorkflow()
    }

    private fun labelOf(spec: com.abrah.nightmare.ModelSpec): String {
        // ⚠⚠ From the last refresh, not the DISK: this getter is read during
        // composition, and `installed()` stats every file of the spec —
        // 3.9% of the main thread in the 2026-10-05 capture.
        // ⚠ …except before the first refresh has landed (an empty list), so
        // a cold start does not flash "(not installed)".
        // ⚠ Wan is never in [ModelCatalog.installedIds] (checkpoints only): its row says.
        val ids = ModelCatalog.installedIds
        val here = when {
            spec in ModelCatalog.video -> wanRows.firstOrNull { it.spec == spec }?.installed ?: spec.installed(getApplication())
            ids.isEmpty() -> spec.installed(getApplication())
            else -> spec.id in ids
        }
        return if (here) spec.label else "${spec.label} (not installed)"
    }

    // ---- models ----------------------------------------------------------

    var showModels: Boolean
        get() = mainView == MainView.MODELS
        private set(on) {
            if (on) showView(MainView.MODELS) else if (showModels) showView(lastFlowView)
        }

    fun setModelsVisible(on: Boolean) {
        if (on) Perf.markModelsOpened()
        showModels = on
        if (on) {
            libraryTab = com.abrah.nightmare.ui.LibraryTab.MODELS
            // ⚠⚠ AFTER the screen has drawn (the user, 2026-10-08: "a delay before it shows as
            // selected … i want it snappy"). refreshModels does a dozen disk scans on main before
            // its off-main part; on the tap's frame they held the tile and the screen back. The rows
            // from the last refresh show at once and update a moment later.
            afterNextFrame { refreshModels(offMain = true) }
            // ⭐⭐⭐ An UNKNOWN chip is measured here, not left as a guess.
            //
            // ⚠⚠ This screen is where the guess does its damage: every SDXL,
            // Anima and FLUX row reads "this device cannot run it", which is a
            // statement about the user's hardware that we do not actually
            // know. Reported by a Snapdragon 8 Gen 5 owner on 2026-09-20,
            // whose chip is not in `SOC_TO_ARCH` and so took the v68 / 2 MB
            // floor.
            //
            // ⚠ The measurement used to happen ONLY when the Device sheet was
            // opened — the one action nobody would think to take when the
            // models say they are unsupported. The cost note on
            // [setDeviceInfoVisible] still holds (it unpacks the QNN
            // libraries), which is why this is not at app start and not for a
            // chip the tables already know.
            if (DeviceProbe.needsMeasuring()) measureChip()
        }
    }

    /**
     * Which half of the library is showing.
     *
     * ⚠ Held here rather than in the composable so the tab SURVIVES a
     * configuration change and a trip to the canvas and back — a user comparing
     * a recipe against their checkpoints should not be returned to Models every
     * time they look away.
     */
    private var lastLibraryTab = com.abrah.nightmare.ui.LibraryTab.MODELS
    var libraryTab: com.abrah.nightmare.ui.LibraryTab
        get() = when (mainView) {
            MainView.MODELS -> com.abrah.nightmare.ui.LibraryTab.MODELS
            MainView.FLOWS -> com.abrah.nightmare.ui.LibraryTab.FLOWS
            MainView.RESULTS -> com.abrah.nightmare.ui.LibraryTab.RESULTS
            else -> lastLibraryTab
        }
        private set(t) {
            lastLibraryTab = t
            if (libraryOpen) {
                showView(
                    when (t) {
                        com.abrah.nightmare.ui.LibraryTab.MODELS -> MainView.MODELS
                        com.abrah.nightmare.ui.LibraryTab.FLOWS -> MainView.FLOWS
                        com.abrah.nightmare.ui.LibraryTab.RESULTS -> MainView.RESULTS
                    },
                )
            }
        }

    fun switchLibraryTab(t: com.abrah.nightmare.ui.LibraryTab) {
        libraryTab = t
        // ⚠ Each tab refreshes what it draws from DISK on the way in, for the
        // same reason [refreshModels] does: a cache here would need invalidating
        // from install, delete, save and rename alike, and the one that got
        // missed would show a model as present after it was removed.
        when (t) {
            com.abrah.nightmare.ui.LibraryTab.MODELS -> refreshModels(offMain = true)
            com.abrah.nightmare.ui.LibraryTab.FLOWS -> refreshWorkflows()
            com.abrah.nightmare.ui.LibraryTab.RESULTS -> refreshResults()
        }
    }

    /** The rows the picker draws. Recomputed from disk rather than remembered. */
    var modelRows by mutableStateOf<List<com.abrah.nightmare.ui.ModelRow>>(emptyList())
        private set

    /**
     * ⭐ Wan 2.2 video ([ModelCatalog.WAN22]) — a catalogue model, but drawn on the Video tab, never
     * among the checkpoints ([modelRows]). Built by the same [refreshModels] read.
     */
    var wanRows by mutableStateOf<List<com.abrah.nightmare.ui.ModelRow>>(emptyList())
        internal set

    private var modelErrorNow by mutableStateOf<String?>(null)

    /** ⚠ Gone here is gone in the notice elsewhere too ([failure]): a new try, one that worked, its ✕. */
    var modelError: String?
        get() = modelErrorNow
        private set(said) { modelErrorNow = said; if (said == null) worked(MODELS) }

    /** ⭐ The ✕ on the Models error. */
    fun dismissModelError() { modelError = null }

    /**
     * ⭐⭐ **How the app died last time, if it did** — null on every ordinary
     * launch, which is almost all of them ([CrashReport]).
     *
     * ⚠⚠ Read ONCE, here, rather than by the composable: `CrashReport.pending`
     * consumes the breadcrumb and records that the exit has been reported, so
     * calling it from a recomposition would show the report and then lose it.
     */
    var crashReport by mutableStateOf<CrashReport.Report?>(null)
        private set

    /** ⚠ The user has read it. [CrashReport] has already recorded that it was shown. */
    fun dismissCrashReport() { crashReport = null }

    /** ⭐ What the crash window shares, without a prompt ([CrashReport.words]). */
    fun crashWords(r: CrashReport.Report): String = CrashReport.words(getApplication(), r, privateTexts())

    /** ⭐ The crash notice's "Run carries on" line ([com.abrah.nightmare.npu.RunResume]). Read when it is drawn. */
    val resumePending: Boolean get() = com.abrah.nightmare.npu.RunResume.pending(getApplication())

    /**
     * Non-null while an install is running; the id being fetched.
     *
     * ⭐⭐ Every installer sets this, so it is where a download takes its foreground hold
     * ([BackendKeepAliveService.DOWNLOAD]): without one, leaving the app let Android cut the
     * socket mid-download (2026-10-11). One setter, not a call in each of the dozen
     * installers — the next one added is covered too.
     * ⭐ …and its hold on the CPU ([RunWakeLock]), which that service does not keep awake once the screen is off. Every
     * installer clears this in its `finally`, so both are given back however a download ends.
     */
    private var installingState by mutableStateOf<String?>(null)
    internal var installing: String?
        get() = installingState
        set(v) {
            val was = installingState
            installingState = v
            val ctx = getApplication<Application>()
            if (was == null && v != null) {
                holdDownload(ctx, v)
                RunWakeLock.begin(ctx)
            } else if (was != null && v == null) {
                // ⚠ The import is over: a later Repair of that model runs under the same name, and it is a download.
                importLatch = null
                // ⭐ The next queued model, however this one ended (done, failed, cancelled). ⚠ Begun before this one's holds
                // are given back: Android refuses a foreground start from the background ([BackendKeepAliveService.hold]),
                // so a queue left alone lost its hold between two models and could not take it again.
                if (downloadQueue.isNotEmpty()) viewModelScope.launch { startNextQueued() }
                if (installingState == null) {
                    DownloadJob.release()
                    BackendKeepAliveService.release(ctx, BackendKeepAliveService.DOWNLOAD)
                }
                RunWakeLock.end()
                // ⚠ Not beside a render: it would bring a second QNN up in this process. The next start asks then.
                if (videoProbeWaits) probeVideoSupport()
                if (measureWaits && installingState == null) {
                    measureWaits = false
                    if (showDeviceInfo || showModels && DeviceProbe.needsMeasuring()) measureChip()
                }
            }
            if (was != v) markQueue()
        }

    /**
     * ⭐ The hold for [id]: Android's transfer job for what comes over the network ([DownloadJob]), the service for the
     * rest, and for everything where the job is not used. ⚠ The new hold is asked for BEFORE the other kind is given
     * back: a queued download behind an import starts in the background.
     */
    private fun holdDownload(ctx: Application, id: String) {
        val line = text(R.string.notification_downloading)
        if (DownloadJob.used && overNetwork(id)) {
            DownloadJob.hold(ctx, line)
            BackendKeepAliveService.release(ctx, BackendKeepAliveService.DOWNLOAD)
        } else {
            BackendKeepAliveService.hold(ctx, BackendKeepAliveService.DOWNLOAD, line)
            DownloadJob.release()
        }
    }

    /** ⚠ An import and a move read the phone's own files. Mr.J's models are imports too, and come from the network. */
    private fun overNetwork(id: String): Boolean = id != MOVE_ID && (id != importLatch || id.startsWith("mrj_"))

    /**
     * ⭐⭐ Model downloads waiting for the one in flight, in tap order (a tester's ask, 2026-10-16: "after
     * queuing one model, the second downloads automatically"). A Download tap while another runs queues it;
     * a tap on a queued row takes it out. ⚠ Models only ([installModel]); the tools and LoRAs still take one
     * tap each, as they are small.
     */
    var downloadQueue by mutableStateOf<List<String>>(emptyList())
        private set

    /** ⭐ Each row's Queued / can-queue state, from [downloadQueue] and [installing]. */
    private fun markQueue() {
        val now = installingState
        fun mark(r: com.abrah.nightmare.ui.ModelRow) =
            r.copy(queued = r.spec.id in downloadQueue, queueable = now != null && now != r.spec.id)
        modelRows = modelRows.map(::mark)
        wanRows = wanRows.map(::mark)
    }

    private fun startNextQueued() {
        if (installing != null) return
        val next = downloadQueue.firstOrNull() ?: return
        downloadQueue = downloadQueue.drop(1)
        val spec = (ModelCatalog.all + ModelCatalog.video).firstOrNull { it.id == next }
        if (spec == null) {
            markQueue()
            startNextQueued()
            return
        }
        say("starting the queued download: ${spec.label}")
        installModel(spec, queued = true)
    }

    /**
     * ⭐⭐ The import in flight, for the banner that says one is happening.
     *
     * ⚠⚠ **Exposed separately because the model ROW cannot show it.** A row's
     * progress is matched as `spec.id == installing`, and during an import
     * there IS no spec: the directory is still being written and
     * [CustomModels.scan] has not seen it, so the row the progress belongs to
     * does not exist until the work is already finished. The bar was plumbed
     * end to end and rendered nowhere — reported from the phone 2026-09-11 as
     * "no idea if importing is in progress".
     *
     * ⚠ A DOWNLOAD is unaffected: its row is a catalogue entry that exists
     * before, during and after, which is exactly why this was never noticed.
     */
    val importing: String? get() = installing
        // ⚠⚠⚠ **"Not in the catalogue" is not the same as "an import".**
        // This derived an import from the ABSENCE of a catalogue entry, which
        // was true of exactly one thing when it was written. The video models
        // then started sharing [installing] as the one-download-at-a-time latch
        // under a sentinel id that is deliberately in no catalogue — so an
        // 8.6 GB DOWNLOAD lit the "Importing …" banner. Reported from the
        // phone, 2026-09-13: *"why does it say importing when i download"*.
        // ⇒ Name the thing that is not an import, rather than inferring it.
        // ⚠ …and a LoRA from the browser is a download too, for the same reason.
        // ⭐ Audit V1-4: …and inferring it failed again for every tool, upscaler and engine download, each shown as
        // "Importing pose-tool…". ⇒ An import is what an IMPORT started ([importLatch]), nothing else.
        ?.takeIf { it == importLatch }

    /** ⭐ The [installing] id of the import in flight; set by the imports only (the + button, music, Mr.J's). */
    internal var importLatch: String? = null

    /** The phase/bytes of [importing], or null. */
    val importProgress: ModelInstaller.Progress? get() = if (importing != null) installProgress else null
    @Volatile private var cancelInstall = false
    internal var installProgress by mutableStateOf<ModelInstaller.Progress?>(null)

    /**
     * ⭐⭐ The ONE place a download's progress reaches the UI: the field, plus
     * the single row that is downloading.
     *
     * ⚠⚠ **Never a `refresh*()` from here.** Those re-read the DISK — 24 specs'
     * required files, a recursive `walkTopDown` per installed model, the video
     * directory listed once per graph, `CustomModels.scan` — roughly 500 stats,
     * on the main thread. `installModel` called `refreshModels()` per progress
     * tick, so a 4.3 GB Anima download ran that ~4,300 times and the whole app
     * (and the system's input dispatch) stuttered for the length of the
     * download. Reported from the phone, 2026-09-17.
     *
     * ⚠ [com.abrah.nightmare.npu.VideoInstaller]'s caller already had this fix
     * and the other three installers did not — the rule was honoured in one
     * place of four. ⇒ All four call this now.
     */
    @androidx.annotation.VisibleForTesting
    internal fun tickProgress(p: ModelInstaller.Progress) {
        installProgress = p
        val id = installing ?: return
        when {
            id == VIDEO_INSTALL_ID -> videoRow = videoRow?.copy(progress = p)
            id == SEGMENTER_INSTALL_ID -> segmenterRow = segmenterRow?.copy(progress = p)
            id == PARSER_INSTALL_ID -> parserRow = parserRow?.copy(progress = p)
            id == POSE_INSTALL_ID -> poseRow = poseRow?.copy(progress = p)
            id == INTERP_INSTALL_ID -> interpRow = interpRow?.copy(progress = p)
            id == WHOLE_BODY_INSTALL_ID -> wholeBodyRow = wholeBodyRow?.copy(progress = p)
            id == SNAPREF_INSTALL_ID -> snapRefRow = snapRefRow?.copy(progress = p)
            id == MOSS_SNAPREF_INSTALL_ID -> mossSnapRefRow = mossSnapRefRow?.copy(progress = p)
            id == CUTOUT_INSTALL_ID -> cutoutRow = cutoutRow?.copy(progress = p)
            id == TRELLIS_INSTALL_ID -> trellisRow = trellisRow?.copy(progress = p)
            id == MUSIC_INSTALL_ID -> musicRow = musicRow?.copy(progress = p)
            id == MUSIC_XL_INSTALL_ID -> musicXlRow = musicXlRow?.copy(progress = p)
            id == MUSIC_YUE_INSTALL_ID -> musicYueRow = musicYueRow?.copy(progress = p)
            id == MUSIC_FLASH_INSTALL_ID -> musicFlashRow = musicFlashRow?.copy(progress = p)
            id == MUSIC_COVER_INSTALL_ID -> musicCoverRow = musicCoverRow?.copy(progress = p)
            // ⚠ Review round 3: a refresh here read every row's folder on the main thread, per tick of a 2 to 7 GB download.
            // ⚠ …and one repaired from its own card ([installModel]) is a models row too: that bar never moved.
            id.startsWith("mrj_") -> {
                mrjRows = mrjRows.map { if (it.entry.id == id) it.copy(progress = p) else it }
                if (modelRows.any { it.spec.id == id }) modelRows = modelRows.map { if (it.spec.id == id) it.copy(progress = p) else it }
            }
            id == DEPTH_INSTALL_ID -> depthRow = depthRow?.copy(progress = p)
            id == DETAILER_INSTALL_ID -> detailerRow = detailerRow?.copy(progress = p)
            id == LIVEPORTRAIT_INSTALL_ID -> livePortraitRow = livePortraitRow?.copy(progress = p)
            id == FILTER_INSTALL_ID -> filterRow = filterRow?.copy(progress = p)
            describeRows.keys.any { it.installId == id } ->
                describeRows = describeRows.mapValues { (m, row) -> if (m.installId == id) row.copy(progress = p) else row }
            // ⚠ Under the key the download started with ([LoraSources.Version.fetchKey]), which the install id is not.
            id.startsWith(LORA_INSTALL_PREFIX) -> loraFetch = (loraFetch?.first ?: id.removePrefix(LORA_INSTALL_PREFIX)) to p
            id.startsWith(CN_INSTALL_PREFIX) -> id.removePrefix(CN_INSTALL_PREFIX).let { t ->
                cnRows = cnRows.mapValues { (k, row) -> if (k == t) row.copy(progress = p) else row }
            }
            translateRows.keys.any { it.installId == id } ->
                translateRows = translateRows.mapValues { (src, row) -> if (src.installId == id) row.copy(progress = p) else row }
            modelRows.any { it.spec.id == id } ->
                modelRows = modelRows.map { if (it.spec.id == id) it.copy(progress = p) else it }
            wanRows.any { it.spec.id == id } -> wanRows = wanRows.map { if (it.spec.id == id) it.copy(progress = p) else it }
            upscalerRows.any { it.spec.id == id } ->
                upscalerRows = upscalerRows.map { if (it.spec.id == id) it.copy(progress = p) else it }
        }
        // ⭐⭐ …and the shade. Asked for 2026-09-15 and never wired: only the
        // FAILURE ever reached a notification (PROGRESS.md). ⚠ Its own ~1 s
        // throttle: each update is a Binder call to system_server, and this
        // tick fires every 150 ms.
        // ⭐ …and the breadcrumb, for the OTHER thing that gets reclaimed: a
        // multi-gigabyte download or import ([CrashReport]). Idempotent, so the
        // 150 ms tick costs one file write per job rather than one per tick.
        // ⚠ Never over the note of a run beside it: a crash there was blamed on the download (TG-103). That run clears its own, and the next tick writes this one.
        if (!busy) CrashReport.mark(getApplication(), "downloading ${downloadLabel(id)}")
        val now = android.os.SystemClock.uptimeMillis()
        // ⚠ Whether it waits is said at once: a wait for the system is told once ([ModelInstaller]), and inside that second
        // it was lost, so the shade read "downloading 43%" for hours. ⚠ Not every phase: unpacking names each file.
        val waits = p.phase == ModelInstaller.RECONNECTING
        if (now - lastNoticeAt >= NOTICE_TICK_MS || waits != noticeWaits) {
            lastNoticeAt = now
            noticeWaits = waits
            DownloadNotice.progress(
                getApplication(), downloadLabel(id), p.phase,
                p.fraction.takeIf { p.total > 0 },
            )
        }
        // ⚠ The hold on the CPU ends by itself after an hour ([RunWakeLock]), and several GB on a slow link take longer.
        if (now - lastAwakeAt >= AWAKE_TICK_MS) {
            lastAwakeAt = now
            RunWakeLock.renew()
        }
    }

    /**
     * ⭐⭐⭐ **What this run is about to load, for the crash report to quote.**
     *
     * ⚠⚠⚠ Asked for 2026-09-21, after a Z-Image render at 2048² was killed
     * and the dialog could only say *"it happened while rendering"*. For a
     * memory kill that is the ONLY useful thing there is to say: Android writes
     * no tombstone for an lmkd kill (`trace=null`, `description=null`, measured
     * on this phone), so there is no log to show and never will be. What there
     * is, is the checkpoint and the size — and the size is the knob
     * (`docs/MODELS.md` §9).
     *
     * ⚠⚠ The node's OWN `width`/`height`, never [contextKeyResolutions]. A DiT
     * sampler's size is not part of its context key — the key pins the model's
     * native 1024² — so asking the key would have reported 1024x1024 for the
     * 2048² render that actually died, which is worse than saying nothing.
     *
     * ⚠ Every step is wrapped: a breadcrumb is a diagnostic and must never be
     * the reason a run fails to start.
     */
    private fun renderingBreadcrumb(): String = runCatching {
        val samplers = canvas.workflow.graph.nodes.filter { it.type in SAMPLER_TYPES }
        val what = samplers.mapNotNull { n ->
            val model = n.params["model"]?.takeIf { it.isNotBlank() }
                ?.let { ModelCatalog.byId(it)?.label ?: it }
            val w = n.params["width"]?.toIntOrNull()
            val h = n.params["height"]?.toIntOrNull()
            when {
                model != null && w != null && h != null -> "$model at ${w}x$h"
                model != null -> model
                else -> null
            }
        }.distinct()
        when {
            what.isEmpty() -> "rendering"
            // ⚠ A multi-checkpoint graph names them all: the executor schedules
            // both, and which one was resident when it died is the question.
            else -> "rendering ${what.joinToString(" and ")}"
        }
    }.getOrDefault("rendering")

    private var lastNoticeAt = 0L
    private var noticeWaits = false
    private var lastAwakeAt = 0L

    /** ⚠ What the shade and the toast call the thing downloading — one lookup for all four installers. */
    private fun downloadLabel(id: String): String = when (id) {
        VIDEO_INSTALL_ID -> "Video models"
        MOVE_ID -> text(R.string.models_moving)
        CHIP_CHECK_ID -> text(R.string.chip_checking)
        MissingModel.Engine.installId -> com.abrah.nightmare.DitEngine.LABEL
        SEGMENTER_INSTALL_ID -> com.abrah.nightmare.segment.Segmenter.LABEL
        else -> loraLabels[id] ?: ModelCatalog.byId(id)?.label ?: UpscalerCatalog.byId(id)?.label ?: toolLabel(id) ?: id
    }

    /**
     * ⭐ The card's own name for a tool download, from the same rows [tickProgress] moves. ⚠ Without it the shade said
     * the install id: "music-xl-tool downloading" (the user, 2026-12-09), and so did pose, depth, ControlNet and the rest.
     */
    private fun toolLabel(id: String): String? = when {
        id == PARSER_INSTALL_ID -> parserRow?.label
        id == POSE_INSTALL_ID -> poseRow?.label
        id == INTERP_INSTALL_ID -> interpRow?.label
        id == WHOLE_BODY_INSTALL_ID -> wholeBodyRow?.label
        id == SNAPREF_INSTALL_ID -> snapRefRow?.label
        id == MOSS_SNAPREF_INSTALL_ID -> mossSnapRefRow?.label
        id == CUTOUT_INSTALL_ID -> cutoutRow?.label
        id == TRELLIS_INSTALL_ID -> trellisRow?.label
        id == MUSIC_INSTALL_ID -> musicRow?.label
        id == MUSIC_XL_INSTALL_ID -> musicXlRow?.label
        id == MUSIC_YUE_INSTALL_ID -> musicYueRow?.label
        id == MUSIC_YUE_VAE_INSTALL_ID -> com.abrah.nightmare.music.MusicModel.YUE_VAE_LABEL
        id == MUSIC_FLASH_INSTALL_ID -> musicFlashRow?.label
        id == MUSIC_COVER_INSTALL_ID -> musicCoverRow?.label
        id == "music-engine-tool" -> musicEngineLabel(com.abrah.nightmare.NeedsDownload.MUSIC_ENGINE)
        id == "music-flash-engine-tool" -> musicEngineLabel(com.abrah.nightmare.NeedsDownload.MUSIC_FLASH_ENGINE)
        id.startsWith("mrj_") -> mrjRows.firstOrNull { it.entry.id == id }?.entry?.label
        id == DEPTH_INSTALL_ID -> depthRow?.label
        id == DETAILER_INSTALL_ID -> detailerRow?.label
        id == LIVEPORTRAIT_INSTALL_ID -> livePortraitRow?.label
        id == FILTER_INSTALL_ID -> filterRow?.label
        id.startsWith(CN_INSTALL_PREFIX) -> cnRows[id.removePrefix(CN_INSTALL_PREFIX)]?.label
        // ⚠ The engine alone (TG-009) has no row in [describeRows]: the shade said "describe:vlmengine".
        id == com.abrah.nightmare.vlm.VlmEngineModel.installId -> describeLabel(com.abrah.nightmare.vlm.VlmEngineModel)
        else -> describeRows.entries.firstOrNull { it.key.installId == id }?.value?.label
            ?: translateRows.entries.firstOrNull { it.key.installId == id }?.value?.label
    }

    /**
     * ⭐⭐ The three ways a download ends, said the SAME way by all four
     * installers (checkpoint, video, upscaler, segmenter). ⚠ Before this only
     * the checkpoint path reported anything, and only a failure — the rule was
     * honoured in one place of four, and in half of that one.
     */
    private fun downloadSucceeded(label: String) {
        downloadOver()
        DownloadNotice.done(getApplication(), label, ok = true)
        toast(text(R.string.model_downloaded_named, label))
    }

    /** ⭐ …and a model that came is the one in use. ⚠ The download's doing, not the person's: "Done" and its log stay on the bar. */
    internal fun modelArrived(spec: ModelSpec) {
        downloadSucceeded(spec.label)
        selectModel(spec, afterRun = true)
    }

    private fun downloadFailed(label: String, why: String) {
        downloadOver()
        DownloadNotice.done(getApplication(), label, ok = false, detail = why)
        failed(MODELS, text(R.string.model_download_failed, label, why))
    }

    /** ⭐ What [downloadFailed] says of [e] ([ModelInstaller.whyFailed]); [said] is for an import that failed on its own. */
    private fun whyFailed(e: Throwable, said: String = e.message ?: e.javaClass.simpleName): String =
        ModelInstaller.whyFailed(getApplication(), e, said)

    /** ⚠ Stopped by the user: no outcome to report, so the row simply goes. */
    private fun downloadCancelled() {
        downloadOver()
        DownloadNotice.clear(getApplication())
    }

    /** ⚠ TG-103: what the app was doing is over, or a crash hours later is blamed on this download ([CrashReport.pending]). A run beside it keeps its own note. */
    private fun downloadOver() { if (!busy) CrashReport.clear(getApplication()) }

    /**
     * ⚠ Reads the disk on every call. The alternative is a cache that has to be
     * invalidated by install, delete and cancel alike -- and the one that gets
     * missed shows a model as installed after it was removed.
     */
    /** ⚠ Which [refreshModels] may publish — the newest one. */
    private var rowsGen = 0

    /** ⭐ The read behind it. A newer one, or a closed app, stops it: its rows would be dropped, and the thousands of file checks it still had held the new one up. */
    private var rowsRead: kotlinx.coroutines.Job? = null

    /**
     * @param offMain ⭐ read the disk for the rows, the installed set and the
     *   video row on a worker, and publish them when done — for OPENING the
     *   Models tab, which blocked the main thread 240–360 ms per open
     *   (`NmPerf`, 2026-09-27). ⚠ Every other caller keeps the synchronous
     *   form: it may read [modelRows] on the very next line.
     */
    /**
     * ⚠⚠ [offMain] is the DEFAULT since 2026-10-05: every model switch and every
     * delete called this on the main thread and the rows read took 1.0–1.2 s —
     * `Skipped 128 frames` on each switch, measured on the S25 (`NmPerf`). No
     * caller reads [modelRows] synchronously afterwards; the one thing that must
     * move at once, the SELECTED tick, is updated from the old rows first.
     */
    fun refreshModels(offMain: Boolean = true) {
        val ctx = getApplication<Application>()
        // ⚠ Installs, deletes and imports all come through here: sizes re-read.
        residentSizes.clear()
        // ⭐⭐⭐ **The shade's backstop.** An ONGOING row with nothing
        // installing is a row nobody will ever end — and the user cannot swipe
        // it away, because `setOngoing(true)` forbids it.
        //
        // ⚠⚠ Here because every path that installs or imports anything already
        // calls this on its way out, success or failure, so it is the one place
        // that covers all of them AND the next one somebody adds. The bug it
        // ends: both import paths posted progress and reported no outcome, so a
        // custom Z-Image import pinned "importing" in the shade for good
        // ([DownloadNotice.live]). Reported from the phone 2026-09-21.
        //
        // ⚠ Not a substitute for reporting the outcome — `downloadSucceeded`
        // and `downloadFailed` say what HAPPENED, and this only guarantees that
        // nothing is left spinning when they are forgotten.
        if (installing == null && DownloadNotice.live) DownloadNotice.clear(ctx)
        // ⚠ …and the breadcrumb, for the same reason and in the same place: an
        // install that ended left one behind on every path that did not go
        // through `run`'s finally ([CrashReport]).
        if (installing == null && !busy) CrashReport.clear(ctx)
        // ⭐ Timed per step (`adb logcat -s NmPerf`): the Models tab took ~1 s
        // to open on 2026-09-27, and all of this runs on the main thread.
        val t0 = System.nanoTime()
        var lapAt = t0
        val laps = StringBuilder()
        fun lap(what: String) {
            val now = System.nanoTime()
            laps.append(" $what=").append((now - lapAt) / 1_000_000)
            lapAt = now
        }
        // ⚠ The upscalers ride along: this is the app's "re-read the disk"
        // entry point and a second one would be a second thing to forget.
        refreshUpscalers()
        lap("upscalers")
        // ⚠ …and the recipes' view of what is installed, for the same reason.
        refreshSegmenter()
        lap("segmenter")
        refreshParser()
        lap("parser")
        refreshPose()
        lap("pose")
        refreshInterp()
        lap("interp")
        refreshWholeBody()
        refreshSnapRef()
        refreshCutout()
        refreshTrellis()
        lap("whole body")
        refreshMusic()
        refreshMusicXl()
        refreshMusicYue()
        refreshMusicFlash()
        refreshMusicCover()
        refreshMusicImports()
        lap("music")
        refreshDetailer()
        lap("detailer")
        refreshFilter()
        lap("filter")
        refreshLivePortrait()
        lap("liveportrait")
        refreshDepth()
        lap("depth")
        refreshDescribe()
        lap("describe")
        refreshControlNets()
        lap("controlnets")
        refreshTranslation()
        lap("translation")
        promptLists.load()
        lap("prompt lists")
        refreshEmbeddings()
        lap("embeddings")
        // ⚠⚠ …and the LoRAs. It was missed when they landed, which is exactly
        // what the comment above warns about: the list stayed empty until an
        // import happened to refresh it, so a file already in `_loras` was
        // invisible to both the Models tab and the node's picker.
        refreshLoras()
        lap("loras")
        // ⚠ …and the models folder's "still in the other place" line.
        refreshStorage()
        lap("storage")
        // ⚠ The reachable-size cache, for exactly that reason. A
        // download that has just landed brings six patch files with it, and the
        // size chips read a cache rather than the disk ([SelectedModel.refresh]).
        SelectedModel.refresh(ctx)
        lap("sizes")
        // ⚠⚠ Rescan first. A custom model directory is normally copied onto the
        // phone WHILE the app is running (adb, a file manager, a share), so the
        // catalogue read on the next line is stale by construction unless this
        // runs -- and this function is already the app's "re-read the disk"
        // entry point, called on every open of the Models tab.
        CustomModels.scan(ctx)
        lap("scan")
        // ⭐⭐ The disk-heavy half: every installed model's size walked, every
        // spec's files checked, the video package's too. ⚠ Snapshot what it
        // reads from the view model FIRST, so the worker touches only files.
        // ⭐ The video models ride along, split out again in `publish` ([wanRow]).
        val specs = ModelCatalog.all + ModelCatalog.video
        val selected = SelectedModel.id
        val caps = DeviceProbe.caps()
        val gen = ++rowsGen
        val read: (() -> Unit) -> Triple<List<com.abrah.nightmare.ui.ModelRow>, List<String>, VideoDisk> = { goOn ->
            ModelCatalog.reclaimObsolete(ctx)
            val rows =
            specs.map { spec ->
                goOn()
                val here = spec.installed(ctx)
                val repair = if (here || !spec.isCustom) null else CustomModels.repairBytes(ctx, spec)
                com.abrah.nightmare.ui.ModelRow(
                    spec = spec,
                    // ⚠ Recomputed per refresh rather than cached: the answer
                    // changes the first time [DeviceProbe.measure] returns, which is
                    // after the first backend start.
                    build = spec.buildFor(caps),
                    noHmx = spec.noHmxOn(caps),
                    npuTest = spec.npuTestOn(caps),
                    installed = here,
                    selected = spec.id == selected,
                    progress = null,
                    onDisk = if (here) spec.bytesOnDisk(ctx) else 0,
                    updateBytes = if (here) spec.updateBytes(ctx) else 0L,
                    // ⚠ Only read for a custom row, but computed for every one: a
                    // conditional here would be a second place that knows what
                    // `isCustom` means, and it is one cheap `exists()` per file.
                    missing = if (here) emptyList() else spec.missing(ctx),
                    partial = !here && spec.partial(ctx),
                    repairable = repair != null,
                    fetchBytes = if (here) 0L else repair ?: spec.fetchBytes(ctx, spec.buildFor(caps)),
                    needsRam = spec.ramNeeded(caps),
                    ramTight = here && CustomModels.ramTight(spec, ctx, caps.ramBytes),
                    fromLocalDream = here && spec.fromLocalDream(ctx),
                )
            }
            Triple(rows, rows.filter { it.installed && it.spec !in ModelCatalog.video }.map { it.spec.id }, readVideoDisk())
        }
        val publish: (Triple<List<com.abrah.nightmare.ui.ModelRow>, List<String>, VideoDisk>) -> Unit = { (rows, ids, video) ->
            // ⚠ A later refresh wins; an older one landing late must not undo it.
            if (gen == rowsGen) {
                // ⚠ Progress read NOW, not at the snapshot: a download ticking
                // while the worker ran must not be shown as stopped.
                val withProgress = rows.map {
                    (if (it.spec.id == installing) it.copy(progress = installProgress) else it)
                        .copy(queued = it.spec.id in downloadQueue, queueable = installing != null && installing != it.spec.id)
                }
                // ⭐ Adult models only with Show mature content on ([ModelSpec.mature]).
                val shown = withProgress.filter { !it.spec.mature || Prefs.matureContent }
                    .filter { !it.spec.hiddenHere(caps, it.installed || it.partial) }
                modelRows = shown.filter { it.spec !in ModelCatalog.video }
                wanRows = shown.filter { it.spec in ModelCatalog.video }
                ModelCatalog.installedIds = ids
                // ⚠ …and the video models, for the same reason. ⚠⚠
                // `probeVideoSupport` is NOT called here: it starts the QNN
                // backend, which is seconds, and this runs on every open.
                refreshVideoModels(video)
                // ⭐ Audit V2-8: Mr.J's rows read the same disk. A delete only starts here ([deleteModel]) and its own
                // refresh ran before the files were gone, so the row kept Use and Delete after every delete.
                if (mrjEntries.isNotEmpty()) refreshMrj()
            }
        }
        if (offMain) {
            // ⭐ The tapped chip shows its tick NOW; sizes and files follow.
            modelRows = modelRows.map { it.copy(selected = it.spec.id == selected) }
            wanRows = wanRows.map { it.copy(progress = if (installing == it.spec.id) installProgress else null) }
            rowsRead?.cancel()
            rowsRead = viewModelScope.launch {
                val t1 = System.nanoTime()
                val got = withContext(Dispatchers.IO) { read { ensureActive() } }
                publish(got)
                android.util.Log.i(Perf.TAG, "refreshModels rows off main: ${(System.nanoTime() - t1) / 1_000_000} ms")
            }
        } else {
            publish(read {})
        }
        lap("rows")
        android.util.Log.i(Perf.TAG, "refreshModels${if (offMain) " (rows off main)" else ""} ${(System.nanoTime() - t0) / 1_000_000} ms:$laps")
    }


    /**
     * Imports a picked zip as a custom checkpoint, then selects it.
     *
     * ⭐ Selecting it afterwards is the point: an import that leaves the app on
     * the previous checkpoint reads as having failed. ⚠ Only when it is
     * COMPLETE -- selecting a half-imported model would launch the backend
     * against a directory missing a file and fail with a path.
     *
     * ⚠ Reuses [installing]/[installProgress] so the card shows one progress
     * bar and `busy` gates the same buttons. An import is an install that
     * happens to have no download phase.
     */
    /**
     * ⭐ The name for an import the user did not name — the picked file's display
     * name, made safe and never colliding ([CustomModels.nameFromFile]).
     */
    fun importNameFor(uri: android.net.Uri): String {
        val ctx = getApplication<Application>()
        val display = runCatching {
            ctx.contentResolver.query(
                uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        val taken = ModelCatalog.builtIn.map { it.id }.toSet() +
            ModelCatalog.root(ctx).listFiles().orEmpty().map { it.name }
        return CustomModels.nameFromFile(display, taken)
    }

    fun importModel(uri: android.net.Uri, name: String) {
        if (installing != null) return
        val ctx = getApplication<Application>()
        importLatch = name
        installing = name
        cancelInstall = false
        modelError = null
        // ⚠ Indeterminate: a zip's uncompressed size is not known until it is
        // read, and a bar sitting at 100% through a minute of unpacking reads
        // as a hang. Same choice ModelInstaller's extract phase makes.
        installProgress = ModelInstaller.Progress("importing", 0, 0)
        refreshModels()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val spec = CustomModels.import(
                    ctx, name,
                    open = {
                        ctx.contentResolver.openInputStream(uri)
                            ?: throw java.io.IOException("cannot read the picked file")
                    },
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                )
                val missing = spec.missing(ctx)
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    installing = null
                    installProgress = null
                    if (missing.isEmpty()) {
                        // ⚠⚠ The shade, not just the screen — see [DownloadNotice.live].
                        modelArrived(spec)
                    } else {
                        modelError = text(R.string.models_import_incomplete, spec.label, missing.joinToString())
                        downloadFailed(spec.label, modelError!!)
                    }
                    refreshModels()
                }
            } catch (e: ModelInstaller.Cancelled) {
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    installing = null
                    installProgress = null
                    downloadCancelled()
                    refreshModels()
                }
            } catch (e: Throwable) {
                // ⚠ Throwable: an Error here (an OutOfMemoryError in a 10 GB conversion) killed the app with no trace;
                // caught, it is a failed import whose stack is in the error report (GitHub #77, 2026-10-31).
                if (e is kotlinx.coroutines.CancellationException) throw e
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    installing = null
                    installProgress = null
                    ErrorReport.record(e)
                    modelError = text(R.string.models_import_failed, e.message.toString())
                    downloadFailed(downloadLabel(name), modelError!!)
                    refreshModels()
                }
            }
        }
    }

    /** ⭐ The Models "+" popup is open ([importAny]). */
    var importOpen by mutableStateOf(false)

    /** ⭐ A checkpoint whose tensor names named no family: the popup asks which ([importAsFamily]). */
    var familyAsk by mutableStateOf<Pair<android.net.Uri, String>?>(null)
        private set

    /**
     * ⭐⭐ **The one import** (the user, 2026-10-14): the file says what it is
     * ([CustomModels.sniffImport]) — a zip goes to [importModel], a DiT checkpoint to
     * [importDitModel] with its family read off its weights, a `.bin` to [importUpscaler], a music GGUF to [importMusic]. A LoRA,
     * an embedding or an SD checkpoint is named and refused with where it belongs instead.
     */
    fun importAny(uri: android.net.Uri, name: String) {
        val ctx = getApplication<Application>()
        importOpen = false
        modelError = null
        viewModelScope.launch {
            // ⚠ The provider's name too, off the main thread: a cloud drive can take seconds to answer.
            val (shown, display, kind) = withContext(kotlinx.coroutines.Dispatchers.IO) {
                val shown = displayNameOf(uri)
                Triple(shown, importNameFor(uri), runCatching {
                    CustomModels.sniffImport(shown) {
                        ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("cannot read the picked file")
                    }
                }.getOrElse { CustomModels.ImportKind.Unknown })
            }
            val n = name.ifEmpty { display }
            say("import: $shown is ${CustomModels.importKindName(kind)}")
            when (kind) {
                CustomModels.ImportKind.Zip -> importModel(uri, n)
                CustomModels.ImportKind.Music -> importMusic(uri, shown ?: "$n.gguf")
                is CustomModels.ImportKind.Checkpoint ->
                    if (kind.family != null) importDitModel(uri, n, kind.family) else familyAsk = uri to n
                CustomModels.ImportKind.Upscaler -> importUpscaler(uri, shown.orEmpty())
                is CustomModels.ImportKind.GgmlUpscaler -> importUpscaler(uri, shown.orEmpty(), kind.ext)
                CustomModels.ImportKind.OtherUpscaler -> modelError = text(R.string.import_other_upscaler)
                CustomModels.ImportKind.Lora -> modelError = text(R.string.import_is_lora)
                CustomModels.ImportKind.Embedding -> modelError = text(R.string.import_is_embedding)
                is CustomModels.ImportKind.NeedsConverting -> modelError = text(R.string.import_needs_converting, kind.what)
                CustomModels.ImportKind.Chroma -> modelError = text(R.string.import_is_chroma)
                CustomModels.ImportKind.TextEncoder -> modelError = text(R.string.import_is_text_encoder)
                CustomModels.ImportKind.Video -> modelError = CustomModels.videoModelText(ctx)
                CustomModels.ImportKind.Unknown -> modelError = text(R.string.import_unknown)
            }
        }
    }

    /** ⭐ The answer to [familyAsk]; null cancels. */
    fun importAsFamily(family: Family?) {
        val ask = familyAsk ?: return
        familyAsk = null
        if (family != null) importDitModel(ask.first, ask.second, family)
    }

    private fun displayNameOf(uri: android.net.Uri): String? = runCatching {
        getApplication<Application>().contentResolver.query(
            uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null,
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    /**
     * ⭐⭐ Import a plain `.safetensors` as a model of [family].
     *
     * ⚠ The same shape as [importModel] on purpose — one install at a time,
     * progress through [tickProgress], the error left on screen rather than
     * toasted away. The only difference is which [CustomModels] entry point
     * it calls and that the family is told rather than inferred.
     */
    fun importDitModel(uri: android.net.Uri, name: String, family: Family?) {
        if (installing != null) return
        val ctx = getApplication<Application>()
        importLatch = name
        installing = name
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("importing", 0, 0)
        refreshModels()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val spec = CustomModels.importDit(
                    ctx, name, family,
                    open = {
                        ctx.contentResolver.openInputStream(uri)
                            ?: throw java.io.IOException("cannot read the picked file")
                    },
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                    fileName = displayNameOf(uri),
                )
                val missing = spec.missing(ctx)
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    installing = null
                    installProgress = null
                    if (missing.isEmpty()) {
                        // ⚠⚠ The shade, not just the screen — see [DownloadNotice.live].
                        modelArrived(spec)
                    } else {
                        modelError = text(R.string.models_import_incomplete, spec.label, missing.joinToString())
                        downloadFailed(spec.label, modelError!!)
                    }
                    refreshModels()
                }
            } catch (e: ModelInstaller.Cancelled) {
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    installing = null
                    installProgress = null
                    downloadCancelled()
                    refreshModels()
                }
            } catch (e: Throwable) {
                // ⚠ Throwable: an Error here (an OutOfMemoryError in a 10 GB conversion) killed the app with no trace;
                // caught, it is a failed import whose stack is in the error report (GitHub #77, 2026-10-31).
                if (e is kotlinx.coroutines.CancellationException) throw e
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    installing = null
                    installProgress = null
                    ErrorReport.record(e)
                    modelError = CustomModels.importFailed(ctx, name, e)
                    downloadFailed(downloadLabel(name), modelError!!)
                    refreshModels()
                }
            }
        }
    }

    /** ⭐ A model whose licence is waiting for the person's answer ([ModelSpec.licence], the dialog in `MainActivity`). */
    var pendingLicence by mutableStateOf<ModelSpec?>(null)
        private set

    /** ⭐ The licence accepted: remembered, and the download it held back starts. */
    fun acceptLicence() {
        val spec = pendingLicence ?: return
        pendingLicence = null
        Prefs.acceptLicence(getApplication(), spec.id)
        installModel(spec)
    }

    fun declineLicence() {
        pendingLicence = null
    }

    fun installModel(spec: ModelSpec) = installModel(spec, queued = false)

    /** Each failed download's own line in [modelError], by model id, so that a second try takes only its own away. */
    private val queueFailures = mutableMapOf<String, String>()

    /**
     * [queued]: begun by the queue, not by a tap. ⚠ What failed before it stays on screen then: it took the reason away, and
     * with the connection gone only the last one's was left.
     */
    private fun installModel(spec: ModelSpec, queued: Boolean) {
        // ⭐⭐ A model with terms the person must accept (MiniMax H3's territories) asks first, here, where every
        // download the screen starts passes: the Models tab, the queue, a flow's missing-model offer.
        if (spec.licence != null && !Prefs.licenceAccepted(getApplication(), spec.id)) {
            pendingLicence = spec
            return
        }
        if (installing != null) {
            // ⭐ Queued behind the download in flight ([downloadQueue]); a second tap takes it out.
            if (installing == spec.id) return
            downloadQueue = if (spec.id in downloadQueue) downloadQueue - spec.id else downloadQueue + spec.id
            markQueue()
            return
        }
        val ctx = getApplication<Application>()
        installing = spec.id
        cancelInstall = false
        if (!queued) { modelError = null; queueFailures.clear() }
        // ⭐ Tried again: what it said last time is over, the others' lines stay.
        queueFailures.remove(spec.id)?.let { gone -> modelError = "\n$modelError\n".replace("\n$gone\n", "\n").trim('\n').ifEmpty { null } }
        // ⚠ What stands there NOW: one they closed meanwhile does not come back.
        fun failed(why: String) {
            modelError = listOfNotNull(modelError.takeIf { queued }, why).joinToString("\n")
            queueFailures[spec.id] = why
        }
        // ⚠ The build the DEVICE can take, and null means it can take none --
        // refused up front rather than after 3.5 GB.
        // ⭐ An incomplete import: only the parts it lost ([CustomModels.repair]), no build of ours.
        val build = spec.buildFor(DeviceProbe.caps())
        if (build == null && !spec.isCustom) {
            // ⚠ Off a Snapdragon too, a model that runs there without one names its own reason: the cores or the RAM.
            failed(if (GpuSteps.refused(spec)) text(GpuSteps.whyNot())
            else if (!DeviceProbe.caps().qualcomm && !(spec.anyPhone && (spec.coresTooOld || spec.ramNeeded(DeviceProbe.caps()) > 0)))
                text(R.string.models_no_snapdragon, spec.label, DeviceProbe.caps().soc.ifEmpty { text(R.string.flow_this_chip) })
            else if (spec.noEngineFor(DeviceProbe.caps()))
                text(R.string.models_no_engine_arch, spec.label, DeviceProbe.caps().arch)
            else if (spec.int8VideoBlocked(DeviceProbe.caps()))
                text(R.string.wan_int8_blocked, DeviceProbe.chipName(DeviceProbe.caps().soc))
            else if (spec.int8Blocked(DeviceProbe.caps()))
                text(R.string.int8_blocked, spec.label)
            // ⭐ GitHub #219: a model with no 8-bit route, on a phone whose fp16 is wrong ([ModelSpec.videoFp16Blocked]).
            else if (spec.videoFp16Blocked(DeviceProbe.caps()))
                text(R.string.video_fp16_blocked, spec.label)
            else if (spec.coresTooOld) DitEngine.whyNotHere(ctx, spec.label)
            else if (spec.chipBlocked(DeviceProbe.caps()))
                text(R.string.models_not_on_chip, spec.label, DeviceProbe.chipName(DeviceProbe.caps().soc))
            else if (spec.ramNeeded(DeviceProbe.caps()) > 0)
                text(R.string.models_needs_ram, spec.label, DeviceProbe.caps().ramBytes shr 30, Prefs.ramClassGb(spec.ramNeeded(DeviceProbe.caps())))
            else text(
                R.string.models_needs_arch,
                spec.label, spec.builds.minOf { it.minArch }, DeviceProbe.caps().arch,
            ))
            installing = null
            return
        }
        installProgress = ModelInstaller.Progress("starting", 0, build?.bytes ?: 0L)
        refreshModels()
        // ⭐ MOSS-Image's random prompts come with it (Abraham, 2026-12-30: "With the MOSS model").
        if (PromptPacks.nameOf(spec.family) == PromptPacks.OPENS_RANDOM) promptLists.fetchQuietly(PromptPacks.OPENS_RANDOM, again = true)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // ⭐ Asked of an installed model, only its card's Update asks ([ModelSpec.updateBytes]).
                val update = build != null && spec.updateBytes(ctx) > 0L
                if (build == null) CustomModels.repair(ctx, spec, { p -> viewModelScope.launch { tickProgress(p) } }, { cancelInstall })
                else ModelInstaller.install(
                    ctx, spec, build, update = update,
                    onProgress = { p ->
                        // ⚠ Hopped to the main thread: this fires from the
                        // download loop, and Compose state written off it is a
                        // race that shows up as a frozen bar rather than a crash.
                        viewModelScope.launch { tickProgress(p) }
                    },
                    isCancelled = { cancelInstall },
                )
                // ⚠ Read here, off the main thread: it asks the disk for every model.
                val first = firstPictureModel(spec)
                viewModelScope.launch {
                    // ⚠ The clips held in memory are the older file's: the same flow run again showed one of them.
                    // ⚠ A MOSS mode's download can bring the newer weights to the others ([MossModes]).
                    if (update || MossModes.groupOf(spec.id) != null) ops.dropNodeCache()
                    say("installed ${spec.label}")
                    downloadSucceeded(spec.label)
                    useIfNoneHere(spec, first)
                }
            } catch (e: ModelInstaller.Cancelled) {
                // ⚠ No outcome to report, so the row goes rather than sitting
                // there saying "failed" about something the user stopped.
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    val why = whyFailed(e)
                    // ⚠ With its name where others wait or failed too: "no space" beside the next one's bar is nobody's.
                    failed(if (queued || downloadQueue.isNotEmpty()) text(R.string.model_download_failed, spec.label, why) else why)
                    downloadFailed(spec.label, why)
                    say("install failed. $why", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshModels()
                }
            }
        }
    }

    /**
     * ⭐ First model in becomes the one in use. Otherwise a user downloads a model, presses Run, and renders against a
     * model they do not have. ⚠ Never a video model ([ModelCatalog.video]): it is not a checkpoint.
     * ⚠ The open flow goes along only where this is the [first] picture model here and the flow runs the very choice this
     * replaces: Run read the node, and asked for the starting model again with this one just downloaded. Opening a flow makes
     * its model the choice, so never while that one is coming too, and never where this one cannot run it: a background
     * remover, a fill model, or a flow that would lose a wire. Everywhere else only the choice moves.
     */
    internal fun useIfNoneHere(spec: ModelSpec, first: Boolean = firstPictureModel(spec)) {
        val ctx = getApplication<Application>()
        if (spec in ModelCatalog.video || ModelCatalog.byId(SelectedModel.id)?.installed(ctx) == true) return
        val old = SelectedModel.id
        val graph = canvas.workflow.graph
        val named = runCatching { contextKeyModels(graph, typesFor(graph)) }.getOrDefault(emptyList()).distinct()
        val along = first && old != spec.id && named.singleOrNull() == old && old !in downloadQueue && installing != old &&
            !spec.matte && !spec.fill && keepsWires(graph, spec)
        if (along) selectModel(spec, afterRun = true) else SelectedModel.set(ctx, spec.id)
    }

    /** ⚠ Reads the disk for every model. */
    private fun firstPictureModel(spec: ModelSpec): Boolean {
        val ctx = getApplication<Application>()
        return ModelCatalog.all.none { it.id != spec.id && it !in ModelCatalog.video && it.installed(ctx) }
    }

    /** ⭐ Every sampler of [graph] has [spec] in its Model list ([SdSampler.listed]). */
    private fun listedOn(graph: Graph, types: Map<String, NodeType>, spec: ModelSpec): Boolean =
        graph.nodes.none { n -> types[n.type] is SdSampler && !SdSampler.listed(spec.family, n.inputs["image"] != null, n.params["model"] == spec.id) }

    /** ⭐ Whether [graph] on [spec] still has every wire it has now ([retargetedGraph] drops those the new type has no port for). */
    private fun keepsWires(graph: Graph, spec: ModelSpec): Boolean =
        runCatching { retargetedGraph(graph, typesFor(graph), spec).nodes.all { it.inputs == graph.byId[it.id]?.inputs } }.getOrDefault(false)

    fun cancelModelInstall() { cancelInstall = true }

    /**
     * ⭐ "Stop and exit" (Back while busy, or the notification's Exit): the run, the queued downloads and the one in
     * flight all end, so nothing starts again while the activity finishes. ⚠ The queue first: a cancelled install
     * starts the next queued one ([installing]'s setter).
     *
     * ⚠ Review concurrency-3: an API client's or the agent's render ([RunLock] held by other than the canvas) sets no
     * `busy`, so [cancelRun] returns at once, yet the dialog is shown for it and says Stop. Stopped as the
     * API's own `/cancel` stops it ([com.abrah.nightmare.api.ApiCore.cancelRunning]): the client is answered "cancelled".
     */
    fun stopAll() {
        downloadQueue = emptyList()
        if (installing != null) cancelModelInstall()
        cancelRun()
        if (RunLock.heldBy.let { it != null && it != BackendIdle.CANVAS }) {
            Backend.abortInFlight()
            HexAnima.cancelConversion()
            com.abrah.nightmare.api.ApiCore.cancelRunning()
        }
    }

    // ---- upscalers -------------------------------------------------------

    /**
     * ⭐⭐ The SECOND kind of model, listed separately because it is a
     * different thing (`Upscalers.kt`): one loose weight file, no launch
     * contract, no context key, loaded per request and freed after.
     *
     * ⚠ It shares [installing]/[installProgress] with the checkpoint installer
     * on purpose — one download at a time, one progress bar, and no way to
     * start a 3.5 GB checkpoint and a 24 MB upscaler into the same latch.
     */
    var upscalerRows by mutableStateOf<List<com.abrah.nightmare.ui.UpscalerRow>>(emptyList())
        private set

    /**
     * ⚠ A sentinel for [installing], which is a MODEL id everywhere else. The
     * video models share the one-download-at-a-time latch with the checkpoints
     * deliberately: one progress bar, and no way to start 8.5 GB and 3.5 GB
     * into the same field.
     */
    private val VIDEO_INSTALL_ID = "\u0000video"

    /** ⚠ A models-folder move holds the same one-at-a-time latch a download does. */
    private val MOVE_ID = "\u0000move"

    fun refreshUpscalers() {
        val ctx = getApplication<Application>()
        // ⚠ The node's dropdown reads a cache, not the disk -- refresh it here,
        // where the disk is being read anyway, or a just-downloaded upscaler
        // stays invisible to every upscale node until the app restarts.
        UpscalerCatalog.refresh(ctx)
        // ⚠ + the imported ones (`UpscalerCatalog.scanned`), so a custom
        // upscaler gets a row exactly like a catalogue one.
        upscalerRows = UpscalerCatalog.allSpecs().map { spec -> upscalerRow(spec) }
        // ⭐⭐ #189: the pickers show exactly the two buttons, each the model Settings chose for it.
        upscaleButtonRows = UpscaleSlot.entries.map { slot ->
            upscalerRow(UpscalerChoice.wanted(slot), slot).copy(choices = com.abrah.nightmare.ui.upscalerChoiceOptions(slot, upscalerRows))
        }
        upscalerChoices = UpscaleSlot.entries.associateWith { UpscalerChoice.wanted(it).id }
    }

    private fun upscalerRow(spec: UpscalerSpec, slot: UpscaleSlot? = null): com.abrah.nightmare.ui.UpscalerRow {
        val ctx = getApplication<Application>()
        val here = spec.installed(ctx)
        return com.abrah.nightmare.ui.UpscalerRow(
            spec = spec,
            build = spec.buildFor(DeviceProbe.caps()),
            installed = here,
            progress = if (spec.id == installing) installProgress else null,
            onDisk = if (here) spec.bytesOnDisk(ctx) else 0,
            slot = slot,
        )
    }

    /** ⭐ The upscale pickers' rows (Results, the canvas): one per [UpscaleSlot]. */
    var upscaleButtonRows by mutableStateOf<List<com.abrah.nightmare.ui.UpscalerRow>>(emptyList())
        private set

    /** ⭐ Settings' "Realistic upscaler" / "Anime upscaler": the model id behind each button. */
    var upscalerChoices by mutableStateOf<Map<UpscaleSlot, String>>(emptyMap())
        private set

    /** ⭐ Settings picked [id] for [slot] ([Prefs.setUpscalerFor]); the pickers follow at once. */
    fun chooseUpscaler(slot: UpscaleSlot, id: String) {
        Prefs.setUpscalerFor(getApplication(), slot, id)
        say("${slot.name.lowercase()} upscaler: $id")
        refreshUpscalers()
        desks().forEach { it.looks.syncAll() }
    }

    /**
     * ⭐⭐ The video models as one row. Null until [refreshVideoModels] runs.
     *
     * ⚠ Null also hides the tab, which is what a device that has never run
     * the canary should show — rather than an 8.5 GB Download button beside a
     * question nobody has asked yet.
     */
    var videoRow by mutableStateOf<com.abrah.nightmare.ui.VideoRow?>(null)
        private set

    /**
     * ⚠ The canary's verdict, remembered for the session. It brings the whole
     * QNN backend up, so it is seconds on a cold app and must not run on every
     * tab change.
     */
    private var videoSupported: Boolean? = null

    /** ⭐ [probeVideoSupport] was asked before the NPU runtime was on the phone. */
    internal var videoProbeWaits = false
        private set

    /** ⭐ What the video row reads from DISK — split out so [refreshModels] can read it on a worker. */
    data class VideoDisk(val installedBytes: Long, val missing: List<String>, val weightsMissing: List<String>)

    private fun readVideoDisk(): VideoDisk {
        val ctx = getApplication<Application>()
        val vi = com.abrah.nightmare.npu.VideoInstaller
        // ⚠ The INSTALLER's check, which is size-aware — `NpuFiles`'s only
        // asks whether the file exists, which is the right question for a
        // render and the wrong one for a download that may have truncated.
        return VideoDisk(vi.installedBytes(ctx), vi.missing(ctx), vi.missingAssets(ctx))
    }

    fun refreshVideoModels(disk: VideoDisk? = null) {
        val d = disk ?: readVideoDisk()
        val vi = com.abrah.nightmare.npu.VideoInstaller
        videoRow = com.abrah.nightmare.ui.VideoRow(
            installedBytes = d.installedBytes,
            totalBytes = vi.totalBytes,
            missing = d.missing,
            weightsMissing = d.weightsMissing,
            supported = videoSupported,
            progress = if (installing == VIDEO_INSTALL_ID) installProgress else null,
        )
    }

    /**
     * ⭐⭐ Ask the chip before offering the download — by RUNNING a context
     * binary, not by reading a chip name (`docs/DEVICES.md` §2).
     *
     * ⚠ Off the main thread and once per session; it starts the QNN backend.
     */
    fun probeVideoSupport() {
        if (videoSupported != null) return
        val ctx = getApplication<Application>()
        // ⭐ The gate's cached answer first ([com.abrah.nightmare.npu.VideoGate]),
        // so the canary runs once per app version, not once per session.
        com.abrah.nightmare.npu.VideoGate.supported?.let {
            videoSupported = it
            refreshVideoModels()
            return
        }
        // ⚠ Not beside a render, the canvas's or an API client's: the next end of a download, or the next start, asks.
        if (anyRendering || RunLock.heldBy != null) { videoProbeWaits = true; return }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            askVideoCanary(ctx)
            viewModelScope.launch {
                // ⭐ Still no answer: the NPU runtime comes with the first model, and the end of that install asks again ([installing]).
                videoProbeWaits = com.abrah.nightmare.npu.VideoGate.supported == null
                if (videoProbeWaits) return@launch
                // ⚠⚠ Permissive, matching `NpuCanary.canDownload`: only a REAL
                // refusal blocks a phone. A check that could not run must not
                // lock out a device that would have worked.
                videoSupported = com.abrah.nightmare.npu.VideoGate.supported ?: true
                refreshVideoModels()
            }
        }
    }

    private fun askVideoCanary(ctx: Application) =
        com.abrah.nightmare.npu.VideoGate.probeIfNeeded(ctx, BuildConfig.VERSION_CODE, { BackendProcess.runtimeHere(ctx) }) {
            runCatching {
                com.abrah.nightmare.npu.NpuCanary.run(ctx, com.abrah.nightmare.npu.QnnRunner(ctx))
            }.getOrNull()
        }

    /** ⭐ May Neodragon be downloaded? Blocking, with the NPU runtime here: an unknown chip is measured first, then the canary runs. */
    private suspend fun videoRunsHere(ctx: Application): Boolean {
        val gate = com.abrah.nightmare.npu.VideoGate
        if (gate.supported == null && !anyRendering && RunLock.heldBy == null) {
            if (DeviceProbe.needsMeasuring()) { DeviceProbe.measure(ctx); gate.load(ctx, BuildConfig.VERSION_CODE) }
            askVideoCanary(ctx)
        }
        return !gate.hidden
    }

    fun installVideoModels() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val vi = com.abrah.nightmare.npu.VideoInstaller
        installing = VIDEO_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, vi.totalBytes)
        refreshVideoModels()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // ⭐⭐ The runtime first, on the same bar, and the chip's answer before the 8.6 GB: a phone with no model yet had none, and got
                // its "no" with the download done.
                val runtime = BackendProcess.runtimeMissing(ctx)
                val videos = (vi.totalBytes - vi.installedBytes(ctx)).coerceAtLeast(0L)
                if (runtime > 0) BackendProcess.prepareRuntime(ctx, { cancelInstall }) { p ->
                    viewModelScope.launch { tickProgress(ModelInstaller.Progress(p.phase, p.done.coerceAtMost(runtime), runtime + videos)) }
                }
                if (!videoRunsHere(ctx)) {
                    viewModelScope.launch { videoSupported = false }
                    throw java.io.IOException(text(R.string.cannot_run_it))
                }
                vi.install(
                    ctx,
                    onProgress = { p -> viewModelScope.launch { tickProgress(if (p.total > 0) p.copy(done = runtime + p.done, total = runtime + p.total) else p) } },
                    isCancelled = { cancelInstall },
                )
                viewModelScope.launch {
                    say("installed the video models")
                    downloadSucceeded(downloadLabel(VIDEO_INSTALL_ID))
                }
            } catch (e: ModelInstaller.Cancelled) {
                // ⚠ Not an error: every completed file is kept and the next
                // attempt resumes from it.
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled. What arrived is kept", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(downloadLabel(VIDEO_INSTALL_ID), modelError!!)
                    say("video install. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshVideoModels()
                    // ⚠ It takes the crash mark away ([CrashReport]).
                    refreshModels()
                }
            }
        }
    }

    /**
     * ⭐ Audit V2-11: a Delete's files go on IO, then [said] and [refresh] on Main. Gigabytes on the shared-storage mount
     * held the screen for seconds ([deleteModel]: 4.9 s for 3 GB). ⚠ A failure is said, and the row is read again either way.
     */
    internal fun removing(said: String, refresh: () -> Unit, stays: () -> Boolean, remove: () -> Unit) {
        viewModelScope.launch {
            // ⚠ [stays] afterwards: a tool's delete returns false for a file that will not go, and throws nothing.
            withContext(Dispatchers.IO) { runCatching { remove(); if (stays()) throw java.io.IOException(text(R.string.models_not_deleted)) } }
                .onSuccess { say(said) }
                .onFailure { ErrorReport.record(it); modelError = it.message; say("could not delete. ${it.message}", bad = true) }
            refresh()
        }
    }

    /** ⭐ Graphs and host-side weights both — the download brings both back ([VideoInstaller.deleteAll]). */
    fun deleteVideoModels() {
        removing("deleted the video files", { refreshVideoModels() }, { com.abrah.nightmare.npu.VideoInstaller.isComplete(getApplication()) }) { com.abrah.nightmare.npu.VideoInstaller.deleteAll(getApplication()) }
    }

    fun installUpscaler(spec: UpscalerSpec) {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val build = spec.buildFor(DeviceProbe.caps())
        if (build == null) {
            modelError = "${spec.label} needs an HTP arch of " +
                "${spec.builds.minOf { it.minArch }} or newer; this device reports " +
                "${DeviceProbe.caps().arch}"
            return
        }
        installing = spec.id
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, build.bytes)
        refreshUpscalers()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                UpscalerCatalog.install(
                    ctx, spec, build,
                    onProgress = { p ->
                        viewModelScope.launch { tickProgress(p) }
                    },
                    isCancelled = { cancelInstall },
                )
                viewModelScope.launch {
                    say("installed ${spec.label}")
                    downloadSucceeded(spec.label)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(spec.label, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshUpscalers()
                    // ⭐ The switch that offered this download is on: the picture is enlarged now.
                    postLooks.syncAll()
                }
            }
        }
    }

    // ---- History: upscale a kept picture -----------------------------------

    /** ⭐ The upscaler's label while a History upscale runs, else null. */
    var upscalingResult by mutableStateOf<String?>(null)
        private set

    /** ⭐ …and the one an Output's own enlargement runs with ([upscaleLook]), else null. */
    private var upscalingLook by mutableStateOf<String?>(null)

    /** ⭐ Why Results' Upscale buttons wait: the upscaler at work, wherever it was started. An Output's was refused only after the choice. */
    val upscalerBusy: String? get() = upscalingResult ?: upscalingLook

    /**
     * ⭐⭐ Enlarge a kept picture and keep the result as a NEW item — DreamUI's
     * History upscale (the user's call, 2026-09-17).
     *
     * ⚠ The same graph the `save_upscaled` op runs (photo → upscale), through the
     * same [run] latch as a canvas Run: it needs the backend, and two jobs
     * racing for it is the thing that latch exists to stop. ⚠ An upscaler binds
     * no context key, so it runs in whichever backend is up.
     */
    fun upscaleResult(id: String, upscalerId: String, scale: Int = UpscaleNode.NATIVE_SCALE, creativity: Int = UpscalerChoice.CREATIVITY) {
        // ⚠⚠ Every way out of here TOASTS: this is started from Results, where
        // the run log is not on screen, and a refusal that only reached the log
        // was a button that did nothing (reported 2026-09-27).
        // ⭐ #189: the model the button runs, so the toast names it.
        val spec = UpscalerChoice.resolve(getApplication(), upscalerId)
        if (spec == null) {
            toast(text(R.string.upscale_no_upscaler, upscalerId))
            return
        }
        val refused = run("upscale") {
            upscalingResult = spec.label
            toast(text(R.string.upscale_with, spec.label))
            try {
                val fail = upscaleOne(id, spec, scale, creativity)
                // ⚠ Logged AND toasted: a toast alone left nothing to read when this failed on the phone (2026-09-17).
                if (fail != null) { say(fail.log, bad = true); fail.toast?.let { failed("upscale", it) } }
                else { worked("upscale"); toast(text(R.string.upscale_kept)) }
            } finally {
                upscalingResult = null
            }
        }
        refused?.let { toast(text(R.string.upscale_not_done, it)) }
    }

    /** ⭐ Why one upscale did not keep a picture: [log] for the run log, [toast] for the person, null when it was said already. */
    private class UpscaleFail(val log: String, val toast: String?)

    /**
     * ⭐⭐ **The one picture's upscale**, shared by [upscaleResult] and [upscaleSelectedResults] (GitHub #195): a batch
     * result is kept exactly as a single one is. Runs INSIDE a [run] latch; returns null once the enlarged picture is
     * kept as a new result, else why not.
     *
     * ⚠⚠ The graph names the model [spec] RESOLVED, not the button: the stored flow is what Info reads (GitHub #189,
     * "show the upscaler used in the image info"), and a button id would show whatever Settings says LATER.
     */
    private suspend fun upscaleOne(id: String, spec: UpscalerSpec, scale: Int, creativity: Int): UpscaleFail? {
        val file = results.imageFile(id)
        if (!file.isFile) {
            return UpscaleFail("that picture's file is gone", text(R.string.upscale_picture_gone))
        }
        val (r, own) = withContext(Dispatchers.IO) { results.read(id) to results.flow(id)?.workflow }
        val (img, fail, took) = enlarge(file, spec, scale, creativity)
        if (img == null) return fail
        // ⭐ The button that runs [spec] when one does: what the Output's own list offers. The model is stamped at the keep.
        val named = UpscaleSlot.entries.firstOrNull { UpscalerChoice.resolve(getApplication(), it.id)?.id == spec.id }?.id ?: spec.id
        val post = PostDone.after(r?.let { PostDone.of(it, own?.graph, nodeTypes) }.orEmpty(), listOf(PostDone.upscale(spec.id, scale, creativity)))
        val whole = if (r == null || own == null) null else enlargedFlow(own, r, named, scale, creativity.takeIf { spec.diffusion }, took["upscale"], nodeTypes)
        // ⭐ The time it took goes with it: a picture not on the canvas has no run there to borrow one from.
        // ⭐ With the prompt, seed, model and flow of the picture it was made from; [upscaleFlow] alone only where that flow cannot say it.
        // ⭐ Under the Output's name as before, or the next Upscale of a flow with two took the last one ([enlargedFlow]).
        val why = if (whole != null) keepResult(
            img.id, flow = whole.first, times = whole.second, original = r, batchLabel = r?.batchLabel?.takeIf { it in whole.first.graph.byId }.orEmpty(), post = post,
        ).written()
            else withOwnCopy(file) { keepResult(img.id, flow = upscaleFlow(it, spec, scale, creativity), times = took, original = r, post = post).written() }
        return why?.let { UpscaleFail("the enlarged picture was not kept. $it", null) }
    }

    /** ⭐ A copy of a picture in Results for a kept flow to name: Open flow runs after that picture is deleted. The file itself when there is no room for one. ⚠ [keep] says why it kept nothing, and then the copy goes. */
    private suspend fun withOwnCopy(file: java.io.File, keep: suspend (java.io.File) -> String?): String? {
        val copy = withContext(Dispatchers.IO) { sentCopy(file) }
        return keep(copy ?: file).also { why -> if (why != null) copy?.delete() }
    }

    // ⚠⚠ The PATH, not a `file://` URI — [MediaOutputNode.upscaleGraph].
    // ⚠ The creativity only for the upscaler that reads it: Info would name it on a picture it never touched.
    private fun upscaleFlow(file: java.io.File, spec: UpscalerSpec, scale: Int, creativity: Int) =
        com.abrah.nightmare.canvas.Workflow(MediaOutputNode.upscaleGraph(file.absolutePath, spec.id, scale, if (spec.diffusion) creativity else UpscalerChoice.CREATIVITY), emptyMap())

    /** ⭐ [enlarge]'s answer: the picture or why not, and what the run cost ([upscaleRunTimes]). */
    private data class Enlarged(val img: Value.Image?, val fail: UpscaleFail?, val times: Map<String, Long> = emptyMap())

    /** The server for an upscale, and its run: a test stands in for both. */
    internal var enlargeOpens: suspend (com.abrah.nightmare.canvas.Workflow) -> Boolean = { ops.ensureBackendFor(it.graph, nodeTypes) }
    internal var enlargeRuns: suspend (com.abrah.nightmare.canvas.Workflow, (String, String) -> Unit) -> GraphRun = { wf, warn -> ops.runWorkflow(wf, onWarn = warn) }

    /** ⭐ The picture in [file] enlarged by [spec], or why not. ⚠ Runs INSIDE a [run] latch ([upscaleOne], [upscaleLook]). */
    private suspend fun enlarge(file: java.io.File, spec: UpscalerSpec, scale: Int, creativity: Int): Enlarged {
        val wf = upscaleFlow(file, spec, scale, creativity)
        val opened = enlargeOpens(wf)
        // ⚠ Cancelled as the opening or the run ends: nothing is kept, and nothing is called a failure.
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (!opened) {
            return Enlarged(null, UpscaleFail("upscale: no backend", text(R.string.upscale_backend_failed)))
        }
        // ⚠⚠ The output node PASSES THROUGH a picture it will not
        // enlarge, and says why through [NodeCtx.note] — so a warning
        // here is a failure, or the unchanged picture is kept as an
        // "upscaled" copy of itself.
        var refused: String? = null
        val r = enlargeRuns(wf) { _, text -> if (refused == null) refused = text }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val img = r.outputs["upscale"]?.previewImage()?.takeIf { refused == null }
        if (r.error != null || img == null) {
            val why = r.error ?: refused
                ?: r.runs.lastOrNull { it.outcome == Outcome.FAILED }?.detail ?: "no picture"
            stopIfSilent(why)
            return Enlarged(null, UpscaleFail("upscale failed. $why", text(R.string.upscale_failed, why)))
        }
        return Enlarged(img, null, upscaleRunTimes(r))
    }

    /** ⭐ "3 of 12" while a selection upscales ([upscaleSelectedResults]); null otherwise. */
    var upscaleBatchProgress by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /**
     * ⭐⭐⭐ **Upscale the selected pictures one after another** (GitHub #195), through the SAME [upscaleOne] a single
     * upscale runs, under ONE [run] latch: nothing else can take the backend between two pictures, and the phone is
     * kept awake across the gaps ([RunWakeLock]). Each enlarged picture is a new result, as a single one is.
     *
     * ⚠ A clip, a picture too big for the size, a missing file or a failed run is SKIPPED and counted, never a stop;
     * the one toast at the end says the counts. Cancel (the notice's button, [cancelRun]) stops the run and the
     * toast says how far it got. ⚠ The per-picture toasts of a single upscale are NOT repeated here.
     */
    fun upscaleSelectedResults(picked: List<com.abrah.nightmare.canvas.Result>, upscalerId: String, scale: Int, creativity: Int = UpscalerChoice.CREATIVITY) {
        if (picked.isEmpty()) return
        val spec = UpscalerChoice.resolve(getApplication(), upscalerId)
        if (spec == null) {
            toast(text(R.string.upscale_no_upscaler, upscalerId))
            return
        }
        val items = picked.map { BatchUpscale.Item(it.id, it.width, it.height, it.videoPath != null) }
        val tally = BatchUpscale.Tally(items.size)
        var why: String? = null
        val refused = run("upscale-batch") {
            upscalingResult = spec.label
            RunWakeLock.begin(getApplication())
            try {
                say("upscale batch: ${items.size} pictures with ${spec.label}, ${scale}x")
                BatchUpscale.run(items, scale, tally, onStart = { n, of -> upscaleBatchProgress = n to of }) { item ->
                    val fail = upscaleOne(item.id, spec, scale, creativity)
                    // ⚠ Null: said by the keep already ([failure]).
                    fail?.let { say("batch: ${item.id}: ${it.log}", bad = true); if (why == null) why = it.toast ?: failure?.text }
                    fail?.log
                }
                // ⭐ The counts, and under them why the first one failed.
                if (tally.failed > 0) failed("upscale", listOfNotNull(batchSummary(tally, stopped = false), why).joinToString("\n"))
                else { worked("upscale"); toast(batchSummary(tally, stopped = false)) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                toast(batchSummary(tally, stopped = true))
                throw e
            } finally {
                RunWakeLock.end()
                upscaleBatchProgress = null
                upscalingResult = null
            }
        }
        refused?.let { toast(text(R.string.upscale_not_done, it)) }
    }

    private fun batchSummary(t: BatchUpscale.Tally, stopped: Boolean): String = when {
        stopped -> text(R.string.upscale_batch_stopped, t.done, t.total, t.failed, t.skipped)
        t.clean -> text(R.string.upscale_batch_done, t.done, t.total)
        else -> text(R.string.upscale_batch_done_some, t.done, t.total, t.failed, t.skipped)
    }

    /**
     * ⭐ **Edit face** on a kept picture (Results, both rows): the "Edit a face" flow on its file, kept as a new result
     * ([upscaleResult]'s shape). ⚠ Every way out TOASTS: Results does not show the run log.
     * False: refused for now, and the editor stays open with its sliders.
     */
    fun faceEditResult(r: com.abrah.nightmare.canvas.Result, params: Map<String, String>): Boolean {
        val ctx = getApplication<Application>()
        // ⚠ Nothing moved: no second copy of the same picture.
        if (com.abrah.nightmare.portrait.FaceEditNode.slidersOf(Node("face", com.abrah.nightmare.portrait.FaceEditNode.name, params = params)).all { it == 0f }) return true
        if (!com.abrah.nightmare.portrait.LivePortrait.isInstalled(ctx)) {
            missingModel = toolMissing(com.abrah.nightmare.NeedsDownload.LIVEPORTRAIT)
            return true
        }
        val file = results.imageFile(r.id)
        if (!file.isFile) {
            toast(text(R.string.upscale_picture_gone))
            return true
        }
        val base = com.abrah.nightmare.canvas.faceEditWorkflow()
        // ⚠⚠ The PATH, not a `file://` URI ([LoadImageNode] reads a non-content uri as a path).
        val g = base.graph.copy(nodes = base.graph.nodes.map { n ->
            when (n.id) {
                "image" -> n.copy(params = n.params + ("uri" to file.absolutePath))
                "face" -> n.copy(params = params)
                else -> n
            }
        })
        val wf = base.copy(graph = g)
        val refused = run("face edit") {
            toast(text(R.string.face_edit_working))
            val out = ops.runWorkflow(wf)
            val img = out.outputs["face"]?.previewImage()
            if (out.error != null || img == null) {
                val why = out.error ?: out.runs.lastOrNull { it.outcome == Outcome.FAILED }?.detail ?: "no picture"
                say("face edit failed. $why", bad = true)
                failed("face", text(R.string.face_edit_failed, why))
                return@run
            }
            val lost = withOwnCopy(file) { copy ->
                val kept = wf.copy(graph = g.copy(nodes = g.nodes.map { n -> if (n.id == "image") n.copy(params = n.params + ("uri" to copy.absolutePath)) else n }))
                keepResult(img.id, flow = kept, original = r, post = PostDone.of(r, results.flow(r.id)?.workflow?.graph, nodeTypes) + PostDone.Step.Face).written()
            }
            if (lost == null) { worked("face"); toast(text(R.string.face_edit_kept)) }
        }
        refused?.let { toast(text(R.string.not_done, it)) }
        return refused == null
    }

    /** ⭐ The model that drew [r]: its sampler's in the stored flow, else the one of the name kept with it. ⚠ [Result.model] is a LABEL, no id. */
    internal fun modelBehind(r: com.abrah.nightmare.canvas.Result): ModelSpec? {
        // ⚠ A picture keeps the name of its day: a renamed model is found by its older ones too.
        fun named(label: String?) = label?.let { com.abrah.nightmare.api.A1111.named(ModelCatalog.all, it) }
        // ⚠ An imported picture: its flow names the model selected at the import.
        com.abrah.nightmare.canvas.ResultNotes.madeWith(r)?.let { return named(it) }
        val g = results.flow(r.id)?.workflow?.graph
        val sampler = g?.let { (topoSort(it) as? Order.Ok)?.nodes ?: it.nodes }?.lastOrNull { isSampler(it.type) }
        return sampler?.params?.get("model")?.let { ModelCatalog.byId(it) } 
            // ⚠ Only with a seed: a picture enlarged up to 1.6.493 has none, and the name of the model selected then.
            ?: r.model.takeIf { r.seed != null }.let(::named)
    }

    /**
     * ⭐⭐ **UltraFix** on a kept picture ([UltraFix]) — from the upscale chooser in Results and the
     * viewer. The picture's own model when it is an installed SD 1.5 / SDXL one, else the selected;
     * the picture at full size (snapped to multiples of 8) through `/generate` with `ultrafix`.
     * ⚠ Every way out TOASTS, as [upscaleResult]'s do: Results does not show the run log.
     */
    fun ultrafixResult(r: com.abrah.nightmare.canvas.Result, p: UltraFix.Params) {
        val ctx = getApplication<Application>()
        UltraFix.save(ctx, p)
        val usable = { s: ModelSpec? ->
            s?.takeIf { UltraFix.tileFor(it.family) != null && !it.isInpaintModel() && it.runtime != Runtime.CPU && it.installed(ctx) }
        }
        val spec = usable(modelBehind(r)) ?: usable(ModelCatalog.byId(SelectedModel.id))
        if (spec == null) {
            toast(text(R.string.ultrafix_no_model))
            return
        }
        val tile = UltraFix.tileFor(spec.family)!!
        val file = results.imageFile(r.id)
        if (!file.isFile) {
            toast(text(R.string.upscale_picture_gone))
            return
        }
        if (minOf(r.width, r.height) < tile) {
            toast(text(R.string.ultrafix_too_small, tile))
            return
        }
        val res = spec.native ?: ModelCatalog.SD15_NPU_RES
        val key = ContextKey(ModelCatalog.backendTypeOf(spec.id), spec.id, res.width, res.height)
        val refused = run("ultrafix") {
            upscalingResult = "UltraFix"
            toast(text(R.string.ultrafix_started, spec.label))
            try {
                val opened = ops.ensureBackend(key)
                // ⚠ As in [enlarge]: a Cancel is no failure, and keeps nothing.
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (!opened) {
                    say("ultrafix: no backend", bad = true)
                    failed("upscale", text(R.string.upscale_backend_failed))
                    return@run
                }
                // ⚠ No executor on this way, nor in the auto mask: each marks its own.
                LastUse.mark(getApplication(), spec.id)
                val input = withContext(Dispatchers.IO) {
                    val src = android.graphics.BitmapFactory.decodeFile(file.absolutePath) ?: return@withContext null
                    val (w, h) = UltraFix.snap(src.width, src.height)
                    val b = if (w == src.width && h == src.height) src else android.graphics.Bitmap.createScaledBitmap(src, w, h, true)
                    val out = java.io.ByteArrayOutputStream()
                    b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    Triple(out.toByteArray(), w, h)
                }
                if (input == null) {
                    failed("upscale", text(R.string.upscale_picture_gone))
                    return@run
                }
                val prompt = if (p.qualityPrompt) UltraFix.QUALITY_PROMPT else r.prompt.orEmpty().ifBlank { UltraFix.QUALITY_PROMPT }
                say("ultrafix: ${spec.id} ${input.second}x${input.third}, tile $tile, ${p.denoiseSteps}/${p.steps} steps")
                val t0 = android.os.SystemClock.elapsedRealtime()
                when (val out = Ops.generate(
                    prompt = prompt, negative = spec.negative, steps = p.steps, cfg = spec.cfg,
                    seed = kotlin.random.Random.nextInt(1, Int.MAX_VALUE),
                    width = input.second, height = input.third, imagePng = input.first,
                    denoise = UltraFix.strength(p.denoiseSteps, p.steps),
                    ultrafix = true, tileSize = tile, scheduler = spec.scheduler,
                ).also { kotlinx.coroutines.currentCoroutineContext().ensureActive() }) {
                    is Ops.Result.Err -> {
                        say("ultrafix failed. Http ${out.code} ${out.body.take(200)}", bad = true)
                        val why = if (engineSilent(out.code, out.body)) ENGINE_SILENT else engineSays(out.body) ?: out.body.ifBlank { "http ${out.code}" }
                        stopIfSilent(why)
                        failed("upscale", text(R.string.ultrafix_failed, why.take(200)))
                    }
                    is Ops.Result.Ok -> {
                        val bmp = withContext(Dispatchers.IO) {
                            android.graphics.BitmapFactory.decodeByteArray(out.value.png, 0, out.value.png.size)
                        }
                        if (bmp == null) {
                            failed("upscale", text(R.string.ultrafix_failed, "no picture"))
                            return@run
                        }
                        val id = ops.images.put(bmp)
                        // ⭐ How long the render took, for its Info ("Time · UltraFix"), the decode included.
                        val ms = android.os.SystemClock.elapsedRealtime() - t0
                        // ⚠ A one-node flow naming the source, so the kept picture says where it came from.
                        val lost = withOwnCopy(file) { copy -> keepResult(
                            id,
                            flow = com.abrah.nightmare.canvas.Workflow(
                                Graph(listOf(Node(ULTRAFIX_NODE, "core.image", params = mapOf("uri" to copy.absolutePath)))),
                                emptyMap(),
                            ),
                            times = mapOf(ULTRAFIX_NODE to ms, TOTAL_MS_KEY to ms),
                            original = r, post = PostDone.of(r, results.flow(r.id)?.workflow?.graph, nodeTypes) + PostDone.Step.UltraFix,
                        ).written() }
                        if (lost == null) { worked("upscale"); toast(text(R.string.ultrafix_kept)) }
                    }
                }
            } finally {
                upscalingResult = null
            }
        }
        refused?.let { toast(text(R.string.not_done, it)) }
    }

    /**
     * ⭐⭐⭐ **Which output node is waiting for an upscaler to be picked**, or
     * null. The canvas draws [com.abrah.nightmare.ui.UpscalePicker] for it — the
     * SAME chooser Results opens.
     */
    var upscaleNodePick by mutableStateOf<String?>(null)
        private set

    /** ⭐ The size of the picture [upscaleNodePick] shows, for the chooser to dim the scales that do not fit. */
    var upscaleNodeSize by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /**
     * ⚠⚠⚠ **Asks [com.abrah.nightmare.ui.upscaleRefusal] first**, the same
     * question both Results surfaces ask. It did not, so a picture already too
     * big opened the chooser, ticked the output's upscale and ran — and the
     * output skipped the enlargement with a line in the run log and nothing on
     * screen. Reported 2026-09-27: *"nothing happens when i use output node
     * upscale btn on images that are already too big"*.
     */
    fun offerUpscaleNode(nodeId: String) {
        val shown = canvas.rendered[nodeId] ?: canvas.previews[nodeId]?.first
        val bmp = shown?.let { imageFor(it) }
        val no = when {
            working -> text(R.string.run_already_running)
            bmp != null -> com.abrah.nightmare.ui.upscaleRefusal(
                getApplication(), bmp.width, bmp.height,
                isClip = clipForImage(shown) != null, busyWith = upscalingResult,
            )
            else -> null
        }
        if (no != null) {
            say("upscale: $no", bad = true)
            toast(no)
            return
        }
        upscaleNodeSize = bmp?.let { it.width to it.height }
        upscaleNodePick = nodeId
        upscaleNodeOn = desk
    }
    /** ⚠ The flow [upscaleNodePick] is in: the chooser answers from a window of its own. */
    private var upscaleNodeOn: FlowDesk? = null
    fun cancelUpscaleNode() { upscaleNodePick = null; upscaleNodeOn = null }

    /** ⭐⭐⭐ **Upscale what an output node is showing** (2026-09-22): the chooser's pick, on the picture that is there. */
    fun upscaleFromNode(nodeId: String, upscalerId: String, scale: Int = UpscaleNode.NATIVE_SCALE, creativity: Int = UpscalerChoice.CREATIVITY): Unit = on(upscaleNodeOn ?: desk) {
        upscaleNodePick = null
        upscaleNodeOn = null
        val node = canvas.workflow.graph.byId[nodeId] ?: return@on
        if (node.type != MediaOutputNode.name) {
            toast(text(R.string.upscale_output_checkbox))
            return@on
        }
        // ⭐⭐⭐ **It turns the node's own Upscale on**, with this upscaler and scale, and that is applied to the picture
        // that is there ([PostLooks]). ⚠ It used to pin the seed and Run again, because a new Run on a random seed made a
        // DIFFERENT picture and enlarged that (2026-09-22); nothing upstream runs any more, so no seed is touched.
        val has = postLooks.of(nodeId) != null
        updateCanvas(
            canvas.setParams(
                nodeId,
                mapOf(
                    MediaOutputNode.UPSCALE to "true",
                    MediaOutputNode.UPSCALER to upscalerId,
                    MediaOutputNode.SCALE to "${scale}x",
                ) + if (UpscalerChoice.takesCreativity(getApplication(), upscalerId)) mapOf(MediaOutputNode.CREATIVITY to "$creativity") else emptyMap(),
            ),
        )
        if (!has) runCanvasOrBatch() else postLooks.enlarge(nodeId)
    }

    /**
     * ⭐⭐ A node's picture, described the way a kept result is — the SAME
     * dialog ([com.abrah.nightmare.ui.ResultInfoDialog]) over the LIVE graph.
     *
     * ⚠ Asked for 2026-09-22: the output viewer had no ⓘ where Results has one.
     */
    fun detailsOfNode(nodeId: String, leaving: Boolean = false): List<Pair<String, String>> =
        // ⚠ The picture this node is SHOWING, for the Output line. `previews`
        // holds the id and its aspect, and the store knows the pixels.
        detailsOf(nodeId, canvas.rendered[nodeId] ?: canvas.previews[nodeId]?.first, canvas.videos[nodeId], leaving)

    /** ⭐ …of the picture [shown] that [nodeId] shows, or showed: the Chat's older ones. */
    private fun detailsOf(nodeId: String, shown: String?, clip: String?, leaving: Boolean = false): List<Pair<String, String>> {
        // ⚠ The flow that MADE that picture ([flowBehind]), not the canvas as edited since: the prompt typed after the
        // Run is not this picture's.
        val g = graphBehind(shown, nodeId)
        val bmp = shown?.let { imageFor(it) }
        // ⭐ A look enlarged after the Run: this node's time is that upscale's ([upscaleLook]), not the Run's pass-through.
        // ⚠ None when it is not known (read from the cache): the pass-through's few ms are not the upscale's.
        // ⭐ …and the whole flow is the Run's plus that upscale, once ([shownTimes]).
        val look = upscaledLook(nodeId, shown)
        val took = tookOf(nodeId, shown)
        val t = lookTimes(took.times, nodeId, look)
        return detailsOfGraph(
            g, nodeId,
            width = bmp?.width ?: 0,
            height = bmp?.height ?: 0,
            times = { id -> t[id] },
            ranOn = took.ranOn,
            fixed = fixedFor(shown, g),
            clip = clip?.let(::clipLengthOf),
            leaving = leaving,
            triangles = clip?.let(::trianglesOf),
        ) { id -> seedOf(g, id, nodeId, shown) }.let { madeElsewhere(it, com.abrah.nightmare.canvas.ResultNotes.madeWith(took.ranOn)) }
    }

    /**
     * ⭐ What a picture took (each node's ms, the whole flow's under [TOTAL_MS_KEY]) and where its samplers ran. [seed]: the one
     * its item in Results was kept with, for a picture opened from there. [here]: made in this session and kept by [aRunStarts], not opened from Results.
     */
    private class Took(val times: Map<String, Long>, val ranOn: Map<String, String>, val seed: String? = null, val here: Boolean = false)

    /** ⭐ A picture opened from Results ([showResultOnOutput]) to its item's own [Took], until a Run makes that picture here. */
    private val openedTook = HashMap<String, Took>()

    /**
     * ⭐⭐ What the picture [imageId] on [nodeId] took, before a look on it is counted ([lookTimes]). ⚠⚠ The session's last Run only
     * when that Run made it: Info on the canvas, and the info inside a picture saved from it, gave a picture opened from
     * Results the times of whatever ran last (1.6.485 and before).
     */
    private fun tookOf(nodeId: String?, imageId: String?): Took = (openedOf(nodeId, imageId) ?: Took(shownTimes(nodeMs.toMap(), lastRunMs?.takeIf { ranWhole(nodeId, imageId) }, null, false, null), nodeRanOn.toMap()))
        .let { t ->
            // ⚠ A look on a picture opened from Results: what was done to that one alone is not all of it.
            val own = openedTook[imageId] === t || chatTook[imageId] === t || imageId == null
            Took(t.times, withPost(if (own) t.ranOn else t.ranOn - PostDone.KEY, imageId), t.seed)
        }

    /** ⭐ What Results says of the picture [imageId] on [nodeId], a look tried on it too. Null when a Run made it here. */
    private fun openedOf(nodeId: String?, imageId: String?): Took? =
        openedTook[nodeId?.let { postLooks.of(it) }?.takeIf { l -> l.items.any { it.imageId == imageId } }?.original?.imageId ?: imageId] ?: leftTook(imageId)

    /**
     * ⭐⭐ The lines of the last Run go, and with them the seed and times of the pictures it left on the canvas: those are kept first.
     * ⚠ A Run that was refused or failed leaves the picture where it is, and its Info had that Run's seed and "18ms" (1.6.501).
     */
    internal fun aRunStarts() {
        for ((node, shown) in canvas.previews) {
            val image = postLooks.of(node)?.takeIf { l -> l.items.any { it.imageId == shown.first } }?.original?.imageId ?: shown.first
            if (image in openedTook || image !in ranFlows) continue
            val took = tookOf(node, image)
            openedTook[image] = Took(took.times, took.ranOn, seedOf(flowBehind(image, node).graph, node, node, image), here = true)
        }
        canvasStatus.clear()
    }

    /**
     * ⭐ What a picture of the Chat took and its seed, from when its Output still showed it ([rememberForChat]). ⚠ Read only once no node shows
     * it: until then the canvas knows better, and after that the canvas's last Run is another picture's.
     */
    private val chatTook = object : LinkedHashMap<String, Took>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Took>?) = size > 256
    }

    /** A picture nobody knows the seed and times of any more. */
    private val nothingKnown = Took(emptyMap(), emptyMap())

    private fun leftTook(imageId: String?): Took? =
        chatTook[imageId]?.takeIf { canvas.previews.values.none { it.first == imageId } && canvas.rendered.values.none { it == imageId } }

    /** ⭐ [imageId] on Output [nodeId] goes into the Chat, whose icons work on it when the canvas has moved on. Main thread. */
    internal fun rememberForChat(nodeId: String, imageId: String) {
        chatTook[imageId] = tookWhole(nodeId, imageId)
    }

    /** ⭐ What the picture [imageId] on [nodeId] took, an enlargement after the Run counted, and its seed. */
    private fun tookWhole(nodeId: String, imageId: String): Took {
        val took = tookOf(nodeId, imageId)
        return Took(lookTimes(took.times, nodeId, upscaledLook(nodeId, imageId)), took.ranOn, seedOf(flowBehind(imageId, nodeId).graph, nodeId, nodeId, imageId), here = openedOf(nodeId, imageId)?.here ?: true)
    }

    /** ⭐ What the Chat's icons do on a picture no Output shows any more ([com.abrah.nightmare.canvas.ChatResult]). */
    val chatPictures = com.abrah.nightmare.canvas.ChatPictures(use = { p, act -> on(chatDesk) { useChatPicture(p, act) } }, drop = { p -> on(chatDesk) { dropChatPicture(p) } },
        remove = { agent.remove(it) }, details = { p -> on(chatDesk) { detailsOf(p.node.orEmpty(), p.image, p.clip) } },
        seed = { p -> on(chatDesk) { p.image?.let { seedOf(flowBehind(it, p.node).graph, p.node.orEmpty(), p.node, it) } } }, openFlow = ::openChatFlow)

    /**
     * ⭐ [p]'s pixels back in the store under its own id, from the Chat's file, then [act] on it. ⚠ A picture whose flow this session has
     * forgotten and Results does not hold is not used: kept or saved, it would carry the flow that is on the canvas now.
     */
    private fun useChatPicture(p: com.abrah.nightmare.agent.ChatItem.Picture, act: (String) -> Unit) {
        val id = p.image ?: return
        val known = ranFlows[id] != null
        val pixels = ops.images.get(id) != null
        val item = kept.firstOrNull { it.imageId == id }
        // ⚠ The app was closed since: what its item says, or nothing. The Chat's last Run, which would be asked otherwise, made another picture.
        if (chatTook[id].let { it == null || it === nothingKnown }) chatTook[id] = item?.let { Took(it.times, com.abrah.nightmare.canvas.ResultNotes.ranOnOf(it), it.seed) } ?: nothingKnown
        if (known && pixels) return act(id)
        // ⭐ [ranFlows] holds 64: after that the flow is the one Results kept with the picture, filed again for every reader ([flowBehind]).
        // ⭐ …or the one the Chat filed, which is there after the app was closed too.
        val held = if (known) null else item
        viewModelScope.launch {
            val (flow, bmp) = withContext(Dispatchers.IO) {
                (if (known) null else held?.let { results.flow(it.id)?.workflow } ?: runCatching { chatStore.load(com.abrah.nightmare.agent.ChatStore.flowName(p.path))?.workflow }.getOrNull()) to if (pixels) null else runCatching { android.graphics.BitmapFactory.decodeFile(p.path) }.getOrNull()
            }
            if ((!known && flow == null) || (!pixels && bmp == null)) return@launch toast(text(R.string.run_picture_not_in_memory))
            if (flow != null) { ranFlows[id] = flow; held?.let { ranFixed[id] = it.fixedPrompts } }
            if (bmp != null) ops.images.put(bmp, id = id)
            act(id)
        }
    }

    private val chatFlowsFiled = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** ⭐ [useChatPicture]'s flow for after a restart ([com.abrah.nightmare.agent.ChatStore.flowName]), once for each picture. */
    internal fun fileChatFlow(p: com.abrah.nightmare.agent.ChatItem.Picture) {
        val flow = p.image?.let { ranFlows[it] } ?: return
        val name = com.abrah.nightmare.agent.ChatStore.flowName(p.path)
        if (!chatFlowsFiled.add(name)) return
        val types = typesFor(flow.graph)
        viewModelScope.launch(Dispatchers.IO) { runCatching { chatStore.save(name, flow, types) }.onFailure { chatFlowsFiled -= name; android.util.Log.w("Harness", "a chat picture's flow was not filed: $it") } }
    }

    /** ⭐ The bin on such a picture: out of the Chat, and autosave's copy out of Results, as [clearOutput] has it. */
    /**
     * ⭐ "Open flow" on a picture of the Chat: the flow that made it, in Default, with the picture on its Output (Abraham, 2027-01-01). The flow that
     * was open there is kept as its draft ([guardedOpen]); the Chat's own is not touched.
     */
    fun openChatFlow(p: com.abrah.nightmare.agent.ChatItem.Picture): Unit = on(chatDesk) {
        useChatPicture(p) { id ->
            // ⚠ Asked of the Chat's side: over there the last Run is another flow's.
            val took = tookWhole(p.node.orEmpty(), id)
            on(openDesk) { openFlowBehind(id, p.clip, took) }
        }
    }

    private fun openFlowBehind(id: String, clip: String?, took: Took) {
        if (renderingNow) return toast(text(R.string.flow_busy_rendering))
        val made = ranFlows[id] ?: return
        // ⭐ In Results too: the one way a flow opens from there.
        val item = kept.firstOrNull { it.imageId == id }
        if (item != null) openResultFlow(item.id)
        else {
            val name = made.graph.nodes.firstOrNull { it.type == "core.prompt" }?.params?.get("text")?.take(24)?.trim()?.ifBlank { null } ?: text(R.string.agent_title)
            guardedOpen(name) {
                openWorkflow(made.copy(positions = com.abrah.nightmare.canvas.layoutAtRecipeOrigin(made.positions)), null)
                openedResultName = name
                val out = canvas.workflow.graph.nodes.firstOrNull { it.type == MediaOutputNode.name }
                val bmp = ops.images.get(id)
                openedTook[id] = took
                if (out != null && bmp != null) canvas = canvas.copy(
                    previews = canvas.previews + (out.id to (id to bmp.width.toFloat() / bmp.height.coerceAtLeast(1))),
                    videos = if (clip != null) canvas.videos + (out.id to clip) else canvas.videos,
                    openedSeeds = took.seed?.let { canvas.openedSeeds + (id to it) } ?: canvas.openedSeeds,
                )
            }
        }
        showView(MainView.NODES)
    }

    /** ⭐ "Send flow to Chat": the Chat gets a copy of the open flow for its own, and shows. ⚠ Not under a turn or a Run of its own. */
    fun sendFlowToChat() {
        if (agent.busy || rendersOn(chatDesk)) return toast(text(R.string.send_flow_chat_busy))
        openForAgent(openDesk.canvas.workflow, openDesk.recipeId)
        showView(MainView.AGENT)
    }

    private fun dropChatPicture(p: com.abrah.nightmare.agent.ChatItem.Picture) {
        val id = p.image ?: return
        kept.filter { it.auto && !it.favourite && it.id !in fromResults && it.imageId == id }.map { it.id }.takeIf { it.isNotEmpty() }?.let { dropResults(it, autosaved = true) }
        agent.remove(id)
    }

    /**
     * ⭐ The seed the picture [imageId] on [nodeId] was made with, asked for sampler [id] of [g], the flow that made it. A seed the
     * flow holds is that one. ⚠⚠ A random one is only in its Run's own line ([canvasStatus]), and a picture opened from Results has
     * no Run here: its Info said "Seed: 0", and a file saved from its node could not make it again. Its item knows. ⚠ The line is
     * not asked for such a picture at all: a Run tried since that failed or was stopped has rolled a seed of its own.
     */
    private fun seedOf(g: Graph, id: String, nodeId: String?, imageId: String?, among: Set<String>? = null): String? {
        val opened = openedOf(nodeId, imageId) ?: return com.abrah.nightmare.canvas.seedFor(g, id, among) { canvasStatus[it]?.detail }
        // ⚠ An item knows one seed, its nearest sampler's: a clip's is not that of the picture it was made from.
        fun sampler(of: Set<String>?) = com.abrah.nightmare.canvas.samplerFor(g, id, of)
        return com.abrah.nightmare.canvas.seedFor(g, id, among) ?: opened.seed.takeIf { sampler(among) == sampler(null) }
    }

    /**
     * ⭐ The seed that made the picture node [nodeId] shows, as its Info gives it; null with no picture or no known seed. [among]: of the
     * nearest sampler of these types, so in a flow that makes a picture and then a clip from it, the picture's.
     */
    internal fun seedShownOn(nodeId: String, among: Set<String>? = null): String? {
        val shown = canvas.rendered[nodeId] ?: canvas.previews[nodeId]?.first ?: return null
        return seedOf(flowBehind(shown, nodeId).graph, nodeId, nodeId, shown, among)
    }

    /** ⭐ The look [imageId] on Output [nodeId] when it was enlarged after the Run ([Look.upscaled]), or null. */
    private fun upscaledLook(nodeId: String?, imageId: String?): Look? =
        if (nodeId == null || imageId == null) null
        else postLooks.of(nodeId)?.items?.firstOrNull { it.imageId == imageId }?.takeIf { it.upscaled }


    // ---- a flow naming a model that is not here -----------------------------

    /**
     * ⭐⭐ The download a Run is waiting on — asked in a popup ON THE CANVAS
     * instead of failing with "open Models and download it" (the user's call,
     * 2026-09-17).
     *
     * ⚠⚠ EVERY kind of model a flow can need, not only checkpoints: a deleted
     * segmenter ran straight past this and failed later by name, which is the
     * failure the popup exists to replace (reported 2026-09-17).
     */
    sealed interface MissingModel {
        val label: String
        /** The id [installing] holds while this one downloads. */
        val installId: String

        /**
         * @param wanted the checkpoint id the flow names.
         * @param substitute true when [offer] is not [wanted] — an imported
         *   checkpoint has no download, so accepting also points the flow at [offer].
         */
        data class Checkpoint(
            val wanted: String,
            val offer: ModelSpec,
            val substitute: Boolean,
            /** ⭐ [offer] was on the phone when this was asked: "Use it for this flow?", and nothing to download ([useModelHere]). */
            val here: Boolean = false,
        ) : MissingModel {
            override val label get() = offer.label
            // ⚠ Never the id of a download when nothing is asked to be one.
            override val installId get() = if (here) "\u0000here" else offer.id
            /** What the person calls the missing one: a listed model's name, an import's own. */
            val wantedLabel: String get() = ModelCatalog.byId(wanted)?.label ?: wanted
        }

        data object Segment : MissingModel {
            override val label get() = com.abrah.nightmare.segment.Segmenter.LABEL
            override val installId get() = "\u0000segmenter"
        }

        /** ⚠ A different download to [Segment] — see `Parser.LABEL`. */
        data object Parse : MissingModel {
            override val label get() = com.abrah.nightmare.segment.Parser.LABEL
            override val installId get() = "parser-tool"
        }

        data class Upscale(val spec: UpscalerSpec) : MissingModel {
            override val label get() = spec.label
            override val installId get() = spec.id
        }

        /**
         * ⭐⭐ The FLUX.2 / Z-Image engine, missing while its WEIGHTS are here.
         *
         * ⚠ Only reachable for someone who installed a DiT model before
         * 1.5.502, when the engine shipped inside the APK: an app update
         * replaces the native library dir, so their 6.7 GB of weights outlived
         * the 22 MB that runs them. A fresh install never sees this — the
         * engine comes down with the model (`ModelInstaller.installOnce`).
         */
        data object Engine : MissingModel {
            override val label get() = com.abrah.nightmare.DitEngine.LABEL
            override val installId get() = "\u0000ditengine"
        }

        /** ⭐ A prompt's translation model (`docs/TRANSLATE.md`) — asked at the first tap. */
        data class Translate(val source: com.abrah.nightmare.PromptTranslate.Source) : MissingModel {
            override val label get() = source.name
            override val installId get() = source.installId
        }

        /** ⭐ One of the prompt's describe models (`docs/FLORENCE.md`) — asked at the first tap, like [Translate]. */
        data class Describe(
            val model: com.abrah.nightmare.DescribeModel,
            /** ⭐ Asked by Enhance, on the same model: the popup's words are Enhance's. */
            val forEnhance: Boolean = false,
            /** ⭐ Asked by the Chat ([offerChatModel]): its words. */
            val forChat: Boolean = false,
            /** ⭐ The sentence that says a picked model did not load here ([com.abrah.nightmare.vlm.VisionDescriber.DidNotLoad]). */
            val failed: String? = null,
            /** ⭐ Its report, behind the share icon. */
            val failedLog: String? = null,
            /** ⭐ Installed models Enhance may run on when picked, never by themselves ([com.abrah.nightmare.vlm.PromptSources.choices]). */
            val instead: List<PromptChoice> = emptyList(),
        ) : MissingModel {
            override val label get() = model.label
            override val installId get() = model.installId
        }

        /** ⭐ The dice's list for a model, asked at the first tap ([askPromptList]). [listed] null: the index is still being read.
         * [landed]: the list is here, and nobody was asked yet whether the prompt may go ([rollLanded]). */
        data class PromptList(val family: String, val listed: com.abrah.nightmare.PromptLists.Listed?, val landed: Boolean = false) : MissingModel {
            override val label get() = listed?.name ?: com.abrah.nightmare.PromptPacks.labelOf(family)
            // ⚠ Never [installing]'s: its download is its own ([com.abrah.nightmare.PromptListStore]).
            override val installId get() = "\u0000promptlist"
        }

        /**
         * ⭐ A Models, Tools download a node asked for ([com.abrah.nightmare.NeedsDownload]): the Pose
         * Detector, the Depth Estimator, a ControlNet or an IP-Adapter, by [key] (the user's call, 2026-10-16).
         */
        data class Tool(val key: String, override val label: String) : MissingModel {
            override val installId get() = when (key) {
                com.abrah.nightmare.NeedsDownload.POSE -> "pose-tool"
                com.abrah.nightmare.NeedsDownload.DEPTH -> "depth-tool"
                com.abrah.nightmare.NeedsDownload.DETAILER -> "detailer-tool"
                com.abrah.nightmare.NeedsDownload.LIVEPORTRAIT -> "liveportrait-tool"
                com.abrah.nightmare.NeedsDownload.INTERP -> "interp-tool"
                com.abrah.nightmare.NeedsDownload.WHOLE_BODY, com.abrah.nightmare.NeedsDownload.WHOLE_BODY_PICTURE -> "wholebody-tool"
                com.abrah.nightmare.NeedsDownload.SNAPREF -> "snapref-tool"
                com.abrah.nightmare.NeedsDownload.SNAPREF_MOSS -> "snapref-moss-tool"
                com.abrah.nightmare.NeedsDownload.CUTOUT -> "cutout-tool"
                com.abrah.nightmare.NeedsDownload.OBJECT -> "trellis-tool"
                com.abrah.nightmare.NeedsDownload.MUSIC -> "music-tool"
                com.abrah.nightmare.NeedsDownload.MUSIC_XL -> "music-xl-tool"
                com.abrah.nightmare.NeedsDownload.MUSIC_YUE -> "music-yue-tool"
                com.abrah.nightmare.NeedsDownload.MUSIC_YUE_VAE -> "music-yue-vae-tool"
                com.abrah.nightmare.NeedsDownload.MUSIC_FLASH -> "music-flash-tool"
                com.abrah.nightmare.NeedsDownload.MUSIC_COVER -> "music-cover-tool"
                com.abrah.nightmare.NeedsDownload.MUSIC_ENGINE -> "music-engine-tool"
                com.abrah.nightmare.NeedsDownload.MUSIC_FLASH_ENGINE -> "music-flash-engine-tool"
                com.abrah.nightmare.NeedsDownload.FILTER -> "filter-tool"
                else -> "cn-tool-$key"
            }
        }
    }

    // ---- the dice's prompt lists ([PromptLists]) ----------------------------

    /** The box a dice was tapped in before its model's list was here: rolled when the list lands, as [pendingTranslation]. */
    private var pendingRoll: Triple<String, String, (String) -> Unit>? = null

    val promptLists = com.abrah.nightmare.PromptListStore(
        app, viewModelScope,
        onLanded = { pack -> say("installed the prompt list for ${pack.family}"); worked("prompt list"); rollLanded(pack) },
        onFailed = { family, why, quiet ->
            // ⚠ Nobody asked for it, but a dice was tapped since and waits: said.
            val waits = pendingRoll?.second == family && (missingModel as? MissingModel.PromptList)?.family != family
            // ⚠ With the popup open the roll still waits: Download is in it again.
            if ((missingModel as? MissingModel.PromptList)?.family != family && pendingRoll?.second == family) pendingRoll = null
            // ⚠ A report shows the last failure: one nobody saw would stand there for the one he reports.
            if (why != null && (!quiet || waits)) failed("prompt list", whyFailed(why), why)
        },
    )

    /** ⚠ One object for good: a new one each frame would redraw the whole canvas. */
    internal val promptRolls = com.abrah.nightmare.canvas.PromptRolls(::askPromptList, ::needPromptList) { promptLists.look() }

    /** ⭐ The dice without a list: the download popup, with the list's size from the index, which is read first where none was kept. */
    private fun askPromptList(node: String, family: String, done: (String) -> Unit) {
        needPromptList(family)
        pendingRoll = Triple(node, family, done)
    }

    /** ⭐ …and with nothing to write when it lands: a timed run rolls by itself ([TimedRun.dice]). */
    private fun needPromptList(family: String) {
        pendingRoll = null
        val m = MissingModel.PromptList(family, promptLists.listed(family))
        missingModel = m
        if (m.listed == null) promptLists.look { got ->
            // ⚠ Cancelled, or another popup since.
            if (missingModel != m) return@look
            val listed = promptLists.listed(family)
            missingModel = listed?.let { m.copy(listed = it) }
            if (listed == null) {
                pendingRoll = null
                val why = got.exceptionOrNull() ?: java.io.IOException("no prompt list for ${m.label}")
                failed("prompt list", whyFailed(why), why)
            }
        }
    }

    private fun rollLanded(pack: com.abrah.nightmare.PromptPacks.Pack) {
        val shown = (missingModel as? MissingModel.PromptList)?.family == pack.family
        if (shown) missingModel = null
        val (node, _, done) = pendingRoll?.takeIf { it.second == pack.family } ?: return
        // ⚠ Another flow or model since: no dice there now, or another one's.
        val graph = canvas.workflow.graph
        if (com.abrah.nightmare.PromptPacks.diceFor(graph, node)?.family != pack.family) { pendingRoll = null; return }
        // ⭐ It came by itself, or the box was empty when Download was pressed: asked now, in the same words as with a list here.
        // ⚠ Only in its window's place: hidden, he may be on another screen by now, and the next tap on the dice asks.
        if (rollTells()) {
            if (shown) missingModel = MissingModel.PromptList(pack.family, promptLists.listed(pack.family), landed = true) else pendingRoll = null
            return
        }
        pendingRoll = null
        val ctx = getApplication<Application>()
        val text = com.abrah.nightmare.PromptPacks.roll(ctx, pack)
        com.abrah.nightmare.PromptPacks.note(ctx, node, graph.byId[node]?.params?.get("prompt").orEmpty(), text)
        editCanvas { s -> s.setParam(node, "prompt", text) }
        done(text)
    }

    /** ⭐ Whether the dice's download window also says that the prompt is replaced ([com.abrah.nightmare.PromptPacks.tells]). */
    internal fun rollTells(): Boolean = pendingRoll?.first
        ?.let { com.abrah.nightmare.PromptPacks.tells(getApplication(), canvas.workflow.graph.byId[it]?.params?.get("prompt").orEmpty()) } == true

    /** ⭐ Replace, in the window that came with the list ([rollLanded]). */
    fun replaceWithRoll() {
        val pack = (missingModel as? MissingModel.PromptList)?.family?.let { com.abrah.nightmare.PromptPacks.packs?.get(it) }
        com.abrah.nightmare.PromptPacks.told(getApplication())
        if (pack != null) rollLanded(pack) else dismissMissingModel()
    }

    /** ⭐ The random prompt the open flow began with, or null: none, or the flow was run ([openRecipeNow]). */
    private fun openRandom(): String? = com.abrah.nightmare.PromptPacks.startOf(getApplication())

    /** ⭐ What a change to [spec] writes over a prompt that says [now]: its starter prompt, but a random one stays on its own family. */
    private fun starterFor(spec: ModelSpec, now: String?): String =
        now?.takeIf { com.abrah.nightmare.PromptPacks.nameOf(spec.family) == com.abrah.nightmare.PromptPacks.OPENS_RANDOM && it == openRandom() } ?: spec.starterPrompt

    /** ⭐ A Run begins: the prompt it is made with stays in its flow, also when the Run fails or is stopped. */
    internal fun keepRandomPrompt() {
        if (startsRandom()) com.abrah.nightmare.PromptPacks.ran(getApplication())
    }

    /** ⭐ Whether the open flow is one that opens with a random prompt while nobody touched it. */
    private fun startsRandom(): Boolean = draftRecipeId(draftKey) != null && opensRandom(canvas.workflow.graph) != null

    /** ⭐ …and what makes it the person's without an edit of the graph: a Run, a node moved or resized. */
    private fun ranOrMoved(): Boolean = com.abrah.nightmare.PromptPacks.wasRun(getApplication()) ||
        (startsRandom() && savedBaseline?.laidOutAs(canvas.workflow) == false)

    /** ⭐ The open flow is exactly what opening it gave, its random prompt too. ⚠ After a start of the app there is no baseline: built again. */
    private fun asItOpened(): Boolean {
        val random = openRandom() ?: return false
        if (savedBaseline != null) return !activeFlow.dirty
        val fresh = com.abrah.nightmare.canvas.RECIPES.firstOrNull { it.id == draftRecipeId(draftKey) }?.let { r -> runCatching { r.build().graph }.getOrNull() } ?: return false
        return opensRandom(fresh)?.let { fresh.withParam(it, "prompt", random) } == canvas.workflow.graph
    }

    /** ⭐ The prompt node of a flow that opens with a random prompt: one where the dice shows, of the family that does. Null: none. */
    private fun opensRandom(graph: Graph): String? = graph.nodes.singleOrNull { it.type == PromptNode.name }?.id
        ?.takeIf { com.abrah.nightmare.PromptPacks.familyFor(graph, it, SelectedModel.spec) == com.abrah.nightmare.PromptPacks.OPENS_RANDOM }

    /** ⭐ The random prompt a flow opens with. ⚠ Null, no list yet: it opens as ever, and the list comes for the next time. */
    private fun randomPrompt(): String? {
        val packs = com.abrah.nightmare.PromptPacks
        val family = packs.OPENS_RANDOM
        val pack = packs.packs?.get(family)
        if (pack == null && ModelCatalog.installedIds.any { packs.nameOf(ModelCatalog.byId(it)?.family) == family }) promptLists.fetchQuietly(family)
        val text = pack?.let { packs.roll(getApplication(), it) }
        if (pack != null && packs.roundOver(getApplication(), pack)) promptLists.look()
        return text
    }

    fun installPromptList(family: String) {
        // ⚠ Only where the window said it: over an empty box it does not.
        if (missingModel is MissingModel.PromptList && rollTells()) com.abrah.nightmare.PromptPacks.told(getApplication())
        if (!promptLists.install(family)) toast(text(R.string.download_wait_for, com.abrah.nightmare.PromptPacks.labelOf(promptLists.downloading.orEmpty())))
    }

    /** ⭐ The popup's Cancel: the download it shows. */
    fun cancelMissingDownload() = if (missingModel is MissingModel.PromptList) promptLists.cancel() else cancelModelInstall()

    /** ⭐ [MissingModel.Tool] for a [com.abrah.nightmare.NeedsDownload.tool], named as Models, Tools names it. */
    private fun toolMissing(key: String): MissingModel.Tool = MissingModel.Tool(
        key,
        when (key) {
            com.abrah.nightmare.NeedsDownload.POSE -> com.abrah.nightmare.pose.PoseDetector.LABEL
            com.abrah.nightmare.NeedsDownload.DEPTH -> com.abrah.nightmare.pose.DepthEstimator.LABEL
            com.abrah.nightmare.NeedsDownload.DETAILER -> com.abrah.nightmare.detail.PartDetector.LABEL
            com.abrah.nightmare.NeedsDownload.LIVEPORTRAIT -> com.abrah.nightmare.portrait.LivePortrait.LABEL
            com.abrah.nightmare.NeedsDownload.INTERP -> com.abrah.nightmare.npu.FrameInterp.LABEL
            com.abrah.nightmare.NeedsDownload.WHOLE_BODY, com.abrah.nightmare.NeedsDownload.WHOLE_BODY_PICTURE -> com.abrah.nightmare.pose.WholeBodyPose.LABEL
            com.abrah.nightmare.NeedsDownload.SNAPREF -> com.abrah.nightmare.SnapRef.LABEL
            com.abrah.nightmare.NeedsDownload.SNAPREF_MOSS -> com.abrah.nightmare.MossSnapRef.LABEL
            com.abrah.nightmare.NeedsDownload.CUTOUT -> com.abrah.nightmare.segment.Cutout.LABEL
            com.abrah.nightmare.NeedsDownload.OBJECT -> com.abrah.nightmare.three.Trellis.LABEL
            com.abrah.nightmare.NeedsDownload.MUSIC -> text(R.string.music_tool_label)
            com.abrah.nightmare.NeedsDownload.MUSIC_XL -> com.abrah.nightmare.music.MusicModel.XL_LABEL
            com.abrah.nightmare.NeedsDownload.MUSIC_YUE -> com.abrah.nightmare.music.MusicModel.YUE_LABEL
            com.abrah.nightmare.NeedsDownload.MUSIC_YUE_VAE -> com.abrah.nightmare.music.MusicModel.YUE_VAE_LABEL
            com.abrah.nightmare.NeedsDownload.MUSIC_FLASH -> com.abrah.nightmare.music.MusicModel.FLASH_LABEL
            com.abrah.nightmare.NeedsDownload.MUSIC_COVER -> com.abrah.nightmare.music.MusicModel.COVER_LABEL
            com.abrah.nightmare.NeedsDownload.MUSIC_ENGINE, com.abrah.nightmare.NeedsDownload.MUSIC_FLASH_ENGINE -> musicEngineLabel(key)
            com.abrah.nightmare.NeedsDownload.FILTER -> com.abrah.nightmare.ContentFilter.LABEL
            else -> cnRows[key]?.label ?: key
        },
    )

    /** ⭐ [toolMissing], and the two tools that are a [MissingModel] of their own. */
    private fun missingFor(key: String): MissingModel = when (key) {
        com.abrah.nightmare.NeedsDownload.SEGMENTER -> MissingModel.Segment
        com.abrah.nightmare.NeedsDownload.PARSER -> MissingModel.Parse
        else -> toolMissing(key)
    }

    /** ⭐ A run that failed for want of a download: the popup, not only the error line. */
    private fun offerDownloadFor(r: GraphRun) {
        r.missing?.let { missingModel = missingFor(it) }
    }

    private var missingModelState by mutableStateOf<MissingModel?>(null)

    /** ⭐ The download popup's model. ⚠ Every assignment forgets [missingForKnob]: only [offerSwitchedOn] sets it. */
    var missingModel: MissingModel?
        get() = missingModelState
        internal set(value) {
            missingModelState = value
            missingForKnob = null
            missingOn = value?.let { desk }
            // ⭐ Audit V1-6: a popup about anything else ends the wait of a Results picture for the face model, or its
            // editor opened later over the canvas, when that other popup was answered.
            if (value != null && (value as? MissingModel.Tool)?.key != com.abrah.nightmare.NeedsDownload.LIVEPORTRAIT) pendingFaceEdit = null
        }

    /** ⭐ The flow [missingModel] was asked for: what its window answers is about that one. */
    private var missingOn: FlowDesk? = null

    /**
     * ⭐ The knob whose switching on asked for [missingModel], by its label; null for a Run's or a button's
     * ask. The popup then names the knob and ends on OK, not Run: nothing was run.
     */
    var missingForKnob by mutableStateOf<String?>(null)
        private set

    /**
     * ⭐⭐ The download offered the moment a knob that needs a model is switched ON (the user's call,
     * 2026-10-17: "consistent across app"), from every surface at once because every edit lands in
     * [editCanvas] or [updateCanvas]. Only a change from off to on asks: a flow opening with the knob
     * already on asks nothing, and the Run check ([modelsPresentOrAsk]) is still the backstop.
     * ⚠ Tap to select and Pick ask here and never block a Run that holds no taps or picks: the
     * 2026-09-22 rule (`docs/LEGACY.md` §9) was about a Run demanding it.
     */
    private fun offerSwitchedOn(before: Graph, after: Graph) {
        if (before === after || missingModel != null) return
        val ctx = getApplication<Application>()
        val old = before.byId
        // ⚠ A knob is ONE node's params changing. Opening a flow or swapping a recipe reuses node ids
        // ("3" was a prompt, is now a sampler with Hires fix on) and must not read as a switch.
        val edited = after.nodes.filter { n -> old[n.id]?.let { it.type == n.type && it.params != n.params } == true }
        if (edited.size != 1) return
        for (n in edited) {
            val o = old.getValue(n.id)
            fun on(name: String) = n.params[name] == "true" && o.params[name] != "true"
            fun label(name: String) = name.knobLabel(ctx)
            val d = com.abrah.nightmare.detail.Detailer
            val ask: Pair<String, MissingModel>? = when {
                (on(d.FIX_FACES) || on(d.FIX_HANDS)) && !com.abrah.nightmare.detail.PartDetector.isInstalled(ctx) ->
                    label(if (on(d.FIX_FACES)) d.FIX_FACES else d.FIX_HANDS) to toolMissing(com.abrah.nightmare.NeedsDownload.DETAILER)
                (on(SdSampler.HIRES) || on(SdSampler.ENLARGE)) && UpscalerChoice.auto() == null ->
                    defaultUpscaler()?.let { label(if (on(SdSampler.HIRES)) SdSampler.HIRES else SdSampler.ENLARGE) to MissingModel.Upscale(it) }
                on(MediaOutputNode.UPSCALE) -> UpscalerChoice.missing(ctx, MediaOutputNode.effectiveParams(n)[MediaOutputNode.UPSCALER].orEmpty())
                    ?.takeIf { it.buildFor(DeviceProbe.caps()) != null }
                    ?.let { label(MediaOutputNode.UPSCALE) to MissingModel.Upscale(it) }
                (on(SdSampler.TAP_SELECT) || on(com.abrah.nightmare.AddObjects.ENABLE)) &&
                    !com.abrah.nightmare.segment.Segmenter.isInstalled(ctx) ->
                    label(if (on(SdSampler.TAP_SELECT)) SdSampler.TAP_SELECT else com.abrah.nightmare.AddObjects.ENABLE) to MissingModel.Segment
                on(com.abrah.nightmare.OwnBody.PARAM) && com.abrah.nightmare.OwnBody.missing(ctx) != null ->
                    label(com.abrah.nightmare.OwnBody.PARAM) to missingFor(com.abrah.nightmare.OwnBody.missing(ctx)!!)
                on(SdSampler.PICK_SELECT) && !com.abrah.nightmare.segment.Parser.isInstalled(ctx) ->
                    label(SdSampler.PICK_SELECT) to MissingModel.Parse
                n.type == com.abrah.nightmare.npu.WanFunNode.name &&
                    n.params[com.abrah.nightmare.npu.WanVideoNode.MOTION_MODE] != o.params[com.abrah.nightmare.npu.WanVideoNode.MOTION_MODE] &&
                    com.abrah.nightmare.npu.WanFun.Mode.of(n.params[com.abrah.nightmare.npu.WanVideoNode.MOTION_MODE]) == com.abrah.nightmare.npu.WanFun.Mode.POSE &&
                    !com.abrah.nightmare.pose.PoseDetector.isInstalled(ctx) ->
                    label(com.abrah.nightmare.npu.WanVideoNode.MOTION_MODE) to toolMissing(com.abrah.nightmare.NeedsDownload.POSE)
                // ⭐ Pose draws the whole body (DWPose): offered the moment Pose is chosen, as MoveNet is.
                n.type == com.abrah.nightmare.npu.WanFunNode.name &&
                    n.params[com.abrah.nightmare.npu.WanVideoNode.MOTION_MODE] != o.params[com.abrah.nightmare.npu.WanVideoNode.MOTION_MODE] &&
                    com.abrah.nightmare.npu.WanFun.Mode.of(n.params[com.abrah.nightmare.npu.WanVideoNode.MOTION_MODE]) == com.abrah.nightmare.npu.WanFun.Mode.POSE &&
                    !com.abrah.nightmare.pose.WholeBodyPose.isInstalled(ctx) ->
                    label(com.abrah.nightmare.npu.WanVideoNode.MOTION_MODE) to toolMissing(com.abrah.nightmare.NeedsDownload.WHOLE_BODY)
                n.type in com.abrah.nightmare.WAN_TYPES && on(com.abrah.nightmare.npu.WanVideoNode.SMOOTH) &&
                    com.abrah.nightmare.npu.FrameInterp.tierFor() != null && !com.abrah.nightmare.npu.FrameInterp.isInstalled(ctx) ->
                    label(com.abrah.nightmare.npu.WanVideoNode.SMOOTH) to toolMissing(com.abrah.nightmare.NeedsDownload.INTERP)
                else -> null
            }
            if (ask != null) {
                missingModel = ask.second
                missingForKnob = ask.first
                return
            }
        }
    }

    /** ⭐ The upscaler Hires fix and Enlarge offer: the first this phone has a build of, never the diffusion one, which they do not run. */
    private fun defaultUpscaler(): UpscalerSpec? =
        UpscaleSlot.entries.map { s -> UpscalerChoice.wanted(s).takeUnless { it.diffusion } ?: UpscalerChoice.builtIn(s) }.firstOrNull { it.buildFor(DeviceProbe.caps()) != null }

    /** ⭐ Bytes the download will cost, for the popup's sentence. */
    fun missingBytes(m: MissingModel): Long = when (m) {
        // ⭐ What the fetch will actually cost — only the missing files of a
        // damaged DiT package ([ModelSpec.fetchBytes]).
        is MissingModel.Checkpoint ->
            CustomModels.repairBytes(getApplication(), m.offer)
                ?: (m.offer.buildFor(DeviceProbe.caps()) ?: m.offer.best).let { m.offer.fetchBytes(getApplication(), it) }
        MissingModel.Segment -> com.abrah.nightmare.segment.Segmenter.BYTES
        MissingModel.Parse -> com.abrah.nightmare.segment.Parser.BYTES
        is MissingModel.Upscale -> m.spec.buildFor(DeviceProbe.caps())?.bytes ?: 0L
        MissingModel.Engine -> com.abrah.nightmare.DitEngine.BYTES
        is MissingModel.Translate -> m.source.bytes
        is MissingModel.Describe -> m.model.bytes
        is MissingModel.PromptList -> m.listed?.bytes ?: 0L
        is MissingModel.Tool -> when (m.key) {
            com.abrah.nightmare.NeedsDownload.POSE -> com.abrah.nightmare.pose.PoseDetector.BYTES
            com.abrah.nightmare.NeedsDownload.DEPTH -> com.abrah.nightmare.pose.DepthEstimator.BYTES
            com.abrah.nightmare.NeedsDownload.DETAILER -> com.abrah.nightmare.detail.PartDetector.BYTES
            com.abrah.nightmare.NeedsDownload.LIVEPORTRAIT -> com.abrah.nightmare.portrait.LivePortrait.BYTES
            com.abrah.nightmare.NeedsDownload.INTERP -> com.abrah.nightmare.npu.FrameInterp.BYTES
            com.abrah.nightmare.NeedsDownload.WHOLE_BODY, com.abrah.nightmare.NeedsDownload.WHOLE_BODY_PICTURE -> com.abrah.nightmare.pose.WholeBodyPose.missingBytes(getApplication())
            com.abrah.nightmare.NeedsDownload.SNAPREF -> com.abrah.nightmare.SnapRef.BYTES
            com.abrah.nightmare.NeedsDownload.SNAPREF_MOSS -> com.abrah.nightmare.MossSnapRef.BYTES
            com.abrah.nightmare.NeedsDownload.CUTOUT -> com.abrah.nightmare.segment.Cutout.BYTES
            com.abrah.nightmare.NeedsDownload.OBJECT -> com.abrah.nightmare.three.Trellis.missingBytes(getApplication())
            com.abrah.nightmare.NeedsDownload.MUSIC -> com.abrah.nightmare.music.MusicModel.bytes
            com.abrah.nightmare.NeedsDownload.MUSIC_XL -> com.abrah.nightmare.music.MusicModel.xlBytesNeeded(getApplication())
            com.abrah.nightmare.NeedsDownload.MUSIC_YUE -> com.abrah.nightmare.music.MusicModel.YUE_FILES.bytes
            com.abrah.nightmare.NeedsDownload.MUSIC_YUE_VAE -> com.abrah.nightmare.music.MusicModel.YUE_VAE_FILES.bytes
            com.abrah.nightmare.NeedsDownload.MUSIC_FLASH -> com.abrah.nightmare.music.MusicModel.FLASH_FILES.bytes
            com.abrah.nightmare.NeedsDownload.MUSIC_COVER -> com.abrah.nightmare.music.MusicModel.COVER_FILES.bytes
            com.abrah.nightmare.NeedsDownload.MUSIC_ENGINE -> com.abrah.nightmare.music.MusicEngine.music.bytes
            com.abrah.nightmare.NeedsDownload.MUSIC_FLASH_ENGINE -> com.abrah.nightmare.music.MusicEngine.FLASH_PACK.bytes
            com.abrah.nightmare.NeedsDownload.FILTER -> com.abrah.nightmare.ContentFilter.BYTES
            else -> cnRows[m.key]?.bytes ?: 0L
        }
    }

    /**
     * ⭐ The files a damaged built-in is missing — non-empty means the popup
     * offers a REPAIR and names them. Empty for a model never downloaded.
     */
    fun repairOf(m: MissingModel): List<String> {
        val ctx = getApplication<Application>()
        val c = m as? MissingModel.Checkpoint ?: return emptyList()
        if (c.substitute || !c.offer.partial(ctx) || unfinishedOf(m)) return emptyList()
        return c.offer.missing(ctx)
    }

    /** ⭐ Whether the popup's model is a download that was stopped: "Go on", never a repair. ⚠ An import's repair stays one. */
    fun unfinishedOf(m: MissingModel): Boolean {
        val c = m as? MissingModel.Checkpoint ?: return false
        if (c.substitute || c.offer.isCustom) return false
        return c.offer.unfinished(getApplication(), c.offer.buildFor(DeviceProbe.caps()))
    }

    /** ⭐ The download's progress, for the popup. Null when not fetching it. */
    val missingProgress: ModelInstaller.Progress?
        get() = missingModel?.let { m ->
            if (m is MissingModel.PromptList) promptLists.progressOf(m.family) ?: ModelInstaller.Progress("connecting", 0, 0).takeIf { m.listed == null }
            else if (installing == m.installId) installProgress else null
        }

    /** ⭐ Whether it is on the phone now — the popup turns into Run. */
    val missingInstalled: Boolean
        get() = when (val m = missingModel) {
            null -> false
            // ⭐ Audit V1-3: a video model's row is in [wanRows], and a hidden model has no row at all: the popup went
            // back to Download (0 MB) when either had landed. No row: the disk answers.
            // ⚠ [MissingModel.Checkpoint.here] was never a download: it said "X is ready", and its Run asked the same again.
            is MissingModel.Checkpoint -> !m.here && ((modelRows + wanRows).firstOrNull { it.spec.id == m.offer.id }?.installed
                ?: m.offer.installed(getApplication()))
            MissingModel.Segment -> segmenterRow?.installed == true
            MissingModel.Parse -> parserRow?.installed == true
            is MissingModel.Upscale -> upscalerRows.any { it.spec.id == m.spec.id && it.installed }
            MissingModel.Engine -> com.abrah.nightmare.DitEngine.installed
            is MissingModel.Translate -> translateRows[m.source]?.installed == true
            // ⚠ The engine alone ([com.abrah.nightmare.vlm.VlmEngineModel], TG-009) has no Tools row: the model answers.
            is MissingModel.Describe -> describeRows[m.model]?.installed ?: m.model.installed
            // ⚠ It closes by itself with the roll ([rollLanded]).
            is MissingModel.PromptList -> false
            is MissingModel.Tool -> when (m.key) {
                com.abrah.nightmare.NeedsDownload.POSE -> poseRow?.installed == true
                com.abrah.nightmare.NeedsDownload.DEPTH -> depthRow?.installed == true
                com.abrah.nightmare.NeedsDownload.DETAILER -> detailerRow?.installed == true
                com.abrah.nightmare.NeedsDownload.LIVEPORTRAIT -> livePortraitRow?.installed == true
                com.abrah.nightmare.NeedsDownload.INTERP -> interpRow?.installed == true
                // ⭐ Motion transfer runs without the finder, so its popup does not wait for it. ⚠ The row is read so the popup redraws.
                com.abrah.nightmare.NeedsDownload.WHOLE_BODY -> wholeBodyRow != null && com.abrah.nightmare.pose.WholeBodyPose.installed
                com.abrah.nightmare.NeedsDownload.WHOLE_BODY_PICTURE -> wholeBodyRow?.installed == true
                com.abrah.nightmare.NeedsDownload.SNAPREF -> snapRefRow?.installed == true && com.abrah.nightmare.SnapRef.installedForTwo
                com.abrah.nightmare.NeedsDownload.SNAPREF_MOSS -> mossSnapRefRow?.installed == true
                com.abrah.nightmare.NeedsDownload.CUTOUT -> cutoutRow?.installed == true
                com.abrah.nightmare.NeedsDownload.OBJECT -> trellisRow?.installed == true
                com.abrah.nightmare.NeedsDownload.MUSIC -> musicRow?.installed == true
                com.abrah.nightmare.NeedsDownload.MUSIC_XL -> musicXlRow?.installed == true
                com.abrah.nightmare.NeedsDownload.MUSIC_YUE -> musicYueRow?.installed == true
                // ⚠ No row of its own: the disk answers, once the download is over.
                com.abrah.nightmare.NeedsDownload.MUSIC_YUE_VAE ->
                    installing != MUSIC_YUE_VAE_INSTALL_ID && com.abrah.nightmare.music.MusicModel.isYueVaeInstalled(getApplication())
                com.abrah.nightmare.NeedsDownload.MUSIC_FLASH -> musicFlashRow?.installed == true
                com.abrah.nightmare.NeedsDownload.MUSIC_COVER -> musicCoverRow?.installed == true
                // ⚠ No row either: as the VAE's.
                com.abrah.nightmare.NeedsDownload.MUSIC_ENGINE -> installing != m.installId && com.abrah.nightmare.music.MusicEngine.isInstalled(getApplication())
                com.abrah.nightmare.NeedsDownload.MUSIC_FLASH_ENGINE -> installing != m.installId && com.abrah.nightmare.music.MusicEngine.isFlashInstalled(getApplication())
                com.abrah.nightmare.NeedsDownload.FILTER -> filterRow?.installed == true
                else -> cnRows[m.key]?.installed == true
            }
        }

    /** ⭐ What the last Run asked the person to download instead of rendering, or null. ⚠ Not [missingModel]: that may be an older popup, still open. */
    internal var runAskedFor: MissingModel? = null
        private set

    /** ⭐ What the last Run waits for the person to do ("generate: nothing masked..."), or null. ⚠ Not [runError]: nothing failed ([stopForPerson]). */
    internal var runWaits: String?
        get() = desk.runWaits
        private set(v) { desk.runWaits = v }

    /**
     * True when every model the canvas needs is here. Otherwise sets
     * [missingModel] for the FIRST that is not, and returns false.
     *
     * ⚠ Asked before the backend is touched: a launch against a missing
     * directory fails seconds later naming a path.
     */
    private fun modelsPresentOrAsk(): Boolean {
        runAskedFor = null
        if (firstMissingOrAsk()) return true
        // ⭐ What is missing is DOWNLOADING (a run beside a download, GitHub #68): say so, never offer it again.
        val m = missingModel
        if (m != null && m.installId == installing) {
            // ⭐ The popup, with its progress ([downloadShownAgain]); the chat gets the sentence, it has no use for a popup.
            if (!agentRunning) return false
            missingModel = null
            runError = text(R.string.run_download_named, m.label)
        } else runAskedFor = m
        return false
    }

    /**
     * ⭐ Run while the flow's own model is downloading: its popup again, with the progress, and Run in it once the model is
     * here. The line that stood on the canvas instead had no number. False, with nothing changed, when the flow waits for a
     * download that is not its own: that one is still named in the line.
     */
    private fun downloadShownAgain(): Boolean {
        if (agentRunning || missingModel != null) return false
        firstMissingOrAsk()
        if (missingModel?.installId == installing) return true
        missingModel = null
        return false
    }

    /**
     * ⭐ The download [n]'s ControlNet or IP-Adapter waits for, or null: the file, and the detector its photo needs. ⚠ A picture not in
     * memory yet is not judged here; the run still says it ([com.abrah.nightmare.SwapInputs.pictureOf]).
     */
    internal fun swapToolMissing(ctx: Application, n: Node, spec: ModelSpec): String? {
        if (!SdSampler.hasControlNet(n.type)) return null
        if (com.abrah.nightmare.AnimaPose.on(n)) return poseMissing()
        val p = com.abrah.nightmare.applyDefaults(nodeTypes[n.type]?.widgets.orEmpty(), n)
        val features = spec.featureSet ?: com.abrah.nightmare.ModelFeatures.defaultFor(spec.family)
        val swap = SdSampler.isSwapType(n.type)
        if (swap && com.abrah.nightmare.ModelFeatures.IP_ADAPTER in features && n.inputs["reference"] != null && p[SdSampler.IP_ADAPTER] != com.abrah.nightmare.IpAdapter.NONE &&
            com.abrah.nightmare.IpAdapter.supports(spec.dir(ctx))
        ) {
            val head = com.abrah.nightmare.IpAdapter.adapterFor(spec.family, p[SdSampler.IP_ADAPTER].orEmpty().ifBlank { com.abrah.nightmare.IpAdapter.PLUS })
            if (!com.abrah.nightmare.IpAdapter.isInstalled(ctx, head)) return com.abrah.nightmare.IpAdapter.rowKey(head)
        }
        val kind = p[SdSampler.CONTROLNET].orEmpty()
        if (kind !in com.abrah.nightmare.SwapInputs.kindsFor(spec.family) || (swap && com.abrah.nightmare.ModelFeatures.CONTROLNET !in features)) return null
        val id = ControlNetCatalog.idFor(spec.family, kind)
        // ⚠ No build for this chip: the run says so by name, and a download would not help.
        if (ControlNetCatalog.buildFor(id) == null) return null
        if (!ControlNetCatalog.isInstalled(ctx, id)) return id
        return detectorMissing(ctx, n, p)
    }

    /** ⭐ …and the detector [n]'s photo is read with, when it is not here. Null for a ready skeleton or depth map, which needs none. */
    internal fun detectorMissing(ctx: Application, n: Node, p: Map<String, String>): String? {
        val kind = p[SdSampler.CONTROLNET].orEmpty()
        val reader = when {
            kind == com.abrah.nightmare.SwapInputs.DEPTH -> com.abrah.nightmare.NeedsDownload.DEPTH.takeUnless { com.abrah.nightmare.pose.DepthEstimator.isInstalled(ctx) }
            kind != com.abrah.nightmare.SwapInputs.OPENPOSE -> null
            p[SdSampler.POSE_DETECTOR] == com.abrah.nightmare.SwapInputs.POSE_WHOLE -> com.abrah.nightmare.NeedsDownload.WHOLE_BODY_PICTURE.takeUnless { com.abrah.nightmare.pose.WholeBodyPose.isInstalled(ctx) }
            else -> com.abrah.nightmare.NeedsDownload.POSE.takeUnless { com.abrah.nightmare.pose.PoseDetector.isInstalled(ctx) }
        } ?: return null
        val port = if (n.inputs[SdSampler.CONTROL] != null) SdSampler.CONTROL else "image"
        val picture = canvas.pictureInto(n.id, nodeTypes, port)?.let { ops.images.get(it) } ?: return null
        return reader.takeUnless { com.abrah.nightmare.SwapInputs.isReady(kind, picture) }
    }

    /** ⭐ Ready poses drawn again for a changed size or shape ([com.abrah.nightmare.canvas.withPosesFitted]), so the tile shows what runs. */
    private fun fitPoses() {
        val g = canvas.workflow.graph
        if (posesFitting || g == posesTried) return
        if (g.nodes.none { it.type == LoadImageNode.name && com.abrah.nightmare.canvas.isReadyPose(it.params["uri"].orEmpty()) }) return
        posesTried = g
        posesFitting = true
        viewModelScope.launch {
            val fitted = withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    com.abrah.nightmare.canvas.withPosesFitted(g, nodeTypes) { pose, w, h -> com.abrah.nightmare.canvas.readyPosePicture(getApplication(), pose, w, h) }
                }.getOrDefault(g)
            }
            posesFitting = false
            // ⚠ Only the pictures' addresses, and only where the old one still stands: the person went on editing meanwhile.
            for (n in fitted.nodes) {
                val was = g.byId[n.id]?.params?.get("uri")
                val now = n.params["uri"] ?: continue
                if (now != was && canvas.workflow.graph.byId[n.id]?.params?.get("uri") == was) notByHand { editCanvas { it.setParam(n.id, "uri", now) } }
            }
        }
    }

    private var posesFitting: Boolean
        get() = desk.posesFitting
        set(v) { desk.posesFitting = v }
    private var posesTried: Graph?
        get() = desk.posesTried
        set(v) { desk.posesTried = v }

    /** Whether [spec] itself can be fetched here: a build for this chip, or an import's repair. */
    private fun hasOwnDownload(spec: ModelSpec?, caps: DeviceProbe.Caps): Boolean = when {
        spec == null -> false
        spec.isCustom -> CustomModels.repairBytes(getApplication(), spec) != null
        else -> spec.buildFor(caps) != null
    }

    /**
     * ⭐ The model on the phone a flow's [t] can run on in place of one that is not here, or null: the selected one, then [first], then
     * the list's order. MOSS at 50 steps comes last: nobody waits minutes for a model they did not pick.
     */
    private fun modelHereFor(t: SdSampler, first: ModelSpec?): ModelSpec? {
        val ctx = getApplication<Application>()
        val caps = DeviceProbe.caps()
        return ModelCatalog.all
            .filter { it.family == t.family && !it.matte && SdSampler.takes(t.inpaint, it, caps) }
            .filter { (it.isCustom || it.buildFor(caps) != null || it.keptHere(caps)) && !it.int8Blocked(caps) && !it.coresTooOld && it.installed(ctx) }
            .minByOrNull { if (it.id == SelectedModel.id) 0 else if (it.id == first?.id) 1 else if (it.id != com.abrah.nightmare.MossModes.FULL) 2 else 3 }
    }

    /**
     * ⭐ The popup's yes, for a model that is here and for one it downloads: every sampler naming the missing model gets [m]'s offer.
     * ⚠ The flow's own settings stay, but for what the offer cannot do (its sizes, its samplers) and for the numbers that were the
     * missing model's own: a flow of MOSS at 8 steps would ask 8 of a model made for 4.
     */
    private fun flowOnto(m: MissingModel.Checkpoint) {
        val to = m.offer
        val was = ModelCatalog.byId(m.wanted)
        editCanvas { s ->
            s.workflow.graph.nodes.fold(s) { acc, n ->
                val t = nodeTypes[n.type] as? SdSampler ?: return@fold acc
                val p = com.abrah.nightmare.applyDefaults(t.widgets, n)
                if (n.params["model"].orEmpty() != m.wanted && p["model"].orEmpty() != m.wanted) return@fold acc
                if (t.family != to.family || !SdSampler.takes(t.inpaint, to, DeviceProbe.caps())) return@fold acc
                val now = linkedMapOf("model" to to.id)
                if (was != null && p["steps"] == was.steps.toString() && p["cfg"]?.toDoubleOrNull() == was.cfg) {
                    now["steps"] = to.steps.toString()
                    now["cfg"] = to.cfg.toString()
                    if (p["scheduler"] == was.scheduler) now["scheduler"] = to.scheduler
                }
                if ((now["scheduler"] ?: p["scheduler"]) !in ModelCatalog.schedulersFor(to.family)) now["scheduler"] = to.scheduler
                // ⭐ A Fill model fills the hole whole, as everywhere else ([ModelSpec.fill]).
                if (to.fill && t.inpaint) now["denoise"] = "1.0"
                val w = p["width"]?.toIntOrNull()
                val h = p["height"]?.toIntOrNull()
                if (w != null && h != null) {
                    var size = ModelCatalog.keptSize(to, w, h)
                    // ⚠ …and an edit's own limit on this chip, or Run refuses it.
                    ModelCatalog.editMaxPixels(n.copy(params = p + now))?.takeIf { size.width.toLong() * size.height > it }
                        ?.let { size = ModelCatalog.ditFit(size.width.toFloat() / size.height, size, it) }
                    if (size.width != w || size.height != h) { now["width"] = size.width.toString(); now["height"] = size.height.toString() }
                }
                acc.setParams(n.id, now)
            }
        }
    }

    /** ⭐ Yes to "Use X for this flow?" ([MissingModel.Checkpoint.here]): the flow gets X ([flowOnto]) and runs. */
    fun useModelHere(): Unit = on(missingOn ?: desk) {
        val m = (missingModel as? MissingModel.Checkpoint)?.takeIf { it.here } ?: return@on
        flowOnto(m)
        runFromWindow()
    }

    /**
     * ⭐ The Chat's flow names a model that is not here (none was when it began, or it was deleted since): it takes the one a fresh starter flow
     * would, the selected, and where that one cannot run this flow another of its family, with nothing asked. Nothing fits: it asks, as ever.
     * ⚠ Not while its own is on its way.
     */
    private fun chatTakesAModelHere() {
        val ctx = getApplication<Application>()
        val id = modelsNamed(canvas.workflow).singleOrNull() ?: return
        val was = ModelCatalog.byId(id)
        if (was?.installed(ctx) == true || was in ModelCatalog.video || was?.matte == true || id == installing || id in downloadQueue || ModelStorage.strandedModel(ctx, id)) return
        val to = SelectedModel.spec
        notByHand {
            if (to.installed(ctx) && !to.matte && !to.fill && to !in ModelCatalog.video && listedOn(canvas.workflow.graph, nodeTypes, to) && keepsWires(canvas.workflow.graph, to)) retargetCanvas(to, SelectedModel.res)
            else {
                val sampler = canvas.workflow.graph.nodes.firstNotNullOfOrNull { nodeTypes[it.type] as? SdSampler } ?: return@notByHand
                modelHereFor(sampler, null)?.let { flowOnto(MissingModel.Checkpoint(id, it, substitute = true, here = true)) }
            }
        }
    }

    /** The checks behind [modelsPresentOrAsk]: sets [missingModel] for the first model not here. */
    private fun firstMissingOrAsk(): Boolean {
        val ctx = getApplication<Application>()
        // ⭐ A flow naming the one of a pair that is not here runs on the other ([ModelCatalog.hereInstead]), with nothing asked.
        canvas.workflow.graph.nodes.forEach { n ->
            n.params["model"]?.let { ModelCatalog.hereInstead(ctx, it) }?.let { here -> notByHand { editCanvas { it.setParam(n.id, "model", here) } } }
        }
        if (desk.chat) chatTakesAModelHere()
        val graph = asRun(canvas.workflow).graph
        val types = typesFor(graph)
        val caps = DeviceProbe.caps()
        // ⭐ The flow as it will run: a tool whose picture is empty is left out, so nothing is asked for it.
        for (n in skipEmptyPictures(graph).first.nodes) {
            val t = types[n.type] as? SdSampler ?: continue
            val id = com.abrah.nightmare.applyDefaults(t.widgets, n)["model"].orEmpty()
            val spec = ModelCatalog.byId(id)
            // ⭐ Said before anything loads or downloads: Qwen Image 2.1 Turbo on an 8s chip whose 8-bit unit is off or failed.
            if (spec?.int8Blocked(caps) == true) {
                runError = text(R.string.int8_blocked, spec.label)
                return false
            }
            // ⭐ Nor is an engine offered to cores no build of it runs on.
            if (spec?.coresTooOld == true) {
                runError = DitEngine.whyNotHere(ctx, spec.label)
                return false
            }
            if (spec != null && spec.installed(ctx)) {
                // ⭐⭐ Weights present is not "ready" for a DiT family: the
                // engine that runs them is a download too, and an app update
                // takes it away (`MissingModel.Engine`).
                if (spec.isDit && !com.abrah.nightmare.DitEngine.isInstalled(ctx)) {
                    missingModel = MissingModel.Engine
                    return false
                }
                // ⭐ A character reference ([com.abrah.nightmare.SnapRef]). ⚠ Not on a chip that cannot run it: the
                // node refuses there by name, and a download would not help.
                if (com.abrah.nightmare.SnapRef.asks(t.family, t.inpaint, n, caps, com.abrah.nightmare.SnapRef.isInstalledFor(ctx, t.family, t.inpaint, n))) {
                    missingModel = toolMissing(com.abrah.nightmare.SnapRef.tool(t.family))
                    return false
                }
                // ⭐ …and its ControlNet ([com.abrah.nightmare.AnimaControl]): before the launch, which takes the file.
                if (com.abrah.nightmare.AnimaControl.asks(t.family, n, caps, ControlNetCatalog.isInstalled(ctx, com.abrah.nightmare.AnimaControl.ID))) {
                    missingModel = toolMissing(com.abrah.nightmare.AnimaControl.ID)
                    return false
                }
                // ⭐ …or keeps a pose ([com.abrah.nightmare.AnimaPose]): its nets, and what reads the pose.
                if (com.abrah.nightmare.AnimaPose.asks(t.family, t.inpaint, n, caps, installed = false)) poseMissing()?.let {
                    missingModel = toolMissing(it)
                    return false
                }
                // ⭐ …and what a ControlNet or an IP-Adapter still needs on any model, before the start and not from inside the run.
                swapToolMissing(ctx, n, spec)?.let { missingModel = toolMissing(it); return false }
                // ⭐ …and what measures the person ([com.abrah.nightmare.OwnBody]), one after the other.
                if (com.abrah.nightmare.OwnBody.asks(t.family, t.inpaint, graph, n)) com.abrah.nightmare.OwnBody.missing(ctx)?.let {
                    missingModel = missingFor(it)
                    return false
                }
                continue
            }
            // ⚠⚠ A model half-way through a folder move is ON the phone: never
            // offer to download it again (the user's call, 2026-09-27).
            if (ModelStorage.strandedModel(ctx, id)) {
                runError = text(R.string.models_finish_move, spec?.label ?: id)
                return false
            }
            // ⭐ An import that lost a part is offered its own repair, not another model ([CustomModels.repair]).
            // ⭐ Not the Fast file, and not a model that is no longer offered: the 4-step one ([ModelCatalog.toDownload]). ⚠ A flow of the Fast
            // file follows it by itself on the next Run (above); one of another model is changed, and the popup says so.
            val instead = spec?.takeIf { !it.isCustom && !it.partial(ctx) }?.let { ModelCatalog.toDownload(it) }?.takeIf { it !== spec && it.buildFor(caps) != null }
            // ⭐ A model with no download of its own (an import made on another phone or deleted here, one no longer offered, one with no
            // build for this chip): another of its family that is on the phone comes before any download.
            if (if (instead != null) spec.fasterOf == null else !hasOwnDownload(spec, caps)) {
                modelHereFor(t, instead)?.let {
                    missingModel = MissingModel.Checkpoint(id, it, substitute = true, here = true)
                    return false
                }
            }
            if (instead != null) {
                missingModel = MissingModel.Checkpoint(id, instead, substitute = spec.fasterOf == null)
                return false
            }
            val offer = spec?.takeIf { hasOwnDownload(it, caps) }
                // ⚠ One this sampler can run on: Qwen Image Turbo on an 8s chip takes no picture, and offered for a mask it went round for ever.
                ?: ModelCatalog.all.firstOrNull { it.family == t.family && !it.isCustom && it.buildFor(caps) != null && !it.matte && SdSampler.takes(t.inpaint, it, caps) }
            // ⚠ Nothing of its family runs here and it is not on the phone: it went on, and the launch failed with "no model at …"
            // and a developer's advice (2026-12-26).
            if (offer == null) {
                // ⚠ The chip is the reason for a model of the list only: an import that is gone, or one this app never knew, may have run here.
                runError = if (id.isNotEmpty() && (spec == null || spec.isCustom)) text(R.string.model_not_here, spec?.label ?: id)
                    // ⭐ No Snapdragon: the reason and the way out, as the Flows page has it on its cards.
                    // ⚠ That way out is SDXL's: an edit flow of FLUX.2 runs with no import there.
                    else if (!caps.qualcomm) text(if (t.family == Family.SDXL) R.string.flow_no_npu_route else R.string.flow_no_snapdragon, caps.soc.ifEmpty { text(R.string.flow_this_chip) })
                    else (spec?.label ?: t.family.label) + ": " + text(R.string.cannot_run_it)
                return false
            }
            missingModel = MissingModel.Checkpoint(id, offer, substitute = offer.id != id)
            return false
        }
        com.abrah.nightmare.canvas.removedModel(graph.nodes)?.let { runError = text(R.string.flow_model_removed, it); return false }
        // ⭐ Wan video names no `model` param: its one model is [ModelCatalog.WAN22], and the
        // same popup offers it — then the engine, which ABI 106 brings for every DiT model.
        for (wan in graph.nodes.mapNotNull { com.abrah.nightmare.npu.WanVideoNode.specOf(it) }.distinct()) {
            // ⚠ Installed or not: past here the launch refuses it in English, and the run bar did not even show that.
            if (wan.int8VideoBlocked(caps)) {
                runError = text(R.string.wan_int8_blocked, DeviceProbe.chipName(caps.soc))
                return false
            }
            // ⭐ GitHub #219: no 8-bit route for this one, and this phone's fp16 failed its self-test. Installed or not, as above.
            if (wan.videoFp16Blocked(caps)) {
                runError = text(R.string.video_fp16_blocked, wan.label)
                return false
            }
            if (wan.coresTooOld) {
                runError = DitEngine.whyNotHere(ctx, wan.label)
                return false
            }
            if (!wan.installed(ctx)) {
                if (wan.buildFor(caps) == null) {
                    runError = com.abrah.nightmare.canvas.videoRefusal(wan, caps).let { text(it.res, *it.args.toTypedArray()) }
                    return false
                }
                missingModel = MissingModel.Checkpoint(wan.id, wan, substitute = false)
                return false
            }
            if (!com.abrah.nightmare.DitEngine.isInstalled(ctx)) {
                missingModel = MissingModel.Engine
                return false
            }
        }
        // ⭐ Motion transfer's Pose mode reads every frame with the Pose Detector: asked here, before a
        // backend launch, rather than failing after it (the user's ask, 2026-10-16).
        val posing = graph.nodes.any { n ->
            n.type == com.abrah.nightmare.npu.WanFunNode.name &&
                com.abrah.nightmare.npu.WanFun.Mode.of(
                    com.abrah.nightmare.npu.WanFunNode.effectiveParams(n)[com.abrah.nightmare.npu.WanVideoNode.MOTION_MODE]
                ) == com.abrah.nightmare.npu.WanFun.Mode.POSE
        }
        // ⭐ MoveNet also finds the person for the follow crop and the lined-up picture, in As is too.
        val tracking = posing || graph.nodes.any { n ->
            n.type == com.abrah.nightmare.npu.WanFunNode.name &&
                com.abrah.nightmare.npu.WanFunNode.effectiveParams(n).let { p ->
                    p[com.abrah.nightmare.npu.WanFun.FOLLOW] != "false" || p[com.abrah.nightmare.npu.WanFun.ALIGN] != "false"
                }
        }
        if (tracking && !com.abrah.nightmare.pose.PoseDetector.isInstalled(ctx)) {
            missingModel = toolMissing(com.abrah.nightmare.NeedsDownload.POSE)
            return false
        }
        // ⭐ Pose draws the whole body (DWPose, the user's "B", 2026-10-27).
        if (posing && !com.abrah.nightmare.pose.WholeBodyPose.isInstalled(ctx)) {
            missingModel = toolMissing(com.abrah.nightmare.NeedsDownload.WHOLE_BODY)
            return false
        }
        // ⭐ Music's weights, asked for before the run as every tool is: the chosen model's own ([MusicNode.downloadFor]).
        val musicNodes = graph.nodes.filter { it.type == com.abrah.nightmare.music.MusicNode.name }
        if (musicNodes.isNotEmpty()) {
            val m = com.abrah.nightmare.music.MusicModel
            val caps = DeviceProbe.caps()
            val ace = m.isInstalled(ctx)
            val xl = m.isXlInstalled(ctx)
            val yue = m.isYueInstalled(ctx)
            val yueVae = m.isYueVaeInstalled(ctx)
            val flash = m.isFlashInstalled(ctx)
            fun runs(model: String) = com.abrah.nightmare.music.MusicNode.runsOn(model, caps)
            val need = musicNodes.firstNotNullOfOrNull { n ->
                val model = com.abrah.nightmare.music.MusicNode.effectiveParams(n)[com.abrah.nightmare.music.MusicNode.MODEL]
                // ⚠ No 4.4 GB for a phone whose processor cannot run even ACE-Step: the run says so itself.
                if (!runs(model.orEmpty())) null else com.abrah.nightmare.music.MusicNode.downloadFor(
                    model,
                    ace, xl, yue, runs(com.abrah.nightmare.music.MusicNode.XL), flash, runs(com.abrah.nightmare.music.MusicNode.FLASH),
                    runs(com.abrah.nightmare.music.MusicNode.YUE), yueVae,
                )
            }
            if (need != null) {
                missingModel = toolMissing(need)
                return false
            }
        }
        // ⭐ Image to 3D's own model, then the background remover it starts with.
        val solid = graph.nodes.any { it.type == com.abrah.nightmare.three.ObjectNode.name }
        if (solid && !com.abrah.nightmare.three.SolidEngine.isReady(ctx)) {
            missingModel = toolMissing(com.abrah.nightmare.NeedsDownload.OBJECT)
            return false
        }
        // ⭐ Remove background's BiRefNet, asked before the run as every tool is.
        if ((solid || graph.nodes.any { it.type == com.abrah.nightmare.segment.CutoutNode.name }) && !com.abrah.nightmare.segment.Cutout.isInstalled(ctx)) {
            missingModel = toolMissing(com.abrah.nightmare.NeedsDownload.CUTOUT)
            return false
        }
        // ⭐ …and with Repaint on, Klein 4B and the face finder: asked before the object is made, never minutes into it.
        if (graph.nodes.any { com.abrah.nightmare.three.ObjectNode.repaints(graph, it, caps) }) {
            val klein = com.abrah.nightmare.three.ObjectBrush.spec
            missingModel = when {
                !klein.installed(ctx) -> MissingModel.Checkpoint(klein.id, klein, substitute = false)
                !com.abrah.nightmare.DitEngine.isInstalled(ctx) -> MissingModel.Engine
                !com.abrah.nightmare.detail.PartDetector.isInstalled(ctx) -> toolMissing(com.abrah.nightmare.NeedsDownload.DETAILER)
                else -> null
            }
            if (missingModel != null) return false
        }
        // ⭐ Smooth motion's IFRNet: asked here, as Pose is, so a clip is never rendered and then left unsmoothed.
        // ⚠ Not on a chip with no build: the run says so and keeps the clip's own rate.
        val smoothing = graph.nodes.any { n ->
            n.type in com.abrah.nightmare.WAN_TYPES && com.abrah.nightmare.npu.WanVideoNode.smooths(n)
        }
        if (smoothing && com.abrah.nightmare.npu.FrameInterp.tierFor() != null &&
            !com.abrah.nightmare.npu.FrameInterp.isInstalled(ctx)
        ) {
            missingModel = toolMissing(com.abrah.nightmare.NeedsDownload.INTERP)
            return false
        }
        // ⭐ Fix faces / Fix hands read the render with the detector: asked here, as Pose is, so a Run
        // never spends a render and then skips the fix.
        val detailing = graph.nodes.any { n -> (nodeTypes[n.type] as? com.abrah.nightmare.SdSampler)?.detailWanted(n) == true }
        if (detailing && !com.abrah.nightmare.detail.PartDetector.isInstalled(ctx)) {
            missingModel = toolMissing(com.abrah.nightmare.NeedsDownload.DETAILER)
            return false
        }
        // ⭐ Face edit with a slider moved needs LivePortrait: asked here too, before anything renders.
        val faceEditing = graph.nodes.any { n ->
            n.type == com.abrah.nightmare.portrait.AnimatePortraitNode.name ||
                (n.type == com.abrah.nightmare.portrait.FaceEditNode.name &&
                    com.abrah.nightmare.portrait.FaceEditNode.slidersOf(n).any { it != 0f })
        }
        if (faceEditing && !com.abrah.nightmare.portrait.LivePortrait.isInstalled(ctx)) {
            missingModel = toolMissing(com.abrah.nightmare.NeedsDownload.LIVEPORTRAIT)
            return false
        }
        // ⭐ Hires fix and Enlarge need an upscaler: asked here too, where they used to skip with a run-log
        // line nobody saw (2026-10-17).
        val enlarging = graph.nodes.any { n -> (nodeTypes[n.type] as? com.abrah.nightmare.SdSampler)?.upscalerWanted(n) == true }
        if (enlarging && UpscalerChoice.auto() == null) defaultUpscaler()?.let {
            missingModel = MissingModel.Upscale(it)
            return false
        }
        // ⭐⭐⭐ **The segmenter is demanded ONLY by a mask that was actually
        // TAPPED**, never by the feature being switched on.
        //
        // ⚠⚠⚠ Reported 2026-09-22: *"in inpaint flow even if i dont use tap
        // to segment and click run, i got window saying to download segment
        // model"*. The clause was `n.type == SelectObjectNode.name`, and the
        // Inpaint recipe wired one of those in by default — so every inpaint
        // Run demanded an 80 MB download for a tool the person had not touched.
        // The node is deleted now and the checkbox that replaced it must NOT
        // inherit the demand: ticking a tool is not using it.
        // ⚠ A mask holding taps is different — those taps are re-resolved at
        // render, so the model is genuinely needed and the popup is right.
        val needsSegmenter = graph.nodes.any { n ->
            n.type in com.abrah.nightmare.INPAINT_TYPES &&
                com.abrah.nightmare.MaskTaps.hasTaps(com.abrah.nightmare.MaskNode.stateOf(n))
        }
        if (needsSegmenter && !com.abrah.nightmare.segment.Segmenter.isInstalled(ctx)) {
            missingModel = MissingModel.Segment
            return false
        }
        // ⚠ Same rule as the taps above, and the same trap it warns about: a
        // TICKED checkbox demands nothing, a mask holding a Pick does.
        val needsParser = graph.nodes.any { n ->
            n.type in com.abrah.nightmare.INPAINT_TYPES &&
                com.abrah.nightmare.MaskTaps.hasPicks(com.abrah.nightmare.MaskNode.stateOf(n))
        }
        if (needsParser && !com.abrah.nightmare.segment.Parser.isInstalled(ctx)) {
            missingModel = MissingModel.Parse
            return false
        }
        // ⭐ Upscalers an OUTPUT node names — `image.upscale` is deleted, and the
        // checkbox that replaced it needs the same weights.
        for (n in graph.nodes.filter { MediaOutputNode.autoUpscales(it) }) {
            val id = MediaOutputNode.effectiveParams(n)[MediaOutputNode.UPSCALER].orEmpty()
            val spec = UpscalerChoice.missing(ctx, id) ?: continue
            if (spec.buildFor(caps) == null) continue
            missingModel = MissingModel.Upscale(spec)
            return false
        }
        return true
    }

    /** ⭐ Accept the popup: point the flow at a substitute if needed, and fetch. */
    fun downloadMissingModel() {
        // ⭐ Audit V1-5: during ANOTHER download the button did nothing for a tool (the installers return at once) and
        // toggled a checkpoint in and out of the queue with no sign. ⇒ A tool says what to wait for; a checkpoint is
        // only ever ADDED to the queue, and says what it starts after.
        (missingModel as? MissingModel.PromptList)?.let { return installPromptList(it.family) }
        val other = installing?.takeIf { it != missingModel?.installId }
        if (other != null && missingModel != null && missingModel !is MissingModel.Checkpoint) {
            toast(text(R.string.download_wait_for, downloadLabel(other)))
            return
        }
        when (val m = missingModel ?: return) {
            is MissingModel.Checkpoint -> {
                // ⚠ The flow that asked, and no more than that: what lands is for the whole app.
                if (m.substitute) on(missingOn ?: desk) { flowOnto(m) }
                if (other == null || m.offer.id !in downloadQueue) installModel(m.offer)
                if (other != null && m.offer.id in downloadQueue) {
                    toast(text(R.string.download_starts_after, m.offer.label, downloadLabel(other)))
                }
            }
            MissingModel.Segment -> installSegmenter()
            MissingModel.Parse -> installParser()
            is MissingModel.Upscale -> installUpscaler(m.spec)
            MissingModel.Engine -> installDitEngine()
            is MissingModel.Translate -> installTranslation(m.source)
            is MissingModel.Describe -> installDescribe(m.model)
            is MissingModel.PromptList -> Unit
            is MissingModel.Tool -> when (m.key) {
                com.abrah.nightmare.NeedsDownload.POSE -> installPose()
                com.abrah.nightmare.NeedsDownload.DEPTH -> installDepth()
                com.abrah.nightmare.NeedsDownload.DETAILER -> installDetailer()
                com.abrah.nightmare.NeedsDownload.LIVEPORTRAIT -> installLivePortrait()
                com.abrah.nightmare.NeedsDownload.INTERP -> installInterp()
                com.abrah.nightmare.NeedsDownload.WHOLE_BODY, com.abrah.nightmare.NeedsDownload.WHOLE_BODY_PICTURE -> installWholeBody()
                com.abrah.nightmare.NeedsDownload.SNAPREF -> installSnapRef()
                com.abrah.nightmare.NeedsDownload.SNAPREF_MOSS -> installMossSnapRef()
                com.abrah.nightmare.NeedsDownload.CUTOUT -> installCutout()
                com.abrah.nightmare.NeedsDownload.OBJECT -> installTrellis()
                com.abrah.nightmare.NeedsDownload.MUSIC -> installMusic()
                com.abrah.nightmare.NeedsDownload.MUSIC_XL -> installMusicXl()
                com.abrah.nightmare.NeedsDownload.MUSIC_YUE -> installMusicYue()
                com.abrah.nightmare.NeedsDownload.MUSIC_YUE_VAE -> installMusicYueVae()
                com.abrah.nightmare.NeedsDownload.MUSIC_FLASH -> installMusicFlash()
                com.abrah.nightmare.NeedsDownload.MUSIC_COVER -> installMusicCover()
                com.abrah.nightmare.NeedsDownload.MUSIC_ENGINE, com.abrah.nightmare.NeedsDownload.MUSIC_FLASH_ENGINE -> installMusicEngine(m)
                com.abrah.nightmare.NeedsDownload.FILTER -> installFilter()
                else -> installControlNet(m.key)
            }
        }
    }

    /** ⭐ A Results picture waiting on the face model ([askFaceModel]); opened when the download lands. */
    private var pendingFaceEdit: com.abrah.nightmare.canvas.Result? = null

    /** ⭐ The picture whose face editor opens now (the download popup's OK); MainActivity draws it. */
    var faceEditReady by mutableStateOf<com.abrah.nightmare.canvas.Result?>(null)
        private set

    fun faceEditShown() { faceEditReady = null }

    /**
     * ⭐ Audit V1-6: the face model landed with its popup hidden: the picture that asked for it opens now. With the
     * popup still open, its OK opens it ([dismissMissingModel]). Nothing opened it before, until some later popup.
     */
    internal fun faceModelLanded() {
        if ((missingModel as? MissingModel.Tool)?.key == com.abrah.nightmare.NeedsDownload.LIVEPORTRAIT) return
        pendingFaceEdit?.let { faceEditReady = it }
        pendingFaceEdit = null
    }

    /**
     * ⭐ Saved #8051 (the user, 2026-11-14: "load, ask to download"): Edit face on a Results picture with the face
     * model not on the phone asks for it here, rather than opening an editor that says "not installed" and sending
     * the person to Models, Tools. Installed, it loads by itself ([com.abrah.nightmare.portrait.LivePortrait.using]).
     * False: nothing to ask, open the editor.
     */
    fun askFaceModel(r: com.abrah.nightmare.canvas.Result): Boolean {
        if (com.abrah.nightmare.portrait.LivePortrait.isInstalled(getApplication())) return false
        pendingFaceEdit = r
        missingModel = toolMissing(com.abrah.nightmare.NeedsDownload.LIVEPORTRAIT)
        missingForKnob = text(R.string.face_edit_open)
        return true
    }

    fun dismissMissingModel(): Unit = on(missingOn ?: desk) {
        // ⚠ Not on Hide: the download goes on, and the window comes back for its Run.
        if (missingModel?.installId != installing) repaintWaits = null
        chatWish = null
        // ⭐ The face model landed for a Results picture: its editor opens now ([askFaceModel]). Hidden mid-download,
        // it still waits; Not now forgets it.
        pendingFaceEdit?.let { r ->
            val tool = toolMissing(com.abrah.nightmare.NeedsDownload.LIVEPORTRAIT).installId
            if (com.abrah.nightmare.portrait.LivePortrait.isInstalled(getApplication())) { faceEditReady = r; pendingFaceEdit = null }
            else if (installing != tool) pendingFaceEdit = null
        }
        // ⚠ A describe waiting on this popup will never run: say so, or the
        // prompt box's dialog spins on "Describing…" forever. ⚠ Not on Hide —
        // the download goes on and the describe still happens when it lands.
        (missingModel as? MissingModel.Describe)?.let { if (installing != it.installId) cancelPendingDescribe() }
        // ⚠ And a translation the same way: left pending, it fired whenever the model landed
        // later, on whatever node then had that id.
        (missingModel as? MissingModel.Translate)?.let { if (installing != it.installId) pendingTranslation = null }
        // ⚠ …and a roll, unless its list is on the way (Hide) and he agreed to it.
        (missingModel as? MissingModel.PromptList)?.let { if (promptLists.downloading != it.family || rollTells()) pendingRoll = null }
        // ⭐ Keep the person's body needs three tools: with one here, OK offers the next, so its switch is ready before the first Run.
        val knob = missingForKnob
        val next = if (missingInstalled && knob == com.abrah.nightmare.OwnBody.PARAM.knobLabel(getApplication())) com.abrah.nightmare.OwnBody.missing(getApplication()) else null
        missingModel = next?.let { missingFor(it) }
        if (next != null) missingForKnob = knob
    }

    // ---- the segmenter (docs/SEGMENTER.md) ---------------------------------

    /** ⭐ The Tools tab's one row. Shares the one-download latch, like the upscalers. */
    var segmenterRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val SEGMENTER_INSTALL_ID = MissingModel.Segment.installId

    fun refreshSegmenter() {
        val ctx = getApplication<Application>()
        val seg = com.abrah.nightmare.segment.Segmenter
        seg.refresh(ctx)
        segmenterRow = com.abrah.nightmare.ui.ToolRow(
            label = seg.LABEL,
            bytes = seg.BYTES,
            installed = seg.installed,
            onDisk = if (seg.installed) seg.bytesOnDisk(ctx) else 0L,
            progress = if (installing == SEGMENTER_INSTALL_ID) installProgress else null,
        )
    }

    fun installSegmenter() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        installing = SEGMENTER_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, com.abrah.nightmare.segment.Segmenter.BYTES)
        refreshSegmenter()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                com.abrah.nightmare.segment.Segmenter.install(
                    ctx,
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                )
                viewModelScope.launch {
                    say("installed ${com.abrah.nightmare.segment.Segmenter.LABEL}")
                    downloadSucceeded(com.abrah.nightmare.segment.Segmenter.LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(com.abrah.nightmare.segment.Segmenter.LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshSegmenter()
                }
            }
        }
    }

    // ---- the parser (docs/SEGMENTER.md §8) ---------------------------------

    /**
     * ⭐ The Tools tab's SECOND row. Shares the one-download latch with the
     * segmenter and the upscalers, so two cannot run at once.
     */
    var parserRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val PARSER_INSTALL_ID = MissingModel.Parse.installId

    fun refreshParser() {
        val ctx = getApplication<Application>()
        val par = com.abrah.nightmare.segment.Parser
        par.refresh(ctx)
        parserRow = com.abrah.nightmare.ui.ToolRow(
            label = par.LABEL,
            bytes = par.BYTES,
            installed = par.installed,
            onDisk = if (par.installed) par.bytesOnDisk(ctx) else 0L,
            progress = if (installing == PARSER_INSTALL_ID) installProgress else null,
        )
    }

    fun installParser() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        installing = PARSER_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, com.abrah.nightmare.segment.Parser.BYTES)
        refreshParser()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                com.abrah.nightmare.segment.Parser.install(
                    ctx,
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                )
                viewModelScope.launch {
                    say("installed ${com.abrah.nightmare.segment.Parser.LABEL}")
                    downloadSucceeded(com.abrah.nightmare.segment.Parser.LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(com.abrah.nightmare.segment.Parser.LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshParser()
                }
            }
        }
    }

    fun deleteParser() {
        removing("deleted ${com.abrah.nightmare.segment.Parser.LABEL}", { refreshParser() }, { com.abrah.nightmare.segment.Parser.isInstalled(getApplication()) }) { com.abrah.nightmare.segment.Parser.delete(getApplication()) }
    }

    // ---- the pose detector (SD 1.5 Swap's openpose) -------------------------

    /**
     * ⭐ The THIRD Tools row — [com.abrah.nightmare.pose.PoseDetector], a photo into an openpose
     * skeleton. The parser's shape exactly: same [ToolRow], same one-download latch.
     */
    var poseRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val POSE_INSTALL_ID = "pose-tool"

    fun refreshPose() {
        val ctx = getApplication<Application>()
        val pose = com.abrah.nightmare.pose.PoseDetector
        pose.refresh(ctx)
        poseRow = com.abrah.nightmare.ui.ToolRow(
            label = pose.LABEL,
            bytes = pose.BYTES,
            installed = pose.installed,
            onDisk = if (pose.installed) pose.bytesOnDisk(ctx) else 0L,
            progress = if (installing == POSE_INSTALL_ID) installProgress else null,
        )
    }

    fun installPose() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        installing = POSE_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, com.abrah.nightmare.pose.PoseDetector.BYTES)
        refreshPose()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                com.abrah.nightmare.pose.PoseDetector.install(
                    ctx,
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                )
                viewModelScope.launch {
                    say("installed ${com.abrah.nightmare.pose.PoseDetector.LABEL}")
                    downloadSucceeded(com.abrah.nightmare.pose.PoseDetector.LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(com.abrah.nightmare.pose.PoseDetector.LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshPose()
                }
            }
        }
    }

    fun deletePose() {
        removing("deleted ${com.abrah.nightmare.pose.PoseDetector.LABEL}", { refreshPose() }, { com.abrah.nightmare.pose.PoseDetector.isInstalled(getApplication()) }) { com.abrah.nightmare.pose.PoseDetector.delete(getApplication()) }
    }

    // ---- Smooth motion, the Wan nodes' 2x frames ([com.abrah.nightmare.npu.FrameInterp]) ------------------

    /** ⭐ The Tools row for IFRNet: the pose detector's shape exactly (above). Null on a chip with no build. */
    var interpRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val INTERP_INSTALL_ID = "interp-tool"

    fun refreshInterp() {
        val ctx = getApplication<Application>()
        val fi = com.abrah.nightmare.npu.FrameInterp
        fi.refresh(ctx)
        interpRow = if (fi.tierFor() == null) null else com.abrah.nightmare.ui.ToolRow(
            label = fi.LABEL,
            bytes = fi.BYTES,
            installed = fi.installed,
            onDisk = if (fi.installed) fi.bytesOnDisk(ctx) else 0L,
            progress = if (installing == INTERP_INSTALL_ID) installProgress else null,
        )
    }

    fun installInterp() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val fi = com.abrah.nightmare.npu.FrameInterp
        installing = INTERP_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, fi.BYTES)
        refreshInterp()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                fi.install(ctx, onProgress = { p -> viewModelScope.launch { tickProgress(p) } }, isCancelled = { cancelInstall })
                viewModelScope.launch {
                    say("installed ${fi.LABEL}")
                    downloadSucceeded(fi.LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(fi.LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshInterp()
                }
            }
        }
    }

    fun deleteInterp() {
        removing("deleted ${com.abrah.nightmare.npu.FrameInterp.LABEL}", { refreshInterp() }, { com.abrah.nightmare.npu.FrameInterp.isInstalled(getApplication()) }) { com.abrah.nightmare.npu.FrameInterp.delete(getApplication()) }
    }

    // ---- Whole-body pose, Motion transfer's skeletons ([com.abrah.nightmare.pose.WholeBodyPose]) ------------

    /** ⭐ The Tools row for DWPose: the pose detector's shape exactly (above). */
    var wholeBodyRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val WHOLE_BODY_INSTALL_ID = "wholebody-tool"

    fun refreshWholeBody() {
        val ctx = getApplication<Application>()
        val wb = com.abrah.nightmare.pose.WholeBodyPose
        wb.refresh(ctx)
        wholeBodyRow = com.abrah.nightmare.ui.ToolRow(
            label = wb.LABEL,
            // ⭐ DWPose without its finder (fetched for Motion transfer before 1.6.484) offers the finder's 36 MB here.
            bytes = if (wb.pictures) wb.BYTES + wb.FINDER_BYTES else wb.missingBytes(ctx),
            installed = wb.pictures,
            onDisk = if (wb.pictures) wb.bytesOnDisk(ctx) else 0L,
            progress = if (installing == WHOLE_BODY_INSTALL_ID) installProgress else null,
        )
    }

    fun installWholeBody() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val wb = com.abrah.nightmare.pose.WholeBodyPose
        installing = WHOLE_BODY_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, wb.missingBytes(ctx))
        refreshWholeBody()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                wb.install(ctx, onProgress = { p -> viewModelScope.launch { tickProgress(p) } }, isCancelled = { cancelInstall })
                viewModelScope.launch {
                    say("installed ${wb.LABEL}")
                    downloadSucceeded(wb.LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(wb.LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshWholeBody()
                }
            }
        }
    }

    fun deleteWholeBody() {
        removing("deleted ${com.abrah.nightmare.pose.WholeBodyPose.LABEL}", { refreshWholeBody() }, { com.abrah.nightmare.pose.WholeBodyPose.isInstalled(getApplication()) }) { com.abrah.nightmare.pose.WholeBodyPose.delete(getApplication()) }
    }

    // ---- SnapRef, Anima's character from one picture ([com.abrah.nightmare.SnapRef]) ----------------------

    /** ⭐ The Tools row for SnapRef: DWPose's shape exactly. Null in the other build flavour and on a chip that cannot run it. */
    var snapRefRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val SNAPREF_INSTALL_ID = "snapref-tool"

    /** ⭐ …and MOSS-Image's ([com.abrah.nightmare.MossSnapRef]), the same row for the same thing. */
    var mossSnapRefRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val MOSS_SNAPREF_INSTALL_ID = "snapref-moss-tool"

    /** ⭐ …and the quick background remover's ([com.abrah.nightmare.segment.Cutout]), on every phone. */
    var cutoutRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val CUTOUT_INSTALL_ID = "cutout-tool"

    /** ⭐ …and Image to 3D's TRELLIS.2 ([com.abrah.nightmare.three.Trellis]), a model with a tab of its own. */
    var trellisRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val TRELLIS_INSTALL_ID = "trellis-tool"

    fun refreshSnapRef() {
        val ctx = getApplication<Application>()
        val sr = com.abrah.nightmare.SnapRef
        val moss = com.abrah.nightmare.MossSnapRef
        sr.refresh(ctx)
        moss.refresh(ctx)
        val caps = DeviceProbe.caps()
        snapRefRow = if (!sr.inBuild || !(sr.installed || sr.runsOn(caps))) null else com.abrah.nightmare.ui.ToolRow(
            label = sr.LABEL,
            bytes = sr.BYTES,
            installed = sr.installed,
            onDisk = if (sr.installed) sr.bytesOnDisk(ctx) else 0L,
            progress = if (installing == SNAPREF_INSTALL_ID) installProgress else null,
        )
        mossSnapRefRow = if (!sr.inBuild || !(moss.installed || sr.runsOn(caps, family = Family.MOSS))) null else com.abrah.nightmare.ui.ToolRow(
            label = moss.LABEL,
            bytes = moss.BYTES,
            installed = moss.installed,
            onDisk = if (moss.installed) moss.bytesOnDisk(ctx) else 0L,
            progress = if (installing == MOSS_SNAPREF_INSTALL_ID) installProgress else null,
        )
    }

    fun refreshCutout() {
        val ctx = getApplication<Application>()
        val c = com.abrah.nightmare.segment.Cutout
        c.refresh(ctx)
        cutoutRow = com.abrah.nightmare.ui.ToolRow(
            label = c.LABEL,
            bytes = c.BYTES,
            installed = c.installed,
            onDisk = if (c.installed) c.bytesOnDisk(ctx) else 0L,
            progress = if (installing == CUTOUT_INSTALL_ID) installProgress else null,
        )
    }

    fun installCutout() = installAdapter(CUTOUT_INSTALL_ID, com.abrah.nightmare.segment.Cutout.LABEL, com.abrah.nightmare.segment.Cutout.BYTES) { p, c ->
        com.abrah.nightmare.segment.Cutout.install(getApplication(), p, c)
    }

    fun deleteCutout() {
        removing("deleted ${com.abrah.nightmare.segment.Cutout.LABEL}", { refreshCutout() }, { com.abrah.nightmare.segment.Cutout.isInstalled(getApplication()) }) { com.abrah.nightmare.segment.Cutout.delete(getApplication()) }
    }

    fun refreshTrellis() {
        val ctx = getApplication<Application>()
        val t = com.abrah.nightmare.three.Trellis
        t.refresh(ctx)
        val caps = DeviceProbe.caps()
        trellisRow = com.abrah.nightmare.ui.ToolRow(
            label = t.LABEL,
            bytes = t.BYTES,
            installed = t.installed,
            onDisk = t.bytesOnDisk(ctx),
            progress = if (installing == TRELLIS_INSTALL_ID) installProgress else null,
            partial = t.partial(ctx),
            supported = t.offeredOn(caps),
            experimentalOn = if (t.experimentalOn(caps)) DeviceProbe.chipName(caps.soc) else null,
        )
    }

    fun installTrellis() = installAdapter(TRELLIS_INSTALL_ID, com.abrah.nightmare.three.Trellis.LABEL, com.abrah.nightmare.three.Trellis.BYTES) { p, c ->
        com.abrah.nightmare.three.Trellis.install(getApplication(), p, c)
    }

    fun deleteTrellis() {
        removing("deleted ${com.abrah.nightmare.three.Trellis.LABEL}", { refreshTrellis() }, { com.abrah.nightmare.three.Trellis.isInstalled(getApplication()) }) { com.abrah.nightmare.three.Trellis.delete(getApplication()) }
    }

    /**
     * ⭐ The automatic cut-out of a character's picture on MOSS-Image ([com.abrah.nightmare.MossSnapRef]), made BEFORE the engine starts: the cut
     * peaks at 1.7 GB. An engine still loaded goes first where that would leave too little ([com.abrah.nightmare.segment.Cutout.ROOM]).
     * ⚠ Never a reason to stop: without a cut the whole picture is read.
     */
    private suspend fun cutCharacters() {
        val ctx = getApplication<Application>()
        val c = com.abrah.nightmare.segment.Cutout
        if (!c.isInstalled(ctx)) return
        for (n in canvas.workflow.graph.nodes) {
            val t = typesFor(canvas.workflow.graph)[n.type] as? com.abrah.nightmare.SdSampler ?: continue
            if (t.family != Family.MOSS || !com.abrah.nightmare.SnapRef.wired(t.family, t.inpaint, n)) continue
            val photo = canvas.pictureInto(n.id, nodeTypes, "reference")?.let { ops.images.get(it) } ?: continue
            if (!com.abrah.nightmare.MossSnapRef.wantsCut(ctx, photo)) continue
            if (BackendProcess.launchedKey != null && !c.hasRoom(ctx)) ops.stopBackend()
            statusLine.said(Said.Stage(text(R.string.run_cutting_character)))
            try {
                withContext(Dispatchers.Default) { c.matteFor(ctx, photo) }
                say("character: cut out with ${c.LABEL}")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                say("character: not cut out. ${e.message}", bad = true)
            }
        }
    }

    fun installSnapRef() = installAdapter(SNAPREF_INSTALL_ID, com.abrah.nightmare.SnapRef.LABEL, com.abrah.nightmare.SnapRef.BYTES) { p, c ->
        com.abrah.nightmare.SnapRef.install(getApplication(), p, c)
    }

    fun installMossSnapRef() = installAdapter(MOSS_SNAPREF_INSTALL_ID, com.abrah.nightmare.MossSnapRef.LABEL, com.abrah.nightmare.MossSnapRef.BYTES) { p, c ->
        com.abrah.nightmare.MossSnapRef.install(getApplication(), p, c)
    }

    private fun installAdapter(
        id: String, label: String, bytes: Long, fetch: ((ModelInstaller.Progress) -> Unit, () -> Boolean) -> Unit,
    ) {
        if (installing != null) return
        installing = id
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, bytes)
        refreshSnapRef()
        refreshCutout()
        refreshTrellis()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                fetch({ p -> viewModelScope.launch { tickProgress(p) } }, { cancelInstall })
                viewModelScope.launch {
                    say("installed $label")
                    downloadSucceeded(label)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(label, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshSnapRef()
                    refreshCutout()
                    refreshTrellis()
                }
            }
        }
    }

    fun deleteSnapRef() {
        removing("deleted ${com.abrah.nightmare.SnapRef.LABEL}", { refreshSnapRef() }, { com.abrah.nightmare.SnapRef.isInstalled(getApplication()) }) { com.abrah.nightmare.SnapRef.delete(getApplication()) }
    }

    fun deleteMossSnapRef() {
        removing("deleted ${com.abrah.nightmare.MossSnapRef.LABEL}", { refreshSnapRef() }, { com.abrah.nightmare.MossSnapRef.isInstalled(getApplication()) }) { com.abrah.nightmare.MossSnapRef.delete(getApplication()) }
    }

    // ---- Music's ACE-Step 1.5 ([com.abrah.nightmare.music.MusicModel]) ----------------

    /** ⭐ The Tools row for Music: DWPose's shape exactly. */
    var musicRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val MUSIC_INSTALL_ID = "music-tool"

    fun refreshMusic() {
        val ctx = getApplication<Application>()
        val m = com.abrah.nightmare.music.MusicModel
        val ok = m.isInstalled(ctx)
        musicRow = com.abrah.nightmare.ui.ToolRow(
            label = text(R.string.music_tool_label),
            bytes = m.bytes,
            installed = ok,
            // ⭐ downloads-5: a stopped download's bytes: "Incomplete", Repair, and a Delete that says what it frees.
            onDisk = if (ok) m.bytesOnDisk(ctx) else m.FILES.leftBytes(ctx),
            progress = if (installing == MUSIC_INSTALL_ID) installProgress else null,
            partial = m.FILES.partial(ctx),
            // ⭐ False on cores older than the armv8.2 build's alone ([CpuFeatures.runsV82]).
            supported = com.abrah.nightmare.music.MusicNode.runsOn(com.abrah.nightmare.music.MusicNode.TURBO, DeviceProbe.caps()),
            onCpu = com.abrah.nightmare.music.MusicNode.saysOnCpu(com.abrah.nightmare.music.MusicNode.TURBO, DeviceProbe.caps()),
            cpuOnly = com.abrah.nightmare.music.MusicNode.saysCpuOnly(com.abrah.nightmare.music.MusicNode.TURBO, DeviceProbe.caps()),
            // ⚠ The run's caps, the diagnostic chip file included, so the choice shows where it counts.
            runOn = com.abrah.nightmare.music.MusicNode.runOnPick(com.abrah.nightmare.music.MusicNode.TURBO, com.abrah.nightmare.music.MusicNode.chipCaps(ctx)),
        )
    }

    fun installMusic() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val m = com.abrah.nightmare.music.MusicModel
        val label = text(R.string.music_tool_label)
        installing = MUSIC_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, m.bytes)
        refreshMusic()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                m.install(ctx, onProgress = { p -> viewModelScope.launch { tickProgress(p) } }, isCancelled = { cancelInstall })
                viewModelScope.launch {
                    say("installed $label")
                    downloadSucceeded(label)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(label, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshMusic()
                }
            }
        }
    }

    fun deleteMusic() {
        removing("deleted ${com.abrah.nightmare.music.MusicModel.LABEL}", { refreshMusic(); refreshMusicXl() }, { com.abrah.nightmare.music.MusicModel.isInstalled(getApplication()) }) { com.abrah.nightmare.music.MusicModel.delete(getApplication()) }
    }

    // ---- Music XL ([com.abrah.nightmare.music.MusicModel.XL_DIT]), an add-on with its own card ----------------

    /** ⭐ The Music tab's XL card. */
    var musicXlRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val MUSIC_XL_INSTALL_ID = "music-xl-tool"

    fun refreshMusicXl() {
        val ctx = getApplication<Application>()
        val m = com.abrah.nightmare.music.MusicModel
        val ok = m.isXlInstalled(ctx)
        musicXlRow = com.abrah.nightmare.ui.ToolRow(
            label = m.XL_LABEL,
            bytes = m.XL_FILES.bytes,
            installed = ok,
            onDisk = if (ok) m.xlOnDisk(ctx) else m.XL_FILES.leftBytes(ctx),
            progress = if (installing == MUSIC_XL_INSTALL_ID) installProgress else null,
            partial = m.isXlPartial(ctx),
            supported = com.abrah.nightmare.music.MusicNode.runsOn(com.abrah.nightmare.music.MusicNode.XL, DeviceProbe.caps()),
            // ⭐ Installed where this chip's NPU gets it wrong: the card says so, as YuE2's ([com.abrah.nightmare.music.MusicNode.saysNotHere]).
            npuWrong = com.abrah.nightmare.music.MusicNode.saysNotHere(com.abrah.nightmare.music.MusicNode.XL, DeviceProbe.caps(), ok),
            cpuOnly = com.abrah.nightmare.music.MusicNode.saysCpuOnly(com.abrah.nightmare.music.MusicNode.XL, DeviceProbe.caps()),
        )
    }

    fun installMusicXl() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val m = com.abrah.nightmare.music.MusicModel
        installing = MUSIC_XL_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, m.xlBytesNeeded(ctx))
        refreshMusicXl()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                m.installXl(ctx, onProgress = { p -> viewModelScope.launch { tickProgress(p) } }, isCancelled = { cancelInstall })
                viewModelScope.launch {
                    say("installed ${m.XL_LABEL}")
                    downloadSucceeded(m.XL_LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(m.XL_LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshMusic()
                    refreshMusicXl()
                }
            }
        }
    }

    // ---- Mr.J's models ([MrjCatalog]), their own Models tab (the user, 2026-12-09) ----------------------------

    /** ⭐ One row of the Mr.J tab. */
    data class MrjRow(
        val entry: MrjCatalog.Entry, val installed: Boolean, val progress: ModelInstaller.Progress?,
        /** [MrjCatalog.isPartial]. */
        val partial: Boolean = false,
        /** ⭐ [MrjCatalog.resumes]: Download goes on with it. */
        val resumes: Boolean = false,
    )

    var mrjRows by mutableStateOf<List<MrjRow>>(emptyList())
        internal set

    /** Null when the list is shown; "loading" or the error otherwise. */
    var mrjStatus by mutableStateOf<String?>(null)
        private set

    /**
     * ⭐ The last Refresh failed and [mrjRows] is the list from before it: one sentence on his tab, until a Refresh reads the
     * list or the person leaves the tab ([leftMrjTab]). ⚠ Not "until the next read" (review round 3, second reading): the
     * tab reads its kept list again each time its header scrolls back into view, and that read took the sentence away.
     */
    var mrjStale by mutableStateOf(false)
        private set

    /** ⭐ His tab left the screen (another tab, a page, Models closed): the sentence was about the Refresh pressed there. */
    fun leftMrjTab() {
        mrjStale = false
    }

    internal var mrjEntries: List<MrjCatalog.Entry> = emptyList()

    private fun mrjRowsOf(entries: List<MrjCatalog.Entry>): List<MrjRow> {
        val ctx = getApplication<Application>()
        val saved = ModelCatalog.downloads(ctx).list().orEmpty().toSet()
        return entries.filter { Prefs.matureContent || !it.mature }.map { e ->
            MrjRow(e, MrjCatalog.isInstalled(ctx, e), installProgress.takeIf { installing == e.id }, MrjCatalog.isPartial(ctx, e), MrjCatalog.resumes(ctx, e, saved))
        }
    }

    /** ⭐ The tab opened (or Refresh): the cached list at once, then the live one. */
    fun loadMrj(force: Boolean = false) {
        val ctx = getApplication<Application>()
        if (mrjEntries.isEmpty()) mrjStatus = "loading"
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            var stale = false
            val got = runCatching { MrjCatalog.load(ctx, force) { stale = true } }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                // ⚠ [mrjStale] changes only with a Refresh, or a read that says the network failed. The kept list read again
                // ([force] false) knows nothing newer, and a Refresh under way has not read the list yet: neither clears it.
                got.onSuccess { mrjEntries = it; mrjStatus = null; mrjRows = mrjRowsOf(it); if (force || stale) mrjStale = stale }
                    .onFailure { ErrorReport.record(it); mrjStatus = it.message ?: it.javaClass.simpleName }
            }
        }
    }

    private fun refreshMrj() { mrjRows = mrjRowsOf(mrjEntries) }

    /** ⭐ [e]'s model when only parts we can fetch are missing: Repair brings those, not its own weights again. */
    internal fun mrjRepair(e: MrjCatalog.Entry): ModelSpec? {
        val ctx = getApplication<Application>()
        if (!MrjCatalog.isPartial(ctx, e)) return null
        return ModelCatalog.byId(e.id)?.takeIf { CustomModels.repairBytes(ctx, it) != null }
    }

    fun installMrj(e: MrjCatalog.Entry) {
        if (installing != null) return
        mrjRepair(e)?.let { return installModel(it) }
        val ctx = getApplication<Application>()
        importLatch = e.id
        installing = e.id
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("downloading", 0, e.bytes)
        refreshMrj()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            var saved: java.io.File? = null
            // ⚠ Until a DiT import says its file passed its checks, a failure is the file's ([MrjCatalog.keepsSaved]).
            var refused = true
            try {
                // ⭐ The bar counts the bytes read from the network, for every kind.
                var read = 0L
                var shown = 0L
                fun counted(): java.io.InputStream = object : java.io.FilterInputStream(MrjCatalog.open(e)) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (cancelInstall) throw ModelInstaller.Cancelled()
                        val n = super.read(b, off, len)
                        if (n > 0) {
                            read += n
                            // ⚠ A tick per 4 MB, not per read: a 7 GB file in 64 KB reads is 100,000 recompositions.
                            if (read - shown >= (4L shl 20) || read == e.bytes) {
                                shown = read
                                val r = read
                                viewModelScope.launch { tickProgress(ModelInstaller.Progress("downloading", r, e.bytes)) }
                            }
                        }
                        return n
                    }
                }
                // ⭐⭐ downloads-6 (the user's choice, 2026-12-24): saved to a resumable part file first and imported from it
                // when the phone has room for both copies, so a drop or a kill resumes on the next Download; streamed
                // straight into the import as before when it has not ([MrjCatalog.saveFirst]).
                val file = MrjCatalog.saveFirst(ctx, e, { p -> viewModelScope.launch { tickProgress(p) } }, { cancelInstall })
                fun source(): java.io.InputStream = file?.let { java.io.FileInputStream(it) } ?: run { read = 0L; counted() }
                saved = file
                // ⚠ The import's own steps on the bar only after a saved download: a stream's bar is its network bytes.
                val importing: (ModelInstaller.Progress) -> Unit = { p -> if (file != null) viewModelScope.launch { tickProgress(p) } }
                // ⚠ Review round 3: a package without one of its files was announced as installed, and Use failed. It is said,
                // as [importModel] and [importDitModel] say it.
                var missing = emptyList<String>()
                val label = when (e.kind) {
                    MrjCatalog.Kind.DIT -> CustomModels.importDit(
                        ctx, e.id, null, open = { source() }, onProgress = importing, isCancelled = { cancelInstall },
                        onVerdict = { ok -> refused = !ok },
                    ).also { missing = it.missing(ctx) }.label
                    MrjCatalog.Kind.SD15, MrjCatalog.Kind.SDXL ->
                        CustomModels.import(ctx, e.id, open = { source() }, onProgress = importing, isCancelled = { cancelInstall })
                            .also { missing = it.missing(ctx) }.label
                    MrjCatalog.Kind.UPSCALER -> UpscalerCatalog.importCustom(ctx, e.id, "bin") {
                        // ⭐ His upscaler zips hold one `upscaler.bin`.
                        val z = java.util.zip.ZipInputStream(source())
                        while (true) {
                            val entry = z.nextEntry ?: throw java.io.IOException("${e.file} has no .bin inside")
                            if (entry.name.endsWith(".bin", ignoreCase = true)) break
                        }
                        z
                    }.label
                }
                // ⭐ A good import: the saved copy goes, so the model lives in one place only.
                file?.let { ModelInstaller.discard(it) }
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    if (missing.isEmpty()) {
                        downloadSucceeded(label)
                        say("installed $label from Mr.J")
                    } else {
                        modelError = text(R.string.models_import_incomplete, label, missing.joinToString())
                        downloadFailed(label, modelError!!)
                    }
                }
            } catch (x: ModelInstaller.Cancelled) {
                // ⚠ The part file stays: the next Download resumes it.
                withContext(kotlinx.coroutines.Dispatchers.Main) { downloadCancelled() }
            } catch (x: Throwable) {
                if (x is kotlinx.coroutines.CancellationException) throw x
                // ⚠ A drop mid-download keeps its part file, to resume. A whole file the import refused is deleted, as
                // [downloadCheckpoint] does. ⚠ downloads-6: one whose import failed on the engine, the parts or the storage
                // is kept, so the next try does not download the 2 to 7 GB again ([MrjCatalog.keepsSaved]).
                saved?.takeUnless { MrjCatalog.keepsSaved(x, refused) }?.let { ModelInstaller.discard(it) }
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    ErrorReport.record(x)
                    modelError = whyFailed(x, text(R.string.models_import_failed, x.message.toString()))
                    downloadFailed(e.label, modelError!!)
                }
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.Main) {
                    installing = null
                    installProgress = null
                    refreshModels()
                    refreshUpscalers()
                    refreshMrj()
                }
            }
        }
    }

    fun deleteMrj(e: MrjCatalog.Entry) {
        val ctx = getApplication<Application>()
        if (e.kind == MrjCatalog.Kind.UPSCALER) {
            removing("deleted ${e.id}", { refreshUpscalers(); refreshMrj() }, { UpscalerCatalog.byId(e.id)?.ownInstalled(ctx) == true }) { UpscalerCatalog.deleteCustom(ctx, e.id) }
        } else {
            ModelCatalog.byId(e.id)?.let(::deleteModel)
        }
    }

    /** ⭐ [askUse], as on every other model's card: it only selected the model, so the tap seemed to do nothing. */
    fun useMrj(e: MrjCatalog.Entry) {
        ModelCatalog.byId(e.id)?.let(::askUse)
    }

    // ---- Music's YuE2 3B ([com.abrah.nightmare.music.MusicModel.YUE_FILES]), its own card ----------------------

    var musicYueRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val MUSIC_YUE_INSTALL_ID = "music-yue-tool"

    fun refreshMusicYue() {
        val ctx = getApplication<Application>()
        val m = com.abrah.nightmare.music.MusicModel
        val ok = m.isYueInstalled(ctx)
        musicYueRow = com.abrah.nightmare.ui.ToolRow(
            label = m.YUE_LABEL,
            bytes = m.YUE_FILES.bytes,
            installed = ok,
            // ⭐ Review music-4: the VAE alone an imported YuE2 downloads ([installMusicYueVae]) is shown and can be deleted.
            onDisk = if (ok) m.yueOnDisk(ctx) else m.YUE_FILES.leftBytes(ctx),
            progress = if (installing == MUSIC_YUE_INSTALL_ID) installProgress else null,
            partial = m.YUE_FILES.partial(ctx),
            supported = com.abrah.nightmare.music.MusicNode.runsOn(com.abrah.nightmare.music.MusicNode.YUE, DeviceProbe.caps()),
            npuWrong = com.abrah.nightmare.music.MusicNode.saysNotHere(com.abrah.nightmare.music.MusicNode.YUE, DeviceProbe.caps(), ok),
            cpuOnly = com.abrah.nightmare.music.MusicNode.saysCpuOnly(com.abrah.nightmare.music.MusicNode.YUE, DeviceProbe.caps()),
        )
    }

    fun installMusicYue() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val m = com.abrah.nightmare.music.MusicModel
        installing = MUSIC_YUE_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, m.YUE_FILES.bytes)
        refreshMusicYue()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                m.installYue(ctx, onProgress = { p -> viewModelScope.launch { tickProgress(p) } }, isCancelled = { cancelInstall })
                viewModelScope.launch {
                    say("installed ${m.YUE_LABEL}")
                    downloadSucceeded(m.YUE_LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(m.YUE_LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshMusicYue()
                }
            }
        }
    }

    private val MUSIC_YUE_VAE_INSTALL_ID = "music-yue-vae-tool"

    /**
     * ⭐ Review music-4: YuE2's VAE alone, asked for by a Run on an imported YuE2 ([MusicNode.yueDownload]). No card of its
     * own: the popup shows its progress, and the YuE2 3B card is read again after it.
     */
    fun installMusicYueVae() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val m = com.abrah.nightmare.music.MusicModel
        installing = MUSIC_YUE_VAE_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, m.YUE_VAE_FILES.bytes)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                m.installYueVae(ctx, onProgress = { p -> viewModelScope.launch { tickProgress(p) } }, isCancelled = { cancelInstall })
                viewModelScope.launch {
                    say("installed ${m.YUE_VAE_LABEL}")
                    downloadSucceeded(m.YUE_VAE_LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(m.YUE_VAE_LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshMusicYue()
                }
            }
        }
    }

    private fun musicEngineLabel(key: String): String = text(R.string.music_engine_label) +
        if (key == com.abrah.nightmare.NeedsDownload.MUSIC_FLASH_ENGINE) " (${com.abrah.nightmare.music.MusicModel.FLASH_LABEL})" else ""

    /** ⭐ A music engine alone, for someone who has the models from before ([com.abrah.nightmare.music.MusicNode]). No card: as [installMusicYueVae]. */
    private fun installMusicEngine(m: MissingModel.Tool) {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val pack = if (m.key == com.abrah.nightmare.NeedsDownload.MUSIC_FLASH_ENGINE) com.abrah.nightmare.music.MusicEngine.FLASH_PACK else com.abrah.nightmare.music.MusicEngine.music
        installing = m.installId
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, pack.bytes)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                com.abrah.nightmare.music.MusicEngine.install(ctx, pack, onProgress = { p -> viewModelScope.launch { tickProgress(p) } }, isCancelled = { cancelInstall })
                viewModelScope.launch {
                    say("installed ${m.label}")
                    downloadSucceeded(m.label)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(m.label, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                }
            }
        }
    }

    fun deleteMusicYue() {
        removing("deleted ${com.abrah.nightmare.music.MusicModel.YUE_LABEL}", { refreshMusicYue() }, { com.abrah.nightmare.music.MusicModel.isYueInstalled(getApplication()) }) { com.abrah.nightmare.music.MusicModel.deleteYue(getApplication()) }
    }

    // ---- Music's ACE-Music V1 Flash ([com.abrah.nightmare.music.MusicModel.FLASH_FILES]), its own card -------------

    var musicFlashRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val MUSIC_FLASH_INSTALL_ID = "music-flash-tool"

    fun refreshMusicFlash() {
        val ctx = getApplication<Application>()
        val m = com.abrah.nightmare.music.MusicModel
        val ok = m.isFlashInstalled(ctx)
        musicFlashRow = com.abrah.nightmare.ui.ToolRow(
            label = m.FLASH_LABEL,
            bytes = m.FLASH_FILES.bytes,
            installed = ok,
            onDisk = if (ok) m.flashOnDisk(ctx) else m.FLASH_FILES.leftBytes(ctx),
            progress = if (installing == MUSIC_FLASH_INSTALL_ID) installProgress else null,
            partial = m.FLASH_FILES.partial(ctx),
            // ⚠⚠ Never offered where it would run on the CPU ([com.abrah.nightmare.music.MusicModel.flashRuns]).
            supported = com.abrah.nightmare.music.MusicNode.runsOn(com.abrah.nightmare.music.MusicNode.FLASH, DeviceProbe.caps()),
            npuWrong = com.abrah.nightmare.music.MusicNode.saysNotHere(com.abrah.nightmare.music.MusicNode.FLASH, DeviceProbe.caps(), ok),
        )
    }

    fun installMusicFlash() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val m = com.abrah.nightmare.music.MusicModel
        installing = MUSIC_FLASH_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, m.FLASH_FILES.bytes)
        refreshMusicFlash()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                m.installFlash(ctx, onProgress = { p -> viewModelScope.launch { tickProgress(p) } }, isCancelled = { cancelInstall })
                viewModelScope.launch {
                    say("installed ${m.FLASH_LABEL}")
                    downloadSucceeded(m.FLASH_LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(m.FLASH_LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshMusicFlash()
                }
            }
        }
    }

    fun deleteMusicFlash() {
        removing("deleted ${com.abrah.nightmare.music.MusicModel.FLASH_LABEL}", { refreshMusicFlash() }, { com.abrah.nightmare.music.MusicModel.isFlashInstalled(getApplication()) }) { com.abrah.nightmare.music.MusicModel.deleteFlash(getApplication()) }
    }

    // ---- Music models imported through "+" ([com.abrah.nightmare.music.MusicImports], P3) ------------------------

    /**
     * ⭐ One imported music GGUF on the Music tab. [runs] is false for a YuE2 where YuE2 does not run: its card has no Use,
     * and says why as the shipped YuE2's card does ([npuWrong], [com.abrah.nightmare.ui.ToolRow.npuWrong]).
     */
    data class MusicImportRow(
        val name: String, val bytes: Long, val kindLabel: String, val runs: Boolean = true, val npuWrong: Boolean = false,
        /** ⭐ As [com.abrah.nightmare.ui.ToolRow.onCpu] and [com.abrah.nightmare.ui.ToolRow.cpuOnly]. */
        val onCpu: Boolean = false, val cpuOnly: Boolean = false,
        /** ⭐ As [com.abrah.nightmare.ui.ToolRow.runOn]. */
        val runOn: RunOn? = null,
        /** ⭐ Where Models' Family list has it. */
        val family: com.abrah.nightmare.music.MusicFamily,
    )

    var musicImportRows by mutableStateOf<List<MusicImportRow>>(emptyList())
        private set

    /** ⚠ Reads each import's header: off the main thread. */
    fun refreshMusicImports() {
        val ctx = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val mi = com.abrah.nightmare.music.MusicImports
            mi.refresh(ctx)
            val rows = mi.kinds.toSortedMap().map { (name, kind) ->
                val f = java.io.File(mi.dir(ctx), name)
                MusicImportRow(
                    name, f.length(),
                    if (kind == com.abrah.nightmare.music.MusicImports.Kind.YUE) com.abrah.nightmare.music.MusicModel.YUE_LABEL
                    else com.abrah.nightmare.music.MusicModel.LABEL,
                    runs = com.abrah.nightmare.music.MusicNode.runsOn(mi.idOf(name), DeviceProbe.caps()),
                    npuWrong = com.abrah.nightmare.music.MusicNode.saysNotHere(mi.idOf(name), DeviceProbe.caps(), installed = true),
                    onCpu = com.abrah.nightmare.music.MusicNode.saysOnCpu(mi.idOf(name), DeviceProbe.caps()),
                    cpuOnly = com.abrah.nightmare.music.MusicNode.saysCpuOnly(mi.idOf(name), DeviceProbe.caps()),
                    runOn = com.abrah.nightmare.music.MusicNode.runOnPick(mi.idOf(name), com.abrah.nightmare.music.MusicNode.chipCaps(ctx)),
                    family = kind.family,
                )
            }
            withContext(kotlinx.coroutines.Dispatchers.Main) { musicImportRows = rows }
        }
    }

    fun deleteMusicImport(name: String) {
        removing("deleted $name", { refreshMusicImports() }, { name in com.abrah.nightmare.music.MusicImports.sizes(getApplication()) }) { com.abrah.nightmare.music.MusicImports.delete(getApplication(), name) }
    }

    /** ⭐ A music GGUF picked through "+": its own header routes it here ([importAny]). */
    private fun importMusic(uri: android.net.Uri, display: String) {
        if (installing != null) return
        val ctx = getApplication<Application>()
        importLatch = display
        installing = display
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("importing", 0, 0)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // ⚠ Never over an earlier import: a taken name gives name_2 (MusicImports.importInto).
                val got = com.abrah.nightmare.music.MusicImports.import(
                    ctx, display,
                    open = { ctx.contentResolver.openInputStream(uri) ?: throw java.io.IOException("cannot read the picked file") },
                    isCancelled = { cancelInstall },
                    // ⚠ The pick is read only when an import there has its size (a cloud pick can download whole).
                    pickBytes = pickedDoc(uri).bytes,
                    pickMark = { pickedMark(uri) },
                )
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    say(
                        if (got.copied) "imported ${got.name} as ${got.kind.name}"
                        else "${got.name} is already imported, as ${got.kind.name}",
                    )
                    downloadSucceeded(display)
                }
            } catch (e: ModelInstaller.Cancelled) {
                withContext(kotlinx.coroutines.Dispatchers.Main) { downloadCancelled() }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    ErrorReport.record(e)
                    modelError = text(R.string.models_import_failed, CustomModels.storageSaid(ctx, display, e).message.toString())
                    downloadFailed(display, modelError!!)
                }
            } finally {
                withContext(kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                    installing = null
                    installProgress = null
                    refreshModels()
                }
            }
        }
    }

    // ---- YuE2 covers ([com.abrah.nightmare.music.MusicModel.COVER_FILES], P4), its own card ----------------------

    var musicCoverRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val MUSIC_COVER_INSTALL_ID = "music-cover-tool"

    fun refreshMusicCover() {
        val ctx = getApplication<Application>()
        val m = com.abrah.nightmare.music.MusicModel
        val ok = m.isCoverInstalled(ctx)
        musicCoverRow = com.abrah.nightmare.ui.ToolRow(
            label = m.COVER_LABEL,
            bytes = m.COVER_FILES.bytes,
            installed = ok,
            onDisk = if (ok) m.coverOnDisk(ctx) else m.COVER_FILES.leftBytes(ctx),
            progress = if (installing == MUSIC_COVER_INSTALL_ID) installProgress else null,
            partial = m.COVER_FILES.partial(ctx),
            // ⚠ Not YuE2's own answer: an 8s chip runs YuE2 in INT8 and not its covers.
            supported = com.abrah.nightmare.music.MusicNode.coversOn(DeviceProbe.caps()),
            npuWrong = CpuFeatures.hasI8mm && !com.abrah.nightmare.music.MusicNode.coversOn(DeviceProbe.caps()),
            cpuOnly = com.abrah.nightmare.music.MusicNode.saysCpuOnly(com.abrah.nightmare.music.MusicNode.YUE, DeviceProbe.caps()),
        )
    }

    fun installMusicCover() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val m = com.abrah.nightmare.music.MusicModel
        installing = MUSIC_COVER_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, m.COVER_FILES.bytes)
        refreshMusicCover()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                m.installCover(ctx, onProgress = { p -> viewModelScope.launch { tickProgress(p) } }, isCancelled = { cancelInstall })
                viewModelScope.launch {
                    say("installed ${m.COVER_LABEL}")
                    downloadSucceeded(m.COVER_LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(m.COVER_LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshMusicCover()
                }
            }
        }
    }

    fun deleteMusicCover() {
        removing("deleted ${com.abrah.nightmare.music.MusicModel.COVER_LABEL}", { refreshMusicCover() }, { com.abrah.nightmare.music.MusicModel.isCoverInstalled(getApplication()) }) { com.abrah.nightmare.music.MusicModel.deleteCover(getApplication()) }
    }

    fun deleteMusicXl() {
        removing("deleted ${com.abrah.nightmare.music.MusicModel.XL_LABEL}", { refreshMusicXl() }, { com.abrah.nightmare.music.MusicModel.isXlInstalled(getApplication()) }) { com.abrah.nightmare.music.MusicModel.deleteXl(getApplication()) }
    }

    // ---- LivePortrait, Face edit's models ([com.abrah.nightmare.portrait.LivePortrait]) ----------------

    /** ⭐ The Tools row for LivePortrait: the detector's shape exactly (below). */
    var livePortraitRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val LIVEPORTRAIT_INSTALL_ID = "liveportrait-tool"

    fun refreshLivePortrait() {
        val ctx = getApplication<Application>()
        val lp = com.abrah.nightmare.portrait.LivePortrait
        lp.refresh(ctx)
        livePortraitRow = com.abrah.nightmare.ui.ToolRow(
            label = lp.LABEL,
            bytes = lp.BYTES,
            installed = lp.installed,
            onDisk = if (lp.installed) lp.bytesOnDisk(ctx) else 0L,
            progress = if (installing == LIVEPORTRAIT_INSTALL_ID) installProgress else null,
        )
    }

    fun installLivePortrait() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val lp = com.abrah.nightmare.portrait.LivePortrait
        installing = LIVEPORTRAIT_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, lp.BYTES)
        refreshLivePortrait()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                lp.install(ctx, onProgress = { p -> viewModelScope.launch { tickProgress(p) } }, isCancelled = { cancelInstall })
                viewModelScope.launch {
                    say("installed ${lp.LABEL}")
                    downloadSucceeded(lp.LABEL)
                    faceModelLanded()
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    pendingFaceEdit = null
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(lp.LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshLivePortrait()
                }
            }
        }
    }

    fun deleteLivePortrait() {
        removing("deleted ${com.abrah.nightmare.portrait.LivePortrait.LABEL}", { refreshLivePortrait() }, { com.abrah.nightmare.portrait.LivePortrait.isInstalled(getApplication()) }) { com.abrah.nightmare.portrait.LivePortrait.delete(getApplication()) }
    }

    // ---- the face and hand detector (Fix faces / Fix hands) -----------------

    /** ⭐ The Tools row for [com.abrah.nightmare.detail.PartDetector]: the pose row's shape exactly. */
    var detailerRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val DETAILER_INSTALL_ID = "detailer-tool"

    fun refreshDetailer() {
        val ctx = getApplication<Application>()
        val d = com.abrah.nightmare.detail.PartDetector
        d.refresh(ctx)
        detailerRow = com.abrah.nightmare.ui.ToolRow(
            label = d.LABEL,
            bytes = d.BYTES,
            installed = d.installed,
            onDisk = if (d.installed) d.bytesOnDisk(ctx) else 0L,
            progress = if (installing == DETAILER_INSTALL_ID) installProgress else null,
        )
    }

    fun installDetailer() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val d = com.abrah.nightmare.detail.PartDetector
        installing = DETAILER_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, d.BYTES)
        refreshDetailer()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                d.install(
                    ctx,
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                )
                viewModelScope.launch {
                    say("installed ${d.LABEL}")
                    downloadSucceeded(d.LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(d.LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshDetailer()
                }
            }
        }
    }

    fun deleteDetailer() {
        removing("deleted ${com.abrah.nightmare.detail.PartDetector.LABEL}", { refreshDetailer() }, { com.abrah.nightmare.detail.PartDetector.isInstalled(getApplication()) }) { com.abrah.nightmare.detail.PartDetector.delete(getApplication()) }
    }

    // ---- the content filter (docs/ALPHA.md §3) ---------------------------------

    /** ⭐ The Tools row for [com.abrah.nightmare.ContentFilter]: the detailer row's shape exactly. */
    var filterRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val FILTER_INSTALL_ID = "filter-tool"

    /** ⭐ STATE copy of [Prefs.contentFilter] ([matureContent]'s reason). */
    var contentFilter by mutableStateOf(Prefs.contentFilter)
        private set

    /**
     * ⭐ The Settings switch. Switching it ON with the model missing offers the download at once (the
     * 2026-10-17 rule, [offerSwitchedOn]); a Run is still refused until it lands ([ContentFilter.screen]).
     */
    fun chooseContentFilter(value: Boolean) {
        Prefs.setContentFilter(getApplication(), value)
        contentFilter = value
        if (value && !com.abrah.nightmare.ContentFilter.isInstalled(getApplication())) {
            missingModel = toolMissing(com.abrah.nightmare.NeedsDownload.FILTER)
        }
    }

    fun refreshFilter() {
        val ctx = getApplication<Application>()
        val f = com.abrah.nightmare.ContentFilter
        f.refresh(ctx)
        filterRow = com.abrah.nightmare.ui.ToolRow(
            label = f.LABEL,
            bytes = f.BYTES,
            installed = f.installed,
            onDisk = if (f.installed) f.bytesOnDisk(ctx) else 0L,
            progress = if (installing == FILTER_INSTALL_ID) installProgress else null,
        )
    }

    fun installFilter() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val f = com.abrah.nightmare.ContentFilter
        installing = FILTER_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, f.BYTES)
        refreshFilter()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                f.install(
                    ctx,
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                )
                viewModelScope.launch {
                    say("installed ${f.LABEL}")
                    downloadSucceeded(f.LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(f.LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshFilter()
                }
            }
        }
    }

    fun deleteFilter() {
        removing("deleted ${com.abrah.nightmare.ContentFilter.LABEL}", { refreshFilter() }, { com.abrah.nightmare.ContentFilter.isInstalled(getApplication()) }) { com.abrah.nightmare.ContentFilter.delete(getApplication()) }
    }

    // ---- the depth estimator (SD 1.5 Swap's depth) -------------------------

    /**
     * ⭐ The FOURTH Tools row — [com.abrah.nightmare.pose.DepthEstimator], a photo into a depth
     * map. The parser's shape exactly: same [ToolRow], same one-download latch.
     */
    var depthRow by mutableStateOf<com.abrah.nightmare.ui.ToolRow?>(null)
        private set

    private val DEPTH_INSTALL_ID = "depth-tool"

    fun refreshDepth() {
        val ctx = getApplication<Application>()
        val pose = com.abrah.nightmare.pose.DepthEstimator
        pose.refresh(ctx)
        depthRow = com.abrah.nightmare.ui.ToolRow(
            label = pose.LABEL,
            bytes = pose.BYTES,
            installed = pose.installed,
            onDisk = if (pose.installed) pose.bytesOnDisk(ctx) else 0L,
            progress = if (installing == DEPTH_INSTALL_ID) installProgress else null,
        )
    }

    fun installDepth() {
        if (installing != null) return
        val ctx = getApplication<Application>()
        installing = DEPTH_INSTALL_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, com.abrah.nightmare.pose.DepthEstimator.BYTES)
        refreshDepth()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                com.abrah.nightmare.pose.DepthEstimator.install(
                    ctx,
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                )
                viewModelScope.launch {
                    say("installed ${com.abrah.nightmare.pose.DepthEstimator.LABEL}")
                    downloadSucceeded(com.abrah.nightmare.pose.DepthEstimator.LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(com.abrah.nightmare.pose.DepthEstimator.LABEL, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshDepth()
                }
            }
        }
    }

    // ---- SD 1.5 Swap's ControlNets (ControlNetCatalog) ------------------------

    /**
     * ⭐ One [ToolRow] per ControlNet TYPE with a build for THIS phone's chip — the
     * ControlNet tab offers the chosen one's, and Models, Tools lists them all.
     * The same one-download latch as every other tool.
     */
    var cnRows by mutableStateOf<Map<String, com.abrah.nightmare.ui.ToolRow>>(emptyMap())
        private set

    private val CN_INSTALL_PREFIX = "cn-tool-"

    fun refreshControlNets() {
        val ctx = getApplication<Application>()
        com.abrah.nightmare.AnimaNets.refresh(ctx)
        // ⭐ Keyed by ID ([ControlNetCatalog.idFor]): `canny` is SD 1.5's, `sdxl_canny` SDXL's.
        cnRows = ControlNetCatalog.ENTRIES.mapNotNull { e ->
            val b = ControlNetCatalog.buildFor(e.id) ?: return@mapNotNull null
            val ok = ControlNetCatalog.isInstalled(ctx, e.id)
            e.id to com.abrah.nightmare.ui.ToolRow(
                label = ControlNetCatalog.buildLabelRes(e.id)?.let { "${e.label} · ${text(it)}" } ?: e.label,
                bytes = b.bytes,
                installed = ok,
                onDisk = if (ok) ControlNetCatalog.bytesOnDisk(ctx, e.id) else 0L,
                progress = if (installing == CN_INSTALL_PREFIX + e.id) installProgress else null,
            )
        }.toMap() + IpAdapter.ADAPTERS.filter { IpAdapter.offeredOn(installed = IpAdapter.isInstalled(ctx, it)) }.associate { a ->
            // ⭐ IP-Adapter rides in the same map (keys `ip_<adapter>`): it is a Swap
            // download like the ControlNets, and the node tab and Models, Tools
            // already carry this map. The encoder is shared, so bytes = what is left.
            val key = IpAdapter.rowKey(a)
            val ok = IpAdapter.isInstalled(ctx, a)
            key to com.abrah.nightmare.ui.ToolRow(
                label = IpAdapter.label(a),
                bytes = if (ok) IpAdapter.bytesOnDisk(ctx) else IpAdapter.bytesToFetch(ctx, a),
                installed = ok,
                onDisk = if (ok) IpAdapter.bytesOnDisk(ctx) else 0L,
                sharedDisk = "ip_adapter",
                progress = if (installing == CN_INSTALL_PREFIX + key) installProgress else null,
            )
        }
    }

    fun installControlNet(type: String) {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val ip = type.removePrefix(IpAdapter.ROW_PREFIX).takeIf { type.startsWith(IpAdapter.ROW_PREFIX) }
        // ⭐ The card's own label, as the bar in the shade has it ([toolLabel]): its build is in it on some chips.
        val label = cnRows[type]?.label ?: ip?.let { IpAdapter.label(it) } ?: ControlNetCatalog.entry(type)?.label ?: type
        installing = CN_INSTALL_PREFIX + type
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress(
            "starting", 0,
            ip?.let { IpAdapter.bytesToFetch(ctx, it) } ?: ControlNetCatalog.buildFor(type)?.bytes ?: 0L,
        )
        refreshControlNets()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                if (ip != null) {
                    IpAdapter.install(
                        ctx, ip,
                        onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                        isCancelled = { cancelInstall },
                    )
                } else ControlNetCatalog.install(
                    ctx, type,
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                )
                viewModelScope.launch {
                    say("installed $label")
                    downloadSucceeded(label)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(label, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshControlNets()
                }
            }
        }
    }

    fun deleteControlNet(type: String) {
        if (type.startsWith(IpAdapter.ROW_PREFIX)) {
            val a = type.removePrefix(IpAdapter.ROW_PREFIX)
            removing("deleted ${IpAdapter.label(a)}", { refreshControlNets() }, { IpAdapter.isInstalled(getApplication(), a) }) { IpAdapter.delete(getApplication(), a) }
        } else {
            removing("deleted ${ControlNetCatalog.entry(type)?.label ?: type}", { refreshControlNets() }, { ControlNetCatalog.isInstalled(getApplication(), type) }) {
                ControlNetCatalog.delete(getApplication(), type)
            }
        }
    }

    fun deleteDepth() {
        removing("deleted ${com.abrah.nightmare.pose.DepthEstimator.LABEL}", { refreshDepth() }, { com.abrah.nightmare.pose.DepthEstimator.isInstalled(getApplication()) }) { com.abrah.nightmare.pose.DepthEstimator.delete(getApplication()) }
    }

    // ---- the prompt's describe button (docs/FLORENCE.md) -------------------

    /**
     * ⭐ Models → Tools' rows for the describe models — sentences
     * ([com.abrah.nightmare.ImageCaption]) and tags ([com.abrah.nightmare.ImageTagger]).
     * [translateRows]' shape: one map, the same [ToolRow], the one-download latch.
     */
    var describeRows by mutableStateOf<Map<com.abrah.nightmare.DescribeModel, com.abrah.nightmare.ui.ToolRow>>(emptyMap())
        private set

    fun describeLabel(model: com.abrah.nightmare.DescribeModel): String = text(model.labelRes)

    fun refreshDescribe() {
        val ctx = getApplication<Application>()
        com.abrah.nightmare.vlm.VlmEngineModel.refresh(ctx)
        describeRows = com.abrah.nightmare.DescribeMode.models.associateWith { describeRow(ctx, it) }
    }

    internal fun describeRow(ctx: android.content.Context, m: com.abrah.nightmare.DescribeModel): com.abrah.nightmare.ui.ToolRow {
        m.refresh(ctx)
        // ⭐ downloads-5: a stopped download's bytes: "Incomplete", Repair, and a Delete that says what it frees.
        val left = if (m.installed) 0L else m.leftBytes(ctx)
        return com.abrah.nightmare.ui.ToolRow(
            label = describeLabel(m),
            // ⭐ The model here and no engine: Repair says the engine's few MB, not the model's GB.
            bytes = if (m.installed) m.bytes else m.fetchBytes(ctx),
            installed = m.installed,
            onDisk = if (m.installed) m.bytesOnDisk(ctx) else left,
            progress = if (installing == m.installId) installProgress else null,
            partial = com.abrah.nightmare.ModelFiles.incomplete(m.installed, left),
        )
    }

    /**
     * ⭐ The describe a tap asked for while its model was missing — (run, cancel).
     * Run the moment the download lands, so the user does not tap twice
     * ([pendingTranslation]'s rule); cancelled when the popup is dismissed.
     */
    private var pendingDescribe: Pair<() -> Unit, () -> Unit>? = null

    fun installDescribe(model: com.abrah.nightmare.DescribeModel) {
        if (installing != null) return
        val ctx = getApplication<Application>()
        installing = model.installId
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, model.fetchBytes(ctx))
        refreshDescribe()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                model.install(
                    ctx,
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                )
                viewModelScope.launch {
                    val label = describeLabel(model)
                    say(text(R.string.models_installed_named, label))
                    downloadSucceeded(label)
                    installing = null
                    installProgress = null
                    refreshDescribe()
                    pendingDescribe?.let { (go, _) ->
                        pendingDescribe = null
                        if (missingModel is MissingModel.Describe) missingModel = null
                        go()
                    }
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch { cancelPendingDescribe(); downloadCancelled(); say("download cancelled", bad = true) }
            } catch (e: Exception) {
                viewModelScope.launch {
                    cancelPendingDescribe()
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(describeLabel(model), modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshDescribe()
                }
            }
        }
    }

    private fun cancelPendingDescribe() {
        pendingDescribe?.let { (_, cancel) -> pendingDescribe = null; cancel() }
    }

    fun deleteDescribe(model: com.abrah.nightmare.DescribeModel) {
        removing(text(R.string.models_deleted_named, describeLabel(model)), { refreshDescribe() }, { model.isInstalled(getApplication()) }) { model.delete(getApplication()) }
    }

    /**
     * ⭐⭐ A picture into words or tags, for the prompt box's describe button.
     * [picture] is a canvas image id or a photo's URI; [done] gets the text, or
     * null when it did not happen (a failure is toasted). ⚠ Writes NOTHING — the
     * prompt box decides add vs replace, because only it can ask.
     *
     * ⚠ A missing model asks with the SAME popup a missing checkpoint does
     * ([MissingModel.Describe]) and describes when it lands.
     */
    fun describePicture(picture: String, mode: com.abrah.nightmare.DescribeMode, seed: Int? = null, done: (String?) -> Unit) {
        // ⭐ Tried again: what it said last time is over.
        worked(com.abrah.nightmare.canvas.DESCRIBE)
        val ctx = getApplication<Application>()
        // ⭐ The default prompt of this way of writing, when it is the person's own. ⚠ Screened before a download is asked for.
        val own = mode.vision?.let { com.abrah.nightmare.vlm.PromptStore.own(ctx, com.abrah.nightmare.vlm.PromptSlot(it.kind)) }
        if (own != null && com.abrah.nightmare.MinorSafety.refuses(own)) {
            refusedText(com.abrah.nightmare.MinorSafety.Refused())
            return done(null)
        }
        // ⭐ TG-009: a vision mode also runs on an installed image model's encoder and projector; missing, the popup asks
        // for what is missing (the engine alone, or the shipped model).
        val vd = com.abrah.nightmare.vlm.VisionDescriber
        val ready = if (mode.vision != null) vd.canDescribe(ctx) else mode.model.isInstalled(ctx)
        if (!ready) {
            pendingDescribe = Pair({ describePicture(picture, mode, seed, done) }, { done(null) })
            refreshDescribe()
            missingModel = MissingModel.Describe(if (mode.vision != null) vd.missingFor(ctx, picture = true) else mode.model)
            return
        }
        // ⚠ A Cancel while the picture is still read: no question was asked yet, so it stopped nothing and the model wrote to its end.
        vd.forgetLog()
        val cancelled = vd.chain()
        viewModelScope.launch {
            val out = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val photo = pictureFor(ctx, picture)
                    if (cancelled()) throw kotlinx.coroutines.CancellationException("cancelled")
                    val text = mode.describe(ctx, photo, own, seed)
                    com.abrah.nightmare.MinorSafety.require(text ?: throw describedNothing(ctx))
                }
            }
            // ⚠ Cancelled from its own dialog ([com.abrah.nightmare.vlm.VisionDescriber.cancel]): nothing to say.
            (out.exceptionOrNull() as? kotlinx.coroutines.CancellationException)?.let { throw it }
            if (refusedText(out.exceptionOrNull())) return@launch done(null)
            out.onSuccess { worked(com.abrah.nightmare.canvas.DESCRIBE); done(it) }.onFailure { e ->
                ErrorReport.record(e)
                val said = ctx.getString(com.abrah.nightmare.R.string.describe_failed, e.message ?: e.javaClass.simpleName)
                failed(com.abrah.nightmare.canvas.DESCRIBE, said, promptModelReport("Describe (${mode.name})", said, e, listOfNotNull(own)))
                done(null)
            }
        }
    }

    /** A canvas image id or a photo's URI as a picture for the vision model. */
    private fun pictureFor(ctx: Application, picture: String) = ops.images.get(picture) ?: com.abrah.nightmare.AddObjects.load(ctx, picture)
        ?: throw java.io.IOException(ctx.getString(com.abrah.nightmare.R.string.describe_unreadable))

    /** ⭐ [com.abrah.nightmare.MinorSafety] refused a text one of the app's models read or wrote: said plainly, the person's own text left as it is. */
    private fun refusedText(e: Throwable?): Boolean {
        if (e !is com.abrah.nightmare.MinorSafety.Refused) return false
        toast(text(R.string.minor_refused))
        return true
    }

    /**
     * ⭐⭐ The prompt enhancer (`docs/FLORENCE.md` §7): [param] of [nodeId] rewritten by Qwen3-VL into what the wired
     * checkpoint reads ([com.abrah.nightmare.vlm.PromptEnhance.targetFor]); [done] gets the text to OFFER, or null. Not
     * written here: the dialog shows it first. ⚠ A missing model asks with the describe button's popup
     * ([MissingModel.Describe]) and runs when it lands. [picture]: the flow's, when the window has it on; the model reads both.
     */
    fun enhancePrompt(nodeId: String, param: String, seed: Int, picture: String? = null, done: (String?) -> Unit) {
        worked(com.abrah.nightmare.canvas.ENHANCE)
        val ctx = getApplication<Application>()
        val vd = com.abrah.nightmare.vlm.VisionDescriber
        val idea = canvas.workflow.graph.byId[nodeId]?.params?.get(param).orEmpty()
        val target = com.abrah.nightmare.vlm.PromptEnhance.targetFor(canvas.workflow.graph, nodeId)
        // ⚠ A model picked since that reads no picture gets the words alone, and their prompt.
        val scene = com.abrah.nightmare.vlm.PromptEnhance.sceneFor(canvas.workflow.graph, nodeId)?.scene?.takeIf { picture != null && vd.enhanceSees(ctx) }
        val own = com.abrah.nightmare.vlm.PromptStore.own(ctx, com.abrah.nightmare.vlm.PromptSlot(target.instructions.kind, scene))
        // ⚠ Before the download popup too: a refused idea must not first ask for 2.8 GB.
        if (com.abrah.nightmare.MinorSafety.refuses(idea) || own != null && com.abrah.nightmare.MinorSafety.refuses(own)) {
            refusedText(com.abrah.nightmare.MinorSafety.Refused())
            return done(null)
        }
        // ⭐ TG-009: the shipped model, else an installed image model's text encoder ([com.abrah.nightmare.vlm.PromptSources]).
        if (!vd.canEnhance(ctx)) {
            pendingDescribe = Pair({ enhancePrompt(nodeId, param, seed, picture, done) }, { done(null) })
            refreshDescribe()
            // ⭐ On one NPU session (the 8 Gen 2) a big encoder is offered beside the download; elsewhere there is none to offer here.
            val instead = if (vd.source(ctx, picture = false) == null) promptChoices() else emptyList()
            missingModel = MissingModel.Describe(vd.missingFor(ctx, picture = false), forEnhance = true, instead = instead)
            return
        }
        // ⚠ As in [describePicture].
        vd.forgetLog()
        val cancelled = vd.chain()
        viewModelScope.launch {
            val out = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val photo = if (scene == null) null else pictureFor(ctx, picture!!)
                    if (cancelled()) throw kotlinx.coroutines.CancellationException("cancelled")
                    com.abrah.nightmare.vlm.PromptEnhance.write(target, idea, seed, own, scene) { vd.rewrite(ctx, it, photo) }
                        ?: throw java.io.IOException(ctx.getString(com.abrah.nightmare.R.string.enhance_unusable))
                }
            }
            (out.exceptionOrNull() as? kotlinx.coroutines.CancellationException)?.let { throw it }
            if (refusedText(out.exceptionOrNull())) return@launch done(null)
            out.onSuccess { worked(com.abrah.nightmare.canvas.ENHANCE); done(it) }.onFailure { e ->
                ErrorReport.record(e)
                done(null)
                if (e is com.abrah.nightmare.vlm.VisionDescriber.DidNotLoad) promptModelFailed(e.kind, promptModelReport("Enhance", e.message.orEmpty(), e, listOfNotNull(idea, own))) { enhancePrompt(nodeId, param, seed, picture, done) }
                else enhanceFailed("Enhance", e, listOfNotNull(idea, own))
            }
        }
    }

    private var swapJob: kotlinx.coroutines.Job? = null

    /**
     * ⭐⭐ Enhance's character swap ([com.abrah.nightmare.vlm.SwapPrompt]): the person in the Inpaint mask goes, [param] of [nodeId] says who comes
     * in; [done] gets the prompt to OFFER, or null. Asks for a missing model as [enhancePrompt] does.
     */
    fun swapPrompt(nodeId: String, param: String, second: String?, done: (com.abrah.nightmare.vlm.SwapPrompt.Result?) -> Unit) {
        worked(com.abrah.nightmare.canvas.ENHANCE)
        val ctx = getApplication<Application>()
        val vd = com.abrah.nightmare.vlm.VisionDescriber
        val graph = canvas.workflow.graph
        val say = graph.byId[nodeId]?.params?.get(param).orEmpty()
        val n = com.abrah.nightmare.vlm.PromptEnhance.swapNode(graph, nodeId) ?: return done(null)
        if (com.abrah.nightmare.MinorSafety.refuses(say)) {
            refusedText(com.abrah.nightmare.MinorSafety.Refused())
            return done(null)
        }
        if (!vd.canEnhance(ctx)) {
            pendingDescribe = Pair({ swapPrompt(nodeId, param, second, done) }, { done(null) })
            refreshDescribe()
            missingModel = MissingModel.Describe(vd.missingFor(ctx, picture = true), forEnhance = true, instead = emptyList())
            return
        }
        // ⚠ Another model may have been picked since the window ([enhancePrompt] looks here too): without eyes there is no swap.
        if (!vd.enhanceSees(ctx)) {
            toast(text(R.string.enhance_no_eyes))
            return done(null)
        }
        val srcId = canvas.pictureInto(n.id, nodeTypes) ?: return done(null)
        val p = com.abrah.nightmare.applyDefaults(nodeTypes[n.type]?.widgets.orEmpty(), n)
        val (outW, outH) = com.abrah.nightmare.canvas.framingOutSize(n, nodeTypes[n.type])
        val objects = objectRenders[n.id]?.takeIf { it.first == srcId + "|" + p[com.abrah.nightmare.AddObjects.PARAM] }?.second
        val maskKey = maskPictureKey(n)
        // ⚠ One swap at a time: a new one ends the one before it, and waits until that has let go.
        val before = swapJob?.takeIf { it.isActive }
        if (before != null) vd.cancel()
        // ⭐ Cancel stops the whole of it, also while the mask or the table is being read.
        vd.forgetLog()
        val cancelled = vd.chain()
        fun go() { if (cancelled()) throw kotlinx.coroutines.CancellationException("cancelled") }
        swapJob = viewModelScope.launch {
            // ⭐ All of it counts as writing, so the window with Cancel stays, after the download popup too.
            vd.startWriting()
            try {
                before?.join()
                val out = runCatching {
                    withContext(kotlinx.coroutines.Dispatchers.Default) {
                        val src = pictureFor(ctx, srcId)
                        val photo = framedPicture(n, p, src, outW, outH, objects)
                        val box = swapBox(n, p, src, photo.width, photo.height, objects, maskKey?.let(::maskPictureOf))
                            ?: throw java.io.IOException(ctx.getString(R.string.swap_no_mask))
                        go()
                        com.abrah.nightmare.vlm.SwapPrompt.write(
                            { com.abrah.nightmare.vlm.SwapNames.load(ctx) }, say, photo, box, second?.let { pictureFor(ctx, it) },
                        ) { ask, picture -> go(); vd.rewrite(ctx, ask, picture).also { go() } }
                    }
                }
                // ⚠ Whatever it ended with: no toast comes after a Cancel.
                if (cancelled()) return@launch done(null)
                (out.exceptionOrNull() as? kotlinx.coroutines.CancellationException)?.let { throw it }
                if (refusedText(out.exceptionOrNull())) return@launch done(null)
                if (out.exceptionOrNull() is com.abrah.nightmare.vlm.SwapPrompt.NoLook) {
                    toast(text(R.string.swap_no_look))
                    return@launch done(null)
                }
                if (out.exceptionOrNull() is com.abrah.nightmare.vlm.SwapPrompt.Unreadable) {
                    enhanceFailed("the character swap", java.io.IOException(ctx.getString(R.string.enhance_unusable)), listOf(say))
                    return@launch done(null)
                }
                out.onSuccess {
                    worked(com.abrah.nightmare.canvas.ENHANCE)
                    if (it == null) toast(text(R.string.swap_none))
                    else android.util.Log.i("Harness", "character swap: ${it.how}, look from ${if (it.fromPicture == true) "the second picture" else "the list"}")
                    done(it)
                }.onFailure { e ->
                    ErrorReport.record(e)
                    done(null)
                    if (e is com.abrah.nightmare.vlm.VisionDescriber.DidNotLoad) promptModelFailed(e.kind, promptModelReport("the character swap", e.message.orEmpty(), e, listOf(say))) { swapPrompt(nodeId, param, second, done) }
                    else if (e is com.abrah.nightmare.vlm.SwapNames.Unreadable) toast(text(R.string.swap_no_list))
                    else enhanceFailed("the character swap", e, listOf(say))
                }
            } finally {
                vd.endWriting()
            }
        }
    }

    /**
     * ⭐ Where the person to replace stands, in thousandths of the framed picture. ⚠ With taps in the mask it is the taps' own shape, before any
     * painting or growing: a wide mask over two people names either of them (the study: 12 of 12 against 10 of 11).
     */
    private fun swapBox(
        n: com.abrah.nightmare.Node, p: Map<String, String>, src: Bitmap, w: Int, h: Int,
        objects: com.abrah.nightmare.AddObjects.Render?, maskPicture: Bitmap?,
    ): DoubleArray? {
        val taps = com.abrah.nightmare.MaskState(com.abrah.nightmare.MaskNode.stateOf(n).ops.filterIsInstance<com.abrah.nightmare.MaskOp.Tap>())
        fun box(s: com.abrah.nightmare.MaskState) =
            com.abrah.nightmare.vlm.SwapPrompt.boxOf(com.abrah.nightmare.MaskRaster.rasterise(framed(s, p), w, h))
        return (if (taps.ops.isEmpty()) null else box(resolvedMask(taps, src, find = true))) ?: box(framedMask(n, p, src, objects, maskPicture, find = true))
    }

    /** ⭐ A model Enhance can be told to run on: its [com.abrah.nightmare.vlm.PromptSources.Kind] by name, and as a person reads it. */
    data class PromptChoice(val kind: String, val label: String)

    private fun promptChoices(): List<PromptChoice> =
        com.abrah.nightmare.vlm.VisionDescriber.enhanceChoices(getApplication()).filter { !it.shipped }.map {
            PromptChoice(it.kind.name, it.from?.let { from -> text(R.string.prompt_model_option, it.kind.label, from) } ?: it.kind.label)
        }

    /** ⭐ A picked model did not load, and is not offered again: said in one sentence, with the usual download unless that is here. */
    internal fun promptModelFailed(kind: com.abrah.nightmare.vlm.PromptSources.Kind, log: String? = null, again: () -> Unit) {
        val said = text(R.string.prompt_model_did_not_load, kind.label)
        val vd = com.abrah.nightmare.vlm.VisionDescriber
        if (vd.isInstalled(getApplication())) return failed(com.abrah.nightmare.canvas.ENHANCE, said, log)
        cancelPendingDescribe()
        pendingDescribe = Pair(again, {})
        refreshDescribe()
        missingModel = MissingModel.Describe(vd.missing(getApplication()), forEnhance = true, failed = said, failedLog = log, instead = promptChoices())
    }

    /** ⭐⭐ The log behind a prompt model's failure ([ErrorReport.ofPromptModel]). [words]: the person's own texts, which are never in it. */
    internal fun promptModelReport(what: String, said: String, e: Throwable, words: List<String>): String = ErrorReport.ofPromptModel(
        getApplication(), what, said, com.abrah.nightmare.vlm.PromptModelLog.of(e) ?: com.abrah.nightmare.vlm.VisionDescriber.lastLog(chat = false), e,
        words + privateTexts(),
    )

    private fun enhanceFailed(what: String, e: Throwable, words: List<String>) {
        val said = text(R.string.enhance_failed, e.message ?: e.javaClass.simpleName)
        failed(com.abrah.nightmare.canvas.ENHANCE, said, promptModelReport(what, said, e, words))
    }

    /** ⭐ The popup's "Use …": picked as in Enhance's window, and what was asked for goes on. */
    fun usePromptModel(choice: PromptChoice) {
        val ctx = getApplication<Application>()
        com.abrah.nightmare.vlm.PromptSources.kindNamed(choice.kind)?.let { com.abrah.nightmare.vlm.EnhanceSettings.setModel(ctx, it) }
        val go = pendingDescribe?.first
        pendingDescribe = null
        missingModel = null
        go?.invoke()
    }

    /**
     * ⭐ TG-009: the Enhance and Describe dialogs' link while an image model's encoder stands in: the shipped model's
     * download popup, nothing to run after it.
     */
    fun offerPromptModel(forEnhance: Boolean) {
        val vd = com.abrah.nightmare.vlm.VisionDescriber
        if (vd.isInstalled(getApplication())) return
        cancelPendingDescribe()
        refreshDescribe()
        missingModel = MissingModel.Describe(vd.missing(getApplication()), forEnhance)
    }

    /**
     * ⭐ The Chat's model on this phone, asked for as Enhance's is: when the setup that names it is saved, and at a Send without it.
     * Nothing runs after it: the message is still in the box.
     */
    private fun offerChatModel() {
        cancelPendingDescribe()
        refreshDescribe()
        missingModel = MissingModel.Describe(com.abrah.nightmare.vlm.PhoneChat.missing(getApplication()), forChat = true)
    }

    private fun chatModelMissing() = agent.config.provider == com.abrah.nightmare.agent.Provider.PHONE &&
        !com.abrah.nightmare.vlm.PhoneChat.isInstalled(getApplication())

    fun saveChatSetup(input: com.abrah.nightmare.agent.SetupInput) {
        agent.saveConfig(input)
        if (chatModelMissing()) offerChatModel()
    }

    /** ⭐ Send. False = not sent, and the box keeps the words: the phone's model is not here yet, or the setup is not finished. */
    fun sendChat(text: String): Boolean {
        if (chatModelMissing()) { offerChatModel(); return false }
        return agent.send(text)
    }

    // ---- prompt translation (docs/TRANSLATE.md) ----------------------------

    /**
     * ⭐ Settings' Translation rows — one per language, the same [ToolRow] the
     * segmenter and parser use, on the same one-download latch.
     */
    var translateRows by mutableStateOf<Map<com.abrah.nightmare.PromptTranslate.Source, com.abrah.nightmare.ui.ToolRow>>(emptyMap())
        private set

    fun refreshTranslation() {
        val ctx = getApplication<Application>()
        val tr = com.abrah.nightmare.PromptTranslate
        translateRows = com.abrah.nightmare.PromptTranslate.Source.entries.associateWith { src ->
            val here = tr.installed(ctx, src)
            com.abrah.nightmare.ui.ToolRow(
                label = ctx.getString(
                    if (src == com.abrah.nightmare.PromptTranslate.Source.RU) com.abrah.nightmare.R.string.translate_ru
                    else com.abrah.nightmare.R.string.translate_zh,
                ),
                bytes = src.bytes,
                installed = here,
                onDisk = if (here) tr.bytesOnDisk(ctx, src) else 0L,
                progress = if (installing == src.installId) installProgress else null,
            )
        }
    }

    /**
     * ⭐ The prompt a tap asked to translate while its model was missing —
     * translated the moment the download lands, so the user does not tap twice.
     */
    private var pendingTranslation: Triple<String, String, (String) -> Unit>? = null

    fun installTranslation(source: com.abrah.nightmare.PromptTranslate.Source) {
        if (installing != null) return
        val ctx = getApplication<Application>()
        installing = source.installId
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, source.bytes)
        refreshTranslation()
        val label = translateRows[source]?.label ?: source.name
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                com.abrah.nightmare.PromptTranslate.install(
                    ctx, source,
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                )
                viewModelScope.launch {
                    say("installed $label")
                    downloadSucceeded(label)
                    installing = null
                    installProgress = null
                    refreshTranslation()
                    pendingTranslation?.let { (node, param, done) ->
                        pendingTranslation = null
                        if (missingModel is MissingModel.Translate) missingModel = null
                        translatePrompt(node, param, done)
                    }
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch { downloadCancelled(); say("download cancelled", bad = true) }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    modelError = whyFailed(e)
                    downloadFailed(label, modelError!!)
                    say("install failed. $modelError", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    refreshTranslation()
                }
            }
        }
    }

    fun deleteTranslation(source: com.abrah.nightmare.PromptTranslate.Source) {
        viewModelScope.launch {
            com.abrah.nightmare.PromptTranslate.delete(getApplication(), source)
            say("deleted ${translateRows[source]?.label ?: source.name}")
            refreshTranslation()
        }
    }

    /**
     * ⭐⭐ Translate [param] of [nodeId] into English and write it back
     * (`docs/TRANSLATE.md`). [done] gets the new text, for a field holding its
     * own copy while focused. ⚠ A missing model asks with the SAME popup a
     * missing checkpoint does ([MissingModel.Translate]) and translates when it
     * lands.
     */
    fun translatePrompt(nodeId: String, param: String, done: (String) -> Unit = {}) {
        val ctx = getApplication<Application>()
        val text = canvas.workflow.graph.byId[nodeId]?.params?.get(param) ?: return
        val source = com.abrah.nightmare.PromptTranslate.detect(text) ?: return
        if (!com.abrah.nightmare.PromptTranslate.installed(ctx, source)) {
            pendingTranslation = Triple(nodeId, param, done)
            refreshTranslation()
            missingModel = MissingModel.Translate(source)
            return
        }
        viewModelScope.launch {
            val out = runCatching { com.abrah.nightmare.PromptTranslate.translate(ctx, text, source) }
            (out.exceptionOrNull() as? kotlinx.coroutines.CancellationException)?.let { throw it }
            out.onSuccess { english ->
                worked("translate")
                // ⚠ Only over the text it translated: typing during the translation
                // was overwritten by the result of the OLD text.
                if (canvas.workflow.graph.byId[nodeId]?.params?.get(param) != text) return@onSuccess
                editCanvas { s -> s.setParam(nodeId, param, english) }
                done(english)
            }.onFailure { e ->
                failed("translate", ctx.getString(com.abrah.nightmare.R.string.translate_failed, e.message ?: e.javaClass.simpleName), e)
            }
        }
    }

    // ---- the models folder (ModelStorage) ----------------------------------

    /** ⭐ Where models live now — Settings → Downloads' two radios. */
    var modelsPlace by mutableStateOf(ModelStorage.place(app))
        private set

    /** ⚠ Re-read on resume: the only way it changes is the system page we open. */
    var storageAccess by mutableStateOf(ModelStorage.hasAccess())
        private set

    /**
     * ⭐ What is still in the place NOT chosen — (items, bytes). A move that
     * was interrupted, or a `Download/Nightmare` that outlived an uninstall,
     * shows here with a Move button rather than being silently invisible.
     */
    var strandedModels by mutableStateOf(0 to 0L)
        private set

    /** ⭐ A move waiting for its confirm — where to, and what it will carry. */
    data class MovePlan(val to: ModelStorage.Place, val count: Int, val bytes: Long)

    var movePlan by mutableStateOf<MovePlan?>(null)
        internal set

    /** ⭐ Set when the system's All files access page must be opened; MainActivity does it. */
    var wantStorageAccess by mutableStateOf(false)
        private set

    private var pendingPlace: ModelStorage.Place? = null

    /** ⭐ The move's progress, for its card. Null when not moving. */
    val moveProgress: ModelInstaller.Progress?
        get() = if (installing == MOVE_ID) installProgress else null

    fun refreshStorage() {
        val ctx = getApplication<Application>()
        storageAccess = ModelStorage.hasAccess()
        modelsPlace = ModelStorage.place(ctx)
        val other = if (modelsPlace == ModelStorage.Place.APP) ModelStorage.Place.DOWNLOAD else ModelStorage.Place.APP
        viewModelScope.launch {
            // ⚠ Without access, `Download/` lists only what this install wrote —
            // a partial answer is worse than none here.
            strandedModels = withContext(Dispatchers.IO) {
                if (other == ModelStorage.Place.DOWNLOAD && !ModelStorage.hasAccess()) 0 to 0L
                else ModelStorage.contents(ctx, other).let { it.size to it.sumOf { p -> p.second } }
            }
        }
    }

    /**
     * ⭐⭐ Pick where models live. `Download/` needs All files access first,
     * asked HERE and nowhere else — the user's call, 2026-09-26. Anything in
     * the other place is offered as a move ([movePlan]); nothing there means
     * the switch is immediate.
     */
    fun chooseModelsPlace(to: ModelStorage.Place) {
        // ⚠ A toast: [say]'s log is on no screen, and the choice looked dead.
        if (working) { toast(text(R.string.models_place_busy)); return }
        val ctx = getApplication<Application>()
        if (to == ModelStorage.Place.DOWNLOAD && !ModelStorage.hasAccess()) {
            pendingPlace = to
            wantStorageAccess = true
            return
        }
        val from = if (to == ModelStorage.Place.APP) ModelStorage.Place.DOWNLOAD else ModelStorage.Place.APP
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                if (from == ModelStorage.Place.DOWNLOAD && !ModelStorage.hasAccess()) emptyList()
                else ModelStorage.contents(ctx, from)
            }
            if (items.isEmpty()) {
                if (to != ModelStorage.place(ctx)) {
                    ModelStorage.setPlace(ctx, to)
                    say("models now live in ${ModelStorage.rootFor(ctx, to).absolutePath}")
                    refreshModels()
                }
                refreshStorage()
            } else {
                movePlan = MovePlan(to, items.size, items.sumOf { it.second })
            }
        }
    }

    fun storageAccessPageOpened() { wantStorageAccess = false }

    /** ⚠ Called on RESUME: continue the choice that sent the person to the system page. */
    fun storageAccessReturned() {
        storageAccess = ModelStorage.hasAccess()
        val p = pendingPlace ?: return
        pendingPlace = null
        if (storageAccess) chooseModelsPlace(p)
        else say("All files access was not granted. Models stay in app storage", bad = true)
    }

    fun dismissMove() { movePlan = null }

    /**
     * ⭐⭐ Carry the models over. ⚠ The PLACE switches first, so what has
     * landed is used at once and an interruption leaves the rest as a
     * "still in …" line with a Move button, never a model nobody can find.
     * ⚠ The backend is stopped: it holds a model directory open by path.
     */
    fun confirmMove() {
        val plan = movePlan ?: return
        movePlan = null
        startMove(plan)
    }

    /**
     * ⭐⭐ A move the app was killed in the middle of, finished at the next
     * launch without asking again — the person already said Move.
     * ⚠ Needs All files access when `Download/` is either end; without it the
     * marker is dropped and the Settings line with its Move button remains.
     */
    private fun resumeMove() {
        val ctx = getApplication<Application>()
        val from = ModelStorage.pendingMove(ctx) ?: return
        val to = if (from == ModelStorage.Place.APP) ModelStorage.Place.DOWNLOAD else ModelStorage.Place.APP
        if (!ModelStorage.hasAccess()) {
            ModelStorage.setPendingMove(ctx, null)
            say("a models move was interrupted and cannot resume without All files access", bad = true)
            return
        }
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) { ModelStorage.contents(ctx, from) }
            if (items.isEmpty()) { ModelStorage.setPendingMove(ctx, null); return@launch }
            say("resuming the interrupted models move. ${items.size} item(s) left")
            startMove(MovePlan(to, items.size, items.sumOf { it.second }))
        }
    }

    private fun moveSucceeded(said: String) {
        DownloadNotice.done(getApplication(), text(R.string.models_moving), ok = true, detail = said)
        toast(said)
    }

    private fun startMove(plan: MovePlan) {
        if (working) { toast(text(R.string.models_place_busy)); return }
        // ⚠⚠ Process-wide, not this VM's `installing`: a move outlives a cleared VM (it
        // is blocking I/O), and the next VM's `resumeMove` started a SECOND move over
        // the same files while the first was still copying.
        if (!moveInFlight.compareAndSet(false, true)) { say("a models move is already running", bad = true); return }
        val ctx = getApplication<Application>()
        val from = if (plan.to == ModelStorage.Place.APP) ModelStorage.Place.DOWNLOAD else ModelStorage.Place.APP
        installing = MOVE_ID
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, plan.bytes)
        viewModelScope.launch {
            try {
                ops.stopBackend()
                // ⭐ Held up like a resident model, under its own reason ([BackendKeepAliveService.hold]).
                BackendKeepAliveService.hold(ctx, BackendKeepAliveService.MOVE, text(R.string.notification_moving_models))
                ModelStorage.setPendingMove(ctx, from)
                ModelStorage.setPlace(ctx, plan.to)
                modelsPlace = plan.to
                val kept = withContext(Dispatchers.IO) {
                    ModelStorage.move(
                        ctx, from, plan.to,
                        onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                        isCancelled = { cancelInstall },
                    )
                }
                ModelStorage.setPendingMove(ctx, null)
                // ⚠ Not [downloadSucceeded]: "Moving models downloaded".
                moveSucceeded(if (kept.isEmpty()) text(R.string.models_moved) else text(R.string.models_moved_kept, kept.size))
                say(
                    "moved ${plan.count} item(s) to ${ModelStorage.rootFor(ctx, plan.to).absolutePath}" +
                        if (kept.isEmpty()) "" else ". ${kept.size} file(s) were already there and stay behind",
                )
            } catch (e: ModelInstaller.Cancelled) {
                // ⚠ Stopped on purpose: nothing to resume at next launch.
                ModelStorage.setPendingMove(ctx, null)
                downloadCancelled()
                say("move stopped. What moved is in use, the rest is listed in Settings", bad = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                // ⚠ The VM went, not the move: keep the pending marker so the next
                // launch resumes it (the catch below cleared it and called it a failure).
                throw e
            } catch (e: Exception) {
                ErrorReport.record(e)
                modelError = e.message ?: e.javaClass.simpleName
                ModelStorage.setPendingMove(ctx, null)
                downloadFailed(text(R.string.models_moving), modelError!!)
                say("move failed. $modelError", bad = true)
            } finally {
                moveInFlight.set(false)
                BackendKeepAliveService.release(ctx, BackendKeepAliveService.MOVE)
                installing = null
                installProgress = null
                refreshModels()
                refreshStorage()
            }
        }
    }

    // ---- the DiT engine (notes/HANDOFF.md §7) ------------------------------

    /**
     * ⭐ Fetch `libdit_engine.so` on its own, for someone whose DiT weights
     * predate 1.5.502. ⚠ No Tools-tab row goes with it, deliberately: it is a
     * DEPENDENCY of a model rather than a thing to choose, it installs with the
     * weights, and a Delete button beside it would invite stranding 6.7 GB.
     */
    /**
     * ⭐ After an app update that changed the engine, fetch it at once, with no tap and no toast (a tester, Saved
     * #7286: "why after every update do I need to download the Flux.2/Z-Image engine"; the user's call 2026-10-29).
     * Only where a DiT model (Wan, Anima on CPU included) is already on the phone: someone on SD alone never pays
     * 23 MB for it. A Run before it lands shows the engine popup with this download's progress, which then turns
     * into Run ([missingInstalled]). A failure is logged only: that popup is still the way to retry.
     */
    private fun updateDitEngineQuietly() {
        val ctx = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val need = runCatching {
                // ⚠ ...or an upscaler it runs ([UpscalerCatalog.wantsEngine]): Remacri 4x alone needs it as a DiT model does.
                !com.abrah.nightmare.DitEngine.isInstalled(ctx) &&
                    (ModelCatalog.all.any { it.isDit && it.installed(ctx) } || UpscalerCatalog.wantsEngine(ctx))
            }.getOrDefault(false)
            if (need) withContext(kotlinx.coroutines.Dispatchers.Main) { installDitEngine(quiet = true) }
        }
    }

    fun installDitEngine(quiet: Boolean = false) {
        if (installing != null) return
        val ctx = getApplication<Application>()
        installing = MissingModel.Engine.installId
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("starting", 0, com.abrah.nightmare.DitEngine.BYTES)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                com.abrah.nightmare.DitEngine.install(
                    ctx,
                    // ⚠ Quiet: the progress feeds the engine popup, never a notification.
                    onProgress = { p -> viewModelScope.launch { if (quiet) installProgress = p else tickProgress(p) } },
                    isCancelled = { cancelInstall },
                )
                viewModelScope.launch {
                    say("installed ${com.abrah.nightmare.DitEngine.LABEL}" + if (quiet) " (after an update)" else "")
                    if (!quiet) downloadSucceeded(com.abrah.nightmare.DitEngine.LABEL)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    ErrorReport.record(e)
                    val why = whyFailed(e)
                    if (!quiet) {
                        modelError = why
                        downloadFailed(com.abrah.nightmare.DitEngine.LABEL, why)
                    }
                    say("install failed. $why", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                }
            }
        }
    }

    fun deleteSegmenter() {
        removing("deleted ${com.abrah.nightmare.segment.Segmenter.LABEL}", { refreshSegmenter() }, { com.abrah.nightmare.segment.Segmenter.isInstalled(getApplication()) }) { com.abrah.nightmare.segment.Segmenter.delete(getApplication()) }
    }

    // ---- embeddings (textual inversion) -------------------------------------
    //
    // ⭐ App-side growback of upstream's Embedding Manager — the BACKEND never
    // lost this (`docs/ARCHITECTURE.md`): `loadTextualInversions()` reads
    // every `.safetensors` in [BackendProcess.embeddingsDir] at launch and
    // matches a prompt token against a file's name, unmodified since the fork.

    /** ⭐ The Tools tab's installed-embeddings list. */
    var embeddingRows by mutableStateOf<List<com.abrah.nightmare.ui.EmbeddingRow>>(emptyList())
        private set

    fun refreshEmbeddings() {
        val dir = BackendProcess.embeddingsDir(getApplication())
        embeddingRows = dir.listFiles { f ->
            f.isFile && f.extension.equals("safetensors", ignoreCase = true)
        }.orEmpty()
            .map { com.abrah.nightmare.ui.EmbeddingRow(it.name, it.length()) }
            .sortedBy { it.name.lowercase() }
    }

    /**
     * ⭐⭐ The LoRA adapters on this device. DiT families only — a QNN
     * pipeline has nowhere to put one (`docs/ROADMAP.md` §2f).
     */
    var loraRows by mutableStateOf<List<com.abrah.nightmare.ui.EmbeddingRow>>(emptyList())
        private set

    /**
     * ⭐⭐ Bumped whenever `_loras` changes — an import, a delete.
     *
     * ⚠⚠ The node's LoRA picker reads the DIRECTORY, not [loraRows], because
     * the directory cannot be stale and the list depends on someone having
     * called [refreshLoras] first. But a directory read is not observable, so
     * an Add inside the picker would copy a file the open dialog never saw.
     * This integer is the dependency that makes the read re-run — the source of
     * truth stays the disk.
     */
    var loraEpoch by mutableStateOf(0)
        private set

    fun refreshLoras() {
        loraRows = BackendProcess.lorasDir(getApplication()).listFiles { f ->
            f.isFile && f.extension.equals("safetensors", ignoreCase = true)
        }.orEmpty()
            .map { com.abrah.nightmare.ui.EmbeddingRow(it.name, it.length()) }
            .sortedBy { it.name.lowercase() }
        loraEpoch++
    }

    /**
     * ⭐⭐ Bring a picked adapter into [BackendProcess.lorasDir] so that it exists
     * ONCE, there (TG-029; the owner's answer to Q-029, 2026-12-24: an import is
     * a move). The decisions are pure and tested in [LoraImport].
     *
     * ⚠⚠ Without All files access the copy is the point, not tidiness: the
     * engine cannot open a file left in `Download/` at all ("cannot register
     * LoRA source"), because the backend runs as this app's uid and scoped
     * storage does not reach another app's file there. That was measured
     * without the access (`docs/DIT-LORA.md`).
     *
     * In order ([LoraImport.plan]):
     * 1. ⚠⚠ Same file, ALWAYS checked, with or without All files access: a
     *    pick that resolves to a file directly in `_loras` is not copied onto
     *    itself and is never deleted (it is the only copy). The library is
     *    just read again. A pick whose id names no path (`msf:`, a number)
     *    from a local provider counts as that file when `_loras` holds its
     *    landing name at exactly its size ([LoraImport.sameAtDest], a `stat`:
     *    without All files access a folder listing can miss the file) AND the
     *    two read the same ([LoraImport.sameFileAtDest]): one of that name and
     *    size with other weights lands as `x_2`, and an unreadable one too.
     *    Without the access, a file there that the app cannot open is said so.
     * 2. Rename, no second copy ever on disk: a local path, All files access,
     *    models in Download/Nightmare, the same volume, and the pick NOT under
     *    a models root (a model's own `vae.safetensors` stays in its model).
     *    A rename that fails falls through to 3.
     * 3. Copy whole, then delete the original through its provider when
     *    [LoraImport.shouldDeleteSource] says so (a local provider that allows
     *    the delete, sizes equal, never a same-file pick or a model's part).
     *    ⚠ The delete is in runCatching: a delete that fails keeps the
     *    original and the import still succeeds. A cloud pick is always kept.
     *
     * ⚠⚠ Never over another LoRA (the owner's answer, 2026-12-24: keep both,
     * add _2). When `_loras` holds a DIFFERENT file under the landing name, the
     * pick lands under the next free one ([LoraImport.freeName]: `x_2`, `x_3`),
     * by the rename, the copy and the copy then delete alike. The installed LoRA
     * keeps its weights and its record (notes, favourite, weight, folder); the
     * new file gets a fresh one, and the line names the name it landed under.
     * ⚠ Unmeasured: a renamed-in file may keep the downloading app as its
     * MediaStore owner, so after All files access is revoked the backend may
     * not read it (a copied one is this app's own). Nothing is lost: granting
     * the access again brings it back, and a pick of it again says why.
     *
     * ⚠ Same validation as [importEmbedding], for the same reason: refuse a
     * file whose name does not end `.safetensors` rather than renaming it, and
     * take `File(displayName).name` so a provider's untrusted DISPLAY_NAME
     * cannot carry `../` out of the directory.
     */
    fun importLora(uri: android.net.Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val shown = uriDisplayName(uri).orEmpty()
            val result = importLock.withLock { runCatching {
                // ⭐ ONE query: the name, the provider's size and its flags.
                val doc = pickedDoc(uri)
                val displayName = doc.name.orEmpty()
                require(displayName.endsWith(".safetensors", ignoreCase = true)) {
                    ctx.getString(R.string.adapter_only_safetensors)
                }
                val dir = BackendProcess.lorasDir(ctx).apply { mkdirs() }
                fun canonical(p: String) = runCatching { java.io.File(p).canonicalPath }.getOrDefault(p)
                // ⭐ Where the picked document really is, when its id says so (no
                // access needed to read an id). Null: a cloud or media id, copy.
                val real = LoraImport.realPathOf(
                    uri.authority,
                    runCatching { android.provider.DocumentsContract.getDocumentId(uri) }.getOrNull(),
                    android.os.Environment.getExternalStorageDirectory().path,
                )?.let(::canonical)
                val roots = ModelStorage.Place.entries.map { ModelStorage.rootFor(ctx, it) }
                val where = LoraImport.Where(
                    lorasDir = canonical(dir.path),
                    primaryRoot = canonical(android.os.Environment.getExternalStorageDirectory().path),
                    modelRoots = roots.map { canonical(it.path) },
                    hasAccess = ModelStorage.hasAccess(),
                    sharedPlace = ModelStorage.place(ctx) == ModelStorage.Place.DOWNLOAD,
                )
                val safeName = LoraImport.destName(displayName, System.currentTimeMillis())
                val dest = java.io.File(dir, safeName)
                // ⭐ A stat of the one path, not a listing (LoraImport.sameAtDest).
                val destBytes = runCatching { dest.takeIf { it.isFile }?.length() }.getOrNull()
                // ⚠⚠ Name and size are not the same file: two rank-16 LoRAs of one
                // name are the same size to the byte. Read only when they match,
                // once each (LoraImport.contentOf; unknown is "different" for the
                // import and "maybe the same" for the delete).
                val pickMark by lazy { pickedMark(uri) }
                val atDest by lazy { LoraImport.contentOf(dest, pickMark) }
                val way = LoraImport.plan(real, where, LoraImport.sameFileAtDest(uri.authority, real, doc.bytes, destBytes) { atDest })
                if (way == LoraImport.Way.ALREADY_THERE) {
                    val there = if (real != null) java.io.File(real) else dest
                    // ⚠ With the access every file opens; without it a renamed-in
                    // file may not (its owner may be the app that downloaded it).
                    val readable = where.hasAccess || runCatching { java.io.FileInputStream(there).close() }.isSuccess
                    return@runCatching LoraLanded(there.name, LoraImport.Outcome.ALREADY_THERE, null, readable)
                }
                // ⚠ Before the rename too: a pick that is no LoRA is neither moved nor copied.
                refuseNotAdapter(uri, displayName, doc.bytes)
                // ⚠⚠ Not the same file (the rows above): never over the one there.
                // A taken name gives the next free one, for every way below.
                val name = LoraImport.freeName(safeName) { java.io.File(dir, it).exists() }
                val target = java.io.File(dir, name)
                val was = LoraLibrary.held(ctx, target)
                val folder = real?.let { java.io.File(it).parentFile?.name }
                if (way == LoraImport.Way.RENAME) {
                    val src = java.io.File(real!!)
                    if (src.isFile && !target.exists() && runCatching { src.renameTo(target) }.getOrDefault(false) && target.isFile) {
                        LoraLibrary.landed(ctx, target, was)
                        LoraInstall.forget(ctx, name)
                        return@runCatching LoraLanded(name, LoraImport.Outcome.MOVED, folder)
                    }
                }
                // ⚠ Asked BEFORE the copy: after it, the landed file itself would
                // match. Only for an id with no path, where the delete is possible.
                // ⚠⚠ A twin by name and size blocks the delete unless its content was
                // read and differs; the landing name in _loras by its stat too, as
                // a listing without All files access can miss it.
                val twin = real == null && uri.authority?.let { it in LoraImport.LOCAL_PROVIDERS } == true && doc.bytes > 0L &&
                    (LoraImport.mayBeAtDest(uri.authority, real, doc.bytes, destBytes) { atDest } ||
                        LoraImport.twinIn(roots, displayName, doc.bytes) { LoraImport.contentOf(it, pickMark) })
                requireRoomFor(dir, doc.bytes)
                copyWhole(target, replace = false) { ctx.contentResolver.openInputStream(uri) }
                LoraLibrary.landed(ctx, target, was)
                LoraInstall.forget(ctx, name)
                val deleted = LoraImport.shouldDeleteSource(
                    uri.authority, doc.flags, doc.bytes, target.length(), real, where, twin,
                ) && runCatching {
                    android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, uri)
                }.getOrDefault(false)
                LoraLanded(
                    name,
                    if (deleted) LoraImport.Outcome.COPIED_DELETED else LoraImport.Outcome.COPIED_KEPT,
                    folder,
                )
            } }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                result.fold(
                    onSuccess = { landed ->
                        adapterWorked(shown)
                        say(LoraImport.said(landed.name, landed.outcome, landed.folder, landed.readable), bad = !landed.readable)
                        toast(when {
                            !landed.readable -> text(R.string.adapter_no_access, landed.name)
                            landed.outcome == LoraImport.Outcome.ALREADY_THERE -> text(R.string.adapter_already, landed.name)
                            // ⚠ Their file is not where they picked it any more.
                            landed.outcome != LoraImport.Outcome.COPIED_KEPT && !landed.folder.isNullOrBlank() ->
                                text(R.string.adapter_imported_moved, landed.name, landed.folder)
                            else -> text(R.string.adapter_imported, landed.name)
                        })
                        if (landed.outcome == LoraImport.Outcome.ALREADY_THERE) refreshLoras() else loraAdded()
                    },
                    onFailure = { e ->
                        adapterFailed(shown, e)
                        say("LoRA import failed. ${e.message}", bad = true)
                    },
                )
            }
        }
    }

    /** The line [adapterFailed] put on Models. */
    private var adapterError: String? = null

    /**
     * ⭐ A LoRA or embedding import that failed is said at once, and stays to be read whole where a failed download is: on Models
     * and in the notifications. A toast alone cuts a long reason after two lines. ⚠ A full phone in the app's own words.
     */
    private fun adapterFailed(name: String, e: Throwable) {
        val ctx = getApplication<Application>()
        val why = CustomModels.importFailed(ctx, name, CustomModels.storageSaid(ctx, name, e))
        adapterError = why
        modelError = why
        DownloadNotice.importFailed(ctx, name.ifBlank { "LoRA" }, why)
        failed(MODELS, why, e)
    }

    private fun adapterWorked(name: String) {
        if (modelError != null && modelError == adapterError) modelError = null
        DownloadNotice.importWorked(getApplication(), name.ifBlank { "LoRA" })
    }

    /**
     * ⚠⚠ One LoRA or embedding import at a time. Each picks its free name ([LoraImport.freeName]) and then copies for
     * minutes: two picks of one name at once both chose the same `x_2`, wrote the one `x_2.part` together and the
     * second landed over the first. Held from the name choice to the landing, so the name is still free then.
     */
    private val importLock = kotlinx.coroutines.sync.Mutex()

    /** How [importLora] brought a LoRA in, for the line the user is told. */
    private data class LoraLanded(
        val name: String,
        val outcome: LoraImport.Outcome,
        val folder: String?,
        val readable: Boolean = true,
    )

    /**
     * ⭐ [LoraLibrary.markOf] of a picked document, read through its descriptor (two 1 MiB ends, not the whole file).
     * Null when it cannot be opened or read: [LoraImport.Content.UNKNOWN] then. A pipe that reports length 0 gives a
     * mark of length 0, which [LoraImport.contentOf] also takes as unknown (the sizes matched before it is asked).
     */
    private fun pickedMark(uri: android.net.Uri): String? = runCatching {
        getApplication<Application>().contentResolver.openFileDescriptor(uri, "r")?.let { pfd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).use { LoraLibrary.markOf(it.channel) }
        }
    }.getOrNull()

    /** What the picker's provider says of a document: its name, its SIZE (-1 unknown) and its flags (0 unknown). */
    private data class PickedDoc(val name: String?, val bytes: Long, val flags: Int)

    /**
     * ⭐ [PickedDoc] in ONE query. ⚠ A null projection, as [uriDisplayName]: a
     * provider that lacks a column (a share, a cloud drive) gives -1 or 0 for
     * it, and a document with no delete flag or no size is never deleted.
     */
    private fun pickedDoc(uri: android.net.Uri): PickedDoc =
        runCatching {
            getApplication<Application>().contentResolver
                .query(uri, null, null, null, null)?.use { c ->
                    if (!c.moveToFirst()) return@use null
                    fun col(name: String): Int? = c.getColumnIndex(name).takeIf { it >= 0 && !c.isNull(it) }
                    PickedDoc(
                        name = col(android.provider.OpenableColumns.DISPLAY_NAME)?.let { c.getString(it) },
                        bytes = col(android.provider.OpenableColumns.SIZE)?.let { c.getLong(it) } ?: -1L,
                        flags = col(android.provider.DocumentsContract.Document.COLUMN_FLAGS)?.let { c.getInt(it) } ?: 0,
                    )
                }
        }.getOrNull() ?: PickedDoc(null, -1L, 0)

    /**
     * ⭐ After a LoRA lands in `_loras` — by import or by the browser. ONE
     * function, so the two ways in cannot drift apart.
     * ⚠⚠ A LoRA is cached by NAME — see [HarnessOps.dropNodeCache].
     */
    private fun loraAdded() {
        refreshLoras()
        ops.dropNodeCache()
    }

    // ---- the LoRA browser (`docs/LORA-BROWSER.md`) ---------------------------

    private val LORA_INSTALL_PREFIX = "lora-"

    /** ⭐ Something else is downloading: says what, and nothing starts. ⚠ No queue for the browser's downloads (the owner's rule). */
    private fun waitsForDownload(version: LoraSources.Version): Boolean {
        val other = installing ?: return false
        // ⚠ By the file's own key: a Hugging Face version id is the same in every repo, and the tap said nothing.
        if (loraFetch?.first != version.fetchKey) toast(text(R.string.download_wait_for, downloadLabel(other)))
        return true
    }

    /** ⚠ What [downloadLabel] calls a LoRA download — the hit's name, by install id. */
    private val loraLabels = mutableMapOf<String, String>()

    /**
     * ⭐ The browser's download in flight: its file's key ([LoraSources.Version.fetchKey]) and progress. Driven by
     * [tickProgress] like every other installer's row; null when none.
     */
    var loraFetch by mutableStateOf<Pair<String, ModelInstaller.Progress>?>(null)
        private set

    /**
     * ⭐ Why the last browser download failed, by its file's key ([LoraSources.Version.fetchKey]). ⚠ The EXCEPTION,
     * not its message: a [LoraSources.Failure] decides which sentence the browser
     * says (region / key / early access), and a message cannot be matched safely.
     */
    var loraFetchError by mutableStateOf<Pair<String, Throwable>?>(null)
        private set

    /**
     * ⭐⭐ Download one LoRA version into `_loras` ([LoraInstall]).
     *
     * ⚠⚠ The SAME one-download latch as every installer ([installing]),
     * [tickProgress], the shade notice and [cancelModelInstall] — a second
     * download running beside a checkpoint's would split one connection two ways
     * and leave two progress owners.
     */
    fun downloadLora(label: String, version: LoraSources.Version) {
        if (waitsForDownload(version)) return
        val ctx = getApplication<Application>()
        val id = LORA_INSTALL_PREFIX + version.id
        loraLabels[id] = label
        installing = id
        cancelInstall = false
        loraFetchError = null
        val start = ModelInstaller.Progress("starting", 0, version.file?.bytes ?: 0)
        installProgress = start
        loraFetch = version.fetchKey to start
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val name = LoraInstall.install(
                    ctx, version, Prefs.civitaiKey.ifBlank { null },
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                )
                viewModelScope.launch {
                    say("downloaded LoRA $name")
                    loraAdded()
                    downloadSucceeded(label)
                }
            } catch (e: ModelInstaller.Cancelled) {
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Exception) {
                viewModelScope.launch {
                    // ⚠ A site saying no (region, key, early access) is not a bug to report.
                    if (e !is LoraSources.Failure) ErrorReport.record(e)
                    loraFetchError = version.fetchKey to e
                    downloadFailed(label, whyFailed(e))
                    say("LoRA download failed. ${e.message}", bad = true)
                }
            } finally {
                viewModelScope.launch {
                    installing = null
                    installProgress = null
                    loraFetch = null
                }
            }
        }
    }

    fun clearLoraFetchError() { loraFetchError = null }

    /**
     * ⭐⭐ TG-049: download one CivitAI checkpoint ([CheckpointInstall]) and import it as the Models "+" import does
     * ([CustomModels.importDit], the family read off its weights, else the browser's), then delete the download.
     * ⚠ The SAME one-download latch, progress and shade notice as [downloadLora]; the browser shows it on the version's
     * card ([loraFetch]). ⭐ A failure after the download keeps the file and its card offers Repair ([checkpointsKept]), as
     * Mr.J's; only a file the import refused itself is deleted ([MrjCatalog.keepsSaved]; the user's choice, 2026-12-24).
     */
    fun downloadCheckpoint(label: String, version: LoraSources.Version, target: LoraSources.Target) {
        if (waitsForDownload(version)) return
        val ctx = getApplication<Application>()
        val id = LORA_INSTALL_PREFIX + version.id
        loraLabels[id] = label
        installing = id
        cancelInstall = false
        loraFetchError = null
        modelError = null
        val start = ModelInstaller.Progress("starting", 0, version.file?.bytes ?: 0)
        installProgress = start
        loraFetch = version.fetchKey to start
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            var downloaded: java.io.File? = null
            // ⚠ Until the import says the file passed its checks, a failure is the file's, as in [installMrj].
            var refused = true
            try {
                val f = CheckpointInstall.download(
                    ctx, version, Prefs.civitaiKey.ifBlank { null }, CheckpointInstall.familyOf(target),
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                ).also { downloaded = it }
                val kind = CustomModels.sniffImport(version.file?.name) { java.io.FileInputStream(f) }
                if (kind == CustomModels.ImportKind.TextEncoder) throw java.io.IOException(ctx.getString(R.string.import_is_text_encoder))
                if (kind == CustomModels.ImportKind.Video) throw java.io.IOException(CustomModels.videoModelText(ctx))
                if (kind !is CustomModels.ImportKind.Checkpoint) {
                    throw java.io.IOException("this file is ${CustomModels.importKindName(kind)}, not a model this app imports")
                }
                val taken = ModelCatalog.builtIn.map { it.id }.toSet() + ModelCatalog.root(ctx).listFiles().orEmpty().map { it.name }
                val name = CustomModels.nameFromFile(version.file?.name, taken)
                val spec = CustomModels.importDit(
                    ctx, name, kind.family ?: CheckpointInstall.familyOf(target),
                    open = { java.io.FileInputStream(f) },
                    onProgress = { p -> viewModelScope.launch { tickProgress(p) } },
                    isCancelled = { cancelInstall },
                    onVerdict = { ok -> refused = !ok },
                )
                f.delete()
                val missing = spec.missing(ctx)
                viewModelScope.launch {
                    say("downloaded and imported ${spec.label} from CivitAI")
                    if (missing.isEmpty()) {
                        modelArrived(spec)
                    } else {
                        modelError = text(R.string.models_import_incomplete, spec.label, missing.joinToString())
                        downloadFailed(spec.label, modelError!!)
                    }
                    refreshModels()
                }
            } catch (e: ModelInstaller.Cancelled) {
                // ⚠ The part file stays: the next Download resumes it.
                viewModelScope.launch {
                    downloadCancelled()
                    say("download cancelled", bad = true)
                }
            } catch (e: Throwable) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                downloaded?.takeUnless { MrjCatalog.keepsSaved(e, refused) }?.delete()
                viewModelScope.launch {
                    if (e !is LoraSources.Failure) ErrorReport.record(e)
                    loraFetchError = version.fetchKey to e
                    downloadFailed(label, whyFailed(e))
                    say("checkpoint download failed. ${e.message}", bad = true)
                    refreshModels()
                }
            } finally {
                viewModelScope.launch {
                    checkpointsKept = CheckpointInstall.keptKeys(ctx)
                    installing = null
                    installProgress = null
                    loraFetch = null
                }
            }
        }
    }

    /** ⭐ The CivitAI versions downloaded and not imported yet ([CheckpointInstall.keptKeys]): Repair on their cards. */
    var checkpointsKept by mutableStateOf<Set<String>>(emptySet())
        private set

    /**
     * ⭐ Delete in the ⋮ of a kept checkpoint's card, after its confirm (review round 3, second reading): the download of an
     * import that keeps failing, or that a full phone cannot take, went only with Settings, Clean temp files.
     * ⚠ Not under a download: a Repair may be reading this file. ⚠ The failure under the card was this file's import, so it
     * goes with it. The files go on IO and what stays is said, as every Delete on Models ([removing]).
     */
    fun deleteKeptCheckpoint(label: String, version: LoraSources.Version) {
        if (installing != null) return
        val ctx = getApplication<Application>()
        val key = CheckpointInstall.keyOf(version)
        if (loraFetchError?.first == version.fetchKey) loraFetchError = null
        removing(
            "deleted the download of $label",
            refresh = { checkpointsKept = CheckpointInstall.keptKeys(ctx) },
            stays = { key in CheckpointInstall.keptKeys(ctx) },
        ) { CheckpointInstall.deleteKept(ctx, version) }
    }

    /** ⭐ [loraFetch] with the LoRA's NAME — what the chat's download card shows. */
    val loraDownload: Pair<String, ModelInstaller.Progress>?
        get() = loraFetch?.let { (v, p) -> (installing?.let { loraLabels[it] } ?: v) to p }

    /** ⭐ The browser, open on this family's LoRAs; null when closed. */
    var loraBrowser by mutableStateOf<LoraSources.Target?>(null)
        private set

    fun openLoraBrowser(target: LoraSources.Target) {
        loraFetchError = null
        refreshLoras()
        loraBrowserKind = LoraSources.Kind.LORA
        loraBrowser = target
    }

    /** ⭐ What the open browser finds ([LoraSources.Kind]): LoRAs from a node, checkpoints from the Models import. */
    var loraBrowserKind by mutableStateOf(LoraSources.Kind.LORA)
        private set

    /** ⭐ TG-049: the browser on CivitAI's checkpoints, from the Models "+" import. */
    fun openCheckpointBrowser() {
        importOpen = false
        loraFetchError = null
        checkpointsKept = CheckpointInstall.keptKeys(getApplication())
        loraBrowserKind = LoraSources.Kind.CHECKPOINT
        loraBrowser = LoraSources.CHECKPOINT_TARGETS.first()
    }

    fun closeLoraBrowser() { loraBrowser = null }

    /** ⭐ The Settings section a deep link opens on ([com.abrah.nightmare.ui.SettingsFocus]); null opens at the top. */
    var settingsFocus by mutableStateOf<com.abrah.nightmare.ui.SettingsFocus?>(null)
        private set

    /** ⭐ Settings, opened on [focus]: closes the browser and the library over it (the checkpoint browser's key link). */
    fun openSettingsAt(focus: com.abrah.nightmare.ui.SettingsFocus) {
        loraBrowser = null
        closeLibrary()
        settingsFocus = focus
        showCanvas = false
    }

    fun settingsFocusShown() { settingsFocus = null }

    /** ⭐ What the zoom mode goes back to: the view and what was chosen on it, and where its row stood on the settings page. */
    private data class ZoomVisit(val view: MainView, val chosen: Set<String>, val rowAt: Int, val editing: String?, val shows: MainView)
    private var zoomVisit by mutableStateOf<ZoomVisit?>(null)
    /** ⭐ The Default view's zoom mode is open. ⚠ Not kept over a restart: the app then opens as always, not in a mode out of nowhere. */
    val zoomOpen: Boolean get() = zoomVisit?.shows == MainView.NODES
    /** ⭐ …or the Advanced view's text size. */
    val textSizeOpen: Boolean get() = zoomVisit?.shows == MainView.GRAPH
    /** ⭐ For [com.abrah.nightmare.ui.SettingsFocus.ZOOM]: how far down the window the row stood. */
    var settingsRowAt = 0
        private set

    /** ⭐ Settings, Appearance: the zoom mode on the open flow, in the Default view whatever was on. */
    fun openZoom(rowAt: Int) = visit(MainView.NODES, rowAt)

    /** ⭐ …and the text size, in the Advanced view. */
    fun openTextSize(rowAt: Int) = visit(MainView.GRAPH, rowAt)

    private fun visit(shows: MainView, rowAt: Int) {
        zoomVisit = ZoomVisit(canvasView, if (canvas.multiSelect) canvas.selection else emptySet(), rowAt, canvas.editing, shows)
        showView(shows)
        // ⚠ A node's sheet left open there would lie over the panel.
        if (shows == MainView.GRAPH && canvas.editing != null) editCanvas { it.copy(editing = null) }
        showCanvas = true
    }

    /** ⭐ Done or Back: the view that was on, behind the settings page at the place it was at. */
    fun closeZoom() {
        val v = zoomVisit ?: return
        zoomVisit = null
        showView(v.view)
        val chosen = v.chosen.filter { it in canvas.workflow.graph.nodes.map { n -> n.id } }.toSet()
        if (chosen.isNotEmpty()) editCanvas { it.copy(multiSelect = true, selection = chosen) }
        // ⚠ The Default view's page is the node it had open, which Advanced lets go of.
        if (v.shows == MainView.GRAPH && v.view == MainView.NODES && v.editing != null && canvas.workflow.graph.byId.containsKey(v.editing)) editCanvas { it.copy(editing = v.editing) }
        settingsRowAt = v.rowAt
        openSettingsAt(if (v.shows == MainView.GRAPH) com.abrah.nightmare.ui.SettingsFocus.TEXT_SIZE else com.abrah.nightmare.ui.SettingsFocus.ZOOM)
    }

    /**
     * ⭐ STATE copies of [Prefs.civitaiKey] / [Prefs.matureContent] — a screen
     * reading the plain `Prefs` field never recomposes ([downloadBase]'s note).
     */
    var civitaiKey by mutableStateOf(Prefs.civitaiKey)
        private set
    var matureContent by mutableStateOf(Prefs.matureContent)
        private set

    fun chooseCivitaiKey(value: String) {
        Prefs.setCivitaiKey(getApplication(), value)
        civitaiKey = Prefs.civitaiKey
        toast(getApplication<Application>().getString(if (civitaiKey.isBlank()) R.string.lb_key_removed else R.string.lb_key_saved))
        // ⚠ A refusal that the new key may answer is stale now.
        if (loraFetchError?.second is LoraSources.Failure) loraFetchError = null
    }

    fun chooseMatureContent(value: Boolean) {
        Prefs.setMatureContent(getApplication(), value)
        matureContent = value
        // ⭐ It shows or hides the adult models too ([ModelSpec.mature]).
        refreshModels()
    }

    /**
     * ⭐⭐ The agent (`docs/AGENT-API.md` §4): its chat lives here so it survives the panel
     * closing. It edits and runs THIS canvas ([com.abrah.nightmare.agent.VmCanvasHost]), so its
     * renders autosave to Results like any Run.
     */
    val agent: com.abrah.nightmare.agent.AgentSession get() = agentLater.value

    /** ⭐ The Chat's half-written message, for [com.abrah.nightmare.ui.KeptDraft]. ⚠ Asked at every stop of the screen: it never makes the Chat. */
    var chatDraft: String
        get() = if (agentLater.isInitialized()) agent.draft else ""
        set(value) { if (value.isNotEmpty() || agentLater.isInitialized()) agent.draft = value }

    private val agentLater = lazy {
        com.abrah.nightmare.agent.AgentSession(
            getApplication(),
            com.abrah.nightmare.api.ApiCore(getApplication(), ops, holder = "agent"),
            com.abrah.nightmare.agent.VmCanvasHost(this),
            viewModelScope,
        )
    }

    /**
     * ⭐⭐ Which of the three views is showing (the user's design, 2026-10-08) — Agent, Nodes (the
     * inspector's pages, full screen) or Graph. Opens on [Prefs.defaultView]; until the person has
     * chosen one, on Nodes with the question asked ([askView]).
     */
    var mainView by mutableStateOf(Prefs.defaultView ?: MainView.NODES)
        private set
    var askView by mutableStateOf(Prefs.defaultView == null)
        private set
    /** ⭐ What Settings shows as the default view. */
    var defaultViewChoice by mutableStateOf(Prefs.defaultView ?: MainView.NODES)
        private set
    var nodesVertical by mutableStateOf(Prefs.nodesVertical)
        private set
    /** ⭐ [Prefs.defaultZoom]. */
    var defaultZoom by mutableStateOf(Prefs.defaultZoom)
        private set
    /** ⭐ Settings' "Hide chat view" ([Prefs.hideChat]). */
    var hideChat by mutableStateOf(Prefs.hideChat)
        private set

    /**
     * ⭐ Run [block] once the frame AFTER the next has started — i.e. after a view change has been
     * drawn. ⚠ Main thread. A plain `launch` runs before the frame, which is the delay this avoids.
     */
    private fun afterNextFrame(block: () -> Unit) {
        val c = runCatching { android.view.Choreographer.getInstance() }.getOrNull() ?: return block()
        c.postFrameCallback { c.postFrameCallback { block() } }
    }

    /** ⭐ The flow view (Agent · Nodes · Graph) last shown — where leaving the library returns. */
    private var lastFlowView: MainView = Prefs.defaultView ?: MainView.NODES

    /** ⭐ The flow view the canvas shows — [mainView], or the last one while a library sheet is up. */
    val canvasView: MainView get() = if (mainView.isCanvas) mainView else lastFlowView

    fun showView(view: MainView) {
        // ⚠ Chat hidden: nothing lands on it, whoever asks.
        val v = if (view == MainView.AGENT && hideChat) MainView.NODES else view
        // ⚠ The Nodes view pages by `editing`; carried into Graph it would open the sheet at once.
        if (v == MainView.GRAPH && mainView != MainView.GRAPH) editCanvas { it.copy(editing = null) }
        // ⚠ Choosing several nodes is Advanced's own: its row takes Run's place, and the other views have no Run but the bar's.
        if (v.isCanvas && v != MainView.GRAPH && canvas.multiSelect) editCanvas { it.clearSelection() }
        if (v.isCanvas) lastFlowView = v
        if (v != zoomVisit?.shows) zoomVisit = null
        mainView = v
    }

    /**
     * ⭐⭐ A shell tile tapped. The library's three go through their own openers, which refresh
     * what they list (models off main, saved flows, results).
     */
    fun openDestination(v: MainView) = when (v) {
        MainView.MODELS -> setModelsVisible(true)
        MainView.FLOWS -> setWorkflowsVisible(true)
        MainView.RESULTS -> setResultsVisible(true)
        else -> showView(v)
    }

    fun chooseDefaultView(v: MainView) {
        Prefs.setDefaultView(getApplication(), v)
        defaultViewChoice = v
        askView = false
        showView(v)
        startOffer = readStartOffer()
    }

    /**
     * ⭐ The first launch's second step, a fresh install only (the user, 2026-12-22): the small model or the best one this
     * phone runs. Null when there is nothing to ask. ⚠ Also read at a start, for an app closed between the two steps.
     */
    var startOffer by mutableStateOf(if (Prefs.defaultView == null) null else readStartOffer())
        private set

    private fun readStartOffer(): Recommended.Start? {
        if (!Prefs.startModelAsk) return null
        val ctx = getApplication<Application>()
        val offer = Recommended.start()?.takeIf { ModelCatalog.installed(ctx).isEmpty() }
        // ⚠ Nothing to ask is an answer too: a chip measured later must not bring the question up out of nowhere.
        if (offer == null) Prefs.startModelAnswered(ctx)
        return offer
    }

    /** ⭐ Not now, where the offer is one model ([Recommended.Start.quality] is null): answered, and Text to image asks when it is run. */
    fun dismissStartOffer() {
        Prefs.startModelAnswered(getApplication())
        startOffer = null
    }

    /**
     * ⭐ [spec] becomes the selected model and Text to image opens on it, with its download popup (the owner, 2026-12-25: the pick
     * looked like a download that never came). ⚠ Not now and Hide leave the page as it is, and Run asks again.
     */
    fun chooseStartModel(spec: ModelSpec) {
        Prefs.startModelAnswered(getApplication())
        startOffer = null
        val flow = com.abrah.nightmare.canvas.recipesWithId("txt2img").first()
        openUse(PendingUse(spec, title = "", offer = listOf(flow), unsavedFlow = false), flow)
        if (installing == null && missingModel == null) firstMissingOrAsk()
    }

    /**
     * ⭐ Whether Android's notification question may come up: after the first questions, and once the download popup is answered. ⚠ A
     * tapped Download answers it although the popup stays up with its bar: that download is what the notice is for, and without
     * the permission it said nothing in the shade.
     */
    val mayAskNotify: Boolean get() = !askView && startOffer == null && (missingModel == null || installing != null)

    fun chooseNodesVertical(on: Boolean) {
        Prefs.setNodesVertical(getApplication(), on)
        nodesVertical = on
    }

    fun chooseDefaultZoom(to: com.abrah.nightmare.ui.DefaultZoom) {
        Prefs.setDefaultZoom(getApplication(), to)
        defaultZoom = to
    }

    /** ⭐ [com.abrah.nightmare.canvas.CanvasText]: the canvas reads it there, so there is no copy of it here. */
    fun chooseCanvasText(to: com.abrah.nightmare.canvas.CanvasTextSize) = Prefs.setCanvasText(getApplication(), to)

    fun chooseHideChat(on: Boolean) {
        Prefs.setHideChat(getApplication(), on)
        hideChat = on
        if (on) leaveChatView()
    }

    // ⭐ The agent's handle on the canvas (`agent/CanvasHost.kt`) — thin, so the rules stay here.
    internal val installingNow: Boolean get() = installing != null
    /** ⚠ The newest install was cancelled: the next one's start clears it. */
    internal val installCancelled: Boolean get() = cancelInstall
    /** ⭐ A render has the canvas: no other flow replaces it ([refuseWhileRendering]). */
    // ⚠ A timed run that waits for a cooler battery has no picture's clock, and goes on with this flow all the same.
    internal val renderingNow: Boolean get() = rendersOn(desk)
    private fun rendersOn(d: FlowDesk) = d.runLog.running || renderStarting && runDesk === d || timedNow != null && !d.chat
    /** ⭐ …and either flow is being drawn: the engine is taken. */
    private val anyRendering: Boolean get() = desks().any(::rendersOn)

    /** ⭐⭐ The Chat opens [w] as its own flow. ⚠ The open one, its draft and the selected model are not touched. */
    internal fun openForAgent(w: Workflow, recipeId: String?): Unit = on(chatDesk) {
        val own = w.withoutEmptyControl()
        layOut(own, null)
        chatTakesAModelHere()
        laidOut(canvas.workflow)
        openedRecipeId = recipeId
    }

    /**
     * ⭐ The model the Chat used last, for a starter flow [w] it opens without naming one (Abraham, 2027-01-01). Null where [w] does not follow the
     * selected model, or cannot run that one.
     */
    internal fun chatsModelFor(w: Workflow): String? {
        val ctx = getApplication<Application>()
        val last = swapPrefs.getString(CHAT_MODEL_PREF, null)?.let { ModelCatalog.byId(it) }?.takeIf { it.id != SelectedModel.id && it.installed(ctx) } ?: return null
        return last.id.takeIf { modelsNamed(w).singleOrNull() == SelectedModel.id && keepsWires(w.graph, last) }
    }

    private fun modelsNamed(w: Workflow): List<String> = runCatching { contextKeyModels(w.graph, typesFor(w.graph)) }.getOrDefault(emptyList()).distinct()
    internal fun runJobNow(): kotlinx.coroutines.Job? = runJob

    /** ⚠ True while the AGENT's `run` tool is waiting on a canvas Run — its tool reports the result. */
    internal var agentRunning by mutableStateOf(false)

    /** ⭐ …and whether the person asked the Chat for a larger picture ([MediaOutputNode.forChat]). */
    @Volatile internal var agentUpscales = false

    /**
     * ⭐ [agentUpscales] of a Chat's Run that stopped at a window (a download, "Use X for this flow?"), for the Run that window starts
     * ([runFromWindow]). Null once the window is closed, or a Run is pressed anywhere else: that one is the person's.
     */
    private var chatWish: Boolean? = null

    /** The Chat's Run left this window open. */
    internal fun chatStoppedAtWindow(upscale: Boolean) { if (missingModel != null) chatWish = upscale }

    /** ⭐ Run in a download's window: the Run that stopped at it, begun again. ⚠ A Chat's is one plain Run, whatever batch is armed. */
    fun runFromWindow(): Unit = on(missingOn ?: desk) {
        val wish = chatWish
        val repaint = repaintWaits
        dismissMissingModel()
        // ⭐ It was asked for an object that is there: that one is repainted. ⚠ A plain Run rolls a seed and makes another.
        if (repaint != null && syncObject(repaint)) return@on
        if (wish == null) return@on runCanvasOrBatch()
        chatWish = wish
        runCanvas()
        viewModelScope.launch {
            // ⚠ Twice: a Run that learnt from its failure starts again by itself. Over, with no second window, the wish is used up.
            repeat(2) { runJob?.join() }
            if (missingModel == null) chatWish = null
        }
        Unit
    }

    /** ⭐ [w] as this Run takes it: the Chat's own enlarges only when that was asked for. */
    private fun asRun(w: Workflow): Workflow {
        if (!desk.chat) return w
        val asked = if (agentRunning) agentUpscales else chatWish ?: return w
        return w.copy(graph = MediaOutputNode.forChat(w.graph, asked, typesFor(w.graph)))
    }

    /**
     * ⭐ The last Run's lines as the Chat's log shares them. ⚠⚠ That log goes to strangers: a prompt node keeps its time alone (a short prompt is
     * found by no search), and every text a person wrote, a key, an address and a folder is taken out ([ErrorReport]).
     */
    internal fun runLinesToShare(): List<String> {
        val g = canvas.workflow.graph
        val prompts = g.nodes.filter { it.type == PromptNode.name }.map { logName(it.id) }.toSet()
        val words = privateTexts()
        val files = com.abrah.nightmare.agent.PickedForAgent.addressesIn(g)
        return history.nodeLines().map { l ->
            val line = if (prompts.any { l.removePrefix("⚠ ").startsWith("$it: ") }) l.substringBefore("  ·  ") else l
            ErrorReport.redact(ErrorReport.withoutPrivate(com.abrah.nightmare.agent.PickedForAgent.withoutAddresses(line, files), emptyList()), words)
        }
    }

    /**
     * ⭐⭐ Where a finished Run's picture is shown (the user's call, 2026-10-08): the Nodes view
     * turns to the output node; Run pressed in the Agent view puts the picture in the chat; a run
     * the AGENT started reports through its own tool; Graph stays put — a builder keeps their place.
     */
    /**
     * ⭐⭐ A chain's PARTS, kept beside the film (GitHub #29, the user's call 2026-10-15: "keep all
     * automatically", with the picture each started from). One group in Results, in graph order:
     * each node's start picture, then its own clip. Only when the Run made a chain, i.e. some video
     * node's film is longer than its own part ([com.abrah.nightmare.npu.FilmJoin]).
     * ⚠ A poster the bounded store dropped during a long chain is read back off its clip.
     */
    private fun keepChainParts(r: GraphRun, ran: com.abrah.nightmare.canvas.Workflow) {
        val order = (topoSort(ran.graph) as? Order.Ok)?.nodes ?: ran.graph.nodes
        val parts = order.mapNotNull { n -> (r.outputs[n.id] as? Value.Video)?.takeIf { it.part != null }?.let { n.id to it } }
        if (parts.none { (_, v) -> v.path != v.part }) return
        val batchId = "c" + System.currentTimeMillis()
        for ((id, v) in parts) {
            val part = java.io.File(v.part!!).takeIf { it.isFile } ?: continue
            v.startId?.takeIf { s -> ops.images.get(s) != null && kept.none { it.imageId == s } }?.let { s ->
                keepResult(s, ran, batchId = batchId, batchLabel = "$id start", auto = true, from = id)
            }
            val posterId = com.abrah.nightmare.npu.VideoWriter.posterIdFor(part)
            if (ops.images.get(posterId) == null) {
                com.abrah.nightmare.npu.FilmJoin.firstFrame(part)?.let { ops.images.put(it, id = posterId) }
            }
            if (kept.none { it.imageId == posterId }) {
                keepResult(posterId, ran, batchId = batchId, batchLabel = "$id clip", auto = true, from = id, video = part)
            }
        }
    }

    private fun afterCanvasRun(r: GraphRun) {
        if (r.error != null || agentRunning) return
        val outs = canvas.workflow.graph.nodes.filter { it.type == MediaOutputNode.name && r.outputs[it.id] != null }
        val first = outs.firstOrNull() ?: return
        // ⚠ By the flow that ran, not by the view: a Run of Default's that ends while the Chat is open is none of the Chat's.
        if (desk.chat) agent.showPictures(
            outs.mapNotNull { n ->
                val id = canvas.previews[n.id]?.first ?: return@mapNotNull null
                ops.images.get(id)?.let { rememberForChat(n.id, id); com.abrah.nightmare.agent.AgentSession.Made(it, canvas.videos[n.id], n.id, id) }
            },
        ) else if (mainView == MainView.NODES) editCanvas { it.copy(editing = first.id) }
    }
    internal fun imageOf(id: String): android.graphics.Bitmap? = ops.images.get(id)

    /** ⭐ Settings → API (`docs/AGENT-API.md`): on/off, its token and where it listens. */
    var apiOn by mutableStateOf(com.abrah.nightmare.api.ApiSettings.enabled(app))
        private set
    var apiToken by mutableStateOf("")
        private set
    var apiAddresses by mutableStateOf(emptyList<String>())
        private set
    var apiCors by mutableStateOf(com.abrah.nightmare.api.ApiSettings.cors(app))
        private set

    /** ⭐ Settings → API → Allow browser pages (GitHub #54): read per call, so no restart. */
    fun chooseApiCors(on: Boolean) {
        com.abrah.nightmare.api.ApiSettings.setCors(getApplication(), on)
        apiCors = on
    }

    /** ⭐ Android 17 keeps the Wi-Fi's devices out until the person allows it ([LocalNetwork]). */
    var apiLanBlocked by mutableStateOf(false)
        private set

    /** ⚠ Read again whenever Settings shows: the notification's Stop changes it behind this. */
    fun refreshApi() {
        val ctx = getApplication<Application>()
        apiOn = com.abrah.nightmare.api.ApiSettings.enabled(ctx)
        apiToken = if (apiOn) com.abrah.nightmare.api.ApiSettings.token(ctx) else ""
        apiAddresses = if (apiOn) com.abrah.nightmare.api.ApiService.addresses(ctx) else emptyList()
        apiLanBlocked = !LocalNetwork.allowed(ctx)
    }

    fun chooseApi(on: Boolean) {
        val ctx = getApplication<Application>()
        com.abrah.nightmare.api.ApiSettings.setEnabled(ctx, on)
        com.abrah.nightmare.api.ApiService.syncWith(ctx)
        refreshApi()
    }

    fun regenerateApiToken() {
        com.abrah.nightmare.api.ApiSettings.regenerate(getApplication())
        refreshApi()
    }

    fun importEmbedding(uri: android.net.Uri) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val shown = uriDisplayName(uri).orEmpty()
            val result = importLock.withLock { runCatching {
                // ⚠⚠ **Validated by extension, matching upstream exactly** —
                // `local-dream`'s own `importEmbedding` refuses a picked file
                // whose name does not end `.safetensors` rather than silently
                // renaming it. Asked for 2026-09-19: *"i hope u atleast used
                // the same validation of their files as local dream does"* —
                // it did not; this used to APPEND the extension onto whatever
                // was picked, which would have happily copied in a `.jpg` and
                // called it a `.safetensors`. ⚠ By the ORIGINAL display name,
                // before it is sanitised to a bare filename below — sanitising
                // first would let a name like "photo.jpg.safetensors" (an
                // unlikely but possible provider quirk) pass a check it
                // should not.
                // ⭐ ONE query: the name and the provider's size (the same-file check).
                val doc = pickedDoc(uri)
                val displayName = doc.name.orEmpty()
                require(displayName.endsWith(".safetensors", ignoreCase = true)) {
                    ctx.getString(R.string.adapter_only_safetensors)
                }
                val dir = BackendProcess.embeddingsDir(ctx).apply { mkdirs() }
                refuseNotAdapter(uri, displayName, doc.bytes)
                // ⚠⚠ `.name`, never the raw display name: a content provider's
                // DISPLAY_NAME is untrusted text, and the same zip-slip shape
                // `PluginInstaller` guards against (a name carrying `../`)
                // would write outside [dir] if used as-is.
                val safeName = LoraImport.embeddingName(displayName)
                    .ifBlank { "embedding_${System.currentTimeMillis()}.safetensors" }
                // ⚠⚠ The LoRA rule (the owner's answer, 2026-12-24: keep both,
                // add _2): the very same file is not copied again, and a
                // DIFFERENT file under that name keeps it; the pick takes the
                // next free name ([LoraImport.freeName]) instead of replacing it.
                fun canonical(p: String) = runCatching { java.io.File(p).canonicalPath }.getOrDefault(p)
                val real = LoraImport.realPathOf(
                    uri.authority,
                    runCatching { android.provider.DocumentsContract.getDocumentId(uri) }.getOrNull(),
                    android.os.Environment.getExternalStorageDirectory().path,
                )?.let(::canonical)
                val first = java.io.File(dir, safeName)
                val firstBytes = runCatching { first.takeIf { it.isFile }?.length() }.getOrNull()
                // ⚠ Name and size, then content (LoraImport.contentOf): unknown is a different file, it lands as _2.
                val pickMark by lazy { pickedMark(uri) }
                if (LoraImport.isAlreadyIn(canonical(dir.path), uri.authority, real, doc.bytes, firstBytes) { LoraImport.contentOf(first, pickMark) }) {
                    return@runCatching (if (real != null) java.io.File(real).name else safeName) to false
                }
                val name = LoraImport.freeName(safeName) { java.io.File(dir, it).exists() }
                requireRoomFor(dir, doc.bytes)
                copyWhole(java.io.File(dir, name), replace = false) { ctx.contentResolver.openInputStream(uri) }
                name to true
            } }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                result.fold(
                    onSuccess = { (name, copied) ->
                        adapterWorked(shown)
                        say(if (copied) "imported embedding $name" else "embedding $name is already in the embeddings folder")
                        toast(text(if (copied) R.string.adapter_imported else R.string.adapter_already, name))
                        if (copied) embeddingsChanged() else refreshEmbeddings()
                    },
                    onFailure = {
                        adapterFailed(shown, it)
                        say("embedding import failed. ${it.message}", bad = true)
                    },
                )
            }
        }
    }

    /**
     * ⚠ Stripped to its last segment before it reaches [java.io.File], the
     * same reason [deleteEmbedding] does it — a name that came back from a UI
     * row is still a name this function did not produce.
     *
     * ⚠⚠ No "is a graph using it" guard, and deliberately: the `loras` param
     * holds NAMES, and a node naming a file that is gone refuses at Run by that
     * name ([SdSampler.parseLoras]). That is a better failure than a delete
     * refused on behalf of a workflow the user may not have open.
     */
    fun deleteLora(name: String) {
        val f = java.io.File(BackendProcess.lorasDir(getApplication()), java.io.File(name).name)
        LoraLibrary.leaving(getApplication(), f)
        if (f.delete()) {
            LoraInstall.forget(getApplication(), f.name)
            say("deleted LoRA $name")
        }
        refreshLoras()
        // ⚠ …and on the way out too: a node still naming it must now REFUSE,
        // not serve the picture it made while the file was there.
        ops.dropNodeCache()
    }

    fun deleteEmbedding(name: String) {
        // ⚠ Same reason as the import path: never trust a name handed back to
        // this function into a raw `File(dir, name)` without stripping it to
        // its last segment first.
        val f = java.io.File(BackendProcess.embeddingsDir(getApplication()), java.io.File(name).name)
        if (f.delete()) say("deleted embedding $name")
        embeddingsChanged()
    }

    /**
     * ⭐ An embedding came or went: no node keeps a picture made before it, in the canvas or the API ([RenderSettings]), and the next
     * Run starts the engine again with the new set ([BackendProcess.embeddingsStale]). ⚠ A run under way ends as it began.
     */
    private fun embeddingsChanged() {
        refreshEmbeddings()
        RenderSettings.changed()
    }

    /**
     * ⚠ No "is it selected" guard, unlike [deleteModel]: nothing global points
     * at an upscaler. A NODE may name one, and that node fails with a sentence
     * telling the user to install it — which is the right failure, and a far
     * better one than refusing the delete on behalf of a graph they may not
     * even have open.
     */
    fun deleteUpscaler(spec: UpscalerSpec) {
        val ctx = getApplication<Application>()
        // ⚠ Local Dream's copy is used in place and never deleted from here ([LocalDreamModels]).
        if (LocalDreamModels.owns(spec.dir(ctx))) {
            modelError = ctx.getString(R.string.ld_delete_refused, spec.label)
            return
        }
        removing("deleted ${spec.label}", { refreshUpscalers() }, { spec.ownInstalled(ctx) }) { UpscalerCatalog.delete(ctx, spec) }
    }

    /**
     * ⭐ Bring your own upscaler — a bare `.bin`, the same way a checkpoint
     * is imported as a zip ([importModel]). Reported 2026-09-18.
     *
     * ⚠ Named from the provider's own file name, like [importNameFor] does
     * for a checkpoint — a picked file rarely has a name a user would choose
     * to type twice.
     */
    /** [display]: the picked file's name, asked by [importAny] off the main thread (a cloud drive takes seconds). */
    fun importUpscaler(uri: android.net.Uri, display: String, ext: String = "bin") {
        if (installing != null) return
        val ctx = getApplication<Application>()
        // ⭐ The banner, its Cancel and the message at the end, as every import has: it showed nothing until the new row.
        val shown = display.ifBlank { "upscaler.$ext" }
        importLatch = shown
        installing = shown
        cancelInstall = false
        modelError = null
        installProgress = ModelInstaller.Progress("importing", 0, 0)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val result = runCatching {
                // ⚠ Validated by extension, same reasoning and the same fix
                // as [importEmbedding] — there is no upstream reference for a
                // custom upscaler (local-dream has none), so this applies the
                // SAME rule for the same reason: a picked file with the wrong
                // extension should be refused, not silently accepted under a
                // name that implies it is something it is not.
                val displayName = display
                require(displayName.endsWith(".$ext", ignoreCase = true)) {
                    "only .bin, .pth and .safetensors files are supported"
                }
                val proposed = displayName.dropLast(ext.length + 1)
                val name = java.io.File(proposed).name.let {
                    if (UpscalerCatalog.isValidName(it)) it else "upscaler_${System.currentTimeMillis()}"
                }
                // ⭐ An ESRGAN runs on the DiT engine (backend 054): a phone with no DiT model has none yet (23 MB).
                // ⚠ Fetched after the import's own checks and before its copy ([UpscalerCatalog.importWithEngine]).
                UpscalerCatalog.importWithEngine(ctx, name, ext, { p -> viewModelScope.launch { tickProgress(p) } }, { cancelInstall }) {
                    ctx.contentResolver.openInputStream(uri)
                        ?: throw java.io.IOException("could not read that file")
                }
            }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                installing = null
                installProgress = null
                result.fold(
                    onSuccess = { spec ->
                        say("imported upscaler ${spec.label}")
                        downloadSucceeded(spec.label)
                        refreshUpscalers()
                    },
                    onFailure = {
                        if (it is ModelInstaller.Cancelled) return@fold downloadCancelled()
                        modelError = whyFailed(it, "could not import that upscaler. ${CustomModels.storageSaid(ctx, shown, it).message}")
                        downloadFailed(shown, modelError!!)
                    },
                )
                // ⚠ As every install: it clears the "app was busy" mark ([CrashReport]), else the next start told of a crash that was none.
                refreshModels()
            }
        }
    }

    /**
     * ⭐ ⋮ "8-step speed-up" on a MOSS import ([CustomModels.MOSS_NO_SPEED_MARK]): the switch, then every node on that
     * model takes its new steps, CFG and scheduler and keeps the rest ([CanvasState.takeRecipe]), so the next Run is the recipe it shows.
     * ⚠ [ModelSpec.dir], never [ModelSpec.home]: only Local Dream's models carry a home, so this and Rename were
     * unreachable on every import of ours from 1.6.163 to 1.6.273 (a tester's SDXL import, Saved #7783).
     */
    fun toggleMossSpeed(spec: ModelSpec) {
        val dir = spec.dir(getApplication())
        val on = spec.ownLora == null
        viewModelScope.launch {
            withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { CustomModels.setMossSpeed(dir, on) } }
            // ⚠ With saved defaults ([CustomModels.Config]) not one setting of the flow changes, but the picture does: neither the kept one nor
            // "nothing changed" ([SameRun]) may answer the next Run.
            ops.dropNodeCache()
            refreshModels(offMain = false)
            // ⭐ On an 8 Gen 1 this switches the route as well: a running engine is let go, as in [setRunOn].
            if (BackendProcess.launchedKey?.model == spec.id && !working && RunLock.heldBy == null && BackendProcess.hexRouteStale(spec.id)) stopBackend()
            val g = canvas.workflow.graph
            val types = typesFor(g)
            var next = canvas
            for (n in g.nodes) if (n.params["model"] == spec.id) next = next.takeRecipe(n.id, types)
            canvas = next
            changedByHand(g)
            say("${spec.label}: speed-up ${if (on) "on" else "off"}")
        }
    }

    /**
     * ⭐ Run on for one DiT model ([DitRoute], the user 2026-12-13). ⚠ A backend up for it was launched on the old route:
     * let go (not mid-render), so the next Run launches on the new one. The engine follows ([DitEngine.refresh]): one
     * model on the GPU fetches the GPU engine, which still runs the NPU.
     */
    fun setRunOn(spec: ModelSpec, on: RunOn) {
        val ctx = getApplication<Application>()
        // ⭐ One pick for the model, whichever mode it is in ([MossModes]).
        val modes = MossModes.all(spec).map { it.id }
        modes.forEach { DitRoute.set(ctx, it, on) }
        runOnEpoch++
        DitEngine.refresh(ctx)
        if (BackendProcess.launchedKey?.model in modes && !working && RunLock.heldBy == null) stopBackend()
        say("${spec.label}: run on ${on.name.lowercase()}")
        refreshModels()
    }

    /** ⭐ Decoder: Auto or Full for one DiT model ([DitDecoder]), from Run on's window. A running engine with the other one is let go, as in [setRunOn]. */
    fun setDecoder(spec: ModelSpec, full: Boolean) {
        val modes = MossModes.all(spec).map { it.id }
        modes.forEach { DitDecoder.set(getApplication(), it, full) }
        runOnEpoch++
        if (BackendProcess.launchedKey?.model in modes && !working && RunLock.heldBy == null) stopBackend()
        say("${spec.label}: decoder ${if (full) "full" else "auto"}")
        refreshModels()
    }

    /** ⭐ Run on for an ACE-Step model ([com.abrah.nightmare.music.MusicNode.runOnPick]), by its Model value. Its engine starts anew for every song. */
    fun setMusicRunOn(model: String, on: RunOn) {
        DitRoute.set(getApplication(), com.abrah.nightmare.music.MusicNode.runOnId(model), on)
        say("${com.abrah.nightmare.music.MusicNode.modelLabel(model)}: run on ${on.name.lowercase()}")
        refreshMusic()
        refreshMusicImports()
    }

    /** ⭐ An imported model's shown name ([CustomModels.Config.writeLabel]), in its own folder ([toggleMossSpeed]'s ⚠). */
    fun renameModel(spec: ModelSpec, name: String) {
        val dir = spec.dir(getApplication())
        if (name.isBlank()) return
        viewModelScope.launch {
            val r = withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { CustomModels.Config.writeLabel(dir, name) }
            }
            r.fold(
                onSuccess = { say("renamed ${spec.label} to ${name.trim()}") },
                onFailure = { e -> ErrorReport.record(e); modelError = e.message; say("could not rename. ${e.message}", bad = true) },
            )
            refreshModels()
        }
    }

    /**
     * ⭐ "Save as this model's defaults" on [nodeId]'s page: null where its model is not one of the person's own imports
     * ([com.abrah.nightmare.ui.ModelRow.canRename], the gate Rename has). ⚠ No shift: config.json has no key for it.
     */
    fun defaultsSaver(nodeId: String): (() -> Unit)? {
        val id = canvas.workflow.graph.byId[nodeId]?.takeIf { it.type in IMAGE_SAMPLER_TYPES }?.params?.get("model")
        val spec = modelRows.firstOrNull { it.spec.id == id && it.canRename }?.spec ?: return null
        return { saveModelDefaults(nodeId, spec) }
    }

    private fun saveModelDefaults(nodeId: String, spec: ModelSpec) {
        fun params(n: Node) = nodeTypes[n.type]?.effectiveParams(n) ?: n.params
        val p = params(canvas.workflow.graph.byId[nodeId] ?: return)
        val words = promptFeeding(nodeId)?.let(::params)
        val dir = spec.dir(getApplication())
        viewModelScope.launch {
            val r = withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    CustomModels.Config.writeDefaults(
                        dir, p["steps"]?.trim()?.toIntOrNull(), p["cfg"]?.trim()?.toDoubleOrNull(), p["scheduler"], words?.get("prompt"), words?.get("negative"),
                    )
                }
            }
            r.fold(
                onSuccess = { worked("defaults"); toast(text(R.string.model_defaults_saved)) },
                onFailure = { e -> failed("defaults", text(R.string.save_failed, e.message ?: e.toString()), e); say("could not save the defaults. ${e.message}", bad = true) },
            )
            refreshModels()
        }
    }

    /**
     * ⭐ [RunLogState.askedSteps] (GitHub #95: "show the actual step"): the sampler's own steps, unless a picture is wired
     * in. An img2img's denoise trims the count and its encode takes a slot, so it stays a percentage.
     */
    private fun askedStepsOf(id: String): Int? = canvas.workflow.graph.byId[id]
        ?.takeIf { isSampler(it.type) && "image" !in it.inputs }
        ?.let { n -> (NODE_TYPES[n.type]?.effectiveParams(n) ?: n.params)["steps"]?.trim()?.toIntOrNull()
            ?.let { if (HexMossKnobs.on(n)) it.coerceAtMost(HexMossKnobs.STEPS) else it } }

    fun deleteModel(spec: ModelSpec) {
        // ⚠ Review concurrency-2: an API or agent render is not the canvas's `busy`, so Delete stayed enabled under it,
        // stopped its backend and took the files it reads. Refused after the tap, in one sentence.
        RunLock.heldBy?.takeIf { it != BackendIdle.CANVAS }?.let {
            modelError = text(R.string.delete_busy_rendering)
            say("${spec.label} not deleted. $it is rendering", bad = true)
            return
        }
        val ctx = getApplication<Application>()
        // ⚠⚠ The FILES go on IO: a 3 GB SDXL folder on the shared-storage FUSE
        // mount took 4.9 s, all of it on the main thread (`Skipped 582 frames`,
        // 2026-10-05). Everything after it — the selection, the log — is main.
        viewModelScope.launch {
            val gone = withContext(kotlinx.coroutines.Dispatchers.IO) {
                // ⭐ One card, every mode's files. Each hands what another still needs on, so the last one leaves only what a model outside reads.
                runCatching { MossModes.all(spec).filter { it.id == spec.id || it.ownDir(ctx).isDirectory }.flatMap { ModelInstaller.delete(ctx, it) } }
            }
            gone.fold(
                onSuccess = { kept -> afterDelete(ctx, spec, kept) },
                onFailure = { e ->
                    ErrorReport.record(e)
                    modelError = e.message
                    say("could not delete. ${e.message}", bad = true)
                    refreshModels()
                },
            )
        }
    }

    private fun afterDelete(ctx: Application, spec: ModelSpec, kept: List<SharedFiles.Kept> = emptyList()) {
        try {
            say("deleted ${MossModes.nameOf(spec)}" + SharedFiles.keptNote(kept))
            val gone = MossModes.all(spec).map { it.id }
            // ⚠⚠ The SELECTION has to move with it. `SelectedModel` names a
            // catalogue entry, which still resolves after the files are gone --
            // so deleting the selected model left it selected, every new node
            // baked that id into its locked `model` param, and the graph then
            // held a mixture the user could not edit and could not run. The
            // executor reported that as "needs 2 backend contexts", which
            // describes our roadmap rather than their graph.
            if (SelectedModel.id in gone) {
                val next = ModelCatalog.installed(ctx).firstOrNull { it.id !in gone }
                    ?: ModelCatalog.byId(V1_MODEL)
                // ⭐ Saved #8050 (b): a saved flow that never named the deleted model is left as saved. [selectModel]
                // retargets every node on the canvas, so the open flow read as edited ("ruined, as if never saved").
                // Only a canvas that runs the deleted model is moved to the next one.
                val canvasUses = canvas.workflow.graph.nodes.any { it.params["model"] in gone }
                if (next != null && canvasUses) selectModel(next)
                else if (next != null) {
                    SelectedModel.set(ctx, next.id)
                    say("model set to ${next.label}")
                    if (BackendProcess.launchedKey?.model in gone) stopBackend()
                }
            }
        } catch (e: Exception) {
            ErrorReport.record(e)
            modelError = e.message
            say("could not delete. ${e.message}", bad = true)
        }
        refreshModels()
    }

    /**
     * ⚠⚠ Changing the model invalidates nothing automatically, and it must:
     * a running backend was launched with `--model_dir` for the OLD model, so
     * leaving it up would render every subsequent graph against the model the
     * user just switched away from -- silently, since the node's `model` param
     * only feeds the context key.
     */
    /**
     * ⭐⭐ A Use waiting on a flow choice — the model, and whether the open
     * canvas would be lost.
     *
     * ⚠⚠ Pressing Use has always retargeted whatever is on the canvas and
     * nothing else. A user who came to the Models tab to *start* something with
     * a checkpoint had to press Use, go to Flows, then pick a recipe — and if
     * the canvas held unsaved work, Use silently rewrote it on the way past.
     * Asked for 2026-09-15: offer the flows, and say what will be lost.
     */
    /**
     * ⭐⭐⭐ A Use waiting on a flow choice — for ANY kind of model.
     *
     * ⚠⚠ [spec] is null for an upscaler and for the video models, and that
     * nullability is the feature: they are not checkpoints, nothing selects
     * them globally, and there is nothing to retarget an open canvas at. What
     * they DO have is flows that use them, which is what a person pressing Use
     * is after — asked for 2026-09-20, *"video and upscaler models should also
     * have use btns"*.
     *
     * ⇒ Use means **open a flow that uses this thing**, and for a checkpoint
     * it additionally selects it. One rule for every caller, [offerUse].
     *
     * ⚠ [offer] is computed by the caller, never filtered in the dialog: a
     * checkpoint offers only the flows it can actually run ([Recipe.runsOn]).
     */
    data class PendingUse(
        val spec: ModelSpec?,
        val title: String,
        val offer: List<com.abrah.nightmare.canvas.Recipe>,
        val unsavedFlow: Boolean,
        /** ⭐ Use on Neodragon: the Video flow opens with its video node on Neodragon ([setVideoModel]). */
        val neodragon: Boolean = false,
        /** ⭐ The flow's video node becomes this type after it opens (Wan 2.2 14B, [setVideoModel]). */
        val videoType: String? = null,
        /** ⭐ Use on an upscaler: the flow's Output runs this one, not its default, the first installed (GitHub #99). */
        val upscaler: String? = null,
        /** ⭐ Use on a music card: the flow's Music node opens on this model ([com.abrah.nightmare.music.MusicNode.MODEL]). */
        val musicModel: String? = null,
    )

    var pendingUse by mutableStateOf<PendingUse?>(null)
        private set

    fun cancelUse() { pendingUse = null }

    /**
     * ⭐⭐ Every Use ends here. One flow: it opens at once. Two or more: the popup asks which (the user, 2026-12-19: a popup
     * only where there is a real choice). ⚠ The COUNT decides, never the kind of model: a model that gains a second flow
     * asks from then on, and nobody has to remember it here.
     */
    private fun offerUse(use: PendingUse) {
        val only = use.offer.singleOrNull()
        if (only != null) openUse(use, only) else pendingUse = use
    }

    /**
     * ⚠ "Unsaved" is the honest test: a canvas that came from a saved flow can
     * be reopened, one that did not cannot. [currentWorkflowName] is null for
     * exactly that second case.
     */
    fun askUse(spec: ModelSpec) {
        offerUse(PendingUse(
            spec,
            title = text(R.string.models_use_named, spec.label),
            // ⚠⚠ Only the flows this CHECKPOINT can run. `usesCheckpoint`
            // alone offered Inpaint on Z-Image ([Recipe.runsOn]).
            // ⚠ …and that this phone runs: Anima runs on an 8 Gen 1, its character flow from the 8 Gen 2 ([SnapRef]).
            offer = com.abrah.nightmare.canvas.RECIPES.filter { it.opensWith(spec, DeviceProbe.caps()) },
            unsavedFlow = unsavedFlow(),
        ))
    }

    /** ⭐ Use on an UPSCALER: no global selection. */
    fun askUseUpscaler(upscaler: UpscalerSpec) {
        offerUse(PendingUse(
            spec = null,
            title = text(R.string.models_use_named, upscaler.label),
            offer = com.abrah.nightmare.canvas.recipesWithId("upscale"),
            unsavedFlow = unsavedFlow(),
            upscaler = upscaler.id,
        ))
    }

    /**
     * ⭐ Use on a Wan model: Wan 2.2 Turbo offers Text and Image to video, Fun Control Motion transfer
     * (neither binds a global selection).
     */
    fun askUseWan(spec: ModelSpec = ModelCatalog.WAN22) {
        offerUse(PendingUse(
            spec = null,
            title = text(R.string.models_use_named, spec.label),
            offer = when (spec) {
                ModelCatalog.WAN22_FUN -> com.abrah.nightmare.canvas.recipesWithId(com.abrah.nightmare.canvas.MOTION)
                // ⭐ The one 14B download: image to video, and text to video through a picture first (`canvas.T2V14`).
                ModelCatalog.WAN22_A14B_I2V -> com.abrah.nightmare.canvas.recipesWithId(com.abrah.nightmare.canvas.I2V, com.abrah.nightmare.canvas.T2V14)
                // ⭐ Text to video only: the Text to video flow with its node swapped to the 1.3B.
                ModelCatalog.WAN21_NSFW13 -> com.abrah.nightmare.canvas.recipesWithId(com.abrah.nightmare.canvas.T2V)
                // ⭐ H3 from a prompt or a first frame; H3 Reference only in its own flow (a picture on `reference`).
                ModelCatalog.MINIMAX_H3 -> com.abrah.nightmare.canvas.recipesWithId(com.abrah.nightmare.canvas.T2V, com.abrah.nightmare.canvas.I2V)
                ModelCatalog.MINIMAX_H3_REF -> com.abrah.nightmare.canvas.recipesWithId(com.abrah.nightmare.canvas.H3REF)
                // ⚠ With [HexAnima.WAN_I2V] off the 8 Gen 1 makes clips from text only: one flow, so it opens at once.
                else -> if (HexAnima.wants(spec) && !HexAnima.WAN_I2V) com.abrah.nightmare.canvas.recipesWithId(com.abrah.nightmare.canvas.T2V)
                    else com.abrah.nightmare.canvas.recipesWithId(com.abrah.nightmare.canvas.T2V, com.abrah.nightmare.canvas.I2V)
            },
            unsavedFlow = unsavedFlow(),
            videoType = when (spec) {
                ModelCatalog.WAN22_A14B_I2V -> com.abrah.nightmare.npu.WanA14Node.name
                ModelCatalog.WAN21_NSFW13 -> com.abrah.nightmare.npu.WanNsfw13Node.name
                ModelCatalog.MINIMAX_H3, ModelCatalog.MINIMAX_H3_REF -> com.abrah.nightmare.npu.H3Node.name
                // ⚠ Named, not null: a flow reopens from its own autosave (1.6.257), so "keep the node" kept whatever
                // model it was last switched to, and Use on Wan 2.2 Turbo opened MiniMax H3 (the user, 2026-10-30).
                ModelCatalog.WAN22 -> com.abrah.nightmare.npu.WanVideoNode.name
                else -> null
            },
        ))
    }

    /** ⭐ Use on LivePortrait: Edit a face or Animate a portrait, [askUseWan]'s shape. */
    fun askUseLivePortrait() {
        offerUse(PendingUse(
            spec = null,
            title = text(R.string.models_use_named, com.abrah.nightmare.portrait.LivePortrait.LABEL),
            offer = com.abrah.nightmare.canvas.recipesWithId(com.abrah.nightmare.canvas.FACE_EDIT, com.abrah.nightmare.canvas.ANIMATE),
            unsavedFlow = unsavedFlow(),
        ))
    }

    /** ⭐ Use on a music card: the Music flow, its node on [model]. */
    fun askUseMusic(model: String) {
        offerUse(PendingUse(
            spec = null,
            title = text(R.string.models_use_named, com.abrah.nightmare.music.MusicNode.modelLabel(model)),
            offer = com.abrah.nightmare.canvas.recipesWithId(com.abrah.nightmare.canvas.MUSIC),
            unsavedFlow = unsavedFlow(),
            musicModel = model,
        ))
    }

    /** ⭐ Use on TRELLIS.2: the Image to 3D flow. */
    fun askUseTrellis() {
        offerUse(PendingUse(
            spec = null,
            title = text(R.string.models_use_named, com.abrah.nightmare.three.Trellis.LABEL),
            offer = com.abrah.nightmare.canvas.recipesWithId("image_to_3d"),
            unsavedFlow = unsavedFlow(),
        ))
    }

    /** ⭐ Use on Neodragon: Text or Image to video, the video node switched to Neodragon. */
    fun askUseVideo() {
        offerUse(PendingUse(
            spec = null,
            title = text(R.string.models_use_video),
            offer = com.abrah.nightmare.canvas.recipesWithId(com.abrah.nightmare.canvas.T2V, com.abrah.nightmare.canvas.I2V),
            unsavedFlow = unsavedFlow(),
            neodragon = true,
        ))
    }

    /**
     * ⭐ Use on the model the node already is: nothing to switch, but a blank or leftover opening prompt still becomes this
     * node's own, or H3's structured prompt never loads (a flow reopened from its autosave with the prompt cleared).
     * ⚠ [com.abrah.nightmare.npu.VideoPrompts.forNode], not `forType`: the 14B's text to video and H3's reference open on
     * prompts of their own, which `forType` would overwrite. Never over the person's own text.
     */
    private fun refillOpeningPrompt(node: Node) {
        val g = canvas.workflow.graph
        val prompt = node.inputs["prompt"]?.node?.let { g.byId[it] }
            ?.takeIf { it.type == com.abrah.nightmare.PromptNode.name } ?: return
        val current = prompt.params["prompt"].orEmpty()
        if (!com.abrah.nightmare.npu.VideoPrompts.isDefault(current)) return
        val opening = com.abrah.nightmare.npu.VideoPrompts.forNode(node, g) ?: return
        if (current == opening) return
        canvas = canvas.copy(workflow = canvas.workflow.copy(graph = Graph(
            g.nodes.map { if (it.id == prompt.id) it.copy(params = it.params + ("prompt" to opening)) else it },
        )))
        changedByHand(g)
    }

    /**
     * ⭐⭐ The video flows' model choice: the video node becomes Wan 2.2 (`wan.sample`) or Neodragon
     * (`nd.sample`), keeping its id, wires, framing and every setting the new type has too, as Swap flow does
     * ([swapVideoFlow]): parts, their prompts and Smooth motion were lost by a look at another model. Size and length go back
     * to the new type's own (theirs differ), and a LoRA fits one model only. The user's call, 2026-10-15: Wan by default.
     * ⚠ [com.abrah.nightmare.npu.WanVideoNode.FOLLOW_PICTURE] stays on every type: it says what the wired picture is, and every
     * Wan node follows it. Dropped, a clip back on the 14B cut a strip out of its picture again.
     */
    fun setVideoModel(nodeId: String, newType: String) {
        val g = canvas.workflow.graph
        val node = g.byId[nodeId] ?: return
        if (newType !in com.abrah.nightmare.VIDEO_MODEL_TYPES) return
        if (node.type == newType) { refillOpeningPrompt(node); return }
        val ports = nodeTypes[newType]?.inputs?.map { it.name }?.toSet().orEmpty()
        val outs = nodeTypes[newType]?.outputs?.map { it.name }?.toSet().orEmpty()
        val declared = nodeTypes[newType]?.widgets?.map { it.name }?.toSet().orEmpty()
        val keep = node.params.filterKeys {
            (it in declared && it !in VIDEO_MODEL_OWN) || it in setOf("seed", "x", "y", "w", "h", com.abrah.nightmare.npu.WanVideoNode.FOLLOW_PICTURE)
        }
        // ⭐ The wired prompt becomes the new model's opening prompt ([com.abrah.nightmare.npu.VideoPrompts]) while it is
        // still an opening prompt or empty, never over the person's own text: MiniMax H3 opens on its structured prompt.
        val promptId = node.inputs["prompt"]?.node
        val swapPrompt = g.byId[promptId]?.takeIf { p ->
            p.type == com.abrah.nightmare.PromptNode.name && com.abrah.nightmare.npu.VideoPrompts.isDefault(p.params["prompt"].orEmpty())
        }
        val newPrompt = com.abrah.nightmare.npu.VideoPrompts.forType(newType, i2v = "image" in ports && node.inputs["image"] != null)
        val next = Graph(
            g.nodes.map { n ->
                when {
                    n.id == swapPrompt?.id -> n.copy(params = n.params + ("prompt" to newPrompt))
                    n.id == nodeId -> n.copy(type = newType, params = keep, inputs = n.inputs.filterKeys { it in ports })
                    // ⚠ A wire from a port the new type lacks (Wan's `last_frame`) is dropped.
                    else -> n.copy(inputs = n.inputs.filterValues { s -> s.node != nodeId || s.port == null || s.port in outs })
                }
            }
        )
        canvas = canvas.copy(workflow = canvas.workflow.copy(graph = next))
        changedByHand(g)
        say("video model: ${nodeTypes[newType]?.paletteName ?: newType}")
    }

    /** ⚠ A video model's own, never carried to another ([setVideoModel]). */
    private val VIDEO_MODEL_OWN = setOf("width", "height", "seconds", SdSampler.LORAS)

    private fun unsavedFlow(): Boolean =
        currentWorkflowName == null && canvas.workflow.graph.nodes.isNotEmpty()

    /**
     * @param recipe the flow to open with it, or null to keep the open canvas
     *   and only retarget it — which is what Use did before it asked.
     */
    fun confirmUse(spec: ModelSpec?, recipe: com.abrah.nightmare.canvas.Recipe?) {
        val use = pendingUse
        pendingUse = null
        if (recipe == null || use == null) {
            // ⚠ Null for an upscaler or the video models: there is no global selection to make.
            if (spec != null && refuseWhileRendering(spec.label)) return
            spec?.let { selectModel(it) }
            return
        }
        openUse(use, recipe)
    }

    /** ⭐ Every Use's last step, asked or not: [recipe] opened, pointed at the model Use was pressed on. */
    private fun openUse(use: PendingUse, recipe: com.abrah.nightmare.canvas.Recipe) {
        val videoType = use.videoType ?: "nd.sample".takeIf { use.neodragon }
        // ⚠ The model FIRST: a recipe reads [SelectedModel] as it builds, so building first
        // would lay out a flow pointed at the old checkpoint and then retarget it.
        // ⭐ …except a background remover, which its one flow names itself and no other flow may inherit ([ModelSpec.matte]).
        // ⚠ GUARDED: an unsaved canvas is kept as its flow's draft ([guardedOpen]) before the model changes.
        guardedOpen(recipe.labelRes?.let { r -> text(r) } ?: recipe.label) {
            use.spec?.takeIf { !it.matte }?.let { selectModel(it) }
            // ⭐ Use on RMBG 3.0 opens it on RMBG 3.0, whatever the Flows list would take ([com.abrah.nightmare.segment.Cutout.rmbgInstead]).
            openRecipeNow(if (use.spec?.matte == true) recipe.copy(build = { com.abrah.nightmare.canvas.removeBgWorkflow(rmbg = true) }) else recipe)
            if (videoType != null) canvas.workflow.graph.nodes.firstOrNull { it.type in com.abrah.nightmare.VIDEO_MODEL_TYPES }
                ?.let { setVideoModel(it.id, videoType) }
            if (use.upscaler != null) updateCanvas(canvas.withUpscaler(use.upscaler))
            if (use.musicModel != null) canvas.workflow.graph.nodes.firstOrNull { it.type == com.abrah.nightmare.music.MusicNode.name }
                ?.let { updateCanvas(canvas.setParam(it.id, com.abrah.nightmare.music.MusicNode.MODEL, use.musicModel)) }
            // ⭐ …and get out of the way: choosing a flow is asking to work on it (2026-09-15).
            closeLibrary()
        }
    }

    fun selectModel(spec: ModelSpec) = selectModel(spec, afterRun = false)

    private fun selectModel(spec: ModelSpec, afterRun: Boolean) {
        // ⚠ The selected model is Default's; the Chat's flow names its own.
        if (desk.chat) return on(openDesk) { selectModel(spec, afterRun) }
        val ctx = getApplication<Application>()
        // ⭐ Audit V2-4: never under a run. A download or import that ended mid-render selected its model here: the run
        // panel's timer and lines went, every sampler on the canvas was retargeted under the render, and the backend
        // it was using was stopped. ⇒ It waits for the run's end; the last model asked for wins.
        // ⚠ FIXREVIEW-1: a RENDER's end, not [busy]'s: a health check, a stop or an enlargement holds that too, and Use
        // and Swap flow build the flow on their next line and need the selection made at once.
        pendingSelect = spec.id
        if (spec.id == SelectedModel.id) return
        if (busy && renderingNow) {
            say("${spec.label} is selected when this run ends")
            viewModelScope.launch {
                while (busy && renderingNow) kotlinx.coroutines.delay(250)
                if (pendingSelect == spec.id) selectModel(spec, afterRun = true)
            }
            return
        }
        SelectedModel.set(ctx, spec.id)
        say("model set to ${spec.label}")
        // ⚠ The last run was against the OLD checkpoint, so its timings and its
        // "done" no longer describe this canvas.
        // ⚠ …but a selection that waited for a run lands a moment after it: the run's lines, its time and a sweep's "in
        // Results" went before anyone read them. ⇒ Kept until the next Run, with a line saying which model came after it.
        if (!afterRun) clearRunLog()
        else if (runLog.lines.isNotEmpty()) runLog = runLog.also { history.node("model", "${spec.label} was selected after this run") }.copy(
            lines = runLog.lines + com.abrah.nightmare.canvas.RunLine("model", "${spec.label} was selected after this run"),
        )
        // ⚠⚠ Every derived PICTURE is stale too, not just the params. A model
        // switch changes the render size, so a `crop` that already has a 512
        // picture must remake it at 1024 — and a signature is only rechecked
        // when the node's params changed, which is a race against the
        // derivation that changes them. [openWorkflow] clears these for the
        // same reason when a graph is replaced wholesale; a model switch
        // rewrites every backend node's size, which is the same kind of event.
        previewSigs.clear()
        notByHand { retargetCanvas(spec, SelectedModel.res) }
        // ⭐ Audit V1-1: the canvas was retargeted, so its draft is this model's now.
        rekeyDraft()
        if (backend == BackendState.UP) {
            say("  stopping the backend. It was launched for the previous model")
            stopBackend()
        }
        refreshModels()
    }

    /**
     * ⭐⭐ Change ONE node's render size.
     *
     * ⚠⚠ **Per node, checked against THAT node's model.** This used to rewrite
     * the whole graph against the top bar's model — right while a graph named
     * one key, wrong since the model became a per-node choice and the executor
     * schedules keys (`docs/ARCHITECTURE.md` §4, "resolution — per-node too").
     * With SDXL in the top bar it refused every size an SD 1.5 node offered.
     *
     * ⚠ No backend stop: the executor relaunches for a key it does not hold
     * ([scheduleByKey]), the same way it moves between two checkpoints.
     *
     * ⚠⚠ `previewSigs.clear()` is NOT tidiness. DreamUI hit this on its first
     * non-square inpaint: cropping at one resolution and generating at another
     * left the painter holding a bitmap of the OLD size, which then went to a
     * backend that sizes its buffers from the request and **died with SIGSEGV
     * writing past them** (`GenerateViewModel.setResolution`). Every derived
     * picture on this canvas is the wrong shape the instant this returns, and a
     * signature is only rechecked when a node's params changed — which is a
     * race against the derivation that changes them.
     */
    fun setNodeResolution(nodeId: String, res: Res) {
        val ctx = getApplication<Application>()
        val node = canvas.workflow.graph.byId[nodeId] ?: return
        val spec = ModelCatalog.byId(node.params["model"].orEmpty()) ?: SelectedModel.spec
        val w = res.width.toString()
        val h = res.height.toString()
        if (node.params["width"] == w && node.params["height"] == h) return
        // ⚠⚠ [ModelSpec.serves], not `res in resolutionsOf(...)`. A DiT
        // family answers with a GRID rather than a list, and the list idiom
        // refused every legal size but its native one.
        if (!spec.serves(ctx, res)) {
            say(
                "${spec.label} cannot render $res. It serves ${spec.sizesServedText(ctx)}",
                bad = true,
            )
            return
        }
        editCanvas { s -> s.setParams(nodeId, mapOf("width" to w, "height" to h)) }
        say("$nodeId: resolution set to $res")
        previewSigs.clear()
        // ⚠ The chip that was tapped reads its selected state off this list.
        refreshModels()
    }

    /**
     * ⭐ Change the output shape on a fixed-canvas family.
     *
     * ⚠⚠ Deliberately **not** [selectResolution], though the user experiences
     * both as "what shape is my picture". `aspect_ratio` is a request field: it
     * paints a centered rectangle into the 1024² canvas the process is already
     * running (`ModelCatalog.aspectTarget`), so it costs **no relaunch**, does
     * not touch the context key, and must not stop the backend. Conflating the
     * two would spend 2.3-5 s to change a crop.
     *
     * ⚠ Previews still go: every derived picture downstream is a different
     * shape now, which is the same staleness a resolution change causes.
     */
    fun selectAspect(aspect: String) {
        // ⚠⚠ No check against the TOP BAR's model. The chip is only declared by
        // a fixed-canvas family's type ([aspectWidget]) and [aspectRetarget]
        // writes only nodes that declare it, so a selection of SD 1.5 must not
        // refuse the chip on an SDXL node (2026-09-17).
        val graph = canvas.workflow.graph
        val changes = aspectRetarget(graph, typesFor(graph), aspect)
        if (changes.isEmpty()) return
        editCanvas { s -> changes.entries.fold(s) { acc, (id, p) -> acc.setParams(id, p) } }
        previewSigs.clear()
        val spec = changes.keys.firstNotNullOfOrNull { id ->
            ModelCatalog.byId(graph.byId[id]?.params?.get("model").orEmpty())
        } ?: SelectedModel.spec
        val target = ModelCatalog.aspectTarget(aspect, spec.native)
        say("aspect $aspect. ${target ?: spec.native} on ${changes.size} node" +
            (if (changes.size == 1) "" else "s"))
        // ⚠ Same reason as [selectResolution]: the chip's selected state is
        // read back off `modelRows`, which reads it off the graph.
        refreshModels()
    }

    /**
     * ⭐⭐ Follow the model the OPENED graph names, rather than rewriting the
     * graph to match the picker.
     *
     * ⚠⚠ **The graph is authoritative** (`docs/MODELS.md` §4). A saved workflow
     * stores `model` on every backend node, so opening one while a different
     * model is selected launched the backend with `--model_dir` for the PICKER's
     * checkpoint and rendered the user's graph against it -- silently, because a
     * node's `model` param only feeds the context key. A picture that looks
     * almost right, from a mismatch nothing reported.
     *
     * ⚠ Three cases are deliberately left alone: a graph naming **two** models
     * (there is no single answer, and the executor refuses it by name with
     * advice that now works -- [retargetCanvas]), a graph naming an id the
     * catalogue does not hold ([SelectedModel.set] would throw), and a graph
     * naming what is already selected.
     *
     * ⚠ A hand-pushed model directory used to be the main reason for the
     * second case; it no longer is, because [CustomModels] gives one a real
     * catalogue entry. What remains is a workflow naming a model that was
     * deleted, or one saved on another phone.
     *
     * ⚠ Deliberately NOT [selectModel]: that retargets the canvas, which is the
     * exact opposite of what this is for.
     */
    private fun adoptGraphModel(w: Workflow) {
        // ⚠ The Chat's flow moves no choice of the app's ([chatsModelFor]).
        if (desk.chat) return
        // ⚠ Guarded: a graph naming a pack
        // resolves `nodeTypes`, which builds the QuickJS runtime and can throw
        // for reasons that have nothing to do with the model. Losing the user's
        // restored graph to a question about which checkpoint it wants would be
        // far worse than leaving the selection where it was.
        val types = try {
            typesFor(w.graph)
        } catch (e: Throwable) {
            return
        }
        val named = contextKeyModels(w.graph, types)
        // ⚠⚠ **The resolution is adopted too, and on its own.** A saved graph
        // stores `width`/`height` on every backend node, so opening one at 768²
        // while 512² is selected would launch the backend with the wrong
        // `--patch` and render the user's graph against it -- the same silent
        // wrong-size failure adopting the MODEL exists to prevent, and it does
        // not need the model to differ to happen.
        val id = named.singleOrNull()
        val res = contextKeyResolutions(w.graph, types).singleOrNull()
        val ctx = getApplication<Application>()
        // ⚠ Never a video model ([ModelCatalog.video]): a Wan flow names one, and it is not a checkpoint.
        val spec = id?.let { ModelCatalog.byId(it) }?.takeIf { it !in ModelCatalog.video }
        val modelMoved = spec != null && id != SelectedModel.id
        // ⚠ Read against the graph's model, not the selected one -- on a model
        // switch the sizes that are legal change with it.
        val resMoved = res != null && res != SelectedModel.res &&
            (spec ?: SelectedModel.spec).serves(ctx, res)
        if (!modelMoved && !resMoved) return

        if (modelMoved) {
            SelectedModel.set(ctx, id!!)
            say("this workflow uses ${spec!!.label}. Selected it")
        }
        // ⚠ AFTER the model, because [SelectedModel.set] re-resolves the
        // resolution per model and would otherwise overwrite this.
        if (resMoved) {
            SelectedModel.setRes(ctx, res!!)
            say("this workflow renders at $res. Selected it")
        }
        clearRunLog()
        // ⚠ Derived pictures are the previous size, exactly as in [selectModel].
        previewSigs.clear()
        if (backend == BackendState.UP) {
            // ⚠⚠ Never under a render in flight (PROGRESS ②: resuming the app 10 s into a headless Klein render stopped
            // its backend, "stream ended with no complete event", S25 2026-12-09). After it ends, and only if what runs
            // is still not the selection; the settings path ([chooseLowRam]) waits the same way.
            if (busy || RunLock.heldBy != null || BackendIdle.inUse()) {
                say("  the backend is rendering. It relaunches for this workflow after that render")
                viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    while (busy || RunLock.heldBy != null || BackendIdle.inUse()) kotlinx.coroutines.delay(500)
                    if (BackendProcess.launchedKey?.model != SelectedModel.id) BackendProcess.stop()
                }
            } else {
                say("  stopping the backend. It was launched for the previous context")
                stopBackend()
            }
        }
        refreshModels()
    }

    /**
     * ⭐⭐ Point every backend node on the OPEN canvas at [spec].
     *
     * ⚠⚠ This is the half of the executor's own advice that did not exist. A
     * graph whose nodes name a model the user has switched away from (or
     * deleted -- [deleteModel] moves the selection) refuses with "needs 2
     * backend contexts", and the fix it prints is *"open Models and select one,
     * which rewrites every node"*. Selecting only moved a global, so a user who
     * followed that instruction exactly stayed stuck: the three knobs it refers
     * to are locked, so there was no other way out of the state.
     *
     * ⚠ The OPEN canvas only, never a saved file. `docs/MODELS.md` §4 is
     * explicit that a user's saved graph is their work and is authoritative over
     * the picker -- so opening a workflow must not be re-targeted, and this runs
     * on the deliberate act of choosing a model instead.
     *
     * ⚠ Through [editCanvas], so it lands on the canvas as it is NOW and gets
     * the autosave, the derived crop sizes and the preview refresh for free. A
     * captured snapshot here would revert whatever the user did since.
     */
    private fun retargetCanvas(spec: ModelSpec, res: Res = spec.native) {
        val graph = canvas.workflow.graph
        val types = typesFor(graph)
        // ⚠ A model that only changes pictures does not go onto a flow that has none ([SdSampler.listed]): only the choice moves.
        if (!listedOn(graph, types, spec))
            return say("  ${spec.label} changes a picture and this flow has none wired: left as it is")
        val changes = contextKeyRetarget(graph, types, spec, res)
        if (changes.isNotEmpty()) {
            // ⚠⚠⚠ **The FAMILY moves WITH the model, here too.** A sampler's
            // type is registered per family (`SdSampler.SD15`/`.SDXL`/`.ANIMA`
            // — `Fused.kt`) and its title follows that fixed type, never the
            // checkpoint actually named in `params["model"]`. `setNodeModel`'s
            // per-node swap already migrates the type when the family changes
            // (`SdSampler.typeFor`); this bulk path — "Use" on the Models tab,
            // keeping the open canvas — rewrote every node's `model` param the
            // SAME way but never touched `type`, so a node stayed titled
            // "SD 1.5" with an SDXL checkpoint underneath it. Reported
            // 2026-09-18 (screenshot: checkpoint "…_sdxl_lora", node title
            // "SD 1.5", subtitle "sd15.sample").
            val retitled = changes.keys.count { id ->
                (types[graph.byId[id]?.type] as? SdSampler)?.family?.let { it != spec.family } == true
            }
            editCanvas { s ->
                val next = com.abrah.nightmare.retargetedGraph(s.workflow.graph, types, spec, res)
                s.copy(workflow = s.workflow.copy(graph = next, positions = s.workflow.positions.filterKeys { it in next.byId }))
            }
            say(
                "  retargeted ${changes.size} node${if (changes.size == 1) "" else "s"} on the canvas" +
                    if (retitled > 0) " ($retitled retyped to ${spec.family.label})" else ""
            )
        }
        // ⭐⭐ …and the checkpoint's own sampling recipe, WRITTEN DOWN.
        //
        // ⚠⚠ Before this, `steps`/`cfg`/`scheduler` were resolved from the
        // selected model at RUN time whenever a node carried none of them. That
        // is not reproducible: the same graph file rendered differently after a
        // model switch, and the inspector showed the new model's numbers while
        // what ran was whatever the defaults happened to resolve to. Writing
        // them makes displayed == stored == rendered.
        val recipe = modelRecipeRetarget(canvas.workflow.graph, types, spec)
        if (recipe.isNotEmpty()) {
            editCanvas { s -> recipe.entries.fold(s) { acc, (id, p) -> acc.setParams(id, p) } }
            // ⚠ Announced rather than silent: it can overwrite a value the user
            // set by hand, and a number changing under someone with no
            // explanation is what makes an app feel unreliable.
            say(
                "  ${spec.label}: ${spec.steps} steps, cfg ${spec.cfg}, ${spec.scheduler}" +
                    ". Set on ${recipe.size} node" + (if (recipe.size == 1) "" else "s")
            )
        }
        // ⭐⭐ …and its starter PROMPT, on any text node still holding ours.
        //
        // ⚠⚠ Unlike the recipe above, this one never overwrites a sentence the
        // user typed -- [modelPromptRetarget] rewrites only a blank field or one
        // still carrying a catalogue model's own text. A model switch that ate
        // someone's prompt would be the worst trade in the app.
        val prompts = modelPromptRetarget(canvas.workflow.graph, types, spec, openRandom())
        if (prompts.isNotEmpty()) {
            editCanvas { s -> prompts.entries.fold(s) { acc, (id, p) -> acc.setParams(id, p) } }
            // ⚠ Named, like the numbers above: the text on a node changing with
            // no explanation is exactly what makes an app feel unreliable.
            say(
                "  its starter prompt written to ${prompts.size} node" +
                    (if (prompts.size == 1) "" else "s") +
                    ". Anything you typed is left alone"
            )
        }
    }

    /**
     * The canvas's whole interactive state.
     *
     * ⚠ One value, replaced wholesale by the gesture layer. Spreading viewport,
     * selection and drag across separate fields would let two of them disagree
     * mid-gesture, which is precisely the class of bug the state machine exists
     * to make impossible.
     */
    var canvas: CanvasState
        get() = desk.canvas
        private set(v) { desk.canvas = v }

    /**
     * ⚠⚠ Saves when the workflow changed AND no gesture is in flight. Saving on
     * every change would write a file per frame of a node drag; saving only on
     * Run would lose everything a user did before backing out. "The gesture
     * finished and something is different" is the moment that means *edit*.
     */
    /**
     * ⭐⭐ Apply [change] to the canvas **as it is now**.
     *
     * ⚠⚠ This exists because [updateCanvas] takes a whole `CanvasState`, and
     * everything outside the gesture loop builds that from a value it captured
     * at some earlier composition. Any callback that fires LATE therefore hands
     * back a snapshot of the entire graph as it was when the callback was made
     * -- and writing it undoes every edit since.
     *
     * Measured on the phone, 2026-09-09, with the preview log:
     *
     * ```
     * 11:09:49.388  shown=[(load_image, img_1889…)]   the photo just chosen
     * 11:09:50.373  canvas changed=true opened=true editing=null   the sheet closed
     * 11:09:50.626  shown=[(load_image, img_ed7d…)]   the OLD photo, back again
     * ```
     *
     * `changed=true` on a *dismissal* is the whole story: closing the sheet
     * rewrote the workflow from the state the sheet was composed with, which
     * still held the previous `uri`. The picture then followed the graph
     * correctly -- the previews were never wrong, the GRAPH was being reverted
     * under them. The image picker is the worst case because the activity is
     * stopped while the user chooses, but a crop rect reverted the same way.
     *
     * ⇒ Every non-gesture edit is a **transform**, applied here to the live
     * value. The gesture loop keeps handing back whole states, and that is
     * correct: it threads its own state for the duration of one gesture and
     * publishes each step immediately (`CanvasGestures.kt`).
     */
    fun editCanvas(change: (CanvasState) -> CanvasState) {
        val live = canvas
        val edited = change(live)
        // ⭐ A rename is the SAME node under another name ([renamedNode]). The three checks below ask what an edit
        // changed by node id, so a new id read as a new node: renaming a picture node was a new photo to
        // [markNewPictures], and the sampler it feeds was fitted to the whole photo again, its size and its crop gone,
        // with the crop window opened over the canvas. ⇒ They compare against the canvas as it was WITH the new name,
        // which differs from the edit in nothing.
        val renamed = renamedNode(live.workflow.graph, edited.workflow.graph)
        val before = renamed
            ?.let { (from, to) -> live.renameNode(from, to) }
            ?.takeIf { it.workflow.graph == edited.workflow.graph }
            ?: live
        val after = paintedOnGenerated(before, refitFramings(before, edited.offWhereEmptied(before).poseLeft(before)))
        offerSwitchedOn(before.workflow.graph, after.workflow.graph)
        markNewPictures(before, after)
        // ⭐ …and what is kept HERE by the node's name goes to the new one, before the old name's is dropped below.
        if (renamed != null && before !== live) followRename(renamed.first, renamed.second, live)
        // ⚠⚠⚠ **A deleted node's id is free to be reused — [Graph.freeId] hands
        // the lowest unused one straight back — so every VIEW-MODEL map keyed
        // by node id has to lose that entry HERE, once, for every deletion
        // path at once, or a "new" node opens wearing the last thing that id
        // did. `CanvasState.removeNode`/`addNode` already do this for their
        // OWN fields (`previews`, `rendered`, `beforePreviews`); these three
        // live in the view model instead and were still missed, which is
        // exactly the 2026-09-11 bug again on 2026-09-18 (a freshly dropped
        // node showing a red FAILED border, or a picture belonging to a mask
        // that node never painted) — reported furiously, and rightly, after
        // the first fix shipped and did not cover them.
        val gone = live.workflow.graph.nodes.map { it.id }.toSet() -
            after.workflow.graph.nodes.map { it.id }.toSet()
        for (id in gone) {
            canvasStatus.remove(id)
            desk.newestSeeds.remove(id)
            pendingAutoFrame.remove(id)
            previewSigs.remove(id)
            framedSigs.remove(id)
            framedPending.remove(id)
            framedJobs.remove(id)?.cancel()
            objectRenders.remove(id)
        }
        updateCanvas(after)
        // ⭐⭐ A picture taken out of its node stops being shown, whichever control took it out. The map is ours
        // ([updateCanvas]) and [resolvePreviews] only ever adds, so the edit alone left the old picture on the tile.
        val emptied = after.workflow.graph.nodes.filter {
            it.type == LoadImageNode.name && it.params["uri"].isNullOrBlank() &&
                !before.workflow.graph.byId[it.id]?.params?.get("uri").isNullOrBlank()
        }.map { it.id }.toSet()
        if (emptied.isNotEmpty()) {
            canvas = canvas.copy(previews = canvas.previews - emptied, rendered = canvas.rendered - emptied)
            previewSigs.keys.removeAll(emptied)
        }
    }

    /**
     * ⭐ What the view model keeps by a node's name goes to its new one ([renamedNode]), as the canvas's own maps do
     * ([com.abrah.nightmare.canvas.CanvasState.renameNode]). It was dropped with the old name. ⚠ The run's line on a
     * sampler is the ONLY place its rolled seed exists ([com.abrah.nightmare.canvas.seedFor]): a picture saved, shared
     * or kept after its sampler was renamed had no seed. An Output's item in Results was no longer found: the next look
     * made a second item beside it ([LookKeeper]).
     * ⚠ What is kept by PICTURE follows too, for the pictures on the canvas and the looks tried on them: the flow that made
     * each ([ranFlows]), its fixed prompts, and the times and route one opened from Results came with ([openedTook]). Their
     * readers ask by the node's name: a flow that no longer had it gave way to the canvas as edited since ([flowBehind],
     * GitHub #119), and Info called the sampler of an opened picture "cached".
     */
    private fun followRename(from: String, to: String, live: CanvasState) {
        canvasStatus.remove(from)?.let { canvasStatus[to] = it }
        nodeMs.remove(from)?.let { nodeMs[to] = it }
        desk.newestSeeds.remove(from)?.let { desk.newestSeeds[to] = it }
        nodeRanOn.remove(from)?.let { nodeRanOn[to] = it }
        nodeRanOn.remove(HexMossKnobs.mark(from))?.let { nodeRanOn[HexMossKnobs.mark(to)] = it }
        nodeRanOn.remove(FinishNow.mark(from))?.let { nodeRanOn[FinishNow.mark(to)] = it }
        nodeRanOn.remove(variationMark(from))?.let { nodeRanOn[variationMark(to)] = it }
        nodeRanOn.remove(PoseWords.mark(from))?.let { nodeRanOn[PoseWords.mark(to)] = it }
        nodeRanOn.remove(InpaintFix.mark(from))?.let { nodeRanOn[InpaintFix.mark(to)] = it }
        nodeRanOn.remove(com.abrah.nightmare.three.ObjectNode.paintedMark(from))?.let { nodeRanOn[com.abrah.nightmare.three.ObjectNode.paintedMark(to)] = it }
        nodeRanOn.remove(com.abrah.nightmare.three.ObjectNode.sidesMark(from))?.let { nodeRanOn[com.abrah.nightmare.three.ObjectNode.sidesMark(to)] = it }
        nodeRanOn.remove(OwnBody.mark(from))?.let { nodeRanOn[OwnBody.mark(to)] = it }
        nodeRanOn.remove(com.abrah.nightmare.canvas.ResultNotes.mark(from))?.let { nodeRanOn[com.abrah.nightmare.canvas.ResultNotes.mark(to)] = it }
        nodeRanOn.remove(com.abrah.nightmare.canvas.ResultNotes.scoreMark(from))?.let { nodeRanOn[com.abrah.nightmare.canvas.ResultNotes.scoreMark(to)] = it }
        nodeRanOn.remove(com.abrah.nightmare.npu.WanParts.mark(from))?.let { nodeRanOn[com.abrah.nightmare.npu.WanParts.mark(to)] = it }
        // ⚠ Asked before the looks themselves are renamed. The original above all: what a look took is counted from it.
        val looks = live.workflow.graph.nodes.filter { it.type == MediaOutputNode.name }.flatMap { postLooks.of(it.id)?.items.orEmpty() }
        val shown = live.rendered.values + live.previews.values.map { it.first } + live.beforePreviews.values.map { it.first } +
            looks.map { it.imageId }
        val names = mapOf(from to to)
        for (image in shown.toSet()) {
            val made = ranFlows[image]
            // ⚠ Made without this node, or with another one of the new name, deleted since: its records keep the names it ran with.
            if (made != null && (from !in made.graph.byId || to in made.graph.byId)) continue
            if (made != null) ranFlows[image] = CanvasState(made).renameNode(from, to).workflow
            // ⚠ One opened from Results asks its item ([fixedFor]), which has the old name: taken from it here.
            (ranFixed[image] ?: kept.firstOrNull { it.imageId == image }?.fixedPrompts)?.let { ranFixed[image] = it.underNames(names) }
            fixMarks[image]?.let { fixMarks[image] = it.underNames(names) }
            openedTook[image]?.let { openedTook[image] = Took(it.times.underNames(names), it.ranOn.underNames(names), it.seed, it.here) }
        }
        postLooks.renamed(from, to)
        lookKeeper.renamed(from, to)
    }

    /**
     * ⭐⭐⭐ **Painting on a GENERATED picture pins it** (`docs/ARCHITECTURE.md`,
     * "Chains through a node a person must act on").
     *
     * ⚠⚠ A mask is coordinates on ONE picture. With a sampler upstream rolling
     * a new seed each Run, the next Run made a different picture and repainted
     * the old coordinates on it — a plausible render of the wrong area. ⇒ When
     * the painting changes: every random seed upstream is LOCKED to the one that
     * made what is on screen, and the picture is recorded
     * ([MaskNode.PAINTED_ON]) so a change made some other way — a prompt edit —
     * stops the node by name instead.
     * ⚠ Only for a generated picture: a photo is fixed already.
     */
    private fun paintedOnGenerated(before: CanvasState, after: CanvasState): CanvasState {
        var out = after
        val graph = after.workflow.graph
        for (n in graph.nodes) {
            if (n.type !in com.abrah.nightmare.INPAINT_TYPES) continue
            val ops = n.params[com.abrah.nightmare.MaskNode.OPS].orEmpty()
            if (before.workflow.graph.byId[n.id]?.params?.get(com.abrah.nightmare.MaskNode.OPS).orEmpty() == ops) continue
            val up = n.inputs["image"]?.node ?: continue
            if (com.abrah.nightmare.canvas.samplerFor(graph, up) == null) continue
            if (ops.isBlank()) {
                out = out.setParams(n.id, mapOf(com.abrah.nightmare.MaskNode.PAINTED_ON to ""))
                continue
            }
            after.pictureInto(n.id, nodeTypes)?.let { pic ->
                out = out.setParams(n.id, mapOf(com.abrah.nightmare.MaskNode.PAINTED_ON to pic))
            }
            // Every sampler upstream, not only the nearest: a chain of two
            // rolls two seeds, and either one changes the picture.
            val seen = mutableSetOf<String>()
            val queue = ArrayDeque(listOf(up))
            while (queue.isNotEmpty()) {
                val id = queue.removeFirst()
                if (!seen.add(id)) continue
                val s = graph.byId[id] ?: continue
                if (com.abrah.nightmare.isSampler(s.type) &&
                    s.params["seed"]?.trim().orEmpty().let { it.isEmpty() || it == "0" }
                ) {
                    com.abrah.nightmare.canvas.seedFor(graph, id) { canvasStatus[it]?.detail }?.let { rolled ->
                        out = out.setParams(id, mapOf("seed" to rolled))
                        say("$id: seed locked at $rolled. ${n.id} is painted on its picture")
                    }
                }
                s.inputs.values.forEach { queue.addLast(it.node) }
            }
        }
        return out
    }

    /**
     * ⭐⭐ Samplers whose photo was just REPLACED, waiting for the new picture to
     * arrive: sampler id -> the preview image id it showed before, so the OLD
     * picture still in the preview map is never mistaken for the new one.
     * ⚠ Internal for the tests: an entry here IS a fit to come, and nothing else reads it.
     */
    internal val pendingAutoFrame get() = desk.pendingAutoFrame

    /**
     * ⚠⚠ The [CanvasState.cropRequest] count, never reset. The editor remembers the last count it
     * honoured (`InpaintEditors`), so a count restarting at 1 after a clear would be ignored.
     */
    private var cropSerial: Int
        get() = desk.cropSerial
        set(v) { desk.cropSerial = v }

    /**
     * ⭐ Image nodes given a BLANK PAGE ([blankPicture]), and the samplers that therefore frame
     * quietly: their size still fits the new picture, but no crop or mask window opens. ⚠ The draw
     * sheet is what the person asked for; the crop window opened over it instead (2026-10-11).
     */
    private val blankImages get() = desk.blankImages
    private val quietFrames get() = desk.quietFrames

    /**
     * ⭐ A new photo on a `core.image` marks every SD sampler it feeds — the
     * user's call, 2026-09-17: a new image opens the crop window with the
     * size and framing already fitted to it. ⚠ Only a DIFFERENT, non-blank uri.
     */
    private fun markNewPictures(before: CanvasState, after: CanvasState) {
        for (n in after.workflow.graph.nodes) {
            if (n.type != "core.image") continue
            val uri = n.params["uri"].orEmpty()
            if (uri.isBlank() || before.workflow.graph.byId[n.id]?.params?.get("uri") == uri) continue
            for (s in after.workflow.graph.nodes) {
                if (s.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES && s.inputs["image"]?.node == n.id) {
                    pendingAutoFrame[s.id] = before.previews[n.id]?.first
                    if (n.id in blankImages) quietFrames += s.id
                }
            }
            blankImages -= n.id
        }
    }

    /**
     * ⭐⭐ The size and framing a sampler gets for [photo] — asked for 2026-09-17:
     * *"default the res/aspect ratio smartly depending on input image ratio
     * (closest match)"*, then the whole photo framed ([wholePhotoFraming]).
     *
     * ⚠ Closest by LOG ratio (DreamUI's `pickResolutionFor`), so 2:3 and 3:2
     * are equally far from 1:1. ⚠ SD 1.5 picks among the sizes ITS model serves;
     * a fixed-canvas family picks an aspect, written on THIS node only. ⚠ A tie
     * keeps the size the node already has.
     *
     * ⭐⭐ **A DiT family does not pick at all — it COMPUTES**
     * ([ModelCatalog.ditFit]). Its size is a request field on a 64-px grid, so
     * "closest match" is within half a step of exact and the log-ratio search
     * above has nothing to search.
     */
    private fun autoFraming(node: Node, photo: android.graphics.Bitmap): Map<String, String> =
        autoFraming(node, photo.width, photo.height)

    internal fun autoFraming(node: Node, photoW: Int, photoH: Int): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val spec = ModelCatalog.byId(node.params["model"].orEmpty())
        val photoAspect = photoW.toFloat() / photoH.coerceAtLeast(1)
        fun far(a: Float) = kotlin.math.abs(kotlin.math.ln(a / photoAspect))
        if (spec != null && spec.fixedCanvas) {
            val best = ModelCatalog.ASPECTS.minWith(compareBy(
                { r -> r.split(':').let { far(it[0].toFloat() / it[1].toFloat()) } },
                { r -> if (r == node.params["aspect"]) 0 else 1 },
            ))
            out["aspect"] = best
        } else if (spec != null && spec.isDit && !spec.fixedSizes) {
            // ⭐⭐⭐ **Computed, not picked from a list** — a DiT model renders
            // any pair on its 64-px grid, so the photo's own ratio is reachable
            // to within a grid step and there is no "closest match" to settle
            // for. Reported 2026-09-21: a 4:3 photo landed on 1024x768 or
            // 2048x1536 because those were the only 4:3 entries a table held,
            // and 1280x960 — legal on this engine and on upstream — could not be
            // reached at all.
            //
            // ⚠ Area held at what the node already renders, so dropping a photo
            // changes the SHAPE and not the render time.
            val cur = Res(
                node.params["width"]?.toIntOrNull() ?: spec.native.width,
                node.params["height"]?.toIntOrNull() ?: spec.native.height,
            )
            // ⭐ MiniMax H3 Image edits no smaller than [H3ImageEdit.MIN_PIXELS], so the sheet shows that size from the start.
            val best = if (!H3ImageEdit.edits(node)) ModelCatalog.ditFit(photoAspect, cur, ModelCatalog.shapeMost(spec.id, cur, ModelCatalog.gen2EditMaxPixels(spec.id))) else
                ModelCatalog.ditFit(photoAspect, H3ImageEdit.canvas(cur.width, cur.height)).let { H3ImageEdit.canvas(it.width, it.height) }
            out["width"] = best.width.toString()
            out["height"] = best.height.toString()
        } else if (spec != null) {
            val cur = Res(node.params["width"]?.toIntOrNull() ?: 0, node.params["height"]?.toIntOrNull() ?: 0)
            SelectedModel.resolutionsOf(getApplication(), spec).minWithOrNull(compareBy(
                { r -> far(r.width.toFloat() / r.height) },
                { r -> if (r == cur) 0 else 1 },
            ))?.let { best ->
                out["width"] = best.width.toString()
                out["height"] = best.height.toString()
            }
        }
        return out + wholeFraming(node.copy(params = node.params + out), photoW, photoH)
    }

    /** ⭐ The whole photo framed at the size [node] renders now. Empty when it has none. */
    private fun wholeFraming(node: Node, photoW: Int, photoH: Int): Map<String, String> {
        val (fw, fh) = com.abrah.nightmare.canvas.framingOutSize(node, nodeTypes[node.type])
        if (fw <= 0 || fh <= 0) return emptyMap()
        return com.abrah.nightmare.canvas.wholePhotoFraming(photoW, photoH, fw.toFloat() / fh, com.abrah.nightmare.padRuleOf(node))
            .asParams().toMap()
    }

    /**
     * ⭐ [change], and every sampler whose photo it replaced (on the image nodes [placed]) fitted AT ONCE. The Chat's edits: the fit
     * otherwise comes with the preview ([applyPendingAutoFrames]), a moment after the Chat has set a size of its own or
     * pressed Run. So the photo's shape took the place of the one asked for, or the photo was rendered squashed.
     * ⚠ [own]: what the same change set on a sampler itself. Its size and its crop stay; the whole photo is framed at that size.
     * ⚠ No crop window: nobody picked the photo by hand. ⚠ A picture that cannot be measured is left to the fit that waits.
     */
    internal fun editFitted(placed: Set<String>, own: (String) -> Set<String>, change: (CanvasState) -> CanvasState) {
        editCanvas(change)
        val g = canvas.workflow.graph
        var fitted = false
        for (sid in pendingAutoFrame.keys.toList()) {
            val s = g.byId[sid] ?: continue
            val from = s.inputs["image"]?.node?.takeIf { it in placed } ?: continue
            val (w, h) = ImageStore.sizeOf(java.io.File(g.byId[from]?.params?.get("uri").orEmpty())) ?: continue
            pendingAutoFrame.remove(sid)
            quietFrames.remove(sid)
            val set = own(sid)
            val fit = if (set.any { it == "width" || it == "height" || it == "aspect" }) wholeFraming(s, w, h) else autoFraming(s, w, h)
            canvas = canvas.setParams(sid, fit - set)
            fitted = true
        }
        if (fitted) saveWorkflow()
    }

    /**
     * ⭐ Run the pending auto-frames whose NEW photo has arrived: fit the size
     * and framing, open that sampler's sheet and its crop popup.
     */
    /**
     * ⭐⭐ A run stopped at a node waiting on a PERSON ([NeedsInput]): say why,
     * FIT it to the picture that was just made, and open its CROP tab on that
     * picture (the user's call, 2026-09-17: frame first, then paint).
     * ⚠ Not [runError]: nothing failed. ⚠ The same [autoFraming] a new photo
     * gets. Only a node with nothing painted waits for this reason, so there is
     * no painting for the refit to move. ⚠ ONE function for the single run and
     * the sweep, which is the only way the two stay alike.
     */
    private fun stopForPerson(r: GraphRun) {
        val (id, why) = r.waiting ?: return
        say("$id: $why")
        runWaits = "$id: $why"
        toast(why)
        val node = canvas.workflow.graph.byId[id]
        val made = canvas.pictureInto(id, nodeTypes)?.let { ops.images.get(it) }
        var next = canvas
        // ⚠⚠ Rule CHANGED 2026-09-23, at the user's ask: an inpaint node with
        // Enable auto mask ticked reads its own chips
        // ([com.abrah.nightmare.MaskNode.opsOf]). That is not the full mask
        // below: it is the person's own last choice, and a pick that finds
        // nothing still refuses at Run by name.
        // ⚠⚠ **No auto-fill.** Tried 2026-09-18 (a full mask written into
        // [MaskNode.OPS] the moment this opened) and reverted the same day —
        // *"lets not do the full masking thing for inpaint... if user doesnt
        // mask just show error"*. `Fused.kt` now refuses ANY inpaint with
        // nothing painted, always, with no fallback; this only fits the
        // FRAME to the fresh picture so the editor opens on the right crop.
        if (node != null && made != null && node.params[com.abrah.nightmare.MaskNode.OPS].isNullOrBlank()) {
            next = next.setParams(id, autoFraming(node, made))
        }
        canvas = next.copy(
            editing = id,
            cropRequest = id to ++cropSerial,
            cropRequestTab = 0,
        )
        saveWorkflow()
    }

    /**
     * ⭐⭐ Image-to-image fed a GENERATED picture, fitted to it BEFORE the run
     * (the user's call, 2026-09-17: "fit automatically").
     *
     * ⚠⚠ Before, not during: a resolution is part of the backend's launch key,
     * which is decided before the first node runs — a sampler cannot change its
     * size mid-graph. The picture's SHAPE is knowable in advance from the node
     * that makes it ([predictedAspect]), and the shape is all the fit needs.
     * ⚠ Only when that shape CHANGED since the last fit ([com.abrah.nightmare.FITTED_TO]), so a
     * framing adjusted by hand afterwards survives every later Run.
     * ⚠ Inpaint is not fitted here — it waits for a person and is fitted then
     * ([stopForPerson]), on the real picture.
     */
    private fun fitChainedImageToImage() {
        val graph = canvas.workflow.graph
        var next = canvas
        for (n in graph.nodes) {
            if (n.type !in com.abrah.nightmare.IMAGE_SAMPLER_TYPES || n.type in com.abrah.nightmare.INPAINT_TYPES) continue
            val up = n.inputs["image"]?.node ?: continue
            if (nodeTypes[graph.byId[up]?.type]?.showsResult != false) continue
            val aspect = predictedAspect(graph, up) ?: continue
            val tag = "%.3f".format(java.util.Locale.ROOT, aspect)
            if (n.params[com.abrah.nightmare.FITTED_TO] == tag) continue
            val fit = autoFraming(n, (aspect * 1000).toInt(), 1000)
            next = next.setParams(n.id, fit + (com.abrah.nightmare.FITTED_TO to tag))
            say("${n.id}: fitted to the picture ${up} will make (${tag})")
        }
        // ⭐ GitHub #222: a kept 7 is written as 8 before the run, so the page, the picture and its records agree.
        HexMossKnobs.settled(next.workflow.graph).let { if (it !== next.workflow.graph) next = next.copy(workflow = next.workflow.copy(graph = it)) }
        if (next !== canvas) { canvas = next; saveWorkflow() }
    }

    /**
     * ⭐ The width/height ratio of the picture [id] will produce, from its
     * settings alone — or null when that is not knowable before it runs.
     */
    private fun predictedAspect(graph: Graph, id: String, depth: Int = 0): Float? {
        if (depth > 16) return null
        val n = graph.byId[id] ?: return null
        val t = nodeTypes[n.type] ?: return null
        fun input() = n.inputs["image"]?.node?.let { predictedAspect(graph, it, depth + 1) }
        return when {
            n.type in com.abrah.nightmare.INPAINT_TYPES &&
                n.params[com.abrah.nightmare.PasteNode.STITCH].equals("true", true) -> input()
            n.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES ->
                t.framesTo(n)?.takeIf { it.first > 0 && it.second > 0 }?.let { it.first.toFloat() / it.second }
            n.type == "image.upscale" -> input()
            n.type == "core.image" ->
                previewsAspect(n.id)
            else -> com.abrah.nightmare.canvas.framingOutSize(n, t)
                .takeIf { it.first > 0 && it.second > 0 }?.let { it.first.toFloat() / it.second }
        }
    }

    private fun previewsAspect(id: String): Float? = canvas.previews[id]?.second

    /** ⭐ Node id -> the picture it produced in [r], for [CanvasState.rendered]. */
    private fun renderedBy(r: GraphRun): Map<String, String> =
        r.outputs.mapNotNull { (id, v) -> v.previewImage()?.let { id to it.id } }.toMap()

    private fun applyPendingAutoFrames() {
        if (pendingAutoFrame.isEmpty()) return
        for ((sid, oldImage) in pendingAutoFrame.toMap()) {
            val s = canvas.workflow.graph.byId[sid]
            if (s == null) { pendingAutoFrame.remove(sid); continue }
            val srcId = canvas.pictureInto(sid, nodeTypes) ?: continue
            if (srcId == oldImage) continue
            val photo = ops.images.get(srcId) ?: continue
            pendingAutoFrame.remove(sid)
            val params = autoFraming(s, photo)
            // ⭐⭐⭐ **Enable auto crop / Enable auto mask** — the user's calls,
            // 2026-09-23. The framing above IS auto crop (the whole photo,
            // padded as the node's rule allows); what the two ticks decide is
            // which window, if any, opens after it:
            //   both ticked      → none; the chips are read in the background
            //                      and the mask window opens only if they find
            //                      nothing ([warmPicks])
            //   crop only, inpaint → straight to the MASK tab: painting is left
            //   crop only, i2i     → none
            //   neither            → the crop tab, as before
            val autoCrop = s.params[com.abrah.nightmare.SdSampler.AUTO_CROP].equals("true", ignoreCase = true)
            val inpaint = s.type in com.abrah.nightmare.INPAINT_TYPES
            // ⚠ Ticked with every chip off (Clear empties them, review canvas-and-mask-6) masks nothing: painting is left.
            val autoMask = inpaint && com.abrah.nightmare.MaskNode.masksItself(s)
            notByHand { canvas = canvas.setParams(sid, params) }
            val quiet = quietFrames.remove(sid)
            when {
                quiet -> Unit
                !autoCrop -> canvas = canvas.copy(
                    editing = sid,
                    cropRequest = sid to ++cropSerial,
                    cropRequestTab = 0,
                )
                inpaint && !autoMask -> canvas = canvas.copy(
                    editing = sid,
                    cropRequest = sid to ++cropSerial,
                    cropRequestTab = 1,
                )
                autoMask -> autoMaskCheck += sid
            }
            say("$sid: fitted to the new picture. ${params.filterKeys { it in setOf("width", "height", "aspect") }.values.joinToString("x")}")
            saveWorkflow()
        }
    }

    /**
     * ⭐⭐ Every framing whose OUTPUT SHAPE an edit changed, refitted to the new
     * shape — same centre, same zoom ([com.abrah.nightmare.canvas.refitToSize], GitHub #208).
     *
     * ⚠⚠ HERE, the one door every canvas edit passes, rather than in each thing
     * that can change a shape — a resolution, an aspect chip, a model switch
     * into another family. One of those would have been missed.
     *
     * ⚠ Skipped when the same edit moved the rect itself (that IS the user
     * framing), and when the source picture cannot be measured ([sizeInto]). The
     * mask needs nothing: it is stored against the photo, not the frame.
     */
    private fun refitFramings(before: CanvasState, after: CanvasState): CanvasState {
        val types = typesFor(after.workflow.graph)
        var out = after
        for (n in after.workflow.graph.nodes) {
            if (n.type !in com.abrah.nightmare.FRAMING_TYPES) continue
            val old = before.workflow.graph.byId[n.id] ?: continue
            val type = types[n.type]
            val oldSize = com.abrah.nightmare.canvas.framingOutSize(old, type)
            val newSize = com.abrah.nightmare.canvas.framingOutSize(n, type)
            if (newSize.first <= 0 || newSize.second <= 0) continue
            val rect = com.abrah.nightmare.canvas.cropRectOf(n)
            if (rect != com.abrah.nightmare.canvas.cropRectOf(old)) {
                // ⚠ …but a Reset node, which writes the declared 0, 0, 1, 1: at any other shape than the photo's that squashes it.
                // ⇒ Framed as a new photo is.
                if (rect == com.abrah.nightmare.canvas.CropRect.WHOLE && n.params["w"] != null) {
                    val (srcW, srcH) = sizeInto(after, n.id) ?: continue
                    out = out.setParams(n.id, com.abrah.nightmare.canvas.wholePhotoFraming(
                        srcW, srcH, newSize.first.toFloat() / newSize.second, com.abrah.nightmare.padRuleOf(n),
                    ).asParams().toMap())
                }
                continue
            }
            if (oldSize == newSize) continue
            val (srcW, srcH) = sizeInto(after, n.id) ?: continue
            val fitted = com.abrah.nightmare.canvas.refitToSize(
                rect, srcW, srcH, newSize.first.toFloat() / newSize.second, com.abrah.nightmare.padRuleOf(n),
            )
            out = out.setParams(n.id, fitted.asParams().toMap())
        }
        // ⭐⭐ …and a ControlNet picture's region, which takes the render's shape too (`PictureCrop`, the user's call, 2026-10-08). ⚠ An
        // untouched one is left alone: it fills whatever shape the render has ([com.abrah.nightmare.canvas.pictureRegion]). An
        // IP-Adapter's is a square of its own ([com.abrah.nightmare.canvas.referenceRegion]).
        for (n in after.workflow.graph.nodes) {
            if (!com.abrah.nightmare.SdSampler.hasControlNet(n.type)) continue
            val old = before.workflow.graph.byId[n.id] ?: continue
            val type = types[n.type]
            val oldSize = com.abrah.nightmare.canvas.framingOutSize(old, type)
            val newSize = com.abrah.nightmare.canvas.framingOutSize(n, type)
            if (oldSize == newSize || newSize.first <= 0 || newSize.second <= 0) continue
            val rect = ctlCropRectOf(out.workflow.graph.byId[n.id] ?: continue)
            if (rect == com.abrah.nightmare.canvas.CropRect.WHOLE || rect != ctlCropRectOf(old)) continue
            val (srcW, srcH) = sizeInto(after, n.id, com.abrah.nightmare.SdSampler.CONTROL) ?: continue
            val fitted = com.abrah.nightmare.canvas.refitToSize(
                rect, srcW, srcH, newSize.first.toFloat() / newSize.second, com.abrah.nightmare.PadRule.PAD,
            )
            out = out.setParams(n.id, fitted.asCtlParams().toMap())
        }
        return out
    }

    /**
     * ⭐ The size of the picture going into [port] of [nodeId] in [s]; null when there is none to measure. ⚠ A photo's own FILE first: its
     * preview comes a moment after it, so a size set right behind a new photo (the Chat's next call) was fitted to the old one's shape, or not at all.
     */
    private fun sizeInto(s: CanvasState, nodeId: String, port: String = "image"): Pair<Int, Int>? {
        val g = s.workflow.graph
        val from = g.byId[nodeId]?.inputs?.get(port)?.node?.let { g.byId[it] }
        val file = from?.takeIf { it.type == com.abrah.nightmare.LoadImageNode.name }?.params?.get("uri")?.takeIf { it.isNotBlank() }
        return file?.let { ImageStore.sizeOf(java.io.File(it)) }
            ?: s.pictureInto(nodeId, nodeTypes, port)?.let { ops.images.get(it) }?.let { it.width to it.height }
    }

    /**
     * ⭐⭐ Change a `image.mask` node's ops **by transforming what is there
     * NOW**, never by writing a value computed from a snapshot.
     *
     * ⚠⚠⚠ **This is the fix for "painting undoes the previous stroke".** The
     * mask editor used to do `onSetParam(id, OPS, stateOf(node).plus(op).encode())`
     * where `node` was captured when the sheet last recomposed — so a stroke
     * that landed before the next recomposition rebuilt the whole ops string
     * from a STALE list and overwrote the newer one. Paint faster than Compose
     * and strokes vanish; the eraser lost the same way, which is why it looked
     * like it did nothing. Reported from the phone, 2026-09-10.
     *
     * ⚠⚠ **Note precisely where the staleness was, because it is subtle:** the
     * WRITE was already live. `onSetParam` goes through [editCanvas], so it
     * applies to the current canvas. What was stale is the VALUE — the whole
     * ops string, rebuilt from a snapshot before being handed over as an
     * absolute. A live transform carrying a stale absolute is still a lost
     * edit, and it looks identical to a broken widget.
     *
     * ⇒ The rule [editCanvas] states has a second half: the transform must
     * COMPUTE from the live value too, not merely be applied to it. Anywhere a
     * caller reads a param, derives a new one and writes it back, that pair has
     * to happen inside the transform.
     *
     * ⚠ The RASTER was never the problem. `MaskRaster.composite` is a faithful
     * port of DreamUI's — same run splitting at each erase, same
     * invert-what-is-masked-so-far — and it is left untouched.
     */
    fun editMask(nodeId: String, change: (com.abrah.nightmare.MaskState) -> com.abrah.nightmare.MaskState) {
        editCanvas { s ->
            val node = s.workflow.graph.byId[nodeId] ?: return@editCanvas s
            s.setParam(
                nodeId,
                com.abrah.nightmare.MaskNode.OPS,
                change(com.abrah.nightmare.MaskNode.stateOf(node)).encode(),
            )
        }
    }

    /**
     * ⭐⭐ A tap in the inpaint editor's Tap tool, at ([x], [y]) in the PHOTO's
     * normalised coordinates (`docs/SEGMENTER.md`). [done] gets null, or a
     * sentence for the editor to show.
     *
     * ⚠ DreamUI's `tapSegment`, over stored taps instead of held bitmaps: a
     * tap on an already-selected object steps to the next granularity (part →
     * whole) and, after the last, removes it; anywhere else selects anew.
     *
     * ⚠⚠ The write is a TRANSFORM on the live mask ([editMask]'s rule) — the
     * segmentation takes up to a second, and a stroke painted meanwhile must
     * not be lost to a mask computed before it.
     */
    fun tapMask(nodeId: String, x: Float, y: Float, done: (String?) -> Unit) {
        val ctx = getApplication<Application>()
        val node = canvas.workflow.graph.byId[nodeId] ?: return done(null)
        val photo = canvas.pictureInto(nodeId, nodeTypes)?.let { ops.images.get(it) }
            ?: return done("no picture to select in yet. Choose one on the image node")
        if (!com.abrah.nightmare.segment.Segmenter.isInstalled(ctx)) {
            return done("download ${com.abrah.nightmare.segment.Segmenter.LABEL} in Models, Tools, to tap objects")
        }
        val stored = com.abrah.nightmare.MaskNode.stateOf(node)
        // ⭐⭐⭐ **Say the first tap is loading, before it starts.**
        //
        // Asked for 2026-09-20: the first tap on a picture takes a couple of
        // seconds and looked like nothing happening. It is two costs, both
        // one-off — opening the model (~400 ms per process) and encoding this
        // photo's trunk (up to ~1.2 s per picture)
        // ([Segmenter.isWarm]).
        //
        // ⚠⚠ A toast rather than only the inline line: the mask editor is a
        // fullscreen dialog and "Finding the object…" sits under the picture,
        // which is not where a finger that just tapped is looking. ⚠ Only when
        // COLD — a toast on every tap would be noise, and the later taps are
        // fast enough to need nothing.
        if (!com.abrah.nightmare.segment.Segmenter.isWarm(photo)) {
            toast(ctx.getString(R.string.segmenter_loading))
        }
        viewModelScope.launch {
            val seg = com.abrah.nightmare.segment.Segmenter
            val outcome = withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatching {
                    com.abrah.nightmare.MaskTaps.tapped(stored.ops, x, y) { u, v -> seg.segment(ctx, photo, u, v) }
                }
            }
            val tapped = outcome.getOrElse {
                say("segment failed. ${it.message}", bad = true)
                failed("mask", text(R.string.mask_pick_failed, it.message ?: it.javaClass.simpleName), it)
                return@launch done("")
            }
            worked("mask")
            if (tapped == null) return@launch done(text(R.string.mask_tap_nothing))
            editCanvas { s ->
                val live = s.workflow.graph.byId[nodeId] ?: return@editCanvas s
                val mask = com.abrah.nightmare.MaskNode.stateOf(live)
                // ⚠ No grow is written here any more: the node's own default is
                // DreamUI's 10/512 slack ([MaskNode.GROW_DEFAULT]), and writing it
                // on the first tap overwrote a grow set to 0 on purpose.
                s.setParams(nodeId, mapOf(com.abrah.nightmare.MaskNode.OPS to mask.copy(ops = tapped.on(mask.ops)).encode()))
            }
            done(null)
        }
    }

    /** ⭐ The first download Pose in Inpaint still needs, or null. */
    private fun poseMissing(): String? {
        val ctx = getApplication<Application>()
        return when {
            !ControlNetCatalog.isInstalled(ctx, com.abrah.nightmare.AnimaPose.ID) -> com.abrah.nightmare.AnimaPose.ID
            !com.abrah.nightmare.pose.WholeBodyPose.readsPictures(ctx) -> com.abrah.nightmare.NeedsDownload.WHOLE_BODY_PICTURE
            else -> null
        }
    }

    /**
     * ⭐⭐ Toggle a target picked BY NAME on an inpaint node's mask
     * (`docs/SEGMENTER.md` §8). Selected chips ARE the picks in the mask, so
     * this is the whole of the chip row's behaviour.
     *
     * ⭐⭐⭐ **Turning one OFF costs nothing and must never touch the model.**
     * The op is removed by name; there is no parse, no wait and no failure
     * path. A chip that took 500 ms to clear would read as broken.
     *
     * ⚠ The same "say it is loading before it starts" the first tap gets, and
     * for the same reason — the first pick on a picture is ~1 s (open + one
     * pass) and looked like nothing happening ([Parser.isWarm]).
     *
     * ⚠⚠ A target that is not in the picture is reported BY NAME rather than
     * added as an empty op. The parser fails by finding nothing, and an op that
     * rasterises to nothing is indistinguishable from a mask that did not
     * apply — exactly the silence `../LocalDream/docs/TEXT-EDIT.md` §2 warns
     * about for CLIPSeg.
     */
    fun pickMask(nodeId: String, target: String, done: (String?) -> Unit) {
        val ctx = getApplication<Application>()
        val node = canvas.workflow.graph.byId[nodeId] ?: return done(null)
        val par = com.abrah.nightmare.segment.Parser
        val label = par.target(target)?.let { ctx.getString(it.labelRes) } ?: target
        // ⚠ The chips are the node's `pick_targets` and nothing else
        // ([com.abrah.nightmare.MaskNode.opsOf]) — toggling one edits that list.
        val current = com.abrah.nightmare.MaskNode.pickTargets(node.params)
        if (target in current) {
            rememberPicks(nodeId, current - target)
            return done(null)
        }
        val photo = canvas.pictureInto(nodeId, nodeTypes)?.let { ops.images.get(it) }
            ?: return done(text(R.string.mask_no_picture_to_pick))
        if (!par.isInstalled(ctx)) {
            return done(text(R.string.mask_download_parser, par.LABEL))
        }
        if (!par.isWarm(photo)) toast(ctx.getString(R.string.parser_loading))
        viewModelScope.launch {
            val found = withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatching { par.pick(ctx, photo, target) }
            }.getOrElse {
                say("pick failed. ${it.message}", bad = true)
                failed("mask", text(R.string.mask_pick_failed, it.message ?: it.javaClass.simpleName), it)
                return@launch done("")
            }
            worked("mask")
            if (found == null) {
                return@launch done(text(R.string.mask_target_not_found, label))
            }
            rememberPicks(nodeId, com.abrah.nightmare.MaskNode.pickTargets(
                canvas.workflow.graph.byId[nodeId]?.params.orEmpty(),
            ) + target)
            done(null)
        }
    }

    /**
     * ⭐ The mask editor's Auto (BiRefNet, or RMBG 3.0 where only that is installed, GitHub #136): finds the subject of the node's photo and keeps its matte
     * ([com.abrah.nightmare.segment.SubjectMatte]); [done] gets null when the mask can take [com.abrah.nightmare.MaskOp.Subject],
     * or why not. ⚠ A run of its own: the DiT engine is relaunched on RMBG 3.0 (about a minute on an 8 Elite), so it is
     * refused while anything else runs, as any run is, and the next render relaunches its own model.
     */
    fun autoSubject(nodeId: String, done: (String?) -> Unit) {
        val ctx = getApplication<Application>()
        val spec = ModelCatalog.byId(ModelCatalog.RMBG3) ?: return done(null)
        val photo = canvas.pictureInto(nodeId, nodeTypes)?.let { ops.images.get(it) }
            ?: return done(text(R.string.mask_no_picture_to_pick))
        if (com.abrah.nightmare.segment.SubjectMatte.cached(ctx, photo) != null) return done(null)
        // ⭐ BiRefNet on the CPU, seconds and no engine launch, unless RMBG 3.0 is the one on this phone.
        val c = com.abrah.nightmare.segment.Cutout
        if (!c.rmbgInstead()) {
            if (!c.isInstalled(ctx)) return done(text(R.string.mask_auto_download, c.LABEL))
            val refused = run("auto mask", uses = { emptyList() }) {
                try {
                    say("auto mask: ${c.ID}")
                    if (BackendProcess.launchedKey != null && !c.hasRoom(ctx)) ops.stopBackend()
                    withContext(Dispatchers.Default) { c.matteFor(ctx, photo) }
                    worked("mask")
                    done(null)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    done("")
                    throw e
                } catch (e: Exception) {
                    say("auto mask failed. ${e.message}", bad = true)
                    failed("mask", text(R.string.mask_pick_failed, e.message ?: e.javaClass.simpleName), e)
                    done("")
                }
            }
            refused?.let { done(it) }
            return
        }
        if (!spec.installed(ctx)) return done(text(R.string.mask_auto_download, spec.label))
        // ⭐ The photo's shape within a megapixel, as the Remove background flow renders it ([Matte.renderSize]).
        val (w, h) = Matte.renderSize(photo.width, photo.height, ModelCatalog.ditMax(spec.family))
        // ⭐ The edit sampler's own key, so the launch gets the budget a Remove background run would.
        val key = com.abrah.nightmare.SdSampler.FIBO2.contextKey(
            Node("auto", com.abrah.nightmare.SdSampler.FIBO2.name,
                mapOf("model" to spec.id, "width" to "$w", "height" to "$h"), mapOf("image" to Source("photo"))),
        )
        val refused = run("auto mask", uses = { listOf(spec.id) }) {
            try {
                if (!ops.ensureBackend(key)) { failed("mask", text(R.string.upscale_backend_failed)); return@run done("") }
                LastUse.mark(getApplication(), spec.id)
                val png = withContext(Dispatchers.Default) {
                    ImageStore.encodePng(android.graphics.Bitmap.createScaledBitmap(photo, w, h, true))
                }
                say("auto mask: ${spec.id} ${w}x$h")
                com.abrah.nightmare.BackendIdle.begin()
                val r = try {
                    Ops.generate(
                        prompt = Matte.INSTRUCTION, negative = "", steps = spec.steps, cfg = 1.0, seed = 0,
                        width = w, height = h, imagePng = png, denoise = 1.0,
                    )
                } finally { com.abrah.nightmare.BackendIdle.end() }
                when (r) {
                    is Ops.Result.Err -> { failed("mask", text(R.string.mask_pick_failed, "http ${r.code}")); done("") }
                    is Ops.Result.Ok -> {
                        val matte = withContext(Dispatchers.Default) {
                            android.graphics.BitmapFactory.decodeByteArray(r.value.png, 0, r.value.png.size)
                                ?.let { com.abrah.nightmare.segment.SubjectMatte.put(ctx, photo, it) }
                        }
                        if (matte == null) failed("mask", text(R.string.mask_pick_failed, "no matte")) else worked("mask")
                        done(if (matte == null) "" else null)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // ⚠⚠ Audit A10-2: NOT null. Null means "the matte is there" and lit Auto with nothing masked, and the
                // next Run stopped with "the subject mask was made on another picture". A cancel has nothing to say:
                // the empty note.
                done("")
                throw e
            } catch (e: Exception) {
                say("auto mask failed. ${e.message}", bad = true)
                failed("mask", text(R.string.mask_pick_failed, e.message ?: e.javaClass.simpleName), e)
                done("")
            }
        }
        refused?.let { done(it) }
    }

    private fun pickedIn(mask: com.abrah.nightmare.MaskState): List<String> =
        mask.ops.filterIsInstance<com.abrah.nightmare.MaskOp.Pick>().map { it.target }.distinct()

    /**
     * ⭐⭐ The chip set, saved on the NODE — so it is remembered for that flow
     * and re-applied to the next photo ([com.abrah.nightmare.MaskNode.opsOf]).
     */
    private fun rememberPicks(nodeId: String, ids: List<String>) {
        editCanvas { s ->
            s.setParam(
                nodeId,
                com.abrah.nightmare.SdSampler.PICK_TARGETS,
                ids.distinct().joinToString(","),
            )
        }
    }

    /**
     ⭐ Forget the picture on a `load_image` node -- the uri AND the pixels.
     *
     * ⚠⚠ Clearing the param is only half of it. Previews are added and never
     * removed ([resolvePreviews]), so the node would keep drawing the photo the
     * user just deleted, and so would every `crop` downstream of it -- a failed
     * re-resolve leaves the last good picture in place, which is right for a
     * transient error and wrong for a deliberate delete.
     *
     * ⚠ Their SIGNATURES go too, or the next refresh finds the node unchanged
     * and never asks again.
     */
    /**
     * ⭐⭐ The Draw window's Done (`canvas/DrawWindow.kt`): the layer as a PNG under
     * `files/drawings/`, set as the image node's `drawing`; null removes the drawing.
     * ⚠ The old file is NOT deleted: a saved flow may still name it.
     */
    fun saveDrawing(nodeId: String, layer: android.graphics.Bitmap?) {
        val ctx = getApplication<Application>()
        // ⚠⚠ Audit A09-4: the NEWEST save of a node wins, not the last to finish encoding. Clear drawing (no encode)
        // landed before the autosave still writing its PNG, which then put the drawing back; two autosaves could
        // land in the wrong order the same way.
        val turn = (drawingSaves[nodeId] ?: 0) + 1
        drawingSaves[nodeId] = turn
        viewModelScope.launch {
            // ⚠ Audit V2-2: a write that fails (a full disk) is said, and the node keeps the drawing it had.
            val path = if (layer == null) "" else withContext(Dispatchers.IO) {
                runCatching {
                    drawingFile(java.io.File(ctx.filesDir, "drawings"), nodeId, System.currentTimeMillis())
                        .also { drawingEncoder(it, layer) }.absolutePath
                }
            }.getOrElse { failed("save", text(R.string.save_failed, it.message ?: it.javaClass.simpleName), it); return@launch }
            if (drawingSaves[nodeId] != turn) {
                // A newer save was asked for meanwhile: this file was never named by anything.
                if (path.isNotEmpty()) withContext(Dispatchers.IO) { java.io.File(path).delete() }
                return@launch
            }
            editCanvas { s -> s.setParam(nodeId, LoadImageNode.DRAWING, path) }
        }
    }

    /** ⚠ Main thread only: the number of the newest [saveDrawing] per node. */
    private val drawingSaves get() = desk.drawingSaves

    /** ⚠ Tests only: the PNG write of [saveDrawing]. */
    internal var drawingEncoder: (java.io.File, android.graphics.Bitmap) -> Unit = { f, b -> writePng(f, b) }

    /** ⭐ "Blank page": a white 1024² picture on an empty image node, to draw on from scratch. */
    fun blankPicture(nodeId: String, then: () -> Unit = {}) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val path = withContext(Dispatchers.IO) {
                runCatching {
                    val f = java.io.File(java.io.File(ctx.filesDir, "drawings"), "blank_${System.currentTimeMillis()}.png")
                    val bmp = android.graphics.Bitmap.createBitmap(1024, 1024, android.graphics.Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    try { writePng(f, bmp) } finally { bmp.recycle() }
                    f.absolutePath
                }
            }.getOrElse { failed("save", text(R.string.save_failed, it.message ?: it.javaClass.simpleName), it); return@launch }
            blankImages += nodeId
            editCanvas { s -> s.setParam(nodeId, "uri", path).setParam(nodeId, LoadImageNode.DRAWING, "") }
            then()
        }
    }

    fun clearImage(nodeId: String) {
        // ⚠ The doodle goes with the picture it was drawn on.
        editCanvas { s -> s.setParam(nodeId, "uri", "").setParam(nodeId, LoadImageNode.DRAWING, "") }
        val graph = canvas.workflow.graph
        fun downstream(id: String) = id == nodeId || graph.dependsOn(id, nodeId)
        canvas = canvas.copy(
            previews = canvas.previews.filterKeys { !downstream(it) },
            rendered = canvas.rendered.filterKeys { !downstream(it) },
            // ⚠⚠⚠ **…and the RECEIVED half.** It was left behind, so the bin
            // on an auto-upscaling output emptied the Made picture and left the
            // other one sitting there with a full row of buttons — which reads
            // as the bin not working at all. Reported from the phone
            // 2026-09-22. ⚠ [applyBeforeAfterPreviews] will not put it back:
            // it only records a Received picture for a node that HAS one of its
            // own, and this node no longer does.
            beforePreviews = canvas.beforePreviews.filterKeys { !downstream(it) },
            beforeHidden = canvas.beforeHidden.filterKeys { !downstream(it) },
        )
        previewSigs.keys.retainAll { !downstream(it) }
    }

    /**
     * ⭐ Drop a RENDER from the node that produced it.
     *
     * ⚠ Not [clearImage]: that clears a `load_image`'s `uri`, which a decode
     * node does not have. A render exists only as a preview and a cache entry,
     * and only the PREVIEW is dropped — see the note on the cache below.
     */
    /**
     * ⭐⭐⭐ **Drop the ENLARGEMENT, keep what the node received.**
     *
     * The bin on the Made picture of an auto-upscaling output. The un-enlarged
     * picture becomes the node's output, the pair collapses to one picture, and
     * `auto upscale` STAYS ON — this is about the render in front of you, not
     * about the setting.
     *
     * ⚠⚠⚠ It used to call [clearOutput], so both bins emptied the node and
     * the un-upscaled picture — the only copy of it anywhere — went with it.
     * Reported 2026-09-22: *"why can't deleting just the made image keep the
     * non-upscaled received img as output"*.
     *
     * ⚠⚠ The AUTOSAVED copy of the enlargement goes too, exactly as
     * [clearOutput] drops it: it is the picture being discarded. A copy kept or
     * starred by hand stays.
     */
    fun dropEnlargement(nodeId: String) {
        val before = canvas.beforePreviews[nodeId] ?: return clearOutput(nodeId)
        val made = canvas.previews[nodeId]?.first ?: canvas.rendered[nodeId]
        val dropped = kept.filter { it.auto && !it.favourite && it.id !in fromResults && it.imageId == made }
        if (dropped.isNotEmpty()) {
            dropResults(dropped.map { it.id }, autosaved = true)
        }
        canvas = canvas.copy(
            // ⚠ The received picture IS the node's output now. Nothing else
            // needs to change: `applyBeforeAfterPreviews` refuses to record a
            // Received half that is the node's own picture, so the pair stays
            // collapsed through every preview pass and across the canvas.
            previews = canvas.previews + (nodeId to before),
            rendered = canvas.rendered - nodeId,
            beforePreviews = canvas.beforePreviews - nodeId,
        )
        say("dropped the enlargement on $nodeId")
    }

    /**
     * ⭐⭐⭐ **Drop what the node RECEIVED, keep the enlargement.**
     *
     * The bin on the Received picture — the other half of [dropEnlargement].
     *
     * ⚠⚠ It has to be REMEMBERED, because the Received half is derived from
     * the upstream render on every preview pass and would otherwise return a
     * moment later. [CanvasState.beforeHidden] holds the image id, so the next
     * Run — which makes a new id — brings it back on its own.
     */
    fun dropReceived(nodeId: String) {
        val id = canvas.beforePreviews[nodeId]?.first ?: return
        canvas = canvas.copy(
            beforePreviews = canvas.beforePreviews - nodeId,
            beforeHidden = canvas.beforeHidden + (nodeId to id),
        )
        say("dropped the received picture on $nodeId")
    }

    /**
     * ⭐ Results items put on the canvas from Results ([showResultOnOutput]): the canvas's bins only clear the canvas for these,
     * and Results deletes them itself, after asking (the user, 2026-12-23). A picture a Run just made keeps the rule below.
     */
    internal val fromResults = mutableSetOf<String>()

    fun clearOutput(nodeId: String) {
        val graph = canvas.workflow.graph
        fun downstream(id: String) = id == nodeId || graph.dependsOn(id, nodeId)
        // ⭐⭐ …and the AUTOSAVED copy in History with it (the user's call,
        // 2026-09-17). ⚠ Only autosaved and not starred: a copy kept or starred
        // by hand stays — see [com.abrah.nightmare.canvas.Result.auto].
        val shownIds = canvas.previews.filterKeys { downstream(it) }.values.map { it.first }.toSet()
        // ⚠ By item too: a look not written yet would be written after the picture was cleared. ⚠⚠ Only the item of the picture
        // the node shows NOW: [LookKeeper] says what happened when it was any item the node ever had.
        val items = graph.nodes.filter { downstream(it.id) }.mapNotNull { n ->
            val shown = canvas.previews[n.id]?.first ?: return@mapNotNull null
            val original = postLooks.looks[n.id]?.takeIf { l -> l.items.any { it.imageId == shown } }?.original?.imageId ?: shown
            lookKeeper.forget(n.id, original)
        }
        val dropped = kept.filter { it.auto && !it.favourite && it.id !in fromResults && (it.imageId in shownIds || it.id in items) }
        if (dropped.isNotEmpty()) {
            dropResults(dropped.map { it.id }, autosaved = true)
        }
        canvas = canvas.copy(
            previews = canvas.previews.filterKeys { !downstream(it) },
            rendered = canvas.rendered.filterKeys { !downstream(it) },
        )
        previewSigs.keys.retainAll { !downstream(it) }
        // ⚠ The executor's cache is deliberately NOT dropped. With `seed = 0`
        // the next Run rolls a new seed, so the key differs and a fresh picture
        // is made anyway; with the seed LOCKED, getting the same picture back
        // is what locking a seed means. Clearing the cache would break the
        // second case to no benefit in the first.
        say("cleared the picture on $nodeId")
    }

    /**
     * ⭐ Write a rendered picture into the phone's gallery.
     *
     * ⚠ On IO: this encodes a PNG and hands it to MediaStore, which is a file
     * write, and a 1024² render is megabytes.
     */
    /** ⭐ The failure [com.abrah.nightmare.ui.FailureNotice] shows: one, the newest. */
    var failure by mutableStateOf<com.abrah.nightmare.ui.Failure?>(null)
        private set

    /** ⭐ The action [of] failed and no place on the screen says so: a notice with the share icon, never a [toast]. A refusal stays a toast. */
    fun failed(of: String, text: String, log: String? = null) { failure = com.abrah.nightmare.ui.Failure(of, text, log) }

    /** ⭐ …and why, for the log it shares ([ErrorReport.record]). */
    fun failed(of: String, text: String, why: Throwable) { ErrorReport.record(why); failed(of, text) }

    /** ⭐ The action [of] worked: what it said before is over. */
    fun worked(of: String) { if (failure?.of == of) failure = null }

    /** ⚠ A failed download is in the Models list too: closed here is closed there. */
    fun dismissFailure() {
        val gone = failure ?: return
        failure = null
        if (gone.of == MODELS && modelError?.let { it in gone.text } == true) modelError = null
    }

    /**
     * ⭐⭐ **The one place a gallery save is announced.**
     *
     * ⚠⚠ A `say()` line goes to the harness log, which nobody has open — so
     * saving a picture from the canvas, from a result, or from a selection all
     * appeared to do NOTHING. A toast is the right weight for it: the action
     * succeeded, it is not worth a dialog, and the user is looking at the
     * picture rather than at a log. Asked for from the phone, 2026-09-10 —
     * "consistently for any image saves, even in the node viewer".
     *
     * ⚠ On the main thread: `Toast.makeText` from a worker throws, and the
     * saves here all finish on IO.
     */
    fun toast(text: String) {
        android.widget.Toast.makeText(
            getApplication(), text, android.widget.Toast.LENGTH_SHORT,
        ).show()
    }

    /**
     * ⭐⭐ The CLIP a node's picture is the poster of, or null.
     *
     * ⚠⚠ Reversed out of [CanvasState.previews] rather than asked of the
     * caller. Every save/share surface is keyed by an **image** id — the
     * fullscreen viewer keeps `viewing` a plain image id on purpose, and the
     * inspector passes the same one — so making them clip-aware from the UI
     * side would have meant threading a node id through three composables and
     * the goldens that render them. The map that answers it is already here.
     *
     * ⚠⚠⚠ **[clipNodes] decides, exactly as it does for what animates.**
     * The `VIDEO` value flows sampler → output, so every node on the chain
     * holds the same path — and an earlier cut of this let ANY of them share
     * it, on the reasoning that they all name the same file. That is not what
     * the user sees: they see a node showing a still that sends a video.
     * Reported from the phone, 2026-09-13: *"i still don't get why the sample
     * in fullscreen/share is showing the video output"*. ⇒ The END of the
     * chain owns the clip for every purpose — looping, fullscreen, Save and
     * Share — and an upstream node saves and shares its own still.
     *
     * ⚠⚠ `isFile`, not merely non-null. The graph's MP4 is in
     * `cacheDir/video/` and Android clears that whenever it likes, so the path
     * outliving the file is the ordinary case rather than the odd one.
     */
    internal fun clipForImage(imageId: String): java.io.File? {
        // ⚠⚠ The join is [com.abrah.nightmare.canvas.clipOwner]'s, not this
        // function's — it has been hand-rolled wrongly twice and the reasoning
        // lives with it. Save, Share and every keep come through here.
        val node = com.abrah.nightmare.canvas.clipOwner(
            canvas.workflow.graph, canvas.previews, canvas.videos, imageId,
        ) ?: return chatClip(imageId)
        return canvas.videos[node]?.let { java.io.File(it) }?.takeIf { it.isFile }
    }

    /** ⭐ …of a still in the Chat whose Output has moved on: its own file, or its copy in Results. ⚠ Never of one a node shows: [clipForImage] has said no. */
    private fun chatClip(imageId: String): java.io.File? {
        if (!agentLater.isInitialized() || canvas.previews.values.any { it.first == imageId }) return null
        val clip = agent.items.firstNotNullOfOrNull { (it as? com.abrah.nightmare.agent.ChatItem.Picture)?.takeIf { p -> p.image == imageId }?.clip } ?: return null
        return java.io.File(clip).takeIf { it.isFile } ?: kept.firstOrNull { it.imageId == imageId }?.let { keptClip(it.id) }
    }

    fun saveImage(imageId: String) {
        val ctx = getApplication<Application>()
        // ⭐⭐ A clip saves as the CLIP. Writing the poster PNG while the user
        // is watching it move is the "poster frame is not a video" complaint in
        // a second place — `docs/NEODRAGON.md` §7c.
        val clip = clipForImage(imageId)
        // ⚠⚠ The BITMAP, not `images.png(...)`. The bytes form builds two
        // full copies in the heap and then caches a third in the store; at
        // SDXL-upscale size that is what stopped this working while Results —
        // which streams — kept working. [ImageSaver.saveBitmap].
        val bmp = ops.images.get(imageId)
        if (clip == null && bmp == null) {
            // ⚠ Toasted too: every OUTCOME of a save is announced the same
            // way, or the one that fails is the one nobody hears about.
            say("that picture is no longer in memory. Run again to remake it", bad = true)
            toast(text(R.string.run_picture_not_in_memory))
            return
        }
        // ⭐ GitHub #106: what made it goes into the file. Read here, on main, where the canvas is.
        val info = if (clip == null) canvasPngInfo(imageId) else null
        val solid = com.abrah.nightmare.three.isObjectFile(clip?.path)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val name = "nightmare-" + System.currentTimeMillis()
            val where = runCatching {
                if (clip != null && solid) {
                    com.abrah.nightmare.three.publishObject(ctx, clip, name + ".glb").toString()
                } else if (clip != null) {
                    com.abrah.nightmare.npu.VideoWriter
                        .publish(ctx, clip, name + ".mp4").toString()
                } else {
                    ImageSaver.saveBitmap(ctx, bmp!!, name, info)
                }
            }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                val what = if (solid) "3D object" else if (clip != null) "clip" else "picture"
                where.fold(
                    onSuccess = {
                        say("saved " + what + " to " + it)
                        worked("save")
                        toast(text(if (solid) R.string.save_object_downloads else if (clip != null) R.string.save_clip_gallery else R.string.save_gallery))
                    },
                    onFailure = {
                        say("could not save the " + what + ". ${it.message}", bad = true)
                        failed("save", text(R.string.save_failed, it.message.toString()), it)
                    },
                )
            }
        }.heldAway()
    }

    /**
     * ⭐⭐ Write every consumer-derived output size into the node that must
     * produce it.
     *
     * ⚠⚠ Here rather than in the inspector, though the inspector is where the
     * user sees it. A preview runs the REAL node from its REAL params, so if the
     * size lived only in the sheet the node's own thumbnail would disagree with
     * the framing view above it -- and a workflow saved without the sheet ever
     * being opened would render something else again. ⇒ The graph is the single
     * copy, the canvas keeps it true, and the widgets are shown locked with the
     * reason (`Framing.kt`).
     *
     * ⚠ Returns the SAME state when nothing moved, so this cannot loop: the
     * write it makes is exactly the value the next derivation computes.
     */
    /**
     * The node types to reason about [graph] with.
     *
     * ⚠⚠ **Built-ins unless the graph actually names a pack.** Resolving
     * [nodeTypes] builds the QuickJS runtime, and `restoreWorkflow` is explicit
     * that a built-ins-only workflow must not pay for the engine merely to be
     * reopened. Calling `nodeTypes` unconditionally broke four
     * `WorkflowRestoreTest` cases with `UnsatisfiedLinkError` -- on the JVM
     * there is no native library at all -- and on a phone it would have been an
     * invisible cost on the app's own start-up path.
     *
     * ⚠ A pack-qualified type name is the test, which is the same `pack:Node`
     * spelling the manifest and the workflow file use.
     */
    private fun typesFor(graph: Graph): Map<String, NodeType> =
        if (graph.nodes.any { ':' in it.type }) nodeTypes else NODE_TYPES

    /**
     * ⭐⭐ Audit A08-2: one step of a finger on the canvas, applied to the canvas AS IT IS NOW, and what it is after.
     * The gesture loop handed back whole states derived from its press-time copy, so whatever this class wrote
     * while a finger was down (a new photo's fit and its Crop window, the Output sheet after a Run, a restored
     * flow) was undone by the next pointer event and that state was autosaved on the lift.
     */
    fun gesture(change: (CanvasState) -> CanvasState): CanvasState {
        val next = change(canvas)
        if (next !== canvas) updateCanvas(next)
        return canvas
    }

    fun updateCanvas(incoming: CanvasState) {
        val next = incoming
        val changed = next.workflow !== canvas.workflow
        val opened = next.editing != canvas.editing
        if (changed) offerSwitchedOn(canvas.workflow.graph, next.workflow.graph)
        // ⚠⚠ **Previews are OURS, and [next]'s copy of them is thrown away.**
        //
        // The canvas hands back a whole `CanvasState` derived from the one it
        // was composed with, and during a drag several pointer events are
        // handled between two recompositions -- so every one of them carries the
        // preview map as it was at the last frame. A picture resolved in between
        // was therefore applied and then immediately overwritten by the next
        // pointer event, which is precisely "it doesn't update the image in the
        // canvas view" while the sheet above it was already correct. Reported
        // from the phone, 2026-09-09, on the build that added free previews.
        //
        // ⇒ Nothing in the UI ever ADDS or removes a preview -- only
        // [resolvePreviews] and the Run do -- so the invariant is simply that
        // this map does not travel through the composition at all.
        val prev = canvas
        // ⚠⚠ Every map the VM writes asynchronously (hints, clips, before/after) is
        // the VM's for the same reason as previews: a pan that started before a run
        // finished republished its press-time copy and wiped the clip. Only a key the
        // UI's own edit made (a rename's new id) comes from [next]; a deleted node's
        // keys are dropped.
        val ids = if (changed) next.workflow.graph.nodes.mapTo(HashSet()) { it.id } else emptySet()
        val oldIds = if (changed) prev.workflow.graph.nodes.mapTo(HashSet()) { it.id } else emptySet()
        fun <V> ours(vm: Map<String, V>, ui: Map<String, V>): Map<String, V> =
            if (!changed || vm === ui) vm
            else vm.filterKeys { it in ids } + ui.filterKeys { it in ids && it !in oldIds }
        canvas = next.copy(
            previews = ours(prev.previews, next.previews),
            // ⚠ The VM's, for the same reason as previews.
            rendered = ours(prev.rendered, next.rendered),
            controlHints = ours(prev.controlHints, next.controlHints),
            videos = ours(prev.videos, next.videos),
            beforePreviews = ours(prev.beforePreviews, next.beforePreviews),
            beforeHidden = ours(prev.beforeHidden, next.beforeHidden),
            // ⚠ The crop request is the VM's too, for the same reason: it is set
            // when a picture ARRIVES, between two frames, and a pointer event
            // carrying the last frame's copy would erase it. ⚠ Closing the sheet
            // still clears it.
            cropRequest = if (next.editing == null) null else prev.cropRequest ?: next.cropRequest,
        )
        if (changed) changedByHand(prev.workflow.graph)
        // ⚠⚠ …or when only the VIEW moved, or a gesture ENDED. A node drag's release
        // hands back the same workflow object and a pan changes no node, so neither
        // `changed` nor a viewport compare against [next] itself (the old code) ever
        // saved them: positions and view were lost to a reclaim. ⚠ Gated on Idle, so
        // this is one debounced write per gesture rather than one per pointer event.
        val idle = next.gesture is com.abrah.nightmare.canvas.Gesture.Idle
        val gestureEnded = idle && prev.gesture !is com.abrah.nightmare.canvas.Gesture.Idle
        val viewMoved = next.viewport != prev.viewport ||
            next.zoomLocked != prev.zoomLocked || next.panLocked != prev.panLocked
        if (idle && (changed || viewMoved || gestureEnded)) saveWorkflow()
        // ⭐ A picture that can be made without the NPU is made now, not at
        // Run. ⚠ Guarded on an actual edit: `updateCanvas` also fires on every
        // pointer event of a pan, and relaunching the job for those would be
        // work for nothing. [refreshPreviews] is debounced and signature-checked
        // on top of that, so a node DRAG -- which changes the workflow but not a
        // single param -- costs one cancelled coroutine and no graph run.
        if (changed || opened) refreshPreviews()
        // ⭐ A post-processing switch or setting works on the picture that is there ([PostLooks]).
        if (changed) for (n in canvas.workflow.graph.nodes) {
            if (n.type != MediaOutputNode.name) continue
            val was = prev.workflow.graph.byId[n.id] ?: continue
            if (was === n) continue
            // ⭐ The Run that goes on hears of it at once ([UpscaleSwitch]). ⚠ Its own flow's Outputs only: the other flow has the same node ids.
            if (busy && runDesk === desk && runLabel in RUNS) MediaOutputNode.autoUpscales(n).let { on -> if (on != MediaOutputNode.autoUpscales(was)) ops.upscaleSwitch.turned(n.id, on) }
            // ⚠ An upscaler NAMED here is chosen, also when it is the default by now.
            val named = was.params[MediaOutputNode.UPSCALER] != n.params[MediaOutputNode.UPSCALER]
            if (named || PostSteps.read(was) != PostSteps.read(n)) postLooks.sync(n.id, PostSteps.read(was))
            if (com.abrah.nightmare.three.ObjectNode.switched(was, n)) syncObject(n.id)
        }
    }

    private val store by lazy {
        WorkflowStore(java.io.File(getApplication<Application>().filesDir, "workflows"))
    }

    // ---- results ---------------------------------------------------------

    private val results by lazy {
        com.abrah.nightmare.canvas.ResultsStore(
            java.io.File(getApplication<Application>().filesDir, "results")
        )
    }

    var kept by mutableStateOf<List<com.abrah.nightmare.canvas.Result>>(emptyList())
        private set

    /** ⭐ The same results, with each sweep gathered into one entry. */
    var keptGroups by mutableStateOf<List<com.abrah.nightmare.canvas.ResultGroup>>(emptyList())
        private set

    var keptBytes by mutableStateOf(0L)
        private set

    /**
     * ⚠ Thumbnails decoded once and cached, like [bitmaps]. A list of 1024²
     * PNGs decoded per frame is a megabyte per card per frame.
     */
    private val thumbs = mutableStateMapOf<String, ImageBitmap>()
    /** ⚠ Insertion order for [thumbs], oldest first. ~0.6 MB each at 384 px. */
    private val thumbOrder = ArrayDeque<String>()
    private val THUMB_CACHE = 96

    /** ⚠ Every per-result cache, on every delete path (only one used to clear any). */
    private fun forgetCached(id: String) {
        thumbs.remove(id); thumbOrder.remove(id)
        fullImages.remove(id); fullBudget.remove(id)
        unreadable.remove(id)
        resultTagCache.remove(id)
        tagsUnread.remove(id)
    }

    /**
     * ⚠⚠ Ids with a decode already in flight, so a LazyVerticalGrid
     * recomposing the same item several times per scroll frame launches ONE
     * coroutine per id, not one per composition.
     */
    private val thumbLoading = mutableSetOf<String>()

    /**
     * ⭐⭐ Async, off the main thread. Returns the cached bitmap immediately
     * when there is one and null otherwise, kicking off a decode that fills
     * `thumbs` (a `mutableStateMapOf`, so the write itself triggers the
     * recomposition that shows the picture once it lands).
     *
     * ⚠⚠ This used to decode SYNCHRONOUSLY, inline, on whatever thread calls
     * it — which for every caller is composition. Reported 2026-09-18 as
     * still-visible lag after the pager's own decode was already fixed: the
     * GRID was the other half, `BitmapFactory.decodeFile` twice per thumbnail
     * (a bounds pass, then the real one) on the UI thread, once per new item
     * scrolled into view. Small per call, but disk I/O on the thread that owns
     * the frame budget is exactly the "something stupidly inefficient" this
     * was asked to find.
     */
    internal var thumbnailOf: (String) -> Bitmap? = { results.thumbnail(it) }

    fun thumbnailFor(id: String): ImageBitmap? {
        thumbs[id]?.let { return it }
        if (thumbLoading.add(id)) {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val got = decodeTwice { thumbnailOf(id)?.asImageBitmap() }
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    thumbLoading.remove(id)
                    val bmp = got.getOrNull()
                    if (bmp != null) {
                        unreadable.remove(id)
                        // ⚠ Bounded like [fullImages]: unbounded, a long scroll of a
                        // big library pinned hundreds of MB the model needed.
                        thumbOrder.addLast(id)
                        while (thumbs.size >= THUMB_CACHE) {
                            val oldest = thumbOrder.removeFirstOrNull() ?: break
                            thumbs.remove(oldest)
                        }
                        thumbs[id] = bmp
                    } else markUnreadable(id, "thumbnail")
                }
            }
        }
        return null
    }

    /**
     * ⭐⭐ Kept results whose PNG will not decode — drawn as a "can't read this
     * picture" card instead of a blank one.
     *
     * ⚠⚠ A failed decode used to write NOTHING, so no recomposition followed
     * and the card stayed an empty grey square forever, indistinguishable from
     * one still loading. Reported from a phone 2026-09-19; the cause was two
     * autosaves interleaving one PNG (`ResultsStore.keep`), and the files that
     * race already wrote cannot be repaired — this is how their owner finds and
     * deletes them. ⚠ A state map, so marking one redraws the card.
     */
    private val unreadable = mutableStateMapOf<String, Unit>()

    fun resultUnreadable(id: String): Boolean = id in unreadable

    /**
     * ⚠ Audit V2-13: a result deleted under its decode throws (the file is checked, then opened), and the scope has no
     * handler: the app closed. ⭐ A throw, or no picture at all, may be a moment's trouble (no memory, no free file handle), so
     * it is tried once more a second later. ⚠ Failed twice it must still be SAID ([markUnreadable]): nothing else draws the card again, and
     * the grid asks only when it is drawn.
     */
    private suspend fun <T> decodeTwice(decode: () -> T): kotlin.Result<T> {
        val first = runCatching(decode)
        if (first.getOrNull() != null) return first
        kotlinx.coroutines.delay(1_000)
        return runCatching(decode)
    }

    private fun markUnreadable(id: String, what: String) {
        unreadable[id] = Unit
        android.util.Log.w("Harness", "result $id: $what decode failed (${results.imageFile(id).length()} bytes)")
    }

    fun refreshResults() {
        viewModelScope.launch { refreshResultsNow() }
    }

    /**
     * ⭐ Audit V2-10: the folder is read on IO (one JSON per result, on every star, keep and delete) and shown on Main.
     * Returns with [kept] at least as new as this call: a caller that reads [kept] next waits here.
     * ⚠ What could not be read is asked for again up to [tries] times, a second apart, and nobody waits for that: what CAN be shown is.
     */
    internal suspend fun refreshResultsNow(tries: Int = 2) {
        val turn = ++resultsAsked
        resultsAgain?.cancel()
        // ⚠ ONE listing: `grouped()` used to list and parse every result's JSON a second time.
        val read = withContext(Dispatchers.IO) { runCatching { results.listed() to results.bytes() } }
        // ⚠ An older read landing late must not undo a newer one. Not "only the newest", as [refreshModels]: a caller
        // waiting for its own item would then return before anything showed it.
        if (turn < resultsShown) return
        // ⚠ A listing that fails is not an empty folder: the old list stays on screen.
        val (all, bytes) = read.getOrElse { why ->
            listBehind = true
            if (tries > 0) { readAgain(tries - 1); return }
            say("results: ${why.message ?: why.javaClass.simpleName}", bad = true)
            ErrorReport.record(why)
            resultsFailed = true
            return
        }
        resultsFailed = false
        resultsShown = turn
        val shut = all.filter { it.detailsUnread }.mapTo(HashSet()) { it.id }
        listBehind = shut.any { it !in neverOpened }
        // ⚠ Not at every later reading: a file that is broken for good would cost three of each.
        if (tries > 0 && shut.any { it !in neverOpened }) readAgain(tries - 1) else neverOpened = shut
        // ⭐ What was known of such an item before is still true; with nothing known it stays as its picture alone.
        val before = if (shut.isEmpty()) emptyMap() else kept.associateBy { it.id }
        if (tagsUnread.isNotEmpty()) { tagsUnread.clear(); tagsTurn++ }
        showResults(all.filter { it.id !in goingResults }.map { if (it.detailsUnread) before[it.id] ?: it else it })
        keptBytes = bytes
        resultsRead = true
        readClipLengths(all)
    }

    /**
     * ⭐ A clip kept before its length was stored gets it here, once, off the main thread ([ResultsStore.withClipLengths]).
     * ⚠ AFTER the list is shown: every old clip is opened for it, and the page stayed blank until the last one.
     */
    private fun readClipLengths(all: List<com.abrah.nightmare.canvas.Result>) {
        viewModelScope.launch {
            val timed = withContext(Dispatchers.IO) { results.withClipLengths(all) }
                .filterIndexed { i, r -> r !== all[i] }.associateBy { it.id }
            if (timed.isEmpty()) return@launch
            // ⚠ Onto the list as it is NOW: a star or a delete may have changed it meanwhile.
            showResults(kept.map { r -> timed[r.id]?.let { r.copy(clipMs = it.clipMs, clipFrames = it.clipFrames) } ?: r })
        }
    }

    private fun readAgain(tries: Int) {
        resultsAgain = viewModelScope.launch {
            kotlinx.coroutines.delay(1_000)
            // ⚠ Let go of first: the reading stops a waiting one, and this is the one it would stop.
            resultsAgain = null
            refreshResultsNow(tries)
        }
    }

    private var resultsAgain: kotlinx.coroutines.Job? = null

    /** ⚠ The last reading failed, or held an item it could not open: [kept] says nothing about what was saved ([settleBatch]). */
    private var listBehind = false

    /** ⭐ The last reading failed for good: with nothing to show, the page says so and not "Loading". */
    var resultsFailed by mutableStateOf(false)
        private set

    private var resultsAsked = 0
    private var resultsShown = 0

    /** Results whose details would not open at the last reading. */
    private var neverOpened: Set<String> = emptySet()

    /** False until the first listing landed: the tab must not say "nothing kept yet" while it reads. */
    var resultsRead by mutableStateOf(false)
        private set

    /** ⚠ Main thread only: results whose files are being deleted, which a listing under way may still hold. */
    private val goingResults = mutableSetOf<String>()

    /**
     * ⭐ Results leave the screen NOW; their files go on IO. ⚠ [autosaved]: a bin on the canvas, which takes only what autosave made.
     * The item's file has the last word ([com.abrah.nightmare.canvas.ResultsStore.deleteAutosaved]), and one it refused is shown again.
     */
    private fun dropResults(ids: Collection<String>, autosaved: Boolean = false) {
        if (ids.isEmpty()) return
        val gone = ids.toSet()
        goingResults += gone
        gone.forEach(::forgetCached)
        val were = kept.filter { it.id in gone }
        showResults(kept.filter { it.id !in gone })
        viewModelScope.launch {
            val left = withContext(Dispatchers.IO) {
                gone.forEach { runCatching { if (autosaved) results.deleteAutosaved(it) else results.delete(it) } }
                gone.filter { results.imageFile(it).isFile }.toSet()
            }
            // ⚠ Only what is still there: a listing begun before the delete may land after it, and it holds the deleted ones.
            goingResults -= left
            val stay = were.filter { autosaved && it.id in left }
            // ⚠ Not left to the next reading: that one may be the one that fails.
            if (stay.isNotEmpty()) showResults((kept + stay.filter { s -> kept.none { it.id == s.id } }).sortedByDescending { it.savedAt })
            refreshResultsNow()
        }
    }

    private fun showResults(all: List<com.abrah.nightmare.canvas.Result>) {
        kept = all
        keptGroups = results.grouped(all)
        // ⚠⚠ The viewer swipes a COPY taken when it opened, so it must follow the
        // refresh: its star read the stale `favourite` (a second tap re-sent
        // `!false`, never un-starring) and a picture deleted after a swipe stayed
        // on screen. Gone ids leave the set; an empty set closes the viewer.
        if (viewingResult != null) {
            val byId = (kept + keptGroups.flatMap { it.items }).associateBy { it.id }
            val next = viewingSet.mapNotNull { byId[it.id] }
            viewingSet = next
            if (next.isEmpty()) closeResult()
            else if (next.none { it.id == viewingResult?.id }) viewingResult = next.first()
        }
    }

    /**
     * ⭐⭐ Keep a picture AND the graph that made it.
     *
     * ⚠ The graph is captured NOW, not when the picture was made — which is the
     * same thing only because the canvas cannot have changed between a render
     * finishing and the user tapping the star on it. ⚠ If that ever stops being
     * true (a background run, say) this has to capture at render time instead.
     */
    /**
     * @param flow the graph that ACTUALLY produced this picture, when it is not
     *   the one on the canvas.
     *
     * ⚠⚠ A batch run needs this. Each iteration runs a COPY with overrides
     * applied, so storing `canvas.workflow` would file every result under the
     * un-swept graph — and "Open flow" on the seed-3 picture would restore a
     * flow that makes the seed-1 one. The stored flow is the whole reason
     * Results is more than a gallery.
     */
    /**
     * ⭐⭐ Is this picture already kept? Drives the star's filled/outline state.
     *
     * ⚠ Matched on [Result.imageId], a content address, so the SAME pixels
     * re-rendered from a cache still read as kept.
     */
    fun isKept(imageId: String): Boolean {
        // ⭐ With Autosave on the tick means kept by hand: what autosave holds changes with the next look, so the save icon has work left.
        val auto = MediaOutputNode.autosaves(canvas.workflow.graph)
        return kept.any { it.imageId == imageId && (it.byHand || !auto) }
    }

    /**
     * ⭐⭐ Star, or UN-star. A second tap removes what the first kept.
     *
     * ⚠⚠ The star was one-way: tapping it again filed a SECOND copy of the
     * same picture, so a mis-tap could only be undone by going to Results and
     * deleting it. Asked for from the phone, 2026-09-11.
     *
     * ⚠ Removes every result naming this image, not just the first — a
     * duplicate kept before this existed should not survive the un-star and
     * leave the state looking unchanged.
     */
    fun toggleKeepResult(
        imageId: String,
        flow: com.abrah.nightmare.canvas.Workflow? = null,
        batchId: String? = null,
        batchLabel: String = "",
        /**
         * ⭐⭐ True when the STAR did this rather than the disk (2026-09-15).
         *
         * ⚠⚠ The two buttons differ only in this flag, and the TOGGLE differs
         * with them: the disk un-keeps (the picture leaves Results), while the
         * star on something already kept only clears the FLAG — un-starring
         * must not throw away a picture the user kept on purpose.
         */
        favourite: Boolean = false,
    ) {
        if (!favourite && MediaOutputNode.autosaves(canvas.workflow.graph)) { keepLook(imageId); return }
        // ⚠ The look on screen may not be in its item yet: a star now would find no item and keep a second one.
        if (lookKeeper.pending) {
            viewModelScope.launch { lookKeeper.flush().join(); toggleKeepResult(imageId, flow, batchId, batchLabel, favourite) }
            return
        }
        val existing = kept.filter { it.imageId == imageId }
        if (existing.isEmpty()) {
            keepResult(imageId, flow, batchId, batchLabel, favourite)
            return
        }
        // ⭐ Already kept, and the STAR was tapped: flip the flag, keep the picture.
        if (favourite) {
            val on = !existing.any { it.favourite }
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                existing.forEach { runCatching { results.setFavourite(it.id, on) } }
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    say(if (on) "favourited" else "un-favourited")
                    refreshResults()
                }
            }
            return
        }
        // ⚠⚠ A picture opened FROM Results is never deleted from the canvas (the user, 2026-12-23, as [clearOutput]): Results
        // deletes it itself, after asking.
        val mine = existing.filter { it.id !in fromResults }
        if (mine.isEmpty()) {
            toast(text(R.string.kept_delete_in_results))
            return
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            mine.forEach { runCatching { results.delete(it.id) } }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                say("removed from Results")
                refreshResults()
            }
        }
    }

    /** ⚠ Pictures whose save icon was tapped and is not done yet: a second tap on a slow one is not the tap back. */
    private val holdingLooks = mutableSetOf<String>()

    /**
     * ⭐⭐ The save icon with Autosave on (Abraham, 2026-12-31: Results can keep more than one form of the same output). Autosave's item becomes
     * one kept by hand, and the looks after it go into an item of their own ([LookKeeper]). A second tap gives it back to autosave.
     * ⚠ In the keeper's own turn: this look is written before it, and a look tried a moment later is written after it.
     */
    private fun keepLook(imageId: String) {
        if (!holdingLooks.add(imageId)) return
        // ⚠ Now: the picture store forgets old pictures, and the screen still has this one.
        shownPixels(imageId)
        lookKeeper.flush {
            try {
                val same = kept.filter { it.imageId == imageId }
                val hand = same.filter { it.byHand }
                if (same.isEmpty()) keepResult(imageId).written()
                else if (hand.isEmpty()) {
                    val ok = withContext(Dispatchers.IO) { same.map { results.setAuto(it.id, false) }.all { it } }
                    say(if (ok) "kept this look, with the flow that made it" else "could not keep this look", bad = !ok)
                } else giveBack(imageId, same, hand)
                refreshResultsNow()
            } finally {
                holdingLooks.remove(imageId)
            }
        }
    }

    /**
     * ⭐ The tick tapped with Autosave on: as if it had never been kept. The look on screen is what autosave keeps, so its item becomes
     * autosave's again and the one autosave had meanwhile goes. ⚠ A picture that is not the look on screen (the one before an
     * enlargement) goes only where autosave has an item of it. ⚠⚠ One opened from Results and kept or starred stays as it is: given
     * back, the next look would take its place, a picture starred on purpose.
     */
    private suspend fun giveBack(
        imageId: String, same: List<com.abrah.nightmare.canvas.Result>, hand: List<com.abrah.nightmare.canvas.Result>,
    ) {
        if (hand.any { it.id in fromResults }) { toast(text(R.string.kept_delete_in_results)); return }
        val outs = canvas.workflow.graph.nodes.filter { it.type == MediaOutputNode.name }.map { it.id }
        val node = outs.firstOrNull { canvas.previews[it]?.first == imageId }
        val near = node ?: outs.firstOrNull { o -> canvas.beforePreviews[o]?.first == imageId || postLooks.of(o)?.items.orEmpty().any { it.imageId == imageId } }
        val original = near?.let { postLooks.of(it)?.original?.imageId ?: canvas.previews[it]?.first }
        val own = if (near == null || original == null) null else lookKeeper.itemOf(near, original)?.let { id -> kept.firstOrNull { it.id == id && !it.byHand } }
        if (node == null && own != null) {
            dropResults(hand.map { it.id })
            say("removed from Results")
            return
        }
        val stays = hand.first()
        // ⚠ First this, then the others: killed in between, there is one too many, never one too few.
        if (!withContext(Dispatchers.IO) { results.setAuto(stays.id, true) }) { say("could not give this look back to autosave", bad = true); return }
        if (node != null && original != null && stays.videoPath == null) lookKeeper.bind(node, stays.id, original)
        // ⚠ Autosave's own may be one opened from Results: only Results deletes that.
        val (byHand, autosaves) = (same + listOfNotNull(own.takeIf { node != null })).distinctBy { it.id }
            .filter { it.id != stays.id && it.id !in fromResults }.partition { it.byHand }
        dropResults(byHand.map { it.id })
        dropResults(autosaves.map { it.id }, autosaved = true)
        say("autosave keeps this picture again")
    }

    /**
     * ⭐ Whether the Results tab is showing favourites only.
     *
     * ⚠ On the ViewModel rather than inside the screen so it survives opening a
     * result and coming back — a filter that resets every time you look at a
     * picture is a filter nobody uses twice.
     */
    var favouritesOnly by mutableStateOf(false)
        private set

    fun showFavouritesOnly(on: Boolean) { favouritesOnly = on }

    /** ⭐ GitHub #253: what the funnel beside it hides, here for the same reason. The tab and a turned phone each drop the screen's own state. */
    val resultFilter = mutableStateOf(com.abrah.nightmare.ui.ResultFilter())

    // ---- swapping a sampler's checkpoint, in the node ---------------------

    /**
     * ⭐⭐⭐ A swap waiting on the user's yes — and everything the dialog needs
     * to say what it will change.
     *
     * ⚠⚠ It used to carry three fields and the dialog **was never built**:
     * `pendingSwap` reached `CanvasScreen` as a parameter that nothing in its
     * body read, so picking a checkpoint from another family set this and then
     * silently did nothing at all. Half of *"the checkpoint picker is broken"*,
     * 2026-09-15, was exactly that.
     *
     * ⚠ Every field here is a thing to OFFER, and each is null when there is
     * nothing to offer — [HarnessViewModel.setNodeModel] applies straight away
     * when they all are, so the dialog appears when it has something to ask and
     * not on every tap of a list.
     */
    data class ModelSwap(
        val nodeId: String,
        val spec: ModelSpec,
        val newType: String,
        /** The family being left, or null when the family does not change. */
        val fromFamily: Family? = null,
        /** The prompt node feeding this sampler, when its text would change. */
        val promptNode: String? = null,
        /** What that node would say — shown, because it replaces what is typed. */
        val prompt: String = "",
        val negative: String = "",
        /** `20 steps, cfg 7.5, dpmpp` when the checkpoint publishes different ones. */
        val recipe: String? = null,
        /**
         * ⭐ The radios' starting answers: what the user chose LAST time
         * (asked for 2026-09-17), "take theirs" until they have chosen once.
         */
        val takePromptDefault: Boolean = true,
        val takeRecipeDefault: Boolean = true,
    )

    var pendingSwap by mutableStateOf<ModelSwap?>(null)
        private set

    private val swapPrefs get() =
        getApplication<Application>().getSharedPreferences("nightmare", android.content.Context.MODE_PRIVATE)

    /**
     * ⭐ The dialog's confirm: remember both answers, then apply. ⚠ Only a
     * choice the dialog SHOWED is remembered — a row it hid had no answer.
     */
    fun confirmSwap(swap: ModelSwap, takeRecipe: Boolean, takePrompt: Boolean) {
        swapPrefs.edit().apply {
            if (swap.recipe != null) putBoolean(SWAP_TAKE_RECIPE, takeRecipe)
            if (swap.promptNode != null) putBoolean(SWAP_TAKE_PROMPT, takePrompt)
        }.apply()
        applyNodeModel(swap.nodeId, swap.spec, swap.newType, takeRecipe, takePrompt)
    }

    fun cancelSwap() { pendingSwap = null }

    /**
     * ⚠ [busy] OR an install — for the HARNESS screen, whose buttons are
     * gated on "the app is doing something long", and which is the reason the
     * two were ever one flag. ⚠⚠ The canvas must NOT read this: its Run button
     * becomes a Cancel, and a download is not a run to cancel.
     */
    val working: Boolean get() = busy || installing != null

    /**
     * ⭐ A model's Use button ([com.abrah.nightmare.ui.LocalUseEnabled]): live during a download, as a run is since
     * GitHub #68 (the run itself still checks what it loads, [runsBesideDownload]). ⚠ Not while models MOVE: every
     * path changes under the selection.
     */
    val canUse: Boolean get() = !busy && installing != MOVE_ID

    /**
     * ⭐⭐⭐ Point one sampler at a different checkpoint.
     *
     * ⚠⚠ When the FAMILY changes the node's TYPE changes with it — `sd15.sample`
     * becomes `sdxl.sample` — and that is safe precisely because the two declare
     * the same ports (`docs/ARCHITECTURE.md` §5.7): every wire survives, which
     * was the user's own argument for allowing it. ⚠ Capability never changes
     * here: a `sample` cannot become an `inpaint`, because those do NOT have the
     * same ports and a mask wire would be dropped.
     *
     * ⚠ It asks first when the family moves, and only then.
     */
    /**
     * ⭐⭐ The node whose text feeds this sampler, if any.
     *
     * ⚠ By WIDGET, not by type — the same test [modelPromptRetarget] uses, so a
     * plugin prompt node is offered on the same terms a built-in one is.
     */
    private fun promptFeeding(nodeId: String): Node? {
        val g = canvas.workflow.graph
        val src = g.byId[nodeId]?.inputs?.get("prompt")?.node ?: return null
        val n = g.byId[src] ?: return null
        val has = nodeTypes[n.type]?.widgets?.map { it.name }?.toSet().orEmpty()
        return n.takeIf { "prompt" in has && "negative" in has }
    }

    fun setNodeModel(nodeId: String, modelId: String) {
        val spec = ModelCatalog.byId(modelId) ?: return
        // ⚠⚠ Refused with the REASON rather than silently accepted. A node
        // pointed at a checkpoint that is not on the phone fails at Run, nine
        // seconds and one backend launch later, with an error about a directory.
        // ⚠ "Partial" is its own answer: an import that lost a file looks
        // installed from the outside (the folder is there, it is gigabytes) and
        // this is the only place that says otherwise.
        val ctx = getApplication<Application>()
        if (!spec.installed(ctx)) {
            val missing = spec.missing(ctx)
            toast(
                if (missing.isEmpty()) text(R.string.models_named_not_installed, spec.label)
                else text(R.string.models_named_incomplete, spec.label, missing.joinToString())
            )
            return
        }
        val node = canvas.workflow.graph.byId[nodeId] ?: return
        val type = nodeTypes[node.type] as? SdSampler ?: return
        val newType = SdSampler.typeFor(spec.family, type.inpaint)

        // ⭐⭐⭐ **…and the PROMPT, which the user asked to be offered here.**
        //
        // ⚠⚠ Offered rather than applied. The top-bar picker rewrites a prompt
        // silently through [modelPromptRetarget], and may, because that function
        // only ever overwrites text the app itself wrote. Here the answer is a
        // dialog instead: a checkpoint swap inside a node is a deliberate act on
        // one sampler, and the person doing it is the one who can say whether
        // the sentence they typed should follow. The user's ask, 2026-09-15 —
        // *"when changing checkpoint also allow to change the prompt"*.
        val feeder = promptFeeding(nodeId)
        val promptNode = feeder?.takeIf {
            it.params["prompt"] != starterFor(spec, it.params["prompt"]) ||
                it.params["negative"] != spec.starterNegative
        }
        // ⚠ Only when the checkpoint's published numbers differ from what this
        // node already carries — a row saying "and its settings" that changes
        // nothing is a row that teaches people to ignore the dialog.
        val recipe = listOf(
            "steps" to spec.steps.toString(),
            "cfg" to spec.cfg.toString(),
            "scheduler" to spec.scheduler,
        ).takeIf { r -> r.any { node.params[it.first] != it.second } }
            ?.let { "${spec.steps} steps, cfg ${spec.cfg}, ${spec.scheduler}" }

        val swap = ModelSwap(
            nodeId, spec, newType,
            fromFamily = type.family.takeIf { it != spec.family },
            promptNode = promptNode?.id,
            prompt = starterFor(spec, feeder?.params?.get("prompt")),
            negative = spec.starterNegative,
            recipe = recipe,
            takePromptDefault = swapPrefs.getBoolean(SWAP_TAKE_PROMPT, true),
            takeRecipeDefault = swapPrefs.getBoolean(SWAP_TAKE_RECIPE, true),
        )
        // ⚠ Nothing to ask → nothing is asked. Picking a second SD 1.5
        // checkpoint whose recipe matches rewrites one param, and a dialog for
        // that would be a dialog on every tap of a list.
        if (swap.fromFamily == null && swap.promptNode == null && swap.recipe == null) {
            applyNodeModel(nodeId, spec, newType, takeRecipe = false)
        } else {
            pendingSwap = swap
        }
    }

    /**
     * @param takeRecipe overwrite `steps`/`cfg`/`scheduler` with the
     *   checkpoint's published ones. ⚠⚠ **Off by default** — the user's call,
     *   2026-09-15. `modelRecipeRetarget` does overwrite them when the PICKER
     *   changes model, on the reasoning that asking for a checkpoint is asking
     *   for its settings; inside a node the user has usually just tuned those
     *   numbers, and losing them to a family swap is the surprise.
     */
    fun applyNodeModel(
        nodeId: String,
        spec: ModelSpec,
        newType: String,
        takeRecipe: Boolean,
        /**
         * ⭐ Also write [ModelSpec.starterPrompt] onto the prompt node feeding
         * this sampler.
         *
         * ⚠⚠ Unlike [modelPromptRetarget] this DOES overwrite a sentence the
         * user typed. `ModelSwapDialog` defaults its radio to yes and calls that
         * the recommended answer, which is only defensible because the dialog
         * SHOWS the replacement text first. ⚠ The parameter's own default stays
         * **false**, so any caller that does not ask a person changes nothing.
         */
        takePrompt: Boolean = false,
    ) {
        pendingSwap = null
        val g = canvas.workflow.graph
        val node = g.byId[nodeId] ?: return
        // ⚠⚠ The SIZE has to move: SDXL renders 1024 whatever the request says
        // (`docs/MODELS.md` §3), so a node left at 512 would render 1024 and
        // decode it as 512 — a plausible picture, silently wrong.
        val params = node.params.toMutableMap()
        params["model"] = spec.id
        // ⭐⭐ "Keep my settings" keeps the SIZE too, pulled inside what the new model renders
        // (GitHub #33, the user's call 2026-10-15: clamped, not reset). Taking the model's
        // settings takes the size it starts at ([ModelSpec.bornAt]).
        val size = if (takeRecipe) spec.bornAt else {
            val w0 = node.params["width"]?.toIntOrNull()
            val h0 = node.params["height"]?.toIntOrNull()
            if (w0 != null && h0 != null) ModelCatalog.keptSize(getApplication(), spec, w0, h0) else spec.bornAt
        }
        params["width"] = size.width.toString()
        params["height"] = size.height.toString()
        if (takeRecipe) {
            params["steps"] = spec.steps.toString()
            params["cfg"] = spec.cfg.toString()
            params["scheduler"] = spec.scheduler
        }
        // ⚠ A sampler the new family does not have is replaced even when the
        // recipe was declined: `dpm` on Anima is not refused, it silently runs
        // the ancestral sampler under the wrong name.
        if (params["scheduler"] !in ModelCatalog.schedulersFor(spec.family)) {
            params["scheduler"] = spec.scheduler
        }
        // ⚠ …and an armed SWEEP of them, for the same reason: every name the family has not ran one sampler under it.
        val sweepKey = BatchParams.keyFor("scheduler")
        val sweepKept = BatchParams.afterRetype(params, newType, nodeTypes)[sweepKey]
        if (sweepKept == null) params.remove(sweepKey) else params[sweepKey] = sweepKept
        // ⭐ A Fill model fills the hole whole ([ModelSpec.fill], GitHub #183): its inpaint at 1.0.
        if (spec.fill && (nodeTypes[newType] as? SdSampler)?.inpaint == true) params["denoise"] = "1.0"
        // ⭐⭐ The whole photo in view for the NEW shape (the user's call,
        // 2026-09-17) — fitted and padded on inpaint, filling the frame on
        // image-to-image ([com.abrah.nightmare.canvas.wholePhotoFraming]).
        // ⚠ Only when the picture is in memory to measure; the crop popup then
        // opens on it, below.
        val photo = canvas.pictureInto(nodeId, nodeTypes)?.let { ops.images.get(it) }
        // ⚠ "Keep my settings" keeps the size here too (GitHub #33): the closest one to the photo is for a new photo and for the
        // model's settings. ⚠ Not between a model that renders an aspect and one that renders a size: neither says what the other's was.
        val keeps = !takeRecipe && ModelCatalog.byId(node.params["model"].orEmpty())?.fixedCanvas == spec.fixedCanvas &&
            !H3ImageEdit.edits(node.copy(type = newType, params = params))
        if (photo != null && !keeps) {
            params.putAll(autoFraming(node.copy(type = newType, params = params), photo))
        } else {
            // ⚠ …and not in memory (after a restart, or a link not read yet): the limit an edit has here holds all the same, or Run refuses it.
            val most = ModelCatalog.editMaxPixels(node.copy(type = newType, params = params))
            if (most != null && size.width.toLong() * size.height > most) {
                val fit = ModelCatalog.ditFit(size.width.toFloat() / size.height, size, most)
                params["width"] = fit.width.toString()
                params["height"] = fit.height.toString()
            }
            // ⭐ The same size and rule: the frame stays. Another one: the whole photo in it, as above.
            val now = node.copy(type = newType, params = params)
            val (w, h) = com.abrah.nightmare.canvas.framingOutSize(now, nodeTypes[newType])
            if (photo != null && w > 0 && h > 0 &&
                (w to h != com.abrah.nightmare.canvas.framingOutSize(node, nodeTypes[node.type]) || padRuleOf(now) != padRuleOf(node))
            ) params.putAll(com.abrah.nightmare.canvas.wholePhotoFraming(photo.width, photo.height, w.toFloat() / h, padRuleOf(now)).asParams().toMap())
        }
        val promptId = if (takePrompt) promptFeeding(nodeId)?.id else null
        val next = Graph(
            g.nodes.map {
                when (it.id) {
                    // ⚠ A wire into a port the new type does not declare is dropped
                    // — SD 1.5 Swap's `control`, FLUX.2's `reference` — rather than
                    // left pointing at a socket the node no longer draws.
                    nodeId -> it.copy(
                        type = newType, params = params,
                        inputs = nodeTypes[newType]?.inputs?.map { p -> p.name }?.toSet()
                            ?.let { ports -> it.inputs.filterKeys { k -> k in ports } } ?: it.inputs,
                    )
                    promptId -> it.copy(
                        params = it.params +
                            mapOf("prompt" to starterFor(spec, it.params["prompt"]), "negative" to spec.starterNegative)
                    )
                    else -> it
                }
            }
        ).droppingLostPictures(g)
        canvas = canvas.copy(
            workflow = canvas.workflow.copy(graph = next, positions = canvas.workflow.positions.filterKeys { it in next.byId }),
            // ⭐ Open the crop on the new framing — only when there is a picture.
            cropRequest = if (photo != null) nodeId to ++cropSerial
            else canvas.cropRequest,
            cropRequestTab = 0,
            // ⚠ Written past [editCanvas], which is what gives Pose's settings back on every other edit.
        ).poseLeft(canvas)
        changedByHand(g)
        // ⚠⚠ At once, not at the next 2 s tick. The top bar names what the
        // graph will load, and a readout that lags a deliberate change by two
        // seconds is read as not having taken it.
        refreshLoad()
        say(
            if (newType == node.type) "${node.id}: ${spec.label}"
            else "${node.id}: ${spec.label} (${spec.family.label})",
        )
        // ⚠ Named, never silent: it replaced a sentence somebody wrote.
        promptId?.let { say("  ${spec.label}'s prompt written to $it") }
        // ⭐ Audit V1-1: a flow that now names ONE other checkpoint takes the selection with it, as the next cold start
        // would ([adoptGraphModel]), and its draft moves to that model's key. The key kept the old model, so leaving
        // the flow dropped every edit ([keepDraft] refused the canvas) and it reopened as the starter flow.
        // ⚠ Not under a render: adopting clears the run log. ⚠ A flow naming two checkpoints is still unsolved.
        if (!busy) { adoptGraphModel(canvas.workflow); rekeyDraft() }
        saveWorkflow()
    }

    /** ⭐ A built-in flow's draft is filed under the selected checkpoint (`recipe:<id>:<model>`): follow a new selection. */
    private fun rekeyDraft() {
        val key = draftKey ?: return
        val id = draftRecipeId(key) ?: return
        if (':' !in key.removePrefix("recipe:")) return
        draftKey = "recipe:$id:${SelectedModel.id}"
    }

    /**
     * ⭐⭐ What the open graph will cost in backend relaunches — the run bar says
     * it BEFORE the button is pressed.
     *
     * ⚠ Off the SCHEDULED order, never the graph: the whole point of
     * [scheduleByKey] is that the count depends on the order it chooses
     * (`docs/ARCHITECTURE.md` §4).
     */
    val plannedLoads: Int
        get() = runCatching {
            val g = canvas.workflow.graph
            val types = typesFor(g)
            val order = (topoSort(g) as? Order.Ok)?.nodes ?: return@runCatching 0
            keyTransitions(
                scheduleByKey(order, { types.getValue(it.type).contextKey(it) }, BackendProcess.launchedKey),
            ) { types.getValue(it.type).contextKey(it) }
        }.getOrDefault(0)


    /**
     * ⭐ The recipe the open canvas came from, for the save dialog to name it.
     *
     * ⚠ Cleared when a SAVED flow is opened: that graph has a name of its own,
     * and suggesting "t2i_02" for a flow called "harbour at dusk" would be
     * offering to fork it under a name that says nothing.
     */
    var openedRecipeId: String?
        get() = desk.recipeId
        private set(v) { desk.recipeId = v }

    /**
     * ⭐⭐⭐ Open a recommended flow — **through [guardedOpen], like every
     * other way of replacing the canvas.**
     *
     * ⚠⚠⚠ It did not, and that was the whole bug: tapping a recipe in the
     * Flows tab called [openWorkflow] directly and threw away unsaved work with
     * nothing said, while the SAVED flow one row below it and the open-flow
     * button in Results both asked first. Reported from the phone, 2026-09-15:
     * *"in Flows tab when i click flow it needs same confirm popup as open flow
     * icon from results tab"*.
     *
     * ⚠⚠ The N−1-of-N rule (`docs/ARCHITECTURE.md` §5.6): three routes
     * replace the canvas, two honoured the guard, and the one that did not is a
     * row the user taps more often than either of the others.
     */
    fun openRecipe(r: com.abrah.nightmare.canvas.Recipe) =
        guardedOpen(r.label) { openRecipeNow(r) }

    /**
     * ⚠⚠ The unguarded half, for the ONE caller that has already asked:
     * [confirmUse] warns about unsaved work inside its own dialog before
     * offering the flows, so routing it back through [guardedOpen] would ask
     * the same question twice in a row.
     */
    /**
     * ⭐⭐ The flows this canvas can SWAP to (the user's ask, 2026-10-11): the Recommended recipes its
     * one sampler's model runs, as Use offers them ([askUse]). Null unless the flow has exactly
     * ONE image sampler: with two, "the model" and "carry the settings over" have no single answer.
     */
    fun swapFlows(): List<com.abrah.nightmare.canvas.SwapFlow>? {
        val samplers = canvas.workflow.graph.nodes.filter { it.type in SAMPLER_TYPES }
        videoPairNode()?.let { return videoSwapFlows(it) }
        val sampler = samplers.singleOrNull()?.takeIf { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES } ?: return null
        val spec = ModelCatalog.byId(sampler.params["model"].orEmpty()) ?: return null
        val old = canvas.workflow.graph
        return com.abrah.nightmare.canvas.RECIPES.filter { it.usesCheckpoint && it.opensWith(spec, DeviceProbe.caps()) }.map { r ->
            val built = runCatching { r.build().withoutEmptyControl() }.getOrNull()
            com.abrah.nightmare.canvas.SwapFlow(
                r,
                takesPicture = built?.graph?.nodes?.any { it.type == "core.image" } ?: true,
                current = r.id == openedRecipeId,
            ) {
                // ⭐ The swap itself, tried on a copy: what it leaves behind differs from flow to flow.
                built?.let { com.abrah.nightmare.canvas.swapDrops(old, CanvasState(it).carryingFlow(old, nodeTypes).workflow.graph) }.orEmpty()
            }
        }
    }

    /**
     * ⭐⭐ Swap to [recipe] keeping what both flows share (the user's pick, 2026-10-11): the prompt
     * and negative, the sampler's seed and variation, steps, CFG, shift, sampler, size, LoRAs, Hires fix / Enlarge and Fix faces / hands,
     * and the picture when the new flow takes one. Only a knob the NEW sampler declares is
     * written, so a key the new type does not have is dropped, never smuggled in.
     * ⚠ The picture lands quietly ([quietFrames]): no crop window over a swap.
     * ⚠ The mask does not travel: it was painted for the old flow's framing.
     */
    fun swapFlow(recipe: com.abrah.nightmare.canvas.Recipe) {
        // ⚠ The same refusal as [guardedOpen]: swapping under a render let the finished
        // run write its pictures onto the NEW graph's node ids.
        if (refuseWhileRendering(recipe.label)) return
        videoPairNode()?.let { return swapVideoFlow(recipe, it) }
        val old = canvas.workflow.graph
        val oldSampler = old.nodes.singleOrNull { it.type in SAMPLER_TYPES } ?: return
        val spec = ModelCatalog.byId(oldSampler.params["model"].orEmpty()) ?: return
        val oldPrompt = old.nodes.firstOrNull { it.type == PromptNode.name }
        // ⚠ Before the open, which forgets it.
        val random = oldPrompt != null && asItOpened()
        selectModel(spec)
        openRecipeNow(recipe, draft = false)
        // ⭐ The random prompt of an untouched flow is nobody's words: the new flow keeps its own. Carried, it made that flow an edited one, and leaving
        // it wrote over the draft the person had there.
        val own = canvas.workflow.graph.nodes.firstOrNull { it.type == PromptNode.name }?.params?.get("prompt").orEmpty()
        val next = canvas.carryingFlow(if (random) old.withParam(oldPrompt!!.id, "prompt", own) else old, nodeTypes)
        val g = next.workflow.graph
        val image = g.nodes.singleOrNull { it.type in SAMPLER_TYPES }?.inputs?.get("image")?.node?.let { g.byId[it] }
        if (image?.type == "core.image" && !image.params["uri"].isNullOrBlank()) blankImages += image.id
        editCanvas { next }
        say("swapped to ${recipe.labelRes?.let { text(it) } ?: recipe.label}, settings carried over")
    }

    /**
     * ⭐⭐ The video node of a Text to video or Image to video flow ([com.abrah.nightmare.canvas.wanVideoWorkflow]'s
     * shape: a prompt, maybe a picture, one video node, an output), or null. The user, 2026-10-30: H3 from a photo "should
     * be treated as a flow we can swap similar to how t2i goes to i2i", not a picture to wire.
     */
    private fun videoPairNode(): Node? {
        val g = canvas.workflow.graph
        val video = g.nodes.singleOrNull { it.type in SAMPLER_TYPES }?.takeIf { it.type in com.abrah.nightmare.VIDEO_MODEL_TYPES }
            ?: return null
        return video.takeIf { g.nodes.all { it === video || it.type in setOf("core.prompt", "core.image", "core.output") } }
    }

    /**
     * ⭐ The video pair as [swapFlows] offers it: Text to video and Image to video, the node's model kept. Wan 2.2 14B
     * animates a picture only and NSFW Wan 1.3B takes none, so for them the pair is one flow: no Swap, no Remove input.
     */
    private fun videoSwapFlows(video: Node): List<com.abrah.nightmare.canvas.SwapFlow> {
        val pictured = video.inputs["image"] != null
        val old = canvas.workflow.graph
        val photo = video.inputs["image"]?.node?.let { old.byId[it] }?.params?.get("uri").orEmpty()
        return com.abrah.nightmare.canvas.recipesWithId(com.abrah.nightmare.canvas.T2V, com.abrah.nightmare.canvas.I2V)
            .filter { r ->
                when (video.type) {
                    com.abrah.nightmare.npu.WanA14Node.name -> r.id == com.abrah.nightmare.canvas.I2V
                    com.abrah.nightmare.npu.WanNsfw13Node.name -> r.id == com.abrah.nightmare.canvas.T2V
                    else -> true
                }
            }
            .map { r ->
                val i2v = r.id == com.abrah.nightmare.canvas.I2V
                com.abrah.nightmare.canvas.SwapFlow(r, takesPicture = i2v, current = i2v == pictured) { com.abrah.nightmare.canvas.swapDrops(old, swappedVideo(r, photo, old)) }
            }
    }

    /** ⚠ [swapVideoFlow] carries the picture into the flow that takes one, no other input, and what is armed for a batch. */
    private fun swappedVideo(r: com.abrah.nightmare.canvas.Recipe, photo: String, old: Graph): Graph {
        var g = r.build().graph
        val video = g.nodes.singleOrNull { it.type in com.abrah.nightmare.VIDEO_MODEL_TYPES } ?: return g
        old.nodes.singleOrNull { it.type in com.abrah.nightmare.VIDEO_MODEL_TYPES }?.let { from ->
            // ⚠ The model stays the old one's, so its node's type decides what can be armed.
            val to = video.copy(type = from.type)
            g = Graph(g.nodes.map { if (it.id == to.id) to.copy(params = to.params + com.abrah.nightmare.canvas.sweepsFor(from, to, nodeTypes)) else it })
        }
        val oldPrompt = old.nodes.firstOrNull { it.type == "core.prompt" }
        g.nodes.firstOrNull { it.type == "core.prompt" }?.let { p -> if (oldPrompt != null) g = g.withParams(p.id, com.abrah.nightmare.canvas.sweepsFor(oldPrompt, p, nodeTypes)) }
        val image = video.inputs["image"]?.node ?: return g
        return g.withParam(image, "uri", photo)
    }

    /**
     * ⭐ [swapFlow] for the video pair: the new flow's node becomes the old one's model ([setVideoModel], which also
     * swaps in that model's opening prompt for a picture or none), then the node's own settings, the person's prompt
     * (an opening prompt is left to the swap) and the picture come along, as on the image flows.
     */
    private fun swapVideoFlow(recipe: com.abrah.nightmare.canvas.Recipe, oldVideo: Node) {
        val old = canvas.workflow.graph
        val oldPrompt = old.nodes.firstOrNull { it.type == "core.prompt" }
        val oldImage = oldVideo.inputs["image"]?.node?.let { old.byId[it] }?.takeIf { it.type == "core.image" }
        openRecipeNow(recipe, draft = false)
        val built = canvas.workflow.graph.nodes.singleOrNull { it.type in com.abrah.nightmare.VIDEO_MODEL_TYPES } ?: return
        setVideoModel(built.id, oldVideo.type)
        val g = canvas.workflow.graph
        val video = g.byId[built.id] ?: return
        val image = video.inputs["image"]?.node?.let { g.byId[it] }?.takeIf { it.type == "core.image" }
        val uri = oldImage?.params?.get("uri").orEmpty()
        val carryPicture = image != null && uri.isNotBlank()
        val declared = nodeTypes[video.type]?.widgets?.map { it.name }?.toSet().orEmpty()
        val framing = setOf("x", "y", "w", "h")
        var next = canvas.setParams(
            video.id,
            oldVideo.params.filterKeys { (it in declared && it !in framing) || (carryPicture && it in framing) } +
                com.abrah.nightmare.canvas.sweepsFor(oldVideo, video, nodeTypes),
        )
        val prompt = g.nodes.firstOrNull { it.type == "core.prompt" }
        if (prompt != null && oldPrompt != null &&
            !com.abrah.nightmare.npu.VideoPrompts.isDefault(oldPrompt.params["prompt"].orEmpty())
        ) {
            next = next.setParams(prompt.id, oldPrompt.params.filterKeys { it == "prompt" || it == "negative" })
        }
        // ⚠ …and the prompts typed for a batch, whatever the box itself holds.
        if (prompt != null && oldPrompt != null) next = next.setParams(prompt.id, com.abrah.nightmare.canvas.sweepsFor(oldPrompt, prompt, nodeTypes))
        if (carryPicture) {
            blankImages += image!!.id
            next = next.setParams(
                image.id,
                mapOf("uri" to uri, LoadImageNode.DRAWING to oldImage?.params?.get(LoadImageNode.DRAWING).orEmpty()),
            )
        }
        editCanvas { next }
        say("swapped to ${recipe.labelRes?.let { text(it) } ?: recipe.label}, settings carried over")
    }

    /** @param draft false for [swapFlow], which carries the old flow's settings onto a FRESH build. */
    private fun openRecipeNow(r: com.abrah.nightmare.canvas.Recipe, draft: Boolean = true) {
        val fresh = r.build()
        // ⚠ RMBG 3.0 by its own name, not the selection: opening its flow selects it ([adoptGraphModel]), so the key moved with every visit.
        // ⚠ …and any flow by the model it NAMES, which opening it selects: Image edit opened with an SD model in use was kept under that
        // one and looked for under FLUX.2's, so its edits were gone without a word.
        val key = "recipe:" + r.id + when {
            cutsWithRmbg(fresh.graph) -> ":" + ModelCatalog.RMBG3
            r.usesCheckpoint -> ":" + (runCatching { contextKeyModels(fresh.graph, typesFor(fresh.graph)).singleOrNull() }.getOrNull() ?: SelectedModel.id)
            else -> ""
        }
        val random = opensRandom(fresh.graph)
        val kept = (if (draft && keepsDraft(key, Prefs.keepFlowEdits)) loadDraft(key) else null)?.let { d ->
            // ⚠ Saved #8046: a draft of another flow kept under this key is dropped, and the flow opens fresh.
            if (draftFits(fresh.graph, d.workflow.graph)) d
            else { android.util.Log.w("Harness", "draft: $key held another flow; dropped"); dropDraft(key); null }
        }?.let { d ->
            // ⭐ A draft nobody changed or ran (left after a start of the app): it opens fresh, with another random prompt.
            if (random != null && PromptPacks.untouched(getApplication(), key, fresh, random, d.workflow)) { dropDraft(key); null } else d
        }
        // ⭐⭐ An untouched MOSS-Image flow opens with another random prompt each time (Abraham, 2026-12-30). ⚠ Here alone: the Chat, the
        // API and a saved flow open past this, and [swapFlow] brings its own prompt.
        val rolled = if (random != null && draft && kept == null) randomPrompt() else null
        val start = if (random == null || rolled == null) fresh else fresh.copy(graph = fresh.graph.withParam(random, "prompt", rolled))
        openWorkflow(kept?.workflow?.let { it.copy(graph = it.graph.withTodaysAnimeNegative()) } ?: start, kept?.view)
        // ⚠ After [openWorkflow], which forgets the starter flow the canvas was.
        openedRecipeId = r.id
        if (kept != null) PromptPacks.takeStart(getApplication(), key) else if (random != null && draft) PromptPacks.opened(getApplication(), random, rolled)
        // ⚠ The baseline stays the FRESH build, so a restored draft still reads as edited and is kept again on leaving.
        if (kept != null) { savedBaseline = fresh; sayNotes(kept) }
        draftKey = key
    }

    /**
     * ⭐⭐ The name the save dialog starts with — `t2i_01`, `inpaint_02`.
     *
     * ⚠⚠ The INDEX skips what is already saved, so pressing save twice does not
     * offer the same name twice and quietly replace the first. ⚠ It is a
     * SUGGESTION in an editable box, never a silent filename: a flow worth
     * keeping usually deserves a real name, and this is the floor for the times
     * it does not.
     */
    fun suggestedFlowName(base: String = openedRecipeId ?: "flow"): String {
        val taken = savedWorkflows.map { it.name.lowercase() }.toSet()
        var i = 1
        // ⚠ …and what is on disk: the list is read later than a flow is written.
        while ("%s_%02d".format(base, i).let { it.lowercase() in taken || store.taken(it) != null }) i++
        return "%s_%02d".format(base, i)
    }

    /** ⭐ Star or un-star one kept result, from the Results tab. */
    fun toggleResultFavourite(r: com.abrah.nightmare.canvas.Result) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { results.setFavourite(r.id, !r.favourite) }
            withContext(kotlinx.coroutines.Dispatchers.Main) { refreshResults() }
        }
    }

    /** ⚠ Whether the picture behind [imageId] is flagged — the star's tint. */
    fun isFavourite(imageId: String?): Boolean =
        imageId != null && kept.any { it.imageId == imageId && it.favourite }

    /**
     * ⭐⭐ The flow each recent picture was rendered from, by image id ([runCanvas], GitHub #119), so a keep after the
     * canvas moved on still files the prompt, seed and LoRAs that made it. ⚠ Bounded: the image store forgets old
     * pictures too, and a keep of one it forgot is refused before this is read.
     */
    private val ranFlows = object : LinkedHashMap<String, com.abrah.nightmare.canvas.Workflow>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, com.abrah.nightmare.canvas.Workflow>?) = size > 64
    }

    /** ⭐ Audit CK-B1: beside [ranFlows], the fixed prompts that picture rendered with; they may be edited before a later keep. */
    private val ranFixed = object : LinkedHashMap<String, Map<String, String>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, String>>?) = size > 64
    }

    /** ⭐ Beside [ranFlows]: what was done to that picture after it was drawn ([PostDone]). */
    private val postDone = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 64
    }

    /** ⭐ [PostDone] of [imageId], as this session or its item in Results knows it; null when neither does. */
    private fun postOf(imageId: String?): String? = imageId?.let { id -> postDone[id] ?: kept.firstOrNull { it.imageId == id }?.ranOn?.get(PostDone.KEY) }

    /** ⭐ [ranOn] of the picture [imageId]: with its own [PostDone], never another picture's. */
    private fun withPost(ranOn: Map<String, String>, imageId: String?): Map<String, String> =
        ranOn + fixMarks[imageId].orEmpty() + listOfNotNull(postOf(imageId)?.let { PostDone.KEY to it })

    /** ⭐ The fixes that redrew nothing, of the sampler that just ran, by node ([RunFacts.fix]). */
    private val fixesLeft get() = desk.fixesLeft

    /** ⭐ …and by picture, as [Detailer.leftMark] of every sampler behind it: a sampler that came from the cache is another Run's. */
    private val fixMarks = object : LinkedHashMap<String, Map<String, String>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, String>>?) = size > 128
    }

    private fun upscalerBehind(p: Map<String, String>): String =
        p[MediaOutputNode.UPSCALER_MODEL] ?: p[MediaOutputNode.UPSCALER].orEmpty().let { UpscalerChoice.resolve(getApplication(), it)?.id ?: it }

    /**
     * ⭐ Node [id] of a run of [g] has [v]: what an Output did to its picture is read from the two sizes. [widths]: this run's pictures so far.
     * ⚠ A source whose size is not known (another port than its first) is left unsaid, and Info asks the flow.
     */
    internal fun notePost(g: Graph, widths: MutableMap<String, Pair<String, Int>>, id: String, v: Value) {
        val img = v as? Value.Image ?: return
        widths[id] = img.id to img.w
        val node = g.byId[id] ?: return
        if (isSampler(node.type)) fixesLeft.remove(id)?.let { left ->
            fixMarks[img.id] = if (left.isEmpty()) emptyMap() else mapOf(com.abrah.nightmare.detail.Detailer.leftMark(id) to left)
        }
        else fixMarks[img.id] = node.inputs.values.mapNotNull { widths[it.node]?.first }.flatMap { fixMarks[it].orEmpty().entries }.associate { it.key to it.value }
        if (node.type != MediaOutputNode.name) {
            // ⚠ A photo may be a picture of ours that was enlarged before: nothing is said of it.
            if (node.type != LoadImageNode.name && img.id !in postDone) postDone[img.id] = PostDone.NONE
            return
        }
        val src = node.inputs["media"] ?: return
        if (src.port != null && src.port != nodeTypes[g.byId[src.node]?.type]?.outputs?.firstOrNull()?.name) return
        val (from, wide) = widths[src.node] ?: return
        // ⚠ Not a pixel changed: no step was done, and the picture's own record stays, or each Run would add to it.
        if (img.id == from) { if (postOf(img.id) == null) postDone[img.id] = PostDone.NONE; return }
        val p = MediaOutputNode.effectiveParams(node)
        val steps = PostDone.byOutput(p, upscalerBehind(p), wide, img.w)
        // ⚠ "Nothing" is said too: an enlargement that was refused, or Info would ask the flow and list it.
        postDone[img.id] = PostDone.written(PostDone.after(PostDone.read(postOf(from)).orEmpty(), steps))
    }

    /** ⚠ A picture this session did not render: its item in Results knows, and with none nothing is said. Today's setting is not its own. */
    private fun fixedFor(imageId: String?, graph: Graph): Map<String, String> =
        if (imageId == null) PromptPrefix.of(getApplication(), graph)
        else ranFixed[imageId] ?: kept.firstOrNull { it.imageId == imageId }?.fixedPrompts.orEmpty()

    /**
     * ⭐ GitHub #119, for every reader: the flow that MADE [imageId] ([ranFlows]), or the canvas when this session did not
     * render it. ⚠ Only while that flow still has [nodeId], the node showing the picture: one it does not know is
     * described from the canvas, where it is. A node renamed since is still known ([followRename]).
     */
    private fun flowBehind(imageId: String?, nodeId: String?): com.abrah.nightmare.canvas.Workflow =
        imageId?.let { ranFlows[it] }?.takeIf { nodeId == null || nodeId in it.graph.byId } ?: canvas.workflow

    /** ⭐ [SameRun.beside] of [g] now. ⚠ A Run takes it as it STARTS: a file or setting changed while it drew is the next one's. */
    private fun besideNow(g: Graph): List<Any?> = SameRun.beside(getApplication(), g, RenderSettings.version, ops.nodeCacheDrops)

    /** ⭐ Every picture [r] made, poster or output, filed against [ran] for a later keep ([ranFlows]). */
    private fun rememberRanFlow(r: GraphRun, ran: com.abrah.nightmare.canvas.Workflow, fixed: Map<String, String>, beside: List<Any?>) {
        val flow = ran.namingModels()
        for (v in r.outputs.values) v.previewImage()?.id?.let { ranFlows[it] = flow; ranFixed[it] = fixed; openedTook.remove(it) }
        val whole = SameRun.drawn(r, flow.graph, typesFor(flow.graph), nodeRanOn) { canvasStatus[it]?.detail }
        for ((id, v) in r.outputs) if (flow.graph.byId[id]?.type == MediaOutputNode.name) v.previewImage()?.id?.let {
            if (whole == null) drawn.remove(it)
            else drawn[it] = SameRun.Drawn(whole, beside, v.fileBehind())
        }
    }

    /** ⭐ Beside [ranFlows], for the Run button only: the pictures of whole Runs of this session, and looks on them ([SameRun]). */
    private val drawn = object : LinkedHashMap<String, SameRun.Drawn>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SameRun.Drawn>?) = size > 64
    }

    /** ⭐ [SameRun]: every Output still shows what this very flow drew. ⚠ Reads memory and file dates only: no engine, no model. */
    internal fun wouldStaySame(): Boolean {
        val now = canvas.workflow.graph
        val types = typesFor(now)
        if (!SameRun.hasLockedSeed(now) || BatchParams.armedCount(now) > 0 || ops.rollsSeeds(now)) return false
        val g = canvas.workflow.copy(graph = MediaOutputNode.nameUpscaler(BatchParams.released(now))).namingModels().graph
        val outs = g.nodes.filter { it.type == MediaOutputNode.name }
        if (outs.isEmpty()) return false
        val by = outs.map { o -> canvas.previews[o.id]?.first?.let { drawn[it] } ?: return false }
        val saves = MediaOutputNode.autosaves(g)
        // ⚠ The files last: only a flow that is the same so far looks at them.
        return outs.zip(by).all { (o, by) ->
            val shown = canvas.previews.getValue(o.id).first
            SameRun.same(by.graph, g, types) &&
                (if (by.file == null) shown in ops.images else canvas.videos[o.id] == by.file && java.io.File(by.file).isFile) &&
                (!saves || stillKept(o.id, shown))
        } && besideNow(g).let { now -> by.all { it.beside == now } }
    }

    /** ⚠ Deleted from Results, a picture with Autosave on is one the person may want back: then Run runs. */
    private fun stillKept(nodeId: String, shown: String): Boolean {
        val ids = postLooks.of(nodeId)?.items?.map { it.imageId }.orEmpty() + shown
        return ids.any { id -> id in keeping || kept.any { it.imageId == id } }
    }

    /** ⭐ The flow whose locked seeds blink, as long as the toast of [runPressed] stands. */
    private var seedBlinks by mutableStateOf<Graph?>(null)
    private var seedBlinkJob: kotlinx.coroutines.Job? = null

    /** ⚠ Over at once with any change to the flow, a seed unlocked above all. */
    val seedBlinking: Boolean get() = seedBlinks?.let { it == canvas.workflow.graph } == true

    /**
     * ⭐ The Run button. With the seed locked and nothing else changed the result stays: it says so, the closed locks blink, and nothing
     * starts (Abraham, 2026-12-30). ⚠ Only a person's tap: the Chat's own runs, the API and "Run" in a download's window go to
     * [runCanvasOrBatch] itself.
     */
    fun runPressed() {
        if (working || busy || !wouldStaySame()) { runCanvasOrBatch(); return }
        toast(text(R.string.run_seed_locked_same))
        seedBlinks = canvas.workflow.graph
        seedBlinkJob?.cancel()
        seedBlinkJob = viewModelScope.launch {
            kotlinx.coroutines.delay(TOAST_SHORT_MS)
            seedBlinks = null
        }
    }

    /** ⭐ A flow just run, with the model behind each upscaler button as it is NOW: the button may stand for another one later. */
    private fun com.abrah.nightmare.canvas.Workflow.namingModels() =
        copy(graph = MediaOutputNode.stampUpscalerModel(graph) { UpscalerChoice.resolve(getApplication(), it)?.id })

    /**
     * ⭐ [flowBehind], its Output [nodeId] naming the upscaler that made [imageId]. A picture from before the app was restarted asks its
     * item in Results; with none, only the button is named, never the model behind it today. No picture: what the next Run takes.
     */
    private fun graphBehind(imageId: String?, nodeId: String): Graph {
        val flow = flowBehind(imageId, nodeId)
        if (imageId == null) return flow.namingModels().graph
        val node = flow.graph.byId[nodeId]
        if (node == null || !MediaOutputNode.autoUpscales(node) || ranFlows[imageId]?.graph === flow.graph) return flow.graph
        val model = kept.firstOrNull { it.imageId == imageId }?.let { results.flow(it.id) }?.workflow?.graph?.byId?.get(nodeId)
            ?.params?.get(MediaOutputNode.UPSCALER_MODEL)
        val named = node.copy(params = node.params - MediaOutputNode.UPSCALER_MODEL + listOfNotNull(model?.let { MediaOutputNode.UPSCALER_MODEL to it }))
        return Graph(flow.graph.nodes.map { if (it.id == nodeId) named else it })
    }

    /** ⚠ Image ids whose keep is still being written. See [keepResult]. */
    private val keeping = mutableSetOf<String>()

    /** ⭐ How many keeps of a sweep failed, by its id: what its end says when the list itself cannot be read ([settleBatch]). Main alone. */
    private val unkept = mutableMapOf<String, Int>()

    fun keepResult(
        imageId: String,
        flow: com.abrah.nightmare.canvas.Workflow? = null,
        batchId: String? = null,
        batchLabel: String = "",
        favourite: Boolean = false,
        auto: Boolean = false,
        /**
         * ⭐ The node whose picture this is — autosave passes its output node.
         * Null means "whichever node on the canvas shows [imageId]".
         */
        from: String? = null,
        /** ⭐ The clip to keep with [imageId], when it is not the one its node shows (a chain's part). */
        video: java.io.File? = null,
        /** ⚠ False when its Run was cancelled: the last total is another run's ([keepLanded]). */
        whole: Boolean = true,
        /** ⭐ What it cost, for a picture made outside a canvas Run (an upscale or UltraFix from Results); null = the Run's. */
        times: Map<String, Long>? = null,
        /** ⭐ The item in Results it was made from: its seed, model and prompts are this one's too. */
        original: com.abrah.nightmare.canvas.Result? = null,
        /** ⭐ What was done to it, [original]'s own steps first ([PostDone]). */
        post: List<PostDone.Step>? = null,
    ): kotlinx.coroutines.Deferred<String?> {
        if (post != null) postDone[imageId] = PostDone.written(post)
        val bmp = ops.images.get(imageId)
        // ⚠ A keep that fails SAYS so where a person looks (audit V3-3): both failures only reached the harness log,
        // so a full disk lost every picture of a run with nothing on screen.
        if (bmp == null) {
            say("that picture is no longer in memory", bad = true)
            failed("save", text(R.string.save_failed, "that picture is no longer in memory"))
            batchId?.let { unkept[it] = (unkept[it] ?: 0) + 1 }
            return kotlinx.coroutines.CompletableDeferred("that picture is no longer in memory")
        }
        // ⚠ Synchronous, on Main: [kept] only learns of a keep after the IO write, so a
        // double tap (or autosave plus a tap) stored the same picture twice.
        if (!keeping.add(imageId)) return kotlinx.coroutines.CompletableDeferred(null as String?)
        // ⚠ Whatever goes wrong, the id goes: a batch waits for it, at its end past a Cancel too ([countKept]).
        val item = try { toKeep(bmp, imageId, flow, batchId, batchLabel, favourite, auto, from, video, whole, times, original) }
        catch (t: Throwable) { keeping.remove(imageId); throw t }
        return viewModelScope.async(kotlinx.coroutines.Dispatchers.IO) {
            val r = runCatching { item.write() }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                try {
                    r.fold(
                        onSuccess = {
                            worked("save")
                            say(if (favourite) "favourited, with the flow that made it"
                                else "kept it, with the flow that made it")
                            // ⭐ A look tried on this picture rewrites this item ([LookKeeper]).
                            if (auto && from != null) lookKeeper.bind(from, it.id, item.originalId ?: imageId)
                        },
                        onFailure = {
                            say("could not keep it. ${it.message}", bad = true)
                            failed("save", text(R.string.save_failed, it.message ?: it.javaClass.simpleName), it)
                            batchId?.let { b -> unkept[b] = (unkept[b] ?: 0) + 1 }
                        },
                    )
                    refreshResultsNow()
                } finally { keeping.remove(imageId) }
            }
            r.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
        }
    }

    /**
     * ⭐ [keepResult]'s write waited for: null once the picture is in Results, else why it is not, which its toast has said. ⚠ A
     * Cancel does not cut it: the picture is made, and the count says it was kept.
     */
    private suspend fun kotlinx.coroutines.Deferred<String?>.written(): String? = withContext(kotlinx.coroutines.NonCancellable) { await() }

    /** ⭐ Everything a kept picture is filed with, read NOW (on Main); [write] may run later, off it. */
    private inner class ToKeep(
        val bmp: Bitmap, val imageId: String, val workflow: com.abrah.nightmare.canvas.Workflow, val types: Map<String, NodeType>,
        val seed: String?, val model: String, val prompt: String?, val batchId: String?, val batchLabel: String,
        val clip: java.io.File?, val favourite: Boolean, val auto: Boolean, val times: Map<String, Long>, val ranOn: Map<String, String>,
        /** ⭐ The picture this look was made from, when it is not it: what the item is filed under for [LookKeeper]. */
        val originalId: String?, val withLog: Boolean, val fixedPrompts: Map<String, String>, val lookBase: Pair<String, Map<String, Long>>?,
    ) {
        fun write(): com.abrah.nightmare.canvas.Result {
            val r = results.keep(
                bmp, imageId, workflow, types, seed, model, prompt,
                batchId, batchLabel, video = clip, favourite = favourite, auto = auto, times = times, ranOn = ranOn,
                fixedPrompts = fixedPrompts, lookBase = lookBase,
            )
            // ⭐ The run's report beside an autosaved result ([ResultsStore.keepLog]): only the run that made it, so only
            // while it is the latest and kept at the run's end (a star tapped later may find another run's log).
            if (withLog) runCatching { results.keepLog(r.id, errorReport(null)) }
                .onFailure { android.util.Log.w("Harness", "could not keep the run log: ${it.message}") }
            return r
        }
    }

    private fun toKeep(
        bmp: Bitmap, imageId: String, flow: com.abrah.nightmare.canvas.Workflow?, batchId: String?, batchLabel: String,
        favourite: Boolean, auto: Boolean, from: String?, video: java.io.File?, whole: Boolean = true,
        given: Map<String, Long>? = null, source: com.abrah.nightmare.canvas.Result? = null,
    ): ToKeep {
        // ⭐ GitHub #119: a picture kept by hand after the canvas was edited keeps the flow that MADE it ([ranFlows]).
        // ⭐ GitHub #189: the upscaler MODEL each auto upscale ran as, so Info names it, not its button. ⚠ A flow from [ranFlows] says it already.
        val ranWith = if (flow == null) ranFlows[imageId] else null
        val kept = (flow ?: ranWith ?: canvas.workflow).let { w ->
            // ⭐ One picture of a sweep is kept with its own values and nothing armed.
            val own = if (batchId != null) BatchParams.released(w.graph) else w.graph
            val named = if (ranWith != null) own else MediaOutputNode.stampUpscalerModel(own) { UpscalerChoice.resolve(getApplication(), it)?.id }
            w.copy(graph = postLooks.stamped(named, imageId))
        }
        val graph = kept.graph
        // ⭐⭐ The sampler UPSTREAM OF THIS PICTURE, through [samplerFor] — the
        // same nearest-first walk the canvas viewer's seed uses, so the two
        // cannot disagree about which render a picture came from.
        //
        // ⚠⚠ It was "the LAST sampler in graph order" for the whole graph, which
        // is right only while a graph has one branch. A flow with two outputs fed
        // by two samplers filed BOTH pictures under the second sampler's seed
        // and the globally selected model (reported with the two-output save
        // race, 2026-09-19). ⚠ That rule survives as the fallback for a flow
        // this canvas is not showing (an upscale's own little graph).
        val origin = from ?: canvas.previews.entries
            .firstOrNull { it.value.first == imageId && it.key in graph.byId }?.key
        // ⚠ Any sampler -- see [com.abrah.nightmare.SAMPLER_TYPES]. A kept clip
        // filed no seed at all while `sd.sample` was the only type matched here.
        val sampler = origin?.let { com.abrah.nightmare.canvas.samplerFor(graph, it) }?.let { graph.byId[it] }
            ?: ((topoSort(graph) as? Order.Ok)?.nodes ?: graph.nodes)
                .lastOrNull { com.abrah.nightmare.isSampler(it.type) }
        val seed = sampler?.id?.let { seedOf(graph, it, origin, imageId) }
        // ⚠ The sampler's OWN checkpoint — a model is a per-node choice
        // (`docs/ARCHITECTURE.md` §5.7), so the selected one names only one branch.
        val modelLabel = sampler?.takeIf { it.type == com.abrah.nightmare.three.ObjectNode.name }?.let { modelOf(it, nodeTypes) }
            ?: (ModelCatalog.byId(sampler?.params?.get("model").orEmpty()) ?: SelectedModel.spec).label
        // ⚠ The video sampler carries its prompt itself; every picture recipe
        // puts it on a `core.prompt`. Neither graph has both. ⚠⚠ The prompt WIRED into this
        // sampler first: the load renames `sd.clip_encode` to `core.prompt`
        // ([migrateType]), so matching only the old name kept every result with NO prompt
        // (Results' header, UltraFix's prompt and the saved file's name all lost it).
        val prompt = sampler?.inputs?.get("prompt")?.node?.let { graph.byId[it] }
            ?.takeIf { it.type == "core.prompt" }?.params?.get("prompt")
            ?: graph.nodes.firstOrNull { it.type == "core.prompt" }?.params?.get("prompt")
            ?: graph.nodes.firstOrNull { it.type == "sd.clip_encode" }?.params?.get("prompt")
            ?: graph.nodes.firstOrNull { it.type == "nd.clip_encode" }?.params?.get("prompt")
        // ⭐⭐ The CLIP behind this poster, when there is one — through
        // [clipForImage], which is the SAME lookup Save and Share use.
        //
        // ⚠⚠⚠ Two bugs lived in the hand-rolled copy this replaces, and both
        // are the rules in `docs/ARCHITECTURE.md` §5.6.
        //
        // **One: `if (flow == null) … else null`.** The reasoning was "a `flow`
        // passed in is a graph, and a graph has no rendered output to keep" —
        // true of a SAVED flow, and false of the two callers that actually pass
        // one: **autosave** hands over `canvas.workflow`, and a **batch** hands
        // over the live graph with one param overridden. Both are the live
        // canvas. So every auto-kept and every swept video result filed with
        // `videoPath = null` and Results showed a still, while the node viewer
        // — which reads `canvas.videos` directly — kept playing. Reported from
        // the phone, 2026-09-15: *"results tab regressed on the video output,
        // it just shows static img. node viewer is fine"*.
        //
        // **Two: `firstOrNull`.** Several nodes share one poster id
        // (`Value.Video.previewImage()`), so this picked whichever node the map
        // happened to hold first — usually the sampler, which [clipNodes]
        // correctly rejects as not owning the clip. That is the identical bug
        // [clipForImage] was written to fix on 2026-09-13, reintroduced by
        // copying the lookup instead of calling it. ⚠⚠ Two surfaces that must
        // agree call the SAME function.
        val clip = video?.takeIf { it.isFile } ?: clipForImage(imageId)
        // ⭐ The run's times go with it (Telegram #6293: the Results info showed none), but only while
        // this picture is still its node's latest output, or the times would be another run's.
        val current = origin != null && (auto || canvas.previews[origin]?.first == imageId || canvas.rendered[origin] == imageId)
        // ⭐ A look enlarged after the Run ([upscaleLook]): its Output's time is that upscale's, not the Run's pass-through.
        // ⚠ Not known (read from the cache): no time for it, or Info said "Time · upscale: 12ms".
        // ⭐ The whole flow is the Run's plus that upscale, derived from the Run's own total each time ([shownTimes]):
        // [replaceLook] writes it over the item's, so a second look never adds to the first's.
        val look = upscaledLook(origin, imageId)
        val originalId = if (batchId != null && !auto) null else origin
            ?.takeIf { canvas.previews[it]?.first == imageId }?.let { postLooks.of(it)?.original?.imageId }?.takeIf { it != imageId }
        val item = if (origin != null && originalId != null) lookKeeper.itemOf(origin, originalId) else null
        // ⚠ Under the names this flow has: a node may have been renamed since that item was kept.
        val known = this.kept.firstOrNull { it.imageId == imageId || it.imageId == originalId || (originalId != null && it.id == item) }
            ?.let { results.named(it, graph) }
        // ⚠⚠ A look on a picture Results has: that item's own times and route. The session's last Run may be another flow's, or none.
        val opened = openedTook[originalId ?: imageId] ?: leftTook(imageId)
        val made = originalId?.let { known?.timesOf(it) } ?: opened?.times
        fun run(l: Look?): Map<String, Long> = if (made != null) lookTimes(made, origin, l) else if (!current) emptyMap()
            else shownTimes(nodeMs.toMap(), lastRunMs?.takeIf { whole && ranWhole(origin, imageId) }, origin, l != null, l?.upscaleMs)
        val times = given ?: run(look)
        // ⚠ [source]'s own, never read from the canvas: a node of the same name there ran something else.
        val ranOn = if (source != null) com.abrah.nightmare.canvas.ResultNotes.ranOnOf(source)
            else if (made != null) (known?.let { com.abrah.nightmare.canvas.ResultNotes.ranOnOf(it) } ?: opened?.ranOn).orEmpty() else if (!current) emptyMap() else nodeRanOn.toMap()
        return ToKeep(
            bmp, imageId, kept, nodeTypes,
            // ⚠ A picture opened from Results has no run to ask: its own item knows.
            if (source != null) source.seed else seed ?: known?.seed,
            if (source != null) source.model.orEmpty() else modelLabel, if (source != null) source.prompt else prompt, batchId, batchLabel, clip, favourite, auto, times,
            withPost(if (originalId == null) ranOn else ranOn - PostDone.KEY, imageId), originalId,
            withLog = auto && current,
            fixedPrompts = source?.fixedPrompts ?: ranFixed[imageId] ?: known?.fixedPrompts.orEmpty(),
            lookBase = originalId?.takeIf { given == null }?.let { it to run(null) },
        )
    }

    // ---- the looks, in Results ([LookKeeper]) -------------------------------------------------------

    private val lookKeeper get() = desk.keeper

    private fun keeperFor(of: FlowDesk): LookKeeper =
        LookKeeper(
            viewModelScope + onDesk.asContextElement(of), results,
            settled = { while (keeping.isNotEmpty()) kotlinx.coroutines.delay(20) },
            written = { r -> forgetCached(r.id); refreshResultsNow() },
            failed = { e -> say("the last look was not kept. ${e.message}", bad = true) },
            keeps = { it in fromResults },
            // ⚠ The item itself is asked: the list may still show one just deleted, or the picture it held before.
            holding = { id -> kept.filter { it.imageId == id }.mapNotNull { results.read(it.id) }.filter { it.imageId == id } },
        )

    /**
     * ⭐ The pixels of [id]: the store's, or the ones the screen still draws. ⚠ The store keeps 12 pictures and every mask or
     * crop preview is one, so a picture on the canvas for a while may exist only in [bitmaps]. On Main.
     */
    private fun shownPixels(id: String): Bitmap? = ops.images.get(id)
        ?: imageFor(id)?.asAndroidBitmap()?.takeIf { !it.isRecycled }?.also { ops.images.put(it, id = id) }

    /**
     * ⭐ A Run made a picture Results already has ([imageId], a locked seed): its looks rewrite that item. ⚠ Filed under the
     * original [toKeep] names, asked the same way (`of`, not the stored list, which is empty until a first look): after a
     * restart it was filed under the picture shown, and the first look made a second item beside it.
     */
    internal fun bindKept(node: String, imageId: String) {
        val item = kept.firstOrNull { it.imageId == imageId } ?: return
        lookKeeper.bind(node, item.id, postLooks.of(node)?.takeIf { l -> l.items.any { it.imageId == imageId } }?.original?.imageId ?: imageId)
    }

    /** The steps the picture [imageId] has in its pixels already: noted, or for one opened from Results asked of its flow. ⚠ Not for one made here: its looks are added to the plain picture. */
    internal fun stepsBefore(nodeId: String, imageId: String): List<PostDone.Step> {
        val opened = openedTook[imageId]
        return PostDone.read(postOf(imageId) ?: opened?.ranOn?.get(PostDone.KEY))
            ?: opened?.takeIf { !it.here }?.let { ranFlows[imageId]?.graph?.let { g -> PostDone.asked(g, nodeId, nodeTypes) } }.orEmpty()
    }

    /** ⭐ A look landed on [nodeId] or was stepped to: with Autosave on, its item in Results becomes it. */
    private fun lookChanged(nodeId: String, looks: Looks) {
        val now = looks.current
        val base = ranFlows[looks.original.imageId]?.takeIf { nodeId in it.graph.byId } ?: canvas.workflow
        val flow = base.copy(graph = postLooks.stamped(MediaOutputNode.stampUpscalerModel(base.graph.withParams(nodeId, now.params)) { UpscalerChoice.resolve(getApplication(), it)?.id }, now.imageId))
        ranFlows[now.imageId] = flow
        drawn[looks.original.imageId]?.takeIf { now.imageId != looks.original.imageId }?.let { o ->
            drawn[now.imageId] = SameRun.Drawn(Graph(o.graph.nodes.map { n -> if (n.id == nodeId) flow.graph.byId.getValue(n.id) else n }), o.beside, o.file)
        }
        ranFixed[looks.original.imageId]?.let { ranFixed[now.imageId] = it }
        fixMarks[looks.original.imageId]?.let { fixMarks[now.imageId] = it }
        // ⭐ A look on a picture opened from Results was made with its seed.
        canvas.openedSeeds[looks.original.imageId]?.takeIf { now.imageId !in canvas.openedSeeds }?.let { canvas = canvas.copy(openedSeeds = canvas.openedSeeds + (now.imageId to it)) }
        if (postOf(now.imageId) == null) shownPixels(looks.original.imageId)?.width?.let { wide ->
            val base = looks.original
            // ⭐ Only what was added to the original: one kept with its steps baked in has them noted, or its flow says them.
            val before = stepsBefore(nodeId, base.imageId)
            val todo = PostSteps.pending(base, now.params) { UpscalerChoice.resolve(getApplication(), it)?.id ?: it }
            val by = PostSteps.upscaleOf(now.signature, now.params)?.let(PostSteps::modelOf) ?: upscalerBehind(now.params)
            postDone[now.imageId] = PostDone.written(PostDone.after(before, PostDone.byOutput(todo, by, wide, now.width)))
        }
        // ⭐ The Chat shows this Output's picture too.
        if (agentLater.isInitialized()) shownPixels(now.imageId)?.let { bmp ->
            rememberForChat(nodeId, now.imageId)
            agent.follow(nodeId, looks.items.map { it.imageId }.toSet() + listOfNotNull(looks.previous?.imageId), now.imageId, bmp)
        }
        if (!MediaOutputNode.autosaves(canvas.workflow.graph)) return
        val bmp = shownPixels(now.imageId) ?: return
        val item = toKeep(bmp, now.imageId, flow, null, "", favourite = false, auto = true, from = nodeId, video = null)
        val look = upscaledLook(nodeId, now.imageId)
        lookKeeper.later(
            nodeId,
            LookKeeper.Pending(
                now.imageId, bmp, looks.original.imageId, flow, nodeTypes, item::write,
                // ⭐ The item's Info follows the look it now shows: an upscale after the Run says what it took.
                times = { original -> lookTimes(original, nodeId, look) },
                post = postOf(now.imageId),
            ),
        )
    }

    /** ⭐ Put a kept result's graph back on the canvas. */
    fun openResultFlow(id: String) {
        val loaded0 = results.flow(id)
        if (loaded0 == null) {
            say("that result's flow could not be read", bad = true)
            return
        }
        // ⭐⭐ A NAME, not "that picture's flow".
        //
        // ⚠⚠ The old label was the same six words for every result, so the
        // confirm that asks before replacing unsaved work could not say WHICH
        // flow was about to land — and after opening, the run bar read "unsaved
        // flow" whatever you had opened. Reported from the phone, 2026-09-10.
        //
        // ⚠ Derived from the flow's own name when it had one, and from the
        // result's id otherwise, so two results never present as the same
        // thing. It is NOT set as `currentWorkflowName` — this graph came from
        // a picture, not from a saved file, and Save must not offer to
        // overwrite a workflow that was never opened.
        val loaded = loaded0 ?: return
        val name = resultFlowName(id)
        guardedOpen(name) {
            // ⚠⚠ The NODES in view, not the viewport the result was kept at.
            // That view came from wherever the canvas had been panned when the
            // picture was made, so the flow opened onto blank grid and had to be
            // found by hand (the user, 2026-09-17). ⇒ Move the layout to where a
            // recipe starts and fit it the way a recipe is fitted.
            openWorkflow(
                loaded.workflow.copy(
                    positions = com.abrah.nightmare.canvas.layoutAtRecipeOrigin(loaded.workflow.positions),
                ),
                null,
            )
            closeLibrary()
            openedResultName = name
            say("opened \"" + name + "\"")
            sayNotes(loaded)
            showResultOnOutput(id, name, loaded.workflow)
        }
    }

    /**
     * ⭐ The flow from a result opens with that result on its Output: a clip's flow showed an empty node until Run, a
     * picture's too (found driving the phone, 2026-11-08). Shown only: nothing is cached, so Run still renders.
     * ⚠ Off the main thread (a PNG up to 2048 px, and `put` hashes every pixel), and dropped if the person has opened
     * something else by then.
     */
    private fun showResultOnOutput(id: String, name: String, madeBy: com.abrah.nightmare.canvas.Workflow) {
        val out = canvas.workflow.graph.nodes.firstOrNull { it.type == MediaOutputNode.name } ?: return
        viewModelScope.launch {
            var took = Took(emptyMap(), emptyMap())
            val shown = withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatching {
                    // ⚠ Whole, and under its own id: post-processing, a save and the star act on this picture.
                    results.full(id, LoadImageNode.MAX_EDGE)?.let { bmp ->
                        val item = results.read(id)
                        if (item != null) took = Took(item.times, com.abrah.nightmare.canvas.ResultNotes.ranOnOf(item), item.seed)
                        ops.images.put(bmp, id = item?.imageId) to bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
                    }
                }.getOrNull()
            } ?: return@launch
            if (openedResultName != name) return@launch
            // ⚠⚠ The flow that MADE it, for [lookChanged]: without it a look rewrote the item with the canvas as edited since,
            // so its Info and Open flow showed settings the picture was never made with (1.6.461 to 1.6.475).
            ranFlows[shown.first] = madeBy
            openedTook[shown.first] = took
            val clip = results.clipFile(id)?.path
            canvas = canvas.copy(
                previews = canvas.previews + (out.id to shown),
                videos = if (clip != null) canvas.videos + (out.id to clip) else canvas.videos,
                openedSeeds = took.seed?.let { canvas.openedSeeds + (shown.first to it) } ?: canvas.openedSeeds,
            )
            fromResults += id
            if (clip == null) lookKeeper.bind(out.id, id, shown.first)
        }
    }

    /**
     * ⭐ The name of the result flow on the canvas, or null.
     *
     * ⚠ Shown in the run bar in place of "unsaved flow" so a graph opened from
     * Results says where it came from. ⚠ Cleared by anything that replaces the
     * canvas with something else.
     */
    var openedResultName by mutableStateOf<String?>(null)
        private set

    /**
     * ⚠ Built from the workflow name recorded WITH the result when there is
     * one, and its short id otherwise. `r1789…` is not a name, but it is
     * unique, and a unique ugly name beats six identical pretty ones.
     */
    private fun resultFlowName(id: String): String {
        val r = kept.firstOrNull { it.id == id }
        val stem = r?.prompt?.take(24)?.trim()?.ifBlank { null }
        val suffix = id.removePrefix("r").takeLast(4)
        return if (stem != null) "$stem · $suffix" else "result $suffix"
    }

    /**
     * ⭐⭐ Results the user has long-pressed into a selection, by id.
     *
     * ⚠ A SET rather than a flag on each row: the rows come from disk on every
     * refresh, so a flag would be lost the moment anything rescanned.
     */
    var selectedResults by mutableStateOf<Set<String>>(emptySet())
        private set

    /** ⚠ Long press ENTERS selection; tapping in it toggles. */
    fun toggleResultSelected(id: String) {
        selectedResults =
            if (id in selectedResults) selectedResults - id else selectedResults + id
    }

    /**
     * ⚠⚠ A TOGGLE, not "select all". With no other control there was no way to
     * leave selection mode at all — the bar hides when the set is empty, and
     * nothing could empty it. Reported from the phone, 2026-09-10.
     */
    fun toggleSelectAllResults(visible: List<String> = kept.map { it.id }) {
        // ⚠⚠ The ids the filters SHOW (Favourites, models, search): "All" over every kept
        // result meant Delete took pictures the person could not see.
        val everything = visible.toSet()
        selectedResults = if (selectedResults.containsAll(everything)) emptySet() else everything
    }

    /** ⚠ A filter change hides some of the selection: those leave it. */
    fun retainResultSelection(visible: Set<String>) {
        selectedResults = selectedResults.filterTo(HashSet()) { it in visible }
    }

    fun clearResultSelection() { selectedResults = emptySet() }

    /**
     * ⚠⚠ Deletes every selected result. The CONFIRM lives in the UI, not here —
     * this is the irreversible half and it must not be reachable without one.
     */
    /**
     * ⚠⚠ A whole sweep, as one action. Its items were never individually
     * selectable, so this is the only way they go — and the confirm that
     * reaches it names the count.
     */
    fun deleteResultGroup(g: com.abrah.nightmare.canvas.ResultGroup) {
        dropResults(g.items.map { it.id })
        // ⚠ The selection may have held the group's cover; drop it or the bar
        // would keep counting a picture that no longer exists.
        selectedResults = selectedResults - g.items.map { it.id }.toSet()
        say("forgot a batch of " + g.size)
    }

    /**
     * ⚠⚠⚠ **It expands NOTHING, and that is a bug fix.**
     *
     * It used to grow a selection containing a batch's COVER into the whole
     * sweep, because Results drew a batch as ONE card with one checkbox and
     * acting on less than the card would have been a lie.
     *
     * ⚠⚠ That layout is gone. Results is a big preview over a flat grid
     * (`docs/UI.md` §8.11) and `BatchCard` is no longer called by anything — so
     * nothing on screen says which pictures share a sweep, and deleting one
     * quietly took the other seven. Reported by a user 2026-09-22, and the
     * reason it was hard to credit is that the justification still existed in
     * the code that no longer ran.
     *
     * ⇒ A selection means exactly the pictures in it. ⚠ Kept as a function
     * rather than inlined away: if grouping ever returns to the list, this is
     * the one place that decides, and the note above is the argument it has to
     * beat.
     */
    fun expandSelection(ids: Set<String>): Set<String> = ids

    fun saveSelectedResults() = saveResultsToGallery(expandSelection(selectedResults))

    fun deleteSelectedResults() {
        val ids = expandSelection(selectedResults)
        dropResults(ids)
        selectedResults = emptySet()
        say("forgot " + ids.size + " picture" + (if (ids.size == 1) "" else "s"))
    }

    /** ⭐ The pictures [com.abrah.nightmare.ui.ReviewSheet] is going through (GitHub #101); null when it is closed. */
    var reviewing by mutableStateOf<List<String>?>(null)
        private set

    /** ⭐ A sweep just finished with these pictures: the offer to review them, asked once (GitHub #101). */
    var reviewOffer by mutableStateOf<List<String>?>(null)
        private set

    fun startReview(ids: List<String>) {
        reviewOffer = null
        if (ids.isNotEmpty()) reviewing = ids
    }

    fun dismissReviewOffer() { reviewOffer = null }

    fun closeReview() { reviewing = null }

    /** ⚠ After the review's own confirm. The selection loses whatever went, as a group delete's does. */
    fun deleteReviewed(ids: List<String>) {
        dropResults(ids)
        selectedResults = selectedResults - ids.toSet()
        say("review: forgot " + ids.size + " picture" + (if (ids.size == 1) "" else "s"))
    }

    /**
     * ⭐⭐ Write kept pictures into the phone's gallery.
     *
     * ⚠ Reads the stored PNG rather than the thumbnail: this is the copy
     * somebody keeps, and a 64dp version of it would be a quiet disappointment
     * discovered later.
     *
     * ⚠ ONE toast for the whole set, naming the count — five toasts in a row
     * for five pictures is a notification queue, not feedback.
     */
    /**
     * ⭐ Share a kept picture to another app.
     *
     * ⚠ The stored PNG's bytes, like the gallery save — this is the copy the
     * user is looking at, and re-encoding it would hand out something subtly
     * different from what they chose to send.
     */
    fun shareResultImage(id: String) = shareOffMain {
        // ⭐⭐ A kept CLIP shares as the MP4. ⚠ Unlike the graph's copy this
        // one lives in `files/results/` and does not evaporate — keeping it
        // there is the whole reason `ResultsStore` copies it ([Result.videoPath]).
        keptClip(id)?.let { clip ->
            // ⭐ With its Info as the message, as a picture's is: the clip's length included.
            Share.file(getApplication(), clip, "nightmare-" + id, shareTextFor(id))
            return@shareOffMain null
        }
        val png = results.fullBytes(id) ?: return@shareOffMain text(R.string.share_picture_missing)
        // ⭐ The credit strip ([ShareCredit], on by default): re-encoded only when it is on.
        val credited = creditedOrNull(png)
        val text = shareTextFor(id)
        if (credited != null) Share.image(getApplication(), credited, "nightmare-" + id, resultPngInfo(id), text)
        else Share.image(getApplication(), png, "nightmare-" + id, resultPngInfo(id), text)
        null
    }

    /**
     * ⭐ How a kept picture was made, as a share's message text ([Prefs.shareText]): EVERYTHING its Info shows, the
     * Copy button's text (the user, 2026-11-14), not the A1111 line. ⚠ Every share of a picture asks this: the
     * selection bar's Share sent none in 1.6.300, and that is the share the user tried in Telegram.
     */
    private fun shareTextFor(id: String): String? {
        if (!Prefs.shareText) return null
        val r = kept.firstOrNull { it.id == id } ?: return resultPngInfo(id, always = true)?.parameters
        return com.abrah.nightmare.ui.infoText(detailsOf(r, leaving = true)).takeIf { it.isNotBlank() }
            ?: resultPngInfo(id, always = true)?.parameters
    }

    /** ⭐ [png] decoded with [ShareCredit]'s strip under it, or null when the switch is off (or it will not decode). */
    private fun creditedOrNull(png: ByteArray): android.graphics.Bitmap? {
        if (!Prefs.shareCredit) return null
        val bmp = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
        return ShareCredit.apply(getApplication(), bmp, Prefs.shareName)
    }

    var shareName by mutableStateOf(Prefs.shareName)
        private set

    fun chooseShareName(value: String) {
        Prefs.setShareName(getApplication(), value)
        shareName = Prefs.shareName
    }

    /**
     * ⭐⭐ A share's file work OFF the main thread, then its chooser. [work] returns a message to toast, or null.
     *
     * ⚠⚠ Reported 2026-10-16 (a tester, 1.6.172): Share froze the app, "Input dispatching timed out …
     * Waited 5000ms". Every share wrote its file on the main thread: a PNG encode at the picture's full
     * size (4096² after an upscale) or a clip copy, before the chooser could open.
     */
    private fun shareOffMain(work: () -> String?) {
        viewModelScope.launch {
            runCatching { withContext(kotlinx.coroutines.Dispatchers.IO) { work() } }
                .onSuccess { msg -> worked("share"); msg?.let(::toast) }
                .onFailure { failed("share", text(R.string.share_failed, it.message.toString()), it) }
        }.heldAway()
    }

    /** ⚠ See [clipForImage] for why the FILE decides, not a stored flag. */
    private fun keptClip(id: String): java.io.File? = results.clipFile(id)

    /**
     * ⭐⭐ Share the FLOW that made a result, as the same JSON a saved workflow
     * uses.
     *
     * ⚠ One format for saving, importing and sharing — `WorkflowIo` — so a flow
     * someone sends is one the Flows tab can already import. A second
     * "share format" would be a second thing to keep in step.
     */
    fun shareResultFlow(id: String) {
        val loaded = results.flow(id)
        if (loaded == null) { failed("share", text(R.string.share_flow_unreadable)); return }
        runCatching {
            Share.workflow(
                getApplication(),
                loaded.workflow.toSharedJson(nodeTypes, loaded.view),
                resultFlowName(id),
            )
        }.onSuccess { worked("share") }.onFailure { failed("share", text(R.string.share_failed, it.message.toString()), it) }
    }

    /** ⭐ "This device" as a message ([com.abrah.nightmare.ui.deviceWords]). */
    fun shareDevice(words: String) {
        runCatching { Share.words(getApplication(), words, text(R.string.err_share)) }
            .onSuccess { worked("share") }.onFailure { failed("share", text(R.string.share_failed, it.message.toString()), it) }
    }

    /** ⭐ Share a SAVED workflow from the Flows tab. */
    fun shareSavedWorkflow(name: String) {
        val loaded = runCatching { store.load(name) }.onFailure(ErrorReport::record).getOrNull()
        if (loaded == null) { failed("share", text(R.string.share_named_flow_unreadable, name)); return }
        runCatching {
            Share.workflow(
                getApplication(),
                loaded.workflow.toSharedJson(nodeTypes, loaded.view),
                name,
            )
        }.onSuccess { worked("share") }.onFailure { failed("share", text(R.string.share_failed, it.message.toString()), it) }
    }

    /** ⭐ The Info text of what a node shows ([detailsOfNode]), a clip's too, as Results' shares send it ([shareTextFor]). */
    internal fun nodeShareText(imageId: String): String? {
        if (!Prefs.shareText) return null
        val node = canvas.rendered.entries.firstOrNull { it.value == imageId }?.key
            ?: canvas.previews.entries.firstOrNull { it.value.first == imageId }?.key
        return node?.let { com.abrah.nightmare.ui.infoText(detailsOfNode(it, leaving = true)) }?.takeIf { it.isNotBlank() }
            ?: canvasPngInfo(imageId, always = true)?.parameters
    }

    /**
     * ⭐ Share a picture a NODE produced — the decode, an upscale, any output.
     *
     * ⚠ From the live image store rather than from Results: this picture may
     * never have been kept, and "share what is on the node" must not require
     * keeping it first.
     */
    fun shareNodeImage(imageId: String) {
        val name = "nightmare-" + imageId.take(12)
        // ⭐⭐ The clip, when this node made one — see [clipForImage].
        val clip = clipForImage(imageId)
        // ⚠⚠ The bitmap, for the reason [saveImage] gives.
        val bmp = if (clip == null) ops.images.get(imageId) else null
        val info = if (bmp != null) canvasPngInfo(imageId) else null
        val text = if (clip == null && bmp == null) null else nodeShareText(imageId)
        shareOffMain {
            when {
                clip != null -> Share.file(getApplication(), clip, name, text)
                bmp == null -> return@shareOffMain text(R.string.run_picture_not_in_memory)
                else -> Share.image(
                    getApplication(),
                    if (Prefs.shareCredit) ShareCredit.apply(getApplication(), bmp, Prefs.shareName) else bmp,
                    name, info, text,
                )
            }
            null
        }
    }

    fun saveResultsToGallery(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val ctx = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            var ok = 0
            // ⭐ Counted apart so the toast can say what actually landed. A
            // selection can hold both, and "Saved 5" when three of them were
            // clips does not tell the user which folder to look in.
            var clips = 0
            var objects = 0
            var lastError: String? = null
            for (id in ids) {
                // ⭐⭐ Each item saves in its own kind — see [saveImage].
                val clip = keptClip(id)
                // ⚠⚠ The FILE, streamed — not `fullBytes`, which pulls ~40 MB
                // into the heap for a 4096² upscale to copy bytes it never
                // looks at. Same defect as `ImageStore.png()`, same fix.
                val file = if (clip == null) results.pngFile(id) else null
                if (clip == null && file == null) { lastError = text(R.string.run_picture_unreadable); continue }
                runCatching {
                    if (com.abrah.nightmare.three.isObjectFile(clip?.path)) {
                        com.abrah.nightmare.three.publishObject(ctx, clip!!, "nightmare-" + id + ".glb")
                    } else if (clip != null) {
                        com.abrah.nightmare.npu.VideoWriter
                            .publish(ctx, clip, "nightmare-" + id + ".mp4")
                    } else {
                        ImageSaver.savePngFile(ctx, file!!, "nightmare-" + id, resultPngInfo(id))
                    }
                }.fold(
                    onSuccess = { ok++; if (com.abrah.nightmare.three.isObjectFile(clip?.path)) objects++ else if (clip != null) clips++ },
                    onFailure = { ErrorReport.record(it); lastError = it.message ?: it.javaClass.simpleName },
                )
            }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (ok > 0) {
                    // ⚠ Counted in the person's language: "3 + 2 clips" was English in every locale, and read as five clips.
                    val said = com.abrah.nightmare.ui.savedToGallery(getApplication<Application>().resources, ok, clips, ids.size, lastError, objects)
                    if (ok < ids.size) failed("save", said) else { worked("save"); toast(said) }
                    say("saved " + ok + " of " + ids.size + " to the gallery, " + clips + " of them clips, " + objects + " 3D objects to Download" + (lastError?.let { ". $it" } ?: ""), bad = ok < ids.size)
                } else {
                    failed("save", text(R.string.save_failed, lastError ?: text(R.string.save_nothing)))
                    say("could not save. " + lastError, bad = true)
                }
            }
        }.heldAway()
    }

    /** The songs being written as MP3 now: a second tap does not write a second file. Main thread. */
    private val mp3sBeingSaved = HashSet<String>()

    /** ⚠ A test's stand-in: the encoder is the phone's own. */
    internal var songToMp3: (java.io.File) -> ByteArray? = com.abrah.nightmare.music.MusicNode::mp3Of

    /** ⭐ GitHub #254: a song in Results as an MP3 in Music/Nightmare, whenever it was made. ⚠ From the clip's AAC, as [com.abrah.nightmare.music.MusicNode.keptSong]'s. */
    fun saveSongAsMp3(id: String) {
        if (!mp3sBeingSaved.add(id)) return
        val ctx = getApplication<Application>()
        toast(text(R.string.song_mp3_saving))
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val mp3 = java.io.File(ctx.cacheDir, "song-$id.mp3")
            val done = runCatching {
                val clip = keptClip(id) ?: error(text(R.string.run_picture_unreadable))
                mp3.writeBytes(songToMp3(clip) ?: error(text(R.string.song_mp3_unreadable)))
                com.abrah.nightmare.music.MusicAudio.publishMp3(ctx, mp3, "nightmare-$id.mp3") { }
            }
            mp3.delete()
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                mp3sBeingSaved -= id
                done.fold(
                    onSuccess = { worked("save"); toast(text(R.string.song_mp3_saved)); say("saved the song as Music/Nightmare/nightmare-$id.mp3") },
                    onFailure = {
                        failed("save", text(R.string.save_failed, it.message ?: it.javaClass.simpleName), it)
                        say("could not save the song as MP3. ${it.message}", bad = true)
                    },
                )
            }
        }.heldAway()
    }

    /** ⭐ The kept picture being looked at full screen, or null. */
    var viewingResult by mutableStateOf<com.abrah.nightmare.canvas.Result?>(null)
        private set

    var viewingResultImage by mutableStateOf<ImageBitmap?>(null)
        private set

    var viewingResultDetails by mutableStateOf<List<Pair<String, String>>>(emptyList())
        private set

    /**
     * ⭐⭐ The SET the viewer swipes through, and where in it to start.
     *
     * ⚠ Every kept picture in the grid's order, a series in its own order (Saved #7304; it was the series alone
     * until 1.6.257, which stopped the swipe at its end).
     */
    var viewingSet by mutableStateOf<List<com.abrah.nightmare.canvas.Result>>(emptyList())
        private set

    var viewingIndex by mutableStateOf(0)
        private set

    /**
     * ⭐ The full-size picture for a result, decoded on demand and cached.
     *
     * ⚠⚠ Cached like [thumbnailFor], and for a sharper reason: the viewer now
     * SWIPES, so it asks for a neighbour's bitmap on every drag. Decoding a
     * 1024² PNG per frame of a swipe is the kind of thing that reads as "the
     * app is slow" rather than as a missing cache.
     */
    private val fullImages = mutableStateMapOf<String, ImageBitmap>()
    /** ⚠ Recency order and bytes for [fullImages], oldest first. See [resultImage]. */
    private val fullBudget = CacheBudget(FULL_IMAGE_CACHE, FULL_IMAGE_BYTES)
    /** ⚠ Same purpose as [thumbLoading] — one decode in flight per id. */
    private val fullImageLoading = mutableSetOf<String>()

    /**
     * ⚠⚠ Async, off the main thread — same reason and same shape as
     * [thumbnailFor]. This is called inline from the pager's composition on
     * every swipe, and a 2048px decode (`ResultsStore.full`) is still real
     * work; doing it on the thread that owns the frame budget is what made
     * paging through kept results feel slow even after the cache stopped
     * thrashing. Reported 2026-09-18.
     */
    fun resultImage(id: String): ImageBitmap? {
        fullImages[id]?.let {
            // ⚠ Touch: this id is the most recently used now, not whenever it
            // first decoded — otherwise swiping back and forth across exactly
            // [FULL_IMAGE_CACHE] pictures evicts the one still on screen.
            fullBudget.touch(id)
            return it
        }
        if (fullImageLoading.add(id)) {
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val got = decodeTwice { results.full(id)?.let { it.allocationByteCount.toLong() to it.asImageBitmap() } }
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    fullImageLoading.remove(id)
                    val decoded = got.getOrNull()
                    if (decoded != null) {
                        unreadable.remove(id)
                        // ⚠⚠ Evict the OLDEST entries, not the whole map.
                        // `clear()` here used to wipe every cached bitmap the
                        // moment a 13th distinct result was viewed, so paging
                        // through more than a dozen kept pictures (or a batch)
                        // re-decoded on almost every swipe.
                        // ⚠ By bytes too: an upscaled result decodes at 2048² (16.8 MB), not 1024².
                        for (oldest in fullBudget.add(id, decoded.first)) fullImages.remove(oldest)
                        fullImages[id] = decoded.second
                    } else markUnreadable(id, "full-size")
                }
            }
        }
        return null
    }

    /** ⚠ One at a time: a picture at its full size is up to 67 MB, and quick swipes would have several in memory. */
    private val wholeDecode = kotlinx.coroutines.sync.Mutex()

    /** ⭐ GitHub #237: a kept picture at its own size ([com.abrah.nightmare.canvas.ResultsStore.whole]), held by the viewer alone. */
    suspend fun wholeResultImage(id: String): ImageBitmap? = wholeDecode.withLock {
        withContext(Dispatchers.IO) {
            // ⚠ Memory may not allow it: the smaller one stays.
            runCatching { results.whole(id) }.getOrNull()?.also { it.prepareToDraw() }?.asImageBitmap()
        }
    }

    /**
     * ⭐ Memory pressure, or a Run started away from Results: the Results
     * pictures go. Both maps are only caches of the files on disk, so the cost is a decode.
     */
    fun trimPictureCaches() {
        fullImages.clear(); fullBudget.clear()
        thumbs.clear(); thumbOrder.clear()
    }

    /** ⚠ Read per picture as it is swiped to, from that result's stored flow. */
    /**
     * ⭐⭐ What made a kept picture: EVERY param of the LAST sampler in the flow
     * — the one whose render this is, in a chain — plus the prompt wired into
     * it (the user's call, 2026-09-17).
     *
     * ⚠⚠ It read `sd.clip_encode` / `nd.clip_encode` for the prompt, types gone
     * since §5.7, so a current flow showed no prompt at all and a rolled seed
     * as nothing. ⚠ Labels are [knobLabel], the inspector's own words.
     */
    /**
     * ⭐⭐⭐ **What a kept result can be FILTERED by** — the models any
     * sampler in its flow used, and the text worth searching.
     *
     * Asked for 2026-09-22: a filter beside Favourites listing every model, and
     * a search box.
     *
     * ⚠⚠ **Cached per result id.** It opens the stored flow from disk, and
     * the Results list asks for every visible row on every recomposition — the
     * same shape as the `refresh*()` reads that froze the app during a download
     * (`docs/UI.md` §8.4). A flow is immutable once kept, so the cache never
     * needs invalidating.
     *
     * ⚠ The model's LABEL, not its id: it is what the checkbox will say, and
     * two ids can share a label only if the catalogue does.
     */
    fun resultTags(r: com.abrah.nightmare.canvas.Result): ResultTags {
        // ⚠ Read, so that a page with a filter on is drawn again once the tags it got without a flow are thrown away.
        tagsTurn
        tagsUnread[r.id]?.let { return it }
        return resultTagCache.getOrPut(r.id) {
            // ⚠⚠ A flow that would not open is not one without a prompt or a model: kept with the others, a filter hid the picture until
            // the app was restarted. Held until the next good reading only.
            val g = results.flow(r.id)?.workflow?.graph
                ?: return ResultTags(emptySet(), r.batchLabel).also { tagsUnread[r.id] = it }
            val types = typesFor(g)
            val order = (topoSort(g) as? Order.Ok)?.nodes ?: g.nodes
            val samplers = order.filter { isSampler(it.type) }
            // ⭐ A 3D object is found by its model too.
            val makers = samplers + order.filter { it.type == com.abrah.nightmare.three.ObjectNode.name }
            // ⭐ [modelOf], not the `model` knob alone: a video node IS its model and has no knob, so every clip was
            // missing from the filter's model list (GitHub #117).
            // ⭐ ...and an item whose flow does not say it: one edited from Results (no sampler), one another program made.
            val edited = r.prompt?.takeIf { samplers.isEmpty() && g.nodes.none { it.type == com.abrah.nightmare.music.MusicNode.name } }
            val models = com.abrah.nightmare.canvas.ResultNotes.madeWith(r)?.let { setOf(it).filter { m -> m.isNotEmpty() }.toSet() }
                // ⚠ Only with a seed, as [modelBehind]: a photo that was only enlarged has the model that was selected.
                ?: if (edited != null) setOfNotNull(r.model.takeIf { r.seed != null }) else makers.mapNotNull { modelOf(it, types) }.toSet()
            // ⭐ A filter on CFG or a sampler must not find a picture that was made without one.
            val runner = { n: Node -> HexMossKnobs.marked(r.ranOn, n.id) }
            val params = samplers.map { GpuSteps.told(HexMossKnobs.told(applyDefaults(types[it.type]?.widgets.orEmpty(), it), runner(it)), r.ranOn[it.id]) }
            val split = params.mapNotNull { it["scheduler"]?.takeIf { v -> v.isNotBlank() } }.map { ModelCatalog.splitScheduler(it) }
            val prompt = StringBuilder()
            val negative = StringBuilder()
            edited?.let { prompt.append(it).append(' ') }
            for (n in g.nodes) {
                n.params["prompt"]?.let { prompt.append(it).append(' ') }
                n.params["negative"]?.takeUnless { NegativePrompt.unread(g, n.id, runner) }?.let { negative.append(it).append(' ') }
            }
            val on = setOf(SdSampler.HIRES, SdSampler.ENLARGE, MediaOutputNode.UPSCALE)
            ResultTags(
                models = models,
                // ⚠ Prompt AND negative AND the batch label: a person searching
                // "cat" means the picture, and they may have typed it into either.
                text = "$prompt$negative${r.batchLabel}",
                prompt = prompt.toString(),
                negative = negative.toString(),
                samplers = split.map { (base, _) -> ModelCatalog.samplerName(base) }.toSet(),
                schedules = split.filter { (base, _) -> ModelCatalog.schedulesSupported(base) }.map { it.second }.toSet(),
                steps = params.lastOrNull()?.get("steps")?.toIntOrNull(),
                cfg = params.lastOrNull()?.get("cfg")?.toDoubleOrNull(),
                upscaled = g.nodes.any { n -> n.type == UpscaleNode.name || on.any { n.params[it] == "true" } } ||
                    r.batchLabel.contains("upscal", ignoreCase = true),
                fromImage = samplers.any { it.inputs["image"] != null },
                reference = samplers.any { s -> s.inputs.keys.any { it.startsWith("reference") } },
            )
        }
    }

    private val resultTagCache = java.util.concurrent.ConcurrentHashMap<String, ResultTags>()

    /** ⚠ Of results whose flow would not open, until the next good reading ([refreshResultsNow]). */
    private val tagsUnread = java.util.concurrent.ConcurrentHashMap<String, ResultTags>()
    private var tagsTurn by androidx.compose.runtime.mutableIntStateOf(0)

    /** ⭐ Audit A14-5: the stored flows of [all], read on IO before the filter opens; it parsed every one of them while drawing. */
    suspend fun readResultTags(all: List<com.abrah.nightmare.canvas.Result>) {
        withContext(Dispatchers.IO) { all.forEach { runCatching { resultTags(it) } } }
    }

    // ---- a kept picture's parts onto the open flow (GitHub #33) -------------

    /** ⭐ The items "Use N" picked in a picture's Info, while [com.abrah.nightmare.ui.TransferDialog] is up. */
    var pendingTransfer by mutableStateOf<List<com.abrah.nightmare.ui.TransferItem>?>(null)
        private set

    /** ⭐ What [r]'s Info can send: its picture (not a clip's poster) and where Use goes. */
    fun infoTransferFor(r: com.abrah.nightmare.canvas.Result): com.abrah.nightmare.ui.InfoTransfer =
        com.abrah.nightmare.ui.InfoTransfer(
            picture = thumbnailFor(r.id),
            picturePath = results.imageFile(r.id).takeIf { r.videoPath == null && it.isFile }?.absolutePath,
        ) { items -> pendingTransfer = items }

    fun cancelTransfer() { pendingTransfer = null }

    /** ⭐ The open flow's nodes that can take [item], each with a line of what it holds now. */
    fun transferTargets(item: com.abrah.nightmare.ui.TransferItem): List<com.abrah.nightmare.ui.TransferTarget> {
        val g = canvas.workflow.graph
        val types = typesFor(g)
        fun name(id: String) = com.abrah.nightmare.logNameOf(id, g, types)
        return when (item) {
            is com.abrah.nightmare.ui.TransferItem.Prompt, is com.abrah.nightmare.ui.TransferItem.Negative -> {
                val key = if (item is com.abrah.nightmare.ui.TransferItem.Prompt) "prompt" else "negative"
                g.nodes.filter { it.type == "core.prompt" }.map { n ->
                    com.abrah.nightmare.ui.TransferTarget(n.id, name(n.id), n.params[key].orEmpty().ifBlank { "(empty)" })
                }
            }
            is com.abrah.nightmare.ui.TransferItem.Seed ->
                // ⭐ Music too ([ROLLED_SEED_TYPES]): a song's fixed seed, now in its Info, goes back to a Music node.
                g.nodes.filter { n -> n.type in com.abrah.nightmare.ROLLED_SEED_TYPES && types[n.type]?.widgets?.any { it.name == "seed" } == true }
                    .map { n ->
                        val seed = n.params["seed"]?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
                        com.abrah.nightmare.ui.TransferTarget(n.id, name(n.id), seed ?: "random")
                    }
            is com.abrah.nightmare.ui.TransferItem.Picture ->
                g.nodes.filter { it.type == "core.image" }.map { n ->
                    com.abrah.nightmare.ui.TransferTarget(
                        n.id, name(n.id), n.params["uri"].orEmpty().substringAfterLast('/').ifBlank { "(empty)" },
                    )
                } + com.abrah.nightmare.ui.TransferTarget(
                    com.abrah.nightmare.ui.NEW_IMAGE_NODE, getApplication<Application>().getString(R.string.transfer_new_image_node), "",
                )
        }
    }

    /**
     * ⭐⭐ Writes each picked item into its node: a prompt or negative replaced (or [append]ed after
     * a comma), a seed written, which LOCKS it (a non-zero seed is a locked one), a picture into an
     * image node or a new one. Then the canvas, with the changed nodes selected (the user's call).
     */
    fun applyTransfer(picks: Map<com.abrah.nightmare.ui.TransferItem, String>, append: Boolean, copied: Boolean = false) {
        pendingTransfer = null
        if (picks.isEmpty()) return
        // ⭐ A copy, as Send to a flow makes ([offerSend]): the node named the file in Results, and deleting that picture emptied it.
        // ⚠ No room for one: the file itself, so the picture, prompt and seed still come.
        val theirs = if (copied) emptyList() else picks.keys.filterIsInstance<com.abrah.nightmare.ui.TransferItem.Picture>()
        if (theirs.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                val copies = theirs.associateWith { p -> java.io.File(p.path).let { f -> sentCopy(f) ?: f.takeIf { it.isFile } } }
                withContext(Dispatchers.Main) {
                    if (copies.values.any { it == null }) failed("send", text(R.string.run_picture_unreadable))
                    else applyTransfer(picks.mapKeys { (item, _) -> copies[item]?.let { com.abrah.nightmare.ui.TransferItem.Picture(it.path) } ?: item }, append, copied = true)
                }
            }.heldAway()
            return
        }
        val changed = mutableSetOf<String>()
        editCanvas { s0 ->
            var s = s0
            for ((item, target) in picks) {
                fun joined(key: String, text: String): String {
                    val old = s.workflow.graph.byId[target]?.params?.get(key).orEmpty().trim()
                    return if (append && old.isNotEmpty()) "$old, ${text.trim()}" else text.trim()
                }
                when (item) {
                    is com.abrah.nightmare.ui.TransferItem.Prompt -> s = s.setParam(target, "prompt", joined("prompt", item.text))
                    is com.abrah.nightmare.ui.TransferItem.Negative -> s = s.setParam(target, "negative", joined("negative", item.text))
                    is com.abrah.nightmare.ui.TransferItem.Seed -> s = s.setParam(target, "seed", item.value)
                    is com.abrah.nightmare.ui.TransferItem.Picture -> {
                        val id = if (target == com.abrah.nightmare.ui.NEW_IMAGE_NODE) {
                            val type = nodeTypes["core.image"] ?: continue
                            val ps = s.workflow.positions.values
                            val at = com.abrah.nightmare.canvas.Pt(
                                ps.minOfOrNull { it.x } ?: 0f, (ps.maxOfOrNull { it.y } ?: 0f) + 260f,
                            )
                            s = s.addNode(type, at)
                            s.workflow.graph.nodes.last().id
                        } else target
                        s = s.setParam(id, "uri", item.path)
                        changed += id
                        continue
                    }
                }
                changed += target
            }
            s.copy(selection = changed.toSet())
        }
        say("from the picture: " + picks.entries.joinToString { (item, t) ->
            val what = when (item) {
                is com.abrah.nightmare.ui.TransferItem.Prompt -> "prompt"
                is com.abrah.nightmare.ui.TransferItem.Negative -> "negative"
                is com.abrah.nightmare.ui.TransferItem.Seed -> "seed ${item.value} (locked)"
                is com.abrah.nightmare.ui.TransferItem.Picture -> "picture"
            }
            "$what to ${if (t == com.abrah.nightmare.ui.NEW_IMAGE_NODE) "a new image node" else t}"
        })
        closeResult()
        closeLibrary()
        saveWorkflow()
    }

    /** @param leaving for a message that leaves the phone: no name of a picked file ([shareTextFor]). */
    fun detailsOf(r: com.abrah.nightmare.canvas.Result, leaving: Boolean = false): List<Pair<String, String>> {
        val g = results.flow(r.id)?.workflow?.graph ?: return emptyList()
        // ⭐ The same Time rows as the canvas's info ([detailsOfNode]), from the run that made it.
        return detailsOfGraph(
            g, null, r.width, r.height, times = { id: String -> r.times[id] }.takeIf { r.times.isNotEmpty() }, ranOn = r.ranOn,
            fixed = r.fixedPrompts, clip = r.clipLength ?: r.videoPath?.let(::clipLengthOf), leaving = leaving, output = PostDone.ofOutput(r, g), triangles = r.triangles,
        ) { r.seed }.let { rows ->
            // ⭐ A picture edited from Results: its little flow draws nothing, so what drew the picture is what the item says.
            if (r.prompt == null || g.nodes.any { isSampler(it.type) || it.type == com.abrah.nightmare.music.MusicNode.name }) rows
            else r.fixedPrompts.values.filter { it.isNotBlank() }.map { text(R.string.info_fixed_prompt) to it } + (text(R.string.transfer_prompt) to r.prompt) +
                listOfNotNull(r.model?.let { text(R.string.knob_model) to it }, r.seed?.let { text(R.string.knob_seed) to it }) + rows
        }.let { rows ->
            madeElsewhere(rows, com.abrah.nightmare.canvas.ResultNotes.madeWith(r))
        }
    }

    /** ⚠ A ComfyUI or A1111 picture ([made]): the flow made of its values names the model selected here, which never drew it. */
    private fun madeElsewhere(rows: List<Pair<String, String>>, made: String?): List<Pair<String, String>> = if (made == null) rows
        else rows.mapNotNull { row -> if (row.first != text(R.string.knob_model)) row else made.takeIf { it.isNotEmpty() }?.let { row.first to it } }

    /** ⭐ Clip lengths read for Info and the viewer, by file path ([clipLengthOf]). Compose state: a read lands on screen. */
    private val clipLengths = androidx.compose.runtime.mutableStateMapOf<String, com.abrah.nightmare.canvas.ClipLength>()
    private val clipLengthAsked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    internal fun trianglesOf(path: String): Int? =
        if (com.abrah.nightmare.three.isObjectFile(path)) com.abrah.nightmare.three.glbFacts(java.io.File(path))?.triangles else null

    /**
     * ⭐ The length of the clip at [path], or null until it is read: the file is opened once, on IO, never on Main (Info
     * is drawn there). ⚠ On Main.
     */
    internal fun clipLengthOf(path: String): com.abrah.nightmare.canvas.ClipLength? {
        clipLengths[path]?.let { return it }
        if (clipLengthAsked.add(path)) viewModelScope.launch {
            withContext(Dispatchers.IO) { com.abrah.nightmare.canvas.ClipLength.reader(java.io.File(path)) }?.let { clipLengths[path] = it }
        }
        return null
    }

    /**
     * ⭐⭐⭐ **The body of [detailsOf], over ANY graph** — a stored flow or the
     * live canvas.
     *
     * ⚠⚠ Extracted 2026-09-22 when the output viewer gained the same ⓘ.
     * Two surfaces that must agree call the SAME function (`CLAUDE.md`); a
     * second copy of "which sampler, which prompt, which rolled seed" is a
     * second copy that stops agreeing — and this one already got that wrong
     * once, reading node types that had been gone since §5.7.
     *
     * @param upTo when non-null, describe the chain feeding THIS node rather
     *   than the whole graph — a canvas may hold two branches.
     */
    internal fun detailsOfGraph(
        g: Graph,
        upTo: String?,
        width: Int = 0,
        height: Int = 0,
        /**
         * ⚠ Milliseconds for a node id, or for [TOTAL_MS_KEY] — null when this
         * graph has no timings at all (a result kept before 1.6.163, or kept after
         * another run replaced its picture: [com.abrah.nightmare.canvas.Result.times]).
         */
        times: ((String) -> Long?)? = null,
        /** ⭐ [com.abrah.nightmare.canvas.Result.ranOn]. */
        ranOn: Map<String, String> = emptyMap(),
        /** ⭐ [com.abrah.nightmare.canvas.Result.fixedPrompts]. */
        fixed: Map<String, String> = emptyMap(),
        /** ⭐ The clip's length, when this is a clip or a song ([com.abrah.nightmare.canvas.Result.clipMs]). */
        clip: com.abrah.nightmare.canvas.ClipLength? = null,
        /** ⚠ For a share's message: no name of a picked file. */
        leaving: Boolean = false,
        /** ⭐ Of several Outputs the one that showed the picture ([PostDone.ofOutput]); null when it is not said. */
        output: String? = null,
        /** ⭐ Of a 3D object. */
        triangles: Int? = null,
        rolled: (String) -> String?,
    ): List<Pair<String, String>> = rowsOfGraph(g, upTo, width, height, times, ranOn, fixed, clip, leaving, output, triangles, rolled) +
        // ⭐ Last, for whoever shares only this (Abraham, 2026-12-30). ⚠ Not on a photo of the person's own: no chip drew it.
        listOfNotNull(ranOn[com.abrah.nightmare.canvas.ResultNotes.CHIP]?.takeIf { upTo == null || g.byId[upTo]?.type != LoadImageNode.name }?.let { text(R.string.info_chip) to it })

    /** [detailsOfGraph] without its last row. */
    private fun rowsOfGraph(
        g: Graph, upTo: String?, width: Int, height: Int, times: ((String) -> Long?)?, ranOn: Map<String, String>, fixed: Map<String, String>,
        clip: com.abrah.nightmare.canvas.ClipLength?, leaving: Boolean, output: String?, triangles: Int?, rolled: (String) -> String?,
    ): List<Pair<String, String>> {
        val types = typesFor(g)
        val order = (topoSort(g) as? Order.Ok)?.nodes ?: g.nodes
        // ⚠ Only what actually feeds [upTo] — the last sampler on the canvas
        // may belong to a branch this output has nothing to do with.
        val reach: Set<String>? = if (upTo == null) null else {
            val acc = mutableSetOf<String>()
            val pending = ArrayDeque(listOf(upTo))
            while (pending.isNotEmpty()) {
                val id = pending.removeFirst()
                if (!acc.add(id)) continue
                g.byId[id]?.inputs?.values?.forEach { pending.addLast(it.node) }
            }
            acc
        }
        // ⭐ Music is described as a sampler is, HERE only (the owner, 2026-12-24: a song's Info shows its settings like a
        // picture's): its knobs, Model and "Time · music". ⚠⚠ Not in [SAMPLER_TYPES]: [isSampler] also picks the inpaint
        // ancestor, the picture a run describes and the seed a transfer takes.
        fun described(type: String) = isSampler(type) || type == com.abrah.nightmare.music.MusicNode.name || type == com.abrah.nightmare.three.ObjectNode.name
        val samplers = order.filter { described(it.type) && (reach == null || it.id in reach) }
        /** ⭐ A song: what is described is the Music node, and its picture is only the 512x512 waveform cover. */
        val song = samplers.lastOrNull()?.type == com.abrah.nightmare.music.MusicNode.name
        val out = mutableListOf<Pair<String, String>>()
        // ⭐ First: what makes it other than asked.
        if (!leaving) for (note in com.abrah.nightmare.canvas.ResultNotes.of(ranOn, order.map { it.id }.filter { reach == null || it in reach }))
            out += text(R.string.info_note) to com.abrah.nightmare.canvas.ResultNotes.shown(note)

        /**
         * ⭐⭐⭐ **What it COST** — and it is appended on EVERY path.
         *
         * ⚠⚠⚠ It used to be written once, at the bottom, AFTER an early
         * return taken whenever the graph reaches no sampler. So an Upscale
         * flow — a picture and an output, no sampler anywhere — showed Size and
         * Nodes and nothing else, and the ⓘ on the node that had just spent
         * eight seconds enlarging something said nothing about the eight
         * seconds. Reported twice from the phone, 2026-09-22.
         *
         * ⚠⚠ It also reports THIS node's own time, not only the samplers'.
         * `core.output` does the enlarging itself now, so the node the user
         * tapped is often the node that did the work.
         */
        fun appendTimes() {
            // ⭐ The score YuE2 wrote, to copy into the node's Score and sing again. ⚠ Not in a share's message: it is as private as the lyrics.
            if (!leaving) samplers.lastOrNull()?.let { ranOn[com.abrah.nightmare.canvas.ResultNotes.scoreMark(it.id)] }?.let { out += text(R.string.info_score) to it }
            // ⭐ Each sampler's MODEL beside its time when the chain has several (a tester, Saved #7288: a Wan clip's
            // info named no model; one sampler's Model is listed with its knobs below).
            if (samplers.size > 1) for (sampler in samplers) {
                modelOf(sampler, types)?.let { out += (text(R.string.knob_model) + " · " + com.abrah.nightmare.logNameOf(sampler.id, g, nodeTypes)) to it }
            }
            out += com.abrah.nightmare.canvas.ranOnRows(samplers.map { it.id to com.abrah.nightmare.logNameOf(it.id, g, nodeTypes) }, ranOn, text(R.string.info_ran_on), ::ranOnShown)
            if (times == null) return
            // ⚠ Per SAMPLER as well as the whole flow: on a chain the total says
            // nothing about which step was expensive. ⚠⚠ A sampler that came
            // back from the cache has no entry rather than a 0 — see [nodeMs] —
            // and is named as cached, which is the useful fact.
            for (sampler in samplers) {
                val ms = times(sampler.id)
                out += (text(R.string.info_time) + " · " + com.abrah.nightmare.logNameOf(sampler.id, g, nodeTypes)) to
                    (ms?.let { com.abrah.nightmare.canvas.formatMs(it) } ?: text(R.string.info_cached))
            }
            // ⭐ Work no sampler did, named by the work (the owner, 2026-12-24: "the info shown in results dont show time
            // for upscale"): an Output that enlarged its picture, and UltraFix. ⚠ The node asked about keeps its own row below.
            // ⚠ Nor another Output's: its upscale is not this picture's.
            val work = order.filter { (reach == null || it.id in reach) && it.id != upTo && !described(it.type) && (output == null || it.id == output || it.type != MediaOutputNode.name) }
                .mapNotNull { n -> times(n.id)?.let { ms -> infoWorkOf(n, g, ms)?.let { Triple(n, it, ms) } } }
            for ((n, label, ms) in work) {
                val named = if (work.size > 1) label + " · " + com.abrah.nightmare.logNameOf(n.id, g, nodeTypes) else label
                out += named to com.abrah.nightmare.canvas.formatMs(ms)
            }
            // ⚠ The node being asked about, when it is not one of those — an
            // auto-upscaling output, or any node that ran work of its own.
            // ⭐ Named by its work, as the rows above. ⚠⚠ An Output that enlarged nothing has no row: it only passed its
            // picture on, and "Time · output: 12ms" read as the time the output took (the owner, 2026-12-24: "time. output
            // is misleading as its usually a few ms"). The time it took is "Time · whole flow".
            val asked = upTo?.let { g.byId[it] }
            if (asked != null && samplers.none { it.id == asked.id }) times(asked.id)?.let { ms ->
                val label = infoWorkOf(asked, g, ms)
                if (label != null || asked.type != MediaOutputNode.name) {
                    out += (label ?: (text(R.string.info_time) + " · " + com.abrah.nightmare.logNameOf(asked.id, g, nodeTypes))) to com.abrah.nightmare.canvas.formatMs(ms)
                }
            }
            times(TOTAL_MS_KEY)?.let {
                out += text(R.string.info_time_whole) to com.abrah.nightmare.canvas.formatMs(it)
            }
        }

        /**
         * ⭐ GitHub #189: **which upscaler enlarged it**, from the stored flow: the model stamped at keep
         * ([MediaOutputNode.stampUpscalerModel]), as Settings names it ([UpscalerChoice.infoName]). A flow kept before
         * the stamp shows the button it asked for.
         */
        fun appendUpscaler() {
            // ⭐ What was really done, where the picture says it ([PostDone]).
            PostDone.read(ranOn[PostDone.KEY])?.let { steps -> steps.forEach { out += postRows(it) }; return }
            val node = g.nodes.firstOrNull { MediaOutputNode.autoUpscales(it) && !MediaOutputNode.takesVideo(g, it, types) && (reach == null || it.id in reach) && (output == null || it.id == output) } ?: return
            val p = MediaOutputNode.effectiveParams(node)
            val id = p[MediaOutputNode.UPSCALER].orEmpty()
            // ⚠ On the live canvas too: [graphBehind] has named it.
            val model = node.params[MediaOutputNode.UPSCALER_MODEL]
            out += text(R.string.knob_upscaler) to UpscalerChoice.infoName(getApplication(), id, model)
            p[MediaOutputNode.SCALE]?.takeIf { it.isNotBlank() }?.let { out += text(R.string.knob_upscale) to it }
            // ⭐ GitHub #235: named when it was changed, for the upscaler that reads it.
            val creativity = UpscalerChoice.creativityOf(p)
            if (creativity != UpscalerChoice.CREATIVITY && UpscalerCatalog.byId(model ?: id)?.diffusion == true) out += text(R.string.knob_creativity) to "$creativity"
        }

        /**
         * ⭐ How long the clip or song is, beside its size (the owner, 2026-12-24: "for video its shows output res but not
         * output duration"). ⚠ A song's frames are its cover's, so it says seconds only.
         */
        fun appendLength() {
            val c = clip ?: return
            // ⚠ A one-frame clip (Wan's Seconds 0) is a still: "Length: 0.0 s" says nothing true.
            if (!song && c.still) return
            out += text(R.string.info_length) to com.abrah.nightmare.canvas.clipLengthText(getApplication(), c, framesToo = !song)
        }

        val s = samplers.lastOrNull()
        if (s == null) {
            if (width > 0) out += text(R.string.results_filter_size) to "${width}x$height"
            appendLength()
            out += text(R.string.info_nodes) to g.nodes.size.toString()
            appendUpscaler()
            appendTimes()
            return out
        }
        val type = types[s.type]
        val runner = HexMossKnobs.marked(ranOn, s.id)
        val p = withRolledVariation(GpuSteps.told(HexMossKnobs.told(applyDefaults(type?.widgets.orEmpty(), s), runner), ranOn[s.id]), ranOn, s.id) + fixesOff(ranOn, s.id)
        out += text(R.string.info_node) to (type?.titleFor(s)?.localizedTitle(getApplication()) ?: s.type)
        triangles?.let { out += text(R.string.info_triangles) to java.text.NumberFormat.getIntegerInstance().format(it) }
        s.inputs["prompt"]?.node?.let { g.byId[it] }?.params?.let { HexMossKnobs.told(it, runner) }?.let { pp ->
            // ⭐ A row of its own (audit CK-B1), so the prompt that goes back to a flow is the one that was typed.
            fixed[s.id]?.let { out += text(R.string.info_fixed_prompt) to it }
            pp["prompt"]?.takeIf { it.isNotBlank() }?.let { out += text(R.string.transfer_prompt) to it }
            // ⚠ What did not read one lists none, nor offers it to Use.
            if (!NegativePrompt.neverReads(s)) pp["negative"]?.takeIf { it.isNotBlank() }?.let { out += text(R.string.transfer_negative) to it }
        }
        // ⭐⭐ Which knobs are listed and how they read: [InfoKnobs] (the owner, 2026-12-24: a setting that was not applied
        // is left out, not shown as "false"). ⚠ A knob for a picture that is not wired did nothing, so it is not listed
        // either (a tester, 2026-10-22: "Denoise: 0.65" on every Text to image, "why is this fixed and unadjustable?").
        // ⚠ The frame past the photo: an inpaint's outpaint, an edit's padding.
        val padded = CropGeometry.photoInFrame(
            p["x"]?.toFloatOrNull() ?: 0f, p["y"]?.toFloatOrNull() ?: 0f,
            p["w"]?.toFloatOrNull() ?: 1f, p["h"]?.toFloatOrNull() ?: 1f,
        ) != null
        val facts = InfoKnobs.Facts(
            image = s.inputs["image"] != null,
            reference = s.inputs["reference"] != null,
            // ⚠⚠ Every way the inpaint run masks ([SdSampler]'s "nothing masked" check), not only painting: an outpaint
            // with nothing painted lost its Only masked, Stitch, Grow and Feather rows. ⚠ A cleared mask is "~0.02,0",
            // not blank, so it is decoded: an empty one is no mask.
            mask = s.type in INPAINT_TYPES && (
                s.inputs[SdSampler.MASK_PORT] != null ||
                    !p[SdSampler.MASK_IMAGE].isNullOrBlank() ||
                    MaskNode.opsOf(s.type, s.params)?.let { !MaskState.decode(it).isEmpty } == true ||
                    AddObjects.of(p).isNotEmpty() ||
                    MossLayout.read(p[MossLayout.PARAM]).boxes.isNotEmpty() ||
                    padded
                ),
            objects = AddObjects.decode(p[AddObjects.PARAM]).isNotEmpty(),
            padHidden = padRuleOf(s).hidesPadChoice,
            padded = padded,
            colours = com.abrah.nightmare.npu.WanParts.mark(s.id) in ranOn,
            wentOn = ranOn[com.abrah.nightmare.npu.WanParts.mark(s.id)] == com.abrah.nightmare.npu.WanParts.WENT_ON,
            // ⚠ A feature the Swap model's conversion dropped is ignored by the render ([SdSampler]'s swapInputs).
            readyPose = com.abrah.nightmare.canvas.readyPoseOf(s.inputs[SdSampler.CONTROL]?.node?.let { g.byId[it] }?.params?.get("uri").orEmpty()) != null,
            maskPose = com.abrah.nightmare.AnimaPose.on(s),
            inpaintFix = InpaintFix.mark(s.id) in ranOn,
            features = (type as? SdSampler)?.takeIf { it.family == Family.SD15_SWAP || it.family == Family.SDXL_SWAP }
                ?.let { t -> ModelCatalog.byId(p["model"].orEmpty())?.featureSet ?: ModelFeatures.defaultFor(t.family) },
        )
        for (w in type?.widgets.orEmpty()) {
            if (w.name in InfoKnobs.NEVER) continue
            // ⚠ Nor a picked file's address ([com.abrah.nightmare.canvas.sourceParams]): a song's Cover is named by its file on
            // this phone, and not at all in a share's message ([leaving]).
            if (w.name in com.abrah.nightmare.canvas.sourceParams(s) && (leaving || w.name != com.abrah.nightmare.music.MusicNode.COVER)) continue
            // ⚠ A SnapRef row its render did not read ([SnapRef.unread]): no reference wired, or a model without one.
            if (SnapRef.unread(s, w.name)) continue
            // ⭐ A song lists only what its page shows for its model ([com.abrah.nightmare.music.MusicNode.unusedKnobs]):
            // no Tempo or Key for YuE2, no Planner or LoRAs for ACE-Music V1 Flash, a Score and Cover for YuE2 only.
            if (song && com.abrah.nightmare.canvas.hiddenKnob(s, w.name)) continue
            // ⭐ A number the run cut into its range reads as what ran, as on its slider ([Widget.cutsPastMax]).
            val v = (p[w.name] ?: continue).let { v -> if (!w.cutsPastMax) v else v.toDoubleOrNull()?.coerceIn(w.min!!, w.max!!)?.toInt()?.toString() ?: v }
            when (w.name) {
                // ⚠ Music's `model` is turbo / xl / yue2 / flash, not a catalogue id: [modelOf] names the model.
                "model" -> if (samplers.size == 1) out += text(R.string.knob_model) to (modelOf(s, types) ?: v)
                // ⚠ The ROLLED seed: the param is 0 ("new every Run") on most flows. ⚠ A song's rolled seed is not kept, and
                // "Seed: 0" would be a number that never made it: no row.
                "seed" -> (if (v == "0") rolled(s.id) ?: v.takeIf { !song } else v)?.let { out += text(R.string.knob_seed) to it }
                MaskNode.OPS -> {
                    val m = MaskState.decode(v)
                    if (!m.isEmpty) {
                        val taps = m.ops.count { it is MaskOp.Tap }
                        // ⚠ Strokes only: erasing, inverting, a named pick and the subject are neither. A mask of those alone is "on".
                        val strokes = m.ops.count { it is MaskOp.Stroke }
                        out += text(R.string.palette_node_mask) to
                            if (strokes + taps == 0) text(R.string.info_on) else text(R.string.info_mask_ops, strokes, taps)
                    }
                }
                SnapRef.TAKES -> out += w.name.knobLabel(getApplication()) to text(if (v == SnapRef.STYLE) R.string.snapref_takes_style else R.string.snapref_takes_character)
                else -> when (val r = InfoKnobs.row(w, v, p, facts)) {
                    InfoKnobs.Row.Omit -> null
                    // ⭐ A switch in words, in the person's language: never "true" or "false".
                    is InfoKnobs.Row.Switch -> text(when {
                        !r.on -> R.string.info_off
                        w.name == OwnBody.PARAM && OwnBody.mark(s.id) in ranOn -> R.string.info_on_plain_figure
                        else -> R.string.info_on
                    })
                    is InfoKnobs.Row.Value -> if (song) musicKnobValue(w.name, r.text, p) else com.abrah.nightmare.canvas.choiceWord(w.name, r.text, getApplication())
                }?.takeIf { it.isNotBlank() }?.let {
                    // ⚠ The Cover has no knob label (the page draws it as its song picker, titled "Cover (YuE2)"): that title,
                    // in the person's language, not the English fallback "Cover".
                    val label = if (song && w.name == com.abrah.nightmare.music.MusicNode.COVER) text(R.string.music_cover_title)
                        else w.name.knobLabel(getApplication())
                    out += label to it
                }
            }
            if (w.name == "steps") FinishNow.read(ranOn, s.id)?.let { (at, of) ->
                out += text(R.string.info_finished_early) to text(R.string.info_finished_step, at, of)
            }
        }
        // ⭐ A 3D object's other pictures, by their sides: those it was made from, not those wired now.
        ranOn[com.abrah.nightmare.three.ObjectNode.sidesMark(s.id)]?.split(',')?.mapNotNull { com.abrah.nightmare.three.ObjectNode.side(it)?.title }?.takeIf { it.isNotEmpty() }?.let { names ->
            out += text(R.string.object_sides) to names.joinToString(", ") { text(it) }
        }
        // ⭐ The Output's repainting of a 3D object: what was painted, not what was asked for.
        if (s.type == com.abrah.nightmare.three.ObjectNode.name) g.nodes.filter { it.type == MediaOutputNode.name && it.inputs["media"]?.node == s.id }
            .firstNotNullOfOrNull { ranOn[com.abrah.nightmare.three.ObjectNode.paintedMark(it.id)] }?.split('/')?.takeIf { it.size == 2 }?.let { (n, of) ->
                out += text(R.string.info_repainted) to text(R.string.info_repainted_views, n, of)
            }
        // ⚠ A video node has no `model` knob (the node IS the model), so the loop above never named it.
        ranOn[PoseWords.mark(s.id)]?.let { out += text(R.string.info_words_added) to it }
        if (samplers.size == 1 && type?.widgets.orEmpty().none { it.name == "model" }) modelOf(s, types)?.let { out += text(R.string.knob_model) to it }
        // ⚠ A song's picture is its 512x512 waveform cover: a size that says nothing about the song. Its Length does.
        if (width > 0 && !song && s.type != com.abrah.nightmare.three.ObjectNode.name) out += text(R.string.palette_node_output) to "${width}x$height"
        appendLength()
        appendUpscaler()
        appendTimes()
        if (samplers.size > 1) out += text(R.string.info_samplers) to samplers.size.toString()
        return out
    }

    /** ⭐ A fix that redrew nothing is not listed, nor its settings: sampler [id]'s, switched off as they are read. */
    private fun fixesOff(ranOn: Map<String, String>, id: String): Map<String, String> =
        ranOn[com.abrah.nightmare.detail.Detailer.leftMark(id)].orEmpty().split(',').filter { it.isNotEmpty() }.associateWith { "false" }

    /** ⭐ The Info rows of one step of [PostDone], under the names the Output's settings have. */
    private fun postRows(step: PostDone.Step): List<Pair<String, String>> {
        val ctx = getApplication<Application>()
        val on = text(R.string.info_on)
        return when (step) {
            is PostDone.Step.Upscale -> listOfNotNull(
                text(R.string.knob_upscaler) to UpscalerChoice.infoName(ctx, step.upscaler.removePrefix(PostDone.BUTTON), step.upscaler.takeUnless { it.startsWith(PostDone.BUTTON) }),
                text(R.string.knob_upscale) to "${step.scale}x", step.creativity?.let { text(R.string.knob_creativity) to "$it" },
            )
            PostDone.Step.AutoColour -> listOf(MediaOutputNode.AUTO_COLOR.knobLabel(ctx) to on)
            is PostDone.Step.Adjust -> listOf(MediaOutputNode.ADJUST.knobLabel(ctx) to
                step.by.entries.joinToString(", ") { (k, v) -> k.knobLabel(ctx) + " " + String.format(java.util.Locale.ROOT, "%+.2f", v) })
            PostDone.Step.Face -> listOf(text(R.string.face_edit_title) to on)
            PostDone.Step.UltraFix -> listOf(text(R.string.ultrafix_title) to on)
        }
    }

    /** ⭐ A kept "Ran on" as drawn. ⚠ Exact matches of [BackendProcess.routeWhere]'s words; files keep those, and NPU, GPU, CPU stay. */
    private fun ranOnShown(kept: String): String = when (kept) {
        "CPU (this GPU would not start)" -> text(R.string.info_ran_cpu_no_gpu)
        "NPU (HexAnima's 8 Gen 1 kernels)" -> text(R.string.info_ran_hexanima)
        "NPU without HMX" -> text(R.string.info_ran_no_hmx)
        else -> kept
    }

    /**
     * ⭐ How a song's Info writes its knob [name]'s value [v] ([p]: the node's params with defaults): the steps that RAN
     * when 0 asks for the model's own ([com.abrah.nightmare.music.MusicAudio.stepsFor]), the Cover song's file name, not
     * its content URI. Every other value as the page holds it.
     */
    private fun musicKnobValue(name: String, v: String, p: Map<String, String>): String {
        val m = com.abrah.nightmare.music.MusicNode
        return when (name) {
            m.STEPS -> com.abrah.nightmare.music.MusicAudio.stepsFor(
                v.toDoubleOrNull()?.toInt(), m.isYue(p[m.MODEL]), m.isFlash(p[m.MODEL]),
            ).toString()
            m.COVER -> v.takeIf { it.isNotBlank() }?.let {
                runCatching { android.net.Uri.parse(it).lastPathSegment }.getOrNull()?.substringAfterLast('/')?.ifBlank { null } ?: it
            }.orEmpty()
            else -> v
        }
    }

    /**
     * ⭐ The Info label of the work [n] did that no sampler did, in [ms], or null: "Time · upscale", "Time · UltraFix".
     * ⚠ An upscale under [PASS_THROUGH_MS] enlarged nothing: the picture was passed on (too large, refused), or the item
     * was kept before 2026-12-24, when an upscale tried after the Run left the Run's few ms of pass-through as its time.
     */
    private fun infoWorkOf(n: Node, g: Graph, ms: Long): String? = when {
        // ⚠ A clip is passed through untouched, its Upscale box dimmed, whatever the box says ([MediaOutputNode.UPSCALE]).
        MediaOutputNode.autoUpscales(n) && !MediaOutputNode.takesVideo(g, n, nodeTypes) ->
            text(R.string.info_time_upscale).takeIf { ms >= PASS_THROUGH_MS }
        n.params[com.abrah.nightmare.three.ObjectNode.REPAINT] == "true" && MediaOutputNode.takesObject(g, n) ->
            text(R.string.info_time_repaint).takeIf { ms >= PASS_THROUGH_MS }
        com.abrah.nightmare.three.ObjectNode.details(n) && MediaOutputNode.takesObject(g, n) ->
            text(R.string.info_time_details).takeIf { ms >= PASS_THROUGH_MS }
        // ⭐ The retired Upscale node, in a flow kept before the Output enlarged: the same work.
        n.type == UpscaleNode.name -> text(R.string.info_time_upscale).takeIf { ms >= PASS_THROUGH_MS }
        n.id == ULTRAFIX_NODE && n.type == "core.image" && g.nodes.size == 1 -> text(R.string.info_time_ultrafix)
        else -> null
    }

    // ---- what made a picture, written into it (GitHub #106) -----------------
    /**
     * ⭐⭐ Pictures back into Results from their own files (GitHub #106: "a user upgrades their phone and the transferred
     * image will still be recognized"). Each PNG's `nightmare` chunk ([PngInfo]) holds its flow, seed, model, size,
     * times and the moment it was made, so it comes back as the result it was, flow and Info included. A picture
     * without the chunk is skipped and counted.
     */
    fun importResultPictures(uris: List<android.net.Uri>) {
        if (uris.isEmpty()) return
        val ctx = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            var ok = 0
            var lost: Throwable? = null
            val foreign = mutableListOf<String>()
            for (uri in uris) runCatching {
                val unreadable = { throw java.io.IOException(text(R.string.run_picture_unreadable)) }
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: unreadable()
                val chunks = PngInfo.read(bytes.inputStream())
                val j = chunks[PngInfo.NIGHTMARE]?.let { org.json.JSONObject(it) } ?: run {
                    // ⭐ GitHub #140: a ComfyUI or A1111 picture comes in too, as the Text to image flow its values make
                    // ([pictureParamsFlow], the Flows import's own), so Reopen opens it with them.
                    val r = com.abrah.nightmare.canvas.PictureParams.of(chunks) ?: return@runCatching
                    val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: unreadable()
                    results.keep(bmp, null, pictureParamsFlow(r), nodeTypes, seed = r.seed, model = r.model, prompt = r.prompt,
                        ranOn = mapOf(com.abrah.nightmare.canvas.ResultNotes.says(r.model)))
                    foreign += pictureParamsLine(r)
                    bmp.recycle()
                    ok++
                    return@runCatching
                }
                val loaded = com.abrah.nightmare.canvas.workflowFromJson(j.getString("flow"))
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: unreadable()
                val times = j.optJSONObject("times")?.let { t -> t.keys().asSequence().associateWith { k -> t.optLong(k) } }.orEmpty()
                fun str(k: String) = j.optString(k).takeIf { !j.isNull(k) && it.isNotBlank() }
                results.keep(
                    bmp, null, loaded.workflow, nodeTypes,
                    seed = str("seed"), model = str("model"), prompt = str("prompt"),
                    batchLabel = j.optString("batchLabel"), times = times,
                    savedAt = j.optLong("savedAt").takeIf { it > 0 },
                    version = str("version"),
                    ranOn = j.optJSONObject("ranOn")?.let { t -> t.keys().asSequence().associateWith { k -> t.optString(k) } }.orEmpty(),
                    fixedPrompts = j.optJSONObject("fixedPrompts")?.let { t -> t.keys().asSequence().associateWith { k -> t.optString(k) } }.orEmpty(),
                )
                bmp.recycle()
                ok++
            }.onFailure { android.util.Log.w("PngInfo", "import skipped: $it"); ErrorReport.record(it); lost = it }
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                refreshResults()
                val said = text(R.string.results_imported, ok, uris.size)
                lost?.let { failed("import", said + "\n" + (it.message ?: it.javaClass.simpleName)) } ?: run { worked("import"); toast(said) }
                // ⭐ As Flows says it. ⚠ One toast at most: of several pictures the run log has each, and their Info the model.
                foreign.forEach { say(it) }
                foreign.singleOrNull()?.let { toast(it) }
            }
        }
    }


    /**
     * ⭐⭐ [PngInfo] for a picture [g] made, or null when the switch is off ([Prefs.pngInfo]) or nothing can be said.
     * The LAST sampler feeding [upTo] (the whole graph when null) is the one described, as [detailsOfGraph] does.
     * ⚠ Never throws: a save or a share must not fail because its description could not be written.
     */
    internal fun pngInfoOf(
        workflow: com.abrah.nightmare.canvas.Workflow,
        view: com.abrah.nightmare.canvas.SavedView?,
        upTo: String?,
        width: Int,
        height: Int,
        times: Map<String, Long>,
        savedAt: Long,
        batchLabel: String,
        /** ⭐ The version that MADE the picture (GitHub #180), not the one saving it; null = not known, and left out. */
        version: String?,
        ranOn: Map<String, String> = emptyMap(),
        fixed: Map<String, String> = emptyMap(),
        /** ⭐ The item in Results it is, null for a picture on the canvas. */
        item: com.abrah.nightmare.canvas.Result? = null,
        rolled: (String) -> String?,
    ): PngInfo.Info? {
        if (!Prefs.pngInfo) return null
        return runCatching {
            val g = workflow.graph
            val types = typesFor(g)
            val order = (topoSort(g) as? Order.Ok)?.nodes ?: g.nodes
            val reach: Set<String>? = upTo?.let { start ->
                val acc = mutableSetOf<String>()
                val pending = ArrayDeque(listOf(start))
                while (pending.isNotEmpty()) {
                    val id = pending.removeFirst()
                    if (!acc.add(id)) continue
                    g.byId[id]?.inputs?.values?.forEach { pending.addLast(it.node) }
                }
                acc
            }
            val s = order.lastOrNull { isSampler(it.type) && (reach == null || it.id in reach) }
            val type = s?.let { types[it.type] }
            val runner = s != null && HexMossKnobs.marked(ranOn, s.id)
            val p = HexMossKnobs.told(s?.let { withRolledVariation(applyDefaults(type?.widgets.orEmpty(), it), ranOn, it.id) + fixesOff(ranOn, it.id) }.orEmpty(), runner).let { GpuSteps.told(it, s?.let { n -> ranOn[n.id] }) }
            val promptNode = s?.inputs?.get("prompt")?.node?.let { g.byId[it] }
            // ⭐ No sampler: a picture edited from Results, whose item says what drew it.
            val edited = item?.takeIf { s == null && it.prompt != null }
            val prompt = promptNode?.params?.get("prompt") ?: edited?.prompt.orEmpty()
            val negative = if (runner || (s != null && NegativePrompt.neverReads(s))) "" else promptNode?.params?.get("negative").orEmpty()
            val seed = s?.let { n -> p["seed"]?.takeIf { it != "0" && it.isNotBlank() } ?: rolled(n.id) } ?: edited?.seed
            val made = item?.let { com.abrah.nightmare.canvas.ResultNotes.madeWith(it) } ?: com.abrah.nightmare.canvas.ResultNotes.madeWith(ranOn)
            val model = if (made != null) made.takeIf { it.isNotEmpty() } else s?.let { modelOf(it, types) } ?: edited?.model
            val fields = mutableListOf<Pair<String, String>>()
            p["steps"]?.let { fields += "Steps" to it }
            s?.let { FinishNow.read(ranOn, it.id) }?.let { (at, of) -> fields += "Finished early" to "step $at of $of" }
            s?.let { ranOn[PoseWords.mark(it.id)] }?.let { fields += "Added to the prompt" to it }
            p["scheduler"]?.takeIf { it.isNotBlank() }?.let { v ->
                val (base, sfx) = ModelCatalog.splitScheduler(v)
                fields += "Sampler" to ModelCatalog.samplerName(base)
                ModelCatalog.DIT_SCHEDULES.firstOrNull { it.first == sfx && sfx.isNotEmpty() }?.let { fields += "Schedule type" to it.second }
            }
            p["cfg"]?.let { fields += "CFG scale" to it }
            seed?.let { fields += "Seed" to it }
            if (width > 0) fields += "Size" to "${width}x$height"
            model?.let { fields += "Model" to it }
            if (s?.inputs?.get("image") != null) p["denoise"]?.let { fields += "Denoising strength" to it }
            p[SdSampler.LORAS]?.takeIf { it.isNotBlank() }?.let { fields += "Lora" to it }
            // ⭐ Every other knob the person changed (Fix faces and its strength, Hires fix...), in the inspector's words.
            val said = setOf("steps", "scheduler", "cfg", "seed", "model", "denoise", SdSampler.LORAS, "x", "y", "w", "h",
                "width", "height", MaskNode.OPS, CropNode.LOCKED,
                SdSampler.REF_X, SdSampler.REF_Y, SdSampler.REF_W, SdSampler.REF_H, SdSampler.REF_MAX)
            val files = s?.let { com.abrah.nightmare.canvas.sourceParams(it) }.orEmpty()
            // ⚠ In English: other programs read these keys, and a Japanese phone wrote Japanese ones.
            val english = AppLanguage.english(getApplication())
            for (w in type?.widgets.orEmpty()) {
                if (w.name in said || w.name in files || s != null && SnapRef.unread(s, w.name)) continue
                val v = p[w.name]?.takeIf { it.isNotBlank() && it != w.default && it.length <= 200 } ?: continue
                fields += w.name.knobLabel(english) to v
            }
            times[TOTAL_MS_KEY]?.let { fields += "Time taken" to com.abrah.nightmare.canvas.formatMs(it) }
            s?.let { ranOn[it.id] }?.let { fields += "Ran on" to it }
            // ⚠ Only what the picture says of itself: made on another phone, or before this was kept, it says neither.
            ranOn[com.abrah.nightmare.canvas.ResultNotes.DEVICE]?.let { fields += "Device" to it }
            ranOn[com.abrah.nightmare.canvas.ResultNotes.CHIP]?.let { fields += "Chip" to it }
            fields += "Date" to java.time.Instant.ofEpochMilli(savedAt).atZone(java.time.ZoneId.systemDefault())
                .toLocalDateTime().withNano(0).toString()
            version?.let { fields += "Version" to "Nightmare $it" }
            val json = org.json.JSONObject()
                .put("app", "Nightmare")
                .put("format", 1)
                .apply { version?.let { put("version", it) } }
                .put("savedAt", savedAt)
                .put("seed", seed ?: org.json.JSONObject.NULL)
                .put("model", model ?: org.json.JSONObject.NULL)
                .put("prompt", prompt)
                .put("width", width)
                .put("height", height)
                .put("batchLabel", batchLabel)
                .put("times", org.json.JSONObject(times.mapValues { it.value }))
                .put("ranOn", org.json.JSONObject(ranOn as Map<*, *>))
                .put("fixedPrompts", org.json.JSONObject(fixed as Map<*, *>))
                // ⚠ Without the source files' addresses ([com.abrah.nightmare.canvas.withoutSources]): this goes out with the picture.
                .put("flow", workflow.toSharedJson(nodeTypes, view))
            // ⭐ The text every other app reads: what was rendered, the fixed prompt first.
            PngInfo.Info(PngInfo.a1111(PromptPrefix.join((s?.let { fixed[it.id] } ?: edited?.fixedPrompts?.values?.firstOrNull()).orEmpty(), prompt), negative, fields), json.toString())
        }.onFailure { android.util.Log.w("PngInfo", "no info for a picture: $it") }.getOrNull()
    }

    /** ⭐ [pngInfoOf] for a kept result, from its own stored flow. */
    internal fun resultPngInfo(id: String, always: Boolean = false): PngInfo.Info? {
        if (!Prefs.pngInfo && !always) return null
        val r = kept.firstOrNull { it.id == id } ?: return null
        val loaded = results.flow(id) ?: return null
        return pngInfoOf(loaded.workflow, loaded.view, null, r.width, r.height, r.times, r.savedAt, r.batchLabel,
            results.madeBy(r), r.ranOn, r.fixedPrompts, r) { r.seed }
    }

    /**
     * ⭐ [pngInfoOf] for a picture on the canvas, described from the node that shows it. Main thread.
     * ⚠⚠ From the flow that MADE it ([flowBehind]), as a keep is (GitHub #119). It read the canvas: a prompt, seed or
     * LoRA changed after the Run went into the saved or shared file as that picture's, and so did the flow a person
     * opening the file gets.
     */
    internal fun canvasPngInfo(imageId: String, always: Boolean = false): PngInfo.Info? {
        if (!Prefs.pngInfo && !always) return null
        val nodeId = canvas.rendered.entries.firstOrNull { it.value == imageId }?.key
            ?: canvas.previews.entries.firstOrNull { it.value.first == imageId }?.key
        val flow = flowBehind(imageId, nodeId)
        val g = flow.graph
        val bmp = ops.images.get(imageId)
        // ⭐ "Time taken" is Info's whole flow: with an upscale tried after the Run, once ([shownTimes]).
        val look = upscaledLook(nodeId, imageId)
        val took = tookOf(nodeId, imageId)
        val times = lookTimes(took.times, nodeId, look)
        return pngInfoOf(flow, canvas.savedView, nodeId, bmp?.width ?: 0, bmp?.height ?: 0, times,
            System.currentTimeMillis(), "", BuildConfig.VERSION_NAME, took.ranOn, fixedFor(imageId, g)) { id -> seedOf(g, id, nodeId, imageId) }
    }

    /** ⭐ The model a sampler runs: its `model` knob, or for a video node the node type itself (Saved #7288). */
    private fun modelOf(n: Node, types: Map<String, NodeType>): String? {
        val type = types[n.type]
        // ⚠ Music's `model` knob is turbo / xl / yue2, not a catalogue id: name the model, not the knob value.
        if (n.type == com.abrah.nightmare.music.MusicNode.name) {
            val m = com.abrah.nightmare.music.MusicModel
            val id = applyDefaults(type?.widgets.orEmpty(), n)[com.abrah.nightmare.music.MusicNode.MODEL]
            return when (id) {
                com.abrah.nightmare.music.MusicNode.XL -> m.XL_LABEL
                com.abrah.nightmare.music.MusicNode.YUE -> m.YUE_LABEL
                com.abrah.nightmare.music.MusicNode.FLASH -> m.FLASH_LABEL
                null, com.abrah.nightmare.music.MusicNode.TURBO -> m.LABEL
                else -> com.abrah.nightmare.music.MusicNode.modelLabel(id)
            }
        }
        if (n.type == com.abrah.nightmare.three.ObjectNode.name) return com.abrah.nightmare.three.ObjectNode.modelLabel(n.params["model"])
        applyDefaults(type?.widgets.orEmpty(), n)["model"]?.takeIf { it.isNotBlank() }?.let { return ModelCatalog.byId(it)?.label ?: it }
        val app = getApplication<Application>()
        return when (n.type) {
            com.abrah.nightmare.npu.WanVideoNode.name -> app.getString(R.string.video_model_wan)
            com.abrah.nightmare.npu.WanA14Node.name -> app.getString(R.string.video_model_wan14)
            com.abrah.nightmare.npu.WanNsfw13Node.name -> app.getString(R.string.video_model_nsfw13)
            com.abrah.nightmare.npu.H3Node.name -> app.getString(R.string.video_model_h3)
            "nd.sample" -> app.getString(R.string.video_model_neodragon)
            else -> type?.paletteName?.takeIf { n.type in VIDEO_SAMPLER_TYPES }
        }
    }

    /** ⭐ Star the selection, or un-star it when every one already is. */
    fun starSelectedResults() {
        val ids = expandSelection(selectedResults)
        val sel = kept.filter { it.id in ids }
        if (sel.isEmpty()) return
        val on = !sel.all { it.favourite }
        sel.filter { it.favourite != on }.forEach { toggleResultFavourite(it) }
    }

    /**
     * ⭐ Share a History selection (or one) as its pictures/clips, or as the
     * flows that made them — the popup's two choices (2026-09-17).
     */
    fun shareResults(ids: Collection<String>, asFlow: Boolean) {
        val ctx = getApplication<Application>()
        val list = expandSelection(ids.toSet()).toList()
        shareOffMain {
            if (asFlow) {
                com.abrah.nightmare.Share.many(ctx, list.mapNotNull { id ->
                    val loaded = results.flow(id) ?: return@mapNotNull null
                    val json = loaded.workflow.toSharedJson(nodeTypes, loaded.view)
                    (resultFlowName(id) + ".json") to { f: java.io.File -> f.writeText(json) }
                }, "application/json", ctx.resources.getQuantityString(R.plurals.results_share_workflows, list.size, list.size))
            } else {
                val entries = list.mapNotNull { id ->
                    keptClip(id)?.let { clip ->
                        return@mapNotNull ("nightmare-$id." + clip.extension) to { f: java.io.File -> clip.copyTo(f, overwrite = true); Unit }
                    }
                    val png = results.imageFile(id).takeIf { it.isFile } ?: return@mapNotNull null
                    // ⭐ GitHub #106: with what made it, as a single share and a gallery save are.
                    val info = resultPngInfo(id)
                    ("nightmare-$id.png") to { f: java.io.File ->
                        val credited = creditedOrNull(png.readBytes())
                        PngInfo.wrap(f.outputStream(), info).use { out ->
                            if (credited != null) credited.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                            else png.inputStream().use { it.copyTo(out) }
                        }
                        Unit
                    }
                }
                val mime = when {
                    entries.all { it.first.endsWith(".png") } -> "image/png"
                    entries.all { it.first.endsWith(".mp4") } -> "video/mp4"
                    entries.all { it.first.endsWith(".glb") } -> com.abrah.nightmare.three.GLB_MIME
                    else -> "*/*"
                }
                // ⭐ The pictures' Info as the message ([shareTextFor]); several are told apart by a blank line.
                val text = list.mapNotNull { shareTextFor(it) }
                    .joinToString("\n\n").ifBlank { null }
                com.abrah.nightmare.Share.many(ctx, entries, mime, ctx.getString(R.string.err_share), text)
            }
            null
        }
    }

    fun viewResult(r: com.abrah.nightmare.canvas.Result, shown: List<com.abrah.nightmare.canvas.Result>? = null) {
        // ⭐ Kept: the fullscreen viewer has broken twice with nothing in any log
        // (`ResultsFullscreenTest`). `logcat -s NmViewer` says open/close and WHO closed.
        android.util.Log.i("NmViewer", "open ${r.id}")
        viewingResult = r
        viewingResultImage = null
        viewingResultDetails = emptyList()
        // ⭐ EVERY kept picture, in the grid's order (a series in its own order, where its tile sits), so a swipe
        // runs on past the end of a series (a tester, Saved #7304: it stopped there and sent him back to the grid).
        // ⭐ …or the list the Results grid shows, Favourites and the filter applied (GitHub #137).
        val set = (shown ?: keptGroups.flatMap { it.items }).ifEmpty { listOf(r) }
        viewingSet = set
        viewingIndex = set.indexOfFirst { it.id == r.id }.coerceAtLeast(0)
        // ⚠⚠ Off the main thread: `full()` decodes a PNG and `details()` reads
        // and parses the stored workflow JSON, both file I/O, both used to run
        // synchronously on the tap that opens this viewer.
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val bmp = runCatching { results.full(r.id)?.asImageBitmap() }.getOrNull()
            val details = runCatching { results.details(r.id) }.getOrDefault(emptyList())
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                // ⚠ Only if still looking at the same result — a fast tap
                // through several pictures must not let a slow earlier decode
                // land on top of the one the user is now looking at.
                if (viewingResult?.id == r.id) {
                    viewingResultImage = bmp
                    viewingResultDetails = details
                }
            }
        }
    }

    fun closeResult() {
        if (viewingResult != null) android.util.Log.i(
            "NmViewer",
            "close by " + Throwable().stackTrace.drop(1).take(4).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" },
        )
        viewingResult = null
        viewingResultImage = null
        viewingResultDetails = emptyList()
    }

    fun deleteResult(id: String) {
        // ⚠ No close here: [showResults] drops the id from the viewer's set and
        // closes it only when nothing is left (it used to close only for the picture
        // the viewer OPENED on, so a swiped-to picture stayed up after its delete).
        dropResults(listOf(id))
        say("forgot that one")
    }

    /**
     * node id -> the signature of the free sub-graph that produced its preview.
     *
     * ⚠⚠ What makes [refreshPreviews] idempotent. Without it the only test
     * available is "does this node already have a picture", and that answer is
     * wrong in both directions: a `load_image` pointed at a new photo keeps the
     * old one forever, and a node with no picture is re-attempted on every
     * keystroke. ⚠ Recorded BEFORE the run, not after, so a graph that fails --
     * a blank `uri`, a plugin that throws -- is not retried until something
     * about it changes. The alternative is a failing sub-graph re-run every time
     * the user touches anything, each one logging.
     */
    private val previewSigs get() = desk.previewSigs

    /** The pending preview resolve. ⚠ At most one: see [refreshPreviews]. */
    private var previewJob: kotlinx.coroutines.Job?
        get() = desk.previewJob
        set(v) { desk.previewJob = v }

    /**
     * ⭐⭐ Every picture the graph can make WITHOUT the NPU, made now.
     *
     * ⚠⚠ This is what "the canvas shows you what you are doing" costs, and it
     * replaces a narrower thing that resolved only an interactive node's input
     * when its sheet opened. Two reports from the phone, 2026-09-09, were the
     * same missing half: a photo chosen on `load_image` showed nothing until
     * Run, and the cropper's own node kept its pre-crop picture while the
     * framing view above it was already correct. Both nodes are app-side and
     * cost milliseconds; there was never a reason to wait for a render.
     *
     * ⚠ DEBOUNCED, and the debounce is load-bearing rather than polite. An
     * interactive widget writes params per pointer event, so an undebounced
     * resolve would decode the source photo on every frame of a crop drag --
     * `load_image` is not cacheable, by design, because the file behind a URI
     * can change. Cancelling and relaunching means the work starts only once the
     * finger stops.
     *
     * ⚠ ONE run for the whole set, not one per node. The cropper and the
     * `load_image` feeding it share an ancestry, and resolving them separately
     * decodes the same photo twice.
     *
     * ⚠ Nothing is ever CLEARED here. A preview may be there from an earlier
     * Run, and taking it away because a re-resolve failed would remove a picture
     * the user is working against.
     */
    fun refreshPreviews() {
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            kotlinx.coroutines.delay(PREVIEW_DEBOUNCE_MS)
            // ⚠⚠ Never beside a render: a preview runs the SAME executor, so its
            // `finally` (the Residency release, VideoRunner.releaseAll) stopped the
            // backend or freed the video contexts mid-render, and two runs entered the
            // one JS runtime from two threads. It waits instead; a newer edit cancels
            // this wait like it cancels the debounce.
            while (busy || RunLock.heldBy != null) kotlinx.coroutines.delay(400)
            try {
                resolvePreviews(previewTargets(canvas.workflow.graph, typesFor(canvas.workflow.graph)))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                // ⚠⚠ Swallowed to the LOG, never to the process. Nothing here
                // was asked for out loud -- the user picked a photo, they did
                // not press Run -- so a plugin that throws, or a `nodeTypes`
                // that cannot build its JS engine, must not take the app down
                // on a background thread with the canvas still on screen. This
                // project has already lost the process twice that way
                // (`say`'s log trim, the autosave race), both reached through
                // the cropper. ⚠ Throwable, not Exception: UnsatisfiedLinkError
                // from a missing native library is an Error.
                say("preview failed. ${e.javaClass.simpleName}: ${e.message}", bad = true)
            }
        }
    }

    /**
     * Run the free ancestry of [ids] once and attach whatever images come out.
     *
     * ⚠ A node whose signature has not moved is skipped, so this is cheap to
     * call often; a node that needs the backend is skipped by [freeAncestry].
     */
    /**
     * ⭐⭐⭐ What a SAMPLER shows on the canvas: **the framed picture going IN**.
     *
     * Asked for 2026-09-15 — *"in i2i, show the cropped area as preview for the
     * sample node."* The sampler stopped drawing its render earlier the same
     * day ([NodeType.showsResult]), which left it blank; but a sampler with a
     * photo wired is holding a framing decision, and that IS worth seeing
     * without opening the node.
     *
     * ⚠⚠ The INPUT, never the result — the render still belongs to
     * `core.output` alone, so nothing here changes what a Run displays.
     *
     * ⚠ Free: [CropNode.render] is the same app-side draw the framing view
     * does, on a picture already in the store because the node upstream
     * previewed it.
     */
    /**
     * ⭐⭐⭐ What a SAMPLER shows on the canvas: **the framed picture going IN**,
     * with the mask over it on an inpaint node.
     *
     * Asked for 2026-09-15 — *"show the cropped area as preview for the sample
     * node… it should show instantly the moment I add an image"*, and for
     * inpaint *"node should show mask overlaid onto cropped img, same as the
     * editor view"*. The sampler stopped drawing its RENDER
     * ([NodeType.showsResult]), which left it blank; but a sampler holding a
     * framing and a painting is holding two decisions worth seeing without
     * opening it.
     *
     * ⚠⚠ The INPUT, never the result — a render still appears on `core.output`
     * alone, so nothing here changes what a Run displays.
     *
     * ⚠ Free: the same app-side draws the two editors do, on a picture already
     * in the store because the node upstream previewed it.
     */
    private fun applyFramedPreviews() {
        // ⭐ First: a sampler waiting on a new photo is fitted to it, so the
        // preview below is drawn from the fitted framing, not the old one.
        applyPendingAutoFrames()
        val graph = canvas.workflow.graph
        val parseEpoch = com.abrah.nightmare.segment.Parser.epoch
        val tapEpoch = com.abrah.nightmare.segment.Segmenter.epoch
        for (n in graph.nodes) {
            if (n.type !in com.abrah.nightmare.FRAMING_TYPES) continue
            val srcId = canvas.pictureInto(n.id, nodeTypes) ?: continue
            val src = ops.images.get(srcId) ?: continue
            val stored = com.abrah.nightmare.applyDefaults(nodeTypes[n.type]?.widgets.orEmpty(), n).let {
                // ⚠ A clip size under the smallest is raised at Run, its crop with it: the node shows that one.
                val wan = com.abrah.nightmare.npu.WanVideoNode
                if (n.type in com.abrah.nightmare.WAN_TYPES) wan.atRunSize(it, wan.profileOf(n.type, wan.deviceArch())) else it
            }
            // ⚠⚠ `framingOutSize` — the SAME function the crop editor, the mask
            // editor and the sampler's own cut ask. This read width/height
            // directly, so on SDXL with a 2:3 aspect the node (and its
            // fullscreen view) showed a 1:1 framing while every editor showed
            // 2:3 (reported 2026-09-17).
            // ⭐ A clip's picture as the run cuts it.
            val (p, outSize) = com.abrah.nightmare.canvas.clipCut(n, nodeTypes[n.type], stored, src.width, src.height)
            val (outW, outH) = outSize
            // ⭐⭐ Add Objects: the objects pasted on, and Layer 2 as mask —
            // from [objectRenders], filled in the background. ⚠ The SAME render
            // the sampler runs.
            val objectRender = objectRenderFor(n, srcId, src, p)
            val maskPicture = maskPictureKey(n)
            // ⭐⭐⭐ **Skipped unless something it DRAWS changed.** Every edit —
            // every stroke, every keystroke in a prompt two nodes away — runs
            // this pass, and it re-rendered every framing node at the full
            // output size on the main thread each time (found 2026-09-24).
            // ⚠ The key is everything read below: the picture, the frame, the
            // size, the padding, the mask and its knobs, the objects' render,
            // and the two caches a tap or pick is drawn from.
            val sig = listOf(
                srcId, p["x"], p["y"], p["w"], p["h"], outW, outH, p[com.abrah.nightmare.CropNode.PAD], p[com.abrah.nightmare.SdSampler.ALLOW_PAD],
                com.abrah.nightmare.MaskNode.opsOf(n.type, p), p["grow"], p["feather"],
                objectRender?.let { System.identityHashCode(it) },
                p[com.abrah.nightmare.AddObjects.PARAM], parseEpoch, tapEpoch, maskPicture,
            ).joinToString("|")
            if (framedSigs[n.id] == sig && n.id in canvas.previews) continue
            if (framedPending[n.id] == sig) continue
            framedPending[n.id] = sig
            framedJobs.remove(n.id)?.cancel()
            // ⚠⚠ OFF the main thread: a crop at the output size (up to 2048 px),
            // a mask rasterised at that size, and a copy — tens of ms each, in
            // the frame after every edit.
            framedJobs[n.id] = viewModelScope.launch {
                val t0 = System.nanoTime()
                val done = withContext(kotlinx.coroutines.Dispatchers.Default) {
                    runCatching {
                        val bmp = renderFramed(n, p, src, outW, outH, objectRender, maskPicture?.let(::maskPictureOf))
                        // ⚠ `put` hashes every pixel — tens of ms at 2048 px — so
                        // it is paid here too, never on the main thread.
                        ops.images.put(bmp) to bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
                    }.getOrNull()
                } ?: return@launch
                android.util.Log.i(com.abrah.nightmare.Perf.TAG, "framed ${n.id} ${outW}x$outH: ${(System.nanoTime() - t0) / 1_000_000} ms (off main)")
                if (framedPending[n.id] != sig) return@launch
                framedPending.remove(n.id)
                framedJobs.remove(n.id)
                framedSigs[n.id] = sig
                // ⚠ Read `canvas` NOW: the edit that started this may be one of
                // several since, and writing a stale state back would undo them.
                canvas = canvas.copy(previews = canvas.previews + (n.id to done))
                applyBeforeAfterPreviews(canvas.workflow.graph)
            }
        }
        // ⚠⚠ …and a framing node with NOTHING coming in shows nothing. This only
        // ever added, so an inpaint rewired to an un-run generate node kept the
        // photo it had framed before (reported 2026-09-17).
        val empty = graph.nodes
            .filter { it.type in com.abrah.nightmare.FRAMING_TYPES && canvas.pictureInto(it.id, nodeTypes) == null }
            .map { it.id }
            .toSet()
        if (empty.any { it in canvas.previews }) {
            canvas = canvas.copy(previews = canvas.previews.filterKeys { it !in empty })
        }
        empty.forEach { framedSigs.remove(it); framedPending.remove(it); framedJobs.remove(it)?.cancel() }
        applyBeforeAfterPreviews(graph)
        applyControlHints(graph)
        warmPicks(graph)
    }

    /**
     * ⭐⭐ What each SD 1.5 Swap node's ControlNet SEES, for its canvas thumbnail
     * ([com.abrah.nightmare.canvas.CanvasState.controlHints]) — the SAME
     * [com.abrah.nightmare.SdSampler.controlHintFor] the tile draws. Off the main
     * thread (a depth map is ~1 s), skipped unless something it reads changed.
     */
    internal fun applyControlHints(graph: com.abrah.nightmare.Graph) {
        fitPoses()
        val live = mutableSetOf<String>()
        for (n in graph.nodes) {
            if (n.type == com.abrah.nightmare.npu.WanFunNode.name || n.type == com.abrah.nightmare.portrait.AnimatePortraitNode.name) {
                if (applyDrivingLoop(graph, n)) live += n.id
                continue
            }
            if (!com.abrah.nightmare.SdSampler.hasControlNet(n.type)) continue
            val p = com.abrah.nightmare.applyDefaults(nodeTypes[n.type]?.widgets.orEmpty(), n)
            val cn = p[com.abrah.nightmare.SdSampler.CONTROLNET].orEmpty()
            if (cn.isBlank() || cn == com.abrah.nightmare.SwapInputs.NONE) continue
            val wiredId = canvas.pictureInto(n.id, nodeTypes, com.abrah.nightmare.SdSampler.CONTROL)
            val photoId = canvas.pictureInto(n.id, nodeTypes)
            if (wiredId == null && photoId == null) continue
            live += n.id
            val person = OwnBody.shown(getApplication(), graph, n)
            val sig = listOf(
                wiredId, photoId, cn, person?.body?.let(System::identityHashCode), p[com.abrah.nightmare.SdSampler.POSE_DETECTOR], com.abrah.nightmare.pose.WholeBodyPose.pictures,
                com.abrah.nightmare.SdSampler.controlIsPhoto(n),
                p["x"], p["y"], p["w"], p["h"], p[com.abrah.nightmare.CropNode.PAD],
                p[com.abrah.nightmare.SdSampler.CTL_X], p[com.abrah.nightmare.SdSampler.CTL_Y],
                p[com.abrah.nightmare.SdSampler.CTL_W], p[com.abrah.nightmare.SdSampler.CTL_H],
                // ⚠ The shape the hint is placed in, and the size it is made at: a changed aspect kept the old hint on the canvas.
                com.abrah.nightmare.SdSampler.swapAspect(n, p), p["model"],
                // ⚠ Anima's figure is drawn for the render's own shape.
                p["width"].takeIf { !com.abrah.nightmare.SdSampler.isSwapType(n.type) }, p["height"].takeIf { !com.abrah.nightmare.SdSampler.isSwapType(n.type) },
            ).joinToString("|")
            if (hintSigs[n.id] == sig && n.id in canvas.controlHints) continue
            if (hintPending[n.id] == sig) continue
            hintPending[n.id] = sig
            hintJobs.remove(n.id)?.cancel()
            hintJobs[n.id] = viewModelScope.launch {
                val done = withContext(kotlinx.coroutines.Dispatchers.Default) {
                    runCatching {
                        val hint = com.abrah.nightmare.SdSampler.controlHintFor(
                            getApplication(), n, p,
                            wiredId?.let { ops.images.get(it) }, photoId?.let { ops.images.get(it) }, person = person,
                        )?.bitmap ?: return@runCatching null
                        // ⭐ Cut as the picture beside it is.
                        val shown = com.abrah.nightmare.SwapInputs.keptPart(hint, n.type, p, com.abrah.nightmare.SdSampler.swapAspect(n, p))
                        ops.images.put(shown) to shown.width.toFloat() / shown.height.coerceAtLeast(1)
                    }.getOrNull()
                }
                if (hintPending[n.id] != sig) return@launch
                hintPending.remove(n.id)
                hintJobs.remove(n.id)
                hintSigs[n.id] = sig
                canvas = if (done == null) canvas.copy(controlHints = canvas.controlHints - n.id)
                else canvas.copy(controlHints = canvas.controlHints + (n.id to done))
            }
        }
        // ⚠ ControlNet switched off, the picture gone, the node deleted: no hint.
        val stale = canvas.controlHints.keys - live
        if (stale.isNotEmpty()) {
            canvas = canvas.copy(controlHints = canvas.controlHints - stale)
            stale.forEach { hintSigs.remove(it); hintPending.remove(it); hintJobs.remove(it)?.cancel() }
        }
        (com.abrah.nightmare.canvas.DrivingLoops.frames.keys - live).forEach {
            com.abrah.nightmare.canvas.DrivingLoops.frames.remove(it)
        }
    }

    /**
     * ⭐ Motion transfer's control hint: its driving window, cropped, as a loop on the graph
     * ([com.abrah.nightmare.canvas.DrivingLoops]) over its first frame. True while it has one.
     * ⭐ Animate portrait's too (the user, 2026-10-21: "both image and clip like with wan fun"): its driver, whole
     * frames, from the start.
     */
    private fun applyDrivingLoop(graph: com.abrah.nightmare.Graph, n: com.abrah.nightmare.Node): Boolean {
        val animate = n.type == com.abrah.nightmare.portrait.AnimatePortraitNode.name
        val port = if (animate) com.abrah.nightmare.portrait.AnimatePortraitNode.DRIVER else com.abrah.nightmare.npu.WanFunNode.CONTROL
        val uri = n.inputs[port]?.node?.let { graph.byId[it] }
            ?.takeIf { it.type == com.abrah.nightmare.npu.LoadVideoNode.name }
            ?.params?.get("uri")?.takeIf { it.isNotBlank() } ?: return false
        val p = if (animate) emptyMap() else com.abrah.nightmare.applyDefaults(nodeTypes[n.type]?.widgets.orEmpty(), n)
        val (w, h) = com.abrah.nightmare.npu.WanVideoNode.sizeOf(p)
        val window = com.abrah.nightmare.npu.WanFun.windowOf(p)
        val sig = listOf(uri, window, com.abrah.nightmare.npu.WanFun.rectOf(p)?.toList(), w, h).joinToString("|")
        if (hintSigs[n.id] == sig && n.id in canvas.controlHints) return true
        if (hintPending[n.id] == sig) return true
        hintPending[n.id] = sig
        hintJobs.remove(n.id)?.cancel()
        hintJobs[n.id] = viewModelScope.launch {
            val frames = withContext(kotlinx.coroutines.Dispatchers.Default) {
                com.abrah.nightmare.canvas.drivingLoop(getApplication(), uri, p, w, h, wholeFrame = animate)
            }
            if (hintPending[n.id] != sig) return@launch
            hintPending.remove(n.id)
            hintJobs.remove(n.id)
            hintSigs[n.id] = sig
            if (frames == null) {
                canvas = canvas.copy(controlHints = canvas.controlHints - n.id)
                com.abrah.nightmare.canvas.DrivingLoops.frames.remove(n.id)
                return@launch
            }
            val first = frames.first()
            canvas = canvas.copy(
                controlHints = canvas.controlHints +
                    (n.id to (ops.images.put(first) to first.width.toFloat() / first.height.coerceAtLeast(1))),
            )
            com.abrah.nightmare.canvas.DrivingLoops.frames[n.id] = frames.map { it.asImageBitmap() }
        }
        return true
    }

    private val hintSigs get() = desk.hintSigs
    private val hintPending get() = desk.hintPending
    private val hintJobs get() = desk.hintJobs

    /** ⭐ What each framing node's preview was drawn from ([applyFramedPreviews]). */
    private val framedSigs get() = desk.framedSigs
    private val framedPending get() = desk.framedPending
    private val framedJobs get() = desk.framedJobs

    /**
     * ⭐ What an inpaint node's mask picture is read from (GitHub #179): the picture wired into `mask`, by its id, else the
     * uri picked in the mask editor; the wire wins, as in the sampler. Null when there is none, or none yet.
     */
    private fun maskPictureKey(n: com.abrah.nightmare.Node): String? = when {
        n.type !in com.abrah.nightmare.INPAINT_TYPES -> null
        n.inputs[com.abrah.nightmare.SdSampler.MASK_PORT] != null ->
            canvas.pictureInto(n.id, nodeTypes, com.abrah.nightmare.SdSampler.MASK_PORT)
        else -> n.params[com.abrah.nightmare.SdSampler.MASK_IMAGE]?.takeIf { it.isNotBlank() }
    }

    /** ⚠ The last mask picture read, so a stroke does not decode it again ([maskPictureOf]). */
    private var maskPictureRead: Pair<String, Bitmap>?
        get() = desk.maskPictureRead
        set(v) { desk.maskPictureRead = v }

    /** ⚠ [key] ([maskPictureKey]) as an alpha map; null when it cannot be read or masks nothing. Blocking: off the main thread. */
    private fun maskPictureOf(key: String): Bitmap? {
        maskPictureRead?.takeIf { it.first == key }?.let { return it.second }
        return runCatching {
            (ops.images.get(key) ?: com.abrah.nightmare.AddObjects.load(getApplication<Application>(), key))
                ?.let { com.abrah.nightmare.InpaintPixels.lumaAlpha(it) }
        }.getOrNull()?.also { maskPictureRead = key to it }
    }

    /** ⭐ The photo (with its objects) as [n] frames it at the output size, without the bars that are cut from the result. */
    private fun framedPicture(n: com.abrah.nightmare.Node, p: Map<String, String>, src: Bitmap, outW: Int, outH: Int, objectRender: com.abrah.nightmare.AddObjects.Render?): Bitmap {
        fun f(k: String, d: Float) = p[k]?.toFloatOrNull() ?: d
        return com.abrah.nightmare.CropNode.render(
            objectRender?.photo ?: src, f("x", 0f), f("y", 0f), f("w", 1f), f("h", 1f),
            outW, outH, com.abrah.nightmare.SdSampler.padFill(n.type, p),
        ).first.let { com.abrah.nightmare.SdSampler.photoOnly(it, n.type, p) }
    }

    /** ⚠ A mask is stored against the PHOTO: this is it on the framed picture, as the editor converts it. */
    private fun framed(state: com.abrah.nightmare.MaskState, p: Map<String, String>): com.abrah.nightmare.MaskState {
        fun f(k: String, d: Float) = p[k]?.toFloatOrNull() ?: d
        return com.abrah.nightmare.MaskFraming.toFrame(state, f("x", 0f), f("y", 0f), f("w", 1f), f("h", 1f))
    }

    /** ⭐ [state]'s taps and picks as shapes: from the caches only, or with [find] looked for again (seconds, off the main thread). */
    private fun resolvedMask(state: com.abrah.nightmare.MaskState, src: Bitmap, find: Boolean = false): com.abrah.nightmare.MaskState {
        val ctx = getApplication<Application>()
        val seg = com.abrah.nightmare.segment.Segmenter
        val par = com.abrah.nightmare.segment.Parser
        return com.abrah.nightmare.MaskTaps.resolve(
            state,
            pick = { t -> if (find && par.isInstalled(ctx)) par.pick(ctx, src, t) else par.cachedPick(src, t) },
            subject = { com.abrah.nightmare.segment.SubjectMatte.cached(if (find) ctx else null, src) },
        ) { x, y -> (if (find && seg.isInstalled(ctx)) seg.segment(ctx, src, x, y) else seg.cached(src, x, y))?.candidates }
    }

    /** ⭐ The whole mask of [n] on its photo: taps, picks, strokes, the objects' rings, the mask picture, grow and feather. */
    private fun framedMask(
        n: com.abrah.nightmare.Node, p: Map<String, String>, src: Bitmap,
        objectRender: com.abrah.nightmare.AddObjects.Render?, maskPicture: Bitmap?, find: Boolean = false,
    ): com.abrah.nightmare.MaskState {
        fun f(k: String, d: Float) = p[k]?.toFloatOrNull() ?: d
        return resolvedMask(
            com.abrah.nightmare.MaskState.decode(com.abrah.nightmare.MaskNode.opsOf(n.type, p).orEmpty()).copy(
                growFrac = f("grow", com.abrah.nightmare.MaskNode.GROW_DEFAULT), featherFrac = f("feather", 0f),
            ),
            src, find,
        ).let { s ->
            // ⭐ The rings, drawn where their objects sit ([AddObjects.resolveRings]).
            objectRender?.let { r ->
                com.abrah.nightmare.AddObjects.resolveRings(s, com.abrah.nightmare.AddObjects.of(p), r.cuts, src.width, src.height)
            } ?: s
        }.withMaskPicture(maskPicture)
    }

    /**
     * ⭐ One framing node's preview: the photo (with its objects) framed at the
     * output size, the mask over it in the editor's red, and the outpaint
     * padding in blue. ⚠ Pure pixels on a background thread — taps and picks
     * come from the CACHES only.
     */
    private fun renderFramed(
        n: com.abrah.nightmare.Node,
        p: Map<String, String>,
        src: Bitmap,
        outW: Int,
        outH: Int,
        objectRender: com.abrah.nightmare.AddObjects.Render?,
        /** ⭐ The mask picture's alpha map, joined as the editor and the sampler join it ([com.abrah.nightmare.MaskState.withMaskPicture]). */
        maskPicture: Bitmap?,
    ): Bitmap {
        var bmp = framedPicture(n, p, src, outW, outH, objectRender)
        // ⭐ …and the painting on top, so the node shows what the Mask editor
        // shows. ⚠ Translucent: the picture underneath is what makes the mask
        // legible as a REGION of it.
        val ops0 = com.abrah.nightmare.MaskNode.opsOf(n.type, p).orEmpty()
        if (n.type in com.abrah.nightmare.INPAINT_TYPES && (ops0.isNotBlank() || objectRender != null || maskPicture != null)) {
            val state = framedMask(n, p, src, objectRender, maskPicture)
            // ⚠⚠ `bmp` is the FRAMED picture and the mask is stored against the
            // PHOTO, so it is converted here exactly as the editor converts it
            // ([MaskFraming]) — the 2026-09-16 bug, as a preview, otherwise.
            // ⚠⚠ The editor's RED overlay, not the raw white mask — the node
            // must look like the editor (the user, 2026-09-17).
            val mask = com.abrah.nightmare.MaskRaster.overlay(
                framed(state, p),
                bmp.width, bmp.height, com.abrah.nightmare.MaskRaster.OVERLAY_RGB,
            )
            val out = bmp.copy(Bitmap.Config.ARGB_8888, true)
            android.graphics.Canvas(out).drawBitmap(
                mask, 0f, 0f,
                android.graphics.Paint().apply { alpha = com.abrah.nightmare.MaskRaster.OVERLAY_ALPHA },
            )
            bmp = out
        }
        // ⭐ …and the OUTPAINT padding in blue, as the editors show it.
        if (com.abrah.nightmare.padRuleFor(n.type) == com.abrah.nightmare.PadRule.OUTPAINT) {
            fun f(k: String, d: Float) = p[k]?.toFloatOrNull() ?: d
            com.abrah.nightmare.CropGeometry.photoInFrame(f("x", 0f), f("y", 0f), f("w", 1f), f("h", 1f))
                ?.let { pad ->
                    if (!bmp.isMutable) bmp = bmp.copy(Bitmap.Config.ARGB_8888, true)
                    com.abrah.nightmare.MaskRaster.paintPadding(bmp, pad)
                }
        }
        return bmp
    }

    /**
     * ⭐⭐ A node's Add Objects render, keyed by its objects and its photo, so
     * a preview pass never decodes a source photo on the main thread.
     */
    private val objectRenders get() = desk.objectRenders
    private val objectRendering get() = desk.objectRendering

    private fun objectRenderFor(
        n: com.abrah.nightmare.Node,
        srcId: String,
        src: Bitmap,
        p: Map<String, String>,
    ): com.abrah.nightmare.AddObjects.Render? {
        if (n.type !in com.abrah.nightmare.INPAINT_TYPES) return null
        val objects = com.abrah.nightmare.AddObjects.of(p)
        if (objects.isEmpty()) return null
        // ⚠⚠ The photo with its objects — keyed on the picture and the
        // objects. The rings are resolved from [AddObjects.Render.cuts] in
        // [renderFramed], cheaply.
        val key = srcId + "|" + p[com.abrah.nightmare.AddObjects.PARAM]
        objectRenders[n.id]?.takeIf { it.first == key }?.let { return it.second }
        if (objectRendering.add(key)) {
            val ctx = getApplication<Application>()
            viewModelScope.launch {
                val r = withContext(kotlinx.coroutines.Dispatchers.Default) {
                    runCatching {
                        com.abrah.nightmare.AddObjects.render(
                            src, objects,
                            load = { com.abrah.nightmare.AddObjects.load(ctx, it) },
                            resolve = { s, m -> com.abrah.nightmare.AddObjects.resolveOn(ctx, s, m) },
                        )
                    }.getOrNull()
                }
                objectRendering.remove(key)
                if (r != null) {
                    objectRenders[n.id] = key to r
                    applyFramedPreviews()
                }
            }
        }
        return null
    }

    /** ⚠ Photos being parsed right now, by content key — one pass each. */
    private val photosRead get() = desk.photosRead

    /** Samplers auto-framed with auto mask on, waiting to learn if it found anything. */
    private val autoMaskCheck get() = desk.autoMaskCheck

    /**
     * ⭐⭐⭐ **Read the photo for every node whose mask is auto-picked**, in
     * the background, then redraw the previews.
     *
     * ⚠⚠ Reported 2026-09-23: auto mask "is not being applied" after a crop.
     * The chips WERE in the mask, but a pick is resolved from the parser's
     * cache, and nothing filled that cache until the mask window was opened —
     * so the node previews showed no mask, as if none were set.
     * ⚠ Then, for a sampler just auto-framed with both ticks: if the chips found
     * NOTHING, open its mask window and say so. That is the one case the person
     * must act on, and finding out at Run would waste the trip.
     */
    private fun warmPicks(graph: com.abrah.nightmare.Graph) {
        val par = com.abrah.nightmare.segment.Parser
        if (!par.installed) return
        val picked = graph.nodes.mapNotNull { n ->
            if (n.type !in com.abrah.nightmare.INPAINT_TYPES) return@mapNotNull null
            val mask = com.abrah.nightmare.MaskState.decode(
                com.abrah.nightmare.MaskNode.opsOf(n.type, n.params),
            )
            if (!com.abrah.nightmare.MaskTaps.hasPicks(mask)) return@mapNotNull null
            val photo = canvas.pictureInto(n.id, nodeTypes)?.let { ops.images.get(it) } ?: return@mapNotNull null
            Triple(n, mask, photo)
        }
        val all = picked.map { par.photoKey(it.third) }.toSet()
        for ((n, mask, photo) in picked) {
            if (par.isWarm(photo)) {
                if (autoMaskCheck.remove(n.id)) reportEmptyPicks(n.id, mask, photo)
                continue
            }
            val key = par.photoKey(photo)
            if (!photosRead.start(key, all)) continue
            android.util.Log.i("AutoMask", "${n.id}: reading the photo for ${mask.ops.filterIsInstance<com.abrah.nightmare.MaskOp.Pick>().map { it.target }}")
            val ctx = getApplication<Application>()
            viewModelScope.launch {
                val read = withContext(kotlinx.coroutines.Dispatchers.Default) {
                    runCatching { par.map(ctx, photo) }
                }.onFailure { say("auto mask: could not read the picture. ${it.message}", bad = true) }.getOrNull() != null
                photosRead.done(key, read)
                // ⚠ Redraws the previews, and comes back here with the cache warm. Only then (audit V3-10): with nothing
                // read it came back cold and read the same photo again, for as long as the flow was open.
                if (read) applyFramedPreviews() else autoMaskCheck.remove(n.id)
            }
        }
    }

    private fun reportEmptyPicks(
        nodeId: String,
        mask: com.abrah.nightmare.MaskState,
        photo: android.graphics.Bitmap,
    ) {
        val picks = mask.ops.filterIsInstance<com.abrah.nightmare.MaskOp.Pick>()
        if (picks.any { com.abrah.nightmare.segment.Parser.cachedPick(photo, it.target) != null }) return
        val ctx = getApplication<Application>()
        val names = picks.mapNotNull {
            com.abrah.nightmare.segment.Parser.target(it.target)?.let { target ->
                ctx.getString(target.labelRes).lowercase()
            }
        }
        toast(text(R.string.mask_objects_not_found, names.joinToString(text(R.string.word_or))))
        canvas = canvas.copy(
            editing = nodeId,
            cropRequest = nodeId to ++cropSerial,
            cropRequestTab = 1,
        )
    }

    /**
     * ⭐⭐ [CanvasState.beforePreviews] — what a before/after node (today only
     * `image.upscale`) RECEIVED, so the canvas can show it alongside what the
     * node MADE. Reported 2026-09-18: a generate → upscale chain showed
     * nothing of the intermediate picture at all, because a renderer never
     * draws its own result ([NodeType.showsResult]) and nothing else showed
     * what fed the next node either.
     *
     * ⚠ Same shape as the `shown`/`empty` pair just above, and called from the
     * same places for the same reason: [CanvasState.pictureInto] already
     * resolves the right picture (`rendered[up]` for an upstream renderer),
     * this only needs to run whenever [applyFramedPreviews] does.
     */
    private fun applyBeforeAfterPreviews(graph: Graph) {
        // ⭐ An Output has ONE frame (the user, 2026-12-22): its enlargement is a look like any other ([PostLooks]), with
        // the arrows and the slider between it and the original. Only the retired `image.upscale` still shows a pair.
        val nodes = graph.nodes.filter {
            it.type == UpscaleNode.name
        }
        // ⚠⚠⚠ **The node's OWN input port, not the string "image".**
        //
        // [CanvasState.pictureInto] defaults to `image` and `core.output`'s port
        // is `media` — the union type that takes a picture or a clip — so this
        // asked for a wire that does not exist and every auto-upscaling output
        // recorded NO before picture at all. Reported 2026-09-22, after being
        // claimed as working: the before/after simply never appeared.
        //
        // ⚠⚠ **Second time the same two port names have done this.**
        // `insertUpscale` read `inputs["image"]` off an output node for a whole
        // release. ⇒ Ask the TYPE what its port is called; a port name written
        // out at a call site is a port name that will be wrong somewhere.
        fun portOf(n: com.abrah.nightmare.Node) =
            nodeTypes[n.type]?.inputs?.firstOrNull()?.name ?: "image"
        val shown = nodes.mapNotNull { n ->
            // ⚠⚠⚠ **A "Received" needs a "Made" to be received INTO.** Half a
            // before/after is not a state the node can be in: the pair is one
            // run's output, and on its own the upper picture is just the
            // upstream render shown on a node that has nothing.
            //
            // ⚠⚠ It is also what makes the bin work. `clearOutput` drops this
            // node's own picture, and without this line the very next preview
            // pass re-derived the Received one from the upstream render that
            // clearing deliberately does NOT touch — so the node never emptied.
            val own = canvas.previews[n.id]?.first ?: canvas.rendered[n.id]
                ?: return@mapNotNull null
            val id = canvas.pictureInto(n.id, nodeTypes, portOf(n)) ?: return@mapNotNull null
            // ⚠⚠⚠ **Never the node's OWN picture.** After the bin on Made, the
            // received picture BECOMES this node's output, so `pictureInto` and
            // `previews` return the same id — and without this the node would
            // draw one picture twice, labelled Received and Made. It is also
            // what makes that bin stick across a preview pass.
            if (id == own) return@mapNotNull null
            // ⚠⚠ …and not one the user binned. Keyed on the IMAGE id, so the
            // next Run brings the Received half back on its own.
            if (canvas.beforeHidden[n.id] == id) return@mapNotNull null
            val bmp = ops.images.get(id) ?: return@mapNotNull null
            n.id to (id to bmp.width.toFloat() / bmp.height.coerceAtLeast(1))
        }.toMap()
        // ⚠⚠⚠ **Every node that should NOT have one is cleared, not just the
        // before/after nodes whose wire is empty.**
        //
        // This read `nodes.filter { … == null }`, so a node that STOPPED being a
        // before/after node was in neither set and kept its old entry forever.
        // Reported from the phone 2026-09-22: untick `auto upscale`, press Run,
        // and the Received frame still showed the picture from two runs ago
        // while Made updated underneath it. ⇒ The set to clear is "everything
        // that is not currently a before/after node with a picture", which is
        // the whole graph minus [shown].
        // ⚠⚠ TWO ways a node that IS still a before/after node loses its
        // Received picture, and they are different questions:
        //   • nothing is wired into it any more, so there is no Received;
        //   • it has no picture OF ITS OWN, so there is no Made to receive into
        //     — which is the state the bin puts it in.
        // ⚠ A node failing NEITHER test keeps its entry even if this pass could
        // not fetch the bitmap, so the frame does not blink out and back.
        val noWire = nodes.filter { canvas.pictureInto(it.id, nodeTypes, portOf(it)) == null }
        val noOwn = nodes.filter {
            val own = canvas.previews[it.id]?.first ?: canvas.rendered[it.id]
            own == null ||
                own == canvas.pictureInto(it.id, nodeTypes, portOf(it)) ||
                canvas.beforeHidden[it.id] == canvas.pictureInto(it.id, nodeTypes, portOf(it))
        }
        val drop = staleBeforePreviews(
            held = canvas.beforePreviews.keys,
            beforeAfter = nodes.map { it.id }.toSet(),
            empty = (noWire + noOwn).map { it.id }.toSet(),
        )
        if (shown.isNotEmpty() || drop.isNotEmpty()) {
            canvas = canvas.copy(
                beforePreviews = canvas.beforePreviews.filterKeys { it !in drop } + shown,
            )
        }
    }

    private suspend fun resolvePreviews(ids: List<String>) {
        val workflow = canvas.workflow
        val graph = workflow.graph
        // ⚠ A LinkedHashMap keyed by id: two targets share ancestors, and the
        // same node twice in one graph is a duplicate-id graph the executor
        // refuses by name.
        val need = LinkedHashMap<String, Node>()
        val wanted = LinkedHashMap<String, String>()
        for (id in ids) {
            val sub = freeAncestry(graph, id, typesFor(graph)) ?: continue
            val sig = previewSig(sub)
            // ⚠⚠ The signature alone, NOT "and it already has a picture". A
            // node that FAILED has no picture by definition, so the second half
            // made every failing node -- a `load_image` with no photo chosen,
            // which is what a freshly added one is -- re-run its whole ancestry
            // on every keystroke, forever. Seen in the preview log doing exactly
            // that. The signature covers everything the result depends on, so a
            // re-run would fail identically; a Run still reads the file afresh.
            if (previewSigs[id] == sig) continue
            wanted[id] = sig
            sub.forEach { need[it.id] = it }
        }
        // ⚠⚠ The sampler's framed preview is computed from previews that
        // ALREADY exist, so it must be refreshed even when this pass has
        // nothing of its own to resolve. Returning first is why "show the
        // cropped image on the sample node" did nothing: the pass that resolved
        // the photo returned before reaching it, and every later pass had an
        // empty `wanted` and returned here.
        if (wanted.isEmpty()) {
            applyFramedPreviews()
            return
        }

        val r = ops.runWorkflow(workflow.copy(graph = Graph(need.values.toList())))
        // ⭐⭐ ONE line per resolve, and it has earned its place permanently: it
        // is what found a bug four builds deep that three rounds of reading the
        // code had each diagnosed wrongly. Nothing here is asked for out loud,
        // so a preview that quietly does the wrong thing has no other witness.
        // ⚠ Debounced upstream, so a crop drag costs a handful of these, not one
        // per pointer event.
        android.util.Log.i(
            PREVIEW_TAG,
            "resolve ${wanted.keys} -> " + r.runs.joinToString { "${it.id}:${it.outcome}" } +
                (r.error?.let { ". $it" } ?: ""),
        )
        // ⚠⚠ The signature is recorded HERE, after the run RETURNED -- never
        // before it. Marking first meant a job cancelled mid-run (which every
        // edit does, by design) left the signature of a picture that was never
        // applied, and every later refresh then agreed the node was up to date.
        // The node kept the previous image until something else changed. ⚠ A
        // node that FAILED inside the run is still marked, so a blank `uri` or a
        // throwing plugin is not re-attempted on every keystroke; only
        // cancellation skips this line, because only cancellation means the
        // question was never answered.
        previewSigs.putAll(wanted)
        val shown = wanted.keys.mapNotNull { id ->
            (r.outputs[id]?.previewImage())?.let { img ->
                id to (img.id to img.w.toFloat() / img.h.coerceAtLeast(1))
            }
        }
        // ⚠⚠ Read `canvas` again rather than closing over the snapshot above:
        // the user has had PREVIEW_DEBOUNCE_MS plus a graph run to keep editing,
        // and writing back a stale state here would undo whatever they typed.
        if (shown.isNotEmpty()) canvas = canvas.copy(previews = canvas.previews + shown)
        // ⚠⚠ AFTER the write, never from the snapshot above: on the very pass
        // that resolves a newly chosen photo, that photo is not in
        // `canvas.previews` until the line above runs — so reading it earlier
        // gave the sampler nothing exactly when the user had just added an image.
        applyFramedPreviews()
    }

    /** The pending autosave. ⚠ At most one: see [saveWorkflow]. */
    private var saveJob: kotlinx.coroutines.Job?
        get() = desk.saveJob
        set(v) { desk.saveJob = v }
    private val saveOrder get() = desk.saveOrder

    /**
     * ⚠ Off the main thread: small, but a file write is a file write.
     *
     * ⚠⚠ **Conflated, and that is a bug fix.** An interactive widget writes a
     * param per pointer event, so a single crop drag queued dozens of concurrent
     * writes of the whole workflow -- all to the same `current.json.tmp`, which
     * they then deleted and renamed out from under each other. The failures
     * arrived together and took down the process through [say].
     *
     * ⇒ One pending save, replaced by the next edit. The delay is what makes a
     * drag cost one write instead of sixty. ⚠ It also means the last ~150 ms of
     * editing is not on disk yet; that is why [onCleared] flushes.
     */
    private fun saveWorkflow() {
        // ⚠⚠ Audit A08-6: not while the restore is reading the file. What the canvas holds then is the starter flow,
        // and it reached the disk 150 ms later, over the flow the restore had just read.
        if (restored && !restoreLanded) return
        val snapshot = canvas.workflow
        val view = canvas.savedView
        val ticket = saveOrder.ticket()
        if (desk.chat) modelsNamed(snapshot).singleOrNull()?.let { swapPrefs.edit().putString(CHAT_MODEL_PREF, it).apply() }
        saveJob?.cancel()
        saveJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.delay(150)
            writeWorkflow(ticket, snapshot, view)
        }
    }

    /** ⚠ On a full disk every edit fails again: said once per reason, until a save works. */
    private var autosaveSaid: String?
        get() = desk.saveSaid
        set(v) { desk.saveSaid = v }

    private fun writeWorkflow(ticket: Long, w: Workflow, view: com.abrah.nightmare.canvas.SavedView? = null) {
        try {
            saveOrder.write(ticket) { (if (desk.chat) chatStore else store).save(CURRENT, w, nodeTypes, view) }
            viewModelScope.launch { autosaveSaid = null; worked("autosave") }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            say("could not save the workflow. ${e.message}", bad = true)
            val why = e.message ?: e.javaClass.simpleName
            viewModelScope.launch { if (why != autosaveSaid) { autosaveSaid = why; failed("autosave", text(R.string.save_failed, why), e) } }
        }
    }

    /**
     * ⚠ The conflated save has a window where the newest edit is only in memory.
     * Closing the app inside it would lose the last thing the user did, so the
     * pending write is forced through here rather than cancelled with the scope.
     */
    override fun onCleared() {
        flushAutosave()
        super.onCleared()
    }

    /**
     * ⭐ Write a pending autosave now. ⚠ Called from the activity's onStop as well: the view model lives for the
     * process ([AppViewModels]), so [onCleared] is no longer the moment the app closes.
     */
    fun flushAutosave() {
        desks().forEach { d -> on(d) { flushDesk() } }
        if (agentLater.isInitialized()) agent.keep(now = true)
    }

    private fun flushDesk() {
        lookKeeper.flush()
        val pending = saveJob
        saveJob = null
        if (pending != null && pending.isActive) {
            pending.cancel()
            // ⚠ With the view: without it the flush dropped the locks and viewport.
            writeWorkflow(saveOrder.ticket(), canvas.workflow, canvas.savedView)
        }
    }

/**
     * Has the autosave been put on the canvas yet? Set the moment the attempt is
     * made, not when it succeeds -- a file that will not read will not read on
     * the second try either, and retrying would only reprint the error.
     */
    private var restored: Boolean
        get() = desk.restored
        set(v) { desk.restored = v }

    /** ⚠ Audit A08-6: the restore's read has come back (with a flow, with none, or unreadable). */
    private var restoreLanded: Boolean
        get() = desk.restoreLanded
        set(v) { desk.restoreLanded = v }

    /** ⚠ Audit A08-6: edits that must land on the RESTORED flow ([editAfterRestore]). */
    private val editsForRestored get() = desk.editsForRestored

    /**
     * ⭐ Audit A08-6: an edit that belongs to the flow the person left, made before that flow is back: the photo
     * chosen in a picker Android killed the app under. Its result is delivered in the first composition, before
     * [restoreWorkflow]'s read lands, so it was set on the starter flow and the restore then replaced the flow:
     * the photo was lost. Kept until the restore lands; at once after it.
     */
    fun editAfterRestore(change: (CanvasState) -> CanvasState) {
        if (restoreLanded) editCanvas(change) else editsForRestored += change
    }

    private fun restoreHasLanded(saveAgain: Boolean) {
        restoreLanded = true
        val waiting = editsForRestored.toList()
        editsForRestored.clear()
        waiting.forEach { editCanvas(it) }
        // A save the restore cancelled, on a phone with no flow to restore: the canvas is still what must be kept.
        if (saveAgain && waiting.isEmpty()) saveWorkflow()
    }

    /**
     * Restore the last graph, ONCE, when the canvas is first shown.
     *
     * ⚠⚠ **Not routed through [run], and that is the fix.** It used to be, and
     * `run` refuses whenever the `busy` latch is held -- which on a cold start it
     * always is: `HarnessScreen` fires `checkBackend()` from a neighbouring
     * `LaunchedEffect` on the same first composition, and that takes the latch
     * synchronously before suspending on HTTP. So the restore lost every time,
     * the canvas kept `defaultWorkflow()`, and the next gesture AUTOSAVED that
     * over the user's file. The visible symptom is "my workflow is gone", one
     * step removed from the cause. ⚠ Restoring a file onto the canvas is not an
     * op: it touches no backend, so it has no business queueing behind a probe.
     *
     * ⚠ This is the SECOND time these effects raced over that latch. The first
     * dropped a scripted op in silence (`notes/HANDOFF.md` §5) and was fixed for
     * `runOp` alone; this one was sitting beside it the whole time.
     *
     * ⚠ Once, not on every return to the canvas. The effect is keyed on
     * `showCanvas`, so it re-fires coming back from Models or Workflows -- and
     * re-reading the file there can only revert edits the asynchronous autosave
     * has not caught up with yet. The canvas is authoritative by then.
     *
     * ⚠ A file that will not parse is REPORTED, copied once beside itself
     * ([WorkflowStore.keepUnreadable]) and then left alone -- not deleted here.
     * The user's graph may be recoverable by hand. ⚠ The file itself does not
     * last: the canvas holds the starter flow then, and its first edit is
     * autosaved over it. The copy is what stays.
     */
    fun restoreWorkflow() {
        if (restored) return
        restored = true
        // ⚠⚠ Audit A08-6: an autosave already on its way holds the canvas from BEFORE the restore (the starter flow
        // with an early edit on it). It must not be written over the file this is about to read.
        val saveWaiting = saveJob?.isActive == true
        saveJob?.cancel()
        saveJob = null
        viewModelScope.launch {
            val loaded = try {
                withContext(kotlinx.coroutines.Dispatchers.IO) { store.load(CURRENT) }
            } catch (e: Exception) {
                say("saved workflow unreadable. ${e.message}", bad = true)
                failed("restore", text(R.string.share_flow_unreadable), e)
                // ⭐ Review four, the owner's call (2026-12-24): what it holds is kept aside FIRST, once
                // ([WorkflowStore.keepUnreadable]). "Left alone" lasted until the first edit: the starter flow was then
                // autosaved over the file, 150 ms later, and the flow that would not read was gone for good.
                // ⚠ Before [restoreHasLanded]: no save can start until it is called, and an edit that waited for the
                // restore is replayed there. ⚠ Said to the log only; a copy that cannot be made changes nothing else.
                val aside = try {
                    withContext(kotlinx.coroutines.Dispatchers.IO) { store.keepUnreadable(CURRENT) }
                } catch (t: Exception) {
                    android.util.Log.w("Harness", "the unreadable workflow was not kept aside: ${t.message}")
                    null
                }
                if (aside != null) say("kept what it held as ${aside.name}")
                // ⚠ The file is left alone, as the note above says: nothing is saved again here.
                restoreHasLanded(saveAgain = false)
                return@launch
            } ?: run { restoreHasLanded(saveAgain = saveWaiting); return@launch }

            // ⚠⚠ The canvas FIRST, the plugin warning after. It was the other
            // way round, and `nodeTypes` builds the QuickJS runtime -- so
            // anything thrown while working out which packs are MISSING took the
            // user's whole graph with it, on the one path that restores it. A
            // warning must not be able to eat the thing it is warning about.
            // ⭐ A starter flow with the old anime negative goes on with today's ([withTodaysAnimeNegative]).
            val back = if (draftRecipeId(draftKey) == null) loaded.workflow
            else loaded.workflow.copy(graph = loaded.workflow.graph.withTodaysAnimeNegative())
            canvas = canvas.copy(workflow = back, selection = emptySet(), editing = null)
                .withView(loaded.view)
            // ⭐ Swap flow marks the open one by it, and Save names the flow after it.
            openedRecipeId = draftRecipeId(draftKey)
            restoreHasLanded(saveAgain = false)
            sayNotes(loaded)
            // ⭐⭐ GitHub #114: the sidebar read "unsaved flow / Unsaved" for a flow the user HAD saved, after the app
            // came back from being killed in the background: the name and the baseline lived only in memory. The
            // persisted [draftKey] names the saved flow; its file is the baseline, so "dirty" means edits since saving.
            restoredFlowName(draftKey)?.let { name ->
                val saved = withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { store.load(name) }.getOrNull() }
                if (saved != null) {
                    currentWorkflowName = name
                    savedBaseline = saved.workflow
                }
            }
            // ⭐ The photo a restored `load_image` points at is on the node
            // before the user touches anything. A cold start used to open on a
            // graph of empty boxes until something was run.
            previewSigs.clear()
            adoptGraphModel(loaded.workflow)
            refreshPreviews()
            say("loaded ${loaded.workflow.graph.nodes.size} nodes" +
                if (loaded.requires.isEmpty()) "" else ", needs ${loaded.requires.size} plugin(s)")

            // ⚠ Only when the graph actually names a pack -- a built-ins-only
            // workflow, which is most of them, never resolves `nodeTypes` and so
            // never pays for the JS engine just to be reopened.
            if (loaded.requires.isNotEmpty()) {
                try {
                    // ⚠ Loaded anyway. The nodes are kept so the graph is still
                    // there to look at and the plugin can be installed; the
                    // executor refuses by name if it is run first.
                    missingRequirements(loaded.requires, nodeTypes)
                        .forEach { say("workflow needs $it", bad = true) }
                } catch (e: Throwable) {
                    say("could not check this workflow's plugins. " +
                        "${e.javaClass.simpleName}: ${e.message}", bad = true)
                }
            }
        }
    }

    /** Per-node outcome and progress from the last run, for the canvas to draw. */
    val canvasStatus get() = desk.status

    /**
     * ⚠ Resolved lazily and cached: it builds the plugin host, which creates a
     * QuickJS runtime. The canvas is opened deliberately, so paying for the
     * engine then is fine; paying for it at app start is not.
     */
    val nodeTypes: Map<String, NodeType> by lazy { ops.nodeTypes() }

    /**
     * Run the canvas's workflow.
     *
     * ⭐ Through `HarnessOps.runWorkflow`, the same call the headless
     * `canvas_run` op makes — so what the button does can be checked without
     * taking the screen.
     */
    /**
     * Why the last Run failed, in one line, for the canvas to show.
     *
     * ⚠⚠ A user on the canvas cannot see the harness log, so before this a
     * refused graph -- "backend down", "missing param" -- was indistinguishable
     * from a button that did nothing. Reported from a real phone as exactly
     * that: "run button did nothing".
     */
    /** ⚠ The newest takes the place of an older [failure]. */
    var runError: String?
        get() = desk.runError
        private set(said) { desk.runError = said; if (said != null) failure = null }

    /** ⭐ The ✕ on the Run error. */
    fun dismissRunError() { runError = null }

    /**
     * ⭐⭐ What the canvas shows WHILE it renders — `canvas/RunLog.kt`.
     *
     * ⚠⚠ A Run was silent for its whole duration. The only live signal was a
     * bar a few dp wide inside the node, and on SDXL one `sample` is 24 s: long
     * enough for a person with no feedback to conclude the button did nothing.
     */
    /**
     * ⭐⭐ Per-node milliseconds from the last Run, and [lastRunMs] for the
     * whole graph — what the ⓘ dialog reports.
     *
     * ⚠ Only nodes that RAN are in here, so a cached one is absent rather than
     * present with a zero.
     */
    val nodeMs get() = desk.nodeMs

    /** ⭐ Where each sampler last ran, beside [nodeMs] ([com.abrah.nightmare.canvas.Result.ranOn]). */
    private val nodeRanOn get() = desk.nodeRanOn

    // ⚠⚠ The whole-run total is NOT declared here — `lastRunMs` already
    // exists, set from `GraphRun.totalMs` so a sweep can estimate from a
    // measured render. One number, two readers.

    var runLog: com.abrah.nightmare.canvas.RunLogState
        get() = desk.runLog
        internal set(v) { desk.runLog = v }

    /** ⭐⭐ The one line that says what goes on ([com.abrah.nightmare.canvas.RunStatus]). ⚠ It only listens to the run. */
    val statusLine get() = desk.statusLine
    val runStatus: com.abrah.nightmare.canvas.RunStatus? get() = statusLine.now

    /** ⭐ What goes on that is not the canvas's Run, for the status line: an upscale or a repair by its own count, a download. */
    private fun besideTheRun(): List<com.abrah.nightmare.canvas.Doing> {
        val upscale = com.abrah.nightmare.canvas.Job.UPSCALE
        val name = upscalingResult
        val work = if (!busy) null else when (runLabel) {
            "upscale", "upscale-batch", "ultrafix", POST_RUN -> {
                val called = name ?: runLog.now.orEmpty()
                // ⭐ Several pictures count pictures, one its steps, each in its own words.
                upscaleBatchProgress?.let { com.abrah.nightmare.canvas.Doing.Counted(0, 0, com.abrah.nightmare.canvas.Doing.Counted.What.PICTURE, it, job = upscale) }
                    ?: progress?.takeIf { it.second > 0 }?.let { (n, of) -> com.abrah.nightmare.canvas.Doing.Counted(n, of, label = called, job = upscale) }
                    ?: com.abrah.nightmare.canvas.Doing.Stage(text(R.string.upscale_with, called).removeSuffix("…"), upscale)
            }
            "face edit" -> com.abrah.nightmare.canvas.Doing.Stage(text(R.string.face_edit_working).removeSuffix("…"), upscale)
            else -> null
        }
        val download = installing?.takeIf(::overNetwork)?.let { id ->
            com.abrah.nightmare.canvas.Doing.Background(downloadLabel(id), installProgress?.takeIf { it.total > 0 }?.fraction)
        }
        return listOfNotNull(work, download)
    }

    // ⭐ A long run's progress bar in the notification shade ([RunNotice], the user 2026-11-14), like a download's.
    // ⚠ A one-second tick rather than a hook in every place [runLog] changes: the elapsed time moves on its own, and
    // a step that takes a minute must still show the clock moving. One notify() a second at most; nothing measurable.
    init {
        viewModelScope.launch {
            var workingSince = 0L
            while (true) {
                kotlinx.coroutines.delay(1000)
                val app = getApplication<Application>()
                // ⭐ The flow that is being drawn, the Chat's too.
                val at = runDesk ?: openDesk
                val log = at.runLog
                for (d in desks()) on(d) { statusLine.beside(besideTheRun()) }
                // ⭐ …and for an enlargement or a repair started in Results, which has no run log.
                val status = at.statusLine.now.takeIf { log.running || timedNow != null || busy && runLabel in RESULTS_WORK }
                val now = android.os.SystemClock.elapsedRealtime()
                if (status == null) { workingSince = 0L; RunNotice.clear(app); continue }
                if (workingSince == 0L) workingSince = log.startedAtMs.takeIf { it > 0L } ?: now
                if (now - workingSince < RunNotice.SHOW_AFTER_MS) continue
                val title = app.getString(if (log.running || timedNow != null) R.string.run_notice_running else R.string.app_name)
                RunNotice.progress(app, title, status.text, status.fraction)
            }
        }
    }

    /**
     * Forget the last run.
     *
     * ⚠⚠ Called wherever the run becomes STALE, not only from the close button.
     * The panel deliberately outlives its run so the total stays readable — but
     * once the graph is pointed at a different checkpoint, or a different
     * workflow is opened, "done 26.5s" describes something that is no longer on
     * screen. Reported from the phone: switching model left the previous run's
     * "done" sitting there as though it belonged to the new one.
     */
    /**
     * ⭐⭐⭐ **One node finished — the ONE place that records it.**
     *
     * ⚠⚠⚠ There are TWO run paths, [runCanvas] and [runBatch], and each
     * had its own copy of this. When per-node timings were added for the ⓘ
     * dialog on 2026-09-22 only the BATCH copy got them, so an ordinary Run —
     * which is every Run without a sweep armed — recorded none and the dialog
     * showed no time at all. Reported the same day: *"i dont see the time taken
     * for run in info, why?"*.
     *
     * ⚠⚠ The mirror image was true of the total: [runCanvas] set it and
     * [runBatch] did not. ⇒ Two paths through one event is one path too many;
     * both call this.
     *
     * ⚠ `now`/`step` are cleared with the node that owned them, or the panel
     * keeps counting the previous node's steps under the next one's name.
     * ⚠ Only a node that actually RAN gets a time: a cached one reports 0 ms,
     * and "0 ms" beside a sampler reads as a broken clock rather than a cache
     * hit.
     */
    /**
     * ⭐ A node's name in the run log: its id, unless that id is a STALE auto id
     * ([com.abrah.nightmare.logNameOf]), which reads as the wrong model (GitHub #25).
     */
    private fun logName(id: String): String =
        com.abrah.nightmare.logNameOf(id, canvas.workflow.graph, typesFor(canvas.workflow.graph))

    /** ⭐ A failure's text with stale auto ids as the nodes' names ([com.abrah.nightmare.humanizeNodeIds]). */
    private fun humanized(text: String): String =
        com.abrah.nightmare.humanizeNodeIds(text, canvas.workflow.graph, typesFor(canvas.workflow.graph))

    internal fun noteNodeRun(n: NodeRun) {
        statusLine.nodeEnds(n.id, ran = n.outcome == Outcome.RAN)
        history.hide(RunFacts.privateTexts())
        canvasStatus[n.id] = NodeStatus(outcome = n.outcome, detail = n.detail)
        if (n.outcome == Outcome.RAN) {
            nodeMs[n.id] = n.ms
            com.abrah.nightmare.canvas.rolledSeedsIn(n.detail).let { if (it.isEmpty()) desk.newestSeeds.remove(n.id) else desk.newestSeeds[n.id] = it }
            nodeRanOn[com.abrah.nightmare.canvas.ResultNotes.CHIP] = DeviceProbe.caps().name
            nodeRanOn[com.abrah.nightmare.canvas.ResultNotes.DEVICE] = android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
            // ⭐ …and where: the run log's newest model part is this sampler's ([RunFacts.add] is called as it starts).
            val sampler = canvas.workflow.graph.byId[n.id]?.let { isSampler(it.type) } == true
            val part = RunFacts.snapshot().parts.lastOrNull()?.takeIf { sampler }
            part?.where?.let { nodeRanOn[n.id] = it } ?: nodeRanOn.remove(n.id)
            if (part?.hexMoss == true) nodeRanOn[HexMossKnobs.mark(n.id)] = "true" else nodeRanOn.remove(HexMossKnobs.mark(n.id))
            val held = com.abrah.nightmare.npu.WanParts.mark(n.id)
            val colours = if (part?.partsWentOn == true) com.abrah.nightmare.npu.WanParts.WENT_ON else part?.coloursHeld?.toString()
            colours?.let { nodeRanOn[held] = it } ?: nodeRanOn.remove(held)
            part?.finished?.let { nodeRanOn[FinishNow.mark(n.id)] = it } ?: nodeRanOn.remove(FinishNow.mark(n.id))
            rolledVariationIn(n.detail)?.let { nodeRanOn[variationMark(n.id)] = it } ?: nodeRanOn.remove(variationMark(n.id))
            part?.words?.let { nodeRanOn[PoseWords.mark(n.id)] = it } ?: nodeRanOn.remove(PoseWords.mark(n.id))
            if (part?.inpaintFix == true) nodeRanOn[InpaintFix.mark(n.id)] = "true" else nodeRanOn.remove(InpaintFix.mark(n.id))
            if (part?.plainBody == true) nodeRanOn[OwnBody.mark(n.id)] = "true" else nodeRanOn.remove(OwnBody.mark(n.id))
            val painted = com.abrah.nightmare.three.ObjectNode.paintedMark(n.id)
            RunFacts.snapshot().parts.lastOrNull()?.painted?.takeIf { n.type == MediaOutputNode.name }?.let { nodeRanOn[painted] = it } ?: nodeRanOn.remove(painted)
            val sides = com.abrah.nightmare.three.ObjectNode.sidesMark(n.id)
            RunFacts.snapshot().parts.lastOrNull()?.sides?.takeIf { n.type == com.abrah.nightmare.three.ObjectNode.name }?.let { nodeRanOn[sides] = it } ?: nodeRanOn.remove(sides)
            RunFacts.takeFixesLeft().let { if (sampler) fixesLeft[n.id] = it.joinToString(",") }
            val notes = com.abrah.nightmare.canvas.ResultNotes.mark(n.id)
            noted.remove(n.id)?.let { nodeRanOn[notes] = it.joinToString("\n") } ?: nodeRanOn.remove(notes)
            val score = com.abrah.nightmare.canvas.ResultNotes.scoreMark(n.id)
            RunFacts.score?.takeIf { n.type == com.abrah.nightmare.music.MusicNode.name }?.let { nodeRanOn[score] = it } ?: nodeRanOn.remove(score)
            // ⭐ The node's small control picture shows the figure this run used.
            if (part?.person != null) applyControlHints(canvas.workflow.graph)
        }
        // ⭐ Item 88: a node that counted steps teaches [RunProgress] its split, and the next node's clock starts now.
        val log = runLog
        val clock = android.os.SystemClock.elapsedRealtime()
        val stepped = log.prepMs != null
        // ⚠ A picture ended early ([FinishNow]) teaches nothing: its steps are not the model's. Nor does one that drew a person beside it first.
        if (stepped && !log.besideSeen && n.outcome == Outcome.RAN && FinishNow.mark(n.id) !in nodeRanOn) {
            // ⭐ TG-019: a DiT that reached its decode also teaches how long the decode took (last step to node end, or
            // to a video's first frame).
            com.abrah.nightmare.canvas.RunProgress.record(log.progressKey, log.prepMs!!, clock - log.clockOrigin(),
                log.decodeMsAt(clock))
        }
        val line = com.abrah.nightmare.canvas.runLineOf(logName(n.id), n.outcome, n.ms, humanized(n.detail), n.waits)
        history.node(line.id, line.text, line.bad)
        runLog = log.copy(
            lines = log.lines + line,
            now = null,
            step = null,
            progressKey = null,
            prepMs = null,
            clockFromMs = if (stepped) clock else log.clockFromMs,
            decodeFromMs = 0L,
            decodedMs = 0L,
        )
    }

    /** ⭐ A node begins: named in the run log, and the model [RunProgress] learns its bar under (samplers only). */
    private fun logNodeStart(id: String) {
        val node = canvas.workflow.graph.byId[id]
        val key = node?.let(::progressKeyOf)
        statusLine.nodeStarts(id, logName(id))
        runLog = runLog.copy(now = logName(id), model = node?.let(::modelNameOf), stage = null, step = null, phase = null, progressKey = key, prepMs = null, besideSeen = false,
            lastIsDecode = key?.let { ModelCatalog.byId(it) }?.isDit == true)
    }

    /** ⭐ What [com.abrah.nightmare.canvas.RunProgress] learns a sampler's times under: its model, or its type. */
    private fun progressKeyOf(n: Node): String? = if (!isSampler(n.type)) null
        else (NODE_TYPES[n.type]?.effectiveParams(n) ?: n.params)["model"]?.takeIf { it.isNotBlank() } ?: n.type

    /** ⭐ The model [n] runs, by the name the app shows for it. */
    private fun modelNameOf(n: Node): String? =
        if (n.type == com.abrah.nightmare.music.MusicNode.name) com.abrah.nightmare.music.MusicNode.modelLabel(com.abrah.nightmare.music.MusicNode.effectiveParams(n)[com.abrah.nightmare.music.MusicNode.MODEL].orEmpty())
        else if (n.type == com.abrah.nightmare.three.ObjectNode.name) com.abrah.nightmare.three.ObjectNode.modelLabel(n.params["model"])
        else progressKeyOf(n)?.let { ModelCatalog.byId(it)?.label }

    /** The fixes [n] will run after its picture, faces first. */
    private fun fixesOf(n: Node): List<com.abrah.nightmare.canvas.Doing.Counted.What> {
        val d = com.abrah.nightmare.detail.Detailer
        val type = (NODE_TYPES[n.type] as? SdSampler)?.takeIf { it.detailWanted(n) } ?: return emptyList()
        val p = type.effectiveParams(n)
        return listOf(d.FIX_FACES to com.abrah.nightmare.canvas.Doing.Counted.What.FACE, d.FIX_HANDS to com.abrah.nightmare.canvas.Doing.Counted.What.HAND)
            .filter { p[it.first].equals("true", ignoreCase = true) }.map { it.second }
    }

    /** ⭐ A run of [graph] begins, for the status line. */
    private fun statusStarts(graph: Graph, goesOn: Boolean = false) {
        history.starts(RunFacts.privateTexts(graph))
        noted.clear()
        // ⚠ Not between two pictures of a batch: what broke in the first is still to be read.
        if (!goesOn) worked(RUN_PART)
        // ⚠ As the run takes it: a picture left empty is no part of it, nor of its time.
        val nodes = skipEmptyPictures(graph).first.nodes.mapNotNull { n ->
            progressKeyOf(n)?.let { com.abrah.nightmare.canvas.Ahead(n.id, it, decodes = ModelCatalog.byId(it)?.isDit == true, fixes = fixesOf(n)) } ?: when {
                n.type == com.abrah.nightmare.music.MusicNode.name -> "music:" + com.abrah.nightmare.music.MusicNode.effectiveParams(n)[com.abrah.nightmare.music.MusicNode.MODEL]
                n.type == com.abrah.nightmare.portrait.AnimatePortraitNode.name -> n.type
                n.type == com.abrah.nightmare.three.ObjectNode.name -> com.abrah.nightmare.three.ObjectNode.timeKey(n)
                com.abrah.nightmare.three.ObjectNode.details(n) && MediaOutputNode.takesObject(graph, n) ->
                    // ⚠ A repainting takes minutes, and what is learned is the node's whole time: never one number for both.
                    com.abrah.nightmare.three.ObjectNode.DETAILS + if (com.abrah.nightmare.three.ObjectNode.repaints(n)) "+" + com.abrah.nightmare.three.ObjectNode.REPAINT else ""
                MediaOutputNode.autoUpscales(n) -> "upscale:" + MediaOutputNode.effectiveParams(n)[MediaOutputNode.UPSCALER]
                else -> null
            }?.let { com.abrah.nightmare.canvas.Ahead(n.id, it, whole = true, usualMs = if (n.type == com.abrah.nightmare.three.ObjectNode.name) com.abrah.nightmare.three.SolidLine.allMs(com.abrah.nightmare.three.ObjectNode.stepsFor(n), com.abrah.nightmare.three.ObjectNode.pictures(n)) else null) }
        }
        statusLine.starts(nodes.firstNotNullOfOrNull { ModelCatalog.byId(it.key)?.label }, nodes, goesOn)
    }

    /** ⭐ The last node is through. ⚠ A failure is said at the run's end, with its reason; one that waits for the person is neither. */
    private fun statusDone(r: GraphRun) {
        if (r.error != null || r.failed > 0) return
        if (r.waiting != null) statusLine.stopped() else statusLine.done(r.totalMs)
    }

    /** ⭐ What each node of this run noted so far; with its result once it is done ([com.abrah.nightmare.canvas.ResultNotes]). */
    private val noted get() = desk.noted

    /** ⭐ The [failure] of a run that went on without one of its parts. ⚠ One per flow: a Run of the other one ends nothing here. */
    private val RUN_PART get() = if (desk.chat) "run part, chat" else "run part"

    /**
     * ⭐ What a node says of itself, to the status line. ⚠ A fix's first face ends what the node teaches of its model: with
     * the faces in it, the bar of the next run without a fix was wrong.
     */
    @androidx.annotation.VisibleForTesting
    internal fun said(id: String, what: Said) {
        if (what is Said.Note && what.failed) failed(RUN_PART, if (desk.chat) text(R.string.agent_title) + ": " + what.text else what.text)
        // ⚠ Ended early has a row of its own in Info, with the step.
        if (what is Said.Note && what.text != RunFacts.snapshot().parts.lastOrNull()?.finished?.split('/')?.takeIf { it.size == 2 }
                ?.let { (at, of) -> text(R.string.run_finished_early, at.toIntOrNull() ?: 0, of.toIntOrNull() ?: 0) }
        ) noted.getOrPut(id) { linkedSetOf() } += what.text.replace('\n', ' ')
        if (what is Said.Stage) runLog = runLog.copy(stage = what.text)
        if (what !is Said.Part) return statusLine.said(what)
        val log = runLog
        val clock = android.os.SystemClock.elapsedRealtime()
        if (what.what != com.abrah.nightmare.canvas.Doing.Counted.What.PART && !log.besideSeen) {
            // ⚠ No step before it: the picture was a kept one, and the fix's time is not the model's.
            if (log.prepMs != null && RunFacts.snapshot().parts.lastOrNull()?.finished == null) com.abrah.nightmare.canvas.RunProgress.record(
                log.progressKey, log.prepMs, clock - log.clockOrigin(), log.decodeMsAt(clock))
            runLog = log.copy(besideSeen = true)
        }
        if (what.what != com.abrah.nightmare.canvas.Doing.Counted.What.PART) runLog = runLog.fixBegins()
        statusLine.part(what.what, what.n, what.of, canvas.workflow.graph.byId[id]?.let(::progressKeyOf))
    }

    /** ⭐ A node's step count; the first real step fixes how long it prepared (item 88). */
    private fun logProgress(id: String, step: Int, total: Int) {
        val app = getApplication<Application>()
        val phase = runLog.phase
        // ⭐ A stage that counts nothing (a song's score being written) is still the thing going on.
        if (total <= 0) phase?.let { statusLine.said(Said.Stage(phaseText(app, it))) }
        else statusLine.counted(step, total, askedStepsOf(id), runLog.lastIsDecode && phase == null, app.getString(R.string.run_decoding), phase?.let { phaseText(app, it) })
        runLog = runLog.counted(logName(id), step, total, askedStepsOf(id), android.os.SystemClock.elapsedRealtime())
            // ⚠ Not an upscaler's: its count is of the stage it named.
            .let { if (it.progressKey != null && phase == null && step > 0) it.copy(stage = null) else it }
    }

    /** ⭐ A node's own line into the live log: Run and a sweep both. ⚠ Trimmed: the log sets its own indent. */
    private fun noteLog(id: String, text: String) {
        history.node(logName(id), text.trim())
        runLog = runLog.copy(
            lines = runLog.lines + com.abrah.nightmare.canvas.RunLine(logName(id), text.trim()),
            now = logName(id),
        )
    }

    /** ⭐ The end of the last run leaves the bar: a tap on "Done", or the flow changed by hand. ⚠ Its log stays, for the share of an error still shown. */
    fun closeRunStatus() {
        runLog = runLog.copy(keptCount = 0)
        statusLine.closed()
    }

    fun clearRunLog() { runLog = com.abrah.nightmare.canvas.RunLogState(); history.forget(); statusLine.closed() }

    /**
     * ⭐ Node [id]'s canvas preview from its value: the picture's id and aspect, so the node is laid
     * out around the picture's own shape. ⚠⚠ Null for a RENDERER, which does not draw its own result
     * (`core.output` does, [NodeType.showsResult]); without that the picture appears twice and the
     * first one reads as the end of the flow.
     */
    /** ⭐ TG-046: true while a canvas run can still show a picture forming; a frame decoded after the end is dropped. */
    private var liveRunActive: Boolean
        get() = desk.live
        set(v) { desk.live = v }

    /**
     * ⭐⭐ TG-046 (a tester: "preview image would be good, it helps not to generate rubbish", as HexAnima shows): a DiT
     * sampler's picture forming ([Prefs.ditLivePreview], the engine's cheap projection) on the Output nodes it feeds,
     * since a renderer never draws its own result ([NodeType.showsResult]). The run's end writes the real picture over it,
     * or puts back what [prior] kept. Each frame gets its own id, so the canvas redraws; the store is bounded.
     */
    private fun showLivePreview(nodeId: String, bytes: ByteArray, prior: MutableMap<String, Pair<String, Float>?>) {
        viewModelScope.launch {
            val bmp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } ?: return@launch
            // ⚠ One that comes late is not put over the finished picture ([showDrawn]).
            if (!liveRunActive || nodeId in drawnLive) return@launch
            val targets = outputsFedBy(canvas.workflow.graph, nodeId)
            if (targets.isEmpty()) return@launch
            val id = putLiveFrame(nodeId, bmp)
            val entry = id to (bmp.width.toFloat() / bmp.height.coerceAtLeast(1))
            for (o in targets) if (o !in prior) prior[o] = canvas.previews[o]
            canvas = canvas.copy(previews = canvas.previews + targets.associateWith { entry })
        }
    }

    /**
     * ⭐ Audit V3-2: ONE live frame per sampler in the picture store. Each step put a new id into a store of twelve, so a
     * 20-step render pushed out the flow's own pictures (the photo a mask is selected in, a crop's source) until the
     * next Run decoded them again. The frame before is removed as the next one lands, and the last when the run ends.
     */
    private val liveFrames get() = desk.liveFrames

    internal fun putLiveFrame(nodeId: String, bmp: Bitmap): String {
        liveFrames.remove(nodeId)?.let { ops.images.remove(it) }
        return ops.images.put(bmp, id = "${com.abrah.nightmare.canvas.LIVE_FRAME_PREFIX}${nodeId}_${System.nanoTime()}")
            .also { liveFrames[nodeId] = it }
    }

    /** ⭐ The nodes whose finished picture stands in their Output's frame while that enlarges it. */
    private val drawnLive get() = desk.drawnLive

    /** ⭐ A picture is drawn and its Output enlarges it: the frame shows it, not the last rough step (Abraham, 2027-01-01). ⚠ A copy under a live id: it goes with the frames. */
    internal fun showDrawn(g: Graph, id: String, v: Value, prior: MutableMap<String, Pair<String, Float>?>) {
        val img = v as? Value.Image ?: return
        val targets = g.nodes.filter { n -> n.inputs["media"]?.node == id && MediaOutputNode.autoUpscales(n) }.map { it.id }
        if (targets.isEmpty() || g.byId[id]?.type == LoadImageNode.name) return
        val bmp = ops.images.get(img.id) ?: return
        drawnLive += id
        val entry = putLiveFrame(id, bmp) to (img.w.toFloat() / img.h.coerceAtLeast(1))
        for (o in targets) if (o !in prior) prior[o] = canvas.previews[o]
        canvas = canvas.copy(previews = canvas.previews + targets.associateWith { entry })
    }

    private fun dropLiveFrames() {
        drawnLive.clear()
        liveFrames.values.forEach { ops.images.remove(it) }
        liveFrames.clear()
    }

    /** ⭐ The Output nodes downstream of [from], through any nodes between (an upscale, a crop). */
    internal fun outputsFedBy(g: Graph, from: String): List<String> {
        val seen = HashSet<String>()
        val queue = ArrayDeque(listOf(from))
        val outs = mutableListOf<String>()
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (n in g.nodes) {
                if (n.inputs.values.none { it.node == cur } || !seen.add(n.id)) continue
                if (n.type == MediaOutputNode.name) outs += n.id else queue += n.id
            }
        }
        return outs
    }

    private fun shownPreview(id: String, v: Value): Pair<String, Pair<String, Float>>? {
        val t = canvas.workflow.graph.byId[id]?.type
        if (nodeTypes[t]?.showsResult == false) return null
        return v.previewImage()?.let { img -> id to (img.id to (img.w.toFloat() / img.h.coerceAtLeast(1))) }
    }

    // ---- batching ---------------------------------------------------------

    /**
     * The sweep the Batch sheet is building, or null when it is closed.
     *
     * ⚠ Held in the view model rather than in the sheet so a half-built sweep
     * survives a recomposition — a phone rotating mid-typing must not discard
     * the values someone just entered.
     */
    var batch by mutableStateOf<BatchSpec?>(null)
        private set

    /**
     * ⭐⭐ The knobs armed on the CANVAS's graph, for the run bar.
     *
     * ⚠ Read from the graph every time rather than cached: the arming IS a
     * param, so the graph is the one copy of the fact and a cache here would be
     * a second answer to "is cfg being swept".
     */
    val armedSweeps: List<com.abrah.nightmare.canvas.ArmedSweep>
        get() = BatchParams.axesOf(canvas.workflow.graph).map {
            com.abrah.nightmare.canvas.ArmedSweep(
                it.nodeId, it.param, it.values.size, it.values,
            )
        } + listOfNotNull(TimedRun.on(canvas.workflow.graph)?.let {
            com.abrah.nightmare.canvas.ArmedSweep(
                it.nodeId, BatchParams.SEED, count = 1, minutes = it.minutes, newPrompts = TimedRun.newPrompts(canvas.workflow.graph, it.nodeId),
            )
        })

    /** ⚠ Releasing is clearing the param — the same one place the arming lives. */
    fun releaseSweep(a: com.abrah.nightmare.canvas.ArmedSweep) {
        editCanvas { s -> s.setParam(a.nodeId, BatchParams.keyFor(a.param), "") }
    }

    fun openBatch() { batch = batch ?: BatchSpec() }
    fun closeBatch() { batch = null }
    /** ⚠ `updateBatch`, not `setBatch`: `var batch` already generates the
     *  latter on the JVM and the two clash at the bytecode level. */
    fun updateBatch(spec: BatchSpec) { batch = spec }

    /** ⚠ Which run of how many, while a sweep is going. Null when it is not. */
    var batchProgress by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /** ⭐ …and the time it runs for, when it runs by time ([TimedRun]). */
    internal var timedNow by mutableStateOf<TimedRun.Now?>(null)
        private set

    /** ⭐ A long time set before (a flow opened later) wants its tick again: its window, then Run ([runTimeTicked]). */
    internal var timeAsks by mutableStateOf<TimedRun.Set?>(null)
        private set

    /** ⭐ …and a batch expected to take long ([BatchHeat]). */
    internal var batchAsks by mutableStateOf<BatchHeat.Ask?>(null)
        private set

    fun dismissTimeAsks() { timeAsks = null; batchAsks = null }

    /** ⭐ …ticked, or another time or count set there. */
    fun runTimeTicked(nodeId: String, spec: String, param: String = BatchParams.SEED) {
        dismissTimeAsks()
        editCanvas { s -> s.setParam(nodeId, BatchParams.keyFor(param), spec) }
        runCanvasOrBatch()
    }

    /** ⭐ The flow on the canvas, for the batch windows. */
    internal val batchRoom = BatchRoom({ canvas.workflow.graph }, { BatchHeat.hotFrom(getApplication(), it, nodeTypes) })

    /** ⭐ What [r], a Run of [graph], teaches [BatchHeat]. ⚠ Only one that drew its picture itself, to its last step. */
    private fun learnTime(graph: Graph, r: GraphRun) {
        if (r.error != null || r.waiting != null || r.failed > 0) return
        val drew = r.runs.filter { it.type in SAMPLER_TYPES }
        if (drew.any { it.outcome != Outcome.RAN || FinishNow.mark(it.id) in nodeRanOn }) return
        BatchHeat.record(getApplication(), BatchParams.released(graph), nodeTypes, r.totalMs)
    }

    /** ⚠ Tests: the phone's battery, its room and how often a pause looks. */
    internal var batteryNow: () -> Double? = { BatteryHeat.celsius(getApplication()) }
    internal var roomNow: () -> Long = { getApplication<Application>().filesDir.usableSpace }
    internal var coolPollMs = 10_000L

    @Volatile private var cancelBatch = false

    private var batchStartedAtMs = 0L

    /**
     * ⭐ Audit V3-6: the sweep's row ("batch 3 of 8, Stop") lasts exactly as long as [block]. The run bar's Cancel ends a
     * sweep by exception, which skipped the line that cleared the row: it stayed for good, across flows.
     */
    internal suspend fun sweeping(block: suspend (row: (Int, Int) -> Unit) -> Unit) {
        batchStartedAtMs = android.os.SystemClock.elapsedRealtime()
        try {
            block { i, of -> batchProgress = i to of }
        } finally {
            batchProgress = null
            timedNow = null
        }
    }

    /**
     * ⚠⚠ **Stops BETWEEN iterations, not during one.** A render in flight is
     * on the NPU and cannot be interrupted without killing the backend; what a
     * sweep must never be is unstoppable, and eight renders is where that stops
     * being tolerable. `ARCHITECTURE` §8b names this as a requirement rather
     * than a nicety.
     */
    fun cancelBatchRun() { cancelBatch = true }

    /**
     * ⭐ One run of a sweep landed: the canvas shows it.
     *
     * ⚠ Previews follow the LAST run, so the canvas shows where the sweep got to rather than freezing on the first
     * picture. ⚠ The clips too, as [runCanvas] writes them: without them a video sweep kept each run as a still, or
     * with the clip of an older Run ([clipForImage] reads `canvas.videos`).
     */
    internal fun landBatchRun(r: GraphRun) {
        val shown = r.outputs.mapNotNull { (id, v) ->
            (v.previewImage())?.let { img ->
                id to (img.id to (img.w.toFloat() / img.h.coerceAtLeast(1)))
            }
        }.toMap()
        if (shown.isNotEmpty()) canvas = canvas.copy(previews = canvas.previews + shown)
        canvas = canvas.copy(rendered = canvas.rendered + renderedBy(r))
        val videos = com.abrah.nightmare.canvas.videosAfter(canvas.videos, r.outputs)
        if (videos != canvas.videos) canvas = canvas.copy(videos = videos)
        // ⚠ Same reason as the ordinary Run path: a FRAMING node fed by a sampler in this sweep needs its canvas-box
        // preview re-drawn now that `rendered` moved, or it stays stale until an unrelated edit.
        applyFramedPreviews()
    }

    /**
     * ⭐⭐ Run the canvas graph once per combination in [spec].
     *
     * ⚠⚠ The user's graph is NEVER modified — each iteration runs a COPY with
     * the overrides applied, exactly as `runRolled` copies for the rolled seed.
     * That is also what lets the executor's cache carry the sweep: only the
     * nodes whose params actually moved are re-run, so a 4-seed batch pays for
     * four samplers and one of everything upstream.
     */
    fun runBatch(spec: BatchSpec): String? {
        chatWish = null
        return runBatch(spec, null)
    }

    /** [timed]: the pictures go on, each with a new random seed, until its time is over. */
    private fun runBatch(spec: BatchSpec, timed: TimedRun.Set?) = run("batch", ::canvasModels) {
        releaseBeforeRun()
        fitChainedImageToImage()
        // ⭐⭐ **Seeds are rolled HERE, once per sweep**, and written into the
        // axis before anything expands. ⚠ Once, and at the start: expanding a
        // spec whose values were random per call would give a different seed to
        // the count preview than to the run, and a different one again to each
        // iteration's label. ⚠ The count is unchanged, so the number the user
        // was shown before pressing Run is still the number of renders.
        // [BatchSpec.rollSeeds] has the two user reports this answers.
        val rolled = spec.rollSeeds()
        val combos = rolled.expand().ifEmpty { if (timed != null) listOf(emptyMap()) else emptyList() }
        if (combos.isEmpty()) {
            runError = text(R.string.batch_nothing_to_sweep_values)
            return@run
        }
        // ⚠ The windows never set more: a flow made by hand.
        if (timed == null && combos.size > BatchParams.MAX_RUNS) {
            runError = text(R.string.batch_most, BatchParams.MAX_RUNS)
            return@run
        }
        // ⭐ GitHub #255: each picture of a timed run rolls its own prompt, where the box has its dice.
        val diced = timed?.takeIf { t -> TimedRun.rolls(canvas.workflow.graph.byId[t.nodeId]?.let { BatchParams.armed(it, BatchParams.SEED) }) }?.let {
            withContext(Dispatchers.IO) { PromptPacks.ensureLoaded(getApplication()) }
            TimedRun.dice(canvas.workflow.graph, it.nodeId)
        }
        // ⚠ Its list is gone again: the dice's own question, not pictures of one prompt.
        if (diced != null && diced.second.pack == null) { needPromptList(diced.second.family); return@run }
        // ⚠ Before the launch, as [runCanvas]: [selectModel] waits while the log runs, and a model that landed during a
        // sweep's launch retargeted the flow under it: a sweep of A rendered B.
        runLog = com.abrah.nightmare.canvas.RunLogState(startedAtMs = android.os.SystemClock.elapsedRealtime())
        statusStarts(canvas.workflow.graph)
        if (!modelsPresentOrAsk()) return@run
        keepRandomPrompt()
        cutCharacters()
        // ⭐ The flow as the sweep starts, for every run of it, as a single Run takes one ([runCanvas], GitHub #119): the
        // prompt typed for the next Run at picture 3 went into pictures 4 to 10, half typed too.
        // ⚠ Before the launch, which takes seconds: what is typed while the model loads is the next Run's as well.
        val ran = canvas.workflow
        // ⚠ …and its models' fixed prompts with it: their field stands above the prompt, on the page the person types on.
        val fixed = PromptPrefix.of(getApplication(), ran.graph)
        val beside = withContext(Dispatchers.IO) { besideNow(ran.graph) }
        if (!ops.ensureBackendFor(ran.graph, typesFor(ran.graph))) {
            // ⚠ Review error-paths-2: `false` here told a person with only a song model "no model installed".
            runError = backendRefusal(graphNamesNoKey(ran.graph))
            return@run
        }
        // ⚠⚠ **Refused, not guessed.** A graph with two unconsumed image nodes
        // has no single answer to "which pictures is this sweep collecting",
        // and picking one silently is twenty minutes of collecting the wrong
        // node. `terminalImageNodes` returns the list precisely so this can say
        // which ones.
        val terminals = terminalImageNodes(ran.graph, typesFor(ran.graph))
        if (terminals.size != 1) {
            runError = if (terminals.isEmpty()) {
                text(R.string.batch_nothing_to_collect)
            } else {
                text(R.string.batch_two_endings, terminals.joinToString(", "))
            }
            say("batch: $runError", bad = true)
            return@run
        }
        val terminal = terminals.single()
        val seeds = if (rolled.sharesSeed && timed == null) ops.seedsFor(ran.graph, typesFor(ran.graph)) else emptyMap()
        cancelBatch = false
        // ⭐ ONE id for the whole sweep, so Results can gather its items into a
        // single entry instead of listing a hundred cards.
        val batchId = "b" + System.currentTimeMillis()
        var waited = false
        aRunStarts()
        runError = null
        failure = null
        say(if (timed != null) "batch: ${timed.minutes} min" else "batch: ${combos.size} runs")
        val started = android.os.SystemClock.elapsedRealtime()
        val clock = timed?.let { TimedRun.Now(started, it.minutes) }
        val timeOver = { clock != null && android.os.SystemClock.elapsedRealtime() >= clock.endsAtMs }
        var done = 0
        val warned = mutableSetOf<String>()
        // ⚠ One for the whole sweep, as every run of it is kept with ([MediaOutputNode.nameUpscaler]).
        val upscaler = UpscalerChoice.nodeDefault()
        var over = false
        val rng = java.util.Random()
        val pictures = if (timed == null) combos.asSequence() else generateSequence(0) { it + 1 }.map { n ->
            val at = combos[n % combos.size]
            at + (timed.nodeId to at[timed.nodeId].orEmpty() + (BatchParams.SEED to (rng.nextInt(Int.MAX_VALUE - 1) + 1).toString()))
        }
        try { sweeping { row -> timedNow = clock; for ((i, asked) in pictures.withIndex()) {
            if (cancelBatch) {
                say("batch: stopped after $done" + if (timed == null) " of ${combos.size}" else "", bad = true)
                break
            }
            if (i > 0 && timeOver()) break
            // ⚠ Before the phone is full, not when a save fails: hours of pictures, and nobody looking.
            if (withContext(Dispatchers.IO) { roomNow() } < TimedRun.KEEP_FREE) {
                runError = text(R.string.timed_no_space)
                say("batch: stopped, under 1 GB free", bad = true)
                break
            }
            row(i + 1, if (timed == null) combos.size else i + 1)
            if (i > 0) statusStarts(ran.graph, goesOn = true)
            if (i > 0) {
                BatteryHeat.coolDown({ cancelBatch || timeOver() }, { c ->
                    // ⚠ No picture's clock runs while it waits.
                    if (c != null && runLog.running) { runLog = com.abrah.nightmare.canvas.RunLogState(); say("batch: waiting, battery at ${BatteryHeat.format(c)} °C") }
                    statusLine.said(Said.Paused(c))
                }, pollMs = coolPollMs, read = batteryNow)
                // ⚠ Before the way out too: from here to its end it is a run again.
                if (!runLog.running) runLog = com.abrah.nightmare.canvas.RunLogState(startedAtMs = android.os.SystemClock.elapsedRealtime())
                if (cancelBatch || timeOver()) break
                // ⚠ Between two pictures as before the first: a long batch would fill the store to its last place, 4096 on a side each.
                trimImageStore()
            }
            // ⚠ Rolled only for a picture that is made: one rolled before the time was up counted as shown.
            val overrides = diced?.let { (box, dice) -> dice.pack?.let { pack ->
                asked + (box to asked[box].orEmpty() + (BatchParams.PROMPT to PromptPacks.roll(getApplication(), pack)))
                    .also { if (PromptPacks.roundOver(getApplication(), pack)) promptLists.look() }
            } } ?: asked
            runLog = com.abrah.nightmare.canvas.RunLogState(
                startedAtMs = android.os.SystemClock.elapsedRealtime()
            )
            val graph = MediaOutputNode.nameUpscaler(
                overrides.entries.fold(ran.graph) { g, (id, params) -> g.withParams(id, params) }, upscaler,
            )
            val label = listOfNotNull(
                rolled.labelFor(overrides).ifBlank { null }, timed?.let { "seed ${overrides[it.nodeId]?.get(BatchParams.SEED)}" },
            ).joinToString("  ")
            say(if (timed != null) "  run ${i + 1}  $label" else "  run ${i + 1}/${combos.size}  $label")
            // ⚠⚠ Every run, not once before the loop (GitHub #96, 3 testers): [HarnessOps.runWorkflow] ends in
            // `releaseBackendIfTooBig`, so a model over the RAM gate (MOSS on 12 GB) is gone when run 2 starts, and
            // `runWorkflow` cannot start one from nothing: `GET /handles unreachable`, 1 of 10 done.
            if (i > 0 && !ops.ensureBackendFor(graph, typesFor(graph))) {
                runError = backendRefusal(graphNamesNoKey(graph))
                say("batch: stopped. $runError", bad = true)
                break
            }
            // ⭐ A Cancel or a failure while a picture of the sweep is enlarged keeps it as it was drawn ([showPlain]).
            ops.upscaleSwitch.nextPicture()
            val made = LinkedHashMap<String, Value>()
            val widths = HashMap<String, Pair<String, Int>>()
            fun keepPlain(stopped: Boolean) {
                val plain = MediaOutputNode.plainPictures(graph, made).filterKeys { it == terminal }
                val flow = MediaOutputNode.asPlain(ran.copy(graph = BatchParams.released(graph)), plain.keys)
                showPlain(plain, flow, fixed, stopped)
                plain[terminal]?.let { keepResult(it.id, flow = flow, batchId = batchId, batchLabel = label.ifBlank { "run ${i + 1}" }, from = terminal, whole = false) }
            }
            var back = false
            val r = try { ops.runWorkflow(
                ran.copy(graph = graph),
                onValue = { id, v -> notePost(graph, widths, id, v); noteMade(made, id, v) },
                pinned = seeds,
                // ⚠ …nor over a setting whose random seed was rolled here ([BatchSpec.sharesSeed]): the next batch rolls another.
                freshNextTime = timed != null || seeds.isNotEmpty() || rolled.axes.any { it.param == "seed" },
                fixed = fixed,
                onStart = { id, _ ->
                    logNodeStart(id)
                    CrashReport.stage(getApplication(), id)
                },
                onNode = ::noteNodeRun,
                onSaid = { id, what -> if (what is Said.Alert) { if (warned.add(what.text)) toast(what.text) } else said(id, what) },
                // ⚠ The last picture's only: between two the batch goes on.
                onDone = { if (timed == null && i == combos.lastIndex) statusDone(it) },
                onProgress = { id, step, total ->
                    canvasStatus[id] = NodeStatus(progress = runLog.nodeStep(step, total))
                    logProgress(id, step, total)
                },
                onPhase = { _, ph -> if (runLog.phase != ph) runLog = runLog.copy(phase = ph) },
                // ⚠ A sweep's runs showed no live line at all until 1.6.424: this was the plain Run's only.
                onLog = ::noteLog,
                // ⚠ Once per SWEEP per sentence: eight runs refusing the same
                // upscale is one thing to know, not eight toasts in a queue.
            ).also { back = true } } finally { if (!back) keepPlain(stopped = true) }
            // ⚠⚠ PER RUN, not per sweep — the same meaning [runCanvas] gives
            // it ("the LAST measured render"), which is what the batch estimate
            // and the ⓘ dialog both read. A whole sweep's elapsed time here
            // would tell the estimator that one render takes eight renders.
            lastRunMs = r.totalMs
            learnTime(graph, r)
            partialRun = emptySet()
            landBatchRun(r)

            // ⭐⭐ Every run is KEPT, with what made it different in the label.
            // A sweep whose outputs were not collected would be eight renders
            // and one surviving picture, which is the opposite of the point.
            // ⚠ From the TERMINAL node by name, not "the last image in the
            // outputs map" — map order is not graph order, and a sweep that
            // collected the crop instead of the render would look like the
            // sampler doing nothing.
            val drawnAs = ops.upscaleSwitch.asMade(graph)
            rememberRanFlow(r, ran.copy(graph = BatchParams.released(drawnAs)), fixed, beside)
            (r.outputs[terminal]?.previewImage())?.let { img ->
                // ⚠ The same pixels again, so the same id (above all a value given twice, which the cache answers at once), are a picture of the batch too:
                // [keepResult] takes it for a second tap while the first is still being written, and the batch said "Could not save: 1 / 3".
                while (img.id in keeping) kotlinx.coroutines.delay(20)
                keepResult(
                    img.id,
                    flow = ran.copy(graph = drawnAs),
                    batchId = batchId,
                    // ⚠ For a SEED sweep the override is "0" (roll me), so the
                    // useful label is which run it was — the real seed is
                    // recorded separately by `keepResult` from the run itself.
                    batchLabel = label.ifBlank { "run ${i + 1}" },
                    from = terminal,
                )
            }
            keepPlain(stopped = false)

            // ⚠⚠ A node waiting on a PERSON stops the sweep too: every further
            // run would stop at the same node, having re-made its upstream.
            if (r.waiting != null) {
                stopForPerson(r)
                waited = true
                say("batch: stopped. ${r.waiting.first} is waiting for you")
                break
            }
            if (r.error != null) {
                // ⚠ Stops the sweep. Eight runs that all fail the same way is
                // eight times the wait for one message.
                runError = learnFromFailure(r.error)
                offerDownloadFor(r)
                say("batch: stopped. ${r.error}", bad = true)
                break
            }
            done++
        } }; over = true } catch (e: Throwable) {
            // ⭐ A timed run says why it ended and how far it got, whatever ended it: nobody watched.
            if (timed == null || e is kotlinx.coroutines.CancellationException) throw e
            ErrorReport.record(e)
            say("batch threw ${e.javaClass.simpleName}: ${e.message}", bad = true)
            runError = thrownMessage(e)
        } finally {
            // ⚠ A Cancel (or a throw) leaves by exception, past [settleBatch].
            if (!over) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { countKept(batchId, started) }
        }
        if (clock != null) runError?.let { why ->
            val gone = clock.gone(android.os.SystemClock.elapsedRealtime())
            val made = countKept(batchId, started).size
            if (made > 0) runError = why + "\n" + getApplication<Application>().resources.let { r ->
                r.getQuantityString(R.plurals.timed_stopped, made, made, com.abrah.nightmare.canvas.timeWords(r, gone), com.abrah.nightmare.canvas.timeWords(r, clock.minutes))
            }
        }
        settleBatch(batchId, done, if (timed == null) combos.size else done, started, waited)
    }

    /**
     * ⭐ The end of a sweep: what it KEPT, counted from Results.
     *
     * ⚠⚠ Audit V3-3 and V3-7: the count was the number of renders, so a sweep whose keeps all failed (a full disk)
     * still said "All 4 are in Results"; and the keeps are written on IO, so the last picture was often not in
     * Results yet when the review was offered. ⇒ Wait for the writes, then count this sweep's items.
     */
    internal suspend fun settleBatch(batchId: String, done: Int, total: Int, started: Long, waited: Boolean = false) {
        val items = countKept(batchId, started)
        say("batch: $done of $total done. ${items.size} are in Results")
        if (waited) statusLine.stopped() else if (runError == null) runLog.totalMs?.let(statusLine::done)
        // ⚠ Not by a list that could not be read: then only the keeps that are known to have failed count ([keepResult]).
        val failed = unkept.remove(batchId) ?: 0
        val lost = if (listBehind) failed else done - items.size
        if (lost > 0 && runError == null) runError = text(R.string.save_failed, "$lost / $done")
        // ⭐ GitHub #101: a popup when a batch is complete, to go through it and keep or delete each picture.
        if (done >= 2) reviewOffer = items.takeIf { it.size >= 2 }
    }

    /** ⭐ The sweep's clock stops and its log says how many pictures are in Results, also after a Cancel: only the last one is on the canvas. */
    internal suspend fun countKept(batchId: String, started: Long): List<String> {
        while (keeping.isNotEmpty()) kotlinx.coroutines.delay(20)
        refreshResultsNow()
        val items = kept.filter { it.batchId == batchId }.sortedBy { it.savedAt }.map { it.id }
        runLog = runLog.copy(
            startedAtMs = 0L, now = null, step = null,
            totalMs = android.os.SystemClock.elapsedRealtime() - started,
            // ⭐⭐ Every run was kept, and the canvas shows only the LAST one —
            // so say where the other seven went and offer to open it.
            keptCount = items.size,
        )
        return items
    }

    /**
     * ⭐⭐ **Run means "sweep" when knobs are armed.**
     *
     * ⚠⚠ One button, not two. The arming is visible in the run bar with its
     * own release, so "why did Run take twenty minutes" is answerable by
     * looking at the screen — which is the whole reason the chip is there. A
     * separate Batch button beside an armed sweep would leave plain Run quietly
     * ignoring the thing the bar says is on.
     */
    /** ⭐ The node a Default view run opens on, the output; consumed by [runCanvas]. */
    private var runStartsOn: String?
        get() = desk.startsOn
        set(v) { desk.startsOn = v }

    fun runCanvasOrBatch() {
        chatWish = null
        // ⚠ The Chat makes one picture at a time, whatever its flow has armed.
        if (desk.chat) { runCanvas(); return }
        TimedRun.asks(canvas.workflow.graph)?.let { timeAsks = it; return }
        BatchHeat.asks(canvas.workflow.graph, batchRoom.hotFrom(canvas.workflow.graph))?.let { batchAsks = it; return }
        // ⭐ A Default view run focuses its output page, where the run's frame is drawn (2026-10-10): the other pages stay a swipe away.
        // Elsewhere a sweep shows the canvas ([runCanvas]'s rule). ⚠ The Chat has no Run and stays where it is (Abraham, 2027-01-01).
        val output = if (mainView == MainView.NODES) {
            canvas.workflow.graph.nodes.lastOrNull { it.type == MediaOutputNode.name }?.id
        } else null
        runStartsOn = output
        canvas = canvas.copy(editing = output, cropRequest = null)
        val axes = BatchParams.axesOf(canvas.workflow.graph)
        val timed = TimedRun.on(canvas.workflow.graph)
        if (axes.isEmpty() && timed == null) { runCanvas(); return }
        runStartsOn = null
        runBatch(BatchSpec(axes), timed)
    }

    /**
     * What the armed sweep is about to cost — for the confirm, before it runs.
     *
     * ⚠ `lastSampleMs` is the LAST measured render, so the estimate is this
     * device and this model rather than a constant that is wrong everywhere but
     * here. Null until something has been rendered.
     */
    var lastRunMs: Long?
        get() = desk.lastRunMs
        private set(v) { desk.lastRunMs = v }

    /**
     * ⚠ Pictures a cancelled Run had already landed ([keepLanded]): [lastRunMs] is another run's total for them, so they
     * show none and keep none, a look tried on them after it included. Emptied when a Run ends whole.
     */
    private var partialRun: Set<String>
        get() = desk.partialRun
        set(v) { desk.partialRun = v }

    /**
     * ⭐ Whether [lastRunMs] is the total of the Run that made [imageId] on [nodeId], or of the original a look on it was
     * made from ([PostLooks]). ⚠ False for a cancelled Run's picture: the last total is another run's.
     */
    internal fun ranWhole(nodeId: String?, imageId: String?): Boolean =
        imageId !in partialRun && nodeId?.let { postLooks.of(it)?.original?.imageId }.let { it == null || it !in partialRun }

    fun batchEstimate(): BatchEstimate =
        estimateBatch(BatchParams.runCount(canvas.workflow.graph), lastRunMs, lastResultBytes)

    private var lastResultBytes: Long? = null

    /** ⭐ [graph] names no context key: [backendRefusal]'s question, asked as [runCanvas] asks it. */
    private fun graphNamesNoKey(graph: Graph): Boolean =
        runCatching { contextKeyModels(graph, typesFor(graph)).isEmpty() }.getOrDefault(false)

    /**
     * ⭐ Why Run could not even start — ONE sentence for Run and for a sweep.
     *
     * ⚠ They had two: a sweep said "see Settings > Diagnostics" and never said
     * "no model installed", while Run said "see the harness log" (a screen the
     * user reaches only through Settings). The design review, 2026-09-15.
     *
     * ⚠⚠⚠ **And "see Settings > Diagnostics" pointed at a screen that was
     * DELETED on 2026-09-19**, three days before a user followed it. Reported
     * 2026-09-21 while importing a community FLUX checkpoint. It is the doc
     * rule applied to UI copy — *a superseded claim is worse than no claim* —
     * and the fix is not a better pointer: the backend had already said exactly
     * what was wrong, and nothing showed it.
     *
     * ⇒ **Say the reason here** ([BackendProcess.failureReason]). The chip is
     * the only surface a person sees when a run refuses, so the one line that
     * explains it belongs in the chip, not behind a navigation path.
     */
    private fun backendRefusal(namesNoKey: Boolean): String {
        if (!namesNoKey &&
            ModelCatalog.byId(SelectedModel.id)?.installed(getApplication()) != true
        ) {
            return "no model installed. Open Models and download one"
        }
        // ⭐ CHECK-A, missed 2: a start that REFUSED said why, for a person ([BackendProcess.lastRefusal]); the child's
        // output below is an older launch's then. ⚠ Settings draws [lowRam]: a route switched off by the refusal shows off.
        BackendProcess.lastRefusal?.let {
            lowRam = Prefs.lowRam(getApplication())
            return it
        }
        // ⚠ The backend's own words, trimmed to the root cause. A checkpoint the
        // engine cannot load says so by name ("parsing ComfyUI quantization
        // metadata tensor failed"), which is the difference between "try another
        // file" and "this app is broken".
        val why = BackendProcess.failureReason()
        val base = if (why != null) "the backend would not start. $why" else "the backend would not start"
        // ⭐ The one setting left after the unshared retry ([SpillFill.suggestLowRam]).
        return if (SpillFill.suggestLowRam(getApplication(), SelectedModel.id, BackendProcess.newestLaunch())) {
            "$base. Turn on SDXL low RAM mode in Settings and run again"
        } else base
    }

    /**
     * ⭐⭐ A run that ENDS without reporting a total must not keep saying
     * "starting…".
     *
     * ⚠⚠ Reported from the phone 2026-09-15: Run with no model installed set a
     * running log, refused at `ensureBackend`, and returned — so the panel sat
     * on "starting…" with its clock ticking, forever, under the error that said
     * why. Any early return, throw or cancel did the same. ⇒ Settled in
     * [run]'s `finally`, so no future exit path can forget it: a run that never
     * reached a node goes back to idle (the error chip says why); one that did
     * stops its clock and keeps its lines.
     */
    private fun settleRunLog() {
        val log = runLog
        if (!log.running) return
        runLog = if (log.lines.isEmpty()) {
            com.abrah.nightmare.canvas.RunLogState()
        } else {
            log.copy(
                startedAtMs = 0L, now = null, step = null,
                totalMs = android.os.SystemClock.elapsedRealtime() - log.startedAtMs,
            )
        }
    }

    /**
     * ⭐ GitHub #154, the user's call (2026-11-29): a Run that failed only because the app just LEARNED something
     * (a budget lifted or lowered, a spill-fill size, op fusions off) runs once more by itself instead of asking for
     * "press Run again". Once: the retry's own failure is shown as it is.
     */
    private var retryAfterLearning = false
    private var autoRetry = false
    private var lastPinned: Map<String, Map<String, String>> = emptyMap()

    fun runCanvas(): String? = runCanvas(auto = false)

    /** [pinned]: seeds for this Run alone ([HarnessOps.runWorkflow]). */
    private fun runCanvas(auto: Boolean, pinned: Map<String, Map<String, String>> = emptyMap()): String? = run("canvas", ::canvasModels) {
        autoRetry = auto
        // ⚠ The same Run begun again by itself keeps its seeds.
        val pinned = if (auto) lastPinned else pinned
        lastPinned = pinned
        BackendProcess.runStarts(repeat = auto)
        lookKeeper.flush()
        releaseBeforeRun()
        // ⭐⭐ **Run shows the CANVAS** — the user's call, 2026-09-23: the node
        // sheet closes so the run is watched where it happens, and its errors
        // land where they are already shown. ⚠ `editing` is then the signal
        // that the person opened something DURING the run ([openOutputAfter]).
        // ⭐ …except a Default view run, which starts ON the output ([runStartsOn]).
        canvas = canvas.copy(editing = runStartsOn, cropRequest = null)
        runStartsOn = null
        fitChainedImageToImage()
        aRunStarts()
        runError = null
        failure = null
        runAskedFor = null
        runWaits = null
        // ⚠ `elapsedRealtime`, not `currentTimeMillis`: a clock correction
        // mid-render must not make the timer jump or go backwards.
        runLog = com.abrah.nightmare.canvas.RunLogState(
            startedAtMs = android.os.SystemClock.elapsedRealtime()
        )

        statusStarts(asRun(canvas.workflow).graph)

        // ⭐⭐⭐ Refused BEFORE the backend is even started: a render with nowhere
        // to go would cost 24 seconds and show the user nothing, because a
        // renderer no longer draws its own result ([NodeType.showsResult]).
        // ⚠ Named, with the fix in the sentence — the run log's red line is the
        // only thing a user on the canvas can see.
        val orphans = runCatching {
            rendersNowhere(canvas.workflow.graph, typesFor(canvas.workflow.graph))
        }.getOrDefault(emptyList())
        if (orphans.isNotEmpty()) {
            runError = orphans.joinToString(", ") + " has nowhere to send its picture. " +
                "connect an Output node"
            history.node(orphans.first(), runError.orEmpty(), bad = true)
            runLog = runLog.copy(
                lines = runLog.lines + com.abrah.nightmare.canvas.RunLine(
                    orphans.first(), runError.orEmpty(), bad = true,
                ),
            )
            return@run
        }

        // ⭐ Start the backend if it is not up. A person pressing Run should not
        // have to know that a server process exists, let alone find the harness
        // screen to launch it -- which is what the app required until now.
        // ⚠ Shared with the headless op via HarnessOps, so the two front ends
        // cannot drift on the one path a user actually takes.
        // ⚠ A graph naming no context key (upscale-only, or all app-side) needs
        // a server but NOT a checkpoint. Launching one the ordinary way held
        // ~1.2 GB of SD pipeline for nothing -- and made the load readout name a
        // model the flow was not using.
        val namesNoKey = runCatching {
            contextKeyModels(canvas.workflow.graph, typesFor(canvas.workflow.graph)).isEmpty()
        }.getOrDefault(false)
        if (!modelsPresentOrAsk()) return@run
        keepRandomPrompt()
        cutCharacters()

        // ⭐⭐ The flow AS IT RAN, which is what its pictures are kept with ([ranFlows]). ⚠ GitHub #119: autosave read the
        // canvas when the render ENDED, so a prompt typed for the next run while this one rendered was filed with this
        // picture ("output A has output B's prompts in the info page").
        // ⭐ …naming the upscaler it runs with where an Output names none ([MediaOutputNode.nameUpscaler]).
        // ⭐ Whatever runs here is one picture ([runBatch] has a sweep), Chat's run of an armed flow too.
        // ⭐ [own]: the same with the flow's own switches, which is what a change made while it rendered is told from ([syncPostAfter]).
        val own = canvas.workflow.let { it.copy(graph = MediaOutputNode.nameUpscaler(BatchParams.released(it.graph))) }
        val ran = asRun(own).let { it.copy(graph = MediaOutputNode.nameUpscaler(it.graph)) }
        val fixed = PromptPrefix.of(getApplication(), ran.graph)
        val beside = withContext(Dispatchers.IO) { besideNow(ran.graph) }
        // ⚠ After the copy: what is typed while the model loads is the next Run's ([runBatch] too).
        if (!ops.ensureBackendFor(ran.graph, typesFor(ran.graph))) {
            runError = backendRefusal(namesNoKey)
            return@run
        }
        nextRunCarriesOn = !ops.rollsSeeds(ran.graph)
        // ⭐ TG-046: the Output pictures a live preview replaced, to put back if the run makes no picture there.
        val livePrior = HashMap<String, Pair<String, Float>?>()
        liveRunActive = true
        val at = desk
        // ⭐ Audit V3-4: a Cancel leaves `runWorkflow` by exception, so the lines after it never ran and the Output kept
        // the forming frame as if it were the result. ⇒ In a `finally`, only when the run did not come back.
        var landed = false
        val outputsDone = LinkedHashMap<String, Value>()
        val objects = HashMap<String, Value.Object>()
        val made = LinkedHashMap<String, Value>()
        val widths = HashMap<String, Pair<String, Int>>()
        val r = try { ops.runWorkflow(
            ran,
            fixed = fixed,
            pinned = pinned,
            // ⚠ From the thread that reads the engine's answer.
            onPreview = { id, bytes -> on(at) { showLivePreview(id, bytes, livePrior) } },
            // ⭐ Named before it runs, so a 24 s sampler is a node with a name
            // rather than a frozen screen.
            onStart = { id, _ ->
                logNodeStart(id)
                // ⭐ Which node, and the RAM free as it starts: survives a phone restart ([CrashReport.stage]).
                CrashReport.stage(getApplication(), id)
            },
            onNode = ::noteNodeRun,
            onSaid = { id, what -> if (what is Said.Alert) toast(what.text) else said(id, what) },
            onDone = ::statusDone,
            // ⭐ An Output's picture as soon as it lands (#7221), not after the video behind it.
            // ⚠ Outputs only: a sampler's own preview is still drawn once, after the run.
            onValue = { id, v ->
                showDrawn(ran.graph, id, v, livePrior)
                notePost(ran.graph, widths, id, v)
                if (ran.graph.byId[id]?.type == MediaOutputNode.name) outputsDone[id] = v
                else if (v is Value.Object) objects[id] = v
                noteMade(made, id, v)
                if (canvas.workflow.graph.byId[id]?.type == MediaOutputNode.name) {
                    shownPreview(id, v)?.let {
                        canvas = canvas.copy(previews = canvas.previews + it)
                        // ⭐ The full log's times ([PictureTimes]); logcat for a phone run read from the PC.
                        RunFacts.pictureShown()?.let { t -> android.util.Log.i("PictureTimes", t) }
                    }
                }
                // ⭐ A video as it lands, finished or so far ([NodeCtx.onSoFar]: parts, a chain's film, an object before its repainting), on its
                // node and on the Output it feeds, so a long clip is watched as it grows (the user's ask, 2026-10-31).
                // The run's end writes the final ones over these.
                val landed = when (v) { is Value.Video -> v.path; is Value.Object -> v.path; else -> null }
                if (landed != null) {
                    val g = canvas.workflow.graph
                    val ids = listOf(id) + g.nodes.filter { n ->
                        n.type == MediaOutputNode.name && n.inputs.values.any { it.node == id }
                    }.map { it.id }
                    canvas = canvas.copy(
                        // ⚠ A still (one frame) is a picture: no clip on its node ([com.abrah.nightmare.canvas.videosAfter]).
                        videos = if (v is Value.Video && v.isStill) canvas.videos - ids.toSet() else canvas.videos + ids.associateWith { landed },
                        previews = canvas.previews + ids.mapNotNull { shownPreview(it, v) },
                    )
                }
            },
            onProgress = { id, step, total ->
                canvasStatus[id] = NodeStatus(progress = runLog.nodeStep(step, total))
                logProgress(id, step, total)
            },
            onPhase = { _, ph -> if (runLog.phase != ph) runLog = runLog.copy(phase = ph) },
            // ⭐⭐ A long node's own narration, live in the panel.
            //
            // ⚠⚠ Reported from the phone 2026-09-12: the video node ran for 25 s
            // with the panel showing one name and 0%, because the pipeline's
            // stage lines only ever reached logcat. A percentage that sits at
            // zero while three gigabytes are mapped is not wrong, it is just not
            // an answer to "is this doing anything".
            //
            // ⚠ Appended, not trimmed here: the panel already renders only its
            // last MAX_LINES and scrolls, so a second cap in the state would
            // throw away history the panel is capable of showing.
            onLog = ::noteLog,
        ).also { landed = true } } finally {
            if (!landed) {
                liveRunActive = false
                canvas = canvas.copy(previews = com.abrah.nightmare.canvas.restoreLiveFrames(canvas.previews, livePrior))
                dropLiveFrames()
                keepLanded(MediaOutputNode.withSoFar(ran.graph, outputsDone, objects), ran.asMade(), fixed, made, stopped = true, own = ops.upscaleSwitch.asMade(own.graph))
            }
        }
        // ⭐ Filed as it was made, and a switch turned on again since is a change to that.
        val asMade = ran.asMade()
        val ownAsMade = own.asMade().graph
        // ⚠ `startedAtMs = 0` stops the panel's ticking clock; `totalMs` is what
        // it shows instead, so the cost of the run survives the run.
        runLog = runLog.copy(
            startedAtMs = 0L,
            now = null,
            step = null,
            totalMs = r.totalMs,
        )
        // ⚠ Remembered so a sweep can say "about 21 minutes" from a MEASURED
        // render rather than from a constant — `estimateBatch`.
        lastRunMs = r.totalMs
        learnTime(ran.graph, r)
        partialRun = emptySet()
        // ⭐ Every image the graph produced, attached to the node that made it.
        // ⚠ Aspect ratio included: the canvas lays a node out around the
        // picture's own shape so the preview is never stretched.
        // ⚠⚠ A RENDERER does not draw its own result — `core.output` does
        // ([NodeType.showsResult]). Without this filter the picture appears
        // twice, on the node that made it and on the node that says where it
        // goes, and the first one reads as the end of the flow.
        val shown = r.outputs.mapNotNull { (id, v) -> shownPreview(id, v) }.toMap()
        liveRunActive = false
        if (shown.isNotEmpty()) canvas = canvas.copy(previews = canvas.previews + shown)
        // ⭐ TG-046: an Output that showed the picture forming but got no picture (a failure, a Cancel) shows what it had.
        val unfinished = livePrior.filterKeys { it !in shown }
        if (unfinished.isNotEmpty()) canvas = canvas.copy(
            previews = canvas.previews - unfinished.keys + unfinished.mapNotNull { (k, v) -> v?.let { k to it } },
        )
        dropLiveFrames()
        // ⭐⭐ …and what EVERY node rendered, shown or not ([CanvasState.rendered]).
        canvas = canvas.copy(rendered = canvas.rendered + renderedBy(r))
        // ⚠⚠ **Re-frame downstream, now that `rendered` just moved.** A
        // FRAMING node (i2i, inpaint) fed by a sampler upstream reads its
        // picture through `pictureInto`, which resolves to `rendered[up]` for
        // a renderer — but its CANVAS BOX preview is a cached bitmap in
        // `canvas.previews`, written only by [applyFramedPreviews], and this
        // Run just updated `rendered` through a DIFFERENT assignment than the
        // one `updateCanvas` watches for that trigger. Without this, a chain
        // like generate → inpaint left the downstream node's box showing
        // whatever it had before this Run — stale or blank — until the next
        // edit happened to call [refreshPreviews] on its own. Reported
        // 2026-09-18. ⚠ Direct, not the debounced [refreshPreviews]: a Run
        // already took real time, so there is nothing left to coalesce.
        applyFramedPreviews()
        // ⭐ …and the clips, so the node that made one can offer to play it.
        // ⚠ Kept beside the previews rather than inside them: a poster is a
        // picture like any other, and the clip is the thing it is a still OF.
        // ⚠ A one-frame clip is a picture and leaves its node without one ([com.abrah.nightmare.canvas.videosAfter]).
        val videos = com.abrah.nightmare.canvas.videosAfter(canvas.videos, r.outputs)
        if (videos != canvas.videos) canvas = canvas.copy(videos = videos)
        rememberRanFlow(r, asMade, fixed, beside)
        noteObjects(ran.graph, r.outputs)

        // ⭐⭐⭐ **Autosave**: the output node says every Run is worth keeping,
        // so it is kept here — with the flow, the seed and the prompt, exactly
        // as the disk button would.
        //
        // ⚠⚠ HERE rather than inside the node: keeping needs the store, the
        // workflow and the batch label, none of which a `NodeType.run` can
        // reach ([MediaOutputNode]). ⚠ Keyed on the picture the OUTPUT node
        // holds, so a graph with two branches keeps the one it was told to.
        //
        // ⭐⭐ A Run with SEVERAL outputs is kept as one group, the way a sweep
        // is: a shared `batchId` puts its pictures side by side in Results and
        // the viewer walks them together, each labelled with the output node it
        // came from. The user's call, 2026-09-19. ⚠ A single output keeps no
        // batch, so an ordinary Run reads exactly as it always did.
        if (MediaOutputNode.autosaves(ran.graph)) {
            autosaveOutputs(r.outputs, asMade)
            keepChainParts(r, asMade)
        }
        keepLanded(emptyMap(), asMade, fixed, made, own = ownAsMade)
        // ⚠ An upscaler installed later must not enlarge what the Chat left as it was drawn ([PostLooks.syncAll]).
        if (ran.graph != own.graph) stoppedPlain = stoppedPlain + ran.graph.nodes.filter { it.type == MediaOutputNode.name }
            .flatMap { listOfNotNull(it.id, it.inputs["media"]?.node) }.mapNotNull { r.outputs[it]?.previewImage()?.id }

        afterCanvasRun(r)
        offerDownloadFor(r)
        r.error?.let { runFailed(it) }
        // ⭐⭐ A node WAITING on a person ([NeedsInput]): say why, FIT it to the
        // picture that was just made, and open its CROP tab on that picture
        // (the user's call, 2026-09-17: frame first, then paint). ⚠ Not
        // [runError]: nothing failed.
        // ⚠ The same [autoFraming] a new photo gets — the resolution or aspect
        // closest to the GENERATED picture's shape, then the whole of it framed.
        // ⚠ Only a node with nothing painted waits for this reason, so there is
        // no painting for the refit to move.
        stopForPerson(r)
        // ⚠ A graph can complete with a FAILED node and no graph-level error;
        // saying nothing then is the same silence in a different disguise.
        if (r.error == null) {
            val bad = r.runs.firstOrNull { it.outcome == Outcome.FAILED }
            if (bad != null) runError = "${bad.id}: ${bad.detail}"
        }
        openOutputAfter(r)
        syncPostAfter(ownAsMade)
    }

    /** ⭐ A flow as its Run really made it ([UpscaleSwitch.asMade]). */
    private fun com.abrah.nightmare.canvas.Workflow.asMade() = ops.upscaleSwitch.asMade(graph).let { if (it === graph) this else copy(graph = it) }

    /** ⭐ Autosave for the Outputs of [ran] that hold a picture in [values]: a Run's end, or what a Cancel had already made. */
    private fun autosaveOutputs(values: Map<String, Value>, ran: com.abrah.nightmare.canvas.Workflow, whole: Boolean = true,
        /** The flow each Output's picture is kept with. */
        flowOf: (String) -> com.abrah.nightmare.canvas.Workflow = { ran },
    ) {
        val outs = ran.graph.nodes
            .filter { it.type == MediaOutputNode.name }
            .mapNotNull { n -> values[n.id]?.previewImage()?.id?.let { n.id to it } }
            // ⚠ Two outputs wired to ONE picture keep it once. `kept` below
            // cannot catch that: it is not refreshed until these saves land.
            .distinctBy { it.second }
            .onEach { (node, id) ->
                bindKept(node, id)
            }
            // ⚠ Not already there: a Run that changed nothing is served from
            // the cache and would otherwise keep a second copy every press.
            .filter { (_, id) -> kept.none { it.imageId == id } }
        val batchId = if (outs.size > 1) "b" + System.currentTimeMillis() else null
        // ⭐ Which Output of several, also when a Cancel left one picture only ([enlargedFlow]).
        val several = ran.graph.nodes.count { it.type == MediaOutputNode.name } > 1
        outs.forEach { (node, id) ->
            keepResult(
                id, flowOf(node),
                batchId = batchId,
                batchLabel = if (several) node else "",
                auto = true,
                from = node,
                whole = whole,
            )
        }
    }

    /**
     * ⭐ Audit CK-V2: a Cancel (or a throw) skips the end of the Run, so a picture that had already landed on an Output, with
     * a video still rendering behind it, was never autosaved. ⚠ Its own node times are kept; the whole flow's is not known.
     * [made]: what every node made, for the Outputs that never got theirs ([showPlain]).
     */
    internal fun keepLanded(
        values: Map<String, Value>, ran: com.abrah.nightmare.canvas.Workflow,
        fixed: Map<String, String> = PromptPrefix.of(getApplication(), ran.graph),
        made: Map<String, Value> = emptyMap(),
        stopped: Boolean = false,
        /** The flow's own settings when the Run began, where [ran] has others ([asRun]). */
        own: Graph = ran.graph,
    ) {
        val plain = MediaOutputNode.plainPictures(ran.graph, made)
        if (values.isEmpty() && plain.isEmpty()) return
        val flow = MediaOutputNode.asPlain(ran, plain.keys)
        val done = values.mapNotNull { (id, v) -> v.previewImage()?.let { id to it.id } }.toMap()
        val named = ran.namingModels()
        for (id in done.values) { ranFlows[id] = named; ranFixed[id] = fixed; openedTook.remove(id) }
        partialRun = partialRun + done.values
        canvas = canvas.copy(rendered = canvas.rendered + done)
        showPlain(plain, flow, fixed, stopped)
        // ⭐ An object whose repainting was stopped: [noteObjects] comes only with a Run that ends, and the next one clears the lines its seeds are in.
        for (id in values.keys) ran.graph.byId[id]?.takeIf { MediaOutputNode.takesObject(ran.graph, it) }?.let { n -> canvas.videos[n.inputs.getValue("media").node] }?.let { noteRolled(ran.graph, it) }
        if (MediaOutputNode.autosaves(ran.graph)) autosaveOutputs(values + plain, ran, whole = false) { if (it in plain) flow else ran }
        // ⚠ The flow as it RAN: against [flow] the switched-on Upscale would read as a change, and the enlargement just cancelled start again.
        syncPostAfter(own)
    }

    /**
     * ⭐ What this Run made itself, for [showPlain]. ⚠ The executor tells a cached value too: with the seed locked, Run again and Cancel put
     * the small picture over the enlarged one, and in Results beside it, though nothing was drawn. [noteNodeRun] has the outcome by then.
     */
    internal fun noteMade(made: MutableMap<String, Value>, id: String, v: Value) {
        if (canvasStatus[id]?.outcome == Outcome.RAN) made[id] = v
    }

    /** ⭐ Pictures whose enlargement was stopped with its Run ([PostLooks.Host.stopped]). */
    private var stoppedPlain: Set<String>
        get() = desk.stoppedPlain
        set(v) { desk.stoppedPlain = v }

    /**
     * ⭐ Outputs whose Run ended by a Cancel or a failure before they had a picture, most often while they enlarged it: the drawn picture
     * is shown there as it is. Without this it was gone, for the next Run rolls another seed. [flow]: with their steps off ([MediaOutputNode.asPlain]).
     */
    private fun showPlain(plain: Map<String, Value.Image>, flow: com.abrah.nightmare.canvas.Workflow, fixed: Map<String, String>, stopped: Boolean) {
        if (plain.isEmpty()) return
        if (stopped) stoppedPlain = stoppedPlain + plain.values.map { it.id }
        for (v in plain.values) { ranFlows[v.id] = flow; ranFixed[v.id] = fixed; openedTook.remove(v.id) }
        partialRun = partialRun + plain.values.map { it.id }
        val from = plain.mapNotNull { (id, v) -> flow.graph.byId[id]?.inputs?.get("media")?.let { it.node to v.id } }
        canvas = canvas.copy(
            previews = canvas.previews + plain.mapNotNull { (id, v) -> shownPreview(id, v) },
            rendered = canvas.rendered + from + plain.mapValues { it.value.id },
            videos = canvas.videos - plain.keys,
        )
    }

    /**
     * ⭐ The picture has landed: the looks start from it, and a post-processing change made WHILE it rendered is applied to
     * it now. ⚠ Only a change: a step the run itself could not take (a picture too large to enlarge) has already said why.
     */
    private fun syncPostAfter(ran: Graph) {
        viewModelScope.launch {
            while (busy) kotlinx.coroutines.delay(50)
            for (n in canvas.workflow.graph.nodes) {
                if (n.type != MediaOutputNode.name) continue
                postLooks.follow(n.id)
                val was = ran.byId[n.id] ?: continue
                if (PostSteps.read(was) != PostSteps.read(n)) postLooks.sync(n.id, PostSteps.read(was))
                if (com.abrah.nightmare.three.ObjectNode.switched(was, n)) syncObject(n.id)
            }
        }
    }

    // ---- repainting the 3D object that is there -----------------------------------------------------

    private val objectLooks = com.abrah.nightmare.three.ObjectLooks()

    /** The Run that repaints, on these seeds: a test stands in for it. */
    internal var repaintRuns: (Map<String, Map<String, String>>) -> String? = { runCanvas(auto = false, pinned = it) }

    /** ⭐ The Output whose object a Run of [syncObject]'s own repaints. */
    private var repainting: String?
        get() = desk.repainting
        set(v) { desk.repainting = v }

    /** ⭐ …what it is to have then, and whether a switch was turned while it went on. */
    private var repaintFor: com.abrah.nightmare.three.ObjectNode.Steps?
        get() = desk.repaintFor
        set(v) { desk.repaintFor = v }
    private var repaintAgain: Boolean
        get() = desk.repaintAgain
        set(v) { desk.repaintAgain = v }

    /** ⭐ The Output whose repainting stopped at a download's window, for that window's Run ([runFromWindow]). Null once it is closed. */
    private var repaintWaits: String?
        get() = desk.repaintWaits
        set(v) { desk.repaintWaits = v }

    /**
     * ⭐⭐ "Add details from image" and "Repaint with Klein 4B" work on the object that is THERE, as the picture switches do (Abraham, 2027-01-01): on,
     * the step is done now; off, the object without it is back, and on again the one with it. The step is a Run on that object's own seed, so the object comes
     * from the node cache and progress and Cancel are a Run's. ⚠ Only while the flow is still the one that made it: with anything
     * else changed the switch waits for the next Run, for this one would make another object.
     */
    internal fun syncObject(out: String): Boolean {
        val g = canvas.workflow.graph
        val n = g.byId[out]?.takeIf { MediaOutputNode.takesObject(g, it) } ?: return false
        val source = n.inputs.getValue("media").node
        val plain = canvas.videos[source] ?: return false
        val shown = canvas.videos[out] ?: return false
        val want = com.abrah.nightmare.three.ObjectNode.steps(n)
        if (repainting == out) {
            repaintAgain = true
            if (want != repaintFor) cancelRun()
            return false
        }
        // ⚠ A Run is going: asked again once it has landed ([syncPostAfter]).
        if (busy) return false
        objectLooks.of(plain, want)?.let { look ->
            if (look.file != shown) showObject(out, look)
            return false
        }
        if (want == com.abrah.nightmare.three.ObjectNode.stepsOf(plain, plain) || !objectLooks.has(plain, shown)) return false
        // ⚠ The Output's: a stopped Run notes what landed there alone.
        val poster = canvas.rendered[out] ?: return false
        val made = ranFlows[poster]?.graph ?: return false
        if (!com.abrah.nightmare.three.ObjectLooks.sameObject(made, g, source, out, typesFor(g))) return false
        val seed = objectLooks.seeds[plain] ?: seedShownOn(out, setOf(com.abrah.nightmare.three.ObjectNode.name)) ?: return false
        objectLooks.seeds[plain] = seed
        // ⚠ A seed typed since wins over a pinned one: that is another object too.
        val typed = g.byId.getValue(source).params["seed"]?.trim().orEmpty()
        if (typed.isNotEmpty() && typed != "0" && typed != seed) return false
        // ⭐ What came before the object keeps the object's own seeds, what stands beside it those of what it shows now.
        fun feeding(from: Collection<String>): Set<String> = LinkedHashSet<String>().also { seen ->
            val todo = ArrayDeque(from)
            while (todo.isNotEmpty()) todo.removeFirst().let { if (it != source && it != out && seen.add(it)) g.byId[it]?.inputs?.values?.forEach { i -> todo += i.node } }
        }
        val before = feeding(g.byId.getValue(source).inputs.values.map { it.node })
        val pins = objectLooks.others[plain].orEmpty().filterKeys { it in before } + desk.newestSeeds.filterKeys { it in g.byId && it !in before && it != source }
        // ⚠ One nobody has any more (the app was closed since): this Run would make another object, or anew what is there beside it, a song of minutes. The switch waits for the next one.
        val there = before + feeding(canvas.videos.keys + canvas.rendered.keys)
        if (ops.rollsSeeds(Graph(g.nodes.filter { it.id in there }.map { it.copy(params = it.params + pins[it.id].orEmpty()) }))) return false
        runStartsOn = canvas.editing
        if (repaintRuns(pins + (source to mapOf("seed" to seed))) != null) return false
        repainting = out
        repaintFor = want
        repaintAgain = false
        val job = runJob
        viewModelScope.launch {
            job?.join()
            repainting = null
            // ⚠ A download it needs is offered: the switch stays on for that window's Run.
            if (missingModel != null) { repaintWaits = out; return@launch }
            if (repaintAgain && syncObject(out)) return@launch
            // ⭐ Stopped or failed: the object is as it was, and the switches say so.
            val now = canvas.videos[out]?.takeIf { objectLooks.has(plain, it) } ?: return@launch
            val node = canvas.workflow.graph.byId[out] ?: return@launch
            val has = com.abrah.nightmare.three.ObjectNode.stepsOf(plain, now).params()
            val says = com.abrah.nightmare.three.ObjectNode.steps(node).params()
            val wrong = has.filter { (k, v) -> says[k] != v }
            if (wrong.isNotEmpty()) {
                canvas = wrong.entries.fold(canvas) { c, (k, v) -> c.setParam(out, k, v) }
                saveWorkflow()
            }
        }
        return true
    }

    private fun showObject(out: String, look: com.abrah.nightmare.three.ObjectLooks.Look) {
        ops.images.put(look.still, id = look.poster)
        canvas = canvas.copy(
            previews = canvas.previews + (out to (look.poster to look.still.width.toFloat() / look.still.height)),
            rendered = canvas.rendered + (out to look.poster), videos = canvas.videos + (out to look.file),
        )
        val flow = ranFlows[look.poster]?.let { it.copy(graph = it.graph.withParams(out, look.steps.params())) } ?: return
        ranFlows[look.poster] = flow
        if (MediaOutputNode.autosaves(canvas.workflow.graph)) autosaveOutputs(
            mapOf(out to Value.Object(look.file, look.triangles, look.still.width, look.still.height, look.poster)), flow, whole = false,
        )
    }

    /** ⭐ The seeds this Run rolled, for a repainting of the object in [plain]. */
    private fun noteRolled(g: Graph, plain: String) {
        val rolled = g.nodes.associate { it.id to com.abrah.nightmare.canvas.rolledSeedsIn(canvasStatus[it.id]?.detail) }.filterValues { it.isNotEmpty() }
        objectLooks.others[plain] = objectLooks.others[plain].orEmpty() + rolled
    }

    /** ⭐ Each object [values] holds, as it was made and after its steps, for the switches to go between. */
    internal fun noteObjects(g: Graph, values: Map<String, Value>) {
        for (n in g.nodes) {
            if (!MediaOutputNode.takesObject(g, n)) continue
            val plain = values[n.inputs.getValue("media").node] as? Value.Object ?: continue
            com.abrah.nightmare.canvas.seedFor(g, n.id, setOf(com.abrah.nightmare.three.ObjectNode.name)) { canvasStatus[it]?.detail }?.let { objectLooks.seeds.putIfAbsent(plain.path, it) }
            noteRolled(g, plain.path)
            for (v in listOfNotNull(plain, values[n.id] as? Value.Object)) shownPixels(v.posterId)?.let { objectLooks.add(plain.path, v, it) }
        }
    }

    // ---- post-processing on the picture that is there -----------------------------------------------

    private val lookCache by lazy { LookCache(java.io.File(getApplication<Application>().cacheDir, "looks")) }

    /** ⭐ An upscale of [postLooks]' own holds the latch, or is letting go of it. */
    private val postRun get() = busy && runLabel == POST_RUN

    /** ⭐⭐ The looks tried on each Output's picture, and the one place that makes them ([PostLooks]). */
    val postLooks: PostLooks get() = desk.looks

    private fun looksFor(of: FlowDesk): PostLooks = PostLooks(viewModelScope + onDesk.asContextElement(of), object : PostLooks.Host {
        override val canvas get() = of.canvas
        override val types get() = nodeTypes
        override fun stopped(imageId: String) = imageId in of.stoppedPlain
        override val busy get() = this@HarnessViewModel.busy && !(postRun && runDesk === of)
        override fun model(upscaler: String) = UpscalerChoice.resolve(getApplication(), upscaler)?.id ?: upscaler
        override fun ready(params: Map<String, String>, original: Look): Boolean {
            if (!PostSteps.on(params, MediaOutputNode.UPSCALE)) return true
            val here = if (MediaOutputNode.UPSCALER_MODEL in params) lookUpscaler(params)?.installed(getApplication()) == true
            else UpscalerChoice.missing(getApplication(), params[MediaOutputNode.UPSCALER].orEmpty()) == null
            if (here) return true
            // ⭐ Made before its upscaler was deleted: the pixels are kept.
            val wanted = UpscaleNode.scaleOf(params[MediaOutputNode.SCALE])
            val scale = shownPixels(original.imageId)?.let { UpscaleNode.fittingScale(it.width, it.height, wanted) } ?: wanted
            return lookCache.has(upscaleFile(original.imageId, scale, params))
        }
        override fun offer(params: Map<String, String>) {
            // ⚠ A switch that went on with it has asked already ([offerSwitchedOn]).
            if (missingModel != null) return
            val spec = (if (MediaOutputNode.UPSCALER_MODEL in params) lookUpscaler(params) else UpscalerChoice.missing(getApplication(), params[MediaOutputNode.UPSCALER].orEmpty()))?.takeIf { it.buildFor(DeviceProbe.caps()) != null } ?: return
            on(of) { missingModel = MissingModel.Upscale(spec) }
            missingForKnob = MediaOutputNode.UPSCALE.knobLabel(getApplication())
        }
        override fun ranWith(imageId: String, nodeId: String) = ranFlows[imageId]?.graph?.byId?.get(nodeId)?.let { n ->
            // ⭐ …and the model that enlarged it, once another one stands behind that button ([PostSteps.keepingUpscale]).
            val p = PostSteps.read(n)
            val by = n.params[MediaOutputNode.UPSCALER_MODEL]?.takeIf { MediaOutputNode.autoUpscales(n) && it != model(p[MediaOutputNode.UPSCALER].orEmpty()) }
            if (by == null) p else p + (MediaOutputNode.UPSCALER_MODEL to by)
        }

        override fun show(nodeId: String, looks: Looks) {
            val now = looks.current
            val base = looks.original
            of.canvas = of.canvas.showing(nodeId, looks)
            // ⚠ The others are on disk: a dozen enlarged pictures in memory is 700 MB.
            for (l in looks.items) if (l.imageId != now.imageId && l.imageId != base.imageId && l.imageId != looks.previous?.imageId && lookCache.has(l.imageId)) {
                ops.images.remove(l.imageId)
                bitmaps.remove(l.imageId)
                strays.remove(l.imageId)
            }
        }

        override fun setSettings(nodeId: String, params: Map<String, String>) {
            of.canvas = of.canvas.setParams(nodeId, params)
            on(of) { saveWorkflow() }
        }

        override suspend fun image(id: String): Bitmap? {
            shownPixels(id)?.let { return it }
            val item = kept.firstOrNull { it.imageId == id && it.videoPath == null }?.id
            return withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    (lookCache.get(id) ?: item?.let { results.full(it, LoadImageNode.MAX_EDGE) })?.also { ops.images.put(it, id = id) }
                }.getOrNull()
            }
        }

        override suspend fun store(bitmap: Bitmap, looks: Looks): String = withContext(kotlinx.coroutines.Dispatchers.IO) {
            val id = ops.images.put(bitmap)
            val base = looks.original.imageId
            // ⚠⚠ The content filter sees every picture that is shown, a look too: this path is not the executor's, which asks it
            // for a Run's. A refusal is thrown, so [PostLooks] puts the look before back; nothing of this one is cached.
            val refused = try {
                com.abrah.nightmare.ContentFilter.screen(getApplication(), ops.images, Value.Image(id, bitmap.width, bitmap.height))
            } catch (e: Exception) {
                if (id != base) ops.images.remove(id)
                throw e
            }
            if (refused != null) {
                if (id != base) ops.images.remove(id)
                throw PostLooks.Failed(refused)
            }
            // ⚠ A full disk loses only the way back to this look, never the look.
            runCatching {
                ops.images.get(base)?.let { lookCache.put(base, it, setOf(id)) }
                lookCache.put(id, bitmap, setOf(base))
            }.onFailure { android.util.Log.w("Harness", "look not cached: ${it.message}") }
            id
        }

        override suspend fun upscale(src: Bitmap, original: Look, params: Map<String, String>) = upscaleLook(src, original, params)
        override fun upscaleMs(original: Look): Long? = lastLookUpscaleMs[original.imageId]

        override fun failed(why: Throwable) {
            val reason = if (why is OutOfMemoryError) text(R.string.post_no_memory) else why.message ?: why.javaClass.simpleName
            say("post-processing: $reason", bad = true)
            failed("look", text(R.string.post_failed, reason), why)
        }

        override fun changed(nodeId: String, looks: Looks) = on(of) { lookChanged(nodeId, looks) }
    })

    /**
     * ⭐ [run], for a caller that waits on [made] for its [block]'s answer. ⚠ Review four: a Cancel can end the run BEFORE
     * its block starts ([run] first marks the backend in use, behind a stop in progress for up to 5 s), and then nothing
     * ever answered: the look's page showed its enlargement in progress for good, with a Cancel that had nothing left to
     * stop. However the run ends, an answer nobody gave is "stopped".
     */
    @androidx.annotation.VisibleForTesting
    internal fun <T> runAnswering(label: String, made: kotlinx.coroutines.CompletableDeferred<T>, block: suspend () -> Unit): String? {
        val refused = run(label, block = block)
        // ⚠ Does nothing to an answer already given.
        // ⚠ No job: the run has ended already, before [run] came back.
        if (refused == null) { runJob?.invokeOnCompletion { made.completeExceptionally(PostLooks.Cancelled()) } ?: made.completeExceptionally(PostLooks.Cancelled()) }
        return refused
    }

    /** ⭐ What each enlargement [upscaleLook] made took, by its cache key; and the last one asked for, by original picture. */
    private val lookUpscaleMs = HashMap<String, Long>()
    private val lastLookUpscaleMs = HashMap<String, Long>()

    /** ⭐ The model a look is enlarged with: the one it names ([PostSteps.keepingUpscale]), else the one behind its button. */
    private fun lookUpscaler(params: Map<String, String>): UpscalerSpec? =
        params[MediaOutputNode.UPSCALER_MODEL]?.let(UpscalerCatalog::byId) ?: params[MediaOutputNode.UPSCALER].orEmpty().let { UpscalerChoice.resolve(getApplication(), it) }
            .takeIf { MediaOutputNode.UPSCALER_MODEL !in params }

    /** ⭐ The name an enlargement is kept under in [lookCache]. */
    private fun upscaleFile(imageId: String, scale: Int, params: Map<String, String>): String {
        val id = params[MediaOutputNode.UPSCALER_MODEL] ?: lookUpscaler(params)?.id ?: params[MediaOutputNode.UPSCALER].orEmpty()
        return "up_" + imageId + "_" + id + "_" + scale + PostSteps.creativityKey(id, params)
    }

    /**
     * ⭐⭐ The enlargement behind a look, through the SAME latch and graph a kept picture's is ([enlarge]), so Cancel, the
     * run line and the wake lock are the Run's own. ⚠ Kept on disk under its own name: a colour changed after it does not
     * enlarge again.
     */
    private suspend fun upscaleLook(src: Bitmap, original: Look, params: Map<String, String>): Bitmap {
        val wanted = UpscaleNode.scaleOf(params[MediaOutputNode.SCALE])
        val scale = UpscaleNode.fittingScale(src.width, src.height, wanted)
            ?: throw PostLooks.TooLarge(text(R.string.run_not_upscaled_too_large, src.width, src.height, UpscaleNode.MAX_OUT_EDGE))
        val key = upscaleFile(original.imageId, scale, params)
        withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { lookCache.get(key) }.getOrNull() }?.let {
            // ⭐ From the cache: the time is the one this enlargement first took, when this session made it.
            lookUpscaleMs[key]?.let { ms -> lastLookUpscaleMs[original.imageId] = ms } ?: lastLookUpscaleMs.remove(original.imageId)
            return it
        }
        // ⚠ After the cache: what an upscaler deleted since has made is still there.
        val spec = lookUpscaler(params) ?: throw PostLooks.Failed(text(R.string.upscale_no_upscaler, params[MediaOutputNode.UPSCALER].orEmpty()))
        if (scale < wanted) toast(text(R.string.run_upscaled_smaller, scale, wanted, UpscaleNode.MAX_OUT_EDGE))
        // ⚠ One that was just stopped is still letting go of the backend.
        kotlinx.coroutines.withTimeoutOrNull(10_000) { while (busy) kotlinx.coroutines.delay(50) }
        val made = kotlinx.coroutines.CompletableDeferred<Bitmap>()
        val refused = runAnswering(POST_RUN, made) {
            upscalingLook = spec.label
            runLog = com.abrah.nightmare.canvas.RunLogState(startedAtMs = android.os.SystemClock.elapsedRealtime(), now = spec.label, stage = text(R.string.upscale_with, spec.label).removeSuffix("…"))
            try {
                val file = withContext(kotlinx.coroutines.Dispatchers.IO) {
                    lookCache.put(original.imageId, src)
                    lookCache.file(original.imageId)
                }
                val (img, fail, took) = enlarge(file, spec, scale, UpscalerChoice.creativityOf(params))
                val bmp = img?.let { ops.images.get(it.id) }
                if (bmp == null) made.completeExceptionally(PostLooks.Failed(fail?.toast ?: "no picture"))
                else {
                    took["upscale"]?.let { ms -> lookUpscaleMs[key] = ms; lastLookUpscaleMs[original.imageId] = ms }
                    withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { lookCache.put(key, bmp, setOf(original.imageId)) } }
                    made.complete(bmp)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                made.completeExceptionally(PostLooks.Cancelled())
                throw e
            } catch (e: Throwable) {
                made.completeExceptionally(e)
            } finally {
                upscalingLook = null
                runLog = runLog.copy(startedAtMs = 0L, now = null, step = null)
            }
        }
        if (refused != null) throw PostLooks.Failed(refused)
        try {
            return made.await()
        } catch (e: kotlinx.coroutines.CancellationException) {
            // ⭐ A newer change took this one's place: the backend is let go of too.
            if (postRun) cancelRun()
            throw e
        }
    }

    /**
     * ⭐⭐ When a run SUCCEEDS, open the output node that got the new picture —
     * the user's call, 2026-09-23.
     *
     * ⚠ Only on success: a stop for a person already opened THAT node
     * ([stopForPerson]), which is the one to look at; a failure stays on the
     * canvas with its error. ⚠ Never over something opened during the run, or
     * over the library: a 25 s video render is long enough to have moved on.
     */
    private fun openOutputAfter(r: GraphRun) {
        // ⚠ The Chat shows its pictures in the conversation: no page of its flow opens.
        if (desk.chat || r.error != null || r.waiting != null || runError != null) return
        if (canvas.editing != null || showWorkflows) return
        val out = canvas.workflow.graph.nodes
            .filter { it.type == MediaOutputNode.name }
            .firstOrNull { r.outputs[it.id]?.previewImage() != null }
            ?: return
        canvas = canvas.copy(editing = out.id)
    }



    internal val ops = HarnessOps(app, object : HarnessOps.Sink {
        // ⚠ These come from threads of the engine's own too: then they are about the flow that is being drawn.
        private fun <T> there(block: () -> T): T = on(onDesk.get() ?: runDesk ?: openDesk, block)
        override fun say(text: String, bad: Boolean) = there { this@HarnessViewModel.say(text, bad) }
        override fun image(bitmap: Bitmap) { this@HarnessViewModel.image = bitmap.asImageBitmap() }
        override fun progress(stepOfTotal: Pair<Int, Int>?) {
            this@HarnessViewModel.progress = stepOfTotal
            if (runLabel != "canvas" && runLabel != "batch") there { statusLine.beside(besideTheRun()) }
        }
        override fun backend(state: BackendState) { this@HarnessViewModel.backend = state }
        override fun loading(model: String?, copied: Float?) = there { statusLine.loading(model, copied) }
        override fun loaded(served: Boolean) = there { statusLine.loaded(served) }
    })

    /**
     * ⚠⚠ `@Synchronized`, and it is not decoration: this CRASHED the app.
     *
     * Ops run off the main thread and several can log at once. The trim below
     * is a check-then-act -- read `log.size`, then `removeRange(200, size)` --
     * and two threads that both pass the check race: the second removes with an
     * index the first has already invalidated.
     * `IndexOutOfBoundsException: toIndex = 201`, thrown on a Dispatchers.IO
     * worker, which takes the whole process with it.
     *
     * ⚠ Measured 2026-09-08 while dragging in the CROPPER, which is the part
     * that made it look like a cropper bug: the crop editor wrote four params
     * per pointer event, each one autosaving, and the failing saves all logged
     * at once. `SnapshotStateList` is safe for single mutations; a compound
     * read-then-mutate is not, whatever the list is.
     */
    /** How a silent engine is stopped: a test counts it. */
    internal var stopsEngine: () -> Unit = { BackendProcess.stop() }

    /** ⭐ Stops the engine when [why] says it went silent ([ENGINE_SILENT]). ⚠ Asked by every way in: a Run, a batch, and Results' upscale and UltraFix. */
    private suspend fun stopIfSilent(why: String): Boolean {
        if (ENGINE_SILENT !in why) return false
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { stopsEngine() }
        backend = BackendState.DOWN
        say("the engine was not responding, so it was stopped. The next Run starts it again", bad = true)
        return true
    }

    /**
     * ⭐ A Run's failure: its words on the bar, and one more Run by itself where the app learned something ([retryAfterLearning]).
     * ⚠ A Cancel while it learns ends here: stopping the engine is a suspension, which throws in a cancelled run, and nothing is asked again.
     */
    @androidx.annotation.VisibleForTesting
    internal suspend fun runFailed(raw: String) {
        runError = learnFromFailure(raw)
        say("canvas: $raw", bad = true)
        // ⚠ Not when the phone is short of memory: the same Run a moment later finds as little.
        if (!autoRetry && runError.orEmpty().let { it.contains("Run again", ignoreCase = true) && text(R.string.run_no_memory) !in it }) retryAfterLearning = true
    }

    /** ⭐ TG-109: [import] gets the CPU as its Run on, and the NPU stays on for every other model. [why] is the engine's own reason. */
    private suspend fun importOffNpu(import: ModelSpec, error: String, why: String?): String {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
        backend = BackendState.DOWN
        DitRoute.offHexAnima(getApplication(), import)
        hangs.settled()
        runOnEpoch++
        DitEngine.refresh(getApplication())
        refreshModels()
        val moved = text(R.string.run_import_off_npu, import.label, text(R.string.mode_tab_run_on))
        say(listOfNotNull(why, moved).joinToString(". "), bad = true)
        return error + why?.let { " ($it)" }.orEmpty() + ". " + moved
    }

    /**
     * ⭐⭐ A run that failed because the checkpoint's spill-fill group was too
     * small ([SpillFill]) — Anima loads its UNet parts DURING the render, so
     * this is where its error appears, not at launch. The size is learned and
     * the backend stopped, so the next Run launches with it; the message says
     * so. Any other failure is returned unchanged.
     */
    private suspend fun learnFromFailure(raw: String): String {
        val error = humanized(raw)
        // ⭐ The NPU stopped in a run with a LoRA: the engine's old rule holds again ([LoraRowRule]). ⚠ Before the silent engine below: that can be the same fault.
        if (LoraRowRule.learn(getApplication(), BackendProcess.launchedWithoutRowRule, BackendProcess.newestLaunch())) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
            backend = BackendState.DOWN
            say("hexagon: the NPU stopped with a LoRA, its wide rows stay off the matrix unit", bad = true)
            return "$error. The app now uses a slower setting for LoRAs. Press Run again"
        }
        // ⭐ An engine that hangs: stopped, or the next Run's request waits behind the one it is stuck in.
        if (stopIfSilent(raw)) return error
        // ⭐ GitHub #154 on 1.6.369: the first render after a Cancel or a crash failed to map. Not this phone's ceiling:
        // the engine starts again clean, and "Run again" in the error repeats the Run once by itself.
        if (BackendProcess.takeCleanRestart()) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
            backend = BackendState.DOWN
            say("the NPU was still busy after the last run was stopped: the engine was restarted, nothing learned", bad = true)
            return error
        }
        // ⭐ GitHub #104: the 8 Gen 1 trial's NPU process died or refused a batch, said by engine `dit/105` at once (it
        // used to wait for ever until Cancel, which ended the trial). It ends here the same way, and "Run again"
        // starts the Run once more on the GPU or CPU by itself.
        // ⭐ Since 1.6.370 the switch is the HexAnima route ([HexAnima]): its runner's failure ends it the same way.
        val onHex = Prefs.v69Npu && BackendProcess.launchedHexAnima && !BackendProcess.launchedHexWan
        val lines = if (onHex) BackendProcess.newestLaunch() else emptyList()
        if (onHex && BackendProcess.hexNoMemory(lines)) return "$error. " + text(R.string.run_no_memory)
        val stopped = onHex && BackendProcess.npuProcessFailed(lines)
        val failed = stopped || onHex && BackendProcess.hexAnimaFailed(lines)
        // ⭐ An import leaves the NPU by itself: at once when its runner said why, at the second in a row when it was gone or did not say.
        BackendProcess.launchedHexImport?.takeIf { onHex && (failed || BackendProcess.hexRunnerGone(lines)) }?.let { import ->
            val sure = stopped || failed && !BackendProcess.hexUnclear(lines)
            return if (sure || hangs.gone(import.id)) importOffNpu(import, error, BackendProcess.hexWhy(lines)) else error
        }
        if (failed) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
            backend = BackendState.DOWN
            Prefs.setLowRam(getApplication(), Prefs.KEY_V69_NPU, false)
            lowRam = Prefs.lowRam(getApplication())
            say(text(R.string.run_v69_npu_off), bad = true)
            return "$error. The NPU stopped on this chip, so the app now uses the GPU or CPU: press Run again"
        }
        // ⭐ Its runner was gone: once is Android's memory, twice in a row names the switch, for Anima and MOSS alike.
        if (onHex && BackendProcess.hexRunnerGone(lines) && hangs.gone()) return "$error. " + text(R.string.run_npu_hangs, text(R.string.dit_v69_npu)).also { say(it, bad = true) }
        // ⭐ The GPU's own program failed twice in a row: closed on this phone ([GpuSteps.failed]).
        if (GpuSteps.takeClosed()) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
            backend = BackendState.DOWN
            refreshModels()
            return error
        }
        // ⭐ An MNN model whose GPU crashed or drew nothing: the CPU from now on, and the Run once more by itself ([MnnRoute]).
        if (MnnRoute.learnFailed(
                getApplication(), BackendProcess.lastModelId,
                // ⚠ Waited for, not asked whether it runs: the broken connection arrives before the process is gone ([BackendProcess.awaitExit]).
                if (MnnRoute.lastOnGpu && BackendProcess.awaitExit(1_500)) BackendProcess.lastExit else null, raw,
            )
        ) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
            backend = BackendState.DOWN
            refreshModels()
            say(text(R.string.run_mnn_gpu_off), bad = true)
            return "$error. This phone's GPU could not draw it, so the app now uses the CPU: press Run again"
        }
        // ⭐ A DiT kernel short of VTCM: this phone runs unfused from now on ([HexFallback]).
        if (HexFallback.learn(getApplication(), BackendProcess.newestLaunch())) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
            backend = BackendState.DOWN
            say("hexagon: VTCM too small, op fusions off for this phone", bad = true)
            return "$error. The NPU ran short of its fast memory; the app now uses a safer setting on " +
                "this phone (a little slower). Press Run again"
        }
        val id = BackendProcess.lastModelId ?: return error
        if (!SpillFill.learn(getApplication(), id)) return error
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { BackendProcess.stop() }
        backend = BackendState.DOWN
        say("spill-fill: learned ${SpillFill.describe(getApplication(), id)} for $id", bad = true)
        return "$error. This checkpoint needs a different NPU buffer; the app has adjusted. Press Run again"
    }

    /**
     * ⭐⭐ Every text a person wrote that no shared log may carry, in ONE place: the open flow's, the Chat's, and the run's (a prompt changed
     * since the run is still in the engine's log). ⚠ Whatever leaves the phone asks here, never one flow alone ([ErrorReport.redact]).
     */
    internal fun privateTexts(): List<String> =
        // ⚠ The Chat's is asked for whether it was opened in this start of the app or not: a crash's report comes before anything else.
        listOf(openDesk, chatDesk).let { all -> all.flatMap { RunFacts.privateTexts(it.canvas.workflow.graph) } + RunFacts.privateTexts() + all.flatMap { it.history.privateTexts() } }

    /**
     * ⭐⭐ The report behind an [com.abrah.nightmare.ui.ErrorNotice]'s share
     * icon ([ErrorReport]) — here because this is where the run log, the app
     * log and the canvas's prompts all are. ⚠ Every `prompt`/`negative` on the
     * canvas goes to the redactor, the user's call (2026-10-01). ⭐ [message] null: the full log of a run that did not fail.
     */
    fun errorReport(message: String?, lines: List<com.abrah.nightmare.canvas.RunHistory.Line> = history.run()): String {
        return ErrorReport.build(getApplication(), message, com.abrah.nightmare.canvas.RunHistory.written(lines), privateTexts()) +
            (lastDiagnosis?.let { "\n\n$it" } ?: "") +
            // ⭐ Said again as the last line, as Info says it: people cut a log and send its end.
            "\n\nChip: " + DeviceProbe.caps().name
    }

    /** ⭐ The report of [of]'s last Run that failed or was cancelled: a result keeps its own, and that one made none. Null: none yet. */
    suspend fun lastFailedLog(of: FlowDesk = desk): String? {
        // ⚠ Tapped in the moment the run ended, it is still being written; on a full phone it never is, so memory comes first.
        of.failedLog?.let { return it.await() }
        return withContext(Dispatchers.IO) { runCatching { failedLogFile(of).takeIf { it.isFile }?.readText() }.getOrNull() }
    }

    private fun failedLogFile(of: FlowDesk) = java.io.File(getApplication<Application>().filesDir, if (of.chat) "last_failed_run_chat.txt" else "last_failed_run.txt")

    /** ⚠ The lines are read NOW: a Run that starts by itself after this one begins its own. */
    internal fun keepFailedLog(message: String?) {
        val lines = history.run()
        val file = failedLogFile(desk)
        desk.failedLog = viewModelScope.async(Dispatchers.IO) {
            val report = runCatching { errorReport(message, lines) }.getOrNull() ?: return@async null
            runCatching { file.writeText(report) }
                .onFailure { android.util.Log.w("Harness", "could not keep the failed run's log: ${it.message}") }
            report
        }
    }

    /** ⭐ The report of the run that made [r], kept with it ([ResultsStore.keepLog]); null when there is none. */
    fun runLogOf(r: com.abrah.nightmare.canvas.Result): String? = results.runLog(r.id)?.let(ErrorReport::asFullLog)

    /** ⭐ Diagnose's dialog ([BlankDiagnosis]): the leg running, or [report] once it is done. */
    data class Diagnosis(val step: Int, val total: Int, val what: String, val report: String? = null)

    var diagnosis by mutableStateOf<Diagnosis?>(null)
        private set

    /** ⭐ The newest Diagnose section, carried by every report after it (a tester may share a later error). */
    private var lastDiagnosis: String? = null

    /** ⭐ The running Diagnose has a leg in [lastDiagnosis]: Cancel then opens the report of what is done ([cancelDiagnose]). */
    private var diagnosisHasRows = false

    /**
     * ⭐⭐ Diagnose, from a blank picture's report (the user's call, 2026-10-17): the model the failing render
     * ran, re-rendered once per [BlankDiagnosis.LEGS] entry ([HarnessOps.diagnoseBlank]), then the report with
     * the verdicts in it, ready to share. ⭐ [modelId]: a model row's "Test the NPU" (1.6.185), on a chip that runs
     * with HMX off and so never shows the grey error ([DeviceProbe.DIT_NO_HMX_SOCS]).
     */
    fun diagnoseBlank(modelId: String? = null) {
        val model = modelId ?: BackendProcess.lastModelId
            ?: canvas.workflow.graph.nodes.firstNotNullOfOrNull { n ->
                (nodeTypes[n.type] as? SdSampler)?.takeIf { it.family.dit }?.let { n.params["model"] }
            }
            ?: return
        val total = BlankDiagnosis.LEGS.size
        diagnosisHasRows = false
        diagnosis = Diagnosis(0, total, "")
        val refused = run("diagnose") {
            val done = ops.diagnoseBlank(model, onLeg = { i, n, leg -> diagnosis = Diagnosis(i + 1, n, leg.what) })
            lastDiagnosis = done.report(ModelCatalog.byId(model)?.label ?: model)
            diagnosis = Diagnosis(done.total, done.total, "", report = errorReport(null))
        }
        if (refused != null) diagnosis = null
    }

    /**
     * ⭐ The DiT model a kept picture was made with, when it can be diagnosed: a picture (not a clip), its flow kept,
     * its model installed and runnable here. Null offers nothing ([diagnoseFor]).
     */
    private fun pictureDiagnoseModel(r: com.abrah.nightmare.canvas.Result): ModelSpec? {
        if (r.videoPath != null) return null
        val g = results.flow(r.id)?.workflow?.graph ?: return null
        val ctx = getApplication<Application>()
        return g.nodes.firstNotNullOfOrNull { n ->
            n.params["model"]?.takeIf { isSampler(n.type) }?.let { ModelCatalog.byId(it) }
                ?.takeIf { it.isDit && it.family != Family.WAN && !it.chipBlocked(DeviceProbe.caps()) && it.missing(ctx).isEmpty() }
        }
    }

    /** ⭐ Diagnose from a kept picture's ⓘ ([diagnosePicture]), or null when [pictureDiagnoseModel] says it cannot be. */
    fun diagnoseFor(r: com.abrah.nightmare.canvas.Result): com.abrah.nightmare.ui.DiagnoseOffer? =
        pictureDiagnoseModel(r)?.let { spec ->
            com.abrah.nightmare.ui.DiagnoseOffer(
                BlankDiagnosis.Depth.entries.associateWith { diagnoseLegs(spec, it).size }, r.times[TOTAL_MS_KEY],
            ) { diagnosePicture(r, spec, it) }
        }

    private fun diagnoseLegs(spec: ModelSpec, depth: BlankDiagnosis.Depth): List<BlankDiagnosis.Leg> =
        BlankDiagnosis.pictureRun(depth, spec, DeviceProbe.caps(), HexFallback.noFusion(getApplication()))

    /**
     * ⭐⭐ Diagnose ONE picture: its own flow re-run once per [BlankDiagnosis.pictureLegs] leg, each a fresh backend with
     * that leg's environment, every picture kept in Results as one group labelled by leg, and a report saying which
     * legs came out different from the shipped one. ⚠ Why: Boingo's v81 Klein artefacts (TG #6213-6240) show at the
     * picture's own size and inputs, not at the blank check's 256². ⚠ The seed is pinned to the one the picture used,
     * and the node cache dropped per leg: an unchanged graph would otherwise come back from the cache, not the NPU.
     */
    fun diagnosePicture(r: com.abrah.nightmare.canvas.Result, spec: ModelSpec, depth: BlankDiagnosis.Depth) {
        val flow = results.flow(r.id)?.workflow ?: return
        val seed = r.seed?.takeIf { it.isNotBlank() && it != "0" }
        val graph = flow.graph.nodes.filter { isSampler(it.type) && it.params["seed"].let { s -> s.isNullOrBlank() || s == "0" } }
            .fold(flow.graph) { g, n -> if (seed == null) g else g.withParams(n.id, mapOf("seed" to seed)) }
        val types = typesFor(graph)
        val terminal = terminalImageNodes(graph, types).singleOrNull() ?: run {
            runError = text(R.string.batch_nothing_to_collect)
            return
        }
        val legs = diagnoseLegs(spec, depth)
        val setup = results.details(r.id).filter { it.first in setOf("size", "steps", "cfg", "scheduler") }
            .joinToString(", ") { "${it.first} ${it.second}" } + (seed?.let { ", seed $it" } ?: "")
        diagnosisHasRows = false
        diagnosis = Diagnosis(0, legs.size, "")
        val refused = run("diagnose picture") {
            val batchId = "d" + System.currentTimeMillis()
            val kept = flow.copy(graph = graph)
            val done = ops.diagnosePicture(
                kept, terminal, legs, types,
                onLeg = { i, n, leg -> diagnosis = Diagnosis(i + 1, n, leg.what) },
                // ⭐ Kept as each leg lands, one group labelled by leg, so a Cancel keeps what was rendered.
                onPicture = { i, leg, id -> keepResult(id, flow = kept, batchId = batchId, batchLabel = "${i + 1}. ${leg.what}", from = terminal) },
                onRow = { keepDiagnosis(it, spec.label, setup, legs.size) },
            )
            refreshResultsNow()
            keepDiagnosis(done, spec.label, setup, legs.size)
            diagnosis = Diagnosis(legs.size, legs.size, "", report = errorReport(null))
        }
        if (refused != null) diagnosis = null
    }

    /** A Diagnose shown as running, with nothing rendered: [cancelDiagnose] without a backend. */
    @androidx.annotation.VisibleForTesting
    internal fun diagnosisForTest(step: Int, total: Int) {
        diagnosisHasRows = false
        diagnosis = Diagnosis(step, total, "")
    }

    internal fun keepDiagnosis(done: BlankDiagnosis.PictureRun, model: String, setup: String, total: Int) {
        lastDiagnosis = done.report(model, setup, total)
        diagnosisHasRows = done.rows.isNotEmpty()
    }

    /**
     * ⭐ Cancel keeps what is done: with one leg in, the report opens as it does at the end. ⚠ Why: the first render alone has the
     * NPU times ([OpTotals]), and the other sixteen legs are 10 to 25 minutes nobody needs for them.
     */
    fun cancelDiagnose() {
        cancelRun()
        diagnosis = diagnosis?.takeIf { diagnosisHasRows }?.copy(what = "", report = errorReport(null))
    }

    fun closeDiagnosis() {
        diagnosis = null
    }

    @Synchronized
    fun say(text: String, bad: Boolean = false) {
        // ⚠ Mirrored to logcat, not just the on-screen list. When a scripted op
        // fails, the in-app log is on a screen nobody may be looking at, and
        // `logcat -s BackendProcess:V` shows NOTHING for a failure that returns
        // before the child is spawned. That blindness cost a diagnostic round
        // on 2026-09-08.
        android.util.Log.i("Harness", text)
        log.add(0, LogLine(clock.format(Date()), text, bad))
        history.say(text, bad)
        // The newest 200 lines. An unbounded log on a device that runs for hours
        // is a slow leak nobody notices until a screenshot takes a second.
        if (log.size > 200) log.removeRange(200, log.size)
    }

    fun checkBackend() = run("health") { ops.health() }
    fun encodeText() = run("encode_text") { ops.encodeText() }
    fun vaeDecode() = run("vae_decode") { ops.vaeDecode() }
    fun sample() = run("sample") { ops.sample() }
    fun runGraph() = run("graph") { ops.runGraph() }
    fun startBackend() = run("start backend") { ops.launchBackend() }
    fun stopBackend() = run("stop backend") { ops.stopBackend() }

    /** Dispatch for an op named by intent (MainActivity.EXTRA_OP). */
    fun runOp(op: String) {
        // ⚠ `op\u0000arg` from MainActivity.takeOp: one string, so the pending
        // state stays a single value.
        val name = op.substringBefore('\u0000')
        val arg = op.substringAfter('\u0000', "").takeIf { it.isNotEmpty() }
        run(name) { ops.run(name, arg) }
    }

    /**
     * ⚠ These are honest stubs, not silent no-ops. A harness button that logs
     * nothing looks identical to one whose op failed, and this project has
     * already lost time to checks that reported the opposite of the truth.
     */
    fun notWired(op: String, step: String) = say("$op. Not wired yet ($step)", bad = true)

    private companion object {
        const val MODELS = com.abrah.nightmare.ui.Failure.MODELS

        /** ⭐ What a mode of a model brings ([MossModes]): these two and nothing else. */
        val MODE_KNOBS = listOf("steps", "cfg")

        /** ⚠ The shade's own tick — see [tickProgress]. */
        const val NOTICE_TICK_MS = 1000L

        /** ⚠ How often a download's progress renews its hold on the CPU: a Binder call too, and once a minute is plenty. */
        const val AWAKE_TICK_MS = 60_000L

        /** ⭐ Cancel asks first past this ([requestCancelRun]); the tester's number, #7218. */
        const val CONFIRM_CANCEL_MS = 60_000L
        /** ⭐ [run]'s label for an enlargement of the picture that is there ([upscaleLook]). */
        private const val POST_RUN = "upscale this picture"

        /** The [run] labels of work on a kept picture. */
        private val RESULTS_WORK = setOf("upscale", "upscale-batch", "ultrafix", "face edit")
        /** ⭐ The model-swap dialog's last answers ([confirmSwap]). */
        const val SWAP_TAKE_PROMPT = "swap_take_prompt"

        const val SWAP_TAKE_RECIPE = "swap_take_recipe"

        /** ⚠ Past this many, [imageFor] drops what the store has let go. */
        const val BITMAP_CACHE = 24

        /** ⚠ How often [leftScreen] asks again while something holds it off. */
        const val AWAY_RETRY_MS = 5_000L


        /** The one workflow the app keeps. Named because there will be more. */
        const val CURRENT = "current"
        /** ⭐ [chatsModelFor]. */
        private const val CHAT_MODEL_PREF = "chat_model"

        /**
         * How long the canvas must be still before a free preview is resolved.
         *
         * ⚠ Long enough that a crop drag costs ONE resolve rather than one per
         * pointer event -- `load_image` is deliberately not cacheable, so each
         * one decodes the photo again -- and short enough that letting go of the
         * frame updates the node before the eye moves back to it.
         */
        const val PREVIEW_DEBOUNCE_MS = 220L
        /** ⭐ A DiT stream silent this long at Cancel is a stuck engine, not a slow step (see `run`'s cancel). */
        const val STUCK_QUIET_MS = 30_000L

        /** ⚠ Twelve 1024² bitmaps is ~50 MB; the oldest goes first ([CacheBudget]). */
        const val FULL_IMAGE_CACHE = 12

        /** ⚠ Its own tag so `logcat -s NmPreview` is the whole story, with no Run noise. */
        const val PREVIEW_TAG = "NmPreview"
    }

    /**
     * ⭐⭐ The job a Cancel button stops. Null when nothing is running.
     *
     * ⚠ Held rather than derived from `busy`, because cancelling needs the Job
     * itself and `busy` is only a flag.
     */
    private var runJob: kotlinx.coroutines.Job? = null

    /** Where a run takes the engine and the wake lock. A test gives one that ends at once, as a fast IO thread does now and then. */
    internal var startsOn: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO

    /** True while a run is in flight and can be stopped. */
    val canCancel: Boolean get() = busy

    /**
     * ⭐ GitHub #68: a run goes ahead during a MODEL download when it loads none of that model (a Qwen
     * run while Klein 9B downloads; the user's call, 2026-10-27). Safe because a download lands as a
     * `.part` renamed only at its full size ([ModelInstaller]), and a file already whole is skipped,
     * so nothing a running model reads is ever half-written.
     * ⭐ The video and tool downloads too (the user, 2026-10-27: "when i repairing neodragon, i cant use abs
     * reality"): [canvasModels] names the Neodragon download when the canvas has its node, and a tool the run needs
     * is caught before the backend by [modelsPresentOrAsk], which says it is downloading rather than offering it.
     * ⚠ Still refused: a move (every model path changes), and any run whose caller cannot say what it loads ([uses]
     * null).
     */
    internal fun runsBesideDownload(downloading: String?, uses: (() -> List<String>)?): Boolean {
        if (downloading == null || downloading == MOVE_ID) return false
        if (uses == null) return false
        // ⚠ A DiT download fetches the shared engine first when it is missing or old ([ModelInstaller]), and
        // every DiT run needs that engine: wait for it.
        val spec = ModelCatalog.byId(downloading)
        if (spec?.isDit == true && !DitEngine.isInstalled(getApplication())) return false
        // ⭐ An Update of a model that is whole here (MOSS-Image SFT, MiniMax H3): the run goes on with the file it has. The newer one lands
        // under another name, and takes its place only while nothing runs and with the backend let go ([ModelInstaller.whenIdle]).
        // ⭐ …and so does Anima on an older Snapdragon while the GPU's files come: they lie beside the processor's, which nothing touches ([GpuSteps.both]).
        if ((spec?.offersUpdate == true || GpuSteps.beside(spec)) && spec?.installed(getApplication()) == true) return true
        return runCatching { downloading !in uses() }.getOrDefault(false)
    }

    /** ⭐ What a canvas or batch run loads, for [runsBesideDownload]: its checkpoints, and Neodragon's download. */
    internal fun canvasModels(): List<String> =
        contextKeyModels(canvas.workflow.graph, typesFor(canvas.workflow.graph)) +
            listOfNotNull(VIDEO_INSTALL_ID.takeIf { canvas.workflow.graph.nodes.any { it.type == "nd.sample" } })

    /**
     * ⭐⭐ Stop the run in progress. **Completed nodes keep their outputs**, so
     * pressing Run again resumes from the cache rather than redoing them — the
     * executor's cache is untouched by this, exactly as it is by a node that
     * fails.
     *
     * ⚠⚠ **The disconnect is what actually stops the NPU**, not the job
     * cancellation. The sampler's SSE loop is a blocking socket read that
     * coroutine cancellation cannot interrupt, so without
     * [Backend.abortInFlight] this would stop the UI and leave the render
     * running to completion. The backend notices the dead socket on its next
     * progress write and aborts (`main.cpp`, "Client disconnected").
     *
     * ⚠ Order matters: disconnect FIRST so the read is already unblocked when
     * the job is cancelled, then cancel so nothing downstream of it runs.
     */
    fun cancelRun() {
        if (!busy) return
        say("cancelling…")
        // ⚠ Read BEFORE the hang-up: it closes the stream, and the catch in [run] would then see none.
        // ⚠ Not on the GPU's own program ([GpuSteps]): a step there may be quiet for minutes, and the engine ends a silent one itself within 15 s.
        // ⚠ FIXREVIEW-1: a second Cancel finds the stream already closed; it must not write false over a true.
        stuckAtCancel = stuckAtCancel || (!BackendProcess.launchedGpuSteps && engineStuck(Backend.streaming(), Backend.quietForMs()))
        // ⚠ The first Cancel's: a second one finds the stream closed.
        if (Backend.streaming()) {
            decodingAtCancel = (runDesk ?: desk).runLog.decoding
            quietAtCancel = Backend.quietForMs()
        }
        upscaleAtCancel = upscaleAtCancel || Backend.sendingBytes()
        slowUpscaleAtCancel = slowUpscaleAtCancel || Backend.sendingSlowUpscale()
        Backend.abortInFlight()
        // ⚠ Audit A04-1: the 8 Gen 1 route's converter, minutes inside the launch with nothing else to cancel.
        HexAnima.cancelConversion()
        runJob?.cancel()
        confirmCancel = false
    }

    /**
     * ⭐ The Cancel button's tap (#7218): a run past [CONFIRM_CANCEL_MS] asks first, since
     * one stray tap would throw away minutes of NPU work. A shorter run stops at once.
     * ⚠ Only the button comes here: Chat's Stop and the API's `/cancel` call [cancelRun].
     */
    var confirmCancel by mutableStateOf(false)
        private set

    /** ⭐ Run again would go on from the nodes this run finished: no seed of it is random. ⚠ Never a sweep, which starts at its first picture. */
    var nextRunCarriesOn by mutableStateOf(false)
        private set

    fun requestCancelRun() {
        // ⚠ A sweep's own start: its run log starts again at every run, so a long sweep was cancelled with no question.
        val started = if (batchProgress != null) batchStartedAtMs else (runDesk ?: desk).runLog.startedAtMs
        if (busy && started > 0L &&
            android.os.SystemClock.elapsedRealtime() - started > CONFIRM_CANCEL_MS) confirmCancel = true
        else cancelRun()
    }

    fun dismissCancel() { confirmCancel = false }

    /** How long the run has gone, for the confirm's body. */
    fun runElapsedMs(): Long =
        (runDesk ?: desk).runLog.startedAtMs.takeIf { it > 0L }?.let { android.os.SystemClock.elapsedRealtime() - it } ?: 0L

    /**
     * ⚠ Returns WHY it did not start, or null when it did. The canvas shows
     * [runError] on its run bar; a caller off the canvas (Results' upscale) has
     * no run bar in view and must toast this instead, or its button does
     * nothing visible.
     */
    private val hangs = RouteHangs()

    /** ⭐ What holds the latch, while [busy]. */
    private var runLabel = ""
    /** The labels that run the canvas's own flow. */
    private val RUNS = setOf("canvas", "batch")

    /**
     * ⭐ A Run, a sweep or an enlargement has the latch, and its first lines, which start [runLog], have not run yet:
     * [run] first waits for [BackendIdle.begin], up to 5 s behind a stop in progress. ⚠ It is a render already: a model
     * selected or a flow opened in that wait retargeted or replaced the flow it was about to render.
     * ⚠ Not for the other labels: they never start a run log, and Use must select at once beside a health check.
     */
    private var renderStarting by mutableStateOf(false)  // state: a greyed Open flow must come back when it ends

    /** ⭐ Whether the engine was stuck when Cancel was pressed ([cancelRun]); read by [run]'s cancel, cleared at its end. */
    private var stuckAtCancel = false

    /** ⭐ …and whether its picture was being decoded ([stoppedWords]). */
    private var decodingAtCancel = false
    private var quietAtCancel = 0L

    /** ⭐ What the run bar says when a run ends on a [Throwable] that is not a failure the run reported itself. */
    private fun thrownMessage(e: Throwable): String =
        if (e is OutOfMemoryError) RunFacts.withReferences(e, text(R.string.run_no_memory))
        else text(R.string.run_threw, listOfNotNull(e.javaClass.simpleName, e.message).joinToString(": "))

    /** ⭐ Review concurrency-4: Cancel cut an upscale's request ([Backend.sendingBytes]); read by [run]'s cancel, cleared at its end. */
    private var upscaleAtCancel = false

    /** …of an upscaler that would hold the next Run up ([Backend.sendingSlowUpscale]). */
    private var slowUpscaleAtCancel = false

    @androidx.annotation.VisibleForTesting
    @androidx.annotation.MainThread
    internal fun run(
        label: String,
        /** ⭐ The catalogue models this run loads, when the caller knows them ([runsBesideDownload]). */
        uses: (() -> List<String>)? = null,
        block: suspend () -> Unit,
    ): String? {
        // ⚠⚠ The DOWNLOAD is named, because it is the one a user cannot see
        // from the canvas. "already running" was true and useless: nothing was
        // running that they had started or could find.
        if (installing != null && !runsBesideDownload(installing, uses)) {
            val what = if (installing == VIDEO_INSTALL_ID) "the video models"
                else ModelCatalog.byId(installing.orEmpty())?.label ?: "a model"
            val named = ModelCatalog.byId(installing.orEmpty())?.label
            val why = when {
                installing == MOVE_ID -> text(R.string.run_models_moving)
                installing == VIDEO_INSTALL_ID -> text(R.string.run_download_video)
                named != null -> text(R.string.run_download_named, named)
                else -> text(R.string.run_download_other)
            }
            // ⚠ Not on the run bar for the housekeeping a rotation re-fires (`health`):
            // nobody pressed Run, and the bar said "X is downloading. Run once…".
            // ⭐ A Run of the canvas whose own model is on its way gets that download's popup in place of the line.
            if ((label == "canvas" || label == "batch") && installing != MOVE_ID && downloadShownAgain()) runError = null
            else if (label != "health") runError = why
            say("$label ignored. $what is downloading", bad = true)
            return why
        }
        if (busy) {
            say("$label ignored. Already running", bad = true)
            val who = runDesk.takeIf { drawing && it !== desk }
            return text(if (who == null) R.string.run_already_running else if (who.chat) R.string.run_chat_draws else R.string.run_default_draws)
        }
        // ⭐ The API may be rendering on the same backend ([RunLock]).
        if (!RunLock.tryAcquire(BackendIdle.CANVAS, reentrant = true, picture = label != "health")) {
            say("$label ignored. The API is rendering", bad = true)
            // ⚠ Review four: as with a download above, not on the run bar for the check a rotation or an app open
            // fires. Nobody pressed Run, and the bar said in red to run again when the API finishes.
            // ⚠ …or an update is putting its file in place, seconds while the engine stops: no render to wait for.
            val why = text(if (RunLock.heldBy == ModelInstaller.UPDATE) (if (GpuSteps.testing) R.string.run_gpu_testing else R.string.run_download_other) else R.string.api_busy_rendering)
            if (label != "health") runError = why
            return why
        }
        busy = true
        ops.upscaleSwitch.clear()
        runLabel = label
        runDesk = desk
        // ⚠ A cancelled run leaves its last count behind.
        progress = null
        nextRunCarriesOn = false
        renderStarting = label == "canvas" || label == "batch" || label == POST_RUN
        // ⚠ Both ends, for the same reason [applyNodeModel] does it: the
        // readout must stop saying "idle" the moment Run is pressed, not up to
        // two seconds later.
        refreshLoad()
        // ⭐⭐ The breadcrumb: if the process dies between here and the
        // `finally` below, the next launch says so ([CrashReport]). A render is
        // the likeliest moment for that — it is when gigabytes of checkpoint
        // are resident.
        CrashReport.mark(getApplication(), renderingBreadcrumb())
        // ⭐ For [RunAlert]: how long the run took, and whether a person stopped it.
        val startedAt = android.os.SystemClock.elapsedRealtime()
        var cancelled = false
        // ⭐ What THIS run ended on, for [alertFailure]: [runError] may be an older run's.
        var threw: String? = null
        // ⚠ UNDISPATCHED: its first line has run when `launch` returns, also from inside another coroutine on this thread, where a plain one is only
        // queued. So [runJob] is null only once the run has ended, and its `finally` always comes, in a scope just cancelled too.
        viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            // ⚠ Its own first line, not what `launch` gives back: the first hop can end before this thread looks ([startsOn]), and then the block runs
            // before `launch` has returned. A Cancel from there found no job, and a run that ended there stayed as the running one.
            val own = coroutineContext[kotlinx.coroutines.Job]!!
            runJob = own
            // ⭐ Closing the app ends these two whole, not only the node under way ([BackendIdle.exited]).
            if (label == "canvas" || label == "batch") BackendIdle.ownRun(own)
            // ⭐ Review concurrency-1: the whole run uses the backend and keeps the CPU awake, not only a graph's
            // [HarnessOps.runWorkflow]. UltraFix, auto mask and the canvas's own launch before its graph called the
            // backend unmarked, so a minute out of sight (or the notification's Free memory) stopped it under them.
            // ⚠ Set inside the NonCancellable hop: a cancel can land as it returns, and the finally must still end it.
            var marked = false
            try {
                withContext(startsOn + kotlinx.coroutines.NonCancellable) {
                    BackendIdle.begin(hold = label != "health")
                    RunWakeLock.begin(getApplication())
                    marked = true
                }
                // ⚠ No suspension from here to the block's `runLog =`, so no moment in between reads as idle.
                renderStarting = false
                block()
                if (runError == null && BackendProcess.launchedHexAnima) hangs.worked(BackendProcess.launches)
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelled = true
                // ⚠⚠ Caught SEPARATELY and rethrown. The broad `Throwable` below
                // would otherwise swallow a cancellation and report it as a
                // crash -- and a coroutine that eats its own CancellationException
                // leaves the scope believing the job is still alive.
                // ⭐ Review four, the owner's call (2026-12-24): the bar says so for a Run or a batch only, in the person's
                // language. It said "cancelled" in English in all five, and after ANY cancelled run: an upscale or a face
                // edit stopped in Results wrote it on the canvas's bar, over whatever the last Run had left there.
                // ⚠ Every other label leaves the bar as it showed.
                // ⭐ A stopped enlargement is back at the look before it: nothing went wrong, so nothing is said in red.
                when (label) {
                    "canvas", "batch" -> runError = text(
                        if (decodesOn(decodingAtCancel, stuckAtCancel, BackendProcess.launchedKey?.model?.let { ModelCatalog.byId(it) }?.family?.dit == true)) R.string.run_cancelled_decoding
                        else R.string.run_cancelled
                    )
                    POST_RUN -> runError = null
                }
                say("$label cancelled")
                // ⚠⚠ A DiT engine that has said nothing for [STUCK_QUIET_MS] is stuck INSIDE a DSP call: it only
                // notices a hang-up between steps, so it would run on, and every later request queued behind it
                // (two 8 Gen 1 testers: "Run" again after Cancel waited for ever, TG 2026-10-21/22). Stopped here,
                // before `busy` clears, so a new Run cannot race the stop. A talking engine stops at its next step.
                // ⚠⚠ CHECK-A, missed 1: decided at the Cancel, with a stream open ([engineStuck]). Asked here, of the
                // last stream's clock, it was true half a minute after any picture: cancelling an enlargement (no
                // stream) unloaded the model, and on an 8 Gen 1 switched the NPU route off.
                if (stuckAtCancel &&
                    BackendProcess.launchedKey?.model?.let { ModelCatalog.byId(it) }?.family?.dit == true
                ) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                        say(stoppedWords(decodingAtCancel, quietAtCancel))
                        // ⚠ Read before the stop, which forgets the route.
                        // ⚠ Not Wan's: its steps are quiet for seconds, so a Cancel says nothing about the chip.
                        val import = BackendProcess.launchedHexImport
                        if (hangs.hung(Prefs.v69Npu && BackendProcess.launchedHexAnima && !BackendProcess.launchedHexWan, BackendProcess.launches, import?.id.orEmpty())) (
                            if (import != null) text(R.string.run_import_hangs, import.label, text(R.string.mode_tab_run_on)) else text(R.string.run_npu_hangs, text(R.string.dit_v69_npu))
                        ).let {
                            runError = it
                            say(it, bad = true)
                        }
                        // ⚠⚠ CK-D4: a Cancel never switches the 8 Gen 1 NPU route off. It did while the route was a
                        // trial that could hang (GitHub #104); it is the default now, and a first stage that is only
                        // slow says nothing for as long. The engine is stopped; [learnFromFailure] and
                        // [BackendProcess.routeFailure] end the route when it really failed, in the run bar's words.
                        BackendProcess.stop()
                    }
                }
                // ⚠ Review concurrency-4: the backend does not notice a hang-up during an upscale and runs it to its end.
                // A server that holds no model only for upscales is stopped instead (the next upscale starts it again),
                // so a CPU upscale does not go on beside the next Run. One that holds a model keeps it, unless the upscaler is a slow
                // one: the next Run would wait for it, up to 2 minutes, against a few seconds for loading the model again.
                if (stopsAfterUpscaleCancel(upscaleAtCancel, slowUpscaleAtCancel, BackendProcess.upscalerServer)) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                        say("the upscale was cancelled, so its upscaler was stopped")
                        BackendProcess.stop()
                    }
                }
                throw e
            } catch (e: Throwable) {
                // ⚠⚠ Throwable, not Exception. `UnsatisfiedLinkError` from a
                // missing native library is an ERROR, so it slipped past the
                // narrower catch and the op vanished with no line in the log at
                // all -- indistinguishable from one that never started. This
                // project has already lost a session to an op that failed in
                // silence (`notes/HANDOFF.md` §5).
                say("$label threw ${e.javaClass.simpleName}: ${e.message}", bad = true)
                // ⚠⚠ Review error-paths-1: a log line only, and an OutOfMemoryError or a missing native library ended
                // the Run with no red line, no report and the "done" chime ([RunAlert] reads [runError] below).
                // ⚠ Errors only on the run bar: an Exception that gets here may follow a [runError] the block wrote.
                ErrorReport.record(e)
                if (e is Error && label != "health") thrownMessage(e).let { runError = it; threw = it }
            } finally {
                // ⚠ FIRST in the finally: every other line here can throw, and a
                // breadcrumb left behind turns the next routine reclaim into a
                // false crash report — the one thing this was asked not to do.
                val lowest = CrashReport.lowestFreeMb()
                CrashReport.clear(getApplication())
                if (label == "canvas" || label == "batch") runCatching { RunFacts.ended(lowest)?.let { say(it) } }
                RunLock.release(BackendIdle.CANVAS)
                val retry = label == "canvas" && retryAfterLearning && !cancelled
                retryAfterLearning = false
                // ⚠ The run that follows by itself is the same use: let go between the two, [RunHold] could not be taken again from the background.
                if (retry) BackendIdle.begin()
                if (marked) {
                    runCatching { BackendIdle.end() }
                    runCatching { RunWakeLock.end() }
                }
                if (label == "canvas" || label == "batch") {
                    history.hide(RunFacts.privateTexts())
                    val began = statusLine.ends(runError, cancelled)
                    if (began && (cancelled || runError != null)) keepFailedLog(runError)
                }
                settleRunLog()
                stuckAtCancel = false
                decodingAtCancel = false
                quietAtCancel = 0L
                upscaleAtCancel = false
                slowUpscaleAtCancel = false
                renderStarting = false
                busy = false
                runDesk = null
                runJob = null
                // ⚠ Review four: the question dies with its run. Left up when the run ended by itself, "Stop this run?"
                // opened again over the NEXT run the moment it started, with nobody having pressed Cancel.
                confirmCancel = false
                statusLine.beside(besideTheRun())
                refreshLoad()
                BackendProcess.runEnded()
                if (retry) {
                    say(text(R.string.run_auto_retry))
                    // ⚠ UNDISPATCHED: it starts even in a scope just cancelled, so its end is always reached.
                    viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        try { runCanvas(auto = true); runJob?.join() } finally { BackendIdle.end() }
                    }
                }
                // ⭐ GitHub #79: a sound (and a notification out of sight) when a Run or a sweep ends.
                else if (label == "canvas" || label == "batch" || label == "upscale-batch") RunAlert.ended(
                    getApplication(), android.os.SystemClock.elapsedRealtime() - startedAt,
                    failure = alertFailure(label, runError, threw), cancelled = cancelled || (label == "batch" && cancelBatch),
                )
            }
        }
        return null
    }

    /**
     * ⭐⭐⭐ **Read the model list ONCE at construction**, so nothing that needs
     * it has to hope a screen was visited first.
     *
     * ⚠⚠⚠ [modelRows] was filled only by opening the **Models tab** (and by
     * install/delete/probe). The sampler's checkpoint picker is drawn from it,
     * and was hidden when it was empty — so on a COLD START, before anyone had
     * been to Models, a sampler's inspector had no Checkpoint field at all.
     * Reported the minute a fresh APK was installed, 2026-09-16: *"THERES NO
     * FUCKING DROPDOWN NOW"*. It had nothing to do with the picker — every
     * version of it carried the same gate, and it only showed once the process
     * restarted without visiting Models.
     *
     * ⚠⚠ The general shape, worth more than the fix: **a sheet must not depend
     * on a screen having been opened.** `modelRows` reads as view state for the
     * Models screen and is in fact app state; anything filled by navigation is
     * empty on the path that skips that navigation, and that is the path a new
     * user takes.
     *
     * ⚠⚠⚠ **LAST in the class, and it must stay last.** Kotlin runs property
     * initialisers and `init` blocks in DECLARATION order, so an `init` placed
     * where this text first went — beside [refreshModels] — called it before
     * `upscalerRows` existed and every Robolectric test died on
     * `MutableState.setValue` against null. A constructor that touches state
     * must come after all of it.
     */
    init {
        // ⭐⭐ Asked at app open, exactly once per process, and null on an
        // ordinary launch.
        //
        // ⚠⚠⚠ **FIRST, before [refreshModels].** That function's backstop
        // clears the breadcrumb whenever nothing is installing or running —
        // which at startup is always true — so calling it first would delete the
        // evidence of the crash being reported and every kill would read as
        // idle. The two are correct individually and wrong in the other order.
        //
        // ⚠ `runCatching`: a diagnostic must never be the thing that stops the
        // app opening ([DeviceProbe] makes the same promise).
        crashReport = runCatching { CrashReport.pending(app) }.getOrNull()
        DownloadNotice.clearLeftover(app)
        RunNotice.clearLeftover(app)
        refreshModels()
        // ⭐ …and a models move the last process died in the middle of.
        resumeMove()
        updateDitEngineQuietly()
        // ⭐ Copies of picked files no flow or result names any more ([PickedFiles.sweep]). ⚠ At open: there is no Undo yet
        // that could bring one back.
        viewModelScope.launch(Dispatchers.IO) { runCatching { PickedFiles.sweep(app) } }
        viewModelScope.launch(Dispatchers.IO) { runCatching { AwayPictures.open(app) } }
    }
}

/**
 * ⭐⭐⭐ **Which before/after entries are stale** — the rule that decides what
 * `CanvasState.beforePreviews` stops holding.
 *
 * ⚠⚠⚠ It had only the second half. `empty` was computed over the before/after
 * nodes THEMSELVES, so a node that stopped being one — untick `auto upscale` —
 * was in neither set and kept its entry forever. Reported from the phone
 * 2026-09-22: *"turning off autoupscale and rerunning updates only the upscale
 * preview instead of removing it, and the received frame goes stale with some
 * old shit."* ⇒ The universe to sweep is everything [held], not everything live.
 *
 * ⚠⚠ A node that IS still a before/after node and whose bitmap has not resolved
 * yet is in neither set on purpose: dropping it there would blink the Received
 * frame out and back on every preview pass.
 *
 * @param held the node ids that currently have an entry.
 * @param beforeAfter the node ids that are before/after nodes right now.
 * @param empty those of [beforeAfter] with nothing wired into them.
 */
internal fun staleBeforePreviews(
    held: Set<String>,
    beforeAfter: Set<String>,
    empty: Set<String>,
): Set<String> = held.filterTo(mutableSetOf()) { it !in beforeAfter } + empty

/**
 * ⭐⭐⭐ **The seed to write onto a sampler before enlarging its picture**, or
 * null to leave it alone.
 *
 * ⚠⚠⚠ "Enlarge THIS picture" only means anything if the run that follows
 * makes the same picture. With `seed = 0` — the default, and what nearly every
 * flow is left on — a Run rolls a new one, the cache key differs, and the user
 * gets a different render enlarged. Reported from the phone 2026-09-22.
 *
 * ⚠⚠ A seed the user TYPED is never overwritten: it is already the thing
 * that makes the run repeatable, and replacing it with the last rolled value
 * would be the same bug pointing the other way.
 *
 * @param live what the sampler's `seed` param says now.
 * @param rolled the seed the shown picture was actually made with, or null when
 *   the run that made it is not on record.
 */
internal fun seedToPin(live: String?, rolled: String?): String? {
    if (rolled.isNullOrBlank()) return null
    val current = live?.trim().orEmpty()
    return if (current.isEmpty() || current == "0") rolled else null
}

/**
 * ⭐ Pure: the failure a run's end alert names ([RunAlert.ended]), null when it worked. A Run and a sweep clear the run bar
 * when they start, so what it says at their end is theirs. ⚠ Review four: an upscale of pictures picked in Results never
 * writes the run bar, so the line still there from an EARLIER failed Run was read as its own: a clean upscale played the
 * failed sound and its notification gave the old Run's reason. Only what it [threw] itself is its failure.
 */
internal fun alertFailure(label: String, runError: String?, threw: String?): String? =
    if (label == "upscale-batch") threw else runError

/** ⚠ One models move per PROCESS ([HarnessViewModel.startMove]). */
private val moveInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

/**
 * ⭐ Audit V3-10: the photos auto mask is reading, and the ones not to read again: any that failed, and with more photos than
 * the parser keeps ([com.abrah.nightmare.segment.Parser.KEPT]) each one that was read. They pushed each other out and were
 * read in a circle for as long as the flow was open. ⚠ Main thread only.
 */
internal class PhotosRead {
    private val reading = mutableSetOf<Long>()
    private val failed = mutableSetOf<Long>()
    private val read = mutableSetOf<Long>()
    private var wanted: Set<Long> = emptySet()

    /** False when [key] is being read already, did not read, or had its turn among [all] the photos the flow needs now. */
    fun start(key: Long, all: Set<Long> = setOf(key)): Boolean {
        if (all != wanted) { wanted = all; read.clear() }
        if (key in failed || (key in read && all.size > com.abrah.nightmare.segment.Parser.KEPT)) return false
        return reading.add(key)
    }

    fun done(key: Long, read: Boolean) {
        reading.remove(key)
        if (read) this.read.add(key) else failed.add(key)
    }
}
