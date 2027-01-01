package com.abrah.nightmare.agent

import android.graphics.Bitmap
import com.abrah.nightmare.Graph
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.LoraSources
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.Workflow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/**
 * ⭐⭐ What the agent may do to the app (`docs/AGENT-API.md` §4b): the CHAT's own flow (the one on the
 * canvas is the person's, and never touched), its Run, and the LoRA files. One interface so [AgentTools] is tested against a
 * fake, and [VmCanvasHost] is the only code that touches the view model.
 *
 * ⚠ Called from the agent's IO thread; every method is blocking.
 */
interface CanvasHost {
    val types: Map<String, NodeType>
    fun workflow(): Workflow
    /** The flow's saved name (null = never saved) and whether it has unsaved edits. */
    fun flowState(): Pair<String?, Boolean>
    /** Whether the Chat's flow is being drawn: it is then not replaced. */
    fun rendering(): Boolean
    /** ⚠ Refused while [rendering]. */
    fun replace(w: Workflow, recipeId: String?)
    /** ⭐ The model the Chat used last, for the starter flow [w] opened with none named; null: [w] as it is (`HarnessViewModel.chatsModelFor`). */
    fun lastModelFor(w: Workflow): String? = null
    /**
     * A transform on the LIVE canvas (`HarnessViewModel.editCanvas`'s rule). [placed]: the image nodes it gave a new picture,
     * [own]: what it set on a node itself (`HarnessViewModel.editFitted`).
     */
    fun edit(placed: Set<String> = emptySet(), own: (String) -> Set<String> = { emptySet() }, change: (CanvasState) -> CanvasState)
    /** Saves under [name], or the flow's own name, or the name the save dialog would offer. Returns it. */
    fun save(name: String?): String
    /** ⭐ Presses Run and waits. Null = started and finished; else why it did not start. [upscale]: the person asked for it ([com.abrah.nightmare.MediaOutputNode.forChat]). */
    fun run(upscale: Boolean = false): String?
    /** Stops what the AGENT started: its Run, its LoRA download. */
    fun cancelRun()
    /** What the last Run left: its error, or what it waits for the person to do (null = neither), the run log, and each output node's picture. */
    fun lastRun(): Triple<String?, List<String>, Map<String, Bitmap>>
    /** ⭐ The last Run's lines for the log a person shares: no prompt, no folder, no address. */
    fun sharedLog(): List<String> = emptyList()
    /** ⭐ Every text a person wrote that no shared log may carry (`HarnessViewModel.privateTexts`). */
    fun privateTexts(): List<String> = com.abrah.nightmare.RunFacts.privateTexts(workflow().graph) + com.abrah.nightmare.RunFacts.privateTexts()
    /** ⭐ The clip or song each Output holds, by its id: its picture is only the still. */
    fun clips(): Map<String, String>
    /** ⭐ The id of the picture each Output shows, by the Output's. */
    fun images(): Map<String, String>
    /** ⭐ The seed behind the picture each Output shows, by its id: of the sampler the "seed" shortcut is written on ([com.abrah.nightmare.api.shortcutTypes]). */
    fun seeds(): Map<String, Long>
    /** ⭐ The flow that made [p], filed beside the chat: its icons work after the app was closed too. Main thread. */
    fun keepFlowOf(p: ChatItem.Picture) {}
    fun loras(): List<String>
    /** Downloads [version] and waits; null = done, else why not. */
    fun downloadLora(label: String, version: LoraSources.Version): String?
    fun deleteLora(name: String)
}

/** ⭐ [CanvasHost] over the view model — every call hops to the main thread, as a tap would. */
class VmCanvasHost(
    private val vm: HarnessViewModel,
    /**
     * ⚠ Runs [block] on the main thread and returns its value. Identity in a Robolectric test.
     * ⚠⚠ Directly when ALREADY on it: the chat's Stop calls [cancelRun] from a tap, and
     * `runBlocking(Main)` on the main thread waits for itself. The Cancel did nothing and the app froze
     * (a tester, 2026-10-16).
     */
    private val onMain: (() -> Any?) -> Any? = { block ->
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) block()
        else runBlocking(Dispatchers.Main) { block() }
    },
) : CanvasHost {

    @Suppress("UNCHECKED_CAST")
    private fun <T> main(block: () -> T): T = onMain { vm.on(vm.chatDesk, block) } as T

    override val types get() = vm.nodeTypes
    override fun workflow() = main { vm.canvas.workflow }
    override fun flowState() = main { vm.activeFlow.let { it.name to it.dirty } }
    override fun rendering() = main { vm.renderingNow }
    override fun replace(w: Workflow, recipeId: String?) = main {
        // ⚠ Again here: a Run in a download's window can begin meanwhile.
        check(!vm.renderingNow) { AgentTools.RENDERING }
        vm.openForAgent(w, recipeId)
    }
    override fun lastModelFor(w: Workflow) = main { vm.chatsModelFor(w) }
    override fun edit(placed: Set<String>, own: (String) -> Set<String>, change: (CanvasState) -> CanvasState) =
        main { vm.notByHand { vm.editFitted(placed, own, change) } }

    override fun save(name: String?): String = main {
        val asked = name?.trim()?.takeIf { it.isNotEmpty() }
        val n = asked ?: vm.activeFlow.name ?: vm.suggestedFlowName()
        // ⚠ A name another saved flow has comes here only after the person said Replace ([AgentTools]' question).
        vm.saveWorkflowAs(n, replace = asked != null)
        vm.workflowError?.let { throw IllegalArgumentException(it) }
        n
    }

    /** What each Output showed before the last [run]: [lastRun] must not hand it back as that run's picture. */
    @Volatile private var before: Map<String, String> = emptyMap()

    override fun run(upscale: Boolean): String? {
        vm.agentRunning = true
        vm.agentUpscales = upscale
        val asked = main { vm.missingModel }
        try {
            before = main { vm.canvas.previews.mapValues { it.value.first } }
            val refused = main { vm.runCanvas() }
            if (refused != null) return refused
            // ⚠ Twice: a Run that learnt from its failure starts again by itself before the first one is over.
            repeat(2) { runBlocking { withContext(Dispatchers.Main) { vm.runJobNow() }?.join() } }
            // ⭐ Audit A07-7: a Run that only opened the download popup is not a run: it left no error, and the picture of
            // the run before was handed over as this one's. ⚠ The run's own word first: a popup still open from the run
            // before is the same object for the segmenter, the parser and the engine.
            return main { vm.runAskedFor ?: vm.missingModel?.takeIf { it !== asked } }
                ?.let {
                    if (it is HarnessViewModel.MissingModel.Checkpoint && it.here) "${it.wantedLabel} is not on this phone. The app is asking the person whether to use ${it.label} for this flow"
                    else "${it.label} is not installed. The app is asking the person to download it"
                }
        } finally {
            // ⚠ Before it is no longer the Chat's: the Run its window starts is still this one.
            runCatching { main { if (vm.missingModel !== asked) vm.chatStoppedAtWindow(upscale) } }
            vm.agentRunning = false
        }
    }

    /** ⭐ True while [downloadLora] waits: the chat's Stop then stops the download too. */
    @Volatile private var downloading = false
    @Volatile private var stopped = false

    override fun cancelRun() {
        // ⚠⚠ Only a Run the chat started: the person's own, going on the canvas while they talk, was cancelled with it.
        if (vm.agentRunning) main { vm.cancelRun() }
        // ⚠ Stop used to leave the agent's LoRA download running, the chat busy until the file finished.
        if (downloading) {
            stopped = true
            main { vm.cancelModelInstall() }
        }
    }

    override fun lastRun() = main {
        val g = vm.canvas.workflow.graph
        // ⚠ After an error only what this run made; a run that ended well may rightly show the same picture, cached.
        // ⚠⚠ One that stopped for the person (nothing masked) ended without an error: the old picture was handed over as its own.
        val error = vm.runError ?: vm.runWaits
        val failed = error != null
        val pictures = g.nodes.filter { it.type == com.abrah.nightmare.MediaOutputNode.name }
            .filter { n -> !failed || vm.canvas.previews[n.id]?.first != before[n.id] }
            .mapNotNull { n -> vm.canvas.previews[n.id]?.first?.let { id -> vm.imageOf(id)?.let { n.id to it } } }
            .toMap()
        Triple(error, vm.history.nodeLines(), pictures)
    }

    override fun sharedLog() = main { vm.runLinesToShare() }

    override fun privateTexts() = main { vm.privateTexts() }

    override fun clips() = main { vm.canvas.videos }

    override fun images() = main {
        vm.canvas.workflow.graph.nodes.filter { it.type == com.abrah.nightmare.MediaOutputNode.name }
            .mapNotNull { n -> vm.canvas.previews[n.id]?.first?.let { n.id to it } }.toMap()
            .onEach { (node, image) -> vm.rememberForChat(node, image) }
    }

    override fun seeds() = main {
        val among = com.abrah.nightmare.api.shortcutTypes(vm.canvas.workflow.graph)
        vm.canvas.workflow.graph.nodes.filter { it.type == com.abrah.nightmare.MediaOutputNode.name }
            .mapNotNull { n -> vm.seedShownOn(n.id, among)?.toLongOrNull()?.let { n.id to it } }.toMap()
    }

    override fun keepFlowOf(p: ChatItem.Picture) = vm.fileChatFlow(p)

    override fun loras() = main { vm.loraRows.map { it.name } }

    override fun downloadLora(label: String, version: LoraSources.Version): String? {
        if (main { vm.installingNow }) return "another download is running. Try again when it finishes"
        stopped = false
        downloading = true
        val had = main { vm.loraRows.map { it.name } }
        try {
            main { vm.downloadLora(label, version) }
            while (main { vm.installingNow }) Thread.sleep(500)
        } finally {
            downloading = false
        }
        return main { downloadSaid(stopped, vm.installCancelled, vm.loraRows.map { it.name } != had, vm.loraFetchError?.second) }
    }

    override fun deleteLora(name: String) = main { vm.deleteLora(name) }

    companion object {
        /**
         * ⚠ Pure: why a LoRA download did not end well, or null. [stopped] is the chat's Stop. ⭐ [cancelled] is any other
         * Cancel (the download card's, the shade's): it leaves no error, so the model was told the LoRA was installed. One
         * pressed as the last byte landed ([landed]: the list of LoRAs changed) stopped nothing.
         */
        internal fun downloadSaid(stopped: Boolean, cancelled: Boolean, landed: Boolean, error: Throwable?): String? = when {
            stopped || (cancelled && !landed) -> "the person stopped the download"
            error != null -> error.message ?: "the download failed"
            else -> null
        }
    }
}

/** The graph a canvas edit produced — for a tool that edits and then reads back. */
internal fun CanvasHost.graph(): Graph = workflow().graph
