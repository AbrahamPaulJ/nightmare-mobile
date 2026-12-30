package com.abrah.nightmare

import android.os.Handler
import android.os.HandlerThread
import android.util.Log

/**
 * ⭐⭐ **A resident checkpoint is let go once the app has been out of sight and
 * idle for [GRACE_MS]** — the backend's sibling of `segment/IdleRelease`, which
 * does the same for the segmenter and the parser.
 *
 * ⚠⚠ The report this exists for, 2026-09-28: *"after leaving the app, 10GB of
 * RAM remains occupied and is not cleaned"* (FLUX.2). By design a checkpoint
 * under [Residency]'s 65% stays loaded between Runs — and [BackendKeepAliveService]
 * (2026-09-18, the app being killed in the background 4 times in 10) holds the
 * whole process at foreground priority for as long as one is loaded. Together
 * that meant a FLUX.2 backend held ~6 GB of weights plus NPU buffers for as long
 * as the user stayed away, and Android was not allowed to take it back.
 *
 * ⇒ Keep both halves of what those two decisions bought, and bound them: the
 * keep-alive still covers a render in progress and a quick trip to the gallery,
 * and after [GRACE_MS] out of sight with nothing running, [BackendProcess.stop]
 * gives the memory back — which also stops the keep-alive, so the small app
 * process is left as an ordinary background app. The cost is one reload on the
 * next Run (~3–5 s; the weights are page-cached).
 *
 * ⚠⚠⚠ **Never during a render.** [begin]/[end] bracket every run
 * (`HarnessOps.runWorkflow`, and each headless `OpService` op), and the release
 * takes the same lock, so it either happens before a run starts — and the run
 * relaunches the backend — or waits for it to end. A run that ends while the app
 * is still hidden re-arms the timer.
 *
 * ⚠ Only the app going out of SIGHT arms it (`onTrimMemory(UI_HIDDEN)`), never
 * plain idleness: a model resident while the canvas is open is the point of
 * [Residency]. A process started headless by `OpService` is never marked hidden,
 * so a scripted session keeps its backend between ops exactly as before.
 */
object BackendIdle {
    /**
     * ⚠ Long enough for a trip to the photo picker (an external activity, so it
     * hides this UI) or a glance at another app; short beside the time a person
     * who has left stays away. The segmenters' `IdleRelease.IDLE_MS`, same reasoning.
     */
    const val GRACE_MS = 60_000L

    private const val TAG = "BackendIdle"

    // ⚠ Its OWN thread, not the main looper: [BackendProcess.stop] waits for the
    // process to be gone (bounded, but seconds), and it runs under this object's
    // lock so a run's [begin] waits for the stop instead of racing it.
    private val handler by lazy {
        Handler(HandlerThread("backend-idle").apply { start() }.looper)
    }
    // ⚠⚠ Volatile flags, NOT the lock, for everything the MAIN thread touches
    // ([hidden], [visible], [exited]). The lock is held across
    // [BackendProcess.stop] — up to 5 s (SIGTERM, then SIGKILL after 3) — and
    // the first on-device test logged `dvm_lock_sample … main … exited …
    // stopNow` at 98 ms: a slower stop there is an ANR (2026-09-28). The lock
    // stays for [users] and for [begin], which SHOULD wait for a stop in progress.
    @Volatile private var hidden = false
    private var users = 0
    /** ⭐ Set by [exited]: no grace period, release as soon as nothing is running. */
    @Volatile private var exiting = false
    private val task = Runnable { releaseIfIdle("out of sight for ${GRACE_MS / 1000} s") }

    /**
     * ⭐ A VIDEO model is let go [VIDEO_IDLE_MS] after its last clip, even with the app in front (a tester,
     * 2026-12-01: "after a video the model doesn't offload, the RAM stays high at idle"). A Wan backend holds
     * several GB, and a clip is minutes long, so a reload is small beside it; a quick re-run inside the window
     * still finds it resident. Pictures keep [Residency]'s rule: resident while the app is open.
     */
    const val VIDEO_IDLE_MS = 120_000L
    private val videoTask = Runnable { releaseVideoIfIdle() }

    private fun releaseVideoIfIdle() = synchronized(this) {
        val key = BackendProcess.launchedKey
        if (users > 0 || key == null || ModelCatalog.video.none { it.id == key.model }) {
            Log.i(TAG, "not releasing the video model: users=$users key=${key?.model}")
            return@synchronized
        }
        Log.i(TAG, "releasing ${key.model} backend: no clip for ${VIDEO_IDLE_MS / 1000} s")
        BackendProcess.stop()
    }

    /** The app's UI left the screen. */
    fun hidden() {
        hidden = true
        DownloadJob.inSight(false)
        val now = exiting
        handler.removeCallbacks(task)
        if (!now) handler.postDelayed(task, GRACE_MS)
        Log.i(TAG, "hidden: release in ${GRACE_MS / 1000} s unless back or running")
    }

    /** The app is back in front: whatever is resident stays. */
    fun visible() {
        hidden = false
        DownloadJob.inSight(true)
        exiting = false
        handler.removeCallbacks(task)
        handler.removeCallbacksAndMessages(EXIT)
        RunHold.visible()
        Log.i(TAG, "visible: release cancelled")
    }

    /**
     * ⭐ One card of the app was closed ([exited]), unless another one is open: a picture shared to the app gets a card of its
     * own, both show the same run, and tidying the second one away ended it. [task] is the closing card's own id, null when it
     * is already gone from the list (a swipe). ⚠ Nothing at all then, not [hidden]: the card's own onStop has said that, and
     * said late it would let a model go under the card that is back in front.
     */
    fun closed(context: android.content.Context, why: String, task: Int? = null) {
        val other = runCatching {
            context.getSystemService(android.app.ActivityManager::class.java).appTasks.any { t ->
                t.taskInfo?.let { it.numActivities > 0 && it.taskId != task } == true
            }
        }.getOrDefault(false)
        if (other) Log.i(TAG, "not releasing ($why): another card of the app is open") else exited(why)
    }

    /**
     * ⭐⭐ The user CLOSED the app — swiped it from recents, or backed out of it —
     * rather than stepping away: release now, with no grace period.
     *
     * ⚠⚠ The report, 2026-09-28: *"why do I have to force stop the app after I
     * remove it from recent apps for it to offload the model?"* The log showed a
     * swipe at 21:25:35 and a force-stop at 21:25:50 — the backend was alive and
     * waiting out the [GRACE_MS] meant for a trip to another app, with
     * [BackendKeepAliveService] holding the process up. A swipe is not a trip.
     *
     * ⚠⚠ **Mid-render too — the one exception to "never during a render".**
     * First version waited for the run's [end], and the user's next report was
     * *"loaded model, cancelled mid run, removed app from recents, still 10 GB
     * active"*: the log had `Job was cancelled` 31 s after the swipe, because
     * the run sat in a blocking backend read until the render finished by
     * itself (Cancel had not stopped it). A closed app has abandoned its render,
     * so waiting for it only holds the RAM. Stepping away (the [GRACE_MS] path)
     * still never interrupts one.
     *
     * ⚠⚠ The view model lives as long as the process ([AppViewModels]), so nothing else ends the canvas's run: with its
     * engine gone one node failed, and the run went on to the next, a song for minutes in a closed app (2026-12-26).
     * [stopNow] cancels the whole run ([ownRun]).
     */
    fun exited(why: String) {
        hidden = true
        DownloadJob.inSight(false)
        exiting = true
        handler.removeCallbacks(task)
        // ⚠ One request at a time, and [visible] withdraws it: a swipe asks twice (the service, then the activity), and the
        // second one, still waiting behind a slow stop, ended the run started after the app was opened again.
        handler.removeCallbacksAndMessages(EXIT)
        handler.postAtTime({ stopNow(why) }, EXIT, android.os.SystemClock.uptimeMillis())
        Log.i(TAG, "exited ($why): release now")
    }

    /** What [exited]'s request is posted under. */
    private val EXIT = Any()

    /**
     * ⚠ [exited] only: ignores a run in flight, never ignores what is resident.
     * ⚠ The stop runs OUTSIDE the lock: the abandoned run's [end] lands on the
     * main thread while the process is dying, and nothing here needs to wait.
     */
    /**
     * ⭐ Does closing the app stop the backend NOW? ⚠⚠ Audit A05-3: not under a render that is not the canvas's own.
     * A closed app has abandoned ITS render; an API client's ([RunLock] held by anything but the canvas) was never
     * the app's to abandon, and a swipe from recents or the notification's Exit failed it with a backend error.
     */
    internal fun abandons(running: Boolean, lockHolder: String?): Boolean =
        !(running && lockHolder != null && lockHolder != CANVAS)

    /** ⚠ The name the canvas takes [RunLock] under (`HarnessViewModel.run`). */
    const val CANVAS = "canvas"

    /** The canvas's Run or batch under way, null when there is none. */
    @Volatile private var ownRun: kotlinx.coroutines.Job? = null

    /**
     * ⭐ True while the canvas's run ends because the app was closed. A close is an interruption, not the person's Cancel: a clip
     * whose frames are all made keeps them for the next Run (`npu/WanVideoNode`). ⚠ Until that run is over, no longer: an API
     * client's Cancel later is a real one.
     */
    @Volatile internal var closedRun = false
        private set

    /**
     * ⭐ [job] is the canvas's own Run or batch: closing the app cancels it, as its Cancel does. ⚠ Only those two: a health
     * check or an enlargement takes the same latch (`HarnessViewModel.run`) and is not told.
     */
    internal fun ownRun(job: kotlinx.coroutines.Job) {
        ownRun = job
        // ⚠ Not under this object's lock: a run ends on the main thread, and the lock is held across a stop.
        job.invokeOnCompletion {
            if (ownRun === job) ownRun = null
            closedRun = false
        }
    }

    private fun stopNow(why: String) {
        // ⚠ First, and also with nothing resident: between two songs, or before a model is up, there is no engine to stop.
        // ⚠ Before the engine is stopped: a read that fails under a run still active is only a failed node.
        if (abandons(true, RunLock.heldBy)) ownRun?.let {
            Log.i(TAG, "ending the canvas's run: $why")
            closedRun = true
            it.cancel(kotlinx.coroutines.CancellationException(why))
            // ⚠ One that had just ended: nothing else would clear it.
            if (it.isCompleted) closedRun = false
            HexAnima.cancelConversion()
        }
        val key = BackendProcess.launchedKey
        val song = com.abrah.nightmare.music.SongHold.making
        if (key == null && !BackendProcess.upscalerServer && !song) {
            Log.i(TAG, "not releasing ($why): nothing resident")
            exitDone()
            return
        }
        val running = synchronized(this) { users > 0 }
        if (!abandons(running, RunLock.heldBy)) {
            // [exiting] is set: the model goes at that run's [end] ("the app was closed during a run").
            Log.i(TAG, "not releasing yet ($why): ${RunLock.heldBy}'s render is in flight")
            return
        }
        // ⭐ A song of no canvas run (a headless op's) ends with the app too: its engine is a process of its own, which
        // [BackendProcess.stop] does not reach.
        if (com.abrah.nightmare.music.SongHold.stopAll(why)) Log.i(TAG, "ending the song: $why")
        if (key != null || BackendProcess.upscalerServer) {
            Log.i(TAG, "releasing ${key?.model ?: "upscaler"} backend: $why" +
                if (running) ". Abandoning the run in flight" else "")
            BackendProcess.stop()
        }
        synchronized(this) { exiting = false }
    }

    /**
     * ⭐ Audit A01-7: an exit asks for ONE release. Only [visible] cleared the flag, so with the API on, every render
     * after a swipe from recents unloaded the model at its end and the next request loaded it again. Later renders
     * get the ordinary [GRACE_MS]. ⚠ Kept while a run is in flight: that run's [end] still owes the release.
     */
    private fun exitDone() = synchronized(this) { if (users == 0) exiting = false }

    /** ⚠ Tests only: the next [end] would release at once. */
    internal fun releasesAtOnce(): Boolean = exiting

    /**
     * ⭐ The notification's Free memory: the resident model goes now, app in front or not. ⚠ Never under a run (the
     * lock and [users], as the grace path); a download is not a backend user and carries on.
     */
    fun freeNow(why: String) {
        handler.removeCallbacks(task)
        handler.removeCallbacks(videoTask)
        handler.post {
            synchronized(this) {
                if (users > 0) {
                    Log.i(TAG, "not releasing ($why): a run is using it")
                    return@synchronized
                }
                val key = BackendProcess.launchedKey
                if (key == null && !BackendProcess.upscalerServer) {
                    Log.i(TAG, "not releasing ($why): nothing resident")
                    return@synchronized
                }
                Log.i(TAG, "releasing ${key?.model ?: "upscaler"} backend: $why")
                BackendProcess.stop()
            }
        }
    }

    /** ⭐ Memory pressure while hidden: no grace period. */
    fun pressure() {
        handler.removeCallbacks(task)
        handler.post { releaseIfIdle("memory pressure while out of sight") }
    }

    /** ⭐ A render (canvas, headless op or API) is using the backend now: between its [begin] and [end]. */
    fun inUse(): Boolean = synchronized(this) { users > 0 }

    /** [hold]: it keeps the app up ([RunHold]). ⚠ Not the check at each app opening: the notification blinked with no model loaded. */
    fun begin(hold: Boolean = true) {
        synchronized(this) { users++; if (hold) RunHold.take() }
        handler.removeCallbacks(task)
        handler.removeCallbacks(videoTask)
    }

    fun end() {
        val (rearm, now) = synchronized(this) {
            users = maxOf(0, users - 1)
            if (users == 0) RunHold.release()
            (hidden && users == 0) to exiting
        }
        // ⭐ The run is over, so its songs' hold is too ([com.abrah.nightmare.music.SongHold]).
        if (!inUse()) com.abrah.nightmare.music.SongHold.release()
        val key = BackendProcess.launchedKey
        if (key != null && ModelCatalog.video.any { it.id == key.model }) {
            handler.removeCallbacks(videoTask)
            handler.postDelayed(videoTask, VIDEO_IDLE_MS)
        }
        if (rearm) {
            handler.removeCallbacks(task)
            // ⚠ After [exited], the run that held the release off was the last
            // reason to keep the model: go now, not a grace period later.
            if (now) handler.post { releaseIfIdle("the app was closed during a run"); exitDone() }
            else handler.postDelayed(task, GRACE_MS)
        }
    }

    /** ⚠ Hidden, nothing running, and something actually resident — all three. */
    private fun releaseIfIdle(why: String) = synchronized(this) {
        // ⚠ Every early return SAYS so: this path shipped in 1.6.049 and was never
        // once seen in a log, and a silent skip is indistinguishable from never
        // being called (2026-09-28).
        if (!hidden || users > 0) {
            Log.i(TAG, "not releasing ($why): hidden=$hidden users=$users")
            return@synchronized
        }
        val key = BackendProcess.launchedKey
        if (key == null && !BackendProcess.upscalerServer) {
            Log.i(TAG, "not releasing ($why): nothing resident")
            return@synchronized
        }
        Log.i(TAG, "releasing ${key?.model ?: "upscaler"} backend: $why")
        BackendProcess.stop()
    }

    /** ⚠ Tests only. */
    internal fun resetForTest() = synchronized(this) { hidden = false; users = 0; RunHold.release(); exiting = false; ownRun = null; closedRun = false }

    /** ⚠ Tests only: [block] on the thread the releases run on, as a stop that takes its time. */
    internal fun onItsThreadForTest(block: () -> Unit) { handler.post(block) }
}
