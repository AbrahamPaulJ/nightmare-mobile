package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.RECIPES
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ Audit CK-V2: a picture already on its Output when the Run was cancelled was not in Results, with Autosave on. */
@RunWith(RobolectricTestRunner::class)
class CancelledRunKeepsTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)

    @org.junit.After fun stop() { vm.viewModelScope.cancel() }

    private fun until(tries: Int = 200, done: () -> Boolean) {
        repeat(tries) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(10)
        }
    }

    private fun landed(autosave: Boolean): String {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val flow = vm.canvas.workflow
        val out = flow.graph.nodes.first { it.type == MediaOutputNode.name }.id
        val ran = flow.copy(graph = flow.graph.withParams(out, mapOf(MediaOutputNode.AUTOSAVE to "$autosave")))
        val pic = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(if (autosave) 0xFF102030.toInt() else 0xFF405060.toInt()) }
        val id = vm.ops.images.put(pic)
        vm.keepLanded(mapOf(out to Value.Image(id, 8, 8)), ran)
        assertEquals("the canvas knows whose picture it is", id, vm.canvas.rendered[out])
        return id
    }

    @Test
    fun aFinishedOutputIsAutosavedWhenTheRunIsCancelled() {
        val id = landed(autosave = true)
        until { vm.kept.any { it.imageId == id } }
        val item = vm.kept.firstOrNull { it.imageId == id }
        assertNotNull("in Results", item)
        assertTrue(item!!.auto)
        assertFalse("no other run's total", com.abrah.nightmare.ui.ResultFilter.TOTAL_MS_KEY in item.times)
    }

    /**
     * ⚠ The last total is another run's for a cancelled Run's picture: its Info shows none, and a look tried on it later
     * (an upscale after the Run) writes none into its item either ([HarnessViewModel.ranWhole]).
     */
    @Test
    fun aCancelledRunsPictureTakesNoOtherRunsTotal() {
        val id = landed(autosave = false)
        val out = vm.canvas.workflow.graph.nodes.first { it.type == MediaOutputNode.name }.id
        assertFalse(vm.ranWhole(out, id))
        assertFalse(vm.detailsOfNode(out).any { it.first == "Time · whole flow" })
        assertTrue("a picture of a Run that ended whole", vm.ranWhole(null, "another"))
    }

    @Test
    fun withAutosaveOffNothingIsKept() {
        val id = landed(autosave = false)
        until(tries = 20) { vm.kept.any { it.imageId == id } }
        assertTrue(vm.kept.none { it.imageId == id })
    }

    /** The drawn picture of a Run that ended while its Output, with Upscale on, was still enlarging it; [saves] as Autosave. */
    private fun endedWhileEnlarging(saves: Boolean, colour: Int): Triple<String, String, com.abrah.nightmare.canvas.Workflow> {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val flow = vm.canvas.workflow
        val out = flow.graph.nodes.first { it.type == MediaOutputNode.name }
        val sampler = out.inputs.getValue("media").node
        val g = flow.graph
            .withParams(out.id, mapOf(MediaOutputNode.AUTOSAVE to "$saves", MediaOutputNode.UPSCALE to "true"))
            .withParams(sampler, mapOf("seed" to "4711"))
        val ran = flow.copy(graph = g)
        val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) })
        vm.keepLanded(emptyMap(), ran, made = mapOf(sampler to Value.Image(id, 8, 8)))
        return Triple(out.id, id, ran)
    }

    /** ⚠⚠ Cancel during an enlargement threw the finished picture away: the Output had none yet, and the next Run rolls another seed. */
    @Test
    fun aPictureStillBeingEnlargedIsShownAndKeptAsItWasDrawn() {
        val (out, id, _) = endedWhileEnlarging(saves = true, colour = 0xFF708090.toInt())
        assertEquals("on the Output", id, vm.canvas.previews[out]?.first)
        assertEquals(id, vm.canvas.rendered[out])
        until { vm.kept.any { it.imageId == id } }
        val item = vm.kept.firstOrNull { it.imageId == id }
        assertNotNull("in Results", item)
        assertEquals("with its seed", "4711", item!!.seed)
        assertFalse("another run's total", vm.ranWhole(out, id))
        assertEquals("it claims no enlargement", "", vm.postLooks.of(out)!!.current.signature)
    }

    @Test
    fun withAutosaveOffAPictureStillBeingEnlargedIsShownOnly() {
        val (out, id, _) = endedWhileEnlarging(saves = false, colour = 0xFF907050.toInt())
        assertEquals(id, vm.canvas.previews[out]?.first)
        until(tries = 20) { vm.kept.any { it.imageId == id } }
        assertTrue(vm.kept.none { it.imageId == id })
    }

    /** ⚠ A locked seed: the sampler comes from the cache, the picture is enlarged again, and that is cancelled. Nothing was drawn. */
    @Test
    fun aPictureFromTheCacheTakesNoEnlargedOnesPlace() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val out = vm.canvas.workflow.graph.nodes.first { it.type == MediaOutputNode.name }
        val sampler = out.inputs.getValue("media").node
        val ran = vm.canvas.workflow.copy(graph = vm.canvas.workflow.graph.withParams(out.id, mapOf(MediaOutputNode.AUTOSAVE to "true", MediaOutputNode.UPSCALE to "true")))
        fun pic(side: Int, colour: Int) = vm.ops.images.put(Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) })
        val small = Value.Image(pic(8, 0xFF203040.toInt()), 8, 8)
        val large = pic(32, 0xFF203041.toInt())
        // ⚠ The way a run lands it: [HarnessViewModel.updateCanvas] takes no picture from the screen.
        vm.landBatchRun(GraphRun(emptyList(), mapOf(out.id to Value.Image(large, 32, 32)), totalMs = 1))
        assertEquals("the control: it is on the Output", large, vm.canvas.previews[out.id]?.first)
        fun run(outcome: Outcome) = LinkedHashMap<String, Value>().also {
            vm.noteNodeRun(NodeRun(sampler, "sampler", outcome, 0L, ""))
            vm.noteMade(it, sampler, small)
        }
        vm.keepLanded(emptyMap(), ran, made = run(Outcome.CACHED), stopped = true)
        assertEquals("the enlarged one stays", large, vm.canvas.previews[out.id]?.first)
        until(tries = 20) { vm.kept.isNotEmpty() }
        assertTrue("and nothing is kept", vm.kept.none { it.imageId == small.id })
        vm.keepLanded(emptyMap(), ran, made = run(Outcome.RAN), stopped = true)
        assertEquals("one drawn now is shown", small.id, vm.canvas.previews[out.id]?.first)
    }

    /** ⚠ Two Outputs, Cancel in the second: the first one's flow in Results had the second's Upscale off. */
    @Test
    fun aFinishedOutputKeepsTheFlowAsItRan() {
        fun pic(colour: Int) = Value.Image(vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }), 8, 8)
        val on = mapOf(MediaOutputNode.AUTOSAVE to "true", MediaOutputNode.UPSCALE to "true")
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val flow = vm.canvas.workflow
        val a = flow.graph.nodes.first { it.type == MediaOutputNode.name }
        val s = flow.graph.byId.getValue(a.inputs.getValue("media").node)
        val ran = flow.copy(graph = Graph(flow.graph.nodes.map { if (it.id == a.id) it.copy(params = it.params + on) else it } +
            s.copy(id = "s2") + a.copy(id = "b", params = a.params + on, inputs = mapOf("media" to Source("s2")))))
        val done = pic(0xFF112233.toInt()); val plain = pic(0xFF332211.toInt())
        vm.keepLanded(mapOf(a.id to done), ran, made = mapOf(a.id to done, "s2" to plain))
        until { vm.kept.size == 2 }
        fun upscales(img: String, node: String) =
            com.abrah.nightmare.canvas.ResultsStore(java.io.File(app.filesDir, "results")).flow(vm.kept.first { it.imageId == img }.id)!!.workflow.graph.byId.getValue(node).params[MediaOutputNode.UPSCALE]
        assertEquals("true", upscales(done.id, "b"))
        assertEquals("true", upscales(done.id, a.id))
        assertEquals("the unfinished one claims none", "false", upscales(plain.id, "b"))
    }

    /** An Output that has its picture keeps it, and a photo of the person's own wired straight into one is not a result. */
    @Test
    fun onlyADrawnPictureTheOutputNeverGotIsTaken() {
        val pic = Value.Image("p", 8, 8)
        fun g(type: String) = Graph(listOf(Node("a", type), Node("o", MediaOutputNode.name, inputs = mapOf("media" to Source("a")))))
        val drawn = IMAGE_SAMPLER_TYPES.first()
        assertEquals(mapOf("o" to pic), MediaOutputNode.plainPictures(g(drawn), mapOf("a" to pic)))
        assertTrue(MediaOutputNode.plainPictures(g(drawn), mapOf("a" to pic, "o" to pic)).isEmpty())
        assertTrue(MediaOutputNode.plainPictures(g(LoadImageNode.name), mapOf("a" to pic)).isEmpty())
    }

    /** ⚠ A sweep ended with Cancel kept its pictures and said nothing of them. Its count, and no offer to go through them. */
    @Test
    fun aCancelledSweepSaysHowManyPicturesAreKept() {
        for (n in 1..2) {
            val id = vm.ops.images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt() + n * 0x303030) })
            vm.keepResult(id, batchId = "b9", batchLabel = "run $n")
        }
        var over = false
        vm.viewModelScope.launch { vm.countKept("b9", started = 0L); over = true }
        until { over }
        assertEquals(2, vm.runLog.keptCount)
        assertFalse(vm.runLog.running)
        assertEquals(null, vm.reviewOffer)
        val src = java.io.File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText()
        assertTrue("asked when the sweep is left by a Cancel", "if (!over) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { countKept(batchId, started) }" in src)
    }

    /** ⚠ A real Cancel needs a backend; that the Run's `finally` asks is read from the source. */
    @Test
    fun theCancelledEndCallsIt() {
        val src = java.io.File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText().replace("\r\n", "\n")
        val end = src.substringAfter(".also { landed = true } } finally {").substringBefore("\n        }\n")
        assertTrue("keepLanded(MediaOutputNode.withSoFar(ran.graph, outputsDone, objects), ran.asMade(), fixed, made, stopped = true, own = ops.upscaleSwitch.asMade(own.graph))" in end)
        assertTrue("a failed enlargement too", "keepLanded(emptyMap(), asMade, fixed, made, own = ownAsMade)" in src)
        assertEquals("only what ran counts, in a Run and in a sweep", 3, src.split("noteMade(").size - 1)
        assertTrue("a sweep's failed enlargement", "\n            keepPlain(stopped = false)\n" in src)
        assertTrue("and in a sweep", "finally { if (!back) keepPlain(stopped = true) }" in src)
    }

    /** ⭐ Abraham, 2027-01-01: while the upscaler worked, the frame still showed the last rough step of the picture that was done. */
    @Test
    fun theFinishedPictureStandsInTheFrameWhileItIsEnlarged() {
        vm.openRecipe(RECIPES.first { it.id == "txt2img" })
        val out = vm.canvas.workflow.graph.nodes.first { it.type == MediaOutputNode.name }
        val sampler = out.inputs.getValue("media").node
        val done = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF113355.toInt()) }
        val pic = Value.Image(vm.ops.images.put(done), 8, 8)
        val prior = mutableMapOf<String, Pair<String, Float>?>()
        vm.showDrawn(vm.canvas.workflow.graph, sampler, pic, prior)
        assertTrue("no enlargement, the Output gets it at once itself", prior.isEmpty())
        vm.showDrawn(vm.canvas.workflow.graph.withParams(out.id, mapOf(MediaOutputNode.UPSCALE to "true")), sampler, pic, prior)
        val shown = vm.canvas.previews.getValue(out.id).first
        assertTrue("as a frame, no result yet", shown.startsWith(com.abrah.nightmare.canvas.LIVE_FRAME_PREFIX))
        assertEquals(0xFF113355.toInt(), vm.ops.images.get(shown)!!.getPixel(4, 4))
        assertTrue(out.id in prior)
    }
}
