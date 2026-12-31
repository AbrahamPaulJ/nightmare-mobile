package com.abrah.nightmare.agent

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.CustomModels
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.DitEngine
import com.abrah.nightmare.GraphRun
import com.abrah.nightmare.HarnessOps
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.R
import com.abrah.nightmare.SelectedModel
import com.abrah.nightmare.Value
import com.abrah.nightmare.WholeRenderHost
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.ditSolidPng
import com.abrah.nightmare.sparseFile
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/** ⭐ The Chat's `run` through a real Run of the canvas, with only the engine stood in for, where the Run stops for the person. */
@RunWith(RobolectricTestRunner::class)
class RunThatWaitsTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val before = SelectedModel.id
    private val spec = ModelCatalog.byId("z_image_turbo")!!
    private lateinit var vm: HarnessViewModel

    @Before
    fun start() {
        DeviceProbe.measuredForTest(DeviceProbe.Caps(arch = 79, vtcmMb = 8, measured = true, soc = "SM8750"))
        for (f in spec.toFetch(app)) sparseFile(File(spec.ownDir(app), f.name), f.bytes)
        sparseFile(DitEngine.file(app), DitEngine.FILE_BYTES)
        File(DitEngine.dir(app), ".dit-engine").writeText(DitEngine.URL)
        SelectedModel.set(app, spec.id)
        vm = HarnessViewModel(app)
        vm.ops.host = WholeRenderHost()
        vm.ops.start = { true }
        vm.ops.relaunch = { true }
    }

    @After
    fun stop() {
        vm.viewModelScope.cancel()
        DeviceProbe.measuredForTest(null)
        SelectedModel.set(app, before)
        ModelCatalog.root(app).deleteRecursively()
        CustomModels.scan(app)
        DitEngine.dir(app).deleteRecursively()
    }

    private fun g() = vm.canvas.workflow.graph

    /** [popup]: the Run is to stop at a download. */
    private fun run(args: String = "{}", popup: Boolean = false): ToolResult = chat(popup) { it.call("run", JSONObject(args)) }

    private fun chat(popup: Boolean = false, ask: (String) -> Int = { AgentTools.CANCEL }, does: (AgentTools) -> ToolResult): ToolResult {
        val core = ApiCore(app, HarnessOps(app, object : HarnessOps.Sink {
            override fun say(text: String, bad: Boolean) {}
        }), "agent")
        var out: Result<ToolResult>? = null
        Thread { out = runCatching { does(AgentTools(app, core, VmCanvasHost(vm), ask = { q, _ -> ask(q) })) } }.start()
        val end = System.nanoTime() + 30_000_000_000L
        while (out == null) {
            assertTrue("the Run never ended", System.nanoTime() < end)
            ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
        if (!popup) assertNull("${vm.missingModel}", vm.missingModel)
        return out!!.getOrThrow()
    }

    /** ⭐⭐ Second reading, 2026-12-31: an inpaint with nothing painted gave the picture before it as this Run's, to every model. */
    @Test
    fun anOldPictureIsNotTheAnswerOfARunThatMadeNone() {
        vm.openRecipe(RECIPES.first { it.id == "inpaint" })
        val photo = File(app.filesDir, "photo.png").apply { writeBytes(ditSolidPng(512, 512, 0xFF336699.toInt())) }
        vm.editCanvas { it.setParams(g().nodes.first { n -> n.type == "core.image" }.id, mapOf("uri" to photo.absolutePath)) }
        val old = vm.ops.images.put(android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888))
        val output = g().nodes.first { it.type == MediaOutputNode.name }.id
        vm.landBatchRun(GraphRun(emptyList(), mapOf(output to Value.Image(old, 8, 8)), totalMs = 1))
        val r = run()
        assertNull("nothing failed: no red line", vm.runError)
        assertFalse(r.json.toString(), r.ok)
        assertTrue(r.json.toString(), app.getString(R.string.run_nothing_masked) in r.json.getString("error"))
        assertEquals(r.json.toString(), 0, r.json.getJSONArray("results").length())
        assertTrue("${r.pictures}", r.pictures.isEmpty())
    }

    /** ⭐ …and a Run that ends well still hands its picture over, the same one when nothing was changed. */
    @Test
    fun aRunThatEndsWellGivesItsPicture() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val sampler = g().nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }.id
        vm.editCanvas { it.setParams(sampler, mapOf("width" to "256", "height" to "256", "seed" to "7")) }
        vm.editCanvas { it.setParams(g().nodes.first { n -> n.type == "core.prompt" }.id, mapOf("prompt" to "a red fox")) }
        for (time in listOf("made", "nothing changed since")) {
            val r = run()
            assertTrue("$time ${r.json}", r.ok)
            assertEquals(time, 1, r.pictures.size)
        }
    }

    private fun drawing(upscales: Boolean): String {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val sampler = g().nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }.id
        val output = g().nodes.first { it.type == MediaOutputNode.name }.id
        vm.editCanvas { it.setParams(sampler, mapOf("width" to "256", "height" to "256", "seed" to "7")) }
        vm.editCanvas { it.setParams(g().nodes.first { n -> n.type == "core.prompt" }.id, mapOf("prompt" to "cow in field")) }
        vm.editCanvas { it.setParams(output, mapOf(MediaOutputNode.UPSCALE to "$upscales")) }
        // ⚠ Switching it on by hand offers the upscaler this phone does not have.
        vm.dismissMissingModel()
        return output
    }

    /** ⭐⭐ Abraham, 2027-01-01: "Why is it upscaling? I didnt ask". The flow's own switch stays on, and the picture claims no enlargement. */
    @Test
    fun theFlowsOwnUpscaleDoesNotEnlargeAChatsPicture() {
        fun sizeOf(r: ToolResult): String {
            assertTrue(r.json.toString(), r.ok)
            return android.graphics.BitmapFactory.decodeFile(r.pictures.single()).let { "${it.width}x${it.height}" }
        }
        drawing(upscales = false)
        val plain = sizeOf(run())
        val output = drawing(upscales = true)
        assertEquals("as with the switch off", plain, sizeOf(run()))
        assertTrue("the person's switch", MediaOutputNode.autoUpscales(g().byId.getValue(output)))
        assertEquals("what really ran", false, vm.postLooks.of(output)?.current?.params?.let { com.abrah.nightmare.PostSteps.on(it, MediaOutputNode.UPSCALE) } ?: false)
        repeat(20) { ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS); Thread.sleep(5) }
        assertNull("nothing enlarges it afterwards", vm.postLooks.upscalingNode)
        assertNull(vm.runError)
    }

    /** ⭐ Asked for, with the switch off: the Run wants an upscaler, and none is on this phone. The control of the test above. */
    @Test
    fun anUpscaleThatWasAskedForIsWanted() {
        for (on in listOf(false, true)) {
            val output = drawing(upscales = on)
            val r = run("""{"upscale":true}""", popup = true)
            assertFalse("$on ${r.json}", r.ok)
            assertTrue("${vm.missingModel}", vm.missingModel is HarnessViewModel.MissingModel.Upscale)
            assertEquals("the switch is as it was", on, MediaOutputNode.autoUpscales(g().byId.getValue(output)))
        }
    }

    /** ⚠⚠ The Chat's log is shared with strangers: the Run's lines join it, a prompt of three words does not. */
    @Test
    fun theRunsLinesForTheSharedLogHoldNoPrompt() {
        drawing(upscales = false)
        val r = run()
        assertTrue("the control: the person's own log has it", r.log.any { "cow in field" in it })
        assertTrue("${r.shared}", r.shared.size >= 2 && r.shared.any { "ran " in it })
        assertFalse("${r.shared}", r.shared.any { "cow" in it || "/data" in it })
    }

    /** ⭐ Abraham, 2027-01-01: the name at the top is the model the Chat set, before its Run starts; an unanswered question changes nothing. */
    @Test
    fun theNameAtTheTopFollowsTheChatBeforeItsRun() {
        val moss = ModelCatalog.byId("moss_image_4step")!!
        for (s in listOf(moss, ModelCatalog.byId("moss_image")!!)) for (f in s.toFetch(app)) sparseFile(File(s.ownDir(app), f.name), f.bytes)
        ModelCatalog.refreshInstalled(app)
        fun name() = vm.modelLabel
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        assertTrue(name(), spec.label in name())
        chat { it.call("set_params", JSONObject("""{"model":"${moss.id}","prompt":"a cow"}""")) }.let { assertTrue(it.json.toString(), it.ok) }
        assertTrue(name(), moss.label in name() && spec.label !in name())
        // The question about unsaved edits: the flow is still the old one, and so is the name.
        var asked = ""
        chat(ask = { asked = name(); AgentTools.DISCARD }) { it.call("new_flow", JSONObject("""{"flow":"img2img","model":"${spec.id}"}""")) }.let { assertTrue(it.json.toString(), it.ok) }
        assertTrue(asked, moss.label in asked)
        assertTrue(name(), spec.label in name() && moss.label !in name())
        // Two samplers: one changed names both, `model` for the flow leaves one.
        val sampler = g().nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }
        vm.editCanvas { s -> s.copy(workflow = s.workflow.copy(graph = com.abrah.nightmare.Graph(g().nodes + sampler.copy(id = "second")))) }
        chat { it.call("set_params", JSONObject("""{"model":"${moss.id}"}""")) }.let { assertTrue(it.json.toString(), it.ok) }
        assertTrue(name(), moss.label in name() && spec.label !in name())
    }

    /** ⭐ …and pressing on in the Chat never leaves it: a run that waited for a download starts under it. */
    @Test
    fun aRunStartedInTheChatStaysThere() {
        drawing(upscales = false)
        vm.showView(com.abrah.nightmare.MainView.AGENT)
        vm.runCanvasOrBatch()
        assertEquals(com.abrah.nightmare.MainView.AGENT, vm.mainView)
        vm.cancelRun()
    }

    /** ⭐⭐ Second reading, 2027-01-01: the Run a window of the Chat's Run starts is still the Chat's, asked for or not; closed, the next is the person's. */
    @Test
    fun theRunOfItsOwnWindowKeepsWhatTheChatAskedFor() {
        val engine = DitEngine.file(app)
        fun enlarges() = vm.missingModel is HarnessViewModel.MissingModel.Upscale
        fun ended() {
            val end = System.nanoTime() + 30_000_000_000L
            do { ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS); Thread.sleep(5) } while (vm.busy && System.nanoTime() < end)
            assertFalse("still running", vm.busy)
            repeat(5) { ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS) }
        }
        fun stoppedAtWindow(switch: Boolean, asked: Boolean) {
            drawing(upscales = switch)
            assertTrue(engine.delete())
            run("""{"upscale":$asked}""", popup = true)
            assertTrue("${vm.missingModel}", vm.missingModel != null && !enlarges())
            sparseFile(engine, DitEngine.FILE_BYTES)
        }
        stoppedAtWindow(switch = true, asked = false)
        vm.runFromWindow(); ended()
        assertNull("nobody asked: ${vm.missingModel}", vm.missingModel)
        assertNull(vm.runError)
        assertTrue("it drew", vm.canvas.rendered.isNotEmpty())
        // That Run is over: a batch of the person's own asks for the switch's upscaler.
        val seeds = com.abrah.nightmare.BatchAxis(g().nodes.first { it.type in com.abrah.nightmare.IMAGE_SAMPLER_TYPES }.id, "seed", listOf("1", "2"))
        val refused = vm.runBatch(com.abrah.nightmare.BatchSpec(listOf(seeds))); ended()
        assertTrue("refused: $refused, ${vm.runError}, ${vm.missingModel}, ${g().nodes.last().params}, ${vm.history.nodeLines()}", enlarges())
        vm.dismissMissingModel()
        stoppedAtWindow(switch = false, asked = true)
        vm.runFromWindow(); ended()
        assertTrue("asked, and wants its upscaler: ${vm.missingModel}", enlarges())
        stoppedAtWindow(switch = true, asked = false)
        vm.dismissMissingModel()
        vm.runCanvasOrBatch(); ended()
        assertTrue("the person's own Run, with the flow's switch: ${vm.missingModel}", enlarges())
    }
}
