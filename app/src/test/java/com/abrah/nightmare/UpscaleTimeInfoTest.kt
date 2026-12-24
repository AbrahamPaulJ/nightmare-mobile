package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.defaultWorkflow
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * ⭐ The owner, 2026-12-24: "the info shown in results dont show time for upscale". An upscaled result's Info says what
 * its upscale took, every way it is made: Results' Upscale (one or a batch), UltraFix, an Output's auto upscale in a
 * Run, and an upscale tried on the picture after the Run (a look).
 */
@RunWith(RobolectricTestRunner::class)
class UpscaleTimeInfoTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @After fun stop() { vm.viewModelScope.cancel() }

    private val upscale get() = app.getString(R.string.info_time_upscale)

    private fun until(done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(10)
        }
    }

    private fun picture() = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))

    private fun keptAs(id: String): Result {
        until { vm.kept.any { it.imageId == id } }
        return vm.kept.first { it.imageId == id }
    }

    /** What [HarnessViewModel.enlarge]'s run is kept with: the enlarging node's time, and the whole run's. */
    @Test
    fun anUpscaleRunIsKeptWithItsTimes() {
        val r = GraphRun(
            listOf(
                NodeRun("photo", LoadImageNode.name, Outcome.RAN, 40, ""),
                NodeRun("upscale", MediaOutputNode.name, Outcome.RAN, 8_200, ""),
            ),
            emptyMap(), 8_300,
        )
        assertEquals(mapOf("upscale" to 8_200L, "@@total" to 8_300L), upscaleRunTimes(r))
        val cached = r.copy(runs = listOf(NodeRun("upscale", MediaOutputNode.name, Outcome.CACHED, 0, "")), totalMs = 15)
        assertEquals("a cached node has no time of its own: the run's stands for it", 15L, upscaleRunTimes(cached)["upscale"])
    }

    /** ⭐ Results' Upscale ([HarnessViewModel.upscaleResult], and the batch): the picture is not on the canvas. */
    @Test
    fun aResultsUpscaleSaysWhatItTook() {
        val id = picture()
        val flow = Workflow(MediaOutputNode.upscaleGraph("/somewhere/r1.png", "realesrgan_x4", 4), emptyMap())
        vm.keepResult(id, flow = flow, times = mapOf("upscale" to 8_200L, "@@total" to 8_300L))
        val info = vm.detailsOf(keptAs(id)).toMap()
        assertEquals("8.2s", info[upscale])
        assertEquals("8.3s", info["Time · whole flow"])
        assertEquals("4x", info["Upscale"])
    }

    /**
     * ⚠ A few ms under an upscaling Output is a pass-through, not an upscale: a picture too large to enlarge, or an item
     * kept before 2026-12-24 whose look was enlarged after the Run while its times stayed the Run's.
     */
    @Test
    fun aPassThroughIsNotAnUpscaleTime() {
        val id = picture()
        val flow = Workflow(MediaOutputNode.upscaleGraph("/somewhere/r1.png", "realesrgan_x4", 4), emptyMap())
        vm.keepResult(id, flow = flow, times = mapOf("upscale" to 12L, "@@total" to 30_000L))
        val info = vm.detailsOf(keptAs(id)).toMap()
        assertFalse(upscale in info)
        assertEquals("30.0s", info["Time · whole flow"])
    }

    @Test
    fun ultraFixSaysWhatItTook() {
        val id = picture()
        val flow = Workflow(Graph(listOf(Node(ULTRAFIX_NODE, "core.image", params = mapOf("uri" to "/somewhere/r1.png")))), emptyMap())
        vm.keepResult(id, flow = flow, times = mapOf(ULTRAFIX_NODE to 41_000L, "@@total" to 41_000L))
        val info = vm.detailsOf(keptAs(id)).toMap()
        assertEquals("41.0s", info[app.getString(R.string.info_time_ultrafix)])
    }

    /** ⭐ Auto upscale on the Output, in a Run: its time was kept but only folded into the whole flow's. */
    @Test
    fun anOutputThatUpscaledInTheRunSaysWhatItTook() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val g = vm.canvas.workflow.graph
        val sampler = g.nodes.first { it.type in IMAGE_SAMPLER_TYPES }.id
        val out = g.nodes.first { it.type == MediaOutputNode.name }.id
        val w = vm.canvas.workflow.copy(graph = g.withParams(out, mapOf(MediaOutputNode.UPSCALE to "true")))
        vm.updateCanvas(vm.canvas.copy(workflow = w))
        vm.noteNodeRun(NodeRun(sampler, g.byId.getValue(sampler).type, Outcome.RAN, 23_900, "seed 42"))
        vm.noteNodeRun(NodeRun(out, MediaOutputNode.name, Outcome.RAN, 8_200, ""))
        val id = picture()
        vm.keepLanded(mapOf(out to Value.Image(id, 8, 8)), w)
        val info = vm.detailsOf(keptAs(id)).toMap()
        assertEquals("8.2s", info[upscale])
        assertEquals("the sampler keeps its own row", "23.9s", info.entries.single { it.key.startsWith("Time · ") && it.key != upscale && it.value != "8.2s" }.value)
    }

    /** ⚠ No upscale, no row: an Output that only passed its picture on did no work of its own. */
    @Test
    fun anOutputThatDidNotUpscaleHasNoUpscaleTime() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val w = vm.canvas.workflow
        val out = w.graph.nodes.first { it.type == MediaOutputNode.name }.id
        vm.noteNodeRun(NodeRun(out, MediaOutputNode.name, Outcome.RAN, 12, ""))
        val id = picture()
        vm.keepLanded(mapOf(out to Value.Image(id, 8, 8)), w)
        assertFalse(upscale in vm.detailsOf(keptAs(id)).toMap())
    }

    /**
     * ⭐ The owner, 2026-12-24: "time. output is misleading as its usually a few ms". The canvas Info of an Output that
     * enlarged nothing has no time row of its own (the whole flow's says what it took); one that enlarged names the work.
     */
    @Test
    fun theCanvasInfoOfAnOutputNamesItsWork() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val g = vm.canvas.workflow.graph
        val out = g.nodes.first { it.type == MediaOutputNode.name }.id
        vm.noteNodeRun(NodeRun(out, MediaOutputNode.name, Outcome.RAN, 12, ""))
        assertFalse("no pass-through time", vm.detailsOfNode(out).any { it.second == "12ms" })
        vm.updateCanvas(vm.canvas.copy(workflow = vm.canvas.workflow.copy(graph = g.withParams(out, mapOf(MediaOutputNode.UPSCALE to "true")))))
        vm.noteNodeRun(NodeRun(out, MediaOutputNode.name, Outcome.RAN, 8_200, ""))
        val info = vm.detailsOfNode(out)
        assertEquals("8.2s", info.toMap()[upscale])
        assertFalse(info.any { it.first.endsWith("· output") })
    }

    /** ⭐ An upscale tried after the Run rewrites autosave's item: its times follow the look it now shows. */
    @Test
    fun aLookKeepsTheTimesItWasMadeWith() {
        val store = ResultsStore(File(app.filesDir, "looks-times").apply { mkdirs() })
        val out = defaultWorkflow().graph.nodes.first { it.type == MediaOutputNode.name }.id
        val bmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val r = store.keep(bmp, "base", defaultWorkflow(), NODE_TYPES, "7", "m", "a cat", auto = true, times = mapOf(out to 12L))
        val up = defaultWorkflow().let { it.copy(graph = it.graph.withParams(out, mapOf(MediaOutputNode.UPSCALE to "true"))) }
        store.replaceLook(r.id, Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888), "look", up, NODE_TYPES, "base") { mapOf(out to 8_200L) }
        assertEquals(8_200L, store.read(r.id)!!.times[out])
        store.replaceLook(r.id, Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888), "look2", up, NODE_TYPES)
        assertEquals("no times given: the item keeps its own", 8_200L, store.read(r.id)!!.times[out])
    }
}
