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
            withContext(Dispatchers.Main) { during(asked.size) }
            return engine.generate(prompt, negative, steps, cfg, seed, width, height, imagePng, denoise, maskPng, referencePngs, loras, onProgress, scheduler, control)
        }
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
        DeviceProbe.measuredForTest(null)
        SelectedModel.set(app, before)
        PromptPrefix.set(app, spec.id, "")
        ModelCatalog.root(app).deleteRecursively()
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
        assertTrue("back to a picture that is no longer shown", press())
        assertEquals(false, press())
        PromptPrefix.set(app, spec.id, "90s film photo")
        assertTrue("the fixed prompt", press())
        assertEquals(false, press())
        vm.ops.dropNodeCache()
        assertTrue("a file replaced under its name", press())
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
        fun drawn(r: GraphRun, ranOn: Map<String, String> = emptyMap()) = SameRun.drawn(r, w, vm.nodeTypes, ranOn) { "seed 12  9 ms" }
        assertEquals("the control, its seed in place", "12", drawn(GraphRun(runs(), emptyMap(), 1))!!.byId.getValue(sampler()).params["seed"])
        assertNull(drawn(GraphRun(runs(repeats = false), emptyMap(), 1)))
        assertNull(drawn(GraphRun(runs(outcome = Outcome.FAILED), emptyMap(), 1)))
        assertNull(drawn(GraphRun(runs(), emptyMap(), 1, error = "no")))
        assertNull(drawn(GraphRun(runs(), emptyMap(), 1), mapOf(FinishNow.mark(sampler()) to "5/8")))
        assertNull(drawn(GraphRun(runs(), emptyMap(), 1), mapOf(com.abrah.nightmare.canvas.ResultNotes.mark(out) to "too large to enlarge")))
    }
}
