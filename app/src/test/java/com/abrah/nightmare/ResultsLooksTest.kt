package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.defaultWorkflow
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** ⭐ One item in Results per picture, the last look wins (the user, 2026-12-22). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResultsLooksTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir by lazy { tmp.newFolder() }
    private val store by lazy { ResultsStore(dir) }
    private val out = defaultWorkflow().graph.nodes.first { it.type == MediaOutputNode.name }.id

    private fun pic(size: Int, colour: Int = 0xFF3366AA.toInt()) =
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }

    private fun flow(vararg p: Pair<String, String>) = defaultWorkflow().let { it.copy(graph = it.graph.withParams(out, p.toMap())) }

    private fun keep(s: ResultsStore = store, auto: Boolean = true) =
        s.keep(pic(8), "base", flow(), NODE_TYPES, "7", "m", "a cat", auto = auto)

    private fun look(s: ResultsStore, id: String, size: Int = 32) = s.replaceLook(
        id, pic(size), "look$size", flow(MediaOutputNode.UPSCALE to "true"), NODE_TYPES,
    )

    private fun size(s: ResultsStore, key: String) = s.full(key)?.width

    /** ⭐ Audit A11-5: a listing does not wait for a keep's PNG encode (the keep lock): the screen froze for one. */
    @Test
    fun aListingDoesNotWaitForAKeepInFlight() {
        keep()
        val lock = ResultsStore::class.java.getDeclaredField("KEEP_LOCK").apply { isAccessible = true }.get(null)
        val held = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val holder = Thread { synchronized(lock) { held.countDown(); release.await() } }.apply { start() }
        held.await()
        try {
            val listing = java.util.concurrent.Executors.newSingleThreadExecutor()
            val all = listing.submit<Int> { store.all().size }
            assertEquals(1, all.get(5, java.util.concurrent.TimeUnit.SECONDS))
            listing.shutdown()
        } finally {
            release.countDown(); holder.join()
        }
    }

    @Test
    fun theLastLookIsTheItem() {
        val r = keep()
        look(store, r.id, 32); look(store, r.id, 16)
        val all = store.all()
        assertEquals("one item per picture", 1, all.size)
        assertEquals("look16", all[0].imageId)
        assertEquals(16, all[0].width); assertEquals(16, size(store, r.id))
        assertEquals("nothing beside it", setOf("${r.id}.png", "${r.id}.json"), dir.list()!!.toSet())
        assertEquals("true", store.flow(r.id)!!.workflow.graph.byId[out]!!.params[MediaOutputNode.UPSCALE])
        assertEquals("the seed and the time are the picture's", "7" to r.savedAt, all[0].seed to all[0].savedAt)
        store.delete(r.id)
        assertEquals(emptyList<String>(), dir.list()!!.toList())
    }

    /** ⭐ 1.6.461 to 1.6.466 kept a second picture beside an item, and one more while its Undo was offered. */
    @Test
    fun anItemWithAnOriginalBesideItKeepsItsLookAndLosesTheExtraFiles() {
        val r = keep(); look(store, r.id, 32)
        File(dir, "${r.id}.json").let { f -> f.writeText(org.json.JSONObject(f.readText())
            .put("original", org.json.JSONObject().put("imageId", "base").put("width", 8).put("height", 8)).put("undo", org.json.JSONObject()).toString()) }
        val whole = File(dir, "${r.id}.png").readBytes()
        for (k in listOf("orig", "undo")) File(dir, "${r.id}.$k.png").writeBytes(byteArrayOf(1, 2, 3))
        val other = File(dir, "${r.id}.log.txt").apply { writeText("log") }
        val now = ResultsStore(dir).all().single()
        assertEquals("look32", now.imageId); assertEquals(32, now.width)
        assertTrue(whole.contentEquals(File(dir, "${r.id}.png").readBytes()))
        assertEquals(setOf("${r.id}.png", "${r.id}.json", other.name), dir.list()!!.toSet())
        assertEquals("look16", look(store, r.id, 16)!!.imageId)
        assertFalse(org.json.JSONObject(File(dir, "${r.id}.json").readText()).has("original"))
    }

    /** ⭐⭐ Killed at every step of the change: the old look or the new one, picture and settings of the same one. */
    @Test
    fun anAppKilledInTheMiddleHasTheOldLookOrTheNewNeverHalf() {
        val steps = listOf("look", "written", "committed", "picture")
        for (at in steps) {
            val d = tmp.newFolder()
            val r = keep(ResultsStore(d))
            assertNotNull(look(ResultsStore(d), r.id, 16))
            val dying = ResultsStore(d).apply { step = { if (it == at) throw Error("killed at $it") } }
            assertTrue(at, runCatching { look(dying, r.id, 32) }.exceptionOrNull()?.message == "killed at $at")
            val s = ResultsStore(d)
            val now = s.all().single()
            val want = if (at in listOf("committed", "picture")) 32 else 16
            assertEquals(at, "look$want", now.imageId)
            assertEquals(at, want, now.width)
            assertEquals("$at: the pixels are the same look's", want, size(s, r.id))
            assertTrue(at, d.list()!!.none { it.endsWith(".next") })
        }
    }

    @Test
    fun aStarredOrHandKeptOrOlderItemIsNeverRewritten() {
        val starred = keep(); store.setFavourite(starred.id, true)
        assertNull(look(store, starred.id))
        store.setFavourite(starred.id, false)
        assertNull("the star was a decision", look(store, starred.id))
        val hand = keep(auto = false)
        assertNull(look(store, hand.id))
        val old = keep()
        File(dir, "${old.id}.json").let { f -> f.writeText(org.json.JSONObject(f.readText()).apply { remove("looks")}.toString()) }
        assertNull(look(store, old.id))
        assertEquals(3, store.all().size)
        assertTrue(store.all().all { it.imageId == "base" })
    }

    // ---- when it is written ([LookKeeper]) --------------------------------------------------------

    private val scope = CoroutineScope(Dispatchers.Default + Job())
    @org.junit.After fun stop() = scope.cancel()

    private fun pending(id: String, original: String = "base") = LookKeeper.Pending(
        id, pic(32), original, flow(), NODE_TYPES,
        keepNew = { store.keep(pic(32), id, flow(), NODE_TYPES, "7", "m", "p", auto = true) },
    )

    @Test
    fun leavingWritesTheLastLookAtOnce() = runBlocking {
        val keeper = LookKeeper(scope, store, waitMs = 60_000)
        val r = keep(); keeper.bind("o", r.id, "base")
        keeper.later("o", pending("a")); keeper.later("o", pending("b"))
        assertEquals("base", store.all().single().imageId)
        keeper.flush().join()
        assertEquals("b", store.all().single().imageId)
    }

    @Test
    fun aStarFreezesTheItemAndTheNextLookStartsItsOwn() = runBlocking {
        val keeper = LookKeeper(scope, store, waitMs = 60_000)
        val r = keep(); keeper.bind("o", r.id, "base")
        keeper.later("o", pending("a")); keeper.flush().join()
        store.setFavourite(r.id, true)
        keeper.later("o", pending("b")); keeper.flush().join()
        keeper.later("o", pending("c")); keeper.flush().join()
        assertEquals("the starred one stays, the new item takes the later looks", setOf("a", "c"), store.all().map { it.imageId }.toSet())
        assertEquals("a", store.all().single { it.favourite }.imageId)
    }

    /** ⭐ Back on the look kept by hand: Results has it, so nothing is written, and autosave's own item stays as it was. */
    @Test
    fun aLookKeptByHandIsNeverWrittenASecondTime() = runBlocking {
        val keeper = LookKeeper(scope, store, waitMs = 60_000)
        val r = keep(); keeper.bind("o", r.id, "base")
        keeper.later("o", pending("a")); keeper.flush { assertTrue(store.setAuto(r.id, false)) }.join()
        keeper.later("o", pending("a")); keeper.flush().join()
        assertEquals("no item of its own yet", listOf("a"), store.all().map { it.imageId })
        keeper.later("o", pending("b")); keeper.flush().join()
        keeper.later("o", pending("a")); keeper.flush().join()
        assertEquals(mapOf("a" to true, "b" to false), store.all().associate { it.imageId to it.byHand })
        assertEquals(2, store.all().size)
    }

    /** ⚠ A tap on the save icon is for the look written before it, whatever is tried right after. */
    @Test
    fun whatFollowsAFlushRunsBeforeTheNextLookIsWritten() = runBlocking {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val keeper = LookKeeper(scope, store, waitMs = 60_000, settled = { gate.await() })
        val r = keep(); keeper.bind("o", r.id, "base")
        keeper.later("o", pending("a"))
        val tap = keeper.flush { store.setAuto(r.id, false) }
        while (!keeper.pending) Thread.sleep(1)
        keeper.later("o", pending("b"))
        gate.complete(Unit); tap.join(); keeper.flush().join()
        assertEquals(mapOf("a" to true, "b" to false), store.all().associate { it.imageId to it.byHand })
    }

    @Test
    fun givenBackToAutosaveItTakesTheNextLookAgain() {
        val r = keep(auto = false)
        assertNull(look(store, r.id))
        assertTrue(store.setAuto(r.id, true))
        assertNotNull(look(store, r.id))
        store.setFavourite(r.id, true)
        assertTrue(ResultsStore(dir).setAuto(r.id, true))
        assertFalse("the star goes with it", store.read(r.id)!!.byHand)
        assertFalse("nothing there", store.setAuto("gone", true))
    }

    @Test
    fun eachOutputHasItsOwnItemAndANewPictureIsANewOne() = runBlocking {
        val keeper = LookKeeper(scope, store, waitMs = 60_000)
        val r = keep(); keeper.bind("o", r.id, "base")
        keeper.later("o", pending("a")); keeper.later("p", pending("b")); keeper.flush().join()
        assertEquals(setOf("a", "b"), store.all().map { it.imageId }.toSet())
        keeper.later("o", pending("n", original = "next")); keeper.flush().join()
        assertEquals(setOf("a", "b", "n"), store.all().map { it.imageId }.toSet())
    }

    /** ⭐ Binned while its look is being saved (A11-6): the picture does not come back as a new item, whichever write was under way. */
    @Test
    fun aPictureBinnedWhileItsLookIsSavedDoesNotComeBack() = runBlocking {
        // Its item is there: the bin deletes it while the look waits its turn.
        val r = keep()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slow = LookKeeper(scope, store, waitMs = 60_000, settled = { gate.await() })
        slow.bind("o", r.id, "base"); slow.later("o", pending("a"))
        val job = slow.flush()
        assertEquals(r.id, slow.forget("o", "base")); store.delete(r.id)
        gate.complete(Unit); job.join()
        assertEquals(emptyList<String>(), store.all().map { it.imageId })
        // It had none: the bin comes while the new one is being written.
        lateinit var mid: LookKeeper
        mid = LookKeeper(scope, store, waitMs = 60_000)
        mid.later("o", LookKeeper.Pending("b", pic(32), "base", flow(), NODE_TYPES, keepNew = {
            store.keep(pic(32), "b", flow(), NODE_TYPES, "7", "m", "p", auto = true).also { mid.forget("o", "base") }
        }))
        mid.flush().join()
        assertEquals(emptyList<String>(), store.all().map { it.imageId })
        // ⚠ The control: the same picture made again is kept again.
        mid.later("o", pending("c")); mid.flush().join()
        assertEquals(listOf("c"), store.all().map { it.imageId })
    }

    /** ⭐ Each picture of a node has its own item: a new one does not take the old one's, nor the old one's look the new one's item. */
    @Test
    fun aBindingBelongsToOnePicture() {
        val keeper = LookKeeper(scope, store, waitMs = 60_000)
        keeper.bind("o", "r1", "a"); keeper.bind("o", "r2", "b")
        assertEquals("r1" to "r2", keeper.itemOf("o", "a") to keeper.itemOf("o", "b"))
        assertNull(keeper.forget("o", "batch"))
        assertEquals("r2", keeper.forget("o", "b"))
        assertEquals("r1", keeper.itemOf("o", "a"))
    }

    /** ⭐ Review round four: a renamed Output is the same Output, and each of its pictures keeps its item. */
    @Test
    fun aBindingFollowsItsNodesNewName() {
        val keeper = LookKeeper(scope, store, waitMs = 60_000)
        keeper.bind("o", "r1", "a"); keeper.bind("o", "r2", "b"); keeper.bind("other", "r3", "a")
        keeper.renamed("o", "final")
        assertEquals("r1" to "r2", keeper.itemOf("final", "a") to keeper.itemOf("final", "b"))
        assertNull(keeper.itemOf("o", "a"))
        assertEquals("another node's is untouched", "r3", keeper.itemOf("other", "a"))
        assertEquals("the bin finds it under the new name", "r2", keeper.forget("final", "b"))
    }

    // ---- the whole way, on the app's own view model -----------------------------------------------

    private val keepLock: Any get() = ResultsStore::class.java.getDeclaredField("KEEP_LOCK").apply { isAccessible = true }.get(null)!!

    /** ⚠ A poll reads between writes, never during one: Windows does not replace a file that is open, so the poll itself made the
     *  look's write fail (one run of the full suite, 2026-12-23; 15 of 30 with a reader beside it). Android does. */
    private fun stored(s: ResultsStore, id: String) = synchronized(keepLock) { s.read(id) }

    private fun until(what: String, ok: () -> Boolean) {
        repeat(400) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); if (ok()) return; Thread.sleep(10) }
        throw AssertionError("never: $what")
    }

    /** ⚠ A result's files go on IO (audit V2-10): "it stays" asked at once would pass for one about to be deleted. */
    private fun filesSettle() = repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)); Thread.sleep(10) }

    /** What the stored picture took: its sampler, its Output's pass-through and the whole flow. */
    private val ranFor = mapOf("generate" to 23_900L, out to 12L, "@@total" to 25_100L)
    /** …where its sampler ran, and the fixed prompt it put first. */
    private val ranAt = mapOf("generate" to "NPU INT8")
    private val fixedAt = mapOf("generate" to "90s film photo")

    /** One of those three with the sampler called "hero". */
    private fun <V> Map<String, V>.heroes() = mapKeys { (k, _) -> if (k == "generate") "hero" else k }

    private fun onTheCanvas(autosave: Boolean, body: (HarnessViewModel, ResultsStore, String) -> Unit) {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val s = ResultsStore(File(app.filesDir, "results"))
        val vm = HarnessViewModel(app)
        try {
            val dull = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).also { b ->
                for (x in 0 until 32) for (y in 0 until 32) b.setPixel(x, y, android.graphics.Color.rgb(90 + x, 80 + y, 100))
            }
            val r = s.keep(dull, "base", flow(MediaOutputNode.AUTOSAVE to "$autosave"), NODE_TYPES, "7", "m", "p", auto = true, times = ranFor,
                ranOn = ranAt, fixedPrompts = fixedAt)
            vm.refreshResults()
            until("read") { vm.kept.isNotEmpty() }
            vm.openResultFlow(r.id)
            until("shown") { vm.canvas.previews[out] != null }
            body(vm, s, r.id)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    /** ⚠ The Output shows [id], a picture no autosave made: a batch's last one, or a Run's with Autosave off. */
    private fun shows(vm: HarnessViewModel, id: String) {
        shadowOf(Looper.getMainLooper()).idle()
        // ⚠ Set as a Run sets it: [HarnessViewModel.updateCanvas] keeps the previews it has.
        vm.openDesk.canvas = vm.canvas.copy(previews = vm.canvas.previews + (out to (id to 1f)))
        assertEquals(id, vm.canvas.previews[out]!!.first)
    }

    /**
     * ⚠⚠ 1.6.461 to 1.6.469: the bin deleted the last AUTOSAVED picture of that Output from Results, whatever it showed by then
     * (the audit, 2026-12-22, A11-1). It takes only the item of the picture it shows.
     */
    @Test
    fun theBinLeavesAnOlderPictureInResultsAfterABatch() = onTheCanvas(autosave = true) { vm, s, id ->
        shows(vm, "batch_last")
        vm.clearOutput(out); filesSettle()
        assertNull(vm.canvas.previews[out])
        assertNotNull("the older autosaved picture stays", s.read(id))
    }

    @Test
    fun theBinLeavesAnOlderPictureInResultsAfterARunWithAutosaveOff() = onTheCanvas(autosave = true) { vm, s, id ->
        vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTOSAVE, "false"))
        shows(vm, "not_kept")
        vm.clearOutput(out); filesSettle()
        assertNotNull(s.read(id))
    }

    @Test
    fun theBinLeavesAnotherFlowsPictureInResults() = onTheCanvas(autosave = true) { vm, s, id ->
        vm.openWorkflow(flow(MediaOutputNode.AUTOSAVE to "true"))
        shows(vm, "other_flow")
        vm.clearOutput(out); filesSettle()
        assertNotNull(s.read(id))
    }

    /**
     * ⚠⚠ The list on screen is older than the files while a reading fails: it still says "autosave's, not starred" of a picture starred
     * a moment ago, and the node's bin deleted it. The file has the last word.
     */
    @Test
    fun theBinLeavesAPictureStarredWhileTheListCouldNotBeRead() = onTheCanvas(autosave = true) { vm, s, id ->
        vm.fromResults.clear()
        try {
            com.abrah.nightmare.canvas.KeptDetails.open = { throw java.io.FileNotFoundException("Too many open files") }
            vm.toggleResultFavourite(vm.kept.single())
            filesSettle()
            assertFalse("the list does not know of the star", vm.kept.single().favourite)
            // ⚠ The bin itself reads the file: with the details open again, and the list still the old one.
            com.abrah.nightmare.canvas.KeptDetails.open = { it.readText() }
            vm.clearOutput(out)
            assertNull("the node is cleared", vm.canvas.previews[out])
            until("back in the list") { vm.kept.singleOrNull()?.favourite == true }
            assertNotNull(s.read(id))
        } finally {
            com.abrah.nightmare.canvas.KeptDetails.open = { it.readText() }
        }
    }

    /** ⚠ …and details that will not open at all are no leave to delete: the picture stays, and stays in the list. */
    @Test
    fun theBinLeavesAPictureWhoseDetailsWillNotOpen() = onTheCanvas(autosave = true) { vm, s, id ->
        vm.fromResults.clear()
        try {
            com.abrah.nightmare.canvas.KeptDetails.open = { throw java.io.FileNotFoundException("Too many open files") }
            vm.clearOutput(out); filesSettle()
            assertEquals(listOf(id), vm.kept.map { it.id })
        } finally {
            com.abrah.nightmare.canvas.KeptDetails.open = { it.readText() }
        }
        assertNotNull(s.read(id))
    }

    @Test
    fun theStoreDeletesOnlyWhatAutosaveMade() {
        val starred = keep(); store.setFavourite(starred.id, true)
        val hand = keep(auto = false)
        val own = keep()
        assertFalse(store.deleteAutosaved(starred.id)); assertFalse(store.deleteAutosaved(hand.id)); assertFalse(store.deleteAutosaved("gone"))
        assertTrue(store.deleteAutosaved(own.id))
        assertEquals(setOf(starred.id, hand.id), store.all().map { it.id }.toSet())
    }

    /** ⭐ The normal case, unchanged: the picture shown goes with its item, a look tried a moment ago too, and neither comes back. */
    @Test
    fun theBinTakesThePictureItShowsAndALookNotWrittenYet() = onTheCanvas(autosave = true) { vm, s, id ->
        // ⚠ As if a Run had made it: one opened from Results stays there ([HarnessViewModel.fromResults]).
        vm.fromResults.clear()
        vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTO_COLOR, "true"))
        until("a look") { vm.postLooks.of(out)!!.items.size == 2 }
        assertTrue("shown, not the kept one", vm.canvas.previews[out]!!.first != "base")
        vm.clearOutput(out)
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300)); Thread.sleep(10) }
        assertNull(s.read(id))
        assertEquals(emptyList<String>(), s.all().map { it.imageId })
    }

    /** One look on the stored picture, written, then back to the original, written. */
    private fun aLookKeepsTheItemsTimes(vm: HarnessViewModel, s: ResultsStore, id: String) {
        vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTO_COLOR, "true"))
        until("a look") { vm.postLooks.of(out)!!.items.size == 2 }
        until("written") { stored(s, id)!!.imageId != "base" }
        assertEquals("the picture's own times, not the session's", ranFor, stored(s, id)!!.times)
        vm.postLooks.back(out)
        until("back") { stored(s, id)!!.imageId == "base" }
        assertEquals(ranFor, stored(s, id)!!.times)
    }

    /**
     * ⚠⚠ A look wrote the times of the session's last Run over the item's (found before 1.6.485): none after a restart, so a picture
     * opened from Results lost its Time rows for good.
     */
    @Test
    fun aLookOnAPictureOpenedAfterARestartKeepsItsTimes() = onTheCanvas(autosave = true, body = ::aLookKeepsTheItemsTimes)

    /** ⚠ The same with another flow's Run in this session, whose nodes have the same names. */
    @Test
    fun aLookOnAnOlderPictureDoesNotTakeAnotherRunsTimes() = onTheCanvas(autosave = true) { vm, s, id ->
        vm.noteNodeRun(NodeRun("generate", vm.canvas.workflow.graph.byId["generate"]!!.type, Outcome.RAN, 777, "seed 1"))
        vm.noteNodeRun(NodeRun(out, MediaOutputNode.name, Outcome.RAN, 5, ""))
        aLookKeepsTheItemsTimes(vm, s, id)
    }

    private fun infoTimes(vm: HarnessViewModel) = vm.detailsOfNode(out).filter { it.first.startsWith("Time") }

    /** ⭐ Info on the canvas and the info in a picture saved from it say what THAT picture took, a look on it too. */
    @Test
    fun infoOnTheCanvasOfAnOpenedPictureIsItsOwn() = onTheCanvas(autosave = true) { vm, s, _ ->
        val own = infoTimes(vm)
        assertTrue("the picture's own total: $own", own.any { it.second == com.abrah.nightmare.canvas.formatMs(25_100) })
        vm.noteNodeRun(NodeRun("generate", vm.canvas.workflow.graph.byId["generate"]!!.type, Outcome.RAN, 777, "seed 1"))
        assertEquals("another Run's times are not this picture's", own, infoTimes(vm))
        fun saved(id: String) = vm.canvasPngInfo(id, always = true)!!.toString()
        assertTrue(saved("base"), com.abrah.nightmare.canvas.formatMs(25_100) in saved("base"))
        colourOn(vm)
        until("a look") { vm.postLooks.of(out)!!.items.size == 2 }
        assertEquals("a colour look took no longer", own, infoTimes(vm))
        // ⭐ …and one a Run makes here has that Run's.
        shows(vm, "another")
        assertFalse(infoTimes(vm).any { it.second == com.abrah.nightmare.canvas.formatMs(25_100) })
    }

    private fun sampler(outcome: Outcome, detail: String, vm: HarnessViewModel) =
        NodeRun("generate", vm.canvas.workflow.graph.byId["generate"]!!.type, outcome, 0, detail)

    /** The seed of the picture on the Output: in its Info, and in a file saved from there. */
    private fun seeds(vm: HarnessViewModel): Pair<String?, String> {
        val json = org.json.JSONObject(vm.canvasPngInfo(vm.canvas.previews[out]!!.first, always = true)!!.json)
        return vm.detailsOfNode(out).toMap()["Seed"] to json.get("seed").toString()
    }

    /**
     * ⚠⚠ A random seed is only in its Run's own line, and a picture opened from Results has no Run here: its Info said "Seed: 0",
     * and a file saved or shared from its node could not make it again. Its item knows the seed.
     */
    @Test
    fun theSeedOfAnOpenedPictureIsItsItems() = onTheCanvas(autosave = true) { vm, _, _ ->
        assertEquals("the control: the flow does not hold it", "0", vm.canvas.workflow.graph.byId["generate"]!!.params["seed"])
        assertEquals("7" to "7", seeds(vm))
        // ⚠ A Run that rolled a seed and then failed leaves the picture where it is.
        vm.noteNodeRun(sampler(Outcome.FAILED, "seed 555  out of memory", vm))
        assertEquals("that Run's seed made nothing", "7" to "7", seeds(vm))
        colourOn(vm)
        until("a look") { vm.postLooks.of(out)!!.items.size == 2 }
        assertEquals("a look on it is the same picture", "7" to "7", seeds(vm))
    }

    /** ⚠ …and what is kept of it by hand says so too, not the failed Run's seed. */
    @Test
    fun aLookOnAnOpenedPictureIsKeptWithItsSeed() = onTheCanvas(autosave = false) { vm, s, id ->
        vm.noteNodeRun(sampler(Outcome.FAILED, "seed 555  out of memory", vm))
        colourOn(vm)
        until("a look") { vm.postLooks.of(out)!!.items.size == 2 }
        vm.toggleKeepResult(vm.canvas.previews[out]!!.first)
        until("kept") { synchronized(keepLock) { s.all() }.size == 2 }
        assertEquals("7", s.all().single { it.id != id }.seed)
    }

    /** ⭐ The picture a Run shows there next has that Run's seed, also one served from the cache, whose sampler did not run again. */
    @Test
    fun aPictureFromTheCacheHasItsOwnSeedNotTheOpenedOnes() = onTheCanvas(autosave = true) { vm, _, _ ->
        val next = Value.Image(images(vm).put(pic(8)), 8, 8)
        vm.noteNodeRun(sampler(Outcome.CACHED, "seed 4242", vm))
        vm.noteNodeRun(NodeRun(out, MediaOutputNode.name, Outcome.CACHED, 0, ""))
        vm.landBatchRun(GraphRun(emptyList(), mapOf(out to next), 40))
        vm.keepLanded(mapOf(out to next), vm.canvas.workflow)
        assertEquals("4242" to "4242", seeds(vm))
    }

    /** ⭐ A reopened enlarged picture is never enlarged a second time, so its total never has two upscales to count. */
    @Test
    fun aReopenedEnlargedPictureIsNotEnlargedAgain() {
        fun p(scale: String, colour: String = "false") = mapOf(MediaOutputNode.UPSCALE to "true", MediaOutputNode.UPSCALER to "a",
            MediaOutputNode.SCALE to scale, MediaOutputNode.AUTO_COLOR to colour)
        val base = Look("up", 64, 64, p("2"), PostSteps.signature(p("2")) { it })
        for (want in listOf(p("4"), p("4", "true"), p("2") + (MediaOutputNode.UPSCALER to "b")))
            assertEquals(null, PostSteps.upscaleKey(PostSteps.pending(base, want) { it }) { it })
        val plain = Look("base", 32, 32, PostSteps.off(p("2")), "")
        assertTrue("the control", PostSteps.upscaleKey(PostSteps.pending(plain, p("4")) { it }) { it } != null)
    }

    /** ⭐ An upscale counts once from the original's times, after a restart too, and going back gives them back. */
    @Test
    fun anUpscaledLookCountsFromTheStoredRun() {
        val r = store.keep(pic(8), "base", flow(), NODE_TYPES, "7", "m", "p", auto = true, times = ranFor)
        fun look(id: String, ms: Long?) = ResultsStore(dir).replaceLook(r.id, pic(16), id, flow(), NODE_TYPES, "base") {
            lookTimes(it, out, ms?.let { t -> Look(id, 16, 16, emptyMap(), "", upscaleMs = t, upscaled = true) })
        }!!.times
        assertEquals(ranFor + mapOf(out to 8_200L, "@@total" to 25_100L - 12 + 8_200), look("up", 8_200))
        assertEquals(ranFor + mapOf(out to 9_000L, "@@total" to 25_100L - 12 + 9_000), look("up2", 9_000))
        assertEquals(ranFor, look("base", null))
    }

    /**
     * ⭐ Review round four: the item was found by the Output's name, so after a rename the next look made a SECOND item
     * in Results and left the first with the look before it.
     */
    @Test
    fun aLookOnARenamedOutputRewritesTheSameItem() = onTheCanvas(autosave = true) { vm, s, id ->
        vm.editCanvas { it.renameNode(out, "final") }
        assertNotNull("the picture follows the name", vm.canvas.previews["final"])
        vm.updateCanvas(vm.canvas.setParam("final", MediaOutputNode.AUTO_COLOR, "true"))
        until("a look") { vm.postLooks.of("final")!!.items.size == 2 }
        until("written") { stored(s, id)!!.imageId != "base" }
        assertEquals(vm.canvas.previews["final"]!!.first, s.read(id)!!.imageId)
        assertEquals("one item per picture, under the node's new name too", 1, s.all().size)
    }

    // ---- a node renamed since the picture was made ------------------------------------------------

    /** What a picture took, where it ran and its fixed prompt: the rows of Info that are kept by the node's name. */
    private fun rows(info: List<Pair<String, String>>) =
        info.filter { (k, _) -> k.startsWith("Time") || k.startsWith("Ran on") || k == "Fixed prompt" }

    private fun List<Pair<String, String>>.ofHero() = map { (k, v) -> k.replace("generate", "hero") to v }

    /**
     * ⚠⚠ A sampler renamed, then a look: the item took the flow with the new name and kept its times under the old one, so its
     * Info in Results said the sampler was "cached", and no longer where it ran.
     */
    @Test
    fun aLookAfterARenameTakesTheItemsTimesAlong() = onTheCanvas(autosave = true) { vm, s, id ->
        val own = rows(vm.detailsOf(stored(s, id)!!))
        assertEquals("the control: a time, the total, the route and the fixed prompt", 4, own.size)
        vm.editCanvas { it.renameNode("generate", "hero") }
        colourOn(vm)
        until("written") { stored(s, id)!!.imageId != "base" }
        assertEquals(ranFor.heroes(), stored(s, id)!!.times)
        assertEquals("Info in Results", own.ofHero(), rows(vm.detailsOf(stored(s, id)!!)))
        // ⭐ …and what the next look is counted from has the new name too.
        vm.postLooks.back(out)
        until("back") { stored(s, id)!!.imageId == "base" }
        assertEquals(ranFor.heroes(), stored(s, id)!!.times)
    }

    /** ⚠ A starred picture is never rewritten: its look is an item of its own, which takes the times and the route from it. */
    @Test
    fun aLookOnAStarredPictureAfterARenameHasItsTimesToo() = onTheCanvas(autosave = true) { vm, s, id ->
        s.setFavourite(id, true)
        vm.refreshResults()
        until("starred") { vm.kept.singleOrNull()?.favourite == true }
        vm.editCanvas { it.renameNode("generate", "hero") }
        colourOn(vm)
        until("an item of its own") { synchronized(keepLock) { s.all() }.size == 2 }
        val look = s.all().single { it.id != id }
        assertEquals(ranFor.heroes(), look.times)
        assertEquals(ranAt.heroes(), look.ranOn - PostDone.KEY)
        assertEquals(fixedAt.heroes(), look.fixedPrompts)
        assertEquals("the starred one is as it was", ranFor, s.read(id)!!.times)
    }

    /** ⭐ Info on the canvas, of a picture opened from Results: its times are kept by node name as well. */
    @Test
    fun infoOfAnOpenedPictureFollowsARename() = onTheCanvas(autosave = true) { vm, _, _ ->
        val own = rows(vm.detailsOfNode(out))
        assertEquals("the control", 4, own.size)
        vm.editCanvas { it.renameNode("generate", "hero") }
        assertEquals(own.ofHero(), rows(vm.detailsOfNode(out)))
        vm.editCanvas { it.renameNode(out, "final") }
        assertEquals("the Output renamed as well", own.ofHero(), rows(vm.detailsOfNode("final")))
    }

    /** ⚠ An Output renamed after a look on such a picture: the look was taken for the original, and the next one made a second item. */
    @Test
    fun aRenamedOutputKeepsTheLooksTriedOnIt() = onTheCanvas(autosave = true) { vm, s, id ->
        val own = rows(vm.detailsOfNode(out))
        colourOn(vm)
        until("the look is the item") { vm.kept.singleOrNull()?.imageId.let { it != "base" && it == vm.canvas.previews[out]!!.first } }
        vm.editCanvas { it.renameNode(out, "final") }
        assertEquals("back is still there", 2, vm.postLooks.of("final")!!.items.size)
        assertEquals("the times of the picture the look was made from", own, rows(vm.detailsOfNode("final")))
        val first = vm.canvas.previews["final"]!!.first
        vm.updateCanvas(vm.canvas.setParams("final", mapOf(MediaOutputNode.ADJUST to "true", MediaOutputNode.WARMTH to "0.5")))
        until("another look") { vm.postLooks.of("final")!!.items.size == 3 }
        until("written") { synchronized(keepLock) { s.all() }.none { it.imageId == first } }
        assertEquals("one item per picture", listOf(id), s.all().map { it.id })
    }

    /** ⭐ Both renamed, and an upscale: it takes the place of the Output's own step still, and a later rename changes nothing. */
    @Test
    fun anUpscaledLookAfterARenameCountsFromTheStoredRun() {
        val r = store.keep(pic(8), "base", flow(), NODE_TYPES, "7", "m", "p", auto = true, times = ranFor,
            ranOn = ranAt + (HexMossKnobs.mark("generate") to "true"), fixedPrompts = fixedAt)
        fun look(id: String, now: CanvasState, ms: Long?) =
            ResultsStore(dir).replaceLook(r.id, pic(16), id, now.workflow, NODE_TYPES, "base") {
                lookTimes(it, "final", ms?.let { t -> Look(id, 16, 16, emptyMap(), "", upscaleMs = t, upscaled = true) })
            }!!
        val hero = CanvasState(flow()).renameNode("generate", "hero").renameNode(out, "final")
        val up = look("up", hero, 8_200)
        assertEquals(mapOf("hero" to 23_900L, "final" to 8_200L, "@@total" to 25_100L - 12 + 8_200), up.times)
        assertEquals(mapOf("hero" to "NPU INT8", HexMossKnobs.mark("hero") to "true"), up.ranOn)
        assertEquals(fixedAt.heroes(), up.fixedPrompts)
        val lead = hero.renameNode("hero", "lead")
        assertEquals(mapOf("lead" to 23_900L, "final" to 9_000L, "@@total" to 25_100L - 12 + 9_000), look("up2", lead, 9_000).times)
        assertEquals(mapOf("lead" to 23_900L, "final" to 12L, "@@total" to 25_100L), look("base", lead, null).times)
    }

    @Test
    fun aSwitchOnTheCanvasChangesThePictureAndItsItem() = onTheCanvas(autosave = true) { vm, s, id ->
        val seed = vm.canvas.workflow.graph.byId["generate"]!!.params
        vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTO_COLOR, "true"))
        until("a look") { vm.postLooks.of(out)!!.items.size == 2 }
        until("written") { stored(s, id)!!.imageId != "base" }
        assertEquals(vm.canvas.previews[out]!!.first, s.read(id)!!.imageId)
        assertEquals(1, s.all().size)
        assertEquals("no sampler and no seed", seed, vm.canvas.workflow.graph.byId["generate"]!!.params)
        assertFalse(vm.busy)
        vm.postLooks.back(out)
        until("back") { stored(s, id)!!.imageId == "base" }
        assertEquals("false", vm.canvas.workflow.graph.byId[out]!!.params[MediaOutputNode.AUTO_COLOR])
    }

    @Test
    fun withAutosaveOffOnlyTheSaveIconKeepsAndItKeepsWhatIsShown() = onTheCanvas(autosave = false) { vm, s, id ->
        vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTO_COLOR, "true"))
        until("a look") { vm.postLooks.of(out)!!.items.size == 2 }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(5))
        assertEquals("base", s.all().single().imageId)
        val shown = vm.canvas.previews[out]!!.first
        vm.toggleKeepResult(shown)
        until("kept") { s.all().size == 2 }
        val kept = s.all().single { it.id != id }
        assertEquals(shown, kept.imageId)
        assertFalse(kept.auto)
        assertEquals("7", kept.seed)
    }

    private fun images(vm: HarnessViewModel): ImageStore =
        (HarnessViewModel::class.java.getDeclaredField("ops").apply { isAccessible = true }.get(vm) as HarnessOps).images

    /** ⚠ What a dozen mask strokes do: every framed preview is a picture in the store, which holds a fixed number. */
    private fun pushOut(vm: HarnessViewModel) {
        for (i in 0 until images(vm).limit) images(vm).put(pic(4, 0xFF000000.toInt() + i))
        assertFalse("the control: the store let go of it", "base" in images(vm))
    }

    private fun colourOn(vm: HarnessViewModel) = vm.updateCanvas(vm.canvas.setParam(out, MediaOutputNode.AUTO_COLOR, "true"))

    /** ⚠⚠ REG-1: a look on a picture opened from Results wrote the canvas as edited since into its item as "the flow that made it". */
    @Test
    fun aLookOnAReopenedPictureKeepsTheFlowThatMadeIt() = onTheCanvas(autosave = true) { vm, s, id ->
        val prompt = vm.canvas.workflow.graph.nodes.first { it.type == "core.prompt" }.id
        val made = s.flow(id)!!.workflow.graph.byId[prompt]!!.params["prompt"]
        vm.updateCanvas(vm.canvas.setParam(prompt, "prompt", "for the next run"))
        colourOn(vm)
        until("written") { stored(s, id)!!.imageId != "base" }
        val stored = s.flow(id)!!.workflow.graph
        assertEquals("the prompt that made it", made, stored.byId[prompt]!!.params["prompt"])
        assertEquals("the look's own setting", "true", stored.byId[out]!!.params[MediaOutputNode.AUTO_COLOR])
        assertEquals("the canvas keeps the edit", "for the next run", vm.canvas.workflow.graph.byId[prompt]!!.params["prompt"])
    }

    /** ⚠ REG-2: "the original picture is gone" for a picture still on the screen. */
    @Test
    fun aPictureOnTheScreenTakesALookAfterTheStoreLetGoOfIt() = onTheCanvas(autosave = false) { vm, s, id ->
        assertNotNull("drawn", vm.imageFor("base"))
        s.delete(id); vm.refreshResults()
        pushOut(vm)
        colourOn(vm)
        until("a look") { vm.postLooks.of(out)!!.items.size == 2 }
    }

    /** ⭐ ...and one nothing draws is read back from its item. */
    @Test
    fun aPictureGoneFromMemoryIsReadBackFromResults() = onTheCanvas(autosave = true) { vm, s, id ->
        pushOut(vm)
        colourOn(vm)
        until("a look") { vm.postLooks.of(out)!!.items.size == 2 }
        until("written") { stored(s, id)!!.imageId != "base" }
    }

    /** ⚠ REG-3: with the content filter on, a look was shown and kept unseen by it. Here it cannot look (no model): not shown. */
    @Test
    fun theContentFilterIsAskedAboutALook() = onTheCanvas(autosave = true) { vm, s, id ->
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        try {
            Prefs.setContentFilter(app, true)
            colourOn(vm)
            until("the switch goes back") { vm.canvas.workflow.graph.byId[out]!!.params[MediaOutputNode.AUTO_COLOR] != "true" }
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(5))
            assertEquals("base", vm.canvas.previews[out]!!.first)
            assertEquals("base", s.read(id)!!.imageId)
        } finally {
            Prefs.setContentFilter(app, false)
        }
    }

    /** ⚠ REG-5: the disk on a picture opened from Results deleted it there at once. */
    @Test
    fun theDiskNeverDeletesAPictureOpenedFromResults() = onTheCanvas(autosave = false) { vm, s, id ->
        settle()
        assertTrue("with Autosave off the tick is for whatever Results has", vm.isKept("base"))
        vm.toggleKeepResult("base"); settle()
        assertEquals("it stays, and there is no second one", listOf(id), s.all().map { it.id })
        // ⚠ The control: a Run's own kept picture is un-kept by the disk, as always.
        vm.fromResults.clear()
        vm.toggleKeepResult("base"); settle()
        assertEquals(emptyList<String>(), s.all().map { it.id })
    }

    private fun settle() = repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200)); Thread.sleep(10) }

    /** ⚠ [body] while the new look's file is being written: the write waits at its last step ([ResultsStore.replaceLook]). */
    private fun whileALookIsWritten(vm: HarnessViewModel, body: () -> Unit) {
        synchronized(keepLock) {
            colourOn(vm)
            until("being written") {
                Thread.getAllStackTraces().any { (t, at) -> t.state == Thread.State.BLOCKED && at.any { it.methodName == "replaceLook" } }
            }
            body()
        }
        repeat(20) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(200)); Thread.sleep(10) }
    }

    /** ⚠⚠ The bin pressed while a reopened picture's look was being written deleted that picture from Results (the review of 1.6.474). */
    @Test
    fun theBinLeavesAReopenedPictureWhileItsLookIsWritten() = onTheCanvas(autosave = true) { vm, s, id ->
        whileALookIsWritten(vm) { vm.clearOutput(out) }
        assertNull("the node is empty", vm.canvas.previews[out])
        assertEquals("it stays in Results", listOf(id), s.all().map { it.id })
    }

    /** ⚠ The control: a Run's own picture binned at that moment goes, and does not come back. */
    @Test
    fun theBinTakesARunsOwnPictureWhileItsLookIsWritten() = onTheCanvas(autosave = true) { vm, s, _ ->
        vm.fromResults.clear()
        whileALookIsWritten(vm) { vm.clearOutput(out) }
        assertEquals(emptyList<String>(), s.all().map { it.id })
    }

    /** ⚠ The disk icon at that moment: the reopened picture stays, and no second one is made. */
    @Test
    fun theDiskLeavesAReopenedPictureWhileItsLookIsWritten() = onTheCanvas(autosave = true) { vm, s, id ->
        whileALookIsWritten(vm) { vm.toggleKeepResult(vm.canvas.previews[out]!!.first) }
        assertEquals(listOf(id), s.all().map { it.id })
    }

    /** ⚠ REG-6: after a restart a locked-seed Run finds its old item, and the first look made a second one beside it. */
    @Test
    fun aLookOnAPictureResultsAlreadyHadRewritesThatItem() = onTheCanvas(autosave = true) { vm, s, id ->
        // ⚠ As a Run with a colour step leaves it: the sampler's picture is the original, the kept one is what is shown.
        images(vm).put(images(vm).get("base")!!, id = "sampled")
        val from = vm.canvas.workflow.graph.byId[out]!!.inputs["media"]!!.node
        vm.openDesk.canvas = vm.canvas.copy(rendered = vm.canvas.rendered + (from to "sampled"))
        assertEquals("the control", "sampled", vm.postLooks.of(out)!!.original.imageId)
        vm.bindKept(out, "base")
        colourOn(vm)
        until("written") { synchronized(keepLock) { s.all() }.any { it.imageId != "base" } }
        assertEquals("one item per picture", listOf(id), s.all().map { it.id })
    }

    // ---- the save icon with Autosave on (Abraham, 2026-12-31) ---------------------------------------

    private fun items(s: ResultsStore) = synchronized(keepLock) { s.all() }
    private fun shownOn(vm: HarnessViewModel) = vm.canvas.previews[out]!!.first

    /** The look after the colour one. */
    private fun warmer(vm: HarnessViewModel, by: String = "0.5") =
        vm.updateCanvas(vm.canvas.setParams(out, mapOf(MediaOutputNode.ADJUST to "true", MediaOutputNode.WARMTH to by)))

    /** The colour look, kept by hand. Returns its picture. */
    private fun aLookKept(vm: HarnessViewModel, s: ResultsStore, id: String): String {
        colourOn(vm)
        until("a look") { vm.postLooks.of(out)!!.items.size == 2 }
        until("written") { stored(s, id)!!.imageId == shownOn(vm) }
        val look = shownOn(vm)
        settle()
        assertFalse("autosave has it, nobody kept it: the save icon", vm.isKept(look))
        vm.toggleKeepResult(look)
        until("the tick") { vm.isKept(look) }
        return look
    }

    /** …and the look after it, in autosave's own item. */
    private fun anotherLook(vm: HarnessViewModel, s: ResultsStore, count: Int = 2): String {
        val before = shownOn(vm)
        warmer(vm)
        until("another look") { shownOn(vm) != before }
        until("written") { items(s).let { a -> a.size == count && a.any { it.imageId == shownOn(vm) } } }
        settle()
        return shownOn(vm)
    }

    /** ⭐⭐ "Results can keep more than one form of the same output even with autosave on": each its own picture, settings and times. */
    @Test
    fun aKeptLookStaysAndTheNextOneHasItsOwnItem() = onTheCanvas(autosave = true) { vm, s, id ->
        val first = aLookKept(vm, s, id)
        val second = anotherLook(vm, s)
        val all = items(s).associateBy { it.imageId!! }
        assertEquals(setOf(first, second), all.keys)
        assertTrue("kept by hand, not starred", all.getValue(first).let { it.byHand && !it.favourite })
        assertFalse(all.getValue(second).byHand)
        for ((look, r) in all) {
            val want = images(vm).get(look)!!
            val got = s.full(r.id)!!
            assertEquals("$look: its own pixels", listOf(0 to 0, 31 to 31, 7 to 20).map { (x, y) -> want.getPixel(x, y) }, listOf(0 to 0, 31 to 31, 7 to 20).map { (x, y) -> got.getPixel(x, y) })
            assertEquals(ranFor, r.times)
            assertEquals("7", r.seed)
        }
        fun adjusts(look: String) = s.flow(all.getValue(look).id)!!.workflow.graph.byId[out]!!.params[MediaOutputNode.ADJUST] == "true"
        assertEquals("the first without the second's settings", false to true, adjusts(first) to adjusts(second))
    }

    /** ⭐ The first output too, and the arrows never make a second item of one look. */
    @Test
    fun steppingBackAndForthNeverMakesASecondItemOfALook() = onTheCanvas(autosave = true) { vm, s, id ->
        settle()
        vm.toggleKeepResult("base")
        until("the tick") { vm.isKept("base") }
        assertEquals("the item it had", listOf(id), items(s).map { it.id })
        colourOn(vm)
        until("its own item") { items(s).size == 2 }
        settle()
        val look = shownOn(vm)
        vm.postLooks.back(out); settle()
        assertEquals("base", shownOn(vm))
        assertTrue("the tick, back on it", vm.isKept("base"))
        assertEquals("nothing rewritten", setOf("base", look), items(s).map { it.imageId }.toSet())
        vm.postLooks.forward(out); settle()
        vm.toggleKeepResult(look)
        until("both kept") { vm.isKept(look) }
        vm.postLooks.back(out); settle(); vm.postLooks.forward(out); settle()
        assertEquals(listOf("base", look).sorted(), items(s).map { it.imageId!! }.sorted())
        assertTrue(items(s).all { it.byHand })
    }

    /** ⭐ A second tap is as if it had never been kept: no picture is lost, and autosave goes on with it. */
    @Test
    fun aSecondTapGivesTheLookBackToAutosave() = onTheCanvas(autosave = true) { vm, s, id ->
        vm.fromResults.clear()
        val first = aLookKept(vm, s, id)
        vm.toggleKeepResult(first)
        until("the save icon") { !vm.isKept(first) }
        settle()
        assertEquals("autosave's again, and still there", listOf(first to false), items(s).map { it.imageId to it.byHand })
        warmer(vm)
        until("rewritten") { items(s).single().imageId.let { it != first && it == shownOn(vm) } }
    }

    /** ⭐ …also when autosave has gone on to another look: one item, with the look on screen. */
    @Test
    fun aSecondTapAfterAnotherLookLeavesTheLookOnScreen() = onTheCanvas(autosave = true) { vm, s, id ->
        // ⚠ As if a Run had made it here: one opened from Results stays kept, below.
        vm.fromResults.clear()
        val first = aLookKept(vm, s, id)
        anotherLook(vm, s)
        vm.postLooks.back(out); settle()
        assertEquals(first, shownOn(vm))
        vm.toggleKeepResult(first)
        until("one item") { items(s).size == 1 }
        settle()
        assertEquals(Triple(id, first, false), items(s).single().let { Triple(it.id, it.imageId, it.byHand) })
        vm.postLooks.forward(out)
        until("autosave follows") { items(s).single().imageId == shownOn(vm) && shownOn(vm) != first }
    }

    /** ⚠⚠ Starred earlier and opened from Results: the tick says where to delete it, and nothing about the item changes, star and all. */
    @Test
    fun theTickOnAStarredPictureOpenedFromResultsChangesNothing() = onTheCanvas(autosave = true) { vm, s, id ->
        s.setFavourite(id, true)
        vm.refreshResults()
        until("starred") { vm.kept.singleOrNull()?.favourite == true }
        assertTrue("the tick", vm.isKept("base"))
        val was = File(s.imageFile(id).path.removeSuffix(".png") + ".json").readText()
        org.robolectric.shadows.ShadowToast.reset()
        vm.toggleKeepResult("base")
        val says = ApplicationProvider.getApplicationContext<android.app.Application>().getString(R.string.kept_delete_in_results)
        until("said") { org.robolectric.shadows.ShadowToast.showedToast(says) }
        settle()
        assertTrue(vm.isKept("base"))
        colourOn(vm)
        until("the look has its own") { items(s).size == 2 }
        settle()
        assertEquals("not a letter of it", was, File(s.imageFile(id).path.removeSuffix(".png") + ".json").readText())
        assertEquals("its picture", 32 to images(vm).get("base")!!.getPixel(7, 20), s.full(id)!!.let { it.width to it.getPixel(7, 20) })
        assertEquals(shownOn(vm) to false, items(s).single { it.id != id }.let { it.imageId to it.byHand })
    }

    /** ⚠ Tapped while the look is being written, and the next look tried at once: both are there. */
    @Test
    fun aTapWhileALookIsWrittenKeepsThatLook() = onTheCanvas(autosave = true) { vm, s, _ ->
        var first = ""
        whileALookIsWritten(vm) {
            first = shownOn(vm)
            vm.toggleKeepResult(first)
            vm.toggleKeepResult(first)
            warmer(vm)
        }
        until("both") { items(s).size == 2 }
        settle()
        assertEquals("one tap: the second came before it was done", mapOf(first to true, shownOn(vm) to false), items(s).associate { it.imageId to it.byHand })
        assertTrue(first != shownOn(vm))
    }

    /** ⭐ The likeliest moment for the save icon: the enlargement of the picture is still being made. Then it lands: two items, both right. */
    @Test
    fun aTapWhileThePictureIsBeingEnlargedKeepsIt() = onTheCanvas(autosave = true) { vm, s, id ->
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val up = UpscaleSlot.REALISTIC.id
        val model = File(BackendProcess.modelsDir(app), up)
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750"))
        model.mkdirs(); File(model, "upscaler.bin").writeBytes(ByteArray(16) { 1 })
        UpscalerCatalog.refresh(app)
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val ends = kotlinx.coroutines.CompletableDeferred<Unit>()
        vm.enlargeOpens = { true }
        vm.enlargeRuns = { _, _ ->
            started.complete(Unit); ends.await()
            GraphRun(emptyList(), mapOf("upscale" to Value.Image(images(vm).put(pic(64, 0xFF884422.toInt())), 64, 64)), 40)
        }
        try {
            settle()
            vm.updateCanvas(vm.canvas.setParams(out, mapOf(MediaOutputNode.UPSCALE to "true", MediaOutputNode.UPSCALER to up, MediaOutputNode.SCALE to "2x")))
            until("enlarging") { started.isCompleted }
            assertEquals("the picture before it is on screen", "base", shownOn(vm))
            assertTrue(vm.busy)
            vm.toggleKeepResult("base")
            until("the tick, without waiting for the enlargement") { vm.isKept("base") }
            assertFalse(ends.isCompleted)
            ends.complete(Unit)
            until("it landed") { shownOn(vm) != "base" }
            until("both") { items(s).size == 2 }
            settle()
            val all = items(s).associateBy { it.imageId!! }
            assertEquals(setOf("base", shownOn(vm)), all.keys)
            val before = all.getValue("base"); val large = all.getValue(shownOn(vm))
            assertEquals("the item it had, kept", id to true, before.id to before.byHand)
            assertFalse("autosave's", large.byHand)
            assertEquals(32 to 64, s.full(before.id)!!.width to s.full(large.id)!!.width)
            assertEquals("its own pixels", 0xFF884422.toInt(), s.full(large.id)!!.getPixel(40, 40))
            assertEquals("the first took what it took", ranFor, before.times)
            fun enlarges(r: com.abrah.nightmare.canvas.Result) = s.flow(r.id)!!.workflow.graph.byId[out]!!.params[MediaOutputNode.UPSCALE] == "true"
            assertEquals(false to true, enlarges(before) to enlarges(large))
        } finally {
            ends.complete(Unit)
            DeviceProbe.measuredForTest(null)
            model.deleteRecursively()
            UpscalerCatalog.refresh(app)
        }
    }

    /** ⭐ A batch's last picture: the save icon is its own item's, and its neighbours stay as they are. */
    @Test
    fun theSaveIconOnABatchsPictureKeepsItsItem() = onTheCanvas(autosave = true) { vm, s, id ->
        val last = images(vm).put(pic(8, 0xFF112233.toInt()))
        val r = s.keep(pic(8, 0xFF112233.toInt()), last, flow(MediaOutputNode.AUTOSAVE to "true"), NODE_TYPES, "8", "m", "p", batchId = "b1", auto = true)
        vm.refreshResults()
        until("listed") { vm.kept.size == 2 }
        shows(vm, last)
        assertFalse(vm.isKept(last))
        vm.toggleKeepResult(last)
        until("the tick") { vm.isKept(last) }
        assertEquals(mapOf(id to false, r.id to true), items(s).associate { it.id to it.byHand })
        assertEquals("b1", s.read(r.id)!!.batchId)
    }

    /** ⚠ A clip: kept and given back, its file is never touched. */
    @Test
    fun theSaveIconOnAClipNeverTouchesItsFile() = onTheCanvas(autosave = true) { vm, s, _ ->
        val made = tmp.newFile("made.mp4").apply { writeBytes(ByteArray(64) { 7 }) }
        val r = s.keep(pic(8, 0xFF445566.toInt()), "poster", flow(MediaOutputNode.AUTOSAVE to "true"), NODE_TYPES, "9", "m", "p", video = made, auto = true)
        vm.refreshResults()
        until("listed") { vm.kept.size == 2 }
        shows(vm, "poster")
        for (want in listOf(true, false)) {
            vm.toggleKeepResult("poster")
            until("kept: $want") { vm.isKept("poster") == want }
            settle()
            assertEquals(64L, s.clipFile(r.id)!!.length())
        }
        assertEquals(2, items(s).size)
    }
}
