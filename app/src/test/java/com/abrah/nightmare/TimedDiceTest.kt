package com.abrah.nightmare

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/** ⭐ GitHub #255: a timed run with a new random prompt for each picture, through the view model; only the engine stood in for. */
@RunWith(RobolectricTestRunner::class)
class TimedDiceTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val before = SelectedModel.id
    private val spec = ModelCatalog.byId("anima_turbo_1_1")!!
    private lateinit var vm: HarnessViewModel
    private val asked = CopyOnWriteArrayList<Pair<String, Int>>()

    private inner class Recorder(private val engine: OpHost = WholeRenderHost()) : OpHost by engine {
        override suspend fun generate(
            prompt: String, negative: String, steps: Int, cfg: Double, seed: Int, width: Int, height: Int, imagePng: ByteArray?, denoise: Double,
            maskPng: ByteArray?, referencePngs: List<ByteArray>, loras: List<Pair<String, Double>>, onProgress: (Ops.Progress) -> Unit, scheduler: String?, control: DepthControl?,
        ): Ops.Result<Ops.Decoded> {
            asked += prompt to seed
            held += vm.ops.images.size
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(14))
            val r = engine.generate(prompt, negative, steps, cfg, seed, width, height, imagePng, denoise, maskPng, referencePngs, loras, onProgress, scheduler, control)
            return (r as Ops.Result.Ok).let { Ops.Result.Ok(it.value.copy(png = ditSolidPng(width, height, 0xFF000000.toInt() or ("$prompt $seed".hashCode() and 0xFFFFFF)))) }
        }
    }

    /** How many pictures the store held as each was asked for. */
    private val held = mutableListOf<Int>()

    private lateinit var hf: PromptListServer

    @Before
    fun start() {
        PromptListServer.wipe(app)
        hf = PromptListServer(app).apply { host("anima", 1, "a", "b", "c") }
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750"))
        for (f in spec.toFetch(app)) sparseFile(File(spec.ownDir(app), f.name), f.bytes)
        sparseFile(DitEngine.file(app), DitEngine.FILE_BYTES)
        File(DitEngine.dir(app), ".dit-engine").writeText(DitEngine.URL)
        SelectedModel.set(app, spec.id)
        vm = HarnessViewModel(app)
        vm.ops.host = Recorder()
        vm.ops.start = { true }
        vm.ops.relaunch = { true }
        vm.batteryNow = { 30.0 }
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        set(sampler(), "width" to "256", "height" to "256", "seed" to "0")
        set(prompt(), "prompt" to "a red fox")
        PromptPacks.ensureLoaded(app)
        PromptPacks.put("anima", PromptPacks.read(PromptListServer.pack("anima", 1, "a", "b", "c"), "anima"))
    }

    @After
    fun stop() {
        vm.viewModelScope.cancel()
        hf.close()
        PromptListServer.wipe(app)
        DeviceProbe.measuredForTest(null)
        SelectedModel.set(app, before)
        ModelCatalog.root(app).deleteRecursively()
        CustomModels.scan(app)
        DitEngine.dir(app).deleteRecursively()
    }

    private fun g() = vm.canvas.workflow.graph
    private fun sampler() = g().nodes.single { it.type in IMAGE_SAMPLER_TYPES }.id
    private fun prompt() = g().nodes.first { it.type == PromptNode.name }.id
    private fun set(id: String, vararg p: Pair<String, String>) = vm.editCanvas { it.setParams(id, mapOf(*p)) }

    private fun run(spec: String): List<Pair<String, Int>> {
        asked.clear()
        set(sampler(), BatchParams.keyFor("seed") to spec)
        vm.runCanvasOrBatch()
        val end = System.nanoTime() + 30_000_000_000L
        while (vm.busy) {
            assertTrue("the run never ended", System.nanoTime() < end)
            ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
        return asked.toList()
    }

    @Test
    fun eachPictureRollsItsOwnPromptAndKeepsIt() {
        val made = run(TimedRun.specOf(1, dice = true))
        assertNull(vm.runError)
        assertEquals("begun at 0, 14, 28, 42 and 56 s", 5, made.size)
        assertEquals("every prompt of the list before one comes again", setOf("text a", "text b", "text c"), made.take(3).map { it.first }.toSet())
        made.zipWithNext { a, b -> assertTrue("$made", a.first != b.first) }
        assertEquals("$made", 5, made.map { it.second }.toSet().size)
        val kept = vm.kept.filter { it.batchId != null }
        assertEquals("each is kept with its own prompt", made.groupingBy { it.first }.eachCount(), kept.groupingBy { it.prompt }.eachCount())
        assertEquals("the box is the person's", "a red fox", g().byId.getValue(prompt()).params["prompt"])
    }

    /** ⚠ A prompt rolled for a picture that the time did not allow any more counted as shown, and the next round left it out. */
    @Test
    fun onlyThePromptsThatWereDrawnCountAsShown() {
        val eight = PromptPacks.read(PromptListServer.pack("anima", 1, "a", "b", "c", "d", "e", "f", "g", "h"), "anima")
        PromptPacks.put("anima", eight)
        val made = run(TimedRun.specOf(1, dice = true))
        assertEquals(5, made.size)
        val shown = app.getSharedPreferences("prompt_packs", 0).getString("anima", "")!!.split(',').filter { it.isNotEmpty() }
        assertEquals("$made\n$shown", made.size, shown.size)
    }

    /** ⚠ The store is brought under its budget between two pictures too, not once before a batch of hours. */
    @Test
    fun aLongBatchDoesNotFillTheStore() {
        HarnessViewModel::class.java.getDeclaredField("imageStoreBudget\$delegate").apply { isAccessible = true }.set(vm, lazyOf(0L))
        held.clear()
        run(TimedRun.specOf(1, dice = true))
        assertEquals(5, held.size)
        assertEquals("no more at the last than at the second: $held", held[1], held.last())
    }

    /** ⭐ The run bar says that the prompt in the box is not used, and only while that is so. */
    @Test
    fun theRunBarSaysNewPrompts() {
        fun said() = vm.armedSweeps.single { it.minutes > 0 }.newPrompts
        set(sampler(), BatchParams.keyFor("seed") to "45 min")
        assertEquals(false, said())
        set(sampler(), BatchParams.keyFor("seed") to "45 min dice")
        assertEquals(true, said())
        set(prompt(), BatchParams.keyFor(BatchParams.PROMPT) to "a fox\na whale")
        assertEquals("its own list of prompts", false, vm.armedSweeps.filter { it.minutes > 0 }.any { it.newPrompts })
    }

    @Test
    fun withoutTheSwitchThePromptInTheBoxStays() {
        assertEquals(setOf("a red fox"), run(TimedRun.specOf(1)).map { it.first }.toSet())
    }

    /** ⚠ The list was deleted after the switch was set: the dice's own question, and no picture of one prompt an hour long. */
    @Test
    fun aListThatIsGoneIsAskedFor() {
        PromptPacks.put("anima", null)
        assertEquals(emptyList<Any>(), run(TimedRun.specOf(1, dice = true)))
        assertEquals("anima", (vm.missingModel as? HarnessViewModel.MissingModel.PromptList)?.family)
    }

    @Test
    fun onlyWhereTheBoxHasItsDice() {
        assertEquals(prompt(), TimedRun.dice(g(), sampler())?.first)
        set(prompt(), BatchParams.keyFor(BatchParams.PROMPT) to "a fox\na whale")
        assertNull("its own list of prompts is armed", TimedRun.dice(g(), sampler()))
        set(prompt(), BatchParams.keyFor(BatchParams.PROMPT) to "")
        assertNotNull(TimedRun.dice(g(), sampler()))
        val z = Graph(listOf(Node("p", PromptNode.name), Node("s", "sd15.sample", inputs = mapOf("prompt" to Source("p")))))
        assertNull(TimedRun.dice(z, "s"))
    }

    @Test
    fun theSpecKeepsBoth() {
        assertEquals(listOf("45 min", "45 min dice"), listOf(TimedRun.specOf(45), TimedRun.specOf(45, dice = true)))
        assertEquals(listOf(45, 45, null), listOf("45 min", "45 min dice", "45 dice").map(TimedRun::minutesOf))
        assertEquals(listOf(false, true, false, false), listOf("45 min", "45 min dice", "1, 2", null).map(TimedRun::rolls))
        assertNull(BatchParams.refusalFor(BatchParams.SEED, "45 min dice", 0))
    }
}
