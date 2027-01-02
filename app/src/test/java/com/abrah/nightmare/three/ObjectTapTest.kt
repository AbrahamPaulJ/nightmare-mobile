package com.abrah.nightmare.three

import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.RunWakeLock
import com.abrah.nightmare.BackendIdle
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.Graph
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.HarnessViewModel.MissingModel
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeRun
import com.abrah.nightmare.Outcome
import com.abrah.nightmare.Value
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.imageTo3dWorkflow
import com.abrah.nightmare.sources
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/** ⭐ "Repaint with Klein 4B" switched on a finished object repaints that one, and off brings the unpainted one back (Abraham, 2027-01-01). */
@RunWith(RobolectricTestRunner::class)
class ObjectTapTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var vm: HarnessViewModel
    private val asked = mutableListOf<Map<String, Map<String, String>>>()
    private val was = ObjectBrush.inBuild

    @Before fun setUp() {
        ObjectBrush.inBuild = true
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750", ramBytes = 12L shl 30))
        vm = HarnessViewModel(app)
        vm.repaintRuns = { asked += it; null }
    }

    @After fun tearDown() { ObjectBrush.inBuild = was; DeviceProbe.measuredForTest(null) }

    private fun settle() = repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }

    private fun value(name: String): Value.Object {
        val f = File(app.cacheDir, name).apply { writeBytes(SmallGlb.bytes()) }
        val still = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        return Value.Object(f.path, 2, 8, 8, vm.ops.images.put(still, id = objectPosterId(f)))
    }

    /** The flow with its seed set to 7, as a Run left it: [shown] on the Output. */
    private fun made(plain: Value.Object, shown: Value.Object) {
        val w = imageTo3dWorkflow()
        val g = w.graph.withParams("object", mapOf(ObjectNode.SEED to "7")).withParams("output", ObjectNode.stepsOf(plain.path, shown.path).params())
        // ⚠ From an empty canvas: of a node that is there already, the clips handed in are not taken ([HarnessViewModel.updateCanvas]).
        vm.openWorkflow(Workflow(Graph(emptyList()), emptyMap()))
        vm.updateCanvas(CanvasState(w.copy(graph = g)).copy(videos = mapOf("object" to plain.path, "output" to shown.path)))
        vm.noteObjects(g, mapOf("object" to plain, "output" to shown))
        vm.keepLanded(mapOf("output" to shown), w.copy(graph = g))
        settle()
        assertEquals("control: the object is on the Output", shown.path, vm.canvas.videos["output"])
    }

    private fun switch(on: Boolean) { vm.updateCanvas(vm.canvas.setParam("output", ObjectNode.REPAINT, "$on")); settle() }
    private fun isOn() = vm.canvas.workflow.graph.byId["output"]!!.params[ObjectNode.REPAINT] == "true"

    private fun details(on: Boolean) { vm.updateCanvas(vm.canvas.setParam("output", ObjectNode.DETAILS, "$on")); settle() }
    private fun steps() = ObjectNode.steps(vm.canvas.workflow.graph.byId["output"]!!)

    /** ⭐ "Add details from image" (Abraham, 2027-01-01): on from the start, and turning it makes nothing again. */
    @Test
    fun theDetailsGoOffAndOnWithoutARun() {
        assertTrue("on from the start", ObjectNode.details(imageTo3dWorkflow().graph.byId["output"]!!))
        val plain = value("solid_7.glb"); val coloured = value("solid_7_coloured.glb")
        made(plain, coloured)
        details(false)
        assertEquals(plain.path, vm.canvas.videos["output"]); assertEquals(plain.posterId, vm.canvas.previews["output"]!!.first)
        details(true)
        assertEquals(coloured.path, vm.canvas.videos["output"])
        assertTrue("nothing was made again", asked.isEmpty())
    }

    /** ⭐ Made with it off: on, the step is a Run on that object's own seed. Stopped, the switch says what is shown. */
    @Test
    fun theDetailsAreAddedToTheObjectThatIsThere() {
        val plain = value("solid_8.glb")
        made(plain, plain)
        details(true)
        assertEquals(listOf(mapOf("object" to mapOf("seed" to "7"))), asked)
        assertEquals(ObjectNode.Steps(details = false, repaint = false), steps())
    }

    /** ⚠ With a real run: the second switch stops the first step and asks for both, and they stay on while that one works. */
    @Test
    fun aSwitchTurnedDuringAStepIsAskedForAndStaysOn() {
        val plain = value("solid_10.glb")
        made(plain, plain)
        vm.repaintRuns = { pins -> vm.run("canvas") { asked += pins; kotlinx.coroutines.awaitCancellation() } }
        fun until(what: String, done: () -> Boolean) { repeat(400) { shadowOf(Looper.getMainLooper()).idle(); if (done()) return; Thread.sleep(5) }; throw AssertionError("never: $what") }
        try {
            details(true)
            until("the first step works") { asked.size == 1 }
            switch(true)
            until("the second step works") { asked.size == 2 }
            settle()
            assertTrue("it goes on", vm.busy)
            assertEquals("both are still asked for", ObjectNode.Steps(details = true, repaint = true), steps())
            vm.cancelRun()
            until("stopped") { !vm.busy }
            settle()
            assertEquals("the switches say what is shown", ObjectNode.Steps(details = false, repaint = false), steps())
        } finally {
            if (vm.busy) { vm.cancelRun(); until("the end") { !vm.busy } }
            BackendIdle.resetForTest(); RunWakeLock.resetForTest()
        }
    }

    /** ⭐ Both switches: each pair of them is an object of its own, and a repainting stopped leaves the details on. */
    @Test
    fun theTwoSwitchesDoNotMixUpTheirObjects() {
        val plain = value("solid_9.glb"); val coloured = value("solid_9_coloured.glb")
        made(plain, coloured)
        switch(true)
        assertEquals("the one with both is not there yet", 1, asked.size)
        assertEquals(coloured.path, vm.canvas.videos["output"])
        assertEquals(ObjectNode.Steps(details = true, repaint = false), steps())
        assertEquals(ObjectNode.Steps(details = true, repaint = true), ObjectNode.stepsOf(plain.path, plain.path.removeSuffix(".glb") + "_coloured_painted.glb"))
    }

    @Test
    fun switchedOnItRepaintsTheObjectThatIsThere() {
        val plain = value("solid_1.glb")
        made(plain, plain)
        switch(true)
        assertEquals("a Run on that object's own seed", listOf(mapOf("object" to mapOf("seed" to "7"))), asked)
        // The stand-in painted nothing, as a Run that was stopped.
        assertEquals(plain.path, vm.canvas.videos["output"])
        assertFalse("the switch says what is shown", isOn())
    }

    /** ⭐ An edit before the object, its seed random too: the Run that repaints takes every seed that made what is there, or it edits anew and makes another object. */
    @Test
    fun theRepaintingKeepsTheSeedsOfWhatCameBefore() {
        editThenObject { g, plain -> vm.noteObjects(g, mapOf("object" to plain, "output" to plain)) }
        assertEquals(listOf(mapOf("edit" to mapOf("seed" to "1234"), "object" to mapOf("seed" to "7"))), asked)
    }

    /** ⭐ …also when that Run was stopped while it painted: it never came to its end, and the object is there. */
    @Test
    fun aStoppedRunsObjectKeepsThemToo() {
        editThenObject(stopped = true) { _, _ -> }
        assertEquals(listOf(mapOf("edit" to mapOf("seed" to "1234"), "object" to mapOf("seed" to "7"))), asked)
    }

    /** ⚠ A seed nobody knows any more: nothing is made on its own, for it would be another object. The switch stays on for the next Run. */
    @Test
    fun anEditWhoseSeedIsGoneWaitsForTheNextRun() {
        editThenObject(told = false) { _, _ -> }
        assertTrue("$asked", asked.isEmpty()); assertTrue(isOn())
    }

    /** ⚠ …a fix of faces that rolls too, though the picture's own seed is set. */
    @Test
    fun aFixWhoseSeedIsGoneWaitsAsWell() {
        editThenObject(told = false, edit = mapOf("seed" to "5")) { _, _ -> }
        assertEquals("control: with no fix there is nothing to wait for", listOf(mapOf("object" to mapOf("seed" to "7"))), asked)
        asked.clear()
        editThenObject(told = false, edit = mapOf("seed" to "5", com.abrah.nightmare.detail.Detailer.FIX_FACES to "true")) { _, _ -> }
        assertTrue("$asked", asked.isEmpty()); assertTrue(isOn())
    }

    /** ⭐ The object came from the cache and a branch beside it drew again: it is asked for as it stands there now, not as it was first. */
    @Test
    fun aBranchBesideTheObjectKeepsItsNewestPicture() {
        val beside = Node("beside", "flux2.sample", mapOf("seed" to "0"), sources("image" to "image"))
        editThenObject(more = listOf(beside)) { g, plain ->
            for (seed in listOf(11, 12)) {
                vm.noteNodeRun(NodeRun("beside", "flux2.sample", Outcome.RAN, 1_000, "seed $seed  4st"))
                vm.noteObjects(g, mapOf("object" to plain, "output" to plain))
            }
        }
        assertEquals(listOf(mapOf("edit" to mapOf("seed" to "1234"), "beside" to mapOf("seed" to "12"), "object" to mapOf("seed" to "7"))), asked)
    }

    /** ⭐ A song in the same flow stays the one that is there, and a song whose seed is gone is not made anew behind the person's back. */
    @Test
    fun aSongInTheSameFlowStays() {
        val song = Node("song", "music.sample", mapOf("seed" to "0"))
        editThenObject(more = listOf(song)) { g, plain ->
            vm.noteNodeRun(NodeRun("song", "music.sample", Outcome.RAN, 1_000, "seed 77  3:00"))
            vm.noteObjects(g, mapOf("object" to plain, "output" to plain))
        }
        assertEquals(listOf(mapOf("edit" to mapOf("seed" to "1234"), "song" to mapOf("seed" to "77"), "object" to mapOf("seed" to "7"))), asked)
        asked.clear()
        val set = mapOf("seed" to "5")
        editThenObject(told = false, edit = set, more = listOf(song)) { _, _ -> }
        assertEquals("control: no song was made, so none is lost", 1, asked.size)
        asked.clear()
        editThenObject(told = false, edit = set, more = listOf(song), shows = { it.copy(videos = it.videos + ("song" to value("song.mp4").path)) }) { _, _ -> }
        assertTrue("$asked", asked.isEmpty()); assertTrue(isOn())
    }

    /** ⭐ The next Run was cancelled: a song it had not made yet is still the last one, and a picture that had landed beside the object is the new one. */
    @Test
    fun aCancelledRunLeavesEachNodeTheSeedOfWhatItShows() {
        val more = listOf(Node("song", "music.sample", mapOf("seed" to "0")), Node("beside", "flux2.sample", mapOf("seed" to "0"), sources("image" to "image")))
        editThenObject(more = more, stopped = true, first = {
            vm.noteNodeRun(NodeRun("song", "music.sample", Outcome.RAN, 1_000, "seed 77  3:00"))
            vm.noteNodeRun(NodeRun("beside", "flux2.sample", Outcome.RAN, 1_000, "seed 11  4st"))
            vm.aRunStarts()
        }, shows = { it.copy(videos = it.videos + ("song" to value("song.mp4").path)) }) { _, _ -> vm.noteNodeRun(NodeRun("beside", "flux2.sample", Outcome.RAN, 1_000, "seed 12  4st")) }
        assertEquals(
            listOf(mapOf("edit" to mapOf("seed" to "1234"), "song" to mapOf("seed" to "77"), "beside" to mapOf("seed" to "12"), "object" to mapOf("seed" to "7"))), asked,
        )
    }

    /** ⚠ A picture beside it whose Output alone is still known, its seed gone: it is not drawn anew either. */
    @Test
    fun aPictureBesideItWhoseSeedIsGoneWaitsToo() {
        val more = listOf(Node("beside", "flux2.sample", mapOf("seed" to "0"), sources("image" to "image")), Node("shown", "core.output", inputs = sources("media" to "beside")))
        editThenObject(told = false, edit = mapOf("seed" to "5"), more = more) { _, _ -> }
        assertEquals("control: nothing is shown there", 1, asked.size)
        asked.clear()
        editThenObject(told = false, edit = mapOf("seed" to "5"), more = more, shows = { it.copy(rendered = it.rendered + ("shown" to "p1")) }) { _, _ -> }
        assertTrue("$asked", asked.isEmpty()); assertTrue(isOn())
    }

    /** [shows]: what else stands on the canvas. ⚠ Given as the flow opens: of a node that is there already it is not taken ([HarnessViewModel.updateCanvas]). */
    private fun editThenObject(stopped: Boolean = false, told: Boolean = true, edit: Map<String, String> = mapOf("seed" to "0"), more: List<Node> = emptyList(), first: () -> Unit = {}, shows: (CanvasState) -> CanvasState = { it }, ended: (Graph, Value.Object) -> Unit) {
        val w = imageTo3dWorkflow()
        val edit = Node("edit", "flux2.sample", edit, sources("image" to "image"))
        val g = Graph(w.graph.nodes.flatMap { if (it.id == "object") listOf(edit, it.copy(inputs = sources("image" to "edit"))) else listOf(it) } + more)
            .withParams("output", mapOf(ObjectNode.DETAILS to "false"))
        val plain = value("solid_10.glb")
        vm.openWorkflow(Workflow(Graph(emptyList()), emptyMap()))
        vm.updateCanvas(shows(CanvasState(w.copy(graph = g)).copy(videos = mapOf("object" to plain.path, "output" to plain.path))))
        first()
        // As a Run's lines say it (HarnessOps.runRolled).
        if (told) vm.noteNodeRun(NodeRun("edit", "flux2.sample", Outcome.RAN, 1_000, "seed 1234  4st"))
        vm.noteNodeRun(NodeRun("object", ObjectNode.name, Outcome.RAN, 1_000, "seed 7"))
        ended(g, plain)
        vm.keepLanded(mapOf("output" to plain), w.copy(graph = g), stopped = stopped)
        settle()
        assertTrue("control: a Run would roll", vm.ops.rollsSeeds(Graph(g.nodes.filter { it.id == "object" })))
        switch(true)
    }

    @Test
    fun offAndOnAgainGoBetweenTheTwoWithoutARun() {
        val plain = value("solid_2.glb"); val painted = value("solid_2_painted.glb")
        made(plain, painted)
        switch(false)
        assertEquals(plain.path, vm.canvas.videos["output"]); assertEquals(plain.posterId, vm.canvas.previews["output"]!!.first)
        switch(true)
        assertEquals(painted.path, vm.canvas.videos["output"]); assertEquals(painted.posterId, vm.canvas.previews["output"]!!.first)
        assertTrue("nothing was made again", asked.isEmpty()); assertTrue(isOn())
    }

    /** ⚠ Everybody's first use: Klein 4B is not here yet, and a plain Run after its download would roll a seed and make another object. */
    @Test
    fun theRunAfterTheDownloadRepaintsTheSameObject() {
        val plain = value("solid_4.glb")
        made(plain, plain)
        vm.updateCanvas(vm.canvas.setParam("object", ObjectNode.SEED, "0").setParam("output", MediaOutputNode.AUTOSAVE, "false")); settle()
        vm.repaintRuns = { asked += it; vm.missingModel = MissingModel.Engine; null }
        switch(true)
        assertTrue("the switch waits with the window", isOn())
        vm.repaintRuns = { asked += it; null }
        vm.runFromWindow(); settle()
        assertEquals("the same object, twice asked", List(2) { mapOf("object" to mapOf("seed" to "7")) }, asked)
        assertFalse("no other Run", vm.busy)
    }

    /** ⚠ Klein 4B is a long download: hidden meanwhile, its window comes back with the same wish. */
    @Test
    fun hidingTheDownloadKeepsTheRepainting() {
        val plain = value("solid_6.glb")
        made(plain, plain)
        vm.repaintRuns = { asked += it; vm.missingModel = MissingModel.Engine; null }
        switch(true)
        vm.installing = MissingModel.Engine.installId
        vm.dismissMissingModel()
        vm.installing = null
        vm.missingModel = MissingModel.Engine
        vm.repaintRuns = { asked += it; null }
        vm.runFromWindow(); settle()
        assertEquals(2, asked.size)
    }

    /** ⭐ Not now: the window's wish ends with it. */
    @Test
    fun notNowForgetsTheRepainting() {
        val plain = value("solid_5.glb")
        made(plain, plain)
        vm.repaintRuns = { asked += it; vm.missingModel = MissingModel.Engine; null }
        switch(true)
        vm.dismissMissingModel()
        vm.missingModel = MissingModel.Engine
        vm.runFromWindow(); settle()
        assertEquals("only the first", 1, asked.size)
    }

    @Test
    fun aChangedFlowWaitsForTheNextRun() {
        val plain = value("solid_3.glb")
        made(plain, plain)
        vm.updateCanvas(vm.canvas.setParam("object", ObjectNode.SEED, "8")); settle()
        switch(true)
        assertTrue("another seed typed: it would make another object", asked.isEmpty()); assertTrue(isOn())
        switch(false)
        vm.updateCanvas(vm.canvas.setParam("object", ObjectNode.SEED, "0")); settle()
        switch(true)
        assertEquals("random: its own seed is pinned", 1, asked.size)
        val g = vm.canvas.workflow.graph
        assertTrue("another seed is no other flow", ObjectLooks.sameObject(g, g.withParams("object", mapOf(ObjectNode.SEED to "9")), "object", "output", NODE_TYPES))
        val image = g.nodes.first { it.type == "core.image" }.id
        vm.updateCanvas(vm.canvas.setParam(image, "uri", "another.png")); settle()
        switch(true)
        assertEquals("it would make another object", 1, asked.size); assertTrue("on, for the next Run", isOn())
    }
}
