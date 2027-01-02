package com.abrah.nightmare.canvas

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.abrah.nightmare.AddObjects
import com.abrah.nightmare.Graph
import com.abrah.nightmare.LookKeeper
import com.abrah.nightmare.PhotosRead
import com.abrah.nightmare.PostLooks
import kotlinx.coroutines.Job

/**
 * ⭐⭐ One flow on the table, with everything that belongs to it alone: its pictures, its name, the card of its last Run, and what its previews were
 * drawn from. ⚠ The rule for what goes in here: kept by NODE id, or said about "the flow" or "the last Run". Two flows have the same node ids.
 * What is kept by picture id or file, the run latch and the engine stay in [com.abrah.nightmare.HarnessViewModel], which holds the rules too.
 */
class FlowDesk(
    ctx: () -> Context,
    makeLooks: (FlowDesk) -> PostLooks,
    makeKeeper: (FlowDesk) -> LookKeeper,
    /** ⭐ The Chat's own flow; the other is the one Default and Advanced show. */
    val chat: Boolean = false,
) {

    // ---- the flow ----
    var canvas by mutableStateOf(CanvasState(defaultWorkflow()))
    /** The saved flow it is, or null. */
    var name by mutableStateOf<String?>(null)
    /** The starter flow it was opened as, or null. */
    var recipeId by mutableStateOf<String?>(null)
    /** ⚠ As it was last saved or opened: "changed" is measured against it. */
    var baseline: Workflow? = null
    /** ⭐ As the app itself left it. Any other is the person's work. */
    var untouched: Graph? = null
    /** Above 0 while the app itself writes it. */
    var appWrites = 0

    // ---- its file ----
    var saveJob: Job? = null
    /** ⚠ One per file: one for both left a flow's newest save out because the other's had landed. */
    internal val saveOrder = SaveOrder()
    /** ⚠ On a full disk every edit fails again: said once per reason. */
    var saveSaid: String? = null
    /** The read of its file was begun, and has come back. */
    var restored = false
    var restoreLanded = false
    /** ⚠ Edits that must land on the flow being read. */
    val editsForRestored = ArrayList<(CanvasState) -> CanvasState>()

    // ---- its last Run ----
    /** ⭐⭐ The app's lines and a run's, with times. */
    val history = RunHistory()
    val status = mutableStateMapOf<String, NodeStatus>()
    /** ⚠ Only nodes that RAN are in here. */
    val nodeMs = mutableStateMapOf<String, Long>()
    /** Where each sampler ran. */
    val nodeRanOn = mutableStateMapOf<String, String>()
    /** ⭐ The seeds each node's newest finished result was rolled. ⚠ Not cleared as a Run starts: one cancelled before a node leaves that node's last result there. */
    val newestSeeds = HashMap<String, Map<String, String>>()
    var runLog by mutableStateOf(RunLogState())
    val statusLine = StatusTeller(ctx)
    var runError by mutableStateOf<String?>(null)
    /** What it waits for the person to do: nothing failed. */
    var runWaits: String? = null
    /** The report of the last one that failed or was cancelled, being written. */
    var failedLog: kotlinx.coroutines.Deferred<String?>? = null
    var lastRunMs by mutableStateOf<Long?>(null)
    /** ⚠ Pictures a cancelled Run had already landed: [lastRunMs] is another run's for them. */
    var partialRun: Set<String> = emptySet()
    /** What each node of this run noted so far. */
    val noted = HashMap<String, LinkedHashSet<String>>()
    /** The fixes that redrew nothing, of the sampler that just ran. */
    val fixesLeft = HashMap<String, String>()
    /** The node a Run opens on. */
    var startsOn: String? = null

    // ---- the picture that is forming ----
    var live = false
    /** ONE frame per sampler. */
    val liveFrames = HashMap<String, String>()
    /** Nodes whose finished picture stands in their Output's frame while that enlarges it. */
    val drawnLive = HashSet<String>()

    // ---- the picture that is there ----
    val looks: PostLooks by lazy { makeLooks(this) }
    /** ⭐ What writes the looks into Results: it knows an Output by its node. */
    val keeper: LookKeeper by lazy { makeKeeper(this) }
    /** Pictures whose enlargement was stopped with its Run. */
    var stoppedPlain: Set<String> = emptySet()
    /** The Output whose 3D object is being repainted; what it is to have then; a switch turned meanwhile; stopped at a download's window. */
    var repainting: String? = null
    var repaintFor: com.abrah.nightmare.three.ObjectNode.Steps? = null
    var repaintAgain = false
    var repaintWaits: String? = null

    // ---- its previews, by node ----
    val previewSigs = mutableMapOf<String, String>()
    var previewJob: Job? = null
    val hintSigs = mutableMapOf<String, String>()
    val hintPending = mutableMapOf<String, String>()
    val hintJobs = mutableMapOf<String, Job>()
    val framedSigs = mutableMapOf<String, String>()
    val framedPending = mutableMapOf<String, String>()
    val framedJobs = mutableMapOf<String, Job>()
    val objectRenders = mutableMapOf<String, Pair<String, AddObjects.Render>>()
    val objectRendering = mutableSetOf<String>()
    /** The last mask picture read. */
    @Volatile var maskPictureRead: Pair<String, Bitmap>? = null
    internal val photosRead = PhotosRead()
    val autoMaskCheck = mutableSetOf<String>()
    val pendingAutoFrame = mutableMapOf<String, String?>()
    /** ⚠⚠ Never reset: the editor remembers the last count it honoured. */
    var cropSerial = 0
    val blankImages = mutableSetOf<String>()
    val quietFrames = mutableSetOf<String>()
    /** The number of the newest drawing saved, per node. */
    val drawingSaves = HashMap<String, Int>()
    var posesFitting = false
    var posesTried: Graph? = null
}
