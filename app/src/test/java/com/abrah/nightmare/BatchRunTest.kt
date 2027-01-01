package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/** ⭐ A whole batch through the view model, with only the engine stood in for: what each picture of it is asked for. */
@RunWith(RobolectricTestRunner::class)
class BatchRunTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val before = SelectedModel.id
    private val spec = ModelCatalog.byId("z_image_turbo")!!
    private lateinit var vm: HarnessViewModel

    private class Asked(val prompt: String, val seed: Int, val steps: Int)

    private inner class Recorder(real: OpHost = WholeRenderHost()) : OpHost by real {
        private val engine = real
        val asked = CopyOnWriteArrayList<Asked>()
        var during: (Int) -> Unit = {}
        override suspend fun generate(
            prompt: String, negative: String, steps: Int, cfg: Double, seed: Int, width: Int, height: Int, imagePng: ByteArray?, denoise: Double,
            maskPng: ByteArray?, referencePngs: List<ByteArray>, loras: List<Pair<String, Double>>, onProgress: (Ops.Progress) -> Unit, scheduler: String?, control: DepthControl?,
        ): Ops.Result<Ops.Decoded> {
            asked += Asked(prompt, seed, steps)
            if (asked.size == failsAt) return Ops.Result.Err(500, "the engine said no")
            withContext(Dispatchers.Main) { during(asked.size) }
            val r = engine.generate(prompt, negative, steps, cfg, seed, width, height, imagePng, denoise, maskPng, referencePngs, loras, onProgress, scheduler, control)
            drawnWide = width
            // ⭐ Another prompt or seed is another picture, as on a phone.
            return (r as Ops.Result.Ok).let { Ops.Result.Ok(it.value.copy(png = ditSolidPng(width, height, 0xFF000000.toInt() or ("$prompt $seed".hashCode() and 0xFFFFFF)))) }
        }

        var drawnWide = 0
        var failsAt = 0

        override suspend fun upscale(rgb: ByteArray, width: Int, height: Int, upscalerPath: String): Ops.Result<Ops.Upscaled> =
            Ops.Result.Ok(Ops.Upscaled(ditSolidPng(width * 4, height * 4, 0xFF445566.toInt()), width * 4, height * 4, 1, 1))
    }

    private val engine = Recorder()
    /** What the person does while the model loads. */
    private var loading: suspend () -> Unit = {}

    @Before
    fun start() {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750"))
        for (f in spec.toFetch(app)) sparseFile(File(spec.ownDir(app), f.name), f.bytes)
        sparseFile(DitEngine.file(app), DitEngine.FILE_BYTES)
        File(DitEngine.dir(app), ".dit-engine").writeText(DitEngine.URL)
        assertTrue("the model is here", spec.installed(app))
        assertTrue("its engine is here", DitEngine.isInstalled(app))
        SelectedModel.set(app, spec.id)
        vm = HarnessViewModel(app)
        vm.ops.host = engine
        vm.ops.start = { loading(); true }
        // ⚠ …and the executor's own switch: nothing is loaded here, so its first node asks for the model.
        vm.ops.relaunch = { true }
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        set(sampler(), "width" to "256", "height" to "256", "seed" to "0")
        set(prompt(), "prompt" to "a red fox")
    }

    @After
    fun stop() {
        vm.viewModelScope.cancel()
        TimedRun.ticked = null
        BatchHeat.ticked = null
        DeviceProbe.measuredForTest(null)
        SelectedModel.set(app, before)
        PromptPrefix.set(app, spec.id, "")
        ModelCatalog.root(app).deleteRecursively()
        CustomModels.scan(app)
        DitEngine.dir(app).deleteRecursively()
    }

    private fun g() = vm.canvas.workflow.graph
    private fun sampler() = g().nodes.single { it.type in IMAGE_SAMPLER_TYPES }.id
    private fun prompt() = g().nodes.first { it.type == "core.prompt" }.id
    private fun set(id: String, vararg p: Pair<String, String>) = vm.editCanvas { it.setParams(id, mapOf(*p)) }

    private fun batch(param: String, values: String): List<Asked> {
        engine.asked.clear()
        set(if (param == BatchParams.PROMPT) prompt() else sampler(), BatchParams.keyFor(param) to values)
        vm.runCanvasOrBatch()
        val end = System.nanoTime() + 30_000_000_000L
        while (vm.busy) {
            assertTrue("the batch never ended", System.nanoTime() < end)
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
        assertNull(vm.missingModel)
        assertNull(vm.runError)
        return engine.asked.toList()
    }

    /** ⭐ Five pictures over CFG were five other faces: a random seed is one seed for a batch over a setting, a new one each batch. */
    @Test
    fun aBatchOverASettingSharesItsRandomSeed() {
        val first = batch("steps", "4,5,6").map { it.seed }
        assertEquals("$first", 1, first.toSet().size)
        assertTrue("a random one", first.first() > 0)
        val second = batch("steps", "4,5,6").map { it.seed }
        assertEquals("$second", 1, second.toSet().size)
        assertTrue("another batch, another seed", first.first() != second.first())
        assertEquals("the flow stays random", "0", g().byId.getValue(sampler()).params["seed"])
        set(sampler(), BatchParams.keyFor("steps") to "")
        assertEquals("each prompt of a list its own", 3, batch(BatchParams.PROMPT, "a fox\na whale\na gull").map { it.seed }.toSet().size)
    }

    /** ⭐ [TimedRun], each picture taking 25 s of the phone's clock. [on]: what happens during picture n. */
    private fun timed(minutes: Int, on: (Int) -> Unit = {}): List<Asked> {
        engine.asked.clear()
        engine.during = { n -> org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(25)); on(n) }
        set(sampler(), BatchParams.keyFor("seed") to TimedRun.specOf(minutes))
        vm.coolPollMs = 1_000L
        vm.runCanvasOrBatch()
        ends()
        return engine.asked.toList()
    }

    private fun ends(each: () -> Unit = {}) {
        val end = System.nanoTime() + 30_000_000_000L
        while (vm.busy) {
            assertTrue("the run never ended", System.nanoTime() < end)
            each()
            // The wait for a cool battery is the phone's clock alone.
            ShadowLooper.idleMainLooper(if (vm.runStatus?.waits() == true) 500 else 20, java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }

    private fun kept() = vm.kept.filter { it.batchId != null }

    /** ⭐ TG-095: one minute is the pictures begun in it, the last one finished, each with its own seed and in Results. */
    @Test
    fun aTimeMakesPicturesUntilItIsOver() {
        vm.batteryNow = { 30.0 }
        val seeds = timed(1) { n -> assertEquals(n, vm.batchProgress?.first); assertEquals(1, vm.timedNow?.minutes) }.map { it.seed }
        assertEquals("begun at 0, 25 and 50 s", 3, seeds.size)
        assertEquals("$seeds", 3, seeds.toSet().size)
        assertEquals(3, kept().size)
        assertEquals("labelled by their seeds", seeds.map { "seed $it" }.toSet(), kept().map { it.batchLabel }.toSet())
        assertNull(vm.runError)
        assertNull(vm.timedNow)
        assertEquals("the flow stays random", "0", g().byId.getValue(sampler()).params["seed"])
        // Another knob goes round beside it.
        set(sampler(), BatchParams.keyFor("steps") to "4,5")
        assertEquals(listOf(4, 5, 4), timed(1).map { it.steps })
    }

    @Test
    fun aTimedRunStopsAfterThisOneAndOnCancel() {
        vm.batteryNow = { 30.0 }
        assertEquals(2, timed(30) { if (it == 2) vm.cancelBatchRun() }.size)
        assertEquals(2, kept().size)
        assertNull(vm.runError)
        assertEquals(2, timed(30) { if (it == 2) vm.cancelRun() }.size)
        assertEquals("the one made before the Cancel is kept", 3, kept().size)
        assertNull(vm.timedNow)
    }

    /** ⭐ Too hot between two pictures: it waits and says so, whatever the video's switch says, and the end time holds. */
    @Test
    fun aHotBatteryHoldsTheNextPictureAndNotTheEnd() {
        assertEquals(false, Prefs.heatPause)
        var asks = 0
        val waited = mutableListOf<Boolean>()
        vm.batteryNow = { waited += vm.runStatus?.waits() == true; if (++asks <= 3) 46.0 else 39.0 }
        assertEquals("cooler again, so it goes on", 3, timed(1).size)
        assertTrue("$waited", waited.drop(1).take(3).all { it })
        // Never cooler: the time runs out in the wait.
        vm.batteryNow = { 46.0 }
        val before = kept().size
        assertEquals(1, timed(1).size)
        assertEquals(before + 1, kept().size)
        assertNull(vm.runError)
        // …and Stop ends the wait at once.
        engine.asked.clear()
        set(sampler(), BatchParams.keyFor("seed") to TimedRun.specOf(50))
        vm.runCanvasOrBatch()
        val began = android.os.SystemClock.elapsedRealtime()
        ends { if (vm.runStatus?.waits() == true) vm.cancelBatchRun() }
        assertEquals(1, engine.asked.size)
        assertTrue(android.os.SystemClock.elapsedRealtime() - began < 60_000)
    }

    /** ⭐ A wait is still the run: no other flow opens over it and no model that lands is selected under it. */
    @Test
    fun aRunThatWaitsKeepsItsFlowAndItsModel() {
        vm.batteryNow = { 46.0 }
        val other = ModelCatalog.all.first { it.id != spec.id && it.family.dit }
        val flow = g().nodes.map { it.id to it.type }
        engine.asked.clear()
        engine.during = {}
        set(sampler(), BatchParams.keyFor("seed") to TimedRun.specOf(50))
        vm.runCanvasOrBatch()
        var looked = false
        ends {
            if (!looked && vm.runStatus?.waits() == true) {
                looked = true
                assertTrue("still a run", vm.renderingNow)
                vm.openRecipe(RECIPES.first { it.id == "img2img" })
                ShadowLooper.idleMainLooper(300, java.util.concurrent.TimeUnit.MILLISECONDS)
                assertEquals("its flow stays", flow, g().nodes.map { it.id to it.type })
                vm.selectModel(other)
                ShadowLooper.idleMainLooper(600, java.util.concurrent.TimeUnit.MILLISECONDS)
                assertEquals("its model stays", spec.id, SelectedModel.id)
                assertTrue(vm.busy)
                vm.cancelBatchRun()
            }
        }
        assertTrue("it waited", looked)
        assertEquals(false, vm.renderingNow)
        ShadowLooper.idleMainLooper(600, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals("selected once it is over", other.id, SelectedModel.id)
    }

    /** ⭐ GitHub #245: a batch by count waits for a cooler battery too, and every picture is still made. */
    @Test
    fun aHotBatteryHoldsACountedBatchToo() {
        var asks = 0
        var waited = 0
        vm.coolPollMs = 1_000L
        vm.batteryNow = { if (vm.runStatus?.waits() == true) waited++; if (++asks <= 3) 46.0 else 39.0 }
        set(sampler(), BatchParams.keyFor("seed") to "1, 2, 3")
        vm.runCanvasOrBatch()
        ends()
        assertTrue("it waited", waited > 0)
        assertEquals(3, engine.asked.size)
        assertEquals(3, kept().size)
        assertNull(vm.runError)
    }

    /** ⭐ …and one expected to take 20 minutes opens its window first, by the time a picture took here. */
    @Test
    fun aLongBatchAsksForItsTickFirst() {
        vm.batteryNow = { 30.0 }
        val seeds = BatchParams.keyFor("seed")
        set(sampler(), seeds to "1, 2, 3")
        BatchHeat.record(app, g(), vm.nodeTypes, 10 * 60_000L)
        vm.runCanvasOrBatch()
        assertEquals(BatchHeat.Ask(sampler(), "seed"), vm.batchAsks)
        assertEquals("nothing started", false, vm.busy)
        vm.dismissTimeAsks()
        assertNull(vm.batchAsks)
        vm.runCanvasOrBatch()
        BatchHeat.ticked = 3
        vm.runTimeTicked(sampler(), "1, 2, 3")
        ends()
        assertNull(vm.batchAsks)
        assertEquals(3, engine.asked.size)
        vm.openWorkflow(vm.canvas.workflow)
        assertNull("gone with the flow", BatchHeat.ticked)
    }

    /** ⚠ A flow made by hand: the windows never set more than 100. */
    @Test
    fun moreThanAHundredRunsAreRefused() {
        set(sampler(), BatchParams.keyFor("seed") to (1..60).joinToString(", "), BatchParams.keyFor("steps") to "4, 5")
        BatchHeat.ticked = 120
        vm.runCanvasOrBatch()
        ends()
        assertEquals(app.getString(R.string.batch_most, 100), vm.runError)
        assertEquals(0, engine.asked.size)
    }

    private fun com.abrah.nightmare.canvas.RunStatus.waits() = "46" in text

    @Test
    fun aTimedRunStopsWhenThePhoneIsNearlyFullAndOnAFailure() {
        vm.batteryNow = { 30.0 }
        vm.roomNow = { if (engine.asked.size < 2) 5L shl 30 else 500L shl 20 }
        assertEquals(2, timed(30).size)
        // ⭐ Why it stopped, how many there are and how far it got: nobody was looking.
        assertEquals(app.getString(R.string.timed_no_space) + "\nStopped after 2 pictures, 0\u00A0min of 30\u00A0min. They are in Results.", vm.runError)
        assertEquals(2, kept().size)
        vm.roomNow = { 5L shl 30 }
        engine.failsAt = 2
        assertEquals("a failed picture ends it, as any batch", 2, timed(30).size)
        assertTrue(vm.runError!!, "the engine said no" in vm.runError!! && "Stopped after 1 picture," in vm.runError!!)
        assertEquals(3, kept().size)
        engine.failsAt = 0
        timed(30) { if (it == 3) throw OutOfMemoryError("no room") }
        assertTrue(vm.runError!!, "Stopped after 2 pictures," in vm.runError!!)
        assertEquals("a run that ends by its time says nothing", null, run { timed(1); vm.runError })
    }

    /** ⭐ An hour and more runs only with its tick, which a flow opened later has not. */
    @Test
    fun aLongTimeAsksAgainInAFlowOpenedLater() {
        vm.batteryNow = { 30.0 }
        val spec = TimedRun.specOf(90)
        set(sampler(), BatchParams.keyFor("seed") to spec)
        vm.runCanvasOrBatch()
        assertEquals(90, vm.timeAsks?.minutes)
        assertEquals("nothing started", false, vm.busy)
        engine.during = { if (it == 1) vm.cancelBatchRun() }
        TimedRun.ticked = TimedRun.Set(sampler(), 90)
        vm.runTimeTicked(sampler(), spec)
        ends()
        assertNull(vm.timeAsks)
        assertEquals(1, engine.asked.size)
        val flow = vm.canvas.workflow
        vm.openWorkflow(flow)
        assertEquals("it keeps its time", 90, TimedRun.on(g())?.minutes)
        vm.runCanvasOrBatch()
        assertEquals(90, vm.timeAsks?.minutes)
        assertEquals(1, engine.asked.size)
    }

    @Test
    fun aTimeIsReadSnappedAndForPicturesOnly() {
        assertEquals(listOf(1, 180, null, null, null), listOf("1 min", "180 min", "0 min", "181 min", "4,5").map(TimedRun::minutesOf))
        assertEquals(listOf(1, 59, 60, 60, 65, 180), listOf(0, 59, 60, 64, 65, 200).map(TimedRun::snapped))
        val p = mapOf(BatchParams.keyFor("seed") to "45 min")
        assertEquals(p, BatchParams.afterRetype(p, "sdxl.sample", NODE_TYPES))
        assertEquals(emptyMap<String, String>(), BatchParams.afterRetype(p, WAN_TYPES.first(), NODE_TYPES))
        assertNull(BatchParams.refusalFor("seed", "45 min", 0))
        assertTrue(BatchParams.refusalFor("seed", "45 min", 2) != null)
    }

    /** ⭐ …nor is what is typed while its model loads, nor the fixed prompt above it; the Run after it has both. */
    @Test
    fun whatIsTypedWhileTheModelLoadsAndTheFixedPromptAreTheNextRuns() {
        set(sampler(), "seed" to "7")
        PromptPrefix.set(app, spec.id, "90s film photo")
        loading = { withContext(Dispatchers.Main) { set(prompt(), "prompt" to "a blue wh") } }
        engine.during = { n -> if (n == 1) PromptPrefix.set(app, spec.id, "watercol") }
        val asked = batch("steps", "4,5,6")
        assertEquals(3, asked.size)
        for (a in asked) assertTrue(a.prompt, "90s film photo, a red fox" in a.prompt)
        assertEquals("the canvas keeps what was typed", "a blue wh", g().byId.getValue(prompt()).params["prompt"])
        // ⚠ The same flow again: only the fixed prompt differs, which no cache key says.
        loading = {}
        engine.during = {}
        set(prompt(), "prompt" to "a red fox")
        val next = batch("steps", "4,5,6")
        assertEquals("rendered, not the old pictures again", 3, next.size)
        for (a in next) assertTrue(a.prompt, "watercol, a red fox" in a.prompt)
    }

    /** ⭐ What is typed while a batch runs is the next Run's: from picture 2 on it went into the rest of the batch. */
    @Test
    fun aPromptTypedWhileABatchRunsIsNotItsPictures() {
        set(sampler(), "seed" to "7")
        engine.during = { n -> if (n == 1) { set(prompt(), "prompt" to "a blue whale"); set(sampler(), "cfg" to "3.5") } }
        val asked = batch("steps", "4,5,6")
        assertEquals(listOf(4, 5, 6), asked.map { it.steps })
        assertTrue("the fox is in the first", "a red fox" in asked.first().prompt)
        assertEquals("one prompt for the whole batch", 1, asked.map { it.prompt }.toSet().size)
        assertEquals("the canvas keeps what was typed", "a blue whale", g().byId.getValue(prompt()).params["prompt"])
    }

    /**
     * ⭐ Three times the same picture is three pictures in Results, also when storage is slow: the second was taken for a second tap while the
     * first was still being written, and the batch ended with "Could not save: 1 / 3". ⚠ No luck in it: nothing is written before the third is
     * asked for, or for a second after the second, as the batch waits now.
     */
    @Test
    fun theSamePictureAgainIsKeptAgain() {
        set(sampler(), "seed" to "7")
        val lock = com.abrah.nightmare.canvas.ResultsStore::class.java.getDeclaredField("KEEP_LOCK").apply { isAccessible = true }.get(null)!!
        val held = java.util.concurrent.CountDownLatch(1)
        engine.asked.clear()
        val slow = kotlin.concurrent.thread {
            synchronized(lock) {
                held.countDown()
                fun until(ms: Long, there: () -> Boolean) { val end = System.nanoTime() + ms * 1_000_000; while (!there() && System.nanoTime() < end) Thread.sleep(5) }
                until(20_000) { engine.asked.size >= 2 }
                until(1_000) { engine.asked.size >= 3 }
            }
        }
        held.await()
        assertEquals(3, batch("steps", "4,5,6").size)
        slow.join()
        val kept = vm.kept.filter { it.batchId != null }
        assertEquals("one picture, three times", 3 to 1, kept.size to kept.map { it.imageId }.toSet().size)
    }

    private fun output() = g().nodes.first { it.type == MediaOutputNode.name }.id

    private fun settle() {
        val end = System.nanoTime() + 30_000_000_000L
        do {
            assertTrue("the run never ended", System.nanoTime() < end)
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        } while (vm.busy)
    }

    /** The Run button; true when something was drawn. */
    private fun press(run: () -> Unit = vm::runPressed): Boolean {
        val before = engine.asked.size
        org.robolectric.shadows.ShadowToast.reset()
        run()
        settle()
        return engine.asked.size > before
    }

    private val same get() = app.getString(R.string.run_seed_locked_same)
    private fun said() = org.robolectric.shadows.ShadowToast.showedToast(same)

    /** Autosave off: what Results holds is not what these ask. */
    private fun drawnAndLocked() {
        set(output(), MediaOutputNode.AUTOSAVE to "false")
        assertTrue("the control: a random seed is drawn", press())
        assertTrue("and once more", press())
        assertTrue("nothing is said of a random one", !said())
        set(sampler(), "seed" to engine.asked.last().seed.toString())
    }

    /** ⭐⭐ Abraham, 2026-12-30: the seed locked, nothing else changed, Run pressed: it says so, the lock blinks, nothing runs. */
    @Test
    fun aLockedSeedWithNothingChangedSaysSoAndRunsNothing() {
        drawnAndLocked()
        vm.ops.start = { throw AssertionError("nothing may start for the toast") }
        assertEquals(false, press())
        assertTrue(said())
        assertTrue("the lock blinks with it", vm.seedBlinking)
        set(sampler(), "seed" to "0")
        assertEquals("unlocked: over at once", false, vm.seedBlinking)
    }

    @Test
    fun theBlinkEndsWithTheToast() {
        drawnAndLocked()
        press()
        assertTrue(vm.seedBlinking)
        ShadowLooper.idleMainLooper(3, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(false, vm.seedBlinking)
    }

    /** ⚠ In doubt Run runs: each of these may give, or is meant to give, something else. */
    @Test
    fun anythingElseChangedRuns() {
        drawnAndLocked()
        val locked = g().byId.getValue(sampler()).params.getValue("seed")
        set(prompt(), "prompt" to "a blue whale")
        assertTrue("another prompt", press())
        assertTrue(!said())
        assertEquals("and that one is not drawn twice", false, press())
        set(sampler(), "seed" to "4711")
        assertTrue("another seed typed", press())
        set(sampler(), "seed" to locked)
        // ⚠ Served from memory, so nothing is drawn; the frame changes all the same.
        press()
        assertTrue("back to a picture that is no longer shown: Run ran", !said())
        press()
        assertTrue(said())
        PromptPrefix.set(app, spec.id, "90s film photo")
        assertTrue("the fixed prompt", press())
        assertEquals(false, press())
        vm.ops.dropNodeCache()
        assertTrue("a file replaced under its name", press())
    }

    /** ⭐ GitHub #239: CFG and a picked LoRA decide whether MOSS's own speed-up goes along, and so does its switch, which changes no setting of a flow with saved defaults. */
    @Test
    fun aCfgALoraOrTheSpeedUpSwitchRuns() {
        drawnAndLocked()
        assertTrue("the control", vm.wouldStaySame())
        val shown = vm.canvas
        set(sampler(), "cfg" to "3.5")
        assertEquals("another CFG", false, vm.wouldStaySame())
        vm.editCanvas { shown }
        assertTrue(vm.wouldStaySame())
        set(sampler(), SdSampler.LORAS to "mine_8step.safetensors")
        assertEquals("a LoRA picked", false, vm.wouldStaySame())
        vm.editCanvas { shown }
        assertTrue(vm.wouldStaySame())
        val dir = File(ModelCatalog.root(app), "mossimport").apply { mkdirs() }
        File(dir, CustomModels.MOSS_MARK).writeText("")
        File(dir, CustomModels.DIT_GGUF).writeBytes(ByteArray(16))
        assertTrue("a small import by itself is no change", vm.wouldStaySame())
        vm.toggleMossSpeed(CustomModels.scan(app).single { it.id == "mossimport" })
        val end = System.nanoTime() + 30_000_000_000L
        while (vm.wouldStaySame()) {
            assertTrue("the switch was not seen", System.nanoTime() < end)
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }

    /** ⭐ The switch stands under the LoRAs, where the person has just set the rest: only the three numbers of the recipe are its own. */
    @Test
    fun theSpeedUpSwitchKeepsTheRestOfTheNode() {
        val dir = File(ModelCatalog.root(app), "mossimport").apply { mkdirs() }
        File(dir, CustomModels.MOSS_MARK).writeText("")
        File(dir, CustomModels.DIT_GGUF).writeBytes(ByteArray(16))
        val import = CustomModels.scan(app).single { it.id == "mossimport" }
        val own = mapOf("denoise" to "0.5", AddObjects.PARAM to "a chair", BatchParams.keyFor("seed") to "3", SdSampler.LORAS to "style.safetensors@0.8")
        set(sampler(), "model" to import.id, "steps" to "99", *own.toList().toTypedArray())
        vm.toggleMossSpeed(import)
        val end = System.nanoTime() + 30_000_000_000L
        while (g().byId.getValue(sampler()).params["steps"] == "99") {
            assertTrue("the switch wrote no steps", System.nanoTime() < end)
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
        val p = g().byId.getValue(sampler()).params
        assertEquals(ModelCatalog.byId(import.id)!!.steps.toString(), p["steps"])
        assertEquals(own, p.filterKeys { it in own })
    }

    @Test
    fun aPictureTakenFromItsFrameRuns() {
        drawnAndLocked()
        vm.clearOutput(output())
        press()
        assertTrue("Run runs", !said())
        assertTrue("and the picture is back", vm.canvas.previews[output()] != null)
    }

    /** ⭐ Only the button asks: the Chat's own runs and a download's "Run" do what they were asked. */
    @Test
    fun aRunAskedForElsewhereRuns() {
        drawnAndLocked()
        press(vm::runCanvasOrBatch)
        assertTrue(!said())
        assertEquals(1, Regex("vm::runPressed").findAll(File("src/main/java/com/abrah/nightmare/MainActivity.kt").readText()).count())
    }

    /** ⚠ A file replaced under its name, deleted or added: Run runs, and asks for what is missing as it always did. */
    @Test
    fun aModelReplacedOrDeletedRuns() {
        drawnAndLocked()
        assertTrue("the control", vm.wouldStaySame())
        val f = File(BackendProcess.modelsDir(app), "upscaler_mine/upscaler.pth").apply { parentFile!!.mkdirs() }
        f.writeBytes(ByteArray(100_000))
        assertEquals("an upscaler imported", false, vm.wouldStaySame())
        f.delete()
        assertTrue(vm.wouldStaySame())
        assertTrue(DitEngine.file(app).delete())
        assertEquals("the engine deleted", false, vm.wouldStaySame())
    }

    /** ⚠ What the engines write beside a model at every Run, and a download going on, are no change: the toast comes at the second press. */
    @Test
    fun whatARunWritesItselfIsNoChange() {
        set(output(), MediaOutputNode.AUTOSAVE to "false")
        set(sampler(), "seed" to "5")
        val dir = spec.ownDir(app)
        var n = 0
        engine.during = {
            n++
            for (f in listOf("cache/prompt_$n.bin", "unet.mnnc", "vae.mnnc.512", "swap_lora/k/la_$n.raw", "swap_ip/k/pos/a.raw", "neg_plus/a.raw", "next.safetensors.part"))
                File(dir, f).apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(300_000))
        }
        assertTrue("the control: drawn", press())
        assertEquals(1, n)
        press()
        assertTrue(said())
        File(dir, "vae.safetensors").writeBytes(ByteArray(300_000))
        assertEquals("the control: a file of the model's own", false, vm.wouldStaySame())
    }

    /** ⚠ …and one replaced while the picture was drawn: what counts is what was there as the Run began. */
    @Test
    fun aFileReplacedDuringTheRunRuns() {
        set(output(), MediaOutputNode.AUTOSAVE to "false")
        engine.during = { File(BackendProcess.modelsDir(app), "_loras/mine.safetensors").apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(100_000)) }
        set(sampler(), "seed" to "5")
        press()
        engine.during = {}
        assertEquals(false, vm.wouldStaySame())
        press(); press()
        assertTrue("whole again once a Run had it from the start", said())
    }

    /** ⭐ One real Run with Upscale on: Info and the kept picture say the upscale, and the chip last. */
    @Test
    fun aRealRunKeepsWhatWasDoneAndItsChip() {
        val up = UpscaleSlot.REALISTIC.id
        File(BackendProcess.modelsDir(app), up).apply { mkdirs() }.resolve("upscaler.bin").writeBytes(ByteArray(16) { 1 })
        UpscalerCatalog.refresh(app)
        try {
            set(sampler(), "width" to "512", "height" to "512")
            set(output(), MediaOutputNode.AUTOSAVE to "true", MediaOutputNode.UPSCALE to "true", MediaOutputNode.UPSCALER to up, MediaOutputNode.SCALE to "2x")
            press()
            assertNull(vm.runError)
            val shown = vm.canvas.previews.getValue(output()).first
            val end = System.nanoTime() + 30_000_000_000L
            while (vm.kept.none { it.imageId == shown }) {
                assertTrue("never kept", System.nanoTime() < end)
                ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
                Thread.sleep(5)
            }
            val r = vm.kept.first { it.imageId == shown }
            assertEquals("drawn", 512, engine.drawnWide)
            assertEquals("and enlarged 2x, not 4x", 1024, r.width)
            assertEquals(listOf(PostDone.Step.Upscale(up, 2)), PostDone.read(r.ranOn[PostDone.KEY]))
            for (info in listOf(vm.detailsOf(r), vm.detailsOfNode(output()))) {
                assertEquals("2x", info.toMap()[app.getString(R.string.knob_upscale)])
                assertEquals(app.getString(R.string.info_chip) to "SM8750 · HTP v79", info.last())
            }
            assertTrue("Chip: SM8750 · HTP v79" in vm.resultPngInfo(r.id, always = true)!!.parameters)
        } finally {
            BackendProcess.modelsDir(app).resolve(up).deleteRecursively()
            UpscalerCatalog.refresh(app)
        }
    }

    @Test
    fun anArmedBatchRuns() {
        drawnAndLocked()
        set(sampler(), BatchParams.keyFor("steps") to "4,5")
        assertEquals(false, vm.wouldStaySame())
        set(sampler(), BatchParams.keyFor("steps") to "")
        assertTrue("released: as before", vm.wouldStaySame())
    }

    /** ⚠ A step left out on something the flow does not hold (a download), a failed Run and an early finish are not the last word. */
    @Test
    fun aRunThatMayGiveSomethingElseIsNotRemembered() {
        val w = g()
        val out = output()
        fun runs(repeats: Boolean = true, outcome: Outcome = Outcome.RAN) = w.nodes.map { NodeRun(it.id, it.type, if (it.id == out) outcome else Outcome.RAN, 1, "", repeats = repeats) }
        fun drawn(r: GraphRun, ranOn: Map<String, String> = emptyMap(), w: Graph = g()) = SameRun.drawn(r, w, vm.nodeTypes, ranOn) { "seed 12  9 ms" }
        assertEquals("the control, its seed in place", "12", drawn(GraphRun(runs(), emptyMap(), 1))!!.byId.getValue(sampler()).params["seed"])
        assertNull(drawn(GraphRun(runs(repeats = false), emptyMap(), 1)))
        assertNull("a picked file read where it lies", drawn(GraphRun(runs(), emptyMap(), 1), w = w.withParams(sampler(), mapOf("control" to "content://photos/1"))))
        assertNull(drawn(GraphRun(runs(outcome = Outcome.FAILED), emptyMap(), 1)))
        assertNull(drawn(GraphRun(runs(), emptyMap(), 1, error = "no")))
        assertNull(drawn(GraphRun(runs(), emptyMap(), 1), mapOf(FinishNow.mark(sampler()) to "5/8")))
        assertNull(drawn(GraphRun(runs(), emptyMap(), 1), mapOf(com.abrah.nightmare.canvas.ResultNotes.mark(out) to "too large to enlarge")))
    }
}
