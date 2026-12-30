package com.abrah.nightmare

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.canvas.ResultsStore
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.defaultWorkflow
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** ⭐ What a picture in Results keeps of how it was made, and what is made of it from there (the walk through Results, 2026-12-30). */
@RunWith(RobolectricTestRunner::class)
class ResultCopiesTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private val dir = File(app.filesDir, "results")
    private val store = ResultsStore(dir)

    @After fun stop() { vm.viewModelScope.cancel(); RunLock.release(BackendIdle.CANVAS); BackendIdle.resetForTest(); RunWakeLock.resetForTest() }

    private fun until(done: () -> Boolean) {
        repeat(1000) { shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.MILLISECONDS); if (done()) return; Thread.sleep(5) }
    }

    private fun bitmap(w: Int = 32, h: Int = 16) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    private fun keptAs(imageId: String): Result { until { vm.kept.any { it.imageId == imageId } }; return vm.kept.first { it.imageId == imageId } }
    private fun samplerOf(g: Graph) = g.nodes.last { isSampler(it.type) }
    private fun armed(w: Workflow) = w.graph.nodes.flatMap { it.params.keys }.filter { it.startsWith(BatchParams.PREFIX) }

    /** The starter flow, its sampler with [params]. */
    private fun flow(vararg params: Pair<String, String>) = defaultWorkflow().let { w -> w.copy(graph = w.graph.withParams(samplerOf(w.graph).id, mapOf(*params))) }

    /** ⭐ Open flow on one picture of a sweep, then Run: that picture, not the whole sweep again. */
    @Test
    fun aSweepsPictureIsKeptWithItsOwnValuesAndNothingArmed() {
        val swept = flow("seed" to "77", "batch:seed" to "1..8")
        assertEquals("the control: it is a sweep", 1, BatchParams.axesOf(swept.graph).size)
        val image = vm.ops.images.put(bitmap())
        vm.keepResult(image, flow = swept, batchId = "b1", batchLabel = "seed 77")
        val r = keptAs(image)
        assertFalse("not in the file either", BatchParams.PREFIX in JSONObject(File(dir, "${r.id}.json").readText()).getString("flow"))
        vm.openResultFlow(r.id)
        until { vm.canvas.workflow.graph.nodes.any { it.params["seed"] == "77" } }
        assertEquals(emptyList<String>(), armed(vm.canvas.workflow))
        assertEquals("77", samplerOf(vm.canvas.workflow.graph).params["seed"])
    }

    @Test
    fun aSweepsPictureKeptBeforeOpensWithNothingArmed() {
        val swept = flow("seed" to "78", "batch:seed" to "1..8")
        val old = store.keep(bitmap(), "img_old", swept, NODE_TYPES, "78", "m", "a cat", batchId = "b0", batchLabel = "seed 78")
        assertEquals(emptyList<String>(), armed(store.flow(old.id)!!.workflow))
        val brought = store.keep(bitmap(), null, swept, NODE_TYPES, "78", "m", "a cat", batchLabel = "seed 78")
        assertEquals("one brought back from its file has only the label", emptyList<String>(), armed(store.flow(brought.id)!!.workflow))
        // ⚠ A picture that was no sweep's keeps what its flow had.
        val one = store.keep(bitmap(), "img_one", swept, NODE_TYPES, "78", "m", "a cat")
        assertEquals(listOf("batch:seed"), armed(store.flow(one.id)!!.workflow))
    }

    /** ⭐ A random seed's picture opened from Results shows the seed that made it, with an open padlock; one tap locks it. */
    @Test
    fun anOpenedPictureShowsItsSeedAndOneTapLocksIt() {
        val r = store.keep(bitmap(), "img_seed", flow("seed" to "0"), NODE_TYPES, "424242", "m", "a cat")
        vm.openResultFlow(r.id)
        val out = vm.canvas.workflow.graph.nodes.first { it.type == MediaOutputNode.name }.id
        until { vm.canvas.previews[out] != null }
        val shown = vm.canvas.previews.getValue(out).first
        fun lock() = com.abrah.nightmare.canvas.seedLock(vm.canvas.workflow.graph, out, { "seed 5  10 ms" }, vm.canvas.openedSeeds[shown])!!
        assertEquals("not that of a Run tried since", "424242", lock().value)
        assertFalse("Run stays random", lock().locked)
        val (key, value) = com.abrah.nightmare.canvas.toggleSeedLock(lock())
        vm.updateCanvas(vm.canvas.setParam(lock().sampler, key, value))
        assertTrue(lock().locked)
        assertEquals("424242", samplerOf(vm.canvas.workflow.graph).params["seed"])
        for (f in listOf("CanvasScreen.kt", "NodeInspector.kt")) {
            val src = File("src/main/java/com/abrah/nightmare/canvas/$f").readText()
            assertEquals("the seed row and the lock of $f", 2, Regex("openedSeeds\\[").findAll(src).count())
        }
    }

    /** ⚠ A result keeps its model's NAME: looked up as an id it was never found, and UltraFix took the selected model. */
    @Test
    fun ultraFixTakesThePicturesModel() {
        val spec = ModelCatalog.all.first { it.family == Family.SDXL && it.id != SelectedModel.id && it.label != it.id }
        val r = store.keep(bitmap(), "img_model", flow("model" to spec.id), NODE_TYPES, "1", spec.label, "a cat")
        assertEquals(spec.id, vm.modelBehind(r)?.id)
        // A picture whose flow has no sampler is known by the name alone.
        val photo = Workflow(Graph(listOf(Node("photo", "core.image", params = mapOf("uri" to "/x.png")))), emptyMap())
        assertEquals(spec.id, vm.modelBehind(store.keep(bitmap(), "img_name", photo, NODE_TYPES, "1", spec.label, "a cat"))?.id)
        assertTrue("usable(modelBehind(r)) ?: usable(" in File("src/main/java/com/abrah/nightmare/HarnessViewModel.kt").readText())
    }

    private fun info(r: Result) = vm.detailsOf(r).toMap()
    private val model get() = app.getString(R.string.knob_model)

    /** ⭐ An A1111 picture brought into Results: its Info and a saved copy name the model it was made with, not the one selected here. */
    @Test
    fun anImportedPictureNamesItsOwnModel() {
        val said = "a cat\nSteps: 20, Sampler: Euler a, CFG scale: 7, Seed: 99, Size: 32x16, Model: otherMix"
        val png = File(app.cacheDir, "a1111.png")
        png.outputStream().use { out -> PngInfo.wrap(out, PngInfo.Info(said, "")).use { bitmap().compress(Bitmap.CompressFormat.PNG, 100, it) } }
        org.robolectric.shadows.ShadowToast.reset()
        vm.importResultPictures(listOf(android.net.Uri.fromFile(png)))
        until { vm.kept.any { it.model == "otherMix" } && org.robolectric.shadows.ShadowToast.shownToastCount() > 1 }
        val r = vm.kept.first { it.model == "otherMix" }
        assertEquals("otherMix", info(r)[model])
        assertEquals("otherMix", JSONObject(vm.resultPngInfo(r.id, always = true)!!.json).getString("model"))
        val toast = org.robolectric.shadows.ShadowToast.getTextOfLatestToast()
        assertTrue("the sentence Flows says: $toast", "otherMix" in toast)
        // One brought in before has no mark, one that named no model says none, and our own picture is its flow's.
        assertEquals("oldMix", info(store.keep(bitmap(), null, flow(), NODE_TYPES, "9", "oldMix", "a cat"))[model])
        assertFalse(model in info(store.keep(bitmap(), null, flow(), NODE_TYPES, "9", null, "a cat")))
        val own = flow()
        val label = ModelCatalog.all.first().label
        val ours = own.copy(graph = own.graph.withParams(samplerOf(own.graph).id, mapOf("model" to ModelCatalog.all.first().id)))
        assertEquals(label, info(store.keep(bitmap(), "img_own", ours, NODE_TYPES, "9", "renamed since", "a cat"))[model])
    }

    /** ⭐ "Use" on a picture: the node keeps it when the picture leaves Results. */
    @Test
    fun usingAPictureCopiesIt() {
        val r = store.keep(bitmap(), "img_use", flow(), NODE_TYPES, "1", "m", "a cat")
        val file = store.imageFile(r.id)
        assertEquals("the control: Info offers the file in Results", file.absolutePath, vm.infoTransferFor(r).picturePath)
        vm.applyTransfer(mapOf(com.abrah.nightmare.ui.TransferItem.Picture(file.absolutePath) to com.abrah.nightmare.ui.NEW_IMAGE_NODE), append = false)
        fun uri() = vm.canvas.workflow.graph.nodes.firstOrNull { it.type == "core.image" }?.params?.get("uri").orEmpty()
        until { uri().isNotEmpty() }
        val copy = File(uri())
        assertEquals("sent", copy.parentFile!!.name)
        assertTrue("the sweep knows its name: ${copy.name}", Regex("sent_[0-9a-z_]+\\.png").matches(copy.name))
        assertTrue(copy.readBytes().contentEquals(file.readBytes()))
        store.delete(r.id)
        assertTrue("and it stays", copy.isFile)
    }
}
