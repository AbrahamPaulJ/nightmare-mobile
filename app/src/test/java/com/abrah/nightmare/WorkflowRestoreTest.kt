package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.cancel
import com.abrah.nightmare.canvas.Pt
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.WorkflowStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/**
 * ⚠⚠ **Does the canvas a user left behind actually come back?**
 *
 * The autosave is restored by a `LaunchedEffect` in `HarnessScreen`, beside two
 * others that fire on the same first composition. One of them —
 * `checkBackend()` — takes the view model's `busy` latch **synchronously** and
 * then suspends on an HTTP call, so anything routed through [HarnessViewModel]'s
 * `run` afterwards is refused with "already running".
 *
 * ⇒ The restore was routed through exactly that, so on a cold start it lost
 * every time and the user's graph was silently replaced by `defaultWorkflow()`.
 * ⚠⚠ And the canvas AUTOSAVES on the next gesture, so panning the default graph
 * overwrote the file the restore had just failed to read. The visible symptom is
 * "my workflow is gone", one step removed from the cause.
 *
 * ⚠ This is the SECOND time these effects have raced over that latch — the
 * first cost a scripted op that vanished in silence (`notes/HANDOFF.md` §5).
 * The lesson recorded then covered `runOp`; the restore was never considered.
 *
 * ⚠ Robolectric because the view model is an `AndroidViewModel` and the store is
 * a real file in `filesDir` — the file is the thing under test.
 */
@RunWith(RobolectricTestRunner::class)
class WorkflowRestoreTest {
    private val opened = mutableListOf<HarnessViewModel>()
    private fun opened() = HarnessViewModel(app).also { opened += it }

    /** ⭐ As Android closes them: left open, each went on reading the disk under the next test. */
    @org.junit.After
    fun close() = opened.forEach { it.viewModelScope.cancel() }

    /** ⭐ The app opened and closed again and again: a closed one stops reading the model list, so the next has the phone to itself. */
    @Test
    fun aClosedAppStopsReadingTheModelList() {
        fun reading() = Thread.getAllStackTraces().values.count { st -> st.any { it.className.contains("HarnessViewModel") && it.methodName.contains("refreshModels") } }
        fun within(ms: Long, ok: () -> Boolean): Boolean {
            val until = System.currentTimeMillis() + ms
            while (!ok() && System.currentTimeMillis() < until) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(2) }
            return ok()
        }
        assertTrue("another class's readers are done", within(20_000) { reading() == 0 })
        val six = List(6) { opened() }
        assertTrue("they read", within(5_000) { reading() > 1 })
        six.forEach { it.viewModelScope.cancel() }
        assertTrue("and stop", within(1_000) { reading() == 0 })
    }

    /** ⭐ Several downloads finishing, an import: each refresh stops the read before it, and the last one's list comes, never a part of one. */
    @Test
    fun manyRefreshesInARowEndWithTheWholeList() {
        val vm = opened()
        val sizes = mutableSetOf<Int>()
        fun turn() { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); sizes += vm.modelRows.size; Thread.sleep(20) }
        repeat(30) { vm.refreshModels(); turn() }
        val until = System.currentTimeMillis() + 10_000
        while (vm.modelRows.isEmpty() && System.currentTimeMillis() < until) turn()
        val whole = ModelCatalog.all.filterNot { it.mature || it.hiddenHere(DeviceProbe.caps(), here = false) }.map { it.id }
        assertEquals(whole, vm.modelRows.map { it.spec.id })
        assertEquals("nothing or all of it", emptySet<Int>(), sizes - setOf(0, whole.size))
    }


    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** The same directory [HarnessViewModel] keeps its own store in. */
    private fun store() = WorkflowStore(File(app.filesDir, "workflows"))

    /**
     * A graph nothing else in the app would produce, so "it came back" cannot be
     * confused with "the default happens to look like this".
     */
    private fun mine() = Workflow(
        Graph(listOf(Node("only_mine", "sd.clip_encode", mapOf("prompt" to "kept", "negative" to "")))),
        mapOf("only_mine" to Pt(12f, 34f)),
    )

    private fun seed() = store().save("current", mine(), NODE_TYPES)

    /** ⚠ A `checkBackend()` left under way still counts as a backend user and a wake lock holder for later classes. */
    @org.junit.After
    fun noRunLeftOver() {
        BackendIdle.resetForTest()
        RunWakeLock.resetForTest()
    }

    /**
     * ⚠⚠ Run the queued coroutines, and keep running them.
     *
     * `viewModelScope` dispatches on Main, which Robolectric leaves PAUSED, so
     * SOMETHING has to drain it or nothing here happens at all. ⚠ And one
     * `idle()` is not enough: the restore hops to `Dispatchers.IO` for the file
     * read and posts its continuation BACK to Main, which a single drain has
     * already passed. Draining repeatedly covers both halves.
     *
     * ⚠⚠ Both mistakes were made here in turn, and each made every test in this
     * file pass or fail for the wrong reason — "the restore did not clobber my
     * edit" reads green when no restore ever ran. The control
     * [theSavedCanvasComesBackOnItsOwn] is what caught them, twice; a suite
     * without it would have shipped a fix for a bug it never reproduced.
     */
    private fun settle() {
        repeat(50) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    /**
     * ⭐ The cold start, in the order `HarnessScreen`'s effects actually run it:
     * the backend probe first, then the restore.
     *
     * ⚠ `checkBackend()` is not awaited on purpose. That is the production
     * shape — it sets `busy` and suspends — and awaiting it here would test a
     * sequence the app never performs.
     */
    @Test
    fun theSavedCanvasComesBackEvenThoughTheBackendProbeWentFirst() {
        seed()
        val vm = opened()
        vm.checkBackend()
        vm.restoreWorkflow()
        settle()
        assertTrue(
            "the probe held the latch and the user's graph was dropped: " +
                vm.canvas.workflow.graph.nodes.map { it.id },
            "only_mine" in vm.canvas.workflow.graph.byId,
        )
        assertEquals(Pt(12f, 34f), vm.canvas.workflow.positions["only_mine"])
    }

    /** …and with nothing racing it, which is the control. */
    @Test
    fun theSavedCanvasComesBackOnItsOwn() {
        seed()
        val vm = opened()
        vm.restoreWorkflow()
        settle()
        assertTrue("only_mine" in vm.canvas.workflow.graph.byId)
    }

    /**
     * ⚠⚠ Restoring is a ONE-TIME event, not something that repeats every time
     * the canvas is shown again.
     *
     * The effect is keyed on `showCanvas`, so it re-fires on every return from
     * the Workflows or Models tab. Re-reading the file there can only revert
     * edits the autosave has not caught up with yet — the canvas already holds
     * the truth by then.
     */
    @Test
    fun comingBackToTheCanvasDoesNotRereadTheFileOverLiveEdits() {
        seed()
        val vm = opened()
        vm.restoreWorkflow()
        settle()
        assertTrue("the restore never ran, so this proves nothing",
            "only_mine" in vm.canvas.workflow.graph.byId)

        // The user drags a node. The autosave is asynchronous; the canvas is
        // authoritative from this moment on.
        vm.updateCanvas(vm.canvas.copy(workflow = vm.canvas.workflow.moved("only_mine", Pt(99f, 99f))))

        // Off to Models and back.
        vm.setCanvasVisible(false)
        vm.setCanvasVisible(true)
        vm.restoreWorkflow()
        settle()

        assertEquals(
            "returning to the canvas reverted a live edit",
            Pt(99f, 99f), vm.canvas.workflow.positions["only_mine"],
        )
    }

    /**
     * ⚠ A workflow opened from the Workflows tab must not be replaced by the
     * restore either — `openWorkflow` has just made the canvas authoritative.
     */
    @Test
    fun aWorkflowOpenedByHandSurvivesTheRestore() {
        seed()
        val vm = opened()
        val chosen = Workflow(
            Graph(listOf(Node("chosen", "sd.clip_encode", mapOf("prompt" to "x", "negative" to "")))),
            mapOf("chosen" to Pt(0f, 0f)),
        )
        vm.openWorkflow(chosen)
        vm.setCanvasVisible(true)
        vm.restoreWorkflow()
        settle()
        assertTrue("chosen" in vm.canvas.workflow.graph.byId)
    }

    /** ⚠ Nothing saved is not an error, and must leave the default in place. */
    @Test
    fun aFirstEverRunKeepsTheDefaultWorkflow() {
        val vm = opened()
        vm.restoreWorkflow()
        settle()
        assertTrue("generate" in vm.canvas.workflow.graph.byId)
    }

    // ---- the two latches ---------------------------------------------------

    /**
     * ⭐⭐⭐ **A model download must NOT make the canvas's Run button a
     * Cancel.**
     *
     * ⚠⚠⚠ `busy` used to mean "a run OR an install", because the harness
     * screen gates the same buttons on either. The canvas reads the same flag to
     * decide whether Run becomes a red **Cancel** — so an 8.6 GB download put
     * one there, and pressing it called `cancelRun`, whose `runJob` is null when
     * nothing is rendering: it aborted whatever HTTP the backend had open, said
     * "cancelling…", and the download carried on. Reported from the phone with
     * a screenshot, 2026-09-15.
     *
     * ⚠ [HarnessViewModel.working] is the OR, and only the harness reads it.
     */
    @Test
    fun aDownloadDoesNotPutACancelOnTheCanvas() {
        val vm = opened()
        assertTrue("nothing is happening yet", !vm.busy && !vm.working)

        // ⚠ An import is the cheapest install to start: it needs no network,
        // and it sets the same latch by the same lines as every other one.
        vm.importModel(android.net.Uri.parse("content://nothing/here"), "made_up")

        assertTrue("an install is a run to the harness", vm.working)
        assertTrue(
            "…but NOT to the canvas, or Run turns into a Cancel that cancels nothing",
            !vm.busy,
        )
        settle()
    }

    /**
     * ⚠⚠ And Run is still refused during one OF A MODEL IT LOADS (since GitHub #68 every other run goes ahead,
     * `RunBesideDownloadTest`) — with that model's own popup, which names it and shows how far it is. "already running" was true and
     * useless: nothing was running that the user had started or could see from the canvas.
     */
    @Test
    fun runDuringADownloadSaysWhatIsDownloading() {
        val vm = opened()
        val own = vm.canvasModels().first()
        vm.importModel(android.net.Uri.parse("content://nothing/here"), own)
        vm.runCanvas()
        assertEquals("the popup is that model's: ${vm.runError}", own, vm.missingModel?.installId)
        assertEquals("and no line beside it", null, vm.runError)
        settle()
    }

    // ---- what may replace the canvas ---------------------------------------

    /**
     * ⭐⭐⭐ **Leaving a flow keeps its edits; opening it again brings them back** (per-flow autosave, the user's
     * call 2026-10-29, after testers called the "unsaved edits" popup unnecessary, Saved #7281-7284).
     *
     * ⚠ The control is the OTHER flow: img2img opens as its own fresh build, not with this prompt, so the test
     * fails for a draft keyed on nothing (every flow restoring the last canvas).
     */
    @Test
    fun leavingAFlowKeepsItsEditsAndReopeningRestoresThem() {
        val vm = opened()
        vm.openRecipe(com.abrah.nightmare.canvas.RECIPES.first { it.id == "txt2img" })
        settle()
        vm.updateCanvas(vm.canvas.setParam("prompt", "prompt", "mine, typed by hand"))
        settle()
        assertTrue("the canvas must be dirty for this to mean anything", vm.activeFlow.dirty)

        vm.openRecipe(com.abrah.nightmare.canvas.RECIPES.first { it.id == "img2img" })
        settle()
        assertTrue("it opens at once, no question", vm.canvas.workflow.graph.nodes.any { it.id == "image" })
        assertTrue(
            "another flow must not get this flow's prompt",
            vm.canvas.workflow.graph.byId["prompt"]?.params?.get("prompt") != "mine, typed by hand",
        )

        vm.openRecipe(com.abrah.nightmare.canvas.RECIPES.first { it.id == "txt2img" })
        settle()
        assertEquals("mine, typed by hand", vm.canvas.workflow.graph.byId["prompt"]?.params?.get("prompt"))
        assertTrue("a restored draft still reads as edited", vm.activeFlow.dirty)
    }

    /** ⚠ A CLEAN canvas leaves no draft: reopening an unedited flow is its fresh build. */
    @Test
    fun anUneditedFlowLeavesNoDraft() {
        val vm = opened()
        vm.openRecipe(com.abrah.nightmare.canvas.RECIPES.first { it.id == "txt2img" })
        settle()
        assertTrue("an opened flow is its own baseline", !vm.activeFlow.dirty)

        vm.openRecipe(com.abrah.nightmare.canvas.RECIPES.first { it.id == "img2img" })
        settle()
        assertTrue(vm.canvas.workflow.graph.nodes.any { it.id == "image" })
        vm.openRecipe(com.abrah.nightmare.canvas.RECIPES.first { it.id == "txt2img" })
        settle()
        assertTrue("nothing was edited, so nothing was kept", !vm.activeFlow.dirty)
    }

    /**
     * ⭐⭐⭐ **The model list exists before any screen is opened.**
     *
     * ⚠⚠⚠ `modelRows` was filled only by opening the Models tab. The
     * sampler's checkpoint picker is drawn from it and was hidden when it was
     * empty, so on a COLD START a sampler's inspector had no Checkpoint field at
     * all — reported the minute a fresh APK was installed, 2026-09-16.
     *
     * ⚠⚠ **A sheet must not depend on a screen having been opened.** Anything
     * filled by navigation is empty on the path that skips it, and that is the
     * path a new user takes. This test constructs the view model and asks
     * NOTHING of it, which is the whole point.
     */
    @Test
    fun aFreshViewModelAlreadyKnowsTheModelCatalogue() {
        val vm = opened()
        // ⚠ Filled OFF the main thread since 2026-10-05 (the rows read cost a
        // 1 s freeze): still with nothing opened, just not synchronously. Wait
        // for it — a bounded wait, so a fill that never comes still fails.
        val deadline = System.currentTimeMillis() + 10_000
        while (vm.modelRows.isEmpty() && System.currentTimeMillis() < deadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        assertTrue(
            "nothing was opened, so nothing filled it: " + vm.modelRows.size,
            vm.modelRows.isNotEmpty(),
        )
        // ⭐ The adult models only with Show mature content on (off here), [ModelSpec.mature].
        assertEquals(ModelCatalog.all.filterNot { it.mature || it.hiddenHere(DeviceProbe.caps(), here = false) }.map { it.id }, vm.modelRows.map { it.spec.id })
    }

    /**
     * ⭐ Audit A08-6: a photo chosen in a picker Android killed the app under. Its result is delivered before the
     * saved flow is back; set on the starter flow, it was lost when the restore replaced the flow.
     */
    @Test
    fun anEditMadeBeforeTheRestoreLandsIsOnTheRestoredFlow() {
        seed()
        val vm = opened()
        vm.editAfterRestore { s -> s.setParam("only_mine", "prompt", "picked") }
        vm.restoreWorkflow()
        settle()
        assertEquals("picked", vm.canvas.workflow.graph.byId["only_mine"]?.params?.get("prompt"))
        // …and it is what the autosave holds.
        vm.flushAutosave()
        settle()
        assertEquals("picked", store().load("current")?.workflow?.graph?.byId?.get("only_mine")?.params?.get("prompt"))
        // After the restore the same call is an ordinary edit.
        vm.editAfterRestore { s -> s.setParam("only_mine", "prompt", "again") }
        assertEquals("again", vm.canvas.workflow.graph.byId["only_mine"]?.params?.get("prompt"))
        vm.viewModelScope.cancel()
    }

    /** ⭐ Audit A08-6: an edit of the starter flow just before the restore does not save the starter flow over the file. */
    @Test
    fun anEarlyEditDoesNotSaveTheStarterFlowOverTheSavedOne() {
        seed()
        val vm = opened()
        val first = vm.canvas.workflow.graph.nodes.first().id
        vm.editCanvas { s -> s.setParam(first, "audit_marker", "1") }
        vm.restoreWorkflow()
        settle()
        Thread.sleep(400)
        settle()
        assertNotNull("the saved flow was written over", store().load("current")?.workflow?.graph?.byId?.get("only_mine"))
        assertTrue("only_mine" in vm.canvas.workflow.graph.byId)
        vm.viewModelScope.cancel()
    }

    /** ⭐ FIXREVIEW-2 on A08-6: a flow opened with no restore ever started is still autosaved. */
    @Test
    fun aFlowOpenedBeforeAnyRestoreIsStillAutosaved() {
        val vm = opened()
        vm.openWorkflow(mine())
        vm.editCanvas { s -> s.setParam("only_mine", "prompt", "kept") }
        vm.flushAutosave()
        settle()
        assertEquals("kept", store().load("current")?.workflow?.graph?.byId?.get("only_mine")?.params?.get("prompt"))
        vm.viewModelScope.cancel()
    }
}
