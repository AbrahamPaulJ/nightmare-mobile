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
        assertTrue("keepLanded(outputsDone, ran, fixed, made, stopped = true)" in end)
        assertTrue("a failed enlargement too", "keepLanded(emptyMap(), ran, fixed, made)" in src)
        assertTrue("and in a sweep", "finally { if (!back) keepPlain(stopped = true) }" in src)
    }
}
