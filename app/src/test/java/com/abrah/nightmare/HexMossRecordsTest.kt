package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.api.A1111
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.knobLabel
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ GitHub #217, the other half of [com.abrah.nightmare.canvas.HexMossKnobsTest]: nothing says a MOSS picture made by HexAnima's
 * runner used a CFG, a sampler, a negative prompt or more than 8 steps: not the run log, Info, the PNG, the filter or the API.
 */
@RunWith(RobolectricTestRunner::class)
class HexMossRecordsTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @After fun stop() {
        vm.viewModelScope.cancel()
        Prefs.hexAnimaForce = false
        Prefs.v69Npu = true
    }

    private val asked = mapOf(
        "model" to HexAnima.MOSS_ID, "steps" to "20", "cfg" to "4.5", "scheduler" to "euler_karras",
        SdSampler.SHIFT to "7", "seed" to "42",
    )

    /** Text to image as an S25 saved it: 20 steps, CFG 4.5 and a negative prompt. */
    private fun flow(): Workflow {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val w = vm.canvas.workflow
        val s = w.graph.nodes.first { it.type in IMAGE_SAMPLER_TYPES }
        val prompt = s.inputs["prompt"]!!.node
        return w.copy(graph = w.graph.copy(nodes = w.graph.nodes.map {
            when (it.id) {
                s.id -> it.copy(type = SdSampler.MOSS.name, params = asked)
                prompt -> it.copy(params = mapOf("prompt" to "a red fox", "negative" to "blurry"))
                else -> it
            }
        }))
    }

    private fun Workflow.sampler() = graph.nodes.first { it.type == SdSampler.MOSS.name }

    private fun until(done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(10)
        }
    }

    /** One run of [w] whose newest model part says who made it, kept as a run keeps it. */
    private fun kept(w: Workflow, hexMoss: Boolean, finished: Pair<Int, Int>? = null): Result {
        vm.updateCanvas(vm.canvas.copy(workflow = w))
        RunFacts.begin(w.graph)
        RunFacts.add(RunFacts.Part("MOSS", where = "NPU", hexMoss = hexMoss))
        finished?.let { (at, of) -> RunFacts.finishedEarly(at, of) }
        vm.noteNodeRun(NodeRun(w.sampler().id, SdSampler.MOSS.name, Outcome.RAN, 1000, "seed 42"))
        val out = w.graph.nodes.first { it.type == MediaOutputNode.name }.id
        // ⚠ A picture's id is its pixels: two that must be told apart need different ones.
        val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { if (finished != null) eraseColor(0xFF336699.toInt()) })
        vm.keepLanded(mapOf(out to Value.Image(id, 8, 8)), w)
        until { vm.kept.any { it.imageId == id } }
        return vm.kept.first { it.imageId == id }
    }

    @Test
    fun theRunLog() {
        val size = Res(1024, 1024)
        assertEquals(listOf("1024x1024", "8 steps", "seed 42"), SdSampler.MOSS.pictureFacts(asked, size, false, hexMoss = true))
        assertEquals(
            listOf("1024x1024", "20 steps", "cfg 4.5", "euler_karras", "seed 42"),
            SdSampler.MOSS.pictureFacts(asked, size, false, hexMoss = false),
        )
        assertEquals("fewer steps are drawn as asked", "4", HexMossKnobs.told(mapOf("steps" to "4"), true)["steps"])
        assertEquals("a picture made with 7 before #222 still says so", "7", HexMossKnobs.told(mapOf("steps" to "7"), true)["steps"])
        assertEquals("one made just now ran as 8", "8", com.abrah.nightmare.api.A1111.used(mapOf("steps" to "7"), true)["steps"])
    }

    @Test
    fun aKeptPicturesInfoFileAndFilter() {
        val r = kept(flow(), hexMoss = true)
        val info = vm.detailsOf(r).toMap()
        fun label(k: String) = k.knobLabel(app)
        assertEquals("8", info[label("steps")])
        for (k in listOf("cfg", "scheduler", SdSampler.SHIFT)) assertFalse(k, label(k) in info)
        assertFalse("Negative" in info)
        assertEquals("a red fox", info["Prompt"])
        assertEquals("where it ran is one row, not the mark's", "NPU", info["Ran on"])

        val png = vm.resultPngInfo(r.id, always = true)!!
        assertTrue(png.parameters, "Steps: 8" in png.parameters)
        for (t in listOf("CFG scale", "Sampler", "Schedule type", "Negative prompt", "4.5")) assertFalse(t, t in png.parameters)
        // ⚠ The flow inside stays whole: it opens on another phone with the person's own values.
        assertTrue("4.5" in png.json)

        val stored = ResultsStore(File(app.filesDir, "results")).details(r.id).toMap()
        assertEquals("8", stored["steps"])
        for (k in listOf("cfg", "scheduler", "negative")) assertFalse(k, k in stored)

        val tags = vm.resultTags(r)
        assertEquals(8, tags.steps)
        assertEquals(null, tags.cfg)
        assertTrue(tags.samplers.isEmpty())
        assertEquals("", tags.negative)
    }

    /** ⭐ TG-078 ([FinishNow]): the steps asked for stay, and beside them the step it ended after. A whole run says nothing. */
    @Test
    fun aPictureEndedEarlySaysAfterWhichStep() {
        val label = app.getString(R.string.info_finished_early)
        val early = kept(flow(), hexMoss = false, finished = 5 to 20)
        val info = vm.detailsOf(early).toMap()
        assertEquals("20", info["steps".knobLabel(app)])
        assertEquals(app.getString(R.string.info_finished_step, 5, 20), info[label])
        assertEquals("where it ran is one row, not the mark's", "NPU", info["Ran on"])
        assertTrue("Finished early: step 5 of 20" in vm.resultPngInfo(early.id, always = true)!!.parameters)
        val whole = kept(flow(), hexMoss = false)
        assertFalse(label in vm.detailsOf(whole).toMap())
        assertFalse("Finished early" in vm.resultPngInfo(whole.id, always = true)!!.parameters)
    }

    /** ⚠ An S25's picture looked at on an 8 Gen 1: the records follow the run, not the phone in the hand. */
    @Test
    fun aPictureOurEngineMadeKeepsAllOfIt() {
        val r = kept(flow(), hexMoss = false)
        Prefs.hexAnimaForce = true
        val png = vm.resultPngInfo(r.id, always = true)!!.parameters
        for (t in listOf("Steps: 20", "CFG scale: 4.5", "Sampler", "Negative prompt: blurry")) assertTrue(t, t in png)
        assertEquals("blurry", vm.detailsOf(r).toMap()["Negative"])
        assertEquals(4.5, vm.resultTags(r).cfg!!, 0.0)
    }

    @Test
    fun theA1111Answer() {
        val used = A1111.used(asked, runner = true)
        assertEquals("8", used.getString("steps"))
        assertEquals("42", used.getString("seed"))
        for (k in listOf("cfg", "scheduler", SdSampler.SHIFT)) assertFalse(k, used.has(k))
        assertEquals("4.5", A1111.used(asked, runner = false).getString("cfg"))
        assertEquals("", A1111.negativeUsed("blurry", runner = true))
        assertEquals("blurry", A1111.negativeUsed("blurry", runner = false))
    }

    /**
     * ⭐ GitHub #222: a kept 7 ends up as 8 whichever way it comes in: a flow, a picture's settings put back on the
     * canvas, the API's list. (An API request goes through the same [HexMossKnobs.settled]; it needs an installed model to test.) ⚠ A picture really made with 7 goes on saying 7.
     */
    @Test
    fun aKeptSevenIsEightEverywhereButInItsOldPicture() {
        val w = flow().let { it.copy(graph = it.graph.withParams(it.sampler().id, mapOf("steps" to "7"))) }
        val old = kept(w, hexMoss = true)
        assertEquals("the old picture", "7", vm.detailsOf(old).toMap()["steps".knobLabel(app)])
        Prefs.hexAnimaForce = true
        assertEquals("a run", "8", HexMossKnobs.settled(w.graph).byId.getValue(w.sampler().id).params["steps"])
        val core = ApiCore(app, vm.ops, "test")
        val told = core.schemaOf("x", w, vm.nodeTypes).getJSONArray("nodes").let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.first { it.getString("id") == w.sampler().id }
        }
        assertEquals("the API's list", "8", told.getJSONObject("params").getString("steps"))
    }

    /** ⭐ `/flows/<id>` and the agent's `get_canvas`: a caller is not offered what nothing reads. */
    @Test
    fun theApisListOfKnobs() {
        val w = flow()
        val core = ApiCore(app, vm.ops, "test")
        fun node(id: String) = core.schemaOf("x", w, vm.nodeTypes).getJSONArray("nodes").let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.first { it.getString("id") == id }
        }
        fun widgets(id: String) = node(id).getJSONArray("widgets").let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.associateBy { it.getString("name") }
        }
        val gen = w.sampler().id
        val prompt = w.sampler().inputs["prompt"]!!.node
        assertTrue("cfg" in widgets(gen) && "negative" in widgets(prompt))
        Prefs.hexAnimaForce = true
        for (k in listOf("cfg", "scheduler", SdSampler.SHIFT)) assertFalse(k, k in widgets(gen) || node(gen).getJSONObject("params").has(k))
        assertEquals(8.0, widgets(gen).getValue("steps").getDouble("max"), 0.0)
        assertEquals("8", node(gen).getJSONObject("params").getString("steps"))
        assertFalse("negative" in widgets(prompt) || node(prompt).getJSONObject("params").has("negative"))
        assertTrue("prompt" in widgets(prompt))
    }
}
